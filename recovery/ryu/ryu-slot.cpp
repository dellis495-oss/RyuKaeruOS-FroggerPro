// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// ryu-slot get-active | set-active 0|1. Which A/B slot the phone starts next.
// The recovery has no bootctl; this is the small part that Ryu Recovery needs.
#include <string>  // BootControlClient.h needs it first

#include <BootControlClient.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

int main(int argc, char** argv) {
  const bool get = argc == 2 && strcmp(argv[1], "get-active") == 0;
  const bool set = argc == 3 && strcmp(argv[1], "set-active") == 0 && (strcmp(argv[2], "0") == 0 || strcmp(argv[2], "1") == 0);
  if (!get && !set) {
    fprintf(stderr, "usage: ryu-slot get-active | set-active 0|1\n");
    return 2;
  }
  alarm(10);  // the service may never come up; dying here counts as a failure
  const auto boot = android::hal::BootControlClient::WaitForService();
  if (boot == nullptr) {
    fprintf(stderr, "ryu-slot: no boot control service\n");
    return 1;
  }
  if (set) {
    const auto result = boot->SetActiveBootSlot(argv[2][0] - '0');
    if (!result.IsOk()) fprintf(stderr, "ryu-slot: %s\n", result.errMsg.c_str());
    return result.IsOk() ? 0 : 1;
  }
  const int32_t slot = boot->GetActiveBootSlot();
  if (slot != 0 && slot != 1) return 1;
  printf("%d\n", slot);
  return 0;
}
