// SPDX-License-Identifier: Apache-2.0
// Runs every KeiHome production ARM64 structural resolver (Dart libapp.so,
// Rust libapp_launcher.so, and Rust librust_maml_sdk.so) against mapped disk
// ELF images and prints deterministic key=value fingerprints to stdout plus
// per-resolver wall timings to stderr.
//
// Refactors of scan indexing or first-instruction pre-filtering must reproduce
// every published offset, slot, tag, and expected instruction word verbatim.
//
// Usage:
//   native_resolver_fingerprint_test [--dart libapp.so] [--launcher libapp_launcher.so]
//                                    [--maml librust_maml_sdk.so]

#include "arm64_dart_entry_index.h"
#include "carousel_idle.h"
#include "maml_ticker_idle.h"
#include "dock_glass_profile.h"
#include "dock_glass_refresh.h"
#include "drawer_background.h"
#include "icon_dimming_profile.h"
#include "icon_highlight_profile.h"
#include "launcher_glass_material_profile.h"
#include "launcher_label_profile.h"
#include "maml_hd_scale.h"
#include "maml_icon_update.h"
#include "maml_zip_release_profile.h"
#include "maml_zip_share_profile.h"
#include "monet_image_recovery.h"
#include "monet_tint_profile.h"
#include "monochrome_gate_resolver.h"
#include "pad_dock.h"
#include "pad_recents.h"
#include "recents_white_backing_profile.h"
#include "search_capsule.h"
#include "selection_profile.h"
#include "small_folder_material.h"
#include "small_folder_scale.h"
#include "top_task_guard.h"
#include "transition_blur.h"
#include "wallpaper_reconnect_profile.h"

#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include <chrono>
#include <fstream>
#include <iterator>
#include <string>
#include <type_traits>
#include <vector>

namespace {

struct MappedElf {
    std::vector<uint8_t> bytes;
    std::vector<IconHighlightRange> rel_ranges;
    std::vector<MonetTintImageRange> abs_tint_ranges;
    std::vector<MonetSelectionImageRange> abs_sel_ranges;
    std::vector<MonochromeGateExecutableRange> exec_ranges;
    uintptr_t snapshot_instructions = 0u;
    uintptr_t snapshot_build_id = 0u;

    IconHighlightImage View() const {
        return {bytes.data(), bytes.size(), rel_ranges.data(), rel_ranges.size()};
    }
};

uint16_t ReadU16(const std::vector<uint8_t>& raw, size_t at) {
    uint16_t v = 0u;
    memcpy(&v, raw.data() + at, sizeof(v));
    return v;
}

uint64_t ReadU64(const std::vector<uint8_t>& raw, size_t at) {
    uint64_t v = 0u;
    memcpy(&v, raw.data() + at, sizeof(v));
    return v;
}

bool LoadMappedElf(const char* path, MappedElf* out) {
    std::ifstream file(path, std::ios::binary);
    if (!file.good()) return false;
    std::vector<uint8_t> raw((std::istreambuf_iterator<char>(file)), {});
    if (raw.size() < 64u || memcmp(raw.data(), "\x7f""ELF\x02\x01\x01", 7u) != 0) {
        return false;
    }

    struct Phdr {
        uint32_t type, flags;
        uint64_t offset, vaddr, paddr, filesz, memsz, align;
    };
    struct Shdr {
        uint32_t name, type;
        uint64_t flags, addr, offset, size;
        uint32_t link, info;
        uint64_t addralign, entsize;
    };
    struct Sym {
        uint32_t name;
        uint8_t info, other;
        uint16_t shndx;
        uint64_t value, size;
    };
    static_assert(sizeof(Phdr) == 56u);
    static_assert(sizeof(Shdr) == 64u);
    static_assert(sizeof(Sym) == 24u);

    const uint64_t phoff = ReadU64(raw, 32u);
    const uint64_t shoff = ReadU64(raw, 40u);
    const uint16_t phentsize = ReadU16(raw, 54u);
    const uint16_t phnum = ReadU16(raw, 56u);
    const uint16_t shentsize = ReadU16(raw, 58u);
    const uint16_t shnum = ReadU16(raw, 60u);
    if (phentsize != sizeof(Phdr) || phoff + uint64_t{phnum} * sizeof(Phdr) > raw.size()) {
        return false;
    }

    std::vector<Phdr> loads;
    size_t span = 0u;
    for (uint16_t i = 0u; i < phnum; ++i) {
        Phdr p{};
        memcpy(&p, raw.data() + phoff + uint64_t{i} * sizeof(Phdr), sizeof(Phdr));
        if (p.type != 1u || (p.flags & 4u) == 0u || p.memsz == 0u) continue;
        if (p.offset + p.filesz > raw.size() || p.filesz > p.memsz) return false;
        const size_t end = static_cast<size_t>(p.vaddr + p.memsz);
        if (end > span) span = end;
        loads.push_back(p);
    }
    if (span == 0u) return false;

    out->bytes.assign(span, 0u);
    const uintptr_t base = reinterpret_cast<uintptr_t>(out->bytes.data());
    for (const auto& p : loads) {
        memcpy(out->bytes.data() + p.vaddr, raw.data() + p.offset, static_cast<size_t>(p.filesz));
        const bool exec = (p.flags & 1u) != 0u;
        const size_t begin = static_cast<size_t>(p.vaddr);
        const size_t end = static_cast<size_t>(p.vaddr + p.memsz);
        out->rel_ranges.push_back({begin, end, exec});
        out->abs_tint_ranges.push_back({base + begin, end - begin, exec});
        out->abs_sel_ranges.push_back({base + begin, end - begin, exec});
        if (exec) out->exec_ranges.push_back({begin, end});
    }

    if (shentsize == sizeof(Shdr) && shoff + uint64_t{shnum} * sizeof(Shdr) <= raw.size()) {
        for (uint16_t i = 0u; i < shnum; ++i) {
            Shdr s{};
            memcpy(&s, raw.data() + shoff + uint64_t{i} * sizeof(Shdr), sizeof(Shdr));
            if (s.type != 11u /* SHT_DYNSYM */ || s.link >= shnum) continue;
            Shdr str{};
            memcpy(&str, raw.data() + shoff + uint64_t{s.link} * sizeof(Shdr), sizeof(Shdr));
            if (s.offset + s.size > raw.size() || str.offset + str.size > raw.size()) continue;
            for (uint64_t off = 0u; off + sizeof(Sym) <= s.size; off += sizeof(Sym)) {
                Sym sym{};
                memcpy(&sym, raw.data() + s.offset + off, sizeof(Sym));
                if (sym.name >= str.size) continue;
                const char* name = reinterpret_cast<const char*>(raw.data() + str.offset + sym.name);
                if (strcmp(name, "_kDartIsolateSnapshotInstructions") == 0) {
                    out->snapshot_instructions = static_cast<uintptr_t>(sym.value);
                } else if (strcmp(name, "_kDartSnapshotBuildId") == 0) {
                    out->snapshot_build_id = static_cast<uintptr_t>(sym.value);
                }
            }
        }
    }
    return true;
}

uint64_t Fnv1a(const void* data, size_t size, uint64_t h = 14695981039346656037ull) {
    const auto* bytes = static_cast<const uint8_t*>(data);
    for (size_t i = 0u; i < size; ++i) {
        h ^= bytes[i];
        h *= 1099511628211ull;
    }
    return h;
}

// Feed scalar values only, excluding ABI padding.
struct FieldHasher {
    uint64_t hash = 14695981039346656037ull;

    template <typename T>
    std::enable_if_t<std::is_integral_v<T>> Add(T value) {
        hash = Fnv1a(&value, sizeof(value), hash);
    }

    template <typename T, size_t N>
    void Add(const T (&values)[N]) {
        for (const auto& value : values) Add(value);
    }

    template <typename... T>
    void Fields(const T&... values) {
        (Add(values), ...);
    }

    void Add(const SmallFolderMaterial& s) {
        Fields(s.build, s.background, s.defaultIconLoad, s.folderField);
    }

    void Add(const LauncherLabelProfile& s) {
        Fields(s.lines_in_x1, s.folder_color_gate, s.app_shadow_gate, s.folder_shadow_gate,
               s.title_color_gate, s.adaptive_mask_gate, s.big_clip_gate, s.builder, s.lines, s.config,
               s.value, s.measure, s.marquee_constructor, s.marquee_wrapper_build,
               s.marquee_wrapper_init, s.marquee_wrapper_type, s.allocation_call, s.text_allocator,
               s.marquee_allocator, s.lines_tail, s.after_text_init, s.change_event, s.refresh_call,
               s.refresh_logger, s.font_refresh, s.cell_call, s.cell_visibility, s.prefix_helper,
               s.editing, s.editing_slot, s.cache_post, s.factory_post, s.factory_expected,
               s.factory_root, s.cache_root, s.shortcut_cid, s.shortcut_tag, s.drag_tag,
               s.cache_expected, s.fade_call, s.fade_wrap, s.fade_start_field, s.fade_end_field,
               s.prefix_widget_slot, s.ticker_tag, s.cell_controller_field, s.cell_screen_field,
               s.cell_post_expected, s.cell_root_slot, s.cell_replay, s.text_cid, s.size_cid,
               s.marquee_tag, s.grid_slot, s.config_rx_field, s.rx_value_field, s.width_field,
               s.source_width_field, s.ltr_slot, s.source_slot, s.text_slot, s.style_slot,
               s.widget_slot, s.lines_slot, s.post_expected, s.lines_expected);
    }

    void Add(const DockGlassRefreshProfile& s) {
        Fields(s.second_event_call, s.second_event_target, s.second_event_expected, s.getter_value_call,
               s.getter_value_expected, s.refresh, s.stream_add, s.rx_subject_field, s.observer_slot);
    }

    void Add(const LauncherGlassMaterialStackMap& s) {
        Fields(s.payload, s.bitmap, s.spillBits, s.otherBits);
    }

    void Add(const LauncherGlassMaterialProfile& s) {
        Fields(s.build, s.closure, s.valueCall, s.valueOriginal, s.valueReturnPc, s.branch,
               s.branchWord, s.resultRegister, s.boolBit, s.reserved, s.darkTarget, s.lightTarget,
               s.sharedBranch, s.sharedBranchWord, s.sharedLightTarget, s.nativeJoin, s.controllerSlot,
               s.controllerSourceCount, s.wallpaperRxField, s.darkCacheField, s.lightCacheField,
               s.capturedStateField, s.rxSubjectField, s.rxValueField, s.observerSlot, s.refreshEntry,
               s.subjectListenersField, s.subjectBusyField, s.subjectListenerLengthField,
               s.subjectCloseEntry, s.subjectNotifyDataEntry, s.subjectNotifyDoneEntry,
               s.wallpaperSetter, s.nativeTrueOffset, s.nativeFalseOffset, s.returnPc, s.replayWord,
               s.eventFrameBytes, s.resume, s.firstLoggerCall, s.secondLoggerCall, s.event,
               s.instructionsTable, s.branchMap, s.eventMap, s.refreshValueMap, s.refreshAddMap, s.rx);
    }

    void Add(const LauncherGlassMaterialChooseSite& s) {
        Fields(s.kind, s.word, s.branch, s.darkTarget, s.lightTarget, s.resultRegister, s.boolBit,
               s.reserved, s.trueTokenSlot, s.falseTokenSlot, s.valueCall, s.valueOriginal,
               s.nativeJoin, s.source, s.widgetAllocator, s.lightSchemeTarget, s.darkSchemeTarget,
               s.darkConfigFactory, s.lightConfigFactory);
    }

    void Add(const LauncherGlassMaterialChooseSites& s) {
        Fields(s.count, s.admittedMask, s.ambiguousMask, s.reserved, s.sites);
    }

    void Add(const LauncherGlassMaterialFolderRefreshProfile& s) {
        Fields(s.initState, s.buildChild, s.stateBuild, s.onChanged, s.observerCallback,
               s.rebuildCallback, s.stateSetState, s.closureAllocator, s.controllerSlot, s.rxField,
               s.subjectField, s.valueField, s.observerSlot, s.subjectListenersField,
               s.subjectBusyField, s.subjectListenerLengthField, s.refresh, s.refreshRet,
               s.refreshRetWord, s.refreshValueReturn, s.refreshAddReturn, s.refreshSubjectFrameOffset,
               s.refreshRetSubjectDartSpOffset, s.refreshFrameBytes, s.refreshSubjectLiveAcrossAdd,
               s.onChangedStateFrameOffset, s.onChangedFrameBytes, s.equalityBranch, s.equalityWord,
               s.equalityFallthrough, s.equalityTaken, s.onChangedRet, s.onChangedRetWord,
               s.stateModeField, s.stateChildField, s.contextStateField, s.contextValueField,
               s.observerDescriptorSlot, s.rebuildDescriptorSlot, s.functionEntryField,
               s.closureEntryField, s.smiShift, s.smiValueBits, s.boxedIntValueField, s.nativeModeMin,
               s.nativeModeMax, s.x0DeadOnBothSuccessors, s.requiresRuntimeCallbackEntryCheck);
    }

    void Add(const DockGlassProfile& s) {
        Fields(s.labels, s.unlock_search, s.unlock_create, s.unlock_location, s.unlock_center,
               s.unlock_tag, s.unlock_zero_pp, s.unlock_debug_pp, s.phone, s.gate, s.skip,
               s.background_call, s.background, s.outer_call, s.outer_logger, s.bottom_margin_return,
               s.mode, s.mode_returns, s.mode_post, s.mode_stackmap, s.stack_paint, s.push_clip_rect,
               s.stack_create, s.stack_constructor, s.stack_clip_load, s.theme_precedes_glass,
               s.parent_clip_store, s.mode_post_expected, s.ink_metrics_field, s.ink_width_field,
               s.ink_top_field, s.cell_height_field, s.no_word_rx_field, s.no_word_suppress_rx_field,
               s.gate_expected, s.background_expected, s.outer_expected, s.mode_slot, s.material_tags,
               s.material_config_pp, s.stack_tag, s.positioned_tag, s.sized_box_tag,
               s.ignore_pointer_tag, s.background_tag, s.double_tag, s.alignment_pp, s.fit_pp,
               s.clip_pp, s.native_clip_pp, s.device_slot, s.corner_field, s.device_layout_field,
               s.launcher_mode_slot, s.launcher_mode_rx, s.elderly_pp, s.curve_getter,
               s.recents_adaptive_clip, s.recents_radius_tag, s.recents_border_radius_tag,
               s.recents_superellipse_tag, s.recents_rrect_tag, s.recents_clip_pp,
               s.recents_default_radius_bits, s.recents_stacked_min_radius_bits,
               s.recents_enabled_for_radius, s.recents_enabled_for, s.recents_eligibility,
               s.recents_superellipse_create, s.recents_rrect_create, s.recents_stacked_radius,
               s.recents_superellipse_constructor, s.recents_rrect_constructor, s.recents_radius_caller,
               s.recents_task_radius, s.recents_task_radius_returns, s.recents_flight_radius,
               s.recents_flight_radius_expected, s.recents_flight_radius_slot, s.recents_radius_alloc,
               s.recents_border_radius_alloc, s.recents_superellipse_alloc, s.recents_rrect_alloc,
               s.recents_dispatch_start, s.recents_dispatch_end, s.glass_build, s.glass_scope_store,
               s.glass_child_scope_store, s.glass_clip_alloc_call, s.glass_scope_resume,
               s.glass_child_scope_resume, s.glass_clip_alloc_resume, s.glass_visual_resume,
               s.glass_visual_stackmap, s.glass_scope_expected, s.glass_child_scope_expected,
               s.glass_clip_alloc_expected, s.glass_scope_root_slot, s.glass_radius_slot,
               s.glass_child_root_slot, s.value_key_tag, s.value_key_alloc, s.value_key_caller,
               s.value_key_equals, s.glass_scope_stackmap, s.glass_child_stackmap, s.folder_snapshot,
               s.folder_snapshot_workspace, s.folder_snapshot_hotseat, s.folder_snapshot_clear,
               s.folder_snapshot_expected);
    }

    void Add(const IconDimmingProfile& s) {
        Fields(s.color_tag, s.filter_tag, s.widget_tag, s.color_space_pp, s.blend_mode_pp,
               s.shortcut_branch_at, s.shortcut_disabled_resume, s.shortcut_store_resume,
               s.shortcut_return_resume, s.shortcut_branch_expected, s.shortcut_this_slot,
               s.shortcut_icon_field, s.big_return_at, s.big_return_expected, s.folder_load_at,
               s.folder_load_expected, s.folder_widget_slot, s.icon_id_pp, s.refresh_loop1_at,
               s.refresh_loop1_body, s.refresh_loop1_notify, s.refresh_loop1_exit, s.refresh_loop2_at,
               s.refresh_loop2_body, s.refresh_loop2_notify, s.refresh_loop2_exit,
               s.refresh_loop_expected, s.label_color_store, s.badge_text_store,
               s.badge_background_store, s.pair_return_at, s.stacked_return_at, s.asset_return_at,
               s.refresh_loop_back_at, s.refresh_phase1_done_at, s.active_tags_ft);
    }

    void Add(const PadDockFloatingSites& s) {
        Fields(s.addon_init, s.addon_init_proceed, s.addon_init_word, s.create_window, s.safe_area,
               s.skip_pre_start, s.skip_pre_start_check, s.skip_pre_start_word, s.start_app_mode,
               s.start_app_mode_defer, s.start_app_mode_word, s.dock_exists, s.has_floating,
               s.has_floating_fallback, s.has_floating_word, s.track_anim, s.qs_horiz,
               s.qs_horiz_proceed, s.qs_horiz_word, s.qs_set, s.qs_set_skip, s.qs_set_word, s.non_gest,
               s.non_gest_skip, s.non_gest_word, s.vel_enabled, s.vel_enabled_skip, s.vel_enabled_word,
               s.dock_gest, s.apply_density_ret, s.tap_down, s.start_gest, s.dc_slot_word,
               s.hr_field_word, s.rx_val_word, s.rot_field_word, s.tracker_field_word,
               s.dims_field_word, s.gmsm_slot_word, s.gmsm_field_word,
               s.create_win_hidden, s.close_win_hidden, s.set_alpha_hidden, s.set_alpha_word,
               s.draw_frame_hidden, s.draw_frame_composite, s.draw_frame_skip, s.draw_frame_word,
               s.lmc_slot_word, s.laptop_field_word, s.draw_fv_field_word);
    }

    void Add(const PadDockSites& s) {
        Fields(s.ctrl_to, s.compute_show, s.show_normal, s.dispatch_tbnz, s.dispatch_phone,
               s.dispatch_word, s.hs_is_pad, s.dc_is_pad, s.is_pad_hotseat, s.large_dock_item,
               s.item_spacing, s.recommend_max, s.check_tasks_changed, s.check_tasks_word,
               s.show_search, s.show_xiaoai, s.mount_closing, s.mount_normal, s.handle_down,
               s.handle_down_skip, s.handle_down_word, s.hit_test, s.hit_test_skip, s.hit_test_word,
               s.build_tag, s.start_app, s.start_app_word, s.start_app_pre, s.start_app_pre_word,
               s.cell_width_fold, s.cell_width_pad, s.cancel_uninstall, s.calc_pre, s.calc_widen,
               s.calc_height, s.calc_hpad, s.calc_scaled_icon, s.handle_pan_down,
               s.handle_pan_down_skip, s.handle_pan_down_word, s.ovl_hs_type, s.ovl_hs_skip,
               s.ovl_hs_skip_target, s.ovl_hs_skip_word, s.margin_bottom, s.pair_in_dock, s.floating);
    }

    void Add(const PadDockRecentMaxSites& s) {
        Fields(s.recommend_max, s.check_tasks_changed, s.check_tasks_word);
    }

    void Add(const PadRecentsBranchSite& s) {
        Fields(s.site, s.target, s.word, s.force_take, s.force_take_when_off);
    }

    void Add(const PadRecentsStoreSite& s) {
        Fields(s.site, s.word);
    }

    void Add(const PadRecentsSites& s) {
        Fields(s.screen_aware, s.layout_config_ret, s.refresh_layout_type, s.sync_recents_start,
               s.sync_refresh_recents, s.sync_cancel_fallback, s.mem_info_coords, s.mem_info_side,
               s.pad_ovl_vis, s.fold_clear_gate, s.fold_clear_coords, s.recents_dock_hide,
               s.rc_rot_offset, s.rc_static_ldr, s.rh_static_ldr, s.rh_sentinel_ldr, s.branch_count,
               s.store_count);
        for (size_t i = 0; i < s.branch_count; ++i) Add(s.branches[i]);
        for (size_t i = 0; i < s.store_count; ++i) Add(s.stores[i]);
    }

    void Add(const SmallFolderScaleSites& s) {
        Fields(s.cal_item_bl, s.strategy_target, s.orig_word);
    }

    void Add(const DrawerBackgroundSites& s) {
        Fields(s.high_level_tbz, s.color_mode_beq, s.blur_radius_mul);
    }

    void Add(const MamlHdScaleSites& s) {
        Fields(s.root_ret_scaled, s.root_ret_full, s.quiet_mov);
    }

    void Add(const TopTaskGuardProfile& s) {
        Fields(s.overwrite_site, s.unlock_drop_target, s.expected_word);
    }
};

template <typename T>
uint64_t Fingerprint(const T& value) {
    FieldHasher fields;
    fields.Add(value);
    return fields.hash;
}

double ElapsedMs(std::chrono::steady_clock::time_point start) {
    return std::chrono::duration<double, std::milli>(
            std::chrono::steady_clock::now() - start).count();
}

uintptr_t Rel(uintptr_t base, uintptr_t addr) {
    return addr >= base ? addr - base : addr;
}

uintptr_t RelPtr(uintptr_t base, const void* ptr) {
    if (!ptr) return 0u;
    const uintptr_t addr = reinterpret_cast<uintptr_t>(ptr);
    return addr >= base ? addr - base : addr;
}

void PrintHex(const char* key, uint64_t v) {
    printf("%s=0x%llx\n", key, static_cast<unsigned long long>(v));
}

void PrintTiming(const char* name, double ms) {
    fprintf(stderr, "timing.%s=%.3f\n", name, ms);
}

bool g_dump_patches = false;

void EmitPatch(const char* lib, const char* name, uint64_t rva, size_t size) {
    if (!g_dump_patches || rva == 0u || size == 0u) return;
    printf("patch.%s.%s=0x%llx:%zu\n", lib, name, static_cast<unsigned long long>(rva), size);
}

void RunDart(const char* path) {
    MappedElf elf;
    if (!LoadMappedElf(path, &elf)) {
        printf("dart.map=failed\n");
        return;
    }
    const IconHighlightImage view = elf.View();
    const uintptr_t base = reinterpret_cast<uintptr_t>(view.base);
    double total_ms = 0.0;

    auto t = std::chrono::steady_clock::now();
    const Arm64DartEntryIndex index(view);
    double dt = ElapsedMs(t);
    total_ms += dt;
    PrintTiming("dart_index", dt);

    // 1. SmallFolderMaterial
    t = std::chrono::steady_clock::now();
    SmallFolderMaterial folder{};
    const bool folder_ok = ResolveSmallFolderMaterial(index, &folder);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("small_folder", dt);
    printf("dart.small_folder.ok=%d\n", folder_ok ? 1 : 0);
    PrintHex("dart.small_folder.hash", Fingerprint(folder));
    if (folder_ok) {
        EmitPatch("dart", "small_folder.build", folder.build, 4u);
        EmitPatch("dart", "small_folder.background", folder.background, 4u);
    }

    // 2. TransitionBlur
    t = std::chrono::steady_clock::now();
    const TransitionBlurSites blur = ResolveTransitionBlur(index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("transition_blur", dt);
    PrintHex("dart.transition_blur.folder", blur.folder);
    PrintHex("dart.transition_blur.drawer", blur.drawer);
    PrintHex("dart.transition_blur.drawer_idle", blur.drawerIdle);
    EmitPatch("dart", "transition_blur.folder", blur.folder, 4u);
    EmitPatch("dart", "transition_blur.drawer", blur.drawer, 4u);
    EmitPatch("dart", "transition_blur.drawer_idle", blur.drawerIdle, 4u);

    // 3. CarouselIdle
    t = std::chrono::steady_clock::now();
    const CarouselIdleSites carousel = ResolveCarouselIdle(index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("carousel_idle", dt);
    printf("dart.carousel_idle.ok=%d\n", static_cast<bool>(carousel) ? 1 : 0);
    PrintHex("dart.carousel_idle.prepare", carousel.prepare);
    PrintHex("dart.carousel_idle.eager", carousel.eager);
    PrintHex("dart.carousel_idle.visible", carousel.visible);
    PrintHex("dart.carousel_idle.drag", carousel.drag);
    printf("dart.carousel_idle.host=%d\n", static_cast<int>(carousel.host));
    if (static_cast<bool>(carousel)) {
        EmitPatch("dart", "carousel_idle.prepare", carousel.prepare, 4u);
        EmitPatch("dart", "carousel_idle.eager", carousel.eager, 4u);
        EmitPatch("dart", "carousel_idle.visible", carousel.visible, 4u);
        EmitPatch("dart", "carousel_idle.drag", carousel.drag, 4u);
    }

    t = std::chrono::steady_clock::now();
    const auto ticker = ResolveMamlTickerIdle(index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("maml_ticker_idle", dt);
    printf("dart.maml_ticker_idle.ok=%d\n", ticker ? 1 : 0);
    PrintHex("dart.maml_ticker_idle.tick", ticker.tickCall);
    PrintHex("dart.maml_ticker_idle.paint", ticker.paintExit);
    PrintHex("dart.maml_ticker_idle.schedule", ticker.schedule);
    PrintHex("dart.maml_ticker_idle.return", ticker.paintReturn);
    PrintHex("dart.maml_ticker_idle.root", ticker.tickClosure);
    PrintHex("dart.maml_ticker_idle.origin", ticker.canvasClosure);
    PrintHex("dart.maml_ticker_idle.mark", ticker.markClosure);
    PrintHex("dart.maml_ticker_idle.ready_pp", ticker.readyPoolOffset);
    PrintHex("dart.maml_ticker_idle.rcp_cid", ticker.renderCustomPaintCid);
    if (ticker) {
        EmitPatch("dart", "maml_ticker_idle.tick", ticker.tickCall, 4u);
        EmitPatch("dart", "maml_ticker_idle.paint", ticker.paintExit, 4u);
    }

    // 4. MamlIconUpdate
    t = std::chrono::steady_clock::now();
    const MamlIconUpdate maml_icon = ResolveMamlIconUpdate(index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("maml_icon_update", dt);
    printf("dart.maml_icon.ok=%d\n", static_cast<bool>(maml_icon) ? 1 : 0);
    PrintHex("dart.maml_icon.proxy_call", maml_icon.proxyCall);
    PrintHex("dart.maml_icon.clock_call", maml_icon.clockCall);
    PrintHex("dart.maml_icon.cover", maml_icon.cover);
    printf("dart.maml_icon.words=%08x/%08x/%08x/%08x/%d\n",
           maml_icon.proxyBranch, maml_icon.clockBranch, maml_icon.timerLoad,
           maml_icon.replacement, maml_icon.copiesWidgetFields ? 1 : 0);
    if (static_cast<bool>(maml_icon)) {
        EmitPatch("dart", "maml_icon.proxy_call", maml_icon.proxyCall, 4u);
        EmitPatch("dart", "maml_icon.clock_call", maml_icon.clockCall, 4u);
        EmitPatch("dart", "maml_icon.cover", maml_icon.cover, 4u);
    }

    // 5. LauncherLabelState + LauncherLabels (incl. 6 appearance gates)
    const char* why = nullptr;
    LauncherLabelProfile label_state{};
    t = std::chrono::steady_clock::now();
    const bool state_ok = ResolveLauncherLabelState(view, &label_state, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("label_state", dt);
    printf("dart.label_state.ok=%d\n", state_ok ? 1 : 0);
    PrintHex("dart.label_state.hash", Fingerprint(label_state));

    LauncherLabelProfile labels{};
    t = std::chrono::steady_clock::now();
    const bool labels_ok = ResolveLauncherLabels(view, &labels, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("labels", dt);
    printf("dart.labels.ok=%d\n", labels_ok ? 1 : 0);
    PrintHex("dart.labels.builder", labels.builder);
    PrintHex("dart.labels.lines", labels.lines);
    PrintHex("dart.labels.title_gate", labels.title_color_gate);
    PrintHex("dart.labels.adaptive_gate", labels.adaptive_mask_gate);
    PrintHex("dart.labels.big_gate", labels.big_clip_gate);
    PrintHex("dart.labels.folder_gate", labels.folder_color_gate);
    PrintHex("dart.labels.app_shadow", labels.app_shadow_gate);
    PrintHex("dart.labels.folder_shadow", labels.folder_shadow_gate);
    PrintHex("dart.labels.hash", Fingerprint(labels));
    if (labels_ok) {
        EmitPatch("dart", "labels.allocation_call", labels.allocation_call, 4u);
        EmitPatch("dart", "labels.allocation_post16", labels.allocation_call + 4u, 16u);
        EmitPatch("dart", "labels.lines_tail16", labels.lines_tail, 16u);
        EmitPatch("dart", "labels.refresh_call", labels.refresh_call, 4u);
        EmitPatch("dart", "labels.cell_post", labels.cell_call + 4u, 4u);
        EmitPatch("dart", "labels.fade_call", labels.fade_call, 4u);
        EmitPatch("dart", "labels.cache_post", labels.cache_post, 4u);
        EmitPatch("dart", "labels.factory_post0", labels.factory_post[0], 4u);
        EmitPatch("dart", "labels.factory_post1", labels.factory_post[1], 4u);
        EmitPatch("dart", "labels.title_color_gate", labels.title_color_gate, 4u);
        EmitPatch("dart", "labels.adaptive_mask_gate", labels.adaptive_mask_gate, 4u);
        EmitPatch("dart", "labels.big_clip_gate", labels.big_clip_gate, 4u);
        EmitPatch("dart", "labels.folder_color_gate", labels.folder_color_gate, 4u);
        EmitPatch("dart", "labels.app_shadow_gate", labels.app_shadow_gate, 4u);
        EmitPatch("dart", "labels.folder_shadow_gate", labels.folder_shadow_gate, 4u);
    }

    // 6. DockGlassRefresh
    DockGlassRefreshProfile refresh{};
    bool refresh_ok = false;
    t = std::chrono::steady_clock::now();
    if (state_ok) refresh_ok = ResolveDockGlassRefresh(view, label_state, &refresh, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("dock_refresh", dt);
    printf("dart.dock_refresh.ok=%d\n", refresh_ok ? 1 : 0);
    PrintHex("dart.dock_refresh.hash", Fingerprint(refresh));

    // 7. LauncherGlassMaterial + SearchCapsule + FolderRefresh
    LauncherGlassMaterialProfile material{};
    bool material_ok = false;
    t = std::chrono::steady_clock::now();
    if (state_ok && refresh_ok) {
        material_ok = ResolveLauncherGlassMaterial(view, label_state, &material, &why, &refresh, &index);
    }
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("glass_material", dt);
    printf("dart.glass_material.ok=%d\n", material_ok ? 1 : 0);
    PrintHex("dart.glass_material.closure", material.closure);
    PrintHex("dart.glass_material.setter", material.wallpaperSetter);
    PrintHex("dart.glass_material.hash", Fingerprint(material));
    if (material_ok) {
        EmitPatch("dart", "glass_material.branch", material.branch, 4u);
        EmitPatch("dart", "glass_material.shared_branch", material.sharedBranch, 4u);
        EmitPatch("dart", "glass_material.return_pc", material.returnPc, 4u);
    }

    LauncherGlassMaterialChooseSites capsule{};
    bool capsule_ok = false;
    t = std::chrono::steady_clock::now();
    if (material_ok) capsule_ok = ResolveLauncherGlassSearchCapsule(view, material, &capsule, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("glass_capsule", dt);
    printf("dart.glass_capsule.ok=%d\n", capsule_ok ? 1 : 0);
    printf("dart.glass_capsule.admitted=0x%x\n", capsule.admittedMask);
    PrintHex("dart.glass_capsule.hash", Fingerprint(capsule));
    if (capsule_ok) {
        for (uint32_t i = 0u; i < capsule.count && i < kLauncherGlassMaterialExtraChooseCapacity; ++i) {
            char label[48];
            snprintf(label, sizeof(label), "glass_capsule.site%u", i);
            EmitPatch("dart", label, capsule.sites[i].branch, 4u);
        }
    }

    LauncherGlassMaterialFolderRefreshProfile folder_ref{};
    bool folder_ref_ok = false;
    t = std::chrono::steady_clock::now();
    if (material_ok) {
        folder_ref_ok = ResolveLauncherGlassMaterialFolderRefresh(view, material, &folder_ref, &why, &index);
    }
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("glass_folder_refresh", dt);
    printf("dart.glass_folder_refresh.ok=%d\n", folder_ref_ok ? 1 : 0);
    PrintHex("dart.glass_folder_refresh.hash", Fingerprint(folder_ref));

    // 8. DockGlass
    DockGlassProfile dock{};
    bool dock_ok = false;
    t = std::chrono::steady_clock::now();
    if (state_ok) {
        dock_ok = ResolveDockGlass(view, &dock, &why, &index, &label_state);
    }
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("dock_glass", dt);
    printf("dart.dock_glass.ok=%d\n", dock_ok ? 1 : 0);
    PrintHex("dart.dock_glass.phone", dock.phone);
    PrintHex("dart.dock_glass.outer", dock.outer_call);
    PrintHex("dart.dock_glass.folder_snapshot", dock.folder_snapshot);
    PrintHex("dart.dock_glass.hash", Fingerprint(dock));
    if (dock_ok) {
        if (dock.folder_snapshot)
            EmitPatch("dart", "dock_glass.folder_snapshot", dock.folder_snapshot, 4u);
        EmitPatch("dart", "dock_glass.bottom_margin_return", dock.bottom_margin_return, 4u);
        EmitPatch("dart", "dock_glass.recents_flight_radius", dock.recents_flight_radius, 4u);
        EmitPatch("dart", "dock_glass.recents_task_radius0", dock.recents_task_radius_returns[0], 4u);
        EmitPatch("dart", "dock_glass.recents_task_radius1", dock.recents_task_radius_returns[1], 4u);
        EmitPatch("dart", "dock_glass.glass_scope_store", dock.glass_scope_store, 4u);
        EmitPatch("dart", "dock_glass.glass_child_scope_store", dock.glass_child_scope_store, 4u);
        if (dock.glass_clip_alloc_call && (dock.recents_rrect_tag & 0xfffu) == 0x21cu) {
            EmitPatch("dart", "dock_glass.glass_clip_alloc_call", dock.glass_clip_alloc_call, 4u);
        }
        EmitPatch("dart", "dock_glass.parent_clip_store", dock.parent_clip_store, 4u);
        EmitPatch("dart", "dock_glass.gate", dock.gate, 4u);
        EmitPatch("dart", "dock_glass.background_call", dock.background_call, 4u);
        if (refresh_ok) {
            EmitPatch("dart", "dock_refresh.second_event_call", refresh.second_event_call, 4u);
            EmitPatch("dart", "dock_refresh.getter_value_call", refresh.getter_value_call, 4u);
        }
        EmitPatch("dart", "dock_glass.mode_post", dock.mode_post, 4u);
    }

    // 9. IconDimming
    IconDimmingProfile dimming{};
    t = std::chrono::steady_clock::now();
    const bool dimming_ok = ResolveIconDimming(view, &dimming, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("icon_dimming", dt);
    printf("dart.icon_dimming.ok=%d\n", dimming_ok ? 1 : 0);
    PrintHex("dart.icon_dimming.hash", Fingerprint(dimming));
    if (dimming_ok) {
        EmitPatch("dart", "icon_dimming.shortcut", dimming.shortcut_branch_at, 4u);
        EmitPatch("dart", "icon_dimming.big", dimming.big_return_at, 4u);
        EmitPatch("dart", "icon_dimming.folder", dimming.folder_load_at, 4u);
        EmitPatch("dart", "icon_dimming.refresh_loop1", dimming.refresh_loop1_at, 4u);
        EmitPatch("dart", "icon_dimming.refresh_loop2", dimming.refresh_loop2_at, 4u);
        EmitPatch("dart", "icon_dimming.pair_return", dimming.pair_return_at, 4u);
        EmitPatch("dart", "icon_dimming.stacked_return", dimming.stacked_return_at, 4u);
        EmitPatch("dart", "icon_dimming.asset_return", dimming.asset_return_at, 4u);
        EmitPatch("dart", "icon_dimming.refresh_loop_back", dimming.refresh_loop_back_at, 4u);
        EmitPatch("dart", "icon_dimming.refresh_phase1_done", dimming.refresh_phase1_done_at, 4u);
        EmitPatch("dart", "icon_dimming.label_color", dimming.label_color_store, 4u);
        EmitPatch("dart", "icon_dimming.badge_text", dimming.badge_text_store, 4u);
        EmitPatch("dart", "icon_dimming.badge_bg", dimming.badge_background_store, 4u);
    }

    // 10. RecentsWhiteBacking
    RecentsWhiteBackingProfile recents{};
    t = std::chrono::steady_clock::now();
    const bool recents_ok = ResolveRecentsWhiteBacking(view, &recents, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("recents_wb", dt);
    printf("dart.recents_wb.ok=%d\n", recents_ok ? 1 : 0);
    PrintHex("dart.recents_wb.apply_style", Rel(base, recents.apply_style));
    PrintHex("dart.recents_wb.patch", Rel(base, recents.patch));
    printf("dart.recents_wb.slot=%d\n", recents.white_backing_slot);
    PrintHex("dart.recents_wb.expected", Fnv1a(recents.expected, sizeof(recents.expected)));
    if (recents_ok) EmitPatch("dart", "recents_wb.patch16", Rel(base, recents.patch), 16u);

    // 11. IconHighlight
    IconHighlightProfile highlight{};
    t = std::chrono::steady_clock::now();
    const bool highlight_ok = ResolveIconHighlight(view, &highlight, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("icon_highlight", dt);
    printf("dart.icon_highlight.ok=%d\n", highlight_ok ? 1 : 0);
    PrintHex("dart.icon_highlight.entry", Rel(base, highlight.entry));
    PrintHex("dart.icon_highlight.patch", Rel(base, highlight.patch));
    PrintHex("dart.icon_highlight.writer", Rel(base, highlight.theme_writer));
    PrintHex("dart.icon_highlight.stroke", Rel(base, highlight.stroke_consumer));
    printf("dart.icon_highlight.fields=%u/%u/%u/%u/%u\n",
           highlight.theme_field, highlight.device_slot, highlight.support_slot,
           highlight.style_slot, highlight.os_field);
    PrintHex("dart.icon_highlight.expected", Fnv1a(highlight.expected, sizeof(highlight.expected)));
    if (highlight_ok) EmitPatch("dart", "icon_highlight.patch16", Rel(base, highlight.patch), 16u);

    // 12. MonochromeGate
    MonochromeGatePatch gate{};
    t = std::chrono::steady_clock::now();
    const bool gate_ok = ResolveMonochromeGate(
            {view.base, view.size, elf.exec_ranges.data(), elf.exec_ranges.size()}, &gate, &why, &index);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("monochrome_gate", dt);
    printf("dart.monochrome_gate.ok=%d\n", gate_ok ? 1 : 0);
    PrintHex("dart.monochrome_gate.addr", RelPtr(base, gate.address));
    PrintHex("dart.monochrome_gate.expected", gate.expected_instruction);
    PrintHex("dart.monochrome_gate.replacement", gate.replacement_instruction);
    if (gate_ok) EmitPatch("dart", "monochrome_gate.addr", RelPtr(base, gate.address), 4u);

    // 13. MonetTint
    uint8_t dummy_sha[32]{};
    dummy_sha[0] = 0x5au;
    MonetTintProfile tint{};
    bool tint_ok = false;
    t = std::chrono::steady_clock::now();
    if (elf.snapshot_instructions && elf.snapshot_build_id) {
        tint_ok = ResolveMonetTintProfile(
                {base, base + elf.snapshot_instructions, base + elf.snapshot_build_id,
                 elf.abs_tint_ranges.data(), elf.abs_tint_ranges.size(), dummy_sha},
                &tint, &why);
    }
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("monet_tint", dt);
    printf("dart.monet_tint.ok=%d\n", tint_ok ? 1 : 0);
    PrintHex("dart.monet_tint.entry", RelPtr(base, tint.tint_entry));
    PrintHex("dart.monet_tint.filter_eq", RelPtr(base, tint.filter_equals_entry));
    PrintHex("dart.monet_tint.enabled_eq", RelPtr(base, tint.enabled_equals_entry));
    PrintHex("dart.monet_tint.tint_caller", Rel(base, tint.tint_caller));
    printf("dart.monet_tint.cids=%u/%u/%u\n",
           tint.controller_cid, tint.rx_int_cid, tint.rx_bool_cid);
    if (tint_ok) {
        EmitPatch("dart", "monet_tint.entry", RelPtr(base, tint.tint_entry), 16u);
        EmitPatch("dart", "monet_tint.filter_eq", RelPtr(base, tint.filter_equals_entry), 16u);
        EmitPatch("dart", "monet_tint.enabled_eq", RelPtr(base, tint.enabled_equals_entry), 16u);
        if (tint.cache_branch) {
            EmitPatch("dart", "monet_tint.cache_branch", Rel(base, tint.cache_branch), 4u);
            EmitPatch("dart", "monet_tint.cache_clear", Rel(base, tint.cache_clear_entry), 4u);
            EmitPatch("dart", "monet_tint.cache_get", Rel(base, tint.cache_get_entry), 4u);
            EmitPatch("dart", "monet_tint.color_setter_branch", Rel(base, tint.color_setter_branch), 4u);
            EmitPatch("dart", "monet_tint.ever_call", Rel(base, tint.ever_call), 4u);
        }
    }

    // 14. MonetSelection
    MonetSelectionProfile selection{};
    t = std::chrono::steady_clock::now();
    const bool sel_ok = ResolveMonetSelection(
            {base, elf.abs_sel_ranges.data(), elf.abs_sel_ranges.size()}, &selection, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("monet_selection", dt);
    printf("dart.monet_selection.ok=%d\n", sel_ok ? 1 : 0);
    PrintHex("dart.monet_selection.entry", RelPtr(base, selection.entry));
    PrintHex("dart.monet_selection.update", Rel(base, selection.update_entry));
    PrintHex("dart.monet_selection.should", Rel(base, selection.should_entry));
    PrintHex("dart.monet_selection.slots",
             (uint64_t{selection.factory_pool_offset} << 32) ^
             (uint64_t{selection.update_callback_pool_offset} << 16) ^
             uint64_t{selection.controller_type_pool_offset});
    if (sel_ok) EmitPatch("dart", "monet_selection.entry", RelPtr(base, selection.entry), 16u);

    // 15. MonetImageRecovery
    MonetImageRecoveryProfile recovery{};
    t = std::chrono::steady_clock::now();
    const bool rec_ok = ResolveMonetImageRecovery(
            {base, elf.abs_sel_ranges.data(), elf.abs_sel_ranges.size()}, &recovery, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("monet_image_recovery", dt);
    printf("dart.monet_image_recovery.ok=%d\n", rec_ok ? 1 : 0);
    PrintHex("dart.monet_image_recovery.clone", Rel(base, recovery.clone));
    PrintHex("dart.monet_image_recovery.update_return", Rel(base, recovery.config.update_return));
    printf("dart.monet_image_recovery.cfg=%u/%u/%d/%u/%u/%u/%u\n",
           recovery.config.image_cid, recovery.config.render_cid,
           recovery.config.receiver_spill, recovery.config.render_image,
           recovery.config.disposed, recovery.config.backing, recovery.config.frame_size);
    if (rec_ok) EmitPatch("dart", "monet_image_recovery.clone", Rel(base, recovery.clone), 16u);

    const char* floating_why = nullptr;
    t = std::chrono::steady_clock::now();
    const auto pad_dock = ResolvePadDock(index, &why, &floating_why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("pad_dock", dt);
    const bool pad_dock_ok = static_cast<bool>(pad_dock);
    printf("dart.pad_dock.ok=%d\n", pad_dock_ok);
    PrintHex("dart.pad_dock.hash", Fingerprint(pad_dock));
    printf("dart.pad_dock.floating.ok=%d\n", static_cast<bool>(pad_dock.floating));
    if (pad_dock_ok) {
        EmitPatch("dart", "pad_dock.ctrl_to", pad_dock.ctrl_to, 4u);
        EmitPatch("dart", "pad_dock.compute_show", pad_dock.compute_show, 4u);
        EmitPatch("dart", "pad_dock.show_normal", pad_dock.show_normal, 4u);
        EmitPatch("dart", "pad_dock.dispatch_tbnz", pad_dock.dispatch_tbnz, 4u);
        EmitPatch("dart", "pad_dock.hs_is_pad", pad_dock.hs_is_pad, 4u);
        EmitPatch("dart", "pad_dock.dc_is_pad", pad_dock.dc_is_pad, 4u);
        EmitPatch("dart", "pad_dock.is_pad_hotseat", pad_dock.is_pad_hotseat, 4u);
        EmitPatch("dart", "pad_dock.large_dock_item", pad_dock.large_dock_item, 4u);
        EmitPatch("dart", "pad_dock.item_spacing", pad_dock.item_spacing, 4u);
        EmitPatch("dart", "pad_dock.recommend_max", pad_dock.recommend_max, 4u);
        EmitPatch("dart", "pad_dock.show_search", pad_dock.show_search, 4u);
        EmitPatch("dart", "pad_dock.show_xiaoai", pad_dock.show_xiaoai, 4u);
        EmitPatch("dart", "pad_dock.mount_closing", pad_dock.mount_closing, 4u);
        EmitPatch("dart", "pad_dock.mount_normal", pad_dock.mount_normal, 4u);
        EmitPatch("dart", "pad_dock.handle_down", pad_dock.handle_down, 4u);
        EmitPatch("dart", "pad_dock.build_tag", pad_dock.build_tag, 4u);
        EmitPatch("dart", "pad_dock.start_app", pad_dock.start_app, 4u);
        EmitPatch("dart", "pad_dock.start_app_pre", pad_dock.start_app_pre, 4u);
        EmitPatch("dart", "pad_dock.cell_width_fold", pad_dock.cell_width_fold, 4u);
        EmitPatch("dart", "pad_dock.cell_width_pad", pad_dock.cell_width_pad, 4u);
        EmitPatch("dart", "pad_dock.cancel_uninstall", pad_dock.cancel_uninstall, 4u);
        EmitPatch("dart", "pad_dock.calc_pre", pad_dock.calc_pre, 4u);
        EmitPatch("dart", "pad_dock.calc_widen", pad_dock.calc_widen, 4u);
        EmitPatch("dart", "pad_dock.calc_height", pad_dock.calc_height, 4u);
        EmitPatch("dart", "pad_dock.calc_hpad", pad_dock.calc_hpad, 4u);
        EmitPatch("dart", "pad_dock.calc_scaled_icon", pad_dock.calc_scaled_icon, 4u);
        EmitPatch("dart", "pad_dock.handle_pan_down", pad_dock.handle_pan_down, 4u);
        EmitPatch("dart", "pad_dock.ovl_hs_type", pad_dock.ovl_hs_type, 4u);
        EmitPatch("dart", "pad_dock.ovl_hs_skip", pad_dock.ovl_hs_skip, 4u);
        EmitPatch("dart", "pad_dock.margin_bottom", pad_dock.margin_bottom, 4u);
        EmitPatch("dart", "pad_dock.pair_in_dock", pad_dock.pair_in_dock, 4u);
        EmitPatch("dart", "pad_dock.hit_test", pad_dock.hit_test, 4u);
        EmitPatch("dart", "pad_dock.check_tasks_changed", pad_dock.check_tasks_changed, 4u);
    }
    if (pad_dock.floating) {
        EmitPatch("dart", "pad_dock.floating.addon_init", pad_dock.floating.addon_init, 4u);
        EmitPatch("dart", "pad_dock.floating.create_window", pad_dock.floating.create_window, 4u);
        EmitPatch("dart", "pad_dock.floating.safe_area", pad_dock.floating.safe_area, 4u);
        EmitPatch("dart", "pad_dock.floating.skip_pre_start", pad_dock.floating.skip_pre_start, 4u);
        EmitPatch("dart", "pad_dock.floating.start_app_mode", pad_dock.floating.start_app_mode, 4u);
        EmitPatch("dart", "pad_dock.floating.dock_exists", pad_dock.floating.dock_exists, 4u);
        EmitPatch("dart", "pad_dock.floating.has_floating", pad_dock.floating.has_floating, 4u);
        EmitPatch("dart", "pad_dock.floating.track_anim", pad_dock.floating.track_anim, 4u);
        EmitPatch("dart", "pad_dock.floating.qs_horiz", pad_dock.floating.qs_horiz, 4u);
        EmitPatch("dart", "pad_dock.floating.qs_set", pad_dock.floating.qs_set, 4u);
        EmitPatch("dart", "pad_dock.floating.dock_gest", pad_dock.floating.dock_gest, 4u);
        EmitPatch("dart", "pad_dock.floating.tap_down", pad_dock.floating.tap_down, 4u);
        EmitPatch("dart", "pad_dock.floating.start_gest", pad_dock.floating.start_gest, 4u);
        EmitPatch("dart", "pad_dock.floating.non_gest", pad_dock.floating.non_gest, 4u);
        EmitPatch("dart", "pad_dock.floating.vel_enabled", pad_dock.floating.vel_enabled, 4u);
        if (pad_dock.floating.HasIdleGuard()) {
            EmitPatch("dart", "pad_dock.floating.create_win_hidden", pad_dock.floating.create_win_hidden, 4u);
            EmitPatch("dart", "pad_dock.floating.close_win_hidden", pad_dock.floating.close_win_hidden, 4u);
            EmitPatch("dart", "pad_dock.floating.set_alpha_hidden", pad_dock.floating.set_alpha_hidden, 4u);
            EmitPatch("dart", "pad_dock.floating.draw_frame_hidden", pad_dock.floating.draw_frame_hidden, 4u);
        }
    }

    t = std::chrono::steady_clock::now();
    const auto recent = ResolvePadDockRecentMax(index, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("pad_dock_recent_max", dt);
    const bool recent_ok = static_cast<bool>(recent);
    printf("dart.pad_dock_recent_max.ok=%d\n", recent_ok);
    PrintHex("dart.pad_dock_recent_max.hash", Fingerprint(recent));
    // Phone and tablet installs are mutually exclusive and should agree on both sites.
    if (recent_ok && (!pad_dock_ok || recent.recommend_max != pad_dock.recommend_max ||
                      recent.check_tasks_changed != pad_dock.check_tasks_changed)) {
        if (pad_dock_ok) printf("dart.pad_dock_recent_max.mismatch=1\n");
        EmitPatch("dart", "pad_dock_recent_max.recommend_max", recent.recommend_max, 4u);
        EmitPatch("dart", "pad_dock_recent_max.check_tasks_changed", recent.check_tasks_changed, 4u);
    }

    t = std::chrono::steady_clock::now();
    const auto pr = ResolvePadRecents(index, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("pad_recents", dt);
    const bool pr_ok = static_cast<bool>(pr);
    printf("dart.pad_recents.ok=%d\n", pr_ok);
    PrintHex("dart.pad_recents.hash", Fingerprint(pr));
    printf("dart.pad_recents.branches=%zu\n", pr.branch_count);
    printf("dart.pad_recents.stores=%zu\n", pr.store_count);
    if (pr_ok) {
        EmitPatch("dart", "pad_recents.screen_aware.site", pr.screen_aware.site, 4u);
        EmitPatch("dart", "pad_recents.sync_recents_start", pr.sync_recents_start, 4u);
        EmitPatch("dart", "pad_recents.sync_refresh_recents", pr.sync_refresh_recents, 4u);
        EmitPatch("dart", "pad_recents.sync_cancel_fallback", pr.sync_cancel_fallback, 4u);
        EmitPatch("dart", "pad_recents.mem_info_coords", pr.mem_info_coords, 4u);
        EmitPatch("dart", "pad_recents.mem_info_side", pr.mem_info_side, 4u);
        EmitPatch("dart", "pad_recents.pad_ovl_vis", pr.pad_ovl_vis, 4u);
        EmitPatch("dart", "pad_recents.fold_clear_gate.site", pr.fold_clear_gate.site, 4u);
        EmitPatch("dart", "pad_recents.fold_clear_coords", pr.fold_clear_coords, 4u);
        EmitPatch("dart", "pad_recents.recents_dock_hide.site", pr.recents_dock_hide.site, 4u);
        char name[64];
        for (size_t i = 0; i < pr.branch_count; ++i) {
            snprintf(name, sizeof(name), "pad_recents.branches[%zu].site", i);
            EmitPatch("dart", name, pr.branches[i].site, 4u);
        }
        for (size_t i = 0; i < pr.store_count; ++i) {
            snprintf(name, sizeof(name), "pad_recents.stores[%zu].site", i);
            EmitPatch("dart", name, pr.stores[i].site, 4u);
        }
    }

    t = std::chrono::steady_clock::now();
    const auto scale = ResolveSmallFolderScale(index, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("small_folder_scale", dt);
    const bool scale_ok = static_cast<bool>(scale);
    printf("dart.small_folder_scale.ok=%d\n", scale_ok);
    PrintHex("dart.small_folder_scale.hash", Fingerprint(scale));
    PrintHex("dart.small_folder_scale.cal_item_bl", scale.cal_item_bl);
    if (scale_ok) {
        EmitPatch("dart", "small_folder_scale.cal_item_bl", scale.cal_item_bl, 4u);
    }

    t = std::chrono::steady_clock::now();
    const auto drawer = ResolveDrawerBackground(index, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("drawer_bg", dt);
    const bool drawer_ok = static_cast<bool>(drawer);
    printf("dart.drawer_bg.ok=%d\n", drawer_ok);
    PrintHex("dart.drawer_bg.hash", Fingerprint(drawer));
    if (drawer_ok) {
        EmitPatch("dart", "drawer_bg.high_level", drawer.high_level_tbz, 4u);
        EmitPatch("dart", "drawer_bg.color_mode", drawer.color_mode_beq, 4u);
        EmitPatch("dart", "drawer_bg.blur_radius", drawer.blur_radius_mul, 4u);
    }

    t = std::chrono::steady_clock::now();
    const auto hd = ResolveMamlHdScale(index, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("maml_hd_scale", dt);
    const bool hd_ok = static_cast<bool>(hd);
    printf("dart.maml_hd_scale.ok=%d\n", hd_ok);
    PrintHex("dart.maml_hd_scale.hash", Fingerprint(hd));
    if (hd_ok) {
        EmitPatch("dart", "maml_hd_scale.root_scaled", hd.root_ret_scaled, 4u);
        EmitPatch("dart", "maml_hd_scale.root_full", hd.root_ret_full, 4u);
        EmitPatch("dart", "maml_hd_scale.quiet_mov", hd.quiet_mov, 4u);
    }

    t = std::chrono::steady_clock::now();
    const auto search = ResolveSearchCapsule(index, &why);
    dt = ElapsedMs(t); total_ms += dt; PrintTiming("search_capsule", dt);
    const bool search_ok = static_cast<bool>(search);
    printf("dart.search_capsule.ok=%d\n", search_ok);
    PrintHex("dart.search_capsule.entry", search.entry);
    if (search_ok) {
        EmitPatch("dart", "search_capsule.entry", search.entry, 4u);
    }

    PrintTiming("dart_total", total_ms);
}

void RunLauncher(const char* path) {
    MappedElf elf;
    if (!LoadMappedElf(path, &elf)) {
        printf("launcher.map=failed\n");
        return;
    }
    const IconHighlightImage view = elf.View();
    const uintptr_t base = reinterpret_cast<uintptr_t>(view.base);
    WallpaperReconnectProfile wp{};
    const char* why = nullptr;
    auto t = std::chrono::steady_clock::now();
    const bool ok = ResolveWallpaperReconnect(view, &wp, &why);
    PrintTiming("wallpaper_reconnect", ElapsedMs(t));
    printf("launcher.wallpaper_reconnect.ok=%d\n", ok ? 1 : 0);
    PrintHex("launcher.wallpaper_reconnect.do_bind", Rel(base, wp.do_bind_service));
    PrintHex("launcher.wallpaper_reconnect.trigger", Rel(base, wp.trigger_reconnect));
    PrintHex("launcher.wallpaper_reconnect.get_service", Rel(base, wp.get_service));
    printf("launcher.wallpaper_reconnect.offsets=%zu/%zu/%zu/%zu\n",
           wp.arc_header_size, wp.destroyed_offset, wp.is_reconnecting_offset, wp.is_bound_offset);
    if (ok) {
        EmitPatch("launcher", "wallpaper_reconnect.do_bind", Rel(base, wp.do_bind_service), 16u);
        EmitPatch("launcher", "wallpaper_reconnect.get_service", Rel(base, wp.get_service), 16u);
    }

    TopTaskGuardProfile guard{};
    t = std::chrono::steady_clock::now();
    const bool guard_ok = ResolveTopTaskGuard(view, &guard, &why);
    PrintTiming("top_task_guard", ElapsedMs(t));
    printf("launcher.top_task_guard.ok=%d\n", guard_ok);
    PrintHex("launcher.top_task_guard.overwrite_site", guard.overwrite_site);
    PrintHex("launcher.top_task_guard.hash", Fingerprint(guard));
    if (guard_ok) EmitPatch("launcher", "top_task_guard.overwrite_site", guard.overwrite_site, 4u);
}

void RunMaml(const char* path) {
    MappedElf elf;
    if (!LoadMappedElf(path, &elf)) {
        printf("maml.map=failed\n");
        return;
    }
    const IconHighlightImage view = elf.View();
    const uintptr_t base = reinterpret_cast<uintptr_t>(view.base);
    uintptr_t release_addr = 0u;
    const char* why = nullptr;
    auto t = std::chrono::steady_clock::now();
    const bool rel_ok = ResolveMamlZipRelease(view, &release_addr, &why);
    PrintTiming("maml_zip_release", ElapsedMs(t));
    MamlZipShareTargets share{};
    t = std::chrono::steady_clock::now();
    const bool share_ok = ResolveMamlZipShare(view, release_addr, &share, &why);
    PrintTiming("maml_zip_share", ElapsedMs(t));
    const bool verified = !rel_ok && share_ok && share.release != 0u &&
            VerifyMamlZipReleaseCandidate(view, share.release);
    const uintptr_t effective_release = rel_ok ? release_addr : verified ? share.release : 0u;
    printf("maml.zip_release.ok=%d\n", rel_ok || verified);
    printf("maml.zip_release.source=%s\n", rel_ok ? "direct" : verified ? "share-verified" : "none");
    PrintHex("maml.zip_release.addr", Rel(base, effective_release));
    EmitPatch("maml", "zip_release.addr", Rel(base, effective_release), 16u);
    if (share_ok) EmitPatch("maml", "zip_share.open", Rel(base, share.open), 16u);
    printf("maml.zip_share.ok=%d\n", share_ok ? 1 : 0);
    PrintHex("maml.zip_share.open", Rel(base, share.open));
    PrintHex("maml.zip_share.release", Rel(base, share.release));
    printf("maml.zip_share.sites=%zu\n", share.call_sites);
    printf("maml.zip_share.layout=%d\n", static_cast<int>(share.layout));
}

}  // namespace

int main(int argc, char** argv) {
    for (int i = 1; i < argc;) {
        if (strcmp(argv[i], "--dump-patches") == 0) {
            g_dump_patches = true;
            ++i;
            continue;
        }
        if (i + 1 >= argc) {
            fprintf(stderr, "missing value for flag: %s\n", argv[i]);
            return 2;
        }
        if (strcmp(argv[i], "--dart") == 0) {
            RunDart(argv[i + 1]);
        } else if (strcmp(argv[i], "--launcher") == 0) {
            RunLauncher(argv[i + 1]);
        } else if (strcmp(argv[i], "--maml") == 0) {
            RunMaml(argv[i + 1]);
        } else {
            fprintf(stderr, "unknown flag: %s\n", argv[i]);
            return 2;
        }
        i += 2;
    }
    return 0;
}
