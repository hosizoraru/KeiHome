// SPDX-License-Identifier: Apache-2.0
#include "carousel_idle.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_card_single[], kh_card_id_offset[];
extern const uint8_t kh_card_start[], kh_card_prepare[], kh_card_prepared[], kh_card_eager[],
    kh_card_resume[], kh_card_skip[], kh_card_visible[], kh_card_return[], kh_card_page[],
    kh_card_drag[], kh_card_dragged[], kh_card_flag[], kh_card_cells[], kh_card_end[];
}

namespace {
alignas(16) uint64_t cells[64][2]{};
size_t offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_card_start);
}
}

void InstallCarouselIdle(const IconHighlightImage& image, CarouselIdleSites s) {
    if (!s) return;
    const auto base = uintptr_t(image.base);
    const uintptr_t sites[] = {base+s.prepare, base+s.visible, base+s.drag, base+s.eager};
    const uint32_t original[] = {0xaa0203e1, 0xaa1d03ef, 0x910082c2, 0xaa0003e1};
    const uint8_t* entries[] = {kh_card_prepare, kh_card_visible, kh_card_drag, kh_card_eager};
    for (size_t i = 0; i < 4; ++i)
        if (kh::arm64::ReadWord(image, sites[i]-base) != original[i]) return;
    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || offset(kh_card_end) > size_t(page)) return;
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, 4, page));
    if (!code) return;
    memcpy(code, kh_card_start, offset(kh_card_end));
    const uint32_t single = s.host == CarouselIdleSites::Host::Single;
    memcpy(code+offset(kh_card_single), &single, sizeof(single));
    memcpy(code+offset(kh_card_id_offset), &s.idOffset, sizeof(s.idOffset));
    const auto put = [&](const uint8_t* label, uintptr_t value) {
        memcpy(code+offset(label), &value, sizeof(value));
    };
    put(kh_card_flag, uintptr_t(&kh_carousel_idle_enabled));
    put(kh_card_cells, uintptr_t(cells));
    const auto link = [&](const uint8_t* label, uintptr_t target) {
        auto* p = code+offset(label);
        uint32_t b;
        if (!LauncherGlassBranch(uintptr_t(p), target, &b)) return false;
        memcpy(p, &b, sizeof(b));
        return true;
    };
    uint32_t branch[4]{};
    for (size_t i = 0; i < 4; ++i) {
        if (!LauncherGlassBranch(sites[i], uintptr_t(code)+offset(entries[i]), &branch[i])) {
            munmap(code, page);
            return;
        }
    }
    if (!link(kh_card_prepared, sites[0]+4) || !link(kh_card_return, sites[1]+4) ||
        !link(kh_card_page, sites[1]+0x98) || !link(kh_card_dragged, sites[2]+4) ||
        !link(kh_card_resume, sites[3]+4) || !link(kh_card_skip, sites[3]+12) ||
        !SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return;
    }
    // Publish only after every branch succeeds. Already linked stubs remain
    // mapped and replay original behavior if a subsequent patch fails.
    for (size_t i = 0; i < 4; ++i) {
        if (PatchArm64Instruction(reinterpret_cast<void*>(sites[i]), original[i], branch[i]) != kHookSuccess) {
            if (i == 0) munmap(code, page);
            return;
        }
    }
    __atomic_store_n(&kh_carousel_idle_installed, 1u, __ATOMIC_RELEASE);
}
