// SPDX-License-Identifier: Apache-2.0
#include "../../main/cpp/bg_thread_priority.h"

#include <assert.h>
#include <errno.h>
#include <future>
#include <thread>
#include <stdio.h>
#include <string.h>
#include <vector>

namespace {

struct FakeTask {
    pid_t tid;
    char comm[32];
    int nice;
};

std::vector<FakeTask> g_tasks;
pid_t g_current_tid = 0;
int g_orig_calls = 0;
int g_last_orig_prio = 999;

FakeTask* FindTask(pid_t tid) {
    for (auto& task : g_tasks) {
        if (task.tid == tid) return &task;
    }
    return nullptr;
}

pid_t FakeGetCurrentTid() { return g_current_tid; }

bool FakeReadTaskComm(pid_t tid, char* buffer, size_t size) {
    const FakeTask* task = FindTask(tid);
    if (task == nullptr || buffer == nullptr || size < 2u) return false;
    snprintf(buffer, size, "%s", task->comm);
    return buffer[0] != '\0';
}

bool FakeReadCurrentComm(char* buffer, size_t size) {
    return FakeReadTaskComm(g_current_tid, buffer, size);
}

bool FakeGetNice(pid_t tid, int* out_nice) {
    const FakeTask* task = FindTask(tid);
    if (task == nullptr || out_nice == nullptr) return false;
    *out_nice = task->nice;
    return true;
}

bool FakeSetNice(pid_t tid, int nice_value) {
    FakeTask* task = FindTask(tid);
    if (task == nullptr) return false;
    task->nice = nice_value;
    return true;
}

void FakeForEachTask(void (*visitor)(pid_t tid, void* ctx), void* ctx) {
    for (const auto& task : g_tasks) {
        visitor(task.tid, ctx);
    }
}

int FakeOriginalSetPriority(int which, id_t who, int prio) {
    ++g_orig_calls;
    g_last_orig_prio = prio;
    if (which != PRIO_PROCESS) return 0;
    const pid_t tid = who == 0u ? g_current_tid : static_cast<pid_t>(who);
    FakeTask* task = FindTask(tid);
    if (task != nullptr) task->nice = prio;
    return 0;
}

constexpr BgThreadPriorityOps kFakeOps = {
    FakeGetCurrentTid,
    FakeReadCurrentComm,
    FakeReadTaskComm,
    FakeGetNice,
    FakeSetNice,
    FakeForEachTask,
};

void TestAllowlistStrictness() {
    assert(IsGovernedBgThreadComm("maml-init-runti"));
    assert(IsGovernedBgThreadComm("maml-async-runt"));
    assert(IsGovernedBgThreadComm("maml-image-asyn"));
    assert(IsGovernedBgThreadComm("app-frb-pool"));
    assert(IsGovernedBgThreadComm("theme-frb"));
    assert(IsGovernedBgThreadComm("theme-frb-0"));
    assert(IsGovernedBgThreadComm("theme-frb-12"));

    // Critical render, GPU, VSync, control, and unrelated threads MUST be rejected.
    const char* excluded[] = {
        nullptr,
        "",
        "1.ui",
        "1.raster",
        "1.io",
        "IplrVkFenceWait",
        "IplrVkResMgr",
        "rt-launcher-mai",
        "rt-internal-cha",
        "rt-app-channel-",
        "sf-icon-rt",
        "window-rt",
        "recents-rt",
        "handoff_system_",
        "DartWorker",
        "io.worker.1",
        "com.miui.home",
        "VsyncReceiver",
        "binder:2150_1",
        "KeiZipRelease",
        "theme-frb-",
        "app-frb-pool-x",
        "maml-init-runtime",
    };
    for (const char* name : excluded) {
        assert(!IsGovernedBgThreadComm(name));
    }
    puts("bg_thread_priority: strict allowlist checks passed");
}

void TestInterceptAndRestoreLifecycle() {
    BgThreadPriorityController ctrl = BG_THREAD_PRIORITY_CONTROLLER_INIT;
    g_tasks = {
        {101, "1.ui", -20},
        {102, "1.raster", -20},
        {103, "rt-launcher-mai", -20},
        {104, "IplrVkResMgr", -20},
        {201, "maml-init-runti", -20},
        {202, "maml-async-runt", -20},
        {203, "maml-image-asyn", -20},
        {204, "app-frb-pool", -20},
        {205, "theme-frb-0", -20},
        {206, "appfrbasync0", 0},
    };
    g_orig_calls = 0;

    // 1) Disabled: pure pass-through even for allowlisted threads.
    g_current_tid = 201;
    assert(ctrl.InterceptSetPriority(false, kFakeOps, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 0u, -20) == 0);
    assert(g_last_orig_prio == -20);
    assert(ctrl.ReadStats().clamped_calls == 0u);

    // 2) Live enable scan demotes ONLY the 5 allowlisted negative-nice threads.
    ctrl.Enable();
    assert(ctrl.DemoteExistingTasks(kFakeOps) == 5u);
    assert(FindTask(101)->nice == -20);
    assert(FindTask(102)->nice == -20);
    assert(FindTask(103)->nice == -20);
    assert(FindTask(104)->nice == -20);
    assert(FindTask(201)->nice == kBgThreadTargetNice);
    assert(FindTask(202)->nice == kBgThreadTargetNice);
    assert(FindTask(203)->nice == kBgThreadTargetNice);
    assert(FindTask(204)->nice == kBgThreadTargetNice);
    assert(FindTask(205)->nice == kBgThreadTargetNice);
    assert(FindTask(206)->nice == 0);
    assert(ctrl.ReadStats().tracked_count == 5u);

    // 3) Re-pinning attempt while enabled is clamped to nice 0 for allowlisted threads,
    //    while 1.ui / rt-launcher-mai keep their requested -20.
    g_current_tid = 204;
    assert(ctrl.InterceptSetPriority(true, kFakeOps, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 0u, -20) == 0);
    assert(g_last_orig_prio == kBgThreadTargetNice);
    assert(FindTask(204)->nice == kBgThreadTargetNice);

    // Newly spawned allowlisted worker pinned via explicit tid.
    g_tasks.push_back({207, "maml-init-runti", 0});
    g_current_tid = 101;
    assert(ctrl.InterceptSetPriority(true, kFakeOps, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 207u, -20) == 0);
    assert(g_last_orig_prio == kBgThreadTargetNice);
    assert(FindTask(207)->nice == kBgThreadTargetNice);
    assert(ctrl.ReadStats().tracked_count == 6u);
    assert(ctrl.ReadStats().clamped_calls == 2u);

    // Non-allowlisted 1.ui calling setpriority(-20) is never clamped.
    g_current_tid = 101;
    assert(ctrl.InterceptSetPriority(true, kFakeOps, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 0u, -20) == 0);
    assert(g_last_orig_prio == -20);
    assert(FindTask(101)->nice == -20);
    assert(ctrl.ReadStats().clamped_calls == 2u);

    // 4) TID reuse protection on restore: rename tid 205 to an unrelated thread.
    snprintf(FindTask(205)->comm, sizeof(FindTask(205)->comm), "1.ui");
    FindTask(205)->nice = 0;

    // 5) Restore returns the 5 still-allowlisted threads to -20 and skips reused tid 205.
    assert(ctrl.RestoreTrackedTasks(kFakeOps) == 5u);
    assert(FindTask(201)->nice == -20);
    assert(FindTask(202)->nice == -20);
    assert(FindTask(203)->nice == -20);
    assert(FindTask(204)->nice == -20);
    assert(FindTask(207)->nice == -20);
    assert(FindTask(205)->nice == 0);  // Skipped because comm no longer matches!
    assert(ctrl.ReadStats().tracked_count == 0u);
    puts("bg_thread_priority: intercept, scan, TID-reuse guard, and restore passed");
}

void TestCapacityAndRollback() {
    BgThreadPriorityController ctrl = BG_THREAD_PRIORITY_CONTROLLER_INIT;
    ctrl.Enable();
    g_tasks.clear();
    for (size_t i = 0; i <= kBgThreadMaxTracked; ++i) {
        g_tasks.push_back({static_cast<pid_t>(i + 1), "theme-frb", -8});
    }
    auto fail = [](int, id_t, int prio) {
        assert(prio == kBgThreadTargetNice);
        errno = EAGAIN;
        return -1;
    };
    assert(ctrl.InterceptSetPriority(true, kFakeOps, fail, PRIO_PROCESS, 65, -18) == -1);
    assert(errno == EAGAIN && ctrl.ReadStats().tracked_count == 0);
    auto failing_ops = kFakeOps;
    failing_ops.set_nice = [](pid_t, int) { return false; };
    assert(ctrl.DemoteExistingTasks(failing_ops) == 0);
    assert(ctrl.ReadStats().tracked_count == 0);

    assert(ctrl.DemoteExistingTasks(kFakeOps) == kBgThreadMaxTracked);
    assert(FindTask(65)->nice == -8);
    assert(ctrl.InterceptSetPriority(true, kFakeOps, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 65, -17) == 0);
    assert(g_last_orig_prio == -17 && FindTask(65)->nice == -17);
    assert(ctrl.InterceptSetPriority(true, kFakeOps, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 1, -12) == 0);
    assert(g_last_orig_prio == kBgThreadTargetNice);
    assert(ctrl.InterceptSetPriority(true, kFakeOps, fail, PRIO_PROCESS, 1, -20) == -1);
    assert(ctrl.RestoreTrackedTasks(failing_ops) == 0);
    assert(ctrl.ReadStats().tracked_count == kBgThreadMaxTracked);
    assert(ctrl.RestoreTrackedTasks(kFakeOps) == kBgThreadMaxTracked);
    assert(FindTask(1)->nice == -12 && FindTask(65)->nice == -17);
    puts("bg_thread_priority: capacity, failed mutations, and restore retry passed");
}

std::promise<void> mutation_entered;
std::promise<void> resume_mutation;

int PausedOriginal(int which, id_t who, int prio) {
    mutation_entered.set_value();
    resume_mutation.get_future().wait();
    return FakeOriginalSetPriority(which, who, prio);
}

void TestDisableDuringMutation(bool sweep) {
    BgThreadPriorityController ctrl = BG_THREAD_PRIORITY_CONTROLLER_INIT;
    ctrl.Enable();
    g_tasks = {{77, "theme-frb", -14}};
    mutation_entered = {};
    resume_mutation = {};
    auto entered = mutation_entered.get_future();
    auto ops = kFakeOps;
    ops.set_nice = [](pid_t tid, int nice_value) {
        if (nice_value == kBgThreadTargetNice) {
            return PausedOriginal(PRIO_PROCESS, tid, nice_value) == 0;
        }
        return FakeSetNice(tid, nice_value);
    };
    std::thread worker([&] {
        if (sweep) assert(ctrl.DemoteExistingTasks(ops) == 1);
        else assert(ctrl.InterceptSetPriority(true, ops, PausedOriginal,
                                              PRIO_PROCESS, 77, -18) == 0);
    });
    entered.wait();
    assert(ctrl.ReadStats().tracked_count == 1);
    ctrl.RestoreTrackedTasks(ops);
    resume_mutation.set_value();
    worker.join();
    assert(FindTask(77)->nice == (sweep ? -14 : -18));
    assert(ctrl.ReadStats().tracked_count == 0);
    assert(ctrl.ReadStats().restored_scans == 1);
    // Simulate a hook that sampled the enabled flag just before disable.
    assert(ctrl.InterceptSetPriority(true, ops, FakeOriginalSetPriority,
                                     PRIO_PROCESS, 77, -11) == 0);
    assert(FindTask(77)->nice == -11);
}

}  // namespace

int main() {
    TestAllowlistStrictness();
    TestInterceptAndRestoreLifecycle();
    TestCapacityAndRollback();
    TestDisableDuringMutation(false);
    TestDisableDuringMutation(true);
    return 0;
}
