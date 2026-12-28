package os.kei.hyper.home.xposed

/** Only an authenticated, current native ACK can advance this lease. */
internal class LauncherLabelLease : PolicyLease {
  override fun invalidate() = lease.invalidate()

  override fun isExpiredFor(process: NativeMonetProcessIdentity?, userId: Int?, nowElapsed: Long) =
    lease.isExpiredFor(process, userId, nowElapsed)

  private val lease = LauncherPolicyLease<Int>(
    isActiveValue = { it != 0 },
    notifyOnFirstAck = false,
  )

  fun acknowledgedMode(process: NativeMonetProcessIdentity?, now: Long, user: Int? = null): Int? =
    lease.acknowledged(process, user, now)?.and(3)

  fun acknowledgedOptions(process: NativeMonetProcessIdentity?, now: Long, user: Int): Int? =
    lease.acknowledged(process, user, now)?.ushr(2)

  fun synchronize(
    mode: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    expires: () -> Boolean = { true },
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    if (mode and 3 == 3 || !os.kei.hyper.home.status.LauncherRuntimeCapabilities.validAppearance(mode ushr 2)) return false
    return lease.synchronize(mode, user, now, isCurrent, expires, exchange)
  }
}
