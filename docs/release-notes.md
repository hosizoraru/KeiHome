# In-app release notes

Settings has a dedicated OS4 release-history page and a searchable entry.
Each release has its own disclosure card. The installed release opens by
default; when its notes have not been authored, its card contains only a concise
placeholder. The page has no duplicate current-version or first-public-release pills. Other cards
remain collapsed until opened. Compact ISO dates sit to the right of each version,
with wrapping on narrow or large-text windows. Markdown is parsed with CommonMark
and rendered with native MIUIX text, lists and theme colors (including
calibrated `0.90em` inline monospace spans, tabular numerals on version/date/index
badges, single-AST plain-text previews for collapsed rows, progressive detail
disclosure with expand/collapse-all controls, and a `720 dp` outer column cap so
long-form body prose stays near the `600–640 dp` reading measure on tablets and
foldables). Independent release-card, intro, and change-item disclosure state
survive saved-state restoration and All/Unread tab switching. For `1.25.0`, the
expanded card opens with a decoupled 4-slide pure Compose/Canvas highlights
showcase (`HorizontalPager` for the fixed-height visual stage with boundary
horizontal drag absorption so it never conflicts with `NavDisplay` swipe-back,
plus shared caption, tappable dots, and Settings-only "Try it" deep links that
remain hidden during the `ReleaseNotesUpgradeRoute` upgrade flow so users finish
the native-restart reminder first).

Dates are derived from each release tag's **target commit committer timestamp**,
preserving the recorded offset. They are unrelated to annotated-tag creation
times or APK build dates. The current version can show its authored notes
before tagging, with the date omitted. Runtime uses the bundled catalog without Git,
network requests, APK inspection or native hooks.

## Startup

- First installation enters the existing usage guide. It does not automatically
  open release notes after finishing or leaving that guide.
- An upgrade compares the saved version prefix with the installed prefix,
  for example `1.6.0` and `1.7.0`.
- Changing only a Git suffix or build number within `1.7.0` does not open notes.
  Adding text within the same prefix also does not override this rule.
- A changed prefix opens notes once even when that release's text is pending.
  Back, predictive back and Continue acknowledge the presentation.
- Pending presentation persists if the process dies before acknowledgment.
  Navigation restoration removes an obsolete acknowledged upgrade route.
- Skipped release notes remain separate. Cards newer than the installed prefix
  are excluded; newly encountered recorded versions have an unread pill.
- The manual Settings entry remains available independently of startup.

`ReleaseNote.expandOnUpgrade` controls the cards initially expanded during the
one-time upgrade presentation. For 1.11.0, both 1.11.0 and 1.10.0 expand by default: 1.10.0 was not publicly released, so the public upgrade path is 1.9.0 to 1.11.0.
For 1.10.0 only the new 1.10.0 details expanded by default.
For 1.9.0 this includes 1.9.0, 1.8.0, 1.7.0 and 1.6.0; older
unread versions remain available without being forced open. Manual Settings
entry always defaults to the current release only. The selection is authored
before release and does not change the prefix-based automatic presentation rule.

The scrolling viewport extends behind the toolbar, with the scaffold's top
inset applied inside the scrollable content. This lets the shared MIUIX chrome
render the selected progressive or Gaussian material; OFF retains an opaque
toolbar. Large text and the floating Continue action retain their own clearance.

The single MMKV snapshot stores the observed prefix, acknowledged release,
pending target prefix and pending recorded versions. No build numbers are used
to decide presentation. On first migration from a build without this snapshot,
a completed guide plus an actually updated installation bootstraps the one-time
upgrade presentation. A fresh installation or restored backup on a fresh
installation primes the history without opening notes. This bootstrap does not
invent an unknown previously installed prefix.

## Restart advice after upgrade notes

After the upgrade notes are acknowledged and the app returns to its main page,
show restart advice once for the installed version. This is a general
per-version upgrade policy, not a condition hardcoded to 1.11.0. The advice
must follow the release notes rather than cover them. Its confirmation button
becomes available after a five-second wait.

Confirming dismisses the reminder; it does not stop System Launcher, initiate a
reboot, or count as proof of a completed restart. API 102 automatic hot reload
updates only the Java part and cannot replace native `.so` libraries already
mapped into System Launcher (`com.miui.home`). Starting with `1.18.0`, the
reminder guides users to force-stop and reopen System Launcher once (with a
direct shortcut to Launcher app info) and fall back to rebooting the device only
if the new native build still does not load. Releases with native library
updates (including `1.11.0`, `1.13.0`, `1.14.0`, `1.18.0`, `1.19.0`, `1.20.0`,
`1.21.0`, `1.22.0`, `1.23.0`, `1.24.0`, `1.25.0`, and `1.25.1`) enable `recommendSystemRestart = true`.
First activation independently requires a full system restart after module
enablement and scope authorization, followed by unlocking to the home screen.
Finishing or skipping the guide and confirming version advice cannot satisfy
that requirement. Neither flow requires clearing app data.

The catalog, persistence policy, reminder resources, UI and behavioral tests
belong to the corresponding implementation. Documentation and resource checks
alone do not establish that reminder timing or once-per-version behavior has
passed runtime acceptance.

## Content

The catalog begins with 1.4.0. Chinese 1.4.0 and 1.5.0 notes use the user's
public text; English and Japanese are translations. 1.6.0 describes the final
changes from `v1.5.0` to `v1.6.0`. See
[content provenance](release-notes-history.md) and the standalone
[1.6.0 notes](releases/1.6.0.md). [1.7.0](releases/1.7.0.md) describes
`v1.6.0..v1.7.0`; [1.8.0](releases/1.8.0.md) describes `v1.7.0..v1.8.0`;
[1.9.0](releases/1.9.0.md) describes the confirmed public 1.9.0 build.
[1.10.0](releases/1.10.0.md) records the subsequent OS4, performance, icon,
activation and startup work with matching English, Chinese and Japanese content.
[1.11.0](releases/1.11.0.md) records Launcher 9258 structural and dependency-graph
resolution, Selection/Monet/Dock/ImageRecovery adaptation, the native-update
restart requirement and general once-per-version restart advice. Ten version
fixtures passed the documented compatibility checks; this is not a guarantee
for every unknown launcher version. Existing published entries remain verbatim,
including MIUIX refinements already described in 1.10.0.
[1.12.0](releases/1.12.0.md) covers per-app icons, the Monet editor, and
icon-pack storage. [1.13.0](releases/1.13.0.md) covers the 0308 and 9261
launcher updates, large icon packs, Recents and launch icons, the soft glass
gesture handle, Bilibili home artwork, and Phone/Pad Glass refinements.
[1.14.0](releases/1.14.0.md) compares the release with the public 1.13.0
beta (`g89c8421.b0647.override`) and covers Dock spacing, icon preparation
and application, and the reorganized pack and Monet tabs.
[1.15.0](releases/1.15.0.md) covers appearance-based wallpaper presets,
separate dimming strengths, app appearance and palette, Glass controls,
icon pack improvements, notification and launch icon fixes, and less repeated
work during launcher icon refreshes. Perfect Icons uses the original static
artwork for weather icons that query an external provider during animation.
The 1.7.0 placeholder is now replaced with authored notes. Subsequent releases
(`1.16.0` through `1.21.0`) record layered custom icons, dark-mode unification,
MIUIX Glass adoption, native wallpaper self-healing, the rewritten icon pack
pipeline, real-time dark-mode desktop icon dimming, ColorOS ART+ Extra Icons,
Home screen performance optimizations with diagnostics, and OS4 Glass rewrites
across the Icon Packs status card, Release Notes, Onboarding Guide, Open-source
Notices, and Contributors screens. Chinese, English and Japanese use matching
version entries and feature groupings.

The 1.25.1 entry covers the runtime status query architecture overhaul
(immediate `CORE` readiness decoupled from background theme/snapshot enrichment
on the existing retired `ImportWatch` worker with zero new threads and
`Deflater.NO_COMPRESSION`, unified single-flight `RuntimeProbeCoordinator`,
independent atomic `DesktopAppearance` slot routed to `LauncherControlMonitor`,
strict `NO_SERVER_RECEIPT` binder-refresh scoping, `3 → 15 s` exponential retry
backoff, 12 localized actionable diagnostics, generation-scoped `60 s` sticky
broker fault retention, compact Runtime-sheet stage timings, and correlated App
log summaries), `system_server` launcher-callback coalescing and slow
`ThemeManager` cold-start guards, and native policy peer authentication before
mode setup with Linux `4.14–4.17` `socketpair` `SO_PEERSEC` port-ROM
compatibility (retaining strict fail-closed enforcement on kernels below `4.14`
and `4.18+`).

The 1.25.0 entry covers `OpenMiuiHome` rebootless dual-slot hot switching and
engine-aware desktop controls (with automatic Dark Monet protection, targeted
`THEME_CHANGED` refreshes, staged progress UI, `8.01.03.1675` `rc1`/`open-23.1`
VCS revision extraction from `META-INF/version-control-info.textproto` to
distinguish same-`versionCode` hot updates and report `Source revision`,
privileged settings permission guards, and active-system-launcher fallback
fixes), Semantic Dark v2 icon adaptation with live preview plus the unified
page-hoisted Light & Dark Icon sheet across all icon pack surfaces/search
(atomic dimming preferences, honest scope/conflict notices, and Perfect options
normalization) alongside native `512`-entry Monet veto cap removal and
custom-pack uncovered monochrome vector wrapping, Pad-style Dock upgrades
(`0–10` recent apps on Phones and Tablets, empty-recent spacing fallback,
phone-only portrait/landscape Floating Dock trigger-zone subpage via `B14`/`B15`
native gating, `B16–B19` hidden Floating Dock idle guard, compacted Dock
subpages/spacing sheet, HotseatLayer folder-clipping fix, and full dark-mode
icon dimming across right-side Dock recent and split-pair/asset icons via
`_activeTags`), offscreen MAML ticker idle park & wake guard restoring
`LTPO 1 Hz` idle refresh (with unpainted dirty `RepaintBoundary` hardening and
diagnostics), HyperOS System Launcher `1675`, `OS4.0.100.4` built-in Home
`1052`, and `0344` adaptation, theoretical POCO Launcher
(`com.mi.android.globallauncher`, `0330`–`0346` and `1383`) adaptation with
dual-launcher and cross-region sideloaded CN Launcher handling, Phone Themes
`11.6.7.1`, Fold Themes (`80.8.4.0–81.0.3.0`), Pad Themes
(`91.0.7.0-HD–91.3.2.0-HD`), Global Themes (`3.4.x`), and Pad SecurityCenter
`14.2.2.pad` adaptation, AI HD icon (Taiyi) deoptimize & stale worker fixes,
Soft glass gesture handle async `xposed.log` mirroring and third-party
coexistence guidance, v2 connection-scoped native policy leases, SystemUI and
`system_server` runtime overhead reduction with page-batched CAS GOT patching,
MIUIX `beb68883` snapshot migration (HWUI 64 px offscreen squircle bounds &
auto-invalidation fix, Adreno 830 Vulkan `#563` glass blend split, Android spatial
backdrop filter caching, symbol normalization) with aligned press-feedback
clipping, dialog/sheet button truncation fixes (`Os4DialogButton` margin
calibration, `TextMeasurer` single-line auto-stacking, and `Os4DialogActionGrid`),
the magazine-style Markdown release notes overhaul, and verified dependency
alignment.

The 1.24.0 entry covers full HyperOS System Launcher 1383 (plus HyperOS 4.1 Home
1032 Phone/Pad), Themes 11.6.7.0, and SecurityCenter 14.2.2 support, dual-path
`_SnappedRawImage` Monet image recovery, drawer and split-pair Monet coverage,
the four-subpage Desktop Appearance hub (`Search bar`, `Labels and text`,
`Icons and folders`, `App drawer`), 1×1 folder preview scaling, App drawer live
blur unlock and radius control, custom Search Capsule tap actions (`eventfd` →
Binder IPC), MAML dynamic-icon HD resolution (`1383+`), Phone Pad-style Dock (bottom margin offset, Pair-in-Dock,
optional Phase B in-app Floating Dock, and cold-boot broker recovery),
live-switchable Phone Pad-style Recents (continuous Dock visibility, restored
memory info, landscape adaptation, and `TopTaskGuard` gesture recovery), HyperOS
AI HD icons (Taiyi) system unlock and Stage 3.5 third-party pack upscaling,
automatic dark/light mode SystemUI notification and status-bar icon refresh
fixes, in-app GitHub Latest update checks and responsive in-app launcher restart
sync, gesture navigation-bar lift restoration (NBI), rewritten icon-pack update
assessment with automatic superseded pack pruning in Themes, native batch
patching / `/proc/self/maps` free-gap near-mmap allocation / DexKit 2.3.1 /
Xposed / UI performance & ANR hardening, MIUIX snapshot `35646348`
(`androidx.activity` `1.13.1`), and consolidated native/Python/JVM/`androidTest`
suites with unified CI verification (`native-host` ASan+UBSan,
`release-notes-catalog`, and failure report artifacts). See the
[Home 1383 compatibility record](launcher-1383-compatibility.md).

The 1.23.0 entry covers Home 1029 and 1036 (plus 0339/0343), six appearance
controls, per-app adaptive icon editing with incremental rebuilds and live
single-icon reload, grouped Home screen performance subpages, offscreen work,
native cold-start `w2` entry-index acceleration and `XposedReflectionCache` /
verified `deoptimize` hardening, icon pack and lock-screen rebuild fixes,
notification refresh, HyperOS 4 multi-statusbar `displayId` and Recents
software-capture coexistence (`MiuiBackGestureHook`) alongside Bilibili
transparent sheets and BBZQ coexistence, the standalone Environment & versions
screen with native Launcher Rust SDK inspection, post-update API 102 stale
binder recovery and hot-reload hardening, edge-to-edge gesture bar immersion
plus off-blur top-bar surface fixes, sheet and Icon Packs hero-card polish, the
MIUIX `301cdfcc` snapshot upgrade with live Monet theme previews, refreshed
device-collected Baseline / Startup Profiles, Gradle 9.9.4, and published
`libxposed` / contributor skill docs (including `android-arm64-native-hook`).
See the [Pandora 1029 candidate checks](launcher-1029-release.md),
[Home 1036 compatibility record](launcher-1036-compatibility.md), and
[MiuiBackGestureHook coexistence record](miui-back-gesture-hook-coexistence.md).

The 1.22.0 entry covers changes since `v1.21.0`, including Home 0338, folder
glass, dark-mode names and badges, icon storage and masks, import recovery,
and light/dark wallpaper presets. See the [content provenance](release-notes-history.md#1220).

See the [public build ledger](released-versions.md) for exact shipped APK
identities and feedback baselines. Unspecified "1.9.0" feedback means
`1.9.0+g70ea216.b0394` (`109000394`, source `70ea216`); explicit full versions
override that default. The local `v1.9.0` tag points to an older preparation
commit and remains the catalog date anchor. Published 1.9.0 notes stay scoped
to the public build, excluding pending features from later development.

When preparing the next version, add localized content and the desired upgrade
expansion list. When tagging that version, add the exact tag and its target
committer timestamp. The catalog stores
the tag rather than redundantly embedding its own commit hash: a release commit
cannot contain its own final hash. The focused checker resolves each tag and
checks its target timestamp. Set the release commit timestamp to the recorded
value and tag that complete commit, so the tag includes its own notes and the
signed APK is built from that same clean source. Creating a local tag does not
publish a remote release.

## Focused checks

```sh
python3 scripts/tests/release-notes/check_catalog.py
python3 scripts/checks.py release-notes --run
python3 scripts/checks.py ui-release-notes --serial emulator-5580 --run
```

The device group assumes a matching signed app/test pair has already been
installed. It uses isolated preference stores, exercises navigation and
restoration, and verifies large text against the measured Continue action.
