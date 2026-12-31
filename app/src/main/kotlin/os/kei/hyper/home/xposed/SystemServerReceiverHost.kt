package os.kei.hyper.home.xposed

import os.kei.hyper.home.status.RetirementSnapshot

import android.content.Context
import android.util.Log
import io.github.libxposed.api.XposedInterface
import os.kei.hyper.home.data.MonetAction
import os.kei.hyper.home.data.ThemeEffectsPreferences
import os.kei.hyper.home.data.WallpaperDimmingPreferences
import os.kei.hyper.home.data.WallpaperPresetPreferences
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.status.IconRefreshReceipt
import os.kei.hyper.home.status.RuntimeStatusProtocol

/**
 * Owns the `system_server` preference/broadcast monitors, native navigation backdrop runtime,
 * converted-icon DRM runtime, recent-task icon runtime, and Monet color synchronizer.
 */
internal class SystemServerReceiverHost(
  retirementSnapshot: () -> RetirementSnapshot,
  private val xposed: XposedInterface,
  private val lifecycle: IconRefreshReloadLifecycle,
  iconTheme: ActiveIconTheme,
  private val isHooksReady: () -> Boolean,
  private val launcherContext: () -> Context?,
  private val refreshReceipt: () -> IconRefreshReceipt?,
  onDefaultLauncherChanged: () -> Unit,
  private val onPokeLauncher: (String) -> Boolean,
  private val onArchiveReplaced: () -> Unit,
  private val onSchedulePaletteRefresh: () -> Unit,
  private val onNotifyIcon: (Context, String, Long?, () -> Boolean) -> Int,
  private val onNotifyLauncherAppearance: (Context, () -> Boolean) -> Int,
  private val onPackageResourcesChanged: (String) -> Unit,
  private val onOverlayResourcesChanged: (String) -> Unit,
  private val onTimeResourcesChanged: (Boolean) -> Unit,
  private val onAppearancePrepared: (AppearanceFastSwap.State?) -> Unit,
  private val logFailure: (String, Throwable) -> Unit,
) {
  private val lock = lifecycle.lock
  private var lastMonetState: String? = null
  @Volatile private var recentTaskLoader: ClassLoader? = null
  private var recentTaskIcons: RecentTaskAppIconRuntime? = null

  @Volatile var nativeBrokerReady: Boolean = false
  @Volatile var nativeBrokerInstallFailure: String? = null
  @Volatile var convertedIconRuntime: ConvertedIconRuntime? = null
    private set
  @Volatile var navigationBackdropReady: Boolean = false
    private set
  @Volatile var aiHdIconReady: Boolean = false
    private set
  @Volatile var wallpaperSurfaces: WallpaperSurfaceDimming? = null

  val aiHdIconRuntime: AiHdIconSystemRuntime = AiHdIconSystemRuntime(
    xposed = xposed,
    onUnlockStateChanged = {
      aiHdIconControl.requestWorkerRecycle("KeiHome AI HD icon unlock preference updated")
    },
  )

  val aiHdIconControl: AiHdIconControlReceiver = AiHdIconControlReceiver(
    runActive = { work -> lifecycle.withActiveRuntime { work() } },
    runtime = aiHdIconRuntime,
    onNotifyIcon = onNotifyIcon,
    onNotifyLauncher = onNotifyLauncherAppearance,
    onLog = { priority, message -> xposed.log(priority, AiHdIconSystemRuntime.TAG, message) },
    onFailure = { failure -> logFailure("AI HD icon operation failed", failure) },
  )

  val frameworkManager = FrameworkManagerReceiver(
    runActive = { work -> lifecycle.withActiveRuntime { work() } },
    frameworkName = { xposed.frameworkName },
    onFailure = { failure -> logFailure("could not open framework manager", failure) },
  )

  val launcherSwitch: LauncherSwitchReceiver = LauncherSwitchReceiver(
    runActive = { work -> lifecycle.withActiveRuntime { work() } },
    onLauncherSwitched = {
      onDefaultLauncherChanged()
      monetColorMonitor.request(immediate = true)
    },
    onLog = { priority, message -> xposed.log(priority, LauncherAppsDispatchCoordinator.TAG, "[LauncherSwitch] $message") },
    onFailure = { failure -> logFailure("launcher switch operation failed", failure) },
  )

  val navigationBackdrop: NativeNavigationBackdropRuntime =
    NativeNavigationBackdropRuntime(xposed) { launcherControl.requestNavigationStatus() }

  val wallpaperPresets = WallpaperPresetMonitor(
    openPreferences = { xposed.getRemotePreferences(WallpaperPresetPreferences.GROUP) },
    onLog = { priority, message ->
      xposed.log(priority, LauncherAppsDispatchCoordinator.TAG, "[WallpaperPresets] $message")
    },
    onFailure = { logFailure("Wallpaper preset operation failed", it) },
  )

  val launcherControl = LauncherControlMonitor(
    statusPreferences = { xposed.getRemotePreferences(RuntimeStatusProtocol.GROUP) },
    desktop = { context, request, current -> monetColorSynchronizer.reportDesktop(context, request, current) },
    navigationStatus = { navigationBackdropReady to navigationBackdrop.fingerprint() },
    notifyLauncher = onNotifyLauncherAppearance,
    notifyIcon = onNotifyIcon,
    restartLauncher = { user, stillDue ->
      launcherContext()?.let { ctx ->
        NativeMonetLauncherIdentity.forUser(ctx, user)?.let {
          LauncherThemePoke.restart(it.packageName, it.uid, user, "KeiHome Dock mode switch", stillDue)
        } ?: run {
          val pm = NativeMonetPlatformMembers.forUser(ctx, user).packageManager
          val openInfo = os.kei.hyper.home.data.OpenMiuiHomeSupport.lookupInstalledOpenMiuiHome(pm)
          if (openInfo != null) {
            LauncherThemePoke.restart(
              os.kei.hyper.home.data.MIUI_HOME_PACKAGE,
              openInfo.uid,
              user,
              "KeiHome launcher restart",
              stillDue,
            )
          } else null
        }
      } ?: "no-launcher-uid"
    },
    wallpaperPreferences = { xposed.getRemotePreferences(WallpaperDimmingPreferences.GROUP) },
    wallpaperSurfaces = { wallpaperSurfaces },
    onReady = { context, handler ->
      synchronized(lock) {
        if (isHooksReady() && !lifecycle.retiring && !lifecycle.retired) {
          frameworkManager.start(context, handler)
          aiHdIconControl.start(context, handler)
          launcherSwitch.start(context, handler)
        }
      }
    },
    onFailure = { logFailure("launcher control operation failed", it) },
  )

  val monetColorSynchronizer = MonetColorSynchronizer(
    retirementSnapshot = retirementSnapshot,
    iconTheme = iconTheme,
    hasAppearanceVariants = { convertedIconRuntime?.hasAppearanceVariants() == true },
    systemClassLoader = { recentTaskLoader },
    nativeBrokerInstallFailure = { nativeBrokerInstallFailure },
  )

  val iconPackImportMonitor = IconPackImportMonitor(
    { xposed.getRemotePreferences(IconPackImportProtocol.GROUP) },
    { failure -> logFailure("native icon import failed", failure) },
    { report, proof ->
      lifecycle.withActiveRuntime {
        check(isHooksReady()) { "Converted icon runtime is unavailable" }
        checkNotNull(convertedIconRuntime) { "Converted icon validation hook is unavailable" }
          .register(report, proof)
      }
    },
    onAppearanceVariants = { variants ->
      lifecycle.withActiveRuntime {
        check(isHooksReady()) { "Converted icon runtime is unavailable" }
        checkNotNull(convertedIconRuntime) { "Converted icon validation hook is unavailable" }
          .registerAppearanceVariants(variants)
      }
    },
    onAppearanceVariantsRollback = { added, registration ->
      lifecycle.withActiveRuntime { convertedIconRuntime?.rollbackAppearanceVariants(added, registration) }
    },
    onAppearanceVariantsRemoved = { primary ->
      lifecycle.withActiveRuntime { convertedIconRuntime?.unregisterAppearanceVariants(primary) }
    },
    hasAppearanceVariants = { convertedIconRuntime?.hasAppearanceVariants() == true },
    onAppearanceStatus = { message -> xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, message) },
    onAppearancePrepared = onAppearancePrepared,
    onAppearanceReplaced = onArchiveReplaced,
    onLauncherRebuild = { target, stillDue ->
      LauncherThemePoke.restart(target.packageName, target.uid, target.userId, "KeiHome fixed-appearance icons", stillDue)
    },
    onPruneConvertedRegistrations = { deletedLocalIds, existingLocalIds, protectedLocalIds ->
      lifecycle.withActiveRuntime {
        convertedIconRuntime?.pruneStaleRegistrations(deletedLocalIds, existingLocalIds, protectedLocalIds) ?: 0
      }
    },
  )

  val monetColorMonitor = MonetColorMonitor(
    monetColorSynchronizer,
    enqueueEnrichment = iconPackImportMonitor::enrich,
    onDefaultLauncherChanged = onDefaultLauncherChanged,
    onResult = { result ->
      val state = result.diagnosticName
      val reasons = if (result is MonetColorSynchronizer.SynchronizationResult.NativeUnavailable) {
        listOfNotNull(
          NativeMonetClient.lastTransportFailure,
          NativeMonetSocketBroker.recentFailure(),
          nativeBrokerInstallFailure,
        ).distinct().joinToString("; ")
      } else ""
      val diagnostic = "Monet state=$state${if (reasons.isEmpty()) "" else "; $reasons"}"
      if (diagnostic != lastMonetState) {
        lastMonetState = diagnostic
        xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, diagnostic)
      }
      when (result) {
        is MonetColorSynchronizer.SynchronizationResult.Applied -> {
          xposed.log(
            Log.INFO, LauncherAppsDispatchCoordinator.TAG,
            "Monet icon palette acknowledged: ${result.color.toUInt().toString(16)} " +
              "packageRefresh=${result.refreshPackages}",
          )
          if (result.refreshPackages) {
            val _ = onPokeLauncher("monet palette changed")
            onSchedulePaletteRefresh()
          }
          iconPackImportMonitor.requestAppearanceSync(delayMs = 0L)
        }
        is MonetColorSynchronizer.SynchronizationResult.WriteFailed ->
          xposed.log(Log.WARN, LauncherAppsDispatchCoordinator.TAG, "Monet icon background could not be written")
        is MonetColorSynchronizer.SynchronizationResult.Restored -> {
          val _ = onPokeLauncher("monet palette restored")
          onSchedulePaletteRefresh()
          iconPackImportMonitor.requestAppearanceSync(delayMs = 0L)
        }
        else -> Unit
      }
    },
    onFailure = { failure ->
      xposed.log(Log.WARN, LauncherAppsDispatchCoordinator.TAG, "Monet icon background synchronization failed", failure)
    },
    requestPreferences = { xposed.getRemotePreferences(MonetAction.GROUP) },
    statusPreferences = { xposed.getRemotePreferences(RuntimeStatusProtocol.GROUP) },
    onStatusDiagnostic = { message -> xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Runtime status: $message") },
    onUserUnlocked = {
      launcherControl.requestNavigationStatus()
      aiHdIconControl.requestServiceProbe()
      iconPackImportMonitor.request()
      iconPackImportMonitor.requestAppearanceSync()
    },
    refreshReceipt = refreshReceipt,
    themePreferences = { xposed.getRemotePreferences(ThemeEffectsPreferences.GROUP) },
    onThemeMaterialsChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Theme material change acknowledged; reconciling mounted icons")
      onSchedulePaletteRefresh()
    },
    onLauncherLabelsChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Launcher label mode acknowledged; notifying mounted titles")
      launcherControl.requestLauncherUpdate()
    },
    onLauncherIconDimmingChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Launcher icon dimming acknowledged; notifying home screen")
      launcherControl.requestLauncherUpdate()
    },
    onDockGlassChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Dock glass choice acknowledged; notifying native home screen")
      launcherControl.requestLauncherUpdate()
    },
    onPadDockChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Pad Dock choice acknowledged; notifying native home screen")
      launcherControl.requestLauncherUpdate()
    },
    onPadRecentsChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Pad Recents choice acknowledged for live Recents layout")
    },
    onSmallFolderScaleChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "1x1 small folder scale acknowledged; notifying native home screen")
      launcherControl.requestLauncherUpdate()
    },
    onDrawerBackgroundChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "App drawer background blur choice acknowledged")
    },
    onMamlHdScaleChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "MAML dynamic icon HD scale acknowledged")
    },
    onSearchCapsuleChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Desktop search capsule action acknowledged")
    },
    onLauncherGlassChanged = {
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Launcher wallpaper glass material accepted; notifying native home screen")
      launcherControl.requestLauncherUpdate()
    },
    onPackageResourcesChanged = onPackageResourcesChanged,
    onOverlayResourcesChanged = onOverlayResourcesChanged,
    onTimeResourcesChanged = onTimeResourcesChanged,
    ensureBrokerStarted = ::ensureBrokerStarted,
  )

  fun setRecentTaskLoader(loader: ClassLoader) {
    recentTaskLoader = loader
  }

  fun installNavigationBackdrop(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle>,
    hooks: HookGroup,
  ) {
    try {
      val installed = navigationBackdrop.install(loader, oldHooks, lifecycle)
      hooks.adopt(installed)
      navigationBackdropReady = true
      navigationBackdrop.start()
    } catch (failure: Throwable) {
      logFailure("native navigation rule compatibility unavailable", failure)
    }
  }

  fun installConvertedIconRuntime(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle>,
    hooks: HookGroup,
  ) {
    try {
      val drm = ConvertedIconRuntime(xposed)
      hooks.adopt(drm.install(loader, oldHooks))
      convertedIconRuntime = drm
    } catch (failure: Throwable) {
      logFailure("converted icon DRM validation unavailable", failure)
    }
  }

  fun installAiHdIconRuntime(
    loader: ClassLoader,
    oldHooks: List<XposedInterface.HookHandle>,
    hooks: HookGroup,
  ) {
    try {
      val installed = aiHdIconRuntime.install(loader, oldHooks, lifecycle)
      hooks.adopt(installed)
      aiHdIconReady = true
      aiHdIconRuntime.start()
      aiHdIconRuntime.resetIconCustomizerCache()
    } catch (failure: Throwable) {
      aiHdIconReady = false
      logFailure("AI HD icon system feature hook unavailable", failure)
    }
  }

  fun deoptimizeAiHdIconCallers() {
    if (aiHdIconReady) aiHdIconRuntime.deoptimizeCallers()
  }

  fun startMonitors(context: Context) {
    launcherControl.start(context)
    wallpaperPresets.start(context)
    synchronized(lock) {
      if (!lifecycle.retiring && !lifecycle.retired && recentTaskIcons == null) {
        recentTaskLoader?.let { loader ->
          recentTaskIcons = RecentTaskAppIconRuntime(xposed, loader, context).also { it.start() }
        }
      }
    }
    ensureBrokerStarted(context)
    iconPackImportMonitor.start(context)
    monetColorMonitor.start(context)
    launcherControl.requestNavigationStatus()
  }

  fun requestStopAll() {
    synchronized(lock) { recentTaskIcons }?.requestStop()
    frameworkManager.stop()
    launcherSwitch.stop()
    aiHdIconControl.stop()
    aiHdIconRuntime.stop()
    NativeMonetSocketBroker.stop()
    monetColorMonitor.stop()
    navigationBackdrop.stop()
    launcherControl.stop()
    wallpaperPresets.stop()
    iconPackImportMonitor.stop()
  }

  private fun ensureBrokerStarted(context: Context) {
    synchronized(lock) {
      if (nativeBrokerReady && isHooksReady() && !lifecycle.retiring && !lifecycle.retired &&
        !NativeMonetSocketBroker.isAccepting()) {
        val _ = NativeMonetSocketBroker.start(context)
      }
    }
  }

  fun stopRecentTaskIcons(deadlineNanos: Long): Boolean {
    val runtime = synchronized(lock) { recentTaskIcons } ?: return true
    if (!runtime.stop(deadlineNanos)) return false
    synchronized(lock) { if (recentTaskIcons === runtime) recentTaskIcons = null }
    return true
  }

  fun awaitAllStopped(deadlineNanos: Long): Boolean {
    return stopRecentTaskIcons(deadlineNanos) &&
      frameworkManager.awaitStopped(deadlineNanos) &&
      launcherSwitch.awaitStopped(deadlineNanos) &&
      aiHdIconControl.awaitStopped(deadlineNanos) &&
      monetColorMonitor.awaitStopped(deadlineNanos) &&
      launcherControl.awaitStopped(deadlineNanos) &&
      wallpaperPresets.awaitStopped(deadlineNanos) &&
      iconPackImportMonitor.awaitStopped(deadlineNanos) &&
      NativeMonetSocketBroker.awaitStopped(deadlineNanos) &&
      IconResourceProbeClient.awaitOwnedReplyThreadsStopped(deadlineNanos)
  }

  fun retireValidation(): Boolean = convertedIconRuntime?.retire() ?: true

  fun resumeValidation() {
    convertedIconRuntime?.resume()
  }

  fun recentTasksStatus(): String =
    synchronized(lock) { recentTaskIcons }?.retirementStatus() ?: "released"
}
