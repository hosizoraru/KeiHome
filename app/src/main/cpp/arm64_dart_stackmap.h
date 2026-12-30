// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "arm64_aot_analyzer.h"

namespace kh::arm64 {

// Resolve one exact InstructionsTable entry. All offsets are image-relative,
// except map offsets (relative to the table or global payload respectively).
// Tail calls reuse the caller's complete frame. ExactFrame also excludes
// register spills outside the declared frame at these return PCs.
template <bool ExactFrame = false, size_t N>
bool DartSpillLayout(const IconHighlightImage& im, size_t fn, const size_t (&pcs)[N],
                     size_t minimum, uint32_t roots, uint32_t raw,
                     const uint32_t* extra_raw = nullptr) {
    if (!N || minimum > 32 || (roots & raw) || (uint64_t(roots | raw) >> minimum)) return false;
    for (size_t i = 0; i < N; ++i) {
        if ((pcs[i] & 3u) || (i > 0 && pcs[i] <= pcs[i - 1])) return false;
        if (extra_raw) {
            const uint32_t extra = extra_raw[i];
            if ((roots & extra) || (uint64_t(extra) >> minimum)) return false;
        }
    }
    if (fn > im.size || pcs[N - 1] > im.size - fn ||
        !Contains(im, fn, pcs[N - 1] + 4)) return false;
    const auto u32 = [&](size_t p) { return uint32_t(ReadBytes(im, p, 4)); };
    size_t snapshot = 0, end = 0;
    for (size_t at = 0x350; at < 0x10000; at += 16) {
        if (u32(at) != 0xdcdcf5f5u) continue;
        if (!Contains(im, at, 52, false)) continue;
        const uint64_t length = ReadBytes(im, at + 4, 8);
        if (length < 64 || length > im.size - at - 4 ||
            !Contains(im, at, size_t(length) + 4, false)) continue;
        if (snapshot) return false;
        snapshot = at;
        end = at + size_t(length) + 4;
    }
    if (!snapshot) return false;
    size_t p = snapshot + 52;
    while (p < end && p - snapshot < 4096 && im.base[p]) ++p;
    if (p >= end || p - snapshot >= 4096) return false;
    ++p;
    int64_t head[5]{};
    for (auto& value : head)
        if (!ReadDartSnapshotInt(im, p, end, 128, value) || value < 0 ||
            uint64_t(value) > im.size) return false;
    if (end > im.size - 63) return false;
    const size_t aligned_end = (end + 63) & ~size_t(63);
    if (size_t(head[4]) > im.size - aligned_end || aligned_end + size_t(head[4]) > im.size - 16)
        return false;
    const size_t table = aligned_end + size_t(head[4]) + 16;
    if (!Contains(im, table, 16, false)) return false;
    const size_t count = u32(table + 4), first = u32(table + 8);
    if (!count || count > 500000 || first > count || count - first != size_t(head[3]) ||
        u32(table + 12) || !Contains(im, table, 16 + count * 8, false)) return false;

    size_t isolate = 0;
    for (size_t i = 0; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if (!r.executable || fn < r.begin || fn >= r.end) continue;
        const size_t vm = ReadBytes(im, r.begin, 8);
        if (vm < 64 || (vm & 63) || vm > r.end - r.begin) return false;
        const size_t cand = r.begin + vm;
        const size_t bytes = ReadBytes(im, cand, 8);
        if (ReadBytes(im, r.begin + 8, 8) != 64 || ReadBytes(im, cand + 8, 8) != 64 ||
            bytes < 64 || !Contains(im, cand, bytes, true) || fn < cand + 64 ||
            fn + pcs[N - 1] + 4 > cand + bytes) return false;
        if (isolate) return false;
        isolate = cand;
    }
    if (!isolate) return false;
    size_t local = 0;
    for (size_t i = 0; i < count; ++i) {
        const size_t entry = table + 16 + i * 8;
        const size_t start = isolate + u32(entry);
        if (start > fn && start < fn + pcs[N - 1] + 4) return false;
        if (start != fn) continue;
        if (local) return false;
        local = u32(entry + 4);
        if (!local) return false;
    }
    auto payload = [&](uint32_t off, unsigned flags, size_t& at, size_t& stop) {
        if (!off || off > im.size - table || !Contains(im, table + off, 4, false)) return false;
        const uint32_t header = u32(table + off);
        at = table + off + 4;
        stop = at + (header >> 2);
        return (header & 3) == flags && Contains(im, at, stop - at, false);
    };
    size_t global, global_end, stop;
    if (!payload(u32(table), 1, global, global_end) ||
        !payload(local, 2, p, stop)) return false;
    size_t pc = 0, next = 0;
    while (p < stop) {
        size_t delta, index;
        if (!ReadUleb128(im, p, stop, delta) || !delta || delta > pcs[next] - pc ||
            !ReadUleb128(im, p, stop, index)) return false;
        pc += delta;
        if (index >= global_end - global) return false;
        if (pc != pcs[next]) continue;
        size_t at = global + index, spills, saved;
        if (!ReadUleb128(im, at, global_end, spills) || spills < minimum || spills > 512 ||
            !ReadUleb128(im, at, global_end, saved) || saved > 512 ||
            (ExactFrame && (spills != minimum || saved != 0)) ||
            (spills + saved + 7) / 8 > global_end - at || global_end - at < 4) return false;
        const uint32_t mask = roots | raw | (extra_raw ? extra_raw[next] : 0u);
        if ((u32(at) & mask) != roots) return false;
        if (++next == N) return true;
    }
    return false;
}
} // namespace kh::arm64
