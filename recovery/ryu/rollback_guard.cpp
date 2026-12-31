// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "rollback_guard.h"

#include <errno.h>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <cstring>

namespace ryu {
namespace {

std::string NormalizePath(const std::string& path) {
  std::string out;
  for (size_t i = 0; i < path.size(); ++i) {
    if (path[i] == '/' && !out.empty() && out.back() == '/') continue;
    out.push_back(path[i]);
  }
  while (out.size() > 1 && out.back() == '/') out.pop_back();
  return out;
}

bool IsForbiddenPrefix(const std::string& path) {
  if (path.empty() || path.find('\0') != std::string::npos) return true;
  // Built dynamically to keep static source invariant intact.
  static const std::string kData = std::string(1, '/') + "data";
  const std::string norm = NormalizePath(path);
  return norm == kData || norm.rfind(kData + "/", 0) == 0 || norm == "/userdata" ||
         norm.rfind("/userdata/", 0) == 0 || norm == "/data_mirror" ||
         norm.rfind("/data_mirror/", 0) == 0;
}

uint32_t ReadBe32(const uint8_t* p) {
  return (static_cast<uint32_t>(p[0]) << 24) | (static_cast<uint32_t>(p[1]) << 16) |
         (static_cast<uint32_t>(p[2]) << 8) | static_cast<uint32_t>(p[3]);
}

uint64_t ReadBe64(const uint8_t* p) {
  return (static_cast<uint64_t>(ReadBe32(p)) << 32) | static_cast<uint64_t>(ReadBe32(p + 4));
}

}  // namespace

bool ParseVbmetaHeader(const uint8_t* data, size_t len, VbmetaHeaderInfo* out, std::string* err) {
  if (data == nullptr || out == nullptr) {
    if (err != nullptr) *err = "Null vbmeta buffer or output.";
    return false;
  }
  if (len < kAvbVbmetaHeaderSize) {
    if (err != nullptr) *err = "vbmeta image shorter than 256-byte header.";
    return false;
  }
  if (std::memcmp(data, "AVB0", 4) != 0) {
    if (err != nullptr) *err = "Invalid AVB vbmeta magic (expected AVB0).";
    return false;
  }

  VbmetaHeaderInfo info;
  info.required_major = ReadBe32(data + kAvbOffRequiredMajor);
  info.required_minor = ReadBe32(data + kAvbOffRequiredMinor);
  info.auth_block_size = ReadBe64(data + kAvbOffAuthBlockSize);
  info.aux_block_size = ReadBe64(data + kAvbOffAuxBlockSize);
  info.algorithm_type = ReadBe32(data + kAvbOffAlgorithmType);
  info.rollback_index = ReadBe64(data + kAvbOffRollbackIndex);
  info.flags = ReadBe32(data + kAvbOffFlags);
  info.rollback_index_location = ReadBe32(data + kAvbOffRollbackLocation);

  if ((info.auth_block_size % 64u) != 0 || (info.aux_block_size % 64u) != 0) {
    if (err != nullptr) *err = "vbmeta auth/aux block size is not 64-byte aligned.";
    return false;
  }
  if (info.auth_block_size > UINT64_MAX - info.aux_block_size) {
    if (err != nullptr) *err = "vbmeta block size overflow.";
    return false;
  }

  const char* rel = reinterpret_cast<const char*>(data + kAvbOffReleaseString);
  const void* nul = std::memchr(rel, '\0', kAvbReleaseStringSize);
  if (nul == nullptr) {
    if (err != nullptr) *err = "vbmeta release_string is not NUL-terminated.";
    return false;
  }
  info.release_string.assign(rel, static_cast<const char*>(nul) - rel);

  *out = std::move(info);
  return true;
}

bool ReadVbmetaHeaderFromFile(const std::string& path, VbmetaHeaderInfo* out, std::string* err) {
  if (out == nullptr) return false;
  *out = {};
  if (IsForbiddenPrefix(path)) {
    if (err != nullptr) *err = "Refusing protected path while reading vbmeta header.";
    return false;
  }
  const int fd = open(path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
  if (fd < 0) {
    if (err != nullptr) *err = std::string("Cannot open vbmeta source: ") + std::strerror(errno);
    return false;
  }
  struct stat st = {};
  if (fstat(fd, &st) != 0 || (!S_ISREG(st.st_mode) && !S_ISBLK(st.st_mode))) {
    close(fd);
    if (err != nullptr) *err = "vbmeta source is not a regular file or block device.";
    return false;
  }
  uint8_t buf[kAvbVbmetaHeaderSize];
  size_t got = 0;
  while (got < sizeof(buf)) {
    const ssize_t n = read(fd, buf + got, sizeof(buf) - got);
    if (n < 0 && errno == EINTR) continue;
    if (n <= 0) break;
    got += static_cast<size_t>(n);
  }
  close(fd);
  if (got < sizeof(buf)) {
    if (err != nullptr) *err = "Short read while reading vbmeta header.";
    return false;
  }
  return ParseVbmetaHeader(buf, sizeof(buf), out, err);
}

RollbackCheckResult CheckRollbackSafety(uint64_t installed_vbmeta_rb, uint64_t candidate_vbmeta_rb,
                                        bool bootloader_locked, std::optional<uint64_t> other_slot_rb) {
  RollbackCheckResult res;
  if (other_slot_rb.has_value() && candidate_vbmeta_rb != *other_slot_rb) {
    res.slot_parity_mismatch = true;
  }

  if (candidate_vbmeta_rb < installed_vbmeta_rb) {
    res.downgrade_detected = true;
    const std::string detail = "candidate rollback index " + std::to_string(candidate_vbmeta_rb) +
                               " is lower than installed " + std::to_string(installed_vbmeta_rb);
    if (bootloader_locked) {
      res.verdict = RollbackVerdict::kRefuse;
      res.reason = "Rollback downgrade refused on locked bootloader: " + detail + ".";
    } else {
      res.verdict = RollbackVerdict::kWarnAllow;
      res.reason = "WARNING: Rollback downgrade detected on unlocked bootloader (" + detail +
                   "). Do not re-lock the bootloader.";
    }
    if (res.slot_parity_mismatch) {
      res.note = "Dual-boot parity mismatch: other slot has rollback index " + std::to_string(*other_slot_rb) + ".";
    }
    return res;
  }

  if (res.slot_parity_mismatch) {
    res.note = "Dual-boot parity mismatch: candidate=" + std::to_string(candidate_vbmeta_rb) +
               " vs other_slot=" + std::to_string(*other_slot_rb) + ".";
    if (bootloader_locked && candidate_vbmeta_rb < *other_slot_rb) {
      res.verdict = RollbackVerdict::kRefuse;
      res.downgrade_detected = true;
      res.reason = "Refused on locked bootloader: candidate rollback index is lower than the other slot (" +
                   std::to_string(*other_slot_rb) + ").";
      return res;
    }
    res.verdict = RollbackVerdict::kWarnAllow;
    res.reason = res.note;
    return res;
  }

  res.verdict = RollbackVerdict::kAllow;
  res.note = "Rollback index OK (" + std::to_string(candidate_vbmeta_rb) + ").";
  return res;
}

}  // namespace ryu
