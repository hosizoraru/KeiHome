// SPDX-License-Identifier: Apache-2.0
#include "pad_recents.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_pr_start[], kh_pr_end[];
extern const uint8_t kh_pr_enabled_ptr[], kh_pr_rev_ptr[], kh_pr_applied_ptr[], kh_pr_layout_cfg_ret[];
extern const uint8_t kh_pr_branch_table[], kh_pr_store_table[];
extern const uint8_t kh_pr_screen_aware[], kh_pr_screen_aware_orig[], kh_pr_screen_aware_pad[], kh_pr_screen_aware_phone[];
extern const uint8_t kh_pr_sync_start[], kh_pr_sync_epilogue[], kh_pr_tail_refresh_layout[];
extern const uint8_t kh_pr_mem_coords[], kh_pr_mem_coords_rot_mov[], kh_pr_mem_coords_resume[];
extern const uint8_t kh_pr_mem_side[], kh_pr_mem_side_resume[];
extern const uint8_t kh_pr_pad_ovl_vis[], kh_pr_pad_ovl_rot_mov[], kh_pr_pad_ovl_vis_resume[];
extern const uint8_t kh_pr_fold_clear_gate[], kh_pr_fold_clear_rot_mov[];
extern const uint8_t kh_pr_fold_clear_gate_shrink[], kh_pr_fold_clear_gate_render[];
extern const uint8_t kh_pr_fold_clear_coords[], kh_pr_fold_clear_coords_resume[];
extern const uint8_t kh_pr_recents_dock_hide[], kh_pr_rc_static_ldr[], kh_pr_rc_rot_mov[];
extern const uint8_t kh_pr_rh_static_ldr[], kh_pr_rh_sentinel_ldr[];
extern const uint8_t kh_pr_recents_dock_hide_fall[], kh_pr_recents_dock_hide_take[];
}

namespace {
constexpr size_t kSlotBytes = 24u;
constexpr uint32_t kCbnzW16Plus8 = 0x35000050u;   // cbnz w16, +0x08 (force fallthrough when on  -> +0x10)
constexpr uint32_t kCbnzW16Plus12 = 0x35000070u;  // cbnz w16, +0x0c (force taken when on        -> +0x14)
constexpr uint32_t kCbzW16Plus12 = 0x34000070u;   // cbz  w16, +0x0c (force taken when off       -> +0x14)
constexpr uint32_t kMovX15X29 = 0xaa1d03efu;
constexpr uint32_t kRetWord = 0xd65f03c0u;
constexpr uint32_t kMemInfoTopStoreWord = 0xfc00f000u;  // stur d0, [x0, #0xf]
constexpr uint32_t kMemInfoEndStoreWord = 0xb8017001u;  // stur w1, [x0, #0x17]
constexpr uint32_t kPadOvlVisStoreWord = 0xf81e83a0u;   // stur x0, [x29, #-0x18]

size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_pr_start);
}

uint32_t RetargetTbzPlus8(uint32_t orig_word) {
    // Preserve op (tbz/tbnz), bit index, and Rt; rewrite imm14 to +2 (+8 bytes).
    return (orig_word & 0xfff8001fu) | (2u << 5u);
}
}  // namespace

bool InstallPadRecents(const IconHighlightImage& image, const PadRecentsSites& s) {
    if (!s) return false;

    const auto base = uintptr_t(image.base);
    // Fixed sites: screen_aware + 3 sync tail-calls + mem_info_coords + mem_info_side +
    //              pad_ovl_vis + fold_clear_gate + fold_clear_coords + recents_dock_hide
    constexpr size_t kFixedSites = 10u;
    constexpr size_t kMaxSites = kFixedSites + kPadRecentsMaxBranchSites + kPadRecentsMaxStoreSites;

    uintptr_t patch_sites[kMaxSites]{};
    uint32_t expected_words[kMaxSites]{};
    uintptr_t entry_offsets[kMaxSites]{};
    size_t count = 0u;

    auto push = [&](uintptr_t va, uint32_t word, uintptr_t stub_off) {
        patch_sites[count] = va;
        expected_words[count] = word;
        entry_offsets[count] = stub_off;
        ++count;
    };

    push(base + s.screen_aware.site, s.screen_aware.word, Offset(kh_pr_screen_aware));
    push(base + s.sync_recents_start, kRetWord, Offset(kh_pr_sync_start));
    push(base + s.sync_refresh_recents, kMovX15X29, Offset(kh_pr_sync_epilogue));
    push(base + s.sync_cancel_fallback, kMovX15X29, Offset(kh_pr_sync_epilogue));
    push(base + s.mem_info_coords, kMemInfoTopStoreWord, Offset(kh_pr_mem_coords));
    push(base + s.mem_info_side, kMemInfoEndStoreWord, Offset(kh_pr_mem_side));
    push(base + s.pad_ovl_vis, kPadOvlVisStoreWord, Offset(kh_pr_pad_ovl_vis));
    push(base + s.fold_clear_gate.site, s.fold_clear_gate.word, Offset(kh_pr_fold_clear_gate));
    push(base + s.fold_clear_coords, kMemInfoTopStoreWord, Offset(kh_pr_fold_clear_coords));

    const size_t branch_table_off = Offset(kh_pr_branch_table);
    for (size_t i = 0u; i < s.branch_count; ++i) {
        push(base + s.branches[i].site, s.branches[i].word, branch_table_off + i * kSlotBytes);
    }

    const size_t store_table_off = Offset(kh_pr_store_table);
    for (size_t i = 0u; i < s.store_count; ++i) {
        push(base + s.stores[i].site, s.stores[i].word, store_table_off + i * kSlotBytes);
    }

    // Keep recents_dock_hide last: its enabled==0 path actively takes belowScreen, so
    // placing it at the end guarantees any partial failure earlier remains completely inert.
    push(base + s.recents_dock_hide.site, s.recents_dock_hide.word, Offset(kh_pr_recents_dock_hide));

    for (size_t i = 0u; i < count; ++i) {
        if (kh::arm64::ReadWord(image, patch_sites[i] - base) != expected_words[i]) return false;
    }

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_pr_end) > size_t(page)) return false;

    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(patch_sites, count, page));
    if (!code) return false;
    memcpy(code, kh_pr_start, Offset(kh_pr_end));

    const auto put_u64 = [&](const uint8_t* label, uintptr_t value) {
        memcpy(code + Offset(label), &value, sizeof(value));
    };
    const auto put_word_at = [&](size_t off, uint32_t word) {
        memcpy(code + off, &word, sizeof(word));
    };
    const auto link_at = [&](size_t off, uintptr_t target) {
        uint32_t b = 0u;
        if (!LauncherGlassBranch(uintptr_t(code) + off, target, &b)) return false;
        memcpy(code + off, &b, sizeof(b));
        return true;
    };

    put_u64(kh_pr_enabled_ptr, uintptr_t(&kh_pad_recents_enabled));
    put_u64(kh_pr_rev_ptr, uintptr_t(&kh_pad_recents_revision));
    put_u64(kh_pr_applied_ptr, uintptr_t(&kh_pad_recents_applied));
    put_u64(kh_pr_layout_cfg_ret, base + s.layout_config_ret);

    const uint32_t mov_x17_rot = 0xd2800011u | ((s.rc_rot_offset & 0xffffu) << 5u);
    put_word_at(Offset(kh_pr_screen_aware_orig), RetargetTbzPlus8(s.screen_aware.word));
    put_word_at(Offset(kh_pr_mem_coords_rot_mov), mov_x17_rot);
    put_word_at(Offset(kh_pr_pad_ovl_rot_mov), mov_x17_rot);
    put_word_at(Offset(kh_pr_fold_clear_rot_mov), mov_x17_rot);
    put_word_at(Offset(kh_pr_rc_rot_mov), mov_x17_rot);
    if (s.rc_static_ldr != 0u) {
        put_word_at(Offset(kh_pr_rc_static_ldr), s.rc_static_ldr);
    }
    put_word_at(Offset(kh_pr_rh_static_ldr), s.rh_static_ldr);
    put_word_at(Offset(kh_pr_rh_sentinel_ldr), s.rh_sentinel_ldr);
    bool linked =
        link_at(Offset(kh_pr_screen_aware_pad), base + s.screen_aware.site + 4u) &&
        link_at(Offset(kh_pr_screen_aware_phone), base + s.screen_aware.target) &&
        link_at(Offset(kh_pr_tail_refresh_layout), base + s.refresh_layout_type) &&
        link_at(Offset(kh_pr_mem_coords_resume), base + s.mem_info_coords + 8u) &&
        link_at(Offset(kh_pr_mem_side_resume), base + s.mem_info_side + 4u) &&
        link_at(Offset(kh_pr_pad_ovl_vis_resume), base + s.pad_ovl_vis + 4u) &&
        link_at(Offset(kh_pr_fold_clear_gate_shrink), base + s.fold_clear_gate.site + 4u) &&
        link_at(Offset(kh_pr_fold_clear_gate_render), base + s.fold_clear_gate.target) &&
        link_at(Offset(kh_pr_fold_clear_coords_resume), base + s.fold_clear_coords + 8u) &&
        link_at(Offset(kh_pr_recents_dock_hide_fall), base + s.recents_dock_hide.site + 4u) &&
        link_at(Offset(kh_pr_recents_dock_hide_take), base + s.recents_dock_hide.target);

    for (size_t i = 0u; linked && i < s.branch_count; ++i) {
        const size_t slot = branch_table_off + i * kSlotBytes;
        const uint32_t gate = s.branches[i].force_take_when_off
            ? kCbzW16Plus12
            : (s.branches[i].force_take ? kCbnzW16Plus12 : kCbnzW16Plus8);
        put_word_at(slot + 0x08u, gate);
        put_word_at(slot + 0x0cu, RetargetTbzPlus8(s.branches[i].word));
        linked = link_at(slot + 0x10u, base + s.branches[i].site + 4u) &&
                 link_at(slot + 0x14u, base + s.branches[i].target);
    }

    for (size_t i = 0u; linked && i < s.store_count; ++i) {
        const size_t slot = store_table_off + i * kSlotBytes;
        put_word_at(slot + 0x0cu, 0x910082c0u | (s.stores[i].word & 0x1fu));
        put_word_at(slot + 0x10u, s.stores[i].word);
        linked = link_at(slot + 0x14u, base + s.stores[i].site + 4u);
    }

    uint32_t entry_branches[kMaxSites]{};
    for (size_t i = 0u; linked && i < count; ++i) {
        if (!LauncherGlassBranch(patch_sites[i], uintptr_t(code) + entry_offsets[i], &entry_branches[i])) {
            linked = false;
        }
    }

    if (!linked || !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }

    // Keep enabled=0 and revision==applied while patching so any partial failure stays inert.
    __atomic_store_n(&kh_pad_recents_enabled, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_recents_revision, 0u, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_pad_recents_applied, 0u, __ATOMIC_RELEASE);

    if (PatchArm64InstructionsBatch(patch_sites, expected_words, entry_branches, count) != kHookSuccess) {
        return false;
    }

    __atomic_store_n(&kh_pad_recents_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeRecents",
            "Pad Recents bridge installed: total_sites=%zu branches=%zu stores=%zu",
            count, s.branch_count, s.store_count);
    return true;
}
