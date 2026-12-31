package os.kei.hyper.home.xposed

import os.kei.hyper.home.status.RuntimeStatusRequest

internal data class ThemeLookupKey(val userId: Int, val stamp: ActiveIconTheme.SourceStamp, val generation: Long)

/** One export, with a replaceable subscriber. Only ImportWatch delivers receipts. */
internal class StatusEnrichment(
  val key: ThemeLookupKey,
  request: RuntimeStatusRequest,
  val run: (StatusEnrichment) -> Unit,
) {
  @Volatile var request = request
    private set
  @Volatile var cancelled = false
    private set
  private var finished = false

  @Synchronized fun rebind(next: RuntimeStatusRequest): Boolean {
    if (cancelled || finished) return false
    request = next
    return true
  }

  @Synchronized fun cancel() { cancelled = true }

  // The export deadline reserves time for the terminal receipt, including a failed export.
  fun deliverPreview(previewKey: String?, metadata: (RuntimeStatusRequest) -> Unit, current: () -> Boolean,
    send: (RuntimeStatusRequest, String?) -> Unit) {
    deliver(final = true) {
      metadata(it)
      if (!cancelled && current()) send(it, previewKey)
    }
  }

  // A replacement during preview needs metadata before it can accept the preview.
  // Never hold the subscriber lock across a provider call.
  fun deliver(final: Boolean, send: (RuntimeStatusRequest) -> Unit) {
    while (!cancelled) {
      val recipient = request
      send(recipient)
      synchronized(this) {
        if (recipient == request) {
          finished = final
          return
        }
      }
    }
  }
}
