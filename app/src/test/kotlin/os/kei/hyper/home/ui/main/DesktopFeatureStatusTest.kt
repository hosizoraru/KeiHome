package os.kei.hyper.home.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.DockGlassChoice
import os.kei.hyper.home.data.DockGlassCornerStyle
import os.kei.hyper.home.data.LauncherGlassStyle
import os.kei.hyper.home.data.LauncherLabelMode
import os.kei.hyper.home.data.PadDockChoice
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.status.NativeRuntimeDiagnostic
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState

class DesktopFeatureStatusTest {
  @Test fun performanceGroupsCountOnlyConfirmedSupportedOptions() {
    val ready = DesktopFeatureStatus.ACCEPTED
    val missing = DesktopFeatureStatus.UNAVAILABLE
    val restart = DesktopFeatureStatus.RESTART_REQUIRED
    assertEquals(ready, performanceGroupStatus(listOf(ready, missing)))
    assertEquals(missing, performanceGroupStatus(listOf(missing, missing)))
    assertEquals(restart, performanceGroupStatus(listOf(ready, restart)))
    assertEquals(DesktopFeatureStatus.ERROR, performanceGroupStatus(listOf(restart, DesktopFeatureStatus.TIMED_OUT)))
    assertEquals(DesktopFeatureStatus.CHECKING, performanceGroupStatus(listOf(ready, DesktopFeatureStatus.PENDING)))
    assertEquals(DesktopFeatureStatus.OUT_OF_SCOPE, performanceGroupStatus(listOf(DesktopFeatureStatus.OUT_OF_SCOPE)))
  }

  private val now = 100_000L
  private val version = 123L
  private val dock = DockGlassUiState(saved = DockGlassChoice(enabled = true))
  private val labels = LauncherLabelUiState(saved = LauncherLabelMode.TWO_LINES)
  private val glass = LauncherGlassUiState(saved = LauncherGlassStyle.DARK)
  private val report = RuntimeStatusReport(
    requestId = "authenticated-request",
    userId = 0,
    moduleVersion = version,
    checkedAtElapsed = now,
    nativeState = NativeRuntimeState.READY,
    launcherPid = 9700,
    launcherStartTicks = 3210,
    launcherLabelMode = LauncherLabelMode.TWO_LINES.nativeValue,
    dockGlassEnabled = true,
    dockGlassPid = 9700,
    dockGlassStartTicks = 3210,
    dockGlassCornerStyle = dock.saved!!.options,
    launcherGlassAvailable = true,
    launcherGlassStyle = LauncherGlassStyle.DARK.nativeValue,
    launcherCapabilities = LauncherRuntimeCapabilities.KNOWN,
  )
  private val runtime = RuntimeStatusUiState(report = report)

  private fun assertStatuses(
    expected: DesktopFeatureStatus,
    runtime: RuntimeStatusUiState = this.runtime,
    inScope: Boolean = true,
    at: Long = now,
    moduleVersion: Long = version,
    dock: DockGlassUiState = this.dock,
    labels: LauncherLabelUiState = this.labels,
    glass: LauncherGlassUiState = this.glass,
  ) {
    assertEquals(listOf(expected, expected, expected), listOf(
      desktopDockStatus(dock, runtime, inScope, at, moduleVersion),
      desktopLabelStatus(labels, runtime, inScope, at, moduleVersion),
      desktopGlassStatus(glass, runtime, inScope, at, moduleVersion),
    ))
  }

  @Test fun previouslyConfirmedLabelModeDoesNotConfirmNewAppearance() {
    val saved = LauncherLabelUiState(saved = LauncherLabelMode.NATIVE, options = 9)
    val ack = report.copy(launcherCapabilities = 65540, launcherLabelMode = 0)
    fun status(value: Int?) = desktopLabelStatus(saved, runtime.copy(report = ack.copy(launcherAppearance = value)),
      true, now, version)
    assertEquals(DesktopFeatureStatus.PENDING, status(null))
    assertEquals(DesktopFeatureStatus.PENDING, status(1))
    assertEquals(DesktopFeatureStatus.ACCEPTED, status(9))
  }

  @Test fun matchingNativeConfigurationAcceptsAllFeatures() {
    assertStatuses(DesktopFeatureStatus.ACCEPTED)
    assertStatuses(DesktopFeatureStatus.ACCEPTED, runtime.copy(checking = true))
  }

  @Test fun scopeOverridesEvenAnAcceptedReceiptAndPreferenceFailures() {
    assertStatuses(DesktopFeatureStatus.OUT_OF_SCOPE, inScope = false)
    assertStatuses(DesktopFeatureStatus.OUT_OF_SCOPE, inScope = false,
      dock = dock.copy(saved = null, unavailable = true, saving = true, failed = true),
      labels = labels.copy(saved = null, unavailable = true, saving = true, failed = true),
      glass = glass.copy(saved = null, unavailable = true, saving = true, failed = true))
  }

  @Test fun unavailablePreferencesTakePriorityOverSavedReceiptsAndOtherPreferenceStates() {
    assertStatuses(DesktopFeatureStatus.UNAVAILABLE,
      dock = dock.copy(unavailable = true, saving = true, failed = true),
      labels = labels.copy(unavailable = true, saving = true, failed = true),
      glass = glass.copy(unavailable = true, saving = true, failed = true))
  }

  @Test fun savingDoesNotReuseThePreviouslyAcceptedSavedChoiceOrAnOldFailure() {
    assertStatuses(DesktopFeatureStatus.SAVING,
      dock = dock.copy(saving = true, failed = true, pending = dock.saved!!.copy(enabled = false)),
      labels = labels.copy(saving = true, failed = true, pending = LauncherLabelMode.NATIVE),
      glass = glass.copy(saving = true, failed = true, pending = LauncherGlassStyle.SYSTEM))
  }

  @Test fun failedSavesCannotFallBackToPreviouslyAcceptedSavedChoices() {
    assertStatuses(DesktopFeatureStatus.ERROR,
      dock = dock.copy(failed = true, pending = dock.saved!!.copy(enabled = false)),
      labels = labels.copy(failed = true, pending = LauncherLabelMode.NATIVE),
      glass = glass.copy(failed = true, pending = LauncherGlassStyle.SYSTEM))
  }

  @Test fun failedPreferenceReadsAreErrorsEvenWithoutAnySavedChoice() {
    assertStatuses(DesktopFeatureStatus.ERROR,
      dock = DockGlassUiState(failed = true),
      labels = LauncherLabelUiState(failed = true),
      glass = LauncherGlassUiState(failed = true))
    assertStatuses(DesktopFeatureStatus.ERROR,
      dock = dock.copy(failed = true),
      labels = labels.copy(failed = true),
      glass = glass.copy(failed = true))
  }

  @Test fun unreadPreferencesRemainLoadingEvenWithNativeReceipts() {
    assertStatuses(DesktopFeatureStatus.LOADING,
      dock = DockGlassUiState(), labels = LauncherLabelUiState(), glass = LauncherGlassUiState())
  }

  @Test fun savedPreferencesAndAReceiverGreetingAloneStayPending() {
    assertStatuses(DesktopFeatureStatus.UNKNOWN, RuntimeStatusUiState())
    assertStatuses(DesktopFeatureStatus.CHECKING, RuntimeStatusUiState(checking = true))
    for (state in listOf(
      runtime.copy(report = report.copy(launcherLabelMode = null, dockGlassEnabled = null,
        dockGlassPid = null, dockGlassStartTicks = null, dockGlassCornerStyle = null, launcherGlassStyle = null)),
    )) assertStatuses(DesktopFeatureStatus.PENDING, state)
  }

  @Test fun retainedReceiptsExpireAndCannotSurviveAFutureElapsedTimestamp() {
    assertStatuses(DesktopFeatureStatus.ACCEPTED, at = now + RuntimeStatusReport.FRESHNESS_MS)
    assertStatuses(DesktopFeatureStatus.UNKNOWN, at = now + RuntimeStatusReport.FRESHNESS_MS + 1)
    assertStatuses(DesktopFeatureStatus.UNKNOWN, at = now - 1)
    assertStatuses(DesktopFeatureStatus.CHECKING, runtime.copy(checking = true),
      at = now + RuntimeStatusReport.FRESHNESS_MS + 1)
  }

  @Test fun upgradesAndDowngradesBothRequireTheCurrentModuleVersion() {
    for (installedVersion in listOf(version - 1, version + 1))
      assertStatuses(DesktopFeatureStatus.UNKNOWN, moduleVersion = installedVersion)
  }

  @Test fun queryReadFailureOrTimeoutInvalidatesEveryRetainedReceipt() {
    for (state in listOf(
      runtime.copy(readFailed = true),
      runtime.copy(timedOut = true),
      runtime.copy(readFailed = true, checking = true),
      runtime.copy(timedOut = true, checking = true),
    )) assertStatuses(if (state.readFailed) DesktopFeatureStatus.READ_FAILED else DesktopFeatureStatus.TIMED_OUT, state)
  }

  @Test fun inactiveUserCannotAcceptAnyFeatureEvenWithMatchingAcknowledgements() {
    assertStatuses(DesktopFeatureStatus.UNKNOWN,
      runtime.copy(report = report.copy(nativeState = NativeRuntimeState.INACTIVE_USER)))
  }

  @Test fun featureAcknowledgementsRemainValidWhenOnlyMonetIsUnavailable() {
    assertStatuses(DesktopFeatureStatus.ACCEPTED, runtime.copy(report = report.copy(
      nativeState = NativeRuntimeState.UNAVAILABLE,
      detail = NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE)))
  }

  @Test fun labelAcknowledgementsMustMatchEveryModeIncludingNative() {
    for (mode in LauncherLabelMode.entries) {
      val saved = LauncherLabelUiState(saved = mode)
      for (actual in LauncherLabelMode.entries) {
        val state = runtime.copy(report = report.copy(launcherLabelMode = actual.nativeValue))
        assertEquals(if (mode == actual) DesktopFeatureStatus.ACCEPTED else DesktopFeatureStatus.PENDING,
          desktopLabelStatus(saved, state, true, now, version))
      }
      assertEquals(DesktopFeatureStatus.PENDING,
        desktopLabelStatus(saved, runtime.copy(report = report.copy(launcherLabelMode = null)), true, now, version))
    }
  }

  @Test fun nativeLabelModeStillRequiresAFreshCurrentReceiver() {
    val saved = LauncherLabelUiState(saved = LauncherLabelMode.NATIVE)
    val native = report.copy(launcherLabelMode = LauncherLabelMode.NATIVE.nativeValue)
    for (state in listOf(
      RuntimeStatusUiState(),
      runtime.copy(report = native.copy(checkedAtElapsed = now - RuntimeStatusReport.FRESHNESS_MS - 1)),
      runtime.copy(report = native.copy(moduleVersion = version - 1)),
      runtime.copy(report = native.copy(nativeState = NativeRuntimeState.INACTIVE_USER)),
      runtime.copy(report = native, readFailed = true),
      runtime.copy(report = native, timedOut = true),
    )) assertEquals(when {
      state.readFailed -> DesktopFeatureStatus.READ_FAILED
      state.timedOut -> DesktopFeatureStatus.TIMED_OUT
      else -> DesktopFeatureStatus.UNKNOWN
    }, desktopLabelStatus(saved, state, true, now, version))
  }

  @Test fun dockRequiresItsOwnCompleteProcessAndConfigurationAckEvenWhenMonetIsReady() {
    for (observation in listOf(
      report.copy(dockGlassEnabled = false),
      report.copy(dockGlassCornerStyle = DockGlassCornerStyle.ROUNDED.nativeValue),
      report.copy(dockGlassCornerStyle = null),
      report.copy(dockGlassPid = null),
      report.copy(dockGlassStartTicks = null),
    )) assertEquals(DesktopFeatureStatus.PENDING,
      desktopDockStatus(dock, runtime.copy(report = observation), true, now, version))
  }

  @Test fun aConfirmedDisabledDockStillRequiresMatchingStyleAndItsOwnReceiverIdentity() {
    for (cornerStyle in DockGlassCornerStyle.entries) {
      val saved = DockGlassUiState(saved = DockGlassChoice(enabled = false, cornerStyle = cornerStyle))
      val disabled = report.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
        launcherPid = null, launcherStartTicks = null, launcherCapabilities = null, dockGlassEnabled = false,
        dockGlassCornerStyle = saved.saved!!.options)
      assertEquals(DesktopFeatureStatus.ACCEPTED,
        desktopDockStatus(saved, runtime.copy(report = disabled), true, now, version))
      for (observation in listOf(
        disabled.copy(dockGlassEnabled = null),
        disabled.copy(dockGlassPid = null),
        disabled.copy(dockGlassStartTicks = null),
        disabled.copy(dockGlassCornerStyle = 1 - cornerStyle.nativeValue),
      )) assertEquals(DesktopFeatureStatus.UNKNOWN,
        desktopDockStatus(saved, runtime.copy(report = observation), true, now, version))
    }
  }

  @Test fun launcherGlassRequiresAnExactAckForEveryStyleIncludingSystem() {
    for (style in LauncherGlassStyle.entries) {
      val saved = LauncherGlassUiState(saved = style)
      for (actual in LauncherGlassStyle.entries) {
        val state = runtime.copy(report = report.copy(launcherGlassStyle = actual.nativeValue))
        assertEquals(if (style == actual) DesktopFeatureStatus.ACCEPTED else DesktopFeatureStatus.PENDING,
          desktopGlassStatus(saved, state, true, now, version))
      }
      assertEquals(DesktopFeatureStatus.PENDING,
        desktopGlassStatus(saved, runtime.copy(report = report.copy(launcherGlassStyle = null)), true, now, version))
    }
  }

  @Test fun explicitGlassCapabilityAbsenceDoesNotImplyOtherFeaturesAreUnavailable() {
    val state = runtime.copy(report = report.copy(launcherGlassAvailable = false, launcherGlassStyle = null,
      launcherCapabilities = LauncherRuntimeCapabilities.KNOWN and
        (LauncherRuntimeCapabilities.GLASS or LauncherRuntimeCapabilities.GLASS_PAIR).inv()))
    assertEquals(DesktopFeatureStatus.UNAVAILABLE, desktopGlassStatus(glass, state, true, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED, desktopDockStatus(dock, state, true, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED, desktopLabelStatus(labels, state, true, now, version))
  }

  @Test fun invalidRuntimeCannotEstablishEvenCapabilityAbsence() {
    val missing = report.copy(launcherGlassAvailable = false, launcherGlassStyle = null,
      launcherCapabilities = LauncherRuntimeCapabilities.MONET)
    for (state in listOf(
      runtime.copy(report = missing, readFailed = true),
      runtime.copy(report = missing, timedOut = true),
      runtime.copy(report = missing.copy(checkedAtElapsed = now - RuntimeStatusReport.FRESHNESS_MS - 1)),
      runtime.copy(report = missing.copy(moduleVersion = version + 1)),
      runtime.copy(report = missing.copy(nativeState = NativeRuntimeState.INACTIVE_USER)),
    )) {
      assertStatuses(when {
        state.readFailed -> DesktopFeatureStatus.READ_FAILED
        state.timedOut -> DesktopFeatureStatus.TIMED_OUT
        else -> DesktopFeatureStatus.UNKNOWN
      }, state)
      for (bit in listOf(8, 4, 16, 32)) assertEquals(null, desktopCapability(state, now, version, bit))
    }
  }

  @Test fun eachMissingCapabilityDisablesOnlyItsOwnFeatureEvenWithAnOldAck() {
    for (bit in listOf(LauncherRuntimeCapabilities.DOCK, LauncherRuntimeCapabilities.LABELS,
      LauncherRuntimeCapabilities.GLASS)) {
      val removed = when (bit) {
        LauncherRuntimeCapabilities.LABELS -> bit or LauncherRuntimeCapabilities.APPEARANCE or LauncherRuntimeCapabilities.INDEPENDENT_TITLES
        LauncherRuntimeCapabilities.GLASS -> bit or LauncherRuntimeCapabilities.GLASS_PAIR
        LauncherRuntimeCapabilities.DOCK ->
          bit or LauncherRuntimeCapabilities.DOCK_LAYOUT or LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING
        else -> bit
      }
      val state = runtime.copy(report = report.copy(launcherCapabilities = LauncherRuntimeCapabilities.KNOWN and removed.inv()))
      val statuses = listOf(
        desktopDockStatus(dock, state, true, now, version),
        desktopLabelStatus(labels, state, true, now, version),
        desktopGlassStatus(glass, state, true, now, version),
      )
      assertEquals(listOf(8, 4, 16).map {
        if (it == bit) DesktopFeatureStatus.UNAVAILABLE else DesktopFeatureStatus.ACCEPTED
      }, statuses)
      assertFalse(desktopControlEnabled(true, false, false, true, desktopCapability(state, now, version, bit)))
    }
    assertStatuses(DesktopFeatureStatus.UNAVAILABLE,
      runtime.copy(report = report.copy(launcherCapabilities = LauncherRuntimeCapabilities.MONET,
        nativeState = NativeRuntimeState.UNAVAILABLE)))
    val unsupported = runtime.copy(report = report.copy(launcherCapabilities = LauncherRuntimeCapabilities.MONET))
    assertEquals(DesktopFeatureStatus.UNAVAILABLE,
      desktopDockStatus(dock.copy(failed = true), unsupported, true, now, version))
    assertEquals(DesktopFeatureStatus.UNAVAILABLE,
      desktopLabelStatus(LauncherLabelUiState(), unsupported, true, now, version))
    assertEquals(DesktopFeatureStatus.UNAVAILABLE,
      desktopGlassStatus(glass.copy(unavailable = true), unsupported, true, now, version))
    assertStatuses(DesktopFeatureStatus.OUT_OF_SCOPE, unsupported, inScope = false)
  }

  @Test fun unknownLegacyAndUnboundCapabilitiesNeverDisableControlsAsUnsupported() {
    for (observation in listOf(
      report.copy(launcherCapabilities = null),
      report.copy(launcherPid = null, launcherStartTicks = null),
      report.copy(launcherCapabilities = 0, launcherPid = null, launcherStartTicks = null),
      report.copy(launcherCapabilities = LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE),
      report.copy(launcherCapabilities = 64),
    )) {
      val state = runtime.copy(report = observation.copy(launcherLabelMode = null,
        dockGlassEnabled = null, launcherGlassAvailable = false, launcherGlassStyle = null))
      assertStatuses(DesktopFeatureStatus.UNKNOWN, state)
      assertEquals(null, desktopCapability(state, now, version, 8))
      assertTrue(desktopControlEnabled(true, false, false, true, desktopCapability(state, now, version, 8)))
    }
  }

  @Test fun authenticatedDiagnosticOnlyZeroDisablesAllFeaturesWithoutASuccessfulOverview() {
    val zero = report.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
      detail = NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE, launcherCapabilities = 0,
      launcherLabelMode = null, dockGlassEnabled = null, dockGlassPid = null,
      dockGlassStartTicks = null, dockGlassCornerStyle = null,
      launcherGlassAvailable = false, launcherGlassStyle = null)
    val state = RuntimeStatusUiState(report = requireNotNull(RuntimeStatusReport.decode(zero.encode())))
    assertStatuses(DesktopFeatureStatus.UNAVAILABLE, state)
    assertStatuses(DesktopFeatureStatus.UNAVAILABLE, state,
      dock = DockGlassUiState(), labels = LauncherLabelUiState(), glass = LauncherGlassUiState())
    val capabilities = listOf(LauncherRuntimeCapabilities.DOCK, LauncherRuntimeCapabilities.LABELS,
      LauncherRuntimeCapabilities.GLASS).map { desktopCapability(state, now, version, it) }
    assertEquals(listOf(false, false, false), capabilities)
    for (supported in capabilities)
      assertFalse(desktopControlEnabled(true, false, false, true, supported))
    assertFalse(desktopDockLayoutEnabled(true, false, desktopCapability(state, now, version, 32)))
    assertFalse(desktopDockSaveSupported(requireNotNull(dock.saved), capabilities[0], false))
    assertEquals(DesktopSyncSummary(0, 0, false),
      desktopSyncSummary(List(3) { DesktopFeatureStatus.UNAVAILABLE }, capabilities))
  }

  @Test fun missingOrUnreadableZeroGreetingCannotEstablishUnsupportedCapabilities() {
    val zero = report.copy(nativeState = NativeRuntimeState.UNAVAILABLE,
      detail = NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE, launcherCapabilities = 0,
      launcherLabelMode = null, dockGlassEnabled = null, dockGlassPid = null,
      dockGlassStartTicks = null, dockGlassCornerStyle = null,
      launcherGlassAvailable = false, launcherGlassStyle = null)
    for (state in listOf(
      RuntimeStatusUiState(),
      RuntimeStatusUiState(report = zero.copy(launcherCapabilities = null)),
      RuntimeStatusUiState(report = zero.copy(checkedAtElapsed = now - RuntimeStatusReport.FRESHNESS_MS - 1)),
      RuntimeStatusUiState(report = zero.copy(moduleVersion = version + 1)),
      RuntimeStatusUiState(report = zero.copy(nativeState = NativeRuntimeState.INACTIVE_USER)),
      RuntimeStatusUiState(report = zero, readFailed = true),
      RuntimeStatusUiState(report = zero, timedOut = true),
    )) {
      assertStatuses(when {
        state.readFailed -> DesktopFeatureStatus.READ_FAILED
        state.timedOut -> DesktopFeatureStatus.TIMED_OUT
        else -> DesktopFeatureStatus.UNKNOWN
      }, state)
      val capabilities = listOf(8, 4, 16).map { desktopCapability(state, now, version, it) }
      assertEquals(listOf(null, null, null), capabilities)
      assertEquals(DesktopSyncSummary(0, 0, false),
        desktopSyncSummary(List(3) { DesktopFeatureStatus.UNKNOWN }, capabilities))
    }
  }

  @Test fun horizontalPaddingRequiresItsOwnCapabilityAndExactAck() {
    val choice = requireNotNull(dock.saved).copy(horizontalPaddingDeltaDp = 12)
    val configured = dock.copy(saved = choice)
    val oldNative = runtime.copy(report = report.copy(launcherCapabilities =
      LauncherRuntimeCapabilities.KNOWN and LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING.inv()))
    assertEquals(DesktopFeatureStatus.HORIZONTAL_PADDING_UNAVAILABLE,
      desktopDockStatus(configured, oldNative, true, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED, desktopDockStatus(dock, oldNative, true, now, version))
    assertEquals(DesktopFeatureStatus.PENDING, desktopDockStatus(configured, runtime, true, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED, desktopDockStatus(configured,
      runtime.copy(report = report.copy(dockGlassCornerStyle = choice.options)), true, now, version))
    assertFalse(desktopDockSaveSupported(choice, true, true, false))
    assertTrue(desktopDockSaveSupported(choice.copy(horizontalPaddingDeltaDp = 0), true, true, false))
  }

  @Test fun missingLayoutCapabilityPreservesBasicDockControlAndSavedGeometry() {
    val legacyChoice = DockGlassChoice(
      enabled = true,
      cornerStyle = DockGlassCornerStyle.RECENTS,
      verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
    val legacyDock = DockGlassUiState(saved = legacyChoice)
    val state = runtime.copy(report = report.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.DOCK,
      dockGlassCornerStyle = legacyChoice.options,
    ))
    val basicEnabled = desktopControlEnabled(true, false, false, true, desktopCapability(state, now, version, 8))
    assertTrue(basicEnabled)
    assertTrue(desktopDockSaveSupported(legacyChoice, true, false))
    assertFalse(desktopDockSaveSupported(legacyChoice, false, false))
    assertFalse(desktopDockLayoutEnabled(true, basicEnabled, desktopCapability(state, now, version, 32)))
    assertEquals(DesktopFeatureStatus.ACCEPTED, desktopDockStatus(legacyDock, state, true, now, version))
    for (choice in listOf(
      DockGlassChoice(enabled = true),
      DockGlassChoice(enabled = true, cornerStyle = DockGlassCornerStyle.PAD),
      DockGlassChoice(enabled = true, verticalPaddingDp = 24),
      DockGlassChoice(enabled = true, verticalOffsetDp = 8),
      DockGlassChoice(enabled = false, cornerStyle = DockGlassCornerStyle.CUSTOM, customRadiusDp = 30),
    )) {
      val saved = DockGlassUiState(saved = choice)
      assertEquals(DesktopFeatureStatus.LAYOUT_UNAVAILABLE, desktopDockStatus(saved, state, true, now, version))
      assertEquals(choice, saved.saved)
      assertFalse(desktopDockSaveSupported(choice, true, false))
      assertTrue(desktopDockSaveSupported(choice, true, true))
      assertTrue(desktopDockSaveSupported(choice, null, null))
    }
    assertTrue(desktopDockLayoutEnabled(true, basicEnabled, null))
    assertTrue(desktopDockLayoutEnabled(true, basicEnabled, true))
    assertFalse(desktopDockLayoutEnabled(false, basicEnabled, true))
  }

  @Test fun supportedCountsExcludeUnsupportedAndNeverDeclareSuccessWithoutKnownCapabilities() {
    val accepted = DesktopFeatureStatus.ACCEPTED
    val unsupported = DesktopFeatureStatus.UNAVAILABLE
    assertEquals(DesktopSyncSummary(2, 2, true),
      desktopSyncSummary(listOf(accepted, accepted, unsupported), listOf(true, true, false)))
    assertEquals(DesktopSyncSummary(0, 1, false),
      desktopSyncSummary(listOf(DesktopFeatureStatus.PENDING, unsupported, unsupported), listOf(true, false, false)))
    assertEquals(DesktopSyncSummary(0, 0, false),
      desktopSyncSummary(List(3) { unsupported }, List(3) { false }))
    assertEquals(DesktopSyncSummary(0, 0, false),
      desktopSyncSummary(List(3) { accepted }, List(3) { null }))
    assertEquals(DesktopSyncSummary(1, 1, false),
      desktopSyncSummary(listOf(accepted, accepted, unsupported), listOf(true, null, false)))
    assertFalse(desktopSyncSummary(listOf(DesktopFeatureStatus.LAYOUT_UNAVAILABLE, unsupported, unsupported),
      listOf(true, false, false)).ready)
    assertFalse(desktopSyncSummary(listOf(accepted, DesktopFeatureStatus.OUT_OF_SCOPE, unsupported),
      listOf(true, null, false)).ready)
  }

  @Test fun dockWithoutLayoutKeepsLegacyChooserAndResetAvailableButBlocksGeometry() {
    val state = runtime.copy(report = report.copy(launcherCapabilities = LauncherRuntimeCapabilities.DOCK))
    val supported = desktopCapability(state, now, version, LauncherRuntimeCapabilities.DOCK)
    val layoutSupported = desktopCapability(state, now, version, LauncherRuntimeCapabilities.DOCK_LAYOUT)
    val controlsEnabled = desktopControlEnabled(true, false, false, true, supported)
    for (style in DockGlassCornerStyle.entries) {
      val saved = DockGlassChoice(enabled = true, cornerStyle = style,
        verticalPaddingDp = 26, verticalOffsetDp = 37, customRadiusDp = 42)
      assertEquals(DesktopDockControls(true, true, false), desktopDockControls(saved, controlsEnabled, layoutSupported))
      assertEquals(style == DockGlassCornerStyle.RECENTS || style == DockGlassCornerStyle.ROUNDED,
        desktopDockCornerStyleSupported(style, layoutSupported))
      assertEquals(DesktopFeatureStatus.LAYOUT_UNAVAILABLE,
        desktopDockStatus(DockGlassUiState(saved = saved), state, true, now, version))
      assertEquals(style, saved.cornerStyle)
      assertEquals(37, saved.verticalOffsetDp)
      assertEquals(DesktopDockControls(false, true, false),
        desktopDockControls(saved.copy(enabled = false), controlsEnabled, layoutSupported))
      assertEquals(DesktopDockControls(false, false, false), desktopDockControls(saved, false, layoutSupported))
    }
    assertEquals(DesktopDockControls(false, false, false), desktopDockControls(null, controlsEnabled, layoutSupported))
  }

  @Test fun explicitLegacySelectionEscapesPersistedExtraStyleAndOffsetsWithoutLayoutSupport() {
    for (enabled in listOf(false, true)) for (savedStyle in DockGlassCornerStyle.entries) {
      val saved = DockGlassChoice(enabled = enabled, cornerStyle = savedStyle,
        verticalPaddingDp = 26, verticalOffsetDp = 37, customRadiusDp = 42)
      for (target in listOf(DockGlassCornerStyle.RECENTS, DockGlassCornerStyle.ROUNDED)) {
        val selected = requireNotNull(desktopDockCornerSelection(saved, target, false))
        assertEquals(DockGlassChoice(
          enabled = enabled,
          cornerStyle = target,
          verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
        ), selected)
        assertTrue(desktopDockSaveSupported(selected, true, false))
        assertTrue(selected.options in 0..1)
        val pending = runtime.copy(report = report.copy(launcherCapabilities = LauncherRuntimeCapabilities.DOCK,
          dockGlassCornerStyle = null))
        assertEquals(DesktopFeatureStatus.PENDING,
          desktopDockStatus(DockGlassUiState(saved = selected), pending, true, now, version))
        val acknowledged = pending.copy(report = pending.report!!.copy(
          dockGlassEnabled = enabled, dockGlassCornerStyle = selected.options))
        assertEquals(DesktopFeatureStatus.ACCEPTED,
          desktopDockStatus(DockGlassUiState(saved = selected), acknowledged, true, now, version))
      }
      for (target in listOf(DockGlassCornerStyle.PAD, DockGlassCornerStyle.CONCENTRIC, DockGlassCornerStyle.CUSTOM))
        assertNull(desktopDockCornerSelection(saved, target, false))
      assertEquals(savedStyle, saved.cornerStyle)
      assertEquals(26, saved.verticalPaddingDp)
      assertEquals(37, saved.verticalOffsetDp)
      assertEquals(42, saved.customRadiusDp)
    }
  }

  @Test fun supportedOrUnknownLayoutKeepsAllStylesAndPreservesGeometryOnSelection() {
    val saved = DockGlassChoice(enabled = true, cornerStyle = DockGlassCornerStyle.CUSTOM,
      verticalPaddingDp = 26, verticalOffsetDp = 37, customRadiusDp = 42)
    for (layoutSupported in listOf(true, null)) {
      assertEquals(DesktopDockControls(true, true, true), desktopDockControls(saved, true, layoutSupported))
      for (target in DockGlassCornerStyle.entries) {
        assertTrue(desktopDockCornerStyleSupported(target, layoutSupported))
        assertEquals(saved.copy(cornerStyle = target), desktopDockCornerSelection(saved, target, layoutSupported))
      }
    }
  }

  @Test fun preferenceFailureAndScopeStillPreventEditingWhenCapabilityIsSupported() {
    assertFalse(desktopControlEnabled(false, false, false, true, true))
    assertFalse(desktopControlEnabled(true, true, false, true, true))
    assertFalse(desktopControlEnabled(true, false, true, true, true))
    assertFalse(desktopControlEnabled(true, false, false, false, true))
  }

  @Test fun padDockTracksBootLatchRestartRequirementAndLiveOptionsAck() {
    val activeFloatingCaps = LauncherRuntimeCapabilities.KNOWN
    val activeNoFloatingCaps = LauncherRuntimeCapabilities.KNOWN and
      LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE.inv()
    val inactiveCaps = LauncherRuntimeCapabilities.KNOWN and
      (LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE).inv()
    val unsupportedCaps = LauncherRuntimeCapabilities.KNOWN and
      (LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE or
        LauncherRuntimeCapabilities.PAD_DOCK_FLOATING or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE).inv()

    val enabledChoice = PadDockChoice(enabled = true, recentCount = 2, compactSpacing = false, showSearchIcon = true)
    val floatingChoice = enabledChoice.copy(floatingDock = true)
    val disabledChoice = PadDockChoice(enabled = false)

    // Boot-inactive launcher with Pad Dock enabled in prefs requires restart.
    val bootInactive = runtime.copy(report = report.copy(
      launcherCapabilities = inactiveCaps,
      launcherPadDockOptions = enabledChoice.options,
    ))
    assertTrue(padDockRequiresRestart(enabledChoice, bootInactive, now, version))
    assertEquals(DesktopFeatureStatus.RESTART_REQUIRED,
      desktopPadDockStatus(PadDockUiState(saved = enabledChoice), bootInactive, true, now, version))
    assertFalse(padDockRequiresRestart(disabledChoice, bootInactive, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED,
      desktopPadDockStatus(PadDockUiState(saved = disabledChoice), bootInactive.copy(
        report = bootInactive.report!!.copy(launcherPadDockOptions = disabledChoice.options),
      ), true, now, version))

    // Boot-active launcher (floating inactive) with matching live options is ACCEPTED;
    // enabling floatingDock requires restart; live option mismatch stays PENDING.
    val bootActive = runtime.copy(report = report.copy(
      launcherCapabilities = activeNoFloatingCaps,
      launcherPadDockOptions = enabledChoice.options,
    ))
    assertFalse(padDockRequiresRestart(enabledChoice, bootActive, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED,
      desktopPadDockStatus(PadDockUiState(saved = enabledChoice), bootActive, true, now, version))
    assertTrue(padDockRequiresRestart(floatingChoice, bootActive, now, version))
    assertEquals(DesktopFeatureStatus.RESTART_REQUIRED,
      desktopPadDockStatus(PadDockUiState(saved = floatingChoice), bootActive, true, now, version))
    assertEquals(DesktopFeatureStatus.PENDING,
      desktopPadDockStatus(
        PadDockUiState(saved = enabledChoice.copy(showXiaoaiIcon = true)),
        bootActive, true, now, version,
      ))

    // Boot-active launcher with floating active accepts floatingChoice and requires restart to disable floating.
    val bootFloatingActive = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps,
      launcherPadDockOptions = floatingChoice.options,
    ))
    assertFalse(padDockRequiresRestart(floatingChoice, bootFloatingActive, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED,
      desktopPadDockStatus(PadDockUiState(saved = floatingChoice), bootFloatingActive, true, now, version))
    assertTrue(padDockRequiresRestart(enabledChoice, bootFloatingActive, now, version))
    assertTrue(padDockRequiresRestart(disabledChoice, bootFloatingActive, now, version))

    // Disabling Pad Dock while launcher booted active requires restart to restore phone hotseat.
    assertTrue(padDockRequiresRestart(disabledChoice, bootActive, now, version))
    assertEquals(DesktopFeatureStatus.RESTART_REQUIRED,
      desktopPadDockStatus(PadDockUiState(saved = disabledChoice), bootActive, true, now, version))

    // Missing PAD_DOCK capability means UNAVAILABLE on tablets, or RESTART_REQUIRED right after module update.
    val unsupported = runtime.copy(report = report.copy(
      launcherCapabilities = unsupportedCaps,
      launcherPadDockOptions = null,
    ))
    assertEquals(DesktopFeatureStatus.UNAVAILABLE,
      desktopPadDockStatus(PadDockUiState(saved = enabledChoice), unsupported, true, now, version, launcherNeedsRestart = false))
    assertEquals(DesktopFeatureStatus.RESTART_REQUIRED,
      desktopPadDockStatus(PadDockUiState(saved = enabledChoice), unsupported, true, now, version, launcherNeedsRestart = true))
    assertTrue(padDockRequiresRestart(enabledChoice, unsupported, now, version, launcherNeedsRestart = true))
    assertFalse(padDockRequiresRestart(disabledChoice, unsupported, now, version, launcherNeedsRestart = true))
  }

  @Test fun tabletDockDetectionRemainsStableAcrossUpdateRestartAndPollingGaps() {
    assertTrue(hasTabletCharacteristic("tablet"))
    assertTrue(hasTabletCharacteristic("nosdcard, tablet ,xiaomi"))
    assertFalse(hasTabletCharacteristic("default,nosdcard"))
    assertFalse(hasTabletCharacteristic("tablet_like"))
    assertFalse(hasTabletCharacteristic(""))

    // A tablet device stays tablet even when capabilities are null (poll gap) or launcherNeedsRestart is true.
    assertTrue(isTabletDockLauncher(tabletDevice = true, scopeChecking = true, dockSupported = null, padDockSupported = null, launcherNeedsRestart = true))
    assertTrue(isTabletDockLauncher(tabletDevice = true, scopeChecking = false, dockSupported = false, padDockSupported = false, launcherNeedsRestart = true))

    // A phone device never flips to tablet during scope checks, update restarts, or missing report polls.
    assertFalse(isTabletDockLauncher(tabletDevice = false, scopeChecking = true, dockSupported = false, padDockSupported = false, launcherNeedsRestart = false))
    assertFalse(isTabletDockLauncher(tabletDevice = false, scopeChecking = false, dockSupported = null, padDockSupported = null, launcherNeedsRestart = false))
    assertFalse(isTabletDockLauncher(tabletDevice = false, scopeChecking = false, dockSupported = false, padDockSupported = false, launcherNeedsRestart = true))
    // Fallback detects a tablet launcher binary when phone capabilities are confirmed absent on a settled process.
    assertTrue(isTabletDockLauncher(tabletDevice = false, scopeChecking = false, dockSupported = false, padDockSupported = false, launcherNeedsRestart = false))
  }

  @Test fun padDockRestartReasonDistinguishesPadDockFloatingAndModuleUpdate() {
    val activeNoFloatingCaps = LauncherRuntimeCapabilities.KNOWN and
      LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE.inv()
    val activeFloatingCaps = LauncherRuntimeCapabilities.KNOWN
    val inactiveCaps = LauncherRuntimeCapabilities.KNOWN and
      (LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE).inv()
    val unsupportedCaps = LauncherRuntimeCapabilities.KNOWN and
      (LauncherRuntimeCapabilities.PAD_DOCK or LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE or
        LauncherRuntimeCapabilities.PAD_DOCK_FLOATING or LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE).inv()

    val padOnly = PadDockChoice(enabled = true, floatingDock = false)
    val padFloating = PadDockChoice(enabled = true, floatingDock = true)
    val off = PadDockChoice(enabled = false)

    val inactive = runtime.copy(report = report.copy(launcherCapabilities = inactiveCaps))
    val activeNoFloating = runtime.copy(report = report.copy(launcherCapabilities = activeNoFloatingCaps))
    val activeFloating = runtime.copy(report = report.copy(launcherCapabilities = activeFloatingCaps))
    val unsupported = runtime.copy(report = report.copy(launcherCapabilities = unsupportedCaps))

    val dirty = padFloating.copy(recentCount = 10, emptyRecentFallback = true)
    val custom = dirty.copy(floatingTriggerPortraitMask = 0)
    val legacy15 = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps, launcherPadDockOptions = dirty.options, launcherPadDockTriggerZone = 0,
    ))
    val legacySchema22 = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps, launcherPadDockOptions = dirty.options, launcherPadDockTriggerZone = null,
    ))
    assertEquals(PadDockRestartReason.MODULE_UPDATE, padDockRestartReason(custom, legacy15, now, version, true))
    assertEquals(PadDockRestartReason.NONE, padDockRestartReason(custom, legacy15, now, version, false))
    assertEquals(PadDockRestartReason.MODULE_UPDATE, padDockRestartReason(custom, legacySchema22, now, version, true))
    assertEquals(DesktopFeatureStatus.PENDING,
      desktopPadDockStatus(PadDockUiState(saved = custom), legacySchema22, true, now, version, launcherNeedsRestart = false))
    val settledCustomReport = report.copy(
      nativeState = NativeRuntimeState.READY,
      launcherPid = 200,
      launcherStartTicks = 900L,
      launcherCapabilities = activeFloatingCaps,
      launcherPadDockOptions = custom.options,
      launcherPadDockTriggerZone = custom.triggerZoneWire,
      dockGlassEnabled = false,
      dockGlassCornerStyle = DockGlassChoice(enabled = false).options,
      dockGlassPid = 200,
      dockGlassStartTicks = 900L,
      launcherGlassAvailable = true,
      launcherGlassStyle = os.kei.hyper.home.data.LauncherGlassStyle.SYSTEM.nativeValue,
      launcherPadRecentsEnabled = false,
    )
    assertTrue(isDockRestartSettled(
      padState = PadDockUiState(saved = custom),
      dockState = DockGlassUiState(saved = DockGlassChoice(enabled = false)),
      glassState = LauncherGlassUiState(saved = os.kei.hyper.home.data.LauncherGlassStyle.SYSTEM),
      padRecentsState = PadRecentsUiState(saved = os.kei.hyper.home.data.PadRecentsChoice(enabled = false)),
      runtime = runtime.copy(report = settledCustomReport),
      previousLauncher = 100 to 800L,
      inScope = true,
      glassInScope = true,
      isTabletDevice = false,
      now = now,
      moduleVersion = version,
    ))
    assertFalse(isDockRestartSettled(
      padState = PadDockUiState(saved = custom),
      dockState = DockGlassUiState(saved = DockGlassChoice(enabled = false)),
      glassState = LauncherGlassUiState(saved = os.kei.hyper.home.data.LauncherGlassStyle.SYSTEM),
      padRecentsState = PadRecentsUiState(saved = os.kei.hyper.home.data.PadRecentsChoice(enabled = false)),
      runtime = runtime.copy(report = settledCustomReport.copy(launcherPadDockTriggerZone = 0)),
      previousLauncher = 100 to 800L,
      inScope = true,
      glassInScope = true,
      isTabletDevice = false,
      now = now,
      moduleVersion = version,
    ))
    val emptyFallbackOnly = padFloating.copy(recentCount = 3, emptyRecentFallback = true)
    val tablet = runtime.copy(report = report.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.PAD_DOCK,
      launcherPadDockOptions = PadDockChoice(recentCount = 10).options,
    ))
    val legacy14Bit = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps,
      launcherPadDockOptions = PadDockOptions.stripEmptyFallback(dirty.options),
    ))
    val legacy14BitEmptyOnly = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps,
      launcherPadDockOptions = PadDockOptions.stripEmptyFallback(emptyFallbackOnly.options),
    ))
    val legacyClamped = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps,
      launcherPadDockOptions = PadDockOptions.clampLegacy12Bit(dirty.options),
    ))
    val unrelatedPending = runtime.copy(report = report.copy(
      launcherCapabilities = activeFloatingCaps,
      launcherPadDockOptions = dirty.copy(compactSpacing = false).options,
    ))
    assertEquals(PadDockRestartReason.NONE, padDockRestartReason(dirty, tablet, now, version, true, true))
    assertEquals(PadDockRestartReason.MODULE_UPDATE, padDockRestartReason(off, unsupported, now, version, true, true))
    assertEquals(DesktopFeatureStatus.ACCEPTED,
      desktopPadDockStatus(PadDockUiState(saved = dirty), tablet, true, now, version, isTabletDevice = true))
    assertEquals(PadDockRestartReason.MODULE_UPDATE,
      padDockRestartReason(dirty, legacy14Bit, now, version, launcherNeedsRestart = true))
    assertEquals(PadDockRestartReason.MODULE_UPDATE,
      padDockRestartReason(emptyFallbackOnly, legacy14BitEmptyOnly, now, version, launcherNeedsRestart = true))
    assertEquals(PadDockRestartReason.NONE,
      padDockRestartReason(emptyFallbackOnly, legacy14BitEmptyOnly, now, version, launcherNeedsRestart = false))
    assertEquals(PadDockRestartReason.MODULE_UPDATE,
      padDockRestartReason(dirty, legacyClamped, now, version, launcherNeedsRestart = true))
    // Missing or unrelated live-option ACK must stay PENDING, not falsely prompt MODULE_UPDATE.
    assertEquals(PadDockRestartReason.NONE,
      padDockRestartReason(dirty, activeFloating, now, version, launcherNeedsRestart = true))
    assertEquals(PadDockRestartReason.NONE,
      padDockRestartReason(dirty, unrelatedPending, now, version, launcherNeedsRestart = true))
    assertEquals(PadDockRestartReason.PAD_DOCK, padDockRestartReason(padOnly, inactive, now, version))
    assertEquals(PadDockRestartReason.PAD_DOCK, padDockRestartReason(padFloating, inactive, now, version))
    assertEquals(PadDockRestartReason.NONE, padDockRestartReason(padOnly, activeNoFloating, now, version))
    assertEquals(PadDockRestartReason.FLOATING_DOCK, padDockRestartReason(padFloating, activeNoFloating, now, version))
    assertEquals(PadDockRestartReason.NONE, padDockRestartReason(padFloating, activeFloating, now, version))
    assertEquals(PadDockRestartReason.FLOATING_DOCK, padDockRestartReason(padOnly, activeFloating, now, version))
    assertEquals(PadDockRestartReason.PAD_DOCK, padDockRestartReason(off, activeFloating, now, version))
    assertEquals(PadDockRestartReason.MODULE_UPDATE, padDockRestartReason(padOnly, unsupported, now, version, launcherNeedsRestart = true))
  }

  @Test fun padRecentsStatusTracksLiveSyncRestartAndTabletUnavailability() {
    val supportedCaps = LauncherRuntimeCapabilities.PAD_RECENTS
    val unsupportedCaps = LauncherRuntimeCapabilities.KNOWN and LauncherRuntimeCapabilities.PAD_RECENTS.inv()
    val onChoice = os.kei.hyper.home.data.PadRecentsChoice(enabled = true)
    val offChoice = os.kei.hyper.home.data.PadRecentsChoice(enabled = false)

    val ackOn = runtime.copy(report = report.copy(
      launcherCapabilities = supportedCaps,
      launcherPadRecentsEnabled = true,
    ))
    val ackOff = runtime.copy(report = report.copy(
      launcherCapabilities = supportedCaps,
      launcherPadRecentsEnabled = false,
    ))
    assertEquals(DesktopFeatureStatus.ACCEPTED,
      desktopPadRecentsStatus(PadRecentsUiState(saved = onChoice), ackOn, true, now, version))
    assertEquals(DesktopFeatureStatus.PENDING,
      desktopPadRecentsStatus(PadRecentsUiState(saved = onChoice), ackOff, true, now, version))
    assertEquals(DesktopFeatureStatus.ACCEPTED,
      desktopPadRecentsStatus(PadRecentsUiState(saved = offChoice), ackOff, true, now, version))

    val unsupported = runtime.copy(report = report.copy(
      launcherCapabilities = unsupportedCaps,
      launcherPadRecentsEnabled = null,
    ))
    assertEquals(DesktopFeatureStatus.UNAVAILABLE,
      desktopPadRecentsStatus(PadRecentsUiState(saved = onChoice), unsupported, true, now, version, launcherNeedsRestart = false))
    assertEquals(DesktopFeatureStatus.RESTART_REQUIRED,
      desktopPadRecentsStatus(PadRecentsUiState(saved = onChoice), unsupported, true, now, version, launcherNeedsRestart = true))
  }

  @Test fun defaultDockGeometryDisablesResetWhileAnyCustomizationEnablesIt() {
    val defaultModern = DockGlassChoice(enabled = true)
    assertFalse(defaultModern.hasCustomGeometry(layoutSupported = true))
    assertFalse(desktopDockControls(defaultModern, controlsEnabled = true, layoutSupported = true).resetGeometry)

    val customizedPadding = defaultModern.copy(verticalPaddingDp = 20)
    assertTrue(customizedPadding.hasCustomGeometry(layoutSupported = true))
    assertTrue(desktopDockControls(customizedPadding, controlsEnabled = true, layoutSupported = true).resetGeometry)

    val customizedHorizontal = defaultModern.copy(horizontalPaddingDeltaDp = 4)
    assertTrue(customizedHorizontal.hasCustomGeometry(layoutSupported = true))

    val defaultLegacy = DockGlassChoice(
      enabled = true,
      cornerStyle = DockGlassCornerStyle.RECENTS,
      verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
    assertFalse(defaultLegacy.hasCustomGeometry(layoutSupported = false))
    assertFalse(desktopDockControls(defaultLegacy, controlsEnabled = true, layoutSupported = false).resetGeometry)
    assertTrue(defaultModern.hasCustomGeometry(layoutSupported = false))
    assertTrue(desktopDockControls(defaultModern, controlsEnabled = true, layoutSupported = false).resetGeometry)
  }

  @Test fun dockSectionPlacesStyleRecentsAndMaterialToMatchScreenOrder() {
    assertEquals(
      listOf(DesktopFeature.DOCK_STYLE, DesktopFeature.PAD_RECENTS, DesktopFeature.DOCK_MATERIAL),
      DesktopSection.DOCK.features,
    )
    assertEquals(
      listOf(
        DesktopFeature.SEARCH_MATERIAL,
        DesktopFeature.SEARCH_ACTION,
        DesktopFeature.LABELS,
        DesktopFeature.ICON_SHAPE,
        DesktopFeature.SMALL_FOLDER_SCALE,
        DesktopFeature.DRAWER_BACKGROUND,
      ),
      DesktopSection.APPEARANCE.features,
    )
    assertEquals(
      DesktopSection.APPEARANCE.features,
      AppearancePage.entries.flatMap(AppearancePage::features),
    )
    assertEquals(
      DesktopSection.APPEARANCE.features.size,
      DesktopSection.APPEARANCE.features.toSet().size,
    )
  }

  @Test fun wave2bStatusesHandleUnsupportedRestartAndAcceptanceCleanly() {
    val sfsChoice = os.kei.hyper.home.data.SmallFolderScaleChoice(110)
    val sfsState = SmallFolderScaleUiState(saved = sfsChoice)
    val dbgChoice = os.kei.hyper.home.data.DrawerBackgroundChoice(unlockBlur = true, blurRadiusDp = 80)
    val dbgState = DrawerBackgroundUiState(saved = dbgChoice)
    val oldLauncher = RuntimeStatusUiState(
      report = RuntimeStatusReport(
        requestId = "r", userId = 0, moduleVersion = version, checkedAtElapsed = now,
        nativeState = NativeRuntimeState.READY, launcherPid = 100, launcherStartTicks = 200,
        launcherCapabilities = LauncherRuntimeCapabilities.LABELS,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopSmallFolderScaleStatus(sfsState, oldLauncher, inScope = true, now, version, launcherNeedsRestart = false),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopSmallFolderScaleStatus(sfsState, oldLauncher, inScope = true, now, version, launcherNeedsRestart = true),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopDrawerBackgroundStatus(dbgState, oldLauncher, inScope = true, now, version, launcherNeedsRestart = true),
    )
    val readyLauncher = RuntimeStatusUiState(
      report = RuntimeStatusReport(
        requestId = "r", userId = 0, moduleVersion = version, checkedAtElapsed = now,
        nativeState = NativeRuntimeState.READY, launcherPid = 100, launcherStartTicks = 200,
        launcherCapabilities = LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE or LauncherRuntimeCapabilities.DRAWER_BACKGROUND,
        launcherSmallFolderScalePct = sfsChoice.scalePercent,
        launcherDrawerBgOptions = dbgChoice.options,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopSmallFolderScaleStatus(sfsState, readyLauncher, inScope = true, now, version),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopDrawerBackgroundStatus(dbgState, readyLauncher, inScope = true, now, version),
    )

    val mhdChoice = os.kei.hyper.home.data.MamlHdScaleChoice(os.kei.hyper.home.data.MamlHdScaleMode.HD_1_5X)
    val mhdState = MamlHdScaleUiState(saved = mhdChoice)
    val scChoice = os.kei.hyper.home.data.SearchCapsuleChoice(os.kei.hyper.home.data.SearchCapsuleMode.GLOBAL_SEARCH)
    val scState = SearchCapsuleUiState(saved = scChoice)
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopMamlHdScaleStatus(mhdState, oldLauncher, inScope = true, now, version, launcherNeedsRestart = false),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopSearchCapsuleStatus(scState, oldLauncher, inScope = true, now, version, launcherNeedsRestart = true),
    )
    val wave3Launcher = RuntimeStatusUiState(
      report = RuntimeStatusReport(
        requestId = "r", userId = 0, moduleVersion = version, checkedAtElapsed = now,
        nativeState = NativeRuntimeState.READY, launcherPid = 100, launcherStartTicks = 200,
        launcherCapabilities = LauncherRuntimeCapabilities.MAML_HD_SCALE or LauncherRuntimeCapabilities.SEARCH_CAPSULE,
        launcherMamlHdScaleMode = mhdChoice.wireValue,
        launcherSearchCapsuleEnabled = true,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopMamlHdScaleStatus(mhdState, wave3Launcher, inScope = true, now, version),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopSearchCapsuleStatus(scState, wave3Launcher, inScope = true, now, version),
    )
  }

  @Test fun dockRestartSettledRequiresNewReadyProcessAndMaterialAcknowledgements() {
    val padChoice = PadDockChoice(enabled = true, floatingDock = false)
    val dockChoice = DockGlassChoice(enabled = false)
    val glassChoice = os.kei.hyper.home.data.LauncherGlassStyle.SYSTEM
    val recentsChoice = os.kei.hyper.home.data.PadRecentsChoice(enabled = true)
    val padState = PadDockUiState(saved = padChoice)
    val dockState = DockGlassUiState(saved = dockChoice)
    val glassState = LauncherGlassUiState(saved = glassChoice)
    val recentsState = PadRecentsUiState(saved = recentsChoice)
    val activeNoFloatingCaps = LauncherRuntimeCapabilities.KNOWN and
      LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE.inv()
    val previousLauncher = 1001 to 50_000L

    fun settled(state: RuntimeStatusUiState, tablet: Boolean = false) = isDockRestartSettled(
      padState = padState,
      dockState = dockState,
      glassState = glassState,
      padRecentsState = recentsState,
      runtime = state,
      previousLauncher = previousLauncher,
      inScope = true,
      glassInScope = true,
      isTabletDevice = tablet,
      now = now,
      moduleVersion = version,
      launcherNeedsRestart = false,
    )

    // Missing or UNAVAILABLE report while launcher is restarting must NOT mark settled.
    assertFalse(settled(RuntimeStatusUiState(report = null, checking = true)))
    assertFalse(settled(runtime.copy(report = report.copy(
      nativeState = NativeRuntimeState.UNAVAILABLE,
      launcherPid = null,
      launcherStartTicks = null,
      launcherCapabilities = null,
    ))))

    // Old launcher process identity must NOT mark settled even if ACKs happen to match.
    val fullSettledNewReport = report.copy(
      nativeState = NativeRuntimeState.READY,
      launcherPid = 2002,
      launcherStartTicks = 55_000L,
      launcherCapabilities = activeNoFloatingCaps,
      launcherPadDockOptions = padChoice.options,
      dockGlassEnabled = dockChoice.enabled,
      dockGlassCornerStyle = dockChoice.options,
      dockGlassPid = 2002,
      dockGlassStartTicks = 55_000L,
      launcherGlassAvailable = true,
      launcherGlassStyle = glassChoice.nativeValue,
      launcherPadRecentsEnabled = recentsChoice.enabled,
    )
    assertTrue(settled(runtime.copy(report = fullSettledNewReport.copy(
      launcherCapabilities = activeNoFloatingCaps and LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE.inv(),
      launcherPadDockOptions = PadDockChoice().options,
      launcherPadRecentsEnabled = null,
    )), tablet = true))
    assertFalse(settled(runtime.copy(report = fullSettledNewReport.copy(
      launcherPid = previousLauncher.first,
      launcherStartTicks = previousLauncher.second,
    ))))

    // New launcher process that connected before syncDirtyMaterials must NOT mark settled.
    assertFalse(settled(runtime.copy(report = fullSettledNewReport.copy(
      launcherPadDockOptions = null,
      dockGlassEnabled = null,
      launcherGlassStyle = null,
      launcherPadRecentsEnabled = null,
    ))))
    assertFalse(settled(runtime.copy(report = fullSettledNewReport.copy(launcherPadRecentsEnabled = null))))

    // New launcher with mismatched boot_active floating bit still requires restart.
    assertFalse(settled(runtime.copy(report = fullSettledNewReport.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.KNOWN,
    ))))

    // New launcher with matching boot_active bits and all Dock-section ACKs settles immediately.
    assertTrue(settled(runtime.copy(report = fullSettledNewReport)))
  }

  @Test fun desktopPollDelayBacksOffDuringPendingAndResetsWhenSettled() {
    assertEquals(30_000L, desktopPollDelayMs(needsFastRetry = false, consecutiveFastPolls = 0))
    assertEquals(3_000L, desktopPollDelayMs(needsFastRetry = true, consecutiveFastPolls = 0))
    assertEquals(3_000L, desktopPollDelayMs(needsFastRetry = true, consecutiveFastPolls = 1))
    assertEquals(5_000L, desktopPollDelayMs(needsFastRetry = true, consecutiveFastPolls = 2))
    assertEquals(10_000L, desktopPollDelayMs(needsFastRetry = true, consecutiveFastPolls = 3))
    assertEquals(30_000L, desktopPollDelayMs(needsFastRetry = true, consecutiveFastPolls = 4))
    assertEquals(30_000L, desktopPollDelayMs(needsFastRetry = true, consecutiveFastPolls = 99))
  }

  @Test fun iconShapeStatusAndOptionCountersTrackShapeBitsIndependently() {
    // Label bits: app color (1) + folder color (2 shl 4) + app shadow (1 shl 6) + folder shadow (1 shl 7)
    // Shape bits: adaptive mask (1 shl 2) + big icon shape (1 shl 3)
    assertEquals(0, countCustomizedLabelOptions(0))
    assertEquals(0, countCustomizedIconShapeOptions(0))
    assertEquals(0, countCustomizedLabelOptions(ICON_SHAPE_OPTIONS_MASK))
    assertEquals(2, countCustomizedIconShapeOptions(ICON_SHAPE_OPTIONS_MASK))
    val allLabelBits = 1 or (2 shl 4) or (1 shl 6) or (1 shl 7)
    assertEquals(4, countCustomizedLabelOptions(allLabelBits))
    assertEquals(0, countCustomizedIconShapeOptions(allLabelBits))
    assertEquals(4, countCustomizedLabelOptions(allLabelBits or ICON_SHAPE_OPTIONS_MASK))
    assertEquals(2, countCustomizedIconShapeOptions(allLabelBits or ICON_SHAPE_OPTIONS_MASK))

    val state = LauncherLabelUiState(
      saved = os.kei.hyper.home.data.LauncherLabelMode.NATIVE,
      options = 1 shl 2, // adaptive mask only
    )
    val labelsOnlyReport = report.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.LABELS,
      launcherLabelMode = 0,
      launcherAppearance = null,
    )
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopIconShapeStatus(state, runtime.copy(report = labelsOnlyReport), inScope = true, now, version),
    )

    val appearanceCaps = LauncherRuntimeCapabilities.LABELS or LauncherRuntimeCapabilities.APPEARANCE
    val unconfirmedShape = report.copy(
      launcherCapabilities = appearanceCaps,
      launcherLabelMode = 0,
      launcherAppearance = 0,
    )
    assertEquals(
      DesktopFeatureStatus.PENDING,
      desktopIconShapeStatus(state, runtime.copy(report = unconfirmedShape), inScope = true, now, version),
    )

    // Matching shape bits accept even if unrelated label bits differ.
    val confirmedShape = unconfirmedShape.copy(launcherAppearance = (1 shl 2) or 1)
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopIconShapeStatus(state, runtime.copy(report = confirmedShape), inScope = true, now, version),
    )

    // Default shape bits accept on legacy null launcherAppearance when LABELS is confirmed.
    val defaultState = state.copy(options = 0)
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopIconShapeStatus(
        defaultState,
        runtime.copy(report = unconfirmedShape.copy(launcherAppearance = null)),
        inScope = true,
        now,
        version,
      ),
    )
  }

  @Test fun appearanceGroupStatusPrioritizesActionableStatesOverReady() {
    assertEquals(
      AppearanceGroupStatus.ERROR,
      appearanceGroupStatus(listOf(DesktopFeatureStatus.ACCEPTED, DesktopFeatureStatus.TIMED_OUT)),
    )
    assertEquals(
      AppearanceGroupStatus.RESTART_REQUIRED,
      appearanceGroupStatus(listOf(DesktopFeatureStatus.ACCEPTED, DesktopFeatureStatus.RESTART_REQUIRED)),
    )
    assertEquals(
      AppearanceGroupStatus.OUT_OF_SCOPE,
      appearanceGroupStatus(listOf(DesktopFeatureStatus.OUT_OF_SCOPE, DesktopFeatureStatus.UNAVAILABLE)),
    )
    assertEquals(
      AppearanceGroupStatus.UNAVAILABLE,
      appearanceGroupStatus(listOf(DesktopFeatureStatus.UNAVAILABLE, DesktopFeatureStatus.UNAVAILABLE)),
    )
    assertEquals(
      AppearanceGroupStatus.CHECKING,
      appearanceGroupStatus(listOf(DesktopFeatureStatus.ACCEPTED, DesktopFeatureStatus.CHECKING)),
    )
    assertEquals(
      AppearanceGroupStatus.READY,
      appearanceGroupStatus(listOf(DesktopFeatureStatus.ACCEPTED, DesktopFeatureStatus.UNAVAILABLE)),
    )
  }

  @Test fun mamlTickerIdleStatusFollowsCapabilityAckAndRestart() {
    val defaultSaved = LauncherPerformanceUiState(
      saved = os.kei.hyper.home.data.LauncherPerformanceChoice(),
    )
    val supportedReport = report.copy(
      launcherCapabilities = LauncherRuntimeCapabilities.KNOWN,
      launcherMamlTickerIdleEnabled = true,
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopMamlTickerIdleStatus(defaultSaved, runtime.copy(report = supportedReport), inScope = true, now, version),
    )
    assertEquals(
      DesktopFeatureStatus.PENDING,
      desktopMamlTickerIdleStatus(
        defaultSaved,
        runtime.copy(report = supportedReport.copy(launcherMamlTickerIdleEnabled = false)),
        inScope = true,
        now,
        version,
      ),
    )
    val disabledSaved = LauncherPerformanceUiState(
      saved = os.kei.hyper.home.data.LauncherPerformanceChoice(mamlTickerIdle = false),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopMamlTickerIdleStatus(
        disabledSaved,
        runtime.copy(report = supportedReport.copy(launcherMamlTickerIdleEnabled = false)),
        inScope = true,
        now,
        version,
      ),
    )
    val unsupportedCaps = LauncherRuntimeCapabilities.KNOWN and LauncherRuntimeCapabilities.MAML_TICKER_IDLE.inv()
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopMamlTickerIdleStatus(
        defaultSaved,
        runtime.copy(report = supportedReport.copy(launcherCapabilities = unsupportedCaps, launcherMamlTickerIdleEnabled = null)),
        inScope = true,
        now,
        version,
        launcherNeedsRestart = false,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.RESTART_REQUIRED,
      desktopMamlTickerIdleStatus(
        defaultSaved,
        runtime.copy(report = supportedReport.copy(launcherCapabilities = unsupportedCaps, launcherMamlTickerIdleEnabled = null)),
        inScope = true,
        now,
        version,
        launcherNeedsRestart = true,
      ),
    )
  }
}
