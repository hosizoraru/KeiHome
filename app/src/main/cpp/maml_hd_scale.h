// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

// Command 23 foreground values:
// 0 = System default (1.0x)
// 1 = HD (1.5x target px)
// 2 = Ultra (2.0x target px)
// 3 = Raw unscaled (0.0 -> bypasses root & quiet downsampling cleanly)
constexpr uint32_t kNativeMamlHdScaleSystem = 0u;
constexpr uint32_t kNativeMamlHdScale15x = 1u;
constexpr uint32_t kNativeMamlHdScale20x = 2u;
constexpr uint32_t kNativeMamlHdScaleRaw = 3u;

constexpr bool ValidMamlHdScaleMode(uint32_t mode) {
    return mode <= kNativeMamlHdScaleRaw;
}

struct MamlHdScaleSites {
    size_t root_ret_scaled = 0;  // MamlImageDownsample.rootTargetPxFor + 0x50: ret (after fdiv d0, d1, d2)
    size_t root_ret_full = 0;    // MamlImageDownsample.rootTargetPxFor + 0x58: ret (after mov v0.16b, v1.16b)
    size_t quiet_mov = 0;        // MamlImageDownsample.quietTargetPx + 0x30: mov v0.16b, v1.16b

    explicit operator bool() const {
        return root_ret_scaled != 0u && root_ret_full != 0u && quiet_mov != 0u;
    }
};

MamlHdScaleSites ResolveMamlHdScale(const Arm64DartEntryIndex& index,
                                    const char** why = nullptr);
bool InstallMamlHdScale(const IconHighlightImage& image, const MamlHdScaleSites& sites);
