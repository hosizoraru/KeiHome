# KeiHome × MiuiBackGestureHook Theoretical Coexistence Audit

- **Date**: 2026-12-15
- **KeiHome baseline**: `main` (HyperOS 4 Home `1029` & `1036`, libxposed API 102)
- **MiuiBackGestureHook baseline**: local Apache-2.0 checkout `840946f` (`0.16.2`, `miui-home-hyos-native` + `com.android.systemui` + `system_server`)
- **Scope**: Theoretical & offline binary cross-patch verification without activating `MiuiBackGestureHook` on a device yet. Live dual-module activation testing remains a follow-up step (`G03`).

---

## 1. Native Layer (`hyos_spawner` / `com.miui.home`)

### 1.1 Exact Address & Page Inventory (`1029` & `1036`)

Full-patch dumps (`native_resolver_fingerprint_test --dump-patches` vs. MBGH `resolver_image_regression_test`) on `.artifacts/inputs/launchers/{1029,1036}/{libapp.so,libapp_launcher.so}`:

| Target ELF | KeiHome Patches | MBGH Patches | Byte Overlaps | Same 4 KiB Page | Same 16 KiB Page (diff 4 KiB) |
|---|---|---|---:|---:|---:|
| `libapp.so` (`1029` / `1036`) | 59 sites / 43 distinct 4 KiB pages | 9 inline sites (`drawer_progress_end`, `drawer_transition_epilogue`, `overview_{enter,exit}_epilogue`, `editing_query_return_{a,b}`, `home_surface_{inactive,published}_epilogue`, `contextual_action`) | **0** | **0** | **1** (`transition_blur.drawer` ↔ `dart.drawer_progress_end`, distance `0xb08`) |
| `libapp_launcher.so` (`1029` / `1036`) | 2 inline sites (`do_bind_service`, `get_service`) / 2 distinct 4 KiB pages + `setpriority` PLT | 4 structural inline sites (`side_handler`, `contextual_long_press_handler`, `long_press_input`, `sf_anim.entry`) + 2 exported broadcast inline hooks + 6 non-overlapping PLT hooks | **0** | **0** | **0** |
| `librust_maml_sdk.so` | 2 inline sites (`open`, `drop_slow`) + `setpriority` PLT | 0 hooks | **0** | **0** | **0** |
| `libresources_frb.so` | `setpriority` PLT | 0 hooks | **0** | **0** | **0** |
| `libhyper_os_flutter.so` | `madvise` GOT per-slot hook (`InstallPerSlotMadviseGuardLocked`) | `madvise` GOT hook (`lsplt::RegisterHook`) | Chained | Chained | Chained |

### 1.2 Bidirectional Cross-Patch Proof (Both Load Orders)

- **Direction A (MBGH patches first → KeiHome resolves)**: Patched all 9 MBGH `libapp.so` sites and 4 MBGH `libapp_launcher.so` sites with 16-byte ARM64 trampolines (`ldr x16, #8; br x16; .quad ...`) on both `1029` and `1036`, then ran `scripts/tests/run_native_resolver_fingerprint.py --baseline` across all 15 Dart + Launcher resolvers → **`PASS` (0 diffs)**.
- **Direction B (KeiHome patches first → MBGH resolves)**: Patched all 59 KeiHome `libapp.so` sites (4-byte branches + 16-byte exact/inline trampolines) and both `libapp_launcher.so` sites on both `1029` and `1036`, then ran MBGH's `run_resolver_image_regression.py --baseline` across all 5 Dart + Launcher resolvers → **`PASS` (0 diffs)**.
- **16 KiB Page Neighbor (`0xb08` gap)**: `OnLsposedLibraryLoaded("libapp.so", ...)` runs serially on the `dlopen` thread, so `mprotect` transitions do not race across modules. Both modules protect pages using runtime `sysconf(_SC_PAGESIZE)` (`lsposed_hook_backend.cpp`).
- **`madvise` `MADV_DONTNEED` Chaining**:
  - *MBGH first → KeiHome second*: KeiHome's `InstallPerSlotMadviseGuardLocked` records MBGH's `GuardedMadviseDirect` in `g_madvise_slot_backups[slot]` and chains every remaining sub-range to MBGH's guard before `libc::madvise`.
  - *KeiHome first → MBGH second*: MBGH's `lsplt::CommitHook()` records KeiHome's `GuardedMadviseSlot<slot>` in `g_direct_madvise_backup` and chains every remaining sub-range to KeiHome's guard before `libc::madvise`.
  - KeiHome's `kMaxProtectedPages` was raised from `128` to `256` (~51 pages currently active on `1036`) with explicit overflow error logging so future hooks cannot fail silently.

### 1.3 Native IPC / Binder Separation

- **KeiHome**: `IPackageManager$Stub.onTransact` private transaction `0x4b484d` → authenticated `socketpair` FD transfer (`SO_PEERCRED` + `SO_PEERSEC`; restricted Binder-provenance fallback only on Linux `4.14–4.17` kernels verified via self-probe to lack Linux `4.18` socketpair `SO_PEERSEC`).
- **MBGH**: Links only `log dl lsplt::lsplt` (no `libbinder_ndk`, no `IPackageManager` hook, no `0x4b484d`). Native-to-SystemUI IPC uses Rust private broadcasts (`Broadcast_send_broadcast` + `broadcastIntentWithFeature` GOT hook) under `dev.codex.miuibackgesturehook.action.*`. **Zero overlap.**

---

## 2. Java Layer (`com.android.systemui` & `system_server`)

- **Direct method hook overlap**: **0** in `com.android.systemui` and **0** in `system_server` across all KeiHome hooks and all 106 MBGH `recordHookHandle` registrations.
- **Shared lock ordering**: Both touch `WindowManagerService.mGlobalLock` briefly without nesting other service locks or synchronous Binder IPC.
- **Status-bar / `AppBarWindow` compatibility**: MBGH's `AppBarNotificationIcons` shares `IconManager` and registers native `onIconUpdateRequiredListeners`, which KeiHome's `SystemUiStatusBarIconRuntime` already recognizes. Total SystemUI windows stay ≤ 9 (within KeiHome's 16-window cap).

### 2.1 Indirect Runtime Conflicts Found & Fixed in KeiHome

| Severity | Root Cause | Impact Before Fix | Fix Applied |
|---|---|---|---|
| **Blocker** | On Android 17 / HyperOS 4, when MBGH enables "Restore Status Bar Follow" (`MULTIS_STATUSBAR_ENABLED() -> true`), HyperOS `BarFollowAnimationImpl.getDisplayIdWithStatusIdBit` encodes bit 24 (`1 << 24 = 0x01000000`) into `displayId` for all non-Home App windows and dispatches it unmasked to `NavigationBar.onSystemBarAttributesChanged`. KeiHome checked `arg0 == Display.DEFAULT_DISPLAY (0)`. | KeiHome silently dropped every App's `onSystemBarAttributesChanged`, freezing `foregroundBarPackage = "com.miui.home"`. That kept `hideHandleOnLauncher` permanently hidden inside all apps, broke Bilibili footer tint ownership (`allowedOwner = false`), and left plain-backdrop timing stale. | Added `isPrimaryDisplaySystemBarId(rawDisplayId)` in `SystemUiGestureHandle.kt` accepting `(raw and 0x00FFFFFF) == Display.DEFAULT_DISPLAY && (raw ushr 24) in 0..1`. Covered by `NavigationRuleOverlayTest`. |
| **Major** | On every Recents swipe-up, MBGH `RecentsBarFollowController.capture()` draws `NavigationBarFrame` into a software `Bitmap` (`canvas.isHardwareAccelerated == false`) while `NavigationHandle` remains HW-accelerated (`view.isHardwareAccelerated == true`). KeiHome `GestureHandleGlass.draw()` treated `!canvas.isHardwareAccelerated` as a permanent downgrade to `STOCK` and called `release(view)`. | Every Recents swipe-up tore down the live `HyperOsGlassSurface` / `ViewOverlay` / PassBlur surface, causing a 1-frame opaque stock pill flash and surface reallocation on every return. | Added `isTransientSoftwareCapture(canvasHw, viewHw)` in `HyperOsGlassProfile.kt` and handled it in `GestureHandleGlass.draw()` without calling `release(view)`, painting a lightweight soft-light capsule onto the software snapshot canvas. Covered by `HyperOsGlassProfileTest`. |
| **Minor** | On Android 16 only (disabled on Android 17), MBGH `ContextualSearchInputReceiver` inspects `home_handle` visibility/alpha/bounds; KeiHome's `hideHandleOnLauncher` short-circuits `onDraw` without hiding `View.visibility`. | No crash or touch conflict; long-pressing the hidden Home pill area on Android 16 can still invoke Contextual Search. | Acceptable; no fix required. |

> [!NOTE]
> Live Android 17 `MiuiSystemUI.odex` `NavigationBar.onSystemBarAttributesChanged` itself checks `displayId == mDisplayId` (`0`) without masking `0x00FFFFFF`. Unmasking `arg0` on `NavigationBar.onSystemBarAttributesChanged` inside MBGH when `nativeBarWindowActive` is enabled would also restore stock `NavigationBar` dark/light appearance updates for App windows; KeiHome's own `isPrimaryDisplaySystemBarId` fix already protects KeiHome regardless of MBGH version.

---

## 3. Feature Ownership Boundary (`G01` / `G03`)

- **MiuiBackGestureHook owns**: predictive back gestures, side-edge gesture handoff, Recents/status-bar follow animation (`BarFollowAnimation*`, `StatusBar1`), overview/drawer/editing state publication, contextual search long-press, and `SfAnim` return-home flight continuity.
- **KeiHome owns**: icon pack & Monet rendering, desktop/folder/dock/search glass materials & label appearance, wallpaper/icon/keyguard dimming, gesture handle visual appearance (glass pill / Home-only hiding / Bilibili footer tint), and launcher performance/cleanup hooks (`maml_zip_release`, `maml_zip_share`, `bg_thread_priority`, `transition_blur`, `carousel_idle`, `wallpaper_reconnect`).
- **Rule**: Never duplicate MBGH's gesture-navigation or status-bar-follow hooks in KeiHome; keep `NavigationHandle` / `NavigationBar` shared surfaces strictly additive and non-destructive.

---

## 4. 2026-12-29 Update: MBGH `57be66c` (PR #44) & Extended 6-Build Audit

- **MBGH baseline**: `57be66c` (PR #44: Android 17 dynamic island `CLOSE_TO_ELEMENT` preview continuity; adds 2 `libapp.so` inline hooks `MiuiHomeHyosIslandStartHook` + `MiuiHomeHyosIslandSpringHook`, 0 new SystemUI Java hooks).
- **KeiHome baseline**: `47339b7d` (expanded patch inventory including Pad Dock, Pad Recents, Drawer Background, Small Folder Scale, MAML HD Scale, and TopTaskGuard).
- **Resolver coverage & cross-patch results** (see full study in [mbgh-pr44-island-spring-study.md](mbgh-pr44-island-spring-study.md)):
  - MBGH `ResolveIslandSpringSite` matches **5/5** HyperOS 4.1 launchers (`1029`, `1032`, `1036`, `1052`, `1383`) and fails closed (`0/27`) on all older Phone/POCO/Pad builds (`7722`–`0344`, `poco-0330`–`poco-0346`, `pad-5490`).
  - Across `1029`, `1032`, `1036`, `1052`, `1383`, and `0344`: **0 byte overlaps**, **0 shared 4 KiB / 16 KiB pages**, and **0 bidirectional cross-resolution regressions** on both `libapp.so` (closest pair: MBGH `island.start` vs KeiHome Pad Dock `floating.start_gest` at **`25,004 B`** / `25,032 B` on `1383`) and `libapp_launcher.so` (min distance ≥ `1.98 MiB`).
  - SystemUI Super Island paths stay disjoint across layers (KeiHome icon/picture replacement vs MBGH BarFollow role observation vs MBGH PR #44 Dart AOT app-window spring).
  - The sole shared low-level surface remains `libhyper_os_flutter.so:madvise` GOT (sequential chaining works in either load order; cross-module concurrent GOT patching remains a theoretical lost-update window unless upgraded to slot CAS).
  - Follow-up hygiene: extend KeiHome's `native_resolver_fingerprint_test.cpp --dump-patches` to include the newer Pad Dock / Pad Recents / Drawer / Small Folder / MAML HD / TopTaskGuard sites so automated coexistence checks stay complete.
