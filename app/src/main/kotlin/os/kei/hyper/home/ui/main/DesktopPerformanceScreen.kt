package os.kei.hyper.home.ui.main

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.system.Os
import android.system.OsConstants
import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.LauncherPerformanceChoice
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4ExplanationLink
import os.kei.hyper.home.ui.components.Os4ExplanationPointList
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private const val SYSTEM_LAUNCHER_PACKAGE = "com.miui.home"

@Composable
internal fun DesktopPerformanceContent(model: HomeViewModel) {
  val context = LocalContext.current
  val state by model.launcherPerformance.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val appPreferences by model.preferences.state.collectAsStateWithLifecycle()
  val launcherVersion by rememberLauncherVersionLabel(refreshes[5]?.completedAt)

  val moduleUpdatedAt = remember(context) {
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
  }
  val ticksPerSecond = remember {
    runCatching { Os.sysconf(OsConstants._SC_CLK_TCK) }.getOrDefault(100L).takeIf { it > 0L } ?: 100L
  }

  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val report = desktopRuntimeReport(runtime, now, version)
  val shareSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.MAML_ZIP_SHARE)
  val releaseSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.MAML_ZIP_RELEASE)
  val bgPrioritySupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.BG_THREAD_PRIORITY)
  val launcherNeedsRestart = launcherNeedsRestartAfterUpdate(
    launcherStartTicks = report?.launcherStartTicks,
    ticksPerSecond = ticksPerSecond,
    moduleLastUpdateTimeMs = moduleUpdatedAt,
    nowWallMs = System.currentTimeMillis(),
    nowElapsedMs = now,
  )

  val effectiveChoice = state.pending ?: state.saved ?: LauncherPerformanceChoice()
  val shareStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopMamlZipShareStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.mamlZipShare,
    refreshes[5],
  )
  val releaseStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopMamlZipReleaseStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.mamlZipRelease,
    refreshes[5],
  )
  val bgPriorityStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopBgThreadPriorityStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.bgThreadPriority,
    refreshes[5],
  )
  val needsRestartPrompt =
    shareStatus == DesktopFeatureStatus.RESTART_REQUIRED ||
      releaseStatus == DesktopFeatureStatus.RESTART_REQUIRED ||
      bgPriorityStatus == DesktopFeatureStatus.RESTART_REQUIRED

  var showDiagnostics by remember { mutableStateOf(false) }
  var diagnosticsTab by remember { mutableIntStateOf(0) }
  val openDiagnostics: (Int) -> Unit = { tab ->
    diagnosticsTab = tab
    showDiagnostics = true
  }

  DesktopPerformanceStatusCard(
    shareEnabled = effectiveChoice.mamlZipShare,
    releaseEnabled = effectiveChoice.mamlZipRelease,
    bgPriorityEnabled = effectiveChoice.bgThreadPriority,
    idleRateEnabled = appPreferences.dynamicIconIdleRate,
    shareStatus = shareStatus,
    releaseStatus = releaseStatus,
    bgPriorityStatus = bgPriorityStatus,
    needsRestart = needsRestartPrompt,
    onOpenDiagnostics = { openDiagnostics(0) },
    onRefresh = { model.refresh(5, DesktopSection.PERFORMANCE) },
  )

  Os4AnimatedVisibility(visible = needsRestartPrompt, label = "desktop-perf-restart-card") {
    LauncherRestartNoticeCard(onOpenLauncherSettings = { openLauncherAppInfo(context) })
  }

  PerformanceSettingsGroup(R.string.desktop_perf_group_native) {
    LauncherMamlPerformanceCard(
      state = state,
      effectiveChoice = effectiveChoice,
      inScope = inScope,
      scopeChecking = scopeChecking,
      readFailed = framework.readFailed,
      shareSupported = shareSupported,
      releaseSupported = releaseSupported,
      bgPrioritySupported = bgPrioritySupported,
      shareStatus = shareStatus,
      releaseStatus = releaseStatus,
      bgPriorityStatus = bgPriorityStatus,
      onSave = model.launcherPerformance::save,
      onRetry = {
        state.pending?.let(model.launcherPerformance::save)
          ?: model.readLauncherPerformanceSettings()
      },
    )
  }

  PerformanceSettingsGroup(R.string.desktop_perf_group_pack) {
    DynamicIconIdleRateCard(
      enabled = appPreferences.dynamicIconIdleRate,
      onEnabledChange = model.preferences::setDynamicIconIdleRate,
    )
  }

  PerformanceSettingsGroup(R.string.desktop_perf_group_diagnostics) {
    Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
      Column {
        Os4NavigationRow(
          title = stringResource(R.string.desktop_perf_entry_bottlenecks_title),
          summary = stringResource(R.string.desktop_perf_entry_bottlenecks_summary),
          icon = MiuixIcons.Symbol.Info.toCachedImageVector(),
          tint = Os4BadgePalette.Blue,
          modifier = Modifier.testTag("desktop.performance.open.bottlenecks"),
          onClick = { openDiagnostics(0) },
        )
        Os4InsetDivider()
        Os4NavigationRow(
          title = stringResource(R.string.desktop_perf_entry_builtin_title),
          summary = stringResource(R.string.desktop_perf_entry_builtin_summary),
          icon = MiuixIcons.Symbol.Ok.toCachedImageVector(),
          tint = Os4BadgePalette.Green,
          modifier = Modifier.testTag("desktop.performance.open.builtin"),
          onClick = { openDiagnostics(1) },
        )
      }
    }
  }

  DesktopPerformanceDiagnosticsSheet(
    show = showDiagnostics,
    selectedTab = diagnosticsTab,
    onSelectTab = { diagnosticsTab = it },
    onDismissRequest = { showDiagnostics = false },
    launcherVersion = launcherVersion,
    launcherPid = report?.launcherPid,
    shareStatus = shareStatus,
    releaseStatus = releaseStatus,
    bgPriorityStatus = bgPriorityStatus,
    shareEnabled = effectiveChoice.mamlZipShare,
    releaseEnabled = effectiveChoice.mamlZipRelease,
    bgPriorityEnabled = effectiveChoice.bgThreadPriority,
    idleRateEnabled = appPreferences.dynamicIconIdleRate,
    needsRestart = needsRestartPrompt,
    onOpenLauncherSettings = { openLauncherAppInfo(context) },
  )
}

private fun openLauncherAppInfo(context: Context) {
  try {
    val intent = Intent(
      Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
      Uri.fromParts("package", SYSTEM_LAUNCHER_PACKAGE, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
  } catch (_: RuntimeException) {
    // Ignore when the system Settings handler is unavailable.
  }
}

@Composable
private fun LauncherRestartNoticeCard(onOpenLauncherSettings: () -> Unit) {
  val actionPress = rememberOs4PressSource()
  Card(Modifier.fillMaxWidth().os4ContentSize().testTag("desktop.performance.restart-guide"),
    insideMargin = PaddingValues(0.dp)) {
    Column {
      Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Os4IconBadge(
          icon = MiuixIcons.Symbol.Refresh.toCachedImageVector(),
          tint = Os4BadgePalette.Orange,
          size = 40.dp,
          cornerRadius = 12.dp,
          iconSize = 20.dp,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Text(
            text = stringResource(R.string.desktop_perf_restart_card_title),
            style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
            color = MiuixTheme.colorScheme.onSurface,
          )
          Text(
            text = stringResource(R.string.desktop_perf_restart_card_body),
            style = MiuixTheme.textStyles.body2.copy(lineHeight = 20.sp, lineBreak = LineBreak.Paragraph),
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
      Os4InsetDivider(start = 16.dp)
      BasicComponent(
        title = stringResource(R.string.desktop_perf_restart_card_action),
        summary = stringResource(R.string.desktop_perf_restart_card_action_summary),
        role = Role.Button,
        onClick = onOpenLauncherSettings,
        interactionSource = actionPress,
        endActions = { Os4TrailingChevron() },
        modifier = Modifier.testTag("desktop.performance.open-launcher-settings").glassPress(actionPress),
      )
    }
  }
}

@Composable
private fun DesktopPerformanceStatusCard(
  shareEnabled: Boolean,
  releaseEnabled: Boolean,
  bgPriorityEnabled: Boolean,
  idleRateEnabled: Boolean,
  shareStatus: DesktopFeatureStatus,
  releaseStatus: DesktopFeatureStatus,
  bgPriorityStatus: DesktopFeatureStatus,
  needsRestart: Boolean,
  onOpenDiagnostics: () -> Unit,
  onRefresh: () -> Unit,
) {
  val nativeStatuses = listOf(shareStatus, releaseStatus, bgPriorityStatus)
  val hasError = nativeStatuses.any {
    it == DesktopFeatureStatus.ERROR ||
      it == DesktopFeatureStatus.READ_FAILED ||
      it == DesktopFeatureStatus.TIMED_OUT
  }
  val isChecking = !hasError && nativeStatuses.any {
    it == DesktopFeatureStatus.CHECKING ||
      it == DesktopFeatureStatus.LOADING ||
      it == DesktopFeatureStatus.SAVING ||
      it == DesktopFeatureStatus.PENDING
  }
  val shareUsable = shareStatus != DesktopFeatureStatus.UNAVAILABLE && shareStatus != DesktopFeatureStatus.RESTART_REQUIRED
  val releaseUsable = releaseStatus != DesktopFeatureStatus.UNAVAILABLE && releaseStatus != DesktopFeatureStatus.RESTART_REQUIRED
  val bgPriorityUsable = bgPriorityStatus != DesktopFeatureStatus.UNAVAILABLE && bgPriorityStatus != DesktopFeatureStatus.RESTART_REQUIRED
  val enabledCount = listOf(
    shareEnabled && shareUsable,
    releaseEnabled && releaseUsable,
    bgPriorityEnabled && bgPriorityUsable,
    idleRateEnabled,
  ).count { it }
  val totalAvailable = listOf(shareUsable, releaseUsable, bgPriorityUsable, true).count { it }

  val tone = when {
    hasError -> StatusTone.ERROR
    isChecking -> StatusTone.CHECKING
    needsRestart -> StatusTone.WARNING
    enabledCount > 0 -> StatusTone.READY
    else -> StatusTone.WARNING
  }
  val title = stringResource(
    when {
      hasError -> R.string.desktop_perf_status_error_title
      isChecking -> R.string.desktop_perf_status_checking_title
      needsRestart -> R.string.desktop_perf_status_restart_title
      enabledCount == 0 -> R.string.desktop_perf_status_idle_title
      enabledCount >= totalAvailable -> R.string.desktop_perf_status_all_title
      else -> R.string.desktop_perf_status_partial_title
    },
  )
  val summary = when {
    hasError -> stringResource(R.string.desktop_perf_status_error_summary)
    isChecking -> stringResource(R.string.desktop_perf_status_checking_summary)
    needsRestart -> stringResource(R.string.desktop_perf_status_restart_summary)
    enabledCount == 0 -> stringResource(R.string.desktop_perf_status_idle_summary)
    else -> stringResource(R.string.desktop_perf_status_active_summary, enabledCount, totalAvailable)
  }

  StatusOverviewCard(
    title = title,
    summary = summary,
    details = emptyList(),
    tone = tone,
    onRefresh = onRefresh,
    onOpen = onOpenDiagnostics,
    actionLabel = stringResource(R.string.desktop_perf_status_open_action),
    modifier = Modifier.testTag("desktop.status.performance"),
    badgeContent = {
      val onText = stringResource(R.string.desktop_perf_pill_on)
      val offText = stringResource(R.string.desktop_perf_pill_off)
      MetadataPill(
        desktopStatusBadge(
          stringResource(R.string.desktop_perf_pill_share),
          if (shareEnabled) onText else offText,
          shareStatus,
        ),
        desktopPillColor(shareStatus),
        Modifier.testTag("desktop.performance.share.status"),
      )
      MetadataPill(
        desktopStatusBadge(
          stringResource(R.string.desktop_perf_pill_release),
          if (releaseEnabled) onText else offText,
          releaseStatus,
        ),
        desktopPillColor(releaseStatus),
        Modifier.testTag("desktop.performance.release.status"),
      )
      MetadataPill(
        desktopStatusBadge(
          stringResource(R.string.desktop_perf_pill_bg_prio),
          if (bgPriorityEnabled) onText else offText,
          bgPriorityStatus,
        ),
        desktopPillColor(bgPriorityStatus),
        Modifier.testTag("desktop.performance.bg-priority.status"),
      )
      MetadataPill(
        stringResource(
          R.string.desktop_status_badge,
          stringResource(R.string.desktop_perf_pill_idle),
          if (idleRateEnabled) onText else offText,
        ),
        if (idleRateEnabled) desktopStatusColor(StatusTone.READY)
        else MiuixTheme.colorScheme.onSurfaceSecondary,
        Modifier.testTag("desktop.performance.idle.status"),
      )
      MetadataPill(
        stringResource(R.string.desktop_perf_pill_builtin),
        desktopStatusColor(StatusTone.READY),
        Modifier.testTag("desktop.performance.builtin.status"),
      )
    },
  )
}

@Composable
private fun LauncherMamlPerformanceCard(
  state: LauncherPerformanceUiState,
  effectiveChoice: LauncherPerformanceChoice,
  inScope: Boolean,
  scopeChecking: Boolean,
  readFailed: Boolean,
  shareSupported: Boolean?,
  releaseSupported: Boolean?,
  bgPrioritySupported: Boolean?,
  shareStatus: DesktopFeatureStatus,
  releaseStatus: DesktopFeatureStatus,
  bgPriorityStatus: DesktopFeatureStatus,
  onSave: (LauncherPerformanceChoice) -> Unit,
  onRetry: () -> Unit,
) {
  val shareEnabled = desktopControlEnabled(
    inScope = inScope,
    saving = state.saving,
    unavailable = state.unavailable,
    hasSaved = state.saved != null,
    supported = shareSupported,
    scopeChecking = scopeChecking,
  )
  val releaseEnabled = desktopControlEnabled(
    inScope = inScope,
    saving = state.saving,
    unavailable = state.unavailable,
    hasSaved = state.saved != null,
    supported = releaseSupported,
    scopeChecking = scopeChecking,
  )
  val bgPriorityEnabled = desktopControlEnabled(
    inScope = inScope,
    saving = state.saving,
    unavailable = state.unavailable,
    hasSaved = state.saved != null,
    supported = bgPrioritySupported,
    scopeChecking = scopeChecking,
  )

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.desktop_perf_maml_share_title),
        summary = when {
          readFailed -> stringResource(R.string.theme_effects_read_failed)
          scopeChecking -> stringResource(R.string.scope_loading)
          !inScope -> stringResource(R.string.desktop_perf_maml_share_scope)
          shareStatus == DesktopFeatureStatus.RESTART_REQUIRED ->
            stringResource(R.string.desktop_perf_maml_share_restart)
          shareSupported == false -> stringResource(R.string.desktop_perf_maml_share_unavailable)
          else -> stringResource(R.string.desktop_perf_maml_share_summary)
        },
        explanation = stringResource(R.string.desktop_perf_maml_share_help),
        checked = effectiveChoice.mamlZipShare,
        enabled = shareEnabled,
        tag = "desktop.performance.maml-share",
        onCheckedChange = { checked -> onSave(effectiveChoice.copy(mamlZipShare = checked)) },
      )
      DesktopSettingProgress(shareStatus, tag = "desktop.performance.maml-share.progress")
      Os4InsetDivider(start = 16.dp)
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.desktop_perf_maml_release_title),
        summary = when {
          readFailed -> stringResource(R.string.theme_effects_read_failed)
          scopeChecking -> stringResource(R.string.scope_loading)
          !inScope -> stringResource(R.string.desktop_perf_maml_share_scope)
          releaseStatus == DesktopFeatureStatus.RESTART_REQUIRED ->
            stringResource(R.string.desktop_perf_maml_release_restart)
          releaseSupported == false -> stringResource(R.string.desktop_perf_maml_release_unavailable)
          else -> stringResource(R.string.desktop_perf_maml_release_summary)
        },
        explanation = stringResource(R.string.desktop_perf_maml_release_help),
        checked = effectiveChoice.mamlZipRelease,
        enabled = releaseEnabled,
        tag = "desktop.performance.maml-release",
        onCheckedChange = { checked -> onSave(effectiveChoice.copy(mamlZipRelease = checked)) },
      )
      DesktopSettingProgress(releaseStatus, tag = "desktop.performance.maml-release.progress")
      Os4InsetDivider(start = 16.dp)
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.desktop_perf_bg_prio_title),
        summary = when {
          readFailed -> stringResource(R.string.theme_effects_read_failed)
          scopeChecking -> stringResource(R.string.scope_loading)
          !inScope -> stringResource(R.string.desktop_perf_maml_share_scope)
          bgPriorityStatus == DesktopFeatureStatus.RESTART_REQUIRED ->
            stringResource(R.string.desktop_perf_bg_prio_restart)
          bgPrioritySupported == false -> stringResource(R.string.desktop_perf_bg_prio_unavailable)
          else -> stringResource(R.string.desktop_perf_bg_prio_summary)
        },
        explanation = stringResource(R.string.desktop_perf_bg_prio_help),
        checked = effectiveChoice.bgThreadPriority,
        enabled = bgPriorityEnabled,
        tag = "desktop.performance.bg-priority",
        onCheckedChange = { checked -> onSave(effectiveChoice.copy(bgThreadPriority = checked)) },
      )
      DesktopSettingProgress(bgPriorityStatus, tag = "desktop.performance.bg-priority.progress")
      Os4AnimatedVisibility(visible = state.failed && inScope, label = "launcher-perf-retry") {
        Column {
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.launcher_labels_retry),
            enabled = !scopeChecking && !state.saving,
            onClick = onRetry,
          )
        }
      }
    }
  }
}

@Composable
private fun DynamicIconIdleRateCard(
  enabled: Boolean,
  onEnabledChange: (Boolean) -> Unit,
) {
  val quickNav = LocalKeiHomeQuickNav.current
  val darkTheme = LocalKeiHomeDarkTheme.current
  val packLinkTitle = stringResource(R.string.launcher_icon_dimming_link_packs_title)
  val packLinkSummary = stringResource(R.string.launcher_icon_dimming_link_packs_summary)
  val links = remember(quickNav, packLinkTitle, packLinkSummary) {
    listOf(
      Os4ExplanationLink(
        title = packLinkTitle,
        summary = packLinkSummary,
        tag = "desktop.performance.idle-rate.link-packs",
        onClick = quickNav.openIconPacks,
      ),
    )
  }

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.desktop_perf_idle_rate_title),
        summary = stringResource(R.string.desktop_perf_idle_rate_summary),
        explanation = stringResource(R.string.desktop_perf_idle_rate_help),
        checked = enabled,
        enabled = true,
        tag = "desktop.performance.idle-rate",
        links = links,
        onCheckedChange = onEnabledChange,
      )
      Os4AnimatedVisibility(visible = enabled, label = "desktop-perf-idle-note") {
        val accent = MiuixTheme.colorScheme.primary
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, bottom = 14.dp)
            .squircleBackground(accent.copy(alpha = if (darkTheme) 0.16f else 0.10f), 12.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Info, defaultSize = 28.dp),
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(15.dp),
          )
          Text(
            text = stringResource(R.string.desktop_perf_idle_rate_apply_note),
            style = MiuixTheme.textStyles.footnote1,
            color = accent,
          )
        }
      }
    }
  }
}

@Composable
private fun DesktopPerformanceDiagnosticsSheet(
  show: Boolean,
  selectedTab: Int,
  onSelectTab: (Int) -> Unit,
  onDismissRequest: () -> Unit,
  launcherVersion: String?,
  launcherPid: Int?,
  shareStatus: DesktopFeatureStatus,
  releaseStatus: DesktopFeatureStatus,
  bgPriorityStatus: DesktopFeatureStatus,
  shareEnabled: Boolean,
  releaseEnabled: Boolean,
  bgPriorityEnabled: Boolean,
  idleRateEnabled: Boolean,
  needsRestart: Boolean,
  onOpenLauncherSettings: () -> Unit,
) {
  val tabs = listOf(
    stringResource(R.string.desktop_perf_sheet_tab_issues),
    stringResource(R.string.desktop_perf_sheet_tab_builtin),
  )
  val activeTab = selectedTab.coerceIn(tabs.indices)
  val issuesScroll = rememberScrollState()
  val builtinScroll = rememberScrollState()
  val activeScroll = if (activeTab == 0) issuesScroll else builtinScroll
  var pendingOpenLauncherSettings by remember { mutableStateOf(false) }
  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismissRequest,
    onDismissFinished = {
      if (pendingOpenLauncherSettings) {
        pendingOpenLauncherSettings = false
        onOpenLauncherSettings()
      }
    },
    title = stringResource(R.string.desktop_perf_sheet_title),
    scrollContent = false,
    scrollOffset = { activeScroll.value.toFloat() },
    modifier = Modifier.testTag("desktop.performance.diagnostics"),
    headerBottomContent = {
      Os4ViewTabs(
        items = tabs,
        selectedIndex = activeTab,
        onSelect = onSelectTab,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      )
    },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .verticalScroll(activeScroll),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Crossfade(
        targetState = activeTab,
        label = "desktop-perf-sheet-tab",
      ) { tab ->
        if (tab == 0) {
          Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            PerformanceIssueCard(
              title = R.string.desktop_perf_issue_share_title,
              problem = R.string.desktop_perf_issue_share_problem,
              toggle = R.string.desktop_perf_issue_share_toggle,
              effect = R.string.desktop_perf_issue_share_effect,
              pillText = nativeIssuePillText(shareStatus, shareEnabled),
              pillColor = nativeIssuePillColor(shareStatus, shareEnabled),
            )
            PerformanceIssueCard(
              title = R.string.desktop_perf_issue_release_title,
              problem = R.string.desktop_perf_issue_release_problem,
              toggle = R.string.desktop_perf_issue_release_toggle,
              effect = R.string.desktop_perf_issue_release_effect,
              pillText = nativeIssuePillText(releaseStatus, releaseEnabled),
              pillColor = nativeIssuePillColor(releaseStatus, releaseEnabled),
            )
            PerformanceIssueCard(
              title = R.string.desktop_perf_issue_bg_prio_title,
              problem = R.string.desktop_perf_issue_bg_prio_problem,
              toggle = R.string.desktop_perf_issue_bg_prio_toggle,
              effect = R.string.desktop_perf_issue_bg_prio_effect,
              pillText = nativeIssuePillText(bgPriorityStatus, bgPriorityEnabled),
              pillColor = nativeIssuePillColor(bgPriorityStatus, bgPriorityEnabled),
            )
            PerformanceIssueCard(
              title = R.string.desktop_perf_issue_idle_title,
              problem = R.string.desktop_perf_issue_idle_problem,
              toggle = R.string.desktop_perf_issue_idle_toggle,
              effect = R.string.desktop_perf_issue_idle_effect,
              pillText = stringResource(
                if (idleRateEnabled) R.string.desktop_perf_pill_on else R.string.desktop_perf_pill_off,
              ),
              pillColor = if (idleRateEnabled) desktopStatusColor(StatusTone.READY)
              else MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        } else {
          Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val builtinPoints = stringResource(R.string.desktop_perf_sheet_builtin_points)
              .split('\n').map(String::trim).filter(String::isNotEmpty)
            GlassCard(
              modifier = Modifier.fillMaxWidth(),
              cornerRadius = 20.dp,
              insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            ) {
              Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                  text = stringResource(R.string.desktop_perf_sheet_builtin_heading),
                  style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
                  color = MiuixTheme.colorScheme.onSurface,
                )
                Text(
                  text = stringResource(R.string.desktop_perf_sheet_builtin_lead),
                  style = MiuixTheme.textStyles.footnote1,
                  color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
                Os4ExplanationPointList(
                  items = builtinPoints,
                  fallbackText = "",
                  baseStyle = MiuixTheme.textStyles.body2,
                  lineHeightMultiplier = 1.48f,
                  itemSpacing = 8.dp,
                  dotSize = 4.dp,
                  textAlpha = 0.88f,
                )
                Os4InsetDivider(start = 0.dp)
                Text(
                  text = stringResource(R.string.desktop_perf_sheet_default_policy),
                  style = MiuixTheme.textStyles.footnote1.copy(lineHeight = 18.sp, lineBreak = LineBreak.Paragraph),
                  color = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
              }
            }

            GlassCard(
              modifier = Modifier.fillMaxWidth(),
              cornerRadius = 20.dp,
              insideMargin = PaddingValues(0.dp),
            ) {
              Column(Modifier.fillMaxWidth()) {
                Column(
                  modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = stringResource(R.string.desktop_perf_sheet_runtime_heading),
                    style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
                    color = MiuixTheme.colorScheme.onSurface,
                  )
                  Text(
                    text = stringResource(
                      R.string.desktop_perf_sheet_launcher_version,
                      launcherVersion ?: stringResource(R.string.desktop_connection_version_unknown),
                    ),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                  )
                  if (launcherPid != null && launcherPid > 0) {
                    Text(
                      text = stringResource(R.string.desktop_perf_sheet_launcher_pid, launcherPid.toString()),
                      style = MiuixTheme.textStyles.body2,
                      color = MiuixTheme.colorScheme.onSurfaceSecondary,
                    )
                  }
                  Text(
                    text = stringResource(
                      R.string.desktop_perf_sheet_cap_share,
                      hookCapabilityText(shareStatus),
                    ),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                  )
                  Text(
                    text = stringResource(
                      R.string.desktop_perf_sheet_cap_release,
                      hookCapabilityText(releaseStatus),
                    ),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                  )
                  Text(
                    text = stringResource(
                      R.string.desktop_perf_sheet_cap_bg_prio,
                      hookCapabilityText(bgPriorityStatus),
                    ),
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceSecondary,
                  )
                }
                if (needsRestart) {
                  Os4InsetDivider(start = 16.dp)
                  val press = rememberOs4PressSource()
                  BasicComponent(
                    title = stringResource(R.string.desktop_perf_restart_card_action),
                    summary = stringResource(R.string.desktop_perf_restart_card_action_summary),
                    role = Role.Button,
                    onClick = {
                      pendingOpenLauncherSettings = true
                      onDismissRequest()
                    },
                    interactionSource = press,
                    endActions = { Os4TrailingChevron() },
                    modifier = Modifier.fillMaxWidth().glassPress(press),
                  )
                }
              }
            }
          }
        }
      }
    }
    Os4DialogButton(
      text = stringResource(R.string.desktop_perf_sheet_done),
      onClick = onDismissRequest,
      role = GlassDialogButtonRole.Primary,
      modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    )
  }
}

@Composable
private fun PerformanceIssueCard(
  @StringRes title: Int,
  @StringRes problem: Int,
  @StringRes toggle: Int,
  @StringRes effect: Int,
  pillText: String,
  pillColor: Color,
) {
  GlassCard(
    modifier = Modifier.fillMaxWidth(),
    cornerRadius = 20.dp,
    insideMargin = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
  ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = stringResource(title),
          style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
          color = MiuixTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
        )
        MetadataPill(pillText, pillColor, compact = true)
      }
      Text(
        text = stringResource(problem),
        style = MiuixTheme.textStyles.body2.copy(lineHeight = 20.sp, lineBreak = LineBreak.Paragraph),
        color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.86f),
      )
      Text(
        text = stringResource(toggle),
        style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
        color = MiuixTheme.colorScheme.primary,
      )
      Text(
        text = stringResource(effect),
        style = MiuixTheme.textStyles.footnote1.copy(lineHeight = 18.sp, lineBreak = LineBreak.Paragraph),
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
}

@Composable
private fun nativeIssuePillText(status: DesktopFeatureStatus, enabled: Boolean): String = stringResource(
  when (status) {
    DesktopFeatureStatus.RESTART_REQUIRED -> R.string.desktop_perf_status_restart_pill
    DesktopFeatureStatus.UNAVAILABLE -> R.string.desktop_status_unavailable
    DesktopFeatureStatus.ACCEPTED -> if (enabled) R.string.desktop_perf_pill_on else R.string.desktop_perf_pill_off
    DesktopFeatureStatus.PENDING, DesktopFeatureStatus.SAVING -> R.string.launcher_glass_pending
    else -> if (enabled) R.string.desktop_perf_pill_on else R.string.desktop_perf_pill_off
  },
)

@Composable
private fun nativeIssuePillColor(status: DesktopFeatureStatus, enabled: Boolean): Color = when (status) {
  DesktopFeatureStatus.RESTART_REQUIRED -> desktopStatusColor(StatusTone.WARNING)
  DesktopFeatureStatus.UNAVAILABLE -> MiuixTheme.colorScheme.onSurfaceSecondary
  DesktopFeatureStatus.ACCEPTED -> if (enabled) desktopStatusColor(StatusTone.READY)
  else MiuixTheme.colorScheme.onSurfaceSecondary
  else -> desktopPillColor(status)
}

@Composable
private fun hookCapabilityText(status: DesktopFeatureStatus): String = stringResource(
  when (status) {
    DesktopFeatureStatus.RESTART_REQUIRED -> R.string.desktop_perf_sheet_cap_restart
    DesktopFeatureStatus.UNAVAILABLE -> R.string.desktop_perf_sheet_cap_unsupported
    DesktopFeatureStatus.ACCEPTED, DesktopFeatureStatus.PENDING, DesktopFeatureStatus.SAVING ->
      R.string.desktop_perf_sheet_cap_supported
    else -> R.string.desktop_perf_sheet_cap_unknown
  },
)

@Composable
private fun PerformanceSettingsGroup(@StringRes title: Int, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SmallTitle(stringResource(title), modifier = Modifier.semantics { heading() })
    content()
  }
}
