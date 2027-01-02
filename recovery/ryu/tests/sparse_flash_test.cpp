// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "sparse_flash.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <cstring>
#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

namespace {

void PushLe16(std::string& out, uint16_t v) {
  out.push_back(static_cast<char>(v & 0xff));
  out.push_back(static_cast<char>((v >> 8) & 0xff));
}

void PushLe32(std::string& out, uint32_t v) {
  for (int i = 0; i < 4; ++i) out.push_back(static_cast<char>((v >> (i * 8)) & 0xff));
}

std::string MakeSparseAllChunks(uint32_t blk_sz = 4096) {
  std::string s;
  PushLe32(s, kSparseHeaderMagic);
  PushLe16(s, 1);       // major
  PushLe16(s, 0);       // minor
  PushLe16(s, 28);      // file_hdr_sz
  PushLe16(s, 12);      // chunk_hdr_sz
  PushLe32(s, blk_sz);  // blk_sz
  PushLe32(s, 4);       // total_blks: RAW(1) + FILL(1) + DONT_CARE(1) + RAW(1)
  PushLe32(s, 5);       // total_chunks (incl. CRC32)
  PushLe32(s, 0);       // image_checksum

  // Chunk 1: RAW (1 block of 'A')
  PushLe16(s, kSparseChunkRaw);
  PushLe16(s, 0);
  PushLe32(s, 1);
  PushLe32(s, 12 + blk_sz);
  s.append(blk_sz, 'A');

  // Chunk 2: FILL (1 block of 0xDEADBEEF)
  PushLe16(s, kSparseChunkFill);
  PushLe16(s, 0);
  PushLe32(s, 1);
  PushLe32(s, 12 + 4);
  PushLe32(s, 0xEFBEADDEu);

  // Chunk 3: DONT_CARE (1 block)
  PushLe16(s, kSparseChunkDontCare);
  PushLe16(s, 0);
  PushLe32(s, 1);
  PushLe32(s, 12);

  // Chunk 4: CRC32 (0 blocks, 4-byte payload)
  PushLe16(s, kSparseChunkCrc32);
  PushLe16(s, 0);
  PushLe32(s, 0);
  PushLe32(s, 12 + 4);
  PushLe32(s, 0x12345678u);

  // Chunk 5: RAW (1 block of 'Z')
  PushLe16(s, kSparseChunkRaw);
  PushLe16(s, 0);
  PushLe32(s, 1);
  PushLe32(s, 12 + blk_sz);
  s.append(blk_sz, 'Z');
  return s;
}

}  // namespace

class SparseFlashTest : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-sparse-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    dir = d;
  }
  void TearDown() override { fs::remove_all(dir); }
  static void Put(const std::string& p, const std::string& data) {
    std::ofstream(p, std::ios::binary) << data;
  }
  static std::string Get(const std::string& p) {
    std::ifstream in(p, std::ios::binary);
    return { std::istreambuf_iterator<char>(in), {} };
  }
  std::string dir;
};

TEST_F(SparseFlashTest, FlashesSingleAndMultipartStreamsWithReadback) {
  const std::string raw_sparse = MakeSparseAllChunks(4096);
  const std::string single = dir + "/ryu_linux.simg";
  const std::string part0 = dir + "/ryu_linux.part00";
  const std::string part1 = dir + "/ryu_linux.part01";
  Put(single, raw_sparse);
  // Split right inside the header/chunk boundary to exercise multi-part concatenation thoroughly.
  const size_t cut = 5000;
  Put(part0, raw_sparse.substr(0, cut));
  Put(part1, raw_sparse.substr(cut));

  const std::string target_single = dir + "/target_single";
  const std::string target_multi = dir + "/target_multi";
  Put(target_single, std::string(4 * 4096, '\x55'));
  Put(target_multi, std::string(4 * 4096, '\x55'));

  size_t ticks = 0;
  const SparseFlashResult r1 = FlashSparseImage(
      { single }, target_single, true, 0, [&](uint64_t, uint64_t) { ++ticks; });
  ASSERT_TRUE(r1.ok) << r1.error;
  EXPECT_EQ(16384u, r1.expanded_bytes);
  EXPECT_EQ(12288u, r1.written_bytes);  // 3 written blocks (DONT_CARE skipped)
  EXPECT_EQ(5u, r1.chunks_processed);
  EXPECT_EQ(5u, ticks);

  const SparseFlashResult r2 = FlashSparseImage({ part0, part1 }, target_multi, true);
  ASSERT_TRUE(r2.ok) << r2.error;
  EXPECT_EQ(r1.input_sha256, r2.input_sha256);

  const std::string out = Get(target_multi);
  ASSERT_EQ(16384u, out.size());
  EXPECT_EQ(std::string(4096, 'A'), out.substr(0, 4096));
  EXPECT_EQ(static_cast<char>(0xDE), out[4096]);
  EXPECT_EQ(static_cast<char>(0xAD), out[4097]);
  EXPECT_EQ(static_cast<char>(0xBE), out[4098]);
  EXPECT_EQ(static_cast<char>(0xEF), out[4099]);
  EXPECT_EQ(std::string(4096, '\x55'), out.substr(8192, 4096));  // DONT_CARE left untouched
  EXPECT_EQ(std::string(4096, 'Z'), out.substr(12288, 4096));
}

TEST_F(SparseFlashTest, RejectsInvalidHeadersBoundsTrailingAndSymlinks) {
  const std::string good = MakeSparseAllChunks(4096);
  const std::string target = dir + "/target";
  Put(target, std::string(16384, '\0'));

  // Bad magic
  std::string bad_magic = good;
  bad_magic[0] ^= 0xff;
  Put(dir + "/bad_magic.simg", bad_magic);
  SparseInfo info;
  std::string err;
  EXPECT_FALSE(ProbeSparseHeader({ dir + "/bad_magic.simg" }, &info, &err));

  // Unaligned blk_sz (2048)
  Put(dir + "/bad_blk.simg", MakeSparseAllChunks(2048));
  EXPECT_FALSE(ProbeSparseHeader({ dir + "/bad_blk.simg" }, &info, &err));

  // Trailing garbage byte
  Put(dir + "/trailing.simg", good + "X");
  EXPECT_FALSE(FlashSparseImage({ dir + "/trailing.simg" }, target, true).ok);

  // Target too small
  Put(dir + "/good.simg", good);
  Put(dir + "/small_target", std::string(8192, '\0'));
  EXPECT_FALSE(FlashSparseImage({ dir + "/good.simg" }, dir + "/small_target", true).ok);

  // Symlink target refused
  fs::create_symlink(target, dir + "/link_target");
  EXPECT_FALSE(FlashSparseImage({ dir + "/good.simg" }, dir + "/link_target", true).ok);

  // Symlink input refused
  fs::create_symlink(dir + "/good.simg", dir + "/link.simg");
  EXPECT_FALSE(ProbeSparseHeader({ dir + "/link.simg" }, &info, &err));

  // Protected data path refused
  const std::string bad_prefix = std::string(1, '/') + "data";
  EXPECT_FALSE(FlashSparseImage({ dir + "/good.simg" }, bad_prefix + "/target", true).ok);
}

TEST_F(SparseFlashTest, ByteProgressCallbackIsMonotonicAndReaches100Percent) {
  const std::string raw = MakeSparseAllChunks(4096);
  const std::string simg = dir + "/prog.simg";
  const std::string target = dir + "/prog_target";
  Put(simg, raw);
  Put(target, std::string(16384, '\0'));

  std::vector<std::pair<uint64_t, uint64_t>> write_events, verify_events;
  const SparseFlashResult r = FlashSparseStream(
      { simg }, target, true, 0,
      [&](uint64_t done, uint64_t total, const std::string& phase) {
        if (phase == "write") write_events.emplace_back(done, total);
        if (phase == "verify") verify_events.emplace_back(done, total);
      });
  ASSERT_TRUE(r.ok) << r.error;
  ASSERT_FALSE(write_events.empty());
  ASSERT_FALSE(verify_events.empty());
  for (size_t i = 1; i < write_events.size(); ++i) {
    EXPECT_GE(write_events[i].first, write_events[i - 1].first);
  }
  EXPECT_EQ(write_events.back().first, write_events.back().second);
  for (size_t i = 1; i < verify_events.size(); ++i) {
    EXPECT_GE(verify_events[i].first, verify_events[i - 1].first);
  }
  EXPECT_EQ(verify_events.back().first, verify_events.back().second);
}
