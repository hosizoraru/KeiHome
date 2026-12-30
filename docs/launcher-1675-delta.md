# Home 1383 → 1675 全量差异与原生契约拆解

> **适配收口状态（2026-12-30）**：本文拆解的全部 10 组受影响原生解析器与 3 处 D 类架构变更（64 B 快捷标签 TLAB 克隆、`_MessageDecorationBoxState` 状态化角标压暗、离屏烘焙 `monet_tint` + 单页 5 点无重启实时重绘桥接）均已完成适配，并通过 48 目标零重叠指纹、23/23 ASan+UBSan 主机测试、89 例链接态 Unicorn、Release `125001577` `.text`/`.rodata` SHA-256 校验，以及 `hongkong`（`emulator-5584`，升级至 `Home 8.01.03.1675`，`PID 1241`，`capabilities=0x7ffff3ff`，零新增墓碑）全项真机验收。完整验收回执见 [launcher-native-matrix.md](launcher-native-matrix.md)。

分析日期为 2026-12-30，适配前的 KeiHome 基线为 `cc2b175d`。目标包 `系统桌面_RELEASE-8.01.03.1675-261221-12281611-R.apk` 的四个 ARM64 `.so` 及解压后的 `.gnu_debugdata`（`debug.elf` 与三座 Rust 库 `.debug.elf`）已提取留档至 `.artifacts/inputs/launchers/1675/`（下载目录原件未改动）。以下正文保留适配前的原始拆解与基线证据。

---

## 一、核心结论与四大根因主线

`1675` 是较 `1383`（`261207`）延后两周的 **`261221` 新主线**构建，但并非底层引擎或 ABI 换代（Flutter 仍为 `3.38.3-mi-1.17.31-beta1`，纯原生零 DEX，签名证书连续）。未修改的现有 27 组生产原生解析器在 `1675` 上已有 **17 组直接全绿通过（经 `1675.sym` / `1675.libapp_launcher.so.sym` 100% 核验 0 误报）**，其余 **2 组局部退化归零**（`transition_blur.drawer_idle`、`maml_icon.cover`）、**8 组 fail-closed 拒接**（`small_folder`、`labels`、`dock_glass`、`icon_dimming`、`monet_tint`、`monet_selection`、`pad_dock`、`pad_recents`）。

看似分散在 10 组解析器中的失配，追根溯源高度收敛到**四条工程主线**：

1. **主线 1 — L10n 外迁为资产表与对象池重排（A 类，波及 7 组解析器）**：
   小米将 `30,234` 条 `AppLocalizations*` 及各语种 `SafeLocalizations*` 子类从 Dart AOT 代码/对象池迁出为 `165` 个 `assets/flutter_assets/assets/l10n/*.json`（未压缩合计 `5.75 MB`），由新增的 `L10nAssetLoader` / `L10nAssetTable` 按需加载。此举令 `libapp.so` 净减 **2.97 MB**（`_kDartIsolateSnapshotData` 减 **2.20 MB**，最大对象池页由 `0x10e` 回落至 `0xcf`），但重排了对象池槽位，将高频共用常量 **`PP 0x6a28 → 0xf130`** 与 **`0x7ed8 → 0x8008`** 推过 ARM64 单指令 `LDR [x27, #uimm12*8]` 的 32 KiB 门槛（`0x8000`），展开为 2 条指令 `ADD + LDR`（每处 `+4 B`），连带撞掉 `transition_blur.drawer_idle`、`maml_icon.cover`、`labels`（`CellLayout` / `wrapDraggable`）、`pad_dock`（挂载门 #3）、`dock_glass`（Phone 闭包）、`monet_tint`（DemoBuild）与 `monet_selection`（`AppIcon.build`）。
2. **主线 2 — 实时角标飞跃/中继管线重写与 `ShortCutCommonMixin` 字段整体后移（B 类 + D 类，波及 3 组解析器）**：
   新增整套拖拽/文件夹联动角标动画管线（`RenderLiveBadgeRelayBox` +16、`FolderIconGetxController` +27、`_BadgeLiftAboveDragState` +9、`_MessageDecorationBoxState` +9、`_BadgeGlyphMetrics` +6、`BadgeFlightScaleScope` +5、`BadgeAlphaProduct` +4）。一方面，`ShortCutCommonMixin` 新增 7 个压缩字段（`_badgeInEditing`、`folderMsgAlpha`、`isBadgeGateOpen` 等），使前段字段偏移整体 **`+0x1c`**（`#0x67→#0x83`、`#0x73→#0x8f`、`#0x7b→#0x97`、`#0x83→#0x9f`、`#0xab→#0xc7`，且 `#0xff→#0x11b` 越过 `ldur` `+255` 上限展开为 `mov x17; ldr`）、后段偏移整体 **`+0x24`**（`#0x15b→#0x17f`、`#0x16b→#0x18f`、`#0x16f→#0x193`），连带击中 `labels`、`icon_dimming` 与 `monet_selection`；另一方面，**`MessageDecorationBox` 由 `StatelessWidget` 重写为 `StatefulWidget`（`_MessageDecorationBoxState`）**，`_buildDecoration` 不再直接调用 `Color.withAlpha`，而是将 `BadgeAlphaProduct` 延迟至 `RenderLiveBadgeRelayBox.paint → _MessageBoxPainter.paint` 绘制——构成 **`icon_dimming` 角标调暗的 D 类架构变更**。
3. **主线 3 — `Monochrome` 前景着色迁入离屏烘焙 + 第 7 个 `Should` 调用者（D 类，最高适配风险）**：
   `_MonochromeIconWidgetState.build` 彻底移除 `ColorFiltered` 前景滤镜构造，将其迁入 `_loadIcon`（`+0x248 B`）→ 全新 **`_bakeMonochromeForeground`**（`0x41c B`：`Paint.colorFilter=` → `_NativeCanvas.drawImageRect` → `endRecording` → `toImage`），在入缓存前即完成离屏烘焙。这对 **`monet_tint` 构成最高风险的 D 类架构变更**（仅替换前景探测位点仍不足以保证动态变色后既有缓存像素必然重绘）；同时，`AppDeleteConfirmAlertWidget` 拆出新方法 **`_buildNormalOrMonochromeIcon`**，使 `ShortcutIconGetxController.shouldUseMonochrome` 的全段直接 `BL` 调用者由 **6 个增至 7 个**（`x1` 传包名 ABI 仍完全兼容）。
4. **主线 4 — `DeviceConfig` / `RecentsViewController` `+4 B` 字段平移与 `PadRecentsPreShowTransform`（B 类 + 局部 D 类）**：
   `DeviceConfig` 字段整体 `+4 B`（`#0xd3→#0xd7`、`#0xd7→#0xdb`、`#0xeb→#0xef`、`#0xef→#0xf3`、`#0xf3→#0xf7`），`RecentsViewController` 字段整体 `+4 B`（`rotation: #0x103→#0x107`、`layoutType: #0x1bf→#0x1c3`）；`RecentsPageState.build` 帧扩容 `0x50→0x60` 并在第 3 个 `isPad` 分支（`0x372001a1→0x37200481`，`+0x5c B`）引入全新 **`PadRecentsPreShowTransform`** 有状态包装器（`pad_recents` 强走该路径后须真机验证动效与手势中断）。

---

## 二、版本总览与产物基线对比

| 项目 | 1383（当前主线基线） | 1675（新主线目标） | 变化说明 |
| --- | --- | --- | --- |
| 版本名 | `RELEASE-8.01.03.1383-261207-12101349-R` | `RELEASE-8.01.03.1675-261221-12281611-R` | 切入 `261221` 主线（晚两周） |
| `versionCode` | `801031383` | `801031675` | `+292` |
| APK 字节 / ZIP 条目 | 63,782,756 B / 947 项 | **62,259,706 B / 1,113 项** | 体积 `-1.52 MB`；新增 165 个 `l10n/*.json` |
| APK SHA-256 | `d3237f513c8002f4...06c392030` | `50d7ae1f321ba42264e28519593bb2ff57a7ee76d9978dc8c345c5f0bdea4010` | MIUI V3.0 签名证书连续（`c9009d01...49025`） |
| 构建流水线 | `cdp-pipeline-1796881579371` | `cdp-pipeline-1798445331883` | — |
| HyperLauncher / UI 修订 | `b1e50588` / `7eb92f08` | **`9abe8b28` / `ace0efc7`** | — |
| compile / min / target SDK | 36 / 35 / 36 | 36 / 35 / 36 | 仍为纯原生零 DEX（`dex=[]`） |
| Flutter | `3.38.3-mi-1.17.31-beta1` | `3.38.3-mi-1.17.31-beta1` | 未变 |
| `hyper_theme` / `hyperos` / `rust_maml_sdk` | `1.44.0` / `4.1.39` / `0.2.43` | **`1.46.1` / `4.1.40` / `0.2.46`** | — |
| `flutter_android_equiv` / `native_widget_sdk` | `0.0.10.13` / `275e6a63` | **`0.0.10.15` / `9a3350e0`** | `native_widget_sdk_version: 0.0.10.15 (518c50e)` |
| `hyper_launcher_libraries` / `frb` | `1272e5c7` / `2.7.0` | **`2e0e0200`** / `2.7.0` | — |
| Rust SDK（`app_launcher`） | `hyper_os_*` (9) `1.7.20261116`<br>`engine_*` (2) `1.7.20261130` | **`hyper_os_*` (9) `1.7.20261207`**<br>**`engine_*` (2) `1.7.20261209`** | `mi_wallpaper_manager 0.5.0` / `wallpaper_manager 0.4.0` 未变 |
| Rust SDK（`widget` / `resources`） | `3.9.20261102` (5) / `1.7.20260709` (1) | 同左 | 零升级 |
| `libapp.so`（`.text` / `.rodata`） | 34,073,936 B<br>（`.text 0x16a3b10` / `.rodata 0x903400`） | **31,103,256 B（`-2,970,680 B`）**<br>（`.text 0x161a2b0` / **`.rodata 0x6e9820`**） | `_kDartIsolateSnapshotData` `9,432,192 → 7,229,600 B`（`-2.20 MB`）；`_kDartVmSnapshot*` 字节大小不变 |
| `libapp_launcher.so` | 17,210,472 B | **17,240,104 B（`+29,632 B`）** | 领域符号仅小幅演进，两大 Rust 钩子全过 |
| `libnative_widget_sdk.so` | 2,874,248 B | **2,874,248 B（`+0 B`）** | 全文件仅 **8 字节**差异（版本串 `3 (cd5ee5d → 5 (518c50e`） |
| `libresources_frb.so` | 1,516,512 B | **1,516,512 B（`+0 B`）** | 去哈希符号 `+0 / -0`，`dynsym UND` `+0 / -0`，`setpriority@LIBC` 槽位不变 |
| `debug.elf` / 嵌入符号数 | 5,670,192 B / 89,092 | **3,517,400 B / 58,852（`-30,240`）** | `AppLocalizations*` `-30,234` 条 |
| Dart 序言入口数 / 最大对象池页 | 74,012 / `0x10e`（1,080 KiB） | **71,377 / `0xcf`（828 KiB）** | 均明显回落，序言索引容量 `81,920` 冗余增至 `10,543` |

> 留档四个 `.so` 的完整 SHA-256（`.artifacts/inputs/launchers/1675/`）：
> - `libapp.so`: `50e4c1a7915e58e6f9c3ea832c713f6e8a1cf1720a2108b94a3a8f3137df9778`
> - `libapp_launcher.so`: `23aaf856570cbb73bbf757196c70534da139ec3c77fdf8eeb382f07fd6cb0887`
> - `libnative_widget_sdk.so`: `180cac4a95c5bbf3caf53ecf4674582766ad66c289f8510a0f4b0d34f4ce59b0`
> - `libresources_frb.so`: `d9563807f2c36b8e72d29d9d78fc1321f2a9cc6d04348f66530670ace20cd571`

---

## 三、APK、清单、资源与三座 Rust 原生库变更

### 1. `AndroidManifest.xml`（去行号后净 diff 仅 35 行）
1. `versionCode` `801031383 → 801031675`、`versionName` 切至 `261221` 主线。
2. 新增导出设置页 **`com.miui.home.settings.LauncherPersonalAssistantSettingActivity`**（`label=@0x7f09004c` 即 `string/home_switch_personal_assistant`，`exported=true`，`permission="miui.permission.USE_INTERNAL_GENERAL_API"`，action `com.miui.home.action.LAUNCHER_PERSONAL_ASSISTANT_SETTING`）。
3. 收紧 **`com.miui.home.miclaw.LauncherToolService`** 权限保护：新增 `android:permission="com.aios.osbot.permission.BIND_APP_TOOL"`。
4. 其余全部组件契约（`com.miui.home.launcher.Launcher`、`IconCustomizeActivity`、`WallpaperPaletteProvider`、`TouchInteractionService`、`BadgeContentProvider`、`:safe_mode`）**零变更**。

### 2. Android 资源表与 Flutter 资产
- **Android 资源表**：总条目维持 `266` 项（无新增/删除），仅 1 项有内容变化——`string/recents_layout_style` 补齐了 `+65` 个多语言翻译。
- **Flutter 字体与资产**：`FontManifest.json` 与 `1383` 100% 字节一致；新增 **`165` 个 `assets/flutter_assets/assets/l10n/*.json`**（覆盖 `am`..`zh_TW`，未压缩 `5,751,195 B`），承载迁出 Dart 的多语言表。

### 3. 三座 Rust `.so`（经 `.gnu_debugdata` 反修饰去哈希与 `dynsym` 核实）
- **`libapp_launcher.so`（`+29,632 B`）**：
  - `hyper_os_*` (9) 由 `1.7.20261116` 升至 `1.7.20261207`，`engine_{platform,protocol}` 由 `1.7.20261130` 升至 `1.7.20261209`。
  - `.rela.plt` 保留 `setpriority@LIBC`（`0xffe220`）、`free@LIBC`、`prctl@LIBC`、`pthread_create@LIBC`。
  - 领域变更聚焦少量手势/过渡与后台启动控制（如新增 `back_controll::set_app_launching_but_not_resume`、`corner_radius_utils::rotate_corner_radii`、`AppHandleGestureManager` 异步阻塞派发；移除 `app_launching_tracker::mark*`、`read_nav_long_press_voice_assistant`、`apply_stacked_closing_policy`、`BroadcastUpdateGestureWindowManager::get_instance`）。
  - `MiuiWallpaperManagerInner::{do_bind_service,trigger_reconnect,get_service}`（字段偏移 `16/213/257/56`）与 `TaskStackChangeListenerInner::on_task_changed`（`TopTaskGuard` `+0x3e8`）契约 **100% 不变**。
- **`libnative_widget_sdk.so`（`+0 B`）**：符号表 `3,111 → 3,111`（`+0 / -0`），`dynsym UND` `+0 / -0`，全文件仅版本串 8 字节改变（`0.0.10.13 (cd5ee5d) → 0.0.10.15 (518c50e)`）。
- **`libresources_frb.so`（`+0 B`）**：符号表 `1,482 → 1,482`（`+0 / -0`），`dynsym UND` `+0 / -0`，`setpriority@LIBC` 仍在 `.rela.plt`（`0x16bdc8`）。

---

## 四、Dart AOT 全量子系统拆解

剔除 `AppLocalizations*` / `SafeLocalizations*`（`-30,234` 及各语种 `-9`）、共享 `:get:`/`:set:` 桩改名与 `_FfiCallback_*` 序号顺移后，真实非噪声符号差异为 **新增 687、移除 86、长度变化 2,841**（另 `dyn:get:*`/`dyn:set:*` 动态转发桩由 `0` 增至 `237`，例如 `ShortcutIconWidget.resolveSearchBarType:get:controller` 归一为 `ShortcutIconWidget.dyn:get:controller`，属编译期桩命名收敛而非新增运行风险）。

| 子系统 | 1675 关键变更（Dart 符号一手实证） | 对 KeiHome 的直接影响 / 关注点 |
| --- | --- | --- |
| **L10n 资产外迁（体积骤降主因）** | 移除 `30,234` 条 `AppLocalizations*` 与全部 `SafeLocalizations<Lang>` 子类；新增 `L10nAssetLoader`（`load`/`lookupSync`/`_readOrFallback`）、`L10nAssetTable`（`format`/`plural`/`_fillArgs`）及 `SafeLocalizations` 统一实现 | 正面收益：对象池页回落至 `0xcf`、序言数降至 `71,377`。副作用：池槽重排引发 `0x6a28 → 0xf130` 跨越 32 KiB 门槛（1→2 指令展开），波及 7 组解析器 |
| **实时角标飞跃/中继与折叠聚合（重大重构）** | **`MessageDecorationBox` 由 `StatelessWidget` 重写为 `StatefulWidget`**（移除 `build`/`_buildDecoration`，新增 `createState` + `_MessageDecorationBoxState.{build,_buildDecoration,_alpha,_scale,didUpdateWidget,dispose}`）；新增 `RenderLiveBadgeRelayBox`（16 方法，经 `paint → _MessageBoxPainter.paint` 自绘）、`_BadgeLiftAboveDragState`（9）、`_BadgeGlyphMetrics`（6）、`BadgeFlightScaleScope`（5）、`BadgeAlphaProduct`（4）；`FolderIconGetxController` 增 27 方法（`_animatePreviewMsg`、`_computeFoldAggregate`、`_handoffDemotedExposedBadge` 等）；`ShortCutCommonMixin` 增 10 方法与 7 个压缩字段（`_badgeInEditing`、`folderMsgAlpha`、`isBadgeGateOpen` 等） | **双重打击**：① `ShortCutCommonMixin` `+0x1c/+0x24` 字段平移撞掉 `labels`、`icon_dimming`、`monet_selection` 多处窄掩码与 `ldur` 上限；② `icon_dimming` 的角标调暗契约彻底失效，须转向 `MessageDecoration` 颜色字段或 `_MessageBoxPainter.paint` 新链路 |
| **Monochrome 前景离屏烘焙与卸载确认弹窗（最高风险）** | `_MonochromeIconWidgetState.build`（`0x480→0x464`）移除 `ColorFiltered` 前景构造；`_loadIcon`（`0x68c→0x8d4`，`+584 B`）新增调用 **`_bakeMonochromeForeground`**（`0x41c B`，使用 `Paint.colorFilter=` + `_NativeCanvas.drawImageRect` + `_NativePicture.toImage` 离屏合成后入缓存，并新增 9 处 `Image.dispose`）；`_composeAndCache` 移除原有二次 `Paint.colorFilter=`；**`AppDeleteConfirmAlertWidget` 新增 `_buildNormalOrMonochromeIcon`**（`0x1f8 B`）调用 `shouldUseMonochrome` | **`monet_tint` D 类高危**：前景滤镜由渲染树迁至入缓存前离屏烘焙，不仅须新增 `_bakeMonochromeForeground` 探测，还必须验证动态切换主题/调色板时已缓存烘焙图的失效与重绘；**`monet_selection` 6→7 调用者**：须纳入第 7 个直接调用者并保留 `x1` 包名 ABI 验真 |
| **图标 Drawable 句柄池与像素对齐** | 移除 `ShortcutInfoModel._setDrawableHandle`（`1,492 B`）；新增 **`DrawableHandlePool`**（9 方法：`acquire`/`_load`/`replace`/`invalidatePackage`/`_disposeLater`）、**`DecodedImageDrawable`**（6 方法：`asWidget`/`cloneHandle`/`imageProvider`）、`_DecodedImageProvider`（6）与 **`ApplyScope`**（8 方法：延迟 dispose 事务）；`StaticIcon._buildRawImage`（`0xf0`）与 `_SnappedRawImage.updateRenderObject`（`0xb8`）尺寸保持不变 | `monet_image_recovery` 基线直接通过（`RawImage.updateRenderObject+0x7c` 零变化），但新增 `DrawableHandlePool` + `ApplyScope` 改变了图标句柄生命周期，后续真机验收需确认高频切换/回收下无 `Image` 释放竞态 |
| **Pad 最近任务预显变换与分屏状态** | `RecentsPageState.build`（`0x8c4→0x928`，`+0x64 B`）在第 3 个 `isPad` 分支内新增 **`PadRecentsPreShowTransform`**（8 方法：`createState`/`_bindSources`/`watchPadRecentsPreShowTransform`/`_onTargetChanged`）；新增 `LauncherSplitState`（5 方法：pending split layout）与 `HotseatLayerGetxControllerPadNew.hotSeatTranslateX` | `pad_recents` 59 分支与 3 存储中仅 `RecentsPageState.build` 帧长（`0x50→0x60`）与分支 #7（`+0x34→+0x90`）失配；强走新包装器路径需慢放录屏验证预显与手势取消过渡 |
| **小文件夹 POCO 1×1 缩放合入主线** | `FolderBackgroundWidget._build1x1Background`（`0x1ac→0x20c`，`+96 B`）在末尾 `Inst\|find` 后内联了 `ldr w1, [x0, #0x12b]` 分支与 `_buildThemeBackgroundWidget → scalePocoTheme1x1Layer` 返回臂（此前仅见于 POCO 1383 独立路径） | `small_folder` 真正补丁位点（`build+0x80` 与 `_build1x1Background+0x70`）100% 未变，仅尾部结构判据需兼容新分支 |
| **RemoteCompose / Widget SDK `0.0.10.15`** | `NativeWidgetSdkApiImpl`（`+42`）、`AppWidgetHostViewState`（`+22`）、`FlutterImageViewController`（`+9/-3`）、新增 `PendingResetRetention`（9）、`RenderProjectedBackgroundClip`（7）、`ViewFocusInterceptorRegistry`（6）、`WidgetErrorCardDfx`（6）、`ModeSwitchTornDownRegistry`（5） | 不影响 KeiHome 生产原生钩子；仅离线脚本 `scripts/tests/launcher-lifecycle.py` 沿续 `1383` 的 `_RemoteComposeViewState._refresh` 报错 |

---

## 五、KeiHome 27 组原生解析器全量预检矩阵（基线 `cc2b175d`）

在未修改任何 C++ 代码的基线上，对 `.artifacts/inputs/launchers/1675/{libapp.so,libapp_launcher.so}` 运行 `run_native_resolver_fingerprint.py --dump-patches --check-no-overlap`，并对全部通过位点（含 6 处匿名闭包）逐一反查 `1675.sym` / `1675.libapp_launcher.so.sym` 确认 **0 误报、0 位点重叠**：

| # | 解析器 | 1675 预检 | 预言机实测 RVA / 精确断链摘要 | 根因分类 |
| --- | --- | --- | --- | --- |
| 0 | `arm64_dart_entry_index` | **通过** | `71,377 / 81,920`（耗时 `3.20 ms`） | — |
| 1 | `monochrome_gate` | **通过** | `MonochromeController.isSupportMonochrome+0xfc` (`0x1c392b0`) | — |
| 2 | `icon_highlight` | **通过** | `IconLightConfig.isHighLightEnabled+0x5c` (`0xcdaec4`)、`writer` (`0x1c31550`)、`stroke` (`0xcdad84`) | — |
| 3 | `recents_wb` | **通过** | `IconComposer.applyStyle+0x170` (`0x19dfb2c`, `slot=-16`) | — |
| 4 | `monet_image_recovery` | **通过** | `Image.clone` (`0x7e5b48`)、`RawImage.updateRenderObject+0x7c` (`0x16004b4`) | — |
| 5 | `carousel_idle` | **通过** | `prepare` (`0x13fe574`)、`eager` (`0x1404178`)、`visible` (`0x183b76c`)、`drag` (`0xab4d78`)、`host=2` | — |
| 6 | `label_state` | **通过** | `GridController.currentConfig` (`0x9da984`) 与状态图全过 | — |
| 7 | `dock_refresh` | **通过** | `ItemChangeProcessor.processItemsChanged` 刷新锚点精确命中 | — |
| 8 | `glass_material` | **通过** | `_DockGlassWidgetState.build` 闭包 (`0x117f8e0` / `0x117f9e4` / `0x117fa58`)、`setter` (`0xc811b4`) | — |
| 9 | `glass_capsule` | **通过** | `LauncherIndicatorState._buildCapsuleIndicator` 闭包 (`0x11daf54`, `admitted=0x2`) | — |
| 10 | `glass_folder_refresh` | **通过** | `_FolderBlurChildState` 全过 | — |
| 11 | `pad_dock_recent_max` | **通过** | `HotSeatsConstants2.recommendMaxCount+0x24` (`0x882d20`)、`_checkIfTasksChanged+0x6c` (`0x886068`) | — |
| 12 | `small_folder_scale` | **通过** | `FolderLayout1x1.calItemSize+0x1d4` (`0x166c4b0`) | — |
| 13 | `drawer_bg` | **通过** | `_resolveBlurStrategy` 闭包 (`0xd5d3f8` / `0xd5d4a4`)、`AllAppsScrimView._buildViewBlurLayer` 闭包 (`0x1571f10`) | — |
| 14 | `maml_hd_scale` | **通过** | `MamlImageDownsample.{rootTargetPxFor,quietTargetPx}` (`0x13921a8`/`0x13921b0`/`0x14bb884`) | — |
| 15 | `search_capsule` | **通过** | `OverlayGetxController.startGlobalSearchByWindow` (`0xe7174c`) | — |
| 16 | `wallpaper_reconnect`（Rust） | **通过** | `MiuiWallpaperManagerInner.{do_bind_service,trigger_reconnect,get_service}` (`0xcf4cc4`/`0xcf5a6c`/`0xcf7894`, `offsets=16/213/257/56`) | — |
| 17 | `top_task_guard`（Rust） | **通过** | `TaskStackChangeListenerInner::on_task_changed+0x3e8` (`0x9ef4b0`) | — |
| — | `bg_thread_priority`（PLT） | **通过** | `setpriority@LIBC` 在 `libapp_launcher.so`（`0xffe220`）与 `libresources_frb.so`（`0x16bdc8`）完好 | — |
| 18 | **`transition_blur`** | **局部退化** | `folder` (`0x89577c`) 与 `drawer` (`0xd5c978`) 通过；**`drawer_idle=0x0`**：`MamlIconWidgetState.build`（`0x9f0→0x9f8`）因 `+0x344` 池槽 1→2 展开将 `e+0x484..0x498` 后移 `+4 B` 至 `e+0x488..0x49c` | **A 类** |
| 19 | **`maml_icon_update`** | **局部退化** | `proxy_call` (`0x13cfe78`) 与 `clock_call` (`0x13cfe80`) 通过；**`cover=0x0`**：`MamlIconWidgetState.build` 后半段 `+0x914` 第二处同源池槽展开将 `MamlIconSnapshotCache.get - call_pc` 从 `0x248` 拉大到 `0x24c` | **A 类** |
| 20 | **`small_folder`** | **拒接** | `FolderBackgroundWidget.build`（`0x204`）未变；`_build1x1Background`（`0x1ac→0x20c`，`+96 B`）前 `+0x188` 字节（含 `+0x70` 补丁点）未变，仅尾部 `Inst\|find` 后新增 POCO 1×1 缩放分支 | **C 类** |
| 21 | **`pad_dock`** | **拒接（45/46 位点可用）** | Phase A 其余 26 项、Phase B 全部 15 项与隐藏浮窗 B16–B19 全可独立通过；**唯一失配点**为 `HomePageState._realBuild` 挂载闭包第 3 处 `TBNZ` 因池槽展开从 `0x37200361 (+0x6c)` 变为 `0x37200381 (+0x70)`（**同步波及 `pad_dock_hooks.cpp:187,416`！**） | **A+C 类** |
| 22 | **`pad_recents`** | **拒接（仅 1 函数受阻）** | 全部 10 处专用位点、3 处存储位点与 58/59 分支均独立通过；唯一失配为 `RecentsPageState.build`（`0x8c4→0x928`）帧扩 `0x50→0x60` 及分支 #7 引入 `PadRecentsPreShowTransform`（`0x372001a1→0x37200481`） | **B+D 类（局部）** |
| 23 | **`dock_glass`** | **拒接** | `Outer`/`Mode`/`BottomMargin`/`StackMaps`/`RecentsDispatch`/`ClipNone`/`FolderSnapshot` 全通过；共 **7 处**模式失配（`Phone` 2 处池展开、`CellWidth`/`CellHeight`/`RecentsEligibility` `DeviceConfig +4 B`、`RecentsTaskRadius` `layoutType +4 B`、`RenderObjectElement.mount` `MOVK` 展开与 `StatelessElement.build` CID 范围） | **A+B+C 类** |
| 24 | **`labels`** | **拒接** | `label_state` 及主体 `kLabelBuilder`/`kLabelLines`/`kLabelWrapper*`/`kLabelTextInit`/`kAppShadowGate`、`kAdaptiveMask`/`kBigStyle`/`kBigClip` 均通过；精确断链 4 处：`CellLayout._buildCellLayoutContent`（`+4 B` 池展开）、`WidgetFactory.wrapDraggable`（`+8 B` 池越过 `0x8000`）、`getPrefixAssetName`（`+0x1c/+0x24`）、`getTextColor`（`+0x1c` 阻塞全部 6 项外观门控），另 `FolderIconWidget._buildText` 闭包含 `#0xff→#0x11b` | **A+B 类** |
| 25 | **`icon_dimming`** | **拒接** | `build_disable`/`update_filter`/`font_refresh`/`kPair`/`ResolveMounted`/`titleBuilder` 全通过；精确断链 6 处：`_addDisableColor`/`_wrapWithDisable`/`_buildLayout`（`ShortCutCommonMixin +0x1c/+0x24`）、`FolderPreviewIcon._buildIconItem`（尾部 `x1→x3`）、`kStacked`（`+8 B` `b.ls` 偏移），以及 **`MessageDecorationBox` 转 `StatefulWidget` + `RenderLiveBadgeRelayBox → _MessageBoxPainter.paint`（D 类架构重写）** | **B+C+D 类** |
| 26 | **`monet_selection`** | **拒接** | `Has`/`Resource` 本体通过，但控制器字段 `+0x24`、多项 GDT/CID/匿名依赖窗口漂移、`_loadIcon` 离屏烘焙重写，且 **`AppDeleteConfirmAlertWidget._buildNormalOrMonochromeIcon` 成为第 7 个 `Should` 调用者**（`x1` 包名 ABI 保持兼容） | **A+B+C+D 类** |
| 27 | **`monet_tint`** | **拒接** | `Background`/`Mode`/`Identity`/`Controller`/FFI/CID 链路全部完好；**`_MonochromeIconWidgetState.build` 彻底移除前景 `ColorFiltered`，迁入 `_loadIcon → _bakeMonochromeForeground` 离屏烘焙**（另 `DemoBuild` `+4 B` 池展开） | **D 类（高危）** |

---

## 六、10 组异常解析器逐项深度诊断

### 1. `transition_blur.drawer_idle` 与 `maml_icon.cover`（纯 A 类，低风险）
- **根因文件**：`app/src/main/cpp/transition_blur_profile.cpp:25`、`app/src/main/cpp/maml_icon_update_profile.cpp:102,166`。
- **精确字节证据**：`MamlIconWidgetState.build`（`0x1488e88/0x9f0 → 0x11cff54/0x9f8`，`+8 B`）**零业务逻辑改动**，仅两处同源对象池常量由单指令越过 32 KiB 展开为 2 指令：
  - `+0x344`：`ldr x1, [x27, #0x6a28]` → `add x1, x27, #0xf, lsl #12; ldr x1, [x1, #0x130]`（`+4 B`），导致 `tagReaders` 检查点 `e+0x484..0x498` 平移至 `e+0x488..0x49c`；
  - `+0x914`：同一常量再次 1→2 展开（`+4 B`），位于 `BL MamlIconSnapshotCache.get`（`build+0x7ac`）之后，使 `get - call_pc` 从 `0x248` 变为 `0x24c`（`coverSite` 本体及 `RawImage` 构造全一致）。
- **最小适配方向**：`transition_blur` 对 `tagReaders` 的 `e+0x484` 片段做局部有界扫描（替代固定偏移）；`maml_icon_update` 改用 `DecodeBranch26` 反向搜索 `MamlIconSnapshotCache.get` 的唯一前驱调用点（或允许 `0x248`/`0x24c` 并核验 `build` 尾界）。

### 2. `small_folder`（纯 C 类，低风险）
- **根因文件**：`app/src/main/cpp/small_folder_material_profile.cpp:74-78`。
- **精确字节证据**：`FolderBackgroundWidget.build`（`0x17ca8e0/0x204 → 0x15103f4/0x204`）完全不变；`FolderBackgroundWidget._build1x1Background`（`0x17cb89c/0x1ac → 0x15113b4/0x20c`，`+96 B`）从 `+0x000` 到 `+0x188`（`BL Inst|find`）**100% 相同**（补丁点 `+0x70` `defaultIconLoad` 及 `+0x78` `0x37200281` 均未变），仅在 `+0x18c..+0x208` 新增 `ldr w1, [x0, #0x12b]; tbz w1, #4, +0x1c4` 并在新分支调用 `_buildThemeBackgroundWidget → scalePocoTheme1x1Layer`（原 `ret` 由 `+0x1a8` 移至 `+0x1c0`，另增第二返回点 `+0x208`）。
- **最小适配方向**：保留前 `+0x188` 全部结构校验，在 `poco1x1` 尾部允许该 `scalePocoTheme1x1Layer` 分支（校验 `call(392) == call(100)`、原 `ret` 在 `448` 与新分支 `ret` 在 `520`），不改写实际 1×1 补丁点语义。

### 3. `pad_dock`（A+C 类，低风险——**切记同步改 Hook 续接点！**）
- **根因文件**：`app/src/main/cpp/pad_dock_profile.cpp:563,692-693` **及 `app/src/main/cpp/pad_dock_hooks.cpp:187,416`**。
- **精确字节证据**：
  - `HomePageState._realBuild` 挂载闭包（`0x15517d4/0x788 → 0x129fc34/0x790`，`+8 B`）同样受两处 `PP 0x6a28 → 0xf130` 展开影响（`+0xd0` 与 `+0x540`）。第 2 处展开恰好落在第 3 处挂载门（`mount_normal`：`0x1551ccc +0x4f8 → 0x12a0130 +0x4fc`）的跳过区间内，令指令从 `0x37200361`（`tbnz w1, #4, +0x6c`）变为 **`0x37200381`（`tbnz w1, #4, +0x70`）**；门间距 `0x20c`/`0x1b8` 与目标 `_hotseatLayerSlot`（`0x64 B`）完全不变。
  - **高危隐藏坑**：`pad_dock_hooks.cpp:187` 硬编码原始词 `0x37200361`，**`pad_dock_hooks.cpp:416` 硬编码跳过续接点 `base + s.mount_normal + 0x6cu`**——在 `1675` 上 `0x12a0130 + 0x6c = 0x12a019c` 是一条 `BL` 指令（`0x97e87b0f`），若只改解析器不改 `pad_dock_hooks.cpp` 会直接跳进错误 PC 崩溃！正确续接点应为动态解码目标 `0x12a01a0`（`ldur x1, [x29, #-0x18]`）。
  - **下游全绿复验**：放宽该单处谓词后，Phase A 全 27 项、Phase B 悬浮 Dock 全 15 项（含 `_GestureModeHomeWidgetState.onTapDown` 缩短后动态提取 `0x2f→0x37`）与隐藏浮窗空帧守卫 B16–B19（`RendererBinding.drawFrame+0x314`）**全部 100% 通过**。

### 4. `pad_recents`（B + 局部 D 类，中风险）
- **根因文件**：`app/src/main/cpp/pad_recents_profile.cpp:886,900,1379`。
- **精确字节证据**：
  - `RecentsPageState.build`（`0x15651b0/0x8c4 → 0x12b3168/0x928`，`+0x64 B`）存在两处不兼容：① 帧长 `+0x08` 由 `sub x15, x15, #0x50`（`0xd10141ef`）扩至 **`#0x60`（`0xd10181ef`）**；② 第 3 处 `isPad` 分支（`+0x7c8 → +0x7d0`）由 `0x372001a1`（`tbnz w1, #4, +0x34`）变为 **`0x37200481`（`tbnz w1, #4, +0x90`，`+0x5c B`）**。
  - **语义增量**：该扩充的 fall-through 分支构造并初始化了全新有状态组件 **`PadRecentsPreShowTransform`**（CID `0x2461`，分配器 `0x1be72ac` 写入 4 个字段，配对 `_PadRecentsPreShowTransformState.{build,didUpdateWidget,_bindSources,_onTargetChanged}` 与 `watchPadRecentsPreShowTransform`）。
  - **下游全绿复验**：其余 10 处专用位点、3 处存储位点（`S0`/`S1`/`S2` 均精确跟踪 `0xeb→0xef`）、全部 **59/59 分支位点**及 `RecentsViewController` 字段偏移提取（`rotation: 0x103→0x107`、`layoutType: 0x1bf→0x1c3`）均在离线复验中直接通过。
- **适配风险**：强制走新 fall-through 路径会挂载 `PadRecentsPreShowTransform`，在适配阶段须真机慢放验收进出最近任务、旋转、手势取消与连续重入动效。

### 5. `dock_glass`（A+B+C 类，中风险）
- **根因文件**：`app/src/main/cpp/dock_glass_profile.cpp`、`dock_glass_patterns.inc`、`scripts/tests/dock-glass/generate_patterns.py`。
- **精确字节证据**：`Outer`、`HotseatBg`、`Mode`、`BottomMargin`、`StackMaps`（位图与根掩码 `0x05`/`0x0f`/`0x1a` 全通过）、`RecentsDispatch`（`201,533 → 151,117` 条，唯一根）、`ClipNone`（`RenderStack.paint`）与 `FolderSnapshot` 均原样通过；全部失配严格集中在 **7 个生成模式角色**：
  1. `Phone`（`_HotseatWidgetState` 内层闭包，`0x48c → 0x494`，`+8 B`）：`+0x1b4` 与 `+0x35c` 两处 `PP 0x6a28 → 0xf130` 展开，背景调用由 `+0x1f0` 移至 `+0x1f4`。
  2. `CellWidth`（`GridController.dockCellWidth`，`0x90`）与 `CellHeight`（`GridController.dockCellHeight`，`0x84`）：仅 `+0x4c` `DeviceConfig.isPad` 字段 `0xeb → 0xef`。
  3. `RecentsEligibility`（`RecentsSuperellipseConfig._resolveEligibility`，`0x2e0`）：仅 `+0x70`（`0xef → 0xf3`）与 `+0xe0`（`0xeb → 0xef`）两处 `DeviceConfig` 字段。
  4. `RecentsTaskRadius`（`RecentUtils.getTaskCornerRadius`，`0xcc`）：仅 `+0x4c` `layoutType` 字段 `0x1bf → 0x1c3`。
  5. `RecentsRenderMount`（`RenderObjectElement.mount`，`0x100 → 0x104`，`+4 B`）：`+0x60` 范围比较 `0xf3 → 0xf9`，且 `+0xd8` GDT 派发偏置 `0xfaf3 → 0x1116a` 跨 65,536 展开为 `MOVZ + MOVK`。
  6. `GlassStatelessBuild`（`StatelessElement.build`，`0x168`）：仅 `+0xd0` 范围比较 `0x1a0 → 0x1a1`。
- **最小适配方向**：仅替换这 7 处角色模式（优先用跨角色字段同源校验与双长度 GDT 编码收口，避免全局通配 `LDUR`/`CMP`）即可令整套下游 `StackMaps`/`RecentsDispatch`/`ClipNone`/`FolderSnapshot` 零改通过。

### 6. `labels`（A+B 类，中低风险）
- **根因文件**：`app/src/main/cpp/launcher_label_profile.cpp`、`launcher_label_patterns.inc`、`launcher_appearance_patterns.inc`。
- **精确字节证据**：`ResolveLauncherLabelState` 已通过；`ResolveLauncherLabels` 中 `kLabelBuilder`、`kLabelLines`、`kLabelMeasure`、`kLabelWrapper*`、`kLabelCellGridBodyExpanded`（`field=0x10f`）、`kLabelGridVisibility`+尾段、`cellStackInit`、`kLabelTextInit`、`kAppShadowGate`+`Join`、`kAdaptiveMask`、`kBigStyle`、`kBigClip`、`kNormalShadow` 全部通过。精确断链共 4 处（外加 1 处闭包字段变化）：
  1. `CellLayout._buildCellLayoutContent`（`0x138 → 0x13c`，`+4 B`）：`+0xdc` 处 `PP 0x6a28 → 0xf130` 展开，直接撞断 `kLabelCellListInit@cell+0xbc`（引发首个拒接 `ambiguous page visibility graph`）。
  2. `WidgetFactory.wrapDraggable`（`kLabelDragFactory`，`0x430 → 0x438`，`+8 B`）：`+0x3dc` 池偏移 `0x7ed8 → 0x8008` 跨过 32 KiB 门槛展开（另前段 `+4 B`），`drag_post0` 从 `+0x394` 移至 `+0x398`。
  3. `ShortcutIconWidget.getPrefixAssetName`（`kLabelPrefix`，等长 `0x74`）：`+0x18` `#0x73 → #0x8f`（`+0x1c`）、`+0x30` `#0x15b → #0x17f`（`+0x24`）、`+0x44` GDT `#0xf83 → #0xf89`。
  4. `ShortcutIconWidget.getTextColor`（`kTitleColor`，等长 `0xb8`）：仅 `+0x44` `#0x83 → #0x9f`（`+0x1c`），单点导致全部 6 项外观门控归零。
  5. **连带注意**：`ShortcutIconWidget._buildTextWidget`（`0x79c → 0x7a4`，`+8 B`）在 `+0x44` 与 `+0x688` 因 `#0xff → #0x11b` 展开为 `mov x17, #0x11b; ldr w1, [x0, x17]`；`FolderIconWidget._buildText` 闭包（`0x151b05c`）同样在 `+0x34` 使用 `mov x17, #0x11b; ldr`，适配 `kFolderTextClosure` 与 `source_width` 检查时需同步覆盖。

### 7. `icon_dimming`（B+C+D 类，中高风险）
- **根因文件**：`app/src/main/cpp/icon_dimming_profile.cpp`。
- **精确字节证据**：`IconDisableFilter.buildDisableIcon`、`IconDisableFilter._updateFilter`、`DeviceConfig._refreshIconsAfterFontScaleChanged`（含全部 8 处 `ResolveMounted` 栈槽校验）、`PairUtils.buildPairIconWidget`（`kPair`）与 `titleBuilder`（`ShortcutIconWidget._buildTextWidget` 标题色写入）全部直接通过。精确断链共 **6 处**：
  1. `ShortcutIconWidget._addDisableColor`（等长 `0x124`）：`+0x28` `#0x7b → #0x97`（`+0x1c`），`+0x34`/`+0x58` `#0x15b → #0x17f`（`+0x24`），撞破窄掩码与硬编码白名单（首个拒接点）。
  2. `BigShortcutIconWidget._wrapWithDisable`（等长 `0x90`）：仅 `+0x28` `#0x7b → #0x97`（`+0x1c`）。
  3. `ShortcutIconWidget._buildLayout`（`0x6c4 → 0x6cc`，`+8 B`）：`+0x44` `#0xab → #0xc7`（`+0x1c`）、`+0x50` `#0x67 → #0x83`（`+0x1c`），另有 2 处 `PP 0x6a28 → 0xf130` 展开（`+0x31c`/`+0x5e8`）与 `#0x15b → #0x17f`（`+0x454`）。
  4. `FolderPreviewIcon._buildIconItem`（`0x788 → 0x91c`，`+404 B`）：禁用切片本体 `+0x690..+0x6e0`（含补丁点 `+0x6e0: ldur x0, [x29, #-0x18]`）完全一致，仅末尾跟随指令 `kFolderDisableSlice[21..22]` 由 `mov x1, x0; ldur x0, [x29, #-8]` 变为 `mov x3, x0; stur x3, [x29, #-0x18]`。
  5. `MultipleSplitIconWidget._buildStackedIcons`（`kStacked`，`0xc60 → 0xc68`，`+8 B`）：`+0x24` `b.ls` 由 `0x54005769` 变为 `0x540057a9`，且 `WidgetReturn` 上界 `0xc60` 需扩至覆盖 `0xc68`（另 `_AssetShortCutIconWidgetState._buildIconWidget` 等长 `0x530`，头 12 字与掩码匹配，仅需在放开前序检查后复核其完整返回尾声）。
  6. **D 类架构重写 — 角标调暗（`MessageDecorationBox` → `_MessageDecorationBoxState` + `RenderLiveBadgeRelayBox`）**：
     - 旧 `MessageDecorationBox.{build,_buildDecoration}` 已删除，由 `_MessageDecorationBoxState._buildDecoration`（`0x11e0268`，`0x338 B`，帧 `0x80`）取代；
     - `_buildDecoration` 不再调用 `Color.withAlpha`，改为读取/懒初始化（`0x1d036f0` `_InitLateFieldStub`）颜色字段（`[x1, #0x33]`/`#0x37`）直接写入 `MessageDecoration`（`[x1, #0x3f]`/`#0x43`），实际透明度乘积（`BadgeAlphaProduct`）与绘制下沉至 **`RenderLiveBadgeRelayBox.paint`（`0xf7fd24`）→ `_MessageBoxPainter.paint`（`0x17ea580`）**；
     - **策略建议**：前 5 处均为低风险 B/C 类修复，可先恢复全部主图标/大图标/文件夹/双开/标题压暗；角标压暗为可选子能力，须专门反汇编 `_MessageBoxPainter.paint` 与 `MessageDecoration` 颜色构造后再决定是拦截 `MessageDecoration` 字段写入还是挂接 `_MessageBoxPainter.paint`。

### 8. `monet_selection`（A+B+C+D 类，中高风险）
- **根因文件**：`app/src/main/cpp/selection_profile.cpp:361,395-450,474`、`monet_selection_patterns.h`、`scripts/tests/monet-selection/{generate_contracts.py,audit_fixture.py}`。
- **精确字节证据**：
  1. **第 7 个 `Should` 调用者（ABI 兼容）**：全段扫描 `ShortcutIconGetxController.shouldUseMonochrome`（`0xd69570`）恰有 **7 个**直接 `BL` 调用者——除原有 6 个（`IconCacheV2.getDesktopIconImage`、`IconCustomizePreviewGetxController._updateMonochromeState`、`PairSubIcon` 闭包、`FolderPreviewIcon._buildFallbackIcon`、`DeleteIconContainer._buildNormalOrMonochromeIcon`、`AppIcon.build`）外，新增 **`AppDeleteConfirmAlertWidget._buildNormalOrMonochromeIcon`**（`0x1546500/0x1f8`，在 `+0x40` `0x1546540` 处 `BL 0xd69570`），同样通过 `[x0, #0xc3]` 解压包名入 `x1`（完全遵循既有 ABI）。
  2. **控制器字段 `+0x24` 与 `DeviceConfig +4 B`**：`Should`（`0xf3→0xf7`）、`Update`（`0x15b→0x17f`、`0x16b→0x18f`、`0xf3→0xf7`）、`Init`（`0x16f→0x193`）、`UpdateCallback`（`0x15b→0x17f`、`0x16b→0x18f`）。
  3. **多处辅助与依赖漂移**：`FolderPreviewIcon.build`（`0x3dc→0x3d4`，参数寄存器重排）、`AppIcon.build`（`+8 B` 池展开）、`_loadIcon`（`0x68c→0x8d4` 引入 `_bakeMonochromeForeground`）、以及 `MonochromeParser.parseMonochromeResId` / `_StringBase._interpolate` / `BaseHandler.executeSync` / `ever` / 多个 `0x80 B` 匿名分配器窗口的 CID/GDT 漂移（其中 `allocateOneByteString` 慢路径 `+0x78` 暴露了匿名窗口误涵邻近函数的敏感性）。
  4. **离线可行性已验证**：Codex 内存中以显式新增可选第 7 调用者角色重生成双样本闭图后，全套 `ResolveMonetSelection`、入边计数（`Has/Should/Update/Resource = 2/7/2/1`）、池槽互异与 `x16` 安全检查均通过。

### 9. `monet_tint`（D 类，**最高风险**）
- **根因文件**：`app/src/main/cpp/monet_tint_profile.cpp:273-300,344-347`、`monet_tint_variants.h`、`monet_tint_bridge.S:158-177`。
- **精确字节证据**：
  - `BackgroundClosure`（`0x11d1494`）、`_ColorFilter.mode` 构造（`0x7900c0`）与 FFI（`0x7901c0`）、`Object.==`/`ColorFilter.==`（CID `0x27c5→0x2751`）、`RenderSetter`/`LayerSetter`、`MonochromeController.{init,to,onInit,_loadCurrentSettings}` 与 `RxObjectMixin.value=` **全部直接通过**。
  - **关键架构变化**：`_MonochromeIconWidgetState.build`（`0x1489f5c/0x480 → 0x11d1030/0x464`）已**彻底移除**原 `+0x2d8` 处的 `ColorFiltered` 包装构造（直接构造儿童数组）；前景滤镜常量（`PP 0xc0360 → 0x9c000`，仍与 `_ResIdDrawableDemoWithStateState.build+0x1d8` 共享同一常量池槽）已迁入全新 **`_MonochromeIconWidgetState._bakeMonochromeForeground`**（`0x1c04cbc/0x41c`，由 `_loadIcon+0x544` 调用），经 `Paint.colorFilter=`（`+0x200`）→ `_NativeCanvas.drawImageRect`（`+0x21c`）→ `Paint.blendMode=`（`+0x2e0`）→ `drawImageRect`（`+0x2fc`）→ `endRecording`（`+0x304`）→ `_NativePicture.toImage`（`+0x32c`）烘焙成位图后再写入 `MonochromeIconCache.put`（`_loadIcon+0x680`）。
  - 另 `_ResIdDrawableDemoWithStateState.build`（`0x204→0x208`）因 `+0x1c8` 池加载 1→2 展开将过滤池槽由 `+0x1d4` 推至 `+0x1d8`。
- **核心风险预警**：即使按 `_loadIcon → _bakeMonochromeForeground → Paint.colorFilter=` 恢复前景常量绑定，并在 `_ColorFilter.__initMode` 拦截着成新色调，**由于前景已提前烘焙进 `MonochromeIconCache` 位图缓存，仅靠旧的 `ColorFilter` 相等性失效（`RenderSetter`/`LayerSetter`）未必能触发已缓存图标重烘焙**！在适配 `monet_tint` 前必须专门审计 `MonochromeIconCache` 失效路径并在真机验证壁纸换色/主题切色后前景实时刷新。

---

## 七、Java / `LauncherBuildVersions` / 离线脚本与 `MiuiBackGestureHook` 共存

- **Java / Xposed / Manifest 契约（0 破坏）**：KeiHome 不引用新增的 `LauncherPersonalAssistantSettingActivity` 或收紧权限的 `LauncherToolService`；全部既有交互契约（`Launcher`、`ICON_CUSTOMIZE`、`WallpaperPaletteProvider`、`NativeMonetSocketBroker`、`ThemeChangeSignals`）完整保留。
- **`LauncherBuildVersions.kt`（100% 兼容）**：已用源码正则直接实测 `1675` APK 内未压缩（`STORED`）的三座 `.so`：`libapp_launcher.so` 命中 18 个 crate（精确识别 `hyper_os_* 1.7.20261207` ×9、`engine_* 1.7.20261209` ×2）、`libnative_widget_sdk.so` 命中 7 个、`libresources_frb.so` 命中 3 个；`flutter-version.txt`、`build_info.txt`、`pubspec.lock.txt` 均与解析格式完全一致。
- **`MiuiBackGestureHook` 共存（5/5 直接通过）**：在 `1675/libapp.so` 与 `1675/libapp_launcher.so` 上直接运行本地 `MiuiBackGestureHook/miui-home-hyos-native/tests/run_resolver_image_regression.py` 全部 **PASS**（dart feature `13.5 ms`、dart contextual action `4.5 ms`、launcher side `22.4 ms`、launcher long-press `7.8 ms`、launcher SfAnim start `8.4 ms`）；后续完成 KeiHome 1675 适配后须按惯例补跑双模块双向交叉打桩 0 重叠验证。
- **`scripts/tests/launcher-lifecycle.py`**：与 `1383` 相同，仍因 `_RemoteComposeViewState._refresh` 已重构移除而报 `ValueError`。

---

## 八、建议的分阶段适配路线（后续开工参考）

鉴于 `1675` 同时包含“高频无害偏移（A/B 类）”与“三个真实渲染架构改动（D 类）”，建议分 4 个独立阶段推进、每阶段单独过主机 ASan/UBSan + 48 样本零漂移 + Unicorn 链接态验真后再推进下一阶段：

1. **阶段 1 — 零风险 A/B/C 类快速收口（先恢复 5 组）**：
   - `transition_blur.drawer_idle` 与 `maml_icon.cover`（消除 `MamlIconWidgetState.build` 固定偏移）；
   - `small_folder`（兼容 `_build1x1Background` 尾部新增 POCO 缩放分支）；
   - `pad_dock`（**同步更新 `pad_dock_profile.cpp` 与 `pad_dock_hooks.cpp:187,416` 动态续接点**，立刻一次性恢复全部 46 处 Pad Dock + 悬浮 Dock + 隐藏空帧守卫）；
   - `labels`（修复 `CellLayout` / `wrapDraggable` 池展开、`getPrefixAssetName` / `getTextColor` `+0x1c/+0x24` 与 `_buildTextWidget`/`FolderIconWidget._buildText` `#0x11b` 展开，同步找回 6 项桌面外观门控）。
2. **阶段 2 — 中风险结构与生成表更新（恢复 2 组）**：
   - `dock_glass`（仅针对 7 个失配角色收敛字段同源校验与双长度 GDT 编码，避免模式表膨胀）；
   - `pad_recents`（放开 `RecentsPageState.build` `0x60` 帧与 `0x37200481` `PadRecentsPreShowTransform` 构造证明，标注真机慢放动效验收项）。
3. **阶段 3 — `icon_dimming` 分拆落地（主图标先行，角标专项审计）**：
   - 先更新 `_addDisableColor` / `_wrapWithDisable` / `_buildLayout` / `FolderPreviewIcon._buildIconItem` / `kStacked`（恢复图标与标题压暗，保留角标压暗 fail-closed 可选降级）；
   - 再专项反汇编 `_MessageBoxPainter.paint`、`MessageDecoration` 与 `BadgeAlphaProduct` 设计 1675 角标压暗挂点。
4. **阶段 4 — Monet 双引擎攻坚（`monet_selection` + `monet_tint`）**：
   - `monet_selection`：引入可选第 7 调用者角色 `AppDeleteConfirmAlertWidget._buildNormalOrMonochromeIcon`（同步更新 `selection_profile.cpp`、`generate_contracts.py`、`audit_fixture.py`），重生成去重闭图并收紧匿名分配器窗口敏感度；
   - `monet_tint`：以 `_loadIcon → _bakeMonochromeForeground → Paint.colorFilter=` 作为新前景常量锚点（保留旧版兼容），**同时前置审计 `MonochromeIconCache` 失效路径**并在真机实测壁纸切色/深浅色切换下前景烘焙图是否即时刷新；最后复核 `DrawableHandlePool` + `ApplyScope` 下的 `monet_image_recovery` 稳定性。

---

## 本地复查产物路径

全部原始与中间对比产物保留在 `.artifacts/research/launcher-1675/`（以及留档库 `.artifacts/inputs/launchers/1675/`）：
- 清单、资源与签名：`1675.manifest`、`1675.manifest.clean`、`manifest.clean.diff`、`1675.res`、`res.diff`、`1675.badging`、`1675.sign`、`1675.pubspec.lock.txt`
- 符号差分：`1383.sym`、`1675.sym`、`symbol_added_clean.txt`、`symbol_removed_clean.txt`、`symbol_size_changed_clean.txt`，以及三座 Rust `.so` 的 `1675.lib*.{sym,dynsym}` 与 `lib*.rust_syms.{added,removed}`
- 基线指纹预探：`probe_1675.txt`、`probe_1675.json`
