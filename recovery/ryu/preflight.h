// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Unified pre-flash integrity gate and dry-run preflight across all Ryu Recovery install modes.
// Pure logic: performs zero writes and never touches /data.
#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "slots.h"

namespace ryu {

enum class PreflightMode {
  kSingleImage,
  kInPlaceAndroid,
  kUsbFieldKitLinux,
  kUsbFieldKitAndroidRepair,
  kUsbFieldKitOtaZip,
};

enum class PreflightVerdict {
  kAllow,
  kWarnAllow,
  kRefuse,
};

struct PreflightInput {
  PreflightMode mode = PreflightMode::kSingleImage;
  std::string target_slot;           // "_a" or "_b"
  SlotKind target_slot_kind = SlotKind::kUnknown;
  std::string running_slot;          // optional "_a" or "_b"
  std::string linux_name = "Linux";
  std::string verified_boot_state;   // ro.boot.verifiedbootstate ("orange" = unlocked)
  int battery_percent = -1;          // -1 = unknown
  bool hashes_verified = false;      // required for USB Field Kit modes
  bool avb_verified = false;         // AVB footer / signature check passed
  bool bounds_ok = false;            // image non-zero & fits partition bounds
  std::vector<std::string> partitions;
  std::string label;                 // file name or kit id
  std::optional<uint64_t> installed_vbmeta_rb;
  std::optional<uint64_t> candidate_vbmeta_rb;
  std::optional<uint64_t> other_slot_rb;
};

struct PreflightReport {
  PreflightMode mode = PreflightMode::kSingleImage;
  PreflightVerdict verdict = PreflightVerdict::kRefuse;
  std::string headline;
  std::string warning;
  std::vector<std::string> plan;
  std::vector<std::string> reasons;
  std::vector<std::string> warnings;
  std::vector<std::pair<std::string, std::string>> rows;  // ready for Screens::ConfirmRows
  bool ok() const { return verdict != PreflightVerdict::kRefuse; }
};

bool IsHardRefusedPartition(const std::string& partition, bool allow_ryu_linux = false);
const char* PreflightModeLabel(PreflightMode mode);
const char* PreflightVerdictLabel(PreflightVerdict verdict);
PreflightReport RunPreflight(const PreflightInput& in);

}  // namespace ryu
