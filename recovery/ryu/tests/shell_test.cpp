// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "shell.h"

#include <gtest/gtest.h>
#include <lvgl.h>
#include <stdlib.h>

#include <atomic>
#include <chrono>
#include <filesystem>
#include <future>

using namespace ryu;
using namespace std::chrono_literals;

class ShellTest : public testing::Test {
 protected:
  void Launch(int dim = 120000, int off = 240000) {
    Shell::Options o;
    o.sink = [] { return CreateOffscreenSink(1260, 2800); };
    o.res_dir = getenv("RYU_RES");
    o.light = [this](Shell::Light l) { light = l; };
    o.interrupted = [this] { return interrupted.load(); };
    o.dim_after_ms = dim;
    o.off_after_ms = off;
    o.screenshot_dir = shots;
    shell = Shell::Start(std::move(o));
    ASSERT_NE(nullptr, shell);
  }
  void Send(int type, int code, int value) {
    shell->Post([=, this](Screens&, Display&) {
      input_event e = {};
      e.type = type;
      e.code = code;
      e.value = value;
      shell->HandleInput(e);
    });
  }
  void Key(int code) {
    Send(EV_KEY, code, 1);
    Send(EV_KEY, code, 0);
  }
  std::optional<int> AskList(unsigned on = 0, Shell::Wake* why = nullptr) {
    return shell->Ask<int>([](Screens& s, auto done) { s.List("Pick", "", { "a", "b", "c" }, 0, done); }, on, why);
  }
  std::atomic<Shell::Light> light{ Shell::Light::kFull };
  void SetUp() override {
    char dir[] = "/tmp/ryu-shots-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(dir));
    shots = std::string(dir) + "/screenshots";
  }
  void TearDown() override {
    shell.reset();
    std::filesystem::remove_all(std::filesystem::path(shots).parent_path());
  }
  size_t Shots() {  // waits for everything sent so far
    std::promise<void> done;
    shell->Post([&](Screens&, Display&) { done.set_value(); });
    done.get_future().get();
    if (!std::filesystem::exists(shots)) return 0;
    return std::distance(std::filesystem::directory_iterator(shots), {});
  }
  std::string shots;
  std::atomic<bool> interrupted{ false };
  std::unique_ptr<Shell> shell;
};

TEST_F(ShellTest, KeysAnswerAQuestion) {
  Launch();
  auto a = std::async(std::launch::async, [&] { return AskList(); });
  std::this_thread::sleep_for(100ms);
  Key(KEY_VOLUMEDOWN);  // shows the focus on "a"
  Key(KEY_VOLUMEDOWN);
  Key(KEY_POWER);
  EXPECT_EQ(1, a.get());
}
TEST_F(ShellTest, InterruptEndsIt) {
  Launch();
  Shell::Wake why = Shell::Wake::kRefresh;
  auto a = std::async(std::launch::async, [&] { return AskList(0, &why); });
  std::this_thread::sleep_for(100ms);
  interrupted = true;
  shell->WakeUp(Shell::Wake::kInterrupt);
  EXPECT_EQ(std::nullopt, a.get());
  EXPECT_EQ(Shell::Wake::kInterrupt, why);
  EXPECT_EQ(std::nullopt, AskList());  // still interrupted: does not even wait
}
TEST_F(ShellTest, RefreshOnlyWhereWanted) {
  Launch();
  Shell::Wake why = Shell::Wake::kInterrupt;
  auto a = std::async(std::launch::async, [&] { return AskList(Shell::kOnRefresh, &why); });
  std::this_thread::sleep_for(100ms);
  shell->WakeUp(Shell::Wake::kRefresh);
  EXPECT_EQ(std::nullopt, a.get());
  EXPECT_EQ(Shell::Wake::kRefresh, why);

  auto b = std::async(std::launch::async, [&] { return AskList(); });
  std::this_thread::sleep_for(100ms);
  shell->WakeUp(Shell::Wake::kRefresh);
  shell->WakeUp(Shell::Wake::kCancel);
  EXPECT_EQ(std::future_status::timeout, b.wait_for(150ms));
  Key(KEY_POWER);
  Key(KEY_POWER);
  EXPECT_EQ(0, b.get());
}
TEST_F(ShellTest, EarlyCancelIsNotLost) {  // the PC may send its package before the screen is up
  Launch();
  shell->WakeUp(Shell::Wake::kCancel);
  Shell::Wake why = Shell::Wake::kInterrupt;
  EXPECT_EQ(std::nullopt, AskList(Shell::kOnCancel, &why));
  EXPECT_EQ(Shell::Wake::kCancel, why);
  auto a = std::async(std::launch::async, [&] { return AskList(Shell::kOnCancel); });
  EXPECT_EQ(std::future_status::timeout, a.wait_for(150ms));  // used up
  shell->WakeUp(Shell::Wake::kCancel);
  a.get();
}
TEST_F(ShellTest, QuestionsFromTwoThreadsTakeTurns) {
  Launch();
  auto a = std::async(std::launch::async, [&] { return AskList(); });
  auto b = std::async(std::launch::async, [&] { return AskList(); });
  for (int i = 0; i < 2; ++i) {
    std::this_thread::sleep_for(150ms);
    Key(KEY_POWER);
    Key(KEY_POWER);
  }
  EXPECT_EQ(0, a.get());
  EXPECT_EQ(0, b.get());
}
TEST_F(ShellTest, ProgressDoesNotCoverAQuestion) {
  Launch();
  shell->ShowProgress({ "Installing", "", 0.1f, "" });
  auto a = std::async(std::launch::async, [&] { return AskList(); });
  std::this_thread::sleep_for(100ms);
  for (int i = 0; i < 50; ++i) shell->ShowProgress({ "Installing", "", 0.2f, "" });
  std::this_thread::sleep_for(50ms);
  Key(KEY_POWER);
  Key(KEY_POWER);
  EXPECT_EQ(0, a.get());
  shell->ShowProgress({ "Installing", "", 0.3f, "" });
  std::promise<size_t> n;
  std::this_thread::sleep_for(50ms);
  shell->Post([&](Screens& s, Display&) { n.set_value(s.controls().size()); });
  EXPECT_EQ(0u, n.get_future().get());  // the progress screen has nothing to press
}
TEST_F(ShellTest, ScreenSleepsAndTheWakingPressDoesNothingElse) {
  Launch(150, 300);
  auto a = std::async(std::launch::async, [&] { return AskList(); });
  std::this_thread::sleep_for(60ms);  // the key must not come before the question
  Key(KEY_VOLUMEDOWN);
  std::this_thread::sleep_for(210ms);
  EXPECT_EQ(Shell::Light::kDim, light);
  std::this_thread::sleep_for(200ms);
  EXPECT_EQ(Shell::Light::kOff, light);
  Key(KEY_POWER);
  std::this_thread::sleep_for(50ms);
  EXPECT_EQ(Shell::Light::kFull, light);
  EXPECT_EQ(std::future_status::timeout, a.wait_for(20ms));
  Key(KEY_POWER);
  EXPECT_EQ(0, a.get());
}
TEST_F(ShellTest, ProgressKeepsTheScreenOn) {
  Launch(100, 200);
  for (int i = 0; i < 10; ++i) {
    shell->ShowProgress({ "Installing", "", i / 10.f, "" });
    std::this_thread::sleep_for(40ms);
    EXPECT_EQ(Shell::Light::kFull, light);
  }
}
TEST_F(ShellTest, StopsWhileAsking) {
  Launch();
  auto a = std::async(std::launch::async, [&] { return AskList(); });
  std::this_thread::sleep_for(50ms);
  interrupted = true;
  shell->WakeUp(Shell::Wake::kInterrupt);
  a.get();
  shell.reset();
}
TEST_F(ShellTest, PowerAndVolumeDownTakeAScreenshotAndPressNothing) {
  Launch();
  auto a = std::async(std::launch::async, [&] { return AskList(); });
  std::this_thread::sleep_for(100ms);
  Key(KEY_POWER);  // shows the focus: the next power press would choose
  for (auto [first, second] : { std::pair{ KEY_POWER, KEY_VOLUMEDOWN }, std::pair{ KEY_VOLUMEDOWN, KEY_POWER } }) {
    Send(EV_KEY, first, 1);
    Send(EV_KEY, second, 1);
    Send(EV_KEY, first, 0);
    Send(EV_KEY, second, 0);
  }
  EXPECT_EQ(2u, Shots());
  EXPECT_TRUE(std::filesystem::exists(shots + "/ryu-01.png"));
  EXPECT_TRUE(std::filesystem::exists(shots + "/ryu-02.png"));
  EXPECT_EQ(std::future_status::timeout, a.wait_for(100ms));
  Key(KEY_POWER);  // and the keys work again
  EXPECT_NE(std::nullopt, a.get());
}
TEST_F(ShellTest, AScreenshotStopsAnEraseThatIsBeingHeld) {
  Launch();
  auto a = std::async(std::launch::async, [&] {
    return shell->Ask<bool>([](Screens& s, auto done) { s.Erase("Wipe", "", "Android", done); });
  });
  std::this_thread::sleep_for(100ms);
  shell->Post([](Screens& s, Display&) {
    for (int i = 0; i < 9; ++i) {
      for (const auto& c : s.controls())
        if (c.focused && c.name.find("rase") != std::string::npos) return;
      s.Key(NavKey::kDown, true);
      s.Key(NavKey::kDown, false);
    }
    ADD_FAILURE() << "no erase control";
  });
  Send(EV_KEY, KEY_POWER, 1);
  std::this_thread::sleep_for(500ms);
  Send(EV_KEY, KEY_VOLUMEDOWN, 1);
  EXPECT_EQ(1u, Shots());
  EXPECT_EQ(std::future_status::timeout, a.wait_for(3500ms));  // power is still held
  interrupted = true;
  shell->WakeUp(Shell::Wake::kInterrupt);
  a.get();
}
// The first picture can get lost while the panel starts; nothing else would draw it again.
TEST(ShellStart, TheFirstPictureIsSentAgain) {
  struct Counting : Sink {
    explicit Counting(std::atomic<int>* n) : full(n) {}
    int width() const override { return 1260; }
    int height() const override { return 2800; }
    void Present(const uint32_t*, const std::vector<Rect>& changed) override {
      if (changed.size() == 1 && changed[0].w == 1260 && changed[0].h == 2800) ++*full;
    }
    std::atomic<int>* full;
  };
  std::atomic<int> full{ 0 };
  Shell::Options o;
  o.sink = [&] { return std::make_unique<Counting>(&full); };
  o.res_dir = getenv("RYU_RES");
  auto shell = Shell::Start(std::move(o));
  ASSERT_NE(nullptr, shell);
  std::this_thread::sleep_for(150ms);
  const int first = full;
  std::this_thread::sleep_for(1300ms);
  EXPECT_GE(full, first + 2);
}
TEST(ShellStart, FailuresAreReported) {
  Shell::Options o;
  o.sink = [] { return std::unique_ptr<Sink>(); };
  o.res_dir = getenv("RYU_RES");
  EXPECT_EQ(nullptr, Shell::Start(o));
  o.sink = [] { return CreateOffscreenSink(1260, 2800); };
  o.res_dir = "/nonexistent";
  EXPECT_EQ(nullptr, Shell::Start(o));
  o.res_dir = getenv("RYU_RES");
  EXPECT_NE(nullptr, Shell::Start(o));  // and a failed try does not spoil the next
}
