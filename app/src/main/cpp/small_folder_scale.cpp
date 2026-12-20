// SPDX-License-Identifier: Apache-2.0
#include "small_folder_scale.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_sfs_start[], kh_sfs_entry[], kh_sfs_orig[], kh_sfs_pct_ptr[], kh_sfs_end[];
}

namespace {
size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_sfs_start);
}
}  // namespace

bool InstallSmallFolderScale(const IconHighlightImage& image, const SmallFolderScaleSites& s) {
    if (!s) return false;
    const auto base = uintptr_t(image.base);
    const uintptr_t site = base + s.cal_item_bl;
    if (kh::arm64::ReadWord(image, s.cal_item_bl) != s.orig_word) return false;

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_sfs_end) > size_t(page)) return false;

    const uintptr_t sites[1] = {site};
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, 1u, page));
    if (!code) return false;
    memcpy(code, kh_sfs_start, Offset(kh_sfs_end));

    const uintptr_t pct_ptr = uintptr_t(&kh_small_folder_scale_pct);
    memcpy(code + Offset(kh_sfs_pct_ptr), &pct_ptr, sizeof(pct_ptr));

    uint32_t tail_branch = 0u;
    if (!LauncherGlassBranch(uintptr_t(code + Offset(kh_sfs_orig)), base + s.strategy_target,
                             &tail_branch)) {
        munmap(code, page);
        return false;
    }
    memcpy(code + Offset(kh_sfs_orig), &tail_branch, sizeof(tail_branch));

    uint32_t entry_b = 0u;
    if (!LauncherGlassBranch(site, uintptr_t(code + Offset(kh_sfs_entry)), &entry_b) ||
        !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }
    // Preserve BL (bit 31 = 1) so x30 retains tail + 4 on return from FolderLayoutStrategy.calItemSize.
    const uint32_t entry_bl = entry_b | 0x80000000u;
    if (PatchArm64Instruction(reinterpret_cast<void*>(site), s.orig_word, entry_bl) != kHookSuccess) {
        munmap(code, page);
        return false;
    }

    __atomic_store_n(&kh_small_folder_scale_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMaterial",
                        "1x1 small folder scale bridge installed: bl=0x%zx target=0x%zx",
                        s.cal_item_bl, s.strategy_target);
    return true;
}
