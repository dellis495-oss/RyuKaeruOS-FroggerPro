// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What the buttons of Ryu Recovery do.
#include <android-base/file.h>
#include <android-base/logging.h>
#include <android-base/properties.h>
#include <dirent.h>
#include <fcntl.h>
#include <recovery_ui/device.h>
#include <stdlib.h>
#include <sys/mount.h>
#include <unistd.h>

#include <algorithm>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include "boot_check.h"
#include "console.h"
#include "hardware.h"
#include "install_policy.h"
#include "run_tool.h"
#include "ryu_ui.h"
#include "slots.h"
#include "usb_drive.h"

using android::base::GetProperty;
using android::base::SetProperty;

namespace ryu {
namespace {

constexpr const char* kSlotTool = "/system/bin/ryu-slot";
constexpr const char* kLinuxWipe = "/system/bin/kaeru-linux-wipe.sh";
constexpr const char* kByName = "/dev/block/by-name";
constexpr const char* kSigningKey = "/res/ryu/avb.bin";  // the public half, from the build
constexpr const char* kUsbFolder = "/tmp/usb";
constexpr const char* kPstore = "/sys/fs/pstore";
constexpr const char* kRecoveryLog = "/tmp/recovery.log";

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
    return Confirm("Not signed",
                   "This package has no valid signature from this ROM. It can change or break anything on the "
                   "phone.\n\nInstall it only if you know where it comes from.",
                   "Install anyway");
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

  // A question with the safe answer when it is interrupted. Works with the text menu too.
  bool Confirm(const std::string& title, const std::string& body, const std::string& yes) {
    if (Shell* s = shell()) {
      return s->Ask<bool>([=](Screens& scr, std::function<void(bool)> done) { scr.Confirm(title, body, yes, std::move(done)); })
          .value_or(false);
    }
    return GetUI()->ShowMenu({ title, body }, { "Cancel", yes }, 0, true,
                             std::bind(&Device::HandleMenuKey, this, std::placeholders::_1, std::placeholders::_2)) == 1;
  }

  void Say(const std::string& title, const std::string& headline, const std::string& body,
           const std::vector<std::pair<std::string, std::string>>& rows = {}) {
    if (Shell* s = shell()) {
      const bool in_tools = in_tools_;
      return s->Tell([=](Screens& scr, std::function<void()> done) { scr.Message(title, headline, body, rows, std::move(done), in_tools ? "OK" : "Back to home"); });
    }
    GetUI()->Print("%s\n%s\n%s\n", title.c_str(), headline.c_str(), body.c_str());
  }

  void ShowLastResult() {
    const Work work = ui_->TakeWork();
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
    if (letter != 0 && ActivateSlot(letter)) return REBOOT;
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
    std::vector<std::string> files, names;
    if (DIR* dir = opendir(kPstore)) {
      while (const dirent* e = readdir(dir)) {
        if (e->d_name[0] != '.') files.push_back(std::string(kPstore) + "/" + e->d_name);
      }
      closedir(dir);
    }
    std::sort(files.begin(), files.end());
    const bool crash = !files.empty();
    files.push_back(kRecoveryLog);
    for (const std::string& f : files) names.push_back(android::base::Basename(f));
    size_t last = 0;
    while (true) {
      const auto i = shell()->Ask<int>([=](Screens& s, std::function<void(int)> done) {
        s.List("Rescue",
               crash ? "What the phone wrote before it last restarted, and the log of this recovery."
                     : "No crash was saved. This is the log of this recovery.",
               names, last, std::move(done));
      });
      if (!i || *i < 0) return;
      last = *i;
      GetUI()->ShowFile(files[last]);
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

  void ToolsPage() {
    in_tools_ = true;
    for (int last = 0;;) {
      last = Pick("Tools", "", { "Hardware", "Check boot partitions", "Checksums", "Save logs to a USB drive",
                                 "Eject the USB drive", "Terminal" }, last);
      switch (last) {
        case 0: HardwarePage(); break;
        case 1: BootCheckPage(); break;
        case 2: ChecksumPage(); break;
        case 3: SaveLogsPage(); break;
        case 4: EjectPage(); break;
        case 5: TerminalPage(); break;
        default: in_tools_ = false; return;
      }
    }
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
                       { "Boot partitions, slot A", "Boot partitions, slot B", "A file on the USB drive" });
    if (i < 0) return;
    if (i == 2) return FileChecksum();
    const std::string suffix = i == 0 ? "_a" : "_b";
    std::string text;
    for (const char* part : { "boot", "init_boot", "vendor_boot", "dtbo", "pvmfw", "recovery", "vbmeta", "vbmeta_system",
                              "vbmeta_vendor" }) {
      shell()->ShowProgress({ "Calculating", part + suffix, -1, "" });
      text += part + suffix + "\n" + Sha256(std::string(kByName) + "/" + part + suffix) + "\n\n";
    }
    ShowText("Checksums", text);
  }

  static std::string Sha256(const std::string& path) {
    const ToolResult r = RunTool({ "/system/bin/sha256sum", path }, 60 * 60 * 1000);
    const size_t end = r.output.find(' ');
    return r.exit_code == 0 && end == 64 ? r.output.substr(0, 64) : "could not be read";
  }

  void FileChecksum() {
    UsbDrive usb(kUsbFolder, false);
    if (!HaveDrive(usb, "Checksums")) return;
    std::string folder;  // below the drive
    while (true) {
      constexpr size_t kMost = 300;
      std::vector<Entry> entries = ListFolder(usb.folder() + folder);
      const bool cut = entries.size() > kMost;
      if (cut) entries.resize(kMost);
      std::vector<std::string> names;
      for (const Entry& e : entries) names.push_back(e.name + (e.folder ? "/" : ""));
      const int i = Pick("USB drive",
                         entries.empty() ? "This folder is empty."
                                         : (folder.empty() ? "Choose a file." : folder) + (cut ? "\nOnly the first 300 are shown." : ""),
                         names);
      if (i < 0) {
        if (folder.empty()) return;
        folder.erase(folder.rfind('/'));
        continue;
      }
      const std::string path = folder + "/" + entries[i].name;
      if (entries[i].folder) {
        folder = path;
        continue;
      }
      shell()->ShowProgress({ "Calculating", entries[i].name, -1, "" });
      ShowText("Checksum", entries[i].name + "\n\n" + Sha256(usb.folder() + path));
    }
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
                                             "Fastbootd", "Bootloader", "Restart recovery", "Restart the phone",
                                             "Recovery log", "Power off" };
    const auto i =
        shell()->Ask<int>([=](Screens& s, std::function<void(int)> done) { s.List("Advanced", "", items, 0, std::move(done)); });
    if (!i) return KEY_INTERRUPTED;
    switch (*i) {
      case 0:
        ToggleUsbDebugging(!usb);
        return NO_ACTION;
      case 1:
        return ENTER_FASTBOOT;
      case 2:
        return REBOOT_BOOTLOADER;
      case 3:
        return REBOOT_RECOVERY;
      case 4:
        return REBOOT;
      case 5:
        GetUI()->ShowFile(kRecoveryLog);
        return NO_ACTION;
      case 6:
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
};

}  // namespace
}  // namespace ryu

Device* make_device() { return new ryu::RyuDevice(new ryu::RyuRecoveryUI); }
