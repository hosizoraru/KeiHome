// SPDX-License-Identifier: Apache-2.0
// Host verification of ResolvePadRecents against extracted libapp.so fixtures,
// overlap checks against ResolvePadDock, and fail-closed negative inputs.
#include "pad_dock.h"
#include "pad_recents.h"
#include "arm64_aot_analyzer.h"

#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unordered_set>
#include <utility>
#include <vector>

namespace {

struct Elf64Ehdr {
    uint8_t e_ident[16];
    uint16_t e_type, e_machine;
    uint32_t e_version;
    uint64_t e_entry, e_phoff, e_shoff;
    uint32_t e_flags;
    uint16_t e_ehsize, e_phentsize, e_phnum, e_shentsize, e_shnum, e_shstrndx;
};

struct Elf64Phdr {
    uint32_t p_type, p_flags;
    uint64_t p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align;
};

constexpr uint16_t kEmAarch64 = 183;
constexpr uint32_t kPtLoad = 1;
constexpr uint32_t kPfX = 1;

bool LoadElfExec(const char* path, std::vector<uint8_t>* data,
                 std::vector<IconHighlightRange>* ranges) {
    FILE* f = fopen(path, "rb");
    if (!f) return false;
    fseek(f, 0, SEEK_END);
    const long sz = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (sz <= static_cast<long>(sizeof(Elf64Ehdr))) {
        fclose(f);
        return false;
    }
    data->resize(static_cast<size_t>(sz));
    const bool ok = fread(data->data(), 1, data->size(), f) == data->size();
    fclose(f);
    if (!ok) return false;

    Elf64Ehdr eh{};
    memcpy(&eh, data->data(), sizeof(eh));
    if (memcmp(eh.e_ident, "\x7f""ELF", 4) != 0 || eh.e_machine != kEmAarch64) return false;

    size_t max_end = 0;
    for (uint16_t i = 0; i < eh.e_phnum; ++i) {
        Elf64Phdr ph{};
        memcpy(&ph, data->data() + eh.e_phoff + size_t(i) * eh.e_phentsize, sizeof(ph));
        if (ph.p_type != kPtLoad) continue;
        if (ph.p_vaddr + ph.p_memsz > max_end) max_end = ph.p_vaddr + ph.p_memsz;
    }
    if (max_end == 0) return false;
    std::vector<uint8_t> mapped(max_end, 0);
    ranges->clear();
    for (uint16_t i = 0; i < eh.e_phnum; ++i) {
        Elf64Phdr ph{};
        memcpy(&ph, data->data() + eh.e_phoff + size_t(i) * eh.e_phentsize, sizeof(ph));
        if (ph.p_type != kPtLoad) continue;
        if (ph.p_offset + ph.p_filesz > data->size()) return false;
        memcpy(mapped.data() + ph.p_vaddr, data->data() + ph.p_offset, ph.p_filesz);
        ranges->push_back({ph.p_vaddr, ph.p_vaddr + ph.p_memsz, (ph.p_flags & kPfX) != 0});
    }
    *data = std::move(mapped);
    return !ranges->empty();
}

void VerifyNegativeInputs() {
    IconHighlightImage empty{};
    const char* why = nullptr;
    Arm64DartEntryIndex idx_empty(empty);
    assert(!ResolvePadRecents(idx_empty, &why));
    assert(why != nullptr);

    std::vector<uint8_t> junk(4096, 0x1f);
    IconHighlightRange r{0, junk.size(), true};
    IconHighlightImage img{junk.data(), junk.size(), &r, 1};
    Arm64DartEntryIndex idx_junk(img);
    why = nullptr;
    assert(!ResolvePadRecents(idx_junk, &why));
    assert(why != nullptr);
}

}  // namespace

int main(int argc, char** argv) {
    VerifyNegativeInputs();
    if (argc < 2) {
        printf("Negative checks passed (pass ELF paths to verify fixtures)\n");
        return 0;
    }
    int resolved = 0;
    int failed = 0;
    for (int i = 1; i < argc; ++i) {
        const char* path = argv[i];
        bool expect_fail = false;
        if (path[0] == '!') {
            expect_fail = true;
            ++path;
        }
        std::vector<uint8_t> mem;
        std::vector<IconHighlightRange> ranges;
        assert(LoadElfExec(path, &mem, &ranges));
        IconHighlightImage im{mem.data(), mem.size(), ranges.data(), ranges.size()};
        Arm64DartEntryIndex idx(im);
        const char* why = nullptr;
        const PadRecentsSites sites = ResolvePadRecents(idx, &why);
        if (expect_fail) {
            if (sites) {
                fprintf(stderr, "UNEXPECTED MATCH on %s\n", path);
                ++failed;
                continue;
            }
            printf("REJECTED (expected): %s (%s)\n", path, why ? why : "");
            continue;
        }
        if (!sites) {
            fprintf(stderr, "FAILED %s: %s\n", path, why ? why : "unknown");
            ++failed;
            continue;
        }

        if (strstr(path, "/1675/")) {
            assert(sites.branch_count == 59 && sites.store_count == 3);
            const auto& gate = sites.branches[7];
            assert(gate.word == 0x37200481 && gate.target == gate.site + 0x90);
            const size_t allocator = kh::arm64::DecodeBranch26(im, gate.site + 0x58);
            assert(allocator);
            mem[allocator + 1] ^= 0x20;
            assert(!ResolvePadRecents(Arm64DartEntryIndex(im), &why));
            mem[allocator + 1] ^= 0x20;
            for (size_t delta : {0x58, 0x64, 0x74, 0x80, 0x8c, 0x90}) {
                mem[gate.site + delta] ^= 1;
                assert(!ResolvePadRecents(Arm64DartEntryIndex(im), &why));
                mem[gate.site + delta] ^= 1;
            }
        }
        // Collect all patched instruction addresses and ensure zero duplicates.
        std::unordered_set<size_t> pr_sites;
        auto add_unique = [&](size_t addr, const char* label) {
            if (addr == 0u || !pr_sites.insert(addr).second) {
                fprintf(stderr, "DUPLICATE/ZERO SITE %s (0x%zx) on %s\n", label, addr, path);
                abort();
            }
        };
        add_unique(sites.screen_aware.site, "screen_aware");
        add_unique(sites.sync_recents_start, "sync_recents_start");
        add_unique(sites.sync_refresh_recents, "sync_refresh_recents");
        add_unique(sites.sync_cancel_fallback, "sync_cancel_fallback");
        add_unique(sites.mem_info_coords, "mem_info_coords");
        add_unique(sites.mem_info_side, "mem_info_side");
        add_unique(sites.pad_ovl_vis, "pad_ovl_vis");
        add_unique(sites.fold_clear_gate.site, "fold_clear_gate");
        add_unique(sites.fold_clear_coords, "fold_clear_coords");
        add_unique(sites.recents_dock_hide.site, "recents_dock_hide");
        for (size_t b = 0; b < sites.branch_count; ++b) {
            add_unique(sites.branches[b].site, "branch_site");
        }
        for (size_t s = 0; s < sites.store_count; ++s) {
            add_unique(sites.stores[s].site, "store_site");
        }

        // Verify zero overlap with ResolvePadDock when Pad Dock resolves on this image.
        const PadDockSites dock = ResolvePadDock(idx);
        if (dock) {
            std::vector<size_t> dock_sites = {
                dock.ctrl_to, dock.compute_show, dock.show_normal, dock.dispatch_tbnz,
                dock.hs_is_pad, dock.dc_is_pad, dock.is_pad_hotseat, dock.large_dock_item,
                dock.item_spacing, dock.recommend_max, dock.show_search, dock.show_xiaoai,
                dock.mount_closing, dock.mount_normal,
                dock.handle_down, dock.build_tag, dock.start_app, dock.start_app_pre,
                dock.cell_width_fold, dock.cell_width_pad, dock.cancel_uninstall,
                dock.calc_height, dock.calc_hpad, dock.calc_pre, dock.calc_widen,
                dock.calc_scaled_icon, dock.margin_bottom, dock.pair_in_dock,
                dock.handle_pan_down, dock.ovl_hs_type, dock.ovl_hs_skip,
            };
            if (dock.check_tasks_changed != 0u) dock_sites.push_back(dock.check_tasks_changed);
            if (dock.hit_test != 0u) dock_sites.push_back(dock.hit_test);
            if (dock.floating) {
                dock_sites.push_back(dock.floating.addon_init);
                dock_sites.push_back(dock.floating.create_window);
                dock_sites.push_back(dock.floating.safe_area);
                dock_sites.push_back(dock.floating.skip_pre_start);
                dock_sites.push_back(dock.floating.start_app_mode);
                dock_sites.push_back(dock.floating.dock_exists);
                dock_sites.push_back(dock.floating.has_floating);
                dock_sites.push_back(dock.floating.track_anim);
                dock_sites.push_back(dock.floating.qs_horiz);
                dock_sites.push_back(dock.floating.qs_set);
                dock_sites.push_back(dock.floating.dock_gest);
                dock_sites.push_back(dock.floating.tap_down);
                dock_sites.push_back(dock.floating.start_gest);
                if (dock.floating.non_gest != 0u) dock_sites.push_back(dock.floating.non_gest);
                if (dock.floating.vel_enabled != 0u) dock_sites.push_back(dock.floating.vel_enabled);
            }
            for (size_t ds : dock_sites) {
                if (pr_sites.count(ds) != 0u) {
                    fprintf(stderr, "OVERLAP WITH PAD DOCK at 0x%zx on %s\n", ds, path);
                    abort();
                }
            }
        }

        // Fail-closed mutation probes on required sites (including MemoryInfo placement,
        // landscape Recents adaptation, DesktopState#GestureHolding & setNavigationBarBackground).
        std::vector<size_t> probes = {
            sites.screen_aware.site,
            sites.sync_recents_start,
            sites.sync_refresh_recents,
            sites.sync_cancel_fallback,
            sites.mem_info_coords,
            sites.mem_info_side,
            sites.pad_ovl_vis,
            sites.fold_clear_gate.site,
            sites.fold_clear_coords,
            sites.recents_dock_hide.site,
            sites.branches[0].site,
            sites.branches[9].site,   // _buildFoldDockClearContainer#mount
            sites.branches[12].site,  // DesktopState#GestureHolding
            sites.branches[13].site,  // setNavigationBarBackground
            sites.branches[sites.branch_count / 2u].site,
            sites.stores[0].site,
        };
        for (size_t probe : probes) {
            uint32_t saved = 0u;
            memcpy(&saved, mem.data() + probe, 4u);
            uint32_t zero = 0u;
            memcpy(mem.data() + probe, &zero, 4u);
            Arm64DartEntryIndex idx_bad(im);
            const char* bad_why = nullptr;
            const PadRecentsSites bad = ResolvePadRecents(idx_bad, &bad_why);
            memcpy(mem.data() + probe, &saved, 4u);
            if (bad) {
                fprintf(stderr, "MUTATION DID NOT FAIL CLOSED at 0x%zx on %s\n", probe, path);
                abort();
            }
        }

        ++resolved;
        const uint32_t rc_slot = sites.rc_static_ldr ? (((sites.rc_static_ldr >> 10u) & 0xfffu) * 8u) : 0u;
        printf("OK: %s (total=%zu branches=%zu stores=%zu rc_slot=0x%x screen_aware=0x%zx refresh_lt=0x%zx "
               "sync=[0x%zx,0x%zx,0x%zx])\n",
               path, pr_sites.size(), sites.branch_count, sites.store_count, rc_slot,
               sites.screen_aware.site, sites.refresh_layout_type,
               sites.sync_recents_start, sites.sync_refresh_recents, sites.sync_cancel_fallback);
    }
    if (failed != 0) {
        fprintf(stderr, "FAILED %d fixture(s) (%d resolved)\n", failed, resolved);
        return 1;
    }
    printf("All %d Pad Recents fixture contracts verified\n", resolved);
    return 0;
}
