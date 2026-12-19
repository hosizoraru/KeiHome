package os.kei.hyper.home.xposed

/** Tracks per-process Pad Dock option ACKs; boot_active is reported independently via greeting capabilities. */
internal class PadDockLease {
  private val lease = LauncherPolicyLease<Int>(
    isActiveValue = { (it and 1) != 0 },
    notifyOnFirstAck = true,
    notifyExpiredInactive = false,
  )

  fun acknowledgedOptions(process: NativeMonetProcessIdentity?, user: Int, now: Long): Int? =
    lease.acknowledged(process, user, now)

  fun synchronize(
    options: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean = lease.synchronize(options, user, now, isCurrent, exchange)
}
