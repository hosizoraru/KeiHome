package os.kei.hyper.home.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState

class IconPackImportReadinessTest {
  private val version = 119010999L

  private fun snapshot(themesInScope: Boolean = true) = FrameworkSnapshot(
    name = "LSPosed",
    apiVersion = 102,
    systemInScope = true,
    target = null,
    launcherTarget = null,
    themesInScope = themesInScope,
  )

  private fun report(moduleVersion: Long = version) = RuntimeStatusReport(
    requestId = "req-1",
    userId = 0,
    moduleVersion = moduleVersion,
    checkedAtElapsed = 1_000L,
    nativeState = NativeRuntimeState.READY,
  )

  @Test fun readinessReportsExactBlockerForEveryState() {
    val readyFramework = FrameworkUiState(connected = true, snapshot = snapshot(themesInScope = true))
    val readyRuntime = RuntimeStatusUiState(report = report(version))

    assertEquals(
      NativeIconImportReadiness.READY,
      nativeIconImportReadiness(readyFramework, readyRuntime, version),
    )
    assertTrue(nativeIconImportReadiness(readyFramework, readyRuntime, version).isReady)

    assertEquals(
      NativeIconImportReadiness.CHECKING,
      nativeIconImportReadiness(FrameworkUiState(connected = false, checking = true), readyRuntime, version),
    )
    assertEquals(
      NativeIconImportReadiness.FRAMEWORK_DISCONNECTED,
      nativeIconImportReadiness(FrameworkUiState(connected = false, checking = false), readyRuntime, version),
    )
    assertEquals(
      NativeIconImportReadiness.FRAMEWORK_READ_FAILED,
      nativeIconImportReadiness(readyFramework.copy(readFailed = true), readyRuntime, version),
    )
    assertEquals(
      NativeIconImportReadiness.CHECKING,
      nativeIconImportReadiness(FrameworkUiState(connected = true, snapshot = null, checking = true), readyRuntime, version),
    )
    assertEquals(
      NativeIconImportReadiness.FRAMEWORK_READ_FAILED,
      nativeIconImportReadiness(FrameworkUiState(connected = true, snapshot = null, checking = false), readyRuntime, version),
    )
    assertEquals(
      NativeIconImportReadiness.THEMES_SCOPE_MISSING,
      nativeIconImportReadiness(FrameworkUiState(connected = true, snapshot = snapshot(themesInScope = false)), readyRuntime, version),
    )
    assertEquals(
      NativeIconImportReadiness.RUNTIME_READ_FAILED,
      nativeIconImportReadiness(readyFramework, RuntimeStatusUiState(report = report(version), readFailed = true), version),
    )
    assertEquals(
      NativeIconImportReadiness.RUNTIME_TIMED_OUT,
      nativeIconImportReadiness(readyFramework, RuntimeStatusUiState(report = null, timedOut = true), version),
    )
    assertEquals(
      NativeIconImportReadiness.CHECKING,
      nativeIconImportReadiness(readyFramework, RuntimeStatusUiState(report = null, checking = true), version),
    )
    assertEquals(
      NativeIconImportReadiness.RUNTIME_NOT_REPORTED,
      nativeIconImportReadiness(readyFramework, RuntimeStatusUiState(report = null, checking = false), version),
    )
    assertEquals(
      NativeIconImportReadiness.MODULE_VERSION_MISMATCH,
      nativeIconImportReadiness(readyFramework, RuntimeStatusUiState(report = report(version - 1)), version),
    )
  }

  @Test fun activeAlertSurfacesImportFailuresPendingAndAutoApplyIssuesCleanly() {
    val autoIssue = NativeAutoApplyIssue(
      token = "tok-1",
      sourceId = "apple",
      localId = "local-apple-1",
      reason = NativeAutoApplyFailureReason.CANCELLED_OR_INCOMPLETE,
      detail = "Themes closed early",
    )

    // Suppressed during preparation.
    val whilePreparing = activeIconPackImportAlert(
      IconPacksUiState(preparing = true, error = "boom", autoApplyIssue = autoIssue),
    )
    assertFalse(whilePreparing.hasContent)

    // Auto-apply issue surfaces when import completed and idle.
    val autoOnly = activeIconPackImportAlert(
      IconPacksUiState(
        nativeResult = NativeIconImportReport("tok-1", 0, "apple", "IMPORTED", localId = "local-apple-1", convertedReady = true),
        autoApplyIssue = autoIssue,
      ),
    )
    assertTrue(autoOnly.hasContent)
    assertNull(autoOnly.result)
    assertEquals(autoIssue, autoOnly.autoApplyIssue)

    // Pending import receipt takes precedence over auto-apply issue.
    val pendingReport = NativeIconImportReport("tok-2", 0, "apple", "UNCERTAIN")
    val pending = activeIconPackImportAlert(
      IconPacksUiState(nativeImporting = "apple", nativeResult = pendingReport, autoApplyIssue = autoIssue),
    )
    assertEquals(pendingReport, pending.result)
    assertNull(pending.autoApplyIssue)

    // Eligibility failure surfaces result and suppresses redundant auto-apply banner.
    val eligibility = NativeIconImportReport("tok-3", 0, "apple", "IMPORTED", localId = "local-3", convertedReady = false)
    val eligibilityAlert = activeIconPackImportAlert(
      IconPacksUiState(nativeResult = eligibility, autoApplyIssue = autoIssue),
    )
    assertEquals(eligibility, eligibilityAlert.result)
    assertNull(eligibilityAlert.autoApplyIssue)

    // Source filtering respects predicate.
    val filteredOut = activeIconPackImportAlert(
      IconPacksUiState(autoApplyIssue = autoIssue),
      includeError = false,
      matchesSourceId = { it == "other" },
    )
    assertFalse(filteredOut.hasContent)

    // Already-active launcher theme suppresses stale auto-apply alert.
    val alreadyActive = activeIconPackImportAlert(
      IconPacksUiState(autoApplyIssue = autoIssue),
      activeLocalId = "local-apple-1",
    )
    assertFalse(alreadyActive.hasContent)
  }

  @Test fun deriveAutoApplyIssueIgnoresAlreadyNavigatedOrAppliedImports() {
    val report = NativeIconImportReport(
      token = "tok-expired",
      userId = 0,
      sourceId = "coloros:classic:SYSTEM:hash:system-fallback-v6:DEFAULT",
      status = "IMPORTED",
      localId = "local-coloros-1",
      message = "Imported; automatic application request expired",
      convertedReady = true,
      autoApplyToken = null,
    )
    val genuineState = os.kei.hyper.home.status.IconImportLocalState(result = report)
    val derived = deriveAutoApplyIssue(
      stored = genuineState,
      autoApplyEnabled = true,
      activeLocalId = "some-other-theme",
      dismissedToken = null,
    )
    assertEquals(NativeAutoApplyFailureReason.AUTHORIZATION_UNAVAILABLE, derived?.reason)
    assertEquals("local-coloros-1", derived?.localId)

    // Already consumed auto-apply navigation must never resurface as an auto-apply failure.
    assertNull(
      deriveAutoApplyIssue(
        stored = genuineState.copy(navigated = setOf("tok-expired")),
        autoApplyEnabled = true,
        activeLocalId = "some-other-theme",
        dismissedToken = null,
      ),
    )

    // Already active on the launcher must never surface as an incomplete auto-apply.
    assertNull(
      deriveAutoApplyIssue(
        stored = genuineState,
        autoApplyEnabled = true,
        activeLocalId = "local-coloros-1",
        dismissedToken = null,
      ),
    )

    // Disabled auto-apply or dismissed token suppresses derivation.
    assertNull(
      deriveAutoApplyIssue(
        stored = genuineState,
        autoApplyEnabled = false,
        activeLocalId = "some-other-theme",
        dismissedToken = null,
      ),
    )
    assertNull(
      deriveAutoApplyIssue(
        stored = genuineState,
        autoApplyEnabled = true,
        activeLocalId = "some-other-theme",
        dismissedToken = "tok-expired",
      ),
    )
  }
}
