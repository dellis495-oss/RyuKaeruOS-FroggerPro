// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Rescue helpers: KernelSU/module safe-mode guidance and crash-log collection without touching /data.
#pragma once

#include <string>
#include <vector>

namespace ryu {

struct RescueReport {
  bool has_crash_logs = false;
  bool recovery_log_present = false;
  bool ksu_detected = false;
  std::vector<std::string> crash_files;  // full paths under pstore
  std::string headline;
  std::string details;
};

struct CrashCollection {
  bool ok = false;
  size_t crash_count = 0;
  std::vector<std::string> saved_files;
  std::string out_dir;
  std::string error;
};

// Inspects pstore, recovery log, and proc/cmdline under |root| ("" or "/" for live device).
// Never mounts or reads /data.
RescueReport InspectRescueState(const std::string& root = "",
                                const std::string& recovery_log_path = "/tmp/recovery.log");

// Step-by-step instructions for KernelSU safe-mode boot (modules live on /data, untouched here).
std::string KernelSuSafeModeGuide();

// Collects non-symlink pstore crash logs and optional recovery log into |out_dir|.
// Refuses paths under /data.
CrashCollection CollectCrashLogs(const std::string& pstore_dir, const std::string& recovery_log_path,
                                 const std::string& out_dir);

}  // namespace ryu
