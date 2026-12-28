// SPDX-License-Identifier: Apache-2.0
#include "recents_white_backing_profile.h"
#include "arm64_dart_entry_index.h"

#include <string.h>

namespace {

constexpr uint32_t kStpFpLr = 0xa9bf79fdu;      // stp x29, x30, [x15, #-0x10]!
constexpr uint32_t kMovFpSp = 0xaa0f03fdu;      // mov x29, x15
constexpr uint32_t kMovX1X0 = 0xaa0003e1u;      // mov x1, x0
constexpr uint32_t kBtiJc = 0xd50324dfu;        // hint #38
constexpr uint32_t kNop = 0xd503201fu;
constexpr uint32_t kLdrX16Fp8 = 0xf94007b0u;    // ldr x16, [x29, #8]
constexpr uint32_t kLdrX17Lit2c = 0x58000171u;  // ldr x17, .+0x2c
constexpr uint32_t kCmpX16X17 = 0xeb11021fu;    // cmp x16, x17
constexpr uint32_t kBnePlus0c = 0x54000061u;    // b.ne .+0x0c
constexpr uint32_t kAddX16X22_30 = 0x9100c2d0u; // add x16, x22, #0x30
constexpr uint32_t kLdrX30Lit18 = 0x580000deu;  // ldr x30, .+0x18
constexpr uint32_t kLdrX16Lit1c = 0x580000f0u;  // ldr x16, .+0x1c
constexpr uint32_t kBrX16 = 0xd61f0200u;        // br x16
constexpr uint32_t kLdrX16Lit8 = 0x58000050u;   // ldr x16, .+8

constexpr size_t kApplyStyleMinWords = 160;
constexpr size_t kApplyStyleMaxWords = 320;
constexpr size_t kRecentsMinWords = 160;
constexpr size_t kRecentsMaxWords = 280;
constexpr size_t kMaxCallsPerScan = 64;

bool Fail(const char** rejection, const char* reason) {
    if (rejection) *rejection = reason;
    return false;
}

bool RangeContainsExec(const IconHighlightImage& image, size_t offset, size_t length) {
    if (offset > image.size || length > image.size - offset) return false;
    for (size_t i = 0; i < image.range_count; ++i) {
        const auto& r = image.ranges[i];
        if (r.executable && offset >= r.begin && offset + length <= r.end) return true;
    }
    return false;
}

bool ReadWord(const IconHighlightImage& image, size_t offset, uint32_t* out) {
    if (!RangeContainsExec(image, offset, 4)) return false;
    memcpy(out, image.base + offset, 4);
    return true;
}

bool IsBl(uint32_t word) { return (word & 0xfc000000u) == 0x94000000u; }

bool DecodeBlTarget(size_t pc, uint32_t word, size_t image_size, size_t* target) {
    if (!IsBl(word)) return false;
    int32_t imm26 = static_cast<int32_t>(word & 0x03ffffffu);
    if (imm26 & 0x02000000) imm26 -= 0x04000000;
    const int64_t dest = static_cast<int64_t>(pc) + static_cast<int64_t>(imm26) * 4;
    if (dest < 0 || static_cast<uint64_t>(dest) >= image_size || (dest & 3) != 0) return false;
    *target = static_cast<size_t>(dest);
    return true;
}

bool DecodeLocalBranchTarget(size_t pc, uint32_t word, size_t* target) {
    int64_t delta = 0;
    if ((word & 0x7c000000u) == 0x14000000u) {
        // B / BL imm26
        int32_t imm = static_cast<int32_t>(word & 0x03ffffffu);
        if (imm & 0x02000000) imm -= 0x04000000;
        delta = static_cast<int64_t>(imm) * 4;
    } else if ((word & 0xff000010u) == 0x54000000u ||
               (word & 0x7e000000u) == 0x34000000u) {
        // B.cond / CBZ / CBNZ imm19
        int32_t imm = static_cast<int32_t>((word >> 5) & 0x7ffffu);
        if (imm & 0x40000) imm -= 0x80000;
        delta = static_cast<int64_t>(imm) * 4;
    } else if ((word & 0x7e000000u) == 0x36000000u) {
        // TBZ / TBNZ imm14
        int32_t imm = static_cast<int32_t>((word >> 5) & 0x3fffu);
        if (imm & 0x2000) imm -= 0x4000;
        delta = static_cast<int64_t>(imm) * 4;
    } else {
        return false;
    }
    const int64_t dest = static_cast<int64_t>(pc) + delta;
    if (dest < 0 || (dest & 3) != 0) return false;
    *target = static_cast<size_t>(dest);
    return true;
}

bool IsAddXX22_20(uint32_t word) {
    const uint32_t rd = word & 0x1fu;
    return (word & 0xffffffe0u) == 0x910082c0u && rd < 31u;
}

bool IsSturXFp(uint32_t word) { return (word & 0xffe00fe0u) == 0xf80003a0u; }
bool IsLdurXFp(uint32_t word) { return (word & 0xffe00fe0u) == 0xf84003a0u; }
uint32_t RegRt(uint32_t word) { return word & 0x1fu; }

int32_t Simm9(uint32_t word) {
    const int32_t raw = static_cast<int32_t>((word >> 12) & 0x1ffu);
    return (raw & 0x100) ? (raw - 512) : raw;
}

bool IsSafeLastArgStur(uint32_t word) {
    if (!IsSturXFp(word)) return false;
    const uint32_t rt = RegRt(word);
    const int32_t slot = Simm9(word);
    return rt != 16u && rt != 17u && rt != 31u && slot < 0 && (slot & 7) == 0;
}

bool IsAddX0X27Lsl12(uint32_t word) { return (word & 0xffc003ffu) == 0x91400360u; }
bool IsLdrX0X0Uimm(uint32_t word) { return (word & 0xffc003ffu) == 0xf9400000u; }
bool IsLdrX4X27Uimm(uint32_t word) { return (word & 0xffc003ffu) == 0xf9400364u; }

// Find the end offset of a framed function starting at `start`, capped at
// `max_words` or the start of the next framed function.
size_t FunctionBound(const IconHighlightImage& image, size_t start, size_t max_words) {
    if ((start & 3u) != 0) return start;
    size_t range_end = 0;
    for (size_t i = 0; i < image.range_count; ++i) {
        const auto& r = image.ranges[i];
        if (r.executable && start >= r.begin && start < r.end) {
            range_end = r.end & ~size_t(3);
            break;
        }
    }
    if (range_end <= start) return start;
    size_t limit = start + max_words * 4;
    if (limit > range_end || limit < start) limit = range_end;
    for (size_t at = start + 8; at + 8 <= limit; at += 4) {
        uint32_t w[2];
        memcpy(w, image.base + at, 8);
        if (w[0] == kStpFpLr && w[1] == kMovFpSp) return at;
    }
    return limit;
}

struct ApplyStyleMatch {
    size_t entry;
    size_t patch;
    size_t init_async;
    size_t render_with_path_mask;
    int32_t white_backing_slot;
    uint32_t expected[4];
};

bool MatchApplyStyleAt(const IconHighlightImage& image, size_t start, ApplyStyleMatch* out) {
    if ((start & 3u) != 0) return false;
    const size_t end = FunctionBound(image, start, kApplyStyleMaxWords + 4);
    if (end <= start) return false;
    const size_t words = (end - start) / 4;
    if (words < kApplyStyleMinWords || words > kApplyStyleMaxWords) return false;
    uint32_t prolog[2];
    memcpy(prolog, image.base + start, 8);
    if (prolog[0] != kStpFpLr || prolog[1] != kMovFpSp) return false;

    // 1. Locate first BL (= _initAsync) within named-argument prologue bounds.
    size_t first_bl = 0;
    const size_t bl_scan_end = start + (words < 130 ? words : 130) * 4;
    for (size_t at = start + 8; at + 4 <= bl_scan_end; at += 4) {
        uint32_t w = 0;
        memcpy(&w, image.base + at, 4);
        if (IsBl(w)) {
            first_bl = at;
            break;
        }
    }
    if (first_bl < start + 30 * 4) return false;

    // 2. Verify exact 16-byte patch window ending at first_bl:
    //    stur xT, [x29, #last]; add x0, x27, #hi, lsl #12; ldr x0, [x0, #lo]; bl _initAsync
    const size_t patch = first_bl - 12;
    uint32_t expected[4];
    memcpy(expected, image.base + patch, 16);
    size_t init_async = 0;
    if (!IsSafeLastArgStur(expected[0]) ||
        !IsAddX0X27Lsl12(expected[1]) ||
        !IsLdrX0X0Uimm(expected[2]) ||
        !DecodeBlTarget(first_bl, expected[3], image.size, &init_async) ||
        !RangeContainsExec(image, init_async, 4)) {
        return false;
    }

    // Ensure no branch inside applyStyle targets the interior of [patch, patch+16).
    for (size_t at = start; at + 4 <= end; at += 4) {
        uint32_t w = 0;
        memcpy(&w, image.base + at, 4);
        size_t dest = 0;
        if (DecodeLocalBranchTarget(at, w, &dest) &&
            (dest == patch + 4 || dest == patch + 8 || dest == patch + 12)) {
            return false;
        }
    }

    // 3. Unique default `whiteBacking = true`:
    //    `add xD, x22, #0x20; [movz xK, #imm]; stur xD, [x29, #wb_slot]`.
    //    When `whiteBacking` is not the final named parameter (e.g. Home 1052
    //    moves it to the first named slot `-0x28`), Dart emits `movz x2, #0`
    //    between loading `true` and storing to the frame slot. Keep the outer
    //    `at + 8 <= first_bl - 8` bound so final-slot layouts stay matched.
    size_t wb_hits = 0;
    int32_t wb_slot = 0;
    for (size_t at = start + 4 * 4; at + 8 <= first_bl - 8; at += 4) {
        uint32_t w0 = 0, w1 = 0;
        memcpy(&w0, image.base + at, 4);
        memcpy(&w1, image.base + at + 4, 4);
        if (!IsAddXX22_20(w0)) continue;
        uint32_t store = 0;
        if (IsSturXFp(w1) && RegRt(w1) == RegRt(w0)) {
            store = w1;
        } else if (at + 12 <= first_bl - 8 &&
                   (w1 & 0xffe00000u) == 0xd2800000u &&
                   RegRt(w1) < 16u && RegRt(w1) != RegRt(w0)) {
            uint32_t w2 = 0;
            memcpy(&w2, image.base + at + 8, 4);
            if (IsSturXFp(w2) && RegRt(w2) == RegRt(w0)) store = w2;
        }
        if (store != 0) {
            const int32_t slot = Simm9(store);
            if (slot >= 0 || (slot & 7) != 0) return false;
            wb_slot = slot;
            ++wb_hits;
        }
    }
    if (wb_hits != 1) return false;

    // 4. Unique `ldur x1, [x29, #..]; ldur x2, [x29, #..]; ldur x3, [x29, #wb_slot]; bl renderWithPathMask`.
    size_t rw_hits = 0;
    size_t rw_bl_at = 0;
    size_t rw_target = 0;
    for (size_t at = first_bl + 16; at + 16 <= end; at += 4) {
        uint32_t w[4];
        memcpy(w, image.base + at, 16);
        size_t target = 0;
        if (IsLdurXFp(w[0]) && RegRt(w[0]) == 1u &&
            IsLdurXFp(w[1]) && RegRt(w[1]) == 2u &&
            IsLdurXFp(w[2]) && RegRt(w[2]) == 3u && Simm9(w[2]) == wb_slot &&
            DecodeBlTarget(at + 12, w[3], image.size, &target)) {
            rw_bl_at = at + 12;
            rw_target = target;
            ++rw_hits;
        }
    }
    if (rw_hits != 1 || !RangeContainsExec(image, rw_target, 4)) return false;

    // 5. RenderThemed tail calls ThemeIconLoader.getRawIconData 3 consecutive times.
    size_t tail_targets[kMaxCallsPerScan];
    size_t tail_count = 0;
    for (size_t at = rw_bl_at + 4; at + 4 <= end && tail_count < kMaxCallsPerScan; at += 4) {
        uint32_t w = 0;
        memcpy(&w, image.base + at, 4);
        size_t target = 0;
        if (DecodeBlTarget(at, w, image.size, &target)) {
            tail_targets[tail_count++] = target;
        }
    }
    bool triple_raw_load = false;
    for (size_t i = 0; i + 2 < tail_count; ++i) {
        if (tail_targets[i] == tail_targets[i + 1] &&
            tail_targets[i] == tail_targets[i + 2]) {
            triple_raw_load = true;
            break;
        }
    }
    if (!triple_raw_load) return false;

    out->entry = start;
    out->patch = patch;
    out->init_async = init_async;
    out->render_with_path_mask = rw_target;
    out->white_backing_slot = wb_slot;
    memcpy(out->expected, expected, 16);
    return true;
}

bool MatchRecentsLoaderAt(const IconHighlightImage& image, size_t start,
                          size_t apply_style_entry, size_t* recents_return_out) {
    if ((start & 3u) != 0) return false;
    const size_t end = FunctionBound(image, start, kRecentsMaxWords + 4);
    if (end <= start) return false;
    const size_t words = (end - start) / 4;
    if (words < kRecentsMinWords || words > kRecentsMaxWords) return false;
    uint32_t prolog[2];
    memcpy(prolog, image.base + start, 8);
    if (prolog[0] != kStpFpLr || prolog[1] != kMovFpSp) return false;

    size_t call_hits = 0;
    size_t call_at = 0;
    size_t pre_bls[kMaxCallsPerScan];
    size_t pre_count = 0;
    size_t post_bls[kMaxCallsPerScan];
    size_t post_count = 0;

    for (size_t at = start; at + 4 <= end; at += 4) {
        uint32_t w = 0;
        memcpy(&w, image.base + at, 4);
        size_t target = 0;
        if (!DecodeBlTarget(at, w, image.size, &target)) continue;
        if (target == apply_style_entry) {
            call_at = at;
            ++call_hits;
        } else if (call_hits == 0) {
            if (pre_count >= kMaxCallsPerScan) return false;
            pre_bls[pre_count++] = target;
        } else {
            if (post_count >= kMaxCallsPerScan) return false;
            post_bls[post_count++] = target;
        }
    }
    if (call_hits != 1 || call_at < start + 8 || call_at + 16 > end) return false;

    // Passes 0 named arguments via `ldr x4, [x27, #pp]` and awaits the Future:
    // `mov x1, x0; stur x1, [x29, #slot]; bl await`.
    uint32_t prev = 0;
    uint32_t next[3];
    memcpy(&prev, image.base + call_at - 4, 4);
    memcpy(next, image.base + call_at + 4, 12);
    size_t await_target = 0;
    if (!IsLdrX4X27Uimm(prev) ||
        next[0] != kMovX1X0 ||
        !IsSturXFp(next[1]) || RegRt(next[1]) != 1u ||
        !DecodeBlTarget(call_at + 12, next[2], image.size, &await_target) ||
        !RangeContainsExec(image, await_target, 4)) {
        return false;
    }

    // Structural signature of RecentsTaskLoader._getAndUpdateTaskIcon:
    // - Image.clone appears exactly once before applyStyle (cache hit) and once after.
    // - Image.dispose appears at least twice after applyStyle and zero times before.
    bool has_shared_clone = false;
    for (size_t i = 0; i < pre_count; ++i) {
        const size_t t = pre_bls[i];
        size_t pre_n = 0, post_n = 0;
        for (size_t j = 0; j < pre_count; ++j) if (pre_bls[j] == t) ++pre_n;
        for (size_t j = 0; j < post_count; ++j) if (post_bls[j] == t) ++post_n;
        if (pre_n == 1 && post_n == 1) {
            has_shared_clone = true;
            break;
        }
    }
    if (!has_shared_clone) return false;

    bool has_post_dispose = false;
    for (size_t i = 0; i < post_count; ++i) {
        const size_t t = post_bls[i];
        size_t pre_n = 0, post_n = 0;
        for (size_t j = 0; j < pre_count; ++j) if (pre_bls[j] == t) ++pre_n;
        for (size_t j = 0; j < post_count; ++j) if (post_bls[j] == t) ++post_n;
        if (pre_n == 0 && post_n >= 2) {
            has_post_dispose = true;
            break;
        }
    }
    if (!has_post_dispose) return false;

    *recents_return_out = call_at + 4;
    return true;
}

} // namespace

bool ResolveRecentsWhiteBacking(const IconHighlightImage& image,
                                RecentsWhiteBackingProfile* out,
                                const char** rejection,
                                const IndexedArm64Image* index) {
    if (!out) return Fail(rejection, "null output profile");
    memset(out, 0, sizeof(*out));
    if (!ValidateArm64DartImage(image)) return Fail(rejection, "invalid image");

    ResolverEntryIndex entries(image, index);
    const IndexedArm64Image& indexed = entries.image();

    ApplyStyleMatch apply{};
    size_t apply_hits = 0;
    indexed.VisitCandidates(true, [&](size_t at, uint32_t first) {
        if (first != kStpFpLr) return true;
        uint32_t second = 0;
        if (!ReadWord(image, at + 4, &second) || second != kMovFpSp) return true;
        ApplyStyleMatch candidate{};
        if (MatchApplyStyleAt(image, at, &candidate)) {
            apply = candidate;
            ++apply_hits;
            if (apply_hits > 1) return false;
        }
        return true;
    });
    if (apply_hits == 0) return Fail(rejection, "IconComposer.applyStyle not found");
    if (apply_hits > 1) return Fail(rejection, "ambiguous IconComposer.applyStyle");

    size_t recents_entry = 0;
    size_t recents_return = 0;
    size_t recents_hits = 0;
    indexed.VisitCandidates(true, [&](size_t at, uint32_t first) {
        if (first != kStpFpLr) return true;
        uint32_t second = 0;
        if (!ReadWord(image, at + 4, &second) || second != kMovFpSp) return true;
        size_t ret = 0;
        if (MatchRecentsLoaderAt(image, at, apply.entry, &ret)) {
            recents_entry = at;
            recents_return = ret;
            ++recents_hits;
            if (recents_hits > 1) return false;
        }
        return true;
    });
    if (recents_hits == 0) return Fail(rejection, "RecentsTaskLoader._getAndUpdateTaskIcon not found");
    if (recents_hits > 1) return Fail(rejection, "ambiguous RecentsTaskLoader._getAndUpdateTaskIcon");

    const uintptr_t base = reinterpret_cast<uintptr_t>(image.base);
    out->apply_style = base + apply.entry;
    out->recents_entry = base + recents_entry;
    out->recents_return = base + recents_return;
    out->render_with_path_mask = base + apply.render_with_path_mask;
    out->init_async = base + apply.init_async;
    out->patch = base + apply.patch;
    out->white_backing_slot = apply.white_backing_slot;
    memcpy(out->expected, apply.expected, 16);
    return true;
}

bool VerifyRecentsWhiteBackingTarget(const IconHighlightImage& image,
                                     const RecentsWhiteBackingProfile& profile) {
    if (!ValidateArm64DartImage(image)) return false;
    const uintptr_t base = reinterpret_cast<uintptr_t>(image.base);
    if (profile.apply_style < base || profile.recents_entry < base ||
        profile.recents_return < base + 4 || profile.patch < base) {
        return false;
    }
    const size_t apply_off = static_cast<size_t>(profile.apply_style - base);
    const size_t recents_off = static_cast<size_t>(profile.recents_entry - base);
    const size_t patch_off = static_cast<size_t>(profile.patch - base);
    if (((apply_off | recents_off | patch_off) & 3u) != 0 ||
        apply_off >= image.size || recents_off >= image.size ||
        !RangeContainsExec(image, patch_off, 16) ||
        memcmp(image.base + patch_off, profile.expected, 16) != 0) {
        return false;
    }
    ApplyStyleMatch apply{};
    if (!MatchApplyStyleAt(image, apply_off, &apply)) return false;
    size_t recents_ret = 0;
    if (!MatchRecentsLoaderAt(image, recents_off, apply_off, &recents_ret)) return false;
    return base + apply.patch == profile.patch &&
           base + apply.init_async == profile.init_async &&
           base + apply.render_with_path_mask == profile.render_with_path_mask &&
           apply.white_backing_slot == profile.white_backing_slot &&
           base + recents_ret == profile.recents_return &&
           memcmp(apply.expected, profile.expected, 16) == 0;
}

bool BuildRecentsWhiteBackingBridge(const RecentsWhiteBackingProfile& profile,
                                    const uint8_t* bridge_template, size_t size,
                                    uint8_t out[kRecentsWhiteBackingBridgeSize]) {
    if (!bridge_template || !out || size != kRecentsWhiteBackingBridgeSize) return false;
    if (!profile.patch || profile.patch > UINTPTR_MAX - 16 ||
        !profile.recents_return || !profile.init_async ||
        (profile.patch & 3u) || (profile.recents_return & 3u) || (profile.init_async & 3u)) {
        return false;
    }
    if (profile.white_backing_slot >= 0 || profile.white_backing_slot < -256 ||
        (profile.white_backing_slot & 7) != 0) {
        return false;
    }
    if (!IsSafeLastArgStur(profile.expected[0]) ||
        !IsAddX0X27Lsl12(profile.expected[1]) ||
        !IsLdrX0X0Uimm(profile.expected[2]) ||
        !IsBl(profile.expected[3])) {
        return false;
    }

    uint32_t words[kRecentsWhiteBackingBridgeSize / 4];
    memcpy(words, bridge_template, kRecentsWhiteBackingBridgeSize);
    if (words[0] != kBtiJc ||
        words[1] != kNop ||
        words[2] != kLdrX16Fp8 ||
        words[3] != kLdrX17Lit2c ||
        words[4] != kCmpX16X17 ||
        words[5] != kBnePlus0c ||
        words[6] != kAddX16X22_30 ||
        words[7] != kNop ||
        words[8] != kNop ||
        words[9] != kNop ||
        words[10] != kLdrX30Lit18 ||
        words[11] != kLdrX16Lit1c ||
        words[12] != kBrX16 ||
        words[13] != kNop ||
        words[14] != 0u || words[15] != 0u ||
        words[16] != 0u || words[17] != 0u ||
        words[18] != 0u || words[19] != 0u) {
        return false;
    }

    const uint32_t wb_imm9 = static_cast<uint32_t>(profile.white_backing_slot) & 0x1ffu;
    const uint32_t stur_x16_wb = 0xf80003b0u | (wb_imm9 << 12);

    words[1] = profile.expected[0];
    words[7] = stur_x16_wb;
    words[8] = profile.expected[1];
    words[9] = profile.expected[2];

    const uint64_t recents_ret = static_cast<uint64_t>(profile.recents_return);
    const uint64_t resume = static_cast<uint64_t>(profile.patch + 16);
    const uint64_t init_async = static_cast<uint64_t>(profile.init_async);
    memcpy(out, words, kRecentsWhiteBackingBridgeSize);
    memcpy(out + 0x38, &recents_ret, 8);
    memcpy(out + 0x40, &resume, 8);
    memcpy(out + 0x48, &init_async, 8);
    return true;
}

bool BuildRecentsWhiteBackingDetour(uintptr_t bridge, uint32_t out[4]) {
    if (!out || !bridge || (bridge & 3u)) return false;
    const uint64_t address = static_cast<uint64_t>(bridge);
    out[0] = kLdrX16Lit8;
    out[1] = kBrX16;
    out[2] = static_cast<uint32_t>(address);
    out[3] = static_cast<uint32_t>(address >> 32);
    return true;
}
