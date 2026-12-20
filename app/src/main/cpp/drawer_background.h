// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

// Command 22 foreground bitfield:
// bit 0: unlock real-time blur on Light/Dark modes and non-high-tier devices.
// bits 1..7: custom blur radius in dp (0 = system default 60 dp; 10..120 = custom dp).
constexpr uint32_t kNativeDrawerBgUnlockBlurBit = 1u << 0u;
constexpr uint32_t kNativeDrawerBgRadiusShift = 1u;
constexpr uint32_t kNativeDrawerBgRadiusMask = 0x7fu;
constexpr uint32_t kNativeDrawerBgMinRadiusDp = 10u;
constexpr uint32_t kNativeDrawerBgMaxRadiusDp = 120u;
constexpr uint32_t kNativeDrawerBgOptionsMask = 0xffu;

constexpr bool ValidDrawerBackgroundOptions(uint32_t options) {
    if ((options & ~kNativeDrawerBgOptionsMask) != 0u) return false;
    const uint32_t radius = (options >> kNativeDrawerBgRadiusShift) & kNativeDrawerBgRadiusMask;
    return radius == 0u || (radius >= kNativeDrawerBgMinRadiusDp && radius <= kNativeDrawerBgMaxRadiusDp);
}

struct DrawerBackgroundSites {
    size_t high_level_tbz = 0;  // _resolveBlurStrategy helper + 0x10: tbz w0, #4, +0x58 (0x362002c0)
    size_t color_mode_beq = 0;  // _resolveBlurStrategy helper + 0xbc: b.eq +0x58 (0x540002c0)
    size_t blur_radius_mul = 0; // AllAppsScrimView._buildViewBlurLayer closure: fmul d2, d0, d1 (0x1e610802)

    explicit operator bool() const {
        return high_level_tbz != 0u && color_mode_beq != 0u && blur_radius_mul != 0u;
    }
};

DrawerBackgroundSites ResolveDrawerBackground(const Arm64DartEntryIndex& index,
                                              const char** why = nullptr);
bool InstallDrawerBackground(const IconHighlightImage& image, const DrawerBackgroundSites& sites);
