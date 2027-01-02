// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What the buttons of Ryu Recovery do.
#include <android-base/file.h>
#include <android-base/logging.h>
#include <android-base/properties.h>
#include <dirent.h>
#include <fcntl.h>
#include <linux/fs.h>
#include <recovery_ui/device.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mount.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "boot_backup.h"
#include "boot_check.h"
#include "console.h"
#include "hardware.h"
#include "install_policy.h"
#include "preflight.h"
#include "rescue.h"
#include "rescue_bundle.h"
#include "rollback_guard.h"
#include "run_tool.h"
#include "ryu_ui.h"
#include "settings.h"
#include "slots.h"
#include "usb_drive.h"
#include "usb_install.h"

using android::base::GetBoolProperty;
using android::base::GetProperty;
using android::base::SetProperty;

namespace ryu {
namespace {

constexpr const char* kSlotTool = "/system/bin/ryu-slot";
constexpr const char* kLinuxWipe = "/system/bin/kaeru-linux-wipe.sh";
constexpr const char* kByName = "/dev/block/by-name";
constexpr const char* kSigningKey = "/res/ryu/avb.bin";  // the public half, from the build
constexpr const char* kUsbFolder = "/tmp/usb";
constexpr const char* kStagingFolder = "/tmp";
constexpr const char* kPstore = "/sys/fs/pstore";
constexpr const char* kRecoveryLog = "/tmp/recovery.log";
constexpr const char* kCrashOutDir = "/tmp/ryu-crash-logs";

int ActiveSlot() {
  const ToolResult r = RunTool({ kSlotTool, "get-active" }, 15000);
  const std::string slot = r.exit_code == 0 ? r.last_line() : "";
  return slot == "0" ? 0 : slot == "1" ? 1 : -1;
}

// Makes a slot the next one to start, and checks that it is.
bool ActivateSlot(char letter) {
  const int want = letter - 'A';
  if (ActiveSlot() == want) return true;
  RunTool({ kSlotTool, "set-active", std::to_string(want) }, 15000);
  return ActiveSlot() == want;
}

// Reads the name from the Linux filesystem, which is mounted read-only for a moment.
std::string ReadLinuxName() {
  char dir[] = "/tmp/ryu-linux.XXXXXX";
  if (mkdtemp(dir) == nullptr) return "Linux";
  std::string text;
  if (mount("/dev/block/by-name/ryu_linux", dir, "ext4", MS_RDONLY | MS_NOEXEC | MS_NOSUID | MS_NODEV, "noload") == 0) {
    // Not through links: the files on that partition must not lead back into the recovery.
    for (const char* path : { "/usr/lib/os-release", "/etc/os-release" }) {
      android::base::unique_fd fd(open((std::string(dir) + path).c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC));
      char buf[4096];
      const ssize_t n = fd.get() < 0 ? -1 : read(fd.get(), buf, sizeof(buf));
      if (n <= 0) continue;
      text.assign(buf, n);
      break;
    }
    umount2(dir, MNT_DETACH);
  }
  rmdir(dir);
  return LinuxName(text);
}

bool UsbDebuggingOn() { return GetProperty("sys.usb.state", "none").find("adb") != std::string::npos; }

// adbd asks for no key here (stage-ramdisk.sh): this recovery has no screen to accept one.
bool SetUsbDebugging(bool on) {
  const std::string state = on ? "adb" : "none";
  SetProperty("sys.usb.config", state);
  return android::base::WaitForProperty("sys.usb.state", state, std::chrono::seconds(5));
}

// Copies a validated single image to the target partition block device.
bool WriteSingleImage(const std::string& image_path, const std::string& block_path, uint64_t expected_size,
                      std::string* err) {
  if (IsForbiddenDataPath(image_path) || IsForbiddenDataPath(block_path)) {
    if (err != nullptr) *err = "Access to /data is not allowed in Ryu Recovery.";
    return false;
  }
  android::base::unique_fd in(open(image_path.c_str(), O_RDONLY | O_NOFOLLOW | O_CLOEXEC));
  if (in.get() < 0) {
    if (err != nullptr) *err = "Cannot open image file.";
    return false;
  }
  android::base::unique_fd out(open(block_path.c_str(), O_WRONLY | O_CLOEXEC));
  if (out.get() < 0) {
    if (err != nullptr) *err = "Cannot open target partition for writing.";
    return false;
  }
  char buf[65536];
  uint64_t written = 0;
  ssize_t n = 0;
  while ((n = read(in.get(), buf, sizeof(buf))) > 0) {
    size_t off = 0;
    while (off < static_cast<size_t>(n)) {
      const ssize_t w = write(out.get(), buf + off, static_cast<size_t>(n) - off);
      if (w < 0 && errno == EINTR) continue;
      if (w <= 0) {
        if (err != nullptr) *err = "Write failed before finishing.";
        return false;
      }
      off += static_cast<size_t>(w);
    }
    written += static_cast<uint64_t>(n);
  }
  if (n < 0 || written != expected_size || fsync(out.get()) != 0) {
    if (err != nullptr) *err = "Image write did not complete cleanly.";
    return false;
  }

  // Read it back from the storage, not from memory.
  android::base::unique_fd check(open(block_path.c_str(), O_RDONLY | O_CLOEXEC));
  if (check.get() < 0 || lseek(in.get(), 0, SEEK_SET) != 0) {
    if (err != nullptr) *err = "The image was written but could not be read back.";
    return false;
  }
  ioctl(check.get(), BLKFLSBUF, 0);
  char back[sizeof(buf)];
  while ((n = read(in.get(), buf, sizeof(buf))) > 0) {
    if (!android::base::ReadFully(check.get(), back, static_cast<size_t>(n)) ||
        memcmp(buf, back, static_cast<size_t>(n)) != 0) {
      if (err != nullptr) *err = "What was written differs from the image.";
      return false;
    }
  }
  if (n < 0) {
    if (err != nullptr) *err = "The image could not be read again to check it.";
    return false;
  }
  return true;
}

class ScopedWipeFlag {
 public:
  explicit ScopedWipeFlag(RyuRecoveryUI* ui) : ui_(ui) {
    if (ui_ != nullptr) ui_->SetWipeActive(true);
  }
  ~ScopedWipeFlag() {
    if (ui_ != nullptr) ui_->SetWipeActive(false);
  }

 private:
  RyuRecoveryUI* ui_;
};

class RyuDevice : public Device {
 public:
  explicit RyuDevice(RyuRecoveryUI* ui) : Device(ui), ui_(ui) { ui->SetHomeItems(&home_items_); }

  void ResetUI(RecoveryUI* ui) override {
    ui_ = nullptr;  // quiescent mode or no display: a stub without screens
    Device::ResetUI(ui);
  }

  const std::vector<std::string>& GetMenuHeaders() override { return headers_; }
  const std::vector<std::string>& GetMenuItems() override {
    if (shell() != nullptr) return home_items_;
    BuildPlainMenu();
    return plain_items_;
  }
  void GoHome() override {}
  void RemoveMenuItemForAction(BuiltinAction) override {}  // our menus have no such items

  BuiltinAction InvokeMenuItem(size_t position) override {
    if (shell() != nullptr) return Home();
    return position < plain_actions_.size() ? plain_actions_[position]() : NO_ACTION;
  }

  void handleVolumeChanged() override {
    if (Shell* s = shell()) return s->WakeUp(Shell::Wake::kRefresh);
    Device::handleVolumeChanged();
  }

  bool AutoStartAdb() override { return false; }

  bool AllowAbUpdate(std::string* reason) override {
    const std::string running = GetProperty("ro.boot.slot_suffix", "");
    const std::string other = OtherSlot(running);
    const InstallVerdict verdict = CheckAbTarget(ReadSlotKind(other), ReadSlotKind(running));
    if (verdict == InstallVerdict::kAllow) return true;
    *reason = RefusalText(verdict, LinuxNameNow(), other);
    refused_slot_ = other == "_a" ? "Slot A" : other == "_b" ? "Slot B" : "Unknown slot";
    if (ui_ != nullptr) ui_->NoteRefusal(*reason);
    return false;
  }

  std::optional<bool> ConfirmUnverified() override {
    if (CheckUnsigned(GetProperty("ro.boot.verifiedbootstate", "")) == UnsignedVerdict::kRefuse) return false;
    return Confirm("Not signed", UnsignedWarningText(), "Install anyway");
  }

  std::optional<bool> ConfirmWipeData() override {
    if (wipe_confirmed_) {  // the Wipe page already asked
      wipe_confirmed_ = false;
      return true;
    }
    Shell* s = shell();
    if (s == nullptr) return std::nullopt;
    const auto yes = s->Ask<bool>([](Screens& scr, std::function<void(bool)> done) {
      scr.Erase("Erase Android?",
                "All apps, photos, files and settings of Android are erased. Android itself stays and starts as "
                "new.\n\nThis can't be undone.",
                "Android", std::move(done));
    });
    return yes.value_or(false);
  }

  bool PostWipeData() override {
    if (ui_ != nullptr) ui_->NoteDataWiped();
    return true;
  }

 private:
  Shell* shell() const { return ui_ == nullptr ? nullptr : ui_->shell(); }

  PhoneSlots Slots() { return DecideSlots(ReadSlotKind("_a"), ReadSlotKind("_b"), ActiveSlot()); }

  const std::string& LinuxNameNow() {
    if (linux_name_.empty()) linux_name_ = ReadLinuxName();
    return linux_name_;
  }

  void InitUpdateState() {
    if (update_state_ready_) return;
    update_state_ready_ = true;
    update_in_progress_ = GetReason().value_or("") == "update_in_progress";
  }

  // A question with the safe answer when it is interrupted. Works with the text menu too.
  bool Confirm(const std::string& title, const std::string& body, const std::string& yes) {
    if (Shell* s = shell()) {
      return s->Ask<bool>([=](Screens& scr, std::function<void(bool)> done) { scr.Confirm(title, body, yes, std::move(done)); })
          .value_or(false);
    }
    return GetUI()->ShowMenu({ title, body }, { "Cancel", yes }, 0, true,
                             std::bind(&Device::HandleMenuKey, this, std::placeholders::_1, std::placeholders::_2)) == 1;
  }

  bool ConfirmRows(const std::string& title, const std::string& headline, const std::string& body,
                   const std::vector<std::pair<std::string, std::string>>& rows, const std::string& yes,
                   bool warning = false) {
    if (Shell* s = shell()) {
      return s->Ask<bool>([=](Screens& scr, std::function<void(bool)> done) {
                scr.ConfirmRows(title, headline, body, rows, yes, std::move(done), warning);
              })
          .value_or(false);
    }
    return Confirm(title, headline + "\n\n" + body, yes);
  }

  void Say(const std::string& title, const std::string& headline, const std::string& body,
           const std::vector<std::pair<std::string, std::string>>& rows = {}) {
    if (Shell* s = shell()) {
      const bool in_tools = in_tools_;
      return s->Tell([=](Screens& scr, std::function<void()> done) {
        scr.Message(title, headline, body, rows, std::move(done), in_tools ? "OK" : "Back to home");
      });
    }
    GetUI()->Print("%s\n%s\n%s\n", title.c_str(), headline.c_str(), body.c_str());
  }

  void ShowLastResult() {
    InitUpdateState();
    const Work work = ui_->TakeWork();
    update_in_progress_ = UpdateInProgressAfter(update_in_progress_, work);
    const auto result = DescribeResult(work);
    if (!result) return;
    std::vector<std::pair<std::string, std::string>> rows;
    if (!work.refusal.empty()) rows = { { "Would write to", refused_slot_ }, { "Written", "Nothing" } };
    Say(result->title, result->headline,
        work.refusal.empty() ? result->body
                             : "Android updates always go to the slot that is not running.\n\nUpdate Android from the PC instead.",
        rows);
  }

  // Returns the next thing recovery must do. Pages that stay inside Ryu Recovery loop here.
  BuiltinAction Home() {
    ShowLastResult();
    while (true) {
      const PhoneSlots slots = Slots();
      HomeState state;
      state.android = "Android " + GetProperty("ro.kaeru.version", "");
      state.android_slot = slots.android;
      state.linux_slot = slots.linux_slot;
      state.linux_name = slots.linux_slot != 0 ? LinuxNameNow() : "Linux";
      state.usb_debug = UsbDebuggingOn();
      const auto choice =
          shell()->Ask<HomeChoice>([state](Screens& s, std::function<void(HomeChoice)> done) { s.Home(state, std::move(done)); });
      if (!choice) return KEY_INTERRUPTED;
      BuiltinAction action = NO_ACTION;
      switch (*choice) {
        case HomeChoice::kStartAndroid:
          action = StartSlot(slots.android);
          break;
        case HomeChoice::kStartLinux:
          action = StartSlot(slots.linux_slot);
          break;
        case HomeChoice::kInstall:
          return APPLY_UPDATE;
        case HomeChoice::kWipe:
          action = WipePage(slots.linux_slot != 0);
          break;
        case HomeChoice::kRescue:
          RescuePage();
          break;
        case HomeChoice::kTools:
          ToolsPage();
          break;
        case HomeChoice::kAdvanced:
          action = AdvancedPage();
          break;
      }
      if (action != NO_ACTION) return action;
    }
  }

  BuiltinAction StartSlot(char letter) {
    InitUpdateState();
    if (letter == 0) {
      Say("Can't start it", "No slot was found for that system.", "Nothing was changed.");
      return NO_ACTION;
    }
    const bool is_non_ab = GetProperty("ro.boot.slot_suffix", "").empty();
    const bool is_virtual_ab = GetBoolProperty("ro.virtual_ab.enabled", false);
    if (update_in_progress_ && NeedsFailedUpdateConfirm(is_non_ab, is_virtual_ab)) {
      if (!Confirm("Please confirm",
                   "WARNING: Previous installation has failed.\n\n"
                   "Your device may fail to boot if you reboot now.\n\n"
                   "Confirm reboot?",
                   "Reboot system now")) {
        return NO_ACTION;  // leave the original active slot untouched
      }
      if (ui_ != nullptr) ui_->MarkRebootConfirmed();
    }
    if (ActivateSlot(letter)) return REBOOT;
    Say("Can't start it", std::string("Slot ") + letter + " could not be made the active slot.",
        "Nothing else was changed. Try again, or restart the phone from Advanced.");
    return NO_ACTION;
  }

  BuiltinAction WipePage(bool has_linux) {
    const std::string name = LinuxNameNow();
    const auto answer = shell()->Ask<std::optional<WipeTarget>>(
        [=](Screens& s, std::function<void(std::optional<WipeTarget>)> done) { s.Wipe(has_linux, name, std::move(done)); });
    if (!answer) return KEY_INTERRUPTED;
    if (!*answer) return NO_ACTION;
    const WipeTarget target = **answer;
    if (target != WipeTarget::kAndroid && !WipeLinux(name, target == WipeTarget::kBoth)) return NO_ACTION;
    if (target == WipeTarget::kLinux) return NO_ACTION;
    wipe_confirmed_ = true;
    return WIPE_DATA;
  }

  // The script checks everything again itself and makes Android's slot active first.
  bool WipeLinux(const std::string& name, bool android_follows) {
    ScopedWipeFlag wipe_flag(ui_);
    if (Shell* s = shell()) s->ShowProgress({ "Erasing " + name, "", -1, "" });
    const ToolResult r = RunTool({ kLinuxWipe }, 15 * 60 * 1000);
    LOG(INFO) << "Linux wipe: exit " << r.exit_code << "\n" << r.output;
    linux_name_.clear();
    if (r.exit_code == 0) {
      // Say it now even if Android follows: the sentence may be "old data may still be readable".
      if (!android_follows || r.last_line() != "Linux was erased.") Say("Wipe", r.last_line(), "");
      return true;
    }
    Say(r.exit_code == 2 ? "Nothing was erased" : "Not fully erased", r.last_line(),
        android_follows ? "Android was not touched." : "");
    return false;
  }

  void RescuePage() {
    size_t last = 0;
    while (true) {
      const RescueReport report = InspectRescueState("", kRecoveryLog);
      std::vector<std::string> items = { "KernelSU safe mode", "Collect crash logs", "Export rescue bundle to USB" };
      std::vector<std::string> files;
      for (const std::string& f : report.crash_files) {
        files.push_back(f);
        items.push_back(android::base::Basename(f));
      }
      if (report.recovery_log_present) {
        files.push_back(kRecoveryLog);
        items.push_back(android::base::Basename(kRecoveryLog));
      }
      const int i = Pick("Rescue", report.headline + "\n\n" + report.details, items, last);
      if (i < 0) return;
      last = static_cast<size_t>(i);
      if (i == 0) {
        ShowText("KernelSU safe mode", KernelSuSafeModeGuide());
      } else if (i == 1) {
        const CrashCollection c = CollectCrashLogs(kPstore, kRecoveryLog, kCrashOutDir);
        if (c.ok) {
          Say("Crash logs collected",
              std::to_string(c.crash_count) + " crash log" + (c.crash_count == 1 ? "" : "s") + " saved",
              "Saved to " + c.out_dir + " (until restart). Connect a USB drive and use Tools -> Save logs to copy "
              "them off the phone.");
        } else {
          Say("Crash logs", "Nothing collected", c.error);
        }
      } else if (i == 2) {
        ExportRescueBundlePage();
      } else {
        const size_t fi = static_cast<size_t>(i - 3);
        if (fi < files.size()) GetUI()->ShowFile(files[fi]);
      }
    }
  }

  // -1: back, or interrupted.
  int Pick(const std::string& title, const std::string& body, const std::vector<std::string>& items, size_t selected = 0) {
    return shell()
        ->Ask<int>([=](Screens& s, std::function<void(int)> done) { s.List(title, body, items, selected, std::move(done)); })
        .value_or(-1);
  }
  void ShowText(const std::string& title, const std::string& text) {
    shell()->Tell([=](Screens& s, std::function<void()> done) { s.Text(title, text, std::move(done)); });
  }

  void ExportRescueBundlePage() {
    UsbDrive usb(kUsbFolder, true);
    if (!HaveDrive(usb, "Export rescue bundle")) return;
    const std::string base = usb.folder() + "/KaeruOS";
    mkdir(base.c_str(), 0700);
    std::string out_dir;
    for (int i = 1; i <= 99; ++i) {
      char name[64];
      snprintf(name, sizeof(name), "rescue-%02d", i);
      const std::string candidate = base + "/" + name;
      struct stat st = {};
      if (lstat(candidate.c_str(), &st) != 0) {
        out_dir = candidate;
        break;
      }
    }
    if (out_dir.empty()) {
      return Say("Rescue bundle", "No free folder name", "Remove old rescue-* folders under KaeruOS/.");
    }
    shell()->ShowProgress({ "Exporting", "Verified rescue bundle", -1, "" });
    const PhoneSlots slots = Slots();
    std::string slots_txt = "Slot A: " + SlotName('A') + "\nSlot B: " + SlotName('B') +
                            "\nActive: " + std::to_string(ActiveSlot()) +
                            "\nAndroid slot: " + (slots.android ? std::string(1, slots.android) : "none") +
                            "\nLinux slot: " + (slots.linux_slot ? std::string(1, slots.linux_slot) : "none") + "\n";
    const auto [w, h] = shell()->panel();
    const std::string hw_txt = DescribeHardware({ ui_->battery(), ui_->charging(), w, h });
    std::string boot_txt;
    for (const char* suf : { "_a", "_b" }) {
      const BootCheck c = CheckBootParts(kByName, suf, kSigningKey);
      boot_txt += "=== Slot " + std::string(suf) + " (" + (c.good() ? "GENUINE" : c.checks_off ? "CHECKS_OFF" : "DIFF") + ") ===\n";
      for (const BootCheck::Part& p : c.parts) boot_txt += "  " + p.name + ": " + StateText(p.state) + "\n";
    }
    RescueBundleOptions opts;
    opts.out_dir = out_dir;
    opts.slots_report = slots_txt;
    opts.hardware_report = hw_txt;
    opts.boot_check_report = boot_txt;
    opts.pstore_dir = kPstore;
    opts.last_kmsg_path = "/proc/last_kmsg";
    opts.recovery_log_path = kRecoveryLog;
    const RescueBundleResult br = ExportRescueBundle(opts);
    const bool released = usb.Release();
    if (!br.ok || !released) {
      return Say("Rescue bundle", "Export failed", br.ok ? "USB drive did not sync cleanly." : br.error);
    }
    Say("Rescue bundle saved", std::to_string(br.file_count) + " files with SHA-256 manifest",
        "Saved to " + out_dir.substr(usb.folder().size() + 1) + " (" + std::to_string(br.crash_logs_copied) +
        " crash log(s)). You can remove the drive.");
  }

  void ToolsPage() {
    in_tools_ = true;
    for (int last = 0;;) {
      last = Pick("Tools", "Choose a tool group.",
                  { "Install & Flash", "Backups & Verify", "Files & USB", "System & Settings" }, last);
      switch (last) {
        case 0: ToolsInstallMenu(); break;
        case 1: ToolsBackupsMenu(); break;
        case 2: ToolsFilesMenu(); break;
        case 3: ToolsSystemMenu(); break;
        default: in_tools_ = false; return;
      }
    }
  }

  void ToolsInstallMenu() {
    for (int last = 0;;) {
      last = Pick("Install & Flash", "",
                  { "Install from USB (Field Kit)", "Flash single image", "In-place update check" }, last);
      switch (last) {
        case 0: FieldKitPage(); break;
        case 1: FlashSingleImagePage(); break;
        case 2: InPlaceUpdatePage(); break;
        default: return;
      }
    }
  }

  void ToolsBackupsMenu() {
    for (int last = 0;;) {
      last = Pick("Backups & Verify", "",
                  { "Backup boot partitions", "Verify boot backup", "Compare boot backups", "Check boot partitions" },
                  last);
      switch (last) {
        case 0: BackupBootPage(); break;
        case 1: VerifyBackupPage(); break;
        case 2: CompareBackupsPage(); break;
        case 3: BootCheckPage(); break;
        default: return;
      }
    }
  }

  void ToolsFilesMenu() {
    for (int last = 0;;) {
      last = Pick("Files & USB", "",
                  { "Browse files (USB / /tmp)", "Checksums", "Save logs to a USB drive", "Eject the USB drive" },
                  last);
      switch (last) {
        case 0: BrowseFilesPage(); break;
        case 1: ChecksumPage(); break;
        case 2: SaveLogsPage(); break;
        case 3: EjectPage(); break;
        default: return;
      }
    }
  }

  void ToolsSystemMenu() {
    for (int last = 0;;) {
      last = Pick("System & Settings", "", { "Hardware", "Terminal", "Appearance & accessibility" }, last);
      switch (last) {
        case 0: HardwarePage(); break;
        case 1: TerminalPage(); break;
        case 2: AppearancePage(); break;
        default: return;
      }
    }
  }

  static std::string WithWarnings(std::string text, const PreflightReport& report) {
    for (const std::string& w : report.warnings) text += "\n\n" + w;
    return text;
  }

  void FieldKitPage() {
    UsbDrive usb(kUsbFolder, false);
    if (!HaveDrive(usb, "Field Kit")) return;
    const std::vector<std::string> kits = DiscoverFieldKits(usb.folder());
    if (kits.empty()) {
      return Say("Field Kit", "No Field Kits found", "Place kits under KaeruOS/field-kit[-label]/ with manifest.json.");
    }
    std::vector<std::string> labels;
    for (const std::string& k : kits) labels.push_back(android::base::Basename(k));
    const int pick = Pick("Install from USB (Field Kit)", "Read-only USB. Every SHA-256 is checked before any write.", labels);
    if (pick < 0) return;

    FieldKit kit;
    std::string err;
    if (!LoadFieldKit(kits[static_cast<size_t>(pick)], &kit, &err)) {
      return Say("Field Kit refused", "Invalid manifest.json", err);
    }
    shell()->ShowProgress({ "Verifying", kit.kit_id, -1, "" });
    const VerifyKitResult vr = VerifyFieldKit(kit, [&](const std::string& file, size_t idx, size_t total) {
      shell()->ShowProgress({ "Verifying", file, total > 0 ? static_cast<float>(idx) / total : -1.0f, "" });
    });
    if (!vr.ok) {
      return Say("Field Kit refused", "Verification failed", vr.error);
    }

    std::vector<std::string> actions;
    std::vector<int> codes;
    if (kit.has_linux) {
      actions.push_back("Install Linux (" + kit.linux_payload.distro + ")");
      codes.push_back(0);
    }
    if (kit.has_android && !kit.android_payload.images.empty()) {
      actions.push_back("Repair Android boot images");
      codes.push_back(1);
    }
    if (kit.has_android && kit.android_payload.has_ota_zip) {
      actions.push_back("Verify Android OTA zip for APPLY_UPDATE");
      codes.push_back(2);
    }
    const int act = Pick("Field Kit: " + kit.kit_id,
                         std::to_string(vr.files_checked) + " files verified (SHA-256 OK).",
                         actions);
    if (act < 0) return;
    const int code = codes[static_cast<size_t>(act)];
    if (code == 2) {
      std::string zip_path;
      if (!VerifyUsbOtaZip(kit, &zip_path, &err)) {
        return Say("OTA zip refused", "Verification failed", err);
      }
      return Say("OTA zip verified", "Ready for Install -> USB storage",
                 "Verified SHA-256 for:\n" + zip_path +
                 "\n\nGo to Home -> Install -> USB storage (APPLY_UPDATE) to install the full Android OTA zip.");
    }

    const SlotKind kind_a = ReadSlotKind("_a");
    const SlotKind kind_b = ReadSlotKind("_b");
    const std::string linux_name = LinuxNameNow();
    const int s = Pick("Target slot", "Choose the exact target slot. Never flashes the wrong OS slot.",
                       { FormatSlotLabel("_a", kind_a, linux_name), FormatSlotLabel("_b", kind_b, linux_name) });
    if (s < 0) return;
    const std::string slot = s == 0 ? "_a" : "_b";
    const SlotKind kind = s == 0 ? kind_a : kind_b;
    const std::string vb = GetProperty("ro.boot.verifiedbootstate", "");
    PreflightInput pf;
    pf.mode = code == 0 ? PreflightMode::kUsbFieldKitLinux : PreflightMode::kUsbFieldKitAndroidRepair;
    pf.target_slot = slot;
    pf.target_slot_kind = kind;
    pf.running_slot = GetProperty("ro.boot.slot_suffix", "");
    pf.linux_name = linux_name;
    pf.verified_boot_state = vb;
    pf.battery_percent = ui_->battery();
    pf.hashes_verified = true;
    pf.avb_verified = vb == "orange";
    pf.label = kit.kit_id;
    if (code == 0) {
      pf.partitions.push_back("ryu_linux");
      for (const KitImage& img : kit.linux_payload.images) pf.partitions.push_back(img.partition);
    } else {
      for (const KitImage& img : kit.android_payload.images) pf.partitions.push_back(img.partition);
    }
    {
      const auto& imgs = code == 0 ? kit.linux_payload.images : kit.android_payload.images;
      VbmetaHeaderInfo cand_hdr, inst_hdr, other_hdr;
      std::string rb_err, dev_path, cand_path;
      for (const KitImage& img : imgs) {
        if (img.partition != "vbmeta") continue;
        if (ResolveSafeBrowsePath(kit.dir, img.file, &cand_path, &rb_err) &&
            ReadVbmetaHeaderFromFile(cand_path, &cand_hdr, &rb_err)) {
          pf.candidate_vbmeta_rb = cand_hdr.rollback_index;
        }
      }
      if (ResolvePartitionPath(std::string(kByName) + "/vbmeta" + slot, "vbmeta" + slot, "/sys/class/block",
                               &dev_path, &rb_err) &&
          ReadVbmetaHeaderFromFile(dev_path, &inst_hdr, &rb_err)) {
        pf.installed_vbmeta_rb = inst_hdr.rollback_index;
      }
      const std::string other = slot == "_a" ? "_b" : "_a";
      if (ResolvePartitionPath(std::string(kByName) + "/vbmeta" + other, "vbmeta" + other, "/sys/class/block",
                               &dev_path, &rb_err) &&
          ReadVbmetaHeaderFromFile(dev_path, &other_hdr, &rb_err)) {
        pf.other_slot_rb = other_hdr.rollback_index;
      }
    }
    const PreflightReport pfr = RunPreflight(pf);
    if (!pfr.ok()) {
      return Say("Preflight refused", "Stopped before writing", pfr.warning, pfr.rows);
    }
    const bool confirmed = ConfirmRows(
        code == 0 ? "Confirm Linux install" : "Confirm Android repair",
        pfr.headline,
        WithWarnings(
            code == 0 ? "Writes ryu_linux (sparse stream) and Linux boot images (vbmeta last) with read-back verification."
                      : "Writes allowlisted Android repair images (recovery & vbmeta last) with read-back verification.",
            pfr),
        pfr.rows, code == 0 ? "Install Linux" : "Repair Android", true);
    if (!confirmed) return;

    // As for erasing Linux: if this is interrupted, the phone must still start Android.
    const char target = slot == "_a" ? 'A' : 'B', other = slot == "_a" ? 'B' : 'A';
    bool restore_active = false;
    if (code == 0 && (s == 0 ? kind_b : kind_a) == SlotKind::kAndroid && ActiveSlot() != other - 'A') {
      restore_active = ActiveSlot() == target - 'A';
      if (!ActivateSlot(other)) {
        return Say("Field Kit refused", "Android could not be made the active slot", "Nothing was changed.");
      }
    }

    KitInstallEnv env;
    env.by_name_dir = kByName;
    env.sys_block_dir = "/sys/class/block";
    env.target_slot = slot;
    env.target_slot_kind = kind;
    env.verified_boot_state = vb;
    env.avb_key_path = kSigningKey;
    env.verify_readback = true;
    env.check_rollback = true;
    env.installed_vbmeta_rb = pf.installed_vbmeta_rb;
    env.other_slot_rb = pf.other_slot_rb;
    std::string shown;
    env.byte_progress = [&](uint64_t done, uint64_t total, const std::string& phase) {
      const float frac = total > 0 ? static_cast<float>(done) / static_cast<float>(total) : -1.0f;
      // Called for every 64 KiB of many gigabytes: draw only what can be seen.
      const std::string now = phase + std::to_string(static_cast<int>(frac * 200));
      if (now == shown) return;
      shown = now;
      shell()->ShowProgress({ code == 0 ? "Installing Linux" : "Repairing Android", phase, frac, "" });
    };
    const KitInstallResult ir =
        (code == 0 ? InstallLinuxFromKit : InstallAndroidRepairFromKit)(kit, env, nullptr);
    if (!ir.ok && !ir.started_writing) {
      if (restore_active) ActivateSlot(target);
      return Say("Field Kit refused", "Nothing was written", ir.error);
    }
    if (!ir.ok) {
      std::string wrote;
      for (const std::string& p : ir.written_partitions) wrote += (wrote.empty() ? "" : ", ") + p;
      return Say("Field Kit failed",
                 code == 0 ? "Linux may not start until this is repeated" : "Android may not start until this is repeated",
                 ir.error + "\n\nFinished before that: " + (wrote.empty() ? "nothing" : wrote) + ".");
    }
    if (restore_active && !ActivateSlot(target)) {
      return Say("Field Kit complete", "Linux was installed, but Android starts next",
                 "Slot " + std::string(1, target) + " could not be made active again. Choose Linux on the start page.");
    }
    Say("Field Kit complete", std::to_string(ir.written_partitions.size()) + " partitions verified",
        "All flashed images passed read-back verification.");
  }

  void CompareBackupsPage() {
    UsbDrive usb(kUsbFolder, false);
    if (!HaveDrive(usb, "Compare boot backups")) return;
    std::string err;
    std::vector<BrowseEntry> folders = BrowseFolder(usb.folder(), "KaeruOS", &err);
    std::vector<std::string> names, rels;
    for (const BrowseEntry& e : folders) {
      if (e.is_dir && e.name.rfind("boot-backup", 0) == 0) {
        names.push_back(e.name);
        rels.push_back(e.rel_path);
      }
    }
    if (names.size() < 2) {
      return Say("Compare boot backups", "Need 2 backups", "Create at least two backups under KaeruOS/boot-backup-*.");
    }
    const int i1 = Pick("Baseline backup", "Select the older/reference backup.", names);
    if (i1 < 0) return;
    const int i2 = Pick("Current backup", "Select the newer backup to compare.", names);
    if (i2 < 0) return;
    std::string d1, d2;
    if (!ResolveSafeBrowsePath(usb.folder(), rels[static_cast<size_t>(i1)], &d1, &err) ||
        !ResolveSafeBrowsePath(usb.folder(), rels[static_cast<size_t>(i2)], &d2, &err)) {
      return Say("Compare boot backups", "Refused", err);
    }
    const VerifyBackupResult v1 = VerifyBackupManifest(d1);
    const VerifyBackupResult v2 = VerifyBackupManifest(d2);
    if (!v1.ok || !v2.ok) {
      return Say("Compare boot backups", "Manifest check failed", !v1.ok ? v1.error : v2.error);
    }
    const BackupCompareResult diff = CompareBackupManifests(v1.manifest, v2.manifest);
    std::string text = "Baseline: " + names[static_cast<size_t>(i1)] + "\nCurrent:  " + names[static_cast<size_t>(i2)] +
                       "\nResult:   " + (diff.identical ? "IDENTICAL" : diff.summary) + "\n\n";
    for (const BackupDiffEntry& e : diff.entries) {
      text += e.name + ": " + BackupDiffKindLabel(e.kind) + "\n";
    }
    ShowText("Backup comparison", text);
  }

  void BackupBootPage() {
    const SlotKind kind_a = ReadSlotKind("_a");
    const SlotKind kind_b = ReadSlotKind("_b");
    const std::string linux_name = LinuxNameNow();
    const int s = Pick("Backup boot partitions",
                       "Exports boot, init_boot, vendor_boot, dtbo, and recovery with SHA-256 manifest.json to a USB "
                       "drive. persist, modem, firmware, and ryu_linux are never read here.",
                       { FormatSlotLabel("_a", kind_a, linux_name), FormatSlotLabel("_b", kind_b, linux_name) });
    if (s < 0) return;
    const std::string slot = s == 0 ? "_a" : "_b";
    UsbDrive usb(kUsbFolder, true);
    if (!HaveDrive(usb, "Backup boot partitions")) return;

    const std::string base_dir = usb.folder() + "/KaeruOS";
    mkdir(base_dir.c_str(), 0700);
    std::string backup_dir;
    for (int i = 1; i <= 99; ++i) {
      char name[64];
      snprintf(name, sizeof(name), "boot-backup%s-%02d", slot.c_str(), i);
      const std::string candidate = base_dir + "/" + name;
      struct stat st = {};
      if (lstat(candidate.c_str(), &st) != 0) {
        backup_dir = candidate;
        break;
      }
    }
    if (backup_dir.empty()) {
      return Say("Backup failed", "No free backup folder name", "Remove old backups under KaeruOS/ and try again.");
    }
    shell()->ShowProgress({ "Backing up", "Slot " + std::string(slot == "_a" ? "A" : "B") + " boot images", -1, "" });
    BackupOptions opts;
    opts.by_name_dir = kByName;
    opts.backup_dir = backup_dir;
    opts.slot = slot;
    opts.verify_readback = true;
    const BackupResult r = ExportBootBackup(opts);
    const bool released = usb.Release();
    if (!r.ok || !released) {
      return Say("Backup failed", "Backup did not finish cleanly",
                 r.ok ? "The USB drive did not sync cleanly." : r.error);
    }
    Say("Backup verified", std::to_string(r.manifest.partitions.size()) + " partitions saved",
        "Saved to " + backup_dir.substr(usb.folder().size() + 1) + " with SHA-256 manifest.json.\n"
        "Every file passed read-back verification.");
  }

  void VerifyBackupPage() {
    UsbDrive usb(kUsbFolder, false);
    if (!HaveDrive(usb, "Verify boot backup")) return;
    std::string err;
    std::vector<BrowseEntry> folders = BrowseFolder(usb.folder(), "KaeruOS", &err);
    std::vector<std::string> names;
    std::vector<std::string> rels;
    for (const BrowseEntry& e : folders) {
      if (e.is_dir && e.name.rfind("boot-backup", 0) == 0) {
        names.push_back(e.name);
        rels.push_back(e.rel_path);
      }
    }
    if (names.empty()) {
      return Say("Verify boot backup", "No backups found", "Expected folders under KaeruOS/boot-backup-*.");
    }
    const int pick = Pick("Verify boot backup", "Select a backup folder to re-hash against manifest.json.", names);
    if (pick < 0) return;
    std::string full_dir;
    if (!ResolveSafeBrowsePath(usb.folder(), rels[static_cast<size_t>(pick)], &full_dir, &err)) {
      return Say("Verify boot backup", "Refused", err);
    }
    shell()->ShowProgress({ "Verifying", names[static_cast<size_t>(pick)], -1, "" });
    const VerifyBackupResult vr = VerifyBackupManifest(full_dir);
    if (vr.ok) {
      Say("Backup OK", std::to_string(vr.verified.size()) + " files verified",
          "All SHA-256 checksums match manifest.json.");
    } else {
      Say("Backup invalid", "Verification failed",
          vr.error + (vr.failed.empty() ? "" : "\nFailed: " + vr.failed.front()));
    }
  }

  void AppearancePage() {
    RecoverySettings settings = LoadSettings();
    for (int last = 0;;) {
      const std::vector<std::string> items = {
        std::string("Font scale: ") + FontScaleLabel(settings.font_scale),
        "Brightness: " + std::to_string(settings.brightness_pct) + "% (+15%)",
        "Brightness: " + std::to_string(settings.brightness_pct) + "% (-15%)",
        std::string("High contrast: ") + (settings.high_contrast ? "On" : "Off"),
        "Reset defaults",
      };
      last = Pick("Appearance & accessibility",
                  "Saved in /tmp only (resets on reboot).",
                  items, last);
      switch (last) {
        case 0: settings.font_scale = NextFontScale(settings.font_scale); break;
        case 1: settings.brightness_pct = ClampBrightnessPct(settings.brightness_pct + 15); break;
        case 2: settings.brightness_pct = ClampBrightnessPct(settings.brightness_pct - 15); break;
        case 3: settings.high_contrast = !settings.high_contrast; break;
        case 4: settings = RecoverySettings{}; break;
        default: return;
      }
      SaveSettings(settings);
      if (ui_ != nullptr) ui_->ApplyAppearance(settings);
    }
  }

  void BrowseFilesPage() {
    const int src = Pick("Browse files", "Read-only USB or /tmp staging. /data is never touched.",
                         { "USB drive (FAT32 / exFAT, read-only)", "Staging folder (/tmp)" });
    if (src < 0) return;
    std::unique_ptr<UsbDrive> usb;
    std::string root = kStagingFolder;
    if (src == 0) {
      usb = std::make_unique<UsbDrive>(kUsbFolder, false);
      if (!HaveDrive(*usb, "Browse files")) return;
      root = usb->folder();
    }
    std::string rel;
    while (true) {
      std::string err;
      std::vector<BrowseEntry> entries = BrowseFolder(root, rel, &err);
      constexpr size_t kMost = 300;
      const bool cut = entries.size() > kMost;
      if (cut) entries.resize(kMost);
      std::vector<std::string> names;
      for (const BrowseEntry& e : entries) {
        names.push_back(e.is_dir ? (e.name + "/") : (e.name + "  (" + FormatByteSize(e.size) + ")"));
      }
      const std::string where = rel.empty() ? root : (root + "/" + rel);
      const std::string body = entries.empty() ? (err.empty() ? "This folder is empty." : err)
                                               : (where + (cut ? "\nOnly the first 300 are shown." : ""));
      const int i = Pick("Browse files", body, names);
      if (i < 0) {
        if (rel.empty()) return;
        const size_t slash = rel.rfind('/');
        rel = slash == std::string::npos ? "" : rel.substr(0, slash);
        continue;
      }
      if (entries[i].is_dir) {
        rel = entries[i].rel_path;
        continue;
      }
      std::string full;
      if (!ResolveSafeBrowsePath(root, entries[i].rel_path, &full, &err)) {
        Say("Browse files", "Refused", err);
        continue;
      }
      shell()->ShowProgress({ "Calculating", entries[i].name, -1, "" });
      uint64_t size = 0;
      const std::string sha = ComputeFileSha256(full, &size);
      const std::string info = "File: " + entries[i].name + "\nPath: " + full + "\nSize: " + FormatByteSize(size) +
                               " (" + std::to_string(size) + " bytes)\n\nSHA-256:\n" +
                               (sha.empty() ? "could not be read" : sha);
      ShowText("File checksum", info);
    }
  }

  void FlashSingleImagePage() {
    if (CheckUnsigned(GetProperty("ro.boot.verifiedbootstate", "")) == UnsignedVerdict::kRefuse) {
      return Say("Flash single image", "Only on an unlocked phone",
                 "Single-image flashing is blocked while the bootloader is locked.");
    }
    const auto& allowed = AllowedSingleImagePartitions();
    const int p = Pick("Flash single image",
                       "Only boot, init_boot, vendor_boot, dtbo, and recovery are allowed.\n"
                       "persist, modem, firmware, and ryu_linux are permanently blocked.",
                       allowed);
    if (p < 0) return;
    const std::string part = allowed[static_cast<size_t>(p)];

    const SlotKind kind_a = ReadSlotKind("_a");
    const SlotKind kind_b = ReadSlotKind("_b");
    const std::string linux_name = LinuxNameNow();
    const int s = Pick("Target slot",
                       "Choose which slot receives " + part + ". The slot is always named explicitly.",
                       { FormatSlotLabel("_a", kind_a, linux_name), FormatSlotLabel("_b", kind_b, linux_name) });
    if (s < 0) return;
    const std::string slot = s == 0 ? "_a" : "_b";
    const SlotKind target_kind = s == 0 ? kind_a : kind_b;

    std::string file_name;
    const int src = Pick("Image source", "Select where the " + part + ".img file is located.",
                         { "USB drive (FAT32 / exFAT, read-only)", "Staging folder (/tmp)" });
    if (src < 0) return;
    std::unique_ptr<UsbDrive> usb;
    std::string root = kStagingFolder;
    if (src == 0) {
      usb = std::make_unique<UsbDrive>(kUsbFolder, false);
      if (!HaveDrive(*usb, "Flash single image")) return;
      root = usb->folder();
    }
    std::string rel, image_path;
    while (image_path.empty()) {
      std::string err;
      std::vector<BrowseEntry> entries = BrowseFolder(root, rel, &err);
      std::vector<std::string> names;
      for (const BrowseEntry& e : entries) {
        names.push_back(e.is_dir ? (e.name + "/") : (e.name + "  (" + FormatByteSize(e.size) + ")"));
      }
      const int i = Pick("Choose image", rel.empty() ? root : (root + "/" + rel), names);
      if (i < 0) {
        if (rel.empty()) return;
        const size_t slash = rel.rfind('/');
        rel = slash == std::string::npos ? "" : rel.substr(0, slash);
        continue;
      }
      if (entries[i].is_dir) {
        rel = entries[i].rel_path;
        continue;
      }
      if (!ResolveSafeBrowsePath(root, entries[i].rel_path, &image_path, &err)) {
        Say("Flash single image", "Refused", err);
        return;
      }
      file_name = entries[i].name;
    }

    std::string block_path, probe_err;
    ImageProbe probe;
    if (!ResolvePartitionPath(std::string(kByName) + "/" + part + slot, part + slot, "/sys/class/block", &block_path,
                              &probe_err)) {
      return Say("Flash refused", "Nothing was written", probe_err);
    }
    if (!ProbeImageFile(image_path, block_path, &probe, &probe_err)) {
      return Say("Flash refused", "Cannot verify image", probe_err);
    }
    const SingleImageCheck check = CheckSingleImage(part, slot, target_kind, probe, linux_name);
    if (!check.ok()) {
      return Say("Flash refused", "Nothing was written", check.reason,
                 { { "Partition", part }, { "Target slot", FormatSlotLabel(slot, target_kind, linux_name) } });
    }
    PreflightInput pf;
    pf.mode = PreflightMode::kSingleImage;
    pf.target_slot = slot;
    pf.target_slot_kind = target_kind;
    pf.running_slot = GetProperty("ro.boot.slot_suffix", "");
    pf.linux_name = linux_name;
    pf.verified_boot_state = GetProperty("ro.boot.verifiedbootstate", "");
    pf.battery_percent = ui_->battery();
    pf.bounds_ok = probe.image_size > 0 && probe.image_size <= probe.partition_size;
    pf.avb_verified = check.ok();
    pf.partitions = { part };
    pf.label = file_name;
    const PreflightReport pfr = RunPreflight(pf);
    if (!pfr.ok()) {
      return Say("Preflight refused", "Nothing was written", pfr.warning, pfr.rows);
    }
    std::vector<std::pair<std::string, std::string>> rows = pfr.rows;
    rows.emplace_back("Image / Part", FormatByteSize(probe.image_size) + " / " + FormatByteSize(probe.partition_size));
    const bool confirmed = ConfirmRows(
        "Confirm flash", pfr.headline,
        WithWarnings("This overwrites " + part + slot + " on " + FormatSlotLabel(slot, target_kind, linux_name) + ".", pfr),
        rows, "Flash " + part + slot, true);
    if (!confirmed) return;

    shell()->ShowProgress({ "Flashing", part + slot, -1, "" });
    std::string write_err;
    if (!WriteSingleImage(image_path, block_path, probe.image_size, &write_err)) {
      return Say("Flash failed", part + slot + " may be incomplete", write_err);
    }
    Say("Image flashed", part + slot + " was written and read back",
        "Check boot partitions in Tools before restarting.",
        { { "Partition", part + slot }, { "Target slot", FormatSlotLabel(slot, target_kind, linux_name) } });
  }

  void InPlaceUpdatePage() {
    const SlotKind kind_a = ReadSlotKind("_a");
    const SlotKind kind_b = ReadSlotKind("_b");
    const std::string linux_name = LinuxNameNow();
    const int s = Pick("In-place update check",
                       "Checks whether the Android slot could be updated in place. It installs nothing.",
                       { FormatSlotLabel("_a", kind_a, linux_name), FormatSlotLabel("_b", kind_b, linux_name) });
    if (s < 0) return;
    const std::string slot = s == 0 ? "_a" : "_b";
    const SlotKind target_kind = s == 0 ? kind_a : kind_b;
    const std::vector<std::string> plan =
        OrderInPlacePartitions({ "boot", "init_boot", "vendor_boot", "dtbo", "system", "recovery", "vbmeta" });
    const InPlaceUpdateCheck check = CheckInPlaceUpdate(slot, target_kind, ui_->battery(), plan, linux_name);
    PreflightInput pf;
    pf.mode = PreflightMode::kInPlaceAndroid;
    pf.target_slot = slot;
    pf.target_slot_kind = target_kind;
    pf.running_slot = GetProperty("ro.boot.slot_suffix", "");
    pf.linux_name = linux_name;
    pf.verified_boot_state = GetProperty("ro.boot.verifiedbootstate", "");
    pf.battery_percent = ui_->battery();
    pf.avb_verified = check.ok();
    pf.partitions = plan;
    const PreflightReport pfr = RunPreflight(pf);
    if (!check.ok() || !pfr.ok()) {
      return Say("In-place update check", "An in-place update would be refused",
                 !check.ok() ? check.reason : pfr.warning, pfr.rows);
    }
    // Only the checks exist so far; nothing here may sound as if an update had started.
    Say("In-place update check", pfr.headline, "This page only checks. Nothing was changed.", pfr.rows);
  }

  void HardwarePage() {
    const auto [w, h] = shell()->panel();
    ShowText("Hardware", DescribeHardware({ ui_->battery(), ui_->charging(), w, h }));
  }

  std::string SlotName(char letter) {
    const SlotKind kind = ReadSlotKind(letter == 'A' ? "_a" : "_b");
    const std::string what = kind == SlotKind::kAndroid ? "Android"
                             : kind == SlotKind::kLinux ? LinuxNameNow()
                             : kind == SlotKind::kEmpty ? "empty"
                                                        : "unknown";
    return std::string("Slot ") + letter + ": " + what;
  }

  void BootCheckPage() {
    const int i = Pick("Check boot partitions",
                       "Compares the parts that start the phone with the signature of this ROM. Apps, files and the "
                       "rest of the system are not checked.",
                       { SlotName('A'), SlotName('B') });
    if (i < 0) return;
    const char letter = i == 0 ? 'A' : 'B';
    shell()->ShowProgress({ "Checking", std::string("Slot ") + letter, -1, "" });
    const BootCheck c = CheckBootParts(kByName, i == 0 ? "_a" : "_b", kSigningKey);
    std::vector<std::pair<std::string, std::string>> rows;
    for (const BootCheck::Part& p : c.parts) {
      rows.emplace_back(p.name, StateText(p.state));
      LOG(INFO) << "Boot check, slot " << letter << ": " << p.name << ": " << StateText(p.state);
    }
    Say(std::string("Slot ") + letter,
        c.good() ? "Everything is genuine" : c.checks_off ? "Checks are switched off" : "Something is different",
        c.good() ? "Signed by this ROM's maker and not changed since."
        : c.checks_off
            ? "The signature tells the phone to start without checking the system."
            : "If you did not change it yourself (another kernel, root, another ROM), install the ROM again.",
        rows);
  }

  // Says why there is no drive. true: it can be used.
  bool HaveDrive(const UsbDrive& usb, const std::string& title) {
    if (usb.state() == UsbDrive::State::kMounted) return true;
    if (usb.state() == UsbDrive::State::kNone) {
      Say(title, "No USB drive found", "Connect a USB stick to the phone and try again. It can take a few seconds.");
    } else {
      Say(title, "The USB drive can't be read", "It must be formatted as FAT32 or exFAT. Nothing was changed on it.");
    }
    return false;
  }

  void ChecksumPage() {
    const int i = Pick("Checksums", "SHA-256, to compare with the PC or a download page.",
                       { "Boot partitions, slot A", "Boot partitions, slot B", "A file on USB or /tmp" });
    if (i < 0) return;
    if (i == 2) return BrowseFilesPage();
    const std::string suffix = i == 0 ? "_a" : "_b";
    std::string text;
    for (const char* part : { "boot", "init_boot", "vendor_boot", "dtbo", "pvmfw", "recovery", "vbmeta", "vbmeta_system",
                              "vbmeta_vendor" }) {
      shell()->ShowProgress({ "Calculating", part + suffix, -1, "" });
      const std::string hash = ComputeFileSha256(std::string(kByName) + "/" + part + suffix);
      text += part + suffix + "\n" + (hash.empty() ? Sha256(std::string(kByName) + "/" + part + suffix) : hash) + "\n\n";
    }
    ShowText("Checksums", text);
  }

  static std::string Sha256(const std::string& path) {
    const ToolResult r = RunTool({ "/system/bin/sha256sum", path }, 60 * 60 * 1000);
    const size_t end = r.output.find(' ');
    return r.exit_code == 0 && end == 64 ? r.output.substr(0, 64) : "could not be read";
  }

  void SaveLogsPage() {
    std::string saved;
    bool released;
    {
      UsbDrive usb(kUsbFolder, true);
      if (!HaveDrive(usb, "Save logs")) return;
      shell()->ShowProgress({ "Saving", "Logs to the USB drive", -1, "" });
      saved = SaveLogs(usb.folder(), { kPstore, kRecoveryLog },
                       { { "kernel.txt", RunTool({ "/system/bin/dmesg" }, 15000).output },
                         { "properties.txt", RunTool({ "/system/bin/getprop" }, 15000).output } });
      released = usb.Release();
    }
    if (saved.empty() || !released) {
      Say("Save logs", "Not everything was saved", "The drive may be full or write-protected.");
    } else {
      Say("Save logs", "Saved", "In the folder " + saved + ". You can remove the drive.\n\nThe files contain your phone's serial number. Think of that before you share them.");
    }
  }

  void EjectPage() {
    const std::vector<std::string> blocks = FindUsbBlocks();
    if (blocks.empty()) return Say("USB drive", "No USB drive found", "");
    std::string mounts;
    bool ok = android::base::ReadFileToString("/proc/mounts", &mounts);
    sync();
    for (const std::string& at : MountedAt(mounts, blocks)) ok = umount(at.c_str()) == 0 && ok;
    Say("USB drive", ok ? "You can remove the drive" : "The drive is still in use",
        ok ? "Everything is written to it." : "Something is still using it. Power the phone off before you remove it.");
  }

  void TerminalPage() {
    if (CheckUnsigned(GetProperty("ro.boot.verifiedbootstate", "")) == UnsignedVerdict::kRefuse) {
      return Say("Terminal", "Only on an unlocked phone",
                 "It controls the whole phone. With a locked bootloader, anyone who finds the phone could use it.");
    }
    UsbDrive usb(kUsbFolder, true);
    // Commands can print faster than the screen thread draws: hand over one piece at a time.
    struct Pending {
      std::mutex m;
      std::string text;
      bool posted = false;
    };
    auto pending = std::make_shared<Pending>();
    Shell* s = shell();
    auto show = [s, pending](const std::string& text) {
      std::lock_guard<std::mutex> lock(pending->m);
      pending->text += text;
      if (pending->text.size() > 32768) pending->text.erase(0, pending->text.size() - 16384);
      if (pending->posted) return;
      pending->posted = true;
      s->Post([pending](Screens& scr, Display&) {
        std::string out;
        {
          std::lock_guard<std::mutex> lock(pending->m);
          out.swap(pending->text);
          pending->posted = false;
        }
        scr.TerminalOutput(out);
      });
    };
    {
      auto console = std::make_shared<Console>("/system/bin/sh", "/tmp", [show](const std::string& text, bool) { show(text); });
      const std::string note = std::string("Root shell. Commands here can damage the phone.\n") +
                               (usb.state() == UsbDrive::State::kMounted ? "USB drive: /tmp/usb\n" : "") +
                               "Volume keys scroll. Programs that ask questions do not work.";
      s->Tell([=](Screens& scr, std::function<void()> done) {
        scr.Terminal(
            note,
            [console, show](const std::string& line) {
              if (!console->Run(line)) show("[still busy: press Stop first]\n");
            },
            [console] { console->Stop(); }, std::move(done));
      });
      // Going on needs the shell to be gone, but the page may still hold the console.
      console->Close();
    }
    if (!usb.Release()) Say("USB drive", "The drive is still in use", "Power the phone off before you remove it.");
  }

  BuiltinAction AdvancedPage() {
    const bool usb = UsbDebuggingOn();
    const std::vector<std::string> items = { usb ? "Turn USB debugging off" : "Turn USB debugging on",
                                             "Appearance & accessibility", "Fastbootd", "Bootloader",
                                             "Restart recovery", "Restart the phone", "Recovery log", "Power off" };
    const auto i =
        shell()->Ask<int>([=](Screens& s, std::function<void(int)> done) { s.List("Advanced", "", items, 0, std::move(done)); });
    if (!i) return KEY_INTERRUPTED;
    switch (*i) {
      case 0:
        ToggleUsbDebugging(!usb);
        return NO_ACTION;
      case 1:
        AppearancePage();
        return NO_ACTION;
      case 2:
        return ENTER_FASTBOOT;
      case 3:
        return REBOOT_BOOTLOADER;
      case 4:
        return REBOOT_RECOVERY;
      case 5:
        return REBOOT;
      case 6:
        GetUI()->ShowFile(kRecoveryLog);
        return NO_ACTION;
      case 7:
        return SHUTDOWN;
      default:
        return NO_ACTION;
    }
  }

  void ToggleUsbDebugging(bool on) {
    if (on && !Confirm("USB debugging",
                       "Any PC you connect can then control this recovery, without asking. It turns off again when "
                       "you restart.",
                       "Turn on")) {
      return;
    }
    if (!SetUsbDebugging(on)) Say("USB debugging", "The USB setting could not be changed.", "");
  }

  // The same actions as one flat list, for when our screens could not start.
  void BuildPlainMenu() {
    plain_items_.clear();
    plain_actions_.clear();
    auto add = [this](const std::string& name, std::function<BuiltinAction()> f) {
      plain_items_.push_back(name);
      plain_actions_.push_back(std::move(f));
    };
    const PhoneSlots slots = Slots();
    if (slots.android != 0) add("Start Android", [this, slots] { return StartSlot(slots.android); });
    if (slots.linux_slot != 0) add("Start " + LinuxNameNow(), [this, slots] { return StartSlot(slots.linux_slot); });
    add("Install", [] { return APPLY_UPDATE; });
    add("Erase Android", [] { return WIPE_DATA; });
    if (slots.linux_slot != 0) {
      add("Erase " + LinuxNameNow(), [this] {
        const std::string name = LinuxNameNow();
        if (Confirm("Erase " + name + " and all its files?", "This can't be undone.", "Erase")) WipeLinux(name, false);
        return NO_ACTION;
      });
    }
    const bool usb = UsbDebuggingOn();
    add(usb ? "Turn USB debugging off" : "Turn USB debugging on", [this, usb] {
      ToggleUsbDebugging(!usb);
      return NO_ACTION;
    });
    add("Fastbootd", [] { return ENTER_FASTBOOT; });
    add("Bootloader", [] { return REBOOT_BOOTLOADER; });
    add("Restart recovery", [] { return REBOOT_RECOVERY; });
    add("Restart the phone", [] { return REBOOT; });
    add("Recovery log", [this] {
      GetUI()->ShowFile(kRecoveryLog);
      return NO_ACTION;
    });
    add("Power off", [] { return SHUTDOWN; });
  }

  RyuRecoveryUI* ui_;
  const std::vector<std::string> headers_{ "Ryu Recovery" };
  const std::vector<std::string> home_items_{ "Home" };
  std::vector<std::string> plain_items_;
  std::vector<std::function<BuiltinAction()>> plain_actions_;
  std::string linux_name_, refused_slot_;
  bool wipe_confirmed_ = false;
  bool in_tools_ = false;  // results go back to Tools, not home
  bool update_state_ready_ = false;
  bool update_in_progress_ = false;
};

}  // namespace
}  // namespace ryu

Device* make_device() { return new ryu::RyuDevice(new ryu::RyuRecoveryUI); }
