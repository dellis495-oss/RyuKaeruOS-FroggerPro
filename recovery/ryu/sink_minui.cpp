// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The phone's panel, through the recovery's own minui (DRM with two buffers).
#include <minui/minui.h>
#include <string.h>

#include "display.h"

namespace ryu {

namespace {

class MinuiSink : public Sink {
 public:
  MinuiSink(std::unique_ptr<GRSurface> surface, bool swap) : surface_(std::move(surface)), swap_(swap) {}
  int width() const override { return static_cast<int>(surface_->width); }
  int height() const override { return static_cast<int>(surface_->height); }

  void Present(const uint32_t* pixels, const std::vector<Rect>& changed) override {
    auto* copy = reinterpret_cast<uint32_t*>(surface_->data());
    for (const Rect& r : changed) {
      for (int y = r.y; y < r.y + r.h; ++y) {
        const uint32_t* from = pixels + static_cast<size_t>(y) * width() + r.x;
        uint32_t* to = copy + static_cast<size_t>(y) * width() + r.x;
        if (!swap_) {
          memcpy(to, from, r.w * sizeof(*to));
          continue;
        }
        for (int x = 0; x < r.w; ++x) {
          const uint32_t p = from[x];
          to[x] = (p & 0xff00ff00u) | (p >> 16 & 0xffu) | (p & 0xffu) << 16;
        }
      }
    }
    for (const Rect& r : buffers_.Next(changed, width(), height())) gr_blit(surface_.get(), r.x, r.y, r.w, r.h, r.x, r.y);
    gr_flip();
  }

 private:
  std::unique_ptr<GRSurface> surface_;
  bool swap_;  // the panel wants red first, LVGL draws blue first
  TwoBuffers buffers_;
};

}  // namespace

std::unique_ptr<Sink> CreateMinuiSink() {
  bool swap;
  switch (gr_pixel_format()) {
    case PixelFormat::RGBX:
    case PixelFormat::ABGR:
      swap = true;
      break;
    case PixelFormat::ARGB:
    case PixelFormat::BGRA:
    case PixelFormat::BGRX:
      swap = false;
      break;
    default:
      return nullptr;
  }
  const int w = gr_fb_width(), h = gr_fb_height();
  if (w <= 0 || h <= 0) return nullptr;
  auto surface = GRSurface::Create(w, h, static_cast<size_t>(w) * 4, 4);
  if (surface == nullptr) return nullptr;
  return std::make_unique<MinuiSink>(std::move(surface), swap);
}

}  // namespace ryu
