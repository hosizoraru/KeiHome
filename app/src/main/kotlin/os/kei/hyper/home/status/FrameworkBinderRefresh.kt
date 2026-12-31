package os.kei.hyper.home.status

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.BuildConfig

private const val TAG = "KeiHomeFramework"

internal val ClientQueryFailure.requiresBinderRefresh: Boolean
  get() = this == ClientQueryFailure.NO_SERVER_RECEIPT

internal enum class BinderRefreshReason {
  POST_UPDATE_SETTLED,
  RUNTIME_STATUS_TIMEOUT,
}

/**
 * Detects when the app process may still hold a pre-update `IXposedService` binder whose
 * daemon-side `LSPInjectedModuleService` channel was replaced during `ConfigManager.cacheModules()`.
 *
 * When that split-brain occurs, remote-preference commits still persist to SQLite but push
 * broadcasts go to the retired channel with zero listeners while hot-reloaded targets listen
 * on the new channel.
 */
internal class StaleServiceBinderPolicy(
  private val firstInstallTimeMs: Long,
  private val lastUpdateTimeMs: Long,
  private val installedVersionCode: Long,
  private val updateRaceWindowMs: Long = UPDATE_RACE_WINDOW_MS,
  private val clockSkewGraceMs: Long = CLOCK_SKEW_GRACE_MS,
  private val reactiveCooldownMs: Long = REACTIVE_COOLDOWN_MS,
  private val maxReactiveAttempts: Int = MAX_REACTIVE_ATTEMPTS,
) {
  private var currentBindingGeneration: Long = 0L
  private var currentBoundAtWallMs: Long = 0L
  private var sawPreUpdateSystemOnBinding: Boolean = false
  private var postUpdateRefreshCompleted: Boolean = false
  private var lastRefreshedGeneration: Long = 0L
  private var lastRefreshRequestedAtElapsedMs: Long = Long.MIN_VALUE
  private var reactiveAttemptsSinceSuccess: Int = 0
  private var refreshInFlight: Boolean = false

  private fun observeBinding(generation: Long, boundAtWallMs: Long) {
    if (generation == currentBindingGeneration) return
    currentBindingGeneration = generation
    currentBoundAtWallMs = boundAtWallMs
    sawPreUpdateSystemOnBinding = false
  }

  private fun isSystemReadyOnCurrentVersion(snapshot: FrameworkSnapshot?): Boolean {
    if (snapshot == null || snapshot.apiVersion < 102 || !snapshot.systemInScope) return false
    val target = snapshot.target ?: return false
    return effectiveTargetState(target.state, target.loadedVersionCode, installedVersionCode) ==
      HookedTarget.State.UP_TO_DATE
  }

  @Synchronized
  fun onFrameworkSnapshot(
    generation: Long,
    boundAtWallMs: Long,
    snapshot: FrameworkSnapshot,
    nowElapsedMs: Long,
  ): BinderRefreshReason? {
    observeBinding(generation, boundAtWallMs)
    if (snapshot.apiVersion < 102 || !snapshot.systemInScope) return null
    val target = snapshot.target ?: return null
    val effective = effectiveTargetState(target.state, target.loadedVersionCode, installedVersionCode)
    if (effective != HookedTarget.State.UP_TO_DATE) {
      // Observed system_server still on a prior generation/reloading while this binding was live.
      sawPreUpdateSystemOnBinding = true
      return null
    }
    if (refreshInFlight || postUpdateRefreshCompleted || lastRefreshedGeneration == generation) return null
    val updatedInPlace = lastUpdateTimeMs > firstInstallTimeMs && lastUpdateTimeMs > 0L
    val boundInUpdateWindow = updatedInPlace &&
      (boundAtWallMs - lastUpdateTimeMs) in -clockSkewGraceMs..updateRaceWindowMs
    if (!sawPreUpdateSystemOnBinding && !boundInUpdateWindow) return null
    refreshInFlight = true
    lastRefreshedGeneration = generation
    lastRefreshRequestedAtElapsedMs = nowElapsedMs
    return BinderRefreshReason.POST_UPDATE_SETTLED
  }

  @Synchronized
  fun onRuntimeStatusTimeout(
    generation: Long,
    boundAtWallMs: Long,
    snapshot: FrameworkSnapshot?,
    nowElapsedMs: Long,
  ): BinderRefreshReason? {
    observeBinding(generation, boundAtWallMs)
    if (refreshInFlight || !isSystemReadyOnCurrentVersion(snapshot)) return null
    if (lastRefreshedGeneration == generation) return null
    if (reactiveAttemptsSinceSuccess >= maxReactiveAttempts) return null
    if (lastRefreshRequestedAtElapsedMs != Long.MIN_VALUE &&
      nowElapsedMs - lastRefreshRequestedAtElapsedMs < reactiveCooldownMs
    ) return null
    refreshInFlight = true
    lastRefreshedGeneration = generation
    lastRefreshRequestedAtElapsedMs = nowElapsedMs
    reactiveAttemptsSinceSuccess++
    return BinderRefreshReason.RUNTIME_STATUS_TIMEOUT
  }

  @Synchronized
  fun onRuntimeStatusSuccess() {
    reactiveAttemptsSinceSuccess = 0
  }

  @Synchronized
  fun onRefreshFinished(newBindingArrived: Boolean, reason: BinderRefreshReason) {
    refreshInFlight = false
    if (reason == BinderRefreshReason.POST_UPDATE_SETTLED) {
      postUpdateRefreshCompleted = true
    }
    if (newBindingArrived) {
      sawPreUpdateSystemOnBinding = false
    }
  }

  companion object {
    const val UPDATE_RACE_WINDOW_MS = 25_000L
    const val CLOCK_SKEW_GRACE_MS = 5_000L
    const val REACTIVE_COOLDOWN_MS = 15_000L
    const val MAX_REACTIVE_ATTEMPTS = 2
  }
}

/**
 * Ephemeral unexported helper process in the app's own UID.
 *
 * Starting a fresh PID in our UID notifies the framework's standard `IProcessObserver` so it
 * delivers the current `IXposedService` binder to the main process's `XposedProvider`, then
 * exits cleanly once unbound so no idle helper process remains.
 */
class FrameworkBinderRefreshService : Service() {
  private val handler = Handler(Looper.getMainLooper())
  private val exitProcess = Runnable { Process.killProcess(Process.myPid()) }

  override fun onBind(intent: Intent): IBinder {
    handler.removeCallbacks(exitProcess)
    return Binder()
  }

  override fun onRebind(intent: Intent) {
    handler.removeCallbacks(exitProcess)
  }

  override fun onUnbind(intent: Intent): Boolean {
    handler.removeCallbacks(exitProcess)
    handler.postDelayed(exitProcess, EXIT_DELAY_MS)
    return false
  }

  override fun onDestroy() {
    handler.removeCallbacks(exitProcess)
    handler.postDelayed(exitProcess, EXIT_DELAY_MS)
  }

  private companion object {
    const val EXIT_DELAY_MS = 150L
  }
}

internal object FrameworkBinderRefresher {
  private const val WAIT_FOR_BINDER_TIMEOUT_MS = 2_500L
  private const val WAIT_FOR_HELPER_CONNECT_MS = 1_500L

  // Process-scoped so unbind cleanup is never interrupted when a ViewModel collector restarts on rebind.
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val refreshMutex = Mutex()
  private val policyLock = Any()
  @Volatile private var policy: StaleServiceBinderPolicy? = null

  private fun policyFor(context: Context): StaleServiceBinderPolicy {
    policy?.let { return it }
    return synchronized(policyLock) {
      policy?.let { return it }
      val info = runCatching {
        context.packageManager.getPackageInfo(
          context.packageName,
          PackageManager.PackageInfoFlags.of(0),
        )
      }.getOrNull()
      StaleServiceBinderPolicy(
        firstInstallTimeMs = info?.firstInstallTime ?: 0L,
        lastUpdateTimeMs = info?.lastUpdateTime ?: 0L,
        installedVersionCode = BuildConfig.VERSION_CODE.toLong(),
      ).also { policy = it }
    }
  }

  fun onFrameworkSnapshot(context: Context, service: XposedService, snapshot: FrameworkSnapshot) {
    val record = FrameworkConnection.bindingOf(service) ?: return
    val reason = policyFor(context).onFrameworkSnapshot(
      generation = record.generation,
      boundAtWallMs = record.boundAtWallMs,
      snapshot = snapshot,
      nowElapsedMs = SystemClock.elapsedRealtime(),
    ) ?: return
    launchRefresh(context.applicationContext, record.generation, reason)
  }

  fun onRuntimeResult(context: Context, service: XposedService, snapshot: FrameworkSnapshot?,
    failure: ClientQueryFailure?) {
    if (failure == null) onRuntimeStatusSuccess(context)
    else if (failure.requiresBinderRefresh) onRuntimeStatusTimeout(context, service, snapshot)
  }

  private fun onRuntimeStatusTimeout(context: Context, service: XposedService, snapshot: FrameworkSnapshot?) {
    val record = FrameworkConnection.bindingOf(service) ?: return
    val reason = policyFor(context).onRuntimeStatusTimeout(
      generation = record.generation,
      boundAtWallMs = record.boundAtWallMs,
      snapshot = snapshot,
      nowElapsedMs = SystemClock.elapsedRealtime(),
    ) ?: return
    launchRefresh(context.applicationContext, record.generation, reason)
  }

  fun onRuntimeStatusSuccess(context: Context) {
    policyFor(context).onRuntimeStatusSuccess()
  }

  private fun launchRefresh(appContext: Context, generationBefore: Long, reason: BinderRefreshReason) {
    scope.launch {
      var refreshed = false
      try {
        refreshMutex.withLock {
          val latestGeneration = FrameworkConnection.binding.value?.generation ?: 0L
          if (latestGeneration > generationBefore) {
            refreshed = true
            return@withLock
          }
          val message = "Refreshing framework binder (reason=$reason generation=$generationBefore)"
          Log.i(TAG, message)
          AppLogStore.record(appContext, AppLogStore.Level.INFO, message)
          refreshed = bindHelperAndAwaitNewBinder(appContext, generationBefore)
          val afterGeneration = FrameworkConnection.binding.value?.generation ?: 0L
          val outcome = if (refreshed) {
            "Framework binder refreshed (reason=$reason generation=$generationBefore->$afterGeneration)"
          } else {
            "Framework binder refresh completed without replacement (reason=$reason generation=$generationBefore)"
          }
          Log.i(TAG, outcome)
          AppLogStore.record(appContext, AppLogStore.Level.INFO, outcome)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        Log.w(TAG, "Framework binder refresh failed (reason=$reason)", failure)
      } finally {
        policyFor(appContext).onRefreshFinished(refreshed, reason)
      }
    }
  }

  private suspend fun bindHelperAndAwaitNewBinder(
    appContext: Context,
    generationBefore: Long,
  ): Boolean {
    val connected = CompletableDeferred<Boolean>()
    val connection = object : ServiceConnection {
      override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
        connected.complete(true)
      }

      override fun onServiceDisconnected(name: ComponentName?) {
        connected.complete(false)
      }

      override fun onBindingDied(name: ComponentName?) {
        connected.complete(false)
      }

      override fun onNullBinding(name: ComponentName?) {
        connected.complete(false)
      }
    }
    var bound = false
    try {
      val intent = Intent(appContext, FrameworkBinderRefreshService::class.java)
      bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE)
      if (!bound) return false
      withTimeoutOrNull(WAIT_FOR_HELPER_CONNECT_MS) { connected.await() }
      val updated = withTimeoutOrNull(WAIT_FOR_BINDER_TIMEOUT_MS) {
        FrameworkConnection.binding.first { it != null && it.generation > generationBefore }
      }
      return updated != null
    } finally {
      if (bound) {
        try {
          appContext.unbindService(connection)
        } catch (_: IllegalArgumentException) {
          // Service may already have been unbound if the helper process exited early.
        }
      }
    }
  }
}
