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
#include "dock_glass_profile.h"
#include "dock_glass_refresh.h"
#include "icon_dimming_profile.h"
#include "icon_highlight_profile.h"
#include "launcher_glass_material_profile.h"
#include "launcher_label_profile.h"
#include "maml_icon_update.h"
#include "maml_zip_release_profile.h"
#include "maml_zip_share_profile.h"
#include "monet_image_recovery.h"
#include "monet_tint_profile.h"
#include "monochrome_gate_resolver.h"
#include "recents_white_backing_profile.h"
#include "selection_profile.h"
#include "small_folder_material.h"
#include "transition_blur.h"
#include "wallpaper_reconnect_profile.h"

#include <stdint.h>
#include <stdio.h>
#include <string.h>

#include <chrono>
#include <fstream>
#include <iterator>
#include <string>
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

uint64_t Fnv1a(const void* data, size_t size) {
    const auto* bytes = static_cast<const uint8_t*>(data);
    uint64_t h = 14695981039346656037ull;
    for (size_t i = 0u; i < size; ++i) {
        h ^= bytes[i];
        h *= 1099511628211ull;
    }
    return h;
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
    PrintHex("dart.small_folder.hash", Fnv1a(&folder, sizeof(folder)));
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
    PrintHex("dart.label_state.hash", Fnv1a(&label_state, sizeof(label_state)));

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
    PrintHex("dart.labels.hash", Fnv1a(&labels, sizeof(labels)));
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
    PrintHex("dart.dock_refresh.hash", Fnv1a(&refresh, sizeof(refresh)));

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
    PrintHex("dart.glass_material.hash", Fnv1a(&material, sizeof(material)));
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
    PrintHex("dart.glass_capsule.hash", Fnv1a(&capsule, sizeof(capsule)));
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
    PrintHex("dart.glass_folder_refresh.hash", Fnv1a(&folder_ref, sizeof(folder_ref)));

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
    PrintHex("dart.dock_glass.hash", Fnv1a(&dock, sizeof(dock)));
    if (dock_ok) {
        if (dock.folder_snapshot)
            EmitPatch("dart", "dock_glass.folder_snapshot", dock.folder_snapshot, 4u);
        EmitPatch("dart", "dock_glass.bottom_margin_return", dock.bottom_margin_return, 4u);
        EmitPatch("dart", "dock_glass.recents_flight_radius", dock.recents_flight_radius, 4u);
        EmitPatch("dart", "dock_glass.recents_task_radius0", dock.recents_task_radius_returns[0], 4u);
        EmitPatch("dart", "dock_glass.recents_task_radius1", dock.recents_task_radius_returns[1], 4u);
        EmitPatch("dart", "dock_glass.glass_scope_store", dock.glass_scope_store, 4u);
        EmitPatch("dart", "dock_glass.glass_child_scope_store", dock.glass_child_scope_store, 4u);
        EmitPatch("dart", "dock_glass.glass_clip_alloc_call", dock.glass_clip_alloc_call, 4u);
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
    PrintHex("dart.icon_dimming.hash", Fnv1a(&dimming, sizeof(dimming)));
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
    printf("maml.zip_release.ok=%d\n", rel_ok ? 1 : 0);
    PrintHex("maml.zip_release.addr", Rel(base, release_addr));

    MamlZipShareTargets share{};
    t = std::chrono::steady_clock::now();
    const bool share_ok = ResolveMamlZipShare(view, release_addr, &share, &why);
    PrintTiming("maml_zip_share", ElapsedMs(t));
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
