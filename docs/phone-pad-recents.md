# Pad-style Recents on Phone

## Scope and architecture

HyperOS 4 merged the Phone and Tablet launcher codebases (`8.01.03.*`). Phone builds ship the full native Tablet Recents stack (`RecentsLayoutType.padFold`, `PadFoldGridRecentsWidget`, `RecentsClearAllButton` top-right frosted pill, 2-row horizontal card grid, vertical swipe-up dismiss + rearrange, long-press arc menu, and Hero flight geometry) gated behind `DeviceConfig.isPad` and `DeviceConfig.isPhone`.

- **100% live-switchable (zero launcher restart)**: Switching Pad-style Recents on or off in KeiHome takes effect immediately on the next Recents entry without restarting `com.miui.home`.
  - Does **not** spoof `DeviceConfig.isPad` globally. Home workspace grids, widgets, Dock, status bar, orientation, and folders remain untouched.
  - Uses an atomic revision counter (`kh_pad_recents_revision` vs `kh_pad_recents_applied`) synced lazily inside three void `RecentsViewController` entry points (`setRecentsStart`, `refreshRecents`, `cancelHomeToRecentsFallbackTimer`) by tail-calling `RecentsViewController.refreshLayoutType(rc)` (`x1 = this`).
  - Because `refreshLayoutType` is invoked only from a tail-call frame after the hooked epilogue pops its callee frame (never mid-body), Dart's `CompressedStackMaps` GC invariants remain 100% intact.
- **Strict real-Tablet guard**: On real Tablets (`ro.build.characteristics` contains the exact token `tablet`), native discovery skips Pad Recents (`PAD_RECENTS` capability bit 26 stays `0`), and KeiHome hides both the Phone-only `Pad-style Recents` card in `Desktop appearance` and the Recents status pill so native Tablet Recents remains untouched.
- **Zero overlap with `pad_dock`**: Verified across all 22 archived Phone launcher APKs that `ResolvePadRecents` and `ResolvePadDock` share zero instruction addresses, enabling independent or simultaneous use with Pad-style Dock and Floating Dock.

## Native 52..58-site structural contract

All hook sites in `libapp.so` resolve structurally from mapped AOT instructions (`app/src/main/cpp/pad_recents_profile.cpp`, `pad_recents_hooks.cpp`, `pad_recents_bridge.S`) with strict `count == 1` matching (plus `0..1` fail-closed guards for version-conditional sites present on `9209+` / `0308+` / `1029+`) and zero version/hash/RVA tables or `.gnu_debugdata` symbol names:

### 1. Caller-guarded `DeviceConfig.getScreenAwareDeviceType` (1 site)

- `DeviceConfig.getScreenAwareDeviceType` (`+0x50`, `tbnz w1, #4, +0x18`): redirects to Pad layout calculation **only when** `kh_pad_recents_enabled != 0` **and** `x30 == layout_config_ret` (the exact return address inside `LayoutConfig` factory). All other callers of `getScreenAwareDeviceType` across the launcher execute unmodified.

### 2. Live layout synchronization tail-calls (3 sites)

- `RecentsViewController.setRecentsStart` (`+0x0c`, leaf `ret` epilogue)
- `RecentsViewController.refreshRecents` (`mov x15, x29` epilogue)
- `RecentsViewController.cancelHomeToRecentsFallbackTimer` (`+0x3c`, `mov x15, x29` epilogue)

Each sync stub checks `kh_pad_recents_revision == kh_pad_recents_applied` in a 3-instruction fast path. On mismatch (i.e. right after the user toggles the switch), it restores `x1 = RecentsViewController this`, publishes `kh_pad_recents_applied = rev`, and tail-jumps (`br x16`) directly into `RecentsViewController.refreshLayoutType(rc)` to switch `RecentsLayoutType` (`padFold` <-> `stacked`/`grid`) live.

### 3. Branch & direct-store sites (45..51 branches + 3 direct bool stores)

When `kh_pad_recents_enabled == 0`, every trampoline replays the untouched original instruction and branch target verbatim:

- **Group A — Layout routing & grid selection (4 sites)**:
  `RecentsViewController.getLayoutType`, `_RecentsLayoutWidgetState.build.<innerObx>`, `_RecentsLayoutWidgetState.build.<outerObx>`, `_RecentsLayoutWidgetState.didChangeDependencies`.
- **Group B — Overlays, Clear All pill, MemoryInfo suppression & Empty state (12 sites)**:
  `RecentsPageState._initHideAndShowRecentsAnimation.<postFrame>`, `RecentsPageState.build` (`#1`, `#2`), `RecentsPageState.build.<Obx>` MemoryInfo suppression in both the dock-in-recents closure (`tbnz w0, #4, +0x2c`) and the Pad/standard top-bar closure (`tbnz w0, #4, +0x268` -> `SizedBox.shrink()`, preventing Phone's `X.X G 可用` indicator from colliding with the top-right Pad `Clear all` pill when `miui_recents_show_mem_info=1` without modifying the system setting), `RecentsViewController.doClearAnim`, `_RecentsClearAllButtonState.build` (`#1..#4`), `_RecentsEmptyWidgetState.initState`, `_RecentsEmptyWidgetState.build`.
- **Group C — Pad grid & task header geometry (6 + up to 3 optional sites)**:
  `RecentUtils.taskViewHeaderHeight`, `PadFoldGridRecentsWidget._handleScrollUpdate` (`#1`, `#2`), `_TaskWidgetState._buildTaskHeader`, `_TaskWidgetState._headerIconSize`, `_TaskWidgetState._buildAccessibleIcon`, plus version-conditional `PadFold._buildAnimatedItem` (`#1`, `#2`) and `PadFold._onSlideAnimationStatus`.
- **Group D — Swipe-up dismiss, drag, open & appear physics (10 + 1 optional + 3 store sites)**:
  `_TaskWidgetState._handleDragStart`, `_handleDragEndVertical` (`#1`, `#2`), `_buildDragTransform`, `_buildDismissAnimationTransform`, `_buildOpacityScaleTransform`, `_buildOpenTransform`, `_computeHeightAdjust`, `_handleDismissingAnimation`, `_initialVerticalEnterOffset`, optional `_buildAnimatedContent` (`0308+`), plus 3 direct `isPad` bool stores (`PadFold.build`, `_TaskWidgetState._buildGestureWrapper`, `_TaskWidgetState._handleAppearAnimation`).
- **Group E — App-to-Recents gesture, follow card & Hero flight (13 + up to 2 optional sites)**:
  `_GestureAnimTaskListWidgetState._maxVisibleCards`, `_isCardInVisibleRange`, `_buildAnimTaskCardWidget`, `_buildTaskList`, optional `_buildCardWidgets` (`9209+`), `_FollowingTaskCardState._computeCardSize`, `TaskCardTypeExtension` width fractions (`#1..#3`), `TaskFlightAnimationDriver.startPush` (`#1`, optional `#2` on `1029+`), `extraVerticalOffset`, `extraHorizontalOffset`, `RecentsViewController.resetTaskViewsEnterAnimation`, `ActionPerformer._performHomeToRecents`.

The entire relocation-free `.rodata.pad_recents` assembly page (`app/src/main/cpp/pad_recents_bridge.S`) compiles to **1,520 bytes** (<= 4 KiB) with 52 branch slots + 4 store slots + caller-guarded screen-aware stub + 2 live-sync stubs.

## Policy IPC, lease, RuntimeStatus & UI

- **Native capability & command**:
  - Capability bit `PAD_RECENTS = 1 << 26` (`0x4000000`) advertised in `MonetPolicyServer` greeting and `RuntimeStatus.KNOWN = (1 shl 27) - 1`.
  - Policy command `20` (`kNativePadRecentsCommand`, 1 payload byte `0` / `1`) updates `kh_pad_recents_enabled` atomically with a 45 s renewable lease (`pad_recents_expires_at`, matching `LauncherPerformanceToggleLease` in `MonetColorSynchronizer`) and increments `kh_pad_recents_revision` strictly on state transitions (`0 -> 1` or `1 -> 0`).
- **RuntimeStatus schema 18**:
  - Appends `launcherPadRecentsEnabled` (backward-compatible default `false` for older schemas) and `acknowledgesPadRecents(expectedEnabled)` for live status-card confirmation.
- **MIUIX UI & localization**:
  - `PadRecentsSettingsCard` sits in `DesktopSection.APPEARANCE` (`桌面外观`) directly below `SearchGlassSettingsCard` and above `LauncherLabelSettingsCard`, visible above the fold on Phone and hidden on Tablet.
  - `DesktopStatusCard` renders the live `最近任务 · 平板样式` / `最近任务 · 系统默认` confirmation pill; `SettingsContent` indexes the toggle for global settings search across `values`, `values-zh-rCN`, and `values-ja`.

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
