// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "rescue_bundle.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

class RescueBundleTest : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-rbundle-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    dir = d;
    pstore = dir + "/pstore";
    fs::create_directories(pstore);
    Put(pstore + "/console-ramoops-0", "oops trace\n");
    Put(dir + "/last_kmsg", "last kernel msg\n");
    Put(dir + "/recovery.log", "recovery log line\n");
    Put(dir + "/secret", "do not copy\n");
    fs::create_symlink(dir + "/secret", pstore + "/symlink-skip");
  }
  void TearDown() override { fs::remove_all(dir); }
  static void Put(const std::string& p, const std::string& s) {
    std::ofstream(p, std::ios::binary) << s;
  }
  std::string dir, pstore;
};

TEST_F(RescueBundleTest, ExportVerifyAndDetectTamper) {
  RescueBundleOptions opts;
  opts.out_dir = dir + "/rescue-01";
  opts.slots_report = "Slot A: Android\nSlot B: Ryu Arch\n";
  opts.hardware_report = "Battery: 80%\n";
  opts.boot_check_report = "Slot A: GENUINE\n";
  opts.pstore_dir = pstore;
  opts.last_kmsg_path = dir + "/last_kmsg";
  opts.recovery_log_path = dir + "/recovery.log";
  opts.created_utc = "2026-12-30T21:00:00Z";

  const RescueBundleResult br = ExportRescueBundle(opts);
  ASSERT_TRUE(br.ok) << br.error;
  EXPECT_EQ(6u, br.file_count);  // 3 reports + 1 pstore + last_kmsg + recovery.log
  EXPECT_EQ(2u, br.crash_logs_copied);
  EXPECT_FALSE(fs::exists(opts.out_dir + "/crash-logs/symlink-skip"));

  const VerifyRescueBundleResult vr = VerifyRescueBundle(opts.out_dir);
  ASSERT_TRUE(vr.ok) << vr.error;
  EXPECT_EQ(6u, vr.verified.size());

  // Tamper one report -> fails closed
  Put(opts.out_dir + "/slots.txt", "tampered!\n");
  const VerifyRescueBundleResult vr2 = VerifyRescueBundle(opts.out_dir);
  EXPECT_FALSE(vr2.ok);
  EXPECT_EQ((std::vector<std::string>{ "slots.txt" }), vr2.failed);
}

TEST_F(RescueBundleTest, RefusesLowFreeSpaceSymlinkAndDataPath) {
  RescueBundleOptions opts;
  opts.out_dir = dir + "/rescue-low";
  opts.enforce_free_override = true;
  opts.free_bytes_override = 1024;
  EXPECT_FALSE(ExportRescueBundle(opts).ok);

  const std::string bad_prefix = std::string(1, '/') + "data";
  opts.out_dir = bad_prefix + "/rescue";
  opts.enforce_free_override = false;
  EXPECT_FALSE(ExportRescueBundle(opts).ok);
  EXPECT_FALSE(VerifyRescueBundle(bad_prefix + "/rescue").ok);

  const std::string real_dir = dir + "/real";
  fs::create_directories(real_dir);
  fs::create_symlink(real_dir, dir + "/link_out");
  opts.out_dir = dir + "/link_out";
  EXPECT_FALSE(ExportRescueBundle(opts).ok);
}

TEST_F(RescueBundleTest, ACrashLogThatCouldNotBeSavedIsAnError) {
  RescueBundleOptions opts;
  opts.out_dir = dir + "/rescue-02";
  fs::create_directories(opts.out_dir);
  Put(opts.out_dir + "/crash-logs", "a file where the folder should be");
  opts.pstore_dir = pstore;
  const RescueBundleResult r = ExportRescueBundle(opts);
  EXPECT_FALSE(r.ok);
  EXPECT_FALSE(r.error.empty());
}
