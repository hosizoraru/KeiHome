// SPDX-License-Identifier: Apache-2.0
#include "maml_zip_share_profile.h"
#include "arm64_aot_analyzer.h"
#include <string.h>

namespace {
constexpr uint32_t kBranchMask = 0xfc000000u;
constexpr uint32_t kCall = 0x94000000u;
constexpr uint32_t kJump = 0x14000000u;

// BufReader<File>::with_capacity(out, capacity, fd): Box<[u8]> at +0, pos/filled/
// initialized zeroed at +0x10..+0x28, File fd stored at +0x28.
constexpr uint32_t kWithCapacityReaderFirst[] = {
    0xa9be7bfd, 0xa9014ff4, 0x910003fd, 0x2a0203f3, 0xaa0003f4, 0xaa0103e0,
    kCall,      0xa9000680, 0xa901fe9f, 0xf9000a9f, 0xb9002a93, 0xa9414ff4,
    0xa8c27bfd, 0xd65f03c0,
};
// Older rustc/std BufReader<File>::with_capacity: Box<[u8]> at +0, pos/cap zeroed at
// +0x10..+0x20, bool byte zeroed at +0x20 (niche 2 for Option/Result), fd at +0x28.
constexpr uint32_t kWithCapacitySharedFirst[] = {
    0xa9be7bfd, 0xa9014ff4, 0x910003fd, 0x2a0203f3, 0xaa0003f4, 0xaa0103e0,
    kCall,      0xa9000680, 0xa9017e9f, 0x3900829f, 0xb9002a93, 0xa9414ff4,
    0xa8c27bfd, 0xd65f03c0,
};
// drop_in_place<Option<ZipArchive<BufReader<File>>>> (kReaderFirst): None when word 0 is
// null, then the reader at +0, then an atomic strong decrement of Arc<Shared> at +0x30
// that tail-calls drop_slow with the ArcInner pointer in x0.
constexpr uint32_t kDropOptionReaderFirst[] = {
    0xa9be7bfd, 0xf9000bf3, 0x910003fd, 0xf9400008, 0xb40001c8, 0xaa0003f3,
    kCall,      0xf9401a68, 0xc85f7d09, 0xf1000529, 0xc80afd09, 0x35ffffaa,
    0x540000c1, 0xd50339bf, 0xf9401a60, 0xf9400bf3, 0xa8c27bfd, kJump,
    0xf9400bf3, 0xa8c27bfd, 0xd65f03c0,
};
constexpr size_t kDropOptionReaderFirstReleaseJump = 17;
// Outlined 2-instruction helpers emitted by machine outlining in kSharedFirst drop glue:
// - prep: mov x19, x0; add x0, x0, #8; ret
// - load: ldr x0, [x19]; ldr x19, [sp, #0x10]; ret
constexpr uint32_t kSharedFirstPrepHelper[] = {0xaa0003f3u, 0x91002000u, 0xd65f03c0u};
constexpr uint32_t kSharedFirstLoadHelper[] = {0xf9400260u, 0xf9400bf3u, 0xd65f03c0u};
constexpr uint32_t kCapacity = 0x52a00021u; // mov w1, #0x10000
constexpr size_t kReaderBytes = 0x30;
constexpr size_t kArchiveBytes = 0x38;

uint32_t Word(const IconHighlightImage& im, size_t offset) {
    uint32_t v; memcpy(&v, im.base + offset, sizeof(v)); return v;
}
bool Executable(const IconHighlightImage& im, size_t offset, size_t length) {
    return kh::arm64::Contains(im, offset, length, true);
}
size_t Branch(const IconHighlightImage& im, size_t pc) {
    const int32_t delta = static_cast<int32_t>(Word(im, pc) << 6) >> 4;
    const int64_t dest = static_cast<int64_t>(pc) + delta;
    return dest > 0 && Executable(im, static_cast<size_t>(dest), 4)
        ? static_cast<size_t>(dest) : 0;
}
size_t CondBranch(const IconHighlightImage& im, size_t pc) {
    return kh::arm64::DecodeRelative(im, pc, 19, 5);
}
bool Body(const IconHighlightImage& im, size_t pc, const uint32_t* words, size_t count) {
    if (!Executable(im, pc, count * 4)) return false;
    for (size_t i = 0; i < count; ++i) {
        const bool branch = words[i] == kCall || words[i] == kJump;
        const uint32_t actual = Word(im, pc + 4 * i);
        if (branch ? (actual & kBranchMask) != words[i] || !Branch(im, pc + 4 * i)
                   : actual != words[i]) return false;
    }
    return true;
}
// Matches an inline two-word sequence or a `bl` to an exact 3-word outlined helper
// ending in `ret`. Advances *at on match.
bool StepOrHelper(const IconHighlightImage& im, size_t* at, const uint32_t helper[3]) {
    if (Executable(im, *at, 4) && (Word(im, *at) & kBranchMask) == kCall) {
        const size_t target = Branch(im, *at);
        if (target && Body(im, target, helper, 3)) {
            *at += 4;
            return true;
        }
        return false;
    }
    if (Executable(im, *at, 8) && Word(im, *at) == helper[0] && Word(im, *at + 4) == helper[1]) {
        *at += 8;
        return true;
    }
    return false;
}
// drop_in_place<Option<ZipArchive<BufReader<File>>>> (kSharedFirst): None when byte +0x28
// is 2, then drops reader at +0x08, then atomically decrements Arc<Shared> at +0x00 and
// tail-calls drop_slow with the ArcInner pointer in x0.
bool DropOptionSharedFirst(const IconHighlightImage& im, size_t drop, size_t* root) {
    *root = 0;
    if (!Executable(im, drop, 24)) return false;
    if (Word(im, drop) != 0xa9be7bfdu || Word(im, drop + 4) != 0xf9000bf3u ||
            Word(im, drop + 8) != 0x910003fdu || Word(im, drop + 12) != 0x3940a008u ||
            Word(im, drop + 16) != 0x7100091fu ||
            (Word(im, drop + 20) & 0xff00001fu) != 0x54000000u) return false;
    const size_t epilogue = CondBranch(im, drop + 20);
    if (!epilogue) return false;
    size_t at = drop + 24;
    if (!StepOrHelper(im, &at, kSharedFirstPrepHelper)) return false;
    if (!Executable(im, at, 32) || (Word(im, at) & kBranchMask) != kCall || !Branch(im, at))
        return false;
    at += 4;
    if (Word(im, at) != 0xf9400268u || Word(im, at + 4) != 0xc85f7d09u ||
            Word(im, at + 8) != 0xf1000529u || Word(im, at + 12) != 0xc80afd09u ||
            Word(im, at + 16) != 0x35ffffaau ||
            (Word(im, at + 20) & 0xff00001fu) != 0x54000001u ||
            CondBranch(im, at + 20) != epilogue ||
            Word(im, at + 24) != 0xd50339bfu) return false;
    at += 28;
    if (!StepOrHelper(im, &at, kSharedFirstLoadHelper)) return false;
    if (!Executable(im, at, 20) || Word(im, at) != 0xa8c27bfdu ||
            (Word(im, at + 4) & kBranchMask) != kJump) return false;
    const size_t release = Branch(im, at + 4);
    if (!release) return false;
    at += 8;
    if (at != epilogue || Word(im, at) != 0xf9400bf3u ||
            Word(im, at + 4) != 0xa8c27bfdu || Word(im, at + 8) != 0xd65f03c0u) return false;
    *root = release;
    return true;
}
// add xd, sp, #imm12 (no shift); returns the immediate or -1.
long AddSp(uint32_t word, uint32_t rd) {
    return (word & 0xffc003ffu) == (0x910003e0u | rd) ? long((word >> 10) & 0xfffu) : -1;
}
bool Frame(const IconHighlightImage& im, size_t pc) {
    return pc && Executable(im, pc, 16) && (Word(im, pc) & 0xffc07fffu) == 0xa9807bfdu;
}
bool Disjoint(long a, size_t a_len, long b, size_t b_len) {
    return a + long(a_len) <= b || b + long(b_len) <= a;
}
bool TerminatesFallthrough(const IconHighlightImage& im, size_t at) {
    const uint32_t word = Word(im, at);
    if ((word & kBranchMask) == kCall) return false;
    int64_t ignored = 0;
    return kh::arm64::DecodeAnyBranchTarget(word, at, &ignored) ||
           (word & 0xfe000000u) == 0xd6000000u; // br / blr / ret / exception
}
// Returns the constructor named by one call site at pc (the reader's `add x0, sp`)
// and stores the drop glue's drop_slow in *release and layout in *layout, or returns 0
// when the surrounding contract differs.
size_t Site(const IconHighlightImage& im, size_t pc, size_t* release, MamlZipLayout* layout) {
    *release = 0;
    *layout = MamlZipLayout::kReaderFirst;
    if (!Executable(im, pc, 12 * 4)) return 0;
    const long reader = AddSp(Word(im, pc), 0);
    if (reader < 0 || Word(im, pc + 4) != kCapacity ||
            (Word(im, pc + 8) & kBranchMask) != kCall) return 0;
    const size_t with_capacity = Branch(im, pc + 8);
    if (!with_capacity) return 0;
    const bool reader_first = Body(im, with_capacity, kWithCapacityReaderFirst,
            sizeof(kWithCapacityReaderFirst) / sizeof(kWithCapacityReaderFirst[0]));
    const bool shared_first = !reader_first && Body(im, with_capacity, kWithCapacitySharedFirst,
            sizeof(kWithCapacitySharedFirst) / sizeof(kWithCapacitySharedFirst[0]));
    if (!reader_first && !shared_first) return 0;
    const long result = AddSp(Word(im, pc + 12), 0);
    if (result < 0 || AddSp(Word(im, pc + 16), 1) != reader ||
            !Disjoint(reader, kReaderBytes, result, kArchiveBytes) ||
            (Word(im, pc + 20) & kBranchMask) != kCall) return 0;
    const size_t open = Branch(im, pc + 20);
    if (!open) return 0;

    size_t root = 0;
    if (reader_first) {
        // ldr x8, [sp, #result]; cbz x8 -> Err.
        const uint32_t load = Word(im, pc + 24);
        if ((load & 0xffc003ffu) != 0xf94003e8u ||
                long(((load >> 10) & 0xfffu) * 8) != result ||
                (Word(im, pc + 28) & 0xff00001fu) != 0xb4000008u) return 0;
        // The Ok path drops the previous Option<ZipArchive> along straight-line fall-through.
        for (size_t i = 8; i < 12 && !root; ++i) {
            const size_t at = pc + 4 * i;
            if ((Word(im, at) & kBranchMask) == kCall) {
                const size_t drop = Branch(im, at);
                if (drop && Body(im, drop, kDropOptionReaderFirst,
                        sizeof(kDropOptionReaderFirst) / sizeof(kDropOptionReaderFirst[0]))) {
                    root = Branch(im, drop + 4 * kDropOptionReaderFirstReleaseJump);
                    break;
                }
            } else if (TerminatesFallthrough(im, at)) {
                break;
            }
        }
    } else {
        // ldrb w8, [sp, #result+0x28]; cmp w8, #2; b.ne ok_pc.
        const uint32_t load = Word(im, pc + 24);
        if ((load & 0xffc003ffu) != 0x394003e8u ||
                long((load >> 10) & 0xfffu) != result + long(kZipSharedFirstErrTagOffset) ||
                Word(im, pc + 28) != 0x7100091fu ||
                (Word(im, pc + 32) & 0xff00001fu) != 0x54000001u) return 0;
        const size_t ok_pc = CondBranch(im, pc + 32);
        if (!ok_pc || !Executable(im, ok_pc, 16)) return 0;
        for (size_t i = 0; i < 4 && !root; ++i) {
            const size_t at = ok_pc + 4 * i;
            if ((Word(im, at) & kBranchMask) == kCall) {
                const size_t drop = Branch(im, at);
                if (drop && DropOptionSharedFirst(im, drop, &root)) break;
            } else if (TerminatesFallthrough(im, at)) {
                break;
            }
        }
    }
    // The constructor and drop_slow are ordinary frames: stp x29, x30, [sp, #-imm]!
    if (!Frame(im, root) || !Frame(im, open)) return 0;
    *release = root;
    *layout = shared_first ? MamlZipLayout::kSharedFirst : MamlZipLayout::kReaderFirst;
    return open;
}
bool Reject(const char** out, const char* why) {
    if (out) *out = why;
    return false;
}
}

bool ResolveMamlZipShare(const IconHighlightImage& im, uintptr_t release_root,
                         MamlZipShareTargets* out, const char** rejection) {
    if (rejection) *rejection = nullptr;
    if (!out) return Reject(rejection, "missing ZIP share output");
    *out = {};
    const uintptr_t base = reinterpret_cast<uintptr_t>(im.base);
    if (release_root && (release_root <= base || release_root - base >= im.size))
        return Reject(rejection, "ZIP release root outside the image");
    const size_t expected = release_root ? size_t(release_root - base) : 0;
    if (!ValidateArm64DartImage(im)) return Reject(rejection, "invalid ZIP runtime ELF ranges");
    size_t open = 0, root = 0, sites = 0;
    MamlZipLayout layout = MamlZipLayout::kReaderFirst;
    for (size_t i = 0; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if (!r.executable || r.end - r.begin < 12 * 4) continue;
        for (size_t pc = (r.begin + 3) & ~size_t{3}; pc + 4 <= r.end; pc += 4) {
            if (Word(im, pc) != kCapacity || pc < r.begin + 4) continue;
            size_t release = 0;
            MamlZipLayout site_layout = MamlZipLayout::kReaderFirst;
            const size_t found = Site(im, pc - 4, &release, &site_layout);
            if (!found || (expected && release != expected)) continue;
            if ((open && open != found) || (root && root != release) ||
                    (sites && layout != site_layout))
                return Reject(rejection, "ambiguous ZIP archive constructor");
            open = found;
            root = release;
            layout = site_layout;
            if (++sites > 4) return Reject(rejection, "unbounded ZIP archive call sites");
        }
    }
    if (!open) return Reject(rejection, "ZIP archive constructor contract changed");
    out->open = base + open;
    out->release = base + root;
    out->call_sites = sites;
    out->layout = layout;
    return true;
}
