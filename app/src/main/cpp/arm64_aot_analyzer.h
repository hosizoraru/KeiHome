// SPDX-License-Identifier: Apache-2.0
#pragma once

#include "icon_highlight_profile.h"

#include <stddef.h>
#include <stdint.h>
#include <string.h>

namespace kh::arm64 {

struct WordMask {
    uint32_t word;
    uint32_t mask;
};

inline bool Contains(const IconHighlightImage& im, size_t at, size_t bytes,
                     bool executable = true) {
    if (at > im.size || bytes > im.size - at) return false;
    for (size_t i = 0; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if ((!executable || r.executable) && at >= r.begin && at <= r.end &&
                bytes <= r.end - at) {
            return true;
        }
    }
    return false;
}

inline uint64_t ReadBytes(const IconHighlightImage& im, size_t at, size_t bytes) {
    uint64_t value = 0;
    if (bytes <= 8 && Contains(im, at, bytes, false)) {
        memcpy(&value, im.base + at, bytes);
    }
    return value;
}

inline uint32_t ReadWord(const IconHighlightImage& im, size_t pc) {
    uint32_t word = 0;
    if (Contains(im, pc, 4, true)) memcpy(&word, im.base + pc, 4);
    return word;
}

inline int32_t DecodeSignedImm9(uint32_t word) {
    const uint32_t imm = (word >> 12) & 511u;
    return static_cast<int32_t>(imm) - ((imm & 256u) ? 512 : 0);
}

inline uint32_t DecodeScaledUimm12x8(uint32_t word) {
    return ((word >> 10) & 4095u) * 8u;
}

inline int64_t DecodeBranchDelta(uint32_t imm, unsigned bits) {
    return (static_cast<int64_t>(imm) -
            ((imm & (1u << (bits - 1))) ? (int64_t{1} << bits) : 0)) * 4;
}

inline size_t DecodeRelative(const IconHighlightImage& im, size_t pc,
                             unsigned bits, unsigned shift) {
    const uint32_t imm = (ReadWord(im, pc) >> shift) & ((1u << bits) - 1u);
    const int64_t dest = static_cast<int64_t>(pc) + DecodeBranchDelta(imm, bits);
    return dest > 0 && Contains(im, static_cast<size_t>(dest), 4, true)
        ? static_cast<size_t>(dest) : 0;
}

inline size_t DecodeBranch26(const IconHighlightImage& im, size_t pc, bool link = true) {
    const uint32_t w = ReadWord(im, pc);
    if ((w & 0xfc000000u) != (link ? 0x94000000u : 0x14000000u)) return 0;
    return DecodeRelative(im, pc, 26, 0);
}

inline bool DecodeAnyBranchTarget(uint32_t word, size_t pc, int64_t* target) {
    if ((word & 0x7c000000u) == 0x14000000u) {
        *target = static_cast<int64_t>(pc) + DecodeBranchDelta(word & 0x3ffffffu, 26);
    } else if ((word & 0xff000010u) == 0x54000000u ||
               (word & 0x7e000000u) == 0x34000000u) {
        *target = static_cast<int64_t>(pc) + DecodeBranchDelta((word >> 5) & 0x7ffffu, 19);
    } else if ((word & 0x7e000000u) == 0x36000000u) {
        *target = static_cast<int64_t>(pc) + DecodeBranchDelta((word >> 5) & 0x3fffu, 14);
    } else {
        return false;
    }
    return true;
}

inline uint32_t DecodePoolPair(const IconHighlightImage& im, size_t at) {
    const uint32_t a = ReadWord(im, at);
    const uint32_t b = ReadWord(im, at + 4);
    if ((a & 0xffc003e0u) != 0x91400360u || (b & 0xffc00000u) != 0xf9400000u ||
            ((b >> 5) & 31u) != (a & 31u)) {
        return 0;
    }
    return (((a >> 10) & 4095u) << 12) + DecodeScaledUimm12x8(b);
}

template <typename Word>
inline bool MatchWords(const IconHighlightImage& im, size_t pc,
                       const Word* words, size_t count) {
    if (!Contains(im, pc, count * 4, true)) return false;
    for (size_t i = 0; i < count; ++i) {
        if ((ReadWord(im, pc + i * 4) & words[i].mask) != words[i].word) return false;
    }
    return true;
}

inline bool ReadUleb128(const IconHighlightImage& im, size_t& at, size_t end,
                        size_t& value) {
    value = 0;
    unsigned shift = 0;
    while (at < end && shift < sizeof(size_t) * 8) {
        const uint8_t b = im.base[at++];
        if (shift == 63 && (b & 127u) > 1) return false;
        value |= static_cast<size_t>(b & 127u) << shift;
        if (!(b & 128u)) return true;
        shift += 7;
    }
    return false;
}

inline bool ReadDartSnapshotInt(const IconHighlightImage& im, size_t& at, size_t end,
                                int marker, int64_t& value) {
    uint64_t low = 0;
    unsigned shift = 0;
    while (at < end && shift <= 56) {
        const uint8_t b = im.base[at++];
        if (b >= 128) {
            value = static_cast<int64_t>(low) +
                    (static_cast<int64_t>(b) - marker) * (int64_t{1} << shift);
            return true;
        }
        low |= static_cast<uint64_t>(b) << shift;
        shift += 7;
    }
    return false;
}

}  // namespace kh::arm64
