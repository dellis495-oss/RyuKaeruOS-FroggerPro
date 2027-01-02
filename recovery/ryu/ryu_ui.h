// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Puts our screens behind the recovery's own interface. If they cannot start, every function falls
// back to the standard text menu, which works with the keys.
#pragma once

#include <stdarg.h>

#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

#include <recovery_ui/screen_ui.h>

#include "recovery_text.h"
#include "settings.h"
#include "shell.h"

namespace ryu {

class RyuRecoveryUI : public ScreenRecoveryUI {
 public:
  ~RyuRecoveryUI() override;

  bool Init(const std::string& locale) override;
  void SetBackground(Icon icon) override;
  void ShowFile(const std::string& filename) override;
  void SetEnableReboot(bool enabled) override;

  size_t ShowMenu(const std::vector<std::string>& headers, const std::vector<std::string>& items,
                  size_t initial_selection, bool menu_only, const std::function<int(int, bool)>& key_handler,
                  bool refreshable) override;
  size_t ShowPromptWipeDataMenu(const std::vector<std::string>& headers, const std::vector<std::string>& items,
                                const std::function<int(int, bool)>& key_handler) override;
  size_t ShowPromptWipeDataConfirmationMenu(const std::vector<std::string>& headers,
                                            const std::vector<std::string>& items,
                                            const std::function<int(int, bool)>& key_handler) override;

  KeyAction CheckKey(int key, bool is_long_press) override;
  void KeyLongPress(int key) override;
  void InterruptKey() override;
  void CancelWaitKey() override;

  // For RyuDevice.
  Shell* shell() const { return shell_.load(); }  // nullptr: use the text menu
  void SetHomeItems(const std::vector<std::string>* items) { home_items_ = items; }
  void NoteRefusal(const std::string& reason);
  void NoteDataWiped();
  void SetWipeActive(bool active) { power_guard_.SetWipeActive(active); }
  void MarkRebootConfirmed() { reboot_confirmed_ = true; }
  bool ConsumeRebootConfirmed() { return reboot_confirmed_.exchange(false); }
  int battery() const { return batt_known_ ? batt_capacity_ : -1; }  // -1: unknown
  bool charging() const { return charging_; }
  void ApplyAppearance(const RecoverySettings& settings);
  Work TakeWork();  // what happened since the last call

 protected:
  void PrintV(const char* fmt, bool copy_to_stdout, va_list ap) override;
  void draw_screen_locked() override;
  void update_screen_locked() override;
  void update_progress_locked() override;

 private:
  void PushState();  // updateMutex is held

  std::unique_ptr<Shell> owner_;
  std::atomic<Shell*> shell_{ nullptr };
  std::atomic<bool> own_screen_{ false };  // nothing else may draw
  std::atomic<bool> sideload_screen_live_{ false };
  std::atomic<bool> reboot_confirmed_{ false };
  PowerRebootGuard power_guard_;
  const std::vector<std::string>* home_items_ = nullptr;
  int shown_battery_ = -1;
  bool shown_charging_ = false;

  std::mutex work_mutex_;
  Work work_;
  std::string partial_line_;
  bool sideload_received_ = false;
  bool sideload_ended_ = false;
};

}  // namespace ryu
