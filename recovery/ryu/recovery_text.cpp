// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "recovery_text.h"

#include <algorithm>

namespace ryu {

static std::string Trim(const std::string& s) {
  const size_t a = s.find_first_not_of(" \t\r\n");
  return a == std::string::npos ? "" : s.substr(a, s.find_last_not_of(" \t\r\n") - a + 1);
}

static bool Starts(const std::string& s, const std::string& prefix) { return s.rfind(prefix, 0) == 0; }

static std::string Join(const std::vector<std::string>& v, const std::string& sep) {
  std::string out;
  for (const std::string& s : v) out += (out.empty() ? "" : sep) + s;
  return out;
}

MenuText DescribeMenu(const std::vector<std::string>& headers, const std::vector<std::string>& items,
                      bool menu_only) {
  MenuText m;
  std::vector<std::string> head;
  for (const std::string& h : headers)
    if (const std::string t = Trim(h); !t.empty()) head.push_back(t);
  for (const std::string& i : items) m.items.push_back(Trim(i));

  if (menu_only && m.items == std::vector<std::string>{ "Cancel" }) {
    m.kind = MenuText::Kind::kSideload;
    m.title = "Install over USB";
    m.body = "Waiting for the PC. On the PC, run:\n\nadb sideload <file>";
    return m;
  }
  if (menu_only && m.items.size() == 2 && (m.items[0] == "No" || m.items[0] == "Cancel")) {
    m.kind = MenuText::Kind::kConfirm;
    m.title = "Please confirm";
    m.body = Join(head, "\n\n");
    return m;
  }
  if (head.empty()) {  // only the fastboot menu
    m.title = "Fastbootd";
    m.body = "Fastbootd is running. The phone is ready for fastboot commands from a PC.";
    m.can_go_back = false;
    return m;
  }
  if (head[0] == "Apply update") {
    m.title = "Install";
    m.body = "Choose where the update or zip is.";
    for (std::string& i : m.items) {
      if (i == "Apply from ADB") i = "Over USB, from a PC";
      if (Starts(i, "Choose from ")) i = "From " + i.substr(12);
    }
    return m;
  }
  if (Starts(head[0], "Choose a package")) {
    m.title = "Choose a file";
    for (std::string& i : m.items)
      if (i == "../") i = "Up one folder";
    head.erase(head.begin());
  } else if (head[0].size() <= 24) {
    m.title = head[0];
    head.erase(head.begin());
  } else {
    m.title = "Choose";
  }
  m.body = Join(head, "\n\n");
  return m;
}

bool IsFailedUpdateRebootPrompt(const MenuText& menu) {
  return menu.kind == MenuText::Kind::kConfirm && menu.items.size() == 2 &&
         menu.items[1] == "Reboot system now" &&
         menu.body.find("Previous installation has failed") != std::string::npos;
}

std::vector<std::string> LastLines(const std::vector<std::string>& lines, size_t n) {
  std::vector<std::string> out;
  for (auto it = lines.rbegin(); it != lines.rend() && out.size() < n; ++it)
    if (const std::string t = Trim(*it); !t.empty()) out.push_back(t);
  std::reverse(out.begin(), out.end());
  return out;
}

static std::string ParseInstallStatus(const std::vector<std::string>& lines) {
  // Normal menu: "Install completed with status 0."
  // --sideload:  "Install from ADB complete (status: 0)."
  const std::string menu_mark = "Install completed with status ";
  const std::string adb_mark = "Install from ADB complete (status: ";
  std::string status;
  for (const std::string& l : lines) {
    if (const size_t at = l.find(menu_mark); at != std::string::npos) {
      status = l.substr(at + menu_mark.size(), 1);
    } else if (const size_t adb_at = l.find(adb_mark); adb_at != std::string::npos) {
      status = l.substr(adb_at + adb_mark.size(), 1);
    }
  }
  return status;
}

std::optional<ResultText> DescribeResult(const Work& w) {
  if (w.kind == Work::Kind::kNone) return std::nullopt;
  if (w.kind == Work::Kind::kErase) {
    if (w.data_wiped) return ResultText{ "Android was erased", "Android starts as new next time.", "" };
    return ResultText{ "Android was not fully erased", "Try again before you start Android.",
                       Join(LastLines(w.lines, 6), "\n") };
  }
  if (!w.refusal.empty()) return ResultText{ "Update stopped", w.refusal, "" };

  const std::string status = ParseInstallStatus(w.lines);
  if (status == "0" && !w.error) return ResultText{ "Update installed", "Start Android to use it.", "" };
  if (!w.error && (status.empty() || status == "3")) return std::nullopt;
  const std::string menu_mark = "Install completed with status ";
  const std::string adb_mark = "Install from ADB complete (status: ";
  std::vector<std::string> why;
  for (const std::string& l : w.lines) {
    if (l.find(menu_mark) == std::string::npos && l.find(adb_mark) == std::string::npos &&
        !Starts(l, "Installation aborted")) {
      why.push_back(l);
    }
  }
  return ResultText{ "Update failed", "The update was not installed.", Join(LastLines(why, 6), "\n") };
}

bool UpdateInProgressAfter(bool before, const Work& work) {
  if (work.kind != Work::Kind::kInstall || !work.refusal.empty()) return before;
  const std::string status = ParseInstallStatus(work.lines);
  if (status == "0" && !work.error) return false;
  if (status == "3" && !work.error) return before;
  if (work.error || (!status.empty() && status != "0")) return true;
  return before;
}

std::string DescribeSideloadStatus(const std::vector<std::string>& lines, bool package_received,
                                   bool service_ended) {
  const std::string status = ParseInstallStatus(lines);
  if (!status.empty()) {
    return status == "0" ? "Sideload finished. The update was installed."
                         : "Sideload ended without installing (status " + status + ").";
  }
  for (auto it = lines.rbegin(); it != lines.rend(); ++it) {
    if (it->find("Timed out waiting for fuse") != std::string::npos) {
      return "Sideload timed out waiting for the PC.\n\nPress Cancel to go back.";
    }
    if (it->find("adbd status") != std::string::npos || it->find("adb 1.0.32 or newer") != std::string::npos) {
      return "Sideload service ended:\n\n" + Trim(*it) + "\n\nPress Cancel to go back.";
    }
  }
  if (service_ended) {
    return "Sideload service ended.\n\nPress Cancel to go back.";
  }
  if (package_received) {
    return "Package received from the PC. Starting installation...";
  }
  return "Waiting for the PC. On the PC, run:\n\nadb sideload <file>";
}

std::string Tail(const std::string& text, size_t max) {
  if (text.size() <= max) return text;
  const size_t from = text.size() - max;
  if (text[from - 1] == '\n') return text.substr(from);
  const size_t nl = text.find('\n', from);
  return text.substr(nl == std::string::npos || nl + 1 >= text.size() ? from : nl + 1);
}

}  // namespace ryu
