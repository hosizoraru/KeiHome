package os.kei.hyper.home.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Handler
import android.os.SystemClock
import android.os.UserHandle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.status.LauncherRestartControl

private const val LAUNCHER_WAKE_FALLBACK_DELAY_MS = 1_800L
private const val LAUNCHER_WAKE_PROVIDER_AUTHORITY = "com.miui.launcher.wallpaper.palette"

internal fun registerLauncherRestart(
  context: Context,
  handler: Handler,
  registrations: MonitorRegistrations,
  active: () -> Boolean,
  restartLauncher: (userId: Int, stillDue: () -> Boolean) -> String,
  failure: (Throwable) -> Unit,
) {
  var pendingWake: Runnable? = null
  val receiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (!active() || !isOrderedBroadcast || intent.action != LauncherRestartControl.ACTION) return
      try {
        if (sentFromPackage != BuildConfig.APPLICATION_ID ||
          sentFromUid != context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0)) return
        val deadline = intent.getLongExtra("deadline", 0)
        if (!LauncherRestartControl.valid(deadline, SystemClock.elapsedRealtime())) return
        val token = Binder.clearCallingIdentity()
        try {
          val userId = runCatching {
            Class.forName("android.app.ActivityManager").getMethod("getCurrentUser").invoke(null) as Int
          }.getOrDefault(0)
          val previousProcess = NativeMonetSocketBroker.latestProcess()
          val outcome = restartLauncher(userId) { active() && SystemClock.elapsedRealtime() < deadline }
          resultCode = LauncherRestartControl.resultCodeForOutcome(outcome)
          if (resultCode == LauncherRestartControl.SENT) {
            pendingWake?.let(handler::removeCallbacks)
            val wake = Runnable {
              pendingWake = null
              if (!active()) return@Runnable
              val latest = NativeMonetSocketBroker.latestProcess()
              if (latest != null && latest != previousProcess) return@Runnable
              wakeLauncherInBackground(context, userId)
            }
            pendingWake = wake
            handler.postDelayed(wake, LAUNCHER_WAKE_FALLBACK_DELAY_MS)
          }
        } finally {
          Binder.restoreCallingIdentity(token)
        }
      } catch (e: Exception) {
        resultCode = LauncherRestartControl.UNAVAILABLE
        failure(e)
      }
    }
  }
  context.registerReceiver(
    receiver,
    IntentFilter(LauncherRestartControl.ACTION),
    LauncherRestartControl.PERMISSION,
    handler,
    Context.RECEIVER_EXPORTED,
  )
  registrations.own {
    pendingWake?.let(handler::removeCallbacks)
    pendingWake = null
    context.unregisterReceiver(receiver)
  }
}

private fun wakeLauncherInBackground(context: Context, userId: Int) {
  val token = Binder.clearCallingIdentity()
  try {
    val userContext = if (userId == 0) context else {
      val handle = UserHandle::class.java
        .getDeclaredMethod("of", Int::class.javaPrimitiveType)
        .invoke(null, userId) as UserHandle
      Context::class.java
        .getDeclaredMethod("createContextAsUser", UserHandle::class.java, Int::class.javaPrimitiveType)
        .invoke(context, handle, 0) as Context
    }
    userContext.contentResolver
      .acquireUnstableContentProviderClient(LAUNCHER_WAKE_PROVIDER_AUTHORITY)
      ?.close()
  } catch (_: Throwable) {
    // Best-effort background wake only when TouchInteractionService did not auto-respawn Home.
  } finally {
    Binder.restoreCallingIdentity(token)
  }
}
