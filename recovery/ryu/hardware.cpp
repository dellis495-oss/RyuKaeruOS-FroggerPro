// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
#include "hardware.h"

#include <stdio.h>
#include <stdlib.h>

#include <algorithm>
#include <fstream>
#include <sstream>

#include "usb_drive.h"

namespace ryu {

static std::string FirstLine(const std::string& path) {
  std::ifstream in(path);
  std::string s;
  std::getline(in, s);
  return s;
}

static std::string Degrees(int milli) {
  char b[32];
  snprintf(b, sizeof(b), "%.1f C", milli / 1000.0);
  return b;
}

std::string DescribeHardware(const HardwareInfo& info, const std::string& sys, const std::string& proc,
                             const std::string& dev) {
  std::ostringstream out;
  auto line = [&out](const std::string& name, const std::string& value) { out << name << ": " << value << "\n"; };

  out << "POWER AND HEAT\n";
  line("Battery", info.battery < 0 ? "unknown" : std::to_string(info.battery) + "%" + (info.charging ? ", charging" : ""));
  int cpu = 0, hottest = 0;  // zone numbers move between kernels, so go by name
  std::string where;
  for (const Entry& e : ListFolder(sys + "/class/thermal")) {
    if (e.name.rfind("thermal_zone", 0) != 0) continue;
    const std::string zone = sys + "/class/thermal/" + e.name;
    const std::string type = FirstLine(zone + "/type");
    const int t = atoi(FirstLine(zone + "/temp").c_str());
    if (t < 1000 || t > 150000) continue;  // off, or not a temperature
    if (type.rfind("cpu", 0) == 0) cpu = std::max(cpu, t);
    if (t > hottest) hottest = t, where = type;
  }
  line("Processor", cpu == 0 ? "unknown" : Degrees(cpu));
  line("Hottest sensor", hottest == 0 ? "unknown" : Degrees(hottest) + " (" + where + ")");

  out << "\nMEMORY AND STORAGE\n";
  std::ifstream mem(proc + "/meminfo");
  std::string key, unit;
  for (long kb; mem >> key >> kb && std::getline(mem, unit);) {
    if (key == "MemTotal:" || key == "MemAvailable:")
      line(key == "MemTotal:" ? "Memory" : "Memory free", std::to_string(kb / 1024) + " MB");
  }
  // Disks come in blocks of 512 bytes.
  for (const Entry& e : ListFolder(sys + "/class/block")) {
    if (e.name.size() != 3 || e.name.rfind("sd", 0) != 0) continue;
    const long long mb = atoll(FirstLine(sys + "/class/block/" + e.name + "/size").c_str()) / 2048;
    const std::vector<std::string> usb = FindUsbBlocks(sys + "/class/block");
    const bool is_usb = std::find(usb.begin(), usb.end(), e.name) != usb.end();
    if (is_usb || mb >= 1024) line(is_usb ? "USB drive" : "Storage " + e.name, std::to_string(mb / 1024) + " GB");
  }

  out << "\nSCREEN AND TOUCH\n";
  line("Screen", std::to_string(info.width) + " x " + std::to_string(info.height));
  std::string inputs;
  for (const Entry& e : ListFolder(sys + "/class/input")) {
    if (e.name.rfind("event", 0) != 0) continue;
    const std::string name = FirstLine(sys + "/class/input/" + e.name + "/device/name");
    if (!name.empty()) inputs += (inputs.empty() ? "" : ", ") + name;
  }
  line("Touch and keys", inputs.empty() ? "none found" : inputs);

  out << "\nUSB ACCESSORIES\n";
  std::string devices, serial;
  for (const Entry& e : ListFolder(sys + "/bus/usb/devices")) {
    if (e.name.rfind("usb", 0) == 0) continue;  // the phone's own sockets
    const std::string product = FirstLine(sys + "/bus/usb/devices/" + e.name + "/product");
    if (!product.empty()) devices += (devices.empty() ? "" : ", ") + product;
  }
  for (const Entry& e : ListFolder(dev)) {
    if (e.name.rfind("ttyUSB", 0) == 0 || e.name.rfind("ttyACM", 0) == 0) serial += (serial.empty() ? "" : ", ") + e.name;
  }
  line("Connected", devices.empty() ? "nothing found" : devices);
  line("Serial adapters", serial.empty() ? "none found" : serial);
  return out.str();
}

}  // namespace ryu
