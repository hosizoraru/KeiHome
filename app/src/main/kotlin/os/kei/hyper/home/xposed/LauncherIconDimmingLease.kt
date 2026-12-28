package os.kei.hyper.home.xposed

/**
 * Coordinates the dark-mode desktop icon dimming lease with the launcher's native worker.
 * Unchanged 15s keepalive renewals refresh the lease without scheduling redundant repaints.
 */
internal class LauncherIconDimmingLease : PolicyLease {
  private data class State(val active: Boolean, val brightnessByte: Int, val labels: Boolean)

  override fun invalidate() = lease.invalidate()

  override fun isExpiredFor(process: NativeMonetProcessIdentity?, userId: Int?, nowElapsed: Long) =
    lease.isExpiredFor(process, userId, nowElapsed)

  private val lease = LauncherPolicyLease<State>(
    isActiveValue = { it.active || it.labels },
    notifyOnFirstAck = false,
    notifyExpiredInactive = false,
    isSameValue = { old, next ->
      old.labels == next.labels && old.active == next.active && (!next.active || old.brightnessByte == next.brightnessByte)
    },
  )

  fun acknowledgedActive(process: NativeMonetProcessIdentity?, user: Int, now: Long): Boolean? =
    lease.acknowledged(process, user, now)?.active

  fun acknowledgedLabels(process: NativeMonetProcessIdentity?, user: Int, now: Long): Boolean? =
    lease.acknowledged(process, user, now)?.labels

  fun acknowledgedBrightness(process: NativeMonetProcessIdentity?, user: Int, now: Long): Int? =
    lease.acknowledged(process, user, now)?.takeIf { it.active }?.brightnessByte

  fun synchronize(
    active: Boolean,
    brightnessByte: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    labels: Boolean = false,
    expires: () -> Boolean = { true },
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    val effectiveByte = if (active) brightnessByte.coerceIn(128, 255) else 255
    return lease.synchronize(State(active, effectiveByte, labels), user, now, isCurrent, expires, exchange)
  }
}
