// SPDX-License-Identifier: Apache-2.0
// Reuse the masked instruction sequences to construct a small linked Dart image.
// Archive mode supplies the independent symbol oracle.
#include "icon_dimming_profile.cpp"
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <string>
#include <vector>

namespace {
struct Fixture {
    std::vector<uint8_t> data = std::vector<uint8_t>(0x9000);
    IconHighlightRange ranges[2] = {{0, 0x1000, false}, {0x1000, data.size(), true}};
    IconHighlightImage image{data.data(), data.size(), ranges, 2};
    static constexpr size_t refresh = 0x4000;

    void put(size_t at, uint32_t word) { memcpy(data.data() + at, &word, 4); }
    void words(size_t at, std::initializer_list<uint32_t> values) {
        for (auto w : values) { put(at, w); at += 4; }
    }
    template<size_t N>
    void emit(size_t at, const WordMask (&pattern)[N]) {
        for (auto w : pattern) { put(at, w.word); at += 4; }
    }
    void bl(size_t at, size_t target) { put(at, 0x94000000 | (((target - at) / 4) & 0x3ffffff)); }

    Fixture() {
        memcpy(data.data(), "\177ELF\2\1\1", 7);
        words(16, {0xb70003, 1});
        put(32, 64);
        put(52, 56 << 16);
        put(56, 2);
        for (size_t i = 0; i < 2; ++i) {
            const size_t ph = 64 + i * 56;
            words(ph, {1, uint32_t(4+i)});
            put(ph+16, ranges[i].begin);
            put(ph+40, ranges[i].end - ranges[i].begin);
        }
        put(0x1000, 64); put(0x1008, 64);
        put(0x1040, 0x7fc0); put(0x1048, 64);
        words(0x350, {0xdcdcf5f5, 0xac});
        memcpy(data.data()+0x385, "\x80\x80\x80\x81\x80", 5);
        words(0x410, {0x30, 1, 0, 0, refresh-0x1040, 0x50});
        // Two global maps with 30 and 28 spills, five local (delta, map) pairs.
        put(0x440, (12 << 2) | 1);
        memcpy(data.data()+0x444, "\036\0\0\0\7\1\034\0\0\0\7\1", 12);
        put(0x460, (12 << 2) | 2);
        memcpy(data.data()+0x464, "\xb4\x06\0\x18\6\x18\6\x0c\0\x80\1\0", 12);

        emit(0x1200, kBuildDisableIcon);
        bl(0x123c, 0x1100); bl(0x125c, 0x1700);
        emit(0x1400, kUpdateFilterHead);
        emit(0x155c, kUpdateFilterColorBranch);
        bl(0x1560, 0x1720); bl(0x1590, 0x1740);
        put(0x1568, 0x91400760); put(0x15a0, 0x91400b60);
        for (size_t at : {0x1700, 0x1720, 0x1740}) {
            words(at, {at == 0x1720 ? 0xd2806002u : 0xd2804002u, 0xf2a00002,
                       uint32_t(0x14000000 + (0x1800-at-8)/4)});
        }
        emit(0x1800, kAllocatorBody);
        emit(0x1900, kAddDisableColor);
        put(0x1928, 0xb8477022);
        bl(0x1984, 0x1110); bl(0x19b8, 0x1100); bl(0x19d8, 0x1200);
        emit(0x1b00, kWrapWithDisable);
        put(0x1b28, 0xb8477041);
        bl(0x1b68, 0x1100); bl(0x1b74, 0x1200);
        emit(0x1c00, kFolderDisableSlice);
        words(0x1c54, {0xaa0003e1, 0xf85f83a0});
        bl(0x1c00, 0x1110); bl(0x1c34, 0x1100); bl(0x1c48, 0x1200);
        emit(0x1d00, kBuildLayoutHead);
        put(0x1d08, 0xd100e1ef); put(0x1d44, 0xb84a7061);
        words(0x1d4c, {0x37200321, 0xb841b001, 0x8b1c8021, 0x36200261, 0xaa0303e1});
        words(0x1e18, {0x91400760, 0xf9400000, 0xb8017003, 0xf85d83a1, 0xb8007001});

        emit(refresh, kFontRefreshHead);
        put(0x4060, 0xf81783a0); put(0x4064, 0xb8407002);
        put(0x4080, 0xf81683a2); put(0x40bc, 0xf81483a1);
        put(0x40f0, 0xf81603a7);
        words(0x4124, {0xf85683a4, 0xf8417082, 0xeb01005f, 0x5400188a});
        put(0x4314, 0xf85603a1);
        put(0x4334, 0xf81403a0); put(0x433c, 0xf85383be);
        bl(0x4348, 0x1100); put(0x4354, 0xf85383be); bl(0x4360, 0x1100);
        for (size_t pc : {0x427c, 0x4390}) {
            words(pc, {0xf8417082, 0xf1000c5f, 0x5400036a, 0xaa0503e0});
            words(pc+0x54, {0xaa0103e2, 0xf85303a1});
            bl(pc+0x5c, 0x1100);
        }
        words(0x4420, {0xaa0003e7, 0xf85683a2, 0xf85503a4, 0xf85583a5, 0xf85483a1,
                       0x91400763, 0xf9400463, 0x17ffff2c, 0xf85603a2, 0xaa0403e0, 0xb801f016});
        emit(0x5000, kInit); emit(0x5100, kClose);
        for (size_t pc : {0x5030, 0x5110}) {
            emit(pc, kActiveTags);
            put(pc+4, 0xf9400400); put(pc+0x28, 0xd28000f1);
        }
        put(0x5068, 0xf81e83a3); put(0x5148, 0xf81f03a3);
        bl(0x506c, 0x5200); bl(0x5264, 0x5300); bl(0x514c, 0x5600);
        emit(0x54b0, kSetFields); emit(0x5780, kTombstone);
        emit(0x6000, kPair); emit(0x6800, kStacked); emit(0x7800, kAsset);
        put(0x6824, 0x54005769);
        for (size_t pc : {0x6100, 0x6900, 0x7900})
            words(pc-8, {0xf85f03a1, 0xb800b001, 0xaa1d03ef, 0xa8c179fd, 0xd65f03c0});
    }

    IconDimmingProfile resolve() {
        IconDimmingProfile p{};
        const char* why = nullptr;
        if (!ResolveIconDimming(image, &p, &why)) { fprintf(stderr, "%s\n", why); abort(); }
        assert(p.shortcut_branch_at == 0x1988 && p.big_return_at == 0x1b34 &&
               p.folder_load_at == 0x1c50 && p.refresh_loop1_at == 0x4284 &&
               p.refresh_loop2_at == 0x4398);
        return p;
    }
};

void synthetic() {
    Fixture f;
    auto p = f.resolve();
    assert(p.active_tags_ft == 8 && p.refresh_loop_back_at == 0x443c &&
           p.refresh_phase1_done_at == 0x4130 && p.pair_return_at == 0x6100 &&
           p.stacked_return_at == 0x6900 && p.asset_return_at == 0x7900);
    for (int at : {0x5115, 0x5139, 0x5267, 0x54b4, 0x54bc, 0x54c8, 0x57ac,
                   0x4060, 0x4064, 0x4080, 0x40bc, 0x40f0, 0x4130, 0x4314,
                   0x4334, 0x433c, 0x434b, 0x4354, 0x4363, 0x443c, 0x4448,
                   0x46e, 0x410, 0x460}) {
        f.data[at] ^= at == 0x5115 ? 4 : 1;
        p = f.resolve();
        assert(!p.refresh_phase1_done_at && !p.refresh_loop_back_at && !p.active_tags_ft);
        assert(p.pair_return_at && p.stacked_return_at && p.asset_return_at);
        f.data[at] ^= at == 0x5115 ? 4 : 1;
    }
    for (int bit : {16, 17, 18, 19, 22, 24}) {
        auto& byte = f.data[0x44c + bit / 8];
        byte ^= 1u << (bit % 8);
        assert(!f.resolve().active_tags_ft);
        byte ^= 1u << (bit % 8);
    }
    // At +0x334 (map 0 at 0x446), bypassed slots FP-0xc0/-0xd0/-0xd8 must not be roots.
    for (int bit : {23, 25, 26}) {
        auto& byte = f.data[0x446 + bit / 8];
        byte ^= 1u << (bit % 8);
        assert(!f.resolve().active_tags_ft);
        byte ^= 1u << (bit % 8);
    }
    for (int at : {0x6100, 0x6904, 0x7908}) {
        f.data[at] ^= 1;
        p = f.resolve();
        assert(bool(p.pair_return_at) == (at != 0x6100) &&
               bool(p.stacked_return_at) == (at != 0x6904) &&
               bool(p.asset_return_at) == (at != 0x7908) && p.active_tags_ft);
        f.data[at] ^= 1;
    }
    memcpy(f.data.data()+0x8000, f.data.data()+0x6000, 0x110);
    assert(!f.resolve().pair_return_at);
    memcpy(f.data.data()+0x8200, f.data.data()+0x5000, 0x70);
    assert(!f.resolve().active_tags_ft);
    auto reject = [&](size_t at, uint32_t mask) {
        const uint32_t original = Word(f.image, at);
        f.put(at, original ^ mask);
        assert(!ResolveIconDimming(f.image, &p));
        f.put(at, original);
    };
    reject(0x1934, 0x80);
    reject(0x1958, 0x80);
    reject(0x1b28, 0xc000);
    reject(0x1d44, 0xc000);
    reject(0x1c58, 1);
    reject(0x1988, 1);
}

// Use the existing host-only ELF mapper and .gnu_debugdata reader. Pass the
// path through the environment so shell quoting never depends on its contents.
void archive(const char* path) {
    const std::string self(__FILE__);
    const size_t cut = self.find("app/src/test/cpp/");
    const std::string helper = (cut == std::string::npos ? std::string() : self.substr(0, cut)) +
                               "scripts/tests/icon-highlight";
    const int rc_img = setenv("KH_DIM_IMAGE", path, 1);
    const int rc_dir = setenv("KH_DIM_HELPER", helper.c_str(), 1);
    assert(rc_img == 0 && rc_dir == 0);
    FILE* pipe = popen(R"(python3 - <<'PY'
import os, struct, sys
sys.path.insert(0, os.environ["KH_DIM_HELPER"])
from elf_fixture import Image
im = Image(os.environ["KH_DIM_IMAGE"])
out = sys.stdout.buffer
def send(*values):
    out.write(struct.pack("<" + "Q"*len(values), *values))
send(len(im.mapped), len(im.ranges))
for r in im.ranges:
    send(*r)
if "DeviceConfig._refreshIconsAfterFontScaleChanged" in im.syms:
    for name in ("DeviceConfig._refreshIconsAfterFontScaleChanged",
                 "ShortcutIconWidget._addDisableColor", "BigShortcutIconWidget._wrapWithDisable",
                 "FolderPreviewIcon._buildIconItem", "ShortcutIconGetxController.onInit",
                 "ShortcutIconGetxController.onClose"):
        [(start, size)] = im.syms[name]
        send(start, size)
    for name in ("PairUtils.buildPairIconWidget", "MultipleSplitIconWidget._buildStackedIcons",
                 "_AssetShortCutIconWidgetState._buildIconWidget"):
        words = im.words(name)
        [ret] = [i for i in range(len(words)) if words[i:i+3] == (0xaa1d03ef, 0xa8c179fd, 0xd65f03c0)]
        send(im.syms[name][0][0] + ret*4)
else:
    send(*([0]*15))
send(im.syms.get("_MessageDecorationBoxState._buildDecoration", [(0, 0)])[0][0])
out.write(im.mapped)
PY
)", "r");
    assert(pipe);
    auto read = [&]() {
        uint64_t v = 0;
        const size_t got = fread(&v, sizeof(v), 1, pipe);
        assert(got == 1);
        return size_t(v);
    };
    std::vector<uint8_t> bytes(read());
    std::vector<IconHighlightRange> ranges(read());
    for (auto& r : ranges) r = {read(), read(), bool(read())};
    size_t oracle[16];
    for (auto& v : oracle) v = read();
    const size_t got_bytes = fread(bytes.data(), 1, bytes.size(), pipe);
    const int rc_close = pclose(pipe);
    assert(got_bytes == bytes.size() && rc_close == 0);
    IconHighlightImage im{bytes.data(), bytes.size(), ranges.data(), ranges.size()};
    IconDimmingProfile p{};
    const char* reason = nullptr;
    const bool ok = ResolveIconDimming(im, &p, &reason);
    if (!ok && oracle[0]) fprintf(stderr, "%s: %s\n", path, reason);
    const size_t fn = oracle[0];
    if (!fn) {
        assert(!ok && !p.active_tags_ft && !p.pair_return_at && !p.refresh_phase1_done_at);
        return;
    }
    assert(ok && p.refresh_loop1_at == fn+0x284 && p.refresh_loop2_at == fn+0x398 &&
           p.refresh_phase1_done_at == fn+0x130 && p.refresh_loop_back_at == fn+0x43c);
    assert(p.shortcut_branch_at == oracle[2]+0x88 && p.big_return_at == oracle[4]+0x34 &&
           p.folder_load_at >= oracle[6] && p.folder_load_at < oracle[6]+oracle[7]);
    assert(p.active_tags_ft == ((Word(im, oracle[8]+0x34) >> 10) & 4095)*8 &&
           Word(im, oracle[8]+0x34) == Word(im, oracle[10]+0x14));
    assert(p.pair_return_at == oracle[12] && p.stacked_return_at == oracle[13] &&
           p.asset_return_at == oracle[14]);
    if (const size_t badge = oracle[15]) {
        assert(p.stateful_badge && p.label_color_store && p.badge_text_store == badge + 0x98 &&
               p.badge_background_store == badge + 0x14 && p.icon_id_pp);
        for (size_t off : {0x14, 0x7c, 0x84, 0x90, 0x98, 0x270, 0x294, 0x2d0, 0x2d4, 0x28, 0x20c}) {
            const uint32_t original = Word(im, badge + off);
            const uint32_t changed = off == 0x28 ? 0x54000380u :
                                     off == 0x20c ? 0xf81f03a8u : original ^ 1u;
            memcpy(bytes.data() + badge + off, &changed, 4);
            assert(ResolveIconDimming(im, &p) && !p.badge_text_store && !p.badge_background_store);
            memcpy(bytes.data() + badge + off, &original, 4);
        }
    }
}
} // namespace

int main(int argc, char** argv) {
    if (argc == 1) synthetic();
    for (int i = 1; i < argc; ++i) archive(argv[i]);
}
