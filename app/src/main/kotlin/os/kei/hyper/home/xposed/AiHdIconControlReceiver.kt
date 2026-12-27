package os.kei.hyper.home.xposed

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.AiHdIconAssetProbe
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.status.AiHdIconProtocol
import os.kei.hyper.home.status.RuntimeStatusInbox

/**
 * Safely recycles ThemeManager's isolated `IMiuiModIcon` worker process
 * (`com.android.thememanager.aiicon`) without ever touching the main `com.android.thememanager`
 * process, and formats OEM `genAIHDIcon` return codes into structured diagnostic details.
 */
internal object AiHdIconWorkerRecovery {
  internal data class WorkerTarget(
    val processName: String,
    val uid: Int,
  )

  internal data class RecycleResult(
    val processName: String,
    val uid: Int,
    val killedPid: Int?,
  )

  internal fun isIsolatedWorkerProcess(
    processName: String?,
    hostPackage: String = ThemeIconImportRuntime.PACKAGE_NAME,
  ): Boolean {
    if (processName.isNullOrBlank() || processName == hostPackage) return false
    return processName.startsWith("$hostPackage.") || processName.startsWith("$hostPackage:")
  }

  internal fun summarizeBackfillFailure(
    failureCodes: Map<Int, Int>,
    firstException: String?,
    failedCount: Int,
  ): String? {
    if (failedCount <= 0) return null
    if (failureCodes.isEmpty()) {
      return firstException?.takeIf { it.isNotBlank() }
    }
    if (failureCodes.size == 1) {
      return when (val code = failureCodes.keys.single()) {
        -1 -> AiHdIconProtocol.DETAIL_SERVICE_UNINITIALIZED
        -2 -> AiHdIconProtocol.DETAIL_MODEL_INFERENCE_FAILED
        else -> "${AiHdIconProtocol.DETAIL_PREFIX_CODE}$code"
      }
    }
    val ordered = failureCodes.entries
      .sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenBy { it.key })
      .joinToString(",") { "${it.key}x${it.value}" }
    return "${AiHdIconProtocol.DETAIL_PREFIX_CODES}$ordered"
  }

  internal fun resolveIsolatedWorker(context: Context): WorkerTarget? = runCatching {
    val identity = Binder.clearCallingIdentity()
    try {
      val serviceInfo = context.packageManager.resolveService(
        Intent(AiHdIconSystemRuntime.MOD_ICON_SERVICE_ACTION)
          .setPackage(ThemeIconImportRuntime.PACKAGE_NAME),
        PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DIRECT_BOOT_UNAWARE.toLong()),
      )?.serviceInfo ?: return@runCatching null
      val processName = serviceInfo.processName
      if (!isIsolatedWorkerProcess(processName, ThemeIconImportRuntime.PACKAGE_NAME)) {
        return@runCatching null
      }
      WorkerTarget(processName = processName, uid = serviceInfo.applicationInfo.uid)
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
  }.getOrNull()

  internal fun recycleModIconWorker(
    context: Context,
    reason: String,
    onWarn: (String) -> Unit = {},
  ): RecycleResult? = runCatching {
    val identity = Binder.clearCallingIdentity()
    try {
      val target = resolveIsolatedWorker(context) ?: return@runCatching null
      val runningPid = findRunningProcessPid(context, target.processName, target.uid)
      if (runningPid == null) {
        return@runCatching RecycleResult(processName = target.processName, uid = target.uid, killedPid = null)
      }
      val killed = LauncherThemePoke.killProcess(target.processName, target.uid, reason)
      if (killed != true) {
        onWarn("Could not recycle ${target.processName} (pid=$runningPid): ActivityManagerInternal unavailable")
        return@runCatching null
      }
      RecycleResult(processName = target.processName, uid = target.uid, killedPid = runningPid)
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
  }.onFailure { failure ->
    onWarn("Failed to recycle AI HD icon worker: ${failure.javaClass.simpleName}: ${failure.message}")
  }.getOrNull()

  internal fun awaitProcessExited(
    context: Context,
    processName: String,
    uid: Int,
    oldPid: Int,
    timeoutMs: Long = 1_200L,
    accepting: () -> Boolean,
  ): Boolean {
    val deadline = SystemClock.elapsedRealtime() + timeoutMs
    while (accepting() && !Thread.currentThread().isInterrupted) {
      val currentPid = findRunningProcessPid(context, processName, uid)
      if (currentPid == null || currentPid != oldPid) return true
      val remaining = deadline - SystemClock.elapsedRealtime()
      if (remaining <= 0L) return false
      Thread.sleep(minOf(80L, remaining))
    }
    return false
  }

  private fun findRunningProcessPid(context: Context, processName: String, uid: Int): Int? = runCatching {
    val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching null
    am.runningAppProcesses?.firstOrNull { it.processName == processName && it.uid == uid }?.pid
  }.getOrNull()
}

/**
 * Signed ordered-broadcast controller hosted in `system_server` for AI HD Icon diagnostics,
 * backfill generation via `IMiuiModIcon`, deletion, `/data/system/theme/ai_icon` sync, and
 * batched third-party icon pack NPU upscaling via [ThemePcBridge].
 *
 * Long operations execute on a dedicated interruptible daemon thread with system `ClassLoader`
 * so `onHotReloading()` can drain and retire cleanly without blocking `launcherControl`'s handler.
 */
internal class AiHdIconControlReceiver(
  private val runActive: (() -> Unit) -> Unit,
  private val runtime: AiHdIconSystemRuntime,
  private val onNotifyIcon: (Context, String, Long?, () -> Boolean) -> Int,
  private val onNotifyLauncher: (Context, () -> Boolean) -> Int,
  private val onLog: (Int, String) -> Unit,
  private val onFailure: (Throwable) -> Unit,
) {
  private data class Registration(val context: Context, val handler: Handler, val epoch: Long)

  private val epoch = AtomicLong()
  private val workerLock = Any()
  private var activeWorker: Thread? = null
  @Volatile private var activeRegistration: Registration? = null
  private val lifecycle = RestartableMonitor<Registration>(::createWorker, onFailure)

  @Synchronized fun start(context: Context, handler: Handler) {
    val registration = Registration(context, handler, epoch.get())
    activeRegistration = registration
    lifecycle.start(registration)
    postServiceProbe(registration)
  }

  @Synchronized fun stop() {
    epoch.incrementAndGet()
    activeRegistration = null
    synchronized(workerLock) { activeWorker?.interrupt() }
    lifecycle.stop()
  }

  /** Requests an asynchronous service-availability probe on the lock-free control handler. */
  fun requestServiceProbe() {
    val registration = activeRegistration ?: return
    postServiceProbe(registration)
  }

  /** Requests an asynchronous recycle of the isolated `.aiicon` worker if idle. */
  fun requestWorkerRecycle(reason: String) {
    val registration = activeRegistration ?: return
    registration.handler.post {
      if (epoch.get() != registration.epoch) return@post
      val busy = synchronized(workerLock) { activeWorker?.isAlive == true }
      if (busy) return@post
      runActive {
        if (epoch.get() != registration.epoch) return@runActive
        val recycled = AiHdIconWorkerRecovery.recycleModIconWorker(
          context = registration.context,
          reason = reason,
          onWarn = { onLog(Log.WARN, it) },
        )
        if (recycled?.killedPid != null) {
          onLog(Log.INFO, "Recycled AI HD icon worker ${recycled.processName} (pid=${recycled.killedPid}): $reason")
        }
      }
    }
  }

  private fun postServiceProbe(registration: Registration) {
    registration.handler.post {
      if (epoch.get() != registration.epoch) return@post
      runActive {
        if (epoch.get() != registration.epoch) return@runActive
        runtime.ensureServiceAvailabilityProbed(registration.context)
      }
    }
  }

  fun awaitStopped(deadlineNanos: Long): Boolean {
    if (!lifecycle.awaitStopped(deadlineNanos)) return false
    val worker = synchronized(workerLock) { activeWorker } ?: return true
    val remainingMs = TimeUnit.NANOSECONDS.toMillis((deadlineNanos - System.nanoTime()).coerceAtLeast(0L))
    if (remainingMs <= 0L) return !worker.isAlive
    return try {
      worker.join(remainingMs)
      !worker.isAlive
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }
  }

  private fun createWorker(registration: Registration): MonitorWorker {
    lateinit var worker: FrameworkManagerRegistrationWorker<BroadcastReceiver>
    fun accepting(): Boolean = epoch.get() == registration.epoch && worker.accepting

    val receiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        if (!accepting() || intent.action != AiHdIconProtocol.ACTION || !isOrderedBroadcast) return
        try {
          val appUid = context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0)
          if (sentFromUid != appUid || sentFromPackage != BuildConfig.APPLICATION_ID) return
          val op = intent.getIntExtra(AiHdIconProtocol.EXTRA_OP, -1)
          val deadline = intent.getLongExtra(AiHdIconProtocol.EXTRA_DEADLINE, 0L)
          if (!AiHdIconProtocol.validBroadcast(op, deadline, SystemClock.elapsedRealtime())) return

          runActive {
            if (!accepting()) return@runActive
            when (op) {
              AiHdIconProtocol.OP_QUERY_STATUS -> handleQueryStatus(context, this)
              AiHdIconProtocol.OP_RESET_FEATURE_CACHE -> handleResetFeatureCache(context, intent, this)
              AiHdIconProtocol.OP_DELETE_APPS -> handleDeleteApps(context, intent, this, ::accepting)
              AiHdIconProtocol.OP_GENERATE_APPS -> dispatchAsync(context, intent, op, this, ::accepting)
              AiHdIconProtocol.OP_SYNC_SYSTEM_ICONS -> dispatchAsync(context, intent, op, this, ::accepting)
              AiHdIconProtocol.OP_UPSCALE_PACK_BATCH -> dispatchAsync(context, intent, op, this, ::accepting)
              AiHdIconProtocol.OP_QUERY_EXCLUSIONS -> dispatchAsync(context, intent, op, this, ::accepting)
            }
          }
        } catch (failure: Exception) {
          onFailure(failure)
        }
      }
    }

    worker = FrameworkManagerRegistrationWorker(
      token = receiver,
      register = {
        registration.context.registerReceiver(
          receiver,
          IntentFilter(AiHdIconProtocol.ACTION),
          AiHdIconProtocol.PERMISSION,
          registration.handler,
          Context.RECEIVER_EXPORTED,
        )
      },
      unregister = {
        try {
          registration.context.unregisterReceiver(it)
        } catch (failure: IllegalArgumentException) {
          if (failure.message?.startsWith("Receiver not registered:") != true) throw failure
        }
      },
      onFailure = onFailure,
    )
    return worker
  }

  private fun handleQueryStatus(context: Context, receiver: BroadcastReceiver) {
    val identity = Binder.clearCallingIdentity()
    try {
      val snapshot = runtime.probeEnvironment(context)
      receiver.resultCode = AiHdIconProtocol.RESULT_OK
      receiver.setResultExtras(Bundle().apply {
        putString(AiHdIconProtocol.RESULT_SNAPSHOT, snapshot.encode())
      })
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
  }

  private fun handleResetFeatureCache(context: Context, intent: Intent, receiver: BroadcastReceiver) {
    val identity = Binder.clearCallingIdentity()
    try {
      if (intent.hasExtra(AiHdIconProtocol.EXTRA_UNLOCK_REQUESTED)) {
        runtime.applyRequestedUnlock(intent.getBooleanExtra(AiHdIconProtocol.EXTRA_UNLOCK_REQUESTED, false))
      }
      runtime.resetIconCustomizerCache()
      val busy = synchronized(workerLock) { activeWorker?.isAlive == true }
      if (!busy) {
        val recycled = AiHdIconWorkerRecovery.recycleModIconWorker(
          context = context,
          reason = "KeiHome AI HD icon unlock state changed",
          onWarn = { onLog(Log.WARN, it) },
        )
        if (recycled?.killedPid != null) {
          onLog(
            Log.INFO,
            "Recycled AI HD icon worker ${recycled.processName} (pid=${recycled.killedPid}) after feature cache reset",
          )
        }
      }
      receiver.resultCode = AiHdIconProtocol.RESULT_OK
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
  }

  private fun handleDeleteApps(
    context: Context,
    intent: Intent,
    receiver: BroadcastReceiver,
    accepting: () -> Boolean,
  ) {
    val clearAll = intent.getBooleanExtra(AiHdIconProtocol.EXTRA_CLEAR_ALL, false)
    val requested = intent.getStringArrayListExtra(AiHdIconProtocol.EXTRA_PACKAGES).orEmpty()
      .filter { NavigationBackdropPreferences.validPackage(it) }
    val identity = Binder.clearCallingIdentity()
    try {
      var deleted = 0
      var failed = 0
      val deletedPackages = ArrayList<String>()
      val dir = File(AiHdIconEnvironmentSnapshot.AI_ICON_DIR)
      val targets = if (clearAll) {
        dir.listFiles()
          ?.asSequence()
          ?.filter { it.isFile && it.name.endsWith(".png") }
          ?.map { it.name.removeSuffix(".png") }
          ?.filter { NavigationBackdropPreferences.validPackage(it) }
          ?.toList()
          .orEmpty()
      } else {
        requested
      }
      for (pkg in targets) {
        if (!accepting()) break
        val file = File(dir, "$pkg.png")
        clearViaIconCustomizer(pkg)
        val removed = !file.exists() || file.delete()
        if (removed) {
          deleted++
          deletedPackages.add(pkg)
        } else {
          failed++
        }
      }
      clearSystemIconCache()
      if (clearAll && deleted > 0) {
        try { val _ = onNotifyLauncher(context, accepting) } catch (_: Throwable) {}
      } else {
        deletedPackages.forEach { pkg ->
          if (accepting()) try { val _ = onNotifyIcon(context, pkg, null, accepting) } catch (_: Throwable) {}
        }
      }
      val snapshot = runtime.probeEnvironment(context)
      receiver.resultCode = AiHdIconProtocol.RESULT_OK
      receiver.setResultExtras(Bundle().apply {
        putBoolean(AiHdIconProtocol.RESULT_OK_BOOL, failed == 0)
        putInt(AiHdIconProtocol.RESULT_SUCCEEDED, deleted)
        putInt(AiHdIconProtocol.RESULT_FAILED, failed)
        putString(AiHdIconProtocol.RESULT_SNAPSHOT, snapshot.encode())
      })
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
  }

  private fun dispatchAsync(
    context: Context,
    intent: Intent,
    op: Int,
    receiver: BroadcastReceiver,
    accepting: () -> Boolean,
  ) {
    val requestId = intent.getStringExtra(AiHdIconProtocol.EXTRA_REQUEST_ID)
    if (!AiHdIconProtocol.validToken(requestId)) {
      receiver.resultCode = AiHdIconProtocol.RESULT_REJECTED
      return
    }
    val packages = intent.getStringArrayListExtra(AiHdIconProtocol.EXTRA_PACKAGES).orEmpty()
      .filter { NavigationBackdropPreferences.validPackage(it) }
      .take(AiHdIconProtocol.MAX_BATCH_PACKAGES)
    val refresh = intent.getBooleanExtra(AiHdIconProtocol.EXTRA_REFRESH, true)
    val token = intent.getStringExtra(AiHdIconProtocol.EXTRA_TOKEN)
    val targetSize = intent.getIntExtra(
      AiHdIconProtocol.EXTRA_TARGET_SIZE,
      AiHdIconEnvironmentSnapshot.AI_ICON_TARGET_SIZE_PX,
    ).coerceIn(128, 512)

    if ((op == AiHdIconProtocol.OP_SYNC_SYSTEM_ICONS || op == AiHdIconProtocol.OP_UPSCALE_PACK_BATCH) &&
      !AiHdIconProtocol.validToken(token)
    ) {
      receiver.resultCode = AiHdIconProtocol.RESULT_REJECTED
      return
    }

    val started = synchronized(workerLock) {
      if (activeWorker?.isAlive == true) {
        false
      } else {
        val thread = Thread(
          {
            val identity = Binder.clearCallingIdentity()
            try {
              when (op) {
                AiHdIconProtocol.OP_GENERATE_APPS ->
                  runGenerateApps(context, requestId!!, packages, refresh, accepting)
                AiHdIconProtocol.OP_SYNC_SYSTEM_ICONS ->
                  runSyncSystemIcons(context, requestId!!, token!!, accepting)
                AiHdIconProtocol.OP_UPSCALE_PACK_BATCH ->
                  runUpscalePackBatch(context, requestId!!, token!!, targetSize, accepting)
                AiHdIconProtocol.OP_QUERY_EXCLUSIONS ->
                  runQueryExclusions(context, requestId!!, refresh, accepting)
              }
            } catch (failure: Throwable) {
              if (failure !is InterruptedException) onFailure(failure)
              if (accepting()) {
                deliverDone(
                  context = context,
                  requestId = requestId!!,
                  ok = false,
                  detail = failure.message ?: failure.javaClass.simpleName,
                )
              }
            } finally {
              Binder.restoreCallingIdentity(identity)
              synchronized(workerLock) {
                if (activeWorker === Thread.currentThread()) activeWorker = null
              }
            }
          },
          "KeiHomeAiHdWorker",
        ).apply {
          isDaemon = true
          contextClassLoader = ClassLoader.getSystemClassLoader()
        }
        activeWorker = thread
        thread.start()
        true
      }
    }
    if (started) {
      receiver.resultCode = AiHdIconProtocol.RESULT_ACCEPTED
    } else {
      receiver.resultCode = AiHdIconProtocol.RESULT_REJECTED
      receiver.setResultExtras(Bundle().apply {
        putString(AiHdIconProtocol.RESULT_DETAIL, "Another AI HD icon task is already running")
      })
    }
  }

  private fun runGenerateApps(
    context: Context,
    requestId: String,
    packages: List<String>,
    refresh: Boolean,
    accepting: () -> Boolean,
  ) {
    if (packages.isEmpty()) {
      if (accepting()) deliverDone(context, requestId, ok = true, snapshot = runtime.probeEnvironment(context))
      return
    }
    val bindIntent = Intent(AiHdIconSystemRuntime.MOD_ICON_SERVICE_ACTION)
      .setPackage(ThemeIconImportRuntime.PACKAGE_NAME)
    val canRecycleWorker = AiHdIconWorkerRecovery.resolveIsolatedWorker(context) != null

    var recycledWorker = false
    var succeeded = 0
    var skipped = 0
    var failed = 0
    val generatedPackages = ArrayList<String>()
    val skippedPackages = ArrayList<String>()
    val failureCodes = LinkedHashMap<Int, Int>()
    var firstException: String? = null

    attemptLoop@ while (true) {
      if (!accepting() || Thread.currentThread().isInterrupted) {
        throw InterruptedException("AI HD icon generation cancelled")
      }
      succeeded = 0
      skipped = 0
      failed = 0
      generatedPackages.clear()
      skippedPackages.clear()
      failureCodes.clear()
      firstException = null

      val binderRef = AtomicReference<IBinder?>()
      val boundLatch = CountDownLatch(1)
      val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
          binderRef.set(service)
          boundLatch.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
          binderRef.set(null)
        }

        override fun onNullBinding(name: ComponentName?) {
          boundLatch.countDown()
        }
      }
      var bound = false
      var shouldRecycleAndRetry = false
      try {
        bound = context.bindService(bindIntent, Context.BIND_AUTO_CREATE, Executor { it.run() }, connection)
        if (!bound || !boundLatch.await(8L, TimeUnit.SECONDS)) {
          if (accepting()) {
            deliverDone(context, requestId, ok = false, detail = "Failed to bind ThemeManager IMiuiModIcon service")
          }
          return
        }
        val rawBinder = binderRef.get()
        if (rawBinder == null) {
          if (accepting()) {
            deliverDone(context, requestId, ok = false, detail = "ThemeManager IMiuiModIcon returned null binder")
          }
          return
        }
        val stubClass = Class.forName("com.miui.icon.IMiuiModIcon\$Stub")
        val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
        val service = asInterface.invoke(null, rawBinder)
          ?: error("IMiuiModIcon.Stub.asInterface returned null")
        val genMethod = service.javaClass.getMethod("genAIHDIcon", String::class.java)

        for ((index, pkg) in packages.withIndex()) {
          if (!accepting() || Thread.currentThread().isInterrupted) {
            throw InterruptedException("AI HD icon generation cancelled")
          }
          deliverProgress(context, requestId, AiHdIconProtocol.OP_GENERATE_APPS, index, packages.size, pkg)
          var callError: Throwable? = null
          val resultCode: Int? = try {
            val rawResult = genMethod.invoke(service, pkg)
            if (rawResult is Int) {
              rawResult
            } else {
              val msg = "Unexpected genAIHDIcon return type: ${rawResult?.javaClass?.simpleName}"
              if (firstException == null) firstException = msg
              onLog(Log.WARN, "genAIHDIcon($pkg): $msg")
              null
            }
          } catch (failure: Throwable) {
            val root = if (failure is InvocationTargetException) failure.targetException ?: failure else failure
            callError = root
            if (firstException == null) {
              firstException = root.message?.takeIf { it.isNotBlank() } ?: root.javaClass.simpleName
            }
            onLog(Log.WARN, "genAIHDIcon($pkg) failed: ${root.javaClass.simpleName}: ${root.message}")
            null
          }
          // If the very first call returns -1 without a Binder/reflection error, ThemeManager's
          // isolated .aiicon process may have started before support_ai_hd_icon was unlocked
          // (caching MiuiModIconService.k == null). Unbind, recycle only .aiicon, and retry once.
          if (index == 0 && !recycledWorker && canRecycleWorker && callError == null && resultCode == -1) {
            shouldRecycleAndRetry = true
            break
          }
          when (resultCode) {
            0 -> {
              succeeded++
              generatedPackages.add(pkg)
            }
            -3 -> {
              skipped++ // OEM MiuiAiHdIconManager: undo (already HD, system, blacklist, or activity-alias)
              skippedPackages.add(pkg)
            }
            else -> {
              failed++
              if (resultCode != null) {
                failureCodes[resultCode] = (failureCodes[resultCode] ?: 0) + 1
              }
            }
          }
        }
        if (!shouldRecycleAndRetry) {
          deliverProgress(context, requestId, AiHdIconProtocol.OP_GENERATE_APPS, packages.size, packages.size, null)
        }
      } finally {
        if (bound) try { context.unbindService(connection) } catch (_: Throwable) {}
      }

      if (shouldRecycleAndRetry) {
        if (!accepting() || Thread.currentThread().isInterrupted) {
          throw InterruptedException("AI HD icon generation cancelled before worker recycle")
        }
        recycledWorker = true
        val recycled = AiHdIconWorkerRecovery.recycleModIconWorker(
          context = context,
          reason = "KeiHome AI HD icon worker uninitialized (code -1)",
          onWarn = { onLog(Log.WARN, it) },
        )
        if (recycled != null && recycled.killedPid != null) {
          onLog(
            Log.INFO,
            "AI HD icon first call returned -1; recycling ${recycled.processName} (pid=${recycled.killedPid}) and retrying once",
          )
          val exited = AiHdIconWorkerRecovery.awaitProcessExited(
            context = context,
            processName = recycled.processName,
            uid = recycled.uid,
            oldPid = recycled.killedPid,
            accepting = accepting,
          )
          if (!accepting() || Thread.currentThread().isInterrupted) {
            throw InterruptedException("AI HD icon generation cancelled while waiting for worker exit")
          }
          if (exited) {
            continue@attemptLoop
          }
          onLog(
            Log.WARN,
            "AI HD icon worker ${recycled.processName} (pid=${recycled.killedPid}) did not exit in time; aborting retry",
          )
          failed = 1
          failureCodes[-1] = 1
          break@attemptLoop
        }
        if (recycled != null && recycled.killedPid == null) {
          onLog(Log.INFO, "AI HD icon worker ${recycled.processName} exited after unbind; retrying once")
          continue@attemptLoop
        }
        onLog(Log.WARN, "AI HD icon first call returned -1 and worker could not be recycled; aborting retry")
        failed = 1
        failureCodes[-1] = 1
        break@attemptLoop
      }
      break@attemptLoop
    }

    if (!accepting()) return

    if (refresh && generatedPackages.isNotEmpty() && accepting()) {
      clearSystemIconCache()
      if (generatedPackages.size > 12) {
        try { val _ = onNotifyLauncher(context, accepting) } catch (_: Throwable) {}
      } else {
        generatedPackages.forEach { pkg ->
          if (accepting()) try { val _ = onNotifyIcon(context, pkg, null, accepting) } catch (_: Throwable) {}
        }
      }
    }
    val ok = succeeded > 0 || (failed == 0 && skipped > 0)
    val failureDetail = if (!ok) {
      AiHdIconWorkerRecovery.summarizeBackfillFailure(failureCodes, firstException, failed)
    } else null
    onLog(
      if (ok) Log.INFO else Log.WARN,
      "AI HD icon backfill finished: succeeded=$succeeded skipped=$skipped failed=$failed " +
        "total=${packages.size}" +
        (if (recycledWorker) " recycled=true" else "") +
        (if (failureCodes.isNotEmpty()) " codes=$failureCodes" else "") +
        (if (firstException != null) " exception=$firstException" else "") +
        (if (skippedPackages.isNotEmpty()) " skippedPkgs=$skippedPackages" else ""),
    )
    if (accepting()) {
      deliverDone(
        context = context,
        requestId = requestId,
        ok = ok,
        succeeded = succeeded,
        skipped = skipped,
        failed = failed,
        skippedPackages = skippedPackages,
        detail = failureDetail,
        snapshot = runtime.probeEnvironment(context),
      )
    }
  }

  private fun runQueryExclusions(
    context: Context,
    requestId: String,
    forceRefresh: Boolean,
    accepting: () -> Boolean,
  ) {
    val now = SystemClock.elapsedRealtime()
    if (forceRefresh || !runtime.hasFreshExclusions(now)) {
      try {
        val fetched = ThemePcBridge.withNativeImporter(context, bindTimeoutMs = 2_000L, retry = false) { binder ->
          if (!accepting()) throw InterruptedException("AI exclusions query cancelled")
          ThemePcBridge.grantTransactOrNull(
            binder = binder,
            code = ThemeIconImportRuntime.READ_AI_ICON_EXCLUSIONS,
            write = {},
            read = { reply ->
              if (reply.readInt() != 1) null
              else {
                val cloud = reply.createStringArrayList().orEmpty()
                  .filter { NavigationBackdropPreferences.validPackage(it) }
                  .distinct()
                  .sorted()
                  .take(AiHdIconEnvironmentSnapshot.MAX_EXCLUSION_PACKAGES)
                val secret = reply.createStringArrayList().orEmpty()
                  .filter { NavigationBackdropPreferences.validPackage(it) }
                  .distinct()
                  .sorted()
                  .take(AiHdIconEnvironmentSnapshot.MAX_EXCLUSION_PACKAGES)
                cloud to secret
              }
            },
          )
        }
        if (fetched != null) {
          runtime.updateOemExclusions(fetched.first, fetched.second, SystemClock.elapsedRealtime())
          onLog(
            Log.INFO,
            "Loaded OEM AI HD icon exclusions: cloud=${fetched.first.size} secret=${fetched.second.size}",
          )
        }
      } catch (interrupted: InterruptedException) {
        throw interrupted
      } catch (failure: Throwable) {
        onLog(Log.DEBUG, "OEM AI HD icon exclusions unavailable: ${failure.message}")
      }
    }
    deliverDone(
      context = context,
      requestId = requestId,
      ok = true,
      snapshot = runtime.probeEnvironment(context),
    )
  }

  private fun runSyncSystemIcons(
    context: Context,
    requestId: String,
    token: String,
    accepting: () -> Boolean,
  ) {
    val uri = Uri.Builder()
      .scheme("content")
      .authority(RuntimeStatusInbox.AUTHORITY)
      .appendPath(AiHdIconProtocol.PATH_SYSTEM_ICONS_SYNC)
      .appendPath(token)
      .build()
    val dir = File(AiHdIconEnvironmentSnapshot.AI_ICON_DIR)
    val files = dir.listFiles { f ->
      f.isFile && f.name.endsWith(".png", ignoreCase = true) && f.length() in 1L..(4L * 1024L * 1024L)
    }.orEmpty()
    var count = 0
    val pfd = context.contentResolver.openFileDescriptor(uri, "w")
      ?: error("Could not open AI icon sync writer for $token")
    pfd.use { descriptor ->
      ZipOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(descriptor).buffered()).use { zip ->
        for (file in files) {
          if (!accepting() || Thread.currentThread().isInterrupted) throw InterruptedException("Sync cancelled")
          val pkg = file.name.removeSuffix(".png")
          if (!NavigationBackdropPreferences.validPackage(pkg)) continue
          val bytes = runCatching { file.readBytes() }.getOrNull() ?: continue
          if (bytes.isEmpty()) continue
          val entry = ZipEntry(file.name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            crc = CRC32().apply { update(bytes) }.value
          }
          zip.putNextEntry(entry)
          zip.write(bytes)
          zip.closeEntry()
          count++
        }
      }
    }
    deliverDone(context, requestId, ok = true, succeeded = count)
  }

  private fun runUpscalePackBatch(
    context: Context,
    requestId: String,
    token: String,
    targetSizePx: Int,
    accepting: () -> Boolean,
  ) {
    val inUri = Uri.Builder()
      .scheme("content")
      .authority(RuntimeStatusInbox.AUTHORITY)
      .appendPath(AiHdIconProtocol.PATH_UPSCALE_IN)
      .appendPath(token)
      .build()
    val outUri = Uri.Builder()
      .scheme("content")
      .authority(RuntimeStatusInbox.AUTHORITY)
      .appendPath(AiHdIconProtocol.PATH_UPSCALE_OUT)
      .appendPath(token)
      .build()
    val inPfd = context.contentResolver.openFileDescriptor(inUri, "r")
      ?: error("Could not open AI upscale input for $token")
    val outPfd = context.contentResolver.openFileDescriptor(outUri, "w")
      ?: run {
        inPfd.close()
        error("Could not open AI upscale output for $token")
      }
    try {
      val (succeeded, failed, detail) = ThemePcBridge.withNativeImporter(context, bindTimeoutMs = 15_000L) { binder ->
        if (!accepting()) throw InterruptedException("AI upscale cancelled")
        ThemePcBridge.grantTransact(
          binder = binder,
          code = ThemeIconImportRuntime.UPSCALE_AI_ICON_BATCH,
          unsupportedMessage = "ThemeManager AI upscale bridge unavailable",
          write = { data ->
            data.writeParcelable(inPfd, 0)
            data.writeParcelable(outPfd, 0)
            data.writeInt(targetSizePx)
          },
          read = { reply ->
            val ok = reply.readInt() != 0
            val done = reply.readInt()
            val err = reply.readInt()
            val msg = if (ok) null else reply.readString()
            Triple(done, err, msg)
          },
        )
      }
      val ok = detail == null && (succeeded > 0 || failed == 0)
      val effectiveDetail = detail ?: if (!ok) "No icons upscaled (failed=$failed)" else null
      deliverDone(
        context = context,
        requestId = requestId,
        ok = ok,
        succeeded = succeeded,
        failed = failed,
        detail = effectiveDetail,
      )
    } finally {
      try { inPfd.close() } catch (_: Throwable) {}
      try { outPfd.close() } catch (_: Throwable) {}
    }
  }

  private fun deliverProgress(
    context: Context,
    requestId: String,
    op: Int,
    completed: Int,
    total: Int,
    currentPackage: String?,
  ) {
    try {
      context.contentResolver.call(
        RuntimeStatusInbox.AUTHORITY,
        AiHdIconProtocol.PROVIDER_PROGRESS_METHOD,
        requestId,
        Bundle().apply {
          putString(AiHdIconProtocol.EXTRA_REQUEST_ID, requestId)
          putInt(AiHdIconProtocol.EXTRA_OP, op)
          putInt("completed", completed)
          putInt("total", total)
          if (currentPackage != null) putString("current_package", currentPackage)
        },
      )
    } catch (_: Throwable) {}
  }

  private fun deliverDone(
    context: Context,
    requestId: String,
    ok: Boolean,
    succeeded: Int = 0,
    skipped: Int = 0,
    failed: Int = 0,
    skippedPackages: List<String> = emptyList(),
    detail: String? = null,
    snapshot: AiHdIconEnvironmentSnapshot? = null,
  ) {
    try {
      context.contentResolver.call(
        RuntimeStatusInbox.AUTHORITY,
        AiHdIconProtocol.PROVIDER_DONE_METHOD,
        requestId,
        Bundle().apply {
          putString(AiHdIconProtocol.EXTRA_REQUEST_ID, requestId)
          putBoolean(AiHdIconProtocol.RESULT_OK_BOOL, ok)
          putInt(AiHdIconProtocol.RESULT_SUCCEEDED, succeeded)
          putInt(AiHdIconProtocol.RESULT_SKIPPED, skipped)
          putInt(AiHdIconProtocol.RESULT_FAILED, failed)
          if (skippedPackages.isNotEmpty()) {
            putStringArrayList(AiHdIconProtocol.RESULT_SKIPPED_PACKAGES, ArrayList(skippedPackages))
          }
          if (detail != null) putString(AiHdIconProtocol.RESULT_DETAIL, detail)
          if (snapshot != null) putString(AiHdIconProtocol.RESULT_SNAPSHOT, snapshot.encode())
        },
      )
    } catch (_: Throwable) {}
  }

  private fun clearViaIconCustomizer(packageName: String) {
    try {
      val cls = Class.forName("miui.content.res.IconCustomizer")
      val clear = cls.getDeclaredMethod("clearAIHDIcon", String::class.java)
      clear.isAccessible = true
      clear.invoke(null, packageName)
    } catch (_: Throwable) {}
  }

  private fun clearSystemIconCache() {
    try {
      val cls = Class.forName("miui.content.res.IconCustomizer")
      cls.getMethod("clearCache").invoke(null)
    } catch (_: Throwable) {}
  }
}
