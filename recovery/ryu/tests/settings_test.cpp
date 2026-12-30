// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "settings.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

class SettingsTest : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-settings-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    dir = d;
  }
  void TearDown() override { fs::remove_all(dir); }
  static std::string Get(const std::string& p) {
    std::ifstream in(p);
    return { std::istreambuf_iterator<char>(in), {} };
  }
  std::string dir;
};

TEST_F(SettingsTest, DefaultsClampingScalingAndPalette) {
  RecoverySettings d = LoadSettings(dir + "/missing.conf");
  EXPECT_EQ(FontScale::kNormal, d.font_scale);
  EXPECT_EQ(80, d.brightness_pct);
  EXPECT_FALSE(d.high_contrast);

  EXPECT_EQ(15, ClampBrightnessPct(0));
  EXPECT_EQ(15, ClampBrightnessPct(-50));
  EXPECT_EQ(100, ClampBrightnessPct(150));
  EXPECT_EQ(60, ClampBrightnessPct(60));

  EXPECT_EQ(40, ScaleFontSize(40, FontScale::kNormal));
  EXPECT_EQ(50, ScaleFontSize(40, FontScale::kLarge));
  EXPECT_EQ(60, ScaleFontSize(40, FontScale::kXl));

  EXPECT_EQ(FontScale::kLarge, NextFontScale(FontScale::kNormal));
  EXPECT_EQ(FontScale::kXl, NextFontScale(FontScale::kLarge));
  EXPECT_EQ(FontScale::kNormal, NextFontScale(FontScale::kXl));

  const AppearancePalette def = PaletteFor(false);
  const AppearancePalette hc = PaletteFor(true);
  EXPECT_GT(hc.border_width, def.border_width);
  EXPECT_EQ(0x000000u, hc.bg);
  EXPECT_EQ(0xFFFFFFu, hc.text);
}

TEST_F(SettingsTest, SaveLoadRoundTripAndRefusesSymlinkAndData) {
  const std::string path = dir + "/ryu-recovery-settings.conf";
  RecoverySettings s{ FontScale::kXl, 55, true };
  std::string err;
  ASSERT_TRUE(SaveSettings(s, path, &err)) << err;

  const RecoverySettings loaded = LoadSettings(path);
  EXPECT_EQ(FontScale::kXl, loaded.font_scale);
  EXPECT_EQ(55, loaded.brightness_pct);
  EXPECT_TRUE(loaded.high_contrast);

  // Out-of-range brightness gets clamped on load.
  std::ofstream(path) << "font_scale=LARGE\nbrightness_pct=5\nhigh_contrast=0\n";
  const RecoverySettings clamped = LoadSettings(path);
  EXPECT_EQ(FontScale::kLarge, clamped.font_scale);
  EXPECT_EQ(15, clamped.brightness_pct);
  EXPECT_FALSE(clamped.high_contrast);

  // Symlink refused on load (returns defaults).
  const std::string link = dir + "/link.conf";
  fs::create_symlink(path, link);
  std::ofstream(path) << "font_scale=XL\nbrightness_pct=99\nhigh_contrast=1\n";
  const RecoverySettings from_link = LoadSettings(link);
  EXPECT_EQ(FontScale::kNormal, from_link.font_scale);

  // Protected data prefix refused.
  const std::string bad = std::string(1, '/') + "data/ryu.conf";
  EXPECT_FALSE(SaveSettings(s, bad, &err));
}

TEST_F(SettingsTest, ApplyBrightnessScalesByMaxAndHandlesMissingNode) {
  EXPECT_TRUE(ApplyBrightnessPct(70, ""));
  EXPECT_TRUE(ApplyBrightnessPct(70, dir + "/nonexistent/brightness"));

  const std::string bdir = dir + "/backlight";
  fs::create_directories(bdir);
  std::ofstream(bdir + "/max_brightness") << "400\n";
  std::ofstream(bdir + "/brightness") << "200\n";

  EXPECT_TRUE(ApplyBrightnessPct(50, bdir + "/brightness"));
  EXPECT_EQ("200\n", Get(bdir + "/brightness"));

  // Clamped low
  EXPECT_TRUE(ApplyBrightnessPct(1, bdir + "/brightness"));
  EXPECT_EQ("60\n", Get(bdir + "/brightness"));

  // Symlink refused
  fs::create_symlink(bdir + "/brightness", bdir + "/link");
  EXPECT_FALSE(ApplyBrightnessPct(80, bdir + "/link"));
}
