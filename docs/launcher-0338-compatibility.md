# 系统桌面 0338 兼容性

KeiHome 1.22.0 开发版的手机桌面样本。0338 需要更新 Monet 图标选择、图像恢复和 Dock 玻璃的原生匹配规则。原包、主机解析器与 ARM64 桥接代码均已验证，pandora 已原位更新到 0338。设备验证覆盖原生加载、当前图标包、Dock、搜索胶囊和首页小文件夹。

## 原包归档

`系统桌面_RELEASE-8.01.03.338-261102-11302144-R.apk` 已从下载目录移动到 `.artifacts/inputs/launchers/0338/launcher.apk`。大小为 61,567,542 字节，移动前后 SHA-256 均为 `630cfb2ddf862b20a05dee6051befe7d4abf0fb5559645d6973655502066a812`。同目录留有四个原始 ARM64 库和从 `libapp.so` 的 `.gnu_debugdata` 解压的 `debug.elf`，供后续回归复用。

- DexSQL 识别为 `com.miui.home`，版本 `RELEASE-8.01.03.338-261102-11302144-R`，版本码 `801030338`。最低 SDK 35，目标 SDK 36，`android:hasCode="false"`，包内无 DEX。
- `apksigner verify` 通过 v3 签名校验。证书 SHA-256 为 `c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025`，与 0330 一致。两份解码后的 Manifest 仅版本号和版本码不同。
- 原包记录 Flutter `3.38.3-mi-1.17.28-beta1`，流水线 `cdp-pipeline-1796046173045`，HyperLauncher `31f3d6c0c7870eb2d1a92c7569e784f3d87de315`，HyperLauncherUI `c78cf07c505bcb9b115332751fb4d03692c41945`。

| 0338 文件 | SHA-256 | 与 0330 比较 |
| --- | --- | --- |
| `libapp.so` | `47dcbc53fb1b7896b8b04c0be8e30cb3fe657e1f871bfb796b74f0b4389b68d3` | Flutter AOT 指令有变 |
| `libapp_launcher.so` | `b8a877d7d0b96cc3f52cb6dce2e2c08b809cf6544f8d25e866c8e0e8c0d27f73` | 原生桥接指令有变 |
| `libnative_widget_sdk.so` | `c3ef73bc71209cfda96af30d0a7739f8b4f4b8a3819726474151cb4a1a7fa862` | 相同 |
| `libresources_frb.so` | `7cb1b0fb1c43652f2fb595062d4c068120502ca3ec59c88652a16bfa29ca7253` | 相同 |

## 适配与回归证据

| 功能 | 在 0338 上的证据 |
| --- | --- |
| Monet 图标选择 | 新 AOT 的调用图需要重新生成。仅更新调用图时，`AppTypeFromStr` 在 52 个地址上就耗尽了 512 个候选槽。解析器现在在入表前验证直接调用的匿名函数，随后仍验证完整调用图、入口唯一性和入边。不同地址上限 128、每个角色候选上限 512。独立 ABI 审计与生产解析结果一致，factory / callback / type 池槽分别为 `0x425e8` / `0x4aeb8` / `0x425d8`，主机测试通过 80 项检查，另通过 15 个重定位与指令变异用例。 |
| Monet 图像恢复与着色 | 增补 `RawImage.updateRenderObject` 和 `RawImage.createRenderObject` 的指令体。着色与开关沿用现有规则。 |
| Dock 玻璃、搜索胶囊 | 从 0338 嵌入调试符号和匿名闭包边界重建 Dock 夹具，补入绘制、最近任务资格判断及玻璃构建等 6 个指令变体。Dock 在 0338 通过 129 项结构和拒绝检查。15 个 Dock 夹具与独立符号对照一致。桌面材质在 0338 通过 426 项检查，其中 51 项为拒绝路径。最终链接的材质桥通过 2,792 项检查。 |
| 图标高光、1×1 文件夹 | 高光桥运行 288 次原生基线和 1,440 次修改路径。小文件夹两处指令分别与 `FolderBackgroundWidget.build`、`_build1x1Background` 对照，破坏任一处会拒绝，最终链接的桥通过 12 个用例。pandora 实际图标包与文件夹开合见下文。 |
| 应用名称、角标与图标调暗 | 名称滚动的解析结果与 `AospMarqueeText` 符号一致，23 个拒绝用例及 624 个链接产物 ARM64 用例通过。`ResolveIconDimming` 成功，名称写入点 `0x16d088c` 落在 `ShortcutIconWidget._buildTextWidget`，角标文字 `0x1713d78` 与背景 `0x1713e1c` 均落在 `MessageDecorationBox._buildDecoration`。最终链接的三个调暗入口通过颜色、透明度、分配失败回退和寄存器保持测试。 |
| 最近任务、壁纸重连 | 最近任务图标白底测试定位 `IconComposer.applyStyle` 和调用者，返回点为 `0x1cd128c`。壁纸绑定、重连、服务获取三处与 0338 Rust 符号对照，并通过修改指令后的拒绝测试。 |
| MAML、线程优先级 | ZIP 释放和共享测试均将本包的 `libnative_widget_sdk.so` 作为负例拒绝，框架库在同套测试中单独验证。后台线程优先级策略主机测试通过，实际线程调度待真机确认。 |

## 复查入口

- 原生矩阵使用 `scripts/tests/monet-selection/run_matrix.py`，参数为 `--fixture-root .artifacts/inputs/launchers --output <目录>`。完整矩阵含 17 个手机样本，其中 15 个参与生成，9258、9259 保留作独立验证。`run_shipping.py` 读取同一矩阵的结果和最终链接的 `libkeihome_hyos_lsp.so` 检查 ARM64 桥接代码。
- Dock 的生成输入和地址对照在 `scripts/tests/dock-glass/fixtures.json`，用 `verify_fixture_oracle.py` 对照真实符号。应用名称和高光测试共享 `scripts/tests/launcher-labels/fixtures.json`。壁纸材质生成器使用 Monet 样本清单。
- 本次回执保存在 `.artifacts/research/launcher-0338/`，包含验签、两份 Manifest、解析与拒绝测试、桥接执行报告以及 Release 原生构建日志。`final-matrix/report.json` 记录 17 个样本的四个 Monet 套件通过，选择、着色和图像恢复的三个头文件均逐字节复现。

## pandora 原位升级

- 小米 17 Pro，`OS4.0.8.0.XBLCNXM`，系统桌面从 `801030330` 更新为 `801030338`。设备安装路径内的 APK 与归档原包 SHA-256 相同。KeiHome 使用原有 KeiOS Release 签名覆盖安装，最终为 `1.22.0+ga0f8ec5.b1178.dirty`（`122001178`）。Release JVM 用例共 2,591 项，0 失败、6 跳过。
- 0338 桌面进程映射了新安装目录，原生策略握手为 `0xf3ff`。同一 PID 记录 Monet 选择和着色、Dock 玻璃、搜索材质、1×1 文件夹、名称滚动、图标调暗、最近任务白底修复和壁纸重连就绪。完整矩阵的最终链接产物也通过 35 组桥接验证，见 `shipping/report.json`。
- 保留 `ColorOS · 鹅卵石 · ART+` 及深色模式。桌面首页「时尚购物」的闭合背景可见玻璃效果，点开可见「小米商城」「游戏中心」，返回后恢复原状。切至下一页可见 Dock 与搜索胶囊。桌面库 220 条布局记录、11 个页面的所检字段摘要与主题图标归档 SHA-256 均与升级前一致。`system_server` 与 SystemUI 的 PID 延续。
- 首次升级时，保持运行的 KeiHome 首页仍显示 `Home 330`。首页和「关于」共享的设备信息当时仅在 ViewModel 初始化时读取。现在收到当前用户的系统桌面包变更时会重读，复用现有包变更监听。最终状态卡实测显示 `Home 338`、桌面在线、模块已就绪。API 102 的 9 个已观察目标全部重载成功。未重复安装桌面触发第二次热升级。设备回执为 `pandora/final-state.json`、`pandora/final-reload.json` 与 `pandora/final-status.png`。
- 当前图标包下的 1×1 文件夹与 Dock 已检查。本次没有在 0338 上重新应用 Monet 图标包、制造通知角标做调暗对照或模拟壁纸服务断线。相关离线结果见上表，[0330 记录](launcher-0330-compatibility.md)保留上一版的实测范围。
