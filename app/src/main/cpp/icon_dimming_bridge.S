// SPDX-License-Identifier: Apache-2.0
#if !defined(__aarch64__)
#error "The Dart icon dimming bridge is AArch64 only"
#endif

    .text
    .p2align 4
    .global kh_icon_dim_template
    .hidden kh_icon_dim_template
    .global kh_icon_dim_shortcut
    .hidden kh_icon_dim_shortcut
    .global kh_icon_dim_big
    .hidden kh_icon_dim_big
    .global kh_icon_dim_folder
    .hidden kh_icon_dim_folder
    .global kh_icon_dim_refresh_loop1
    .hidden kh_icon_dim_refresh_loop1
    .global kh_icon_dim_refresh_loop2
    .hidden kh_icon_dim_refresh_loop2
    .global kh_icon_dim_config
    .hidden kh_icon_dim_config
    .global kh_icon_dim_end
    .hidden kh_icon_dim_end

// Config layout (30 * 8 = 240 bytes at kh_icon_dim_config):
//   0:  &kh_icon_dimming_enabled
//   8:  &kh_icon_dimming_alpha_bits
//   16: color_tag
//   24: filter_tag
//   32: widget_tag
//   40: color_space_pp (ColorSpace.sRGB PP offset)
//   48: blend_mode_pp (BlendMode.srcATop PP offset)
//   56: shortcut_disabled_resume
//   64: shortcut_store_resume
//   72: shortcut_return_resume
//   80: folder_resume
//   88: shortcut_this_slot
//   96: shortcut_icon_field
//   104: folder_widget_slot
//   112: icon_id_pp (ShortcutIconWidget._buildLayout icon GetBuilder id PP offset)
//   120: refresh_loop1_body
//   128: refresh_loop1_notify
//   136: refresh_loop1_exit
//   144: refresh_loop2_body
//   152: refresh_loop2_notify
//   160: refresh_loop2_exit
//   168: &kh_label_badge_dimming_enabled
//   176..192: title, badge text and background resumes
//   200: active_tags_ft
//   208..232: phase 1 body, phase 1 back, phase 2 body, folders

// Input:  x0 = tagged child Widget pointer, x17 = &kh_icon_dim_config.
// Effect: If dimming active and alpha > 0 and young-space TLAB has 112 bytes,
//         allocates Color + _ColorFilter(BlendMode.srcATop) + ColorFiltered,
//         sets x0 = tagged ColorFiltered and falls through.
//         Otherwise branches to \skip preserving x0 (or skips without writing).
// Clobbers: x9..x14, x16. Preserves x15, x21, x22, x26, x27, x28, x29, x30.
    .macro KH_WRAP_DIM_ICON skip_label
    tbz w0, #0, \skip_label
    cmp w0, w22
    b.eq \skip_label
    ldr x16, [x27, #0x40]
    cmp w0, w16
    b.eq \skip_label

    ldr x9, [x17, #0]
    ldar w9, [x9]
    cbz w9, \skip_label
    ldr x10, [x17, #8]
    ldar x10, [x10]
    cbz x10, \skip_label

    // Bump-allocate 112 bytes = 48 (Color) + 32 (_ColorFilter) + 32 (ColorFiltered).
    ldp x11, x12, [x26, #0x60]
    add x13, x11, #0x70
    cmp x12, x13
    b.ls \skip_label
    str x13, [x26, #0x60]

    // 1) Color (48B at x11, tagged x12 = x11 + 1):
    //    a = alpha_bits (+8), r=0 (+16), g=0 (+24), b=0 (+32), colorSpace (+40), pad=null (+44)
    ldr x14, [x17, #16]
    str x14, [x11]
    str x10, [x11, #8]
    stp xzr, xzr, [x11, #16]
    str xzr, [x11, #32]
    ldr x16, [x17, #40]
    ldr x14, [x27, x16]
    str w14, [x11, #40]
    str w22, [x11, #44]
    add x12, x11, #1

    // 2) _ColorFilter (32B at x11 + 0x30, tagged x13 = x11 + 0x31):
    //    _color (+0x38), _blendMode (+0x3c), _matrix=null (+0x40), _type=1 (+0x44), pad (+0x4c)
    ldr x14, [x17, #24]
    str x14, [x11, #0x30]
    str w12, [x11, #0x38]
    ldr x16, [x17, #48]
    ldr x14, [x27, x16]
    str w14, [x11, #0x3c]
    str w22, [x11, #0x40]
    mov x14, #1
    stur x14, [x11, #0x44]
    str wzr, [x11, #0x4c]
    add x13, x11, #0x31

    // 3) ColorFiltered (32B at x11 + 0x50, tagged x0 = x11 + 0x51):
    //    key=null (+0x58), child (+0x5c), colorFilter (+0x60), tail null (+0x64..+0x6f)
    ldr x14, [x17, #32]
    str x14, [x11, #0x50]
    str w22, [x11, #0x58]
    str w0, [x11, #0x5c]
    str w13, [x11, #0x60]
    stp w22, w22, [x11, #0x64]
    str w22, [x11, #0x6c]
    add x0, x11, #0x51
    .endm

kh_icon_dim_template:
kh_icon_dim_shortcut:
    hint #38
    tbz w0, #4, .Lshortcut_disabled
    adr x17, kh_icon_dim_config
    ldr x10, [x17, #88]                 // shortcut_this_slot (-8)
    ldr x9, [x29, x10]
    ldr x11, [x17, #96]                 // shortcut_icon_field (0xb)
    add x9, x9, x11
    ldr w0, [x9]
    add x0, x0, x28, lsl #32
    KH_WRAP_DIM_ICON .Lshortcut_skip
    ldr x16, [x17, #64]                 // shortcut_store_resume
    br x16
.Lshortcut_disabled:
    adr x17, kh_icon_dim_config
    ldr x16, [x17, #56]                 // shortcut_disabled_resume
    br x16
.Lshortcut_skip:
    ldr x16, [x17, #72]                 // shortcut_return_resume
    br x16

    .p2align 2
kh_icon_dim_big:
    hint #38
    adr x17, kh_icon_dim_config
    KH_WRAP_DIM_ICON .Lbig_epilogue
.Lbig_epilogue:
    mov x15, x29
    ldp x29, x30, [x15], #0x10
    ret

    .p2align 2
kh_icon_dim_folder:
    hint #38
    adr x17, kh_icon_dim_config
    ldr x10, [x17, #104]                // folder_widget_slot
    ldr x0, [x29, x10]
    KH_WRAP_DIM_ICON .Lfolder_resume
.Lfolder_resume:
    ldr x16, [x17, #80]                 // folder_resume
    br x16

    .macro KH_NOTIFY_EXTRA_ICON_ID body_off, notify_off, exit_off
    hint #38
    adr x17, kh_icon_dim_config
    cmp x2, #3
    b.lt 1f
    b.gt 2f
    mov x0, #4
    stur x0, [x4, #0x17]
    ldr x16, [x17, #112]                // icon_id_pp
    ldr x1, [x27, x16]
    ldr x16, [x17, #\notify_off]
    br x16
1:
    ldr x16, [x17, #\body_off]
    br x16
2:
    ldr x16, [x17, #\exit_off]
    br x16
    .endm

    .p2align 2
kh_icon_dim_refresh_loop1:
    KH_NOTIFY_EXTRA_ICON_ID 120, 128, 136

    .p2align 2
kh_icon_dim_refresh_loop2:
    KH_NOTIFY_EXTRA_ICON_ID 144, 152, 160

    .global kh_icon_dim_refresh_phase1_done
    .hidden kh_icon_dim_refresh_phase1_done
kh_icon_dim_refresh_phase1_done:
    hint #38
    adr x17, kh_icon_dim_config
    b.ge .Lmounted
    ldr x16, [x17, #208]
    br x16
.Lmounted:
    ldr x9, [x26, #0x78]
    cbz x9, .Lfolders
    ldr x10, [x17, #200]
    ldr x9, [x9, x10]
    cbz x9, .Lfolders
    tbz w9, #0, .Lfolders
    cmp w9, w22
    b.eq .Lfolders
    ldr x16, [x27, #0x40]
    cmp w9, w16
    b.eq .Lfolders
    ldur w11, [x9, #0x13]
    tbnz w11, #0, .Lfolders
    sbfx x11, x11, #1, #31
    cmp x11, #0
    b.le .Lfolders
    ldur w9, [x9, #0xf]
    tbz w9, #0, .Lfolders
    cmp w9, w22
    b.eq .Lfolders
    cmp w9, w16
    b.eq .Lfolders
    add x9, x9, x28, lsl #32
    ldur w12, [x9, #0xb]
    tbnz w12, #0, .Lfolders
    sbfx x12, x12, #1, #31
    cmp x12, #0
    b.le .Lfolders
    cmp x11, x12
    csel x1, x11, x12, lt

    // Reuse only verified roots for tagged values. Null marks the second pass.
    stur x22, [x29, #-0x88]
    stur x9, [x29, #-0x90]
    stur x1, [x29, #-0xb8]
    stur x22, [x29, #-0xc0]
    stur xzr, [x4, #0x17]
    stur w22, [x4, #0x1f]
    ldur x7, [x29, #-0xa0]  // The indirect call at +0x110 clobbers x7.
    mov x2, x4
    b .Lphase2_step

    .global kh_icon_dim_refresh_loop_back
    .hidden kh_icon_dim_refresh_loop_back
kh_icon_dim_refresh_loop_back:
    hint #38
    adr x17, kh_icon_dim_config
    ldur x9, [x29, #-0x88]
    cmp w9, w22
    b.ne .Lphase1_back
.Lphase2_step:
    ldur x9, [x29, #-0x90]  // Loop 2 can relocate the array.
    ldur x11, [x2, #0x17]
    ldr x14, [x27, #0x40]
    ldr x13, [x17, #112]
    ldr x13, [x27, x13]
    tbz w13, #0, .Lphase2_end
    cmp w13, w22
    b.eq .Lphase2_end
    cmp w13, w14
    b.eq .Lphase2_end
    ldur w13, [x13, #-1]
    ubfx w13, w13, #12, #20
.Lnext_tag:
    cmp x11, x1
    b.hs .Lphase2_end
    add x10, x9, x11, lsl #2
    ldur w10, [x10, #0xf]
    add x11, x11, #1
    tbz w10, #0, .Lnext_tag
    cmp w10, w22
    b.eq .Lnext_tag
    cmp w10, w9
    b.eq .Lnext_tag
    cmp w10, w14
    b.eq .Lnext_tag
    add x10, x10, x28, lsl #32
    ldur w12, [x10, #-1]
    ubfx w12, w12, #12, #20
    sub w12, w12, w13
    cmp w12, #1
    b.hi .Lnext_tag
    stur x11, [x2, #0x17]
    stur x10, [x29, #-0xc8]
    stur x7, [x29, #-0xa0]
    ldr x16, [x17, #224]
    br x16
.Lphase1_back:
    ldr x16, [x17, #216]
    br x16
.Lphase2_end:
    mov x4, x2
    stur x7, [x29, #-0xa0]
.Lfolders:
    ldr x16, [x17, #232]
    br x16

// Copy only plain Color instances. The original may be a canonical pool constant shared
// with other widgets. Preserve alpha and color space, and leave dark adaptive titles alone.
// As on the icon path, an exhausted young generation falls back to the original until rebuild.
    .macro KH_DIM_FOREGROUND name, color, slot, resume, title, fresh
    .global \name
    .hidden \name
\name:
    hint #38
    adr x17, kh_icon_dim_config
    ldr x16, [x17, #168]
    ldar w16, [x16]
    cbz w16, 3f
    .if \fresh
    // The verified factory just returned this unpublished Color. Reuse it without allocation.
    stp q30, q31, [x15, #-32]!
    fmov d31, #0.875
    .irp offset,15,23,31
    ldur d30, [\color, #\offset]
    fmul d30, d30, d31
    stur d30, [\color, #\offset]
    .endr
    ldp q30, q31, [x15], #32
    .else
    tbz \color, #0, 3f
    stp x9, x10, [x15, #-16]!
    stp q30, q31, [x15, #-32]!
    mrs x9, nzcv
    ldur w16, [\color, #-1]
    ubfx w16, w16, #12, #20
    ldr x10, [x17, #16]
    lsr x10, x10, #12
    cmp w16, w10
    b.ne 2f
    .if \title
    ldur d30, [\color, #15]
    ldur d31, [\color, #23]
    fmax d30, d30, d31
    ldur d31, [\color, #31]
    fmax d30, d30, d31
    fmov d31, #0.5
    fcmp d30, d31
    b.lt 2f
    .endif
    ldp x10, x16, [x26, #0x60]
    adds x10, x10, #48
    b.cs 2f
    cmp x16, x10
    b.ls 2f
    str x10, [x26, #0x60]
    sub x10, x10, #48
    ldr x16, [x17, #16]
    str x16, [x10]
    ldur x16, [\color, #7]
    str x16, [x10, #8]
    fmov d31, #0.875
    .irp offset,16,24,32
    ldur d30, [\color, #(\offset-1)]
    fmul d30, d30, d31
    str d30, [x10, #\offset]
    .endr
    ldur w16, [\color, #39]
    str w16, [x10, #40]
    str w22, [x10, #44]
    add \color, x10, #1
2:
    msr nzcv, x9
    ldp q30, q31, [x15], #32
    ldp x9, x10, [x15], #16
    .endif
3:
    .if \slot
    stur \color, [x29, #\slot]
    .else
    stur w0, [x1, #0xb]
    .endif
    ldr x16, [x17, #\resume]
    br x16
    .endm

    KH_DIM_FOREGROUND kh_dim_label_color, x1, -40, 176, 1, 0
    KH_DIM_FOREGROUND kh_dim_badge_text, x0, -48, 184, 0, 1
    KH_DIM_FOREGROUND kh_dim_badge_background, x0, -32, 192, 0, 0

    KH_DIM_FOREGROUND kh_dim_badge_text_stateful, x0, 0, 184, 0, 0
    KH_DIM_FOREGROUND kh_dim_badge_background_stateful, x2, -16, 192, 0, 0

    .p2align 3
kh_icon_dim_config:
    .zero 240
kh_icon_dim_end:
