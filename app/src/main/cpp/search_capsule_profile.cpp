// SPDX-License-Identifier: Apache-2.0
#include "search_capsule.h"
#include "arm64_aot_analyzer.h"

namespace {
using kh::arm64::ReadWord;

constexpr uint32_t kFrame = 0xa9bf79fdu;        // stp x29, x30, [x15, #-0x10]!
constexpr uint32_t kSubX15Eight = 0xd10021efu;  // sub x15, x15, #8
constexpr uint32_t kMovX2_45a = 0xd2808b42u;    // mov x2, #0x45a
constexpr uint32_t kSbfxX1X0 = 0x93417c01u;     // sbfx x1, x0, #1, #0x1f
constexpr uint32_t kTbzW0Zero = 0x36000040u;    // tbz w0, #0, +8
constexpr uint32_t kLdurX1X0 = 0xf8407001u;     // ldur x1, [x0, #7]
constexpr uint32_t kCmpX1One = 0xf100043fu;     // cmp x1, #1
constexpr uint32_t kCmpX1Three = 0xf1000c3fu;   // cmp x1, #3

bool MatchesStartGlobalSearchByWindow(const IconHighlightImage& image, size_t fn) {
    if (fn + 0x120u > image.size) return false;
    if (ReadWord(image, fn) != kFrame) return false;

    bool has_45a = false;
    for (size_t off = 0x50u; off < 0x90u; off += 4u) {
        if (ReadWord(image, fn + off) == kMovX2_45a) {
            has_45a = true;
            break;
        }
    }
    if (!has_45a) return false;

    for (size_t off = 0x80u; off < 0xd0u; off += 4u) {
        if (ReadWord(image, fn + off) == kSbfxX1X0 &&
            ReadWord(image, fn + off + 4u) == kTbzW0Zero &&
            ReadWord(image, fn + off + 8u) == kLdurX1X0 &&
            ReadWord(image, fn + off + 12u) == kCmpX1One) {
            for (size_t j = 0u; j < 0x44u; j += 4u) {
                if (ReadWord(image, fn + off + 16u + j) == kCmpX1Three) {
                    return true;
                }
            }
            return false;
        }
    }
    return false;
}
}  // namespace

SearchCapsuleSites ResolveSearchCapsule(const Arm64DartEntryIndex& index, const char** why) {
    SearchCapsuleSites out{};
    if (!index.base || !index.ranges) {
        if (why) *why = "invalid image";
        return out;
    }

    size_t match = 0u;
    size_t count = 0u;
    index.VisitEntries([&](size_t fn, uint32_t third) {
        if (third != kSubX15Eight) return true;
        if (MatchesStartGlobalSearchByWindow(index, fn)) {
            match = fn;
            ++count;
        }
        return true;
    });

    if (count != 1u) {
        if (why) *why = count == 0u ? "startGlobalSearchByWindow absent"
                                    : "startGlobalSearchByWindow ambiguous";
        return out;
    }
    out.entry = match;
    return out;
}
