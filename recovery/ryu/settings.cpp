// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "settings.h"

#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <sstream>

#include "theme.h"

namespace ryu {
namespace {

constexpr size_t kMaxSettingsBytes = 4096;

std::string NormalizePath(const std::string& path) {
  std::string out;
  for (size_t i = 0; i < path.size(); ++i) {
    if (path[i] == '/' && !out.empty() && out.back() == '/') continue;
    out.push_back(path[i]);
  }
  while (out.size() > 1 && out.back() == '/') out.pop_back();
  return out;
}

bool IsForbiddenPrefix(const std::string& path) {
  if (path.empty() || path.find('\0') != std::string::npos) return true;
  static const std::string kData = std::string(1, '/') + "data";
  const std::string norm = NormalizePath(path);
  return norm == kData || norm.rfind(kData + "/", 0) == 0 || norm == "/userdata" ||
         norm.rfind("/userdata/", 0) == 0 || norm == "/data_mirror" ||
         norm.rfind("/data_mirror/", 0) == 0;
}

std::string Trim(const std::string& s) {
  const size_t a = s.find_first_not_of(" \t\r\n");
  return a == std::string::npos ? "" : s.substr(a, s.find_last_not_of(" \t\r\n") - a + 1);
}

bool ReadSmallNoFollow(const std::string& path, std::string* out) {
  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) return false;
  struct stat st = {};
  if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size < 0 ||
      static_cast<size_t>(st.st_size) > kMaxSettingsBytes) {
    close(fd);
    return false;
  }
  std::string data;
  char buf[512];
  ssize_t n = 0;
  while ((n = read(fd, buf, sizeof(buf))) > 0 && data.size() <= kMaxSettingsBytes) {
    data.append(buf, static_cast<size_t>(n));
  }
  close(fd);
  if (n < 0 || data.size() > kMaxSettingsBytes) return false;
  *out = std::move(data);
  return true;
}

bool WriteAll(int fd, const char* data, size_t len) {
  while (len > 0) {
    const ssize_t w = write(fd, data, len);
    if (w < 0 && errno == EINTR) continue;
    if (w <= 0) return false;
    data += w;
    len -= static_cast<size_t>(w);
  }
  return true;
}

}  // namespace

int ClampBrightnessPct(int pct) { return std::clamp(pct, kMinBrightnessPct, kMaxBrightnessPct); }

int ScaleFontSize(int base_px, FontScale scale) {
  if (base_px <= 0) return 0;
  return (base_px * static_cast<int>(scale) + 50) / 100;
}

const char* FontScaleLabel(FontScale scale) {
  switch (scale) {
    case FontScale::kLarge: return "Large (125%)";
    case FontScale::kXl: return "XL (150%)";
    case FontScale::kNormal:
    default: return "Normal (100%)";
  }
}

FontScale NextFontScale(FontScale scale) {
  switch (scale) {
    case FontScale::kNormal: return FontScale::kLarge;
    case FontScale::kLarge: return FontScale::kXl;
    case FontScale::kXl:
    default: return FontScale::kNormal;
  }
}

AppearancePalette PaletteFor(bool high_contrast) {
  if (high_contrast) {
    return {
      .bg = 0x000000,
      .card = 0x0A0A0D,
      .card_top = 0x101014,
      .card_bottom = 0x060608,
      .edge = 0xFFFFFF,
      .text = 0xFFFFFF,
      .dim = 0xD4DCD8,
      .accent = 0x35F29D,
      .accent_glow = 0x7CFFBE,
      .on_accent = 0x000000,
      .border_width = 4,
    };
  }
  return {
    .bg = theme::kObsidian,
    .card = theme::kCard,
    .card_top = theme::kCardTop,
    .card_bottom = theme::kCardBottom,
    .edge = theme::kEdge,
    .text = theme::kText,
    .dim = theme::kDim,
    .accent = theme::kEmerald,
    .accent_glow = theme::kEmeraldGlow,
    .on_accent = theme::kOnEmerald,
    .border_width = 2,
  };
}

RecoverySettings LoadSettings(const std::string& path) {
  RecoverySettings s;
  if (IsForbiddenPrefix(path)) return s;
  std::string text;
  if (!ReadSmallNoFollow(path, &text)) return s;
  std::istringstream in(text);
  for (std::string line; std::getline(in, line);) {
    line = Trim(line);
    if (line.empty() || line[0] == '#') continue;
    const size_t eq = line.find('=');
    if (eq == std::string::npos) continue;
    const std::string key = Trim(line.substr(0, eq));
    const std::string val = Trim(line.substr(eq + 1));
    if (key == "font_scale") {
      if (val == "NORMAL" || val == "100") {
        s.font_scale = FontScale::kNormal;
      } else if (val == "LARGE" || val == "125") {
        s.font_scale = FontScale::kLarge;
      } else if (val == "XL" || val == "150") {
        s.font_scale = FontScale::kXl;
      }
    } else if (key == "brightness_pct") {
      char* end = nullptr;
      const long parsed = std::strtol(val.c_str(), &end, 10);
      if (end != val.c_str() && *end == '\0') {
        s.brightness_pct = ClampBrightnessPct(static_cast<int>(parsed));
      }
    } else if (key == "high_contrast") {
      if (val == "1" || val == "true") s.high_contrast = true;
      if (val == "0" || val == "false") s.high_contrast = false;
    }
  }
  return s;
}

bool SaveSettings(const RecoverySettings& settings, const std::string& path, std::string* err) {
  if (IsForbiddenPrefix(path)) {
    if (err != nullptr) *err = "Refusing to save settings under protected path.";
    return false;
  }
  const int pct = ClampBrightnessPct(settings.brightness_pct);
  const char* scale_str = settings.font_scale == FontScale::kLarge ? "LARGE"
                          : settings.font_scale == FontScale::kXl ? "XL"
                                                                  : "NORMAL";
  const std::string content = std::string("font_scale=") + scale_str + "\n" +
                              "brightness_pct=" + std::to_string(pct) + "\n" +
                              "high_contrast=" + (settings.high_contrast ? "1" : "0") + "\n";

  const std::string tmp = path + ".tmp";
  unlink(tmp.c_str());
  const int fd = open(tmp.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_NOFOLLOW | O_CLOEXEC, 0600);
  if (fd < 0) {
    if (err != nullptr) *err = std::string("Cannot write settings: ") + std::strerror(errno);
    return false;
  }
  const bool ok = WriteAll(fd, content.data(), content.size()) && fsync(fd) == 0;
  const bool closed = close(fd) == 0;
  if (!ok || !closed || rename(tmp.c_str(), path.c_str()) != 0) {
    unlink(tmp.c_str());
    if (err != nullptr) *err = "Failed finalizing settings file.";
    return false;
  }
  return true;
}

bool ApplyBrightnessPct(int pct, const std::string& brightness_file, std::string* err) {
  if (brightness_file.empty()) return true;
  if (IsForbiddenPrefix(brightness_file)) {
    if (err != nullptr) *err = "Refusing protected brightness path.";
    return false;
  }
  struct stat st = {};
  if (lstat(brightness_file.c_str(), &st) != 0) {
    return errno == ENOENT;  // no-op when sysfs node is absent on host/test
  }
  if (S_ISLNK(st.st_mode) || !S_ISREG(st.st_mode)) {
    if (err != nullptr) *err = "Brightness file must not be a symlink.";
    return false;
  }

  unsigned long max_level = 255;
  const size_t slash = brightness_file.rfind('/');
  if (slash != std::string::npos) {
    std::string max_text;
    if (ReadSmallNoFollow(brightness_file.substr(0, slash + 1) + "max_brightness", &max_text)) {
      char* end = nullptr;
      const std::string max_trimmed = Trim(max_text);
      const unsigned long parsed = std::strtoul(max_trimmed.c_str(), &end, 10);
      if (!max_trimmed.empty() && end != max_trimmed.c_str() && *end == '\0' && parsed > 0) max_level = parsed;
    }
  }
  const int clamped = ClampBrightnessPct(pct);
  const unsigned long level = std::max<unsigned long>(1, (max_level * static_cast<unsigned long>(clamped) + 50) / 100);
  const std::string out = std::to_string(level) + "\n";

  const int fd = open(brightness_file.c_str(), O_WRONLY | O_TRUNC | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    if (err != nullptr) *err = std::string("Cannot write brightness: ") + std::strerror(errno);
    return false;
  }
  const bool ok = WriteAll(fd, out.data(), out.size());
  close(fd);
  if (!ok && err != nullptr) *err = "Brightness write failed.";
  return ok;
}

}  // namespace ryu
