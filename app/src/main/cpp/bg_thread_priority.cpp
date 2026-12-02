// SPDX-License-Identifier: Apache-2.0
#include "bg_thread_priority.h"

#include <errno.h>
#include <string.h>

namespace {

constexpr const char* kExactAllowlist[] = {
    "maml-init-runti",  // librust_maml_sdk.so: maml-init-runtime
    "maml-async-runt",  // librust_maml_sdk.so: maml-async-runtime
    "maml-image-asyn",  // librust_maml_sdk.so: maml-image-async-runtime
    "app-frb-pool",     // libapp_launcher.so: Flutter-Rust-Bridge pool
    "theme-frb",        // libresources_frb.so: exact fallback name
};

constexpr char kThemeFrbPrefix[] = "theme-frb-";
constexpr size_t kThemeFrbPrefixLen = sizeof(kThemeFrbPrefix) - 1u;

struct DemoteScanContext {
    BgThreadPriorityController* controller;
    const BgThreadPriorityOps* ops;
    size_t demoted;
};

struct SnapshotEntry {
    pid_t tid;
    int orig_nice;
};

}  // namespace

bool IsGovernedBgThreadComm(const char* comm) {
    if (comm == nullptr || comm[0] == '\0') return false;
    for (const char* allowed : kExactAllowlist) {
        if (strcmp(comm, allowed) == 0) return true;
    }
    return strncmp(comm, kThemeFrbPrefix, kThemeFrbPrefixLen) == 0 &&
           comm[kThemeFrbPrefixLen] != '\0';
}

void BgThreadPriorityController::ResetForTest() {
    pthread_mutex_lock(&mutex);
    memset(entries, 0, sizeof(entries));
    clamped_calls = 0u;
    demoted_scans = 0u;
    restored_scans = 0u;
    pthread_mutex_unlock(&mutex);
}

void BgThreadPriorityController::RecordLocked(pid_t tid, int orig_nice) {
    if (tid <= 0 || orig_nice >= kBgThreadTargetNice) return;
    size_t free_slot = kBgThreadMaxTracked;
    for (size_t i = 0u; i < kBgThreadMaxTracked; ++i) {
        if (entries[i].active) {
            if (entries[i].tid == tid) {
                // Keep the original pre-governance priority on repeat pins.
                if (orig_nice < entries[i].orig_nice) {
                    entries[i].orig_nice = orig_nice;
                }
                return;
            }
        } else if (free_slot == kBgThreadMaxTracked) {
            free_slot = i;
        }
    }
    if (free_slot < kBgThreadMaxTracked) {
        entries[free_slot] = {tid, orig_nice, true};
    }
}

int BgThreadPriorityController::InterceptSetPriority(
        bool enabled, const BgThreadPriorityOps& ops, BgSetPriorityFn original,
        int which, id_t who, int prio) {
    if (original == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    if (!enabled || which != PRIO_PROCESS || prio >= kBgThreadTargetNice) {
        return original(which, who, prio);
    }

    char comm[32]{};
    pid_t target_tid = 0;
    bool has_comm = false;
    if (who == 0u) {
        has_comm = ops.read_current_comm != nullptr &&
                   ops.read_current_comm(comm, sizeof(comm));
        if (has_comm && ops.get_current_tid != nullptr) {
            target_tid = ops.get_current_tid();
        }
    } else {
        target_tid = static_cast<pid_t>(who);
        has_comm = target_tid > 0 && ops.read_task_comm != nullptr &&
                   ops.read_task_comm(target_tid, comm, sizeof(comm));
    }

    if (!has_comm || !IsGovernedBgThreadComm(comm)) {
        return original(which, who, prio);
    }

    const int result = original(which, who, kBgThreadTargetNice);
    if (result == 0) {
        pthread_mutex_lock(&mutex);
        RecordLocked(target_tid, prio);
        ++clamped_calls;
        pthread_mutex_unlock(&mutex);
    }
    return result;
}

void BgThreadPriorityController::VisitDemoteTask(pid_t tid, void* ctx_ptr) {
    auto* ctx = static_cast<DemoteScanContext*>(ctx_ptr);
    if (ctx == nullptr || ctx->ops == nullptr || tid <= 0) return;
    char comm[32]{};
    if (ctx->ops->read_task_comm == nullptr ||
            !ctx->ops->read_task_comm(tid, comm, sizeof(comm))) {
        return;
    }
    if (!IsGovernedBgThreadComm(comm)) return;

    int cur_nice = 0;
    if (ctx->ops->get_nice == nullptr || !ctx->ops->get_nice(tid, &cur_nice)) {
        return;
    }
    if (cur_nice >= kBgThreadTargetNice) return;

    if (ctx->ops->set_nice != nullptr &&
            ctx->ops->set_nice(tid, kBgThreadTargetNice)) {
        pthread_mutex_lock(&ctx->controller->mutex);
        ctx->controller->RecordLocked(tid, cur_nice);
        pthread_mutex_unlock(&ctx->controller->mutex);
        ++ctx->demoted;
    }
}

size_t BgThreadPriorityController::DemoteExistingTasks(
        const BgThreadPriorityOps& ops) {
    if (ops.for_each_task == nullptr) return 0u;
    DemoteScanContext ctx{this, &ops, 0u};
    ops.for_each_task(VisitDemoteTask, &ctx);
    pthread_mutex_lock(&mutex);
    demoted_scans += ctx.demoted;
    pthread_mutex_unlock(&mutex);
    return ctx.demoted;
}

size_t BgThreadPriorityController::RestoreTrackedTasks(
        const BgThreadPriorityOps& ops) {
    SnapshotEntry snapshot[kBgThreadMaxTracked]{};
    size_t count = 0u;

    pthread_mutex_lock(&mutex);
    for (size_t i = 0u; i < kBgThreadMaxTracked; ++i) {
        if (!entries[i].active) continue;
        snapshot[count++] = {entries[i].tid, entries[i].orig_nice};
        entries[i] = {0, 0, false};
    }
    pthread_mutex_unlock(&mutex);

    size_t restored = 0u;
    for (size_t i = 0u; i < count; ++i) {
        char comm[32]{};
        // Re-verify thread name before restoring to defend against TID reuse.
        if (ops.read_task_comm == nullptr ||
                !ops.read_task_comm(snapshot[i].tid, comm, sizeof(comm)) ||
                !IsGovernedBgThreadComm(comm)) {
            continue;
        }
        if (ops.set_nice != nullptr &&
                ops.set_nice(snapshot[i].tid, snapshot[i].orig_nice)) {
            ++restored;
        }
    }

    pthread_mutex_lock(&mutex);
    restored_scans += restored;
    pthread_mutex_unlock(&mutex);
    return restored;
}

BgThreadPriorityStats BgThreadPriorityController::ReadStats() {
    BgThreadPriorityStats out{};
    pthread_mutex_lock(&mutex);
    out.clamped_calls = clamped_calls;
    out.demoted_scans = demoted_scans;
    out.restored_scans = restored_scans;
    uint32_t active = 0u;
    for (size_t i = 0u; i < kBgThreadMaxTracked; ++i) {
        if (entries[i].active) ++active;
    }
    out.tracked_count = active;
    pthread_mutex_unlock(&mutex);
    return out;
}
