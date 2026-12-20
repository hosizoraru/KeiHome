// SPDX-License-Identifier: Apache-2.0
#include "drawer_background.h"
#include "arm64_aot_analyzer.h"

namespace {

constexpr uint32_t kPrologue0 = 0xa9bf79fdu;  // stp x29, x30, [x15, #-0x10]!
constexpr uint32_t kPrologue1 = 0xaa0f03fdu;  // mov x29, x15
constexpr uint32_t kRet = 0xd65f03c0u;

bool Fail(const char** why, const char* msg) {
    if (why) *why = msg;
    return false;
}

uint32_t Word(const IconHighlightImage& im, size_t at) {
    return (at & 3u) == 0u ? kh::arm64::ReadWord(im, at) : 0u;
}

size_t Call(const IconHighlightImage& im, size_t at) {
    return (at & 3u) == 0u ? kh::arm64::DecodeBranch26(im, at, true) : 0u;
}

}  // namespace

DrawerBackgroundSites ResolveDrawerBackground(const Arm64DartEntryIndex& index,
                                              const char** why) {
    if (why) *why = nullptr;
    const IconHighlightImage& im = index;
    if (!ValidateArm64DartImage(im)) {
        Fail(why, "invalid Dart image");
        return {};
    }

    // 1. AnimatorPlaybackController._resolveBlurStrategy (0x4c) -> helper (+0x10/+0xbc).
    size_t hl_site = 0u, cm_site = 0u, rbs_hits = 0u;
    index.VisitEntries([&](size_t va, uint32_t w8) {
        if (w8 != 0xd10021efu ||                     // sub x15, x15, #8
            Word(im, va + 0x0cu) != 0xaa0103e0u ||   // mov x0, x1
            Word(im, va + 0x10u) != 0xf81f83a1u ||   // stur x1, [x29, #-8]
            Word(im, va + 0x14u) != 0xaa1603e1u ||   // mov x1, x22
            Word(im, va + 0x1cu) != 0xf85f83a1u ||   // ldur x1, [x29, #-8]
            Word(im, va + 0x20u) != 0xb8023020u ||   // stur w0, [x1, #0x23]
            Word(im, va + 0x3cu) != 0xaa1603e0u ||   // mov x0, x22
            Word(im, va + 0x48u) != kRet) {
            return true;
        }
        const size_t helper = Call(im, va + 0x18u);
        if (helper == 0u ||
            Word(im, helper) != kPrologue0 ||
            Word(im, helper + 4u) != kPrologue1 ||
            Word(im, helper + 0x10u) != 0x362002c0u ||   // tbz w0, #4, +0x58
            Word(im, helper + 0xbcu) != 0x540002c0u) {   // b.eq +0x58
            return true;
        }
        hl_site = helper + 0x10u;
        cm_site = helper + 0xbcu;
        ++rbs_hits;
        return true;
    });
    if (rbs_hits != 1u) {
        Fail(why, rbs_hits ? "ambiguous _resolveBlurStrategy"
                           : "missing _resolveBlurStrategy");
        return {};
    }

    // 2. AllAppsScrimView._buildViewBlurLayer closure: dpr * 60.0 * progress.
    size_t radius_site = 0u, radius_hits = 0u;
    for (size_t ri = 0u; ri < im.range_count; ++ri) {
        const IconHighlightRange& r = im.ranges[ri];
        if (!r.executable || r.end <= r.begin + 0x20u) continue;
        const size_t begin = (r.begin + 3u) & ~size_t{3u};
        const size_t end = r.end & ~size_t{3u};
        for (size_t off = begin; off + 0x1cu <= end; off += 4u) {
            if (Word(im, off) == 0xfc407040u &&                        // ldur d0, [x2, #7]
                (Word(im, off + 0x04u) & 0xffc003ffu) == 0x91400371u && // add x17, x27, #imm, lsl #12
                (Word(im, off + 0x08u) & 0xffc003ffu) == 0xfd400221u && // ldr d1, [x17, #off]
                Word(im, off + 0x0cu) == 0x1e610802u &&                // fmul d2, d0, d1
                Word(im, off + 0x10u) == 0xfc407020u &&                // ldur d0, [x1, #7]
                (Word(im, off + 0x14u) & 0xffe00fffu) == 0xfc0003a0u && // stur d0, [x29, #simm]
                Word(im, off + 0x18u) == 0x1e600841u) {                // fmul d1, d2, d0
                radius_site = off + 0x0cu;
                ++radius_hits;
            }
        }
    }
    if (radius_hits != 1u) {
        Fail(why, radius_hits ? "ambiguous AllAppsScrimView._buildViewBlurLayer"
                              : "missing AllAppsScrimView._buildViewBlurLayer");
        return {};
    }

    return {hl_site, cm_site, radius_site};
}
