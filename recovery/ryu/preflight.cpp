// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "preflight.h"

#include <algorithm>
#include <array>
#include <cctype>
#include <set>

#include "install_policy.h"
#include "rollback_guard.h"

namespace ryu {
namespace {

std::string Lower(std::string s) {
  for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  return s;
}

std::string StripSlot(const std::string& s) {
  if (s.size() > 2 && (s.compare(s.size() - 2, 2, "_a") == 0 || s.compare(s.size() - 2, 2, "_b") == 0)) {
    return s.substr(0, s.size() - 2);
  }
  return s;
}

bool InList(const std::vector<std::string>& list, const std::string& item) {
  return std::find(list.begin(), list.end(), item) != list.end();
}

const std::vector<std::string>& LinuxBootAllowlist() {
  static const std::vector<std::string> kAllowed = {
    "boot", "init_boot", "vendor_boot", "dtbo", "pvmfw", "vbmeta_system", "vbmeta_vendor", "vbmeta"
  };
  return kAllowed;
}

const std::vector<std::string>& AndroidRepairAllowlist() {
  static const std::vector<std::string> kAllowed = {
    "boot", "init_boot", "vendor_boot", "dtbo", "vbmeta_system", "vbmeta_vendor", "recovery", "vbmeta"
  };
  return kAllowed;
}

}  // namespace

bool IsHardRefusedPartition(const std::string& partition, bool allow_ryu_linux) {
  const std::string base = StripSlot(Lower(partition));
  static const std::array<const char*, 10> kAlwaysRefused = {
    "persist", "modem", "fsg", "efs", "xbl", "abl", "userdata", "metadata", "super", "firmware"
  };
  for (const char* p : kAlwaysRefused) {
    if (base == p || base.rfind(p, 0) == 0) return true;
  }
  if (!allow_ryu_linux && (base == "ryu_linux" || base.rfind("ryu_linux", 0) == 0)) return true;
  return false;
}

const char* PreflightModeLabel(PreflightMode mode) {
  switch (mode) {
    case PreflightMode::kSingleImage: return "Single image";
    case PreflightMode::kInPlaceAndroid: return "In-place Android update";
    case PreflightMode::kUsbFieldKitLinux: return "USB Field Kit (Linux)";
    case PreflightMode::kUsbFieldKitAndroidRepair: return "USB Field Kit (Android repair)";
    case PreflightMode::kUsbFieldKitOtaZip: return "USB Field Kit (Android OTA zip)";
  }
  return "Unknown";
}

const char* PreflightVerdictLabel(PreflightVerdict verdict) {
  switch (verdict) {
    case PreflightVerdict::kAllow: return "ALLOW";
    case PreflightVerdict::kWarnAllow: return "WARN";
    case PreflightVerdict::kRefuse: return "REFUSE";
  }
  return "REFUSE";
}

PreflightReport RunPreflight(const PreflightInput& in) {
  PreflightReport r;
  r.mode = in.mode;
  const bool unlocked = in.verified_boot_state == "orange";
  const bool is_linux_kit = in.mode == PreflightMode::kUsbFieldKitLinux;
  const bool is_kit = is_linux_kit || in.mode == PreflightMode::kUsbFieldKitAndroidRepair ||
                      in.mode == PreflightMode::kUsbFieldKitOtaZip;

  auto refuse = [&](const std::string& msg) { r.reasons.push_back(msg); };
  auto warn = [&](const std::string& msg) { r.warnings.push_back(msg); };

  // 1. Target slot validity.
  const bool valid_slot = in.target_slot == "_a" || in.target_slot == "_b";
  if (!valid_slot) {
    refuse("Target slot must be explicitly Slot A (_a) or Slot B (_b).");
  }

  // 2. Partition hard-refusal, allowlist & strict tail order.
  std::set<std::string> seen;
  bool seen_tail = false;
  for (const std::string& raw : in.partitions) {
    const std::string base = StripSlot(Lower(raw));
    if (IsHardRefusedPartition(raw, is_linux_kit)) {
      refuse("Protected partition is permanently refused: " + base);
      continue;
    }
    if (!seen.insert(base).second && in.mode != PreflightMode::kInPlaceAndroid) {
      refuse("Duplicate partition in plan: " + base);
      continue;
    }
    switch (in.mode) {
      case PreflightMode::kSingleImage:
        if (!InList(AllowedSingleImagePartitions(), base)) {
          refuse("Partition not allowed for single-image flash: " + base);
        }
        break;
      case PreflightMode::kUsbFieldKitLinux:
        if (base != "ryu_linux" && !InList(LinuxBootAllowlist(), base)) {
          refuse("Partition not allowed for Linux Field Kit: " + base);
        }
        if (base == "vbmeta") {
          seen_tail = true;
        } else if (seen_tail) {
          refuse("vbmeta must be strictly last in Linux Field Kit.");
        }
        break;
      case PreflightMode::kUsbFieldKitAndroidRepair:
        if (!InList(AndroidRepairAllowlist(), base)) {
          refuse("Partition not allowed for Android repair: " + base);
        }
        if (base == "recovery" || base == "vbmeta") {
          seen_tail = true;
        } else if (seen_tail) {
          refuse("recovery and vbmeta must be strictly last in Android repair.");
        }
        break;
      case PreflightMode::kInPlaceAndroid:
      case PreflightMode::kUsbFieldKitOtaZip:
        break;
    }
    r.plan.push_back(base);
  }

  if (in.mode == PreflightMode::kSingleImage && in.partitions.size() != 1) {
    refuse("Single-image preflight requires exactly one partition.");
  }
  if (in.mode == PreflightMode::kInPlaceAndroid && ValidateInPlaceOrder(in.partitions) != InPlaceVerdict::kAllow) {
    refuse("In-place Android update must flash recovery and vbmeta strictly last without protected partitions.");
  }
  if ((in.mode == PreflightMode::kUsbFieldKitLinux || in.mode == PreflightMode::kUsbFieldKitAndroidRepair) &&
      in.partitions.empty()) {
    refuse("Field Kit install plan has no partitions.");
  }

  // 3. Slot ownership safety.
  if (valid_slot) {
    switch (in.mode) {
      case PreflightMode::kSingleImage:
        if (in.target_slot_kind == SlotKind::kLinux && !in.partitions.empty() &&
            StripSlot(Lower(in.partitions[0])) != "recovery") {
          refuse("Refusing to overwrite Linux slot with " + in.partitions[0] + ".");
        }
        if (!in.running_slot.empty() && in.running_slot == in.target_slot) {
          warn("Target is the currently running slot.");
        }
        break;
      case PreflightMode::kInPlaceAndroid:
      case PreflightMode::kUsbFieldKitAndroidRepair:
        if (in.target_slot_kind == SlotKind::kLinux) {
          refuse("Refusing Android write to Linux slot.");
        } else if (in.target_slot_kind != SlotKind::kAndroid) {
          refuse("Target slot could not be confirmed as Android.");
        }
        break;
      case PreflightMode::kUsbFieldKitLinux:
        if (in.target_slot_kind == SlotKind::kAndroid) {
          refuse("Refusing Linux install onto the Android slot.");
        } else if (in.target_slot_kind == SlotKind::kUnknown) {
          refuse("Target slot can't be read, so it may hold Android.");
        }
        break;
      case PreflightMode::kUsbFieldKitOtaZip:
        if (in.target_slot_kind == SlotKind::kLinux) {
          refuse("OTA target slot holds Linux — refusing.");
        } else if (in.target_slot_kind == SlotKind::kUnknown) {
          refuse("OTA target slot cannot be read — refusing.");
        }
        break;
    }
  }

  // 4. Bounds, hashes, and bootloader/AVB gate.
  if (in.mode == PreflightMode::kSingleImage) {
    if (!in.bounds_ok) refuse("Image size is empty or exceeds partition bounds.");
    if (!unlocked) refuse("Single-image flashing is blocked while the bootloader is locked.");
    if (!in.avb_verified) refuse("Image failed header/AVB sanity check.");
  }
  if (is_kit && !in.hashes_verified) {
    refuse("Field Kit SHA-256 verification has not passed.");
  }
  if (is_kit && !unlocked && !in.avb_verified && in.mode != PreflightMode::kUsbFieldKitOtaZip) {
    refuse("Locked bootloader requires AVB verification before flashing Field Kit images.");
  }
  if (unlocked) {
    warn("Bootloader is unlocked (orange).");
  }

  // 5. Battery policy.
  if (in.battery_percent < 0) {
    warn("Battery level unknown — keep charger connected.");
  } else if (in.mode == PreflightMode::kSingleImage) {
    if (in.battery_percent < 25) refuse("Battery below 25% minimum for single-image flash.");
  } else if (in.battery_percent < 50) {
    refuse("Battery is at " + std::to_string(in.battery_percent) + "% (50% minimum).");
  }

  // 5b. Rollback index guard (when vbmeta rollback indexes are supplied).
  std::string rollback_row;
  if (in.installed_vbmeta_rb.has_value() && in.candidate_vbmeta_rb.has_value()) {
    const RollbackCheckResult rb = CheckRollbackSafety(
        *in.installed_vbmeta_rb, *in.candidate_vbmeta_rb, !unlocked, in.other_slot_rb);
    if (!rb.ok()) {
      refuse(rb.reason);
      rollback_row = "REFUSED (" + std::to_string(*in.candidate_vbmeta_rb) + " < " +
                     std::to_string(*in.installed_vbmeta_rb) + ")";
    } else if (rb.verdict == RollbackVerdict::kWarnAllow) {
      warn(rb.reason);
      rollback_row = "WARN (" + std::to_string(*in.candidate_vbmeta_rb) + ")";
    } else {
      rollback_row = "OK (" + std::to_string(*in.candidate_vbmeta_rb) + ")";
    }
  }

  // 6. Verdict & structured rows for Screens::ConfirmRows.
  if (!r.reasons.empty()) {
    r.verdict = PreflightVerdict::kRefuse;
    r.headline = "Preflight refused";
    r.warning = r.reasons.front();
  } else if (!r.warnings.empty()) {
    r.verdict = PreflightVerdict::kWarnAllow;
    r.headline = "Preflight passed with warnings";
    r.warning = r.warnings.front();
  } else {
    r.verdict = PreflightVerdict::kAllow;
    r.headline = "Preflight passed";
    r.warning = "";
  }

  if (!in.label.empty()) r.rows.emplace_back("Source", in.label);
  r.rows.emplace_back("Mode", PreflightModeLabel(in.mode));
  r.rows.emplace_back("Target slot", FormatSlotLabel(in.target_slot, in.target_slot_kind, in.linux_name));
  r.rows.emplace_back("Bootloader", unlocked ? "Unlocked (orange)" : "Locked");
  r.rows.emplace_back("Battery", in.battery_percent < 0 ? "Unknown" : std::to_string(in.battery_percent) + "%");
  r.rows.emplace_back("Integrity",
                      is_kit ? (in.hashes_verified ? "SHA-256 OK" : "Unverified")
                             : (in.avb_verified ? "Magic + AVBf OK" : "Unverified"));
  if (!rollback_row.empty()) r.rows.emplace_back("Rollback", rollback_row);
  r.rows.emplace_back("Verdict", PreflightVerdictLabel(r.verdict));
  return r;
}

}  // namespace ryu
