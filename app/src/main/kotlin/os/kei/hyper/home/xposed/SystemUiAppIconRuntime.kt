package os.kei.hyper.home.xposed

import android.annotation.SuppressLint
import android.app.Notification
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.graphics.drawable.Drawable
import android.os.Looper
import android.os.Process
import android.util.Log
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.iconpack.validDottedName
import org.luckypray.dexkit.annotations.DexKitExperimentalApi
import org.luckypray.dexkit.result.FieldUsingType
import org.luckypray.dexkit.result.MethodData

internal const val SYSTEM_UI_APP_ICON_HOOK_ID = "systemui.app-icons.get-bitmap.v1"

/**
 * Small SystemUI boundary for app icons.
 *
 * The hook only replaces a memory-cache hit from [CrossSurfaceIconCache]. A miss always
 * executes the original SystemUI path, so notification badges, work-profile styling, and
 * OEM-specific icon fallbacks remain owned by SystemUI.
 */
internal class SystemUiAppIconRuntime(
  private val context: Context,
  private val loader: ClassLoader,
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val replace: (Method, String, XposedInterface.Hooker) -> Unit,
  private val deoptimize: (Method) -> Boolean,
  private val reportFailure: (String, Throwable) -> Unit,
  private val sharedStore: ProcessThemeIconStore? = null,
  private val report: (Int, String, String) -> Unit = { priority, tag, message ->
    Log.println(priority, tag, message)
    Unit
  },
) {
  @Volatile private var cache: CrossSurfaceIconCache? = null
  @Volatile private var statusBar: SystemUiStatusBarIconRuntime? = null
  @Volatile private var folded: SystemUiFoldedIconReplay? = null
  @Volatile private var nativeCaches: SystemUiNativeIconCaches? = null
  private class FoldedSource(val bitmap: java.lang.ref.WeakReference<Bitmap>, val usedSnapshot: Boolean)
  private val foldGuard = SystemUiHookGuard { reportFailure("native folded icon payload", it) }
  private val foldedRequest = ThreadLocal<Boolean>()
  private val foldedSources = LinkedHashMap<String, FoldedSource>()
  private var foldedInitialized = false
  private val foldedForceRebuild = AtomicBoolean()
  @Volatile private var notificationRows: SystemUiNotificationRowReplay? = null
  @Volatile private var notificationProfile: SystemUiNotificationAppIconProfile? = null
  @Volatile private var configControllerListenersField: java.lang.reflect.Field? = null
  @Volatile private var configControllerRef: java.lang.ref.WeakReference<Any>? = null
  @Volatile private var island: SystemUiIslandAppIconAdapter? = null
  @Volatile private var islandCacheField: java.lang.reflect.Field? = null
  private val islandLock = Any()
  @Volatile private var stopped = false
  private val currentUser = Process.myUid() / 100000
  private val guard = SystemUiHookGuard { reportFailure("notification app icon lookup", it) }
  private val rowGuard = SystemUiHookGuard { reportFailure("native notification row replay", it) }
  private val configGuard = SystemUiHookGuard { reportFailure("SystemUI configuration dark-mode sync", it) }
  private class Request { var name: String? = null }
  private data class Profile(val bitmap: Method, val consumer: Method)
  private data class NativeRefreshState(
    val stamp: ThemeFileStamp?,
    val nightMask: Int,
    val paletteRevision: Long,
  )
  private val request = ThreadLocal<Request>()
  private val nativeRequest = ThreadLocal<android.service.notification.StatusBarNotification>()
  private val bindings = SystemUiAppIconBindings()
  private val boundLogged = AtomicBoolean()
  private val existingHeaderLogged = AtomicBoolean()
  private val appliedLogged = AtomicBoolean()
  private val customLogged = AtomicBoolean()
  private val statusBarLogged = AtomicBoolean()
  private val configHookLogged = AtomicBoolean()
  private val replayGate = MainThreadReplayGate(onReplay = {
    if (stopped || !lifecycle.enter()) return@MainThreadReplayGate
    try {
      bindings.snapshot().forEach { bound -> guard.run(Unit) { apply(bound) } }
      statusBar?.replay()
      folded?.request()
      rowGuard.run(Unit) {
        val refreshed = notificationRows?.replay() ?: 0
        if (refreshed > 0) report(Log.INFO, TAG, "Native notification handoff rows refreshed=$refreshed")
      }
    } finally { lifecycle.leave() }
  })

  private val pendingNativeRefreshEpoch = java.util.concurrent.atomic.AtomicLong(-1L)
  private val lastNativeRefreshEpoch = java.util.concurrent.atomic.AtomicLong(-1L)
  @Volatile private var lastNativeRefreshState: NativeRefreshState? = null
  @Volatile private var lastDeliveredNightMask: Int = android.content.res.Configuration.UI_MODE_NIGHT_UNDEFINED
  @Volatile private var lastNativeDescriptorsRefreshed = false

  /**
   * Main thread, like the framework's own theme-change check: ThemeZipFile readers are not
   * synchronized with its reopen, and SystemUI reads native icons on this thread.
   */
  private val nativeQueued = AtomicBoolean()
  private val refreshNative = Runnable {
    nativeQueued.set(false)
    if (stopped || !lifecycle.enter()) return@Runnable
    try {
      val epoch = pendingNativeRefreshEpoch.get()
      if (epoch >= 0L && lastNativeRefreshEpoch.getAndSet(epoch) == epoch) return@Runnable
      val state = currentNativeRefreshState()
      if (state == lastNativeRefreshState) return@Runnable
      guard.run(Unit) {
        val dropped = refreshNativeCachesAndClearNotificationIcons(state)
        finishNativeRefresh(dropped, configControllerRef?.get())
      }
    } finally { lifecycle.leave() }
  }

  private fun currentNativeRefreshState(nightMaskOverride: Int? = null): NativeRefreshState {
    val deliveredNight = lastDeliveredNightMask
    val resolvedNight = nightMaskOverride
      ?: deliveredNight.takeIf { it != android.content.res.Configuration.UI_MODE_NIGHT_UNDEFINED }
      ?: (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK)
    return NativeRefreshState(
      stamp = sharedStore?.archive?.currentStamp(),
      nightMask = resolvedNight,
      paletteRevision = cache?.paletteRevision ?: 0L,
    )
  }

  private fun refreshNativeCachesAndClearNotificationIcons(state: NativeRefreshState): List<Pair<String, Bitmap>> {
    lastNativeRefreshState = state
    val dropped = nativeCaches?.refresh().orEmpty()
    report(Log.INFO, TAG, "Native app-icon caches refreshed; dropped=${dropped.size}")
    clearIslandNativeCache()
    clearPipelineNotificationAppIcons()
    foldedForceRebuild.set(true)
    return dropped
  }

  private fun finishNativeRefresh(dropped: List<Pair<String, Bitmap>>, controller: Any?) {
    if (controller != null) adoptIconManagerFromController(controller)
    syncPipelineRowsToReplay()
    val refreshedEntries = statusBar?.refreshAllEntries() ?: -1
    lastNativeDescriptorsRefreshed = refreshedEntries >= 0
    if (refreshedEntries < 0) {
      statusBar?.adoptNative(dropped)
      statusBar?.rescanUnbound()
    }
    queueReplay(refreshRows = true)
  }

  private fun clearPipelineNotificationAppIcons() {
    val profile = notificationProfile ?: return
    val entries = statusBar?.liveEntries() ?: return
    for (entry in entries) {
      val sbn = profile.entryNotification(entry) ?: continue
      profile.clearCached(sbn)
    }
  }

  private fun syncPipelineRowsToReplay() {
    val profile = notificationProfile ?: return
    val rows = notificationRows ?: return
    val entries = statusBar?.liveEntries() ?: return
    for (entry in entries) {
      val row = profile.entryRow(entry) ?: continue
      val sbn = profile.entryNotification(entry) ?: continue
      val name = profile.identity(sbn, currentUser) ?: continue
      rows.rememberRow(row, sbn, name)
    }
  }

  private fun adoptIconManagerFromController(controller: Any) {
    val runtime = statusBar ?: return
    if (runtime.hasOwner()) return
    val listenersField = configControllerListenersField ?: return
    if (!listenersField.declaringClass.isInstance(controller)) return
    val ownerType = runtime.ownerClass
    try {
      val raw = listenersField.get(controller) as? List<*> ?: return
      val snapshot = synchronized(raw) { raw.toList() }
      for (listener in snapshot.take(256)) {
        if (listener == null) continue
        if (ownerType.isInstance(listener)) {
          runtime.adoptOwner(listener)
          return
        }
        val fields = listener.javaClass.declaredFields
        for (field in fields) {
          if (Modifier.isStatic(field.modifiers) || !ownerType.isAssignableFrom(field.type)) continue
          field.isAccessible = true
          val candidate = field.get(listener)
          if (candidate != null && ownerType.isInstance(candidate)) {
            runtime.adoptOwner(candidate)
            return
          }
        }
      }
    } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
    }
  }

  private fun installConfigurationControllerHook(hostLoader: ClassLoader) {
    configGuard.run(Unit) {
      val controllerClass = Class.forName(
        "com.android.systemui.statusbar.phone.ConfigurationControllerImpl", false, hostLoader,
      )
      val onConfigChanged = controllerClass.getDeclaredMethod(
        "onConfigurationChanged", android.content.res.Configuration::class.java,
      )
      check(!Modifier.isStatic(onConfigChanged.modifiers) && onConfigChanged.returnType == Void.TYPE)
      val uiModeField = controllerClass.getDeclaredField("uiMode").apply {
        check(!Modifier.isStatic(modifiers) && type == Int::class.javaPrimitiveType)
        isAccessible = true
      }
      val listenersField = controllerClass.getDeclaredField("listeners").apply {
        check(!Modifier.isStatic(modifiers) && List::class.java.isAssignableFrom(type))
        isAccessible = true
      }
      configControllerListenersField = listenersField
      replace(onConfigChanged, "$HOOK_ID.config-controller.v1") { chain ->
        val controller = chain.thisObject
        val incoming = chain.getArg(0) as? android.content.res.Configuration
        if (stopped || controller == null || incoming == null ||
          Looper.myLooper() != Looper.getMainLooper() || !lifecycle.enter()
        ) {
          return@replace chain.proceed()
        }
        try {
          configControllerRef = java.lang.ref.WeakReference(controller)
          var nightChanged = false
          var shouldRefreshNative = false
          var dropped: List<Pair<String, Bitmap>> = emptyList()
          configGuard.run(Unit) {
            if (statusBar?.hasOwner() != true) adoptIconManagerFromController(controller)
            val previousNight = uiModeField.getInt(controller) and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            val nextNight = incoming.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            if (nextNight != android.content.res.Configuration.UI_MODE_NIGHT_UNDEFINED) {
              lastDeliveredNightMask = nextNight
            }
            nightChanged = nextNight != android.content.res.Configuration.UI_MODE_NIGHT_UNDEFINED &&
              nextNight != previousNight
            cache?.onHostConfigurationChanged(incoming)
            if (nightChanged) {
              // Refresh ThemeResources, AppIconsManager caches, and stale ExpandedNotification.mAppIcon
              // synchronously BEFORE ConfigurationController dispatches ViewConfigCoordinator.onUiModeChanged().
              // Deduplicate across multiple HyperOS ConfigurationControllerImpl instances (main/subscreen).
              val state = currentNativeRefreshState(nightMaskOverride = nextNight)
              if (state != lastNativeRefreshState) {
                shouldRefreshNative = true
                dropped = refreshNativeCachesAndClearNotificationIcons(state)
              }
            }
          }
          val result = chain.proceed()
          if (!stopped && (shouldRefreshNative || (nightChanged && !lastNativeDescriptorsRefreshed && statusBar?.hasOwner() == true))) {
            configGuard.run(Unit) {
              finishNativeRefresh(dropped, controller)
            }
          }
          result
        } finally {
          lifecycle.leave()
        }
      }
      logOnce(configHookLogged, "SystemUI configuration uiMode icon-refresh boundary enabled")
    }
  }

  private fun clearIslandNativeCache() {
    val field = islandCacheField ?: return
    try {
      val sparse = field.get(null) as? android.util.SparseArray<*> ?: return
      synchronized(sparse) {
        val map = sparse.get(currentUser) as? MutableMap<*, *> ?: return@synchronized
        synchronized(map) { map.clear() }
      }
    } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
    }
  }

  // Injected SystemUI hooks require LSPosed hidden-API access; the app UI does not call this path.
  @SuppressLint("BlockedPrivateApi", "SoonBlockedPrivateApi")
  fun start(dexSession: SystemUiDexKitSession? = null) {
    check(Looper.myLooper() != Looper.getMainLooper())
    check(cache == null && !stopped) { "SystemUI app icon runtime already started or stopped" }
    val hostApkPath = runCatching {
      context.packageManager.getApplicationInfo(HOST_PACKAGE, 0).sourceDir
    }.getOrNull()
    val profileCache = SystemUiAppIconProfilesCache.Session(context.codeCacheDir, hostApkPath)
    try {
      startWithProfiles(dexSession, profileCache)
    } finally {
      profileCache.flushIfDirty()
    }
  }

  @SuppressLint("BlockedPrivateApi", "SoonBlockedPrivateApi")
  private fun startWithProfiles(
    dexSession: SystemUiDexKitSession?,
    profileCache: SystemUiAppIconProfilesCache.Session,
  ) {
    val profile = resolveProfile(dexSession, profileCache)
    // Match the tracked-view bound so replay cannot churn a smaller wanted set.
    val iconCache = CrossSurfaceIconCache(context, maxEntries = 64,
      systemPaletteEvents = true, refreshOnMinute = true, notifyOnMiss = true, watchThemeArchive = true,
      beforeAppearanceReload = {
        sharedStore?.let { pendingNativeRefreshEpoch.set(it.revision.get()) }
        if (nativeQueued.compareAndSet(false, true) && !replayGate.post(refreshNative)) {
          nativeQueued.set(false)
        }
      },
      sharedStore = sharedStore,
      onReady = { queueReplay(refreshRows = false) })
    cache = iconCache
    replace(profile.bitmap, HOOK_ID) { chain -> intercept(chain) }
    foldGuard.run(Unit) {
      val native = SystemUiFoldedIconProfile.resolve(context, profile.bitmap.declaringClass, dexSession, profileCache)
      report(Log.INFO, TAG, "Native folded icon graph verified; existing-owner lookup=${native.discoversExisting}")
      folded = SystemUiFoldedIconReplay(replayGate.handler) {
        if (!stopped && lifecycle.enter()) try {
          foldGuard.run(Unit) {
            val dependencies = synchronized(foldedSources) { foldedSources.toMap() }
            val forced = foldedForceRebuild.getAndSet(false)
            if (foldedInitialized && !forced && dependencies.none { (name, previous) ->
              val current = cache?.peek(name)?.takeUnless { it.isRecycled }
              (current != null && current !== previous.bitmap.get()) ||
                (current == null && previous.usedSnapshot && cache?.isMissing(name) == true)
            }) return@run
            val count = native.rebuild()
            if (count > 0) {
              foldedInitialized = true
              report(Log.INFO, TAG, "Native folded icon payload refresh requested=$count")
            }
          }
        } finally { lifecycle.leave() }
      }
      replace(native.send, "$HOOK_ID.folded-native-owner.v1") { chain ->
        if (!stopped) foldGuard.run(Unit) { native.remember(chain.thisObject) }
        val previous = foldedRequest.get()
        foldedRequest.set(true)
        try { chain.proceed() } finally {
          if (previous == null) foldedRequest.remove() else foldedRequest.set(previous)
        }
      }
      replace(native.producer, "$HOOK_ID.drawable-producer.v1") { chain ->
        val original = chain.proceed()
        if (stopped || !lifecycle.enter()) original else try {
          guard.run(original) {
            val name = chain.getArg(0) as? String ?: return@run original
            val user = chain.getArg(1) as? Int ?: return@run original
            val info = chain.getArg(2) as? android.content.pm.ApplicationInfo
            if (user != currentUser || name.length > 240 || !validDottedName(name)) return@run original
            if (info != null && (info.packageName != name ||
                SystemUiAppIconIdentity.name(info, currentUser, name) == null)) return@run original
            val snapshot = cache?.get(name)?.takeUnless { it.isRecycled }
            val result = snapshot?.let { android.graphics.drawable.BitmapDrawable(context.resources, it) } ?: original
            if (result != null) bindings.remember(result, name)
            if (snapshot != null) bindings.remember(snapshot, name)
            if (foldedRequest.get() == true) synchronized(foldedSources) {
              foldedSources.remove(name)
              foldedSources[name] = FoldedSource(java.lang.ref.WeakReference(snapshot), snapshot != null)
              while (foldedSources.size > 64) foldedSources.remove(foldedSources.keys.first())
            }
            result
          }
        } finally { lifecycle.leave() }
      }
    }
    replace(profile.consumer, "$HOOK_ID.consumer", ::consume)
    val cachedProfile = SystemUiHookGuard { reportFailure("notification app-icon profile", it) }
      .run<SystemUiNotificationAppIconProfile?>(null) {
        SystemUiNotificationAppIconProfile.resolve(context, loader, dexSession, profileCache)
      }
    notificationProfile = cachedProfile
    if (cachedProfile != null) {
      val failedCallers = cachedProfile.callers.filterNot(deoptimize)
      val deoptimizedCount = cachedProfile.callers.size - failedCallers.size
      if (failedCallers.isNotEmpty()) {
        report(
          Log.WARN,
          TAG,
          "Cached notification app-icon caller deoptimization incomplete ($deoptimizedCount/${cachedProfile.callers.size}): " +
            failedCallers.joinToString { "${it.declaringClass.simpleName}.${it.name}" },
        )
      }
      notificationRows = rowGuard.run<SystemUiNotificationRowReplay?>(null) {
        val row = Class.forName(
          "com.android.systemui.statusbar.notification.row.ExpandableNotificationRow", false,
          cachedProfile.method.declaringClass.classLoader)
        check(android.view.View::class.java.isAssignableFrom(row))
        val rebind = row.getDeclaredMethod("reInflateViews")
        check(!Modifier.isStatic(rebind.modifiers) && rebind.returnType == Void.TYPE)
        SystemUiNotificationRowReplay(row.asSubclass(android.view.View::class.java), rebind,
          currentUser, { cache?.isSettled() == true }, { queueReplay() }, limit = 128)
      }
      cachedProfile.customMethod?.let { custom -> replace(custom, "$HOOK_ID.native-custom-header.v1") { chain ->
        val result = chain.proceed()
        if (!stopped && result is Drawable && lifecycle.enter()) {
          try { guard.run(Unit) {
            val notification = nativeRequest.get() ?: return@run
            if (notification.notification !== chain.getArg(0)) return@run
            cachedProfile.customIdentity(notification, currentUser)?.let {
              bindings.remember(result, it)
              logOnce(customLogged, "Authenticated custom application-header icon captured")
            }
          } } finally { lifecycle.leave() }
        }
        result
      } }
      replace(cachedProfile.method, "$HOOK_ID.native-cached-header.v1") {
        bindNative(it, cachedProfile)
      }
      report(
        Log.INFO,
        TAG,
        "Cached notification app-icon boundary enabled (callersDeoptimized=$deoptimizedCount/${cachedProfile.callers.size})",
      )
    }
    try {
      val statusLoader = requireNotNull(profile.bitmap.declaringClass.classLoader)
      val statusProfile = SystemUiStatusBarIconProfile.resolve(context, statusLoader, dexSession)
      val nativeManager = requireNotNull(statusProfile.nativeManager).invoke(null,
        statusProfile.nativeCaches.first().declaringClass)
      val descriptorType = statusProfile.descriptorIcon.declaringClass
      val preload = SystemUiHookGuard { reportFailure("status-bar weather preload", it) }
        .run<((Any, Drawable) -> Any)?>(null) {
          val method = descriptorType.getMethod("clone")
          val field = descriptorType.getField("preloadedIcon")
          check(method.returnType === descriptorType && field.type == Drawable::class.java &&
            !Modifier.isStatic(field.modifiers) && !Modifier.isFinal(field.modifiers))
          val copy: (Any, Drawable) -> Any = { descriptor, icon ->
            requireNotNull(method.invoke(descriptor)).also { field.set(it, icon) }
          }
          copy
        }
      val runtime = SystemUiStatusBarIconRuntime(context, statusProfile, lifecycle, currentUser,
        { name -> cache?.get(name) }, { failure -> reportFailure("status-bar app icon", failure) },
        ready = ::queueReplay, nativeManagerInstance = nativeManager,
        onBootstrap = { message -> report(Log.INFO, TAG, message) },
        snapshotMissing = { name -> cache?.isMissing(name) == true },
        withWeatherPreload = preload,
        onExistingImage = { view ->
          if (cachedProfile != null) rowGuard.run(Unit) {
            val notification = cachedProfile.existingNotification(view) ?: return@run
            bindExistingHeader(view, notification, cachedProfile)
          }
        })
      statusBar = runtime
      SystemUiHookGuard { reportFailure("native icon caches", it) }.run(Unit) {
        val ownerType = statusProfile.nativeCaches.first().declaringClass
        val knownCaches = statusProfile.nativeCaches.toSet()
        // Strictly clear verified HyperOS AppIconsManager auxiliary icon caches rather than
        // arbitrary SparseArray/Map host state that could hold non-cache configuration.
        val verifiedAuxCacheNames = setOf("mIconStyledCache", "mCustomAppIconCache")
        val extraCaches = ownerType.declaredFields.filter { field ->
          !Modifier.isStatic(field.modifiers) && field !in knownCaches &&
            field.name in verifiedAuxCacheNames &&
            (field.type === android.util.SparseArray::class.java || Map::class.java.isAssignableFrom(field.type))
        }.onEach { it.isAccessible = true }
        nativeCaches = SystemUiNativeIconCaches(
          requireNotNull(nativeManager), statusProfile.nativeCaches, currentUser,
          extraCaches = extraCaches,
        )
      }
      replace(statusProfile.consumer, "$HOOK_ID.statusbar-descriptor.v1") { chain ->
        val owner = chain.thisObject ?: return@replace chain.proceed()
        val entry = chain.getArg(0) ?: return@replace chain.proceed()
        runtime.descriptor(owner, entry, chain.getArg(1) as Boolean) { chain.proceed() }
      }
      replace(statusProfile.drawable, "$HOOK_ID.statusbar-drawable.v1") { chain ->
        val view = chain.thisObject as? ImageView ?: return@replace chain.proceed()
        val descriptor = chain.getArg(0) ?: return@replace chain.proceed()
        runtime.drawable(view, descriptor) {
          if (it === descriptor) chain.proceed() else chain.proceed(arrayOf(it))
        }
      }
      logOnce(statusBarLogged, "Status-bar app-icon descriptor and native refresh boundaries enabled")
    } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
      statusBar?.requestStop()
      statusBar = null
      reportFailure("status-bar app icon profile", failure)
    }
    installConfigurationControllerHook(requireNotNull(profile.bitmap.declaringClass.classLoader))
    replace(Icon::class.java.getDeclaredMethod("createWithBitmap", Bitmap::class.java),
      "$HOOK_ID.bitmap-provenance.v1") { chain ->
      val result = chain.proceed()
      val bitmap = chain.getArg(0) as? Bitmap
      val icon = result as? Icon
      if (!stopped && bitmap != null && icon != null && lifecycle.enter()) {
        try { guard.run(Unit) {
          bindings.rememberCreated(bitmap, icon)
          statusBar?.created(bitmap, icon)
        } } finally { lifecycle.leave() }
      }
      result
    }
    replace(Icon::class.java.getDeclaredMethod("loadDrawableAsUser", Context::class.java,
      Int::class.javaPrimitiveType), "$HOOK_ID.user-drawable-provenance.v1") { chain ->
      val result = chain.proceed()
      val icon = chain.thisObject as? Icon
      if (!stopped && icon != null && result is Drawable && lifecycle.enter()) {
        try {
          guard.run(Unit) { bindings.rememberLoaded(icon, result) }
          statusBar?.loaded(icon, result) ?: result
        } finally { lifecycle.leave() }
      } else result
    }
    replace(ImageView::class.java.getDeclaredMethod("setImageBitmap", Bitmap::class.java),
      "$HOOK_ID.setImageBitmap-provenance.v1") { chain -> bind(chain, async = false) }
    for (name in listOf("setImageIcon", "setImageIconAsync")) {
      val method = ImageView::class.java.getDeclaredMethod(name, Icon::class.java)
      replace(method, "$HOOK_ID.$name") { chain -> bind(chain, name.endsWith("Async")) }
    }
    replace(ImageView::class.java.getDeclaredMethod("setImageDrawable", Drawable::class.java),
      "$HOOK_ID.setImageDrawable") { chain -> bind(chain, async = false) }
    replace(Icon::class.java.getDeclaredMethod("loadDrawable", Context::class.java),
      "$HOOK_ID.loadHeaderDrawable") { chain ->
      val result = chain.proceed()
      if (!stopped && lifecycle.enter()) {
        try { guard.run(Unit) {
          val icon = chain.thisObject as? Icon
          val drawable = result as? Drawable
          if (icon != null && drawable != null) bindings.rememberLoaded(icon, drawable)
        } } finally { lifecycle.leave() }
      }
      result
    }
    for ((name, type) in listOf(
      "setImageResource" to Int::class.javaPrimitiveType!!,
      "setImageURI" to android.net.Uri::class.java,
      "setImageResourceAsync" to Int::class.javaPrimitiveType!!,
      "setImageURIAsync" to android.net.Uri::class.java,
    )) {
      val method = ImageView::class.java.getDeclaredMethod(name, type)
      replace(method, "$HOOK_ID.$name") { chain ->
        if (!stopped && !replayGate.isWriting) {
          (chain.thisObject as? ImageView)?.let { view -> guard.run(Unit) { bindings.clear(view) } }
        }
        chain.proceed()
      }
    }
    // Optional plugin capability. Its custom picture/media paths never enter this factory.
    var islandAdapter: SystemUiIslandAppIconAdapter? = null
    try {
      val islandProfile = SystemUiIslandAppIconProfile.resolve(context, loader, dexSession, profileCache)
      val adapter = SystemUiIslandAppIconAdapter(currentUser, lifecycle,
        snapshot = { name -> cache?.get(name) },
        remember = { drawable, name -> bindings.remember(drawable, name) },
        onFailure = { reportFailure("Super Island application icon lookup", it) })
      islandAdapter = adapter
      synchronized(islandLock) {
        check(!stopped) { "Application icon runtime retired during Super Island resolution" }
        island = adapter
        islandCacheField = islandProfile.cacheField
      }
      replace(islandProfile.factory, "$HOOK_ID.island-app-factory.v1") { chain ->
        adapter.intercept(chain.getArg(0) as? String, chain.getArg(1) as? Int,
          chain.getArg(2) as? ApplicationInfo, chain.getArg(4) as? Context) { chain.proceed() }
      }
      val islandPicturesGuard = SystemUiHookGuard { reportFailure("Super Island picture identity", it) }
      islandPicturesGuard.run(Unit) {
        val base = Class.forName("miui.systemui.dynamicisland.module.BaseIslandModuleViewHolder", false, loader)
        check(base.classLoader === loader)
        val pictures = base.getDeclaredMethod("getBitmapBundle").apply { isAccessible = true }
        val data = base.getDeclaredMethod("getDynamicIslandData").apply { isAccessible = true }
        val extras = data.returnType.getDeclaredMethod("getExtras").apply { isAccessible = true }
        check(pictures.returnType == android.os.Bundle::class.java &&
          extras.returnType == android.os.Bundle::class.java)
        replace(pictures, "$HOOK_ID.island-identity-pictures.v1") { chain ->
          val result = chain.proceed()
          if (!stopped && result is android.os.Bundle && lifecycle.enter()) try {
            islandPicturesGuard.run(Unit) {
              val source = data.invoke(chain.thisObject) ?: return@run
              val values = extras.invoke(source) as? android.os.Bundle ?: return@run
              SystemUiIslandPictureBindings.remember(result, values, currentUser) { icon, name ->
                bindings.remember(icon, name)
                cache?.get(name)
              }
            }
          } finally { lifecycle.leave() }
          result
        }
      }
      report(Log.INFO, TAG, "Super Island native app-identity factory enabled; future binds only")
    } catch (failure: Throwable) {
      // Also fence a hook if registration succeeded before an optional reporter failed.
      islandAdapter?.stop()
      synchronized(islandLock) {
        if (island === islandAdapter) island = null
      }
      recoverableSystemUiFailure(failure)
      reportFailure("Super Island application icon profile", failure)
    }
    // Cold requests are retained without starting worker registration during bridge installation.
    iconCache.start()
    folded?.request()
    statusBar?.bootstrap()
    queueReplay()
    try {
      report(Log.INFO, TAG, "Narrow app-icon bridge enabled: $BITMAP_METHOD")
    } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
      Log.w(TAG, "App-icon bridge activation reporter unavailable", failure)
    }
  }

  @OptIn(DexKitExperimentalApi::class)
  private fun resolveProfile(
    dexSession: SystemUiDexKitSession? = null,
    profileCache: SystemUiAppIconProfilesCache.Session? = null,
  ): Profile {
    // Reuse the running application's loader. createPackageContext(INCLUDE_CODE) can
    // resolve a second, unused copy of AppIconsManager with a different class identity.
    val hostLoader = context.applicationContext?.classLoader ?: context.classLoader
    fun existingOwner(candidate: ClassLoader): Class<*>? = try {
      Class.forName(OWNER, false, candidate)
    } catch (_: ClassNotFoundException) {
      null
    }
    val hostOwner = existingOwner(hostLoader)
    val suppliedOwner = if (loader === hostLoader) hostOwner else existingOwner(loader)
    check(hostOwner == null || suppliedOwner == null || hostOwner === suppliedOwner) {
      "SystemUI app icon class identity differs between host and supplied loader"
    }
    val owner = checkNotNull(hostOwner ?: suppliedOwner) {
      "SystemUI app icon class unavailable in existing host loaders"
    }
    val method = checkNotNull(owner.declaredMethods.singleOrNull {
      it.name == "getAppIconBitmap" &&
        it.returnType == Bitmap::class.java &&
        it.parameterTypes.contentEquals(arrayOf(Int::class.javaPrimitiveType, String::class.java))
    }) { "SystemUI app icon bitmap signature unavailable" }
    checkInstanceMethod(method.modifiers)
    val actualHostLoader = checkNotNull(owner.classLoader)

    profileCache?.cachedCore()?.let { cached ->
      val restored = runCatching {
        val cachedBitmap = HostDescriptorReflector.resolveMethod(
          cached.bitmap, actualHostLoader, accessible = true, exactOwner = true,
        )
        check(cachedBitmap == method)
        val cachedConsumer = HostDescriptorReflector.resolveMethod(
          cached.consumer, actualHostLoader, accessible = true, exactOwner = true,
        )
        check(Modifier.isPublic(cachedConsumer.modifiers) && Modifier.isStatic(cachedConsumer.modifiers) &&
          !Modifier.isNative(cachedConsumer.modifiers) && !Modifier.isAbstract(cachedConsumer.modifiers))
        check(Class.forName(OWNER, false, cachedConsumer.declaringClass.classLoader) === owner) {
          "SystemUI notification consumer uses a different app icon class"
        }
        method.isAccessible = true
        Profile(method, cachedConsumer)
      }.getOrNull()
      if (restored != null) return restored
    }

    // Authenticate the installed APK's app-icon role, not just the familiar name.
    // All DEX, package-manager and reflection work stays on the startup worker.
    val apkPath = context.packageManager.getApplicationInfo(HOST_PACKAGE, 0).sourceDir
    lateinit var consumerMethod: Method
    SystemUiDexKitSession.useBridge(dexSession, apkPath, context.codeCacheDir) { dex ->
      fun required(id: String): MethodData = checkNotNull(dex.getMethodData(id)) {
        "Missing SystemUI app icon contract: $id"
      }
      fun MethodData.calls(vararg ids: String) {
        check(invokes.map { it.descriptor }.toSet().containsAll(ids.toSet())) {
          "SystemUI app icon call contract changed: $descriptor"
        }
      }
      fun MethodData.reads(vararg ids: String) {
        val reads = usingFields.filter { it.usingType == FieldUsingType.Read }
          .map { it.field.descriptor }.toSet()
        check(reads.containsAll(ids.toSet())) {
          "SystemUI app icon field contract changed: $descriptor"
        }
      }
      val bitmap = required(BITMAP_METHOD)
      checkInstanceMethod(bitmap.modifiers)
      bitmap.calls(CACHE_METHOD, LOAD_METHOD,
        "Landroid/graphics/drawable/BitmapDrawable;->getBitmap()Landroid/graphics/Bitmap;",
        CONVERT_METHOD)
      bitmap.reads(ICONS_FIELD, QUIET_ICONS_FIELD)
      val cached = required(CACHE_METHOD)
      checkInstanceMethod(cached.modifiers)
      cached.reads(ICONS_FIELD, QUIET_ICONS_FIELD)
      cached.calls(
        "Landroid/util/SparseArray;->get(I)Ljava/lang/Object;",
        "Ljava/util/Map;->get(Ljava/lang/Object;)Ljava/lang/Object;",
        "Ljava/lang/ref/WeakReference;->get()Ljava/lang/Object;",
        "Landroid/graphics/Bitmap;->isRecycled()Z")
      val load = required(LOAD_METHOD)
      checkInstanceMethod(load.modifiers)
      load.calls(
        "Landroid/content/pm/IPackageManager;->getApplicationInfo(Ljava/lang/String;JI)Landroid/content/pm/ApplicationInfo;",
        "Lcom/miui/maml/util/AppIconsHelper;->getIconDrawable(Landroid/content/Context;Landroid/content/pm/PackageItemInfo;Landroid/content/pm/PackageManager;)Landroid/graphics/drawable/Drawable;",
        CONVERT_METHOD)
      val consumer = required(APP_ICON_CONSUMER)
      check(Modifier.isPublic(consumer.modifiers) && Modifier.isStatic(consumer.modifiers) &&
        !Modifier.isNative(consumer.modifiers) && !Modifier.isAbstract(consumer.modifiers))
      consumer.calls(BITMAP_METHOD,
        "Landroid/os/UserHandle;->myUserId()I",
        "Landroid/graphics/drawable/Icon;->createWithBitmap(Landroid/graphics/Bitmap;)Landroid/graphics/drawable/Icon;")
      consumer.reads(
        "Landroid/app/Notification;->extras:Landroid/os/Bundle;",
        "Landroid/content/pm/ApplicationInfo;->packageName:Ljava/lang/String;")
      check(consumer.usingStrings.containsAll(listOf("android.appInfo", "miui.appIcon")))

      check(bitmap.reflectMethod(actualHostLoader) == method)
      // The native notification consumer must resolve the very class being hooked.
      val caller = consumer.reflectMethod(actualHostLoader)
      check(Class.forName(OWNER, false, caller.declaringClass.classLoader) === owner) {
        "SystemUI notification consumer uses a different app icon class"
      }
      caller.isAccessible = true
      consumerMethod = caller
    }
    method.isAccessible = true
    profileCache?.recordCore(method, consumerMethod)
    return Profile(method, consumerMethod)
  }

  fun intercept(chain: XposedInterface.Chain): Any? {
    // An already-admitted cache probe must not resume native IO while retirement drains it.
    val status = statusBar
    if (status != null) {
      val user = chain.getArg(0) as? Int
      val name = chain.getArg(1) as? String
      if (user != null && name != null) status.probeProducer(user, name)?.let { return it.bitmap }
    }
    if (stopped || !lifecycle.enter()) return chain.proceed()
    try {
      val bitmap = guard.run<Bitmap?>(null) {
        val userId = chain.getArg(0) as? Int ?: return@run null
        val packageName = chain.getArg(1) as? String ?: return@run null
        if (stopped || userId != currentUser || !validDottedName(packageName) ||
          packageName.length > 240) return@run null
        request.get()?.name = packageName
        // The descriptor may outlive the theme. Keep its fallback sourced by SystemUI.
        if (status?.buildingDescriptor() == true) null
        else cache?.get(packageName)?.takeUnless { it.isRecycled }
      }
      // The declared return type is Bitmap. Native failures must escape unchanged.
      val result = bitmap ?: chain.proceed()
      val user = chain.getArg(0) as? Int
      val name = chain.getArg(1) as? String
      if (result is Bitmap && user == currentUser && name != null &&
        name.length <= 240 && validDottedName(name)) {
        guard.run(Unit) { bindings.remember(result, name) }
      }
      if (status != null) {
        if (user != null && name != null) status.produced(user, name, result)
      }
      return result
    } finally { lifecycle.leave() }
  }

  private fun consume(chain: XposedInterface.Chain): Any? {
    if (stopped || !lifecycle.enter()) return chain.proceed()
    val previous = request.get()
    val frame = Request()
    request.set(frame)
    try {
      val result = chain.proceed()
      return guard.run(result) optional@{
        val icon = result as? Icon ?: return@optional result
        if (stopped) return@optional result
        val name = frame.name ?: run {
          val notification = chain.getArg(0) as? Notification ?: return@optional result
          val extras = notification.extras ?: return@optional result
          SystemUiAppIconIdentity.name(
            extras.getParcelable("android.appInfo", ApplicationInfo::class.java),
            currentUser, extras.getString("miui.opPkg")) ?: return@optional result
        }
        // The native early custom-app-icon return never visits getAppIconBitmap.
        // Preserve it on a miss, but authenticate the exact Icon that will bind.
        val published = if (frame.name == null)
          cache?.get(name)?.takeUnless { it.isRecycled } else null
        val returned = if (published == null) icon else Icon.createWithBitmap(published)
        bindings.remember(returned, name)
        returned
      }
    } finally {
      if (previous == null) request.remove() else request.set(previous)
      lifecycle.leave()
    }
  }

  private inline fun <T> write(action: () -> T): T = replayGate.withNativeWrite(action)

  private fun bindNative(chain: XposedInterface.Chain, profile: SystemUiNotificationAppIconProfile): Any? {
    if (stopped || replayGate.isWriting || !lifecycle.enter()) return chain.proceed()
    val previous = nativeRequest.get()
    val notification = chain.getArg(1) as? android.service.notification.StatusBarNotification
    if (notification == null) nativeRequest.remove() else nativeRequest.set(notification)
    try {
      val result = chain.proceed()
      val bound = guard.run<SystemUiAppIconBindings.Binding?>(null) {
        if (stopped) return@run null
        val notification = chain.getArg(1) ?: return@run null
        val view = chain.getArg(2) as? ImageView ?: return@run null
        val frameworkNotice = notification as? android.service.notification.StatusBarNotification
        val name = profile.identity(notification, currentUser) ?: return@run null
        val cached = profile.cached(notification)
        if (cached == null || view.drawable !== cached) {
          if (bindings.associated(view, name)) {
            if (frameworkNotice != null) notificationRows?.remember(view, frameworkNotice, name, pending = false)
          } else {
            bindings.clear(view)
          }
          return@run null
        }
        if (frameworkNotice != null &&
          notificationRows?.remember(view, frameworkNotice, name) == true) queueReplay()
        bindings.bindNative(view, cached, name, original = cached)
      }
      bound?.let(::boundReady)
      return result
    } finally {
      if (previous == null) nativeRequest.remove() else nativeRequest.set(previous)
      lifecycle.leave()
    }
  }

  private fun bindExistingHeader(
    view: ImageView,
    notification: android.service.notification.StatusBarNotification,
    profile: SystemUiNotificationAppIconProfile,
  ): Boolean {
    val name = profile.identity(notification, currentUser) ?: return false
    val current = view.drawable ?: return false
    // A header wrapper may have replaced the app icon with a composed notification glyph.
    if (name == WeatherIconTemperature.PACKAGE && current !== profile.cached(notification) &&
      !bindings.associated(view, name)) return false
    val extras = notification.notification.extras
    @Suppress("DEPRECATION") // OEM extras may hold several payload types.
    val isCustomNonApp = extras.get("custom_app_icon") != null ||
      notification.opPkg == "com.miui.hybrid" ||
      (notification.packageName == "com.os.callservice" && !extras.getString("miui.category").isNullOrEmpty())
    if (isCustomNonApp && profile.customIdentity(notification, currentUser) == null) return false
    val associated = bindings.associated(view, name)
    if (notificationRows?.remember(view, notification, name, pending = !associated) == true) queueReplay()
    if (!associated) {
      bindings.bindNative(view, current, name, original = current)?.let { bound ->
        logOnce(existingHeaderLogged, "Adopted existing notification app-icon header")
        boundReady(bound)
      }
    }
    return true
  }

  private fun bind(chain: XposedInterface.Chain, async: Boolean): Any? {
    if (stopped || replayGate.isWriting || !lifecycle.enter()) return chain.proceed()
    try {
      val view = chain.thisObject as? ImageView ?: return chain.proceed()
      if (statusBar?.ownsView(view) == true) {
        guard.run(Unit) { bindings.clear(view) }
        return chain.proceed()
      }
      val incoming = chain.getArg(0)
      val bound = guard.run<SystemUiAppIconBindings.Binding?>(null) {
        bindings.bind(view, incoming, incoming as? Drawable)
      }
      // Keep native calls outside optional-work guards; native failures propagate.
      val result = if (bound == null) chain.proceed() else write { chain.proceed() }
      if (bound == null) return result
      if (async && result is Runnable) {
        val ready = bindings.afterNative(bound, Runnable { write { result.run() } }, ::boundReady)
        return Runnable {
          if (stopped || !lifecycle.enter()) {
            result.run()
          } else {
            try { ready.run() } finally { lifecycle.leave() }
          }
        }
      }
      if (!async) boundReady(bound)
      return result
    } finally { lifecycle.leave() }
  }

  private fun boundReady(bound: SystemUiAppIconBindings.Binding) {
    if (stopped || bindings.current(bound) == null) return
    logOnce(boundLogged, "Authenticated notification app-icon view bound")
    if (Looper.myLooper() == Looper.getMainLooper()) guard.run(Unit) { apply(bound) } else queueReplay()
  }

  private fun apply(bound: SystemUiAppIconBindings.Binding) {
    if (stopped) return
    val view = bindings.current(bound) ?: return
    val bitmap = cache?.get(bound.name)?.takeUnless { it.isRecycled }
    if (bitmap == null) {
      // When Monet turns off for an uncovered/missing app, restore native artwork once.
      if (bound.usedSnapshot && cache?.isMissing(bound.name) == true) {
        bound.usedSnapshot = false
        bound.original?.get()?.let { orig -> write { view.setImageDrawable(orig) } }
        notificationRows?.markPending(bound.name)
      }
      return
    }
    if (bound.usedSnapshot && (view.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap === bitmap) return
    bound.usedSnapshot = true
    write { view.setImageBitmap(bitmap) }
    logOnce(appliedLogged, "Published notification icon snapshot applied")
  }

  private fun logOnce(flag: AtomicBoolean, message: String) {
    if (!flag.compareAndSet(false, true)) return
    try { report(Log.INFO, TAG, message) } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
    }
  }

  private fun queueReplay(refreshRows: Boolean = false) {
    if (refreshRows) notificationRows?.markPending()
    replayGate.queue(stopped)
  }

  fun invalidate() {
    notificationRows?.markPending()
    cache?.invalidate()
  }

  fun retirementStatus(): String =
    "cache=${cache?.retirementStatus() ?: "released"}, statusbar=${statusBar?.retirementStatus() ?: "released"}"

  /** Fire non-blocking stop signals early so worker teardown overlaps main-thread cleanup. */
  fun requestStop() {
    folded?.stop()
    folded = null
    synchronized(foldedSources) { foldedSources.clear() }
    synchronized(islandLock) {
      stopped = true
      island?.stop()
      islandCacheField = null
    }
    notificationRows?.clear()
    notificationProfile = null
    configControllerListenersField = null
    configControllerRef = null
    lastNativeRefreshState = null
    lastDeliveredNightMask = android.content.res.Configuration.UI_MODE_NIGHT_UNDEFINED
    lastNativeDescriptorsRefreshed = false
    statusBar?.requestStop()
    replayGate.clearAll()
    replayGate.removeCallbacks(refreshNative)
    nativeCaches = null
    bindings.clear()
    cache?.requestStop()
  }

  fun stop(deadline: Long = System.nanoTime() + java.util.concurrent.TimeUnit.SECONDS.toNanos(5)): Boolean {
    requestStop()
    val stoppedStatus = try { statusBar?.stop(deadline) != false } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
      reportFailure("status-bar app icon stop", failure)
      false
    }
    val iconCache = cache ?: return stoppedStatus
    val stoppedCache = try {
      iconCache.requestStop()
      iconCache.awaitStopped(deadline)
    } catch (failure: Throwable) {
      val cause = recoverableSystemUiFailure(failure)
      reportFailure("notification app icon cache stop", cause)
      false
    }
    // A false result still owns a worker/receiver. Keep it reachable for retirement retry.
    if (stoppedCache) {
      cache = null
      replayGate.clearAll()
      replayGate.removeCallbacks(refreshNative)
    }
    return stoppedCache && stoppedStatus
  }

  private fun checkInstanceMethod(modifiers: Int) {
    check(Modifier.isPublic(modifiers) && Modifier.isFinal(modifiers) &&
      !Modifier.isStatic(modifiers) && !Modifier.isNative(modifiers) &&
      !Modifier.isAbstract(modifiers)) { "SystemUI app icon method is not a concrete public final instance method" }
  }

  private companion object {
    const val TAG = "KeiHomeSystemUiIcons"
    const val HOST_PACKAGE = "com.android.systemui"
    const val OWNER = "com.miui.systemui.graphics.AppIconsManager"
    const val OWNER_DESCRIPTOR = "Lcom/miui/systemui/graphics/AppIconsManager;"
    const val BITMAP_METHOD = "$OWNER_DESCRIPTOR->getAppIconBitmap(ILjava/lang/String;)Landroid/graphics/Bitmap;"
    const val CACHE_METHOD = "$OWNER_DESCRIPTOR->getAppIconBitmapCache(Ljava/lang/String;IZ)Landroid/graphics/Bitmap;"
    const val LOAD_METHOD = "$OWNER_DESCRIPTOR->loadAppIcon(Ljava/lang/String;ILandroid/content/pm/ApplicationInfo;Landroid/content/pm/PackageManager;)Landroid/graphics/drawable/Drawable;"
    const val ICONS_FIELD = "$OWNER_DESCRIPTOR->mIconsCache:Landroid/util/SparseArray;"
    const val QUIET_ICONS_FIELD = "$OWNER_DESCRIPTOR->mQuietFancyIconsCache:Landroid/util/SparseArray;"
    const val CONVERT_METHOD = "Lcom/miui/utils/DrawableUtils;->drawable2ImmutableBitmap(Landroid/graphics/drawable/Drawable;II)Landroid/graphics/Bitmap;"
    const val APP_ICON_CONSUMER = "Lcom/android/systemui/statusbar/notification/row/NotificationRowContentBinderInjectorImpl;->getAppIcon(Landroid/app/Notification;)Landroid/graphics/drawable/Icon;"
    const val HOOK_ID = SYSTEM_UI_APP_ICON_HOOK_ID
  }
}
