// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Verified raw boot-partition backup and SHA-256 manifest exporter/verifier (USB or staging).
// Strictly allowlists boot, init_boot, vendor_boot, dtbo, recovery only. Never touches /data.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace ryu {

const std::vector<std::string>& AllowedBackupPartitions();
bool IsAllowedBackupPartition(const std::string& name);

struct BackupEntry {
  std::string name;    // bare partition name, e.g. "boot"
  std::string slot;    // "_a" or "_b"
  std::string file;    // filename inside backup directory, e.g. "boot_a.img"
  uint64_t bytes = 0;
  std::string sha256;  // 64-char lowercase hex
};

struct BackupManifest {
  std::string format = "ryu-boot-backup-v1";
  std::string slot;
  std::string created_utc;
  std::vector<BackupEntry> partitions;
};

struct BackupOptions {
  std::string by_name_dir;            // e.g. /dev/block/by-name (or fake dir in tests)
  std::string sys_block_dir = "/sys/class/block";
  std::string backup_dir;             // destination folder (must not be under forbidden data prefix)
  std::string slot;                   // "_a" or "_b"
  std::vector<std::string> parts;     // empty => all 5 allowlisted partitions
  bool verify_readback = true;        // re-read & re-hash after write
  uint64_t free_bytes_override = 0;   // 0 => query statvfs on backup_dir parent
  bool enforce_free_override = false; // true => use free_bytes_override directly (host tests)
  std::string created_utc;            // optional deterministic timestamp for tests
};

struct BackupResult {
  bool ok = false;
  BackupManifest manifest;
  std::string manifest_path;
  std::string error;
};

struct VerifyBackupResult {
  bool ok = false;
  BackupManifest manifest;
  std::vector<std::string> verified;
  std::vector<std::string> failed;
  std::string error;
};

// Serializes manifest deterministically (sorted keys).
std::string FormatBackupManifestJson(const BackupManifest& manifest);

// Backs up allowlisted partitions for |opts.slot| into |opts.backup_dir| and writes manifest.json.
// Turns a by-name link into its block device, but only if the kernel gives it that name too.
// A plain file or block device is used as it is; any other link is refused.
bool ResolvePartitionPath(const std::string& link, const std::string& name, const std::string& sys_block,
                          std::string* out, std::string* err);

BackupResult ExportBootBackup(const BackupOptions& opts);

// Re-hashes every entry in <backup_dir>/manifest.json and fails closed on any mismatch/tamper.
VerifyBackupResult VerifyBackupManifest(const std::string& backup_dir);

enum class BackupDiffKind { kMatch, kChanged, kMissing, kAdded, kSizeChanged };
struct BackupDiffEntry {
  std::string name;
  BackupDiffKind kind = BackupDiffKind::kMatch;
  uint64_t baseline_bytes = 0;
  uint64_t current_bytes = 0;
  std::string baseline_sha;
  std::string current_sha;
};
struct BackupCompareResult {
  bool identical = false;
  std::vector<BackupDiffEntry> entries;
  size_t matched = 0;
  size_t changed = 0;
  size_t missing = 0;
  size_t added = 0;
  size_t size_changed = 0;
  std::string summary;
};
const char* BackupDiffKindLabel(BackupDiffKind kind);
BackupCompareResult CompareBackupManifests(const BackupManifest& baseline, const BackupManifest& current);

}  // namespace ryu
