// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Turns the touch panel's Linux input events into "finger at x, y" and "finger lifted".
//
// The stock recovery only reports a move once both X and Y have changed. A straight slide changes
// X alone, so the erase slide would stick. Only the first finger counts.
#pragma once

#include <linux/input.h>

#include <functional>

namespace ryu {

class TouchReader {
 public:
  using Callback = std::function<void(int x, int y, bool down)>;
  TouchReader(int width, int height, Callback callback);
  void SetRange(int min_x, int max_x, int min_y, int max_y);
  void Feed(const input_event& ev);

 private:
  int width_, height_;
  Callback callback_;
  int min_x_ = 0, max_x_ = 0, min_y_ = 0, max_y_ = 0;
  int slot_ = 0, raw_x_ = 0, raw_y_ = 0;
  bool down_ = false, reported_ = false, changed_ = false, dropped_ = false;
};

}  // namespace ryu
