// SPDX-License-Identifier: Apache-2.0
// Host verification of ResolvePadDock against extracted libapp.so fixtures and negative inputs.
#include "pad_dock.h"

#include <assert.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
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
    assert(!ResolvePadDockRecentMax(idx_empty, &why));
    assert(why != nullptr);
    why = nullptr;
    assert(!ResolvePadDock(idx_empty, &why));
    assert(why != nullptr);

    std::vector<uint8_t> junk(4096, 0x1f);
    IconHighlightRange r{0, junk.size(), true};
    IconHighlightImage img{junk.data(), junk.size(), &r, 1};
    Arm64DartEntryIndex idx_junk(img);
    why = nullptr;
    assert(!ResolvePadDockRecentMax(idx_junk, &why));
    assert(why != nullptr);
    why = nullptr;
    assert(!ResolvePadDock(idx_junk, &why));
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
        const char* floating_why = nullptr;
        const PadDockSites sites = ResolvePadDock(idx, &why, &floating_why);
        const auto recent = ResolvePadDockRecentMax(idx);
        assert(recent);
        const bool has_hash = !strstr(path, "/7722/") && !strstr(path, "/pad-5490/");
        assert((recent.check_tasks_changed != 0u) == has_hash);
        const bool x3 = strstr(path, "/1029/") || strstr(path, "/1032/") ||
                        strstr(path, "/1036/") || strstr(path, "/1383/") || strstr(path, "/poco-1383/") ||
                        strstr(path, "/1052/") || strstr(path, "/1675/");
        assert(recent.check_tasks_word == (has_hash ? (x3 ? 0xaa0003e3u : 0xaa0003e2u) : 0u));
        for (size_t probe : {recent.recommend_max, recent.check_tasks_changed}) {
            if (!probe) continue;
            mem[probe] ^= 1u;
            const auto mutated = ResolvePadDockRecentMax(Arm64DartEntryIndex(im));
            if (probe == recent.recommend_max) assert(!mutated);
            else assert(mutated && !mutated.check_tasks_changed && !mutated.check_tasks_word);
            mem[probe] ^= 1u;
        }
        if (expect_fail) {
            if (sites) {
                fprintf(stderr, "UNEXPECTED MATCH on %s\n", path);
                return 1;
            }
            printf("REJECTED (expected): %s (%s)\n", path, why ? why : "");
        } else {
            if (!sites) {
                fprintf(stderr, "FAILED %s: %s\n", path, why ? why : "unknown");
                return 1;
            }
            if (!sites.floating) {
                fprintf(stderr, "FAILED FLOATING %s: %s\n", path,
                        floating_why ? floating_why : "unknown");
                return 1;
            }
            const bool expanded = strstr(path, "/1675/");
            assert(sites.mount_normal_word == (expanded ? 0x37200381u : 0x37200361u));
            assert(sites.mount_normal_skip == sites.mount_normal + (expanded ? 0x70u : 0x6cu));
            // Swap the two legal encodings: the destination must still be a valid join.
            mem[sites.mount_normal] ^= 0xe0;
            assert(!ResolvePadDock(Arm64DartEntryIndex(im), &why, &floating_why));
            mem[sites.mount_normal] ^= 0xe0;
            const auto& b = sites.floating;
            assert((b.dc_slot_word & 0xffc003ffu) == 0xf9400210u);
            assert(b.hr_field_word == 0xb84d7210u || b.hr_field_word == 0xb84d3210u);
            assert(b.rx_val_word == 0xb8413210u && b.rot_field_word == 0xb8447210u);
            assert(b.tracker_field_word == 0xb8417210u && b.dims_field_word == 0xb8427210u);
            assert(b.HasIdleGuard());
            assert((b.lmc_slot_word & 0xffc003ffu) == 0xf9400210u);
            assert(b.laptop_field_word == 0xb847b210u || b.laptop_field_word == 0xb8477210u ||
                   b.laptop_field_word == 0xb8473210u || b.laptop_field_word == 0xb846f210u);
            assert(b.draw_fv_field_word == 0xb846b210u || b.draw_fv_field_word == 0xb845f210u);
            assert(b.set_alpha_word == 0xfc5f83a0u || b.set_alpha_word == 0xfc5d03a0u);
            // Verify zero patch-site overlap among all resolved Phase A + Phase B sites.
            std::vector<size_t> all = {
                sites.ctrl_to, sites.compute_show, sites.show_normal, sites.dispatch_tbnz,
                sites.hs_is_pad, sites.dc_is_pad, sites.is_pad_hotseat, sites.large_dock_item,
                sites.item_spacing, sites.recommend_max, sites.show_search, sites.show_xiaoai,
                sites.mount_closing, sites.mount_normal,
                sites.handle_down, sites.build_tag, sites.start_app, sites.start_app_pre,
                sites.cell_width_fold, sites.cell_width_pad, sites.cancel_uninstall,
                sites.calc_pre, sites.calc_widen, sites.calc_height, sites.calc_hpad,
                sites.calc_scaled_icon,
                sites.handle_pan_down, sites.ovl_hs_type, sites.ovl_hs_skip,
                sites.margin_bottom, sites.pair_in_dock,
                sites.floating.addon_init, sites.floating.create_window, sites.floating.safe_area,
                sites.floating.skip_pre_start, sites.floating.start_app_mode,
                sites.floating.dock_exists, sites.floating.has_floating, sites.floating.track_anim,
                sites.floating.qs_horiz, sites.floating.qs_set, sites.floating.dock_gest,
                sites.floating.tap_down, sites.floating.start_gest,
                sites.floating.create_win_hidden, sites.floating.close_win_hidden,
                sites.floating.set_alpha_hidden, sites.floating.draw_frame_hidden,
            };
            size_t phase_a_n = 31u;
            size_t phase_b_n = 17u;
            assert(sites.recommend_max == recent.recommend_max);
            assert(sites.check_tasks_changed == recent.check_tasks_changed);
            assert(sites.check_tasks_word == recent.check_tasks_word);
            if (has_hash) {
                all.push_back(sites.check_tasks_changed);
                ++phase_a_n;
            }
            if (sites.hit_test != 0u) {
                all.push_back(sites.hit_test);
                ++phase_a_n;
            }
            if (sites.floating.non_gest != 0u) {
                all.push_back(sites.floating.non_gest);
                ++phase_b_n;
            }
            if (sites.floating.vel_enabled != 0u) {
                all.push_back(sites.floating.vel_enabled);
                ++phase_b_n;
            }
            for (size_t a = 0; a < all.size(); ++a) {
                for (size_t b = a + 1; b < all.size(); ++b) {
                    assert(all[a] != all[b]);
                }
            }
            // Corrupting a Phase A site word must cause fail-closed rejection.
            for (size_t probe : {sites.item_spacing, sites.mount_normal,
                                 sites.handle_down, sites.cell_width_pad,
                                 sites.calc_pre, sites.calc_widen, sites.calc_height,
                                 sites.calc_hpad, sites.calc_scaled_icon,
                                 sites.handle_pan_down, sites.ovl_hs_skip,
                                 sites.margin_bottom, sites.pair_in_dock}) {
                uint32_t saved = 0;
                memcpy(&saved, mem.data() + probe, 4);
                uint32_t zero = 0u;
                memcpy(mem.data() + probe, &zero, 4);
                Arm64DartEntryIndex idx_bad(im);
                const char* bad_why = nullptr;
                assert(!ResolvePadDock(idx_bad, &bad_why));
                memcpy(mem.data() + probe, &saved, 4);
            }
            // Corrupting a Phase B site must fail-close Floating ONLY while keeping Phase A valid.
            for (size_t probe : {sites.floating.addon_init, sites.floating.create_window,
                                 sites.floating.safe_area, sites.floating.start_app_mode,
                                 sites.floating.has_floating, sites.floating.qs_horiz,
                                 sites.floating.qs_set, sites.floating.dock_gest,
                                 sites.floating.tap_down - 4u, sites.floating.tap_down,
                                 sites.floating.tap_down + 8u, sites.floating.tap_down + 16u,
                                 sites.floating.start_gest - 8u, sites.floating.start_gest - 4u,
                                 sites.floating.start_gest, sites.floating.start_gest + 12u,
                                 sites.floating.apply_density_ret + 4u, sites.floating.dock_gest + 8u}) {
                uint32_t saved = 0;
                memcpy(&saved, mem.data() + probe, 4);
                uint32_t zero = 0u;
                memcpy(mem.data() + probe, &zero, 4);
                Arm64DartEntryIndex idx_bad(im);
                const char* bad_why = nullptr;
                const char* bad_fwhy = nullptr;
                const PadDockSites partial = ResolvePadDock(idx_bad, &bad_why, &bad_fwhy);
                assert(partial);
                assert(!partial.floating);
                assert(bad_fwhy != nullptr);
                memcpy(mem.data() + probe, &saved, 4);
            }
            // Corrupting any optional B16..B19 idle-guard site must atomically fail-close ONLY
            // the idle-guard subgroup while keeping both Phase A and Phase B (B1..B15) valid.
            for (size_t probe : {sites.floating.create_win_hidden,
                                 sites.floating.close_win_hidden,
                                 sites.floating.set_alpha_hidden,
                                 sites.floating.draw_frame_hidden,
                                 sites.floating.draw_frame_hidden + 8u,
                                 sites.floating.draw_frame_composite + 4u}) {
                uint32_t saved = 0;
                memcpy(&saved, mem.data() + probe, 4);
                uint32_t zero = 0u;
                memcpy(mem.data() + probe, &zero, 4);
                Arm64DartEntryIndex idx_bad(im);
                const char* bad_why = nullptr;
                const char* bad_fwhy = nullptr;
                const PadDockSites partial = ResolvePadDock(idx_bad, &bad_why, &bad_fwhy);
                assert(partial);
                assert(partial.floating);
                assert(!partial.floating.HasIdleGuard());
                assert(partial.floating.create_win_hidden == 0u &&
                       partial.floating.close_win_hidden == 0u &&
                       partial.floating.set_alpha_hidden == 0u &&
                       partial.floating.draw_frame_hidden == 0u);
                memcpy(mem.data() + probe, &saved, 4);
            }
            // Identical GestureSource pool loads at B15 must also fail-close Phase B.
            {
                uint32_t saved_norm[2]{};
                memcpy(saved_norm, mem.data() + sites.floating.start_gest + 16u, 8);
                memcpy(mem.data() + sites.floating.start_gest + 16u,
                       mem.data() + sites.floating.start_gest + 4u, 8);
                Arm64DartEntryIndex idx_dup(im);
                const char* dup_why = nullptr;
                const char* dup_fwhy = nullptr;
                const PadDockSites partial = ResolvePadDock(idx_dup, &dup_why, &dup_fwhy);
                assert(partial);
                assert(!partial.floating);
                assert(dup_fwhy != nullptr);
                memcpy(mem.data() + sites.floating.start_gest + 16u, saved_norm, 8);
            }

            ++resolved;
            printf("OK: %s (sites=%zu floating=%zu ctrl=0x%zx b1=0x%zx b9=0x%zx b11=0x%zx b12=0x%zx b13=0x%zx)\n",
                   path, phase_a_n, phase_b_n, sites.ctrl_to, sites.floating.addon_init,
                   sites.floating.qs_horiz, sites.floating.non_gest, sites.floating.vel_enabled,
                   sites.floating.dock_gest);
        }
    }
    printf("All %d Pad Dock fixture contracts verified\n", resolved);
    return 0;
}
