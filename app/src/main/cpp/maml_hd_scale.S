// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT bridges for Home 1383+ MamlImageDownsample HD scale override.
// Preserves all Dart/callee-saved registers; touches only x16, d16, and return d0.
.section .rodata.maml_hd_scale,"a",%progbits
.balign 8

.global kh_mhd_start, kh_mhd_root, kh_mhd_quiet, kh_mhd_quiet_resume
.global kh_mhd_mode_ptr, kh_mhd_end

kh_mhd_start:

// Replaces `ret` at MamlImageDownsample.rootTargetPxFor +0x50 and +0x58.
// Input/output: unboxed double d0.
kh_mhd_root:
    ldr x16, .Lmhd_mode_ptr
    ldar w16, [x16]
    cbz w16, .Lmhd_root_ret
    cmp w16, #3
    b.eq .Lmhd_root_raw
    cmp w16, #2
    b.eq .Lmhd_root_2x
    fmov d16, #1.5
    fmul d0, d0, d16
    ret
.Lmhd_root_2x:
    fmov d16, #2.0
    fmul d0, d0, d16
    ret
.Lmhd_root_raw:
    fmov d0, xzr
.Lmhd_root_ret:
    ret

// Replaces `mov v0.16b, v1.16b` at MamlImageDownsample.quietTargetPx +0x30.
// Computes scaled d0 = d1 * factor (or 0.0 for Raw) and resumes at +0x34.
kh_mhd_quiet:
    mov v0.16b, v1.16b
    ldr x16, .Lmhd_mode_ptr
    ldar w16, [x16]
    cbz w16, .Lmhd_quiet_resume
    cmp w16, #3
    b.eq .Lmhd_quiet_raw
    cmp w16, #2
    b.eq .Lmhd_quiet_2x
    fmov d16, #1.5
    fmul d0, d0, d16
    b .Lmhd_quiet_resume
.Lmhd_quiet_2x:
    fmov d16, #2.0
    fmul d0, d0, d16
    b .Lmhd_quiet_resume
.Lmhd_quiet_raw:
    fmov d0, xzr
kh_mhd_quiet_resume:
.Lmhd_quiet_resume:
    nop

.balign 8
kh_mhd_mode_ptr:
.Lmhd_mode_ptr:
    .quad 0
kh_mhd_end:
