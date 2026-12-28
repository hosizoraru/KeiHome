// SPDX-License-Identifier: Apache-2.0
#include "arm64_dart_entry_index.h"
#include "arm64_exact_patch.h"
#include "recents_white_backing_profile.h"

#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vector>

namespace {

constexpr uint32_t kStpFpLr = 0xa9bf79fdu;
constexpr uint32_t kMovFpSp = 0xaa0f03fdu;
constexpr uint32_t kNop = 0xd503201fu;
constexpr uint32_t kMovX1X0 = 0xaa0003e1u;

uint32_t EncodeBl(size_t from, size_t to) {
    const int64_t diff = static_cast<int64_t>(to) - static_cast<int64_t>(from);
    assert((diff & 3) == 0);
    return 0x94000000u | (static_cast<uint32_t>(diff / 4) & 0x03ffffffu);
}

uint32_t EncodeB(size_t from, size_t to) {
    const int64_t diff = static_cast<int64_t>(to) - static_cast<int64_t>(from);
    assert((diff & 3) == 0);
    return 0x14000000u | (static_cast<uint32_t>(diff / 4) & 0x03ffffffu);
}

uint32_t EncodeBne(size_t from, size_t to) {
    const int64_t diff = static_cast<int64_t>(to) - static_cast<int64_t>(from);
    assert((diff & 3) == 0);
    return 0x54000001u | ((static_cast<uint32_t>(diff / 4) & 0x7ffffu) << 5);
}

int32_t DecodeSimm9(uint32_t word) {
    const int32_t raw = static_cast<int32_t>((word >> 12) & 0x1ffu);
    return (raw & 0x100) ? (raw - 512) : raw;
}

uint32_t EncodeAddX22_20(uint32_t rd) { return 0x910082c0u | (rd & 0x1fu); }
uint32_t EncodeSturFp(uint32_t rt, int32_t simm9) {
    return 0xf80003a0u | ((static_cast<uint32_t>(simm9) & 0x1ffu) << 12) | (rt & 0x1fu);
}
uint32_t EncodeLdurFp(uint32_t rt, int32_t simm9) {
    return 0xf84003a0u | ((static_cast<uint32_t>(simm9) & 0x1ffu) << 12) | (rt & 0x1fu);
}
uint32_t EncodeAddX0X27(uint32_t pages) { return 0x91400360u | ((pages & 0xfffu) << 10); }
uint32_t EncodeLdrX0X0(uint32_t off) { return 0xf9400000u | (((off / 8u) & 0xfffu) << 10); }
uint32_t EncodeLdrX4X27(uint32_t off) { return 0xf9400364u | (((off / 8u) & 0xfffu) << 10); }

// Exact expected bytes of kh_recents_white_backing_template assembled from .S.
const uint32_t kBridgeTemplateWords[20] = {
    0xd50324dfu, // hint #38
    0xd503201fu, // nop [1]
    0xf94007b0u, // ldr x16, [x29, #8]
    0x58000171u, // ldr x17, .+0x2c
    0xeb11021fu, // cmp x16, x17
    0x54000061u, // b.ne .+0x0c
    0x9100c2d0u, // add x16, x22, #0x30
    0xd503201fu, // nop [7]
    0xd503201fu, // nop [8]
    0xd503201fu, // nop [9]
    0x580000deu, // ldr x30, .+0x18
    0x580000f0u, // ldr x16, .+0x1c
    0xd61f0200u, // br x16
    0xd503201fu, // nop
    0u, 0u, 0u, 0u, 0u, 0u,
};

struct SyntheticImage {
    std::vector<uint32_t> words;
    size_t apply_off = 0;
    size_t patch_off = 0;
    size_t recents_off = 0;
    size_t recents_ret_off = 0;
    size_t init_async_off = 0;
    size_t render_off = 0;
    int32_t wb_slot = -32;
    int32_t last_slot = -16;

    IconHighlightImage View(IconHighlightRange* ranges) const {
        ranges[0] = IconHighlightRange{0, 0x100, false};
        ranges[1] = IconHighlightRange{0x100, words.size() * 4, true};
        return IconHighlightImage{
            reinterpret_cast<const uint8_t*>(words.data()),
            words.size() * 4,
            ranges,
            2,
        };
    }
};

SyntheticImage BuildSynthetic(int32_t wb_slot, int32_t last_slot) {
    SyntheticImage s;
    s.wb_slot = wb_slot;
    s.last_slot = last_slot;
    s.words.assign(2048, kNop);

    // Minimal valid ELF64 AArch64 shared-object header + 2 PT_LOAD segments.
    uint8_t* bytes = reinterpret_cast<uint8_t*>(s.words.data());
    memset(bytes, 0, 0x100);
    memcpy(bytes, "\x7f" "ELF\x02\x01\x01", 7);
    const uint16_t e_type = 3, e_machine = 183, e_phentsize = 56, e_phnum = 2;
    const uint32_t e_version = 1;
    const uint64_t e_phoff = 64;
    memcpy(bytes + 16, &e_type, 2);
    memcpy(bytes + 18, &e_machine, 2);
    memcpy(bytes + 20, &e_version, 4);
    memcpy(bytes + 32, &e_phoff, 8);
    memcpy(bytes + 54, &e_phentsize, 2);
    memcpy(bytes + 56, &e_phnum, 2);
    auto write_ph = [&](size_t idx, uint32_t flags, uint64_t off, uint64_t sz) {
        uint8_t* p = bytes + 64 + idx * 56;
        const uint32_t p_type = 1;
        memcpy(p + 0, &p_type, 4);
        memcpy(p + 4, &flags, 4);
        memcpy(p + 8, &off, 8);
        memcpy(p + 16, &off, 8);
        memcpy(p + 32, &sz, 8);
        memcpy(p + 40, &sz, 8);
    };
    write_ph(0, 4u, 0, 0x100);
    write_ph(1, 5u, 0x100, s.words.size() * 4 - 0x100);

    // Helper stubs inside executable segment [0x100..).
    s.init_async_off = 0x120;
    s.render_off = 0x140;
    const size_t raw_load_off = 0x160;
    const size_t await_off = 0x180;
    const size_t clone_off = 0x1a0;
    const size_t dispose_off = 0x1c0;

    // 1. IconComposer.applyStyle (200 words at 0x200).
    s.apply_off = 0x200;
    auto put = [&](size_t off, uint32_t w) { s.words[off / 4] = w; };
    put(s.apply_off + 0, kStpFpLr);
    put(s.apply_off + 4, kMovFpSp);
    // Unique add x5, x22, #0x20; stur x5, [x29, #wb_slot]
    put(s.apply_off + 0x40, EncodeAddX22_20(5));
    put(s.apply_off + 0x44, EncodeSturFp(5, wb_slot));
    // Patch window ending at first BL (_initAsync) at +0x100.
    s.patch_off = s.apply_off + 0xf4;
    put(s.patch_off + 0, EncodeSturFp(2, last_slot));
    put(s.patch_off + 4, EncodeAddX0X27(0x17));
    put(s.patch_off + 8, EncodeLdrX0X0(0x2b0));
    put(s.patch_off + 12, EncodeBl(s.patch_off + 12, s.init_async_off));
    // renderWithPathMask dispatch loading wb_slot into x3.
    put(s.apply_off + 0x200, EncodeLdurFp(1, -48));
    put(s.apply_off + 0x204, EncodeLdurFp(2, -24));
    put(s.apply_off + 0x208, EncodeLdurFp(3, wb_slot));
    put(s.apply_off + 0x20c, EncodeBl(s.apply_off + 0x20c, s.render_off));
    // 3 consecutive calls to ThemeIconLoader.getRawIconData.
    put(s.apply_off + 0x220, EncodeBl(s.apply_off + 0x220, raw_load_off));
    put(s.apply_off + 0x230, EncodeBl(s.apply_off + 0x230, raw_load_off));
    put(s.apply_off + 0x240, EncodeBl(s.apply_off + 0x240, raw_load_off));

    // Delimit applyStyle with next function start (size = 200 words = 0x320).
    const size_t after_apply = s.apply_off + 200 * 4;
    put(after_apply + 0, kStpFpLr);
    put(after_apply + 4, kMovFpSp);

    // 2. RecentsTaskLoader._getAndUpdateTaskIcon (200 words at 0x600).
    s.recents_off = 0x600;
    put(s.recents_off + 0, kStpFpLr);
    put(s.recents_off + 4, kMovFpSp);
    // Cache hit path calls Image.clone once before applyStyle.
    put(s.recents_off + 0x80, EncodeBl(s.recents_off + 0x80, clone_off));
    // Call IconComposer.applyStyle with 0 named args + await.
    const size_t call_off = s.recents_off + 0x140;
    put(call_off - 4, EncodeLdrX4X27(0x408));
    put(call_off, EncodeBl(call_off, s.apply_off));
    put(call_off + 4, kMovX1X0);
    put(call_off + 8, EncodeSturFp(1, -184));
    put(call_off + 12, EncodeBl(call_off + 12, await_off));
    s.recents_ret_off = call_off + 4;
    // Post-call disposes twice and clones once.
    put(s.recents_off + 0x1a0, EncodeBl(s.recents_off + 0x1a0, dispose_off));
    put(s.recents_off + 0x1e0, EncodeBl(s.recents_off + 0x1e0, dispose_off));
    put(s.recents_off + 0x220, EncodeBl(s.recents_off + 0x220, clone_off));
    const size_t after_recents = s.recents_off + 200 * 4;
    put(after_recents + 0, kStpFpLr);
    put(after_recents + 4, kMovFpSp);

    return s;
}

// Simulate the 80-byte bridge semantics for a given caller LR and initial frame slots.
struct BridgeSimResult {
    uint64_t last_slot_val;
    uint64_t wb_slot_val;
    uint64_t resume_lr;
    uint64_t jumped_target;
    uint32_t add_word;
    uint32_t ldr_word;
};

BridgeSimResult SimulateBuiltBridge(const uint8_t bridge[kRecentsWhiteBackingBridgeSize],
                                    uint64_t caller_lr, uint64_t x2_val,
                                    uint64_t initial_wb_val, uint64_t x22_null,
                                    int32_t last_slot, int32_t wb_slot) {
    uint32_t w[20];
    memcpy(w, bridge, kRecentsWhiteBackingBridgeSize);
    uint64_t recents_ret = 0, resume = 0, init_async = 0;
    memcpy(&recents_ret, bridge + 0x38, 8);
    memcpy(&resume, bridge + 0x40, 8);
    memcpy(&init_async, bridge + 0x48, 8);

    // Verify invariants of the built bridge words.
    assert(w[0] == 0xd50324dfu);
    assert((w[1] & 0xffe00fe0u) == 0xf80003a0u);
    assert(DecodeSimm9(w[1]) == last_slot);
    assert(w[2] == 0xf94007b0u);
    assert(w[3] == 0x58000171u);
    assert(w[4] == 0xeb11021fu);
    assert(w[5] == 0x54000061u);
    assert(w[6] == 0x9100c2d0u);
    assert((w[7] & 0xffe00fffu) == 0xf80003b0u);
    assert(DecodeSimm9(w[7]) == wb_slot);
    assert(w[10] == 0x580000deu);
    assert(w[11] == 0x580000f0u);
    assert(w[12] == 0xd61f0200u);

    uint64_t slot_last = x2_val;
    uint64_t slot_wb = (wb_slot == last_slot) ? x2_val : initial_wb_val;
    if (caller_lr == recents_ret) {
        slot_wb = x22_null + 0x30u;
        if (wb_slot == last_slot) slot_last = slot_wb;
    }
    return BridgeSimResult{slot_last, slot_wb, resume, init_async, w[8], w[9]};
}

void TestSyntheticPositiveAndSimulation() {
    for (int32_t wb_slot : {-32, -24, -16, -208}) {
        SyntheticImage syn = BuildSynthetic(wb_slot, -16);
        IconHighlightRange ranges[2]{};
        IconHighlightImage image = syn.View(ranges);
        Arm64DartEntryIndex idx(image);

        RecentsWhiteBackingProfile profile{};
        const char* why = nullptr;
        assert(ResolveRecentsWhiteBacking(image, &profile, &why, &idx));
        const uintptr_t base = reinterpret_cast<uintptr_t>(image.base);
        assert(profile.apply_style == base + syn.apply_off);
        assert(profile.patch == base + syn.patch_off);
        assert(profile.recents_entry == base + syn.recents_off);
        assert(profile.recents_return == base + syn.recents_ret_off);
        assert(profile.init_async == base + syn.init_async_off);
        assert(profile.render_with_path_mask == base + syn.render_off);
        assert(profile.white_backing_slot == wb_slot);
        assert(VerifyRecentsWhiteBackingTarget(image, profile));

        uint8_t built[kRecentsWhiteBackingBridgeSize]{};
        assert(BuildRecentsWhiteBackingBridge(
            profile, reinterpret_cast<const uint8_t*>(kBridgeTemplateWords),
            sizeof(kBridgeTemplateWords), built));

        const uint64_t dart_null = 0x7000000000ull;
        const uint64_t dart_true = dart_null + 0x20u;
        const uint64_t dart_false = dart_null + 0x30u;

        // Caller IS RecentsTaskLoader._getAndUpdateTaskIcon -> whiteBacking forced false.
        BridgeSimResult r1 = SimulateBuiltBridge(
            built, profile.recents_return, dart_true, dart_true, dart_null, -16, wb_slot);
        assert(r1.wb_slot_val == dart_false);
        if (wb_slot != -16) assert(r1.last_slot_val == dart_true);
        assert(r1.resume_lr == profile.patch + 16);
        assert(r1.jumped_target == profile.init_async);

        // Caller is Desktop ThemeIconSource -> whiteBacking untouched (true).
        BridgeSimResult r2 = SimulateBuiltBridge(
            built, profile.recents_return + 0x1234, dart_true, dart_true, dart_null, -16, wb_slot);
        assert(r2.wb_slot_val == dart_true);
        assert(r2.last_slot_val == dart_true);
        assert(r2.resume_lr == profile.patch + 16);
        assert(r2.jumped_target == profile.init_async);
    }
}

void TestSyntheticRejections() {
    // 1. Internal branch targeting patch + 8 must be rejected.
    {
        SyntheticImage syn = BuildSynthetic(-32, -16);
        syn.words[(syn.apply_off + 0x30) / 4] = EncodeB(syn.apply_off + 0x30, syn.patch_off + 8);
        IconHighlightRange ranges[2]{};
        RecentsWhiteBackingProfile profile{};
        const char* why = nullptr;
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile, &why));
        assert(profile.apply_style == 0);
    }

    // 2. Duplicate RecentsTaskLoader match must be rejected as ambiguous.
    {
        SyntheticImage syn = BuildSynthetic(-32, -16);
        syn.words.resize(4096, kNop);
        uint8_t* bytes = reinterpret_cast<uint8_t*>(syn.words.data());
        const uint64_t new_filesz = syn.words.size() * 4 - 0x100;
        memcpy(bytes + 64 + 56 + 32, &new_filesz, 8);
        memcpy(bytes + 64 + 56 + 40, &new_filesz, 8);
        // Clone Recents function at 0x1000 (adjusting relative BLs).
        const size_t dup = 0x1000;
        syn.words[dup / 4 + 0] = kStpFpLr;
        syn.words[dup / 4 + 1] = kMovFpSp;
        syn.words[(dup + 0x80) / 4] = EncodeBl(dup + 0x80, 0x1a0);
        syn.words[(dup + 0x13c) / 4] = EncodeLdrX4X27(0x408);
        syn.words[(dup + 0x140) / 4] = EncodeBl(dup + 0x140, syn.apply_off);
        syn.words[(dup + 0x144) / 4] = kMovX1X0;
        syn.words[(dup + 0x148) / 4] = EncodeSturFp(1, -184);
        syn.words[(dup + 0x14c) / 4] = EncodeBl(dup + 0x14c, 0x180);
        syn.words[(dup + 0x1a0) / 4] = EncodeBl(dup + 0x1a0, 0x1c0);
        syn.words[(dup + 0x1e0) / 4] = EncodeBl(dup + 0x1e0, 0x1c0);
        syn.words[(dup + 0x220) / 4] = EncodeBl(dup + 0x220, 0x1a0);
        syn.words[(dup + 200 * 4) / 4] = kStpFpLr;
        syn.words[(dup + 200 * 4) / 4 + 1] = kMovFpSp;
        IconHighlightRange ranges[2]{};
        RecentsWhiteBackingProfile profile{};
        const char* why = nullptr;
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile, &why));
        assert(why != nullptr && strstr(why, "ambiguous") != nullptr);
    }

    // 3. PatchArm64Tail16 transaction verification & rejection on RecentsWhiteBacking kind.
    {
        uint32_t target[4] = {
            EncodeSturFp(2, -16),
            EncodeAddX0X27(0x17),
            EncodeLdrX0X0(0x2b0),
            EncodeBl(0x100, 0x40),
        };
        uint32_t replacement[4]{};
        assert(BuildRecentsWhiteBackingDetour(0x7000123400ull, replacement));
        struct FakeOps { int prot = 5; bool fail_restore = false; int protect_calls = 0; } st;
        Arm64ExactPatchOps ops{
            &st, 4096,
            [](void* ctx, uintptr_t) { return static_cast<FakeOps*>(ctx)->prot; },
            [](void*, uintptr_t) { return true; },
            [](void* ctx, uintptr_t, size_t, int p) {
                auto* s = static_cast<FakeOps*>(ctx);
                s->protect_calls++;
                if (s->fail_restore && s->protect_calls == 2) return false;
                s->prot = p;
                return true;
            },
            [](void*, void*, size_t) {},
        };
        uint32_t expected[4];
        memcpy(expected, target, 16);
        assert(PatchArm64Tail16(target, expected, replacement, true, ops,
                                Arm64ExactPatchKind::RecentsWhiteBacking));
        assert(memcmp(target, replacement, 16) == 0);
        assert(st.prot == 5);

        // Fresh image == false must reject.
        memcpy(target, expected, 16);
        assert(!PatchArm64Tail16(target, expected, replacement, false, ops,
                                 Arm64ExactPatchKind::RecentsWhiteBacking));
        assert(memcmp(target, expected, 16) == 0);

        // Restore failure rolls back bytes cleanly.
        st.fail_restore = true;
        st.protect_calls = 0;
        assert(!PatchArm64Tail16(target, expected, replacement, true, ops,
                                 Arm64ExactPatchKind::RecentsWhiteBacking));
        assert(memcmp(target, expected, 16) == 0);

        // Positive/LR slot in expected[0] (`stur x2, [x29, #8]`) must be rejected.
        uint32_t bad_lr_target[4] = {
            EncodeSturFp(2, 8),
            expected[1],
            expected[2],
            expected[3],
        };
        uint32_t bad_lr_expected[4];
        memcpy(bad_lr_expected, bad_lr_target, 16);
        st.fail_restore = false;
        assert(!PatchArm64Tail16(bad_lr_target, bad_lr_expected, replacement, true, ops,
                                 Arm64ExactPatchKind::RecentsWhiteBacking));
    }

    // 4. Unaligned executable range end (r.end % 4 != 0) must not over-read (ASan check).
    {
        SyntheticImage syn = BuildSynthetic(-32, -16);
        const size_t unaligned_end = syn.words.size() * 4 - 1;
        uint8_t* bytes = reinterpret_cast<uint8_t*>(syn.words.data());
        const uint64_t unaligned_sz = unaligned_end - 0x100;
        memcpy(bytes + 64 + 56 + 32, &unaligned_sz, 8);
        memcpy(bytes + 64 + 56 + 40, &unaligned_sz, 8);
        IconHighlightRange ranges[2] = {{0, 0x100, false}, {0x100, unaligned_end, true}};
        IconHighlightImage img{bytes, unaligned_end, ranges, 2};
        RecentsWhiteBackingProfile profile{};
        assert(ResolveRecentsWhiteBacking(img, &profile));
        assert(VerifyRecentsWhiteBackingTarget(img, profile));
    }

    // 5. Mutated applyStyle/recents prologue must fail VerifyRecentsWhiteBackingTarget.
    {
        SyntheticImage syn = BuildSynthetic(-32, -16);
        IconHighlightRange ranges[2]{};
        IconHighlightImage img = syn.View(ranges);
        RecentsWhiteBackingProfile profile{};
        assert(ResolveRecentsWhiteBacking(img, &profile));
        syn.words[syn.apply_off / 4] = kNop;
        assert(!VerifyRecentsWhiteBackingTarget(img, profile));
    }

    // 6. Early BL in [start + 8, start + 20*4), B.cond into patch+4, and patch overflow.
    {
        SyntheticImage syn = BuildSynthetic(-32, -16);
        syn.words[(syn.apply_off + 12) / 4] = EncodeBl(syn.apply_off + 12, syn.init_async_off);
        IconHighlightRange ranges[2]{};
        RecentsWhiteBackingProfile profile{};
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile));
    }
    {
        SyntheticImage syn = BuildSynthetic(-32, -16);
        syn.words[(syn.apply_off + 0x30) / 4] = EncodeBne(syn.apply_off + 0x30, syn.patch_off + 4);
        IconHighlightRange ranges[2]{};
        RecentsWhiteBackingProfile profile{};
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile));
    }
    {
        SyntheticImage syn = BuildSynthetic(-16, -16);
        // Place `add x2, x22, #0x20` immediately before `patch` (exact 0311/7722/Pad boundary).
        syn.words[(syn.apply_off + 0x40) / 4] = kNop;
        syn.words[(syn.apply_off + 0x44) / 4] = kNop;
        syn.words[(syn.patch_off - 4) / 4] = EncodeAddX22_20(2);
        IconHighlightRange ranges[2]{};
        RecentsWhiteBackingProfile profile{};
        assert(ResolveRecentsWhiteBacking(syn.View(ranges), &profile));
        assert(profile.white_backing_slot == -16);
        // Overflow guard on profile.patch + 16.
        profile.patch = UINTPTR_MAX - 3;
        uint8_t built[kRecentsWhiteBackingBridgeSize]{};
        assert(!BuildRecentsWhiteBackingBridge(
            profile, reinterpret_cast<const uint8_t*>(kBridgeTemplateWords),
            sizeof(kBridgeTemplateWords), built));
    }

    // 7. Home 1052 first-named-param layout: 1 intervening `movz x2, #0` between
    //    `add x3, x22, #0x20` and `stur x3, [x29, #-0x28]`, plus negative gap tests.
    {
        SyntheticImage syn = BuildSynthetic(-40, -16);
        syn.words[(syn.apply_off + 0x40) / 4] = EncodeAddX22_20(3);
        syn.words[(syn.apply_off + 0x44) / 4] = 0xd2800002u; // movz x2, #0
        syn.words[(syn.apply_off + 0x48) / 4] = EncodeSturFp(3, -40);
        IconHighlightRange ranges[2]{};
        IconHighlightImage img = syn.View(ranges);
        RecentsWhiteBackingProfile profile{};
        assert(ResolveRecentsWhiteBacking(img, &profile));
        assert(VerifyRecentsWhiteBackingTarget(img, profile));
        assert(profile.white_backing_slot == -40);
        uint8_t built[kRecentsWhiteBackingBridgeSize]{};
        assert(BuildRecentsWhiteBackingBridge(
            profile, reinterpret_cast<const uint8_t*>(kBridgeTemplateWords),
            sizeof(kBridgeTemplateWords), built));
        constexpr uint64_t kNull = 0x7700000000ull;
        const auto sim = SimulateBuiltBridge(
            built, profile.recents_return, kNull, kNull + 0x20u, kNull, -16, -40);
        assert(sim.wb_slot_val == kNull + 0x30u && sim.last_slot_val == kNull);

        // Intervening `movz x29, #0` (clobbers FP) must be rejected.
        syn.words[(syn.apply_off + 0x44) / 4] = 0xd280001du;
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile));
        // Intervening `movz x3, #0` (clobbers xD) must be rejected.
        syn.words[(syn.apply_off + 0x44) / 4] = 0xd2800003u;
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile));
        // Intervening branch must be rejected.
        syn.words[(syn.apply_off + 0x44) / 4] = EncodeBne(syn.apply_off + 0x44, syn.apply_off + 0x60);
        assert(!ResolveRecentsWhiteBacking(syn.View(ranges), &profile));
    }
}

void TestRealElfIfProvided(const char* lib_path, uint64_t gt_apply, uint64_t gt_recents,
                           uint64_t gt_render) {
    FILE* f = fopen(lib_path, "rb");
    assert(f != nullptr);
    fseek(f, 0, SEEK_END);
    const long sz = ftell(f);
    fseek(f, 0, SEEK_SET);
    assert(sz > 64);
    std::vector<uint8_t> buf(static_cast<size_t>(sz));
    assert(fread(buf.data(), 1, buf.size(), f) == buf.size());
    fclose(f);

    // Parse ELF64 PT_LOAD headers to construct an image laid out by vaddr.
    uint64_t e_phoff = 0;
    uint16_t e_phentsize = 0, e_phnum = 0;
    memcpy(&e_phoff, buf.data() + 32, 8);
    memcpy(&e_phentsize, buf.data() + 54, 2);
    memcpy(&e_phnum, buf.data() + 56, 2);
    size_t max_va = 0;
    std::vector<IconHighlightRange> ranges;
    for (uint16_t i = 0; i < e_phnum; ++i) {
        const uint8_t* ph = buf.data() + e_phoff + i * e_phentsize;
        uint32_t p_type = 0, p_flags = 0;
        uint64_t p_offset = 0, p_vaddr = 0, p_filesz = 0, p_memsz = 0;
        memcpy(&p_type, ph + 0, 4);
        memcpy(&p_flags, ph + 4, 4);
        memcpy(&p_offset, ph + 8, 8);
        memcpy(&p_vaddr, ph + 16, 8);
        memcpy(&p_filesz, ph + 32, 8);
        memcpy(&p_memsz, ph + 40, 8);
        if (p_type != 1 || p_memsz == 0 || (p_flags & 4u) == 0) continue;
        if (p_vaddr + p_memsz > max_va) max_va = static_cast<size_t>(p_vaddr + p_memsz);
        ranges.push_back(IconHighlightRange{
            static_cast<size_t>(p_vaddr),
            static_cast<size_t>(p_vaddr + p_memsz),
            (p_flags & 1u) != 0,
        });
    }
    std::vector<uint8_t> mapped(max_va, 0);
    for (uint16_t i = 0; i < e_phnum; ++i) {
        const uint8_t* ph = buf.data() + e_phoff + i * e_phentsize;
        uint32_t p_type = 0;
        uint64_t p_offset = 0, p_vaddr = 0, p_filesz = 0;
        memcpy(&p_type, ph + 0, 4);
        memcpy(&p_offset, ph + 8, 8);
        memcpy(&p_vaddr, ph + 16, 8);
        memcpy(&p_filesz, ph + 32, 8);
        if (p_type == 1 && p_filesz > 0) {
            memcpy(mapped.data() + p_vaddr, buf.data() + p_offset, static_cast<size_t>(p_filesz));
        }
    }

    IconHighlightImage image{mapped.data(), mapped.size(), ranges.data(), ranges.size()};
    Arm64DartEntryIndex index(image);
    RecentsWhiteBackingProfile profile{};
    const char* why = nullptr;
    if (!ResolveRecentsWhiteBacking(image, &profile, &why, &index)) {
        fprintf(stderr, "FAIL %s: %s\n", lib_path, why ? why : "unknown");
        abort();
    }
    const uintptr_t base = reinterpret_cast<uintptr_t>(mapped.data());
    assert(profile.apply_style - base == gt_apply);
    assert(profile.recents_entry - base == gt_recents);
    assert(profile.render_with_path_mask - base == gt_render);
    assert(VerifyRecentsWhiteBackingTarget(image, profile));

    uint8_t built[kRecentsWhiteBackingBridgeSize]{};
    assert(BuildRecentsWhiteBackingBridge(
        profile, reinterpret_cast<const uint8_t*>(kBridgeTemplateWords),
        sizeof(kBridgeTemplateWords), built));

    const int32_t last_slot = DecodeSimm9(profile.expected[0]);
    const uint64_t dart_null = 0x7000000000ull;
    const BridgeSimResult r_recents = SimulateBuiltBridge(
        built, profile.recents_return, dart_null + 0x20u, dart_null + 0x20u,
        dart_null, last_slot, profile.white_backing_slot);
    assert(r_recents.wb_slot_val == dart_null + 0x30u);

    const BridgeSimResult r_other = SimulateBuiltBridge(
        built, profile.recents_return + 0x200, dart_null + 0x20u, dart_null + 0x20u,
        dart_null, last_slot, profile.white_backing_slot);
    assert(r_other.wb_slot_val == dart_null + 0x20u);

    printf("PASS %s: apply=0x%zx patch=0x%zx wb=%d recents_ret=0x%zx\n",
           lib_path, size_t(profile.apply_style - base), size_t(profile.patch - base),
           profile.white_backing_slot, size_t(profile.recents_return - base));
}

} // namespace

int main(int argc, char** argv) {
    TestSyntheticPositiveAndSimulation();
    TestSyntheticRejections();
    if (argc == 5) {
        TestRealElfIfProvided(
            argv[1],
            strtoull(argv[2], nullptr, 0),
            strtoull(argv[3], nullptr, 0),
            strtoull(argv[4], nullptr, 0));
    }
    printf("recents_white_backing_test OK\n");
    return 0;
}
