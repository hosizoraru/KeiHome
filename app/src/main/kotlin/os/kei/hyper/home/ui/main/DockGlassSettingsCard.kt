package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlin.math.roundToInt
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.DockGlassChoice
import os.kei.hyper.home.data.DockGlassCornerStyle
import os.kei.hyper.home.data.DockGlassOptions
import os.kei.hyper.home.data.PadDockMarginBottom
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.data.PadDockPillPadding
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val DockGlassCornerStyle.labelResource: Int get() = when (this) {
  DockGlassCornerStyle.ROUNDED -> R.string.dock_glass_corner_rounded
  DockGlassCornerStyle.RECENTS -> R.string.dock_glass_corner_recents
  DockGlassCornerStyle.PAD -> R.string.dock_glass_corner_pad
  DockGlassCornerStyle.CONCENTRIC -> R.string.dock_glass_corner_concentric
  DockGlassCornerStyle.CUSTOM -> R.string.dock_glass_corner_custom
}

internal val DockGlassCornerStyle.shortLabelResource: Int get() = when (this) {
  DockGlassCornerStyle.ROUNDED -> R.string.dock_glass_corner_rounded_short
  DockGlassCornerStyle.RECENTS -> R.string.dock_glass_corner_recents_short
  DockGlassCornerStyle.PAD -> R.string.dock_glass_corner_pad_short
  DockGlassCornerStyle.CONCENTRIC -> R.string.dock_glass_corner_concentric_short
  DockGlassCornerStyle.CUSTOM -> R.string.dock_glass_corner_custom_short
}

private enum class DockEditedField { STYLE, CORNER, PADDING, HORIZONTAL_PADDING, OFFSET, RADIUS, RESET }

@Composable
internal fun DockSectionContent(
  model: HomeViewModel,
  modifier: Modifier = Modifier,
  includeGlassMaterial: Boolean = true,
  includePadRecents: Boolean = true,
  onOpenFloatingTrigger: (() -> Unit)? = null,
) {
  val context = LocalContext.current
  val quickNav = LocalKeiHomeQuickNav.current
  val openFloatingTrigger = onOpenFloatingTrigger ?: quickNav.openFloatingDockTriggerZone
  val dockState by model.dockGlass.state.collectAsStateWithLifecycle()
  val padState by model.padDock.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val restarting by model.launcherRestarting.collectAsStateWithLifecycle()
  val restartFailed by model.launcherRestartFailed.collectAsStateWithLifecycle()
  var showGeometrySheet by rememberSaveable { mutableStateOf(false) }

  val inScope = framework.dockGlassInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val dockChoice = dockState.pending ?: dockState.saved
  val padChoice = padState.pending ?: padState.saved
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)

  val dockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK)
  val layoutSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK_LAYOUT)
  val horizontalPaddingSupported =
    desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING)
  val padDockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK)
  val padDockFloatingSupported =
    desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK_FLOATING)

  val isTabletDevice = remember { isTabletLauncherDevice() }
  val isTabletLauncher = isTabletDockLauncher(
    tabletDevice = isTabletDevice,
    scopeChecking = scopeChecking,
    dockSupported = dockSupported,
    padDockSupported = padDockSupported,
    launcherNeedsRestart = launcherNeedsRestart,
  )
  val runningPadActive = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() == true

  val selectedMode = when {
    padChoice?.enabled == true -> DockMode.PAD_DOCK
    dockChoice?.enabled == true -> DockMode.GLASS_PLATE
    else -> DockMode.NATIVE
  }
  val modeSaving = dockState.saving || padState.saving
  val modeUnavailable = dockState.unavailable && padState.unavailable
  val modeLoaded = (dockState.saved != null || dockState.unavailable) &&
    (padState.saved != null || padState.unavailable)
  val modeEnabled = inScope && !scopeChecking && !restarting && !modeSaving && !modeUnavailable && modeLoaded &&
    (dockSupported != false || padDockSupported != false || launcherNeedsRestart)

  val restartReason = padDockRestartReason(
    padState.saved, runtime, now, version, launcherNeedsRestart, isTabletDevice = isTabletDevice,
  )
  val restartNeeded = restartReason != PadDockRestartReason.NONE
  var lastRestartReason by remember { mutableStateOf(restartReason) }
  if (restartReason != PadDockRestartReason.NONE) lastRestartReason = restartReason
  val displayRestartReason = if (restartReason != PadDockRestartReason.NONE) restartReason else lastRestartReason
  val confirmedBootState = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() != null
  LaunchedEffect(restartNeeded, restarting, confirmedBootState) {
    if (!restartNeeded && !restarting && confirmedBootState) model.clearLauncherRestartFailure()
  }
  LaunchedEffect(selectedMode) {
    if (selectedMode != DockMode.GLASS_PLATE) showGeometrySheet = false
  }

  val dockStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopDockStatus(dockState, runtime, inScope, now, version, scopeChecking),
    dockChoice, refreshes[5],
  )
  val padStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopPadDockStatus(
      padState, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart, isTabletDevice = isTabletDevice,
    ),
    padChoice, refreshes[5],
  )
  val activeModeStatus = when {
    selectedMode == DockMode.PAD_DOCK || restartNeeded -> padStatus
    else -> dockStatus
  }
  val padLiveEditActive = selectedMode == DockMode.PAD_DOCK && !restartNeeded &&
    (padState.pending == null || padState.pending?.enabled == padState.saved?.enabled)

  Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    if (!isTabletLauncher) {
      val modeItems = listOf(
        DropdownItem(
          text = stringResource(R.string.dock_mode_native),
          enabled = true,
        ),
        DropdownItem(
          text = stringResource(R.string.dock_mode_glass_plate),
          enabled = dockSupported != false,
        ),
        DropdownItem(
          text = stringResource(R.string.dock_mode_pad),
          enabled = padDockSupported != false || launcherNeedsRestart,
        ),
      )
      val modeSummary = when (selectedMode) {
        DockMode.NATIVE -> stringResource(R.string.dock_mode_native_summary)
        DockMode.GLASS_PLATE -> stringResource(
          if (runningPadActive) R.string.dock_mode_glass_plate_restart_summary
          else R.string.dock_mode_glass_plate_summary,
        )
        DockMode.PAD_DOCK -> if (!scopeChecking && padDockSupported == false && !launcherNeedsRestart) {
          stringResource(R.string.dock_mode_pad_unavailable)
        } else {
          stringResource(R.string.dock_mode_pad_summary)
        }
      }
      val restartSummaryRes = padDockRestartSummaryRes(displayRestartReason, restartFailed)
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.dock_mode_title),
          summary = modeSummary,
          items = modeItems,
          selectedIndex = selectedMode.ordinal,
          enabled = modeEnabled,
          onSelectedIndexChange = { index ->
            DockMode.entries.getOrNull(index)?.let { target ->
              if (target != selectedMode) model.selectDockMode(target)
            }
          },
          modifier = Modifier.testTag("dock-glass.switch"),
        )
        if (!padLiveEditActive) {
          DesktopSettingProgress(activeModeStatus, tag = "desktop.feature.dock.progress")
        }

        Os4AnimatedVisibility(
          visible = (restartNeeded || restarting || restartFailed) && inScope,
          label = "dock-restart-banner",
        ) {
          DockRestartBanner(
            summaryRes = restartSummaryRes,
            restarting = restarting,
            restartFailed = restartFailed,
            actionEnabled = !restarting && !modeSaving,
            onRestart = model::restartLauncherForDock,
            onOpenAppInfo = { openLauncherAppInfo(context) },
          )
        }

        Os4AnimatedVisibility(visible = (dockState.failed || padState.failed) && inScope, label = "dock-mode-retry") {
          Column {
            Os4InsetDivider(start = 16.dp)
            BasicComponent(
              title = stringResource(R.string.launcher_labels_retry),
              enabled = !scopeChecking && !restarting && !modeSaving,
              onClick = {
                if (dockState.failed) {
                  dockState.pending?.let(model.dockGlass::save) ?: model.readDockGlassSettings()
                }
                if (padState.failed) {
                  padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
                }
              },
            )
          }
        }
      }

      // Dynamic configuration area for Soft Glass Plate -> opens MIUIX GlassBottomSheet for sliders.
      Os4AnimatedVisibility(visible = selectedMode == DockMode.GLASS_PLATE, label = "dock-glass-plate-section") {
        val controlsEnabled = !restarting && desktopControlEnabled(
          inScope, dockState.saving, dockState.unavailable, dockState.saved != null, dockSupported, scopeChecking,
        )
        val geometrySummary = dockChoice?.let { formatDockGeometrySummary(it) }
          ?: stringResource(R.string.dock_glass_corner_summary)
        val geometryPress = rememberOs4PressSource()
        Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
          BasicComponent(
            title = stringResource(R.string.dock_geometry_entry_title),
            summary = geometrySummary,
            enabled = controlsEnabled || dockChoice != null,
            holdDownState = showGeometrySheet,
            interactionSource = geometryPress,
            endActions = { Os4TrailingChevron() },
            onClick = { showGeometrySheet = true },
            modifier = Modifier.testTag("dock-glass.geometry.open").glassPress(geometryPress),
          )
        }
      }

      // Dynamic configuration area for Pad-style Dock: boot-latched Floating Dock separated from live options.
      Os4AnimatedVisibility(visible = selectedMode == DockMode.PAD_DOCK, label = "pad-dock-section") {
        val padControlsEnabled = !restarting && desktopControlEnabled(
          inScope, padState.saving, padState.unavailable, padState.saved != null,
          if (launcherNeedsRestart) null else padDockSupported, scopeChecking,
        )
        val recentLabels = (0..PadDockOptions.MAX_RECENT_COUNT).map {
          padDockRecentCountLabel(it)
        }
        val paddingOptions = listOf(
          PadDockPillPadding.COMPACT to stringResource(R.string.pad_dock_padding_compact),
          PadDockPillPadding.STANDARD to stringResource(R.string.pad_dock_padding_standard),
          PadDockPillPadding.SPACIOUS to stringResource(R.string.pad_dock_padding_spacious),
          PadDockPillPadding.SYSTEM to stringResource(R.string.pad_dock_padding_system),
        )
        val currentPadding = padChoice?.pillPadding ?: PadDockPillPadding.STANDARD
        val marginOptions = listOf(
          PadDockMarginBottom.LOWER_8 to stringResource(R.string.pad_dock_margin_offset_dp, -8),
          PadDockMarginBottom.LOWER_4 to stringResource(R.string.pad_dock_margin_offset_dp, -4),
          PadDockMarginBottom.SYSTEM to stringResource(R.string.pad_dock_margin_system),
          PadDockMarginBottom.RAISE_4 to stringResource(R.string.pad_dock_margin_offset_pos_dp, 4),
          PadDockMarginBottom.RAISE_8 to stringResource(R.string.pad_dock_margin_offset_pos_dp, 8),
          PadDockMarginBottom.RAISE_12 to stringResource(R.string.pad_dock_margin_offset_pos_dp, 12),
          PadDockMarginBottom.RAISE_16 to stringResource(R.string.pad_dock_margin_offset_pos_dp, 16),
          PadDockMarginBottom.RAISE_20 to stringResource(R.string.pad_dock_margin_offset_pos_dp, 20),
        )
        val currentMargin = padChoice?.marginBottom ?: PadDockMarginBottom.SYSTEM
        val floatingAvailable = padDockFloatingSupported != false || launcherNeedsRestart
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
            SwitchPreference(
              title = stringResource(R.string.pad_dock_floating_title),
              summary = stringResource(
                if (!scopeChecking && !floatingAvailable) R.string.pad_dock_floating_unavailable
                else R.string.pad_dock_floating_summary,
              ),
              checked = padChoice?.floatingDock == true,
              enabled = padControlsEnabled && floatingAvailable,
              onCheckedChange = model::setPadDockFloating,
              modifier = Modifier.testTag("pad-dock.floating-dock"),
            )
            Os4AnimatedVisibility(
              visible = padChoice?.floatingDock == true,
              label = "pad-dock-floating-trigger-entry",
            ) {
              val triggerPress = rememberOs4PressSource()
              val triggerEnabled = padControlsEnabled && floatingAvailable
              val triggerSummary = padChoice?.let {
                formatFloatingTriggerEntrySummary(
                  it.floatingTriggerPortraitMask,
                  it.floatingTriggerLandscapeMask,
                )
              } ?: stringResource(R.string.pad_dock_floating_trigger_summary)
              Column {
                Os4InsetDivider(start = 16.dp)
                BasicComponent(
                  title = stringResource(R.string.pad_dock_floating_trigger_title),
                  summary = triggerSummary,
                  enabled = triggerEnabled,
                  interactionSource = triggerPress,
                  endActions = { Os4TrailingChevron() },
                  onClick = openFloatingTrigger,
                  modifier = Modifier
                    .testTag("pad-dock.floating-trigger.open")
                    .glassPress(triggerPress, triggerEnabled),
                )
              }
            }
          }
          Card(Modifier.fillMaxWidth().os4ContentSize().testTag("pad-dock.settings"), insideMargin = PaddingValues(0.dp)) {
            OverlaySpinnerPreference(
              title = stringResource(R.string.pad_dock_recent_title),
              summary = stringResource(R.string.pad_dock_recent_summary),
              items = recentLabels.map { DropdownItem(text = it) },
              selectedIndex = (padChoice?.recentCount ?: PadDockOptions.DEFAULT_RECENT_COUNT)
                .coerceIn(0, PadDockOptions.MAX_RECENT_COUNT),
              enabled = padControlsEnabled,
              onSelectedIndexChange = { index ->
                if (padControlsEnabled && index in 0..PadDockOptions.MAX_RECENT_COUNT && index != padChoice?.recentCount) {
                  model.padDock.setRecentCount(index)
                }
              },
              modifier = Modifier.testTag("pad-dock.recent-count"),
            )
            Os4InsetDivider(start = 16.dp)
            SwitchPreference(
              title = stringResource(R.string.pad_dock_empty_fallback_title),
              summary = stringResource(R.string.pad_dock_empty_fallback_summary),
              checked = padChoice?.emptyRecentFallback == true,
              enabled = padControlsEnabled,
              onCheckedChange = model.padDock::setEmptyRecentFallback,
              modifier = Modifier.testTag("pad-dock.empty-fallback"),
            )
            Os4InsetDivider(start = 16.dp)
            OverlaySpinnerPreference(
              title = stringResource(R.string.pad_dock_padding_title),
              summary = stringResource(R.string.pad_dock_padding_summary),
              items = paddingOptions.map { DropdownItem(text = it.second) },
              selectedIndex = paddingOptions.indexOfFirst { it.first == currentPadding }.coerceAtLeast(0),
              enabled = padControlsEnabled,
              onSelectedIndexChange = { index ->
                if (padControlsEnabled) {
                  paddingOptions.getOrNull(index)?.first?.let(model.padDock::setPillPadding)
                }
              },
              modifier = Modifier.testTag("pad-dock.pill-padding"),
            )
            Os4InsetDivider(start = 16.dp)
            OverlaySpinnerPreference(
              title = stringResource(R.string.pad_dock_margin_title),
              summary = stringResource(R.string.pad_dock_margin_summary),
              items = marginOptions.map { DropdownItem(text = it.second) },
              selectedIndex = marginOptions.indexOfFirst { it.first == currentMargin }.coerceAtLeast(0),
              enabled = padControlsEnabled,
              onSelectedIndexChange = { index ->
                if (padControlsEnabled) {
                  marginOptions.getOrNull(index)?.first?.let(model.padDock::setMarginBottom)
                }
              },
              modifier = Modifier.testTag("pad-dock.margin-bottom"),
            )
            Os4InsetDivider(start = 16.dp)
            SwitchPreference(
              title = stringResource(R.string.pad_dock_search_title),
              summary = stringResource(R.string.pad_dock_search_summary),
              checked = padChoice?.showSearchIcon == true,
              enabled = padControlsEnabled,
              onCheckedChange = model.padDock::setShowSearchIcon,
              modifier = Modifier.testTag("pad-dock.search-icon"),
            )
            Os4InsetDivider(start = 16.dp)
            SwitchPreference(
              title = stringResource(R.string.pad_dock_xiaoai_title),
              summary = stringResource(R.string.pad_dock_xiaoai_summary),
              checked = padChoice?.showXiaoaiIcon == true,
              enabled = padControlsEnabled,
              onCheckedChange = model.padDock::setShowXiaoaiIcon,
              modifier = Modifier.testTag("pad-dock.xiaoai-icon"),
            )
            if (padLiveEditActive) {
              DesktopSettingProgress(padStatus, tag = "desktop.feature.pad-dock.progress")
            }
          }
        }
      }

      if (includePadRecents) {
        PadRecentsSettingsCard(model)
      }
    } else if (isTabletDevice) {
      val tabletRecentEnabled = !restarting && desktopControlEnabled(
        inScope, padState.saving, padState.unavailable, padState.saved != null,
        if (launcherNeedsRestart) null else padDockSupported, scopeChecking,
      )
      val recentAvailable = padDockSupported != false || launcherNeedsRestart
      val recentLabels = (0..PadDockOptions.MAX_RECENT_COUNT).map {
        padDockRecentCountLabel(it, highlightDefault = true)
      }
      val selectedRecent = (padChoice?.recentCount ?: PadDockOptions.DEFAULT_RECENT_COUNT)
        .coerceIn(0, PadDockOptions.MAX_RECENT_COUNT)
      Card(Modifier.fillMaxWidth().os4ContentSize().testTag("pad-dock.settings"), insideMargin = PaddingValues(0.dp)) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.pad_dock_recent_title),
          summary = stringResource(
            if (!scopeChecking && !recentAvailable) R.string.pad_dock_recent_unavailable
            else R.string.pad_dock_recent_summary,
          ),
          items = recentLabels.map { DropdownItem(text = it) },
          selectedIndex = selectedRecent,
          enabled = tabletRecentEnabled && recentAvailable,
          onSelectedIndexChange = { index ->
            if (tabletRecentEnabled && index in 0..PadDockOptions.MAX_RECENT_COUNT && index != padChoice?.recentCount) {
              model.padDock.setRecentCount(index)
            }
          },
          modifier = Modifier.testTag("pad-dock.recent-count"),
        )
        DesktopSettingProgress(padStatus, tag = "desktop.feature.pad-dock.progress")

        Os4AnimatedVisibility(
          visible = (restartNeeded || restarting || restartFailed) && inScope,
          label = "dock-restart-banner",
        ) {
          DockRestartBanner(
            summaryRes = if (restartFailed) R.string.dock_restart_failed else R.string.dock_restart_summary_update,
            restarting = restarting,
            restartFailed = restartFailed,
            actionEnabled = !restarting && !padState.saving,
            onRestart = model::restartLauncherForDock,
            onOpenAppInfo = { openLauncherAppInfo(context) },
          )
        }

        Os4AnimatedVisibility(visible = padState.failed && inScope, label = "tablet-pad-dock-retry") {
          Column {
            Os4InsetDivider(start = 16.dp)
            BasicComponent(
              title = stringResource(R.string.launcher_labels_retry),
              enabled = !scopeChecking && !restarting && !padState.saving,
              onClick = {
                padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
              },
            )
          }
        }
      }
    }

    // Show Dock Glass Material whenever a glass surface is active, pending exit from Pad Dock, on tablets, or loading.
    if (includeGlassMaterial) {
      val showGlassMaterial = isTabletLauncher || !modeLoaded || selectedMode != DockMode.NATIVE || runningPadActive
      Os4AnimatedVisibility(visible = showGlassMaterial, label = "dock-glass-material-section") {
        LauncherGlassSettingsCard(model)
      }
    }
  }

  DockGeometrySheet(
    show = showGeometrySheet && selectedMode == DockMode.GLASS_PLATE,
    onDismiss = { showGeometrySheet = false },
    model = model,
    choice = dockChoice,
    supported = dockSupported,
    layoutSupported = layoutSupported,
    horizontalPaddingSupported = horizontalPaddingSupported,
    controlsEnabled = !restarting && desktopControlEnabled(
      inScope, saving = false, dockState.unavailable, dockState.saved != null, dockSupported, scopeChecking,
    ),
    status = dockStatus,
    scopeChecking = scopeChecking,
    inScope = inScope,
    failed = dockState.failed,
    saving = dockState.saving,
    onRetry = {
      dockState.pending?.let(model.dockGlass::save) ?: model.readDockGlassSettings()
    },
  )
}

@Composable
internal fun padDockRecentCountLabel(count: Int, highlightDefault: Boolean = false): String = when {
  count <= 0 -> stringResource(R.string.pad_dock_recent_off)
  count == 1 -> stringResource(R.string.pad_dock_recent_count_one)
  highlightDefault && count == PadDockOptions.DEFAULT_RECENT_COUNT ->
    stringResource(R.string.pad_dock_recent_default)
  else -> stringResource(R.string.pad_dock_recent_count, count)
}

internal fun padDockRestartSummaryRes(reason: PadDockRestartReason, failed: Boolean): Int = when {
  failed -> R.string.dock_restart_failed
  reason == PadDockRestartReason.MODULE_UPDATE -> R.string.dock_restart_summary_update
  reason == PadDockRestartReason.FLOATING_DOCK -> R.string.dock_restart_summary_floating
  else -> R.string.dock_restart_summary_pad
}

@Composable
internal fun DockRestartBanner(
  summaryRes: Int,
  restarting: Boolean,
  restartFailed: Boolean,
  actionEnabled: Boolean,
  onRestart: () -> Unit,
  onOpenAppInfo: () -> Unit,
) {
  Column {
    Os4InsetDivider(start = 16.dp)
    BasicComponent(
      title = stringResource(R.string.dock_restart_title),
      summary = stringResource(summaryRes),
      summaryColor = if (restartFailed) {
        BasicComponentDefaults.summaryColor(color = MiuixTheme.colorScheme.error)
      } else {
        BasicComponentDefaults.summaryColor()
      },
      bottomAction = {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          TextButton(
            text = stringResource(if (restarting) R.string.dock_restart_busy else R.string.dock_restart_action),
            onClick = onRestart,
            enabled = actionEnabled,
            colors = ButtonDefaults.textButtonColorsPrimary(),
            modifier = Modifier.weight(1f).testTag("dock.restart-launcher"),
          )
          if (restartFailed) {
            TextButton(
              text = stringResource(R.string.dock_restart_open_app_info),
              onClick = onOpenAppInfo,
              enabled = !restarting,
              modifier = Modifier.weight(1f).testTag("dock.restart-launcher.app-info"),
            )
          }
        }
      },
    )
  }
}

@Composable
private fun DockGeometrySheet(
  show: Boolean,
  onDismiss: () -> Unit,
  model: HomeViewModel,
  choice: DockGlassChoice?,
  supported: Boolean?,
  layoutSupported: Boolean?,
  horizontalPaddingSupported: Boolean?,
  controlsEnabled: Boolean,
  status: DesktopFeatureStatus,
  scopeChecking: Boolean,
  inScope: Boolean,
  failed: Boolean,
  saving: Boolean,
  onRetry: () -> Unit,
) {
  var lastEdited by remember { mutableStateOf<DockEditedField?>(null) }
  val dockControls = desktopDockControls(choice, controlsEnabled, layoutSupported)
  val styles = listOf(
    DockGlassCornerStyle.PAD,
    DockGlassCornerStyle.RECENTS,
    DockGlassCornerStyle.ROUNDED,
    DockGlassCornerStyle.CONCENTRIC,
    DockGlassCornerStyle.CUSTOM,
  )
  val cornerSummary = when (choice?.cornerStyle) {
    DockGlassCornerStyle.RECENTS -> R.string.dock_glass_corner_recents_summary
    DockGlassCornerStyle.ROUNDED -> R.string.dock_glass_corner_rounded_summary
    DockGlassCornerStyle.PAD -> R.string.dock_glass_corner_pad_summary
    DockGlassCornerStyle.CONCENTRIC -> R.string.dock_glass_corner_concentric_summary
    DockGlassCornerStyle.CUSTOM -> R.string.dock_glass_corner_custom_summary
    null -> R.string.dock_glass_corner_summary
  }
  val layoutHint = if (!scopeChecking && supported == true && layoutSupported == false) {
    "\n" + stringResource(R.string.dock_glass_layout_unavailable)
  } else ""

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismiss,
    title = stringResource(R.string.dock_geometry_sheet_title),
    insideMargin = GlassBottomSheetDefaults.InsideMargin,
    startAction = {
      IconButton(onClick = onDismiss) {
        Icon(
          rememberSymbolPainter(MiuixIcons.Symbol.Close1, defaultSize = 24.dp),
          contentDescription = stringResource(R.string.dock_geometry_close),
        )
      }
    },
  ) {
    GlassCard(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
      OverlaySpinnerPreference(
        title = stringResource(R.string.dock_glass_corner_title),
        summary = stringResource(cornerSummary) + layoutHint,
        items = styles.map {
          DropdownItem(
            text = stringResource(it.labelResource),
            enabled = desktopDockCornerStyleSupported(it, layoutSupported),
          )
        },
        selectedIndex = styles.indexOf(choice?.cornerStyle ?: DockGlassCornerStyle.PAD).coerceAtLeast(0),
        enabled = dockControls.cornerChooser,
        onSelectedIndexChange = { index ->
          if (dockControls.cornerChooser && choice != null) {
            styles.getOrNull(index)?.let { style ->
              desktopDockCornerSelection(choice, style, layoutSupported)?.let { selection ->
                lastEdited = DockEditedField.CORNER
                model.dockGlass.save(selection)
              }
            }
          }
        },
        modifier = Modifier.testTag("dock-glass.corner-style"),
      )
      DockOptionProgress(DockEditedField.CORNER, lastEdited, status)
      Os4InsetDivider(start = 16.dp)
      DockGeometrySlider(
        value = choice?.verticalPaddingDp ?: DockGlassChoice.DEFAULT_VERTICAL_PADDING_DP,
        range = 0..32,
        title = stringResource(R.string.dock_glass_padding_title),
        summary = stringResource(R.string.dock_glass_padding_summary),
        enabled = dockControls.geometry,
        onCommit = {
          lastEdited = DockEditedField.PADDING
          model.dockGlass.setVerticalPadding(it)
        },
        modifier = Modifier.testTag("dock-glass.vertical-padding"),
      )
      DockOptionProgress(DockEditedField.PADDING, lastEdited, status)
      Os4InsetDivider(start = 16.dp)
      DockGeometrySlider(
        value = choice?.horizontalPaddingDeltaDp ?: 0,
        range = DockGlassOptions.HORIZONTAL_PADDING_RANGE,
        title = stringResource(R.string.dock_glass_horizontal_padding_title),
        summary = stringResource(
          if (supported == true && horizontalPaddingSupported == false) {
            R.string.dock_glass_horizontal_padding_unavailable
          } else {
            R.string.dock_glass_horizontal_padding_summary
          },
        ),
        enabled = dockControls.geometry && horizontalPaddingSupported != false,
        signed = true,
        onCommit = {
          lastEdited = DockEditedField.HORIZONTAL_PADDING
          model.dockGlass.setHorizontalPadding(it)
        },
        modifier = Modifier.testTag("dock-glass.horizontal-padding"),
      )
      DockOptionProgress(DockEditedField.HORIZONTAL_PADDING, lastEdited, status)
      Os4InsetDivider(start = 16.dp)
      DockGeometrySlider(
        value = choice?.verticalOffsetDp ?: 0,
        range = -48..96,
        title = stringResource(R.string.dock_glass_offset_title),
        summary = stringResource(R.string.dock_glass_offset_summary),
        enabled = dockControls.geometry,
        signed = true,
        onCommit = {
          lastEdited = DockEditedField.OFFSET
          model.dockGlass.setVerticalOffset(it)
        },
        modifier = Modifier.testTag("dock-glass.vertical-offset"),
      )
      DockOptionProgress(DockEditedField.OFFSET, lastEdited, status)
      Os4AnimatedVisibility(visible = choice?.cornerStyle == DockGlassCornerStyle.CUSTOM, label = "dock-custom-radius") {
        Column {
          Os4InsetDivider(start = 16.dp)
          DockGeometrySlider(
            value = choice?.customRadiusDp ?: 24,
            range = 0..64,
            title = stringResource(R.string.dock_glass_radius_title),
            summary = stringResource(R.string.dock_glass_radius_summary),
            enabled = dockControls.geometry,
            onCommit = {
              lastEdited = DockEditedField.RADIUS
              model.dockGlass.setCustomRadius(it)
            },
            modifier = Modifier.testTag("dock-glass.custom-radius"),
          )
          DockOptionProgress(DockEditedField.RADIUS, lastEdited, status)
        }
      }
      Os4InsetDivider(start = 16.dp)
      BasicComponent(
        title = stringResource(R.string.dock_glass_reset),
        summary = stringResource(R.string.dock_glass_reset_summary) + layoutHint,
        enabled = dockControls.resetGeometry,
        onClick = {
          lastEdited = DockEditedField.RESET
          model.dockGlass.resetGeometry(layoutSupported)
        },
        modifier = Modifier.testTag("dock-glass.reset-geometry"),
      )
      DockOptionProgress(DockEditedField.RESET, lastEdited, status)
      Os4AnimatedVisibility(visible = failed && inScope, label = "dock-geometry-retry") {
        Column {
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.launcher_labels_retry),
            titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
            enabled = !scopeChecking && !saving,
            onClick = onRetry,
            modifier = Modifier.testTag("dock-glass.geometry.retry"),
          )
        }
      }
    }
  }
}

@Composable
private fun formatDockGeometrySummary(choice: DockGlassChoice): String {
  val base = if (choice.cornerStyle == DockGlassCornerStyle.CUSTOM) {
    stringResource(R.string.dock_geometry_summary_custom_radius, choice.customRadiusDp, choice.verticalPaddingDp)
  } else {
    stringResource(R.string.dock_geometry_summary_basic, stringResource(choice.cornerStyle.shortLabelResource), choice.verticalPaddingDp)
  }
  val extras = buildList {
    if (choice.horizontalPaddingDeltaDp != 0) {
      add(stringResource(R.string.dock_geometry_summary_hpad, choice.horizontalPaddingDeltaDp))
    }
    if (choice.verticalOffsetDp != 0) {
      add(stringResource(R.string.dock_geometry_summary_offset, choice.verticalOffsetDp))
    }
  }
  return if (extras.isEmpty()) base else "$base · ${extras.joinToString(" · ")}"
}

private object ProcessLauncherRestartTiming {
  @Volatile private var cachedUpdateTimeMs: Long = Long.MIN_VALUE
  val ticksPerSecond: Long by lazy {
    runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK) }.getOrDefault(100L)
  }

  fun peekLastUpdateTimeMs(): Long? = cachedUpdateTimeMs.takeIf { it != Long.MIN_VALUE }

  suspend fun loadLastUpdateTimeMs(context: android.content.Context): Long {
    cachedUpdateTimeMs.takeIf { it != Long.MIN_VALUE }?.let { return it }
    val appContext = context.applicationContext ?: context
    return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
      val resolved = runCatching {
        appContext.packageManager.getPackageInfo(appContext.packageName, 0).lastUpdateTime
      }.getOrDefault(0L)
      cachedUpdateTimeMs = resolved
      resolved
    }
  }
}

@Composable
internal fun rememberLauncherNeedsRestart(runtime: os.kei.hyper.home.status.RuntimeStatusUiState): Boolean {
  val context = LocalContext.current
  val moduleLastUpdateTimeMs by androidx.compose.runtime.produceState(
    initialValue = ProcessLauncherRestartTiming.peekLastUpdateTimeMs() ?: 0L,
    key1 = context.packageName,
  ) {
    value = ProcessLauncherRestartTiming.loadLastUpdateTimeMs(context)
  }
  return launcherNeedsRestartAfterUpdate(
    launcherStartTicks = runtime.report?.launcherStartTicks,
    ticksPerSecond = ProcessLauncherRestartTiming.ticksPerSecond,
    moduleLastUpdateTimeMs = moduleLastUpdateTimeMs,
    nowWallMs = System.currentTimeMillis(),
    nowElapsedMs = android.os.SystemClock.elapsedRealtime(),
  )
}

@Composable
private fun DockOptionProgress(field: DockEditedField, lastEdited: DockEditedField?, status: DesktopFeatureStatus) {
  if (field == lastEdited) DesktopSettingProgress(status, tag = "desktop.feature.dock.progress")
}

@Composable
private fun DockGeometrySlider(
  value: Int,
  range: IntRange,
  title: String,
  summary: String,
  enabled: Boolean,
  onCommit: (Int) -> Unit,
  modifier: Modifier = Modifier,
  signed: Boolean = false,
) {
  // Keep drag samples local; one complete preference snapshot is saved on release.
  var draft by remember(value, enabled) { mutableIntStateOf(value) }
  SliderPreference(
    value = draft.toFloat(),
    onValueChange = { draft = it.roundToInt().coerceIn(range) },
    onValueChangeFinished = { if (enabled && draft != value) onCommit(draft) },
    valueRange = range.first.toFloat()..range.last.toFloat(),
    steps = range.last - range.first - 1,
    title = title,
    summary = summary,
    valueText = stringResource(
      if (signed && draft != 0) R.string.dock_glass_dp_signed else R.string.dock_glass_dp,
      draft,
    ),
    enabled = enabled,
    modifier = modifier,
  )
}
