# HyperOS AI HD Icons (`support_ai_hd_icon` / `icon_isr`)

This document records the verified HyperOS 4 AI HD Icon pipeline and KeiHome's implementation across `system_server`, `com.android.thememanager`, the icon-pack preparation pipeline, and the KeiHome UI.

## Verified OEM Contract

Audited against live ROM artifacts from `pandora` (Xiaomi 17 Pro, SM8850, `OS4.0.10.0`, `ThemeManager 11.6.2.2`, `11.6.7.0`, and `11.6.7.1`), `hongkong` (Phone AVD, SM8950, `OS4.0.100.1`, `ThemeManager 11.6.5.0` -> `11.6.7.0` -> `11.6.7.1`), and `yingtian` (Pad AVD, XRING O3, `OS4.0.100.1`, `ThemesPad 91.3.0.0-HD`).

1. **Single system feature gate**:
   - `ThemeManager` (`MiuiAiHdIconUtils.f7l8(Context)`), `miui.content.res.IconCustomizer.isAiHdIconSupported()`, and `PackageManagerServiceImpl` all query `miui.os.HyperOSCustFeatureResolve.getBoolean("support_ai_hd_icon", false)` -> Binder to `system_server`'s `com.miui.server.HyperOSCustFeatureResolveServer.getCustResolveBooleanFeature(String, boolean)`.
   - `IconCustomizer` caches the result in `static int sAiHdDeviceSupported` (`-1` uninitialized / `0` false / `1` true) and also checks `persist.sys.theme.ai_hd_icon.status` bit `0x2` (cloud kill-switch) and bit `0x4` (secret dialer toggle `*#*#2442361#*#*`).
2. **On-device Taiyi & legacy `/vendor` assets**:
   - Primary runtime: Taiyi config JSON with `"api": "icon_isr"` and `"disabled": false` under `/mi_ext/product/ai/taiyi`, `/product/ai/taiyi`, or `/data/user_de/0/com.xiaomi.aiservice/taiyi`, together with its active `"parent"` QNN runtime config, versioned plugin (`plugin/<id>/<ver>/*.taiyi`), and required model (`model/<id>/<ver>/*.taiyi.model`).
     - `pandora` (SM8850): `/mi_ext/product/ai/taiyi/config/icon_isr_qcom_8850_fp16.json`, parent `qcom_qnn_v2_36_0_v81`, plugin `icon_isr v1`, model `icon_isr_model_qcom_8850 v1` (2.5 MB), plus legacy `/vendor/lib64/libAIHDIcon.so` + `/vendor/data/model/realesr_8850_fp16_qnn2.33.0.minn` (3.0 MB).
     - `hongkong` (SM8950): `icon_isr_qcom_8950_fp16.json`, parent `qcom_qnn_v2_47_0_v85`, plugin `icon_isr_89 v1`, model `icon_isr_model_qcom_8950 v1` (2.4 MB).
     - `yingtian` (XRING Pad): no `icon_isr` config/assets -> KeiHome fails closed.
   - `IconIsrPlugin` contains no device-model allowlist; it loads whichever SoC model Taiyi configures (which is why ROMs like `bixi` SM8750 that ship matching Taiyi assets can safely unlock `support_ai_hd_icon`).
3. **Storage & trigger rules**:
   - Generated icons are stored as `268×268` PNGs under `/data/system/theme/ai_icon/<packageName>.png`.
   - OEM triggers `IMiuiModIcon.genAIHDIcon(pkg)` (`com.android.thememanager.service.MiuiModIconService`, protected by `miui.permission.USE_INTERNAL_GENERAL_API`) only on app install/update; existing installed apps are not backfilled automatically.
   - Eligible apps (`MiuiAiHdIconManager.d2ok()`, verified identical across ThemeManager `11.6.2.2`, `11.6.5.0`, `11.6.7.0`, `11.6.7.1`, and `ThemesPad 91.3.0.0-HD` — all 163 `aiicon`/`iconisr` methods and the 38-package hardcoded blacklist `a9` are unchanged):
     1. `lvui(pkg)` — not in the 38-package hardcoded blacklist (`a9`), `ai_hd_icon_cloud` / `cloudBlacklist` (`oc()`), or `ai_hd_icon` / `secretCodeBlacklist` (`r()`).
     2. `dd(pkg)` — `sourceDir.startsWith("/data/app/")`, `(flags & FLAG_SYSTEM) == 0`, and `(flags & FLAG_UPDATED_SYSTEM_APP) == 0`.
     3. `eqxt(pkg)` — not opted out via `com.xiaomi.ALLOW_SYSTEM_HD_ICON=false`.
     4. `a9(pkg)` — no `<activity-alias>` launcher entry (`queryIntentActivities` with `MATCH_ALL | MATCH_DISABLED_COMPONENTS` `0x20200` and `targetActivity != null`).
     5. `o1t(pkg)` + `d3(drawable)` — `BitmapDrawable` with `density == 0 || width < 128dp` (evaluated against the loaded `Resources.displayMetrics`).
     - If `IMiuiModIcon.genAIHDIcon(pkg)` returns `-3` (`undo`), OEM also deletes any existing `/data/system/theme/ai_icon/<pkg>.png` via `cdj(pkg)`. KeiHome returns `skippedPackages` over IPC, records them per `(packageName, longVersionCode)` so ineligible apps drop out of "Eligible" immediately, and disables regeneration on previously generated apps whose current APK no longer passes `d2ok()`.
4. **Two critical OEM bytecode pitfalls addressed by KeiHome**:
   - **G/B channel swap in `IconIsrPlugin.convertToBitmap`**: OEM `processForBitmap` packs `(v4 << 8) | v6` (swapping green and blue). KeiHome's `ThemeAiIconUpscaler` invokes `MiuiAiHdIconUtils.q(ByteBuffer)` (`processForBuffer`, `192×192×3` float32 sRGB -> `768×768×3` float32 sRGB) directly and performs linear-light area downscaling + original alpha merging on CPU, preserving exact RGB channels.
   - **`CountDownLatch` stall in `MiuiAiHdIconUtils.g()`**: If `f7l8(Context)` (`support_ai_hd_icon`) returns `false`, `g()` skips initializing `IconIsrAbility` and never counts down latch `p`, causing every subsequent `q()` call to block 1000 ms and fail with `UnsatisfiedLinkError`. `ThemeAiIconUpscaler` checks `f7l8(Context)` upfront and fails fast, and the UI gates third-party pack enhancement on `isGenerationReady`.

## KeiHome Architecture

- **Core model & fail-closed probe**: [`AiHdIconModel.kt`](../app/src/main/kotlin/os/kei/hyper/home/data/AiHdIconModel.kt), [`AiHdIconPreferences.kt`](../app/src/main/kotlin/os/kei/hyper/home/data/AiHdIconPreferences.kt) (`RemotePreferences` group `ai_hd_icon_v1`), [`AiHdIconProtocol.kt`](../app/src/main/kotlin/os/kei/hyper/home/status/AiHdIconProtocol.kt).
- **`system_server` unlock & control**:
  - [`AiHdIconSystemRuntime.kt`](../app/src/main/kotlin/os/kei/hyper/home/xposed/AiHdIconSystemRuntime.kt): hooks `HyperOSCustFeatureResolveServer.getCustResolveBooleanFeature` via `HookGroup` (`keihome.system.ai_hd_icon.cust_feature.v1`) with O(1) pass-through for all other keys and strict fail-closed asset verification.
  - [`AiHdIconControlReceiver.kt`](../app/src/main/kotlin/os/kei/hyper/home/xposed/AiHdIconControlReceiver.kt): signature-verified `RestartableMonitor` ordered broadcast receiver handling status probing, `IMiuiModIcon` backfill generation with live progress to `RuntimeStatusProvider`, deletion + cache invalidation, SELinux-safe `/data/system/theme/ai_icon` ZIP mirror sync, and `ThemePcBridge` batch upscaling dispatch.
- **`ThemeManager` NPU batch & exclusions bridge**:
  - [`ThemeAiIconUpscaler.kt`](../app/src/main/kotlin/os/kei/hyper/home/xposed/ThemeAiIconUpscaler.kt) invoked via `ThemeBridgeDispatcher` opcodes `UPSCALE_AI_ICON_BATCH` (`0x004b4808`) and `READ_AI_ICON_EXCLUSIONS` (`0x004b4809`) inside `com.android.thememanager` (leaving `com.android.thememanager.aiicon` passive for API 102 hot reload).
- **Icon pack & fallback integration**:
  - [`AiHdIconLocalStore.kt`](../app/src/main/kotlin/os/kei/hyper/home/iconpack/AiHdIconLocalStore.kt): synced mirror (`cacheDir/ai-hd-system-icons/`) consumed by `OriginalAppIcons` and `ColorOsFallbackRenderer` strictly for `BitmapDrawable` fallbacks when larger than the raw bitmap, plus SHA-256 keyed LRU cache (`cacheDir/ai-hd-pack-upscale/`, 128 MiB cap).
  - [`PublishedAiHdPackEnhancement.kt`](../app/src/main/kotlin/os/kei/hyper/home/status/PublishedAiHdPackEnhancement.kt): Stage 3.5 inside `IconPackHandoffs.prepare` (before shape masking, dark dimming, and Generic Monet) upscaling `<= 192px` flat raster pack entries to `268×268` while skipping layered directories, `layer_animating_icons/`, `animating_icons/`, live dynamic OEM icons, custom icons, and authored `fancy_icons/` MAML.
- **Dedicated UI**: `PackRoute("ai-hd-icons")` ([`AiHdIconScreen.kt`](../app/src/main/kotlin/os/kei/hyper/home/ui/main/AiHdIconScreen.kt)), `PackRoute("ai-hd-icons/apps")` ([`AiHdIconAppsScreen.kt`](../app/src/main/kotlin/os/kei/hyper/home/ui/main/AiHdIconAppsScreen.kt) with Before/After inspection sheet), and `PackRoute("ai-hd-icons/diagnostics")` ([`AiHdIconDiagnosticsScreen.kt`](../app/src/main/kotlin/os/kei/hyper/home/ui/main/AiHdIconDiagnosticsScreen.kt)), plus Settings Search, Cache Storage, and `en` / `zh-CN` / `ja` localization.
