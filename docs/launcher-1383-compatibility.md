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

## 四、基于 `1383` 新机制的可扩展 / 可完善功能路线图（实施结论）

结合 `1383` 新增的 2,061 个 Dart 符号与 Rust 接口反汇编，对 10 项路线图逐一完成 ARM64 反汇编核验后，最终落地可验证且收益明确的 **`#1`–`#8`**，并基于一手反汇编证据明确排除 **`#9` 与 `#10`**：

### 已落地功能（`#1`–`#8`）

1. **`#1` Monet 图像恢复补齐 `_SnappedRawImage` 双路径保护**（`eddf4a4a`）
   - **一手依据与实现**：`StaticIcon._buildRawImage`（`0x1867db8`）在 `1383` 新增 `_SnappedRawImage` / `_RenderSnappedRawImage` 路径（`updateRenderObject` 返回点 `0x18bcb18`、CID `5934` / `0x172e`、栈槽 `-16`、图像字段 `+103` / `0x67`）。在 `MonetImageRecoveryConfig` 与 `monet_image_recovery_bridge.S` 中新增可选第二恢复槽位（复用单一 `Image.clone` Hook，旧版本自动置 `0` 零开销），同时守护 `RawImage` 与 `_SnappedRawImage`。
2. **`#2` 应用抽屉与分屏组合图标的 Monet 覆盖提示**（`cf383e21`）
   - **一手依据与实现**：`1383` 的 `AppIcon.build`（`0x17fc648`）与 `PairUtils._buildPairNormalSubIcon` 闭包（`0x17be2a0`）已自动纳入 `monet_selection` 管控；同步更新多语言文案说明抽屉图标与分屏组合子图标同样遵循 KeiHome 每应用 Monet 策略。
3. **`#3` Phone 平板样式 Dock 底部偏移微调**（`be352d9b`）
   - **一手依据与实现**：复用并扩展 `pad_dock` 桥接（`pad_dock.margin_bottom=0x97062c`、`42 stubs, 1352 B <= 4096`），提供 8 档底部偏移（跟随系统 / `+4`…`+28 dp`），在 Dock 设置与桌面几何间保持像素级一致。
4. **`#4` 悬浮 Dock / Pad Dock 分屏组合图标（Pair-in-Dock）联动与动画衔接**（`be352d9b`）
   - **一手依据与实现**：打通 `pad_dock.pair_in_dock=0x17af5a4` 大屏形态判定（与 `#3` 同属 Pad Dock 选项位域扩展，主机协议测试掩码更新至 `0x1000u` 边界验证）。
5. **`#5` 1×1 小文件夹图标统一缩放**（`2fd8513f`、`c9ac6fb3`、`dfa35ce4`）
   - **一手依据与实现**：Cap bit `27`、Policy Cmd `21`、Prefs Schema `19`；桥接 `small_folder_scale.cal_item_bl=0x1906cf8`（目标 `0x19061c8`，`.rodata` 模板 `112 B`），按统一比例即时缩放 1×1 小文件夹微缩图标与间距（`系统默认 100%` 及多档百分比），全 24 份样本（含历史版本与 `1383`）ASan/UBSan + Unicorn 验证通过。
6. **`#6` 应用抽屉背景实时模糊解锁与模糊半径调节**（`2fd8513f`、`c9ac6fb3`）
   - **一手依据与实现**：Cap bit `28`、Policy Cmd `22`、Prefs Schema `20`；桥接 `drawer_bg.high_level_tbz=0xfc2868`、`drawer_bg.color_mode_beq=0xfc2914`、`drawer_bg.blur_radius_mul=0x1829b5c`（`.rodata` 模板 `88 B`），解锁应用抽屉高阶模糊并支持实时调整模糊半径（`dp`）。
7. **`#7` 动态图标（MAML）高清渲染倍率**（`c54e5a41`、`3f4b14aa`）
   - **一手依据与实现**：Cap bit `29`、Policy Cmd `23`、Prefs Schema `21`；桥接 `MamlImageDownsample.rootTargetPxFor`（`maml_hd_scale.root_ret_scaled=0x1644074`、`maml_hd_scale.root_ret_full=0x164407c`）与静默降采样开关（`maml_hd_scale.quiet_mov=0x177dba0`，`.rodata` 模板 `136 B`）。在保持 C 侧 `NativeImage` 步长不变（不动 `[field_table+0x6ad8]`）的前提下，支持在「桌面性能 → 后台处理」中切换 `系统默认（1.0×）` / 高清倍率 / 原图（返回 `0.0` 跳过降采样）。仅在具备 `MamlImageDownsample` 的 `1383+` 激活（23 份旧样本 fail-closed 返回 `mhd=no`）。
8. **`#8` 桌面搜索胶囊点击动作自定义**（`c54e5a41`、`3f4b14aa`、`dfa35ce4`）
   - **一手依据与实现**：反汇编证实 `SearchBarGetXController.isGoogleDefaultSearchEngine`（`0x01e06d88`）仅门控 Google QSB 长按菜单（EU DMA 合规），而非国行桌面搜索胶囊入口；实际统一入口为全版本存在的 `OverlayGetxController.startGlobalSearchByWindow`（`0x1150694`，24/24 样本命中，全部 4 个调用方均接受返回 Dart `null`/`x22`）。
   - 采用 Cap bit `30`（至此 `0..30` 全部 31 个正整数能力位满载，`KNOWN = Int.MAX_VALUE = 0x7fffffff`）、Policy Cmd `24`、Prefs Schema `22`；桥接模板（`.rodata` `112 B`）通过原始 AArch64 `svc #0`（`__NR_write=64`）向 `EFD_NONBLOCK` `eventfd` 写入事件，由策略线程 `WaitForFd` 轮询并经 Binder `0x4b484f` 派发至 `NativeMonetSocketBroker.onSearchCapsuleTransact` → `SearchCapsuleLauncher`，在「桌面外观」提供 `系统默认` / `系统全局搜索` / `指定应用`（含 `Os4DetailsSheet` + `GlassTextField` 应用选择器）。

### 明确排除项（`#9`–`#10`，附一手反汇编依据）

9. **`#9` 解耦角标（`BadgeApi`）解锁 — 不落地**
   - **一手依据**：`1383` 的 `BadgeContentProvider::call`（`0x007ce150`）与 `badge_decoupling_config::*`（`0x009bebe4..0x009bf9a0`）不仅受国际版标志（`MiuiOsBuild_is_international_build`）与云控白名单（`BadgeDecoupling` `enable`/`whitelist`）门控，还强制要求第三方应用自身在清单中声明 `<meta-data android:name="miui.badge.decoupling" android:value="true"/>` 并主动调用 `content://com.miui.home.launcher.badge` 的 `setBadge`。仅在桌面侧放通门控无法让现有国行应用产生解耦角标，收益极低，故排除。
10. **`#10` 桌面交互期 GC 保护扩展 — 不落地**
    - **一手依据**：`SettingsExitGcGuard`（`0x00ff6064+`）底层复用的 `AnimatorGcTracker.arm`（`0x00a61f2c` → `PlatformConfigurationNativeApi::OptimizeAnimatorGC`）已在 `1036` 覆盖 35 处、`1383` 覆盖 36 处原生调用点（文件夹开合、最近任务、应用启退、Folme 过渡、解锁、分屏、拖拽、设置退出等核心动画路径均已原生受保护）。而在批量图标刷新/主题重载时人为延长 GC 抑制反而会拉高 Dart 堆峰值、增加 LMK/OOM 与释放后长停顿风险；除非后续 Perfetto 实测抓到未受保护的 KeiHome 专属路径掉帧，否则不向外暴露该开关。

---

## 五、路线图全量回归与 `hongkong` 真机验收（`#1`–`#8`）

完整产物保留于 `.artifacts/research/launcher-1383/hongkong-roadmap-evidence/`、`hongkong-polish-evidence/` 与 `roadmap-qa/`。

### 1. 离线回归、补丁零重叠与 Release `.so` 一致性

| 验证项 | 命令 / 范围 | 结果 |
| --- | --- | --- |
| 统一解析器指纹 + ASan/UBSan | `python3 scripts/tests/run_native_resolver_fingerprint.py --all-inventory --sanitize` | 全部 23 份库存样本（`7722`–`1383`）PASS，0 漂移，ASan/UBSan 0 报错 |
| Wave 2B / 3 解析与 Unicorn 桥接 | `wave2b_profile_test`、`wave3_profile_test`（24/24 ELFs，ASan/UBSan）+ Unicorn ARM64 仿真 | 24/24 PASS（`1383` `mhd=YES`、23 份旧版 `mhd=no`、24/24 `sc=YES`）；桥接模板 `small_folder_scale`（`112 B`）、`drawer_background`（`88 B`）、`maml_hd_scale`（`136 B`）、`search_capsule`（`112 B`）全部 PASS |
| Host 策略服务端并发压测（ASan/UBSan） | `bash scripts/tests/test-monet-policy-server.sh`（覆盖 Cmd `21`–`24` 与 Pad Dock `0x1000u` 掩码） | PASS（`concurrent publications=985, reader observations=67025`） |
| 补丁零重叠 & MBGH 共存 | `1383` 全量 182 处 KeiHome Dart 补丁点（含 10 处路线图新站点）自检 + 对照 `MiuiBackGestureHook` | 内部重叠 **0**；KeiHome ↔ MBGH 符号重叠 **0** |
| JVM 单测与多语言校验 | `python3 scripts/checks.py --run i18n desktop-state desktop-materials monet hook-lifecycle` | 全部 `BUILD SUCCESSFUL`；`i18n: 2916 base text resources; registered en, zh-CN, ja; 0 error(s), 0 warning(s)` |
| Release 构建与 `.so` 一致性 | `./gradlew :app:assembleRelease`（`d220467e` / `dfa35ce4`）+ `test-pad-dock-arm64.py` | 剥离 APK `libkeihome_hyos_lsp.so` 与未剥离 `RelWithDebInfo` 完全一致：`.text` `450,428 B`（`sha256=4422f6ebefc05296`）、`.rodata` `285,380 B`（`sha256=d88b9a81ad370c95`）；Pad Dock APK 一致性 OK（`42 stubs, 1352 B <= 4096, sha256=ead32cca2791ac73`） |

### 2. `hongkong` AVD 实机部署、热重载、原生初始化与交互验收

- **部署与 API 102 热重载**：
  - 全量原生部署（`d220467e`，`--reload-native --rollback-on-failure`）：原地更新 `124001421 → 124001435`，API 102 热重载观察到 `success=8, failed=0, unknown=0`，系统关键进程未重启。
  - UI 细节优化增量部署（`dfa35ce4`，纯 Java 热重载、无 `--reload-native`）：原地更新 `124001435 → 124001437`，API 102 观察到 `success=9, failed=0, unknown=0`，`com.miui.home`（PID `29542`）保持原进程未重启。
- **原生初始化（Home `1383`，PID `29542`，parent `26465`）**：
  - `KeiHomeImageRecovery`：`KHIMG_RECOVERY installed ... snapped_return=18bcb18 snapped_cid=5934 snapped_spill=-16 snapped_image_field=103`；
  - `KeiHomeDock`：`Pad Dock bridge installed: sites=29 floating_sites=1/13 boot_active=1 floating_boot_active=0 options=0x7`；
  - `KeiHomeMaterial`：`1x1 small folder scale bridge installed: bl=0x1906cf8 target=0x19061c8`、`Drawer background bridge installed: hl=0xfc2868 cm=0xfc2914 rad=0x1829b5c`；
  - `KeiHomeMaml`：`MAML HD scale bridge installed: root=(0x1644074,0x164407c) quiet=0x177dba0`；
  - `KeiHomeSearch`：`Search capsule bridge installed: entry=0x1150694 efd=136`；
  - 策略握手：`policy greeting sent: pid=29542 capabilities=0x7dfff3ff`；
  - 稳定性：部署及全流程交互测试前后 `tombstones` 均为 `2`（新增 `0`，`crashHits=[]`）。
- **交互与视觉实证（均经 `image-prep --preset ui` 核验）**：
  - **桌面外观状态与实时回执**（`03_appearance_top.png`、`04b_appearance_drawer_bg.png`、`12_polish_appearance.png`）：绿色状态卡显示 `设置已确认 · 5 / 5 项受支持的设置已确认`；切换 `1×1 小文件夹缩放 → 115%` 与 `抽屉背景模糊 → 已解锁 · 100 dp` 均即时回执确认；收紧后的简体标题 `1×1 小文件夹缩放` 实测单行渲染（`height=67 px`）无孤字换行。
  - **搜索胶囊自定义应用直达**（`06_search_capsule_picker.png`、`07_search_capsule_launched_keimi.png`、`13_polish_picker_reopen.png`）：在 `Os4DetailsSheet` 选择 `os.kei.keimi` 并确认回执后，点击桌面搜索胶囊 `(560, 1983)` 即刻拉起 `os.kei.keimi/.MainActivity`（`mCurrentFocus=Window{71eec3 u0 os.kei.keimi/os.kei.keimi.MainActivity}`），随后无损恢复至 `系统默认`。
  - **Pad Dock 底部偏移像素级实证**（`01_home_baseline.png`、`08_dock_margin_setting.png`、`09_home_dock_raised_20dp.png`）：基线 `电话=[81,2168][198,2284]` / `搜索=[473,1941][647,2026]`，设置 `+20 dp` 后两者同步上移精确 **`57 px`**（`[81,2111][198,2227]` / `[473,1884][647,1969]`），恢复默认后精确回到基线坐标。
  - **MAML 动态图标清晰度**（`10_perf_maml_hd_default.png`、`11_perf_maml_hd_15x.png`）：在「桌面性能 → 后台处理」中正常切换 `系统默认（1.0×）` ↔ `高清（1.5×）` 并恢复默认。
- **未覆盖边界**：
  - 未在物理机 `pandora` 或 Pad AVD `yingtian` 上部署/验证 `1383` 与本批新功能；
  - `Floating Dock` 悬浮态与 Pair-in-Dock 分屏手势动画未在 `hongkong` 上录屏实测（`floating_boot_active=0`）；
  - `1×1 小文件夹缩放`、`抽屉背景模糊` 与 `MAML 动态图标高清倍率` 已验证 Native 桥接安装、策略实时回执与偏好读写，但未在 `hongkong` 上构造带实景 1×1 小文件夹 / 应用抽屉模式 / 高清动态图标的前后像素 A/B 对比图；
  - 搜索选择器重开清过滤词已通过源码（`LaunchedEffect(show)` 内 `queryState.clearText()`）与重开空白渲染图（`13_polish_picker_reopen.png`）核验，但自动化脚本中 `input text` 未聚焦输入焦点，未形成实机已输入文本重开清零的自动化断言。
