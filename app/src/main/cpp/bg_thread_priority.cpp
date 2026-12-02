// SPDX-License-Identifier: Apache-2.0
#include "bg_thread_priority.h"

#include <errno.h>
#include <string.h>
#ifdef __ANDROID__
#include <android/log.h>
#endif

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

}  // namespace

bool IsGovernedBgThreadComm(const char* comm) {
    if (comm == nullptr || comm[0] == '\0') return false;
    for (const char* allowed : kExactAllowlist) {
        if (strcmp(comm, allowed) == 0) return true;
    }
    return strncmp(comm, kThemeFrbPrefix, kThemeFrbPrefixLen) == 0 &&
           comm[kThemeFrbPrefixLen] != '\0';
}

void BgThreadPriorityController::Enable() {
    pthread_mutex_lock(&mutex);
    // An old mutation or restore must finish before the next lease can demote.
    while (!active) {
        bool busy = false;
        for (const auto& entry : entries) busy |= entry.busy;
        if (!busy) break;
        pthread_cond_wait(&idle, &mutex);
    }
    active = true;
    pthread_mutex_unlock(&mutex);
}

BgThreadTrackedEntry* BgThreadPriorityController::Reserve(pid_t tid, uint64_t* epoch) {
    if (tid <= 0) return nullptr;
    pthread_mutex_lock(&mutex);
    *epoch = generation;
    BgThreadTrackedEntry* slot = nullptr;
    while (active && generation == *epoch) {
        for (auto& entry : entries) {
            if (entry.tid == tid) {
                slot = &entry;
                break;
            }
            if (!slot && entry.tid == 0) slot = &entry;
        }
        if (!slot) break;
        if (!slot->busy) {
            slot->tid = tid;
            slot->busy = true;
            break;
        }
        slot = nullptr;
        pthread_cond_wait(&idle, &mutex);
    }
    pthread_mutex_unlock(&mutex);
    return slot;
}

// The caller owns a busy slot until restoration (including the syscall) finishes.
bool BgThreadPriorityController::Restore(BgThreadTrackedEntry* entry,
                                         const BgThreadPriorityOps& ops) {
    char comm[32]{};
    const bool matching = ops.read_task_comm &&
            ops.read_task_comm(entry->tid, comm, sizeof(comm)) && IsGovernedBgThreadComm(comm);
    const bool restored = matching && ops.set_nice && ops.set_nice(entry->tid, entry->orig_nice);
#ifdef __ANDROID__
    if (matching && !restored) {
        __android_log_print(ANDROID_LOG_WARN, "KeiHomeThreadPrio",
                            "restore failed for tid=%d nice=%d errno=%d; retaining slot",
                            entry->tid, entry->orig_nice, errno);
    }
#endif
    pthread_mutex_lock(&mutex);
    if (!matching || restored) *entry = {};
    else entry->busy = false;
    if (restored) ++restored_scans;
    pthread_cond_broadcast(&idle);
    pthread_mutex_unlock(&mutex);
    return restored;
}

void BgThreadPriorityController::Finish(BgThreadTrackedEntry* entry, uint64_t epoch,
        int nice_value, bool success, bool intercepted, const BgThreadPriorityOps& ops) {
    pthread_mutex_lock(&mutex);
    if (success) {
        if (!entry->committed || nice_value < entry->orig_nice) entry->orig_nice = nice_value;
        entry->committed = true;
        if (intercepted) ++clamped_calls;
        else ++demoted_scans;
    }
    if (entry->committed && generation != epoch) {
        pthread_mutex_unlock(&mutex);
        Restore(entry, ops);
        return;
    }
    if (!entry->committed) *entry = {};
    else entry->busy = false;
    pthread_cond_broadcast(&idle);
    pthread_mutex_unlock(&mutex);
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

    uint64_t epoch;
    auto* slot = Reserve(target_tid, &epoch);
    if (!slot) return original(which, who, prio);
    const int result = original(which, who, kBgThreadTargetNice);
    const int saved_errno = errno;
    Finish(slot, epoch, prio, result == 0, true, ops);
    errno = saved_errno;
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

    if (!ctx->ops->set_nice) return;
    uint64_t epoch;
    auto* slot = ctx->controller->Reserve(tid, &epoch);
    if (!slot) return;
    const bool success = ctx->ops->set_nice(tid, kBgThreadTargetNice);
    ctx->controller->Finish(slot, epoch, cur_nice, success, false, *ctx->ops);
    if (success) ++ctx->demoted;
}

size_t BgThreadPriorityController::DemoteExistingTasks(
        const BgThreadPriorityOps& ops) {
    if (ops.for_each_task == nullptr) return 0u;
    DemoteScanContext ctx{this, &ops, 0u};
    ops.for_each_task(VisitDemoteTask, &ctx);
    return ctx.demoted;
}

size_t BgThreadPriorityController::RestoreTrackedTasks(
        const BgThreadPriorityOps& ops) {
    BgThreadTrackedEntry* snapshot[kBgThreadMaxTracked];
    size_t count = 0;
    pthread_mutex_lock(&mutex);
    active = false;
    ++generation;
    for (auto& entry : entries) {
        // Finish handles in-flight mutations after their syscall returns.
        if (!entry.committed || entry.busy) continue;
        entry.busy = true;
        snapshot[count++] = &entry;
    }
    pthread_cond_broadcast(&idle);
    pthread_mutex_unlock(&mutex);

    size_t restored = 0;
    for (size_t i = 0; i < count; ++i) {
        if (Restore(snapshot[i], ops)) ++restored;
    }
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
        if (entries[i].tid != 0) ++active;
    }
    out.tracked_count = active;
    pthread_mutex_unlock(&mutex);
    return out;
}
