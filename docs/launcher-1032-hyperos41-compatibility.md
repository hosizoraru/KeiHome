# HyperOS 4.1 (`OS4.0.100.1`) & Unified `1032` Phone/Pad Compatibility

## Scope & Verified Targets

- **Phone AVD (`emulator-5584`, `KeiOS_HyperOS4_Phone_100_QA`)**:
  - Model: Xiaomi 18 Pro (`hongkong` / `M610BB`), `OS4.0.100.1.XFRCNXM`, Android 17 / API 37, `1120×2436 @ 480 dpi`
  - Hosts: Home `RELEASE-8.01.03.1032-261123-12102056-R` (`801031032`), Themes `11.6.5.0` (`11650`), SystemUI `17.03.260226.r`, SecurityCenter `14.2.1-261211.0.1`, LSPosed `2.2.2-log (7976)`
- **Pad AVD (`emulator-5582`, `KeiOS_HyperOS4_Pad`)**:
  - Model: Xiaomi Pad 9 Pro Max (`yingtian` / `M367FC`), `OS4.0.100.1.XBMCNXM`, Android 17 / API 37, `2272×3408 @ 400 dpi`
  - Hosts: Home `RELEASE-8.01.03.1032-261123-12102056-R` (`801031032`, **byte-for-byte identical APK** to Phone, SHA-256 `e441f9cc6f743c7b53060957bd2aafc525e4c183f25848138d79cf4e1659ff84`), ThemesPad `91.3.0.0-HD` (`91300`), SystemUI `17.03.260226.r`, SecurityCenter `14.2.1-261211.0.1.pad`, LSPosed `2.2.2-log (7976)`
- Shared `librust_maml_sdk.so` SHA-256 on both AVDs: `e7130121084dba31879bb5553a2285b5d2121e0ed808e2b16cb47f08f39fde82`.
- Archived `1032` fixture under `.artifacts/inputs/launchers/1032/` (22nd retained launcher fixture); research APKs and deployment receipts under `.artifacts/research/hyperos-4.0.100.1/`.

## Host & Native Audit Findings

1. **Java / DEX contracts across Android 17 (API 37) hosts remain intact**:
   - Verified via DexSQL on pulled `4.0.100.1` Phone & Pad APKs/jars and live LSPosed logs across all 8 scopes (`system`, `com.miui.home`, `com.android.thememanager`, `com.android.systemui`, `com.android.intentresolver`, `com.miui.securitycenter`, `com.android.settings`, `tv.danmaku.bili`).
   - `Themes-11650.apk` (Phone) and `ThemesPad-91300.apk` (Pad HD) expose identical `IThemePCService$Stub.onTransact` opcodes (`importResource=2`, `getLocalResources=5`, `deleteResources=6`) and `ThemePCService$1.deleteResources`; all 13 `ThemeImportProfile` roles resolve cleanly on both devices.
   - `MiuiSystemUI` (`17.03.260226.r`) and `MIUISecurityCenter` (`14.2.1`) install all icon, folded-notification, status-bar, Super Island, splash, Control Center (`24/24` + `3/3` + `6/6` + `4/4`), and sidebar (`2 binds`) hooks cleanly.
2. **Two `1032`-specific native contract deltas fixed**:
   - **`INDEPENDENT_TITLES` (`launcher_label_profile.cpp`)**: `1032` already had `GridController.titleHeight` inlined (`+0xc`) before `DragOverlayMarker.isFromHotseat` was removed (`-0xc`) in `1036`, shifting `app_shadow` (`0x16ff3d4`), `folder_gate` (`0x17297fc`), and `folder_shadow` (`0x1729a44`) by `+0xc` relative to `p.builder`. Replaced fixed `+0x2f0 / +0x2e8 / +0x404 / +0x3f4` offsets with a strictly-unique bounded scan over `[line_call, p.builder + 0x380)` verifying exact CFG `app_join == app_gate + 0x10c`.
   - **`MONET` (`monet_selection_patterns.h`)**: Added `1032` to `scripts/tests/monet-selection/{contract_inventory,fixture_inventory}.json` and regenerated `monet_selection_patterns.h` for the single `FolderPreviewIcon._buildFallbackIcon` anonymous helper variant (`edge[321]` word 22: `mov x6, x22` instead of `add x6, x22, #0x20`).
3. **Unified HyperOS 4 Pad launcher support (`keihome_hyos_native_hook.cpp`, `monet_hooks.cpp`, `launcher_glass_material_hooks.{h,cpp}`)**:
   - Replaced the blanket `IsTabletLauncherDevice()` short-circuit with surgical Pad gating:
     - Enables `InstallMamlZipRelease()` (`MAML_ZIP_SHARE` + share-verified `MAML_ZIP_RELEASE`) on Pad.
     - Runs shared `libapp.so` Dart hooks on unified HyperOS 4 Pad builds (`MONET`, `THEME_MATERIALS`, `LABELS`, `APPEARANCE`, `INDEPENDENT_TITLES`, `GLASS` via shared `_DockGlassWidgetState.build`, `ICON_DIMMING`, `LABEL_BADGE_DIMMING`, `RECENTS_WHITE_BACKING`, `FOLDER_BLUR`, `DRAWER_BLUR`, `DRAWER_IDLE`, `CAROUSEL_IDLE`, `MAML_ICON_UPDATE`).
     - Skips ONLY Phone-only `PrepareDockGlassForVerifiedImage` / `InstallPreparedDockGlass` (preserving Pad's native floating glass Dock `_HotseatLayerPadState` / `_DockBackgroundViewState`) and passes `include_search_capsule = !tablet` to `PrepareLauncherGlassMaterialForVerifiedImage` (omitting Phone-only Search Capsule `GLASS_PAIR`).
     - Gates `TryInstallMonochromeGatePatch` on tablets behind `monet_ready` so legacy `pad-5490` stays 100% untouched/fail-closed.
4. **AVD tooling & Pad copy polish**:
   - Added `emulator-5584` (`KeiOS_HyperOS4_Phone_100_QA`) to `scripts/hyperos_avd_health.py`, enabled `--reload-native` on managed Pad AVDs in `scripts/deploy-hyperos-avd.py`, and fixed remote `date` quoting in `deploy-hyperos-avd.py`.
   - Changed `polish_about_device` in `values-zh-rCN/icon_pack_settings.xml` from `手机机型` to `设备机型` so Pad displays accurate hardware labeling.

## Verification Receipts (`versionCode=123001448`, KeiOS Release)

- **Host / Offline**:
  - `test_monet_readiness.cpp` (ASan/UBSan `-Wall -Wextra -Werror`): 112/112 passed (including unified tablet vs legacy tablet gating).
  - `launcher_label_profile_test.cpp` (ASan/UBSan `-Wall -Wextra -Werror`): 22/22 fixtures passed (`7722`–`0343`, `1029`, `1032`, `1036`).
  - `run_native_resolver_fingerprint.py`: `1032` & `1036` all resolvers `ok=1`; `pad-5490` strictly fail-closed.
  - `scripts/tests/monet-selection/run.py` on `1029`/`1032`/`1036`: `"passed": true`.
  - Release `.text` SHA-256 parity between unstripped `mergeReleaseNativeLibs` and packaged stripped APK `libkeihome_hyos_lsp.so`: exact match (`9ca358b77cdec2b0f8a99513d479b2dfc6b489128bc2e52e8bc858362bb27e41`).
  - `scripts/tests/test_avd_health.py` & `test_deploy_hyperos_avd.py`: 47/47 passed.
- **Phone AVD (`emulator-5584`, `.artifacts/research/hyperos-4.0.100.1/deploy-phone/`)**:
  - In-place upgrade `123001447 -> 123001448`, API 102 Java hot reload `9/9` succeeded (`0` failed; `system_server` PID `9626` & `com.android.systemui` PID `10540` unchanged).
  - `--reload-native`: new `com.miui.home` PID `30212` (`hyos_spawner` `26464`), `0` new tombstones/crashes; runtime status **`state=READY caps=0x3fffff`** (all 22/22 capabilities, including lazy-loaded `librust_maml_sdk.so` share-verified release & directory share).
  - Visual QA verified Status, Runtime Status, Desktop, and Environment Details (`Android 17 · API 37`, `Rust 3.9.0`, `Flutter 3.38.3-mi-1.17.32`, `Home 1032`).
- **Pad AVD (`emulator-5582`, `.artifacts/research/hyperos-4.0.100.1/deploy-pad/`)**:
  - In-place upgrade `123001447 -> 123001448`, API 102 Java hot reload `9/9` succeeded (`0` failed; `system_server` PID `11290` & `com.android.systemui` PID `12942` unchanged).
  - `--reload-native`: new `com.miui.home` PID `24022` (`hyos_spawner` `21680`), `0` new tombstones/crashes; runtime status **`state=READY caps=0x3fff17`** (18/22 shared capabilities; Phone-only `DOCK | DOCK_LAYOUT | GLASS_PAIR | DOCK_HORIZONTAL_PADDING` omitted).
  - Live visual & quantitative QA on Pad Home screen:
    - Native floating glass Dock intact; toggling `Dock 质感` (`GLASS`) between Dark and Light produced a clean `+29..+30 RGB` brightness shift across the Dock glass bar and divider without restarting the launcher.
    - Toggling `应用名称颜色` (`INDEPENDENT_TITLES`) switched app titles dark while keeping folder title (`系统工具`) light without restarting the launcher.
    - Restored all settings to follow system and returned both AVDs to Home.
