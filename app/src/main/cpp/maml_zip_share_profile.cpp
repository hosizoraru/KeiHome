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
constexpr uint32_t kWithCapacity[] = {
    0xa9be7bfd, 0xa9014ff4, 0x910003fd, 0x2a0203f3, 0xaa0003f4, 0xaa0103e0,
    kCall,      0xa9000680, 0xa901fe9f, 0xf9000a9f, 0xb9002a93, 0xa9414ff4,
    0xa8c27bfd, 0xd65f03c0,
};
// drop_in_place<Option<ZipArchive<BufReader<File>>>>: None when word 0 is null, then
// the reader, then an atomic strong decrement of Arc<Shared> at +0x30 that tail-calls
// drop_slow with the ArcInner pointer in x0.
constexpr uint32_t kDropOption[] = {
    0xa9be7bfd, 0xf9000bf3, 0x910003fd, 0xf9400008, 0xb40001c8, 0xaa0003f3,
    kCall,      0xf9401a68, 0xc85f7d09, 0xf1000529, 0xc80afd09, 0x35ffffaa,
    0x540000c1, 0xd50339bf, 0xf9401a60, 0xf9400bf3, 0xa8c27bfd, kJump,
    0xf9400bf3, 0xa8c27bfd, 0xd65f03c0,
};
constexpr size_t kDropOptionReleaseJump = 17;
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
// Returns the constructor named by one call site at pc (the reader's `add x0, sp`)
// and stores the drop glue's drop_slow in *release, or returns 0 when the surrounding
// contract differs.
size_t Site(const IconHighlightImage& im, size_t pc, size_t* release) {
    *release = 0;
    if (!Executable(im, pc, 12 * 4)) return 0;
    const long reader = AddSp(Word(im, pc), 0);
    if (reader < 0 || Word(im, pc + 4) != kCapacity ||
            (Word(im, pc + 8) & kBranchMask) != kCall) return 0;
    const size_t with_capacity = Branch(im, pc + 8);
    if (!with_capacity || !Body(im, with_capacity, kWithCapacity,
            sizeof(kWithCapacity) / sizeof(kWithCapacity[0]))) return 0;
    const long result = AddSp(Word(im, pc + 12), 0);
    if (result < 0 || AddSp(Word(im, pc + 16), 1) != reader ||
            !Disjoint(reader, kReaderBytes, result, kArchiveBytes) ||
            (Word(im, pc + 20) & kBranchMask) != kCall) return 0;
    const size_t open = Branch(im, pc + 20);
    // ldr x8, [sp, #result]; cbz x8 -> Err.
    const uint32_t load = Word(im, pc + 24);
    if (!open || (load & 0xffc003ffu) != 0xf94003e8u ||
            long(((load >> 10) & 0xfffu) * 8) != result ||
            (Word(im, pc + 28) & 0xff00001fu) != 0xb4000008u) return 0;
    // The Ok path drops the previous Option<ZipArchive> within the next three words.
    size_t root = 0;
    for (size_t i = 8; i < 12 && !root; ++i) {
        const size_t at = pc + 4 * i;
        if ((Word(im, at) & kBranchMask) != kCall) continue;
        const size_t drop = Branch(im, at);
        if (drop && Body(im, drop, kDropOption, sizeof(kDropOption) / sizeof(kDropOption[0])))
            root = Branch(im, drop + 4 * kDropOptionReleaseJump);
    }
    // The constructor and drop_slow are ordinary frames: stp x29, x30, [sp, #-imm]!
    if (!Frame(im, root) || !Frame(im, open)) return 0;
    *release = root;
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
    for (size_t i = 0; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if (!r.executable || r.end - r.begin < 12 * 4) continue;
        for (size_t pc = (r.begin + 3) & ~size_t{3}; pc + 4 <= r.end; pc += 4) {
            if (Word(im, pc) != kCapacity || pc < r.begin + 4) continue;
            size_t release = 0;
            const size_t found = Site(im, pc - 4, &release);
            if (!found || (expected && release != expected)) continue;
            if ((open && open != found) || (root && root != release))
                return Reject(rejection, "ambiguous ZIP archive constructor");
            open = found;
            root = release;
            if (++sites > 4) return Reject(rejection, "unbounded ZIP archive call sites");
        }
    }
    if (!open) return Reject(rejection, "ZIP archive constructor contract changed");
    out->open = base + open;
    out->release = base + root;
    out->call_sites = sites;
    return true;
}
