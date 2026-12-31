// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Zero-dependency POSIX C++20 Android sparse (0xed26ff3a) stream writer with
// multi-part FAT32 chunk concatenation and fsync + BLKFLSBUF SHA-256 read-back verification.
//
// The structure of the whole image is checked before the target is opened, and each part is compared
// with its --sha256 while it is written: a USB drive may return something else than it did before.

#include <algorithm>
#include <array>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <fcntl.h>
#include <iostream>
#include <limits>
#include <linux/fs.h>
#include <string>
#include <sys/ioctl.h>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>

namespace {

constexpr uint32_t kSparseMagic = 0xED26FF3AU;
constexpr uint16_t kChunkRaw = 0xCAC1U;
constexpr uint16_t kChunkFill = 0xCAC2U;
constexpr uint16_t kChunkDontCare = 0xCAC3U;
constexpr uint16_t kChunkCrc32 = 0xCAC4U;
constexpr size_t kIoBufBytes = 1024U * 1024U;
constexpr uint32_t kMaxChunks = 1U << 21;  // each written chunk is remembered for the read-back

// Minimal FIPS 180-4 SHA-256 (zero external library dependency).
class Sha256 {
public:
    Sha256() { reset(); }

    void reset() {
        state_ = {0x6a09e667U, 0xbb67ae85U, 0x3c6ef372U, 0xa54ff53aU,
                  0x510e527fU, 0x9b05688cU, 0x1f83d9abU, 0x5be0cd19U};
        bit_count_ = 0;
        buf_len_ = 0;
    }

    void update(const uint8_t* data, size_t len) {
        bit_count_ += static_cast<uint64_t>(len) * 8ULL;
        while (len > 0) {
            size_t take = std::min(len, 64U - buf_len_);
            std::memcpy(buf_.data() + buf_len_, data, take);
            buf_len_ += take;
            data += take;
            len -= take;
            if (buf_len_ == 64U) {
                compress(buf_.data());
                buf_len_ = 0;
            }
        }
    }

    std::array<uint8_t, 32> finish() {
        buf_[buf_len_++] = 0x80U;
        if (buf_len_ > 56U) {
            while (buf_len_ < 64U) buf_[buf_len_++] = 0U;
            compress(buf_.data());
            buf_len_ = 0;
        }
        while (buf_len_ < 56U) buf_[buf_len_++] = 0U;
        for (int i = 7; i >= 0; --i) {
            buf_[buf_len_++] = static_cast<uint8_t>((bit_count_ >> (i * 8)) & 0xFFU);
        }
        compress(buf_.data());
        std::array<uint8_t, 32> out{};
        for (size_t i = 0; i < 8U; ++i) {
            out[i * 4 + 0] = static_cast<uint8_t>((state_[i] >> 24) & 0xFFU);
            out[i * 4 + 1] = static_cast<uint8_t>((state_[i] >> 16) & 0xFFU);
            out[i * 4 + 2] = static_cast<uint8_t>((state_[i] >> 8) & 0xFFU);
            out[i * 4 + 3] = static_cast<uint8_t>(state_[i] & 0xFFU);
        }
        return out;
    }

private:
    static uint32_t rotr(uint32_t x, uint32_t n) { return (x >> n) | (x << (32U - n)); }

    void compress(const uint8_t block[64]) {
        static constexpr uint32_t kK[64] = {
            0x428a2f98U, 0x71374491U, 0xb5c0fbcfU, 0xe9b5dba5U, 0x3956c25bU, 0x59f111f1U, 0x923f82a4U, 0xab1c5ed5U,
            0xd807aa98U, 0x12835b01U, 0x243185beU, 0x550c7dc3U, 0x72be5d74U, 0x80deb1feU, 0x9bdc06a7U, 0xc19bf174U,
            0xe49b69c1U, 0xefbe4786U, 0x0fc19dc6U, 0x240ca1ccU, 0x2de92c6fU, 0x4a7484aaU, 0x5cb0a9dcU, 0x76f988daU,
            0x983e5152U, 0xa831c66dU, 0xb00327c8U, 0xbf597fc7U, 0xc6e00bf3U, 0xd5a79147U, 0x06ca6351U, 0x14292967U,
            0x27b70a85U, 0x2e1b2138U, 0x4d2c6dfcU, 0x53380d13U, 0x650a7354U, 0x766a0abbU, 0x81c2c92eU, 0x92722c85U,
            0xa2bfe8a1U, 0xa81a664bU, 0xc24b8b70U, 0xc76c51a3U, 0xd192e819U, 0xd6990624U, 0xf40e3585U, 0x106aa070U,
            0x19a4c116U, 0x1e376c08U, 0x2748774cU, 0x34b0bcb5U, 0x391c0cb3U, 0x4ed8aa4aU, 0x5b9cca4fU, 0x682e6ff3U,
            0x748f82eeU, 0x78a5636fU, 0x84c87814U, 0x8cc70208U, 0x90befffaU, 0xa4506cebU, 0xbef9a3f7U, 0xc67178f2U,
        };
        uint32_t w[64]{};
        for (size_t i = 0; i < 16U; ++i) {
            w[i] = (static_cast<uint32_t>(block[i * 4 + 0]) << 24) |
                   (static_cast<uint32_t>(block[i * 4 + 1]) << 16) |
                   (static_cast<uint32_t>(block[i * 4 + 2]) << 8) |
                   static_cast<uint32_t>(block[i * 4 + 3]);
        }
        for (size_t i = 16U; i < 64U; ++i) {
            uint32_t s0 = rotr(w[i - 15], 7) ^ rotr(w[i - 15], 18) ^ (w[i - 15] >> 3);
            uint32_t s1 = rotr(w[i - 2], 17) ^ rotr(w[i - 2], 19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16] + s0 + w[i - 7] + s1;
        }
        uint32_t a = state_[0], b = state_[1], c = state_[2], d = state_[3];
        uint32_t e = state_[4], f = state_[5], g = state_[6], h = state_[7];
        for (size_t i = 0; i < 64U; ++i) {
            uint32_t S1 = rotr(e, 6) ^ rotr(e, 11) ^ rotr(e, 25);
            uint32_t ch = (e & f) ^ ((~e) & g);
            uint32_t t1 = h + S1 + ch + kK[i] + w[i];
            uint32_t S0 = rotr(a, 2) ^ rotr(a, 13) ^ rotr(a, 22);
            uint32_t maj = (a & b) ^ (a & c) ^ (b & c);
            uint32_t t2 = S0 + maj;
            h = g; g = f; f = e; e = d + t1;
            d = c; c = b; b = a; a = t1 + t2;
        }
        state_[0] += a; state_[1] += b; state_[2] += c; state_[3] += d;
        state_[4] += e; state_[5] += f; state_[6] += g; state_[7] += h;
    }

    std::array<uint32_t, 8> state_{};
    uint64_t bit_count_ = 0;
    std::array<uint8_t, 64> buf_{};
    size_t buf_len_ = 0;
};

uint16_t read_le16(const uint8_t* p) {
    return static_cast<uint16_t>(p[0]) | (static_cast<uint16_t>(p[1]) << 8);
}

uint32_t read_le32(const uint8_t* p) {
    return static_cast<uint32_t>(p[0]) |
           (static_cast<uint32_t>(p[1]) << 8) |
           (static_cast<uint32_t>(p[2]) << 16) |
           (static_cast<uint32_t>(p[3]) << 24);
}

bool pwrite_all(int fd, const uint8_t* buf, size_t len, uint64_t offset) {
    size_t done = 0;
    while (done < len) {
        ssize_t n = ::pwrite(fd, buf + done, len - done, static_cast<off_t>(offset + done));
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (n == 0) return false;
        done += static_cast<size_t>(n);
    }
    return true;
}

bool pread_all(int fd, uint8_t* buf, size_t len, uint64_t offset) {
    size_t done = 0;
    while (done < len) {
        ssize_t n = ::pread(fd, buf + done, len - done, static_cast<off_t>(offset + done));
        if (n < 0) {
            if (errno == EINTR) continue;
            return false;
        }
        if (n == 0) return false;
        done += static_cast<size_t>(n);
    }
    return true;
}

class MultiPartReader {
public:
    MultiPartReader(const std::vector<std::string>& paths, const std::vector<std::string>& sha256)
        : paths_(paths), sha256_(sha256) {}
    ~MultiPartReader() { close_cur(); }

    bool open_all_validate() {
        if (paths_.empty()) {
            std::cerr << "[ryu-sparse-write] ERROR: no input sparse files provided\n";
            return false;
        }
        for (const auto& p : paths_) {
            int fd = ::open(p.c_str(), O_RDONLY | O_NOFOLLOW);
            if (fd < 0) {
                std::cerr << "[ryu-sparse-write] ERROR: cannot open input " << p << ": " << std::strerror(errno) << "\n";
                return false;
            }
            struct stat st{};
            bool ok = (::fstat(fd, &st) == 0 && S_ISREG(st.st_mode) && st.st_size > 0);
            ::close(fd);
            if (!ok) {
                std::cerr << "[ryu-sparse-write] ERROR: input is not a non-empty regular file: " << p << "\n";
                return false;
            }
        }
        return true;
    }

    bool read_exact(uint8_t* dst, size_t len) {
        size_t got = 0;
        while (got < len) {
            if (fd_ < 0 && !open_next()) return false;
            ssize_t n = ::read(fd_, dst + got, len - got);
            if (n < 0) {
                if (errno == EINTR) continue;
                return false;
            }
            if (n == 0) {
                if (!finish_part()) return false;
                continue;
            }
            part_.update(dst + got, static_cast<size_t>(n));
            got += static_cast<size_t>(n);
        }
        return true;
    }

    bool skip_exact(uint64_t len) {
        std::vector<uint8_t> scratch(std::min<uint64_t>(len, 65536U));
        uint64_t rem = len;
        while (rem > 0) {
            size_t step = static_cast<size_t>(std::min<uint64_t>(rem, scratch.size()));
            if (!read_exact(scratch.data(), step)) return false;
            rem -= step;
        }
        return true;
    }

    // Moves on without reading. Only for a reader without checksums.
    bool seek_past(uint64_t len) {
        while (len > 0) {
            if (fd_ < 0 && !open_next()) return false;
            struct stat st{};
            const off_t at = ::lseek(fd_, 0, SEEK_CUR);
            if (at < 0 || ::fstat(fd_, &st) != 0) return false;
            const uint64_t left = st.st_size > at ? static_cast<uint64_t>(st.st_size - at) : 0;
            if (left == 0) {
                close_cur();
                continue;
            }
            const uint64_t step = std::min(left, len);
            if (::lseek(fd_, static_cast<off_t>(step), SEEK_CUR) < 0) return false;
            len -= step;
        }
        return true;
    }

    bool at_eof() {
        uint8_t probe = 0;
        while (true) {
            if (fd_ < 0 && idx_ >= paths_.size()) return true;
            if (fd_ < 0 && !open_next()) return false;
            ssize_t n = ::read(fd_, &probe, 1);
            if (n < 0) {
                if (errno == EINTR) continue;
                return false;
            }
            if (n == 0) {
                if (!finish_part()) return false;
                continue;
            }
            return false;
        }
    }

private:
    // The open part has been read to its end: compare it with what the kit promised.
    bool finish_part() {
        close_cur();
        const std::string& want = sha256_[idx_ - 1];
        if (want.empty()) return true;
        static const char* const kHex = "0123456789abcdef";
        std::string got;
        for (const uint8_t b : part_.finish()) {
            got += kHex[b >> 4];
            got += kHex[b & 15];
        }
        if (got == want) return true;
        std::cerr << "[ryu-sparse-write] ERROR: SHA-256 mismatch while writing " << paths_[idx_ - 1] << "\n";
        return false;
    }

    bool open_next() {
        if (idx_ >= paths_.size()) return false;
        fd_ = ::open(paths_[idx_].c_str(), O_RDONLY | O_NOFOLLOW);
        if (fd_ < 0) return false;
        part_.reset();
        idx_++;
        return true;
    }

    void close_cur() {
        if (fd_ >= 0) {
            ::close(fd_);
            fd_ = -1;
        }
    }

    const std::vector<std::string>& paths_;
    const std::vector<std::string>& sha256_;  // same length; "" = not checked
    Sha256 part_;
    size_t idx_ = 0;
    int fd_ = -1;
};

struct WrittenSpan {
    uint64_t offset = 0;
    uint64_t length = 0;
    std::array<uint8_t, 32> sha256{};
};

bool get_target_size(int fd, bool& is_blk, uint64_t& size_out) {
    struct stat st{};
    if (::fstat(fd, &st) != 0) return false;
    if (S_ISBLK(st.st_mode)) {
        is_blk = true;
        uint64_t bytes = 0;
        if (::ioctl(fd, BLKGETSIZE64, &bytes) != 0) return false;
        size_out = bytes;
        return true;
    }
    if (S_ISREG(st.st_mode)) {
        is_blk = false;
        if (st.st_size < 0) return false;
        size_out = static_cast<uint64_t>(st.st_size);
        return true;
    }
    return false;
}

// Walks all chunk headers. Whatever is malformed or cut off is found before anything is written.
bool check_structure(const std::vector<std::string>& parts) {
    const std::vector<std::string> unchecked(parts.size());
    MultiPartReader r(parts, unchecked);
    uint8_t h[28]{};
    if (!r.read_exact(h, sizeof(h)) || read_le32(h) != kSparseMagic) return false;
    const uint32_t file_hdr_sz = read_le16(h + 8), chunk_hdr_sz = read_le16(h + 10);
    const uint64_t blk_sz = read_le32(h + 12), total_blks = read_le32(h + 16);
    const uint32_t total_chunks = read_le32(h + 20);
    if (file_hdr_sz < sizeof(h) || chunk_hdr_sz < 12U || total_chunks > kMaxChunks) return false;
    if (!r.seek_past(file_hdr_sz - sizeof(h))) return false;
    uint64_t blocks = 0;
    for (uint32_t i = 0; i < total_chunks; ++i) {
        uint8_t ch[12]{};
        if (!r.read_exact(ch, sizeof(ch))) return false;
        const uint16_t type = read_le16(ch);
        const uint64_t chunk_blks = read_le32(ch + 4);
        const uint32_t total_sz = read_le32(ch + 8);
        if (total_sz < chunk_hdr_sz) return false;
        const uint64_t data_sz = total_sz - chunk_hdr_sz;
        blocks += chunk_blks;
        const bool good = type == kChunkRaw        ? data_sz == chunk_blks * blk_sz
                          : type == kChunkFill     ? data_sz == 4U
                          : type == kChunkDontCare ? data_sz == 0U
                          : type == kChunkCrc32    ? data_sz == 4U && chunk_blks == 0U
                                                   : false;
        if (!good || blocks > total_blks || !r.seek_past(total_sz - sizeof(ch))) return false;
    }
    return blocks == total_blks && r.at_eof();
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) {
        std::cerr << "usage: ryu-sparse-write <target_dev_or_file> [--sha256 <hex>] <sparse_part0> [[--sha256 <hex>] <sparse_part1> ...]\n";
        return 2;
    }
    std::string target = argv[1];
    std::vector<std::string> parts;
    std::vector<std::string> sums;
    for (int i = 2; i < argc; ++i) {
        std::string sum;
        if (std::strcmp(argv[i], "--sha256") == 0) {
            if (i + 2 >= argc || std::strlen(argv[i + 1]) != 64) {
                std::cerr << "[ryu-sparse-write] ERROR: --sha256 needs 64 hex digits and a file\n";
                return 2;
            }
            sum = argv[i + 1];
            i += 2;
        }
        parts.emplace_back(argv[i]);
        sums.push_back(sum);
    }

    MultiPartReader reader(parts, sums);
    if (!reader.open_all_validate()) return 1;
    if (!check_structure(parts)) {
        std::cerr << "[ryu-sparse-write] ERROR: malformed or truncated sparse image, nothing written\n";
        return 1;
    }

    uint8_t hdr[28]{};
    if (!reader.read_exact(hdr, sizeof(hdr))) {
        std::cerr << "[ryu-sparse-write] ERROR: truncated sparse header\n";
        return 1;
    }
    const uint32_t magic = read_le32(hdr + 0);
    const uint16_t major = read_le16(hdr + 4);
    const uint16_t file_hdr_sz = read_le16(hdr + 8);
    const uint16_t chunk_hdr_sz = read_le16(hdr + 10);
    const uint32_t blk_sz = read_le32(hdr + 12);
    const uint32_t total_blks = read_le32(hdr + 16);
    const uint32_t total_chunks = read_le32(hdr + 20);

    if (magic != kSparseMagic || major != 1U || file_hdr_sz < 28U || chunk_hdr_sz < 12U ||
        blk_sz < 4096U || (blk_sz % 4096U) != 0U) {
        std::cerr << "[ryu-sparse-write] ERROR: invalid Android sparse header\n";
        return 1;
    }
    if (file_hdr_sz > 28U && !reader.skip_exact(file_hdr_sz - 28U)) {
        std::cerr << "[ryu-sparse-write] ERROR: truncated extended sparse header\n";
        return 1;
    }
    if (total_blks == 0U || total_blks > std::numeric_limits<uint64_t>::max() / blk_sz) {
        std::cerr << "[ryu-sparse-write] ERROR: sparse expanded size overflow or zero\n";
        return 1;
    }
    const uint64_t expanded_bytes = static_cast<uint64_t>(total_blks) * static_cast<uint64_t>(blk_sz);

    // O_EXCL on a block device: the kernel refuses if it is mounted or part of a mapped device.
    struct stat target_st{};
    const bool excl = ::lstat(target.c_str(), &target_st) == 0 && S_ISBLK(target_st.st_mode);
    int out_fd = ::open(target.c_str(), O_RDWR | O_NOFOLLOW | (excl ? O_EXCL : 0));
    if (out_fd < 0) {
        std::cerr << "[ryu-sparse-write] ERROR: cannot open target " << target << ": " << std::strerror(errno) << "\n";
        return 1;
    }
    bool is_blk = false;
    uint64_t target_bytes = 0;
    if (!get_target_size(out_fd, is_blk, target_bytes)) {
        std::cerr << "[ryu-sparse-write] ERROR: target must be a block device or regular file\n";
        ::close(out_fd);
        return 1;
    }
    if (expanded_bytes > target_bytes) {
        std::cerr << "[ryu-sparse-write] ERROR: expanded image (" << expanded_bytes
                  << ") exceeds target (" << target_bytes << ")\n";
        ::close(out_fd);
        return 1;
    }

    std::vector<uint8_t> io_buf(kIoBufBytes);
    std::vector<WrittenSpan> spans;
    uint64_t out_offset = 0;
    uint64_t blocks_done = 0;

    for (uint32_t ci = 0; ci < total_chunks; ++ci) {
        uint8_t ch[12]{};
        if (!reader.read_exact(ch, sizeof(ch))) {
            std::cerr << "[ryu-sparse-write] ERROR: truncated chunk header " << ci << "\n";
            ::close(out_fd);
            return 1;
        }
        const uint16_t chunk_type = read_le16(ch + 0);
        const uint32_t chunk_blks = read_le32(ch + 4);
        const uint32_t total_sz = read_le32(ch + 8);
        if (chunk_hdr_sz > 12U && !reader.skip_exact(chunk_hdr_sz - 12U)) {
            std::cerr << "[ryu-sparse-write] ERROR: truncated extended chunk header " << ci << "\n";
            ::close(out_fd);
            return 1;
        }
        if (total_sz < chunk_hdr_sz) {
            std::cerr << "[ryu-sparse-write] ERROR: chunk total_sz smaller than header\n";
            ::close(out_fd);
            return 1;
        }
        const uint64_t data_sz = static_cast<uint64_t>(total_sz - chunk_hdr_sz);
        if (chunk_blks > std::numeric_limits<uint64_t>::max() / blk_sz) {
            std::cerr << "[ryu-sparse-write] ERROR: chunk size overflow\n";
            ::close(out_fd);
            return 1;
        }
        const uint64_t chunk_bytes = static_cast<uint64_t>(chunk_blks) * static_cast<uint64_t>(blk_sz);
        if (chunk_bytes > expanded_bytes - out_offset) {
            std::cerr << "[ryu-sparse-write] ERROR: chunk exceeds expanded image bounds\n";
            ::close(out_fd);
            return 1;
        }

        if (chunk_type == kChunkRaw) {
            if (data_sz != chunk_bytes) {
                std::cerr << "[ryu-sparse-write] ERROR: RAW chunk size mismatch\n";
                ::close(out_fd);
                return 1;
            }
            Sha256 sha;
            uint64_t rem = chunk_bytes;
            uint64_t cur = out_offset;
            while (rem > 0) {
                size_t step = static_cast<size_t>(std::min<uint64_t>(rem, io_buf.size()));
                if (!reader.read_exact(io_buf.data(), step) || !pwrite_all(out_fd, io_buf.data(), step, cur)) {
                    std::cerr << "[ryu-sparse-write] ERROR: RAW chunk write failed at offset " << cur << "\n";
                    ::close(out_fd);
                    return 1;
                }
                sha.update(io_buf.data(), step);
                cur += step;
                rem -= step;
            }
            if (chunk_bytes > 0) spans.push_back(WrittenSpan{out_offset, chunk_bytes, sha.finish()});
            out_offset += chunk_bytes;
            blocks_done += chunk_blks;
        } else if (chunk_type == kChunkFill) {
            if (data_sz != 4U) {
                std::cerr << "[ryu-sparse-write] ERROR: FILL chunk data_sz != 4\n";
                ::close(out_fd);
                return 1;
            }
            uint8_t pat[4]{};
            if (!reader.read_exact(pat, 4U)) {
                std::cerr << "[ryu-sparse-write] ERROR: truncated FILL pattern\n";
                ::close(out_fd);
                return 1;
            }
            for (size_t i = 0; i < io_buf.size(); i += 4U) {
                std::memcpy(io_buf.data() + i, pat, 4U);
            }
            Sha256 sha;
            uint64_t rem = chunk_bytes;
            uint64_t cur = out_offset;
            while (rem > 0) {
                size_t step = static_cast<size_t>(std::min<uint64_t>(rem, io_buf.size()));
                if (!pwrite_all(out_fd, io_buf.data(), step, cur)) {
                    std::cerr << "[ryu-sparse-write] ERROR: FILL chunk write failed at offset " << cur << "\n";
                    ::close(out_fd);
                    return 1;
                }
                sha.update(io_buf.data(), step);
                cur += step;
                rem -= step;
            }
            if (chunk_bytes > 0) spans.push_back(WrittenSpan{out_offset, chunk_bytes, sha.finish()});
            out_offset += chunk_bytes;
            blocks_done += chunk_blks;
        } else if (chunk_type == kChunkDontCare) {
            if (data_sz != 0U) {
                std::cerr << "[ryu-sparse-write] ERROR: DONT_CARE chunk has payload\n";
                ::close(out_fd);
                return 1;
            }
            out_offset += chunk_bytes;
            blocks_done += chunk_blks;
        } else if (chunk_type == kChunkCrc32) {
            if (data_sz != 4U || !reader.skip_exact(4U)) {
                std::cerr << "[ryu-sparse-write] ERROR: invalid CRC32 chunk\n";
                ::close(out_fd);
                return 1;
            }
        } else {
            std::cerr << "[ryu-sparse-write] ERROR: unknown sparse chunk type " << chunk_type << "\n";
            ::close(out_fd);
            return 1;
        }
    }

    if (blocks_done != total_blks || out_offset != expanded_bytes) {
        std::cerr << "[ryu-sparse-write] ERROR: block count mismatch (" << blocks_done << " vs " << total_blks << ")\n";
        ::close(out_fd);
        return 1;
    }
    if (!reader.at_eof()) {
        std::cerr << "[ryu-sparse-write] ERROR: the end of the sparse stream is not as expected\n";
        ::close(out_fd);
        return 1;
    }

    if (::fsync(out_fd) != 0) {
        std::cerr << "[ryu-sparse-write] ERROR: fsync failed: " << std::strerror(errno) << "\n";
        ::close(out_fd);
        return 1;
    }
    if (is_blk) {
        if (::ioctl(out_fd, BLKFLSBUF, 0) != 0 && errno != ENOTTY) {
            std::cerr << "[ryu-sparse-write] ERROR: BLKFLSBUF failed: " << std::strerror(errno) << "\n";
            ::close(out_fd);
            return 1;
        }
    }

    // Read-back verify every written span.
    for (const auto& sp : spans) {
        Sha256 sha;
        uint64_t rem = sp.length;
        uint64_t cur = sp.offset;
        while (rem > 0) {
            size_t step = static_cast<size_t>(std::min<uint64_t>(rem, io_buf.size()));
            if (!pread_all(out_fd, io_buf.data(), step, cur)) {
                std::cerr << "[ryu-sparse-write] ERROR: read-back failed at offset " << cur << "\n";
                ::close(out_fd);
                return 1;
            }
            sha.update(io_buf.data(), step);
            cur += step;
            rem -= step;
        }
        if (sha.finish() != sp.sha256) {
            std::cerr << "[ryu-sparse-write] ERROR: read-back SHA-256 mismatch at offset " << sp.offset << "\n";
            ::close(out_fd);
            return 1;
        }
    }

    ::close(out_fd);
    std::cout << "OK expanded_bytes=" << expanded_bytes << " spans_verified=" << spans.size() << "\n";
    return 0;
}
