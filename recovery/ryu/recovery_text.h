// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Turns what the stock recovery says into what our screens show. No drawing, no phone access.
#pragma once

#include <atomic>
#include <optional>
#include <string>
#include <vector>

namespace ryu {

// A stock menu, ready to show.
struct MenuText {
  enum class Kind {
    kList,
    kConfirm,   // two answers, item 1 is yes
    kSideload,  // waiting for a package over USB; ends by itself when one arrives
  };
  Kind kind = Kind::kList;
  std::string title, body;
  std::vector<std::string> items;  // same order as the stock menu
  bool can_go_back = true;         // the caller only understands its own items
};
MenuText DescribeMenu(const std::vector<std::string>& headers, const std::vector<std::string>& items,
                      bool menu_only);

bool IsFailedUpdateRebootPrompt(const MenuText& menu);

// What happened since the home screen was last shown.
struct Work {
  enum class Kind { kNone, kInstall, kErase };
  Kind kind = Kind::kNone;
  bool error = false;       // recovery showed its error state last
  bool data_wiped = false;  // for kErase
  std::string refusal;      // why an update was refused; "" if it was not
  std::vector<std::string> lines;  // printed meanwhile
};
struct ResultText {
  std::string title, headline, body;
};
std::optional<ResultText> DescribeResult(const Work& work);  // nothing if there is nothing to say

// Updates whether an unfinished/failed update warning remains active after a Work event.
bool UpdateInProgressAfter(bool before, const Work& work);

// Status body for the sideload screen as the service progresses or finishes.
std::string DescribeSideloadStatus(const std::vector<std::string>& lines, bool package_received,
                                   bool service_ended);

std::vector<std::string> LastLines(const std::vector<std::string>& lines, size_t n);
std::string Tail(const std::string& text, size_t max);  // from the start of a line

// Tracks consecutive power-key presses for the 7-press emergency reboot.
// Resets on non-power keys and on touch activity; suppressed during an active wipe.
class PowerRebootGuard {
 public:
  static constexpr int kTriggerCount = 7;
  void SetEnabled(bool enabled) { enabled_ = enabled; }
  void SetWipeActive(bool active) {
    wipe_active_ = active;
    if (active) count_ = 0;
  }
  void Reset() { count_ = 0; }
  void OnTouch() { count_ = 0; }
  void OnOtherKey() { count_ = 0; }
  bool OnPowerKey(bool is_long_press) {
    if (is_long_press) return false;
    if (!enabled_ || wipe_active_) {
      count_ = 0;
      return false;
    }
    const int n = ++count_;
    if (n >= kTriggerCount) {
      count_ = 0;
      return true;
    }
    return false;
  }
  int count() const { return count_; }
  bool wipe_active() const { return wipe_active_; }
  bool enabled() const { return enabled_; }

 private:
  std::atomic<bool> enabled_{ true };
  std::atomic<bool> wipe_active_{ false };
  std::atomic<int> count_{ 0 };
};

}  // namespace ryu
