---
name: keihome-device-validation
description: Validate KeiHome on an authorized Android device. Use for in-place APK deployment, API 102 hot reload, Phone/Pad visual QA, or actual icon-pack and Monet application. Use focused repository checks directly for source-only work.
---

# KeiHome device validation

Confirm the authorized serial, form factor, installed builds, and scope; pass
the serial to every device command. Reuse a fixture or receipt only when its
identities match live inputs. For read-only status and log snapshots, use
[device-inspect.py](../../../scripts/device-inspect.py) with
`--serial SERIAL` before the subcommand.

Current managed validation fleet (always re-verify live via `device-inspect.py devices`):
- **Phone AVD (`hongkong`, `emulator-5584` / legacy `emulator-5580`)**: HyperOS 4.1 (`OS4.0.100.1`), Home `1675` (`versionCode=801031675`, upgraded from factory `1032`), `1120×2436 @ 480 dpi`, primary touchscreen `/dev/input/event1` (`virtio_input_multi_touch_1`, `0..32767`). For `OpenMiuiHome` hot-switch validation across same-`versionCode` builds (e.g. `1675-rc1` vs `1675-open-23.1`), verify `META-INF/version-control-info.textproto` VCS revision pills (`a37d8bf` vs `e27f89f`), clean `Stock -> rc1 -> open-23.1 -> Stock` round-trip restoration without downgrading to factory `1032`, and zero new tombstones.
- **Pad AVD (`yingtian`, `emulator-5582`)**: HyperOS 4.1 (`OS4.0.100.1`), Home `1032` (byte-identical unified APK), `2272×3408 @ 400 dpi`, `ro.build.characteristics=tablet`. Supports `--reload-native`; always verify tablet guards hide/skip Phone-only hooks and UI while keeping shared capabilities intact.
- **Physical Phone (`pandora`, Xiaomi 17 Pro)**: `OS4.0.10.0.XBLCNXM`, Home `1383` (`versionCode=801031383`), `1220×2656 @ 520 dpi`. Strictly preserve user layout, theme, palette, and preferences; note `device-inspect.py lspd-log` takes `--scan-lines` / `--pattern` (not `--tail`/`--lines`) and may exit non-zero under physical root-shell limits—fall back to `status`, `tombstones` (`delta == 0`), and bounded tag-filtered `adb -s SERIAL logcat -d -t N -s ...`.

For a multi-stage Codex task, pick one reported surface and one exact fixture
first. Name the observations that would pass or fail the requested device gate;
a before/after capture should match device, display size, build, and state. Do
not extend to another fixture or device just to turn a blocked gate green.

## Choose the checks

- **App UI.** Use the focused groups in [testing.md](../../../docs/testing.md).
  For shared layout changes, exercise the actual Phone and Pad windows. Check
  selection, scroll position, overlay coverage, and touch ownership when they
  are affected. Capture real UI at the reported state and use the relevant
  interaction fixtures from the [Pad guide](../../../docs/pad-adaptive-ui.md).
- **APK deployment and API 102.** For both managed HyperOS Phone and Pad AVDs, consult
  [the deployment script](../../../scripts/deploy-hyperos-avd.py) and its
  `--help` (use `--reload-native --rollback-on-failure` when iterating on native
  changes so a failed reload restores the prior whole APK via `adb install -r -d`
  without `setprop` or raw `.so` pushes). Pass the authorized serial explicitly
  and save `--evidence` with the task artifacts. Follow the readiness checks in
  [testing.md](../../../docs/testing.md). Record the installed APK identity,
  `tombstones.json` / `crash-delta.log` (or `device-inspect.py tombstones` on
  physical devices) proving zero new tombstones or fatal crashes, and
  `all-target-reloads.json` to report observed outcomes and coverage gaps. If
  packaged native bytes change, verify the native load separately using the
  [launcher matrix](../../../docs/launcher-native-matrix.md) and confirm
  expected capability bits on both Phone and Pad (`tablet` guard). Use minified
  Release APKs (`:app:assembleRelease`) for `deploy-hyperos-avd.py` strict
  Java-handoff verification—large (~115 MB) unminified Debug APKs can trigger
  LSPosed log-daemon burst drops across 9+ concurrent targets (visible as
  skipped hex log sequence suffixes even when all `Auto hot reload succeeded`
  receipts pass). When running `androidTest` instrumentation requiring Debug +
  test APKs, install them directly for the test run, pause briefly (`sleep 5`)
  before `am instrument` to avoid transient `timeout publishing content providers`
  bursts during concurrent LSPosed reloads, wake/dismiss keyguard (`KEYCODE_WAKEUP`
  + `wm dismiss-keyguard`) before Compose UI tests, uninstall
  `os.kei.hyper.home.test`, and restore the AVD to minified Release via
  `deploy-hyperos-avd.py`.
- **Multi-form-factor OEM APK fixture matrices (Phone / Pad / Fold).** Never
  install foreign-form-factor or historical OEM APKs (such as Fold or older Pad
  `Themes` builds) onto Phone/Pad devices. Stage them as read-only (`0444`)
  files under `/data/local/tmp/keihome-theme-profile-fixtures/` and verify via
  `ThemeImportProfileDeviceTest` (`themesApks` JSON array, up to 64 fixtures),
  cross-checking DexKit roles, `HostContract`, Manifest `exported`/`enabled`/
  `permission`/`launchMode`, and live `PackageManager.resolveActivity` on the
  installed host; delete `/data/local/tmp/keihome-theme-profile-fixtures/` and
  uninstall `os.kei.hyper.home.test` afterward.
- **Motion, gestures, and transitions.** Resting screenshots cannot reveal 1–2
  frame flashes (such as brief Dock `alpha=0.0` hiding during `GestureHolding`,
  double-Dock flicker, bottom scrim blips, or swipe velocity handoff). Capture
  bounded `adb -s SERIAL shell screenrecord --time-limit N` clips and inspect
  extracted frames or 4× slow-mo renders across every affected entry path
  (`Home -> Hold -> Recents`, `App -> Hold -> Recents`, `App -> Fast Flick -> Home`,
  horizontal bottom quick-switch) and across phased configurations (e.g., Phase
  A-only vs Phase A+B, plus live toggle OFF without restart). When `adb shell
  input swipe` cannot hold a finger down or model realistic swipe-and-hold
  gestures on `hongkong`, inject bounded multi-touch events directly on
  `/dev/input/event1` (`ABS_MT_POSITION_X/Y` + `BTN_TOUCH` + `SYN_REPORT`) with
  clean finger-up teardown.
- **Launcher cold boot.** For a framework candidate boot test, follow the
  [cold-boot acceptance procedure](../../../docs/testing.md#lsposed-cold-boot-on-the-native-hyperos-launcher).
  Collect stable foreground HOME, boot crash buffer, and native load evidence
  for the live launcher PID from the same boot.
- **Icon packs and Monet.** Follow the [rendering contracts](../../../docs/icon-rendering-contracts.md).
  For a reported import or visual issue, start with the exact source pack and
  reproduce through the normal UI. Verify the applied theme and visible
  artwork at the affected surface, including light/dark or palette transitions
  as applicable. For a release, use the full
  [icon-pack acceptance gate](../../../docs/release-iconpack-acceptance.md) and
  confirm the live device matches the selected workflow.
- **Performance.** Compare the same build type, scenario, device state, and
  workload before and after. Keep measured stages and cache states explicit.
  Use the Android profiler skill when a trace or allocation profile is needed.
  For physical-device LTPO 1 Hz / idle-rendering A/B checks on `pandora`:
  - Read `dumpsys SurfaceFlinger` `name[i]:... frN:<N>` deltas for
    `VRI-com.miui.home/com.miui.home.launcher.Launcher` (`V:0`) and
    `VRI-NavigationBar0`, alongside Qualcomm SDE hardware commit rate
    `/sys/class/drm/card0-sde-crtc-0/measured_fps` and the on-screen LTPO
    indicator (`1 Hz` vs `60 Hz`).
  - Avoid the **backgrounding confounder**: opening KeiHome to toggle a switch
    triggers `MamlSignals | globalPaused(bg)`, which pauses offscreen carousel
    cards like `天气预报` and does not re-resume them upon returning Home.
    Always prove cold-start idle fixes with **identical zero-backgrounding
    cold-start windows** (e.g. `am force-stop com.miui.home` → `am start HOME`
    → wait 10 s untouched → sample 4 s idle), verifying in `logcat` that the
    same offscreen MAML widgets mounted and resumed in both arms, and confirm
    visible wake when swiping to the offscreen widget page plus re-park on
    return Home.
  - On physical `pandora`, check whether `am force-stop com.miui.home` alone
    already maps the new APK inode in `/proc/<pid>/maps` and reports updated
    `capabilities` before ever touching `hyos_spawner` (and always verify
    `readlink /proc/<ppid>/exe == /system_ext/bin/hyos_spawner`, since its
    cmdline displays `usap64`).

## Preserve and verify state

Before a test temporarily changes theme, palette, appearance, custom selections,
or rotation, capture the relevant starting state. Restore and verify that state
after the test, including after failure. Retain the original reporter fixtures
and the APK, mapping, and receipts needed to identify the tested build.

For installation-only work, use the in-place update rules in
[AGENTS.md](../../../AGENTS.md#device-work); check candidate identity and
installation only. Do not substitute a different device, fixture, or acceptance
gate without approval. If a device gate is blocked, finish independent
authorized checks and report the device/build and missing evidence separately.
