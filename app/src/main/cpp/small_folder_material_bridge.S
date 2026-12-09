// SPDX-License-Identifier: Apache-2.0
// Both sites consume a compressed bool in w1, with DeviceConfig live in x0.
// Preserve NZCV and every other register. The caller decompresses the result.
    .section .rodata.small_folder_material,"a",%progbits
    .balign 8
    .global kh_folder_template, kh_folder_default, kh_folder_stock, kh_folder_field
    .global kh_folder_resume, kh_folder_policy, kh_folder_end
kh_folder_template:
    ldr x1, .Lpolicy
    ldar x1, [x1]
    cbz x1, .Lstock
    ldar w1, [x1]
    cbz w1, .Lstock
kh_folder_default:
    nop
    tbz w1, #4, .Lresume
kh_folder_field:
    mov x1, #0
    ldr w1, [x0, x1]
    b .Lresume
kh_folder_stock:
.Lstock:
    nop
kh_folder_resume:
.Lresume:
    nop
    .balign 8
kh_folder_policy:
.Lpolicy:
    .quad 0
kh_folder_end:
    .section .note.GNU-stack,"",%progbits
