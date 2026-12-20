// SPDX-License-Identifier: Apache-2.0
#include "../../main/cpp/launcher_glass_patch.h"

#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

namespace {

FILE* OpenMapsFromString(const char* text) {
    FILE* f = tmpfile();
    assert(f != nullptr);
    const size_t len = strlen(text);
    assert(fwrite(text, 1u, len, f) == len);
    rewind(f);
    return f;
}

void TestBranchBoundaries() {
    uint32_t word = 0u;
    assert(LauncherGlassBranch(0x10000000u, 0x10000000u - 0x8000000u, &word));
    assert(LauncherGlassBranch(0x10000000u, 0x10000000u + 0x7fffffcu, &word));
    assert(!LauncherGlassBranch(0x10000000u, 0x10000000u - 0x8000004u, &word));
    assert(!LauncherGlassBranch(0x10000000u, 0x10000000u + 0x8000000u, &word));
    assert(!LauncherGlassBranch(0x10000002u, 0x10000004u, &word));
    assert(!LauncherGlassBranch(0x10000000u, 0x10000000u, nullptr));
}

void TestDenseAslrGapsOrderedLargestFirstWithGuardPages() {
    // Model pandora's dense ASLR layout around libapp_launcher.so where all 12
    // coarse +-16..96 MiB hints fall inside mapped regions, leaving only a few
    // real gaps of varying sizes (4 KiB exact fit, 16 KiB, 1532 KiB).
    const uintptr_t site = 0x789492c7e8ull;
    const size_t page = 4096u;
    const uintptr_t lo = (site - 0x7ff0000u + page - 1u) & ~(uintptr_t(page) - 1u);
    const uintptr_t hi = (site + 0x7ff0000u) & ~(uintptr_t(page) - 1u);

    char maps_buf[4096];
    const int n = snprintf(
        maps_buf, sizeof(maps_buf),
        "%010llx-%010llx r-xp 00000000 fe:40 1 /system/lib64/a.so\n"
        "%010llx-%010llx r-xp 00000000 fe:40 2 /system/lib64/b.so\n"
        "%010llx-%010llx r-xp 00000000 fe:40 3 /system/lib64/c.so\n"
        "%010llx-%010llx r-xp 00000000 fe:40 4 /system/lib64/d.so\n",
        // Covers [lo, lo + 0x1000000), leaving exact 4 KiB gap [lo+0x1000000, lo+0x1001000)
        static_cast<unsigned long long>(lo),
        static_cast<unsigned long long>(lo + 0x1000000u),
        // Covers [lo + 0x1001000, lo + 0x3000000), leaving 16 KiB gap [lo+0x3000000, lo+0x3004000)
        static_cast<unsigned long long>(lo + 0x1001000u),
        static_cast<unsigned long long>(lo + 0x3000000u),
        // Covers [lo + 0x3004000, lo + 0x5000000), leaving 1532 KiB gap [lo+0x5000000, lo+0x517f000)
        static_cast<unsigned long long>(lo + 0x3004000u),
        static_cast<unsigned long long>(lo + 0x5000000u),
        // Covers [lo + 0x517f000, hi)
        static_cast<unsigned long long>(lo + 0x517f000u),
        static_cast<unsigned long long>(hi));
    assert(n > 0 && static_cast<size_t>(n) < sizeof(maps_buf));

    FILE* f = OpenMapsFromString(maps_buf);
    uintptr_t cands[8]{};
    const size_t found = FindLauncherGlassNearGaps(f, &site, 1u, page, page, cands, 8u);
    fclose(f);

    assert(found == 3u);
    // Largest gap (1532 KiB) comes first, inset by 1 guard page.
    assert(cands[0] == lo + 0x5000000u + page);
    // Second largest (16 KiB >= 3*page) comes second, inset by 1 guard page.
    assert(cands[1] == lo + 0x3000000u + page);
    // Exact 4 KiB gap comes last with zero inset.
    assert(cands[2] == lo + 0x1000000u);

    for (size_t i = 0u; i < found; ++i) {
        uint32_t w = 0u;
        assert(LauncherGlassBranch(site, cands[i], &w));
        assert(LauncherGlassBranch(site, cands[i] + page - 4u, &w));
        assert(LauncherGlassBranch(cands[i], site, &w));
        assert(LauncherGlassBranch(cands[i] + page - 4u, site, &w));
    }
}

void TestOverlongMapsLineDrainingAndTrailingGap() {
    const uintptr_t site = 0x7894000000ull;
    const size_t page = 4096u;
    const uintptr_t lo = site - 0x7ff0000u;

    char long_path[800];
    memset(long_path, 'x', sizeof(long_path) - 1u);
    long_path[sizeof(long_path) - 1u] = '\0';

    char maps_buf[2048];
    // Embed a fake range string after byte 600 of the path; without full-line
    // draining, fgets would read that tail fragment as a bogus VMA.
    const int n = snprintf(
        maps_buf, sizeof(maps_buf),
        "%010llx-%010llx r-xp 00000000 fe:40 1 /%s %010llx-%010llx\n",
        static_cast<unsigned long long>(lo),
        static_cast<unsigned long long>(lo + 0x100000u),
        long_path,
        static_cast<unsigned long long>(lo + 0x200000u),
        static_cast<unsigned long long>(site + 0x7ff0000u));
    assert(n > 0 && static_cast<size_t>(n) < sizeof(maps_buf));

    FILE* f = OpenMapsFromString(maps_buf);
    uintptr_t cands[4]{};
    const size_t found = FindLauncherGlassNearGaps(f, &site, 1u, page, page, cands, 4u);
    fclose(f);

    // Trailing gap [lo + 0x100000, hi) must be discovered untouched by the overlong tail.
    assert(found == 1u);
    assert(cands[0] == lo + 0x100000u + page);
}

void TestMultiSiteIntersectionAnd16KPageAlignment() {
    const uintptr_t sites[2] = {0x7862e27000ull, 0x7864de7000ull};
    const size_t page = 16384u;
    // Empty maps: single window gap [lo, hi) aligned to 16 KiB.
    FILE* f = OpenMapsFromString("");
    uintptr_t cands[4]{};
    const size_t found = FindLauncherGlassNearGaps(f, sites, 2u, page, page, cands, 4u);
    fclose(f);
    assert(found == 1u);
    assert((cands[0] & (page - 1u)) == 0u);
    for (size_t s = 0u; s < 2u; ++s) {
        uint32_t w = 0u;
        assert(LauncherGlassBranch(sites[s], cands[0], &w));
        assert(LauncherGlassBranch(cands[0] + page - 4u, sites[s], &w));
    }

    // Impossible > 256 MiB site spread must fail closed.
    const uintptr_t far_sites[2] = {0x7800000000ull, 0x7820000000ull};
    f = OpenMapsFromString("");
    assert(FindLauncherGlassNearGaps(f, far_sites, 2u, page, page, cands, 4u) == 0u);
    fclose(f);
}

void TestInvalidInputsAndLiveAllocation() {
    const uintptr_t site = 0x7894000000ull;
    uintptr_t cands[4]{};
    FILE* f = OpenMapsFromString("");
    assert(FindLauncherGlassNearGaps(nullptr, &site, 1u, 4096u, 4096u, cands, 4u) == 0u);
    assert(FindLauncherGlassNearGaps(f, nullptr, 1u, 4096u, 4096u, cands, 4u) == 0u);
    assert(FindLauncherGlassNearGaps(f, &site, 0u, 4096u, 4096u, cands, 4u) == 0u);
    assert(FindLauncherGlassNearGaps(f, &site, 1u, 0u, 4096u, cands, 4u) == 0u);
    assert(FindLauncherGlassNearGaps(f, &site, 1u, 4096u, 3000u, cands, 4u) == 0u);
    assert(FindLauncherGlassNearGaps(f, &site, 1u, 4096u, 4096u, nullptr, 4u) == 0u);
    const uintptr_t unaligned = 0x7894000002ull;
    assert(FindLauncherGlassNearGaps(f, &unaligned, 1u, 4096u, 4096u, cands, 4u) == 0u);
    fclose(f);

    // Live host allocation near a real mapped page.
    const long page = sysconf(_SC_PAGESIZE);
    assert(page > 0);
    void* anchor = mmap(nullptr, static_cast<size_t>(page), PROT_READ | PROT_WRITE,
                        MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    assert(anchor != MAP_FAILED);
    const uintptr_t live_site = reinterpret_cast<uintptr_t>(anchor) + 16u;
    void* code = AllocateLauncherGlassCode(&live_site, 1u, static_cast<size_t>(page));
    assert(code != nullptr);
    uint32_t w = 0u;
    assert(LauncherGlassBranch(live_site, reinterpret_cast<uintptr_t>(code), &w));
    assert(LauncherGlassBranch(
        reinterpret_cast<uintptr_t>(code) + static_cast<size_t>(page) - 4u, live_site, &w));
    assert(munmap(code, static_cast<size_t>(page)) == 0);
    assert(munmap(anchor, static_cast<size_t>(page)) == 0);
}

}  // namespace

int main() {
    TestBranchBoundaries();
    TestDenseAslrGapsOrderedLargestFirstWithGuardPages();
    TestOverlongMapsLineDrainingAndTrailingGap();
    TestMultiSiteIntersectionAnd16KPageAlignment();
    TestInvalidInputsAndLiveAllocation();
    puts("launcher_glass_patch_test: PASS");
    return 0;
}
