package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.LauncherLabelMode
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.SmallTitle

private fun updateAppearanceBit(options: Int, shift: Int, mask: Int, selected: Int): Int =
  (options and (mask shl shift).inv()) or (selected shl shift)

@Composable
internal fun LauncherLabelSettingsCard(model: HomeViewModel, grouped: Boolean = false) {
  val state by model.launcherLabels.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.LABELS)
  val appearanceSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.APPEARANCE) == true
  val independentTitlesSupported = appearanceSupported &&
    desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.INDEPENDENT_TITLES) == true
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopLabelStatus(state, runtime, inScope, now, version, scopeChecking),
    (state.pending ?: state.saved) to (state.pendingOptions ?: state.options), refreshes[5])
  val enabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking)
  val options = state.pendingOptions ?: state.options
  val system = DropdownItem(text = stringResource(R.string.launcher_labels_native))
  val colors = listOf(
    system,
    DropdownItem(text = stringResource(R.string.appearance_light)),
    DropdownItem(text = stringResource(R.string.appearance_dark)),
  )
  val shadows = listOf(system, DropdownItem(text = stringResource(R.string.appearance_no_shadow)))
  fun saveOption(shift: Int, mask: Int, selected: Int) {
    model.launcherLabels.saveAppearance(updateAppearanceBit(options, shift, mask, selected))
  }
  val onRetry: () -> Unit = {
    val retryMode = state.pending
    val retryOptions = state.pendingOptions
    if (retryMode == null && retryOptions == null) {
      model.readLauncherLabelSettings()
    } else {
      retryMode?.let(model.launcherLabels::save)
      retryOptions?.let(model.launcherLabels::saveAppearance)
    }
  }
  val retryEnabled = !scopeChecking && !state.saving &&
    ((state.pending == null && state.pendingOptions == null) || supported != false)

  if (grouped && independentTitlesSupported) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(stringResource(R.string.appearance_app_labels_group), modifier = Modifier.semantics { heading() })
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.launcher_labels_title),
          summary = stringResource(R.string.launcher_labels_summary),
          items = listOf(R.string.launcher_labels_native, R.string.launcher_labels_marquee, R.string.launcher_labels_two_lines)
            .map { DropdownItem(text = stringResource(it)) },
          selectedIndex = (state.pending ?: state.saved ?: LauncherLabelMode.NATIVE).ordinal,
          enabled = enabled,
          onSelectedIndexChange = { model.launcherLabels.save(LauncherLabelMode.entries[it]) },
          modifier = Modifier.testTag("launcher-labels.mode"),
        )
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_title_color),
          summary = stringResource(R.string.appearance_title_help),
          items = colors,
          selectedIndex = options and 3,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(0, 3, it) },
          modifier = Modifier.testTag("launcher-labels.app-color"),
        )
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_app_shadow),
          summary = stringResource(R.string.appearance_shadow_help),
          items = shadows,
          selectedIndex = options shr 6 and 1,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(6, 1, it) },
          modifier = Modifier.testTag("launcher-labels.app-shadow"),
        )
      }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(stringResource(R.string.appearance_folder_labels_group), modifier = Modifier.semantics { heading() })
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_folder_color),
          summary = stringResource(R.string.appearance_title_help),
          items = colors,
          selectedIndex = options shr 4 and 3,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(4, 3, it) },
          modifier = Modifier.testTag("launcher-labels.folder-color"),
        )
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_folder_shadow),
          summary = stringResource(R.string.appearance_shadow_help),
          items = shadows,
          selectedIndex = options shr 7 and 1,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(7, 1, it) },
          modifier = Modifier.testTag("launcher-labels.folder-shadow"),
        )
        DesktopSettingProgress(status, tag = "desktop.feature.labels.progress")
        Os4AnimatedVisibility(visible = state.failed && inScope, label = "launcher-labels-retry") {
          BasicComponent(
            title = stringResource(R.string.launcher_labels_retry),
            enabled = retryEnabled,
            onClick = onRetry,
          )
        }
      }
    }
    return
  }

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    OverlaySpinnerPreference(
      title = stringResource(R.string.launcher_labels_title),
      summary = stringResource(R.string.launcher_labels_summary),
      items = listOf(R.string.launcher_labels_native, R.string.launcher_labels_marquee, R.string.launcher_labels_two_lines)
        .map { DropdownItem(text = stringResource(it)) },
      selectedIndex = (state.pending ?: state.saved ?: LauncherLabelMode.NATIVE).ordinal,
      enabled = enabled,
      onSelectedIndexChange = { model.launcherLabels.save(LauncherLabelMode.entries[it]) },
      modifier = Modifier.testTag("launcher-labels.mode"),
    )
    if (appearanceSupported) {
      OverlaySpinnerPreference(
        title = stringResource(R.string.appearance_title_color),
        summary = stringResource(R.string.appearance_title_help),
        items = colors,
        selectedIndex = options and 3,
        enabled = enabled,
        onSelectedIndexChange = { saveOption(0, 3, it) },
        modifier = Modifier.testTag("launcher-labels.app-color"),
      )
      if (independentTitlesSupported) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_app_shadow),
          summary = stringResource(R.string.appearance_shadow_help),
          items = shadows,
          selectedIndex = options shr 6 and 1,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(6, 1, it) },
          modifier = Modifier.testTag("launcher-labels.app-shadow"),
        )
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_folder_color),
          summary = stringResource(R.string.appearance_title_help),
          items = colors,
          selectedIndex = options shr 4 and 3,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(4, 3, it) },
          modifier = Modifier.testTag("launcher-labels.folder-color"),
        )
        OverlaySpinnerPreference(
          title = stringResource(R.string.appearance_folder_shadow),
          summary = stringResource(R.string.appearance_shadow_help),
          items = shadows,
          selectedIndex = options shr 7 and 1,
          enabled = enabled,
          onSelectedIndexChange = { saveOption(7, 1, it) },
          modifier = Modifier.testTag("launcher-labels.folder-shadow"),
        )
      }
    }
    DesktopSettingProgress(status, tag = "desktop.feature.labels.progress")
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "launcher-labels-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = retryEnabled,
        onClick = onRetry,
      )
    }
  }
}

@Composable
internal fun LauncherIconShapeSettingsCard(model: HomeViewModel) {
  val state by model.launcherLabels.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.APPEARANCE)
  val options = state.pendingOptions ?: state.options
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopIconShapeStatus(state, runtime, inScope, now, version, scopeChecking),
    options and ICON_SHAPE_OPTIONS_MASK,
    refreshes[5],
  )
  val enabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking)
  val system = DropdownItem(text = stringResource(R.string.launcher_labels_native))
  val adaptiveSummaryRes = if (!scopeChecking && supported == false) {
    R.string.appearance_icon_shape_unavailable
  } else {
    R.string.appearance_adaptive_help
  }
  fun saveOption(shift: Int, mask: Int, selected: Int) {
    model.launcherLabels.saveAppearance(updateAppearanceBit(options, shift, mask, selected))
  }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    OverlaySpinnerPreference(
      title = stringResource(R.string.appearance_adaptive),
      summary = stringResource(adaptiveSummaryRes),
      items = listOf(system, DropdownItem(text = stringResource(R.string.appearance_default_mask))),
      selectedIndex = options shr 2 and 1,
      enabled = enabled,
      onSelectedIndexChange = { saveOption(2, 1, it) },
      modifier = Modifier.testTag("icon-shape.adaptive"),
    )
    OverlaySpinnerPreference(
      title = stringResource(R.string.appearance_big),
      summary = stringResource(R.string.appearance_big_help),
      items = listOf(system, DropdownItem(text = stringResource(R.string.appearance_keep_shape))),
      selectedIndex = options shr 3 and 1,
      enabled = enabled,
      onSelectedIndexChange = { saveOption(3, 1, it) },
      modifier = Modifier.testTag("icon-shape.big"),
    )
    DesktopSettingProgress(status, Modifier.testTag("desktop.feature.icon-shape.progress"))
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "icon-shape-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = !scopeChecking && !state.saving && (state.pendingOptions == null || supported != false),
        onClick = {
          state.pendingOptions?.let(model.launcherLabels::saveAppearance) ?: model.readLauncherLabelSettings()
        },
      )
    }
  }
}
