// SPDX-License-Identifier: Apache-2.0
#include "maml_icon_update.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_cover_start[], kh_cover_child[], kh_cover_wrapper[], kh_cover_read[], kh_cover_end[];
extern const uint8_t kh_update_fields[], kh_update_proxy[], kh_update_sync[], kh_update_clock[],
    kh_update_clock_flag[], kh_update_refresh[];
}

void InstallMamlIconUpdate(const IconHighlightImage& image, MamlIconUpdate update) {
    if (!update) return;
    const auto base = uintptr_t(image.base);
    const uintptr_t calls[] = {base + update.proxyCall, base + update.clockCall, base + update.cover};
    const uint8_t* entries[] = {update.copiesWidgetFields ? kh_update_fields : kh_update_proxy,
                                kh_update_clock, kh_cover_start};
    const uint8_t* original[] = {kh_update_sync, kh_update_refresh, kh_cover_read};
    const unsigned count = update.cover ? 3 : 2;
    const long page = sysconf(_SC_PAGESIZE);
    const auto offset = [](const uint8_t* label) {
        return uintptr_t(label) - uintptr_t(kh_update_fields);
    };
    if (page <= 0 || offset(kh_cover_end) > size_t(page)) return;
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(calls, count, page));
    if (!code) return;
    memcpy(code, kh_update_fields, offset(kh_cover_end));
    memcpy(code + offset(kh_update_clock), &update.timerLoad, sizeof(update.timerLoad));
    memcpy(code + offset(kh_update_clock_flag), &update.clockFlagLoad, sizeof(update.clockFlagLoad));
    if (update.cover) {
        // Load the same immutable widget that Visibility would select.
        // Preserve the live child and every GC-visible stack slot across
        // the normal wrapper allocation, including the RawImage slot.
        memcpy(code + offset(kh_cover_child), &update.replacement, sizeof(update.replacement));
        auto* jump = code + offset(kh_cover_wrapper);
        uint32_t branch;
        if (!LauncherGlassBranch(uintptr_t(jump), calls[2] + 0x10c, &branch)) {
            munmap(code, page);
            return;
        }
        memcpy(jump, &branch, sizeof(branch));
    }
    const uint32_t before[] = {update.proxyBranch, update.clockBranch, 0xaa0303e2};
    uint32_t after[3]{};
    for (unsigned i = 0; i < count; ++i) {
        const size_t site = calls[i] - base;
        const size_t target = i == 2 ? site + 4 : kh::arm64::DecodeBranch26(image, site);
        const auto entry = uintptr_t(code) + offset(entries[i]);
        auto* fallback = code + offset(original[i]);
        uint32_t branch;
        if (kh::arm64::ReadWord(image, site) != before[i] || !target ||
            !LauncherGlassBranch(calls[i], entry, &after[i]) ||
            !LauncherGlassBranch(uintptr_t(fallback), base + target, &branch)) {
            munmap(code, page);
            return;
        }
        if (i != 2) after[i] |= 0x80000000u; // Preserve BL at the two original calls.
        memcpy(fallback, &branch, sizeof(branch));
    }
    if (!SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return;
    }
    // Independent checks; any site can retain its original behavior.
    bool linked = false;
    for (unsigned i = 0; i < count; ++i) {
        if (PatchArm64Instruction(reinterpret_cast<void*>(calls[i]), before[i], after[i]) == kHookSuccess)
            linked = true;
    }
    if (!linked) munmap(code, page);
}
