package os.kei.hyper.home.status

import org.junit.Assert.*
import org.junit.Test

class RuntimeStatusProtocolTest {
  private val request = RuntimeStatusRequest("new", 0, 22, true, progressive = true)
  private val values = mapOf("request_id" to "new", "request_user" to 0, "request_started" to 22L,
    "request_theme" to false, "progressive_v1" to RuntimeStatusProtocol.progressiveValue(request))

  @Test fun progressiveReceiptsHaveTheirOwnDeadline() {
    val start = request.startedAtElapsed
    assertTrue(request.isPending(start + 10_000))
    assertFalse(request.isPending(start + 10_001))
    assertFalse(request.copy(progressive = false).isPending(start + 10_001))
    assertTrue(request.isEnrichmentPending(start + 20_000))
    assertFalse(request.isEnrichmentPending(start + 20_001))
    assertFalse(request.isEnrichmentPending(start - 1))
    assertFalse(request.copy(userId = -1).isEnrichmentPending(start))
  }

  @Test fun metadataIsVisibleAtCompletionAndCannotBeReplacedByADuplicate() {
    val waiter = RuntimeStatusInbox.Pending(request)
    val theme = SystemIconThemeReport(SystemIconThemeReport.Source.THEME, "Theme", "icons", 1, 0, true, "first")
    val receipt = ThemeReceipt(theme, EnrichmentStageState.READY, EnrichmentStageState.LOADING)
    var observed: ThemeReceipt? = null
    waiter.theme.invokeOnCompletion { observed = waiter.metadata }
    assertTrue(waiter.acceptMetadata(receipt))
    assertSame(receipt, observed)
    assertFalse(waiter.acceptMetadata(receipt.copy(theme = theme.copy(revision = "duplicate"))))
    assertSame(receipt, waiter.metadata)
  }

  @Test fun onlyMissingServerReceiptTriggersSplitBrainRecovery() {
    assertEquals(listOf(ClientQueryFailure.NO_SERVER_RECEIPT), ClientQueryFailure.entries.filter { it.requiresBinderRefresh })
  }

  @Test fun progressiveBitIsNonceBoundAndInvisibleToLegacyResidents() {
    assertEquals("new|1", values["progressive_v1"])
    assertEquals(false, values["request_theme"])
    assertEquals(request, RuntimeStatusProtocol.decodeRequest(values))
    assertEquals(request.copy(includeIconTheme = false),
      RuntimeStatusProtocol.decodeRequest(values + ("progressive_v1" to "new|0")))
    val old = values + mapOf("request_id" to "old", "request_theme" to true)
    assertEquals(request.copy(id = "old", progressive = false), RuntimeStatusProtocol.decodeRequest(old))
    assertFalse(RuntimeStatusDiagnostics.decode(null, "legacy").supportsProgressive)
  }

  @Test fun separateDesktopSlotLeavesCoreUntouchedAndOldSlotStillDecodes() {
    val desktop = RuntimeStatusRequest("desktop", 0, 24, desktopAction = DesktopAppearanceAction.INSPECT)
    val value = RuntimeStatusProtocol.desktopValue(desktop)
    assertEquals(desktop, RuntimeStatusProtocol.decodeDesktop(value))
    assertNull(RuntimeStatusProtocol.decodeDesktop("$value|bad"))
    assertEquals(request, RuntimeStatusProtocol.decodeRequest(values + ("desktop_request_v1" to value)))
    assertEquals(desktop, RuntimeStatusProtocol.decodeRequest(values + mapOf("request_id" to desktop.id,
      "request_started" to 24L, "desktop_action" to "INSPECT")))
  }

  @Test fun serverTimingsRemainOptionalAndNeverOverwriteClientStages() {
    val timing = RuntimeStatusTimings(dispatchAgeMs = 10, nativeMs = 11, coreMs = 12, themeMs = 13, previewMs = 14)
    val diagnostics = RuntimeStatusDiagnostics(NativeUnavailableReason.PEER_CLOSED_BEFORE_GREETING,
      "early EOF", timing, supportsProgressive = true, supportsDesktopSlot = true)
    assertEquals(diagnostics, RuntimeStatusDiagnostics.fromExtras(diagnostics.reason?.name, diagnostics.detail,
      diagnostics.timings?.serverStages(), diagnostics.supportsProgressive, diagnostics.supportsDesktopSlot))
    assertNull(RuntimeStatusDiagnostics.fromExtras("unknown", null, null, false, false).reason)
    assertNull(RuntimeStatusTimings.decode(intArrayOf(1)))
  }
}
