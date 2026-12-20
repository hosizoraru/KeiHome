// SPDX-License-Identifier: Apache-2.0
#include "maml_hd_scale.h"
#include "arm64_aot_analyzer.h"

namespace {
using kh::arm64::ReadWord;

constexpr uint32_t kEorV0 = 0x6e201c00u;           // eor v0.16b, v0.16b, v0.16b
constexpr uint32_t kFcmpD0D0 = 0x1e602000u;        // fcmp d0, d0
constexpr uint32_t kBlePlusC = 0x5400006du;        // b.le +0xc
constexpr uint32_t kEorV1 = 0x6e211c21u;           // eor v1.16b, v1.16b, v1.16b
constexpr uint32_t kBPlus10 = 0x14000004u;         // b +0x10
constexpr uint32_t kLdrX0Ft = 0xf9403f40u;         // ldr x0, [x26, #0x78]
constexpr uint32_t kLdrX19Ft = 0xf9403f53u;        // ldr x19, [x26, #0x78]
constexpr uint32_t kLdurD1X0 = 0xfc407001u;        // ldur d1, [x0, #7]
constexpr uint32_t kLdurD1X19 = 0xfc407261u;       // ldur d1, [x19, #7]
constexpr uint32_t kFcmpD0D1 = 0x1e612000u;        // fcmp d0, d1
constexpr uint32_t kFcmpD1D0 = 0x1e602020u;        // fcmp d1, d0
constexpr uint32_t kRet = 0xd65f03c0u;             // ret
constexpr uint32_t kLdurX0X1 = 0xf8407020u;        // ldur x0, [x1, #7]
constexpr uint32_t kCmpX0One = 0xf100041fu;        // cmp x0, #1
constexpr uint32_t kCmpX0Zero = 0xf100001fu;       // cmp x0, #0
constexpr uint32_t kFdivD0D1D2 = 0x1e621820u;      // fdiv d0, d1, d2
constexpr uint32_t kMovV0V1 = 0x4ea11c20u;         // mov v0.16b, v1.16b
constexpr uint32_t kBlrX16 = 0xd63f0200u;          // blr x16

bool IsLdrUoff(uint32_t word, uint32_t rn, uint32_t rt) {
    return (word & 0xffc003ffu) == (0xf9400000u | (rn << 5u) | rt);
}

bool MatchesQuietTargetPx(const IconHighlightImage& image, size_t fn) {
    if (fn + 0x50u > image.size) return false;
    return ReadWord(image, fn + 0x08u) == kEorV0 &&
           ReadWord(image, fn + 0x0cu) == kFcmpD0D0 &&
           ReadWord(image, fn + 0x10u) == kBlePlusC &&
           ReadWord(image, fn + 0x14u) == kEorV1 &&
           ReadWord(image, fn + 0x18u) == kBPlus10 &&
           ReadWord(image, fn + 0x1cu) == kLdrX19Ft &&
           IsLdrUoff(ReadWord(image, fn + 0x20u), 19u, 19u) &&
           ReadWord(image, fn + 0x24u) == kLdurD1X19 &&
           ReadWord(image, fn + 0x28u) == kFcmpD1D0 &&
           ReadWord(image, fn + 0x30u) == kMovV0V1 &&
           ReadWord(image, fn + 0x4cu) == kBlrX16;
}

bool MatchesRootTargetPxFor(const IconHighlightImage& image, size_t fn) {
    if (fn + 0x5cu > image.size) return false;
    return ReadWord(image, fn + 0x00u) == kEorV0 &&
           ReadWord(image, fn + 0x04u) == kFcmpD0D0 &&
           ReadWord(image, fn + 0x08u) == kBlePlusC &&
           ReadWord(image, fn + 0x0cu) == kEorV1 &&
           ReadWord(image, fn + 0x10u) == kBPlus10 &&
           ReadWord(image, fn + 0x14u) == kLdrX0Ft &&
           IsLdrUoff(ReadWord(image, fn + 0x18u), 0u, 0u) &&
           ReadWord(image, fn + 0x1cu) == kLdurD1X0 &&
           ReadWord(image, fn + 0x20u) == kFcmpD0D1 &&
           ReadWord(image, fn + 0x28u) == kRet &&
           ReadWord(image, fn + 0x2cu) == kLdurX0X1 &&
           ReadWord(image, fn + 0x30u) == kCmpX0One &&
           ReadWord(image, fn + 0x38u) == kCmpX0Zero &&
           ReadWord(image, fn + 0x40u) == kRet &&
           ReadWord(image, fn + 0x4cu) == kFdivD0D1D2 &&
           ReadWord(image, fn + 0x50u) == kRet &&
           ReadWord(image, fn + 0x54u) == kMovV0V1 &&
           ReadWord(image, fn + 0x58u) == kRet;
}
}  // namespace

MamlHdScaleSites ResolveMamlHdScale(const Arm64DartEntryIndex& index, const char** why) {
    MamlHdScaleSites out{};
    if (!index.base || !index.ranges) {
        if (why) *why = "invalid image";
        return out;
    }

    size_t quiet_fn = 0u;
    size_t quiet_count = 0u;
    index.VisitEntries([&](size_t fn, uint32_t third) {
        if (third != kEorV0) return true;
        if (MatchesQuietTargetPx(index, fn)) {
            quiet_fn = fn;
            ++quiet_count;
        }
        return true;
    });
    if (quiet_count != 1u) {
        if (why) *why = quiet_count == 0u ? "MamlImageDownsample.quietTargetPx absent"
                                          : "MamlImageDownsample.quietTargetPx ambiguous";
        return out;
    }

    // rootTargetPxFor is a leaf function (no Dart frame prologue). Scan executable ranges only
    // after quietTargetPx is uniquely confirmed, so pre-1383 images incur zero extra scan cost.
    size_t root_fn = 0u;
    size_t root_count = 0u;
    for (size_t i = 0u; i < index.range_count; ++i) {
        const auto& r = index.ranges[i];
        if (!r.executable || r.end < r.begin || r.end > index.size || r.end - r.begin < 0x5cu) continue;
        for (size_t at = r.begin; at + 0x5cu <= r.end; at += 4u) {
            if (ReadWord(index, at) != kEorV0) continue;
            if (MatchesRootTargetPxFor(index, at)) {
                root_fn = at;
                ++root_count;
            }
        }
    }
    if (root_count != 1u) {
        if (why) *why = root_count == 0u ? "MamlImageDownsample.rootTargetPxFor absent"
                                         : "MamlImageDownsample.rootTargetPxFor ambiguous";
        return out;
    }

    out.root_ret_scaled = root_fn + 0x50u;
    out.root_ret_full = root_fn + 0x58u;
    out.quiet_mov = quiet_fn + 0x30u;
    return out;
}
