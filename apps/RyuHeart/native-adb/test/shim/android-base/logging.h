// SPDX-License-Identifier: GPL-3.0-only
// The few macros AOSP's pairing_auth sources need, so the PC test compiles them unchanged.
#pragma once
#include <cstdlib>
#include <iostream>
#define CHECK(x) do { if (!(x)) { std::cerr << "CHECK failed: " #x "\n"; std::abort(); } } while (0)
#define CHECK_EQ(a, b) CHECK((a) == (b))
#define CHECK_NE(a, b) CHECK((a) != (b))
#define CHECK_GT(a, b) CHECK((a) > (b))
#define LOG(level) std::cerr
