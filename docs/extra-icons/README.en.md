<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="../branding/exports/keihome-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="../branding/exports/keihome-light.svg" />
  <img alt="KeiHome" src="../branding/exports/keihome-light.svg" width="72" />
</picture>

# KeiHome Extra Icons Gallery

**5 ColorOS ART+ completion styles × 24 curated dark artworks (covering 25 apps, 120 bundled redesigned assets total)**

[简体中文](README.md) · **English** · [日本語](README.ja.md)

[← Back to KeiHome README](../README.en.md) · [Icon customization](../icon-customization.md) · [Rendering contracts](../icon-rendering-contracts.md)

<br />

[Classic](#classic) · [Daylight](#daylight) · [Night Shadow](#nightshadow) · [Material](#material) · [Pebble](#pebble) · [25-App Catalog](#catalog) · [Usage & Priority](#usage)

</div>

---

Under **Icon Packs → KeiHome extra icons**, KeiHome ships 5 complete dark completion sets aligned with ColorOS ART+ visual languages—covering popular root/system tools, utilities, and OEM apps with side-by-side comparison and batch toggles. Each section below shows one complete 6 × 4 contact sheet covering the 24 redesigned artwork sets (25 supported apps).

> [!NOTE]
> Alongside the 5 static bundled ART+ sets (`240 × 240` `.webp` assets), the style selector also offers a 6th runtime mode—**Original icon synthesis** (`classic_adaptive`)—which extracts foregrounds dynamically from installed APKs on device and therefore has no static preset sheet.

---

<a id="classic"></a>
## 1. ColorOS · Classic · ART+

> **Design language**: Unified `#2F2F2F → #121212` dark graphite gradient plate with redesigned foreground artwork (default style).

<p align="center">
  <img src="coloros-classic-art-plus.webp" alt="ColorOS · Classic · ART+ all 24 icons showcase" width="100%" />
</p>

<a id="daylight"></a>
## 2. ColorOS · Daylight · ART+

> **Design language**: Vibrant fluorescent gradient plates paired with luminous white glyphs for bold color separation.

<p align="center">
  <img src="coloros-daylight-art-plus.webp" alt="ColorOS · Daylight · ART+ all 24 icons showcase" width="100%" />
</p>

<a id="nightshadow"></a>
## 3. ColorOS · Night Shadow · ART+

> **Design language**: Unified `#0F0F0F` matte obsidian plate with pure white monoline strokes and vivid chromatic accents.

<p align="center">
  <img src="coloros-nightshadow-art-plus.webp" alt="ColorOS · Night Shadow · ART+ all 24 icons showcase" width="100%" />
</p>

<a id="material"></a>
## 4. ColorOS · Material · ART+

> **Design language**: Sculpted freeform paper-craft Material silhouettes with soft layered depth shadows and no uniform square crop.

<p align="center">
  <img src="coloros-material-art-plus.webp" alt="ColorOS · Material · ART+ all 24 icons showcase" width="100%" />
</p>

<a id="pebble"></a>
## 5. ColorOS · Pebble · ART+

> **Design language**: Flat matte vivid color plates combining rounded white line work and subtle translucent secondary layers.

<p align="center">
  <img src="coloros-pebble-art-plus.webp" alt="ColorOS · Pebble · ART+ all 24 icons showcase" width="100%" />
</p>

---

<a id="catalog"></a>
## 25-App Catalog (24 Artwork Sets)

Grid tiles read left-to-right, top-to-bottom (slots 1–24) in the order below; **MT Manager (Canary)** (`bin.mt.plus.canary`) is an independent opt-in entry reusing slot 2's MT artwork:

| # | App Name | Package Name | Scope / Notes |
| :---: | --- | --- | --- |
| 1 | Scene | `com.omarea.vtools` | Activity-scoped: `com.omarea.vtools.activities.ActivityMain` |
| 2 | MT Manager | `bin.mt.plus` | Package-wide match |
| 2b | MT Manager (Canary) | `bin.mt.plus.canary` | Package-wide match (reuses slot 2 MT artwork, off by default) |
| 3 | LibChecker | `com.absinthe.libchecker` | Package-wide match |
| 4 | KernelSU | `me.weishu.kernelsu` | Package-wide match |
| 5 | Updater | `top.yukonga.updater.kmp` | Package-wide match |
| 6 | MeiloX | `com.neoruaa.meilox` | Package-wide match |
| 7 | Downloads | `com.android.providers.downloads.ui` | Package-wide match |
| 8 | Download Manager | `com.android.providers.downloads` | Application icon only (`applicationIconOnly`) |
| 9 | Wallet | `com.mipay.wallet` | Package-wide match |
| 10 | Xiaomi Community | `com.xiaomi.vipaccount` | Package-wide match |
| 11 | Services & feedback | `com.miui.miservice` | Package-wide match |
| 12 | IT Home | `com.ruanmei.ithome` | Package-wide match |
| 13 | Shizuku | `moe.shizuku.privileged.api` | Package-wide match |
| 14 | Keyguard | `com.artemchep.keyguard` | Package-wide match |
| 15 | Key Attestation | `io.github.vvb2060.keyattestation` | Package-wide match |
| 16 | VPN Hotspot | `be.mygod.vpnhotspot` | Package-wide match |
| 17 | Music | `com.miui.player` | Package-wide match |
| 18 | Salt Player | `com.salt.music` | Package-wide match |
| 19 | Anywhere- | `com.absinthe.anywhere_` | Activity-scoped: `com.absinthe.anywhere_.MainAliasActivity` |
| 20 | LowLevelDetector | `net.imknown.android.forefrontinfo` | Package-wide match |
| 21 | Fileyan | `com.mgenware.fileyan` | Package-wide match |
| 22 | DevCheck | `flar2.devcheck` | Package-wide match |
| 23 | UU Remote | `com.netease.uuremote` | Package-wide match |
| 24 | OpenDisplay | `com.peetzweg.opendisplay` | Package-wide match |

---

<a id="usage"></a>
## Usage & Precedence

1. Open **Icon Packs → KeiHome extra icons** to switch among the 5 ColorOS ART+ styles or **Original icon synthesis**.
2. Compare the **Current icon pack** side by side with **KeiHome** dark previews in each row, filter by install/override status, or apply batch actions.
3. After switching styles or changing selections, tap **Update** on your icon pack and reapply it in Themes.
4. **Precedence**: The **Always light** import setting, pinned custom mappings, **Preserved originals**, and authored live/dynamic pack icons always take priority. Extra dark icons apply only when System or Dark appearance is active.
