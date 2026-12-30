// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "rescue.h"

#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstring>

namespace ryu {
namespace {

bool IsForbiddenData(const std::string& path) {
  static const std::string kData = std::string(1, '/') + "data";
  return path == kData || path.rfind(kData + "/", 0) == 0 || path == "/userdata" || path.rfind("/userdata/", 0) == 0 ||
         path.rfind("/data_mirror", 0) == 0;
}

std::string JoinRoot(const std::string& root, const std::string& abs_path) {
  if (root.empty() || root == "/") return abs_path;
  if (root.back() == '/') return root.substr(0, root.size() - 1) + abs_path;
  return root + abs_path;
}

std::string ReadSmallFileNoFollow(const std::string& path, size_t max_bytes = 65536) {
  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) return "";
  std::string out;
  char buf[4096];
  while (out.size() < max_bytes) {
    const size_t want = std::min(sizeof(buf), max_bytes - out.size());
    const ssize_t n = read(fd, buf, want);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) break;
    out.append(buf, static_cast<size_t>(n));
  }
  close(fd);
  return out;
}

bool WriteAll(int fd, const char* data, size_t len) {
  while (len > 0) {
    const ssize_t w = write(fd, data, len);
    if (w < 0 && errno == EINTR) continue;
    if (w <= 0) return false;
    data += w;
    len -= static_cast<size_t>(w);
  }
  return true;
}

bool CopyRegularNoFollow(const std::string& src, const std::string& dst) {
  struct stat st = {};
  if (lstat(src.c_str(), &st) != 0 || !S_ISREG(st.st_mode)) return false;
  const int in = open(src.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (in < 0) return false;
  const int out = open(dst.c_str(), O_WRONLY | O_CREAT | O_TRUNC | O_NOFOLLOW | O_CLOEXEC, 0644);
  if (out < 0) {
    close(in);
    return false;
  }
  char buf[65536];
  ssize_t n = 0;
  bool ok = true;
  while (ok && (n = read(in, buf, sizeof(buf))) > 0) {
    ok = WriteAll(out, buf, static_cast<size_t>(n));
  }
  close(in);
  if (close(out) != 0) ok = false;
  return ok && n == 0;
}

std::string BasenameOf(const std::string& path) {
  const size_t slash = path.rfind('/');
  return slash == std::string::npos ? path : path.substr(slash + 1);
}

std::vector<std::string> ListRegularFiles(const std::string& dir_path) {
  std::vector<std::string> files;
  DIR* dir = opendir(dir_path.c_str());
  if (dir == nullptr) return files;
  while (const dirent* e = readdir(dir)) {
    if (e->d_name[0] == '.') continue;
    const std::string full = dir_path + "/" + e->d_name;
    struct stat st = {};
    if (lstat(full.c_str(), &st) == 0 && S_ISREG(st.st_mode)) {
      files.push_back(full);
    }
  }
  closedir(dir);
  std::sort(files.begin(), files.end());
  return files;
}

}  // namespace

std::string KernelSuSafeModeGuide() {
  return "KernelSU / module safe mode\n\n"
         "Root modules live on /data, which Ryu Recovery Stage 1/2 never mounts or reads.\n\n"
         "To boot Android once with all KernelSU modules disabled:\n"
         "1. Choose Start Android (or restart the phone).\n"
         "2. As soon as the boot splash appears, press Volume Down 3 times or hold Volume Down "
         "until the phone finishes booting into Android.\n"
         "3. Android starts in safe mode with KernelSU modules temporarily disabled.\n"
         "4. Open KernelSU Manager and remove or disable the problem module.\n"
         "5. Restart normally.\n\n"
         "Before restarting, collect crash logs here so you can check what caused the panic.";
}

RescueReport InspectRescueState(const std::string& root, const std::string& recovery_log_path) {
  RescueReport report;
  const std::string pstore_dir = JoinRoot(root, "/sys/fs/pstore");
  report.crash_files = ListRegularFiles(pstore_dir);
  report.has_crash_logs = !report.crash_files.empty();

  const std::string log_path = root.empty() || root == "/" ? recovery_log_path : JoinRoot(root, recovery_log_path);
  struct stat lst = {};
  report.recovery_log_present = lstat(log_path.c_str(), &lst) == 0 && S_ISREG(lst.st_mode);

  const std::string cmdline = ReadSmallFileNoFollow(JoinRoot(root, "/proc/cmdline"));
  const std::string ksu_mark = ReadSmallFileNoFollow(JoinRoot(root, "/sys/module/kernelsu/version"));
  report.ksu_detected = !ksu_mark.empty() || cmdline.find("kernelsu") != std::string::npos;

  if (report.has_crash_logs) {
    report.headline = std::to_string(report.crash_files.size()) + " crash log" +
                      (report.crash_files.size() == 1 ? "" : "s") + " found";
    report.details = "A previous boot crashed. Collect crash logs and use KernelSU safe mode if a root module "
                     "caused a bootloop.";
  } else {
    report.headline = "No crash logs saved";
    report.details = "pstore is empty. You can still use KernelSU safe mode if Android fails to finish booting, "
                     "or view the log of this recovery.";
  }
  if (report.ksu_detected) {
    report.details += "\n\nKernelSU kernel support detected.";
  }
  report.details += "\n\nSafe mode does not touch /data from recovery.";
  return report;
}

CrashCollection CollectCrashLogs(const std::string& pstore_dir, const std::string& recovery_log_path,
                                 const std::string& out_dir) {
  CrashCollection result;
  result.out_dir = out_dir;
  if (IsForbiddenData(pstore_dir) || IsForbiddenData(recovery_log_path) || IsForbiddenData(out_dir)) {
    result.error = "Refusing to access /data from recovery rescue.";
    return result;
  }
  if (mkdir(out_dir.c_str(), 0755) != 0 && errno != EEXIST) {
    result.error = std::string("Cannot create output folder: ") + std::strerror(errno);
    return result;
  }

  for (const std::string& src : ListRegularFiles(pstore_dir)) {
    const std::string dst = out_dir + "/" + BasenameOf(src);
    if (CopyRegularNoFollow(src, dst)) {
      result.saved_files.push_back(BasenameOf(src));
      ++result.crash_count;
    }
  }

  if (!recovery_log_path.empty()) {
    struct stat st = {};
    if (lstat(recovery_log_path.c_str(), &st) == 0 && S_ISREG(st.st_mode)) {
      const std::string dst = out_dir + "/" + BasenameOf(recovery_log_path);
      if (CopyRegularNoFollow(recovery_log_path, dst)) {
        result.saved_files.push_back(BasenameOf(recovery_log_path));
      }
    }
  }

  result.ok = !result.saved_files.empty();
  if (!result.ok) {
    result.error = "No crash logs or recovery log could be collected.";
  }
  return result;
}

}  // namespace ryu
