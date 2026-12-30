// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "usb_drive.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <openssl/evp.h>
#include <stdio.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cctype>
#include <climits>
#include <cstring>
#include <sstream>

namespace ryu {
namespace {

bool IsAllowedSegment(const std::string& seg) {
  return !seg.empty() && seg != "." && seg != "..";
}

std::string NormalizeAbsolutePrefix(const std::string& path) {
  std::string out;
  for (size_t i = 0; i < path.size(); ++i) {
    if (path[i] == '/' && !out.empty() && out.back() == '/') continue;
    out.push_back(path[i]);
  }
  while (out.size() > 1 && out.back() == '/') out.pop_back();
  return out;
}

}  // namespace

unsigned long UsbMountFlags(bool write) {
  unsigned long flags = MS_NOSUID | MS_NODEV | MS_NOEXEC | MS_NOATIME;
  if (!write) flags |= MS_RDONLY;
  return flags;
}

const char* UsbMountOptions(const char* fstype) {
  return (fstype != nullptr && std::strcmp(fstype, "vfat") == 0) ? "utf8=1" : "";
}

bool IsForbiddenDataPath(const std::string& path) {
  if (path.empty()) return false;
  if (path.find('\0') != std::string::npos) return true;
  static const std::string kData = std::string(1, '/') + "data";
  const std::string norm = NormalizeAbsolutePrefix(path);
  return norm == kData || norm.rfind(kData + "/", 0) == 0 || norm == "/userdata" || norm.rfind("/userdata/", 0) == 0 ||
         norm == "/data_mirror" || norm.rfind("/data_mirror/", 0) == 0;
}

bool ResolveSafeBrowsePath(const std::string& root, const std::string& rel_path, std::string* out_path,
                           std::string* error) {
  if (out_path == nullptr) return false;
  if (root.empty() || root.find('\0') != std::string::npos || rel_path.find('\0') != std::string::npos) {
    if (error != nullptr) *error = "Invalid path.";
    return false;
  }
  if (IsForbiddenDataPath(root)) {
    if (error != nullptr) *error = "Access to /data is not allowed in Ryu Recovery.";
    return false;
  }
  if (!rel_path.empty() && rel_path[0] == '/') {
    if (error != nullptr) *error = "Relative path must not start with '/'.";
    return false;
  }

  const std::string clean_root = NormalizeAbsolutePrefix(root);
  std::string joined = clean_root;
  size_t pos = 0;
  while (pos < rel_path.size()) {
    const size_t slash = rel_path.find('/', pos);
    const std::string seg = rel_path.substr(pos, slash == std::string::npos ? std::string::npos : slash - pos);
    if (!seg.empty()) {
      if (!IsAllowedSegment(seg)) {
        if (error != nullptr) *error = "Path traversal is not allowed.";
        return false;
      }
      joined += (joined == "/" ? "" : "/") + seg;
    }
    if (slash == std::string::npos) break;
    pos = slash + 1;
  }

  if (IsForbiddenDataPath(joined)) {
    if (error != nullptr) *error = "Access to /data is not allowed in Ryu Recovery.";
    return false;
  }
  *out_path = joined;
  return true;
}

std::string ComputeFileSha256(const std::string& path, uint64_t* out_size) {
  if (out_size != nullptr) *out_size = 0;
  if (path.empty() || IsForbiddenDataPath(path)) return "";

  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) return "";
  struct stat st = {};
  if (fstat(fd, &st) != 0 || !S_ISREG(st.st_mode)) {
    close(fd);
    return "";
  }

  EVP_MD_CTX* ctx = EVP_MD_CTX_new();
  if (ctx == nullptr) {
    close(fd);
    return "";
  }
  bool ok = EVP_DigestInit_ex(ctx, EVP_sha256(), nullptr) == 1;
  char buf[65536];
  uint64_t total = 0;
  ssize_t n = 0;
  while (ok && (n = read(fd, buf, sizeof(buf))) > 0) {
    ok = EVP_DigestUpdate(ctx, buf, static_cast<size_t>(n)) == 1;
    total += static_cast<uint64_t>(n);
  }
  close(fd);
  if (!ok || n < 0) {
    EVP_MD_CTX_free(ctx);
    return "";
  }

  unsigned char digest[EVP_MAX_MD_SIZE];
  unsigned int digest_len = 0;
  ok = EVP_DigestFinal_ex(ctx, digest, &digest_len) == 1 && digest_len == 32;
  EVP_MD_CTX_free(ctx);
  if (!ok) return "";

  static constexpr char kHex[] = "0123456789abcdef";
  std::string hex;
  hex.reserve(64);
  for (unsigned int i = 0; i < digest_len; ++i) {
    hex.push_back(kHex[(digest[i] >> 4) & 0xf]);
    hex.push_back(kHex[digest[i] & 0xf]);
  }
  if (out_size != nullptr) *out_size = total;
  return hex;
}

std::string FormatByteSize(uint64_t bytes) {
  char buf[64];
  if (bytes < 1024) {
    snprintf(buf, sizeof(buf), "%llu B", static_cast<unsigned long long>(bytes));
  } else if (bytes < 1024ULL * 1024ULL) {
    snprintf(buf, sizeof(buf), "%.1f KB", static_cast<double>(bytes) / 1024.0);
  } else if (bytes < 1024ULL * 1024ULL * 1024ULL) {
    snprintf(buf, sizeof(buf), "%.1f MB", static_cast<double>(bytes) / (1024.0 * 1024.0));
  } else {
    snprintf(buf, sizeof(buf), "%.2f GB", static_cast<double>(bytes) / (1024.0 * 1024.0 * 1024.0));
  }
  return buf;
}

std::vector<std::string> FindUsbBlocks(const std::string& class_block) {
  std::vector<std::string> parts, disks;
  for (const Entry& e : ListFolder(class_block)) {
    if (e.name.rfind("sd", 0) != 0) continue;
    char link[PATH_MAX];
    const ssize_t n = readlink((class_block + "/" + e.name).c_str(), link, sizeof(link));
    if (n <= 0 || std::string(link, n).find("/usb") == std::string::npos) continue;
    (isdigit(static_cast<unsigned char>(e.name.back())) ? parts : disks).push_back(e.name);
  }
  parts.insert(parts.end(), disks.begin(), disks.end());
  return parts;
}

std::vector<std::string> MountedAt(const std::string& mounts, const std::vector<std::string>& blocks) {
  std::vector<std::string> found;
  std::istringstream in(mounts);
  for (std::string line; std::getline(in, line);) {
    std::istringstream words(line);
    std::string device, at;
    words >> device >> at;
    const std::string name = device.substr(device.rfind('/') + 1);
    if (std::find(blocks.begin(), blocks.end(), name) == blocks.end()) continue;
    for (size_t p; (p = at.find("\\040")) != std::string::npos;) at.replace(p, 4, " ");
    found.insert(found.begin(), at);
  }
  return found;
}

UsbDrive::UsbDrive(const std::string& folder, bool write) : folder_(folder) {
  const unsigned long flags = UsbMountFlags(write);
  mkdir(folder.c_str(), 0755);
  for (const std::string& block : FindUsbBlocks()) {
    state_ = State::kUnreadable;
    for (const char* type : { "vfat", "exfat" }) {
      if (mount(("/dev/block/" + block).c_str(), folder.c_str(), type, flags, UsbMountOptions(type)) == 0) {
        state_ = State::kMounted;
        return;
      }
    }
  }
}

UsbDrive::~UsbDrive() { Release(); }

bool UsbDrive::Release() {
  if (state_ != State::kMounted) return true;
  const int fd = open(folder_.c_str(), O_RDONLY | O_DIRECTORY | O_CLOEXEC);
  const bool written = fd >= 0 && syncfs(fd) == 0;
  if (fd >= 0) close(fd);
  if (umount(folder_.c_str()) != 0) {
    if (umount2(folder_.c_str(), MNT_DETACH) != 0) return false;
    state_ = State::kNone;
    return false;
  }
  state_ = State::kNone;
  return written;
}

static bool WriteAll(int fd, const char* p, size_t n) {
  while (n > 0) {
    const ssize_t w = write(fd, p, n);
    if (w < 0 && errno == EINTR) continue;
    if (w <= 0) return false;
    p += w;
    n -= w;
  }
  return true;
}

static bool CopyFile(const std::string& from, const std::string& to) {
  const int in = open(from.c_str(), O_RDONLY | O_CLOEXEC);
  if (in < 0) return false;
  const int out = open(to.c_str(), O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0644);
  bool ok = out >= 0;
  char buf[65536];
  ssize_t n = 0;
  while (ok && (n = read(in, buf, sizeof(buf))) > 0) ok = WriteAll(out, buf, n);
  close(in);
  if (out >= 0 && close(out) != 0) ok = false;
  return ok && n == 0;
}

std::string SaveLogs(const std::string& drive, const std::vector<std::string>& sources,
                     const std::vector<std::pair<std::string, std::string>>& texts) {
  mkdir((drive + "/KaeruOS").c_str(), 0755);
  std::string name, to;
  for (int i = 1; i <= 99; ++i) {
    char n[32];
    snprintf(n, sizeof(n), "KaeruOS/logs-%02d", i);
    if (mkdir((drive + "/" + n).c_str(), 0755) == 0) {
      name = n;
      break;
    }
    if (errno != EEXIST) return "";
  }
  if (name.empty()) return "";
  to = drive + "/" + name + "/";
  bool ok = true;
  for (const std::string& s : sources) {
    struct stat st;
    if (stat(s.c_str(), &st) != 0) continue;
    const std::string base = s.substr(s.rfind('/') + 1);
    if (!S_ISDIR(st.st_mode)) {
      ok = CopyFile(s, to + base) && ok;
      continue;
    }
    for (const Entry& e : ListFolder(s)) {
      if (!e.folder) ok = CopyFile(s + "/" + e.name, to + e.name) && ok;
    }
  }
  for (const auto& [file, text] : texts) {
    const int fd = open((to + file).c_str(), O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC, 0644);
    ok = fd >= 0 && WriteAll(fd, text.data(), text.size()) && ok;
    if (fd >= 0 && close(fd) != 0) ok = false;
  }
  return ok ? name : "";
}

std::vector<Entry> ListFolder(const std::string& path) {
  std::vector<Entry> all;
  DIR* dir = opendir(path.c_str());
  if (dir == nullptr) return all;
  while (const dirent* e = readdir(dir)) {
    const std::string name = e->d_name;
    if (name[0] == '.') continue;
    struct stat st;
    const bool folder = e->d_type == DT_UNKNOWN ? stat((path + "/" + name).c_str(), &st) == 0 && S_ISDIR(st.st_mode)
                                                : e->d_type == DT_DIR;
    all.push_back({ name, folder });
  }
  closedir(dir);
  std::sort(all.begin(), all.end(), [](const Entry& a, const Entry& b) {
    return a.folder != b.folder ? a.folder : a.name < b.name;
  });
  return all;
}

std::vector<BrowseEntry> BrowseFolder(const std::string& root, const std::string& rel_path, std::string* error) {
  std::vector<BrowseEntry> all;
  std::string dir_path;
  if (!ResolveSafeBrowsePath(root, rel_path, &dir_path, error)) return all;

  const int dfd = open(dir_path.c_str(), O_RDONLY | O_DIRECTORY | O_NOFOLLOW | O_CLOEXEC);
  if (dfd < 0) {
    if (error != nullptr) *error = std::string("Cannot open folder: ") + std::strerror(errno);
    return all;
  }
  DIR* dir = fdopendir(dfd);
  if (dir == nullptr) {
    close(dfd);
    if (error != nullptr) *error = "Cannot read folder.";
    return all;
  }
  while (const dirent* e = readdir(dir)) {
    const std::string name = e->d_name;
    if (name.empty() || name[0] == '.') continue;
    const std::string full = dir_path + (dir_path == "/" ? "" : "/") + name;
    struct stat st = {};
    // lstat skips symlinks so they cannot escape to /data or elsewhere.
    if (lstat(full.c_str(), &st) != 0) continue;
    if (S_ISLNK(st.st_mode)) continue;
    if (!S_ISDIR(st.st_mode) && !S_ISREG(st.st_mode)) continue;
    const std::string child_rel = rel_path.empty() ? name : (rel_path + "/" + name);
    all.push_back({ name, child_rel, S_ISREG(st.st_mode) ? static_cast<uint64_t>(st.st_size) : 0,
                    S_ISDIR(st.st_mode) });
  }
  closedir(dir);
  std::sort(all.begin(), all.end(), [](const BrowseEntry& a, const BrowseEntry& b) {
    return a.is_dir != b.is_dir ? a.is_dir : a.name < b.name;
  });
  return all;
}

}  // namespace ryu
