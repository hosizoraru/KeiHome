package os.kei.hyper.home.xposed

import os.kei.hyper.home.data.PadDockOptions

/** Tracks per-process Pad Dock option ACKs; boot_active is reported independently via greeting capabilities. */
internal class PadDockLease {
  private class EffectiveOptions(var value: Int)

  private val lease = LauncherPolicyLease<EffectiveOptions>(
    isActiveValue = {
      (it.value and 1) != 0 ||
        PadDockOptions.recentCount(it.value) != PadDockOptions.DEFAULT_RECENT_COUNT
    },
    isSameValue = { a, b -> a.value == b.value },
    notifyOnFirstAck = true,
    notifyExpiredInactive = false,
  )

  fun acknowledgedOptions(process: NativeMonetProcessIdentity?, user: Int, now: Long): Int? =
    lease.acknowledged(process, user, now)?.value

  fun synchronize(
    options: Int,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit, onEffectiveOptions: (Int) -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    val effective = EffectiveOptions(options)
    return lease.synchronize(effective, user, now, isCurrent) { attempted ->
      exchange(attempted) { effective.value = it }
    }
  }
}
