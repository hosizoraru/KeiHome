// SPDX-License-Identifier: Apache-2.0
#include "icon_dimming_profile.h"
#include "arm64_dart_stackmap.h"
#include "arm64_dart_entry_index.h"

namespace {
using WordMask = kh::arm64::WordMask;

constexpr WordMask kBuildDisableIcon[] = {
    {0xa9bf79fdu, 0xffffffffu}, {0xaa0f03fdu, 0xffffffffu},
    {0xd10061efu, 0xffffffffu}, {0xaa0203e0u, 0xffffffffu},
    {0xf81f83a2u, 0xffffffffu}, {0xf9403f40u, 0xffffffffu},
    {0xf9400000u, 0xffc003ffu}, {0xf9402370u, 0xffffffffu},
    {0x6b10001fu, 0xffffffffu}, {0x54000081u, 0xffffffffu},
    {0x91400362u, 0xffc003ffu}, {0xf9400042u, 0xffc003ffu},
    {0x94000000u, 0xfc000000u}, {0xaa0003e1u, 0xffffffffu},
    {0xf81f03a0u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xf85f03a0u, 0xffffffffu}, {0xb840b001u, 0xffffffffu},
    {0x8b1c8021u, 0xffffffffu}, {0xf81e83a1u, 0xffffffffu},
    {0x6b16003fu, 0xffffffffu}, {0x54000140u, 0xffffffffu},
    {0xf85f83a0u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xf85e83a1u, 0xffffffffu}, {0xb800f001u, 0xffffffffu},
    {0xf85f83a1u, 0xffffffffu}, {0xb800b001u, 0xffffffffu},
    {0xaa1d03efu, 0xffffffffu}, {0xa8c179fdu, 0xffffffffu},
    {0xd65f03c0u, 0xffffffffu}, {0xf85f83a1u, 0xffffffffu},
    {0xaa0103e0u, 0xffffffffu}, {0xaa1d03efu, 0xffffffffu},
    {0xa8c179fdu, 0xffffffffu}, {0xd65f03c0u, 0xffffffffu},
};

constexpr WordMask kWrapWithDisable[] = {
    {0xa9bf79fdu, 0xffffffffu}, {0xaa0f03fdu, 0xffffffffu},
    {0xd10041efu, 0xffffffffu}, {0xaa0203e0u, 0xffffffffu},
    {0xf81f83a2u, 0xffffffffu}, {0xb842b022u, 0xffffffffu},
    {0x8b1c8042u, 0xffffffffu}, {0xf9402370u, 0xffffffffu},
    {0x6b10005fu, 0xffffffffu}, {0x54000300u, 0xffffffffu},
    {0xb8413041u, 0xfff13fffu}, {0x8b1c8021u, 0xffffffffu},
    {0x36200081u, 0xffffffffu}, {0xaa1d03efu, 0xffffffffu},
    {0xa8c179fdu, 0xffffffffu}, {0xd65f03c0u, 0xffffffffu},
    {0xf9403f40u, 0xffffffffu}, {0xf9400000u, 0xffc003ffu},
    {0xf9402370u, 0xffffffffu}, {0x6b10001fu, 0xffffffffu},
    {0x54000081u, 0xffffffffu}, {0x91400362u, 0xffc003ffu},
    {0xf9400042u, 0xffc003ffu}, {0x94000000u, 0xfc000000u},
    {0xaa0003e1u, 0xffffffffu}, {0xf81f03a0u, 0xffffffffu},
    {0x94000000u, 0xfc000000u}, {0xf85f03a1u, 0xffffffffu},
    {0xf85f83a2u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xaa1d03efu, 0xffffffffu}, {0xa8c179fdu, 0xffffffffu},
    {0xd65f03c0u, 0xffffffffu}, {0x91400369u, 0xffc003ffu},
    {0xf9400129u, 0xffc003ffu}, {0x94000000u, 0xfc000000u},
};

constexpr WordMask kAddDisableColor[] = {
    {0xa9bf79fdu, 0xffffffffu}, {0xaa0f03fdu, 0xffffffffu},
    {0xd10041efu, 0xffffffffu}, {0xaa0103e0u, 0xffffffffu},
    {0xf81f83a1u, 0xffffffffu}, {0xb842b001u, 0xffffffffu},
    {0x8b1c8021u, 0xffffffffu}, {0xf9402370u, 0xffffffffu},
    {0x6b10003fu, 0xffffffffu}, {0x54000740u, 0xffffffffu},
    {0xb8413022u, 0xfff13fffu}, {0x8b1c8042u, 0xffffffffu},
    {0x36200302u, 0xffffffffu}, {0xd2802871u, 0xfffff87fu},
    {0xb8716822u, 0xffffffffu}, {0x8b1c8042u, 0xffffffffu},
    {0xaa0203e1u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xaa0003e2u, 0xffffffffu}, {0xf85f83a3u, 0xffffffffu},
    {0xb842b060u, 0xffffffffu}, {0x8b1c8000u, 0xffffffffu},
    {0xd2802871u, 0xfffff87fu}, {0xb8716801u, 0xffffffffu},
    {0x8b1c8021u, 0xffffffffu}, {0xf8473024u, 0xffffffffu},
    {0x937f7880u, 0xffffffffu}, {0xeb80049fu, 0xffffffffu},
    {0x54000060u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xf8007004u, 0xffffffffu}, {0xaa0203e1u, 0xffffffffu},
    {0xaa0003e2u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0x372003a0u, 0xffffffffu}, {0xf85f83a0u, 0xffffffffu},
    {0xf9403f40u, 0xffffffffu}, {0xf9400000u, 0xffc003ffu},
    {0xf9402370u, 0xffffffffu}, {0x6b10001fu, 0xffffffffu},
    {0x54000081u, 0xffffffffu}, {0x91400362u, 0xffc003ffu},
    {0xf9400042u, 0xffc003ffu}, {0x94000000u, 0xfc000000u},
    {0xaa0003e1u, 0xffffffffu}, {0xf81f03a0u, 0xffffffffu},
    {0x94000000u, 0xfc000000u}, {0xf85f83a0u, 0xffffffffu},
    {0xb840b002u, 0xffffffffu}, {0x8b1c8042u, 0xffffffffu},
    {0xf9402370u, 0xffffffffu}, {0x6b10005fu, 0xffffffffu},
    {0x54000240u, 0xffffffffu}, {0xf85f03a1u, 0xffffffffu},
    {0x94000000u, 0xfc000000u}, {0xf85f83a1u, 0xffffffffu},
    {0xb800b020u, 0xffffffffu}, {0x385ff030u, 0xffffffffu},
    {0x385ff011u, 0xffffffffu}, {0x8a500a30u, 0xffffffffu},
    {0xea5c821fu, 0xffffffffu}, {0x54000040u, 0xffffffffu},
    {0x94000000u, 0xfc000000u}, {0xaa1603e0u, 0xffffffffu},
    {0xaa1d03efu, 0xffffffffu}, {0xa8c179fdu, 0xffffffffu},
    {0xd65f03c0u, 0xffffffffu}, {0x91400369u, 0xffc003ffu},
    {0xf9400129u, 0xffc003ffu}, {0x94000000u, 0xfc000000u},
    {0x91400369u, 0xffc003ffu}, {0xf9400129u, 0xffc003ffu},
    {0x94000000u, 0xfc000000u},
};

constexpr WordMask kUpdateFilterHead[] = {
    {0xa9bf79fdu, 0xffffffffu}, {0xaa0f03fdu, 0xffffffffu},
    {0xd10181efu, 0xffffffffu}, {0xf81e83a1u, 0xffffffffu},
    {0xf840f020u, 0xffffffffu}, {0xf100001fu, 0xffffffffu},
    {0x540000edu, 0xffffffffu}, {0xd370bc02u, 0xffffffffu},
    {0xf8417020u, 0xffffffffu}, {0xaa000043u, 0xffffffffu},
    {0xaa0303e0u, 0xffffffffu}, {0x9100c2c2u, 0xffffffffu},
    {0x1400000au, 0xffffffffu}, {0xf8417020u, 0xffffffffu},
    {0xf100001fu, 0xffffffffu}, {0x540000adu, 0xffffffffu},
};

constexpr WordMask kUpdateFilterColorBranch[] = {
    {0xfc1b83a2u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xaa0003e1u, 0xffffffffu}, {0x91400360u, 0xffc003ffu},
    {0xf9400000u, 0xffc003ffu}, {0xf81f83a1u, 0xffffffffu},
    {0xb8027020u, 0xffffffffu}, {0xfc5b83a0u, 0xffffffffu},
    {0xfc007020u, 0xffffffffu}, {0x1e6e1000u, 0xffffffffu},
    {0xfc00f020u, 0xffffffffu}, {0xfc017020u, 0xffffffffu},
    {0xfc01f020u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xaa0003e1u, 0xffffffffu}, {0xf85f83a0u, 0xffffffffu},
    {0xb8007020u, 0xffffffffu}, {0x91400360u, 0xffc003ffu},
    {0xf9400000u, 0xffc003ffu}, {0xb800b020u, 0xffffffffu},
    {0xd2800020u, 0xffffffffu}, {0xf8013020u, 0xffffffffu},
    {0xaa0103e0u, 0xffffffffu}, {0x140000b9u, 0xffffffffu},
    {0x1e6e1000u, 0xffffffffu}, {0xf840f001u, 0xffffffffu},
};

constexpr WordMask kFolderDisableSlice[] = {
    {0x94000000u, 0xfc000000u}, {0x37200260u, 0xffffffffu},
    {0xf85c03a0u, 0xffffffffu}, {0xf9403f40u, 0xffffffffu},
    {0xf9400000u, 0xffc003ffu}, {0xf9402370u, 0xffffffffu},
    {0x6b10001fu, 0xffffffffu}, {0x54000081u, 0xffffffffu},
    {0x91400362u, 0xffc003ffu}, {0xf9400042u, 0xffc003ffu},
    {0x94000000u, 0xfc000000u}, {0xaa0003e1u, 0xffffffffu},
    {0xf81e03a0u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xf85c03a0u, 0xffffffffu}, {0xb842b002u, 0xfffebfffu},
    {0x8b1c8042u, 0xffffffffu}, {0xf85e03a1u, 0xffffffffu},
    {0x94000000u, 0xfc000000u}, {0x14000002u, 0xffffffffu},
    {0xf85e83a0u, 0xffffffffu},
};

constexpr WordMask kBuildLayoutHead[] = {
    {0xa9bf79fdu, 0xffffffffu}, {0xaa0f03fdu, 0xffffffffu},
    {0xd10001efu, 0xffc003ffu}, {0xaa0103e0u, 0xffffffffu},
    {0xf81f83a1u, 0xffffffffu}, {0xaa0203e1u, 0xffffffffu},
    {0xf81f03a2u, 0xffffffffu}, {0xf81e83a3u, 0xffffffffu},
    {0xd2800061u, 0xffffffffu}, {0x94000000u, 0xfc000000u},
    {0xaa0003e2u, 0xffffffffu}, {0xf85f83a0u, 0xffffffffu},
    {0xf81e03a2u, 0xffffffffu}, {0xb800f040u, 0xffffffffu},
    {0xf85e83a1u, 0xffffffffu}, {0xb8013041u, 0xffffffffu},
    {0xf85f03a3u, 0xffffffffu}, {0xb8483061u, 0xfff93fffu},
    {0x8b1c8021u, 0xffffffffu},
};

constexpr WordMask kFontRefreshHead[] = {
    {0xa9bf79fdu, 0xffffffffu}, {0xaa0f03fdu, 0xffffffffu},
    {0xd103c1efu, 0xffffffffu}, {0xf9403f40u, 0xffffffffu},
    {0xf9400000u, 0xffc003ffu}, {0xf9402370u, 0xffffffffu},
    {0x6b10001fu, 0xffffffffu}, {0x54000081u, 0xffffffffu},
    {0x91400362u, 0xffc003ffu}, {0xf9400042u, 0xffc003ffu},
    {0x94000000u, 0xfc000000u}, {0xaa0003e1u, 0xffffffffu},
    {0x94000000u, 0xfc000000u}, {0x94000000u, 0xfc000000u},
    {0xf9403f40u, 0xffffffffu}, {0xf9400000u, 0xffc003ffu},
    {0xf9402370u, 0xffffffffu}, {0x6b10001fu, 0xffffffffu},
};

constexpr WordMask kAllocStubTail[] = {
    {0xd2800002u, 0xffe0001fu},
    {0xf2a00002u, 0xffe0001fu},
    {0x14000000u, 0xfc000000u},
};

constexpr WordMask kAllocatorBody[] = {
    {0xd3482c44u, 0xffffffffu},
    {0xd37cec84u, 0xffffffffu},
    {0xa9461740u, 0xffffffffu},
};

bool Reject(const char** why, const char* text) {
    if (why) *why = text;
    return false;
}

uint32_t Word(const IconHighlightImage& im, size_t pc) {
    return kh::arm64::ReadWord(im, pc);
}

size_t Call(const IconHighlightImage& im, size_t pc) {
    return kh::arm64::DecodeBranch26(im, pc, true);
}

size_t Jump(const IconHighlightImage& im, size_t pc) {
    return kh::arm64::DecodeBranch26(im, pc, false);
}

template <size_t N>
bool Matches(const IconHighlightImage& im, size_t pc, const WordMask (&pattern)[N]) {
    return kh::arm64::MatchWords(im, pc, pattern, N);
}

template <size_t N, typename Predicate>
size_t FindWhere(const IndexedArm64Image& im, const WordMask (&pattern)[N], Predicate accepts) {
    size_t found = 0;
    bool ambiguous = false;
    im.VisitCandidates(im.Covers(pattern, N), [&](size_t pc, uint32_t first) {
        if ((first & pattern[0].mask) == pattern[0].word && Matches(im, pc, pattern) && accepts(pc)) {
            if (found) {
                ambiguous = true;
                return false;
            }
            found = pc;
        }
        return true;
    });
    return ambiguous ? 0 : found;
}

uint64_t AllocationTag(const IconHighlightImage& im, size_t pc) {
    if (!Matches(im, pc, kAllocStubTail)) return 0;
    const size_t allocator = Jump(im, pc + 8);
    if (!allocator || !Matches(im, allocator, kAllocatorBody)) return 0;
    const uint32_t a = Word(im, pc);
    const uint32_t b = Word(im, pc + 4);
    return uint64_t{(a >> 5) & 0xffffu} | (uint64_t{(b >> 5) & 0xffffu} << 16u);
}

size_t ObjectSizeFromTag(uint64_t tag) {
    return static_cast<size_t>(((tag >> 8u) & 0xfu) * 16u);
}

constexpr WordMask Exact(uint32_t w) { return {w, 0xffffffffu}; }
constexpr WordMask Imm12(uint32_t w) { return {w, 0xffc003ffu}; }
constexpr WordMask kFrameStart = Exact(0xa9bf79fd), kFramePointer = Exact(0xaa0f03fd);
bool NoInteriorBranches(const IconHighlightImage& im, size_t fn) {
    for (size_t pc = fn; pc < fn + 0x338; pc += 4) {
        const uint32_t word = Word(im, pc);
        // The incoming background must remain the sole writer of FP-0x10.
        if (pc != fn + 0x14 && (word & 0xffffffe0) == 0xf81f03a0) return false;
        int64_t target;
        if (!kh::arm64::DecodeAnyBranchTarget(word, pc, &target)) continue;
        const size_t off = size_t(target) - fn;
        if ((off > 0 && off <= 0x14) || (off > 0x7c && off <= 0x98) ||
            (off > 0x270 && off <= 0x2d4)) return false;
    }
    return true;
}

size_t StatefulBadge(const IndexedArm64Image& im) {
    constexpr WordMask head[] = {
        kFrameStart, kFramePointer, Exact(0xd10201ef), Exact(0xaa0103e0),
        Exact(0xf81f83a1), Exact(0xf81f03a2), Exact(0xf81e83a3), Exact(0xb840b001),
    };
    // Unpublished TextStyle, inherit=true, then the shared white Color.
    constexpr WordMask text[] = {
        Exact(0xaa0003e1), Exact(0x910082c0), Exact(0xf81d83a1), Exact(0xb8007020),
        Imm12(0x91400360), Imm12(0xf9400000), Exact(0xb800b020), Exact(0xfc5803a0),
    };
    constexpr WordMask decoration[] = {
        Exact(0xaa0003e1), Exact(0xf85e03a0), Exact(0xf81903a1), Exact(0xb802b020),
        Exact(0xf85d03a0), Exact(0xb8027020), Exact(0xf85c03a0), Exact(0xb8033020),
        Exact(0xf85d83a0), Exact(0xb802f020), Exact(0xf803703f), Exact(0xf85b83a0),
        Exact(0xb803f020), Exact(0xf85983a0), Exact(0xb8043020), Exact(0xf85a03a0),
        Exact(0xb8047020), Exact(0xf85a83a0), Exact(0xb804b020), Exact(0xf85b03a0),
        Exact(0xb804f020), Exact(0xf85f83a0), Exact(0xb8053020), Exact(0xf85f03a0),
        Exact(0xb8007020),
    };
    return FindWhere(im, head, [&](size_t at) {
        return im.ExecutableRangeEnd(at) >= at + 0x338 &&
               im.FunctionEnd(at, 0x338) == at + 0x338 && Word(im, at + 0x308) == 0xd65f03c0 &&
               Matches(im, at + 0x80, text) && kh::arm64::DecodePoolPair(im, at + 0x90) &&
               Matches(im, at + 0x274, decoration) &&
               (AllocationTag(im, Call(im, at + 0x7c)) & 0xfff) == 0x81c &&
               (AllocationTag(im, Call(im, at + 0x270)) & 0xfff) == 0x61c &&
               NoInteriorBranches(im, at);
    });
}

constexpr WordMask kPair[] = {
    kFrameStart, kFramePointer, Exact(0xd10181ef), Imm12(0x91400371), Imm12(0xfd400222),
    Exact(0xaa0103e3), Exact(0xaa0203e0), Exact(0xf81e83a1), Exact(0xf81e03a2),
    Exact(0x4ee1f403), Exact(0xfc1b03a3),
};
constexpr WordMask kStacked[] = {
    kFrameStart, kFramePointer, Exact(0xd10341ef), Exact(0xaa0103e0), Exact(0xf81f03a1),
    Exact(0xfc1503a0), Exact(0xa9460743), Exact(0x91004063), Exact(0xeb03003f),
    {0x54005729, 0xffffff3f}, Exact(0xf9003343),
};
constexpr WordMask kAsset[] = {
    kFrameStart, kFramePointer, Exact(0xd10161ef), Exact(0xf81f83a1), Exact(0xf9403f40),
    Imm12(0xf9400000), Exact(0x6b16001f), Exact(0x540001e1), Exact(0xf9403f40),
    Imm12(0xf9400000), Exact(0xf9402370),
};

template <size_t N>
size_t WidgetReturn(const IndexedArm64Image& im, const WordMask (&head)[N], size_t bound,
                    bool allow_native_frame = false) {
    size_t site = 0;
    const size_t fn = FindWhere(im, head, [&](size_t at) {
        if (allow_native_frame && Word(im, at + 0x24) != 0x54005769 &&
            Word(im, at + 0x24) != 0x540057a9) return false;
        size_t end = im.FunctionEnd(at, bound);
        // Stacked icons temporarily enter a native-call frame before the real return.
        if (allow_native_frame && end < at + bound && Word(im, end + 8) == 0x927cedef &&
            Word(im, end + 12) == 0x910001ff && Word(im, end + 0x2c) == 0xaa1d03ef &&
            Word(im, end + 0x30) == 0xa8c179fd && Word(im, end + 0x34) == 0x1e602000)
            end = im.FunctionEnd(end, at + bound - end);
        size_t ret = 0;
        for (size_t pc = at + N * 4; pc < end; pc += 4) {
            if (Word(im, pc) != 0xd65f03c0) continue;
            if (ret || Word(im, pc - 4) != 0xa8c179fd || Word(im, pc - 8) != 0xaa1d03ef ||
                Word(im, pc - 12) != 0xb800b001 || Word(im, pc - 16) != 0xf85f03a1) return false;
            ret = pc - 8;
        }
        if (ret) site = ret;
        return ret != 0;
    });
    return fn ? site : 0;
}

constexpr WordMask kInit[] = {
    kFrameStart, kFramePointer, Imm12(0xd10001ef), Exact(0xf81f83a1), Exact(0xd2800021),
    {0x94000000, 0xfc000000}, Exact(0xaa0003e2), Exact(0xf85f83a0), Exact(0xf81f03a2),
    Exact(0xb800f040), Exact(0xaa0003e1), {0x94000000, 0xfc000000},
};
constexpr WordMask kClose[] = {
    kFrameStart, kFramePointer, Exact(0xd10041ef), Exact(0xf81f83a1),
};
constexpr WordMask kActiveTags[] = {
    Exact(0xf9403f40), Imm12(0xf9400000), Exact(0xf9402370), Exact(0x6b10001f),
    Exact(0x54000081), Imm12(0x91400362), Imm12(0xf9400042), {0x94000000, 0xfc000000},
    Exact(0xaa0003e1), Exact(0xf85f83a0), {0xd2800011, 0xffe0001f}, Exact(0xb8716803),
    Exact(0x8b1c8063), Exact(0xaa0303e2),
};
constexpr WordMask kSetFields[] = {
    Exact(0xaa0403e2), Exact(0xb8413041), Exact(0xb840f043), Exact(0x8b1c8063),
    Exact(0xb840b064), Exact(0x93417c26), Exact(0x93417c87), Exact(0xeb0700df),
};
// remove stores the backing array itself at data[index].
constexpr WordMask kTombstone[] = {
    Exact(0xb840f043), Exact(0x8b1c8063), Exact(0xb840b066), Exact(0x93417cc0),
    Exact(0xaa0503e1), Exact(0xeb00003f), Exact(0x54000782), Exact(0xaa0303e1),
    Exact(0xaa0303e0), Exact(0x8b050839), Exact(0x91003f39), Exact(0xb9000320),
};

void ResolveMounted(const IndexedArm64Image& im, size_t fn, IconDimmingProfile& out) {
    const size_t init = FindWhere(im, kInit, [&](size_t at) {
        return Matches(im, at + 0x30, kActiveTags) && Word(im, at + 0x68) == 0xf81e83a3;
    });
    const size_t close = FindWhere(im, kClose, [&](size_t at) {
        return Matches(im, at + 0x10, kActiveTags) && Word(im, at + 0x48) == 0xf81f03a3;
    });
    if (!init || !close || Word(im, init + 0x34) != Word(im, close + 0x14) ||
        Word(im, init + 0x58) != Word(im, close + 0x38)) return;
    const uint32_t ft = kh::arm64::DecodeScaledUimm12x8(Word(im, init + 0x34));
    const uint32_t tag = (Word(im, init + 0x58) >> 5) & 0xffff;
    const size_t add = Call(im, init + 0x6c), remove = Call(im, close + 0x4c);
    if (!ft || tag < 7 || (tag & 3) != 3 || !add || !remove) return;
    const size_t insert = Call(im, add + 0x64);
    if (!insert || !Matches(im, insert + 0x1b0, kSetFields) ||
        !Matches(im, remove + 0x180, kTombstone)) return;

    constexpr WordMask done[] = {
        Exact(0xf85683a4), Exact(0xf8417082), Exact(0xeb01005f), Exact(0x5400188a),
    };
    constexpr WordMask back[] = {
        Exact(0xaa0003e7), Exact(0xf85683a2), Exact(0xf85503a4), Exact(0xf85583a5),
        Exact(0xf85483a1), Imm12(0x91400363), Imm12(0xf9400063), Exact(0x17ffff2c),
        Exact(0xf85603a2), Exact(0xaa0403e0),
    };
    constexpr size_t pcs[] = {0x334, 0x34c, 0x364, 0x370, 0x3f0};
    constexpr uint32_t roots = (1u << 16) | (1u << 17) | (1u << 18) | (1u << 24);
    constexpr uint32_t unboxed = (1u << 19) | (1u << 22);
    // +0x334 precedes FP-0xc0 initialization; prove bypassed slots are not roots there.
    constexpr uint32_t entry_raw[5] = {(1u << 23) | (1u << 25) | (1u << 26), 0, 0, 0, 0};
    // Prove Phase-1 FP-0x88 is always non-null (dereferenced at +0x64) and verify all
    // producer/consumer spill slots and Loop-2 calls relied upon by the Phase-2 bridge.
    if (Word(im, fn + 0x60) != 0xf81783a0u || Word(im, fn + 0x64) != 0xb8407002u ||
        Word(im, fn + 0x80) != 0xf81683a2u || Word(im, fn + 0xbc) != 0xf81483a1u ||
        Word(im, fn + 0xf0) != 0xf81603a7u || Word(im, fn + 0x314) != 0xf85603a1u ||
        Word(im, fn + 0x334) != 0xf81403a0u || Word(im, fn + 0x33c) != 0xf85383beu ||
        Word(im, fn + 0x354) != 0xf85383beu || Word(im, fn + 0x448) != 0xb801f016u ||
        !Call(im, fn + 0x348) || !Call(im, fn + 0x360) ||
        !Matches(im, fn + 0x124, done) || !Matches(im, fn + 0x420, back) ||
        !kh::arm64::DartSpillLayout(im, fn, pcs, 27, roots, unboxed, entry_raw)) return;
    out.active_tags_ft = ft;
    out.refresh_loop_back_at = fn + 0x43c;
    out.refresh_phase1_done_at = fn + 0x130;
}
}  // namespace

bool ResolveIconDimming(const IconHighlightImage& image,
                        IconDimmingProfile* out,
                        const char** rejection, const Arm64DartEntryIndex* index) {
    if (rejection) *rejection = nullptr;
    if (!out) return Reject(rejection, "missing icon dimming output");
    *out = {};
    if (!ValidateArm64DartImage(image)) return Reject(rejection, "invalid Dart image");

    const ResolverEntryIndex entries(image, index);
    const auto& indexed = entries.image();
    const size_t build_disable = FindWhere(indexed, kBuildDisableIcon, [](size_t) { return true; });
    if (!build_disable) return Reject(rejection, "missing or ambiguous buildDisableIcon");
    const size_t set_state = Call(image, build_disable + 0x3cu);
    const size_t alloc_widget = Call(image, build_disable + 0x5cu);
    const uint64_t widget_tag = AllocationTag(image, alloc_widget);
    if (!set_state || ObjectSizeFromTag(widget_tag) != 32u) {
        return Reject(rejection, "invalid buildDisableIcon callees or widget tag");
    }

    const size_t update_filter = FindWhere(indexed, kUpdateFilterHead, [&](size_t at) {
        return Matches(image, at + 0x15cu, kUpdateFilterColorBranch);
    });
    if (!update_filter) return Reject(rejection, "missing or ambiguous IconDisableFilter._updateFilter");
    const size_t alloc_color = Call(image, update_filter + 0x160u);
    const size_t alloc_filter = Call(image, update_filter + 0x190u);
    const uint64_t color_tag = AllocationTag(image, alloc_color);
    const uint64_t filter_tag = AllocationTag(image, alloc_filter);
    const uint32_t color_space_pp = kh::arm64::DecodePoolPair(image, update_filter + 0x168u);
    const uint32_t blend_mode_pp = kh::arm64::DecodePoolPair(image, update_filter + 0x1a0u);
    if (ObjectSizeFromTag(color_tag) != 48u || ObjectSizeFromTag(filter_tag) != 32u ||
            !color_space_pp || !blend_mode_pp) {
        return Reject(rejection, "invalid Color/_ColorFilter allocation tags or pool offsets");
    }

    const size_t add_disable = FindWhere(indexed, kAddDisableColor, [&](size_t at) {
        const uint32_t field = Word(image, at + 0x28);
        const uint32_t index = Word(image, at + 0x34);
        return index == Word(image, at + 0x58) &&
               ((field == 0xb8477022 && index <= 0xd2802af1) ||
                (field == 0xb847b022 && index == 0xd2802b71) ||
                (field == 0xb8497022 && index == 0xd2802ff1)) &&
               Call(image, at + 0xb8u) == set_state && Call(image, at + 0xd8u) == build_disable;
    });
    if (!add_disable) return Reject(rejection, "missing or ambiguous ShortcutIconWidget._addDisableColor");
    const size_t is_disable = Call(image, add_disable + 0x84u);
    const size_t shortcut_branch_at = add_disable + 0x88u;
    const uint32_t shortcut_branch_expected = Word(image, shortcut_branch_at);
    int64_t shortcut_return_target = 0;
    if (!is_disable ||
            !kh::arm64::DecodeAnyBranchTarget(shortcut_branch_expected, shortcut_branch_at, &shortcut_return_target) ||
            size_t(shortcut_return_target) != add_disable + 0xfcu) {
        return Reject(rejection, "unexpected ShortcutIconWidget._addDisableColor branch layout");
    }
    const uint32_t store_this = Word(image, add_disable + 0xdcu);
    const uint32_t store_icon = Word(image, add_disable + 0xe0u);
    const int32_t shortcut_this_slot = kh::arm64::DecodeSignedImm9(store_this);
    const int32_t shortcut_icon_field = kh::arm64::DecodeSignedImm9(store_icon);
    if (shortcut_this_slot != -8 || shortcut_icon_field != 0xb) {
        return Reject(rejection, "unexpected ShortcutIconWidget icon slot/field offsets");
    }

    // The same model field must feed both wrappers. Its layout also selects
    // the paired hotseat guard and folder continuation.
    const uint32_t field = Word(image, add_disable + 0x28);
    const bool expanded = field == 0xb8497022;
    const size_t wrap_disable = FindWhere(indexed, kWrapWithDisable, [&](size_t at) {
        return (Word(image, at + 0x28) & ~0x3ffu) == (field & ~0x3ffu) &&
               Call(image, at + 0x68u) == set_state && Call(image, at + 0x74u) == build_disable;
    });
    if (!wrap_disable) return Reject(rejection, "missing or ambiguous BigShortcutIconWidget._wrapWithDisable");
    const size_t big_return_at = wrap_disable + 0x34u;
    const uint32_t big_return_expected = Word(image, big_return_at);
    if (big_return_expected != 0xaa1d03efu) {
        return Reject(rejection, "unexpected BigShortcutIconWidget return epilogue");
    }

    size_t folder_slice = 0;
    bool folder_ambiguous = false;
    for (size_t i = 0; i < image.range_count && !folder_ambiguous; ++i) {
        const auto& r = image.ranges[i];
        if (!r.executable || r.end <= r.begin) continue;
        const size_t slice_bytes = sizeof(kFolderDisableSlice) / sizeof(WordMask) * 4u;
        if (r.end - r.begin < slice_bytes) continue;
        for (size_t pc = r.begin; pc <= r.end - slice_bytes; pc += 4) {
            // The complete slice lies in this validated executable segment.
            uint32_t guard;
            memcpy(&guard, image.base + pc + 4u, sizeof(guard));
            if (guard != 0x37200260u) continue;
            if (Call(image, pc) != is_disable) continue;
            if (!Matches(image, pc, kFolderDisableSlice)) continue;
            if (Word(image, pc + 0x54) != (expanded ? 0xaa0003e3u : 0xaa0003e1u) ||
                Word(image, pc + 0x58) != (expanded ? 0xf81e83a3u : 0xf85f83a0u)) continue;
            if (Call(image, pc + 0x34u) != set_state ||
                    Call(image, pc + 0x48u) != build_disable) continue;
            if (folder_slice) {
                folder_ambiguous = true;
                break;
            }
            folder_slice = pc;
        }
    }
    if (folder_ambiguous || !folder_slice) return Reject(rejection, "missing or ambiguous FolderPreviewIcon disable site");
    const size_t folder_load_at = folder_slice + 0x50u;
    const uint32_t folder_load_expected = Word(image, folder_load_at);
    const int32_t folder_widget_slot = kh::arm64::DecodeSignedImm9(folder_load_expected);
    int64_t folder_branch_target = 0;
    if (!kh::arm64::DecodeAnyBranchTarget(Word(image, folder_slice + 0x04u), folder_slice + 0x04u, &folder_branch_target) ||
            size_t(folder_branch_target) != folder_load_at ||
            folder_widget_slot >= 0 || (folder_widget_slot & 7) != 0) {
        return Reject(rejection, "unexpected FolderPreviewIcon non-disabled load instruction");
    }

    uint32_t icon_id_pp = 0u;
    const size_t build_layout = FindWhere(indexed, kBuildLayoutHead, [&](size_t at) {
        const uint32_t frame = Word(image, at + 8u);
        if (frame != 0xd100e1efu && frame != 0xd10101efu) return false;
        const uint32_t layout = Word(image, at + 0x44);
        if (field == 0xb8477022 ? (layout & 0xffff7fff) != 0xb84a7061 :
            layout != (expanded ? 0xb84c7061u : 0xb84ab061u)) return false;
        const bool classic_guard = !expanded &&
                Word(image, at + 0x4cu) == 0x37200321u &&
                Word(image, at + 0x50u) == 0xb841b001u &&
                Word(image, at + 0x54u) == 0x8b1c8021u &&
                Word(image, at + 0x58u) == 0x36200261u &&
                Word(image, at + 0x5cu) == 0xaa0303e1u;
        const bool hotseat_guard =
                Word(image, at + 0x4cu) == 0x36200081u &&
                Word(image, at + 0x50u) == (expanded ? 0xb8483061u : 0xb8467061u) &&
                Word(image, at + 0x54u) == 0x8b1c8021u &&
                Word(image, at + 0x58u) == 0x37200381u &&
                Word(image, at + 0x5cu) == 0xb841b001u &&
                Word(image, at + 0x60u) == 0x8b1c8021u;
        if (!classic_guard && !hotseat_guard) return false;
        uint32_t candidate_pp = 0u;
        for (size_t off = 0x120u; off <= 0x1a0u; off += 4u) {
            if (Word(image, at + off) != 0xb8017003u ||
                    Word(image, at + off + 4u) != 0xf85d83a1u ||
                    Word(image, at + off + 8u) != 0xb8007001u) continue;
            const uint32_t pp = kh::arm64::DecodePoolPair(image, at + off - 8u);
            if (!pp || candidate_pp) return false;
            candidate_pp = pp;
        }
        if (!candidate_pp) return false;
        icon_id_pp = candidate_pp;
        return true;
    });
    if (!build_layout || !icon_id_pp) {
        return Reject(rejection, "missing ShortcutIconWidget._buildLayout icon GetBuilder id");
    }

    const size_t font_refresh = FindWhere(indexed, kFontRefreshHead, [&](size_t at) {
        const size_t n1 = Call(image, at + 0x2d8u);
        const size_t n2 = Call(image, at + 0x3ecu);
        return n1 != 0 && n1 == n2;
    });
    auto valid_refresh_loop = [&](size_t base) {
        return Word(image, base) == 0xf8417082u &&
               Word(image, base + 0x04u) == 0xf1000c5fu &&
               Word(image, base + 0x08u) == 0x5400036au &&
               Word(image, base + 0x0cu) == 0xaa0503e0u &&
               Word(image, base + 0x54u) == 0xaa0103e2u &&
               Word(image, base + 0x58u) == 0xf85303a1u;
    };
    if (!font_refresh ||
            !valid_refresh_loop(font_refresh + 0x27cu) ||
            !valid_refresh_loop(font_refresh + 0x390u)) {
        return Reject(rejection, "unexpected DeviceConfig icon refresh loop layout");
    }

    // Both the wallpaper-selected color and the explicit title color converge at this store.
    // Search inside the title builder so unrelated text (menus, widgets) keeps its own style.
    constexpr WordMask titleBuilder[] = {
        {0xa9bf79fd, ~0u}, {0xaa0f03fd, ~0u}, {0xd10001ef, 0xffc003ff},
        {0xaa0203e0, ~0u}, {0xf81f03a2, ~0u}, {0xaa0103e2, ~0u}, {0xf81f83a1, ~0u},
    };
    constexpr WordMask titleColor[] = {
        {0xaa0203e1, ~0u}, {0x14000004, ~0u}, {0xaa0003e1, ~0u}, {0x94000000, 0xfc000000},
        {0xaa0003e1, ~0u}, {0xf81d83a1, ~0u}, {0xf9403f40, ~0u},
    };
    size_t titleStore = 0;
    const size_t title = FindWhere(indexed, titleBuilder, [&](size_t at) {
        for (size_t offset = 0x80; offset <= 0x110; offset += 4) {
            if (Matches(image, at + offset, titleColor)) {
                titleStore = at + offset + 20;
                return true;
            }
        }
        return false;
    });
    // The count decoration builds its text and background separately. Both colors already
    // include the launcher's theme and fade alpha by the time they reach their stack slots.
    constexpr WordMask decoration[] = {
        {0xa9bf79fd, ~0u}, {0xaa0f03fd, ~0u}, {0xd10141ef, ~0u}, {0xfd400360, 0xffc003ff},
        {0xaa0103f7, ~0u}, {0xaa0203f4, ~0u}, {0xaa0303f3, ~0u}, {0xf81e83a1, ~0u},
    };
    constexpr WordMask badgeText[] = {
        {0xf81f83a3, ~0u}, {0x91400361, 0xffc003ff}, {0xf9400021, 0xffc003ff},
        {0x94000000, 0xfc000000}, {0xf81d03a0, ~0u}, {0xf9403f40, ~0u},
    };
    constexpr WordMask badgeBackground[] = {
        {0xf87e7abe, ~0u}, {0xd63f03c0, ~0u}, {0xf85e83a1, ~0u}, {0xf81e03a0, ~0u},
        {0x94000000, 0xfc000000}, {0xf85e83a1, ~0u},
    };
    const size_t badge = FindWhere(indexed, decoration, [&](size_t at) {
        if (!Matches(image, at + 0xa0, badgeText) || !Matches(image, at + 0x148, badgeBackground)) return false;
        // withAlpha returns a newly allocated plain Color. Only the fresh digit color can be
        // scaled in place. Validate its allocator and its final component store/return.
        const size_t withAlpha = Call(image, at + 0xac);
        constexpr WordMask colorReturn[] = {
            {0xfc01f002, ~0u}, {0xaa1d03ef, ~0u}, {0xa8c179fd, ~0u}, {0xd65f03c0, ~0u},
        };
        return withAlpha && Call(image, withAlpha + 0x58) == alloc_color &&
               Matches(image, withAlpha + 0xc4, colorReturn);
    });
    const size_t stateful = badge ? 0 : StatefulBadge(indexed);
    if (title && stateful) {
        out->stateful_badge = true;
        out->label_color_store = titleStore;
        out->badge_text_store = stateful + 0x98;
        out->badge_background_store = stateful + 0x14;
    } else if (title && badge) {
        out->label_color_store = titleStore;
        out->badge_text_store = badge + 0xb0;
        out->badge_background_store = badge + 0x154;
    }

    out->color_tag = color_tag;
    out->filter_tag = filter_tag;
    out->widget_tag = widget_tag;
    out->color_space_pp = color_space_pp;
    out->blend_mode_pp = blend_mode_pp;
    out->shortcut_branch_at = shortcut_branch_at;
    out->shortcut_disabled_resume = add_disable + 0x8cu;
    out->shortcut_store_resume = add_disable + 0xdcu;
    out->shortcut_return_resume = size_t(shortcut_return_target);
    out->shortcut_branch_expected = shortcut_branch_expected;
    out->shortcut_this_slot = shortcut_this_slot;
    out->shortcut_icon_field = static_cast<uint32_t>(shortcut_icon_field);
    out->big_return_at = big_return_at;
    out->big_return_expected = big_return_expected;
    out->folder_load_at = folder_load_at;
    out->folder_load_expected = folder_load_expected;
    out->folder_widget_slot = folder_widget_slot;
    out->icon_id_pp = icon_id_pp;
    out->refresh_loop1_at = font_refresh + 0x284u;
    out->refresh_loop1_body = font_refresh + 0x288u;
    out->refresh_loop1_notify = font_refresh + 0x2d0u;
    out->refresh_loop1_exit = font_refresh + 0x2f0u;
    out->refresh_loop2_at = font_refresh + 0x398u;
    out->refresh_loop2_body = font_refresh + 0x39cu;
    out->refresh_loop2_notify = font_refresh + 0x3e4u;
    out->refresh_loop2_exit = font_refresh + 0x404u;
    out->pair_return_at = WidgetReturn(indexed, kPair, 0x748, false);
    out->stacked_return_at = WidgetReturn(indexed, kStacked, 0xc80, true);
    out->asset_return_at = WidgetReturn(indexed, kAsset, 0x530, false);
    ResolveMounted(indexed, font_refresh, *out);
    out->refresh_loop_expected = 0x5400036au;
    return true;
}
