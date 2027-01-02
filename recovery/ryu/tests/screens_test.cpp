// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "screens.h"

#include <gtest/gtest.h>
#include <lvgl.h>
#include <stdlib.h>

#include <chrono>
#include <thread>

#include "theme.h"

using namespace ryu;
using std::chrono::milliseconds;

static constexpr int kW = 1260, kH = 2800;

class ScreensTest : public testing::Test {
 protected:
  void SetUp() override {
    d = Display::Create(CreateOffscreenSink(kW, kH));
    ASSERT_NE(nullptr, d);
    s = Screens::Create(d.get(), getenv("RYU_RES"));
    ASSERT_NE(nullptr, s);
  }
  void TearDown() override {
    s.reset();
    d.reset();
  }
  void Run(int ms = 40) {
    const auto end = std::chrono::steady_clock::now() + milliseconds(ms);
    do {
      d->Tick();
      std::this_thread::sleep_for(milliseconds(4));
    } while (std::chrono::steady_clock::now() < end);
  }
  Screens::Control Find(const std::string& name) {
    for (const auto& c : s->controls())
      if (c.name == name) return c;
    ADD_FAILURE() << "no control: " << name;
    return {};
  }
  bool Shows(const std::string& text) {
    std::function<bool(lv_obj_t*)> find = [&](lv_obj_t* o) {
      if (!lv_obj_is_visible(o)) return false;
      if (lv_obj_check_type(o, &lv_label_class) && text == lv_label_get_text(o)) return true;
      for (uint32_t i = 0; i < lv_obj_get_child_count(o); ++i) {
        if (find(lv_obj_get_child(o, i))) return true;
      }
      return false;
    };
    return find(lv_screen_active());
  }
  bool Has(const std::string& name) {
    for (const auto& c : s->controls()) {
      if (c.name == name) return true;
    }
    return false;
  }
  void Tap(int x, int y) {
    d->Touch(x, y, true);
    Run(20);
    d->Touch(x, y, false);
    Run(20);
  }
  void Tap(const std::string& name) {
    const auto b = Find(name).box;
    Tap(b.x + b.w / 2, b.y + b.h / 2);
  }
  // Drags from one share of the slide's travel to another; 0 is the handle's resting place.
  void Drag(const std::string& name, float from, float to, bool lift = true) {
    const auto b = Find(name).box;
    const float x0 = b.x + b.h / 2.f, travel = b.w - b.h;
    for (int i = 0; i <= 10; ++i) {
      d->Touch(x0 + travel * (from + (to - from) * i / 10), b.y + b.h / 2, true);
      Run(8);
    }
    if (lift) {
      d->Touch(x0 + travel * to, b.y + b.h / 2, false);
      Run(20);
    }
  }
  void Press(NavKey k, int ms = 10) {
    s->Key(k, true);
    Run(ms);
    s->Key(k, false);
    Run(10);
  }
  // Moves with the volume key until name has the focus.
  bool Reach(const std::string& name) {
    for (size_t i = 0; i <= s->controls().size() + 1; ++i) {
      if (Find(name).focused) return true;
      Press(NavKey::kDown);
    }
    return false;
  }
  void CheckLayout(const std::string& png) {
    Run();
    for (const auto& c : s->controls()) {
      EXPECT_GE(c.box.h, theme::kMinTouch) << png << ": " << c.name;
      EXPECT_GE(c.box.w, theme::kMinTouch) << png << ": " << c.name;
      EXPECT_GE(c.box.x, 0) << png << ": " << c.name;
      EXPECT_LE(c.box.x + c.box.w, kW) << png << ": " << c.name;
    }
    const char* out = getenv("RYU_PNG");
    if (out != nullptr) {
      EXPECT_TRUE(d->SavePng(std::string(out) + "/" + png + ".png"));
    }
  }
  std::unique_ptr<Display> d;
  std::unique_ptr<Screens> s;
};

static HomeState Dual() { return { "Android 1.0.9", "Ryu Arch", 'A', 'B', false }; }
static HomeState Solo() { return { "Android 1.0.9", "Linux", 'A', 0, false }; }

TEST_F(ScreensTest, HomeButtonsAnswer) {
  const std::vector<std::pair<std::string, HomeChoice>> all = {
    { "Start Android", HomeChoice::kStartAndroid }, { "Start Ryu Arch", HomeChoice::kStartLinux },
    { "Install", HomeChoice::kInstall },            { "Wipe", HomeChoice::kWipe },
    { "Rescue", HomeChoice::kRescue },              { "Tools", HomeChoice::kTools },
    { "Advanced", HomeChoice::kAdvanced },
  };
  for (const auto& [name, want] : all) {
    for (bool by_key : { false, true }) {
      std::vector<HomeChoice> got;
      s->Home(Dual(), [&](HomeChoice c) { got.push_back(c); });
      if (!by_key) CheckLayout("home");
      Run();
      if (by_key) {
        ASSERT_TRUE(Reach(name)) << name;
        Press(NavKey::kSelect);
      } else {
        Tap(name);
        Tap(name);  // a second tap must not answer again
      }
      EXPECT_EQ(std::vector<HomeChoice>{ want }, got) << name << by_key;
    }
  }
}

TEST_F(ScreensTest, NoLinuxNoLinuxChoices) {
  s->Home(Solo(), [](HomeChoice) {});
  CheckLayout("home-no-linux");
  EXPECT_FALSE(Has("Start Linux"));
  EXPECT_EQ(6u, s->controls().size());
  s->Wipe(false, "Linux", [](auto) {});
  Run();
  EXPECT_TRUE(Has("Android"));
  EXPECT_FALSE(Has("Linux"));
  EXPECT_FALSE(Has("Both"));
}

TEST_F(ScreensTest, NoAndroidNoAndroidStart) {
  s->Home({ "", "Ryu Arch", 0, 'B', false }, [](HomeChoice) {});
  Run();
  EXPECT_FALSE(Has("Start Android"));
  EXPECT_TRUE(Has("Start Ryu Arch"));
}

TEST_F(ScreensTest, FirstPowerPressOnlyShowsTheFocus) {
  int n = 0;
  s->Home(Dual(), [&](HomeChoice) { ++n; });
  Run();
  Press(NavKey::kSelect);
  EXPECT_EQ(0, n);
  Press(NavKey::kSelect);
  EXPECT_EQ(1, n);
}

TEST_F(ScreensTest, PowerHeldFromTheScreenBeforeDoesNothing) {
  int n = 0;
  s->Home(Dual(), [](HomeChoice) {});
  Press(NavKey::kDown);
  s->Key(NavKey::kSelect, true);
  s->Home(Dual(), [&](HomeChoice) { ++n; });
  Press(NavKey::kDown);
  s->Key(NavKey::kSelect, false);
  Run();
  EXPECT_EQ(0, n);
}

TEST_F(ScreensTest, FingerFromTheScreenBeforeDoesNothing) {
  int n = 0;
  s->Home(Dual(), [](HomeChoice) {});
  Run();
  const auto b = Find("Start Android").box;
  d->Touch(b.x + 50, b.y + 50, true);
  s->Home(Dual(), [&](HomeChoice) { ++n; });
  Run();
  d->Touch(b.x + 50, b.y + 50, false);
  Run();
  EXPECT_EQ(0, n);
  Tap("Start Android");
  EXPECT_EQ(1, n);
}

class SlideTest : public ScreensTest {
 protected:
  void Open() {
    s->Wipe(true, "Ryu Arch", [this](std::optional<WipeTarget> t) { got.push_back(t); });
    Run();
  }
  std::vector<std::optional<WipeTarget>> got;
  using V = std::vector<std::optional<WipeTarget>>;
};

TEST_F(SlideTest, NothingIsChosenAtFirst) {
  Open();
  CheckLayout("wipe-start");
  EXPECT_FALSE(Has("Slide to erase Ryu Arch"));
  EXPECT_FALSE(Has("Slide to erase Android"));
}
TEST_F(SlideTest, FullDragErasesWhatWasChosen) {
  const std::vector<std::tuple<std::string, std::string, WipeTarget>> all = {
    { "Android", "Slide to erase Android", WipeTarget::kAndroid },
    { "Ryu Arch", "Slide to erase Ryu Arch", WipeTarget::kLinux },
    { "Both", "Slide to erase both", WipeTarget::kBoth },
  };
  for (const auto& [option, slide, want] : all) {
    got.clear();
    Open();
    Tap("Both");  // changing one's mind must not leave the old target
    Tap(option);
    CheckLayout("wipe-" + option);
    Drag(slide, 0, 1);
    EXPECT_EQ(V{ want }, got) << option;
  }
}
TEST_F(SlideTest, HalfwayNothing) {
  Open();
  Tap("Ryu Arch");
  Drag("Slide to erase Ryu Arch", 0, 0.8f);
  EXPECT_TRUE(got.empty());
  Run(300);
  Drag("Slide to erase Ryu Arch", 0.8f, 1);  // the handle went back, so this one starts on nothing
  EXPECT_TRUE(got.empty());
}
TEST_F(SlideTest, NinetyPercentIsEnoughAndOnlyOnLift) {
  Open();
  Tap("Ryu Arch");
  Drag("Slide to erase Ryu Arch", 0, 0.93f, false);
  EXPECT_TRUE(got.empty());
  Drag("Slide to erase Ryu Arch", 0.93f, 0.2f);  // brought back: changed their mind
  EXPECT_TRUE(got.empty());
  Run(300);
  Drag("Slide to erase Ryu Arch", 0, 0.93f);
  EXPECT_EQ(V{ WipeTarget::kLinux }, got);
}
TEST_F(SlideTest, TapAtTheEndNothing) {
  Open();
  Tap("Ryu Arch");
  const auto b = Find("Slide to erase Ryu Arch").box;
  Tap(b.x + b.w - 60, b.y + b.h / 2);
  Tap(b.x + b.w / 2, b.y + b.h / 2);
  EXPECT_TRUE(got.empty());
}
TEST_F(SlideTest, HoldingPowerErases) {
  Open();
  ASSERT_TRUE(Reach("Ryu Arch"));
  Press(NavKey::kSelect);
  ASSERT_TRUE(Reach("Slide to erase Ryu Arch"));
  CheckLayout("wipe-by-keys");
  EXPECT_TRUE(Shows("Hold the power key for 3 seconds"));
  Press(NavKey::kSelect, 1500);
  EXPECT_TRUE(got.empty());
  Press(NavKey::kSelect, 1700);  // two short holds do not add up
  EXPECT_TRUE(got.empty());
  Press(NavKey::kSelect, 3200);
  EXPECT_EQ(V{ WipeTarget::kLinux }, got);
}
TEST_F(SlideTest, MovingAwayStopsTheHold) {
  Open();
  ASSERT_TRUE(Reach("Android"));
  Press(NavKey::kSelect);
  ASSERT_TRUE(Reach("Slide to erase Android"));
  s->Key(NavKey::kSelect, true);
  Run(1000);
  Press(NavKey::kUp);
  Run(2500);
  s->Key(NavKey::kSelect, false);
  Run();
  EXPECT_TRUE(got.empty());
}
TEST_F(SlideTest, CancelAndBackAnswerNothing) {
  for (const char* name : { "Cancel", "Back" }) {
    got.clear();
    Open();
    Tap(name);
    EXPECT_EQ(V{ std::nullopt }, got) << name;
  }
}
TEST_F(SlideTest, EraseScreen) {
  std::vector<bool> ans;
  s->Erase("Erase Android?", "Android can't start.", "Android", [&](bool b) { ans.push_back(b); });
  CheckLayout("erase");
  Tap("Slide to erase Android");
  EXPECT_TRUE(ans.empty());
  Drag("Slide to erase Android", 0, 1);
  EXPECT_EQ(std::vector<bool>{ true }, ans);
}

TEST_F(ScreensTest, ListReachesEveryItem) {
  std::vector<std::string> items;
  for (int i = 0; i < 40; ++i) items.push_back("Item " + std::to_string(i));
  std::vector<int> got;
  auto show = [&](size_t sel) { s->List("Choose a file", "/sdcard", items, sel, [&](int i) { got.push_back(i); }); Run(); };
  show(0);
  CheckLayout("list");
  ASSERT_TRUE(Reach("Item 39"));
  Run(400);
  EXPECT_LE(Find("Item 39").box.y + Find("Item 39").box.h, kH);
  EXPECT_GE(Find("Item 39").box.y, 0);
  Press(NavKey::kSelect);
  show(3);
  Press(NavKey::kSelect);  // shows the focus on the given item
  EXPECT_TRUE(Find("Item 3").focused);
  Press(NavKey::kSelect);
  show(0);
  Tap("Item 1");
  show(0);
  Tap("Back");
  EXPECT_EQ((std::vector<int>{ 39, 3, 1, -1 }), got);
}

TEST_F(ScreensTest, ListWithoutBack) {
  std::vector<int> got;
  s->List("Fastboot", "", { "a", "b" }, 0, [&](int i) { got.push_back(i); }, false);
  Run();
  EXPECT_FALSE(Has("Back"));
  Press(NavKey::kSelect);
  Press(NavKey::kSelect);
  EXPECT_EQ(std::vector<int>{ 0 }, got);
}

TEST_F(ScreensTest, ScrollingAListPressesNothing) {
  std::vector<std::string> items(40, "Item");
  std::vector<int> got;
  s->List("Choose", "", items, 0, [&](int i) { got.push_back(i); });
  Run();
  for (int i = 0; i <= 10; ++i) {
    d->Touch(600, 1800 - i * 100, true);
    Run(8);
  }
  d->Touch(600, 800, false);
  Run(500);
  EXPECT_TRUE(got.empty());
}

TEST_F(ScreensTest, ConfirmMessageText) {
  std::vector<bool> yes;
  s->Confirm("Not signed", "This package is not signed by you.", "Install anyway", [&](bool b) { yes.push_back(b); });
  CheckLayout("confirm");
  Press(NavKey::kSelect);
  EXPECT_FALSE(Find("Install anyway").focused);  // the first key press never lands on yes
  Tap("Install anyway");
  s->Confirm("Not signed", "", "Install anyway", [&](bool b) { yes.push_back(b); });
  Run();
  Tap("Cancel");
  EXPECT_EQ((std::vector<bool>{ true, false }), yes);

  int n = 0;
  s->Message("Update stopped", "This update would overwrite Ryu Arch.",
             "Android updates go to the other slot, and slot B holds Ryu Arch. Nothing was changed.\n\n"
             "Update Android from the PC instead.",
             { { "File", "RyuKaeruOS-1.0.10.zip" }, { "Would write to", "Slot B (Ryu Arch)" }, { "Written", "Nothing" } },
             [&] { ++n; });
  CheckLayout("message");
  Tap("Back to home");
  EXPECT_EQ(1, n);

  std::string log;
  for (int i = 0; i < 1500; ++i) log += "[ " + std::to_string(i) + ".000] a line of the recovery log, as long as usual\n";
  s->Text("Recovery log", log, [&] { ++n; });
  CheckLayout("text");
  Press(NavKey::kDown);
  Press(NavKey::kUp);
  EXPECT_EQ(1, n);
  Tap("Back");
  EXPECT_EQ(2, n);
}

TEST_F(ScreensTest, ProgressDrawsLittle) {
  s->Progress("Installing update", "RyuKaeruOS-1.0.10.zip to slot B", 0.64f, "Checking the signature\nWriting the system");
  CheckLayout("progress");
  EXPECT_TRUE(s->controls().empty());
  Run(100);
  s->Progress("Installing update", "RyuKaeruOS-1.0.10.zip to slot B", 0.65f, "Checking the signature\nWriting the system");
  size_t most = 0;
  for (int i = 0; i < 5; ++i) {
    std::this_thread::sleep_for(milliseconds(10));
    d->Tick();
    most = std::max(most, d->pixels_drawn_last_tick());
  }
  EXPECT_GT(most, 0u);
  EXPECT_LT(most, static_cast<size_t>(kW) * kH / 20);
  s->Progress("Erasing", "", -1, "");
  Run(100);
}

TEST_F(ScreensTest, LongNamesStayInside) {
  const std::string name(60, 'W');
  s->Home({ "Android 1.0.9", name, 'A', 'B', true }, [](HomeChoice) {});
  CheckLayout("home-long");
  s->Wipe(true, name, [](auto) {});
  Run();
  Tap(name);
  CheckLayout("wipe-long");
  // No text may leave the margins, whoever drew it.
  std::function<void(lv_obj_t*)> walk = [&](lv_obj_t* o) {
    if (lv_obj_check_type(o, &lv_label_class)) {
      lv_area_t a;
      lv_obj_get_coords(o, &a);
      EXPECT_GE(a.x1, 0) << lv_label_get_text(o);
      EXPECT_LT(a.x2, kW) << lv_label_get_text(o);
      EXPECT_LT(a.y2, kH) << lv_label_get_text(o);
    }
    for (uint32_t i = 0; i < lv_obj_get_child_count(o); ++i) walk(lv_obj_get_child(o, i));
  };
  walk(lv_screen_active());
}

TEST_F(ScreensTest, CancelledScreenDoesNotAnswer) {
  int n = 0;
  s->Home(Dual(), [&](HomeChoice) { ++n; });
  Run();
  s->Cancel();
  Tap(600, 1800);
  EXPECT_EQ(0, n);
}

TEST_F(ScreensTest, BatteryIsShown) {
  s->SetBattery(82, false);
  s->Home(Dual(), [](HomeChoice) {});
  Run();
  EXPECT_TRUE(Shows("82%"));
  s->SetBattery(81, true);
  Run();
  EXPECT_TRUE(Shows("81% charging"));
}

TEST(ScreensCreate, MissingFontsAreReported) {
  auto d = Display::Create(CreateOffscreenSink(kW, kH));
  EXPECT_EQ(nullptr, Screens::Create(d.get(), "/nonexistent"));
}

TEST_F(ScreensTest, AToastGoesAwayAndIsNotPartOfTheScreen) {
  s->List("Pick", "", { "a" }, 0, [](int) {});
  s->Toast("Saved");
  Run();
  EXPECT_EQ(1u, lv_obj_get_child_count(lv_layer_top()));
  s->Toast("Saved again");  // replaces the first
  EXPECT_EQ(1u, lv_obj_get_child_count(lv_layer_top()));
  s->Toast("");
  EXPECT_EQ(0u, lv_obj_get_child_count(lv_layer_top()));
  s->Toast("Saved", 80);
  Run(200);
  EXPECT_EQ(0u, lv_obj_get_child_count(lv_layer_top()));
}

TEST_F(ScreensTest, TerminalSendsWhatIsTyped) {
  std::vector<std::string> got;
  int left = 0, stops = 0;
  s->Terminal("/tmp", [&](const std::string& l) { got.push_back(l); }, [&] { ++stops; }, [&] { ++left; });
  CheckLayout("terminal");
  auto type = [&](const std::string& keys) {
    for (char c : keys) s->TerminalKey(std::string(1, c));
  };
  type("ls -x");
  s->TerminalKey("Del");
  type("l /");
  EXPECT_EQ("ls -l /", s->TerminalLine());
  s->TerminalKey("Enter");
  EXPECT_EQ("", s->TerminalLine());
  s->TerminalKey("Enter");  // an empty line runs nothing
  s->TerminalKey("Last");
  EXPECT_EQ("ls -l /", s->TerminalLine());
  s->TerminalKey("Enter");
  EXPECT_EQ((std::vector<std::string>{ "ls -l /", "ls -l /" }), got);
  s->TerminalKey("Stop");
  EXPECT_EQ(1, stops);
  Tap("Back");
  EXPECT_EQ(1, left);
  s->TerminalKey("a");  // the page is gone
  EXPECT_EQ("", s->TerminalLine());
}
TEST_F(ScreensTest, TerminalKeyboardWorksByTouch) {
  std::string line;
  s->Terminal("/", [&](const std::string& l) { line = l; }, [] {}, [] {});
  Run();
  for (const char* k : { "i", "d", "Enter" }) {
    const Rect r = s->TerminalKeyBox(k);
    ASSERT_GT(r.w, 0) << k;
    EXPECT_GE(r.h, theme::kMinTouch) << k;
    d->Touch(r.x + r.w / 2, r.y + r.h / 2, true);
    Run(30);
    d->Touch(r.x + r.w / 2, r.y + r.h / 2, false);
    Run(30);
  }
  EXPECT_EQ("id", line);
}
TEST_F(ScreensTest, TerminalOutputIsBoundedAndIgnoredElsewhere) {
  s->TerminalOutput("nobody is there");
  s->Terminal("/", [](const std::string&) {}, [] {}, [] {});
  for (int i = 0; i < 3000; ++i) s->TerminalOutput("line " + std::to_string(i) + " \x1b[31mred\x1b[0m\r\n");
  const std::string t = s->TerminalText();
  EXPECT_LT(t.size(), 20000u);
  EXPECT_NE(std::string::npos, t.find("line 2999 red\n"));
  EXPECT_EQ(std::string::npos, t.find('\x1b'));
  Run(300);
  const char* out = getenv("RYU_PNG");
  if (out != nullptr) {
    EXPECT_TRUE(d->SavePng(std::string(out) + "/terminal-output.png"));
  }
}

TEST_F(ScreensTest, TerminalSymbolsAndCapitals) {
  s->Terminal("/", [](const std::string&) {}, [] {}, [] {});
  s->TerminalKey("Shift");
  Run();
  EXPECT_GT(s->TerminalKeyBox("Q").w, 0);
  s->TerminalKey("Q");  // one capital, then small letters again
  Run();
  EXPECT_GT(s->TerminalKeyBox("q").w, 0);
  s->TerminalKey("Sym");
  for (char c : std::string("!@#$%^&*()-_=+[]{}\\|;:'\"`~<>,?/. ")) {
    const Rect r = s->TerminalKeyBox(std::string(1, c));
    EXPECT_GT(r.w, 0) << c;
    EXPECT_GE(r.x, 0) << c;
    EXPECT_LE(r.x + r.w, kW) << c;
  }
  CheckLayout("terminal-symbols");
}
TEST_F(ScreensTest, MessageWithNineRowsFits) {
  std::vector<std::pair<std::string, std::string>> rows;
  for (const char* n : { "boot", "dtbo", "init_boot", "pvmfw", "recovery", "vbmeta", "vbmeta_system", "vbmeta_vendor", "vendor_boot" })
    rows.emplace_back(n, "Signed by someone else");
  s->Message("Slot A", "Something is different",
             "If you did not change it yourself (another kernel, root, another ROM), install the ROM again.", rows, [] {}, "OK");
  EXPECT_TRUE(Has("OK"));
  CheckLayout("message-nine-rows");
}

TEST_F(ScreensTest, UpdateListBodyUpdatesSideloadText) {
  s->List("Install over USB", "Waiting for the PC.", { "Cancel" }, 0, [](int) {});
  Run();
  EXPECT_TRUE(Shows("Waiting for the PC."));
  s->UpdateListBody("Sideload service ended.");
  Run();
  EXPECT_TRUE(Shows("Sideload service ended."));
}

TEST_F(ScreensTest, ConfirmRowsDefaultsToCancelAndShowsDetails) {
  std::vector<bool> ans;
  s->ConfirmRows("Confirm flash", "Flash boot_a?", "This overwrites boot_a.",
                 { { "Partition", "boot" }, { "Target slot", "Slot A (Android)" }, { "Sanity check", "Magic + AVBf OK" } },
                 "Flash boot_a", [&](bool b) { ans.push_back(b); }, true);
  CheckLayout("confirm-rows");
  EXPECT_TRUE(Shows("Slot A (Android)"));
  Press(NavKey::kSelect);
  EXPECT_FALSE(Find("Flash boot_a").focused);  // first power press never confirms
  Tap("Cancel");
  EXPECT_EQ(std::vector<bool>{ false }, ans);

  s->ConfirmRows("Confirm flash", "Flash boot_a?", "This overwrites boot_a.",
                 { { "Partition", "boot" }, { "Target slot", "Slot A (Android)" } },
                 "Flash boot_a", [&](bool b) { ans.push_back(b); }, true);
  Run();
  Tap("Flash boot_a");
  EXPECT_EQ((std::vector<bool>{ false, true }), ans);
}

TEST_F(ScreensTest, HomeShowsStage2Subtitles) {
  s->Home(Dual(), [](HomeChoice) {});
  Run();
  EXPECT_TRUE(Shows("Logs, safe mode"));
  EXPECT_TRUE(Shows("Files, flash, checks"));
}

TEST_F(ScreensTest, AppearanceSettingsApplyFontScaleAndHighContrast) {
  RecoverySettings cfg{ FontScale::kLarge, 75, true };
  s->SetAppearance(cfg);
  EXPECT_EQ(FontScale::kLarge, s->appearance().font_scale);
  EXPECT_EQ(75, s->appearance().brightness_pct);
  EXPECT_TRUE(s->appearance().high_contrast);
  s->Home(Dual(), [](HomeChoice) {});
  CheckLayout("home-high-contrast");
  s->SetAppearance(RecoverySettings{});
}
