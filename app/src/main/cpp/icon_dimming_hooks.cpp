// SPDX-License-Identifier: Apache-2.0
#include "icon_dimming_hooks.h"
#include "icon_dimming_profile.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"
#include "verified_elf_image.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" const uint8_t kh_icon_dim_template[], kh_icon_dim_shortcut[],
        kh_icon_dim_big[], kh_icon_dim_folder[], kh_icon_dim_refresh_loop1[],
        kh_icon_dim_refresh_phase1_done[], kh_icon_dim_refresh_loop_back[],
        kh_icon_dim_refresh_loop2[], kh_icon_dim_config[], kh_icon_dim_end[];

extern "C" const uint8_t kh_dim_label_color[], kh_dim_badge_text[], kh_dim_badge_background[];

extern "C" const uint8_t kh_dim_badge_text_stateful[], kh_dim_badge_background_stateful[];

namespace {
uint32_t g_install_state = 0;

bool Reject(const char* why) {
    __android_log_print(ANDROID_LOG_WARN, "KeiHomeIconDim", "Icon dimming inactive: %s", why);
    return false;
}

uint32_t UnconditionalBranch(uintptr_t from, uintptr_t to) {
    const int64_t delta = int64_t(to) - int64_t(from);
    if ((delta & 3) || delta < -0x8000000 || delta >= 0x8000000) return 0;
    return 0x14000000u | (uint32_t(delta / 4) & 0x3ffffffu);
}

struct IconDimmingBridgeConfig {
    uint64_t enabled, alpha, color_tag, filter_tag, widget_tag, color_space_pp, blend_mode_pp;
    uint64_t disabled, store, shortcut_return, folder, this_slot, icon_field, widget_slot;
    uint64_t icon_id_pp, body1, notify1, exit1, body2, notify2, exit2;
    uint64_t labels, title_resume, text_resume, background_resume;
    uint64_t active_tags_ft, phase1_body, phase1_back, phase2_body, folders;
};
static_assert(sizeof(IconDimmingBridgeConfig) == 240);
static_assert(offsetof(IconDimmingBridgeConfig, icon_id_pp) == 112);
static_assert(offsetof(IconDimmingBridgeConfig, labels) == 168);
static_assert(offsetof(IconDimmingBridgeConfig, background_resume) == 192);
static_assert(offsetof(IconDimmingBridgeConfig, active_tags_ft) == 200);
static_assert(offsetof(IconDimmingBridgeConfig, phase1_body) == 208);
static_assert(offsetof(IconDimmingBridgeConfig, phase1_back) == 216);
static_assert(offsetof(IconDimmingBridgeConfig, phase2_body) == 224);
static_assert(offsetof(IconDimmingBridgeConfig, folders) == 232);

bool SameCoreProfile(const IconDimmingProfile& a, const IconDimmingProfile& b) {
    return a.color_tag == b.color_tag &&
           a.filter_tag == b.filter_tag &&
           a.widget_tag == b.widget_tag &&
           a.color_space_pp == b.color_space_pp &&
           a.blend_mode_pp == b.blend_mode_pp &&
           a.shortcut_branch_at == b.shortcut_branch_at &&
           a.shortcut_disabled_resume == b.shortcut_disabled_resume &&
           a.shortcut_store_resume == b.shortcut_store_resume &&
           a.shortcut_return_resume == b.shortcut_return_resume &&
           a.shortcut_branch_expected == b.shortcut_branch_expected &&
           a.shortcut_this_slot == b.shortcut_this_slot &&
           a.shortcut_icon_field == b.shortcut_icon_field &&
           a.big_return_at == b.big_return_at &&
           a.big_return_expected == b.big_return_expected &&
           a.folder_load_at == b.folder_load_at &&
           a.folder_load_expected == b.folder_load_expected &&
           a.folder_widget_slot == b.folder_widget_slot &&
           a.icon_id_pp == b.icon_id_pp &&
           a.refresh_loop1_at == b.refresh_loop1_at &&
           a.refresh_loop1_body == b.refresh_loop1_body &&
           a.refresh_loop1_notify == b.refresh_loop1_notify &&
           a.refresh_loop1_exit == b.refresh_loop1_exit &&
           a.refresh_loop2_at == b.refresh_loop2_at &&
           a.refresh_loop2_body == b.refresh_loop2_body &&
           a.refresh_loop2_notify == b.refresh_loop2_notify &&
           a.refresh_loop2_exit == b.refresh_loop2_exit &&
           a.refresh_loop_expected == b.refresh_loop_expected;
}

bool StubOffset(const uint8_t* sym, uintptr_t tpl_addr, size_t limit, size_t* out) {
    const uintptr_t addr = reinterpret_cast<uintptr_t>(sym);
    if (addr < tpl_addr || addr - tpl_addr > limit) return false;
    *out = size_t(addr - tpl_addr);
    return true;
}

struct Patch {
    size_t offset;
    uint32_t expected;
    const uint8_t* stub;
};

void* AllocateNear(const uintptr_t* sites, size_t count, size_t size) {
    const uintptr_t aligned = sites[0] & ~(uintptr_t(size) - 1);
    for (uintptr_t distance = 0x1000000; distance < 0x7000000; distance += 0x1000000) {
        for (int sign = -1; sign <= 1; sign += 2) {
            const uintptr_t hint = sign > 0 ? aligned + distance : aligned - distance;
            void* mem = mmap(reinterpret_cast<void*>(hint), size, PROT_READ | PROT_WRITE,
                             MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
            if (mem == MAP_FAILED) continue;
            const uintptr_t base = reinterpret_cast<uintptr_t>(mem);
            bool in_range = true;
            for (size_t i = 0; i < count; ++i) {
                if (!sites[i]) continue;
                const int64_t d = int64_t(base) - int64_t(sites[i]);
                if (d < -0x7f00000 || d >= 0x7f00000) {
                    in_range = false;
                    break;
                }
            }
            if (in_range) return mem;
            munmap(mem, size);
        }
    }
    return nullptr;
}
}  // namespace

bool InstallIconDimmingForVerifiedImage(const VerifiedDartImage& loaded,
        const IconDimmingProfile* pristine) {
    uint32_t expected = 0;
    if (!__atomic_compare_exchange_n(&g_install_state, &expected, 1u, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
        return expected == 2u;
    }
    if (!loaded.valid) return Reject("missing live image");
    const IconHighlightImage image = loaded.HighlightView();
    IconDimmingProfile p{};
    const char* why = nullptr;
    if (pristine) p = *pristine;
    else if (!ResolveIconDimming(image, &p, &why)) return Reject(why ? why : "incomplete image");

    const long page = sysconf(_SC_PAGESIZE);
    const uintptr_t tpl_addr = reinterpret_cast<uintptr_t>(kh_icon_dim_template);
    const uintptr_t end_addr = reinterpret_cast<uintptr_t>(kh_icon_dim_end);
    const uintptr_t cfg_addr = reinterpret_cast<uintptr_t>(kh_icon_dim_config);
    if (page < 4096 || page > 65536 || (page & (page - 1)) ||
            end_addr <= tpl_addr || cfg_addr < tpl_addr || cfg_addr > end_addr) {
        return Reject("icon dimming bridge ABI");
    }
    const size_t bytes = size_t(end_addr - tpl_addr);
    const size_t config_offset = size_t(cfg_addr - tpl_addr);
    if (bytes > 4096u || bytes > size_t(page) ||
            config_offset + sizeof(IconDimmingBridgeConfig) != bytes) {
        return Reject("icon dimming bridge ABI");
    }

    const Patch patches[] = {
        {p.shortcut_branch_at, p.shortcut_branch_expected, kh_icon_dim_shortcut},
        {p.big_return_at, p.big_return_expected, kh_icon_dim_big},
        {p.folder_load_at, p.folder_load_expected, kh_icon_dim_folder},
        {p.refresh_loop1_at, p.refresh_loop_expected, kh_icon_dim_refresh_loop1},
        {p.refresh_loop2_at, p.refresh_loop_expected, kh_icon_dim_refresh_loop2},
        {p.label_color_store, 0xf81d83a1, kh_dim_label_color},
        {p.badge_text_store, p.stateful_badge ? 0xb800b020u : 0xf81d03a0u,
         p.stateful_badge ? kh_dim_badge_text_stateful : kh_dim_badge_text},
        {p.badge_background_store, p.stateful_badge ? 0xf81f03a2u : 0xf81e03a0u,
         p.stateful_badge ? kh_dim_badge_background_stateful : kh_dim_badge_background},
        // Install back edge before phase1_done so a cross-page failure never enters Phase 2.
        {p.refresh_loop_back_at, 0x17ffff2c, kh_icon_dim_refresh_loop_back},
        {p.refresh_phase1_done_at, 0x5400188a, kh_icon_dim_refresh_phase1_done},
        {p.pair_return_at, p.big_return_expected, kh_icon_dim_big},
        {p.stacked_return_at, p.big_return_expected, kh_icon_dim_big},
        {p.asset_return_at, p.big_return_expected, kh_icon_dim_big},
    };
    constexpr size_t count = sizeof(patches) / sizeof(Patch);
    uintptr_t sites[count]{};
    for (size_t i = 0; i < count; ++i)
        if (patches[i].offset) sites[i] = loaded.base + patches[i].offset;
    // Prefer a bridge reachable by all resolved sites; fall back to core-only reachability
    // so distant optional sites cannot disable core dimming.
    auto* bridge = static_cast<uint8_t*>(AllocateNear(sites, count, size_t(page)));
    if (!bridge) bridge = static_cast<uint8_t*>(AllocateNear(sites, 5, size_t(page)));
    if (!bridge) return Reject("near bridge unavailable");

    memcpy(bridge, kh_icon_dim_template, bytes);
    const uintptr_t refresh = p.refresh_phase1_done_at
            ? loaded.base + p.refresh_phase1_done_at - 0x130 : 0u;
    const IconDimmingBridgeConfig data = {
        reinterpret_cast<uintptr_t>(&kh_icon_dimming_enabled),
        reinterpret_cast<uintptr_t>(&kh_icon_dimming_alpha_bits),
        p.color_tag,
        p.filter_tag,
        p.widget_tag,
        p.color_space_pp,
        p.blend_mode_pp,
        loaded.base + p.shortcut_disabled_resume,
        loaded.base + p.shortcut_store_resume,
        loaded.base + p.shortcut_return_resume,
        loaded.base + p.folder_load_at + 4u,
        uint64_t(int64_t(p.shortcut_this_slot)),
        p.shortcut_icon_field,
        uint64_t(int64_t(p.folder_widget_slot)),
        p.icon_id_pp,
        loaded.base + p.refresh_loop1_body,
        loaded.base + p.refresh_loop1_notify,
        loaded.base + p.refresh_loop1_exit,
        loaded.base + p.refresh_loop2_body,
        loaded.base + p.refresh_loop2_notify,
        loaded.base + p.refresh_loop2_exit,
        reinterpret_cast<uintptr_t>(&kh_label_badge_dimming_enabled),
        p.label_color_store ? loaded.base + p.label_color_store + 4 : 0u,
        p.badge_text_store ? loaded.base + p.badge_text_store + 4 : 0u,
        p.badge_background_store ? loaded.base + p.badge_background_store + 4 : 0u,
        refresh ? p.active_tags_ft : 0u,
        refresh ? refresh + 0x134 : 0u,
        refresh ? refresh + 0xec : 0u,
        refresh ? refresh + 0x314 : 0u,
        refresh ? refresh + 0x440 : 0u,
    };
    memcpy(bridge + config_offset, &data, sizeof(data));
    __builtin___clear_cache(reinterpret_cast<char*>(bridge), reinterpret_cast<char*>(bridge) + bytes);
    if (mprotect(bridge, size_t(page), PROT_READ | PROT_EXEC)) {
        munmap(bridge, size_t(page));
        return Reject("bridge RX publication");
    }

    IconDimmingProfile again{};
    if (!ResolveIconDimming(image, &again, &why) || !SameCoreProfile(p, again)) {
        munmap(bridge, size_t(page));
        return Reject("image changed before publication");
    }

    auto install = [&](size_t first, size_t n) {
        uint32_t expected_words[5], branches[5];
        if (n > 5 || first + n > count) return false;
        for (size_t i = 0; i < n; ++i) {
            const auto& patch = patches[first + i];
            size_t stub_off = 0;
            if (!patch.offset || !StubOffset(patch.stub, tpl_addr, config_offset, &stub_off) ||
                    (stub_off & 3u) != 0u) return false;
            const auto target = uintptr_t(bridge) + stub_off;
            branches[i] = UnconditionalBranch(sites[first + i], target);
            if (!branches[i]) return false;
            expected_words[i] = patch.expected;
        }
        return PatchArm64InstructionsBatch(sites + first, expected_words, branches, n) == kHookSuccess;
    };
    if (!install(0, 5)) return Reject("core patch transaction");
    __atomic_store_n(&kh_icon_dimming_installed, 1u, __ATOMIC_RELEASE);
    const bool colors_ok = p.stateful_badge == again.stateful_badge &&
            p.label_color_store == again.label_color_store &&
            p.badge_text_store == again.badge_text_store &&
            p.badge_background_store == again.badge_background_store;
    const bool colors = colors_ok && install(5, 3);
    __atomic_store_n(&kh_label_badge_dimming_installed, uint32_t(colors), __ATOMIC_RELEASE);
    const bool mounted_ok = p.refresh_loop_back_at == again.refresh_loop_back_at &&
            p.refresh_phase1_done_at == again.refresh_phase1_done_at &&
            p.active_tags_ft == again.active_tags_ft;
    // Publish and I-cache flush back edge before phase1_done (separate pages on 4 KiB devices).
    const bool mounted = mounted_ok && install(8, 1) && install(9, 1);
    const bool pair = p.pair_return_at == again.pair_return_at && install(10, 1);
    const bool stacked = p.stacked_return_at == again.stacked_return_at && install(11, 1);
    const bool asset = p.asset_return_at == again.asset_return_at && install(12, 1);
    __atomic_store_n(&g_install_state, 2u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeIconDim",
            "Icon dimming native hooks ready: shortcut=0x%zx big=0x%zx folder=0x%zx loop1=0x%zx loop2=0x%zx cs_pp=0x%x bm_pp=0x%x icon_id_pp=0x%x "
            "label_badges=%d mounted=%d pair=%d stacked=%d asset=%d",
            p.shortcut_branch_at, p.big_return_at, p.folder_load_at,
            p.refresh_loop1_at, p.refresh_loop2_at,
            p.color_space_pp, p.blend_mode_pp, p.icon_id_pp,
            colors, mounted, pair, stacked, asset);
    return true;
}
