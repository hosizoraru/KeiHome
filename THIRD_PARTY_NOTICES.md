# Third-party notices

## KeiHome project license

Copyright 2026 KeiHome contributors.

KeiHome original code is licensed under the Apache License, Version 2.0.
The complete, unmodified license text is in the repository's `LICENSE` and
the app's `licenses/KeiHome-Apache-2.0.txt`. Project attribution and the
third-party boundary are recorded in `NOTICE`.

This declaration applies to KeiHome original code. Third-party code,
dependencies, icons, artwork, and other resources retain their respective
licenses, copyright notices, and source obligations. In particular, the
GPL and LGPL components listed below are not relicensed under Apache 2.0.

The KeiHome source is available in the [project repository](https://github.com/hosizoraru/KeiHome).
Third-party source offers and rebuilding information remain applicable as
described in the component sections below.

## Eclipse JGit core

Perfect Icons uses the official Eclipse JGit core artifact
`org.eclipse.jgit:org.eclipse.jgit:8.0.0.202612020050-r` for anonymous Git
transport, object validation, and bare pack storage. Its official parent POM
targets Java 25 and declares BSD-3-Clause (Eclipse Distribution License 1.0).
No JGit SSH or external Git executable is used.

- Project: https://eclipse.dev/jgit/
- Artifact POM: https://repo.maven.apache.org/maven2/org/eclipse/jgit/org.eclipse.jgit/8.0.0.202612020050-r/org.eclipse.jgit-8.0.0.202612020050-r.pom
- Parent POM: https://repo.maven.apache.org/maven2/org/eclipse/jgit/org.eclipse.jgit-parent/8.0.0.202612020050-r/org.eclipse.jgit-parent-8.0.0.202612020050-r.pom
- License and bundled SHA-1 UbcCheck MIT notice, reproduced from the official
  core JAR's `about.html`: `licenses/JGit-EDL-1.0.txt`.

The core artifact also brings these runtime dependencies:

- JavaEWAH 1.2.3, Apache-2.0. Copyright 2009-2016 Daniel Lemire, Cliff Moon,
  David McIntosh, Robert Becho, Google Inc., Veronika Zenz, Owen Kaser,
  Gregory Ssi-Yan-Kai, and Rory Graves. See `licenses/Apache-2.0.txt`.
- SLF4J API 2.0.20, MIT. See `licenses/SLF4J-MIT.txt`.
- Apache Commons Codec 1.23.0, Apache-2.0. See `licenses/Apache-2.0.txt`
  and the upstream notice in `licenses/Commons-Codec-NOTICE.txt`.

## CommonMark

`org.commonmark:commonmark` parses bundled release-note Markdown. Rendering uses
MIUIX typography and native Compose text without a WebView or remote assets.
CommonMark Java is BSD 2-Clause licensed:
<https://github.com/commonmark/commonmark-java>.
The complete copyright notice, terms and disclaimer are bundled as
`assets/licenses/CommonMark-BSD-2-Clause.txt`.

## Lucide Icons for Android

`com.composables:icons-lucide-android` 2.2.1 supplies a small set of semantic
vector drawables where MIUIX has no suitable glyph, including file export,
archive generation and external navigation. Suitable MIUIX OS4 icons remain
the first choice. Android resource shrinking removes unused Lucide drawables.

The Composable Horizons Android packaging is MIT licensed:
<https://github.com/composablehorizons/compose-icons>.
Lucide artwork uses ISC, with MIT notices for icons derived from Feather: <https://lucide.dev/license>.
The corresponding notices are bundled in `assets/licenses/ComposeIcons-MIT.txt`
and `assets/licenses/Lucide-ISC.txt`.

## Perfect Icons resources and historical research

Perfect Icons source resources are acquired on demand from
<https://github.com/pzcn/Perfect-Icons-Completion-Project>. The individual graphics
and source resources retain their authors' rights; this is not an executable
dependency or an inferred blanket asset license.

PerfectIconsPacker (<https://github.com/YifePlayte/PerfectIconsPacker>, GPL-3.0)
was an earlier format research reference. It is retained as historical research
in the app's acknowledgements, not as a bundled, build or runtime dependency.
Current native configuration output is independently specified from retained
native/source data. See `docs/perfect-icons-provenance.md` for the implementation
boundary and the limits of that statement.

The in-App notices catalog groups the resolved dependency graph by project and
provides upstream links and offline license texts. Exact resolved coordinates
and versions for each build are generated into
`assets/third-party-dependencies.tsv` from that variant's runtime classpath;
they include transitive dependencies and platform metadata. Source references
and historical licenses are presented separately from current dependencies.

## MIUIX

KeiHome uses `miuix-icons-symbol`, `miuix-squircle`, `miuix-core`, `miuix-ui`,
`miuix-nav`, `miuix-glass`, `miuix-preference`, `miuix-blur` and `miuix-material`
under Apache 2.0. The current pinned snapshot is `0.9.5-07186eb1-SNAPSHOT`.
The full Apache 2.0 text is bundled as `assets/licenses/Apache-2.0.txt`.

Source: <https://github.com/compose-miuix-ui/miuix/tree/07186eb17090a5a4f8e49c4819cf0a4fd5039466>

## AndroidX, Compose, Kotlin and supporting libraries

The following resolved component families use Apache 2.0. Their exact module
coordinates and versions are included in the generated dependency inventory
and are shown in their in-App component details:

- AndroidX and the JetBrains AndroidX ports:
  <https://cs.android.com/androidx/platform/frameworks/support>
- Compose Multiplatform: <https://github.com/JetBrains/compose-multiplatform>
- Kotlin: <https://github.com/JetBrains/kotlin>
- Kotlinx coroutines, serialization and immutable collections:
  <https://github.com/Kotlin>
- libxposed framework service and interface:
  <https://github.com/libxposed/service>,
  <https://github.com/libxposed/interface>
- FlatBuffers: <https://github.com/google/flatbuffers>
- Guava ListenableFuture: <https://github.com/google/guava>
- JetBrains Annotations: <https://github.com/JetBrains/java-annotations>
- JSpecify: <https://github.com/jspecify/jspecify>
- Poko annotations: <https://github.com/drewhamilton/Poko>

The libxposed API itself is a compile-only framework contract rather than a
bundled implementation.

## Zipflinger 9.6.0-rc01 and Android Tools Annotations 32.6.0-rc01

KeiHome uses `com.android:zipflinger:9.6.0-rc01` for runtime ZIP archive access and
entry copying. Its runtime dependency is
`com.android.tools:annotations:32.6.0-rc01`. Both are Android Open Source Project
components licensed under the Apache License, Version 2.0.

Zipflinger source attribution: Copyright (C) 2019 The Android Open Source Project.
The Android Tools Annotations NOTICE records:
Copyright (c) 2005-2013, The Android Open Source Project.

The full Apache 2.0 license is bundled as `assets/licenses/Apache-2.0.txt`.
The complete, unmodified NOTICE from the Android Tools Annotations 32.6.0-rc01 JAR
is retained as `assets/licenses/AndroidTools-NOTICE.txt`. Android Tools
Annotations is attributed separately from JetBrains Annotations.

- Zipflinger source and README:
  <https://android.googlesource.com/platform/tools/base/+/mirror-goog-studio-main/zipflinger/README.md>
- Zipflinger publication and runtime dependency declaration:
  <https://dl.google.com/dl/android/maven2/com/android/zipflinger/9.6.0-rc01/zipflinger-9.6.0-rc01.pom>
- Android Tools Annotations source:
  <https://android.googlesource.com/platform/tools/base/+/mirror-goog-studio-main/annotations/>
- Android Tools Annotations publication:
  <https://dl.google.com/dl/android/maven2/com/android/tools/annotations/32.6.0-rc01/annotations-32.6.0-rc01.pom>

## libc++ build dependency

The resolved native build support includes `dev.rikka.ndk.thirdparty:cxx`.
Its upstream license is Apache 2.0 with LLVM exceptions and retained legacy
license terms, bundled as `assets/licenses/libcxx-LICENSE.txt`. The dependency
inventory records build components; it does not imply a separate libc++ shared
library is packaged in the APK.

Source: <https://github.com/RikkaW/libcxx-prefab>
License: <https://github.com/topjohnwu/libcxx/blob/master/LICENSE.TXT>

## Tencent MMKV 2.5.0

KeiHome uses Tencent MMKV for App-owned preferences. MMKV is distributed under
the BSD 3-Clause License. Its complete upstream license and third-party notices
are included in `app/src/main/assets/licenses/MMKV-BSD-3-Clause.txt`.

Copyright (C) 2018 THL A29 Limited, a Tencent company.
Source: <https://github.com/Tencent/MMKV/tree/v2.5.0>

## DexKit 2.3.1

KeiHome distributes the unmodified `org.luckypray:dexkit:2.3.1` Android
library for bounded runtime DEX contract discovery. DexKit's Java/Kotlin
portions are licensed under the Apache License 2.0. Its native `Core/`
implementation is licensed under the GNU Lesser General Public License 3.0
(LGPL-3.0).

- Exact corresponding source: <https://github.com/LuckyPray/DexKit/tree/2.3.1>
- DexKit license details: <https://github.com/LuckyPray/DexKit/blob/2.3.1/README.md#license>
- AAR SHA-256: `da4448017a2a66dd299da2a300db05987e253aa6e865ad7a7879a7a48906b373`
- Apache License 2.0: `app/src/main/assets/licenses/DexKit-Apache-2.0.txt`
- LGPL-3.0 for DexKit `Core/`: `app/src/main/assets/licenses/DexKit-LGPL-3.0.txt`
- GNU GPL 3.0 incorporated by the LGPL: `app/src/main/assets/licenses/GPL-3.0.txt`
- Source access and rebuilding: `app/src/main/assets/licenses/DexKit-SOURCE.txt`

Copyright (C) 2022 LuckyPray. KeiHome does not modify DexKit. Recipients may
modify DexKit and reverse-engineer KeiHome as needed to debug modifications
to DexKit; no KeiHome distribution term may restrict those rights.

KeiHome APK distributions must provide access to the corresponding DexKit
source and the exact KeiHome source revision, including build scripts,
dependency information, any local changes and any required installation
information for rebuilding with a compatible modified library. The source
access and rebuilding instructions are in `DexKit-SOURCE.txt`. An upstream
link alone does not identify the corresponding KeiHome source for an APK.

The APK packages `META-INF/DEXKIT-NOTICE` and all four files above under
`assets/licenses/`. No DexKit source archive is embedded in the APK; the
APK distribution must supply the matching source access.

## MaterialKolor color utilities

Wallpaper quantization, seed ranking and tonal schemes use MaterialKolor's
`material-color-utilities` 6.1.0, the same engine already used by MIUIX.
No Material UI components are included through this dependency.

Source: <https://github.com/jordond/MaterialKolor/tree/6.1.0>

MaterialKolor's generated color engine is derived from Google's Kotlin
Material Color Utilities under Apache 2.0. The MaterialKolor project itself
is MIT licensed, copyright (c) 2026 Jordon de Hoog. Both texts are included:
`assets/licenses/Apache-2.0.txt` and
`assets/licenses/MaterialKolor-MIT.txt`.

Engine source:
<https://github.com/material-foundation/material-color-utilities/tree/5b3618b16fdc3825e21d5679bafd144662088ea1>

## MIUIX liquid-glass navigation and blur samples

The following files are adapted from the compose-miuix-ui/miuix example app:

- `app/src/main/kotlin/os/kei/hyper/home/ui/components/MiuixSampleChrome.kt`
- `app/src/main/kotlin/os/kei/hyper/home/ui/components/about/*` (background shader and animation)

Source: <https://github.com/compose-miuix-ui/miuix>

Copyright 2025-2026, compose-miuix-ui contributors.
Licensed under the Apache License, Version 2.0. See `LICENSES/Apache-2.0.txt`.

The optional iOS-like navigation retains local liquid-glass navigation,
optics and drag helpers adapted through MIUIX from Kyant0/AndroidLiquidGlass:
<https://github.com/Kyant0/AndroidLiquidGlass>. The files under
`ui/components/liquid/` and `ui/components/animation/` retain their Apache-2.0
headers. Their shader, sensor and edge-light integration uses MIUIX's current
material APIs. The separate OS4 Glass option uses the published MIUIX component.

The OS4 adapters are authored for KeiHome against MIUIX's public Apache-2.0
APIs and current upstream source. MeiloX and InstallerX-Revived were inspected
for usage patterns; their implementation code is not copied, translated or
bundled by this migration. See `docs/miuix-os4-migration.md` for the source
boundary and reproducible migration notes.

## MiuiBackGestureHook research acknowledgement

Thanks to **wxxsfxyzm and MiuiBackGestureHook contributors** for the research
reference on the LSPosed native hook backend, madvise hook-page guard,
hook-page lifecycle, HYOS process activation, and ARM64 operand decoding /
mapped-image resolution approach used when developing KeiHome's native
infrastructure under `app/src/main/cpp/`.

Source: <https://github.com/wxxsfxyzm/MiuiBackGestureHook>

Dynamic resolver reference:
`miui-home-hyos-native/runtime_profile_resolver.cpp`. KeiHome's own Dart
icon paths use the bounded scan, unique structural candidate and
decoded-call-graph approach as a research reference. This acknowledgement
does not claim that upstream gesture implementation code is bundled; the
gesture-specific Rust targets are not used.

Licensed under the Apache License, Version 2.0. See
`LICENSES/Apache-2.0.txt` (bundled as `licenses/Apache-2.0.txt`).

## LSPlt

Earlier native payloads bundled LSPlt 2.1 with 16 KB ELF segment alignment.
The current payload uses the framework hook API and no longer ships that
binary or its public header. Its license is retained for provenance at
`app/src/main/assets/licenses/LSPlt-LGPL-3.0.txt`.

Source: <https://github.com/LSPosed/LSPlt>

Copyright LSPosed contributors. Licensed under the GNU Lesser General Public
License, version 3.0.

## MIUIX localized input slots

`LocalizedInputField.kt` adapts the default icon-slot layout of MIUIX
`InputField` (`SearchBar.kt`), keeping its icon geometry and animations while
hiding the decorative search icon from accessibility speech, localizing the
clear action and respecting the disabled state. MIUIX is Apache-2.0 licensed.

- Upstream source: <https://github.com/compose-miuix-ui/miuix>
- License: `licenses/Apache-2.0.txt` (also bundled with the app's dependency licenses).

No OEM implementation or artwork is included in the localization reference.
