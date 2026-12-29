// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Runs a helper program and waits for it.
#pragma once

#include <string>
#include <vector>

namespace ryu {

struct ToolResult {
  int exit_code = -1;  // -1: could not run, was stopped, or took too long
  std::string output;  // stdout and stderr
  std::string last_line() const;
};
ToolResult RunTool(const std::vector<std::string>& argv, int timeout_ms);

}  // namespace ryu
