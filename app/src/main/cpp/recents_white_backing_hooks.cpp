// SPDX-License-Identifier: Apache-2.0
#include "recents_white_backing_hooks.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"
#include "recents_white_backing_profile.h"
#include "verified_elf_image.h"

#include <android/log.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_recents_white_backing_template[kRecentsWhiteBackingBridgeSize];
}

namespace {

uint32_t g_install_state = 0; // 0 new, 1 resolving, 2 installed, 3 rejected
constexpr char kTag[] = "KeiHomeRecents";

bool Reject(const char* why) {
    __atomic_store_n(&g_install_state, 3u, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_WARN, kTag, "Recents white-backing fix inactive: %s", why);
    return false;
}

} // namespace

bool IsRecentsWhiteBackingInstalled() {
    return __atomic_load_n(&g_install_state, __ATOMIC_ACQUIRE) == 2u;
}

bool InstallRecentsWhiteBackingForVerifiedImage(
        const VerifiedDartImage& verified,
        const RecentsWhiteBackingProfile* pre_resolved) {
    uint32_t expected_state = 0;
    if (!__atomic_compare_exchange_n(&g_install_state, &expected_state, 1u, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
        return expected_state == 2u;
    }
    if (!verified.valid) return Reject("mapped/backing image unavailable");

    RecentsWhiteBackingProfile profile{};
    const char* why = nullptr;
    const IconHighlightImage image = verified.HighlightView();
    if (pre_resolved != nullptr) {
        profile = *pre_resolved;
    } else if (!ResolveRecentsWhiteBacking(image, &profile, &why)) {
        return Reject(why ? why : "recents white-backing contract");
    }

    const long queried = sysconf(_SC_PAGESIZE);
    if (queried < 4096 || queried > 65536 || (queried & (queried - 1))) {
        return Reject("unsupported page size");
    }
    const size_t page_size = static_cast<size_t>(queried);
    void* bridge = mmap(nullptr, page_size, PROT_READ | PROT_WRITE,
                        MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (bridge == MAP_FAILED) return Reject("bridge allocation");

    if (!BuildRecentsWhiteBackingBridge(profile, kh_recents_white_backing_template,
            kRecentsWhiteBackingBridgeSize, static_cast<uint8_t*>(bridge))) {
        munmap(bridge, page_size);
        return Reject("bridge template ABI");
    }
    __builtin___clear_cache(static_cast<char*>(bridge),
                            static_cast<char*>(bridge) + kRecentsWhiteBackingBridgeSize);
    if (mprotect(bridge, page_size, PROT_READ | PROT_EXEC) != 0) {
        munmap(bridge, page_size);
        return Reject("bridge RX publication");
    }

    uint32_t replacement[4];
    if (!BuildRecentsWhiteBackingDetour(reinterpret_cast<uintptr_t>(bridge), replacement)) {
        munmap(bridge, page_size);
        return Reject("absolute bridge transfer");
    }

    // Revalidate the target window and Recents call site immediately before patching.
    if (!VerifyRecentsWhiteBackingTarget(image, profile)) {
        munmap(bridge, page_size);
        return Reject("target changed before installation");
    }

    // From this point the bridge stays mapped for process lifetime even on failure.
    if (PatchArm64RecentsWhiteBacking16(reinterpret_cast<void*>(profile.patch),
            profile.expected, replacement, /*fresh_image=*/true) != kHookSuccess) {
        return Reject("exact16 expected-byte/protection transaction");
    }

    __atomic_store_n(&kh_recents_white_backing_installed, uint32_t{1}, __ATOMIC_RELEASE);
    __atomic_store_n(&g_install_state, 2u, __ATOMIC_RELEASE);
    __android_log_print(
        ANDROID_LOG_INFO, kTag,
        "Recents white-backing fix active: applyStyle=%p patch=%p wb_slot=%d recents_ret=%p",
        reinterpret_cast<void*>(profile.apply_style),
        reinterpret_cast<void*>(profile.patch),
        profile.white_backing_slot,
        reinterpret_cast<void*>(profile.recents_return));
    return true;
}

bool InstallRecentsWhiteBackingAtLibraryLoad(void* handle) {
    const uint32_t state = __atomic_load_n(&g_install_state, __ATOMIC_ACQUIRE);
    if (state != 0u) return state == 2u;
    VerifiedDartImage verified{};
    BuildVerifiedDartImage(handle, &verified, /*compute_sha256=*/false);
    return InstallRecentsWhiteBackingForVerifiedImage(verified);
}
