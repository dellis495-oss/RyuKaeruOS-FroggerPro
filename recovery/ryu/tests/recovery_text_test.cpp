// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "recovery_text.h"

#include <gtest/gtest.h>

using namespace ryu;
using Kind = MenuText::Kind;

TEST(DescribeMenu, StockQuestions) {
  auto m = DescribeMenu({ "WARNING: Previous installation has failed.", "  Your device may fail to boot if you reboot now.",
                          "  Confirm reboot?" }, { " Cancel", " Reboot system now" }, true);
  EXPECT_EQ(Kind::kConfirm, m.kind);
  EXPECT_EQ("Please confirm", m.title);
  EXPECT_EQ("WARNING: Previous installation has failed.\n\nYour device may fail to boot if you reboot now.\n\nConfirm reboot?", m.body);
  EXPECT_EQ("Reboot system now", m.items[1]);
  EXPECT_TRUE(IsFailedUpdateRebootPrompt(m));
  EXPECT_FALSE(IsFailedUpdateRebootPrompt(DescribeMenu({ "Install anyway?" }, { " No", " Yes" }, true)));
  EXPECT_EQ(Kind::kConfirm, DescribeMenu({ "Overwrite in-progress update?" }, { "Cancel", "Continue" }, true).kind);
}
TEST(DescribeMenu, TwoFilesAreNotAQuestion) {
  EXPECT_EQ(Kind::kList, DescribeMenu({ "Choose a package to install:", "/x" }, { "../", "a.zip" }, true).kind);
}
TEST(DescribeMenu, Install) {
  auto m = DescribeMenu({ "Apply update" }, { "Apply from ADB", "Choose from Internal storage" }, false);
  EXPECT_EQ(Kind::kList, m.kind);
  EXPECT_EQ("Install", m.title);
  EXPECT_EQ((std::vector<std::string>{ "Over USB, from a PC", "From Internal storage" }), m.items);
  EXPECT_TRUE(m.can_go_back);
}
TEST(DescribeMenu, Files) {
  auto m = DescribeMenu({ "Choose a package to install:", "/storage/1234" }, { "../", "a.zip", "b/" }, true);
  EXPECT_EQ("Choose a file", m.title);
  EXPECT_EQ("/storage/1234", m.body);
  EXPECT_EQ((std::vector<std::string>{ "Up one folder", "a.zip", "b/" }), m.items);
}
TEST(DescribeMenu, Sideload) {
  auto m = DescribeMenu({ "ADB Sideload" }, { "Cancel" }, true);
  EXPECT_EQ(Kind::kSideload, m.kind);
  EXPECT_NE(std::string::npos, m.body.find("adb sideload"));
}
TEST(DescribeMenu, FastbootHasNoBack) {  // its caller uses the answer as an index without checking
  auto m = DescribeMenu({}, { "Reboot system now", "Enter recovery" }, false);
  EXPECT_EQ("Fastbootd", m.title);
  EXPECT_FALSE(m.can_go_back);
}
TEST(DescribeMenu, AnythingElseKeepsItsWords) {
  auto m = DescribeMenu({ "Select file to view", "second" }, { "/tmp/recovery.log", "Back" }, true);
  EXPECT_EQ(Kind::kList, m.kind);
  EXPECT_EQ("Select file to view", m.title);
  EXPECT_EQ("second", m.body);
  auto l = DescribeMenu({ "Can't load Android system. Your data may be corrupt. If you continue", "Reason: x" },
                        { "Try again", "Factory data reset" }, true);
  EXPECT_EQ("Choose", l.title);
  EXPECT_NE(std::string::npos, l.body.find("Can't load Android"));
  EXPECT_NE(std::string::npos, l.body.find("Reason: x"));
}

static Work Install(std::vector<std::string> lines, bool error) {
  Work w;
  w.kind = Work::Kind::kInstall;
  w.error = error;
  w.lines = std::move(lines);
  return w;
}
TEST(DescribeResult, InstallsAndSideloadCompletion) {
  EXPECT_FALSE(DescribeResult(Work{}).has_value());
  auto ok = DescribeResult(Install({ "Installing update...", "Install completed with status 0." }, false));
  ASSERT_TRUE(ok);
  EXPECT_EQ("Update installed", ok->title);
  // --sideload prints "Install from ADB complete (status: N)."
  auto adb_ok = DescribeResult(Install({ "Install from ADB complete (status: 0)." }, false));
  ASSERT_TRUE(adb_ok);
  EXPECT_EQ("Update installed", adb_ok->title);
  auto adb_bad = DescribeResult(Install({ "E:bad zip", "Install from ADB complete (status: 1)." }, true));
  ASSERT_TRUE(adb_bad);
  EXPECT_EQ("Update failed", adb_bad->title);
  EXPECT_NE(std::string::npos, adb_bad->body.find("E:bad zip"));

  auto bad = DescribeResult(Install({ "E:Package is for product x but expected FroggerPro", "Install completed with status 1.",
                                      "Installation aborted." }, true));
  ASSERT_TRUE(bad);
  EXPECT_EQ("Update failed", bad->title);
  EXPECT_NE(std::string::npos, bad->body.find("expected FroggerPro"));
  // The success line of an earlier install does not hide a later failure.
  auto later = DescribeResult(Install({ "Install completed with status 0.", "Install completed with status 1." }, true));
  EXPECT_EQ("Update failed", later->title);
}
TEST(DescribeResult, UpdateInProgressTracking) {
  EXPECT_FALSE(UpdateInProgressAfter(false, Work{}));
  EXPECT_TRUE(UpdateInProgressAfter(false, Install({ "Install completed with status 1." }, true)));
  EXPECT_FALSE(UpdateInProgressAfter(true, Install({ "Install completed with status 0." }, false)));
  EXPECT_TRUE(UpdateInProgressAfter(true, Install({ "Install completed with status 3." }, false)));
  Work refused = Install({}, true);
  refused.refusal = "This update would overwrite Ryu Arch.";
  EXPECT_TRUE(UpdateInProgressAfter(true, refused));
  EXPECT_FALSE(UpdateInProgressAfter(false, refused));
}
TEST(DescribeSideloadStatus, TracksLifecycle) {
  EXPECT_NE(std::string::npos, DescribeSideloadStatus({}, false, false).find("Waiting for the PC"));
  EXPECT_NE(std::string::npos, DescribeSideloadStatus({}, true, false).find("Package received"));
  EXPECT_NE(std::string::npos, DescribeSideloadStatus({}, false, true).find("Sideload service ended"));
  EXPECT_NE(std::string::npos,
            DescribeSideloadStatus({ "Timed out waiting for fuse to be ready." }, false, true).find("timed out"));
  EXPECT_NE(std::string::npos,
            DescribeSideloadStatus({ "(adbd status 1)" }, false, true).find("adbd status 1"));
  EXPECT_NE(std::string::npos,
            DescribeSideloadStatus({ "Install from ADB complete (status: 0)." }, true, true).find("installed"));
}
TEST(DescribeResult, CancelledInstallSaysNothing) {
  EXPECT_FALSE(DescribeResult(Install({ "Install completed with status 3.", "Installation aborted." }, false)).has_value());
}
TEST(DescribeResult, UnknownEndIsNotCalledSuccess) {
  EXPECT_FALSE(DescribeResult(Install({ "Installing update..." }, false)).has_value());
  EXPECT_EQ("Update failed", DescribeResult(Install({}, true))->title);
}
TEST(DescribeResult, Refusal) {
  Work w = Install({ "Install completed with status 1." }, true);
  w.refusal = "This update would overwrite Ryu Arch.";
  auto r = DescribeResult(w);
  EXPECT_EQ("Update stopped", r->title);
  EXPECT_EQ(w.refusal, r->headline);
}
TEST(DescribeResult, Erase) {
  Work w;
  w.kind = Work::Kind::kErase;
  EXPECT_EQ("Android was not fully erased", DescribeResult(w)->title);
  w.data_wiped = true;
  EXPECT_EQ("Android was erased", DescribeResult(w)->title);
}

TEST(PowerRebootGuard, ResetsOnTouchAndSuppressesDuringWipe) {
  PowerRebootGuard g;
  for (int i = 0; i < 6; ++i) EXPECT_FALSE(g.OnPowerKey(false));
  EXPECT_EQ(6, g.count());
  g.OnTouch();
  EXPECT_EQ(0, g.count());

  for (int i = 0; i < 6; ++i) EXPECT_FALSE(g.OnPowerKey(false));
  EXPECT_TRUE(g.OnPowerKey(false));
  EXPECT_EQ(0, g.count());

  // Non-power key resets counter.
  EXPECT_FALSE(g.OnPowerKey(false));
  EXPECT_FALSE(g.OnPowerKey(false));
  g.OnOtherKey();
  EXPECT_EQ(0, g.count());

  // Active wipe suppresses and resets counter.
  EXPECT_FALSE(g.OnPowerKey(false));
  g.SetWipeActive(true);
  EXPECT_EQ(0, g.count());
  for (int i = 0; i < 10; ++i) EXPECT_FALSE(g.OnPowerKey(false));
  g.SetWipeActive(false);
  EXPECT_EQ(0, g.count());
  for (int i = 0; i < 6; ++i) EXPECT_FALSE(g.OnPowerKey(false));
  EXPECT_TRUE(g.OnPowerKey(false));

  // Disabled suppresses too; long press does not increment.
  g.SetEnabled(false);
  for (int i = 0; i < 10; ++i) EXPECT_FALSE(g.OnPowerKey(false));
  g.SetEnabled(true);
  EXPECT_FALSE(g.OnPowerKey(true));
  EXPECT_EQ(0, g.count());
}

TEST(Tail, StartsAtALine) {
  EXPECT_EQ("abc", Tail("abc", 10));
  EXPECT_EQ("three", Tail("one\ntwo\nthree", 7));
  EXPECT_EQ("xxxx", Tail("yyyyyyyxxxx", 4));
}
TEST(LastLines, SkipsEmptyOnes) {
  EXPECT_EQ((std::vector<std::string>{ "b", "c" }), LastLines({ "a", "", "b", "  ", "c", "" }, 2));
}
