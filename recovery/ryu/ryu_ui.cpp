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
  std::lock_guard<std::mutex> lock(updateMutex);
  PushState();
  return true;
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
        break;
      case ERROR:
        work_.error = true;
        break;
      case NO_COMMAND:
        work_.error = false;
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
  {
    std::lock_guard<std::mutex> lock(work_mutex_);
    for (char c : text) {
      if (c != '\n') {
        partial_line_ += c;
        continue;
      }
      if (!partial_line_.empty()) work_.lines.push_back(std::move(partial_line_));
      partial_line_.clear();
    }
    if (work_.lines.size() > kMaxLines) {
      work_.lines.erase(work_.lines.begin(), work_.lines.end() - kMaxLines);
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
}

Work RyuRecoveryUI::TakeWork() {
  std::lock_guard<std::mutex> lock(work_mutex_);
  Work w = std::move(work_);
  work_ = {};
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

  const MenuText menu = DescribeMenu(headers, items, menu_only);
  if (menu.kind == MenuText::Kind::kConfirm) {
    const auto yes = shell->Ask<bool>([menu](Screens& s, std::function<void(bool)> done) {
      s.Confirm(menu.title, menu.body, menu.items[1], std::move(done));
    });
    return yes ? (*yes ? 1 : 0) : kInterrupted;
  }
  const bool sideload = menu.kind == MenuText::Kind::kSideload;
  Shell::Wake why = Shell::Wake::kInterrupt;
  const auto chosen = shell->Ask<int>(
      [menu, initial_selection](Screens& s, std::function<void(int)> done) {
        s.List(menu.title, menu.body, menu.items, initial_selection, std::move(done), menu.can_go_back);
      },
      sideload ? Shell::kOnCancel : refreshable ? Shell::kOnRefresh : 0, &why);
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

// Shell reads the keys itself. Only "power seven times restarts the phone" is kept from here.
RecoveryUI::KeyAction RyuRecoveryUI::CheckKey(int key, bool is_long_press) {
  const KeyAction action = ScreenRecoveryUI::CheckKey(key, is_long_press);
  if (shell_ == nullptr || action == REBOOT) return action;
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
  if (Shell* shell = shell_) return shell->WakeUp(Shell::Wake::kCancel);
  ScreenRecoveryUI::CancelWaitKey();
}

}  // namespace ryu
