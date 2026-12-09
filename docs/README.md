<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="branding/exports/keihome-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="branding/exports/keihome-light.svg" />
  <img alt="KeiHome" src="branding/exports/keihome-light.svg" width="112" />
</picture>

# KeiHome

**面向小米 HyperOS 的现代化桌面图标与系统外观定制模块**

[![GitHub Release](https://img.shields.io/github/v/release/hosizoraru/KeiHome?style=flat-square&color=d4427a)](https://github.com/hosizoraru/KeiHome/releases/latest)
[![Main Build](https://img.shields.io/github/actions/workflow/status/hosizoraru/KeiHome/build.yml?branch=main&style=flat-square&label=CI)](https://github.com/hosizoraru/KeiHome/actions/workflows/build.yml)
[![Android API](https://img.shields.io/badge/Android-API%2037%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](versioning.md)
[![Xposed API](https://img.shields.io/badge/Xposed-API%20102-6C63FF?style=flat-square)](static-scope.md)
[![License](https://img.shields.io/github/license/hosizoraru/KeiHome?style=flat-square&color=blue)](../LICENSE)
[![Telegram](https://img.shields.io/badge/Telegram-Updates-26A5E4?style=flat-square&logo=telegram&logoColor=white)](https://t.me/VoyagerMIUIUpdate)

**简体中文** · [English](README.en.md) · [日本語](README.ja.md)

[下载稳定版](https://github.com/hosizoraru/KeiHome/releases/latest) · [历史更新日志](https://github.com/hosizoraru/KeiHome/releases) · [Telegram 更新频道](https://t.me/VoyagerMIUIUpdate) · [问题反馈](https://github.com/hosizoraru/KeiHome/issues)

<br />

[界面预览](#界面预览) · [核心特性](#核心特性) · [方案对比](#图标方案能力一览) · [架构原理](#架构原理) · [安装与启用](#安装与启用) · [常见问题](#常见问题) · [构建与文档](#本地构建与文档)

</div>

---

KeiHome 基于 **Kotlin + Jetpack Compose + MIUIX (OS4 Glass)** 与 **libxposed API 102 + ARM64 原生钩子** 构建，将图标包生成与映射、全界面 Monet 取色、系统桌面深色模式实时压暗、Dock 与手势栏美学统一收敛到一个遵循 HyperOS 4 柔光玻璃交互规范的控制台内。

## 界面预览

<div align="center">
<table>
  <tr>
    <td align="center" width="25%">
      <img src="screenshots/status.webp" width="200" alt="状态总览" /><br />
      <sub><b>状态总览</b><br />运行时、桌面原生链路与环境信息</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/icon-packs.webp" width="200" alt="图标包管理" /><br />
      <sub><b>图标包中心</b><br />当前主包统计、方案管理与一键更新</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/extra-icons.webp" width="200" alt="KeiHome 额外补全" /><br />
      <sub><b>KeiHome 额外补全</b><br />5 套 ColorOS ART+ · <a href="extra-icons/README.md">查看全部图鉴 →</a></sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/dark-mode.webp" width="200" alt="深色模式设置" /><br />
      <sub><b>深色模式设置</b><br />桌面实时压暗与 5 档 OLED 启动遮罩</sub>
    </td>
  </tr>
</table>
</div>

## 核心特性

### 图标包生成、补全与精细映射

- **多元图标生态接入**：支持内置 HyperOS 方案（默认／经典／无界，运行时直读系统内置归档）与 ColorOS 方案（**经典、彩昼、夜影、材料、鹅卵石**及 **ART+** 重绘，带几何底板识别与紧致包围盒裁剪），同时支持从 **GitHub Git 直连**同步[完美图标补全计划](https://github.com/pzcn/Perfect-Icons-Completion-Project)、获取 **Apple 图标方案**（浅色／深色／iOS 26 Mono 液态玻璃与单色），以及导入本地 **APK / MTZ / ZIP** 图标包。[图标定制文档](icon-customization.md) · [完美图标接入](perfect-icons.md)
- **KeiHome 额外补全与 5 套 ART+ 重绘风格**：内置 ColorOS 经典、彩昼、夜影、材料、鹅卵石 **5 套 × 24 组重绘深色图标（覆盖 25 个应用）**（并支持原图自动合成），配备「全部／已开启／未开启」分段切换、安装／覆盖筛选、多模式排序、批量操作菜单与未安装应用预览。[查看全部 5 套风格图鉴](extra-icons/README.md)
- **逐应用精细控制与高密度「应用」面板**：一屏四态（浅色／深色／Monet 浅／Monet 深）实时对比展台，支持逐应用**保留原图标**、自定义映射（含静态分层背景／前景）、别名防串扰保护以及静态日夜图标包切换；在全部图标包页面提供独立的**深色模式下调暗图标**开关与生效范围（仅未适配深色图标／全部图标）。

### Monet 动态取色与跨界面同步

- **全系统取色与调色板定制**：支持主屏幕壁纸取色与自定义色板（Pixel / AOSP 风格），预览亮／暗四色组，并对支持的系统图标及第三方补全层按需生效。[Monet 文档](monet-customization.md)
- **多宿主同步一致性**：打通系统桌面、状态栏、通知中心、最近任务、侧边栏、设置及系统分享面板的深浅色切换与 Monet 图标同步，消除定时／自动深浅色切换后的图标残留与缓存错位。

### 系统桌面、深色模式与手势条定制

- **深色模式下实时调暗桌面图标（免重制图标包）**：在「桌面 → 深色模式设置 → 桌面图标与角标」提供开关与 **50%–95% 亮度滑块**，仅在系统深色模式与系统桌面内通过原生渲染管线实时按比例压暗普通图标、Dock、折叠文件夹预览、大图标与动态图标，浅色模式自动恢复，不影响其他界面或既有图标包。
- **启动遮罩夜间适配（5 档 OLED 风格）**：内置增强纯黑（`#000000`）、深炭 OLED（`#121212`）、适中深灰（`#181818`）、柔和浅灰（`#303030`）与护眼暖黑（`#1C1814`）五档预设与实时色块预览。
- **HyperOS 4 仿生柔光晶透手势条与桌面增强**：支持系统桌面自动隐藏手势条、Dock 材质／圆角／布局微调、深色壁纸调暗（修复锁屏编辑器透出桌面）、桌面壁纸服务断连自愈恢复状态栏反色，以及按需开启的哔哩哔哩专属手势适配。[桌面设置入口](desktop-navigation.md) · [手势栏适配](gesture-navigation-backdrop.md)

### MIUIX OS4 视觉与现代化 API 102 运行时

- **MIUIX OS4 Glass 与双形态自适应**：采用连续平滑圆角、渐进模糊顶栏、`GlassBottomSheet` 说明面板快捷直达跳转，全面适配紧凑手机竖屏与大屏／折叠屏布局，并针对浅／深双主题独立校准对比度。[MIUIX OS4 / Glass](miuix/README.md)
- **现代 Xposed 运行时**：原生接入 `libxposed` API 102 与 `autoHotReload`，Java 层更新热重载生效，支持直接冷启动唤起 LSPosed 管理器与日志界面。

## 图标方案能力一览

| 方案类型 | 日夜切换 | Monet 取色 | 图标包内夜间调暗 | 桌面实时压暗 | 动态 / MAML 图标 | 来源与构建方式 |
| --- | :---: | :---: | :---: | :---: | :---: | --- |
| **HyperOS 内置**（默认 / 经典 / 无界） | 系统原生 | 原生 / 补全 | ✓ | ✓ | ✓ | 运行时直读系统内置主题归档 |
| **ColorOS**（经典 / 彩昼 / 夜影 / 材料 / 鹅卵石） | 静态 / 动态 | ✓ | ✓ | ✓ | ✓（含几何防缩印裁切） | 内置资源 + 5 套 ART+ 补全（可选） |
| **完美图标补全计划** | ✓ | ✓ | ✓ | ✓ | 静态导出 / 原生保留 | GitHub Git 直连增量同步与并行衍生 |
| **Apple 图标包** | 浅 / 深 / Mono | ✓ | ✓ | ✓ | 静态导出 / 原生保留 | 混合批量拉图 + iOS 26 液态玻璃 / 单色 |
| **APK / MTZ / ZIP 导入** | 跟随 / 静态切换 | ✓ | ✓ | ✓ | 按原包 / 分层合成 | 单遍流式打包与多线程校验 |

## 架构原理

KeiHome 采用「前后端分离 + 租约同步 + 原生合约验证」架构：配置端只负责生成清单与持久化偏好，真正的跨进程状态同步与宿主渲染分别由 `system_server` 与各宿主内的精简钩子闭环承载：

```mermaid
flowchart LR
  UI["KeiHome App\nJetpack Compose · MIUIX OS4"] -->|"Preferences / CLI / SecretCode"| SS["system_server\nAPI 102 协调器与租约中心"]
  UI -->|"单遍 MTZ 打包 / 导出"| TM["主题壁纸\ncom.android.thememanager"]
  SS -->|"45s 租约 / 状态位图 / 外观通知"| HOME["系统桌面 com.miui.home\nARM64 libapp.so 原生钩子"]
  SS -->|"夜间通知刷新 / 启动遮罩 / 柔光手势条"| SYSUI["系统界面\ncom.android.systemui"]
  SS -->|"跨进程图标同步"| OTHER["设置 · 分享面板 · 安全中心"]
  SS -.->|"可选 · 仅开启时按需申请"| BILI["哔哩哔哩\ntv.danmaku.bili"]
```

## 环境要求与作用域

| 项目 | 要求 |
| --- | --- |
| 设备架构 | `arm64-v8a` |
| 系统版本 | Android **API 37+**（小米 HyperOS；具体能力取决于系统桌面、主题壁纸与 SystemUI 版本） |
| 框架环境 | 支持现代 **Xposed API 102** 的 LSPosed |

<details>
<summary><b>模块作用域说明（7 项核心作用域 + 1 项按需可选作用域，点击展开）</b></summary>

KeiHome 在 `META-INF/xposed/scope.list` 中声明了静态作用域并支持在应用内引导授权（详见 [静态作用域规范](static-scope.md)）：

| 作用域包名 | 界面显示名称 | 作用范围 |
| --- | --- | --- |
| `system` | 系统框架 | 系统级外观／配置同步与部分近期任务应用图标快照 |
| `com.miui.home` | 系统桌面 | 桌面／Dock／大图标／文件夹实时压暗、Dock 材质与排版、Monet 选择与壁纸重连自愈 |
| `com.android.thememanager` | 主题壁纸 | 将生成或导入的图标包、静态日夜归档导入系统主题路径并自动应用 |
| `com.android.systemui` | 系统界面 | 通知图标同步、启动遮罩夜间适配、仿生柔光玻璃手势条 |
| `com.android.intentresolver` | 系统分享 | 受支持机型上系统分享面板内的应用图标同步 |
| `com.miui.securitycenter` | 安全中心 · 侧边栏 | 受支持进程与侧边栏内的应用图标适配 |
| `com.android.settings` | 设置 | 应用信息及应用管理列表内的图标适配 |
| `tv.danmaku.bili` | 哔哩哔哩（可选） | 仅在开启「哔哩哔哩专属适配」后按需申请、关闭自动移除，用于首页底栏手势同步 |

</details>

## 安装与启用

1. 前往 [GitHub Releases](https://github.com/hosizoraru/KeiHome/releases/latest) 下载最新已签名 APK 并安装。
2. 在 **LSPosed 管理器**中启用 KeiHome，并在初次打开 KeiHome 后按**使用向导**一键授权所需作用域。
3. **首次激活**请完整重启一次设备，解锁并回到系统桌面后，在 KeiHome「状态」页确认系统框架与系统桌面均显示就绪。
4. 前往「图标包」浏览、预览并生成／更新你喜欢的方案，在系统主题壁纸中应用生效；后续若调整「应用」中的映射或「保留原图标」，按页面横幅提示更新并重新应用即可。

> [!TIP]
> - **日常覆盖升级**：KeiHome 支持 **Xposed API 102 自动热重载**。若更新日志提示**未改动桌面原生库（`.so`）**，所有作用域均会热重载生效，无需重启；若更新说明注明**改动了桌面原生库**，覆盖安装后只需在应用详情中结束并重新打开一次「系统桌面（`com.miui.home`）」即可加载新版 `.so`，通常无需整机重启。
> - **重看引导**：随时可在「设置 → 更新日志」顶部入口重新打开首次使用向导。

## 常见问题

<details>
<summary><b>1. 「桌面深色模式实时调暗」和「图标包深色模式下调暗图标」有什么区别？</b></summary>

- **桌面深色模式实时调暗**（入口：`桌面 → 深色模式设置 → 桌面图标与角标`）：不改动任何图标包，也不修改应用自带深色图标以外的其他界面，只在**系统深色模式**且**系统桌面（含 Dock 与文件夹）**内实时压暗，拖动 `50%–95%` 滑块即可立竿见影。
- **图标包按包调暗**（入口：`图标包 → 各方案设置`）：在生成或导出图标包阶段静态烘焙 `214/255` 亮度（浅色保持原样），支持「只压暗未适配深色图标的应用（保留已有深色图标的原样）」，可在通知中心、设置、分享面板等跨界面生效。两者在说明弹窗中均已提供一键互相跳转。

</details>

<details>
<summary><b>2. 覆盖更新 KeiHome 后需要重启手机吗？</b></summary>

绝大多数维护更新**不需要重启整机**。Java 层钩子通过 LSPosed API 102 自动热重载即时更新；只有当该版本更新了 `com.miui.home` 载入的原生库（`.so`）时，才需要结束并重启一次「系统桌面」加载新 `.so`（模块会主动弹出引导提示并支持直达系统桌面应用详情）。

</details>

<details>
<summary><b>3. 为什么状态栏通知、系统分享或设置里极少数图标仍保持系统原样？</b></summary>

KeiHome 的跨宿主 Hook 基于签名、资源契约与运行时版本特征进行精确校验，当遇到不支持的宿主进程版本、语义歧义条目、动态实时图标或被用户加入了「保持原图标」列表的应用时，会安全回退为原生图标以确保系统稳定性。

</details>

<details>
<summary><b>4. 为什么作用域列表里有 `tv.danmaku.bili`，但首次向导没有一起勾选？</b></summary>

`tv.danmaku.bili` 是为「沉浸式手势导航栏 → 哔哩哔哩专属适配」保留的**按需可选作用域**。只有你在界面手动开启该开关并点击申请时，KeiHome 才会向 LSPosed 请求授权；关闭开关后会自动通过 `removeScope` 移除，避免未使用的进程在冻结状态下拖慢热重载通知。

</details>

<details>
<summary><b>5. 升级版本后为什么 ColorOS 图标包卡片会提示「更新」？</b></summary>

当图标包生成管线或渲染契约有重要修复（例如 Schema 27 修复自带圆角／超椭圆底板图标的双重白框缩印问题，或新增补全规则）时，KeiHome 会比对已生成包的清单 Schema 版本并提示更新。点击一次「更新」并重新应用即可获得修复效果，原有映射与自定义保留设置不会丢失。

</details>

## 本地构建与文档

KeiHome 使用 **JDK 25**（`:build-logic` 使用 **JDK 17** 工具链）、**Python 3**、**Gradle 9.9.3** 与 Android NDK / CMake 构建 Kotlin + C++/ARM64 汇编产物。请通过 `ANDROID_HOME` 或根目录 `local.properties` 中的 `sdk.dir` 指定包含以下组件的 Android SDK，并配置 GitHub Packages 凭据（`gpr.user` / `gpr.key` 或环境变量 `GITHUB_ACTOR` / `GITHUB_TOKEN`，需 `read:packages` 权限）以拉取 MIUIX 快照。干净源码签出（无 `.artifacts/` 可选 ColorOS 资源包）即可直接构建；完整本地构建、可选内置图标打包与工作树参数见 [应用构建说明](../app/README.md)。

```sh
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;38.0.0-rc1" \
  "ndk;30.0.16248370" "cmake;4.1.2"
```

在仓库根目录执行构建、测试或本地化检查：

```sh
./gradlew :build-logic:check :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 scripts/checks.py i18n --run            # 校验中/英/日三语资源与格式化
python3 scripts/checks.py scripts-stdlib --run  # 运行无额外依赖的脚本与固化规则单测
```

| 主题 | 文档入口 |
| --- | --- |
| 架构与目录职责 | [项目结构](project-structure.md) · [应用模块说明](../app/README.md) · [构建逻辑 `build-logic`](../build-logic/README.md) |
| 版本规范与发布签名 | [版本与签名说明](versioning.md) · [GitHub Actions 工作流](ci.md) |
| 验证与工具脚本 | [测试指南](testing.md) · [维护脚本目录](../scripts/README.md) |
| 渲染契约与图标图鉴 | [额外补全图鉴（5 套 ART+）](extra-icons/README.md) · [图标渲染契约](icon-rendering-contracts.md) · [MIUIX OS4 / Glass 指南](miuix/README.md) · [静态作用域说明](static-scope.md) |
| 参与贡献与翻译 | [贡献指南](../CONTRIBUTING.md) · [本地化规范](localization.md) |

## 问题反馈

提交 [Issue](https://github.com/hosizoraru/KeiHome/issues) 前请尽量附带以下信息，以便快速定位：

- **版本环境**：KeiHome 完整版本号、HyperOS 系统版本、系统桌面版本（可在 KeiHome「状态」页查看）
- **复现说明**：触发步骤及效果／异常截图或录屏
- **日志附件**：图标、桌面或系统界面等模块问题请附 **LSPosed 日志**；KeiHome 本体界面问题请附 **应用日志**

## 致谢与开源许可

- 本项目源代码基于 [Apache License 2.0](../LICENSE) 开源；第三方库、图标与视觉素材均保留各自原有许可协议，详见 [项目声明](../NOTICE) 与 [第三方许可声明](../THIRD_PARTY_NOTICES.md)。
- 感谢 [MIUIX](https://github.com/compose-miuix-ui/miuix)、[完美图标补全计划](https://github.com/pzcn/Perfect-Icons-Completion-Project)、[libxposed](https://github.com/libxposed) 等优秀开源上游项目对本项目的支持。
- 特别感谢 [@jizizr](https://github.com/jizizr) 对 KeiHome 的持续代码贡献（[PR #1](https://github.com/hosizoraru/KeiHome/pull/1) 静态日夜图标切换与桌面批量刷新、[PR #2](https://github.com/hosizoraru/KeiHome/pull/2) 静态切换后通知图标同步、[PR #3](https://github.com/hosizoraru/KeiHome/pull/3) 定时／自动深浅色切换通知刷新）。

<a href="https://github.com/hosizoraru/KeiHome/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=hosizoraru/KeiHome" alt="Contributors" />
</a>

<details>
<summary><b>Star History</b></summary>

<a href="https://www.star-history.com/#hosizoraru/KeiHome&Date">
 <picture>
   <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=hosizoraru/KeiHome&type=Date&theme=dark" />
   <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=hosizoraru/KeiHome&type=Date" />
   <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=hosizoraru/KeiHome&type=Date" />
 </picture>
</a>

</details>
