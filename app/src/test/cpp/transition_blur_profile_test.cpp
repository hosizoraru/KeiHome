// SPDX-License-Identifier: Apache-2.0
#include "transition_blur.h"
#include <cassert>
#include <cstdio>
#include <vector>

static TransitionBlurSites resolve(const std::vector<uint8_t>& bytes, bool indexed) {
    IconHighlightRange range{0, bytes.size(), true};
    IconHighlightImage im{bytes.data(), bytes.size(), &range, 1};
    return ResolveTransitionBlur(Arm64DartEntryIndex(im, indexed ? Arm64DartEntryIndex::kMaxEntries : 0));
}

int main(int argc, char** argv) {
    assert(argc > 1);
    for (int i = 1; i < argc; ++i) {
        FILE* file = fopen(argv[i], "rb");
        assert(file);
        fseek(file, 0, SEEK_END);
        std::vector<uint8_t> b(ftell(file));
        rewind(file);
        assert(fread(b.data(), 1, b.size(), file) == b.size());
        fclose(file);
        const auto s = resolve(b, true);
        const auto fallback = resolve(b, false);
        assert(s.folder == fallback.folder && s.drawer == fallback.drawer && s.drawerIdle == fallback.drawerIdle);
        printf("%s folder=%zx drawer=%zx\n", argv[i], s.folder, s.drawer);
        if (strstr(argv[i], "/1675/")) {
            const uint32_t anchor[] = {0x540000a1, 0xb8423041, 0x8b1c8021,
                                       0xaa0103e9, 0x14000002, 0xaa0103e9};
            size_t hits = 0;
            for (size_t pc = 0x488; pc + sizeof(anchor) <= b.size(); pc += 4) {
                if (memcmp(b.data() + pc, anchor, sizeof(anchor))) continue;
                b[pc + 5] ^= 0x40;
                const auto changed = resolve(b, true);
                b[pc + 5] ^= 0x40;
                if (changed.drawerIdle) continue;
                assert(changed.folder == s.folder && changed.drawer == s.drawer);
                ++hits;
            }
            assert(hits == 1);
        }
        if (strstr(argv[i], "/1029/")) {
            // The tag and optional cache key are distinct fields.
            constexpr size_t tagLoad = 0x13e3b84 + 0x488;
            assert(b.size() >= tagLoad + 4);
            b[tagLoad + 1] ^= 0x40;
            const auto changed = resolve(b, true);
            assert(!changed.drawerIdle && changed.folder == s.folder && changed.drawer == s.drawer);
            b[tagLoad + 1] ^= 0x40;
        }
        if (strstr(argv[i], "/1029/") || strstr(argv[i], "/1036/") || strstr(argv[i], "/0343/") ||
            strstr(argv[i], "/0344/") || strstr(argv[i], "/1052/") || strstr(argv[i], "/1675/")) {
            assert(s.folder && s.drawer && s.drawerIdle);
            for (size_t delta : {0, 4, 8}) {
                b[s.drawerIdle + delta] ^= 1;
                auto bad = resolve(b, true);
                assert(!bad.drawerIdle && bad.drawer == s.drawer && bad.folder == s.folder);
                b[s.drawerIdle + delta] ^= 1;
            }
            // Skipping the BL is valid only with an intact return sequence.
            for (size_t delta : {0, 8, 12, 16}) {
                b[s.folder + delta] ^= 1;
                const auto bad = resolve(b, true);
                assert(!bad.folder && bad.drawer == s.drawer);
                b[s.folder + delta] ^= 1;
            }
            b[s.drawer + 7] ^= 0x80;
            const auto drawerBad = resolve(b, true);
            assert(!drawerBad.drawer && drawerBad.folder == s.folder);
            b[s.drawer + 7] ^= 0x80;
            const auto copy = b;
            b.insert(b.end(), copy.begin(), copy.end());
            const auto duplicate = resolve(b, true);
            assert(!duplicate.folder && !duplicate.drawer && !duplicate.drawerIdle);
        }
    }
}
