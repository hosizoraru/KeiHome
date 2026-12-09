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
        kh_icon_dim_refresh_loop2[], kh_icon_dim_config[], kh_icon_dim_end[];

extern "C" const uint8_t kh_dim_label_color[], kh_dim_badge_text[], kh_dim_badge_background[];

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

template <size_t N>
void* AllocateNear(const uintptr_t (&sites)[N], size_t size) {
    const uintptr_t aligned = sites[0] & ~(uintptr_t(size) - 1);
    for (uintptr_t distance = 0x1000000; distance < 0x7000000; distance += 0x1000000) {
        for (int sign = -1; sign <= 1; sign += 2) {
            const uintptr_t hint = sign > 0 ? aligned + distance : aligned - distance;
            void* mem = mmap(reinterpret_cast<void*>(hint), size, PROT_READ | PROT_WRITE,
                             MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
            if (mem == MAP_FAILED) continue;
            const uintptr_t base = reinterpret_cast<uintptr_t>(mem);
            bool in_range = true;
            for (size_t i = 0; i < N; ++i) {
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
    const size_t bytes = size_t(kh_icon_dim_end - kh_icon_dim_template);
    const size_t config_offset = size_t(kh_icon_dim_config - kh_icon_dim_template);
    if (page < 4096 || page > 65536 || (page & (page - 1)) ||
            bytes > size_t(page) || config_offset + 200u != bytes) {
        return Reject("icon dimming bridge ABI");
    }

    const uintptr_t sites[5] = {
        loaded.base + p.shortcut_branch_at,
        loaded.base + p.big_return_at,
        loaded.base + p.folder_load_at,
        loaded.base + p.refresh_loop1_at,
        loaded.base + p.refresh_loop2_at,
    };
    auto* bridge = static_cast<uint8_t*>(AllocateNear(sites, size_t(page)));
    if (!bridge) return Reject("near bridge unavailable");

    memcpy(bridge, kh_icon_dim_template, bytes);
    const uint64_t data[] = {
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
        loaded.base + p.label_color_store + 4,
        loaded.base + p.badge_text_store + 4,
        loaded.base + p.badge_background_store + 4,
    };
    static_assert(sizeof(data) == 200u);
    memcpy(bridge + config_offset, data, sizeof(data));
    __builtin___clear_cache(reinterpret_cast<char*>(bridge), reinterpret_cast<char*>(bridge) + bytes);
    if (mprotect(bridge, size_t(page), PROT_READ | PROT_EXEC)) {
        munmap(bridge, size_t(page));
        return Reject("bridge RX publication");
    }

    IconDimmingProfile again{};
    if (!ResolveIconDimming(image, &again, &why) || memcmp(&p, &again, sizeof(p))) {
        munmap(bridge, size_t(page));
        return Reject("image changed before publication");
    }

    const uintptr_t targets[5] = {
        reinterpret_cast<uintptr_t>(bridge) + size_t(kh_icon_dim_shortcut - kh_icon_dim_template),
        reinterpret_cast<uintptr_t>(bridge) + size_t(kh_icon_dim_big - kh_icon_dim_template),
        reinterpret_cast<uintptr_t>(bridge) + size_t(kh_icon_dim_folder - kh_icon_dim_template),
        reinterpret_cast<uintptr_t>(bridge) + size_t(kh_icon_dim_refresh_loop1 - kh_icon_dim_template),
        reinterpret_cast<uintptr_t>(bridge) + size_t(kh_icon_dim_refresh_loop2 - kh_icon_dim_template),
    };
    const uint32_t expected_words[5] = {
        p.shortcut_branch_expected,
        p.big_return_expected,
        p.folder_load_expected,
        p.refresh_loop_expected,
        p.refresh_loop_expected,
    };
    for (size_t i = 0; i < 5; ++i) {
        const uint32_t branch = UnconditionalBranch(sites[i], targets[i]);
        if (!branch) return Reject("branch range exceeded");
        if (PatchArm64Instruction(reinterpret_cast<void*>(sites[i]), expected_words[i], branch) != kHookSuccess) {
            return Reject("patch instruction transaction");
        }
    }

    __atomic_store_n(&kh_icon_dimming_installed, 1u, __ATOMIC_RELEASE);
    if (p.label_color_store) {
        const struct { size_t site; uint32_t store; const uint8_t* code; } colors[] = {
            {p.label_color_store, 0xf81d83a1, kh_dim_label_color},
            {p.badge_text_store, 0xf81d03a0, kh_dim_badge_text},
            {p.badge_background_store, 0xf81e03a0, kh_dim_badge_background},
        };
        bool ready = true;
        for (const auto& color : colors) {
            const uintptr_t site = loaded.base + color.site;
            const auto target = uintptr_t(bridge) + size_t(color.code - kh_icon_dim_template);
            const uint32_t branch = UnconditionalBranch(site, target);
            if (!branch || PatchArm64Instruction(reinterpret_cast<void*>(site), color.store, branch) != kHookSuccess) {
                ready = false;
                break;
            }
        }
        __atomic_store_n(&kh_label_badge_dimming_installed, uint32_t(ready), __ATOMIC_RELEASE);
    }
    __atomic_store_n(&g_install_state, 2u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeIconDim",
            "Icon dimming native hooks ready: shortcut=0x%zx big=0x%zx folder=0x%zx loop1=0x%zx loop2=0x%zx cs_pp=0x%x bm_pp=0x%x icon_id_pp=0x%x",
            p.shortcut_branch_at, p.big_return_at, p.folder_load_at,
            p.refresh_loop1_at, p.refresh_loop2_at,
            p.color_space_pp, p.blend_mode_pp, p.icon_id_pp);
    return true;
}
