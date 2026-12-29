// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <stddef.h>
#include <stdint.h>
#include <sys/mman.h>

// While pages are writable, CAS prevents lost pointer updates and rollback
// clobbering a rival's chain. An uncoordinated cross-module mprotect(RO)
// cannot be excluded without kernel or linker mediation.
constexpr size_t kMaxGotPatchSlots = 16u;
constexpr size_t kMaxGotCasAttempts = 64u;

struct GotSlotPatchOps {
    void* context;
    size_t page_size;
    int (*read_protection)(void*, uintptr_t);
    bool (*protect_page)(void*, uintptr_t, int);
};

struct GotSlotPatchResult {
    bool ok;
    size_t retained_by_rival;
    size_t restore_prot_failures;
};

inline bool CasInstallGotSlots(void** const* slots, void* const* replacements,
                               void** const* backup_ptrs, size_t count,
                               bool require_uniform_initial, const void* const* forbidden,
                               size_t forbidden_count, const GotSlotPatchOps& ops,
                               GotSlotPatchResult* out_result = nullptr) {
    GotSlotPatchResult local{};
    auto& result = out_result ? *out_result : local;
    result = {};
    if (!count || count > kMaxGotPatchSlots || ops.page_size < 4096u ||
        (ops.page_size & (ops.page_size - 1u)) || !slots || !replacements || !backup_ptrs ||
        (forbidden_count && !forbidden) || !ops.read_protection || !ops.protect_page) return false;

    struct Page {
        uintptr_t address;
        int protection;
        bool writable;
    };
    Page pages[kMaxGotPatchSlots]{};
    size_t page_count = 0;
    size_t page_index[kMaxGotPatchSlots]{};
    for (size_t i = 0; i < count; ++i) {
        const uintptr_t addr = reinterpret_cast<uintptr_t>(slots[i]);
        if (!addr || (addr & (alignof(void*) - 1u)) || !replacements[i] || !backup_ptrs[i]) {
            return false;
        }
        for (size_t j = 0; j < i; ++j) {
            if (slots[j] == slots[i]) return false;
        }
        const uintptr_t page = addr & ~(ops.page_size - 1u);
        size_t p = 0;
        while (p < page_count && pages[p].address != page) ++p;
        if (p == page_count) pages[page_count++].address = page;
        page_index[i] = p;
    }

    auto valid = [&](size_t i, void* prev) {
        if (!prev || prev == replacements[i]) return false;
        for (size_t j = 0; j < forbidden_count; ++j) {
            if (prev == forbidden[j]) return false;
        }
        return true;
    };
    if (require_uniform_initial) {
        void* initial = nullptr;
        for (size_t i = 0; i < count; ++i) {
            void* prev = __atomic_load_n(slots[i], __ATOMIC_ACQUIRE);
            if (!valid(i, prev) || (i && prev != initial)) return false;
            initial = prev;
        }
    }

    for (size_t p = 0; p < page_count; ++p) {
        auto& page = pages[p];
        page.protection = ops.read_protection(ops.context, page.address);
        if (page.protection < 0) return false;
        page.writable = (page.protection & PROT_WRITE) != 0;
    }
    auto restore = [&]() {
        for (size_t p = 0; p < page_count; ++p) {
            auto& page = pages[p];
            if (!page.writable || (page.protection & PROT_WRITE)) continue;
            if (ops.protect_page(ops.context, page.address, page.protection)) {
                page.writable = false;
            } else {
                ++result.restore_prot_failures;
            }
        }
    };
    auto open = [&](Page& page) {
        page.writable = ops.protect_page(ops.context, page.address, page.protection | PROT_WRITE);
        return page.writable;
    };
    for (size_t p = 0; p < page_count; ++p) {
        if (!pages[p].writable && !open(pages[p])) {
            restore();
            return false;
        }
    }

    bool installed[kMaxGotPatchSlots]{};
    void* installed_prev[kMaxGotPatchSlots]{};
    size_t i = 0;
    for (; i < count; ++i) {
        const bool shared = require_uniform_initial && i > 0;
        void* prev = shared ? installed_prev[0] : __atomic_load_n(slots[i], __ATOMIC_ACQUIRE);
        const size_t attempts = shared ? 1u : kMaxGotCasAttempts;
        for (size_t attempt = 0; attempt < attempts; ++attempt) {
            if (!valid(i, prev)) break;
            if (!shared) __atomic_store_n(backup_ptrs[i], prev, __ATOMIC_RELEASE);
            if (__atomic_compare_exchange_n(slots[i], &prev, replacements[i], false,
                                            __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
                installed[i] = true;
                installed_prev[i] = prev;
                break;
            }
            // Failed CAS refreshed prev. Revalidate it before publishing a new backup.
        }
        if (!installed[i]) break;
    }
    if (i == count) {
        restore();
        if (!result.restore_prot_failures) {
            result.ok = true;
            return true;
        }
        // Only a failed restore after a complete install can leave some pages read-only.
        for (size_t p = 0; p < page_count; ++p) {
            if (!pages[p].writable) open(pages[p]);
        }
    }

    // Even after successful rollback an in-flight caller can still use the backup.
    for (size_t j = 0; j < count; ++j) {
        if (!installed[j] || !pages[page_index[j]].writable) continue;
        void* cur = replacements[j];
        if (!__atomic_compare_exchange_n(slots[j], &cur, installed_prev[j], false,
                                         __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) {
            ++result.retained_by_rival;
        }
    }
    restore();
    return false;
}
