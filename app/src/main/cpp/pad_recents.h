// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"
#include "pad_recents_options.h"

struct PadRecentsBranchSite {
    size_t site = 0u;
    size_t target = 0u;
    uint32_t word = 0u;
    bool force_take = false;
    bool force_take_when_off = false;

    explicit operator bool() const {
        return site != 0u && target != 0u && word != 0u;
    }
};

struct PadRecentsStoreSite {
    size_t site = 0u;
    uint32_t word = 0u;

    explicit operator bool() const {
        return site != 0u && word != 0u;
    }
};

// Maximum slots allocated in pad_recents_bridge.S (.rodata.pad_recents).
constexpr size_t kPadRecentsMaxBranchSites = 72u;
constexpr size_t kPadRecentsMaxStoreSites = 4u;

struct PadRecentsSites {
    // Caller-guarded DeviceConfig.getScreenAwareDeviceType (routes LayoutConfig -> DeviceType.pad).
    PadRecentsBranchSite screen_aware{};
    size_t layout_config_ret = 0u;

    // Live-switch revision sync tail-calls -> RecentsViewController.refreshLayoutType.
    size_t refresh_layout_type = 0u;
    size_t sync_recents_start = 0u;      // RecentsViewController.setRecentsStart ret
    size_t sync_refresh_recents = 0u;    // RecentsViewController.refreshRecents epilogue mov x15, x29
    size_t sync_cancel_fallback = 0u;    // RecentsViewController.cancelHomeToRecentsFallbackTimer epilogue mov x15, x29

    // Standard tbz/tbnz branch sites (required + version-conditional optional sites).
    PadRecentsBranchSite branches[kPadRecentsMaxBranchSites]{};
    size_t branch_count = 0u;

    // Direct isPad bool store sites (force x<rt> = x22 + #0x20 before original stur).
    PadRecentsStoreSite stores[kPadRecentsMaxStoreSites]{};
    size_t store_count = 0u;

    explicit operator bool() const {
        if (!screen_aware || !layout_config_ret || !refresh_layout_type ||
            !sync_recents_start || !sync_refresh_recents || !sync_cancel_fallback ||
            branch_count == 0u || branch_count > kPadRecentsMaxBranchSites ||
            store_count == 0u || store_count > kPadRecentsMaxStoreSites) {
            return false;
        }
        for (size_t i = 0u; i < branch_count; ++i) {
            if (!branches[i]) return false;
        }
        for (size_t i = 0u; i < store_count; ++i) {
            if (!stores[i]) return false;
        }
        return true;
    }
};

PadRecentsSites ResolvePadRecents(const Arm64DartEntryIndex& index, const char** why = nullptr);
bool InstallPadRecents(const IconHighlightImage& image, const PadRecentsSites& sites);
