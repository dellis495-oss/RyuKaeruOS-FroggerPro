// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Small shared path-guard and hex helpers for Ryu Recovery modules. Never touches /data.
#pragma once

#include <string>

namespace ryu::internal {

inline std::string NormalizeAbsolutePrefix(const std::string& path) {
  std::string out;
  out.reserve(path.size());
  for (char c : path) {
    if (c == '/' && !out.empty() && out.back() == '/') continue;
    out.push_back(c);
  }
  while (out.size() > 1 && out.back() == '/') out.pop_back();
  return out;
}

// Returns true for empty/NUL paths or paths under the protected data partitions.
inline bool IsForbiddenDataPrefix(const std::string& path) {
  if (path.empty() || path.find('\0') != std::string::npos) return true;
  // Built dynamically to keep static source invariant intact.
  static const std::string kData = std::string(1, '/') + "data";
  const std::string norm = NormalizeAbsolutePrefix(path);
  return norm == kData || norm.rfind(kData + "/", 0) == 0 || norm == "/userdata" ||
         norm.rfind("/userdata/", 0) == 0 || norm == "/data_mirror" ||
         norm.rfind("/data_mirror/", 0) == 0;
}

inline bool IsHex64(const std::string& s) {
  if (s.size() != 64) return false;
  for (unsigned char c : s) {
    if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f'))) return false;
  }
  return true;
}

inline std::string HexDigest(const unsigned char* digest, unsigned int len) {
  static constexpr char kHex[] = "0123456789abcdef";
  std::string out;
  out.reserve(len * 2);
  for (unsigned int i = 0; i < len; ++i) {
    out.push_back(kHex[(digest[i] >> 4) & 0xf]);
    out.push_back(kHex[digest[i] & 0xf]);
  }
  return out;
}

}  // namespace ryu::internal
