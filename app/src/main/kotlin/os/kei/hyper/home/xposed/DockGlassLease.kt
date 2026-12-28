package os.kei.hyper.home.xposed

/** Owned by the existing monitor; a save or a greeting is never a setting ACK. */
internal class DockGlassLease : PolicyLease {
  private data class State(val enabled: Boolean, val cornerQ8: Int, val options: Int)

  // The first off ACK must also reconcile a resident bridge left enabled by
  // an old API-102 owner. Unchanged renewals do not schedule another callback.
  override fun invalidate() = lease.invalidate()

  override fun isExpiredFor(process: NativeMonetProcessIdentity?, userId: Int?, nowElapsed: Long) =
    lease.isExpiredFor(process, userId, nowElapsed)

  private val lease = LauncherPolicyLease<State>(
    isActiveValue = { it.enabled },
    notifyOnFirstAck = true,
    notifyExpiredInactive = true,
    isSameValue = { old, next ->
      old.enabled == next.enabled && old.options == next.options && (!next.enabled || old.cornerQ8 == next.cornerQ8)
    },
  )

  fun hasAcknowledgement(user: Int, now: Long): Boolean = lease.hasAcknowledgement(user, now)

  fun acknowledgedEnabled(process: NativeMonetProcessIdentity?, user: Int, now: Long): Boolean? =
    lease.acknowledged(process, user, now)?.enabled

  fun acknowledgedOptions(process: NativeMonetProcessIdentity?, user: Int, now: Long): Int? =
    lease.acknowledged(process, user, now)?.options

  fun synchronize(
    enabled: Boolean,
    user: Int,
    now: () -> Long,
    isCurrent: () -> Boolean,
    cornerQ8: Int = 0,
    options: Int = 1,
    expires: () -> Boolean = { true },
    exchange: (onWriteAttempted: () -> Unit) -> NativeMonetProcessIdentity?,
  ): Boolean = lease.synchronize(State(enabled, cornerQ8, options), user, now, isCurrent, expires, exchange)
}
