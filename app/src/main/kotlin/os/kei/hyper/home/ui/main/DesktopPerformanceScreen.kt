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
import os.kei.hyper.home.ui.components.LocalOs4SheetHeaderPadding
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
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4SheetHeaderTabHorizontalPadding
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.data.SupportedLaunchers
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class PerformancePage(
  val route: String,
  @param:StringRes val title: Int,
  @param:StringRes val summary: Int,
) {
  BACKGROUND("background", R.string.desktop_perf_background, R.string.desktop_perf_background_summary),
  VISIBILITY("visibility", R.string.desktop_perf_visibility, R.string.desktop_perf_visibility_summary),
  TRANSITIONS("transitions", R.string.desktop_perf_transitions, R.string.desktop_perf_transitions_summary),
}

private class PerformanceOption(
  val page: PerformancePage,
  val tag: String,
  @param:StringRes val label: Int,
  @param:StringRes val title: Int,
  @param:StringRes val summary: Int,
  @param:StringRes val explanation: Int,
  @param:StringRes val restart: Int,
  @param:StringRes val unavailable: Int,
  val supported: Boolean?,
  val status: DesktopFeatureStatus,
  val checked: Boolean,
  @param:StringRes val capability: Int,
  @param:StringRes val issueTitle: Int = label,
  @param:StringRes val issueProblem: Int = summary,
  @param:StringRes val issueToggle: Int = title,
  @param:StringRes val issueEffect: Int = explanation,
  val change: (Boolean) -> LauncherPerformanceChoice,
)

@Composable
internal fun DesktopPerformanceContent(
  model: HomeViewModel,
  page: PerformancePage?,
  onOpen: (PerformancePage) -> Unit,
) {
  val context = LocalContext.current
  val state by model.launcherPerformance.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val refreshing by model.refreshing.collectAsStateWithLifecycle()
  val appPreferences by model.preferences.state.collectAsStateWithLifecycle()
  val launcherVersion by rememberLauncherVersionLabel(
    refreshes[5]?.completedAt,
    framework.snapshot?.activeLauncherPackage,
    framework.snapshot?.openMiuiHomeActive,
  )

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
  val folderBlurSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.FOLDER_BLUR)
  val drawerBlurSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DRAWER_BLUR)
  val drawerIdleSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DRAWER_IDLE)
  val carouselIdleSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.CAROUSEL_IDLE)
  val mamlTickerIdleSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.MAML_TICKER_IDLE)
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
  val folderBlurStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopFolderBlurStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.folderBlur,
    refreshes[5],
  )
  val drawerBlurStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopDrawerBlurStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.drawerBlur,
    refreshes[5],
  )
  val drawerIdleStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopDrawerIdleStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.drawerIdle,
    refreshes[5],
  )
  val carouselIdleStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopCarouselIdleStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.carouselIdle,
    refreshes[5],
  )
  val mamlTickerIdleStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopMamlTickerIdleStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    effectiveChoice.mamlTickerIdle,
    refreshes[5],
  )
  val options = listOf(
    PerformanceOption(
      PerformancePage.BACKGROUND, "maml-share", R.string.desktop_perf_pill_share,
      R.string.desktop_perf_maml_share_title, R.string.desktop_perf_maml_share_summary,
      R.string.desktop_perf_maml_share_help, R.string.desktop_perf_maml_share_restart,
      R.string.desktop_perf_maml_share_unavailable, shareSupported, shareStatus,
      effectiveChoice.mamlZipShare, R.string.desktop_perf_sheet_cap_share,
      R.string.desktop_perf_issue_share_title, R.string.desktop_perf_issue_share_problem,
      R.string.desktop_perf_issue_share_toggle, R.string.desktop_perf_issue_share_effect,
    ) { effectiveChoice.copy(mamlZipShare = it) },
    PerformanceOption(
      PerformancePage.BACKGROUND, "maml-release", R.string.desktop_perf_pill_release,
      R.string.desktop_perf_maml_release_title, R.string.desktop_perf_maml_release_summary,
      R.string.desktop_perf_maml_release_help, R.string.desktop_perf_maml_release_restart,
      R.string.desktop_perf_maml_release_unavailable, releaseSupported, releaseStatus,
      effectiveChoice.mamlZipRelease, R.string.desktop_perf_sheet_cap_release,
      R.string.desktop_perf_issue_release_title, R.string.desktop_perf_issue_release_problem,
      R.string.desktop_perf_issue_release_toggle, R.string.desktop_perf_issue_release_effect,
    ) { effectiveChoice.copy(mamlZipRelease = it) },
    PerformanceOption(
      PerformancePage.BACKGROUND, "bg-priority", R.string.desktop_perf_pill_bg_prio,
      R.string.desktop_perf_bg_prio_title, R.string.desktop_perf_bg_prio_summary,
      R.string.desktop_perf_bg_prio_help, R.string.desktop_perf_bg_prio_restart,
      R.string.desktop_perf_bg_prio_unavailable, bgPrioritySupported, bgPriorityStatus,
      effectiveChoice.bgThreadPriority, R.string.desktop_perf_sheet_cap_bg_prio,
      R.string.desktop_perf_issue_bg_prio_title, R.string.desktop_perf_issue_bg_prio_problem,
      R.string.desktop_perf_issue_bg_prio_toggle, R.string.desktop_perf_issue_bg_prio_effect,
    ) { effectiveChoice.copy(bgThreadPriority = it) },
    PerformanceOption(
      PerformancePage.VISIBILITY, "maml-ticker-idle", R.string.desktop_perf_pill_maml_ticker_idle,
      R.string.desktop_perf_maml_ticker_idle_title, R.string.desktop_perf_maml_ticker_idle_summary,
      R.string.desktop_perf_maml_ticker_idle_help, R.string.desktop_perf_maml_ticker_idle_restart,
      R.string.desktop_perf_maml_ticker_idle_unavailable, mamlTickerIdleSupported, mamlTickerIdleStatus,
      effectiveChoice.mamlTickerIdle, R.string.desktop_perf_sheet_cap_maml_ticker_idle,
      R.string.desktop_perf_issue_maml_ticker_idle_title, R.string.desktop_perf_issue_maml_ticker_idle_problem,
      R.string.desktop_perf_issue_maml_ticker_idle_toggle, R.string.desktop_perf_issue_maml_ticker_idle_effect,
    ) { effectiveChoice.copy(mamlTickerIdle = it) },
    PerformanceOption(
      PerformancePage.VISIBILITY, "drawer-idle", R.string.desktop_perf_pill_drawer_idle,
      R.string.desktop_perf_drawer_idle_title, R.string.desktop_perf_drawer_idle_summary,
      R.string.desktop_perf_drawer_idle_help, R.string.desktop_perf_bg_prio_restart,
      R.string.desktop_perf_drawer_idle_unavailable, drawerIdleSupported, drawerIdleStatus,
      effectiveChoice.drawerIdle, R.string.desktop_perf_sheet_cap_drawer_idle,
    ) { effectiveChoice.copy(drawerIdle = it) },
    PerformanceOption(
      PerformancePage.VISIBILITY, "carousel-idle", R.string.desktop_perf_pill_carousel_idle,
      R.string.desktop_perf_carousel_idle_title, R.string.desktop_perf_carousel_idle_summary,
      R.string.desktop_perf_carousel_idle_help, R.string.desktop_perf_bg_prio_restart,
      R.string.desktop_perf_carousel_idle_unavailable, carouselIdleSupported, carouselIdleStatus,
      effectiveChoice.carouselIdle, R.string.desktop_perf_sheet_cap_carousel_idle,
    ) { effectiveChoice.copy(carouselIdle = it) },
    PerformanceOption(
      PerformancePage.TRANSITIONS, "folder-blur", R.string.desktop_perf_pill_folder_blur,
      R.string.desktop_perf_folder_blur_title, R.string.desktop_perf_folder_blur_summary,
      R.string.desktop_perf_folder_blur_help, R.string.desktop_perf_bg_prio_restart,
      R.string.desktop_perf_blur_unavailable, folderBlurSupported, folderBlurStatus,
      effectiveChoice.folderBlur, R.string.desktop_perf_sheet_cap_folder_blur,
    ) { effectiveChoice.copy(folderBlur = it) },
    PerformanceOption(
      PerformancePage.TRANSITIONS, "drawer-blur", R.string.desktop_perf_pill_drawer_blur,
      R.string.desktop_perf_drawer_blur_title, R.string.desktop_perf_drawer_blur_summary,
      R.string.desktop_perf_drawer_blur_help, R.string.desktop_perf_bg_prio_restart,
      R.string.desktop_perf_blur_unavailable, drawerBlurSupported, drawerBlurStatus,
      effectiveChoice.drawerBlur, R.string.desktop_perf_sheet_cap_drawer_blur,
    ) { effectiveChoice.copy(drawerBlur = it) },
  )
  val needsRestartPrompt = options.any { it.status == DesktopFeatureStatus.RESTART_REQUIRED }

  var showDiagnostics by remember { mutableStateOf(false) }
  var diagnosticsTab by remember { mutableIntStateOf(0) }
  val openDiagnostics: (Int) -> Unit = { tab ->
    diagnosticsTab = tab
    showDiagnostics = true
  }

  val group = if (page == null) options else options.filter { it.page == page }
  if (framework.snapshot?.openMiuiHomeActive == true) {
    StatusOverviewCard(
      title = stringResource(R.string.launcher_switch_desktop_section_paused_title),
      summary = stringResource(R.string.launcher_switch_desktop_section_paused_summary),
      details = emptyList(),
      tone = StatusTone.READY,
      onRefresh = { model.refresh(5, DesktopSection.PERFORMANCE) },
      modifier = Modifier.testTag("desktop.status.performance.open_miui_home"),
    )
  }
  if (page == null) {
    PerformanceSettingsGroup(R.string.desktop_perf_group_native) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        PerformancePage.entries.forEachIndexed { index, target ->
          if (index > 0) Os4InsetDivider()
          val (icon, tint) = when (target) {
            PerformancePage.BACKGROUND -> MiuixIcons.Symbol.Rocket.toCachedImageVector() to Os4BadgePalette.Blue
            PerformancePage.VISIBILITY -> actionIcon(PageActionIcon.APPS) to Os4BadgePalette.Teal
            PerformancePage.TRANSITIONS -> actionIcon(PageActionIcon.CUSTOMIZE) to Os4BadgePalette.Orange
          }
          val targetOptions = options.filter { it.page == target }
          Os4NavigationRow(
            title = stringResource(target.title),
            summary = stringResource(target.summary),
            icon = icon,
            tint = tint,
            badgeText = performanceBadge(targetOptions),
            modifier = Modifier.testTag("desktop.performance.open.${target.route}"),
            onClick = { onOpen(target) },
          )
        }
      }
    }
    Os4AnimatedVisibility(visible = needsRestartPrompt, label = "desktop-perf-restart-card") {
      LauncherRestartNoticeCard(
        onOpenLauncherSettings = { openLauncherAppInfo(context, framework.snapshot?.activeLauncherPackage) },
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

  } else {
    DesktopPerformanceStatusCard(
      page = page,
      options = group,
      onOpenDiagnostics = { openDiagnostics(0) },
      onRefresh = { model.refresh(5, DesktopSection.PERFORMANCE) },
    )
    if (group.any { it.status == DesktopFeatureStatus.RESTART_REQUIRED }) {
      LauncherRestartNoticeCard(
        onOpenLauncherSettings = { openLauncherAppInfo(context, framework.snapshot?.activeLauncherPackage) },
      )
    }
    LauncherMamlPerformanceCard(
      options = group,
      state = state,
      inScope = inScope,
      scopeChecking = scopeChecking,
      readFailed = framework.readFailed,
      onSave = model.launcherPerformance::save,
      onRetry = {
        state.pending?.let(model.launcherPerformance::save) ?: model.readLauncherPerformanceSettings()
      },
    )
    if (page == PerformancePage.BACKGROUND) {
      PerformanceSettingsGroup(R.string.maml_hd_scale_section_title) {
        MamlHdScaleSettingsCard(model)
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
    options = group,
    idleRateEnabled = appPreferences.dynamicIconIdleRate.takeIf { page == null },
    needsRestart = group.any { it.status == DesktopFeatureStatus.RESTART_REQUIRED },
    refreshing = 5 in refreshing || framework.checking || runtime.checking,
    onRefresh = { model.refresh(5, DesktopSection.PERFORMANCE) },
    onOpenLauncherSettings = { openLauncherAppInfo(context, framework.snapshot?.activeLauncherPackage) },
  )
}

internal fun openLauncherAppInfo(context: Context, activeLauncherPackage: String? = null) {
  val launcher = activeLauncherPackage ?: SupportedLaunchers.resolveActiveSystemLauncher(context) ?: return
  try {
    val intent = Intent(
      Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
      Uri.fromParts("package", launcher, null),
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    context.startActivity(intent)
  } catch (_: RuntimeException) {
    // Ignore when the system Settings handler is unavailable.
  }
}

@Composable
private fun LauncherRestartNoticeCard(onOpenLauncherSettings: () -> Unit) {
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
        endActions = { Os4TrailingChevron() },
        modifier = Modifier.testTag("desktop.performance.open-launcher-settings"),
      )
    }
  }
}

@Composable
private fun performanceBadge(options: List<PerformanceOption>): String {
  return when (performanceGroupStatus(options.map { it.status })) {
    DesktopFeatureStatus.ERROR -> stringResource(R.string.desktop_status_error)
    DesktopFeatureStatus.RESTART_REQUIRED -> stringResource(R.string.desktop_perf_status_restart_pill)
    DesktopFeatureStatus.OUT_OF_SCOPE -> stringResource(R.string.desktop_status_not_ready)
    DesktopFeatureStatus.UNAVAILABLE -> stringResource(R.string.desktop_status_unavailable)
    DesktopFeatureStatus.ACCEPTED -> {
      val available = options.filter { it.status == DesktopFeatureStatus.ACCEPTED }
      "${available.count { it.checked }}/${available.size}"
    }
    else -> stringResource(R.string.desktop_connection_checking)
  }
}

@Composable
private fun DesktopPerformanceStatusCard(
  page: PerformancePage,
  options: List<PerformanceOption>,
  onOpenDiagnostics: () -> Unit,
  onRefresh: () -> Unit,
) {
  val status = performanceGroupStatus(options.map { it.status })
  val restart = status == DesktopFeatureStatus.RESTART_REQUIRED
  val error = status == DesktopFeatureStatus.ERROR
  val checking = status == DesktopFeatureStatus.CHECKING
  val tone = when (status) {
    DesktopFeatureStatus.ERROR -> StatusTone.ERROR
    DesktopFeatureStatus.CHECKING -> StatusTone.CHECKING
    DesktopFeatureStatus.ACCEPTED -> StatusTone.READY
    else -> StatusTone.WARNING
  }
  StatusOverviewCard(
    title = stringResource(when {
      error -> R.string.desktop_perf_status_error_title
      restart -> R.string.desktop_perf_status_restart_title
      checking -> R.string.desktop_perf_status_checking_title
      status == DesktopFeatureStatus.UNAVAILABLE -> R.string.desktop_status_unavailable
      status == DesktopFeatureStatus.OUT_OF_SCOPE -> R.string.desktop_status_not_ready
      else -> R.string.desktop_perf_group_status
    }),
    summary = stringResource(when {
      error -> R.string.desktop_perf_status_error_summary
      restart -> R.string.desktop_perf_status_restart_summary
      checking -> R.string.desktop_perf_status_checking_summary
      else -> page.summary
    }),
    details = emptyList(),
    tone = tone,
    onRefresh = onRefresh,
    onOpen = onOpenDiagnostics,
    actionLabel = stringResource(R.string.desktop_perf_status_open_action),
    modifier = Modifier.testTag("desktop.status.performance.${page.route}"),
    badgeContent = {
      options.forEach { option ->
        val value = stringResource(if (option.checked) R.string.desktop_perf_pill_on else R.string.desktop_perf_pill_off)
        MetadataPill(
          desktopStatusBadge(stringResource(option.label), value, option.status),
          desktopPillColor(option.status),
          Modifier.testTag("desktop.performance.${option.tag}.status"),
        )
      }
    },
  )
}

@Composable
private fun LauncherMamlPerformanceCard(
  options: List<PerformanceOption>,
  state: LauncherPerformanceUiState,
  inScope: Boolean,
  scopeChecking: Boolean,
  readFailed: Boolean,
  onSave: (LauncherPerformanceChoice) -> Unit,
  onRetry: () -> Unit,
) {
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      options.forEachIndexed { index, option ->
        if (index > 0) Os4InsetDivider(start = 16.dp)
        val tag = "desktop.performance.${option.tag}"
        Os4ExplainedSwitchPreference(
          title = stringResource(option.title),
          summary = stringResource(when {
            readFailed -> R.string.theme_effects_read_failed
            scopeChecking -> R.string.scope_loading
            !inScope -> R.string.desktop_perf_maml_share_scope
            option.status == DesktopFeatureStatus.RESTART_REQUIRED -> option.restart
            option.supported == false -> option.unavailable
            else -> option.summary
          }),
          explanation = stringResource(option.explanation),
          checked = option.checked,
          enabled = desktopControlEnabled(
            inScope = inScope,
            saving = state.saving,
            unavailable = state.unavailable,
            hasSaved = state.saved != null,
            supported = option.supported,
            scopeChecking = scopeChecking,
          ),
          tag = tag,
          onCheckedChange = { onSave(option.change(it)) },
        )
        DesktopSettingProgress(option.status, tag = "$tag.progress")
      }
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
  options: List<PerformanceOption>,
  idleRateEnabled: Boolean?,
  needsRestart: Boolean,
  refreshing: Boolean,
  onRefresh: () -> Unit,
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
  val tabInset = os4SheetHeaderTabHorizontalPadding(24.dp)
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
    endAction = {
      Os4RefreshIconButton(
        busy = refreshing,
        onClick = onRefresh,
        contentDescription = stringResource(R.string.status_refresh),
        modifier = Modifier.testTag("desktop.performance.diagnostics.refresh"),
      )
    },
    headerBottomContent = {
      Os4ViewTabs(
        items = tabs,
        selectedIndex = activeTab,
        onSelect = onSelectTab,
        modifier = Modifier.fillMaxWidth().padding(horizontal = tabInset),
      )
    },
    footer = {
      Os4DialogButton(
        text = stringResource(R.string.desktop_perf_sheet_done),
        onClick = onDismissRequest,
        role = GlassDialogButtonRole.Primary,
        modifier = Modifier.fillMaxWidth(),
      )
    },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(activeScroll)
        .padding(LocalOs4SheetHeaderPadding.current)
        .padding(bottom = 12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Crossfade(
        targetState = activeTab,
        label = "desktop-perf-sheet-tab",
      ) { tab ->
        if (tab == 0) {
          val multiGroup = options.map { it.page }.distinct().size > 1
          Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (multiGroup) {
              PerformancePage.entries.forEach { groupPage ->
                val groupOptions = options.filter { it.page == groupPage }
                if (groupOptions.isNotEmpty()) {
                  SmallTitle(
                    text = stringResource(groupPage.title),
                    insideMargin = PaddingValues(horizontal = 4.dp, vertical = 4.dp),
                  )
                  groupOptions.forEach { option ->
                    PerformanceIssueCard(
                      title = option.issueTitle,
                      problem = option.issueProblem,
                      toggle = option.issueToggle,
                      effect = option.issueEffect,
                      pillText = nativeIssuePillText(option.status, option.checked),
                      pillColor = nativeIssuePillColor(option.status, option.checked),
                    )
                  }
                }
              }
            } else {
              options.forEach { option ->
                PerformanceIssueCard(
                  title = option.issueTitle,
                  problem = option.issueProblem,
                  toggle = option.issueToggle,
                  effect = option.issueEffect,
                  pillText = nativeIssuePillText(option.status, option.checked),
                  pillColor = nativeIssuePillColor(option.status, option.checked),
                )
              }
            }
            if (idleRateEnabled != null) {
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
                HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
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
                  verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                  Text(
                    text = stringResource(R.string.desktop_perf_sheet_runtime_heading),
                    style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
                    color = MiuixTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(bottom = 6.dp),
                  )
                  DashboardDetail(
                    title = stringResource(R.string.desktop_tools_launcher),
                    value = launcherVersion ?: stringResource(R.string.desktop_connection_version_unknown),
                  )
                  if (launcherPid != null && launcherPid > 0) {
                    DashboardDetailDivider()
                    DashboardDetail(
                      title = "PID",
                      value = launcherPid.toString(),
                    )
                  }
                  options.forEach { option ->
                    DashboardDetailDivider()
                    val capTone = when {
                      option.status == DesktopFeatureStatus.RESTART_REQUIRED -> desktopStatusColor(StatusTone.WARNING)
                      option.supported == true -> desktopStatusColor(StatusTone.READY)
                      else -> MiuixTheme.colorScheme.onSurfaceSecondary
                    }
                    DashboardDetail(
                      title = stringResource(option.label),
                      value = hookCapabilityText(option.supported, option.status),
                      pillColor = capTone,
                    )
                  }
                }
                if (needsRestart) {
                  Os4InsetDivider(start = 16.dp)
                  BasicComponent(
                    title = stringResource(R.string.desktop_perf_restart_card_action),
                    summary = stringResource(R.string.desktop_perf_restart_card_action_summary),
                    role = Role.Button,
                    onClick = {
                      pendingOpenLauncherSettings = true
                      onDismissRequest()
                    },
                    endActions = { Os4TrailingChevron() },
                    modifier = Modifier.fillMaxWidth(),
                  )
                }
              }
            }
          }
        }
      }
    }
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
    DesktopFeatureStatus.OUT_OF_SCOPE -> R.string.desktop_status_not_ready
    DesktopFeatureStatus.LOADING -> R.string.theme_effects_loading
    DesktopFeatureStatus.CHECKING -> R.string.desktop_status_checking
    DesktopFeatureStatus.ERROR -> R.string.desktop_status_error
    DesktopFeatureStatus.READ_FAILED -> R.string.desktop_status_read_failed
    DesktopFeatureStatus.TIMED_OUT -> R.string.desktop_status_timeout
    DesktopFeatureStatus.UNKNOWN,
    DesktopFeatureStatus.LAYOUT_UNAVAILABLE,
    DesktopFeatureStatus.HORIZONTAL_PADDING_UNAVAILABLE -> R.string.desktop_status_unknown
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
private fun hookCapabilityText(supported: Boolean?, status: DesktopFeatureStatus): String = stringResource(
  when {
    status == DesktopFeatureStatus.RESTART_REQUIRED -> R.string.desktop_perf_sheet_cap_restart
    supported == true -> R.string.desktop_perf_sheet_cap_supported
    supported == false -> R.string.desktop_perf_sheet_cap_unsupported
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
