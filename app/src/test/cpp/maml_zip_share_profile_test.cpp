// SPDX-License-Identifier: Apache-2.0
// Usage: maml_zip_share_profile_test <librust_maml_sdk.so> <drop_slow rva> <constructor rva>
//        <call-site rva> [<call-site rva>...]
//        maml_zip_share_profile_test <librust_maml_sdk.so> --reject
// The second form requires an SDK with another ZipArchive layout to fail closed.
// The call-site RVA is the reader's `add x0, sp, #imm` before `mov w1, #0x10000`.
// Each contract is checked with the release resolver's root and with the root derived
// from the drop glue (release_root 0), which SDKs unknown to that resolver use.
#include "maml_zip_release_profile.h"
#include "maml_zip_share_profile.h"
#include <assert.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <fstream>
#include <functional>
#include <iterator>
#include <vector>

namespace {
std::vector<uint8_t> mapped;
std::vector<IconHighlightRange> ranges;
size_t checks = 0;

uint32_t Read(const std::vector<uint8_t>& bytes, size_t at) {
    uint32_t value; memcpy(&value, bytes.data() + at, 4); return value;
}
void Write(std::vector<uint8_t>& bytes, size_t at, uint32_t value) {
    memcpy(bytes.data() + at, &value, 4);
}
size_t Target(const std::vector<uint8_t>& bytes, size_t at) {
    const int32_t delta = static_cast<int32_t>(Read(bytes, at) << 6) >> 4;
    return size_t(int64_t(at) + delta);
}
size_t CondTarget(const std::vector<uint8_t>& bytes, size_t at) {
    const uint32_t imm = (Read(bytes, at) >> 5) & 0x7ffffu;
    const int64_t delta = (int64_t(imm) - ((imm & (1u << 18)) ? (int64_t{1} << 19) : 0)) * 4;
    return size_t(int64_t(at) + delta);
}
uint32_t Redirect(uint32_t original, size_t at, size_t target) {
    const int64_t delta = int64_t(target) - int64_t(at);
    return (original & 0xfc000000u) | (uint32_t(delta / 4) & 0x03ffffffu);
}
constexpr size_t kDerive = ~size_t{0};
bool Resolve(std::vector<uint8_t>& image, size_t root, MamlZipShareTargets* out, const char** why) {
    IconHighlightImage view{image.data(), image.size(), ranges.data(), ranges.size()};
    const uintptr_t release = root == kDerive ? 0 : reinterpret_cast<uintptr_t>(image.data()) + root;
    return ResolveMamlZipShare(view, release, out, why);
}
void RejectWith(const char* label, size_t root, const std::function<void(std::vector<uint8_t>&)>& mutate) {
    std::vector<uint8_t> copy = mapped;
    mutate(copy);
    MamlZipShareTargets out{};
    out.open = 1;
    const char* why = nullptr;
    if (Resolve(copy, root, &out, &why)) {
        fprintf(stderr, "mutation admitted (%s root): %s\n", root == kDerive ? "derived" : "given", label);
        exit(1);
    }
    assert(out.open == 0 && out.release == 0 && why);
    ++checks;
}
// Contract mutations are rejected whether the root is given or derived.
void Reject(const char* label, size_t root, const std::function<void(std::vector<uint8_t>&)>& mutate) {
    RejectWith(label, root, mutate);
    RejectWith(label, kDerive, mutate);
}
}

int main(int argc, char** argv) {
    assert(argc == 3 || argc >= 5);
    std::ifstream file(argv[1], std::ios::binary);
    std::vector<uint8_t> bytes((std::istreambuf_iterator<char>(file)), {});
    assert(bytes.size() >= 64);
    const auto u16 = [&](size_t at) { uint16_t v; memcpy(&v, bytes.data() + at, 2); return v; };
    const auto u64 = [&](size_t at) { uint64_t v; memcpy(&v, bytes.data() + at, 8); return v; };
    struct Segment { uint32_t type, flags; uint64_t offset, vaddr, paddr, filesz, memsz, align; };
    std::vector<Segment> loads;
    size_t size = 0;
    for (size_t i = 0; i < u16(56); ++i) {
        Segment p;
        memcpy(&p, bytes.data() + u64(32) + i * sizeof(p), sizeof(p));
        if (p.type != 1 || !(p.flags & 4) || !p.memsz) continue;
        if (size < p.vaddr + p.memsz) size = p.vaddr + p.memsz;
        ranges.push_back({p.vaddr, p.vaddr + p.memsz, bool(p.flags & 1)});
        loads.push_back(p);
    }
    mapped.assign(size, 0);
    for (const auto& p : loads) memcpy(mapped.data() + p.vaddr, bytes.data() + p.offset, p.filesz);
    if (argc == 3) {
        assert(!strcmp(argv[2], "--reject"));
        MamlZipShareTargets out{};
        const char* why = nullptr;
        if (Resolve(mapped, kDerive, &out, &why)) {
            fprintf(stderr, "unknown ZipArchive layout admitted\n"); return 1;
        }
        assert(out.open == 0 && why);
        printf("maml-zip-share: rejected (%s)\n", why);
        return 0;
    }
    const size_t root = strtoull(argv[2], nullptr, 0);
    const size_t open = strtoull(argv[3], nullptr, 0);
    std::vector<size_t> sites;
    for (int i = 4; i < argc; ++i) sites.push_back(strtoull(argv[i], nullptr, 0));

    // When the production release resolver knows this SDK it names the same drop_slow.
    IconHighlightImage view{mapped.data(), mapped.size(), ranges.data(), ranges.size()};
    uintptr_t release = 0;
    const char* why = nullptr;
    const bool release_known = ResolveMamlZipRelease(view, &release, &why);
    if (release_known) assert(release == reinterpret_cast<uintptr_t>(mapped.data()) + root);
    MamlZipLayout detected_layout = MamlZipLayout::kReaderFirst;
    for (const size_t given : {root, kDerive}) {
        MamlZipShareTargets out{};
        if (!Resolve(mapped, given, &out, &why)) {
            fprintf(stderr, "share resolution failed: %s\n", why); return 1;
        }
        assert(out.open == reinterpret_cast<uintptr_t>(mapped.data()) + open);
        assert(out.release == reinterpret_cast<uintptr_t>(mapped.data()) + root);
        assert(out.call_sites == sites.size());
        detected_layout = out.layout;
        checks += 2;
    }

    const size_t with_capacity = Target(mapped, sites[0] + 8);
    assert(Target(mapped, sites[0] + 20) == open);
    RejectWith("wrong release root", root + 4, [](std::vector<uint8_t>&) {});
    RejectWith("release root outside image", mapped.size() + 64, [](std::vector<uint8_t>&) {});
    Reject("reader fd moved", root, [&](std::vector<uint8_t>& m) { Write(m, with_capacity + 40, 0xb9002e93); });
    Reject("reader buffer zeroed differently", root, [&](std::vector<uint8_t>& m) { Write(m, with_capacity + 36, 0xd503201f); });
    if (detected_layout == MamlZipLayout::kReaderFirst) {
        const size_t drop = Target(mapped, sites[0] + 36);
        Reject("Arc moved in drop glue", root, [&](std::vector<uint8_t>& m) { Write(m, drop + 28, 0xf9401e68); });
        Reject("drop glue releases elsewhere", root, [&](std::vector<uint8_t>& m) {
            Write(m, drop + 68, Redirect(Read(m, drop + 68), drop + 68, root + 8)); });
        RejectWith("drop glue releases into a non-frame", kDerive, [&](std::vector<uint8_t>& m) {
            Write(m, drop + 68, Redirect(Read(m, drop + 68), drop + 68, root + 4)); });
        Reject("non-atomic strong decrement", root, [&](std::vector<uint8_t>& m) { Write(m, drop + 32, 0xf9400109); });
        Reject("all Err tests changed", root, [&](std::vector<uint8_t>& m) {
            for (const size_t site : sites) Write(m, site + 28, 0xb5000108); });
        Reject("all Ok paths return before drop", root, [&](std::vector<uint8_t>& m) {
            for (const size_t site : sites) Write(m, site + 32, 0xd65f03c0); });
    } else {
        const size_t ok_pc = CondTarget(mapped, sites[0] + 32);
        size_t drop = 0;
        for (size_t i = 0; i < 4 && !drop; ++i) {
            if ((Read(mapped, ok_pc + 4 * i) & 0xfc000000u) == 0x94000000u)
                drop = Target(mapped, ok_pc + 4 * i);
        }
        assert(drop != 0);
        const bool prep_outlined = (Read(mapped, drop + 24) & 0xfc000000u) == 0x94000000u;
        const size_t arc_load = drop + (prep_outlined ? 32 : 36);
        const size_t after_dmb = arc_load + 28;
        const bool load_outlined = (Read(mapped, after_dmb) & 0xfc000000u) == 0x94000000u;
        const size_t release_jump = after_dmb + (load_outlined ? 8 : 12);
        Reject("Arc moved in drop glue", root, [&](std::vector<uint8_t>& m) { Write(m, arc_load, 0xf9400668); });
        Reject("drop glue releases elsewhere", root, [&](std::vector<uint8_t>& m) {
            Write(m, release_jump, Redirect(Read(m, release_jump), release_jump, root + 8)); });
        RejectWith("drop glue releases into a non-frame", kDerive, [&](std::vector<uint8_t>& m) {
            Write(m, release_jump, Redirect(Read(m, release_jump), release_jump, root + 4)); });
        Reject("non-atomic strong decrement", root, [&](std::vector<uint8_t>& m) { Write(m, arc_load + 4, 0xf9400109); });
        if (prep_outlined) {
            const size_t helper = Target(mapped, drop + 24);
            Reject("prep helper reader offset changed", root, [&](std::vector<uint8_t>& m) {
                Write(m, helper + 4, 0x91004000); });
        }
        if (load_outlined) {
            const size_t helper = Target(mapped, after_dmb);
            Reject("load helper Arc offset changed", root, [&](std::vector<uint8_t>& m) {
                Write(m, helper, 0xf9400660); });
        }
        Reject("all Err tag checks changed", root, [&](std::vector<uint8_t>& m) {
            for (const size_t site : sites) Write(m, site + 28, 0x71000d1f); });
        Reject("all Ok paths return before drop", root, [&](std::vector<uint8_t>& m) {
            for (const size_t site : sites) Write(m, CondTarget(m, site + 32), 0xd65f03c0); });
    }
    // An inline hook rewrites drop_slow's frame, so the share resolver must read the image
    // before InstallMamlZipRelease patches the release root it was given.
    Reject("release root already patched by an inline hook", root, [&](std::vector<uint8_t>& m) {
        Write(m, root, 0x58000051); Write(m, root + 4, 0xd61f0220); });
    Reject("constructor is not a frame", root, [&](std::vector<uint8_t>& m) { Write(m, open, 0xd503201f); });
    Reject("all capacities changed", root, [&](std::vector<uint8_t>& m) {
        for (const size_t site : sites) Write(m, site + 4, 0x52a00041); });
    Reject("all results overlap readers", root, [&](std::vector<uint8_t>& m) {
        for (const size_t site : sites) Write(m, site + 12, (Read(m, site + 12) & ~(0xfffu << 10)) |
            (((Read(m, site) >> 10) & 0xfffu) + 8) << 10); });
    Reject("all results loaded from another slot", root, [&](std::vector<uint8_t>& m) {
        for (const size_t site : sites) Write(m, site + 24, Read(m, site + 24) + (1u << 10)); });
    Reject("all readers swapped with results", root, [&](std::vector<uint8_t>& m) {
        for (const size_t site : sites) Write(m, site + 16, 0x910123e1); });
    if (sites.size() > 1) {
        Reject("ambiguous constructor", root, [&](std::vector<uint8_t>& m) {
            const size_t at = sites[1] + 20;
            Write(m, at, Redirect(Read(m, at), at, with_capacity)); });
        // One broken site leaves the other contract authoritative.
        std::vector<uint8_t> copy = mapped;
        Write(copy, sites[1] + 4, 0x52a00041);
        for (const size_t given : {root, kDerive}) {
            MamlZipShareTargets one{};
            assert(Resolve(copy, given, &one, &why) &&
                   one.open == reinterpret_cast<uintptr_t>(copy.data()) + open &&
                   one.layout == detected_layout && one.call_sites == 1);
            ++checks;
        }
    }
    printf("maml-zip-share: %zu checks, constructor=%#zx, call_sites=%zu, layout=%s, release_resolver=%s\n",
           checks, open, sites.size(),
           detected_layout == MamlZipLayout::kSharedFirst ? "shared-first" : "reader-first",
           release_known ? "matched" : "unknown");
    return 0;
}
