// SPDX-License-Identifier: Apache-2.0
#include <assert.h>
#include <atomic>
#include <thread>

// Inject rival writes exactly between backup publication and the real CAS.
// The stress test leaves this thread-local hook unset.
static thread_local void (*before_cas)(void**) = nullptr;
static bool TestCas(void** slot, void** expected, void* value, bool weak, int success, int failure) {
    if (before_cas) before_cas(slot);
    return __atomic_compare_exchange_n(slot, expected, value, weak, success, failure);
}
#define __atomic_compare_exchange_n TestCas
#include "arm64_got_patch.h"
#undef __atomic_compare_exchange_n

namespace {
int a, b, c, rival, hooks[4];
struct Fixture {
    alignas(4096) void* values[3]{&a, &b, &c};
    alignas(4096) void* extra = &c;
    void** slots[3]{values, values + 1, values + 2};
    void* replacements[3]{hooks, hooks + 1, hooks + 2};
    void* backup[3]{};
    void** backups[3]{backup, backup + 1, backup + 2};
    int reads = 0, opens = 0, restores = 0;
    int fail_open = 0, fail_restore = 0;
    GotSlotPatchResult result{};

    bool Run(size_t count, bool shared = false) {
        GotSlotPatchOps ops{
            this, 4096,
            [](void* ctx, uintptr_t) {
                ++static_cast<Fixture*>(ctx)->reads;
                return PROT_READ;
            },
            [](void* ctx, uintptr_t, int prot) {
                auto& f = *static_cast<Fixture*>(ctx);
                if (prot == PROT_READ) return ++f.restores != f.fail_restore;
                assert(prot == (PROT_READ | PROT_WRITE));
                return ++f.opens != f.fail_open;
            },
        };
        bool ok = CasInstallGotSlots(slots, replacements, backups, count, shared,
                                     replacements, 3, ops, &result);
        assert(ok == result.ok);
        return ok;
    }
};

void Batching() {
    for (size_t count = 1; count <= 3; count += 2) {
        Fixture f;
        void* originals[]{&a, &b, &c};
        assert(f.Run(count));
        assert(f.reads == 1 && f.opens == 1 && f.restores == 1);
        for (size_t i = 0; i < count; ++i) {
            assert(f.values[i] == hooks + i && f.backup[i] == originals[i]);
        }
    }
    Fixture f;
    f.slots[2] = &f.extra;
    f.fail_open = 2;
    assert(!f.Run(3));
    assert(f.reads == 2 && f.opens == 2 && f.restores == 1);
    assert(f.values[0] == &a && !f.backup[0] && f.extra == &c);
}

void Shared() {
    Fixture f;
    f.replacements[1] = hooks;
    assert(!f.Run(2, true));
    assert(!f.reads && !f.opens && f.values[0] == &a && !f.backup[0]);
    f.values[1] = &a;
    assert(f.Run(2, true));
    assert(f.values[0] == hooks && f.values[1] == hooks);
    assert(f.backup[0] == &a && !f.backup[1]);
}

void Rejections() {
    Fixture f;
    f.slots[1] = f.slots[0];
    assert(!f.Run(2));
    f.slots[1] = reinterpret_cast<void**>(reinterpret_cast<uintptr_t>(f.slots[0]) + 1);
    assert(!f.Run(2) && !f.reads);
    f.backup[0] = &c;
    void* invalid[]{nullptr, hooks, hooks + 1};
    for (void* value : invalid) {
        f.values[0] = value;
        assert(!f.Run(1) && f.backup[0] == &c && f.values[0] == value);
    }
    static size_t attempts = 0;
    f.values[0] = &a;
    before_cas = [](void** slot) {
        ++attempts;
        *slot = *slot == &a ? &b : &a;
    };
    assert(!f.Run(1) && attempts == kMaxGotCasAttempts);
    before_cas = nullptr;
}

static Fixture* active;
static bool contested;
static void* rival_backup;

void Rollback(bool restore_failure, bool with_rival) {
    Fixture f;
    active = &f;
    contested = with_rival;
    rival_backup = nullptr;
    if (restore_failure) {
        f.slots[1] = &f.extra;
        f.fail_restore = 2;  // First page must reopen before rollback.
    } else {
        f.values[1] = nullptr;
    }
    before_cas = [](void** slot) {
        auto& state = *active;
        if (slot != state.slots[0]) return;
        if (*slot == &a) {
            assert(state.backup[0] == &a);
            *slot = &b;
        } else if (*slot == hooks && contested) {
            rival_backup = *slot;
            *slot = &rival;
        }
    };
    assert(!f.Run(2));
    before_cas = nullptr;
    assert(f.backup[0] == &b);
    assert(f.result.restore_prot_failures == size_t(restore_failure));
    assert(f.result.retained_by_rival == size_t(with_rival));
    if (with_rival) {
        assert(f.values[0] == &rival && rival_backup == hooks);
    } else {
        assert(f.values[0] == &b);
    }
    if (restore_failure) {
        assert(f.opens == 3 && f.restores == 4);
        assert(f.extra == &c && f.backup[1] == &c);
    }
}

void SharedRace() {
    Fixture f;
    f.values[1] = &a;
    active = &f;
    before_cas = [](void** slot) {
        if (slot == active->slots[1]) {
            active->values[0] = &rival;
            *slot = &b;
        }
    };
    assert(!f.Run(2, true));
    before_cas = nullptr;
    assert(f.values[0] == &rival && f.values[1] == &b);
    assert(f.result.retained_by_rival == 1 && f.backup[0] == &a && !f.backup[1]);
}

void Stress() {
    const GotSlotPatchOps ops{
        nullptr, 4096,
        [](void*, uintptr_t) { return PROT_READ | PROT_WRITE; },
        [](void*, uintptr_t, int) { assert(false); return false; },
    };
    for (int round = 0; round < 100; ++round) {
        void* head = &a;
        void* backups[4]{};
        std::atomic<int> ready{0};
        std::thread workers[4];
        for (int i = 0; i < 4; ++i) {
            workers[i] = std::thread([&, i] {
                void** slot = &head;
                void* replacement = hooks + i;
                void** backup = backups + i;
                ++ready;
                while (ready.load() != 4) std::this_thread::yield();
                assert(CasInstallGotSlots(&slot, &replacement, &backup, 1, false, nullptr, 0, ops));
            });
        }
        for (auto& worker : workers) worker.join();
        unsigned seen = 0;
        for (int depth = 0; depth < 4; ++depth) {
            int i = 0;
            while (i < 4 && head != hooks + i) ++i;
            assert(i < 4 && !(seen & (1u << i)));
            seen |= 1u << i;
            head = backups[i];
        }
        assert(seen == 15 && head == &a);
    }
}
}  // namespace

int main() {
    Batching();
    Shared();
    Rejections();
    SharedRace();
    Rollback(false, false);
    Rollback(false, true);
    Rollback(true, false);
    Rollback(true, true);
    Stress();
}
