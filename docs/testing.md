# Select checks by the change

## LSPosed cold boot on the native HyperOS launcher

Use `scripts/check-launcher-cold-boot.py` after rebooting into a candidate
framework with KeiHome scoped to the native launcher. Check the exact log or
production framework variant, a stable foreground HOME, the boot crash buffer,
and native load evidence for the live launcher PID. See the
[7949 incident and candidate acceptance procedure](launcher-boot-incident-20261125.md).

## HyperOS AVD readiness

After a managed recovery, unlock the device, enter the primary system desktop,
and wait for the relevant module runtimes to initialize before measuring startup,
running device tests, or accepting hot reload. Record the HOME activity and
same-boot initialization evidence. Neither `sys.boot_completed=1` nor a running
host establishes readiness. Do not delay production early-boot hooks to enforce
this testing prerequisite.

`scripts/hyperos_avd_health.py`, used by the deployment script, independently
requires the current user to be `RUNNING_UNLOCKED` and the keyguard to report
both `showing=false` and `inputRestricted=false`. Unavailable or ambiguous
evidence rejects deployment. This check is read-only; subsequent ordinary
deployments may keep KeiHome or a test screen foreground. Do not automatically
unlock a credential-protected device.

The deployment and standalone health CLIs use emulator-console capture by
default. The console writes into a fresh directory without spaces; admission
requires a complete PNG with valid chunk checksums, visible nonblank content,
and the expected Phone (1120x2436) or Pad (2272x3408) dimensions in either
orientation. This avoids repeatedly invoking a guest screenshot interface
that has timed out on the Phone AVD. `--capture-backend auto` explicitly tries guest
capture first and uses the same validated console path on capture failure.
The receipt records the requested and actual backend, including any failed
guest attempt. User, keyguard, process and SystemUI responsiveness checks remain
mandatory with either backend.

Both scripts default to Phone `emulator-5580`. For a Pad update, pass
`--serial emulator-5582` to `scripts/deploy-hyperos-avd.py`. The script verifies
the named AVD and records API 102 receipts for both devices. Native reload is
available on the supported Phone path. A matching OEM process reclaim is
shown alongside the failed reload receipt, including `umms_launch` when a
process exits before its reload start can be logged.

Focused regression:
`PYTHONDONTWRITEBYTECODE=1 python3 -m unittest discover -s scripts/tests -p test_avd_health.py -v`.

## Selecting a group

Routine UI work uses the smallest relevant group. A caption or glyph change
usually needs compilation and an actual screenshot of the affected page.
Layout or interaction changes add that component's device test. State,
persistence and formatting changes add the corresponding JVM group. Do not
repeat a passed check until another change affects what it covered.

`python3 scripts/checks.py` lists groups. A group alone previews its command;
`--run` executes it. Independent groups remain separate, so a timestamp edit
does not automatically run navigation, color editing or native tests.

| Change | Group / acceptance |
| --- | --- |
| FAB, centered action, disclosure, metadata pill | `ui-actions`; affected screen screenshot |
| Navbar, release/cancel gestures, top-bar rebound, themes or font geometry | `ui-navigation` |
| Glass/opaque dropdowns, preference selection, popup coordinates or Back | `ui-menus` |
| Search editing/cancellation, segmented view selectors, short help popups or Gaussian pipeline | `ui-os4-context` |
| OS4 Glass selector migration, unavailable choices and dialog buttons | `ui-os4-controls` |
| Disclosure layout, Glass press, preview tabs, sheets and Apple selection | `ui-glass-interactions` |
| Status cards and detail navigation | `ui-status` |
| Theme-effect controls | `ui-theme-effects` |
| Color editor, input validation, draft lifecycle | `ui-color-editor` |
| Pack preferences navigation and wizard shortcut | `ui-pack-settings` |
| Compact pack actions, preview alpha, published/current masks and invalidation | `ui-pack-previews` |
| About copy action and scrolling | `ui-about` |
| Settings search and preview preference placement | `ui-settings-search` |
| Cache pills, chart layout, reminder editor and resource navigation | `ui-cache` |
| App log warning, twenty-second export gate, cancellation and reopening | `ui-log-export` |
| Floating APK/archive import guides, cancellation and picker handoff | `ui-pack-file-import` |
| Status sheets, freshness, failure recovery and navigation handoff | `ui-status-sheets` |
| Pack counts, local-copy removal/cancellation and storage navigation | `ui-local-packs` |
| OS4 scope page, component versions, grant states and large text | `ui-scope` |
| OS4 guide, resume/replay, destination round trips and large text | `ui-onboarding` |
| First activation, boot identity, persistence and upgrade rules | `initial-activation` |
| Reboot reminder independent of guide completion | `ui-initial-activation` |
| Version-prefix upgrade decisions and skipped release history | `release-notes`, `release-notes-catalog`; `ui-release-notes` for navigation and large text |
| Fixed cache reminder, log/export accounting and protected resources | `cache-budget` |
| Hook key reuse and authenticated connection contracts | `hook-hot-paths` and the affected cache/host device tests |
| API102 entry/R8 boundaries | `analyzeReleaseR8Config` and paired real API102 handoffs |
| Desktop categories, scope viewer and wizard shortcut | `ui-desktop` |
| Experimental navigation color rules & Bilibili footer | `navigation-backdrop`; `navigation-backdrop-device` (conditional OEM UID fixture: [prerequisites](gesture-navigation-backdrop.md#experimental-native-rule-feature)); `ui-desktop` for compact/wide entry |
| Desktop capability and acknowledgement summaries | `desktop-state` |
| Dock/search materials, dock glass, performance toggles, persistence, leases and protocol | `desktop-materials` |
| Appearance preferences/recovery | `ui-settings` |
| Wallpaper dimming strengths, AOD states and SystemUI depth | `wallpaper-dimming` |
| Monet state machine, custom colors, palette JSON and masks | `monet` |
| Pack filters and Perfect resource/preview ordering | `list-menus` |
| Recommended mapping rules, update identity and UI generation | `recommended-mappings`; `ui-recommended-mappings` for switches, navigation and device exports |
| Preserved packages, Telegram channels and provenance | `icon-preservation`; `ui-preserved-icons` and `telegram-icons-device` for UI and device exports |
| [Adaptive edits and applied icon identity](single-icon-refresh.md) | `icon-publication` covers incremental archives, provenance and [return from keyguard](static-appearance-icons.md#returning-from-keyguard-on-home-1029). Supply the three archive fixtures for the full byte comparison. |
| Shared resolver precedence, viewport geometry and foreign classes | `icon-precedence` |
| Installed/imported pack previews, cache identity and Monet parity | `icon-preview-device` |
| Apple automatic matching, system presets and dual-activity selection | `apple-matching`; `apple-matching-device` for persisted history and cached retries |
| Archive receipts, bounded reuse and progressive catalog loading | `icon-pack-read`; `ui-pack-read` for Apple row loading and invalidation |
| Versioned pack guidance, retention ownership and cover routing | `pack-guidance-retention`; `ui-pack-guidance-retention` and `generated-pack-retention` on device |
| Date/time display | `pack-time`; pill test only if its layout changes |
| Perfect source/sync/history/health | `perfect-sync`; `ui-perfect` for resource-manager UI |
| Perfect static plates, live layered selectors and complete local admission | `perfect-night`; `perfect-night-device` for raster/alpha rendering and shared masked snapshots |
| Status-bar app-artwork role resolution and cached-view adoption | `statusbar-icons`; `statusbar-icons-device` for branch preservation, replay and retirement; real existing notifications still need visual acceptance |
| Native default launcher aliases using the same application artwork | `native-default-aliases`; `native-default-aliases-device` for package-manager identity and unchanged resource closures |
| Native PNG-named raster content, original MAML and local publication recovery | `native-artwork-import`; `native-artwork-import-device` for Android decoding, isolated import/export/admission and same-process retry |
| Perfect/ColorOS completion priority, source lifetime and choice restoration | `icon-completion`; `icon-completion-device` for archive and OS4 enable/disable flows |
| Scope requests and authorization state | `scope`; `ui-scope` for OS4 scope cards and grant states |
| Builtin schema 2 store, ColorOS profiles and fallback/monochrome geometry | `builtin-icon-store`; `builtin-icon-store-device` on device |
| ColorOS native dark policy, icon dimming and static appearance lifecycle | `coloros-dark` |
| Native icon config completion, generation flags and import boundaries | `icon-shape`; `icon-shape-device` for archive and raster checks |
| 4-mode `IconMaskMode`, custom mask XML, schema 33 policy and regeneration identity | `icon-mask` |
| Mask import, alpha edges, ColorOS fallback and source/export preservation | `icon-mask-device` |
| 4-mode mask child page, dynamic real comparison and custom mask import/restore | `ui-icon-mask`; affected preview screenshot |
| Startup pending state, status dashboard and upgrade advice | `startup-status`, `status-pack-shortcut`; `ui-startup-status`, `ui-status`, `ui-upgrade-restart`, `ui-miuix-migration` on device |
| Third-party notices and license categories | `notice-categories`; `ui-notices` on device |
| API 102 hot reload, generation retirement and Bilibili cold-start state | `hook-lifecycle`; normal deployment/handoff checks when runtime changes |
| SystemUI startup isolation and retry | `hook-initialization`; verify fresh feature-ready logs as well as normal API 102 handoff |
| AI HD icon eligibility, upscaler runtime and published pack enhancement | `ai-hd-icon` |
| Zero-fixture host C++ unit and negative resolver suites (ASan + UBSan) | `native-host` |
| Localization resources, ColorOS curations and Python build tooling | `i18n`, `release-notes-catalog`, `scripts-stdlib`, `coloros-tools` (requires Pillow); `ui-i18n` on device |
| Broad infrastructure/dependency changes or release gate | `release-jvm`, appropriate lint and affected device/native suites |

Examples:

```sh
python3 scripts/checks.py pack-time --run
python3 scripts/checks.py apple-matching --run
python3 scripts/checks.py apple-matching-device --serial emulator-5580 --run
python3 scripts/checks.py ui-actions --serial emulator-5580 --run
python3 scripts/checks.py ui-actions --method syncIssuePillsKeepTheLastSuccessAndDistinguishFirstUse --serial emulator-5580 --run
```

`perfect-sync` includes selective Git objects, resource-graph deletion, offline
readiness and last-good snapshot preservation. `ui-perfect` covers the resource
manager's batch selection, four-action downloaded-style dialogs, resource sizes,
overview generation switches, temporary transfer status, failure/cooldown cards
and connection-editor validation/persistence, without network or real source
deletion. `perfect-network` runs the smaller JVM group for endpoint/proxy policy,
metadata retention, directory bootstrap and coalesced resume/retry behavior.
Actual transport acceptance is opt-in:

```sh
adb -s emulator-5580 shell am instrument -w \
  -e class os.kei.hyper.home.iconpack.perfect.PerfectGitDeviceTest \
  -e perfectGitNetwork true \
  -e perfectGitFixture /data/local/tmp/keihome-perfect-git-fixture-20261111 \
  os.kei.hyper.home.test/androidx.test.runner.AndroidJUnitRunner
```

This transport fixture must be prepared explicitly; it is an owned small bare
repository with two revisions, selected/shared resources and an unrelated blob.
The test uses an isolated cache root, preserves the user's source data, and
deletes that temporary root on completion. See `docs/perfect-git-sync.md`.

Device groups operate on the APKs already installed on the explicit target.
They do not build, sign, install, clear data, uninstall, restart scopes or fetch
icon resources. Build main and AndroidTest together before deploying a changed
test, so their BuildConfig/API identities match:

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest --console=plain
```

Use the project's signing/deployment procedure. Retain the test package and
update it with `adb install -r` to preserve HyperOS associated-start
authorization. Check the runner's actual result: adb's exit code alone does
not establish instrumentation success; `checks.py` requires a nonempty
successful test summary.

Native changes use the individual `scripts/tests/*/README.md` suites for the
affected structural resolver and linked bridge, including the retained OEM
fixtures and rejection cases. Device acceptance and deliberate native
activation remain separate. UI edits do not require this matrix.

Full regression is a deliberate checkpoint for broad risk or release
preparation, not a prerequisite for each visual adjustment. Record which
source/artifact each result covers. Reuse valid evidence within a session;
do not rerun a full JVM suite merely to package an already checked change.

## Localization

`python3 scripts/checks.py i18n --run` audits locale resources with Python only.
`scripts-stdlib` also executes `scripts/i18n/test_check_resources.py` (or run
`python3 -m unittest discover -s scripts/i18n -p 'test_*.py'` directly when
changing the auditor). Neither command invokes Gradle or needs an emulator.

For shared input-field changes, build and install the matching diagnostic and
test APKs, then run `python3 scripts/checks.py ui-i18n --serial DEVICE --run`.
This checks English, Simplified Chinese and Japanese clear descriptions,
decorative search semantics, disabled input, text entry and IME callbacks.
Translation-only changes do not require unrelated native or full app suites.
