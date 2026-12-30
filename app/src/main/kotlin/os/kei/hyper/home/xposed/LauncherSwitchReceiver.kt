package os.kei.hyper.home.xposed

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.LauncherSwitchHandoffs
import os.kei.hyper.home.data.MAX_LAUNCHER_APK_BYTES
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.OpenMiuiHomeSupport
import os.kei.hyper.home.status.LauncherSwitchFailure
import os.kei.hyper.home.status.LauncherSwitchPhase
import os.kei.hyper.home.status.LauncherSwitchProtocol
import os.kei.hyper.home.status.RuntimeStatusInbox

/**
 * `system_server` receiver executing user-initiated hot switches of `com.miui.home` via
 * `PackageInstaller.Session` (never `uninstall(flags=0)`, so `/data/data/com.miui.home` is
 * never destroyed) with single-pass streaming SHA-256 verification and API 102 hot-reload safety.
 */
internal class LauncherSwitchReceiver(
  private val runActive: (() -> Unit) -> Unit,
  private val onLauncherSwitched: () -> Unit,
  private val onLog: (Int, String) -> Unit,
  private val onFailure: (Throwable) -> Unit,
) {
  companion object {
    private const val EXTRA_SESSION_ID = "keihome_session_id"
    private const val EXTRA_STATUS_LEGACY = "android.content.pm.extra.LEGACY_STATUS"
  }

  private enum class SwitchPhase {
    PREPARING,
    COMMITTED,
    FINISHED,
  }

  private data class Registration(val context: Context, val handler: Handler, val epoch: Long)

  private data class ReceiverBundle(
    val commandReceiver: BroadcastReceiver,
    val statusReceiver: BroadcastReceiver,
    val statusAction: String,
    val context: Context,
  )

  private data class ActiveSwitch(
    val requestId: String,
    val startedAtElapsed: Long,
    var phase: SwitchPhase = SwitchPhase.PREPARING,
    var reportedPhase: LauncherSwitchPhase = LauncherSwitchPhase.PREPARING,
    var reportedPercent: Int = 0,
    var sessionId: Int = -1,
    var pendingIntent: PendingIntent? = null,
    var worker: Thread? = null,
  )

  private val stateLock = Any()
  private val epoch = AtomicLong()
  private var activeSwitch: ActiveSwitch? = null
  private var activeWorker: Thread? = null
  private var activeContext: Context? = null
  private var activeStatusAction: String? = null
  private var workerSeq = 0

  private val monitor = RestartableMonitor<Registration>(::createWorker, onFailure)

  @Synchronized fun start(context: Context, handler: Handler) {
    monitor.start(Registration(context, handler, epoch.get()))
  }

  @Synchronized fun stop() {
    epoch.incrementAndGet()
    val (workerToInterrupt, pendingToCancel, sessionToAbandon, ctx) = synchronized(stateLock) {
      val current = activeSwitch
      activeSwitch = null
      val pi = current?.pendingIntent
      var abandonId = -1
      if (current != null) {
        current.pendingIntent = null
        if (current.phase == SwitchPhase.PREPARING) {
          abandonId = current.sessionId
          current.phase = SwitchPhase.FINISHED
        }
      }
      val worker = activeWorker
      Quad(worker, pi, abandonId, activeContext)
    }
    val _ = runCatching { pendingToCancel?.cancel() }
    workerToInterrupt?.interrupt()
    if (sessionToAbandon > 0 && ctx != null) {
      val _ = runCatching { ctx.packageManager.packageInstaller.abandonSession(sessionToAbandon) }
    }
    monitor.stop()
  }

  private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

  fun awaitStopped(deadlineNanos: Long): Boolean {
    val monitorStopped = monitor.awaitStopped(deadlineNanos)
    val worker = synchronized(stateLock) { activeWorker }
    if (worker != null && worker.isAlive) {
      worker.interrupt()
      val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime())
      if (remainingMs > 0L) {
        val _ = runCatching { worker.join(remainingMs) }
      }
    }
    val workerStopped = synchronized(stateLock) { activeWorker?.isAlive != true }
    return monitorStopped && workerStopped
  }

  private fun createWorker(reg: Registration): MonitorWorker {
    val generationAction = "${BuildConfig.APPLICATION_ID}.LAUNCHER_SWITCH_STATUS.${UUID.randomUUID()}"
    lateinit var registration: FrameworkManagerRegistrationWorker<ReceiverBundle>
    fun accepting(): Boolean = epoch.get() == reg.epoch && registration.accepting

    val commandReceiver = object : BroadcastReceiver() {
      override fun onReceive(recvContext: Context, intent: Intent) {
        if (!accepting() || !isOrderedBroadcast || intent.action != LauncherSwitchProtocol.ACTION) return
        handleCommand(recvContext, intent, this, ::accepting)
      }
    }
    val statusReceiver = object : BroadcastReceiver() {
      override fun onReceive(recvContext: Context, intent: Intent) {
        if (!accepting() || intent.action != generationAction) return
        runActive {
          if (!accepting()) return@runActive
          handleInstallerStatus(recvContext, intent)
        }
      }
    }
    val bundle = ReceiverBundle(commandReceiver, statusReceiver, generationAction, reg.context)
    registration = FrameworkManagerRegistrationWorker(
      token = bundle,
      register = { b ->
        synchronized(stateLock) {
          activeContext = b.context
          activeStatusAction = b.statusAction
        }
        b.context.registerReceiver(
          b.statusReceiver,
          IntentFilter(b.statusAction),
          null,
          reg.handler,
          Context.RECEIVER_NOT_EXPORTED,
        )
        try {
          b.context.registerReceiver(
            b.commandReceiver,
            IntentFilter(LauncherSwitchProtocol.ACTION),
            LauncherSwitchProtocol.PERMISSION,
            reg.handler,
            Context.RECEIVER_EXPORTED,
          )
        } catch (failure: Throwable) {
          val _ = runCatching { b.context.unregisterReceiver(b.statusReceiver) }
          throw failure
        }
      },
      unregister = { b ->
        var firstError: Throwable? = null
        try {
          b.context.unregisterReceiver(b.commandReceiver)
        } catch (t: Throwable) {
          if (t !is IllegalArgumentException) firstError = t
        }
        try {
          b.context.unregisterReceiver(b.statusReceiver)
        } catch (t: Throwable) {
          if (t !is IllegalArgumentException && firstError == null) firstError = t
        }
        synchronized(stateLock) {
          if (activeStatusAction == b.statusAction) {
            activeStatusAction = null
            activeContext = null
          }
        }
        firstError?.let { throw it }
      },
      onFailure = onFailure,
      threadName = "KeiHomeLauncherSwitchReg",
    )
    return registration
  }

  private fun handleCommand(
    context: Context,
    intent: Intent,
    receiver: BroadcastReceiver,
    accepting: () -> Boolean,
  ) {
    try {
      val expectedUid = context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0)
      if (receiver.sentFromPackage != BuildConfig.APPLICATION_ID || receiver.sentFromUid != expectedUid) return
      val op = intent.getIntExtra(LauncherSwitchProtocol.EXTRA_OP, 0)
      val deadline = intent.getLongExtra(LauncherSwitchProtocol.EXTRA_DEADLINE, 0L)
      if (!LauncherSwitchProtocol.validBroadcast(op, deadline, SystemClock.elapsedRealtime())) return
      runActive {
        if (!accepting()) return@runActive
        val token = Binder.clearCallingIdentity()
        try {
          when (op) {
            LauncherSwitchProtocol.OP_QUERY_SWITCH_STATE -> replyServerState(context, receiver)
            LauncherSwitchProtocol.OP_INSTALL_HANDOFF_APK -> acceptHandoffInstall(context, intent, receiver, accepting)
            LauncherSwitchProtocol.OP_INSTALL_FACTORY_STOCK -> acceptFactoryInstall(context, intent, receiver, accepting)
          }
        } finally {
          Binder.restoreCallingIdentity(token)
        }
      }
    } catch (failure: Throwable) {
      receiver.resultCode = LauncherSwitchProtocol.RESULT_REJECTED
      receiver.setResultExtras(Bundle().apply {
        putString(LauncherSwitchProtocol.EXTRA_FAILURE, LauncherSwitchFailure.UNKNOWN.name)
        putString(LauncherSwitchProtocol.EXTRA_STATUS_MESSAGE, failure.javaClass.simpleName)
      })
      onFailure(failure)
    }
  }

  private fun replyServerState(context: Context, receiver: BroadcastReceiver) {
    val inFlight = currentInFlight(context)
    val pm = context.packageManager
    val factoryPkg = OpenMiuiHomeSupport.readFactoryPackageInfo(pm)
    val factoryApp = factoryPkg?.applicationInfo
    val factoryIsOpen = OpenMiuiHomeSupport.isFactoryPackageOpenMiuiHome(pm, factoryPkg)
    val activeIsOpen = OpenMiuiHomeSupport.isInstalledOpenMiuiHome(pm)
    val hasSecondaryFullUsers = OpenMiuiHomeSupport.hasSecondaryFullUsers(context)
    receiver.resultCode = LauncherSwitchProtocol.RESULT_OK
    receiver.setResultExtras(Bundle().apply {
      putBoolean(LauncherSwitchProtocol.EXTRA_IN_FLIGHT, inFlight != null)
      inFlight?.requestId?.let { putString(LauncherSwitchProtocol.EXTRA_REQUEST_ID, it) }
      inFlight?.let {
        putString(LauncherSwitchProtocol.EXTRA_PHASE, it.reportedPhase.wire)
        putInt(LauncherSwitchProtocol.EXTRA_PROGRESS, it.reportedPercent)
      }
      factoryIsOpen?.let { putBoolean(LauncherSwitchProtocol.EXTRA_FACTORY_IS_OPEN, it) }
      factoryPkg?.versionName?.trim()?.takeIf(String::isNotEmpty)?.let {
        putString(LauncherSwitchProtocol.EXTRA_FACTORY_VERSION_NAME, it)
      }
      factoryPkg?.longVersionCode?.let { putLong(LauncherSwitchProtocol.EXTRA_FACTORY_VERSION_CODE, it) }
      putBoolean(LauncherSwitchProtocol.EXTRA_FACTORY_HAS_SPLITS, !factoryApp?.splitSourceDirs.isNullOrEmpty())
      putBoolean(LauncherSwitchProtocol.EXTRA_ACTIVE_IS_OPEN, activeIsOpen)
      putBoolean(LauncherSwitchProtocol.EXTRA_HAS_SECONDARY_FULL_USERS, hasSecondaryFullUsers)
    })
  }

  private fun acceptHandoffInstall(
    context: Context,
    intent: Intent,
    receiver: BroadcastReceiver,
    accepting: () -> Boolean,
  ) {
    if (currentUserId() != 0) {
      reject(receiver, LauncherSwitchFailure.MULTI_USER_BLOCKED)
      return
    }
    val requestId = intent.getStringExtra(LauncherSwitchProtocol.EXTRA_REQUEST_ID)?.takeIf(String::isNotEmpty)
    val handoffToken = intent.getStringExtra(LauncherSwitchProtocol.EXTRA_TOKEN)
      ?.takeIf(LauncherSwitchHandoffs::validToken)
    val expectedSha = intent.getStringExtra(LauncherSwitchProtocol.EXTRA_EXPECTED_SHA256)
      ?.lowercase()?.takeIf { it.length == 64 }
    val expectedSize = intent.getLongExtra(LauncherSwitchProtocol.EXTRA_EXPECTED_SIZE, -1L)
    val allowDowngrade = intent.getBooleanExtra(LauncherSwitchProtocol.EXTRA_ALLOW_DOWNGRADE, true)
    if (requestId == null || handoffToken == null || expectedSha == null ||
      expectedSize !in 1L..MAX_LAUNCHER_APK_BYTES
    ) {
      reject(receiver, LauncherSwitchFailure.UNKNOWN, "invalid_args")
      return
    }
    val started = claimAndLaunchSwitch(context, requestId, accepting) { entry ->
      val uri = Uri.Builder()
        .scheme("content")
        .authority(RuntimeStatusInbox.AUTHORITY)
        .appendPath(LauncherSwitchProtocol.PATH_APK)
        .appendPath(handoffToken)
        .build()
      val pfd = context.contentResolver.openFileDescriptor(uri, "r")
        ?: throw SwitchFailedException(LauncherSwitchFailure.UNKNOWN, "handoff_open_failed")
      pfd.use { descriptor ->
        FileInputStream(descriptor.fileDescriptor).use { input ->
          streamAndCommitSession(
            context = context,
            entry = entry,
            input = input,
            expectedSize = expectedSize,
            expectedSha256 = expectedSha,
            allowDowngrade = allowDowngrade,
            accepting = accepting,
          )
        }
      }
    }
    if (!started) {
      reject(receiver, LauncherSwitchFailure.BUSY)
      return
    }
    receiver.resultCode = LauncherSwitchProtocol.RESULT_ACCEPTED
  }

  private fun acceptFactoryInstall(
    context: Context,
    intent: Intent,
    receiver: BroadcastReceiver,
    accepting: () -> Boolean,
  ) {
    if (currentUserId() != 0) {
      reject(receiver, LauncherSwitchFailure.MULTI_USER_BLOCKED)
      return
    }
    val requestId = intent.getStringExtra(LauncherSwitchProtocol.EXTRA_REQUEST_ID)?.takeIf(String::isNotEmpty)
    val allowDowngrade = intent.getBooleanExtra(LauncherSwitchProtocol.EXTRA_ALLOW_DOWNGRADE, true)
    if (requestId == null) {
      reject(receiver, LauncherSwitchFailure.UNKNOWN, "invalid_args")
      return
    }
    val pm = context.packageManager
    val factoryPkg = OpenMiuiHomeSupport.readFactoryPackageInfo(pm)
    if (OpenMiuiHomeSupport.isFactoryPackageOpenMiuiHome(pm, factoryPkg) == true) {
      reject(receiver, LauncherSwitchFailure.SYSTEM_OVERLAY_BLOCKED)
      return
    }
    val factoryApp = factoryPkg?.applicationInfo
    if (factoryApp == null) {
      reject(receiver, LauncherSwitchFailure.UNKNOWN, "factory_missing")
      return
    }
    if (!factoryApp.splitSourceDirs.isNullOrEmpty()) {
      reject(receiver, LauncherSwitchFailure.SPLIT_APK_UNSUPPORTED)
      return
    }
    val sourceFile = factoryApp.sourceDir?.let(::File)?.takeIf { it.isFile && it.canRead() }
    if (sourceFile == null) {
      reject(receiver, LauncherSwitchFailure.UNKNOWN, "factory_unreadable")
      return
    }
    val size = sourceFile.length()
    if (size !in 1L..MAX_LAUNCHER_APK_BYTES) {
      reject(receiver, LauncherSwitchFailure.UNKNOWN, "factory_invalid_size")
      return
    }
    val started = claimAndLaunchSwitch(context, requestId, accepting) { entry ->
      FileInputStream(sourceFile).use { input ->
        streamAndCommitSession(
          context = context,
          entry = entry,
          input = input,
          expectedSize = size,
          expectedSha256 = null,
          allowDowngrade = allowDowngrade,
          accepting = accepting,
        )
      }
    }
    if (!started) {
      reject(receiver, LauncherSwitchFailure.BUSY)
      return
    }
    receiver.resultCode = LauncherSwitchProtocol.RESULT_ACCEPTED
  }

  private fun currentInFlight(context: Context): ActiveSwitch? {
    val now = SystemClock.elapsedRealtime()
    val candidate = synchronized(stateLock) { activeSwitch } ?: return null
    val elapsed = now - candidate.startedAtElapsed
    if (elapsed < LauncherSwitchProtocol.INSTALL_TIMEOUT_MS) return candidate
    // Keep committed sessions visible while PackageInstaller still reports them active (up to 2x timeout hard cap).
    if (candidate.phase == SwitchPhase.COMMITTED &&
      candidate.sessionId > 0 &&
      elapsed < LauncherSwitchProtocol.INSTALL_TIMEOUT_MS * 2L
    ) {
      val stillActive = runCatching {
        context.packageManager.packageInstaller.getSessionInfo(candidate.sessionId) != null
      }.getOrDefault(false)
      if (stillActive) return candidate
    }
    var expiredPending: PendingIntent? = null
    var expiredWorker: Thread? = null
    var expiredSessionId = -1
    val live = synchronized(stateLock) {
      val existing = activeSwitch
      if (existing === candidate) {
        activeSwitch = null
        expiredPending = existing.pendingIntent
        existing.pendingIntent = null
        expiredWorker = existing.worker
        if (existing.phase == SwitchPhase.PREPARING) {
          existing.phase = SwitchPhase.FINISHED
          expiredSessionId = existing.sessionId
        }
        null
      } else {
        existing
      }
    }
    // Perform cancellation/IPC outside stateLock.
    if (expiredPending != null) {
      val _ = runCatching { expiredPending.cancel() }
    }
    expiredWorker?.interrupt()
    if (expiredSessionId > 0) {
      val _ = runCatching { context.packageManager.packageInstaller.abandonSession(expiredSessionId) }
    }
    return live
  }

  private fun claimAndLaunchSwitch(
    context: Context,
    requestId: String,
    accepting: () -> Boolean,
    block: (ActiveSwitch) -> Unit,
  ): Boolean {
    // Prune any expired switch before claiming under lock.
    currentInFlight(context)
    val workerToStart: Thread
    synchronized(stateLock) {
      if (!accepting() || activeSwitch != null || activeWorker?.isAlive == true) return false
      val entry = ActiveSwitch(requestId, SystemClock.elapsedRealtime())
      val threadName = "KeiHomeLauncherSwitch-${++workerSeq}"
      val worker = Thread({
        val token = Binder.clearCallingIdentity()
        try {
          if (!accepting()) return@Thread
          block(entry)
        } catch (_: InterruptedException) {
          cleanupUncommitted(context, entry)
        } catch (failure: SwitchFailedException) {
          cleanupUncommitted(context, entry)
          if (accepting()) {
            deliverDone(
              context = context,
              requestId = entry.requestId,
              ok = false,
              failure = failure.failure,
              message = failure.detail,
            )
          }
        } catch (failure: Throwable) {
          cleanupUncommitted(context, entry)
          onFailure(failure)
          if (accepting()) {
            deliverDone(
              context = context,
              requestId = entry.requestId,
              ok = false,
              failure = LauncherSwitchFailure.UNKNOWN,
              message = failure.message ?: failure.javaClass.simpleName,
            )
          }
        } finally {
          synchronized(stateLock) {
            if (activeWorker === Thread.currentThread()) activeWorker = null
          }
          Binder.restoreCallingIdentity(token)
        }
      }, threadName).apply {
        isDaemon = true
        contextClassLoader = ClassLoader.getSystemClassLoader()
      }
      entry.worker = worker
      activeSwitch = entry
      activeWorker = worker
      workerToStart = worker
    }
    workerToStart.start()
    return true
  }

  private fun streamAndCommitSession(
    context: Context,
    entry: ActiveSwitch,
    input: InputStream,
    expectedSize: Long,
    expectedSha256: String?,
    allowDowngrade: Boolean,
    accepting: () -> Boolean,
  ) {
    val statusAction = synchronized(stateLock) { activeStatusAction }
      ?: throw SwitchFailedException(LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE, "status_receiver_stopped")
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
      setAppPackageName(MIUI_HOME_PACKAGE)
      setSize(expectedSize)
      val _ = runCatching { setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED) }
      applyHiddenInstallFlags(this, allowDowngrade)
    }
    val sessionId = installer.createSession(params)
    synchronized(stateLock) { entry.sessionId = sessionId }
    installer.openSession(sessionId).use { session ->
      val digest = if (expectedSha256 != null) MessageDigest.getInstance("SHA-256") else null
      var written = 0L
      var lastReportedPercent = -1
      val buffer = ByteArray(64 * 1024)
      updateAndDeliverProgress(context, entry, LauncherSwitchPhase.STREAMING, 0)
      lastReportedPercent = 0
      session.openWrite("base.apk", 0L, expectedSize).use { out ->
        while (true) {
          if (!accepting() || Thread.currentThread().isInterrupted) {
            throw InterruptedException("Launcher switch interrupted before commit")
          }
          val read = input.read(buffer)
          if (read < 0) break
          if (read == 0) continue
          written += read
          if (written > MAX_LAUNCHER_APK_BYTES || written > expectedSize) {
            throw SwitchFailedException(LauncherSwitchFailure.HASH_MISMATCH, "size_exceeded")
          }
          digest?.update(buffer, 0, read)
          out.write(buffer, 0, read)
          val pct = ((written * 95L) / expectedSize).toInt().coerceIn(0, 95)
          if (pct - lastReportedPercent >= 15) {
            lastReportedPercent = pct
            updateAndDeliverProgress(context, entry, LauncherSwitchPhase.STREAMING, pct)
          }
        }
        if (written != expectedSize) {
          throw SwitchFailedException(LauncherSwitchFailure.HASH_MISMATCH, "size_mismatch")
        }
        if (digest != null) {
          val actualHex = digest.digest().joinToString("") { "%02x".format(it) }
          if (actualHex != expectedSha256) {
            throw SwitchFailedException(LauncherSwitchFailure.HASH_MISMATCH, "sha256_mismatch")
          }
        }
        session.fsync(out)
      }
      updateAndDeliverProgress(context, entry, LauncherSwitchPhase.COMMITTING, 100)
      val statusIntent = Intent(statusAction)
        .setPackage("android")
        .putExtra(LauncherSwitchProtocol.EXTRA_REQUEST_ID, entry.requestId)
        .putExtra(EXTRA_SESSION_ID, sessionId)
      val pendingIntent = PendingIntent.getBroadcast(
        context,
        sessionId,
        statusIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
      )
      val allowedToCommit = synchronized(stateLock) {
        if (!accepting() || activeSwitch !== entry || entry.phase != SwitchPhase.PREPARING ||
          Thread.currentThread().isInterrupted
        ) {
          false
        } else {
          entry.pendingIntent = pendingIntent
          entry.phase = SwitchPhase.COMMITTED
          true
        }
      }
      if (!allowedToCommit) {
        val _ = runCatching { pendingIntent.cancel() }
        throw InterruptedException("Launcher switch aborted before commit")
      }
      onLog(Log.INFO, "Committing launcher switch session=$sessionId request=${entry.requestId} size=$written")
      try {
        session.commit(pendingIntent.intentSender)
      } catch (failure: Throwable) {
        synchronized(stateLock) {
          if (activeSwitch === entry) {
            entry.phase = SwitchPhase.PREPARING
          }
        }
        throw failure
      }
    }
  }

  private fun cleanupUncommitted(context: Context, entry: ActiveSwitch) {
    val (sessionToAbandon, piToCancel) = synchronized(stateLock) {
      val stillUncommitted = entry.phase == SwitchPhase.PREPARING
      val sid = if (stillUncommitted) entry.sessionId else -1
      val pi = if (stillUncommitted) entry.pendingIntent else null
      if (stillUncommitted) {
        entry.pendingIntent = null
        entry.phase = SwitchPhase.FINISHED
      }
      if (activeSwitch === entry && stillUncommitted) {
        activeSwitch = null
      }
      sid to pi
    }
    if (piToCancel != null) {
      val _ = runCatching { piToCancel.cancel() }
    }
    if (sessionToAbandon > 0) {
      val _ = runCatching { context.packageManager.packageInstaller.abandonSession(sessionToAbandon) }
    }
  }

  private fun handleInstallerStatus(context: Context, intent: Intent) {
    val requestId = intent.getStringExtra(LauncherSwitchProtocol.EXTRA_REQUEST_ID) ?: return
    val (current, piToCancel) = synchronized(stateLock) {
      val found = activeSwitch?.takeIf { it.requestId == requestId } ?: return
      activeSwitch = null
      found.phase = SwitchPhase.FINISHED
      val pi = found.pendingIntent
      found.pendingIntent = null
      found to pi
    }
    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    val legacyStatus = intent.getIntExtra(EXTRA_STATUS_LEGACY, 0)
    val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
    val sessionId = intent.getIntExtra(EXTRA_SESSION_ID, current.sessionId)
    val token = Binder.clearCallingIdentity()
    try {
      if (piToCancel != null) {
        val _ = runCatching { piToCancel.cancel() }
      }
      if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
        if (sessionId > 0) {
          val _ = runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
        }
        onLog(Log.WARN, "Launcher switch required user action; abandoned session=$sessionId")
        deliverDone(
          context = context,
          requestId = requestId,
          ok = false,
          failure = LauncherSwitchFailure.USER_ACTION_REQUIRED,
          installerStatus = status,
          legacyStatus = legacyStatus,
          message = message,
        )
        return
      }
      if (status == PackageInstaller.STATUS_SUCCESS) {
        onLog(Log.INFO, "Launcher switch succeeded request=$requestId")
        NativeMonetSocketBroker.invalidateChannelForLauncherChange()
        val _ = runCatching { onLauncherSwitched() }
        deliverDone(
          context = context,
          requestId = requestId,
          ok = true,
          installerStatus = status,
          legacyStatus = legacyStatus,
          message = message,
        )
      } else {
        val failure = LauncherSwitchProtocol.classifyInstallerFailure(status, legacyStatus, message)
        onLog(Log.WARN, "Launcher switch failed request=$requestId status=$status legacy=$legacyStatus msg=$message")
        deliverDone(
          context = context,
          requestId = requestId,
          ok = false,
          failure = failure,
          installerStatus = status,
          legacyStatus = legacyStatus,
          message = message,
        )
      }
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }

  private fun applyHiddenInstallFlags(params: PackageInstaller.SessionParams, allowDowngrade: Boolean) {
    if (allowDowngrade) {
      val _ = runCatching {
        PackageInstaller.SessionParams::class.java
          .getMethod("setRequestDowngrade", Boolean::class.javaPrimitiveType)
          .invoke(params, true)
      }
    }
    val _ = runCatching {
      val field = PackageInstaller.SessionParams::class.java.getField("installFlags")
      val current = field.getInt(params)
      field.setInt(params, LauncherSwitchProtocol.computeSessionInstallFlags(current, allowDowngrade))
    }
  }

  private fun updateAndDeliverProgress(
    context: Context,
    entry: ActiveSwitch,
    phase: LauncherSwitchPhase,
    percent: Int,
  ) {
    synchronized(stateLock) {
      entry.reportedPhase = phase
      entry.reportedPercent = percent
    }
    val _ = runCatching {
      val extras = Bundle().apply {
        putString(LauncherSwitchProtocol.EXTRA_REQUEST_ID, entry.requestId)
        putString(LauncherSwitchProtocol.EXTRA_PHASE, phase.wire)
        putInt(LauncherSwitchProtocol.EXTRA_PROGRESS, percent)
      }
      context.contentResolver.call(
        Uri.parse("content://${RuntimeStatusInbox.AUTHORITY}"),
        LauncherSwitchProtocol.PROVIDER_PROGRESS_METHOD,
        null,
        extras,
      )
    }
  }

  private fun deliverDone(
    context: Context,
    requestId: String,
    ok: Boolean,
    failure: LauncherSwitchFailure? = null,
    installerStatus: Int = 0,
    legacyStatus: Int = 0,
    message: String? = null,
  ) {
    val _ = runCatching {
      val extras = Bundle().apply {
        putString(LauncherSwitchProtocol.EXTRA_REQUEST_ID, requestId)
        putBoolean(LauncherSwitchProtocol.EXTRA_OK, ok)
        failure?.let { putString(LauncherSwitchProtocol.EXTRA_FAILURE, it.name) }
        putInt(LauncherSwitchProtocol.EXTRA_INSTALLER_STATUS, installerStatus)
        putInt(LauncherSwitchProtocol.EXTRA_LEGACY_STATUS, legacyStatus)
        message?.let { putString(LauncherSwitchProtocol.EXTRA_STATUS_MESSAGE, it) }
      }
      context.contentResolver.call(
        Uri.parse("content://${RuntimeStatusInbox.AUTHORITY}"),
        LauncherSwitchProtocol.PROVIDER_DONE_METHOD,
        null,
        extras,
      )
    }.onFailure { onLog(Log.WARN, "Could not deliver launcher switch receipt: ${it.javaClass.simpleName}") }
  }

  private fun reject(receiver: BroadcastReceiver, failure: LauncherSwitchFailure, message: String? = null) {
    receiver.resultCode = LauncherSwitchProtocol.RESULT_REJECTED
    receiver.setResultExtras(Bundle().apply {
      putString(LauncherSwitchProtocol.EXTRA_FAILURE, failure.name)
      message?.let { putString(LauncherSwitchProtocol.EXTRA_STATUS_MESSAGE, it) }
    })
  }

  private fun currentUserId(): Int = runCatching {
    Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null) as Int
  }.getOrDefault(-1)

  private class SwitchFailedException(
    val failure: LauncherSwitchFailure,
    val detail: String? = null,
  ) : RuntimeException(detail ?: failure.name)
}
