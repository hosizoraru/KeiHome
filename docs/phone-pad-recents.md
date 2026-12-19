# Pad-style Recents on Phone

## Scope and architecture

HyperOS 4 merged the Phone and Tablet launcher codebases (`8.01.03.*`). Phone builds ship the full native Tablet Recents stack (`RecentsLayoutType.padFold`, `PadFoldGridRecentsWidget`, `RecentsClearAllButton` top-right frosted pill, 2-row horizontal card grid, vertical swipe-up dismiss + rearrange, long-press arc menu, and Hero flight geometry) gated behind `DeviceConfig.isPad` and `DeviceConfig.isPhone`.

- **100% live-switchable (zero launcher restart)**: Switching Pad-style Recents on or off in KeiHome takes effect immediately on the next Recents entry without restarting `com.miui.home`.
  - Does **not** spoof `DeviceConfig.isPad` globally. Home workspace grids, widgets, Dock, status bar, orientation, and folders remain untouched.
  - Uses an atomic revision counter (`kh_pad_recents_revision` vs `kh_pad_recents_applied`) synced lazily inside three void `RecentsViewController` entry points (`setRecentsStart`, `refreshRecents`, `cancelHomeToRecentsFallbackTimer`) by tail-calling `RecentsViewController.refreshLayoutType(rc)` (`x1 = this`).
  - Because `refreshLayoutType` is invoked only from a tail-call frame after the hooked epilogue pops its callee frame (never mid-body), Dart's `CompressedStackMaps` GC invariants remain 100% intact.
- **Strict real-Tablet guard**: On real Tablets (`ro.build.characteristics` contains the exact token `tablet`), native discovery skips Pad Recents (`PAD_RECENTS` capability bit 26 stays `0`), and KeiHome hides both the Phone-only `Pad-style Recents` card in `Dock` and the Recents status pill so native Tablet Recents remains untouched.
- **Native Pad Dock inside Pad Recents (Phase A & Phase A+B)**: When Pad-style Dock is active on Phone, Pad-style Recents surfaces the live, crisp, interactive Pad Dock at the bottom of Recents (matching HyperOS Tablet) while automatically hiding Pad Dock via `TransactionComposer.belowScreen` whenever Pad Recents is toggled OFF so stock Phone Recents + bottom `×` stays unobstructed.
- **Zero overlap with `pad_dock`**: Verified across all 22 archived Phone launcher APKs that `ResolvePadRecents` and `ResolvePadDock` share zero instruction addresses, enabling independent or simultaneous use with Pad-style Dock and Floating Dock.

## Native 59..68-site structural contract

All hook sites in `libapp.so` resolve structurally from mapped AOT instructions (`app/src/main/cpp/pad_recents_profile.cpp`, `pad_recents_hooks.cpp`, `pad_recents_bridge.S`) with strict `count == 1` matching (plus `0..1` fail-closed guards for version-conditional sites present on `8593+` / `9209+` / `0308+` / `1029+`) and zero version/hash/RVA tables or `.gnu_debugdata` symbol names:

### 1. Caller-guarded `DeviceConfig.getScreenAwareDeviceType` (1 site)

- `DeviceConfig.getScreenAwareDeviceType` (`+0x50`, `tbnz w1, #4, +0x18`): redirects to Pad layout calculation **only when** `kh_pad_recents_enabled != 0` **and** `x30 == layout_config_ret` (the exact return address inside `LayoutConfig` factory). All other callers of `getScreenAwareDeviceType` across the launcher execute unmodified.

### 2. Live layout synchronization tail-calls (3 sites)

- `RecentsViewController.setRecentsStart` (`+0x0c`, leaf `ret` epilogue)
- `RecentsViewController.refreshRecents` (`mov x15, x29` epilogue)
- `RecentsViewController.cancelHomeToRecentsFallbackTimer` (`+0x3c`, `mov x15, x29` epilogue)

Each sync stub checks `kh_pad_recents_revision == kh_pad_recents_applied` in a 3-instruction fast path. On mismatch (i.e. right after the user toggles the switch), it restores `x1 = RecentsViewController this`, publishes `kh_pad_recents_applied = rev`, and tail-jumps (`br x16`) directly into `RecentsViewController.refreshLayoutType(rc)` to switch `RecentsLayoutType` (`padFold` <-> `stacked`/`grid`) live.

### 3. Top-start MemoryInfo placement (2 sites)

Instead of suppressing Phone's native `MemoryInfoWidget` in the top-bar `RecentsPageState.build.<Obx>` closure, KeiHome lets HyperOS's native `system/miui_recents_show_mem_info` setting, live memory refresh, empty-state/drag `AnimatedOpacity` fade, and intrinsic-width `Row(MainAxisSize.min)` run unmodified, and repositions its `PositionedDirectional` container cleanly into the open space to the left of the top-right `Clear all` frosted pill (auto-mirrored to top-right in RTL):

- `mem_info_coords` (`stur d0, [x0, #0xf]` followed by `ldur d0, [x29, #-0x48]`): when `kh_pad_recents_enabled != 0`, sets `PositionedDirectional.top = 34.5 dp` (aligning the label's visual center to `~60.5..60.9 dp`, within `<= 0.2 dp` of the `Clear all` pill center across 3.0x and 3.25x densities) and bumps the horizontal margin by `+8.0 dp` (`24.0 dp` portrait; `cutout + 24.0 dp` landscape). When OFF, replays both original instructions untouched.
- `mem_info_side` (`stur w1, [x0, #0x17]`): when `kh_pad_recents_enabled != 0`, stores the boxed margin into `PositionedDirectional.start` (`[x0, #0x0b]`, leaving `.end` null); when OFF, replays `[x0, #0x17]` (`.end`) so live toggle-OFF instantaneously restores stock Phone top-right placement.
- The separate Fold dock-in-recents closure (`tbnz w0, #4, +0x2c`) remains suppressed to guarantee zero duplicate MemoryInfo labels.

### 4. Branch & direct-store sites (50..59 branches + 3 direct bool stores)

When `kh_pad_recents_enabled == 0`, every standard trampoline replays the untouched original instruction and branch target verbatim (except `RecentsState.onEnter#hide`, which uses `force_take_when_off = true` / `cbz w16, +12` to hide Phone's active Pad Dock in stock Phone Recents when Pad Recents is OFF):

- **Group A — Layout routing & grid selection (4 sites)**:
  `RecentsViewController.getLayoutType`, `_RecentsLayoutWidgetState.build.<innerObx>`, `_RecentsLayoutWidgetState.build.<outerObx>`, `_RecentsLayoutWidgetState.didChangeDependencies`.
- **Group B — Overlays, continuous Dock visibility, nav-bar scrim suppression, Clear All pill, duplicate-MemoryInfo suppression & Empty state (17 sites)**:
  `RecentsPageState._initHideAndShowRecentsAnimation.<postFrame>`, `RecentsPageState.build` (`#1`, `#2`, and `#3` `tbnz w1, #4, +0x34` wrapping `Listener` in `HitTestPassthrough(_isDockArea, nonDockClip)` so taps inside the bottom Pad Dock pass through to `HotseatLayerPad` instead of hitting `RecentsLayoutWidget onTap`, while safely returning `false`/`null` when `dockAreaProvider` is unset under stock/Soft Glass Dock), `_RecentsPageRoute.buildModalBarrier` (`tbnz w2, #4, +0x74` returning `SizedBox.shrink()` when Pad Recents is ON so the route barrier never blocks bottom Dock taps), `RecentsState.onEnter` (`+0xd0` `force_take_when_off` forcing `belowScreen` when Pad Recents is OFF to keep stock Phone Recents + bottom `×` unobstructed; `+0xd8` bypassing `_dockHasFloatingWindow`'s `visible=false` branch when Pad Recents is ON so Phase A-only Pad Dock without Floating Dock also stays crisp and interactive in Pad Recents), `DesktopState.handleEvent` (`GestureHolding` `tbz w1, #4, +0x74`, `force_take = true`, skipping the Phone-only `alpha = 0.0` fade-out when Floating Dock is OFF so Pad Dock stays continuously visible throughout `Home -> Hold -> Recents` without brief hiding, matching HyperOS Pad), `RecentsViewController.setNavigationBarBackground` (`tbnz w1, #4, +0x14`, skipping Phone's bottom navigation-bar contrast scrim over the Pad Dock in Recents while restoring it when Pad Recents is toggled OFF), `RecentsPageState.build.<Obx>` duplicate-MemoryInfo suppression in the Fold dock-in-recents closure (`tbnz w0, #4, +0x2c`), `RecentsViewController.doClearAnim`, `_RecentsClearAllButtonState.build` (`#1..#4`), `_RecentsEmptyWidgetState.initState`, `_RecentsEmptyWidgetState.build`.
- **Group C — Pad grid & task header geometry (6 + up to 6 optional sites)**:
  `RecentUtils.taskViewHeaderHeight`, `PadFoldGridRecentsWidget._handleScrollUpdate` (`#1`, `#2`), `_TaskWidgetState._buildTaskHeader`, `_TaskWidgetState._headerIconSize`, `_TaskWidgetState._buildAccessibleIcon`, plus version-conditional `_TaskHeaderWidgetState.build` (`8593+`, `5 dp` vs `6 dp` bottom spacing), `_TaskHeaderWidgetState._buildHeaderContent` (`8593+`, `#gap` `5 dp` vs `12 dp` and `#icon` Pad vs `30 dp` icon size), `PadFold._buildAnimatedItem` (`#1`, `#2`) and `PadFold._onSlideAnimationStatus`.
- **Group D — Swipe-up dismiss, drag, open & appear physics (10 + 1 optional + 3 store sites)**:
  `_TaskWidgetState._handleDragStart`, `_handleDragEndVertical` (`#1`, `#2`), `_buildDragTransform`, `_buildDismissAnimationTransform`, `_buildOpacityScaleTransform`, `_buildOpenTransform`, `_computeHeightAdjust`, `_handleDismissingAnimation`, `_initialVerticalEnterOffset`, optional `_buildAnimatedContent` (`0308+`), plus 3 direct `isPad` bool stores (`PadFold.build`, `_TaskWidgetState._buildGestureWrapper`, `_TaskWidgetState._handleAppearAnimation`).
- **Group E — App-to-Recents gesture, follow card & Hero flight (13 + up to 2 optional sites)**:
  `_GestureAnimTaskListWidgetState._maxVisibleCards`, `_isCardInVisibleRange`, `_buildAnimTaskCardWidget`, `_buildTaskList`, optional `_buildCardWidgets` (`9209+`), `_FollowingTaskCardState._computeCardSize`, `TaskCardTypeExtension` width fractions (`#1..#3`), `TaskFlightAnimationDriver.startPush` (`#1`, optional `#2` on `1029+`), `extraVerticalOffset`, `extraHorizontalOffset`, `RecentsViewController.resetTaskViewsEnterAnimation`, `ActionPerformer._performHomeToRecents`.

The entire relocation-free `.rodata.pad_recents` assembly page (`app/src/main/cpp/pad_recents_bridge.S`) compiles to **2,080 bytes** (<= 4 KiB) with 72 branch slots + 4 store slots + caller-guarded screen-aware stub + 2 live-sync stubs + 2 MemoryInfo top-start stubs.

## Policy IPC, lease, RuntimeStatus & UI

- **Native capability & command**:
  - Capability bit `PAD_RECENTS = 1 << 26` (`0x4000000`) advertised in `MonetPolicyServer` greeting and `RuntimeStatus.KNOWN = (1 shl 27) - 1`.
  - Policy command `20` (`kNativePadRecentsCommand`, 1 payload byte `0` / `1`) updates `kh_pad_recents_enabled` atomically with a 45 s renewable lease (`pad_recents_expires_at`, matching `LauncherPerformanceToggleLease` in `MonetColorSynchronizer`) and increments `kh_pad_recents_revision` strictly on state transitions (`0 -> 1` or `1 -> 0`).
- **RuntimeStatus schema 18**:
  - Appends `launcherPadRecentsEnabled` (backward-compatible default `false` for older schemas) and `acknowledgesPadRecents(expectedEnabled)` for live status-card confirmation.
- **MIUIX UI & localization**:
  - `PadRecentsSettingsCard` sits in `DesktopSection.DOCK` (`Dock`) directly below the Dock style / Pad Dock controls and above `LauncherGlassSettingsCard` (`Dock 质感`), visible on Phone and hidden on Tablet. Its summary dynamically mentions showing the Dock at the bottom of Recents (`pad_recents_summary_with_dock`) whenever Pad-style Dock is currently running.
  - `DesktopStatusCard` in `Dock` renders the live `最近任务 · 平板样式` / `最近任务 · 系统默认` confirmation pill alongside `Dock 样式` and `Dock 质感` (`3 / 3` on Phone, `1 / 1` on Tablet); `SettingsContent` indexes the toggle under `Dock` without duplicating search entries across `values`, `values-zh-rCN`, and `values-ja`.

## Verification receipts (2026-12-19)

Evidence directory: `.artifacts/research/pad-recents-20261219/`.

- **Host & binary matrix**:
  - `app/src/test/cpp/pad_recents_profile_test.cpp`: passed on **22 / 22** archived Phone launcher APKs (`7722`..`8607`: 52 sites / 45 branches / 3 stores; `9209`..`9263`: 56 sites / 49 branches / 3 stores; `0308`..`0343`: 57 sites / 50 branches / 3 stores; `1029`..`1036`: 58 sites / 51 branches / 3 stores), with zero patch-site overlap against `ResolvePadDock` and fail-closed mutation rejection; rejected `pad-5490` (`_TaskWidgetState._buildOpenTransform mismatch`).
  - `scripts/tests/test-pad-recents-arm64.py` (Unicorn ARM64): passed all 52 branch slots, 4 store slots, caller-guarded `getScreenAwareDeviceType`, and live-sync tail-call stubs (`1520 bytes <= 4096`), and verified exact `.rodata.pad_recents` byte parity (`sha256=c1124c4b92e842d4`) inside stripped `app-release.apk`.
  - `scripts/tests/test-monet-policy-server.sh` (ASan+UBSan), `scripts/checks.py --run i18n` (2,865 resources, `0 error(s), 0 warning(s)`), 130 focused JVM unit tests (`PadRecentsPreferencesTest`, `RuntimeStatusReportTest`, `DesktopFeatureStatusTest`, `NativeMonetClientTest`), and `:app:assembleRelease` (`lintVitalRelease` + R8 + CMake `-Werror`) passed.
- **Phone AVD (`hongkong`, `emulator-5584`, `OS4.0.100.1`, Home `1032`, `b1504`)**:
  - Installed in place `123001503 -> 123001504` with `--reload-native --rollback-on-failure`: API 102 hot reload succeeded (`9/9` observed targets, `failed=0`), native load PID `5900` advertised `capabilities=0x7fff3ff` (bit 26 set), zero tombstones/crashes (`0 -> 0`).
  - Live visual & gesture verification (`miui_recents_show_mem_info=1`): Pad Recents ON showed clean 2-row 6-card grid and top-right frosted `清除全部` pill with zero MemoryInfo overlap; horizontal scroll, swipe-up dismiss + rearrange, long-press arc menu, tap-to-launch, `清除全部` sweep, and empty state all verified; live toggle OFF kept PID `5900` (zero restart) and instantaneously restored stock Phone stacked Recents, bottom `×` button, and `5.1 G 可用|6.0+1.0 G` MemoryInfo.
- **Pad AVD (`yingtian`, `emulator-5582`, `OS4.0.100.1`, Home `1032`, `tablet`, `b1503`)**:
  - API 102 hot reload succeeded (`8/8`, `failed=0`), native load skipped Phone Pad Recents (`capabilities=0x3ff317`, bit 26 = `0`), KeiHome `桌面外观` hid the Phone-only card and pill (`1 / 1 项受支持的设置已确认`), native Tablet Recents untouched, zero tombstones.
- **Physical Phone (`pandora`, Xiaomi 17 Pro, `OS4.0.10.0.XBLCNXM`, Home `1036`, `b1504`)**:
  - Installed in place `123001499 -> 123001504`: API 102 hot reload retired old DEX cleanly (`DEX closed=1/2 retry=0`) with all critical process PIDs preserved (`system_server`, `SystemUI`, `thememanager`, `miwallpaper`, `com.miui.home`).
  - Launcher native reload (PID `27875`) reported `launcher state=READY pid=27875 caps=0x7ffffff recentsWb=true` (all 27 capability bits active) with zero new tombstones (`0` delta) and zero crashes.
  - Live toggle ON (PID stayed `27875`, zero restart) verified physical Xiaomi 17 Pro (`1220x2656 @ 520dpi`) camera punch-hole clearance, zero MemoryInfo overlap (`miui_recents_show_mem_info=1`), crisp 2-row Pad grid with locked app badges and third-party themed icons, and live `最近任务 · 平板样式` confirmation.
  - Live toggle OFF (PID stayed `27875`, zero restart) instantaneously restored stock Phone stacked Recents + `11.4 G 可用|16.0+6.0 G` MemoryInfo + `最近任务 · 系统默认` pill, returning `pandora` cleanly to Home with layout, Soft Glass Plate, theme, and palette intact.

### Dock-in-Recents & Dock-page migration receipts (`123001510`, 2026-12-19)

- **Host & binary matrix**:
  - `app/src/test/cpp/pad_recents_profile_test.cpp` + `pad_dock_profile_test.cpp`: passed **22 / 22** archived Phone launcher APKs (`7722`..`8607`: 56 total / 49 branches / 3 stores; `9209`..`9263`: 60 total / 53 branches / 3 stores; `0308`..`0343`: 61 total / 54 branches / 3 stores; `1029`..`1036`: 62 total / 55 branches / 3 stores), zero site overlap with `ResolvePadDock`, fail-closed mutation probes passed, and `pad-5490` rejected by both.
  - Unicorn ARM64 verifiers: `test-pad-dock-arm64.py` passed (`32 stubs, 1024 bytes <= 4096`, `b1_addon_init` gated by `boot_active` for Phase A `DockStateManager` init while `b2_create_win` stays gated by `floating_boot_active`); `test-pad-recents-arm64.py` passed (`1616 bytes <= 4096`, `force_take_when_off` `cbz w16, +12`, exact APK parity `sha256=1f741a77f26f19bf`).
  - `scripts/checks.py --run i18n` (2,865 resources, `0 error(s), 0 warning(s)`), `desktop-state`, `desktop-materials`, `test-monet-policy-server.sh`, and `:app:assembleRelease` (`lintVitalRelease` + R8 + CMake `-Werror`) passed.
- **Phone AVD (`hongkong`, `emulator-5584`, Home `1032`, `b1510`)**:
  - Deployed `123001509 -> 123001510` with `--reload-native --rollback-on-failure`: API 102 `9/9` (`failed=0`), native PID `7054`, zero tombstones (`0 -> 0`).
  - **Phase A+B (`Floating Dock ON`) & Phase A-only (`Floating Dock OFF`, zero floating window created)**: both render crisp, unblurred Pad Dock cleanly above `LauncherBlurLayer` at the bottom of Pad Recents (entering from Home and from `Settings`), Home folder opening (`系统工具`) preserves clean z-order above Dock, and tapping pinned Dock icons (`短信`, `相机`, `电话`) directly launches the target app (`t219`, `t220`, `t221`) instead of triggering `RecentsLayoutWidget onTap`.
  - **Live toggle OFF (PID unchanged, zero launcher restart)**: verified under both Phase A+B (`PID 14451`) and Phase A-only (`PID 7054`) that `RecentsState.onEnter#hide` hides Pad Dock via `belowScreen` so stock Phone Recents + bottom `×` + MemoryInfo stay unobstructed, and returning Home smoothly restores Pad Dock.
- **Pad AVD (`yingtian`, `emulator-5582`, Home `1032`, `tablet`, `b1510`)**:
  - Deployed `123001509 -> 123001510` with `--reload-native --rollback-on-failure`: API 102 `9/9` (`failed=0`), native PID `28730`, zero new tombstones (`4 -> 4`); KeiHome `Dock` page cleanly hides both Phone-only `Dock 样式` and `平板样式最近任务` (`1 / 1 项受支持的设置已确认`, `Dock 质感 · 跟随系统`).
- **Physical Phone (`pandora`, Xiaomi 17 Pro, `OS4.0.10.0.XBLCNXM`, Home `1036`, `b1510`)**:
  - Installed in place `123001504 -> 123001510` with all critical host PIDs preserved (`com.miui.home=27875`, `SystemUI=6850`, `thememanager=30583`, `miwallpaper=6470`), zero new tombstones (`20 -> 20`, newest `tombstone_03` unchanged), and KeiHome `Dock` page visually verified showing `平板样式最近任务` with dynamic Dock-in-Recents copy (`并在最近任务底部显示 Dock`) while preserving user's layout and settings.

### Continuous Dock visibility, scrim removal & header polish receipts (`123001511`, 2026-12-19)

- **Host & binary matrix**:
  - `app/src/test/cpp/pad_recents_profile_test.cpp`: passed **22 / 22** archived Phone launcher APKs (`7722`: 58 total / 51 branches / 3 stores; `8593..8607`: 61 total / 54 branches / 3 stores; `9209..9263`: 65 total / 58 branches / 3 stores; `0308..0343`: 66 total / 59 branches / 3 stores; `1029..1036`: 67 total / 60 branches / 3 stores), zero overlap against all 36..39 `ResolvePadDock` sites, fail-closed mutation probes passed on `DesktopState.handleEvent#GestureHolding` and `RecentsViewController.setNavigationBarBackground`, and `pad-5490` rejected.
  - `scripts/tests/test-pad-recents-arm64.py` (Unicorn ARM64): passed 72-slot branch table (`2000 bytes <= 4096`, testing slots 0, 70, and 71), store slots, caller-guarded `getScreenAwareDeviceType`, and live-sync tail-calls with exact release APK parity (`sha256=1dc65f7320391563`).
- **Live 3-device motion & interaction verification** (`.artifacts/research/pad-recents-20261219/polish-after/`):
  - `hongkong` (`emulator-5584`, Home `1032`, `b1511`): API 102 `9/9` (`failed=0`), native `total_sites=67 branches=60 stores=3`, zero tombstones (`0 -> 0`). Frame-by-frame **4x slow-mo `.mp4` verification** confirmed:
    - **Phase A-only (`PID 18540`, `floating_boot_active=0`, `Floating Dock: NONE`)**: `Home -> Hold -> Recents` (`after_hk_aonly_home2recents_slow.mp4`) keeps Pad Dock **100% continuously visible** with zero `alpha=0.0` fade-out during `GestureHolding` (`Tx#3 target=(0.0,-8.8,1.0,1.0)` no-op), zero bottom nav-bar contrast scrim, and compact Pad card headers (`5 dp` gap/spacing).
    - **Phase A+B (`PID 25422` / restored `19328`, `floating_boot_active=1`)**: `Home -> Hold -> Recents` (`after_hk_ab_home2recents_slow.mp4`), `App -> Hold -> Recents` (`after_hk_ab_app2recents_slow.mp4`), and `App -> Fast Flick -> Home` (`after_hk_ab_fast_home_slow.mp4`) all transition smoothly with continuous Dock visibility and zero double-Dock flash.
    - **Live toggle OFF (`PID 18540` unchanged, zero restart)**: `aonly_stock_recents.png` confirmed Stock Phone stacked Recents instantaneously hides Pad Dock (`belowScreen`) and restores Stock Phone `30 dp` card headers, MemoryInfo, and bottom `×` button.
  - `yingtian` (`emulator-5582`, Home `1032`, `tablet`, `b1511`): API 102 `8/8` (`failed=0`), native PID `11374` (`capabilities=0x3ff317`, tablet guard intact), zero new tombstones (`4 -> 4`).
  - `pandora` (Xiaomi 17 Pro, `OS4.0.10.0.XBLCNXM`, Home `1036`, `b1511`): updated in place `123001510 -> 123001511`, critical PIDs preserved (`SystemUI=6850`, `thememanager=25494`, `miwallpaper=6470`), HYOS launcher reload PID `29016` installed `total_sites=67 branches=60 stores=3`, `capabilities=0x7fff3ff`, zero new tombstones (`20 -> 20`), with user layout, theme, and preferences preserved.

### Top-start MemoryInfo restoration receipts (`124001392`, 2026-12-19)

- **Host & binary matrix**:
  - `app/src/test/cpp/pad_recents_profile_test.cpp` (ASan+UBSan): passed **22 / 22** archived Phone launcher APKs (`7722`: 59 total / 50 branches / 3 stores; `8593..8607`: 62 total / 53 branches / 3 stores; `9209..9263`: 66 total / 57 branches / 3 stores; `0308..0343`: 67 total / 58 branches / 3 stores; `1029..1036`: 68 total / 59 branches / 3 stores), zero patch-site overlap with `ResolvePadDock`, fail-closed mutation probes passed on `mem_info_coords` and `mem_info_side`, and `pad-5490` rejected.
  - `app/src/test/cpp/pad_dock_profile_test.cpp` (22 / 22 + `pad-5490` rejected), `scripts/tests/test-monet-policy-server.sh`, `scripts/checks.py --run i18n` (2,865 resources, `0 error(s), 0 warning(s)`), and `:app:assembleRelease` (`versionCode=124001392`, `1.24.0+g0435960.b1392`) passed.
  - `scripts/tests/test-pad-recents-arm64.py` (Unicorn ARM64): passed `kh_pr_mem_coords` (`34.5 dp`, portrait `24.0 dp` and landscape cutout `54.0 dp`) and `kh_pr_mem_side` (`.start` `#0xb` vs `.end` `#0x17`, NZCV preserved), `2080 bytes <= 4096`, and verified exact `.rodata.pad_recents` parity (`sha256=a17adac585d9332d`) in `app-release.apk`.
- **Live 3-device verification** (`.artifacts/research/pad-recents-20261219/meminfo-*-b1392/`):
  - `hongkong` (`emulator-5584`, `OS4.0.100.1`, Home `1032`, `1120x2436 @ 3.0x`, `b1392`): API 102 `9/9` (`failed=0`), native PID `31448` installed `total_sites=68 branches=59 stores=3` (`capabilities=0x7fff3ff`), zero tombstones (`0 -> 0`). Real-size capture (`hk_pad_meminfo_on.png`) confirmed `4.5 G 可用|6.0+1.0 G` on top-left (`x=23.00..130.67 dp`, `centerY=60.50 dp` vs `清除全部` `60.67 dp`, delta `-0.17 dp` / `0.5 px`), zero duplicate MemoryInfo, `settings put system miui_recents_show_mem_info 0` cleanly hides it (`hk_pad_meminfo_off.png`), and live toggle OFF/ON (PID `31448` unchanged, zero launcher restart) instantaneously restores Stock Phone top-right MemoryInfo + bottom `×` (`hk_stock_meminfo_on.png`).
  - `yingtian` (`emulator-5582`, `OS4.0.100.1`, Home `1032`, `tablet`, `b1392`): API 102 `10/10` (`failed=0`), native PID `30628` (`capabilities=0x3ff317`, tablet guard intact, zero Pad Recents install), zero new tombstones (`4 -> 4`).
  - `pandora` (Xiaomi 17 Pro, `OS4.0.10.0.XBLCNXM`, Home `1036`, `1220x2656 @ 3.25x`, `b1392`): updated in place `123001511 -> 124001392`, critical PIDs preserved (`SystemUI=6850`, `thememanager=32308`, `miwallpaper=6470`), `hyos_spawner` reload PID `5893` installed `total_sites=68 branches=59 stores=3` (`capabilities=0x7fff3ff`), zero new tombstones (`20 -> 20`). Real-size capture (`pandora_pad_meminfo_on.png`) confirmed `11.3 G 可用|16.0+6.0 G` on top-left (`x=23.38..140.31 dp`, `centerY=60.92 dp` vs `清除全部` `61.08 dp`, delta `-0.15 dp` / `0.5 px`) alongside the 2-row Pad grid and bottom Pad Dock, preserving user layout, theme, and preferences.
