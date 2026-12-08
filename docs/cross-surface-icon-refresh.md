# Cross-surface icon refresh

KeiHome keeps the launcher, recent tasks, and SystemUI icon paths separate. A
launcher icon cache update does not automatically replace a `TaskDescription`
bitmap already held by the recent-task surface, and SystemUI may keep an
independent application-icon bitmap cache.

The current implementation uses one bounded worker cache for verified static
resources and the closed dynamic templates already emitted by KeiHome
(ColorOS and Apple calendar/clock). It reads only bounded PNG/XML entries from the
installed theme archive. Foreign MAML documents, binders, expressions, and
arbitrary content providers are never executed. Dynamic snapshots are
appearance- and locale-aware; minute changes invalidate only the dynamic
entry.

The recent-task bridge checks that the base intent and available task roots
identify the same package for the current user. It rejects document,
multiple-task, excluded, alternate-identity, and cross-package entries.
An Intent action or URI can still lead to a normal package task. The worker
prefers artwork for a verified launcher entry, including a dialer alias,
then shares the package artwork across other entry points. Package fallback
requires that the task has no explicit icon resource, bitmap, or filename.
Explicit icons retain the existing plain launcher-intent and verified
launcher-entry checks. The bridge replaces the outgoing copied
`TaskDescription` icon and preserves the title, colors, description and other
task fields. A cache miss leaves the system result unchanged.
Native description notifications retain `RunningTaskInfo`. Incoming events use
the platform Parcelable copy; refresh replays reproduce the system's lite event
with task ID, user/display IDs, token and a copied description. A
`RecentTaskInfo` is never sent to a listener that casts to `RunningTaskInfo`.
After installation, one worker-side native recent-task query also registers
existing tasks, so previously cached offscreen icons can be invalidated without
reopening their apps. No periodic task query is added. Retention is bounded to
64 tasks, whose 192px ARGB snapshots fit within the 9 MiB pixel cache budget and avoid
cache-ready eviction/reload churn; tasks outside the bound retain native behavior.
Inactive tasks may have no live `baseActivity`. Ordinary retained roots must
belong to the same package. For a plain `MAIN`/`LAUNCHER` task with proxy
content, the framework's `realActivity` must match the base intent's exact
component and any `origActivity` must agree. The cache still verifies that
component's launcher registration and requires component artwork. This
covers the Theme Store entry backed by a Themes activity on Home 0308.
A direct launch of a declared launcher component can have
neither a `MAIN` action nor `LAUNCHER` category. The cache worker confirms the
component against the package's launcher entries before rendering either kind
of task. Document intents, routes with data, and unrelated activities retain
their native task icons.

Package-only artwork can supply the icon when the activity has no usable
theme resource. When the installed theme has no KeiHome icon, the recent-task
bridge uses KeiHome's appearance-qualified APK drawable. Other apps without
artwork retain the system icon.

Returning a copy from a query and notifying task listeners are separate
operations. Only the latter records a delivered snapshot. The bridge keeps at
most one pending replay per task, reads the current cache entry on delivery,
and replays the saved native description when a replacement no longer exists.
Delivery tracking uses weak bitmap references so older pixels can be released
after cache invalidation. The worker yields after eight render requests, and
minute ticks target only dynamic artwork.

November 19, 2026 verification used Debug `112000736`. Phone AVD Home 9261
and physical Home 9259 both updated the existing Bilibili task with its
original task ID and app process. The physical recent-task query returned 21
entries and tracked 15 eligible candidates for resolution. KeiHome and
Bilibili both showed the active theme's dark artwork on the physical phone.
On the AVD, both cards also followed a light-to-dark round trip without
reopening either app. Both devices retained their original theme hash, palette,
night setting, and critical process IDs. Captures and deployment receipts are
under `.artifacts/research/recents-retained-20261119/`.

Debug `112000739` extended the same path to retained tasks opened through
Dial, theme details, and Security Center alerts. On physical Home 9259,
the original tasks 15548, 15526, and 15518 received dark icons without
reopening the underlying activities. The dialer used its launcher alias.
Themes and Security Center had no enabled launcher entry and used their
package artwork. The same scroll through Recents confirmed KeiHome and
Bilibili remained dark. Captures and task records are under
`.artifacts/research/recents-app-identity-20261119/`.

The SystemUI bridge is deliberately narrower. It resolves
`AppIconsManager.getAppIconBitmap(int, String): Bitmap` and replaces only a cache hit
for the current user. Misses, badges, work-profile presentation, and every
other SystemUI path remain native. The bridge has a bounded worker, a
generation guard for hot reload, and no image decoding or Binder work on the
hook thread. If the current SystemUI plugin loader does not expose the
authenticated method, the bridge disables itself and keeps native behavior.
The live host loader is reused and a `Bitmap` is returned, rather than a
`BitmapDrawable`. Existing notification rows are not forcibly rebound.

## Bounded work and refresh policy

Each host uses a background-priority worker. Repeated invalidations share one
drain runnable instead of retaining one queued job per icon per event. Each turn
renders at most eight entries and yields to appearance events and retirement.
A contiguous drain reuses its ZIP directory and reads locale/night/palette state
once. New appearance generations close the old archive and discard obsolete
unpublished results.

The bitmap budgets are 64 recent-task and 32 SystemUI application icons.
At 192px ARGB, the respective pixel budgets are 9 MiB and 4.5 MiB. Recents
can retain up to 128 lightweight lookup identities, since a task may need
both a launcher-entry check and a package snapshot. Remembering the negative
entry results keeps queries from repeating as older cards are visited.
Access-order retention allows new apps to replace old entries. Native owners
may retain delivered bitmaps, which are never recycled on eviction.

Only recent tasks need a coalesced ready notification. SystemUI has no empty
ready callback or forced row rebind. Neither host prewarms unrelated applications.
Font-scale and orientation-only changes retain the fixed-pixel snapshots;
night/locale changes still invalidate them. Status-bar notification glyphs,
custom/conversation artwork, badges and animation ownership stay native.

### Xiaomi Weather snapshots

On `OS4.0.8.0.XBLCNXM`, `AppIconsManager.loadAppIcon` takes the OEM themed
drawable and can flatten its MAML layers through `DrawableUtils.drawable2Bitmap`.
The flattening path can substitute each fancy layer's quiet drawable. Notification
headers also have an app-resource fallback, and `IconManager.getIconDescriptor`
can take the small icon posted by the app. The active Weather archive's
root `quietImage.png` contains different artwork from its native layers. The
weather push used for validation posts `com.miui.weather2:mipmap/launch_icon`
as its small icon.

The shared snapshot renderer recognizes the bounded Weather display schema
used by the exporter, composes the authored layers in the native adaptive
viewport, then applies the archive mask. It reads the current temperature
from Xiaomi Weather's provider and draws the pack's own glyphs. Day/night
resources use the same schema as publication. A missing weather reading keeps
the authored base artwork visible, and an unrecognized schema takes the
existing static fallback. Provider and ZIP work stay off the UI thread.
The snapshot owners use the same minute boundary as other dynamic icons.

SystemUI's notification header may recover the snapshot from the verified
weather notification and its row, including rows already attached during hot
reload. Notification-provided custom icons still have their own paths. For
the status bar, require that the posted small icon matches the installed
Weather application's launcher resource. Accept the native app bitmap or
the matching resource descriptor, then give the shared bitmap to the OEM
renderer through a copy of its descriptor. This covers both its preloaded
and resource-loading paths while keeping its layout and scaling. Dedicated
small icons keep their original resource.

On the physical Xiaomi 17 Pro with LSPosed 7953, KeiOS-signed build
`115000800` updated in place. The notification header, status bar and recent
tasks showed the authored clouds and `10°`. The active archive SHA-256 and
the launcher, SystemUI and system-server PIDs matched the pre-install values.
The renderer regression passed on the same device with negative temperature,
missing weather data, day/night assets and final-mask assertions. Sharing and
sidebar hosts were traced to the shared cache, and the splash fallback was
traced to the shared renderer. Those three views lacked a visual acceptance
case in this run. Evidence is in `.artifacts/weather-surfaces-20261125/`.

Real-worker device tests cover 100 invalidations with one shared palette read
for 32 retained icons, eight-item yielding, memory-only cache hits, replacement
across 160 names without recycling an externally held bitmap, configuration
filtering and idle startup without prewarming. These deterministic bounds do not
establish a universal CPU/FPS or battery improvement. The November 10 cost pass
passed 59 focused JVM tests and 20 Phone AVD device tests. Its receipt is
`.artifacts/research/surface-icon-cost-20261110/acceptance.json`.

## November 10 repair

Three independent faults explained the reported symptoms:

1. Cache shutdown posted cleanup and immediately checked worker liveness, so
   the first retirement could fail. Shutdown now confirms cleanup and thread
   exit within a bounded deadline, retains retry state, and never joins from
   the main/cache thread.
   Runtime retirement also closes admission before bounded callback draining,
   avoiding immediate rejection simply because a short callback is in flight.
2. Recent-task initialization used the `android` context's nonexistent
   application code cache. Its optional parser fallback now uses a module-owned
   system directory. Source authentication also follows
   `fillTaskInfo → getTaskDescription → mTaskDescription`, rather than requiring
   a direct field read in the caller.
3. Older ColorOS calendars used a different fixed color pair. The renderer now
   recognizes that complete historical template and draws the date and localized
   weekday, instead of publishing only its empty background.

Phone AVD verification includes visible light/dark Calendar date/weekday changes
in existing recent tasks, successful activation of the narrow SystemUI bridge,
and consecutive API 102 deployments with unchanged Launcher, SystemUI and
system-server identities. No scope restart was needed during this repair.
The inactive-task repair increased admitted tasks from 4 to 11 out of the same
15 returned tasks, and refreshed an older KeiHome card without reopening it.
The November 9 development restart remains separate historical evidence.
Other launcher versions, physical devices and every notification layout are
outside this acceptance claim.

Receipts: `.artifacts/research/cross-surface-icons-20261110/acceptance.json`.

The optional `RecentTaskNotificationCopyDeviceTest` uses
`-e surfaceSystemContracts true`. Its token fixture requires hidden-API access,
matching the privileged production caller; the Phone AVD test temporarily
relaxes `hidden_api_policy` and restores its exact previous value afterward.
Ordinary app instrumentation does not exercise this privileged fixture.

## Recents task-icon white-backing fix (HyperOS 4 Launcher)

HyperOS 4 System Launcher's `RecentsTaskLoader._getAndUpdateTaskIcon` decodes
`TaskDescription.mIcon` and passes it through `IconComposer.applyStyle(decoded)`
with omitted named arguments (`packageName = null`, `whiteBacking = true`).
Under any non-default icon pack with `transform_config.xml` (`isFullMask = true`),
`IconRenderer.renderWithPathMask(..., whiteBacking = true)` fills `scaledMask`
with solid `#FFFFFFFF` before compositing the decoded bitmap via `srcOver` and
clipping with `dstIn`. Because themed icons from `RecentTaskAppIconRuntime` are
already alpha-masked (and packs such as ColorOS Classic ART+ use rounder corners
than HyperOS 4's `ConfigIconMask`), compositing anti-aliased or rounder dark
corners over `#FFFFFFFF` produces a 1–2 px bright white ring around every dark
Recents icon.

The native launcher module (`app/src/main/cpp/recents_white_backing_*`) fixes
this at the exact source without altering `TaskDescription.mIcon` alpha or
leaking unmasked square bitmaps to SystemUI / Freeform / Taskbar:

- Structural Dart AOT resolution (`ResolveRecentsWhiteBacking`) uniquely
  identifies `IconComposer.applyStyle` and `RecentsTaskLoader._getAndUpdateTaskIcon`
  across all 15 Phone builds (`7722`–`0311`) and `pad-5490` with zero hardcoded
  offsets or version allowlists, and re-verifies prologues and the 16-byte
  `_initAsync` window before publication (`PatchArm64Tail16`).
- The 80-byte AArch64 bridge checks `IconComposer.applyStyle`'s saved caller LR
  (`[x29, #8]`) before `_initAsync` and forces `[x29, #white_backing_slot]` to
  Dart `false` (`x22 + 0x30`) **only** when called from
  `RecentsTaskLoader._getAndUpdateTaskIcon`. All other `applyStyle` callers
  keep native behavior, raw square `TaskDescription` icons still receive
  `dstIn(scaledMask)` squircle clipping, and pre-masked dark / rounder /
  circular / frameless icons render with zero white backing.
- On Phone, discovery reuses the shared `Arm64DartEntryIndex` and installs
  after `InstallMonetFeatureForVerifiedImage` so `MonetSelection` hashes
  pristine `applyStyle` bytes first; on Pad, only this shared Recents fix runs
  on a fresh launcher isolate while Phone-only desktop hooks stay disabled.
- Diagnostic observability: successful installation sets
  `kNativeRecentsWhiteBackingCapability` (`16384` / `0x4000`,
  `LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING`) across both Phone and Pad
  for the Status UI and native capability reports, while App logs and
  deduplicated LSPosed handshake diagnostics record `capabilities`, `nativeStale`,
  the active theme archive's `maskKind` (`FULL_MASK` / `LEGACY` / `NONE`), and
  pack preparation/import summaries.
