package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.PadDockChoice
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
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal class PadDockScreenState(
  val padState: PadDockUiState,
  val inScope: Boolean,
  val scopeChecking: Boolean,
  val readFailed: Boolean,
  val launcherNeedsRestart: Boolean,
  val restarting: Boolean,
  val restartFailed: Boolean,
  val padDockSupported: Boolean?,
  val padDockFloatingSupported: Boolean?,
  val status: DesktopFeatureStatus,
  val restartReason: PadDockRestartReason,
  val displayRestartReason: PadDockRestartReason,
  val runningPadActive: Boolean,
) {
  val choice: PadDockChoice? get() = padState.pending ?: padState.saved
  val padModeActive: Boolean get() = choice?.enabled == true
  val floatingAvailable: Boolean get() = padDockFloatingSupported != false || launcherNeedsRestart
  val restartNeeded: Boolean get() = restartReason != PadDockRestartReason.NONE
  val padUnsupported: Boolean get() = !scopeChecking && padDockSupported == false && !launcherNeedsRestart
  val liveControlsEnabled: Boolean
    get() = !restarting && desktopControlEnabled(
      inScope = inScope,
      saving = false,
      unavailable = padState.unavailable,
      hasSaved = padState.saved != null,
      supported = if (launcherNeedsRestart) null else padDockSupported,
      scopeChecking = scopeChecking,
    )
}

@Composable
internal fun rememberPadDockScreenState(
  model: HomeViewModel,
  isTabletDevice: Boolean,
): PadDockScreenState {
  val padState by model.padDock.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val restarting by model.launcherRestarting.collectAsStateWithLifecycle()
  val restartFailed by model.launcherRestartFailed.collectAsStateWithLifecycle()

  val inScope = framework.dockGlassInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val choice = padState.pending ?: padState.saved
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)

  val padDockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK)
  val padDockFloatingSupported =
    desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK_FLOATING)
  val runningPadActive = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() == true

  val restartReason = padDockRestartReason(
    padState.saved,
    runtime,
    now,
    version,
    launcherNeedsRestart,
    isTabletDevice = isTabletDevice,
  )
  val restartNeeded = restartReason != PadDockRestartReason.NONE
  var lastRestartReason by remember { mutableStateOf(restartReason) }
  if (restartReason != PadDockRestartReason.NONE) lastRestartReason = restartReason
  val displayRestartReason = if (restartReason != PadDockRestartReason.NONE) restartReason else lastRestartReason
  val confirmedBootState = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() != null
  LaunchedEffect(restartNeeded, restarting, confirmedBootState) {
    if (!restartNeeded && !restarting && confirmedBootState) model.clearLauncherRestartFailure()
  }

  val padStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopPadDockStatus(
      padState,
      runtime,
      inScope,
      now,
      version,
      scopeChecking,
      launcherNeedsRestart,
      isTabletDevice = isTabletDevice,
    ),
    choice,
    refreshes[5],
  )

  return PadDockScreenState(
    padState = padState,
    inScope = inScope,
    scopeChecking = scopeChecking,
    readFailed = framework.readFailed,
    launcherNeedsRestart = launcherNeedsRestart,
    restarting = restarting,
    restartFailed = restartFailed,
    padDockSupported = padDockSupported,
    padDockFloatingSupported = padDockFloatingSupported,
    status = padStatus,
    restartReason = restartReason,
    displayRestartReason = displayRestartReason,
    runningPadActive = runningPadActive,
  )
}

@Composable
internal fun PadDockSubpageNoticeCard(
  state: PadDockScreenState,
  @StringRes enablePadFirstRes: Int,
  onOpenDockSettings: () -> Unit,
) {
  when {
    state.padUnsupported -> {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Text(
          text = stringResource(R.string.dock_mode_pad_unavailable),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }
    !state.scopeChecking && (!state.inScope || state.readFailed || state.padState.unavailable) -> {
      val messageRes = when {
        state.readFailed -> R.string.desktop_status_read_failed
        !state.inScope -> R.string.desktop_status_not_ready
        else -> R.string.desktop_status_unavailable
      }
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Text(
          text = stringResource(messageRes),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
    }
    state.choice != null && !state.padModeActive -> {
      val press = rememberOs4PressSource()
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(
          title = stringResource(R.string.dock_mode_title),
          summary = stringResource(enablePadFirstRes),
          interactionSource = press,
          endActions = { Os4TrailingChevron() },
          onClick = onOpenDockSettings,
          modifier = Modifier.testTag("pad-dock.open-dock-root").glassPress(press),
        )
      }
    }
  }
}

@Composable
internal fun PadDockContentScreen(
  model: HomeViewModel,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val quickNav = LocalKeiHomeQuickNav.current
  val pad = rememberPadDockScreenState(model, isTabletDevice = false)
  val choice = pad.choice
  val controlsEnabled = pad.padModeActive && pad.liveControlsEnabled
  val recentLabels = (0..PadDockOptions.MAX_RECENT_COUNT).map { padDockRecentCountLabel(it) }

  Column(
    modifier = modifier.fillMaxWidth().testTag("pad-dock.content.screen"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    PadDockSubpageNoticeCard(
      state = pad,
      enablePadFirstRes = R.string.pad_dock_content_enable_pad_first,
      onOpenDockSettings = quickNav.openDockRoot,
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(
        text = stringResource(R.string.pad_dock_content_recent_group),
        modifier = Modifier.semantics { heading() },
      )
      Card(
        modifier = Modifier.fillMaxWidth().os4ContentSize().testTag("pad-dock.settings"),
        insideMargin = PaddingValues(0.dp),
      ) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.pad_dock_recent_title),
          summary = stringResource(R.string.pad_dock_recent_summary),
          items = recentLabels.map { DropdownItem(text = it) },
          selectedIndex = (choice?.recentCount ?: PadDockOptions.DEFAULT_RECENT_COUNT)
            .coerceIn(0, PadDockOptions.MAX_RECENT_COUNT),
          enabled = controlsEnabled,
          onSelectedIndexChange = { index ->
            if (controlsEnabled && index in 0..PadDockOptions.MAX_RECENT_COUNT && index != choice?.recentCount) {
              model.padDock.setRecentCount(index)
            }
          },
          modifier = Modifier.testTag("pad-dock.recent-count"),
        )
        Os4InsetDivider(start = 16.dp)
        SwitchPreference(
          title = stringResource(R.string.pad_dock_empty_fallback_title),
          summary = stringResource(R.string.pad_dock_empty_fallback_summary),
          checked = choice?.emptyRecentFallback == true,
          enabled = controlsEnabled,
          onCheckedChange = model.padDock::setEmptyRecentFallback,
          modifier = Modifier.testTag("pad-dock.empty-fallback"),
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(
        text = stringResource(R.string.pad_dock_content_shortcuts_group),
        modifier = Modifier.semantics { heading() },
      )
      Card(
        modifier = Modifier.fillMaxWidth().os4ContentSize(),
        insideMargin = PaddingValues(0.dp),
      ) {
        SwitchPreference(
          title = stringResource(R.string.pad_dock_search_title),
          summary = stringResource(R.string.pad_dock_search_summary),
          checked = choice?.showSearchIcon == true,
          enabled = controlsEnabled,
          onCheckedChange = model.padDock::setShowSearchIcon,
          modifier = Modifier.testTag("pad-dock.search-icon"),
        )
        Os4InsetDivider(start = 16.dp)
        SwitchPreference(
          title = stringResource(R.string.pad_dock_xiaoai_title),
          summary = stringResource(R.string.pad_dock_xiaoai_summary),
          checked = choice?.showXiaoaiIcon == true,
          enabled = controlsEnabled,
          onCheckedChange = model.padDock::setShowXiaoaiIcon,
          modifier = Modifier.testTag("pad-dock.xiaoai-icon"),
        )
        DesktopSettingProgress(pad.status, tag = "desktop.feature.pad-dock.content.progress")
        Os4AnimatedVisibility(
          visible = (pad.restartNeeded || pad.restarting || pad.restartFailed) && pad.inScope,
          label = "pad-dock-content-restart-banner",
        ) {
          DockRestartBanner(
            summaryRes = padDockRestartSummaryRes(pad.displayRestartReason, pad.restartFailed),
            restarting = pad.restarting,
            restartFailed = pad.restartFailed,
            actionEnabled = !pad.restarting && !pad.padState.saving,
            onRestart = model::restartLauncherForDock,
            onOpenAppInfo = { openLauncherAppInfo(context) },
          )
        }
        Os4AnimatedVisibility(
          visible = pad.padState.failed && pad.inScope,
          label = "pad-dock-content-retry",
        ) {
          Column {
            Os4InsetDivider(start = 16.dp)
            BasicComponent(
              title = stringResource(R.string.launcher_labels_retry),
              titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
              enabled = !pad.scopeChecking && !pad.restarting && !pad.padState.saving,
              onClick = {
                pad.padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
              },
              modifier = Modifier.testTag("pad-dock.content.retry"),
            )
          }
        }
      }
    }
  }
}

private val ORDERED_MARGIN_OPTIONS: List<PadDockMarginBottom> =
  PadDockMarginBottom.entries.sortedBy { it.offsetDp }

@Composable
internal fun formatPadDockMarginLabel(margin: PadDockMarginBottom): String = when {
  margin == PadDockMarginBottom.SYSTEM -> stringResource(R.string.pad_dock_margin_system)
  margin.offsetDp > 0 -> stringResource(R.string.pad_dock_margin_offset_pos_dp, margin.offsetDp)
  else -> stringResource(R.string.pad_dock_margin_offset_dp, margin.offsetDp)
}

@Composable
internal fun PadDockSpacingSheet(
  show: Boolean,
  onDismiss: () -> Unit,
  model: HomeViewModel,
  pad: PadDockScreenState,
) {
  val choice = pad.choice
  val controlsEnabled = show && pad.liveControlsEnabled
  val paddingOptions = listOf(
    PadDockPillPadding.COMPACT to stringResource(R.string.pad_dock_padding_compact),
    PadDockPillPadding.STANDARD to stringResource(R.string.pad_dock_padding_standard),
    PadDockPillPadding.SPACIOUS to stringResource(R.string.pad_dock_padding_spacious),
    PadDockPillPadding.SYSTEM to stringResource(R.string.pad_dock_padding_system),
  )
  val currentPadding = choice?.pillPadding ?: PadDockPillPadding.STANDARD
  val marginLabels = ORDERED_MARGIN_OPTIONS.map { formatPadDockMarginLabel(it) }
  val currentMargin = choice?.marginBottom ?: PadDockMarginBottom.SYSTEM

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismiss,
    modifier = Modifier.testTag("pad-dock.spacing.sheet"),
    title = stringResource(R.string.pad_dock_spacing_entry_title),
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
        title = stringResource(R.string.pad_dock_padding_title),
        summary = stringResource(R.string.pad_dock_padding_summary),
        items = paddingOptions.map { DropdownItem(text = it.second) },
        selectedIndex = paddingOptions.indexOfFirst { it.first == currentPadding }.coerceAtLeast(0),
        enabled = controlsEnabled,
        onSelectedIndexChange = { index ->
          if (controlsEnabled) {
            paddingOptions.getOrNull(index)?.first?.let(model.padDock::setPillPadding)
          }
        },
        modifier = Modifier.testTag("pad-dock.pill-padding"),
      )
      Os4InsetDivider(start = 16.dp)
      OverlaySpinnerPreference(
        title = stringResource(R.string.pad_dock_margin_title),
        summary = stringResource(R.string.pad_dock_margin_summary),
        items = marginLabels.map { DropdownItem(text = it) },
        selectedIndex = ORDERED_MARGIN_OPTIONS.indexOf(currentMargin).coerceAtLeast(0),
        enabled = controlsEnabled,
        onSelectedIndexChange = { index ->
          if (controlsEnabled) {
            ORDERED_MARGIN_OPTIONS.getOrNull(index)?.let(model.padDock::setMarginBottom)
          }
        },
        modifier = Modifier.testTag("pad-dock.margin-bottom"),
      )
      DesktopSettingProgress(pad.status, tag = "desktop.feature.pad-dock.spacing.progress")
      Os4AnimatedVisibility(visible = pad.padState.failed && pad.inScope, label = "pad-dock-spacing-retry") {
        Column {
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.launcher_labels_retry),
            titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
            enabled = !pad.scopeChecking && !pad.restarting && !pad.padState.saving,
            onClick = {
              pad.padState.pending?.let(model.padDock::save) ?: model.readPadDockSettings()
            },
            modifier = Modifier.testTag("pad-dock.spacing.retry"),
          )
        }
      }
    }
  }
}

internal fun padDockSpacingPaddingSummaryRes(padding: PadDockPillPadding): Int = when (padding) {
  PadDockPillPadding.COMPACT -> R.string.pad_dock_spacing_summary_compact
  PadDockPillPadding.STANDARD -> R.string.pad_dock_spacing_summary_standard
  PadDockPillPadding.SPACIOUS -> R.string.pad_dock_spacing_summary_spacious
  PadDockPillPadding.SYSTEM -> R.string.pad_dock_spacing_summary_system
}

@Composable
internal fun formatPadDockContentSummary(choice: PadDockChoice): String {
  val parts = buildList {
    if (choice.recentCount <= 0) {
      add(stringResource(R.string.pad_dock_content_summary_recent_off))
    } else {
      add(stringResource(R.string.pad_dock_content_summary_recent, padDockRecentCountLabel(choice.recentCount)))
    }
    if (choice.emptyRecentFallback) {
      add(stringResource(R.string.pad_dock_content_summary_empty_fallback))
    }
    if (choice.showSearchIcon) {
      add(stringResource(R.string.pad_dock_content_summary_search))
    }
    if (choice.showXiaoaiIcon) {
      add(stringResource(R.string.pad_dock_content_summary_xiaoai))
    }
  }
  return parts.joinToString(" · ")
}

@Composable
internal fun formatPadDockSpacingSummary(choice: PadDockChoice): String {
  val paddingText = stringResource(padDockSpacingPaddingSummaryRes(choice.pillPadding))
  if (choice.marginBottom == PadDockMarginBottom.SYSTEM) return paddingText
  val offsetText = stringResource(
    R.string.pad_dock_spacing_summary_offset,
    formatPadDockMarginLabel(choice.marginBottom),
  )
  return "$paddingText · $offsetText"
}

@Composable
internal fun formatPadDockFloatingSummary(
  choice: PadDockChoice?,
  available: Boolean,
  scopeChecking: Boolean,
): String {
  if (!scopeChecking && !available) return stringResource(R.string.pad_dock_floating_unavailable)
  if (choice?.floatingDock != true) return stringResource(R.string.pad_dock_floating_status_off)
  val p = choice.floatingTriggerPortraitMask and PadDockOptions.FULL_TRIGGER_MASK
  val l = choice.floatingTriggerLandscapeMask and PadDockOptions.FULL_TRIGGER_MASK
  if (p == PadDockOptions.FULL_TRIGGER_MASK && l == PadDockOptions.FULL_TRIGGER_MASK) {
    return stringResource(R.string.pad_dock_floating_status_on_full)
  }
  return stringResource(
    R.string.pad_dock_floating_status_on_custom,
    formatFloatingTriggerEntrySummary(p, l),
  )
}
