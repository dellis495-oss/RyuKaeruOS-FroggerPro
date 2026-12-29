// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "touch_reader.h"

#include <algorithm>

namespace ryu {

TouchReader::TouchReader(int width, int height, Callback callback)
    : width_(width), height_(height), callback_(std::move(callback)), max_x_(width - 1), max_y_(height - 1) {}

void TouchReader::SetRange(int min_x, int max_x, int min_y, int max_y) {
  if (max_x > min_x) min_x_ = min_x, max_x_ = max_x;
  if (max_y > min_y) min_y_ = min_y, max_y_ = max_y;
}

static int Scale(int raw, int lo, int hi, int size) {
  const long long v = (static_cast<long long>(raw) - lo) * size / (static_cast<long long>(hi) - lo + 1);
  return static_cast<int>(std::clamp<long long>(v, 0, size - 1));
}

void TouchReader::Feed(const input_event& ev) {
  auto send = [this] {
    callback_(Scale(raw_x_, min_x_, max_x_, width_), Scale(raw_y_, min_y_, max_y_, height_), down_);
    reported_ = down_;
    changed_ = false;
  };
  if (ev.type == EV_SYN && ev.code == SYN_DROPPED) {
    // The kernel lost events. Lift the finger and ignore it until a new one lands.
    dropped_ = true;
    down_ = false;
    if (reported_) send();
    return;
  }
  if (ev.type == EV_SYN && ev.code == SYN_REPORT) {
    if (down_ ? (changed_ || !reported_) : reported_) send();
    return;
  }
  if (ev.type != EV_ABS) return;
  if (ev.code == ABS_MT_SLOT) slot_ = ev.value;
  if (slot_ != 0) return;
  switch (ev.code) {
    case ABS_MT_TRACKING_ID:
      down_ = ev.value >= 0;
      if (down_) dropped_ = false;
      break;
    case ABS_MT_POSITION_X:
      if (dropped_) return;
      raw_x_ = ev.value;
      changed_ = true;
      break;
    case ABS_MT_POSITION_Y:
      if (dropped_) return;
      raw_y_ = ev.value;
      changed_ = true;
      break;
  }
}

}  // namespace ryu
