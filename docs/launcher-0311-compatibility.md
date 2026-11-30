# Launcher 0311 兼容性

本记录覆盖 `com.miui.home` 的 `RELEASE-8.01.03.311-261102-11302004-R`
（`versionCode=801030311`，`minSdkVersion=35`，`targetSdkVersion=36`，
`compileSdkVersion=35`）。

## 输入与解析

- APK SHA-256 为 `2bba16f6d6fedae09d7b769ee44cd5c4043f6d353a7bddbeefc6b7f3c2ac7a9c`
  （59,790,676 B）。签名证书 SHA-256 与 0308、9263 同为
  `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`。
- 0311 不含 DEX（`android:hasCode="false"`），由 4 个 ARM64 原生库组成
  （`build_info.txt` 记录 `cdp-pipeline-1796040090848`，`HyperLauncher` 提交
  `fe1584b60852508c6e675c0b144f9a0598643b10`，`HyperLauncherUI` 提交
  `dfb94b4372049891de3f3814b9fc86cf20fd3647`，Flutter `3.38.3`）：
  - `libapp.so`：`a046e0e7b722b502cf3621c2c781377a70081baa95a632fed122f95edd1178a8`（31,058,136 B）
  - `libapp_launcher.so`：`ea0f85c883d9a34ebd2cab5f22b1dbb07e5021e54dfca3d36759563a27a3c8c1`（16,756,112 B，与 0308 字节完全一致）
  - `libnative_widget_sdk.so`：`a44f031b352bd0b931ed5b0f5a162504c6e4e9f82eb758ac98d64a157db83cc6`（2,765,112 B，与 0308 字节完全一致）
  - `libresources_frb.so`：`4e3e3644d557d4a1fae199bd91d12ae5d54334d08dc02332be0f7606ad6b20b2`（1,499,288 B，与 0308 字节完全一致）
  - 解压 `.gnu_debugdata` 得到的独立符号对照 `debug.elf`：`b862413ba460064edcebe3363964f5883de7fab2094d0ffa2cbeee6480137693`（5,287,976 B）
- **Monet 选择契约更新**：0311 的 30 个 Monet 选择根角色与既有规范体全部一致，
  仅闭合依赖图中的子函数 `IconComposer.applyStyle`（`0x1a237f4`，258 字 / `0x408` B，
  由 `_MonochromeIconWidgetState._loadIcon+0x34c` 等路径调用）在命名参数解码顺序与栈槽分配
  （`-0x10`/`-0x18`/`-0x20`/`-0x28`）上相对 0308 出现重排。将 `0311` 纳入
  `scripts/tests/monet-selection/contract_inventory.json` 并重新生成
  `app/src/main/cpp/monet_selection_patterns.h`，仅增量追加 3 个 body（新叶节点及
  `kFolderFallback`、`kLoadIcon` 变体）、109 条边与 2 条模式，不改动或删除任何旧版本契约。
  独立 Capstone ABI 审计（`audit_fixture.py`）在 0311 上直接通过。
- **其余原生解析器零修改直接兼容**：
  - **Monet 取色 / 图像恢复 / 异步单色门**：`monet_tint_variants.h` 与
    `monet_image_recovery_patterns.h` 跨 13 个基线版本重新生成均与现网字节完全一致；
    0311 异步门位于 `0x1c2471c`（`MonochromeController.isSupportMonochrome` `0x1c24620+0x204`）。
  - **Dock 几何、模式、刷新与玻璃作用域**：10 个独立 `.gnu_debugdata` 调试符号基线全部精确命中
    （`phone=0x120dfe4`、`outer=0x120d7ec`、`phone_size=0x3a0`、`mode=0x1205cd4`、
    `glass=0x156a578`）。
  - **Dock 与搜索栏材质**：Dock（`closure=0x120652c`、`branch=0x1206594`、`slot=0x2a78`）
    与扩展 `ClipRRect` 搜索胶囊（`source=0x1255d3c`）均唯一解析。
  - **应用名称**：直接原生 `Marquee` 构造路径（`builder=0x154e150`、`ctor=0x11bb948`、
    `wrapper=0`）直接命中。
  - **图标高光**：`IconLightConfig.isHighLightEnabled`（`entry=0xbc0a3c`、`patch=0xbc0a98`）
    及 5 个符号基线全部唯一命中且复现现网模式。
  - **MAML ZIP 元数据释放**：0311 自带 `libnative_widget_sdk.so`（与 0308 字节一致，含 3,149 条调试符号，
    不含 `zip_archive` 符号）已纳入负例清单并确认解析器返回 `0` 拒绝。
  - **壁纸服务重连**：0311 的 `libapp_launcher.so` 与 0308 字节完全一致，`wallpaper_reconnect_test`
    全部通过。
- **清单能力与版本标签**：`AndroidManifest.xml` 保留 `supportUsingFolderGlassStyleApi=true`、
  `support_mixed_content_picker_version=1` 与 `hyperos_app_lib_name=libapp_launcher.so`；
  `libapp.so` 保留 `usingFolderGlassStyle` 字符串与 `FolderBlurUtils.buildFolderGlass` 符号。
  `compactLauncherVersion` 正常提取为 `Home 311`。

## 验证

### 主机侧矩阵与链接产物仿真

所有主机测试均使用本次重新编译的未裁剪 Release 原生库
`libkeihome_hyos_lsp.so`（SHA-256 `c50cd56050ef755f559991bb495cc48b07bf17afa278b2d06235d6b1e973ee02`）
与外部夹具 `.artifacts/inputs/launchers/0311/` 执行：

| 套件 | 实测结果 |
| --- | --- |
| Monet 离线矩阵与链接产物（`run_matrix.py` + `run_shipping.py`） | `0311` / `0308` / `9263` 的 `selection`、`tint`、`image`、`gate` 全部通过；三份契约头文件跨 13 个版本逐字节复现；`libkeihome_hyos_lsp.so` 链接产物全项 `0` 通过。 |
| Dock 几何、模式、刷新与玻璃作用域 | 54,173 项几何校验 + 129 项结构/拒绝校验 + 10 项 `.gnu_debugdata` 符号核对通过；链接产物通过 3,561 项渲染仿真、0311 上 35 项模式/曲线仿真、13 版本共 1,222 项刷新仿真（含 0311 的 94 项）与 593 项玻璃作用域仿真。 |
| Dock 与搜索栏材质（`run_material_tests.py --shipping-only` + `test_material_bridge.py`） | 0311/0308/9263 共 1,331 项校验与 159 项拒绝用例通过（0311 为 423 校验 / 51 拒绝）；链接产物在 0311 上通过 2,792 项桥接仿真（覆盖 Dock 与 `searchCapsule`）。 |
| 应用名称（`launcher-labels/run.py`） | 0311 图结构、拒绝与共享刷新隔离校验通过；源码与链接产物各通过 686 项 ARM64 仿真用例，且桥接字节与 `launcher_label_bridge.S` 一致。 |
| 图标高光（`icon-highlight/run.py`） | 0311 通过 242 项解析/构建校验、945 项精确补丁断言、288 项原生基线与 1,440 项补丁仿真（含 1,120 项关闭旁路）；链接产物与 `icon_highlight_bridge.S` 一致。 |
| MAML ZIP 释放与壁纸重连 | 2 份框架 SDK 各 328 项正例通过，0311 等 6 份桌面 `libnative_widget_sdk.so` 负例均返回 `0` 拒绝；`wallpaper_reconnect_test` 在 0311 `libapp_launcher.so` 上通过。 |
| JVM 单元测试、Lint 与 Release 构建 | `:app:testDebugUnitTest`（含 `LauncherVersionLabelTest` 的 `Home 311` 用例）、`:app:lintDebug` 与签名版 `:app:assembleRelease -Pkeihome.requireReleaseSigning=true` 全部通过。 |

### 真机实测验收（Xiaomi 17 Pro）

在 Xiaomi 17 Pro（`192.168.31.119:5325`，`pandora`，`25098PN5AC`，HyperOS `OS4.0.8.0.XBLCNXM`，
LSPosed `2.2.1 (7953)`）上依次原地覆盖安装签名版 KeiHome Release（`versionCode=119020974`）与
桌面 0311（`versionCode=801030311`）：

- **安装包与数据保留**：`com.miui.home` 已安装 APK SHA-256 为
  `2bba16f6d6fedae09d7b769ee44cd5c4043f6d353a7bddbeefc6b7f3c2ac7a9c`，与本地夹具逐字节一致；
  桌面布局、小组件、壁纸与当前主题 `/data/system/theme/icons`（SHA-256
  `363da100036c9d1ab2a5ac7e9ce8bb492462bd46bd5835a56c71a0124fb8f272`）升级前后完全不变。
- **全量原生模块初始化（`com.miui.home` PID `18831`）**：
  - `KeiHomeWallpaperReconnect`：自愈钩子就绪（`offsets(hdr=0x10 dest=0xd5 reconn=0x101 bound=0x38)`）。
  - `KeiHomeLabels`：`builder=0x154e150 lines=0x971684 refresh=0x1a8f690 page=0x15cf138 scroll=direct-constructor`。
  - `KeiHomeHighlight`：已挂载（`identity=a046e0e7`，默认关）。
  - `KeiHomeMonet`：双色取色/选择配置就绪（`filter_pool=0xb20f0 controller_slot=0x2aa8 cids=4246/4068/4072`）且异步门无重启打补丁成功。
  - `KeiHomeDock`：渲染、原生解锁、材质选择与版本刷新全部就绪（`phone=120dfe4 mode=1205cd4`）。
  - `KeiHomeMamlRelease`：有界 ZIP 元数据清理与工作线程就绪（`capacity=64`）。
- **实时状态握手与深浅色链路**：
  - KeiHome 状态页与运行状态详情显示 **模块已就绪 / API 102 · 桌面在线 / `Home 311` / `PID 18831` / 运行与已安装版本 `119020974` / `system_server` 已加载 `119020974` / 已加载原生能力 `0x1FF`（取色 · 材质 · 标签 · 托盘 · 玻璃）**；桌面页显示 `桌面 · 就绪` 与 `Home 311`。
  - 执行 `cmd uimode night no` → `yes` 实机深浅色往返切换：浅色下日历与 Dock 图标、壁纸亮度即时切换，恢复深色后完整还原；全程 `com.miui.home` PID 稳定维持 `18831`，无崩溃或 `ThemeReceiver` DRM 重置。

本地研究输入与验证证据位于 `.artifacts/inputs/launchers/0311/` 与
`.artifacts/research/launcher-0311-20261201/`（含主机矩阵报告与真机截屏）。
