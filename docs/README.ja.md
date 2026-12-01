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

</div>

---

KeiHome は **Kotlin + Jetpack Compose + MIUIX (OS4 Glass)** と **libxposed API 102 + ARM64 ネイティブフック** を基盤に構築されたカスタマイズツールです。アイコンパックの生成・マッピング、システム全体の Monet 動的配色、リアルタイムのホーム画面ダークモード減光、Dock・ジェスチャーバーの光学調整を HyperOS 4 ガラスデザインの一つのアプリへ統合しています。

## 主な機能

### アイコンパック生成・補完・詳細マッピング

- **多彩なアイコンソースに対応**：端末内蔵の HyperOS 標準スタイル（デフォルト／クラシック／無界をシステムアーカイブから直接読み込み）、ColorOS スタイル（**クラシック・デイライト・ナイトシャドウ・マテリアル・ペブル**および **ART+** 収録・幾何学的プレート検出による二重枠縮小防止）、GitHub Git 直接同期による [Perfect Icons 補完プロジェクト](https://github.com/pzcn/Perfect-Icons-Completion-Project)、**Apple アイコンパック**（ライト／ダーク／iOS 26 Mono リキッドガラス＆モノクローム）、さらにローカルの **APK / MTZ / ZIP** パック取り込みに対応。[アイコンのカスタマイズ](icon-customization.md) · [Perfect Icons の連携](perfect-icons.md)
- **KeiHome 追加アイコンと 5 種の ColorOS ART+ スタイル**：クラシック・デイライト・ナイトシャドウ・マテリアル・ペブルの **5 スタイル × 24 枚の再描画ダークアイコン**（元アイコン自動合成も維持）を搭載。「すべて／有効／無効」の固定タブ、導入・上書きフィルター、多機能ソート、一括操作メニュー、未導入アプリのプレビューに対応しています。
- **アプリ別詳細コントロールと高密度「アプリ」一覧**：ライト／ダーク／Monet ライト／Monet ダークの 4 形態比較プレビュー、アプリ単位の**元アイコン保持**、カスタム割り当て（静止画レイヤー背景／前景対応）、サードパーティ別パッケージ保護、固定昼夜アイコン切替、パック別の独立した**ダークモード時アイコン減光**（ダークアイコン未対応アプリのみ／すべて）を提供します。

### Monet 動的配色と全画面同期

- **壁紙・カスタムカラーパレット**：ホーム壁紙からの自動抽出やカスタム配色（Pixel / AOSP スタイル）を選び、ライト・ダーク 4 色プレビューを確認しながらアイコンとシステム画面へ適用できます。[Monet の詳細](monet-customization.md)
- **複数スコープ間の完全同期**：システムホーム、ステータスバー、通知センター、最近使ったアプリ、サイドバー、設定、システム共有シートのライト／ダーク切替と Monet 配色を同期し、スケジュール切替時の表示ズレを防ぎます。

### ホーム画面・ダークモード・ジェスチャーバー

- **ダークモード時のリアルタイムホームアイコン減光（パック再生成不要）**：**「ホーム → ダークモード設定」** のスイッチと **50%〜95% 明るさスライダー** により、ダークモード有効中のシステムホーム内（通常アイコン・Dock・閉じたフォルダ・大型アイコン・動的アイコン）の輝度だけをリアルタイムで下げます。ライトモードでは自動で元に戻り、アイコンパックや他画面には影響しません。
- **起動画面の夜間対応（5 種類の OLED ダークスタイル）**：強め（`#000000`）、ディープチャコール OLED（`#121212`）、標準（`#181818`）、ソフト（`#303030`）、ウォームダーク（`#1C1814`）をプレビュー付きで切り替えられます。
- **HyperOS 4 バイオニクス調ガラスジェスチャーバーとホーム拡張**：ホーム画面専用ジェスチャーバー非表示、Dock の材質・角丸・配置調整、壁紙調光（ロック画面編集時の透け修正済み）、壁紙アプリ更新後のステータスバー色反転自動復旧、必要時のみ有効化できる Bilibili 下部バー同期を備えています。[ホーム画面の設定](desktop-navigation.md) · [ジェスチャーバー連携](gesture-navigation-backdrop.md)

### MIUIX OS4 Glass UI と API 102 ランタイム

- **MIUIX OS4 Glass＆レスポンシブ設計**：連続滑らか角丸、段階的ブラー付きトップバー、説明シート内の設定直行ジャンプカード、スマートフォン／タブレットの適応レイアウト、ライト／ダーク双方のコントラスト校正を採用しています。[MIUIX OS4 / Glass](miuix/README.md)
- **モダン Xposed 基盤**：`libxposed` API 102 と `autoHotReload` に対応し、Java 側変更はホットリロードで即時反映。バックグラウンド常駐なしでの LSPosed コールド起動・ログ画面直行にも対応しています。

---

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

---

## インストール・有効化・アップデート

1. [GitHub Releases](https://github.com/hosizoraru/KeiHome/releases/latest) から最新の署名済み APK をダウンロードしてインストールします。
2. **LSPosed マネージャー**で KeiHome を有効化し、アプリ内のセットアップガイドに沿って必要なスコープを許可します。
3. **初回有効化時**は端末を再起動し、ロック解除後に一度ホーム画面へ戻ってから、KeiHome の「状態」画面で各コンポーネントが稼働していることを確認します。
4. 「アイコンパック」から好みのスタイルをプレビュー・生成／更新し、システムテーマから適用します。割り当てや元アイコン保持を変更した場合は、案内バナーに沿ってパックを更新・再適用してください。

> [!TIP]
> - **上書きアップデート**：KeiHome は **Xposed API 102 自動ホットリロード** に対応しています。リリースノートでシステムホーム用ネイティブライブラリ（`.so`）の変更がないと案内されている場合は、再起動なしで自動更新されます。`.so` 更新を含む場合でも、端末全体の再起動は原則不要で、「システムホーム（`com.miui.home`）」を一度終了して開き直すだけで新版 `.so` が読み込まれます。
> - **ガイドの再表示**：セットアップガイドは「設定 → 更新履歴」からいつでも開き直せます。

---

## ローカルビルドとドキュメント

**JDK 21**・**Python 3**・**Gradle 9.9.3** および Android NDK / CMake を使用します。`ANDROID_HOME` または `local.properties` の `sdk.dir` に以下のパッケージを含む Android SDK を指定してください（詳細は [アプリのビルド手順](../app/README.md)）：

```sh
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0" \
  "ndk;30.0.16248370" "cmake;4.1.2"
```

リポジトリルートからの主なコマンド：

```sh
./gradlew :app:assembleDebug          # app/build/outputs/apk/debug/app-debug.apk を生成
./gradlew :app:testDebugUnitTest      # JVM ユニットテストを実行
python3 scripts/checks.py i18n --run  # en / zh-CN / ja リソース・フォーマット検証
```

| 項目 | ドキュメント |
| --- | --- |
| 構成とビルド | [プロジェクト構成](project-structure.md) · [アプリモジュール](../app/README.md) · [ビルドロジック](../build-logic/README.md) |
| バージョン管理・CI | [バージョンと署名規約](versioning.md) · [GitHub Actions CI](ci.md) |
| テスト・スクリプト | [テストガイド](testing.md) · [ローカルスクリプト](../scripts/README.md) |
| 描画仕様・UI | [アイコン描画仕様](icon-rendering-contracts.md) · [MIUIX OS4 / Glass](miuix/README.md) · [静的スコープ仕様](static-scope.md) |
| コントリビューション | [貢献ガイド](../CONTRIBUTING.md) · [翻訳ガイド](localization.md) |

---

## 問題報告

[Issues](https://github.com/hosizoraru/KeiHome/issues) を作成する際は、迅速な調査のため以下を添えてください：

- **環境情報**：KeiHome の完全なバージョン、HyperOS およびシステムホームのバージョン（「状態」画面で確認可能）
- **再現情報**：再現手順とスクリーンショット／画面録画
- **ログ**：ホーム・アイコン・SystemUI 関連の不具合は **LSPosed ログ**、KeiHome アプリ画面の不具合は **アプリログ** を添付してください

---

## 謝辞とライセンス

- 本プロジェクトのソースコードは [Apache License 2.0](../LICENSE) のもとで公開されています。サードパーティライブラリ・アイコン・素材のライセンスについては [NOTICE](../NOTICE) と [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md) をご覧ください。
- [MIUIX](https://github.com/compose-miuix-ui/miuix)、[Perfect Icons 補完プロジェクト](https://github.com/pzcn/Perfect-Icons-Completion-Project)、[libxposed](https://github.com/libxposed) をはじめとする各上流プロジェクトに感謝します。
- 継続的な機能・修正を貢献くださった [@jizizr](https://github.com/jizizr) に深く感謝します（[PR #1](https://github.com/hosizoraru/KeiHome/pull/1) 固定昼夜アイコン切替＆ホーム一括更新、[PR #2](https://github.com/hosizoraru/KeiHome/pull/2) 固定切替後の通知アイコン同期、[PR #3](https://github.com/hosizoraru/KeiHome/pull/3) 自動ダークモード切替時の通知アイコン修正）。
