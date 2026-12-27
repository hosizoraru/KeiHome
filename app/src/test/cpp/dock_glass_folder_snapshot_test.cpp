// SPDX-License-Identifier: Apache-2.0
#include "dock_glass_profile.h"
#include "arm64_dart_entry_index.h"
#include <cassert>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iterator>
#include <vector>

static DockGlassProfile snapshot(const IconHighlightImage& image) {
    DockGlassProfile p{};
    dock_glass_profile_detail::ResolveFolderSnapshot(IndexedArm64Image(image),p);
    return p;
}

static void absent(const DockGlassProfile& p) {
    assert(!p.folder_snapshot && !p.folder_snapshot_workspace && !p.folder_snapshot_hotseat &&
           !p.folder_snapshot_clear && !p.folder_snapshot_expected);
}

static void synthetic(bool wide, unsigned offset) {
    // Word indices. Emit actual relative branches so changing PP width moves the targets.
    std::vector<uint32_t> w(16);
    auto emit=[&](std::initializer_list<uint32_t> words){w.insert(w.end(),words);};
    auto bl=[&](size_t dest){w.push_back(0x94000000u | ((dest-w.size())&0x3ffffffu));};
    auto pool=[&](unsigned r){
        if(wide)emit({0x91402360u|r,0xf9400000u|(r<<5)|r}); // 0x8000
        else emit({0xf97fff60u|r}); // 0x7ff8
    };
    auto slot=[&](uint32_t load){
        emit({0xf9403f40,load,0xf9402370,0x6b10001f,wide?0x54000081u:0x54000061u});
        pool(2);
        bl(1);
    };
    constexpr uint32_t service=0xf9401000, ws=0xf9402000, hs=0xf9404000;
    auto lookup=[&]{
        slot(service);
        pool(16);
        emit({0xf90001f0,0xf9402b64});
        bl(2);
    };
    const size_t need=w.size();
    emit({0xa9bf79fd,0xaa0f03fd,0xd10201ef,0xf9403f40,0xf9401400,0x6b16001f,0x54000001});
    const size_t need_cached=w.size()-1;
    lookup();
    w[need_cached]|=(w.size()-need_cached)<<5;
    const size_t guard_slot=w.size();
    emit({0xd503201f}); // placeholder for disconnected-RET mutation
    const size_t threshold=w.size()+1;
    emit({0x93417c02,0xf100105f,0x910082d0,0x9100c2d1,0x9a91c200,0xaa1d03ef,0xa8c179fd,0xd65f03c0});
    emit({0xa9bf79fd,0xaa0f03fd,0xd100a1ef,0xf81f83a1,0xd2800061});
    bl(3);
    emit({0xf85f83a1,0xf81f03a0,0xb800f001});
    lookup();
    const size_t binding=w.size();
    slot(hs);
    emit({0xaa0003e1,0xf85f83a0,0xf81e03a1,0xb841f002,0x8b1c8042,0xf81e83a2,0x6b16005f,0x54000500});
    bl(4);
    emit({0xaa0003e1});
    const size_t pp=w.size();
    pool(0);
    emit({0xb8013020});
    pool(0);
    emit({0xb8023020,0x9100c2c0,0xb8017020,0xb801b020});
    pool(0);
    emit({0xb801f020,0xf85e03a0,0xb800f020,0xf85e83a0,0xb800b020,0xd65f03c0});

    const uint32_t timer=0xd2800011u|(offset<<5);
    size_t patch=0,hot=0,clear=0,store=0;
    auto controller=[&]{
        emit({0xa9bf79fd,0xaa0f03fd,0xd10061ef,0xf81f83a1,0xf81f03a2,0xd2800041});
        bl(3);
        emit({0xaa0003e2,0xf85f83a0,0xf81e83a2,0xb800f040,timer,0xb8716801,0x8b1c8021,
              0x6b16003f,0x54000040});
        bl(5);
        emit({0xf85f03a0,0x37200000});
        bl(need);
        patch=w.size();
        emit({0x37200000});
        slot(ws);
        emit({0xaa0003e1,0x14000000});
        hot=w.size();
        w[patch]|=(hot-patch)<<5;
        slot(hs);
        emit({0xaa0003e1});
        w[hot-1]|=w.size()-hot+1;
        emit({0xf85e83a2,0xaa0103e0,0xb8013040,0x385ff050,0x385ff011,0x8a500a30,
              0xea5c821f,0x54000040});
        bl(6);
        emit({0xb8423020,0x8b1c8000,0x36200080,0x910082c0,0xb8023020});
        bl(7);
        emit({0xf85f83a0,0xf85e83a2});
        pool(1);
        bl(8);
        emit({0xaa0003e3,0xaa1603e1});
        pool(2);
        bl(9);
        store=w.size()+1;
        emit({0xf85f83a1,timer,0xb8316820,0x385ff030,0x385ff011,0x8a500a30,0xea5c821f,0x54000040});
        bl(10);
        emit({0x14000000});
        clear=w.size();
        w[patch-2]|=(clear-patch+2)<<5;
        for(auto load:{ws,hs}) {
            slot(load);
            const unsigned reg=load==ws?2:1;
            emit({0xb8423001,0x8b1c8021,0x372000a1,0x9100c2c0u|reg,0xb8023000u|reg,0xaa0003e1});
            bl(7);
        }
        w[clear-1]|=w.size()-clear+1;
        emit({0xaa1603e0,0xaa1d03ef,0xa8c179fd,0xd65f03c0});
    };
    auto resolve=[&]{
        IconHighlightRange range{0,w.size()*4,true};
        return snapshot({reinterpret_cast<const uint8_t*>(w.data()),range.end,&range,1});
    };
    controller();
    const auto p=resolve();
    assert(p.folder_snapshot==patch*4 && p.folder_snapshot_expected==w[patch] &&
           p.folder_snapshot_workspace==(patch+1)*4 && p.folder_snapshot_hotseat==hot*4 &&
           p.folder_snapshot_clear==clear*4);
    for(size_t i:{need_cached,threshold,binding+1,pp,patch-2,patch,patch+1,hot,hot+1,store,
                  clear,clear+1,w.size()-7,w.size()-5,w.size()-1}) {
        w[i]^=1;
        absent(resolve());
        w[i]^=1;
    }
    w[need_cached]+=1u<<5; // shifted B.NE destination no longer converges right after lookup
    absent(resolve());
    w[need_cached]-=1u<<5;
    w[guard_slot]=0xd65f03c0; // unreachable threshold block behind an uncrossed RET
    absent(resolve());
    w[guard_slot]=0xd503201f;
    for(size_t i:{binding+1,hot+1,clear+1,store}) {
        w[i]^=0x400; // Change only the encoded offset, preserving the opcode and registers.
        absent(resolve());
        w[i]^=0x400;
    }
    const auto call=w[patch-1];
    w[patch-1]=0xf81f83a0; // stack write in place of the bool getter
    absent(resolve());
    w[patch-1]=call;
    controller();
    absent(resolve());
}

int main(int argc,char** argv) {
    if(argc==1) {
        for(bool wide:{false,true})
            for(unsigned timer:{0x173u,0x17fu})synthetic(wide,timer);
        return 0;
    }
    if(argc!=2)return 2;
    std::ifstream stream(argv[1], std::ios::binary);
    std::vector<uint8_t> bytes{std::istreambuf_iterator<char>(stream), {}};
    if (bytes.size() < 64 || memcmp(bytes.data(), "\x7f""ELF\x02\x01\x01", 7) != 0) return 2;
    const auto u16 = [&](size_t at) { uint16_t n; memcpy(&n, bytes.data() + at, 2); return n; };
    const auto u32 = [&](size_t at) { uint32_t n; memcpy(&n, bytes.data() + at, 4); return n; };
    const auto u64 = [&](size_t at) { uint64_t n; memcpy(&n, bytes.data() + at, 8); return n; };
    const uint64_t phoff = u64(32);
    const uint16_t phentsize = u16(54), phnum = u16(56);
    if (phentsize != 56 || phoff > bytes.size() ||
        uint64_t(phnum) * 56 > bytes.size() - phoff) return 2;
    std::vector<IconHighlightRange> ranges;
    size_t text_header = 0;
    size_t text_end = 0;
    for (size_t i = 0; i < phnum; ++i) {
        const size_t ph = size_t(phoff) + i * 56;
        if (u32(ph) != 1 || !(u32(ph + 4) & 4) || !u64(ph + 40)) continue;
        const uint64_t vaddr = u64(ph + 16), filesz = u64(ph + 40);
        if (u64(ph + 8) != vaddr || vaddr > bytes.size() || filesz > bytes.size() - vaddr) return 2;
        const size_t begin = size_t(vaddr), end = begin + size_t(filesz);
        if (u32(ph + 4) & 1) {
            text_header = ph;
            text_end = end;
        }
        ranges.push_back({begin, end, bool(u32(ph + 4) & 1)});
    }
    auto image=[&]{return IconHighlightImage{bytes.data(),bytes.size(),ranges.data(),ranges.size()};};
    const auto p=snapshot(image());
    printf("folder_snapshot=%zx",p.folder_snapshot);
    if(!p.folder_snapshot) {
        absent(p);
        puts("");
        return 0;
    }
    auto full=[&]{
        DockGlassProfile dock{};
        const char* why=nullptr;
        if(!ResolveDockGlass(image(),&dock,&why)){fprintf(stderr,"%s\n",why);abort();}
        return dock;
    };
    assert(full().folder_snapshot==p.folder_snapshot);
    bytes[p.folder_snapshot]^=1;
    absent(full());
    bytes[p.folder_snapshot]^=1;

    // Append a second executable copy, relocating external BLs only.
    size_t start=p.folder_snapshot;
    while(start && u32(start)!=0xa9bf79fd)start-=4;
    size_t end=p.folder_snapshot_clear;
    while(end+4<=bytes.size() && u32(end)!=0xd65f03c0)end+=4;
    assert(start && end+4<=bytes.size());
    // Extend the executable PT_LOAD into alignment padding in the in-memory ELF
    // (ValidateArm64DartImage cross-checks ranges against p_filesz).
    const size_t copy = text_end;
    const uint64_t length = u64(text_header + 40) + end + 4 - start;
    assert(text_header && copy && end + 4 - start <= bytes.size() - copy);
    memcpy(bytes.data() + text_header + 40, &length, 8);
    for(auto& range:ranges)if(range.end==copy)range.end+=end+4-start;
    for(size_t at=start;at<=end;at+=4) {
        uint32_t w=u32(at);
        if((w>>26)==0x25)w=0x94000000u|((w-(copy-start)/4)&0x3ffffffu);
        memcpy(bytes.data()+copy+at-start,&w,4);
    }

    absent(full());
    bytes[p.folder_snapshot]^=1;
    assert(snapshot(image()).folder_snapshot==copy+p.folder_snapshot-start);
    puts(" mutation=pass duplicate=pass");
}
