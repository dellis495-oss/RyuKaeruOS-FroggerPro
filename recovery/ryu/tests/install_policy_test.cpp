// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "install_policy.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <filesystem>
#include <fstream>

using namespace ryu;
namespace fs = std::filesystem;

static ImageProbe MakeProbe(const std::string& magic, uint64_t img_size = 4096, uint64_t part_size = 8192,
                            bool avb_footer = true) {
  ImageProbe p;
  p.image_size = img_size;
  p.partition_size = part_size;
  p.header = magic;
  p.header.resize(64, '\0');
  p.footer.assign(64, '\0');
  if (avb_footer) p.footer.replace(0, 4, "AVBf");
  return p;
}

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

TEST(InstallPolicy, UnsignedAndWarningMentionsLinux) {
  EXPECT_EQ(UnsignedVerdict::kAsk, CheckUnsigned("orange"));
  for (const char* s : { "green", "yellow", "red", "", "Orange" })
    EXPECT_EQ(UnsignedVerdict::kRefuse, CheckUnsigned(s)) << s;
  const std::string warning = UnsignedWarningText();
  EXPECT_NE(std::string::npos, warning.find("Linux"));
  EXPECT_NE(std::string::npos, warning.find("no valid signature"));
}

TEST(InstallPolicy, FailedUpdateConfirmCondition) {
  EXPECT_FALSE(NeedsFailedUpdateConfirm(false, false));
  EXPECT_TRUE(NeedsFailedUpdateConfirm(true, false));
  EXPECT_TRUE(NeedsFailedUpdateConfirm(false, true));
  EXPECT_TRUE(NeedsFailedUpdateConfirm(true, true));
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

TEST(InstallPolicy, SingleImageAllowlistAndForbidden) {
  EXPECT_EQ((std::vector<std::string>{ "boot", "init_boot", "vendor_boot", "dtbo", "recovery" }),
            AllowedSingleImagePartitions());

  const std::string dtbo_magic("\xd7\xb7\xab\x1e", 4);
  const std::string fdt_magic("\xd0\x0d\xfe\xed", 4);
  EXPECT_TRUE(CheckSingleImage("boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!")).ok());
  EXPECT_TRUE(CheckSingleImage("init_boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!")).ok());
  EXPECT_TRUE(CheckSingleImage("recovery", "_b", SlotKind::kLinux, MakeProbe("ANDROID!")).ok());
  EXPECT_TRUE(CheckSingleImage("vendor_boot", "_a", SlotKind::kAndroid, MakeProbe("VNDRBOOT")).ok());
  EXPECT_TRUE(CheckSingleImage("dtbo", "_a", SlotKind::kAndroid, MakeProbe(dtbo_magic)).ok());
  EXPECT_TRUE(CheckSingleImage("dtbo", "_a", SlotKind::kEmpty, MakeProbe(fdt_magic)).ok());

  for (const char* forbidden : { "persist", "persist_a", "modem", "modem_a", "firmware", "ryu_linux" }) {
    auto r = CheckSingleImage(forbidden, "_a", SlotKind::kAndroid, MakeProbe("ANDROID!"));
    EXPECT_EQ(SingleImageVerdict::kRefuseForbidden, r.verdict) << forbidden;
    EXPECT_FALSE(r.reason.empty());
  }
  for (const char* other : { "super", "userdata", "metadata", "vbmeta", "system" }) {
    auto r = CheckSingleImage(other, "_a", SlotKind::kAndroid, MakeProbe("ANDROID!"));
    EXPECT_EQ(SingleImageVerdict::kRefuseNotAllowlisted, r.verdict) << other;
  }
}

TEST(InstallPolicy, SingleImageBoundsSlotAndSanityChecks) {
  const ImageProbe ok = MakeProbe("ANDROID!");
  EXPECT_EQ(SingleImageVerdict::kRefuseInvalidSlot, CheckSingleImage("boot", "_c", SlotKind::kAndroid, ok).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseInvalidSlot, CheckSingleImage("boot", "", SlotKind::kAndroid, ok).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseLinuxSlot,
            CheckSingleImage("boot", "_b", SlotKind::kLinux, ok, "Ryu Arch").verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseLinuxSlot,
            CheckSingleImage("vendor_boot", "_b", SlotKind::kLinux, MakeProbe("VNDRBOOT")).verdict);
  for (const char* part : { "boot", "init_boot", "vendor_boot", "dtbo" }) {
    EXPECT_EQ(SingleImageVerdict::kRefuseUnknownSlot,
              CheckSingleImage(part, "_b", SlotKind::kUnknown, ok).verdict) << part;
  }
  EXPECT_TRUE(CheckSingleImage("recovery", "_b", SlotKind::kUnknown, ok).ok());
  EXPECT_EQ(SingleImageVerdict::kRefuseEmptyImage,
            CheckSingleImage("boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!", 0, 8192)).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseTooLarge,
            CheckSingleImage("boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!", 9000, 8192)).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseTooLarge,
            CheckSingleImage("boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!", 4096, 0)).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseBadMagic,
            CheckSingleImage("boot", "_a", SlotKind::kAndroid, MakeProbe("VNDRBOOT")).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseBadMagic,
            CheckSingleImage("vendor_boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!")).verdict);
  EXPECT_EQ(SingleImageVerdict::kRefuseBadAvbFooter,
            CheckSingleImage("boot", "_a", SlotKind::kAndroid, MakeProbe("ANDROID!", 4096, 8192, false)).verdict);
}

TEST(InstallPolicy, ProbeImageFileReadsAndRefusesData) {
  char d[] = "/tmp/ryu-probe-XXXXXX";
  ASSERT_NE(nullptr, mkdtemp(d));
  const std::string dir = d;
  const std::string img = dir + "/boot.img";
  const std::string blk = dir + "/boot_a";
  std::string data(4096, '\0');
  data.replace(0, 8, "ANDROID!");
  data.replace(4096 - 64, 4, "AVBf");
  std::ofstream(img, std::ios::binary) << data;
  std::ofstream(blk, std::ios::binary) << std::string(8192, '\0');

  ImageProbe probe;
  std::string err;
  EXPECT_TRUE(ProbeImageFile(img, blk, &probe, &err)) << err;
  EXPECT_TRUE(CheckSingleImage("boot", "_a", SlotKind::kAndroid, probe).ok());
  EXPECT_FALSE(ProbeImageFile("/data/local/tmp/boot.img", blk, &probe, &err));
  EXPECT_FALSE(ProbeImageFile(img, "/data/block/boot_a", &probe, &err));
  fs::remove_all(dir);
}

TEST(InstallPolicy, InPlaceAndroidUpdateGuard) {
  const std::vector<std::string> good_order = { "boot", "init_boot", "system", "recovery", "vbmeta" };
  auto ok = CheckInPlaceUpdate("_a", SlotKind::kAndroid, 72, good_order, "Ryu Arch");
  EXPECT_TRUE(ok.ok());
  EXPECT_NE(std::string::npos, ok.warning.find("no way back"));

  // Unknown battery is allowed with an explicit warning note.
  auto unk = CheckInPlaceUpdate("_a", SlotKind::kAndroid, -1, good_order, "Ryu Arch");
  EXPECT_TRUE(unk.ok());
  EXPECT_NE(std::string::npos, unk.battery_note.find("unknown"));

  // Known battery below 50% is refused; 50% passes.
  EXPECT_EQ(InPlaceVerdict::kRefuseLowBattery,
            CheckInPlaceUpdate("_a", SlotKind::kAndroid, 49, good_order).verdict);
  EXPECT_TRUE(CheckInPlaceUpdate("_a", SlotKind::kAndroid, 50, good_order).ok());

  // Linux slot and unknown/invalid slot refused.
  EXPECT_EQ(InPlaceVerdict::kRefuseLinuxSlot,
            CheckInPlaceUpdate("_b", SlotKind::kLinux, 80, good_order, "Ryu Arch").verdict);
  EXPECT_EQ(InPlaceVerdict::kRefuseUnknownSlot,
            CheckInPlaceUpdate("_a", SlotKind::kUnknown, 80, good_order).verdict);
  EXPECT_EQ(InPlaceVerdict::kRefuseUnknownSlot,
            CheckInPlaceUpdate("_a", SlotKind::kEmpty, 80, good_order).verdict);
  EXPECT_EQ(InPlaceVerdict::kRefuseInvalidSlot,
            CheckInPlaceUpdate("_c", SlotKind::kAndroid, 80, good_order).verdict);

  // Order rules: recovery and vbmeta must be present and strictly last; no forbidden partitions.
  EXPECT_EQ(InPlaceVerdict::kRefuseBadWriteOrder, ValidateInPlaceOrder({ "boot", "system" }));
  EXPECT_EQ(InPlaceVerdict::kRefuseBadWriteOrder, ValidateInPlaceOrder({ "boot", "recovery", "system", "vbmeta" }));
  EXPECT_EQ(InPlaceVerdict::kRefuseBadWriteOrder, ValidateInPlaceOrder({ "boot", "vbmeta", "system", "recovery" }));
  EXPECT_EQ(InPlaceVerdict::kRefuseForbiddenPartition,
            ValidateInPlaceOrder({ "boot", "ryu_linux", "recovery", "vbmeta" }));
  EXPECT_EQ(InPlaceVerdict::kRefuseForbiddenPartition,
            ValidateInPlaceOrder({ "boot", "persist", "recovery", "vbmeta" }));
  const std::vector<std::string> ordered = OrderInPlacePartitions({ "vbmeta", "boot", "recovery", "system" });
  EXPECT_EQ((std::vector<std::string>{ "boot", "system", "recovery", "vbmeta" }), ordered);
  EXPECT_EQ(InPlaceVerdict::kAllow, ValidateInPlaceOrder(ordered));
}
