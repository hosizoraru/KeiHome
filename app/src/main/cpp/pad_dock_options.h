// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdint.h>

constexpr uint32_t kNativePadDockOptionsMask = 0x1ffu;
constexpr uint32_t kNativePadDockEnabledBit = 1u << 0u;
constexpr uint32_t kNativePadDockRecentShift = 1u;
constexpr uint32_t kNativePadDockRecentMask = 0x3u;
constexpr uint32_t kNativePadDockCompactSpacingBit = 1u << 3u;
constexpr uint32_t kNativePadDockShowSearchBit = 1u << 4u;
constexpr uint32_t kNativePadDockShowXiaoaiBit = 1u << 5u;
// Bits 6..7: portrait Pad Dock pill padding floor (0=standard 11dp, 1=compact 8dp,
// 2=spacious 14dp, 3=system stock). Default 0 upgrades existing saved prefs cleanly.
constexpr uint32_t kNativePadDockPaddingShift = 6u;
constexpr uint32_t kNativePadDockPaddingMask = 0x3u;
// Bit 8: boot-latched in-app Floating Dock (type=2997 overlay + gesture deferral).
// Active only when bit 0 (enabled) is also set at launcher boot.
constexpr uint32_t kNativePadDockFloatingBit = 1u << 8u;

constexpr bool ValidPadDockOptions(uint32_t options) {
    return (options & ~kNativePadDockOptionsMask) == 0u;
}
