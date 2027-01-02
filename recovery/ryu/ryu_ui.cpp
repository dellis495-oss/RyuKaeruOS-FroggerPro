// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "ryu_ui.h"

#include <android-base/file.h>
#include <android-base/logging.h>
#include <android-base/parseint.h>
#include <android-base/stringprintf.h>
#include <android-base/strings.h>
#include <recovery_ui/device.h>

#include <algorithm>

namespace ryu {

static constexpr const char* kResources = "/res/ryu";
static constexpr size_t kMaxText = 48 * 1024;
static constexpr size_t kMaxLines = 60;

namespace {

bool IsSideloadEndLine(const std::string& line) {
  return line.find("Timed out waiting for fuse") != std::string::npos ||
         line.find("adbd status") != std::string::npos ||
         line.find("adb 1.0.32 or newer") != std::string::npos ||
         line.find("Install from ADB complete (status: ") != std::string::npos ||
         line.find("Install completed with status ") != std::string::npos;
}

}  // namespace

RyuRecoveryUI::~RyuRecoveryUI() { shell_ = nullptr; }

bool RyuRecoveryUI::Init(const std::string& locale) {
  // The standard reader loses a finger that moves in a straight line, so touch is read by Shell.
  touch_screen_allowed_ = false;
  own_screen_ = true;
  if (!ScreenRecoveryUI::Init(locale)) {
    own_screen_ = false;
    return false;
  }

  Shell::Options options;
  options.sink = CreateMinuiSink;
  options.res_dir = kResources;
  options.input_dir = "/dev/input";
  options.screenshot_dir = "/tmp/screenshots";  // adb pull /tmp/screenshots
  options.on_touch = [this] { power_guard_.OnTouch(); };
  options.interrupted = [this] { return IsKeyInterrupted(); };
  std::string value;
  unsigned full = 0;
  if (android::base::ReadFileToString(brightness_file_, &value)) {
    android::base::ParseUint(android::base::Trim(value), &full);
  }
  if (full > 0) {  // without a known level the light is left alone
    options.light = [file = brightness_file_, full](Shell::Light light) {
      const unsigned level = light == Shell::Light::kFull ? full : light == Shell::Light::kDim ? full / 5 + 1 : 0;
      android::base::WriteStringToFile(std::to_string(level), file);
    };
  }
  owner_ = Shell::Start(std::move(options));
  shell_ = owner_.get();
  if (owner_ == nullptr) {
    LOG(ERROR) << "Ryu screens could not start; using the text menu";
    own_screen_ = false;
    Redraw();
    return true;
  }
  ApplyAppearance(LoadSettings());
  std::lock_guard<std::mutex> lock(updateMutex);
  PushState();
  return true;
}

void RyuRecoveryUI::SetEnableReboot(bool enabled) {
  power_guard_.SetEnabled(enabled);
  ScreenRecoveryUI::SetEnableReboot(enabled);
}

void RyuRecoveryUI::ApplyAppearance(const RecoverySettings& settings) {
  if (Shell* s = shell_) s->SetAppearance(settings);
  ApplyBrightnessPct(settings.brightness_pct, brightness_file_);
}

void RyuRecoveryUI::draw_screen_locked() {
  if (!own_screen_) ScreenRecoveryUI::draw_screen_locked();
}

void RyuRecoveryUI::update_screen_locked() {
  if (!own_screen_) return ScreenRecoveryUI::update_screen_locked();
  PushState();
}

void RyuRecoveryUI::update_progress_locked() {
  if (!own_screen_) return ScreenRecoveryUI::update_progress_locked();
  PushState();
}

void RyuRecoveryUI::PushState() {
  Shell* shell = shell_;
  if (shell == nullptr) return;
  if (battery() != shown_battery_ || charging_ != shown_charging_) {
    shown_battery_ = battery();
    shown_charging_ = charging_;
    shell->SetBattery(shown_battery_, charging_);
  }
  if (current_icon_ != INSTALLING_UPDATE && current_icon_ != ERASING) return;
  Shell::Progress p;
  p.title = current_icon_ == ERASING ? "Erasing Android" : "Installing";
  if (progressBarType == DETERMINATE) {
    p.fraction = std::clamp(progressScopeStart + progress * progressScopeSize, 0.0f, 1.0f);
  }
  {
    std::lock_guard<std::mutex> lock(work_mutex_);
    for (const std::string& l : LastLines(work_.lines, 6)) p.lines += (p.lines.empty() ? "" : "\n") + l;
  }
  shell->ShowProgress(std::move(p));
}

void RyuRecoveryUI::SetBackground(Icon icon) {
  {
    std::lock_guard<std::mutex> lock(work_mutex_);
    switch (icon) {
      case INSTALLING_UPDATE:
        work_.kind = Work::Kind::kInstall;
        work_.error = false;
        break;
      case ERASING:  // an update may erase too; then it stays an update
        if (work_.kind == Work::Kind::kNone) work_.kind = Work::Kind::kErase;
        power_guard_.SetWipeActive(true);
        break;
      case ERROR:
        work_.error = true;
        power_guard_.SetWipeActive(false);
        break;
      case NO_COMMAND:
        work_.error = false;
        power_guard_.SetWipeActive(false);
        break;
      case NONE:
        break;
    }
  }
  ScreenRecoveryUI::SetBackground(icon);
}

void RyuRecoveryUI::PrintV(const char* fmt, bool copy_to_stdout, va_list ap) {
  va_list copy;
  va_copy(copy, ap);
  std::string text;
  android::base::StringAppendV(&text, fmt, copy);
  va_end(copy);
  std::string sideload_status;
  {
    std::lock_guard<std::mutex> lock(work_mutex_);
    bool newly_ended = false;
    for (char c : text) {
      if (c != '\n') {
        partial_line_ += c;
        continue;
      }
      if (!partial_line_.empty()) {
        if (IsSideloadEndLine(partial_line_)) {
          sideload_ended_ = true;
          newly_ended = true;
        }
        work_.lines.push_back(std::move(partial_line_));
      }
      partial_line_.clear();
    }
    if (work_.lines.size() > kMaxLines) {
      work_.lines.erase(work_.lines.begin(), work_.lines.end() - kMaxLines);
    }
    if (newly_ended && sideload_screen_live_) {
      sideload_status = DescribeSideloadStatus(work_.lines, sideload_received_, sideload_ended_);
    }
  }
  if (!sideload_status.empty()) {
    if (Shell* shell = shell_) {
      shell->Post([sideload_status](Screens& s, Display&) { s.UpdateListBody(sideload_status); });
    }
  }
  ScreenRecoveryUI::PrintV(fmt, copy_to_stdout, ap);
}

void RyuRecoveryUI::NoteRefusal(const std::string& reason) {
  std::lock_guard<std::mutex> lock(work_mutex_);
  work_.refusal = reason;
}

void RyuRecoveryUI::NoteDataWiped() {
  std::lock_guard<std::mutex> lock(work_mutex_);
  work_.data_wiped = true;
  power_guard_.SetWipeActive(false);
}

Work RyuRecoveryUI::TakeWork() {
  std::lock_guard<std::mutex> lock(work_mutex_);
  Work w = std::move(work_);
  work_ = {};
  sideload_received_ = false;
  sideload_ended_ = false;
  return w;
}

size_t RyuRecoveryUI::ShowMenu(const std::vector<std::string>& headers, const std::vector<std::string>& items,
                               size_t initial_selection, bool menu_only,
                               const std::function<int(int, bool)>& key_handler, bool refreshable) {
  Shell* shell = shell_;
  if (shell == nullptr) {
    return ScreenRecoveryUI::ShowMenu(headers, items, initial_selection, menu_only, key_handler, refreshable);
  }
  constexpr auto kInterrupted = static_cast<size_t>(KeyError::INTERRUPTED);
  if (IsKeyInterrupted()) return kInterrupted;
  // Recovery only asks before erasing or restarting while its text is on.
  if (!IsTextVisible()) ShowText(true);
  if (&items == home_items_) return 0;  // RyuDevice shows the home screen itself

  MenuText menu = DescribeMenu(headers, items, menu_only);
  if (IsFailedUpdateRebootPrompt(menu) && ConsumeRebootConfirmed()) {
    return 1;  // RyuDevice already confirmed before switching the active slot
  }
  if (menu.kind == MenuText::Kind::kConfirm) {
    const auto yes = shell->Ask<bool>([menu](Screens& s, std::function<void(bool)> done) {
      s.Confirm(menu.title, menu.body, menu.items[1], std::move(done));
    });
    return yes ? (*yes ? 1 : 0) : kInterrupted;
  }
  const bool sideload = menu.kind == MenuText::Kind::kSideload;
  if (sideload) {
    std::lock_guard<std::mutex> lock(work_mutex_);
    if (work_.kind == Work::Kind::kNone) work_.kind = Work::Kind::kInstall;
    sideload_received_ = false;
    sideload_ended_ = false;
    menu.body = DescribeSideloadStatus({}, false, false);
    sideload_screen_live_ = true;
  }
  Shell::Wake why = Shell::Wake::kInterrupt;
  const auto chosen = shell->Ask<int>(
      [menu, initial_selection](Screens& s, std::function<void(int)> done) {
        s.List(menu.title, menu.body, menu.items, initial_selection, std::move(done), menu.can_go_back);
      },
      sideload ? Shell::kOnCancel : refreshable ? Shell::kOnRefresh : 0, &why);
  if (sideload) sideload_screen_live_ = false;
  if (chosen) return *chosen < 0 ? static_cast<size_t>(Device::kGoBack) : static_cast<size_t>(*chosen);
  switch (why) {
    case Shell::Wake::kRefresh:
      return static_cast<size_t>(Device::kRefresh);
    case Shell::Wake::kCancel:
      return static_cast<size_t>(Device::kDoSideload);
    case Shell::Wake::kInterrupt:
      break;
  }
  return kInterrupted;
}

size_t RyuRecoveryUI::ShowPromptWipeDataMenu(const std::vector<std::string>& headers,
                                             const std::vector<std::string>& items,
                                             const std::function<int(int, bool)>& key_handler) {
  if (shell_ == nullptr) return ScreenRecoveryUI::ShowPromptWipeDataMenu(headers, items, key_handler);
  return ShowMenu(headers, items, 0, true, key_handler, false);
}

size_t RyuRecoveryUI::ShowPromptWipeDataConfirmationMenu(const std::vector<std::string>& headers,
                                                         const std::vector<std::string>& items,
                                                         const std::function<int(int, bool)>& key_handler) {
  if (shell_ == nullptr) return ScreenRecoveryUI::ShowPromptWipeDataConfirmationMenu(headers, items, key_handler);
  return ShowMenu(headers, items, 0, true, key_handler, false);
}

void RyuRecoveryUI::ShowFile(const std::string& filename) {
  Shell* shell = shell_;
  if (shell == nullptr) return ScreenRecoveryUI::ShowFile(filename);
  std::string text;
  if (!android::base::ReadFileToString(filename, &text)) text = "Can't read " + filename;
  text = Tail(text, kMaxText);
  shell->Tell([title = android::base::Basename(filename), text](Screens& s, std::function<void()> done) {
    s.Text(title, text, std::move(done));
  });
}

// Shell reads the keys itself. Only "power seven times restarts the phone" is kept here,
// reset on touch activity and suppressed during an active wipe.
RecoveryUI::KeyAction RyuRecoveryUI::CheckKey(int key, bool is_long_press) {
  if (shell_ == nullptr) return ScreenRecoveryUI::CheckKey(key, is_long_press);
  if (key == KEY_POWER) {
    return power_guard_.OnPowerKey(is_long_press) ? REBOOT : IGNORE;
  }
  power_guard_.OnOtherKey();
  return IGNORE;
}

void RyuRecoveryUI::KeyLongPress(int key) {
  if (shell_ == nullptr) ScreenRecoveryUI::KeyLongPress(key);
}

void RyuRecoveryUI::InterruptKey() {
  ScreenRecoveryUI::InterruptKey();
  if (Shell* shell = shell_) shell->WakeUp(Shell::Wake::kInterrupt);
}

void RyuRecoveryUI::CancelWaitKey() {
  if (Shell* shell = shell_) {
    std::string sideload_status;
    {
      std::lock_guard<std::mutex> lock(work_mutex_);
      if (sideload_screen_live_) {
        sideload_received_ = true;
        sideload_status = DescribeSideloadStatus(work_.lines, sideload_received_, sideload_ended_);
      }
    }
    if (!sideload_status.empty()) {
      shell->Post([sideload_status](Screens& s, Display&) { s.UpdateListBody(sideload_status); });
    }
    return shell->WakeUp(Shell::Wake::kCancel);
  }
  ScreenRecoveryUI::CancelWaitKey();
}

}  // namespace ryu
