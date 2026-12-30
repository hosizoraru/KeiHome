// SPDX-License-Identifier: Apache-2.0
#include "carousel_idle.h"
#include <cassert>
#include <fstream>
#include <string>
#include <vector>

static CarouselIdleSites resolve(const std::vector<uint8_t>& bytes, bool indexed = true) {
    IconHighlightRange range{0, bytes.size(), true};
    IconHighlightImage image{bytes.data(), bytes.size(), &range, 1};
    return ResolveCarouselIdle(Arm64DartEntryIndex(image, indexed ? Arm64DartEntryIndex::kMaxEntries : 0));
}

int main(int argc, char** argv) {
    assert(argc > 1);
    bool tested = false;
    for (int i = 1; i < argc; ++i) {
        std::ifstream f(argv[i], std::ios::binary | std::ios::ate);
        assert(f && f.tellg() > 0);
        std::vector<uint8_t> bytes(f.tellg());
        f.seekg(0);
        assert(f.read(reinterpret_cast<char*>(bytes.data()), bytes.size()));
        const auto s = resolve(bytes);
        const auto path = std::string(argv[i]);
        const auto fallback = resolve(bytes, false);
        assert(s.prepare == fallback.prepare && s.eager == fallback.eager &&
               s.visible == fallback.visible && s.drag == fallback.drag && s.host == fallback.host);
        const bool is_1029 = path.find("/1029/") != std::string::npos;
        const bool is_1032 = path.find("/1032/") != std::string::npos;
        const bool is_1036 = path.find("/1036/") != std::string::npos;
        const bool is_1052 = path.find("/1052/") != std::string::npos;
        const bool is_1675 = path.find("/1675/") != std::string::npos;
        const bool poco_1383 = path.find("/poco-1383/") != std::string::npos;
        const bool is_1383 = path.find("/1383/") != std::string::npos || poco_1383;
        if (!is_1029 && !is_1032 && !is_1036 && !is_1052 && !is_1383 && !is_1675) {
            if (path.find("/7722/") != std::string::npos || path.find("/pad-5490/") != std::string::npos) {
                assert(!s);
                continue;
            }
            assert(s && s.host == CarouselIdleSites::Host::Single);
            if (path.find("/0343/") != std::string::npos) {
                assert(s.prepare == 0x15edd7c && s.eager == 0x15f396c);
                assert(s.visible == 0x19c8c68 && s.drag == 0xe5a3b8);
                // The old host reads only +7. A changed load, a mixed top
                // field, or a different resume descriptor must fail closed.
                for (size_t site : {size_t(0x10b10c8), size_t(0x10b10d0),
                                    size_t(0xcd5a10), s.eager+5}) {
                    bytes[site] ^= 4;
                    assert(!resolve(bytes));
                    bytes[site] ^= 4;
                }
                bytes[s.visible - 11] ^= 0x80;
                bytes[s.visible - 10] ^= 1;
                assert(!resolve(bytes));
            }
            continue;
        }
        assert(s.host == CarouselIdleSites::Host::CurrentOrFallback);
        if (is_1032) {
            for (size_t site : {s.prepare, s.eager, s.visible, s.drag}) {
                bytes[site] ^= 1;
                assert(!resolve(bytes));
                bytes[site] ^= 1;
            }
            continue;
        }
        if (is_1036) {
            assert(s.prepare == 0x1612a50 && s.eager == 0x1618684);
            assert(s.visible == 0x1a07688 && s.drag == 0xc77120);
            for (size_t site : {s.prepare, s.eager, s.visible, s.drag}) {
                bytes[site] ^= 1;
                assert(!resolve(bytes));
                bytes[site] ^= 1;
            }
            continue;
        }
        if (is_1052) {
            assert(s.prepare == 0x164cc10 && s.eager == 0x1652844);
            assert(s.visible == 0x1a6cc08 && s.drag == 0xc78a98);
            for (size_t site : {s.prepare, s.eager, s.visible, s.drag}) {
                bytes[site] ^= 1;
                assert(!resolve(bytes));
                bytes[site] ^= 1;
            }
            continue;
        }
        if (is_1383 || is_1675) {
            if (is_1675) {
                assert(s.prepare == 0x13fe574 && s.eager == 0x1404178);
                assert(s.visible == 0x183b76c && s.drag == 0xab4d78);
            } else if (poco_1383) {
                assert(s.prepare == 0x16be180 && s.eager == 0x16c3d84);
                assert(s.visible == 0x1a984e4 && s.drag == 0xc772ec);
            } else {
                assert(s.prepare == 0x16be270 && s.eager == 0x16c3e74);
                assert(s.visible == 0x1a98644 && s.drag == 0xc77394);
            }
            for (size_t site : {s.prepare, s.eager, s.visible, s.drag}) {
                bytes[site] ^= 1;
                assert(!resolve(bytes));
                bytes[site] ^= 1;
            }
            continue;
        }
        tested = true;
        assert(s.prepare == 0x16147e8 && s.eager == 0x161a41c);
        assert(s.visible == 0x1a09444 && s.drag == 0xc78fe8);
        for (size_t site : {s.prepare, s.eager, s.visible, s.drag, size_t(0x1614a64),
                            size_t(0x1619a5c), size_t(0x10d6d4c), size_t(0x1a094d8),
                            size_t(0xda7ac8)}) {
            bytes[site] ^= 1;
            assert(!resolve(bytes));
            bytes[site] ^= 1;
        }
        const auto copy = bytes;
        bytes.insert(bytes.end(), copy.begin(), copy.end());
        assert(!resolve(bytes));
    }
    assert(tested);
}
