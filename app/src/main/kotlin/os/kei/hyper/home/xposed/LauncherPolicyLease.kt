package os.kei.hyper.home.xposed

/**
 * Shared lease state machine for authenticated launcher native policy channels.
 * Enforces user, process identity, expiry, and uncertain-write dirty recovery while allowing
 * each feature to specify its first-ACK and renewal reconciliation semantics.
 */
internal class LauncherPolicyLease<T>(
  private val expiryMs: Long = DEFAULT_EXPIRY_MS,
  private val isActiveValue: (T) -> Boolean,
  private val notifyOnFirstAck: Boolean,
  private val notifyExpiredInactive: Boolean = notifyOnFirstAck,
  private val isSameValue: (previous: T, next: T) -> Boolean = { a, b -> a == b },
) {
  private data class Ack<T>(
    val value: T,
    val userId: Int,
    val process: NativeMonetProcessIdentity,
    val atElapsed: Long,
  )

  private var previous: Ack<T>? = null
  private var dirty = false

  fun hasAcknowledgement(userId: Int, nowElapsed: Long): Boolean = previous?.let {
    !dirty && it.userId == userId && nowElapsed >= it.atElapsed && nowElapsed - it.atElapsed < expiryMs
  } == true

  fun acknowledged(
    process: NativeMonetProcessIdentity?,
    userId: Int?,
    nowElapsed: Long,
  ): T? = previous?.takeIf {
    !dirty && it.process == process && (userId == null || it.userId == userId) &&
      nowElapsed >= it.atElapsed && nowElapsed - it.atElapsed < expiryMs
  }?.value

  fun synchronize(
    value: T,
    userId: Int,
    nowElapsed: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    if (!isCurrent()) return false
    // Conservative lease age starts before I/O, not after a potentially delayed ACK.
    val started = nowElapsed()
    var writeAttempted = false
    var committed = false
    try {
      val process = exchange { writeAttempted = true } ?: return false
      if (!isCurrent()) return false
      val old = previous
      val freshSession = old == null || old.userId != userId || old.process != process
      val changed = dirty || if (freshSession) {
        notifyOnFirstAck || isActiveValue(value)
      } else {
        !isSameValue(old.value, value) ||
          ((notifyExpiredInactive || isActiveValue(value)) &&
            (started < old.atElapsed || started - old.atElapsed >= expiryMs))
      }
      previous = Ack(value, userId, process, started)
      dirty = false
      committed = true
      return changed
    } finally {
      // Native may commit before an ACK is lost or becomes stale, even if we return to the old value.
      if (writeAttempted && !committed) dirty = true
    }
  }

  companion object {
    const val DEFAULT_EXPIRY_MS = 45_000L
  }
}
