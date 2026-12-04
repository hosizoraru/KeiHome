# Launcher 0330 兼容性

本记录覆盖 `com.miui.home` 的 `RELEASE-8.01.03.330-261102-11241730-R`
（`versionCode=801030330`，`minSdkVersion=35`，`targetSdkVersion=36`，
`compileSdkVersion=35`）。

## 输入与解析

- APK SHA-256 为 `37ebcd4744434fe1e6af27dc809d5fec1ac94a472bd05015bf95069873a89aca`
  （61,565,006 B）。签名证书 SHA-256 与 0311、0308 同为
  `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`。
- 0330 不含 DEX（`android:hasCode="false"`），由 4 个 ARM64 原生库组成
  （`build_info.txt` 记录 `cdp-pipeline-1795512413933`，`HyperLauncher` 提交
  `a1358176bb90ab2af3b137b9226c1629aa4c9eb8`，`HyperLauncherUI` 提交
  `5315b18009bfdd16a5f46f54dfaee44f331db3db`，Flutter `3.38.3`）：
  - `libapp.so`：`3fa841437531cfcbf3f67eb288e893e727ef1933bebfd8c0f0e01beaf7c2ea77`（32,725,584 B）
  - `libapp_launcher.so`：`2cc45fa587839d998481795464c14560f01ae884773bc734db31813829776622`（16,755,040 B）
  - `libnative_widget_sdk.so`：`c3ef73bc71209cfda96af30d0a7739f8b4f4b8a3819726474151cb4a1a7fa862`（2,806,040 B）
  - `libresources_frb.so`：`7cb1b0fb1c43652f2fb595062d4c068120502ca3ec59c88652a16bfa29ca7253`（1,506,016 B）
  - 解压 `.gnu_debugdata` 得到的独立符号对照 `debug.elf`：`c863b985282e1b74b6084ec51bbcd295a4f27f858e8985c961e526260e1b8e9c`（5,443,344 B）
- **四项结构与契约适配**：
  - **Monet 选择契约（`monet_selection_patterns.h`）**：0330 闭合依赖图中静态字段池加载与子图相对 0311 发生重排；将 `0330` 纳入 `scripts/tests/monet-selection/contract_inventory.json` 并重新生成契约（不改动或删除任何旧版本契约），独立 Capstone ABI 审计（`audit_fixture.py`）与全矩阵校验全部通过。
  - **Monet 图像恢复（`monet_image_recovery_resolver.cpp` + `monet_image_recovery_patterns.h`）**：
    1. `FindRoles` 原先按命中模式数累加候选计数，因 `kRenderDispose` 双变体共享 4 字前缀并在 0330 上各自命中 2,075 次，累计超出 4,096 上限导致过早拒绝；改为按 `(pc, role)` 位图去重（`seen_roles`）后精确去重，不放宽多地址歧义拒绝规则；
    2. 0330 `RawImage.{update,create}RenderObject` 类编号加载随快照前移，将 `0330` 纳入契约生成器重新生成 `monet_image_recovery_patterns.h` 后唯一命中（0330 上的 `monet_tint_variants.h` 保持逐字节不变）。
  - **应用名称常驻滚动包装器（`launcher_label_wrapper_patterns.inc`）**：0330 从直接构造切回 `AospMarqueeText` 包装路径（与 9261 同源，`wrapper=0x12ded5c`、`wrapperInit=0x1337ab4`、`wrapperType=0x159f060`），`AospMarqueeTextState.{build,didUpdateWidget}` 内 3 处池偏移 `LDR` 立即数较 9261 后移 `+0xf8` B；将这 3 条 `LDR` 的 `imm12` 位掩码归一化为 `0xffc003ffu`（保持基址寄存器与目标寄存器严格校验）后唯一识别。
  - **Dock 几何/GDT 偏置生成与宿主 `ever` 宽分派（`dock_glass_patterns.inc`、`launcher_glass_material_profile.cpp`）**：
    1. 0330 的 `StatefulElement` 构造及 `ever` 等分派偏置超过 16 位立即数，在 `MOVZ x17` 后新增 `MOVK x17, #imm, lsl #16`（如 `0x1058b`、`0x19d4c`）。生产端 `dock_glass_profile.cpp` 的 `DispatchRole` 已原生支持 `MOVK x17`，同期在 `scripts/tests/dock-glass/generate_patterns.py` 补全 `dispatch_biases`、修正 `scripts/tests/dock-glass/fixtures.json` 中 0311 `outer` 起始笔误（`0x120d7ec` → `0x120d79c`）并纳入 `0330`（`inner=0x138dfe4`、`outer=0x138d79c`、`phone_size=0x3a0`）重新生成 `dock_glass_patterns.inc`（增量新增 7 个单方法变体）；
    2. 在仅宿主编入的 `#ifndef __ANDROID__` 校验路径中新增 `MatchNativeStyleEver`，兼容 `ever` 第 40 字可选插入的 `MOVK x17, #imm, lsl #16`（0330 `ever` `0x968a38`，`0xfc` B）。
- **其余原生解析器零修改直接兼容**：
  - **Monet 异步单色门与取色**：`MonochromeController.isSupportMonochrome`（`0x1db7af8+0x204`）与 `monet_tint_variants.h` 直接命中。
  - **Dock 与搜索栏材质**：Dock（`closure=0x1386954`、`branch=0x13869bc`、`slot=0x2db0`）与扩展 `ClipRRect` 搜索胶囊（`source=0x13d5cdc`）均唯一解析。
  - **图标高光与深色图标调暗**：`IconLightConfig.isHighLightEnabled`（`entry=0xcbbd68`、`patch=0xcbbda4`）及 5 个符号基线全部唯一命中；深色图标调暗全部 8 组 `WordMask` 直接命中（`shortcut=0x19ebe54`、`big=0x19eaf40`、`folder=0x16e3df0`、`loop1=0x1cc6d68`、`loop2=0x1cc6e7c`）。
  - **最近任务白底、壁纸重连、MAML ZIP 释放与后台线程优先级**：`RecentsWhiteBacking`（`apply=0x1b91a80`、`patch=0x1b91bf0`、`wb_slot=-24`、`recents_ret=0x1cd1294`）、`WallpaperReconnect`（0330 `libapp_launcher.so` 全部通过）、`BgThreadPriority`（0330 `libapp_launcher.so` 与 `libresources_frb.so` 均满足）全部兼容；0330 自带 `libnative_widget_sdk.so`（含 3,204 条调试符号，不含 `zip_archive`）在 `maml-zip-release` 与 `maml-zip-share` 中作为负例均返回 `0` 拒绝。
- **清单能力与版本标签**：`AndroidManifest.xml` 保留 `supportUsingFolderGlassStyleApi=true`、`support_mixed_content_picker_version=1` 与 `hyperos_app_lib_name=libapp_launcher.so`；`libapp.so` 保留 `usingFolderGlassStyle` 字符串与 `FolderBlurUtils.buildFolderGlass`（`0x13c2200+0x29c`）。`compactLauncherVersion` 正常提取为 `Home 330`。

## 验证

### 主机侧矩阵与链接产物仿真

所有链接产物仿真均使用重新编译的未裁剪 Release 原生库
`libkeihome_hyos_lsp.so`（SHA-256 `50b634db22ce2b2dfb48b7f0bee041663198e2fb41b176c7f4188482d0381169`）
与外部夹具 `.artifacts/inputs/launchers/0330/` 执行：

| 套件 | 实测结果 |
| --- | --- |
| Monet 离线矩阵与单夹具审计（`run_matrix.py` + `audit_fixture.py`） | 全 16 个保留版本（含 `0330`）的 `selection`、`tint`、`image`、`gate` 全部通过；`monet_selection_patterns.h`、`monet_tint_variants.h`、`monet_image_recovery_patterns.h` 逐字节复现；`audit_fixture.py` 在 0330 上通过。 |
| Dock 几何、模式与刷新（`dock-glass`） | 54,173 项几何校验 + 129 项结构/拒绝校验 + `0311`/`0330` `.gnu_debugdata` 符号核对通过；链接产物在 `0311` 与 `0330` 上各通过 35 项模式/曲线仿真与各 94 项刷新仿真。 |
| Dock 与搜索栏材质（`run_material_tests.py --shipping-only --versions 0311 0330`） | 0311（423 校验 / 51 拒绝）、0330（426 校验 / 51 拒绝）与负例 9209（64 校验 / 6 拒绝）共 914 项校验与 108 项拒绝用例全部通过。 |
| 应用名称（`launcher-labels/run.py`） | `0311` 与 `0330` 图结构、拒绝与共享刷新隔离校验通过（扩展变量模式逐字节复现）；源码与链接产物各通过 1,314 项 ARM64 仿真用例（含 `mode=0/2` 旁路覆盖）。 |
| 图标高光（`icon-highlight/run.py`） | 0330 通过 242 项解析/构建校验、945 项精确补丁断言、288 项原生基线与 1,440 项补丁仿真（含 1,120 项关闭旁路），5 个符号基线全部一致。 |
| MAML ZIP 释放/共享、最近任务白底、壁纸重连、调暗与后台线程 | `maml-zip-release`（2 框架正例各 328 项 + 包括 0330 在内 7 桌面负例拒绝）与 `maml-zip-share`（`37`/`41` 检查 + 39 项 ASan/UBSan/TSan 检查 + 0330 负例拒绝）、`recents_white_backing_test`、`wallpaper_reconnect_test`、`bg_thread_priority_test` 与 `ResolveIconDimming` 在 0330 上全部通过。 |
| 跨模型双审 | Codex `astra --fast --logic-only` 与两路 Goldfish（代码细节 / 架构与遗漏面）审计未发现任何 Blocker 或 Major。 |

### 真机实测验收（Xiaomi 17 Pro / `pandora`）

在 Xiaomi 17 Pro（`192.168.31.119:5325`，`pandora`，`25098PN5AC`，HyperOS `OS4.0.8.0.XBLCNXM`，
LSPosed `2.2.1 (7953)`）上依次原地覆盖安装 KeiOS Release 签名版 KeiHome 与桌面 `0330`（`versionCode=801030330`）：

- **安装包与数据保留**：`com.miui.home` 已安装 `base.apk` SHA-256 为
  `37ebcd4744434fe1e6af27dc809d5fec1ac94a472bd05015bf95069873a89aca`，与本地输入夹具逐字节一致；
  桌面布局、小组件、壁纸与当前主题 `/data/system/theme/icons`（SHA-256
  `9b39f7af7d94b9996fe50f2476db13552c7d07880780384e8b3e6e093f56c930`）升级前后完全不变。
- **原生模块初始化与运行时握手（`com.miui.home` PID `28533`）**：
  - `KeiHomeLabels`：`builder=0x16d3000 lines=0x9bb5a8 refresh=0x1c085f8 page=0x1753e7c textCID=8933 marqueeCID=9487; scroll=resident-wrapper`。
  - `KeiHomeMonet`：双色取色/选择配置就绪（`filter_pool=0xb8ba0 controller_slot=0x2de0 cids=4279/4101/4105`），异步门无重启补丁成功，实时问候上报 `capabilities=0x33ff`（覆盖桌面进程全部 12 项桌面/标签/Dock/玻璃/重连/调暗/优先级/常驻通道能力；仅不含框架侧 `MAML_ZIP_SHARE`/`RELEASE` 位 `0x0C00`）。
  - `KeiHomeDock`：`phone=138dfe4 mode=13860fc`（渲染、原生解锁、材质选择与版本刷新就绪）。
  - `KeiHomeIconDim`：`shortcut=0x19ebe54 big=0x19eaf40 folder=0x16e3df0 loop1=0x1cc6d68 loop2=0x1cc6e7c cs_pp=0xcfd0 bm_pp=0xe430 icon_id_pp=0x1e598`。
  - `KeiHomeRecents`：`patch` 与 `recents_ret` 挂载就绪，零告警。
- **界面状态与深浅色切换稳定性**：
  - 实机主屏截屏核验：**模块已就绪**、`LSPosed · 2.2.1 (7953)`、`API 102 · 桌面在线`、`Home 330`、`PID 28533`、`系统 · 已加载`、`桌面 · 已就绪`。
  - 执行 `cmd uimode night no` → 恢复 `yes` 实机深浅色切换：切换前后 `com.miui.home` PID 稳定保持 `28533`，无崩溃或进程重启。
