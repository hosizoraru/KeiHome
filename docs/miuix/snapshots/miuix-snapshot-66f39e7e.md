# MIUIX 66f39e7e snapshot

KeiHome now uses `0.9.5-66f39e7e-SNAPSHOT`, published from
`66f39e7e89a460d0df4d4b0ffd75c1c7d97c7a5c` (upgraded from
`a0d90ac887134dbebd6d0e17eed03a3d7c53de5a`). Gradle resolved
`releaseRuntimeClasspath` cleanly to `0.9.5-66f39e7e-SNAPSHOT:20261202.165113-1`
across all 9 Android MIUIX modules (`miuix-blur`, `miuix-core`, `miuix-glass`,
`miuix-icons-symbol`, `miuix-material`, `miuix-nav`, `miuix-preference`,
`miuix-squircle`, `miuix-ui`) with zero `FAILED` nodes.
[Publish run][publish] · [Comparison][comparison]

| Upstream change | KeiHome integration |
| --- | --- |
| `0a4929ff`, `b79f4457` share integer `backdropTextureSize` between layer recording and blur sampling clamps, fix stale `maxPad*` padding resets on `layerBlock != null` / missing coordinates, expose `@InternalGraphicsResourceApi` `BackdropEffectScope.backdropTextureOrigin` and `backdropInputTextureSize`, and align `GlassUniforms` with asymmetrically clipped backdrop textures. | Adopted automatically by MIUIX blur and Glass surfaces (`KeiHomeTopAppBar`, `KeiHomeBackdropPipeline`, `GlassBottomSheet`, `GlassIconButton`). Adapted KeiHome's custom AGSL refraction lens (`app/src/main/kotlin/os/kei/hyper/home/ui/components/liquid/Lens.kt`) to guard zero-size draws, compute `offset` from `backdropTextureOrigin` instead of symmetric unclipped `padding / downscaleFactor`, and clamp passthrough, refracted, and all 7 chromatic-dispersion `content.eval(...)` taps to `[0.5, max(textureSize - 0.5, 0.5)]`. Pre-raised `padding = maxOf(padding, 24.dp.toPx())` before `blur()` on `LiquidGlassNavigationBar`'s hidden `tabsBackdrop` pass (`layerBlock == null`) so `blur()` converges on the first pass instead of triggering `BackdropEffectScopeImpl` re-execution. Verified `GestureGlassPreview.kt` already pre-raises `padding` (`10.dp >= 9.dp`) before `blur()`. |
| `66f39e7e` centralizes `MiuixTheme`'s light/dark `MiuixIndication` defaults via internal `rememberMiuixIndication(onBackground, background)` (`background.luminance() < 0.5f`; Light `press=20/255, hover=0.08, focus=0.08`; Dark `press=36/255, hover=0.06, focus=0.12`; direct `MiuixIndication()` default `hoverAlpha` shifted `0.06f → 0.08f`). | Adopted automatically through `KeiHomeTheme` (`MiuixTheme`) and `Os4Press.kt` (`LocalIndication.current`). Verified zero direct `MiuixIndication(...)` instantiations in `app/src/`, and confirmed even `AppDarkStyle.GENTLE` lifted dark backgrounds remain well below `0.5f` luminance. |
| `9620ddba` keeps `NavTransitionSource`'s `containerColor`, `cornerRadius`, and `corners` live across theme switches on return/reconnect without composition invalidation or idle draw allocations. | Consumed in `miuix-nav`. KeiHome currently uses `NavTransitions.MiuixDefault` in `Navigation.kt` with no `navTransitionSource` call sites; ready automatically if expansion transitions are adopted later. |
| `9bcfdf54`, `b830b65d`, `3223fa93`, `816cdc92` upgrade upstream MIUIX to Compose Multiplatform `1.13.0` and Kotlin `2.5.0`, migrate full-turn calculations to `kotlin.math.TAU`, and clean up ignored `PagerNonTouchScroll` fling return values. | Matches KeiHome's Kotlin `2.5.0` and AndroidX Compose `1.13.1` toolchain from commit `2d69d8c3`. Adopted automatically by `KeiHomeTabPager` and all MIUIX motion specs. |
| `6880c55f`, `24d7f2a2`, `593e74a4`, `c42377fd`, `822131d0`, `d46c2607`, `fe83d9be`, `4af961e7`, `9058d6ae`, `c3372aee`, `583e5b4f` update Kotlin Archive publishing, path-filtered snapshot triggers, ktlint rules, and Desktop/Web examples/docs. | Build/CI/other-platform only; no Android app changes required (`publish_snapshot` verified green at `66f39e7e`). |

## Companion dependency updates

Landed in the preceding commit (`2d69d8c3`):

- Kotlin: `2.5.0-RC2` → `2.5.0` (including `build-logic` and Unused Return Value compliance across `app/src/main`)
- AndroidX Compose BOM: `2026.11.01` → `2026.12.00` (Compose `1.13.0` → `1.13.1`, `LocalLocale.current` migration)
- AndroidX Core (`core-ktx`): `1.19.1` → `1.20.0-rc01`

## Verification

- `./gradlew :app:dependencyInsight --configuration releaseRuntimeClasspath --dependency top.yukonga.miuix.kmp`: resolved all 9 Android MIUIX modules cleanly to `0.9.5-66f39e7e-SNAPSHOT:20261202.165113-1` with zero `FAILED` nodes.
- `./gradlew :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin`: passed with zero new warnings.
- `./gradlew :app:testDebugUnitTest :app:lintVitalRelease` & `python3 scripts/checks.py i18n --run`: passed (all JVM unit tests green; `i18n` 2,438 base resources, 0 errors, 0 warnings).
- Blind diff and shader coordinate-space audit (`Lens.kt`, `LiquidGlassNavigationBar.kt`, `GestureGlassPreview.kt`, `Os4Press.kt`, `Theme.kt`, `Navigation.kt`, `KeiHomeTabPager.kt`): clean.
- Signed KeiOS Release APK (`app/build/outputs/apk/release/app-release.apk`, `versionCode=120001054`, `versionName=1.20.0+g2d69d8c.b1054.dirty`, SHA-256 `d14228764ee0f53747e9dd0098a0a5df20bf5ea5bf271ae2db9221d83e05de66`) built and installed in-place on Xiaomi 17 Pro (`pandora`, `192.168.31.119:5325`, `OS4.0.8.0.XBLCNXM`, Android 17 / SDK 37, `com.miui.home` `PID 14376`). Visually verified resting and scrolled `GlassTopAppBar` progressive blur, `GlassBottomSheet` frosted glass over the hero card, and `LiquidGlassNavigationBar` refraction over scrolled cards with zero shader errors or crashes in logcat and API 102 runtime synced (`0x3FFF`).

[comparison]: https://github.com/compose-miuix-ui/miuix/compare/a0d90ac887134dbebd6d0e17eed03a3d7c53de5a...66f39e7e89a460d0df4d4b0ffd75c1c7d97c7a5c
[publish]: https://github.com/compose-miuix-ui/miuix/actions/runs/46928397059
