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
.global kh_pr_mem_coords, kh_pr_mem_coords_resume, kh_pr_mem_side, kh_pr_mem_side_resume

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
//   - top = 34.5 dp (visual centerY ~= 60.7 dp, matching Pad Clear All pill centerY)
//   - start margin = orig_margin + 8.0 dp (24.0 dp portrait / cutout + 24.0 dp landscape)
// Preserves NZCV and all Dart ABI registers (x15/x18-x30/v8-v15); d16 is caller-saved scratch.
kh_pr_mem_coords:
    ldr x16, .Lenabled_ptr
    ldar w16, [x16]
    cbz w16, 4f
    ldr d0, .Lmem_top_val
    stur d0, [x0, #0xf]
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

.balign 8
.Lmem_top_val:
    .double 34.5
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
