// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "shell.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <stdio.h>
#include <sys/eventfd.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <future>

namespace ryu {

using Clock = std::chrono::steady_clock;
using std::chrono::milliseconds;

std::unique_ptr<Shell> Shell::Start(Options options) {
  std::unique_ptr<Shell> s(new Shell(std::move(options)));
  std::promise<bool> started;
  s->thread_ = std::thread(&Shell::Run, s.get(), [&started](bool ok) { started.set_value(ok); });
  if (!started.get_future().get()) return nullptr;
  return s;
}

Shell::Shell(Options options) : opt_(std::move(options)), event_fd_(eventfd(0, EFD_CLOEXEC | EFD_NONBLOCK)) {}

Shell::~Shell() {
  {
    std::lock_guard<std::mutex> lock(mutex_);
    stop_ = true;
  }
  Signal();
  if (thread_.joinable()) thread_.join();
  close(event_fd_);
}

void Shell::Signal() {
  const uint64_t one = 1;
  if (write(event_fd_, &one, sizeof(one)) < 0) return;  // full means the thread is already woken
}

void Shell::Post(std::function<void(Screens&, Display&)> f) {
  {
    std::lock_guard<std::mutex> lock(mutex_);
    queue_.push_back(std::move(f));
  }
  Signal();
}

void Shell::Wait(const std::function<void(Screens&, uint64_t)>& show, unsigned wake_on, Wake* why) {
  std::lock_guard<std::mutex> turn(ask_mutex_);
  std::unique_lock<std::mutex> lock(mutex_);
  auto interrupted = [this] { return opt_.interrupted && opt_.interrupted(); };
  Wake reason = Wake::kInterrupt;
  const bool cancelled = (wake_on & kOnCancel) != 0 && cancel_at_ && Clock::now() - *cancel_at_ < std::chrono::seconds(5);
  if ((wake_on & kOnCancel) != 0) cancel_at_.reset();
  if (cancelled) {
    reason = Wake::kCancel;
  } else if (!interrupted()) {
    const uint64_t id = question_ = ++last_question_;
    answered_ = false;
    woken_ = 0;
    progress_.reset();
    queue_.push_back([this, show, id](Screens& s, Display&) {
      {
        std::lock_guard<std::mutex> l(mutex_);
        if (question_ != id) return;
      }
      active_at_ = Clock::now();
      SetLight(Light::kFull);
      show(s, id);
    });
    Signal();
    cond_.wait(lock, [&] { return answered_ || interrupted() || (woken_ & wake_on) != 0; });
    question_ = 0;
    if (answered_) return;
    if (!interrupted()) reason = (woken_ & wake_on & kOnCancel) != 0 ? Wake::kCancel : Wake::kRefresh;
    queue_.push_back([](Screens& s, Display&) { s.Cancel(); });
    Signal();
  }
  if (why != nullptr) *why = reason;
}

void Shell::Finish(uint64_t id, const std::function<void()>& store) {
  std::lock_guard<std::mutex> lock(mutex_);
  if (question_ != id || answered_) return;
  store();
  answered_ = true;
  cond_.notify_all();
}

void Shell::Tell(const std::function<void(Screens&, std::function<void()>)>& show) {
  Ask<bool>([show](Screens& s, std::function<void(bool)> done) { show(s, [done] { done(true); }); });
}

void Shell::WakeUp(Wake why) {
  std::lock_guard<std::mutex> lock(mutex_);
  if (why == Wake::kRefresh) woken_ |= kOnRefresh;
  if (why == Wake::kCancel) {
    woken_ |= kOnCancel;
    if (question_ == 0) cancel_at_ = Clock::now();
  }
  cond_.notify_all();
}

void Shell::ShowProgress(Progress p) {
  {
    std::lock_guard<std::mutex> lock(mutex_);
    if (question_ != 0) return;
    progress_ = std::move(p);
  }
  Signal();
}

void Shell::SetBattery(int percent, bool charging) {
  Post([percent, charging](Screens& s, Display&) { s.SetBattery(percent, charging); });
}

void Shell::SetAppearance(const RecoverySettings& settings) {
  Post([settings](Screens& s, Display&) { s.SetAppearance(settings); });
}

void Shell::SetLight(Light light) {
  if (light == light_) return;
  light_ = light;
  if (opt_.light) opt_.light(light);
}

// The press that lights the screen again must not press anything. True: ignore this event.
bool Shell::Swallow(bool down, bool* pending) {
  active_at_ = Clock::now();
  if (light_ == Light::kOff && down) *pending = true;
  SetLight(Light::kFull);
  if (!*pending) return false;
  if (!down) *pending = false;
  return true;
}

void Shell::HandleInput(const input_event& ev) {
  if (ev.type != EV_KEY || ev.value == 2) return;
  NavKey key;
  switch (ev.code) {
    case KEY_VOLUMEUP:
    case KEY_UP:
      key = NavKey::kUp;
      break;
    case KEY_VOLUMEDOWN:
    case KEY_DOWN:
      key = NavKey::kDown;
      break;
    case KEY_POWER:
    case KEY_ENTER:
      key = NavKey::kSelect;
      break;
    default:
      return;
  }
  const bool down = ev.value != 0;
  if (ev.code == KEY_POWER) power_down_ = down;
  if (ev.code == KEY_VOLUMEDOWN) volume_down_ = down;
  if (!both_ && power_down_ && volume_down_ && !opt_.screenshot_dir.empty()) {
    both_ = true;
    swallow_key_ = false;
    active_at_ = Clock::now();
    SetLight(Light::kFull);
    screens_->ReleaseKeys();
    Screenshot();
    return;
  }
  if (both_) {
    both_ = power_down_ || volume_down_;
    return;
  }
  if (!Swallow(down, &swallow_key_)) screens_->Key(key, down);
}

void Shell::Screenshot() {
  screens_->Toast("");
  display_->DrawNow();
  mkdir(opt_.screenshot_dir.c_str(), 0755);
  for (int i = 1; i <= 99; ++i) {
    char name[32];
    snprintf(name, sizeof(name), "/ryu-%02d.png", i);
    const std::string path = opt_.screenshot_dir + name;
    if (access(path.c_str(), F_OK) == 0) continue;
    if (!display_->SavePng(path)) break;
    chmod(path.c_str(), 0644);
    screens_->Toast("Screenshot saved until you restart");
    return;
  }
  screens_->Toast("The screenshot could not be saved");
}

// The touch driver may load after recovery has started, so keep looking for new devices.
void Shell::ScanInput() {
  DIR* dir = opendir(opt_.input_dir.c_str());
  if (dir == nullptr) return;
  while (const dirent* e = readdir(dir)) {
    const std::string name = e->d_name;
    if (name.rfind("event", 0) != 0 || inputs_.count(name) != 0) continue;
    const int fd = open((opt_.input_dir + "/" + name).c_str(), O_RDONLY | O_NONBLOCK | O_CLOEXEC);
    if (fd < 0) continue;
    uint8_t keys[KEY_MAX / 8 + 1] = {}, abs[ABS_MAX / 8 + 1] = {};
    ioctl(fd, EVIOCGBIT(EV_KEY, sizeof(keys)), keys);
    ioctl(fd, EVIOCGBIT(EV_ABS, sizeof(abs)), abs);
    auto has = [](const uint8_t* bits, int n) { return (bits[n / 8] >> (n % 8) & 1) != 0; };
    Input in{ fd, nullptr };
    if (has(abs, ABS_MT_POSITION_X) && has(abs, ABS_MT_POSITION_Y)) {
      in.touch = std::make_unique<TouchReader>(display_->width(), display_->height(), [this](int x, int y, bool down) {
        if (opt_.on_touch) opt_.on_touch();
        if (!Swallow(down, &swallow_touch_)) display_->Touch(x, y, down);
      });
      input_absinfo ax = {}, ay = {};
      if (ioctl(fd, EVIOCGABS(ABS_MT_POSITION_X), &ax) == 0 && ioctl(fd, EVIOCGABS(ABS_MT_POSITION_Y), &ay) == 0)
        in.touch->SetRange(ax.minimum, ax.maximum, ay.minimum, ay.maximum);
    } else if (!has(keys, KEY_POWER) && !has(keys, KEY_VOLUMEUP) && !has(keys, KEY_VOLUMEDOWN)) {
      close(fd);
      in.fd = -1;  // seen, not interesting
    }
    inputs_.emplace(name, std::move(in));
  }
  closedir(dir);
}

void Shell::Run(std::function<void(bool)> started) {
  display_ = Display::Create(opt_.sink());
  if (display_ != nullptr) screens_ = Screens::Create(display_.get(), opt_.res_dir);
  const bool ok = screens_ != nullptr;
  active_at_ = Clock::now();
  started(ok);

  // The panel may drop a picture that arrives while it starts, and a still screen is not drawn again.
  // Seen once on the phone as a white screen (2026-12-29).
  std::vector<Clock::time_point> repaint_at;
  // Often at first: the panel showed white for up to a second, until the redraw at 1000 ms.
  for (int ms : { 10000, 3000 }) repaint_at.push_back(active_at_ + milliseconds(ms));
  for (int ms = 1500; ms > 0; ms -= 100) repaint_at.push_back(active_at_ + milliseconds(ms));
  Clock::time_point scan_at = active_at_;
  while (ok) {
    std::vector<std::function<void(Screens&, Display&)>> todo;
    std::optional<Progress> progress;
    {
      std::lock_guard<std::mutex> lock(mutex_);
      if (stop_) break;
      todo.swap(queue_);
      progress.swap(progress_);
    }
    for (const auto& f : todo) f(*screens_, *display_);
    if (progress) {
      active_at_ = Clock::now();
      SetLight(Light::kFull);
      screens_->Progress(progress->title, progress->detail, progress->fraction, progress->lines);
    }
    if (!opt_.input_dir.empty() && Clock::now() >= scan_at) {
      ScanInput();
      scan_at = Clock::now() + std::chrono::seconds(2);
    }
    int64_t wait = std::min<int64_t>(display_->Tick(), 1000);
    if (!repaint_at.empty()) {
      if (Clock::now() >= repaint_at.back()) {
        repaint_at.pop_back();
        display_->Repaint();
      }
      wait = std::min<int64_t>(wait, 50);
    }

    const int64_t idle = std::chrono::duration_cast<milliseconds>(Clock::now() - active_at_).count();
    if (idle >= opt_.off_after_ms) {
      SetLight(Light::kOff);
    } else if (idle >= opt_.dim_after_ms) {
      SetLight(Light::kDim);
      wait = std::min(wait, opt_.off_after_ms - idle);
    } else {
      wait = std::min(wait, opt_.dim_after_ms - idle);
    }

    std::vector<pollfd> fds{ { event_fd_, POLLIN, 0 } };
    std::vector<std::string> names{ "" };
    for (const auto& [name, in] : inputs_) {
      if (in.fd < 0) continue;
      fds.push_back({ in.fd, POLLIN, 0 });
      names.push_back(name);
    }
    if (poll(fds.data(), fds.size(), static_cast<int>(wait)) <= 0) continue;
    if (fds[0].revents != 0) {
      uint64_t n;
      if (read(event_fd_, &n, sizeof(n)) < 0) continue;
    }
    for (size_t i = 1; i < fds.size(); ++i) {
      if (fds[i].revents == 0) continue;
      Input& in = inputs_.at(names[i]);
      input_event ev[64];
      ssize_t n;
      while ((n = read(in.fd, ev, sizeof(ev))) > 0) {
        for (size_t k = 0; k < n / sizeof(ev[0]); ++k) {
          if (in.touch != nullptr) {
            in.touch->Feed(ev[k]);
          } else {
            HandleInput(ev[k]);
          }
        }
      }
      if (n == 0 || (errno != EAGAIN && errno != EINTR)) {  // the device went away
        close(in.fd);
        inputs_.erase(names[i]);
      }
    }
  }
  for (const auto& [name, in] : inputs_)
    if (in.fd >= 0) close(in.fd);
  screens_.reset();
  display_.reset();
}

}  // namespace ryu
