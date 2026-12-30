# Native launcher compatibility matrix

The retained launcher inventory now spans **33 builds** (**26 MIUI Home**
`com.miui.home` Phone/unified builds + **7 POCO Launcher**
`com.mi.android.globallauncher` builds, plus legacy `pad-5490` as a fail-closed
negative fixture):

- **Mainline `261221` update — 1675** (2026-12-30, live-verified on `hongkong`):
  Retained pure-native (`hasCode=false`, 0 DEX, Flutter `3.38.3-mi-1.17.31-beta1`)
  `1675` (`RELEASE-8.01.03.1675-261221-12281611-R`, `versionCode=801031675`,
  `minSdk=35`, `targetSdk=36`, `compileSdk=36`, MIUI V3.0 signing cert
  `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, APK
  SHA-256 `50d7ae1f321ba42264e28519593bb2ff57a7ee76d9978dc8c345c5f0bdea4010`,
  `libapp.so` SHA-256 `50e4c1a7915e58e6...`, `libapp_launcher.so` SHA-256
  `23aaf856570cbb73...`) under `.artifacts/inputs/launchers/1675/`. See the
  [1383 to 1675 full delta teardown](launcher-1675-delta.md) for the four root
  causes (L10n JSON asset extraction pushing shared `PP` slots across `0x8000`,
  live badge relay pipeline + `ShortCutCommonMixin` `+0x1c/+0x24` field shifts +
  `StatefulWidget` `_MessageDecorationBoxState`, baked off-screen
  `_bakeMonochromeForeground` + 7th `Should` caller, and `DeviceConfig` /
  `RecentsViewController` `+4 B` + `PadRecentsPreShowTransform`).
  - **All 10 affected native resolvers adapted cleanly**:
    1. `transition_blur.drawer_idle` & `maml_icon.cover`: eliminated fixed
       `MamlIconWidgetState.build` pool offsets across 1-word/2-word `PP` loads.
    2. `small_folder_material`: adapted `_build1x1Background` for the trailing
       POCO scaling branch (`small_folder_material_profile_test.cpp`).
    3. `pad_dock`: dynamic `mount_normal_skip` in `pad_dock_profile.cpp` &
       `pad_dock_hooks.cpp` across 1/2-word pool expansion; restored all 46
       Pad Dock + Floating Dock + hidden-view `drawFrame` sites.
    4. `pad_recents`: admitted `0x60` frame & `0x37200481`
       `PadRecentsPreShowTransform` construction proof in `RecentsPageState.build`.
    5. `dock_glass`: adapted 7 drifted roles + verified 12/12 oracle fields.
    6. `labels` + 6 appearance gates: decoupled `wide_theme` / `shortcut_tag`,
       masked GDT immediate, added 64 B (`0x41c`) `ShortcutIconWidget` TLAB
       cloning in `launcher_label_bridge.S` (`test_bridge.py`: 2,976 linked
       cases).
    7. `icon_dimming`: adapted 5 B/C sites and added D-class
       `_MessageDecorationBoxState._buildDecoration` (`+0x14`/`+0x98`) stateful
       badge background + digit dimming (`fresh=0` TLAB clone, decoupled
       `StatefulBadge`, removed magic `0x7c8` byte count; `test_dimming_bridge.py`
       covers all 5 stores + overflow).
    8. `monet_selection`: added optional 7th `Should` caller
       `AppDeleteConfirmAlertWidget._buildNormalOrMonochromeIcon`
       (`Has/Should/Update/Resource = 2/7/2/1`) and updated `audit_fixture.py`.
    9. `monet_tint`: adapted foreground binding to `_loadIcon+0x544 ->
       _bakeMonochromeForeground -> Paint.colorFilter=` (`PP 0x9c000`) and
       `DemoBuild+0x1d8`, and added a single relocation-free 4 KiB near-page
       5-site live refresh bridge (`PatchArm64InstructionsBatch(5)` with
       invariant `notified <= emitted <= revision`):
       - `cache_branch` (`_onSettingsChanged+0xc4`): forces
         `enabledChanged=true` when `rev > notified` so `_refreshIcons` clears
         `MonochromeIconCache`.
       - `cache_clear` (`MonochromeIconCache.clear` entry): advances
         `notified := max(notified, emitted)` on every cache clear.
       - `cache_get` (`MonochromeIconCache.get` entry): returns `(null, null)`
         during `rev > notified` so callbacks before `clear()` never hit stale
         baked entries.
       - `color_setter_branch` (`RxObjectMixin.value=+0xb8`): forces
         `selectedColor` emission when called from `_loadCurrentSettings+0x130`
         on `rev > emitted` (fast 9-insn barrier-free pass-through for all other
         `Rx` callers).
       - `ever_call` (`_MonochromeIconWidgetState.initState` `ever(selectedColor)`
         closure `+0x88`, `BL` keeping exact Dart return PC `ever_call+4`):
         redirects `_composeAndCache -> _loadIcon` once two-tone tint has ever
         been enabled so mounted desktop widgets re-bake foregrounds and refresh
         `IconCacheV2` without launcher restart.
  - **Offline & live `hongkong` (`emulator-5584`) verification**:
    - Offline: `native-host` ASan+UBSan (`23/23`),
      `run_native_resolver_fingerprint.py --all-inventory --check-no-overlap --sanitize`
      (`48/48` PASS, `1675` `27/27` `ok=1`, `0` overlaps including all 5
      `monet_tint` sites), `native-arm64-bridges` (`10/10`),
      `monet-tint/validate.py` (`45` resolver rejections + `89/89` Unicorn + `0`
      relocations in `.rodata.monet_tint_cache`), `monet-selection/run_matrix.py`
      (`gate`/`tint` byte-identical `monet_tint_variants.h`/`image`/`selection`
      all PASS), `dock-glass` oracle (`12/12`), `icon-highlight/run.py`
      (`1,440` patched + `1,120` disabled + `12` small-folder bridge cases),
      linked Release `.so` `test_bridge.py` (`2,976`), `test_dimming_bridge.py`,
      `test_bridges.py` (`89/89`), and `:app:assembleRelease` (`125001577`,
      `lintVitalRelease`, `minifyReleaseWithR8`, `verifyReleaseBuiltinIconStore`)
      stripped-vs-unstripped `.text` (`513,516 B`, `d4012b42...`) / `.rodata`
      (`316,404 B`, `031418ca...`) SHA-256 parity all passed.
    - Live on `hongkong` (`emulator-5584`, `com.miui.home` upgraded in-place
      `801031383 -> 801031675`, `os.kei.hyper.home` Release `125001577`,
      `--reload-native --rollback-on-failure`): API 102 `10/10` (`failed=0,
      unknown=0`), live launcher `PID 1241`, `capabilities=0x7ffff3ff`,
      `tombstones` `8 -> 8` (`delta=0`), `crashHits=[]`. Verified live: Pad Dock
      layout & glass, Icon Dimming (`gallery_icon` `0.930x -> 1.000x`) + 1675
      D-class stateful badge & label dimming (`badge_red_bg` `0.878x -> 1.000x`,
      `badge_white_digit` `0.928x -> 1.000x`, `label_text` `0.877x -> 1.000x`,
      0 restart), 64 B 2-line shortcut labels live refresh & restore, Pad
      Recents 4 FPS motion (0 flicker/double-dock), and live fg-only two-tone
      Monet re-bake on mounted Page-2 icons (`#C0C1FF -> #FFAA33 -> #C0C1FF` on
      same `PID 1241`, unchanged `key_monochrome_color=-13750462`, 0 restart,
      `Page2_Lib` `(177.5,180.4,246.8) -> (228.2,158.3,70.5) -> (177.6,180.5,246.9)`).
      Observed OEM behavior boundary: on `1675` Pad Dock mode, unchanged
      `Floating Dock` recent slots do not repaint even on stock
      `key_monochrome_color` changes (`#2E2F42 -> #1B3B2B`) until a recent item
      changes (stock `MonochromeController._refreshIcons` only notifies
      `HomeController`/`AppDrawerController`/folders). `hongkong` was restored
      cleanly to `完美图标补全计划 · HyperOS4.zip`, `night=yes`, `mono=0`,
      `tombstones=8` (`delta=0`). Physical `pandora` and Pad AVD `yingtian`
      were not modified.

- **POCO Launcher (`com.mi.android.globallauncher`) `1383` adaptation**
  (2026-12-30, theoretical):
  Retained pure-native (`hasCode=false`, 0 DEX) `poco-1383`
  (`RELEASE-8.01.03.1383-261207-12101349-R`, `versionCode=801031383`,
  `minSdk=35`, `targetSdk=36`, `compileSdk=36`, MIUI V3.0 signing cert
  `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`, APK
  SHA-256 `c27fe45dbd3cbec863dc0bbf4b61478a7d08b459c35b6e0d7f5761d4b840b9d8`,
  `libapp.so` SHA-256 `59a7512d2b0c4a50695a2a7aa25a5c239302609f8a993a65f4cfad8fdcf88272`,
  `libapp_launcher.so` SHA-256 `6fe7f718ff3fc8b4...`; `libnative_widget_sdk.so`
  `763a808a...` and `libresources_frb.so` `0b6bf8be...` are byte-identical to CN
  `1383`; Manifest preserves `com.miui.home.launcher.Launcher`,
  `com.miui.launcher.wallpaper.palette`, `com.miui.home.action.ICON_CUSTOMIZE`,
  and `:safe_mode`) under `.artifacts/inputs/launchers/poco-1383/`.
  - **Baseline & full 27-resolver oracle audit**:
    Unmodified baseline already passed `26 / 27` resolvers (including
    `monet_selection`, `dock_glass`, `pad_dock`, `pad_recents`, `maml_hd_scale`,
    `wallpaper_reconnect`, and `top_task_guard`) with zero overlap, failing
    closed solely on `small_folder_material`. Cross-checking all `198` resolved
    patch sites against `poco-1383/debug.elf` and CN `1383` confirmed `0`
    false-positive hooks (`1,974 / 1,974` `libapp_launcher.so` PLT relocations
    match CN `1383`, including `setpriority@LIBC` and `pthread_create@LIBC`).
    No changes to `monet_selection_patterns.h` or `dock_glass_patterns.inc`
    were required (`contract_inventory.json` unchanged); also fixed the stale
    6-caller `Should` count (`AppIconBuild` + `PairSubIcon`) in the independent
    `scripts/tests/monet-selection/audit_fixture.py` ABI oracle.
  - **`small_folder_material` adaptation (`small_folder_material_profile.cpp`)**:
    In `poco-1383`, `FolderBackgroundWidget.build` (`0x17ca844`, `0x20c` B)
    retains the sole `defaultIconLoad` (`ldur w1, [x0, #0xf3]` at `+128`) gate
    while `_build1x1Background` (`0x17cb77c`, `0x138` = `312` B) has no direct
    `defaultIconLoad` check, delegating at `+112` to `_getResourceName`
    (`entry + 500`, `0x17cb970`) and branching on `isPocoDefaultTheme`
    (`0x17cb8f8`, `0x78` B) to wrap stock POCO theme layers with
    `scalePocoTheme1x1Layer` (`0x17cb8b4`, `0x44` B). Extended deferred
    short-POCO discovery with `MatchesPocoScaling()` verifying the
    `_buildThemeBackgroundWidget` / `isPocoDefaultTheme` /
    `scalePocoTheme1x1Layer` call graph and dynamic `defaultIconLoad` register
    correspondence without hardcoding field offsets (`p.folderField != 0`,
    `_getResourceName` field distinct from `defaultIconLoad`, explicit dual
    function scan of `_build1x1Background` and `_getResourceName` for absence of
    `defaultIconLoad`), keeping the 1-site patch (`p.background = 0`,
    `static_assert(sizeof(SmallFolderMaterial) == 24)`).
  - **Verification & boundary**:
    `native-host` ASan+UBSan (`23 / 23`), `run_native_resolver_fingerprint.py
    --all-inventory --check-no-overlap` (`47 / 47` targets, `poco-1383`
    `27 / 27` `ok=1`, `0` overlaps, `0` drift on the other 46 targets),
    `native-arm64-bridges` (`10 / 10` Unicorn scripts), 9-build linked ARM64
    `icon-highlight/run.py` (`0344`, `1383`, `poco-0330`–`poco-0346`,
    `poco-1383`: `242` highlight checks/fixture, `108` linked small-folder
    bridge cases, `16 / 16` `poco-1383` rejection mutations + positive
    `folderField` relocation proof `0x107 -> 0x10b`), `launcher-labels/run.py`
    (`1383` + `poco-1383`: `2,976` source + `2,976` linked ARM64 cases),
    `dock-glass/verify_fixture_oracle.py`, `monet-selection/audit_fixture.py`,
    `carousel_idle`/`pad_dock`/`wave3` C++ fixture suites, focused JVM suites
    (`desktop-state`, `desktop-materials`, `coloros-dark`, `ai-hd-icon`),
    `:app:assembleRelease` (`lintVitalRelease`, `minifyReleaseWithR8`,
    `verifyReleaseBuiltinIconStore`) stripped-vs-unstripped
    `libkeihome_hyos_lsp.so` `.text` (`501,404 B`, `257de902...`) / `.rodata`
    (`299,684 B`, `87a976c9...`) SHA-256 parity, and `hongkong` (`emulator-5584`)
    in-place Release deployment (`125001563 -> 125001564`, `10 / 10` observed
    API 102 hot reloads, `--reload-native` PID `1727`,
    `capabilities=0x7ffff3ff`, `newTombstones=[]`, `crashHits=[]`) all passed.
    Live execution on a physical Global ROM device running POCO Launcher `1383`
    was not performed (theoretical offline + CN Phone AVD regression boundary);
    physical `pandora` remained untouched.

- **POCO Launcher (`com.mi.android.globallauncher`) `0330`–`0346` adaptation**
  (2026-12-28, theoretical):
  Retained six pure-native (`hasCode=false`, 0 DEX) POCO Launcher builds under
  `.artifacts/inputs/launchers/poco-{0330,0338,0339,0343,0344,0346}/`, all
  sharing the MIUI V3.0 signing certificate
  (`c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`),
  `minSdk=35`, `targetSdk=36`, main Activity `com.miui.home.launcher.Launcher`,
  `WallpaperPaletteProvider` authority `com.miui.launcher.wallpaper.palette`,
  `com.miui.home.action.ICON_CUSTOMIZE`, and `:safe_mode` subprocess:
  - `poco-0330`: `RELEASE-8.01.03.330-261102-11251009-R` (`801030330`, APK `1463d2d9...`, `libapp.so` `86e606f8...`)
  - `poco-0338`: `RELEASE-8.01.03.338-261102-11302146-R` (`801030338`, APK `72725009...`, `libapp.so` `c8250802...`)
  - `poco-0339`: `RELEASE-8.01.03.339-261102-12031004-R` (`801030339`, APK `2398f89a...`, `libapp.so` `0a835d33...`)
  - `poco-0343`: `RELEASE-8.01.03.343-261102-12081005-R` (`801030343`, APK `6695ce82...`, `libapp.so` `f61f8a12...`)
  - `poco-0344`: `RELEASE-8.01.03.344-261102-12111435-R` (`801030344`, APK `6069d2a0...`, `libapp.so` `5c97cf1f...`)
  - `poco-0346`: `RELEASE-8.01.03.346-261102-12111725-R` (`801030346`, APK `e42561ae...`, `libapp.so` `a10c32f0...`)
  - **Scope, cross-process & security integration**:
    Added `com.mi.android.globallauncher` to `META-INF/xposed/scope.list` and
    introduced single-authority `SupportedLaunchers` accepting installed+enabled
    launchers via a single `GET_SIGNING_CERTIFICATES` read: read-only system
    preinstalls (`FLAG_SYSTEM` without `FLAG_UPDATED_SYSTEM_APP`) are admitted
    directly, while `/data/app/` packages (both `FLAG_UPDATED_SYSTEM_APP`
    updates and sideloaded user APKs such as official CN `com.miui.home` on
    Global POCO ROMs) must present a single `apkContentsSigners` certificate
    matching Xiaomi MIUI V3.0 (`c9009d01...49025`) or the device's `"android"`
    platform certificate via direct SHA-256 byte comparison. Avoiding
    `PackageManager.checkSignatures` prevents `compareSignatures` hook bypasses
    (while noting that a ROM/module disabling APK digest verification itself
    remains outside app-layer control). Active-launcher resolution prioritizes
    verified default Home, then a single granted launcher in LSPosed scope when
    default Home is unset/`"android"`/3rd-party, then `com.miui.home` before
    POCO; static scope planning and UI focus exclusively on the active launcher
    so dual-preinstalled CN devices and Global+CN-sideloaded devices never nag
    for the unused sibling (while disambiguating `($pkg)` in Scope and surfacing
    `launcherPackage` in Environment & versions). `NativeMonetSocketBroker`
    authenticates callers via a single-snapshot lookup in the foreground
    `currentUser` context with exact `"$expectedPackage\0"` cmdline binding,
    silently rejects dormant trusted sibling or background-user polling without
    poisoning `lastFailure`/`lastOutcome`, distinguishes transient PM errors as
    `STATUS_BUSY`, and blocks cross-package ping-pong preemption under 3rd-party
    default Home. `SystemServerProfile.snapshotListeners` converges
    multi-launcher listeners per user onto the active launcher when registered;
    `MonetColorMonitor` tracks `ACTION_PREFERRED_ACTIVITY_CHANGED` across users
    (`UserHandle.ALL` with per-user `lastHome` tracking) to refresh
    `LauncherAppsDispatchCoordinator`'s lock-free per-user snapshot and broker
    sync; `LauncherTaskReturn` authenticates the restored task by `target.uid`;
    `SystemUiGestureHandle` offloads task queries and signature checks to a
    bounded daemon worker (`systemClassLoader`, drained on retirement's
    background thread against the full retirement deadline with zero main-thread
    blocking) using per-package single-slot immutable `(packageName, uid,
    sourceDir)` caching and generation-gated task queries; and C++
    `LauncherProcessName()` unifies `monet_policy_server.cpp`,
    `maml_zip_release_hooks.cpp`, `wallpaper_reconnect_hooks.cpp`, and
    `keihome_hyos_native_hook.cpp` with 64B cmdline parsing (strictly rejecting
    `:safe_mode`) and positive-only PID caching.
  - **Native resolver gaps closed**:
    Unmodified baseline already passed 24/26 resolvers on all six POCO builds
    (`MamlHdScale` is `1383+`-only, matching CN `0344`). Closed the remaining
    two:
    1. `small_folder_material`: POCO `0330`–`0346` AOT-folded `_build1x1Background`
       into a 264B delegate straight to adjacent `_getResourceName` (`entry +
       264`) without an `isUseDefaultIcon` branch, while `FolderBackgroundWidget.build`
       (`+128`) retains the sole `defaultIconLoad` gate (`+364` returns glass
       directly when `true`). Added deferred `poco03xx1x1` discovery verifying
       `entry + 264` prologue, `Inst|find`, `folderField` load, and absence of
       `defaultIconLoad` across both functions (`p.background = 0`, 1-site
       patch in `small_folder_material.cpp`, `static_assert(sizeof == 24)`).
    2. `monet_selection`: added only `poco-0344` to `contract_inventory.json`
       (`monet_selection_patterns.h` `+288` lines), generalizing zero-delta to
       held-out `poco-0346`; all six POCO builds added to `fixture_inventory.json`.
  - **Verification & boundary**:
    All 22 ASan+UBSan host C++ suites, 45-target `run_native_resolver_fingerprint.py --all-inventory`
    (18/18 `ok=1` on all 6 POCO builds), 8-build linked ARM64 Unicorn
    `icon-highlight/run.py` (`small_folder` `admitted=true`, `12` linked bridge
    cases, delegate `folderField` tamper & `defaultIconLoad` injection negative
    checks across `0344`, `1383`, and `poco-0330`–`poco-0346`), full offline JVM
    unit tests + `:app:assembleRelease` (`lintVitalRelease`, `minifyReleaseWithR8`,
    `verifyReleaseBuiltinIconStore`), stripped-vs-unstripped `.text` (`488,852B`,
    `1cc2de35...`) / `.rodata` (`299,172B`, `0e5462bf...`) SHA-256 parity, and
    dual-AVD `--reload-native` deployments (`125001516 -> 125001517`: `yingtian`
    `8/8`, PID `17254`, `capabilities=0x587ff317`; `hongkong` `9/9`, PID `18436`,
    `capabilities=0x7dfff3ff`; `tombstones_added=[]`, `crash_len=0`) all passed.
    Live execution on a physical Global ROM device running POCO Launcher was not
    performed (theoretical offline + CN Phone/Pad regression boundary); physical
    `pandora` remained untouched.

- **HyperOS `OS4.0.100.4` unified update — 1052** (2026-12-28),
  `RELEASE-8.01.03.1052-261123-12221900-R` (`versionCode=801031052`,
  extracted from `hongkong-ota_full-OS4.0.100.4.XFRCNXM-user-17.0-c537be2b6a.zip`,
  APK SHA-256 `6c278d2a4e46eaa70f63357e25f1cf2a3d4df4475bdd9d5a4669beedd387a98f`,
  `libapp.so` SHA-256 `bea1604a30750ffbb69187805bac025cf1031ccf16308b2019ad589562564b50`,
  V3.0 signing cert continuous with `1036`). Runtime audit of `OS4.0.100.4`:
  `hyos_spawner` (`9f87b291...`) and `/system_ext/lib64/librust_maml_sdk.so`
  (`e7130121...`, `maml_zip_share` + `VerifyMamlZipReleaseCandidate` pass) are
  byte-identical to `OS4.0.100.1`; `libhyper_os_flutter.so` (`3.38.3-mi-1.17.32`,
  `62b82158...`) keeps the exact file size (65 B diff) and `.rela.plt` `madvise`
  slot (`0x1223b50`); `MIUIThemeManager` is `11.6.7.0` (already adapted);
  `libapp_launcher.so` (`085f3962...`) and `libresources_frb.so` (`4df3ec98...`)
  retain `setpriority`/`prctl`/`free` PLT slots and pass `wallpaper_reconnect`
  and `top_task_guard` (`0x9cc4c0`).
  Unmodified baseline resolution reproduced the user-reported `0x5dffbf56`
  capability gap 1:1 on `1052/libapp.so`, failing closed on four resolvers:
  1. `dock_glass`: `RecentsRenderMount` (`RenderObjectElement.mount`, 264 B)
     combined 12-bit `ADD` + two 32-bit `MOVZ+MOVK` GDT dispatches (`2+4+4`,
     bias `0x1000c` crossed 65,536). Added `1052` to `dock-glass/fixtures.json`
     (`dock_glass_patterns.inc` `+19` lines, 1 variant; `dock_glass_profile.cpp`
     unchanged).
  2. `recents_white_backing`: `IconComposer.applyStyle` moved `whiteBacking` to
     the first named-parameter slot (`-0x28`) with one intervening `movz x2, #0`
     between `add x3, x22, #0x20` and `stur x3, [x29, #-0x28]`. Extended
     `MatchApplyStyleAt` Step 3 to accept 0 or 1 intervening `movz xK, #imm`
     (`K < 16 && K != RegRt(w0)`) while preserving the tight final-slot outer
     loop bound (`at + 8 <= first_bl - 8`) and adding positive/negative tests.
  3. `monet_image_recovery`: `UninstallAppHelper._buildShortCutDoBoomAnim`
     folded a closure pool load from 4 words (`ADD+ADD+LDP+BLR`) to 3 words
     (`ADD+LDP+BLR`), shifting `clone_call` by `-4 B` (`0x30c`). Replaced the
     fixed `-0xec` generator offset with a bounded structural `b.ne -> movn x17;
     ldr x2, [x29, x17]` anchor (`monet_image_recovery_patterns.h` `+2` lines;
     `monet_image_recovery_resolver.cpp` unchanged).
  4. `monet_selection`: 3 root roles (`FolderBuild`/`FolderFallback`/`LoadIcon`)
     and 12 transitive dependency roles drifted in allocator/CID/codegen shapes;
     added `1052` to `contract_inventory.json` and `fixture_inventory.json`
     (`monet_selection_patterns.h` `+881` lines; `monet_tint_variants.h`
     byte-identical; `selection_profile.cpp` unchanged).
  Offline ASan+UBSan (all 22 `native-host` suites + 39-target fingerprint matrix
  with 18/18 `1052` resolvers green), Dock/Labels/SmallFolder/PadDock/PadRecents/
  CarouselIdle/TransitionBlur/Wave2B/Wave3/TopTaskGuard/RecentsWB real-ELF tests,
  Monet selection/tint/image-recovery host + Unicorn ARM64 emulation,
  `desktop-state` JVM tests, and `:app:assembleRelease` stripped-vs-unstripped
  `.text` (`487,604 B`) / `.rodata` (`296,580 B`) SHA-256 parity all passed.
  Live device acceptance on an `OS4.0.100.4` + `Home 1052` handset was not run
  (managed AVDs stay on `OS4.0.100.1` / `Home 1383` and `Home 1032`).
- **Mainline feature baseline — 1383** (2026-12-21),
  `RELEASE-8.01.03.1383-261207-12101349-R` (`versionCode=801031383`). See the
  [1036 to 1383 full delta teardown](launcher-1383-delta.md) and
  [1383 adaptation, hongkong acceptance, and feature opportunities](launcher-1383-compatibility.md).
- **Old-channel `03xx` update — 0344** (2026-12-28),
  `RELEASE-8.01.03.344-261102-12221729-R` (`versionCode=801030344`,
  APK SHA-256 `809544c397b48eeba576931706f7c959ba708d7831ae73dc44d91cf53e8b88fa`,
  `libapp.so` SHA-256 `db5543d475d6593a...`, V3.0 signing cert continuous with
  `0343`). `libapp_launcher.so` and `libnative_widget_sdk.so` are byte-identical
  to `0343`; `libresources_frb.so` (`f31d90437b357cee...`, `1.38.5 -> 1.38.6`)
  retains `setpriority` (`R_AARCH64_JUMP_SLOT`) and `theme-frb` strings.
  Unmodified baseline resolution passed 23/25 resolvers and failed closed only
  on `dock_glass` (4 roles drifted by `+2` Dart CIDs / negative 12-bit GDT bias
  in `RecentsEligibility`, `GlassDiagnosticInterpolate`, `GlassStatelessBuild`,
  and `RecentsRenderMount`) and `monet_selection` (`FolderBuild`/`LoadIcon`
  GDT/CID shifts and child body sizes, while the independent ABI audit passed
  unchanged). Adding tight contextual CID / `SUB x30` masks in
  `scripts/tests/dock-glass/generate_patterns.py` shrank
  `app/src/main/cpp/dock_glass_patterns.inc` by 491 lines (`148 -> 133`
  variants, `Outer` unchanged at 4) with zero changes to `dock_glass_profile.cpp`
  or `selection_profile.cpp`; regenerating `monet_selection_patterns.h` added
  `+13` patterns / `+104` bodies / `+681` edges with zero diff in
  `monet_tint_variants.h` and `monet_image_recovery_patterns.h`. Offline host
  ASan+UBSan, 24-build zero-drift fingerprint checks, 180-interval zero-overlap
  proof, Release APK `.text`/`.rodata` SHA-256 parity, and linked ARM64 Unicorn
  emulation all passed; live device acceptance on a `0344` handset remains
  pending (offline-only boundary).

HyperOS 4.1 (`OS4.0.100.1`, Android 17 / API 37) Phone + Pad AVDs ship unified
fixture **1032** (`RELEASE-8.01.03.1032-261123-12102056-R`), extending shared
native support (excluding Phone-only Dock injection and Search Capsule) to
unified HyperOS 4 Pad launchers while keeping legacy `pad-5490` fail-closed.
See the [HyperOS 4.1 & 1032 Phone/Pad compatibility record](launcher-1032-hyperos41-compatibility.md).

The latest Phone fixture is **1036** (2026-12-15),
`RELEASE-8.01.03.1036-261123-12141725-R`, bringing the retained Phone inventory
to 21 builds. See the [1029 to 1036 comparison](launcher-1036-delta.md) and
[1036 adaptation and pandora acceptance](launcher-1036-compatibility.md).

The preceding Phone fixture was **1029** (2026-12-12), bringing the Phone inventory
to 20 builds. See the [0343 to 1029 comparison](launcher-1029-delta.md) and
[1029 resolver, performance and pandora results](launcher-1029-compatibility.md).

The preceding Phone fixtures (2026-12-12) were **0339 and 0343**, bringing the
retained Phone inventory to 19 builds. The [0339 and 0343 compatibility record](launcher-0339-0343-compatibility.md)
covers the new Recents instruction pattern and both in-place pandora updates.

The 2026-12-10 Phone fixture was **0338**. The [0338 compatibility record](launcher-0338-compatibility.md)
covers changes to Monet selection, `RawImage` recovery, and Dock Glass. The
0338 evidence includes offline checks and an in-place pandora update with
verified native initialization and visible folder, Dock, and search materials.

The 2026-12-04 Phone fixture was **0330**,
`RELEASE-8.01.03.330-261102-11241730-R`. The
[0330 compatibility record](launcher-0330-compatibility.md) extends the retained
Phone inventory to 16 builds, adds `0330` contracts to Monet selection and
`RawImage` recovery, deduplicates `FindRoles` candidate counting by `(pc, role)`,
normalizes 3 pool-load immediates on `AospMarqueeText` resident-wrapper labels,
supports `MOVK x17` widening in Dock/host-style dispatch generators, and
records in-place physical Xiaomi 17 Pro acceptance (`capabilities=0x33ff`).

The previous added Phone fixture (2026-12-01) was **0311**,
`RELEASE-8.01.03.311-261102-11302004-R`. The
[0311 compatibility record](launcher-0311-compatibility.md) extended the retained
Phone inventory to 15 builds, added the `IconComposer.applyStyle` callee delta in
Monet selection, verified remaining native roles and linked ARM64 bridges, and
recorded in-place physical Xiaomi 17 Pro acceptance (`0x1FF`).

The previous added Phone fixture (2026-11-28) is **9263**,
`RELEASE-8.01.02.9263-261013-11192009-R`. The
[9263 compatibility record](launcher-9263-compatibility.md) extends the retained
Phone inventory to 14 builds, adds the single `FolderFallback` callee delta in
Monet selection, and verifies all remaining native roles and linked ARM64 bridges
unchanged.

Current HyperOS Phone AVD baseline (2026-11-19) is **0308**,
`RELEASE-8.01.03.308-261102-11171006-R`. The
[0308 compatibility record](launcher-0308-compatibility.md) covers the shared
configuration graph, label rendering, Dock, Search and Monet on the new branch.

The previous Phone baseline was **9261**,
`RELEASE-8.01.02.9261-261013-11142146-R`. The
[9261 compatibility record](launcher-9261-compatibility.md) covers changes to
the native resolver, resident scrolling labels, and the Dock and Search
material capability checks.

The [9259 acceptance](launcher-9259-compatibility.md) adds an eleventh runtime
fixture without changing the nine input contract-generation set. Both 9258 and
9259 remain held-out inputs. The existing production resolver passed the targeted
Monet, Dock, material, label and highlight regressions, followed by an in-place
9259 AVD update and live palette, folder, recents and application-return checks.

The [9258 follow-up](launcher-9258-compatibility.md) extends the runtime fixture
inventory to ten versions. Production contracts remain generated from the nine
reviewed inputs through 9248, with 9258 held out to verify dynamic discovery.

This checkpoint adds the user's three newer launcher APKs to the two existing
fixtures. All five are ARM64 Flutter/Rust launchers with no DEX payload. These
contracts therefore use mapped native instructions; the separate Themes APK
import/apply contract continues to use DexKit.

## Source fixtures

The [9248 follow-up](launcher-9248-compatibility.md) extends the retained
Phone fixture inventory to nine versions: 7722, 8593, 8602, 8604, 8607, 9209,
9226, 9239 and 9248. Its identity and acceptance boundaries are documented
separately; the original five-version results below remain historical evidence.

The [9239 follow-up](launcher-9239-compatibility.md) extends the Phone regression
set to seven fixtures and records an actual temporary 9239 AVD upgrade, current
shipping-payload tests and restoration separately from host-only evidence.

The later [8604 follow-up](launcher-8604-compatibility.md) extends this historical
five-fixture checkpoint with the reported 8604 binary, additional native
contracts and a separate Phone AVD acceptance/restoration record.

The original APKs and extracted libraries live outside version control under
`.artifacts/inputs/launchers/<build>/`. The three newly supplied APKs were moved
from Downloads to `launcher.apk` in those directories without changing bytes.
Each new directory has `provenance.json`, four extracted native libraries and
the decompressed debug-data oracle. Source filenames, version metadata and
every extracted library's SHA256 are recorded in
`.artifacts/research/launcher-matrix-20261104/inputs.json`.

| Home build | APK versionCode | libapp.so SHA256 |
| --- | ---: | --- |
| 7722 | existing baseline | `fb8b1f91eba2d9c43875f49bbded70cca462be341fc379b9864e7c6136d6e463` |
| 8593 | 801028593 | `68f62bbd0a73ae0096c27a4cb4bf1789a4452220510a05c658a3968fa38f470d` |
| 8602 | 801028602 | `5030b84065cfbacd2db0a92f3af284a9bf71d592c05ba06b9292b7d004849610` |
| 8604 | 801028604 | `1adaa4466d8516c14174a36814948c03f70579090468f7d40937156e05b87b20` |
| 9209 | 801029209 | `5d9c0106f8fe72170dac888ba992371f2c9560aed9358e01f7c8b799f317627b` |
| 9226 | 801029226 | `a981d774576e1d3b0ab925305346c7a2c9900b831e11299c53ebba9541cd5f0a` |

These identities authenticate research inputs. Production does not select a
profile by version, hash, symbol name or an absolute-address table. Unknown or
ambiguous instruction/call graphs leave the corresponding capability inactive.

## Changes required by the newer binaries

**Labels.** The newer title-line getter inlines its configuration lookup and
the reactive grid field moved. Resolution authenticates the inlined/native
getter relationship, derives the actual field and locates the correct return
tail. Expanded item-event and grid-observer instruction shapes are reviewed
separately. The native page-visibility predicate gained a landscape condition;
its shared tail is found uniquely in a bounded range. The complete native
predicate still decides visibility. The existing GC-safe page Stack/TickerMode
bridge, prefix-aware width decision and one-callback title refresh remain in use.

**Monochrome selection.** 8602 already needs additional dependency shapes.
9209/9226 replace the legacy icon-query closure with desktop-cache and preview
paths. Both new callers must be present and supply the same live package String;
partial or mixed families are rejected. Exact root-caller counts are
2/2/2/2 for the legacy Has/Should/Update/Resource graph and 2/3/2/1 for the cache
graph. Every direct site must belong to an authenticated body.

The update callback's object-pool slot also moved far from the controller type
and factory. Resolution derives it from Init's actual closure-allocation edge,
checks distinct bounded slots and rechecks their load instructions at publication.
The unchanged leaf bridge checks both live Function entry points on every enabled
call. Candidate addresses and candidate contracts have separate bounds, allowing
several relocated body contracts for one address without increasing the
128-address search budget.

**Monet tint.** The foreground/background widgets have new complete instruction
shapes and the render filter field moved. The resolver follows the authenticated
closure captures to discover the filter pool operand and cross-checks its other
consumer, getter, setter, equality and allocator graph. Object-field changes are
reviewed shapes rather than generally masked immediates.

**Image ownership.** RenderImage's image/debug fields and allocation size changed
together. The setter, update, create and disposal bodies must agree with the
decoded allocator size. The Image type test is no longer adjacent to its allocator:
an authenticated cast-to-clone caller now provides an inline CID check and the
actual nullable cast target. Both must agree with the Image allocator. Frame
spills, backing/disposed fields, disposal calls and patch-interior rejection
remain independently checked. Positive CID relocation tests include a carry
between the allocator's MOVZ and MOVK halves.

Material/highlight and the framework monochrome gate already resolve all three
new inputs; their existing contracts required no relaxation.

## Host evidence

All six production resolvers pass on all five fixtures. Evidence is under
`.artifacts/research/launcher-matrix-20261104/`:

| Suite | Verification |
| --- | --- |
| Labels | 1,350 linked production ARM64 cases; all five profile/rejection checks |
| Monochrome selection | 79 checks on each legacy fixture, 80 on each cache fixture; independent symbol/Capstone ABI audit; 1,445 native bridge assertions |
| Monet tint | 17 rejected structural mutations and 69 ARM64 cases per fixture |
| Image recovery | 8 positive and 63 rejected profiles plus 54 ARM64 cases per fixture; complete native builds with tracing both off and on |
| Material/highlight | 242 resolver checks per fixture, 1,440 patched and 1,120 bypass executions per fixture; 945 exact-patch assertions |
| Monochrome gate | 40 checks per fixture, including relocation and ambiguity |
| Wallpaper reconnect (`libapp_launcher.so`) | 13/13 Phone (`8602`–`0308`) and Pad (`pad-5490`) fixtures resolved uniquely with dynamic offset extraction (`0x10`/`0xd5`/`0x101`/`0x38`), negative mutation rejections, and 10 retry/lazy-rebind state-machine tests (`app/src/test/cpp/wallpaper_reconnect_test.cpp`) |

The standalone instruction suites stub Dart callees or use synthetic roots.
They do not execute Dart GC or establish rendering on the three newer launchers.
The selection resolver's first optimized host scans were approximately 0.25 s;
these are host measurements, not Android startup or frame-time measurements.

Generators reproduce reviewed shapes from external fixture/debug-data inputs:

- `scripts/tests/launcher-labels/generate_variants.py` (9209 and 9226).
- `scripts/tests/monet-tint/generate_variants.py` (9209 and 9226).
- `scripts/tests/monet-selection/generate_contracts.py` (all five).
- `scripts/tests/monet-image-recovery/generate_contracts.py` (all five).

All suite CLIs accept repeatable fixture/library arguments or an image list;
`icon-highlight/run.py` now accepts any nonempty image list. Use the same ordered
five-fixture inputs when regenerating the complete production headers. See each
suite's README/help for compiler, NDK, Python and payload arguments.

## Live AVD acceptance

After the host checks, the user authorized launcher version changes on the
rooted/core-patched HyperOS AVD (`emulator-5580`). Home 8602, 9209 and 9226 were
each installed with `adb install -r -d`, keeping package data. No launcher update
was uninstalled and no package data was cleared or restored. Each installed APK's
SHA256 and the loaded native library identity matched its source fixture.

| Home | Six native roles | Live label ACK and display | Monet and light/dark |
| --- | --- | --- | --- |
| 8593 | Passed before/after version changes | Native, two-line and marquee checked | Passed |
| 8602 | Passed | Two-line and marquee passed | Passed |
| 9209 | Passed | Two-line and marquee passed | Passed |
| 9226 | Passed | Two-line and marquee passed | Passed |

The new runs exercised existing installed icons, cached title invalidation,
two-line wrapping, marquee, native selection/tint and image ownership during
Monet and configuration changes. Native revisions matched their acknowledgements.
The launcher identity remained stable during each version's interaction flow;
package replacement itself creates a new launcher process. System-server stayed
PID 8812/start 2684, and SystemUI PID 9696/start 3609 throughout.

Home 8593 was then restored by overlaying the exact original APK, SHA256
`a53ab31d3ca08ff16267385972d8c208176537964034256592dae132848b810c`.
The restored process resolved all six native roles again and automatically
received the saved marquee preference. Final settings retain Chinese, dark mode,
Classic ART+, marquee and Monet off.

Two bounded Release weather-page traces, after visiting long-title pages, verify
that offscreen marquee does not drive continuous rendering:

| Home | Approximate guest CPU, one core | Frames / about 12 seconds | App Deadline Missed |
| --- | ---: | ---: | ---: |
| 8593 | 3.07% | 10 | 0 |
| 9226 | 1.70% | 8 | 0 |

The native clock retains its legitimate updates. These are separate AVD samples,
not a paired speedup claim or physical power/frame-rate measurements. Resolver
work runs at native library activation; the render and selection bridges add no
per-frame scanning, C callback or polling timer.

Exact release/installed identities and final state live in
`.artifacts/research/launcher-matrix-20261104/acceptance.json`. The `live/` directory
contains each version's activation/flow receipts, native ACKs, UI trees and
screenshots, plus `original-state.json` proving restoration. Perfetto traces,
starting screenshots and reports are under `performance/`.

All device work in this checkpoint used that AVD. Physical-device acceptance is
separate.
