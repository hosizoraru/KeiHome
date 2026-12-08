// SPDX-License-Identifier: Apache-2.0
#include "maml_zip_release_hooks.h"
#include "maml_zip_release_profile.h"
#include "deferred_zip_release.h"
#include "maml_zip_share.h"
#include "maml_zip_share_profile.h"
#include "monet_policy_server.h"
#include "lsposed_hook_backend.h"

#include <android/log.h>
#include <link.h>
#include <pthread.h>
#include <sched.h>
#include <stdio.h>
#include <string.h>
#include <unistd.h>

namespace {
ZipMetadataRelease original = nullptr;
uint32_t installed = 0;
pid_t specialized_launcher_pid = 0;
pid_t home_pid = 0;
struct Image {
    IconHighlightRange ranges[16]{};
    IconHighlightImage image{};
    size_t matches = 0;
};
int FindImage(dl_phdr_info* info, size_t, void* opaque) {
    const char* path = info->dlpi_name;
    const char* slash = path ? strrchr(path, '/') : nullptr;
    if (!path || strcmp(slash ? slash + 1 : path, "librust_maml_sdk.so")) return 0;
    auto& out = *static_cast<Image*>(opaque);
    ++out.matches;
    if (out.matches != 1) return 0;
    out.image.base = reinterpret_cast<const uint8_t*>(info->dlpi_addr);
    out.image.ranges = out.ranges;
    for (size_t i = 0; i < info->dlpi_phnum; ++i) {
        const auto& p = info->dlpi_phdr[i];
        if (p.p_type != PT_LOAD || !(p.p_flags & PF_R) || !p.p_memsz) continue;
        if (out.image.range_count == 16 || p.p_vaddr > 128u * 1024u * 1024u ||
                p.p_memsz > 128u * 1024u * 1024u - p.p_vaddr) {
            out.matches = 2; return 1;
        }
        const size_t end = p.p_vaddr + p.p_memsz;
        out.ranges[out.image.range_count++] = {p.p_vaddr, end, bool(p.p_flags & PF_X)};
        if (end > out.image.size) out.image.size = end;
    }
    return 0;
}
bool IsLauncherUi() {
    // Only the process-authenticated policy worker can prepare this owner.
    // Inherited spawner/other-app hooks keep synchronous cleanup.
    const pid_t pid = getpid();
    if (__atomic_load_n(&specialized_launcher_pid, __ATOMIC_ACQUIRE) != pid)
        return false;
    thread_local pid_t cached_pid = 0;
    thread_local bool cached_ui = false;
    if (cached_pid == pid) return cached_ui;
    char name[16]{};
    if (pthread_getname_np(pthread_self(), name, sizeof(name))) return false;
    const size_t n = strlen(name);
    const bool is_ui = n > 3 && !strcmp(name + n - 3, ".ui");
    if (n > 0) {
        cached_pid = pid;
        cached_ui = is_ui;
    }
    return is_ui;
}
// Hooks inherited from hyos_spawner run in every child it forks; only Home shares
// directories. A negative answer is not cached: argv[0] may still be renamed.
bool HomeProcess() {
    const pid_t pid = getpid();
    if (__atomic_load_n(&home_pid, __ATOMIC_ACQUIRE) == pid) return true;
    static const char kHome[] = "com.miui.home";
    char name[sizeof(kHome)]{};
    FILE* file = fopen("/proc/self/cmdline", "re");
    if (!file) return false;
    const size_t length = fread(name, 1, sizeof(name), file);
    fclose(file);
    if (length != sizeof(name) || memcmp(name, kHome, sizeof(name))) return false;
    __atomic_store_n(&home_pid, pid, __ATOMIC_RELEASE);
    return true;
}
bool HomeThemeArchive(int fd, MamlZipKey* key) {
    return HomeProcess() && MamlThemeArchiveIdentity(fd, key);
}
bool HomeThemeArchiveFastStat(int fd, MamlZipKey* key) {
    return HomeProcess() && MamlThemeArchiveStatKey(fd, key);
}
// Resolves against unpatched code: the release hook rewrites drop_slow's frame, which
// ResolveMamlZipShare authenticates. release_root is the release resolver's drop_slow,
// or 0 to take it from the Option<ZipArchive> drop glue on SDKs that resolver does not know.
bool ResolveShare(const IconHighlightImage& image, uintptr_t release_root, MamlZipShareTargets* share) {
    const char* why = nullptr;
    if (ResolveMamlZipShare(image, release_root, share, &why)) return true;
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMamlShare",
                       "per-view ZIP directories retained: %s", why);
    return false;
}
void InstallShare(const MamlZipShareTargets& share) {
    // Evicted directories go through the (possibly deferred) authenticated release.
    ConfigureMamlZipShare(reinterpret_cast<ZipSharedRelease>(share.release), HomeThemeArchive,
                          share.layout, HomeThemeArchiveFastStat);
    void* open = nullptr;
    if (InstallInlineHook(reinterpret_cast<void*>(share.open),
            reinterpret_cast<void*>(MamlZipShareOpen), &open) != kHookSuccess) {
        // The backend leaves the constructor unpatched (or unhooks it) on failure. A view
        // that entered the replacement meanwhile waits for an original entry; give it the
        // restored constructor so it never spins.
        PublishMamlZipShareOpen(reinterpret_cast<ZipArchiveOpen>(share.open));
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMamlShare",
                           "ZIP archive constructor hook unavailable");
        return;
    }
    PublishMamlZipShareOpen(reinterpret_cast<ZipArchiveOpen>(open));
    __atomic_store_n(&kh_maml_zip_share_installed, uint32_t{1}, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMamlShare",
                       "shared theme ZIP directory installed, call_sites=%zu, capacity=%zu, layout=%u",
                       share.call_sites, kMamlZipShareCapacity, static_cast<unsigned>(share.layout));
}
void Release(void* allocation) {
    // The native MAML finish/destroy sequence stays synchronous. Only final ZIP
    // entry metadata destruction moves; there are no Dart/GPU objects here.
    ZipMetadataRelease orig = nullptr;
    while (!(orig = __atomic_load_n(&original, __ATOMIC_ACQUIRE))) sched_yield();
    if (!__atomic_load_n(&kh_maml_zip_release_enabled, __ATOMIC_RELAXED) ||
            !IsLauncherUi() || !TryDeferZipMetadata(allocation, orig))
        orig(allocation);
}
}

void InstallMamlZipRelease() {
    uint32_t expected = 0;
    if (!__atomic_compare_exchange_n(&installed, &expected, uint32_t{1}, false,
            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) return;
    Image loaded{};
    dl_iterate_phdr(FindImage, &loaded);
    uintptr_t target = 0;
    const char* why = "missing or duplicate Rust MAML image";
    const char* release_source = "exact";
    bool release_ok = loaded.matches == 1 && ResolveMamlZipRelease(loaded.image, &target, &why);
    // Both resolvers read the image before either hook patches it.
    MamlZipShareTargets share{};
    bool shared = false;
    if (release_ok) {
        shared = ResolveShare(loaded.image, target, &share);
    } else if (loaded.matches == 1) {
        shared = ResolveShare(loaded.image, 0, &share);
        if (shared && share.release != 0) {
            const char* verify_why = nullptr;
            if (VerifyMamlZipReleaseCandidate(loaded.image, share.release, &verify_why)) {
                target = share.release;
                release_ok = true;
                release_source = "share-verified";
            } else if (verify_why) {
                why = verify_why;
            }
        }
    }
    if (release_ok && shared && share.open == target) {
        release_ok = false;
        why = "ZIP release target collides with archive constructor";
    }
    if (!release_ok) {
        __atomic_store_n(&installed, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_INFO, "KeiHomeMamlRelease",
                           "native cleanup retained: %s", why);
        if (shared) InstallShare(share);
        return;
    }
    void* tramp = nullptr;
    if (InstallInlineHook(reinterpret_cast<void*>(target),
            reinterpret_cast<void*>(Release), &tramp) != kHookSuccess) {
        __atomic_store_n(&original, reinterpret_cast<ZipMetadataRelease>(target), __ATOMIC_RELEASE);
        __atomic_store_n(&installed, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeMamlRelease",
                           "ZIP metadata release hook unavailable");
        if (shared) InstallShare(share);
        return;
    }
    __atomic_store_n(&original, reinterpret_cast<ZipMetadataRelease>(tramp), __ATOMIC_RELEASE);
    __atomic_store_n(&installed, uint32_t{2}, __ATOMIC_RELEASE);
    __atomic_store_n(&kh_maml_zip_release_installed, uint32_t{1}, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, "KeiHomeMamlRelease",
                       "bounded ZIP metadata cleanup installed (%s), capacity=%zu",
                       release_source, kDeferredZipReleaseCapacity);
    // Install share only after drop_slow's inline hook and original trampoline are published.
    if (shared) InstallShare(share);
}

void PrepareMamlZipReleaseWorker() {
    if (__atomic_load_n(&installed, __ATOMIC_ACQUIRE) == 2) {
        __atomic_store_n(&specialized_launcher_pid, getpid(), __ATOMIC_RELEASE);
        if (__atomic_load_n(&kh_maml_zip_release_enabled, __ATOMIC_ACQUIRE) != 0u) {
            StartDeferredZipRelease();
        }
    }
}

bool EnsureMamlZipReleaseWorkerStarted() {
    if (__atomic_load_n(&installed, __ATOMIC_ACQUIRE) != 2) return false;
    __atomic_store_n(&specialized_launcher_pid, getpid(), __ATOMIC_RELEASE);
    return StartDeferredZipRelease();
}
