// SPDX-License-Identifier: Apache-2.0
#include "maml_hd_scale.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_mhd_start[], kh_mhd_root[], kh_mhd_quiet[], kh_mhd_quiet_resume[];
extern const uint8_t kh_mhd_mode_ptr[], kh_mhd_end[];
}

namespace {
size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_mhd_start);
}
}  // namespace

bool InstallMamlHdScale(const IconHighlightImage& image, const MamlHdScaleSites& s) {
    if (!s) return false;
    const auto base = uintptr_t(image.base);
    const uintptr_t sites[3] = {
        base + s.root_ret_scaled,
        base + s.root_ret_full,
        base + s.quiet_mov,
    };
    const uint32_t expected[3] = {0xd65f03c0u, 0xd65f03c0u, 0x4ea11c20u};
    const uint8_t* entries[3] = {kh_mhd_root, kh_mhd_root, kh_mhd_quiet};

    for (size_t i = 0u; i < 3u; ++i) {
        if (kh::arm64::ReadWord(image, sites[i] - base) != expected[i]) return false;
    }

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_mhd_end) > size_t(page)) return false;

    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, 3u, page));
    if (!code) return false;
    memcpy(code, kh_mhd_start, Offset(kh_mhd_end));

    const uintptr_t mode_ptr = uintptr_t(&kh_maml_hd_scale_mode);
    memcpy(code + Offset(kh_mhd_mode_ptr), &mode_ptr, sizeof(mode_ptr));

    uint32_t quiet_resume_b = 0u;
    if (!LauncherGlassBranch(uintptr_t(code + Offset(kh_mhd_quiet_resume)), sites[2] + 4u,
                             &quiet_resume_b)) {
        munmap(code, page);
        return false;
    }
    memcpy(code + Offset(kh_mhd_quiet_resume), &quiet_resume_b, sizeof(quiet_resume_b));

    uint32_t branches[3]{};
    for (size_t i = 0u; i < 3u; ++i) {
        if (!LauncherGlassBranch(sites[i], uintptr_t(code) + Offset(entries[i]), &branches[i])) {
            munmap(code, page);
            return false;
        }
    }
    if (!SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }

    if (PatchArm64InstructionsBatch(sites, expected, branches, 3u) != kHookSuccess) {
        munmap(code, page);
        return false;
    }

    __atomic_store_n(&kh_maml_hd_scale_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMaml",
                        "MAML HD scale bridge installed: root=(0x%zx,0x%zx) quiet=0x%zx",
                        s.root_ret_scaled, s.root_ret_full, s.quiet_mov);
    return true;
}
