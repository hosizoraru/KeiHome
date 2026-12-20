// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"

constexpr uint32_t kNativeSmallFolderScaleMinPct = 85u;
constexpr uint32_t kNativeSmallFolderScaleDefaultPct = 100u;
constexpr uint32_t kNativeSmallFolderScaleMaxPct = 115u;

constexpr bool ValidSmallFolderScalePct(uint32_t pct) {
    return pct >= kNativeSmallFolderScaleMinPct && pct <= kNativeSmallFolderScaleMaxPct;
}

struct SmallFolderScaleSites {
    size_t cal_item_bl = 0;       // FolderLayout1x1.calItemSize tail: bl FolderLayoutStrategy.calItemSize
    size_t strategy_target = 0;   // Target: FolderLayoutStrategy.calItemSize
    uint32_t orig_word = 0;

    explicit operator bool() const {
        return cal_item_bl != 0u && strategy_target != 0u && orig_word != 0u;
    }
};

SmallFolderScaleSites ResolveSmallFolderScale(const Arm64DartEntryIndex& index,
                                              const char** why = nullptr);
bool InstallSmallFolderScale(const IconHighlightImage& image, const SmallFolderScaleSites& sites);
