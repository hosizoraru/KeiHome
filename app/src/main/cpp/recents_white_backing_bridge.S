// SPDX-License-Identifier: Apache-2.0
// Copied into a private RX mapping before target publication. No relocations.
// Dart ABI bridge inside IconComposer.applyStyle right before _initAsync:
// - Replays the final named-argument store (`stur xT, [x29, #last_slot]`).
// - Checks saved caller LR (`[x29, #8]`) against RecentsTaskLoader._getAndUpdateTaskIcon.
// - Only on an exact Recents caller match, overwrites `[x29, #white_backing_slot]`
//   with Dart `false` (`x22 + 0x30`), disabling white backing while keeping path masking.
// - Replays `_initAsync`'s type-arg load and tail-calls `_initAsync` with `x30 = patch + 16`.
// Clobbers only x16, x17, x0 (reloaded for _initAsync), x30 (set to patch + 16), NZCV.
    .section .rodata.recents_white_backing_bridge,"a",%progbits
    .balign 8
    .global kh_recents_white_backing_template
    .hidden kh_recents_white_backing_template
    .type kh_recents_white_backing_template, %object
kh_recents_white_backing_template:
    hint #38                        // +0x00: BTI jc for BR x16
    nop                             // +0x04: [1] original stur xT, [x29, #last_slot]
    ldr x16, [x29, #8]              // +0x08: saved caller LR of IconComposer.applyStyle
    ldr x17, .Lrecents_return_addr  // +0x0c: RecentsTaskLoader._getAndUpdateTaskIcon return PC
    cmp x16, x17                    // +0x10
    b.ne .Lcall_init_async          // +0x14
    add x16, x22, #0x30             // +0x18: Dart false (null + 0x30)
    nop                             // +0x1c: [7] synthesized stur x16, [x29, #wb_slot]
.Lcall_init_async:
    nop                             // +0x20: [8] original add x0, x27, #hi, lsl #12
    nop                             // +0x24: [9] original ldr x0, [x0, #lo]
    ldr x30, .Lresume_addr          // +0x28: original return PC (patch + 16)
    ldr x16, .Linit_async_addr      // +0x2c: original _initAsync target
    br x16                          // +0x30: tail-call _initAsync
    nop                             // +0x34: 8-byte alignment pad
.Lrecents_return_addr:
    .quad 0                         // +0x38
.Lresume_addr:
    .quad 0                         // +0x40
.Linit_async_addr:
    .quad 0                         // +0x48
    .size kh_recents_white_backing_template, .-kh_recents_white_backing_template
    .section .note.GNU-stack,"",%progbits
