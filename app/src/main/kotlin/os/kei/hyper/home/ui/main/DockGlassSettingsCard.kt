package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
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
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DockSectionContent(
  model: HomeViewModel,
  modifier: Modifier = Modifier,
  includeGlassMaterial: Boolean = true,
  includePadRecents: Boolean = true,
  onOpenPadContent: (() -> Unit)? = null,
  onOpenFloatingTrigger: (() -> Unit)? = null,
) {
  val context = LocalContext.current
  val quickNav = LocalKeiHomeQuickNav.current
  val openPadContent = onOpenPadContent ?: quickNav.openPadDockContent
  val openFloatingTrigger = onOpenFloatingTrigger ?: quickNav.openFloatingDockTriggerZone
  val dockState by model.dockGlass.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val isTabletDevice = remember { isTabletLauncherDevice() }
  val pad = rememberPadDockScreenState(model, isTabletDevice = isTabletDevice)
  var showGeometrySheet by rememberSaveable { mutableStateOf(false) }
  var showSpacingSheet by rememberSaveable { mutableStateOf(false) }

  val inScope = pad.inScope
  val scopeChecking = pad.scopeChecking
  val dockChoice = dockState.pending ?: dockState.saved
  val padChoice = pad.choice
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = pad.launcherNeedsRestart

  val dockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK)
  val layoutSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK_LAYOUT)
  val horizontalPaddingSupported =
    desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING)
  val padDockSupported = pad.padDockSupported

  val isTabletLauncher = isTabletDockLauncher(
    tabletDevice = isTabletDevice,
    scopeChecking = scopeChecking,
    dockSupported = dockSupported,
    padDockSupported = padDockSupported,
    launcherNeedsRestart = launcherNeedsRestart,
  )
  val runningPadActive = pad.runningPadActive

  val selectedMode = when {
    padChoice?.enabled == true -> DockMode.PAD_DOCK
    dockChoice?.enabled == true -> DockMode.GLASS_PLATE
    else -> DockMode.NATIVE
  }
  val modeSaving = dockState.saving || pad.padState.saving
  val modeUnavailable = dockState.unavailable && pad.padState.unavailable
  val modeLoaded = (dockState.saved != null || dockState.unavailable) &&
    (pad.padState.saved != null || pad.padState.unavailable)
  val modeSettled = (dockState.saved != null || dockState.unavailable || dockState.failed) &&
    (pad.padState.saved != null || pad.padState.unavailable || pad.padState.failed)
  val modeEnabled = inScope && !scopeChecking && !pad.restarting && !modeSaving && !modeUnavailable && modeLoaded &&
    (dockSupported != false || padDockSupported != false || launcherNeedsRestart)

  // Wait for modeSettled so rotation/recreation does not close a restored sheet on frame 1.
  LaunchedEffect(modeSettled, isTabletLauncher, selectedMode) {
    if (isTabletLauncher) {
      showGeometrySheet = false
      showSpacingSheet = false
      return@LaunchedEffect
    }
    if (!modeSettled) return@LaunchedEffect
    if (selectedMode != DockMode.GLASS_PLATE) showGeometrySheet = false
    if (selectedMode != DockMode.PAD_DOCK) showSpacingSheet = false
  }

  val dockStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopDockStatus(dockState, runtime, inScope, now, version, scopeChecking),
    dockChoice, refreshes[5],
  )
  val activeModeStatus = when {
    selectedMode == DockMode.PAD_DOCK || pad.restartNeeded -> pad.status
    else -> dockStatus
  }
  val dockLiveControlsEnabled = !pad.restarting && desktopControlEnabled(
    inScope, saving = false, dockState.unavailable, dockState.saved != null, dockSupported, scopeChecking,
  )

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
        DockMode.PAD_DOCK -> if (pad.padUnsupported) {
          stringResource(R.string.dock_mode_pad_unavailable)
        } else {
          stringResource(R.string.dock_mode_pad_summary)
        }
      }
      val restartSummaryRes = padDockRestartSummaryRes(pad.displayRestartReason, pad.restartFailed)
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
        if (!showGeometrySheet && !showSpacingSheet) {
          DesktopSettingProgress(activeModeStatus, tag = "desktop.feature.dock.progress")
        }

        Os4AnimatedVisibility(
          visible = (pad.restartNeeded || pad.restarting || pad.restartFailed) && inScope,
          label = "dock-restart-banner",
        ) {
          DockRestartBanner(
            summaryRes = restartSummaryRes,
            restarting = pad.restarting,
            restartFailed = pad.restartFailed,
            actionEnabled = !pad.restarting && !modeSaving,
            onRestart = model::restartLauncherForDock,
            onOpenAppInfo = { openLauncherAppInfo(context) },
          )
        }

        Os4AnimatedVisibility(visible = (dockState.failed || pad.padState.failed) && inScope, label = "dock-mode-retry") {
          Column {
            Os4InsetDivider(start = 16.dp)
            BasicComponent(
              title = stringResource(R.string.launcher_labels_retry),
              enabled = !scopeChecking && !pad.restarting && !modeSaving,
              onClick = {
                if (dockState.failed) {
                  dockState.pending?.let(model.dockGlass::save) ?: model.readDockGlassSettings()
                }
                if (pad.padState.failed) {
                  pad.padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
                }
              },
            )
          }
        }
      }

      // Dynamic configuration area for Soft Glass Plate -> opens MIUIX GlassBottomSheet for geometry sliders.
      Os4AnimatedVisibility(visible = selectedMode == DockMode.GLASS_PLATE, label = "dock-glass-plate-section") {
        val geometrySummary = dockChoice?.let { formatDockGeometrySummary(it) }
          ?: stringResource(R.string.dock_glass_corner_summary)
        val geometryPress = rememberOs4PressSource()
        val geometryEnabled = !pad.restarting && (dockLiveControlsEnabled || dockChoice != null)
        Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
          BasicComponent(
            title = stringResource(R.string.dock_geometry_entry_title),
            summary = geometrySummary,
            enabled = geometryEnabled,
            holdDownState = showGeometrySheet,
            interactionSource = geometryPress,
            endActions = { Os4TrailingChevron() },
            onClick = {
              showSpacingSheet = false
              showGeometrySheet = true
            },
            modifier = Modifier
              .testTag("dock-glass.geometry.open")
              .glassPress(geometryPress, geometryEnabled),
          )
        }
      }

      // Dynamic configuration area for Pad-style Dock: compact 3-row card routing to sub-screens and spacing sheet.
      Os4AnimatedVisibility(visible = selectedMode == DockMode.PAD_DOCK, label = "pad-dock-section") {
        val entryEnabled = !pad.restarting && (pad.liveControlsEnabled || padChoice != null)
        val floatingEntryEnabled = entryEnabled && (pad.floatingAvailable || padChoice?.floatingDock == true)
        val contentSummary = padChoice?.let { formatPadDockContentSummary(it) }
          ?: stringResource(R.string.pad_dock_content_entry_summary)
        val spacingSummary = padChoice?.let { formatPadDockSpacingSummary(it) }
          ?: stringResource(R.string.pad_dock_padding_summary)
        val floatingSummary = formatPadDockFloatingSummary(padChoice, pad.floatingAvailable, scopeChecking)
        val contentPress = rememberOs4PressSource()
        val spacingPress = rememberOs4PressSource()
        val floatingPress = rememberOs4PressSource()
        Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
          BasicComponent(
            title = stringResource(R.string.pad_dock_content_entry_title),
            summary = contentSummary,
            enabled = entryEnabled,
            interactionSource = contentPress,
            endActions = { Os4TrailingChevron() },
            onClick = openPadContent,
            modifier = Modifier
              .testTag("pad-dock.content.open")
              .glassPress(contentPress, entryEnabled),
          )
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.pad_dock_spacing_entry_title),
            summary = spacingSummary,
            enabled = entryEnabled,
            holdDownState = showSpacingSheet,
            interactionSource = spacingPress,
            endActions = { Os4TrailingChevron() },
            onClick = {
              showGeometrySheet = false
              showSpacingSheet = true
            },
            modifier = Modifier
              .testTag("pad-dock.spacing.open")
              .glassPress(spacingPress, entryEnabled),
          )
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.pad_dock_floating_title),
            summary = floatingSummary,
            enabled = floatingEntryEnabled,
            interactionSource = floatingPress,
            endActions = { Os4TrailingChevron() },
            onClick = openFloatingTrigger,
            modifier = Modifier
              .testTag("pad-dock.floating.open")
              .glassPress(floatingPress, floatingEntryEnabled),
          )
        }
      }

      if (includePadRecents) {
        PadRecentsSettingsCard(model)
      }
    } else if (isTabletDevice) {
      val tabletRecentEnabled = !pad.restarting && desktopControlEnabled(
        inScope, pad.padState.saving, pad.padState.unavailable, pad.padState.saved != null,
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
        DesktopSettingProgress(pad.status, tag = "desktop.feature.pad-dock.progress")

        Os4AnimatedVisibility(
          visible = (pad.restartNeeded || pad.restarting || pad.restartFailed) && inScope,
          label = "dock-restart-banner",
        ) {
          DockRestartBanner(
            summaryRes = if (pad.restartFailed) R.string.dock_restart_failed else R.string.dock_restart_summary_update,
            restarting = pad.restarting,
            restartFailed = pad.restartFailed,
            actionEnabled = !pad.restarting && !pad.padState.saving,
            onRestart = model::restartLauncherForDock,
            onOpenAppInfo = { openLauncherAppInfo(context) },
          )
        }

        Os4AnimatedVisibility(visible = pad.padState.failed && inScope, label = "tablet-pad-dock-retry") {
          Column {
            Os4InsetDivider(start = 16.dp)
            BasicComponent(
              title = stringResource(R.string.launcher_labels_retry),
              enabled = !scopeChecking && !pad.restarting && !pad.padState.saving,
              onClick = {
                pad.padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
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

  // Keep both sheets permanently composed so capability/mode transitions never clip exit animations;
  // gate on non-null choice so restored sheets never flash fake defaults on frame 1.
  DockGeometrySheet(
    show = showGeometrySheet && !isTabletLauncher && dockChoice != null &&
      (!modeSettled || selectedMode == DockMode.GLASS_PLATE),
    onDismiss = { showGeometrySheet = false },
    model = model,
    choice = dockChoice,
    supported = dockSupported,
    layoutSupported = layoutSupported,
    horizontalPaddingSupported = horizontalPaddingSupported,
    controlsEnabled = dockLiveControlsEnabled,
    status = dockStatus,
    scopeChecking = scopeChecking,
    inScope = inScope,
    failed = dockState.failed,
    saving = dockState.saving,
    onRetry = {
      dockState.pending?.let(model.dockGlass::save) ?: model.readDockGlassSettings()
    },
  )
  PadDockSpacingSheet(
    show = showSpacingSheet && !isTabletLauncher && padChoice != null &&
      (!modeSettled || selectedMode == DockMode.PAD_DOCK),
    onDismiss = { showSpacingSheet = false },
    model = model,
    pad = pad,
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
        BoxWithConstraints(Modifier.fillMaxWidth()) {
          val stackVertically = restartFailed && (maxWidth < 260.dp || LocalDensity.current.fontScale > 1.3f)
          if (stackVertically) {
            Column(
              modifier = Modifier.fillMaxWidth(),
              verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              TextButton(
                text = stringResource(if (restarting) R.string.dock_restart_busy else R.string.dock_restart_action),
                onClick = onRestart,
                enabled = actionEnabled,
                colors = ButtonDefaults.textButtonColorsPrimary(),
                modifier = Modifier.fillMaxWidth().testTag("dock.restart-launcher"),
              )
              TextButton(
                text = stringResource(R.string.dock_restart_open_app_info),
                onClick = onOpenAppInfo,
                enabled = !restarting,
                modifier = Modifier.fillMaxWidth().testTag("dock.restart-launcher.app-info"),
              )
            }
          } else {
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
          }
        }
      },
    )
  }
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
