// SPDX-FileCopyrightText: 2026 ReapinOnline <reaper@reapingonline.org>
// SPDX-License-Identifier: GPL-3.0-only
// Colours and sizes of Ryu Recovery: emerald and obsidian. Sizes are for the 1260x2800 panel.
#pragma once

#include <cstdint>

namespace ryu::theme {

constexpr uint32_t kVoid = 0x050507;
constexpr uint32_t kObsidian = 0x08080B;
constexpr uint32_t kDeep = 0x0D0D11;
constexpr uint32_t kCard = 0x14141A;
constexpr uint32_t kCardTop = 0x191922;
constexpr uint32_t kCardBottom = 0x121218;
constexpr uint32_t kElevated = 0x1C1C24;
constexpr uint32_t kEdge = 0x2A2B36;
constexpr uint32_t kEdgeSubtle = 0x22232D;
constexpr uint32_t kEmerald = 0x16B870;
constexpr uint32_t kEmeraldGlow = 0x2CE896;
constexpr uint32_t kEmeraldDeep = 0x129A5D;
constexpr uint32_t kOnEmerald = 0x040E09;
constexpr uint32_t kText = 0xF0F3F1;
constexpr uint32_t kDim = 0x98A09E;
constexpr uint32_t kErase = 0xE03E3E;  // only for erasing
constexpr uint32_t kEraseGlow = 0xF0524F;
constexpr uint32_t kEraseDeep = 0xC42B2B;
constexpr uint32_t kEraseCardTop = 0x261014;
constexpr uint32_t kEraseTrack = 0x260E10;
constexpr uint32_t kEraseTrackBottom = 0x18080A;

constexpr int kMargin = 64;
constexpr int kRadius = 34;
constexpr int kGap = 30;
constexpr int kMinTouch = 150;  // nothing you can press is smaller

}  // namespace ryu::theme
