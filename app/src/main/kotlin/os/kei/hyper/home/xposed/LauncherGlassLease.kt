package os.kei.hyper.home.xposed

/** Independent wallpaper-material lease; only a current ACK acknowledges the saved choice. */
internal class LauncherGlassLease : PolicyLease {
  override fun invalidate() = lease.invalidate()

  override fun isExpiredFor(process: NativeMonetProcessIdentity?, userId: Int?, nowElapsed: Long) =
    lease.isExpiredFor(process, userId, nowElapsed)

  // Reconcile a resident override on the first SYSTEM ACK too; normal renewals stay quiet.
  private val lease = LauncherPolicyLease<Int>(
    isActiveValue = { it != 0 },
    notifyOnFirstAck = true,
    notifyExpiredInactive = true,
  )

  fun acknowledgedStyle(process: NativeMonetProcessIdentity?, user: Int, now: Long): Int? =
    lease.acknowledged(process, user, now)

  fun synchronize(
    style: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    expires: () -> Boolean = { true },
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    if (!NativeMonetProtocol.validGlassPolicy(style) || user < 0) return false
    return lease.synchronize(style, user, now, isCurrent, expires, exchange)
  }
}
