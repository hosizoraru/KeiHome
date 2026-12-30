// SPDX-License-Identifier: Apache-2.0
#include "maml_icon_update.h"
#include "arm64_aot_analyzer.h"
#include <cassert>
#include <fstream>
#include <string>
#include <vector>

static MamlIconUpdate resolve(const std::vector<uint8_t>& bytes, bool indexed = true) {
    IconHighlightRange range{0, bytes.size(), true};
    IconHighlightImage image{bytes.data(), bytes.size(), &range, 1};
    const auto update = ResolveMamlIconUpdate(Arm64DartEntryIndex(
        image, indexed ? Arm64DartEntryIndex::kMaxEntries : 0));
    if (update) {
        assert(update.clockCall == update.proxyCall + 8);
        assert(kh::arm64::ReadWord(image, update.proxyCall) == update.proxyBranch);
        assert(kh::arm64::ReadWord(image, update.clockCall) == update.clockBranch);
        const size_t clock = kh::arm64::DecodeBranch26(image, update.clockCall);
        assert(kh::arm64::DecodeSignedImm9(update.timerLoad) ==
               kh::arm64::DecodeSignedImm9(kh::arm64::ReadWord(image, clock + 0x28)));
    }
    return update;
}

int main(int argc, char** argv) {
    assert(argc > 1);
    bool modern = false, older = false;
    for (int i = 1; i < argc; ++i) {
        std::ifstream f(argv[i], std::ios::binary | std::ios::ate);
        assert(f && f.tellg() > 0);
        std::vector<uint8_t> bytes(f.tellg());
        f.seekg(0);
        assert(f.read(reinterpret_cast<char*>(bytes.data()), bytes.size()));
        const auto s = resolve(bytes), full = resolve(bytes, false);
        const std::string path(argv[i]);
        assert(s.proxyCall == full.proxyCall && s.clockCall == full.clockCall &&
               s.timerLoad == full.timerLoad && s.cover == full.cover &&
               s.replacement == full.replacement && s.copiesWidgetFields == full.copiesWidgetFields);
        if (path.find("/pad-5490/") != std::string::npos) {
            assert(s && s.copiesWidgetFields && !s.cover);
            assert(s.proxyCall == 0x1295b48 && s.timerLoad == 0xb843b030);
            for (size_t offset : {0x60, 0x64, 0x6c, 0x84, 0x88, 0x90, 0xa8, 0xb0, 0xc0}) {
                bytes[0x1295b64 + offset] ^= 1;
                assert(!resolve(bytes));
                bytes[0x1295b64 + offset] ^= 1;
            }
            continue;
        }
        assert(s && !s.copiesWidgetFields);
        assert(bool(s.cover) == (path.find("/7722/") == std::string::npos));
        if (path.find("/1675/") != std::string::npos) {
            for (size_t delta : {0, 0x1c, 0x54, 0x84, 0x140}) {
                bytes[s.cover + 8 + delta] ^= 0x20;
                const auto changed = resolve(bytes);
                assert(changed && !changed.cover);
                bytes[s.cover + 8 + delta] ^= 0x20;
            }
        }
        if (path.find("/7722/") != std::string::npos) {
            assert(s.proxyCall == 0x1352ee4 && s.timerLoad == 0xb843b030);
            older = true;
        }
        if (path.find("/1036/") != std::string::npos) {
            assert(s.proxyCall == 0x15e6270 && s.timerLoad == 0xb843f030);
            assert(s.cover == 0x13e2748 && s.replacement == 0xf971fb60);
            for (size_t off : {s.proxyCall, s.clockCall}) {
                bytes[off] ^= 1;
                assert(!resolve(bytes));
                bytes[off] ^= 1;
            }
            bytes[s.cover] ^= 1;
            const auto changed = resolve(bytes);
            assert(changed && !changed.cover);
            bytes[s.cover] ^= 1;
            continue;
        }
        if (path.find("/1029/") == std::string::npos) continue;
        modern = true;
        assert(s.proxyCall == 0x15e8010 && s.timerLoad == 0xb843f030);
        for (size_t off : {s.proxyCall, s.clockCall, size_t(0x15e8064), size_t(0x15e8094),
                           size_t(0x1bde65c), size_t(0xf40ad4), size_t(0xf40af4),
                           size_t(0xf40b08), size_t(0xf40b10)}) {
            bytes[off] ^= 1;
            assert(!resolve(bytes));
            bytes[off] ^= 1;
        }
        assert(s.cover == 0x13e4324 && s.replacement == 0xf971fb60);
        for (size_t site : {s.cover, size_t(0x13e42d8), size_t(0x13e432c),
                            size_t(0x13e4454), size_t(0x13e4464), size_t(0x16f0624),
                            size_t(0x13e45b4), size_t(0xda7044)}) {
            bytes[site] ^= 1;
            const auto changed = resolve(bytes);
            assert(changed && !changed.cover);
            bytes[site] ^= 1;
        }
        const auto copy = bytes;
        bytes.insert(bytes.end(), copy.begin(), copy.end());
        assert(!resolve(bytes));
    }
    assert(modern && older);
}
