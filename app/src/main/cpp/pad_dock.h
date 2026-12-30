// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_dart_entry_index.h"
#include "pad_dock_options.h"

struct PadDockFloatingSites {
    size_t addon_init = 0;           // B1: DockWindowAddon._waitForInitializationAndCreateWindow tbz w1, #4
    size_t addon_init_proceed = 0;   // Target of addon_init tbz
    uint32_t addon_init_word = 0;
    size_t create_window = 0;        // B2: GlobalHotseatWindowManager.createHotseatWindow tbz w1, #4, +0x20
    size_t safe_area = 0;            // B3: GestureTouchEventTracker.getSafeAreaHeight tbnz w0, #4, +0x50
    size_t skip_pre_start = 0;       // B4: GestureModeAppWidgetState._shouldSkipPreStart tbz w1, #4
    size_t skip_pre_start_check = 0; // Target of skip_pre_start tbz
    uint32_t skip_pre_start_word = 0;
    size_t start_app_mode = 0;       // B5: GestureModeAppWidgetState.startGestureAppMode tbz w1, #4
    size_t start_app_mode_defer = 0; // Target of start_app_mode tbz
    uint32_t start_app_mode_word = 0;
    size_t dock_exists = 0;          // B6: RemoteAnimationManager.dockExists tbnz w1, #4, +0x0c
    size_t has_floating = 0;         // B7: _dockHasFloatingWindow tbnz w1, #4, fallback (+0x0c or +0x64)
    size_t has_floating_fallback = 0;
    uint32_t has_floating_word = 0;
    size_t track_anim = 0;           // B8: FloatingDockAnimationTracker._shouldTrack tbnz w1, #4, +0x74
    size_t qs_horiz = 0;             // B9: GestureTouchEventTracker._isQuickSwitchHorizontalIntent tbz w1, #4, +0x14
    size_t qs_horiz_proceed = 0;     // Target of qs_horiz tbz
    uint32_t qs_horiz_word = 0;
    size_t qs_set = 0;               // B10: GestureGlobalController.isQuickSwitching= tbnz w1, #4, skip
    size_t qs_set_skip = 0;          // Target of qs_set tbnz
    uint32_t qs_set_word = 0;
    size_t non_gest = 0;             // Optional (9209+) B11: GestureModeAppWidgetState._isPadNonGestureTouch tbnz w1, #4, skip
    size_t non_gest_skip = 0;
    uint32_t non_gest_word = 0;
    size_t vel_enabled = 0;          // Optional (1029+) B12: GestureAnimVelocityTracker.isEnabled tbnz w2, #4, skip
    size_t vel_enabled_skip = 0;
    uint32_t vel_enabled_word = 0;
    size_t dock_gest = 0;            // B13: GlobalHotseatWindowManager.isDockGestureEnabled + 0x14 (tbnz w0, #4, +0x88)
    size_t apply_density_ret = 0;    // B3 caller that caches stock height
    size_t tap_down = 0;             // B14: onTapDown, raw pointer X
    size_t start_gest = 0;           // B15: onStartGesture, GestureSource selection
    uint32_t dc_slot_word = 0;
    uint32_t hr_field_word = 0;
    uint32_t rx_val_word = 0;
    uint32_t rot_field_word = 0;
    uint32_t tracker_field_word = 0;
    uint32_t dims_field_word = 0;
    uint32_t gmsm_slot_word = 0;     // Encoded: ldr x16, [x16, #GestureModeStateManager._instance]
    uint32_t gmsm_field_word = 0;    // Encoded: ldur w16, [x16, #shouldShowGestureModeAppWidget]
    // Optional atomic Phase B idle-guard subgroup (B16..B19): suppresses empty-_dirtyViewIds
    // compositing of the hidden (alpha == 0.0) Floating Dock overlay view.
    size_t create_win_hidden = 0;    // B16: createHotseatWindow mov x2, x0 before RxObjectMixin.value=
    size_t close_win_hidden = 0;     // B17: closeHotseatWindow unconditional join ldur x0, [x29, #-0x8]
    size_t set_alpha_hidden = 0;     // B18: setWindowAlpha ldur d0, [x29, #simm9] before BaseOverlayView.setAlpha
    uint32_t set_alpha_word = 0;     // Exact original ldur d0, [x29, #simm9] at B18
    size_t draw_frame_hidden = 0;    // B19: RendererBinding.drawFrame + 0x314 cbz x1, composite
    size_t draw_frame_composite = 0; // Decoded cbz x1 target (+0x364)
    size_t draw_frame_skip = 0;      // Decoded b.eq skip target (+0x3dc)
    uint32_t draw_frame_word = 0;    // Exact original cbz x1 word at B19
    uint32_t lmc_slot_word = 0;      // Encoded: ldr x16, [x16, #LauncherModeController._instance]
    uint32_t laptop_field_word = 0;  // Encoded: ldur w16, [x16, #isLaptopModeRx]
    uint32_t draw_fv_field_word = 0; // Encoded: ldur w16, [x16, #RenderView.flutterView] (0x5f or 0x6b)

    bool HasIdleGuard() const {
        return create_win_hidden && close_win_hidden && set_alpha_hidden && set_alpha_word &&
               draw_frame_hidden && draw_frame_composite && draw_frame_skip && draw_frame_word &&
               lmc_slot_word && laptop_field_word && draw_fv_field_word;
    }

    explicit operator bool() const {
        const bool non_gest_ok =
            non_gest == 0u || (non_gest_skip != 0u && non_gest_word != 0u);
        const bool vel_ok =
            vel_enabled == 0u || (vel_enabled_skip != 0u && vel_enabled_word != 0u);
        const bool idle_any =
            create_win_hidden || close_win_hidden || set_alpha_hidden || set_alpha_word ||
            draw_frame_hidden || draw_frame_composite || draw_frame_skip || draw_frame_word ||
            lmc_slot_word || laptop_field_word || draw_fv_field_word;
        const bool idle_ok = !idle_any || HasIdleGuard();
        return addon_init && addon_init_proceed && addon_init_word &&
               create_window && safe_area &&
               skip_pre_start && skip_pre_start_check && skip_pre_start_word &&
               start_app_mode && start_app_mode_defer && start_app_mode_word &&
               dock_exists && has_floating && has_floating_fallback && has_floating_word &&
               track_anim &&
               qs_horiz && qs_horiz_proceed && qs_horiz_word &&
               qs_set && qs_set_skip && qs_set_word &&
               dock_gest && gmsm_slot_word && gmsm_field_word &&
               apply_density_ret && tap_down && start_gest && dc_slot_word && hr_field_word &&
               rx_val_word && rot_field_word && tracker_field_word && dims_field_word &&
               non_gest_ok && vel_ok && idle_ok;
    }
};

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
    size_t check_tasks_changed = 0;
    uint32_t check_tasks_word = 0;
    size_t show_search = 0;       // DockFunctionIconAdapter.shouldShowSearch + 0x08 (sub x15, x15, #0x10)
    size_t show_xiaoai = 0;       // DockFunctionIconAdapter.shouldShowXiaoai + 0x08 (sub x15, x15, #0x8)
    size_t mount_closing = 0;     // HomePageState._realBuild.<closure> isPad tbnz before _hotseatLayerSlot(true)
    uint32_t mount_normal_word = 0;
    size_t mount_normal_skip = 0;
    size_t mount_normal = 0;      // HomePageState._realBuild.<closure> isPad tbnz before _hotseatLayerSlot(false)
    // Interaction, Hero animation, context-menu, uninstall-cancel & layout-polish sites.
    size_t handle_down = 0;       // _IconGestureWrapperState._handleDown tbnz after isInFoldDeviceLargeScreenMode
    size_t handle_down_skip = 0;  // Target of handle_down tbnz
    uint32_t handle_down_word = 0;
    size_t hit_test = 0;          // Optional (0308+): _IconGestureWrapperState._hitTestIconHot tbnz
    size_t hit_test_skip = 0;     // Target of hit_test tbnz (0 when hit_test == 0)
    uint32_t hit_test_word = 0;
    size_t build_tag = 0;         // SfAnimIconPreloader._buildTag tbnz w0, #4, +0x4c
    size_t start_app = 0;         // AppLauncherHelper.startApp ldur x<rt>, [x29, #-0x20]
    uint32_t start_app_word = 0;
    size_t start_app_pre = 0;     // AppLauncherHelper.startAppPreStartup ldur x2, [x29, #simm9]
    uint32_t start_app_pre_word = 0;
    size_t cell_width_fold = 0;   // ShortcutMenuUtils.obtainCellWidth tbz w0, #4, +0x1c
    size_t cell_width_pad = 0;    // ShortcutMenuUtils.obtainCellWidth tbnz w1, #4, +0x38
    size_t cancel_uninstall = 0;  // UninstallDialogGetxController.getDragSourceForCancelUninstall tbnz w0, #4, +0x20
    size_t calc_pre = 0;          // HotseatLayoutCalculator.calculate + 0x08c ldur d0, [x0, #7] (empty-recent pre-check)
    size_t calc_widen = 0;        // HotseatLayoutCalculator.calculate + 0x0e8 ldur w1, [x0, #0x6b] (Phone default cell width)
    size_t calc_height = 0;       // HotseatLayoutCalculator.calculate ldur x0, [x29, #-0x8] (vertical padding floor)
    size_t calc_hpad = 0;         // HotseatLayoutCalculator.calculate stur d6, [x29, #-0x28] (concentric outer padding)
    size_t calc_scaled_icon = 0;  // HotSeatsConstants2.calcScaledIconSize + 0xc4 mov v0.16b, v2.16b (icon size <= iconSize clamp)
    size_t handle_pan_down = 0;       // _IconGestureWrapperState._handlePanDown isPad tbnz w1, #4, skip
    size_t handle_pan_down_skip = 0;  // Target of handle_pan_down tbnz
    uint32_t handle_pan_down_word = 0;
    size_t ovl_hs_type = 0;           // _LauncherOverlayWidgetState._getHotseatLayer #1 isPad tbnz w1, #4, +0x0c
    size_t ovl_hs_skip = 0;           // _LauncherOverlayWidgetState._getHotseatLayer #2 isPad tbz w0, #4, shrink
    size_t ovl_hs_skip_target = 0;    // Target of ovl_hs_skip tbz
    uint32_t ovl_hs_skip_word = 0;
    size_t margin_bottom = 0;         // GridController.hotSeatsMarginBottom tail mov v0.16b, v2.16b (0x4ea21c40)
    size_t pair_in_dock = 0;          // AppLauncherHelper._isPairIconInDock + 0x54 isPad tbnz w1, #4, +0x0c
    // Optional, independently fail-closed Phase B sites (never invalidate Phase A).
    PadDockFloatingSites floating{};

    explicit operator bool() const {
        const bool hit_test_ok =
            hit_test == 0u || (hit_test_skip != 0u && hit_test_word != 0u);
        return ctrl_to && compute_show && show_normal && dispatch_tbnz && dispatch_phone &&
               dispatch_word && hs_is_pad && dc_is_pad && is_pad_hotseat && large_dock_item &&
               item_spacing && recommend_max && show_search && show_xiaoai &&
               mount_closing && mount_normal && mount_normal_word && mount_normal_skip &&
               handle_down && handle_down_skip && handle_down_word && hit_test_ok &&
               build_tag && start_app && start_app_word && start_app_pre && start_app_pre_word &&
               cell_width_fold && cell_width_pad && cancel_uninstall &&
               calc_pre && calc_widen && calc_height && calc_hpad && calc_scaled_icon &&
               handle_pan_down && handle_pan_down_skip && handle_pan_down_word &&
               ovl_hs_type && ovl_hs_skip && ovl_hs_skip_target && ovl_hs_skip_word &&
               margin_bottom && pair_in_dock;
    }
};

PadDockSites ResolvePadDock(const Arm64DartEntryIndex& index, const char** why = nullptr,
                            const char** floating_why = nullptr);
bool InstallPadDock(const IconHighlightImage& image, const PadDockSites& sites,
                    uint32_t bootstrap_options, uint32_t bootstrap_trigger_zone = 0u);

struct PadDockRecentMaxSites {
    size_t recommend_max = 0;
    size_t check_tasks_changed = 0;
    uint32_t check_tasks_word = 0;

    explicit operator bool() const {
        return recommend_max != 0u && (check_tasks_changed == 0u || check_tasks_word != 0u);
    }
};

PadDockRecentMaxSites ResolvePadDockRecentMax(const Arm64DartEntryIndex& index, const char** why = nullptr);
bool InstallPadDockRecentMax(const IconHighlightImage& image, const PadDockRecentMaxSites& sites,
                             uint32_t bootstrap_options, bool has_bootstrap);
