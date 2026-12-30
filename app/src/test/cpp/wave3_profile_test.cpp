// SPDX-License-Identifier: Apache-2.0
// Host verification of ResolveMamlHdScale and ResolveSearchCapsule against
// extracted libapp.so fixtures and negative inputs.
#include "maml_hd_scale.h"
#include "search_capsule.h"

#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <vector>

namespace {
#define CHECK(cond, ...) \
    do { \
        if (!(cond)) { \
            fprintf(stderr, "FAIL: " __VA_ARGS__); \
            fputc('\n', stderr); \
            exit(1); \
        } \
    } while (0)

struct LoadedElf {
    std::vector<uint8_t> bytes;
    std::vector<IconHighlightRange> ranges;
    IconHighlightImage View() const {
        return {bytes.data(), bytes.size(), ranges.data(), ranges.size()};
    }
};

template <typename T>
T Read(const std::vector<uint8_t>& b, size_t off) {
    T v{};
    memcpy(&v, b.data() + off, sizeof(T));
    return v;
}

LoadedElf LoadElf(const char* path) {
    FILE* f = fopen(path, "rb");
    CHECK(f != nullptr, "cannot open %s", path);
    fseek(f, 0, SEEK_END);
    const long n = ftell(f);
    fseek(f, 0, SEEK_SET);
    CHECK(n > 64, "short file %s", path);
    std::vector<uint8_t> file(static_cast<size_t>(n));
    CHECK(fread(file.data(), 1, file.size(), f) == file.size(), "read failed %s", path);
    fclose(f);

    const uint64_t phoff = Read<uint64_t>(file, 32);
    const uint16_t phentsize = Read<uint16_t>(file, 54);
    const uint16_t phnum = Read<uint16_t>(file, 56);
    uint64_t max_vaddr = 0;
    for (uint16_t i = 0; i < phnum; ++i) {
        const size_t p = size_t(phoff) + size_t(i) * phentsize;
        if (Read<uint32_t>(file, p) != 1u) continue;
        const uint64_t vaddr = Read<uint64_t>(file, p + 16);
        const uint64_t memsz = Read<uint64_t>(file, p + 40);
        if (vaddr + memsz > max_vaddr) max_vaddr = vaddr + memsz;
    }
    LoadedElf out{};
    out.bytes.assign(size_t(max_vaddr), 0u);
    for (uint16_t i = 0; i < phnum; ++i) {
        const size_t p = size_t(phoff) + size_t(i) * phentsize;
        if (Read<uint32_t>(file, p) != 1u) continue;
        const uint32_t flags = Read<uint32_t>(file, p + 4);
        const uint64_t offset = Read<uint64_t>(file, p + 8);
        const uint64_t vaddr = Read<uint64_t>(file, p + 16);
        const uint64_t filesz = Read<uint64_t>(file, p + 32);
        const uint64_t memsz = Read<uint64_t>(file, p + 40);
        memcpy(out.bytes.data() + vaddr, file.data() + offset, size_t(filesz));
        out.ranges.push_back({size_t(vaddr), size_t(vaddr + memsz), (flags & 1u) != 0u});
    }
    return out;
}

void CheckOptions() {
    for (uint32_t m = 0u; m <= 3u; ++m) CHECK(ValidMamlHdScaleMode(m), "mode %u valid", m);
    CHECK(!ValidMamlHdScaleMode(4u), "mode 4 invalid");
    CHECK(!ValidMamlHdScaleMode(0xffffffffu), "mode max invalid");
}

void VerifyFixture(const char* path) {
    const bool expect_maml = strstr(path, "/1383/") || strstr(path, "/poco-1383/");
    LoadedElf elf = LoadElf(path);
    const Arm64DartEntryIndex idx(elf.View());

    const char* mhd_why = nullptr;
    const MamlHdScaleSites mhd = ResolveMamlHdScale(idx, &mhd_why);
    if (expect_maml) {
        CHECK(bool(mhd), "%s: expected MamlHdScale match (%s)", path, mhd_why ? mhd_why : "none");
        // Negative corruption test on quiet_mov and root_ret_scaled
        LoadedElf bad = elf;
        const uint32_t nop = 0xd503201fu;
        memcpy(bad.bytes.data() + mhd.quiet_mov, &nop, 4u);
        CHECK(!ResolveMamlHdScale(Arm64DartEntryIndex(bad.View())), "%s: corrupted quiet_mov must fail", path);
        LoadedElf bad2 = elf;
        memcpy(bad2.bytes.data() + mhd.root_ret_scaled, &nop, 4u);
        CHECK(!ResolveMamlHdScale(Arm64DartEntryIndex(bad2.View())), "%s: corrupted root_ret must fail", path);
    } else {
        CHECK(!bool(mhd), "%s: pre-1383 must NOT match MamlHdScale", path);
    }

    const char* sc_why = nullptr;
    const SearchCapsuleSites sc = ResolveSearchCapsule(idx, &sc_why);
    CHECK(bool(sc), "%s: expected SearchCapsule match (%s)", path, sc_why ? sc_why : "none");

    // Negative corruption test: overwrite startGlobalSearchByWindow entry with NOP
    LoadedElf bad_sc = elf;
    const uint32_t nop = 0xd503201fu;
    memcpy(bad_sc.bytes.data() + sc.entry, &nop, 4u);
    CHECK(!ResolveSearchCapsule(Arm64DartEntryIndex(bad_sc.View())), "%s: corrupted sc.entry must fail", path);

    printf("OK %s: mhd=%s(0x%zx,0x%zx,0x%zx) sc=0x%zx\n",
           path, mhd ? "YES" : "no", mhd.root_ret_scaled, mhd.root_ret_full, mhd.quiet_mov, sc.entry);
}
}  // namespace

int main(int argc, char** argv) {
    CheckOptions();
    for (int i = 1; i < argc; ++i) VerifyFixture(argv[i]);
    printf("All %d Wave 3 fixture contracts verified\n", argc - 1);
    return 0;
}
