# MIUIX pages, icon previews and refresh

The four pages retain the existing MIUIX top bar and sample-based liquid-glass
navigation. English, Simplified Chinese and Japanese cover all new controls.

## Page responsibilities

- Status: four compact MIUIX cards for framework identity, runtime, Monet and app
  counts. Runtime and Monet details expand independently. The framework version
  name/code come from API 102 service getters, separately from the API level and
  module build. A loaded hook is not proof of a visually updated icon.
  The light/dark refresh timestamp remains unreported without a runtime receipt.
- Apps: search/filter the accessible launcher applications and show their actual
  light, dark, Monet-light and Monet-dark resources. The default filter includes
  detected night or monochrome resources. Invalid/missing monochrome layers use
  the original icon and a fallback label; unavailable palettes are not invented.
- Monet: retain the existing source/seed/style picker and unapplied draft while
  navigating or reading new palette data. Applying is a separate action.
- Settings: app-only System/Light/Dark appearance, language, icon-preview
  visibility, preview-cache clearing, and copyable app/version/platform details.
  Appearance also updates system-bar contrast and the liquid-glass chrome.

## Refresh scope

| Button | Work requested |
| --- | --- |
| Status | Read framework/target state, palette and last application receipt; rescan app capabilities and invalidate preview cache. |
| Apps | Rescan accessible profiles, invalidate preview cache, and read the current palette. Keep filter and search text. |
| Monet | Request fresh wallpaper extraction through API 102, await its read receipt, then read palette/settings/framework state. Keep the unapplied draft. |

The button shows progress and prevents repeat submissions for its page. Existing
contents remain visible. A completion time or partial-failure message is exposed
as a polite accessibility live region. Wallpaper refresh is described in
[wallpaper-colors.md](wallpaper-colors.md#explicit-palette-refresh).

## State and rendering costs

`HomeViewModel` owns scans and pending actions across configuration changes.
Each page collects its own lifecycle-aware state. The root navigation does not
collect every scanner, framework and palette update. Only the visible page polls
framework/palette data, and polling stops below STARTED. App scanning starts on
Apps entry or explicit refresh; package callbacks invalidate results without a
new manifest receiver. Search, drafts and per-page scroll positions survive tab
navigation. Search/filter work is remembered, and application rows have stable
user/package keys and content types.

Framework snapshots project SDK targets into scalar state/version values. Release
compiler reports now infer `FrameworkSnapshot` and `FrameworkTarget` as stable;
the baseline snapshot was unstable. `AppCapabilityCard`, `StatusPage`,
`MonetSummaryContent` and `PreviewPreferences` are restartable/skippable. No mutable
SDK or bitmap types were falsely annotated as immutable.

`IconPreviewRepository` renders off the main thread with at most two concurrent
jobs and a 4 MiB LRU bitmap budget. It resolves the actual launcher entry and
profile by user serial. Keys include component, app version, APK stamps, resource
configuration, density and requested size. Cache hits avoid creating Resources.
It preserves adaptive-icon child bounds/masks and checks actual monochrome alpha
quality. Cached alpha masks are recolored at draw time; palette changes do not
rerasterize them. Item cancellation cancels its load. Cache clearing prevents old
in-flight work from repopulating the cache, and published bitmaps are not recycled.

Generated palettes are cached by seed/style/family overrides rather than repeatedly
converted to JSON. Picker scheme previews are computed off the main thread once per seed.
Relative application time updates in a small lifecycle-aware leaf. Settings
setters publish directly to shared StateFlow after updating private preferences;
they do not depend on a weak SharedPreferences listener to repaint the UI.

Status, Monet and Settings are forms, not collections: each uses a scrollable
Column under the tab's SaveableStateProvider. Previously a single giant lazy item
owned their nested saveable state and discarded it during tab disposal. Device
tests reproduced both the draft loss and the relevant expansion-state boundary;
the revised containers retain them. Apps keeps its keyed lazy list. Per-page
scroll state and the existing MIUIX top/bottom chrome remain in place.

The MIUIX color dialog uses TextFieldState/InputTransformation for HEX input.
Picker movement changes local editor state; confirmation changes the saved draft;
Apply alone submits the runtime request. Slider changes preserve requested HCT
values instead of round-tripping them through gamut-mapped RGB. The dialog gives
scrollable content the remaining height after its buttons, including with the
keyboard open, and uses the overlay dismissal lifecycle before returning a result.
Exact role/background-family changes reuse tonal ramps and recolor existing icon
masks. Neither preview generation nor wallpaper/Settings/Binder access was added
to composition or to color-slider callbacks.

Optional compiler diagnostics: `-PcomposeCompilerReports=true`. For complete
reports after an incremental build, add `-Pkotlin.incremental=false`. Inspect
Release reports; debug timings are not used as performance evidence.

## Focused validation: 2026-10-30

Only `emulator-5580` / `KeiOS_HyperOS4_Phone` was used. Installed versionCodes
increased from 1793305279 to Debug 1793309703, Release 1793310425, and final
Release **1793311572**. Release assembly, R8 and required lint passed.

- Six selected JVM tests passed: three search/filter tests, two language tests,
  and the read-only refresh request test.
- Eight device tests passed for icon resources, adaptive geometry, bad-mask
  fallback, profile resolution, cache invalidation/eviction and cancellation.
- Four distinct UI cases passed: page responsibilities, languages, filter/top-bar
  refresh, and search retention. An initially ambiguous tab text matcher was
  narrowed to selectable tabs; only that case and the new retention case reran.
- Final Release manual checks covered all four pages, Status/Apps refresh,
  compact and four-icon layouts, and live appearance/preview preference changes.
  The original Release persisted settings without repainting; direct StateFlow
  publication fixed this, and the corrected Release was visually checked.
- Monet refresh produced a new receipt while preserving an unapplied Vibrant
  draft and the accepted Tonal Spot configuration. Its final Release receipt was
  1793311808197. The themed-icon switch and background setting stayed unchanged
  with the same wallpaper. Draft was restored to Tonal Spot without applying.
- The AVD scan found 45 launcher apps, four with night resources and 17 with
  monochrome resources (18 unique matches for the default support filter).
- API 102 Java reconciliation completed at every installation. Launcher identity
  stayed PID/start ticks `9692 / 3609`; system_server `8839 / 2743`; SystemUI
  `568 / 199972`. No native replacement was requested. Final logs contained no
  new crash for these processes or KeiHome during the final checks.

Final AVD preferences are System appearance, previews enabled and language
following the system; system night mode remains `yes`. Test AppOp 10021 was
restored to `ignore`. Home-wallpaper/Tonal Spot customization remains enabled.

Local evidence: `/tmp/keihome-ui-polish/`, including focused test logs, baseline
and Release compiler reports, deployment identities and final screenshots.
Selected screenshots and reports are also saved under
`/Users/voyager/.codex/visualizations/2026/10/30/keihome-ui-polish/`.
This is compiler/state/cache and focused visual evidence, not a measured FPS or
frame-time improvement. The earlier watchdog/SystemUI ANR observations documented
in `wallpaper-colors.md` remain unresolved; this UI work does not claim to fix them.

## Bottom navigation selection and spacing (2026-11-09)

A distant tab click moved the glass indicator to the destination, but
`MainScreen` continued supplying `pager.currentPage` as the selected tab.
Intermediate pages traversed by the MIUIX spring therefore retargeted the
indicator, producing a visible reversal before it reached the selected section.
The same intermediate page also controlled every page's bottom content padding,
including the larger icon-pack FAB reserve.

`MainTabNavigation` now holds a click destination for that scroll operation.
A newer click cancels its predecessor; a generation token prevents a cancelled
operation from releasing the newer selection. Once the scroll completes, or
a user gesture interrupts it, selection follows the actual pager position.
The existing MIUIX spring remains in use, with an exact final page settlement.
The direct Status-to-Monet route uses the same owner before opening its detail.
Clicking the already selected indicator still reaches the owner so a partially
scrolled page can settle; fully settled repeated clicks do no navigation work.
Tab changes clear input focus. Each page computes its own FAB/content reserve.

KeiMi's separation of selection from intermediate pager position informed the
approach; its pager animation implementation was not transplanted.

AVD verification uses one Compose integration test with five sequential
scenarios: destination selection checked on every animation frame, rapid reverse
clicks, repeated destination clicks, user-input interruption and a direct detail
route interrupting an older animation. The AVD blocks background test Activity
launches, so the isolated host is explicitly foregrounded; the normal app does
not need this workaround. Actual app recordings repeat the same distant/rapid click sequence before and after the change. This is state and visual acceptance, not an FPS or universal-device performance claim. Evidence, Release identity and core process continuity are recorded under `.artifacts/research/bottom-nav-jump-20261109/`.

## Baseline Profile & Startup Profile (2026-12-04)

- **Module & build integration**: added [`:baselineprofile`](../baselineprofile/build.gradle.kts) via [`KeiHomeBaselineProfilePlugin`](../build-logic/src/main/kotlin/os/kei/buildlogic/KeiHomeBaselineProfilePlugin.kt) and wired `androidx.baselineprofile` `1.5.0` (`dexLayoutOptimization = true`, `automaticGenerationDuringBuild = false`) in [`KeiHomeAndroidApplicationPlugin`](../build-logic/src/main/kotlin/os/kei/buildlogic/KeiHomeAndroidApplicationPlugin.kt) and [`app/build.gradle.kts`](../app/build.gradle.kts), with `benchmarkRelease` initialized from `release` (`initWith`).
- **AGP 9.5 + KMP fixes**: restored host unit-test components on `nonMinifiedRelease` / `benchmarkRelease` (`HostTestBuilder.UNIT_TEST_TYPE`, `b/572377862`), attached `TargetJvmEnvironment.ANDROID` + `KotlinPlatformType.androidJvm` to `:baselineprofile`'s `*TestedApks` configurations so KMP MIUIX dependencies resolve `-android` variants instead of `-desktop`/`-jvm`, and moved `ProfileInstallReceiver` removal into [`app/src/releaseHardening/AndroidManifest.xml`](../app/src/releaseHardening/AndroidManifest.xml) attached strictly when `variant.buildType == "release"` (because `androidx.baselineprofile` inherits `src/release/` into `nonMinifiedRelease`).
- **Physical-device collection (`pandora`)**: [`BaselineProfileGenerator`](../baselineprofile/src/main/kotlin/os/kei/hyper/home/baselineprofile/BaselineProfileGenerator.kt) validates settled `MainScreen` startup (waiting `3.5s` after resume so total process uptime exceeds HyperOS 4's `dalvik.vm.ps-min-first-save-ms=8000` before `SIGUSR1` flush) plus fail-fast read-only journeys across Status (`Runtime`/`Monet` sheet), Apps, Icon packs (`Available icon packs`), Home (`Dark mode settings`), and Settings (`About` → `Open-source notices`). [`scripts/generate-baseline-profile-device.py`](../scripts/generate-baseline-profile-device.py) locks the serial, installs release-signed `nonMinifiedRelease` in place, invokes `su -c timeout 290 am instrument`, merges `baseline + startup` HRF rules into `baseline-prof.txt` (enforcing `startup ⊆ baseline`), uninstalls the test harness, and restores the minified signed `:app:assembleRelease` APK in `finally`. `:baselineprofile:connected*AndroidTest` requires `-Pkeihome.allowUtpBaselineProfile=true` so AGP UTP cannot silently uninstall `os.kei.hyper.home` on live devices.
- **Collected output (2026-12-04 on `pandora`, Xiaomi 17 Pro `OS4.0.8.0.XBLCNXM`, Android 17 / API 37)**:
  - `app/src/release/generated/baselineProfiles/baseline-prof.txt`: `30,248` unique HRF rules (`108,538` raw; `5,655` `os.kei.hyper.home.*`, `4,328` `top.yukonga.miuix.kmp.*`).
  - `app/src/release/generated/baselineProfiles/startup-prof.txt`: `24,087` unique HRF rules (`48,240` raw; `4,355` `os.kei.hyper.home.*`, `2,879` `top.yukonga.miuix.kmp.*`), with `startup ⊆ baseline` (`0` missing keys, `0` missing `HSP` flags) verified.
  - Compiled release APK (`1.21.0+g1c67e7d.b1118.dirty`, `versionCode=121001118`): `assets/dexopt/baseline.prof` increased from `12,195` bytes (library defaults only) to `14,508` bytes (`baseline.profm` `1,092` bytes), with `ProfileInstallReceiver` and `<profileable>` verified absent from the merged `release` manifest and zero `androidx.benchmark` / `uiautomator` entries in `third-party-dependencies.tsv`.
  - Note: this documents profile coverage and compiled APK packaging only, not a before/after Macrobenchmark `StartupTimingMetric` / `FrameTimingMetric` comparison.

### 1.22.0 on pandora · 2026-12-10

The collection ran on a Xiaomi 17 Pro with API 37, `OS4.0.8.0.XBLCNXM` and
Home `801030338`. Both `startup` and `userJourneys` passed. The startup journey
ends on the status overview. The navigation journey opens Runtime, Apps, the
icon-pack library, the wallpaper, icon/badge and app launch pages in dark mode
settings, Release notes, and Open-source notices. It checks for a control on
each dark mode subpage before returning. Page navigation leaves the settings intact.

| Collected rules | Raw | Unique | KeiHome | MIUIX |
| --- | ---: | ---: | ---: | ---: |
| Baseline | 119,712 | 35,395 | 8,622 | 5,085 |
| Startup | 49,662 | 24,831 | 5,412 | 2,928 |

The collector verified that every startup rule and flag is present in the
baseline. The baseline includes `WallpaperDimmingSettingsCardKt`,
`LauncherIconDimmingSettingsCardKt`, `SplashAppearanceSettingsCardKt` and
`ReleaseNotesScreenKt`. Build and collection output is archived locally in
`.artifacts/research/release-1220/collection.log`.
