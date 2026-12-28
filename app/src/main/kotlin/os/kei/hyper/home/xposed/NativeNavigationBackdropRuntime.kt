package os.kei.hyper.home.xposed

import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.SharedPreferences
import android.os.Binder
import android.os.Bundle
import android.os.SystemClock
import android.os.UserHandle
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.ConcurrentHashMap
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.NavigationBackdropChoice
import os.kei.hyper.home.data.NavigationBackdropPreferences

internal class NativeNavigationBackdropRuntime(
  private val xposed: XposedInterface,
  private val onChoiceChanged: () -> Unit,
) {
  @Volatile private var resolutions: NavigationResolutionCache? = null
  @Volatile private var choice = NavigationBackdropChoice()
  private var preferences: SharedPreferences? = null
  private val reported = ConcurrentHashMap.newKeySet<String>()
  private val listener = SharedPreferences.OnSharedPreferenceChangeListener { source, _ ->
    refresh(source)
  }

  fun install(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle>,
    lifecycle: IconRefreshReloadLifecycle,
  ): Pair<XposedInterface.HookHandle, XposedInterface.HookHandle?> {
    val type = Class.forName("com.android.nbi.MiuiNBIManagerService\$Inner", false, loader)
    val method = type.getDeclaredMethod("getSystemNBIRules", String::class.java)
    require(method.returnType == Bundle::class.java)
    val context = type.getDeclaredField("mContext").apply { isAccessible = true }
    return installOrReplaceIconHook(xposed, findMatchingIconHook(oldHooks, HOOK_ID, method),
      HOOK_ID, method, XposedInterface.Hooker { chain ->
        val selected = choice
        val packageName = chain.getArg(0) as? String
        if (packageName == null || !selected.selects(packageName) ||
          packageName == BuildConfig.APPLICATION_ID || packageName == "com.android.systemui") return@Hooker chain.proceed()
        lifecycle.tryTrackHook({ chain.proceed() }) trackNavigation@{
          val original = chain.proceed()
          val cache = resolutions ?: return@trackNavigation original
          try {
            val uid = Binder.getCallingUid()
            if (!selected.includes(packageName, uid)) return@trackNavigation original
            val host = context.get(chain.thisObject) as Context
            if (host.packageManager.getPackagesForUid(uid)?.contains(packageName) != true) return@trackNavigation original
            val userId = selected.userId // includes() already matched this user against the calling UID.
            val home = cache.resolve(userId, null) {
              resolveForUser(host, uid, Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))?.packageName
            }
            if (packageName == home) original
            else {
              val launchOnly = !selected.selectsGeneral(packageName)
              val launchActivity = runCatching {
                cache.resolve(userId, packageName) {
                  val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(packageName)
                  resolveForUser(host, uid, launch)?.let { it.targetActivity ?: it.name }
                }
              }.getOrNull()
              NavigationRuleOverlay.apply(
                original as? Bundle,
                launchActivity = launchActivity,
                launchOnly = launchOnly,
              ).also {
                if (it !== original && reported.add(packageName))
                  xposed.log(Log.INFO, TAG, "Native rule delivery enabled for $packageName; OEM table unchanged")
              }
            }
          } catch (failure: Exception) {
            if (reported.add(packageName))
              xposed.log(Log.WARN, TAG, "Native rule delivery left unchanged for $packageName", failure)
            original
          }
        }
      })
  }

  // Authorization runs with the incoming Binder identity. Resolve shared per-user entries
  // with consistent package visibility, scoped to that authorized user's profile.
  private fun resolveForUser(host: Context, uid: Int, intent: Intent): android.content.pm.ActivityInfo? {
    val token = Binder.clearCallingIdentity()
    return try {
      val user = UserHandle.getUserHandleForUid(uid)
      val scoped = NativeMonetPlatformMembers.userContext.invoke(host, user, 0) as Context
      scoped.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(0))?.activityInfo
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }

  @Synchronized fun start() {
    if (resolutions != null) return
    resolutions = NavigationResolutionCache()
    try {
      val source = xposed.getRemotePreferences(NavigationBackdropPreferences.GROUP)
      preferences = source
      source.registerOnSharedPreferenceChangeListener(listener)
      refresh(source)
    } catch (failure: Exception) {
      resolutions = null
      choice = NavigationBackdropChoice()
      val _ = runCatching { preferences?.unregisterOnSharedPreferenceChangeListener(listener) }
      preferences = null
      xposed.log(Log.WARN, TAG, "Navigation backdrop preferences unavailable; keeping OEM behavior", failure)
    }
  }

  @Synchronized fun stop() {
    val retired = resolutions
    resolutions = null
    retired?.clear()
    choice = NavigationBackdropChoice()
    val _ = runCatching { preferences?.unregisterOnSharedPreferenceChangeListener(listener) }
    preferences = null
    reported.clear()
  }

  @Synchronized private fun refresh(source: SharedPreferences) {
    if (resolutions == null || preferences !== source) return
    val updated = try { NavigationBackdropPreferences.read(source) }
      catch (_: Exception) { NavigationBackdropChoice() }
    if (choice != updated) {
      choice = updated
      reported.clear()
      onChoiceChanged()
    }
  }

  fun fingerprint(): String = choice.fingerprint()

  companion object {
    const val HOOK_ID = "keihome_native_navigation_rules"
    const val TAG = "KeiHomeNavBackdrop"
  }
}

/** Null package keys identify the default Home lookup. Null results also expire. */
internal class NavigationResolutionCache(
  private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
  private data class Key(val userId: Int, val packageName: String?)
  private data class Entry(val value: String?, val timestamp: Long)
  private var entries = LinkedHashMap<Key, Entry>(64, 0.75f, true)

  fun resolve(userId: Int, packageName: String?, lookup: () -> String?): String? {
    val key = Key(userId, packageName)
    val started = clock()
    val snapshot = synchronized(this) {
      entries[key]?.let { if (started - it.timestamp < 30_000) return it.value }
      entries
    }
    // PackageManager may block. Other Binder calls can still serve cache hits.
    val value = lookup()
    synchronized(this) {
      if (entries === snapshot && (entries[key]?.timestamp ?: Long.MIN_VALUE) <= started) {
        entries[key] = Entry(value, started)
        if (entries.size > 64) entries.remove(entries.keys.first())
      }
    }
    return value
  }

  @Synchronized fun clear() {
    entries = LinkedHashMap(64, 0.75f, true)
  }
}
