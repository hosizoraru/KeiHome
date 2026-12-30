// SPDX-License-Identifier: Apache-2.0
#include "maml_ticker_idle.h"
#include "arm64_dart_stackmap.h"

#include <cassert>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>
#include <vector>

namespace {
struct Fixture {
    std::vector<uint8_t> bytes;
    std::vector<IconHighlightRange> ranges;

    IconHighlightImage view() const {
        return {bytes.data(), bytes.size(), ranges.data(), ranges.size()};
    }

    MamlTickerIdleSites resolve(bool indexed = true) const {
        return ResolveMamlTickerIdle(Arm64DartEntryIndex(
            view(), indexed ? Arm64DartEntryIndex::kMaxEntries : 0));
    }
};

void synthetic() {
    using kh::arm64::DartSpillLayout;
    Fixture image;
    assert(!image.resolve());
    image.bytes.resize(0x2000);
    image.ranges = {{0, 0x1000, false}, {0x1000, 0x2000, true}};
    auto put = [&](size_t at, uint32_t word) { memcpy(image.bytes.data()+at, &word, 4); };
    // One Dart caller with a nine-slot frame and only the canvas live at +0x108.
    put(0x350, 0xdcdcf5f5); put(0x354, 0xac);
    memcpy(image.bytes.data()+0x385, "\x80\x80\x80\x81\x80", 5);
    put(0x410, 0x30); put(0x414, 1);
    put(0x420, 0x1c0); put(0x424, 0x50);
    put(0x440, (6 << 2) | 1); put(0x444, 0x40009);
    put(0x460, (3 << 2) | 2); put(0x464, 0x288);
    put(0x1000, 64); put(0x1008, 64);
    put(0x1040, 0xfc0); put(0x1048, 64);
    put(0x1200, 0xa9bf79fd); put(0x1204, 0xaa0f03fd); put(0x1208, 0xd10121ef);
    put(0x1304, 0xd63f03c0); put(0x1308, 0xf85e83a0);
    const auto valid = [&] {
        return DartSpillLayout<true>(image.view(), 0x1200, {0x108}, 9, 4, 0x1fb);
    };
    assert(valid() && !image.resolve()); // A caller alone cannot authorize the pair.
    for (size_t off : {0x420, 0x424, 0x444, 0x445, 0x446, 0x464}) {
        image.bytes[off] ^= 1;
        assert(!valid());
        image.bytes[off] ^= 1;
    }
    image.bytes[0x444] = 10;
    assert(!valid() && DartSpillLayout(image.view(), 0x1200, {0x108}, 9, 4, 0x1fb));
}

template<class T>
T read(const std::vector<uint8_t>& data, size_t pos) {
    T result;
    assert(pos + sizeof(T) <= data.size());
    memcpy(&result, data.data() + pos, sizeof(T));
    return result;
}

Fixture load(const char* path) {
    std::ifstream file(path, std::ios::binary | std::ios::ate);
    assert(file && file.tellg() >= 64);
    std::vector<uint8_t> raw(file.tellg());
    file.seekg(0);
    assert(file.read(reinterpret_cast<char*>(raw.data()), raw.size()));
    Fixture mapped;
    struct Segment {
        uint32_t type, flags;
        uint64_t offset, addr, physical, filesz, memsz, align;
    };
    assert(read<uint16_t>(raw, 54) == sizeof(Segment));
    for (unsigned i = 0; i < read<uint16_t>(raw, 56); ++i) {
        const auto s = read<Segment>(raw, read<uint64_t>(raw, 32) + i * sizeof(Segment));
        if (s.type != 1 || !s.memsz) continue;
        assert(s.filesz <= s.memsz && s.offset + s.filesz <= raw.size());
        if (s.addr + s.memsz > mapped.bytes.size()) mapped.bytes.resize(s.addr + s.memsz);
        memcpy(mapped.bytes.data() + s.addr, raw.data() + s.offset, s.filesz);
        mapped.ranges.push_back({s.addr, s.addr + s.memsz, (s.flags & 1) != 0});
    }
    return mapped;
}

void check(const char* path) {
    auto image = load(path);
    const auto s = image.resolve();
    const auto fallback = image.resolve(false);
    assert(s.tickCall == fallback.tickCall && s.paintExit == fallback.paintExit);
    const std::string file(path);
    const bool poco = file.find("/poco-1383/") != std::string::npos;
    const bool modern = file.find("/1675/") != std::string::npos;
    printf("%s tick=%#zx paint=%#zx schedule=%#zx return=%#zx root=%#zx origin=%#zx mark=%#zx ready=%#x cid=%#x\n",
           path, s.tickCall, s.paintExit, s.schedule, s.paintReturn, s.tickClosure, s.canvasClosure,
           s.markClosure, s.readyPoolOffset, s.renderCustomPaintCid);
    if (!modern && !poco && file.find("/1383/") == std::string::npos) {
        assert(!s);
        return;
    }
    assert(s && fallback);
    assert(s.tickCall == (modern ? 0x19c8b5c : poco ? 0x1c83bd8 : 0x1c83cec));
    assert(s.paintExit == (modern ? 0x1b2c16c : poco ? 0x1d59458 : 0x1d5956c));
    assert(s.schedule == (modern ? 0x737700 : 0x9832e8));
    assert(s.paintReturn == (modern ? 0xf6f828 : poco ? 0x1253544 : 0x1253a50));
    assert(s.tickClosure == (modern ? 0x14bcde4 : poco ? 0x177f010 : 0x177f100));
    assert(s.canvasClosure == (modern ? 0x13934dc : poco ? 0x1644dfc : 0x1645304));
    assert(s.markClosure == (modern ? 0xf72be0 : poco ? 0x1256904 : 0x1256e10));
    assert(s.readyPoolOffset == (modern ? 0x4b350 : poco ? 0x51520 : 0x51510));
    assert(s.renderCustomPaintCid == (modern ? 0x1780 : 0x1807));
    const size_t sfc = modern ? 0x737a10 : 0x95cae0;
    const size_t markTarget = modern ? 0x1024fac : poco ? 0x12fc1b0 : 0x12fc6b8;
    for (size_t pc : {s.tickCall, s.tickCall-4, s.tickCall+4, s.paintExit, s.paintExit-0x20,
                      s.paintExit-0x3d0, s.schedule+0x10, sfc+0x48, sfc+0x54, s.paintReturn-4,
                      s.tickClosure+0x24, s.canvasClosure+0xc, s.markClosure+0xc,
                      markTarget+0x60, markTarget+0x74}) {
        const uint32_t nop = 0xd503201f;
        auto saved = read<uint32_t>(image.bytes, pc);
        memcpy(image.bytes.data()+pc, &nop, 4);
        assert(!image.resolve());
        memcpy(image.bytes.data()+pc, &saved, 4);
    }
    // Local PC delta and global map offset for _paintWithPainter + 0x108.
    const size_t delta = modern ? 0x5bed97 : poco ? 0x7dcd39 : 0x7dccc9;
    const size_t map = modern ? 0x68ce32 : poco ? 0x8a7824 : 0x8a775f;
    assert(image.bytes[delta] == 0x2c && read<uint32_t>(image.bytes, map) == 0x40009);
    for (size_t at : {delta, map, map+1, map+2}) {
        image.bytes[at] ^= 1;
        assert(!image.resolve());
        image.bytes[at] ^= 1;
    }
    // Repeated code without matching metadata must still count as ambiguous.
    const auto end = (image.bytes.size()+3) & ~size_t{3};
    image.bytes.resize(end+0x4a0);
    image.ranges.push_back({end, end+0x4a0, true});
    for (size_t at : {s.tickCall-0x268, s.paintExit-0x3fc, s.schedule, s.paintReturn-0x108,
                      s.tickClosure}) {
        memcpy(image.bytes.data()+end, image.bytes.data()+at, 0x4a0);
        assert(!image.resolve());
    }
}
} // namespace

int main(int argc, char** argv) {
    synthetic();
    for (int i = 1; i < argc; ++i) check(argv[i]);
}
