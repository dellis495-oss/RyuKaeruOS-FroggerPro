// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What recovery may install. An A/B update always writes to the slot that is not running.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

#include "slots.h"

namespace ryu {

enum class InstallVerdict { kAllow, kRefuseLinux, kRefuseUnknownSlot, kRefuseOnlyAndroid };
InstallVerdict CheckAbTarget(SlotKind other, SlotKind running);

// Why an update was refused, for the screen; "" when it is allowed.
std::string RefusalText(InstallVerdict verdict, const std::string& linux_name, const std::string& slot);

// verified_boot_state is ro.boot.verifiedbootstate. Only an unlocked bootloader reports "orange".
enum class UnsignedVerdict { kAsk, kRefuse };
UnsignedVerdict CheckUnsigned(const std::string& verified_boot_state);

// Warning text when an unlocked bootloader asks whether to install an unsigned package.
std::string UnsignedWarningText();

// Matches recovery's AskToReboot() condition for prompting after a failed update.
bool NeedsFailedUpdateConfirm(bool is_non_ab, bool is_virtual_ab);

// --- Stage 2: Single-image flash policy ---
// Strictly allowlists boot, init_boot, vendor_boot, dtbo, recovery only.
// Hard-refuses persist, modem, firmware, ryu_linux, and anything outside the allowlist.
const std::vector<std::string>& AllowedSingleImagePartitions();

enum class SingleImageVerdict {
  kAllow,
  kRefuseForbidden,
  kRefuseNotAllowlisted,
  kRefuseInvalidSlot,
  kRefuseLinuxSlot,
  kRefuseUnknownSlot,
  kRefuseEmptyImage,
  kRefuseTooLarge,
  kRefuseBadMagic,
  kRefuseBadAvbFooter,
};

struct ImageProbe {
  uint64_t image_size = 0;
  uint64_t partition_size = 0;
  std::string header;  // up to first 64 bytes of the image
  std::string footer;  // up to last 64 bytes of the image
};

struct SingleImageCheck {
  SingleImageVerdict verdict = SingleImageVerdict::kRefuseNotAllowlisted;
  std::string partition;
  std::string slot;
  std::string reason;
  bool ok() const { return verdict == SingleImageVerdict::kAllow; }
};

SingleImageCheck CheckSingleImage(const std::string& partition, const std::string& slot,
                                  SlotKind target_kind, const ImageProbe& probe,
                                  const std::string& linux_name = "Linux");

// Reads image size/header/footer (O_NOFOLLOW, never /data) and partition size (BLKGETSIZE64 or file size).
bool ProbeImageFile(const std::string& image_path, const std::string& block_path, ImageProbe* out,
                    std::string* err);

std::string FormatSlotLabel(const std::string& slot, SlotKind kind, const std::string& linux_name = "Linux");

// --- Stage 2: Dual-boot-safe in-place Android update guard ---
enum class InPlaceVerdict {
  kAllow,
  kRefuseInvalidSlot,
  kRefuseLinuxSlot,
  kRefuseUnknownSlot,
  kRefuseLowBattery,
  kRefuseForbiddenPartition,
  kRefuseBadWriteOrder,
};

struct InPlaceUpdateCheck {
  InPlaceVerdict verdict = InPlaceVerdict::kRefuseUnknownSlot;
  std::string target_slot;
  std::string reason;
  std::string warning;       // explicit no-rollback warning
  std::string battery_note;  // explains known/unknown battery state
  bool ok() const { return verdict == InPlaceVerdict::kAllow; }
};

// Ensures no forbidden partitions and that recovery and vbmeta appear at the very end.
InPlaceVerdict ValidateInPlaceOrder(const std::vector<std::string>& partitions);

// Returns a copy of partitions with recovery and vbmeta moved to the very end.
std::vector<std::string> OrderInPlacePartitions(const std::vector<std::string>& partitions);

// battery_percent < 0 means unknown (no power supply driver in recovery).
InPlaceUpdateCheck CheckInPlaceUpdate(const std::string& target_slot, SlotKind target_kind,
                                      int battery_percent, const std::vector<std::string>& partitions,
                                      const std::string& linux_name = "Linux");

std::string NoRollbackWarningText();

}  // namespace ryu
