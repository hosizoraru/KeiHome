// SPDX-License-Identifier: Apache-2.0
#include "top_task_guard.h"

#if defined(__ANDROID__)
#include "launcher_glass_patch.h"
#include "lsposed_hook_backend.h"

#include <android/log.h>
#include <link.h>
#include <stdio.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

extern "C" {
extern const uint8_t kh_top_task_guard_start[], kh_top_task_guard_end[];
extern const uint8_t kh_top_task_guard_entry[], kh_top_task_guard_allow[], kh_top_task_guard_skip[];
}

namespace {

constexpr char kLogTag[] = "KeiHomeTopTaskGuard";
constexpr char kTargetLibrary[] = "libapp_launcher.so";
constexpr size_t kMaxImageSpan = 128u * 1024u * 1024u;
constexpr size_t kMaxSegments = 16u;

uint32_t g_installed = 0u;  // 0 idle, 1 installing, 2 installed, 3 disabled

size_t Offset(const uint8_t* label) {
    return uintptr_t(label) - uintptr_t(kh_top_task_guard_start);
}

struct MappedRange {
    uintptr_t begin;
    uintptr_t end;
    uintptr_t cursor;
    bool executable;
};

struct LauncherImage {
    IconHighlightRange ranges[kMaxSegments]{};
    MappedRange mapped[kMaxSegments]{};
    IconHighlightImage image{};
    size_t matches = 0u;
    bool overflow = false;
};

int FindLauncherImage(dl_phdr_info* info, size_t, void* opaque) {
    const char* path = info->dlpi_name;
    const char* slash = path != nullptr ? strrchr(path, '/') : nullptr;
    const char* base_name = slash != nullptr ? slash + 1 : path;
    if (base_name == nullptr || strcmp(base_name, kTargetLibrary) != 0) return 0;

    auto& out = *static_cast<LauncherImage*>(opaque);
    ++out.matches;
    if (out.matches != 1u) return 0;

    const uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    out.image.base = reinterpret_cast<const uint8_t*>(base);
    out.image.ranges = out.ranges;
    for (size_t i = 0u; i < info->dlpi_phnum; ++i) {
        const auto& p = info->dlpi_phdr[i];
        if (p.p_type != PT_LOAD || (p.p_flags & PF_R) == 0u || p.p_memsz == 0u) {
            continue;
        }
        if (out.image.range_count == kMaxSegments ||
                p.p_vaddr > kMaxImageSpan ||
                p.p_memsz > kMaxImageSpan - p.p_vaddr ||
                p.p_vaddr > UINTPTR_MAX - base ||
                p.p_memsz > UINTPTR_MAX - (base + p.p_vaddr)) {
            out.overflow = true;
            return 1;
        }
        const size_t end = static_cast<size_t>(p.p_vaddr + p.p_memsz);
        const bool exec = (p.p_flags & PF_X) != 0u;
        const size_t idx = out.image.range_count++;
        out.ranges[idx] = {static_cast<size_t>(p.p_vaddr), end, exec};
        out.mapped[idx] = {base + p.p_vaddr, base + end, base + p.p_vaddr, exec};
        if (end > out.image.size) out.image.size = end;
    }
    return 0;
}

bool VerifySegmentsMapped(MappedRange* segments, size_t count) {
    if (count == 0u) return false;
    FILE* maps = fopen("/proc/self/maps", "re");
    if (maps == nullptr) return false;
    char line[768];
    while (fgets(line, sizeof(line), maps) != nullptr) {
        if (strchr(line, '\n') == nullptr) {
            int ch;
            while ((ch = fgetc(maps)) != '\n' && ch != EOF) {}
        }
        unsigned long long begin = 0u;
        unsigned long long finish = 0u;
        char perms[5]{};
        if (sscanf(line, "%llx-%llx %4s", &begin, &finish, perms) != 3) {
            continue;
        }
        const bool readable = perms[0] == 'r';
        const bool executable = perms[2] == 'x';
        bool all_done = true;
        for (size_t i = 0u; i < count; ++i) {
            MappedRange& seg = segments[i];
            if (seg.cursor >= seg.end) continue;
            if (finish > seg.cursor && begin <= seg.cursor) {
                if (readable && (!seg.executable || executable)) {
                    seg.cursor = finish < seg.end
                        ? static_cast<uintptr_t>(finish)
                        : seg.end;
                }
            }
            if (seg.cursor < seg.end) all_done = false;
        }
        if (all_done) break;
    }
    fclose(maps);
    for (size_t i = 0u; i < count; ++i) {
        if (segments[i].cursor != segments[i].end) return false;
    }
    return true;
}

}  // namespace

void InstallTopTaskGuard() {
    uint32_t expected = 0u;
    if (!__atomic_compare_exchange_n(&g_installed, &expected, uint32_t{1},
                                     false, __ATOMIC_ACQ_REL,
                                     __ATOMIC_ACQUIRE)) {
        return;
    }

    LauncherImage loaded{};
    dl_iterate_phdr(FindLauncherImage, &loaded);
    if (loaded.matches == 0u) {
        __atomic_store_n(&g_installed, uint32_t{0}, __ATOMIC_RELEASE);
        return;
    }

    // Defer until libhyper_os_flutter.so is loaded so PatchArm64Instruction can
    // register the patched code page under the MADV_DONTNEED guard.
    if (!EnsureLsposedMadviseGuard()) {
        __atomic_store_n(&g_installed, uint32_t{0}, __ATOMIC_RELEASE);
        return;
    }

    const char* why = "missing or duplicate libapp_launcher.so";
    TopTaskGuardProfile profile{};
    if (loaded.matches != 1u || loaded.overflow ||
            !VerifySegmentsMapped(loaded.mapped, loaded.image.range_count) ||
            !ResolveTopTaskGuard(loaded.image, &profile, &why)) {
        __atomic_store_n(&g_installed, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "top_task_guard disabled: %s", why);
        return;
    }

    const auto base = reinterpret_cast<uintptr_t>(loaded.image.base);
    const uintptr_t site = base + profile.overwrite_site;
    const uintptr_t unlock = base + profile.unlock_drop_target;

    const long page = sysconf(_SC_PAGESIZE);
    if (page <= 0 || Offset(kh_top_task_guard_end) > static_cast<size_t>(page)) {
        __atomic_store_n(&g_installed, uint32_t{3}, __ATOMIC_RELEASE);
        return;
    }

    auto* code = static_cast<uint8_t*>(
        AllocateLauncherGlassCode(&site, 1u, static_cast<size_t>(page)));
    if (code == nullptr) {
        __atomic_store_n(&g_installed, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "top_task_guard near-mmap allocation failed");
        return;
    }
    memcpy(code, kh_top_task_guard_start, Offset(kh_top_task_guard_end));

    auto link = [&](const uint8_t* label, uintptr_t target) {
        auto* p = code + Offset(label);
        uint32_t b = 0u;
        if (!LauncherGlassBranch(reinterpret_cast<uintptr_t>(p), target, &b)) {
            return false;
        }
        memcpy(p, &b, sizeof(b));
        return true;
    };

    uint32_t entry_branch = 0u;
    const bool prepared =
        link(kh_top_task_guard_skip, unlock) &&
        link(kh_top_task_guard_allow, site + 4u) &&
        LauncherGlassBranch(site,
                            reinterpret_cast<uintptr_t>(code) + Offset(kh_top_task_guard_entry),
                            &entry_branch) &&
        SealLauncherGlassCode(code, static_cast<size_t>(page));
    if (!prepared) {
        munmap(code, static_cast<size_t>(page));
        __atomic_store_n(&g_installed, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "top_task_guard bridge linking/sealing failed");
        return;
    }

    if (PatchArm64Instruction(reinterpret_cast<void*>(site),
                              profile.expected_word, entry_branch) != kHookSuccess) {
        munmap(code, static_cast<size_t>(page));
        __atomic_store_n(&g_installed, uint32_t{3}, __ATOMIC_RELEASE);
        __android_log_print(ANDROID_LOG_WARN, kLogTag,
                            "top_task_guard branch patch failed at %p",
                            reinterpret_cast<void*>(site));
        return;
    }

    __atomic_store_n(&g_installed, uint32_t{2}, __ATOMIC_RELEASE);
    __android_log_print(ANDROID_LOG_INFO, kLogTag,
                        "top_task_guard installed: site=%p unlock=%p",
                        reinterpret_cast<void*>(site),
                        reinterpret_cast<void*>(unlock));
}
#else
void InstallTopTaskGuard() {}
#endif
