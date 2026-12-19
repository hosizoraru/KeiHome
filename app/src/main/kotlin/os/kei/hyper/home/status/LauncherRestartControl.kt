package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.BuildConfig

/** Authenticated UI -> system_server request to restart com.miui.home for boot-latched Dock mode switches. */
internal object LauncherRestartControl {
  const val ACTION = BuildConfig.APPLICATION_ID + ".RESTART_LAUNCHER"
  const val PERMISSION = SingleIconRefresh.PERMISSION
  const val SENT = 1
  const val UNAVAILABLE = 2
  private const val TTL = 3_000L

  fun valid(deadline: Long, now: Long): Boolean = deadline > now && deadline - now <= TTL

  fun resultCodeForOutcome(outcome: String): Int =
    if (outcome.startsWith("restarted") || outcome == "no launcher process") SENT else UNAVAILABLE

  suspend fun request(context: Context): Int =
    withTimeoutOrNull(TTL) {
      suspendCancellableCoroutine { continuation ->
        val result = object : BroadcastReceiver() {
          override fun onReceive(context: Context, intent: Intent) {
            if (continuation.isActive) continuation.resume(resultCode)
          }
        }
        val intent = Intent(ACTION).setPackage("android")
          .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
          .putExtra("deadline", SystemClock.elapsedRealtime() + TTL)
        try {
          context.sendOrderedBroadcast(
            intent,
            null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
            result,
            Handler(Looper.getMainLooper()),
            0,
            null,
            null,
          )
        } catch (_: RuntimeException) {
          if (continuation.isActive) continuation.resume(UNAVAILABLE)
        }
      }
    } ?: 0
}
