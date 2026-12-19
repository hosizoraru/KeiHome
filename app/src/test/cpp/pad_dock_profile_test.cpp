// SPDX-License-Identifier: Apache-2.0
// Host verification of ResolvePadDock against extracted libapp.so fixtures and negative inputs.
#include "pad_dock.h"

#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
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
    assert(!ResolvePadDock(idx_empty, &why));
    assert(why != nullptr);

    std::vector<uint8_t> junk(4096, 0x1f);
    IconHighlightRange r{0, junk.size(), true};
    IconHighlightImage img{junk.data(), junk.size(), &r, 1};
    Arm64DartEntryIndex idx_junk(img);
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
            // Verify zero patch-site overlap among all resolved Phase A + Phase B sites (31 or 32).
            std::vector<size_t> all = {
                sites.ctrl_to, sites.compute_show, sites.show_normal, sites.dispatch_tbnz,
                sites.hs_is_pad, sites.dc_is_pad, sites.is_pad_hotseat, sites.large_dock_item,
                sites.item_spacing, sites.recommend_max, sites.show_search, sites.show_xiaoai,
                sites.mount_closing, sites.mount_normal,
                sites.handle_down, sites.build_tag, sites.start_app, sites.start_app_pre,
                sites.cell_width_fold, sites.cell_width_pad, sites.cancel_uninstall,
                sites.calc_height, sites.calc_hpad,
                sites.floating.addon_init, sites.floating.create_window, sites.floating.safe_area,
                sites.floating.skip_pre_start, sites.floating.start_app_mode,
                sites.floating.dock_exists, sites.floating.has_floating, sites.floating.track_anim,
            };
            if (sites.hit_test != 0u) all.push_back(sites.hit_test);
            for (size_t a = 0; a < all.size(); ++a) {
                for (size_t b = a + 1; b < all.size(); ++b) {
                    assert(all[a] != all[b]);
                }
            }
            // Corrupting a Phase A site word must cause fail-closed rejection.
            for (size_t probe : {sites.item_spacing, sites.mount_normal,
                                 sites.handle_down, sites.cell_width_pad, sites.calc_height}) {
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
                                 sites.floating.has_floating}) {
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

            ++resolved;
            printf("OK: %s (sites=%zu floating=8 ctrl=0x%zx b1=0x%zx b5=0x%zx)\n",
                   path, all.size() - 8u, sites.ctrl_to, sites.floating.addon_init,
                   sites.floating.start_app_mode);
        }
    }
    printf("All %d Pad Dock fixture contracts verified\n", resolved);
    return 0;
}
