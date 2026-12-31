// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure C++ AvbVBMetaImageHeader parser and dual-boot rollback index safety guard.
// Offsets verified against external/avb/libavb/avb_vbmeta_image.h. Never touches /data.
#pragma once

#include <cstddef>
#include <cstdint>
#include <optional>
#include <string>

namespace ryu {

constexpr size_t kAvbVbmetaHeaderSize = 256;
constexpr size_t kAvbOffRequiredMajor = 4;
constexpr size_t kAvbOffRequiredMinor = 8;
constexpr size_t kAvbOffAuthBlockSize = 12;
constexpr size_t kAvbOffAuxBlockSize = 20;
constexpr size_t kAvbOffAlgorithmType = 28;
constexpr size_t kAvbOffRollbackIndex = 112;   // uint64_t big-endian (per AOSP AvbVBMetaImageHeader)
constexpr size_t kAvbOffFlags = 120;
constexpr size_t kAvbOffRollbackLocation = 124;
constexpr size_t kAvbOffReleaseString = 128;
constexpr size_t kAvbReleaseStringSize = 48;

struct VbmetaHeaderInfo {
  uint32_t required_major = 0;
  uint32_t required_minor = 0;
  uint64_t auth_block_size = 0;
  uint64_t aux_block_size = 0;
  uint32_t algorithm_type = 0;
  uint64_t rollback_index = 0;
  uint32_t flags = 0;
  uint32_t rollback_index_location = 0;
  std::string release_string;
};

enum class RollbackVerdict {
  kAllow,
  kWarnAllow,
  kRefuse,
};

struct RollbackCheckResult {
  RollbackVerdict verdict = RollbackVerdict::kAllow;
  bool downgrade_detected = false;
  bool slot_parity_mismatch = false;
  std::string reason;
  std::string note;
  bool ok() const { return verdict != RollbackVerdict::kRefuse; }
};

// Parses a raw 256-byte big-endian AvbVBMetaImageHeader (magic "AVB0").
bool ParseVbmetaHeader(const uint8_t* data, size_t len, VbmetaHeaderInfo* out, std::string* err);

// Reads the first 256 bytes of a regular file or block device (O_NOFOLLOW, refuses forbidden data prefix).
bool ReadVbmetaHeaderFromFile(const std::string& path, VbmetaHeaderInfo* out, std::string* err);

// Checks rollback index safety for candidate vs installed vbmeta (and optional other dual-boot slot).
// Locked bootloader: refuses downgrades, and any index that differs from the other slot's (as the PC
// flash tool does), because the higher one would lock the other slot out. Unlocked: only warns.
RollbackCheckResult CheckRollbackSafety(uint64_t installed_vbmeta_rb, uint64_t candidate_vbmeta_rb,
                                        bool bootloader_locked,
                                        std::optional<uint64_t> other_slot_rb = std::nullopt);

}  // namespace ryu
