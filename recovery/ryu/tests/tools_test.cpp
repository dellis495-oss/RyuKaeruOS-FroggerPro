// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include <gtest/gtest.h>
#include <stdlib.h>
#include <sys/mount.h>

#include <chrono>
#include <condition_variable>
#include <filesystem>
#include <fstream>
#include <mutex>

#include "boot_check.h"
#include "console.h"
#include "hardware.h"
#include "rollback_guard.h"
#include "usb_drive.h"

using namespace ryu;
namespace fs = std::filesystem;

class Folder : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-tools-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    dir = d;
  }
  void TearDown() override { fs::remove_all(dir); }
  void Put(const std::string& name, const std::string& text) {
    fs::create_directories(fs::path(dir + "/" + name).parent_path());
    std::ofstream(dir + "/" + name, std::ios::binary) << text;
  }
  static std::string Get(const std::string& path) {
    std::ifstream in(path, std::ios::binary);
    return { std::istreambuf_iterator<char>(in), {} };
  }
  static void Flip(const std::string& path, long at) {
    std::fstream f(path, std::ios::in | std::ios::out | std::ios::binary);
    f.seekg(at);
    const char c = f.get();
    f.seekp(at);
    f.put(c ^ 1);
  }
  std::string dir;
};

// run-host-tests.sh makes signed images with a throwaway key: see avb_images there.
class BootParts : public Folder {
 protected:
  void SetUp() override {
    Folder::SetUp();
    const char* from = getenv("RYU_AVB");
    ASSERT_NE(nullptr, from);
    fs::copy(from, dir, fs::copy_options::recursive);
  }
  PartState Of(const BootCheck& c, const std::string& name) {
    for (const auto& p : c.parts)
      if (p.name == name) return p.state;
    ADD_FAILURE() << name << " is missing";
    return PartState::kUnreadable;
  }
  BootCheck Check(const std::string& key = "/key.bin") { return CheckBootParts(dir, "_a", dir + key); }
};
TEST_F(BootParts, GenuineImages) {
  const BootCheck c = Check();
  EXPECT_TRUE(c.good());
  ASSERT_EQ(3u, c.parts.size());
  EXPECT_EQ("boot", c.parts[0].name);
  EXPECT_EQ("dtbo", c.parts[1].name);
  EXPECT_EQ("vbmeta", c.parts[2].name);
}
TEST_F(BootParts, OneChangedByteIsFound) {
  Flip(dir + "/dtbo_a", 5000);
  const BootCheck c = Check();
  EXPECT_FALSE(c.good());
  EXPECT_EQ(PartState::kChanged, Of(c, "dtbo"));
  EXPECT_EQ(PartState::kGenuine, Of(c, "boot"));
}
TEST_F(BootParts, ChangedChainedImage) {
  Flip(dir + "/boot_a", 100);
  EXPECT_EQ(PartState::kChanged, Of(Check(), "boot"));
}
TEST_F(BootParts, ImageSignedByAnotherKey) {
  fs::rename(dir + "/boot_other", dir + "/boot_a");
  EXPECT_EQ(PartState::kOtherKey, Of(Check(), "boot"));
}
TEST_F(BootParts, WholeSetSignedByAnotherKey) {
  const BootCheck c = Check("/other.bin");
  EXPECT_FALSE(c.good());
  EXPECT_EQ(PartState::kOtherKey, Of(c, "vbmeta"));
}
TEST_F(BootParts, NoKeyIsNeverGood) { EXPECT_FALSE(Check("/none.bin").good()); }
TEST_F(BootParts, MissingImage) {
  fs::remove(dir + "/dtbo_a");
  EXPECT_EQ(PartState::kUnreadable, Of(Check(), "dtbo"));
  EXPECT_FALSE(CheckBootParts(dir, "_b", dir + "/key.bin").good());
}
TEST_F(BootParts, ChecksSwitchedOff) {
  fs::rename(dir + "/vbmeta_off", dir + "/vbmeta_a");
  const BootCheck c = Check();
  EXPECT_TRUE(c.checks_off);
  EXPECT_FALSE(c.good());
}
TEST_F(BootParts, RollbackGuardParsesRealAvbtoolVbmeta) {
  VbmetaHeaderInfo info;
  std::string err;
  ASSERT_TRUE(ReadVbmetaHeaderFromFile(dir + "/vbmeta_a", &info, &err)) << err;
  EXPECT_EQ(0u, info.flags);
  EXPECT_EQ(0ULL, info.rollback_index);
  EXPECT_NE(std::string::npos, info.release_string.find("avbtool"));

  ASSERT_TRUE(ReadVbmetaHeaderFromFile(dir + "/vbmeta_off", &info, &err)) << err;
  EXPECT_EQ(2u, info.flags);
}

class ConsoleTest : public Folder {
 protected:
  std::string Run(Console& c, const std::string& cmd) {
    std::unique_lock<std::mutex> lock(m);
    text.clear();
    done = false;
    EXPECT_TRUE(c.Run(cmd));
    EXPECT_TRUE(cv.wait_for(lock, std::chrono::seconds(5), [&] { return done; })) << cmd;
    return text;
  }
  Console::Output Out() {
    return [this](const std::string& t, bool d) {
      std::lock_guard<std::mutex> lock(m);
      text += t;
      done = d;
      cv.notify_all();
    };
  }
  std::mutex m;
  std::condition_variable cv;
  std::string text;
  bool done = false;
};
TEST_F(ConsoleTest, OutputErrorsAndFolder) {
  fs::create_directories(dir + "/a b");
  Console c("/bin/sh", dir, Out());
  EXPECT_EQ("hi\n", Run(c, "echo hi"));
  EXPECT_EQ("bad\n[exit 3]\n", Run(c, "echo bad >&2; exit 3"));
  Run(c, "cd 'a b'");
  EXPECT_EQ(dir + "/a b\n", Run(c, "pwd"));
  EXPECT_EQ(dir + "/a b", c.folder());
  EXPECT_EQ("[exit 1]\n", Run(c, "false"));
  EXPECT_NE("", Run(c, "echo 'unfinished"));
  EXPECT_EQ("still here\n", Run(c, "echo still here"));
  EXPECT_EQ("", Run(c, "cat"));  // asks for input: gets none, does not hang
}
TEST_F(ConsoleTest, StopEndsWhatItStarted) {
  Console c("/bin/sh", dir, Out());
  {
    std::unique_lock<std::mutex> lock(m);
    ASSERT_TRUE(c.Run("(sleep 1; touch late) & sleep 30"));
    EXPECT_FALSE(c.Run("echo two at once"));
    cv.wait_for(lock, std::chrono::milliseconds(200));
    c.Stop();
    EXPECT_TRUE(cv.wait_for(lock, std::chrono::seconds(2), [&] { return done; }));
    EXPECT_EQ("[stopped]\n", text);
  }
  std::this_thread::sleep_for(std::chrono::milliseconds(1200));
  EXPECT_FALSE(fs::exists(dir + "/late"));
}
TEST_F(ConsoleTest, ABackgroundProgramDoesNotBlock) {
  Console c("/bin/sh", dir, Out());
  const auto start = std::chrono::steady_clock::now();
  EXPECT_EQ("x\n", Run(c, "sleep 3 & echo x"));
  EXPECT_LT(std::chrono::steady_clock::now() - start, std::chrono::seconds(2));
}
TEST_F(ConsoleTest, LeavingThePageStopsIt) {
  const auto start = std::chrono::steady_clock::now();
  {
    Console c("/bin/sh", dir, Out());
    c.Run("sleep 30");
    c.Close();
    EXPECT_FALSE(c.Run("echo too late"));
  }
  EXPECT_LT(std::chrono::steady_clock::now() - start, std::chrono::seconds(2));
}

class Tools : public Folder {};
TEST_F(Tools, OnlyDisksBehindUsbCount) {
  fs::create_directories(dir + "/block");
  auto link = [&](const std::string& name, const std::string& to) { fs::create_symlink(to, dir + "/block/" + name); };
  link("sda", "../../devices/platform/soc/1d84000.ufshc/host0/target0:0:0/0:0:0:0/block/sda");
  link("sda14", "../../devices/platform/soc/1d84000.ufshc/host0/target0:0:0/0:0:0:0/block/sda/sda14");
  link("sdg", "../../devices/platform/soc/a600000.ssusb/a600000.dwc3/xhci-hcd.0/usb1/1-1/1-1:1.0/host1/block/sdg");
  link("sdg1", "../../devices/platform/soc/a600000.ssusb/a600000.dwc3/xhci-hcd.0/usb1/1-1/1-1:1.0/host1/block/sdg/sdg1");
  link("loop0", "../../devices/virtual/block/usb/loop0");
  EXPECT_EQ((std::vector<std::string>{ "sdg1", "sdg" }), FindUsbBlocks(dir + "/block"));
  EXPECT_TRUE(FindUsbBlocks(dir + "/none").empty());
}
TEST_F(Tools, FindsWhereTheDriveIsMounted) {
  const std::string mounts =
      "tmpfs /tmp tmpfs rw 0 0\n/dev/block/sda14 /tmp/linux ext4 ro 0 0\n/dev/block/sdg1 /tmp/usb vfat rw 0 0\n"
      "/dev/block/sdg1 /tmp/my\\040stick vfat rw 0 0\n";
  EXPECT_EQ((std::vector<std::string>{ "/tmp/my stick", "/tmp/usb" }), MountedAt(mounts, { "sdg1", "sdg" }));
  EXPECT_TRUE(MountedAt(mounts, {}).empty());
}
TEST_F(Tools, LogsGoToANewFolderEachTime) {
  Put("tmp/recovery.log", "log");
  Put("tmp/pstore/console-ramoops-0", "crash");
  Put("drive/x", "");
  const std::vector<std::string> from = { dir + "/tmp/recovery.log", dir + "/tmp/pstore", dir + "/tmp/missing" };
  EXPECT_EQ("KaeruOS/logs-01", SaveLogs(dir + "/drive", from, { { "kernel.txt", "k" } }));
  EXPECT_EQ("KaeruOS/logs-02", SaveLogs(dir + "/drive", from, {}));
  EXPECT_EQ("log", Get(dir + "/drive/KaeruOS/logs-01/recovery.log"));
  EXPECT_EQ("crash", Get(dir + "/drive/KaeruOS/logs-01/console-ramoops-0"));
  EXPECT_EQ("k", Get(dir + "/drive/KaeruOS/logs-01/kernel.txt"));
  EXPECT_EQ("", SaveLogs(dir + "/no-drive", from, {}));
}
TEST_F(Tools, FoldersComeFirst) {
  Put("d/b.txt", "");
  Put("d/a.txt", "");
  Put("d/z/f", "");
  Put("d/.hidden", "");
  const auto l = ListFolder(dir + "/d");
  ASSERT_EQ(3u, l.size());
  EXPECT_EQ("z", l[0].name);
  EXPECT_TRUE(l[0].folder);
  EXPECT_EQ("a.txt", l[1].name);
}
TEST_F(Tools, HardwareText) {
  Put("sys/class/thermal/thermal_zone0/type", "cpuss-0\n");
  Put("sys/class/thermal/thermal_zone0/temp", "41200\n");
  Put("sys/class/thermal/thermal_zone1/type", "camera\n");
  Put("sys/class/thermal/thermal_zone1/temp", "-273000\n");
  Put("sys/bus/usb/devices/1-1/product", "Flash Drive\n");
  Put("sys/bus/usb/devices/usb1/product", "xHCI Host\n");
  Put("proc/meminfo", "MemTotal:       11495084 kB\nMemFree: 5 kB\nMemAvailable: 1048576 kB\n");
  const std::string t = DescribeHardware({ 82, true, 1260, 2800 }, dir + "/sys", dir + "/proc", dir + "/dev");
  for (const char* want : { "Battery: 82%, charging\n", "Processor: 41.2 C\n", "Hottest sensor: 41.2 C (cpuss-0)\n",
                            "Memory: 11225 MB\n", "Memory free: 1024 MB\n", "Screen: 1260 x 2800\n",
                            "Connected: Flash Drive\n", "Serial adapters: none found\n" }) {
    EXPECT_NE(std::string::npos, t.find(want)) << want << "\nin\n" << t;
  }
  EXPECT_NE(std::string::npos, DescribeHardware({}, dir + "/x", dir + "/x", dir + "/x").find("Battery: unknown"));
}

TEST_F(Tools, UsbMountFlagsAndOptionsEnforceNoSuidNoDevNoExec) {
  const unsigned long ro = UsbMountFlags(false);
  EXPECT_NE(0ul, ro & MS_RDONLY);
  EXPECT_NE(0ul, ro & MS_NOSUID);
  EXPECT_NE(0ul, ro & MS_NODEV);
  EXPECT_NE(0ul, ro & MS_NOEXEC);
  const unsigned long rw = UsbMountFlags(true);
  EXPECT_EQ(0ul, rw & MS_RDONLY);
  EXPECT_NE(0ul, rw & MS_NOSUID);
  EXPECT_NE(0ul, rw & MS_NODEV);
  EXPECT_NE(0ul, rw & MS_NOEXEC);
  EXPECT_STREQ("utf8=1", UsbMountOptions("vfat"));
  EXPECT_STREQ("", UsbMountOptions("exfat"));
}

TEST_F(Tools, SafeBrowseAndSha256AndDataGuard) {
  EXPECT_TRUE(IsForbiddenDataPath("/data"));
  EXPECT_TRUE(IsForbiddenDataPath("/data/app"));
  EXPECT_TRUE(IsForbiddenDataPath("/data//local"));
  EXPECT_TRUE(IsForbiddenDataPath("/userdata"));
  EXPECT_TRUE(IsForbiddenDataPath("/data_mirror/data_ce"));
  EXPECT_FALSE(IsForbiddenDataPath("/tmp"));
  EXPECT_FALSE(IsForbiddenDataPath("/tmp/usb/file.zip"));

  std::string out, err;
  EXPECT_FALSE(ResolveSafeBrowsePath("/data", "", &out, &err));
  EXPECT_FALSE(ResolveSafeBrowsePath(dir, "../etc/passwd", &out, &err));
  EXPECT_FALSE(ResolveSafeBrowsePath(dir, "sub/../../etc", &out, &err));
  EXPECT_FALSE(ResolveSafeBrowsePath(dir, "/etc/passwd", &out, &err));
  EXPECT_TRUE(ResolveSafeBrowsePath(dir, "sub/boot.img", &out, &err));
  EXPECT_EQ(dir + "/sub/boot.img", out);

  Put("browse/dir/a.txt", "hello");
  Put("browse/abc.txt", "abc");
  Put("browse/.hidden", "secret");
  fs::create_symlink(dir + "/browse/abc.txt", dir + "/browse/link.txt");

  const auto entries = BrowseFolder(dir + "/browse", "", &err);
  ASSERT_EQ(2u, entries.size());  // symlink and .hidden excluded
  EXPECT_EQ("dir", entries[0].name);
  EXPECT_TRUE(entries[0].is_dir);
  EXPECT_EQ("abc.txt", entries[1].name);
  EXPECT_EQ(3u, entries[1].size);

  uint64_t sz = 0;
  EXPECT_EQ("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            ComputeFileSha256(dir + "/browse/abc.txt", &sz));
  EXPECT_EQ(3u, sz);
  EXPECT_EQ("", ComputeFileSha256(dir + "/browse/link.txt"));
  EXPECT_EQ("", ComputeFileSha256(dir + "/browse/dir"));
  EXPECT_EQ("", ComputeFileSha256("/data/local/tmp/x"));

  EXPECT_EQ("512 B", FormatByteSize(512));
  EXPECT_EQ("2.0 KB", FormatByteSize(2048));
  EXPECT_EQ("3.0 MB", FormatByteSize(3 * 1024 * 1024));
}
