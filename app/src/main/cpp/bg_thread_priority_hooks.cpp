// SPDX-License-Identifier: Apache-2.0
#include "bg_thread_priority_hooks.h"
#include "bg_thread_priority.h"
#include "lsposed_hook_backend.h"
#include "monet_policy_server.h"

#include <android/log.h>
#include <dirent.h>
#include <errno.h>
#include <link.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <unistd.h>

namespace {

constexpr char kLogTag[] = "KeiHomeThreadPrio";

constexpr size_t kTargetCount = 3u;
constexpr const char* kTargetLibraries[kTargetCount] = {
    "librust_maml_sdk.so",
    "libapp_launcher.so",
    "libresources_frb.so",
};

BgThreadPriorityController g_controller = BG_THREAD_PRIORITY_CONTROLLER_INIT;
uint32_t g_slot_state[kTargetCount]{};  // 0=pending, 1=installing, 2=installed, 3=failed
BgSetPriorityFn g_orig_setpriority[kTargetCount]{};
pid_t g_authorized_launcher_pid = 0;

bool IsAuthorizedLauncherProcess() {
    const pid_t pid = getpid();
    return pid > 0 &&
           __atomic_load_n(&g_authorized_launcher_pid, __ATOMIC_ACQUIRE) == pid;
}

pid_t AndroidGetCurrentTid() {
    return gettid();
}

bool AndroidReadCurrentComm(char* buffer, size_t size) {
    if (buffer == nullptr || size < 2u) return false;
    if (pthread_getname_np(pthread_self(), buffer, size) != 0) return false;
    buffer[size - 1u] = '\0';
    return buffer[0] != '\0';
}

bool AndroidReadTaskComm(pid_t tid, char* buffer, size_t size) {
    if (tid <= 0 || buffer == nullptr || size < 2u) return false;
    char path[64]{};
    const int n = snprintf(path, sizeof(path), "/proc/self/task/%d/comm",
                           static_cast<int>(tid));
    if (n <= 0 || static_cast<size_t>(n) >= sizeof(path)) return false;
    FILE* file = fopen(path, "re");
    if (file == nullptr) return false;
    const size_t read_len = fread(buffer, 1u, size - 1u, file);
    fclose(file);
    if (read_len == 0u) return false;
    size_t len = read_len;
    while (len > 0u && (buffer[len - 1u] == '\n' || buffer[len - 1u] == '\r')) {
        --len;
    }
    buffer[len] = '\0';
    return len > 0u;
}

bool AndroidGetNice(pid_t tid, int* out_nice) {
    if (tid <= 0 || out_nice == nullptr) return false;
    errno = 0;
    const int value = getpriority(PRIO_PROCESS, static_cast<id_t>(tid));
    if (value == -1 && errno != 0) return false;
    *out_nice = value;
    return true;
}

bool AndroidSetNice(pid_t tid, int nice_value) {
    if (tid <= 0) return false;
    return setpriority(PRIO_PROCESS, static_cast<id_t>(tid), nice_value) == 0;
}

void AndroidForEachTask(void (*visitor)(pid_t tid, void* ctx), void* ctx) {
    if (visitor == nullptr) return;
    DIR* dir = opendir("/proc/self/task");
    if (dir == nullptr) return;
    while (const dirent* entry = readdir(dir)) {
        if (entry->d_name[0] < '0' || entry->d_name[0] > '9') continue;
        char* end = nullptr;
        const long parsed = strtol(entry->d_name, &end, 10);
        if (end == nullptr || *end != '\0' || parsed <= 0 || parsed > INT32_MAX) {
            continue;
        }
        visitor(static_cast<pid_t>(parsed), ctx);
    }
    closedir(dir);
}

constexpr BgThreadPriorityOps kAndroidOps = {
    AndroidGetCurrentTid,
    AndroidReadCurrentComm,
    AndroidReadTaskComm,
    AndroidGetNice,
    AndroidSetNice,
    AndroidForEachTask,
};

template <size_t Slot>
int HookedSetPrioritySlot(int which, id_t who, int prio) {
    BgSetPriorityFn orig =
        __atomic_load_n(&g_orig_setpriority[Slot], __ATOMIC_ACQUIRE);
    const bool active =
        __atomic_load_n(&kh_bg_thread_priority_enabled, __ATOMIC_ACQUIRE) == 1u &&
        IsAuthorizedLauncherProcess();
    return g_controller.InterceptSetPriority(active, kAndroidOps, orig,
                                             which, who, prio);
}

constexpr BgSetPriorityFn kSlotHandlers[kTargetCount] = {
    HookedSetPrioritySlot<0u>,
    HookedSetPrioritySlot<1u>,
    HookedSetPrioritySlot<2u>,
};

struct LibraryMatch {
    const char* target;
    void* base;
    size_t count;
};

int FindLibraryBase(dl_phdr_info* info, size_t, void* opaque) {
    auto* match = static_cast<LibraryMatch*>(opaque);
    const char* path = info->dlpi_name;
    if (path == nullptr) return 0;
    const char* slash = strrchr(path, '/');
    const char* base_name = slash != nullptr ? slash + 1 : path;
    if (strcmp(base_name, match->target) != 0) return 0;
    ++match->count;
    if (match->count == 1u) {
        match->base = reinterpret_cast<void*>(info->dlpi_addr);
    }
    return 0;
}

void TryInstallSlot(size_t slot) {
    uint32_t expected = 0u;
    if (!__atomic_compare_exchange_n(&g_slot_state[slot], &expected, uint32_t{1},
                                     false, __ATOMIC_ACQ_REL,
                                     __ATOMIC_ACQUIRE)) {
        return;
    }

    LibraryMatch match{kTargetLibraries[slot], nullptr, 0u};
    dl_iterate_phdr(FindLibraryBase, &match);
    if (match.count == 0u) {
        // Library not loaded yet; leave pending for subsequent library-load callback.
        __atomic_store_n(&g_slot_state[slot], uint32_t{0}, __ATOMIC_RELEASE);
        return;
    }
    if (match.count != 1u || match.base == nullptr) {
        __atomic_store_n(&g_slot_state[slot], uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "%s skipped: ambiguous load count=%zu",
                            kTargetLibraries[slot], match.count);
        return;
    }

    if (InstallPltHook(match.base, "setpriority",
                       reinterpret_cast<void*>(kSlotHandlers[slot]),
                       reinterpret_cast<void**>(&g_orig_setpriority[slot])) !=
                kHookSuccess ||
            __atomic_load_n(&g_orig_setpriority[slot], __ATOMIC_ACQUIRE) == nullptr) {
        __atomic_store_n(&g_slot_state[slot], uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "%s setpriority PLT hook unavailable",
                            kTargetLibraries[slot]);
        return;
    }
    __atomic_store_n(&g_slot_state[slot], uint32_t{2}, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_bg_thread_priority_installed, uint32_t{1},
                     __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "setpriority PLT hook installed for %s (target_nice=%d)",
                        kTargetLibraries[slot], kBgThreadTargetNice);

    // If governance is already active in com.miui.home, sweep newly spawned threads.
    if (__atomic_load_n(&kh_bg_thread_priority_enabled, __ATOMIC_ACQUIRE) == 1u &&
            IsAuthorizedLauncherProcess()) {
        const size_t demoted = g_controller.DemoteExistingTasks(kAndroidOps);
        if (demoted > 0u) {
            __android_log_print(ANDROID_LOG_INFO, kLogTag,
                                "post-load sweep after %s: demoted=%zu",
                                kTargetLibraries[slot], demoted);
        }
    }
}

}  // namespace

void InstallBgThreadPriority() {
    for (size_t i = 0u; i < kTargetCount; ++i) {
        TryInstallSlot(i);
    }
}

void PrepareBgThreadPriorityOwner() {
    __atomic_store_n(&g_authorized_launcher_pid, getpid(), __ATOMIC_RELEASE);
    // Catch any late-loaded target libraries (e.g. libresources_frb.so).
    InstallBgThreadPriority();
}

void SetBgThreadPriorityEnabled(bool enabled) {
    const uint32_t next = enabled ? uint32_t{1} : uint32_t{0};
    const uint32_t prev = __atomic_exchange_n(&kh_bg_thread_priority_enabled,
                                              next, __ATOMIC_ACQ_REL);
    if (prev == next) return;

    if (enabled) {
        __atomic_store_n(&g_authorized_launcher_pid, getpid(), __ATOMIC_RELEASE);
        InstallBgThreadPriority();
        const size_t demoted = g_controller.DemoteExistingTasks(kAndroidOps);
        const auto stats = g_controller.ReadStats();
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "enabled: target_nice=%d demoted=%zu tracked=%u clamped=%llu",
            kBgThreadTargetNice, demoted, stats.tracked_count,
            static_cast<unsigned long long>(stats.clamped_calls));
    } else {
        const size_t restored = g_controller.RestoreTrackedTasks(kAndroidOps);
        const auto stats = g_controller.ReadStats();
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "disabled: restored=%zu clamped_total=%llu",
            restored, static_cast<unsigned long long>(stats.clamped_calls));
    }
}
