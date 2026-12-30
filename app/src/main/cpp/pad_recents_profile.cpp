// SPDX-License-Identifier: Apache-2.0
#include "pad_recents.h"
#include "arm64_aot_analyzer.h"

namespace {

constexpr uint32_t kPrologue0 = 0xa9bf79fdu;  // stp x29, x30, [x15, #-0x10]!
constexpr uint32_t kPrologue1 = 0xaa0f03fdu;  // mov x29, x15
constexpr uint32_t kMovX0Null = 0xaa1603e0u;  // mov x0, x22
constexpr uint32_t kMovX15X29 = 0xaa1d03efu;  // mov x15, x29
constexpr uint32_t kEpilogueLdp = 0xa8c179fdu;  // ldp x29, x30, [x15], #0x10
constexpr uint32_t kRet = 0xd65f03c0u;
constexpr uint32_t kTbzOp = 0x36000000u;
constexpr uint32_t kTbnzOp = 0x37000000u;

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

bool IsLdurWOff(uint32_t word, int32_t imm9, uint32_t* rt_out = nullptr) {
    if ((word & 0xffe00c00u) != 0xb8400000u) return false;
    if (kh::arm64::DecodeSignedImm9(word) != imm9) return false;
    if (rt_out) *rt_out = word & 0x1fu;
    return true;
}

bool IsAddDecompress(uint32_t word, uint32_t reg) {
    return word == (0x8b1c8000u | (reg << 5u) | reg);
}

bool ValidBoolField(int32_t off) {
    return off > 0 && (off & 3) == 3;
}

int32_t LdrUimm64Off(uint32_t word, uint32_t rn, uint32_t rt) {
    if ((word & 0xffc003ffu) != (0xf9400000u | (rn << 5u) | rt)) return -1;
    return static_cast<int32_t>(((word >> 10u) & 0xfffu) * 8u);
}

size_t FunctionEnd(const Arm64DartEntryIndex& im, size_t fn, size_t max_len) {
    return im.FunctionEnd(fn, max_len);
}

bool BodyHasCall(const Arm64DartEntryIndex& im, size_t fn, size_t end, size_t target,
                 size_t* first_site = nullptr) {
    if (target == 0u || (target & 3u) != 0u || (fn & 3u) != 0u || end <= fn + 8u) return false;
    const size_t limit = im.ExecutableRangeEnd(fn + 8u);
    if (limit >= end) {
        const auto* base = im.base;
        for (size_t at = fn + 8u; at < end; at += 4u) {
            const ptrdiff_t diff = static_cast<ptrdiff_t>(target) - static_cast<ptrdiff_t>(at);
            if (diff < -0x08000000 || diff >= 0x08000000) continue;
            const uint32_t want = 0x94000000u | (static_cast<uint32_t>(diff >> 2) & 0x03ffffffu);
            uint32_t w = 0u;
            memcpy(&w, base + at, sizeof(w));
            if (w == want) {
                if (first_site) *first_site = at;
                return true;
            }
        }
        return false;
    }
    for (size_t at = fn + 8u; at < end; at += 4u) {
        if (Call(im, at) == target) {
            if (first_site) *first_site = at;
            return true;
        }
    }
    return false;
}

size_t BodyCallCount(const Arm64DartEntryIndex& im, size_t fn, size_t end, size_t target) {
    if (target == 0u || (target & 3u) != 0u || (fn & 3u) != 0u || end <= fn + 8u) return 0u;
    size_t count = 0u;
    const size_t limit = im.ExecutableRangeEnd(fn + 8u);
    if (limit >= end) {
        const auto* base = im.base;
        for (size_t at = fn + 8u; at < end; at += 4u) {
            const ptrdiff_t diff = static_cast<ptrdiff_t>(target) - static_cast<ptrdiff_t>(at);
            if (diff < -0x08000000 || diff >= 0x08000000) continue;
            const uint32_t want = 0x94000000u | (static_cast<uint32_t>(diff >> 2) & 0x03ffffffu);
            uint32_t w = 0u;
            memcpy(&w, base + at, sizeof(w));
            if (w == want) ++count;
        }
        return count;
    }
    for (size_t at = fn + 8u; at < end; at += 4u) {
        if (Call(im, at) == target) ++count;
    }
    return count;
}

bool BodyHasWord(const IconHighlightImage& im, size_t fn, size_t end, uint32_t word,
                 size_t* first_site = nullptr) {
    for (size_t at = fn + 8u; at < end; at += 4u) {
        if (Word(im, at) == word) {
            if (first_site) *first_site = at;
            return true;
        }
    }
    return false;
}

bool PrecededByDeviceConfigLookup(const IconHighlightImage& im, size_t fn, size_t at,
                                  int32_t dc_slot, size_t inst_find_fn) {
    const size_t min_va = (at > fn + 0x70u) ? (at - 0x70u) : fn;
    for (size_t p = at; p > min_va; p -= 4u) {
        const size_t cur = p - 4u;
        const uint32_t w = Word(im, cur);
        // Either `ldr x?, [x?, #dc_slot]` or `BL Inst|find`.
        if (Call(im, cur) == inst_find_fn) return true;
        if ((w & 0xffc00000u) == 0xf9400000u) {
            const int32_t off = static_cast<int32_t>(((w >> 10u) & 0xfffu) * 8u);
            if (off == dc_slot) return true;
        }
    }
    return false;
}

// The longer isPad arm allocates a transform and returns it after initializing
// its child, callback and configuration fields. The branch skips this return.
bool PreShowTransform(const IconHighlightImage& im, const PadRecentsBranchSite& gate, size_t end) {
    const size_t p = gate.site;
    if (gate.word != 0x37200481u || gate.target >= end) return false;
    const size_t alloc = Call(im, p + 0x58);
    // MOVZ x2 carries the 32-byte instance tag below the relocatable class ID.
    return alloc && (Word(im, alloc) & 0xffe1ffff) == (0xd2800002 | (0x21c << 5)) &&
           (Word(im, alloc + 4) & 0xffe0001f) == 0xf2a00002 &&
           kh::arm64::DecodeBranch26(im, alloc + 8, false) &&
           Word(im, p + 0x5c) == 0xaa0003e1 &&
           Word(im, p + 0x60) == 0xf85d83a0 && Word(im, p + 0x64) == 0xb800b020 &&
           Word(im, p + 0x68) == 0xf85f83a0 && Word(im, p + 0x6c) == 0xb800f020 &&
           Word(im, p + 0x70) == 0xfc5a83a0 && Word(im, p + 0x74) == 0xfc013020 &&
           Word(im, p + 0x78) == 0xf85f03a0 && Word(im, p + 0x7c) == 0xb801b020 &&
           Word(im, p + 0x80) == 0xaa0103e0 && Word(im, p + 0x84) == kMovX15X29 &&
           Word(im, p + 0x88) == kEpilogueLdp && Word(im, p + 0x8c) == kRet &&
           Word(im, gate.target) == 0xf85b83a0;
}

// Finds a verified DeviceConfig.isPad branch (tbz/tbnz w<rt>, #4) starting from `start` up to `end`.
bool FindIsPadBranch(const IconHighlightImage& im, size_t fn, size_t start, size_t end,
                     int32_t off_is_pad, int32_t dc_slot, size_t inst_find_fn,
                     uint32_t expected_op, bool force_take, PadRecentsBranchSite* out,
                     size_t max_gap_words = 16u) {
    for (size_t at = start; at + 12u <= end; at += 4u) {
        uint32_t rt = 0u;
        if (!IsLdurWOff(Word(im, at), off_is_pad, &rt)) continue;
        if (!IsAddDecompress(Word(im, at + 4u), rt)) continue;
        if (!PrecededByDeviceConfigLookup(im, fn, at, dc_slot, inst_find_fn)) continue;
        for (size_t k = 2u; k <= max_gap_words && at + k * 4u < end; ++k) {
            const size_t br = at + k * 4u;
            const size_t tgt = DecodeTbz14(im, br, expected_op, rt, 4u);
            if (tgt != 0u) {
                if (out) *out = {br, tgt, Word(im, br), force_take};
                return true;
            }
            // Stop if rt is overwritten before the branch.
            const uint32_t wk = Word(im, br);
            if ((wk & 0xfc000000u) == 0x94000000u) break;
        }
    }
    return false;
}

bool AddBranch(PadRecentsSites* out, const PadRecentsBranchSite& b, const char** why,
               const char* name) {
    if (!b) return Fail(why, name);
    if (out->branch_count >= kPadRecentsMaxBranchSites) return Fail(why, "branch table overflow");
    for (size_t i = 0u; i < out->branch_count; ++i) {
        if (out->branches[i].site == b.site) return Fail(why, "duplicate branch site");
    }
    if (b.site == out->screen_aware.site) return Fail(why, "branch collides with screen_aware");
    out->branches[out->branch_count++] = b;
    return true;
}

bool AddStore(PadRecentsSites* out, const PadRecentsStoreSite& st, const char** why,
              const char* name) {
    if (!st) return Fail(why, name);
    if (out->store_count >= kPadRecentsMaxStoreSites) return Fail(why, "store table overflow");
    for (size_t i = 0u; i < out->store_count; ++i) {
        if (out->stores[i].site == st.site) return Fail(why, "duplicate store site");
    }
    out->stores[out->store_count++] = st;
    return true;
}

}  // namespace

PadRecentsSites ResolvePadRecents(const Arm64DartEntryIndex& index, const char** why) {
    if (why) *why = nullptr;
    const Arm64DartEntryIndex& im = index;
    if (!ValidateArm64DartImage(im)) {
        Fail(why, "invalid Dart image");
        return {};
    }

    // -------------------------------------------------------------------------
    // Pass 1: Root anchors (zero dependencies).
    //   - _TaskWidgetState._headerIconSize -> inst_find_fn, off_is_pad, dc_slot
    //   - RecentUtils.taskViewHeaderHeight
    //   - RecentsViewController.getLayoutType -> dtm_init_fn
    // -------------------------------------------------------------------------
    size_t header_icon_fn = 0u, header_icon_hits = 0u;
    size_t inst_find_fn = 0u;
    int32_t off_is_pad = -1;
    int32_t dc_slot = -1;

    size_t header_height_fn = 0u, header_height_hits = 0u;
    size_t get_layout_fn = 0u, get_layout_hits = 0u;

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // 1. _TaskWidgetState._headerIconSize (exact 0x70 bytes).
        if (w8 == 0xd10021efu &&
            Word(im, va + 0x0cu) == 0xf9403f40u &&  // ldr x0, [x26, #0x78]
            Word(im, va + 0x50u) == 0x37200081u &&  // tbnz w1, #4, +0x10
            Word(im, va + 0x60u) == 0x1e67d000u &&  // fmov d0, #30.0
            Word(im, va + 0x64u) == kMovX15X29 &&
            Word(im, va + 0x68u) == kEpilogueLdp &&
            Word(im, va + 0x6cu) == kRet &&
            IsLdurW(Word(im, va + 0x48u), 0u, 1u) &&
            IsAddDecompress(Word(im, va + 0x4cu), 1u)) {
            const size_t f = Call(im, va + 0x44u);
            const int32_t field = kh::arm64::DecodeSignedImm9(Word(im, va + 0x48u));
            const int32_t slot = LdrUimm64Off(Word(im, va + 0x10u), 0u, 0u);
            if (f != 0u && ValidBoolField(field) && slot > 0) {
                header_icon_fn = va;
                inst_find_fn = f;
                off_is_pad = field;
                dc_slot = slot;
                ++header_icon_hits;
            }
        }

        // 2. RecentUtils.taskViewHeaderHeight (exact 0xb8 bytes).
        if (w8 == 0xd10021efu &&
            Word(im, va + 0x0cu) == 0xf9403f40u &&
            Word(im, va + 0x5cu) == 0x37200082u &&  // tbnz w2, #4, +0x10
            Word(im, va + 0x74u) == 0xa9460740u &&  // ldp x0, x1, [x26, #0x60] (TLAB double)
            Word(im, va + 0x9cu) == kMovX15X29 &&
            Word(im, va + 0xa0u) == kEpilogueLdp &&
            Word(im, va + 0xa4u) == kRet &&
            IsLdurW(Word(im, va + 0x54u), 1u, 2u) &&
            IsAddDecompress(Word(im, va + 0x58u), 2u)) {
            header_height_fn = va;
            ++header_height_hits;
        }

        // 3. RecentsViewController.getLayoutType (exact 0x108 bytes, 5 rets).
        if (w8 == 0xd10061efu &&
            Word(im, va + 0x0cu) == 0xf81f83a1u &&  // stur x1, [x29, #-8]
            Word(im, va + 0x3cu) == 0xb8417001u &&  // ldur w1, [x0, #0x17] (DTM.isPad)
            Word(im, va + 0x40u) == 0x8b1c8021u &&
            Word(im, va + 0x44u) == 0x372000c1u &&  // tbnz w1, #4, +0x18
            Word(im, va + 0x58u) == kRet &&
            Word(im, va + 0x9cu) == 0x372000c0u &&  // tbnz w0, #4, +0x18
            Word(im, va + 0xb0u) == kRet &&
            Word(im, va + 0xbcu) == 0x372000c0u &&
            Word(im, va + 0xd0u) == kRet &&
            Word(im, va + 0xdcu) == 0x372000c0u &&
            Word(im, va + 0xf0u) == kRet &&
            Word(im, va + 0x104u) == kRet &&
            Call(im, va + 0x34u) != 0u) {
            get_layout_fn = va;
            ++get_layout_hits;
        }
        return true;
    });

    if (header_icon_hits != 1u) {
        Fail(why, header_icon_hits ? "ambiguous _TaskWidgetState._headerIconSize"
                                   : "missing _TaskWidgetState._headerIconSize");
        return {};
    }
    if (header_height_hits != 1u ||
        kh::arm64::DecodeSignedImm9(Word(im, header_height_fn + 0x54u)) != off_is_pad) {
        Fail(why, "RecentUtils.taskViewHeaderHeight contract mismatch");
        return {};
    }
    if (get_layout_hits != 1u) {
        Fail(why, get_layout_hits ? "ambiguous RecentsViewController.getLayoutType"
                                  : "missing RecentsViewController.getLayoutType");
        return {};
    }

    // -------------------------------------------------------------------------
    // Leaf scan: DeviceConfig.isPhone (exact 10-word leaf without stp x29, x30).
    // -------------------------------------------------------------------------
    size_t is_phone_fn = 0u, is_phone_hits = 0u;
    const uint32_t is_phone_w0 = 0xb8400022u | (uint32_t(off_is_pad & 0x1ff) << 12u);
    for (size_t r = 0u; r < im.range_count; ++r) {
        const auto& rng = im.ranges[r];
        if (!rng.executable || rng.end <= rng.begin + 0x28u) continue;
        for (size_t va = (rng.begin + 3u) & ~size_t(3u); va + 0x28u <= rng.end; va += 4u) {
            if (Word(im, va) == is_phone_w0 &&
                Word(im, va + 0x04u) == 0x8b1c8042u &&  // add x2, x2, x28, lsl #32
                Word(im, va + 0x08u) == 0x37200062u &&  // tbnz w2, #4, +0x0c
                Word(im, va + 0x0cu) == 0x910082c1u &&  // add x1, x22, #0x20
                Word(im, va + 0x10u) == 0x14000004u &&  // b +0x10
                IsLdurW(Word(im, va + 0x14u), 1u, 2u) &&
                Word(im, va + 0x18u) == 0x8b1c8042u &&
                Word(im, va + 0x1cu) == 0xaa0203e1u &&  // mov x1, x2
                Word(im, va + 0x20u) == 0xd27c0020u &&  // eor x0, x1, #0x10
                Word(im, va + 0x24u) == kRet) {
                is_phone_fn = va;
                ++is_phone_hits;
            }
        }
    }
    if (is_phone_hits != 1u) {
        Fail(why, is_phone_hits ? "ambiguous DeviceConfig.isPhone"
                                : "missing DeviceConfig.isPhone");
        return {};
    }

    // -------------------------------------------------------------------------
    // Pass 2:
    //   - DeviceConfig.getScreenAwareDeviceType -> fold_large_fn, fold_small_fn
    //   - RecentsViewController.refreshLayoutType -> rx_get_fn, rx_set_fn, rvc_layout_type_field
    //   - _RecentsClearAllButtonState.build (4 sites)
    //   - _TaskWidgetState._buildAccessibleIcon
    //   - _TaskWidgetState._buildTaskHeader
    //   - ActionPerformer._performHomeToRecents
    //   - RecentsTaskGridViewPadFoldState.build (store w3, [x2, #0x1b])
    //   - _TaskWidgetState._buildDismissAnimationTransform -> _buildOpacityScaleTransform
    //   - _TaskWidgetState._buildDragTransform
    //   - _TaskWidgetState._buildOpenTransform
    //   - _TaskWidgetState._handleDismissingAnimation
    //   - _GestureAnimTaskListWidgetState._maxVisibleCards
    // -------------------------------------------------------------------------
    size_t screen_aware_fn = 0u, screen_aware_hits = 0u;
    size_t fold_large_fn = 0u;
    size_t refresh_layout_fn = 0u, refresh_layout_hits = 0u;
    size_t rx_get_fn = 0u, rx_set_fn = 0u, log_with_tag_fn = 0u;
    uint32_t rvc_layout_type_mov = 0u;

    PadRecentsBranchSite clear_btn_sites[4]{};
    size_t clear_btn_hits = 0u;
    PadRecentsBranchSite accessible_icon_site{};
    size_t accessible_icon_hits = 0u;
    PadRecentsBranchSite task_header_site{};
    size_t task_header_hits = 0u;
    PadRecentsBranchSite home_to_recents_site{};
    size_t home_to_recents_hits = 0u;
    PadRecentsStoreSite grid_build_store{};
    size_t grid_build_hits = 0u;
    PadRecentsBranchSite dismiss_transform_site{};
    size_t dismiss_transform_hits = 0u;
    size_t opacity_scale_fn = 0u;
    PadRecentsBranchSite drag_transform_site{};
    size_t drag_transform_hits = 0u;
    PadRecentsBranchSite open_transform_site{};
    size_t open_transform_hits = 0u;
    PadRecentsBranchSite dismissing_anim_site{};
    size_t dismissing_anim_hits = 0u;
    size_t max_visible_fn = 0u, max_visible_hits = 0u;
    PadRecentsBranchSite max_visible_site{};
    size_t scroll_update_hits = 0u;
    PadRecentsBranchSite scroll_update_s1{}, scroll_update_s2{};
    size_t drag_end_hits = 0u;
    PadRecentsBranchSite drag_end_s1{}, drag_end_s2{};
    size_t build_anim_item_hits = 0u;
    PadRecentsBranchSite build_anim_item_s1{}, build_anim_item_s2{};
    size_t slide_anim_hits = 0u;
    PadRecentsBranchSite slide_anim_site{};
    size_t task_header_build_hits = 0u;
    PadRecentsBranchSite task_header_build_site{};
    size_t task_header_content_hits = 0u;
    PadRecentsBranchSite task_header_gap_site{}, task_header_icon_site{};

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // DeviceConfig.getScreenAwareDeviceType (exact 0x144 bytes).
        if (w8 == 0xd10021efu &&
            Word(im, va + 0x0cu) == 0xf9403f40u &&
            LdrUimm64Off(Word(im, va + 0x10u), 0u, 0u) == dc_slot &&
            IsLdurWOff(Word(im, va + 0x48u), off_is_pad) &&
            Word(im, va + 0x50u) == 0x372000c1u &&  // tbnz w1, #4, +0x18
            Word(im, va + 0x64u) == kRet &&
            Word(im, va + 0xb4u) == 0x372000c0u &&  // tbnz w0, #4, +0x18
            Word(im, va + 0xc8u) == kRet &&
            Word(im, va + 0x118u) == 0x372000c0u &&
            Word(im, va + 0x12cu) == kRet &&
            Word(im, va + 0x140u) == kRet &&
            Call(im, va + 0xb0u) != 0u &&
            Call(im, va + 0x114u) != 0u) {
            screen_aware_fn = va;
            fold_large_fn = Call(im, va + 0xb0u);
            ++screen_aware_hits;
        }

        // RecentsViewController.refreshLayoutType (SOLE caller of get_layout_fn).
        if (w8 == 0xd10081efu &&
            Call(im, va + 0x1cu) == get_layout_fn &&
            Word(im, va + 0x10u) == 0xb8716820u &&  // ldr w0, [x1, x17]
            Word(im, va + 0x14u) == 0x8b1c8000u &&
            Call(im, va + 0x28u) != 0u &&
            Call(im, va + 0x6cu) != 0u) {
            refresh_layout_fn = va;
            rvc_layout_type_mov = Word(im, va + 0x0cu);
            rx_set_fn = Call(im, va + 0x28u);
            rx_get_fn = Call(im, va + 0x6cu);
            log_with_tag_fn = Call(im, va + 0xb8u);
            ++refresh_layout_hits;
        }

        // _TaskWidgetState._buildAccessibleIcon (0x18c bytes, fmov d0, #30.0 after tbnz w1, #4, +0x10).
        if (w8 == 0xd10121efu &&
            Word(im, va + 0x58u) == 0x37200081u &&
            Word(im, va + 0x68u) == 0x1e67d000u &&
            IsLdurWOff(Word(im, va + 0x50u), off_is_pad) &&
            Call(im, va + 0x4cu) == inst_find_fn) {
            accessible_icon_site = {va + 0x58u, va + 0x68u, 0x37200081u, false};
            ++accessible_icon_hits;
        }

        // _TaskWidgetState._buildTaskHeader (fmov d0, #14.0 & #15.0 after tbnz w1, #4, +0x14).
        if (w8 == 0xd10141efu || w8 == 0xd10161efu) {
            const size_t end = FunctionEnd(im, va, 0x700u);
            size_t f14 = 0u;
            if (BodyHasWord(im, va, end, 0x1e659000u, &f14) &&  // fmov d0, #14.0
                f14 + 8u < end && Word(im, f14 + 8u) == 0x1e65d000u &&  // fmov d0, #15.0
                f14 >= va + 0x18u &&
                Word(im, f14 - 0x0cu) == 0x372000a1u &&
                IsLdurWOff(Word(im, f14 - 0x14u), off_is_pad)) {
                task_header_site = {f14 - 0x0cu, f14 + 8u, 0x372000a1u, false};
                ++task_header_hits;
            }
        }

        // _RecentsClearAllButtonState.build (4x isPad + fmov 20.0 / 18.0 / 12.0 / 5.0).
        if (w8 == 0xd10161efu || w8 == 0xd101a1efu) {
            const size_t end = FunctionEnd(im, va, 0x800u);
            size_t f20 = 0u, f5 = 0u;
            if (BodyHasWord(im, va, end, 0x1e669000u, &f20) &&  // fmov d0, #20.0
                f20 + 8u < end && Word(im, f20 + 8u) == 0x1e665000u &&  // fmov d0, #18.0
                BodyHasWord(im, va, end, 0x1e629000u, &f5)) {  // fmov d0, #5.0
                PadRecentsBranchSite s0{}, s1{}, s2{}, s3{};
                if (FindIsPadBranch(im, va, va + 0x80u, f20 + 4u, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &s0) &&
                    FindIsPadBranch(im, va, f20, f5, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &s1) &&
                    FindIsPadBranch(im, va, s1.site + 4u, f5 + 4u, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &s2) &&
                    FindIsPadBranch(im, va, f5, end, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &s3)) {
                    clear_btn_sites[0] = s0;
                    clear_btn_sites[1] = s1;
                    clear_btn_sites[2] = s2;
                    clear_btn_sites[3] = s3;
                    ++clear_btn_hits;
                }
            }
        }

        // ActionPerformer._performHomeToRecents (0xc0..0xe0 bytes, isPad -> stp x30, x16, [x15]).
        if (w8 == 0xd10041efu) {
            const size_t end = FunctionEnd(im, va, 0x120u);
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0x20u, end, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &br) &&
                br.site + 0x18u < end &&
                Word(im, br.site + 0x04u) == 0x9100c2d0u &&  // add x16, x22, #0x30
                Word(im, br.site + 0x08u) == 0x910082deu &&  // add x30, x22, #0x20
                Word(im, br.site + 0x0cu) == 0xa90041feu &&  // stp x30, x16, [x15]
                Call(im, br.site + 0x18u) != 0u) {
                home_to_recents_site = br;
                ++home_to_recents_hits;
            }
        }

        // RecentsTaskGridViewPadFoldState.build (ldur w3, [x1, #off_is_pad]; add; stur w3, [x2, #0x1b]).
        if (w8 == 0xd10241efu || w8 == 0xd10221efu || w8 == 0xd10261efu) {
            const size_t end = FunctionEnd(im, va, 0x200u);
            for (size_t at = va + 0x80u; at + 12u <= end; at += 4u) {
                if (IsLdurWOff(Word(im, at), off_is_pad) &&
                    (Word(im, at) & 0x1fu) == 3u &&
                    IsAddDecompress(Word(im, at + 4u), 3u) &&
                    Word(im, at + 8u) == 0xb801b043u &&  // stur w3, [x2, #0x1b]
                    PrecededByDeviceConfigLookup(im, va, at, dc_slot, inst_find_fn)) {
                    grid_build_store = {at + 8u, 0xb801b043u};
                    ++grid_build_hits;
                    break;
                }
            }
        }

        // _TaskWidgetState._buildDismissAnimationTransform & _buildDragTransform
        // Both dispatch enum index [x0, #7] via cmp #2 / cmp #1 / cmp #0 then tbnz w2, #4.
        if (w8 == 0xd100c1efu || w8 == 0xd10121efu) {
            const size_t end = FunctionEnd(im, va, 0x640u);
            for (size_t at = va + 0x40u; at + 0x38u <= end; at += 4u) {
                if (IsLdurWOff(Word(im, at), off_is_pad) &&
                    (Word(im, at) & 0x1fu) == 2u &&
                    IsAddDecompress(Word(im, at + 4u), 2u) &&
                    Word(im, at + 0x0cu) == 0xf100083fu &&  // cmp x1, #2
                    Word(im, at + 0x14u) == 0xf100043fu &&  // cmp x1, #1
                    Word(im, at + 0x1cu) == 0xf100003fu) {  // cmp x1, #0
                    const size_t br = at + 0x24u;
                    const size_t tgt = DecodeTbz14(im, br, kTbnzOp, 2u, 4u);
                    if (tgt == 0u) break;
                    if (w8 == 0xd100c1efu && Word(im, br) == 0x37200102u && Call(im, br + 0x10u) != 0u) {
                        dismiss_transform_site = {br, tgt, Word(im, br), false};
                        opacity_scale_fn = Call(im, br + 0x10u);
                        ++dismiss_transform_hits;
                    } else if (w8 == 0xd10121efu) {
                        drag_transform_site = {br, tgt, Word(im, br), false};
                        ++drag_transform_hits;
                    }
                    break;
                }
            }
        }

        // _TaskWidgetState._buildOpenTransform (frame 0x80/0x88, isPad tbnz -> eor v0 + fsub d3, d1, d2).
        if (w8 == 0xd10221efu || w8 == 0xd10201efu || w8 == 0xd10241efu) {
            const size_t end = FunctionEnd(im, va, 0xd00u);
            if (end > va + 0x400u && BodyHasWord(im, va, end, 0x1e6e1001u)) {  // fmov d1, #-0.5
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x480u, end, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &br) &&
                    (br.target - br.site) >= 0xd0u &&
                    BodyHasWord(im, br.site, br.site + 0x30u, 0x6e201c00u) &&  // eor v0, v0, v0
                    BodyHasWord(im, br.site, br.site + 0x60u, 0x1e623823u)) {  // fsub d3, d1, d2
                    open_transform_site = br;
                    ++open_transform_hits;
                }
            }
        }

        // _TaskWidgetState._handleDismissingAnimation (isPad tbnz w1, #4, +0xa4 + fmov #2.0/#3.0).
        if (w8 == 0xd10101efu || w8 == 0xd10121efu) {
            const size_t end = FunctionEnd(im, va, 0xa00u);
            size_t f2 = 0u;
            if (BodyHasWord(im, va, end, 0x1e601001u, &f2) &&  // fmov d1, #2.0
                f2 + 4u < end && Word(im, f2 + 4u) == 0x1e611000u) {  // fmov d0, #3.0
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x60u, va + 0x180u, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &br) &&
                    br.word == 0x37200521u) {
                    dismissing_anim_site = br;
                    ++dismissing_anim_hits;
                }
            }
        }

        // _GestureAnimTaskListWidgetState._maxVisibleCards (ends with tbz w2, #4, +0x20 -> mov x0, #10 / #8).
        if (w8 == 0xd10061efu) {
            const size_t end = FunctionEnd(im, va, 0x220u);
            size_t m10 = 0u;
            if (BodyHasWord(im, va, end, 0xd2800140u, &m10) &&  // mov x0, #0xa
                m10 + 0x14u < end &&
                Word(im, m10 + 0x04u) == 0x14000002u &&
                Word(im, m10 + 0x08u) == 0xd2800100u &&  // mov x0, #8
                Word(im, m10 + 0x14u) == kRet &&
                m10 >= va + 0x30u) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, m10 - 0x30u, m10, off_is_pad, dc_slot, inst_find_fn,
                                    kTbzOp, true, &br) &&
                    br.target == m10) {
                    max_visible_fn = va;
                    max_visible_site = br;
                    ++max_visible_hits;
                }
            }
        }

        // RecentsTaskGridViewPadFoldState._handleScrollUpdate (2x tbz w1, #4: +0x118 & +0x5c).
        if (w8 == 0xd100a1efu) {
            const size_t end = FunctionEnd(im, va, 0x340u);
            PadRecentsBranchSite s1{}, s2{};
            if (FindIsPadBranch(im, va, va + 0x40u, va + 0x100u, off_is_pad, dc_slot, inst_find_fn,
                                kTbzOp, true, &s1) &&
                s1.word == 0x362008c1u &&
                FindIsPadBranch(im, va, s1.site + 0x80u, end, off_is_pad, dc_slot, inst_find_fn,
                                kTbzOp, true, &s2) &&
                s2.word == 0x362002e1u) {
                scroll_update_s1 = s1;
                scroll_update_s2 = s2;
                ++scroll_update_hits;
            }
        }

        // _TaskWidgetState._handleDragEndVertical (2x tbnz w1, #4: first is +0x68, second is +0x20c/+0x218).
        if (w8 == 0xd10121efu) {
            const size_t end = FunctionEnd(im, va, 0x800u);
            PadRecentsBranchSite s1{}, s2{};
            if (FindIsPadBranch(im, va, va + 0x80u, va + 0x1a0u, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &s1) &&
                s1.word == 0x37200341u &&
                FindIsPadBranch(im, va, va + 0x380u, end, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &s2) &&
                (s2.target - s2.site) >= 0x1e0u) {
                drag_end_s1 = s1;
                drag_end_s2 = s2;
                ++drag_end_hits;
            }
        }

        // Optional (9209+): RecentsTaskGridViewPadFoldState._buildAnimatedItem (2x tbnz w1, #4: +0x18 & +0x1c).
        if (w8 == 0xd10201efu || w8 == 0xd101e1efu || w8 == 0xd10221efu) {
            const size_t end = FunctionEnd(im, va, 0x420u);
            PadRecentsBranchSite s1{}, s2{};
            if (FindIsPadBranch(im, va, va + 0x80u, va + 0x160u, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &s1) &&
                s1.word == 0x372000c1u &&
                FindIsPadBranch(im, va, s1.site + 0x20u, s1.site + 0xc0u, off_is_pad, dc_slot,
                                inst_find_fn, kTbnzOp, false, &s2) &&
                s2.word == 0x372000e1u &&
                s2.target + 4u <= end && Word(im, s2.target) == 0xaa1603e3u) {  // mov x3, x22
                build_anim_item_s1 = s1;
                build_anim_item_s2 = s2;
                ++build_anim_item_hits;
            }
        }

        // Optional (9209+): RecentsTaskGridViewPadFoldState._onSlideAnimationStatus.
        if (w8 == 0xd10161efu || w8 == 0xd10141efu) {
            const size_t end = FunctionEnd(im, va, 0x580u);
            PadRecentsBranchSite s1{};
            if (FindIsPadBranch(im, va, va + 0x100u, va + 0x260u, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &s1) &&
                s1.word == 0x372000c1u &&
                s1.site + 0x20u < end &&
                Word(im, s1.site + 0x04u) == 0xf85f83a3u &&  // ldur x3, [x29, #-8]
                Word(im, s1.site + 0x08u) == 0xb842b060u &&  // ldur w0, [x3, #0x2b]
                Word(im, s1.site + 0x18u) == 0xf85f83a3u &&
                Word(im, s1.site + 0x1cu) == 0xaa1603e1u) {  // mov x1, x22
                slide_anim_site = s1;
                ++slide_anim_hits;
            }
        }

        // Optional (8593+): _TaskHeaderWidgetState.build (5.0dp vs 6.0dp bottom spacing).
        if ((w8 == 0xd10081efu || w8 == 0xd10061efu || w8 == 0xd100a1efu) &&
            Word(im, va + 0x1cu) == 0xd28000a1u) {  // mov x1, #5 (closure context)
            const size_t end = FunctionEnd(im, va, 0x260u);
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0x80u, (va + 0x120u < end ? va + 0x120u : end),
                                off_is_pad, dc_slot, inst_find_fn, kTbnzOp, false, &br) &&
                br.site + 4u < end && Word(im, br.site + 4u) == 0x1e629000u &&  // fmov d0, #5.0
                br.target + 4u <= end && Word(im, br.target) == 0x1e631000u) {  // fmov d0, #6.0
                task_header_build_site = br;
                ++task_header_build_hits;
            }
        }

        // Optional (8593+): _TaskHeaderWidgetState._buildHeaderContent (icon-title gap 5dp vs 12dp; icon size).
        if (w8 == 0xd10161efu || w8 == 0xd10141efu || w8 == 0xd10181efu) {
            const size_t end = FunctionEnd(im, va, 0x600u);
            if (end >= va + 0x380u) {
                PadRecentsBranchSite s1{}, s2{};
                if (FindIsPadBranch(im, va, va + 0x100u, va + 0x200u, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &s1) &&
                    s1.site + 4u < end && Word(im, s1.site + 4u) == 0x1e629003u &&  // fmov d3, #5.0
                    s1.target + 4u <= end && Word(im, s1.target) == 0x1e651003u &&  // fmov d3, #12.0
                    FindIsPadBranch(im, va, s1.site + 0x40u, va + 0x2c0u, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &s2) &&
                    s2.target + 4u <= end && Word(im, s2.target) == 0x1e67d002u) {  // fmov d2, #30.0
                    task_header_gap_site = s1;
                    task_header_icon_site = s2;
                    ++task_header_content_hits;
                }
            }
        }

        return true;
    });

    if (screen_aware_hits != 1u || !fold_large_fn) {
        Fail(why, "DeviceConfig.getScreenAwareDeviceType contract mismatch");
        return {};
    }
    if (refresh_layout_hits != 1u || !rx_get_fn || !rx_set_fn || !log_with_tag_fn) {
        Fail(why, "RecentsViewController.refreshLayoutType contract mismatch");
        return {};
    }
    if (clear_btn_hits != 1u) return Fail(why, "_RecentsClearAllButtonState.build mismatch"), PadRecentsSites{};
    if (accessible_icon_hits != 1u) return Fail(why, "_TaskWidgetState._buildAccessibleIcon mismatch"), PadRecentsSites{};
    if (task_header_hits != 1u) return Fail(why, "_TaskWidgetState._buildTaskHeader mismatch"), PadRecentsSites{};
    if (home_to_recents_hits != 1u) return Fail(why, "ActionPerformer._performHomeToRecents mismatch"), PadRecentsSites{};
    if (grid_build_hits != 1u) return Fail(why, "RecentsTaskGridViewPadFoldState.build mismatch"), PadRecentsSites{};
    if (dismiss_transform_hits != 1u || !opacity_scale_fn) {
        return Fail(why, "_TaskWidgetState._buildDismissAnimationTransform mismatch"), PadRecentsSites{};
    }
    if (drag_transform_hits != 1u) return Fail(why, "_TaskWidgetState._buildDragTransform mismatch"), PadRecentsSites{};
    if (open_transform_hits != 1u) return Fail(why, "_TaskWidgetState._buildOpenTransform mismatch"), PadRecentsSites{};
    if (dismissing_anim_hits != 1u) return Fail(why, "_TaskWidgetState._handleDismissingAnimation mismatch"), PadRecentsSites{};
    if (max_visible_hits != 1u) return Fail(why, "_GestureAnimTaskListWidgetState._maxVisibleCards mismatch"), PadRecentsSites{};
    if (scroll_update_hits != 1u) return Fail(why, "RecentsTaskGridViewPadFoldState._handleScrollUpdate mismatch"), PadRecentsSites{};
    if (drag_end_hits != 1u) return Fail(why, "_TaskWidgetState._handleDragEndVertical mismatch"), PadRecentsSites{};
    if (build_anim_item_hits > 1u) return Fail(why, "ambiguous _buildAnimatedItem"), PadRecentsSites{};
    if (slide_anim_hits > 1u) return Fail(why, "ambiguous _onSlideAnimationStatus"), PadRecentsSites{};
    if (task_header_build_hits > 1u) return Fail(why, "ambiguous _TaskHeaderWidgetState.build"), PadRecentsSites{};
    if (task_header_content_hits > 1u) return Fail(why, "ambiguous _TaskHeaderWidgetState._buildHeaderContent"), PadRecentsSites{};

    // Extract _TaskWidgetState._buildOpacityScaleTransform site directly from opacity_scale_fn.
    PadRecentsBranchSite opacity_scale_site{};
    {
        const size_t end = FunctionEnd(im, opacity_scale_fn, 0x300u);
        if (!FindIsPadBranch(im, opacity_scale_fn, opacity_scale_fn + 0x80u, end,
                             off_is_pad, dc_slot, inst_find_fn, kTbnzOp, false,
                             &opacity_scale_site)) {
            return Fail(why, "_TaskWidgetState._buildOpacityScaleTransform mismatch"), PadRecentsSites{};
        }
    }

    // -------------------------------------------------------------------------
    // Pass 3: Linked graph functions depending on Pass 2 anchors.
    // -------------------------------------------------------------------------
    size_t layout_config_fn = 0u, layout_config_ret = 0u, layout_config_hits = 0u;
    size_t resolve_padding_fn = 0u;
    size_t refresh_recents_fn = 0u, refresh_recents_hits = 0u;
    size_t layout_inner_hits = 0u;
    PadRecentsBranchSite layout_inner_site{}, layout_outer_site{};
    size_t layout_did_change_hits = 0u;
    PadRecentsBranchSite layout_did_change_site{};
    size_t postframe_hits = 0u;
    PadRecentsBranchSite postframe_site{};
    size_t recents_page_build_hits = 0u;
    PadRecentsBranchSite recents_page_s1{}, recents_page_s2{}, recents_page_s3{};
    size_t hide_mem_info_hits = 0u;
    PadRecentsBranchSite hide_mem_info_site{};
    PadRecentsBranchSite fold_clear_outer_site{};
    PadRecentsBranchSite fold_clear_gate_site{};
    size_t fold_clear_coords_site = 0u;
    size_t mem_info_pad_hits = 0u;
    size_t mem_info_coords_site = 0u;
    size_t mem_info_side_site = 0u;
    uint32_t rc_rot_offset = 0u;
    size_t pad_ovl_vis_hits = 0u;
    size_t pad_ovl_vis_site = 0u;
    size_t modal_barrier_hits = 0u;
    PadRecentsBranchSite modal_barrier_site{};
    size_t recents_dock_enter_hits = 0u;
    PadRecentsBranchSite recents_dock_enter_site{}, recents_dock_show_site{};
    size_t desktop_holding_hits = 0u;
    PadRecentsBranchSite desktop_holding_site{};
    size_t nav_bar_bg_hits = 0u;
    PadRecentsBranchSite nav_bar_bg_site{};
    size_t empty_init_hits = 0u;
    PadRecentsBranchSite empty_init_site{};
    size_t empty_build_hits = 0u;
    PadRecentsBranchSite empty_build_site{};
    size_t do_clear_hits = 0u;
    PadRecentsBranchSite do_clear_site{};
    size_t reset_enter_hits = 0u;
    PadRecentsBranchSite reset_enter_site{};
    size_t gesture_wrapper_hits = 0u;
    PadRecentsStoreSite gesture_wrapper_store{};
    size_t drag_start_hits = 0u;
    PadRecentsBranchSite drag_start_site{};
    size_t anim_content_hits = 0u;
    PadRecentsBranchSite anim_content_site{};
    size_t appear_anim_hits = 0u;
    PadRecentsStoreSite appear_anim_store{};
    size_t init_vert_hits = 0u;
    PadRecentsBranchSite init_vert_site{};
    size_t is_card_vis_hits = 0u;
    PadRecentsBranchSite is_card_vis_site{};
    size_t build_anim_card_hits = 0u;
    PadRecentsBranchSite build_anim_card_site{};
    size_t extra_vert_fn = 0u, extra_vert_hits = 0u;
    PadRecentsBranchSite extra_vert_site{};
    size_t flight_scroll_delta_fn = 0u, stacked_local_dx_fn = 0u;
    size_t start_push_hits = 0u;
    PadRecentsBranchSite start_push_s1{}, start_push_s2{};

    index.VisitEntries([&](size_t va, uint32_t w8) {
        // LayoutConfig factory: caller of screen_aware_fn with frame >= 0x60.
        if (w8 == 0xd101c1efu || w8 == 0xd101a1efu || w8 == 0xd101e1efu) {
            const size_t end = FunctionEnd(im, va, 0x340u);
            size_t call_at = 0u;
            if (BodyHasCall(im, va, end, screen_aware_fn, &call_at)) {
                layout_config_fn = va;
                layout_config_ret = call_at + 4u;
                // Find GridLayoutParameters.resolveLayoutPadding call: the sole post-DeviceType
                // BL >= call_at + 0x100 followed by `mov x1, x0` (0xaa0003e1).
                for (size_t at = call_at + 0x100u; at + 0x20u < end; at += 4u) {
                    const size_t t = Call(im, at);
                    if (t != 0u && t != inst_find_fn && Word(im, at + 4u) == 0xaa0003e1u) {
                        resolve_padding_fn = t;
                        break;
                    }
                }
                ++layout_config_hits;
            }
        }

        // RecentsViewController.refreshRecents: direct structural match on its log + rx_get + 3-call tail epilogue.
        if (w8 == 0xd100a1efu && Word(im, va + 0x0cu) == 0xf81f83a1u) {
            const size_t end = FunctionEnd(im, va, 0x340u);
            if (end >= va + 0x200u &&
                BodyCallCount(im, va, end, rx_get_fn) == 3u &&
                BodyCallCount(im, va, end, rx_set_fn) == 2u &&
                BodyCallCount(im, va, end, log_with_tag_fn) == 1u) {
                for (size_t at = va + 0x1c0u; at + 0x38u <= end; at += 4u) {
                    if (Call(im, at) == rx_get_fn &&
                        Word(im, at + 0x04u) == 0x37200120u &&
                        Word(im, at + 0x08u) == 0xf85f83a1u &&
                        Word(im, at + 0x0cu) == 0x910082c2u &&
                        Call(im, at + 0x10u) != 0u &&
                        Word(im, at + 0x14u) == 0xf85f83a1u &&
                        Word(im, at + 0x18u) == 0x910082c2u &&
                        Call(im, at + 0x1cu) != 0u &&
                        Word(im, at + 0x20u) == 0xf85f83a1u &&
                        Call(im, at + 0x24u) != 0u &&
                        Word(im, at + 0x28u) == kMovX0Null &&
                        Word(im, at + 0x2cu) == kMovX15X29 &&
                        Word(im, at + 0x30u) == kEpilogueLdp &&
                        Word(im, at + 0x34u) == kRet) {
                        refresh_recents_fn = va;
                        ++refresh_recents_hits;
                        break;
                    }
                }
            }
        }

        // _RecentsLayoutWidgetState.build.<innerObx> + <outerObx>.
        if (w8 == 0xd10021efu &&
            Word(im, va + 0x20u) == rvc_layout_type_mov &&
            Call(im, va + 0x2cu) == rx_get_fn &&
            Word(im, va + 0x34u) == 0xf100043fu &&  // cmp x1, #1
            Word(im, va + 0x3cu) == 0xf100003fu) {  // cmp x1, #0
            const size_t end = FunctionEnd(im, va, 0x160u);
            size_t phone_call = 0u;
            if (BodyHasCall(im, va, end, is_phone_fn, &phone_call)) {
                const size_t br = phone_call + 4u;
                const size_t tgt = DecodeTbz14(im, br, kTbnzOp, 0u, 4u);
                // Immediately preceding function is the outer Obx containing isPad tbz w1, #4, +0x64.
                const size_t scan_lo = (va > 0x600u) ? (va - 0x600u) : 0u;
                PadRecentsBranchSite outer{};
                if (tgt != 0u &&
                    FindIsPadBranch(im, scan_lo, scan_lo, va, off_is_pad, dc_slot, inst_find_fn,
                                    kTbzOp, true, &outer) &&
                    outer.word == 0x36200321u) {
                    layout_inner_site = {br, tgt, Word(im, br), true};  // force !isPhone -> PadFold!
                    layout_outer_site = outer;
                    ++layout_inner_hits;
                }
            }
        }

        // _RecentsLayoutWidgetState.didChangeDependencies.
        if (w8 == 0xd100c1efu || w8 == 0xd100e1efu) {
            const size_t end = FunctionEnd(im, va, 0x460u);
            size_t lt_at = 0u;
            if (BodyHasCall(im, va, end, fold_large_fn) &&
                BodyHasWord(im, va, end, rvc_layout_type_mov, &lt_at) &&
                lt_at + 0x80u < end &&
                Call(im, lt_at + 0x0cu) == rx_get_fn) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, lt_at, end, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &br) &&
                    br.word == 0x37200061u) {
                    layout_did_change_site = br;
                    ++layout_did_change_hits;
                }
            }
        }

        // RecentsPageState._initHideAndShowRecentsAnimation.<postFrame>.
        if (w8 == 0xd10081efu) {
            const size_t end = FunctionEnd(im, va, 0x1a0u);
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0xb0u, end, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &br) &&
                br.word == 0x372000c1u &&
                br.site + 0x38u < end &&
                Word(im, br.site + 0x14u) == 0x14000009u) {
                const size_t pad_ovl = Call(im, br.site + 0x10u);
                const size_t clr_ovl = Call(im, br.site + 0x24u);
                const size_t rly_ovl = Call(im, br.site + 0x34u);
                if (pad_ovl != 0u && clr_ovl != 0u && rly_ovl != 0u &&
                    pad_ovl != clr_ovl && clr_ovl != rly_ovl &&
                    Word(im, pad_ovl) == kPrologue0 && Word(im, pad_ovl + 0x08u) == 0xd10061efu) {
                    postframe_site = br;
                    ++postframe_hits;
                }
            }
        }

        // RecentsPageState.build (site 1: fneg d1, d0 + fmov d0, #6.0; site 2: tbz w1, #4, +0x10;
        // site 3: tbnz w1, #4 around the Listener or the longer pre-show transform).
        if (w8 == 0xd10141efu || w8 == 0xd10161efu || w8 == 0xd10181efu) {
            const size_t end = FunctionEnd(im, va, 0x9c0u);
            size_t fneg_at = 0u;
            if (BodyHasWord(im, va, end, 0x1e614001u, &fneg_at) &&  // fneg d1, d0
                fneg_at + 0x20u < end &&
                Word(im, fneg_at + 0x20u) == 0x1e631000u) {  // fmov d0, #6.0
                PadRecentsBranchSite s1{}, s2{}, s3{};
                if (FindIsPadBranch(im, va, va + 0x100u, fneg_at, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &s1) &&
                    FindIsPadBranch(im, va, fneg_at, fneg_at + 0x200u, off_is_pad, dc_slot,
                                    inst_find_fn, kTbzOp, true, &s2) &&
                    s2.word == 0x36200081u &&
                    FindIsPadBranch(im, va, s2.site + 0x200u, end, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &s3) &&
                    (w8 == 0xd10181efu ? PreShowTransform(im, s3, end) : s3.word == 0x372001a1u)) {
                    recents_page_s1 = s1;
                    recents_page_s2 = s2;
                    recents_page_s3 = s3;
                    ++recents_page_build_hits;
                }
            }
        }

        // RecentsPageState._buildFoldDockClearContainer.<Obx> (inside RecentsPageState.build's
        // rotated Stack):
        //   - outer +0x94 (tbz w0, #4, +0x14): force-mount inner Obx when Pad Recents is ON
        //   - inner +0x90 (tbnz w0, #4, +0x14): gate to landscape-only (curRotation 1/3)
        //   - hide_mem_info_site: suppress MemoryInfo inside this container (zero duplicates)
        //   - fold_clear_coords: position rotated Clear All pill at top=20.0 dp, end=+8.0 dp
        if (w8 == 0xd101e1efu) {
            const size_t end = FunctionEnd(im, va, 0xe00u);
            if (end >= va + 0x900u &&
                Word(im, va + 0x34u) == 0xb8413001u &&  // ldur w1, [x0, #0x13] (ctx -> rc)
                Word(im, va + 0x90u) == 0x372000a0u &&  // tbnz w0, #4, +0x14
                BodyHasCall(im, va, va + 0x380u, fold_large_fn) &&
                BodyCallCount(im, va, end, rx_get_fn) >= 10u) {
                PadRecentsBranchSite outer_br{};
                for (size_t back = 0x20u; back <= 0x100u && va >= back + 0x10u; back += 4u) {
                    const size_t p = va - back;
                    if (Word(im, p) == 0x36200081u &&         // tbz w1, #4, +0x10 (isPad)
                        Word(im, p + 0x0cu) == 0x362000a0u) { // tbz w0, #4, +0x14 (isDockShowingInRecents)
                        outer_br = {p + 0x0cu, p + 0x20u, 0x362000a0u, true};
                        break;
                    }
                }
                size_t pos_top = 0u;
                for (size_t at = end - 0x40u; at >= va + 0x900u; at -= 4u) {
                    if (Word(im, at - 4u) == 0xfc5a83a0u &&   // ldur d0, [x29, #-0x58]
                        Word(im, at) == 0xfc00f000u &&        // stur d0, [x0, #0xf] (top)
                        Word(im, at + 4u) == 0xfc5903a0u &&   // ldur d0, [x29, #-0x70] (end)
                        Word(im, at + 0x30u) == 0xb8017001u &&
                        Word(im, at + 0x34u) == 0xf85f83a1u &&
                        Word(im, at + 0x38u) == 0xb8027001u) {
                        pos_top = at;
                        break;
                    }
                }
                for (size_t at = va + 0x480u; outer_br && pos_top != 0u && at + 0x38u <= end; at += 4u) {
                    if (Call(im, at) == rx_get_fn &&
                        Word(im, at + 0x04u) == 0x37200160u &&  // tbnz w0, #4, +0x2c
                        Word(im, at + 0x24u) == 0xd27c0001u &&  // eor x1, x0, #0x10
                        Word(im, at + 0x30u) == 0x9100c2c2u) {  // add x2, x22, #0x30 (false)
                        hide_mem_info_site = {at + 0x04u, at + 0x30u, 0x37200160u, true};
                        fold_clear_outer_site = outer_br;
                        fold_clear_gate_site = {va + 0x90u, va + 0xa4u, 0x372000a0u, false};
                        fold_clear_coords_site = pos_top;
                        ++hide_mem_info_hits;
                        break;
                    }
                }
            }
        }

        // RecentsPadButtonsOverlay.build.<Obx>: hide unrotated root overlay in landscape Recents
        // by overriding visible=[x29, #-0x18] to false when rc.curRotation is 1 or 3.
        if (w8 == 0xd101c1efu &&
            Word(im, va + 0x24u) == 0xf81f83a0u &&  // stur x0, [x29, #-8] (rc)
            Call(im, va + 0x34u) == rx_get_fn &&
            Call(im, va + 0x48u) == rx_get_fn &&
            Call(im, va + 0x5cu) == rx_get_fn &&
            Word(im, va + 0x60u) == 0x9100c2d0u &&  // add x16, x22, #0x30
            Word(im, va + 0x64u) == 0x6b10001fu &&  // cmp w0, w16
            Call(im, va + 0x78u) == rx_get_fn &&
            Word(im, va + 0x7cu) == 0xd27c0001u &&  // eor x1, x0, #0x10
            Word(im, va + 0x88u) == 0x9100c2c0u &&  // add x0, x22, #0x30
            Word(im, va + 0x8cu) == 0xf81e83a0u) {  // stur x0, [x29, #-0x18] (visible)
            pad_ovl_vis_site = va + 0x8cu;
            ++pad_ovl_vis_hits;
        }

        // RecentsPageState.build.<Obx> (Pad/standard top-bar branch): keep Phone's native
        // MemoryInfoWidget active when miui_recents_show_mem_info=1 and reposition its
        // PositionedDirectional from top-end (colliding with Clear All) to top-start aligned
        // vertically with the Pad Clear All pill (portrait & landscape, auto-mirrored in RTL,
        // reverted live when OFF). Also extracts RecentsViewController.curRotation field offset.
        if (w8 == 0xd10141efu) {
            const size_t end = FunctionEnd(im, va, 0x900u);
            if (end >= va + 0x760u) {
                for (size_t at = va + 0x480u; at <= va + 0x540u && at + 0x20u <= end; at += 4u) {
                    const size_t tbnz = at + 0x04u;
                    const size_t tgt = tbnz + 0x268u;
                    if (Call(im, at) == rx_get_fn &&
                        Word(im, tbnz) == 0x37201340u &&  // tbnz w0, #4, +0x268
                        Word(im, tbnz + 4u) == 0xf85e03a0u &&  // ldur x0, [x29, #-0x20] (rc)
                        Call(im, at + 0x14u) == rx_get_fn &&
                        tgt + 16u <= end &&
                        Word(im, tbnz + 0x224u) == 0xfc5c83a0u &&  // ldur d0, [x29, #-0x38]
                        Word(im, tbnz + 0x228u) == 0xfc00f000u &&  // stur d0, [x0, #0xf] (top)
                        Word(im, tbnz + 0x22cu) == 0xfc5b83a0u &&  // ldur d0, [x29, #-0x48] (margin)
                        Word(im, tbnz + 0x254u) == 0xfc007020u &&  // stur d0, [x1, #7] (boxed Double)
                        Word(im, tbnz + 0x258u) == 0xb8017001u &&  // stur w1, [x0, #0x17] (.end)
                        Word(im, tbnz + 0x25cu) == 0xf85f83a1u &&  // ldur x1, [x29, #-8] (child)
                        Word(im, tbnz + 0x260u) == 0xb8027001u &&  // stur w1, [x0, #0x27] (.child)
                        Word(im, tgt + 4u) == kMovX15X29 &&
                        Word(im, tgt + 8u) == kEpilogueLdp &&
                        Word(im, tgt + 12u) == kRet) {
                        uint32_t rot_off = 0u;
                        for (size_t r = va + 0x80u; r + 8u <= va + 0xd0u; r += 4u) {
                            if (Word(im, r) == 0xf81e03a3u) {  // stur x3, [x29, #-0x20] (rc)
                                const uint32_t w1 = Word(im, r + 4u);
                                const uint32_t w2 = Word(im, r + 8u);
                                if ((w1 & 0xffe00fffu) == 0xb8400061u) {
                                    // ldur w1, [x3, #imm9] (7722..0343: 0xff)
                                    const int32_t imm = kh::arm64::DecodeSignedImm9(w1);
                                    if (imm > 0) rot_off = uint32_t(imm);
                                } else if ((w1 & 0xffe0001fu) == 0xd2800011u &&
                                           w2 == 0xb8716861u) {
                                    // mov x17, #imm16; ldr w1, [x3, x17] (1029+: 0x103)
                                    rot_off = (w1 >> 5u) & 0xffffu;
                                }
                                break;
                            }
                        }
                        if (rot_off != 0u) {
                            mem_info_coords_site = tbnz + 0x228u;
                            mem_info_side_site = tbnz + 0x258u;
                            rc_rot_offset = rot_off;
                            ++mem_info_pad_hits;
                        }
                        break;
                    }
                }
            }
        }

        // _RecentsPageRoute.buildModalBarrier (0x88): return SizedBox.shrink() when Pad Recents
        // is enabled so taps inside the bottom Pad Dock pass through HitTestPassthrough(_isDockArea)
        // directly to HotseatLayerPad.
        if (w8 == 0xd10021efu &&
            Call(im, va + 0x44u) == inst_find_fn &&
            IsLdurW(Word(im, va + 0x54u), 1u, 2u) &&
            kh::arm64::DecodeSignedImm9(Word(im, va + 0x54u)) == off_is_pad &&
            Word(im, va + 0x58u) == 0x8b1c8042u &&
            Word(im, va + 0x5cu) == 0x372000c2u &&  // tbnz w2, #4, +0x74
            Word(im, va + 0x70u) == kRet &&
            Word(im, va + 0x84u) == kRet) {
            modal_barrier_site = {va + 0x5cu, va + 0x74u, 0x372000c2u, false, false};
            ++modal_barrier_hits;
        }

        // RecentsState.onEnter (0x1e0):
        //   +0xd0 (force_take_when_off): slide Pad Dock below screen when Pad Recents is OFF
        //         (so Stock Phone Recents + bottom Clear button stays clear).
        //   +0xd8 (force_take=false): bypass _dockHasFloatingWindow's visible=false branch when
        //         Pad Recents is ON so Phase A-only Pad Dock (without Floating Dock) also stays
        //         visible at the bottom of Pad Recents.
        if (w8 == 0xd10101efu &&
            Word(im, va + 0xc8u) == 0x8b1c8021u &&
            Call(im, va + 0xccu) == rx_get_fn &&
            Word(im, va + 0xd0u) == 0x372005c0u &&  // tbnz w0, #4, +0x188 (belowScreen)
            Call(im, va + 0xd4u) != 0u &&           // _dockHasFloatingWindow
            Word(im, va + 0xd8u) == 0x37200300u &&  // tbnz w0, #4, +0x138 (visible=false)
            Word(im, va + 0x190u) == 0xd27c0002u && // eor x2, x0, #0x10
            Word(im, va + 0x1dcu) == kRet) {
            recents_dock_enter_site = {va + 0xd0u, va + 0x188u, 0x372005c0u, false, true};
            recents_dock_show_site = {va + 0xd8u, va + 0x138u, 0x37200300u, false, false};
            ++recents_dock_enter_hits;
        }

        // DesktopState.handleEvent (GestureHolding): when Floating Dock is OFF (isWindowCreated == false),
        // stock Phone fades Dock alpha -> 0.0 during Home -> Hold -> Recents and fades back in on release.
        // Force-take `tbz w1, #4, ret_true` while Pad Recents is enabled so Pad Dock stays continuously
        // visible throughout Home -> Hold -> Recents (matching HyperOS Pad), while still hiding in Stock Phone Recents.
        if (w8 == 0xd10181efu || w8 == 0xd10161efu || w8 == 0xd101a1efu) {
            const size_t end = FunctionEnd(im, va, 0xc00u);
            if (end >= va + 0x500u) {
                for (size_t at = va + 0x100u; at + 0x80u <= end; at += 4u) {
                    if (Word(im, at) != 0xb840f001u ||      // ldur w1, [x0, #0xf] (isWindowCreated)
                        Word(im, at + 4u) != 0x8b1c8021u) { // add x1, x1, x28, lsl #32
                        continue;
                    }
                    const size_t tgt = DecodeTbz14(im, at + 8u, kTbzOp, 1u, 4u);
                    if (tgt <= at + 0x50u || tgt > at + 0xb0u || tgt + 16u > end) continue;
                    if (Word(im, tgt) != 0x910082c0u ||     // add x0, x22, #0x20 (return true)
                        Word(im, tgt + 4u) != kMovX15X29 ||
                        Word(im, tgt + 8u) != kEpilogueLdp ||
                        Word(im, tgt + 12u) != kRet) {
                        continue;
                    }
                    bool has_save_alpha = false;
                    bool has_eor = false;
                    for (size_t p = at + 12u; p + 8u < tgt; p += 4u) {
                        if (Word(im, p) == 0xfc417000u && Word(im, p + 8u) == 0xfc01b000u) {
                            has_save_alpha = true;
                        }
                        if (Word(im, p) == 0xd27c0001u) has_eor = true;
                    }
                    if (has_save_alpha && has_eor) {
                        desktop_holding_site = {at + 8u, tgt, Word(im, at + 8u), true, false};
                        ++desktop_holding_hits;
                        break;
                    }
                }
            }
        }

        // RecentsViewController.setNavigationBarBackground (0x14c): skip Phone's bottom navigation-bar
        // contrast scrim when Pad Recents is enabled so Pad Dock at the bottom of Recents stays clear.
        if ((w8 == 0xd10061efu || w8 == 0xd10041efu) &&
            Word(im, va + 0x0cu) == 0xf81f83a1u &&
            Word(im, va + 0x10u) == 0xf81f03a2u) {
            const size_t end = FunctionEnd(im, va, 0x200u);
            if (end >= va + 0xe0u && end <= va + 0x1a0u) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x40u, va + 0x70u, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &br) &&
                    br.target == br.site + 0x14u &&
                    Word(im, br.site + 0x04u) == kMovX0Null &&
                    Word(im, br.site + 0x08u) == kMovX15X29 &&
                    Word(im, br.site + 0x0cu) == kEpilogueLdp &&
                    Word(im, br.site + 0x10u) == kRet) {
                    for (size_t p = br.target; p + 8u <= end; p += 4u) {
                        if (Word(im, p) == 0xf85f03a0u &&      // ldur x0, [x29, #-0x10]
                            Word(im, p + 4u) == 0x37200080u) { // tbnz w0, #4, +0x10
                            nav_bar_bg_site = br;
                            ++nav_bar_bg_hits;
                            break;
                        }
                    }
                }
            }
        }

        // _RecentsEmptyWidgetState.initState.
        if (w8 == 0xd10041efu || w8 == 0xd100a1efu) {
            const size_t end = FunctionEnd(im, va, 0x2a0u);
            size_t fl_at = 0u;
            if (BodyHasCall(im, va, end, fold_large_fn, &fl_at) &&
                fl_at + 0x1cu < end &&
                Word(im, fl_at + 0x04u) == 0x37200060u &&
                Word(im, fl_at + 0x1cu) == kRet) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x20u, fl_at, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &br) &&
                    br.word == 0x37200081u) {
                    empty_init_site = br;
                    ++empty_init_hits;
                }
            }
        }

        // _RecentsEmptyWidgetState.build.
        if (w8 == 0xd100a1efu || w8 == 0xd10101efu || w8 == 0xd10121efu || w8 == 0xd10141efu) {
            const size_t end = FunctionEnd(im, va, 0x3e0u);
            size_t fl_at = 0u;
            if (BodyHasCall(im, va, end, fold_large_fn, &fl_at) && fl_at > va + 0x80u) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, fl_at, end, off_is_pad, dc_slot, inst_find_fn,
                                    kTbzOp, true, &br) &&
                    br.word == 0x362000a1u &&
                    br.site + 0x10u < end &&
                    Word(im, br.site + 0x04u) == 0xf85f03a0u &&  // ldur x0, [x29, #-0x10]
                    Word(im, br.site + 0x08u) == kMovX15X29 &&
                    Word(im, br.site + 0x10u) == kRet) {
                    empty_build_site = br;
                    ++empty_build_hits;
                }
            }
        }

        // RecentsViewController.doClearAnim.
        if (w8 == 0xd10101efu) {
            const size_t end = FunctionEnd(im, va, 0x320u);
            if (BodyHasCall(im, va, end, rx_set_fn) &&
                BodyHasCall(im, va, end, rx_get_fn) &&
                BodyCallCount(im, va, end, log_with_tag_fn) == 2u) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x140u, end, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &br) &&
                    br.word == 0x37200301u) {
                    do_clear_site = br;
                    ++do_clear_hits;
                }
            }
        }

        // RecentsViewController.resetTaskViewsEnterAnimation.
        if (w8 == 0xd100a1efu || w8 == 0xd100c1efu) {
            const size_t end = FunctionEnd(im, va, 0x1e0u);
            size_t lt_at = 0u;
            if (BodyHasWord(im, va, va + 0x80u, rvc_layout_type_mov, &lt_at) &&
                BodyHasCall(im, va, end, rx_get_fn) &&
                BodyHasCall(im, va, end, rx_set_fn)) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x20u, lt_at, off_is_pad, dc_slot, inst_find_fn,
                                    kTbzOp, true, &br) &&
                    br.word == 0x362001c1u) {
                    reset_enter_site = br;
                    ++reset_enter_hits;
                }
            }
        }

        // _TaskWidgetState._buildGestureWrapper (stur x1, [x29, #-0x30] + BL fold_large_fn + 2x rx_get_fn).
        if (w8 == 0xd101a1efu || w8 == 0xd10181efu || w8 == 0xd101c1efu) {
            const size_t end = FunctionEnd(im, va, 0x580u);
            size_t fl_at = 0u;
            if (BodyHasCall(im, va, va + 0x1c0u, fold_large_fn, &fl_at) &&
                BodyCallCount(im, fl_at, end, rx_get_fn) >= 2u) {
                for (size_t at = va + 0x80u; at + 12u <= fl_at; at += 4u) {
                    if (IsLdurWOff(Word(im, at), off_is_pad) &&
                        (Word(im, at) & 0x1fu) == 1u &&
                        IsAddDecompress(Word(im, at + 4u), 1u) &&
                        Word(im, at + 8u) == 0xf81d03a1u &&  // stur x1, [x29, #-0x30]
                        PrecededByDeviceConfigLookup(im, va, at, dc_slot, inst_find_fn)) {
                        gesture_wrapper_store = {at + 8u, 0xf81d03a1u};
                        ++gesture_wrapper_hits;
                        break;
                    }
                }
            }
        }

        // _TaskWidgetState._handleDragStart (BL fold_large_fn + 3x rx_get_fn + rx_set_fn + tbz w2, #4).
        if (w8 == 0xd100e1efu || w8 == 0xd10101efu) {
            const size_t end = FunctionEnd(im, va, 0x800u);
            size_t fl_at = 0u;
            if (BodyHasCall(im, va, end, fold_large_fn, &fl_at) &&
                BodyCallCount(im, va, fl_at, rx_get_fn) >= 3u &&
                BodyHasCall(im, va, fl_at, rx_set_fn)) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, fl_at, end, off_is_pad, dc_slot, inst_find_fn,
                                    kTbzOp, true, &br, 20u) &&
                    (br.word & 0xfff8001fu) == 0x36200002u) {
                    drag_start_site = br;
                    ++drag_start_hits;
                }
            }
        }

        // Optional (0308+): _TaskWidgetState._buildAnimatedContent (tbz w1, #4, +0x14 -> ldur x0, [x29, #-0x28]; ret).
        if (w8 == 0xd100c1efu) {
            const size_t end = FunctionEnd(im, va, 0x260u);
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0xe0u, end, off_is_pad, dc_slot, inst_find_fn,
                                kTbzOp, true, &br) &&
                br.word == 0x362000a1u &&
                br.site + 0x10u < end &&
                Word(im, br.site + 0x04u) == 0xf85d83a0u &&  // ldur x0, [x29, #-0x28]
                Word(im, br.site + 0x08u) == kMovX15X29 &&
                Word(im, br.site + 0x10u) == kRet) {
                anim_content_site = br;
                ++anim_content_hits;
            }
        }

        // _TaskWidgetState._handleAppearAnimation (stur x2, [x29, #-0x20] + rvc_layout_type_mov + rx_get_fn).
        if (w8 == 0xd100e1efu) {
            const size_t end = FunctionEnd(im, va, 0x500u);
            size_t lt_at = 0u;
            if (BodyHasWord(im, va, end, rvc_layout_type_mov, &lt_at) &&
                lt_at > va + 0x180u &&
                lt_at + 0x20u < end &&
                Call(im, lt_at + 0x10u) == rx_get_fn) {
                for (size_t at = lt_at - 0x30u; at + 12u <= lt_at; at += 4u) {
                    if (IsLdurWOff(Word(im, at), off_is_pad) &&
                        (Word(im, at) & 0x1fu) == 2u &&
                        IsAddDecompress(Word(im, at + 4u), 2u) &&
                        Word(im, at + 8u) == 0xf81e03a2u) {  // stur x2, [x29, #-0x20]
                        appear_anim_store = {at + 8u, 0xf81e03a2u};
                        ++appear_anim_hits;
                        break;
                    }
                }
            }
        }

        // _TaskWidgetState._initialVerticalEnterOffset vs TaskFlightAnimationDriver.extraVerticalOffset.
        // Both start with isPad tbnz w1, #4, +0x14 -> eor v0, v0, v0; mov x15, x29; ldp; ret.
        if (w8 == 0xd10081efu || w8 == 0xd10041efu) {
            const size_t end = FunctionEnd(im, va, 0x220u);
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0x20u, va + 0xe0u, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &br) &&
                br.word == 0x372000a1u &&
                br.site + 0x10u < end &&
                Word(im, br.site + 0x04u) == 0x6e201c00u &&  // eor v0.16b, v0.16b, v0.16b
                Word(im, br.site + 0x08u) == kMovX15X29 &&
                Word(im, br.site + 0x10u) == kRet &&
                BodyHasCall(im, br.target, end, rx_get_fn)) {
                if (w8 == 0xd10081efu && BodyHasWord(im, br.target, end, 0x1e631001u)) {
                    init_vert_site = br;
                    ++init_vert_hits;
                } else if (w8 == 0xd10041efu && !BodyHasWord(im, br.target, end, 0x1e631001u)) {
                    extra_vert_fn = va;
                    extra_vert_site = br;
                    // Extract _flightScrollDelta (called twice near end) & _stackedLocalDx (called once between them).
                    size_t c[4]{};
                    size_t cn = 0u;
                    for (size_t at = br.target; at < end && cn < 4u; at += 4u) {
                        const size_t t = Call(im, at);
                        if (t != 0u && t != rx_get_fn && Word(im, t) == kPrologue0) {
                            // filter out runtime stubs (usually at end of image)
                            if (at > va + 0xd0u) c[cn++] = t;
                        }
                    }
                    if (cn >= 3u && c[0] == c[2] && c[0] != c[1]) {
                        flight_scroll_delta_fn = c[0];
                        stacked_local_dx_fn = c[1];
                    }
                    ++extra_vert_hits;
                }
            }
        }

        // _GestureAnimTaskListWidgetState._isCardInVisibleRange (calls max_visible_fn >= 2x + is_phone_fn).
        if (w8 == 0xd100c1efu || w8 == 0xd100e1efu) {
            const size_t end = FunctionEnd(im, va, 0x4c0u);
            if (BodyCallCount(im, va, end, max_visible_fn) >= 2u &&
                BodyHasCall(im, va, end, is_phone_fn)) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x40u, va + 0x120u, off_is_pad, dc_slot,
                                    inst_find_fn, kTbnzOp, false, &br)) {
                    is_card_vis_site = br;
                    ++is_card_vis_hits;
                }
            }
        }

        // _GestureAnimTaskListWidgetState._buildAnimTaskCardWidget (frame 0x78, isPad tbz -> fold_large_fn -> tbnz w0,#4).
        if (w8 == 0xd101e1efu) {
            const size_t end = FunctionEnd(im, va, 0x7c0u);
            size_t fl_at = 0u;
            if (BodyHasCall(im, va, va + 0x2c0u, fold_large_fn, &fl_at) && fl_at > va + 0x140u &&
                fl_at + 12u < end &&
                (Word(im, fl_at + 4u) & 0xfff8001fu) == 0x37200000u &&  // tbnz w0, #4, ...
                Word(im, fl_at + 8u) == 0xf9403f40u &&  // ldr x0, [x26, #0x78]
                BodyHasWord(im, fl_at, end, 0x1e623823u)) {  // fsub d3, d1, d2
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, fl_at - 0x80u, fl_at, off_is_pad, dc_slot,
                                    inst_find_fn, kTbzOp, true, &br) &&
                    br.target == fl_at + 8u) {
                    build_anim_card_site = br;
                    ++build_anim_card_hits;
                }
            }
        }

        // TaskFlightAnimationDriver.startPush (isPad tbz w1, #4, +0x5c -> fold_large_fn -> eor x1, x0, #0x10).
        if (w8 == 0xd10261efu || w8 == 0xd10241efu || w8 == 0xd10221efu || w8 == 0xd10281efu) {
            const size_t end = FunctionEnd(im, va, 0x1000u);
            size_t fl_at = 0u;
            if (BodyHasCall(im, va, end, fold_large_fn, &fl_at) &&
                fl_at + 0x14u < end &&
                Word(im, fl_at + 0x04u) == 0xd27c0001u &&  // eor x1, x0, #0x10
                Word(im, fl_at + 0x10u) == 0x9100c2c0u) {  // add x0, x22, #0x30
                PadRecentsBranchSite s1{}, s2{};
                if (FindIsPadBranch(im, va, fl_at - 0x80u, fl_at, off_is_pad, dc_slot,
                                    inst_find_fn, kTbzOp, true, &s1) &&
                    s1.target == fl_at + 0x10u) {
                    start_push_s1 = s1;
                    // Optional (1029+) site 2: tbz w1, #4, +0x0c -> add x2, x22, #0x30
                    if (FindIsPadBranch(im, va, fl_at + 0x20u, fl_at + 0x180u, off_is_pad, dc_slot,
                                        inst_find_fn, kTbzOp, true, &s2) &&
                        s2.word == 0x36200061u &&
                        s2.target + 4u <= end && Word(im, s2.target) == 0x9100c2c2u) {
                        start_push_s2 = s2;
                    }
                    ++start_push_hits;
                }
            }
        }

        return true;
    });

    if (layout_config_hits != 1u || !resolve_padding_fn) {
        return Fail(why, "LayoutConfig factory contract mismatch"), PadRecentsSites{};
    }
    if (refresh_recents_hits != 1u) return Fail(why, "RecentsViewController.refreshRecents mismatch"), PadRecentsSites{};
    if (layout_inner_hits != 1u) return Fail(why, "_RecentsLayoutWidgetState closures mismatch"), PadRecentsSites{};
    if (layout_did_change_hits != 1u) return Fail(why, "_RecentsLayoutWidgetState.didChangeDependencies mismatch"), PadRecentsSites{};
    if (postframe_hits != 1u) return Fail(why, "RecentsPageState postFrame overlay mismatch"), PadRecentsSites{};
    if (recents_page_build_hits != 1u) return Fail(why, "RecentsPageState.build mismatch"), PadRecentsSites{};
    if (hide_mem_info_hits != 1u) return Fail(why, "RecentsPageState.build.<Obx> memoryInfo mismatch"), PadRecentsSites{};
    if (pad_ovl_vis_hits != 1u) return Fail(why, "RecentsPadButtonsOverlay.build.<Obx> mismatch"), PadRecentsSites{};
    if (mem_info_pad_hits != 1u) return Fail(why, "RecentsPageState.build.<Obx> memoryInfoPad mismatch"), PadRecentsSites{};
    if (modal_barrier_hits != 1u) return Fail(why, "_RecentsPageRoute.buildModalBarrier mismatch"), PadRecentsSites{};
    if (recents_dock_enter_hits != 1u) return Fail(why, "RecentsState.onEnter mismatch"), PadRecentsSites{};
    if (desktop_holding_hits != 1u) return Fail(why, "DesktopState.handleEvent GestureHolding mismatch"), PadRecentsSites{};
    if (nav_bar_bg_hits != 1u) return Fail(why, "RecentsViewController.setNavigationBarBackground mismatch"), PadRecentsSites{};
    if (empty_init_hits != 1u) return Fail(why, "_RecentsEmptyWidgetState.initState mismatch"), PadRecentsSites{};
    if (empty_build_hits != 1u) return Fail(why, "_RecentsEmptyWidgetState.build mismatch"), PadRecentsSites{};
    if (do_clear_hits != 1u) return Fail(why, "RecentsViewController.doClearAnim mismatch"), PadRecentsSites{};
    if (reset_enter_hits != 1u) return Fail(why, "RecentsViewController.resetTaskViewsEnterAnimation mismatch"), PadRecentsSites{};
    if (gesture_wrapper_hits != 1u) return Fail(why, "_TaskWidgetState._buildGestureWrapper mismatch"), PadRecentsSites{};
    if (drag_start_hits != 1u) return Fail(why, "_TaskWidgetState._handleDragStart mismatch"), PadRecentsSites{};
    if (anim_content_hits > 1u) return Fail(why, "ambiguous _TaskWidgetState._buildAnimatedContent"), PadRecentsSites{};
    if (appear_anim_hits != 1u) return Fail(why, "_TaskWidgetState._handleAppearAnimation mismatch"), PadRecentsSites{};
    if (init_vert_hits != 1u) return Fail(why, "_TaskWidgetState._initialVerticalEnterOffset mismatch"), PadRecentsSites{};
    if (is_card_vis_hits != 1u) return Fail(why, "_GestureAnimTaskListWidgetState._isCardInVisibleRange mismatch"), PadRecentsSites{};
    if (build_anim_card_hits != 1u) return Fail(why, "_GestureAnimTaskListWidgetState._buildAnimTaskCardWidget mismatch"), PadRecentsSites{};
    if (extra_vert_hits != 1u || !flight_scroll_delta_fn || !stacked_local_dx_fn) {
        return Fail(why, "TaskFlightAnimationDriver.extraVerticalOffset mismatch"), PadRecentsSites{};
    }
    if (start_push_hits != 1u) return Fail(why, "TaskFlightAnimationDriver.startPush mismatch"), PadRecentsSites{};

    // Extract refreshRecents epilogue + its 3 tail calls + RotationHelper._instance static slot.
    size_t sync_refresh_recents = 0u;
    size_t tail_call1 = 0u, tail_call2 = 0u, tail_call3 = 0u;
    uint32_t rh_static_ldr = 0u, rh_sentinel_ldr = 0u;
    {
        const size_t end = FunctionEnd(im, refresh_recents_fn, 0x380u);
        for (size_t at = refresh_recents_fn + 0x20u; at + 0x38u <= refresh_recents_fn + 0x90u; at += 4u) {
            if (Word(im, at) == 0xf9403f40u) {  // ldr x0, [x26, #0x78]
                const uint32_t w_slot = Word(im, at + 4u);
                const uint32_t w_sent = Word(im, at + 8u);
                if ((w_slot & 0xffc003ffu) == 0xf9400000u &&   // ldr x0, [x0, #rh_slot]
                    (w_sent & 0xffc003ffu) == 0xf9400370u) {   // ldr x16, [x27, #sentinel_off]
                    for (size_t d = 0x10u; d <= 0x30u; d += 4u) {
                        if (Word(im, at + d) == 0xb840f001u &&       // ldur w1, [x0, #0xf]
                            Word(im, at + d + 4u) == 0x8b1c8021u &&  // add x1, x1, x28, lsl #32
                            Call(im, at + d + 8u) == rx_get_fn) {
                            // Rewrite ldr x0, [x0, #imm] -> ldr x16, [x16, #imm]
                            // and ldr x16, [x27, #imm] -> ldr x17, [x27, #imm]
                            rh_static_ldr = (w_slot & ~0x3ffu) | (16u << 5u) | 16u;
                            rh_sentinel_ldr = (w_sent & ~0x1fu) | 17u;
                            break;
                        }
                    }
                }
                break;
            }
        }
        for (size_t at = refresh_recents_fn + 0x100u; at + 16u <= end; at += 4u) {
            if (Word(im, at) == kMovX0Null &&
                Word(im, at + 4u) == kMovX15X29 &&
                Word(im, at + 8u) == kEpilogueLdp &&
                Word(im, at + 12u) == kRet) {
                sync_refresh_recents = at + 4u;
                // Walk back to collect the 3 preceding BL calls.
                tail_call3 = Call(im, at - 4u);
                tail_call2 = Call(im, at - 0x0cu);
                tail_call1 = Call(im, at - 0x18u);
                break;
            }
        }
    }
    if (!sync_refresh_recents || !tail_call1 || !tail_call2 || !tail_call3 ||
        rh_static_ldr == 0u || rh_sentinel_ldr == 0u) {
        return Fail(why, "RecentsViewController.refreshRecents epilogue mismatch"), PadRecentsSites{};
    }

    // -------------------------------------------------------------------------
    // Pass 4:
    //   - RecentsViewController.calculateLayoutResult (SOLE caller of layout_config_fn)
    //   - EnterRecentsLifecycleHandler.onSceneStart (calls tail_call1 + tail_call2 + tail_call3)
    //     -> cancelHomeToRecentsFallbackTimer & resetSkipExitAnimationFlag -> off_recents_start
    //   - TaskFlightAnimationDriver.extraHorizontalOffset (calls flight_scroll_delta_fn + stacked_local_dx_fn)
    // -------------------------------------------------------------------------
    size_t calc_layout_fn = 0u, calc_layout_hits = 0u;
    size_t on_scene_start_fn = 0u, on_scene_start_hits = 0u;
    size_t extra_horiz_hits = 0u;
    PadRecentsBranchSite extra_horiz_site{};

    index.VisitEntries([&](size_t va, uint32_t w8) {
        const size_t end = FunctionEnd(im, va, 0x900u);
        if (w8 == 0xd10121efu && BodyHasCall(im, va, end, layout_config_fn)) {
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0x60u, va + 0x100u, off_is_pad, dc_slot,
                                inst_find_fn, kTbnzOp, false, &br) &&
                br.word == 0x37200941u) {
                calc_layout_fn = va;
                ++calc_layout_hits;
            }
        }
        if (va != refresh_recents_fn &&
            BodyHasCall(im, va, end, tail_call1) &&
            BodyHasCall(im, va, end, tail_call2) &&
            BodyHasCall(im, va, end, tail_call3)) {
            on_scene_start_fn = va;
            ++on_scene_start_hits;
        }
        if (va != extra_vert_fn &&
            (w8 == 0xd10041efu || w8 == 0xd10061efu)) {
            const size_t h_end = FunctionEnd(im, va, 0x240u);
            if (BodyHasCall(im, va, h_end, flight_scroll_delta_fn) &&
                BodyHasCall(im, va, h_end, stacked_local_dx_fn)) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x20u, va + 0xa0u, off_is_pad, dc_slot, inst_find_fn,
                                    kTbnzOp, false, &br) &&
                    br.word == 0x37200241u) {
                    extra_horiz_site = br;
                    ++extra_horiz_hits;
                }
            }
        }
        return true;
    });

    if (calc_layout_hits != 1u) return Fail(why, "RecentsViewController.calculateLayoutResult mismatch"), PadRecentsSites{};
    if (on_scene_start_hits != 1u) return Fail(why, "EnterRecentsLifecycleHandler.onSceneStart mismatch"), PadRecentsSites{};
    if (extra_horiz_hits != 1u) return Fail(why, "TaskFlightAnimationDriver.extraHorizontalOffset mismatch"), PadRecentsSites{};

    // Extract cancelHomeToRecentsFallbackTimer & resetSkipExitAnimationFlag from on_scene_start_fn
    // BEFORE the first tail_call1 (_setShowMemoryAndClearWidgets), excluding _cancelRecentsRouteGuard.
    size_t cancel_fallback_fn = 0u, cancel_fallback_hits = 0u;
    int32_t off_skip_exit = -1, skip_exit_hits = 0;
    {
        const size_t end = FunctionEnd(im, on_scene_start_fn, 0x900u);
        size_t stop_at = end;
        BodyHasCall(im, on_scene_start_fn, end, tail_call1, &stop_at);
        for (size_t at = on_scene_start_fn + 0x40u; at < stop_at; at += 4u) {
            const size_t t = Call(im, at);
            if (!t || Word(im, t) != kPrologue0 || Word(im, t + 4u) != kPrologue1) continue;
            // cancelHomeToRecentsFallbackTimer: exact 0x48 bytes, stur x1, [x29, #-8], stur w22, mov x0, x22, epilogue.
            if (Word(im, t + 0x08u) == 0xd10021efu &&
                Word(im, t + 0x10u) == 0xf81f83a1u &&
                Word(im, t + 0x38u) == kMovX0Null &&
                Word(im, t + 0x3cu) == kMovX15X29 &&
                Word(im, t + 0x40u) == kEpilogueLdp &&
                Word(im, t + 0x44u) == kRet &&
                (Word(im, t + 0x34u) & 0xffe00fffu) == 0xb8000036u &&
                t != cancel_fallback_fn) {
                cancel_fallback_fn = t;
                ++cancel_fallback_hits;
            }
            // resetSkipExitAnimationFlag: exact 0x2c bytes, ldur w0, [x1, #off]; add; mov x1, x0; add x2, x22, #0x30; bl rx_set_fn; ret.
            if (IsLdurW(Word(im, t + 0x08u), 1u, 0u) &&
                Word(im, t + 0x0cu) == 0x8b1c8000u &&
                Word(im, t + 0x10u) == 0xaa0003e1u &&
                Word(im, t + 0x14u) == 0x9100c2c2u &&
                Call(im, t + 0x18u) == rx_set_fn &&
                Word(im, t + 0x1cu) == kMovX0Null &&
                Word(im, t + 0x28u) == kRet) {
                const int32_t off = kh::arm64::DecodeSignedImm9(Word(im, t + 0x08u));
                if (ValidBoolField(off) && off != off_skip_exit) {
                    off_skip_exit = off;
                    ++skip_exit_hits;
                }
            }
        }
    }
    if (cancel_fallback_hits != 1u) {
        return Fail(why, "RecentsViewController.cancelHomeToRecentsFallbackTimer mismatch"), PadRecentsSites{};
    }
    if (skip_exit_hits != 1 || off_skip_exit < 0) {
        return Fail(why, "RecentsViewController.resetSkipExitAnimationFlag mismatch"), PadRecentsSites{};
    }

    // Leaf scan for RecentsViewController.setRecentsStart using exact off_recents_start = off_skip_exit + 4.
    const int32_t off_recents_start = off_skip_exit + 4;
    const uint32_t set_start_w1 = 0xb8000022u | (uint32_t(off_recents_start & 0x1ff) << 12u);
    size_t set_recents_start_fn = 0u, set_recents_start_hits = 0u;
    for (size_t r = 0u; r < im.range_count; ++r) {
        const auto& rng = im.ranges[r];
        if (!rng.executable || rng.end <= rng.begin + 16u) continue;
        for (size_t va = (rng.begin + 3u) & ~size_t(3u); va + 16u <= rng.end; va += 4u) {
            uint32_t words[4];
            memcpy(words, im.base + va, sizeof(words));
            if (words[0] == 0x910082c2u &&      // add x2, x22, #0x20
                words[1] == set_start_w1 &&     // stur w2, [x1, #off_recents_start]
                words[2] == kMovX0Null &&
                words[3] == kRet) {
                set_recents_start_fn = va;
                ++set_recents_start_hits;
            }
        }
    }
    if (set_recents_start_hits != 1u) {
        return Fail(why, "RecentsViewController.setRecentsStart mismatch"), PadRecentsSites{};
    }

    // -------------------------------------------------------------------------
    // Pass 5: Callers of calc_layout_fn ->
    //   - _FollowingTaskCardState._computeCardSize
    //   - _TaskWidgetState._computeHeightAdjust
    //   - _GestureAnimTaskListWidgetState._buildCardWidgets (optional 9209+)
    //   - RecentsViewController.calculateScale -> TaskCardTypeExtension|_getVerticalWidthFraction
    //   - RecentsViewController.calculateCardRect -> _GestureAnimTaskListWidgetState._buildTaskList
    // -------------------------------------------------------------------------
    size_t follow_card_hits = 0u;
    PadRecentsBranchSite follow_card_site{};
    size_t height_adjust_hits = 0u;
    PadRecentsBranchSite height_adjust_site{};
    size_t build_card_widgets_hits = 0u;
    PadRecentsBranchSite build_card_widgets_site{};
    size_t calc_scale_fn = 0u, calc_scale_hits = 0u;
    size_t calc_card_rect_fn = 0u, calc_card_rect_hits = 0u;

    index.VisitEntries([&](size_t va, uint32_t w8) {
        const size_t end = FunctionEnd(im, va, 0xc00u);
        size_t cl_at = 0u;
        if (!BodyHasCall(im, va, end, calc_layout_fn, &cl_at)) return true;

        // RecentsViewController.calculateCardRect (tiny wrapper calling calc_layout_fn at +0x0c).
        if (cl_at == va + 0x0cu && end <= va + 0x40u && Word(im, cl_at + 4u) == 0xb840b001u) {
            calc_card_rect_fn = va;
            ++calc_card_rect_hits;
            return true;
        }
        // RecentsViewController.calculateScale (frameless wrapper calling calc_layout_fn at +0x30).
        if (cl_at == va + 0x30u && end <= va + 0x80u && w8 == 0xb8413080u &&
            Word(im, cl_at + 4u) == 0xb8413001u) {
            calc_scale_fn = va;
            ++calc_scale_hits;
            return true;
        }
        // _FollowingTaskCardState._computeCardSize (calls is_phone_fn + resolve_padding_fn + 2x calc_layout_fn).
        size_t phone_at = 0u;
        if (BodyCallCount(im, va, end, calc_layout_fn) == 2u &&
            BodyHasCall(im, va, end, resolve_padding_fn) &&
            BodyHasCall(im, va, end, is_phone_fn, &phone_at)) {
            const size_t br = phone_at + 4u;
            const size_t tgt = DecodeTbz14(im, br, kTbnzOp, 0u, 4u);
            if (tgt != 0u) {
                follow_card_site = {br, tgt, Word(im, br), true};  // force !isPhone -> Pad calculateLayoutResult
                ++follow_card_hits;
            }
            return true;
        }
        // _TaskWidgetState._computeHeightAdjust (calls resolve_padding_fn + 1x calc_layout_fn + isPad tbz).
        if (BodyCallCount(im, va, end, calc_layout_fn) == 1u &&
            BodyHasCall(im, va, end, resolve_padding_fn)) {
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, va + 0x40u, cl_at, off_is_pad, dc_slot, inst_find_fn,
                                kTbzOp, true, &br) &&
                br.word == 0x36200261u) {
                height_adjust_site = br;
                ++height_adjust_hits;
            }
            return true;
        }
        // Optional (9209+): _GestureAnimTaskListWidgetState._buildCardWidgets (isPad tbnz right before calc_layout_fn).
        if (cl_at > va + 0x120u && (w8 == 0xd10241efu || w8 == 0xd10221efu || w8 == 0xd10261efu)) {
            PadRecentsBranchSite br{};
            if (FindIsPadBranch(im, va, cl_at - 0x40u, cl_at, off_is_pad, dc_slot, inst_find_fn,
                                kTbnzOp, false, &br) &&
                br.word == 0x37200141u) {
                build_card_widgets_site = br;
                ++build_card_widgets_hits;
            }
        }
        return true;
    });

    if (follow_card_hits != 1u) return Fail(why, "_FollowingTaskCardState._computeCardSize mismatch"), PadRecentsSites{};
    if (height_adjust_hits != 1u) return Fail(why, "_TaskWidgetState._computeHeightAdjust mismatch"), PadRecentsSites{};
    if (build_card_widgets_hits > 1u) return Fail(why, "ambiguous _buildCardWidgets"), PadRecentsSites{};
    if (calc_scale_hits != 1u) return Fail(why, "RecentsViewController.calculateScale mismatch"), PadRecentsSites{};
    if (calc_card_rect_hits != 1u) return Fail(why, "RecentsViewController.calculateCardRect mismatch"), PadRecentsSites{};

    // Pass 6: Callers of calc_scale_fn (3x TaskCardTypeExtension width fractions),
    // calc_card_rect_fn, and optional (1029+) RecentsViewController static singleton slot.
    size_t width_frac_hits = 0u;
    PadRecentsBranchSite width_frac_sites[3]{};
    size_t build_task_list_hits = 0u;
    PadRecentsBranchSite build_task_list_site{};
    uint32_t rc_static_ldr = 0u;
    bool rc_static_conflict = false;
    const uint32_t rc_rot_mov_word = 0xd2800011u | ((rc_rot_offset & 0xffffu) << 5u);

    index.VisitEntries([&](size_t va, uint32_t w8) {
        if (w8 == 0xd10021efu || w8 == 0xd10041efu) {
            const size_t end = FunctionEnd(im, va, 0x1a0u);
            for (size_t at = va + 0x60u; at + 16u <= end; at += 4u) {
                if (Word(im, at) == rc_rot_mov_word &&
                    Word(im, at + 4u) == 0xb8716822u &&   // ldr w2, [x1, x17]
                    Word(im, at + 8u) == 0x8b1c8042u &&   // add x2, x2, x28, lsl #32
                    Word(im, at + 12u) == 0x93417c41u &&  // sbfx x1, x2, #1, #0x1f
                    Word(im, at - 4u) == 0xaa0003e1u) {   // mov x1, x0
                    for (size_t back = 0x20u; back <= 0x60u && at >= va + back; back += 4u) {
                        const size_t p = at - back;
                        const uint32_t b_ldr = Word(im, p + 4u);
                        const uint32_t br = Word(im, p + 12u);
                        if (Word(im, p) == 0xf9403f40u &&          // ldr x0, [x26, #0x78]
                            (b_ldr & 0xffc003ffu) == 0xf9400000u &&  // ldr x0, [x0, #rc_slot]
                            Word(im, p + 8u) == 0x6b16001fu &&     // cmp w0, w22
                            (br & 0xff00001fu) == 0x54000001u) {   // b.ne
                            int32_t imm19 = int32_t((br >> 5u) & 0x7ffffu);
                            if (imm19 & 0x40000) imm19 -= 0x80000;
                            const size_t tgt = size_t(int64_t(p + 12u) + int64_t(imm19) * 4);
                            if (tgt == at - 4u) {
                                const uint32_t reenc = (b_ldr & 0xfffffc00u) | (16u << 5u) | 16u;
                                if (rc_static_ldr != 0u && rc_static_ldr != reenc) {
                                    rc_static_conflict = true;
                                } else {
                                    rc_static_ldr = reenc;
                                }
                                break;
                            }
                        }
                    }
                }
            }
        }
        if (w8 == 0xd10041efu) {
            const size_t end = FunctionEnd(im, va, 0x160u);
            size_t cs_at = 0u;
            if (BodyHasCall(im, va, end, calc_scale_fn, &cs_at)) {
                PadRecentsBranchSite br{};
                if (FindIsPadBranch(im, va, va + 0x50u, cs_at, off_is_pad, dc_slot, inst_find_fn,
                                    kTbzOp, true, &br)) {
                    if (width_frac_hits < 3u) width_frac_sites[width_frac_hits] = br;
                    ++width_frac_hits;
                }
            }
        }
        if (w8 == 0xd10141efu || w8 == 0xd10121efu || w8 == 0xd10161efu) {
            const size_t end = FunctionEnd(im, va, 0x7c0u);
            size_t cr_at = 0u, phone_at = 0u;
            if (BodyHasCall(im, va, end, calc_card_rect_fn, &cr_at) &&
                BodyHasCall(im, va, cr_at, is_phone_fn, &phone_at)) {
                const size_t br = phone_at + 4u;
                const size_t tgt = DecodeTbz14(im, br, kTbzOp, 0u, 4u);
                if (tgt != 0u && Word(im, br) == 0x362000a0u) {
                    build_task_list_site = {br, tgt, 0x362000a0u, false};  // force !isPhone -> fall through to calculateCardRect
                    ++build_task_list_hits;
                }
            }
        }
        return true;
    });

    if (width_frac_hits != 3u) return Fail(why, "TaskCardTypeExtension width fraction mismatch"), PadRecentsSites{};
    if (build_task_list_hits != 1u) return Fail(why, "_GestureAnimTaskListWidgetState._buildTaskList mismatch"), PadRecentsSites{};
    if (rc_static_conflict) return Fail(why, "ambiguous RecentsViewController static slot"), PadRecentsSites{};

    // -------------------------------------------------------------------------
    // Assemble validated PadRecentsSites.
    // -------------------------------------------------------------------------
    PadRecentsSites out{};
    out.screen_aware = {screen_aware_fn + 0x50u, screen_aware_fn + 0x68u, 0x372000c1u, false};
    out.layout_config_ret = layout_config_ret;
    out.refresh_layout_type = refresh_layout_fn;
    out.sync_recents_start = set_recents_start_fn + 0x0cu;
    out.sync_refresh_recents = sync_refresh_recents;
    out.sync_cancel_fallback = cancel_fallback_fn + 0x3cu;
    out.mem_info_coords = mem_info_coords_site;
    out.mem_info_side = mem_info_side_site;
    out.pad_ovl_vis = pad_ovl_vis_site;
    out.fold_clear_gate = fold_clear_gate_site;
    out.fold_clear_coords = fold_clear_coords_site;
    out.recents_dock_hide = recents_dock_enter_site;
    out.rc_rot_offset = rc_rot_offset;
    out.rc_static_ldr = rc_static_ldr;
    out.rh_static_ldr = rh_static_ldr;
    out.rh_sentinel_ldr = rh_sentinel_ldr;

    const PadRecentsBranchSite get_layout_site = {
        get_layout_fn + 0x44u, get_layout_fn + 0x5cu, 0x372000c1u, false};
    const PadRecentsBranchSite header_icon_site = {
        header_icon_fn + 0x50u, header_icon_fn + 0x60u, 0x37200081u, false};
    const PadRecentsBranchSite header_height_site = {
        header_height_fn + 0x5cu, header_height_fn + 0x6cu, 0x37200082u, false};

    const bool ok =
        // Group A: Layout routing & grid selection
        AddBranch(&out, get_layout_site, why, "getLayoutType") &&
        AddBranch(&out, layout_inner_site, why, "_RecentsLayoutWidgetState.innerObx") &&
        AddBranch(&out, layout_outer_site, why, "_RecentsLayoutWidgetState.outerObx") &&
        AddBranch(&out, layout_did_change_site, why, "_RecentsLayoutWidgetState.didChangeDependencies") &&
        // Group B: Overlays, Clear All pill & sweep, Empty state
        AddBranch(&out, postframe_site, why, "RecentsPageState.postFrame") &&
        AddBranch(&out, recents_page_s1, why, "RecentsPageState.build#1") &&
        AddBranch(&out, recents_page_s2, why, "RecentsPageState.build#2") &&
        AddBranch(&out, recents_page_s3, why, "RecentsPageState.build#3") &&
        AddBranch(&out, hide_mem_info_site, why, "RecentsPageState.hideMemoryInfo") &&
        AddBranch(&out, fold_clear_outer_site, why, "RecentsPageState._buildFoldDockClearContainer#mount") &&
        AddBranch(&out, modal_barrier_site, why, "_RecentsPageRoute.buildModalBarrier") &&
        AddBranch(&out, recents_dock_show_site, why, "RecentsState.onEnter#show") &&
        AddBranch(&out, desktop_holding_site, why, "DesktopState.handleEvent#GestureHolding") &&
        AddBranch(&out, nav_bar_bg_site, why, "RecentsViewController.setNavigationBarBackground") &&
        AddBranch(&out, do_clear_site, why, "RecentsViewController.doClearAnim") &&
        AddBranch(&out, clear_btn_sites[0], why, "_RecentsClearAllButtonState#1") &&
        AddBranch(&out, clear_btn_sites[1], why, "_RecentsClearAllButtonState#2") &&
        AddBranch(&out, clear_btn_sites[2], why, "_RecentsClearAllButtonState#3") &&
        AddBranch(&out, clear_btn_sites[3], why, "_RecentsClearAllButtonState#4") &&
        AddBranch(&out, empty_init_site, why, "_RecentsEmptyWidgetState.initState") &&
        AddBranch(&out, empty_build_site, why, "_RecentsEmptyWidgetState.build") &&
        // Group C: Pad Grid & Header geometry
        AddBranch(&out, header_height_site, why, "RecentUtils.taskViewHeaderHeight") &&
        AddBranch(&out, scroll_update_s1, why, "PadFold._handleScrollUpdate#1") &&
        AddBranch(&out, scroll_update_s2, why, "PadFold._handleScrollUpdate#2") &&
        AddBranch(&out, task_header_site, why, "_TaskWidgetState._buildTaskHeader") &&
        AddBranch(&out, header_icon_site, why, "_TaskWidgetState._headerIconSize") &&
        AddBranch(&out, accessible_icon_site, why, "_TaskWidgetState._buildAccessibleIcon") &&
        // Group D: Task card swipe-up dismiss, drag, dismiss, open & appear
        AddBranch(&out, drag_start_site, why, "_TaskWidgetState._handleDragStart") &&
        AddBranch(&out, drag_end_s1, why, "_TaskWidgetState._handleDragEndVertical#1") &&
        AddBranch(&out, drag_end_s2, why, "_TaskWidgetState._handleDragEndVertical#2") &&
        AddBranch(&out, drag_transform_site, why, "_TaskWidgetState._buildDragTransform") &&
        AddBranch(&out, dismiss_transform_site, why, "_TaskWidgetState._buildDismissAnimationTransform") &&
        AddBranch(&out, opacity_scale_site, why, "_TaskWidgetState._buildOpacityScaleTransform") &&
        AddBranch(&out, open_transform_site, why, "_TaskWidgetState._buildOpenTransform") &&
        AddBranch(&out, height_adjust_site, why, "_TaskWidgetState._computeHeightAdjust") &&
        AddBranch(&out, dismissing_anim_site, why, "_TaskWidgetState._handleDismissingAnimation") &&
        AddBranch(&out, init_vert_site, why, "_TaskWidgetState._initialVerticalEnterOffset") &&
        // Group E: App-to-Recents live gesture, follow card & Hero flight
        AddBranch(&out, max_visible_site, why, "_GestureAnimTaskListWidgetState._maxVisibleCards") &&
        AddBranch(&out, is_card_vis_site, why, "_GestureAnimTaskListWidgetState._isCardInVisibleRange") &&
        AddBranch(&out, build_anim_card_site, why, "_GestureAnimTaskListWidgetState._buildAnimTaskCardWidget") &&
        AddBranch(&out, build_task_list_site, why, "_GestureAnimTaskListWidgetState._buildTaskList") &&
        AddBranch(&out, follow_card_site, why, "_FollowingTaskCardState._computeCardSize") &&
        AddBranch(&out, width_frac_sites[0], why, "TaskCardTypeExtension#1") &&
        AddBranch(&out, width_frac_sites[1], why, "TaskCardTypeExtension#2") &&
        AddBranch(&out, width_frac_sites[2], why, "TaskCardTypeExtension#3") &&
        AddBranch(&out, start_push_s1, why, "TaskFlightAnimationDriver.startPush#1") &&
        AddBranch(&out, extra_vert_site, why, "TaskFlightAnimationDriver.extraVerticalOffset") &&
        AddBranch(&out, extra_horiz_site, why, "TaskFlightAnimationDriver.extraHorizontalOffset") &&
        AddBranch(&out, reset_enter_site, why, "RecentsViewController.resetTaskViewsEnterAnimation") &&
        AddBranch(&out, home_to_recents_site, why, "ActionPerformer._performHomeToRecents") &&
        // Direct isPad bool stores (3 sites)
        AddStore(&out, grid_build_store, why, "PadFold.build") &&
        AddStore(&out, gesture_wrapper_store, why, "_TaskWidgetState._buildGestureWrapper") &&
        AddStore(&out, appear_anim_store, why, "_TaskWidgetState._handleAppearAnimation");

    if (!ok) return {};

    // Version-conditional optional sites (present on 9209+/0308+/1029+, absent on earlier builds).
    if (build_anim_item_hits == 1u) {
        if (!AddBranch(&out, build_anim_item_s1, why, "PadFold._buildAnimatedItem#1") ||
            !AddBranch(&out, build_anim_item_s2, why, "PadFold._buildAnimatedItem#2")) {
            return {};
        }
    }
    if (slide_anim_hits == 1u &&
        !AddBranch(&out, slide_anim_site, why, "PadFold._onSlideAnimationStatus")) {
        return {};
    }
    if (anim_content_hits == 1u &&
        !AddBranch(&out, anim_content_site, why, "_TaskWidgetState._buildAnimatedContent")) {
        return {};
    }
    if (build_card_widgets_hits == 1u &&
        !AddBranch(&out, build_card_widgets_site, why, "_GestureAnimTaskListWidgetState._buildCardWidgets")) {
        return {};
    }
    if (start_push_s2 &&
        !AddBranch(&out, start_push_s2, why, "TaskFlightAnimationDriver.startPush#2")) {
        return {};
    }
    if (task_header_build_hits == 1u &&
        !AddBranch(&out, task_header_build_site, why, "_TaskHeaderWidgetState.build")) {
        return {};
    }
    if (task_header_content_hits == 1u) {
        if (!AddBranch(&out, task_header_gap_site, why, "_TaskHeaderWidgetState._buildHeaderContent#gap") ||
            !AddBranch(&out, task_header_icon_site, why, "_TaskHeaderWidgetState._buildHeaderContent#icon")) {
            return {};
        }
    }

    if (!out) {
        Fail(why, "incomplete PadRecentsSites");
        return {};
    }
    return out;
}
