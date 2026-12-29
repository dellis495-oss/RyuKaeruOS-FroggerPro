// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "install_policy.h"

namespace ryu {

InstallVerdict CheckAbTarget(SlotKind other, SlotKind running) {
  switch (other) {
    case SlotKind::kAndroid:
      return running == SlotKind::kAndroid ? InstallVerdict::kAllow : InstallVerdict::kRefuseOnlyAndroid;
    case SlotKind::kEmpty:
      return InstallVerdict::kAllow;
    case SlotKind::kLinux:
      return InstallVerdict::kRefuseLinux;
    case SlotKind::kUnknown:
      break;
  }
  return InstallVerdict::kRefuseUnknownSlot;
}

std::string RefusalText(InstallVerdict verdict, const std::string& linux_name, const std::string& slot) {
  switch (verdict) {
    case InstallVerdict::kAllow:
      return "";
    case InstallVerdict::kRefuseLinux:
      return "This update would overwrite " + linux_name + ". Nothing was changed.";
    case InstallVerdict::kRefuseOnlyAndroid:
      return "This update would overwrite the only Android on the phone. Nothing was changed.";
    case InstallVerdict::kRefuseUnknownSlot:
      break;
  }
  const std::string name = slot == "_a" ? "slot A" : slot == "_b" ? "slot B" : "the other slot";
  return "Can't read " + name + ", so it may hold Linux. Nothing was changed.";
}

UnsignedVerdict CheckUnsigned(const std::string& verified_boot_state) {
  return verified_boot_state == "orange" ? UnsignedVerdict::kAsk : UnsignedVerdict::kRefuse;
}

}  // namespace ryu
