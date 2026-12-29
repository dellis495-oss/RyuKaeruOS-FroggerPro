// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The screen, drawn by LVGL into normal memory. Only changed areas are drawn and passed on.
// Everything here belongs to one thread: the one that created the Display.
#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace ryu {

struct Rect {
  int x, y, w, h;
};

// Where finished pixels go: the phone's panel, or nothing in tests.
class Sink {
 public:
  virtual ~Sink() = default;
  virtual int width() const = 0;
  virtual int height() const = 0;
  // pixels are 0xXXRRGGBB, width() per row; only the rectangles changed since the last call.
  virtual void Present(const uint32_t* pixels, const std::vector<Rect>& changed) = 0;
};

// A panel with two buffers shows them in turn, so each frame must also repeat what changed in the
// frame before. Next() returns everything to copy into the buffer that is about to be shown.
class TwoBuffers {
 public:
  std::vector<Rect> Next(const std::vector<Rect>& changed, int w, int h);

 private:
  int frames_ = 0;
  std::vector<Rect> last_;
};

std::unique_ptr<Sink> CreateMinuiSink();  // needs gr_init() first; nullptr if it cannot be used
std::unique_ptr<Sink> CreateOffscreenSink(int w, int h);

class Display {
 public:
  static std::unique_ptr<Display> Create(std::unique_ptr<Sink> sink);  // one at a time
  ~Display();
  Display(const Display&) = delete;
  Display& operator=(const Display&) = delete;

  void Touch(int x, int y, bool down);
  uint32_t Tick();  // draws what changed; returns milliseconds until it needs another call
  int width() const { return sink_->width(); }
  int height() const { return sink_->height(); }
  void Repaint();   // sends the whole picture again, without drawing it again
  void DrawNow();   // draws what changed at once
  bool SavePng(const std::string& path) const;
  size_t pixels_drawn_last_tick() const { return drawn_; }

 private:
  struct Impl;
  explicit Display(std::unique_ptr<Sink> sink);
  std::unique_ptr<Sink> sink_;
  std::unique_ptr<Impl> impl_;
  size_t drawn_ = 0;
};

}  // namespace ryu
