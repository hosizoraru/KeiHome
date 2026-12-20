// SPDX-License-Identifier: Apache-2.0
#include "small_folder_scale.h"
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

size_t Branch26(const IconHighlightImage& im, size_t at, bool is_bl) {
    return (at & 3u) == 0u ? kh::arm64::DecodeBranch26(im, at, is_bl) : 0u;
}

}  // namespace

SmallFolderScaleSites ResolveSmallFolderScale(const Arm64DartEntryIndex& index,
                                              const char** why) {
    if (why) *why = nullptr;
    const IconHighlightImage& im = index;
    if (!ValidateArm64DartImage(im)) {
        Fail(why, "invalid Dart image");
        return {};
    }

    SmallFolderScaleSites out{};
    size_t hits = 0u;
    index.VisitEntries([&](size_t va, uint32_t w8) {
        // FolderLayout1x1.calItemSize (0x1dc / 0x1e8 across HyperOS 4 builds):
        // sets box W/H (#0x0f/#0x17) and preview W/H (#0x27/#0x1f), then converges
        // at a tail `bl FolderLayoutStrategy.calItemSize; mov x0, x22; epilogue; ret`.
        if (w8 != 0xd10041efu ||                     // sub x15, x15, #0x10
            Word(im, va + 0x0cu) != 0xf81f83a1u ||   // stur x1, [x29, #-8]
            Word(im, va + 0x10u) != 0xb8443020u ||   // ldur w0, [x1, #0x43]
            Word(im, va + 0x14u) != 0x8b1c8000u ||   // add x0, x0, x28, lsl #32
            Word(im, va + 0x18u) != 0x37200140u ||   // tbnz w0, #4, +0x28
            Word(im, va + 0x2cu) != 0xfc00f021u ||   // stur d1, [x1, #0x0f]
            Word(im, va + 0x30u) != 0xfc017021u ||   // stur d1, [x1, #0x17]
            Word(im, va + 0x34u) != 0xfc027020u ||   // stur d0, [x1, #0x27]
            Word(im, va + 0x38u) != 0xfc01f020u) {   // stur d0, [x1, #0x1f]
            return true;
        }
        const size_t tail = Branch26(im, va + 0x3cu, /*is_bl=*/false);
        if (tail <= va + 0x100u || tail >= va + 0x240u) return true;
        const size_t strategy = Branch26(im, tail, /*is_bl=*/true);
        if (strategy == 0u ||
            Word(im, tail - 4u) != 0xfc01f020u ||    // stur d0, [x1, #0x1f]
            Word(im, tail + 4u) != 0xaa1603e0u ||    // mov x0, x22
            Word(im, tail + 8u) != 0xaa1d03efu ||    // mov x15, x29
            Word(im, tail + 12u) != 0xa8c179fdu ||   // ldp x29, x30, [x15], #0x10
            Word(im, tail + 16u) != kRet ||
            Word(im, strategy) != kPrologue0 ||
            Word(im, strategy + 4u) != kPrologue1) {
            return true;
        }
        out.cal_item_bl = tail;
        out.strategy_target = strategy;
        out.orig_word = Word(im, tail);
        ++hits;
        return true;
    });

    if (hits != 1u) {
        Fail(why, hits ? "ambiguous FolderLayout1x1.calItemSize"
                       : "missing FolderLayout1x1.calItemSize");
        return {};
    }
    return out;
}
