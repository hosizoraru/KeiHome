# Pad-style Dock on Phone (Phase A & Phase B)

## Scope and architecture

HyperOS 4 merged the Phone and Tablet launcher codebases (`8.01.03.*`). Phone builds ship the full Pad Dock widget tree (`HotseatLayerPad`, `HotseatWidgetPad`, `HotseatLayerGetxControllerPadNew`, `DockFunctionIconAdapter`) as well as the in-app Floating Dock overlay window (`GlobalHotseatWindowManager`, `type=2997`, `DockWindowAddon`, `DockStateManager`), gated behind `DeviceConfig.isPad` and `DeviceConfig.isFold`.

- **Phase A (home-screen Pad-style Dock)** enables the native Pad-style Dock on the Phone home screen by routing the Dock subsystem onto HyperOS's Foldable inner-screen path (`isFold`-gated Pad Dock branch):
  - Does **not** spoof `DeviceConfig.isPad` globally. Phone workspace grids, widgets, status bar, orientation, recents, and folders remain untouched.
  - On real Tablets (`ro.build.characteristics` contains the exact token `tablet`), native discovery still skips all Phone-only Phase A/B spoofing hooks (`PAD_DOCK_ACTIVE`, `PAD_DOCK_FLOATING`, `PAD_DOCK_FLOATING_ACTIVE`, `PAD_RECENTS`, `DOCK` all remain `0`), and instead installs only the 2-site recent-apps override (`HotSeatsConstants2.recommendMaxCount` + optional `HotSeatsRecentsProvider._checkIfTasksChanged`) advertising `PAD_DOCK (1 << 22)`. KeiHome keeps Phone-only controls hidden on tablets while exposing `Recent apps` (`0..10`, stock default `3` passing through untouched) alongside `Dock material`.
- **Phase B (opt-in in-app Floating Dock)** adds an independently fail-closed 10..12-site bridge (`PAD_DOCK_FLOATING = 1 << 24`, `PAD_DOCK_FLOATING_ACTIVE = 1 << 25`) gated by boot-latched bit 8 (`floatingDock`, default `false`). Phone ROM `system_server` (`DisplayContentStubImpl$MutableDisplayContentImpl.updateDockWindiw` and `WindowManagerServiceImpl.updateDockHierarchy`) natively supports `type=2997` (`0xbb5`) Floating Dock windows and hierarchy reparenting with zero `IS_TABLET` checks, so no `system_server` WMS patch is required.

## Native 31–33-site structural contract

All hook sites in `libapp.so` resolve structurally from mapped AOT instructions (`app/src/main/cpp/pad_dock_profile.cpp`, `pad_dock_hooks.cpp`, `pad_dock_bridge.S`) with strict `count == 1` matching (and `0..1` fail-closed for the `0308+`-only `_hitTestIconHot` and `8593+`-only `_checkIfTasksChanged` sites) and zero version/hash/RVA tables:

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
10. `HotSeatsConstants2.recommendMaxCount` (`+0x24` / `+0x28`) — configurable `0..10` recent apps (`0` also hides divider; on real tablets `3` passes through the stock branch to preserve portrait QSB behavior), paired with optional `HotSeatsRecentsProvider._checkIfTasksChanged` (`+0x6c`, present on `8593..1383`, XORing `(recentCount ^ 3) << 26` into the 29-bit `Object.hashAll` Smi hash so live `3 <-> 0..10` changes invalidate immediately without allocating a Mint or altering the default `3` hash)
11. `DockFunctionIconAdapter.shouldShowSearch` (`+0x08`) — optional left Search icon
12. `DockFunctionIconAdapter.shouldShowXiaoai` (`+0x08`) — optional left XiaoAi icon
13. `HomePageState._realBuild.<closure>` `mount_closing` (`isFold` `tbnz w1, #4, +0xa0`) — mount `_hotseatLayerSlot(closing = true)` for folder-closing z-order
14. `HomePageState._realBuild.<closure>` `mount_normal` (`isPad` Slot 3 `tbnz w1, #4, +0x6c`, above `LauncherBlurLayer` and below `FolderClingLayer`) — mounts `_hotseatLayerSlot(closing = false)` on home screen so Pad Dock renders crisp and unblurred at the bottom of Pad Recents while keeping open folders cleanly above the Dock

### Interaction, anti-mistouch, overlay continuity, Hero animation, context-menu, cancel-uninstall & concentric layout sites (17 mandatory + 1 optional)

15. `_IconGestureWrapperState._handleDown` (`tbnz w0, #4, skip`) — enables Pad Dock hit-test fallback for `container in {-101..-106}` so taps on scaled portrait Pad Dock icons are never dropped with `isIconHotClick=false` (workspace `container == -100` untouched)
16. `_IconGestureWrapperState._hitTestIconHot` (`tbnz w0, #4, skip`, optional `0..1` present on `0308`..`1036`, fail-closed if `> 1`) — matches the companion hot-area hit-test helper on `0308+` builds
17. `SfAnimIconPreloader._buildTag` (`tbnz w0, #4, +0x4c`) — generates `"Dock_"` Hero tag for Dock containers (`-101..-106`)
18. `AppLauncherHelper.startApp` (`ldur x<rt>, [x29, #-0x20]`, supporting both `x0` on `9209+` and `x4` on `7722..8607`) — feeds both container-gated `isDock` (`-101..-106`) and `isRecentDock` (`-102/-103`) checks so launch/return Hero animations pair cleanly with `Dock_<pkg>/<act>`
19. `AppLauncherHelper.startAppPreStartup` (`ldur x2, [x29, #simm9]`) — aligns pre-startup `isDock` and `isRecentDock` checks for Dock containers
20. `ShortcutMenuUtils.obtainCellWidth` (`tbz w0, #4, +0x1c`) — routes Dock containers (`-101..-106`) onto the Pad cell-width path
21. `ShortcutMenuUtils.obtainCellWidth` (`tbnz w1, #4, +0x38`) — selects `HotseatLayerGetxControllerPadNew`'s live scaled `cellWidth` instead of Fold/Phone widths for long-press menu alignment
22. `UninstallDialogGetxController.getDragSourceForCancelUninstall` (`tbnz w0, #4, +0x20`) — returns `HotseatLayerGetxControllerPadNew.to` when cancelling uninstall of a Dock icon
23. `HotseatLayoutCalculator.calculate` Site A (`ldur x0, [x29, #-0x8]`) — enforces live-configurable vertical padding floor (`bits 6..7`: `0 = 11 dp` standard default, `1 = 8 dp` compact, `2 = 14 dp` spacious, `3 = system`) and clamps `scaledIcon <= iconSize` when bit 14 (`emptyRecentFallback`) is enabled while preserving HyperOS's automatic concentric corner calculation (`vPad + scaledIcon/60 * 16`)
24. `HotseatLayoutCalculator.calculate` Site B (`stur d6, [x29, #-0x28]`) — sets `bgPaddingHorizontal = max(cellSideGap, vPad - cellSideGap)` for symmetrical 4-sided concentric proportions, and `max(0, vPad - cellSideGap)` across all padding presets whenever bit 14 widens `scaledCellW > defaultIconSize.width` so total capsule width stays strictly inside `targetBudget`
25. `_IconGestureWrapperState._handlePanDown` (`tbnz w1, #4, +0x88`) — container-gated (`-101..-106`) companion to `_handleDown` and `_hitTestIconHot`, tracking pan-down hits on Pad Dock icons so upward swipes starting on a Dock icon do not misfire app taps
26. `_LauncherOverlayWidgetState._getHotseatLayer` Site 1 (`tbnz w1, #4, +0x0c`) — reports `HotseatType.pad` during launcher overlay builds
27. `_LauncherOverlayWidgetState._getHotseatLayer` Site 2 (`tbz w0, #4, +0x130`) — appends `SizedBox.shrink()` instead of instantiating a duplicate Phone `HotseatLayer` overlay copy during Home/Overlay/Recents transitions
28. `GridController.hotSeatsMarginBottom` (`margin_bottom`) — applies live-configurable bottom margin offset (`bits 9..11`: `-8..+20 dp`, clamped `>= 0.0`)
29. `AppLauncherHelper._isPairIconInDock` (`pair_in_dock`) — routes split-pair Dock launch checks onto the Pad hotseat path
30. `HotseatLayoutCalculator.calculate` `+0x08c` (`calc_pre`, `ldur d0, [x0, #7]`) — when bit 14 (`emptyRecentFallback`) is on, `totalOffset == 0.0` (no divider / 0 recent & relay items), `qsb == 0.0`, and `2 <= n <= 16`, packs `(uint32 n << 32 | float32(maxWidth - 4.0))` into the unboxed scratch slot `[x29, #-0x40]` (inert path never touches caller stack)
31. `HotseatLayoutCalculator.calculate` `+0x0e8` (`calc_widen`, `ldur w1, [x0, #0x6b]`, with `HotSeatsConstants2.cellWidth` structurally verified at `GridConfig + 0x2b`) — widens `scaledCellW` toward Phone `GridConfig.cellWidth` (`dockCellWidth`) when `scale == 1.0`, bounded strictly by `min(dockCellWidth, targetBudget / n, (targetBudget - iconSize - 2 * vPad_est) / (n - 1))` so `W_bg <= targetBudget < maxWidth < screenWidth` across narrow screens and all `pillPadding` modes (also applies consistently to in-app Floating Dock since `_DockLightContentState` reuses `HotseatWidgetPad`)
32. `HotSeatsConstants2.calcScaledIconSize` `+0xc4` (`calc_scaled_icon`, `mov v0.16b, v2.16b`) — clamps returned icon size `<= iconSize` when bit 14 is on so widened cells never upscale icon artwork, folders, or drag previews

When `kh_pad_dock_boot_active == 0`, every Phase A trampoline replays the untouched original instruction and branch target verbatim.

### Phase B in-app Floating Dock & gesture anti-mistouch contract (10 mandatory + 2 optional sites, independently fail-closed)

Phase B resolves independently inside `ResolvePadDock` (`PadDockSites::floating`). Any missing or ambiguous Phase B site fail-closes `PAD_DOCK_FLOATING` to `0` without affecting Phase A. Site 1 (`b1_addon_init`) is gated by `kh_pad_dock_boot_active` so `DockStateManager` also initializes for Phase A-only Pad Dock (driving Dock show/hide transactions in Recents), while Sites 2–12 (`createHotseatWindow`, floating-window gestures, anti-mistouch guards, and velocity tracking) stay strictly gated by boot-latched `kh_pad_dock_floating_boot_active` (set to `1` only when both `bit 0` `enabled` and `bit 8` `floatingDock` are enabled at pre-Dart Binder bootstrap) and replay original instructions verbatim when `0`:

1. `DockWindowAddon._waitForInitializationAndCreateWindow` (`tbz w1, #4, proceed`) — allows launcher startup to initialize `DockStateManager`, relay/activity listeners, and invoke `createHotseatWindow()` on Phone (anchored via callgraph from `_buildDockLayout` `type=0xbb5`/`gravity=0x51`/`flags=0x1050328`)
2. `GlobalHotseatWindowManager.createHotseatWindow` (`tbz w1, #4, +0x20`) — creates the `type=2997` `"Floating Dock"` light overlay window while preserving `isFloatingDockDisabled()` low-RAM guards
3. `GestureTouchEventTracker.getSafeAreaHeight` (`tbnz w0, #4, +0x50` after `isInFoldDeviceLargeScreenMode`) — falls through to `GlobalHotseatWindowManager.isDockGestureEnabled()` to select the Pad/Dock bottom safe-area height
4. `GestureModeAppWidgetState._shouldSkipPreStart` (`tbz w1, #4, check_range`) — skips eager `PreStartRecentsManager.startRecents()` on finger-down in the full bottom gesture region (`touchRange == 2`) so a gentle swipe-up can claim Floating Dock cleanly
5. `GestureModeAppWidgetState.startGestureAppMode` (`tbz w1, #4, defer_check`, supporting both `+0x64` on `7722..0343` and `+0x9c` on `1029..1036`) — defers `_startRecentsAnimation()` while the gesture remains inside the Dock safe area (`recents deferred`), keeping quick bottom flicks (Home) and high swipe+hold (Recents) intact
6. `RemoteAnimationManager.dockExists` (`tbnz w1, #4, +0x0c`) — reports Floating Dock presence during remote app transition animations
7. `_dockHasFloatingWindow` (`tbnz w1, #4, fallback`, supporting both `0x90`/`+0x0c` on `7722..0308` and `0xe8`/`+0x64` on `0330..1036`) — coordinates `RecentsState.onEnter` so Floating Dock never lingers over Recents
8. `FloatingDockAnimationTracker._shouldTrack` (`tbnz w1, #4, +0x74`) — enables Floating Dock show/hide transition tracking
9. `GestureTouchEventTracker._isQuickSwitchHorizontalIntent` (`tbz w1, #4, +0x14`) — suppresses `isFastPullUp` inside the Dock safe area when `|dx| > threshold && |dx| > 2 * dy`, preventing horizontal bottom-bar quick-switch from misfiring Home or Floating Dock
10. `GestureGlobalController.isQuickSwitching=` (`tbnz w1, #4, +0x68`) — notifies Rust `GestureRecentFrb.setInQuickSwitch(value)` and sets `WindowTransitionAgentImpl.setIgnoreInputConsumer(value)` unconditionally during quick-switch so Dock/input consumers never steal horizontal switches
11. `GestureModeAppWidgetState._isPadNonGestureTouch` (`tbnz w1, #4, +0x48`, optional `0..1` present on `9209`..`1036`) — rejects non-edge touches in apps from accidentally starting launcher gestures while keeping `_isInEdgeGestureArea` unhooked so Phone side-edge back gestures and bottom swipe remain intact
12. `GestureAnimVelocityTracker.isEnabled` (`tbnz w2, #4, +0x40`, optional `0..1` present on `1029`..`1036`) — enables live velocity sampling (`consumeForCloseToHome` / quick-switch `inheritWindowVelocity`) for smoother App-to-Home and quick-switch spring handoffs

## Boot-latched enable vs live options and IPC

- **Synchronous pre-Dart bootstrap**: Before `libapp.so` starts its Flutter isolate, `FetchPadDockBootstrapConfig()` queries `system_server` synchronously over the authenticated `IPackageManager` Binder transaction (`0x4b484e`: v3 kind `5` for full 15-bit options, automatically downgrading `5 -> 4 -> 2` strictly on `STATUS_REJECTED (1)` while preserving the current kind on `STATUS_BUSY (2)` / `STATUS_INACTIVE (3)`; broker strips bit 14 for kind `4` and clamps `<= 3` + strips bit 14 for kind `2` so older resident launchers never discard boot-latched flags). On tablets, bootstrap failure leaves `kh_pad_dock_tablet_recent_active = 0` (stock pass-through) until the first live policy command arrives. Switching Phone Pad-style Dock on or off latches at launcher boot so `HotseatLayerGetxController` never mixes Phone and Pad controller lifetimes inside one process.
- **One-tap launcher restart**: When the saved enable bit differs from `PAD_DOCK_ACTIVE` (or when `com.miui.home` predates an in-place module update), KeiHome displays an inline restart action powered by `LauncherRestartControl` (`os.kei.hyper.home.RESTART_LAUNCHER` authenticated ordered broadcast handled in `system_server` via `LauncherThemePoke.restart`) followed by bounded status settle polling.
- **Live sub-option updates (no restart)**: Policy command `19` (`kNativePadDockCommand`) updates `kh_pad_dock_options` atomically and bumps the Dock refresh revision (or `kh_launcher_label_revision` on real tablets when the effective recent count changes) while `launcherControl.requestLauncherUpdate()` triggers `_onActiveGridConfigChanged` -> `_HotseatWidgetPadState._applyDiffWithAnimation` / `_recomputeDockBgParams`. Changing **Recent apps (`0..10`)**, **Fallback to default Dock when empty**, **Pill padding (`Compact 8 dp` / `Standard 11 dp` / `Spacious 14 dp` / `Follow system`)**, **Bottom offset**, **Search icon**, **XiaoAi icon**, or **Dock material** applies immediately without restarting `com.miui.home`.
- **Wire bitfield (15 bits, mask `0x7fff`, `recentCount` validated `0..10`)**:
  - Bit 0: `enabled` (boot-latched; live state reported via capability `PAD_DOCK_ACTIVE = 1 << 23` alongside `PAD_DOCK = 1 << 22`)
  - Bits 1–2 + Bits 12–13: `recentCount` (`0..10`, default `3`; bits 1..2 hold low 2 bits, bits 12..13 hold high 2 bits, `11..15` rejected). When talking to older resident launchers that reject newer high bits (`status=1`, closing the channel), `NativeMonetClient` records a per-process legacy strip mask and reconnects cleanly (`15 -> 14 -> 12` in at most 2 downgrades), reporting the downgraded receipt so `MODULE_UPDATE` prompts a launcher restart without breaking other live controls.
  - Bit 3: `compactSpacing` (default `true`, reserved)
  - Bit 4: `showSearchIcon` (default `false`)
  - Bit 5: `showXiaoaiIcon` (default `false`)
  - Bits 6–7: `pillPadding` (`0 = Standard 11 dp` default for seamless upgrade of prior `0..63` configs, `1 = Compact 8 dp`, `2 = Spacious 14 dp`, `3 = Follow system`)
  - Bit 8: `floatingDock` (default `false`, boot-latched; live state reported via `PAD_DOCK_FLOATING = 1 << 24` and `PAD_DOCK_FLOATING_ACTIVE = 1 << 25`; stripped automatically by `NativeMonetProtocol` when talking to an older resident `.so` predating Phase B so live Phase A controls still ACK cleanly prior to launcher restart)
  - Bits 9–11: `marginBottom` (`0 = system`, `1..7 = -8/-4/+4/+8/+12/+16/+20 dp`)
  - Bit 14: `emptyRecentFallback` (default `false`, live Phone-only; stripped on tablets via `forTablet`). When enabled and no recent/relay apps are shown (`totalOffset == 0.0`, `qsb == 0.0`, `2 <= n <= 16`, `scale == 1.0`), widens `HotseatWidgetPad` cells to Phone `dockCellWidth` (bounded against `maxWidth - 4.0`) while clamping icon artwork `<= iconSize`, keeping single-controller spring animations when recent apps appear/disappear.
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

### Phase B Floating Dock receipts (`123001491`, 2026-12-19)

- **Host & binary matrix**:
  - `pad_dock_profile_test`: passed **22 / 22** Phone APKs (`sites=24 floating=8` on `0308`..`1036`, `sites=23 floating=8` on `7722`..`9263`, zero overlap across all 31/32 sites); confirmed independent fail-closed isolation (corrupting any Phase B site disables `floating` while keeping Phase A valid); rejected `pad-5490`.
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed all **32** stubs (`1024 bytes <= 4096`), covering Phase A + Phase B inert/active replay and all 512 option states.
  - `test-monet-policy-server.sh` (ASan+UBSan), `scripts/checks.py --run i18n` (`0 error(s), 0 warning(s)`), 133 focused JVM unit tests, and `:app:assembleRelease` (`lintVitalRelease` + R8) passed.
- **Phone AVD (`hongkong`, `emulator-5584`, Home `1032`)**:
  - Updated `123001488 -> 123001491` with `--reload-native --rollback-on-failure`: Java API 102 hot reload `9/9` succeeded (`failed=0`), native PID `3193` confirmed `sites=24 floating_sites=8 boot_active=1 floating_boot_active=0 options=0x7`, `capabilities=0x1fff3ff`.
  - Enabled `应用内悬浮 Dock` in KeiHome Dock UI -> inline `需重启系统桌面以生效` banner appeared -> one-tap `重启桌面` restarted `com.miui.home` (`PID 13901`) with `boot_active=1 floating_boot_active=1 options=0x107`, `capabilities=0x3fff3ff`, creating `Window{de96618 u0 Floating Dock}` (`type=2997`, `1120x481`, `HAS_DRAWN`, `mBaseLayer=31000`, `touchableRegion=[50,2136][1069,2436]`), zero tombstones (`0`).
  - **Live visual & interaction proof** (`.artifacts/research/pad-dock-phone-20261219/phase-b-hongkong/`):
    - Home screen shows a single Pad-style Dock (`Floating Dock` stays `alpha=0.0`, zero double Dock).
    - Gentle bottom swipe-up (`~84 dp / 600 ms`) inside both `Settings` and `KeiHome` slides Floating Dock smoothly above the app with live backdrop blur and symmetrical concentric padding.
    - Tapping outside dismisses Floating Dock cleanly (`alpha=0.0`).
    - Tapping recent `KeiHome` or pinned `短信` (`com.android.mms`) on Floating Dock immediately launches/switches to that app and auto-dismisses Floating Dock (`alpha=0.0`).
    - Fast bottom flick (`150 ms`) goes straight Home (`alpha=0.0`); high swipe+hold (`700 ms`) enters Phone Recents cleanly with Clear button and no lingering Floating Dock.
- **Pad AVD (`yingtian`, `emulator-5582`, Home `1032`)**:
  - Updated `123001488 -> 123001491` with `--reload-native`: Java API 102 hot reload `9/9` succeeded (`failed=0`), native PID `25312` reported `capabilities=0x3ff317` (tablet guard strictly skips both Phase A & Phase B, `KeiHomeGlass sites=2` intact, zero new tombstones).
- **Physical Phone (`pandora`, Home `1036`)**:
  - Updated `123001488 -> 123001491` in place; API 102 hot reload succeeded with old DEX retirement (`DEX closed=1 retry=0`) and critical process PIDs preserved (`system_server 4031`, `SystemUI 6850`, `thememanager 25578`, `miwallpaper 6470`); native reload PID `29411` confirmed `Pad Dock bridge installed: sites=24 floating_sites=8 boot_active=0 floating_boot_active=0 options=0xe`, `capabilities=0x17ff3ff`, zero new tombstones (`64 -> 64`), with starting Soft Glass Plate, theme (`完美图标补全计划 · HyperOS4.zip`), and layout preserved.

### Anti-mistouch, overlay continuity & velocity handoff receipts (`123001511`, 2026-12-19)

- **Host & binary matrix**:
  - `app/src/test/cpp/pad_dock_profile_test.cpp`: passed **22 / 22** Phone APKs (`7722..8607`: `sites=26 floating=10`; `9209..9263`: `sites=26 floating=11`; `0308..0343`: `sites=27 floating=11`; `1029..1036`: `sites=27 floating=12`), zero overlap across all 36..39 sites and against `ResolvePadRecents`, fail-closed mutation probes passed (Phase B corruption fail-closes Floating only while keeping Phase A valid), and `pad-5490` rejected.
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed all **39** stubs (`1192 bytes <= 4096`, inert + active + 512 option states) with exact release APK parity (`sha256=70ef07cea78f3067`).
- **Live 3-device verification** (`.artifacts/research/pad-recents-20261219/polish-after/`):
  - `hongkong` (`emulator-5584`, Home `1032`): `123001510 -> 123001511`, API 102 `9/9` (`failed=0`), native PID `25422` (`sites=27 floating_sites=12`, `capabilities=0x7fff3ff`), zero tombstones (`0 -> 0`). Verified live `_handlePanDown` anti-mistouch on pinned Dock icon swipe-up (`isIconHotClick=true`, zero accidental launch), mid-screen app tap + left-edge Phone back gesture preserved, horizontal bottom-bar quick-switch (`t204 -> t227`, `isQuickSwitching true -> false`, `windowVelocityX=578.83`, zero Dart exceptions), and `GestureAnimVelocityTracker` live velocity injection (`centerY=-1852 px/s`) on App-to-Home fast flick.
  - `yingtian` (`emulator-5582`, Home `1032`, `tablet`): `123001510 -> 123001511`, API 102 `8/8` (`failed=0`), native PID `11374` (`capabilities=0x3ff317`, zero Phone Pad Dock hooks), zero new tombstones (`4 -> 4`).
  - `pandora` (Xiaomi 17 Pro, `OS4.0.10.0.XBLCNXM`, Home `1036`): updated in place `123001510 -> 123001511` with critical PIDs preserved (`SystemUI=6850`, `thememanager=25494`, `miwallpaper=6470`); HYOS launcher reload PID `29016` installed `sites=27 floating_sites=12 boot_active=1 floating_boot_active=1 options=0x10f`, `capabilities=0x7fff3ff`, zero new tombstones (`20 -> 20`), with user layout, theme, and preferences preserved.

### Desktop Home->Recents gesture gate (`B13`) receipts (`124001397`, 2026-12-20)

- **Root cause**: With Phase B Floating Dock active on Phone, `GlobalHotseatWindowManager.isDockGestureEnabled()` returned `true` even on Desktop, causing `GestureTouchEventTracker.getSafeAreaHeight()` to apply the `~204 dp` Pad floating-dock safe area to Desktop `Home -> Recents` swipes so short/medium swipes fell back to `_actionUpHomeDrag`.
- **Fix (`B13`)**: Resolved `GlobalHotseatWindowManager.isDockGestureEnabled + 0x14` (`tbnz w0, #4, +0x88`) via `B3`'s `bl` callee and extracted `GestureModeStateManager._instance` static slot + `shouldShowGestureModeAppWidget` field offset (`0x2b` on `7722..0343`, `0x2f` on `1029..1036`) from `_GestureModeHomeWidgetState.onTapDown`. When `floating_boot_active == 1`, `kh_pad_b13_dock_gest` returns `false` unless `shouldShowGestureModeAppWidget == true` (in-app mode), restoring stock Phone safe-area thresholds on Desktop while keeping In-App Floating Dock summon/drag/launch/dismiss unchanged.
- **Host & binary matrix**:
  - `app/src/test/cpp/pad_dock_profile_test.cpp` (ASan+UBSan `-O2 -Werror`): passed **22 / 22** Phone APKs (`7722..8607`: `sites=26 floating=11`; `9209..9263`: `sites=26 floating=12`; `0308..0343`: `sites=27 floating=12`; `1029..1036`: `sites=27 floating=13`), zero overlap across all sites and against `ResolvePadRecents`, fail-closed mutation probe on `B13` disables Phase B only while keeping Phase A valid, and `pad-5490` rejected.
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed all **40** stubs (`1264 bytes <= 4096`), covering `B13` inert NZCV preservation, `!_isWindowReady`, in-app `true`, desktop `false`, and null/sentinel/untagged/null-table fail-safe paths across both `0x2f` and `0x2b` field offsets, with exact `.rodata.pad_dock` APK parity (`sha256=5dfb493d34d25a57`) and full `.text`/`.rodata` stripped-vs-unstripped parity (`app-release.apk`, `124001397`).
- **Live 3-device verification**:
  - `hongkong` (`emulator-5584`, Home `1032`, `b1397`): API 102 `8/8` (`failed=0`), native PID `26605` installed `sites=27 floating_sites=13 boot_active=1 floating_boot_active=1`, zero tombstones (`2 -> 2`). Confirmed **5/5** Desktop `Home -> Recents` swipes (`dy=360px`, `dy=480px`, and 3× `dy=400px` post-rotation — previously failing into `_actionUpHomeDrag`) cleanly entered Recents, while In-App Floating Dock summon (`FloatingDockAnimationTracker.begin` + `MultiView.relayout Floating Dock`) remained intact.
  - `yingtian` (`emulator-5582`, Home `1032`, `tablet`, `b1397`): API 102 `7/7` (`failed=0`), native PID `23163` (`capabilities=0x3ff317`, tablet guard intact, zero Phone Pad Dock hooks), zero new tombstones (`4 -> 4`).
  - `pandora` (Xiaomi 17 Pro, Home `1036`, `b1397`): updated in place `124001396 -> 124001397`, API 102 `Checked 12 running targets, 0 need Java recovery`, `hyos_spawner` reload PID `12896` installed `sites=27 floating_sites=13 boot_active=1 floating_boot_active=1 options=0x10f`, zero new tombstones (`20 -> 20`). Confirmed short Desktop swipes (`dy=420px / 129 dp` and `dy=560px / 172 dp`, both previously inside the `~204 dp` dead zone) cleanly entered Recents (`StateChart[MainState] enter: Recents`), preserving user settings (`accel=1 urot=0 mem=1`).

### Recent apps `0..10` & real-tablet support receipts (`125001462`, 2026-12-27)

- **Host & binary matrix**:
  - `pad_dock_profile_test` (ASan+UBSan `-O2 -Werror`): passed **24 / 24** archived launchers (`ResolvePadDockRecentMax` matched uniquely on all 23 Phone builds `7722..1383` + `pad-5490`; `_checkIfTasksChanged` resolved cleanly on all 22 applicable builds `8593..1383` across both `x2`/`x3` register layouts and skipped fail-closed on `7722` & `pad-5490`; `ResolvePadDock` still rejected `pad-5490`).
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed (`1472 bytes <= 4096`) across inert, Phone (`boot=1`), Tablet (`tablet=1`, including stock pass-through & zero hash delta on `recentCount == 3`), both hash register layouts (`x2`/`x3`), and exact Release APK parity (`sha256=ef4d0f9ae589ba06`; `.text`/`.rodata` stripped-vs-unstripped SHA-256 identical).
  - `scripts/checks.py --run i18n` (`2933` resources, `0` errors/warnings), `scripts/checks.py --run native-host` (`21/21`), and 149 focused JVM tests (`PadLauncherPreferencesTest`, `RuntimeStatusReportTest`, `DesktopFeatureStatusTest`, `NativeMonetClientTest`, `NativeMonetSocketBrokerTest`, `DesktopNavigationTest`) all passed.
- **Pad AVD (`yingtian`, `emulator-5582`, `OS4.0.100.1`, Home `1032`, `3408×2272`, `ro.build.characteristics=tablet`)**:
  - Updated in place `124001473 -> 125001462` via `deploy-hyperos-avd.py --reload-native --rollback-on-failure`: API 102 hot reload `8/8` (`failed=0`), `system_server` (`11841`) and `SystemUI` (`12877`) PIDs preserved, zero new tombstones (`6 -> 6`), empty crash buffer.
  - Native load (`PID 17495`): `Tablet Dock recent-count hook installed: sites=2 has_tasks_hash=1 has_bootstrap=1 options=0xe`, `capabilities=0x587ff317` (`PAD_DOCK` enabled; `DOCK`, `PAD_DOCK_ACTIVE`, `PAD_DOCK_FLOATING`, `PAD_DOCK_FLOATING_ACTIVE`, `PAD_RECENTS` all `0`).
  - **UI & live visual QA**: `Desktop → Dock` showed subtitle `最近使用应用与质感`, status card `2 / 2 项受支持的设置已确认` (`最近使用应用 · 3 个`, `Dock 质感 · 跟随系统`), and zero Phone-only controls; tablet settings search (`recent`) matched only `最近使用应用`. Verified instant no-restart live switching across `3` (baseline) → **`6`** (landscape & rotated portrait `2272×3408`, 6 recent apps cleanly auto-scaled inside glass pill) → **`8`** (landscape, 8 recent apps right of divider) → **`0`** (hidden recent section & divider) → restored **`3`** (`rot=1,0`, `com.miui.home` PID `17495` unchanged, `tombstones delta=0`).

### Empty-recent default-spacing fallback (`bit 14`) receipts (`125001471`, 2026-12-27)

- **Host & binary matrix**:
  - `pad_dock_profile_test` (ASan+UBSan `-O2 -Werror`): passed **24 / 24** archived launchers (`0308..0343`: `sites=33 floating=12`; `1029..1383`: `sites=33 floating=13`; `7722`: `sites=31 floating=11`; `8593..8607`: `sites=32 floating=11`; `9209..9263`: `sites=32 floating=12`; `pad-5490` rejected as expected), structurally verifying `HotSeatsConstants2.cellWidth` (`GridConfig + 0x2b`), `HotseatLayoutCalculator.calculate` stack slots/write order, zero overlap, and fail-closed mutation probes across all new sites.
  - `scripts/tests/test-pad-dock-arm64.py` (Unicorn ARM64): passed (`2072 bytes <= 4096`) covering inert pure replay, NaN/Inf/edge-case rejections, 5-stage geometry pipeline across `360dp`/`412dp` × 4/5-col × `n=2..6` × all 4 `pillPadding` modes (`W_bg <= targetBudget < maxWidth < screenWidth`), exact `.rodata.pad_dock` APK parity (`sha256=4416f9805d215679`), and stripped-vs-unstripped `.text` (`467,996 B`, `sha256=045956a19db03a3f`) & `.rodata` (`286,860 B`, `sha256=d3d278e0f7dc8176`) parity.
  - `scripts/checks.py --run native-host` (`21/21`, including `NextPadDockBootstrapKind` `5 -> 4 -> 2` downgrade and `kPadDockBrokerStatusRejected = 1`), `scripts/checks.py --run i18n` (`2940` resources, `0` errors/warnings), focused JVM unit tests (`PadLauncherPreferencesTest`, `RuntimeStatusReportTest`, `DesktopFeatureStatusTest`, `NativeMonetClientTest`, `NativeMonetSocketBrokerTest`, `DesktopNavigationTest`), and `:app:assembleRelease` (`lintVitalRelease` + R8) passed.
- **Phone AVD (`hongkong`, `emulator-5584`, `OS4.0.100.1`, Home `1383`, `1120×2436 @ 480 dpi`)**:
  - Updated in place `125001469 -> 125001471` via `deploy-hyperos-avd.py --reload-native --rollback-on-failure`: API 102 hot reload `9/9` (`failed=0`), critical process identities preserved, zero new tombstones (`8 -> 8`).
  - Native load (`PID 24723`): `Pad Dock bridge installed: sites=33 floating_sites=1/13 boot_active=1 floating_boot_active=0 options=0x7`, `capabilities=0x7dfff3ff`.
  - **Live visual & interaction QA (zero restart, `PID 24723` unchanged)**:
    - Verified `Desktop → Dock` displays default-OFF `无最近应用时展开默认间距` right below `最近使用应用` with `设置已确认 (3 / 3)`.
    - With `recentCount = 0`, live-toggling `OFF -> ON` expanded immediately from compact centered Pad Dock to full-width 4-column Phone alignment (`0.0 px` X-center delta against workspace columns `165.5 / 428.5 / 691.5 / 954.5 px`; icon width `171 px` unscaled; symmetric concentric glass capsule with zero clipping).
    - With `recentCount = 3` and `emptyRecentFallback = ON`: returning Home with recent apps (`KeiHome`, `KeiMi`, `KeiNet`) rendered compact Pad Dock + divider; clearing all recents via Recents (`清理全部任务`) returned smoothly to exact 4-column full-width Dock.
    - Tapping widened pinned `短信` launched `com.android.mms/.ui.MmsTabActivity` immediately on first tap with paired `HyperHeroTag{tag: Dock_com.android.mms/com.android.mms.ui.MmsTabActivity, noSourceTag: false}`. Restored `emptyRecentFallback = OFF`, `recentCount = 3`, `tombstones = 8` (`delta = 0`).
- **Pad AVD (`yingtian`, `emulator-5582`, `OS4.0.100.1`, Home `1032`, `3408×2272`, `ro.build.characteristics=tablet`)**:
  - Updated in place `125001469 -> 125001471` via `deploy-hyperos-avd.py --reload-native --rollback-on-failure`: API 102 hot reload `10/10` (`failed=0`), native load `PID 15339` confirmed `Tablet Dock recent-count hook installed: sites=2 has_tasks_hash=1 has_bootstrap=1 options=0xe`, `capabilities=0x587ff317` (zero Phone-only Pad Dock hooks), `Desktop → Dock` strictly hid the Phone-only switch (`2 / 2 项受支持的设置已确认`), zero new tombstones (`6 -> 6`).
