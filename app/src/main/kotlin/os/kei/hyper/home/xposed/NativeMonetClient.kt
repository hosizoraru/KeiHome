package os.kei.hyper.home.xposed

import os.kei.hyper.home.status.NativeUnavailableReason

import android.content.Context
import android.net.LocalSocket
import android.os.Process
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.InterruptedIOException
import java.io.OutputStream
import java.lang.reflect.InvocationTargetException
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import os.kei.hyper.home.status.NativeRuntimeDiagnostic
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.data.DockGlassOptions
import os.kei.hyper.home.data.DrawerBackgroundOptions
import os.kei.hyper.home.data.MamlHdScaleOptions
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.data.SmallFolderScaleOptions

/**
 * One authenticated exchange with the launcher; the monitor owns retries.
 *
 * The native worker must independently require SYSTEM_UID and system_server SELinux context.
 * A generated PackageManager Stub hook authenticates the native Binder caller before giving
 * it one endpoint. The socketpair peer credentials describe system_server, which created BOTH
 * endpoints; the lease's registered launcher identity authenticates the greeting. A true result is
 * the only permission to persist an automatic selection; this file never writes
 * Settings. The caller must supply the same user-scoped Context used to read
 * settings/palette and scan masks. Reject a user switch rather than retargeting
 * that old user's policy to the new user's launcher. Readiness is uncached.
 */
internal enum class BridgeChannel {
  MONET,
  THEME_MATERIALS,
  LAUNCHER_LABELS,
  DOCK_GLASS,
  LAUNCHER_GLASS,
  ICON_DIMMING,
  MAML_ZIP_SHARE,
  MAML_ZIP_RELEASE,
  BG_THREAD_PRIORITY,
  FOLDER_BLUR,
  DRAWER_BLUR,
  DRAWER_IDLE,
  CAROUSEL_IDLE,
  MAML_TICKER_IDLE,
  PAD_DOCK,
  PAD_RECENTS,
  SMALL_FOLDER_SCALE,
  DRAWER_BACKGROUND,
  MAML_HD_SCALE,
  SEARCH_CAPSULE,
  ADOPT_CHANNEL,
}

/**
 * Typed launcher native-bridge command hierarchy.
 *
 * Replaces stacked boolean dispatch flags while keeping exact wire parity with
 * `NativeMonetProtocol` and `cpp/monet_policy_server.cpp`.
 */
internal sealed class LauncherBridgeCommand(
  val channel: BridgeChannel,
  val readinessCapability: Int = 1,
  val allowDockOnlyGlassFallback: Boolean = false,
) {
  open val isProbeOnly: Boolean get() = false
  abstract fun encodeWireRequest(): ByteArray?

  data class PublishMonet(
    val foreground: Int,
    val background: Int,
    val denied: Set<String>,
  ) : LauncherBridgeCommand(BridgeChannel.MONET) {
    override fun encodeWireRequest(): ByteArray? =
      NativeMonetProtocol.publishRequest(foreground, background, denied)
  }

  data object DisableMonet : LauncherBridgeCommand(BridgeChannel.MONET) {
    override fun encodeWireRequest(): ByteArray = NativeMonetProtocol.disableRequest()
  }

  data object AdoptChannel : LauncherBridgeCommand(
    BridgeChannel.ADOPT_CHANNEL, NativeMonetProtocol.PERSISTENT_CHANNEL_CAPABILITY,
  ) {
    override val isProbeOnly: Boolean get() = true
    override fun encodeWireRequest(): ByteArray? = null
  }

  data object ProbeMonet : LauncherBridgeCommand(BridgeChannel.MONET) {
    override val isProbeOnly: Boolean get() = true
    override fun encodeWireRequest(): ByteArray? = null
  }

  data class SetThemeMaterials(val enabled: Boolean) : LauncherBridgeCommand(BridgeChannel.THEME_MATERIALS) {
    override fun encodeWireRequest(): ByteArray = NativeMonetProtocol.themeMaterialsRequest(enabled)
  }

  data class SetLauncherLabels(val mode: Int, val appearance: Int = 0) : LauncherBridgeCommand(BridgeChannel.LAUNCHER_LABELS) {
    override fun encodeWireRequest(): ByteArray = NativeMonetProtocol.launcherLabelsRequest(mode, appearance)
  }

  data class SetDockGlass(
    val enabled: Boolean,
    val cornerQ8: Int,
    val options: Int,
  ) : LauncherBridgeCommand(
    channel = BridgeChannel.DOCK_GLASS,
    readinessCapability = NativeMonetProtocol.DOCK_GLASS_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.dockGlassRequest(enabled, cornerQ8, options)
  }

  data object ProbeDockGlass : LauncherBridgeCommand(
    channel = BridgeChannel.DOCK_GLASS,
    readinessCapability = NativeMonetProtocol.DOCK_GLASS_CAPABILITY,
  ) {
    override val isProbeOnly: Boolean get() = true
    override fun encodeWireRequest(): ByteArray? = null
  }

  data class SetLauncherGlass(val policy: Int) : LauncherBridgeCommand(
    channel = BridgeChannel.LAUNCHER_GLASS,
    allowDockOnlyGlassFallback = true,
  ) {
    override fun encodeWireRequest(): ByteArray = NativeMonetProtocol.launcherGlassPairRequest(policy)
  }

  data class SetIconDimming(val enabled: Boolean, val brightnessByte: Int, val dimLabelsAndBadges: Boolean = false) : LauncherBridgeCommand(
    channel = BridgeChannel.ICON_DIMMING,
    readinessCapability = NativeMonetProtocol.ICON_DIMMING_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.iconDimmingRequest(enabled, brightnessByte, dimLabelsAndBadges)
  }

  data class SetMamlZipShare(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.MAML_ZIP_SHARE,
    readinessCapability = NativeMonetProtocol.MAML_ZIP_SHARE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.mamlZipShareRequest(enabled)
  }

  data class SetMamlZipRelease(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.MAML_ZIP_RELEASE,
    readinessCapability = NativeMonetProtocol.MAML_ZIP_RELEASE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.mamlZipReleaseRequest(enabled)
  }

  data class SetBgThreadPriority(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.BG_THREAD_PRIORITY,
    readinessCapability = NativeMonetProtocol.BG_THREAD_PRIORITY_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.bgThreadPriorityRequest(enabled)
  }
  data class SetFolderBlur(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.FOLDER_BLUR,
    readinessCapability = NativeMonetProtocol.FOLDER_BLUR_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.folderBlurRequest(enabled)
  }
  data class SetDrawerBlur(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.DRAWER_BLUR,
    readinessCapability = NativeMonetProtocol.DRAWER_BLUR_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.drawerBlurRequest(enabled)
  }
  data class SetDrawerIdle(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.DRAWER_IDLE,
    readinessCapability = NativeMonetProtocol.DRAWER_IDLE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.drawerIdleRequest(enabled)
  }
  data class SetCarouselIdle(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.CAROUSEL_IDLE,
    readinessCapability = NativeMonetProtocol.CAROUSEL_IDLE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.carouselIdleRequest(enabled)
  }
  data class SetMamlTickerIdle(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.MAML_TICKER_IDLE,
    readinessCapability = NativeMonetProtocol.MAML_TICKER_IDLE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.mamlTickerIdleRequest(enabled)
  }
  data class SetPadDock(val options: Int, val triggerZone: Int = 0) : LauncherBridgeCommand(
    channel = BridgeChannel.PAD_DOCK,
    readinessCapability = NativeMonetProtocol.PAD_DOCK_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.padDockRequest(options, triggerZone)
  }
  data class SetPadRecents(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.PAD_RECENTS,
    readinessCapability = NativeMonetProtocol.PAD_RECENTS_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.padRecentsRequest(enabled)
  }
  data class SetSmallFolderScale(val scalePercent: Int) : LauncherBridgeCommand(
    channel = BridgeChannel.SMALL_FOLDER_SCALE,
    readinessCapability = NativeMonetProtocol.SMALL_FOLDER_SCALE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.smallFolderScaleRequest(scalePercent)
  }
  data class SetDrawerBackground(val options: Int) : LauncherBridgeCommand(
    channel = BridgeChannel.DRAWER_BACKGROUND,
    readinessCapability = NativeMonetProtocol.DRAWER_BACKGROUND_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.drawerBackgroundRequest(options)
  }
  data class SetMamlHdScale(val mode: Int) : LauncherBridgeCommand(
    channel = BridgeChannel.MAML_HD_SCALE,
    readinessCapability = NativeMonetProtocol.MAML_HD_SCALE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.mamlHdScaleRequest(mode)
  }
  data class SetSearchCapsule(val enabled: Boolean) : LauncherBridgeCommand(
    channel = BridgeChannel.SEARCH_CAPSULE,
    readinessCapability = NativeMonetProtocol.SEARCH_CAPSULE_CAPABILITY,
  ) {
    override fun encodeWireRequest(): ByteArray =
      NativeMonetProtocol.searchCapsuleRequest(enabled)
  }
}

internal class LegacyPadDockOptionsRejectedException(val nextStripMask: Int) :
  IOException("legacy launcher rejected extended Pad Dock options")

internal class NativeMonetClient {
  private val legacyPadDockStripMask =
    java.util.concurrent.atomic.AtomicReference<Pair<NativeMonetProcessIdentity, Int>?>()

  private fun padDockStripMaskFor(process: NativeMonetProcessIdentity): Int =
    legacyPadDockStripMask.get()?.takeIf { it.first == process }?.second ?: 0

  private fun recordLegacyPadDockStripMask(process: NativeMonetProcessIdentity, mask: Int) {
    legacyPadDockStripMask.updateAndGet { existing ->
      if (existing?.first == process) process to (existing.second or mask) else process to mask
    }
  }
  private data class PersistentSession(val lease: NativeMonetSocketBroker.Lease, val greeting: NativeMonetGreeting)

  private val lifecycleLock = Any()
  private val sessionLock = Any()
  private var persistentSession: PersistentSession? = null
  private var clientStopped = false
  private val worker = NativeMonetWorker()
  private val exchangeCounter = java.util.concurrent.atomic.AtomicLong()
  private val acknowledgedByChannel =
    java.util.concurrent.atomic.AtomicReferenceArray<NativeMonetProcessIdentity?>(BridgeChannel.entries.size)
  private val failureByChannel =
    java.util.concurrent.atomic.AtomicReferenceArray<String?>(BridgeChannel.entries.size)

  val acknowledgedProcess: NativeMonetProcessIdentity?
    get() = acknowledgedByChannel.get(BridgeChannel.MONET.ordinal)
  val acknowledgedMaterialProcess: NativeMonetProcessIdentity?
    get() = acknowledgedByChannel.get(BridgeChannel.THEME_MATERIALS.ordinal)
  val acknowledgedLabelProcess: NativeMonetProcessIdentity?
    get() = acknowledgedByChannel.get(BridgeChannel.LAUNCHER_LABELS.ordinal)
  val acknowledgedDockGlassProcess: NativeMonetProcessIdentity?
    get() = acknowledgedByChannel.get(BridgeChannel.DOCK_GLASS.ordinal)
  val acknowledgedLauncherGlassProcess: NativeMonetProcessIdentity?
    get() = acknowledgedByChannel.get(BridgeChannel.LAUNCHER_GLASS.ordinal)
  private var lastExchangeProfileVersion = 1
  val lastExchangeUsesV1Expiry: Boolean get() = lastExchangeProfileVersion == 1

  var lastExchangeSucceeded = false
    private set
  var lastFailureWasUnsupportedCapability = false
    private set

  /** Desktop controls can read the most recent authenticated capabilities during another exchange. */
  @Volatile var authenticatedGreeting: NativeMonetGreeting? = null
    private set
  /** The current attempt only. Capabilities never acknowledge a setting. */
  @Volatile var lastGreeting: NativeMonetGreeting? = null
    private set
  val exchangeCount: Long get() = exchangeCounter.get()
  val lastDockGlassFailure: String?
    get() = failureByChannel.get(BridgeChannel.DOCK_GLASS.ordinal)
  val lastLauncherGlassFailure: String?
    get() = failureByChannel.get(BridgeChannel.LAUNCHER_GLASS.ordinal)
  val lastMaterialFailure: String?
    get() = failureByChannel.get(BridgeChannel.THEME_MATERIALS.ordinal)

  /** Policy/readiness diagnostics; an optional material exchange cannot overwrite these. */
  val lastFailure: String? get() = failureByChannel.get(BridgeChannel.MONET.ordinal)

  internal fun recordFailure(channel: BridgeChannel, reason: String?) {
    val slot = if (channel == BridgeChannel.LAUNCHER_LABELS) BridgeChannel.THEME_MATERIALS else channel
    failureByChannel.set(slot.ordinal, reason)
    if (channel == BridgeChannel.MONET) lastTransportFailure = reason
  }

  internal fun recordAcknowledgement(channel: BridgeChannel, process: NativeMonetProcessIdentity?) {
    acknowledgedByChannel.set(channel.ordinal, process)
  }

  fun acknowledgedProcessFor(channel: BridgeChannel): NativeMonetProcessIdentity? =
    acknowledgedByChannel.get(channel.ordinal)

  /** Initial construction is ready; reopening after stop requires actual worker retirement. */
  fun start(): Boolean = synchronized(lifecycleLock) {
    if (!worker.start()) return false
    synchronized(sessionLock) { clientStopped = false }
    true
  }

  /** Cancel queued/in-flight exchanges and close their sockets; interruption alone is insufficient. */
  fun stop() = synchronized(lifecycleLock) {
    val parked = synchronized(sessionLock) {
      clientStopped = true
      authenticatedGreeting = null
      persistentSession.also { persistentSession = null }
    }
    parked?.let { NativeMonetSocketBroker.release(it.lease) }
    worker.stop()
    detachSession()?.let { NativeMonetSocketBroker.release(it.lease) }
  }

  private fun detachSession(): PersistentSession? = synchronized(sessionLock) {
    persistentSession.also { persistentSession = null }
  }

  /** Uses the monitor's absolute System.nanoTime deadline, without extending its budget. */
  fun awaitStopped(deadlineNanos: Long): Boolean = worker.awaitStopped(deadlineNanos)

  fun publish(
    context: Context,
    foreground: Int,
    background: Int,
    denied: Set<String>,
  ): Boolean = execute(context, LauncherBridgeCommand.PublishMonet(foreground, background, denied))

  fun adoptPendingChannel(context: Context): Boolean {
    val parked = synchronized(sessionLock) { persistentSession }
    if (parked != null && !parked.lease.closed && !parked.lease.peerClosed() &&
      !NativeMonetSocketBroker.hasPendingChannel()
    ) return true
    return execute(context, LauncherBridgeCommand.AdoptChannel)
  }

  fun disable(context: Context): Boolean = execute(context, LauncherBridgeCommand.DisableMonet)

  fun isDockGlassAvailable(context: Context): Boolean = execute(context, LauncherBridgeCommand.ProbeDockGlass)

  /** Require a new greeting or a live capability confirmation without publishing policy. */
  fun isAvailable(context: Context): Boolean = execute(context, LauncherBridgeCommand.ProbeMonet)

  fun executeForProcess(
    context: Context,
    command: LauncherBridgeCommand,
    onWriteAttempted: () -> Unit = {},
    onEffectivePadDockOptions: (PadDockWireState) -> Unit = {},
  ): NativeMonetProcessIdentity? =
    if (execute(context, command, onWriteAttempted, onEffectivePadDockOptions)) {
      acknowledgedProcessFor(command.channel)
    } else null

  private var lastProbeFailure: NativeUnavailableReason? = null

  fun probeForStatus(context: Context): NativeUnavailableReason? {
    if (synchronized(sessionLock) { clientStopped }) return NativeUnavailableReason.WORKER_DRAINING
    lastProbeFailure = null
    execute(context, LauncherBridgeCommand.ProbeMonet, statusOnly = true)
    val greeting = lastGreeting
    if (greeting != null) return if (greeting.monetAvailable) null else NativeUnavailableReason.MONET_UNSUPPORTED
    return statusProbeReason(lastProbeFailure, NativeMonetSocketBroker.statusReason())
  }

  fun execute(
    context: Context,
    command: LauncherBridgeCommand,
    onWriteAttempted: () -> Unit = {},
    onEffectivePadDockOptions: (PadDockWireState) -> Unit = {},
    statusOnly: Boolean = false,
  ): Boolean {
    exchangeCounter.incrementAndGet()
    lastExchangeSucceeded = false
    lastFailureWasUnsupportedCapability = false
    lastGreeting = null
    val request = command.encodeWireRequest()
    if (!command.isProbeOnly && request == null) {
      recordFailure(command.channel, "policy: invalid colors or package denial list")
      return false
    }
    if (Process.myUid() != Process.SYSTEM_UID || Thread.currentThread().isInterrupted) {
      recordFailure(command.channel, "caller: requires active system_server worker")
      return false
    }
    val attempt = Attempt(context, command, request, statusOnly)
    val task = FutureTask { attempt.exchange() }
    var succeeded = false
    var outerFailure: String? = null
    return try {
      if (!worker.submit(task, attempt::cancel)) {
        if (statusOnly) attempt.probeFailure = NativeUnavailableReason.WORKER_DRAINING
        outerFailure = "worker: stopped or queue full"
        return false
      }
      // Bound identity lookup and waiting for a native-registered endpoint independently of I/O.
      if (!attempt.connected.await((attempt.connectDeadline - System.nanoTime()).coerceAtLeast(1L),
          TimeUnit.NANOSECONDS)) {
        outerFailure = "${attempt.stage}: endpoint deadline exceeded"
        return false
      }
      task.get(attempt.remainingNanos(), TimeUnit.NANOSECONDS).also {
        succeeded = it
        if (it) {
          val greeting = requireNotNull(attempt.greeting)
          lastExchangeProfileVersion = greeting.profileVersion
          attempt.effectivePadDockOptions?.let(onEffectivePadDockOptions)
          recordAcknowledgement(command.channel, attempt.process)
        }
      }
    } catch (failure: InterruptedException) {
      Thread.currentThread().interrupt()
      outerFailure = nativeMonetFailure(attempt.stage, failure)
      false
    } catch (failure: TimeoutException) {
      if (statusOnly) attempt.probeFailure = NativeUnavailableReason.GREETING_FAILED
      outerFailure = nativeMonetFailure(attempt.stage, failure)
      false
    } catch (failure: ExecutionException) {
      outerFailure = nativeMonetFailure(attempt.stage, failure)
      false
    } catch (failure: CancellationException) {
      outerFailure = nativeMonetFailure(attempt.stage, failure)
      false
    } finally {
      // Interrupt alone does not cancel LocalSocket reads. Shutdown and close
      // wake blocked I/O; the worker checks cancellation again before writing.
      attempt.cancel()
      task.cancel(true)
      worker.release(task)
      lastExchangeSucceeded = succeeded
      lastFailureWasUnsupportedCapability = !succeeded && attempt.unsupportedCapability
      if (statusOnly) lastProbeFailure = attempt.probeFailure
      lastGreeting = attempt.greeting.takeUnless { statusOnly && outerFailure != null }
      lastGreeting?.let { authenticatedGreeting = it }
      recordFailure(
        command.channel,
        if (succeeded) null else outerFailure ?: attempt.failure ?: "exchange rejected",
      )
      if (attempt.writeAttempted) onWriteAttempted()
    }
  }

  private inner class Attempt(
    private val context: Context,
    private val command: LauncherBridgeCommand,
    private val request: ByteArray?,
    private val statusOnly: Boolean,
  ) {
    var process: NativeMonetProcessIdentity? = null
      private set
    var effectivePadDockOptions: PadDockWireState? = null
      private set
    @Volatile var greeting: NativeMonetGreeting? = null
      private set
    val connected = CountDownLatch(1)
    private val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(if (statusOnly) 400L else EXCHANGE_BUDGET_MS)
    val connectDeadline = minOf(deadline, System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CONNECT_BUDGET_MS))
    @Volatile private var cancelled = false
    private var lease: NativeMonetSocketBroker.Lease? = null
    @Volatile var failure: String? = null
      private set
    @Volatile var stage = "launcher identity"
      private set
    @Volatile var writeAttempted = false
      private set
    @Volatile var unsupportedCapability = false
      private set

    fun remainingNanos(): Long = (deadline - System.nanoTime()).coerceAtLeast(0)

    fun exchange(): Boolean = try {
      checkActive()
      exchangeWithLauncher()
    } catch (error: Exception) {
      failure = nativeMonetFailure(stage, error)
      false
    } finally {
      connected.countDown()
      cancel()
    }

    @Volatile var probeFailure: NativeUnavailableReason? = null

    private fun exchangeWithLauncher(): Boolean {
      if (statusOnly) {
        val home = os.kei.hyper.home.data.SupportedLaunchers.defaultHome(context.packageManager)
        if (home != null && !os.kei.hyper.home.data.SupportedLaunchers.isSupported(home)) {
          probeFailure = NativeUnavailableReason.UNSUPPORTED_DEFAULT_HOME
          return false
        }
      }
      val target = NativeMonetLauncherIdentity.resolve(context)
      val parked = detachSession()
      if (parked != null) {
        if (!NativeMonetSocketBroker.hasPendingChannel() && parked.lease.target == target &&
          !parked.lease.closed && !parked.lease.peerClosed()
        ) {
          try {
            return exchangeOnLease(parked.lease, parked)
          } catch (rejected: LegacyPadDockOptionsRejectedException) {
            recordLegacyPadDockStripMask(parked.lease.process, rejected.nextStripMask)
            checkActive()
            greeting = null
          } catch (_: IOException) {
            // A lost ACK can follow a commit. All commands set idempotent policy state.
            checkActive()
            greeting = null
          } catch (_: IllegalArgumentException) {
            // Stale /proc identity after PID reuse must retire the parked lease and reconnect.
            checkActive()
            greeting = null
          }
        } else {
          NativeMonetSocketBroker.release(parked.lease)
        }
      }
      var downgrades = 0
      while (true) {
        stage = "native Binder endpoint"
        val acquireDeadline = if (connected.count == 0L) deadline else connectDeadline
        val acquired = NativeMonetSocketBroker.take(target.userId, acquireDeadline, statusOnly)
        try {
          // A different supported launcher may have connected while we waited.
          return exchangeOnLease(acquired, null)
        } catch (rejected: LegacyPadDockOptionsRejectedException) {
          recordLegacyPadDockStripMask(acquired.process, rejected.nextStripMask)
          if (++downgrades > 3) throw rejected
          checkActive()
          greeting = null
        }
      }
    }

    private fun exchangeOnLease(
      acquired: NativeMonetSocketBroker.Lease,
      parked: PersistentSession?,
    ): Boolean {
      var activeIo = false
      var keep: PersistentSession? = null
      try {
        synchronized(sessionLock) {
          checkActive()
          lease = acquired
        }
        if (!acquired.beginIo()) throw IOException("broker lease closed before I/O")
        activeIo = true
        connected.countDown()
        val connection = acquired.socket
        val beforeIo = { prepareIo(connection) }
        val isCurrent = { acquired.isCurrent(context) }
        val onFailure = { reason: String -> failure = reason }
        val legacyPadDockStripMask = if (command is LauncherBridgeCommand.SetPadDock) {
          padDockStripMaskFor(acquired.process)
        } else 0
        val onEffectivePadDock = { effective: PadDockWireState -> effectivePadDockOptions = effective }
        val onUnsupportedCapability = { unsupportedCapability = true }
        val accepted = if (parked == null) {
          stage = "broker peer identity"
          val resolved = NativeMonetLauncherIdentity.resolve(context)
          val peer = connection.peerCredentials
          if (peer.uid != Process.SYSTEM_UID || peer.pid != Process.myPid() || acquired.target != resolved) {
            probeFailure = NativeUnavailableReason.BROKER_CALLER_REJECTED
            failure = "broker peer rejected: socketpair creator or registered launcher mismatch"
            return false
          }
          stage = "native greeting/policy ACK"
          NativeMonetProtocol.exchange(connection.inputStream, connection.outputStream, resolved.uid,
            acquired.target.uid, request, beforeIo, isCurrent, onFailure, ::markWriteAttempt,
            command.readinessCapability, { greeting = NativeMonetGreeting(acquired.process, it, acquired.profileVersion) },
            command.allowDockOnlyGlassFallback, legacyPadDockStripMask, onEffectivePadDock,
            onUnsupportedCapability)
        } else if (command.isProbeOnly) {
          stage = "native capability confirmation"
          val caps = parked.greeting.capabilities
          // A rejection (including older payloads), EOF or a changed capability
          // set retires this lease. The ordinary one-reconnect path reads a new greeting.
          NativeMonetProtocol.confirmCapabilities(connection.inputStream, connection.outputStream,
            caps, beforeIo, isCurrent)
          NativeMonetProtocol.exchangeOnEstablished(connection.inputStream, connection.outputStream,
            caps, null, beforeIo, isCurrent, onFailure, readinessCapability = command.readinessCapability,
            onGreeting = { greeting = parked.greeting },
            onUnsupportedCapability = onUnsupportedCapability)
        } else {
          stage = "native policy ACK"
          NativeMonetProtocol.exchangeOnEstablished(connection.inputStream, connection.outputStream,
            parked.greeting.capabilities, requireNotNull(request), beforeIo, isCurrent, onFailure,
            ::markWriteAttempt, onGreeting = { greeting = parked.greeting },
            allowDockOnlyGlass = command.allowDockOnlyGlassFallback,
            legacyPadDockStripMask = legacyPadDockStripMask,
            onEffectivePadDockOptions = onEffectivePadDock,
            onUnsupportedCapability = onUnsupportedCapability)
        }
        if (parked == null) NativeMonetSocketBroker.greeting(acquired,
          if (greeting == null) NativeUnavailableReason.GREETING_FAILED else null)
        val authenticated = greeting
        val lazyCapability = command.readinessCapability and
          (NativeMonetProtocol.MAML_ZIP_SHARE_CAPABILITY or NativeMonetProtocol.MAML_ZIP_RELEASE_CAPABILITY)
        val missingLazyCapability = lazyCapability != 0 &&
          (authenticated == null || authenticated.capabilities and lazyCapability != lazyCapability)
        // A probe or an unsupported optional feature may take the socket before AdoptChannel.
        // Confirm the new v2 greeting so the worker can cancel disconnect grace, while preserving
        // lazy MAML library rediscovery when its capability bits are not yet installed.
        if (parked == null && !writeAttempted &&
          (acquired.profileVersion == 2 || command === LauncherBridgeCommand.AdoptChannel) &&
          authenticated != null &&
          authenticated.capabilities and NativeMonetProtocol.PERSISTENT_CHANNEL_CAPABILITY != 0 &&
          (accepted || !missingLazyCapability) && !acquired.closed && isCurrent()
        ) {
          NativeMonetProtocol.confirmCapabilities(connection.inputStream, connection.outputStream,
            authenticated.capabilities, beforeIo, isCurrent)
          keep = PersistentSession(acquired, authenticated)
        }
        if (!accepted) {
          // A client-side capability rejection wrote zero bytes; keep a healthy persistent
          // connection parked so unsupported optional features do not thrash reconnects,
          // except for lazily loaded MAML library capabilities whose bits can appear later.
          if (parked != null && !writeAttempted && !missingLazyCapability &&
            authenticated != null &&
            authenticated.capabilities and NativeMonetProtocol.PERSISTENT_CHANNEL_CAPABILITY != 0 &&
            !acquired.closed && isCurrent()
          ) {
            keep = parked
          }
          return false
        }
        checkActive()
        process = acquired.process
        val confirmed = requireNotNull(authenticated)
        if (confirmed.capabilities and NativeMonetProtocol.PERSISTENT_CHANNEL_CAPABILITY != 0) {
          keep = parked ?: keep ?: PersistentSession(acquired, confirmed)
        }
        return true
      } catch (failure: Exception) {
        if (activeIo && parked == null && greeting == null) {
          NativeMonetSocketBroker.greeting(acquired, if (failure is PeerClosedBeforeGreeting)
            NativeUnavailableReason.PEER_CLOSED_BEFORE_GREETING else NativeUnavailableReason.GREETING_FAILED)
        }
        if (statusOnly) greeting = null
        throw failure
      } finally {
        if (activeIo) acquired.endIo()
        val released = synchronized(sessionLock) {
          lease = null
          if (keep != null && !clientStopped && !cancelled && !acquired.closed) {
            persistentSession = keep
            false
          } else true
        }
        if (released) NativeMonetSocketBroker.release(acquired)
      }
    }

    private fun markWriteAttempt() = synchronized(sessionLock) {
      checkActive()
      writeAttempted = true
    }

    private fun checkActive() {
      if (cancelled || Thread.currentThread().isInterrupted) throw InterruptedIOException()
      if (remainingNanos() <= 0) throw SocketTimeoutException("Monet exchange deadline")
    }

    private fun prepareIo(connection: LocalSocket) {
      checkActive()
      val remainingMs = (remainingNanos() + 999_999) / 1_000_000
      // AOSP sets SO_RCVTIMEO and SO_SNDTIMEO. Recompute on each partial read
      // so trickled greeting/ACK bytes cannot extend the total deadline.
      connection.soTimeout = minOf(IO_TIMEOUT_MS.toLong(), remainingMs).coerceAtLeast(1).toInt()
    }

    fun cancel() {
      connected.countDown()
      val connection = synchronized(sessionLock) {
        // Freeze writeAttempted before the caller reports it; a cancelled worker cannot mark it later.
        cancelled = true
        lease.also { lease = null }
      } ?: return
      // Closing the borrowed LocalSocket alone does not close its supplied FD.
      NativeMonetSocketBroker.release(connection)
    }
  }

  companion object {
    /** Diagnostic only, for the owning runtime's state-transition log; never a readiness cache. */
    @Volatile var lastTransportFailure: String? = null
      private set
    private const val CONNECT_BUDGET_MS = 1_600L
    private const val IO_TIMEOUT_MS = 750
    private const val EXCHANGE_BUDGET_MS = 3_000L
  }
}

internal data class NativeMonetGreeting(
  val process: NativeMonetProcessIdentity,
  val capabilities: Int,
  val profileVersion: Int = 1,
) {
  val monetAvailable: Boolean
    get() = capabilities and NativeMonetProtocol.MONET_CAPABILITY != 0
  /** Launcher-local wallpaper glass material selection, independent of Monet readiness. */
  val launcherGlassAvailable: Boolean
    get() = capabilities and NativeMonetProtocol.LAUNCHER_GLASS_CAPABILITY != 0
}

/** Keep only a bounded one-line reason, never Throwable/Context/credential objects across attempts. */
internal fun nativeMonetFailure(stage: String, failure: Throwable): String {
  var cause = failure
  repeat(8) {
    if (cause is InvocationTargetException || cause is ExecutionException) {
      cause.cause?.takeIf { it !== cause }?.let { cause = it }
    }
  }
  val message = cause.message.orEmpty()
    .replace(Regex("(?i)(authorization\\s*[:=]\\s*)(?:bearer|basic)\\s+[^\\s,;]+"), "$1[redacted]")
    .replace(Regex("(?i)(authorization|password|passwd|token|secret|api[_-]?key)\\s*[:=]\\s*[^\\s,;]+"), "$1=[redacted]")
    .replace(Regex("[\\r\\n\\t]"), " ")
    .take(300)
  return "$stage: ${cause.javaClass.simpleName}${if (message.isEmpty()) "" else ": $message"}"
}

/** Per-client lifecycle, kept free of Android calls so retirement can be tested on the host. */
internal class NativeMonetWorker {
  private val lock = Any()
  private var stopped = false
  private var executor: ThreadPoolExecutor? = null
  private val ownedThreads = ConcurrentHashMap.newKeySet<Thread>()
  private val cancellations = mutableMapOf<FutureTask<Boolean>, () -> Unit>()

  fun start(): Boolean = synchronized(lock) {
    if (!stopped) return true
    if (executor?.isTerminated == false || ownedThreads.any { it.isAlive }) return false
    executor = null
    ownedThreads.clear()
    stopped = false
    true
  }

  fun submit(task: FutureTask<Boolean>, cancel: () -> Unit): Boolean = synchronized(lock) {
    if (stopped) return false
    ownedThreads.removeAll { it.state == Thread.State.TERMINATED }
    val current = executor ?: ThreadPoolExecutor(
      // One pending slot handles publish immediately after a readiness probe;
      // cancellation removes pending work rather than replaying it later.
      1, 1, 100, TimeUnit.MILLISECONDS, ArrayBlockingQueue<Runnable>(1),
      { runnable ->
        Thread(runnable, "KeiHomeMonetSocket").apply {
          isDaemon = true
          contextClassLoader = ClassLoader.getSystemClassLoader()
          ownedThreads.add(this)
        }
      },
      ThreadPoolExecutor.AbortPolicy(),
    ).apply { allowCoreThreadTimeOut(true) }.also { executor = it }
    cancellations[task] = cancel
    try {
      current.execute(task)
      true
    } catch (_: RejectedExecutionException) {
      cancellations.remove(task)
      false
    }
  }

  fun release(task: FutureTask<Boolean>) = synchronized(lock) {
    cancellations.remove(task)
    executor?.remove(task)
    Unit
  }

  fun stop() = synchronized(lock) {
    stopped = true
    // Drain pending tasks before closing the running socket can release its
    // worker to execute them. Interrupt is followed by explicit socket closure.
    executor?.shutdownNow()
    // Keep reopening excluded until every close callback has finished. These
    // callbacks only shut down/close sockets; they never acquire this lock.
    for ((task, cancel) in cancellations) {
      cancel()
      task.cancel(true)
    }
    cancellations.clear()
    Unit
  }

  fun awaitStopped(deadlineNanos: Long): Boolean {
    val retiring = synchronized(lock) {
      if (!stopped) return false
      executor ?: return true
    }
    try {
      if (Thread.currentThread() in ownedThreads) return false
      if (!retiring.isTerminated) {
        retiring.awaitTermination(
          (deadlineNanos - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS,
        )
      }
      // Executor termination is signalled just before the last Thread returns.
      // Hot reload also requires the old generation's actual threads to exit.
      for (thread in ownedThreads) {
        val remaining = (deadlineNanos - System.nanoTime()).coerceAtLeast(0)
        if (thread.isAlive && remaining > 0) {
          val millis = TimeUnit.NANOSECONDS.toMillis(remaining)
          val nanos = (remaining - TimeUnit.MILLISECONDS.toNanos(millis)).toInt()
          thread.join(millis, nanos)
        }
      }
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      return false
    }
    return synchronized(lock) {
      stopped && executor === retiring && retiring.isTerminated && ownedThreads.none { it.isAlive }
    }
  }
}

// An endpoint wait timeout supplies no new evidence about the peer.
internal fun statusProbeReason(failure: NativeUnavailableReason?, broker: NativeUnavailableReason) =
  if (broker == NativeUnavailableReason.BROKER_INACTIVE) broker else failure ?: broker

internal class PeerClosedBeforeGreeting : EOFException("peer closed before greeting")

/** Pure stream framing shared by the client and host unit tests. All words are uint32 LE. */
internal object NativeMonetProtocol {
  private const val MAGIC = 0x334d484b
  private const val VERSION = 1
  const val MONET_CAPABILITY = 1
  private const val THEME_MATERIALS_CAPABILITY = 2
  private const val LAUNCHER_LABELS_CAPABILITY = 4
  const val DOCK_GLASS_CAPABILITY = 8
  const val LAUNCHER_GLASS_CAPABILITY = 16
  const val DOCK_LAYOUT_CAPABILITY = 32
  const val LAUNCHER_GLASS_PAIR_CAPABILITY = 64
  private const val DOCK_HORIZONTAL_PADDING_CAPABILITY = LauncherRuntimeCapabilities.DOCK_HORIZONTAL_PADDING
  const val ICON_DIMMING_CAPABILITY = LauncherRuntimeCapabilities.ICON_DIMMING
  const val MAML_ZIP_SHARE_CAPABILITY = LauncherRuntimeCapabilities.MAML_ZIP_SHARE
  const val MAML_ZIP_RELEASE_CAPABILITY = LauncherRuntimeCapabilities.MAML_ZIP_RELEASE
  const val BG_THREAD_PRIORITY_CAPABILITY = LauncherRuntimeCapabilities.BG_THREAD_PRIORITY
  const val FOLDER_BLUR_CAPABILITY = LauncherRuntimeCapabilities.FOLDER_BLUR
  const val DRAWER_BLUR_CAPABILITY = LauncherRuntimeCapabilities.DRAWER_BLUR
  const val DRAWER_IDLE_CAPABILITY = LauncherRuntimeCapabilities.DRAWER_IDLE
  const val CAROUSEL_IDLE_CAPABILITY = LauncherRuntimeCapabilities.CAROUSEL_IDLE
  const val MAML_TICKER_IDLE_CAPABILITY = LauncherRuntimeCapabilities.MAML_TICKER_IDLE
  const val PAD_DOCK_CAPABILITY = LauncherRuntimeCapabilities.PAD_DOCK
  const val PAD_DOCK_ACTIVE_CAPABILITY = LauncherRuntimeCapabilities.PAD_DOCK_ACTIVE
  const val PAD_DOCK_FLOATING_CAPABILITY = LauncherRuntimeCapabilities.PAD_DOCK_FLOATING
  const val PAD_DOCK_FLOATING_ACTIVE_CAPABILITY = LauncherRuntimeCapabilities.PAD_DOCK_FLOATING_ACTIVE
  const val PAD_RECENTS_CAPABILITY = LauncherRuntimeCapabilities.PAD_RECENTS
  const val SMALL_FOLDER_SCALE_CAPABILITY = LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE
  const val DRAWER_BACKGROUND_CAPABILITY = LauncherRuntimeCapabilities.DRAWER_BACKGROUND
  const val MAML_HD_SCALE_CAPABILITY = LauncherRuntimeCapabilities.MAML_HD_SCALE
  const val SEARCH_CAPSULE_CAPABILITY = LauncherRuntimeCapabilities.SEARCH_CAPSULE
  const val PERSISTENT_CHANNEL_CAPABILITY = LauncherRuntimeCapabilities.PERSISTENT_CHANNEL
  private const val ENABLED = 1
  private const val THEME_MATERIALS = 2
  private const val LAUNCHER_LABELS = 3
  private const val DOCK_GLASS = 8
  private const val LAUNCHER_GLASS = 9
  private const val LAUNCHER_GLASS_PAIR = 10
  private const val ICON_DIMMING = 11
  private const val MAML_ZIP_SHARE = 12
  private const val MAML_ZIP_RELEASE = 13
  private const val BG_THREAD_PRIORITY = 14
  private const val FOLDER_BLUR = 15
  private const val DRAWER_BLUR = 16
  private const val DRAWER_IDLE = 17
  private const val CAROUSEL_IDLE = 18
  private const val PAD_DOCK = 19
  private const val PAD_RECENTS = 20
  private const val SMALL_FOLDER_SCALE = 21
  private const val DRAWER_BACKGROUND = 22
  private const val MAML_HD_SCALE = 23
  private const val SEARCH_CAPSULE = 24
  private const val MAML_TICKER_IDLE = 25
  private const val MAX_ENTRIES = 512
  private const val MAX_ENTRY_BYTES = 255

  fun publishRequest(foreground: Int, background: Int, denied: Set<String>): ByteArray? {
    if (!MonetColorPolicy.isLegiblePair(foreground, background) || denied.size > MAX_ENTRIES) {
      return null
    }
    // Validate before US_ASCII conversion; the encoder otherwise substitutes '?'
    // and could silently deny a different package. Never truncate the deny set.
    if (denied.any { !isPackageName(it) }) return null
    val entries = denied.sorted().map { it.toByteArray(Charsets.US_ASCII) }
    val buffer = header(
      flags = ENABLED, foreground = foreground, background = background, count = entries.size,
      entryBytes = entries.sumOf { Int.SIZE_BYTES + it.size },
    )
    for (entry in entries) {
      buffer.putInt(entry.size)
      buffer.put(entry)
    }
    return buffer.array()
  }

  fun disableRequest(): ByteArray = header(flags = 0, foreground = 0, background = 0, count = 0).array()

  fun themeMaterialsRequest(enabled: Boolean): ByteArray =
    header(flags = THEME_MATERIALS, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()

  fun launcherLabelsRequest(mode: Int, appearance: Int = 0): ByteArray {
    require(mode in 0..2 && LauncherRuntimeCapabilities.validAppearance(appearance))
    return header(flags = LAUNCHER_LABELS, foreground = mode, background = appearance, count = 0).array()
  }

  fun dockGlassRequest(enabled: Boolean, cornerQ8: Int = 0, options: Int = 1): ByteArray {
    require(cornerQ8 in 0..65536)
    require(DockGlassOptions.isValid(options))
    return header(flags = DOCK_GLASS, foreground = if (enabled) 1 else 0,
      background = cornerQ8, count = options).array()
  }

  /** Wallpaper glass material: 0 follows wallpaper, 1 light, 2 dark; command 9 is unchanged. */
  fun launcherGlassRequest(style: Int): ByteArray {
    require(style in 0..2)
    return header(flags = LAUNCHER_GLASS, foreground = style, background = 0, count = 0).array()
  }

  fun launcherGlassPairRequest(policy: Int): ByteArray {
    require(validGlassPolicy(policy))
    return header(flags = LAUNCHER_GLASS_PAIR, foreground = policy, background = 0, count = 0).array()
  }

  fun iconDimmingRequest(enabled: Boolean, brightnessByte: Int, dimLabelsAndBadges: Boolean = false): ByteArray {
    if (enabled) require(brightnessByte in 128..255)
    else require(brightnessByte in 0..255)
    return header(flags = ICON_DIMMING, foreground = if (enabled) 1 else 0,
      background = brightnessByte, count = if (dimLabelsAndBadges) 1 else 0).array()
  }

  fun mamlZipShareRequest(enabled: Boolean): ByteArray =
    header(flags = MAML_ZIP_SHARE, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()

  fun mamlZipReleaseRequest(enabled: Boolean): ByteArray =
    header(flags = MAML_ZIP_RELEASE, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()

  fun bgThreadPriorityRequest(enabled: Boolean): ByteArray =
    header(flags = BG_THREAD_PRIORITY, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  fun folderBlurRequest(enabled: Boolean): ByteArray =
    header(flags = FOLDER_BLUR, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  fun drawerBlurRequest(enabled: Boolean): ByteArray =
    header(flags = DRAWER_BLUR, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  fun drawerIdleRequest(enabled: Boolean): ByteArray =
    header(flags = DRAWER_IDLE, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  fun carouselIdleRequest(enabled: Boolean): ByteArray =
    header(flags = CAROUSEL_IDLE, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  fun mamlTickerIdleRequest(enabled: Boolean): ByteArray =
    header(flags = MAML_TICKER_IDLE, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  const val LEGACY_STRIP_TRIGGER_ZONE = 1 shl 15

  fun padDockRequest(options: Int, triggerZone: Int = 0): ByteArray {
    require(PadDockOptions.isValidTriggerZone(triggerZone))
    require(PadDockOptions.isValid(options))
    return header(flags = PAD_DOCK, foreground = options, background = triggerZone, count = 0).array()
  }
  fun padRecentsRequest(enabled: Boolean): ByteArray =
    header(flags = PAD_RECENTS, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()
  fun smallFolderScaleRequest(scalePercent: Int): ByteArray {
    require(SmallFolderScaleOptions.isValid(scalePercent))
    return header(flags = SMALL_FOLDER_SCALE, foreground = scalePercent, background = 0, count = 0).array()
  }
  fun drawerBackgroundRequest(options: Int): ByteArray {
    require(DrawerBackgroundOptions.isValid(options))
    return header(flags = DRAWER_BACKGROUND, foreground = options, background = 0, count = 0).array()
  }
  fun mamlHdScaleRequest(mode: Int): ByteArray {
    require(MamlHdScaleOptions.isValid(mode))
    return header(flags = MAML_HD_SCALE, foreground = mode, background = 0, count = 0).array()
  }
  fun searchCapsuleRequest(enabled: Boolean): ByteArray =
    header(flags = SEARCH_CAPSULE, foreground = if (enabled) 1 else 0, background = 0, count = 0).array()

  fun validGlassPolicy(policy: Int): Boolean =
    policy in 0..10 && (policy and 3) <= 2 && (policy ushr 2) <= 2

  private fun isPackageName(name: String): Boolean {
    if (name.length !in 1..MAX_ENTRY_BYTES) return false
    var segmentStart = true
    for (character in name) {
      when {
        character in 'a'..'z' || character in 'A'..'Z' -> segmentStart = false
        !segmentStart && (character == '_' || character in '0'..'9') -> Unit
        !segmentStart && character == '.' -> segmentStart = true
        else -> return false
      }
    }
    return !segmentStart
  }

  /** peerUid is independently authenticated by the transport: for Binder it is the registrant. */
  fun exchange(
    input: InputStream,
    output: OutputStream,
    targetUid: Int,
    peerUid: Int,
    request: ByteArray?,
    beforeIo: () -> Unit = {},
    isCurrentTarget: () -> Boolean = { true },
    onFailure: (String) -> Unit = {},
    onWriteAttempt: () -> Unit = {},
    readinessCapability: Int = MONET_CAPABILITY,
    onGreeting: (capabilities: Int) -> Unit = {},
    allowDockOnlyGlass: Boolean = false,
    legacyPadDockStripMask: Int = 0,
    onEffectivePadDockOptions: (PadDockWireState) -> Unit = {},
    onUnsupportedCapability: () -> Unit = {},
  ): Boolean {
    fun reject(reason: String): Boolean { onFailure(reason); return false }
    if (targetUid < 0 || peerUid != targetUid) return reject("registered launcher UID rejected")
    val greeting = readWords(input, 4, beforeIo, greeting = true)
    if (greeting[0] != MAGIC) return reject("native greeting magic mismatch")
    if (greeting[1] != VERSION) return reject("native greeting protocol mismatch")
    if (greeting[2] != targetUid) return reject("native greeting launcher UID mismatch")
    return exchangeOnEstablished(input, output, greeting[3], request, beforeIo, isCurrentTarget,
      onFailure, onWriteAttempt, readinessCapability, onGreeting, allowDockOnlyGlass,
      legacyPadDockStripMask, onEffectivePadDockOptions, onUnsupportedCapability)
  }

  fun exchangeOnEstablished(
    input: InputStream,
    output: OutputStream,
    capabilities: Int,
    request: ByteArray?,
    beforeIo: () -> Unit = {},
    isCurrentTarget: () -> Boolean = { true },
    onFailure: (String) -> Unit = {},
    onWriteAttempt: () -> Unit = {},
    readinessCapability: Int = MONET_CAPABILITY,
    onGreeting: (Int) -> Unit = {},
    allowDockOnlyGlass: Boolean = false,
    legacyPadDockStripMask: Int = 0,
    onEffectivePadDockOptions: (PadDockWireState) -> Unit = {},
    onUnsupportedCapability: () -> Unit = {},
  ): Boolean {
    fun reject(reason: String): Boolean { onFailure(reason); return false }
    if (!LauncherRuntimeCapabilities.isValid(capabilities)) {
      return reject("native greeting capabilities invalid")
    }
    if (readinessCapability != PERSISTENT_CHANNEL_CAPABILITY &&
      readinessCapability != MONET_CAPABILITY && readinessCapability != DOCK_GLASS_CAPABILITY &&
      readinessCapability != LAUNCHER_GLASS_CAPABILITY && readinessCapability != ICON_DIMMING_CAPABILITY &&
      readinessCapability != MAML_ZIP_SHARE_CAPABILITY && readinessCapability != MAML_ZIP_RELEASE_CAPABILITY &&
      readinessCapability != BG_THREAD_PRIORITY_CAPABILITY && readinessCapability != FOLDER_BLUR_CAPABILITY &&
      readinessCapability != DRAWER_BLUR_CAPABILITY &&
      readinessCapability != DRAWER_IDLE_CAPABILITY && readinessCapability != CAROUSEL_IDLE_CAPABILITY &&
      readinessCapability != PAD_DOCK_CAPABILITY && readinessCapability != PAD_RECENTS_CAPABILITY &&
      readinessCapability != SMALL_FOLDER_SCALE_CAPABILITY && readinessCapability != DRAWER_BACKGROUND_CAPABILITY &&
      readinessCapability != MAML_HD_SCALE_CAPABILITY && readinessCapability != SEARCH_CAPSULE_CAPABILITY &&
      readinessCapability != MAML_TICKER_IDLE_CAPABILITY)
      return reject("native readiness capability unsupported")
    var padOptions: PadDockWireState? = null
    var outgoing = request
    val requiredCapability = if (request == null) readinessCapability else {
      if (request.size < 6 * Int.SIZE_BYTES) return reject("native request header incomplete")
      when (ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(2 * Int.SIZE_BYTES)) {
        0, ENABLED -> MONET_CAPABILITY
        THEME_MATERIALS -> THEME_MATERIALS_CAPABILITY
        LAUNCHER_LABELS -> {
          val appearance = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(16)
          if (!LauncherRuntimeCapabilities.validAppearance(appearance)) return reject("invalid launcher appearance")
          val supported = LauncherRuntimeCapabilities.supportedAppearance(appearance, capabilities)
          if (appearance != supported) {
            outgoing = request.copyOf().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(16, supported) }
          }
          LAUNCHER_LABELS_CAPABILITY
        }
        DOCK_GLASS -> {
          val options = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(5 * Int.SIZE_BYTES)
          if (!DockGlassOptions.isValid(options)) return reject("native Dock options invalid")
          when {
            options in 0..1 -> DOCK_GLASS_CAPABILITY
            DockGlassOptions.horizontalPaddingDelta(options) != 0 ->
              DOCK_GLASS_CAPABILITY or DOCK_LAYOUT_CAPABILITY or DOCK_HORIZONTAL_PADDING_CAPABILITY
            else -> DOCK_GLASS_CAPABILITY or DOCK_LAYOUT_CAPABILITY
          }
        }
        LAUNCHER_GLASS -> LAUNCHER_GLASS_CAPABILITY
        LAUNCHER_GLASS_PAIR -> {
          if (request.size != 6 * Int.SIZE_BYTES) return reject("native glass pair invalid")
          val words = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN)
          if (!validGlassPolicy(words.getInt(3 * Int.SIZE_BYTES)) ||
            words.getInt(4 * Int.SIZE_BYTES) != 0 || words.getInt(5 * Int.SIZE_BYTES) != 0)
            return reject("native glass pair invalid")
          if (allowDockOnlyGlass && capabilities and LAUNCHER_GLASS_PAIR_CAPABILITY == 0) {
            outgoing = launcherGlassRequest(words.getInt(3 * Int.SIZE_BYTES) and 3)
            LAUNCHER_GLASS_CAPABILITY
          } else LAUNCHER_GLASS_CAPABILITY or LAUNCHER_GLASS_PAIR_CAPABILITY
        }
        ICON_DIMMING -> {
          // A resident older payload can still accept the independent icon brightness.
          if (capabilities and LauncherRuntimeCapabilities.LABEL_BADGE_DIMMING == 0 &&
            ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(5 * Int.SIZE_BYTES) == 1) {
            outgoing = request.copyOf().also { legacyRequest ->
              ByteBuffer.wrap(legacyRequest).order(ByteOrder.LITTLE_ENDIAN).putInt(5 * Int.SIZE_BYTES, 0)
            }
          }
          ICON_DIMMING_CAPABILITY
        }
        MAML_ZIP_SHARE -> MAML_ZIP_SHARE_CAPABILITY
        MAML_ZIP_RELEASE -> MAML_ZIP_RELEASE_CAPABILITY
        BG_THREAD_PRIORITY -> BG_THREAD_PRIORITY_CAPABILITY
        FOLDER_BLUR -> FOLDER_BLUR_CAPABILITY
        DRAWER_BLUR -> DRAWER_BLUR_CAPABILITY
        DRAWER_IDLE -> DRAWER_IDLE_CAPABILITY
        CAROUSEL_IDLE -> CAROUSEL_IDLE_CAPABILITY
        MAML_TICKER_IDLE -> MAML_TICKER_IDLE_CAPABILITY
        PAD_DOCK -> {
          val header = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN)
          val options = header.getInt(12)
          val zone = header.getInt(16)
          if (!PadDockOptions.isValidTriggerZone(zone) || !PadDockOptions.isValid(options)) return reject("native Pad Dock options invalid")
          val supported = if (capabilities and PAD_DOCK_FLOATING_CAPABILITY == 0) {
            options and PadDockOptions.FLOATING_BIT.inv()
          } else options
          val supportedZone = if (capabilities and PAD_DOCK_FLOATING_CAPABILITY == 0 ||
            legacyPadDockStripMask and LEGACY_STRIP_TRIGGER_ZONE != 0) 0 else zone
          padOptions = PadDockWireState(applyPadDockLegacyStripMask(supported, legacyPadDockStripMask), supportedZone)
          if (padOptions.options != options || supportedZone != zone) outgoing = padDockRequest(padOptions.options, supportedZone)
          PAD_DOCK_CAPABILITY
        }
        PAD_RECENTS -> PAD_RECENTS_CAPABILITY
        SMALL_FOLDER_SCALE -> {
          val pct = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(3 * Int.SIZE_BYTES)
          if (!SmallFolderScaleOptions.isValid(pct)) return reject("native small folder scale invalid")
          SMALL_FOLDER_SCALE_CAPABILITY
        }
        DRAWER_BACKGROUND -> {
          val options = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(3 * Int.SIZE_BYTES)
          if (!DrawerBackgroundOptions.isValid(options)) return reject("native drawer background options invalid")
          DRAWER_BACKGROUND_CAPABILITY
        }
        MAML_HD_SCALE -> {
          val mode = ByteBuffer.wrap(request).order(ByteOrder.LITTLE_ENDIAN).getInt(3 * Int.SIZE_BYTES)
          if (!MamlHdScaleOptions.isValid(mode)) return reject("native MAML HD scale mode invalid")
          MAML_HD_SCALE_CAPABILITY
        }
        SEARCH_CAPSULE -> SEARCH_CAPSULE_CAPABILITY
        else -> return reject("native request opcode unsupported")
      }
    }
    if (!isCurrentTarget()) return reject("launcher changed before policy publication")
    onGreeting(capabilities)
    if (capabilities and requiredCapability != requiredCapability) {
      onUnsupportedCapability()
      return reject(if (requiredCapability == PERSISTENT_CHANNEL_CAPABILITY) "native persistent channel capability unavailable"
      else if (requiredCapability == MONET_CAPABILITY) NativeRuntimeDiagnostic.MONET_CAPABILITY_UNAVAILABLE
      else if (requiredCapability == LAUNCHER_LABELS_CAPABILITY) "native launcher labels capability unavailable"
      else if (requiredCapability == DOCK_GLASS_CAPABILITY) "native Dock glass capability unavailable"
      else if (requiredCapability and DOCK_HORIZONTAL_PADDING_CAPABILITY != 0 &&
        capabilities and DOCK_HORIZONTAL_PADDING_CAPABILITY == 0) "native Dock horizontal padding capability unavailable"
      else if (requiredCapability and DOCK_LAYOUT_CAPABILITY != 0) "native Dock layout capability unavailable"
      else if (requiredCapability == LAUNCHER_GLASS_CAPABILITY) "native launcher glass capability unavailable"
      else if (requiredCapability and LAUNCHER_GLASS_PAIR_CAPABILITY != 0) "native independent glass capability unavailable"
      else if (requiredCapability == ICON_DIMMING_CAPABILITY) "native icon dimming capability unavailable"
      else if (requiredCapability == MAML_ZIP_SHARE_CAPABILITY) "native MAML ZIP share capability unavailable"
      else if (requiredCapability == MAML_ZIP_RELEASE_CAPABILITY) "native MAML ZIP release capability unavailable"
      else if (requiredCapability == BG_THREAD_PRIORITY_CAPABILITY) "native background thread priority capability unavailable"
      else if (requiredCapability == FOLDER_BLUR_CAPABILITY) "native folder blur capability unavailable"
      else if (requiredCapability == DRAWER_BLUR_CAPABILITY) "native drawer blur capability unavailable"
      else if (requiredCapability == DRAWER_IDLE_CAPABILITY) "native drawer idle capability unavailable"
      else if (requiredCapability == CAROUSEL_IDLE_CAPABILITY) "native carousel idle capability unavailable"
      else if (requiredCapability == MAML_TICKER_IDLE_CAPABILITY) "native MAML ticker idle capability unavailable"
      else if (requiredCapability == PAD_DOCK_CAPABILITY) "native Pad Dock capability unavailable"
      else if (requiredCapability == PAD_RECENTS_CAPABILITY) "native Pad Recents capability unavailable"
      else if (requiredCapability == SMALL_FOLDER_SCALE_CAPABILITY) "native small folder scale capability unavailable"
      else if (requiredCapability == DRAWER_BACKGROUND_CAPABILITY) "native drawer background capability unavailable"
      else if (requiredCapability == MAML_HD_SCALE_CAPABILITY) "native MAML HD scale capability unavailable"
      else if (requiredCapability == SEARCH_CAPSULE_CAPABILITY) "native search capsule capability unavailable"
      else "native theme materials capability unavailable")
    }
    val command = outgoing ?: return true
    beforeIo()
    onWriteAttempt()
    output.write(command)
    beforeIo()
    output.flush()
    val ack = readWords(input, 3, beforeIo)
    if (ack[0] != MAGIC || ack[1] != VERSION) return reject("native policy ACK identity mismatch")
    if (ack[2] == 1 && padOptions != null) {
      val nextMask = nextPadDockLegacyStripMask(padOptions.options, legacyPadDockStripMask, padOptions.triggerZone)
      if (nextMask != 0) {
        // Older launchers close the channel after rejecting newer option bits (bit 14 or bits 12..13);
        // retire and reconnect with the next downgraded mask.
        if (isCurrentTarget()) throw LegacyPadDockOptionsRejectedException(nextMask)
        return reject("launcher changed after policy rejection")
      }
    }
    if (ack[2] != 0) return reject("native policy rejected: status=${ack[2]}")
    // The lease can be retired or its foreground user replaced while the native side ACKs.
    // Keep this check in the protocol so callers cannot treat that ACK as a current publication.
    if (!isCurrentTarget()) return reject("launcher changed after policy ACK")
    if (padOptions != null) onEffectivePadDockOptions(padOptions)
    return true
  }

  fun confirmCapabilities(
    input: InputStream,
    output: OutputStream,
    capabilities: Int,
    beforeIo: () -> Unit,
    isCurrentTarget: () -> Boolean,
  ) {
    if (!LauncherRuntimeCapabilities.isValid(capabilities) ||
      capabilities and PERSISTENT_CHANNEL_CAPABILITY == 0 || !isCurrentTarget()
    ) throw IOException("stale persistent launcher")
    beforeIo()
    output.write(header(0x50494e47, capabilities, 0, 0).array())
    beforeIo()
    output.flush()
    val ack = readWords(input, 3, beforeIo)
    if (ack[0] != MAGIC || ack[1] != VERSION || ack[2] != 0) throw IOException("capabilities changed")
  }

  internal fun applyPadDockLegacyStripMask(options: Int, stripMask: Int): Int {
    var result = if ((stripMask and PadDockOptions.EMPTY_FALLBACK_BIT) != 0) {
      PadDockOptions.stripEmptyFallback(options)
    } else options
    if ((stripMask and PadDockOptions.RECENT_HIGH_MASK) != 0) {
      result = PadDockOptions.clampLegacyRecent(result)
    }
    return result
  }

  internal fun nextPadDockLegacyStripMask(sentOptions: Int, currentStripMask: Int, triggerZone: Int = 0): Int {
    if (triggerZone != 0 && currentStripMask and LEGACY_STRIP_TRIGGER_ZONE == 0) {
      return currentStripMask or LEGACY_STRIP_TRIGGER_ZONE
    }
    if ((currentStripMask and PadDockOptions.EMPTY_FALLBACK_BIT) == 0 &&
      (sentOptions and PadDockOptions.EMPTY_FALLBACK_BIT) != 0
    ) {
      return currentStripMask or PadDockOptions.EMPTY_FALLBACK_BIT
    }
    if ((currentStripMask and PadDockOptions.RECENT_HIGH_MASK) == 0 &&
      (sentOptions and PadDockOptions.RECENT_HIGH_MASK) != 0
    ) {
      return currentStripMask or PadDockOptions.EMPTY_FALLBACK_BIT or PadDockOptions.RECENT_HIGH_MASK
    }
    return 0
  }

  private fun header(
    flags: Int,
    foreground: Int,
    background: Int,
    count: Int,
    entryBytes: Int = 0,
  ): ByteBuffer = ByteBuffer.allocate(6 * Int.SIZE_BYTES + entryBytes)
    .order(ByteOrder.LITTLE_ENDIAN)
    .putInt(MAGIC).putInt(VERSION).putInt(flags)
    .putInt(foreground).putInt(background).putInt(count)

  private fun readWords(input: InputStream, count: Int, beforeIo: () -> Unit, greeting: Boolean = false): IntArray {
    val bytes = ByteArray(count * Int.SIZE_BYTES)
    var offset = 0
    while (offset < bytes.size) {
      beforeIo()
      val read = input.read(bytes, offset, bytes.size - offset)
      if (read < 0 && offset == 0 && greeting) throw PeerClosedBeforeGreeting()
      if (read <= 0) throw EOFException("Incomplete Monet response")
      offset += read
    }
    val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    return IntArray(count) { buffer.int }
  }
}
