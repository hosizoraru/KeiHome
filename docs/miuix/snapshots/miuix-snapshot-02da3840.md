# MIUIX 02da3840 snapshot

KeiHome now uses `0.9.5-02da3840-SNAPSHOT`, published from
`02da384033196e9e26cf1e2c663634e848383c5a` (upgraded from
`66f39e7e89a460d0df4d4b0ffd75c1c7d97c7a5c`). Gradle resolved
`releaseRuntimeClasspath` cleanly to `0.9.5-02da3840-SNAPSHOT:20261203.020635-1`
across all 9 Android MIUIX modules (`miuix-blur`, `miuix-core`, `miuix-glass`,
`miuix-icons-symbol`, `miuix-material`, `miuix-nav`, `miuix-preference`,
`miuix-squircle`, `miuix-ui`) with zero `FAILED` nodes.
[Publish run][publish] · [Comparison][comparison]

| Upstream change | KeiHome integration |
| --- | --- |
| `02da3840` removes repeated words from two `miuix-icons-symbol` variable symbols (`MiuixIcons.Symbol.KeyboardMouseKeyboardMouseSharing` → `KeyboardMouseSharing`, `SusceptibleVerySusceptibleToCold` → `VerySusceptibleToCold`). | Verified zero usages of the old symbol names across `app/src/` and `build-logic/`; consumed automatically via `miuix-icons-symbol-android`. |
| `61fbdd2e` bumps `nucleus` to `3.0.1` in upstream `gradle/libs.versions.toml` (#510). | Upstream Desktop/example packaging only; zero impact on KeiHome Android modules (`publish_snapshot` verified green at `02da3840`). |
| Post-snapshot commits on upstream `main` (`a1add928` documenting Kotlin Archive multiplatform coordinates, `4818e257` working around Skiko tail calls on Safari 27.2 in Web example) are outside `publish.yml`'s library path filter (`miuix-*/src/*Main/**`, `miuix-*/build.gradle.kts`). | No Android library changes after `02da3840`. KeiHome remains on explicit Android module coordinates (`miuix-*-android`), which are unaffected by `.kar.xz` native/web packaging changes. |

## Companion dependency audit & alignment

- `org.jetbrains.kotlinx:kotlinx-coroutines-core` & `org.jetbrains.kotlinx:kotlinx-coroutines-android`:
  `1.9.0` → `1.11.0` via `runtime-alignment` constraints in [the version catalog](../../../gradle/libs.versions.toml),
  matching test `coroutines = "1.11.0"`. Audited `app/src/main/` and confirmed zero deprecated
  `CoroutineDispatcher` context-key usages (`1.11.0`).
- **Already at latest stable / RC**: Gradle `9.9.3`, Foojay toolchain resolver `1.0.0`,
  AGP & `zipflinger` `9.5.3`, Kotlin `2.5.0`, Jetpack Compose BOM `2026.12.00` (`1.13.1`),
  AndroidX Core `1.20.0-rc01`, Lifecycle `2.11.1`, Activity `1.13.0`, NavigationEvent `1.2.0`,
  SavedState `1.5.0`, Window `1.5.1`, ProfileInstaller `1.4.1`, Startup `1.2.0`, CommonMark `0.33.0`,
  DexKit `2.3.1`, MMKV `2.4.3`, MaterialKolor `6.1.0`, Lucide Icons `2.2.1`, `libxposed` `102.0.0`,
  `org.json` `20260814`.
- **Intentionally held**:
  - `org.eclipse.jgit:org.eclipse.jgit` stays at `7.8.1.202611041320-r`: upstream tag
    `v8.0.0.202612020050-r` raises its JDK baseline to Java 25 (`<java.version>25</java.version>`)
    and is not published on Maven Central.
  - JGit's declared runtime transitives (`org.slf4j:slf4j-api:2.0.18`, `commons-codec:commons-codec:1.22.1`)
    remain at JGit `7.8.1`'s declared versions (`repo.maven.apache.org` also returned HTTP `403 Forbidden`
    for uncached `2.0.20` / `1.23.0`).
  - `com.google.flatbuffers:flatbuffers-java` (`23.5.26`) remains pinned by DexKit `2.3.1`.
  - `org.jetbrains.androidx.savedstate` (`1.3.6`) remains as requested transitively by
    JetBrains KMP `lifecycle-viewmodel-savedstate:2.11.0`, while `androidx.savedstate`
    itself stays aligned at `1.5.0`.

## Verification

- `./gradlew :app:dependencyInsight --configuration releaseRuntimeClasspath --dependency top.yukonga.miuix.kmp`:
  resolved all 9 Android MIUIX modules cleanly to `0.9.5-02da3840-SNAPSHOT:20261203.020635-1` with zero `FAILED` nodes.
- `./gradlew :app:dependencyInsight --configuration releaseRuntimeClasspath --dependency kotlinx-coroutines`:
  resolved `kotlinx-coroutines-core`, `kotlinx-coroutines-android`, and `kotlinx-coroutines-bom` cleanly to `1.11.0`.
- `./gradlew :app:compileDebugKotlin :app:compileReleaseKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`:
  passed with zero new MIUIX or coroutines deprecation warnings.
- `./gradlew :app:testDebugUnitTest :app:lintDebug :app:mergeReleaseAssets`:
  passed all JVM unit tests (including `ThirdPartyCategoryTest`) and lint checks, and regenerated
  `third-party-dependencies.tsv` showing `top.yukonga.miuix.kmp` at `0.9.5-02da3840-SNAPSHOT` and
  `org.jetbrains.kotlinx:kotlinx-coroutines-*` at `1.11.0` (both matching existing `ThirdPartyCatalog` group prefixes).
- `python3 scripts/checks.py i18n --run && python3 scripts/checks.py release-notes --run && python3 scripts/checks.py notice-categories --run`:
  all passed (`git diff --check` clean).
- `ThirdPartyCatalogDeviceTest` instrumentation, physical device UI visual checks, and Release APK installation were not run as part of this dependency-only update.

[comparison]: https://github.com/compose-miuix-ui/miuix/compare/66f39e7e89a460d0df4d4b0ffd75c1c7d97c7a5c...02da384033196e9e26cf1e2c663634e848383c5a
[publish]: https://github.com/compose-miuix-ui/miuix/actions/runs/47016464033
