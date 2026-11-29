# MIUIX a0d90ac8 snapshot

KeiHome now uses `0.9.5-a0d90ac8-SNAPSHOT`, published from
`a0d90ac887134dbebd6d0e17eed03a3d7c53de5a` (upgraded from
`e636bd6c07f14d588fe084f0c3a5b57eafe20230`). Gradle resolved
`debugRuntimeClasspath` to `0.9.5-a0d90ac8-SNAPSHOT:20261129.055916-1` across
all MIUIX modules (`miuix-core`, `miuix-ui`, `miuix-icons-symbol`,
`miuix-blur`, `miuix-preference`, `miuix-nav`, `miuix-glass`,
`miuix-material`, `miuix-squircle`, `miuix-window`).
[Publish run][publish] · [Comparison][comparison]

| Upstream change | KeiHome integration |
| --- | --- |
| `801c5184`, `d6d53af5`, `b4a43ceb`, `4dee8c17`, `0485ae81` replace `:miuix-glass-icons` and `:miuix-icons` with pure-Kotlin variable `:miuix-icons-symbol` (`MiuixIcons.Symbol`, `wght` `150..700`, `rememberSymbolPainter`, `toImageVector`). | Replaced `miuix-icons` and `miuix-glass-icons` with `miuix-icons-symbol` in `gradle/libs.versions.toml`. Migrated all 63 Kotlin call sites across `app/src/main` and `app/src/androidTest` from `MiuixIcons.Glass.*` to `MiuixIcons.Symbol.*` (mapping `Close → Close1`, `FolderOutline → Folder`, `HomeOutline → HomeScreen`, `ImageOutline → Image`, `Log → Log1`, `SettingsOutline → Settings`, `Sort → Sort1`), using `rememberSymbolPainter(..., defaultSize = 28.dp)` for direct `Icon(...)` rendering and a process-cached `VariableSymbol.toCachedImageVector()` helper (`Os4Symbols.kt`) for `ImageVector`-typed navigation/badge/popup APIs so item identity stays stable across recompositions. |
| `ae505dfe` switches preference and dropdown disclosure arrows to `SymbolWeights.Light`. | Adopted automatically in MIUIX `ArrowPreference`, `SliderPreference`, and `DropdownArrowEndAction`. Updated KeiHome's shared `Os4TrailingChevron` (`Os4Chrome.kt`) to render `MiuixIcons.Symbol.ChevronForward` with `SymbolWeights.Light` via `rememberSymbolPainter`. |
| `82736322` restores press indication on `GlassIconButton`. | Adopted automatically by `KeiHomeIconButton` and Glass sheet/toolbar header buttons. |
| `ec9c4773` recreates `rememberLayerBackdrop` capture layers and `RuntimeShader`s after resume on Xiaomi MediaTek devices, bounds oversized blur textures, and adds `BackdropPipeline.requiresOffscreenCompositing` property. | Adopted automatically through `rememberKeiHomeBlurBackdrop()`. Verified `rememberCombinedBackdrop` already keys on both backdrop arguments. Simplified `KeiHomeBackdropPipeline` to override `override val requiresOffscreenCompositing: Boolean get() = false`. |
| `fefdae5d`, `36224bc4` raise the offscreen blur texture cap to `4096` px and cull/evict offscreen backdrop effect tiles. | Adopted automatically across all blurred surfaces and oversized Glass containers. |
| `575b1d10`, `f9b76e22` smooth the `GlassTopAppBar` progressive blur curve (`curve = 0.6f`, refined scrim stops) and clip progressive backdrop blur overlays to visible band bounds. | Adopted automatically by `KeiHomeTopAppBar`. |
| `5c5e7d04` adds fade blur and `LayerOutsets` to `GlassTransformPopup` anchor values during dropdown transitions. | Adopted automatically by `Os4DropdownPreference` and `OverlayIconCascadingDropdownMenu`. |
| `a0d90ac8` fixes forced dark rendering in OriginOS system apps (`VivoRuntimeShader`, `hasPathColorFilterBug` layer compositing in `VariableSymbolPainter`). | Adopted automatically in MIUIX runtime. KeiHome targets HyperOS (`minSdk = 37`), so no Vivo manifest opt-out was added. |
| `e58b388f` updates Android 37.0 baseline and startup profiles (routing symbol runtime to `miuix-icons-symbol`). | Consumed automatically from the published Android AARs. |

## Companion dependency updates

Landed in the preceding commit (`43a97637`):

- Gradle wrapper: `9.9.1` → `9.9.3`
- AndroidX Lifecycle (`lifecycle-runtime-ktx`, `lifecycle-runtime-compose`, `lifecycle-viewmodel-compose`): `2.11.0` → `2.11.1`
- `org.luckypray:dexkit`: `2.3.0` → `2.3.1`

## Verification

- `./gradlew :app:dependencyInsight --configuration debugRuntimeClasspath --dependency top.yukonga.miuix.kmp`: resolved every MIUIX artifact cleanly to `0.9.5-a0d90ac8-SNAPSHOT:20261129.055916-1` with zero `FAILED` nodes or legacy icon modules.
- `./gradlew :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug`: passed.

[comparison]: https://github.com/compose-miuix-ui/miuix/compare/e636bd6c07f14d588fe084f0c3a5b57eafe20230...a0d90ac887134dbebd6d0e17eed03a3d7c53de5a
[publish]: https://github.com/compose-miuix-ui/miuix/actions/runs/46231195354
