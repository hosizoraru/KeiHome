// SPDX-License-Identifier: Apache-2.0
// Leaf ARM64 Dart AOT bridge for OverlayGetxController.startGlobalSearchByWindow.
// When enabled, signals an EFD_NONBLOCK eventfd via raw AArch64 write(2) syscall
// (zero OS sp/libc/TLS touches) and returns Dart null (x22) to skip stock search.
.section .rodata.search_capsule,"a",%progbits
.balign 8

.global kh_sc_start, kh_sc_entry, kh_sc_orig_resume
.global kh_sc_enabled_ptr, kh_sc_efd_ptr, kh_sc_end

kh_sc_start:

// Replaces `stp x29, x30, [x15, #-0x10]!` at startGlobalSearchByWindow + 0x00.
kh_sc_entry:
    ldr x16, .Lsc_enabled_ptr
    ldar w16, [x16]
    cbz w16, .Lsc_orig
    ldr x16, .Lsc_efd_ptr
    ldar w16, [x16]
    tbnz w16, #31, .Lsc_orig
    sub x15, x15, #0x20
    stp x1, x2, [x15, #0x10]
    str x8, [x15, #0x08]
    mov x0, #1
    str x0, [x15]
    sxtw x0, w16
    mov x1, x15
    mov x2, #8
    mov x8, #64
    svc #0
    ldr x8, [x15, #0x08]
    ldp x1, x2, [x15, #0x10]
    add x15, x15, #0x20
    mov x0, x22
    ret

.Lsc_orig:
    stp x29, x30, [x15, #-0x10]!
kh_sc_orig_resume:
    nop

.balign 8
kh_sc_enabled_ptr:
.Lsc_enabled_ptr:
    .quad 0
kh_sc_efd_ptr:
.Lsc_efd_ptr:
    .quad 0
kh_sc_end:
