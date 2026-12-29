// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Turns what the stock recovery says into what our screens show. No drawing, no phone access.
#pragma once

#include <optional>
#include <string>
#include <vector>

namespace ryu {

// A stock menu, ready to show.
struct MenuText {
  enum class Kind {
    kList,
    kConfirm,   // two answers, item 1 is yes
    kSideload,  // waiting for a package over USB; ends by itself when one arrives
  };
  Kind kind = Kind::kList;
  std::string title, body;
  std::vector<std::string> items;  // same order as the stock menu
  bool can_go_back = true;         // the caller only understands its own items
};
MenuText DescribeMenu(const std::vector<std::string>& headers, const std::vector<std::string>& items,
                      bool menu_only);

// What happened since the home screen was last shown.
struct Work {
  enum class Kind { kNone, kInstall, kErase };
  Kind kind = Kind::kNone;
  bool error = false;       // recovery showed its error state last
  bool data_wiped = false;  // for kErase
  std::string refusal;      // why an update was refused; "" if it was not
  std::vector<std::string> lines;  // printed meanwhile
};
struct ResultText {
  std::string title, headline, body;
};
std::optional<ResultText> DescribeResult(const Work& work);  // nothing if there is nothing to say

std::vector<std::string> LastLines(const std::vector<std::string>& lines, size_t n);
std::string Tail(const std::string& text, size_t max);  // from the start of a line

}  // namespace ryu
