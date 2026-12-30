// SPDX-License-Identifier: Apache-2.0
#include "launcher_label_profile.h"
#include "arm64_aot_analyzer.h"
#include "arm64_dart_entry_index.h"
#include <string.h>

namespace {
using LabelWord = kh::arm64::WordMask;
#include "launcher_label_patterns.inc"
#include "launcher_appearance_patterns.inc"
#include "launcher_label_variants.inc"
#include "launcher_label_wrapper_patterns.inc"
bool Reject(const char** why, const char* text) { if (why) *why = text; return false; }
bool Contains(const IconHighlightImage& im, size_t pc, size_t n) {
    return kh::arm64::Contains(im, pc, n, true);
}
uint32_t Word(const IconHighlightImage& im, size_t pc) {
    return kh::arm64::ReadWord(im, pc);
}
int32_t Field(uint32_t w) { return kh::arm64::DecodeSignedImm9(w); }
uint32_t Slot(uint32_t w) { return kh::arm64::DecodeScaledUimm12x8(w); }
size_t Call(const IconHighlightImage& im, size_t pc) {
    return kh::arm64::DecodeBranch26(im, pc, true);
}
template<size_t N>
bool Matches(const IconHighlightImage& im, size_t pc, const LabelWord (&p)[N]) {
    return kh::arm64::MatchWords(im, pc, p, N);
}
template<size_t N, typename Predicate>
size_t FindWhere(const IndexedArm64Image& im, const LabelWord (&p)[N], Predicate accepts) {
    size_t found = 0; bool ambiguous = false;
    if (im.Covers(p, N)) {
        im.VisitEntries([&](size_t pc, uint32_t third) {
            if constexpr (N >= 3) {
                if ((third & p[2].mask) != p[2].word) return true;
            }
            if (Matches(im, pc, p) && accepts(pc)) {
                if (found) { ambiguous = true; return false; }
                found = pc;
            }
            return true;
        });
        return ambiguous ? 0 : found;
    }
    im.VisitCandidates(false, [&](size_t pc, uint32_t first) {
        if ((first & p[0].mask) == p[0].word && Matches(im, pc, p) && accepts(pc)) {
            if (found) { ambiguous = true; return false; }
            found = pc;
        }
        return true;
    });
    return ambiguous ? 0 : found;
}
template<size_t N>
size_t Find(const IndexedArm64Image& im, const LabelWord (&p)[N], size_t call = 0, size_t target = 0) {
    return FindWhere(im, p, [&](size_t pc) { return !target || Call(im, pc + call) == target; });
}
uint32_t AllocationTag(const IconHighlightImage& im, size_t pc) {
    const uint32_t a = Word(im, pc), b = Word(im, pc + 4), c = Word(im, pc + 8);
    if ((a & 0xffe0001fu) != 0xd2800002u || (b & 0xffe0001fu) != 0xf2a00002u ||
            (c & 0xfc000000u) != 0x14000000u) return 0;
    const int64_t n = c & 0x3ffffff;
    const int64_t generic = int64_t(pc + 8) + (n - (n & 0x2000000 ? 0x4000000 : 0)) * 4;
    if (generic <= 0 || (!Matches(im, size_t(generic), kLabelAllocator) &&
            !Matches(im, size_t(generic), kLabelParameterizedAllocator))) return 0;
    return (a >> 5 & 65535) | (b >> 5 & 65535) << 16;
}
bool NoInteriorBranches(const IconHighlightImage& im, const size_t* starts, size_t count) {
    for (size_t i = 0; i < im.range_count; ++i) {
        const auto& r = im.ranges[i]; if (!r.executable) continue;
        for (size_t pc = r.begin; pc + 4 <= r.end; pc += 4) {
            const uint32_t w = kh::arm64::ReadWordUnchecked(im, pc); int64_t n = 0; unsigned bits = 0;
            if ((w & 0x7c000000u) == 0x14000000u) { n = w & 0x3ffffff; bits = 26; }
            else if ((w & 0xff000010u) == 0x54000000u || (w & 0x7e000000u) == 0x34000000u) {
                n = w >> 5 & 0x7ffff; bits = 19;
            } else if ((w & 0x7e000000u) == 0x36000000u) { n = w >> 5 & 0x3fff; bits = 14; }
            if (!bits) continue;
            const int64_t to = int64_t(pc) + (n - (n & (int64_t{1} << (bits-1)) ? int64_t{1} << bits : 0)) * 4;
            for (size_t j = 0; j < count; ++j) {
                if (to > int64_t(starts[j]) && to < int64_t(starts[j] + 16)) return false;
            }
        }
    }
    return true;
}
size_t Either(size_t a, size_t b) {
    return a && b && a != b ? 0 : a ? a : b;
}

bool MatchesExpandedChangeEvent(const IndexedArm64Image& im, size_t at) {
    if (!Contains(im, at, sizeof(kLabelChangeEventExpanded) / sizeof(LabelWord) * 4)) return false;
    const uint32_t root = Word(im, at + 16);
    if ((root & 0xffe0001fu) != 0x92800011u) return false;
    const int slot_delta = int((root >> 5) & 65535) - int(0x28f1u >> 5);
    const uint32_t frame = ((Word(im, at + 8) >> 10) & 4095);
    if ((frame & 7) || frame > 0x800 || ((root >> 5) & 65535) + 32 >= frame ||
            (((root >> 5) & 65535) + 1) % 8)
        return false;
    for (size_t i = 0; i < sizeof(kLabelChangeEventExpanded) / sizeof(LabelWord); ++i) {
        const auto& expected = kLabelChangeEventExpanded[i];
        const uint32_t word = Word(im, at + 4*i);
        if ((expected.word & 0xffe0001fu) == 0x92800011u) {
            if ((word & 0xffe0001fu) != 0x92800011u ||
                    int((word >> 5) & 65535) != int((expected.word >> 5) & 65535) + slot_delta)
                return false;
        } else if (i == 10) {
            const uint32_t count = (word >> 5) & 65535;
            if ((word & 0xffe0001fu) != 0xd2800001u || count < 3 || count > 32)
                return false;
        } else if ((word & expected.mask) != expected.word) return false;
    }
    return true;
}

size_t FindExpandedChangeEvent(const IndexedArm64Image& im) {
    size_t found = 0;
    bool ambiguous = false;
    if (im.Covers(kLabelChangeEventExpanded, 3)) {
        im.VisitEntries([&](size_t at, uint32_t third) {
            if ((third & kLabelChangeEventExpanded[2].mask) != kLabelChangeEventExpanded[2].word ||
                    !MatchesExpandedChangeEvent(im, at)) return true;
            if (found) { ambiguous = true; return false; }
            found = at;
            return true;
        });
        return ambiguous ? 0 : found;
    }
    im.VisitCandidates(false, [&](size_t at, uint32_t first) {
        if (first != kLabelChangeEventExpanded[0].word || !MatchesExpandedChangeEvent(im, at)) return true;
        if (found) { ambiguous = true; return false; }
        found = at;
        return true;
    });
    return ambiguous ? 0 : found;
}

bool ResolveMarqueeWrapper(const IndexedArm64Image& im, LauncherLabelProfile& p) {
    const size_t build = FindWhere(im, kLabelWrapperBuild, [&](size_t at) {
        const size_t closure = Call(im, at + 0xc8);
        const size_t allocator = Call(im, at + 0xd0);
        const size_t ctor = Call(im, at + 0x100);
        return Matches(im, closure, kLabelWrapperClosure) &&
            (AllocationTag(im, allocator) & 0xfff) == 0x71c &&
            Matches(im, ctor, kLabelWrappedCtor);
    });
    if (!build) return false;
    const size_t init = FindWhere(im, kLabelWrapperInit, [&](size_t at) {
        return (AllocationTag(im, Call(im, at)) & 0xfff) == 0x41c;
    });
    if (!init) return false;
    const size_t allocator = Call(im, init);
    const uint32_t tag = AllocationTag(im, allocator);
    const size_t type = FindWhere(im, kLabelWrapperType, [&](size_t at) {
        return ((Word(im, at + 0x38) >> 5) & 65535) == tag >> 12;
    });
    if (!type || tag >> 12 == AllocationTag(im, Call(im, build + 0xd0)) >> 12)
        return false;
    p.marquee_wrapper_build = build;
    p.marquee_wrapper_init = init;
    p.marquee_wrapper_type = type;
    p.marquee_constructor = Call(im, build + 0x100);
    p.marquee_allocator = allocator;
    p.marquee_tag = tag;
    return true;
}

bool ResolveLabelState(const IndexedArm64Image& im, LauncherLabelProfile& p, const char** why) {
    p.value = Find(im, kLabelValue);
    if (!p.value) return Reject(why, "label configuration value graph changed");
    const size_t lines = Find(im, kLabelLines);
    const size_t inline_lines = Find(im, kLabelLinesInline, 0x54, p.value);
    const auto owns_grid_config = [&](size_t pc) {
        if (Call(im, pc + 0x54) != p.value) return false;
        if (lines && Call(im, lines + 12) == pc) return true;
        // Inlined title access shares both the controller slot and Rx field.
        return inline_lines && Word(im, pc + 0x10) == Word(im, inline_lines + 0x10) &&
            Word(im, pc + 0x4c) == Word(im, inline_lines + 0x4c);
    };
    p.config = Either(FindWhere(im, kLabelConfig, owns_grid_config),
                      FindWhere(im, kLabelConfigExpanded, owns_grid_config));
    p.change_event = Either(Find(im, kLabelChangeEvent), FindExpandedChangeEvent(im));
    if (!p.config || !p.change_event)
        return Reject(why, "label configuration graph changed");
    p.grid_slot = Slot(Word(im, p.config + 16));
    p.config_rx_field = uint32_t(Field(Word(im, p.config + 0x4c)));
    p.rx_value_field = uint32_t(Field(Word(im, p.value + 0x3c)));
    if (!p.grid_slot || p.rx_value_field != 0x13 ||
            (p.config_rx_field != 0x2b && p.config_rx_field != 0x2f))
        return Reject(why, "label configuration fields changed");

    size_t log_calls = 0;
    for (size_t at = p.change_event + 0x30; at < p.change_event + 0x120; at += 4) {
        const size_t target = Call(im, at);
        if (!target || !Matches(im, target, kLabelRefreshLog)) continue;
        if (p.refresh_logger && p.refresh_logger != target)
            return Reject(why, "item-change log targets differ");
        if ((Word(im, at + 4) & 0xffe0001fu) != 0x92800011u ||
                Word(im, at + 8) != 0xf8716ba2u)
            return Reject(why, "item-change return value became live");
        if (!log_calls++) { p.refresh_call = at; p.refresh_logger = target; }
    }
    return log_calls == 2 || Reject(why, "item-change refresh call graph changed");
}
} // namespace

bool ResolveLauncherLabelState(const IconHighlightImage& source, LauncherLabelProfile* out,
                               const char** why, const Arm64DartEntryIndex* index) {
    if (why) *why = nullptr;
    if (!out) return Reject(why, "missing label output");
    *out = {};
    if (!ValidateArm64DartImage(source)) return Reject(why, "invalid label image");
    LauncherLabelProfile p{};
    if (!ResolveLabelState(ResolverEntryIndex(source, index).image(), p, why)) return false;
    *out = p;
    return true;
}

bool ResolveLauncherLabels(const IconHighlightImage& source, LauncherLabelProfile* out, const char** why, const Arm64DartEntryIndex* index) {
    if (why) *why = nullptr;
    if (!out) return Reject(why, "missing label output");
    *out = {};
    if (!ValidateArm64DartImage(source)) return Reject(why, "invalid label image");
    const ResolverEntryIndex entries(source, index);
    const auto& im = entries.image();
    LauncherLabelProfile p{};
    if (!ResolveLabelState(im, p, why)) return false;
    p.builder = Find(im, kLabelBuilder);
    p.lines = Either(Find(im, kLabelLines), Find(im, kLabelLinesInline));
    p.measure = Find(im, kLabelMeasure); p.marquee_constructor = Find(im, kLabelMarqueeCtor);
    p.font_refresh = Find(im, kLabelFontRefresh);
    const size_t type = Find(im, kLabelMarqueeType);
    if (!p.builder || !p.lines || !p.measure || !p.font_refresh)
        return Reject(why, "ambiguous label instruction roles");
    if (!p.marquee_constructor && !ResolveMarqueeWrapper(im, p))
        return Reject(why, "unsupported native scrolling title graph");
    const size_t cell = Find(im, kLabelCellContent);
    const size_t grid_factory = cell ? Call(im, cell + 0x34) : 0;
    const size_t grid_body = grid_factory ? grid_factory + 0x64 : 0;
    const bool direct_grid = grid_body && Matches(im, grid_body, kLabelCellGridBody) &&
        Call(im, grid_body + 0x38) == p.value;
    const uint32_t grid_field = (Word(im, grid_body + 0x2c) >> 5) & 65535;
    const bool indexed_grid = grid_body && Matches(im, grid_body, kLabelCellGridBodyExpanded) &&
        grid_field >= 0xff && grid_field <= 0x1ff && (grid_field & 3) == 3 &&
        Call(im, grid_body + 0x3c) == p.value;
    const size_t ticker_effective = Find(im, kLabelTickerEffective);
    const size_t ticker_type = Find(im, kLabelTickerType, 0x98, ticker_effective);
    p.cell_visibility = Find(im, kLabelGridVisibility);
    size_t visibility_tail = 0;
    if (p.cell_visibility) {
        for (size_t at = p.cell_visibility + 0x180; at <= p.cell_visibility + 0x220; at += 4) {
            if (!Matches(im, at, kLabelGridVisibilityTail)) continue;
            if (visibility_tail) return Reject(why, "ambiguous page visibility tail");
            visibility_tail = at;
        }
    }
    if (!cell || (!direct_grid && !indexed_grid) || !ticker_effective || !ticker_type ||
            !p.cell_visibility || !visibility_tail ||
            !(Matches(im, cell + 0xbc, kLabelCellListInit) ||
              (kh::arm64::MatchWords(im, cell + 0xbc, kLabelCellListInit, 8) &&
               Matches(im, cell + 0xdc, kLabelPoolX1) &&
               kh::arm64::MatchWords(im, cell + 0xe4, kLabelCellListInit + 9,
                                     sizeof(kLabelCellListInit) / sizeof(LabelWord) - 9))) ||
            !Matches(im, grid_factory, kLabelCellGridFactory))
        return Reject(why, "ambiguous page visibility graph");
    // Wrap the complete page Stack, including the icon-list Obx. The earlier
    // grid/background Obx alone does not contain app labels.
    for (size_t at = cell + 0xc0; at < cell + 0x120; at += 4) {
        if (!Matches(im, at, kLabelCellStackInit)) continue;
        if (p.cell_call) return Reject(why, "ambiguous page Stack initialization");
        p.cell_call = at - 4;
        memcpy(p.cell_replay, im.base + at, sizeof(p.cell_replay));
    }
    if (!p.cell_call || (AllocationTag(im, Call(im, p.cell_call)) & 0xfff) != 0x21c) return Reject(why, "missing page Stack allocation");
    p.cell_root_slot = Field(Word(im, p.cell_call + 4 + 9*4));
    p.cell_controller_field = uint32_t(Field(Word(im, grid_body + 0x24)));
    p.cell_screen_field = uint32_t(Field(Word(im, p.cell_visibility + 0x64)));
    p.cell_post_expected = Word(im, p.cell_call + 4);
    if (p.cell_root_slot != -8 || p.cell_controller_field != 0xb || !p.cell_screen_field ||
            Word(im, p.cell_call + 48) != 0xaa1d03efu ||
            Word(im, p.cell_call + 52) != 0xa8c179fdu ||
            Word(im, p.cell_call + 56) != 0xd65f03c0u)
        return Reject(why, "page visibility root ABI changed");
    const uint32_t ticker_cid = (Word(im, ticker_type + 0x38) >> 5) & 65535;
    for (size_t r = 0; r < im.range_count; ++r) {
        if (!im.ranges[r].executable) continue;
        for (size_t at = im.ranges[r].begin; at + 12 <= im.ranges[r].end; at += 4) {
            if ((kh::arm64::ReadWordUnchecked(im, at) & 0xffe0001fu) != 0xd2800002u) continue;
            const uint32_t tag = AllocationTag(im, at);
            if (!tag || tag >> 12 != ticker_cid) continue;
            if (p.ticker_tag || (tag & 0xfff) != 0x21c)
                return Reject(why, "TickerMode allocation ABI changed");
            p.ticker_tag = tag;
        }
    }
    if (!p.ticker_tag) return Reject(why, "missing TickerMode allocator");
    // Reuse the live editor's reactive visibility flag. The enum-derived
    // normal/multiselect getters do not track the editor surface lifecycle.
    // The receiver's field-table identity is independently shared by the grid
    // visibility and screen-layer editing graphs, rather than a version table.
    const size_t editing_state = FindWhere(im, kLabelEditingState, [&](size_t pc) {
        return Call(im, pc + 0x54) == p.value &&
            Slot(Word(im, pc + 0x10)) == Slot(Word(im, p.cell_visibility + 0x98)) &&
            Field(Word(im, pc + 0x4c)) == Field(Word(im, p.cell_visibility + 0xd4));
    });
    p.editing = editing_state;
    if (!editing_state ||
            Word(im, p.cell_visibility + 0x94) != 0xf9403f40u ||
            Slot(Word(im, editing_state + 0x10)) != Slot(Word(im, p.cell_visibility + 0x98)) ||
            Field(Word(im, editing_state + 0x4c)) != Field(Word(im, p.cell_visibility + 0xd4)))
        return Reject(why, "ambiguous native editing subscription graph");
    p.editing_slot = Slot(Word(im, editing_state + 0x10));
    // Subscribe the reactive parent on both cached and cold ordinary-icon paths.
    // Fresh immutable drag/shortcut copies make cached GetBuilder titles rebuild;
    // only the title publishes TickerMode. Other native child classes pass through.
    const size_t cache = Find(im, kLabelCacheGet);
    const size_t factory = Find(im, kLabelShortcutFactory);
    // Anchor both pool encodings on the final load before the allocator.
    const auto drag_contract = [&](size_t pc) {
        return (AllocationTag(im, Call(im, pc + 4)) & 0xfff) == 0x51c &&
                Matches(im, Call(im, pc + 0x44) + 0x34c, kLabelDragChild);
    };
    const size_t direct = FindWhere(im, kLabelDragFactory, drag_contract);
    const size_t expanded = FindWhere(im, kLabelPoolX1, [&](size_t pc) {
        return kh::arm64::MatchWords(im, pc + 8, kLabelDragFactory + 1,
                                     sizeof(kLabelDragFactory) / sizeof(LabelWord) - 1) &&
               drag_contract(pc + 4);
    });
    const size_t drag_factory = Either(direct, expanded ? expanded + 4 : 0);
    const size_t drag_ctor = Call(im, drag_factory + 0x44);
    size_t factory_count = 0;
    if (drag_factory) for (size_t pc = drag_factory - 0x90; pc <= drag_factory + 0x48; pc += 4) {
        if ((Word(im, pc) & 0xffe00fffu) != 0xf84003a0u ||
                Word(im, pc+4) != 0xaa1d03efu || Word(im, pc+8) != 0xa8c179fdu ||
                Word(im, pc+12) != 0xd65f03c0u || Call(im, pc-4) != drag_ctor) continue;
        if (factory_count == 2) return Reject(why, "ambiguous drag factory returns");
        const int32_t slot = Field(Word(im, pc));
        if (factory_count && slot != p.factory_root) return Reject(why, "drag factory root mismatch");
        p.factory_root = slot; p.factory_post[factory_count] = pc;
        p.factory_expected[factory_count++] = Word(im, pc);
    }
    if (factory_count != 2 || p.factory_root >= 0 || p.factory_root < -256)
        return Reject(why, "missing cold icon factory roots");

    p.drag_tag = AllocationTag(im, Call(im, drag_factory + 4));
    if (!drag_factory || !drag_ctor || (p.drag_tag & 0xfff) != 0x51c ||
            !Matches(im, drag_ctor + 0x34c, kLabelDragChild))
        return Reject(why, "missing native draggable child contract");
    if (!cache || !factory) return Reject(why, "missing cached shortcut graph");
    p.shortcut_tag = AllocationTag(im, Call(im, factory + 0x18));
    p.shortcut_cid = p.shortcut_tag >> 12;
    const uint32_t shortcut_size = p.shortcut_tag & 0xfffu;
    if (!p.shortcut_cid || (shortcut_size != 0x31cu && shortcut_size != 0x41cu) || !Call(im, factory + 0x3c))
        return Reject(why, "missing shortcut allocator/constructor");
    for (size_t pc = cache + 0x100; pc < cache + 0x200; pc += 4) {
        if ((Word(im, pc) & 0xffe00fffu) != 0xf84003a1u ||
                Word(im, pc+4) != 0xb840b020u || Word(im, pc+8) != 0x8b1c8000u ||
                Word(im, pc+12) != 0xaa1d03efu || Word(im, pc+16) != 0xa8c179fdu ||
                Word(im, pc+20) != 0xd65f03c0u) continue;
        if (p.cache_post || !Call(im, pc-4))
            return Reject(why, "ambiguous cached shortcut return");
        p.cache_post = pc; p.cache_root = Field(Word(im, pc));
        memcpy(p.cache_expected, im.base + pc, sizeof(p.cache_expected));
    }
    if (!p.cache_post || p.cache_root >= 0 || p.cache_root < -256)
        return Reject(why, "missing cached shortcut root");

    // The UI item-change handler has two adjacent info calls before it consumes
    // the change set. Both discard their result. Reuse the first original call
    // PC for the resident title-cache refresh; no extra Dart frame is invented.
    const bool inline_lines = Matches(im, p.lines, kLabelLinesInline);
    const bool line_config_graph = inline_lines ?
        (Call(im, p.lines + 0x48) == Call(im, p.config + 0x48) &&
         Slot(Word(im, p.lines + 0x10)) == Slot(Word(im, p.config + 0x10)) &&
         Word(im, p.lines + 0x4c) == Word(im, p.config + 0x4c) &&
         Call(im, p.lines + 0x54) == p.value) : Call(im, p.lines + 12) == p.config;
    if (!line_config_graph || Call(im, p.config + 0x54) != p.value)
        return Reject(why, "label configuration graph changed");
    p.source_slot = Field(Word(im, p.builder + 0x24));
    // Each role must occur exactly once in this builder, before a new function.
    size_t line_call = 0, max_lines = 0, source_width = 0;
    for (size_t at = p.builder + 0x30; at < p.builder + 0x740; at += 4) {
        if (Matches(im, at, kLabelTextInit)) {
            if (p.allocation_call) return Reject(why, "ambiguous label allocation");
            p.allocation_call = at;
        }
        if (Call(im, at) == p.lines) { if (line_call) return Reject(why, "ambiguous line caller"); line_call = at; }
        if (Call(im, at) == p.config && (Word(im, at + 4) & 0xffe00fffu) == 0xfc400000u) {
            const uint32_t field = uint32_t(Field(Word(im, at + 4)));
            if (p.width_field && p.width_field != field) return Reject(why, "label width consumers differ");
            p.width_field = field;
        }
        if (Word(im, at) == 0x8b1c8000u && (Word(im, at - 4) & 0xffe00fffu) == 0xb8400020u &&
                (Word(im, at + 4) & 0xffe00fffu) == 0xf80003a0u &&
                (Word(im, at + 8) & 0xffe00fffu) == 0xb8400022u && Word(im, at + 12) == 0x8b1c8042u) {
            if (source_width) return Reject(why, "ambiguous source width");
            source_width = at; p.source_width_field = uint32_t(Field(Word(im, at + 8)));
        }
    }
    if (!p.allocation_call || !line_call || !p.width_field || !source_width || line_call >= p.allocation_call)
        return Reject(why, "label data flow changed");
    p.text_allocator = Call(im, p.allocation_call);
    const uint32_t text_tag = AllocationTag(im, p.text_allocator);
    p.text_cid = text_tag >> 12;
    if ((text_tag & 0xfff) != 0x51c) return Reject(why, "Text allocation ABI changed");
    p.text_slot = Field(Word(im, p.allocation_call + 4));
    p.widget_slot = Field(Word(im, p.allocation_call + 8));
    p.style_slot = Field(Word(im, p.allocation_call + 16));
    for (size_t at = p.allocation_call + 24; at < p.allocation_call + 0x60; at += 4) {
        // Dart may swap x1 and x4. Prove the whole maximum-lines chain together.
        const bool swapped = Word(im, at) == 0x93417c30u;
        if ((!swapped && Word(im, at) != 0x93417c90u) || Word(im, at + 4) != 0x1e620200u) continue;
        if (max_lines) return Reject(why, "ambiguous text line field");
        max_lines = at;
        p.lines_in_x1 = swapped;
        for (size_t before = at - 32; before + 4 < at; before += 4) {
            if (Word(im, before) != (swapped ? 0xd37ff881u : 0xd37ff824u) ||
                    Word(im, before + 4) != (swapped ? 0xb8037001u : 0xb8037004u) ||
                    (Word(im, before - 4) & 0xffe00fffu) != (swapped ? 0xf84003a4u : 0xf84003a1u)) continue;
            if (p.lines_slot) return Reject(why, "ambiguous maximum-lines producer");
            p.lines_slot = Field(Word(im, before - 4));
        }
    }
    if (!max_lines || !p.lines_slot || (p.lines_in_x1 && Word(im, max_lines-8) != 0xd37ff881u) ||
            Field(Word(im, line_call + 4)) != p.lines_slot ||
            (Word(im, line_call + 4) & 0xffe00fffu) != 0xf80003a0u)
        return Reject(why, "line result is not the Text maximum");
    for (size_t at = p.allocation_call + 20; at < max_lines; at += 4) {
        const uint32_t w = Word(im, at);
        if (p.lines_in_x1 && at >= max_lines - 12) continue;
        const bool stack_load = (w & 0xffe00fffu) == 0xf84003a1u;
        const bool pool_add = (w & 0xffc003ffu) == 0x91400361u;
        const bool pool_load = (w & 0xffc003ffu) == 0xf9400361u || (w & 0xffc003ffu) == 0xf9400021u;
        const bool field_store = (w & 0xffe00fffu) == 0xb8000001u &&
                (Field(w) == 0x17 || Field(w) == 0x1b || Field(w) == 0x2b ||
                 Field(w) == 0x33 || Field(w) == 0x47);
        if (!stack_load && !pool_add && !pool_load && !field_store && w != 0xb8013003u &&
                w != 0xd37ff824u && w != 0xb8037004u) return Reject(why, "unknown Text initialization effect");
    }
    // The native constructor call is uniquely paired with its allocator.
    if (!p.marquee_wrapper_build) {
        for (size_t i = 0; i < im.range_count; ++i) {
            const auto& r = im.ranges[i]; if (!r.executable) continue;
            for (size_t at = r.begin + 28; at + 4 <= r.end; at += 4) {
                if (Call(im, at) != p.marquee_constructor) continue;
                if (p.marquee_allocator || Word(im, at - 24) != 0xaa0003e1u ||
                        (Word(im, at - 20) & 0xffe00fffu) != 0xf84003a2u ||
                        (Word(im, at - 16) & 0xffe00fffu) != 0xf84003a3u ||
                        (Word(im, at - 12) & 0xffe00fffu) != 0xf84003a5u ||
                        (Word(im, at - 8) & 0xffe00fffu) != 0xf84003a6u ||
                        (Word(im, at - 4) & 0xffe00fffu) != 0xf80003a0u)
                    return Reject(why, "marquee allocation/constructor graph changed");
                p.marquee_allocator = Call(im, at - 28);
            }
        }
        p.marquee_tag = AllocationTag(im, p.marquee_allocator);
        const uint32_t checked_cid = (Word(im, type + 0x30) >> 5) & 65535;
        if (!type || (p.marquee_tag & 0xfff) != 0x71c || p.marquee_tag >> 12 != checked_cid)
            return Reject(why, "marquee class contract changed");
    }
    p.size_cid = AllocationTag(im, Call(im, p.measure + 0x16c)) >> 12;
    if (!p.size_cid || p.size_cid == p.text_cid || p.size_cid == p.marquee_tag >> 12 ||
            p.text_cid == p.marquee_tag >> 12)
        return Reject(why, "marquee/Size class contract changed");
    // This exact native measurement constructor supplies TextDirection.ltr.
    p.ltr_slot = Slot(Word(im, p.measure + 0x114));
    p.lines_tail = p.lines + (inline_lines ? 0x8c : 0x44);
    const uint32_t tail[] = {0xaa0103e0u, 0xaa1d03efu, 0xa8c179fdu, 0xd65f03c0u};
    memcpy(p.lines_expected, tail, 16);
    for (size_t i = 0; i < 4; ++i) {
        p.post_expected[i] = Word(im, p.allocation_call + 4 + 4*i);
        if (Word(im, p.lines_tail + 4*i) != tail[i]) return Reject(why, "line epilogue ABI changed");
    }
    const int32_t frame = int32_t((Word(im, p.builder + 8) >> 10) & 4095);
    const int32_t slots[] = {p.source_slot, p.text_slot, p.style_slot, p.widget_slot, p.lines_slot};
    for (size_t i = 0; i < 5; ++i) {
        if (slots[i] >= 0 || slots[i] < -frame || (slots[i] & 7)) return Reject(why, "invalid label stack slot");
        for (size_t j = 0; j < i; ++j) if (slots[i] == slots[j]) return Reject(why, "aliased label roots");
    }
    const size_t patch_starts[] = {p.cell_call, p.factory_post[0], p.factory_post[1],
            p.cache_post, p.allocation_call + 4, p.lines_tail};
    if (!p.grid_slot || (p.config_rx_field != 0x2b && p.config_rx_field != 0x2f) ||
            p.rx_value_field != 0x13 ||
            !p.ltr_slot || p.width_field != 0x2b || !p.source_width_field ||
            !NoInteriorBranches(im, patch_starts, sizeof(patch_starts) / sizeof(*patch_starts)))
        return Reject(why, "unsupported label fields/patch ingress");
    // Optional group: never substitute for the inherited label proof on older images.
    // Only branch between the two native arms. Keep all controller reads and authored layers.
    size_t title = 0;
    for (size_t at = p.builder + 0x80; at < line_call; at += 4) {
        const size_t target = Call(im, at);
        if (!target || !Matches(im, target, kTitleColor)) continue;
        if (title) { title = 0; break; }
        title = target;
    }
    // Both uses of the expanded theme field must load through the same index.
    const auto theme_load = [&](size_t at) {
        return (Word(im, at) & 0xffe0001fu) == 0xd2800011u &&
               Word(im, at + 4) == 0xb8716801u && Word(im, at + 8) == 0x8b1c8021u;
    };
    const bool wide_theme = theme_load(p.builder + 0x44);
    if (wide_theme && (!theme_load(p.builder + 0x68c) ||
                       Word(im, p.builder + 0x44) != Word(im, p.builder + 0x68c)))
        return Reject(why, "inconsistent shortcut theme reads");
    const uint32_t title_field = title ? Word(im, title + 0x44) : 0u;
    if (title && (wide_theme ? title_field == 0xb849f022u : title_field == 0xb8483022u)) {
        const auto adaptive = Find(im, kAdaptiveMask);
        const auto big = FindWhere(im, kBigStyle, [&](size_t start) {
            const uint32_t d1 = Word(im, start + 0x60);
            const uint32_t d2 = Word(im, start + 0xb4);
            const uint32_t l1 = Word(im, start + 0x114);
            const uint32_t l2 = Word(im, start + 0x118);
            const bool order_a = d1 == 0x910082c7u && d2 == 0xaa1603e0u &&
                    l1 == 0xf85f83b0u && l2 == 0xf85f03beu;
            const bool order_b = d1 == 0xaa1603e7u && d2 == 0x910082c0u &&
                    l1 == 0xf85f03b0u && l2 == 0xf85f83beu;
            return order_a || order_b;
        });
        const auto clip = big ? Call(im, big + 0xc4) : 0;
        if (adaptive && big && clip && Matches(im, clip, kBigClip) &&
                Call(im, adaptive + 0x3c) && Call(im, big + 0x134)) {
            p.title_color_gate = title + 0x4c;
            p.adaptive_mask_gate = adaptive + 0x34;
            p.big_clip_gate = big + 0xbc;

            // The closure chooses +0xb first, opposite to ShortcutIconWidget.
            // Both paths must use the same theme controller, fallback colors, Rx
            // getter, shadow predicate and native shadow builder. No Dart calls
            // or Dart object allocations are introduced by the optional gates.
            size_t app_gate = 0, need = 0, build = 0;
            const size_t gate_limit = p.builder + 0x380;
            for (size_t at = line_call; at < gate_limit; at += 4) {
                if (!Matches(im, at, kAppShadowGate)) continue;
                const size_t cand_need = Call(im, at + 8);
                const size_t join = at + 0x10c;
                const size_t cand_build = Call(im, join + 0x10);
                if (!cand_need || !cand_build || !Matches(im, cand_need, kNormalShadow) ||
                        !Matches(im, join, kAppShadowJoin)) continue;
                if (app_gate) { app_gate = 0; break; }
                app_gate = at; need = cand_need; build = cand_build;
            }
            if (app_gate) {
                const size_t folder = FindWhere(im, kFolderTextClosure, [&](size_t start) {
                    // The adjacent text closure reads the same expanded field.
                    if (wide_theme) {
                        if (start < 0xf4) return false;
                        const size_t sibling = start - 0xf4;
                        if (Word(im, sibling) != 0xa9bf79fd || Word(im, sibling + 4) != 0xaa0f03fd ||
                            !Call(im, sibling + 0x30) || !theme_load(sibling + 0x34) ||
                            Word(im, sibling + 0x34) != Word(im, p.builder + 0x44)) return false;
                    }
                    const size_t gate = start + 0x68;
                    return Matches(im, gate - 8, kFolderThemeChoice) &&
                        Call(im, gate - 4) == p.value &&
                        Call(im, gate + 0x20) == Call(im, title + 0x3c) &&
                        Call(im, gate + 0x68) == Call(im, title + 0x3c) &&
                        Word(im, gate + 0x3c) == Word(im, title + 0x9c) &&
                        Word(im, gate + 0x40) == Word(im, title + 0xa0) &&
                        Word(im, gate + 0x84) == Word(im, title + 0x68) &&
                        Word(im, gate + 0x88) == Word(im, title + 0x6c) &&
                        Matches(im, gate + 0x238, kFolderShadowGate) &&
                        Call(im, gate + 0x244) == need &&
                        Matches(im, gate + 0x2e4, kFolderShadowJoin) &&
                        Call(im, gate + 0x2f0) == build;
                });
                if (folder) {
                    p.folder_color_gate = folder + 0x68;
                    p.app_shadow_gate = app_gate + 0xc;
                    p.folder_shadow_gate = p.folder_color_gate + 0x248;
                }
            }
        }
    }
    p.after_text_init = max_lines;
    for (size_t at = p.builder + 0x300; at < p.builder + 0x600; at += 4) {
        const size_t target = Call(im, at);
        if (!target || !((!wide_theme && Matches(im, target, kLabelPrefix)) ||
                ((wide_theme ? Word(im, target + 24) == 0xb848f001u &&
                               Matches(im, target + 0x30, kLabelPrefixDispatch)
                             : Word(im, target + 24) == 0xb8473001u) &&
                 kh::arm64::MatchWords(im, target, kLabelPrefix, 6) &&
                 kh::arm64::MatchWords(im, target + 28, kLabelPrefix + 7,
                                       sizeof(kLabelPrefix) / sizeof(LabelWord) - 7)))) continue;
        if (p.prefix_helper || (Word(im, at - 4) & 0xffe00fffu) != 0xf84003a1u ||
                Word(im, at + 0x54) != 0xb8407001u)
            return Reject(why, "prefix title-width contract changed");
        p.prefix_helper = target;
        p.prefix_widget_slot = Field(Word(im, at - 4));
    }
    if (!p.prefix_helper || p.prefix_widget_slot != Field(Word(im, p.builder + 0x18)) ||
            p.prefix_widget_slot >= 0 || p.prefix_widget_slot < -frame ||
            (p.prefix_widget_slot & 7)) return Reject(why, "missing title prefix helper");
    if (p.marquee_wrapper_build) {
        *out = p;
        return true;
    }
    const size_t marquee_build = Find(im, kLabelMarqueeBuild);
    p.fade_wrap = Find(im, kLabelFadeWrap);
    if (!marquee_build || !p.fade_wrap) return Reject(why, "ambiguous marquee fade graph");
    for (size_t at = marquee_build; at < marquee_build + 4 * (sizeof(kLabelMarqueeBuild) / sizeof(kLabelMarqueeBuild[0])); at += 4) {
        if (Call(im, at) != p.fade_wrap) continue;
        if (p.fade_call || Word(im, at + 4) != 0xaa1d03efu ||
                Word(im, at + 8) != 0xa8c179fdu || Word(im, at + 12) != 0xd65f03c0u)
            return Reject(why, "fade return contract changed");
        p.fade_call = at;
    }
    // The authenticated constructor initializes both native fade fractions.
    const uint32_t start = Word(im, p.marquee_constructor + 0xc4);
    const uint32_t end = Word(im, p.marquee_constructor + 0xc8);
    if ((start & 0xffe00fffu) != 0xf80000dfu || (end & 0xffe00fffu) != 0xf80000dfu)
        return Reject(why, "native fade fractions changed");
    p.fade_start_field = uint32_t(Field(start)); p.fade_end_field = uint32_t(Field(end));
    if (!p.fade_call || p.fade_start_field != 0x43 || p.fade_end_field != p.fade_start_field + 8)
        return Reject(why, "native fade field ABI changed");
    *out = p;
    return true;
}
