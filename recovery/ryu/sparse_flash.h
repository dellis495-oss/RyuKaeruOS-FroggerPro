// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Pure C++ Android sparse image (0xed26ff3a) stream validator and flasher.
// Supports single .simg or multi-part FAT32-safe .part00/.part01 chunks concatenated logically.
#pragma once

#include <cstdint>
#include <functional>
#include <string>
#include <vector>

namespace ryu {

constexpr uint32_t kSparseHeaderMagic = 0xed26ff3au;
constexpr uint16_t kSparseChunkRaw = 0xCAC1u;
constexpr uint16_t kSparseChunkFill = 0xCAC2u;
constexpr uint16_t kSparseChunkDontCare = 0xCAC3u;
constexpr uint16_t kSparseChunkCrc32 = 0xCAC4u;

using SparseProgressCallback = std::function<void(uint64_t done_bytes, uint64_t total_bytes, const std::string& phase)>;

struct SparseInfo {
  uint16_t major_version = 0;
  uint16_t minor_version = 0;
  uint16_t file_hdr_sz = 0;
  uint16_t chunk_hdr_sz = 0;
  uint32_t blk_sz = 0;
  uint32_t total_blks = 0;
  uint32_t total_chunks = 0;
  uint32_t image_checksum = 0;
  uint64_t expanded_bytes = 0;
};

struct SparseFlashResult {
  bool ok = false;
  SparseInfo info;
  uint64_t expanded_bytes = 0;
  uint64_t written_bytes = 0;
  uint32_t chunks_processed = 0;
  std::string input_sha256;
  std::string error;
};

// Validates and reads the Android sparse header across one or more concatenated part files.
// Uses O_NOFOLLOW and refuses forbidden data paths.
bool ProbeSparseHeader(const std::vector<std::string>& part_paths, SparseInfo* out, std::string* err);

// Also walks every chunk header (payloads are skipped, not read): a truncated or malformed image is
// found before anything is written.
bool ValidateSparseStream(const std::vector<std::string>& part_paths, SparseInfo* out, std::string* err);

// Flashes an Android sparse stream with monotonic byte-level progress callbacks ("write", "verify")
// and read-back SHA-256 verification of every written span (calling BLKFLSBUF on block devices).
// |part_sha256|, one per part, is compared with the very bytes that were written: a USB drive may
// return something else than it did when the kit was checked. A mounted target is refused.
SparseFlashResult FlashSparseStream(
    const std::vector<std::string>& part_paths, const std::string& target_path,
    bool verify_readback = true, uint64_t max_target_bytes = 0,
    SparseProgressCallback progress = nullptr, const std::vector<std::string>& part_sha256 = {});

// Backwards-compatible wrapper over FlashSparseStream.
SparseFlashResult FlashSparseImage(
    const std::vector<std::string>& part_paths, const std::string& target_path,
    bool verify_readback = true, uint64_t max_target_bytes = 0,
    std::function<void(uint64_t done_bytes, uint64_t total_bytes)> progress = nullptr);

}  // namespace ryu
