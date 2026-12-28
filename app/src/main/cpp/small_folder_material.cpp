// SPDX-License-Identifier: Apache-2.0
#include "small_folder_material.h"
#include "arm64_aot_analyzer.h"
#include "icon_highlight_hooks.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_folder_template[], kh_folder_end[], kh_folder_field[], kh_folder_stock[];
extern const uint8_t kh_folder_default[], kh_folder_resume[], kh_folder_policy[];
}

namespace {
// The bridges replay the OEM instruction until all required sites are installed.
const uint32_t* activePolicy = nullptr;
size_t offset(const uint8_t* label) {
    return reinterpret_cast<uintptr_t>(label) - reinterpret_cast<uintptr_t>(kh_folder_template);
}
}

bool InstallSmallFolderMaterial(const IconHighlightImage& image, const SmallFolderMaterial& p) {
    const long page = sysconf(_SC_PAGESIZE);
    const size_t stride = offset(kh_folder_end);
    const unsigned count = p.background ? 2u : 1u;
    if (!p.build || page <= 0 || !stride || stride > size_t(page) / count ||
            kh::arm64::ReadWord(image, p.build) != p.defaultIconLoad ||
            (count == 2 && kh::arm64::ReadWord(image, p.background) != p.defaultIconLoad)) return false;
    uintptr_t sites[] = {reinterpret_cast<uintptr_t>(image.base) + p.build,
                         reinterpret_cast<uintptr_t>(image.base) + p.background};
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, count, size_t(page)));
    if (!code) return false;
    uint32_t branches[2]{};
    for (unsigned i = 0; i < count; ++i) {
        auto* bridge = code + i * stride;
        const auto base = reinterpret_cast<uintptr_t>(bridge);
        uint32_t resume = 0;
        if (!LauncherGlassBranch(sites[i], base, &branches[i]) ||
                !LauncherGlassBranch(base + offset(kh_folder_resume), sites[i] + 4, &resume)) {
            munmap(code, size_t(page));
            return false;
        }
        memcpy(bridge, kh_folder_template, stride);
        const uint32_t field = 0xd2800001u | (p.folderField << 5); // mov x1, #field
        const auto policy = reinterpret_cast<uintptr_t>(&activePolicy);
        memcpy(bridge + offset(kh_folder_default), &p.defaultIconLoad, 4);
        memcpy(bridge + offset(kh_folder_stock), &p.defaultIconLoad, 4);
        memcpy(bridge + offset(kh_folder_field), &field, 4);
        memcpy(bridge + offset(kh_folder_resume), &resume, 4);
        memcpy(bridge + offset(kh_folder_policy), &policy, sizeof(policy));
    }
    if (!SealLauncherGlassCode(code, size_t(page))) {
        munmap(code, size_t(page));
        return false;
    }
    // A failed patch may already be reachable if restoring page protection failed.
    for (unsigned i = 0; i < count; ++i)
        if (PatchArm64Instruction(reinterpret_cast<void*>(sites[i]), p.defaultIconLoad,
                                 branches[i]) != kHookSuccess) return false;
    __atomic_store_n(&activePolicy, &kh_theme_materials_enabled, __ATOMIC_RELEASE);
    return true;
}
