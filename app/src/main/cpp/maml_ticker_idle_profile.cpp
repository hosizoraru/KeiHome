// SPDX-License-Identifier: Apache-2.0
#include "maml_ticker_idle.h"
#include "arm64_dart_stackmap.h"
#include <initializer_list>

namespace {
using namespace kh::arm64;

// Count code shapes before checking stack maps. Even an extra copy without
// metadata makes the executable ambiguous.
struct Match {
    size_t entry{};
    unsigned count{};
    void add(size_t at) { entry = at; ++count; }
};

bool PaintCleanup(const IconHighlightImage& im, size_t fn) {
    // The three isolate fields set at entry must be restored in order.
    for (size_t i = 0; i < 3; ++i) {
        const auto set = ReadWord(im, fn + 0x44 + i * 8);
        const auto clear = ReadWord(im, fn + 0x3e4 + i * 8);
        constexpr uint32_t stores[] = {0xf90000e1, 0xf9000020, 0xf9000025};
        constexpr uint32_t resets[] = {0xf9000004, 0xf9000003, 0xf9000004};
        if ((set & 0xffc003ff) != stores[i] || (clear & 0xffc003ff) != resets[i] ||
            DecodeScaledUimm12x8(set) != DecodeScaledUimm12x8(clear) ||
            ReadWord(im, fn + 0x3e0 + i * 8) != 0xf9403f40) return false;
    }
    return true;
}
} // namespace

MamlTickerIdleSites ResolveMamlTickerIdle(const Arm64DartEntryIndex& im) {
    using namespace kh::arm64;
    Match tick, scheduler, paint, caller, root, canvas, mark, init, refresh, create, setter;
    Match parent, layer, detach;
    const auto word = [&](size_t pc) { return ReadWord(im, pc); };
    const auto call = [&](size_t pc) { return DecodeBranch26(im, pc); };
    im.VisitEntries([&](size_t fn, uint32_t third) {
        const auto w = [&](size_t d) { return word(fn + d); };
        if (third == 0xd10281ef && w(0xc) == 0xf81a03a1 && w(0x20) == 0xb8017056 &&
            w(0x240) == 0xb8413040 && w(0x250) == 0xf841f002 && w(0x254) == 0xd63f0040 &&
            w(0x258) == 0xf85a03a1 && w(0x260) == 0x37200060 && w(0x264) == 0xf85a03a1 &&
            w(0x26c) == 0xaa1603e0 && w(0x270) == 0xaa1d03ef &&
            w(0x274) == 0xa8c179fd && w(0x278) == 0xd65f03c0) tick.add(fn);

        // x1 is spilled before the first call. x4 is set here, inside the
        // scheduler, for scheduleFrameCallback, never consumed on entry.
        if (third == 0xd100a1ef && w(0xc) == 0xaa0103e2 && w(0x10) == 0xf81f83a1 &&
            w(0x18) == 0x37201340 && w(0x280) == 0xf85f83a0 && w(0x298) == 0xaa0003e2 &&
            w(0x2ac) == 0xf9403b64 && w(0x2cc) == 0xf85f83a1 && w(0x2d0) == 0xb8017020 &&
            w(0x2f0) == 0xaa1603e0 && w(0x2f4) == 0xaa1d03ef &&
            w(0x2f8) == 0xa8c179fd && w(0x2fc) == 0xd65f03c0) scheduler.add(fn);

        if (third == 0xd10361ef && w(0x10) == 0x910082c4 &&
            w(0x18) == 0xaa0103e6 && w(0x2c) == 0xf81903a1 &&
            w(0x34) == 0xb802f0c4 && w(0x38) == 0xb842b0c1 && w(0x58) == 0xb84330c1 &&
            w(0x60) == 0x37200061 && w(0x68) == 0x1400000d && w(0x90) == 0xf101901f &&
            w(0x94) == 0x5400014d && w(0xa8) == 0xf85903a2 &&
            w(0xac) == 0x9100c2c0 && w(0xb0) == 0xb8033040 && w(0x3cc) == 0xf85903a1 &&
            w(0x3d0) == 0xaa1603e4 && w(0x3d4) == 0x910082c3 && w(0x3d8) == 0x9100c2c2 &&
            w(0x3dc) == 0xb802f022 && w(0x3f8) == 0xaa0403e0 && w(0x3fc) == 0xaa1d03ef &&
            w(0x400) == 0xa8c179fd && w(0x404) == 0xd65f03c0 && PaintCleanup(im, fn))
            paint.add(fn);

        // Dispatch through the painter in x5, with the canvas live at fp-24.
        if (third == 0xd10121ef && w(0x20) == 0xf81d83a5 && w(0xdc) == 0xf85d83a1 &&
            w(0xf0) == 0xf85e83a2 && w(0xfc) == 0x8b11001e && w(0x100) == 0xf87e7abe &&
            w(0x104) == 0xd63f03c0 && w(0x108) == 0xf85e83a0) caller.add(fn);

        // Duration -> ms, captured state, elapsed interval, notify.
        if (third == 0xd2807d00 && w(0xc) == 0xf9400fa1 && w(0x10) == 0xb8417022 &&
            w(0x20) == 0x9ac00c64 && w(0x24) == 0xb840f043 && w(0x2c) == 0xb8443062 &&
            w(0x40) == 0xb8427062 && w(0x48) == 0xb8427044 && w(0x50) == 0x93417c82 &&
            w(0x60) == 0x5400016b && w(0x68) == 0xb8043060 && w(0x84) == 0xaa0303e1)
            root.add(fn);
        if (third == 0xd100a1ef && w(0x28) == 0xb800f040 && w(0x4c) == 0xf100005f &&
            w(0x50) == 0x5400090d && w(0x54) == 0xf100885f &&
            w(0x58) == 0x540003aa && w(0x64) == 0xb843f001 &&
            w(0x98) == 0xb803f060 && w(0xb4) == 0xb8407020) refresh.add(fn);

        // The painter constructor receives the bound origin callback in x7.
        if (third == 0xd10121ef && w(0x23c) == 0xf81c83a0 && w(0x25c) == 0xf85c83a7 &&
            w(0x26c) == 0xb841b060 && w(0x28c) == 0xb801b060 && w(0x2a8) == 0xb8047061 &&
            w(0x3ac) == 0xb840f020) init.add(fn);
        if (third == 0xd10021ef && w(0x14) == 0xb8447001 && w(0x3c) == 0xb841b001 &&
            w(0x44) == 0xf9402370 && w(0x48) == 0x6b10003f) setter.add(fn);
        if (third == 0xf9400ba0 && w(0xc) == 0xb8417001 && w(0x10) == 0x8b1c8021 &&
            w(0x18) == 0xaa1d03ef && w(0x1c) == 0xa8c179fd && w(0x20) == 0xd65f03c0) {
            const auto target = call(fn+0x14);
            if (target && word(target+0xc) == 0xb842b020 && word(target+0x1c) == 0x6b16001f &&
                word(target+0x50) == 0xb841b020 && word(target+0x5c) == 0x540000a1)
                canvas.add(fn);
            if (target && word(target+0x14) == 0xb843f040 && word(target+0x30) == 0x910082c0 &&
                word(target+0x34) == 0xb803f040 && word(target+0x5c) == 0xf85f83a0 &&
                word(target+0x60) == 0xb842f001 && word(target+0x68) == 0xf9402370 &&
                word(target+0x6c) == 0x6b10003f && word(target+0x74) == 0x37200581 &&
                word(target+0x78) == 0xb841b001)
                mark.add(fn);
        }

        // Resolve the actual receiver CID before ever reading a subclass field.
        if (third == 0xd10121ef && w(0xc) == 0xb840f022 && w(0x4c) == 0xf81d03a0 &&
            w(0x68) == 0xf85d83a2 && w(0x7c) == 0xf85d03a0 && call(fn+0x78) &&
            word(call(fn+0x78)+0x110) == 0xb806b040) create.add(fn);
        if (third == 0xd10041ef && w(0x60) == 0xb8007036 && w(0x64) == 0xb8013036 &&
            w(0x6c) == 0xb841b040) parent.add(fn);
        if (third == 0xd100a1ef && w(0x14) == 0xb8433064 && w(0x20) == 0xb840b085 &&
            w(0x2c) == 0xf81f83a5) layer.add(fn);
        if (third == 0xd10041ef && w(0x1c) == 0xb8447040 && w(0x54) == 0xb8437003 &&
            call(fn+0x14) && word(call(fn+0x14)) == 0xb802b036) detach.add(fn);
        return true;
    });
    for (const auto& m : {tick, scheduler, paint, caller, root, canvas, mark, init, refresh,
                          create, setter, parent, layer, detach})
        if (m.count != 1) return {};

    const auto should = call(tick.entry+0x25c), schedule = call(tick.entry+0x268);
    const auto sfc = schedule ? call(schedule+0x2b0) : 0;
    if (!should || word(should) != 0xb840b022 || word(should+8) != 0x362001a2 ||
        word(should+0xc) != 0xb8407022 || word(should+0x1c) != 0xb8417022 ||
        !schedule || schedule != scheduler.entry || !call(schedule+0x14) ||
        !sfc || word(sfc+0x48) != 0x910082c1 || word(sfc+0x4c) != 0x37200061 ||
        word(sfc+0x50) != 0xaa0003e1 || !call(sfc+0x54)) return {};

    const auto ctor = call(init.entry+0x264), set = call(setter.entry+0x50);
    const auto onTick = call(paint.entry+0xa4);
    const auto invalidate = call(root.entry+0x88);
    const auto ready = DecodePoolPair(im, init.entry+0x280);
    if (!onTick || word(onTick+0x14) != 0xf840f002 || !call(onTick+0x20) ||
        !ctor || word(ctor+0x34) != 0xf81d03a7 || word(ctor+0xd0) != 0xf85d03a0 ||
        word(ctor+0xd4) != 0xb802b020 || !set || word(set) != 0x910082c2 ||
        word(set+4) != 0xb8033022 || !call(init.entry+0x238) ||
        call(init.entry+0x238) != call(refresh.entry+0x80) ||
        call(init.entry+0x238) != call(schedule+0x2a0) ||
        !invalidate || word(invalidate+0x28) != 0xb8447040 || word(invalidate+0x38) != 0x6b10001f ||
        word(invalidate+0x294) != 0xb8423001 || !ready ||
        ready != DecodePoolPair(im, invalidate+0x30) ||
        ready != DecodePoolPair(im, setter.entry+0x1c)) return {};
    const auto notify = call(invalidate+0x29c);
    if (!notify || word(notify+0x28) != 0xf8407044 || word(notify+0x70) != 0xb840f048 ||
        word(notify+0x78) != 0xb840b100 || word(notify+0x94) != 0xb840f201 ||
        word(notify+0xb4) != 0xf841f002) return {};

    const auto alloc = call(create.entry+0x48);
    if (!alloc || (word(alloc) & 0xffe0001f) != 0xd2800002 ||
        (word(alloc+4) & 0xffe0001f) != 0xf2a00002 || !DecodeBranch26(im, alloc+8, false))
        return {};
    const auto cid = ((word(alloc+4) >> 5) & 0xffff) << 4 | ((word(alloc) >> 17) & 15);

    // Exact Dart return PCs. The painter spill at fp-112 stays rooted through
    // the last safepoint. The tail call reuses the nine-slot caller unchanged.
    if (!cid || !DartSpillLayout<true>(im, tick.entry, {0x26c}, 20, 0, 0xfffff) ||
        !DartSpillLayout<true>(im, paint.entry, {0x90, 0xa8, 0x384}, 27, 0x2000, 0) ||
        !DartSpillLayout<true>(im, caller.entry, {0x108}, 9, 4, 0x1fb) ||
        !DartSpillLayout<true>(im, schedule, {0x18, 0x64}, 5, 1, 0x1e)) return {};
    return {tick.entry+0x268, paint.entry+0x3fc, schedule, caller.entry+0x108,
            root.entry, canvas.entry, mark.entry, ready, cid};
}
