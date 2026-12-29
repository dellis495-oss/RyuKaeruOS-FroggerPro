// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// What recovery may install. An A/B update always writes to the slot that is not running.
#pragma once

#include <string>

#include "slots.h"

namespace ryu {

enum class InstallVerdict { kAllow, kRefuseLinux, kRefuseUnknownSlot, kRefuseOnlyAndroid };
InstallVerdict CheckAbTarget(SlotKind other, SlotKind running);

// Why an update was refused, for the screen; "" when it is allowed.
std::string RefusalText(InstallVerdict verdict, const std::string& linux_name, const std::string& slot);

// verified_boot_state is ro.boot.verifiedbootstate. Only an unlocked bootloader reports "orange".
enum class UnsignedVerdict { kAsk, kRefuse };
UnsignedVerdict CheckUnsigned(const std::string& verified_boot_state);

}  // namespace ryu
