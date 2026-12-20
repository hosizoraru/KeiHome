// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT bridges for App Drawer real-time blur unlock and blur radius tuning.
// Strictly preserves NZCV (critical for b.eq at colorMode check) and all Dart ABI registers.
// Uses only scratch x16 (verified dead at all three sites).
.section .rodata.drawer_bg,"a",%progbits
.balign 8

.global kh_dbg_start, kh_dbg_opts_ptr, kh_dbg_end
.global kh_dbg_hl, kh_dbg_hl_fall, kh_dbg_hl_proceed
.global kh_dbg_cm, kh_dbg_cm_fall, kh_dbg_cm_proceed
.global kh_dbg_rad, kh_dbg_rad_resume

kh_dbg_start:

// 1. _resolveBlurStrategy helper + 0x10: tbz w0, #4, +0x58 (isHighLevelDeviceFromFolme)
kh_dbg_hl:
    ldr x16, .Ldbg_opts_ptr
    ldar w16, [x16]
    tbnz w16, #0, .Ldbg_hl_proceed
    tbz w0, #4, .Ldbg_hl_proceed
kh_dbg_hl_fall:
    nop
kh_dbg_hl_proceed:
.Ldbg_hl_proceed:
    nop

// 2. _resolveBlurStrategy helper + 0xbc: b.eq +0x58 (colorMode == Auto)
// ldr / ldar / tbnz do not alter NZCV, so b.eq consumes the exact flags from cmp w0, w16.
kh_dbg_cm:
    ldr x16, .Ldbg_opts_ptr
    ldar w16, [x16]
    tbnz w16, #0, .Ldbg_cm_proceed
    b.eq .Ldbg_cm_proceed
kh_dbg_cm_fall:
    nop
kh_dbg_cm_proceed:
.Ldbg_cm_proceed:
    nop

// 3. AllAppsScrimView._buildViewBlurLayer closure: fmul d2, d0, d1 (0x1e610802)
// Substitutes custom radius dp (bits 1..7) into d1 when non-zero; d1 is overwritten at +0x120.
kh_dbg_rad:
    ldr x16, .Ldbg_opts_ptr
    ldar w16, [x16]
    ubfx w16, w16, #1, #7
    cbz w16, .Ldbg_rad_mul
    scvtf d1, w16
.Ldbg_rad_mul:
    fmul d2, d0, d1
kh_dbg_rad_resume:
    nop

.balign 8
kh_dbg_opts_ptr:
.Ldbg_opts_ptr:
    .quad 0
kh_dbg_end:
