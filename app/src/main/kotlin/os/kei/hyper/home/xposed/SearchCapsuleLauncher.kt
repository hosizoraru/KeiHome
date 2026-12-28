package os.kei.hyper.home.xposed

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.Binder
import android.util.Log
import os.kei.hyper.home.data.SearchCapsuleChoice
import os.kei.hyper.home.data.SearchCapsuleMode
import os.kei.hyper.home.data.SearchCapsulePreferences
import os.kei.hyper.home.data.SupportedLaunchers

/**
 * Launches the user-selected search action from `system_server` in the foreground user's context
 * when native `OverlayGetxController.startGlobalSearchByWindow` signals the Search Capsule bridge.
 */
internal object SearchCapsuleLauncher {
  private const val LAUNCH_FLAGS = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP

  fun launch(
    baseContext: Context,
    userId: Int,
    choice: SearchCapsuleChoice,
    log: (Int, String) -> Unit,
  ): Boolean {
    if (!choice.nativeEnabled) return false
    val userContext = contextForUser(baseContext, userId) ?: run {
      log(Log.WARN, "Search capsule launch skipped: could not create user context for user=$userId")
      return false
    }
    val pm = userContext.packageManager
    val candidates = buildList<Pair<String, Intent>> {
      if (choice.mode == SearchCapsuleMode.CUSTOM_APP &&
        SearchCapsulePreferences.isValidPackage(choice.targetPackage)
      ) {
        pm.getLaunchIntentForPackage(choice.targetPackage)?.let { intent ->
          intent.addFlags(LAUNCH_FLAGS)
          add("package:${choice.targetPackage}" to intent)
        }
      }
      add(
        "global_search" to Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH).apply {
          addFlags(LAUNCH_FLAGS)
        },
      )
      add(
        "web_search" to Intent(Intent.ACTION_WEB_SEARCH).apply {
          addFlags(LAUNCH_FLAGS)
        },
      )
      add(
        "assist" to Intent(Intent.ACTION_ASSIST).apply {
          addFlags(LAUNCH_FLAGS)
        },
      )
    }

    val identity = Binder.clearCallingIdentity()
    try {
      for ((label, intent) in candidates) {
        val resolved = runCatching { intent.resolveActivity(pm) }.getOrNull() ?: continue
        if (SupportedLaunchers.isSupported(resolved.packageName)) continue
        try {
          userContext.startActivity(intent)
          log(Log.INFO, "Search capsule launched $label (${resolved.packageName}) for user=$userId")
          return true
        } catch (failure: Exception) {
          log(Log.WARN, "Search capsule candidate $label failed: ${failure.message}")
        }
      }
    } finally {
      Binder.restoreCallingIdentity(identity)
    }
    log(Log.WARN, "Search capsule found no launchable target for mode=${choice.mode} user=$userId")
    return false
  }

  private fun contextForUser(base: Context, userId: Int): Context? = try {
    val user = NativeMonetPlatformMembers.userHandle.invoke(null, userId)
    NativeMonetPlatformMembers.userContext.invoke(base, user, 0) as? Context
  } catch (_: Exception) {
    null
  }
}
