// SPDX-License-Identifier: Apache-2.0
// Host ASan/UBSan verification of SmallFolderScale and DrawerBackground resolvers across ELF fixtures.
#include "small_folder_scale.h"
#include "drawer_background.h"

#include <assert.h>
#include <stdint.h>
#include <stdio.h>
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

bool LoadElfExec(const char* path, std::vector<uint8_t>* data,
                 std::vector<IconHighlightRange>* ranges) {
    FILE* f = fopen(path, "rb");
    if (!f) return false;
    fseek(f, 0, SEEK_END);
    const long sz = ftell(f);
    fseek(f, 0, SEEK_SET);
    if (sz <= static_cast<long>(sizeof(Elf64Ehdr))) { fclose(f); return false; }
    data->resize(static_cast<size_t>(sz));
    const bool ok = fread(data->data(), 1, data->size(), f) == data->size();
    fclose(f);
    if (!ok) return false;
    Elf64Ehdr eh{};
    memcpy(&eh, data->data(), sizeof(eh));
    if (memcmp(eh.e_ident, "\x7f""ELF", 4) != 0 || eh.e_machine != 183) return false;
    size_t max_end = 0;
    for (uint16_t i = 0; i < eh.e_phnum; ++i) {
        Elf64Phdr ph{};
        memcpy(&ph, data->data() + eh.e_phoff + size_t(i) * eh.e_phentsize, sizeof(ph));
        if (ph.p_type == 1 && ph.p_vaddr + ph.p_memsz > max_end) max_end = ph.p_vaddr + ph.p_memsz;
    }
    if (!max_end) return false;
    std::vector<uint8_t> mapped(max_end, 0);
    ranges->clear();
    for (uint16_t i = 0; i < eh.e_phnum; ++i) {
        Elf64Phdr ph{};
        memcpy(&ph, data->data() + eh.e_phoff + size_t(i) * eh.e_phentsize, sizeof(ph));
        if (ph.p_type != 1) continue;
        memcpy(mapped.data() + ph.p_vaddr, data->data() + ph.p_offset, ph.p_filesz);
        ranges->push_back({ph.p_vaddr, ph.p_vaddr + ph.p_memsz, (ph.p_flags & 1) != 0});
    }
    *data = std::move(mapped);
    return !ranges->empty();
}
}  // namespace

int main(int argc, char** argv) {
    // Validate option boundary checks.
    assert(!ValidSmallFolderScalePct(0));
    assert(!ValidSmallFolderScalePct(84));
    assert(ValidSmallFolderScalePct(85));
    assert(ValidSmallFolderScalePct(100));
    assert(ValidSmallFolderScalePct(115));
    assert(!ValidSmallFolderScalePct(116));

    assert(ValidDrawerBackgroundOptions(0));
    assert(ValidDrawerBackgroundOptions(1));
    assert(!ValidDrawerBackgroundOptions(9u << 1));
    assert(ValidDrawerBackgroundOptions(10u << 1));
    assert(ValidDrawerBackgroundOptions((120u << 1) | 1u));
    assert(!ValidDrawerBackgroundOptions(121u << 1));
    assert(!ValidDrawerBackgroundOptions(0x100u));

    // Negative junk input must fail closed.
    std::vector<uint8_t> junk(4096, 0x1f);
    IconHighlightRange jr{0, junk.size(), true};
    IconHighlightImage jimg{junk.data(), junk.size(), &jr, 1};
    Arm64DartEntryIndex jidx(jimg);
    const char* why = nullptr;
    assert(!ResolveSmallFolderScale(jidx, &why) && why != nullptr);
    why = nullptr;
    assert(!ResolveDrawerBackground(jidx, &why) && why != nullptr);

    int ok_count = 0;
    for (int i = 1; i < argc; ++i) {
        std::vector<uint8_t> mem;
        std::vector<IconHighlightRange> ranges;
        assert(LoadElfExec(argv[i], &mem, &ranges));
        IconHighlightImage im{mem.data(), mem.size(), ranges.data(), ranges.size()};
        Arm64DartEntryIndex idx(im);

        const char* sfs_why = nullptr;
        const auto sfs = ResolveSmallFolderScale(idx, &sfs_why);
        if (!sfs) {
            fprintf(stderr, "FAIL SmallFolderScale %s: %s\n", argv[i], sfs_why ? sfs_why : "");
            return 1;
        }
        const char* dbg_why = nullptr;
        const auto dbg = ResolveDrawerBackground(idx, &dbg_why);
        if (!dbg) {
            fprintf(stderr, "FAIL DrawerBackground %s: %s\n", argv[i], dbg_why ? dbg_why : "");
            return 1;
        }
        // Fail-closed corruption checks.
        auto corrupt = [&](size_t site, bool is_sfs) {
            uint32_t saved = 0, zero = 0;
            memcpy(&saved, mem.data() + site, 4);
            memcpy(mem.data() + site, &zero, 4);
            Arm64DartEntryIndex bad(im);
            if (is_sfs) assert(!ResolveSmallFolderScale(bad));
            else assert(!ResolveDrawerBackground(bad));
            memcpy(mem.data() + site, &saved, 4);
        };
        corrupt(sfs.cal_item_bl, true);
        corrupt(dbg.high_level_tbz, false);
        corrupt(dbg.color_mode_beq, false);
        corrupt(dbg.blur_radius_mul, false);

        printf("OK %s: sfs=0x%zx->0x%zx dbg=(0x%zx,0x%zx,0x%zx)\n",
               argv[i], sfs.cal_item_bl, sfs.strategy_target,
               dbg.high_level_tbz, dbg.color_mode_beq, dbg.blur_radius_mul);
        ++ok_count;
    }
    printf("All %d Wave 2B fixture contracts verified\n", ok_count);
    return 0;
}
