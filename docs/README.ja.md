<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="branding/exports/keihome-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="branding/exports/keihome-light.svg" />
  <img alt="KeiHome" src="branding/exports/keihome-light.svg" width="112" />
</picture>

# KeiHome

**Xiaomi HyperOS 向けのモダンなホームアイコン＆システム外観カスタマイズモジュール**

[![GitHub Release](https://img.shields.io/github/v/release/hosizoraru/KeiHome?style=flat-square&color=d4427a)](https://github.com/hosizoraru/KeiHome/releases/latest)
[![Main Build](https://img.shields.io/github/actions/workflow/status/hosizoraru/KeiHome/build.yml?branch=main&style=flat-square&label=CI)](https://github.com/hosizoraru/KeiHome/actions/workflows/build.yml)
[![Android API](https://img.shields.io/badge/Android-API%2037%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](versioning.md)
[![Xposed API](https://img.shields.io/badge/Xposed-API%20102-6C63FF?style=flat-square)](static-scope.md)
[![License](https://img.shields.io/github/license/hosizoraru/KeiHome?style=flat-square&color=blue)](../LICENSE)
[![Telegram](https://img.shields.io/badge/Telegram-Updates-26A5E4?style=flat-square&logo=telegram&logoColor=white)](https://t.me/VoyagerMIUIUpdate)

[简体中文](README.md) · [English](README.en.md) · **日本語**

[安定版をダウンロード](https://github.com/hosizoraru/KeiHome/releases/latest) · [リリースノート](https://github.com/hosizoraru/KeiHome/releases) · [Telegram 更新チャンネル](https://t.me/VoyagerMIUIUpdate) · [問題を報告](https://github.com/hosizoraru/KeiHome/issues)

<br />

[スクリーンショット](#スクリーンショット) · [主な機能](#主な機能) · [機能比較](#アイコンパック機能比較) · [アーキテクチャ](#アーキテクチャ) · [導入手順](#インストール有効化アップデート) · [FAQ](#よくある質問) · [ビルドと開発資料](#ローカルビルドとドキュメント)

</div>

---

KeiHome は **Kotlin + Jetpack Compose + MIUIX (OS4 Glass)** と **libxposed API 102 + ARM64 ネイティブフック** を基盤に構築されたカスタマイズツールです。アイコンパックの生成・マッピング、システム全体の Monet 動的配色、リアルタイムのホーム画面ダークモード減光、Dock・ジェスチャーバーの光学調整を HyperOS 4 ガラスデザインの一つのアプリへ統合しています。

## スクリーンショット

<div align="center">
<table>
  <tr>
    <td align="center" width="25%">
      <img src="screenshots/status.webp" width="200" alt="状態ダッシュボード" /><br />
      <sub><b>状態ダッシュボード</b><br />稼働状況・ネイティブ接続・端末環境</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/icon-packs.webp" width="200" alt="アイコンパック" /><br />
      <sub><b>アイコンパックハブ</b><br />適用中パック統計・各種設定・更新</sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/extra-icons.webp" width="200" alt="KeiHome 追加アイコン" /><br />
      <sub><b>KeiHome 追加アイコン</b><br />ColorOS ART+ 5 スタイル · <a href="extra-icons/README.ja.md">ギャラリー →</a></sub>
    </td>
    <td align="center" width="25%">
      <img src="screenshots/dark-mode.webp" width="200" alt="ダークモード設定" /><br />
      <sub><b>ダークモード設定</b><br />リアルタイム減光＆OLED 起動画面 5 段階</sub>
    </td>
  </tr>
</table>
</div>

## 主な機能

### アイコンパック生成・補完・詳細マッピング

- **多彩なアイコンソースに対応**：端末内蔵の HyperOS 標準スタイル（デフォルト／クラシック／無界をシステムアーカイブから直接読み込み）、ColorOS スタイル（**クラシック・デイライト・ナイトシャドウ・マテリアル・ペブル**および **ART+** 収録・幾何学的プレート検出による二重枠縮小防止）、GitHub Git 直接同期による [Perfect Icons 補完プロジェクト](https://github.com/pzcn/Perfect-Icons-Completion-Project)、**Apple アイコンパック**（ライト／ダーク／iOS 26 Mono リキッドガラス＆モノクローム）、さらにローカルの **APK / MTZ / ZIP** パック取り込みに対応。[アイコンのカスタマイズ](icon-customization.md) · [Perfect Icons の連携](perfect-icons.md)
- **KeiHome 追加アイコンと 5 種の ColorOS ART+ スタイル**：クラシック・デイライト・ナイトシャドウ・マテリアル・ペブルの **5 スタイル × 24 種の再描画ダークアイコン（25 アプリ対応）**（元アイコン自動合成も維持）を搭載。「すべて／有効／無効」の固定タブ、導入・上書きフィルター、多機能ソート、一括操作メニュー、未導入アプリのプレビューに対応しています。[全 5 スタイルギャラリーを見る](extra-icons/README.ja.md)
- **アプリ別詳細コントロールと高密度「アプリ」一覧**：ライト／ダーク／Monet ライト／Monet ダークの 4 形態比較プレビュー、アプリ単位の**元アイコン保持**、カスタム割り当て（静止画レイヤー背景／前景対応）、サードパーティ別パッケージ保護、固定昼夜アイコン切替、パック別の独立した**ダークモード時アイコン減光**（ダークアイコン未対応アプリのみ／すべて）を提供します。

### Monet 動的配色と全画面同期

- **壁紙・カスタムカラーパレット**：ホーム壁紙からの自動抽出やカスタム配色（Pixel / AOSP スタイル）を選び、ライト・ダーク 4 色プレビューを確認しながらアイコンとシステム画面へ適用できます。[Monet の詳細](monet-customization.md)
- **複数スコープ間の完全同期**：システムホーム、ステータスバー、通知センター、最近使ったアプリ、サイドバー、設定、システム共有シートのライト／ダーク切替と Monet 配色を同期し、スケジュール切替時の表示ズレを防ぎます。

### ホーム画面・ダークモード・ジェスチャーバー

- **ダークモード時のリアルタイムホームアイコン減光（パック再生成不要）**：**「ホーム → ダークモード設定 → ホームアイコンとバッジ」** のスイッチと **50%〜95% 明るさスライダー** により、ダークモード有効中のシステムホーム内（通常アイコン・Dock・閉じたフォルダ・大型アイコン・動的アイコン）の輝度だけをリアルタイムで下げます。ライトモードでは自動で元に戻り、アイコンパックや他画面には影響しません。
- **起動画面の夜間対応（5 種類の OLED ダークスタイル）**：強め（`#000000`）、ディープチャコール OLED（`#121212`）、標準（`#181818`）、ソフト（`#303030`）、ウォームダーク（`#1C1814`）をプレビュー付きで切り替えられます。
- **HyperOS 4 バイオニクス調ガラスジェスチャーバーとホーム拡張**：ホーム画面専用ジェスチャーバー非表示、Dock の材質・角丸・配置調整、壁紙調光（ロック画面編集時の透け修正済み）、壁紙アプリ更新後のステータスバー色反転自動復旧、必要時のみ有効化できる Bilibili 下部バー同期を備えています。[ホーム画面の設定](desktop-navigation.md) · [ジェスチャーバー連携](gesture-navigation-backdrop.md)

### MIUIX OS4 Glass UI と API 102 ランタイム

- **MIUIX OS4 Glass＆レスポンシブ設計**：連続滑らか角丸、段階的ブラー付きトップバー、説明シート内の設定直行ジャンプカード、スマートフォン／タブレットの適応レイアウト、ライト／ダーク双方のコントラスト校正を採用しています。[MIUIX OS4 / Glass](miuix/README.md)
- **モダン Xposed 基盤**：`libxposed` API 102 と `autoHotReload` に対応し、Java 側変更はホットリロードで即時反映。バックグラウンド常駐なしでの LSPosed コールド起動・ログ画面直行にも対応しています。

## アイコンパック機能比較

| アイコンソース | 昼夜切替 | Monet 配色 | パック単位の夜間減光 | ホームリアルタイム減光 | 動的 / MAML | 取得・生成方式 |
| --- | :---: | :---: | :---: | :---: | :---: | --- |
| **HyperOS 内蔵**（デフォルト / クラシック / 無界） | システム純正 | 純正 / 補完 | ✓ | ✓ | ✓ | 端末内蔵テーマアーカイブを直接参照 |
| **ColorOS**（クラシック / デイライト / ナイトシャドウ / マテリアル / ペブル） | 固定 / 動的 | ✓ | ✓ | ✓ | ✓（二重枠防止トリミング） | 内蔵パック + ART+ 5 スタイル選択 |
| **Perfect Icons 補完** | ✓ | ✓ | ✓ | ✓ | 静的書き出し / 純正 | GitHub Git 直接差分同期・並列生成 |
| **Apple アイコンパック** | ライト / ダーク / Mono | ✓ | ✓ | ✓ | 静的書き出し / 純正 | ハイブリッド取得・iOS 26 ガラス＆単色 |
| **APK / MTZ / ZIP 取り込み** | システム追従 / 固定 | ✓ | ✓ | ✓ | 元パック準拠 / 合成 | シングルパス構築・並列検証 |

## アーキテクチャ

KeiHome は UI・パッケージ生成層とランタイム制御層（`system_server` リース調停 ＋ 各宿主の検証済みフック）を明確に分離して動作します：

```mermaid
flowchart LR
  UI["KeiHome アプリ\nJetpack Compose · MIUIX OS4"] -->|"設定同期 / CLI / SecretCode"| SS["system_server\nAPI 102 調停＆リース管理"]
  UI -->|"シングルパス MTZ 生成"| TM["テーマアプリ\ncom.android.thememanager"]
  SS -->|"45秒リース / 状態通知"| HOME["システムホーム com.miui.home\nARM64 libapp.so ネイティブフック"]
  SS -->|"通知アイコン / 起動画面 / ガラスバー"| SYSUI["システム UI\ncom.android.systemui"]
  SS -->|"他画面アイコン同期"| OTHER["設定 · 共有シート · セキュリティ"]
  SS -.->|"任意 · オンデマンド許可"| BILI["Bilibili\ntv.danmaku.bili"]
```

## 動作要件とスコープ一覧

| 項目 | 要件 |
| --- | --- |
| アーキテクチャ | `arm64-v8a` |
| OS | Android **API 37+**（Xiaomi HyperOS。各機能の対応状況はシステムホーム・テーマ・SystemUI のバージョンに依存します） |
| フレームワーク | モダン **Xposed API 102** 対応の LSPosed |

<details>
<summary><b>宣言済みモジュールスコープ（必須コア 7 件 + 任意オンデマンド 1 件）</b></summary>

`META-INF/xposed/scope.list` に静的スコープを宣言しており、初回ガイドから簡単に許可できます（詳細は [static-scope.md](static-scope.md) を参照）：

| パッケージ名 | 画面上の表示名 | 用途 |
| --- | --- | --- |
| `system` | システムフレームワーク | システム外観同期と最近使ったアプリアイコンスナップショット |
| `com.miui.home` | システムホーム | リアルタイムホームアイコン減光、Dock ガラス・レイアウト、Monet 選択、壁紙サービス自動再接続 |
| `com.android.thememanager` | テーマ | 生成・取り込み済みアイコンパックおよび固定昼夜アーカイブの適用 |
| `com.android.systemui` | システム UI | 通知アイコン同期、起動画面夜間対応、ソフトライトクリスタルガラスジェスチャーバー |
| `com.android.intentresolver` | システム共有 | 対応プロファイルにおける共有シートアイコン同期 |
| `com.miui.securitycenter` | セキュリティ・サイドバー | 対応するセキュリティ・サイドバー上のアプリアイコン適応 |
| `com.android.settings` | 設定 | アプリ情報・アプリ管理一覧でのアイコン適応 |
| `tv.danmaku.bili` | Bilibili（任意） | 「Bilibili 専用適応」オン時のみオンデマンド申請し、オフ時は自動解除 |

</details>

## インストール・有効化・アップデート

1. [GitHub Releases](https://github.com/hosizoraru/KeiHome/releases/latest) から最新の署名済み APK をダウンロードしてインストールします。
2. **LSPosed マネージャー**で KeiHome を有効化し、アプリ内のセットアップガイドに沿って必要なスコープを許可します。
3. **初回有効化時**は端末を再起動し、ロック解除後に一度ホーム画面へ戻ってから、KeiHome の「状態」画面で各コンポーネントが稼働していることを確認します。
4. 「アイコンパック」から好みのスタイルをプレビュー・生成／更新し、システムテーマから適用します。割り当てや元アイコン保持を変更した場合は、案内バナーに沿ってパックを更新・再適用してください。

> [!TIP]
> - **上書きアップデート**：KeiHome は **Xposed API 102 自動ホットリロード** に対応しています。リリースノートでシステムホーム用ネイティブライブラリ（`.so`）の変更がないと案内されている場合は、再起動なしで自動更新されます。`.so` 更新を含む場合でも、端末全体の再起動は原則不要で、「システムホーム（`com.miui.home`）」を一度終了して開き直すだけで新版 `.so` が読み込まれます。
> - **ガイドの再表示**：セットアップガイドは「設定 → 更新履歴」からいつでも開き直せます。

## よくある質問

<details>
<summary><b>1. 「ホーム画面リアルタイム減光」と「アイコンパック内の夜間減光」の違いは？</b></summary>

- **ホーム画面リアルタイム減光**（`ホーム → ダークモード設定 → ホームアイコンとバッジ`）：アイコンパックを一切変更せず、**ダークモード中のシステムホーム内**（通常アイコン・Dock・フォルダ・大型・動的アイコン）のみ即座に輝度を下げ、`50%〜95%` スライダーがリアルタイムに反映されます。
- **パック内の夜間減光**（`アイコンパック → 各スタイル設定`）：パック生成時にダークモード用 `214/255` 輝度を静的に焼き込み、通知・設定・共有シートなどシステム全体へ適用されます（「ダークアイコン未対応アプリのみ」も選択可）。両方の説明シートからワンタップで相互移動できます。

</details>

<details>
<summary><b>2. 上書きアップデート後に端末の再起動は必要ですか？</b></summary>

通常のアップデートでは**再起動不要**で、Java フックは API 102 により自動でホットリロードされます。`com.miui.home` が読み込むネイティブ `.so` が更新されたバージョンに限り、アプリ情報から「システムホーム」を一度再起動するだけで有効になります。

</details>

<details>
<summary><b>3. 通知や設定画面の一部のアイコンが変更されないのはなぜですか？</b></summary>

クロスサーフェスフックはホストアプリの署名・プロファイル・リソース契約を厳密に検証した上で動作します。未対応バージョン、曖昧なエントリ、保護された動的アイコン、「元アイコンを保持」へ登録したアプリは安定性のため純正表示へフォールバックします。

</details>

<details>
<summary><b>4. なぜ `tv.danmaku.bili` は初回ガイドでまとめて要求されないのですか？</b></summary>

`tv.danmaku.bili` は「イマーシブジェスチャーバー → Bilibili 専用適応」専用の**任意オンデマンドスコープ**です。機能をオンにして許可した場合のみ申請され、オフにすると `removeScope` で自動解除されるため、バックグラウンド凍結中のプロセスが今後のモジュール更新通知を妨げません。

</details>

<details>
<summary><b>5. KeiHome 更新後、ColorOS パックに「更新」案内が出る理由は？</b></summary>

生成マニフェストや描画契約に重要な修正（例：角丸／スーパー楕円プレートの二重枠縮小を防ぐ Schema 27）が入った場合、既存パックに更新バナーが表示されます。一度更新して再適用すれば設定や割り当てを維持したまま修正が反映されます。

</details>

## ローカルビルドとドキュメント

**JDK 25**（`:build-logic` は **JDK 17** ツールチェーン）・**Python 3**・**Gradle 9.9.3** および Android NDK / CMake を使用します。`ANDROID_HOME` または `local.properties` の `sdk.dir` に以下のパッケージを含む Android SDK を指定し、MIUIX スナップショット取得用に GitHub Packages の認証情報（`gpr.user` / `gpr.key` または `GITHUB_ACTOR` / `GITHUB_TOKEN`、要 `read:packages`）を設定してください。オプションの `.artifacts/` ColorOS パックが無いクリーンなチェックアウトでもそのままビルド可能です（詳細は [アプリのビルド手順](../app/README.md)）。

```sh
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;38.0.0-rc1" \
  "ndk;30.0.16248370" "cmake;4.1.2"
```

リポジトリルートからの主なコマンド：

```sh
./gradlew :build-logic:check :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
python3 scripts/checks.py i18n --run            # en / zh-CN / ja リソース・フォーマット検証
python3 scripts/checks.py scripts-stdlib --run  # 標準ライブラリのみの検証・キュレーションテスト
```

| 項目 | ドキュメント |
| --- | --- |
| 構成とビルド | [プロジェクト構成](project-structure.md) · [アプリモジュール](../app/README.md) · [ビルドロジック](../build-logic/README.md) |
| バージョン管理・CI | [バージョンと署名規約](versioning.md) · [GitHub Actions CI](ci.md) |
| テスト・スクリプト | [テストガイド](testing.md) · [ローカルスクリプト](../scripts/README.md) |
| 描画仕様・ギャラリー | [追加アイコンギャラリー (5 スタイル)](extra-icons/README.ja.md) · [アイコン描画仕様](icon-rendering-contracts.md) · [MIUIX OS4 / Glass](miuix/README.md) · [静的スコープ仕様](static-scope.md) |
| コントリビューション | [貢献ガイド](../CONTRIBUTING.md) · [翻訳ガイド](localization.md) |

## 問題報告

[Issues](https://github.com/hosizoraru/KeiHome/issues) を作成する際は、迅速な調査のため以下を添えてください：

- **環境情報**：KeiHome の完全なバージョン、HyperOS およびシステムホームのバージョン（「状態」画面で確認可能）
- **再現情報**：再現手順とスクリーンショット／画面録画
- **ログ**：ホーム・アイコン・SystemUI 関連の不具合は **LSPosed ログ**、KeiHome アプリ画面の不具合は **アプリログ** を添付してください

## 謝辞とライセンス

- 本プロジェクトのソースコードは [Apache License 2.0](../LICENSE) のもとで公開されています。サードパーティライブラリ・アイコン・素材のライセンスについては [NOTICE](../NOTICE) と [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) をご覧ください。
- [MIUIX](https://github.com/compose-miuix-ui/miuix)、[Perfect Icons 補完プロジェクト](https://github.com/pzcn/Perfect-Icons-Completion-Project)、[libxposed](https://github.com/libxposed) をはじめとする各上流プロジェクトに感謝します。
- 継続的な機能・修正を貢献くださった [@jizizr](https://github.com/jizizr) に深く感謝します（[PR #1](https://github.com/hosizoraru/KeiHome/pull/1) 固定昼夜アイコン切替＆ホーム一括更新、[PR #2](https://github.com/hosizoraru/KeiHome/pull/2) 固定切替後の通知アイコン同期、[PR #3](https://github.com/hosizoraru/KeiHome/pull/3) 自動ダークモード切替時の通知アイコン修正）。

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
