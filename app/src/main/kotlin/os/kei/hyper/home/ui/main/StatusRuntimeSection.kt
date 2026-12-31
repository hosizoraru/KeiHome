package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.libxposed.service.HookedTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.InitialActivationStatus
import os.kei.hyper.home.status.IconRefreshReceipt
import os.kei.hyper.home.status.PendingFrameworkTarget
import os.kei.hyper.home.status.RetirementSnapshot.Maintenance
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun RuntimeStatusSection(
  framework: FrameworkCardState,
  runtime: RuntimeStatusUiState,
  onRefresh: () -> Unit,
  onOpenEnvironment: (() -> Unit)?,
  activation: InitialActivationStatus,
  onOpenGuide: () -> Unit,
  deviceEnvironment: AboutDeviceDetails? = null,
  allowFallbackDeviceLoad: Boolean = true,
  reloadingTargets: Set<String> = emptySet(),
  onReloadTarget: ((String, Int) -> Unit)? = null,
) {
  val current = when {
    framework.connected && !framework.readFailed -> runtime
    framework.checking -> RuntimeStatusUiState(checking = true)
    else -> RuntimeStatusUiState()
  }
  val checkedAt = current.report?.checkedAtElapsed
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var elapsed by remember(checkedAt) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
  // Wake once at expiry, and immediately on resume. No dashboard-wide polling clock.
  LaunchedEffect(checkedAt, lifecycle) {
    if (checkedAt == null) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        val now = SystemClock.elapsedRealtime()
        elapsed = now
        if (now < checkedAt) break
        val remaining = RuntimeStatusReport.FRESHNESS_MS - (now - checkedAt)
        if (remaining < 0L) break
        delay(remaining + 1L)
      }
    }
  }
  val native by remember(current) {
    derivedStateOf { runtimeCardState(current, maxOf(elapsed, SystemClock.elapsedRealtime())) }
  }
  FrameworkHero(framework, native, onRefresh, onOpenEnvironment, activation, deviceEnvironment, allowFallbackDeviceLoad)
  Os4AnimatedVisibility(visible = activation != InitialActivationStatus.COMPLETE, label = "status-activation") {
    Card(Modifier.fillMaxWidth().testTag("status.activation"), insideMargin = PaddingValues(16.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          stringResource(if (activation == InitialActivationStatus.UNKNOWN)
            R.string.activation_reboot_unknown else R.string.activation_reboot_note),
          style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
        Os4DialogButton(
          stringResource(R.string.activation_reboot_guide),
          modifier = Modifier.fillMaxWidth().testTag("status.activation.guide"),
          onClick = onOpenGuide,
        )
      }
    }
  }
  RuntimeStatusCard(
    state = framework,
    runtime = native,
    runtimeState = current,
    activation = activation,
    reloadingTargets = reloadingTargets,
    onReloadTarget = onReloadTarget,
    refreshing = framework.checking || current.checking,
    onRefresh = onRefresh,
  )
}

@Composable
private fun FrameworkHero(
  state: FrameworkCardState,
  runtime: RuntimeCardState,
  onRefresh: () -> Unit,
  onOpenEnvironment: (() -> Unit)?,
  activation: InitialActivationStatus,
  deviceEnvironment: AboutDeviceDetails? = null,
  allowFallbackDeviceLoad: Boolean = true,
) {
  val context = LocalContext.current
  val fallbackEnvironment by produceState<AboutDeviceDetails?>(
    null,
    context,
    deviceEnvironment == null && allowFallbackDeviceLoad,
  ) {
    if (deviceEnvironment == null && allowFallbackDeviceLoad) {
      value = withContext(Dispatchers.IO) { loadAboutDeviceDetails(context) }
    }
  }
  val device = deviceEnvironment ?: fallbackEnvironment
  val environmentDetails = if (device == null) emptyList() else listOfNotNull(
    device.marketName.takeIf(String::isNotBlank),
    android.os.Build.VERSION.INCREMENTAL
      .substringBeforeLast('.', android.os.Build.VERSION.INCREMENTAL)
      .takeIf(String::isNotBlank),
    device.launcherVersion?.let { version ->
      compactLauncherVersion(version, openMiuiHome = state.openMiuiHomeActive)
        ?: stringResource(R.string.desktop_connection_version_unknown)
    },
  )
  val presentation = if (activation != InitialActivationStatus.COMPLETE)
    ModuleStatusPresentation(R.string.activation_reboot_title, StatusTone.WARNING)
  else moduleStatusPresentation(state, runtime)
  val summary = when {
    state.checking -> stringResource(R.string.dashboard_reading_status)
    !state.connected -> stringResource(R.string.status_framework_disconnected)
    state.readFailed -> stringResource(R.string.status_framework_error)
    !state.reported -> stringResource(R.string.dashboard_reading_status)
    else -> stringResource(
      R.string.dashboard_framework_identity,
      state.name ?: stringResource(R.string.status_unknown),
      frameworkVersionLabel(state.frameworkVersion, state.frameworkVersionCode),
    )
  }
  val active = activation == InitialActivationStatus.COMPLETE
  val javaUpdate = state.launcherState == HookedTarget.State.STALE ||
    state.launcherState == HookedTarget.State.RELOADING
  val apiVersion = state.apiVersion?.takeIf { active && state.reported }
  val online = apiVersion != null && presentation.tone == StatusTone.READY && !javaUpdate
  val note = when {
    !active -> null
    javaUpdate -> stringResource(R.string.runtime_java_summary, targetLabel(state.launcherState, state.reported))
    state.reported && apiVersion == null -> stringResource(R.string.status_hero_load_report)
    !state.reported && state.connected && !state.readFailed -> stringResource(R.string.status_framework_pending)
    else -> null
  }
  StatusHeroSurface(
    tone = presentation.tone,
    modifier = Modifier.testTag("status.framework.card"),
    onClick = onOpenEnvironment ?: onRefresh,
    actionLabel = stringResource(if (onOpenEnvironment != null) R.string.status_open_environment else R.string.status_refresh),
  ) { accent, content ->
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp)) {
      FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(Modifier.padding(end = 8.dp).align(Alignment.CenterVertically),
          horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(stringResource(presentation.title), Modifier.align(Alignment.CenterVertically),
            style = MiuixTheme.textStyles.title2, fontWeight = FontWeight.SemiBold, color = content)
          Text(
            BuildConfig.VERSION_NAME.substringBefore('+'),
            Modifier.align(Alignment.CenterVertically).testTag("status.overview.version")
              .background(content, CircleShape).padding(horizontal = 7.dp, vertical = 2.dp),
            style = MiuixTheme.textStyles.footnote1,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.surface,
            maxLines = 1,
          )
        }
        if (online) MetadataPill(stringResource(R.string.runtime_launcher_online), accent,
          modifier = Modifier.align(Alignment.CenterVertically), compact = true,
          leadingIcon = MiuixIcons.Symbol.Ok.toCachedImageVector())
      }
      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(summary, Modifier.align(Alignment.CenterVertically), style = MiuixTheme.textStyles.body2,
          color = content.copy(alpha = 0.86f))
        if (apiVersion != null) MetadataPill(stringResource(R.string.status_hero_load_report_api, apiVersion), content,
          Modifier.align(Alignment.CenterVertically), compact = true)
      }
      if (note != null) Text(note, style = MiuixTheme.textStyles.footnote1, color = content)
      if (environmentDetails.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          environmentDetails.forEach { MetadataPill(it, content, compact = true) }
        }
      }
    }
  }
}

@Composable
private fun frameworkVersionLabel(version: String?, code: Long?): String = when {
  version != null && code != null -> stringResource(R.string.dashboard_version_pair, version, code)
  version != null -> version
  code != null -> stringResource(R.string.dashboard_version_code, code)
  else -> stringResource(R.string.dashboard_version_unknown)
}

@Composable
private fun RuntimeStatusCard(
  state: FrameworkCardState,
  runtime: RuntimeCardState,
  runtimeState: RuntimeStatusUiState,
  activation: InitialActivationStatus,
  reloadingTargets: Set<String>,
  onReloadTarget: ((String, Int) -> Unit)?,
  refreshing: Boolean,
  onRefresh: () -> Unit,
) {
  val report = runtime.report
  val loadedAccent = colorResource(if (LocalKeiHomeDarkTheme.current)
    R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
  val warningAccent = colorResource(if (LocalKeiHomeDarkTheme.current)
    R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
  val presentation = if (activation != InitialActivationStatus.COMPLETE)
    ModuleStatusPresentation(R.string.activation_reboot_title, StatusTone.WARNING)
  else moduleStatusPresentation(state, runtime)
  val badgeTint = when (presentation.tone) {
    StatusTone.READY -> loadedAccent
    StatusTone.WARNING -> warningAccent
    StatusTone.ERROR -> MiuixTheme.colorScheme.error
    StatusTone.CHECKING -> MiuixTheme.colorScheme.onSurfaceSecondary
  }
  val hasActiveFailure = state.pendingTargets.any { it.state == HookedTarget.State.FAILED }
  val pendingColor = if (hasActiveFailure) MiuixTheme.colorScheme.error else warningAccent
  val launcherPidLabel = report?.launcherPid?.let { stringResource(R.string.runtime_launcher_pid, it) }
  val apiLabel = state.apiVersion?.let { "API $it" }
  DashboardSheetCard(
    title = stringResource(R.string.dashboard_runtime),
    icon = MiuixIcons.Symbol.Link.toCachedImageVector(),
    iconTint = badgeTint,
    headerEnd = if (launcherPidLabel != null || apiLabel != null) {
      {
        Row(
          horizontalArrangement = Arrangement.spacedBy(5.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          launcherPidLabel?.let { MetadataPill(it, MiuixTheme.colorScheme.onSurfaceSecondary, compact = true) }
          apiLabel?.let { MetadataPill(it, MiuixTheme.colorScheme.primary, compact = true) }
        }
      }
    } else null,
    tag = "status.runtime",
    sheetEndAction = {
      Os4RefreshIconButton(
        busy = refreshing,
        onClick = onRefresh,
        contentDescription = stringResource(R.string.status_refresh),
        modifier = Modifier.testTag("status.runtime.sheet.refresh"),
      )
    },
    overview = {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Os4IconBadge(MiuixIcons.Symbol.Link.toCachedImageVector(), badgeTint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            stringResource(presentation.title),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            if (state.checking && !state.reported) stringResource(R.string.dashboard_reading_status)
            else listOfNotNull(state.name, frameworkVersionLabel(state.frameworkVersion, state.frameworkVersionCode))
              .joinToString(" · "),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      DashboardPillRow {
        MetadataPill(BuildConfig.VERSION_NAME.substringBefore('+'), MiuixTheme.colorScheme.primary)
        state.apiVersion?.let {
          MetadataPill(stringResource(R.string.runtime_framework_api) + " $it", MiuixTheme.colorScheme.primary)
        }
      }
    },
    footer = { sheet ->
      val suffix = if (sheet) ".sheet" else ""
      DashboardPillRow {
        DashboardStatePill(
          stringResource(R.string.dashboard_pill_system),
          targetLabel(state.systemState, state.reported, checking = state.checking),
          when (state.systemState) {
            HookedTarget.State.UP_TO_DATE -> StatusTone.READY
            HookedTarget.State.FAILED -> StatusTone.ERROR
            HookedTarget.State.RELOADING, HookedTarget.State.STALE -> StatusTone.WARNING
            null -> if (state.checking) StatusTone.CHECKING else null
          },
          "status.runtime.system$suffix",
        )
        DashboardStatePill(
          stringResource(R.string.dashboard_pill_launcher),
          stringResource(
            when {
              state.openMiuiHomeActive -> R.string.desktop_connection_open_miui_home
              runtime.kind == NativeStatusKind.READY -> R.string.dashboard_pill_ready
              else -> runtime.kind.label
            },
          ),
          when {
            state.openMiuiHomeActive -> StatusTone.READY
            runtime.kind == NativeStatusKind.READY -> StatusTone.READY
            runtime.kind == NativeStatusKind.CHECKING -> StatusTone.CHECKING
            runtime.kind == NativeStatusKind.READ_FAILED || runtime.kind == NativeStatusKind.TIMED_OUT -> StatusTone.ERROR
            runtime.kind == NativeStatusKind.NOT_REPORTED || runtime.kind == NativeStatusKind.INACTIVE_USER ||
              runtime.kind == NativeStatusKind.UNAVAILABLE -> null
            else -> StatusTone.WARNING
          },
          "status.runtime.launcher$suffix",
        )
        DashboardCallbackReceipt(report?.refresh, compact = !sheet)
        if (state.pendingTargets.isNotEmpty()) {
          MetadataPill(
            stringResource(R.string.runtime_pending_pill, state.pendingTargets.size),
            pendingColor,
            Modifier.testTag("status.runtime.pending$suffix"),
          )
        }
      }
    },
    footnote = stringResource(R.string.runtime_native_note),
  ) {
    report?.retirement?.takeIf { it.pending > 0 || it.cleared > 0 }?.let { snapshot ->
      val status = when (snapshot.maintenance) {
        Maintenance.NONE -> R.string.retire_none
        Maintenance.RUNNING -> R.string.retire_running
        Maintenance.CHECKED -> R.string.retire_checked
        Maintenance.REQUESTED -> R.string.retire_requested
        Maintenance.UNAVAILABLE -> R.string.retire_unavailable
      }
      DashboardDetail(
        title = stringResource(R.string.retire_title),
        value = stringResource(R.string.retire_detail, snapshot.pending, snapshot.cleared, stringResource(status)),
        stacked = true,
      )
      DashboardDetailDivider()
    }
    val failureSummaryRes = runtimeFailureSummaryRes(runtimeState)
    val technicalDetail = formatRuntimeTechnicalDetail(runtimeState)
    if (activation != InitialActivationStatus.COMPLETE) {
      DashboardFootnote(
        stringResource(if (activation == InitialActivationStatus.UNKNOWN)
          R.string.activation_reboot_unknown else R.string.activation_reboot_note),
        Modifier.padding(bottom = 8.dp),
      )
    } else if (state.openMiuiHomeActive) {
      DashboardFootnote(
        text = stringResource(R.string.runtime_open_miui_home_note),
        modifier = Modifier.padding(bottom = 8.dp),
      )
    } else if (runtime.kind == NativeStatusKind.CAPABILITY_MISSING) {
      DashboardFootnote(
        text = stringResource(R.string.runtime_capability_missing_note),
        modifier = Modifier.padding(bottom = 8.dp),
      )
    } else if (failureSummaryRes != null) {
      DashboardFootnote(
        text = stringResource(failureSummaryRes),
        modifier = Modifier.padding(bottom = 8.dp),
      )
    }
    technicalDetail?.let { detail ->
      DashboardDetail(
        title = stringResource(R.string.runtime_diagnostic),
        value = detail,
        stacked = true,
        modifier = Modifier.testTag("status.runtime.diagnostic"),
      )
      DashboardDetailDivider()
    }
    DashboardPillRow(Modifier.padding(bottom = 6.dp)) {
      report?.launcherPid?.let { pid ->
        MetadataPill(stringResource(R.string.runtime_launcher_pid, pid), MiuixTheme.colorScheme.primary)
      }
      report?.let {
        MetadataPill(
          stringResource(R.string.runtime_reporting_generation) + " ${it.moduleVersion}",
          MiuixTheme.colorScheme.primary,
        )
      }
      MetadataPill(
        stringResource(R.string.polish_installed_version) + " ${BuildConfig.VERSION_CODE}",
        MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
    report?.launcherCapabilities
      ?.takeIf { os.kei.hyper.home.status.LauncherRuntimeCapabilities.isValid(it) }
      ?.let { bits ->
        val labels = launcherCapabilityLabelResIds(bits).map { stringResource(it) }
        val summary = if (labels.isEmpty()) {
          stringResource(R.string.runtime_native_capabilities_none)
        } else {
          stringResource(R.string.runtime_native_capabilities_value, labels.joinToString(" · "), bits)
        }
        DashboardDetail(
          title = stringResource(R.string.runtime_native_capabilities),
          value = summary,
          stacked = labels.size > 3,
          modifier = Modifier.testTag("status.runtime.capabilities"),
        )
        DashboardDetailDivider()
      }
    DashboardDetail(
      title = stringResource(R.string.dashboard_system_scope),
      modifier = Modifier.testTag("status.runtime.scope"),
      value = stringResource(when (state.systemInScope) {
        true -> R.string.status_scope_enabled
        false -> R.string.status_scope_missing
        null -> R.string.status_unknown
      }),
      pillColor = if (state.systemInScope == true) loadedAccent else MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    DashboardDetailDivider()
    TargetDetail("system_server", state.systemState, state.systemVersion, state.reported)
    DashboardDetailDivider()
    val nativeConnected = runtime.kind == NativeStatusKind.READY ||
      (runtime.kind == NativeStatusKind.CAPABILITY_MISSING && report?.launcherPid != null)
    if (state.reported && state.launcherState == null && nativeConnected) {
      DashboardDetail(
        title = stringResource(R.string.runtime_java_load_report),
        value = stringResource(R.string.runtime_java_optional),
      )
    } else {
      TargetDetail(
        stringResource(R.string.runtime_java_load_report),
        state.launcherState,
        state.launcherVersion,
        state.reported,
      )
    }
    if (state.pendingTargets.isNotEmpty()) {
      DashboardDetailDivider()
      DashboardDetail(
        title = stringResource(R.string.runtime_pending_targets_title),
        value = state.pendingTargets.size.toString(),
        pillColor = pendingColor,
        modifier = Modifier.testTag("status.runtime.pending.header"),
      )
      DashboardFootnote(
        stringResource(R.string.runtime_pending_targets_note),
        Modifier.padding(bottom = 4.dp),
      )
      state.pendingTargets.forEach { target ->
        DashboardDetailDivider()
        PendingTargetRow(
          target = target,
          reloading = "${target.processName}#${target.pid}" in reloadingTargets,
          onReloadTarget = onReloadTarget,
        )
      }
    }
    if (state.bilibiliPending) {
      DashboardDetailDivider()
      DashboardDetail(
        title = stringResource(R.string.runtime_bilibili_optional_title),
        value = stringResource(R.string.runtime_bilibili_optional_value),
        modifier = Modifier.testTag("status.runtime.bilibili.hint"),
      )
      DashboardFootnote(
        stringResource(R.string.runtime_bilibili_optional_note),
        Modifier.padding(top = 4.dp),
      )
    }
  }
}

@Composable
private fun PendingTargetRow(
  target: PendingFrameworkTarget,
  reloading: Boolean,
  onReloadTarget: ((String, Int) -> Unit)?,
) {
  val status = targetLabel(target.state, reported = true)
  val title = stringResource(R.string.runtime_pending_process_pid, target.processName, target.pid)
  val value = if (target.loadedVersionCode > 0 && target.loadedVersionCode != BuildConfig.VERSION_CODE.toLong()) {
    stringResource(R.string.polish_target_version, status, target.loadedVersionCode)
  } else {
    status
  }
  DashboardDetail(
    title = title,
    value = value,
    modifier = Modifier.testTag("status.runtime.target.${target.processName}.${target.pid}"),
  )
  if ((target.state == HookedTarget.State.STALE || target.state == HookedTarget.State.FAILED) &&
    onReloadTarget != null
  ) {
    Os4DialogButton(
      text = stringResource(if (reloading) R.string.runtime_pending_reloading else R.string.runtime_pending_reload_action),
      onClick = { onReloadTarget(target.processName, target.pid) },
      enabled = !reloading,
      modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
        .testTag("status.runtime.reload.${target.processName}.${target.pid}"),
    )
  }
}

@Composable
private fun TargetDetail(name: String, state: HookedTarget.State?, version: Long?, reported: Boolean) {
  val status = targetLabel(state, reported)
  DashboardDetail(
    title = name,
    value = version?.takeIf { it > 0 }?.let {
      stringResource(R.string.polish_target_version, status, it)
    } ?: status,
    pillColor = if (state == HookedTarget.State.UP_TO_DATE) colorResource(
      if (LocalKeiHomeDarkTheme.current) R.color.status_hero_loaded_accent_dark
      else R.color.status_hero_loaded_accent,
    ) else null,
  )
}

@Composable
private fun targetLabel(state: HookedTarget.State?, reported: Boolean, checking: Boolean = false): String =
  stringResource(when (state) {
    HookedTarget.State.UP_TO_DATE -> R.string.status_target_current
    HookedTarget.State.STALE -> R.string.status_target_stale
    HookedTarget.State.RELOADING -> R.string.status_target_reloading
    HookedTarget.State.FAILED -> R.string.status_target_failed
    null -> when {
      checking -> R.string.browser_loading
      reported -> R.string.status_target_unreported
      else -> R.string.status_unknown
    }
  })

@Composable
private fun DashboardCallbackReceipt(receipt: IconRefreshReceipt?, compact: Boolean) {
  if (receipt == null || receipt.callbacks < 0 || receipt.completedAtMillis <= 0) {
    MetadataPill(
      stringResource(if (compact) R.string.runtime_callbacks_no_record else R.string.runtime_callbacks_unreported),
      MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    return
  }
  val relative = dashboardRelativeTime(dashboardAgeMinutes(receipt.completedAtMillis))
  MetadataPill(
    pluralStringResource(
      if (compact) R.plurals.runtime_callbacks_compact else R.plurals.runtime_callbacks_dispatched,
      receipt.callbacks,
      receipt.callbacks,
      relative,
    ),
    MiuixTheme.colorScheme.primary,
  )
}
