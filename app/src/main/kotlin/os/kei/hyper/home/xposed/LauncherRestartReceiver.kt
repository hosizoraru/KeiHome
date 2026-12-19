package os.kei.hyper.home.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Handler
import android.os.SystemClock
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.status.LauncherRestartControl

internal fun registerLauncherRestart(
  context: Context,
  handler: Handler,
  registrations: MonitorRegistrations,
  active: () -> Boolean,
  restartLauncher: (userId: Int, stillDue: () -> Boolean) -> String,
  failure: (Throwable) -> Unit,
) {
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
          val outcome = restartLauncher(userId) { active() && SystemClock.elapsedRealtime() < deadline }
          resultCode = LauncherRestartControl.resultCodeForOutcome(outcome)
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
  registrations.own { context.unregisterReceiver(receiver) }
}
