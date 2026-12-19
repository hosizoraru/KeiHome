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

}  // namespace

PadDockSites ResolvePadDock(const Arm64DartEntryIndex& index, const char** why) {
    if (why) *why = nullptr;
    const IconHighlightImage& im = index;
    if (!ValidateArm64DartImage(im)) {
        Fail(why, "invalid Dart image");
        return {};
    }

    // 1. Anchor: HotSeatsConstants2.itemSpacing (exact 0x30-byte getter returning 16.0 / 8.0).
    size_t spacing_fn = 0u;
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
    const size_t hs_is_pad_fn = Call(im, spacing_fn + 0x08u);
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
    const size_t get_dev_type_fn = Call(im, hs_is_pad_fn + 0x08u);
    const size_t rx_value_fn = Call(im, hs_is_pad_fn + 0x40u);
    if (!get_dev_type_fn || !rx_value_fn) {
        Fail(why, "missing getDeviceType or RxObjectMixin.value target");
        return {};
    }

    // Single pass for DeviceConfigExtension|isPadModeDisplay, recommendMaxCount,
    // and HotseatLayerGetxController.to (linked by get_dev_type_fn, hs_is_pad_fn, rx_value_fn).
    size_t dc_is_pad_fn = 0u, dc_is_pad_hits = 0u;
    size_t rec_max_site = 0u, rec_max_hits = 0u;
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
    if (rec_max_hits != 1u) {
        Fail(why, rec_max_hits ? "ambiguous HotSeatsConstants2.recommendMaxCount"
                               : "missing HotSeatsConstants2.recommendMaxCount");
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
    // and HomePageState._realBuild.<closure> mount slots (linked by off_is_pad, off_is_fold, fold_large_fn).
    size_t show_normal_fn = 0u, show_normal_hits = 0u;
    size_t large_dock_fn = 0u, large_dock_hits = 0u;
    size_t dispatch_tbnz = 0u, dispatch_phone = 0u, dispatch_hits = 0u;
    uint32_t dispatch_word = 0u;
    size_t mount_closing_site = 0u, mount_normal_site = 0u, mount_hits = 0u;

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
        // gated by ldur w1, [x0, #off_is_fold] + tbnz w1, #4, +0xa0 (true / false) and off_is_pad + tbnz +0x6c.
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
                if (Word(im, c2_tbnz) == 0x37200501u &&
                    Word(im, c2_tbnz + 0x14u) == 0x9100c2c2u &&  // add x2, x22, #0x30 (false)
                    Call(im, c2_tbnz + 0x18u) == slot_fn &&
                    Call(im, c2_tbnz - 0x0cu) == inst_find_fn &&
                    IsLdurW(Word(im, c2_tbnz - 0x08u), 0u, 1u) &&
                    kh::arm64::DecodeSignedImm9(Word(im, c2_tbnz - 0x08u)) == off_is_fold &&
                    Word(im, c3_tbnz) == 0x37200361u &&
                    Word(im, c3_tbnz + 0x10u) == 0x9100c2c2u &&  // add x2, x22, #0x30 (false)
                    Call(im, c3_tbnz + 0x14u) == slot_fn &&
                    Call(im, c3_tbnz - 0x0cu) == inst_find_fn &&
                    IsLdurW(Word(im, c3_tbnz - 0x08u), 0u, 1u) &&
                    kh::arm64::DecodeSignedImm9(Word(im, c3_tbnz - 0x08u)) == off_is_pad &&
                    Word(im, slot_fn) == kPrologue0 &&
                    Word(im, slot_fn + 0x60u) == kRet) {
                    mount_closing_site = c1_tbnz;
                    mount_normal_site = c2_tbnz;
                    ++mount_hits;
                    break;
                }
            }
        }
        return true;
    });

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
    out.recommend_max = rec_max_site;
    out.show_search = search_fn + 0x08u;
    out.show_xiaoai = xiaoai_fn + 0x08u;
    out.mount_closing = mount_closing_site;
    out.mount_normal = mount_normal_site;
    return out;
}
