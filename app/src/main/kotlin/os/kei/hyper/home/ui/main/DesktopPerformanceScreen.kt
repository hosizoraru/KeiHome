package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.LauncherPerformanceChoice
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4ExplanationLink
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DesktopPerformanceContent(model: HomeViewModel) {
  val state by model.launcherPerformance.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val appPreferences by model.preferences.state.collectAsStateWithLifecycle()
  val launcherVersion by rememberLauncherVersionLabel(refreshes[5]?.completedAt)

  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val shareSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.MAML_ZIP_SHARE)
  val releaseSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.MAML_ZIP_RELEASE)

  val effectiveChoice = state.pending ?: state.saved ?: LauncherPerformanceChoice()
  val shareStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopMamlZipShareStatus(state, runtime, inScope, now, version, scopeChecking),
    effectiveChoice.mamlZipShare,
    refreshes[5],
  )
  val releaseStatus = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopMamlZipReleaseStatus(state, runtime, inScope, now, version, scopeChecking),
    effectiveChoice.mamlZipRelease,
    refreshes[5],
  )

  var showDiagnostics by remember { mutableStateOf(false) }

  DesktopPerformanceStatusCard(
    shareEnabled = effectiveChoice.mamlZipShare,
    releaseEnabled = effectiveChoice.mamlZipRelease,
    idleRateEnabled = appPreferences.dynamicIconIdleRate,
    shareStatus = shareStatus,
    releaseStatus = releaseStatus,
    onOpenDiagnostics = { showDiagnostics = true },
    onRefresh = { model.refresh(5, DesktopSection.PERFORMANCE) },
  )

  PerformanceSettingsGroup(R.string.desktop_perf_group_native) {
    LauncherMamlPerformanceCard(
      state = state,
      effectiveChoice = effectiveChoice,
      inScope = inScope,
      scopeChecking = scopeChecking,
      readFailed = framework.readFailed,
      shareSupported = shareSupported,
      releaseSupported = releaseSupported,
      shareStatus = shareStatus,
      releaseStatus = releaseStatus,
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

  Text(
    text = stringResource(R.string.desktop_perf_footer_note),
    modifier = Modifier.padding(horizontal = 4.dp),
    style = MiuixTheme.textStyles.footnote1,
    color = MiuixTheme.colorScheme.onSurfaceSecondary,
  )

  DesktopPerformanceDiagnosticsSheet(
    show = showDiagnostics,
    onDismissRequest = { showDiagnostics = false },
    launcherVersion = launcherVersion,
    shareSupported = shareSupported,
    releaseSupported = releaseSupported,
    shareEnabled = effectiveChoice.mamlZipShare,
    releaseEnabled = effectiveChoice.mamlZipRelease,
    idleRateEnabled = appPreferences.dynamicIconIdleRate,
  )
}

@Composable
private fun DesktopPerformanceStatusCard(
  shareEnabled: Boolean,
  releaseEnabled: Boolean,
  idleRateEnabled: Boolean,
  shareStatus: DesktopFeatureStatus,
  releaseStatus: DesktopFeatureStatus,
  onOpenDiagnostics: () -> Unit,
  onRefresh: () -> Unit,
) {
  val nativeStatuses = listOf(shareStatus, releaseStatus)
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
  val enabledCount = listOf(
    shareEnabled && shareStatus != DesktopFeatureStatus.UNAVAILABLE,
    releaseEnabled && releaseStatus != DesktopFeatureStatus.UNAVAILABLE,
    idleRateEnabled,
  ).count { it }
  val totalAvailable = listOf(
    shareStatus != DesktopFeatureStatus.UNAVAILABLE,
    releaseStatus != DesktopFeatureStatus.UNAVAILABLE,
    true,
  ).count { it }

  val tone = when {
    hasError -> StatusTone.ERROR
    isChecking -> StatusTone.CHECKING
    enabledCount > 0 -> StatusTone.READY
    else -> StatusTone.WARNING
  }
  val title = stringResource(
    when {
      hasError -> R.string.desktop_perf_status_error_title
      isChecking -> R.string.desktop_perf_status_checking_title
      enabledCount == 0 -> R.string.desktop_perf_status_idle_title
      enabledCount >= totalAvailable -> R.string.desktop_perf_status_all_title
      else -> R.string.desktop_perf_status_partial_title
    },
  )
  val summary = when {
    hasError -> stringResource(R.string.desktop_perf_status_error_summary)
    isChecking -> stringResource(R.string.desktop_perf_status_checking_summary)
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
  shareStatus: DesktopFeatureStatus,
  releaseStatus: DesktopFeatureStatus,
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

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.desktop_perf_maml_share_title),
        summary = when {
          readFailed -> stringResource(R.string.theme_effects_read_failed)
          scopeChecking -> stringResource(R.string.scope_loading)
          !inScope -> stringResource(R.string.desktop_perf_maml_share_scope)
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
        Text(
          text = stringResource(R.string.desktop_perf_idle_rate_apply_note),
          modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
          style = MiuixTheme.textStyles.footnote2,
          color = MiuixTheme.colorScheme.primary,
        )
      }
    }
  }
}

@Composable
private fun DesktopPerformanceDiagnosticsSheet(
  show: Boolean,
  onDismissRequest: () -> Unit,
  launcherVersion: String?,
  shareSupported: Boolean?,
  releaseSupported: Boolean?,
  shareEnabled: Boolean,
  releaseEnabled: Boolean,
  idleRateEnabled: Boolean,
) {
  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismissRequest,
    title = stringResource(R.string.desktop_perf_sheet_title),
    summary = stringResource(R.string.desktop_perf_sheet_summary),
    modifier = Modifier.testTag("desktop.performance.diagnostics"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      SheetSectionHeading(R.string.desktop_perf_sheet_issues_heading)
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          PerformanceIssueRow(
            title = R.string.desktop_perf_issue_share_title,
            problem = R.string.desktop_perf_issue_share_problem,
            toggle = R.string.desktop_perf_issue_share_toggle,
            effect = R.string.desktop_perf_issue_share_effect,
            active = shareEnabled && shareSupported != false,
          )
          Os4InsetDivider(start = 0.dp)
          PerformanceIssueRow(
            title = R.string.desktop_perf_issue_release_title,
            problem = R.string.desktop_perf_issue_release_problem,
            toggle = R.string.desktop_perf_issue_release_toggle,
            effect = R.string.desktop_perf_issue_release_effect,
            active = releaseEnabled && releaseSupported != false,
          )
          Os4InsetDivider(start = 0.dp)
          PerformanceIssueRow(
            title = R.string.desktop_perf_issue_idle_title,
            problem = R.string.desktop_perf_issue_idle_problem,
            toggle = R.string.desktop_perf_issue_idle_toggle,
            effect = R.string.desktop_perf_issue_idle_effect,
            active = idleRateEnabled,
          )
        }
      }

      SheetSectionHeading(R.string.desktop_perf_sheet_builtin_heading)
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Text(
          text = stringResource(R.string.desktop_perf_sheet_builtin_body),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.88f),
        )
      }

      SheetSectionHeading(R.string.desktop_perf_sheet_runtime_heading)
      GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Text(
            text = stringResource(
              R.string.desktop_perf_sheet_launcher_version,
              launcherVersion ?: stringResource(R.string.desktop_connection_version_unknown),
            ),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurface,
          )
          Text(
            text = stringResource(
              R.string.desktop_perf_sheet_cap_share,
              capabilityStatusText(shareSupported),
            ),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
          Text(
            text = stringResource(
              R.string.desktop_perf_sheet_cap_release,
              capabilityStatusText(releaseSupported),
            ),
            style = MiuixTheme.textStyles.body2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
    }
  }
}

@Composable
private fun PerformanceIssueRow(
  @StringRes title: Int,
  @StringRes problem: Int,
  @StringRes toggle: Int,
  @StringRes effect: Int,
  active: Boolean,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Text(
      text = stringResource(title),
      style = MiuixTheme.textStyles.subtitle.copy(fontWeight = FontWeight.SemiBold),
      color = MiuixTheme.colorScheme.onSurface,
    )
    Text(
      text = stringResource(problem),
      style = MiuixTheme.textStyles.body2,
      color = MiuixTheme.colorScheme.onSurface.copy(alpha = 0.86f),
    )
    Text(
      text = stringResource(toggle),
      style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
      color = if (active) desktopStatusColor(StatusTone.READY) else MiuixTheme.colorScheme.primary,
    )
    Text(
      text = stringResource(effect),
      style = MiuixTheme.textStyles.footnote1,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
  }
}

@Composable
private fun capabilityStatusText(supported: Boolean?): String = stringResource(
  when (supported) {
    true -> R.string.desktop_perf_sheet_cap_supported
    false -> R.string.desktop_perf_sheet_cap_unsupported
    null -> R.string.desktop_perf_sheet_cap_unknown
  },
)

@Composable
private fun SheetSectionHeading(@StringRes title: Int) {
  Text(
    text = stringResource(title),
    modifier = Modifier.padding(start = 4.dp, top = 4.dp).semantics { heading() },
    style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.Medium),
    color = MiuixTheme.colorScheme.onSurfaceSecondary,
  )
}

@Composable
private fun PerformanceSettingsGroup(@StringRes title: Int, content: @Composable () -> Unit) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SmallTitle(stringResource(title), modifier = Modifier.semantics { heading() })
    content()
  }
}
