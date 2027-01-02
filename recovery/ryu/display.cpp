// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "display.h"

#include <lvgl.h>
#include <png.h>
#include <stdlib.h>
#include <time.h>

#include <algorithm>

namespace ryu {

namespace {

uint32_t NowMs() {
  timespec t;
  clock_gettime(CLOCK_MONOTONIC, &t);
  return static_cast<uint32_t>(t.tv_sec * 1000ull + t.tv_nsec / 1000000);
}

class OffscreenSink : public Sink {
 public:
  OffscreenSink(int w, int h) : w_(w), h_(h) {}
  int width() const override { return w_; }
  int height() const override { return h_; }
  void Present(const uint32_t*, const std::vector<Rect>&) override {}

 private:
  int w_, h_;
};

}  // namespace

std::vector<Rect> TwoBuffers::Next(const std::vector<Rect>& changed, int w, int h) {
  std::vector<Rect> out;
  if (frames_ < 2) {
    ++frames_;
    out = { { 0, 0, w, h } };
  } else {
    out = changed;
    out.insert(out.end(), last_.begin(), last_.end());
  }
  last_ = changed;
  return out;
}

std::unique_ptr<Sink> CreateOffscreenSink(int w, int h) { return std::make_unique<OffscreenSink>(w, h); }

struct Display::Impl {
  uint32_t* pixels = nullptr;
  size_t bytes = 0;
  lv_display_t* disp = nullptr;
  lv_indev_t* indev = nullptr;
  lv_point_t point = {};
  bool down = false;
  std::vector<Rect> changed;
  ~Impl() { free(pixels); }
};

std::unique_ptr<Display> Display::Create(std::unique_ptr<Sink> sink) {
  if (sink == nullptr || sink->width() <= 0 || sink->height() <= 0 || lv_is_initialized()) return nullptr;
  std::unique_ptr<Display> d(new Display(std::move(sink)));
  if (d->impl_->disp == nullptr) return nullptr;
  return d;
}

Display::Display(std::unique_ptr<Sink> sink) : sink_(std::move(sink)), impl_(std::make_unique<Impl>()) {
  const int w = sink_->width(), h = sink_->height();
  lv_init();
  lv_tick_set_cb(NowMs);
  // LVGL works out its own row length, so ask instead of assuming width * 4.
  const uint32_t stride = lv_draw_buf_width_to_stride(w, LV_COLOR_FORMAT_XRGB8888);
  impl_->bytes = static_cast<size_t>(stride) * h;
  if (stride != static_cast<uint32_t>(w) * 4 ||
      posix_memalign(reinterpret_cast<void**>(&impl_->pixels), 64, impl_->bytes) != 0) {
    impl_->pixels = nullptr;
    return;
  }
  std::fill_n(impl_->pixels, impl_->bytes / 4, 0xff000000u);

  lv_display_t* disp = lv_display_create(w, h);
  lv_display_set_color_format(disp, LV_COLOR_FORMAT_XRGB8888);
  lv_display_set_buffers(disp, impl_->pixels, nullptr, impl_->bytes, LV_DISPLAY_RENDER_MODE_DIRECT);
  lv_display_set_user_data(disp, this);
  lv_display_set_flush_cb(disp, [](lv_display_t* dp, const lv_area_t* a, uint8_t*) {
    auto* self = static_cast<Display*>(lv_display_get_user_data(dp));
    const Rect r{ a->x1, a->y1, lv_area_get_width(a), lv_area_get_height(a) };
    self->impl_->changed.push_back(r);
    self->drawn_ += static_cast<size_t>(r.w) * r.h;
    if (lv_display_flush_is_last(dp)) {
      self->sink_->Present(self->impl_->pixels, self->impl_->changed);
      self->impl_->changed.clear();
    }
    lv_display_flush_ready(dp);
  });
  impl_->indev = lv_indev_create();
  lv_indev_set_type(impl_->indev, LV_INDEV_TYPE_POINTER);
  lv_indev_set_display(impl_->indev, disp);
  lv_indev_set_user_data(impl_->indev, this);
  lv_indev_set_mode(impl_->indev, LV_INDEV_MODE_EVENT);  // read in Touch(), never skipped
  lv_indev_set_read_cb(impl_->indev, [](lv_indev_t* in, lv_indev_data_t* data) {
    auto* self = static_cast<Display*>(lv_indev_get_user_data(in));
    data->point = self->impl_->point;
    data->state = self->impl_->down ? LV_INDEV_STATE_PRESSED : LV_INDEV_STATE_RELEASED;
  });
  impl_->disp = disp;
}

Display::~Display() { lv_deinit(); }

void Display::Touch(int x, int y, bool down) {
  impl_->point = { x, y };
  impl_->down = down;
  lv_indev_read(impl_->indev);
}

uint32_t Display::Tick() {
  drawn_ = 0;
  // Keeps scrolling and long presses going while the finger rests or a list glides.
  lv_indev_read(impl_->indev);
  return lv_timer_handler();
}

void Display::Repaint() { sink_->Present(impl_->pixels, { { 0, 0, width(), height() } }); }

void Display::DrawNow() { lv_refr_now(impl_->disp); }

bool Display::SavePng(const std::string& path) const {
  png_image img = {};
  img.version = PNG_IMAGE_VERSION;
  img.width = width();
  img.height = height();
  img.format = PNG_FORMAT_RGB;
  img.flags = PNG_IMAGE_FLAG_FAST;  // the screen stands still meanwhile
  std::vector<uint8_t> rgb;
  rgb.reserve(static_cast<size_t>(width()) * height() * 3);
  for (size_t i = 0; i < static_cast<size_t>(width()) * height(); ++i) {
    const uint32_t p = impl_->pixels[i];
    for (int s : { 16, 8, 0 }) rgb.push_back(p >> s & 0xff);
  }
  return png_image_write_to_file(&img, path.c_str(), 0, rgb.data(), 0, nullptr) != 0;
}

}  // namespace ryu
