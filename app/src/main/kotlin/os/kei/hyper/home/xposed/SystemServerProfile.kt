package os.kei.hyper.home.xposed

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.Configuration
import android.os.IBinder
import android.os.IInterface
import android.os.RemoteCallbackList
import android.os.UserHandle
import android.os.UserManager
import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import os.kei.hyper.home.data.SupportedLaunchers

internal data class LauncherListener(
  val cookie: Any,
  val owner: UserHandle,
  val callback: IInterface,
  val userId: Int,
  val packageName: String,
)

internal data class SystemServerProfile(
  val launcherClass: Class<*>,
  val cookieClass: Class<*>,
  val callbackClass: Class<*>,
  val registerListener: Method,
  val updateConfiguration: Method,
  val getGlobalConfiguration: Method,
  val extraConfiguration: Field?,
  val themeChangedFlags: Field?,
  val context: Field,
  val listeners: Field,
  val registeredCallbacks: RegisteredCallbackReader,
  val cookiePackage: Field,
  val cookieUser: Field,
  val cookieUid: Field,
  val isEnabledProfile: Method,
  val isPackageVisible: Method,
  val onPackageChanged: Method,
  /** Optional: a missing batch callback keeps the per-package refresh. */
  val onPackagesUnsuspended: Method?,
  val onShortcutChanged: Method,
  val shortcutSliceConstructor: Constructor<*>,
  val getEnabledProfiles: Method,
  val userId: Method,
  val userHandle: Method,
) {
  // This runs only in system_server; unavailable internals are treated as unsupported.
  @SuppressLint("BlockedPrivateApi")
  fun findExistingService(loader: ClassLoader): Any? = try {
    val internal = Class.forName(
      "com.android.server.pm.LauncherAppsService\$LauncherAppsServiceInternal", false, loader,
    )
    val localServices = Class.forName("com.android.server.LocalServices", false, loader)
    val local = localServices.getDeclaredMethod("getService", Class::class.java)
      .invoke(null, internal)
    val owner = local?.javaClass?.declaredFields?.singleOrNull {
      !Modifier.isStatic(it.modifiers) && it.type == launcherClass
    } ?: return null
    owner.isAccessible = true
    owner.get(local)?.takeIf { launcherClass.isInstance(it) }
  } catch (_: Throwable) {
    null
  }

  fun resolveContext(launcherService: Any?): Context? =
    launcherService?.let { context.get(it) } as? Context

  fun readUiMode(activityTaskManager: Any?): Int? = try {
    (getGlobalConfiguration.invoke(activityTaskManager) as? Configuration)?.uiMode
  } catch (_: Throwable) {
    null
  }

  fun iconThemeChanged(activityTaskManager: Any?): Boolean = try {
    val configuration = getGlobalConfiguration.invoke(activityTaskManager)
    val extra = extraConfiguration?.get(configuration)
    hasIconThemeChangedFlag(extra, themeChangedFlags)
  } catch (_: Exception) {
    false
  }

  fun snapshotListeners(launcherService: Any, context: Context): List<LauncherListener>? {
    @Suppress("UNCHECKED_CAST")
    val callbacks = listeners.get(launcherService) as? RemoteCallbackList<IInterface>
      ?: return null
    val entries = registeredCallbacks.snapshot(callbacks) ?: return null
    val result = mutableListOf<LauncherListener>()
    for (entry in entries) {
      val cookie = entry.cookie ?: continue
      if (!cookieClass.isInstance(cookie)) continue
      val name = cookiePackage.get(cookie) as? String ?: continue
      if (!SupportedLaunchers.isSupported(name)) continue
      val owner = cookieUser.get(cookie) as? UserHandle ?: continue
      val uid = cookieUid.getInt(cookie)
      val callbackUser = userId.invoke(
        UserHandle.getUserHandleForUid(uid),
      ) as Int
      if (callbackUser != userId.invoke(owner) as Int) continue
      val verifiedUid = runCatching {
        val pm = NativeMonetPlatformMembers.forUser(context, callbackUser).packageManager
        SupportedLaunchers.installedSystemLauncherInfo(pm, name)?.uid
      }.getOrNull()
      if (verifiedUid != uid) continue
      val callback = entry.callback as? IInterface ?: continue
      if (!callbackClass.isInstance(callback)) continue
      result += LauncherListener(cookie, owner, callback, callbackUser, name)
    }
    return result.groupBy { it.userId }.flatMap { (user, listeners) ->
      if (listeners.all { it.packageName == listeners.first().packageName }) return@flatMap listeners
      val active = runCatching {
        NativeMonetLauncherIdentity.forUserIncludingOpenMiuiHome(context, user)?.packageName
      }.getOrNull()
      listeners.filter { it.packageName == active }.ifEmpty { listeners }
    }
  }

  fun enabledProfiles(manager: UserManager, owner: UserHandle): List<UserHandle>? {
    val ownerId = userId.invoke(owner) as Int
    val profiles = getEnabledProfiles.invoke(manager, ownerId) as? List<*>
      ?: return null
    return profiles.mapNotNull { info ->
      if (info == null) null else userHandle.invoke(info) as? UserHandle
    }
  }

  companion object {
    fun resolve(loader: ClassLoader): SystemServerProfile {
      val launcher = Class.forName(
        "com.android.server.pm.LauncherAppsService\$LauncherAppsImpl", false, loader,
      )
      val cookie = Class.forName(
        "com.android.server.pm.LauncherAppsService\$BroadcastCookie", false, loader,
      )
      val callback = Class.forName("android.content.pm.IOnAppsChangedListener", false, loader)
      val activityTaskManager = Class.forName(
        "com.android.server.wm.ActivityTaskManagerService", false, loader,
      )
      val userInfo = Class.forName("android.content.pm.UserInfo", false, loader)
      val shortcutSliceClass = Class.forName(
        "android.content.pm.ParceledListSlice",
        false,
        loader,
      )
      val shortcutSliceConstructor = shortcutSliceClass
        .getConstructor(List::class.java)
        .apply { isAccessible = true }
      fun Class<*>.method(name: String, vararg args: Class<*>): Method =
        getDeclaredMethod(name, *args).apply { isAccessible = true }
      fun Class<*>.field(name: String): Field =
        getDeclaredField(name).apply { isAccessible = true }

      val updateConfiguration = activityTaskManager.method(
        "updateGlobalConfigurationLocked",
        Configuration::class.java,
        Boolean::class.javaPrimitiveType!!,
        Boolean::class.javaPrimitiveType!!,
        Int::class.javaPrimitiveType!!,
      )
      require(updateConfiguration.returnType == Int::class.javaPrimitiveType)
      val listeners = launcher.field("mListeners")
      require(RemoteCallbackList::class.java.isAssignableFrom(listeners.type))
      val registeredCallbacks = RegisteredCallbackReader.resolve(
        RemoteCallbackList::class.java,
        Class.forName("android.util.ArrayMap", false, RemoteCallbackList::class.java.classLoader),
        IInterface::class.java,
        IBinder::class.java,
      )
      val extraConfiguration = runCatching { Configuration::class.java.field("extraConfig") }.getOrNull()
      val themeChangedFlags = resolveThemeChangedFlagsField(extraConfiguration?.type, loader)
      return SystemServerProfile(
        launcherClass = launcher,
        cookieClass = cookie,
        callbackClass = callback,
        registerListener = launcher.method(
          "addOnAppsChangedListener", String::class.java, callback,
        ),
        updateConfiguration = updateConfiguration,
        getGlobalConfiguration = activityTaskManager.method("getGlobalConfiguration"),
        extraConfiguration = extraConfiguration,
        themeChangedFlags = themeChangedFlags,
        context = launcher.field("mContext"),
        listeners = listeners,
        registeredCallbacks = registeredCallbacks,
        cookiePackage = cookie.field("packageName"),
        cookieUser = cookie.field("user"),
        cookieUid = cookie.field("callingUid"),
        isEnabledProfile = launcher.method(
          "isEnabledProfileOf", cookie, UserHandle::class.java, String::class.java,
        ),
        isPackageVisible = launcher.method(
          "isPackageVisibleToListener", String::class.java, cookie, UserHandle::class.java,
        ),
        onPackageChanged = callback.method(
          "onPackageChanged", UserHandle::class.java, String::class.java,
        ),
        onPackagesUnsuspended = runCatching {
          callback.method("onPackagesUnsuspended", UserHandle::class.java, Array<String>::class.java)
        }.getOrNull(),
        onShortcutChanged = callback.method(
          "onShortcutChanged",
          UserHandle::class.java,
          String::class.java,
          shortcutSliceClass,
        ),
        shortcutSliceConstructor = shortcutSliceConstructor,
        getEnabledProfiles = UserManager::class.java.method(
          "getEnabledProfiles", Int::class.javaPrimitiveType!!,
        ),
        userId = UserHandle::class.java.method("getIdentifier"),
        userHandle = userInfo.method("getUserHandle"),
      )
    }

    internal const val THEME_FLAG_ICON = 8L

    internal fun findFieldInHierarchy(type: Class<*>?, name: String): Field? {
      var cursor = type
      while (cursor != null) {
        try {
          return cursor.getDeclaredField(name).apply { isAccessible = true }
        } catch (_: NoSuchFieldException) {
          cursor = cursor.superclass
        }
      }
      return null
    }

    /**
     * On HyperOS 4, `Configuration.extraConfig` has the declared interface type
     * `android.content.res.IMiuiConfiguration` while the runtime instance is
     * `android.content.res.MiuiConfiguration`. Resolving against the interface alone throws
     * `NoSuchFieldException`, so fall back to the concrete `MiuiConfiguration` class.
     */
    internal fun resolveThemeChangedFlagsField(extraConfigType: Class<*>?, loader: ClassLoader?): Field? =
      findFieldInHierarchy(extraConfigType, "themeChangedFlags")
        ?: runCatching {
          Class.forName("android.content.res.MiuiConfiguration", false, loader)
        }.getOrNull()?.let { findFieldInHierarchy(it, "themeChangedFlags") }

    internal fun hasIconThemeChangedFlag(extra: Any?, preResolvedField: Field?): Boolean {
      if (extra == null) return false
      val field = preResolvedField?.takeIf { it.declaringClass.isInstance(extra) }
        ?: findFieldInHierarchy(extra.javaClass, "themeChangedFlags")
        ?: return false
      return ((field.get(extra) as? Number)?.toLong() ?: 0L) and THEME_FLAG_ICON != 0L
    }
  }
}
