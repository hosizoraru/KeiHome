package os.kei.hyper.home.status

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.xposed.ownsReloadableJava

private const val TAG = "KeiHomeReload"
private val dispatchLock = Mutex()

/** Package replacement starts the manager even when its activity is closed. */
class ModuleUpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
    val job = JobInfo.Builder(0x4b4801, ComponentName(context, ModuleUpdateRecoveryJob::class.java))
      .setMinimumLatency(30_000)
      .build()
    if (context.getSystemService(JobScheduler::class.java).schedule(job) != JobScheduler.RESULT_SUCCESS)
      Log.w(TAG, "Could not schedule the post-update process check")
  }
}

/** Give the framework's automatic update first access to every live target. */
class ModuleUpdateRecoveryJob : JobService() {
  private var check: Job? = null

  override fun onStartJob(params: JobParameters): Boolean {
    check = CoroutineScope(Dispatchers.Main.immediate).launch {
      var needsReschedule = false
      try {
        val outcome = withTimeoutOrNull(60_000) {
          val service = FrameworkConnection.service.filterNotNull().first()
          withContext(Dispatchers.IO) { service.reloadStaleJavaTargets() }
        }
        if (outcome == null) {
          Log.w(TAG, "Post-update process check timed out")
          needsReschedule = true
        } else {
          needsReschedule = outcome
        }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (failure: Exception) {
        Log.w(TAG, "Post-update process check unavailable", failure)
      }
      jobFinished(params, needsReschedule)
    }
    return true
  }

  override fun onStopJob(params: JobParameters): Boolean {
    check?.cancel()
    return false
  }
}

internal fun shouldRecoverTarget(state: HookedTarget.State): Boolean =
  state == HookedTarget.State.FAILED || state == HookedTarget.State.STALE

internal fun shouldRecoverJavaTarget(
  processName: String,
  uid: Int,
  state: HookedTarget.State,
  userId: Int,
  bilibiliArtworkEnabled: Boolean = true,
): Boolean {
  if (uid / 100_000 != userId) return false
  if (!ownsReloadableJava(processName, uid)) return false
  if (!shouldRecoverTarget(state)) return false
  // Bilibili is an optional background-frozen user app; when its artwork hook is off there is
  // nothing active to recover, so avoid queueing extra async Binder IPC into a frozen process.
  if (processName == BILIBILI_PACKAGE && !bilibiliArtworkEnabled && state == HookedTarget.State.STALE) {
    return false
  }
  return true
}

private class PendingReload(
  val label: String,
  val optionalThirdParty: Boolean,
  val done: CompletableDeferred<Unit>,
) {
  @Volatile var status: HotReloadResult.Status? = null
}

/** Returns `true` when any critical (non-optional) target deferred, failed, or timed out and should retry. */
internal suspend fun XposedService.reloadStaleJavaTargets(): Boolean = dispatchLock.withLock {
  if (apiVersion < 102) return@withLock false
  val user = android.os.Process.myUid() / 100_000
  val bilibiliArtworkEnabled = runCatching { NavigationBackdropPreferences.read(this).bilibiliArtwork }
    .getOrDefault(true)
  val targets = runningTargets
  val recoverable = targets.filter {
    shouldRecoverJavaTarget(it.processName, it.uid, it.state, user, bilibiliArtworkEnabled)
  }
  Log.i(TAG, "Checked ${targets.size} running targets, ${recoverable.size} need Java recovery")
  val pending = recoverable.mapNotNull { target ->
    val label = "${target.processName}/${target.pid}"
    val done = CompletableDeferred<Unit>()
    val entry = PendingReload(label, optionalThirdParty = target.processName == BILIBILI_PACKAGE, done = done)
    try {
      hotReloadModule(target, null) { _, result ->
        val message = "$label ${result.status}${result.message?.let { " ($it)" }.orEmpty()}"
        if (result.status == HotReloadResult.Status.SUCCEEDED) Log.i(TAG, message)
        else Log.w(TAG, message)
        entry.status = result.status
        done.complete(Unit)
      }
      entry
    } catch (failure: Exception) {
      Log.w(TAG, "Could not request reload of $label", failure)
      null
    }
  }
  val critical = pending.filterNot { it.optionalThirdParty }
  val optional = pending.filter { it.optionalThirdParty }
  if (critical.isNotEmpty()) {
    withTimeoutOrNull(40_000) { critical.map { it.done }.awaitAll() }
  }
  if (optional.isNotEmpty()) {
    withTimeoutOrNull(8_000) { optional.map { it.done }.awaitAll() }
  }
  val missing = pending.filterNot { it.done.isCompleted }.map { it.label }
  if (missing.isNotEmpty()) {
    Log.w(TAG, "Missing reload callback for ${missing.joinToString()} (process may be frozen in background)")
  }
  critical.any { !it.done.isCompleted || it.status != HotReloadResult.Status.SUCCEEDED }
}
