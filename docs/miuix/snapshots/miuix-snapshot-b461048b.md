# MIUIX b461048b snapshot & press-feedback alignment

KeiHome moved from `0.9.5-07186eb1-SNAPSHOT` to `0.9.5-b461048b-SNAPSHOT` on
December 28, 2026 and audited press-feedback, indication layering, and squircle
clipping across all UI screens. Publish run `52139387871` (`publish_snapshot`)
succeeded for `b461048b56b03983076a7c86d242410c8a1d3553` (the latest
library-touching commit on `main`). The comparison covers 13 commits (6 library
commits).
[Publish run](https://github.com/compose-miuix-ui/miuix/actions/runs/52139387871)
· [Upstream comparison](https://github.com/compose-miuix-ui/miuix/compare/07186eb1...b461048b)

| Upstream change | KeiHome integration |
| --- | --- |
| Unified smooth corners and edge lighting across controls (`2e2ca714`, `#524`): replaces `GlassShape.smoothing` with `extension` (`1..2`), honors `LocalSquircleEnabled` across Miuix controls and Glass surfaces, and fixes translucent squircle fill premultiplication on Android (`SquircleBackground`). | Inherited automatically via `LocalSquircleEnabled` in `Theme.kt`; zero `GlassShape.smoothing` callers in KeiHome. |
| Added `GlassActionBar`, `GlassNavigationBar(capsuleMaxWidth = ...)`, `GlassTopAppBar` action-button transition progress (`LocalGlassTopAppBarButtonProgress`), and `rememberVisibilityPressGuard` (`b149b24b`, `#549`). | `KeiHomeIconButton` / `KeiHomeTopAppBar` and `KeiHomeGlassNavigationBar` inherit bar transitions automatically without altering existing phone/pad bar widths. |
| Added Boolean `Checkbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, ...)` overload (`11f6898c`, `#553`). | Adopted across all 4 boolean `Checkbox` sites (`AppleMappingBrowser`, `NavigationBackdropContent`, `PreservedIconsScreen`, `PerfectResourceScreen`), dropping boilerplate `ToggleableState` conversions. |
| Aligned interrupted `miuix-nav` settle physics and exit-input release (`0897f512`, `#557`) and released popup touches during exit animations across Glass and overlay popups (`73b8e854`, `#556`). | Inherited automatically across `NavDisplay`, `GlassDropdownPreference`, `GlassDropdownPopup`, `GlassPopup`, `GlassSecondaryPopup`, and `GlassTransformPopup`. `OverlayIconCascadingDropdownMenu` retains its root-portal exit-spring retention because `GlassIconDropdownMenu` still exposes no `onDismissFinished`. |
| Smoothed progressive blur clear-end ramp with smoothstep easing and tuned `GlassTopAppBarDefaults` (`ProgressiveBlurRadius = 20.dp`, `ProgressiveBlurOverhang = 18.dp`) and `GlassSearchOverlayDefaults.ProgressiveBlurOverhang = 18.dp` (`b461048b`). | Inherited automatically across `KeiHomeTopAppBar`, `Os4DetailsSheet`, and `GlassSearchOverlay`; zero custom `ProgressiveBlur` curve overrides exist in `app/src/main/kotlin/`. |

## Press-feedback & squircle-clipping audit

Investigated a user screen recording of `WallpaperPresetSheet` ("深浅色壁纸搭配")
showing an inset sharp-cornered gray rectangle ("大方块") when holding down a
option row, and scanned every interactive surface in `app/src/main/kotlin/`:

1. **Removed child `glassPress` inside stationary `Card` / `GlassCard` rows (45 `BasicComponent` sites + 6 custom rows + 2 `toggleable` rows)**: `Modifier.glassPress` scales by `(shorterSide - 4dp) / shorterSide` (pulling wide ~380dp rows inward by ~12dp per side), detaching `BasicComponent`'s rectangular `MiuixIndication` from the parent card's squircle clip. Removing `glassPress` from `Os4NavigationRow`, `Os4DisclosureHeader`, `Os4ExplanationContent`, `WallpaperPresetSettingsCard` (entry & `PresetOption`), and all remaining `Card`/`GlassCard` list rows restores MIUIX's native full-bleed squircle-clipped `MiuixIndication` matching `SwitchPreference` and `ArrowPreference`.
2. **Migrated standalone clickable `Card` / `GlassCard` surfaces to native `pressFeedbackType = PressFeedbackType.Sink` + `showIndication = true` (9 files)**: `MiuixIndication` draws before `drawContent()`, so wrapping `Card` in outer `os4Clickable` painted indication behind the opaque card fill; native `Card`/`GlassCard` places `combinedClickable` inside `squircleSurface` before `padding(insideMargin)` while scaling the whole card cleanly. Moved card borders inside `pressable` on `StatusOverviewCard` (aligned to `squircleBorder(CardDefaults.CornerRadius)`), `MonetPaletteDetails`, and `StaticLayerCard` so borders scale/tilt in sync with the card.
3. **Fixed custom pill/chip/tile 5-layer press ordering & missing clips**: Fixed `Os4FilterChip`, `AppsSourceOverviewCard` pills, `MetadataPill(onClick = ...)`, `ColorOsSettings` style tiles, `PerfectCustomStaticStage` backdrop chips, and `PageActionFab` so `glassPress` wraps `clip`/`background`/`border` before `clickable(press, LocalIndication.current)`. Added explicit `cornerRadius` to `CacheOverview`, `CacheStorageChart`, `PerfectConnectionSettings` (`squircleClip(12.dp)`), and `SplashAppearanceSettingsCard`; removed redundant double clip in `IconFallbackSettings` and unused `os4Toggleable`.

## Verification receipts

- **Dependency resolution & build**: `releaseRuntimeClasspath` resolved all 9 Android MIUIX modules (`miuix-blur`, `miuix-core`, `miuix-glass`, `miuix-icons-symbol`, `miuix-material`, `miuix-nav`, `miuix-preference`, `miuix-squircle`, `miuix-ui`) and their KMP umbrellas to `0.9.5-b461048b-SNAPSHOT:20261227.164635-1` with zero `FAILED` nodes. `i18n` (`2,986` base text resources, `0` errors, `0` warnings), `:build-logic:test`, `:app:testDebugUnitTest` (`235` suites, `2,746` tests, `0` failures, `0` errors, `9` skipped), `:app:compileDebugKotlin`, `:app:compileReleaseKotlin`, `:app:compileDebugUnitTestKotlin` (`0` warnings), `:app:compileDebugAndroidTestKotlin` (`0` warnings), `:baselineprofile:compileNonMinifiedReleaseKotlin`, `:app:lintRelease` (`0` errors), and `:app:assembleRelease` (`assets/THIRD_PARTY_NOTICES.md`, `assets/third-party-dependencies.tsv` showing all 15 MIUIX entries at `0.9.5-b461048b-SNAPSHOT`, and `assets/dexopt/baseline.prof{,m}` verified) all passed locally.
- **Phone AVD (`hongkong`, `emulator-5584`, HyperOS 4.1 Home `1383`)**:
  - Instrumentation: `GlassInteractionsUiTest` `8/8` (including new `cardRowsPreserveFullBleedBoundsWhilePressedAndChipsHonorClickState`), `MiuixSnapshotDeviceTest` `2/2`, `Os4ChromeDeviceTest` `1/1`, `Os4DropdownMenuDeviceTest` `5/5`, `Os4SelectorPreferenceUiTest` `3/3` (`2` in batch + `unsupportedChoicesStayVisibleDisabledAndKeepOriginalIndices` `1/1`), `PreservedIconsUiTest#hiddenComponentsCanBeRevealedAndSavedChoicesRemainVisibleAfterHidingAgain` `1/1`, `NoticesUiTest#acknowledgmentsOpenContributorProfileAndReturnToAbout` `1/1`, `NavigationBackdropScreenTest#selectionLimitDisablesNewChoicesButAllowsRemoval` `1/1`.
  - Release deployment & hot reload: `deploy-hyperos-avd.py` restored minified Release APK (`125001487 -> 125001488`, observed `10/10` API 102 hot reloads succeeded, `0` failed, critical PIDs unchanged, `tombstones 8 -> 8`, `0` crash-buffer lines).
  - Live dark-mode held-press QA: verified full-bleed squircle-clipped press highlight with zero inset square block on `"保持当前壁纸搭配"` inside `WallpaperPresetSheet`, on `"深浅色壁纸搭配"` entry `Card`, and on standalone `PressFeedbackType.Sink` `"运行状态"` `Card`; restored AVD to Light mode on Home.
- **Pad AVD (`yingtian`, `emulator-5582`, HyperOS 4.1 Home `1032`)**:
  - Instrumentation: `AdaptiveChromeDeviceTest` `9/9`, `MiuixSnapshotDeviceTest` `2/2`.
  - Release deployment & hot reload: `deploy-hyperos-avd.py` restored minified Release APK (`125001487 -> 125001488`, observed `8/8` API 102 hot reloads succeeded, `0` failed, critical PIDs unchanged, `tombstones 6 -> 6`, `0` crash-buffer lines).
  - Live visual QA: verified expanded `GlassNavigationRail` + `Status` page, live held-press on multi-row Settings `Os4NavigationRow` (`"更新日志"`) clipped flush to top squircle corners and bottom divider, and live `MIUIX` notice page displaying `0.9.5-b461048b-SNAPSHOT`; restored AVD to Home.
- **Not run in this pass**: Physical device (`pandora`) deployment and Baseline Profile (`baseline-prof.txt` / `startup-prof.txt`) regeneration.
