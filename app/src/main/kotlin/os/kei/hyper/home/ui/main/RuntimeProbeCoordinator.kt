package os.kei.hyper.home.ui.main

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import os.kei.hyper.home.status.ClientQueryFailure
import os.kei.hyper.home.status.EnrichmentStageState
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.ThemeReceipt

internal fun runtimeRetryDelay(failures: Int) = when (failures) {
  1 -> 3_000L
  2 -> 6_000L
  3 -> 12_000L
  else -> 15_000L
}

/** Main-thread ownership. A core-only poll can finish while a preview is still streaming. */
internal class RuntimeProbeCoordinator(private val scope: CoroutineScope) {
  private class Flight(val service: Any, val revision: Long, var theme: Boolean) {
    var submitted = false
    var superseded = false
    val core = CompletableDeferred<Unit>()
    val metadata = CompletableDeferred<Unit>()
    var job: Job? = null
  }

  private var active: Flight? = null
  private var enrichment: Flight? = null
  private var coreStatus = RuntimeStatusUiState()
  private var themeEnrichment: ThemeReceipt? = null
  private var themeAt = -1L
  var metadataGeneration = 0L
    private set

  fun reset() {
    val previous = active
    val previousEnrichment = enrichment
    active = null
    enrichment = null
    previous?.superseded = true
    previous?.job?.cancel()
    previousEnrichment?.job?.cancel()
    themeEnrichment = themeEnrichment?.let {
      it.copy(
        state = if (it.state != EnrichmentStageState.LOADING) it.state else
          if (it.theme != null) EnrichmentStageState.READY else EnrichmentStageState.IDLE,
        previewState = if (it.previewState != EnrichmentStageState.LOADING) it.previewState else
          if (it.theme?.previewKey != null) EnrichmentStageState.READY else EnrichmentStageState.IDLE)
    }
  }

  fun checking(now: Long, waiting: Boolean) {
    val fresh = coreStatus.report?.takeIf { waiting && it.isFresh(now) }
    if (now - themeAt > RuntimeStatusReport.FRESHNESS_MS && enrichment == null) themeEnrichment = null
    coreStatus = RuntimeStatusUiState(report = fresh, checking = waiting,
      diagnostics = coreStatus.diagnostics.takeIf { fresh != null },
      clientFailure = if (waiting) null else ClientQueryFailure.FRAMEWORK_UNBOUND)
  }

  val core get() = coreStatus
  val full: RuntimeStatusUiState get() {
    val receipt = themeEnrichment?.takeIf { coreStatus.report != null } ?: return coreStatus
    val diagnostics = coreStatus.diagnostics
    return coreStatus.copy(report = coreStatus.report?.copy(iconTheme = receipt.theme),
      themeState = receipt.state, previewState = receipt.previewState,
      diagnostics = diagnostics?.copy(timings = diagnostics.timings?.copy(
        themeMs = receipt.themeMs, previewMs = receipt.previewMs)))
  }

  suspend fun probe(service: Any, revision: Long, theme: Boolean, now: () -> Long,
    publish: () -> Unit, freshMetadata: Boolean = false,
    query: suspend (Boolean, (RuntimeStatusUiState) -> Unit, (ThemeReceipt) -> Unit) -> Unit) {
    val current = active ?: enrichment
    if (current != null && (current.service !== service || current.revision != revision)) reset()
    while (true) {
      val existing = active ?: break
      if (theme && !existing.submitted) existing.theme = true
      existing.core.await()
      if (existing.superseded || !theme || coreStatus.clientFailure != null) return
      if (existing.theme && !freshMetadata) return existing.metadata.await()
    }
    if (theme && !freshMetadata) {
      enrichment?.takeIf { !it.metadata.isCompleted }?.let { return it.metadata.await() }
    }
    val flight = Flight(service, revision, theme)
    active = flight
    checking(now(), true)
    publish()
    flight.job = scope.launch {
      try {
        // Merge a theme observer arriving in the same main-loop turn before committing.
        if (!flight.theme) yield()
        flight.submitted = true
        if (flight.theme) {
          val old = enrichment
          enrichment = flight
          old?.job?.cancel()
        }
        query(flight.theme, { result ->
          if (active === flight) {
            coreStatus = result
            if (result.report?.nativeState == NativeRuntimeState.INACTIVE_USER) {
              themeEnrichment = ThemeReceipt(null, EnrichmentStageState.UNAVAILABLE, EnrichmentStageState.UNAVAILABLE)
              if (enrichment !== flight) {
                enrichment?.job?.cancel()
                enrichment = null
              }
            } else if (flight.theme && result.report != null && (freshMetadata || themeEnrichment?.theme == null)) {
              themeEnrichment = ThemeReceipt(themeEnrichment?.theme,
                EnrichmentStageState.LOADING, EnrichmentStageState.LOADING)
            }
            active = null
            publish()
            flight.core.complete(Unit)
          }
        }, { receipt ->
          if (enrichment === flight) {
            if (receipt.state == EnrichmentStageState.READY && !flight.metadata.isCompleted) {
              themeAt = now()
              metadataGeneration++
            }
            val previous = themeEnrichment?.theme
            themeEnrichment = when {
              receipt.state == EnrichmentStageState.FAILED -> receipt.copy(theme = previous)
              receipt.previewState in listOf(EnrichmentStageState.LOADING, EnrichmentStageState.FAILED) &&
                previous != null && previous.revision == receipt.theme?.revision ->
                receipt.copy(theme = receipt.theme.copy(previewKey = previous.previewKey),
                  previewState = if (!freshMetadata && previous.previewKey != null &&
                    receipt.previewState == EnrichmentStageState.LOADING
                  ) EnrichmentStageState.READY else receipt.previewState)
              else -> receipt
            }
            publish()
            flight.metadata.complete(Unit)
          }
        })
      } finally {
        if (active === flight) active = null
        if (enrichment === flight) enrichment = null
      }
    }
    flight.job?.invokeOnCompletion {
      flight.core.complete(Unit)
      flight.metadata.complete(Unit)
    }
    if (theme) flight.metadata.await() else flight.core.await()
  }
}
