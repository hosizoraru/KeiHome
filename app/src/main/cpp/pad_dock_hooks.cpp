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
extern const uint8_t kh_pad_tablet_recent_ptr[];
extern const uint8_t kh_pad_tasks_hash[], kh_pad_tasks_hash_orig[], kh_pad_tasks_hash_resume[];
extern const uint8_t kh_pad_boot_ptr[], kh_pad_opts_ptr[], kh_pad_floating_boot_ptr[];
extern const uint8_t kh_pad_b14_tap_down[], kh_pad_b14_resume[], kh_pad_b14_dc_slot[];
extern const uint8_t kh_pad_b14_hr_field[], kh_pad_b14_rx_val[], kh_pad_b14_rot_field[];
extern const uint8_t kh_pad_b14_tracker_field[], kh_pad_b14_dims_field[], kh_pad_b15_start_gest[];
extern const uint8_t kh_pad_b15_fall[], kh_pad_b15_normal[], kh_pad_zone_ptr[];
extern const uint8_t kh_pad_density_ret[];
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
extern const uint8_t kh_pad_calc_pre[], kh_pad_calc_pre_resume[];
extern const uint8_t kh_pad_calc_widen[], kh_pad_calc_widen_resume[];
extern const uint8_t kh_pad_calc_height[], kh_pad_calc_height_resume[];
extern const uint8_t kh_pad_calc_hpad[], kh_pad_calc_hpad_resume[];
extern const uint8_t kh_pad_calc_icon_clamp[], kh_pad_calc_icon_clamp_resume[];
extern const uint8_t kh_pad_handle_pan_down[], kh_pad_handle_pan_down_fall[], kh_pad_handle_pan_down_skip[];
extern const uint8_t kh_pad_ovl_hs_type[], kh_pad_ovl_hs_type_pad[], kh_pad_ovl_hs_type_normal[];
extern const uint8_t kh_pad_ovl_hs_skip[], kh_pad_ovl_hs_skip_fall[], kh_pad_ovl_hs_skip_take[];
extern const uint8_t kh_pad_margin_bottom[], kh_pad_margin_bottom_resume[];
extern const uint8_t kh_pad_pair_in_dock[], kh_pad_pair_in_dock_true[], kh_pad_pair_in_dock_fold[];
extern const uint8_t kh_pad_b1_addon_init[], kh_pad_b1_addon_init_fall[], kh_pad_b1_addon_init_proceed[];
extern const uint8_t kh_pad_b2_create_win[], kh_pad_b2_create_win_fall[], kh_pad_b2_create_win_proceed[];
extern const uint8_t kh_pad_b3_safe_area[], kh_pad_b3_safe_area_fall[], kh_pad_b3_safe_area_skip[];
extern const uint8_t kh_pad_b4_skip_pre[], kh_pad_b4_skip_pre_fall[], kh_pad_b4_skip_pre_check[];
extern const uint8_t kh_pad_b5_start_mode[], kh_pad_b5_start_mode_fall[], kh_pad_b5_start_mode_defer[];
extern const uint8_t kh_pad_b6_dock_exists[], kh_pad_b6_dock_exists_fall[], kh_pad_b6_dock_exists_skip[];
extern const uint8_t kh_pad_b7_has_floating[], kh_pad_b7_has_floating_fall[], kh_pad_b7_has_floating_fallback[];
extern const uint8_t kh_pad_b8_track_anim[], kh_pad_b8_track_anim_fall[], kh_pad_b8_track_anim_skip[];
extern const uint8_t kh_pad_b9_qs_horiz[], kh_pad_b9_qs_horiz_fall[], kh_pad_b9_qs_horiz_proceed[];
extern const uint8_t kh_pad_b10_qs_set[], kh_pad_b10_qs_set_fall[], kh_pad_b10_qs_set_skip[];
extern const uint8_t kh_pad_b11_non_gest[], kh_pad_b11_non_gest_fall[], kh_pad_b11_non_gest_skip[];
extern const uint8_t kh_pad_b12_vel_enabled[], kh_pad_b12_vel_enabled_fall[], kh_pad_b12_vel_enabled_skip[];
extern const uint8_t kh_pad_b13_dock_gest[], kh_pad_b13_gmsm_slot[], kh_pad_b13_gmsm_field[];
extern const uint8_t kh_pad_b13_dock_gest_fall[], kh_pad_b13_dock_gest_false[];
extern const uint8_t kh_pad_hidden_view_ptr[];
extern const uint8_t kh_pad_b16_create_win[], kh_pad_b16_lmc_slot[], kh_pad_b16_laptop_field[];
extern const uint8_t kh_pad_b16_rx_val[], kh_pad_b16_create_resume[];
extern const uint8_t kh_pad_b17_close_win[], kh_pad_b17_close_resume[];
extern const uint8_t kh_pad_b18_set_alpha[], kh_pad_b18_set_alpha_orig[], kh_pad_b18_set_alpha_resume[];
extern const uint8_t kh_pad_b19_draw_frame[], kh_pad_b19_fv_field[];
extern const uint8_t kh_pad_b19_composite[], kh_pad_b19_nonempty[], kh_pad_b19_skip[];
}

namespace {
alignas(8) uint64_t g_pad_dock_hidden_view_id = 0u;

size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_pad_start);
}

bool Link(uint8_t* code, const uint8_t* label, uintptr_t target) {
    auto* p = code + Offset(label);
    uint32_t b = 0u;
    if (!LauncherGlassBranch(uintptr_t(p), target, &b)) return false;
    memcpy(p, &b, sizeof(b));
    return true;
}

bool PrepareRecentBridge(uint8_t* code, uintptr_t base, const PadDockRecentMaxSites& s) {
    memcpy(code, kh_pad_start, Offset(kh_pad_end));

    const auto put = [&](const uint8_t* label, uintptr_t value) {
        memcpy(code + Offset(label), &value, sizeof(value));
    };
    put(kh_pad_boot_ptr, uintptr_t(&kh_pad_dock_boot_active));
    put(kh_pad_opts_ptr, uintptr_t(&kh_pad_dock_options));
    put(kh_pad_tablet_recent_ptr, uintptr_t(&kh_pad_dock_tablet_recent_active));
    if (s.check_tasks_changed) {
        memcpy(code + Offset(kh_pad_tasks_hash_orig), &s.check_tasks_word, sizeof(s.check_tasks_word));
        if (!Link(code, kh_pad_tasks_hash_resume, base + s.check_tasks_changed + 4u)) return false;
    }
    return Link(code, kh_pad_recommend_max_zero, base + s.recommend_max + 4u) &&
           Link(code, kh_pad_recommend_max_pad, base + s.recommend_max + 0x14u);
}
}  // namespace

bool InstallPadDockRecentMax(const IconHighlightImage& image, const PadDockRecentMaxSites& s,
                             uint32_t bootstrap_options, bool has_bootstrap) {
    const uint32_t options = has_bootstrap ? bootstrap_options : kNativePadDockDefaultOptions;
    if (!s || !ValidPadDockOptions(options)) return false;
    const auto base = uintptr_t(image.base);
    const size_t count = s.check_tasks_changed ? 2u : 1u;
    const uintptr_t sites[] = {base + s.recommend_max, base + s.check_tasks_changed};
    const uint32_t expected[] = {0x362000a0u, s.check_tasks_word};
    uint32_t branches[2]{};
    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_pad_end) > size_t(page)) return false;
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, count, page));
    if (!code) return false;
    if (!PrepareRecentBridge(code, base, s) ||
        !LauncherGlassBranch(sites[0], uintptr_t(code) + Offset(kh_pad_recommend_max), &branches[0]) ||
        (s.check_tasks_changed &&
         !LauncherGlassBranch(sites[1], uintptr_t(code) + Offset(kh_pad_tasks_hash), &branches[1])) ||
        !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }
    __atomic_store_n(&kh_pad_dock_options, options, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_boot_active, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_floating_boot_active, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_tablet_recent_active, has_bootstrap ? 1u : 0u, __ATOMIC_RELEASE);
    if (PatchArm64InstructionsBatch(sites, expected, branches, count) != kHookSuccess) {
        munmap(code, page);
        return false;
    }
    __atomic_store_n(&kh_pad_dock_tablet_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeDock",
            "Tablet Dock recent-count hook installed: sites=%zu has_tasks_hash=%u has_bootstrap=%u options=0x%x",
            count, s.check_tasks_changed ? 1u : 0u, has_bootstrap ? 1u : 0u, options);
    return true;
}

bool InstallPadDock(const IconHighlightImage& image, const PadDockSites& s,
                    uint32_t bootstrap_options, uint32_t bootstrap_trigger_zone) {
    if (!s || !ValidPadDockOptions(bootstrap_options)) return false;

    const auto base = uintptr_t(image.base);
    constexpr size_t kMaxPhaseASites = 33u;
    constexpr size_t kMaxPhaseBSites = 19u;
    constexpr size_t kMaxSites = kMaxPhaseASites + kMaxPhaseBSites;
    const bool has_hit_test = s.hit_test != 0u;

    uintptr_t sites[kMaxSites]{};
    uint32_t expected[kMaxSites]{};
    const uint8_t* entries[kMaxSites]{};

    bool push_ok = true;
    auto push = [&](size_t& idx, uintptr_t site, uint32_t word, const uint8_t* entry) {
        if (idx >= kMaxSites) {
            push_ok = false;
            return;
        }
        sites[idx] = site;
        expected[idx] = word;
        entries[idx] = entry;
        ++idx;
    };

    size_t n = 0u;
    push(n, base + s.ctrl_to, 0x362000a1u, kh_pad_ctrl_to);
    push(n, base + s.compute_show, 0x37200084u, kh_pad_compute_show);
    push(n, base + s.show_normal, 0x362000e2u, kh_pad_show_normal);
    push(n, base + s.dispatch_tbnz, s.dispatch_word, kh_pad_dispatch);
    push(n, base + s.hs_is_pad, 0xaa0f03fdu, kh_pad_hs_is_pad);
    push(n, base + s.dc_is_pad, 0xd10041efu, kh_pad_dc_is_pad);
    push(n, base + s.is_pad_hotseat, 0x37200061u, kh_pad_hotseat_mode);
    push(n, base + s.large_dock_item, 0x37200060u, kh_pad_large_dock_item);
    push(n, base + s.item_spacing, 0x372000a0u, kh_pad_item_spacing);
    push(n, base + s.recommend_max, 0x362000a0u, kh_pad_recommend_max);
    push(n, base + s.show_search, 0xd10041efu, kh_pad_show_search);
    push(n, base + s.show_xiaoai, 0xd10021efu, kh_pad_show_xiaoai);
    push(n, base + s.mount_closing, 0x37200501u, kh_pad_mount_closing);
    push(n, base + s.mount_normal, s.mount_normal_word, kh_pad_mount_normal);
    push(n, base + s.handle_down, s.handle_down_word, kh_pad_handle_down);
    push(n, base + s.build_tag, 0x37200260u, kh_pad_build_tag);
    push(n, base + s.start_app, s.start_app_word, kh_pad_start_app);
    push(n, base + s.start_app_pre, s.start_app_pre_word, kh_pad_start_app_pre);
    push(n, base + s.cell_width_fold, 0x362000e0u, kh_pad_cell_width_fold);
    push(n, base + s.cell_width_pad, 0x372001c1u, kh_pad_cell_width_pad);
    push(n, base + s.cancel_uninstall, 0x37200100u, kh_pad_cancel_uninstall);
    push(n, base + s.calc_pre, 0xfc407000u, kh_pad_calc_pre);
    push(n, base + s.calc_widen, 0xb846b001u, kh_pad_calc_widen);
    push(n, base + s.calc_height, 0xf85f83a0u, kh_pad_calc_height);
    push(n, base + s.calc_hpad, 0xfc1d83a6u, kh_pad_calc_hpad);
    push(n, base + s.calc_scaled_icon, 0x4ea21c40u, kh_pad_calc_icon_clamp);
    push(n, base + s.handle_pan_down, s.handle_pan_down_word, kh_pad_handle_pan_down);
    push(n, base + s.ovl_hs_type, 0x37200061u, kh_pad_ovl_hs_type);
    push(n, base + s.ovl_hs_skip, s.ovl_hs_skip_word, kh_pad_ovl_hs_skip);
    push(n, base + s.margin_bottom, 0x4ea21c40u, kh_pad_margin_bottom);
    push(n, base + s.pair_in_dock, 0x37200061u, kh_pad_pair_in_dock);
    if (has_hit_test) {
        push(n, base + s.hit_test, s.hit_test_word, kh_pad_hit_test);
    }

    if (s.check_tasks_changed) {
        push(n, base + s.check_tasks_changed, s.check_tasks_word, kh_pad_tasks_hash);
    }
    if (!push_ok) return false;
    const size_t phase_a_count = n;
    for (size_t i = 0; i < phase_a_count; ++i) {
        if (kh::arm64::ReadWord(image, sites[i] - base) != expected[i]) return false;
    }

    const uint32_t init_trigger_zone =
        ValidPadDockTriggerZone(bootstrap_trigger_zone) ? bootstrap_trigger_zone : 0u;
    bool has_floating = static_cast<bool>(s.floating);
    const bool has_non_gest = has_floating && s.floating.non_gest != 0u;
    const bool has_vel_enabled = has_floating && s.floating.vel_enabled != 0u;
    bool has_idle_guard = has_floating && s.floating.HasIdleGuard();
    const size_t fb = phase_a_count;
    size_t phase_b_count = 0u;
    if (has_floating) {
        size_t bn = fb;
        bool push_b_ok = true;
        auto push_b = [&](uintptr_t site, uint32_t word, const uint8_t* entry) {
            if (bn >= kMaxSites) {
                push_b_ok = false;
                return;
            }
            sites[bn] = site;
            expected[bn] = word;
            entries[bn] = entry;
            ++bn;
        };
        push_b(base + s.floating.addon_init, s.floating.addon_init_word, kh_pad_b1_addon_init);
        push_b(base + s.floating.create_window, 0x36200101u, kh_pad_b2_create_win);
        push_b(base + s.floating.safe_area, 0x37200280u, kh_pad_b3_safe_area);
        push_b(base + s.floating.skip_pre_start, s.floating.skip_pre_start_word, kh_pad_b4_skip_pre);
        push_b(base + s.floating.start_app_mode, s.floating.start_app_mode_word, kh_pad_b5_start_mode);
        push_b(base + s.floating.dock_exists, 0x37200061u, kh_pad_b6_dock_exists);
        push_b(base + s.floating.has_floating, s.floating.has_floating_word, kh_pad_b7_has_floating);
        push_b(base + s.floating.track_anim, 0x372003a1u, kh_pad_b8_track_anim);
        push_b(base + s.floating.qs_horiz, s.floating.qs_horiz_word, kh_pad_b9_qs_horiz);
        push_b(base + s.floating.qs_set, s.floating.qs_set_word, kh_pad_b10_qs_set);
        push_b(base + s.floating.dock_gest, 0x37200440u, kh_pad_b13_dock_gest);
        push_b(base + s.floating.tap_down, 0xfc407000u, kh_pad_b14_tap_down);
        push_b(base + s.floating.start_gest, 0x37200080u, kh_pad_b15_start_gest);
        if (has_non_gest) {
            push_b(base + s.floating.non_gest, s.floating.non_gest_word, kh_pad_b11_non_gest);
        }
        if (has_vel_enabled) {
            push_b(base + s.floating.vel_enabled, s.floating.vel_enabled_word, kh_pad_b12_vel_enabled);
        }
        const size_t core_b_end = bn;
        if (has_idle_guard) {
            push_b(base + s.floating.create_win_hidden, 0xaa0003e2u, kh_pad_b16_create_win);
            push_b(base + s.floating.close_win_hidden, 0xf85f83a0u, kh_pad_b17_close_win);
            push_b(base + s.floating.set_alpha_hidden, s.floating.set_alpha_word, kh_pad_b18_set_alpha);
            push_b(base + s.floating.draw_frame_hidden, s.floating.draw_frame_word, kh_pad_b19_draw_frame);
        }
        if (!push_b_ok) {
            has_floating = false;
            has_idle_guard = false;
            phase_b_count = 0u;
        } else {
            for (size_t i = fb; i < core_b_end; ++i) {
                if (kh::arm64::ReadWord(image, sites[i] - base) != expected[i]) {
                    has_floating = false;
                    has_idle_guard = false;
                    break;
                }
            }
            if (has_floating && has_idle_guard) {
                for (size_t i = core_b_end; i < bn; ++i) {
                    if (kh::arm64::ReadWord(image, sites[i] - base) != expected[i]) {
                        has_idle_guard = false;
                        bn = core_b_end;
                        break;
                    }
                }
            }
            phase_b_count = has_floating ? (bn - fb) : 0u;
        }
    }
    const uint32_t boot_active = (bootstrap_options & kNativePadDockEnabledBit) != 0u ? 1u : 0u;
    const uint32_t floating_boot_active =
        (boot_active != 0u && has_floating && (bootstrap_options & kNativePadDockFloatingBit) != 0u) ? 1u : 0u;

    __atomic_store_n(&kh_pad_dock_floating_trigger_zone, has_floating ? init_trigger_zone : 0u, __ATOMIC_RELEASE);

    // When Pad Dock is disabled at boot (the default), boot_active stays 0 for the
    // lifetime of this process. Skip mmap + all hot-path patches once every site
    // has been structurally resolved and verified against the live image.
    if (boot_active == 0u) {
        if (!EnsureLsposedMadviseGuard()) return false;
        __atomic_store_n(&kh_pad_dock_options, bootstrap_options, __ATOMIC_RELEASE);
        __atomic_store_n(&kh_pad_dock_boot_active, 0u, __ATOMIC_RELEASE);
        __atomic_store_n(&kh_pad_dock_floating_boot_active, 0u, __ATOMIC_RELEASE);
        __atomic_store_n(&kh_pad_dock_installed, 1u, __ATOMIC_RELEASE);
        if (has_floating) {
            __atomic_store_n(&kh_pad_dock_floating_installed, 1u, __ATOMIC_RELEASE);
        }
        __android_log_print(ANDROID_LOG_INFO, "KeiHomeDock",
                "Pad Dock verified (boot_active=0; deferred %zu+%zu patches, options=0x%x)",
                phase_a_count, phase_b_count, bootstrap_options);
        return true;
    }

    size_t active_b_count = !has_floating ? 0u : (floating_boot_active != 0u ? phase_b_count : 1u);
    const size_t total_count = phase_a_count + active_b_count;

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_pad_end) > size_t(page)) return false;

    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, total_count, page));
    if (!code && has_floating && floating_boot_active != 0u && has_idle_guard) {
        // Retry Phase B without optional idle-guard subgroup before falling back to Phase A alone.
        has_idle_guard = false;
        phase_b_count -= 4u;
        active_b_count = phase_b_count;
        code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, phase_a_count + active_b_count, page));
    }
    if (!code && has_floating) {
        // Retry Phase A alone if combined near-mmap span couldn't fit.
        has_floating = false;
        has_idle_guard = false;
        phase_b_count = 0u;
        active_b_count = 0u;
        code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, phase_a_count, page));
    }
    if (!code) return false;
    if (!PrepareRecentBridge(code, base, {s.recommend_max, s.check_tasks_changed, s.check_tasks_word})) {
        munmap(code, page);
        return false;
    }
    const auto put_word = [&](const uint8_t* label, uint32_t word) {
        memcpy(code + Offset(label), &word, sizeof(word));
    };
    const uintptr_t floating = uintptr_t(&kh_pad_dock_floating_boot_active);
    memcpy(code + Offset(kh_pad_floating_boot_ptr), &floating, sizeof(floating));
    const uintptr_t hidden_view = uintptr_t(&g_pad_dock_hidden_view_id);
    memcpy(code + Offset(kh_pad_hidden_view_ptr), &hidden_view, sizeof(hidden_view));
    put_word(kh_pad_start_app_true, 0x910082c0u | (s.start_app_word & 0x1fu));
    put_word(kh_pad_start_app_orig, s.start_app_word);
    put_word(kh_pad_start_app_pre_orig, s.start_app_pre_word);
    if (has_floating && floating_boot_active != 0u) {
        const uintptr_t zone = uintptr_t(&kh_pad_dock_floating_trigger_zone);
        const uintptr_t density_ret = base + s.floating.apply_density_ret;
        memcpy(code + Offset(kh_pad_zone_ptr), &zone, sizeof(zone));
        memcpy(code + Offset(kh_pad_density_ret), &density_ret, sizeof(density_ret));
        put_word(kh_pad_b14_dc_slot, s.floating.dc_slot_word);
        put_word(kh_pad_b14_hr_field, s.floating.hr_field_word);
        put_word(kh_pad_b14_rx_val, s.floating.rx_val_word);
        put_word(kh_pad_b14_rot_field, s.floating.rot_field_word);
        put_word(kh_pad_b14_tracker_field, s.floating.tracker_field_word);
        put_word(kh_pad_b14_dims_field, s.floating.dims_field_word);
        put_word(kh_pad_b13_gmsm_slot, s.floating.gmsm_slot_word);
        put_word(kh_pad_b13_gmsm_field, s.floating.gmsm_field_word);
        if (has_idle_guard) {
            put_word(kh_pad_b16_lmc_slot, s.floating.lmc_slot_word);
            put_word(kh_pad_b16_laptop_field, s.floating.laptop_field_word);
            put_word(kh_pad_b16_rx_val, s.floating.rx_val_word);
            put_word(kh_pad_b18_set_alpha_orig, s.floating.set_alpha_word);
            put_word(kh_pad_b19_fv_field, s.floating.draw_fv_field_word);
        }
    }

    const auto link = [&](const uint8_t* label, uintptr_t target) {
        return Link(code, label, target);
    };
    uint32_t branches[kMaxSites]{};
    for (size_t i = 0; i < phase_a_count; ++i) {
        if (!LauncherGlassBranch(sites[i], uintptr_t(code) + Offset(entries[i]), &branches[i])) {
            munmap(code, page);
            return false;
        }
    }
    if (has_floating) {
        for (size_t i = fb; i < fb + active_b_count; ++i) {
            if (!LauncherGlassBranch(sites[i], uintptr_t(code) + Offset(entries[i]), &branches[i])) {
                has_floating = false;
                has_idle_guard = false;
                phase_b_count = 0u;
                active_b_count = 0u;
                break;
            }
        }
    }

    const bool linked_a =
        link(kh_pad_ctrl_to_fall, base + s.ctrl_to + 4u) &&
        link(kh_pad_ctrl_to_pad, base + s.ctrl_to + 0x14u) &&
        link(kh_pad_compute_show_true, base + s.compute_show + 4u) &&
        link(kh_pad_compute_show_check, base + s.compute_show + 0x10u) &&
        link(kh_pad_show_normal_fall, base + s.show_normal + 4u) &&
        link(kh_pad_show_normal_false, base + s.show_normal + 0x1cu) &&
        link(kh_pad_dispatch_fold, base + s.dispatch_tbnz + 4u) &&
        link(kh_pad_dispatch_phone, base + s.dispatch_phone) &&
        link(kh_pad_hs_is_pad_orig, base + s.hs_is_pad + 4u) &&
        link(kh_pad_dc_is_pad_resume, base + s.dc_is_pad + 4u) &&
        link(kh_pad_hotseat_mode_true, base + s.is_pad_hotseat + 4u) &&
        link(kh_pad_hotseat_mode_fold, base + s.is_pad_hotseat + 0x0cu) &&
        link(kh_pad_large_dock_item_true, base + s.large_dock_item + 4u) &&
        link(kh_pad_large_dock_item_fold, base + s.large_dock_item + 0x0cu) &&
        link(kh_pad_item_spacing_16, base + s.item_spacing + 4u) &&
        link(kh_pad_item_spacing_8, base + s.item_spacing + 0x14u) &&
        link(kh_pad_show_search_resume, base + s.show_search + 4u) &&
        link(kh_pad_show_xiaoai_resume, base + s.show_xiaoai + 4u) &&
        link(kh_pad_mount_closing_mount, base + s.mount_closing + 4u) &&
        link(kh_pad_mount_closing_skip, base + s.mount_closing + 0xa0u) &&
        link(kh_pad_mount_normal_mount, base + s.mount_normal + 4u) &&
        link(kh_pad_mount_normal_skip, base + s.mount_normal_skip) &&
        link(kh_pad_handle_down_fall, base + s.handle_down + 4u) &&
        link(kh_pad_handle_down_skip, base + s.handle_down_skip) &&
        link(kh_pad_build_tag_fall, base + s.build_tag + 4u) &&
        link(kh_pad_build_tag_skip, base + s.build_tag + 0x4cu) &&
        link(kh_pad_start_app_resume, base + s.start_app + 4u) &&
        link(kh_pad_start_app_pre_resume, base + s.start_app_pre + 4u) &&
        link(kh_pad_cell_width_fold_fall, base + s.cell_width_fold + 4u) &&
        link(kh_pad_cell_width_fold_pad, base + s.cell_width_fold + 0x1cu) &&
        link(kh_pad_cell_width_pad_fall, base + s.cell_width_pad + 4u) &&
        link(kh_pad_cell_width_pad_skip, base + s.cell_width_pad + 0x38u) &&
        link(kh_pad_cancel_uninstall_pad, base + s.cancel_uninstall + 4u) &&
        link(kh_pad_cancel_uninstall_phone, base + s.cancel_uninstall + 0x20u) &&
        link(kh_pad_calc_pre_resume, base + s.calc_pre + 4u) &&
        link(kh_pad_calc_widen_resume, base + s.calc_widen + 4u) &&
        link(kh_pad_calc_height_resume, base + s.calc_height + 4u) &&
        link(kh_pad_calc_hpad_resume, base + s.calc_hpad + 4u) &&
        link(kh_pad_calc_icon_clamp_resume, base + s.calc_scaled_icon + 4u) &&
        link(kh_pad_handle_pan_down_fall, base + s.handle_pan_down + 4u) &&
        link(kh_pad_handle_pan_down_skip, base + s.handle_pan_down_skip) &&
        link(kh_pad_ovl_hs_type_pad, base + s.ovl_hs_type + 4u) &&
        link(kh_pad_ovl_hs_type_normal, base + s.ovl_hs_type + 0x0cu) &&
        link(kh_pad_ovl_hs_skip_fall, base + s.ovl_hs_skip + 4u) &&
        link(kh_pad_ovl_hs_skip_take, base + s.ovl_hs_skip_target) &&
        link(kh_pad_margin_bottom_resume, base + s.margin_bottom + 4u) &&
        link(kh_pad_pair_in_dock_true, base + s.pair_in_dock + 4u) &&
        link(kh_pad_pair_in_dock_fold, base + s.pair_in_dock + 0x0cu) &&
        (!has_hit_test ||
         (link(kh_pad_hit_test_fall, base + s.hit_test + 4u) &&
          link(kh_pad_hit_test_skip, base + s.hit_test_skip)));

    if (has_floating) {
        bool linked_b =
            link(kh_pad_b1_addon_init_fall, sites[fb + 0u] + 4u) &&
            link(kh_pad_b1_addon_init_proceed, base + s.floating.addon_init_proceed);
        if (linked_b && floating_boot_active != 0u) {
            linked_b =
                link(kh_pad_b2_create_win_fall, sites[fb + 1u] + 4u) &&
                link(kh_pad_b2_create_win_proceed, sites[fb + 1u] + 0x20u) &&
                link(kh_pad_b3_safe_area_fall, sites[fb + 2u] + 4u) &&
                link(kh_pad_b3_safe_area_skip, sites[fb + 2u] + 0x50u) &&
                link(kh_pad_b4_skip_pre_fall, sites[fb + 3u] + 4u) &&
                link(kh_pad_b4_skip_pre_check, base + s.floating.skip_pre_start_check) &&
                link(kh_pad_b5_start_mode_fall, sites[fb + 4u] + 4u) &&
                link(kh_pad_b5_start_mode_defer, base + s.floating.start_app_mode_defer) &&
                link(kh_pad_b6_dock_exists_fall, sites[fb + 5u] + 4u) &&
                link(kh_pad_b6_dock_exists_skip, sites[fb + 5u] + 0x0cu) &&
                link(kh_pad_b7_has_floating_fall, sites[fb + 6u] + 4u) &&
                link(kh_pad_b7_has_floating_fallback, base + s.floating.has_floating_fallback) &&
                link(kh_pad_b8_track_anim_fall, sites[fb + 7u] + 4u) &&
                link(kh_pad_b8_track_anim_skip, sites[fb + 7u] + 0x74u) &&
                link(kh_pad_b9_qs_horiz_fall, sites[fb + 8u] + 4u) &&
                link(kh_pad_b9_qs_horiz_proceed, base + s.floating.qs_horiz_proceed) &&
                link(kh_pad_b10_qs_set_fall, sites[fb + 9u] + 4u) &&
                link(kh_pad_b10_qs_set_skip, base + s.floating.qs_set_skip) &&
                link(kh_pad_b13_dock_gest_fall, sites[fb + 10u] + 4u) &&
                link(kh_pad_b13_dock_gest_false, sites[fb + 10u] + 0x88u) &&
                link(kh_pad_b14_resume, sites[fb + 11u] + 4u) &&
                link(kh_pad_b15_fall, sites[fb + 12u] + 4u) &&
                link(kh_pad_b15_normal, sites[fb + 12u] + 0x10u);
            size_t opt_idx = fb + 13u;
            if (linked_b && has_non_gest) {
                linked_b = link(kh_pad_b11_non_gest_fall, sites[opt_idx] + 4u) &&
                           link(kh_pad_b11_non_gest_skip, base + s.floating.non_gest_skip);
                ++opt_idx;
            }
            if (linked_b && has_vel_enabled) {
                linked_b = link(kh_pad_b12_vel_enabled_fall, sites[opt_idx] + 4u) &&
                           link(kh_pad_b12_vel_enabled_skip, base + s.floating.vel_enabled_skip);
                ++opt_idx;
            }
            if (linked_b && has_idle_guard) {
                const bool linked_idle =
                    link(kh_pad_b16_create_resume, sites[opt_idx + 0u] + 4u) &&
                    link(kh_pad_b17_close_resume, sites[opt_idx + 1u] + 4u) &&
                    link(kh_pad_b18_set_alpha_resume, sites[opt_idx + 2u] + 4u) &&
                    link(kh_pad_b19_nonempty, sites[opt_idx + 3u] + 4u) &&
                    link(kh_pad_b19_composite, base + s.floating.draw_frame_composite) &&
                    link(kh_pad_b19_skip, base + s.floating.draw_frame_skip);
                if (!linked_idle) {
                    has_idle_guard = false;
                    phase_b_count -= 4u;
                    active_b_count -= 4u;
                }
            }
        }
        if (!linked_b) {
            has_floating = false;
            has_idle_guard = false;
            phase_b_count = 0u;
            active_b_count = 0u;
        }
    }

    if (!linked_a || !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }

    // Keep boot_active flags zero while patching so any partial failure replays original paths cleanly.
    __atomic_store_n(&g_pad_dock_hidden_view_id, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_options, bootstrap_options, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_boot_active, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_floating_boot_active, 0u, __ATOMIC_RELEASE);

    if (PatchArm64InstructionsBatch(sites, expected, branches, phase_a_count) != kHookSuccess) {
        munmap(code, page);
        return false;
    }

    __atomic_store_n(&kh_pad_dock_boot_active, boot_active, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_dock_installed, 1u, __ATOMIC_RELEASE);

    size_t floating_installed_sites = 0u;
    if (has_floating) {
        // Phase A only requires B1 (addon_init) so DockStateManager initializes;
        // B2..B19 floating-window hooks are patched only when Floating Dock is active at boot.
        if (PatchArm64InstructionsBatch(sites + fb, expected + fb, branches + fb, active_b_count) == kHookSuccess) {
            floating_installed_sites = active_b_count;
            __atomic_store_n(&kh_pad_dock_floating_boot_active, floating_boot_active, __ATOMIC_RELEASE);
            __atomic_store_n(&kh_pad_dock_floating_installed, 1u, __ATOMIC_RELEASE);
        }
    }

    __android_log_print(ANDROID_LOG_INFO, "KeiHomeDock",
            "Pad Dock bridge installed: sites=%zu floating_sites=%zu/%zu idle_guard=%u boot_active=%u floating_boot_active=%u options=0x%x",
            phase_a_count, floating_installed_sites, phase_b_count,
            (floating_installed_sites == phase_b_count && floating_boot_active != 0u && has_idle_guard) ? 1u : 0u,
            boot_active,
            __atomic_load_n(&kh_pad_dock_floating_boot_active, __ATOMIC_ACQUIRE),
            bootstrap_options);
    return true;
}
