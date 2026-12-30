// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT bridges for HyperOS 4 Pad-style Dock and tablet recent count.
// Preserves all Dart ABI registers (x15/x22/x26/x27/x28) and NZCV on the inert path.
// All internal branches target local .L labels so .rodata.pad_dock is relocation-free.
.section .rodata.pad_dock,"a",%progbits
.balign 8

.global kh_pad_start, kh_pad_end
.global kh_pad_tablet_recent_ptr
.global kh_pad_tasks_hash, kh_pad_tasks_hash_orig, kh_pad_tasks_hash_resume
.global kh_pad_boot_ptr, kh_pad_opts_ptr, kh_pad_floating_boot_ptr
.global kh_pad_b14_tap_down, kh_pad_b14_resume, kh_pad_b14_dc_slot
.global kh_pad_b14_hr_field, kh_pad_b14_rx_val, kh_pad_b14_rot_field
.global kh_pad_b14_tracker_field, kh_pad_b14_dims_field, kh_pad_b15_start_gest
.global kh_pad_b15_fall, kh_pad_b15_normal, kh_pad_zone_ptr
.global kh_pad_allowed_ptr, kh_pad_density_ret

.global kh_pad_ctrl_to, kh_pad_ctrl_to_fall, kh_pad_ctrl_to_pad
.global kh_pad_compute_show, kh_pad_compute_show_true, kh_pad_compute_show_check
.global kh_pad_show_normal, kh_pad_show_normal_fall, kh_pad_show_normal_false
.global kh_pad_dispatch, kh_pad_dispatch_fold, kh_pad_dispatch_phone
.global kh_pad_hs_is_pad, kh_pad_hs_is_pad_orig
.global kh_pad_dc_is_pad, kh_pad_dc_is_pad_resume
.global kh_pad_hotseat_mode, kh_pad_hotseat_mode_true, kh_pad_hotseat_mode_fold
.global kh_pad_large_dock_item, kh_pad_large_dock_item_true, kh_pad_large_dock_item_fold
.global kh_pad_item_spacing, kh_pad_item_spacing_16, kh_pad_item_spacing_8
.global kh_pad_recommend_max, kh_pad_recommend_max_zero, kh_pad_recommend_max_pad
.global kh_pad_show_search, kh_pad_show_search_resume
.global kh_pad_show_xiaoai, kh_pad_show_xiaoai_resume
.global kh_pad_mount_closing, kh_pad_mount_closing_mount, kh_pad_mount_closing_skip
.global kh_pad_mount_normal, kh_pad_mount_normal_mount, kh_pad_mount_normal_skip
.global kh_pad_handle_down, kh_pad_handle_down_fall, kh_pad_handle_down_skip
.global kh_pad_hit_test, kh_pad_hit_test_fall, kh_pad_hit_test_skip
.global kh_pad_build_tag, kh_pad_build_tag_fall, kh_pad_build_tag_skip
.global kh_pad_start_app, kh_pad_start_app_true, kh_pad_start_app_orig, kh_pad_start_app_resume
.global kh_pad_start_app_pre, kh_pad_start_app_pre_orig, kh_pad_start_app_pre_resume
.global kh_pad_cell_width_fold, kh_pad_cell_width_fold_fall, kh_pad_cell_width_fold_pad
.global kh_pad_cell_width_pad, kh_pad_cell_width_pad_fall, kh_pad_cell_width_pad_skip
.global kh_pad_cancel_uninstall, kh_pad_cancel_uninstall_pad, kh_pad_cancel_uninstall_phone
.global kh_pad_calc_pre, kh_pad_calc_pre_resume
.global kh_pad_calc_widen, kh_pad_calc_widen_resume
.global kh_pad_calc_height, kh_pad_calc_height_resume
.global kh_pad_calc_hpad, kh_pad_calc_hpad_resume
.global kh_pad_calc_icon_clamp, kh_pad_calc_icon_clamp_resume
.global kh_pad_handle_pan_down, kh_pad_handle_pan_down_fall, kh_pad_handle_pan_down_skip
.global kh_pad_ovl_hs_type, kh_pad_ovl_hs_type_pad, kh_pad_ovl_hs_type_normal
.global kh_pad_ovl_hs_skip, kh_pad_ovl_hs_skip_fall, kh_pad_ovl_hs_skip_take
.global kh_pad_margin_bottom, kh_pad_margin_bottom_resume
.global kh_pad_pair_in_dock, kh_pad_pair_in_dock_true, kh_pad_pair_in_dock_fold
.global kh_pad_b1_addon_init, kh_pad_b1_addon_init_fall, kh_pad_b1_addon_init_proceed
.global kh_pad_b2_create_win, kh_pad_b2_create_win_fall, kh_pad_b2_create_win_proceed
.global kh_pad_b3_safe_area, kh_pad_b3_safe_area_fall, kh_pad_b3_safe_area_skip
.global kh_pad_b4_skip_pre, kh_pad_b4_skip_pre_fall, kh_pad_b4_skip_pre_check
.global kh_pad_b5_start_mode, kh_pad_b5_start_mode_fall, kh_pad_b5_start_mode_defer
.global kh_pad_b6_dock_exists, kh_pad_b6_dock_exists_fall, kh_pad_b6_dock_exists_skip
.global kh_pad_b7_has_floating, kh_pad_b7_has_floating_fall, kh_pad_b7_has_floating_fallback
.global kh_pad_b8_track_anim, kh_pad_b8_track_anim_fall, kh_pad_b8_track_anim_skip
.global kh_pad_b9_qs_horiz, kh_pad_b9_qs_horiz_fall, kh_pad_b9_qs_horiz_proceed
.global kh_pad_b10_qs_set, kh_pad_b10_qs_set_fall, kh_pad_b10_qs_set_skip
.global kh_pad_b11_non_gest, kh_pad_b11_non_gest_fall, kh_pad_b11_non_gest_skip
.global kh_pad_b12_vel_enabled, kh_pad_b12_vel_enabled_fall, kh_pad_b12_vel_enabled_skip
.global kh_pad_b13_dock_gest, kh_pad_b13_gmsm_slot, kh_pad_b13_gmsm_field
.global kh_pad_b13_dock_gest_fall, kh_pad_b13_dock_gest_false
.global kh_pad_hidden_view_ptr
.global kh_pad_b16_create_win, kh_pad_b16_lmc_slot, kh_pad_b16_laptop_field
.global kh_pad_b16_rx_val, kh_pad_b16_create_resume
.global kh_pad_b17_close_win, kh_pad_b17_close_resume
.global kh_pad_b18_set_alpha, kh_pad_b18_set_alpha_orig, kh_pad_b18_set_alpha_resume
.global kh_pad_b19_draw_frame, kh_pad_b19_fv_field
.global kh_pad_b19_composite, kh_pad_b19_nonempty, kh_pad_b19_skip

kh_pad_start:

// 1. HotseatLayerGetxController.to + 0x84: tbz w1, #4, pad_branch
kh_pad_ctrl_to:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lctrl_to_pad
    tbz w1, #4, .Lctrl_to_pad
kh_pad_ctrl_to_fall:
    nop
kh_pad_ctrl_to_pad:
.Lctrl_to_pad:
    nop

// 2. _HotseatLayerPadState._computeShouldShow + 0xf4: tbnz w4, #4, check_fold
kh_pad_compute_show:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lcompute_show_true
    tbnz w4, #4, .Lcompute_show_check
kh_pad_compute_show_true:
.Lcompute_show_true:
    nop
kh_pad_compute_show_check:
.Lcompute_show_check:
    nop

// 3. HotseatLayer._shouldShowHotseatNormal + 0xec: tbz w2, #4, return_false
kh_pad_show_normal:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lshow_normal_false
    tbz w2, #4, .Lshow_normal_false
kh_pad_show_normal_fall:
    nop
kh_pad_show_normal_false:
.Lshow_normal_false:
    nop

// 4. WorkspaceDataDispatcher.dispatchToHotseat isFold tbnz w1, #4, phone_only
kh_pad_dispatch:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Ldispatch_fold
    tbnz w1, #4, .Ldispatch_phone
kh_pad_dispatch_fold:
.Ldispatch_fold:
    nop
kh_pad_dispatch_phone:
.Ldispatch_phone:
    nop

// 5. HotSeatsConstants2.isPadModeDisplay + 0x04: mov x29, x15
kh_pad_hs_is_pad:
    mov x29, x15
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lhs_is_pad_orig
    add x0, x22, #0x20
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
kh_pad_hs_is_pad_orig:
.Lhs_is_pad_orig:
    nop

// 6. DeviceConfigExtension|isPadModeDisplay + 0x08: sub x15, x15, #0x10
kh_pad_dc_is_pad:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, 1f
    add x0, x22, #0x20
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
1:  sub x15, x15, #0x10
kh_pad_dc_is_pad_resume:
    nop

// 7. WidgetPositionUtil.isPadHotseatMode + 0x68: tbnz w1, #4, check_fold
kh_pad_hotseat_mode:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lhotseat_mode_true
    tbnz w1, #4, .Lhotseat_mode_fold
kh_pad_hotseat_mode_true:
.Lhotseat_mode_true:
    nop
kh_pad_hotseat_mode_fold:
.Lhotseat_mode_fold:
    nop

// 8. ShortcutIconWidget._isLargeScreenDockItem + 0x80: tbnz w0, #4, check_fold
kh_pad_large_dock_item:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Llarge_dock_item_true
    tbnz w0, #4, .Llarge_dock_item_fold
kh_pad_large_dock_item_true:
.Llarge_dock_item_true:
    nop
kh_pad_large_dock_item_fold:
.Llarge_dock_item_fold:
    nop

// 9. HotSeatsConstants2.itemSpacing + 0x0c: tbnz w0, #4, return_8
kh_pad_item_spacing:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, 2f
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbnz w16, #3, .Litem_spacing_8
    b .Litem_spacing_16
2:  tbnz w0, #4, .Litem_spacing_8
kh_pad_item_spacing_16:
.Litem_spacing_16:
    nop
kh_pad_item_spacing_8:
.Litem_spacing_8:
    nop

// 10. HotSeatsConstants2.recommendMaxCount tbz w0, #4, pad_branch
kh_pad_recommend_max:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, 1f
    ldr x16, .Ltablet_recent_ptr
    ldar w16, [x16]
    cbz w16, 3f
    tbnz w0, #4, .Lrecommend_max_zero
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    // Count 3 keeps the stock portrait QSB decision and the original w0.
    tbnz w16, #12, 2f
    tbnz w16, #13, 2f
    tbz w16, #1, 2f
    tbnz w16, #2, .Lrecommend_max_pad
    b 2f
1:  ldr x16, .Lopts_ptr
    ldr w16, [x16]
2:  ubfx x0, x16, #1, #2
    lsr w16, w16, #12
    bfi x0, x16, #2, #2
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
3:  tbz w0, #4, .Lrecommend_max_pad
kh_pad_recommend_max_zero:
.Lrecommend_max_zero:
    nop
kh_pad_recommend_max_pad:
.Lrecommend_max_pad:
    nop

// Both layouts overwrite x2 at +0x6c or +0x70. Keep the mixed hash within 30 bits.
kh_pad_tasks_hash:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, 1f
    ldr x16, .Ltablet_recent_ptr
    ldar w16, [x16]
    cbz w16, 2f
1:  ldr x16, .Lopts_ptr
    ldr w16, [x16]
    ubfx x2, x16, #12, #2
    ubfx x16, x16, #1, #2
    orr x16, x16, x2, lsl #2
    // Bijection over 0..10 mapping stock default 3 to 0 (no hash delta on default).
    eor w16, w16, #3
    eor x0, x0, x16, lsl #26
kh_pad_tasks_hash_orig:
2:  nop
kh_pad_tasks_hash_resume:
    nop

// 11. DockFunctionIconAdapter.shouldShowSearch + 0x08: sub x15, x15, #0x10
kh_pad_show_search:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, 5f
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbnz w16, #4, 4f
    add x0, x22, #0x30
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
4:  add x0, x22, #0x20
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
5:  sub x15, x15, #0x10
kh_pad_show_search_resume:
    nop

// 12. DockFunctionIconAdapter.shouldShowXiaoai + 0x08: sub x15, x15, #0x8
kh_pad_show_xiaoai:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, 7f
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbnz w16, #5, 6f
    add x0, x22, #0x30
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
6:  add x0, x22, #0x20
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
7:  sub x15, x15, #0x8
kh_pad_show_xiaoai_resume:
    nop

// 13. HomePageState._realBuild.<closure> isPad tbnz w1, #4, +0xa0 (dock folder closing slot)
kh_pad_mount_closing:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lmount_closing_mount
    tbnz w1, #4, .Lmount_closing_skip
kh_pad_mount_closing_mount:
.Lmount_closing_mount:
    nop
kh_pad_mount_closing_skip:
.Lmount_closing_skip:
    nop

// 14. HomePageState._realBuild.<closure> isPad tbnz w1, #4, +0xa0 (normal z-order slot)
kh_pad_mount_normal:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lmount_normal_mount
    tbnz w1, #4, .Lmount_normal_skip
kh_pad_mount_normal_mount:
.Lmount_normal_mount:
    nop
kh_pad_mount_normal_skip:
.Lmount_normal_skip:
    nop

// 15. _IconGestureWrapperState._handleDown tbnz w0, #4, skip (container-gated to -101..-106)
kh_pad_handle_down:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lhandle_down_fall
    tbnz w0, #4, .Lhandle_down_skip
kh_pad_handle_down_fall:
.Lhandle_down_fall:
    nop
kh_pad_handle_down_skip:
.Lhandle_down_skip:
    nop

// 16. _IconGestureWrapperState._hitTestIconHot tbnz w0, #4, skip (optional 0308+, container-gated)
kh_pad_hit_test:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lhit_test_fall
    tbnz w0, #4, .Lhit_test_skip
kh_pad_hit_test_fall:
.Lhit_test_fall:
    nop
kh_pad_hit_test_skip:
.Lhit_test_skip:
    nop

// 17. SfAnimIconPreloader._buildTag tbnz w0, #4, +0x4c (container-gated Dock_ Hero tag)
kh_pad_build_tag:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lbuild_tag_fall
    tbnz w0, #4, .Lbuild_tag_skip
kh_pad_build_tag_fall:
.Lbuild_tag_fall:
    nop
kh_pad_build_tag_skip:
.Lbuild_tag_skip:
    nop

// 18. AppLauncherHelper.startApp ldur x<rt>, [x29, #-0x20] feeding BOTH isDock and isRecentDock checks
kh_pad_start_app:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lstart_app_inert
kh_pad_start_app_true:
    add x0, x22, #0x20          // Installer patches rt to match ldur x<rt> (x0 or x4)
    b .Lstart_app_resume
.Lstart_app_inert:
kh_pad_start_app_orig:
    ldur x0, [x29, #-0x20]      // Installer patches exact original ldur x<rt>, [x29, #-0x20]
kh_pad_start_app_resume:
.Lstart_app_resume:
    nop

// 19. AppLauncherHelper.startAppPreStartup ldur x2, [x29, #simm9] after BL isInFoldDeviceLargeScreenMode
kh_pad_start_app_pre:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lstart_app_pre_orig
    add x0, x22, #0x20
.Lstart_app_pre_orig:
kh_pad_start_app_pre_orig:
    ldur x2, [x29, #-0x8]       // Installer patches exact original ldur x2, [x29, #simm9]
kh_pad_start_app_pre_resume:
    nop

// 20. ShortcutMenuUtils.obtainCellWidth tbz w0, #4, +0x1c (container already verified in -101..-106)
kh_pad_cell_width_fold:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lcell_width_fold_pad
    tbz w0, #4, .Lcell_width_fold_pad
kh_pad_cell_width_fold_fall:
    nop
kh_pad_cell_width_fold_pad:
.Lcell_width_fold_pad:
    nop

// 21. ShortcutMenuUtils.obtainCellWidth tbnz w1, #4, +0x38 (select PadNew scaled cellWidth)
kh_pad_cell_width_pad:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lcell_width_pad_fall
    tbnz w1, #4, .Lcell_width_pad_skip
kh_pad_cell_width_pad_fall:
.Lcell_width_pad_fall:
    nop
kh_pad_cell_width_pad_skip:
.Lcell_width_pad_skip:
    nop

// 22. UninstallDialogGetxController.getDragSourceForCancelUninstall tbnz w0, #4, +0x20
kh_pad_cancel_uninstall:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lcancel_uninstall_pad
    tbnz w0, #4, .Lcancel_uninstall_phone
kh_pad_cancel_uninstall_pad:
.Lcancel_uninstall_pad:
    nop
kh_pad_cancel_uninstall_phone:
.Lcancel_uninstall_phone:
    nop

// 23. HotseatLayoutCalculator.calculate Site A: ldur x0, [x29, #-0x8]
// Live-configurable vertical padding floor (bits 6..7: 0=11dp, 1=8dp, 2=14dp, 3=system).
// When bit 14 (emptyRecentFallback) is enabled, clamp calculate()'s inline scaledIcon (d6)
// <= iconSize ([fp-0x28]) so vPad/cellSideGap/cornerRadius match calcScaledIconSize's clamp.
// d1 and NZCV are dead at entry (d1 overwritten by fmov #16.0); d4=scaledCellH, d6=scaledIcon.
kh_pad_calc_height:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lcalc_height_done
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbz w16, #14, .Lcalc_height_pad
    ldur d1, [x29, #-0x28]
    fminnm d6, d6, d1
.Lcalc_height_pad:
    ubfx w16, w16, #6, #2
    cmp w16, #3
    b.eq .Lcalc_height_done
    fmov d1, #22.0              // 0 = standard (11 dp * 2)
    cmp w16, #1
    b.ne .Lcalc_height_check_spacious
    fmov d1, #16.0              // 1 = compact (8 dp * 2)
    b .Lcalc_height_apply
.Lcalc_height_check_spacious:
    cmp w16, #2
    b.ne .Lcalc_height_apply
    fmov d1, #28.0              // 2 = spacious (14 dp * 2)
.Lcalc_height_apply:
    fadd d1, d6, d1             // targetH = scaledIcon + 2 * minVPad
    fmax d4, d4, d1             // scaledCellH = max(scaledCellH, targetH)
    stur d4, [x29, #-0x40]      // keep saved Size.height in sync
.Lcalc_height_done:
    ldur x0, [x29, #-0x8]
kh_pad_calc_height_resume:
    nop

// 24. HotseatLayoutCalculator.calculate Site B: stur d6, [x29, #-0x28]
// Match outer horizontal glass margin (cellSideGap + bgPaddingH) to vPad (d7) for 4-sided concentric pill.
// When bit 14 actively widened scaledCellW (d5 > defaultIconSize.width), clamp bgPaddingH = max(0, vPad - cellSideGap)
// across all pillPadding modes (including SYSTEM) so W_bg stays strictly within targetBudget.
// d3, x16, x17 and NZCV are dead at entry (immediately followed by BL Size allocator).
kh_pad_calc_hpad:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lcalc_hpad_done
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbz w16, #14, .Lcalc_hpad_normal
    ldur x17, [x29, #-0x10]     // defaultIconSize (Size)
    ldur d3, [x17, #7]          // defaultIconSize.width
    fcmp d5, d3
    b.le .Lcalc_hpad_normal     // not widened (or NaN) -> keep normal Pad Dock hpad
    fsub d3, d7, d6             // vPad - cellSideGap
    eor v6.16b, v6.16b, v6.16b  // 0.0
    fmaxnm d6, d3, d6           // max(0.0, vPad - cellSideGap)
    b .Lcalc_hpad_done
.Lcalc_hpad_normal:
    ubfx w16, w16, #6, #2
    cmp w16, #3
    b.eq .Lcalc_hpad_done
    fsub d3, d7, d6             // neededBgPaddingH = vPad - cellSideGap
    fmax d6, d6, d3             // bgPaddingH = max(cellSideGap, vPad - cellSideGap)
.Lcalc_hpad_done:
    stur d6, [x29, #-0x28]
kh_pad_calc_hpad_resume:
    nop

// 29. HotseatLayoutCalculator.calculate + 0x08c: ldur d0, [x0, #7] (0xfc407000).
// Stashes packed (uint32 n << 32 | float32_bits(targetBudget)) into unboxed [x29, #-0x40]
// when bit 14 is enabled, no divider/QSB is active, and 2 <= n <= 16 (itemsW == n * defaultW).
// Inert path (boot_active == 0) never writes the caller stack; d0 is preserved as totalOffset.
kh_pad_calc_pre:
    ldur d0, [x0, #7]
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lcalc_pre_resume
    stur xzr, [x29, #-0x40]
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbz w16, #14, .Lcalc_pre_resume
    fcmp d0, #0.0               // totalOffset == 0.0 iff no divider (0 recent/relay items)
    b.ne .Lcalc_pre_resume
    ldur d1, [x29, #-0x38]      // qsbReservedWidth == 0.0
    fcmp d1, #0.0
    b.ne .Lcalc_pre_resume
    ldur d2, [x29, #-0x28]      // defaultW (finite & > 0)
    fmov x16, d2
    ubfx x16, x16, #52, #11
    cmp x16, #0x7ff
    b.eq .Lcalc_pre_resume
    fcmp d2, #0.0
    b.le .Lcalc_pre_resume
    ldur d1, [x29, #-0x20]      // n * defaultW (finite & > 0)
    fmov x16, d1
    ubfx x16, x16, #52, #11
    cmp x16, #0x7ff
    b.eq .Lcalc_pre_resume
    fcmp d1, #0.0
    b.le .Lcalc_pre_resume
    fdiv d3, d1, d2
    frintn d3, d3
    fmov x16, d3
    ubfx x16, x16, #52, #11
    cmp x16, #0x7ff
    b.eq .Lcalc_pre_resume
    fmov d1, #2.0
    fcmp d3, d1
    b.lt .Lcalc_pre_resume
    fmov d1, #16.0
    fcmp d3, d1
    b.gt .Lcalc_pre_resume
    fcvtzs w17, d3              // w17 = integer n in [2..16]
    ldur d1, [x29, #-0x30]      // maxWidth (= screenWidth - 10.0)
    fmov x16, d1
    ubfx x16, x16, #52, #11
    cmp x16, #0x7ff
    b.eq .Lcalc_pre_resume
    fmov d2, #4.0
    fsub d1, d1, d2             // targetBudget = maxWidth - 4.0 (= screenWidth - 14.0)
    fcmp d1, #0.0
    b.le .Lcalc_pre_resume
    fcvt s1, d1
    fmov w16, s1
    ubfx w16, w16, #23, #8
    cmp w16, #0xff              // reject float32 overflow/NaN
    b.eq .Lcalc_pre_resume
    fmov w16, s1
    bfi x16, x17, #32, #32
    stur x16, [x29, #-0x40]
kh_pad_calc_pre_resume:
.Lcalc_pre_resume:
    nop

// 30. HotseatLayoutCalculator.calculate + 0x0e8: ldur w1, [x0, #0x6b] (0xb846b001).
// Widens scaledCellW ([fp-0x20]) toward Phone dockCellWidth ([x0, #0x2b]) while enforcing
// W_bg = max(n*w, (n-1)*w + iconSize + 2*vPad) <= targetBudget. Never shrinks below baseScaledCellW.
// Preserves x0; d0..d5, x1, x16, x17 and NZCV are dead at entry.
kh_pad_calc_widen:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lcalc_widen_done
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbz w16, #14, .Lcalc_widen_done
    ldur x17, [x29, #-0x40]
    cbz x17, .Lcalc_widen_done
    ldur d2, [x29, #-0x30]      // scale == 1.0 (unshrunk)
    fmov d3, #1.0
    fcmp d2, d3
    b.ne .Lcalc_widen_done
    ldur d2, [x0, #0x2b]        // GridConfig.cellWidth (Phone dockCellWidth)
    fmov x1, d2
    ubfx x1, x1, #52, #11
    cmp x1, #0x7ff
    b.eq .Lcalc_widen_done
    fcmp d2, #0.0
    b.le .Lcalc_widen_done
    ldur w1, [x0, #0x6b]        // GridConfig.iconMetrics
    add x1, x1, x28, lsl #32
    ldur d3, [x1, #0x17]        // iconSize
    fmov x1, d3
    ubfx x1, x1, #52, #11
    cmp x1, #0x7ff
    b.eq .Lcalc_widen_done
    fcmp d3, #0.0
    b.le .Lcalc_widen_done
    ldur x1, [x29, #-0x10]      // defaultIconSize (Size)
    ldur d4, [x1, #0xf]         // defaultH (== scaledCellH at scale == 1.0)
    fmov x1, d4
    ubfx x1, x1, #52, #11
    cmp x1, #0x7ff
    b.eq .Lcalc_widen_done
    fsub d4, d4, d3             // defaultH - iconSize
    eor v5.16b, v5.16b, v5.16b
    fmaxnm d4, d4, d5           // max(defaultH - iconSize, 0.0)
    ubfx w1, w16, #6, #2        // pillPadding bits 6..7
    cmp w1, #3
    b.eq .Lcalc_widen_vpad_ready
    fmov d5, #22.0              // standard: 2 * 11dp
    cmp w1, #1
    b.ne .Lcalc_widen_chk_spacious
    fmov d5, #16.0              // compact: 2 * 8dp
    b .Lcalc_widen_vpad_max
.Lcalc_widen_chk_spacious:
    cmp w1, #2
    b.ne .Lcalc_widen_vpad_max
    fmov d5, #28.0              // spacious: 2 * 14dp
.Lcalc_widen_vpad_max:
    fmaxnm d4, d4, d5           // d4 = 2 * vPad_est
.Lcalc_widen_vpad_ready:
    fmov s1, w17
    fcvt d1, s1                 // d1 = targetBudget
    lsr x16, x17, #32           // n in [2..16]
    scvtf d5, w16
    fdiv d0, d1, d5             // bound1 = targetBudget / n
    fsub d1, d1, d3             // targetBudget - iconSize
    fsub d1, d1, d4             // targetBudget - iconSize - 2 * vPad_est
    fcmp d1, #0.0
    b.le .Lcalc_widen_done
    sub w16, w16, #1            // n - 1 >= 1
    scvtf d5, w16
    fdiv d1, d1, d5             // bound2
    fminnm d0, d0, d1           // maxAllowedW = min(bound1, bound2)
    fminnm d0, d0, d2           // targetCellW = min(dockCellWidth, maxAllowedW)
    ldur d1, [x29, #-0x20]      // baseScaledCellW
    fcmp d0, d1
    b.le .Lcalc_widen_done
    stur d0, [x29, #-0x20]
.Lcalc_widen_done:
    ldur w1, [x0, #0x6b]
kh_pad_calc_widen_resume:
    nop

// 31. HotSeatsConstants2.calcScaledIconSize + 0xc4: mov v0.16b, v2.16b (0x4ea21c40).
// Clamps returned icon size <= iconSize ([x29, #-0x10]) when bit 14 is on so widened cells
// keep 100% crisp Phone icon artwork without upscaling icons, folders, or drag previews.
// d0/d1/x16 are dead right before epilogue ret; NZCV preserved cleanly.
kh_pad_calc_icon_clamp:
    mov v0.16b, v2.16b
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lcalc_icon_clamp_resume
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    tbz w16, #14, .Lcalc_icon_clamp_resume
    ldur d1, [x29, #-0x10]
    fminnm d0, d0, d1
kh_pad_calc_icon_clamp_resume:
.Lcalc_icon_clamp_resume:
    nop

// 25. _IconGestureWrapperState._handlePanDown: tbnz w1, #4, skip (container-gated -101..-106)
kh_pad_handle_pan_down:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lhandle_pan_down_fall
    tbnz w1, #4, .Lhandle_pan_down_skip
kh_pad_handle_pan_down_fall:
.Lhandle_pan_down_fall:
    nop
kh_pad_handle_pan_down_skip:
.Lhandle_pan_down_skip:
    nop

// 26. _LauncherOverlayWidgetState._getHotseatLayer #1: tbnz w1, #4, +0x0c (HotseatType.pad)
kh_pad_ovl_hs_type:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lovl_hs_type_pad
    tbnz w1, #4, .Lovl_hs_type_normal
kh_pad_ovl_hs_type_pad:
.Lovl_hs_type_pad:
    nop
kh_pad_ovl_hs_type_normal:
.Lovl_hs_type_normal:
    nop

// 27. _LauncherOverlayWidgetState._getHotseatLayer #2: tbz w0, #4, shrink (skip duplicate Phone HotseatLayer)
kh_pad_ovl_hs_skip:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lovl_hs_skip_take
    tbz w0, #4, .Lovl_hs_skip_take
kh_pad_ovl_hs_skip_fall:
    nop
kh_pad_ovl_hs_skip_take:
.Lovl_hs_skip_take:
    nop

// ---- Phase B: In-app Floating Dock (B1 initializes DockStateManager for Phase A too; B2..B12 strictly Floating Dock) ----

// B1. DockWindowAddon._waitForInitializationAndCreateWindow: tbz w1, #4, proceed
// Gated by kh_pad_dock_boot_active so DockStateManager initializes even when Floating Dock
// is off (createHotseatWindow in B2 remains strictly gated by kh_pad_dock_floating_boot_active).
kh_pad_b1_addon_init:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb1_proceed
    tbz w1, #4, .Lb1_proceed
kh_pad_b1_addon_init_fall:
    nop
kh_pad_b1_addon_init_proceed:
.Lb1_proceed:
    nop

// B2. GlobalHotseatWindowManager.createHotseatWindow: tbz w1, #4, +0x20
kh_pad_b2_create_win:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb2_proceed
    tbz w1, #4, .Lb2_proceed
kh_pad_b2_create_win_fall:
    nop
kh_pad_b2_create_win_proceed:
.Lb2_proceed:
    nop

// B3. GestureTouchEventTracker.getSafeAreaHeight: tbnz w0, #4, +0x50
kh_pad_b3_safe_area:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb3_stock
    ldr x16, .Lzone_ptr
    ldar w16, [x16]
    tbnz w16, #20, .Lb3_skip
    // Density initialization caches this height for later gestures.
    ldr x16, [x29, #8]
    ldr x17, .Ldensity_ret
    eor x16, x16, x17
    cbnz x16, .Lb3_fall
    b .Lb3_skip
.Lb3_stock:
    tbnz w0, #4, .Lb3_skip
kh_pad_b3_safe_area_fall:
.Lb3_fall:
    nop
kh_pad_b3_safe_area_skip:
.Lb3_skip:
    nop

// B4. GestureModeAppWidgetState._shouldSkipPreStart: tbz w1, #4, check_range
kh_pad_b4_skip_pre:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, 1f
    ldr x16, .Lzone_ptr
    ldar w16, [x16]
    tbz w16, #20, .Lb4_check
1:
    tbz w1, #4, .Lb4_check
kh_pad_b4_skip_pre_fall:
    nop
kh_pad_b4_skip_pre_check:
.Lb4_check:
    nop

// B5. GestureModeAppWidgetState.startGestureAppMode: tbz w1, #4, defer_check
kh_pad_b5_start_mode:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, 1f
    ldr x16, .Lzone_ptr
    ldar w16, [x16]
    tbz w16, #20, .Lb5_defer
1:
    tbz w1, #4, .Lb5_defer
kh_pad_b5_start_mode_fall:
    nop
kh_pad_b5_start_mode_defer:
.Lb5_defer:
    nop

// B6. RemoteAnimationManager.dockExists: tbnz w1, #4, +0x0c
kh_pad_b6_dock_exists:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb6_fall
    tbnz w1, #4, .Lb6_skip
kh_pad_b6_dock_exists_fall:
.Lb6_fall:
    nop
kh_pad_b6_dock_exists_skip:
.Lb6_skip:
    nop

// B7. _dockHasFloatingWindow: tbnz w1, #4, fallback (+0x0c or +0x64)
kh_pad_b7_has_floating:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb7_fall
    tbnz w1, #4, .Lb7_fallback
kh_pad_b7_has_floating_fall:
.Lb7_fall:
    nop
kh_pad_b7_has_floating_fallback:
.Lb7_fallback:
    nop

// B8. FloatingDockAnimationTracker._shouldTrack: tbnz w1, #4, +0x74
kh_pad_b8_track_anim:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb8_fall
    tbnz w1, #4, .Lb8_skip
kh_pad_b8_track_anim_fall:
.Lb8_fall:
    nop
kh_pad_b8_track_anim_skip:
.Lb8_skip:
    nop

// B9. GestureTouchEventTracker._isQuickSwitchHorizontalIntent: tbz w1, #4, +0x14
kh_pad_b9_qs_horiz:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb9_proceed
    tbz w1, #4, .Lb9_proceed
kh_pad_b9_qs_horiz_fall:
    nop
kh_pad_b9_qs_horiz_proceed:
.Lb9_proceed:
    nop

// B10. GestureGlobalController.isQuickSwitching=: tbnz w1, #4, skip
kh_pad_b10_qs_set:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb10_fall
    tbnz w1, #4, .Lb10_skip
kh_pad_b10_qs_set_fall:
.Lb10_fall:
    nop
kh_pad_b10_qs_set_skip:
.Lb10_skip:
    nop

// B11. GestureModeAppWidgetState._isPadNonGestureTouch (optional 9209+): tbnz w1, #4, skip
kh_pad_b11_non_gest:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb11_fall
    tbnz w1, #4, .Lb11_skip
kh_pad_b11_non_gest_fall:
.Lb11_fall:
    nop
kh_pad_b11_non_gest_skip:
.Lb11_skip:
    nop

// B12. GestureAnimVelocityTracker.isEnabled (optional 1029+): tbnz w2, #4, skip
kh_pad_b12_vel_enabled:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbnz w16, .Lb12_fall
    tbnz w2, #4, .Lb12_skip
kh_pad_b12_vel_enabled_fall:
.Lb12_fall:
    nop
kh_pad_b12_vel_enabled_skip:
.Lb12_skip:
    nop

// B13. GlobalHotseatWindowManager.isDockGestureEnabled + 0x14: tbnz w0, #4, +0x88
// When Floating Dock Phase B is boot-active on Phone, restrict isDockGestureEnabled()
// to in-app mode (GestureModeStateManager._instance.shouldShowGestureModeAppWidget == true).
// On Desktop/Recents (shouldShowGestureModeAppWidget == false), return false so Home->Recents
// gestures use stock Phone safe-area thresholds instead of the ~204dp floating-dock dead zone.
kh_pad_b13_dock_gest:
    tbnz w0, #4, .Lb13_false
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb13_fall
    ldr x16, .Lzone_ptr
    ldar w16, [x16]
    tbnz w16, #20, .Lb13_false
    ldr x16, [x26, #0x78]
    cbz x16, .Lb13_false
kh_pad_b13_gmsm_slot:
    nop
    cmp w16, w22
    b.eq .Lb13_false
    ldr x17, [x27, #0x40]
    cmp w16, w17
    b.eq .Lb13_false
    tbz x16, #0, .Lb13_false
kh_pad_b13_gmsm_field:
    nop
    tbnz w16, #4, .Lb13_false
kh_pad_b13_dock_gest_fall:
.Lb13_fall:
    nop
kh_pad_b13_dock_gest_false:
.Lb13_false:
    nop

// B14. Latch one decision before initTouchRange. Only dereference tagged,
// initialized objects. Compressed fields use the heap base supplied by x28.
.macro check_object fail
    cmp w16, w22
    b.eq \fail
    cmp w16, w12
    b.eq \fail
    tbz w16, #0, \fail
.endm

kh_pad_b14_tap_down:
    ldur d0, [x0, #7]
    stp x16, x17, [x15, #-16]!
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb14_done
    ldr x16, .Lzone_ptr
    ldar w17, [x16]
    cbz w17, .Lb14_done
    mrs x11, nzcv
    and w13, w17, #0xfffff
    cbz w13, .Lb14_invalid
    mov w17, w13
    ldr x12, [x27, #0x40]
    ldur x16, [x29, #-0x10]
    check_object .Lb14_invalid
kh_pad_b14_rot_field:
    nop
    cmp w16, w22
    b.eq .Lb14_invalid
    cmp w16, w12
    b.eq .Lb14_invalid
    asr w14, w16, #1
    tbz w16, #0, 1f
    add x16, x16, x28, lsl #32
    ldur x14, [x16, #7]
1:
    ldur x16, [x29, #-0x10]
kh_pad_b14_tracker_field:
    nop
    check_object .Lb14_invalid
    add x16, x16, x28, lsl #32
kh_pad_b14_dims_field:
    nop
    check_object .Lb14_invalid
    add x16, x16, x28, lsl #32
    ldur d1, [x16, #7]
    ldur d2, [x16, #0xf]
    fcmp d1, #0.0
    b.le .Lb14_invalid
    fcmp d2, #0.0
    b.le .Lb14_invalid
    fmaxnm d3, d1, d2
    fminnm d1, d1, d2
    fmov x16, d3
    lsr x16, x16, #52
    cmp x16, #0x7ff
    b.eq .Lb14_invalid
    cmp x14, #1
    b.eq .Lb14_landscape
    cmp x14, #3
    b.ne .Lb14_bin
.Lb14_landscape:
    fmov d1, d3
    lsr w17, w17, #10
    ldr x16, [x26, #0x78]
    cbz x16, .Lb14_fixed
kh_pad_b14_dc_slot:
    nop
    check_object .Lb14_fixed
kh_pad_b14_hr_field:
    nop
    check_object .Lb14_fixed
    add x16, x16, x28, lsl #32
kh_pad_b14_rx_val:
    nop
    check_object .Lb14_fixed
    tbz w16, #4, .Lb14_bin
.Lb14_fixed:
    ldur d0, [x0, #0xf]
    cmp x14, #1
    b.eq .Lb14_bin
    fsub d0, d1, d0
.Lb14_bin:
    fmov x16, d0
    ubfx x16, x16, #52, #11
    cmp x16, #0x7ff
    b.eq .Lb14_invalid
    fmov d2, #10.0
    fmul d0, d0, d2
    fdiv d0, d0, d1
    // Unsigned conversion floors positives and saturates negatives to zero.
    fcvtzu w16, d0
    mov w12, #9
    cmp w16, w12
    csel w16, w16, w12, lo
    lsr w17, w17, w16
    and w17, w17, #1
    b .Lb14_store
.Lb14_invalid:
    mov w17, #0
.Lb14_store:
    // Publish bit 20 (blocked) only if the 20-bit trigger zone has not changed concurrently.
    orr w14, w13, w17, lsl #20
    ldr x16, .Lzone_ptr
1:
    ldaxr w12, [x16]
    and w17, w12, #0xfffff
    cmp w17, w13
    b.ne 2f
    stlxr w17, w14, [x16]
    cbnz w17, 1b
    b 3f
2:
    clrex
3:
    msr nzcv, x11
    ldur d0, [x0, #7]
.Lb14_done:
    ldp x16, x17, [x15], #16
kh_pad_b14_resume:
    nop

// B15. Fall through to splitSingleSide for blocked gestures.
kh_pad_b15_start_gest:
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, 1f
    ldr x16, .Lzone_ptr
    ldar w16, [x16]
    tbnz w16, #20, .Lb15_fall
1:
    tbnz w0, #4, .Lb15_normal
kh_pad_b15_fall:
.Lb15_fall:
    nop
kh_pad_b15_normal:
.Lb15_normal:
    nop

// B16. GlobalHotseatWindowManager.createHotseatWindow: mov x2, x0 before RxObjectMixin.value=.
// Seeds g_pad_dock_hidden_view_id with the new OverlayViewLight.viewId (> 0) only when
// LauncherModeController.isLaptopMode == false (initial alpha == 0.0); clears to 0 otherwise.
// Running before RxObjectMixin.value= guarantees synchronous GetX listeners calling setWindowAlpha win.
kh_pad_b16_create_win:
    mov x2, x0
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb16_create_resume
    ldr x17, [x27, #0x40]
    ldr x16, [x26, #0x78]
    cbz x16, .Lb16_create_clear
kh_pad_b16_lmc_slot:
    nop
    cmp w16, w22
    b.eq .Lb16_create_clear
    cmp w16, w17
    b.eq .Lb16_create_clear
    tbz x16, #0, .Lb16_create_clear
kh_pad_b16_laptop_field:
    nop
    cmp w16, w22
    b.eq .Lb16_create_clear
    cmp w16, w17
    b.eq .Lb16_create_clear
    tbz x16, #0, .Lb16_create_clear
    add x16, x16, x28, lsl #32
kh_pad_b16_rx_val:
    nop
    cmp w16, w22
    b.eq .Lb16_create_clear
    cmp w16, w17
    b.eq .Lb16_create_clear
    tbz x16, #0, .Lb16_create_clear
    tbz w16, #4, .Lb16_create_clear
    cmp w0, w22
    b.eq .Lb16_create_clear
    cmp w0, w17
    b.eq .Lb16_create_clear
    tbz x0, #0, .Lb16_create_clear
    ldur x16, [x0, #7]
    cmp x16, #0
    csel x17, x16, xzr, gt
    b .Lb16_create_store
.Lb16_create_clear:
    mov x17, #0
.Lb16_create_store:
    ldr x16, .Lhidden_view_ptr
    stlr x17, [x16]
kh_pad_b16_create_resume:
.Lb16_create_resume:
    nop

// B17. GlobalHotseatWindowManager.closeHotseatWindow: unconditional join ldur x0, [x29, #-0x8].
// Always clears g_pad_dock_hidden_view_id to prevent stale viewId reuse by other overlays.
kh_pad_b17_close_win:
    ldur x0, [x29, #-0x8]
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb17_close_resume
    ldr x16, .Lhidden_view_ptr
    stlr xzr, [x16]
kh_pad_b17_close_resume:
.Lb17_close_resume:
    nop

// B18. GlobalHotseatWindowManager.setWindowAlpha: ldur d0, [x29, #simm9] before BaseOverlayView.setAlpha.
// Records viewId (> 0) only when alpha == 0.0 (exact match with BaseOverlayView.setAlpha's [0.0, 1.0] gate);
// any >0, <0, or NaN alpha clears to 0 (fail-open).
kh_pad_b18_set_alpha:
kh_pad_b18_set_alpha_orig:
    nop
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb18_set_alpha_resume
    mov x17, #0
    fcmp d0, #0.0
    b.ne .Lb18_set_alpha_store
    ldr x16, [x27, #0x40]
    cmp w1, w22
    b.eq .Lb18_set_alpha_store
    cmp w1, w16
    b.eq .Lb18_set_alpha_store
    tbz x1, #0, .Lb18_set_alpha_store
    ldur x16, [x1, #7]
    cmp x16, #0
    csel x17, x16, xzr, gt
.Lb18_set_alpha_store:
    ldr x16, .Lhidden_view_ptr
    stlr x17, [x16]
kh_pad_b18_set_alpha_resume:
.Lb18_set_alpha_resume:
    nop

// B19. RendererBinding.drawFrame + 0x314: cbz x1, composite.
// Hot path (_dirtyViewIds non-empty) exits in 1 instruction with zero memory loads or NZCV writes.
// On empty _dirtyViewIds, skips compositeFrame only for the hidden Floating Dock overlay viewId (> 0).
kh_pad_b19_draw_frame:
    cbnz x1, .Lb19_nonempty
    ldr x16, .Lfloating_boot_ptr
    ldr w16, [x16]
    cbz w16, .Lb19_composite
    ldr x16, .Lhidden_view_ptr
    ldar x16, [x16]
    cbz x16, .Lb19_composite
    ldr x17, [x27, #0x40]
    ldur x16, [x29, #-0x80]
    cmp w16, w22
    b.eq .Lb19_composite
    cmp w16, w17
    b.eq .Lb19_composite
    tbz x16, #0, .Lb19_composite
kh_pad_b19_fv_field:
    nop
    cmp w16, w22
    b.eq .Lb19_composite
    cmp w16, w17
    b.eq .Lb19_composite
    tbz x16, #0, .Lb19_composite
    add x16, x16, x28, lsl #32
    ldur x16, [x16, #7]
    ldr x17, .Lhidden_view_ptr
    ldar x17, [x17]
    cbz x17, .Lb19_composite
    cmp x16, x17
    b.eq .Lb19_skip
kh_pad_b19_composite:
.Lb19_composite:
    nop
kh_pad_b19_nonempty:
.Lb19_nonempty:
    nop
kh_pad_b19_skip:
.Lb19_skip:
    nop


// 27. GridController.hotSeatsMarginBottom tail: mov v0.16b, v2.16b (0x4ea21c40).
// Adds live dp offset from options bits 9..11 (0=0, 1=-8, 2=-4, 3=+4, 4=+8, 5=+12, 6=+16, 7=+20),
// clamped >= 0.0 via fmaxnm. Zero NZCV changes; d1/x16/x17 are dead before epilogue ret.
kh_pad_margin_bottom:
    mov v0.16b, v2.16b
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbz w16, .Lmargin_bottom_resume
    ldr x16, .Lopts_ptr
    ldr w16, [x16]
    ubfx w16, w16, #9, #3
    cbz w16, .Lmargin_bottom_resume
    adr x17, .Lmargin_lut
    ldrsb w16, [x17, x16]
    scvtf d1, w16
    fadd d0, d0, d1
    eor v1.16b, v1.16b, v1.16b
    fmaxnm d0, d0, d1
kh_pad_margin_bottom_resume:
.Lmargin_bottom_resume:
    nop

// 28. AppLauncherHelper._isPairIconInDock + 0x54: tbnz w1, #4, +0x0c (isPad -> Pair hero animation).
kh_pad_pair_in_dock:
    ldr x16, .Lboot_ptr
    ldr w16, [x16]
    cbnz w16, .Lpair_in_dock_true
    tbnz w1, #4, .Lpair_in_dock_fold
kh_pad_pair_in_dock_true:
.Lpair_in_dock_true:
    nop
kh_pad_pair_in_dock_fold:
.Lpair_in_dock_fold:
    nop

.balign 8
.Lmargin_lut:
    .byte 0, -8, -4, 4, 8, 12, 16, 20
kh_pad_tablet_recent_ptr:
.Ltablet_recent_ptr:
    .quad 0
kh_pad_boot_ptr:
.Lboot_ptr:
    .quad 0
kh_pad_opts_ptr:
.Lopts_ptr:
    .quad 0
kh_pad_floating_boot_ptr:
.Lfloating_boot_ptr:
    .quad 0
kh_pad_zone_ptr:
.Lzone_ptr:
    .quad 0
kh_pad_density_ret:
.Ldensity_ret:
    .quad 0
kh_pad_hidden_view_ptr:
.Lhidden_view_ptr:
    .quad 0
kh_pad_end:
