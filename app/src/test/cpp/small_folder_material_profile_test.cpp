// SPDX-License-Identifier: Apache-2.0
#include "small_folder_material.h"
#include <cassert>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <vector>

int main(int argc, char** argv) {
    assert(argc > 1);
    for (int i = 1; i < argc; ++i) {
        std::ifstream input(argv[i], std::ios::binary | std::ios::ate);
        assert(input && input.tellg() > 0);
        std::vector<uint8_t> bytes(input.tellg());
        input.seekg(0);
        assert(input.read(reinterpret_cast<char*>(bytes.data()), bytes.size()));
        const auto u16 = [&](size_t at) { uint16_t n; memcpy(&n, bytes.data() + at, 2); return n; };
        const auto u32 = [&](size_t at) { uint32_t n; memcpy(&n, bytes.data() + at, 4); return n; };
        const auto u64 = [&](size_t at) { uint64_t n; memcpy(&n, bytes.data() + at, 8); return n; };
        std::vector<IconHighlightRange> ranges;
        for (size_t i = 0; i < u16(56); ++i) {
            const size_t ph = size_t(u64(32)) + i * 56;
            if (u32(ph) != 1 || !(u32(ph + 4) & 4) || !u64(ph + 40)) continue;
            const size_t begin = size_t(u64(ph + 16)), end = begin + size_t(u64(ph + 40));
            if (u64(ph + 8) != begin || end > bytes.size()) return 2;
            ranges.push_back({begin, end, bool(u32(ph + 4) & 1)});
        }
        const IconHighlightImage image{bytes.data(), bytes.size(), ranges.data(), ranges.size()};
        Arm64DartEntryIndex index(image);
        IconHighlightProfile icon{};
        const bool pad = strstr(argv[i], "/pad-5490/");
        assert(ResolveIconHighlight(image, &icon, nullptr, &index) == !pad);
        if (!pad) assert(VerifyIconHighlightTarget(image, icon));
        SmallFolderMaterial p{};
        const bool legacy = strstr(argv[i], "/7722/") || strstr(argv[i], "/8593/") ||
                strstr(argv[i], "/8602/") || strstr(argv[i], "/8604/") || strstr(argv[i], "/8607/");
        assert(ResolveSmallFolderMaterial(index, &p) == (!legacy && !pad));
        if (!strstr(argv[i], "/1675/")) continue;
        assert(p.background && p.build);
        const size_t entry = p.background - 112;
        for (size_t delta : {120, 392, 408, 416, 436, 448, 452, 480, 500, 508, 520}) {
            bytes[entry + delta] ^= 1;
            SmallFolderMaterial bad{};
            assert(!ResolveSmallFolderMaterial(index, &bad) && !bad.background);
            bytes[entry + delta] ^= 1;
        }
        // Relocate just the indexed flag, preserving the load and both arms.
        bytes[entry + 404] ^= 0x80;
        SmallFolderMaterial relocated{};
        assert(ResolveSmallFolderMaterial(index, &relocated));
        assert(relocated.background == p.background && relocated.build == p.build);
    }
    printf("Verified %d icon highlight and small folder fixtures\n", argc - 1);
}
