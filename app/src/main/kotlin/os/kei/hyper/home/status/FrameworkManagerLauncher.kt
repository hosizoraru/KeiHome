package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.BuildConfig
import kotlin.coroutines.resume

internal object FrameworkManagerProtocol {
  const val ACTION = BuildConfig.APPLICATION_ID + ".OPEN_FRAMEWORK_MANAGER"
  const val PERMISSION = BuildConfig.APPLICATION_ID + ".permission.OPEN_FRAMEWORK_MANAGER"
  const val ACTION_SECRET_CODE = "android.telephony.action.SECRET_CODE"
  const val ACTION_SECRET_CODE_LEGACY = "android.provider.Telephony.SECRET_CODE"
  const val SECRET_CODE_SCHEME = "android_secret_code"
  const val SECRET_CODE_LSPOSED = "5776733"
  const val SECRET_CODE_VECTOR = "832867"
  const val MAIN = 0
  const val LOGS = 1
  const val LSPOSED = 0
  const val VECTOR = 1
  const val AUTO = 2
  const val OPENED = 1
  const val DIAL_CODE = "*#*#$SECRET_CODE_LSPOSED#*#*"
  const val DEADLINE_MS = 1_500L

  fun flavor(name: String?): Int? {
    val trimmed = name?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return when {
      trimmed.contains("lsposed", ignoreCase = true) -> LSPOSED
      trimmed.contains("vector", ignoreCase = true) -> VECTOR
      else -> null
    }
  }

  fun valid(target: Int, flavor: Int, deadline: Long, now: Long): Boolean =
    target in MAIN..LOGS && flavor in LSPOSED..AUTO &&
      deadline > now && deadline - now <= DEADLINE_MS

  fun managerPackage(flavor: Int): String = when (flavor) {
    LSPOSED -> "org.lsposed.manager"
    VECTOR -> "org.matrix.vector.manager"
    else -> error("Unsupported framework")
  }

  fun secretCode(flavor: Int): String = when (flavor) {
    LSPOSED -> SECRET_CODE_LSPOSED
    VECTOR -> SECRET_CODE_VECTOR
    else -> error("Unsupported framework")
  }

  fun dialCode(flavor: Int): String = "*#*#${secretCode(flavor)}#*#*"

  fun secretCodeAction(sdkInt: Int = Build.VERSION.SDK_INT): String =
    if (sdkInt >= Build.VERSION_CODES.Q) ACTION_SECRET_CODE else ACTION_SECRET_CODE_LEGACY

  fun secretCodeUri(flavor: Int): String = "$SECRET_CODE_SCHEME://${secretCode(flavor)}"

  fun launchManagerCategory(flavor: Int): String = managerPackage(flavor) + ".LAUNCH_MANAGER"

  fun isManagerLaunchIntent(intent: Intent?, flavor: Int): Boolean =
    intent != null && intent.hasCategory(launchManagerCategory(flavor))

  /**
   * Builds a `SINGLE_TOP` logs navigation intent by cloning the live parasitic manager task's own
   * `LAUNCH_MANAGER` base intent, avoiding any hardcoded host package or cold-start host misfire.
   */
  fun logsFollowUpIntent(baseIntent: Intent, flavor: Int): Intent? {
    if (!isManagerLaunchIntent(baseIntent, flavor)) return null
    return Intent(baseIntent)
      .setData(Uri.parse("logs"))
      .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
  }

  /**
   * Matches the system dialer / `am broadcast` secret-code protocol handled by LSPosed and Vector
   * inside `system_server` (`android` package, user 0).
   */
  fun secretCodeIntent(flavor: Int = LSPOSED, sdkInt: Int = Build.VERSION.SDK_INT): Intent =
    Intent(secretCodeAction(sdkInt))
      .setData(Uri.parse(secretCodeUri(flavor)))
      .setPackage("android")
      .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
}

internal object FrameworkManagerLauncher {
  suspend fun resolveFlavor(): Int? = withContext(Dispatchers.IO) {
    runCatching {
      FrameworkManagerProtocol.flavor(FrameworkConnection.service.value?.frameworkName)
    }.getOrNull()
  }

  suspend fun open(context: Context, target: Int): Boolean {
    require(target in FrameworkManagerProtocol.MAIN..FrameworkManagerProtocol.LOGS)
    val flavor = resolveFlavor()
    if (target == FrameworkManagerProtocol.LOGS && openStandalone(context, target, flavor, exactOnly = flavor != null)) {
      return true
    }
    if (requestParasitic(context, target, flavor ?: FrameworkManagerProtocol.AUTO)) return true
    return openStandalone(context, target, flavor, exactOnly = false)
  }

  private suspend fun openStandalone(
    context: Context,
    target: Int,
    flavor: Int?,
    exactOnly: Boolean,
  ): Boolean {
    val intent = withContext(Dispatchers.IO) {
      val packages = if (exactOnly && flavor != null) {
        listOf(FrameworkManagerProtocol.managerPackage(flavor))
      } else {
        listOfNotNull(
          flavor?.let(FrameworkManagerProtocol::managerPackage),
          "org.lsposed.manager",
          "org.matrix.vector.manager",
        ).distinct()
      }
      packages.firstNotNullOfOrNull { name ->
        runCatching { context.packageManager.getLaunchIntentForPackage(name) }.getOrNull()
      }?.apply {
        if (target == FrameworkManagerProtocol.LOGS) {
          data = Uri.parse("logs")
          addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
      }
    } ?: return false
    return runCatching { context.startActivity(intent); true }.getOrDefault(false)
  }

  internal suspend fun requestParasitic(context: Context, target: Int, flavor: Int): Boolean =
    withTimeoutOrNull(2_000L) {
      suspendCancellableCoroutine { continuation ->
        val result = object : BroadcastReceiver() {
          override fun onReceive(context: Context, intent: Intent) {
            if (continuation.isActive) continuation.resume(resultCode == FrameworkManagerProtocol.OPENED)
          }
        }
        val request = Intent(FrameworkManagerProtocol.ACTION).setPackage("android")
          .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
          .putExtra("target", target).putExtra("flavor", flavor)
          .putExtra("deadline", SystemClock.elapsedRealtime() + FrameworkManagerProtocol.DEADLINE_MS)
        try {
          context.sendOrderedBroadcast(request, null,
            BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
            result, Handler(Looper.getMainLooper()), 0, null, null)
        } catch (_: Exception) {
          if (continuation.isActive) continuation.resume(false)
        }
      }
    } ?: false
}
