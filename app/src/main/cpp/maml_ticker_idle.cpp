// SPDX-License-Identifier: Apache-2.0
#include "maml_ticker_idle.h"
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_mti_start[], kh_mti_tick[], kh_mti_paint[], kh_mti_schedule[], kh_mti_end[];
extern const uint8_t kh_mti_flag[], kh_mti_root[], kh_mti_origin[], kh_mti_mark[];
extern const uint8_t kh_mti_return[], kh_mti_ready[], kh_mti_cid[];
}

namespace {
size_t Offset(const uint8_t* symbol) {
    return uintptr_t(symbol) - uintptr_t(kh_mti_start);
}
} // namespace

void InstallMamlTickerIdle(const IconHighlightImage& image, MamlTickerIdleSites s) {
    if (!s) return;
    const auto base = uintptr_t(image.base);
    // Keep both incoming branches and the common outgoing B in range.
    const uintptr_t sites[] = {base+s.paintExit, base+s.tickCall, base+s.schedule};
    const long page = sysconf(_SC_PAGESIZE);
    const auto bytes = Offset(kh_mti_end);
    if (page <= 0 || bytes > 4096 || bytes > size_t(page)) return;
    auto* code = static_cast<uint8_t*>(AllocateLauncherGlassCode(sites, 3, page));
    if (!code) {
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaml", "MAML ticker idle: near bridge alloc failed");
        return;
    }
    memcpy(code, kh_mti_start, bytes);
    const auto put = [&](const uint8_t* symbol, auto value) {
        memcpy(code + Offset(symbol), &value, sizeof(value));
    };
    put(kh_mti_flag, uintptr_t(&kh_maml_ticker_idle_enabled));
    put(kh_mti_root, base+s.tickClosure);
    put(kh_mti_origin, base+s.canvasClosure);
    put(kh_mti_mark, base+s.markClosure);
    put(kh_mti_return, base+s.paintReturn);
    put(kh_mti_ready, s.readyPoolOffset);
    put(kh_mti_cid, s.renderCustomPaintCid);

    uint32_t expected[] = {0xaa1d03ef, 0};
    uint32_t branches[2], schedule;
    if (!LauncherGlassBranch(sites[1], sites[2], &expected[1]) ||
        !LauncherGlassBranch(sites[0], uintptr_t(code)+Offset(kh_mti_paint), &branches[0]) ||
        !LauncherGlassBranch(sites[1], uintptr_t(code)+Offset(kh_mti_tick), &branches[1]) ||
        !LauncherGlassBranch(uintptr_t(code)+Offset(kh_mti_schedule), sites[2], &schedule)) {
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaml", "MAML ticker idle: branch encoding failed");
        munmap(code, page);
        return;
    }
    constexpr uint32_t link = 1u << 31;
    expected[1] |= link;
    branches[1] |= link;
    put(kh_mti_schedule, schedule);
    if (!SealLauncherGlassCode(code, page)) {
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaml", "MAML ticker idle: seal RX failed");
        munmap(code, page);
        return;
    }
    // A failed protection restore can leave live branches. Keep their RX
    // target mapped and never publish the parking capability on failure.
    if (PatchArm64InstructionsBatch(sites, expected, branches, 2) == kHookSuccess) {
        __atomic_store_n(&kh_maml_ticker_idle_installed, 1u, __ATOMIC_RELEASE);
    } else {
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMaml", "MAML ticker idle: patch batch failed");
    }
}
