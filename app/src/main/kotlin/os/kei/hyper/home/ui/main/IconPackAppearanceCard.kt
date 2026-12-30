package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.DarkIconDimmingScope
import os.kei.hyper.home.data.DarkIconDimmingStyle
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.RadioButton
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.SunFill
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class DarkAdaptationChoice {
  OFF,
  ADAPTIVE,
  DIMMING_UNADAPTED,
  DIMMING_ALL;

  fun toConfig(): DarkIconDimmingConfig = when (this) {
    OFF -> DarkIconDimmingConfig(enabled = false)
    ADAPTIVE -> DarkIconDimmingConfig(
      enabled = true,
      style = DarkIconDimmingStyle.ADAPTIVE,
      scope = DarkIconDimmingScope.UNADAPTED_ONLY,
    )
    DIMMING_UNADAPTED -> DarkIconDimmingConfig(
      enabled = true,
      style = DarkIconDimmingStyle.DIMMING,
      scope = DarkIconDimmingScope.UNADAPTED_ONLY,
    )
    DIMMING_ALL -> DarkIconDimmingConfig(
      enabled = true,
      style = DarkIconDimmingStyle.DIMMING,
      scope = DarkIconDimmingScope.ALL,
    )
  }

  companion object {
    fun from(config: DarkIconDimmingConfig): DarkAdaptationChoice = when {
      !config.enabled -> OFF
      config.style == DarkIconDimmingStyle.ADAPTIVE -> ADAPTIVE
      config.scope == DarkIconDimmingScope.ALL -> DIMMING_ALL
      else -> DIMMING_UNADAPTED
    }
  }
}

internal enum class PerfectDarkModeChoice {
  ORIGINAL,
  AUTO,
  FIXED_DARK;

  fun applyTo(options: PerfectIconOptions): PerfectIconOptions = when (this) {
    ORIGINAL -> options.copy(staticNight = false, fixedDark = false)
    AUTO -> options.copy(staticNight = true, fixedDark = false)
    FIXED_DARK -> options.copy(staticNight = true, fixedDark = true)
  }

  companion object {
    fun from(options: PerfectIconOptions): PerfectDarkModeChoice = when {
      options.useFixedDark -> FIXED_DARK
      options.staticNight -> AUTO
      else -> ORIGINAL
    }
  }
}

internal enum class IconPackDarkModeSurface {
  STANDARD,
  COLOR_OS,
  COLOR_OS_NIGHT_SHADOW,
  PERFECT,
  MONET,
}

@Composable
internal fun iconPackDarkModeSummary(
  surface: IconPackDarkModeSurface,
  appearance: IconPackAppearance,
  darkDimming: DarkIconDimmingConfig,
  staticAppearance: Boolean,
  hasNativePacks: Boolean = false,
  perfectOptions: PerfectIconOptions? = null,
  monetInspiration: Boolean = false,
  monetIsNativeSource: Boolean = false,
  monetStaticPaused: Boolean = false,
): String {
  val normalized = appearance.normalized()
  val adaptation = DarkAdaptationChoice.from(darkDimming)
  val parts = mutableListOf<String>()
  when (surface) {
    IconPackDarkModeSurface.STANDARD -> {
      parts += stringResource(
        when (normalized) {
          IconPackAppearance.LIGHT -> R.string.icon_pack_appearance_light
          IconPackAppearance.DARK -> R.string.icon_pack_appearance_dark
          else -> R.string.icon_pack_appearance_system
        },
      )
      val adaptationApplies = normalized != IconPackAppearance.DARK || hasNativePacks
      if (adaptationApplies && adaptation != DarkAdaptationChoice.OFF) {
        parts += stringResource(darkAdaptationShortLabel(adaptation))
      }
      val staticRelevant = hasNativePacks || normalized == IconPackAppearance.SYSTEM ||
        (normalized != IconPackAppearance.DARK && darkDimming.enabled)
      if (staticAppearance && staticRelevant) {
        parts += stringResource(R.string.icon_pack_dark_summary_static)
      }
    }
    IconPackDarkModeSurface.COLOR_OS -> {
      parts += stringResource(
        when (normalized) {
          IconPackAppearance.LIGHT -> R.string.icon_pack_coloros_brightness_light
          IconPackAppearance.DARK -> R.string.icon_pack_coloros_brightness_dark
          else -> R.string.icon_pack_coloros_brightness_system
        },
      )
      if (normalized != IconPackAppearance.DARK && darkDimming.isAdaptive) {
        parts += stringResource(R.string.icon_pack_dark_summary_adaptive)
      }
      val staticRelevant = normalized == IconPackAppearance.SYSTEM ||
        (normalized != IconPackAppearance.DARK && darkDimming.isAdaptive)
      if (staticAppearance && staticRelevant) {
        parts += stringResource(R.string.icon_pack_dark_summary_static)
      }
    }
    IconPackDarkModeSurface.COLOR_OS_NIGHT_SHADOW -> {
      parts += stringResource(R.string.icon_pack_dark_summary_night_shadow)
      if (staticAppearance) {
        parts += stringResource(R.string.icon_pack_dark_summary_static)
      }
    }
    IconPackDarkModeSurface.PERFECT -> {
      val mode = PerfectDarkModeChoice.from(perfectOptions ?: PerfectIconOptions())
      parts += stringResource(
        when (mode) {
          PerfectDarkModeChoice.ORIGINAL -> R.string.perfect_dark_mode_original
          PerfectDarkModeChoice.AUTO -> R.string.perfect_dark_mode_auto
          PerfectDarkModeChoice.FIXED_DARK -> R.string.perfect_dark_mode_fixed
        },
      )
      if (adaptation != DarkAdaptationChoice.OFF) {
        parts += stringResource(darkAdaptationShortLabel(adaptation))
      }
      if (staticAppearance) {
        parts += stringResource(R.string.icon_pack_dark_summary_static)
      }
    }
    IconPackDarkModeSurface.MONET -> {
      if (monetInspiration) {
        parts += stringResource(
          when (normalized) {
            IconPackAppearance.LIGHT -> R.string.icon_pack_coloros_brightness_light
            IconPackAppearance.DARK -> R.string.icon_pack_coloros_brightness_dark
            else -> R.string.icon_pack_coloros_brightness_system
          },
        )
      }
      val adaptationApplies = monetIsNativeSource || normalized != IconPackAppearance.DARK
      if (adaptationApplies && adaptation != DarkAdaptationChoice.OFF) {
        parts += stringResource(darkAdaptationShortLabel(adaptation))
      } else if (parts.isEmpty()) {
        parts += stringResource(R.string.icon_pack_dark_mode_off)
      }
      if (staticAppearance) {
        parts += stringResource(
          if (monetStaticPaused) R.string.icon_pack_static_appearance_paused_badge
          else R.string.icon_pack_dark_summary_static,
        )
      }
    }
  }
  return parts.joinToString(" · ")
}

internal fun darkAdaptationShortLabel(choice: DarkAdaptationChoice): Int = when (choice) {
  DarkAdaptationChoice.OFF -> R.string.icon_pack_dark_mode_off
  DarkAdaptationChoice.ADAPTIVE -> R.string.icon_pack_dark_summary_adaptive
  DarkAdaptationChoice.DIMMING_UNADAPTED -> R.string.icon_pack_dark_summary_dim_unadapted
  DarkAdaptationChoice.DIMMING_ALL -> R.string.icon_pack_dark_summary_dim_all
}

@Composable
internal fun IconPackDarkModeEntryRow(
  surface: IconPackDarkModeSurface,
  appearance: IconPackAppearance,
  darkDimming: DarkIconDimmingConfig,
  staticAppearance: Boolean,
  enabled: Boolean,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
  tag: String = "icon-packs.appearance",
  hasNativePacks: Boolean = false,
  perfectOptions: PerfectIconOptions? = null,
  monetInspiration: Boolean = false,
  monetIsNativeSource: Boolean = false,
  monetStaticPaused: Boolean = false,
) {
  val summary = iconPackDarkModeSummary(
    surface = surface,
    appearance = appearance,
    darkDimming = darkDimming,
    staticAppearance = staticAppearance,
    hasNativePacks = hasNativePacks,
    perfectOptions = perfectOptions,
    monetInspiration = monetInspiration,
    monetIsNativeSource = monetIsNativeSource,
    monetStaticPaused = monetStaticPaused,
  )
  Os4NavigationRow(
    title = stringResource(R.string.icon_pack_dark_settings_title),
    summary = summary,
    icon = MiuixIcons.Symbol.SunFill.toCachedImageVector(),
    tint = Os4BadgePalette.Indigo,
    enabled = enabled,
    modifier = modifier.testTag(tag),
    onClick = onOpen,
  )
}

@Composable
internal fun IconPackDarkModeCard(
  surface: IconPackDarkModeSurface,
  appearance: IconPackAppearance,
  darkDimming: DarkIconDimmingConfig,
  staticAppearance: Boolean,
  enabled: Boolean,
  onOpen: () -> Unit,
  modifier: Modifier = Modifier,
  tag: String = "icon-packs.appearance",
  hasNativePacks: Boolean = false,
  perfectOptions: PerfectIconOptions? = null,
  monetInspiration: Boolean = false,
  monetIsNativeSource: Boolean = false,
  monetStaticPaused: Boolean = false,
) {
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    IconPackDarkModeEntryRow(
      surface = surface,
      appearance = appearance,
      darkDimming = darkDimming,
      staticAppearance = staticAppearance,
      enabled = enabled,
      onOpen = onOpen,
      tag = tag,
      hasNativePacks = hasNativePacks,
      perfectOptions = perfectOptions,
      monetInspiration = monetInspiration,
      monetIsNativeSource = monetIsNativeSource,
      monetStaticPaused = monetStaticPaused,
    )
  }
}

/**
 * Unified, jargon-free sheet for icon pack light/dark display, dark-mode adaptation, and static
 * day/night copies. Always hoist outside LazyColumn and AnimatedVisibility so dismiss animations
 * and sheet state survive scrolling and style switches.
 */
@Composable
internal fun IconPackDarkModeSheet(
  show: Boolean,
  onDismiss: () -> Unit,
  surface: IconPackDarkModeSurface,
  appearance: IconPackAppearance,
  darkDimming: DarkIconDimmingConfig,
  staticAppearance: Boolean,
  onAppearanceChange: (IconPackAppearance) -> Unit,
  onDarkDimmingChange: (DarkIconDimmingConfig) -> Unit,
  onStaticAppearanceChange: (Boolean) -> Unit,
  globalEnabled: Boolean = true,
  hasNativePacks: Boolean = false,
  perfectOptions: PerfectIconOptions? = null,
  perfectEnabled: Boolean = globalEnabled,
  onPerfectOptionsChange: ((PerfectIconOptions) -> Unit)? = null,
  monetInspiration: Boolean = false,
  monetIsNativeSource: Boolean = false,
  monetIsIntrinsicallyDark: Boolean = false,
  monetEnabled: Boolean = false,
  monetStaticPaused: Boolean = false,
  showDesktopShortcut: Boolean = true,
  sheetTag: String = "icon-packs.dark-mode.sheet",
  previewContent: (@Composable () -> Unit)? = null,
) {
  val quickNav = LocalKeiHomeQuickNav.current
  val scheme = MiuixTheme.colorScheme
  val darkTheme = LocalKeiHomeDarkTheme.current
  val warningColor = os4ReadableAccent(Os4BadgePalette.Warning, darkTheme)
  val normalized = appearance.normalized()
  val adaptation = DarkAdaptationChoice.from(darkDimming)
  val paragraphStyle = MiuixTheme.textStyles.footnote1.copy(lineBreak = LineBreak.Paragraph)

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismiss,
    title = stringResource(R.string.icon_pack_dark_settings_title),
    summary = stringResource(R.string.icon_pack_dark_settings_sheet_summary),
    modifier = Modifier.testTag(sheetTag),
    footer = {
      Os4DialogButton(
        text = stringResource(R.string.pack_guidance_done),
        onClick = onDismiss,
        role = GlassDialogButtonRole.Primary,
        modifier = Modifier.fillMaxWidth().testTag("$sheetTag.done"),
      )
    },
  ) {
    Column(
      Modifier.fillMaxWidth().os4ContentSize(),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      previewContent?.let { renderPreview ->
        GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
          renderPreview()
        }
      }

      // Section 1: Surface-specific day/night display or Perfect pack generation mode.
      when (surface) {
        IconPackDarkModeSurface.STANDARD -> {
          SheetSectionHeader(stringResource(R.string.icon_pack_dark_section_appearance))
          AppearanceRadioCard(
            selected = normalized,
            colorOsNativeLabels = false,
            enabled = globalEnabled,
            onSelect = onAppearanceChange,
          )
          if (hasNativePacks) {
            Text(
              text = stringResource(R.string.icon_pack_appearance_native_scope_hint),
              style = paragraphStyle,
              color = scheme.onSurfaceSecondary,
              modifier = Modifier.padding(horizontal = 4.dp),
            )
          }
        }
        IconPackDarkModeSurface.COLOR_OS -> {
          SheetSectionHeader(stringResource(R.string.icon_pack_coloros_brightness_title))
          AppearanceRadioCard(
            selected = normalized,
            colorOsNativeLabels = true,
            enabled = globalEnabled,
            onSelect = onAppearanceChange,
          )
        }
        IconPackDarkModeSurface.COLOR_OS_NIGHT_SHADOW -> {
          GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
            Text(
              text = stringResource(R.string.icon_pack_coloros_night_shadow_note),
              style = paragraphStyle,
              color = scheme.onSurfaceSecondary,
            )
          }
        }
        IconPackDarkModeSurface.PERFECT -> {
          val currentPerfect = perfectOptions ?: PerfectIconOptions()
          val currentMode = PerfectDarkModeChoice.from(currentPerfect)
          SheetSectionHeader(stringResource(R.string.perfect_dark_section_generation))
          GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            PerfectDarkModeChoice.entries.forEachIndexed { index, choice ->
              if (index > 0) Os4InsetDivider(start = 16.dp)
              val (titleRes, summaryRes, choiceTag) = when (choice) {
                PerfectDarkModeChoice.ORIGINAL -> Triple(
                  R.string.perfect_dark_mode_original,
                  R.string.perfect_dark_mode_original_summary,
                  "perfect.options.dark.original",
                )
                PerfectDarkModeChoice.AUTO -> Triple(
                  R.string.perfect_dark_mode_auto,
                  R.string.perfect_dark_mode_auto_summary,
                  "perfect.options.dark.auto",
                )
                PerfectDarkModeChoice.FIXED_DARK -> Triple(
                  R.string.perfect_dark_mode_fixed,
                  R.string.perfect_dark_mode_fixed_summary,
                  "perfect.options.dark.fixed-dark",
                )
              }
              SheetRadioOptionRow(
                title = stringResource(titleRes),
                summary = stringResource(summaryRes),
                selected = currentMode == choice,
                enabled = perfectEnabled && onPerfectOptionsChange != null,
                tag = choiceTag,
                onClick = { onPerfectOptionsChange?.invoke(choice.applyTo(currentPerfect)) },
              )
            }
          }
          Text(
            text = stringResource(R.string.perfect_dark_section_generation_hint),
            style = paragraphStyle,
            color = scheme.onSurfaceSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
          )
        }
        IconPackDarkModeSurface.MONET -> {
          if (monetInspiration) {
            SheetSectionHeader(stringResource(R.string.icon_pack_coloros_brightness_title))
            AppearanceRadioCard(
              selected = normalized,
              colorOsNativeLabels = true,
              enabled = globalEnabled,
              onSelect = onAppearanceChange,
            )
          } else if (!monetIsNativeSource && normalized == IconPackAppearance.DARK) {
            GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
              Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                  text = stringResource(R.string.icon_pack_dark_monet_appearance_dark_note),
                  style = paragraphStyle,
                  color = warningColor,
                )
                Os4DialogButton(
                  text = stringResource(R.string.icon_pack_dark_monet_reset_appearance),
                  onClick = { onAppearanceChange(IconPackAppearance.SYSTEM) },
                  enabled = globalEnabled,
                  modifier = Modifier.fillMaxWidth().testTag("dark-sheet.monet.reset-appearance"),
                )
              }
            }
          }
        }
      }

      // Section 2: Global dark-mode adaptation (4-way flat choice, honest about shared scope).
      when (surface) {
        IconPackDarkModeSurface.COLOR_OS_NIGHT_SHADOW -> Unit
        IconPackDarkModeSurface.COLOR_OS -> {
          if (normalized == IconPackAppearance.DARK) {
            Text(
              text = stringResource(R.string.icon_pack_dark_skipped_always_dark),
              style = paragraphStyle,
              color = scheme.onSurfaceSecondary,
              modifier = Modifier.padding(horizontal = 4.dp),
            )
          } else {
            SheetSectionHeader(stringResource(R.string.icon_pack_dark_section_adaptation))
            val globalIsDimming = darkDimming.enabled && !darkDimming.isAdaptive
            GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              SheetRadioOptionRow(
                title = stringResource(R.string.icon_pack_dark_mode_off),
                summary = stringResource(R.string.icon_pack_dark_mode_off_summary),
                selected = !darkDimming.enabled,
                enabled = globalEnabled,
                tag = "dark-sheet.adaptation.OFF",
                onClick = { onDarkDimmingChange(DarkAdaptationChoice.OFF.toConfig()) },
              )
              Os4InsetDivider(start = 16.dp)
              SheetRadioOptionRow(
                title = stringResource(R.string.icon_pack_dark_mode_adaptive),
                summary = stringResource(R.string.icon_pack_dark_mode_adaptive_summary),
                selected = darkDimming.isAdaptive,
                enabled = globalEnabled,
                tag = "dark-sheet.adaptation.ADAPTIVE",
                onClick = { onDarkDimmingChange(DarkAdaptationChoice.ADAPTIVE.toConfig()) },
              )
              if (globalIsDimming) {
                Os4InsetDivider(start = 16.dp)
                SheetRadioOptionRow(
                  title = stringResource(R.string.icon_pack_dark_coloros_keep_global_dimming),
                  summary = stringResource(R.string.icon_pack_dark_coloros_keep_global_dimming_summary),
                  selected = true,
                  enabled = globalEnabled,
                  tag = "dark-sheet.adaptation.KEEP_GLOBAL_DIMMING",
                  onClick = {},
                )
              }
            }
            if (globalIsDimming) {
              Text(
                text = stringResource(
                  R.string.icon_pack_dark_coloros_dimming_global_note,
                  stringResource(darkAdaptationShortLabel(adaptation)),
                ),
                style = paragraphStyle,
                color = warningColor,
                modifier = Modifier.padding(horizontal = 4.dp),
              )
            } else {
              Text(
                text = stringResource(R.string.icon_pack_dark_section_adaptation_global_hint),
                style = paragraphStyle,
                color = scheme.onSurfaceSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
              )
            }
          }
        }
        IconPackDarkModeSurface.STANDARD, IconPackDarkModeSurface.MONET -> {
          val skippedByAlwaysDark = normalized == IconPackAppearance.DARK &&
            !hasNativePacks &&
            !(surface == IconPackDarkModeSurface.MONET && monetIsNativeSource)
          if (skippedByAlwaysDark) {
            if (surface != IconPackDarkModeSurface.MONET || monetInspiration) {
              Text(
                text = stringResource(R.string.icon_pack_dark_skipped_always_dark),
                style = paragraphStyle,
                color = scheme.onSurfaceSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
              )
            }
          } else {
            SheetSectionHeader(stringResource(R.string.icon_pack_dark_section_adaptation))
            if (normalized == IconPackAppearance.DARK && hasNativePacks) {
              Text(
                text = stringResource(R.string.icon_pack_dark_native_still_applies_hint),
                style = paragraphStyle,
                color = scheme.onSurfaceSecondary,
                modifier = Modifier.padding(horizontal = 4.dp),
              )
            }
            DarkAdaptationRadioCard(
              selected = adaptation,
              enabled = globalEnabled,
              onSelect = { onDarkDimmingChange(it.toConfig()) },
            )
            Text(
              text = stringResource(R.string.icon_pack_dark_section_adaptation_global_hint),
              style = paragraphStyle,
              color = scheme.onSurfaceSecondary,
              modifier = Modifier.padding(horizontal = 4.dp),
            )
          }
        }
        IconPackDarkModeSurface.PERFECT -> {
          val currentPerfect = perfectOptions ?: PerfectIconOptions()
          SheetSectionHeader(stringResource(R.string.perfect_dark_section_import_adaptation))
          DarkAdaptationRadioCard(
            selected = adaptation,
            enabled = globalEnabled,
            onSelect = { onDarkDimmingChange(it.toConfig()) },
          )
          Text(
            text = stringResource(R.string.perfect_dark_section_import_adaptation_hint),
            style = paragraphStyle,
            color = scheme.onSurfaceSecondary,
            modifier = Modifier.padding(horizontal = 4.dp),
          )
          val conflictNote = when {
            !currentPerfect.staticNight && adaptation != DarkAdaptationChoice.OFF ->
              stringResource(R.string.perfect_dark_conflict_original_with_global)
            currentPerfect.staticNight && adaptation == DarkAdaptationChoice.DIMMING_ALL ->
              stringResource(R.string.perfect_dark_conflict_dim_all)
            else -> null
          }
          Os4AnimatedVisibility(conflictNote != null, label = "perfect-dark-conflict") {
            conflictNote?.let { note ->
              Text(
                text = note,
                style = paragraphStyle,
                color = warningColor,
                modifier = Modifier.padding(horizontal = 4.dp).testTag("perfect.options.dark.conflict"),
              )
            }
          }
        }
      }

      // Section 3: Advanced — Static day/night copies (shown whenever relevant or already enabled).
      val showStaticToggle = staticAppearance || when (surface) {
        IconPackDarkModeSurface.COLOR_OS_NIGHT_SHADOW -> true
        IconPackDarkModeSurface.PERFECT -> {
          val currentPerfect = perfectOptions ?: PerfectIconOptions()
          (currentPerfect.staticNight && !currentPerfect.useFixedDark) || darkDimming.enabled
        }
        IconPackDarkModeSurface.MONET ->
          monetIsNativeSource || monetIsIntrinsicallyDark ||
            normalized == IconPackAppearance.SYSTEM ||
            (normalized != IconPackAppearance.DARK && darkDimming.enabled)
        IconPackDarkModeSurface.COLOR_OS ->
          normalized == IconPackAppearance.SYSTEM ||
            (normalized != IconPackAppearance.DARK && darkDimming.isAdaptive)
        IconPackDarkModeSurface.STANDARD ->
          hasNativePacks || normalized == IconPackAppearance.SYSTEM ||
            (normalized != IconPackAppearance.DARK && darkDimming.enabled)
      }
      Os4AnimatedVisibility(showStaticToggle, label = "dark-sheet-static") {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          SheetSectionHeader(stringResource(R.string.icon_pack_dark_section_advanced))
          GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(
              title = stringResource(R.string.icon_pack_static_appearance),
              summary = stringResource(
                if (surface == IconPackDarkModeSurface.COLOR_OS_NIGHT_SHADOW) {
                  R.string.icon_pack_static_appearance_night_shadow_summary
                } else {
                  R.string.icon_pack_static_appearance_summary
                },
              ),
              checked = staticAppearance,
              enabled = globalEnabled,
              modifier = Modifier.testTag("icon-packs.static-appearance"),
              onCheckedChange = onStaticAppearanceChange,
            )
          }
          val staticNote = when {
            surface == IconPackDarkModeSurface.MONET &&
              (monetStaticPaused || (monetEnabled && staticAppearance)) ->
              stringResource(R.string.icon_pack_static_appearance_monet_paused_note)
            surface == IconPackDarkModeSurface.PERFECT &&
              perfectOptions?.useFixedDark == true && staticAppearance ->
              stringResource(R.string.perfect_dark_static_fixed_note)
            else -> null
          }
          if (staticNote != null) {
            Text(
              text = staticNote,
              style = paragraphStyle,
              color = scheme.onSurfaceSecondary,
              modifier = Modifier.padding(horizontal = 4.dp),
            )
          }
        }
      }

      // Section 4: Shortcut to launcher real-time dimming (no pack rebuild required).
      if (showDesktopShortcut) {
        SheetSectionHeader(stringResource(R.string.icon_pack_dark_desktop_shortcut_title))
        GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          BasicComponent(
            title = stringResource(R.string.icon_pack_dark_dimming_link_desktop_title),
            summary = stringResource(R.string.icon_pack_dark_dimming_link_desktop_summary),
            role = Role.Button,
            onClick = {
              onDismiss()
              quickNav.openDarkModeIcons()
            },
            endActions = { Os4TrailingChevron() },
            modifier = Modifier.fillMaxWidth().testTag("icon-packs.dark-dimming.link-desktop"),
          )
        }
      }
    }
  }
}

@Composable
private fun SheetSectionHeader(title: String) {
  SmallTitle(
    text = title,
    insideMargin = PaddingValues(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 0.dp),
  )
}

@Composable
private fun AppearanceRadioCard(
  selected: IconPackAppearance,
  colorOsNativeLabels: Boolean,
  enabled: Boolean,
  onSelect: (IconPackAppearance) -> Unit,
) {
  GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    IconPackAppearance.selectableEntries.forEachIndexed { index, option ->
      if (index > 0) Os4InsetDivider(start = 16.dp)
      val (titleRes, summaryRes) = when (option) {
        IconPackAppearance.SYSTEM -> if (colorOsNativeLabels) {
          R.string.icon_pack_coloros_brightness_system to R.string.icon_pack_coloros_brightness_system_summary
        } else {
          R.string.icon_pack_appearance_system to R.string.icon_pack_appearance_system_option_summary
        }
        IconPackAppearance.LIGHT -> if (colorOsNativeLabels) {
          R.string.icon_pack_coloros_brightness_light to R.string.icon_pack_coloros_brightness_light_summary
        } else {
          R.string.icon_pack_appearance_light to R.string.icon_pack_appearance_light_option_summary
        }
        else -> if (colorOsNativeLabels) {
          R.string.icon_pack_coloros_brightness_dark to R.string.icon_pack_coloros_brightness_dark_summary
        } else {
          R.string.icon_pack_appearance_dark to R.string.icon_pack_appearance_dark_option_summary
        }
      }
      SheetRadioOptionRow(
        title = stringResource(titleRes),
        summary = stringResource(summaryRes),
        selected = selected == option,
        enabled = enabled,
        tag = "dark-sheet.appearance.${option.name}",
        onClick = { onSelect(option) },
      )
    }
  }
}

@Composable
private fun DarkAdaptationRadioCard(
  selected: DarkAdaptationChoice,
  enabled: Boolean,
  onSelect: (DarkAdaptationChoice) -> Unit,
) {
  GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    DarkAdaptationChoice.entries.forEachIndexed { index, choice ->
      if (index > 0) Os4InsetDivider(start = 16.dp)
      val (titleRes, summaryRes) = when (choice) {
        DarkAdaptationChoice.OFF ->
          R.string.icon_pack_dark_mode_off to R.string.icon_pack_dark_mode_off_summary
        DarkAdaptationChoice.ADAPTIVE ->
          R.string.icon_pack_dark_mode_adaptive to R.string.icon_pack_dark_mode_adaptive_summary
        DarkAdaptationChoice.DIMMING_UNADAPTED ->
          R.string.icon_pack_dark_mode_dim_unadapted to R.string.icon_pack_dark_mode_dim_unadapted_summary
        DarkAdaptationChoice.DIMMING_ALL ->
          R.string.icon_pack_dark_mode_dim_all to R.string.icon_pack_dark_mode_dim_all_summary
      }
      SheetRadioOptionRow(
        title = stringResource(titleRes),
        summary = stringResource(summaryRes),
        selected = selected == choice,
        enabled = enabled,
        tag = "dark-sheet.adaptation.${choice.name}",
        onClick = { onSelect(choice) },
      )
    }
  }
}

@Composable
private fun SheetRadioOptionRow(
  title: String,
  summary: String,
  selected: Boolean,
  enabled: Boolean,
  tag: String,
  onClick: () -> Unit,
) {
  BasicComponent(
    title = title,
    summary = summary,
    enabled = enabled,
    role = Role.RadioButton,
    onClick = onClick,
    endActions = {
      RadioButton(
        selected = selected,
        onClick = null,
        enabled = enabled,
      )
    },
    modifier = Modifier
      .fillMaxWidth()
      .testTag(tag)
      .semantics { this.selected = selected },
  )
}

@Composable
internal fun IconPackAppearanceControl(
  appearance: IconPackAppearance,
  onChange: (IconPackAppearance) -> Unit,
  enabled: Boolean,
  compact: Boolean = false,
  compactNote: Boolean = false,
  colorOsNativeLabels: Boolean = false,
) {
  val system = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_system else R.string.icon_pack_appearance_system)
  val light = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_light else R.string.icon_pack_appearance_light)
  val dark = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_dark else R.string.icon_pack_appearance_dark)
  val items = remember(system, light, dark) {
    listOf(system, light, dark).map { DropdownItem(text = it) }
  }
  val selectable = IconPackAppearance.selectableEntries
  val selectedIndex = selectable.indexOf(appearance.normalized()).coerceAtLeast(0)
  OverlaySpinnerPreference(
    title = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_title else R.string.icon_pack_appearance_title),
    summary = when {
      colorOsNativeLabels && !compact -> stringResource(R.string.icon_pack_coloros_brightness_summary)
      compactNote -> stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_summary else R.string.icon_pack_appearance_short_note)
      compact -> null
      else -> stringResource(R.string.icon_pack_appearance_summary)
    },
    items = items,
    selectedIndex = selectedIndex,
    onSelectedIndexChange = { onChange(selectable[it]) },
    enabled = enabled,
    modifier = Modifier.testTag("icon-packs.appearance"),
  )
}
