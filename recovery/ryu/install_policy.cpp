// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "install_policy.h"

#include <fcntl.h>
#include <linux/fs.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <array>
#include <cctype>
#include <cerrno>
#include <cstring>

namespace ryu {
namespace {

constexpr uint64_t kMinInPlaceBatteryPercent = 50;

std::string Lower(std::string s) {
  for (char& c : s) c = static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
  return s;
}

std::string StripSlotSuffix(const std::string& name) {
  if (name.size() > 2 && (name.compare(name.size() - 2, 2, "_a") == 0 || name.compare(name.size() - 2, 2, "_b") == 0)) {
    return name.substr(0, name.size() - 2);
  }
  return name;
}

bool IsForbiddenPartition(const std::string& base) {
  static const std::array<const char*, 4> kForbiddenPrefixes = { "persist", "modem", "firmware", "ryu_linux" };
  for (const char* p : kForbiddenPrefixes) {
    if (base == p || base.rfind(p, 0) == 0) return true;
  }
  return false;
}

bool IsForbiddenForInPlace(const std::string& name) {
  const std::string base = StripSlotSuffix(Lower(name));
  if (IsForbiddenPartition(base)) return true;
  return base == "userdata" || base == "metadata" || base == "super_empty";
}

bool IsTailPartition(const std::string& base) { return base == "recovery" || base == "vbmeta"; }

bool IsUnderDataPath(const std::string& path) {
  static const std::string kData = std::string(1, '/') + "data";
  return path == kData || path.rfind(kData + "/", 0) == 0 || path == "/userdata" || path.rfind("/userdata/", 0) == 0 ||
         path.rfind("/data_mirror", 0) == 0;
}

bool HasValidMagic(const std::string& partition, const std::string& header) {
  if (partition == "boot" || partition == "init_boot" || partition == "recovery") {
    return header.size() >= 8 && header.compare(0, 8, "ANDROID!") == 0;
  }
  if (partition == "vendor_boot") {
    return header.size() >= 8 && header.compare(0, 8, "VNDRBOOT") == 0;
  }
  if (partition == "dtbo") {
    if (header.size() < 4) return false;
    const auto b = reinterpret_cast<const unsigned char*>(header.data());
    const uint32_t magic = (static_cast<uint32_t>(b[0]) << 24) | (static_cast<uint32_t>(b[1]) << 16) |
                           (static_cast<uint32_t>(b[2]) << 8) | static_cast<uint32_t>(b[3]);
    // DTBO table header (0xd7b7ab1e) or raw flattened device tree (0xd00dfeed).
    return magic == 0xd7b7ab1eu || magic == 0xd00dfeedu;
  }
  return false;
}

bool HasValidAvbFooter(const std::string& footer) {
  return footer.size() >= 64 && footer.compare(footer.size() - 64, 4, "AVBf") == 0;
}

}  // namespace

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

std::string UnsignedWarningText() {
  return "This package has no valid signature from this ROM. It can change or break anything on the "
         "phone, and it could also erase Linux.\n\nInstall it only if you know where it comes from.";
}

bool NeedsFailedUpdateConfirm(bool is_non_ab, bool is_virtual_ab) {
  return is_non_ab || is_virtual_ab;
}

const std::vector<std::string>& AllowedSingleImagePartitions() {
  static const std::vector<std::string> kAllowed = { "boot", "init_boot", "vendor_boot", "dtbo", "recovery" };
  return kAllowed;
}

std::string FormatSlotLabel(const std::string& slot, SlotKind kind, const std::string& linux_name) {
  const std::string letter = slot == "_a" ? "Slot A" : slot == "_b" ? "Slot B" : "Unknown slot";
  const std::string what = kind == SlotKind::kAndroid ? "Android"
                           : kind == SlotKind::kLinux ? linux_name
                           : kind == SlotKind::kEmpty ? "empty"
                                                      : "unknown";
  return letter + " (" + what + ")";
}

SingleImageCheck CheckSingleImage(const std::string& partition, const std::string& slot,
                                  SlotKind target_kind, const ImageProbe& probe,
                                  const std::string& linux_name) {
  SingleImageCheck out;
  const std::string norm = Lower(partition);
  const std::string base = StripSlotSuffix(norm);
  out.partition = base;
  out.slot = slot;

  if (IsForbiddenPartition(norm) || IsForbiddenPartition(base)) {
    out.verdict = SingleImageVerdict::kRefuseForbidden;
    out.reason = "Flashing " + base + " is permanently blocked to protect device identity and Linux.";
    return out;
  }

  const auto& allowed = AllowedSingleImagePartitions();
  if (std::find(allowed.begin(), allowed.end(), norm) == allowed.end()) {
    out.verdict = SingleImageVerdict::kRefuseNotAllowlisted;
    out.reason = "Only boot, init_boot, vendor_boot, dtbo, and recovery images may be flashed here.";
    return out;
  }

  if (slot != "_a" && slot != "_b") {
    out.verdict = SingleImageVerdict::kRefuseInvalidSlot;
    out.reason = "Target slot must be explicitly set to Slot A (_a) or Slot B (_b).";
    return out;
  }

  if (target_kind == SlotKind::kLinux && norm != "recovery") {
    out.verdict = SingleImageVerdict::kRefuseLinuxSlot;
    out.reason = "Refusing to flash " + norm + slot + " because " + FormatSlotLabel(slot, target_kind, linux_name) +
                 " holds Linux.";
    return out;
  }

  if (target_kind == SlotKind::kUnknown && norm != "recovery") {
    out.verdict = SingleImageVerdict::kRefuseUnknownSlot;
    out.reason = "Refusing to flash " + norm + slot + " because the slot can't be read and may hold Linux.";
    return out;
  }

  if (probe.image_size == 0) {
    out.verdict = SingleImageVerdict::kRefuseEmptyImage;
    out.reason = "The selected image file is empty.";
    return out;
  }

  if (probe.partition_size == 0 || probe.image_size > probe.partition_size) {
    out.verdict = SingleImageVerdict::kRefuseTooLarge;
    out.reason = probe.partition_size == 0
                     ? "Could not determine target partition size."
                     : "Image size (" + std::to_string(probe.image_size) + " bytes) exceeds partition size (" +
                           std::to_string(probe.partition_size) + " bytes).";
    return out;
  }

  if (!HasValidMagic(norm, probe.header)) {
    out.verdict = SingleImageVerdict::kRefuseBadMagic;
    out.reason = "Image header magic does not match a valid " + norm + " image.";
    return out;
  }

  if (!HasValidAvbFooter(probe.footer)) {
    out.verdict = SingleImageVerdict::kRefuseBadAvbFooter;
    out.reason = "Image is missing a valid AVB footer (AVBf).";
    return out;
  }

  out.verdict = SingleImageVerdict::kAllow;
  return out;
}

bool ProbeImageFile(const std::string& image_path, const std::string& block_path, ImageProbe* out,
                    std::string* err) {
  if (out == nullptr) return false;
  *out = {};
  if (IsUnderDataPath(image_path) || IsUnderDataPath(block_path)) {
    if (err != nullptr) *err = "Access to /data is not allowed in Ryu Recovery.";
    return false;
  }

  const int fd = open(image_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    if (err != nullptr) *err = std::string("Cannot open image: ") + std::strerror(errno);
    return false;
  }
  struct stat st = {};
  if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
    close(fd);
    if (err != nullptr) *err = "Selected path is not a regular file.";
    return false;
  }
  out->image_size = static_cast<uint64_t>(st.st_size);
  if (out->image_size > 0) {
    const size_t head_len = static_cast<size_t>(std::min<uint64_t>(64, out->image_size));
    out->header.resize(head_len);
    const ssize_t n = pread(fd, out->header.data(), head_len, 0);
    if (n < 0) {
      close(fd);
      if (err != nullptr) *err = "Failed to read image header.";
      return false;
    }
    out->header.resize(static_cast<size_t>(n));
  }
  if (out->image_size >= 64) {
    out->footer.resize(64);
    const ssize_t n = pread(fd, out->footer.data(), 64, static_cast<off_t>(out->image_size - 64));
    if (n < 0) {
      close(fd);
      if (err != nullptr) *err = "Failed to read image footer.";
      return false;
    }
    out->footer.resize(static_cast<size_t>(n));
  }
  close(fd);

  const int bfd = open(block_path.c_str(), O_RDONLY | O_CLOEXEC);
  if (bfd < 0) {
    if (err != nullptr) *err = std::string("Cannot open target partition: ") + std::strerror(errno);
    return false;
  }
  struct stat bst = {};
  if (fstat(bfd, &bst) != 0) {
    close(bfd);
    if (err != nullptr) *err = "Cannot stat target partition.";
    return false;
  }
  if (S_ISBLK(bst.st_mode)) {
    uint64_t bytes = 0;
    if (ioctl(bfd, BLKGETSIZE64, &bytes) == 0) out->partition_size = bytes;
  } else if (S_ISREG(bst.st_mode)) {
    out->partition_size = static_cast<uint64_t>(bst.st_size);
  }
  close(bfd);
  if (out->partition_size == 0) {
    if (err != nullptr) *err = "Could not determine target partition size.";
    return false;
  }
  return true;
}

std::string NoRollbackWarningText() {
  return "There is no way back to the old Android version once this starts.\n\n"
         "If interrupted, Linux and recovery remain startable so you can repeat the update.";
}

std::vector<std::string> OrderInPlacePartitions(const std::vector<std::string>& partitions) {
  std::vector<std::string> head, tail_recovery, tail_vbmeta;
  for (const std::string& p : partitions) {
    const std::string base = StripSlotSuffix(Lower(p));
    if (base == "recovery") {
      tail_recovery.push_back(p);
    } else if (base == "vbmeta") {
      tail_vbmeta.push_back(p);
    } else {
      head.push_back(p);
    }
  }
  head.insert(head.end(), tail_recovery.begin(), tail_recovery.end());
  head.insert(head.end(), tail_vbmeta.begin(), tail_vbmeta.end());
  return head;
}

InPlaceVerdict ValidateInPlaceOrder(const std::vector<std::string>& partitions) {
  if (partitions.empty()) return InPlaceVerdict::kRefuseBadWriteOrder;
  bool seen_recovery = false;
  bool seen_vbmeta = false;
  bool seen_tail = false;
  for (const std::string& p : partitions) {
    if (IsForbiddenForInPlace(p)) return InPlaceVerdict::kRefuseForbiddenPartition;
    const std::string base = StripSlotSuffix(Lower(p));
    if (IsTailPartition(base)) {
      seen_tail = true;
      if (base == "recovery") seen_recovery = true;
      if (base == "vbmeta") seen_vbmeta = true;
    } else if (seen_tail) {
      return InPlaceVerdict::kRefuseBadWriteOrder;
    }
  }
  if (!seen_recovery || !seen_vbmeta) return InPlaceVerdict::kRefuseBadWriteOrder;
  return InPlaceVerdict::kAllow;
}

InPlaceUpdateCheck CheckInPlaceUpdate(const std::string& target_slot, SlotKind target_kind,
                                      int battery_percent, const std::vector<std::string>& partitions,
                                      const std::string& linux_name) {
  InPlaceUpdateCheck out;
  out.target_slot = target_slot;
  out.warning = NoRollbackWarningText();
  if (battery_percent < 0) {
    out.battery_note = "Battery level unknown in recovery — connect a charger before updating.";
  } else {
    out.battery_note = "Battery: " + std::to_string(battery_percent) + "% (50% minimum).";
  }

  if (target_slot != "_a" && target_slot != "_b") {
    out.verdict = InPlaceVerdict::kRefuseInvalidSlot;
    out.reason = "Target slot must be explicitly Slot A (_a) or Slot B (_b).";
    return out;
  }

  if (target_kind == SlotKind::kLinux) {
    out.verdict = InPlaceVerdict::kRefuseLinuxSlot;
    out.reason = "Refusing in-place update: " + FormatSlotLabel(target_slot, target_kind, linux_name) +
                 " holds Linux. Only the Android slot may be updated in place.";
    return out;
  }

  if (target_kind != SlotKind::kAndroid) {
    out.verdict = InPlaceVerdict::kRefuseUnknownSlot;
    out.reason = "Refusing in-place update: cannot confirm " + FormatSlotLabel(target_slot, target_kind, linux_name) +
                 " holds Android.";
    return out;
  }

  if (battery_percent >= 0 && static_cast<uint64_t>(battery_percent) < kMinInPlaceBatteryPercent) {
    out.verdict = InPlaceVerdict::kRefuseLowBattery;
    out.reason = "Battery is at " + std::to_string(battery_percent) +
                 "%. Charge to at least 50% before starting an in-place Android update.";
    return out;
  }

  const InPlaceVerdict order = ValidateInPlaceOrder(partitions);
  if (order == InPlaceVerdict::kRefuseForbiddenPartition) {
    out.verdict = order;
    out.reason = "Update touches a protected partition (persist, modem, firmware, ryu_linux, or userdata).";
    return out;
  }
  if (order != InPlaceVerdict::kAllow) {
    out.verdict = InPlaceVerdict::kRefuseBadWriteOrder;
    out.reason = "In-place update must flash both recovery and vbmeta strictly last.";
    return out;
  }

  out.verdict = InPlaceVerdict::kAllow;
  return out;
}

}  // namespace ryu
