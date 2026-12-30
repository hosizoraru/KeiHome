// SPDX-License-Identifier: Apache-2.0
// Leaf checks only. All references are recovered from the current Dart heap.
// x9 = ticker, x10 = state, x11 = painter. No safepoint before restore.
.section .rodata.maml_ticker_idle,"a",%progbits
.balign 8
.global kh_mti_start, kh_mti_tick, kh_mti_paint, kh_mti_schedule, kh_mti_end
.global kh_mti_flag, kh_mti_root, kh_mti_origin, kh_mti_mark
.global kh_mti_return, kh_mti_ready, kh_mti_cid

.macro save
    stp x9, x10, [x15, #-64]!
    stp x11, x12, [x15, #16]
    stp x13, x14, [x15, #32]
    mrs x16, nzcv
    str x16, [x15, #48]
    ldr w17, [x27, #0x40]        // late sentinel
.endm
.macro restore
    ldr x16, [x15, #48]
    msr nzcv, x16
    ldp x13, x14, [x15, #32]
    ldp x11, x12, [x15, #16]
    ldp x9, x10, [x15], #64
    ldp x16, x17, [x15], #16
.endm
.macro object n, miss
    tbz w\n, #0, \miss
    cmp w\n, w22
    b.eq \miss
    cmp w\n, w17
    b.eq \miss
    add x\n, x\n, x28, lsl #32
.endm
.macro field n, base, off, miss
    ldur w\n, [\base, #\off]
    object \n, \miss
.endm
.macro bound n, entry, miss
    ldur x16, [x\n, #0x1f]
    ldr x14, \entry
    cmp x16, x14
    b.ne \miss
    field \n, x\n, 0x17, \miss
.endm
.macro live miss
    field 12, x10, 0xf, \miss    // mounted
    ldr w16, .Lready
    ldr w16, [x27, x16]
    ldur w12, [x10, #0x47]
    cmp w12, w16
    b.ne \miss
    field 12, x10, 0x27, \miss   // ValueNotifier<int>.value, Smi 1..33
    ldur w12, [x12, #0x27]
    tbnz w12, #0, \miss
    sub w12, w12, #2
    cmp w12, #64
    b.hi \miss
    field 12, x9, 7, \miss       // future
    ldur w12, [x9, #0xb]
    add w16, w22, #0x30
    cmp w12, w16
    b.ne \miss
    ldur w12, [x9, #0x17]
    cmp w12, w22
    b.ne \miss
.endm

kh_mti_start:
kh_mti_tick:
    // BL preserves the original return PC. Other tickers only pay for
    // the switch and callback identity check, with no flag changes.
    stp x16, x17, [x15, #-16]!
    ldr x16, .Lflag
    ldar w16, [x16]
    cbz w16, .Lfast
    ldur w16, [x1, #0x13]
    tbz w16, #0, .Lfast
    eor w17, w16, w22
    cbz w17, .Lfast
    ldr w17, [x27, #0x40]
    eor w17, w16, w17
    cbz w17, .Lfast
    add x16, x16, x28, lsl #32
    ldur x16, [x16, #0x1f]
    ldr x17, .Lroot
    eor x16, x16, x17
    cbnz x16, .Lfast
    save
    mov x9, x1
    field 10, x9, 0x13, .Lstock
    field 10, x10, 0x17, .Lstock
    field 10, x10, 0xf, .Lstock
    ldur w12, [x10, #0x3f]
    cmp w12, w9
    b.ne .Lstock
    live .Lstock
    field 11, x10, 0x1b, .Lstock
    field 12, x11, 0x2b, .Lstock
    bound 12, .Lorigin, .Lstock
    cmp x12, x10
    b.ne .Lstock

    // ChangeNotifier has an unboxed count and a fixed Array of nullable
    // callbacks. Only an exclusive, bound RenderCustomPaint is eligible.
    // LayerView counts live in a separate manager map keyed by native ID.
    field 12, x10, 0x23, .Lstock
    ldur x13, [x12, #7]
    cmp x13, #1
    b.ne .Lstock
    field 12, x12, 0xf, .Lstock
    ldur w13, [x12, #0xb]
    tbnz w13, #0, .Lstock
    cmp w13, #2
    b.lt .Lstock
    field 10, x12, 0xf, .Lstock
    bound 10, .Lmark, .Lstock
    ldur w16, [x10, #-1]
    ldr w14, .Lcid
    cmp w14, w16, lsr #12
    b.ne .Lstock
    ldur w16, [x10, #0x6b]
    cmp w16, w11
    b.ne .Lstock
    field 9, x10, 0x1b, .Lstock
    add w14, w22, #0x20
    ldur w16, [x10, #0x3f]
    cmp w16, w14
    b.ne .Lstock
.Lunused:
    subs w13, w13, #2
    b.eq .Lwalk
    add x12, x12, #4
    ldur w16, [x12, #0xf]
    cmp w16, w22
    b.ne .Lstock
    b .Lunused

.Lwalk:
    mov w13, #8
.Lnode:
    ldur w12, [x10, #0x33]
    cmp w12, w22
    b.eq .Lparent
    object 12, .Lstock
    ldur w12, [x12, #0xb]
    cmp w12, w22
    b.ne .Lboundary
    ldur w16, [x10, #0x2f]       // _wasRepaintBoundary on never-painted boundary
    cmp w16, w14
    b.eq .Lpark
.Lparent:
    cbz w13, .Lstock
    sub w13, w13, #1
    field 10, x10, 0x13, .Lstock
    b .Lnode
.Lboundary:
    object 12, .Lstock
    ldur w16, [x12, #0x2b]
    cmp w16, w22
    b.ne .Lstock
.Lpark:
    ldur w16, [x10, #0x1b]       // same PipelineOwner as RenderCustomPaint
    cmp w16, w9
    b.ne .Lstock
    ldur w16, [x10, #0x3f]
    cmp w16, w14
    b.ne .Lstock
    // Match the stock setter. VM true is immortal, needs no barrier and
    // forces the first returning paint to tick even inside the 100 ms gate.
    stur w14, [x11, #0x33]
    restore
    mov x0, x22
    ret
.Lstock:
    restore
    b .Lschedule
.Lfast:
    ldp x16, x17, [x15], #16
.Lschedule:
kh_mti_schedule:
    nop                         // B scheduleTick(x1)

kh_mti_paint:
    // Always armed, including after revocation. Paint precedes attachment.
    stp x16, x17, [x15, #-16]!
    save
    ldr x16, [x29, #8]
    ldr x14, .Lreturn
    cmp x16, x14
    b.ne .Lmiss
    ldur w11, [x29, #-0x70]
    object 11, .Lmiss
    field 10, x11, 0x2b, .Lmiss
    bound 10, .Lorigin, .Lmiss
    ldur w12, [x10, #0x1b]
    cmp w12, w11
    b.ne .Lmiss
    field 9, x10, 0x3f, .Lmiss
    field 12, x9, 0x13, .Lmiss
    bound 12, .Lroot, .Lmiss
    ldur w12, [x12, #0xf]
    cmp w12, w10
    b.ne .Lmiss
    live .Lmiss
    mov x1, x9
    restore
    mov x15, x29
    ldp x29, x30, [x15], #16
    b .Lschedule                 // no x4 descriptor or stack arguments
.Lmiss:
    restore
    mov x15, x29
    ldp x29, x30, [x15], #16
    ret

.balign 8
kh_mti_flag:
.Lflag:   .quad 0
kh_mti_root:
.Lroot:   .quad 0
kh_mti_origin:
.Lorigin: .quad 0
kh_mti_mark:
.Lmark:   .quad 0
kh_mti_return:
.Lreturn: .quad 0
kh_mti_ready:
.Lready:  .word 0
kh_mti_cid:
.Lcid:    .word 0
kh_mti_end:
