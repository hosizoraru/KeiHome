<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="../branding/exports/keihome-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="../branding/exports/keihome-light.svg" />
  <img alt="KeiHome" src="../branding/exports/keihome-light.svg" width="72" />
</picture>

# KeiHome 追加アイコンギャラリー

**5 種の ColorOS ART+ スタイル × 厳選 24 種のアートワーク（25 アプリ対応・計 120 枚の再描画ダークアイコン）**

[简体中文](README.md) · [English](README.en.md) · **日本語**

[← KeiHome メインページへ戻る](../README.ja.md) · [アイコンカスタマイズ](../icon-customization.md) · [描画コントラクト](../icon-rendering-contracts.md)

<br />

[クラシック](#classic) · [デイライト](#daylight) · [ナイトシャドウ](#nightshadow) · [マテリアル](#material) · [ペブル](#pebble) · [収録アプリ一覧 (25 アプリ)](#catalog) · [使い方と優先順位](#usage)

</div>

---

KeiHome の **アイコンパック → KeiHome の追加アイコン** には、ColorOS ART+ デザイン言語に準拠した 5 つのダークアイコンスタイルが内蔵されており、定番ツールやシステムアプリのダーク表示をアプリ内で比較しながら一括適用できます。以下、各スタイルにつき 1 枚の 6 × 4 全覧画像を掲載しています。

> [!NOTE]
> 以下 5 種類の静的アセット（`240 × 240` `.webp`）に加え、スタイル選択では端末上の導入済み APK から前景を動的に抽出してダーク台紙へ合成する第 6 のモード **元アイコン自動合成**（`classic_adaptive`）も選択できます。

---

<a id="classic"></a>
## 1. ColorOS · クラシック · ART+

> **デザイン特徴**：統一された `#2F2F2F → #121212` チャコールグラデーション台紙と再描画アイコン（標準スタイル）。

<p align="center">
  <img src="coloros-classic-art-plus.webp" alt="ColorOS · クラシック · ART+ 全 24 枚一覧" width="100%" />
</p>

<a id="daylight"></a>
## 2. ColorOS · デイライト · ART+

> **デザイン特徴**：鮮やかな蛍光グラデーション台紙と発光ホワイト前景により、暗い背景でも視認性を確保。

<p align="center">
  <img src="coloros-daylight-art-plus.webp" alt="ColorOS · デイライト · ART+ 全 24 枚一覧" width="100%" />
</p>

<a id="nightshadow"></a>
## 3. ColorOS · ナイトシャドウ · ART+

> **デザイン特徴**：統一された `#0F0F0F` マットブラック台紙に、純白ラインと鮮明なアクセントカラーを組み合わせたミニマル表現。

<p align="center">
  <img src="coloros-nightshadow-art-plus.webp" alt="ColorOS · ナイトシャドウ · ART+ 全 24 枚一覧" width="100%" />
</p>

<a id="material"></a>
## 4. ColorOS · マテリアル · ART+

> **デザイン特徴**：正方形の枠で切り抜かない立体ペーパークラフト造形と柔らかな陰影を備えたマテリアルアイコン。

<p align="center">
  <img src="coloros-material-art-plus.webp" alt="ColorOS · マテリアル · ART+ 全 24 枚一覧" width="100%" />
</p>

<a id="pebble"></a>
## 5. ColorOS · ペブル · ART+

> **デザイン特徴**：フラットなマット色台紙に丸みのある白線と半透明レイヤーを重ねた柔らかなデザイン。

<p align="center">
  <img src="coloros-pebble-art-plus.webp" alt="ColorOS · ペブル · ART+ 全 24 枚一覧" width="100%" />
</p>

---

<a id="catalog"></a>
## 収録アプリ一覧（24 種のアートワーク・25 アプリ対応）

各シート内の配置は左上から右下へ（1〜24 番）下表の順序に対応しています。**MT Manager（共存版）**（`bin.mt.plus.canary`）は独立した任意項目（既定オフ）として 2 番の MT Manager アートワークを共用します：

| # | アプリ名 | パッケージ名 | 対象スコープ / 補足 |
| :---: | --- | --- | --- |
| 1 | Scene | `com.omarea.vtools` | Activity 指定：`com.omarea.vtools.activities.ActivityMain` |
| 2 | MT Manager | `bin.mt.plus` | パッケージ全体 |
| 2b | MT Manager（共存版） | `bin.mt.plus.canary` | パッケージ全体（2 番の MT アートワークを共用・既定オフ） |
| 3 | LibChecker | `com.absinthe.libchecker` | パッケージ全体 |
| 4 | KernelSU | `me.weishu.kernelsu` | パッケージ全体 |
| 5 | Updater | `top.yukonga.updater.kmp` | パッケージ全体 |
| 6 | MeiloX | `com.neoruaa.meilox` | パッケージ全体 |
| 7 | ダウンロード | `com.android.providers.downloads.ui` | パッケージ全体 |
| 8 | ダウンロードマネージャー | `com.android.providers.downloads` | アプリアイコン本体のみ（`applicationIconOnly`） |
| 9 | ウォレット | `com.mipay.wallet` | パッケージ全体 |
| 10 | Xiaomi コミュニティ | `com.xiaomi.vipaccount` | パッケージ全体 |
| 11 | サービスとフィードバック | `com.miui.miservice` | パッケージ全体 |
| 12 | IT之家 | `com.ruanmei.ithome` | パッケージ全体 |
| 13 | Shizuku | `moe.shizuku.privileged.api` | パッケージ全体 |
| 14 | Keyguard | `com.artemchep.keyguard` | パッケージ全体 |
| 15 | キー認証 | `io.github.vvb2060.keyattestation` | パッケージ全体 |
| 16 | VPN ホットスポット | `be.mygod.vpnhotspot` | パッケージ全体 |
| 17 | ミュージック | `com.miui.player` | パッケージ全体 |
| 18 | Salt Player | `com.salt.music` | パッケージ全体 |
| 19 | Anywhere- | `com.absinthe.anywhere_` | Activity 指定：`com.absinthe.anywhere_.MainAliasActivity` |
| 20 | LowLevelDetector | `net.imknown.android.forefrontinfo` | パッケージ全体 |
| 21 | Fileyan | `com.mgenware.fileyan` | パッケージ全体 |
| 22 | DevCheck | `flar2.devcheck` | パッケージ全体 |
| 23 | UU Remote | `com.netease.uuremote` | パッケージ全体 |
| 24 | OpenDisplay | `com.peetzweg.opendisplay` | パッケージ全体 |

---

<a id="usage"></a>
## 使い方と優先順位

1. KeiHome の **アイコンパック → KeiHome の追加アイコン** を開き、5 種の ColorOS ART+ スタイルまたは **元アイコン自動合成** を選択します。
2. 各行で「現在のアイコンパック」と「KeiHome」のダーク表示を横並び比較でき、導入状況フィルター・並び替え・一括操作を利用できます。
3. スタイル変更や項目オン／オフ後は、アイコンパック画面へ戻って **更新** し、テーマアプリで再適用してください。
4. **優先順位**：取り込み時の「常にライト」設定、固定したカスタムアイコン、元アイコンの保持、パック独自の動的アイコンが常に優先されます。追加ダークアイコンは外観が「システムに従う（ダーク時）」または「常にダーク」の場合のみ有効になります。
