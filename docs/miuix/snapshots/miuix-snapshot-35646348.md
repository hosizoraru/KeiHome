# MIUIX 35646348 snapshot

KeiHome moved from `0.9.5-301cdfcc-SNAPSHOT` to `0.9.5-35646348-SNAPSHOT`
(and aligned `androidx.activity:activity-compose` from `1.13.0` to `1.13.1`)
on December 20, 2026. Publish run `50489441625` succeeded for
`356463480059093d5e87747ae599f350fdc568e5` (`main` HEAD at the time of audit).
The comparison covers 22 commits.
[Publish run](https://github.com/compose-miuix-ui/miuix/actions/runs/50489441625)
· [Upstream comparison](https://github.com/compose-miuix-ui/miuix/compare/301cdfcc...35646348)

| Upstream change | KeiHome integration |
| --- | --- |
| `miuix-squircle` guarantees convex squircle paths via monotone-chain convex-hull clamping and caches normalized corner contours in `AtomicReference<SquirclePathScratch>` for 0-byte repeat allocations (`496f81ae`, `#530`). | Inherited automatically across cards, pills, sheets, dialogs, borders, and clips without API changes. |
| `WindowComponentHost` syncs Android `Dialog` window `isNavigationBarContrastEnforced = false` (API 29+) and light/dark status & navigation bar icon appearance from `MiuixTheme.colorScheme.background.luminance() >= 0.5f` (`5ff95a6b`, `#534`). | Inherited automatically across `GlassDialog`, `GlassBottomSheet`, `GlassPopup`, `GlassTransformPopup`, and `GlassDropdownPopup`. KeiHome's dark-style lifts (`ENHANCED`/`MEDIUM`/`GENTLE` in `Theme.kt`) stay well below `0.5f` luminance, and Activity-level `MainActivity` + `Theme.kt` `SideEffect` remain intact for the main window. |
| `ColorPalette` removes `indicatorRadius`, draws swatches in a single clipped pass with swatch-scaled selection rings, and caps wide-screen height by aspect ratio up to `180.dp` (`c5a5f375`, `10e35997`, `2341e819`); `ColorPicker` adds tap-to-select and spring-animated slider motion preserving thumb taps (`611bf197`, `6d122af7`, `#537`). | `MonetColorEditor.kt` did not pass `indicatorRadius`, so both `ColorPalette` and `ColorPicker` inherit the sharper swatches, wide-screen compact proportions, tap-to-select, and animated slider motion automatically. |
| `SliderPreference` / `RangeSliderPreference` removes the `8.dp` trailing padding on `valueText` when `showArrow == false` (`01d74721`). | Inherited automatically across `DockGlassSettingsCard`, `LauncherIconDimmingSettingsCard`, `MonetColorEditor`, and `WallpaperDimmingSettingsCard` so values align flush with the right edge of the slider track. |
| `GlassSearchOverlay` adds an optional hoisted `queryState: TextFieldState` parameter (`35646348`, `#540`); `Snackbar` preserves horizontal swipe-dismiss direction (`acbb462f`); `NumberPicker` adjusts `ItemHeight` (`45.dp → 42.dp`), total-height math, and disabled text color (`b59e960a`). | Available upstream without local impact: KeiHome keeps inline `Os4SearchField` for in-place local list filtering and does not currently use `Snackbar` or `NumberPicker`. |
| Upstream aligns `androidx.activity:activity-compose` to `1.13.1` (`729f24aa`, `#538`) and publishes within `KEEP_SNAPSHOTS = 10`. | Aligned `androidxActivity = "1.13.1"` in `gradle/libs.versions.toml` and retired the temporary `miuix-material` dependency-substitution init-script workaround previously needed after GitHub Packages pruned older `301cdfcc` KMP umbrella POMs. |

Gradle resolved all nine Android MIUIX modules (`miuix-blur`, `miuix-core`,
`miuix-glass`, `miuix-icons-symbol`, `miuix-material`, `miuix-nav`,
`miuix-preference`, `miuix-squircle`, `miuix-ui`) and their KMP umbrellas on
`releaseRuntimeClasspath` to `0.9.5-35646348-SNAPSHOT:20261219.125316-1` (and
`androidx.activity:{activity,activity-ktx,activity-compose}` to `1.13.1`) with
zero failed nodes and zero init-script overrides. `THIRD_PARTY_NOTICES.md` and
the built `app-release.apk` (`assets/THIRD_PARTY_NOTICES.md`,
`assets/third-party-dependencies.tsv`, `assets/dexopt/baseline.prof`) match the
same snapshot coordinate and full commit SHA. Debug/release Kotlin compilation,
`compileDebugAndroidTestKotlin`, the full JVM suite (`251` suites, `2,739`
tests, `0` failures, `0` errors, `9` skipped), `lintRelease` (`0` errors, `740`
warnings, `5` notes; zero MIUIX/Activity findings), and `assembleRelease` all
passed locally. Phone/Pad live visual acceptance and Baseline Profile
regeneration were not run on hardware in this pass.
