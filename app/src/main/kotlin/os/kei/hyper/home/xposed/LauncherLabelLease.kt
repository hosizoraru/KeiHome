package os.kei.hyper.home.xposed

/** Only an authenticated, current native ACK can advance this lease. */
internal class LauncherLabelLease {
  private val lease = LauncherPolicyLease<Int>(
    isActiveValue = { it != 0 },
    notifyOnFirstAck = false,
  )

  fun acknowledgedMode(process: NativeMonetProcessIdentity?, now: Long, user: Int? = null): Int? =
    lease.acknowledged(process, user, now)

  fun synchronize(
    mode: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    if (mode !in 0..2) return false
    return lease.synchronize(mode, user, now, isCurrent, exchange)
  }
}
