// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Are the boot partitions of a slot the ones this ROM's owner signed, and unchanged? This follows
// the same signatures the bootloader does, but starts from the key inside this recovery, so it also
// means something on an unlocked phone. It only reads.
#pragma once

#include <string>
#include <vector>

namespace ryu {

enum class PartState { kGenuine, kChanged, kOtherKey, kUnreadable };
struct BootCheck {
  struct Part {
    std::string name;  // without the slot
    PartState state;
  };
  std::vector<Part> parts;
  bool checks_off = false;  // vbmeta tells the bootloader not to check
  bool good() const;        // everything genuine, nothing switched off
};
BootCheck CheckBootParts(const std::string& by_name, const std::string& suffix, const std::string& key_file);
const char* StateText(PartState state);

}  // namespace ryu
