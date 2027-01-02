// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Runs the screens on their own thread, and lets recovery's threads ask questions and wait.
#pragma once

#include <linux/input.h>

#include <chrono>
#include <condition_variable>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <thread>
#include <utility>
#include <vector>

#include "display.h"
#include "screens.h"
#include "touch_reader.h"

namespace ryu {

class Shell {
 public:
  enum class Light { kOff, kDim, kFull };
  struct Options {
    std::function<std::unique_ptr<Sink>()> sink;  // called on the screen thread
    std::string res_dir;
    std::string input_dir;               // "" = no keys or touch panel of our own (tests)
    std::string screenshot_dir;          // "" = no screenshots
    std::function<void(Light)> light;    // called on the screen thread
    std::function<void()> on_touch;      // called on the screen thread on touch activity
    std::function<bool()> interrupted;   // recovery's own "stop waiting" flag
    int dim_after_ms = 120000;
    int off_after_ms = 240000;
  };
  // nullptr if the screen or the fonts cannot be used.
  static std::unique_ptr<Shell> Start(Options options);
  ~Shell();

  enum class Wake { kInterrupt, kRefresh, kCancel };
  enum : unsigned { kOnRefresh = 1, kOnCancel = 2 };

  // Shows a screen and waits for its answer. No answer means it was woken: see *why. Interrupts
  // always wake it; a refresh or a cancel only if asked for. Any thread may ask; one at a time.
  template <typename T>
  std::optional<T> Ask(const std::function<void(Screens&, std::function<void(T)>)>& show,
                       unsigned wake_on = 0, Wake* why = nullptr) {
    auto answer = std::make_shared<std::optional<T>>();
    Wait(
        [this, show, answer](Screens& s, uint64_t id) {
          show(s, [this, answer, id](T v) {
            Finish(id, [&] { *answer = std::move(v); });
          });
        },
        wake_on, why);
    std::lock_guard<std::mutex> lock(mutex_);
    return *answer;
  }
  void Tell(const std::function<void(Screens&, std::function<void()>)>& show);  // waits for "ok"

  struct Progress {
    std::string title, detail;
    float fraction = -1;
    std::string lines;
  };
  void ShowProgress(Progress p);  // never waits; only the newest is drawn; ignored during Ask
  void SetBattery(int percent, bool charging);
  void SetAppearance(const RecoverySettings& settings);
  std::pair<int, int> panel() const { return { display_->width(), display_->height() }; }
  void WakeUp(Wake why);  // kCancel is remembered for a moment, for a question about to be asked
  void Post(std::function<void(Screens&, Display&)> f);

  void HandleInput(const input_event& ev);  // screen thread only; public for tests

 private:
  explicit Shell(Options options);
  void Wait(const std::function<void(Screens&, uint64_t)>& show, unsigned wake_on, Wake* why);
  void Finish(uint64_t id, const std::function<void()>& store);
  void Run(std::function<void(bool)> started);
  void ScanInput();
  void Signal();
  bool Swallow(bool down, bool* pending);
  void SetLight(Light light);
  void Screenshot();

  Options opt_;
  std::thread thread_;
  int event_fd_ = -1;

  std::mutex ask_mutex_;  // one question at a time
  std::mutex mutex_;      // everything below
  std::condition_variable cond_;
  std::vector<std::function<void(Screens&, Display&)>> queue_;
  std::optional<Progress> progress_;
  bool stop_ = false;
  uint64_t question_ = 0;  // 0 = none
  uint64_t last_question_ = 0;
  bool answered_ = false;
  unsigned woken_ = 0;
  std::optional<std::chrono::steady_clock::time_point> cancel_at_;

  // Screen thread only.
  struct Input {
    int fd;
    std::unique_ptr<TouchReader> touch;
  };
  std::map<std::string, Input> inputs_;
  std::unique_ptr<Display> display_;
  std::unique_ptr<Screens> screens_;
  Light light_ = Light::kFull;
  std::chrono::steady_clock::time_point active_at_;
  bool swallow_touch_ = false, swallow_key_ = false;
  bool power_down_ = false, volume_down_ = false;
  bool both_ = false;  // power + volume down: a screenshot, until both are up again
};

}  // namespace ryu
