# Pad-style Dock on Phone (Phase A)

## Scope and architecture

HyperOS 4 merged the Phone and Tablet launcher codebases (`8.01.03.*`). Phone builds ship the full Pad Dock widget tree (`HotseatLayerPad`, `HotseatWidgetPad`, `HotseatLayerGetxControllerPadNew`, `DockFunctionIconAdapter`), gated behind `DeviceConfig.isPad` and `DeviceConfig.isFold`.

Phase A enables the native Pad-style Dock **only on the Phone home screen** by routing the Dock subsystem onto HyperOS's Foldable inner-screen path (`isFold`-gated Pad Dock branch):

- Does **not** spoof `DeviceConfig.isPad` globally. Phone workspace grids, widgets, status bar, orientation, recents, and folders remain untouched.
- Does **not** inject an in-app Floating Dock overlay window (`type=2997`, `DockServiceRegistry.system`). That remains deferred to a future Phase B.
- On real Tablets (`ro.build.characteristics` contains the exact token `tablet`), native discovery skips the Phone Pad Dock bridge (`PAD_DOCK` capability stays `0`), and KeiHome hides the Phone-only `Dock style` switcher so the native tablet Dock remains untouched while keeping `Dock material` available.

## Native 23/24-site structural contract

All hook sites in `libapp.so` resolve structurally from mapped AOT instructions (`app/src/main/cpp/pad_dock_profile.cpp`, `pad_dock_hooks.cpp`, `pad_dock_bridge.S`) with strict `count == 1` matching (and `0..1` fail-closed for the `0308+`-only `_hitTestIconHot` site) and zero version/hash/RVA tables:

### Core home-screen mount & controller gates (14 sites)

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

### Interaction, Hero animation, context-menu, cancel-uninstall & concentric layout sites (9 mandatory + 1 optional)

15. `_IconGestureWrapperState._handleDown` (`tbnz w0, #4, skip`) — enables Pad Dock hit-test fallback for `container in {-101..-106}` so taps on scaled portrait Pad Dock icons are never dropped with `isIconHotClick=false` (workspace `container == -100` untouched)
16. `_IconGestureWrapperState._hitTestIconHot` (`tbnz w0, #4, skip`, optional `0..1` present on `0308`..`1036`, fail-closed if `> 1`) — matches the companion hot-area hit-test helper on `0308+` builds
17. `SfAnimIconPreloader._buildTag` (`tbnz w0, #4, +0x4c`) — generates `"Dock_"` Hero tag for Dock containers (`-101..-106`)
18. `AppLauncherHelper.startApp` (`ldur x<rt>, [x29, #-0x20]`, supporting both `x0` on `9209+` and `x4` on `7722..8607`) — feeds both container-gated `isDock` (`-101..-106`) and `isRecentDock` (`-102/-103`) checks so launch/return Hero animations pair cleanly with `Dock_<pkg>/<act>`
19. `AppLauncherHelper.startAppPreStartup` (`ldur x2, [x29, #simm9]`) — aligns pre-startup `isDock` and `isRecentDock` checks for Dock containers
20. `ShortcutMenuUtils.obtainCellWidth` (`tbz w0, #4, +0x1c`) — routes Dock containers (`-101..-106`) onto the Pad cell-width path
21. `ShortcutMenuUtils.obtainCellWidth` (`tbnz w1, #4, +0x38`) — selects `HotseatLayerGetxControllerPadNew`'s live scaled `cellWidth` instead of Fold/Phone widths for long-press menu alignment
22. `UninstallDialogGetxController.getDragSourceForCancelUninstall` (`tbnz w0, #4, +0x20`) — returns `HotseatLayerGetxControllerPadNew.to` when cancelling uninstall of a Dock icon
23. `HotseatLayoutCalculator.calculate` Site A (`ldur x0, [x29, #-0x8]`) — enforces live-configurable vertical padding floor (`bits 6..7`: `0 = 11 dp` standard default, `1 = 8 dp` compact, `2 = 14 dp` spacious, `3 = system`) while preserving HyperOS's automatic concentric corner calculation (`vPad + scaledIcon/60 * 16`)
24. `HotseatLayoutCalculator.calculate` Site B (`stur d6, [x29, #-0x28]`) — sets `bgPaddingHorizontal = max(cellSideGap, vPad - cellSideGap)` so total left/right outer glass margin (`cellSideGap + bgPaddingHorizontal`) equals `vPad` for symmetrical 4-sided concentric proportions

When `kh_pad_dock_boot_active == 0`, every trampoline replays the untouched original instruction and branch target verbatim.

## Boot-latched enable vs live options and IPC

- **Synchronous pre-Dart bootstrap**: Before `libapp.so` starts its Flutter isolate, `FetchPadDockBootstrapConfig()` queries `system_server` synchronously over the authenticated `IPackageManager` Binder transaction (`0x4b484e`, word 3 = `2u`, fail-closed to `0u`). Switching Pad-style Dock on or off latches at launcher boot so `HotseatLayerGetxController` never mixes Phone and Pad controller lifetimes inside one process.
- **One-tap launcher restart**: When the saved enable bit differs from `PAD_DOCK_ACTIVE` (or when `com.miui.home` predates an in-place module update), KeiHome displays an inline restart action powered by `LauncherRestartControl` (`os.kei.hyper.home.RESTART_LAUNCHER` authenticated ordered broadcast handled in `system_server` via `LauncherThemePoke.restart`) followed by bounded status settle polling.
- **Live sub-option updates (no restart)**: Policy command `19` (`kNativePadDockCommand`) updates `kh_pad_dock_options` atomically and bumps the Dock refresh revision while `launcherControl.requestLauncherUpdate()` triggers `_onActiveGridConfigChanged` -> `_HotseatWidgetPadState._applyDiffWithAnimation` / `_recomputeDockBgParams`. Changing **Recent apps (`0..3`)**, **Pill padding (`Compact 8 dp` / `Standard 11 dp` / `Spacious 14 dp` / `Follow system`)**, **Search icon**, **XiaoAi icon**, or **Dock material** applies immediately with spring animation and without restarting `com.miui.home`.
- **Wire bitfield (8 bits, validated `0..255`)**:
  - Bit 0: `enabled` (boot-latched; live state reported via capability `PAD_DOCK_ACTIVE = 1 << 23` alongside `PAD_DOCK = 1 << 22`)
  - Bits 1–2: `recentCount` (`0..3`, default `3`)
  - Bit 3: `compactSpacing` (default `true`, reserved for Phase B Floating Dock)
  - Bit 4: `showSearchIcon` (default `false`)
  - Bit 5: `showXiaoaiIcon` (default `false`)
  - Bits 6–7: `pillPadding` (`0 = Standard 11 dp` default for seamless upgrade of prior `0..63` configs, `1 = Compact 8 dp`, `2 = Spacious 14 dp`, `3 = Follow system`)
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

### Phase A polish receipts (`123001488`, 2026-12-19)

- **Host & binary matrix**:
  - `pad_dock_profile_test`: passed **22 / 22** Phone APKs (`sites=24` on `0308`..`1036`, `sites=23` on `7722`..`9263`, zero overlap, fail-closed mutation rejection on `handle_down`, `cell_width_pad`, `calc_height`); rejected `pad-5490`.
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed all 24 stubs across inert replay, both `startApp` (`x0`/`x4`) and `startAppPreStartup` (`-0x8`/`-0x18`) variants, exact IEEE-754 double math for `HotseatLayoutCalculator.calculate` across all 4 `pillPadding` modes, and all 256 option states.
  - `test-monet-policy-server.sh`, `scripts/checks.py --run i18n` (`0 error(s), 0 warning(s)`), 124 focused JVM tests, and `:app:assembleRelease` passed.
- **Phone AVD (`hongkong`, `emulator-5584`, Home `1032`)**:
  - Updated `123001485 -> 123001488` with `--reload-native --rollback-on-failure`: Java API 102 hot reload `9/9` succeeded (`failed=0`), native load PID `32697` advertised `capabilities=0xfff3ff`, zero tombstones/crashes.
  - **Interaction proof**: Tapping pinned `短信` (`com.android.mms`), pinned `相机`, and recent `设置` (`com.android.settings`) all launched immediately on first tap (previously dropped with `isIconHotClick=false`), and `HyperHeroFlightBiz` matched `route:/` and `route:/app` on `HyperHeroTag{tag: Dock_com.android.mms/com.android.mms.ui.MmsTabActivity, noSourceTag: false}`.
  - **Visual & live-switch proof**: Standard (`11 dp`) concentric capsule measured `Size(357.9, 62.8)` (vs stock `Size(350.1, 55.0)`); switching `底托留白` live to `宽大 (14 dp)` smoothly animated without restart to `Size(363.9, 68.8)` (`+6.0 dp` height and `+6.0 dp` width for exact 4-sided symmetry); long-press context menu aligned cleanly above Dock icons.
- **Pad AVD (`yingtian`, `emulator-5582`, Home `1032`)**:
  - Updated `123001485 -> 123001488` with `--reload-native`: Java API 102 hot reload `9/9` succeeded, native PID `28055` reported `capabilities=0x3ff317` (tablet guard intact, zero Phone Pad Dock hooks).
- **Physical Phone (`pandora`, Home `1036`)**:
  - Updated `123001485 -> 123001488` in place; native reload PID `15263` confirmed `Pad Dock bridge installed: sites=24 boot_active=0 options=0xe`, `capabilities=0x7ff3ff`, zero new tombstones (`64 -> 64`), with starting Soft Glass Plate, theme, and layout preserved.
