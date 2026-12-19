// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdint.h>

constexpr uint32_t kNativePadDockOptionsMask = 0x3fu;
constexpr uint32_t kNativePadDockEnabledBit = 1u << 0u;
constexpr uint32_t kNativePadDockRecentShift = 1u;
constexpr uint32_t kNativePadDockRecentMask = 0x3u;
constexpr uint32_t kNativePadDockCompactSpacingBit = 1u << 3u;
constexpr uint32_t kNativePadDockShowSearchBit = 1u << 4u;
constexpr uint32_t kNativePadDockShowXiaoaiBit = 1u << 5u;

constexpr bool ValidPadDockOptions(uint32_t options) {
    return (options & ~kNativePadDockOptionsMask) == 0u;
}
