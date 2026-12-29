// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What each A/B slot holds. The Linux test is the same as ota-guard/kaeru-ota-guard.sh; the host
// tests compare the two.
#pragma once

#include <string>

namespace ryu {

enum class SlotKind { kAndroid, kLinux, kEmpty, kUnknown };

struct SlotPaths {
  std::string by_name = "/dev/block/by-name";
};

std::string OtherSlot(const std::string& suffix);          // "_a" <-> "_b", anything else ""
SlotKind ClassifyBootHeader(const std::string& first_4k);  // a short read is kUnknown
SlotKind ReadSlotKind(const std::string& suffix, const SlotPaths& paths = {});
// Letters 'A' or 'B', or 0 if no slot holds it. active is 0, 1, or -1 when it could not be read.
struct PhoneSlots {
  char android = 0, linux_slot = 0;
};
PhoneSlots DecideSlots(SlotKind a, SlotKind b, int active);

std::string LinuxName(const std::string& os_release_text);  // PRETTY_NAME, else "Linux"

}  // namespace ryu
