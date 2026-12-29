// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "slots.h"

#include <algorithm>
#include <cstdio>
#include <sstream>

namespace ryu {

static constexpr size_t kHeaderSize = 4096;

std::string OtherSlot(const std::string& suffix) {
  if (suffix == "_a") return "_b";
  if (suffix == "_b") return "_a";
  return "";
}

SlotKind ClassifyBootHeader(const std::string& first_4k) {
  if (first_4k.size() < kHeaderSize) return SlotKind::kUnknown;
  const std::string head = first_4k.substr(0, kHeaderSize);
  if (std::all_of(head.begin(), head.end(), [](char c) { return c == '\0'; })) return SlotKind::kEmpty;
  if (head.compare(0, 8, "ANDROID!") != 0) return SlotKind::kUnknown;

  // As the shell guard does: NUL ends a line, other unprintable bytes are dropped.
  std::string text = "\n";
  for (char c : head) {
    if (c == '\0') c = '\n';
    if (c == '\n' || (c >= ' ' && c <= '~')) text += c;
  }
  for (const char* mark : { "pmos_boot", "pmos_root", "\nroot=", " root=", "plymouth", "systemd." }) {
    if (text.find(mark) != std::string::npos) return SlotKind::kLinux;
  }
  return SlotKind::kAndroid;
}

SlotKind ReadSlotKind(const std::string& suffix, const SlotPaths& paths) {
  if (suffix != "_a" && suffix != "_b") return SlotKind::kUnknown;
  FILE* f = fopen((paths.by_name + "/boot" + suffix).c_str(), "rbe");
  if (f == nullptr) return SlotKind::kUnknown;
  std::string head(kHeaderSize, '\0');
  head.resize(fread(head.data(), 1, head.size(), f));
  fclose(f);
  return ClassifyBootHeader(head);
}

std::string LinuxName(const std::string& os_release_text) {
  static const std::string kKey = "PRETTY_NAME=";
  std::istringstream in(os_release_text);
  for (std::string line; std::getline(in, line);) {
    if (line.compare(0, kKey.size(), kKey) != 0) continue;
    std::string name;
    for (char c : line.substr(kKey.size())) {
      if (static_cast<unsigned char>(c) >= ' ' && c != 0x7f && c != '"' && c != '\'') name += c;
    }
    if (!name.empty()) return name;
  }
  return "Linux";
}

PhoneSlots DecideSlots(SlotKind a, SlotKind b, int active) {
  PhoneSlots s;
  const bool android_a = a == SlotKind::kAndroid, android_b = b == SlotKind::kAndroid;
  if (android_a && android_b) {
    s.android = active == 0 ? 'A' : active == 1 ? 'B' : 0;
  } else if (android_a || android_b) {
    s.android = android_a ? 'A' : 'B';
  }
  s.linux_slot = a == SlotKind::kLinux ? 'A' : b == SlotKind::kLinux ? 'B' : 0;
  return s;
}

}  // namespace ryu
