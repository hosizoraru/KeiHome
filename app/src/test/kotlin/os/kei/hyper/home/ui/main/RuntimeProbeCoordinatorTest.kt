package os.kei.hyper.home.ui.main

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.status.*

class RuntimeProbeCoordinatorTest {
  @Test fun concurrentCollectorsShareCoreAndOnlyThemeWaitsForMetadata() = runBlocking {
    val coordinator = RuntimeProbeCoordinator(this)
    val service = Any()
    val release = CompletableDeferred<Unit>()
    var calls = 0
    val report = RuntimeStatusReport("id", 0, 1, 100, NativeRuntimeState.UNAVAILABLE)
    suspend fun collect(theme: Boolean) = coordinator.probe(service, 1, theme, { 101 }, {}) { _, core, metadata ->
      calls++
      core(RuntimeStatusUiState(report))
      release.await()
      metadata(ThemeReceipt(null, EnrichmentStageState.UNAVAILABLE, EnrichmentStageState.UNAVAILABLE))
    }
    val full = launch { collect(true) }
    val fast = launch { collect(false) }
    fast.join()
    assertEquals(1, calls)
    assertFalse(full.isCompleted)
    assertEquals(report, coordinator.core.report)
    assertEquals(EnrichmentStageState.LOADING, coordinator.full.themeState)
    release.complete(Unit)
    full.join()
    coordinator.reset()
    coordinator.checking(120, true)
    assertEquals(report, coordinator.full.report)
    assertTrue(coordinator.full.checking)
    coordinator.checking(40_000, true)
    assertNull(coordinator.full.report)
  }

  @Test fun themeCanJoinCoreBeforeSubmissionAndARebindKeepsFreshObservations() = runBlocking {
    val coordinator = RuntimeProbeCoordinator(this)
    val service = Any()
    val report = RuntimeStatusReport("id", 0, 1, 100, NativeRuntimeState.UNAVAILABLE)
    val theme = SystemIconThemeReport(SystemIconThemeReport.Source.DEFAULT, null, null, 0, 0, true, "rev")
    val calls = mutableListOf<Boolean>()
    suspend fun collect(full: Boolean) = coordinator.probe(service, 1, full, { 101L }, {}) { requested, core, enrich ->
      calls += requested
      core(RuntimeStatusUiState(report))
      if (requested) enrich(ThemeReceipt(theme, EnrichmentStageState.READY, EnrichmentStageState.UNAVAILABLE))
    }
    val fast = launch { collect(false) }
    val full = launch { collect(true) }
    fast.join()
    full.join()
    assertEquals(listOf(true), calls)
    coordinator.reset()
    coordinator.checking(120L, true)
    assertNull(coordinator.core.report?.iconTheme)
    assertEquals(theme, coordinator.full.report?.iconTheme)
    assertEquals(1L, coordinator.metadataGeneration)
  }

  @Test fun backgroundPollKeepsReadyStagesUntilForcedRefreshAndDisconnectClearsCore() = runBlocking {
    val coordinator = RuntimeProbeCoordinator(this)
    val service = Any()
    val ready = EnrichmentStageState.READY
    val loading = EnrichmentStageState.LOADING
    val theme = SystemIconThemeReport(SystemIconThemeReport.Source.THEME, "Theme", "icons", 1, 0, true, "rev")
    val diagnostics = RuntimeStatusDiagnostics(supportsProgressive = true)
    suspend fun poll(now: Long, forced: Boolean, expected: EnrichmentStageState) {
      coordinator.probe(service, 1, true, { now }, {}, forced) { _, core, enrich ->
        val report = RuntimeStatusReport("id", 0, 1, now, NativeRuntimeState.UNAVAILABLE)
        core(RuntimeStatusUiState(report, diagnostics = diagnostics))
        assertEquals(expected, coordinator.full.themeState)
        assertEquals(expected, coordinator.full.previewState)
        enrich(ThemeReceipt(theme, ready, loading))
        assertEquals(expected, coordinator.full.previewState)
        enrich(ThemeReceipt(theme.copy(previewKey = "key"), ready, ready))
      }
    }
    poll(100L, false, loading)
    poll(10_100L, false, ready)
    poll(10_200L, true, loading)
    assertEquals(diagnostics, coordinator.core.diagnostics)
    coordinator.checking(10_201L, waiting = false)
    for (state in listOf(coordinator.core, coordinator.full)) {
      assertNull(state.report)
      assertNull(state.diagnostics)
      assertEquals(ClientQueryFailure.FRAMEWORK_UNBOUND, state.clientFailure)
    }
  }

  @Test fun retriesPlateauAtFifteenSeconds() {
    assertEquals(listOf(3000L, 6000L, 12000L, 15000L, 15000L), (1..5).map(::runtimeRetryDelay))
  }
}
