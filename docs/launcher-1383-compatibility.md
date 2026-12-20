# Home 1383 适配、真机验收与可扩展功能路线图

[适配前的 1036 → 1383 全量差异拆解](launcher-1383-delta.md) 记录了基线 `b3d5ac86` 下的二进制变化与预检结果。本文记录最终落地的解析与桥接适配、全量离线回归与 `hongkong`（HyperOS 4.1 Phone AVD）真机验收证据，以及基于 `1383` 新机制整理的可扩展 / 可完善功能建议。

完整运行与验收产物保留在 `.artifacts/research/launcher-1383/`（含 `baseline_before.json`、`after_stage3_1383.json`、`hongkong-deploy-evidence/` 与 `qa/` 截图）。

## 一、解析与桥接适配改动

所有改动均保持严格 fail-closed（全量扫描 `count == 1`）、零版本/哈希分支与防合约膨胀：

1. **Dart 对象池（`PP`）容量越过 1 MiB 边界**：
   - `1383` 的对象池最大页偏移升至 `0x10e`（`1,080 KiB`），触发 `0x100000` 上限。将 `selection_profile.cpp`、`scripts/tests/monet-selection/generate_contracts.py` 与 `monet_tint_profile.cpp` 的 `PoolPair` 槽位上限统一提升至 `0x200000`（`2 MiB`）。
2. **Dock 玻璃与 Recents 裁剪（`dock_glass_profile.cpp`、`scripts/tests/dock-glass/generate_patterns.py`、`fixtures.json`、`dock_glass_patterns.inc`）**：
   - `generate_patterns.py` 新增 `RenderStack.paint` 的 `MOVN x17`（`0x92800011`）掩码、线程静态表 `STR`（`[x26, #0x78]` 后的 `0xf9000000`）掩码，以及 16/32 位与 12 位派发表偏置（`mov x17, #bias; add x30, x0, x17; ldr x30, [x21, x30, lsl #3]` 与 `add x30, x0, #uimm12; ldr x30, [x21, x30, lsl #3]`）掩码。
   - `dock_glass_profile.cpp` 的 `Match` 与 `DispatchRole` 同步支持 `RenderObjectElement.mount` 在 `1383` 中退化为 12 位立即数的 `add x30, x0, #0xd85`（`0x9136141e`）派发形态。
   - 纳入 `1383` 捕获 Flutter `ClipRSuperellipse`/`ClipRRect` 真实函数体变更，同时因上述规范化折叠历史重复变体，`dock_glass_patterns.inc` 反而净减至 3,658 行。
3. **桌面外观 6 处门控与图标调暗（`launcher_appearance_patterns.inc`、`launcher_label_profile.cpp`、`icon_dimming_profile.cpp`）**：
   - 掩码 `launcher_appearance_patterns.inc` 中 5 处漏掩码的静态表 `ldr x0, [x0, #slot]`，并对 `BigIconDesktopStyle.wrap` 4 处参数寄存器顺序互换词改用 `FindWhere` 校验两组完整一致元组（`order_a` 或 `order_b`）。
   - 放宽 `icon_dimming_profile.cpp` 中窄对象池掩码，并适配 `ShortcutIconWidget._buildLayout` 栈帧扩增（`0x38 → 0x40`）与热座条件插入，改为在 `[0x120, 0x1a0]` 内唯一扫描 `GetBuilder` 图标 ID 对象池槽位。
4. **Monet 选色（`selection_profile.cpp`、`scripts/tests/monet-selection/generate_contracts.py`、`contract_inventory.json`、`monet_selection_patterns.h`）**：
   - 静态表规范化支持 `STR`（`0xf9000000`），并新增两个可选角色 `AppIconBuild`（`AppIcon.build`）与 `PairSubIcon`（`PairUtils._buildPairNormalSubIcon` 后的分屏组合子图标闭包），两者均向 `shouldUseMonochrome` 传入标准包名 `String`，在 `CheckIncoming` 中强制成对出现并计入精确入边校验，自动将应用抽屉与分屏快捷方式子图标纳入 KeiHome 每应用 Monet 策略管控。
5. **Monet 染色与 RawImage 恢复（`monet_tint_variants.h`、`monet_image_recovery_resolver.cpp`、`scripts/tests/monet-image-recovery/generate_contracts.py`、`monet_image_recovery_patterns.h`）**：
   - 重新生成 `monet_tint_variants.h` 覆盖 `1383` 的 `_MonochromeIconWidgetState.build`（`+28 B`）。
   - 在 `RawImage.updateRenderObject` 与 `RawImage.createRenderObject` 中识别并规范化内联 `Alignment` 去虚化 CID 检查（`ldur x1, [xN, #-1]; ubfx x1, x1, #12, #20; mov x17, #cid; cmp x1, x17; b.eq`），`monet_image_recovery_patterns.h` 在覆盖全部 23 份样本的同时收敛至 14 组形态（34 行）。
6. **Pad Dock、1×1 小文件夹与文件夹材质刷新（`pad_dock_profile.cpp`、`small_folder_material_profile.cpp`、`launcher_glass_material_profile.cpp`）**：
   - `pad_dock_profile.cpp` 对 `AppLauncherHelper.startApp` 动态解码 `bl fold_large` 后的负 8 字节对齐栈槽 `stur x0, [x29, #slot]`（同时覆盖 `-0x20` 与 `1383` 的 `-0x10`）并匹配对应 `ldur x<rt>, [x29, #slot]`。
   - `small_folder_material_profile.cpp` 支持 `1383` `FolderBackgroundWidget._build1x1Background` 新增的 `b.ne/add/b/add` 分支与 POCO 1×1 尾部调用链（核心补丁点 `entry + 112` 不变）。
   - `launcher_glass_material_profile.cpp`（离线 `#ifndef __ANDROID__` 文件夹刷新研究角色）对 `_FolderBlurChildState.initState` 中两处 `mov x17, #rxField`（`0x123 → 0x12f`）掩码并由原有双点一致性逻辑校验。
7. **过渡模糊、轮播空闲与 MAML 图标刷新（`transition_blur_profile.cpp`、`carousel_idle.*`、`maml_icon_update.*`）**：
   - `transition_blur_profile.cpp` 协同校验 `MamlIconWidgetState.build` 与抽屉初始可见回调的 `-4 B` 字段布局（`0x5b/0x63` 与 `0x57/0x5f` 不可混配）。
   - `carousel_idle` 将硬编码在 `carousel_idle.S` 中的 `mov x17, #0x143` 改为数据槽 `kh_card_id_offset`（`ldr w17, .Lid_offset`），由解析器校验 `toMamlWidgetInfoModel`（`0x143`/`0x147`）与 `_buildMamlWidgetFromPrepared`（`0xd7`/`0xdb`）布局一致后动态写入，并在 `test-carousel-idle-arm64.py` 增加 `0x147` 投毒仿真用例。
   - `maml_icon_update` 将硬编码在 `maml_icon_update.S` 中的 `ldur w17, [x16, #0x33]` 改为动态注入槽 `kh_update_clock_flag`（兼容 `0x33`/`0x2f`），`coverSite` 同步接纳 `0x4f` 偏移，并在 `test-maml-icon-update-arm64.py` 增加双布局投毒仿真用例。

## 二、离线回归、ASan/UBSan、Unicorn 与 MBGH 共存验证

| 验证项 | 范围与命令 | 结果 |
| --- | --- | --- |
| 统一解析器指纹 + ASan/UBSan | `run_native_resolver_fingerprint.py --image 1383 --sanitize` & `--all-inventory --baseline baseline_before.json --sanitize` | `1383` 全 19 项通过；全部 22 份历史样本（`7722`–`1036` + MAML）**0 漂移**、ASan/UBSan 0 报错 |
| Pad Dock / Pad Recents / TopTaskGuard | 全部 23 份样本 + `pad-5490` 负样本（ASan/UBSan） | 23/23 通过（`1383`: `pad_dock=1 fl=1`, `pad_recents=1 b=59 s=3`, `top_task_guard=0x9ed7e8`）；`pad-5490` 准确 fail-closed 拒绝 |
| 补丁零重叠 & MBGH 共存 | `1383` 153 处 KeiHome Dart 补丁点自检 + 对照 `MiuiBackGestureHook`（`440cae5`）13 处 Dart 站位 | 内部重叠 **0**；KeiHome ↔ MBGH（16 B 窗口）重叠 **0** |
| Monet Image Recovery | `monet-image-recovery/validate.py --verify-generated`（全部 23 份样本） | 合约表字节级重生成一致；`1383` 13 正/137 负用例 + `54×23=1,242` 项 Unicorn 仿真 + 完整 Release 原生编译通过 |
| Monet Tint | `monet-tint/validate.py --library 1383 --require-emulation` | 26 项拒绝用例 + 69 项 AArch64 Unicorn 仿真通过 |
| Labels 23 样本 + 链接态桥接 | `launcher-labels/run.py`（全部 23 份样本 + `1383` 6 项外观门控符号断言） | 23/23 通过；17,004 源态 + 17,004 链接态 ARM64 用例通过；`1383` 6 项门控与 `1383.sym` 字节一致 |
| ARM64 桥接仿真 & Release  parity | `carousel_idle`、`maml_icon_update`、`pad_dock`（40 桩）、`pad_recents`（2,424 B）、`transition_blur`、`drawer_idle`、`dock-glass` 几何（54,173 项） | 全部通过；APK 内剥离 `.so` 与未剥离 `.so` 的 `.text`（`f4798d2b4f58d934...`）与 `.rodata`（`446ef54519b14fc5...`）SHA-256 完全一致 |
| JVM 单元测试 | `scripts/checks.py --run desktop-state` & `desktop-materials` | 全部 `BUILD SUCCESSFUL` |

> [!NOTE]
> `test-top-task-guard-arm64.py` 的 APK 载荷字节一致校验通过（`68 B, sha256=22757fda9eadc860`），但脚本在 macOS Unicorn 2.1.4 仿真第 2 个用例时因模拟器 CPU 异常中断（与本次变更无关，`top_task_guard_bridge.S` 未改动，且真机 `1383` PID `12392` 已实测正常安装运行）。

## 三、`hongkong` AVD 真机验收（Home `1032 → 1383`）

- **设备与环境**：Phone AVD `hongkong`（`emulator-5584`，`OS4.0.100.1.XFRCNXM`，Android 17 / API 37，`1120×2436 @ 480 dpi`）。
- **构建与安装**：
  - 原地覆盖安装 `.artifacts/inputs/launchers/1383/launcher.apk`：`com.miui.home` 升至 `versionCode=801031383`（`RELEASE-8.01.03.1383-261207-12101349-R`）。
  - 通过 `scripts/deploy-hyperos-avd.py --serial emulator-5584 --reload-native --rollback-on-failure` 原地更新 KeiHome Release（`124001420 → 124001421`）：Java API 102 热重载观察到 `success=9, failed=0, unknown=0`，`system_server`（PID `9765`）与 `com.android.systemui`（PID `10572`）均未重启。
- **原生初始化与全能力握手（新桌面进程 PID `12392`）**：
  - `KeiHomeMonet`: `native_init accepted hyos_spawner`、`KeiHomeLspMadvise` 挂钩 `libhyper_os_flutter.so`；
  - `KeiHomeThreadPrio`（3 个 Rust 库）、`KeiHomeWallpaperReconnect`、`KeiHomeTopTaskGuard`（`site=0x72dc8ad7e8`）、`KeiHomeLabels`（`builder=0x17a8b28`, `lines=0x9c7c10`）、`KeiHomeHighlight`、`KeiHomeDock`（Pad Dock `sites=27 floating_sites=1/13` + Dock Glass `phone=1441be0`）、`KeiHomeRecents`（Pad Recents `total_sites=72 branches=59 stores=3` + 白底修复）、`KeiHomeMaterial`（1×1 文件夹）、`KeiHomeMonet`（`tint`/`selection`/异步门控）、`KeiHomeImageRecovery`（`clone=a6c630 update_return=18ba16c`）、`KeiHomeGlass`（`sites=3 extraScopes=2 ambiguous=0`）、`KeiHomeIconDim`、`KeiHomeMamlRelease`（`capacity=256`）与 `KeiHomeMamlShare`（`call_sites=1`）全部就绪；
  - 策略握手：`policy greeting sent: pid=12392 capabilities=0x5fff3ff` → `persistent capability confirmation accepted`；
  - 深浅色模式往返切换（`Night mode: no → yes → no`）后 PID `12392` 零 `disposed image` 异常、零新 tombstone（`beforeCount=2, afterCount=2, newTombstones=[], crashHits=[]`）。
- **真机截图核验**（均经 `image-prep --preset ui` 核验）：
  - `home-1383.png` / `home-1383-dark.png`：桌面图标、2×2 文件夹玻璃底板、搜索胶囊、Phone 平板样式 Dock（4 常驻 + 分隔线 + 3 最近应用）在明/暗色下均渲染正常。
  - `recents-1383.png`：双排横向平板样式最近任务、左上角内存信息（`5.0 G 可用|6.0+1.0 G`）、右上角清除全部胶囊与底部 Dock 全部正常。
  - `keihome-status-1383.png` / `keihome-desktop-1383.png` / `keihome-about-1383.png` / `keihome-env-1383.png` / `keihome-env2-1383.png`：准确识别 `Home 1383`、`PID 12392`、`桌面 · 就绪`、`RELEASE-8.01.03.1383-261207-12101349-R`、`HyperLauncher b1e50588`、`Engine Rust SDK 1.7.20261130`、`hyperos 4.1.39`、`hyper_theme 1.44.0`、`rust_maml_sdk 0.2.43`（29 个内嵌 Rust 模块）。
- **未覆盖边界**：未在物理机 `pandora` 或 Pad AVD `yingtian` 上安装 `1383`；未启用 `Floating Dock`（`floating_boot_active=0`）做应用内上滑手势录屏验证；未在实机激活 Monet 开关并发切换高频图标包以实测 `_SnappedRawImage` 回收路径。

---

## 四、基于 `1383` 新机制的可扩展 / 可完善功能路线图

结合 `1383` 新增的 2,061 个 Dart 符号与 Rust 接口反汇编，整理出以下高价值、低侵入的可拓展方向（按优先级与确定性分级）：

### P0 — 紧贴已有功能的可靠性补强

1. **Monet 图像恢复补齐 `_SnappedRawImage` 双路径保护（图标渲染与像素对齐）**
   - **一手依据**：`StaticIcon._buildRawImage`（`0x1867db8`）新增按 `StaticIcon+0x23 > 0`（请求尺寸）分支创建 `_SnappedRawImage` / `_RenderSnappedRawImage`（`0x18bcab0` / `0x18bcc24`），其 `updateRenderObject+0x64` 同样调用 `Image.clone → _RenderSnappedRawImage.image=`（栈帧 `16 B`、接收者槽位 `-16`、CID `0x172e`、图像字段 `+0x67`）。
   - **可完善内容**：在 `MonetImageRecoveryConfig` 与 `monet_image_recovery_bridge.S` 中增加**可选第二恢复槽位**（复用现有 `Image.clone` 单一内联 Hook，旧版自动置 0 零开销），在 `1383+` 上同时守护 `RawImage` 与 `_SnappedRawImage`，杜绝高频主题/深浅色切换时可能出现的 `Cannot clone a disposed image`。

2. **应用抽屉与分屏组合图标的 Monet 策略感知提示与联动（抽屉与图标）**
   - **一手依据**：`1383` 首次让 `AppIcon.build`（`0x17fc648`，应用抽屉/列表图标）与 `PairUtils._buildPairNormalSubIcon` 闭包（`0x17be2a0`，分屏快捷方式子图标）调用 `shouldUseMonochrome`；本次 `monet_selection` 适配已自动将其纳入每应用黑白名单管控。
   - **可完善内容**：在 KeiHome「Monet / 应用列表」说明与预览逻辑中同步反映抽屉图标与分屏组合图标的生效状态，避免用户误以为抽屉图标未受控。

### P1 — 体验质变型新功能（高需求、机制明确）

3. **Phone 平板样式 Dock 进阶布局控制：垂直偏移与网格列数对齐（Dock / Hotseat）**
   - **一手依据**：`1383` 新增 `HotseatLayerGetxController._alignsDockSlotsToWorkspaceColumns`（`0xa2ef98`，联动 `DeviceConfig.hotSeatMaxCount` 与 `GridController.currentConfig`）及 `HotseatLayerGetxControllerPadNew.hotSeatTranslateY`（`0x1b8f614`），并恢复 `DragOverlayMarker.isFromHotseat`（`0x17a93f0`）。
   - **可新增功能**：在现有 Dock 几何设置 Sheet 中新增**平板 Dock 垂直偏移微调**与**槽位对齐桌面网格列数**选项，兼顾异形屏手势条高度与不同网格列数下的视觉对齐。

4. **Phone 悬浮 Dock 联动「双分屏单侧替换」（最近任务 / 分屏）**
   - **一手依据**：`1383` 在 `AppLauncherHelper` 新增 `_tryReplaceOneSideInDoubleSplit`（`0x17afb54`，配合 Rust `RustLibApiImpl.crateApiRecentsSoscSplitScreenApiStartTaskInSplit`），在大屏/Pad 模式下从 Dock 启动应用可直接替换当前双分屏的某一侧。
   - **可新增功能**：在 Phone 开启平板样式/悬浮 Dock 时，研究放通该路径的大屏形态门控，让手机用户在分屏状态下也能像平板一样从悬浮 Dock 一键替换单侧应用。

5. **1×1 小文件夹图标/底板精细缩放比例（工作区与文件夹）**
   - **一手依据**：`1383` 新增 `FolderBackgroundWidget.isPocoDefaultTheme`（`0x17cc01c`）与 `FolderBackgroundWidget.scalePocoTheme1x1Layer`（`0x17cbfd8`），在 `_build1x1Background` 尾部专门对 1×1 小文件夹图层应用缩放因子。
   - **可新增功能**：复用该原生缩放入口，在「图标与启动 / 文件夹」中为非 POCO 主题或第三方图标包提供 **1×1 小文件夹底板缩放微调**，解决异形/大圆角图标包下 1×1 文件夹比例失调的问题。

6. **应用抽屉背景质感与透明度定制（抽屉与搜索）**
   - **一手依据**：`1383` 新增 `DrawerBackgroundGetXController._loadSavedSettings`（`0x1e1cbcc`）与 `_isDirectEntry`（`0x115a93c`），抽屉背景配置与直接入口状态走向独立控制器。
   - **可新增功能**：扩展 KeiHome 现有「桌面材质 / 玻璃效果」能力至抽屉背景（提供抽屉背景透明度/毛玻璃跟随选项），与 Dock/搜索胶囊/文件夹材质形成完整统一的视觉体系。

### P2 — 探索型增强与性能治理

7. **动态图标降采样与物理像素对齐控制（`MamlImageDownsample` / `MamlFrameGate`）**
   - **一手依据**：`1383` 新增 `MamlImageDownsample`（`snapForTexture` `0x127799c`、`snapToPhysicalPixels` `0x1277c10`、`observeIconSize` `0xfbb410`）与 `MamlFrameGate`（`request` `0x1f682dc`、`_onPostFrame` `0x1a7be30`），用于把动态图标纹理对齐到物理像素并按帧门控重绘。
   - **可探索方向**：面向高分辨率第三方/AI 高清动态图标，评估提供“保留高清纹理（放宽降采样阈值）”开关；同时观察 `MamlFrameGate` 与 KeiHome 既有 `carousel_idle` / `maml_icon_update` / `drawerIdle` 的协同效果，避免重复干预。

8. **桌面搜索胶囊目标引擎自定义（搜索）**
   - **一手依据**：`1383` 新增 `SearchBarGetXController.isGoogleDefaultSearchEngine`（`0x1e06d88`，读取 `Settings.getString` 并校验 `isBoundProvider`）。
   - **可探索方向**：在现有「搜索栏质感」旁扩展搜索胶囊点击行为或搜索引擎选择（如在国行系统下允许绑定自定义搜索入口）。

9. **解耦角标（`BadgeApi`）地区/云控解锁与样式扩展（角标）**
   - **一手依据**：`1383` 新增完整 Rust `BadgeApi`（`isEnabled` / `isRegionSupported` / `initCloudControl` / `setNotifyAllowed`）及 `IconSuperscriptManager._canShowDecoupledBadge`（`0x1d26f38`）与 `restoreDecoupledBadges`。
   - **可探索方向**：若后续版本在部分地区或机型以云控关闭解耦角标，可按需提供本地门控覆写或细粒度每应用角标开关。

10. **桌面交互期 GC 保护观察与协同（GC 治理）**
    - **一手依据**：`1383` 新增 `SettingsExitGcGuard`（`0xff6064`–`0xff6304`）、`AppToHomeGcGuard`（`0xa46da4`）与 `AppResumeGcGuard`（`0x109d7d4`–`0x109d8dc`），在关键生命周期切换时短暂延迟 Dart GC 以避免掉帧。
    - **可探索方向**：在后续性能实测（Perfetto）中量化 `1383` 原生 GC Guard 收益，并评估 KeiHome 触发大批量图标刷新/主题重载时是否可借鉴同类短暂抑制策略以平滑过渡帧率。
