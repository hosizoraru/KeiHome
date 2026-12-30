// SPDX-License-Identifier: Apache-2.0
#include "pad_dock.h"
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

size_t DecodeTbz14(const IconHighlightImage& im, size_t at, uint32_t expected_op,
                   uint32_t expected_reg, uint32_t expected_bit) {
    const uint32_t w = Word(im, at);
    if ((w & 0xfff8001fu) != (expected_op | (expected_bit << 19u) | expected_reg)) return 0u;
    return kh::arm64::DecodeRelative(im, at, 14u, 5u);
}

bool IsLdurW(uint32_t word, uint32_t rn, uint32_t rt) {
    return (word & 0xffe00fffu) == (0xb8400000u | (rn << 5u) | rt);
}

bool ValidBoolField(int32_t off) {
    return off > 0 && (off & 3) == 3;
}

int32_t LdrUimm64Off(uint32_t word, uint32_t rn, uint32_t rt) {
    if ((word & 0xffc003ffu) != (0xf9400000u | (rn << 5u) | rt)) return -1;
    return static_cast<int32_t>(((word >> 10u) & 0xfffu) * 8u);
}

size_t FindPrologueBefore(const IconHighlightImage& im, size_t from, size_t min_va, size_t max_back) {
    const size_t floor_va = (from > min_va + max_back) ? (from - max_back) : min_va;
    for (size_t va = from; va >= floor_va; va -= 4u) {
        if (Word(im, va) == kPrologue0 && Word(im, va + 4u) == kPrologue1) return va;
        if (va < floor_va + 4u) break;
    }
    return 0u;
}

bool BodyCallsTarget(const IconHighlightImage& im, size_t fn, size_t start_off, size_t max_off,
                     size_t target) {
    for (size_t d = start_off; d + 8u <= max_off; d += 4u) {
        if (Word(im, fn + d) == kPrologue0 && Word(im, fn + d + 4u) == kPrologue1) return false;
        if (Call(im, fn + d) == target) return true;
    }
    return false;
}

// Object.hashAll immediately follows _checkIfTasksChanged in both Dart layouts.
bool MatchesTasksHash(const IconHighlightImage& im, size_t va, uint32_t w8) {
    const bool x2 = w8 == 0xd100c1efu;
    if (!x2 && w8 != 0xd100a1efu) return false;
    const size_t hash = va + (x2 ? 0x1b0u : 0x110u);
    const size_t smi = va + (x2 ? 0x80u : 0x7cu);
    return Call(im, va + 0x68u) == hash && Word(im, hash) == kPrologue0 &&
           Word(im, hash + 4u) == kPrologue1 &&
           Word(im, va + 0x6cu) == (x2 ? 0xaa0003e2u : 0xaa0003e3u) &&
           Word(im, va + 0x70u) == (x2 ? 0xf85f83a3u : 0xf85f83a2u) &&
           Word(im, va + 0x74u) == (x2 ? 0xb842f064u : 0xb842f044u) &&
           Word(im, va + 0x78u) == 0x8b1c8084u &&
           (!x2 || Word(im, va + 0x7cu) == 0xf81e83a4u) &&
           Word(im, smi) == (x2 ? 0x937f7840u : 0x937f7860u) &&
           Word(im, smi + 4u) == (x2 ? 0xeb80045fu : 0xeb80047fu) &&
           Word(im, smi + 8u) == 0x54000060u;
}

PadDockRecentMaxSites ResolveRecent(const Arm64DartEntryIndex& index, const char** why,
                                    size_t& spacing_fn, size_t& hs_is_pad_fn) {
    if (why) *why = nullptr;
    const IconHighlightImage& im = index;
    if (!ValidateArm64DartImage(im)) {
        Fail(why, "invalid Dart image");
        return {};
    }

    // 1. Anchor: HotSeatsConstants2.itemSpacing (exact 0x30-byte getter returning 16.0 / 8.0).
    size_t spacing_hits = 0u;
    index.VisitEntries([&](size_t va, uint32_t w8) {
        if ((w8 & 0xfc000000u) == 0x94000000u &&
            Word(im, va + 0x0cu) == 0x372000a0u &&
            Word(im, va + 0x10u) == 0x1e661000u &&  // fmov d0, #16.0
            Word(im, va + 0x14u) == 0xaa1d03efu &&
            Word(im, va + 0x18u) == 0xa8c179fdu &&
            Word(im, va + 0x1cu) == kRet &&
            Word(im, va + 0x20u) == 0x1e641000u &&  // fmov d0, #8.0
            Word(im, va + 0x24u) == 0xaa1d03efu &&
            Word(im, va + 0x28u) == 0xa8c179fdu &&
            Word(im, va + 0x2cu) == kRet &&
            Call(im, va + 0x08u) != 0u) {
            spacing_fn = va;
            ++spacing_hits;
        }
        return true;
    });
    if (spacing_hits != 1u) {
        Fail(why, spacing_hits ? "ambiguous HotSeatsConstants2.itemSpacing"
                               : "missing HotSeatsConstants2.itemSpacing");
        return {};
    }

    // 2. HotSeatsConstants2.isPadModeDisplay (0x90) via itemSpacing + 0x08.
    hs_is_pad_fn = Call(im, spacing_fn + 0x08u);
    if (Word(im, hs_is_pad_fn) != kPrologue0 ||
        Word(im, hs_is_pad_fn + 0x04u) != kPrologue1 ||
        Word(im, hs_is_pad_fn + 0x14u) != 0x6b10001fu ||
        Word(im, hs_is_pad_fn + 0x18u) != 0x54000281u ||
        Word(im, hs_is_pad_fn + 0x4cu) != 0x910082d0u ||
        Word(im, hs_is_pad_fn + 0x50u) != 0x9100c2d1u ||
        Word(im, hs_is_pad_fn + 0x54u) != 0x9a910201u ||
        Word(im, hs_is_pad_fn + 0x64u) != kRet ||
        Word(im, hs_is_pad_fn + 0x74u) != 0x910082d0u ||
        Word(im, hs_is_pad_fn + 0x7cu) != 0x9a910201u ||
        Word(im, hs_is_pad_fn + 0x8cu) != kRet) {
        Fail(why, "HotSeatsConstants2.isPadModeDisplay contract mismatch");
        return {};
    }
    size_t rec_max_site = 0u, rec_max_hits = 0u;
    size_t tasks_site = 0u, tasks_hits = 0u;
    index.VisitEntries([&](size_t va, uint32_t w8) {
        if (MatchesTasksHash(im, va, w8)) {
            tasks_site = va + 0x6cu;
            ++tasks_hits;
        }
        // 4. HotSeatsConstants2.recommendMaxCount (+0x24 on 0330..1036, +0x28 on 7722..0311).
        if ((w8 & 0xfc000000u) == 0x94000000u || w8 == 0xd10021efu) {
            const size_t base_off = (w8 == 0xd10021efu) ? 0x0cu : 0x08u;
            if (Call(im, va + base_off) != 0u &&
                Word(im, va + base_off + 0x04u) == 0x372000a0u &&
                Word(im, va + base_off + 0x08u) == 0xd2800140u &&  // mov x0, #10
                Word(im, va + base_off + 0x14u) == kRet &&
                Call(im, va + base_off + 0x18u) == hs_is_pad_fn &&
                Word(im, va + base_off + 0x1cu) == 0x362000a0u &&  // tbz w0, #4, +0x14
                Word(im, va + base_off + 0x20u) == 0xd2800000u &&  // mov x0, #0
                Word(im, va + base_off + 0x2cu) == kRet &&
                Call(im, va + base_off + 0x30u) != 0u &&
                Word(im, va + base_off + 0x34u) == 0x362000a0u &&
                Word(im, va + base_off + 0x38u) == 0xd2800060u) {  // mov x0, #3
                rec_max_site = va + base_off + 0x1cu;
                ++rec_max_hits;
            }
        }

        return true;
    });
    if (rec_max_hits != 1u) {
        Fail(why, rec_max_hits ? "ambiguous HotSeatsConstants2.recommendMaxCount"
                               : "missing HotSeatsConstants2.recommendMaxCount");
        return {};
    }
    if (tasks_hits != 1u) return {rec_max_site};
    return {rec_max_site, tasks_site, Word(im, tasks_site)};
}

// Re-encode a verified Dart field access as ldur w16, [x16, #field].
uint32_t TriggerField(uint32_t access) {
    return 0xb8400210u | (access & 0x1ff000u);
}

bool ResolveTriggerSites(const IconHighlightImage& im, size_t safe, size_t skip, size_t start,
                         size_t dg, size_t rx, PadDockFloatingSites& b) {
    const size_t safe_fn = FindPrologueBefore(im, safe, 0, 0x200);
    const size_t skip_fn = FindPrologueBefore(im, skip, 0, 0x400);
    const size_t start_fn = FindPrologueBefore(im, start, 0, 0x400);
    const uint32_t slot = Word(im, dg + 0x1c);
    // Cross-check DeviceConfig against B3's own getter. Phase A's controller has a different isPad field.
    const size_t is_pad = Call(im, safe - 4);
    const uint32_t pad = Word(im, dg + 0x54);
    if (!safe_fn || !skip_fn || !start_fn || Word(im, dg + 0x18) != 0xf9403f40u ||
        LdrUimm64Off(slot, 0, 0) <= 0 || !IsLdurW(pad, 0, 1) ||
        !is_pad || Word(im, is_pad + 0x10) != slot || Word(im, is_pad + 0x48) != pad ||
        !ValidBoolField(kh::arm64::DecodeSignedImm9(pad))) return false;
    b.dc_slot_word = slot | 0x210u;

    size_t tap_call = 0, start_call = 0;
    for (size_t i = 0; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if (!r.executable) continue;
        for (size_t p = (r.begin + 3u) & ~size_t{3}; p + 4 <= r.end; p += 4) {
            const uint32_t word = kh::arm64::ReadWordUnchecked(im, p);
            if ((word & 0xfc000000u) != 0x94000000u) continue;
            const size_t target = p + kh::arm64::DecodeBranchDelta(word & 0x3ffffffu, 26);
            if (target == skip_fn) {
                if (tap_call) return false;
                tap_call = p;
            } else if (target == start_fn && Word(im, p - 8) == 0x36200080u &&
                       Word(im, p - 4) == 0xf85f83a1u && Word(im, p + 4) == 0x14000003u) {
                // Other startGestureAppMode calls do not have this guarded source dispatch.
                if (start_call) return false;
                start_call = p;
            } else if (target == safe_fn) {
                if (Word(im, p + 4) == 0xf85f83a1u && Word(im, p + 8) == 0xfc097020u) {
                    if (b.apply_density_ret) return false;
                    b.apply_density_ret = p + 4;
                }
                // isSafeArea: late tracker dimensions followed by the safe-height call.
                if (p >= 0x1c && Word(im, p - 0x1c) == 0xb8427001u &&
                    Word(im, p - 0x18) == 0x8b1c8021u && Word(im, p - 0x14) == 0xf9402370u &&
                    Word(im, p - 8) == 0xfc417020u && Word(im, p - 4) == 0xaa0003e1u) {
                    b.dims_field_word = TriggerField(Word(im, p - 0x1c));
                }
            }
        }
    }
    if (!tap_call || !start_call || !b.apply_density_ret || !b.dims_field_word) return false;
    const size_t tap_fn = FindPrologueBefore(im, tap_call, 0, 0x500);
    const size_t gesture_fn = FindPrologueBefore(im, start_call, 0, 0x900);
    if (!tap_fn || !gesture_fn) return false;
    for (size_t p = tap_fn; p < tap_call; p += 4) {
        const size_t init_fn = Call(im, p + 8);
        if (tap_call - p >= 0x28 && tap_call - p <= 0x38 &&
            Word(im, p - 8) == 0xf87e7abeu && Word(im, p - 4) == 0xd63f03c0u &&
            Word(im, p) == 0xfc407000u && Word(im, p + 4) == 0xf85f03a1u &&
            init_fn && Word(im, init_fn) == kPrologue0 && Word(im, init_fn + 8) == 0xd100c1efu &&
            Word(im, p + 12) == 0xf85f03a1u && Word(im, p + 16) == 0xf85e83a2u &&
            Call(im, p + 20)) {
            if (b.tap_down) return false;
            b.tap_down = p;
        }
        const size_t callee = Call(im, p);
        if (!callee) continue;
        if (callee == rx && Word(im, p + 4) == 0xf85f03a1u && Word(im, p + 8) == 0xb8047020u) {
            if (b.rot_field_word) return false;
            b.rot_field_word = TriggerField(Word(im, p + 8));
        }
        const uint32_t hr = Word(im, callee + 8);
        const int32_t hr_off = kh::arm64::DecodeSignedImm9(hr);
        if (Word(im, callee) == kPrologue0 && IsLdurW(hr, 1, 0) &&
            ValidBoolField(hr_off) && hr_off + 4 == kh::arm64::DecodeSignedImm9(pad) &&
            Word(im, callee + 12) == 0x8b1c8000u &&
            Word(im, callee + 16) == 0xaa0003e1u && Call(im, callee + 20) == rx &&
            Word(im, callee + 32) == kRet && Word(im, p - 4) == 0xaa0003e1u &&
            (Word(im, p - 0x44) == slot || Word(im, p - 0x28) == slot)) {
            if (b.hr_field_word) return false;
            b.hr_field_word = TriggerField(hr);
        }
    }
    for (size_t p = rx; p < rx + 0x60; p += 4) {
        if (Word(im, p) == 0xb8413020u && Word(im, p + 4) == 0x8b1c8000u &&
            Word(im, p + 8) == 0xf9402370u) b.rx_val_word = TriggerField(Word(im, p));
    }
    for (size_t p = gesture_fn; p < start_call; p += 4) {
        if (Word(im, p) == 0xb8417001u && Word(im, p - 4) == 0xf85f83a0u &&
            Word(im, p + 4) == 0x8b1c8021u && Word(im, p + 8) == 0x6b16003fu) {
            b.tracker_field_word = TriggerField(Word(im, p));
        }
    }
    const auto source_pool = [&](size_t p) -> int32_t {
        const uint32_t addw = Word(im, p);
        const int32_t lo = LdrUimm64Off(Word(im, p + 4), 2, 2);
        if ((addw & 0xffc003ffu) != 0x91400362u || lo < 0) return -1;
        return static_cast<int32_t>((((addw >> 10) & 0xfffu) << 12) | static_cast<uint32_t>(lo));
    };
    const uint32_t spill_load = Word(im, start_call + 0x10u);
    for (size_t p = start_call + 0x28u; p < start_call + 0x200u; p += 4) {
        if (Word(im, p) == kPrologue0 || Word(im, p) == kRet) break;
        const int32_t split_pool = source_pool(p + 4);
        const int32_t norm_pool = source_pool(p + 16);
        const size_t disp_fn = Call(im, p + 24);
        if (Word(im, p - 0x28u) == 0xf9403f40u && LdrUimm64Off(Word(im, p - 0x24u), 0, 0) >= 0 &&
            Word(im, p - 0x20u) == 0xf9402370u && Word(im, p - 0x1cu) == 0x6b10001fu &&
            Word(im, p - 0x18u) == 0x54000081u && Call(im, p - 0x0cu) != 0u &&
            Word(im, p - 8u) == 0xaa0003e1u &&
            (Word(im, p - 4u) == 0xf85f03a0u || Word(im, p - 4u) == 0xf85e83a0u) &&
            Word(im, p - 4u) == spill_load &&
            Word(im, p) == 0x37200080u && split_pool >= 0 && norm_pool >= 0 &&
            split_pool != norm_pool && Word(im, p + 12u) == 0x14000003u &&
            disp_fn && Word(im, disp_fn) == kPrologue0 && Word(im, disp_fn + 4u) == 0xaa0f03fdu) {
            if (b.start_gest) return false;
            b.start_gest = p;
        }
    }
    return b.tap_down && b.start_gest && b.hr_field_word && b.rot_field_word &&
           b.tracker_field_word && b.rx_val_word;
}

}  // namespace

PadDockRecentMaxSites ResolvePadDockRecentMax(const Arm64DartEntryIndex& index, const char** why) {
    size_t spacing = 0u, pad = 0u;
    return ResolveRecent(index, why, spacing, pad);
}

PadDockSites ResolvePadDock(const Arm64DartEntryIndex& index, const char** why,
                            const char** floating_why) {
    if (floating_why) *floating_why = nullptr;
    const IconHighlightImage& im = index;
    size_t spacing_fn = 0u, hs_is_pad_fn = 0u;
    const auto recent = ResolveRecent(index, why, spacing_fn, hs_is_pad_fn);
    if (!recent) return {};
    const size_t get_dev_type_fn = Call(im, hs_is_pad_fn + 0x08u);
    const size_t rx_value_fn = Call(im, hs_is_pad_fn + 0x40u);
    if (!get_dev_type_fn || !rx_value_fn) {
        Fail(why, "missing getDeviceType or RxObjectMixin.value target");
        return {};
    }

    // Single pass for DeviceConfigExtension|isPadModeDisplay
    // and HotseatLayerGetxController.to (linked by get_dev_type_fn, hs_is_pad_fn, rx_value_fn).
    size_t dc_is_pad_fn = 0u, dc_is_pad_hits = 0u;
    size_t ctrl_to_fn = 0u, ctrl_to_hits = 0u;
    size_t inst_find_fn = 0u, inst_reg_fn = 0u;
    int32_t off_is_pad = -1;

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // 3. DeviceConfigExtension|isPadModeDisplay (0x7c).
        if (w8 == 0xd10041efu &&
            Word(im, va + 0x10u) == 0x37200200u &&
            Word(im, va + 0x4cu) == kRet &&
            Call(im, va + 0x50u) == get_dev_type_fn &&
            Word(im, va + 0x60u) == 0x910082d0u &&
            Word(im, va + 0x64u) == 0x9100c2d1u &&
            Word(im, va + 0x68u) == 0x9a910201u &&
            Word(im, va + 0x78u) == kRet) {
            dc_is_pad_fn = va;
            ++dc_is_pad_hits;
        }

        // 7. HotseatLayerGetxController.to (0x190).
        if (w8 == 0xd10061efu &&
            Call(im, va + 0x30u) == rx_value_fn &&
            Word(im, va + 0x84u) == 0x362000a1u &&  // tbz w1, #4, +0x98
            Word(im, va + 0x94u) == 0x54000401u &&  // b.ne +0x114
            Word(im, va + 0xc8u) == 0x36200160u &&
            Word(im, va + 0x110u) == kRet &&
            Word(im, va + 0x144u) == 0x36200160u &&
            Word(im, va + 0x18cu) == kRet &&
            IsLdurW(Word(im, va + 0x7cu), 0u, 1u)) {
            const size_t f = Call(im, va + 0x70u);
            const size_t r = Call(im, va + 0xc4u);
            const size_t p = Call(im, va + 0xf0u);
            const int32_t field = kh::arm64::DecodeSignedImm9(Word(im, va + 0x7cu));
            if (f && f == Call(im, va + 0x104u) && f == Call(im, va + 0x180u) &&
                r && r == Call(im, va + 0x140u) &&
                p && p == Call(im, va + 0x16cu) &&
                ValidBoolField(field)) {
                ctrl_to_fn = va;
                inst_find_fn = f;
                inst_reg_fn = r;
                off_is_pad = field;
                ++ctrl_to_hits;
            }
        }
        return true;
    });

    if (dc_is_pad_hits != 1u) {
        Fail(why, dc_is_pad_hits ? "ambiguous DeviceConfigExtension|isPadModeDisplay"
                                 : "missing DeviceConfigExtension|isPadModeDisplay");
        return {};
    }
    if (ctrl_to_hits != 1u) {
        Fail(why, ctrl_to_hits ? "ambiguous HotseatLayerGetxController.to"
                               : "missing HotseatLayerGetxController.to");
        return {};
    }

    // Second pass: shouldShowSearch, shouldShowXiaoai, _computeShouldShow, isPadHotseatMode.
    size_t search_fn = 0u, search_hits = 0u;
    size_t xiaoai_fn = 0u, xiaoai_hits = 0u;
    size_t compute_show_fn = 0u, compute_show_hits = 0u;
    int32_t off_is_fold = -1;
    size_t is_pad_hotseat_fn = 0u, is_pad_hotseat_hits = 0u;
    size_t fold_large_fn = 0u;

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // 5. DockFunctionIconAdapter.shouldShowSearch (0x104).
        if (w8 == 0xd10041efu &&
            Call(im, va + 0x34u) == rx_value_fn &&
            Word(im, va + 0x38u) == 0x372000a0u &&
            Word(im, va + 0x3cu) == 0x9100c2c0u &&
            Call(im, va + 0xacu) == dc_is_pad_fn &&
            Word(im, va + 0xb0u) == 0x37200220u &&
            Call(im, va + 0xb4u) == get_dev_type_fn &&
            Call(im, va + 0xd4u) == rx_value_fn &&
            Word(im, va + 0x100u) == kRet) {
            search_fn = va;
            ++search_hits;
        }

        // 6. DockFunctionIconAdapter.shouldShowXiaoai (0xf0).
        if (w8 == 0xd10021efu &&
            Word(im, va + 0x44u) == 0x9100c2c0u &&
            Call(im, va + 0x54u) == dc_is_pad_fn &&
            Word(im, va + 0x58u) == 0x36200180u &&
            Call(im, va + 0x80u) == rx_value_fn &&
            Call(im, va + 0x88u) == get_dev_type_fn &&
            Call(im, va + 0xc0u) == rx_value_fn &&
            Word(im, va + 0xecu) == kRet) {
            xiaoai_fn = va;
            ++xiaoai_hits;
        }

        // 8. _HotseatLayerPadState._computeShouldShow (0x1b4).
        if (w8 == 0xd100c1efu &&
            Call(im, va + 0x44u) == inst_find_fn &&
            Call(im, va + 0x8cu) == inst_find_fn &&
            Call(im, va + 0xd0u) == rx_value_fn &&
            IsLdurW(Word(im, va + 0x48u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x48u)) == off_is_pad &&
            IsLdurW(Word(im, va + 0xa0u), 1u, 2u) &&
            Word(im, va + 0xf4u) == 0x37200084u &&  // tbnz w4, #4, +0x104
            Word(im, va + 0xfcu) == 0x910082c6u &&  // add x6, x22, #0x20
            Word(im, va + 0x114u) == 0x9100c2c6u && // add x6, x22, #0x30
            Word(im, va + 0x120u) == 0xd2800282u && // mov x2, #20
            Word(im, va + 0x1b0u) == kRet) {
            const int32_t field = kh::arm64::DecodeSignedImm9(Word(im, va + 0xa0u));
            if (ValidBoolField(field)) {
                compute_show_fn = va;
                off_is_fold = field;
                ++compute_show_hits;
            }
        }

        // 10. WidgetPositionUtil.isPadHotseatMode (0xb8).
        if (w8 == 0xd10021efu &&
            Call(im, va + 0x38u) == inst_reg_fn &&
            Word(im, va + 0x3cu) == 0x37200360u &&
            Call(im, va + 0x5cu) == inst_find_fn &&
            Call(im, va + 0x90u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x60u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x60u)) == off_is_pad &&
            Word(im, va + 0x68u) == 0x37200061u &&  // tbnz w1, #4, +0x74
            Word(im, va + 0x6cu) == 0x910082c0u &&
            Word(im, va + 0xa8u) == 0x9100c2c0u &&
            Word(im, va + 0xb4u) == kRet &&
            Call(im, va + 0xa0u) != 0u) {
            is_pad_hotseat_fn = va;
            fold_large_fn = Call(im, va + 0xa0u);
            ++is_pad_hotseat_hits;
        }
        return true;
    });

    if (search_hits != 1u) {
        Fail(why, search_hits ? "ambiguous DockFunctionIconAdapter.shouldShowSearch"
                              : "missing DockFunctionIconAdapter.shouldShowSearch");
        return {};
    }
    if (xiaoai_hits != 1u) {
        Fail(why, xiaoai_hits ? "ambiguous DockFunctionIconAdapter.shouldShowXiaoai"
                              : "missing DockFunctionIconAdapter.shouldShowXiaoai");
        return {};
    }
    if (compute_show_hits != 1u) {
        Fail(why, compute_show_hits ? "ambiguous _HotseatLayerPadState._computeShouldShow"
                                    : "missing _HotseatLayerPadState._computeShouldShow");
        return {};
    }
    if (is_pad_hotseat_hits != 1u) {
        Fail(why, is_pad_hotseat_hits ? "ambiguous WidgetPositionUtil.isPadHotseatMode"
                                      : "missing WidgetPositionUtil.isPadHotseatMode");
        return {};
    }

    // Third pass: _shouldShowHotseatNormal, _isLargeScreenDockItem, dispatchToHotseat,
    // HomePageState._realBuild.<closure> mount slots, _IconGestureWrapperState._handlePanDown,
    // and _LauncherOverlayWidgetState._getHotseatLayer (linked by off_is_pad, off_is_fold, fold_large_fn).
    size_t show_normal_fn = 0u, show_normal_hits = 0u;
    size_t large_dock_fn = 0u, large_dock_hits = 0u;
    size_t dispatch_tbnz = 0u, dispatch_phone = 0u, dispatch_hits = 0u;
    uint32_t dispatch_word = 0u;
    size_t mount_closing_site = 0u, mount_normal_site = 0u, mount_hits = 0u;
    size_t handle_pan_down = 0u, handle_pan_down_skip = 0u, handle_pan_down_hits = 0u;
    uint32_t handle_pan_down_word = 0u;
    size_t ovl_hs_type = 0u, ovl_hs_skip = 0u, ovl_hs_skip_target = 0u, ovl_hs_hits = 0u;
    uint32_t ovl_hs_skip_word = 0u;
    size_t margin_bottom = 0u, margin_bottom_hits = 0u;

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // 9. HotseatLayer._shouldShowHotseatNormal (0x118).
        if (w8 == 0xd10061efu &&
            Call(im, va + 0x44u) == inst_find_fn &&
            Call(im, va + 0x8cu) == inst_find_fn &&
            Call(im, va + 0xd0u) == rx_value_fn &&
            IsLdurW(Word(im, va + 0x48u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x48u)) == off_is_pad &&
            IsLdurW(Word(im, va + 0xa0u), 1u, 2u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0xa0u)) == off_is_fold &&
            Word(im, va + 0xecu) == 0x362000e2u &&  // tbz w2, #4, +0x108
            Word(im, va + 0xf4u) == 0x36200062u &&
            Word(im, va + 0xf8u) == 0x910082c0u &&
            Word(im, va + 0x108u) == 0x9100c2c0u &&
            Word(im, va + 0x114u) == kRet) {
            show_normal_fn = va;
            ++show_normal_hits;
        }

        // 11. ShortcutIconWidget._isLargeScreenDockItem (0xac on Phone builds).
        if (w8 == 0xd10041efu &&
            Word(im, va + 0x20u) == 0x36200080u &&
            Word(im, va + 0x2cu) == 0x37200380u &&
            Call(im, va + 0x68u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x78u), 1u, 0u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x78u)) == off_is_pad &&
            Word(im, va + 0x80u) == 0x37200060u &&  // tbnz w0, #4, +0x8c
            Word(im, va + 0x84u) == 0x910082c1u &&
            Call(im, va + 0x8cu) == fold_large_fn &&
            Word(im, va + 0x9cu) == 0x9100c2c0u &&
            Word(im, va + 0xa8u) == kRet) {
            large_dock_fn = va;
            ++large_dock_hits;
        }

        // 12. WorkspaceDataDispatcher.dispatchToHotseat.
        if (Word(im, va + 0x0cu) == 0xaa0203f0u &&
            Word(im, va + 0x10u) == 0xaa0103e2u &&
            Word(im, va + 0x14u) == 0xaa1003e1u &&
            Word(im, va + 0x60u) == 0xb8007040u &&
            Call(im, va + 0xb4u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0xb8u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0xb8u)) == off_is_pad) {
            const size_t else_va = DecodeTbz14(im, va + 0xc0u, 0x37000000u, 1u, 4u);
            if (else_va > va + 0xc0u && else_va - va <= 0x200u &&
                Call(im, else_va + 0x38u) == inst_find_fn &&
                IsLdurW(Word(im, else_va + 0x3cu), 0u, 1u) &&
                kh::arm64::DecodeSignedImm9(Word(im, else_va + 0x3cu)) == off_is_fold) {
                const size_t phone_va = DecodeTbz14(im, else_va + 0x44u, 0x37000000u, 1u, 4u);
                if (phone_va > else_va + 0x44u && phone_va - else_va < 0x200u) {
                    dispatch_tbnz = else_va + 0x44u;
                    dispatch_phone = phone_va;
                    dispatch_word = Word(im, dispatch_tbnz);
                    ++dispatch_hits;
                }
            }
        }

        // 13-14. HomePageState._realBuild.<closure> isFold gates mounting _hotseatLayerSlot(true/false).
        // Anchor structurally on: sub x15, #0x38 + three calls to the exact same 0x64-byte _hotseatLayerSlot,
        // gated by ldur w1, [x0, #off_is_fold] + tbnz w1, #4, +0xa0 (true / false) and off_is_pad + tbnz +0x6c/+0x70.
        if (w8 == 0xd100e1efu) {
            for (size_t off = 0x80u; off <= 0x240u; off += 4u) {
                if (Word(im, va + off) != 0x37200501u) continue;
                const size_t c1_tbnz = va + off;
                const size_t slot_fn = Call(im, c1_tbnz + 0x18u);
                if (!slot_fn ||
                    Word(im, c1_tbnz + 0x14u) != 0x910082c2u ||  // add x2, x22, #0x20 (true)
                    Call(im, c1_tbnz - 0x0cu) != inst_find_fn ||
                    !IsLdurW(Word(im, c1_tbnz - 0x08u), 0u, 1u) ||
                    kh::arm64::DecodeSignedImm9(Word(im, c1_tbnz - 0x08u)) != off_is_fold) {
                    continue;
                }
                const size_t c2_tbnz = c1_tbnz + 0x20cu;
                const size_t c3_tbnz = c2_tbnz + 0x1b8u;
                const size_t skip = DecodeTbz14(im, c3_tbnz, 0x37000000u, 1u, 4u);
                if (Word(im, c2_tbnz) == 0x37200501u &&
                    Word(im, c2_tbnz + 0x14u) == 0x9100c2c2u &&  // add x2, x22, #0x30 (false)
                    Call(im, c2_tbnz + 0x18u) == slot_fn &&
                    Call(im, c2_tbnz - 0x0cu) == inst_find_fn &&
                    IsLdurW(Word(im, c2_tbnz - 0x08u), 0u, 1u) &&
                    kh::arm64::DecodeSignedImm9(Word(im, c2_tbnz - 0x08u)) == off_is_fold &&
                    (skip == c3_tbnz + 0x6cu || skip == c3_tbnz + 0x70u) &&
                    Call(im, skip - 4u) && Word(im, skip) == 0xf85e83a1u &&
                    Word(im, c3_tbnz + 0x10u) == 0x9100c2c2u &&  // add x2, x22, #0x30 (false)
                    Call(im, c3_tbnz + 0x14u) == slot_fn &&
                    Call(im, c3_tbnz - 0x0cu) == inst_find_fn &&
                    IsLdurW(Word(im, c3_tbnz - 0x08u), 0u, 1u) &&
                    kh::arm64::DecodeSignedImm9(Word(im, c3_tbnz - 0x08u)) == off_is_pad &&
                    Word(im, slot_fn) == kPrologue0 &&
                    Word(im, slot_fn + 0x60u) == kRet) {
                    mount_closing_site = c1_tbnz;
                    // Mount normal HotseatLayerPad in Slot 3 (isPad, above LauncherBlurLayer)
                    // rather than Slot 2 (isFold, below LauncherBlurLayer) so Pad Dock stays
                    // sharp and interactive at the bottom of Pad Recents while RecentsState.onEnter
                    // slides it below screen when stock Phone Recents is active.
                    mount_normal_site = c3_tbnz;
                    ++mount_hits;
                    break;
                }
            }
        }

        // 25. _IconGestureWrapperState._handlePanDown (22/22, container-gated -101..-106).
        if (w8 == 0xd10101efu &&
            Word(im, va + 0x10u) == 0xf81f83a1u &&  // stur x1, [x29, #-0x8]
            Word(im, va + 0x14u) == 0xf81f03a2u &&  // stur x2, [x29, #-0x10]
            Word(im, va + 0x18u) == 0xf81e83a3u &&  // stur x3, [x29, #-0x18]
            Call(im, va + 0x5cu) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x68u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x68u)) == off_is_pad &&
            Word(im, va + 0x6cu) == 0x8b1c8021u) {
            const size_t skip = DecodeTbz14(im, va + 0x70u, 0x37000000u, 1u, 4u);
            if (skip > va + 0xb0u && skip < va + 0x160u &&
                Word(im, skip) == 0x9100c2c0u) {  // add x0, x22, #0x30
                for (size_t d = va + 0x74u; d + 0x1cu <= skip; d += 4u) {
                    if (Word(im, d) == 0xb101943fu &&        // cmn x1, #0x65
                        Word(im, d + 0x08u) == 0xb101983fu && // cmn x1, #0x66
                        Word(im, d + 0x10u) == 0xb1019c3fu && // cmn x1, #0x67
                        Word(im, d + 0x18u) == 0xb101a43fu) { // cmn x1, #0x69
                        handle_pan_down = va + 0x70u;
                        handle_pan_down_skip = skip;
                        handle_pan_down_word = Word(im, handle_pan_down);
                        ++handle_pan_down_hits;
                        break;
                    }
                }
            }
        }

        // 26-27. _LauncherOverlayWidgetState._getHotseatLayer (22/22):
        //   #1 selects HotseatType.pad; #2 appends SizedBox.shrink() instead of duplicate Phone HotseatLayer.
        if ((w8 == 0xd100e1efu || w8 == 0xd100c1efu || w8 == 0xd10101efu) &&
            Call(im, va + 0x44u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x48u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x48u)) == off_is_fold &&
            Word(im, va + 0x50u) == 0x37200061u &&  // tbnz w1, #4, +0x0c
            IsLdurW(Word(im, va + 0x5cu), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x5cu)) == off_is_pad &&
            Word(im, va + 0x64u) == 0x37200061u) {  // tbnz w1, #4, +0x0c
            for (size_t at = va + 0x1d0u; at <= va + 0x2c0u; at += 4u) {
                if (Word(im, at) == kPrologue0 && Word(im, at + 4u) == kPrologue1) break;
                if (Word(im, at) != 0xf85e83a0u) continue;  // ldur x0, [x29, #-0x18] (saved isPad)
                bool matched = false;
                for (size_t k = 1u; k <= 2u; ++k) {
                    const size_t br = at + k * 4u;
                    const size_t tgt = DecodeTbz14(im, br, 0x36000000u, 0u, 4u);
                    if (tgt > br + 0x100u && tgt < br + 0x200u &&
                        Word(im, tgt) == 0xb840b040u) {  // ldur w0, [x2, #0xb] (List.length -> shrink)
                        ovl_hs_type = va + 0x64u;
                        ovl_hs_skip = br;
                        ovl_hs_skip_target = tgt;
                        ovl_hs_skip_word = Word(im, br);
                        ++ovl_hs_hits;
                        matched = true;
                        break;
                    }
                }
                if (matched) break;
            }
        }
        // 27. HotSeatsConstants2.hotSeatsMarginBottom (0x78) -> GridController.hotSeatsMarginBottom.
        if (w8 == 0xd10021efu &&
            Word(im, va + 0x10u) == 0x37200060u &&  // tbnz w0, #4, +0x0c
            Word(im, va + 0x14u) == 0x6e201c00u &&  // eor v0.16b, v0.16b, v0.16b
            Word(im, va + 0x18u) == 0x14000015u &&  // b +0x54
            Word(im, va + 0x1cu) == 0xf9403f40u &&  // ldr x0, [x26, #0x78]
            Call(im, va + 0x58u) == inst_find_fn &&
            Word(im, va + 0x6cu) == 0xaa1d03efu &&
            Word(im, va + 0x70u) == 0xa8c179fdu &&
            Word(im, va + 0x74u) == kRet) {
            const size_t gc_fn = Call(im, va + 0x68u);
            if (gc_fn != 0u && Word(im, gc_fn) == kPrologue0 && Word(im, gc_fn + 4u) == kPrologue1) {
                constexpr size_t kTails[2] = {0x58u, 0x9cu};
                for (size_t tail : kTails) {
                    if (Word(im, gc_fn + tail) == 0x1e602822u &&         // fadd d2, d1, d0
                        Word(im, gc_fn + tail + 4u) == 0x4ea21c40u &&    // mov v0.16b, v2.16b
                        Word(im, gc_fn + tail + 8u) == 0xaa1d03efu &&    // mov x15, x29
                        Word(im, gc_fn + tail + 12u) == 0xa8c179fdu &&   // ldp x29, x30, [x15], #0x10
                        Word(im, gc_fn + tail + 16u) == kRet) {
                        margin_bottom = gc_fn + tail + 4u;
                        ++margin_bottom_hits;
                        break;
                    }
                }
            }
        }
        return true;
    });

    if (margin_bottom_hits != 1u) {
        Fail(why, margin_bottom_hits ? "ambiguous GridController.hotSeatsMarginBottom"
                                     : "missing GridController.hotSeatsMarginBottom");
        return {};
    }

    if (show_normal_hits != 1u) {
        Fail(why, show_normal_hits ? "ambiguous HotseatLayer._shouldShowHotseatNormal"
                                   : "missing HotseatLayer._shouldShowHotseatNormal");
        return {};
    }
    if (large_dock_hits != 1u) {
        Fail(why, large_dock_hits ? "ambiguous ShortcutIconWidget._isLargeScreenDockItem"
                                  : "missing ShortcutIconWidget._isLargeScreenDockItem");
        return {};
    }
    if (dispatch_hits != 1u) {
        Fail(why, dispatch_hits ? "ambiguous WorkspaceDataDispatcher.dispatchToHotseat"
                                : "missing WorkspaceDataDispatcher.dispatchToHotseat");
        return {};
    }
    if (mount_hits != 1u) {
        Fail(why, mount_hits ? "ambiguous HomePageState._hotseatLayerSlot mount gates"
                             : "missing HomePageState._hotseatLayerSlot mount gates");
        return {};
    }
    if (handle_pan_down_hits != 1u) {
        Fail(why, handle_pan_down_hits ? "ambiguous _IconGestureWrapperState._handlePanDown"
                                       : "missing _IconGestureWrapperState._handlePanDown");
        return {};
    }
    if (ovl_hs_hits != 1u) {
        Fail(why, ovl_hs_hits ? "ambiguous _LauncherOverlayWidgetState._getHotseatLayer"
                              : "missing _LauncherOverlayWidgetState._getHotseatLayer");
        return {};
    }

    // Fourth pass: scan executable text once for BL fold_large_fn interaction/Hero/menu sites
    // and HotseatLayoutCalculator.calculate's unique 10-word FP geometry block.
    size_t handle_down = 0u, handle_down_skip = 0u, handle_down_hits = 0u;
    uint32_t handle_down_word = 0u;
    size_t hit_test = 0u, hit_test_skip = 0u, hit_test_hits = 0u;
    uint32_t hit_test_word = 0u;
    size_t build_tag = 0u, build_tag_hits = 0u;
    size_t start_app = 0u, start_app_hits = 0u;
    uint32_t start_app_word = 0u;
    size_t start_app_pre = 0u, start_app_pre_hits = 0u;
    uint32_t start_app_pre_word = 0u;
    size_t cell_width_fold = 0u, cell_width_pad = 0u, cell_width_hits = 0u;
    size_t cancel_uninstall = 0u, cancel_uninstall_hits = 0u;
    size_t calc_pre = 0u, calc_widen = 0u, calc_height = 0u, calc_hpad = 0u, calc_hits = 0u;
    size_t dock_grid_config_fn = 0u;
    size_t pair_in_dock = 0u, pair_in_dock_hits = 0u;
    // Phase B (Floating Dock) text-scan anchors folded into the same single pass.
    size_t build_layout_fn = 0u, build_layout_hits = 0u;
    size_t safe_area = 0u, safe_area_hits = 0u;
    size_t dock_gest = 0u, dock_gest_hits = 0u;
    uint32_t gmsm_slot_word = 0u, gmsm_field_word = 0u;
    size_t gmsm_hits = 0u;
    int32_t hwm_static_off = -1;
    size_t skip_pre_start = 0u, skip_pre_start_check = 0u, skip_pre_start_hits = 0u;
    uint32_t skip_pre_start_word = 0u;
    size_t start_app_mode = 0u, start_app_mode_defer = 0u, start_app_mode_hits = 0u;
    uint32_t start_app_mode_word = 0u;

    for (size_t ri = 0u; ri < im.range_count; ++ri) {
        const IconHighlightRange& r = im.ranges[ri];
        if (!r.executable || r.end <= r.begin + 0x240u) continue;
        const size_t scan_start = (r.begin + 3u) & ~size_t{3u};
        const size_t scan_end = r.end & ~size_t{3u};
        for (size_t off = scan_start; off + 0x40u <= scan_end; off += 4u) {
            const uint32_t w0 = Word(im, off);

            // Phase B anchor: GlobalHotseatWindowManager._buildDockLayout
            // (gravity=0x51, flags=0x1050328, window type=0xbb5/2997).
            if (w0 == 0xd2800a21u &&                     // mov x1, #0x51
                Word(im, off + 0x04u) == 0xf8027001u &&  // stur x1, [x0, #0x27]
                Word(im, off + 0x08u) == 0xd2806501u &&  // mov x1, #0x328
                Word(im, off + 0x0cu) == 0xf2a020a1u &&  // movk x1, #0x105, lsl #16
                Word(im, off + 0x10u) == 0xf802f001u &&  // stur x1, [x0, #0x2f]
                Word(im, off + 0x14u) == 0xd28176a1u &&  // mov x1, #0xbb5 (2997)
                Word(im, off + 0x18u) == 0xf8037001u) {  // stur x1, [x0, #0x37]
                const size_t fn = FindPrologueBefore(im, off, scan_start, 0x240u);
                if (fn != 0u) {
                    build_layout_fn = fn;
                    ++build_layout_hits;
                }
            }

            // 23-24 + 29-30. HotseatLayoutCalculator.calculate (24/24 identical 0x24c body).
            if (w0 == 0x1e661001u &&  // fmov d1, #16.0
                off >= scan_start + 0x18cu &&
                Word(im, off + 0x04u) == 0x1e6318c7u &&  // fdiv d7, d6, d3
                Word(im, off + 0x08u) == 0x1e6108e3u &&  // fmul d3, d7, d1
                Word(im, off + 0x0cu) == 0x1e663881u &&  // fsub d1, d4, d6
                Word(im, off + 0x10u) == 0x1e601827u &&  // fdiv d7, d1, d0
                Word(im, off + 0x14u) == 0x1e6328e1u &&  // fadd d1, d7, d3
                Word(im, off + 0x18u) == 0xfc1c83a1u &&  // stur d1, [x29, #-0x38]
                Word(im, off + 0x1cu) == 0x1e6638a3u &&  // fsub d3, d5, d6
                Word(im, off + 0x20u) == 0x1e601866u &&  // fdiv d6, d3, d0
                Word(im, off + 0x24u) == 0xfc1d83a6u &&  // stur d6, [x29, #-0x28]
                Word(im, off - 0x0cu) == 0xf85f83a0u &&  // ldur x0, [x29, #-0x8]
                Word(im, off - 0x44u) == 0xfc1c03a4u &&  // stur d4, [x29, #-0x40]
                Word(im, off + 0x38u) == 0xfc5c03a0u &&  // ldur d0, [x29, #-0x40]
                Word(im, off - 0x18cu) == kPrologue0 &&
                Word(im, off - 0x188u) == kPrologue1 &&
                Word(im, off - 0x184u) == 0xd10101efu && // sub x15, x15, #0x40
                Word(im, off - 0x178u) == 0xf81f03a2u && // +0x014: stur x2, [x29, #-0x10] (defaultIconSize)
                Word(im, off - 0x12cu) == 0xfc407002u && // +0x060: ldur d2, [x0, #7] (Size.width)
                Word(im, off - 0x128u) == 0xfc1d83a2u && // +0x064: stur d2, [x29, #-0x28] (defaultW)
                Word(im, off - 0x114u) == 0xfc1e03a4u && // +0x078: stur d4, [x29, #-0x20] (n * defaultW)
                Word(im, off - 0x100u) == 0xfc407000u && // +0x08c: ldur d0, [x0, #7]
                Word(im, off - 0xfcu) == 0xfc5e03a1u &&  // +0x090: ldur d1, [x29, #-0x20]
                Word(im, off - 0xf4u) == 0xfc5c83a0u &&  // +0x098: ldur d0, [x29, #-0x38]
                Word(im, off - 0xecu) == 0xfc5d03a0u &&  // +0x0a0: ldur d0, [x29, #-0x30]
                Word(im, off - 0xb4u) == 0xfc1d03a2u &&  // +0x0d8: stur d2, [x29, #-0x30]
                Word(im, off - 0xacu) == 0xfc1e03a3u &&  // +0x0e0: stur d3, [x29, #-0x20]
                Word(im, off - 0xa4u) == 0xb846b001u &&  // +0x0e8: ldur w1, [x0, #0x6b]
                Word(im, off - 0x9cu) == 0xfc417020u &&  // +0x0f0: ldur d0, [x1, #0x17]
                Word(im, off - 0x98u) == 0xfc1d83a0u &&  // +0x0f4: stur d0, [x29, #-0x28]
                Word(im, off - 0x54u) == 0xf85f03a0u &&  // +0x138: ldur x0, [x29, #-0x10] (defaultIconSize)
                Word(im, off - 0x50u) == 0xfc40f001u &&  // +0x13c: ldur d1, [x0, #0xf] (Size.height)
                Word(im, off + 0x30u) == 0xf81f03a0u &&  // +0x1bc: stur x0, [x29, #-0x10] (after calc_hpad)
                Call(im, off - 0xa8u) != 0u) {           // +0x0e4: bl HotSeatsConstants2._dockGridConfig
                // Verify [fp-0x40] is untouched across [+0x090, +0x148) and [fp-0x10] across [+0x018, +0x1b4).
                bool slots_clean = true;
                const size_t fn_base = off - 0x18cu;
                for (size_t d = 0x018u; d < 0x1b4u; d += 4u) {
                    const uint32_t ins = Word(im, fn_base + d);
                    if ((ins & 0xffe003e0u) == 0xf80003a0u ||
                        (ins & 0xffe003e0u) == 0xfc0003a0u ||
                        (ins & 0xffe003e0u) == 0xb80003a0u) {
                        const int32_t imm = kh::arm64::DecodeSignedImm9(ins);
                        if (imm == -0x10 || (d >= 0x090u && d < 0x148u && imm == -0x40)) {
                            slots_clean = false;
                            break;
                        }
                    }
                }
                if (slots_clean) {
                    calc_pre = off - 0x100u;
                    calc_widen = off - 0xa4u;
                    calc_height = off - 0x0cu;
                    calc_hpad = off + 0x24u;
                    dock_grid_config_fn = Call(im, off - 0xa8u);
                    ++calc_hits;
                }
            }

            // B13 anchor: _GestureModeHomeWidgetState.onTapDown (22/22).
            // Extracts GestureModeStateManager._instance static slot and
            // shouldShowGestureModeAppWidget compressed-bool field offset.
            if (w0 == 0xf8407001u &&                     // ldur x1, [x0, #7]
                off + 0xe8u <= scan_end &&
                Word(im, off + 0x04u) == 0xd2807d00u &&  // mov x0, #0x3e8
                Word(im, off + 0x08u) == 0x9ac00c22u &&  // sdiv x2, x1, x0
                Word(im, off + 0x0cu) == 0xf9403f40u &&  // ldr x0, [x26, #0x78]
                Word(im, off + 0x14u) == 0x6b16001fu &&  // cmp w0, w22
                Word(im, off + 0x28u) == 0xb8423001u &&  // ldur w1, [x0, #0x23]
                Word(im, off + 0x3cu) == 0xf81d83a0u &&  // stur x0, [x29, #-0x28]
                Word(im, off + 0x40u) == 0xf9403f41u &&  // ldr x1, [x26, #0x78]
                Word(im, off + 0x48u) == 0x6b16003fu &&  // cmp w1, w22
                Word(im, off + 0x88u) == 0x362009e0u &&  // tbz w0, #4, +0x13c
                Word(im, off + 0x8cu) == 0xf9403f40u &&  // ldr x0, [x26, #0x78]
                Call(im, off + 0xc8u) == inst_find_fn &&
                Word(im, off + 0xd0u) == 0x8b1c8021u &&  // add x1, x1, x28, lsl #32
                Word(im, off + 0xd4u) == 0x37200061u &&  // tbnz w1, #4, +0xc
                Word(im, off + 0xd8u) == 0xf85d83a0u &&  // ldur x0, [x29, #-0x28]
                Word(im, off + 0xdcu) == 0x14000003u &&  // b +0xc
                Word(im, off + 0xe0u) == 0xf85d83a0u &&  // ldur x0, [x29, #-0x28]
                Word(im, off + 0xe4u) == 0x372006a0u) {  // tbnz w0, #4, +0xd4
                const int32_t slot1 = LdrUimm64Off(Word(im, off + 0x44u), 1u, 1u);
                const int32_t slot2 = LdrUimm64Off(Word(im, off + 0x90u), 0u, 0u);
                const uint32_t w_fld = Word(im, off + 0xccu);
                const int32_t fld = IsLdurW(w_fld, 0u, 1u)
                    ? kh::arm64::DecodeSignedImm9(w_fld)
                    : -1;
                if (slot1 > 0 && slot1 == slot2 && (slot1 & 7) == 0 &&
                    slot1 <= 0x7ff8 && ValidBoolField(fld)) {
                    gmsm_slot_word =
                        0xf9400210u | (static_cast<uint32_t>(slot1 >> 3) << 10u);
                    gmsm_field_word =
                        0xb8400210u | ((static_cast<uint32_t>(fld) & 0x1ffu) << 12u);
                    ++gmsm_hits;
                }
            }

            if ((w0 & 0xfc000000u) != 0x94000000u || Call(im, off) != fold_large_fn) continue;
            if (off + 0x220u > scan_end) continue;
            const uint32_t w_next = Word(im, off + 4u);

            // 15-16. _IconGestureWrapperState._handleDown (22/22) & _hitTestIconHot (0308+, optional 0..1).
            const size_t skip_a = DecodeTbz14(im, off + 4u, 0x37000000u, 0u, 4u);
            if (skip_a > off + 4u &&
                skip_a - (off + 4u) >= 0x70u &&
                skip_a - (off + 4u) <= 0xa0u &&
                Word(im, skip_a) == 0x9100c2c0u) {  // add x0, x22, #0x30
                bool has_dock_cmn = false;
                for (size_t d = 0x28u; d < 0x70u; d += 4u) {
                    if (Word(im, off + d) == 0xb101943fu &&        // cmn x1, #0x65
                        Word(im, off + d + 0x08u) == 0xb101983fu && // cmn x1, #0x66
                        Word(im, off + d + 0x10u) == 0xb1019c3fu && // cmn x1, #0x67
                        Word(im, off + d + 0x18u) == 0xb101a43fu) { // cmn x1, #0x69
                        has_dock_cmn = true;
                        break;
                    }
                }
                if (has_dock_cmn) {
                    const uint32_t w8 = Word(im, off + 8u);
                    if (w8 == 0xf85f83a1u) {  // ldur x1, [x29, #-0x8] -> _hitTestIconHot
                        hit_test = off + 4u;
                        hit_test_skip = skip_a;
                        hit_test_word = w_next;
                        ++hit_test_hits;
                    } else if (w8 == 0xf85f03a1u || w8 == 0x928023f1u) {  // _handleDown
                        handle_down = off + 4u;
                        handle_down_skip = skip_a;
                        handle_down_word = w_next;
                        ++handle_down_hits;
                    }
                }
            }

            // 17. SfAnimIconPreloader._buildTag (22/22).
            if (w_next == 0x37200260u &&              // tbnz w0, #4, +0x4c
                Word(im, off + 0x08u) == 0xf85f83a0u &&
                Word(im, off + 0x10u) == 0xb101943fu &&
                Word(im, off + 0x18u) == 0xb101983fu &&
                Word(im, off + 0x20u) == 0xb1019c3fu &&
                Word(im, off + 0x28u) == 0xb101a43fu &&
                Word(im, off + 0x54u) == 0x9100c2c1u) {
                build_tag = off + 4u;
                ++build_tag_hits;
            }

            // 18. AppLauncherHelper.startApp: bl fold_large; stur x0, [x29, #slot]; ...
            // later ldur x<rt>, [x29, #slot] feeding BOTH isDock (-101..-106) and isRecent (-102/-103).
            if ((w_next & 0xffe00fffu) == 0xf80003a0u) {
                const int32_t spill = kh::arm64::DecodeSignedImm9(w_next);
                if (spill < 0 && (spill & 7) == 0) {
                    const uint32_t ldur_slot = 0xf84003a0u | (w_next & 0x001ff000u);
                    for (size_t d = 0x80u; d < 0x200u; d += 4u) {
                        const uint32_t w_ld = Word(im, off + d);
                        if ((w_ld & 0xffffffe0u) != ldur_slot) continue;
                        const uint32_t rt = w_ld & 0x1fu;
                        if (rt != 0u && rt != 4u) continue;
                        const size_t skip1 = DecodeTbz14(im, off + d + 4u, 0x37000000u, rt, 4u);
                        if (!skip1 || skip1 <= off + d + 4u) continue;
                        const size_t delta1 = skip1 - (off + d + 4u);
                        if (delta1 < 0x30u || delta1 > 0x70u) continue;
                        bool has_cmn = false;
                        for (size_t c = 0x08u; c < 0x24u; c += 4u) {
                            if ((Word(im, off + d + c) & 0xfffffc1fu) == 0xb101941fu &&
                                (Word(im, off + d + c + 0x08u) & 0xfffffc1fu) == 0xb101981fu &&
                                (Word(im, off + d + c + 0x10u) & 0xfffffc1fu) == 0xb1019c1fu &&
                                (Word(im, off + d + c + 0x18u) & 0xfffffc1fu) == 0xb101a41fu) {
                                has_cmn = true;
                                break;
                            }
                        }
                        bool has_second_tbnz = false;
                        for (size_t t = 4u; t <= 12u; t += 4u) {
                            if (DecodeTbz14(im, skip1 + t, 0x37000000u, rt, 4u) != 0u) {
                                has_second_tbnz = true;
                                break;
                            }
                        }
                        if (has_cmn && has_second_tbnz) {
                            start_app = off + d;
                            start_app_word = w_ld;
                            ++start_app_hits;
                            break;
                        }
                    }
                }
            }

            // 28. AppLauncherHelper._isPairIconInDock (0xf8, 23/23): bl fold_large at +0xa8.
            if (w_next == 0xaa0003e2u &&  // mov x2, x0
                off >= scan_start + 0xa8u &&
                Word(im, off - 0xa8u) == kPrologue0 &&
                Word(im, off - 0xa4u) == kPrologue1 &&
                Word(im, off - 0xa0u) == 0xd10041efu &&  // sub x15, x15, #0x10
                Call(im, off - 0x60u) == inst_find_fn &&
                IsLdurW(Word(im, off - 0x5cu), 0u, 1u) &&
                kh::arm64::DecodeSignedImm9(Word(im, off - 0x5cu)) == off_is_pad &&
                Word(im, off - 0x58u) == 0x8b1c8021u &&  // add x1, x1, x28, lsl #32
                Word(im, off - 0x54u) == 0x37200061u &&  // tbnz w1, #4, +0x0c
                Word(im, off - 0x50u) == 0x910082c2u &&  // add x2, x22, #0x20
                Word(im, off + 0x10u) == 0xb101947fu &&  // cmn x3, #0x65 (-101)
                Word(im, off + 0x18u) == 0xb101987fu &&  // cmn x3, #0x66 (-102)
                Word(im, off + 0x20u) == 0xb1019c7fu &&  // cmn x3, #0x67 (-103)
                Word(im, off + 0x28u) == 0xb101a47fu &&  // cmn x3, #0x69 (-105)
                Word(im, off + 0x30u) == 0xb101a87fu &&  // cmn x3, #0x6a (-106)
                Word(im, off + 0x4cu) == kRet) {
                pair_in_dock = off - 0x54u;
                ++pair_in_dock_hits;
            }

            // 19. AppLauncherHelper.startAppPreStartup (22/22): bl fold_large; ldur x2, [x29, #simm9].
            if ((w_next & 0xffe00fffu) == 0xf84003a2u) {
                for (size_t d = 0x10u; d < 0x38u; d += 4u) {
                    if (Word(im, off + d) == 0x37200260u &&
                        Word(im, off + d + 0x08u) == 0xb101943fu &&
                        Word(im, off + d + 0x10u) == 0xb101983fu &&
                        Word(im, off + d + 0x18u) == 0xb1019c3fu &&
                        Word(im, off + d + 0x20u) == 0xb101a43fu &&
                        Word(im, off + d + 0x54u) == 0x372001a0u) {
                        start_app_pre = off + 4u;
                        start_app_pre_word = w_next;
                        ++start_app_pre_hits;
                        break;
                    }
                }
            }

            // 20-21. ShortcutMenuUtils.obtainCellWidth (22/22): fold tbz + isPad tbnz -> PadNew cellWidth.
            if (w_next == 0x362000e0u &&              // tbz w0, #4, +0x1c
                Word(im, off + 0x08u) == 0xf85f83a0u &&
                Word(im, off + 0x10u) == 0xb101983fu &&
                Word(im, off + 0x18u) == 0xb1019c3fu) {
                for (size_t d = 0x20u; d < 0x78u; d += 4u) {
                    const uint32_t w_ld = Word(im, off + d);
                    if (IsLdurW(w_ld, 0u, 1u) &&
                        kh::arm64::DecodeSignedImm9(w_ld) == off_is_pad &&
                        Word(im, off + d + 0x08u) == 0x372001c1u) {  // tbnz w1, #4, +0x38
                        cell_width_fold = off + 4u;
                        cell_width_pad = off + d + 0x08u;
                        ++cell_width_hits;
                        break;
                    }
                }
            }

            // 22. UninstallDialogGetxController.getDragSourceForCancelUninstall (22/22).
            if (w_next == 0x37200100u &&              // tbnz w0, #4, +0x20
                (Word(im, off + 0x08u) & 0xfc000000u) == 0x94000000u &&
                Word(im, off + 0x14u) == 0xaa0103e0u &&
                Word(im, off + 0x18u) == 0xaa1d03efu &&
                Word(im, off + 0x1cu) == 0xa8c179fdu &&
                Word(im, off + 0x20u) == kRet) {
                cancel_uninstall = off + 4u;
                ++cancel_uninstall_hits;
            }

            // B3. GestureTouchEventTracker.getSafeAreaHeight (22/22) +
            // B13. GlobalHotseatWindowManager.isDockGestureEnabled (called at +0x40).
            if (w_next == 0x37200280u &&              // tbnz w0, #4, +0x50
                Word(im, off + 0x08u) == 0xf9403f40u &&  // ldr x0, [x26, #0x78]
                Word(im, off + 0x44u) == 0x37200080u &&  // tbnz w0, #4, +0x10 (after isDockGestureEnabled)
                Call(im, off + 0x40u) != 0u &&
                Word(im, off + 0x64u) == 0x1e611840u &&  // fdiv d0, d2, d1
                Word(im, off + 0x70u) == kRet) {
                const int32_t so = LdrUimm64Off(Word(im, off + 0x0cu), 0u, 0u);
                if (so > 0) {
                    safe_area = off + 4u;
                    hwm_static_off = so;
                    ++safe_area_hits;
                    const size_t dg_fn = Call(im, off + 0x40u);
                    if (dg_fn != 0u &&
                        Word(im, dg_fn + 0x00u) == kPrologue0 &&
                        Word(im, dg_fn + 0x04u) == kPrologue1 &&
                        Word(im, dg_fn + 0x08u) == 0xd10041efu &&  // sub x15, x15, #0x10
                        Word(im, dg_fn + 0x0cu) == 0xb840f020u &&  // ldur w0, [x1, #0xf]
                        Word(im, dg_fn + 0x10u) == 0x8b1c8000u &&  // add x0, x0, x28, lsl #32
                        Word(im, dg_fn + 0x14u) == 0x37200440u &&  // tbnz w0, #4, +0x88
                        Word(im, dg_fn + 0x30u) == 0xf9402370u &&  // ldr x16, [x27, #0x40] (sentinel)
                        Word(im, dg_fn + 0x9cu) == 0x9100c2c0u &&  // add x0, x22, #0x30 (return false)
                        Word(im, dg_fn + 0xa0u) == 0xaa1d03efu &&  // mov x15, x29
                        Word(im, dg_fn + 0xa4u) == 0xa8c179fdu &&  // ldp x29, x30, [x15], #0x10
                        Word(im, dg_fn + 0xa8u) == kRet) {
                        dock_gest = dg_fn + 0x14u;
                        ++dock_gest_hits;
                    }
                }
            }

            // B4. GestureModeAppWidgetState._shouldSkipPreStart (22/22).
            if (w_next == 0x37200320u &&              // tbnz w0, #4, +0x64
                off >= scan_start + 0xc0u &&
                Word(im, off + 0x08u) == 0xf85f83a0u &&  // ldur x0, [x29, #-0x8]
                Word(im, off + 0x0cu) == 0xf8423001u &&  // ldur x1, [x0, #0x23]
                Word(im, off + 0x10u) == 0xf100083fu &&  // cmp x1, #0x2
                Word(im, off + 0x14u) == 0x540002a1u) {  // b.ne +0x54
                for (size_t back = 0x60u; back < 0xc0u; back += 4u) {
                    const size_t p = off - back;
                    const uint32_t w_ld = Word(im, p - 8u);
                    if (IsLdurW(w_ld, 0u, 1u) &&
                        kh::arm64::DecodeSignedImm9(w_ld) == off_is_pad &&
                        Word(im, p - 4u) == 0x8b1c8021u &&
                        DecodeTbz14(im, p, 0x36000000u, 1u, 4u) == off + 8u) {
                        skip_pre_start = p;
                        skip_pre_start_check = off + 8u;
                        skip_pre_start_word = Word(im, p);
                        ++skip_pre_start_hits;
                        break;
                    }
                }
            }

            // B5. GestureModeAppWidgetState.startGestureAppMode (22/22).
            if (w_next == 0x37200240u &&              // tbnz w0, #4, +0x48
                off >= scan_start + 0xc0u) {
                bool has_defer = false;
                for (size_t fwd = 0x20u; fwd < 0x40u; fwd += 4u) {
                    if (Word(im, off + fwd) == 0xf100083fu &&              // cmp x1, #0x2
                        (Word(im, off + fwd + 4u) & 0xff00001fu) == 0x54000001u &&  // b.ne
                        Word(im, off + fwd + 8u) == 0xf85f83a0u &&         // ldur x0, [x29, #-0x8]
                        Word(im, off + fwd + 0x0cu) == 0x910082c1u) {      // add x1, x22, #0x20
                        has_defer = true;
                        break;
                    }
                }
                if (has_defer) {
                    for (size_t back = 0x50u; back < 0xc0u; back += 4u) {
                        const size_t p = off - back;
                        const uint32_t w_ld = Word(im, p - 8u);
                        if (IsLdurW(w_ld, 0u, 1u) &&
                            kh::arm64::DecodeSignedImm9(w_ld) == off_is_pad &&
                            Word(im, p - 4u) == 0x8b1c8021u &&
                            DecodeTbz14(im, p, 0x36000000u, 1u, 4u) == off + 8u) {
                            start_app_mode = p;
                            start_app_mode_defer = off + 8u;
                            start_app_mode_word = Word(im, p);
                            ++start_app_mode_hits;
                            break;
                        }
                    }
                }
            }
        }
    }

    if (handle_down_hits != 1u) {
        Fail(why, handle_down_hits ? "ambiguous _IconGestureWrapperState._handleDown"
                                   : "missing _IconGestureWrapperState._handleDown");
        return {};
    }
    if (hit_test_hits > 1u) {
        Fail(why, "ambiguous _IconGestureWrapperState._hitTestIconHot");
        return {};
    }
    if (build_tag_hits != 1u) {
        Fail(why, build_tag_hits ? "ambiguous SfAnimIconPreloader._buildTag"
                                 : "missing SfAnimIconPreloader._buildTag");
        return {};
    }
    if (start_app_hits != 1u) {
        Fail(why, start_app_hits ? "ambiguous AppLauncherHelper.startApp"
                                 : "missing AppLauncherHelper.startApp");
        return {};
    }
    if (start_app_pre_hits != 1u) {
        Fail(why, start_app_pre_hits ? "ambiguous AppLauncherHelper.startAppPreStartup"
                                     : "missing AppLauncherHelper.startAppPreStartup");
        return {};
    }
    if (cell_width_hits != 1u) {
        Fail(why, cell_width_hits ? "ambiguous ShortcutMenuUtils.obtainCellWidth"
                                  : "missing ShortcutMenuUtils.obtainCellWidth");
        return {};
    }
    if (cancel_uninstall_hits != 1u) {
        Fail(why, cancel_uninstall_hits ? "ambiguous UninstallDialogGetxController.getDragSourceForCancelUninstall"
                                        : "missing UninstallDialogGetxController.getDragSourceForCancelUninstall");
        return {};
    }
    if (calc_hits != 1u) {
        Fail(why, calc_hits ? "ambiguous HotseatLayoutCalculator.calculate"
                            : "missing HotseatLayoutCalculator.calculate");
        return {};
    }
    if (pair_in_dock_hits != 1u) {
        Fail(why, pair_in_dock_hits ? "ambiguous AppLauncherHelper._isPairIconInDock"
                                    : "missing AppLauncherHelper._isPairIconInDock");
        return {};
    }

    // Resolve HotSeatsConstants2.calcScaledIconSize (+0xc4) & verify HotSeatsConstants2.cellWidth (GridConfig + 0x2b).
    size_t calc_scaled_icon = 0u, calc_scaled_icon_hits = 0u, cell_width_getter_hits = 0u;
    index.VisitEntries([&](size_t va, uint32_t w8) {
        if ((w8 & 0xfc000000u) == 0x94000000u &&
            Call(im, va + 0x08u) == dock_grid_config_fn &&
            Word(im, va + 0x0cu) == 0xfc42b000u &&   // ldur d0, [x0, #0x2b] (GridConfig.cellWidth)
            Word(im, va + 0x10u) == 0xaa1d03efu &&   // mov x15, x29
            Word(im, va + 0x14u) == 0xa8c179fdu &&   // ldp x29, x30, [x15], #0x10
            Word(im, va + 0x18u) == kRet) {
            ++cell_width_getter_hits;
        }
        if (w8 == 0xd10061efu &&                     // sub x15, x15, #0x18
            Word(im, va + 0x0cu) == 0xfc1f83a0u &&   // stur d0, [x29, #-0x8]
            Call(im, va + 0x10u) == dock_grid_config_fn &&
            Call(im, va + 0x24u) == dock_grid_config_fn &&
            Call(im, va + 0x60u) == dock_grid_config_fn &&
            Call(im, va + 0x74u) == dock_grid_config_fn &&
            Call(im, va + 0x88u) == dock_grid_config_fn &&
            Word(im, va + 0xb4u) == 0xfc5f03a0u &&   // ldur d0, [x29, #-0x10] (iconSize)
            Word(im, va + 0xb8u) == 0x1e621801u &&   // fdiv d1, d0, d2
            Word(im, va + 0xbcu) == 0xfc5f83a0u &&   // ldur d0, [x29, #-0x8] (cellWidth)
            Word(im, va + 0xc0u) == 0x1e610802u &&   // fmul d2, d0, d1
            Word(im, va + 0xc4u) == 0x4ea21c40u &&   // mov v0.16b, v2.16b
            Word(im, va + 0xc8u) == 0x14000006u &&   // b +0x18 (epilogue)
            Word(im, va + 0xe8u) == kRet) {
            calc_scaled_icon = va + 0xc4u;
            ++calc_scaled_icon_hits;
        }
        return true;
    });
    if (calc_scaled_icon_hits != 1u || cell_width_getter_hits != 1u) {
        Fail(why, cell_width_getter_hits != 1u
                      ? "HotSeatsConstants2.cellWidth contract mismatch"
                      : (calc_scaled_icon_hits ? "ambiguous HotSeatsConstants2.calcScaledIconSize"
                                               : "missing HotSeatsConstants2.calcScaledIconSize"));
        return {};
    }

    PadDockSites out{};
    out.ctrl_to = ctrl_to_fn + 0x84u;
    out.compute_show = compute_show_fn + 0xf4u;
    out.show_normal = show_normal_fn + 0xecu;
    out.dispatch_tbnz = dispatch_tbnz;
    out.dispatch_phone = dispatch_phone;
    out.dispatch_word = dispatch_word;
    out.hs_is_pad = hs_is_pad_fn + 0x04u;
    out.dc_is_pad = dc_is_pad_fn + 0x08u;
    out.is_pad_hotseat = is_pad_hotseat_fn + 0x68u;
    out.large_dock_item = large_dock_fn + 0x80u;
    out.item_spacing = spacing_fn + 0x0cu;
    out.recommend_max = recent.recommend_max;
    out.check_tasks_changed = recent.check_tasks_changed;
    out.check_tasks_word = recent.check_tasks_word;
    out.show_search = search_fn + 0x08u;
    out.show_xiaoai = xiaoai_fn + 0x08u;
    out.mount_closing = mount_closing_site;
    out.mount_normal = mount_normal_site;
    out.mount_normal_word = Word(im, mount_normal_site);
    out.mount_normal_skip = DecodeTbz14(im, mount_normal_site, 0x37000000u, 1u, 4u);
    out.handle_down = handle_down;
    out.handle_down_skip = handle_down_skip;
    out.handle_down_word = handle_down_word;
    out.hit_test = hit_test;
    out.hit_test_skip = hit_test_skip;
    out.hit_test_word = hit_test_word;
    out.build_tag = build_tag;
    out.start_app = start_app;
    out.start_app_word = start_app_word;
    out.start_app_pre = start_app_pre;
    out.start_app_pre_word = start_app_pre_word;
    out.cell_width_fold = cell_width_fold;
    out.cell_width_pad = cell_width_pad;
    out.cancel_uninstall = cancel_uninstall;
    out.calc_pre = calc_pre;
    out.calc_widen = calc_widen;
    out.calc_height = calc_height;
    out.calc_hpad = calc_hpad;
    out.calc_scaled_icon = calc_scaled_icon;
    out.handle_pan_down = handle_pan_down;
    out.handle_pan_down_skip = handle_pan_down_skip;
    out.handle_pan_down_word = handle_pan_down_word;
    out.ovl_hs_type = ovl_hs_type;
    out.ovl_hs_skip = ovl_hs_skip;
    out.ovl_hs_skip_target = ovl_hs_skip_target;
    out.ovl_hs_skip_word = ovl_hs_skip_word;
    out.margin_bottom = margin_bottom;
    out.pair_in_dock = pair_in_dock;

    // Optional Phase B (Floating Dock): fail-closed independently so Phase A never fails.
    size_t b2_fn = 0u, b2_hits = 0u;
    size_t dock_exists = 0u, dock_exists_hits = 0u;
    int32_t dock_settings_off = -1;
    int32_t off_dock_rx = -1;
    size_t qs_horiz = 0u, qs_horiz_proceed = 0u, qs_horiz_hits = 0u;
    uint32_t qs_horiz_word = 0u;
    size_t qs_set = 0u, qs_set_skip = 0u, qs_set_hits = 0u;
    uint32_t qs_set_word = 0u;
    size_t non_gest = 0u, non_gest_skip = 0u, non_gest_hits = 0u;
    uint32_t non_gest_word = 0u;
    size_t vel_enabled = 0u, vel_enabled_skip = 0u, vel_enabled_hits = 0u;
    uint32_t vel_enabled_word = 0u;
    // Optional atomic Phase B idle-guard subgroup (B16..B19), folded into existing passes.
    size_t bsa_fn = 0u, bsa_hits = 0u;
    size_t close_win_hidden = 0u, close_win_hits = 0u;
    size_t draw_frame_hidden = 0u, draw_frame_composite = 0u, draw_frame_skip = 0u;
    uint32_t draw_frame_word = 0u, draw_fv_field_word = 0u;
    size_t draw_frame_hits = 0u;

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // B2. GlobalHotseatWindowManager.createHotseatWindow (caller of _buildDockLayout).
        if (build_layout_hits == 1u &&
            (w8 & 0xffc003ffu) == 0xd10001efu &&
            Word(im, va + 0x64u) == 0x36200101u &&  // tbz w1, #4, +0x20
            Word(im, va + 0x60u) == 0x8b1c8021u &&
            IsLdurW(Word(im, va + 0x5cu), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x5cu)) == off_is_pad &&
            Call(im, va + 0x58u) == inst_find_fn &&
            BodyCallsTarget(im, va, 0x80u, 0x580u, build_layout_fn)) {
            b2_fn = va;
            ++b2_hits;
        }

        // B6. RemoteAnimationManager.dockExists (0xe0).
        if (w8 == 0xd10021efu &&
            Call(im, va + 0x44u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x48u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x48u)) == off_is_pad &&
            Word(im, va + 0x4cu) == 0x8b1c8021u &&
            Word(im, va + 0x50u) == 0x37200061u &&  // tbnz w1, #4, +0xc
            Word(im, va + 0x54u) == 0x910082c0u &&  // add x0, x22, #0x20
            Word(im, va + 0x58u) == 0x1400001fu &&  // b +0x7c
            Call(im, va + 0x94u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x98u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x98u)) == off_is_fold &&
            Word(im, va + 0xa0u) == 0x37200181u &&  // tbnz w1, #4, +0x30
            Call(im, va + 0xc8u) == rx_value_fn &&
            Word(im, va + 0xd0u) == 0x9100c2c0u &&
            Word(im, va + 0xdcu) == kRet) {
            const int32_t ds = LdrUimm64Off(Word(im, va + 0xa8u), 0u, 0u);
            const uint32_t w_rx = Word(im, va + 0xc0u);
            const int32_t rx_f = IsLdurW(w_rx, 0u, 1u) ? kh::arm64::DecodeSignedImm9(w_rx) : -1;
            if (ds > 0 && ValidBoolField(rx_f)) {
                dock_exists = va + 0x50u;
                dock_settings_off = ds;
                off_dock_rx = rx_f;
                ++dock_exists_hits;
            }
        }

        // B9. GestureTouchEventTracker._isQuickSwitchHorizontalIntent (22/22).
        if (w8 == 0xd10061efu &&
            Word(im, va + 0x0cu) == 0xf81f83a1u &&  // stur x1, [x29, #-0x8]
            Word(im, va + 0x10u) == 0xd2800061u &&  // mov x1, #3 (3-slot closure context)
            Call(im, va + 0x5cu) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x68u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x68u)) == off_is_pad &&
            Word(im, va + 0x6cu) == 0x8b1c8021u) {
            const size_t proceed = DecodeTbz14(im, va + 0x70u, 0x36000000u, 1u, 4u);
            if (proceed == va + 0x84u &&
                Word(im, va + 0x74u) == 0x9100c2c0u &&  // add x0, x22, #0x30 (return false)
                Word(im, va + 0x80u) == kRet) {
                for (size_t at = va + 0x180u; at + 8u <= va + 0x340u; at += 4u) {
                    if (Word(im, at) == kPrologue0 && Word(im, at + 4u) == kPrologue1) break;
                    if (Word(im, at) == 0x1e601000u &&      // fmov d0, #2.0
                        Word(im, at + 4u) == 0x1e6008a1u) { // fmul d1, d5, d0
                        qs_horiz = va + 0x70u;
                        qs_horiz_proceed = proceed;
                        qs_horiz_word = Word(im, qs_horiz);
                        ++qs_horiz_hits;
                        break;
                    }
                }
            }
        }

        // B10. GestureGlobalController.isQuickSwitching= (22/22).
        if ((w8 == 0xd10081efu || w8 == 0xd10061efu || w8 == 0xd100a1efu) &&
            Word(im, va + 0x0cu) == 0xf81f83a1u &&  // stur x1, [x29, #-0x8]
            Word(im, va + 0x10u) == 0xf81f03a2u) {  // stur x2, [x29, #-0x10]
            for (size_t at = va + 0xd0u; at <= va + 0x180u; at += 4u) {
                if (Word(im, at) == kPrologue0 && Word(im, at + 4u) == kPrologue1) break;
                if (Call(im, at - 4u) != inst_find_fn ||
                    !IsLdurW(Word(im, at), 0u, 1u) ||
                    kh::arm64::DecodeSignedImm9(Word(im, at)) != off_is_pad ||
                    Word(im, at + 4u) != 0x8b1c8021u) {
                    continue;
                }
                const size_t br = at + 8u;
                const size_t skip = DecodeTbz14(im, br, 0x37000000u, 1u, 4u);
                if (skip <= br + 0x40u || skip >= br + 0xc0u) continue;
                const size_t ep = kh::arm64::DecodeBranch26(im, skip - 4u, false);
                const size_t set_ignore_a = Call(im, skip - 8u);
                if (ep > skip + 0x40u && ep < skip + 0xe0u &&
                    set_ignore_a != 0u && set_ignore_a != inst_find_fn &&
                    Call(im, ep - 4u) == set_ignore_a &&
                    Word(im, skip - 12u) == 0xf85f03a2u &&  // ldur x2, [x29, #-0x10]
                    Word(im, ep - 8u) == 0xf85f03a2u &&
                    Word(im, ep) == 0xaa1603e0u &&          // mov x0, x22
                    Word(im, ep + 12u) == kRet) {
                    qs_set = br;
                    qs_set_skip = skip;
                    qs_set_word = Word(im, br);
                    ++qs_set_hits;
                    break;
                }
            }
        }

        // B11. GestureModeAppWidgetState._isPadNonGestureTouch (optional 0..1, 9209+).
        if (w8 == 0xd10061efu &&
            Word(im, va + 0x0cu) == 0xf81f83a1u &&
            Word(im, va + 0x10u) == 0xf81f03a2u &&
            Call(im, va + 0x4cu) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x50u), 0u, 1u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x50u)) == off_is_pad &&
            Word(im, va + 0x54u) == 0x8b1c8021u &&
            Call(im, va + 0x80u) == rx_value_fn &&
            Word(im, va + 0x94u) == 0xd27c0001u &&  // eor x1, x0, #0x10
            Word(im, va + 0xa0u) == 0x9100c2c0u &&  // add x0, x22, #0x30
            Word(im, va + 0xacu) == kRet) {
            const size_t skip = DecodeTbz14(im, va + 0x58u, 0x37000000u, 1u, 4u);
            if (skip == va + 0xa0u) {
                non_gest = va + 0x58u;
                non_gest_skip = skip;
                non_gest_word = Word(im, non_gest);
                ++non_gest_hits;
            }
        }

        // B12. GestureAnimVelocityTracker.isEnabled (optional 0..1, 1029+).
        if (w8 == 0xd10041efu &&
            Word(im, va + 0x0cu) == 0xf81f83a1u &&
            Call(im, va + 0x48u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x58u), 1u, 2u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x58u)) == off_is_pad &&
            Word(im, va + 0x5cu) == 0x8b1c8042u &&  // add x2, x2, x28, lsl #32
            Word(im, va + 0x64u) == 0xf85f83a1u &&  // ldur x1, [x29, #-0x8]
            Word(im, va + 0x68u) == 0xb8407022u &&  // ldur w2, [x1, #0x7]
            Word(im, va + 0xa0u) == 0x9100c2c0u &&  // add x0, x22, #0x30
            Word(im, va + 0xacu) == kRet) {
            const size_t skip = DecodeTbz14(im, va + 0x60u, 0x37000000u, 2u, 4u);
            if (skip == va + 0xa0u) {
                vel_enabled = va + 0x60u;
                vel_enabled_skip = skip;
                vel_enabled_word = Word(im, vel_enabled);
                ++vel_enabled_hits;
            }
        }

        // B18 anchor: BaseOverlayView.setAlpha (0x120, unboxed viewId > 0 and alpha in [0.0, 1.0]).
        if (w8 == 0xd10101efu &&
            Word(im, va + 0x24u) == 0xf8407003u &&  // ldur x3, [x0, #7] (viewId)
            Word(im, va + 0x2cu) == 0xf100007fu &&  // cmp x3, #0
            Word(im, va + 0x30u) == 0x5400010du &&  // b.le early_return
            Word(im, va + 0x38u) == 0x6e211c21u &&  // eor v1.16b, v1.16b, v1.16b
            Word(im, va + 0x3cu) == 0x1e602020u &&  // fcmp d1, d0
            Word(im, va + 0x40u) == 0x5400008cu &&  // b.gt early_return
            Word(im, va + 0x44u) == 0x1e6e1001u &&  // fmov d1, #1.0
            Word(im, va + 0x48u) == 0x1e612000u &&  // fcmp d0, d1
            Word(im, va + 0x4cu) == 0x5400006du) {  // b.le apply
            bsa_fn = va;
            ++bsa_hits;
        }

        // B17: GlobalHotseatWindowManager.closeHotseatWindow unconditional post-remove join point.
        if (w8 == 0xd10021efu) {
            for (size_t at = va + 0x20u; at <= va + 0xa8u; at += 4u) {
                if (Word(im, at) == kPrologue0 && Word(im, at + 4u) == kPrologue1) break;
                if (Call(im, at) != rx_value_fn) continue;
                if (Word(im, at - 0x08u) == 0xb840b001u &&  // ldur w1, [x0, #0xb]
                    Word(im, at - 0x04u) == 0x8b1c8021u &&  // add x1, x1, x28, lsl #32
                    Word(im, at + 0x04u) == 0x6b16001fu &&  // cmp w0, w22
                    Word(im, at + 0x08u) == 0x54000060u &&  // b.eq +0xc (lands on at + 0x14)
                    Word(im, at + 0x0cu) == 0xaa0003e1u &&  // mov x1, x0
                    Call(im, at + 0x10u) != 0u &&           // bl OverlayViewLight.remove
                    Word(im, at + 0x14u) == 0xf85f83a0u &&  // ldur x0, [x29, #-0x8] (join)
                    Word(im, at + 0x48u) == 0xb801f036u &&  // stur w22, [x1, #0x1f]
                    Word(im, at + 0x4cu) == 0x9100c2c2u &&  // add x2, x22, #0x30 (false)
                    Word(im, at + 0x50u) == 0xb8023022u &&  // stur w2, [x1, #0x23]
                    Word(im, at + 0x54u) == 0xb8027022u &&  // stur w2, [x1, #0x27]
                    Word(im, at + 0x58u) == 0xb802b022u &&  // stur w2, [x1, #0x2b]
                    Word(im, at + 0x5cu) == 0xb8033036u) {  // stur w22, [x1, #0x33]
                    close_win_hidden = at + 0x14u;
                    ++close_win_hits;
                    break;
                }
            }
        }

        // B19: RendererBinding.drawFrame + 0x314 (empty _dirtyViewIds fallback loop).
        if (Word(im, va + 0x310u) == 0xcb000041u &&  // sub x1, x2, x0 (_dirtyViewIds.length)
            Word(im, va + 0x318u) == 0xf85803a4u &&  // ldur x4, [x29, #-0x80] (renderView)
            Word(im, va + 0x320u) == 0x8b1c8000u &&  // add x0, x0, x28, lsl #32
            Word(im, va + 0x324u) == 0xf8407002u) {  // ldur x2, [x0, #7] (viewId)
            const uint32_t w_cbz = Word(im, va + 0x314u);
            const uint32_t w_fv1 = Word(im, va + 0x31cu);
            if ((w_cbz & 0xff00001fu) == 0xb4000001u && IsLdurW(w_fv1, 4u, 0u)) {
                const int32_t fv_off = kh::arm64::DecodeSignedImm9(w_fv1);
                const size_t comp_va = kh::arm64::DecodeRelative(im, va + 0x314u, 19u, 5u);
                if (ValidBoolField(fv_off) && comp_va > va + 0x328u && comp_va < va + 0x3a0u) {
                    const uint32_t w_beq = Word(im, comp_va - 4u);
                    const size_t skip_va = ((w_beq & 0xff00001fu) == 0x54000000u)
                        ? kh::arm64::DecodeRelative(im, comp_va - 4u, 19u, 5u)
                        : 0u;
                    const uint32_t w_fv2 = Word(im, comp_va + 4u);
                    const size_t loop_back = skip_va
                        ? kh::arm64::DecodeBranch26(im, skip_va + 8u, false)
                        : 0u;
                    if (skip_va > comp_va + 0x40u && skip_va < comp_va + 0xc0u &&
                        Word(im, comp_va) == 0xf85803a1u &&
                        IsLdurW(w_fv2, 1u, 0u) &&
                        kh::arm64::DecodeSignedImm9(w_fv2) == fv_off &&
                        Word(im, comp_va + 8u) == 0x8b1c8000u &&
                        Word(im, comp_va + 0x0cu) == 0xf8407002u &&
                        Word(im, skip_va) == 0xf85883a0u &&
                        Word(im, skip_va + 4u) == 0xf85903a2u &&
                        loop_back >= va + 0x280u && loop_back < va + 0x300u) {
                        draw_frame_hidden = va + 0x314u;
                        draw_frame_composite = comp_va;
                        draw_frame_skip = skip_va;
                        draw_frame_word = w_cbz;
                        draw_fv_field_word = TriggerField(w_fv1);
                        ++draw_frame_hits;
                    }
                }
            }
        }
        return true;
    });

    size_t addon_init = 0u, addon_init_proceed = 0u, addon_init_hits = 0u;
    uint32_t addon_init_word = 0u;
    size_t has_floating = 0u, has_floating_fallback = 0u, has_floating_hits = 0u;
    uint32_t has_floating_word = 0u;
    size_t track_anim = 0u, track_anim_hits = 0u;
    size_t set_alpha_hidden = 0u, set_alpha_hits = 0u;
    uint32_t set_alpha_word = 0u;

    if (b2_hits == 1u && dock_exists_hits == 1u && safe_area_hits == 1u) {
        index.VisitEntries([&](size_t va, uint32_t w8) {
            // B1. DockWindowAddon._waitForInitializationAndCreateWindow (caller of createHotseatWindow).
            if ((w8 & 0xffc003ffu) == 0xd10001efu &&
                Word(im, va + 0x110u) == 0x8b1c8021u &&
                IsLdurW(Word(im, va + 0x10cu), 0u, 1u) &&
                kh::arm64::DecodeSignedImm9(Word(im, va + 0x10cu)) == off_is_pad &&
                Word(im, va + 0x158u) == 0x8b1c8021u &&
                IsLdurW(Word(im, va + 0x154u), 0u, 1u) &&
                kh::arm64::DecodeSignedImm9(Word(im, va + 0x154u)) == off_is_fold) {
                const size_t t1 = DecodeTbz14(im, va + 0x114u, 0x36000000u, 1u, 4u);
                const size_t t2 = DecodeTbz14(im, va + 0x15cu, 0x36000000u, 1u, 4u);
                if (t1 > va + 0x114u && t1 == t2 &&
                    BodyCallsTarget(im, va, 0x180u, 0x740u, b2_fn)) {
                    addon_init = va + 0x114u;
                    addon_init_proceed = t1;
                    addon_init_word = Word(im, addon_init);
                    ++addon_init_hits;
                }
            }

            if ((w8 == 0xd10021efu || w8 == 0xd10041efu) &&
                Call(im, va + 0x44u) == inst_find_fn &&
                IsLdurW(Word(im, va + 0x48u), 0u, 1u) &&
                kh::arm64::DecodeSignedImm9(Word(im, va + 0x48u)) == off_is_pad &&
                Word(im, va + 0x4cu) == 0x8b1c8021u) {
                // B7a. _dockHasFloatingWindow (7722..0308, 0x90).
                if (w8 == 0xd10021efu &&
                    Word(im, va + 0x50u) == 0x37200061u &&
                    Word(im, va + 0x54u) == 0x910082c0u &&
                    Word(im, va + 0x58u) == 0x1400000bu &&
                    LdrUimm64Off(Word(im, va + 0x60u), 0u, 0u) == dock_settings_off &&
                    IsLdurW(Word(im, va + 0x78u), 0u, 1u) &&
                    kh::arm64::DecodeSignedImm9(Word(im, va + 0x78u)) == off_dock_rx &&
                    Call(im, va + 0x80u) == rx_value_fn &&
                    Word(im, va + 0x8cu) == kRet) {
                    has_floating = va + 0x50u;
                    has_floating_fallback = va + 0x5cu;
                    has_floating_word = 0x37200061u;
                    ++has_floating_hits;
                // B7b. _dockHasFloatingWindow (0330..1036, 0xe8).
                } else if (w8 == 0xd10041efu &&
                           Word(im, va + 0x50u) == 0x37200321u &&
                           LdrUimm64Off(Word(im, va + 0x58u), 0u, 0u) == hwm_static_off &&
                           Word(im, va + 0xa8u) == 0x36200060u &&
                           Word(im, va + 0xacu) == 0x910082c0u &&
                           Word(im, va + 0xb0u) == 0x1400000bu &&
                           LdrUimm64Off(Word(im, va + 0xb8u), 0u, 0u) == dock_settings_off &&
                           IsLdurW(Word(im, va + 0xd0u), 0u, 1u) &&
                           kh::arm64::DecodeSignedImm9(Word(im, va + 0xd0u)) == off_dock_rx &&
                           Call(im, va + 0xd8u) == rx_value_fn &&
                           Word(im, va + 0xe4u) == kRet) {
                    has_floating = va + 0x50u;
                    has_floating_fallback = va + 0xb4u;
                    has_floating_word = 0x37200321u;
                    ++has_floating_hits;
                // B8. FloatingDockAnimationTracker._shouldTrack (0xd4).
                } else if (w8 == 0xd10041efu &&
                           Word(im, va + 0x50u) == 0x372003a1u &&
                           LdrUimm64Off(Word(im, va + 0x58u), 0u, 0u) == dock_settings_off &&
                           Call(im, va + 0x78u) == rx_value_fn &&
                           Word(im, va + 0x7cu) == 0x36200240u &&
                           LdrUimm64Off(Word(im, va + 0x84u), 0u, 0u) == hwm_static_off &&
                           Word(im, va + 0xb4u) == 0xb840f022u &&
                           Word(im, va + 0xc4u) == 0x9100c2c0u &&
                           Word(im, va + 0xd0u) == kRet) {
                    track_anim = va + 0x50u;
                    ++track_anim_hits;
                }
            }

            // B18: GlobalHotseatWindowManager.setWindowAlpha pre-BaseOverlayView.setAlpha load.
            if (bsa_hits == 1u && (w8 & 0xffc003ffu) == 0xd10001efu) {
                for (size_t at = va + 0x20u; at <= va + 0x48u; at += 4u) {
                    if (Word(im, at) == kPrologue0 && Word(im, at + 4u) == kPrologue1) break;
                    if (Call(im, at) != bsa_fn) continue;
                    const uint32_t w_ld = Word(im, at - 0x04u);
                    const bool modern_rx =
                        Word(im, at - 0x20u) == 0xb840b020u &&
                        Word(im, at - 0x1cu) == 0x8b1c8000u &&
                        Word(im, at - 0x18u) == 0xaa0003e1u;
                    const bool legacy_rx =
                        Word(im, at - 0x1cu) == 0xb840b001u &&
                        Word(im, at - 0x18u) == 0x8b1c8021u;
                    if ((modern_rx || legacy_rx) &&
                        Call(im, at - 0x14u) == rx_value_fn &&
                        Word(im, at - 0x10u) == 0x6b16001fu &&  // cmp w0, w22
                        Word(im, at - 0x0cu) == 0x54000080u &&  // b.eq +0x10 (skip setAlpha)
                        Word(im, at - 0x08u) == 0xaa0003e1u &&  // mov x1, x0
                        (w_ld & 0xffe00fffu) == 0xfc4003a0u) {  // ldur d0, [x29, #simm9]
                        set_alpha_hidden = at - 0x04u;
                        set_alpha_word = w_ld;
                        ++set_alpha_hits;
                        break;
                    }
                }
            }
            return true;
        });
    }

    if (build_layout_hits != 1u) {
        Fail(floating_why, build_layout_hits ? "ambiguous _buildDockLayout" : "missing _buildDockLayout");
    } else if (b2_hits != 1u) {
        Fail(floating_why, b2_hits ? "ambiguous createHotseatWindow" : "missing createHotseatWindow");
    } else if (addon_init_hits != 1u) {
        Fail(floating_why, addon_init_hits ? "ambiguous DockWindowAddon._waitForInitializationAndCreateWindow"
                                           : "missing DockWindowAddon._waitForInitializationAndCreateWindow");
    } else if (safe_area_hits != 1u) {
        Fail(floating_why, safe_area_hits ? "ambiguous GestureTouchEventTracker.getSafeAreaHeight"
                                          : "missing GestureTouchEventTracker.getSafeAreaHeight");
    } else if (skip_pre_start_hits != 1u) {
        Fail(floating_why, skip_pre_start_hits ? "ambiguous GestureModeAppWidgetState._shouldSkipPreStart"
                                               : "missing GestureModeAppWidgetState._shouldSkipPreStart");
    } else if (start_app_mode_hits != 1u) {
        Fail(floating_why, start_app_mode_hits ? "ambiguous GestureModeAppWidgetState.startGestureAppMode"
                                               : "missing GestureModeAppWidgetState.startGestureAppMode");
    } else if (dock_exists_hits != 1u) {
        Fail(floating_why, dock_exists_hits ? "ambiguous RemoteAnimationManager.dockExists"
                                            : "missing RemoteAnimationManager.dockExists");
    } else if (has_floating_hits != 1u) {
        Fail(floating_why, has_floating_hits ? "ambiguous _dockHasFloatingWindow"
                                             : "missing _dockHasFloatingWindow");
    } else if (track_anim_hits != 1u) {
        Fail(floating_why, track_anim_hits ? "ambiguous FloatingDockAnimationTracker._shouldTrack"
                                           : "missing FloatingDockAnimationTracker._shouldTrack");
    } else if (qs_horiz_hits != 1u) {
        Fail(floating_why, qs_horiz_hits ? "ambiguous GestureTouchEventTracker._isQuickSwitchHorizontalIntent"
                                         : "missing GestureTouchEventTracker._isQuickSwitchHorizontalIntent");
    } else if (qs_set_hits != 1u) {
        Fail(floating_why, qs_set_hits ? "ambiguous GestureGlobalController.isQuickSwitching="
                                       : "missing GestureGlobalController.isQuickSwitching=");
    } else if (dock_gest_hits != 1u) {
        Fail(floating_why, dock_gest_hits ? "ambiguous GlobalHotseatWindowManager.isDockGestureEnabled"
                                          : "missing GlobalHotseatWindowManager.isDockGestureEnabled");
    } else if (gmsm_hits != 1u) {
        Fail(floating_why, gmsm_hits ? "ambiguous _GestureModeHomeWidgetState.onTapDown"
                                     : "missing _GestureModeHomeWidgetState.onTapDown");
    } else if (non_gest_hits > 1u) {
        Fail(floating_why, "ambiguous GestureModeAppWidgetState._isPadNonGestureTouch");
    } else if (vel_enabled_hits > 1u) {
        Fail(floating_why, "ambiguous GestureAnimVelocityTracker.isEnabled");
    } else if (!ResolveTriggerSites(im, safe_area, skip_pre_start, start_app_mode, dock_gest - 0x14,
                                    rx_value_fn, out.floating)) {
        out.floating = {};
        Fail(floating_why, "missing or ambiguous Floating Dock trigger sites");
    } else {
        out.floating.addon_init = addon_init;
        out.floating.addon_init_proceed = addon_init_proceed;
        out.floating.addon_init_word = addon_init_word;
        out.floating.create_window = b2_fn + 0x64u;
        out.floating.safe_area = safe_area;
        out.floating.skip_pre_start = skip_pre_start;
        out.floating.skip_pre_start_check = skip_pre_start_check;
        out.floating.skip_pre_start_word = skip_pre_start_word;
        out.floating.start_app_mode = start_app_mode;
        out.floating.start_app_mode_defer = start_app_mode_defer;
        out.floating.start_app_mode_word = start_app_mode_word;
        out.floating.dock_exists = dock_exists;
        out.floating.has_floating = has_floating;
        out.floating.has_floating_fallback = has_floating_fallback;
        out.floating.has_floating_word = has_floating_word;
        out.floating.track_anim = track_anim;
        out.floating.qs_horiz = qs_horiz;
        out.floating.qs_horiz_proceed = qs_horiz_proceed;
        out.floating.qs_horiz_word = qs_horiz_word;
        out.floating.qs_set = qs_set;
        out.floating.qs_set_skip = qs_set_skip;
        out.floating.qs_set_word = qs_set_word;
        out.floating.non_gest = non_gest;
        out.floating.non_gest_skip = non_gest_skip;
        out.floating.non_gest_word = non_gest_word;
        out.floating.vel_enabled = vel_enabled;
        out.floating.vel_enabled_skip = vel_enabled_skip;
        out.floating.vel_enabled_word = vel_enabled_word;
        out.floating.dock_gest = dock_gest;
        out.floating.gmsm_slot_word = gmsm_slot_word;
        out.floating.gmsm_field_word = gmsm_field_word;

        // B16: resolve createHotseatWindow isLaptopMode check and pre-RxObjectMixin.value= mov x2, x0.
        uint32_t lmc_slot_word = 0u, laptop_field_word = 0u;
        size_t laptop_hits = 0u;
        for (size_t p = b2_fn + 0x0b0u; p <= b2_fn + 0x180u; p += 4u) {
            if (Word(im, p) == kPrologue0 && Word(im, p + 4u) == kPrologue1) break;
            if (Word(im, p) != 0xf9403f40u) continue;
            const uint32_t w_slot = Word(im, p + 0x04u);
            const uint32_t w_fld = Word(im, p + 0x1cu);
            if (LdrUimm64Off(w_slot, 0u, 0u) > 0 &&
                Word(im, p + 0x08u) == 0xf9402370u &&
                Word(im, p + 0x0cu) == 0x6b10001fu &&
                Word(im, p + 0x10u) == 0x54000061u &&
                IsLdurW(w_fld, 0u, 1u) &&
                ValidBoolField(kh::arm64::DecodeSignedImm9(w_fld)) &&
                Word(im, p + 0x20u) == 0x8b1c8021u &&
                Call(im, p + 0x24u) == rx_value_fn) {
                lmc_slot_word = w_slot | 0x210u;
                laptop_field_word = TriggerField(w_fld);
                ++laptop_hits;
            }
        }
        size_t create_win_hidden = 0u, create_win_hits = 0u;
        for (size_t p = b2_fn + 0x1e0u; p <= b2_fn + 0x440u; p += 4u) {
            if (Word(im, p) == kPrologue0 && Word(im, p + 4u) == kPrologue1) break;
            if (Call(im, p) != build_layout_fn) continue;
            for (size_t d = 0x14u; d <= 0x40u; d += 4u) {
                const size_t q = p + d;
                if (Word(im, q) == 0xaa0003e2u &&                 // mov x2, x0 (OverlayViewLight)
                    (Word(im, q + 0x04u) & 0xffe00fffu) == 0xf80003a0u &&  // stur x0, [x29, #slot]
                    Call(im, q + 0x08u) != 0u &&                  // bl RxObjectMixin.value=
                    Word(im, q + 0x0cu) == 0xf85883a2u &&         // ldur x2, [x29, #-0x78]
                    Word(im, q + 0x10u) == 0xb840b041u &&         // ldur w1, [x2, #0xb]
                    Word(im, q + 0x14u) == 0x8b1c8021u &&         // add x1, x1, x28, lsl #32
                    Call(im, q + 0x18u) == rx_value_fn &&         // bl RxObjectMixin.value
                    Word(im, q + 0x1cu) == 0xf81803a0u &&         // stur x0, [x29, #-0x80]
                    Word(im, q + 0x20u) == 0x6b16001fu) {         // cmp w0, w22
                    create_win_hidden = q;
                    ++create_win_hits;
                    break;
                }
            }
        }
        // Atomic optional idle-guard subgroup: commit all 4 sites only when every site is strictly unique.
        if (laptop_hits == 1u && create_win_hits == 1u && close_win_hits == 1u &&
            bsa_hits == 1u && set_alpha_hits == 1u && draw_frame_hits == 1u) {
            out.floating.create_win_hidden = create_win_hidden;
            out.floating.close_win_hidden = close_win_hidden;
            out.floating.set_alpha_hidden = set_alpha_hidden;
            out.floating.set_alpha_word = set_alpha_word;
            out.floating.draw_frame_hidden = draw_frame_hidden;
            out.floating.draw_frame_composite = draw_frame_composite;
            out.floating.draw_frame_skip = draw_frame_skip;
            out.floating.draw_frame_word = draw_frame_word;
            out.floating.lmc_slot_word = lmc_slot_word;
            out.floating.laptop_field_word = laptop_field_word;
            out.floating.draw_fv_field_word = draw_fv_field_word;
        }
    }

    return out;
}
