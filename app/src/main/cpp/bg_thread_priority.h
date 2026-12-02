// SPDX-License-Identifier: Apache-2.0
#pragma once

#include <pthread.h>
#include <stddef.h>
#include <stdint.h>
#include <sys/resource.h>
#include <sys/types.h>

// Target nice value for governed heavy launcher background worker pools.
// Matches HyperOS 4 launcher's own healthy worker pools (1.io, appfrbasync*,
// nws-frb-*, launcher-loader) while giving 1.ui / 1.raster (nice -20) an
// ~86.7x Linux CFS weight advantage without starving visible icon loads.
constexpr int kBgThreadTargetNice = 0;

// Strictly bounded tracking capacity for live demoted threads.
constexpr size_t kBgThreadMaxTracked = 64u;

using BgSetPriorityFn = int (*)(int which, id_t who, int prio);

struct BgThreadPriorityOps {
    pid_t (*get_current_tid)();
    bool (*read_current_comm)(char* buffer, size_t size);
    bool (*read_task_comm)(pid_t tid, char* buffer, size_t size);
    bool (*get_nice)(pid_t tid, int* out_nice);
    bool (*set_nice)(pid_t tid, int nice_value);
    void (*for_each_task)(void (*visitor)(pid_t tid, void* ctx), void* ctx);
};

struct BgThreadPriorityStats {
    uint64_t clamped_calls;
    uint64_t demoted_scans;
    uint64_t restored_scans;
    uint32_t tracked_count;
};

struct BgThreadTrackedEntry {
    pid_t tid;
    int orig_nice;
    bool committed;
    bool busy;
};

// Pure allowlist predicate for HyperOS 4 launcher heavy background worker pools
// known to hardcode setpriority(PRIO_PROCESS, 0, -20).
// Explicitly excludes render, GPU, VSync, binder, and main-control threads
// (1.ui, 1.raster, IplrVk*, rt-launcher-mai, rt-internal-cha, sf-icon-rt, etc.).
bool IsGovernedBgThreadComm(const char* comm);

// Trivial/POD-initialized controller suitable for -fno-threadsafe-statics.
struct BgThreadPriorityController {
    pthread_mutex_t mutex;
    BgThreadTrackedEntry entries[kBgThreadMaxTracked];
    uint64_t clamped_calls;
    uint64_t demoted_scans;
    uint64_t restored_scans;

    pthread_cond_t idle;
    uint64_t generation;
    bool active;

    void Enable();

    int InterceptSetPriority(bool enabled, const BgThreadPriorityOps& ops,
                             BgSetPriorityFn original, int which, id_t who,
                             int prio);

    size_t DemoteExistingTasks(const BgThreadPriorityOps& ops);
    size_t RestoreTrackedTasks(const BgThreadPriorityOps& ops);
    BgThreadPriorityStats ReadStats();

private:
    BgThreadTrackedEntry* Reserve(pid_t tid, uint64_t* epoch);
    void Finish(BgThreadTrackedEntry* entry, uint64_t epoch, int nice_value,
                bool success, bool intercepted, const BgThreadPriorityOps& ops);
    bool Restore(BgThreadTrackedEntry* entry, const BgThreadPriorityOps& ops);
    static void VisitDemoteTask(pid_t tid, void* ctx);
};

#define BG_THREAD_PRIORITY_CONTROLLER_INIT \
    { PTHREAD_MUTEX_INITIALIZER, {}, 0u, 0u, 0u, PTHREAD_COND_INITIALIZER, 0u, false }
