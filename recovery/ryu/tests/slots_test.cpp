// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "slots.h"

#include <gtest/gtest.h>
#include <sys/stat.h>
#include <unistd.h>

#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

static std::string Header(const std::string& cmdline) {
  std::string h(4096, '\0');
  h.replace(0, 8, "ANDROID!");
  h.replace(44, cmdline.size(), cmdline);
  return h;
}

TEST(Slots, Other) {
  EXPECT_EQ("_b", OtherSlot("_a"));
  EXPECT_EQ("_a", OtherSlot("_b"));
  EXPECT_EQ("", OtherSlot(""));
  EXPECT_EQ("", OtherSlot("a"));
}
TEST(Slots, Linux) {
  for (const char* c : { "quiet splash pmos_root_uuid=5678", "pmos_boot_uuid=1", "root=/dev/sda14",
                         "quiet root=UUID=1", "plymouth.enable=0", "systemd.unit=x" })
    EXPECT_EQ(SlotKind::kLinux, ClassifyBootHeader(Header(c))) << c;
}
TEST(Slots, Android) {
  EXPECT_EQ(SlotKind::kAndroid, ClassifyBootHeader(Header("bootconfig")));
  EXPECT_EQ(SlotKind::kAndroid, ClassifyBootHeader(Header("androidboot.vbroot=1")));
}
TEST(Slots, Empty) { EXPECT_EQ(SlotKind::kEmpty, ClassifyBootHeader(std::string(4096, '\0'))); }
TEST(Slots, Short) {
  EXPECT_EQ(SlotKind::kUnknown, ClassifyBootHeader("ANDROID!"));
  EXPECT_EQ(SlotKind::kUnknown, ClassifyBootHeader(""));
}
TEST(Slots, Garbage) { EXPECT_EQ(SlotKind::kUnknown, ClassifyBootHeader(std::string(4096, 'x'))); }
TEST(Slots, Name) {
  EXPECT_EQ("Linux", LinuxName(""));
  EXPECT_EQ("Ryu Arch", LinuxName("NAME=\"Arch\"\nPRETTY_NAME=\"Ryu Arch\"\n"));
  EXPECT_EQ("Debian 13", LinuxName("PRETTY_NAME='Debian 13'"));
  EXPECT_EQ("Linux", LinuxName("PRETTY_NAME=\"\"\n"));
  // Control characters from a file on the Linux side must not reach the screen or the log.
  EXPECT_EQ("Ryu", LinuxName("PRETTY_NAME=\"R\x1by\x07u\"\n"));
}

class SlotFiles : public testing::Test {
 protected:
  void SetUp() override {
    char t[] = "/tmp/ryu-slots-XXXXXX";
    dir = mkdtemp(t);
    paths.by_name = dir;
  }
  void TearDown() override { fs::remove_all(dir); }
  void Write(const std::string& name, const std::string& data) { std::ofstream(dir + "/" + name) << data; }
  std::string dir;
  SlotPaths paths;
};

TEST_F(SlotFiles, Read) {
  Write("boot_b", Header("pmos_root_uuid=1") + std::string(9000, 'z'));
  EXPECT_EQ(SlotKind::kLinux, ReadSlotKind("_b", paths));
  EXPECT_EQ(SlotKind::kUnknown, ReadSlotKind("_a", paths));  // missing
  EXPECT_EQ(SlotKind::kUnknown, ReadSlotKind("", paths));
}

// The Updater guard in Android and recovery must never disagree about what is Linux.
TEST_F(SlotFiles, AgreesWithOtaGuard) {
  Write("getprop", "#!/bin/sh\necho _a\n");
  chmod((dir + "/getprop").c_str(), 0755);
  Write("pm", "#!/bin/sh\n");
  chmod((dir + "/pm").c_str(), 0755);
  const std::string cases[] = { Header("quiet pmos_root_uuid=1"), Header("quiet root=/dev/x"),
                                Header("systemd.unit=x"),         Header("bootconfig"),
                                Header("androidboot.vbroot=1"),   std::string(4096, '\0'), "ANDROID!" };
  for (const auto& c : cases) {
    Write("boot_b", c);
    std::string cmd = "KAERU_OTA_GUARD_TEST=1 PATH=" + dir + ":$PATH KAERU_STATE_DIR=" + dir + " KAERU_BY_NAME=" + dir +
                      " sh " + getenv("OTA_GUARD") + " status 2>/dev/null | sed -n 's/^other_slot_kind=//p'";
    FILE* p = popen(cmd.c_str(), "r");
    char buf[64] = {};
    ASSERT_NE(nullptr, fgets(buf, sizeof buf, p));
    pclose(p);
    const SlotKind k = ReadSlotKind("_b", paths);
    const char* want = k == SlotKind::kLinux ? "linux\n" : k == SlotKind::kUnknown ? "unknown\n" : "other\n";
    EXPECT_STREQ(want, buf);
  }
}

TEST(DecideSlots, WhatTheStartButtonsUse) {
  using K = ryu::SlotKind;
  auto is = [](ryu::PhoneSlots s, char android, char linux_slot) { return s.android == android && s.linux_slot == linux_slot; };
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kLinux, 0), 'A', 'B'));
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kLinux, 1), 'A', 'B'));
  EXPECT_TRUE(is(ryu::DecideSlots(K::kLinux, K::kAndroid, 0), 'B', 'A'));
  // Android in both slots: the active one is the newer.
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kAndroid, 1), 'B', 0));
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kAndroid, 0), 'A', 0));
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kEmpty, 1), 'A', 0));
  EXPECT_TRUE(is(ryu::DecideSlots(K::kUnknown, K::kUnknown, 0), 0, 0));
  // The active slot could not be read: with two Androids there is no way to tell which.
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kAndroid, -1), 0, 0));
  EXPECT_TRUE(is(ryu::DecideSlots(K::kAndroid, K::kLinux, -1), 'A', 'B'));
}
