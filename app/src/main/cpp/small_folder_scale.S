// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT detour for FolderLayout1x1.calItemSize -> FolderLayoutStrategy.calItemSize.
// Scales unboxed box W/H (#0x0f/#0x17) and preview W/H (#0x1f/#0x27) coherently when pct != 100.
// Preserves x1, x15, x22, x26, x27, x28, x29, x30; zero Dart heap allocations or GC barriers.
.section .rodata.small_folder_scale,"a",%progbits
.balign 8

.global kh_sfs_start, kh_sfs_entry, kh_sfs_orig, kh_sfs_pct_ptr, kh_sfs_end

kh_sfs_start:

kh_sfs_entry:
    ldr x16, .Lsfs_pct_ptr
    ldar w16, [x16]
    cmp w16, #100
    b.eq .Lsfs_orig
    cmp w16, #85
    b.lo .Lsfs_orig
    cmp w16, #115
    b.hi .Lsfs_orig
    scvtf d0, w16
    ldr d1, .Lsfs_hundredth
    fmul d0, d0, d1
    ldur d1, [x1, #0x0f]
    fmul d1, d1, d0
    stur d1, [x1, #0x0f]
    ldur d1, [x1, #0x17]
    fmul d1, d1, d0
    stur d1, [x1, #0x17]
    ldur d1, [x1, #0x1f]
    fmul d1, d1, d0
    stur d1, [x1, #0x1f]
    ldur d1, [x1, #0x27]
    fmul d1, d1, d0
    stur d1, [x1, #0x27]
kh_sfs_orig:
.Lsfs_orig:
    nop

.balign 8
.Lsfs_hundredth:
    .quad 0x3f847ae147ae147b  // IEEE-754 double 0.01
kh_sfs_pct_ptr:
.Lsfs_pct_ptr:
    .quad 0
kh_sfs_end:
