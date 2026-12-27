package os.kei.hyper.home.xposed

import os.kei.hyper.home.data.PadDockChoice
import os.kei.hyper.home.data.PadDockOptions

internal data class PadDockWireState(val options: Int, val triggerZone: Int) {
  constructor(choice: PadDockChoice, tablet: Boolean) : this(
    if (tablet) PadDockOptions.forTablet(choice) else choice.options,
    PadDockOptions.effectiveTriggerZone(choice, tablet),
  )
}

/** Tracks per-process Pad Dock option ACKs; boot_active is reported independently via greeting capabilities. */
internal class PadDockLease {
  private class EffectiveOptions(var value: PadDockWireState)

  private val lease = LauncherPolicyLease<EffectiveOptions>(
    isActiveValue = {
      (it.value.options and 1) != 0 ||
        PadDockOptions.recentCount(it.value.options) != PadDockOptions.DEFAULT_RECENT_COUNT
    },
    isSameValue = { a, b -> a.value == b.value },
    notifyOnFirstAck = true,
    notifyExpiredInactive = false,
  )

  fun acknowledged(process: NativeMonetProcessIdentity?, user: Int, now: Long): PadDockWireState? =
    lease.acknowledged(process, user, now)?.value

  fun synchronize(
    state: PadDockWireState,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    exchange: (onWriteAttempted: () -> Unit, onEffectiveOptions: (PadDockWireState) -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean {
    val effective = EffectiveOptions(state)
    return lease.synchronize(effective, user, now, isCurrent) { attempted ->
      exchange(attempted) { effective.value = it }
    }
  }
}
