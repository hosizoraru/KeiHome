package os.kei.hyper.home.xposed

import os.kei.hyper.home.status.NativeUnavailableReason

import android.content.Context
import android.net.LocalSocket
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.data.SUPPORTED_LAUNCHER_PACKAGES
import os.kei.hyper.home.data.SupportedLaunchers

internal data class ChannelState(
  val target: NativeMonetLauncherIdentity,
  val process: NativeMonetProcessIdentity,
  val profileVersion: Int,
  val resyncEpoch: Long,
)

internal class GreetingObservation {
  private var process: NativeMonetProcessIdentity? = null
  private var reason: NativeUnavailableReason? = null
  private var at = 0L

  fun record(owner: NativeMonetProcessIdentity?, failure: NativeUnavailableReason?, now: Long) {
    process = owner
    reason = failure
    at = now
  }

  fun recent(owner: NativeMonetProcessIdentity?, now: Long) =
    reason.takeIf { owner == process && now - at in 0..60_000_000_000L }
}

/**
 * system_server owns both socketpair endpoints until an authenticated Binder reply transfers one.
 * No bind/connect, service registration, JNI library or SELinux mutation is involved. This object
 * belongs to one Java module generation; retirement closes pending AND borrowed descriptors.
 */
internal object NativeMonetSocketBroker {
  const val TRANSACTION = 0x4b484d
  const val TRANSACTION_PAD_DOCK_BOOTSTRAP = 0x4b484e
  const val TRANSACTION_SEARCH_CAPSULE = 0x4b484f
  const val DESCRIPTOR = "android.content.pm.IPackageManager"
  const val HOOK_ID = "keihome_monet_package_fd"
  private const val MAGIC = 0x334d484b
  private const val VERSION = 1
  private const val PENDING_TTL_MS = 5_000L
  private const val MAX_OWNED_CHANNELS = 4
  private const val STATUS_REJECTED = 1
  private const val STATUS_BUSY = 2
  private const val STATUS_INACTIVE = 3
  @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN")
  private val lock = java.lang.Object()
  private val observation = GreetingObservation()
  private var rejectedAt: Long? = null

  fun greeting(lease: Lease, reason: NativeUnavailableReason?) = synchronized(lock) {
    if (accepting && lease.generation == generation && lease.process == latestChannel?.process) {
      observation.record(lease.process, reason, System.nanoTime())
      rejectedAt = null
    }
  }

  fun statusReason(): NativeUnavailableReason = synchronized(lock) {
    if (!accepting) return NativeUnavailableReason.BROKER_INACTIVE
    val now = System.nanoTime()
    observation.recent(latestChannel?.process, now)
      ?: if (rejectedAt?.let { now - it in 0..60_000_000_000L } == true)
        NativeUnavailableReason.BROKER_CALLER_REJECTED else NativeUnavailableReason.NO_CHANNEL_YET
  }

  private var accepting = false
  private var context: Context? = null
  private var generation = 0L
  private var allocating: Any? = null
  private var current: Lease? = null
  private var latestChannel: ChannelState? = null
  private var resyncEpoch = 0L
  private var worker: NativeMonetBrokerWorker? = null
  private val owned = mutableSetOf<Lease>()
  private var lastOutcome = BrokerOutcome(null, 0L)

  @Volatile var lastFailure: String? = null
    private set

  fun resolveTransaction(loader: ClassLoader): Method {
    val stub = Class.forName("android.content.pm.IPackageManager\$Stub", false, loader)
    check(stub.declaredFields.none {
      val value = if (it.name.startsWith("TRANSACTION_") && it.type == Int::class.javaPrimitiveType &&
        Modifier.isStatic(it.modifiers)) it.apply { isAccessible = true }.getInt(null) else null
      value == TRANSACTION || value == TRANSACTION_PAD_DOCK_BOOTSTRAP || value == TRANSACTION_SEARCH_CAPSULE
    }) { "Monet transaction collides with a generated PackageManager transaction" }
    return stub.getDeclaredMethod(
      "onTransact", Int::class.javaPrimitiveType, Parcel::class.java,
      Parcel::class.java, Int::class.javaPrimitiveType,
    ).apply {
      check(returnType == Boolean::class.javaPrimitiveType)
      isAccessible = true
    }
  }

  fun latestProcess(): NativeMonetProcessIdentity? = latestChannelState()?.process

  fun latestChannelState(): ChannelState? = synchronized(lock) { latestChannel }

  fun hasPendingChannel(process: NativeMonetProcessIdentity? = null): Boolean = synchronized(lock) {
    current?.let { !it.closed && !it.borrowed && (process == null || it.process == process) } == true
  }

  fun isAccepting(): Boolean = synchronized(lock) { accepting }

  fun recentFailure(
    nowNanos: Long = System.nanoTime(),
    windowNanos: Long = TimeUnit.SECONDS.toNanos(10),
  ): String? = synchronized(lock) {
    if (!accepting) "broker inactive" else lastOutcome.recentFailure(nowNanos, windowNanos)
  }

  internal data class BrokerOutcome(val reason: String?, val elapsedNanos: Long) {
    fun recentFailure(nowNanos: Long, windowNanos: Long): String? =
      reason?.takeIf { nowNanos - elapsedNanos in 0L..windowNanos }
  }

  fun start(owner: Context): Boolean = synchronized(lock) {
    if (accepting) return true
    if (allocating != null || owned.isNotEmpty() || worker?.isStopped() == false) return false
    // Construction starts no thread and performs no socket/identity work under the lifecycle lock.
    worker = NativeMonetBrokerWorker()
    generation += 1
    latestChannel = null
    observation.record(null, null, 0)
    rejectedAt = null
    lastFailure = null
    lastOutcome = BrokerOutcome(null, 0L)
    context = owner
    accepting = true
    lock.notifyAll()
    true
  }

  /** Invoked only for TRANSACTION on the generated package Stub, never for normal PM calls. */
  fun onTransact(data: Parcel, reply: Parcel?, flags: Int, onLauncherReady: (Boolean) -> Unit): Boolean {
    if (!NativeMonetBrokerRequest.isSynchronous(reply != null, flags)) {
      lastFailure = "broker: a synchronous transaction is required"
      return true
    }
    requireNotNull(reply)
    try {
      val callerUid = Binder.getCallingUid()
      val callerPid = Binder.getCallingPid()
      data.enforceInterface(DESCRIPTOR)
      val hasDescriptors = data.hasFileDescriptors()
      require(data.dataAvail() == 4 * Int.SIZE_BYTES) {
        "invalid broker request length or descriptors"
      }
      val requestedProfile = requireNotNull(NativeMonetBrokerRequest.channelProfile(
        IntArray(4) { data.readInt() }, callerUid, callerPid, Process.myPid(), hasDescriptors,
      )) { "invalid broker request identity" }
      data.enforceNoDataAvail()
      val owner = synchronized(lock) {
        context?.takeIf { accepting }?.let { Owner(it, generation, checkNotNull(worker)) }
          ?: run {
            lastOutcome = BrokerOutcome("broker inactive", System.nanoTime())
            null
          }
      }
      if (owner == null) return replyStatus(reply, STATUS_INACTIVE)
      // Capture the kernel caller BEFORE clearing identity for PackageManager/current-user reads.
      val token = Binder.clearCallingIdentity()
      try {
        val target = resolveCaller(owner.context, callerUid) {
          synchronized(lock) { if (matchesOwner(owner)) rejectedAt = System.nanoTime() }
        }
          ?: return replyStatus(reply, STATUS_REJECTED)
        // Request admission already checked the captured caller PID against the broker PID.
        require(callerUid == target.uid) {
          "caller is not the foreground launcher"
        }
        val process = NativeMonetProcessIdentity.read(callerPid, callerUid, target.packageName)
        if (NativeMonetLauncherIdentity.resolveOrNull(owner.context, target.uid) != target) {
          synchronized(lock) {
            lastOutcome = BrokerOutcome("foreground user changed", System.nanoTime())
          }
          return replyStatus(reply, STATUS_BUSY)
        }
        val previous = synchronized(lock) { current }
        // poll(2), like all descriptor/identity operations, is outside both broker/lifecycle locks.
        // An idle parked persistent lease whose peer already closed (e.g. after deep sleep) is dead
        // and must be replaced immediately instead of returning STATUS_BUSY and triggering backoff.
        val previousDead = previous?.let { (!it.borrowed || it.isIdle()) && it.peerClosed() } ?: false
        val sameUserOtherLauncher = previous != null && !previous.closed && !previousDead &&
          previous.target.userId == target.userId && previous.target.packageName != target.packageName
        val allowCrossPackagePreempt = !sameUserOtherLauncher ||
          NativeMonetLauncherIdentity.isDefaultHome(owner.context, target)
        val ticket = Any()
        val admission = synchronized(lock) {
          when {
            !matchesOwner(owner) -> {
              lastOutcome = BrokerOutcome("broker inactive", System.nanoTime())
              STATUS_INACTIVE
            }
            allocating != null || owned.size >= MAX_OWNED_CHANNELS || current !== previous -> {
              lastOutcome = BrokerOutcome("broker busy", System.nanoTime())
              STATUS_BUSY
            }
            !allowCrossPackagePreempt -> STATUS_REJECTED
            previous != null && previous.target == target && previous.process == process &&
              !previous.closed && !previousDead && (previous.borrowed || System.nanoTime() < previous.expiresAt) -> {
              lastOutcome = BrokerOutcome("broker busy", System.nanoTime())
              STATUS_BUSY
            }
            else -> { allocating = ticket; current = null; 0 }
          }
        }
        if (admission != 0) return replyStatus(reply, admission)
        try {
          previous?.close()
          return allocate(owner, ticket, target, process, requestedProfile, reply, onLauncherReady)
        } finally {
          val retiring = synchronized(lock) {
            if (allocating === ticket) allocating = null
            lock.notifyAll()
            shutdownWhenDrained()
          }
          retiring?.shutdown()
        }
      } catch (transient: IOException) {
        synchronized(lock) {
          val reason = nativeMonetFailure("broker transient", transient)
          lastFailure = reason
          lastOutcome = BrokerOutcome(reason, System.nanoTime())
        }
        return replyStatus(reply, STATUS_BUSY)
      } finally {
        Binder.restoreCallingIdentity(token)
      }
    } catch (failure: Exception) {
      synchronized(lock) {
        val reason = nativeMonetFailure("broker request", failure)
        lastFailure = reason
        lastOutcome = BrokerOutcome(reason, System.nanoTime())
      }
      return replyStatus(reply, STATUS_REJECTED)
    }
  }

  /** Synchronous pre-Dart bootstrap read for Pad Dock; allocates no sockets or broker leases. */
  fun onPadDockBootstrapTransact(
    data: Parcel,
    reply: Parcel?,
    flags: Int,
    readOptions: () -> PadDockWireState?,
  ): Boolean {
    if (!NativeMonetBrokerRequest.isSynchronous(reply != null, flags)) return true
    requireNotNull(reply)
    try {
      val callerUid = Binder.getCallingUid()
      val callerPid = Binder.getCallingPid()
      data.enforceInterface(DESCRIPTOR)
      val hasDescriptors = data.hasFileDescriptors()
      require(data.dataAvail() == 4 * Int.SIZE_BYTES) {
        "invalid bootstrap request length or descriptors"
      }
      val requestKind = NativeMonetBrokerRequest.bootstrapKind(
        IntArray(4) { data.readInt() }, callerUid, callerPid, Process.myPid(), hasDescriptors,
      ) ?: throw IllegalArgumentException("invalid bootstrap request identity")
      data.enforceNoDataAvail()
      val ownerContext = synchronized(lock) { context?.takeIf { accepting } }
        ?: return replyStatus(reply, STATUS_INACTIVE)
      val token = Binder.clearCallingIdentity()
      try {
        val target = resolveCaller(ownerContext, callerUid)
          ?: return replyStatus(reply, STATUS_REJECTED)
        require(callerUid == target.uid) { "bootstrap caller is not the foreground launcher" }
        NativeMonetProcessIdentity.read(callerPid, callerUid, target.packageName)
        if (NativeMonetLauncherIdentity.resolveOrNull(ownerContext, target.uid) != target) {
          return replyStatus(reply, STATUS_BUSY)
        }
        val (options, triggerZone) = readOptions() ?: return replyStatus(reply, STATUS_BUSY)
        require(os.kei.hyper.home.data.PadDockOptions.isValid(options)) { "invalid Pad Dock bootstrap options" }
        require(os.kei.hyper.home.data.PadDockOptions.isValidTriggerZone(triggerZone))
        val responseOptions = when (requestKind) {
          NativeMonetBrokerRequest.BOOTSTRAP_LEGACY_KIND ->
            os.kei.hyper.home.data.PadDockOptions.clampLegacy12Bit(options)
          NativeMonetBrokerRequest.BOOTSTRAP_EXTENDED_KIND ->
            os.kei.hyper.home.data.PadDockOptions.stripEmptyFallback(options)
          else -> options
        }
        replyStatus(reply, 0)
        reply.writeInt(responseOptions)
        if (requestKind == NativeMonetBrokerRequest.BOOTSTRAP_V4_KIND) reply.writeInt(triggerZone)
        return true
      } catch (transient: IOException) {
        synchronized(lock) {
          lastFailure = nativeMonetFailure("bootstrap transient", transient)
        }
        return replyStatus(reply, STATUS_BUSY)
      } finally {
        Binder.restoreCallingIdentity(token)
      }
    } catch (failure: Exception) {
      synchronized(lock) {
        lastFailure = nativeMonetFailure("bootstrap request", failure)
      }
      return replyStatus(reply, STATUS_REJECTED)
    }
  }

  /** Authenticated Search Capsule launch trigger from the launcher; dispatches off-Binder. */
  fun onSearchCapsuleTransact(
    data: Parcel,
    reply: Parcel?,
    flags: Int,
    onLaunch: (Context, Int) -> Unit,
  ): Boolean {
    if (!NativeMonetBrokerRequest.isSynchronous(reply != null, flags)) return true
    requireNotNull(reply)
    try {
      val callerUid = Binder.getCallingUid()
      val callerPid = Binder.getCallingPid()
      data.enforceInterface(DESCRIPTOR)
      val hasDescriptors = data.hasFileDescriptors()
      require(data.dataAvail() == 4 * Int.SIZE_BYTES) {
        "invalid search capsule request length or descriptors"
      }
      require(NativeMonetBrokerRequest.matchesSearchCapsule(
        IntArray(4) { data.readInt() }, callerUid, callerPid, Process.myPid(), hasDescriptors,
      )) { "invalid search capsule request identity" }
      data.enforceNoDataAvail()
      val owner = synchronized(lock) {
        context?.takeIf { accepting }?.let { Owner(it, generation, checkNotNull(worker)) }
      } ?: return replyStatus(reply, STATUS_INACTIVE)
      val token = Binder.clearCallingIdentity()
      try {
        val target = resolveCaller(owner.context, callerUid)
          ?: return replyStatus(reply, STATUS_REJECTED)
        require(callerUid == target.uid) { "search capsule caller is not the foreground launcher" }
        NativeMonetProcessIdentity.read(callerPid, callerUid, target.packageName)
        if (NativeMonetLauncherIdentity.resolveOrNull(owner.context, target.uid) != target) {
          return replyStatus(reply, STATUS_BUSY)
        }
        owner.worker.execute {
          try {
            onLaunch(owner.context, target.userId)
          } catch (_: Throwable) {
            // Launch errors are logged by the callback; keep the broker worker alive.
          }
        }
        return replyStatus(reply, 0)
      } catch (_: IOException) {
        return replyStatus(reply, STATUS_BUSY)
      } finally {
        Binder.restoreCallingIdentity(token)
      }
    } catch (failure: Exception) {
      synchronized(lock) {
        lastFailure = nativeMonetFailure("search capsule request", failure)
      }
      return replyStatus(reply, STATUS_REJECTED)
    }
  }

  // Single-snapshot caller authentication: avoids TOCTOU and prevents dormant sibling or
  // background-user polling from poisoning the active channel's diagnostics.
  private fun resolveCaller(context: Context, callerUid: Int, onRejected: () -> Unit = {}): NativeMonetLauncherIdentity? =
    when (val auth = NativeMonetLauncherIdentity.authenticateCaller(context, callerUid)) {
      is NativeMonetLauncherIdentity.CallerAuth.Authorized -> auth.target
      NativeMonetLauncherIdentity.CallerAuth.SilentReject -> null
      is NativeMonetLauncherIdentity.CallerAuth.Transient -> throw IOException(auth.reason)
      is NativeMonetLauncherIdentity.CallerAuth.Unauthorized -> {
        onRejected()
        throw IllegalArgumentException(auth.reason)
      }
    }

  private data class Owner(val context: Context, val generation: Long, val worker: NativeMonetBrokerWorker)

  // These two predicates only inspect state and are called with lock held.
  private fun matchesOwner(owner: Owner) = accepting && generation == owner.generation &&
    context === owner.context && worker === owner.worker

  private fun shutdownWhenDrained(): NativeMonetBrokerWorker? =
    worker.takeIf { !accepting && allocating == null && owned.isEmpty() }

  private fun allocate(
    owner: Owner, ticket: Any, target: NativeMonetLauncherIdentity,
    process: NativeMonetProcessIdentity, requestedProfile: Int, reply: Parcel, onLauncherReady: (Boolean) -> Unit,
  ): Boolean {
    // Authentication and a bounded reservation precede allocation. A stop can invalidate that
    // reservation while this slow work runs; publication checks the generation again below.
    val pair = ParcelFileDescriptor.createSocketPair()
    var lease: Lease? = null
    var published = false
    try {
      // The allocation ticket serializes publishers. Commit the epoch only after reauthentication.
      val profileVersion = if (requestedProfile == NativeMonetBrokerRequest.CHANNEL_PROFILE_V1) 1 else 2
      val needsResync: Boolean
      val epoch = synchronized(lock) {
        needsResync = latestChannel?.process != process ||
          requestedProfile == NativeMonetBrokerRequest.CHANNEL_PROFILE_V2_NEEDS_RESYNC
        if (needsResync) resyncEpoch + 1 else resyncEpoch
      }
      val candidate = Lease(target, process, profileVersion, epoch, pair[0], owner.worker, owner.generation)
      lease = candidate
      synchronized(lock) { owned.add(candidate) }
      // Reauthenticate after allocation. Neither the PID nor the foreground user is pinned
      // across that work, so the earlier /proc and package ownership samples cannot be reused.
      if (NativeMonetProcessIdentity.read(process.pid, target.uid, target.packageName) != process ||
        NativeMonetLauncherIdentity.resolveOrNull(owner.context, target.uid) != target
      ) {
        synchronized(lock) {
          lastOutcome = BrokerOutcome("launcher changed during broker allocation", System.nanoTime())
        }
        return replyStatus(reply, STATUS_BUSY)
      }
      candidate.installExpiry(owner.worker.schedule(PENDING_TTL_MS) {
        val expired = synchronized(lock) {
          if (current === candidate && !candidate.borrowed) {
            current = null
            lock.notifyAll()
            true
          } else false
        }
        if (expired) candidate.close()
      })
      val stillValid = synchronized(lock) {
        val valid = matchesOwner(owner) && allocating === ticket && !candidate.closed &&
          System.nanoTime() < candidate.expiresAt
        if (!valid) lastOutcome = BrokerOutcome("broker inactive", System.nanoTime())
        valid
      }
      if (!stillValid) return replyStatus(reply, STATUS_INACTIVE)
      replyStatus(reply, 0)
      // NDK reads optional<ParcelFileDescriptor>, including both presence and PFD comm markers.
      reply.writeTypedObject(pair[1], 0)
      published = synchronized(lock) {
        if (matchesOwner(owner) && allocating === ticket && !candidate.closed &&
          System.nanoTime() < candidate.expiresAt
        ) {
          current = candidate
          resyncEpoch = epoch
          if (latestChannel?.process != process) observation.record(null, null, 0)
          rejectedAt = null
          latestChannel = ChannelState(target, process, profileVersion, epoch)
          lastFailure = null
          lastOutcome = BrokerOutcome(null, System.nanoTime())
          lock.notifyAll()
          true
        } else {
          lastOutcome = BrokerOutcome("broker inactive", System.nanoTime())
          false
        }
      }
      if (!published) return replyStatus(reply, STATUS_INACTIVE)
      if (needsResync || profileVersion == 2) onLauncherReady(needsResync)
      return true
    } finally {
      try {
        // Parcel owns its duplicate. No close or Parcel serialization runs under the broker lock.
        pair[1].close()
      } finally {
        if (lease == null) pair[0].close() else if (!published) lease.close()
      }
    }
  }

  fun replyInactive(reply: Parcel?, flags: Int): Boolean {
    if (flags and IBinder.FLAG_ONEWAY == 0 && reply != null) replyStatus(reply, STATUS_INACTIVE)
    return true
  }

  private fun replyStatus(reply: Parcel, status: Int): Boolean {
    reply.setDataSize(0)
    reply.setDataPosition(0)
    reply.writeInt(0) // Exact exception/status header; no StrictMode/AppOps reply header.
    reply.writeInt(MAGIC)
    reply.writeInt(VERSION)
    reply.writeInt(status)
    return true
  }

  fun take(userId: Int, deadlineNanos: Long, immediate: Boolean = false): Lease {
    while (true) {
      var expired: Lease? = null
      val taken = synchronized(lock) {
        check(accepting) { "native broker inactive" }
        val remaining = deadlineNanos - System.nanoTime()
        if (remaining <= 0) throw SocketTimeoutException("waiting for native Binder endpoint")
        val lease = current
        if (lease != null && !lease.borrowed) {
          // An old user cannot evict a successor endpoint, even when its old request arrives late.
          if (lease.target.userId != userId) throw IOException("broker endpoint belongs to another launcher user")
          if (lease.closed || System.nanoTime() >= lease.expiresAt) {
            current = null
            expired = lease
            null
          } else {
            lease.borrowed = true
            lease
          }
        } else {
          if (immediate) throw SocketTimeoutException("no pending native channel")
          TimeUnit.NANOSECONDS.timedWait(lock, remaining)
          null
        }
      }
      expired?.close()
      if (taken != null) {
        taken.cancelExpiry()
        // A closed peer is handled by the ordinary bounded greeting read. Do not poll under lock.
        return taken
      }
    }
  }

  fun release(lease: Lease) {
    synchronized(lock) {
      if (current === lease) current = null
      lock.notifyAll()
    }
    lease.close()
  }

  /** Clears stale native channel state and invalidates any in-flight allocation across a live engine switch. */
  fun invalidateChannelForLauncherChange() {
    val stale = synchronized(lock) {
      val previous = current
      allocating = null
      current = null
      latestChannel = null
      observation.record(null, null, 0)
      rejectedAt = null
      lock.notifyAll()
      previous
    }
    stale?.close()
  }

  fun stop() {
    val closing = synchronized(lock) {
      accepting = false
      context = null
      current = null
      latestChannel = null
      observation.record(null, null, 0)
      rejectedAt = null
      lock.notifyAll()
      owned.toList()
    }
    // stop is called under the runtime lifecycle lock. Only queue closes here, never do FD I/O.
    closing.forEach { it.close() }
    synchronized(lock) { shutdownWhenDrained() }?.shutdown()
  }

  fun awaitStopped(deadlineNanos: Long): Boolean {
    val retiring = synchronized(lock) { if (accepting) return false; worker }
    try {
      synchronized(lock) {
        while (!accepting && worker === retiring && (allocating != null || owned.isNotEmpty())) {
          val remaining = deadlineNanos - System.nanoTime()
          if (remaining <= 0) return false
          TimeUnit.NANOSECONDS.timedWait(lock, remaining)
        }
        if (accepting || worker !== retiring) return false
      }
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      return false
    }
    if (retiring?.awaitStopped(deadlineNanos) == false) return false
    return synchronized(lock) {
      !accepting && allocating == null && current == null && owned.isEmpty() && worker === retiring
    }
  }

  private fun cleaned(lease: Lease) {
    val retiring = synchronized(lock) {
      owned.remove(lease)
      lock.notifyAll()
      shutdownWhenDrained()
    }
    retiring?.shutdown()
  }

  class Lease internal constructor(
    val target: NativeMonetLauncherIdentity,
    val process: NativeMonetProcessIdentity,
    val profileVersion: Int,
    val resyncEpoch: Long,
    private val descriptor: ParcelFileDescriptor,
    private val cleanup: NativeMonetBrokerWorker,
    val generation: Long,
  ) : Closeable {
    private val fdLock = Any()
    private var activeIo = 0
    private var fdClosed = false
    private val closing = AtomicBoolean()
    val closed: Boolean get() = closing.get()
    @Volatile internal var borrowed = false // Written under broker lock; peer probe reads outside it.
    @Volatile private var expiry: ScheduledFuture<*>? = null
    internal val expiresAt = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(PENDING_TTL_MS)
    // The hidden platform constructor borrows this FD; LocalSocket.close alone does not own it.
    val socket: LocalSocket = NativeMonetPlatformMembers.socketConstructor
      .newInstance(descriptor.fileDescriptor)

    internal fun installExpiry(value: ScheduledFuture<*>) {
      expiry = value
      if (closed) value.cancel(false)
    }

    internal fun cancelExpiry() { expiry?.cancel(false) }

    internal fun isIdle(): Boolean = synchronized(fdLock) { activeIo == 0 && !closing.get() && !fdClosed }

    internal fun beginIo(): Boolean = synchronized(fdLock) {
      if (closing.get() || fdClosed) false
      else {
        activeIo++
        true
      }
    }

    internal fun endIo() {
      val closeNow = synchronized(fdLock) {
        activeIo = (activeIo - 1).coerceAtLeast(0)
        closing.get() && activeIo == 0 && !fdClosed
      }
      if (closeNow) scheduleDescriptorClose()
    }

    fun isCurrent(context: Context): Boolean = !closed &&
      NativeMonetLauncherIdentity.resolve(context) == target &&
      NativeMonetProcessIdentity.read(process.pid, target.uid, target.packageName) == process

    internal fun peerClosed(): Boolean {
      if (!beginIo()) return true
      return try {
        val poll = StructPollfd().apply {
          fd = descriptor.fileDescriptor
          events = OsConstants.POLLIN.toShort()
        }
        Os.poll(arrayOf(poll), 0)
        poll.revents.toInt() and (OsConstants.POLLHUP or OsConstants.POLLERR or OsConstants.POLLNVAL) != 0
      } catch (_: Exception) {
        true
      } finally {
        endIo()
      }
    }

    override fun close() {
      if (!closing.compareAndSet(false, true)) return
      cancelExpiry()
      // Wake any blocked read/write immediately without closing the FD out from under an active syscall.
      val closeNow = synchronized(fdLock) {
        if (!fdClosed) {
          try { Os.shutdown(descriptor.fileDescriptor, OsConstants.SHUT_RDWR) } catch (_: Exception) { }
        }
        activeIo == 0 && !fdClosed
      }
      if (closeNow) scheduleDescriptorClose()
    }

    private fun scheduleDescriptorClose() {
      val shouldClose = synchronized(fdLock) {
        if (fdClosed || activeIo != 0) false
        else {
          fdClosed = true
          true
        }
      }
      if (!shouldClose) return
      cleanup.execute {
        try {
          try { Os.shutdown(descriptor.fileDescriptor, OsConstants.SHUT_RDWR) } catch (_: Exception) { }
          // LocalSocket(FileDescriptor) borrows the FD. Its synchronized close is a no-op for
          // ownership and can contend with I/O; close only the actual PFD owner after all I/O exits.
          descriptor.close()
        } catch (failure: Exception) {
          lastFailure = nativeMonetFailure("broker FD cleanup", failure)
        } finally {
          cleaned(this)
        }
      }
    }
  }
}

/** Android-free owner of expiry and FD cleanup work, including actual thread retirement. */
internal class NativeMonetBrokerWorker {
  private val threads = ConcurrentHashMap.newKeySet<Thread>()
  private val executor = ScheduledThreadPoolExecutor(1) {
    Thread(it, "KeiHomeMonetBroker").apply {
      isDaemon = true
      contextClassLoader = ClassLoader.getSystemClassLoader()
      threads.add(this)
    }
  }.apply {
    removeOnCancelPolicy = true
    setExecuteExistingDelayedTasksAfterShutdownPolicy(false)
  }

  fun schedule(delayMs: Long, action: () -> Unit): ScheduledFuture<*> =
    executor.schedule(action, delayMs, TimeUnit.MILLISECONDS)

  fun execute(action: () -> Unit) = executor.execute(action)
  fun shutdown() = executor.shutdown() // Never shutdownNow: queued FD cleanup must run.
  fun isStopped(): Boolean = executor.isTerminated && threads.none { it.isAlive }

  fun awaitStopped(deadlineNanos: Long): Boolean {
    if (Thread.currentThread() in threads) return false
    try {
      executor.awaitTermination((deadlineNanos - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
      for (thread in threads) {
        val remaining = deadlineNanos - System.nanoTime()
        if (thread.isAlive && remaining > 0) TimeUnit.NANOSECONDS.timedJoin(thread, remaining)
      }
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      return false
    }
    return isStopped()
  }
}

/** Exact request admission; called before resolving a launcher or allocating any endpoint. */
internal object NativeMonetBrokerRequest {
  fun isSynchronous(hasReply: Boolean, flags: Int): Boolean = hasReply && flags and IBinder.FLAG_ONEWAY == 0

  const val CHANNEL_PROFILE_V1 = 1
  const val CHANNEL_PROFILE_V2_CLEAN = 7
  const val CHANNEL_PROFILE_V2_NEEDS_RESYNC = 8

  fun matches(
    words: IntArray, callerUid: Int, callerPid: Int, serverPid: Int,
    hasFileDescriptors: Boolean = false,
  ): Boolean = channelProfile(words, callerUid, callerPid, serverPid, hasFileDescriptors) != null

  fun channelProfile(
    words: IntArray, callerUid: Int, callerPid: Int, serverPid: Int,
    hasFileDescriptors: Boolean = false,
  ): Int? = if (!hasFileDescriptors &&
    words.size == 4 && words[0] == 0x334d484b && words[1] == 1 && words[2] == callerUid &&
    callerUid >= 0 && callerPid > 0 && callerPid != serverPid
  ) when (words[3]) {
    CHANNEL_PROFILE_V1, CHANNEL_PROFILE_V2_CLEAN, CHANNEL_PROFILE_V2_NEEDS_RESYNC -> words[3]
    else -> null
  } else null

  const val BOOTSTRAP_LEGACY_KIND = 2
  const val BOOTSTRAP_EXTENDED_KIND = 4
  const val BOOTSTRAP_V3_KIND = 5
  const val BOOTSTRAP_V4_KIND = 6

  fun bootstrapKind(
    words: IntArray, callerUid: Int, callerPid: Int, serverPid: Int,
    hasFileDescriptors: Boolean = false,
  ): Int? = if (!hasFileDescriptors &&
    words.size == 4 && words[0] == 0x334d484b && words[1] == 1 && words[2] == callerUid &&
      (words[3] == BOOTSTRAP_LEGACY_KIND || words[3] == BOOTSTRAP_EXTENDED_KIND ||
        words[3] == BOOTSTRAP_V3_KIND || words[3] == BOOTSTRAP_V4_KIND) &&
      callerUid >= 0 && callerPid > 0 && callerPid != serverPid
  ) words[3] else null

  fun matchesBootstrap(
    words: IntArray, callerUid: Int, callerPid: Int, serverPid: Int,
    hasFileDescriptors: Boolean = false,
  ): Boolean = bootstrapKind(words, callerUid, callerPid, serverPid, hasFileDescriptors) != null

  fun matchesSearchCapsule(
    words: IntArray, callerUid: Int, callerPid: Int, serverPid: Int,
    hasFileDescriptors: Boolean = false,
  ): Boolean = !hasFileDescriptors &&
    words.size == 4 && words[0] == 0x334d484b && words[1] == 1 && words[2] == callerUid &&
      words[3] == 3 && callerUid >= 0 && callerPid > 0 && callerPid != serverPid
}

internal data class NativeMonetLauncherIdentity(val userId: Int, val packageName: String, val uid: Int) {
  sealed interface CallerAuth {
    data class Authorized(val target: NativeMonetLauncherIdentity) : CallerAuth
    data object SilentReject : CallerAuth
    data class Transient(val reason: String) : CallerAuth
    data class Unauthorized(val reason: String) : CallerAuth
  }

  companion object {
    fun select(
      user: Int, home: String?, callerUid: Int?, preferred: NativeMonetLauncherIdentity?,
      installedUid: (String) -> Int?,
    ): NativeMonetLauncherIdentity? {
      fun verified(name: String): NativeMonetLauncherIdentity? {
        if (!SupportedLaunchers.isSupported(name)) return null
        val uid = installedUid(name) ?: return null
        if (uid < 0 || uid / 100_000 != user) return null
        return NativeMonetLauncherIdentity(user, name, uid)
      }
      // A verified default takes precedence even if the caller owns another launcher.
      home?.let(::verified)?.let { return it.takeIf { callerUid == null || callerUid == it.uid } }
      if (callerUid == null && preferred?.userId == user && verified(preferred.packageName) == preferred) {
        return preferred
      }
      return SUPPORTED_LAUNCHER_PACKAGES.firstNotNullOfOrNull { name ->
        verified(name)?.takeIf { callerUid == null || it.uid == callerUid }
      }
    }

    fun isDefaultHome(context: Context, target: NativeMonetLauncherIdentity): Boolean = runCatching {
      val pm = NativeMonetPlatformMembers.forUser(context, target.userId).packageManager
      SupportedLaunchers.defaultHome(pm) == target.packageName
    }.getOrDefault(false)

    fun forUser(context: Context, user: Int, callerUid: Int? = null): NativeMonetLauncherIdentity? {
      val pm = NativeMonetPlatformMembers.forUser(context, user).packageManager
      val preferred = if (callerUid == null) NativeMonetSocketBroker.latestChannelState()?.target else null
      val home = runCatching { SupportedLaunchers.defaultHome(pm) }.getOrNull()
      val target = select(user, home, callerUid, preferred) {
        SupportedLaunchers.installedInfo(pm, it)?.uid
      } ?: return null
      require(pm.getPackagesForUid(target.uid)?.contains(target.packageName) == true) {
        "launcher UID package ownership rejected"
      }
      return target
    }

    /**
     * Resolves the foreground user's active system launcher for non-native system maintenance
     * (icon theme refresh, launcher restart, appearance diagnostics), allowing system-installed
     * OpenMiuiHome in addition to stock Xiaomi-signed launchers. Never use for native socket auth.
     */
    fun forUserIncludingOpenMiuiHome(context: Context, user: Int): NativeMonetLauncherIdentity? {
      val pm = NativeMonetPlatformMembers.forUser(context, user).packageManager
      val home = runCatching { SupportedLaunchers.defaultHome(pm) }.getOrNull()
      if (home == os.kei.hyper.home.data.MIUI_HOME_PACKAGE) {
        val openInfo = os.kei.hyper.home.data.OpenMiuiHomeSupport.lookupInstalledOpenMiuiHome(pm)
        if (openInfo != null &&
          openInfo.uid >= 0 &&
          openInfo.uid / 100_000 == user &&
          pm.getPackagesForUid(openInfo.uid)?.contains(os.kei.hyper.home.data.MIUI_HOME_PACKAGE) == true
        ) {
          return NativeMonetLauncherIdentity(user, os.kei.hyper.home.data.MIUI_HOME_PACKAGE, openInfo.uid)
        }
      }
      return forUser(context, user)
    }

    fun authenticateCaller(context: Context, callerUid: Int): CallerAuth {
      val user = try {
        NativeMonetPlatformMembers.currentUser.invoke(null) as Int
      } catch (failure: Exception) {
        return CallerAuth.Transient(nativeMonetFailure("current user unavailable", failure))
      }
      if (user < 0) return CallerAuth.Transient("foreground user unavailable")
      val callerUser = if (callerUid >= 0) callerUid / 100_000 else -1
      if (callerUser < 0) return CallerAuth.Unauthorized("invalid caller uid")
      if (callerUser != user) {
        val bgTrusted = runCatching {
          val bgPm = NativeMonetPlatformMembers.forUser(context, callerUser).packageManager
          val bgCaller = select(callerUser, null, callerUid, null) {
            SupportedLaunchers.installedInfo(bgPm, it)?.uid
          }
          bgCaller != null && bgPm.getPackagesForUid(callerUid)?.contains(bgCaller.packageName) == true
        }.getOrDefault(false)
        return if (bgTrusted) CallerAuth.SilentReject
        else CallerAuth.Unauthorized("caller is not in the foreground user")
      }
      val pm = try {
        NativeMonetPlatformMembers.forUser(context, user).packageManager
      } catch (failure: Exception) {
        return CallerAuth.Transient(nativeMonetFailure("user package manager unavailable", failure))
      }
      var transientFailure: Exception? = null
      val trustedUids = mutableMapOf<String, Int>()
      for (name in SUPPORTED_LAUNCHER_PACKAGES) {
        when (val lookup = SupportedLaunchers.lookupTrusted(pm, name)) {
          is SupportedLaunchers.LookupResult.Trusted -> trustedUids[name] = lookup.info.uid
          SupportedLaunchers.LookupResult.NotTrusted -> Unit
          is SupportedLaunchers.LookupResult.Transient -> transientFailure = lookup.failure
        }
      }
      val home = runCatching { SupportedLaunchers.defaultHome(pm) }.getOrNull()
      val selected = select(user, home, callerUid, null, trustedUids::get)
      val currentAfter = runCatching { NativeMonetPlatformMembers.currentUser.invoke(null) as Int }.getOrNull()
      if (currentAfter != user) return CallerAuth.Transient("foreground user changed")
      if (selected != null) {
        return if (pm.getPackagesForUid(selected.uid)?.contains(selected.packageName) == true) {
          CallerAuth.Authorized(selected)
        } else {
          CallerAuth.Unauthorized("launcher UID package ownership rejected")
        }
      }
      val sibling = select(user, null, callerUid, null, trustedUids::get)
      if (sibling != null && pm.getPackagesForUid(callerUid)?.contains(sibling.packageName) == true) {
        return CallerAuth.SilentReject
      }
      if (transientFailure != null) {
        return CallerAuth.Transient(nativeMonetFailure("launcher trust check transient", transientFailure))
      }
      return CallerAuth.Unauthorized("caller is not an authorized foreground launcher")
    }

    fun resolveOrNull(context: Context, callerUid: Int? = null): NativeMonetLauncherIdentity? {
      val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
      if (user < 0 || (callerUid == null && NativeMonetPlatformMembers.contextUser.invoke(context) != user)) {
        return null
      }
      val target = forUser(context, user, callerUid)
      if (NativeMonetPlatformMembers.currentUser.invoke(null) != user) return null
      return target
    }

    fun resolve(context: Context, callerUid: Int? = null): NativeMonetLauncherIdentity {
      val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
      if (user < 0 || (callerUid == null && NativeMonetPlatformMembers.contextUser.invoke(context) != user)) {
        throw IOException("context user is not foreground user")
      }
      val target = forUser(context, user, callerUid)
      if (NativeMonetPlatformMembers.currentUser.invoke(null) != user) throw IOException("foreground user changed")
      if (target != null) return target
      if (callerUid != null) throw IllegalArgumentException("caller is not an authorized foreground launcher")
      throw IOException("no matching foreground launcher")
    }
  }
}

internal data class NativeMonetProcessIdentity(val pid: Int, val startTicks: Long) {
  companion object {
    private val whitespace = Regex("\\s+")
    fun matchesCmdline(input: java.io.InputStream, expectedPackage: String): Boolean {
      if (!SupportedLaunchers.isSupported(expectedPackage)) return false
      val expected = "$expectedPackage\u0000".toByteArray(Charsets.US_ASCII)
      return input.readNBytes(expected.size).contentEquals(expected)
    }

    fun read(pid: Int, uid: Int, expectedPackage: String): NativeMonetProcessIdentity {
      require(pid > 0) { "invalid launcher PID" }
      val root = File("/proc/$pid")
      val before = startTicks(File(root, "stat").readText())
      val name = File(root, "cmdline").inputStream().use { input ->
        matchesCmdline(input, expectedPackage)
      }
      require(name) { "caller process is not $expectedPackage" }
      val ids = File(root, "status").useLines { lines ->
        lines.firstOrNull { it.startsWith("Uid:") }?.substringAfter(':')
          ?.trim()?.split(whitespace)?.mapNotNull(String::toIntOrNull)
      }
      require(ids?.size == 4 && ids.all { it == uid }) { "caller PID UID ownership rejected" }
      require(startTicks(File(root, "stat").readText()) == before) { "caller PID was reused" }
      return NativeMonetProcessIdentity(pid, before)
    }

    private fun startTicks(stat: String): Long {
      val end = stat.lastIndexOf(')')
      require(end > 0) { "invalid process stat" }
      return stat.substring(end + 1).trim().split(whitespace, limit = 21).getOrNull(19)
        ?.toLongOrNull()?.takeIf { it > 0 } ?: throw IOException("process start identity missing")
    }
  }
}
