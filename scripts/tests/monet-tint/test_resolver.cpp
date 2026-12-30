// SPDX-License-Identifier: Apache-2.0
// External ELF fixtures only. The same resolver runs on every supplied build.
#include "monet_tint_profile.h"
#include "monet_image_identity.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include <stdlib.h>
#include <fstream>
#include <iterator>
#include <vector>

struct Header {
    uint8_t ident[16]; uint16_t type, machine; uint32_t version;
    uint64_t entry, phoff, shoff; uint32_t flags;
    uint16_t ehsize, phentsize, phnum, shentsize, shnum, shstrndx;
};
struct Program { uint32_t type, flags; uint64_t offset, va, pa, filesz, memsz, align; };
struct Section { uint32_t name, type; uint64_t flags, addr, offset, size; uint32_t link, info; uint64_t align, entry; };
struct Symbol { uint32_t name; uint8_t info, other; uint16_t index; uint64_t value, size; };

int main(int argc, char** argv) {
    if ((argc != 3 && argc != 8 && argc != 12) || strcmp(argv[1], "--library")) return 2;
    uint8_t digest[32];
    assert(HashMonetLibrary(argv[2], digest));
    std::ifstream input(argv[2], std::ios::binary);
    std::vector<uint8_t> file((std::istreambuf_iterator<char>(input)), {});
    assert(file.size() > sizeof(Header));
    const auto& header = *reinterpret_cast<const Header*>(file.data());
    assert(header.phentsize == sizeof(Program) && header.shentsize == sizeof(Section));
    const auto* programs = reinterpret_cast<const Program*>(file.data() + header.phoff);
    size_t size = 0;
    for (size_t i = 0; i < header.phnum; ++i) if (programs[i].type == 1) size = std::max(size, size_t(programs[i].va + programs[i].memsz));
    assert(size < 0x8000000);
    std::vector<uint8_t> mapped(size);
    const uintptr_t base = reinterpret_cast<uintptr_t>(mapped.data());
    std::vector<MonetTintImageRange> ranges;
    for (size_t i = 0; i < header.phnum; ++i) {
        const auto& p = programs[i];
        if (p.type != 1) continue;
        assert(p.offset + p.filesz <= file.size());
        memcpy(mapped.data() + p.va, file.data() + p.offset, p.filesz);
        if (p.flags & 4) ranges.push_back({base + p.va, size_t(p.memsz), bool(p.flags & 1)});
    }
    const auto* sections = reinterpret_cast<const Section*>(file.data() + header.shoff);
    uintptr_t snapshot = 0, build_id = 0;
    for (size_t i = 0; i < header.shnum; ++i) {
        if (sections[i].type != 11) continue;
        const auto& s = sections[i];
        const auto* symbols = reinterpret_cast<const Symbol*>(file.data() + s.offset);
        const char* names = reinterpret_cast<const char*>(file.data() + sections[s.link].offset);
        for (size_t j = 0; j < s.size / sizeof(Symbol); ++j) {
            if (!strcmp(names + symbols[j].name, "_kDartIsolateSnapshotInstructions")) snapshot = base + symbols[j].value;
            if (!strcmp(names + symbols[j].name, "_kDartSnapshotBuildId")) build_id = base + symbols[j].value;
        }
    }
    MonetTintImageView image{base, snapshot, build_id, ranges.data(), ranges.size(), digest};
    MonetTintProfile profile{};
    const char* reason = nullptr;
    if (!ResolveMonetTintProfile(image, &profile, &reason)) {
        fprintf(stderr, "Resolver rejected: %s\n", reason); return 1;
    }
    const MonetTintProfile good = profile;
    PublishMonetTintCallers(good);
    assert(kh_monet_filter_pool_offset == good.filter_pool_offset && kh_monet_controller_cid == good.controller_cid);
    unsigned rejects = 0;
    auto reject = [&](const MonetTintImageView& candidate) {
        memset(&profile, 0x5a, sizeof(profile));
        assert(!ResolveMonetTintProfile(candidate, &profile, &reason));
        const MonetTintProfile empty{};
        assert(!memcmp(&profile, &empty, sizeof(empty)) && reason);
        assert(kh_tint_caller == good.tint_caller && kh_monet_filter_pool_offset == good.filter_pool_offset);
        ++rejects;
    };
    auto mutate = [&](uintptr_t address, uint32_t mask) {
        auto* word = reinterpret_cast<uint32_t*>(address); *word ^= mask; reject(image); *word ^= mask;
    };
    // Changes to actual entry ABI, callers, control flow and unrelated BL targets
    // cannot be admitted merely because a scan found the same four-word prefix.
    mutate(reinterpret_cast<uintptr_t>(good.tint_entry) + 4, 0x40);
    mutate(reinterpret_cast<uintptr_t>(good.filter_equals_entry) + 4, 0x40);
    mutate(reinterpret_cast<uintptr_t>(good.enabled_equals_entry) + 4, 0x40);
    mutate(good.tint_caller - 4, 1);
    mutate(good.render_equals_caller - 4, 1);
    mutate(good.layer_equals_caller - 4, 1);
    mutate(good.settings_setter_caller - 4, 1);
    mutate(good.enabled_equals_caller - 4, 1);
    if (good.cache_branch) {
        assert(good.cache_clear_entry && good.cache_get_entry &&
               good.color_setter_branch == good.enabled_equals_caller &&
               good.color_setter_caller == good.settings_setter_caller + 0x84 &&
               good.ever_call && good.ever_call_expected &&
               good.ever_compose_entry && good.ever_load_entry);
        const uintptr_t changed = good.cache_branch - 0xc4;
        const uintptr_t load_settings = good.color_setter_caller - 0x134;
        for (size_t off : {size_t(0x5c), size_t(0xc0), size_t(0xc4), size_t(0x10c), size_t(0x110)}) {
            mutate(changed + off, 1);
        }
        mutate(load_settings + 0xd8, 1);
        mutate(load_settings + 0x130, 1);
        mutate(good.cache_clear_entry, 1);
        mutate(good.cache_get_entry, 1);
        mutate(good.color_setter_branch, 1);
        mutate(good.ever_call, 1);
        mutate(good.ever_call - 0x24, 1);
    }
    if (argc == 12) {
        auto symbol = [&](int i) { return base + strtoull(argv[i], nullptr, 0); };
        assert(good.cache_branch == symbol(10) + 0xc4);
        assert(good.ever_load_entry == symbol(8));
        mutate(symbol(8) + 0x6c, 1);
        mutate(symbol(8) + 0x128, 1);
        mutate(symbol(8) + 0x544, 1);
        mutate(symbol(9) + 0x1fc, 0x400);
        mutate(symbol(9) + 0x200, 1);
        mutate(symbol(11) + 0x88, 1);
        mutate(symbol(11) + 0xb0, 1);
    }
    if (argc >= 8) {
        assert((argc == 12) == bool(good.cache_branch));
        assert(!strcmp(argv[3], "--widget-contract"));
        const uintptr_t foreground = base + strtoull(argv[4], nullptr, 0);
        const size_t foreground_size = strtoull(argv[5], nullptr, 0);
        const uintptr_t render = base + strtoull(argv[6], nullptr, 0);
        const size_t render_size = strtoull(argv[7], nullptr, 0);
        assert(good.render_equals_caller > render && good.render_equals_caller <= render+render_size);
        // The offline symbol oracle supplies complete body spans. Mutating
        // interiors and tails must reject even when entry/call edges survive.
        for (const auto& body : {std::pair{foreground, foreground_size},
                                std::pair{foreground+foreground_size, size_t(0x1a0)},
                                std::pair{render, render_size}}) {
            assert(body.first >= base && body.first-base+body.second <= mapped.size());
            for (size_t offset : {size_t(16), (body.second/2)&~size_t(3), body.second-8})
                mutate(body.first+offset, 0x40000000u);
        }
    }
    auto bad = image; bad.verified_file_sha256 = nullptr; reject(bad);
    bad = image; bad.readable_ranges = nullptr; reject(bad);
    bad = image; bad.readable_range_count = 0; reject(bad);
    bad = image; bad.readable_range_count = 33; reject(bad);
    bad = image; ++bad.snapshot_instructions; reject(bad);
    bad = image; ++bad.snapshot_build_id; reject(bad);
    bad = image; bad.load_bias = 1; reject(bad);
    bad = image; bad.load_bias = UINTPTR_MAX - 16; reject(bad);
    for (auto& range : ranges) {
        const auto saved = range;
        if (range.executable) { range.executable = false; reject(image); range = saved; }
    }
    // Build IDs and whole-file digests do not act as a version allowlist.
    *reinterpret_cast<uint8_t*>(build_id + 16) ^= 1;
    digest[0] ^= 1;
    assert(ResolveMonetTintProfile(image, &profile, &reason));
    *reinterpret_cast<uint8_t*>(build_id + 16) ^= 1;
    digest[0] ^= 1;
    assert(ResolveMonetTintProfile(image, &profile, &reason));
    printf("{\"resolver_rejections\":%u,\"dynamic_image_accepted\":true,\"outputs_cleared\":true,"
        "\"globals_preserved\":true,\"tint_rva\":%zu,\"cache_branch\":%zu,\"filter_pool\":%zu,\"controller_slot\":%zu,"
        "\"controller_cid\":%u,\"rx_int_cid\":%u,\"rx_bool_cid\":%u}\n",
        rejects, size_t(reinterpret_cast<uintptr_t>(profile.tint_entry) - base),
        profile.cache_branch ? size_t(profile.cache_branch - base) : 0,
        size_t(profile.filter_pool_offset), size_t(profile.controller_field_offset),
        profile.controller_cid, profile.rx_int_cid, profile.rx_bool_cid);
}
