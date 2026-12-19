// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT bridges for HyperOS 4 Phone Pad-style Dock (home-screen only).
// Preserves all Dart ABI registers (x15/x22/x26/x27/x28) and NZCV on the inert path.
// Uses only scratch x16 (verified dead at every patch point).
// All internal branches target local .L labels so .rodata.pad_dock is relocation-free.
.section .rodata.pad_dock,"a",%progbits
.balign 8

.global kh_pad_start, kh_pad_end
.global kh_pad_boot_ptr, kh_pad_opts_ptr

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

kh_pad_start:

// 1. HotseatLayerGetxController.to + 0x84: tbz w1, #4, pad_branch
kh_pad_ctrl_to:
    ldr x16, .Lboot_ptr
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
    cbz w16, 2f
    ldr x16, .Lopts_ptr
    ldar w16, [x16]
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
    ldar w16, [x16]
    cbz w16, 3f
    ldr x16, .Lopts_ptr
    ldar w16, [x16]
    ubfx x0, x16, #1, #2
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret
3:  tbz w0, #4, .Lrecommend_max_pad
kh_pad_recommend_max_zero:
    nop
kh_pad_recommend_max_pad:
.Lrecommend_max_pad:
    nop

// 11. DockFunctionIconAdapter.shouldShowSearch + 0x08: sub x15, x15, #0x10
kh_pad_show_search:
    ldr x16, .Lboot_ptr
    ldar w16, [x16]
    cbz w16, 5f
    ldr x16, .Lopts_ptr
    ldar w16, [x16]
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
    ldar w16, [x16]
    cbz w16, 7f
    ldr x16, .Lopts_ptr
    ldar w16, [x16]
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
    ldar w16, [x16]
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
    ldar w16, [x16]
    cbnz w16, .Lmount_normal_mount
    tbnz w1, #4, .Lmount_normal_skip
kh_pad_mount_normal_mount:
.Lmount_normal_mount:
    nop
kh_pad_mount_normal_skip:
.Lmount_normal_skip:
    nop

.balign 8
kh_pad_boot_ptr:
.Lboot_ptr:
    .quad 0
kh_pad_opts_ptr:
.Lopts_ptr:
    .quad 0
kh_pad_end:
