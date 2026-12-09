package os.kei.hyper.home.status

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.PersistableBundle
import android.os.Process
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
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.xposed.ownsReloadableJava

private const val TAG = "KeiHomeReload"
private const val RECOVERY_JOB_ID = 0x4b4801
private const val UPDATE_TIME = "update_time"
private const val RECOVERY_PREFS = "module_update_recovery"
private const val MAX_RECOVERY_ATTEMPTS = 3
private val dispatchLock = Mutex()
private const val ATTEMPT_UPDATE = "attempt_update"
private const val RETRIES = "retries"

internal fun retriesForUpdate(update: Long, previousUpdate: Long, retries: Int): Int =
  if (update == previousUpdate) retries else 0

/** The first manager launch also reaches this path on systems that deny broadcast autostart. */
@Synchronized
internal fun scheduleUpdateRecovery(context: Context) {
  val info = context.packageManager.getPackageInfo(context.packageName,
    android.content.pm.PackageManager.PackageInfoFlags.of(0))
  val update = info.lastUpdateTime
  if (update <= info.firstInstallTime) return
  val prefs = context.getSharedPreferences(RECOVERY_PREFS, Context.MODE_PRIVATE)
  if (prefs.getLong(UPDATE_TIME, 0L) == update) return
  val scheduler = context.getSystemService(JobScheduler::class.java)
  if (scheduler.getPendingJob(RECOVERY_JOB_ID)?.extras?.getLong(UPDATE_TIME) == update) return
  val job = JobInfo.Builder(RECOVERY_JOB_ID, ComponentName(context, ModuleUpdateRecoveryJob::class.java))
    .setExtras(PersistableBundle().apply { putLong(UPDATE_TIME, update) })
    .setMinimumLatency(30_000)
    .build()
  if (scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS) {
    Log.i(TAG, "Scheduled post-update process check for $update")
  } else Log.w(TAG, "Could not schedule the post-update process check")
}

class ModuleUpdateReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) scheduleUpdateRecovery(context)
  }
}

/** Give the framework's automatic update first access to every live target. */
class ModuleUpdateRecoveryJob : JobService() {
  private var check: Job? = null

  override fun onStartJob(params: JobParameters): Boolean {
    check = CoroutineScope(Dispatchers.Main.immediate).launch {
      val update = params.extras.getLong(UPDATE_TIME)
      val retry = try {
        withTimeoutOrNull(60_000) {
          val service = FrameworkConnection.service.filterNotNull().first()
          withContext(Dispatchers.IO) { service.reloadStaleJavaTargets() }
        } ?: true.also { Log.w(TAG, "Post-update process check timed out") }
      } catch (cancel: CancellationException) {
        throw cancel
      } catch (failure: Exception) {
        Log.w(TAG, "Post-update process check unavailable", failure)
        true
      }
      val prefs = getSharedPreferences(RECOVERY_PREFS, MODE_PRIVATE)
      val retries = retriesForUpdate(update, prefs.getLong(ATTEMPT_UPDATE, 0L), prefs.getInt(RETRIES, 0))
      val needsReschedule = retry && retries < MAX_RECOVERY_ATTEMPTS
      if (needsReschedule) {
        prefs.edit().putLong(ATTEMPT_UPDATE, update).putInt(RETRIES, retries + 1).apply()
      } else {
        prefs.edit().putLong(UPDATE_TIME, update).remove(ATTEMPT_UPDATE).remove(RETRIES).apply()
        if (retry) Log.w(TAG, "Reached max post-update recovery attempts ($MAX_RECOVERY_ATTEMPTS)")
        else Log.i(TAG, "Finished post-update process check for $update")
      }
      jobFinished(params, needsReschedule)
    }
    return true
  }

  override fun onStopJob(params: JobParameters): Boolean {
    check?.cancel()
    return true
  }
}

internal fun shouldRecoverTarget(state: HookedTarget.State): Boolean =
  state == HookedTarget.State.FAILED || state == HookedTarget.State.STALE

internal fun shouldRecoverJavaTarget(
  processName: String,
  uid: Int,
  state: HookedTarget.State,
  userId: Int,
  loadedVersionCode: Long = BuildConfig.VERSION_CODE.toLong(),
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): Boolean {
  if (uid != Process.SYSTEM_UID && uid / 100_000 != userId) return false
  // Optional third-party user apps are routinely cgroup-frozen in background; pushing
  // hotReloadModule blindly risks pinning them in permanent RELOADING -> status=3.
  if (processName.substringBefore(':') == BILIBILI_PACKAGE) return false
  if (!ownsReloadableJava(processName, uid)) return false
  val effective = effectiveTargetState(state, loadedVersionCode, installedVersion) ?: return false
  return shouldRecoverTarget(effective)
}

/**
 * Only uncertain submissions/callbacks or a null-message transient refusal (`onHotReloading() == false`)
 * warrant automatic retry; exception diagnostics, `PROCESS_DIED`, `IN_PROGRESS`, and `UNSUPPORTED` do not.
 */
internal fun shouldRetryHotReload(
  completed: Boolean,
  status: HotReloadResult.Status?,
  message: String?,
): Boolean = !completed || (status == HotReloadResult.Status.FAILED && message == null)

private class PendingReload(
  val label: String,
  val done: CompletableDeferred<Unit>,
) {
  @Volatile var status: HotReloadResult.Status? = null
  @Volatile var message: String? = null
}

/** Returns `true` when any core target had a transient failure/timeout and should retry. */
internal suspend fun XposedService.reloadStaleJavaTargets(): Boolean = dispatchLock.withLock {
  if (apiVersion < 102) return@withLock false
  val user = Process.myUid() / 100_000
  val targets = runningTargets
  val recoverable = targets.filter {
    shouldRecoverJavaTarget(it.processName, it.uid, it.state, user, it.loadedVersionCode)
  }
  Log.i(TAG, "Checked ${targets.size} running targets, ${recoverable.size} need Java recovery")
  var submissionFailed = false
  val pending = recoverable.mapNotNull { target ->
    val label = "${target.processName}/${target.pid}"
    val done = CompletableDeferred<Unit>()
    val entry = PendingReload(label, done = done)
    try {
      hotReloadModule(target, null) { _, result ->
        val summary = "$label ${result.status}${result.message?.let { " ($it)" }.orEmpty()}"
        if (result.status == HotReloadResult.Status.SUCCEEDED) Log.i(TAG, summary)
        else Log.w(TAG, summary)
        entry.status = result.status
        entry.message = result.message
        done.complete(Unit)
      }
      entry
    } catch (failure: Exception) {
      Log.w(TAG, "Could not request reload of $label", failure)
      submissionFailed = true
      null
    }
  }
  if (pending.isNotEmpty()) {
    withTimeoutOrNull(40_000) { pending.map { it.done }.awaitAll() }
  }
  val missing = pending.filterNot { it.done.isCompleted }.map { it.label }
  if (missing.isNotEmpty()) {
    Log.w(TAG, "Missing reload callback for ${missing.joinToString()}")
  }
  submissionFailed || pending.any { shouldRetryHotReload(it.done.isCompleted, it.status, it.message) }
}

/** Issues one serialized manual reload request for an explicit [processName]/[pid] in `STALE` or `FAILED`. */
internal suspend fun XposedService.reloadSingleJavaTarget(
  processName: String,
  pid: Int,
): HotReloadResult? = dispatchLock.withLock {
  if (apiVersion < 102) return@withLock null
  if (processName.substringBefore(':') == BILIBILI_PACKAGE) return@withLock null
  val user = Process.myUid() / 100_000
  val target = runningTargets.firstOrNull { entry ->
    entry.processName == processName &&
      entry.pid == pid &&
      shouldRecoverJavaTarget(entry.processName, entry.uid, entry.state, user, entry.loadedVersionCode)
  } ?: return@withLock null
  val label = "${target.processName}/${target.pid}"
  val done = CompletableDeferred<HotReloadResult>()
  try {
    hotReloadModule(target, null) { _, result ->
      val summary = "Manual reload $label ${result.status}${result.message?.let { " ($it)" }.orEmpty()}"
      if (result.status == HotReloadResult.Status.SUCCEEDED) Log.i(TAG, summary)
      else Log.w(TAG, summary)
      done.complete(result)
    }
  } catch (failure: Exception) {
    Log.w(TAG, "Could not request manual reload of $label", failure)
    return@withLock null
  }
  withTimeoutOrNull(10_000) { done.await() }.also { result ->
    if (result == null) Log.w(TAG, "Timed out waiting for manual reload callback of $label")
  }
}
