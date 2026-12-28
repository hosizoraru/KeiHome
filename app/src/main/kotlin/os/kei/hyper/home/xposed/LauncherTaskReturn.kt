package os.kei.hyper.home.xposed

import android.Manifest
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.view.Display
import os.kei.hyper.home.data.SupportedLaunchers

/** Rebuilding Home can remove its root task and uncover the app behind it while asleep. */
internal data class LauncherTask(val id: Int, val user: Int, val home: Boolean)

internal enum class HomeRestoreOutcome { RESTORED, WAIT, ABORT }

internal fun replacementHomeState(
  before: List<LauncherTask>,
  after: List<LauncherTask>,
  user: Int,
): Pair<HomeRestoreOutcome, Int?> {
  val original = before.firstOrNull() ?: return HomeRestoreOutcome.ABORT to null
  val underlying = before.getOrNull(1) ?: return HomeRestoreOutcome.ABORT to null
  if (!original.home || original.user != user || underlying.home) return HomeRestoreOutcome.ABORT to null
  if (after.firstOrNull() == original) return HomeRestoreOutcome.WAIT to null
  if (after.firstOrNull() != underlying) return HomeRestoreOutcome.ABORT to null
  if (after.any { it.id == original.id }) return HomeRestoreOutcome.WAIT to null
  val userHomes = after.filter { it.home && it.user == user }
  if (userHomes.isEmpty()) return HomeRestoreOutcome.WAIT to null
  val replacement = userHomes.singleOrNull() ?: return HomeRestoreOutcome.ABORT to null
  val id = replacement.id.takeIf { it >= 0 && before.none { old -> old.id == it } }
    ?: return HomeRestoreOutcome.ABORT to null
  return HomeRestoreOutcome.RESTORED to id
}

internal fun replacementHome(before: List<LauncherTask>, after: List<LauncherTask>, user: Int): Int? =
  replacementHomeState(before, after, user).second

@Suppress("DEPRECATION")
internal class LauncherTaskReturn private constructor(
  private val context: Context,
  private val manager: ActivityManager,
  private val user: Int,
  private val targetLauncherPackage: String,
  private val targetLauncherUid: Int,
  private val before: List<LauncherTask>,
) {
  @SuppressLint("MissingPermission") // Lint checks the APK manifest, not the system_server identity checked below.
  fun restoreIfUncovered(stillAsleep: () -> Boolean): HomeRestoreOutcome {
    val (outcome, id) = replacementHomeState(before, snapshot(manager, targetLauncherPackage, targetLauncherUid), user)
    if (outcome != HomeRestoreOutcome.RESTORED || id == null) return outcome
    // Only the system_server monitor may restore tasks. The app requests no task permission.
    if (context.checkSelfPermission(Manifest.permission.REORDER_TASKS) != PackageManager.PERMISSION_GRANTED) {
      return HomeRestoreOutcome.ABORT
    }
    if (!stillAsleep()) return HomeRestoreOutcome.ABORT
    manager.moveTaskToFront(id, ActivityManager.MOVE_TASK_NO_USER_ACTION)
    return HomeRestoreOutcome.RESTORED
  }

  companion object {
    fun capture(context: Context, user: Int, targetLauncherPackage: String, targetLauncherUid: Int): LauncherTaskReturn? {
      val manager = context.getSystemService(ActivityManager::class.java) ?: return null
      val before = snapshot(manager, targetLauncherPackage, targetLauncherUid)
      if (before.firstOrNull()?.home != true || before.size < 2) return null
      return LauncherTaskReturn(context, manager, user, targetLauncherPackage, targetLauncherUid, before)
    }

    // Read only on a pending screen-off rebuild. Unsupported framework fields skip restoration.
    private fun snapshot(manager: ActivityManager, targetLauncherPackage: String, targetLauncherUid: Int): List<LauncherTask> {
      val type = ActivityManager.RunningTaskInfo::class.java
      val display = type.getField("displayId")
      val user = type.getField("userId")
      return manager.getRunningTasks(32).filter {
        display.getInt(it) == Display.DEFAULT_DISPLAY
      }.map {
        val top = it.topActivity
        LauncherTask(it.taskId, user.getInt(it), it.baseActivity == top &&
          isLauncherHome(targetLauncherPackage, top?.packageName, top?.className,
            it.topInfo()?.applicationInfo?.let { app -> app.uid == targetLauncherUid }))
      }
    }
  }
}

private val topInfoField = runCatching {
  ActivityManager.RunningTaskInfo::class.java.getField("topActivityInfo")
}.getOrNull()

internal fun ActivityManager.RunningTaskInfo.topInfo(): ActivityInfo? = topInfoField?.get(this) as? ActivityInfo

internal fun isLauncherHome(target: String, name: String?, activity: String?, trusted: Boolean?): Boolean =
  SupportedLaunchers.isSupported(target) && target == name &&
    activity == SYSTEM_LAUNCHER_HOME_ACTIVITY && trusted != false
