// SPDX-License-Identifier: Apache-2.0
// UI-isolate leaf bridges. Store only a positive tagged integer cell id and
// an unboxed page number. A collision evicts the old result, never aliases it.
.section .rodata.carousel_idle,"a",%progbits
.balign 8
.global kh_card_single, kh_card_id_offset
.global kh_card_start, kh_card_prepare, kh_card_prepared, kh_card_eager
.global kh_card_resume, kh_card_skip, kh_card_visible, kh_card_return
.global kh_card_page, kh_card_drag, kh_card_dragged, kh_card_flag, kh_card_cells, kh_card_end

.macro save
    stp x16, x17, [x15, #-32]!
    mrs x17, nzcv
    str x17, [x15, #16]
.endm
.macro restore
    ldr x17, [x15, #16]
    msr nzcv, x17
    ldp x16, x17, [x15], #32
.endm

// x16 = cell model -> w17 = Smi id, x16 = numeric slot address.
.macro slot miss
    ldr w17, .Lid_offset
    ldr w17, [x16, x17]
    tbnz w17, #0, \miss
    cmp w17, #0
    b.le \miss
    ldr x16, 9f
    and w14, w17, #0x7e
    add x16, x16, x14, lsl #3
.endm
.macro lookup miss
    slot \miss
    ldr w14, [x16]
    cmp w14, w17
    b.ne \miss
    ldr x17, 8f
    ldar w17, [x17]
    cbz w17, \miss
.endm

kh_card_start:
kh_card_prepare:
    mov x1, x2
    save
    str x14, [x15, #24]
    mov x16, x2
    slot 1f
    // A reused id with unknown parent must not inherit an old page.
    str wzr, [x16]
    ldur x14, [x29, #-8]
    ldur w14, [x14, #0xb]
    cmp w14, w22
    b.eq 1f
    add x14, x14, x28, lsl #32
    ldur w14, [x14, #0xb]
    add x14, x14, x28, lsl #32
    // Select the host layout once for this image. Only x2 is scratch
    // here; it is restored from x1 on every exit.
    ldr w2, .Lsingle
    cbnz w2, .LsingleHost
    ldur w14, [x14, #0x73]
    cmp w14, w22
    b.eq 1f
    add x14, x14, x28, lsl #32
    mov x2, x14
    ldur w14, [x2, #0xb]
    cmp w14, w22
    b.ne 2f
    b .Lfallback
.LsingleHost:
    ldur w14, [x14, #0x57]
    cmp w14, w22
    b.eq 1f
    add x2, x14, x28, lsl #32
.Lfallback:
    ldur w14, [x2, #7]
    cmp w14, w22
    b.eq 1f
2:  add x14, x14, x28, lsl #32
    ldur x14, [x14, #0x2f]
    cmp x14, #0
    b.le 1f
    str x14, [x16, #8]
    str w17, [x16]
1:  mov x2, x1
    ldr x14, [x15, #24]
    restore
kh_card_prepared:
    nop

// Suppress only the unconditional post-build resume for tracked cells.
// Home's visibility detector still owns the initial and later resumes.
kh_card_eager:
    save
    str x14, [x15, #24]
    ldur w16, [x1, #0x17]
    add x16, x16, x28, lsl #32
    lookup 3f
    ldr x14, [x15, #24]
    restore
kh_card_skip:
    nop
3:  ldr x14, [x15, #24]
    restore
    mov x1, x0
kh_card_resume:
    nop

// A locally hidden cell remains hidden. On a hit supply the host page to
// the existing current-screen / next-fold-screen path without editing Dart.
kh_card_visible:
    tbnz w0, #4, 4f
    save
    str x14, [x15, #24]
    ldur x16, [x29, #-8]
    ldur w16, [x16, #0xb]
    add x16, x16, x28, lsl #32
    ldur w16, [x16, #0xb]
    add x16, x16, x28, lsl #32
    lookup 5f
    ldr x1, [x16, #8]
    ldr x14, [x15, #24]
    restore
kh_card_page:
    nop
5:  ldr x14, [x15, #24]
    restore
4:  mov x15, x29
kh_card_return:
    nop

// A move may keep the cached models alive. Fall back until re-registration.
kh_card_drag:
    save
    ldr x16, 9f
    mov x17, #64
6:  str wzr, [x16], #16
    sub x17, x17, #1
    cbnz x17, 6b
    restore
    add x2, x22, #0x20
kh_card_dragged:
    nop
.balign 8
kh_card_flag:
8:  .quad 0
kh_card_cells:
9:  .quad 0
kh_card_single:
.Lsingle: .word 0
kh_card_id_offset:
.Lid_offset: .word 0x143
kh_card_end:
