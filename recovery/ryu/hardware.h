// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// The Hardware page: what recovery can see of the phone, as lines of text.
#pragma once

#include <string>

namespace ryu {

struct HardwareInfo {
  int battery = -1;  // percent; -1 unknown
  bool charging = false;
  int width = 0, height = 0;
};
std::string DescribeHardware(const HardwareInfo& info, const std::string& sys = "/sys",
                             const std::string& proc = "/proc", const std::string& dev = "/dev");

}  // namespace ryu
