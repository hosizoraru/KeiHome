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

    // Phone MemoryInfoWidget top-start placement inside RecentsPageState.build.<Obx>:
    // aligns MemoryInfo vertically with the Pad Clear All pill on the start side (left in LTR,
    // right in RTL) in both portrait and landscape while preserving system
    // miui_recents_show_mem_info, AnimatedOpacity, and live toggle-OFF restoration.
    size_t mem_info_coords = 0u;         // stur d0, [x0, #0xf] (+4: ldur d0, [x29, #-0x48])
    size_t mem_info_side = 0u;           // stur w1, [x0, #0x17] (PositionedDirectional.end -> .start)

    // Landscape Recents adaptation on portrait-locked Phone launchers:
    //   - pad_ovl_vis: hide unrotated root RecentsPadButtonsOverlay in landscape (curRotation 1/3)
    //   - fold_clear_gate / fold_clear_coords: surface rotated RecentsClearAllButton inside
    //     RecentsPageState.build's rotated Stack in landscape only, aligned with MemoryInfo
    //   - recents_dock_hide: RecentsState.onEnter#hide (belowScreen when OFF or in landscape)
    size_t pad_ovl_vis = 0u;             // RecentsPadButtonsOverlay.<Obx> stur x0, [x29, #-0x18]
    PadRecentsBranchSite fold_clear_gate{};    // _buildFoldDockClearContainer.<Obx> tbnz w0, #4
    size_t fold_clear_coords = 0u;       // _buildFoldDockClearContainer stur d0, [x0, #0xf] (+4: ldur d0, [x29, #-0x70])
    PadRecentsBranchSite recents_dock_hide{};  // RecentsState.onEnter +0xd0 tbnz w0, #4, belowScreen
    uint32_t rc_rot_offset = 0u;         // RecentsViewController.curRotation field offset (0xff / 0x103)
    uint32_t rc_static_ldr = 0u;         // optional (1029+): ldr x16, [x16, #rc_slot] (RecentsViewController singleton)
    uint32_t rh_static_ldr = 0u;         // ldr x16, [x16, #rh_slot] (RotationHelper._instance)
    uint32_t rh_sentinel_ldr = 0u;       // ldr x17, [x27, #sentinel_off]

    // Standard tbz/tbnz branch sites (required + version-conditional optional sites).
    PadRecentsBranchSite branches[kPadRecentsMaxBranchSites]{};
    size_t branch_count = 0u;

    // Direct isPad bool store sites (force x<rt> = x22 + #0x20 before original stur).
    PadRecentsStoreSite stores[kPadRecentsMaxStoreSites]{};
    size_t store_count = 0u;

    explicit operator bool() const {
        if (!screen_aware || !layout_config_ret || !refresh_layout_type ||
            !sync_recents_start || !sync_refresh_recents || !sync_cancel_fallback ||
            !mem_info_coords || !mem_info_side || !pad_ovl_vis ||
            !fold_clear_gate || !fold_clear_coords || !recents_dock_hide ||
            rc_rot_offset == 0u || rh_static_ldr == 0u || rh_sentinel_ldr == 0u ||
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
