// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "preflight.h"

#include <gtest/gtest.h>

using namespace ryu;

TEST(Preflight, HardRefusedPartitions) {
  for (const char* p : { "persist", "persist_a", "modem", "fsg", "efs", "xbl", "abl", "userdata", "metadata", "super", "firmware" }) {
    EXPECT_TRUE(IsHardRefusedPartition(p, false)) << p;
    EXPECT_TRUE(IsHardRefusedPartition(p, true)) << p;
  }
  EXPECT_TRUE(IsHardRefusedPartition("ryu_linux", false));
  EXPECT_FALSE(IsHardRefusedPartition("ryu_linux", true));
  EXPECT_FALSE(IsHardRefusedPartition("boot_a", false));
}

TEST(Preflight, SingleImageRules) {
  PreflightInput in;
  in.mode = PreflightMode::kSingleImage;
  in.target_slot = "_a";
  in.target_slot_kind = SlotKind::kAndroid;
  in.running_slot = "_b";
  in.verified_boot_state = "orange";
  in.battery_percent = 80;
  in.bounds_ok = true;
  in.avb_verified = true;
  in.partitions = { "boot" };
  in.label = "boot.img";

  auto r = RunPreflight(in);
  EXPECT_TRUE(r.ok());
  EXPECT_EQ(PreflightVerdict::kWarnAllow, r.verdict);  // unlocked bootloader note

  // Locked bootloader refused
  in.verified_boot_state = "green";
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(in).verdict);
  in.verified_boot_state = "orange";

  // Linux slot refused for boot
  in.target_slot_kind = SlotKind::kLinux;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(in).verdict);
  // Allowed for recovery
  in.partitions = { "recovery" };
  EXPECT_TRUE(RunPreflight(in).ok());

  // Protected partition refused
  in.partitions = { "persist" };
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(in).verdict);

  // Bounds / AVB / low battery refused
  in.partitions = { "boot" };
  in.target_slot_kind = SlotKind::kAndroid;
  in.bounds_ok = false;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(in).verdict);
  in.bounds_ok = true;
  in.avb_verified = false;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(in).verdict);
  in.avb_verified = true;
  in.battery_percent = 20;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(in).verdict);
}

TEST(Preflight, InPlaceAndFieldKitModes) {
  // In-place Android update
  PreflightInput ip;
  ip.mode = PreflightMode::kInPlaceAndroid;
  ip.target_slot = "_a";
  ip.target_slot_kind = SlotKind::kAndroid;
  ip.battery_percent = 60;
  ip.verified_boot_state = "green";
  ip.partitions = { "boot", "system", "recovery", "vbmeta" };
  EXPECT_EQ(PreflightVerdict::kAllow, RunPreflight(ip).verdict);

  ip.battery_percent = -1;  // unknown battery -> warn allow
  EXPECT_EQ(PreflightVerdict::kWarnAllow, RunPreflight(ip).verdict);

  ip.battery_percent = 40;  // known < 50% -> refuse
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(ip).verdict);

  ip.battery_percent = 70;
  ip.target_slot_kind = SlotKind::kLinux;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(ip).verdict);

  ip.target_slot_kind = SlotKind::kAndroid;
  ip.partitions = { "recovery", "boot", "vbmeta" };
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(ip).verdict);

  // Field Kit Linux
  PreflightInput lk;
  lk.mode = PreflightMode::kUsbFieldKitLinux;
  lk.target_slot = "_b";
  lk.target_slot_kind = SlotKind::kEmpty;
  lk.verified_boot_state = "green";
  lk.battery_percent = 80;
  lk.hashes_verified = true;
  lk.avb_verified = true;
  lk.partitions = { "ryu_linux", "boot", "vbmeta" };
  EXPECT_EQ(PreflightVerdict::kAllow, RunPreflight(lk).verdict);

  // Locked without AVB refused
  lk.avb_verified = false;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(lk).verdict);
  lk.avb_verified = true;

  // Refuses unverified hashes
  lk.hashes_verified = false;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(lk).verdict);
  lk.hashes_verified = true;

  // Refuses Android slot
  lk.target_slot_kind = SlotKind::kAndroid;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(lk).verdict);
  // Refuses a slot that can't be read
  lk.target_slot_kind = SlotKind::kUnknown;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(lk).verdict);
  lk.target_slot_kind = SlotKind::kEmpty;

  // vbmeta before boot refused
  lk.partitions = { "ryu_linux", "vbmeta", "boot" };
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(lk).verdict);

  // Field Kit Android repair
  PreflightInput ar;
  ar.mode = PreflightMode::kUsbFieldKitAndroidRepair;
  ar.target_slot = "_a";
  ar.target_slot_kind = SlotKind::kAndroid;
  ar.verified_boot_state = "orange";
  ar.battery_percent = 55;
  ar.hashes_verified = true;
  ar.partitions = { "boot", "recovery", "vbmeta" };
  EXPECT_TRUE(RunPreflight(ar).ok());
  ar.target_slot_kind = SlotKind::kLinux;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(ar).verdict);

  // Field Kit OTA zip
  PreflightInput ota;
  ota.mode = PreflightMode::kUsbFieldKitOtaZip;
  ota.target_slot = "_b";
  ota.target_slot_kind = SlotKind::kAndroid;
  ota.battery_percent = 70;
  ota.hashes_verified = true;
  EXPECT_TRUE(RunPreflight(ota).ok());
  ota.target_slot_kind = SlotKind::kLinux;
  EXPECT_EQ(PreflightVerdict::kRefuse, RunPreflight(ota).verdict);
}

TEST(Preflight, IntegratesRollbackGuardRowsAndVerdict) {
  PreflightInput pf;
  pf.mode = PreflightMode::kUsbFieldKitAndroidRepair;
  pf.target_slot = "_a";
  pf.target_slot_kind = SlotKind::kAndroid;
  pf.verified_boot_state = "green";
  pf.battery_percent = 80;
  pf.hashes_verified = true;
  pf.avb_verified = true;
  pf.partitions = { "boot", "vbmeta" };
  pf.installed_vbmeta_rb = 100;
  pf.candidate_vbmeta_rb = 95;
  pf.other_slot_rb = 100;

  auto refused = RunPreflight(pf);
  EXPECT_EQ(PreflightVerdict::kRefuse, refused.verdict);
  bool found_rb_row = false;
  for (const auto& [k, v] : refused.rows) {
    if (k == "Rollback") found_rb_row = true;
  }
  EXPECT_TRUE(found_rb_row);

  pf.verified_boot_state = "orange";
  auto warned = RunPreflight(pf);
  EXPECT_EQ(PreflightVerdict::kWarnAllow, warned.verdict);

  pf.candidate_vbmeta_rb = 100;
  pf.verified_boot_state = "green";
  EXPECT_EQ(PreflightVerdict::kAllow, RunPreflight(pf).verdict);
}
