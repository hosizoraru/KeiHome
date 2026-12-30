// SPDX-License-Identifier: Apache-2.0
#include "maml_icon_update.h"
#include "arm64_aot_analyzer.h"

namespace {
using namespace kh::arm64;

// Verify the entire body of the two paths we can omit. In particular, Pad
// also writes a tag into the proxy, so a match of the weak target alone is
// insufficient there.
bool sameProxy(const IconHighlightImage& im, size_t p, bool& copiesWidgetFields) {
    const auto w = [&](size_t at) { return ReadWord(im, p + at); };
    if (!p || !Contains(im, p, 0x80)) return false;
    const size_t weak = DecodeBranch26(im, p+0x28);
    copiesWidgetFields = w(0x60) == 0x54000320;
    size_t tail = 0x64;
    if (copiesWidgetFields) {
        if (!Contains(im, p, 0xc8)) return false;
        const auto barrier = DecodeBranch26(im, p+0x50);
        // Two compressed widget fields copied into the proxy, each with
        // the same write barrier as the preceding weak-reference store.
        const auto copy = [&](size_t at, uint32_t load, uint32_t store) {
            return w(at) == load && w(at+4) == 0x8b1c8000 && w(at+8) == store &&
                   w(at+12) == 0x385ff050 && w(at+16) == 0x385ff011 &&
                   w(at+20) == 0x8a500a30 && w(at+24) == 0xea5c821f &&
                   w(at+28) == 0x54000040 && DecodeBranch26(im, p+at+32) == barrier;
        };
        if (!copy(0x64, 0xb841b060, 0xb8017040) ||
            !copy(0x88, 0xb8423060, 0xb801b040)) return false;
        tail = 0xac;
    } else if (w(0x60) != 0x540000e0) {
        return false;
    }
    return weak && ReadWord(im, weak) == 0xd2824382 && ReadWord(im, weak+4) == 0xf2a000a2 &&
           DecodeBranch26(im, weak+8, false) &&
           w(0) == 0xa9bf79fd && w(4) == 0xaa0f03fd && w(8) == 0xd10041ef &&
           w(12) == 0xaa0103e0 && w(0x10) == 0xf81f03a1 && w(0x14) == 0xb841f002 &&
           w(0x18) == 0x8b1c8042 && w(0x1c) == 0xf81f83a2 && DecodePoolPair(im, p+0x20) &&
           w(0x2c) == 0xf85f03a1 && w(0x30) == 0xb8007001 && w(0x34) == 0xf85f83a2 &&
           w(0x38) == 0xb8013040 && w(0x3c) == 0x385ff050 && w(0x40) == 0x385ff011 &&
           w(0x44) == 0x8a500a30 && w(0x48) == 0xea5c821f && w(0x4c) == 0x54000040 &&
           DecodeBranch26(im, p+0x50) && w(0x54) == 0xb840b023 && w(0x58) == 0x8b1c8063 &&
           w(0x5c) == 0x6b16007f && w(tail) == 0x9100c2c1 &&
           w(tail+4) == 0xb800f041 && w(tail+8) == 0xaa1603e0 && w(tail+12) == 0xaa1d03ef &&
           w(tail+16) == 0xa8c179fd && w(tail+20) == 0xd65f03c0 && DecodeBranch26(im, p+tail+24);
}

// Copy only the proven timer and clock-flag displacements. Some builds add or
// drop a compressed widget field. A non-null timer always needs the stock cancel.
bool clockLoads(const IconHighlightImage& im, size_t p, uint32_t* timerOut, uint32_t* flagOut) {
    if (!p || !Contains(im, p, 0x78)) return false;
    const auto w = [&](size_t at) { return ReadWord(im, p + at); };
    const uint32_t timer = w(0x28);
    if (!((timer == 0xb843b001 && w(0x48) == 0xb803b076) ||
          (timer == 0xb843f001 && w(0x48) == 0xb803f076))) return false;
    const uint32_t flag = w(0x5c);
    if (flag != 0xb8433001 && flag != 0xb842f001) return false;
    if (w(0) != 0xa9bf79fd || w(4) != 0xaa0f03fd || w(8) != 0xd10081ef ||
        w(12) != 0xf81f83a1 || w(0x10) != 0xd2800061 || !DecodeBranch26(im, p+0x14) ||
        w(0x18) != 0xaa0003e2 || w(0x1c) != 0xf85f83a0 || w(0x20) != 0xf81f03a2 ||
        w(0x24) != 0xb800f040 || w(0x2c) != 0x8b1c8021 || w(0x30) != 0x6b16003f ||
        w(0x34) != 0x54000061 || w(0x38) != 0xaa0003e3 || w(0x3c) != 0x14000003 ||
        !DecodeBranch26(im, p+0x40) || w(0x44) != 0xf85f83a3 || w(0x4c) != 0xb840b060 ||
        w(0x50) != 0x8b1c8000 || w(0x54) != 0x6b16001f || w(0x58) != 0x54000c40 ||
        w(0x60) != 0x8b1c8021 || w(0x64) != 0x362000a1 ||
        w(0x68) != 0xaa1603e0 || w(0x6c) != 0xaa1d03ef || w(0x70) != 0xa8c179fd ||
        w(0x74) != 0xd65f03c0) return false;
    // ldur w1, [x0, #timer] -> ldur w16, [x1, #timer].
    *timerOut = (timer & ~0x3ffu) | 0x30u;
    // ldur w1, [x0, #flag] -> ldur w17, [x16, #flag].
    *flagOut = (flag & ~0x3ffu) | (16u << 5) | 17u;
    return true;
}

// Visibility.build uses the replacement field on the false path when
// maintainState and maintainSize are false. Keep the wrapper and its slot.
bool usesReplacement(const IconHighlightImage& image, size_t e) {
    const auto w = [&](size_t at) { return ReadWord(image, e + at); };
    return w(8) == 0xd100c1ef && w(12) == 0xf81e03a1 && w(0x10) == 0xb8413020 &&
        w(0x14) == 0x8b1c8000 && w(0x18) == 0xf81e83a0 && w(0x1c) == 0x36200060 &&
        w(0x20) == 0x910082c2 && w(0x2c) == 0xf81f03a2 && w(0x30) == 0xb840b023 &&
        w(0x58) == 0xf85e03a2 && w(0x5c) == 0xb841f043 && w(0x64) == 0x37200303 &&
        w(0xc4) == 0xaa0103e3 && w(0xc8) == 0xf85e83a1 && w(0xcc) == 0xb8417044 &&
        w(0xd4) == 0x37200344 && w(0x13c) == 0x36200061 && w(0x140) == 0xb840f040 &&
        w(0x144) == 0x8b1c8000 && w(0x148) == 0xf81f83a0 && w(0x150) == 0xf85e83a1 &&
        w(0x154) == 0xb800f001 && w(0x158) == 0xf85f83a1 && w(0x15c) == 0xb800b001 &&
        w(0x168) == 0xd65f03c0;
}

bool snapshotGetter(const IconHighlightImage& image, size_t get) {
    // Find MamlIconSnapshotCache.get via its lookup and null-miss tail.
    const auto key = DecodeBranch26(image, get + 0x1c);
    if (!key || ReadWord(image, key+0x18) != 0x6b16007f ||
        ReadWord(image, key+0x1c) != 0x54000240 || ReadWord(image, key+0x20) != 0xb8407061 ||
        ReadWord(image, key+0x24) != 0x34000201 || !DecodeBranch26(image, key+0x54) ||
        ReadWord(image, key+0x6c) != 0xd65f03c0) return false;
    const auto w = [&](size_t at) { return ReadWord(image, get + at); };
    return w(8) == 0xd10041ef && w(12) == 0xaa0103e5 && w(0x10) == 0xaa0203e4 &&
        w(0x14) == 0xaa0303e0 && w(0x18) == 0xf81f83a1 && w(0x20) == 0xaa0003e1 &&
        w(0x24) == 0xf85f83a0 && w(0x28) == 0xb8407003 && w(0x2c) == 0x8b1c8063 &&
        w(0x30) == 0xaa0103e2 && w(0x34) == 0xaa0303e1 && w(0x38) == 0xf81f03a3 &&
        w(0x40) == 0xf85f03a1 && w(0x44) == 0xb840f022 && w(0x48) == 0x8b1c8042 &&
        w(0x4c) == 0x6b00005f && w(0x50) == 0x54000041 && w(0x54) == 0xaa1603e0 &&
        w(0x58) == 0xaa1d03ef && w(0x5c) == 0xa8c179fd && w(0x60) == 0xd65f03c0 &&
        DecodeBranch26(image, get+0x3c);
}

bool coverSite(const IconHighlightImage& image, size_t read, size_t get) {
    // Keep the lazy cache initialization and all widget checks. Skip only the
    // pure lookup and the unmounted RawImage, never the live child.
    const auto w = [&](size_t at) { return ReadWord(image, read + at); };
    const auto field = ReadWord(image, read - 0x5c);
    if ((field != 0xb8447003 && field != 0xb844b003 && field != 0xb844f003) ||
        ReadWord(image, read - 0x58) != 0x8b1c8063 ||
        ReadWord(image, read - 0x54) != 0xf81f03a3 ||
        ReadWord(image, read - 8) != 0xaa0303e2 || ReadWord(image, read - 4) != 0xaa0403e3 ||
        DecodeBranch26(image, read) != get ||
        !DecodeBranch26(image, read+0x30) || !DecodeBranch26(image, read+0x104) ||
        (w(0x118) & 0xffc003ff) != 0xf9400360) return false;
    if (!DecodePoolPair(image, read+0xac) || !DecodePoolPair(image, read+0xb8) ||
        !DecodePoolPair(image, read+0xc4) || !DecodePoolPair(image, read+0xdc)) return false;
    // All three forward branches cross the same pool expansion as the getter.
    const uint32_t shift = get - read == 0x24c ? 0x20 : 0;
    // RawImage construction, stored child, replacement, visibility,
    // and all six false maintain flags.
    return w(4) == 0xaa0003e1 && w(8) == 0xf85f83a0 && w(12) == 0xf81e03a1 &&
        w(0x10) == 0xb840b002 && w(0x14) == 0x8b1c8042 && w(0x18) == 0x6b16005f &&
        w(0x1c) == 0x54000fc0 + shift && w(0x20) == 0xfc40b040 && w(0x24) == 0xfc1b83a0 &&
        w(0x28) == 0xfc413041 && w(0x2c) == 0xfc1c03a1 && w(0x34) == 0xaa0003e1 &&
        w(0x38) == 0xf85e03a0 && w(0x3c) == 0xf81f83a1 && w(0x40) == 0xb800b020 &&
        // The only work between the lookup and wrapper allocation is
        // boxing two dimensions and assigning the RawImage properties.
        w(0x44) == 0xfc5b83a0 && w(0x48) == 0xa9460b40 && w(0x4c) == 0x91004000 &&
        w(0x50) == 0xeb00005f && w(0x54) == 0x54000e29 + shift && w(0x58) == 0xf9003340 &&
        w(0x5c) == 0xd1003c00 && w(0x60) == 0xd29c2b82 && w(0x64) == 0xf2a00062 &&
        w(0x68) == 0xf81ff002 && w(0x6c) == 0xfc007000 && w(0x70) == 0xb8013020 &&
        w(0x74) == 0xfc5c03a0 && w(0x78) == 0xa9460b40 && w(0x7c) == 0x91004000 &&
        w(0x80) == 0xeb00005f && w(0x84) == 0x54000d69 + shift && w(0x88) == 0xf9003340 &&
        w(0x8c) == 0xd1003c00 && w(0x90) == 0xd29c2b82 && w(0x94) == 0xf2a00062 &&
        w(0x98) == 0xf81ff002 && w(0x9c) == 0xfc007000 && w(0xa0) == 0xb8017020 &&
        w(0xa4) == 0x1e6e1000 && w(0xa8) == 0xfc01b020 && w(0xb4) == 0xb805b020 &&
        w(0xc0) == 0xb805f020 && w(0xcc) == 0xb8063020 && w(0xd0) == 0x9100c2c0 &&
        w(0xd4) == 0xb806b020 && w(0xd8) == 0xb806f020 && w(0xe4) == 0xb802b022 &&
        w(0xe8) == 0xf802f03f && w(0xec) == 0xfc037020 && w(0xf0) == 0xb8047020 &&
        w(0xf4) == 0xb8073020 && w(0xf8) == 0xb804b020 && w(0xfc) == 0xb804f020 &&
        w(0x100) == 0xb8053020 && w(0x108) == 0xaa0003e3 && w(0x10c) == 0xf85f83a0 &&
        w(0x110) == 0xf81e03a3 && w(0x114) == 0xb800b060 && w(0x11c) == 0xb800f060 &&
        w(0x120) == 0xf85f03a0 && w(0x124) == 0xb8013060 && w(0x128) == 0x9100c2c0 &&
        w(0x12c) == 0xb8017060 && w(0x130) == 0xb801b060 && w(0x134) == 0xb801f060 &&
        w(0x138) == 0xb8023060 && w(0x13c) == 0xb8027060 && w(0x140) == 0xb802b060 &&
        w(0x144) == 0xaa1603e1 && w(0x154) == 0xf85e83a0 && w(0x158) == 0xf81f83a2;
}
} // namespace

MamlIconUpdate ResolveMamlIconUpdate(const Arm64DartEntryIndex& image) {
    MamlIconUpdate result;
    unsigned getters = 0, visibility = 0;
    size_t cover = 0;
    image.VisitCandidates(true, [&](size_t e, uint32_t first) {
        if (first != 0xa9bf79fd || ReadWord(image, e+4) != 0xaa0f03fd) return true;
        const auto w = [&](size_t at) { return ReadWord(image, e + at); };
        if (w(8) == 0xd100c1ef && usesReplacement(image, e)) ++visibility;
        if (w(8) == 0xd10041ef && w(12) == 0xaa0103e5 && snapshotGetter(image, e)) {
            for (size_t delta = 0x248; delta <= 0x24c; delta += 4) {
                if (e < delta + 0x5c || !coverSite(image, e-delta, e)) continue;
                ++getters;
                cover = e-delta;
            }
        }
        if (w(8) != 0xd10041ef || w(0x14) != 0xaa0203e3 || w(0x58) != 0xf85f83a3 ||
            w(0x70) != 0x54000120 || w(0x90) != 0xd63f0120 ||
            w(0x94) != 0xf85f83a1 || w(0x9c) != 0xf85f83a1 ||
            w(0xa4) != 0xaa1603e0 || w(0xb0) != 0xd65f03c0) return true;
        const size_t proxy = DecodeBranch26(image, e+0x98);
        bool copiesWidgetFields = false;
        if (proxy != e + 0xb4 || !sameProxy(image, proxy, copiesWidgetFields)) return true;
        uint32_t timer = 0, clockFlag = 0;
        if (!clockLoads(image, DecodeBranch26(image, e+0xa0), &timer, &clockFlag)) return true;
        if (result) {
            result = {};
            return false;
        }
        result = {e+0x98, e+0xa0, w(0x98), w(0xa0), timer, clockFlag};
        result.copiesWidgetFields = copiesWidgetFields;
        return true;
    });
    if (result && getters == 1 && visibility == 1) {
        result.cover = cover-8;
        result.replacement = ReadWord(image, cover+0x118);
    }
    return result;
}
