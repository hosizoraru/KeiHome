package os.kei.hyper.home.xposed

/**
 * Coordinates a boolean opt-in native launcher performance lease (such as MAML theme ZIP
 * directory sharing or deferred ZIP metadata cleanup) with the launcher's native worker.
 */
internal class LauncherPerformanceToggleLease {
  private val lease = LauncherPolicyLease<Boolean>(
    isActiveValue = { it },
    notifyOnFirstAck = false,
    notifyExpiredInactive = false,
  )

  fun acknowledgedEnabled(process: NativeMonetProcessIdentity?, user: Int, now: Long): Boolean? =
    lease.acknowledged(process, user, now)

  fun synchronize(
    enabled: Boolean,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean = lease.synchronize(enabled, user, now, isCurrent, exchange)
}
