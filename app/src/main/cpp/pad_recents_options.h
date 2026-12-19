// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stdint.h>

constexpr uint32_t kNativePadRecentsOptionsMask = 0x1u;
constexpr uint32_t kNativePadRecentsEnabledBit = 1u << 0u;

constexpr bool ValidPadRecentsOptions(uint32_t options) {
    return (options & ~kNativePadRecentsOptionsMask) == 0u;
}
