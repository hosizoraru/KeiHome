// SPDX-License-Identifier: Apache-2.0
#include "launcher_glass_patch.h"
#include <errno.h>
#include <string.h>
#include <sys/mman.h>
#include <unistd.h>

namespace {

constexpr uintptr_t kMinHintAddress = 0x10000u;
// Keep a 64 KiB margin inside AArch64's ±128 MiB B/BL range so bidirectional
// branches to sites[n] and sites[n] + 4 stay valid on 4K/16K/64K page sizes.
constexpr uintptr_t kNearWindowRadius = 0x7ff0000u;
constexpr size_t kMaxGapCandidates = 64u;

bool IsValidPageSize(size_t page) {
    return page != 0u && (page & (page - 1u)) == 0u;
}

bool IsNearAllSites(void* code, const uintptr_t* sites, size_t count, size_t bytes) {
    const auto start = reinterpret_cast<uintptr_t>(code);
    if (bytes < 4u || start > UINTPTR_MAX - bytes) return false;
    const uintptr_t last = start + bytes - 4u;
    for (size_t n = 0u; n < count; ++n) {
        uint32_t ignored = 0u;
        if (!LauncherGlassBranch(sites[n], start, &ignored) ||
                !LauncherGlassBranch(sites[n], last, &ignored) ||
                !LauncherGlassBranch(start, sites[n], &ignored) ||
                !LauncherGlassBranch(last, sites[n], &ignored)) {
            return false;
        }
    }
    return true;
}

bool ComputeNearWindow(const uintptr_t* sites, size_t count, size_t bytes, size_t page,
                       uintptr_t* out_lo, uintptr_t* out_hi) {
    if (!sites || count == 0u || bytes == 0u || !IsValidPageSize(page) ||
            (bytes & (page - 1u)) != 0u || bytes > kNearWindowRadius) {
        return false;
    }
    uintptr_t min_site = sites[0];
    uintptr_t max_site = sites[0];
    for (size_t n = 0u; n < count; ++n) {
        if ((sites[n] & 3u) != 0u) return false;
        if (sites[n] < min_site) min_site = sites[n];
        if (sites[n] > max_site) max_site = sites[n];
    }
    uintptr_t lo = max_site > kNearWindowRadius ? max_site - kNearWindowRadius : 0u;
    if (lo < kMinHintAddress) lo = kMinHintAddress;
    if (lo > UINTPTR_MAX - (page - 1u)) return false;
    lo = (lo + (page - 1u)) & ~(uintptr_t(page) - 1u);

    uintptr_t hi = min_site <= UINTPTR_MAX - kNearWindowRadius
        ? min_site + kNearWindowRadius
        : UINTPTR_MAX;
    hi &= ~(uintptr_t(page) - 1u);

    if (hi <= lo || hi - lo < bytes) return false;
    *out_lo = lo;
    *out_hi = hi;
    return true;
}

struct GapCandidate {
    uintptr_t addr;
    size_t size;
};

void RecordGap(GapCandidate* list, size_t* count, size_t cap,
               uintptr_t gap_start, uintptr_t gap_end, size_t bytes, size_t page) {
    if (cap == 0u || gap_end <= gap_start) return;
    if (gap_start > UINTPTR_MAX - (page - 1u)) return;
    const uintptr_t aligned_start = (gap_start + (page - 1u)) & ~(uintptr_t(page) - 1u);
    const uintptr_t aligned_end = gap_end & ~(uintptr_t(page) - 1u);
    if (aligned_end <= aligned_start) return;
    const size_t avail = static_cast<size_t>(aligned_end - aligned_start);
    if (avail < bytes) return;

    // Leave a 1-page unmapped guard on both sides when space permits so the
    // bridge never abuts adjacent libraries or growing stacks/heaps.
    const uintptr_t addr = (avail >= bytes + 2u * page) ? (aligned_start + page) : aligned_start;
    if (*count < cap) {
        list[(*count)++] = {addr, avail};
        return;
    }
    size_t smallest = 0u;
    for (size_t i = 1u; i < cap; ++i) {
        if (list[i].size < list[smallest].size) smallest = i;
    }
    if (avail > list[smallest].size) {
        list[smallest] = {addr, avail};
    }
}

void* TryMapNear(uintptr_t hint, const uintptr_t* sites, size_t count, size_t bytes) {
#if defined(MAP_FIXED_NOREPLACE)
    void* fixed = mmap(reinterpret_cast<void*>(hint), bytes, PROT_READ | PROT_WRITE,
                       MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED_NOREPLACE, -1, 0);
    if (fixed != MAP_FAILED) {
        if (IsNearAllSites(fixed, sites, count, bytes)) return fixed;
        munmap(fixed, bytes);
        return nullptr;
    }
    if (errno == EEXIST) return nullptr;
#endif
    void* code = mmap(reinterpret_cast<void*>(hint), bytes, PROT_READ | PROT_WRITE,
                      MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if (code == MAP_FAILED) return nullptr;
    if (IsNearAllSites(code, sites, count, bytes)) return code;
    munmap(code, bytes);
    return nullptr;
}

}  // namespace

bool LauncherGlassBranch(uintptr_t from, uintptr_t to, uint32_t* word) {
    const int64_t distance = int64_t(to) - int64_t(from);
    if (!word || ((from | to) & 3u) ||
            distance < -0x8000000LL || distance >= 0x8000000LL) return false;
    *word = 0x14000000u | (uint32_t(distance / 4) & 0x03ffffffu);
    return true;
}

size_t FindLauncherGlassNearGaps(FILE* maps, const uintptr_t* sites, size_t count,
                                 size_t bytes, size_t page,
                                 uintptr_t* out_candidates, size_t max_candidates) {
    if (!maps || !out_candidates || max_candidates == 0u) return 0u;
    uintptr_t lo = 0u;
    uintptr_t hi = 0u;
    if (!ComputeNearWindow(sites, count, bytes, page, &lo, &hi)) return 0u;

    const size_t cap = max_candidates < kMaxGapCandidates ? max_candidates : kMaxGapCandidates;
    GapCandidate gaps[kMaxGapCandidates]{};
    size_t gap_count = 0u;

    uintptr_t cursor = lo;
    char line[512];
    while (fgets(line, sizeof(line), maps) != nullptr) {
        if (strchr(line, '\n') == nullptr) {
            int ch;
            while ((ch = fgetc(maps)) != '\n' && ch != EOF) {}
        }
        unsigned long long raw_begin = 0u;
        unsigned long long raw_end = 0u;
        if (sscanf(line, "%llx-%llx", &raw_begin, &raw_end) != 2 || raw_end <= raw_begin) {
            continue;
        }
        const auto begin = static_cast<uintptr_t>(raw_begin);
        const auto end = static_cast<uintptr_t>(raw_end);
        if (end <= cursor) continue;
        if (begin >= hi) break;
        if (begin > cursor) {
            RecordGap(gaps, &gap_count, cap, cursor, begin, bytes, page);
        }
        if (end > cursor) cursor = end;
        if (cursor >= hi) break;
    }
    if (cursor < hi) {
        RecordGap(gaps, &gap_count, cap, cursor, hi, bytes, page);
    }

    // Order largest gaps first so fallback hits roomy uncontended regions immediately.
    for (size_t i = 0u; i < gap_count; ++i) {
        size_t best = i;
        for (size_t j = i + 1u; j < gap_count; ++j) {
            if (gaps[j].size > gaps[best].size) best = j;
        }
        if (best != i) {
            const GapCandidate tmp = gaps[i];
            gaps[i] = gaps[best];
            gaps[best] = tmp;
        }
        out_candidates[i] = gaps[i].addr;
    }
    return gap_count;
}

void* AllocateLauncherGlassCode(const uintptr_t* sites, size_t count, size_t bytes) {
    const long raw_page = sysconf(_SC_PAGESIZE);
    if (raw_page <= 0) return nullptr;
    const auto page = static_cast<size_t>(raw_page);
    uintptr_t lo = 0u;
    uintptr_t hi = 0u;
    if (!ComputeNearWindow(sites, count, bytes, page, &lo, &hi)) return nullptr;

    const uintptr_t aligned = sites[0] & ~(uintptr_t(page) - 1u);
    for (uintptr_t distance = 0x1000000u; distance < 0x7000000u; distance += 0x1000000u) {
        for (int sign = -1; sign <= 1; sign += 2) {
            if ((sign < 0 && aligned < distance) ||
                    (sign > 0 && aligned > UINTPTR_MAX - distance)) continue;
            const uintptr_t hint = sign > 0 ? aligned + distance : aligned - distance;
            if (hint < lo || hint > hi - bytes) continue;
            if (void* code = TryMapNear(hint, sites, count, bytes)) return code;
        }
    }

    // Coarse hints missed under dense ASLR: scan /proc/self/maps for real free gaps.
    FILE* maps = fopen("/proc/self/maps", "re");
    if (maps == nullptr) return nullptr;
    uintptr_t candidates[kMaxGapCandidates]{};
    const size_t found = FindLauncherGlassNearGaps(
        maps, sites, count, bytes, page, candidates, kMaxGapCandidates);
    fclose(maps);

    for (size_t i = 0u; i < found; ++i) {
        if (void* code = TryMapNear(candidates[i], sites, count, bytes)) return code;
    }
    return nullptr;
}

bool SealLauncherGlassCode(void* code, size_t bytes) {
    if (!code || !bytes) return false;
    __builtin___clear_cache(static_cast<char*>(code), static_cast<char*>(code) + bytes);
    if (mprotect(code, bytes, PROT_READ | PROT_EXEC) != 0) return false;
    return true;
}
