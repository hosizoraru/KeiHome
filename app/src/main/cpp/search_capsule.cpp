// SPDX-License-Identifier: Apache-2.0
#include "search_capsule.h"
#include "arm64_aot_analyzer.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/eventfd.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_sc_start[], kh_sc_entry[], kh_sc_orig_resume[];
extern const uint8_t kh_sc_enabled_ptr[], kh_sc_efd_ptr[], kh_sc_end[];
}

namespace {
constexpr uint32_t kFrame = 0xa9bf79fdu;

size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_sc_start);
}
}  // namespace

bool InstallSearchCapsule(const IconHighlightImage& image, const SearchCapsuleSites& s) {
    if (!s) return false;
    const auto base = uintptr_t(image.base);
    const uintptr_t site = base + s.entry;
    if (kh::arm64::ReadWord(image, s.entry) != kFrame) return false;

    int efd = __atomic_load_n(&kh_search_capsule_eventfd, __ATOMIC_ACQUIRE);
    if (efd < 0) {
        const int created = eventfd(0u, EFD_NONBLOCK | EFD_CLOEXEC);
        if (created < 0) return false;
        int expected_efd = -1;
        if (!__atomic_compare_exchange_n(&kh_search_capsule_eventfd, &expected_efd, created,
                                         false, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
            close(created);
            efd = expected_efd;
        } else {
            efd = created;
        }
    }
    if (efd < 0) return false;

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_sc_end) > size_t(page)) return false;

    const uintptr_t sites[1] = {site};
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, 1u, page));
    if (!code) return false;
    memcpy(code, kh_sc_start, Offset(kh_sc_end));

    const uintptr_t enabled_ptr = uintptr_t(&kh_search_capsule_enabled);
    const uintptr_t efd_ptr = uintptr_t(&kh_search_capsule_eventfd);
    memcpy(code + Offset(kh_sc_enabled_ptr), &enabled_ptr, sizeof(enabled_ptr));
    memcpy(code + Offset(kh_sc_efd_ptr), &efd_ptr, sizeof(efd_ptr));

    uint32_t orig_resume_b = 0u;
    uint32_t entry_b = 0u;
    if (!LauncherGlassBranch(uintptr_t(code + Offset(kh_sc_orig_resume)), site + 4u, &orig_resume_b) ||
        !LauncherGlassBranch(site, uintptr_t(code + Offset(kh_sc_entry)), &entry_b)) {
        munmap(code, page);
        return false;
    }
    memcpy(code + Offset(kh_sc_orig_resume), &orig_resume_b, sizeof(orig_resume_b));
    if (!SealLauncherGlassCode(code, page)) {
        munmap(code, page);
        return false;
    }

    if (PatchArm64Instruction(reinterpret_cast<void*>(site), kFrame, entry_b) != kHookSuccess) {
        munmap(code, page);
        return false;
    }

    __atomic_store_n(&kh_search_capsule_installed, 1u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeSearch",
                        "Search capsule bridge installed: entry=0x%zx efd=%d",
                        s.entry, efd);
    return true;
}
