// SPDX-License-Identifier: Apache-2.0
#include "monet_image_recovery.h"
#include <assert.h>
#include <stdio.h>
#include <string.h>
#include <algorithm>
#include <fstream>
#include <iterator>
#include <utility>
#include <vector>

struct Header {
    uint8_t ident[16]; uint16_t type, machine; uint32_t version;
    uint64_t entry, phoff, shoff; uint32_t flags;
    uint16_t ehsize, phentsize, phnum, shentsize, shnum, shstrndx;
};
struct Program { uint32_t type, flags; uint64_t offset, va, pa, filesz, memsz, align; };

int main(int argc, char** argv) {
    if (argc != 2) return 2;
    std::ifstream input(argv[1], std::ios::binary);
    std::vector<uint8_t> file((std::istreambuf_iterator<char>(input)), {});
    assert(file.size() >= sizeof(Header));
    Header header; memcpy(&header, file.data(), sizeof(header));
    assert(!memcmp(header.ident, "\177ELF\2\1", 6) && header.machine == 183);
    assert(header.phentsize == sizeof(Program) && header.phnum <= 16);
    assert(header.phoff <= file.size() && header.phnum*sizeof(Program) <= file.size()-header.phoff);
    std::vector<Program> programs(header.phnum);
    memcpy(programs.data(), file.data()+header.phoff, programs.size()*sizeof(Program));
    size_t size = 0;
    for (const auto& p : programs) if (p.type == 1) {
        assert(p.va < 0x8000000 && p.memsz < 0x8000000-p.va);
        size = std::max(size, size_t(p.va+p.memsz));
    }
    size = (size+4095)&~size_t(4095);
    std::vector<uint8_t> mapped(size+4096);
    const uintptr_t base = reinterpret_cast<uintptr_t>(mapped.data());
    std::vector<MonetSelectionImageRange> ranges;
    for (const auto& p : programs) if (p.type == 1) {
        assert(p.offset <= file.size() && p.filesz <= file.size()-p.offset && p.filesz <= p.memsz);
        memcpy(mapped.data()+p.va, file.data()+p.offset, p.filesz);
        if (p.flags & 4) ranges.push_back({base+p.va, size_t(p.memsz), bool(p.flags & 1)});
    }
    MonetSelectionImageView view{base, ranges.data(), ranges.size()};
    MonetImageRecoveryProfile profile{};
    const char* reason = nullptr;
    if (!ResolveMonetImageRecovery(view, &profile, &reason)) {
        fprintf(stderr, "Rejected %s: %s\n", argv[1], reason); return 1;
    }
    const auto good = profile;
    unsigned rejects = 0, positives = 1;
    auto reject = [&](const MonetSelectionImageView& candidate) {
        memset(&profile, 0xa5, sizeof(profile));
        assert(!ResolveMonetImageRecovery(candidate, &profile, &reason));
        const MonetImageRecoveryProfile empty{};
        assert(!memcmp(&profile, &empty, sizeof(empty)) && reason);
        ++rejects;
    };
    auto positive = [&] {
        const bool accepted = ResolveMonetImageRecovery(view, &profile, &reason);
        if (!accepted) fprintf(stderr, "Positive %u rejected: %s\n", positives, reason);
        assert(accepted); ++positives;
    };
    auto word = [](uintptr_t pc) -> uint32_t& { return *reinterpret_cast<uint32_t*>(pc); };
    auto mutate = [&](uintptr_t pc, uint32_t mask) {
        word(pc) ^= mask; reject(view); word(pc) ^= mask;
    };
    // Every opcode in the complete guarded-clone contract remains mandatory.
    // Bit 30 is retained by all existing relocation masks.
    for (size_t offset = 0; offset < 0x100; offset += 4)
        mutate(good.guarded_clone+offset, 0x40000000u);
    auto branch = [](uintptr_t pc, uintptr_t target, uint32_t op) {
        const int64_t delta = int64_t(target)-int64_t(pc);
        assert(delta%4 == 0 && delta >= -(int64_t{1}<<27) && delta < (int64_t{1}<<27));
        return op | (uint32_t(delta/4)&0x3ffffffu);
    };
    // Body mutations include the original frame spill/reload, bool check,
    // compressed heap reconstruction, backing identity and setter disposal.
    for (uintptr_t entry : {good.clone, good.dispose, good.raw_update, good.raw_create,
                           good.render_set, good.render_dispose, good.guarded_clone}) mutate(entry+4, 0x40);
    for (uintptr_t pc : {good.raw_update+8, good.raw_update+0x20, good.raw_update+0x84,
                        good.raw_update+0x64, good.clone+0xc, good.clone+0x14,
                        good.clone+0x18, good.clone+0x3c, good.dispose+0xc,
                        good.render_set+0x18, good.render_set+0x48, good.render_set+0x50,
                        good.render_set+0x58, good.render_set+0x60, good.render_set+0x1e4,
                        good.render_dispose+0x34}) mutate(pc, 0x1000);
    // BL relocation is allowed only when the ownership edges still agree.
    for (uintptr_t pc : {good.clone+0x34, good.raw_update+0x78, good.raw_update+0x8c,
                        good.raw_create+0x38, good.render_alloc_call, good.render_set+0x64,
                        good.render_set+0x1d4, good.render_dispose+0x2c}) mutate(pc, 1);
    for (uintptr_t allocator : {good.image_allocator, good.render_allocator}) {
        mutate(allocator, 0x2000); // wrong allocation size
        mutate(allocator+4, 0x20); // mismatched CID
        const uint32_t saved = word(allocator+8);
        word(allocator+8) = branch(allocator+8, base, 0x14000000u); // non-executable target
        reject(view); word(allocator+8) = saved;
    }
    mutate(good.image_cast+12, 0x20);
    mutate(good.image_cast+28, 0x20);
    mutate(good.image_cid_check, 0x20);
    mutate(good.image_cast_call, 1);
    mutate(good.image_clone_call, 1);
    std::vector<uintptr_t> tail_pcs;
    uintptr_t tail_pc=0,closure_pc=0,closure_pair_load=0;
    for(uintptr_t pc=good.guarded_clone;pc<good.guarded_clone+0x100;pc+=4) {
        const uint32_t op=word(pc),reg=op&31u;
        if((op&0xfc000000u)==0x14000000u) {
            const uintptr_t target=pc+(((int64_t(op&0x3ffffff)^0x2000000)-0x2000000)*4);
            if(target<good.guarded_clone||target>=good.guarded_clone+0x100) {
                if (tail_pc) {
                    const auto first = word(tail_pc);
                    assert(target == tail_pc + (((int64_t(first & 0x3ffffff) ^ 0x2000000)-0x2000000)*4));
                    mutate(pc, 1);
                } else tail_pc=pc;
                tail_pcs.push_back(pc);
            }
        }
        if (pc+12 > good.guarded_clone+0x100 ||
            (op&0xffc003ffu) != (0x91400360u|reg)) continue;
        const uint32_t pair_load = 0xa940141eu | (reg<<5u);
        if ((word(pc+4)&0xffc07fffu) == pair_load && word(pc+8) == 0xd63f03c0u) {
            closure_pc = pc;
            closure_pair_load = pc+4;
        } else if (pc+16 <= good.guarded_clone+0x100 &&
            (word(pc+4)&0xffc003ffu) == (0x91000000u|(reg<<5u)|reg) &&
            word(pc+8) == pair_load && word(pc+12) == 0xd63f03c0u) {
            closure_pc = pc;
            closure_pair_load = pc+8;
        }
    }
    assert(tail_pc&&closure_pc);
    mutate(tail_pc,1); // a different helper target is not a relocation
    mutate(closure_pc,1u<<22); // PP page shift
    mutate(closure_pair_load,1u<<22); // pair-load addressing mode
    mutate(closure_pair_load,1u<<10); // closure context register
    mutate(good.raw_update+0x3c, 0x20);
    const uint32_t w = word(good.image_allocator+8);
    const uintptr_t generic = good.image_allocator+8+(((int64_t(w&0x3ffffff)^0x2000000)-0x2000000)*4);
    mutate(generic+28, 0x20); // actual header write
    mutate(generic+56, 0x400); // return tag

    auto bad = view; bad.readable_ranges = nullptr; reject(bad);
    bad = view; bad.readable_range_count = 0; reject(bad);
    bad = view; bad.readable_range_count = 17; reject(bad);
    bad = view; bad.load_bias = UINTPTR_MAX-4; reject(bad);
    bad = view; bad.load_bias = 0; reject(bad);
    assert(!ResolveMonetImageRecovery(view, nullptr, &reason) && reason); ++rejects;
    for (auto& r : ranges) if (r.executable) {
        const auto saved = r;
        if (good.clone >= r.begin && good.clone - r.begin < r.size) {
            r.executable = false; reject(view); r = saved;
        }
        r.size -= 1; reject(view); r = saved;
        r.begin += 1; reject(view); r = saved;
        r.size = 0x8000000; reject(view); r = saved;
    }
    ranges.push_back(ranges[0]); view.readable_ranges = ranges.data(); view.readable_range_count = ranges.size();
    reject(view); ranges.pop_back(); view.readable_range_count = ranges.size();

    // Positive metadata movement proves there is no numeric CID allowlist.
    for (auto pair : {std::pair{good.image_allocator, good.image_cast+12},
                      std::pair{good.render_allocator, good.raw_update+0x3c}}) {
        const uint32_t low = word(pair.first), high = word(pair.first+4), check = word(pair.second);
        const uint32_t tag = ((low >> 5) & 65535u) | (((high >> 5) & 65535u) << 16);
        const uint32_t moved_tag = tag + 0x1000u;
        word(pair.first) = (low & ~(65535u << 5)) | ((moved_tag & 65535u) << 5);
        word(pair.first+4) = (high & ~(65535u << 5)) | ((moved_tag >> 16) << 5);
        word(pair.second) += 1u << 5;
        if (pair.first == good.image_allocator) word(good.image_cid_check) += 1u << 5;
        positive();
        if (pair.first == good.image_allocator) assert(profile.config.image_cid == good.config.image_cid+1);
        else assert(profile.config.render_cid == good.config.render_cid+1);
        word(pair.first) = low; word(pair.first+4) = high; word(pair.second) = check;
        if (pair.first == good.image_allocator) word(good.image_cid_check) -= 1u << 5;
    }
    mapped[9] ^= 1; positive(); mapped[9] ^= 1;

    // The external return helper can move independently, but all authenticated
    // bytes and its Thread/return contract must remain the same.
    const uint32_t page=word(closure_pc),low=word(closure_pc+4);
    word(closure_pc)=page^(1u<<10);
    if (closure_pair_load == closure_pc+4) {
        word(closure_pair_load)=low^(1u<<15);
    } else {
        word(closure_pc+4)=low^(8u<<10);
    }
    positive();
    word(closure_pc)=page;word(closure_pc+4)=low;
    std::vector<uint32_t> tail_branches;
    for (uintptr_t pc : tail_pcs) tail_branches.push_back(word(pc));
    const uint32_t tail_branch=tail_branches[0];
    assert((tail_branch&0xfc000000u)==0x14000000u);
    const uintptr_t tail=tail_pc+(((int64_t(tail_branch&0x3ffffff)^0x2000000)-0x2000000)*4);
    const uintptr_t tail_copy=base+size;
    memcpy(reinterpret_cast<void*>(tail_copy),reinterpret_cast<const void*>(tail),32);
    ranges.push_back({tail_copy,4096,true});
    view.readable_ranges=ranges.data();view.readable_range_count=ranges.size();
    word(tail_pcs[0])=branch(tail_pcs[0],tail_copy,0x14000000u);
    if (tail_pcs.size() > 1u) {
        reject(view); // splitting shared tail targets must fail closed
        for (size_t i = 1u; i < tail_pcs.size(); ++i) {
            word(tail_pcs[i])=branch(tail_pcs[i],tail_copy,0x14000000u);
        }
    }
    positive();
    word(tail_copy+24)^=0x400;reject(view);word(tail_copy+24)^=0x400;
    for (size_t i = 0u; i < tail_pcs.size(); ++i) word(tail_pcs[i])=tail_branches[i];
    ranges.pop_back();view.readable_ranges=ranges.data();view.readable_range_count=ranges.size();
    memset(reinterpret_cast<void*>(tail_copy),0,32);
    positive();

    // The single scan must still reject duplicates in the last executable range,
    // even after all seven original roles have already been found.
    for (auto duplicate : {std::pair{good.dispose, size_t{27}},
                          std::pair{good.render_set, size_t{146}},
                          std::pair{good.render_dispose, size_t{19}}}) {
        memcpy(reinterpret_cast<void*>(tail_copy),
               reinterpret_cast<const void*>(duplicate.first), duplicate.second*4);
        for (size_t i = 0; i < duplicate.second*4; i += 4) {
            const uint32_t op = word(duplicate.first+i);
            if ((op & 0xfc000000u) != 0x94000000u) continue;
            const int64_t delta = (int64_t(op&0x3ffffffu)^0x2000000)-0x2000000;
            word(tail_copy+i) = branch(tail_copy+i, duplicate.first+i+delta*4, 0x94000000u);
        }
        ranges.push_back({tail_copy,4096,true});
        view.readable_ranges=ranges.data();view.readable_range_count=ranges.size();
        reject(view);
        assert(strstr(reason, "missing/ambiguous"));
        ranges.pop_back();view.readable_ranges=ranges.data();view.readable_range_count=ranges.size();
        memset(reinterpret_cast<void*>(tail_copy),0,4096);
    }
    positive();

    // Duplicate then relocate clone and all direct incoming edges.
    const uintptr_t moved = base+size;
    memcpy(reinterpret_cast<void*>(moved), reinterpret_cast<const void*>(good.clone), 0xa0);
    for (size_t i = 0; i < 0xa0; i += 4) {
        const uint32_t op = word(good.clone+i);
        if ((op & 0xfc000000u) == 0x94000000u) {
            const int64_t delta = (int64_t(op&0x3ffffffu)^0x2000000)-0x2000000;
            word(moved+i) = branch(moved+i, good.clone+i+delta*4, 0x94000000u);
        }
    }
    ranges.push_back({moved, 4096, true}); view.readable_ranges = ranges.data(); view.readable_range_count = ranges.size();
    reject(view);
    word(good.clone) = 0xd503201f;
    std::vector<std::pair<uintptr_t, uint32_t>> redirected;
    for (const auto& r : ranges) if (r.executable) for (uintptr_t pc = r.begin; pc < r.begin+r.size; pc += 4) {
        const uint32_t op = word(pc);
        if ((op & 0x7c000000u) != 0x14000000u) continue;
        const int64_t delta = (int64_t(op&0x3ffffffu)^0x2000000)-0x2000000;
        if (uintptr_t(int64_t(pc)+delta*4) == good.clone) {
            redirected.emplace_back(pc, op); word(pc) = branch(pc, moved, op&0xfc000000u);
        }
    }
    positive(); assert(profile.clone == moved);
    // Every direct branch family must reject an entry into displaced bytes.
    const uintptr_t probe = moved+0x100;
    for (uint32_t op : {0x14000000u, 0x94000000u, 0x54000000u, 0x34000000u, 0x36000000u}) {
        if ((op&0x7c000000u) == 0x14000000u) word(probe) = branch(probe, moved+4, op);
        else {
            const uint32_t mask = (op == 0x36000000u) ? 0x3fffu : 0x7ffffu;
            word(probe) = op | ((uint32_t((int64_t(moved+4)-int64_t(probe))/4)&mask)<<5);
        }
        reject(view);
    }
    word(probe) = 0;
    for (const auto& p : redirected) word(p.first) = p.second;
    word(good.clone) = 0xa9bf79fd;
    ranges.pop_back(); view.readable_range_count = ranges.size();
    positive();
    // Independently move the update caller: the published LR must follow it.
    memcpy(reinterpret_cast<void*>(moved), reinterpret_cast<const void*>(good.raw_update),
           good.raw_update_size);
    for (size_t i = 0; i < good.raw_update_size; i += 4) {
        const uint32_t op = word(good.raw_update+i);
        if ((op & 0xfc000000u) == 0x94000000u) {
            const int64_t delta = (int64_t(op&0x3ffffffu)^0x2000000)-0x2000000;
            word(moved+i) = branch(moved+i, good.raw_update+i+delta*4, 0x94000000u);
        }
    }
    ranges.push_back({moved, 4096, true}); view.readable_ranges = ranges.data(); view.readable_range_count = ranges.size();
    reject(view);
    word(good.raw_update) = 0xd503201f;
    positive(); assert(profile.raw_update == moved && profile.config.update_return == moved+0x7c);
    word(good.raw_update) = 0xa9bf79fd;
    ranges.pop_back(); view.readable_range_count = ranges.size();
    positive();
    // Relocating a Dart PP pair in kGuardedClone's prefix must stay matched.
    if ((word(good.guarded_clone + 8) & 0xffc003e0u) == 0x91400360u &&
        (word(good.guarded_clone + 12) & 0xffc003e0u) == (0xf9400000u | ((word(good.guarded_clone + 8) & 31u) << 5))) {
        const uint32_t saved_hi = word(good.guarded_clone + 8);
        const uint32_t saved_lo = word(good.guarded_clone + 12);
        word(good.guarded_clone + 8) = (saved_hi & ~0x003ffc00u) | (0x123u << 10);
        word(good.guarded_clone + 12) = (saved_lo & ~0x003ffc00u) | (0x045u << 10);
        positive();
        word(good.guarded_clone + 8) = saved_hi;
        word(good.guarded_clone + 12) = saved_lo;
    }
    // Optional Slot 1 (_SnappedRawImage on Home 1383+): verify full fail-closed contract.
    if (good.config.snapped_update_return) {
        assert(good.snapped_update && good.snapped_create &&
               good.snapped_render_set && good.snapped_render_dispose &&
               good.snapped_render_allocator && good.snapped_render_alloc_call);
        for (uintptr_t entry : {good.snapped_update, good.snapped_create,
                               good.snapped_render_set, good.snapped_render_dispose})
            mutate(entry+4, 0x40); // partial snapped contract must fail closed
        for (uintptr_t pc : {good.snapped_update+8, good.snapped_update+0x1c, good.snapped_update+0x68,
                            good.snapped_render_set+0x1c, good.snapped_render_set+0x3c,
                            good.snapped_render_set+0x44, good.snapped_render_set+0xb0,
                            good.snapped_render_dispose+0x14})
            mutate(pc, 0x1000);
        for (uintptr_t pc : {good.snapped_update+0x64, good.snapped_update+0x70,
                            good.snapped_create+0x1c, good.snapped_render_alloc_call,
                            good.snapped_render_set+0x58, good.snapped_render_set+0xa4,
                            good.snapped_render_dispose+0x1c})
            mutate(pc, 1);
        mutate(good.snapped_render_allocator, 0x2000); // wrong allocation size
        mutate(good.snapped_render_allocator+4, 0x20); // mismatched snapped CID
        mutate(good.snapped_update+0x38, 0x20);        // mismatched CID check
        // Positive CID movement for snapped renderer proves zero numeric allowlist.
        const uint32_t low = word(good.snapped_render_allocator),
                       high = word(good.snapped_render_allocator+4),
                       check = word(good.snapped_update+0x38);
        const uint32_t tag = ((low >> 5) & 65535u) | (((high >> 5) & 65535u) << 16);
        const uint32_t moved_tag = tag + 0x1000u;
        word(good.snapped_render_allocator) = (low & ~(65535u << 5)) | ((moved_tag & 65535u) << 5);
        word(good.snapped_render_allocator+4) = (high & ~(65535u << 5)) | ((moved_tag >> 16) << 5);
        word(good.snapped_update+0x38) += 1u << 5;
        positive();
        assert(profile.config.snapped_render_cid == good.config.snapped_render_cid+1);
        word(good.snapped_render_allocator) = low;
        word(good.snapped_render_allocator+4) = high;
        word(good.snapped_update+0x38) = check;
        positive();
    } else {
        assert(!good.snapped_update && !good.snapped_create &&
               !good.snapped_render_set && !good.snapped_render_dispose &&
               !good.config.snapped_render_cid && !good.config.snapped_frame_size);
    }
    printf("{\"rejects\":%u,\"positives\":%u,\"clone\":%zu,\"dispose\":%zu,"
           "\"raw_update\":%zu,\"raw_create\":%zu,\"render_set\":%zu,\"render_dispose\":%zu,"
           "\"image_allocator\":%zu,\"render_allocator\":%zu,\"image_cid\":%u,\"render_cid\":%u,"
           "\"guarded_clone\":%zu,\"image_cast\":%zu,"
           "\"update_return\":%zu,\"receiver_spill\":%d,\"render_image\":%u,\"disposed\":%u,"
           "\"backing\":%u,\"frame_size\":%u,"
           "\"snapped_update\":%zu,\"snapped_create\":%zu,\"snapped_render_set\":%zu,"
           "\"snapped_render_dispose\":%zu,\"snapped_update_return\":%zu,"
           "\"snapped_frame_size\":%u,\"snapped_render_cid\":%u,"
           "\"snapped_receiver_spill\":%d,\"snapped_render_image\":%u}\n",
           rejects, positives, size_t(good.clone-base), size_t(good.dispose-base),
           size_t(good.raw_update-base), size_t(good.raw_create-base), size_t(good.render_set-base),
           size_t(good.render_dispose-base), size_t(good.image_allocator-base), size_t(good.render_allocator-base),
           good.config.image_cid, good.config.render_cid, size_t(good.guarded_clone-base),
           size_t(good.image_cast-base), size_t(good.config.update_return-base),
           good.config.receiver_spill, good.config.render_image, good.config.disposed, good.config.backing,
           good.config.frame_size,
           good.snapped_update ? size_t(good.snapped_update-base) : size_t{0},
           good.snapped_create ? size_t(good.snapped_create-base) : size_t{0},
           good.snapped_render_set ? size_t(good.snapped_render_set-base) : size_t{0},
           good.snapped_render_dispose ? size_t(good.snapped_render_dispose-base) : size_t{0},
           good.config.snapped_update_return ? size_t(good.config.snapped_update_return-base) : size_t{0},
           good.config.snapped_frame_size, good.config.snapped_render_cid,
           good.config.snapped_receiver_spill, good.config.snapped_render_image);
}
