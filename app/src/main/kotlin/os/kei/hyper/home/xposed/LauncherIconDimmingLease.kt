package os.kei.hyper.home.xposed

/**
 * Coordinates the dark-mode desktop icon dimming lease with the launcher's native worker.
 * Unchanged 15s keepalive renewals refresh the lease without scheduling redundant repaints.
 */
internal class LauncherIconDimmingLease {
  private data class State(val active: Boolean, val brightnessByte: Int)

  private val lease = LauncherPolicyLease<State>(
    isActiveValue = { it.active },
    notifyOnFirstAck = false,
    notifyExpiredInactive = true,
    isSameValue = { old, next ->
      old.active == next.active && (!next.active || old.brightnessByte == next.brightnessByte)
    },
  )

  fun acknowledgedActive(process: NativeMonetProcessIdentity?, user: Int, now: Long): Boolean? =
    lease.acknowledged(process, user, now)?.active

  fun acknowledgedBrightness(process: NativeMonetProcessIdentity?, user: Int, now: Long): Int? =
    lease.acknowledged(process, user, now)?.takeIf { it.active }?.brightnessByte

  fun synchronize(
    active: Boolean,
    brightnessByte: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    val effectiveByte = if (active) brightnessByte.coerceIn(128, 255) else 255
    return lease.synchronize(State(active, effectiveByte), user, now, isCurrent, exchange)
  }
}
