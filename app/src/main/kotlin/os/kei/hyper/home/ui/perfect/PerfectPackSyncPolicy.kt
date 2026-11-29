package os.kei.hyper.home.ui.perfect

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import os.kei.hyper.home.iconpack.perfect.PerfectIconCatalog
import os.kei.hyper.home.iconpack.perfect.PerfectIconRemote

/** Discovery is coalesced; failed attempts can retry on a later resume, never on a timer. */
internal class PerfectCatalogBootstrap {
  private var attempted = false
  private var retryAfter = 0L

  fun shouldCheck(state: PerfectPackState, nowMillis: Long): Boolean =
    !attempted && !state.busy && state.retryAtMillis <= nowMillis && retryAfter <= nowMillis &&
      state.remote?.availableStyles.isNullOrEmpty() &&
      !(state.catalog?.let { it.gitBacked && it.styles.isNotEmpty() } == true)

  fun started() { attempted = true }
  fun retryWhenEligible() { attempted = false }
  fun failed(nowMillis: Long) {
    attempted = false
    retryAfter = nowMillis + 30_000
  }
}

/** Local/sparse status reads must not erase a complete index already read for this revision. */
internal fun retainPerfectCatalogMetadata(
  previous: PerfectIconRemote?,
  current: PerfectIconRemote?,
  catalog: PerfectIconCatalog? = null,
): PerfectIconRemote? {
  val complete = previous?.takeIf {
    it.availableStyles.isNotEmpty() && (current == null || it.revision == current.revision)
  } ?: catalog?.takeIf {
    it.gitBacked && it.styles.isNotEmpty() && (current == null || it.revision == current.revision)
  }?.let {
    PerfectIconRemote(it.revision, it.remoteCommittedAt, it.remoteSubject, it.updatedAt, it.styles)
  }
  return when {
    current == null -> complete ?: previous
    complete?.revision == current.revision && current.availableStyles.isEmpty() ->
      current.copy(availableStyles = complete.availableStyles)
    else -> current
  }
}

/** Parent/child resumes share one local reconciliation and can upgrade it to catalog discovery. */
internal class PerfectResourceResumeWork(
  private val scope: CoroutineScope,
  private val refreshLocal: suspend () -> Unit,
  private val bootstrap: suspend () -> Unit,
) {
  private var job: Job? = null
  private var catalogRequested = false

  fun resume(ensureCatalog: Boolean): Job {
    catalogRequested = catalogRequested || ensureCatalog
    job?.takeIf { it.isActive }?.let { return it }
    return scope.launch(start = CoroutineStart.LAZY) {
      refreshLocal()
      if (catalogRequested) {
        catalogRequested = false
        bootstrap()
      }
    }.also { job = it; it.start() }
  }
}
