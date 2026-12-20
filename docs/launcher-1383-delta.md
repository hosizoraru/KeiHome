# Home 1036（含 1032 参照）→ 1383 全量差异拆解

分析日期为 2026-12-21，适配前的 KeiHome 基准为 `b3d5ac86`。原始安装包已从下载目录**复制留档**至
`.artifacts/inputs/launchers/1383/launcher.apk`（下载目录原件保留，同步记录于
`.artifacts/inputs/manifest.json`），并提取全部四个 ARM64 `.so` 与解压后的 `debug.elf` 供离线预言机对照。
本文所有结论均来自发行包、清单/资源反编译与 ARM64 机器码反汇编的一手实证，尚未修改业务代码，也未向任何设备安装 `1383`。

## 版本总览与分支血缘

`1383` 并非 `1036` 所在 `261123` 支线的后续小补丁，而是切到更新两周的 **`261207` 新主线**；其构建时间（`12101349`，12 月 10 日）反而早于 `1032`（`12102056`）与 `1036`（`12141725`）：

- `1032 → 1036` 新增的 4 个非噪声符号中，`1383` 已包含 3 个（`FuncBridge/InstallProgressManager/_fb_handleInstallSessionProgress`），不含 `GlobalCloudSettingsInfo.isShowXOut`；
- `1032 → 1036` 移除的 4 个非噪声符号（`DragOverlayMarker._of`、`DragOverlayMarker.isFromHotseat`、`GlobalCloudSettingsInfo.isPremiumPhone`、`_TaskWidgetState._isLaunchTargetCard`）在 `1383` 中**全部仍在**——因此在适配 `ShortcutIconWidget._buildTextWidget` 等位点时需兼容两种形态共存。

| 项目 | 1032（AVD 基线） | 1036（旧支线最新） | 1383（新主线目标） |
| --- | --- | --- | --- |
| 版本名 | `RELEASE-8.01.03.1032-261123-12102056-R` | `RELEASE-8.01.03.1036-261123-12141725-R` | `RELEASE-8.01.03.1383-261207-12101349-R` |
| `versionCode` | `801031032` | `801031036` | `801031383` |
| APK 字节 | 62,639,971 | 62,580,529 | 63,782,756（较 1036 **+1,202,227 B**） |
| APK SHA-256 | — | `9d136bc6390b8381dbf580587612adfa4a359969d0b2c8bcb789288d8399e754` | `d3237f513c8002f4d5b617ea8ba381afe2ae501aa397540132911ea06c392030` |
| 构建流水线 | `cdp-pipeline-1796907218699` | `cdp-pipeline-1797240126492` | `cdp-pipeline-1796881579371` |
| HyperLauncher / UI 修订 | `1ef34ec0` / `4291f73f` | `7d2bb0cd` / `e034242f` | **`b1e50588` / `7eb92f08`** |
| compile / min / target SDK | 36 / 35 / 36 | 36 / 35 / 36 | 36 / 35 / 36（无 DEX，`hasCode=false`） |
| Flutter | `3.38.3-mi-1.17.31-beta1` | `3.38.3-mi-1.17.31-beta1` | `3.38.3-mi-1.17.31-beta1`（未变） |
| `hyper_theme` / `hyperos` / `rust_maml_sdk` | `1.42.0` / `4.1.38` / `0.2.42` | `1.42.0` / `4.1.38` / `0.2.42` | **`1.44.0` / `4.1.39` / `0.2.43`** |
| `flutter_android_equiv` / `native_widget_sdk` | `0.0.10.9` / `704154ca` | `0.0.10.9` / `704154ca`（`0.0.10.9 (1cacf90)`） | **`0.0.10.13`** / **`275e6a63`**（`0.0.10.13 (cd5ee5d)`） |
| `hyper_launcher_libraries` / `frb` | `386ec823` / `2.7.0` | `386ec823` / `2.7.0` | **`1272e5c7`** / `2.7.0` |
| Rust SDK（`app_launcher`） | `hyper_os_*` (9) + `engine_*` (2) 均为 `1.7.20261116` | 同左 | `hyper_os_*` (9) `1.7.20261116`；**`engine_platform`/`engine_protocol` (2) → `1.7.20261130`** |
| Rust SDK（`widget` / `resources`） | `3.9.20261102` (4) / `1.7.20260709` (1) | 同左 | **`3.9.20261102` (5，新增 `hyper_os_sensor`)** / `1.7.20260709` (1) |
| `libapp.so`（`.text` / `.rodata`） | 33,342,080 | 33,345,080（`0x1621010` / `0x8d9430`） | **34,073,936**（`+728,856 B`；`.text 0x16a3b10` `+535 KB`，`.rodata 0x903400` `+172 KB`） |
| `libapp_launcher.so`（`.text`） | 17,043,296 | 17,047,944（`0x99946c`） | **17,210,472**（`+162,528 B`；`.text 0x9b51a4` `+114 KB`） |
| `libnative_widget_sdk.so`（`.text`） | 2,962,504 | 2,962,504（`0x1fe544`） | **2,874,248**（**-88,256 B**；`.text 0x1e5ed0` `-100 KB`，`.rodata +13 KB`） |
| `libresources_frb.so`（`.text`） | 1,507,160 | 1,507,160（`0xfd7ac`） | **1,516,512**（`+9,352 B`；`.text 0xff25c` `+7 KB`） |
| `debug.elf` / 嵌入符号条目 | 5,574,408 / — | 5,576,632 / 87,646 | **5,670,192 / 89,092（+1,446）** |
| Dart 序言入口数 / 对象池最大页 | — / `0x10a`（1,064 KiB） | 72,284 / `0x10a`（1,064 KiB） | **74,012**（上限 `81,920`）/ **`0x10e`（1,080 KiB，已超 1 MiB）** |

> 留档四个 `.so` 的 SHA-256：
> - `libapp.so`: `ed093eae5f3469ea2ee090afa3db7f29015b2fe9ad2b8b0e8b7825ad6212ddb0`
> - `libapp_launcher.so`: `14e90c3f67b38c3c8ab914743ad9533ef1dc3f632815dfcd8d313bb0e1195ef4`
> - `libnative_widget_sdk.so`: `763a808afc0b8178c7bd3dd7aee4f94e8a7ac79d5c847cb07c11e60fa763ea9a`
> - `libresources_frb.so`: `0b6bf8be801174a2ecfd9406af35fff44644d565c98945737afd98a9c8bf601c`

---

## APK、清单、资源与原生库变更

逐项对比 `1036 → 1383` 全部 947 个 ZIP 条目 SHA-256：共**新增 4 项、删除 3 项、修改 14 项**，其余 929 项字节级一致。

### 1. 签名、资源与 Flutter 资产

- **签名证书**：`apksigner verify --print-certs` 与 `1036` 100% 一致，仅 ZIP 签名条目名称由 `META-INF/PLATFORM.{RSA,SF}` 变为 `META-INF/CERT.{RSA,SF}`。
- **Android 资源表**：`aapt2 dump resources` 逐行比对为 **0 差异**；无任何 DEX（`dex=[]`）。
- **默认布局 XML**：仅 `res/xml/pad_default_wokspace{4x6,6x4}_private_model.xml`（各 `+124 B`）改动，将默认放置的相册 `appwidget`（`com.miui.gallery.gallerywidget.RecommendWidgetProvider4_4`）替换为 `maml` 卡片（「精选回忆」，`pickerId=ma_0217563792854060447451`）。
- **Flutter 资产与字体**：
  - 新增字体 `assets/flutter_assets/packages/hyperos/fonts/HyperOSSymbols-Content-SecondaryVF.ttf`，并在 `FontManifest.json` 注册 `packages/hyperos/HyperSymbolFontContentSecondary`（随 `hyperos 4.1.38 → 4.1.39` 引入）；
  - `assets/flutter_assets/assets/images/navigation_picker_virtual_keys.svg` 替换为 `.webp`；
  - `assets/flutter_assets/assets/lottie/full_screen_{with,without}_gesture_line_anim.json` 均由 `39,103 B` 扩容至 `194,202 B`（`+155 KB`）；
  - `AssetManifest.bin`、`build_info.txt`、`pubspec.lock.txt` 同步更新。

### 2. `AndroidManifest.xml` 变更（共 6 处）

1. `versionCode`：`801031036 → 801031383`；`versionName` 切至 `261207` 分支。
2. 新增权限声明：`com.android.quicksearchbox.permission.FULLSCREEN_GESTURE_EXIT`。
3. `com.miui.home.recents.RecentsActivity`：**`exported=true → exported=false`**（收紧外部直接拉起最近任务 Activity）。
4. `NavigationBarTypeActivity`：`configChanges` 由 `0x80000d00`（`assetsPaths|screenLayout|screenSize|smallestScreenSize`）扩充为 `0x80000f40`（新增 `0x0040 CONFIG_NAVIGATION | 0x0200 CONFIG_UI_MODE`）。
5. 新增导出 `ContentProvider`：**`com.miui.home.launcher.badge.BadgeContentProvider`**（`authorities="com.miui.home.launcher.badge"`，`exported=true`），承载桌面角标解耦链路。
6. 新增 `<meta-data android:name="support_remove_own_widgets" android:value="true" />`。

### 3. 三个 Rust 原生库（经 `.gnu_debugdata` 反修饰与 `dynsym` 核实）

- **`libapp_launcher.so`（`+162,528 B`）**：
  - `dynsym` 无导出变更，新增 3 个未定义导入：`Hyper_os_cust_feature_resolve_get_bool`、`IShellTransitions_unregister_remote`、`ResultReceiver_send`；`setpriority@LIBC` 仍在 `.rela.plt`（`0xff7540`）。
  - Cargo crate 仅 `engine_platform` 与 `engine_protocol` 升至 `1.7.20261130`，其余 16 个受跟踪 crate（含 9 个 `hyper_os_*`、`mi_wallpaper_manager 0.5.0`、`wallpaper_manager 0.4.0`）未变。
  - `.gnu_debugdata` 领域符号 `+294 / -64`，核心增量集中在：`HyperExecutor` 调度器（`+68`）、新组件 `IconSizeProvider`（`+31`）、`recents::systemui_shared::transition`（`+29`）、`AppInfo` 排序与 `alphabetic_index_api`（`+30`）、角标解耦模块 `badge_decoupling_config` / `decoupled_badge_store` / `badge_cloud_observer` / `BadgeContentProvider`（`+18`）、`sf_anim` 遮挡图标层隐藏、`app_launching_tracker::LaunchTarget`、`RemoteAnimationTargetInfo::with_base_package_name`、`swipe_up_window_watcher`、`GoogleLauncherOverlayHandler` 与 `preload_apps::reset_preload_state`。
  - `MiuiWallpaperManagerInner::{do_bind_service,trigger_reconnect,get_service}` 与 `TaskStackChangeListenerInner::on_task_changed`（`TopTaskTracker`）结构体布局与机器码契约完全保持不变。
- **`libnative_widget_sdk.so`（`-88,256 B`）**：
  - 内置版本串由 `native_widget_sdk_version: 0.0.10.9 (1cacf90)` 升级为 `0.0.10.13 (cd5ee5d)`；新增 `hyper_os_sensor-3.9.20261102` 及 18 个导入（`sensor_manager_*`、`sensor_event_*`、`AndroidOsBuild_*`、`content_resolver_*`、`settings_{global,secure}_get_string`、`Resources_get_dimension`），支撑 RemoteCompose 传感器与系统参数注入。
  - 体积反而净减 `88 KB`，主要源于清理了 171 个 `MoiArcPoolValue` 泛型单态化副本。
  - 注：KeiHome 的 `maml_zip_release` / `maml_zip_share` 目标为系统分区的 `librust_maml_sdk.so`，不随 `launcher.apk` 打包，不受 `libnative_widget_sdk.so` 变动影响。
- **`libresources_frb.so`（`+9,352 B`）**：
  - 领域符号仅新增 `hyper_os_resources::res::resources::Resources::get_xml`，3 个受跟踪 crate 版本完全不变，`setpriority@LIBC` 仍在 `.rela.plt`（`0x16bdc8`）。

---

## Dart AOT 全量子系统拆解

按 `llvm-nm -nS` 对 `1036.sym`（87,646 条 / 81,006 唯一名）与 `1383.sym`（89,092 条 / 82,358 唯一名）分组对比，原始差异为 `+1,970 / -618 / 长度变化 2,667`。剔除编译器共享桩噪声（`227/226` 个 `:get:`/`:set:` 共享桩改名、`54/53` 个 `_FfiCallback_*` 序号顺移）后，真实差异为 **新增 1,689、移除 339**。

| 子系统 | 1383 关键观察（Dart + Rust） | 对 KeiHome 的潜在影响 / 关注点 |
| --- | --- | --- |
| **角标解耦（新增大特性）** | Manifest 新增 `BadgeContentProvider`；Rust 新增 `badge_decoupling_config` / `decoupled_badge_store` / `badge_cloud_observer`；Dart 新增 47 个 `RustLibApiImpl.crateApiBadgeApi*`、`BadgeApi.*`、`DataCallbackDispatcher._checkBadgeDecoupling` 与 `IconSuperscriptManager` 13 个解耦门控方法（`_canShowDecoupledBadge`、`_decoupledGates`、`_isBadgeTakenOverCached` 等） | KeiHome 图标/角标调暗挂在视图层 `MessageDecorationBox._buildDecoration`（仍为 `0x27c` 字节未变），与角标数据源解耦正交；但后续真机验收需确认解耦角标仍走 `MessageDecorationBox` 绘制 |
| **图标渲染与像素对齐（高危！）** | **`StaticIcon._buildRawImage`（`0x90 → 0xf0`，`+96 B`）新增像素对齐分支，引入全新 `_SnappedRawImage` 与 `_RenderSnappedRawImage`（9 个方法）**：当 `StaticIcon` 某字段 `> 0` 时，构造 `_SnappedRawImage` 而非 `RawImage`，其 `updateRenderObject`（`0x18bcab0`）同样调用 `Image.clone` 后写入 `_RenderSnappedRawImage.image=`；此外 `FolderBackgroundWidget._build1x1Background`（`+72 B`）新增 `isPocoDefaultTheme` / `scalePocoTheme1x1Layer`；新增 `BigIconGetUtil._configVersion`、`IconCacheV2.evictByPrefix`、`MamlImageDownsample`、`AllAppsDataRepository._sampleIconPixels` | **重点架构风险**：`monet_image_recovery` 钩住 `Image.clone` 并校验返回 PC 为 `RawImage.updateRenderObject+0x7c`。若 `1383` 桌面图标实际走 `_SnappedRawImage` 路径，该恢复链将对桌面静态图标失活，必须在真机/AVD 核实 `_SnappedRawImage` 是否在主屏命中并决定是否双路覆盖 |
| **Dock / Hotseat 与多形态** | `_DockBackgroundViewState.build`（`0xbc → 0x20c`，`+336 B`）；`HotseatLayerGetxController` 新增 `_alignsDockSlotsToWorkspaceColumns`、`_workspaceColumnAt`、`_isFolderAnimating`、`_sendAccessibilityMoveAnnouncement`；`HotseatLayerGetxControllerPadNew` 新增 `hotSeatTranslateY` 且 `_applyDataChange`（`+176 B`）；`HotseatDragHandler` 新增 `forceClearInteractionForExternalUpdate`、`onDrop`（`+364 B`）；`WidgetPositionUtil` 新增 `hotseatTransformScale` / `mapHotseat{Point,Rect}`；`_HotseatWidgetPadState._buildSingleItem`（`-128 B`） | `DockGlass` 主体（`Outer`/`Phone`/`_HotseatWidgetState._buildBackground`/`Mode`/`StackMaps`）与 `PadDock` 39/40 位点竟然全部未受影响；仅需真机复核 `_DockBackgroundViewState.build` 与 Pad Hotseat 拖拽交互是否引入新视觉/布局边界 |
| **最近任务、分屏与手势过渡** | `AppLauncherHelper` 新增 `_tryReplaceOneSideInDoubleSplit` 使 `startApp` 增至 `0x878`（`+264 B`）；`PreStartRecentsManager` 新增 `_closeQuickSwitchProtection`、`_needsRotationAfterQuickSwitch`、`onLauncherStopped`；`RemoteAnimationManager` 新增 9 项（含 `_isDifferentRunningTaskUser`、`_syncRotationForNonParallelPreStartup`、`applyOpenKeyInterceptBySplit`、`markAwaitingBackClose`）；新增 `SplitAppToHomeFinalizer`、`_TaskOrientationCache`、`RotationHelper.syncRotationFromTransition`、`WindowTransitionAgentImpl.canReuseCachedRecentsTargets`、`GestureAnimHelper.alignFullScreenRectToDisplayRotation`、`GestureModeAppWidgetState.{_isSplitStartBoundsMismatched,_resolveGestureVelocityRegion}`；移除 `_TaskWidgetState._wrapCardBlur` | `PadRecents`（全部 59 分支 + 3 存储 + 12 专用位点）、`RecentsWhiteBacking`、`TopTaskGuard` 全部零漂移通过；`PadDock` 仅 `AppLauncherHelper.startApp` 因局部栈槽从 `-0x20 → -0x10` 失配 |
| **RemoteCompose & Widget SDK `0.0.10.13`** | 本次体积增长最大来源：`ViewWidgetConverter`（`+28` 新增 / `51` 变化）、`NativeWidgetSdkApiImpl`（`+22`）、`FlutterView`（`+21`）、`_FlutterStackViewState`（`+17`）、`_RemoteComposeViewState`（`+16` 新增 / `43` 变化，重构移除 `_refresh` 拆出 `_applyHostThemeInner`/`_mapThemeColorsInner`/`_aospGuard`）、新增 `RemoteComposeSensorInjector`、`_RemoteComposeOffscreenPauseState`、`RemoteComposeSystemFonts`、`RemoteComposeFunctionDef`/`FloatExpressionOp`/`ParagraphCache`、`FlipperDetachedClock`（`+23`）、`FlutterAdapterViewFlipperController`、`_FlutterGridViewState`、`GridLayoutAnimationController`、`DrawableDecoration._blurPaintOf*`、`ButtonDrawableTransitionHost`、`RemoveOwnWidgetsHandler`、`WidgetUpdateTask._removeWidgetsWithDisabledProvider` | 不影响 KeiHome 生产原生钩子；仅离线审计脚本 `scripts/tests/launcher-lifecycle.py` 依赖已移除的 `_RemoteComposeViewState._refresh` 需同步更新 |
| **MAML、时钟、抽屉与搜索** | 移除 `MamlIconCache` 5 个 `CancelUninstallRetain` 方法及 `MamlIconWidgetState.deactivate`，新增 `MamlIconRetainManager`、`MamlFrameGate`、`MamlInitReadiness`（导致 `MamlIconWidget` 字段 `-4 B`、`MamlWidgetInfoModel` 字段 `+4 B`）；`initMaml`（`-696 B`）、`MamlViewState.initialized`（`+460 B`）；`DrawerBackgroundGetXController` 全面增强（`onInit +396 B`、`_loadSavedSettings`、`_listenNewIntent`）；`SearchBarGetXController` 新增 `isGoogleDefaultSearchEngine` 监听；新增 `TimeZoneResolver` 与 `_DateTimeViewTicker` | 直接引发 `transition_blur.drawerIdle`（`-4 B`）、`maml_icon_update`（`-4 B`/`+4 B`）、`carousel_idle`（`+4 B`）三处纯字段偏移漂移；抽屉过渡模糊主站点（`AnimatorPlaybackController._driveControllerListener`）与搜索胶囊材质仍正常通过 |
| **工作区、文件夹与 GC 治理** | `WorkspaceGetxController` 新增 13 项（`_clampToLandablePage`、`_forceOpenedFolderIconsVisibleForSnapshot`、`beginShiftOut`、`isHalfViewportPaging`）；`FolderAnimController` 新增 `_driveOpenProgress`、`_folderGridTitleHeight`、`cancelOpenProgress`；`FolderHelper.releaseMergedFolder`；新增 `SettingsExitGcGuard`（设置退出时防 GC 抖动）、`CellScaleGetxController._disablePinchAnimGc`、`AndroidFontScaleConverter`（非线性字体缩放） | `_FolderBlurChildState.initState` 仅单处 `Rx` 字段偏移 `+0xc`（`0x123 → 0x12f`）变化；`ShortcutIconWidget._buildLayout` 增 `+260 B` 使图标 `GetBuilder` id 槽后移 `+0x10` |
| **无障碍与多语言** | 大量语种新增 `service_delivery_carousel_{desc,page_up,page_down}_talkback`、`uninstall_result_multi_succeeded`、`system_shortcuts_icon_remove`、`content_description_for_shortcut_icon_{checked,unchecked}` | 无钩子影响 |

---

## KeiHome 契约预检矩阵（基线 `b3d5ac86`，未改生产代码）

对 `.artifacts/inputs/launchers/1383/{libapp.so,libapp_launcher.so}` 执行全部 19 组生产原生解析器，并对**全部通过位点逐一反查 `1383.sym` / `1383.libapp_launcher.so.sym` 预言机确认 0 误报**：

### 1. 原生解析器全量结果

| # | 模块 / 解析器 | 1383 预检 | 预言机核验 / 精确失败根因（附 `1383` 实测 RVA） | 根因分类 |
| --- | --- | --- | --- | --- |
| 0 | `arm64_dart_entry_index` | **通过** | 命中 `74,012 / 81,920`（较 `1036` `+1,728`，仍有 `7,908` 冗余，建议后续留意扩容） | — |
| 1 | `monochrome_gate` | **通过** | `0x1ee0c7c` → `MonochromeController.isSupportMonochrome+0xfc`（精确一致） | — |
| 2 | **`monet_tint`** | **拒接** | `background`/`mode`/`identity` 均通过，仅 **`foreground`（`_MonochromeIconWidgetState.build`，`0x464 → 0x480`，`+28 B`）** 失配；19 个 `BL` 被调顺序不变，增量集中在 `+0x374..+0x3dc`（`+36 B`） | **C 类**（函数体改动） |
| 3 | **`monet_selection`** | **拒接** | **`selection_profile.cpp:247-251` 仅归一化静态表 `ldr`，漏归一化 `str x2, [x3, #static_slot]`**！`1383` 静态表槽从 `#0x2228 → #0x2510` 后，`Inst\|find` 与 `Inst\|isRegistered` 的 `+0x78` `str` 哈希失配，经 `DirectCalleesMatch` 级联拒接 18 个调用角色；此外调用侧 `IconCacheV2.createImage`（`+4 B`）、`DeleteIconContainer._buildNormalOrMonochromeIcon`（`+8 B`）、`_MonochromeIconWidgetState.build`（`+28 B`）需审阅；另注意 `selection_profile.cpp:242,453,534-537` 的 `0x100000` 对象池上限已逼近 `1383` 最大池页 `0x10e000` | **A 类 + C 类** |
| 4 | **`monet_image_recovery`** | **拒接** | 5/7 角色通过（`Image.clone`、`Image.dispose`、`RenderImage.image=`、`RenderImage.dispose`、`GuardedClone`）；仅 **`RawImage.updateRenderObject`**（等长 `0x28c`，CID `0x1728→0x1773`、GDT/selector `0x18ae→0x18fe`）与 **`RawImage.createRenderObject`**（等长 `0x1a8`，仅 `+0xe0` `mov x17, #0x18ae→#0x18fe`）失配。**架构级风险：`StaticIcon._buildRawImage` 新增 `_SnappedRawImage` / `_RenderSnappedRawImage` 路径同样调 `Image.clone`** | **C 类 + D 类** |
| 5 | `icon_highlight` | **通过** | `entry=0xda96b0`（`IconLightConfig.isHighLightEnabled`）、`patch=0xda970c`、`writer`（`DeviceConfig.updateIsDefaultIcon`）、`stroke`（`IconPainter.convertGlassStrokeTokenToStrokeConfig`）全精确 | — |
| 6 | **`small_folder_material`** | **拒接** | `FolderBackgroundWidget.build`（`0x204`）通过；**`FolderBackgroundWidget._build1x1Background`（`0x164 → 0x1ac`，`+72 B`）** 因新增 `isPocoDefaultTheme`/`scalePocoTheme1x1Layer` 且 `csel` 展开为 `b.ne/add/b/add`（`+4 B`），导致 `tbnz`（`0x37200261 → 0x37200281`）及后续调用偏移全移位 | **C 类**（函数体改动） |
| 7 | **`icon_dimming`** | **拒接** | 两处清晰漂移：① `ShortcutIconWidget._addDisableColor`（等长 `0x124`，语义零变化）仅 `+0x118` 池页从 `#0x9e` 跨过 `0xa0` 变为 `#0xa1`，撞破窄掩码 `0xffff83ffu`（应为 `0xffc003ffu`）；② 放宽该掩码后前 5 组模式全过，止步于 **`ShortcutIconWidget._buildLayout`（`0x5c0 → 0x6c4`，`+260 B`）**，其图标 `GetBuilder` id（`0xb8017003` + `0xf85d83a1`）从 `+0x144` 后移至 `+0x154`（`+0x10` B）；`MessageDecorationBox._buildDecoration` 仍为 `0x27c` 未变 | **A 类 + B 类** |
| 8 | **`transition_blur`** | **部分退化** | `folder=0xaae4fc` 与 `drawer=0xfc1de8`（`AnimatorPlaybackController._driveControllerListener+0x13c`）均精确通过；仅 **`drawerIdle=0x0`**：因 `MamlIconWidget` 字段 `-4 B`，`MamlIconWidgetState.build` 的 `+0x44`（`0x5b → 0x57`）、`+0xb4`（`0x63 → 0x5f`）与初始回调 `+0x64` 偏移平移 | **B 类**（字段 `-4 B`） |
| 9 | **`carousel_idle`** | **拒接** | 4/6 角色已通过（`eager`、`visible`、`drag`、`parent` 且 `hostFoldCheck == visibilityFoldCheck == 0x954514`）；仅两处因 `MamlWidgetInfoModel`/`MamlWidget` 字段 **`+4 B`** 失配：`toMamlWidgetInfoModel+0x25c`（`mov x17, #0x143 → #0x147`）与 `_buildMamlWidgetFromPrepared+0xbc`（`stur w0, [x4, #0xd7 → #0xdb]`） | **B 类**（字段 `+4 B`） |
| 10 | **`maml_icon_update`** | **拒接** | `Visibility.build` 通过；仅两处单字字段偏移平移：① `MamlIconWidgetState._refreshClock+0x5c`（`[x0, #0x33] → [x0, #0x2f]`，`-4 B`，同 `drawerIdle`）；② `coverSite`（`MamlIconWidgetState.build+0x7a8`）`read-0x5c`（`[x0, #0x4b] → [x0, #0x4f]`，`+4 B`，其余 25 字全一致） | **B 类**（字段 `±4 B`） |
| 11 | `recents_white_backing` | **通过** | `apply=0x1c93e2c`（`IconComposer.applyStyle`）、`patch=0x1c93f9c`（`+0x170`）、`slot=-16`（精确一致） | — |
| 12 | **`launcher_label_profile`** | **部分退化（隐性归零）** | `label_state`（`GridController.currentConfig=0x9546d8`, `rx_field=0x2f`）与基础 `labels`（`builder=0x17a8b28`, `lines=0x9c7c10` 及全部 9 个基础位点）均精确通过；**但 6 项「桌面外观」可选门控全部静默归零**！根因：`kTitleColor`（等长 `0xb8`）1 处未掩码静态表 `ldr`（`+0x24`: `#0x3bc0→#0x3cc0`）、`kAdaptiveMask`（等长 `0xac`）2 处未掩码静态表 `ldr`（`+0x10`/`+0x84`）、`kBigStyle`（等长 `0x15c`）4 处指令/槽位交换（`+0x60`/`+0xb4`/`+0x114`/`+0x118`）；另 `_buildTextWidget` 因保留 `isFromHotseat` 长 `0x79c`（`+12 B`） | **A 类 + C 类** |
| 13 | `dock_glass_refresh` | **通过** | `second=0x1d0f63c`（`ItemChangeProcessor.processItemsChanged+0xc4`）、`getter=0x95472c`（`GridController.currentConfig+0x54`）全精确 | — |
| 14a | `launcher_glass_material` | **通过** | `closure=0x1439edc`、`setter=0xf9cea8`（`WallpaperGetxController.setCurrentWallpaperColorMode`）、`branch=0x1439fe0`、`shared=0x143a054` 全精确 | — |
| 14b | `glass_search_capsule` | **通过** | `count=1`、`admitted=0x2`（精确一致） | — |
| 14c | **`glass_folder_refresh`** | **拒接** | `_FolderBlurChildState._onChanged`（`0x1709258`）通过；仅 **`_FolderBlurChildState.initState`**（等长 `0x178`）中两处 `Rx` 字段偏移 **`+0xc`**（`+0x60`/`+0x110`：`mov x17, #0x123 → #0x12f`）失配 | **B 类**（字段 `+0xc`） |
| 15 | **`dock_glass`** | **拒接** | **主体全部通过**（`phone=0x1441be0`、`outer=0x1441394`、`bg=_HotseatWidgetState._buildBackground`、`mode=BlurCapabilityCheckerImpl.computeMode`、`bottom_margin`、`GlassStackMaps`、`ModeStackMap`、`RecentsDispatch` 均命中）！**唯一失败点是 `ResolveClipNone` 的 `kDockStackPaint`（`RenderStack.paint`，等长 `0x250`）**：`dock_glass_patterns.inc` 仅掩码 `MOVZ x17`、**漏掩码 `MOVN x17`（`0x92800011`）**，导致 `+0x90`/`+0x160`/`+0x1c8` 3 处负 CID `MOVN` 失配（历史已因此膨胀出 10 份重复模板 `kDockStackPaint0..9`） | **A 类**（漏掩码 `MOVN`） |
| 16 | **`pad_dock`**（Phase A + B） | **拒接（39/40 通过！）** | 拆解验证全部 40 位点：**Phase B 悬浮 Dock 13/13（100%）精确通过**，**Phase A 26/27 精确通过**且反查 `1383.sym` 0 误报！**唯一失败点是 `AppLauncherHelper.startApp`**：因新增 `_tryReplaceOneSideInDoubleSplit`，`isInFoldDeviceLargeScreenMode` 返回值的栈槽从 `[x29, #-0x20]` 改为 **`[x29, #-0x10]`**（`+0x544 stur x0, [x29, #-0x10]` / `+0x68c ldur x0, [x29, #-0x10]`），其余逻辑完全一致 | **B 类**（单栈槽平移） |
| 17 | **`pad_recents`** | **通过** | **100% 全量通过**（`screen_aware`、`layout_config_ret`、`refresh_layout_type`、3 个同步点、`mem_info_{coords,side}`、`pad_ovl_vis`、`fold_clear_{gate,coords}`、`recents_dock_hide`、`rc_rot=0x103`、全部 **59 个分支位点 + 3 个存储位点**与 `1036` 多重集完全一致，0 误报） | — |
| 18 | `wallpaper_reconnect`（`libapp_launcher.so`） | **通过** | `do_bind=0xcea71c`、`trigger=0xceb4c4`、`get_svc=0xced3c8`，结构体偏移不变（`16/213/257/56`），与 `1383.libapp_launcher.so.sym` 精确一致 | — |
| 19 | `top_task_guard`（`libapp_launcher.so`） | **通过** | `overwrite=0x9ed7e8`、`unlock_drop=0x9ed974`、`word=0xb9403e88`，精确命中 `TaskStackChangeListenerInner::on_task_changed+0x3e8/+0x574` | — |
| — | `bg_thread_priority`（PLT/GOT） | **通过** | `setpriority@LIBC` `R_AARCH64_JUMP_SLOT` 在 `libapp_launcher.so`（`0xff7540`）与 `libresources_frb.so`（`0x16bdc8`）均完整存在 | — |

### 2. Java / Manifest、`LauncherBuildVersions` 与 UI 降级边界审计

- **Java / Xposed / Manifest 契约（0 破坏）**：
  - KeiHome 从未直接启动或引用 `RecentsActivity`（仅在 `SystemUiGestureHandle.kt:35`、`LauncherTaskReturn.kt:74-75` 匹配顶层 `com.miui.home.launcher.Launcher`，该 Activity 仍为 `exported=true`），故 `RecentsActivity exported=false` 无影响；
  - `IconCustomizeActivity`（`com.miui.home.action.ICON_CUSTOMIZE`）、`WallpaperPaletteProvider`（`content://com.miui.launcher.wallpaper.palette`）、`TouchInteractionService`、`ThemeChangeSignals.handleConfigEvent`（等长 `0x28`/`0xac`）、`NativeMonetSocketBroker`（`com.miui.home` UID + cmdline 校验）在 `1383` 全部完整保留。
- **`LauncherBuildVersions.kt`（100% 解析兼容，附 1 项可选增强）**：
  - 已验证可无误解析 `1383` 的 `flutter-version.txt`、`build_info.txt`、`pubspec.lock.txt`（`hyper_theme 1.44.0` / `hyperos 4.1.39` / `rust_maml_sdk 0.2.43`）以及三个 STORED `.so` 的 `.rodata`（自动区分 `hyper_os_*` `1.7.20261116`（9）与 `engine_*` `1.7.20261130`（2），并自动纳入 `libnative_widget_sdk.so` 新增的 `hyper_os_sensor`（4 → 5））。
  - 可选增强：`libnative_widget_sdk.so` 内嵌的 `native_widget_sdk_version: 0.0.10.13 (cd5ee5d)` 当前未被解析（注意其为无 `\0` 分隔的 Rust `&str` 紧邻片段）；另 `EnvironmentDetailsScreen.kt:563` 导出报告漏写 `Engine Rust SDK` 的 crate 计数。
- **未适配态下暴露的 3 个 Kotlin 状态/UI 降级细节（后续可顺手加固）**：
  1. `DesktopFeatureStatus.kt:77-83`：`isTabletDockLauncher` 在非平板设备上若 `DOCK` 与 `PAD_DOCK` **同时**不可用会误判为平板 Dock 宿主，导致 `DockGlassSettingsCard` 直接隐藏而非提示不可用；
  2. `DesktopFeatureStatus.kt:217`：`isDockRestartSettled` 强依赖 `report.nativeState == NativeRuntimeState.READY`，而 `READY` 强绑定 `MONET` 能力位，若未来仅 `MONET` 失活会拖慢 Dock 重启收敛；
  3. `LauncherLabelSettingsCard.kt:45`：当 `LABELS=1` 但 `APPEARANCE=0` 时，6 项外观设置静默隐藏而状态仍显示 `ACCEPTED`。

### 3. `MiuiBackGestureHook` 共存与离线脚本

- **`MiuiBackGestureHook`（本地 `440cae5`）**：`verify-dart-runtime-profile.py` 在 `1383/libapp.so` 上 **14 项位点全部通过**（`all_apps_state_slot=17368`、`home_state_slot=17352` 等），与 KeiHome 现有通过位点零重叠；后续 KeiHome 完成 `1383` 适配后需按双模块双向打桩做全量 0 重叠复核。
- **`scripts/tests/launcher-lifecycle.py`**：因 `1383` 重构移除 `_RemoteComposeViewState._refresh`，运行该离线审计脚本目前抛出 `ValueError`，适配阶段需同步对齐新的 RemoteCompose 刷新入口。

---

## 建议的分阶段适配路线（待确认后推进）

为避免堆砌版本特化模板、同时以最小改动恢复全部能力，建议按三阶段推进并在 `hongkong` / `yingtian` AVD 验证后再评估 `pandora`：

1. **阶段 1 — 系统性归一化与零膨胀修复（一次性解开 6 组 + 消除历史膨胀）**：
   - `dock_glass`：`generate_patterns.py` 补齐 `MOVN x17`（`0x92800011`）掩码 `0xffe0001f`，同时尝试折叠旧的 10 份重复 `kDockStackPaint0..9`；
   - `monet_selection`：`selection_profile.cpp` 与 `generate_contracts.py` 补齐静态表 `str`（`0xf9000000`）归一化，顺带复核 `0x100000` 对象池上限（扩至 `0x200000` 或按段界校核），再决定调用方 3 处小幅变动是否需要新变体；
   - `launcher_label_profile`：`launcher_appearance_patterns.inc` 补齐 `kTitleColor`/`kAdaptiveMask` 静态表 `ldr` 掩码，并适配 `kBigStyle` 4 处槽位/指令交换；
   - `icon_dimming`：`kAddDisableColor +0x118` 掩码改为 `0xffc003ffu`，并将 `ShortcutIconWidget._buildLayout` 的 `GetBuilder` id 查找改为局部有界扫描（替代硬编码 `+0x144`）。
2. **阶段 2 — 纯字段/栈槽平移修复（5 组低风险小改）**：
   - `pad_dock`：`AppLauncherHelper.startApp` 放开任意合法负帧栈槽（同时匹配 `stur x0, [x29, #slot]` 与后续 `ldur x<rt>, [x29, #slot]`，覆盖 `-0x20` 与 `-0x10`）；
   - `glass_folder_refresh`：`_FolderBlurChildState.initState` 的 `rxField` 放宽或动态解码 `mov x17, #off`（覆盖 `0x123` / `0x12f`）；
   - `transition_blur.drawerIdle`、`carousel_idle`、`maml_icon_update`：支持 `MamlIconWidget`（`-4 B`）与 `MamlWidgetInfoModel`（`+4 B`）的已验证字段偏移组合，保持跨参与方家族一致性校核。
3. **阶段 3 — 语义与新架构深度适配（3 组 + 真机核实）**：
   - `small_folder_material`：适配 `FolderBackgroundWidget._build1x1Background` 新结构（POCO 1×1 主题分支 + `b.ne/add` 分支），确认不误伤非 POCO 路径；
   - `monet_tint`：拆解 `_MonochromeIconWidgetState.build` `+28 B` 增量并更新前景合约；
   - `monet_image_recovery`：更新 `RawImage.{update,create}RenderObject` 合约，**并在 `hongkong` 上安装 `1383` 后通过日志/探针核实桌面静态图标是否命中新引入的 `_SnappedRawImage` / `_RenderSnappedRawImage`**，必要时扩展双路恢复；同步更新 `scripts/tests/launcher-lifecycle.py`、全量离线矩阵及 Kotlin 降级小修。

---

## 本地复查路径

全部原始与中间对比产物保留在 `.artifacts/research/launcher-1383/`：
- APK/清单/签名/资源：`1036.*`、`1383.*`、`sign.diff`、`badging.diff`、`manifest.diff`、`res.diff`、`apkadded`、`apkremoved`、`apkchanged`
- 符号与字符串：`1032.sym`、`1036.sym`、`1383.sym`、`symboladded`、`symbolremoved`、`symbolchanged`、`symbol_summary.txt`，以及三个 Rust `.so` 的 `.dynsym.*`、`.rust_syms.{added,removed}` 与 `.strings.{added,removed}.txt`
- 未改基线预探输出：`probe_1036.txt`、`probe_1383.txt`
