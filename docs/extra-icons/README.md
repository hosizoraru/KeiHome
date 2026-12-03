<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="../branding/exports/keihome-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="../branding/exports/keihome-light.svg" />
  <img alt="KeiHome" src="../branding/exports/keihome-light.svg" width="72" />
</picture>

# KeiHome 额外补全图标图鉴

**5 套 ColorOS ART+ 重绘风格 × 24 组精选深色图标（覆盖 25 个应用，共 120 枚内置重绘资产）**

**简体中文** · [English](README.en.md) · [日本語](README.ja.md)

[← 返回 KeiHome 主页](../README.md) · [图标定制文档](../icon-customization.md) · [渲染契约规范](../icon-rendering-contracts.md)

<br />

[经典 Classic](#classic) · [彩昼 Daylight](#daylight) · [夜影 Night Shadow](#nightshadow) · [材料 Material](#material) · [鹅卵石 Pebble](#pebble) · [25 应用清单](#catalog) · [使用与优先级](#usage)

</div>

---

KeiHome 在 **图标包 → KeiHome 额外补全** 中内置了 5 套对齐官方 ColorOS ART+ 视觉语言的深色补全风格，覆盖常见工具、玩机组件与系统应用，无需依赖第三方图标包补全即可为已启用应用提供一致的深色外观。以下每套风格各提供一张 6 × 4 全览图，图标顺序与下方清单及应用内列表对应。

> [!NOTE]
> 除了以下 5 套静态内置重绘包（`240 × 240` `.webp` 资源）外，补全风格选择器还提供第 6 种运行时方案——**应用原图自动合成**（`classic_adaptive`）：在设备端实时从已安装 APK 提取前景并合成深色渐变底板，因此无静态预设图鉴。

---

<a id="classic"></a>
## 1. ColorOS · 经典 · ART+

> **设计特征**：统一 `#2F2F2F → #121212` 深炭灰渐变底板与重绘前景（默认推荐风格）。

<p align="center">
  <img src="coloros-classic-art-plus.webp" alt="ColorOS · 经典 · ART+ 全 24 枚图标展示" width="100%" />
</p>

<a id="daylight"></a>
## 2. ColorOS · 彩昼 · ART+

> **设计特征**：鲜明荧光渐变底板搭配高光白透符号，在暗色桌面上依然保留高辨识度色彩层次。

<p align="center">
  <img src="coloros-daylight-art-plus.webp" alt="ColorOS · 彩昼 · ART+ 全 24 枚图标展示" width="100%" />
</p>

<a id="nightshadow"></a>
## 3. ColorOS · 夜影 · ART+

> **设计特征**：统一 `#0F0F0F` 哑黑底板与纯白描边高饱和点缀，极简线条贴合深色极客桌面。

<p align="center">
  <img src="coloros-nightshadow-art-plus.webp" alt="ColorOS · 夜影 · ART+ 全 24 枚图标展示" width="100%" />
</p>

<a id="material"></a>
## 4. ColorOS · 材料 · ART+

> **设计特征**：立体折纸质感独立自由轮廓（无固定底板裁切）搭配柔光层次阴影。

<p align="center">
  <img src="coloros-material-art-plus.webp" alt="ColorOS · 材料 · ART+ 全 24 枚图标展示" width="100%" />
</p>

<a id="pebble"></a>
## 5. ColorOS · 鹅卵石 · ART+

> **设计特征**：柔和纯平哑光底色搭配圆润白线与半透副层，兼顾柔和观感与统一形制。

<p align="center">
  <img src="coloros-pebble-art-plus.webp" alt="ColorOS · 鹅卵石 · ART+ 全 24 枚图标展示" width="100%" />
</p>

---

<a id="catalog"></a>
## 收录应用清单（24 组画作，覆盖 25 个应用）

上方每张全览图按从左到右、从上到下（第 1–24 格）与下表一一对应；其中 **MT 管理器（共存版）**（`bin.mt.plus.canary`）作为独立默认关闭条目复用第 2 格 MT 管理器画作：

| # | 应用名称 | 包名 | 匹配作用域 / 说明 |
| :---: | --- | --- | --- |
| 1 | Scene | `com.omarea.vtools` | 指定入口 Activity `com.omarea.vtools.activities.ActivityMain` |
| 2 | MT 管理器 | `bin.mt.plus` | 全包匹配 |
| 2b | MT 管理器（共存版） | `bin.mt.plus.canary` | 全包匹配（复用第 2 格 MT 画作，默认关闭） |
| 3 | LibChecker | `com.absinthe.libchecker` | 全包匹配 |
| 4 | KernelSU | `me.weishu.kernelsu` | 全包匹配 |
| 5 | Updater | `top.yukonga.updater.kmp` | 全包匹配 |
| 6 | MeiloX | `com.neoruaa.meilox` | 全包匹配 |
| 7 | 下载管理 | `com.android.providers.downloads.ui` | 全包匹配 |
| 8 | 下载管理程序 | `com.android.providers.downloads` | 仅匹配应用主图标（`applicationIconOnly`） |
| 9 | 钱包 | `com.mipay.wallet` | 全包匹配 |
| 10 | 小米社区 | `com.xiaomi.vipaccount` | 全包匹配 |
| 11 | 服务与反馈 | `com.miui.miservice` | 全包匹配 |
| 12 | IT之家 | `com.ruanmei.ithome` | 全包匹配 |
| 13 | Shizuku | `moe.shizuku.privileged.api` | 全包匹配 |
| 14 | Keyguard | `com.artemchep.keyguard` | 全包匹配 |
| 15 | 密钥认证 | `io.github.vvb2060.keyattestation` | 全包匹配 |
| 16 | VPN 热点 | `be.mygod.vpnhotspot` | 全包匹配 |
| 17 | 音乐 | `com.miui.player` | 全包匹配 |
| 18 | Salt Player | `com.salt.music` | 全包匹配 |
| 19 | Anywhere- | `com.absinthe.anywhere_` | 指定入口 Activity `com.absinthe.anywhere_.MainAliasActivity` |
| 20 | 底层探测器 | `net.imknown.android.forefrontinfo` | 全包匹配 |
| 21 | 文件眼 | `com.mgenware.fileyan` | 全包匹配 |
| 22 | DevCheck | `flar2.devcheck` | 全包匹配 |
| 23 | UU 远程 | `com.netease.uuremote` | 全包匹配 |
| 24 | OpenDisplay | `com.peetzweg.opendisplay` | 全包匹配 |

---

<a id="usage"></a>
## 使用方式与覆盖优先级

1. 在 KeiHome 中进入 **图标包 → KeiHome 额外补全**，顶部可切换 5 套 ColorOS ART+ 风格或「应用原图自动合成」。
2. 每行支持并排对比「当前图标包」与「KeiHome 深色外观」，支持分段标签页（全部／已开启／未开启）、安装与生效状态筛选及批量开关操作。
3. 切换风格或修改勾选后，请返回图标包页点击**更新并重新应用**图标包使其写入桌面主题包。
4. **优先级说明**：导入图标包时勾选的「始终浅色」、用户在「应用」页面手动固定的自定义映射／保留原图标，以及图标包自带的动态图标效果始终优先于额外补全；额外深色图标仅在系统深色模式或跟随系统处于深色时生效。
