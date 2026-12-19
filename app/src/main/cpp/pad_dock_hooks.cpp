// SPDX-License-Identifier: Apache-2.0
#include "pad_dock.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_pad_start[], kh_pad_end[];
extern const uint8_t kh_pad_boot_ptr[], kh_pad_opts_ptr[];
extern const uint8_t kh_pad_ctrl_to[], kh_pad_ctrl_to_fall[], kh_pad_ctrl_to_pad[];
extern const uint8_t kh_pad_compute_show[], kh_pad_compute_show_true[], kh_pad_compute_show_check[];
extern const uint8_t kh_pad_show_normal[], kh_pad_show_normal_fall[], kh_pad_show_normal_false[];
extern const uint8_t kh_pad_dispatch[], kh_pad_dispatch_fold[], kh_pad_dispatch_phone[];
extern const uint8_t kh_pad_hs_is_pad[], kh_pad_hs_is_pad_orig[];
extern const uint8_t kh_pad_dc_is_pad[], kh_pad_dc_is_pad_resume[];
extern const uint8_t kh_pad_hotseat_mode[], kh_pad_hotseat_mode_true[], kh_pad_hotseat_mode_fold[];
extern const uint8_t kh_pad_large_dock_item[], kh_pad_large_dock_item_true[], kh_pad_large_dock_item_fold[];
extern const uint8_t kh_pad_item_spacing[], kh_pad_item_spacing_16[], kh_pad_item_spacing_8[];
extern const uint8_t kh_pad_recommend_max[], kh_pad_recommend_max_zero[], kh_pad_recommend_max_pad[];
extern const uint8_t kh_pad_show_search[], kh_pad_show_search_resume[];
extern const uint8_t kh_pad_show_xiaoai[], kh_pad_show_xiaoai_resume[];
extern const uint8_t kh_pad_mount_closing[], kh_pad_mount_closing_mount[], kh_pad_mount_closing_skip[];
extern const uint8_t kh_pad_mount_normal[], kh_pad_mount_normal_mount[], kh_pad_mount_normal_skip[];
extern const uint8_t kh_pad_handle_down[], kh_pad_handle_down_fall[], kh_pad_handle_down_skip[];
extern const uint8_t kh_pad_hit_test[], kh_pad_hit_test_fall[], kh_pad_hit_test_skip[];
extern const uint8_t kh_pad_build_tag[], kh_pad_build_tag_fall[], kh_pad_build_tag_skip[];
extern const uint8_t kh_pad_start_app[], kh_pad_start_app_true[], kh_pad_start_app_orig[], kh_pad_start_app_resume[];
extern const uint8_t kh_pad_start_app_pre[], kh_pad_start_app_pre_orig[], kh_pad_start_app_pre_resume[];
extern const uint8_t kh_pad_cell_width_fold[], kh_pad_cell_width_fold_fall[], kh_pad_cell_width_fold_pad[];
extern const uint8_t kh_pad_cell_width_pad[], kh_pad_cell_width_pad_fall[], kh_pad_cell_width_pad_skip[];
extern const uint8_t kh_pad_cancel_uninstall[], kh_pad_cancel_uninstall_pad[], kh_pad_cancel_uninstall_phone[];
extern const uint8_t kh_pad_calc_height[], kh_pad_calc_height_resume[];
extern const uint8_t kh_pad_calc_hpad[], kh_pad_calc_hpad_resume[];
}

namespace {
size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_pad_start);
}
}  // namespace

bool InstallPadDock(const IconHighlightImage& image, const PadDockSites& s,
                    uint32_t bootstrap_options) {
    if (!s || !ValidPadDockOptions(bootstrap_options)) return false;

    const auto base = uintptr_t(image.base);
    constexpr size_t kRequiredSites = 23u;
    constexpr size_t kMaxSites = 24u;
    const bool has_hit_test = s.hit_test != 0u;
    const size_t site_count = has_hit_test ? kMaxSites : kRequiredSites;

    uintptr_t sites[kMaxSites] = {
        base + s.ctrl_to,
        base + s.compute_show,
        base + s.show_normal,
        base + s.dispatch_tbnz,
        base + s.hs_is_pad,
        base + s.dc_is_pad,
        base + s.is_pad_hotseat,
        base + s.large_dock_item,
        base + s.item_spacing,
        base + s.recommend_max,
        base + s.show_search,
        base + s.show_xiaoai,
        base + s.mount_closing,
        base + s.mount_normal,
        base + s.handle_down,
        base + s.build_tag,
        base + s.start_app,
        base + s.start_app_pre,
        base + s.cell_width_fold,
        base + s.cell_width_pad,
        base + s.cancel_uninstall,
        base + s.calc_height,
        base + s.calc_hpad,
        has_hit_test ? base + s.hit_test : 0u,
    };
    const uint32_t expected[kMaxSites] = {
        0x362000a1u,          // tbz w1, #4, +0x98
        0x37200084u,          // tbnz w4, #4, +0x104
        0x362000e2u,          // tbz w2, #4, +0x108
        s.dispatch_word,      // tbnz w1, #4, phone_only
        0xaa0f03fdu,          // mov x29, x15
        0xd10041efu,          // sub x15, x15, #0x10
        0x37200061u,          // tbnz w1, #4, +0x74
        0x37200060u,          // tbnz w0, #4, +0x8c
        0x372000a0u,          // tbnz w0, #4, +0x20
        0x362000a0u,          // tbz w0, #4, +0x14
        0xd10041efu,          // sub x15, x15, #0x10
        0xd10021efu,          // sub x15, x15, #0x8
        0x37200501u,          // tbnz w1, #4, +0xa0
        0x37200501u,          // tbnz w1, #4, +0xa0
        s.handle_down_word,   // tbnz w0, #4, +0x88 / +0x8c
        0x37200260u,          // tbnz w0, #4, +0x4c
        s.start_app_word,     // ldur x<rt>, [x29, #-0x20]
        s.start_app_pre_word, // ldur x2, [x29, #simm9]
        0x362000e0u,          // tbz w0, #4, +0x1c
        0x372001c1u,          // tbnz w1, #4, +0x38
        0x37200100u,          // tbnz w0, #4, +0x20
        0xf85f83a0u,          // ldur x0, [x29, #-0x8]
        0xfc1d83a6u,          // stur d6, [x29, #-0x28]
        s.hit_test_word,      // optional: tbnz w0, #4, +0x88
    };
    const uint8_t* entries[kMaxSites] = {
        kh_pad_ctrl_to,
        kh_pad_compute_show,
        kh_pad_show_normal,
        kh_pad_dispatch,
        kh_pad_hs_is_pad,
        kh_pad_dc_is_pad,
        kh_pad_hotseat_mode,
        kh_pad_large_dock_item,
        kh_pad_item_spacing,
        kh_pad_recommend_max,
        kh_pad_show_search,
        kh_pad_show_xiaoai,
        kh_pad_mount_closing,
        kh_pad_mount_normal,
        kh_pad_handle_down,
        kh_pad_build_tag,
        kh_pad_start_app,
        kh_pad_start_app_pre,
        kh_pad_cell_width_fold,
        kh_pad_cell_width_pad,
        kh_pad_cancel_uninstall,
        kh_pad_calc_height,
        kh_pad_calc_hpad,
        kh_pad_hit_test,
    };

    for (size_t i = 0; i < site_count; ++i) {
        if (kh::arm64::ReadWord(image, sites[i] - base) != expected[i]) return false;
    }

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_pad_end) > size_t(page)) return false;

    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, site_count, page));
    if (!code) return false;
    memcpy(code, kh_pad_start, Offset(kh_pad_end));

    const auto put = [&](const uint8_t* label, uintptr_t value) {
        memcpy(code + Offset(label), &value, sizeof(value));
    };
    const auto put_word = [&](const uint8_t* label, uint32_t word) {
        memcpy(code + Offset(label), &word, sizeof(word));
    };
    put(kh_pad_boot_ptr, uintptr_t(&kh_pad_dock_boot_active));
    put(kh_pad_opts_ptr, uintptr_t(&kh_pad_dock_options));
    put_word(kh_pad_start_app_true, 0x910082c0u | (s.start_app_word & 0x1fu));
    put_word(kh_pad_start_app_orig, s.start_app_word);
    put_word(kh_pad_start_app_pre_orig, s.start_app_pre_word);

    const auto link = [&](const uint8_t* label, uintptr_t target) {
        auto* p = code + Offset(label);
        uint32_t b = 0u;
        if (!LauncherGlassBranch(uintptr_t(p), target, &b)) return false;
        memcpy(p, &b, sizeof(b));
        return true;
    };

    uint32_t branches[kMaxSites]{};
    for (size_t i = 0; i < site_count; ++i) {
        if (!LauncherGlassBranch(sites[i], uintptr_t(code) + Offset(entries[i]), &branches[i])) {
            munmap(code, page);
            return false;
        }
    }

    const bool linked =
        link(kh_pad_ctrl_to_fall, sites[0] + 4u) &&
        link(kh_pad_ctrl_to_pad, sites[0] + 0x14u) &&
        link(kh_pad_compute_show_true, sites[1] + 4u) &&
        link(kh_pad_compute_show_check, sites[1] + 0x10u) &&
        link(kh_pad_show_normal_fall, sites[2] + 4u) &&
        link(kh_pad_show_normal_false, sites[2] + 0x1cu) &&
        link(kh_pad_dispatch_fold, sites[3] + 4u) &&
        link(kh_pad_dispatch_phone, base + s.dispatch_phone) &&
        link(kh_pad_hs_is_pad_orig, sites[4] + 4u) &&
        link(kh_pad_dc_is_pad_resume, sites[5] + 4u) &&
        link(kh_pad_hotseat_mode_true, sites[6] + 4u) &&
        link(kh_pad_hotseat_mode_fold, sites[6] + 0x0cu) &&
        link(kh_pad_large_dock_item_true, sites[7] + 4u) &&
        link(kh_pad_large_dock_item_fold, sites[7] + 0x0cu) &&
        link(kh_pad_item_spacing_16, sites[8] + 4u) &&
        link(kh_pad_item_spacing_8, sites[8] + 0x14u) &&
        link(kh_pad_recommend_max_zero, sites[9] + 4u) &&
        link(kh_pad_recommend_max_pad, sites[9] + 0x14u) &&
        link(kh_pad_show_search_resume, sites[10] + 4u) &&
        link(kh_pad_show_xiaoai_resume, sites[11] + 4u) &&
        link(kh_pad_mount_closing_mount, sites[12] + 4u) &&
        link(kh_pad_mount_closing_skip, sites[12] + 0xa0u) &&
        link(kh_pad_mount_normal_mount, sites[13] + 4u) &&
        link(kh_pad_mount_normal_skip, sites[13] + 0xa0u) &&
        link(kh_pad_handle_down_fall, sites[14] + 4u) &&
        link(kh_pad_handle_down_skip, base + s.handle_down_skip) &&
        link(kh_pad_build_tag_fall, sites[15] + 4u) &&
        link(kh_pad_build_tag_skip, sites[15] + 0x4cu) &&
        link(kh_pad_start_app_resume, sites[16] + 4u) &&
        link(kh_pad_start_app_pre_resume, sites[17] + 4u) &&
        link(kh_pad_cell_width_fold_fall, sites[18] + 4u) &&
        link(kh_pad_cell_width_fold_pad, sites[18] + 0x1cu) &&
        link(kh_pad_cell_width_pad_fall, sites[19] + 4u) &&
        link(kh_pad_cell_width_pad_skip, sites[19] + 0x38u) &&
        link(kh_pad_cancel_uninstall_pad, sites[20] + 4u) &&
        link(kh_pad_cancel_uninstall_phone, sites[20] + 0x20u) &&
        link(kh_pad_calc_height_resume, sites[21] + 4u) &&
        link(kh_pad_calc_hpad_resume, sites[22] + 4u) &&
        (!has_hit_test ||
         (link(kh_pad_hit_test_fall, sites[23] + 4u) &&
          link(kh_pad_hit_test_skip, base + s.hit_test_skip)));
    if (!linked || !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }

    // Keep boot_active=0 while patching so any partial failure replays original paths cleanly.
    __atomic_store_n(&kh_pad_dock_options, bootstrap_options, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_boot_active, 0u, __ATOMIC_RELEASE);

    for (size_t i = 0; i < site_count; ++i) {
        if (PatchArm64Instruction(reinterpret_cast<void*>(sites[i]), expected[i], branches[i]) != kHookSuccess) {
            if (i == 0) munmap(code, page);
            return false;
        }
    }

    const uint32_t boot_active = (bootstrap_options & kNativePadDockEnabledBit) != 0u ? 1u : 0u;
    __atomic_store_n(&kh_pad_dock_boot_active, boot_active, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeDock",
            "Pad Dock bridge installed: sites=%zu boot_active=%u options=0x%x",
            site_count, boot_active, bootstrap_options);
    return true;
}
