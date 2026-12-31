// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "usb_install.h"

#include <gtest/gtest.h>
#include <stdlib.h>

#include <filesystem>
#include <fstream>

#include "sparse_flash.h"
#include "usb_drive.h"

using namespace ryu;
namespace fs = std::filesystem;

namespace {

void PushLe16(std::string& out, uint16_t v) {
  out.push_back(static_cast<char>(v & 0xff));
  out.push_back(static_cast<char>((v >> 8) & 0xff));
}
void PushLe32(std::string& out, uint32_t v) {
  for (int i = 0; i < 4; ++i) out.push_back(static_cast<char>((v >> (i * 8)) & 0xff));
}

std::string MakeSmallSparse(char fill_byte) {
  std::string s;
  PushLe32(s, kSparseHeaderMagic);
  PushLe16(s, 1);
  PushLe16(s, 0);
  PushLe16(s, 28);
  PushLe16(s, 12);
  PushLe32(s, 4096);
  PushLe32(s, 2);
  PushLe32(s, 1);
  PushLe32(s, 0);
  PushLe16(s, kSparseChunkRaw);
  PushLe16(s, 0);
  PushLe32(s, 2);
  PushLe32(s, 12 + 8192);
  s.append(8192, fill_byte);
  return s;
}

}  // namespace

class UsbInstallTest : public testing::Test {
 protected:
  void SetUp() override {
    char d[] = "/tmp/ryu-kit-XXXXXX";
    ASSERT_NE(nullptr, mkdtemp(d));
    root = d;
    usb = root + "/usb";
    kit_dir = usb + "/KaeruOS/field-kit-test";
    by_name = root + "/by-name";
    fs::create_directories(kit_dir + "/linux");
    fs::create_directories(kit_dir + "/android");
    fs::create_directories(by_name);
    for (const char* p : { "ryu_linux", "boot_a", "boot_b", "recovery_a", "vbmeta_a", "vbmeta_b" }) {
      Put(by_name + "/" + p, std::string(16384, '\0'));
    }
  }
  void TearDown() override { fs::remove_all(root); }
  static void Put(const std::string& p, const std::string& data) {
    std::ofstream(p, std::ios::binary) << data;
  }
  static std::string Get(const std::string& p) {
    std::ifstream in(p, std::ios::binary);
    return { std::istreambuf_iterator<char>(in), {} };
  }
  std::pair<uint64_t, std::string> WriteKitFile(const std::string& rel, const std::string& data) {
    const std::string full = kit_dir + "/" + rel;
    Put(full, data);
    uint64_t sz = 0;
    return { sz == 0 ? data.size() : sz, ComputeFileSha256(full) };
  }
  void BuildDualKit(bool split_rootfs = false) {
    const std::string simg = MakeSmallSparse('L');
    std::string parts_json;
    if (split_rootfs) {
      auto p0 = WriteKitFile("linux/ryu_linux.part00", simg.substr(0, 4000));
      auto p1 = WriteKitFile("linux/ryu_linux.part01", simg.substr(4000));
      parts_json =
          "[{\"bytes\":" + std::to_string(p0.first) + ",\"file\":\"linux/ryu_linux.part00\",\"sha256\":\"" + p0.second +
          "\"},{\"bytes\":" + std::to_string(p1.first) + ",\"file\":\"linux/ryu_linux.part01\",\"sha256\":\"" + p1.second +
          "\"}]";
    } else {
      auto p = WriteKitFile("linux/ryu_linux.simg", simg);
      parts_json = "[{\"bytes\":" + std::to_string(p.first) + ",\"file\":\"linux/ryu_linux.simg\",\"sha256\":\"" +
                   p.second + "\"}]";
    }
    auto lb = WriteKitFile("linux/boot.img", "LINUX-BOOT-IMAGE");
    auto lv = WriteKitFile("linux/vbmeta.img", "LINUX-VBMETA-IMG");
    auto ab = WriteKitFile("android/boot.img", "ANDROID-BOOT-IMG");
    auto ar = WriteKitFile("android/recovery.img", "ANDROID-RECOVERY");
    auto av = WriteKitFile("android/vbmeta.img", "ANDROID-VBMETA!!");
    auto ota = WriteKitFile("android/ota.zip", "PK-FAKE-OTA-ZIP");

    const std::string manifest =
        "{"
        "\"android\":{"
        "\"images\":["
        "{\"bytes\":" + std::to_string(ab.first) + ",\"file\":\"android/boot.img\",\"partition\":\"boot\",\"sha256\":\"" + ab.second + "\"},"
        "{\"bytes\":" + std::to_string(ar.first) + ",\"file\":\"android/recovery.img\",\"partition\":\"recovery\",\"sha256\":\"" + ar.second + "\"},"
        "{\"bytes\":" + std::to_string(av.first) + ",\"file\":\"android/vbmeta.img\",\"partition\":\"vbmeta\",\"sha256\":\"" + av.second + "\"}"
        "],"
        "\"ota_zip\":{\"bytes\":" + std::to_string(ota.first) + ",\"file\":\"android/ota.zip\",\"sha256\":\"" + ota.second + "\"},"
        "\"version\":\"1.0.11\""
        "},"
        "\"created_utc\":\"2026-12-30T21:00:00Z\","
        "\"format\":\"ryu-field-kit-v1\","
        "\"kit_id\":\"20261230-nethunter\","
        "\"linux\":{"
        "\"distro\":\"nethunter\","
        "\"images\":["
        "{\"bytes\":" + std::to_string(lb.first) + ",\"file\":\"linux/boot.img\",\"partition\":\"boot\",\"sha256\":\"" + lb.second + "\"},"
        "{\"bytes\":" + std::to_string(lv.first) + ",\"file\":\"linux/vbmeta.img\",\"partition\":\"vbmeta\",\"sha256\":\"" + lv.second + "\"}"
        "],"
        "\"layout\":\"ryu_linux\","
        "\"rootfs_expanded_bytes\":8192,"
        "\"rootfs_parts\":" + parts_json + ","
        "\"rootfs_sparse\":true"
        "}"
        "}";
    Put(kit_dir + "/manifest.json", manifest);
  }
  std::string root, usb, kit_dir, by_name;
};

TEST_F(UsbInstallTest, DiscoverLoadVerifyAndInstallSplitLinuxAndAndroidRepair) {
  BuildDualKit(/*split_rootfs=*/true);
  const auto found = DiscoverFieldKits(usb);
  ASSERT_EQ(1u, found.size());
  EXPECT_EQ(kit_dir, found[0]);

  FieldKit kit;
  std::string err;
  ASSERT_TRUE(LoadFieldKit(kit_dir, &kit, &err)) << err;
  EXPECT_EQ("20261230-nethunter", kit.kit_id);
  EXPECT_TRUE(kit.has_linux);
  EXPECT_TRUE(kit.has_android);

  const VerifyKitResult vr = VerifyFieldKit(kit);
  ASSERT_TRUE(vr.ok) << vr.error;
  EXPECT_EQ(8u, vr.files_checked);  // 2 rootfs parts + 2 linux imgs + 3 android imgs + 1 ota zip

  // OTA zip verification
  std::string zip_path;
  ASSERT_TRUE(VerifyUsbOtaZip(kit, &zip_path, &err)) << err;
  EXPECT_EQ(kit_dir + "/android/ota.zip", zip_path);

  // Refuse installing Linux onto Android slot
  KitInstallEnv env;
  env.by_name_dir = by_name;
  env.target_slot = "_b";
  env.target_slot_kind = SlotKind::kAndroid;
  env.verified_boot_state = "orange";
  EXPECT_FALSE(InstallLinuxFromKit(kit, env).ok);

  // Install Linux onto empty/Linux slot _b (vbmeta strictly last)
  env.target_slot_kind = SlotKind::kEmpty;
  const KitInstallResult lr = InstallLinuxFromKit(kit, env);
  ASSERT_TRUE(lr.ok) << lr.error;
  EXPECT_EQ((std::vector<std::string>{ "ryu_linux", "boot_b", "vbmeta_b" }), lr.written_partitions);
  EXPECT_EQ(std::string(8192, 'L'), Get(by_name + "/ryu_linux").substr(0, 8192));
  EXPECT_EQ("LINUX-BOOT-IMAGE", Get(by_name + "/boot_b").substr(0, 16));
  EXPECT_EQ("LINUX-VBMETA-IMG", Get(by_name + "/vbmeta_b").substr(0, 16));

  // Refuse Android repair onto Linux slot
  env.target_slot = "_b";
  env.target_slot_kind = SlotKind::kLinux;
  EXPECT_FALSE(InstallAndroidRepairFromKit(kit, env).ok);

  // Repair Android slot _a (recovery & vbmeta strictly last)
  env.target_slot = "_a";
  env.target_slot_kind = SlotKind::kAndroid;
  const KitInstallResult ar = InstallAndroidRepairFromKit(kit, env);
  ASSERT_TRUE(ar.ok) << ar.error;
  EXPECT_EQ((std::vector<std::string>{ "boot_a", "recovery_a", "vbmeta_a" }), ar.written_partitions);
  EXPECT_EQ("ANDROID-RECOVERY", Get(by_name + "/recovery_a").substr(0, 16));
  EXPECT_EQ("ANDROID-VBMETA!!", Get(by_name + "/vbmeta_a").substr(0, 16));
}

TEST_F(UsbInstallTest, LockedBootloaderRequiresAvbCheckAndTamperStopsBeforeWrite) {
  BuildDualKit(false);
  FieldKit kit;
  std::string err;
  ASSERT_TRUE(LoadFieldKit(kit_dir, &kit, &err)) << err;

  // Locked bootloader without AVB check hook -> refused
  KitInstallEnv env;
  env.by_name_dir = by_name;
  env.target_slot = "_b";
  env.target_slot_kind = SlotKind::kEmpty;
  env.verified_boot_state = "green";
  EXPECT_FALSE(InstallLinuxFromKit(kit, env).ok);

  // Locked bootloader with failing AVB check -> refused
  env.avb_check = [](const std::string&, const std::string&, std::string* e) {
    *e = "bad sig";
    return false;
  };
  EXPECT_FALSE(InstallLinuxFromKit(kit, env).ok);
  EXPECT_EQ(std::string(16, '\0'), Get(by_name + "/boot_b").substr(0, 16));

  // Locked bootloader with passing AVB check -> allowed
  env.avb_check = [](const std::string&, const std::string&, std::string*) { return true; };
  EXPECT_TRUE(InstallLinuxFromKit(kit, env).ok);

  // Tamper one byte in linux/boot.img -> refused before writing
  std::string lb = Get(kit_dir + "/linux/boot.img");
  lb[0] ^= 0x01;
  Put(kit_dir + "/linux/boot.img", lb);
  EXPECT_FALSE(VerifyFieldKit(kit).ok);
  EXPECT_FALSE(InstallLinuxFromKit(kit, env).ok);
}

TEST_F(UsbInstallTest, RejectsForbiddenPartitionBadOrderAndTraversal) {
  EXPECT_FALSE(IsSafeKitRelPath("../evil.img"));
  EXPECT_FALSE(IsSafeKitRelPath("/abs/evil.img"));
  EXPECT_FALSE(IsSafeKitRelPath("a\\b.img"));
  EXPECT_FALSE(IsSafeKitRelPath(".hidden"));
  EXPECT_TRUE(IsSafeKitRelPath("linux/ryu_linux.simg"));

  const std::string bad_sha(64, '0');
  // Forbidden partition (persist)
  Put(kit_dir + "/manifest.json",
      "{\"android\":{\"images\":[{\"bytes\":10,\"file\":\"android/p.img\",\"partition\":\"persist\",\"sha256\":\"" +
          bad_sha + "\"}],\"version\":\"1\"},\"created_utc\":\"2026\",\"format\":\"ryu-field-kit-v1\",\"kit_id\":\"k\"}");
  FieldKit kit;
  std::string err;
  EXPECT_FALSE(LoadFieldKit(kit_dir, &kit, &err));

  // vbmeta before boot (wrong order)
  Put(kit_dir + "/manifest.json",
      "{\"android\":{\"images\":["
      "{\"bytes\":10,\"file\":\"android/v.img\",\"partition\":\"vbmeta\",\"sha256\":\"" + bad_sha + "\"},"
      "{\"bytes\":10,\"file\":\"android/b.img\",\"partition\":\"boot\",\"sha256\":\"" + bad_sha + "\"}"
      "],\"version\":\"1\"},\"created_utc\":\"2026\",\"format\":\"ryu-field-kit-v1\",\"kit_id\":\"k\"}");
  EXPECT_FALSE(LoadFieldKit(kit_dir, &kit, &err));

  // Path traversal in manifest
  Put(kit_dir + "/manifest.json",
      "{\"android\":{\"images\":["
      "{\"bytes\":10,\"file\":\"../outside.img\",\"partition\":\"boot\",\"sha256\":\"" + bad_sha + "\"}"
      "],\"version\":\"1\"},\"created_utc\":\"2026\",\"format\":\"ryu-field-kit-v1\",\"kit_id\":\"k\"}");
  EXPECT_FALSE(LoadFieldKit(kit_dir, &kit, &err));
}

TEST_F(UsbInstallTest, StreamsByteProgressAndReportsPhases) {
  BuildDualKit(true);
  FieldKit kit;
  std::string err;
  ASSERT_TRUE(LoadFieldKit(kit_dir, &kit, &err)) << err;

  bool saw_write = false, saw_verify = false;
  KitInstallEnv env;
  env.by_name_dir = by_name;
  env.target_slot = "_b";
  env.target_slot_kind = SlotKind::kEmpty;
  env.verified_boot_state = "orange";
  env.byte_progress = [&](uint64_t done, uint64_t total, const std::string& phase) {
    EXPECT_LE(done, total);
    if (phase.find("write") != std::string::npos) saw_write = true;
    if (phase.find("verify") != std::string::npos) saw_verify = true;
  };
  const KitInstallResult res = InstallLinuxFromKit(kit, env);
  ASSERT_TRUE(res.ok) << res.error;
  EXPECT_TRUE(saw_write);
  EXPECT_TRUE(saw_verify);
}
