// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "usb_drive.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdio.h>
#include <sys/mount.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cctype>
#include <climits>
#include <sstream>

namespace ryu {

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
  unsigned long flags = MS_NOSUID | MS_NODEV | MS_NOEXEC | MS_NOATIME;
  if (!write) flags |= MS_RDONLY;
  mkdir(folder.c_str(), 0755);
  for (const std::string& block : FindUsbBlocks()) {
    state_ = State::kUnreadable;
    for (const char* type : { "vfat", "exfat" }) {
      if (mount(("/dev/block/" + block).c_str(), folder.c_str(), type, flags, type[0] == 'v' ? "utf8=1" : "") == 0) {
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

}  // namespace ryu
