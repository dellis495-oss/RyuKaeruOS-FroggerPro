// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "rescue.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

class RescueTest : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-rescue-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    root = d;
  }
  void TearDown() override { fs::remove_all(root); }
  void Put(const std::string& rel, const std::string& text) {
    fs::create_directories(fs::path(root + "/" + rel).parent_path());
    std::ofstream(root + "/" + rel) << text;
  }
  static std::string Get(const std::string& path) {
    std::ifstream in(path);
    return { std::istreambuf_iterator<char>(in), {} };
  }
  std::string root;
};

TEST_F(RescueTest, GuideMentionsKernelSuAndVolumeDownAndData) {
  const std::string guide = KernelSuSafeModeGuide();
  EXPECT_NE(std::string::npos, guide.find("KernelSU"));
  EXPECT_NE(std::string::npos, guide.find("Volume Down"));
  EXPECT_NE(std::string::npos, guide.find("/data"));
}

TEST_F(RescueTest, InspectsFakeRootWithoutTouchingData) {
  Put("sys/fs/pstore/console-ramoops-0", "kernel panic");
  Put("sys/fs/pstore/dmesg-ramoops-0", "oops");
  Put("tmp/recovery.log", "recovery log");
  Put("proc/cmdline", "androidboot.slot_suffix=_a kernelsu=1");
  Put("data/adb/modules/bad/module.prop", "must never be read");
  fs::create_symlink(root + "/data/adb/modules/bad/module.prop", root + "/sys/fs/pstore/evil-link");

  const RescueReport r = InspectRescueState(root, "/tmp/recovery.log");
  EXPECT_TRUE(r.has_crash_logs);
  EXPECT_TRUE(r.recovery_log_present);
  EXPECT_TRUE(r.ksu_detected);
  ASSERT_EQ(2u, r.crash_files.size());  // symlink ignored
  EXPECT_NE(std::string::npos, r.headline.find("2 crash logs"));
  EXPECT_NE(std::string::npos, r.details.find("KernelSU"));
}

TEST_F(RescueTest, EmptyPstoreReportsCleanly) {
  const RescueReport r = InspectRescueState(root, "/tmp/recovery.log");
  EXPECT_FALSE(r.has_crash_logs);
  EXPECT_FALSE(r.recovery_log_present);
  EXPECT_FALSE(r.ksu_detected);
  EXPECT_EQ("No crash logs saved", r.headline);
}

TEST_F(RescueTest, CollectsCrashLogsAndSkipsSymlinksAndRefusesData) {
  Put("sys/fs/pstore/console-ramoops-0", "panic trace");
  Put("tmp/recovery.log", "log text");
  Put("secret", "nope");
  fs::create_symlink(root + "/secret", root + "/sys/fs/pstore/symlink-log");

  const CrashCollection c =
      CollectCrashLogs(root + "/sys/fs/pstore", root + "/tmp/recovery.log", root + "/out");
  EXPECT_TRUE(c.ok);
  EXPECT_EQ(1u, c.crash_count);
  EXPECT_EQ((std::vector<std::string>{ "console-ramoops-0", "recovery.log" }), c.saved_files);
  EXPECT_EQ("panic trace", Get(root + "/out/console-ramoops-0"));
  EXPECT_EQ("log text", Get(root + "/out/recovery.log"));
  EXPECT_FALSE(fs::exists(root + "/out/symlink-log"));

  EXPECT_FALSE(CollectCrashLogs("/data/pstore", root + "/tmp/recovery.log", root + "/out2").ok);
  EXPECT_FALSE(CollectCrashLogs(root + "/sys/fs/pstore", "/data/recovery.log", root + "/out2").ok);
  EXPECT_FALSE(CollectCrashLogs(root + "/sys/fs/pstore", root + "/tmp/recovery.log", "/data/out").ok);
}
