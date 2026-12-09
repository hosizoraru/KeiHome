# libxposed API 102 and R8

## Source boundary

Reviewed the official [`102.0.0` source](https://github.com/libxposed/api/tree/102.0.0),
revision `45e7c5cfe54725b6d828d8b7be65e22ce60c67e4`, alongside the exact
`io.github.libxposed:api:102.0.0` AAR used by this build. The source is retained under
`.artifacts/inputs/libxposed/api-102.0.0`; dependency hashes are in the dated receipt.

The [official README](https://github.com/libxposed/api/blob/102.0.0/README.md) uses a
public no-argument module constructor and allows optimization in its R8 example.
Its example can also rename an entry if `java_init.list` is adapted. KeiHome keeps
its existing full member/name fence for cross-generation compatibility. The example
is not evidence that every module's private members or JNI boundaries can be renamed.

[`XposedInterfaceWrapper`](https://github.com/libxposed/api/blob/102.0.0/api/src/main/java/io/github/libxposed/api/XposedInterfaceWrapper.java)
requires framework attachment before API use. Modules must not perform their own
attachment; a cold-construction probe must therefore avoid fabricating a framework.
The API remains a compile-only dependency, supplied by the actual framework in
injected processes.

[`XposedModuleInterface`](https://github.com/libxposed/api/blob/102.0.0/api/src/main/java/io/github/libxposed/api/XposedModuleInterface.java)
places retirement in old code and adoption in new code. Package lifecycle callbacks
are not automatically replayed after reload; modules must restore their hooks or
explicitly replace surviving handles. Retirement must also release the module's
own workers/resources. R8 name retention alone cannot establish lifecycle correctness.
KeiHome's generation handoff and fresh Hook installation remain necessary.

[`XposedInterface.deoptimize`](https://github.com/libxposed/api/blob/102.0.0/api/src/main/java/io/github/libxposed/api/XposedInterface.java)
addresses host runtime optimization that bypasses hooked call sites. Keeping all
module code unoptimized is not a substitute for selecting and deoptimizing those
host members where required.

## Accepted rule adjustment

```proguard
-keep,allowoptimization class os.kei.hyper.home.xposed.KeiHomeModule {
    *;
}
```

This enables R8 code optimization while keeping the complete entry and member
boundary. The AGP 9.5.1 analyzer confirms the difference:

| Constraint attributed to the module rule | Before | After |
| --- | --- | --- |
| Class / field / method retention | 1 / 8 / 26 | 1 / 8 / 26 |
| Prevent renaming | Yes | Yes |
| Prevent shrinking | Yes | Yes |
| Prevent optimization | Yes | No |

This is permission for the optimizer, not a measured APK-size or runtime-speed
improvement. The status version pill is part of the same candidate build, so whole
APK-size comparisons would not isolate this rule's effect.

The earlier callback-only experiment in [r8-boundaries.md](r8-boundaries.md) remains
inconclusive and is not reintroduced.

## Lessons from MiuiBackGestureHook

Reviewed the Apache-2.0 reference at `c4a39e0` and the R8-related build, rules,
consumer configuration and commit history. Its constructor-only entry fence fits
that module's design and is not a direct replacement for KeiHome's cross-generation
boundary. Source-level diagnostic gates are useful; no blanket logging removal is
needed. KeiHome's handoff INFO messages are part of deployment verification.

## Process ownership during an APK update

Keep `autoHotReload=true`. LSPosed dispatches the initial update. After
`MY_PACKAGE_REPLACED`, KeiHome schedules one background check with a minimum
delay of 30 seconds. If HyperOS blocks broadcast autostart, opening the manager schedules the job
on a background dispatcher. Both entry points share one job ID and the package update timestamp.
A completed check and its retry budget survive manager process death. A later update receives a
fresh budget. `KeiHomeReload` records scheduling and completion. Android controls when the job runs.
The same check is available
when the manager connects. Both paths use fresh framework-issued handles, serialize
requests, and request recovery only for `STALE` or `FAILED` Java owners in the
current user. Check `KeiHomeReload` for the target PID and result. A dead PID
can no longer receive a request. Its successor loads the installed APK on startup.
[API 102 service source](https://github.com/libxposed/service/blob/102.0.0/service/src/main/java/io/github/libxposed/service/XposedService.java)

The shared process predicate covers system server, SystemUI, Themes, the share
resolver, Settings main, Security main and `:ui`, and Bilibili main. Inactive
workers skip module bookkeeping. The launcher's mapped native library has its
own initialization and restart requirements. Cold package callbacks also check the
package against the process owner. Bilibili rebinds the inherited method handles
when the host loader and method signatures match. It releases obsolete handles,
including when the user has disabled the adaptation.

On LSPosed 7944 the detach callback removes the local Java entry. The loader
can still return success with an empty entry set. API 102 exposes package
scope and a module-wide automatic-update switch. It provides no per-process
exclusion from the framework's update notification. An AVD trial with automatic
updates disabled successfully targeted seven Java owners, but LSPosed posted its
restart-required notification. Keep the framework dispatcher enabled in releases.
[Module configuration and scope](https://github.com/libxposed/api/blob/102.0.0/api/src/main/java/io/github/libxposed/api/package-info.java)

On 2026-11-19, Phone AVD 7944 and physical pandora 7940 each reported 12
successes on b0598 → b0599. The AVD Security `:cache` PID 29728 survived both
updates to b0598 and b0599. An earlier b0596 update lost a different `:cache`
PID to `umms_selfcheck` during dispatch. Future process-death notifications
remain possible. Physical Bilibili PID 18779 rebound the inherited methods and
resumed drawing its visible footer through the 65 px navigation inset. The
unit suite covered recovery state selection. Receipts are under
`.artifacts/research/process-reload-20261119` and
`.artifacts/research/gesture-glass-20261119/rim-study/b599-deploy`.

The next Phone AVD test kept Settings PID 8138 in the foreground. A disposable
b0600 build rejected its first `onHotReloading` in this process before retiring
any resources. An ordinary in-place install of unmodified b0601 produced the
following sequence on LSPosed 7944. No KeiHome activity was opened and no job
was forced. Times are local device time.

| Time | Evidence |
| --- | --- |
| 22:54:16 | Settings returned `false` and LSPosed reported `FAILED` (1). |
| 22:55:46 | The scheduled check found one recoverable target. PID 8138 accepted retirement and installed its host icon hooks. The callback returned `SUCCEEDED`. |
| 22:58:36 | A read-only instrumentation check found `UP_TO_DATE` for PID 8138, with `loadedVersionCode == installedVersionCode == 113000601`. |

The active LSPosed notification still reported ten successes and one failure
after that final check. On this framework build the installation notification
reflects the original automatic dispatch. The later service callback establishes
recovery independently. The observation is specific to 7944. A separate b0602
install lost Security `:cache` to `umms_selfcheck` (4, `PROCESS_DIED`).

### Frozen optional targets and `status=3` (`HOT_RELOAD_IN_PROGRESS`)

On 2026-12-08 on physical `pandora` running LSPosed `2.2.2-log (7961)`, two
consecutive in-place updates (`22:38:40` and `23:08:48`) reported 9 core hosts
succeeding and 3 Bilibili processes (`tv.danmaku.bili/10669`,
`tv.danmaku.bili:web/1931`, `tv.danmaku.bili:download/32472`) failing with
`status=3, message=null` (`IXposedService.HOT_RELOAD_IN_PROGRESS`). First-hand
inspection of the device cgroups, verbose logs, and LSPosed `daemon.apk` showed
that Android's cached-app freezer had frozen all three `uid=10346` processes
(`cgroup.freeze=1`, `do_freezer_trap`): the `20:53` auto-update set each
target's in-flight callback slot (`target.f != null` → `RELOADING`) and issued a
`FLAG_ONEWAY` Binder call into the frozen processes, so subsequent updates
immediately rejected with `status=3` before dispatching into the target.

KeiHome preserves `autoHotReload=true`, zero-hook passive sentinels without
`detach()`, and kernel freezer boundaries. Instead of pushing `hotReloadModule`
requests into optional `tv.danmaku.bili`, `ModuleUpdateReceiver.kt` skips
`tv.danmaku.bili` in both background and manual recovery and limits automatic
retry via `shouldRetryHotReload` to core targets with uncertain callbacks or
null-message transient refusals (capped at 3 attempts per `VERSION_CODE`).
`FrameworkConnection.kt` restricts `pendingTargets` and the `待交接 · N` pill to
active core system hosts (with explicit manual retry for `STALE`/`FAILED` core
hosts), while projecting any pending optional `tv.danmaku.bili` target to a
separate `bilibiliPending` boolean for a calm cold-start hint inside the
Runtime Sheet and Bilibili settings (without degrading Hero status, nagging
pills, subprocess clutter, or polling). `scripts/lsposed_reload_parser.py`
classifies `status=3` as `failureReason="reload_in_progress"`.

The disposable patch, first failure, callback, framework generation assertion
and post-recovery notification are in
`.artifacts/research/gesture-reload-acceptance-20261119/`. For a subsequent
controlled run, invoke `ModuleRetirementDeviceTest#recoveredPidRunsInstalledVersion`
with `recoveredPid` and `recoveredProcess` from the failed dispatch after observing
the autonomous callback. The assertion only reads framework state.

The reference's SDK assumptions also should not replace KeiHome's actual target and
ABI checks. Manifest-rule overlap alone is insufficient evidence to delete explicit
component guards. Native JNI contracts and the JGit NLS reflection fields have their
own retention requirements, which remain intact.

## Focused acceptance

Evidence: `.artifacts/research/status-version-r8-20261112/`.

* Current AGP `analyzeReleaseR8Config` reports before/after constraints. The installed
  skill's optional converter scripts are absent; the analysis uses the generated
  HTML report's bundled data/parser, with the raw PB and HTML retained.
* The retired entry probe (`scripts/tests/libxposed-entry/`, preserved in git history) read the real APK
  `java_init.list`, verifies zero packaged API implementation classes, cold-constructs
  the entry, checks all six declared lifecycle signatures and exercises an empty
  synthetic Launcher retirement. Its API jar comes from the exact dependency AAR.
* The library probe checks all 927 JGit NLS string fields, the named probe-service
  constructor/lifecycle members, and DexKit native load/query/close in the correct
  APK child classloader. Service reflection does not constitute a service binding test.
* Real API102 acceptance must cover both a Debug-to-minified-Release transition and
  a subsequent minified-Release-to-Release transition, including complete
  system-server initialization and unchanged critical process identities.

The synthetic entry probe does not establish a live system cold boot, framework
attachment or classloader collection. The dated receipt records final validation;
do not replace actual reload acceptance with ABI inspection or Hook counts alone.
