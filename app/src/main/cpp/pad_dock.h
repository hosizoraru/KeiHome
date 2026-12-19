// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"
#include "pad_dock_options.h"

struct PadDockSites {
    size_t ctrl_to = 0;           // HotseatLayerGetxController.to + 0x84 (tbz w1, #4, pad)
    size_t compute_show = 0;      // _HotseatLayerPadState._computeShouldShow + 0xf4 (tbnz w4, #4, check)
    size_t show_normal = 0;       // HotseatLayer._shouldShowHotseatNormal + 0xec (tbz w2, #4, false)
    size_t dispatch_tbnz = 0;     // WorkspaceDataDispatcher.dispatchToHotseat isFold tbnz
    size_t dispatch_phone = 0;    // Target of dispatch_tbnz (phone-only branch)
    uint32_t dispatch_word = 0;   // Exact original word at dispatch_tbnz
    size_t hs_is_pad = 0;         // HotSeatsConstants2.isPadModeDisplay + 0x04 (mov x29, x15)
    size_t dc_is_pad = 0;         // DeviceConfigExtension|isPadModeDisplay + 0x08 (sub x15, x15, #0x10)
    size_t is_pad_hotseat = 0;    // WidgetPositionUtil.isPadHotseatMode + 0x68 (tbnz w1, #4, fold)
    size_t large_dock_item = 0;   // ShortcutIconWidget._isLargeScreenDockItem + 0x80 (tbnz w0, #4, fold)
    size_t item_spacing = 0;      // HotSeatsConstants2.itemSpacing + 0x0c (tbnz w0, #4, +0x20)
    size_t recommend_max = 0;     // HotSeatsConstants2.recommendMaxCount tbz after isPadModeDisplay
    size_t show_search = 0;       // DockFunctionIconAdapter.shouldShowSearch + 0x08 (sub x15, x15, #0x10)
    size_t show_xiaoai = 0;       // DockFunctionIconAdapter.shouldShowXiaoai + 0x08 (sub x15, x15, #0x8)
    size_t mount_closing = 0;     // HomePageState._realBuild.<closure> isPad tbnz before _hotseatLayerSlot(true)
    size_t mount_normal = 0;      // HomePageState._realBuild.<closure> isPad tbnz before _hotseatLayerSlot(false)

    explicit operator bool() const {
        return ctrl_to && compute_show && show_normal && dispatch_tbnz && dispatch_phone &&
               dispatch_word && hs_is_pad && dc_is_pad && is_pad_hotseat && large_dock_item &&
               item_spacing && recommend_max && show_search && show_xiaoai &&
               mount_closing && mount_normal;
    }
};

PadDockSites ResolvePadDock(const Arm64DartEntryIndex& index, const char** why = nullptr);
bool InstallPadDock(const IconHighlightImage& image, const PadDockSites& sites,
                    uint32_t bootstrap_options);
