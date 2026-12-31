package os.kei.hyper.home.xposed

import os.kei.hyper.home.ui.main.isTabletLauncherDevice
import os.kei.hyper.home.status.RetirementSnapshot

import android.content.Context
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.TimeUnit

/**
 * Thin `system_server` runtime orchestrator delegating reflection profiles to [SystemServerProfile],
 * callback dispatch/workers to [LauncherAppsDispatchCoordinator], hook installation to
 * [LauncherActivityConfigHook], and monitor lifecycles to [SystemServerReceiverHost].
 */
internal class LauncherIconRefreshRuntime(
  private val xposed: XposedInterface,
  retirementSnapshot: () -> RetirementSnapshot,
) : ReloadableRuntime {
  @Volatile private var hostLoader: ClassLoader? = null
  override val exportedHostLoader: ClassLoader?
    get() = hostLoader
  private val lifecycle = IconRefreshReloadLifecycle()
  private val iconTheme = ActiveIconTheme()

  /** Pre-dispatch rename of the Themes-staged fixed-appearance copy; see [AppearanceFastSwap]. */
  private val appearanceFastSwap = AppearanceFastSwap(
    stat = { path ->
      try {
        android.system.Os.lstat(path).takeIf { android.system.OsConstants.S_ISREG(it.st_mode) }
          ?.let(AppearanceFileKey::of)
      } catch (_: android.system.ErrnoException) {
        null
      }
    },
    rename = { from, to -> android.system.Os.rename(from, to) },
  )

  private val dispatcher: LauncherAppsDispatchCoordinator = LauncherAppsDispatchCoordinator(
    xposed = xposed,
    lifecycle = lifecycle,
    iconTheme = iconTheme,
    onInvalidateIconResources = { receiverHost.monetColorSynchronizer.invalidateIconResources(clearMaskCache = false) },
    logFailure = ::logFailure,
  )

  private val receiverHost: SystemServerReceiverHost = SystemServerReceiverHost(
    retirementSnapshot = retirementSnapshot,
    xposed = xposed,
    lifecycle = lifecycle,
    iconTheme = iconTheme,
    isHooksReady = { dispatcher.isHooksReady },
    launcherContext = { dispatcher.resolveActiveContext() ?: dispatcher.resolveSystemContextIfReady() },
    refreshReceipt = { dispatcher.lastRefreshReceipt },
    onPokeLauncher = dispatcher::pokeLauncher,
    onDefaultLauncherChanged = { dispatcher.refreshLauncher() },
    onArchiveReplaced = ::onArchiveReplaced,
    onSchedulePaletteRefresh = dispatcher::schedulePaletteRefresh,
    onNotifyIcon = dispatcher::notifyIcon,
    onNotifyLauncherAppearance = dispatcher::notifyLauncherOfAppearanceChange,
    onPackageResourcesChanged = dispatcher::schedulePackageRefresh,
    onOverlayResourcesChanged = dispatcher::scheduleOverlayRefresh,
    onTimeResourcesChanged = dispatcher::scheduleTimeRefresh,
    onAppearancePrepared = appearanceFastSwap::publish,
    logFailure = ::logFailure,
  )

  private val configHook = LauncherActivityConfigHook(
    xposed = xposed,
    lifecycle = lifecycle,
    appearanceFastSwap = appearanceFastSwap,
    logFailure = ::logFailure,
  )

  val service: Any?
    get() = dispatcher.service

  fun install(
    loader: ClassLoader,
    oldService: Any?,
    oldHooks: List<XposedInterface.HookHandle> = emptyList(),
    reconcileAfterReload: Boolean = false,
  ): Boolean {
    hostLoader = loader
    val hooks = HookGroup(xposed, oldHooks)
    try {
      val resolved = SystemServerProfile.resolve(loader)
      dispatcher.attachProfile(resolved)
      receiverHost.setRecentTaskLoader(loader)
      dispatcher.recoverService(loader, oldService)
      dispatcher.prepareWorker()

      receiverHost.installNavigationBackdrop(loader, oldHooks, hooks)
      if (reconcileAfterReload) dispatcher.scheduleReconcileAfterReload()
      receiverHost.installConvertedIconRuntime(loader, oldHooks, hooks)
      receiverHost.installAiHdIconRuntime(loader, oldHooks, hooks)

      val hookResult = configHook.install(
        loader = loader,
        profile = resolved,
        hooks = hooks,
        callbacks = object : LauncherActivityConfigHook.Callbacks {
          override fun onLauncherListenerRegistered(service: Any?) {
            dispatcher.onLauncherListenerRegistered(service)
            dispatcher.refreshLauncher()
          }

          override fun onStartMonitors() {
            startMonitors(allowSystemContextFallback = false)
          }

          override fun onStartMonitorsForBinder() {
            startMonitors(allowSystemContextFallback = true)
          }

          override fun onLauncherChannelReady(needsResync: Boolean) {
            if (dispatcher.recordActiveLauncher(NativeMonetSocketBroker.latestChannelState()?.target)) {
              dispatcher.refreshLauncher()
            }
            receiverHost.monetColorMonitor.onLauncherChannelReady(needsResync)
          }

          override fun onThemeOrResourceChanged(themeChanged: Boolean) {
            dispatcher.scheduleThemeOrResourceRefresh(themeChanged)
            receiverHost.monetColorMonitor.request()
          }

          override fun onNightModeChanged(previous: Int, current: Int) {
            dispatcher.scheduleNightMode(previous, current) { immediate ->
              receiverHost.monetColorMonitor.request(immediate = immediate)
            }
          }

          override fun onUiModeChanged() {
            receiverHost.launcherControl.requestWallpaperRefresh()
            receiverHost.wallpaperPresets.onUiModeChanged()
          }

          override fun onWallpaperDimSurfaceChanged() {
            receiverHost.launcherControl.requestWallpaperRefresh()
          }

          override fun onAppearanceSyncRequested() {
            receiverHost.iconPackImportMonitor.requestAppearanceSync()
          }

          override fun onPokeLauncher(reason: String): Boolean = dispatcher.pokeLauncher(reason)

          override fun onFastSwappedArchive() {
            dispatcher.scheduleArchiveRefresh()
          }

          override fun onLauncherRebuildRequested() {
            receiverHost.iconPackImportMonitor.requestLauncherRebuild()
          }

          override fun onReadPadDockBootstrapOptions(): PadDockWireState? = try {
            val choice = os.kei.hyper.home.data.PadDockPreferences.readChoice(
              xposed.getRemotePreferences(os.kei.hyper.home.data.PadDockPreferences.GROUP),
            )
            PadDockWireState(choice, isTabletLauncherDevice())
          } catch (failure: Throwable) {
            logFailure("could not read Pad Dock bootstrap preferences", failure)
            null
          }

          override fun onSearchCapsuleTriggered(context: Context, userId: Int) {
            try {
              val choice = os.kei.hyper.home.data.SearchCapsulePreferences.readChoice(
                xposed.getRemotePreferences(os.kei.hyper.home.data.SearchCapsulePreferences.GROUP),
              )
              SearchCapsuleLauncher.launch(context, userId, choice) { priority, message ->
                xposed.log(priority, LauncherAppsDispatchCoordinator.TAG, message)
              }
            } catch (failure: Throwable) {
              logFailure("search capsule launch failed", failure)
            }
          }
        },
      )
      receiverHost.nativeBrokerReady = hookResult.nativeBrokerReady
      receiverHost.nativeBrokerInstallFailure = hookResult.nativeBrokerInstallFailure
      receiverHost.wallpaperSurfaces = hookResult.wallpaperSurfaces

      check(hooks.removeUnreplacedOldHooks { logFailure("could not remove old hook", it) })
      receiverHost.deoptimizeAiHdIconCallers()
      dispatcher.setHooksReady(true)
      startMonitors()
      xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "System-server icon refresh hooks installed")
      return true
    } catch (failure: Throwable) {
      dispatcher.setHooksReady(false)
      receiverHost.requestStopAll()
      dispatcher.stopWorker()
      val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RETIRE_TIMEOUT_MS)
      dispatcher.awaitWorkerStopped(deadline)
      receiverHost.awaitAllStopped(deadline)
      hooks.rollback { logFailure("could not remove old hook", it) }
      logFailure("unsupported system-server profile; icon refresh disabled", failure)
      return false
    }
  }

  override fun retire(saveState: () -> Unit): Boolean {
    val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(RETIRE_TIMEOUT_MS)
    val committed = lifecycle.retire(
      prepare = prepare@{
        if (dispatcher.pruneAndHasLiveClosing()) return@prepare false
        receiverHost.requestStopAll()
        dispatcher.stopWorker()
        true
      },
      await = {
        dispatcher.awaitWorkerStopped(deadline) && receiverHost.awaitAllStopped(deadline)
      },
      commit = {
        dispatcher.pruneStopped()
        saveState()
        dispatcher.retireGenerations()
      },
      rollback = {
        // Ensure a half-stopped recentTaskIcons does not stay stuck non-null on rollback.
        receiverHost.stopRecentTaskIcons(System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(500L))
        dispatcher.prepareWorker()
        if (receiverHost.navigationBackdropReady) receiverHost.navigationBackdrop.start()
        if (receiverHost.aiHdIconReady) receiverHost.aiHdIconRuntime.start()
        startMonitors()
        dispatcher.postPendingIfReady()
      },
      retireValidation = receiverHost::retireValidation,
      resumeValidation = receiverHost::resumeValidation,
    )
    // Also cover an aborted drain before the worker shutdown phase.
    if (!committed) lifecycle.reconcileMissedConfiguration {
      dispatcher.scheduleArchiveRefresh()
      receiverHost.monetColorMonitor.request()
      receiverHost.iconPackImportMonitor.requestAppearanceSync()
      receiverHost.launcherControl.requestWallpaperRefresh(resampleKeyguard = true)
      receiverHost.wallpaperPresets.onUiModeChanged()
    }
    return committed
  }

  override fun retirementStatus(): String {
    val callbacks = synchronized(lifecycle.lock) {
      "activeHooks=${lifecycle.activeHooks} activeJobs=${lifecycle.activeJobs}"
    }
    val reason = lifecycle.lastRetirementFailure?.let { " reason=[$it]" } ?: ""
    val tasks = receiverHost.recentTasksStatus()
    return "$callbacks closingWorkers=${dispatcher.hasLiveClosing()} recentTasks=[$tasks]$reason"
  }

  /** Themes replaced the active archive after Home may have drawn the old one. */
  private fun onArchiveReplaced() {
    dispatcher.pokeLauncher("archive replaced")
    // Reopening the archive does not redraw mounted icons; the batched refresh does.
    dispatcher.scheduleArchiveRefresh()
    // The import worker also schedules the Home rebuild for drawer items and unmounted entries.
  }

  private fun startMonitors(allowSystemContextFallback: Boolean = false) {
    try {
      if (dispatcher.service == null) {
        hostLoader?.let(dispatcher::recoverServiceIfMissing)
      }
      val context = dispatcher.resolveActiveContext()
        ?: (if (allowSystemContextFallback) dispatcher.resolveSystemContextIfReady() else null)
        ?: return
      dispatcher.refreshLauncher(context)
      receiverHost.startMonitors(context)
    } catch (failure: Throwable) {
      logFailure("could not observe Monet colors", failure)
    }
  }

  private fun logFailure(message: String, failure: Throwable) {
    xposed.log(Log.WARN, LauncherAppsDispatchCoordinator.TAG, message, failure)
  }

  private companion object {
    const val RETIRE_TIMEOUT_MS = 5_000L
  }
}
