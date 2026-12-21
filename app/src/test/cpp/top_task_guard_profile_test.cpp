// SPDX-License-Identifier: Apache-2.0
// Host verification of ResolveTopTaskGuard against libapp_launcher.so fixtures and negative inputs.
#include "top_task_guard.h"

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
constexpr uint32_t kPfR = 4;
constexpr uint32_t kPfX = 1;

bool LoadElf(const char* path, std::vector<uint8_t>* data,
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
        if (ph.p_type != kPtLoad || (ph.p_flags & kPfR) == 0 || ph.p_memsz == 0) continue;
        if (ph.p_vaddr + ph.p_memsz > max_end) max_end = ph.p_vaddr + ph.p_memsz;
    }
    if (max_end == 0) return false;
    std::vector<uint8_t> mapped(max_end, 0);
    ranges->clear();
    for (uint16_t i = 0; i < eh.e_phnum; ++i) {
        Elf64Phdr ph{};
        memcpy(&ph, data->data() + eh.e_phoff + size_t(i) * eh.e_phentsize, sizeof(ph));
        if (ph.p_type != kPtLoad || (ph.p_flags & kPfR) == 0 || ph.p_memsz == 0) continue;
        if (ph.p_offset + ph.p_filesz > data->size()) return false;
        memcpy(mapped.data() + ph.p_vaddr, data->data() + ph.p_offset, ph.p_filesz);
        ranges->push_back({ph.p_vaddr, ph.p_vaddr + ph.p_memsz, (ph.p_flags & kPfX) != 0});
    }
    *data = std::move(mapped);
    return !ranges->empty();
}

uint32_t ReadWord(const std::vector<uint8_t>& mem, size_t at) {
    uint32_t w = 0u;
    memcpy(&w, mem.data() + at, sizeof(w));
    return w;
}

void WriteWord(std::vector<uint8_t>& mem, size_t at, uint32_t w) {
    memcpy(mem.data() + at, &w, sizeof(w));
}

size_t DecodeBl(const std::vector<uint8_t>& mem, size_t pc) {
    const uint32_t w = ReadWord(mem, pc);
    assert((w >> 26) == 0x25u);
    const int32_t delta = static_cast<int32_t>(w << 6) >> 4;
    return static_cast<size_t>(static_cast<int64_t>(pc) + delta);
}

void VerifyNegativeInputs() {
    IconHighlightImage empty{};
    TopTaskGuardProfile out{};
    const char* why = nullptr;
    assert(!ResolveTopTaskGuard(empty, &out, &why));
    assert(why != nullptr && !out);

    std::vector<uint8_t> junk(4096, 0x1f);
    IconHighlightRange r{0, junk.size(), true};
    IconHighlightImage img{junk.data(), junk.size(), &r, 1};
    why = nullptr;
    assert(!ResolveTopTaskGuard(img, &out, &why));
    assert(why != nullptr && !out);
}

}  // namespace

int main(int argc, char** argv) {
    VerifyNegativeInputs();
    if (argc < 2) {
        printf("Negative checks passed (pass libapp_launcher.so paths to verify fixtures)\n");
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
        assert(LoadElf(path, &mem, &ranges));
        IconHighlightImage im{mem.data(), mem.size(), ranges.data(), ranges.size()};
        TopTaskGuardProfile profile{};
        const char* why = nullptr;
        const bool ok = ResolveTopTaskGuard(im, &profile, &why);
        if (expect_fail) {
            if (ok || profile) {
                fprintf(stderr, "UNEXPECTED MATCH on %s\n", path);
                return 1;
            }
            printf("REJECTED (expected): %s (%s)\n", path, why ? why : "");
            continue;
        }
        if (!ok || !profile) {
            fprintf(stderr, "FAILED %s: %s\n", path, why ? why : "unknown");
            return 1;
        }
        assert(profile.expected_word == 0xb9403e88u);
        assert(ReadWord(mem, profile.overwrite_site) == profile.expected_word);
        assert(ReadWord(mem, profile.unlock_drop_target) == 0x2a1303e0u);

        // Mutation probes: corrupting overwrite site, unlock tail, drop_in_place, or string anchor must fail closed.
        const size_t drop_fn = DecodeBl(mem, profile.overwrite_site + 0x18u);
        for (size_t probe : {profile.overwrite_site, profile.unlock_drop_target,
                             drop_fn + 0x14u, drop_fn + 0x28u}) {
            const uint32_t saved = ReadWord(mem, probe);
            WriteWord(mem, probe, 0xd503201fu);  // nop
            TopTaskGuardProfile bad{};
            const char* bad_why = nullptr;
            assert(!ResolveTopTaskGuard(im, &bad, &bad_why));
            assert(!bad && bad_why != nullptr);
            WriteWord(mem, probe, saved);
        }

        // Corrupt unique cross-display string anchor -> must fail closed.
        const char needle[] = "cross-display task returned to main display";
        size_t str_pos = 0u;
        for (const auto& r : ranges) {
            if (r.executable) continue;
            for (size_t p = r.begin; p + sizeof(needle) - 1u <= r.end; ++p) {
                if (memcmp(mem.data() + p, needle, sizeof(needle) - 1u) == 0) {
                    str_pos = p;
                    break;
                }
            }
        }
        assert(str_pos != 0u);
        const uint8_t saved_ch = mem[str_pos];
        mem[str_pos] = 'X';
        {
            TopTaskGuardProfile bad{};
            const char* bad_why = nullptr;
            assert(!ResolveTopTaskGuard(im, &bad, &bad_why));
            assert(!bad && bad_why != nullptr);
        }
        mem[str_pos] = saved_ch;

        // Re-verify clean resolution after restoring all probes.
        TopTaskGuardProfile restored{};
        assert(ResolveTopTaskGuard(im, &restored, &why));
        assert(restored.overwrite_site == profile.overwrite_site);
        assert(restored.unlock_drop_target == profile.unlock_drop_target);

        ++resolved;
        printf("OK: %s (site=0x%zx unlock=0x%zx)\n",
               path, profile.overwrite_site, profile.unlock_drop_target);
    }
    printf("All %d TopTaskGuard fixture contracts verified\n", resolved);
    return 0;
}
