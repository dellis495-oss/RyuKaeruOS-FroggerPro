// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// A USB stick, and what recovery saves to it. The stick is mounted only while it is used.
#pragma once

#include <cstdint>
#include <string>
#include <utility>
#include <vector>

namespace ryu {

// Partitions of USB disks first, then whole disks. The phone's own storage is also called sda to
// sdf, so only disks behind the USB bus count.
std::vector<std::string> FindUsbBlocks(const std::string& class_block = "/sys/class/block");

// Where partitions of these disks are mounted, newest first. mounts is the text of /proc/mounts.
std::vector<std::string> MountedAt(const std::string& mounts, const std::vector<std::string>& blocks);

// Mount flags for FAT32/exFAT USB drives (always nosuid,nodev,noexec,noatime; plus ro when !write).
unsigned long UsbMountFlags(bool write);
const char* UsbMountOptions(const char* fstype);

// Strict guard preventing browsing or hashing anything under /data, /userdata, or /data_mirror.
bool IsForbiddenDataPath(const std::string& path);

// Safely joins root + rel_path, rejecting null bytes, traversal (".."), absolute rel_path, and /data.
bool ResolveSafeBrowsePath(const std::string& root, const std::string& rel_path, std::string* out_path,
                           std::string* error = nullptr);

// Computes lowercase hex SHA-256 of a regular non-symlink file outside /data using libcrypto.
// Returns "" on error, symlink, directory, or forbidden /data path.
std::string ComputeFileSha256(const std::string& path, uint64_t* out_size = nullptr);

std::string FormatByteSize(uint64_t bytes);

class UsbDrive {
 public:
  enum class State { kNone, kUnreadable, kMounted };
  UsbDrive(const std::string& folder, bool write);  // mounts the first FAT32 or exFAT partition
  ~UsbDrive();
  State state() const { return state_; }
  const std::string& folder() const { return folder_; }
  bool Release();  // true: everything is written and the stick can be pulled out

 private:
  std::string folder_;
  State state_ = State::kNone;
};

// Copies files and the files inside folders into <drive>/KaeruOS/logs-NN. Returns that folder's
// name without the drive, or "" if anything could not be written. Missing sources are skipped.
std::string SaveLogs(const std::string& drive, const std::vector<std::string>& sources,
                     const std::vector<std::pair<std::string, std::string>>& texts);

struct Entry {
  std::string name;
  bool folder;
};
std::vector<Entry> ListFolder(const std::string& path);  // folders first, by name

struct BrowseEntry {
  std::string name;
  std::string rel_path;
  uint64_t size = 0;
  bool is_dir = false;
};
// Read-only safe folder listing under |root| (skips symlinks and hidden dotfiles, refuses /data).
std::vector<BrowseEntry> BrowseFolder(const std::string& root, const std::string& rel_path,
                                      std::string* error = nullptr);

}  // namespace ryu
