// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "boot_backup.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

class BootBackupTest : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-backup-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    dir = d;
    by_name = dir + "/by-name";
    out = dir + "/usb/KaeruOS/boot-backup_a-01";
    fs::create_directories(by_name);
    fs::create_directories(dir + "/usb/KaeruOS");
    for (const char* p : { "boot", "init_boot", "vendor_boot", "dtbo", "recovery" }) {
      Put(by_name + "/" + p + "_a", std::string("IMAGE-") + p + "-PAYLOAD");
    }
  }
  void TearDown() override { fs::remove_all(dir); }
  static void Put(const std::string& path, const std::string& data) {
    std::ofstream(path, std::ios::binary) << data;
  }
  static std::string Get(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    return { std::istreambuf_iterator<char>(in), {} };
  }
  std::string dir, by_name, out;
};

TEST_F(BootBackupTest, AllowlistAndForbiddenPartitions) {
  EXPECT_EQ((std::vector<std::string>{ "boot", "init_boot", "vendor_boot", "dtbo", "recovery" }),
            AllowedBackupPartitions());
  for (const char* ok : { "boot", "init_boot_a", "vendor_boot_b", "dtbo", "recovery_a" }) {
    EXPECT_TRUE(IsAllowedBackupPartition(ok)) << ok;
  }
  for (const char* bad : { "persist", "persist_a", "modem", "modem_b", "firmware", "ryu_linux", "userdata", "super" }) {
    EXPECT_FALSE(IsAllowedBackupPartition(bad)) << bad;
  }
}

TEST_F(BootBackupTest, ExportAndVerifyRoundTrip) {
  BackupOptions opts;
  opts.by_name_dir = by_name;
  opts.backup_dir = out;
  opts.slot = "_a";
  opts.verify_readback = true;
  opts.created_utc = "2026-12-30T16:40:00Z";
  const BackupResult res = ExportBootBackup(opts);
  ASSERT_TRUE(res.ok) << res.error;
  EXPECT_EQ(5u, res.manifest.partitions.size());
  EXPECT_TRUE(fs::exists(res.manifest_path));

  const VerifyBackupResult vr = VerifyBackupManifest(out);
  EXPECT_TRUE(vr.ok) << vr.error;
  EXPECT_EQ(5u, vr.verified.size());
  EXPECT_TRUE(vr.failed.empty());
  EXPECT_EQ("2026-12-30T16:40:00Z", vr.manifest.created_utc);
}

TEST_F(BootBackupTest, DetectsTamperTruncationMissingAndSymlink) {
  BackupOptions opts;
  opts.by_name_dir = by_name;
  opts.backup_dir = out;
  opts.slot = "_a";
  ASSERT_TRUE(ExportBootBackup(opts).ok);

  // Tamper one byte in boot_a.img
  {
    std::string b = Get(out + "/boot_a.img");
    b[0] ^= 0x01;
    Put(out + "/boot_a.img", b);
  }
  auto vr1 = VerifyBackupManifest(out);
  EXPECT_FALSE(vr1.ok);
  EXPECT_EQ((std::vector<std::string>{ "boot_a.img" }), vr1.failed);

  // Truncate dtbo_a.img
  Put(out + "/dtbo_a.img", "short");
  auto vr2 = VerifyBackupManifest(out);
  EXPECT_FALSE(vr2.ok);
  EXPECT_EQ(2u, vr2.failed.size());

  // Missing recovery_a.img
  fs::remove(out + "/recovery_a.img");
  auto vr3 = VerifyBackupManifest(out);
  EXPECT_FALSE(vr3.ok);
  EXPECT_EQ(3u, vr3.failed.size());

  // Symlink in place of init_boot_a.img
  fs::remove(out + "/init_boot_a.img");
  fs::create_symlink(by_name + "/init_boot_a", out + "/init_boot_a.img");
  auto vr4 = VerifyBackupManifest(out);
  EXPECT_FALSE(vr4.ok);
  EXPECT_EQ(4u, vr4.failed.size());
}

TEST_F(BootBackupTest, RefusesForbiddenPartitionsFreeSpaceAndSymlinkSource) {
  BackupOptions opts;
  opts.by_name_dir = by_name;
  opts.backup_dir = out;
  opts.slot = "_a";

  opts.parts = { "persist" };
  EXPECT_FALSE(ExportBootBackup(opts).ok);
  opts.parts = { "ryu_linux" };
  EXPECT_FALSE(ExportBootBackup(opts).ok);
  opts.parts = { "modem" };
  EXPECT_FALSE(ExportBootBackup(opts).ok);

  // Invalid slot
  opts.parts = { "boot" };
  opts.slot = "_c";
  EXPECT_FALSE(ExportBootBackup(opts).ok);

  // Insufficient free space
  opts.slot = "_a";
  opts.enforce_free_override = true;
  opts.free_bytes_override = 2;
  EXPECT_FALSE(ExportBootBackup(opts).ok);

  // Symlink source refused
  fs::remove(by_name + "/boot_a");
  fs::create_symlink(by_name + "/dtbo_a", by_name + "/boot_a");
  opts.enforce_free_override = false;
  EXPECT_FALSE(ExportBootBackup(opts).ok);

  // Protected data path refused
  const std::string bad_prefix = std::string(1, '/') + "data";
  opts.backup_dir = bad_prefix + "/local/tmp/backup";
  EXPECT_FALSE(ExportBootBackup(opts).ok);
  EXPECT_FALSE(VerifyBackupManifest(bad_prefix + "/local/tmp/backup").ok);
}

// The phone's by-name entries are links to block devices.
TEST_F(BootBackupTest, FollowsALinkOnlyToTheRightBlockDevice) {
  std::string node;
  for (const auto& e : fs::directory_iterator("/dev")) {
    std::error_code ec;
    if (fs::is_block_file(e.symlink_status(ec))) node = e.path();
  }
  if (node.empty()) GTEST_SKIP() << "no block device on this computer";
  const std::string sys = dir + "/sys", link = by_name + "/boot_b";
  fs::create_symlink(node, link);
  const std::string uevent = sys + "/" + fs::path(node).filename().string();
  fs::create_directories(uevent);

  std::string got, err;
  EXPECT_FALSE(ResolvePartitionPath(link, "boot_b", sys, &got, &err));  // the kernel says nothing
  Put(uevent + "/uevent", "DEVTYPE=partition\nPARTNAME=boot_a\n");
  EXPECT_FALSE(ResolvePartitionPath(link, "boot_b", sys, &got, &err));
  Put(uevent + "/uevent", "DEVTYPE=partition\nPARTNAME=boot_b\n");
  ASSERT_TRUE(ResolvePartitionPath(link, "boot_b", sys, &got, &err)) << err;
  EXPECT_EQ(node, got);

  EXPECT_FALSE(ResolvePartitionPath(by_name + "/missing_b", "missing_b", sys, &got, &err));
}

TEST_F(BootBackupTest, RejectsManifestWithTraversalOrForbiddenPartition) {
  fs::create_directories(out);
  Put(out + "/manifest.json",
      "{\n"
      "  \"created_utc\": \"2026-12-30T16:40:00Z\",\n"
      "  \"format\": \"ryu-boot-backup-v1\",\n"
      "  \"partitions\": [\n"
      "    {\n"
      "      \"bytes\": 10,\n"
      "      \"file\": \"../boot_a.img\",\n"
      "      \"name\": \"boot\",\n"
      "      \"sha256\": \"0000000000000000000000000000000000000000000000000000000000000000\",\n"
      "      \"slot\": \"_a\"\n"
      "    }\n"
      "  ],\n"
      "  \"slot\": \"_a\"\n"
      "}\n");
  EXPECT_FALSE(VerifyBackupManifest(out).ok);

  Put(out + "/manifest.json",
      "{\n"
      "  \"created_utc\": \"2026-12-30T16:40:00Z\",\n"
      "  \"format\": \"ryu-boot-backup-v1\",\n"
      "  \"partitions\": [\n"
      "    {\n"
      "      \"bytes\": 10,\n"
      "      \"file\": \"persist_a.img\",\n"
      "      \"name\": \"persist\",\n"
      "      \"sha256\": \"0000000000000000000000000000000000000000000000000000000000000000\",\n"
      "      \"slot\": \"_a\"\n"
      "    }\n"
      "  ],\n"
      "  \"slot\": \"_a\"\n"
      "}\n");
  EXPECT_FALSE(VerifyBackupManifest(out).ok);
}

TEST_F(BootBackupTest, CompareBackupManifestsDetectsAllDiffKinds) {
  BackupManifest base;
  base.slot = "_a";
  base.partitions = {
    { "boot", "_a", "boot_a.img", 100, std::string(64, 'a') },
    { "dtbo", "_a", "dtbo_a.img", 200, std::string(64, 'b') },
    { "init_boot", "_a", "init_boot_a.img", 300, std::string(64, 'c') },
    { "recovery", "_a", "recovery_a.img", 400, std::string(64, 'd') },
  };
  EXPECT_TRUE(CompareBackupManifests(base, base).identical);

  BackupManifest cur;
  cur.slot = "_a";
  cur.partitions = {
    { "boot", "_a", "boot_a.img", 100, std::string(64, 'a') },       // MATCH
    { "dtbo", "_a", "dtbo_a.img", 200, std::string(64, 'x') },       // CHANGED
    { "init_boot", "_a", "init_boot_a.img", 350, std::string(64, 'c') }, // SIZE_CHANGED
    { "vendor_boot", "_a", "vendor_boot_a.img", 500, std::string(64, 'e') }, // ADDED
    // recovery MISSING
  };
  const BackupCompareResult diff = CompareBackupManifests(base, cur);
  EXPECT_FALSE(diff.identical);
  EXPECT_EQ(1u, diff.matched);
  EXPECT_EQ(1u, diff.changed);
  EXPECT_EQ(1u, diff.size_changed);
  EXPECT_EQ(1u, diff.missing);
  EXPECT_EQ(1u, diff.added);
}
