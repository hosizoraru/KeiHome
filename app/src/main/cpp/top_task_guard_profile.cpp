// SPDX-License-Identifier: Apache-2.0
#include "top_task_guard.h"

#include <string.h>

namespace {

constexpr char kStrCrossDisplay[] = "cross-display task returned to main display";
constexpr size_t kStrCrossDisplayLen = sizeof(kStrCrossDisplay) - 1u;
constexpr uint32_t kRet = 0xd65f03c0u;
constexpr size_t kMaxAdrpLookahead = 4u;

bool Fail(const char** rejection, const char* why) {
    if (rejection != nullptr) *rejection = why;
    return false;
}

bool Contains(const IconHighlightImage& im, size_t offset, size_t length,
              bool executable = false) {
    if (im.base == nullptr || offset > im.size || length > im.size - offset) {
        return false;
    }
    for (size_t i = 0u; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if ((!executable || r.executable) && offset >= r.begin &&
                offset <= r.end && length <= r.end - offset) {
            return true;
        }
    }
    return false;
}

bool Executable(const IconHighlightImage& im, size_t offset, size_t length) {
    return Contains(im, offset, length, true);
}

uint32_t Word(const IconHighlightImage& im, size_t offset) {
    uint32_t value = 0u;
    memcpy(&value, im.base + offset, sizeof(value));
    return value;
}

bool FindUniqueString(const IconHighlightImage& im, const char* needle,
                      size_t needle_len, size_t* out_offset) {
    if (im.base == nullptr || needle_len == 0u || out_offset == nullptr) {
        return false;
    }
    size_t found = 0u;
    size_t count = 0u;
    for (size_t i = 0u; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if (r.executable || r.end <= r.begin || r.end > im.size) continue;
        const size_t seg_len = r.end - r.begin;
        if (seg_len < needle_len) continue;
        const uint8_t* seg = im.base + r.begin;
        size_t pos = 0u;
        while (pos <= seg_len - needle_len) {
            const void* match =
                memchr(seg + pos, needle[0], seg_len - needle_len - pos + 1u);
            if (match == nullptr) break;
            const size_t rel = static_cast<const uint8_t*>(match) - seg;
            if (memcmp(seg + rel, needle, needle_len) == 0) {
                found = r.begin + rel;
                ++count;
                if (count > 1u) return false;
            }
            pos = rel + 1u;
        }
    }
    if (count != 1u) return false;
    *out_offset = found;
    return true;
}

bool DecodeBl(const IconHighlightImage& im, size_t pc, size_t* target) {
    if (!Executable(im, pc, 4u)) return false;
    const uint32_t w = Word(im, pc);
    if ((w >> 26) != 0x25u) return false;
    const int32_t delta = static_cast<int32_t>(w << 6) >> 4;
    const int64_t dest = static_cast<int64_t>(pc) + delta;
    if (dest < 0 || !Executable(im, static_cast<size_t>(dest), 4u)) return false;
    *target = static_cast<size_t>(dest);
    return true;
}

bool DecodeImm19Target(const IconHighlightImage& im, size_t pc, uint32_t word,
                       size_t* target) {
    const int32_t imm19 = static_cast<int32_t>((word >> 5) & 0x7ffffu);
    const int32_t signed_imm = (imm19 & 0x40000) != 0 ? (imm19 - 0x80000) : imm19;
    const int64_t dest = static_cast<int64_t>(pc) + int64_t{signed_imm} * 4;
    if (dest < 0 || !Executable(im, static_cast<size_t>(dest), 4u)) return false;
    *target = static_cast<size_t>(dest);
    return true;
}

bool HasAdrpAddRef(const IconHighlightImage& im, size_t begin, size_t end,
                   size_t target) {
    if (end <= begin + 4u || !Executable(im, begin, end - begin)) return false;
    for (size_t pc = begin; pc + 8u <= end; pc += 4u) {
        const uint32_t w0 = Word(im, pc);
        if ((w0 & 0x9f000000u) != 0x90000000u) continue;
        const uint32_t rd = w0 & 0x1fu;
        const uint32_t encoded =
            (((w0 >> 5) & 0x7ffffu) << 2) | ((w0 >> 29) & 3u);
        const int64_t pages = (encoded & 0x100000u) != 0u
            ? static_cast<int64_t>(encoded) - 0x200000
            : static_cast<int64_t>(encoded);
        const int64_t page =
            static_cast<int64_t>(pc & ~size_t{0xfffu}) + pages * int64_t{4096};
        if (page < 0) continue;
        for (size_t step = 1u;
             step <= kMaxAdrpLookahead && pc + step * 4u + 4u <= end;
             ++step) {
            const uint32_t w1 = Word(im, pc + step * 4u);
            if ((w1 & 0xffc00000u) == 0x91000000u &&
                    ((w1 >> 5) & 0x1fu) == rd) {
                const size_t addr =
                    static_cast<size_t>(page) + ((w1 >> 10) & 0xfffu);
                if (addr == target) return true;
                break;
            }
        }
    }
    return false;
}

// Verifies drop_in_place<CachedTaskEntry>:
//   +0x00: Option<String> base_pkg (niche -1 == None)
//   +0x18: Option<String> base_intent_action (niche -1 == None)
//   +0x30: running_task_info pointer (non-null -> drop)
bool VerifyDropCachedTaskEntry(const IconHighlightImage& im, size_t fn) {
    if (!Executable(im, fn, 0x44u)) return false;
    return Word(im, fn + 0x10u) == 0xf9400000u &&  // ldr x0, [x0]
           Word(im, fn + 0x14u) == 0xb100041fu &&  // cmn x0, #1
           Word(im, fn + 0x18u) == 0x54000060u &&  // b.eq +0xc
           Word(im, fn + 0x24u) == 0xf9400e60u &&  // ldr x0, [x19, #0x18]
           Word(im, fn + 0x28u) == 0xb100041fu &&  // cmn x0, #1
           Word(im, fn + 0x2cu) == 0x54000060u &&  // b.eq +0xc
           Word(im, fn + 0x38u) == 0xf9401a60u &&  // ldr x0, [x19, #0x30]
           Word(im, fn + 0x3cu) == 0xb4000080u;    // cbz x0, +0x10
}

// Verifies CachedTaskEntry::from_running_task_info stores task_id/display_id (+0x38/+0x3c),
// top_activity_type/base_intent_flags (+0x40/+0x44), and is_visible (+0x48).
bool VerifyCtorCachedTaskEntry(const IconHighlightImage& im, size_t site,
                               size_t seg_begin) {
    if (site < seg_begin + 0x80u) return false;
    const size_t max_back = site - seg_begin < 0x240u ? (site - seg_begin) : 0x240u;
    for (size_t back = 0x80u; back <= max_back; back += 4u) {
        const size_t at = site - back;
        if (Word(im, at) != 0xd10183a0u) continue;  // sub x0, x29, #0x60
        for (size_t step = 4u; step <= 8u; step += 4u) {
            size_t ctor = 0u;
            if (!DecodeBl(im, at + step, &ctor)) continue;
            bool has_38 = false;
            bool has_40 = false;
            bool has_48 = false;
            for (size_t off = 0u; off < 0x380u && Executable(im, ctor + off, 4u); off += 4u) {
                const uint32_t cw = Word(im, ctor + off);
                if (cw == kRet) break;
                // stp wA, wB, [x19, #0x38]
                if ((cw & 0xffff83e0u) == 0x29070260u) has_38 = true;
                // stp wA, wB, [x19, #0x40]
                if ((cw & 0xffff83e0u) == 0x29080260u) has_40 = true;
                // strb wA, [x19, #0x48]
                if ((cw & 0xffffffe0u) == 0x39012260u) has_48 = true;
            }
            if (has_38 && has_40 && has_48) return true;
        }
    }
    return false;
}

}  // namespace

bool ResolveTopTaskGuard(const IconHighlightImage& im,
                         TopTaskGuardProfile* out,
                         const char** rejection) {
    if (out != nullptr) *out = {};
    if (im.base == nullptr || im.size == 0u || im.ranges == nullptr ||
            im.range_count == 0u || out == nullptr) {
        return Fail(rejection, "invalid image");
    }

    size_t str_offset = 0u;
    if (!FindUniqueString(im, kStrCrossDisplay, kStrCrossDisplayLen, &str_offset)) {
        return Fail(rejection, "missing or ambiguous cross-display anchor");
    }

    size_t matched_site = 0u;
    size_t matched_unlock = 0u;
    size_t hits = 0u;

    for (size_t i = 0u; i < im.range_count; ++i) {
        const auto& r = im.ranges[i];
        if (!r.executable || r.end <= r.begin + 0x160u || r.end > im.size) continue;
        const size_t begin = (r.begin + 3u) & ~size_t{3u};
        const size_t end = r.end & ~size_t{3u};
        for (size_t pc = begin + 0x18u; pc + 0x2cu <= end; pc += 4u) {
            if (Word(im, pc) != 0xb9403e88u ||           // ldr w8, [x20, #0x3c]
                Word(im, pc + 0x04u) != 0xb85dc3a9u ||   // ldur w9, [x29, #-0x24]
                Word(im, pc + 0x08u) != 0xaa1403e0u ||   // mov x0, x20
                Word(im, pc + 0x0cu) != 0x7100011fu ||   // cmp w8, #0
                Word(im, pc + 0x10u) != 0x7a401920u ||   // ccmp w9, #0, #0, ne
                Word(im, pc + 0x14u) != 0x1a9f17f5u ||   // cset w21, eq
                Word(im, pc + 0x1cu) != 0xd10183a1u ||   // sub x1, x29, #0x60
                Word(im, pc + 0x20u) != 0xaa1403e0u ||   // mov x0, x20
                Word(im, pc + 0x24u) != 0x52800a02u) {   // mov w2, #0x50
                continue;
            }
            size_t drop_fn = 0u;
            size_t memmove_fn = 0u;
            if (!DecodeBl(im, pc + 0x18u, &drop_fn) ||
                !DecodeBl(im, pc + 0x28u, &memmove_fn) ||
                !VerifyDropCachedTaskEntry(im, drop_fn)) {
                continue;
            }
            // Verify preceding VecDeque 80-byte search loop (confirms w19/x29 untouched).
            const uint32_t w_cbz = Word(im, pc - 0x18u);
            if ((w_cbz & 0xff00001fu) != 0xb4000008u ||  // cbz x8, not_found
                Word(im, pc - 0x14u) != 0xb9408a8au ||   // ldr w10, [x20, #0x88]
                Word(im, pc - 0x10u) != 0x91014294u ||   // add x20, x20, #0x50
                Word(im, pc - 0x0cu) != 0xd1014108u ||   // sub x8, x8, #0x50
                Word(im, pc - 0x08u) != 0x6b09015fu ||   // cmp w10, w9
                Word(im, pc - 0x04u) != 0x54ffff61u) {   // b.ne -0x14
                continue;
            }
            size_t not_found = 0u;
            if (!DecodeImm19Target(im, pc - 0x18u, w_cbz, &not_found) ||
                !Executable(im, not_found, 0x10u)) {
                continue;
            }
            const uint32_t w_bls = Word(im, not_found + 0x08u);
            size_t unlock = 0u;
            size_t unlock_rwlock_fn = 0u;
            size_t unlock_drop_fn = 0u;
            if ((w_bls & 0xff00001fu) != 0x54000009u ||  // b.ls unlock
                !DecodeImm19Target(im, not_found + 0x08u, w_bls, &unlock) ||
                !Executable(im, unlock, 0x10u) ||
                Word(im, unlock) != 0x2a1303e0u ||       // mov w0, w19
                !DecodeBl(im, unlock + 0x04u, &unlock_rwlock_fn) ||
                Word(im, unlock + 0x08u) != 0xd10183a0u ||  // sub x0, x29, #0x60
                !DecodeBl(im, unlock + 0x0cu, &unlock_drop_fn) ||
                unlock_drop_fn != drop_fn) {
                continue;
            }
            const size_t ref_end = (pc + 0x120u < end) ? (pc + 0x120u) : end;
            if (!HasAdrpAddRef(im, pc + 0x30u, ref_end, str_offset) ||
                !VerifyCtorCachedTaskEntry(im, pc, begin)) {
                continue;
            }
            matched_site = pc;
            matched_unlock = unlock;
            ++hits;
        }
    }

    if (hits != 1u) {
        return Fail(rejection, hits == 0u
            ? "missing TaskStackChangeListenerInner::on_task_changed overwrite site"
            : "ambiguous TaskStackChangeListenerInner::on_task_changed overwrite site");
    }

    out->overwrite_site = matched_site;
    out->unlock_drop_target = matched_unlock;
    out->expected_word = 0xb9403e88u;
    return true;
}
