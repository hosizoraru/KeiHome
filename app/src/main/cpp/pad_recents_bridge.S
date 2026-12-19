// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT bridges for HyperOS 4 Phone Pad-style Recents (live-switchable).
// Preserves all Dart ABI registers (x15/x18-x30/v8-v15) and NZCV on the inert path.
// Tail-call revision syncs pop the current void frame before branching to
// RecentsViewController.refreshLayoutType so Dart's CompressedStackMaps always
// sees a genuine caller return PC on the stack.
// All internal branches target local .L labels so .rodata.pad_recents is relocation-free.
.section .rodata.pad_recents,"a",%progbits
.balign 8

.global kh_pr_start, kh_pr_end
.global kh_pr_enabled_ptr, kh_pr_rev_ptr, kh_pr_applied_ptr, kh_pr_layout_cfg_ret
.global kh_pr_branch_table, kh_pr_store_table
.global kh_pr_screen_aware, kh_pr_screen_aware_orig, kh_pr_screen_aware_pad, kh_pr_screen_aware_phone
.global kh_pr_sync_start, kh_pr_sync_epilogue, kh_pr_tail_refresh_layout
.global kh_pr_mem_coords, kh_pr_mem_coords_rot_mov, kh_pr_mem_coords_resume
.global kh_pr_mem_side, kh_pr_mem_side_resume
.global kh_pr_pad_ovl_vis, kh_pr_pad_ovl_rot_mov, kh_pr_pad_ovl_vis_resume
.global kh_pr_fold_clear_gate, kh_pr_fold_clear_rot_mov
.global kh_pr_fold_clear_gate_shrink, kh_pr_fold_clear_gate_render
.global kh_pr_fold_clear_coords, kh_pr_fold_clear_coords_resume
.global kh_pr_recents_dock_hide, kh_pr_rc_static_ldr, kh_pr_rc_rot_mov
.global kh_pr_rh_static_ldr, kh_pr_rh_sentinel_ldr
.global kh_pr_recents_dock_hide_fall, kh_pr_recents_dock_hide_take

kh_pr_start:

// Uniform 24-byte slot for tbz/tbnz branch sites (72 slots = 1728 bytes).
// Layout per slot (installed dynamically from verified original instruction):
//   +0x00: ldr x16, .Lenabled_ptr
//   +0x04: ldar w16, [x16]
//   +0x08: cbnz w16, +8 (force_fall when on) / cbnz w16, +12 (force_take when on) / cbz w16, +12 (force_take when off)
//   +0x0c: original tbz/tbnz w<rt>, #4, +8 (-> +0x14)
//   +0x10: B (site + 4)
//   +0x14: B target
.macro pr_branch_slot
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    nop
    nop
    nop
    nop
.endm

// Uniform 24-byte slot for direct isPad bool store sites (4 slots = 96 bytes).
// Layout per slot:
//   +0x00: ldr x16, .Lenabled_ptr
//   +0x04: ldar w16, [x16]
//   +0x08: cbz w16, +8 (-> +0x10)
//   +0x0c: add x<rt>, x22, #0x20 (patched with original rt)
//   +0x10: exact original stur word
//   +0x14: B (site + 4)
.macro pr_store_slot
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 1f
    nop
1:  nop
    nop
.endm

kh_pr_branch_table:
.rept 72
    pr_branch_slot
.endr

kh_pr_store_table:
.rept 4
    pr_store_slot
.endr

// Caller-guarded DeviceConfig.getScreenAwareDeviceType site.
// Forces DeviceType.pad ONLY when enabled AND [x29, #8] == LayoutConfig factory return PC.
// Home screen callers (e.g. _initExtraPaddingPolicy) keep stock Phone DeviceType.
kh_pr_screen_aware:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, .Lscreen_orig
    ldr x16, [x29, #8]
    ldr x17, .Llayout_cfg_ret
    cmp x16, x17
    b.eq .Lscreen_pad
.Lscreen_orig:
kh_pr_screen_aware_orig:
    tbnz w1, #4, .Lscreen_phone
.Lscreen_pad:
kh_pr_screen_aware_pad:
    nop
.Lscreen_phone:
kh_pr_screen_aware_phone:
    nop

// Live revision sync on RecentsViewController.setRecentsStart ret (frameless void leaf).
// x1 holds RecentsViewController, x29/x30 hold the real Dart caller frame & return PC.
kh_pr_sync_start:
    ldr x16, .Lrev_ptr
    ldar w16, [x16]
    ldr x17, .Lapplied_ptr
    ldar w17, [x17]
    cmp w16, w17
    b.eq 2f
    ldr x17, .Lapplied_ptr
    stlr w16, [x17]
    b .Ltail_refresh_layout
2:  ret

// Live revision sync shared by framed void RecentsViewController epilogues
// (refreshRecents and cancelHomeToRecentsFallbackTimer) where [x29, #-8] holds `this`.
kh_pr_sync_epilogue:
    ldr x16, .Lrev_ptr
    ldar w16, [x16]
    ldr x17, .Lapplied_ptr
    ldar w17, [x17]
    cmp w16, w17
    b.eq 3f
    ldr x17, .Lapplied_ptr
    stlr w16, [x17]
    ldur x1, [x29, #-8]
    mov x15, x29
    ldp x29, x30, [x15], #0x10
kh_pr_tail_refresh_layout:
.Ltail_refresh_layout:
    nop
3:  mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret

// Reposition Phone MemoryInfoWidget when Pad Recents is enabled:
//   - portrait:  top = 34.5 dp (visual centerY ~= 60.6 dp, matching Pad Clear All pill)
//   - landscape: top = 14.5 dp (visual centerY ~= 40.7 dp, matching rotated Fold Clear All pill)
//   - start margin = orig_margin + 8.0 dp (24.0 dp portrait / cutout + 24.0 dp landscape)
// Preserves all Dart ABI registers (x15/x18-x30/v8-v15); x16/x17/d16 are caller-saved scratch.
kh_pr_mem_coords:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 4f
    ldur x16, [x29, #-0x20]
kh_pr_mem_coords_rot_mov:
    nop
    ldr w16, [x16, x17]
    cmp w16, #2
    b.eq 40f
    cmp w16, #6
    b.eq 40f
    ldr d0, .Lmem_top_val
    b 41f
40: ldr d0, .Lmem_land_top_val
41: stur d0, [x0, #0xf]
    ldur d0, [x29, #-0x48]
    fmov d16, #8.0
    fadd d0, d0, d16
    b .Lmem_coords_resume
4:  stur d0, [x0, #0xf]
    ldur d0, [x29, #-0x48]
kh_pr_mem_coords_resume:
.Lmem_coords_resume:
    nop

// Route boxed horizontal margin into PositionedDirectional.start (#0xb) when Pad Recents is ON
// (leaving .end #0x17 null so LTR places MemoryInfo top-left and RTL mirrors it top-right),
// or preserve original .end (#0x17) when OFF.
kh_pr_mem_side:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 5f
    stur w1, [x0, #0xb]
    b .Lmem_side_resume
5:  stur w1, [x0, #0x17]
kh_pr_mem_side_resume:
.Lmem_side_resume:
    nop

// Hide unrotated root RecentsPadButtonsOverlay in landscape Recents (curRotation == 1 or 3)
// so it never collides sideways with rotated landscape cards or MemoryInfo.
kh_pr_pad_ovl_vis:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 6f
    ldur x16, [x29, #-8]
kh_pr_pad_ovl_rot_mov:
    nop
    ldr w16, [x16, x17]
    cmp w16, #2
    b.eq 60f
    cmp w16, #6
    b.ne 6f
60: add x0, x22, #0x30
6:  stur x0, [x29, #-0x18]
kh_pr_pad_ovl_vis_resume:
.Lpad_ovl_vis_resume:
    nop

// Gate _buildFoldDockClearContainer.<Obx> inside RecentsPageState.build's rotated Stack:
// return SizedBox.shrink() in portrait (preserving portrait RecentsPadButtonsOverlay) and
// render the rotated frosted RecentsClearAllButton only in landscape (curRotation == 1 or 3).
kh_pr_fold_clear_gate:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 70f
    ldur x16, [x29, #-8]
    ldur w16, [x16, #0x13]
    add x16, x16, x28, lsl #32
kh_pr_fold_clear_rot_mov:
    nop
    ldr w16, [x16, x17]
    cmp w16, #2
    b.eq 70f
    cmp w16, #6
    b.eq 70f
    b .Lfold_clear_gate_shrink
70: tbnz w0, #4, .Lfold_clear_gate_render
kh_pr_fold_clear_gate_shrink:
.Lfold_clear_gate_shrink:
    nop
kh_pr_fold_clear_gate_render:
.Lfold_clear_gate_render:
    nop

// Position landscape rotated Clear All pill inside _buildFoldDockClearContainer:
//   - top = 20.0 dp (41.3 dp pill -> 20.0..61.3 dp, centerY ~= 40.7 dp, matching landscape MemoryInfo)
//   - end = orig_end + 8.0 dp (symmetric with landscape MemoryInfo start margin)
kh_pr_fold_clear_coords:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 8f
    ldr d0, .Lfold_clear_top_val
    stur d0, [x0, #0xf]
    ldur d0, [x29, #-0x70]
    fmov d16, #8.0
    fadd d0, d0, d16
    b .Lfold_clear_coords_resume
8:  stur d0, [x0, #0xf]
    ldur d0, [x29, #-0x70]
kh_pr_fold_clear_coords_resume:
.Lfold_clear_coords_resume:
    nop

// RecentsState.onEnter#hide: slide portrait-anchored Pad Dock below screen when Pad Recents
// is OFF (stock Phone Recents) OR when Recents is in landscape (1 or 3) so portrait Dock
// never overlaps the rightmost landscape task cards. Prefer RecentsViewController.curRotation
// (static singleton on 1029+, already updated in EnterRecentsLifecycleHandler.onSceneStart so
// KEYCODE_APP_SWITCH from a landscape app into portrait Recents keeps Pad Dock visible),
// falling back to RotationHelper._instance.currentScreenRotation on earlier builds or null.
kh_pr_recents_dock_hide:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, .Lrecents_dock_hide_take
kh_pr_rh_sentinel_ldr:
    nop
    ldr x16, [x26, #0x78]
kh_pr_rc_static_ldr:
    mov x16, x22
    cmp w16, w22
    b.eq .Ldock_check_rh
    cmp w16, w17
    b.eq .Ldock_check_rh
kh_pr_rc_rot_mov:
    nop
    ldr w16, [x16, x17]
    b .Ldock_test_rot
.Ldock_check_rh:
    ldr x16, [x26, #0x78]
kh_pr_rh_static_ldr:
    nop
    cmp w16, w17
    b.eq 9f
    cmp w16, w22
    b.eq 9f
    ldur w16, [x16, #0xf]
    add x16, x16, x28, lsl #32
    cmp w16, w22
    b.eq 9f
    ldur w16, [x16, #0x13]
.Ldock_test_rot:
    cmp w16, #2
    b.eq .Lrecents_dock_hide_take
    cmp w16, #6
    b.eq .Lrecents_dock_hide_take
9:  tbnz w0, #4, .Lrecents_dock_hide_take
kh_pr_recents_dock_hide_fall:
.Lrecents_dock_hide_fall:
    nop
kh_pr_recents_dock_hide_take:
.Lrecents_dock_hide_take:
    nop

.balign 8
.Lmem_top_val:
    .double 34.5
.Lmem_land_top_val:
    .double 12.7
.Lfold_clear_top_val:
    .double 20.0
kh_pr_enabled_ptr:
.Lenabled_ptr:
    .quad 0
kh_pr_rev_ptr:
.Lrev_ptr:
    .quad 0
kh_pr_applied_ptr:
.Lapplied_ptr:
    .quad 0
kh_pr_layout_cfg_ret:
.Llayout_cfg_ret:
    .quad 0
kh_pr_end:
