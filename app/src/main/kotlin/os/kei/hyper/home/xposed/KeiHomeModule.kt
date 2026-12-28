package os.kei.hyper.home.xposed

import android.app.Application
import android.os.Handler
import android.os.Looper
import android.os.Process
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.status.BilibiliArtworkOutcome
import io.github.libxposed.api.XposedModule
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedModuleInterface.HotReloadedParam
import io.github.libxposed.api.XposedModuleInterface.HotReloadingParam
import io.github.libxposed.api.XposedModuleInterface.ModuleLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageLoadedParam
import io.github.libxposed.api.XposedModuleInterface.PackageReadyParam
import io.github.libxposed.api.XposedModuleInterface.SystemServerStartingParam
import android.util.Log
import os.kei.hyper.home.BuildConfig

class KeiHomeModule : XposedModule() {
  @Volatile private var launcherRefresh: LauncherIconRefreshRuntime? = null
  @Volatile private var themeIconImport: ReloadableRuntime? = null
  @Volatile private var systemUiTheme: SystemUiThemeCompatibilityRuntime? = null
  @Volatile private var shareIcons: HyperOsShareIcons? = null
  @Volatile private var hostAppIcons: HostAppIconRuntime? = null
  @Volatile private var bilibiliFooter: BilibiliHomeFooterRuntime? = null
  @Volatile private var bilibiliRetired = false
  @Volatile private var bilibiliScanning = false
  @Volatile private var bilibiliScanThread: Thread? = null
  @Volatile private var acceptedFooterHandoff: BilibiliFooterHandoff? = null
  private val bilibiliLock = Any()
  @Volatile private var processName: String = ""
  @Volatile private var inactiveWorker = false
  private val reloadState by lazy {
    ModuleReloadState(requireNotNull(KeiHomeModule::class.java.classLoader), BuildConfig.VERSION_NAME,
      ModulePlatformRoots::release, { message -> log(Log.INFO, "KeiHomeRetirement", message) },
      collectRetired = if (supportsRetiredCollectionHint(processName)) Runtime.getRuntime()::gc else null,
      // Secondary security workers own no hooks, but LSPosed still loads our DEX there.
      // Keep accepting the previous wire format even when opting out of new DEX tracking.
      dexAccess = ModuleDexAccess,
      trackDex = supportsRetiredCollectionHint(processName),
      passive = inactiveWorker,
      quietMillis = 5_000L + (Process.myPid() % 23) * 250L,
    )
  }

  override fun onModuleLoaded(param: ModuleLoadedParam) {
    processName = param.processName
    inactiveWorker = !param.isSystemServer && !ownsReloadableJava(processName, Process.myUid())
  }

  private fun isHostPackage(name: String): Boolean = !inactiveWorker && name == processName.substringBefore(':')

  override fun onPackageLoaded(param: PackageLoadedParam) {
    if (!param.isFirstPackage || !isHostPackage(param.packageName)) return
    when (param.packageName) {
      HostAppIconRuntime.SIDEBAR_PACKAGE, HostAppIconRuntime.SETTINGS_PACKAGE ->
        if (HostAppIconRuntime.supports(processName) && hostAppIcons == null)
          installHostAppIcons(param.defaultClassLoader)
      HyperOsShareProfile.PACKAGE ->
        if (shareIcons == null) installShareIcons(param.defaultClassLoader)
      ThemeIconImportRuntime.PACKAGE_NAME ->
        if (themeIconImport == null) installThemeImportHooks(param.defaultClassLoader, info = param.applicationInfo)
      SystemUiThemeCompatibilityRuntime.PACKAGE_NAME -> {
        if (systemUiTheme == null) installSystemUiThemeHooks(param.defaultClassLoader)
      }
    }
  }

  override fun onPackageReady(param: PackageReadyParam) {
    if (!isHostPackage(param.packageName)) return
    when (param.packageName) {
      BilibiliHomeFooterRuntime.PACKAGE ->
        if (processName == param.packageName && bilibiliFooter == null && !bilibiliScanning)
          installBilibiliFooter(
            param.classLoader,
            param.applicationInfo.sourceDir,
            cacheDir = BilibiliFooterProfileCache.cacheDirFor(param.applicationInfo.dataDir),
          )
      HostAppIconRuntime.SIDEBAR_PACKAGE, HostAppIconRuntime.SETTINGS_PACKAGE ->
        if (HostAppIconRuntime.supports(processName) && hostAppIcons == null)
          installHostAppIcons(param.classLoader)
      HyperOsShareProfile.PACKAGE ->
        if (shareIcons == null) installShareIcons(param.classLoader)
      ThemeIconImportRuntime.PACKAGE_NAME -> {
        val current = themeIconImport
        if (current == null) {
          installThemeImportHooks(param.classLoader, info = param.applicationInfo)
        } else if (current is ThemeImportDiagnosticRuntime && current.exportedHostLoader !== param.classLoader) {
          installThemeImportHooks(param.classLoader, oldHooks = current.activeHandles(), info = param.applicationInfo)
        }
      }
      SystemUiThemeCompatibilityRuntime.PACKAGE_NAME -> {
        if (systemUiTheme == null) installSystemUiThemeHooks(param.classLoader)
        else systemUiTheme?.retryInitialization()
      }
    }
  }

  override fun onSystemServerStarting(param: SystemServerStartingParam) {
    installSystemServerHooks(param.classLoader, null)
  }

  private fun activeReloadableRuntime(): ReloadableRuntime? =
    hostAppIcons ?: shareIcons ?: systemUiTheme ?: themeIconImport ?: launcherRefresh

  override fun onHotReloading(param: HotReloadingParam): Boolean {
    if (inactiveWorker) {
      if (!isPassiveSystemWorker(processName, Process.myUid())) return true
      return reloadState.retire(param::setSavedInstanceState) { publish -> publish(null); true }
    }
    var footerHandoff: BilibiliFooterHandoff? = null
    return reloadState.retire({ state ->
      val handoff = footerHandoff ?: acceptedFooterHandoff
      param.setSavedInstanceState(handoff?.encode(state) ?: state)
    }) { publish ->
      val scanThread = synchronized(bilibiliLock) {
        if (processName == BilibiliHomeFooterRuntime.PACKAGE && bilibiliScanning) return@retire false
        bilibiliScanThread
      }
      if (scanThread != null && scanThread.isAlive) {
        if (scanThread === Thread.currentThread()) return@retire false
        try {
          scanThread.join(300L)
        } catch (_: InterruptedException) {
          Thread.currentThread().interrupt()
          return@retire false
        }
        if (scanThread.isAlive) return@retire false
      }
      val footer = synchronized(bilibiliLock) {
        if (processName == BilibiliHomeFooterRuntime.PACKAGE && bilibiliScanning) return@retire false
        if (bilibiliScanThread?.isAlive != true) bilibiliScanThread = null
        val current = bilibiliFooter
        if (current == null && processName == BilibiliHomeFooterRuntime.PACKAGE) {
          bilibiliRetired = true
        }
        current
      }
      val runtime = activeReloadableRuntime()
      when {
        footer != null -> {
          val retired = footer.retire { loader, handoff ->
            footerHandoff = handoff
            acceptedFooterHandoff = handoff
            publish(loader)
          }
          if (retired) synchronized(bilibiliLock) { bilibiliRetired = true }
          retired
        }
        runtime != null -> runtime.retire { publish(runtime.exportedHostLoader) }
        else -> {
          publish(null)
          true
        }
      }.also { ready ->
        if (!ready) log(
          Log.WARN, "KeiHomeRetirement",
          "Hot reload deferred in $processName: " +
            (runtime?.retirementStatus()
              ?: footer?.retirementStatus()
              ?: if (bilibiliScanning) "bilibili DexKit scan active" else "cleanup pending"),
        )
      }
    }
  }

  override fun onHotReloaded(param: HotReloadedParam) {
    processName = param.processName
    inactiveWorker = !param.isSystemServer && !ownsReloadableJava(processName, Process.myUid())
    if (inactiveWorker) {
      // Retire any inherited registration when upgrading from a version with different ownership.
      unhookAllSafely(param.oldHookHandles)
      if (isPassiveSystemWorker(processName, Process.myUid())) {
        reloadState.restore(param.savedInstanceState)
        reloadState.startMaintenance()
      }
      return
    }
    val footerHandoff = if (processName == BilibiliHomeFooterRuntime.PACKAGE) {
      BilibiliFooterHandoff.decode(param.savedInstanceState)
    } else null
    val savedState = reloadState.restore(if (footerHandoff == null) param.savedInstanceState else footerHandoff.moduleState)
    if (!param.isSystemServer) {
      if (processName == BilibiliHomeFooterRuntime.PACKAGE) {
        val app = currentApplication()
        check(app != null || param.oldHookHandles.isEmpty()) { "Bilibili application unavailable for hook handoff" }
        if (app != null) installBilibiliFooter(
          savedState as? ClassLoader ?: app.classLoader, app.applicationInfo.sourceDir,
          param.oldHookHandles, app.codeCacheDir,
        )
        bilibiliFooter?.restoreVisibleHome(footerHandoff)
        reloadState.startMaintenance()
        return
      }
      if (HostAppIconRuntime.supports(param.processName)) {
        val application = currentApplication()
        val loader = application?.classLoader ?: savedState as? ClassLoader
        if (loader != null) installHostAppIcons(loader, param.oldHookHandles)
        else {
          unhookAllSafely(param.oldHookHandles)
          log(Log.WARN, "KeiHomeSidebarIcons", "Sidebar loader unavailable after reload")
        }
        reloadState.startMaintenance()
        return
      }
      if (param.processName.substringBefore(':') == HyperOsShareProfile.PACKAGE) {
        val application = currentApplication()
        val loader = (listOfNotNull(savedState as? ClassLoader, application?.classLoader) +
          param.oldHookHandles.mapNotNull { it.executable.declaringClass.classLoader })
          .firstOrNull { runCatching { Class.forName(HyperOsShareProfile.HOLDER, false, it) }.isSuccess }
        if (loader != null) installShareIcons(loader, param.oldHookHandles)
        else {
          unhookAllSafely(param.oldHookHandles)
          log(Log.WARN, "KeiHomeShareIcons", "OEM resolver loader unavailable after reload")
        }
        reloadState.startMaintenance()
        return
      }
      if (param.processName.substringBefore(':') == SystemUiThemeCompatibilityRuntime.PACKAGE_NAME) {
        val loader = findSystemUiClassLoader(
          param.oldHookHandles.mapNotNull { it.executable.declaringClass.classLoader } +
            listOfNotNull(savedState as? ClassLoader),
        )
        if (loader != null) installSystemUiThemeHooks(loader, param.oldHookHandles)
        else {
          unhookAllSafely(param.oldHookHandles)
          log(Log.WARN, "KeiHomeSystemUiTheme", "SystemUI class loader unavailable after reload")
        }
        reloadState.startMaintenance()
        return
      }
      if (param.processName.substringBefore(':') == ThemeIconImportRuntime.PACKAGE_NAME) {
        // A failed previous install may leave neither saved state nor a live hook handle.
        val applicationLoader = runCatching {
          val app = Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication")
            .invoke(null) as? android.app.Application
          app?.takeIf { it.packageName == ThemeIconImportRuntime.PACKAGE_NAME }?.classLoader
        }.getOrNull()
        val preferred = listOfNotNull(savedState as? ClassLoader) +
          param.oldHookHandles.mapNotNull { it.executable.declaringClass.classLoader } +
          listOfNotNull(applicationLoader, Thread.currentThread().contextClassLoader, javaClass.classLoader)
        val loader = preferred.distinct().firstOrNull {
          ThemeImportProfile.detectFamily(it) != null
        }
        if (loader != null) installThemeImportHooks(loader, param.oldHookHandles)
        else {
          unhookAllSafely(param.oldHookHandles)
          log(Log.WARN, "KeiHomeThemeImport", "Themes class loader unavailable after reload")
        }
      }
      reloadState.startMaintenance()
      return
    }

    val loader = findServerClassLoader(
      param.oldHookHandles.mapNotNull {
        try {
          it.executable.declaringClass.classLoader
        } catch (_: Throwable) {
          null
        }
      } + listOfNotNull(savedState as? ClassLoader),
    )
    checkNotNull(loader) { "System-server class loader unavailable during hook handoff" }
    installSystemServerHooks(loader, savedState, param.oldHookHandles, true)
    log(Log.INFO, "KeiHomeRetirement", "System-server icon refresh hooks installed after API 102 handoff " +
      BuildConfig.VERSION_NAME)
    reloadState.startMaintenance()
  }

  private fun installBilibiliFooter(
    loader: ClassLoader,
    apk: String,
    oldHooks: List<XposedInterface.HookHandle> = emptyList(),
    cacheDir: java.io.File? = null,
  ) {
    val remaining = oldHooks.toMutableList()
    try {
      val preferences = getRemotePreferences(NavigationBackdropPreferences.GROUP)
      val selection = NavigationBackdropPreferences.read(preferences)
      val uid = Process.myUid()
      val artworkEnabled = selection.includesBilibiliArtwork(uid)
      if (!selection.includes(BilibiliHomeFooterRuntime.PACKAGE, uid)) return
      bilibiliRetired = false
      val inherited = BilibiliHomeFooterRuntime.inheritedProfile(loader, remaining)
      if (inherited != null) {
        bilibiliFooter = BilibiliHomeFooterRuntime(this, inherited.first, loader, apk).also {
          it.install(inherited.second, remaining)
        }
        log(Log.INFO, BilibiliHomeFooterRuntime.TAG, "Rebound inherited home and Compose methods")
        return
      }
      val resolvedCacheDir = cacheDir ?: currentApplication()?.codeCacheDir
      val cached = BilibiliFooterProfileCache.read(resolvedCacheDir, apk)
        ?.let { BilibiliFooterProfileCache.bind(loader, it) }
      if (cached != null) {
        bilibiliFooter = BilibiliHomeFooterRuntime(this, cached.first, loader, apk).also {
          it.install(cached.second, remaining)
        }
        log(Log.INFO, BilibiliHomeFooterRuntime.TAG, "Restored cached footer profile")
        return
      }
      // Fast-path known MainActivityV2 synchronously (<1 ms) so handleBindApplication never stalls
      // on DexKit scanning a 250+ MB APK, then resolve & cache Compose hooks off the main thread.
      val fastHome = runCatching {
        Class.forName("tv.danmaku.bili.MainActivityV2", false, loader).asSubclass(android.app.Activity::class.java)
          .takeIf { BilibiliHomeFooterRuntime.findLifecycleResume(it).returnType == Void.TYPE }
      }.getOrNull()
      if (fastHome != null) {
        val runtime = BilibiliHomeFooterRuntime(this, fastHome, loader, apk).also {
          it.install(null, remaining)
        }
        synchronized(bilibiliLock) { if (!bilibiliRetired) bilibiliFooter = runtime }
        if (!artworkEnabled) return
      }
      val main = Handler(Looper.getMainLooper())
      synchronized(bilibiliLock) {
        if (bilibiliRetired) return
        bilibiliScanning = true
      }
      val worker = Thread({
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        var postedMainInstall = false
        try {
          if (bilibiliRetired) return@Thread
          val asyncCacheDir = resolvedCacheDir ?: currentApplication()?.codeCacheDir
          val (home, compose) = SystemUiMaterialDexKit.open(apk, asyncCacheDir).use { dex ->
            dex.setThreadNum(2)
            val home = fastHome ?: BilibiliHomeFooterRuntime.resolveHome(dex, loader)
            val compose = try {
              BilibiliComposeFooter.resolve(dex, loader)
            } catch (failure: Exception) {
              log(Log.INFO, BilibiliHomeFooterRuntime.TAG, "Compose footer profile unavailable", failure)
              null
            } catch (failure: LinkageError) {
              log(Log.INFO, BilibiliHomeFooterRuntime.TAG, "Compose footer profile unavailable", failure)
              null
            }
            home to compose
          }
          BilibiliFooterProfileCache.write(
            asyncCacheDir,
            apk,
            CachedBilibiliProfile(
              homeClass = home.name,
              footerClass = compose?.drawFooter?.declaringClass?.name,
              footerMethod = compose?.drawFooter?.name,
              imageClass = compose?.image?.declaringClass?.name,
              imageParamTypes = compose?.image?.parameterTypes?.map { it.name }.orEmpty(),
            ),
          )
          postedMainInstall = main.post {
            try {
              val runtime = synchronized(bilibiliLock) {
                if (bilibiliRetired) return@post
                bilibiliFooter ?: BilibiliHomeFooterRuntime(this, home, loader, apk).also {
                  it.install(null, mutableListOf())
                  bilibiliFooter = it
                  it.restoreVisibleHome(null)
                }
              }
              if (compose != null) runtime.installCompose(compose, rebindIfVisible = true)
            } finally {
              synchronized(bilibiliLock) { bilibiliScanning = false }
            }
          }
        } catch (failure: Exception) {
          log(Log.WARN, "KeiHomeBiliFooter", "Background home footer scan unavailable", failure)
          if (fastHome == null) reportUnsupportedBilibiliArtwork(apk)
        } catch (failure: LinkageError) {
          log(Log.WARN, "KeiHomeBiliFooter", "Background home footer linkage unavailable", failure)
          if (fastHome == null) reportUnsupportedBilibiliArtwork(apk)
        } finally {
          if (!postedMainInstall) synchronized(bilibiliLock) { bilibiliScanning = false }
        }
      }, "KeiHomeBiliDexKit").apply {
        isDaemon = true
        contextClassLoader = ClassLoader.getSystemClassLoader()
        priority = Thread.NORM_PRIORITY - 1
      }
      synchronized(bilibiliLock) { bilibiliScanThread = worker }
      worker.start()
    } catch (failure: Exception) {
      log(Log.WARN, "KeiHomeBiliFooter", "Home footer unavailable", failure)
      reportUnsupportedBilibiliArtwork(apk)
    } catch (failure: LinkageError) {
      log(Log.WARN, "KeiHomeBiliFooter", "Home footer linkage unavailable", failure)
      reportUnsupportedBilibiliArtwork(apk)
    } finally {
      // API 102 keeps every inherited handle that the successor neither replaces nor removes.
      unhookAllSafely(remaining)
    }
  }

  private fun reportUnsupportedBilibiliArtwork(apk: String) {
    Handler(Looper.getMainLooper()).post {
      currentApplication()?.let { BilibiliArtworkReporter.reportOnce(it, apk, BilibiliArtworkOutcome.UNSUPPORTED) }
    }
  }

  private fun currentApplication(): Application? = runCatching {
    Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").invoke(null) as? Application
  }.getOrNull()

  private fun installHostAppIcons(loader: ClassLoader, oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    val runtime = HostAppIconRuntime(this, loader, processName)
    hostAppIcons = runtime
    try { runtime.install(oldHooks) } catch (failure: Exception) {
      log(Log.WARN, "KeiHomeSidebarIcons", "Sidebar icons unavailable; retaining native behavior", failure)
    }
  }

  private fun installShareIcons(loader: ClassLoader, oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    val runtime = HyperOsShareIcons(this, loader)
    shareIcons = runtime
    try { runtime.install(oldHooks) } catch (failure: Exception) {
      log(Log.WARN, "KeiHomeShareIcons", "OEM share icons unavailable; retaining native behavior", failure)
    }
  }

  private fun unhookAllSafely(handles: List<XposedInterface.HookHandle>) {
    handles.forEach {
      try { it.unhook() } catch (_: Throwable) {}
    }
  }

  private fun installThemeImportHooks(loader: ClassLoader, oldHooks: List<XposedInterface.HookHandle> = emptyList(),
    info: android.content.pm.ApplicationInfo? = null) {
    val runtime = try {
      val hostInfo = info ?: (Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication")
        .invoke(null) as android.app.Application).applicationInfo
      val profile = ThemeImportProfile.resolve(loader, hostInfo)
      ThemeIconImportRuntime(this, loader, profile)
    } catch (failure: Throwable) {
      log(Log.WARN, "KeiHomeThemeImport", "Themes import profile resolution failed; installing diagnostic bridge", failure)
      installThemeDiagnosticBridge(
        loader,
        oldHooks,
        "Themes profile unavailable: ${ThemeBridgeDispatcher.formatFailure(failure, "ProfileError")}",
      )
      return
    }
    themeIconImport = runtime
    try {
      runtime.install(oldHooks)
    } catch (failure: Throwable) {
      if (themeIconImport === runtime) themeIconImport = null
      log(Log.WARN, "KeiHomeThemeImport", "Themes import hook installation failed; installing diagnostic bridge", failure)
      // ThemeIconImportRuntime.install rolls back oldHooks on failure; start fresh for diagnostic bridge.
      installThemeDiagnosticBridge(
        loader,
        emptyList(),
        "Themes hooks unavailable: ${ThemeBridgeDispatcher.formatFailure(failure, "HookError")}",
      )
    }
  }

  private fun installThemeDiagnosticBridge(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle>,
    reason: String,
  ) {
    val diagnostic = ThemeImportDiagnosticRuntime(this, loader, reason)
    try {
      diagnostic.install(oldHooks)
      themeIconImport = diagnostic
    } catch (failure: Throwable) {
      unhookAllSafely(oldHooks)
      log(Log.WARN, "KeiHomeThemeImport", "Could not install Themes diagnostic bridge", failure)
    }
  }

  private fun installSystemUiThemeHooks(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle> = emptyList(),
  ) {
    val runtime = SystemUiThemeCompatibilityRuntime(this, loader)
    systemUiTheme = runtime
    try {
      runtime.install(oldHooks)
    } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
      android.util.Log.w("KeiHomeMaterial", "SystemUI adaptation unavailable; keeping native behavior", failure)
    }
  }

  private fun findSystemUiClassLoader(preferred: List<ClassLoader>): ClassLoader? =
    (preferred + listOfNotNull(
      currentApplicationLoader(),
      Thread.currentThread().contextClassLoader,
      ClassLoader.getSystemClassLoader(),
      javaClass.classLoader,
    )).distinct().firstOrNull(SystemUiThemeCompatibilityRuntime::isHostClassLoader)

  private fun currentApplicationLoader(): ClassLoader? = try {
    (Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication")
      .invoke(null) as? android.app.Application)?.classLoader
  } catch (failure: Throwable) {
    recoverableSystemUiFailure(failure)
    null
  }

  private fun findServerClassLoader(preferred: List<ClassLoader>): ClassLoader? =
    (preferred + listOfNotNull(
      Thread.currentThread().contextClassLoader,
      ClassLoader.getSystemClassLoader(),
      javaClass.classLoader,
    )).distinct().firstOrNull { loader ->
      try {
        Class.forName("com.android.server.pm.LauncherAppsService\$LauncherAppsImpl", false, loader)
        Class.forName("com.android.server.wm.ActivityTaskManagerService", false, loader)
        true
      } catch (_: Throwable) {
        false
      }
    }

  private fun installSystemServerHooks(
    loader: ClassLoader,
    oldService: Any?,
    oldHooks: List<XposedInterface.HookHandle> = emptyList(),
    reconcileAfterReload: Boolean = false,
  ) {
    val runtime = LauncherIconRefreshRuntime(this, reloadState::snapshot)
    launcherRefresh = runtime
    check(runtime.install(loader, oldService, oldHooks, reconcileAfterReload)) {
      "System-server icon refresh/native broker installation failed"
    }
  }
}
