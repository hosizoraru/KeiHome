package os.kei.hyper.home.ui.main

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.libxposed.service.HookedTarget
import kotlinx.coroutines.delay
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.status.ClientQueryFailure
import os.kei.hyper.home.status.EnrichmentStageState
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.NativeUnavailableReason
import os.kei.hyper.home.status.PendingFrameworkTarget
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusTimings
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.effectiveTargetState

internal enum class StatusTone {
  CHECKING,
  READY,
  WARNING,
  ERROR,
}

internal data class StatusDetail(
  val label: String,
  val value: String,
)

/** Framework load severity only; the dashboard also requires a current native reply. */
internal fun statusTone(
  connected: Boolean,
  readFailed: Boolean,
  systemInScope: Boolean?,
  systemTarget: HookedTarget.State?,
  launcherTarget: HookedTarget.State?,
): StatusTone = when {
  !connected || readFailed ||
    systemInScope == false || systemTarget == HookedTarget.State.FAILED ||
    launcherTarget == HookedTarget.State.FAILED -> StatusTone.ERROR
  systemInScope == true &&
    systemTarget == HookedTarget.State.UP_TO_DATE &&
    launcherTarget == HookedTarget.State.UP_TO_DATE -> StatusTone.READY
  else -> StatusTone.WARNING
}

@Immutable
internal data class FrameworkCardState(
  val connected: Boolean,
  val readFailed: Boolean,
  val reported: Boolean,
  val name: String?,
  val apiVersion: Int?,
  val frameworkVersion: String?,
  val frameworkVersionCode: Long?,
  val systemInScope: Boolean?,
  val systemState: HookedTarget.State?,
  val systemVersion: Long?,
  val launcherState: HookedTarget.State?,
  val launcherVersion: Long?,
  val checking: Boolean = false,
  val pendingTargets: List<PendingFrameworkTarget> = emptyList(),
  val bilibiliPending: Boolean = false,
  val openMiuiHomeActive: Boolean = false,
)

internal fun frameworkCardState(
  connected: Boolean,
  readFailed: Boolean,
  snapshot: FrameworkSnapshot?,
  checking: Boolean = false,
): FrameworkCardState {
  // Connection/read failures make previous identity, scope and target reports unavailable.
  val current = snapshot.takeIf { connected && !readFailed }
  return FrameworkCardState(
    connected = connected,
    readFailed = readFailed,
    reported = current != null,
    name = current?.name?.trim()?.takeIf { it.isNotEmpty() },
    apiVersion = current?.apiVersion,
    frameworkVersion = current?.frameworkVersion?.trim()?.takeIf { it.isNotEmpty() },
    frameworkVersionCode = current?.frameworkVersionCode?.takeIf { it >= 0 },
    systemInScope = current?.systemInScope,
    systemState = loadedState(current?.target?.state, current?.target?.loadedVersionCode),
    systemVersion = current?.target?.loadedVersionCode,
    launcherState = loadedState(current?.launcherTarget?.state, current?.launcherTarget?.loadedVersionCode),
    launcherVersion = current?.launcherTarget?.loadedVersionCode,
    checking = !readFailed && current == null && (checking || connected),
    pendingTargets = current?.pendingTargets.orEmpty(),
    bilibiliPending = current?.bilibiliPending == true,
    openMiuiHomeActive = current?.openMiuiHomeActive == true,
  )
}

internal fun loadedState(
  state: HookedTarget.State?,
  version: Long?,
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): HookedTarget.State? = effectiveTargetState(state, version, installedVersion)

internal enum class NativeStatusKind(@param:StringRes val label: Int) {
  READY(R.string.runtime_native_ready),
  CHECKING(R.string.runtime_checking),
  NOT_REPORTED(R.string.runtime_not_reported),
  EXPIRED(R.string.runtime_expired),
  GENERATION_MISMATCH(R.string.runtime_generation_mismatch),
  CAPABILITY_MISSING(R.string.runtime_capability_missing),
  UNAVAILABLE(R.string.runtime_unavailable),
  INACTIVE_USER(R.string.runtime_inactive_user),
  TIMED_OUT(R.string.runtime_timed_out),
  READ_FAILED(R.string.runtime_read_failed),
}

@Immutable
internal data class RuntimeCardState(
  val kind: NativeStatusKind,
  val report: RuntimeStatusReport?,
)

internal fun runtimeCardState(
  runtime: RuntimeStatusUiState,
  now: Long,
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): RuntimeCardState {
  // Authentication and process identity are checked by the transport. Time and reporting
  // generation must still be checked here, including on the first composition after resume.
  val report = runtime.report?.takeIf { it.isFresh(now) && !runtime.readFailed && !runtime.timedOut }
  val kind = when {
    runtime.readFailed -> NativeStatusKind.READ_FAILED
    runtime.timedOut -> NativeStatusKind.TIMED_OUT
    report == null -> when {
      runtime.checking -> NativeStatusKind.CHECKING
      runtime.report != null -> NativeStatusKind.EXPIRED
      else -> NativeStatusKind.NOT_REPORTED
    }
    else -> when (report.nativeState) {
      NativeRuntimeState.INACTIVE_USER -> NativeStatusKind.INACTIVE_USER
      NativeRuntimeState.UNAVAILABLE ->
        if (report.hasMissingMonetCapability ||
          runtime.diagnostics?.reason == NativeUnavailableReason.MONET_UNSUPPORTED
        ) NativeStatusKind.CAPABILITY_MISSING
        else NativeStatusKind.UNAVAILABLE
      NativeRuntimeState.READY -> if (report.moduleVersion == installedVersion) NativeStatusKind.READY
      else NativeStatusKind.GENERATION_MISMATCH
    }
  }
  return RuntimeCardState(kind, report)
}

@StringRes
internal fun runtimeFailureSummaryRes(runtime: RuntimeStatusUiState): Int? {
  when (runtime.clientFailure) {
    ClientQueryFailure.NO_SERVER_RECEIPT -> return R.string.runtime_reason_no_server_receipt
    ClientQueryFailure.SUBMIT_FAILED -> return R.string.runtime_reason_submit_failed
    ClientQueryFailure.REPORT_INVALID -> return R.string.runtime_reason_report_invalid
    ClientQueryFailure.SUPERSEDED -> return R.string.runtime_reason_superseded
    ClientQueryFailure.FRAMEWORK_UNBOUND, null -> Unit
  }
  if (runtime.report?.nativeState != NativeRuntimeState.UNAVAILABLE) return null
  return when (runtime.diagnostics?.reason) {
    NativeUnavailableReason.PEER_CLOSED_BEFORE_GREETING -> R.string.runtime_reason_peer_closed
    NativeUnavailableReason.NO_CHANNEL_YET -> R.string.runtime_reason_no_channel
    NativeUnavailableReason.UNSUPPORTED_DEFAULT_HOME -> R.string.runtime_reason_unsupported_home
    NativeUnavailableReason.BROKER_INACTIVE -> R.string.runtime_reason_broker_inactive
    NativeUnavailableReason.WORKER_DRAINING -> R.string.runtime_reason_worker_draining
    NativeUnavailableReason.BROKER_CALLER_REJECTED -> R.string.runtime_reason_caller_rejected
    NativeUnavailableReason.GREETING_FAILED -> R.string.runtime_reason_greeting_failed
    NativeUnavailableReason.FOREGROUND_USER_UNKNOWN -> R.string.runtime_reason_foreground_user_unknown
    NativeUnavailableReason.MONET_UNSUPPORTED -> R.string.runtime_capability_missing_note
    NativeUnavailableReason.INACTIVE_USER, NativeUnavailableReason.UNKNOWN, null -> null
  }
}

internal fun formatRuntimeTimings(timings: RuntimeStatusTimings?): String? {
  if (timings == null) return null
  val parts = buildList {
    if (timings.coreMs >= 0) add("core ${timings.coreMs}ms")
    if (timings.nativeMs >= 0) add("native ${timings.nativeMs}ms")
    if (timings.waitMs >= 0) add("wait ${timings.waitMs}ms")
    if (timings.queueMs > 0) add("queue ${timings.queueMs}ms")
    if (timings.themeMs >= 0) add("theme ${timings.themeMs}ms")
    if (timings.previewMs >= 0) add("preview ${timings.previewMs}ms")
  }
  return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

internal fun formatRuntimeTechnicalDetail(runtime: RuntimeStatusUiState): String? {
  val code = runtime.clientFailure?.name
    ?: runtime.diagnostics?.reason?.takeIf { runtime.report?.nativeState == NativeRuntimeState.UNAVAILABLE }?.name
  val detail = (runtime.diagnostics?.detail ?: runtime.report?.detail)?.trim()?.takeIf { it.isNotEmpty() }
  val timings = formatRuntimeTimings(runtime.diagnostics?.timings)
  val head = listOfNotNull(code, detail).distinct().joinToString(" — ").takeIf { it.isNotEmpty() }
  return listOfNotNull(head, timings).joinToString("\n").takeIf { it.isNotEmpty() }
}

internal fun isThemeEnrichmentPending(runtime: RuntimeStatusUiState, theme: os.kei.hyper.home.status.SystemIconThemeReport?): Boolean =
  theme == null && !runtime.readFailed && !runtime.timedOut &&
    (runtime.checking || runtime.themeState == EnrichmentStageState.LOADING)

@Immutable
internal data class ModuleStatusPresentation(@param:StringRes val title: Int, val tone: StatusTone)

internal fun moduleStatusPresentation(
  framework: FrameworkCardState,
  runtime: RuntimeCardState,
): ModuleStatusPresentation {
  val title = when {
    framework.checking -> R.string.runtime_checking
    !framework.connected || framework.readFailed -> R.string.status_overview_error_title
    framework.systemInScope == false -> R.string.polish_status_scope_needed
    framework.systemState == HookedTarget.State.FAILED -> R.string.status_target_failed
    framework.launcherState == HookedTarget.State.FAILED -> R.string.polish_status_launcher_failed
    framework.systemState == HookedTarget.State.RELOADING -> R.string.status_target_reloading
    framework.systemState == HookedTarget.State.STALE -> R.string.polish_status_update_pending
    framework.systemInScope != true || framework.systemState != HookedTarget.State.UP_TO_DATE ->
      R.string.polish_status_waiting
    framework.openMiuiHomeActive -> R.string.runtime_open_miui_home_active
    runtime.kind == NativeStatusKind.READ_FAILED -> R.string.runtime_read_failed
    runtime.kind == NativeStatusKind.READY -> R.string.runtime_module_ready
    else -> runtime.kind.label
  }
  val frameworkTone = statusTone(
    framework.connected,
    framework.readFailed,
    framework.systemInScope,
    framework.systemState,
    framework.launcherState,
  )
  val tone = when {
    framework.checking -> StatusTone.CHECKING
    frameworkTone == StatusTone.ERROR || title == R.string.runtime_read_failed -> StatusTone.ERROR
    title == R.string.runtime_module_ready || title == R.string.runtime_open_miui_home_active -> StatusTone.READY
    title == R.string.runtime_checking -> StatusTone.CHECKING
    else -> StatusTone.WARNING
  }
  return ModuleStatusPresentation(title, tone)
}

internal fun launcherCapabilityLabelResIds(bits: Int): List<Int> = buildList {
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.MONET != 0) add(R.string.runtime_cap_monet)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.THEME_MATERIALS != 0) add(R.string.runtime_cap_materials)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.LABELS != 0) add(R.string.runtime_cap_labels)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.DOCK != 0) add(R.string.runtime_cap_dock)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.GLASS != 0) add(R.string.runtime_cap_glass)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.RECENTS_WHITE_BACKING != 0) {
    add(R.string.runtime_cap_recents_white_backing)
  }
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.MAML_ZIP_SHARE != 0) add(R.string.runtime_cap_maml_share)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.MAML_ZIP_RELEASE != 0) add(R.string.runtime_cap_maml_release)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.BG_THREAD_PRIORITY != 0) add(R.string.runtime_cap_bg_thread_priority)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.FOLDER_BLUR != 0) add(R.string.desktop_perf_pill_folder_blur)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.DRAWER_BLUR != 0) add(R.string.desktop_perf_pill_drawer_blur)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.DRAWER_IDLE != 0) add(R.string.desktop_perf_pill_drawer_idle)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.CAROUSEL_IDLE != 0) add(R.string.desktop_perf_pill_carousel_idle)
  if (bits and os.kei.hyper.home.status.LauncherRuntimeCapabilities.MAML_TICKER_IDLE != 0) add(R.string.desktop_perf_pill_maml_ticker_idle)
}

/** A future or invalid timestamp cannot establish how recently a palette was applied. */
internal fun dashboardPaletteAgeMinutes(timestamp: Long, now: Long): Long? =
  if (timestamp <= 0 || timestamp > now) null else (now - timestamp) / 60_000

@Composable
internal fun dashboardAgeMinutes(timestamp: Long?): Long? {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var minutes by remember(timestamp) {
    mutableStateOf(timestamp?.let { dashboardPaletteAgeMinutes(it, System.currentTimeMillis()) })
  }
  // Only this leaf observes time; resume and minute boundaries both refresh its label.
  LaunchedEffect(timestamp, lifecycle) {
    if (timestamp == null || timestamp <= 0) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      while (true) {
        val now = System.currentTimeMillis()
        minutes = dashboardPaletteAgeMinutes(timestamp, now)
        val next = if (timestamp > now) (timestamp - now).coerceAtMost(60_000)
        else 60_000 - (now - timestamp) % 60_000
        delay(next.coerceAtLeast(1))
      }
    }
  }
  return minutes
}

@Composable
internal fun dashboardRelativeTime(age: Long?): String = when {
  age == null -> stringResource(R.string.status_unknown)
  age == 0L -> stringResource(R.string.polish_time_now)
  age < 60 -> pluralStringResource(R.plurals.polish_time_minutes, age.toInt(), age.toInt())
  age < 1_440 -> (age / 60).toInt().let {
    pluralStringResource(R.plurals.polish_time_hours, it, it)
  }
  else -> (age / 1_440).coerceAtMost(Int.MAX_VALUE.toLong()).toInt().let {
    pluralStringResource(R.plurals.polish_time_days, it, it)
  }
}
