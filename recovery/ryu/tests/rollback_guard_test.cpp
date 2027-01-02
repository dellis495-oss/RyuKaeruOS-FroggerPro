// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "rollback_guard.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <cstring>
#include <filesystem>
#include <fstream>
#include <vector>

using namespace ryu;
namespace fs = std::filesystem;

namespace {

void WriteBe32(uint8_t* p, uint32_t v) {
  p[0] = static_cast<uint8_t>((v >> 24) & 0xff);
  p[1] = static_cast<uint8_t>((v >> 16) & 0xff);
  p[2] = static_cast<uint8_t>((v >> 8) & 0xff);
  p[3] = static_cast<uint8_t>(v & 0xff);
}

void WriteBe64(uint8_t* p, uint64_t v) {
  WriteBe32(p, static_cast<uint32_t>((v >> 32) & 0xffffffffu));
  WriteBe32(p + 4, static_cast<uint32_t>(v & 0xffffffffu));
}

std::vector<uint8_t> MakeVbmeta(uint64_t rollback_index, uint32_t flags = 0, const char* release = "avbtool 1.3.0") {
  std::vector<uint8_t> buf(kAvbVbmetaHeaderSize, 0);
  std::memcpy(buf.data(), "AVB0", 4);
  WriteBe32(buf.data() + kAvbOffRequiredMajor, 1);
  WriteBe32(buf.data() + kAvbOffRequiredMinor, 0);
  WriteBe64(buf.data() + kAvbOffAuthBlockSize, 320);
  WriteBe64(buf.data() + kAvbOffAuxBlockSize, 576);
  WriteBe32(buf.data() + kAvbOffAlgorithmType, 2);
  WriteBe64(buf.data() + kAvbOffRollbackIndex, rollback_index);
  WriteBe32(buf.data() + kAvbOffFlags, flags);
  std::memcpy(buf.data() + kAvbOffReleaseString, release, std::strlen(release));
  return buf;
}

}  // namespace

TEST(RollbackGuard, ParsesHeaderAndRejectsBadInputs) {
  const auto good = MakeVbmeta(1796083200ULL, 0, "avbtool 1.3.0");
  VbmetaHeaderInfo info;
  std::string err;
  ASSERT_TRUE(ParseVbmetaHeader(good.data(), good.size(), &info, &err)) << err;
  EXPECT_EQ(1796083200ULL, info.rollback_index);
  EXPECT_EQ(0u, info.flags);
  EXPECT_EQ("avbtool 1.3.0", info.release_string);

  // Truncated
  EXPECT_FALSE(ParseVbmetaHeader(good.data(), 128, &info, &err));

  // Bad magic
  auto bad_magic = good;
  bad_magic[3] = 'X';
  EXPECT_FALSE(ParseVbmetaHeader(bad_magic.data(), bad_magic.size(), &info, &err));

  // Unaligned auth block size
  auto unaligned = good;
  WriteBe64(unaligned.data() + kAvbOffAuthBlockSize, 13);
  EXPECT_FALSE(ParseVbmetaHeader(unaligned.data(), unaligned.size(), &info, &err));

  // Missing NUL terminator in release_string
  auto no_nul = good;
  std::memset(no_nul.data() + kAvbOffReleaseString, 'A', kAvbReleaseStringSize);
  EXPECT_FALSE(ParseVbmetaHeader(no_nul.data(), no_nul.size(), &info, &err));
}

TEST(RollbackGuard, ReadsFileRefusesSymlinkAndDataPath) {
  char d[] = "/tmp/ryu-rb-XXXXXX";
  ASSERT_NE(nullptr, mkdtemp(d));
  const std::string dir = d;
  const std::string img = dir + "/vbmeta.img";
  const auto raw = MakeVbmeta(42);
  std::ofstream(img, std::ios::binary).write(reinterpret_cast<const char*>(raw.data()), raw.size());

  VbmetaHeaderInfo info;
  std::string err;
  ASSERT_TRUE(ReadVbmetaHeaderFromFile(img, &info, &err)) << err;
  EXPECT_EQ(42ULL, info.rollback_index);

  fs::create_symlink(img, dir + "/link.img");
  EXPECT_FALSE(ReadVbmetaHeaderFromFile(dir + "/link.img", &info, &err));

  const std::string bad = std::string(1, '/') + "data/vbmeta.img";
  EXPECT_FALSE(ReadVbmetaHeaderFromFile(bad, &info, &err));
  fs::remove_all(dir);
}

TEST(RollbackGuard, EnforcesLockedRefusalUnlockedWarningAndDualBootParity) {
  // Same index & parity -> Allow
  auto ok = CheckRollbackSafety(100, 100, true, 100);
  EXPECT_EQ(RollbackVerdict::kAllow, ok.verdict);
  EXPECT_FALSE(ok.downgrade_detected);
  EXPECT_FALSE(ok.slot_parity_mismatch);

  // Locked: a higher index than the other slot's would lock that slot out -> Refuse, as the PC tool does
  EXPECT_EQ(RollbackVerdict::kRefuse, CheckRollbackSafety(100, 105, true, 100).verdict);

  // Unlocked -> WarnAllow (parity note)
  auto up = CheckRollbackSafety(100, 105, false, 100);
  EXPECT_EQ(RollbackVerdict::kWarnAllow, up.verdict);
  EXPECT_TRUE(up.slot_parity_mismatch);
  EXPECT_FALSE(up.downgrade_detected);

  // Downgrade on locked bootloader -> Refuse
  auto locked_down = CheckRollbackSafety(100, 99, true, 100);
  EXPECT_EQ(RollbackVerdict::kRefuse, locked_down.verdict);
  EXPECT_TRUE(locked_down.downgrade_detected);

  // Downgrade on unlocked bootloader -> WarnAllow with prominent warning
  auto unlocked_down = CheckRollbackSafety(100, 99, false, 100);
  EXPECT_EQ(RollbackVerdict::kWarnAllow, unlocked_down.verdict);
  EXPECT_TRUE(unlocked_down.downgrade_detected);
  EXPECT_NE(std::string::npos, unlocked_down.reason.find("WARNING"));

  // Locked bootloader: >= installed, but < other slot -> Refuse
  auto cross_down = CheckRollbackSafety(100, 100, true, 105);
  EXPECT_EQ(RollbackVerdict::kRefuse, cross_down.verdict);
  EXPECT_TRUE(cross_down.slot_parity_mismatch);
}
