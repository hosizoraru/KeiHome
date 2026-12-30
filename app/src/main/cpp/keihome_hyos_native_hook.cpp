// SPDX-License-Identifier: Apache-2.0
//
// The launcher is a Flutter/Dart AOT process. This payload changes one
// dynamically resolved branch in the async capability check. It does not replace
// the Future-returning Dart function, retain Dart objects, replay a root
// tree, or restart the launcher.

#include "lsposed_hook_backend.h"
#include "native_api.h"
#include "bg_thread_priority_hooks.h"
#include "maml_zip_release_hooks.h"
#include "monet_hooks.h"
#include "monet_policy_server.h"
#include "recents_white_backing_hooks.h"
#include "top_task_guard.h"
#include "wallpaper_reconnect_hooks.h"
#include "launcher_form_factor.h"

#include <android/log.h>
#include <dlfcn.h>
#include <link.h>
#include <stdint.h>
#include <string.h>
#include <unistd.h>

namespace {

constexpr char kLogTag[] = "KeiHomeMonet";
constexpr char kHyosSpawnerPath[] = "/system_ext/bin/hyos_spawner";
constexpr char kAppProcess64Path[] = "/system/bin/app_process64";
constexpr char kAppProcess32Path[] = "/system/bin/app_process32";
constexpr char kAppProcessPath[] = "/system/bin/app_process";
constexpr char kDartLibraryName[] = "libapp.so";
constexpr char kHyperRuntimeName[] = "libhyper_os_flutter.so";
using NativeOnModuleLoaded = void (*)(const char*, void*);

volatile uint32_t g_hook_state = 0u;
volatile uint32_t g_dart_ready_for_transport = 0u;
uint32_t g_existing_snapshot = 0u;

bool StringsEqual(const char* value, const char* expected) {
    return value != nullptr && expected != nullptr && strcmp(value, expected) == 0;
}

bool IsHyosSpawnerProcess() {
    char executable[128] = {};
    const ssize_t length =
        readlink("/proc/self/exe", executable, sizeof(executable) - 1u);
    if (length <= 0 || static_cast<size_t>(length) >= sizeof(executable)) {
        return false;
    }
    executable[length] = '\0';
    return StringsEqual(executable, kHyosSpawnerPath);
}

bool IsAppProcessExecutable() {
    char executable[128] = {};
    const ssize_t length =
        readlink("/proc/self/exe", executable, sizeof(executable) - 1u);
    if (length <= 0 || static_cast<size_t>(length) >= sizeof(executable)) {
        return false;
    }
    executable[length] = '\0';
    return StringsEqual(executable, kAppProcess64Path) ||
           StringsEqual(executable, kAppProcess32Path) ||
           StringsEqual(executable, kAppProcessPath);
}

bool TryInstallMonochromeGatePatch(void* handle) {
    uint32_t expected = 0u;
    if (!__atomic_compare_exchange_n(
            &g_hook_state, &expected, uint32_t{1}, false, __ATOMIC_ACQ_REL,
            __ATOMIC_ACQUIRE)) {
        return expected == 2u;
    }

    const char* rejection = "unknown";
    MonochromeGatePatch patch{};
    if (!ResolveLoadedMonochromeGate(handle, &patch, &rejection)) {
        __atomic_store_n(&g_hook_state, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(
            ANDROID_LOG_WARN, kLogTag, "Monet hook disabled: %s", rejection);
        return false;
    }
    if (!EnsureLsposedMadviseGuard()) {
        __atomic_store_n(&g_hook_state, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(
            ANDROID_LOG_WARN, kLogTag,
            "Monet hook disabled: Flutter madvise guard unavailable");
        return false;
    }
    if (PatchArm64Instruction(
            patch.address, patch.expected_instruction,
            patch.replacement_instruction) != kHookSuccess) {
        __atomic_store_n(&g_hook_state, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(
            ANDROID_LOG_WARN, kLogTag, "Monet hook installation failed");
        return false;
    }
    __atomic_store_n(&g_hook_state, uint32_t{2}, __ATOMIC_RELEASE);
    __android_log_print(
        ANDROID_LOG_INFO, kLogTag,
        "Monet async support gate patched without launcher restart: target=%p",
        patch.address);
    return true;
}

void OnLsposedLibraryLoaded(const char* name, void* handle);
void HandleLoadedLibrary(const char* name, void* handle, bool fresh_load);

void BackfillLoadedLibrary(const char* name) {
    if (name == nullptr) return;
    void* handle = dlopen(name, RTLD_NOW | RTLD_NOLOAD);
    if (handle == nullptr) return;
    __android_log_print(
        ANDROID_LOG_INFO, kLogTag, "backfilling loaded library: %s", name);
    HandleLoadedLibrary(name, handle, false);
    dlclose(handle);
}

bool IsDartLibraryMapped() {
    return dl_iterate_phdr([](dl_phdr_info* image, size_t, void*) -> int {
        if (image->dlpi_name == nullptr) return 0;
        const char* slash = strrchr(image->dlpi_name, '/');
        return StringsEqual(slash ? slash + 1 : image->dlpi_name, kDartLibraryName);
    }, nullptr) != 0;
}

void BackfillLoadedLibraries() {
    BackfillLoadedLibrary(kHyperRuntimeName);
    BackfillLoadedLibrary(kDartLibraryName);
    BackfillLoadedLibrary("librust_maml_sdk.so");
    InstallWallpaperReconnect();
    InstallTopTaskGuard();
    InstallBgThreadPriority();
    if (__atomic_load_n(&g_dart_ready_for_transport, __ATOMIC_ACQUIRE) == 0u && IsDartLibraryMapped()) {
        __atomic_store_n(&g_existing_snapshot, 1u, __ATOMIC_RELEASE);
        if (__atomic_exchange_n(&g_dart_ready_for_transport, 1u, __ATOMIC_ACQ_REL) == 0u) {
            __android_log_print(ANDROID_LOG_INFO, kLogTag,
                    "backfill observed mapped libapp.so via phdr; skipping Dart detours");
        }
    }
    if (IsLauncherProcess() && __atomic_load_n(&g_dart_ready_for_transport, __ATOMIC_ACQUIRE) != 0u) {
        StartNativeMonetPolicyServer();
    }
}

void OnLsposedLibraryLoaded(const char* name, void* handle) {
    HandleLoadedLibrary(name, handle, true);
}

void HandleLoadedLibrary(const char* name, void* handle, bool fresh_load) {
    if (name == nullptr || handle == nullptr) return;
    const char* slash = strrchr(name, '/');
    const char* basename = slash ? slash + 1 : name;
    const bool maml = StringsEqual(basename, "librust_maml_sdk.so");
    const bool launcher = StringsEqual(basename, "libapp_launcher.so");
    const bool resources = StringsEqual(basename, "libresources_frb.so");
    const bool runtime = StringsEqual(basename, kHyperRuntimeName);
    const bool dart = StringsEqual(basename, kDartLibraryName);
    if (!(maml || launcher || resources || runtime || dart)) return;
    const bool launcher_process = IsLauncherProcess();
    if (!launcher_process && !IsHyosSpawnerProcess()) return;

    // BackfillLoadedLibraries already batches the priority hooks after dispatch.
    if (fresh_load && (maml || launcher || resources || dart)) InstallBgThreadPriority();
    if (maml) InstallMamlZipRelease();
    if (launcher || dart) InstallWallpaperReconnect();
    if (runtime) EnsureLsposedMadviseGuard(name);
    if (launcher || runtime || dart) InstallTopTaskGuard();
    if (dart) {
        if (!fresh_load) __atomic_store_n(&g_existing_snapshot, 1u, __ATOMIC_RELEASE);
        const bool tablet = IsTabletLauncherDevice();
        // Multi-instruction detours are installed before the newly loaded
        // image starts executing; an existing isolate is never repatched.
        const bool patch_dart = launcher_process && fresh_load &&
                !__atomic_load_n(&g_existing_snapshot, __ATOMIC_ACQUIRE);
        const bool monet_ready = patch_dart && InstallMonetHooksAtLibraryLoad(handle);
        // On legacy Pad-only builds (e.g. pad-5490) where Monet tint/selection
        // contracts are absent, keep the monochrome gate untouched too.
        if (!tablet || monet_ready) TryInstallMonochromeGatePatch(handle);
        __atomic_store_n(&g_dart_ready_for_transport, 1u, __ATOMIC_RELEASE);
        if (launcher_process && fresh_load && !patch_dart) {
            static uint32_t logged = 0u;
            if (__atomic_exchange_n(&logged, 1u, __ATOMIC_RELAXED) == 0u) {
                __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "starting status transport for existing Dart snapshot");
            }
            StartNativeMonetPolicyServer();
        }
    } else if (fresh_load && launcher_process &&
            __atomic_load_n(&g_dart_ready_for_transport, __ATOMIC_ACQUIRE) != 0u) {
        StartNativeMonetPolicyServer();
    }
}

}  // namespace

extern "C" __attribute__((visibility("default")))
NativeOnModuleLoaded native_init(const NativeAPIEntries* entries) {
    const bool backend_ready = InitializeLsposedHookBackend(entries);
    const bool spawner_process = IsHyosSpawnerProcess();
    const char* launcher_process = LauncherProcessName();
    __android_log_print(
        ANDROID_LOG_INFO, kLogTag,
        "native_init checks: entries=%u hook=%u unhook=%u backend=%u "
        "hyos_exe=%u launcher_cmdline=%u",
        entries != nullptr ? 1u : 0u,
        entries != nullptr && entries->hookFunc != nullptr ? 1u : 0u,
        entries != nullptr && entries->unhookFunc != nullptr ? 1u : 0u,
        backend_ready ? 1u : 0u, spawner_process ? 1u : 0u,
        launcher_process ? 1u : 0u);
    if (!backend_ready || (!spawner_process && !launcher_process)) {
        __android_log_print(
            ANDROID_LOG_WARN, kLogTag,
            "native_init rejected non-launcher HYOS process");
        return nullptr;
    }
    if (!spawner_process && IsAppProcessExecutable() && !IsDartLibraryMapped()) {
        __android_log_print(
            ANDROID_LOG_INFO, kLogTag,
            "native_init skipped ART app_process launcher (%s)",
            launcher_process ? launcher_process : "unknown");
        return nullptr;
    }
    __android_log_print(
        ANDROID_LOG_INFO, kLogTag,
        "native_init accepted %s",
        launcher_process ? launcher_process : "hyos_spawner");
    BackfillLoadedLibraries();
    return OnLsposedLibraryLoaded;
}
