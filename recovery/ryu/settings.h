// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Recovery appearance and accessibility settings, stored only in /tmp (never /data).
#pragma once

#include <cstdint>
#include <string>

namespace ryu {

enum class FontScale : int {
  kNormal = 100,
  kLarge = 125,
  kXl = 150,
};

struct RecoverySettings {
  FontScale font_scale = FontScale::kNormal;
  int brightness_pct = 80;  // clamped 15..100
  bool high_contrast = false;
};

struct AppearancePalette {
  uint32_t bg = 0;
  uint32_t card = 0;
  uint32_t card_top = 0;
  uint32_t card_bottom = 0;
  uint32_t edge = 0;
  uint32_t text = 0;
  uint32_t dim = 0;
  uint32_t accent = 0;
  uint32_t accent_glow = 0;
  uint32_t on_accent = 0;
  int border_width = 2;
};

static constexpr const char* kDefaultSettingsPath = "/tmp/ryu-recovery-settings.conf";
static constexpr int kMinBrightnessPct = 15;
static constexpr int kMaxBrightnessPct = 100;

int ClampBrightnessPct(int pct);
int ScaleFontSize(int base_px, FontScale scale);
const char* FontScaleLabel(FontScale scale);
FontScale NextFontScale(FontScale scale);
AppearancePalette PaletteFor(bool high_contrast);

// Strict load/save (O_NOFOLLOW, refuses forbidden data paths, rejects symlinks/oversized files).
RecoverySettings LoadSettings(const std::string& path = kDefaultSettingsPath);
bool SaveSettings(const RecoverySettings& settings, const std::string& path = kDefaultSettingsPath,
                  std::string* err = nullptr);

// Writes scaled brightness level to sysfs brightness_file (reads sibling max_brightness if present).
// Returns true on no-op (empty/missing path) or successful write; false on invalid/symlink/write error.
bool ApplyBrightnessPct(int pct, const std::string& brightness_file, std::string* err = nullptr);

}  // namespace ryu
