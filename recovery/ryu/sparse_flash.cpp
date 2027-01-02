// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "sparse_flash.h"

#include <errno.h>
#include <fcntl.h>
#include <linux/fs.h>
#include <openssl/evp.h>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstring>

#include "ryu_common.h"

namespace ryu {
namespace {

using internal::HexDigest;
bool IsForbiddenPrefix(const std::string& path) { return internal::IsForbiddenDataPrefix(path); }

constexpr size_t kMinFileHdrSz = 28;
constexpr size_t kMinChunkHdrSz = 12;
constexpr size_t kBufSize = 65536;
constexpr uint32_t kMaxChunks = 1u << 21;  // each written chunk is remembered for the read-back

uint16_t ReadLe16(const uint8_t* p) {
  return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
}

uint32_t ReadLe32(const uint8_t* p) {
  return static_cast<uint32_t>(p[0]) | (static_cast<uint32_t>(p[1]) << 8) |
         (static_cast<uint32_t>(p[2]) << 16) | (static_cast<uint32_t>(p[3]) << 24);
}

bool WriteAllAt(int fd, uint64_t offset, const uint8_t* data, size_t len) {
  while (len > 0) {
    const ssize_t w = pwrite(fd, data, len, static_cast<off_t>(offset));
    if (w < 0 && errno == EINTR) continue;
    if (w <= 0) return false;
    data += w;
    offset += static_cast<uint64_t>(w);
    len -= static_cast<size_t>(w);
  }
  return true;
}

bool ReadAllAt(int fd, uint64_t offset, uint8_t* data, size_t len) {
  while (len > 0) {
    const ssize_t r = pread(fd, data, len, static_cast<off_t>(offset));
    if (r < 0 && errno == EINTR) continue;
    if (r <= 0) return false;
    data += r;
    offset += static_cast<uint64_t>(r);
    len -= static_cast<size_t>(r);
  }
  return true;
}

class MultiPartReader {
 public:
  explicit MultiPartReader(const std::vector<std::string>& paths, const std::vector<std::string>& part_sha256 = {})
      : paths_(paths), part_sha256_(part_sha256) {}
  ~MultiPartReader() {
    if (fd_ >= 0) close(fd_);
    if (ctx_ != nullptr) EVP_MD_CTX_free(ctx_);
    if (part_ctx_ != nullptr) EVP_MD_CTX_free(part_ctx_);
  }

  bool Open(std::string* err) {
    if (paths_.empty()) {
      if (err != nullptr) *err = "No sparse image files provided.";
      return false;
    }
    for (const std::string& p : paths_) {
      if (IsForbiddenPrefix(p)) {
        if (err != nullptr) *err = "Refusing protected path in sparse image input.";
        return false;
      }
      struct stat st = {};
      if (lstat(p.c_str(), &st) != 0 || S_ISLNK(st.st_mode) || !S_ISREG(st.st_mode)) {
        if (err != nullptr) *err = "Sparse input missing or not a regular file: " + p;
        return false;
      }
    }
    if (!part_sha256_.empty() && part_sha256_.size() != paths_.size()) {
      if (err != nullptr) *err = "Every sparse part needs its SHA-256.";
      return false;
    }
    ctx_ = EVP_MD_CTX_new();
    part_ctx_ = EVP_MD_CTX_new();
    if (ctx_ == nullptr || part_ctx_ == nullptr || EVP_DigestInit_ex(ctx_, EVP_sha256(), nullptr) != 1) {
      if (err != nullptr) *err = "SHA-256 init failed.";
      return false;
    }
    return OpenNext(err);
  }

  bool ReadExact(uint8_t* dst, size_t len, std::string* err) {
    size_t got = 0;
    while (got < len) {
      if (fd_ < 0 && !OpenNext(err)) {
        if (err != nullptr && err->empty()) *err = "Unexpected end of sparse stream.";
        return false;
      }
      if (fd_ < 0) {
        if (err != nullptr) *err = "Unexpected end of sparse stream.";
        return false;
      }
      const ssize_t n = read(fd_, dst + got, len - got);
      if (n < 0 && errno == EINTR) continue;
      if (n < 0) {
        if (err != nullptr) *err = std::string("Read failed: ") + std::strerror(errno);
        return false;
      }
      if (n == 0) {
        if (!FinishPart(err)) return false;
        continue;
      }
      if (EVP_DigestUpdate(ctx_, dst + got, static_cast<size_t>(n)) != 1 ||
          EVP_DigestUpdate(part_ctx_, dst + got, static_cast<size_t>(n)) != 1) {
        if (err != nullptr) *err = "SHA-256 update failed.";
        return false;
      }
      got += static_cast<size_t>(n);
    }
    return true;
  }

  bool Skip(uint64_t len, std::string* err) {
    uint8_t tmp[4096];
    while (len > 0) {
      const size_t step = static_cast<size_t>(std::min<uint64_t>(sizeof(tmp), len));
      if (!ReadExact(tmp, step, err)) return false;
      len -= step;
    }
    return true;
  }

  // Moves on without reading, so the checksums mean nothing afterwards. For ValidateSparseStream only.
  bool SeekPast(uint64_t len, std::string* err) {
    while (len > 0) {
      if (fd_ < 0 && !OpenNext(err)) return false;
      struct stat st = {};
      const off_t at = fd_ < 0 ? -1 : lseek(fd_, 0, SEEK_CUR);
      if (at < 0 || fstat(fd_, &st) != 0) {
        if (err != nullptr) *err = "Unexpected end of sparse stream.";
        return false;
      }
      const uint64_t left = st.st_size > at ? static_cast<uint64_t>(st.st_size - at) : 0;
      if (left == 0) {
        close(fd_);
        fd_ = -1;
        continue;
      }
      const uint64_t step = std::min(left, len);
      if (lseek(fd_, static_cast<off_t>(step), SEEK_CUR) < 0) {
        if (err != nullptr) *err = "Cannot read sparse input.";
        return false;
      }
      len -= step;
    }
    return true;
  }

  bool AtEof(std::string* err) {
    uint8_t probe = 0;
    while (true) {
      if (fd_ < 0) {
        if (idx_ >= paths_.size()) return true;
        if (!OpenNext(err)) return false;
      }
      const ssize_t n = read(fd_, &probe, 1);
      if (n < 0 && errno == EINTR) continue;
      if (n < 0) {
        if (err != nullptr) *err = std::string("Read failed: ") + std::strerror(errno);
        return false;
      }
      if (n == 0) {
        if (!FinishPart(err)) return false;
        continue;
      }
      if (err != nullptr) *err = "Unexpected trailing data after sparse chunks.";
      return false;
    }
  }

  bool FinishSha256(std::string* out_hex) {
    unsigned char digest[EVP_MAX_MD_SIZE];
    unsigned int dlen = 0;
    if (ctx_ == nullptr || EVP_DigestFinal_ex(ctx_, digest, &dlen) != 1 || dlen != 32) return false;
    EVP_MD_CTX_free(ctx_);
    ctx_ = nullptr;
    *out_hex = HexDigest(digest, dlen);
    return true;
  }

 private:
  // The open part has been read to its end: compare it with what the kit promised.
  bool FinishPart(std::string* err) {
    close(fd_);
    fd_ = -1;
    if (part_sha256_.empty()) return true;
    unsigned char d[EVP_MAX_MD_SIZE];
    unsigned int dl = 0;
    if (EVP_DigestFinal_ex(part_ctx_, d, &dl) != 1 || HexDigest(d, dl) != part_sha256_[idx_ - 1]) {
      if (err != nullptr) *err = "The USB drive returned different data than when it was checked: " + paths_[idx_ - 1];
      return false;
    }
    return true;
  }

  bool OpenNext(std::string* err) {
    if (fd_ >= 0) {
      close(fd_);
      fd_ = -1;
    }
    if (idx_ >= paths_.size()) return true;
    const std::string& p = paths_[idx_++];
    fd_ = open(p.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (fd_ < 0) {
      if (err != nullptr) *err = "Cannot open sparse input (refusing symlinks): " + p;
      return false;
    }
    struct stat st = {};
    if (fstat(fd_, &st) != 0 || !S_ISREG(st.st_mode)) {
      close(fd_);
      fd_ = -1;
      if (err != nullptr) *err = "Sparse input is not a regular file: " + p;
      return false;
    }
    return EVP_DigestInit_ex(part_ctx_, EVP_sha256(), nullptr) == 1;
  }

  std::vector<std::string> paths_;
  std::vector<std::string> part_sha256_;
  size_t idx_ = 0;
  int fd_ = -1;
  EVP_MD_CTX* ctx_ = nullptr;
  EVP_MD_CTX* part_ctx_ = nullptr;
};

bool ParseHeader(MultiPartReader& reader, SparseInfo* out, std::string* err) {
  uint8_t hdr[kMinFileHdrSz];
  if (!reader.ReadExact(hdr, kMinFileHdrSz, err)) return false;

  SparseInfo info;
  const uint32_t magic = ReadLe32(hdr + 0);
  info.major_version = ReadLe16(hdr + 4);
  info.minor_version = ReadLe16(hdr + 6);
  info.file_hdr_sz = ReadLe16(hdr + 8);
  info.chunk_hdr_sz = ReadLe16(hdr + 10);
  info.blk_sz = ReadLe32(hdr + 12);
  info.total_blks = ReadLe32(hdr + 16);
  info.total_chunks = ReadLe32(hdr + 20);
  info.image_checksum = ReadLe32(hdr + 24);

  if (magic != kSparseHeaderMagic) {
    if (err != nullptr) *err = "Invalid Android sparse magic.";
    return false;
  }
  if (info.major_version != 1) {
    if (err != nullptr) *err = "Unsupported sparse image major version.";
    return false;
  }
  if (info.file_hdr_sz < kMinFileHdrSz) {
    if (err != nullptr) *err = "Sparse file header size is below 28 bytes.";
    return false;
  }
  if (info.chunk_hdr_sz < kMinChunkHdrSz) {
    if (err != nullptr) *err = "Sparse chunk header size is below 12 bytes.";
    return false;
  }
  if (info.blk_sz == 0 || (info.blk_sz % 4096u) != 0) {
    if (err != nullptr) *err = "Sparse block size must be a positive multiple of 4096.";
    return false;
  }
  if (static_cast<uint64_t>(info.total_blks) > UINT64_MAX / info.blk_sz) {
    if (err != nullptr) *err = "Sparse expanded size overflow.";
    return false;
  }
  info.expanded_bytes = static_cast<uint64_t>(info.total_blks) * static_cast<uint64_t>(info.blk_sz);
  if (info.expanded_bytes == 0 || info.total_chunks == 0) {
    if (err != nullptr) *err = "Sparse image has zero blocks or zero chunks.";
    return false;
  }
  if (info.file_hdr_sz > kMinFileHdrSz) {
    if (!reader.Skip(info.file_hdr_sz - kMinFileHdrSz, err)) return false;
  }
  *out = info;
  return true;
}

struct WrittenSpan {
  uint64_t offset = 0;
  uint64_t bytes = 0;
  std::string sha256;
};

}  // namespace

bool ProbeSparseHeader(const std::vector<std::string>& part_paths, SparseInfo* out, std::string* err) {
  if (out == nullptr) return false;
  *out = {};
  MultiPartReader reader(part_paths);
  if (!reader.Open(err)) return false;
  return ParseHeader(reader, out, err);
}

bool ValidateSparseStream(const std::vector<std::string>& part_paths, SparseInfo* out, std::string* err) {
  if (out == nullptr) return false;
  *out = {};
  MultiPartReader reader(part_paths);
  if (!reader.Open(err) || !ParseHeader(reader, out, err)) return false;
  auto fail = [err](const char* why) {
    if (err != nullptr) *err = why;
    return false;
  };
  if (out->total_chunks > kMaxChunks) return fail("Sparse image has too many chunks.");
  uint64_t blocks = 0;
  for (uint32_t i = 0; i < out->total_chunks; ++i) {
    uint8_t ch[kMinChunkHdrSz];
    if (!reader.ReadExact(ch, sizeof(ch), err)) return false;
    const uint16_t type = ReadLe16(ch);
    const uint64_t chunk_blocks = ReadLe32(ch + 4);
    const uint64_t total_sz = ReadLe32(ch + 8);
    if (total_sz < out->chunk_hdr_sz) return fail("Sparse chunk total_sz smaller than chunk header size.");
    const uint64_t payload = total_sz - out->chunk_hdr_sz;
    blocks += chunk_blocks;
    if (blocks > out->total_blks) return fail("Sparse chunk extends beyond declared expanded image size.");
    const bool good = type == kSparseChunkRaw        ? payload == chunk_blocks * out->blk_sz
                      : type == kSparseChunkFill     ? payload == 4
                      : type == kSparseChunkDontCare ? payload == 0
                      : type == kSparseChunkCrc32    ? payload == 4 && chunk_blocks == 0
                                                     : false;
    if (!good) return fail("Sparse chunk has an unknown type or a wrong size.");
    if (!reader.SeekPast(total_sz - sizeof(ch), err)) return false;
  }
  if (blocks != out->total_blks) return fail("Sparse chunk block count does not match total_blks.");
  return reader.AtEof(err);
}

SparseFlashResult FlashSparseStream(
    const std::vector<std::string>& part_paths, const std::string& target_path,
    bool verify_readback, uint64_t max_target_bytes,
    SparseProgressCallback progress, const std::vector<std::string>& part_sha256) {
  SparseFlashResult res;
  if (IsForbiddenPrefix(target_path)) {
    res.error = "Refusing to flash to a protected path.";
    return res;
  }

  SparseInfo checked;
  if (!ValidateSparseStream(part_paths, &checked, &res.error)) return res;

  MultiPartReader reader(part_paths, part_sha256);
  if (!reader.Open(&res.error)) return res;
  if (!ParseHeader(reader, &res.info, &res.error)) return res;

  struct stat tst = {};
  if (lstat(target_path.c_str(), &tst) != 0 || S_ISLNK(tst.st_mode) ||
      (!S_ISREG(tst.st_mode) && !S_ISBLK(tst.st_mode))) {
    res.error = "Target must be an existing regular file or block device (not a symlink).";
    return res;
  }

  // O_EXCL on a block device: the kernel refuses if it is mounted or part of a mapped device.
  const int out_fd =
      open(target_path.c_str(), O_RDWR | O_NOFOLLOW | O_CLOEXEC | (S_ISBLK(tst.st_mode) ? O_EXCL : 0));
  if (out_fd < 0) {
    res.error = std::string("Cannot open target for writing: ") + std::strerror(errno);
    return res;
  }

  uint64_t target_cap = max_target_bytes;
  if (target_cap == 0) {
    if (S_ISBLK(tst.st_mode)) {
      uint64_t bytes = 0;
      if (ioctl(out_fd, BLKGETSIZE64, &bytes) == 0) target_cap = bytes;
    } else if (S_ISREG(tst.st_mode)) {
      target_cap = static_cast<uint64_t>(tst.st_size);
    }
  }
  if (target_cap == 0 || res.info.expanded_bytes > target_cap) {
    close(out_fd);
    res.error = "Sparse expanded image size exceeds target partition bounds.";
    return res;
  }

  uint64_t out_offset = 0;
  uint64_t blocks_seen = 0;
  std::vector<uint8_t> buf(kBufSize);
  std::vector<WrittenSpan> spans;

  for (uint32_t ci = 0; ci < res.info.total_chunks; ++ci) {
    uint8_t ch[kMinChunkHdrSz];
    if (!reader.ReadExact(ch, kMinChunkHdrSz, &res.error)) {
      close(out_fd);
      return res;
    }
    const uint16_t chunk_type = ReadLe16(ch + 0);
    const uint32_t chunk_sz = ReadLe32(ch + 4);
    const uint32_t total_sz = ReadLe32(ch + 8);

    if (total_sz < res.info.chunk_hdr_sz) {
      close(out_fd);
      res.error = "Sparse chunk total_sz smaller than chunk header size.";
      return res;
    }
    if (res.info.chunk_hdr_sz > kMinChunkHdrSz) {
      if (!reader.Skip(res.info.chunk_hdr_sz - kMinChunkHdrSz, &res.error)) {
        close(out_fd);
        return res;
      }
    }
    const uint64_t payload_sz = static_cast<uint64_t>(total_sz) - res.info.chunk_hdr_sz;
    if (static_cast<uint64_t>(chunk_sz) > UINT64_MAX / res.info.blk_sz) {
      close(out_fd);
      res.error = "Sparse chunk size overflow.";
      return res;
    }
    const uint64_t chunk_bytes = static_cast<uint64_t>(chunk_sz) * res.info.blk_sz;
    if (out_offset > res.info.expanded_bytes || chunk_bytes > res.info.expanded_bytes - out_offset) {
      close(out_fd);
      res.error = "Sparse chunk extends beyond declared expanded image size.";
      return res;
    }

    if (chunk_type == kSparseChunkRaw) {
      if (payload_sz != chunk_bytes) {
        close(out_fd);
        res.error = "RAW chunk payload size mismatch.";
        return res;
      }
      EVP_MD_CTX* sctx = verify_readback ? EVP_MD_CTX_new() : nullptr;
      if (verify_readback && (sctx == nullptr || EVP_DigestInit_ex(sctx, EVP_sha256(), nullptr) != 1)) {
        if (sctx != nullptr) EVP_MD_CTX_free(sctx);
        close(out_fd);
        res.error = "SHA-256 init failed for span verification.";
        return res;
      }
      const uint64_t span_start = out_offset;
      uint64_t left = chunk_bytes;
      while (left > 0) {
        const size_t step = static_cast<size_t>(std::min<uint64_t>(buf.size(), left));
        if (!reader.ReadExact(buf.data(), step, &res.error)) {
          if (sctx != nullptr) EVP_MD_CTX_free(sctx);
          close(out_fd);
          return res;
        }
        if (!WriteAllAt(out_fd, out_offset, buf.data(), step)) {
          if (sctx != nullptr) EVP_MD_CTX_free(sctx);
          close(out_fd);
          res.error = std::string("Write failed: ") + std::strerror(errno);
          return res;
        }
        if (sctx != nullptr && EVP_DigestUpdate(sctx, buf.data(), step) != 1) {
          EVP_MD_CTX_free(sctx);
          close(out_fd);
          res.error = "SHA-256 update failed for span verification.";
          return res;
        }
        out_offset += step;
        res.written_bytes += step;
        left -= step;
        if (progress) progress(out_offset, res.info.expanded_bytes, "write");
      }
      if (sctx != nullptr) {
        unsigned char d[EVP_MAX_MD_SIZE];
        unsigned int dl = 0;
        const bool ok = EVP_DigestFinal_ex(sctx, d, &dl) == 1 && dl == 32;
        EVP_MD_CTX_free(sctx);
        if (!ok) {
          close(out_fd);
          res.error = "SHA-256 finalize failed.";
          return res;
        }
        if (chunk_bytes > 0) spans.push_back({ span_start, chunk_bytes, HexDigest(d, dl) });
      }
      blocks_seen += chunk_sz;
    } else if (chunk_type == kSparseChunkFill) {
      if (payload_sz != 4) {
        close(out_fd);
        res.error = "FILL chunk payload must be exactly 4 bytes.";
        return res;
      }
      uint8_t fill[4];
      if (!reader.ReadExact(fill, 4, &res.error)) {
        close(out_fd);
        return res;
      }
      for (size_t i = 0; i < buf.size(); i += 4) std::memcpy(buf.data() + i, fill, 4);

      EVP_MD_CTX* sctx = verify_readback ? EVP_MD_CTX_new() : nullptr;
      if (verify_readback && (sctx == nullptr || EVP_DigestInit_ex(sctx, EVP_sha256(), nullptr) != 1)) {
        if (sctx != nullptr) EVP_MD_CTX_free(sctx);
        close(out_fd);
        res.error = "SHA-256 init failed for FILL verification.";
        return res;
      }
      const uint64_t span_start = out_offset;
      uint64_t left = chunk_bytes;
      while (left > 0) {
        const size_t step = static_cast<size_t>(std::min<uint64_t>(buf.size(), left));
        if (!WriteAllAt(out_fd, out_offset, buf.data(), step)) {
          if (sctx != nullptr) EVP_MD_CTX_free(sctx);
          close(out_fd);
          res.error = std::string("FILL write failed: ") + std::strerror(errno);
          return res;
        }
        if (sctx != nullptr && EVP_DigestUpdate(sctx, buf.data(), step) != 1) {
          EVP_MD_CTX_free(sctx);
          close(out_fd);
          res.error = "SHA-256 update failed for FILL verification.";
          return res;
        }
        out_offset += step;
        res.written_bytes += step;
        left -= step;
        if (progress) progress(out_offset, res.info.expanded_bytes, "write");
      }
      if (sctx != nullptr) {
        unsigned char d[EVP_MAX_MD_SIZE];
        unsigned int dl = 0;
        const bool ok = EVP_DigestFinal_ex(sctx, d, &dl) == 1 && dl == 32;
        EVP_MD_CTX_free(sctx);
        if (!ok) {
          close(out_fd);
          res.error = "SHA-256 finalize failed.";
          return res;
        }
        if (chunk_bytes > 0) spans.push_back({ span_start, chunk_bytes, HexDigest(d, dl) });
      }
      blocks_seen += chunk_sz;
    } else if (chunk_type == kSparseChunkDontCare) {
      if (payload_sz != 0) {
        close(out_fd);
        res.error = "DONT_CARE chunk must have zero payload bytes.";
        return res;
      }
      out_offset += chunk_bytes;
      blocks_seen += chunk_sz;
    } else if (chunk_type == kSparseChunkCrc32) {
      if (chunk_sz != 0 || payload_sz != 4) {
        close(out_fd);
        res.error = "CRC32 chunk must have 0 blocks and 4-byte payload.";
        return res;
      }
      if (!reader.Skip(4, &res.error)) {
        close(out_fd);
        return res;
      }
    } else {
      close(out_fd);
      res.error = "Unknown sparse chunk type.";
      return res;
    }

    ++res.chunks_processed;
    if (progress && (chunk_type == kSparseChunkDontCare || chunk_type == kSparseChunkCrc32)) {
      progress(out_offset, res.info.expanded_bytes, "write");
    }
  }

  if (blocks_seen != res.info.total_blks) {
    close(out_fd);
    res.error = "Sparse chunk block count does not match total_blks.";
    return res;
  }
  if (!reader.AtEof(&res.error)) {
    close(out_fd);
    return res;
  }
  if (fsync(out_fd) != 0) {
    close(out_fd);
    res.error = "fsync failed after sparse write.";
    return res;
  }
  close(out_fd);

  if (verify_readback && !spans.empty()) {
    const int check_fd = open(target_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC);
    if (check_fd < 0) {
      res.error = "Cannot reopen target for read-back verification.";
      return res;
    }
    if (S_ISBLK(tst.st_mode)) ioctl(check_fd, BLKFLSBUF, 0);
    uint64_t verify_total = 0;
    uint64_t verify_done = 0;
    for (const WrittenSpan& span : spans) verify_total += span.bytes;
    for (const WrittenSpan& span : spans) {
      EVP_MD_CTX* vctx = EVP_MD_CTX_new();
      bool ok = vctx != nullptr && EVP_DigestInit_ex(vctx, EVP_sha256(), nullptr) == 1;
      uint64_t off = span.offset;
      uint64_t left = span.bytes;
      while (ok && left > 0) {
        const size_t step = static_cast<size_t>(std::min<uint64_t>(buf.size(), left));
        if (!ReadAllAt(check_fd, off, buf.data(), step) || EVP_DigestUpdate(vctx, buf.data(), step) != 1) {
          ok = false;
          break;
        }
        off += step;
        left -= step;
        verify_done += step;
        if (progress) progress(verify_done, verify_total, "verify");
      }
      unsigned char d[EVP_MAX_MD_SIZE];
      unsigned int dl = 0;
      ok = ok && EVP_DigestFinal_ex(vctx, d, &dl) == 1 && dl == 32;
      if (vctx != nullptr) EVP_MD_CTX_free(vctx);
      if (!ok || HexDigest(d, dl) != span.sha256) {
        close(check_fd);
        res.error = "Sparse read-back verification failed.";
        return res;
      }
    }
    close(check_fd);
  }

  if (!reader.FinishSha256(&res.input_sha256)) {
    res.error = "Failed computing sparse input SHA-256.";
    return res;
  }
  res.expanded_bytes = res.info.expanded_bytes;
  res.ok = true;
  return res;
}

SparseFlashResult FlashSparseImage(
    const std::vector<std::string>& part_paths, const std::string& target_path,
    bool verify_readback, uint64_t max_target_bytes,
    std::function<void(uint64_t done_bytes, uint64_t total_bytes)> progress) {
  SparseProgressCallback cb;
  if (progress) {
    cb = [progress](uint64_t done, uint64_t total, const std::string& phase) {
      if (phase == "write") progress(done, total);
    };
  }
  return FlashSparseStream(part_paths, target_path, verify_readback, max_target_bytes, std::move(cb));
}

}  // namespace ryu
