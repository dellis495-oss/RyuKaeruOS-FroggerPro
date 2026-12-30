// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The screens of Ryu Recovery. Each call replaces what is shown and answers once, through its
// callback. Every screen works by touch and with the three keys alone: volume moves, power presses.
#pragma once

#include <functional>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

#include "display.h"
#include "settings.h"

namespace ryu {

struct HomeState {
  std::string android;     // "Android 1.0.9"
  std::string linux_name;  // "Ryu Arch"
  char android_slot = 0;   // 'A', 'B' or 0 when no slot holds it
  char linux_slot = 0;
  bool usb_debug = false;
};
enum class HomeChoice { kStartAndroid, kStartLinux, kInstall, kWipe, kRescue, kTools, kAdvanced };
enum class WipeTarget { kAndroid, kLinux, kBoth };
enum class NavKey { kUp, kDown, kSelect };

class Screens {
 public:
  // res_dir holds the fonts and the art. nullptr if the fonts cannot be loaded.
  static std::unique_ptr<Screens> Create(Display* display, const std::string& res_dir);
  ~Screens();

  void Home(const HomeState& state, std::function<void(HomeChoice)> done);
  void List(const std::string& title, const std::string& body, const std::vector<std::string>& items,
            size_t selected, std::function<void(int)> done, bool can_go_back = true);  // -1 = back
  void UpdateListBody(const std::string& body);  // updates body text on the active List screen
  void Wipe(bool has_linux, const std::string& linux_name,
            std::function<void(std::optional<WipeTarget>)> done);
  void Confirm(const std::string& title, const std::string& body, const std::string& yes,
               std::function<void(bool)> done);
  void ConfirmRows(const std::string& title, const std::string& headline, const std::string& body,
                   const std::vector<std::pair<std::string, std::string>>& rows, const std::string& yes,
                   std::function<void(bool)> done, bool warning = false);
  // Like Confirm, but red and with the slide. what is "Android" or "Ryu Arch".
  void Erase(const std::string& title, const std::string& body, const std::string& what,
             std::function<void(bool)> done);
  void Message(const std::string& title, const std::string& headline, const std::string& body,
               const std::vector<std::pair<std::string, std::string>>& rows, std::function<void()> done,
               const std::string& button = "Back to home");
  void Progress(const std::string& title, const std::string& detail, float fraction,  // < 0 = unknown
                const std::string& recent_lines);
  void Text(const std::string& title, const std::string& text, std::function<void()> done);

  // A command line with its own keyboard. Volume scrolls and power leaves, as with Text.
  void Terminal(const std::string& note, std::function<void(const std::string&)> run, std::function<void()> stop,
                std::function<void()> done);
  void TerminalOutput(const std::string& text);  // ignored on any other screen
  // A character, or Del, Enter, Shift, Sym, Last, Clear, Stop.
  void TerminalKey(const std::string& key);
  std::string TerminalLine() const;  // these three are for tests
  std::string TerminalText() const;
  Rect TerminalKeyBox(const std::string& key) const;

  void SetBattery(int percent, bool charging);
  void SetAppearance(const RecoverySettings& settings);
  RecoverySettings appearance() const;
  void Key(NavKey key, bool down);
  void ReleaseKeys();  // lets go of a held key without pressing anything
  void Toast(const std::string& text, int ms = 4000);  // over any screen; "" removes it
  void Cancel();  // forget the callback, so a screen that is going away cannot answer

  struct Control {
    std::string name;
    Rect box;
    bool focused;
  };
  std::vector<Control> controls() const;  // what can be pressed now, for tests

 private:
  struct Impl;
  explicit Screens(std::unique_ptr<Impl> impl);
  std::unique_ptr<Impl> impl_;
};

}  // namespace ryu
