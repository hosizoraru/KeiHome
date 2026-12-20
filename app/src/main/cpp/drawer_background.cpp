// SPDX-License-Identifier: Apache-2.0
#include "drawer_background.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_dbg_start[], kh_dbg_opts_ptr[], kh_dbg_end[];
extern const uint8_t kh_dbg_hl[], kh_dbg_hl_fall[], kh_dbg_hl_proceed[];
extern const uint8_t kh_dbg_cm[], kh_dbg_cm_fall[], kh_dbg_cm_proceed[];
extern const uint8_t kh_dbg_rad[], kh_dbg_rad_resume[];
}

namespace {
size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_dbg_start);
}
}  // namespace

bool InstallDrawerBackground(const IconHighlightImage& image, const DrawerBackgroundSites& s) {
    if (!s) return false;
    const auto base = uintptr_t(image.base);
    const uintptr_t sites[3] = {
        base + s.high_level_tbz,
        base + s.color_mode_beq,
        base + s.blur_radius_mul,
    };
    const uint32_t expected[3] = {0x362002c0u, 0x540002c0u, 0x1e610802u};
    const uint8_t* entries[3] = {kh_dbg_hl, kh_dbg_cm, kh_dbg_rad};

    for (size_t i = 0u; i < 3u; ++i) {
        if (kh::arm64::ReadWord(image, sites[i] - base) != expected[i]) return false;
    }

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_dbg_end) > size_t(page)) return false;

    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, 3u, page));
    if (!code) return false;
    memcpy(code, kh_dbg_start, Offset(kh_dbg_end));

    const uintptr_t opts_ptr = uintptr_t(&kh_drawer_bg_options);
    memcpy(code + Offset(kh_dbg_opts_ptr), &opts_ptr, sizeof(opts_ptr));

    const auto link = [&](const uint8_t* label, uintptr_t target) {
        auto* p = code + Offset(label);
        uint32_t b = 0u;
        if (!LauncherGlassBranch(uintptr_t(p), target, &b)) return false;
        memcpy(p, &b, sizeof(b));
        return true;
    };

    uint32_t branches[3]{};
    for (size_t i = 0u; i < 3u; ++i) {
        if (!LauncherGlassBranch(sites[i], uintptr_t(code) + Offset(entries[i]), &branches[i])) {
            munmap(code, page);
            return false;
        }
    }
    if (!link(kh_dbg_hl_fall, sites[0] + 4u) ||
        !link(kh_dbg_hl_proceed, sites[0] + 0x58u) ||
        !link(kh_dbg_cm_fall, sites[1] + 4u) ||
        !link(kh_dbg_cm_proceed, sites[1] + 0x58u) ||
        !link(kh_dbg_rad_resume, sites[2] + 4u) ||
        !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }

    if (PatchArm64InstructionsBatch(sites, expected, branches, 3u) != kHookSuccess) {
        munmap(code, page);
        return false;
    }

    __atomic_store_n(&kh_drawer_bg_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMaterial",
                        "Drawer background bridge installed: hl=0x%zx cm=0x%zx rad=0x%zx",
                        s.high_level_tbz, s.color_mode_beq, s.blur_radius_mul);
    return true;
}
