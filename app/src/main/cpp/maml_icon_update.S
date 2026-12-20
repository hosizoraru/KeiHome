// SPDX-License-Identifier: Apache-2.0
// Leaf guards for the two calls at the end of didUpdateWidget. BL sets
// the original return address. A miss tail-branches to the original target.
.section .rodata.maml_icon_update,"a",%progbits
.balign 8
.global kh_update_proxy, kh_update_sync, kh_update_clock, kh_update_clock_flag, kh_update_refresh, kh_update_end
// Only the extended sync body copies these two fields. x0 and x2 are
// overwritten by the stock callee before use. Keep x1 for every miss.
.global kh_update_fields
kh_update_fields:
    ldur w0, [x1, #0xb]
    cmp w0, w22
    b.eq 1f
    ldur w2, [x1, #0x1f]
    cmp w2, w22
    b.eq 1f
    add x0, x0, x28, lsl #32
    add x2, x2, x28, lsl #32
    ldur w16, [x0, #0x1b]
    ldur w17, [x2, #0x17]
    cmp w16, w17
    b.ne 1f
    ldur w16, [x0, #0x23]
    ldur w17, [x2, #0x1b]
    cmp w16, w17
    b.ne 1f
kh_update_proxy:
    ldur w16, [x1, #0xb]
    cmp w16, w22
    b.eq 1f
    ldur w16, [x1, #0x1f]
    cmp w16, w22
    b.eq 1f
    add x16, x16, x28, lsl #32
    ldur w17, [x16, #0x13]
    cmp w17, w22
    b.eq 1f
    add x17, x17, x28, lsl #32
    ldur w17, [x17, #7]
    cmp w17, w1
    b.ne 1f
    ldur w17, [x16, #0xf]
    add x16, x22, #0x30
    cmp w17, w16
    b.ne 1f
    mov x0, x22
    ret
kh_update_sync:
1:  nop
kh_update_clock:
    // The installer supplies the verified timer load.
    nop
    cmp w16, w22
    b.ne 2f
    ldur w16, [x1, #0xb]
    cmp w16, w22
    b.eq 2f
    add x16, x16, x28, lsl #32
kh_update_clock_flag:
    // The installer supplies the verified clock-flag load.
    nop
    add x16, x22, #0x30
    cmp w17, w16
    b.ne 2f
    mov x0, x22
    ret
kh_update_refresh:
2:  nop
kh_update_end:

.balign 8
.global kh_cover_start, kh_cover_child, kh_cover_wrapper, kh_cover_read, kh_cover_end
kh_cover_start:
    ldur x16, [x29, #-16]
    add x17, x22, #0x30
    cmp w16, w17
    b.ne 1f
kh_cover_child:
    nop
    stur x0, [x29, #-8]
kh_cover_wrapper:
    nop
1:  mov x2, x3
kh_cover_read:
    nop
kh_cover_end:
