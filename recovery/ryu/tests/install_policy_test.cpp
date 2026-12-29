// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "install_policy.h"

#include <gtest/gtest.h>

using namespace ryu;

TEST(InstallPolicy, AbTarget) {
  const SlotKind android = SlotKind::kAndroid;
  EXPECT_EQ(InstallVerdict::kAllow, CheckAbTarget(android, android));
  EXPECT_EQ(InstallVerdict::kAllow, CheckAbTarget(SlotKind::kEmpty, android));
  EXPECT_EQ(InstallVerdict::kRefuseLinux, CheckAbTarget(SlotKind::kLinux, android));
  EXPECT_EQ(InstallVerdict::kRefuseUnknownSlot, CheckAbTarget(SlotKind::kUnknown, android));
  // Recovery started from the Linux slot: the update would replace the only Android.
  EXPECT_EQ(InstallVerdict::kRefuseOnlyAndroid, CheckAbTarget(android, SlotKind::kLinux));
  EXPECT_EQ(InstallVerdict::kRefuseOnlyAndroid, CheckAbTarget(android, SlotKind::kUnknown));
  EXPECT_EQ(InstallVerdict::kRefuseLinux, CheckAbTarget(SlotKind::kLinux, SlotKind::kLinux));
}
TEST(InstallPolicy, Unsigned) {
  EXPECT_EQ(UnsignedVerdict::kAsk, CheckUnsigned("orange"));
  for (const char* s : { "green", "yellow", "red", "", "Orange" })
    EXPECT_EQ(UnsignedVerdict::kRefuse, CheckUnsigned(s)) << s;
}
TEST(InstallPolicy, RefusalText) {
  EXPECT_EQ("", RefusalText(InstallVerdict::kAllow, "Ryu Arch", "_b"));
  EXPECT_EQ("This update would overwrite Ryu Arch. Nothing was changed.",
            RefusalText(InstallVerdict::kRefuseLinux, "Ryu Arch", "_b"));
  EXPECT_EQ("Can't read slot B, so it may hold Linux. Nothing was changed.",
            RefusalText(InstallVerdict::kRefuseUnknownSlot, "Linux", "_b"));
  EXPECT_EQ("This update would overwrite the only Android on the phone. Nothing was changed.",
            RefusalText(InstallVerdict::kRefuseOnlyAndroid, "Ryu Arch", "_a"));
}
