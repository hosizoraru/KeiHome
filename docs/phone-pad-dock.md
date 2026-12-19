# Pad-style Dock on Phone (Phase A)

## Scope and architecture

HyperOS 4 merged the Phone and Tablet launcher codebases (`8.01.03.*`). Phone builds ship the full Pad Dock widget tree (`HotseatLayerPad`, `HotseatWidgetPad`, `HotseatLayerGetxControllerPadNew`, `DockFunctionIconAdapter`), gated behind `DeviceConfig.isPad` and `DeviceConfig.isFold`.

Phase A enables the native Pad-style Dock **only on the Phone home screen** by routing the Dock subsystem onto HyperOS's Foldable inner-screen path (`isFold`-gated Pad Dock branch):

- Does **not** spoof `DeviceConfig.isPad` globally. Phone workspace grids, widgets, status bar, orientation, recents, and folders remain untouched.
- Does **not** inject an in-app Floating Dock overlay window (`type=2997`, `DockServiceRegistry.system`). That remains deferred to a future Phase B.
- On real Tablets (`ro.build.characteristics` contains the exact token `tablet`), native discovery skips the Phone Pad Dock bridge (`PAD_DOCK` capability stays `0`), and KeiHome hides the Phone-only `Dock style` switcher so the native tablet Dock remains untouched while keeping `Dock material` available.

## Native 14-site structural contract

All 14 hook sites in `libapp.so` resolve structurally from mapped AOT instructions (`app/src/main/cpp/pad_dock_profile.cpp`, `pad_dock_hooks.cpp`, `pad_dock_bridge.S`) with strict `count == 1` matching and zero version/hash/RVA tables:

1. `HotseatLayerGetxController.to` (`+0x84`) — select `HotseatLayerGetxControllerPadNew`
2. `_HotseatLayerPadState._computeShouldShow` (`+0xf4`) — allow visibility on home screen
3. `HotseatLayer._shouldShowHotseatNormal` (`+0xec`) — suppress stock Phone hotseat
4. `WorkspaceDataDispatcher.dispatchToHotseat` (`isFold` `tbnz`) — dispatch hotseat rows to Pad controller
5. `HotSeatsConstants2.isPadModeDisplay` (`+0x04`) — report Pad Dock display mode
6. `DeviceConfigExtension|isPadModeDisplay` (`+0x08`) — report Pad Dock display mode
7. `WidgetPositionUtil.isPadHotseatMode` (`+0x68`) — use Pad hotseat positioning
8. `ShortcutIconWidget._isLargeScreenDockItem` (`+0x80`) — apply large-screen Dock icon sizing
9. `HotSeatsConstants2.itemSpacing` (`+0x0c`) — reserved bit 3 (`8 dp` vs `16 dp`, see empirical note below)
10. `HotSeatsConstants2.recommendMaxCount` (`+0x24` / `+0x28`) — configurable `0..3` recent apps (`0` also hides divider)
11. `DockFunctionIconAdapter.shouldShowSearch` (`+0x08`) — optional left Search icon
12. `DockFunctionIconAdapter.shouldShowXiaoai` (`+0x08`) — optional left XiaoAi icon
13. `HomePageState._realBuild.<closure>` `mount_closing` (`isFold` `tbnz w1, #4, +0xa0`) — mount `_hotseatLayerSlot(closing = true)` for folder-closing z-order
14. `HomePageState._realBuild.<closure>` `mount_normal` (`isFold` `tbnz w1, #4, +0xa0`) — mount `_hotseatLayerSlot(closing = false)` on home screen

When `kh_pad_dock_boot_active == 0`, every trampoline replays the untouched original instruction and branch target verbatim.

## Boot-latched enable vs live options and IPC

- **Synchronous pre-Dart bootstrap**: Before `libapp.so` starts its Flutter isolate, `FetchPadDockBootstrapConfig()` queries `system_server` synchronously over the authenticated `IPackageManager` Binder transaction (`0x4b484e`, word 3 = `2u`, fail-closed to `0u`). Switching Pad-style Dock on or off latches at launcher boot so `HotseatLayerGetxController` never mixes Phone and Pad controller lifetimes inside one process.
- **One-tap launcher restart**: When the saved enable bit differs from `PAD_DOCK_ACTIVE` (or when `com.miui.home` predates an in-place module update), KeiHome displays an inline restart action powered by `LauncherRestartControl` (`os.kei.hyper.home.RESTART_LAUNCHER` authenticated ordered broadcast handled in `system_server` via `LauncherThemePoke.restart`) followed by bounded status settle polling.
- **Live sub-option updates (no restart)**: Policy command `19` (`kNativePadDockCommand`) updates `kh_pad_dock_options` atomically and bumps the Dock refresh revision while `launcherControl.requestLauncherUpdate()` triggers `_onActiveGridConfigChanged` -> `_HotseatWidgetPadState._applyDiffWithAnimation`. Changing **Recent apps (`0..3`)**, **Search icon**, **XiaoAi icon**, or **Dock material** applies immediately without restarting `com.miui.home`.
- **Wire bitfield (6 bits, validated `0..63`)**:
  - Bit 0: `enabled` (boot-latched; live state reported via capability `PAD_DOCK_ACTIVE = 1 << 23` alongside `PAD_DOCK = 1 << 22`)
  - Bits 1–2: `recentCount` (`0..3`, default `3`)
  - Bit 3: `compactSpacing` (default `true`, reserved for Phase B Floating Dock)
  - Bit 4: `showSearchIcon` (default `false`)
  - Bit 5: `showXiaoaiIcon` (default `false`)
- **RuntimeStatus schema 17**: Appends `launcherPadDockOptions` (`-1` when absent/unsupported) for exact live ACK verification alongside `PAD_DOCK` / `PAD_DOCK_ACTIVE`.

### Why `Icon spacing` is omitted from Phase A UI

Static callgraph analysis and live pixel-diff testing on `hongkong` (`Home 1032`) confirmed that `HotSeatsConstants2.itemSpacing` has only one caller in `libapp.so` (`HotseatLayerGetxControllerPadNew.calculateTotalContentWidth`, used by `DockServiceRegistry.system` for the in-app Floating Dock). Home-screen `HotseatWidgetPad` derives cell widths from `_HotseatWidgetPadState._defaultIconSize` and auto-scales cleanly to portrait width; toggling `8 dp` vs `16 dp` produced a 0-pixel diff (`bbox=None`) over the Dock region. The UI row is therefore omitted in Phase A while keeping bit 3 intact in the data/wire/native contract for Phase B.

## Verification receipts (2026-12-19)

Evidence directory: `.artifacts/research/pad-dock-phone-20261219/`.

- **Host & binary matrix**:
  - `app/src/test/cpp/pad_dock_profile_test.cpp`: passed on **22 / 22** archived Phone launcher APKs (`7722`..`1036`) with zero patch-site overlap and fail-closed mutation rejection; rejected `pad-5490` (`missing ShortcutIconWidget._isLargeScreenDockItem`).
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed all 14 stubs across `boot_active=0` inert replay and `boot_active=1` across all 64 option combinations.
  - `scripts/tests/test-monet-policy-server.sh` (ASan+UBSan), `scripts/checks.py i18n`, focused JVM unit tests (`PadDockPreferencesTest`, `DockGlassPreferencesTest`, `DesktopFeatureStatusTest`, `RuntimeStatusReportTest`, `NativeMonetClientTest`, `DesktopNavigationTest`), and `:app:assembleRelease` (`lintVitalRelease` + R8) passed.
- **Phone AVD (`hongkong`, `emulator-5584`, `OS4.0.100.1`, Home `1032`)**:
  - Candidate `123001484` -> `123001485` installed in place; API 102 hot reload succeeded (`8/8` observed targets on `123001485`, `failed=0`), `system_server` and `SystemUI` PIDs unchanged, zero tombstones/crashes.
  - Native load confirmed `Pad Dock bridge installed: boot_active=1 options=0xf`, `capabilities=0xfff3ff`.
  - Live visual & interaction checks verified: Soft Glass Plate with new Pad-aligned defaults (`PAD` corners + `15 dp`) and `DockGeometrySheet`; live Pad Dock with 4 pinned apps + divider + 3 recent apps; instant no-restart animation to `[XiaoAi, Search, 4 pinned]` with `recentCount=0` hiding divider; live taps launching Search overlay and Messages; live Light/Dark glass material switching; and clean one-tap `Restart` back to `System default` (`boot_active=0`, `capabilities=0x7ff3ff`).
- **Pad AVD (`yingtian`, `emulator-5582`, `OS4.0.100.1`, Home `1032`, `ro.build.characteristics=tablet`)**:
  - Updated `123001466 -> 123001485`; API 102 hot reload succeeded (`9/9` observed targets, `failed=0`).
  - Launcher native reload (`12844 -> 8376`) skipped Phone Pad Dock (`capabilities=0x3ff317`, zero `KeiHomeDock` hooks), kept `KeiHomeGlass` active (`sites=2`), zero tombstones/crashes.
  - KeiHome Dock page hid the Phone-only `Dock style` switcher, kept `Dock material` functional (`1 / 1` confirmed), and left the native tablet Dock untouched.
- **Physical Phone (`pandora`, Xiaomi 17 Pro, `OS4.0.10.0.XBLCNXM`, Home `1036`)**:
  - Updated in place `123001474 -> 123001485`; API 102 hot reload succeeded across `system_server` (`4031`), `SystemUI` (`6850`), `thememanager` (`25578`), and SecurityCenter with zero critical process restarts and zero tombstones/crashes.
  - Verified existing user settings (`Soft glass plate`, `Recents card · 18 dp`, `Dock material · Follow system`, active icon pack `完美图标补全计划 · HyperOS4.zip`) were preserved across update and rendered cleanly inside `DockGeometrySheet`.
  - One-tap `Restart` cleanly restarted `com.miui.home` (`9259 -> 26650`), installed the 14-site bridge on Home `1036` (`boot_active=1 options=0xf`, `capabilities=0xfff3ff`), and rendered live Pad Dock with 4 pinned themed icons + divider + 3 recent apps on the untouched Phone home screen.
  - Restored `pandora` via one-tap `Restart` (`26650 -> 28320`, `boot_active=0`, `capabilities=0x7ff3ff`) back to its exact starting Soft Glass Plate (`Recents card · 18 dp`) with layout, activation, theme, and palette preserved.
