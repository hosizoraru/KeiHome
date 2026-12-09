package os.kei.hyper.home.ui.main

import android.content.res.Configuration
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.LauncherIconDimmingChoice
import os.kei.hyper.home.data.LauncherIconDimmingPreferences
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4ExplanationLink
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun LauncherIconDimmingSettingsCard(model: HomeViewModel) {
  val state by model.launcherIconDimming.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val appPreferences by model.preferences.state.collectAsStateWithLifecycle()

  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.ICON_DIMMING)
  val labelBadgeSupport = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.LABEL_BADGE_DIMMING)
  val isDarkMode = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
    Configuration.UI_MODE_NIGHT_YES
  val effectiveChoice = state.pending ?: state.saved ?: LauncherIconDimmingChoice()
  val controlsEnabled = desktopControlEnabled(
    inScope = inScope,
    saving = false,
    unavailable = state.unavailable,
    hasSaved = state.saved != null,
    supported = supported,
    scopeChecking = scopeChecking,
  )
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopIconDimmingStatus(state, runtime, inScope, isDarkMode, now, version, scopeChecking),
    state.pending ?: state.saved,
    refreshes[5],
  )

  var sliderDraftPercent by remember { mutableStateOf<Int?>(null) }
  LaunchedEffect(effectiveChoice.brightnessPercent, state.saving) {
    if (!state.saving && sliderDraftPercent == effectiveChoice.brightnessPercent) {
      sliderDraftPercent = null
    }
  }
  LaunchedEffect(sliderDraftPercent) {
    val target = sliderDraftPercent ?: return@LaunchedEffect
    delay(120)
    if (target != effectiveChoice.brightnessPercent || state.failed) {
      model.launcherIconDimming.save(effectiveChoice.copy(brightnessPercent = target))
    }
  }
  val sliderPercent = (sliderDraftPercent ?: effectiveChoice.normalizedPercent).coerceIn(
    LauncherIconDimmingPreferences.MIN_BRIGHTNESS,
    LauncherIconDimmingPreferences.MAX_BRIGHTNESS,
  )

  val quickNav = LocalKeiHomeQuickNav.current
  val packLinkTitle = stringResource(R.string.launcher_icon_dimming_link_packs_title)
  val packLinkSummary = stringResource(R.string.launcher_icon_dimming_link_packs_summary)
  val links = remember(quickNav, packLinkTitle, packLinkSummary) {
    listOf(
      Os4ExplanationLink(
        title = packLinkTitle,
        summary = packLinkSummary,
        tag = "desktop.dark-mode.icon-dimming.link-packs",
        onClick = quickNav.openIconPacks,
      ),
    )
  }

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.launcher_icon_dimming_title),
        summary = when {
          framework.readFailed -> stringResource(R.string.theme_effects_read_failed)
          scopeChecking -> stringResource(R.string.scope_loading)
          !inScope -> stringResource(R.string.launcher_icon_dimming_scope)
          supported == false -> stringResource(R.string.launcher_icon_dimming_unavailable)
          else -> stringResource(R.string.launcher_icon_dimming_summary)
        },
        explanation = stringResource(R.string.launcher_icon_dimming_help),
        checked = effectiveChoice.enabled,
        enabled = controlsEnabled && !state.saving,
        tag = "desktop.dark-mode.icon-dimming",
        links = links,
        onCheckedChange = { enabled ->
          sliderDraftPercent = null
          model.launcherIconDimming.save(effectiveChoice.copy(enabled = enabled))
        },
      )
      Os4AnimatedVisibility(
        visible = inScope && supported != false && effectiveChoice.enabled,
        label = "launcher-icon-dimming-controls",
      ) {
        Column {
          Os4InsetDivider(start = 16.dp)
          SliderPreference(
            value = sliderPercent.toFloat(),
            valueRange = LauncherIconDimmingPreferences.MIN_BRIGHTNESS.toFloat()..
              LauncherIconDimmingPreferences.MAX_BRIGHTNESS.toFloat(),
            title = stringResource(R.string.launcher_icon_dimming_brightness_title),
            valueText = stringResource(R.string.launcher_icon_dimming_brightness_percent, sliderPercent),
            enabled = controlsEnabled,
            onValueChange = { raw ->
              sliderDraftPercent = raw.roundToInt().coerceIn(
                LauncherIconDimmingPreferences.MIN_BRIGHTNESS,
                LauncherIconDimmingPreferences.MAX_BRIGHTNESS,
              )
            },
            modifier = Modifier.testTag("desktop.dark-mode.icon-dimming.brightness"),
          )
          if (!isDarkMode) {
            Text(
              stringResource(R.string.launcher_icon_dimming_daytime_note),
              modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
          if (appPreferences.darkIconDimming) {
            Text(
              stringResource(R.string.launcher_icon_dimming_pack_overlap_note),
              modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.primary,
            )
          }
        }
      }
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.launcher_label_badge_dimming_title),
        summary = stringResource(if (labelBadgeSupport == false) R.string.launcher_label_badge_dimming_unavailable
          else R.string.launcher_label_badge_dimming_summary),
        explanation = stringResource(R.string.launcher_label_badge_dimming_help),
        checked = effectiveChoice.dimLabelsAndBadges,
        enabled = !state.saving && (labelBadgeSupport == true && controlsEnabled ||
          labelBadgeSupport == false && effectiveChoice.dimLabelsAndBadges && inScope && state.saved != null),
        tag = "desktop.dark-mode.label-badge-dimming",
        onCheckedChange = { model.launcherIconDimming.save(effectiveChoice.copy(dimLabelsAndBadges = it)) },
      )
      DesktopSettingProgress(status, tag = "desktop.feature.icon-dimming.progress")
      Os4AnimatedVisibility(visible = state.failed && inScope, label = "launcher-icon-dimming-retry") {
        BasicComponent(
          title = stringResource(R.string.launcher_labels_retry),
          enabled = !scopeChecking && !state.saving && (state.pending == null || supported != false),
          onClick = {
            state.pending?.let(model.launcherIconDimming::save) ?: run { model.readLauncherIconDimmingSettings() }
          },
        )
      }
    }
  }
}
