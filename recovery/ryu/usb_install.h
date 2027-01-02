// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Offline USB Field Kit installer (ryu-field-kit-v1).
// Verifies every SHA-256 and exact byte count BEFORE writing a single byte.
// Enforces slot safety, by-name symlink verification, strict partition allowlists, and read-back.
#pragma once

#include <cstdint>
#include <functional>
#include <optional>
#include <string>
#include <vector>

#include "slots.h"

namespace ryu {

struct KitImage {
  std::string partition;
  std::string file;
  uint64_t bytes = 0;
  std::string sha256;
};

struct KitRootfsPart {
  std::string file;
  uint64_t bytes = 0;
  std::string sha256;
};

struct KitOtaZip {
  std::string file;
  uint64_t bytes = 0;
  std::string sha256;
};

struct KitLinuxPayload {
  std::string distro;
  std::string layout;  // "ryu_linux"
  bool rootfs_sparse = true;
  uint64_t rootfs_expanded_bytes = 0;
  std::vector<KitRootfsPart> rootfs_parts;
  std::vector<KitImage> images;  // vbmeta strictly last
};

struct KitAndroidPayload {
  std::string version;
  std::vector<KitImage> images;  // recovery & vbmeta strictly last
  bool has_ota_zip = false;
  KitOtaZip ota_zip;
};

struct FieldKit {
  std::string dir;  // full path to KaeruOS/field-kit[-label]
  std::string format = "ryu-field-kit-v1";
  std::string kit_id;
  std::string created_utc;
  bool has_linux = false;
  KitLinuxPayload linux_payload;
  bool has_android = false;
  KitAndroidPayload android_payload;
};

struct VerifyKitResult {
  bool ok = false;
  size_t files_checked = 0;
  std::vector<std::string> failed_files;
  std::string error;
};

struct KitInstallEnv {
  std::string by_name_dir;            // e.g. /dev/block/by-name
  std::string sys_block_dir = "/sys/class/block";
  std::string target_slot;            // "_a" or "_b"
  SlotKind target_slot_kind = SlotKind::kUnknown;
  std::string verified_boot_state;    // ro.boot.verifiedbootstate ("orange" = unlocked)
  std::string avb_key_path;           // optional /res/ryu/avb.bin for locked-bootloader checks
  // Optional custom AVB check hook (returns true iff image passes verification). It gets the bytes
  // that will be written, not a path that would have to be read from the drive again.
  std::function<bool(const uint8_t* data, size_t size, const std::string& partition, std::string* err)> avb_check;
  bool verify_readback = true;
  bool check_rollback = true;
  std::optional<uint64_t> installed_vbmeta_rb;
  std::optional<uint64_t> other_slot_rb;
  // Optional monotonic byte-level progress callback: (done_bytes, total_bytes, phase).
  std::function<void(uint64_t done_bytes, uint64_t total_bytes, const std::string& phase)> byte_progress;
};

struct KitInstallResult {
  bool ok = false;
  bool started_writing = false;  // false on failure: nothing was changed
  std::vector<std::string> written_partitions;
  std::string error;
};

const std::vector<std::string>& AllowedLinuxKitPartitions();
const std::vector<std::string>& AllowedAndroidRepairPartitions();
bool IsSafeKitRelPath(const std::string& rel);

// Discovers KaeruOS/field-kit* directories containing a non-symlink manifest.json.
std::vector<std::string> DiscoverFieldKits(const std::string& usb_root);

// Strictly parses and validates <kit_dir>/manifest.json (no writes).
bool LoadFieldKit(const std::string& kit_dir, FieldKit* out, std::string* err);

// Verifies every file in |kit| exists (non-symlink), matches exact byte count + SHA-256,
// and validates the sparse header for Linux rootfs parts.
VerifyKitResult VerifyFieldKit(
    const FieldKit& kit,
    std::function<void(const std::string& file, size_t idx, size_t total)> progress = nullptr);

// Installs Linux rootfs (sparse stream to ryu_linux) + allowlisted boot images to target_slot.
// Only a slot that holds Linux or is empty is accepted. Before the first write, every boot image is in
// memory, checked and known to fit, so a pulled USB drive cannot leave a half-written slot.
// The rootfs is too big for that: it is written first and compared with its SHA-256 on the way, and
// the boot images follow only if it was right. vbmeta LAST.
KitInstallResult InstallLinuxFromKit(
    const FieldKit& kit, const KitInstallEnv& env,
    std::function<void(const std::string& step, uint64_t done, uint64_t total)> progress = nullptr);

// Repairs Android slot using allowlisted images (recovery & vbmeta strictly LAST) with read-back.
// Refuses Linux slot and non-Android slots.
KitInstallResult InstallAndroidRepairFromKit(
    const FieldKit& kit, const KitInstallEnv& env,
    std::function<void(const std::string& step, uint64_t done, uint64_t total)> progress = nullptr);

// Verifies the optional Android full OTA zip on USB before handing off to APPLY_UPDATE.
bool VerifyUsbOtaZip(const FieldKit& kit, std::string* out_zip_path, std::string* err);

}  // namespace ryu
