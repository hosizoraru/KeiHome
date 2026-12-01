<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="branding/exports/keihome-dark.svg" />
  <source media="(prefers-color-scheme: light)" srcset="branding/exports/keihome-light.svg" />
  <img alt="KeiHome" src="branding/exports/keihome-light.svg" width="112" />
</picture>

# KeiHome

**Modern Launcher Icon & System Appearance Customization for Xiaomi HyperOS**

[![GitHub Release](https://img.shields.io/github/v/release/hosizoraru/KeiHome?style=flat-square&color=d4427a)](https://github.com/hosizoraru/KeiHome/releases/latest)
[![Main Build](https://img.shields.io/github/actions/workflow/status/hosizoraru/KeiHome/build.yml?branch=main&style=flat-square&label=CI)](https://github.com/hosizoraru/KeiHome/actions/workflows/build.yml)
[![Android API](https://img.shields.io/badge/Android-API%2037%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](versioning.md)
[![Xposed API](https://img.shields.io/badge/Xposed-API%20102-6C63FF?style=flat-square)](static-scope.md)
[![License](https://img.shields.io/github/license/hosizoraru/KeiHome?style=flat-square&color=blue)](../LICENSE)
[![Telegram](https://img.shields.io/badge/Telegram-Updates-26A5E4?style=flat-square&logo=telegram&logoColor=white)](https://t.me/VoyagerMIUIUpdate)

[简体中文](README.md) · **English** · [日本語](README.ja.md)

[Download Stable](https://github.com/hosizoraru/KeiHome/releases/latest) · [Release Notes](https://github.com/hosizoraru/KeiHome/releases) · [Telegram Updates](https://t.me/VoyagerMIUIUpdate) · [Report an Issue](https://github.com/hosizoraru/KeiHome/issues)

</div>

---

KeiHome is built with **Kotlin, Jetpack Compose, MIUIX (OS4 Glass)**, and **libxposed API 102 + ARM64 native hooks**, uniting icon pack generation and mapping, system-wide Monet dynamic theming, real-time launcher dark-mode dimming, Dock customization, and gesture bar aesthetics into a single HyperOS 4 glass control center.

## Key Features

### Icon Packs, Completion & Per-App Mapping

- **Rich icon sources**: Use built-in HyperOS themes (Default / Classic / Boundless read directly from system archives at runtime), ColorOS styles (**Classic, Daylight, Night Shadow, Material, Pebble** + **ART+** redraws with geometric pre-shaped plate detection to avoid double-framing), direct GitHub Git sync with the [Perfect Icons Completion Project](https://github.com/pzcn/Perfect-Icons-Completion-Project), **Apple icon packs** (Light, Dark, and iOS 26 Mono Liquid Glass & Monochrome), or local **APK / MTZ / ZIP** icon packs. [Icon customization](icon-customization.md) · [Perfect Icons integration](perfect-icons.md)
- **KeiHome Extra Icons & 5 ColorOS ART+ styles**: Includes **5 ColorOS ART+ completion styles × 24 redesigned dark icons** (Classic, Daylight, Night Shadow, Material, Pebble, plus Original icon synthesis), backed by OS4 All/Enabled/Disabled segmented tabs, install/override filters, multi-mode sorting, batch menus, and previews even for uninstalled apps.
- **High-density Apps browser & fine control**: Inspect 4-state live artwork (Light, Dark, Monet Light, Monet Dark), preserve original icons per app, customize mappings (including static foreground/background layers), shield third-party package aliases, swap static day/night packs, and toggle independent **dark-mode icon dimming** per pack with selectable scope (only apps without dark icons vs. all eligible icons).

### Monet Dynamic Color & Cross-Surface Sync

- **Wallpaper & custom palettes**: Sample from the home wallpaper or customize palettes (Pixel / AOSP style), preview light/dark swatches, and opt in cleanly across supported icons and system UI surfaces. [Monet documentation](monet-customization.md)
- **Symmetric multi-host synchronization**: Keeps System Launcher, Status bar, Notification center, Recents, Sidebar, Settings, and the HyperOS Share sheet synchronized across scheduled, sunrise/sunset, or manual day/night switches without stale snapshots.

### Launcher, Dark Mode & Gesture Bar

- **Real-time dark-mode desktop icon dimming (no pack rebuilds)**: A native toggle and **50%–95% brightness slider** under **Desktop → Dark mode settings** dims home grid icons, Dock, closed folder previews, big icons, and dynamic icons strictly inside System Launcher while dark mode is active—automatically restoring full brightness in Light mode without altering icon packs or other apps.
- **5 OLED splash dark styles**: Choose between Enhanced (`#000000`), Deep charcoal (`#121212`), Medium (`#181818`), Gentle (`#303030`), and Warm dark (`#1C1814`) with instant swatch previews.
- **HyperOS 4 Bionics glass gesture bar & launcher tools**: Hide the gesture handle exclusively on the Home screen, fine-tune Dock glass/corners/layout, dim wallpapers without lock-screen bleed-through, auto-recover status-bar contrast after wallpaper updates, and opt into Bilibili home-tab edge-to-edge sync. [Launcher settings](desktop-navigation.md) · [Gesture bar integration](gesture-navigation-backdrop.md)

### MIUIX OS4 Glass UI & Modern API 102 Runtime

- **MIUIX OS4 Glass & adaptive chrome**: Continuous smooth corners, progressive-blur headers, quick-jump cards inside explanation sheets, Phone/Pad responsive rails, and independently calibrated Light/Dark semantic contrast. [MIUIX OS4 / Glass](miuix/README.md)
- **API 102 hot-reload architecture**: Supports `autoHotReload` for instant Java updates and cold-start `SECRET_CODE` jumps straight to LSPosed Manager and Logs.

---

## Requirements & Scopes

| Item | Requirement |
| --- | --- |
| Architecture | `arm64-v8a` |
| OS | Android **API 37+** (Xiaomi HyperOS; specific features depend on System Launcher, Themes, and SystemUI versions) |
| Framework | LSPosed with modern **Xposed API 102** support |

<details>
<summary><b>Declared module scopes (7 core targets + 1 optional on-demand target)</b></summary>

KeiHome declares static scopes in `META-INF/xposed/scope.list` and guides authorization in app (see [static-scope.md](static-scope.md)):

| Package | UI Name | Purpose |
| --- | --- | --- |
| `system` | System framework | System appearance synchronization and recent-task app-icon snapshots |
| `com.miui.home` | Launcher | Live dark-mode desktop icon dimming, Dock glass/layout, Monet selection, and wallpaper-service reconnect self-healing |
| `com.android.thememanager` | Themes | Staging and auto-applying generated or imported icon packs |
| `com.android.systemui` | System UI | Notification icon sync, launch splash dark adaptation, and soft-light crystal glass gesture handle |
| `com.android.intentresolver` | System share | Share-sheet app icons on supported OEM profiles |
| `com.miui.securitycenter` | Security · Sidebar | Supported Security and Sidebar app-icon surfaces |
| `com.android.settings` | Settings | App details and app management icon loading |
| `tv.danmaku.bili` | Bilibili (optional) | Requested on demand only when enabling Bilibili home-tab sync, and automatically removed when turned off |

</details>

---

## Install, Activate & Upgrade

1. Download and install the latest signed APK from [GitHub Releases](https://github.com/hosizoraru/KeiHome/releases/latest).
2. Enable KeiHome in **LSPosed Manager**, open KeiHome, and follow the onboarding wizard to grant the required scopes.
3. **On first activation**, perform a full device reboot, unlock to the Home screen, and verify runtime status on KeiHome’s **Status** page.
4. Preview, generate or update your preferred icon pack under **Icon Packs**, and apply it in Themes. Whenever you adjust mappings or preserved icons, update and reapply the pack when prompted.

> [!TIP]
> - **Upgrading an existing install**: KeiHome uses **Xposed API 102 automatic hot reload**. When release notes state that no native launcher library (`.so`) changed, all scopes update in place without restarting anything. When a release updates `.so`, simply force-stop and reopen **System Launcher (`com.miui.home`)** once to load the updated native payload—a full phone reboot is rarely needed.
> - **Setup wizard**: You can reopen the onboarding guide anytime from **Settings → Release notes**.

---

## Local Build & Documentation

KeiHome builds Kotlin + Jetpack Compose + C++/ARM64 assembly using **JDK 21**, **Python 3**, and **Gradle 9.9.3**. Set `ANDROID_HOME` or `sdk.dir` in `local.properties` with the SDK packages below (see the [app build guide](../app/README.md)):

```sh
sdkmanager "platform-tools" "platforms;android-37.2" "build-tools;37.0.0" \
  "ndk;30.0.16248370" "cmake;4.1.2"
```

Common commands from the repository root:

```sh
./gradlew :app:assembleDebug          # Build app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest      # Run JVM unit tests
python3 scripts/checks.py i18n --run  # Audit en / zh-CN / ja localization resources
```

| Topic | Documentation |
| --- | --- |
| Project layout & build | [Project structure](project-structure.md) · [App module](../app/README.md) · [Build logic](../build-logic/README.md) |
| Versioning & CI | [Versioning & release signing](versioning.md) · [GitHub Actions CI](ci.md) |
| Testing & tooling | [Testing guide](testing.md) · [Local scripts](../scripts/README.md) |
| Rendering & UI standards | [Icon rendering contracts](icon-rendering-contracts.md) · [MIUIX OS4 / Glass](miuix/README.md) · [Static scopes](static-scope.md) |
| Contributing & i18n | [Contributing guide](../CONTRIBUTING.md) · [Localization guide](localization.md) |

---

## Reporting Issues

When opening an [Issue](https://github.com/hosizoraru/KeiHome/issues), please include:

- **Environment**: Full KeiHome version, HyperOS build, and System Launcher build (visible on KeiHome’s **Status** page)
- **Reproduction**: Clear steps to reproduce along with screenshots or screen recordings
- **Logs**: Attach **LSPosed logs** for launcher, icon-pack, or SystemUI issues, and **app logs** for issues within KeiHome’s own UI

---

## Acknowledgements & License

- KeiHome source code is licensed under the [Apache License 2.0](../LICENSE). Third-party libraries, icons, and artwork retain their respective licenses; see [NOTICE](../NOTICE) and [THIRD_PARTY_NOTICES.md](../THIRD_PARTY_NOTICES.md).
- Thanks to [MIUIX](https://github.com/compose-miuix-ui/miuix), the [Perfect Icons Completion Project](https://github.com/pzcn/Perfect-Icons-Completion-Project), [libxposed](https://github.com/libxposed), and upstream contributors.
- Special thanks to [@jizizr](https://github.com/jizizr) for ongoing contributions ([PR #1](https://github.com/hosizoraru/KeiHome/pull/1) static day/night icon swap & batched launcher refresh, [PR #2](https://github.com/hosizoraru/KeiHome/pull/2) notification icon sync after static swap, [PR #3](https://github.com/hosizoraru/KeiHome/pull/3) automatic scheduled dark-mode notification icon refresh).
