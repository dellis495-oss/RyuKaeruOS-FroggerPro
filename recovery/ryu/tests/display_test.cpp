// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "display.h"

#include <gtest/gtest.h>
#include <lvgl.h>
#include <png.h>
#include <unistd.h>

#include <chrono>
#include <thread>

#include "touch_reader.h"

using namespace ryu;

static void Settle(Display* d) {
  for (int i = 0; i < 5; ++i) {
    d->Tick();
    std::this_thread::sleep_for(std::chrono::milliseconds(10));
  }
}

TEST(Display, DrawsOnlyWhatChanged) {
  auto d = Display::Create(CreateOffscreenSink(1260, 2800));
  ASSERT_NE(nullptr, d);
  lv_obj_t* box = lv_obj_create(lv_screen_active());
  lv_obj_set_pos(box, 100, 100);
  lv_obj_set_size(box, 300, 100);
  Settle(d.get());
  d->Tick();
  EXPECT_EQ(0u, d->pixels_drawn_last_tick());
  lv_obj_set_style_bg_color(box, lv_color_hex(0xff0000), 0);
  lv_obj_set_style_bg_opa(box, LV_OPA_COVER, 0);
  std::this_thread::sleep_for(std::chrono::milliseconds(20));
  d->Tick();
  EXPECT_GE(d->pixels_drawn_last_tick(), 300u * 100);
  EXPECT_LT(d->pixels_drawn_last_tick(), 1260u * 2800 / 20);
}

TEST(Display, SavesPng) {
  auto d = Display::Create(CreateOffscreenSink(1260, 2800));
  lv_obj_set_style_bg_color(lv_screen_active(), lv_color_hex(0x123456), 0);
  lv_obj_set_style_bg_opa(lv_screen_active(), LV_OPA_COVER, 0);
  Settle(d.get());
  const std::string path = "/tmp/ryu-display-" + std::to_string(getpid()) + ".png";
  ASSERT_TRUE(d->SavePng(path));
  png_image img = {};
  img.version = PNG_IMAGE_VERSION;
  ASSERT_TRUE(png_image_begin_read_from_file(&img, path.c_str()));
  EXPECT_EQ(1260u, img.width);
  EXPECT_EQ(2800u, img.height);
  img.format = PNG_FORMAT_RGB;
  std::vector<uint8_t> px(PNG_IMAGE_SIZE(img));
  ASSERT_TRUE(png_image_finish_read(&img, nullptr, px.data(), 0, nullptr));
  EXPECT_EQ(0x12, px[0]);
  EXPECT_EQ(0x34, px[1]);
  EXPECT_EQ(0x56, px[2]);
  unlink(path.c_str());
}

TEST(Display, CanBeCreatedAgain) {
  for (int i = 0; i < 2; ++i) {
    auto d = Display::Create(CreateOffscreenSink(100, 100));
    ASSERT_NE(nullptr, d);
    d->Tick();
  }
}

// Every buffer of a two-buffer panel must end up with the same picture.
class TwoBufferSink : public Sink {
 public:
  int width() const override { return 200; }
  int height() const override { return 200; }
  void Present(const uint32_t* px, const std::vector<Rect>& changed) override {
    std::vector<uint32_t>& back = buf[presents++ % 2];
    for (const Rect& r : both.Next(changed, width(), height()))
      for (int y = r.y; y < r.y + r.h; ++y)
        for (int x = r.x; x < r.x + r.w; ++x) back[y * 200 + x] = px[y * 200 + x];
    ASSERT_TRUE(std::equal(back.begin(), back.end(), px));
  }
  int presents = 0;
  std::vector<uint32_t> buf[2] = { std::vector<uint32_t>(40000, 7), std::vector<uint32_t>(40000, 9) };
  TwoBuffers both;
};

TEST(Display, BothPanelBuffersStayComplete) {
  auto sink = std::make_unique<TwoBufferSink>();
  auto* s = sink.get();
  auto d = Display::Create(std::move(sink));
  lv_obj_t* box = lv_obj_create(lv_screen_active());
  lv_obj_set_size(box, 20, 20);
  for (int i = 0; i < 12; ++i) {
    lv_obj_set_pos(box, i * 13, (i * 37) % 170);
    lv_obj_set_style_bg_color(box, lv_color_hex(0x102030 * i), 0);
    lv_obj_set_style_bg_opa(box, LV_OPA_COVER, 0);
    std::this_thread::sleep_for(std::chrono::milliseconds(12));
    d->Tick();
  }
  EXPECT_GE(s->presents, 10);
}

struct Seen {
  int x, y;
  bool down;
  bool operator==(const Seen& o) const { return x == o.x && y == o.y && down == o.down; }
};

class Touch : public testing::Test {
 protected:
  void Send(int type, int code, int value) {
    input_event e = {};
    e.type = type;
    e.code = code;
    e.value = value;
    reader.Feed(e);
  }
  void Syn() { Send(EV_SYN, SYN_REPORT, 0); }
  std::vector<Seen> seen;
  TouchReader reader{ 1260, 2800, [this](int x, int y, bool d) { seen.push_back({ x, y, d }); } };
  void SetUp() override { reader.SetRange(0, 12599, 0, 27999); }  // ten steps per pixel
};

TEST_F(Touch, StraightSlideIsReported) {
  Send(EV_ABS, ABS_MT_TRACKING_ID, 5);
  Send(EV_ABS, ABS_MT_POSITION_X, 1000);
  Send(EV_ABS, ABS_MT_POSITION_Y, 5000);
  Syn();
  Send(EV_ABS, ABS_MT_POSITION_X, 2000);  // X only
  Syn();
  Send(EV_ABS, ABS_MT_TRACKING_ID, -1);
  Syn();
  EXPECT_EQ((std::vector<Seen>{ { 100, 500, true }, { 200, 500, true }, { 200, 500, false } }), seen);
}
TEST_F(Touch, SecondTapAtTheSamePlace) {  // the panel does not repeat unchanged positions
  Send(EV_ABS, ABS_MT_TRACKING_ID, 5);
  Send(EV_ABS, ABS_MT_POSITION_X, 1000);
  Send(EV_ABS, ABS_MT_POSITION_Y, 5000);
  Syn();
  Send(EV_ABS, ABS_MT_TRACKING_ID, -1);
  Syn();
  seen.clear();
  Send(EV_ABS, ABS_MT_TRACKING_ID, 6);
  Syn();
  EXPECT_EQ((std::vector<Seen>{ { 100, 500, true } }), seen);
}
TEST_F(Touch, OtherFingersAreIgnored) {
  Send(EV_ABS, ABS_MT_SLOT, 1);
  Send(EV_ABS, ABS_MT_TRACKING_ID, 9);
  Send(EV_ABS, ABS_MT_POSITION_X, 1000);
  Send(EV_ABS, ABS_MT_POSITION_Y, 1000);
  Syn();
  EXPECT_TRUE(seen.empty());
}
TEST_F(Touch, OutsideIsClamped) {
  Send(EV_ABS, ABS_MT_TRACKING_ID, 5);
  Send(EV_ABS, ABS_MT_POSITION_X, 99999);
  Send(EV_ABS, ABS_MT_POSITION_Y, -5);
  Syn();
  EXPECT_EQ((std::vector<Seen>{ { 1259, 0, true } }), seen);
}
TEST_F(Touch, LostEventsLiftTheFinger) {  // a half-known drag must never finish an erase slide
  Send(EV_ABS, ABS_MT_TRACKING_ID, 5);
  Send(EV_ABS, ABS_MT_POSITION_X, 1000);
  Send(EV_ABS, ABS_MT_POSITION_Y, 5000);
  Syn();
  Send(EV_SYN, SYN_DROPPED, 0);
  Send(EV_ABS, ABS_MT_POSITION_X, 9000);
  Syn();
  ASSERT_EQ(2u, seen.size());
  EXPECT_FALSE(seen.back().down);
  EXPECT_EQ(100, seen.back().x);
  Send(EV_ABS, ABS_MT_POSITION_X, 9100);
  Syn();
  EXPECT_EQ(2u, seen.size());  // still the old finger: wait for a new one
}
