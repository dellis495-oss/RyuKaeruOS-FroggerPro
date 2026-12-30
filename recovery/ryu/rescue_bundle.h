// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Verified USB rescue diagnostics bundle exporter and manifest verifier.
// Collects slot status, hardware summary, AVB boot-check report, and crash logs without touching /data.
#pragma once

#include <cstdint>
#include <string>
#include <vector>

namespace ryu {

struct RescueBundleEntry {
  std::string file;
  uint64_t bytes = 0;
  std::string sha256;
};

struct RescueBundleOptions {
  std::string out_dir;                // destination folder (must not exist as symlink / forbidden prefix)
  std::string slots_report;           // text of slot A/B status and active slot
  std::string hardware_report;        // output of DescribeHardware
  std::string boot_check_report;      // AVB verification summary
  std::string pstore_dir;             // optional /sys/fs/pstore
  std::string last_kmsg_path;         // optional /proc/last_kmsg
  std::string recovery_log_path;      // optional /tmp/recovery.log
  std::string created_utc;            // optional deterministic timestamp
  uint64_t free_bytes_override = 0;
  bool enforce_free_override = false;
};

struct RescueBundleResult {
  bool ok = false;
  std::string out_dir;
  std::string manifest_path;
  size_t file_count = 0;
  size_t crash_logs_copied = 0;
  std::vector<RescueBundleEntry> files;
  std::string error;
};

struct VerifyRescueBundleResult {
  bool ok = false;
  std::vector<std::string> verified;
  std::vector<std::string> failed;
  std::string error;
};

RescueBundleResult ExportRescueBundle(const RescueBundleOptions& opts);
VerifyRescueBundleResult VerifyRescueBundle(const std::string& bundle_dir);

}  // namespace ryu
