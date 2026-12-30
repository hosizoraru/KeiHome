package os.kei.hyper.home.ui.main

import os.kei.hyper.home.data.DockGlassChoice
import os.kei.hyper.home.data.DockGlassCornerStyle
import os.kei.hyper.home.data.PadDockChoice
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState

internal enum class DesktopFeatureStatus {
  OUT_OF_SCOPE, LOADING, SAVING, ERROR, UNAVAILABLE, RESTART_REQUIRED, UNKNOWN, CHECKING, READ_FAILED, TIMED_OUT,
  LAYOUT_UNAVAILABLE, HORIZONTAL_PADDING_UNAVAILABLE, PENDING, ACCEPTED,
}

/**
 * Returns true when the running `com.miui.home` process started before the installed KeiHome APK
 * was last updated, so its native `.so` still reflects an older build until the launcher restarts.
 */
internal fun launcherNeedsRestartAfterUpdate(
  launcherStartTicks: Long?,
  ticksPerSecond: Long,
  moduleLastUpdateTimeMs: Long,
  nowWallMs: Long,
  nowElapsedMs: Long,
): Boolean = os.kei.hyper.home.status.launcherNeedsRestartAfterUpdate(
  launcherStartTicks = launcherStartTicks,
  ticksPerSecond = ticksPerSecond,
  moduleLastUpdateTimeMs = moduleLastUpdateTimeMs,
  nowWallMs = nowWallMs,
  nowElapsedMs = nowElapsedMs,
)

internal fun FrameworkUiState.desktopScopeChecking(): Boolean =
  !readFailed && (checking || (connected && snapshot == null))

internal fun desktopAggregateTone(
  statuses: List<DesktopFeatureStatus>,
  ready: Boolean,
  allUnsupported: Boolean,
): StatusTone = when {
  statuses.any { it == DesktopFeatureStatus.ERROR || it == DesktopFeatureStatus.READ_FAILED ||
    it == DesktopFeatureStatus.TIMED_OUT } -> StatusTone.ERROR
  statuses.any { it == DesktopFeatureStatus.CHECKING || it == DesktopFeatureStatus.LOADING } -> StatusTone.CHECKING
  ready || allUnsupported -> StatusTone.READY
  else -> StatusTone.WARNING
}

internal fun desktopCapability(
  runtime: RuntimeStatusUiState, now: Long, moduleVersion: Long, capability: Int,
): Boolean? = desktopRuntimeReport(runtime, now, moduleVersion)?.supportsLauncherCapability(capability)

internal fun desktopControlEnabled(inScope: Boolean, saving: Boolean, unavailable: Boolean,
  hasSaved: Boolean, supported: Boolean?, scopeChecking: Boolean = false): Boolean =
  inScope && !scopeChecking && !saving && !unavailable && hasSaved && supported != false

internal fun desktopDockLayoutEnabled(dockEnabled: Boolean, controlsEnabled: Boolean,
  layoutSupported: Boolean?): Boolean = dockEnabled && controlsEnabled && layoutSupported != false

internal data class DesktopDockControls(val cornerChooser: Boolean, val resetGeometry: Boolean, val geometry: Boolean)

internal enum class PadDockRestartReason { NONE, MODULE_UPDATE, PAD_DOCK, FLOATING_DOCK }

internal fun hasTabletCharacteristic(characteristics: String): Boolean =
  characteristics.split(',').any { it.trim() == "tablet" }

private val cachedTabletLauncherDevice: Boolean by lazy {
  val value = runCatching {
    val property = Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
    (property.invoke(null, "ro.build.characteristics") as? String).orEmpty()
  }.getOrDefault("")
  hasTabletCharacteristic(value)
}

internal fun isTabletLauncherDevice(): Boolean = cachedTabletLauncherDevice

internal fun isTabletDockLauncher(
  tabletDevice: Boolean,
  scopeChecking: Boolean,
  dockSupported: Boolean?,
  padDockSupported: Boolean?,
  launcherNeedsRestart: Boolean,
): Boolean = tabletDevice || (!scopeChecking && dockSupported == false && padDockSupported == false && !launcherNeedsRestart)

internal fun DockGlassChoice.hasCustomGeometry(layoutSupported: Boolean?): Boolean {
  val baseline = if (layoutSupported == false) {
    DockGlassChoice(
      enabled = enabled,
      cornerStyle = DockGlassCornerStyle.RECENTS,
      verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
  } else {
    DockGlassChoice(enabled = enabled)
  }
  return this != baseline
}

internal fun desktopDockControls(choice: DockGlassChoice?, controlsEnabled: Boolean,
  layoutSupported: Boolean?): DesktopDockControls = DesktopDockControls(
  cornerChooser = controlsEnabled && choice?.enabled == true,
  resetGeometry = controlsEnabled && choice != null && choice.hasCustomGeometry(layoutSupported),
  geometry = desktopDockLayoutEnabled(choice?.enabled == true, controlsEnabled, layoutSupported),
)

internal fun desktopDockCornerStyleSupported(style: DockGlassCornerStyle, layoutSupported: Boolean?): Boolean =
  layoutSupported != false || style == DockGlassCornerStyle.RECENTS || style == DockGlassCornerStyle.ROUNDED

internal fun desktopDockCornerSelection(choice: DockGlassChoice, style: DockGlassCornerStyle,
  layoutSupported: Boolean?): DockGlassChoice? {
  if (!desktopDockCornerStyleSupported(style, layoutSupported)) return null
  // Only an explicit legacy-style selection clears geometry that this receiver cannot accept.
  return if (layoutSupported == false) DockGlassChoice(
    enabled = choice.enabled,
    cornerStyle = style,
    verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
  ) else choice.copy(cornerStyle = style)
}

internal fun desktopDockSaveSupported(choice: DockGlassChoice, dockSupported: Boolean?,
  layoutSupported: Boolean?, horizontalPaddingSupported: Boolean? = null): Boolean =
  dockSupported != false && (layoutSupported != false || choice.options in 0..1) &&
    (horizontalPaddingSupported != false || choice.horizontalPaddingDeltaDp == 0)

internal data class DesktopSyncSummary(val accepted: Int, val supported: Int, val ready: Boolean)

internal fun desktopSyncSummary(
  statuses: List<DesktopFeatureStatus>, capabilities: List<Boolean?>,
): DesktopSyncSummary {
  require(statuses.size == capabilities.size)
  val supported = capabilities.count { it == true }
  val accepted = statuses.indices.count { capabilities[it] == true && statuses[it] == DesktopFeatureStatus.ACCEPTED }
  return DesktopSyncSummary(accepted, supported, supported > 0 && accepted == supported &&
    capabilities.none { it == null } && statuses.all {
      it == DesktopFeatureStatus.ACCEPTED || it == DesktopFeatureStatus.UNAVAILABLE
    })
}

internal fun desktopDockStatus(
  state: DockGlassUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK)
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  // Dock has its own process-bound ACK, independent of Monet readiness.
  if (supported == true && state.saved != null && state.saved.options !in 0..1 &&
    report.supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK_LAYOUT) == false)
    return DesktopFeatureStatus.LAYOUT_UNAVAILABLE
  if (supported == true && state.saved != null && state.saved.horizontalPaddingDeltaDp != 0 &&
    report.supportsLauncherCapability(LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING) == false)
    return DesktopFeatureStatus.HORIZONTAL_PADDING_UNAVAILABLE
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesDockGlass(state.saved) == true)
}

internal fun padDockRestartReason(
  saved: PadDockChoice?,
  runtime: RuntimeStatusUiState,
  now: Long,
  moduleVersion: Long,
  launcherNeedsRestart: Boolean = false,
  isTabletDevice: Boolean = false,
): PadDockRestartReason {
  if (saved == null) return PadDockRestartReason.NONE
  val report = desktopRuntimeReport(runtime, now, moduleVersion) ?: return PadDockRestartReason.NONE
  val supported = report.supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK)
  if (isTabletDevice) {
    return if (supported == false && launcherNeedsRestart) PadDockRestartReason.MODULE_UPDATE else PadDockRestartReason.NONE
  }
  if (saved.enabled && launcherNeedsRestart &&
    (supported == false || report.acknowledgesLegacyClampedPadDock(saved))) {
    return PadDockRestartReason.MODULE_UPDATE
  }
  val runningActive = report.isPadDockBootActive() ?: return PadDockRestartReason.NONE
  if (runningActive != saved.enabled) return PadDockRestartReason.PAD_DOCK
  val wantFloating = saved.enabled && saved.floatingDock
  val floatingSupported = report.supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK_FLOATING)
  if (floatingSupported == false && wantFloating && launcherNeedsRestart) return PadDockRestartReason.MODULE_UPDATE
  val runningFloating = report.isPadDockFloatingBootActive() ?: return PadDockRestartReason.NONE
  return if (runningFloating != wantFloating) PadDockRestartReason.FLOATING_DOCK else PadDockRestartReason.NONE
}

internal fun padDockRequiresRestart(
  saved: PadDockChoice?,
  runtime: RuntimeStatusUiState,
  now: Long,
  moduleVersion: Long,
  launcherNeedsRestart: Boolean = false,
  isTabletDevice: Boolean = false,
): Boolean = padDockRestartReason(saved, runtime, now, moduleVersion, launcherNeedsRestart, isTabletDevice) != PadDockRestartReason.NONE

private fun DesktopFeatureStatus.isSettledAfterRestart(): Boolean =
  this != DesktopFeatureStatus.PENDING &&
    this != DesktopFeatureStatus.CHECKING &&
    this != DesktopFeatureStatus.UNKNOWN &&
    this != DesktopFeatureStatus.RESTART_REQUIRED

/**
 * Returns true only once a *new* live launcher process is confirmed connected, no longer requires
 * a Pad/Floating Dock restart, and has acknowledged the Dock screen's active settings (avoiding
 * premature exit on transient UNAVAILABLE polls or pre-material-sync snapshots).
 */
internal fun isDockRestartSettled(
  padState: PadDockUiState,
  dockState: DockGlassUiState,
  glassState: LauncherGlassUiState,
  padRecentsState: PadRecentsUiState,
  runtime: RuntimeStatusUiState,
  previousLauncher: Pair<Int, Long>?,
  inScope: Boolean,
  glassInScope: Boolean,
  isTabletDevice: Boolean,
  now: Long,
  moduleVersion: Long,
  launcherNeedsRestart: Boolean = false,
): Boolean {
  val report = desktopRuntimeReport(runtime, now, moduleVersion) ?: return false
  val pid = report.launcherPid ?: return false
  val startTicks = report.launcherStartTicks ?: return false
  if (report.nativeState != NativeRuntimeState.READY) return false
  if (previousLauncher != null && previousLauncher.first == pid && previousLauncher.second == startTicks) {
    return false
  }
  if (padDockRequiresRestart(padState.saved, runtime, now, moduleVersion, launcherNeedsRestart, isTabletDevice)) {
    return false
  }
  val statuses = buildList {
    add(desktopPadDockStatus(padState, runtime, inScope, now, moduleVersion,
      launcherNeedsRestart = launcherNeedsRestart, isTabletDevice = isTabletDevice))
    add(desktopDockStatus(dockState, runtime, inScope, now, moduleVersion))
    add(desktopGlassStatus(glassState, runtime, glassInScope, now, moduleVersion))
    if (!isTabletDevice) {
      add(desktopPadRecentsStatus(padRecentsState, runtime, inScope, now, moduleVersion, launcherNeedsRestart = launcherNeedsRestart))
    }
  }
  return statuses.all(DesktopFeatureStatus::isSettledAfterRestart)
}

private val DESKTOP_FAST_POLL_BACKOFF_MS = longArrayOf(3_000L, 3_000L, 5_000L, 10_000L, 30_000L)

internal fun desktopPollDelayMs(needsFastRetry: Boolean, consecutiveFastPolls: Int): Long {
  if (!needsFastRetry) return 30_000L
  return DESKTOP_FAST_POLL_BACKOFF_MS[consecutiveFastPolls.coerceIn(0, DESKTOP_FAST_POLL_BACKOFF_MS.lastIndex)]
}

internal fun desktopPadDockStatus(
  state: PadDockUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
  isTabletDevice: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_DOCK)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  if (padDockRequiresRestart(state.saved, runtime, now, moduleVersion, launcherNeedsRestart, isTabletDevice)) {
    return DesktopFeatureStatus.RESTART_REQUIRED
  }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesPadDock(state.saved, isTabletDevice) == true)
}

internal fun desktopPadRecentsStatus(
  state: PadRecentsUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.PAD_RECENTS)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesPadRecents(state.saved) == true)
}

internal fun desktopSmallFolderScaleStatus(
  state: SmallFolderScaleUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesSmallFolderScale(state.saved) == true)
}

internal fun desktopDrawerBackgroundStatus(
  state: DrawerBackgroundUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.DRAWER_BACKGROUND)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesDrawerBackground(state.saved) == true)
}

internal fun desktopMamlHdScaleStatus(
  state: MamlHdScaleUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_HD_SCALE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesMamlHdScale(state.saved) == true)
}

internal fun desktopSearchCapsuleStatus(
  state: SearchCapsuleUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.SEARCH_CAPSULE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesSearchCapsule(state.saved) == true)
}

internal const val ICON_SHAPE_OPTIONS_MASK = 0x0C
internal const val LABEL_OPTIONS_MASK = 0xF3

internal fun countCustomizedLabelOptions(options: Int): Int {
  var count = 0
  if (options and 3 != 0) count++
  if (options shr 4 and 3 != 0) count++
  if (options shr 6 and 1 != 0) count++
  if (options shr 7 and 1 != 0) count++
  return count
}

internal fun countCustomizedIconShapeOptions(options: Int): Int {
  var count = 0
  if (options shr 2 and 1 != 0) count++
  if (options shr 3 and 1 != 0) count++
  return count
}

internal fun desktopLabelStatus(
  state: LauncherLabelUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.LABELS)
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  val supportedOptions = LauncherRuntimeCapabilities.supportedAppearance(state.options, report?.launcherCapabilities ?: 0)
  // The producer emits this field only for a current process-validated ACK, including NATIVE.
  return desktopReceiverStatus(runtime, report, supported,
    report != null && report.launcherLabelMode == state.saved?.nativeValue &&
      (report.supportsLauncherCapability(LauncherRuntimeCapabilities.APPEARANCE) != true ||
        report.launcherAppearance == supportedOptions || (report.launcherAppearance == null && supportedOptions == 0)))
}

internal fun desktopIconShapeStatus(
  state: LauncherLabelUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.APPEARANCE)
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  val expectedShape = state.options and ICON_SHAPE_OPTIONS_MASK
  val confirmedShape = (report?.launcherAppearance ?: 0) and ICON_SHAPE_OPTIONS_MASK
  return desktopReceiverStatus(
    runtime,
    report,
    supported,
    report != null && report.launcherLabelMode != null &&
      confirmedShape == expectedShape &&
      (report.launcherAppearance != null || expectedShape == 0),
  )
}

internal fun desktopIconDimmingStatus(
  state: LauncherIconDimmingUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  isDarkMode: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.ICON_DIMMING)
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  val choice = state.saved
  val expectedActive = choice != null && choice.enabled && isDarkMode
  val expectedByte = if (expectedActive) choice.brightnessByte else 255
  return desktopReceiverStatus(runtime, report, supported,
    choice != null && report?.acknowledgesIconDimming(expectedActive, expectedByte) == true &&
      (report.launcherLabelBadgeDimmingActive == (isDarkMode && choice.dimLabelsAndBadges) ||
        (!choice.dimLabelsAndBadges && report.launcherLabelBadgeDimmingActive == null)))
}

internal fun desktopMamlZipShareStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_ZIP_SHARE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesMamlZipShare(state.saved?.mamlZipShare) == true)
}

internal fun desktopMamlZipReleaseStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_ZIP_RELEASE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesMamlZipRelease(state.saved?.mamlZipRelease) == true)
}

internal fun desktopBgThreadPriorityStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.BG_THREAD_PRIORITY)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesBgThreadPriority(state.saved?.bgThreadPriority) == true)
}
internal fun desktopFolderBlurStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.FOLDER_BLUR)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesFolderBlur(state.saved?.folderBlur) == true)
}
internal fun desktopDrawerBlurStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.DRAWER_BLUR)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesDrawerBlur(state.saved?.drawerBlur) == true)
}

internal fun desktopDrawerIdleStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.DRAWER_IDLE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesDrawerIdle(state.saved?.drawerIdle) == true)
}

internal fun desktopCarouselIdleStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.CAROUSEL_IDLE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesCarouselIdle(state.saved?.carouselIdle) == true)
}

internal fun desktopMamlTickerIdleStatus(
  state: LauncherPerformanceUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
  launcherNeedsRestart: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.MAML_TICKER_IDLE)
  if (inScope && supported == false && launcherNeedsRestart) return DesktopFeatureStatus.RESTART_REQUIRED
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesMamlTickerIdle(state.saved?.mamlTickerIdle) == true)
}

internal fun desktopGlassStatus(
  state: LauncherGlassUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.GLASS)
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.saved != null, supported)
    ?.let { return it }
  return desktopReceiverStatus(runtime, report, supported,
    report?.acknowledgesLauncherGlass(state.saved) == true)
}

internal fun desktopSearchGlassStatus(
  state: LauncherGlassUiState,
  runtime: RuntimeStatusUiState,
  inScope: Boolean,
  now: Long,
  moduleVersion: Long,
  scopeChecking: Boolean = false,
): DesktopFeatureStatus {
  desktopUnresolvedScopeStatus(scopeChecking, state.saving, state.failed, runtime)?.let { return it }
  val report = desktopRuntimeReport(runtime, now, moduleVersion)
  val supported = report?.supportsLauncherCapability(LauncherRuntimeCapabilities.GLASS_PAIR)
  desktopPreferenceStatus(inScope, state.unavailable, state.saving, state.failed, state.savedSearch != null, supported)
    ?.let { return it }
  val choice = state.saved?.let { dock -> state.savedSearch?.let { search ->
    os.kei.hyper.home.data.LauncherGlassChoice(dock, search)
  } }
  return desktopReceiverStatus(runtime, report, supported, report?.acknowledgesSearchGlass(choice) == true)
}

internal fun desktopStoredStatus(state: ThemeEffectsUiState, inScope: Boolean,
  scopeChecking: Boolean = false): DesktopFeatureStatus = when {
  scopeChecking && state.saving -> DesktopFeatureStatus.SAVING
  scopeChecking && state.saveFailed -> DesktopFeatureStatus.ERROR
  scopeChecking && state.readFailed -> DesktopFeatureStatus.READ_FAILED
  scopeChecking -> DesktopFeatureStatus.CHECKING
  !inScope -> DesktopFeatureStatus.OUT_OF_SCOPE
  state.unavailable -> DesktopFeatureStatus.UNAVAILABLE
  state.saving -> DesktopFeatureStatus.SAVING
  state.saveFailed -> DesktopFeatureStatus.ERROR
  state.readFailed -> DesktopFeatureStatus.READ_FAILED
  state.loading || state.savedChoice == null -> DesktopFeatureStatus.LOADING
  else -> DesktopFeatureStatus.ACCEPTED
}

private fun desktopUnresolvedScopeStatus(scopeChecking: Boolean, saving: Boolean, failed: Boolean,
  runtime: RuntimeStatusUiState): DesktopFeatureStatus? = when {
  !scopeChecking -> null
  saving -> DesktopFeatureStatus.SAVING
  failed -> DesktopFeatureStatus.ERROR
  runtime.readFailed -> DesktopFeatureStatus.READ_FAILED
  runtime.timedOut -> DesktopFeatureStatus.TIMED_OUT
  else -> DesktopFeatureStatus.CHECKING
}

private fun desktopReceiverStatus(runtime: RuntimeStatusUiState, report: RuntimeStatusReport?,
  supported: Boolean?, acknowledged: Boolean): DesktopFeatureStatus = when {
  report == null && runtime.readFailed -> DesktopFeatureStatus.READ_FAILED
  report == null && runtime.timedOut -> DesktopFeatureStatus.TIMED_OUT
  report == null && runtime.checking -> DesktopFeatureStatus.CHECKING
  report == null -> DesktopFeatureStatus.UNKNOWN
  supported == false -> DesktopFeatureStatus.UNAVAILABLE
  acknowledged -> DesktopFeatureStatus.ACCEPTED
  supported == null -> DesktopFeatureStatus.UNKNOWN
  else -> DesktopFeatureStatus.PENDING
}

private fun desktopPreferenceStatus(
  inScope: Boolean,
  unavailable: Boolean,
  saving: Boolean,
  failed: Boolean,
  hasSaved: Boolean,
  supported: Boolean?,
): DesktopFeatureStatus? = when {
  !inScope -> DesktopFeatureStatus.OUT_OF_SCOPE
  supported == false -> DesktopFeatureStatus.UNAVAILABLE
  unavailable -> DesktopFeatureStatus.UNAVAILABLE
  saving -> DesktopFeatureStatus.SAVING
  failed -> DesktopFeatureStatus.ERROR
  !hasSaved -> DesktopFeatureStatus.LOADING
  else -> null
}

internal fun desktopRuntimeReport(
  runtime: RuntimeStatusUiState,
  now: Long,
  moduleVersion: Long,
): RuntimeStatusReport? = runtime.report?.takeIf {
  !runtime.readFailed && !runtime.timedOut && it.isFresh(now) && it.moduleVersion == moduleVersion &&
    it.nativeState != NativeRuntimeState.INACTIVE_USER
}

// A partial capability set can still report a count for the controls that Home supports.
internal fun performanceGroupStatus(statuses: List<DesktopFeatureStatus>): DesktopFeatureStatus = when {
  statuses.any { it == DesktopFeatureStatus.ERROR || it == DesktopFeatureStatus.READ_FAILED ||
    it == DesktopFeatureStatus.TIMED_OUT } -> DesktopFeatureStatus.ERROR
  DesktopFeatureStatus.RESTART_REQUIRED in statuses -> DesktopFeatureStatus.RESTART_REQUIRED
  DesktopFeatureStatus.OUT_OF_SCOPE in statuses -> DesktopFeatureStatus.OUT_OF_SCOPE
  statuses.all { it == DesktopFeatureStatus.UNAVAILABLE } -> DesktopFeatureStatus.UNAVAILABLE
  statuses.all { it == DesktopFeatureStatus.ACCEPTED || it == DesktopFeatureStatus.UNAVAILABLE } ->
    DesktopFeatureStatus.ACCEPTED
  else -> DesktopFeatureStatus.CHECKING
}
