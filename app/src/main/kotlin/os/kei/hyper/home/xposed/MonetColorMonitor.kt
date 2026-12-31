package os.kei.hyper.home.xposed

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.hardware.display.DisplayManager
import android.view.Display
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import android.os.OperationCanceledException
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.data.DockGlassPreferences
import os.kei.hyper.home.data.DrawerBackgroundPreferences
import os.kei.hyper.home.data.MamlHdScalePreferences
import os.kei.hyper.home.data.PadDockPreferences
import os.kei.hyper.home.data.PadRecentsPreferences
import os.kei.hyper.home.data.SearchCapsulePreferences
import os.kei.hyper.home.data.SmallFolderScalePreferences
import os.kei.hyper.home.data.SupportedLaunchers
import os.kei.hyper.home.data.LauncherGlassPreferences
import os.kei.hyper.home.data.LauncherIconDimmingPreferences
import os.kei.hyper.home.data.LauncherLabelPreferences
import os.kei.hyper.home.data.LauncherPerformancePreferences
import os.kei.hyper.home.data.MonetAction
import os.kei.hyper.home.data.ThemeEffectsPreferences
import os.kei.hyper.home.status.IconRefreshReceipt
import os.kei.hyper.home.status.NativeUnavailableReason
import os.kei.hyper.home.status.RuntimeStatusProtocol

internal class MonetSyncQueue {
  enum class Change { KEEP, POST, PROMOTE }
  private var queuedImmediate: Boolean? = null

  fun request(immediate: Boolean): Change {
    val queued = queuedImmediate
    if (queued == true || queued == false && !immediate) return Change.KEEP
    queuedImmediate = immediate
    return if (queued == null) Change.POST else Change.PROMOTE
  }

  fun started() { queuedImmediate = null }
}

internal class LauncherReadyQueue {
  private var queued = false
  private var running = false
  private var pendingResync = false
  private var followUp = false

  @Synchronized fun enqueue(needsResync: Boolean): Boolean {
    pendingResync = pendingResync || needsResync
    if (running) followUp = true
    if (running || queued) return false
    queued = true
    return true
  }

  @Synchronized fun begin(): Boolean {
    queued = false
    running = true
    return pendingResync.also { pendingResync = false }
  }

  @Synchronized fun finish(): Boolean {
    running = false
    queued = followUp
    followUp = false
    return queued
  }
}

// Handler-confined. A reconnect epoch is not evidence that the launcher process changed.
internal class LauncherReadyBackoff {
  private var backoffProcess: NativeMonetProcessIdentity? = null
  private var backoffStep = 0
  private var backoffUntilElapsed = 0L

  fun remaining(process: NativeMonetProcessIdentity, now: Long): Long {
    if (process != backoffProcess) reset()
    return (backoffUntilElapsed - now).coerceAtLeast(0L)
  }

  fun failed(process: NativeMonetProcessIdentity, now: Long) {
    if (remaining(process, now) > 0) return
    backoffProcess = process
    backoffUntilElapsed = now + (250L shl backoffStep)
    backoffStep = (backoffStep + 1).coerceAtMost(3)
  }

  fun reset() {
    backoffProcess = null
    backoffStep = 0
    backoffUntilElapsed = 0L
  }
}

private data class MaterialSyncOutcome(val transportFailed: Boolean = false, val observedGreeting: Boolean = false)

internal fun needsPolicyHeartbeat(
  profileVersion: Int?, monetPendingRetry: Boolean, preferencesConnected: Boolean, materialsDirty: Boolean,
): Boolean = profileVersion != 2 || monetPendingRetry || !preferencesConnected || materialsDirty

internal fun needsMonetRetry(result: MonetColorSynchronizer.SynchronizationResult): Boolean =
  result is MonetColorSynchronizer.SynchronizationResult.NativeUnavailable ||
    result is MonetColorSynchronizer.SynchronizationResult.WriteFailed ||
    result is MonetColorSynchronizer.SynchronizationResult.SelectionChanged

internal enum class LauncherMaterialChannel {
  BG_PRIORITY, FOLDER_BLUR, DRAWER_BLUR, DRAWER_IDLE, CAROUSEL_IDLE, MAML_TICKER_IDLE, ZIP_SHARE, ZIP_RELEASE,
  MAML_HD_SCALE, GLASS, DOCK, PAD_DOCK, PAD_RECENTS, SMALL_FOLDER_SCALE, DRAWER_BACKGROUND,
  SEARCH_CAPSULE, LABELS, DIMMING, THEME,
}

internal fun materialsForCapabilities(capabilities: Int): Set<LauncherMaterialChannel> {
  if (capabilities == 0) return emptySet()
  val caps = os.kei.hyper.home.status.LauncherRuntimeCapabilities
  val result = java.util.EnumSet.noneOf(LauncherMaterialChannel::class.java)
  if (capabilities and caps.BG_THREAD_PRIORITY != 0) result.add(LauncherMaterialChannel.BG_PRIORITY)
  if (capabilities and caps.FOLDER_BLUR != 0) result.add(LauncherMaterialChannel.FOLDER_BLUR)
  if (capabilities and caps.DRAWER_BLUR != 0) result.add(LauncherMaterialChannel.DRAWER_BLUR)
  if (capabilities and caps.DRAWER_IDLE != 0) result.add(LauncherMaterialChannel.DRAWER_IDLE)
  if (capabilities and caps.CAROUSEL_IDLE != 0) result.add(LauncherMaterialChannel.CAROUSEL_IDLE)
  if (capabilities and caps.MAML_TICKER_IDLE != 0) result.add(LauncherMaterialChannel.MAML_TICKER_IDLE)
  if (capabilities and caps.MAML_ZIP_SHARE != 0) result.add(LauncherMaterialChannel.ZIP_SHARE)
  if (capabilities and caps.MAML_ZIP_RELEASE != 0) result.add(LauncherMaterialChannel.ZIP_RELEASE)
  if (capabilities and caps.MAML_HD_SCALE != 0) result.add(LauncherMaterialChannel.MAML_HD_SCALE)
  if (capabilities and (caps.GLASS or caps.GLASS_PAIR) != 0) result.add(LauncherMaterialChannel.GLASS)
  if (capabilities and (caps.DOCK or caps.DOCK_LAYOUT or caps.DOCK_HORIZONTAL_PADDING) != 0) {
    result.add(LauncherMaterialChannel.DOCK)
  }
  if (capabilities and (caps.PAD_DOCK or caps.PAD_DOCK_FLOATING) != 0) {
    result.add(LauncherMaterialChannel.PAD_DOCK)
  }
  if (capabilities and caps.PAD_RECENTS != 0) result.add(LauncherMaterialChannel.PAD_RECENTS)
  if (capabilities and caps.SMALL_FOLDER_SCALE != 0) result.add(LauncherMaterialChannel.SMALL_FOLDER_SCALE)
  if (capabilities and caps.DRAWER_BACKGROUND != 0) result.add(LauncherMaterialChannel.DRAWER_BACKGROUND)
  if (capabilities and caps.SEARCH_CAPSULE != 0) result.add(LauncherMaterialChannel.SEARCH_CAPSULE)
  if (capabilities and (caps.LABELS or caps.APPEARANCE or caps.INDEPENDENT_TITLES) != 0) {
    result.add(LauncherMaterialChannel.LABELS)
  }
  if (capabilities and (caps.ICON_DIMMING or caps.LABEL_BADGE_DIMMING) != 0) {
    result.add(LauncherMaterialChannel.DIMMING)
  }
  if (capabilities and caps.THEME_MATERIALS != 0) result.add(LauncherMaterialChannel.THEME)
  return result
}

private typealias Material = LauncherMaterialChannel

/**
 * Observe only the settings and palette consumed by the known launcher.
 * All resolver calls and hashing stay off system_server's main threads.
 */
internal class MonetColorMonitor(
  private val synchronizer: MonetColorSynchronizer,
  private val onResult: (MonetColorSynchronizer.SynchronizationResult) -> Unit,
  private val onFailure: (Throwable) -> Unit,
  private val requestPreferences: () -> SharedPreferences? = { null },
  private val enqueueEnrichment: (StatusEnrichment) -> Unit = {},
  private val statusPreferences: () -> SharedPreferences? = { null },
  private val refreshReceipt: () -> IconRefreshReceipt? = { null },
  private val themePreferences: () -> SharedPreferences? = { null },
  private val onThemeMaterialsChanged: () -> Unit = {},
  private val onLauncherLabelsChanged: () -> Unit = {},
  private val onLauncherIconDimmingChanged: () -> Unit = {},
  private val onDockGlassChanged: () -> Unit = {},
  private val onPadDockChanged: () -> Unit = {},
  private val onPadRecentsChanged: () -> Unit = {},
  private val onSmallFolderScaleChanged: () -> Unit = {},
  private val onDrawerBackgroundChanged: () -> Unit = {},
  private val onMamlHdScaleChanged: () -> Unit = {},
  private val onSearchCapsuleChanged: () -> Unit = {},
  private val onLauncherGlassChanged: () -> Unit = {},
  private val onPackageResourcesChanged: (String) -> Unit = {},
  private val onOverlayResourcesChanged: (String) -> Unit = {},
  private val onTimeResourcesChanged: (Boolean) -> Unit = {},
  private val onStatusDiagnostic: (String) -> Unit = {},
  private val onDefaultLauncherChanged: () -> Unit = {},
  private val onUserUnlocked: () -> Unit = {},
  private val ensureBrokerStarted: (Context) -> Unit = {},
) {
  private val lifecycle = RestartableMonitor<Context>(
    createWorker = ::Watch,
    onFailure = onFailure,
  )
  @Volatile private var monitorStopped = false

  fun start(context: Context) {
    monitorStopped = false
    lifecycle.start(context)
  }

  fun request(immediate: Boolean = false) = lifecycle.withWorker { (it as Watch).request(immediate) }

  fun onLauncherChannelReady(needsResync: Boolean) = lifecycle.withWorker {
    (it as Watch).onLauncherChannelReady(needsResync)
  }

  fun stop() {
    monitorStopped = true
    lifecycle.stop()
    synchronizer.stop()
  }

  fun awaitStopped(deadlineNanos: Long): Boolean = lifecycle.awaitStopped(deadlineNanos) &&
    synchronizer.awaitStopped(deadlineNanos)

  private inner class Watch(private val context: Context) : MonitorWorker {
    // In system_server, service calls can hold AMS/Settings locks on this thread.
    // Background nice would also deprioritize the owner while UI callers wait.
    override val thread = HandlerThread("KeiHomeMonet", android.os.Process.THREAD_PRIORITY_DEFAULT).apply {
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    private val handler by lazy { Handler(thread.looper) }
    @Volatile override var closed = false
      private set
    private val registrations = MonitorRegistrations()
    override val cleanupComplete: Boolean get() = closed && registrations.complete
    private var cleanupQueued = false
    private val displayExecutor = RetiringDisplayListenerExecutor { handler.post(it) }
    private var lastCornerQ8: Int? = null
    private val displayListener = object : DisplayManager.DisplayListener {
      override fun onDisplayAdded(displayId: Int) = Unit
      override fun onDisplayRemoved(displayId: Int) = Unit
      override fun onDisplayChanged(displayId: Int) {
        if (closed || displayId != Display.DEFAULT_DISPLAY) return
        if (!DockGlassPreferences.read(materialPreferences)) {
          lastCornerQ8 = null
          return
        }
        val corner = DockScreenCorners.readQ8(context)
        if (corner != lastCornerQ8) {
          lastCornerQ8 = corner
          requestMaterials(Material.DOCK)
        }
      }
    }
    private var retryDelay = 1_000L
    private var actionPreferences: SharedPreferences? = null
    private var runtimePreferences: SharedPreferences? = null
    private var materialPreferences: SharedPreferences? = null
    private var lastStatusRequest: String? = null
    private var statusPreferenceFailureReported = false
    private var preferenceFailureReported = false
    private var materialPreferenceFailureReported = false
    // The framework holds listeners weakly. This worker owns the strong reference until stop.
    private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
      if (key == null || key == MonetAction.REQUEST_REVISION || key == MonetAction.REQUEST_USER ||
        key == MonetAction.REFRESH_REVISION || key == MonetAction.REFRESH_USER) request(immediate = true)
    }
    private var nextStatusLog = 0L
    private var lastStatusReason: NativeUnavailableReason? = null
    private fun statusDiagnostic(message: String, important: Boolean = false) {
      val now = SystemClock.elapsedRealtime()
      if (important || now >= nextStatusLog) {
        nextStatusLog = now + 30_000L
        onStatusDiagnostic(message)
      }
    }
    private val statusListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
      if (closed) return@OnSharedPreferenceChangeListener
      val requestIdChanged = key == null || key == RuntimeStatusProtocol.REQUEST_ID
      if (requestIdChanged || key == RuntimeStatusProtocol.REQUEST_STARTED) requestStatus()
    }
    private val changes = MaterialChanges(Material::class.java)
    private val collectChanges = Runnable {
      if (!closed) {
        changes.drainTo(dirtyMaterials)
        scheduleMaterialSync()
      }
    }
    private val materialListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
      val channel = when {
        key == null -> null
        key == ThemeEffectsPreferences.KEY -> Material.THEME
        key == LauncherPerformancePreferences.KEY_BG_THREAD_PRIORITY -> Material.BG_PRIORITY
        key == LauncherPerformancePreferences.KEY_FOLDER_BLUR -> Material.FOLDER_BLUR
        key == LauncherPerformancePreferences.KEY_DRAWER_BLUR -> Material.DRAWER_BLUR
        key == LauncherPerformancePreferences.KEY_DRAWER_IDLE -> Material.DRAWER_IDLE
        key == LauncherPerformancePreferences.KEY_CAROUSEL_IDLE -> Material.CAROUSEL_IDLE
        key == LauncherPerformancePreferences.KEY_MAML_TICKER_IDLE -> Material.MAML_TICKER_IDLE
        key == LauncherPerformancePreferences.KEY_MAML_ZIP_SHARE -> Material.ZIP_SHARE
        key == LauncherPerformancePreferences.KEY_MAML_ZIP_RELEASE -> Material.ZIP_RELEASE
        key == LauncherLabelPreferences.KEY || key == LauncherLabelPreferences.APPEARANCE -> Material.LABELS
        LauncherIconDimmingPreferences.affects(key) -> Material.DIMMING
        DockGlassPreferences.isPreferenceKey(key) -> Material.DOCK
        PadDockPreferences.isPreferenceKey(key) -> Material.PAD_DOCK
        PadRecentsPreferences.isPreferenceKey(key) -> Material.PAD_RECENTS
        SmallFolderScalePreferences.isPreferenceKey(key) -> Material.SMALL_FOLDER_SCALE
        DrawerBackgroundPreferences.isPreferenceKey(key) -> Material.DRAWER_BACKGROUND
        MamlHdScalePreferences.isPreferenceKey(key) -> Material.MAML_HD_SCALE
        SearchCapsulePreferences.isPreferenceKey(key) -> Material.SEARCH_CAPSULE
        key == LauncherGlassPreferences.KEY || key == LauncherGlassPreferences.SEARCH_KEY -> Material.GLASS
        else -> return@OnSharedPreferenceChangeListener
      }
      if (!closed) changes.offer(channel) { handler.post(collectChanges) }
    }
    private val wallpaperDirty = AtomicBoolean(true)
    private val wallpaperListener = WallpaperManager.OnColorsChangedListener { _, _ ->
      wallpaperDirty.set(true)
      request()
    }

    private fun connectActionPreferences() {
      if (closed || actionPreferences != null) return
      try {
        requestPreferences()?.let { preferences ->
          preferences.registerOnSharedPreferenceChangeListener(preferenceListener)
          actionPreferences = preferences
          registrations.own {
            preferences.unregisterOnSharedPreferenceChangeListener(preferenceListener)
            actionPreferences = null
          }
          preferenceFailureReported = false
        }
      } catch (failure: Exception) {
        if (!preferenceFailureReported) onFailure(failure)
        preferenceFailureReported = true
      }
    }

    private fun connectStatusPreferences() {
      if (closed || runtimePreferences != null) return
      try {
        statusPreferences()?.let { preferences ->
          preferences.registerOnSharedPreferenceChangeListener(statusListener)
          statusDiagnostic("listener connected fields=" + preferences.all.mapValues { it.value?.javaClass?.simpleName })
          runtimePreferences = preferences
          registrations.own {
            preferences.unregisterOnSharedPreferenceChangeListener(statusListener)
            runtimePreferences = null
          }
          statusPreferenceFailureReported = false
          requestStatus()
        }
      } catch (failure: Exception) {
        if (!statusPreferenceFailureReported) onFailure(failure)
        statusPreferenceFailureReported = true
      }
    }

    private fun connectMaterialPreferences(): Boolean {
      if (closed || materialPreferences != null) return false
      try {
        themePreferences()?.let { preferences ->
          preferences.registerOnSharedPreferenceChangeListener(materialListener)
          materialPreferences = preferences
          registrations.own {
            preferences.unregisterOnSharedPreferenceChangeListener(materialListener)
            materialPreferences = null
          }
          materialPreferenceFailureReported = false
          return true
        }
      } catch (failure: Exception) {
        if (!materialPreferenceFailureReported) onFailure(failure)
        materialPreferenceFailureReported = true
      }
      return false
    }

    // All mutations, including preference notifications, are serialized on the monitor handler.
    private val dirtyMaterials = java.util.EnumSet.noneOf(Material::class.java)
    private var lastSyncedResyncEpoch = -1L
    private var monetPendingRetry = false
    private var lastFullMaterialSyncProcess: NativeMonetProcessIdentity? = null
    private var lastObservedCapabilitiesProcess: NativeMonetProcessIdentity? = null
    private var lastObservedCapabilities = 0

    private fun observeGreeting(greeting: NativeMonetGreeting?): Boolean {
      if (greeting == null) return false
      readyBackoff.reset()
      handler.removeCallbacks(retryReady)
      if (greeting.process != lastObservedCapabilitiesProcess) {
        lastObservedCapabilitiesProcess = greeting.process
        lastObservedCapabilities = greeting.capabilities
        return false
      }
      val added = greeting.capabilities and lastObservedCapabilities.inv()
      if (added == 0) return false
      lastObservedCapabilities = lastObservedCapabilities or greeting.capabilities
      dirtyMaterials.addAll(materialsForCapabilities(added))
      if (added and NativeMonetProtocol.MONET_CAPABILITY != 0) {
        monetPendingRetry = true
        return true
      }
      return false
    }

    private fun requestMaterials(channel: Material? = null) {
      if (closed) return
      if (channel == null) dirtyMaterials.addAll(Material.entries) else dirtyMaterials.add(channel)
      scheduleMaterialSync()
    }

    private fun scheduleMaterialSync() {
      handler.removeCallbacks(synchronizeMaterials)
      handler.post(synchronizeMaterials)
    }

    private val synchronizeMaterials = Runnable { syncDirtyMaterials() }

    private fun syncDirtyMaterials(): MaterialSyncOutcome {
      val canRun = synchronized(this@Watch) {
        if (closed || monitorStopped) return MaterialSyncOutcome()
        synchronizer.start()
      }
      if (!canRun) {
        if (!closed) {
          handler.removeCallbacks(synchronizeMaterials)
          handler.postDelayed(synchronizeMaterials, 1_000L)
        }
        return MaterialSyncOutcome()
      }
      ensureBrokerStarted(context)
      val resync = reconcileChannel(NativeMonetSocketBroker.latestChannelState())
      if (connectMaterialPreferences()) dirtyMaterials.addAll(Material.entries)
      val activeProcess = NativeMonetSocketBroker.latestProcess()
      if (activeProcess != null && activeProcess != lastFullMaterialSyncProcess) {
        dirtyMaterials.addAll(Material.entries)
      }
      var observedGreeting = false
      var transportFailed = false
      for (channel in Material.entries) {
        if (closed) break
        if (statusQueued.get()) break
        if (channel !in dirtyMaterials) continue
        try {
          val exchangesBefore = synchronizer.exchangeCount
          val changed = when (channel) {
            Material.BG_PRIORITY -> synchronizer.synchronizeBgThreadPriority(context, materialPreferences) { !closed }
            Material.FOLDER_BLUR -> synchronizer.synchronizeFolderBlur(context, materialPreferences) { !closed }
            Material.DRAWER_BLUR -> synchronizer.synchronizeDrawerBlur(context, materialPreferences) { !closed }
            Material.DRAWER_IDLE -> synchronizer.synchronizeDrawerIdle(context, materialPreferences) { !closed }
            Material.CAROUSEL_IDLE -> synchronizer.synchronizeCarouselIdle(context, materialPreferences) { !closed }
            Material.MAML_TICKER_IDLE -> synchronizer.synchronizeMamlTickerIdle(context, materialPreferences) { !closed }
            Material.ZIP_SHARE -> synchronizer.synchronizeMamlZipShare(context, materialPreferences) { !closed }
            Material.ZIP_RELEASE -> synchronizer.synchronizeMamlZipRelease(context, materialPreferences) { !closed }
            Material.MAML_HD_SCALE -> synchronizer.synchronizeMamlHdScale(context, materialPreferences) { !closed }
            Material.GLASS -> synchronizer.synchronizeLauncherGlass(context, materialPreferences) { !closed }
            Material.DOCK -> synchronizer.synchronizeDockGlass(context, materialPreferences) { !closed }
            Material.PAD_DOCK -> synchronizer.synchronizePadDock(context, materialPreferences) { !closed }
            Material.PAD_RECENTS -> synchronizer.synchronizePadRecents(context, materialPreferences) { !closed }
            Material.SMALL_FOLDER_SCALE -> synchronizer.synchronizeSmallFolderScale(context, materialPreferences) { !closed }
            Material.DRAWER_BACKGROUND -> synchronizer.synchronizeDrawerBackground(context, materialPreferences) { !closed }
            Material.SEARCH_CAPSULE -> synchronizer.synchronizeSearchCapsule(context, materialPreferences) { !closed }
            Material.LABELS -> synchronizer.synchronizeLauncherLabels(context, materialPreferences) { !closed }
            Material.DIMMING -> synchronizer.synchronizeIconDimming(context, materialPreferences) { !closed }
            Material.THEME -> synchronizer.synchronizeThemeMaterials(context, materialPreferences, { !closed })
          }
          if (synchronizer.exchangeCount != exchangesBefore) {
            val greeting = synchronizer.lastGreeting
            observedGreeting = observedGreeting || greeting != null
            observeGreeting(greeting)
            if (synchronizer.lastExchangeNeedsRetry) {
              transportFailed = true
              break
            }
          }
          dirtyMaterials.remove(channel)
          if (changed && !closed) when (channel) {
            Material.GLASS -> onLauncherGlassChanged()
            Material.DOCK -> onDockGlassChanged()
            Material.PAD_DOCK -> onPadDockChanged()
            Material.PAD_RECENTS -> onPadRecentsChanged()
            Material.SMALL_FOLDER_SCALE -> onSmallFolderScaleChanged()
            Material.DRAWER_BACKGROUND -> onDrawerBackgroundChanged()
            Material.MAML_HD_SCALE -> onMamlHdScaleChanged()
            Material.SEARCH_CAPSULE -> onSearchCapsuleChanged()
            Material.LABELS -> onLauncherLabelsChanged()
            Material.DIMMING -> onLauncherIconDimmingChanged()
            Material.THEME -> onThemeMaterialsChanged()
            Material.BG_PRIORITY, Material.FOLDER_BLUR, Material.DRAWER_BLUR, Material.DRAWER_IDLE,
            Material.CAROUSEL_IDLE, Material.MAML_TICKER_IDLE, Material.ZIP_SHARE, Material.ZIP_RELEASE -> Unit
          }
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
      }
      val syncedProcess = NativeMonetSocketBroker.latestProcess()
      if (!transportFailed && !closed && dirtyMaterials.isEmpty() && syncedProcess != null &&
        (activeProcess == null || syncedProcess == activeProcess)
      ) {
        lastFullMaterialSyncProcess = syncedProcess
      }
      if (resync && !transportFailed) request(immediate = true)
      if (!shouldScheduleHeartbeat()) handler.removeCallbacks(heartbeat)
      else if (!closed && dirtyMaterials.isNotEmpty() && !handler.hasCallbacks(heartbeat)) {
        handler.postDelayed(heartbeat, HEARTBEAT_MS)
      }
      return MaterialSyncOutcome(transportFailed, observedGreeting)
    }

    private val statusQueued = AtomicBoolean()

    private fun requestStatus() {
      // Allow one RemotePreferences batch to settle without sliding the deadline.
      if (!closed && statusQueued.compareAndSet(false, true)) handler.postDelayed(checkStatus, 25L)
    }

    private val checkStatus = Runnable {
      if (closed) return@Runnable
      statusQueued.set(false)
      try {
        val request = RuntimeStatusProtocol.readRequest(runtimePreferences) ?: run {
          statusDiagnostic("request missing fields=" + runtimePreferences?.all?.mapValues { it.value?.javaClass?.simpleName })
          return@Runnable
        }
        if (request.id == lastStatusRequest || !request.isPending(SystemClock.elapsedRealtime())) return@Runnable
        synchronized(this@Watch) {
          if (closed || monitorStopped) return@Runnable
          synchronizer.start()
        }
        ensureBrokerStarted(context)
        // Report unavailable/draining native workers instead of withholding the status receipt.
        val isCurrent = {
          !closed && !Thread.currentThread().isInterrupted &&
            request.isPending(SystemClock.elapsedRealtime()) &&
            RuntimeStatusProtocol.readRequest(runtimePreferences) == request
        }
        val started = SystemClock.elapsedRealtime()
        var changed = false
        val reported = synchronizer.reportRuntimeStatus(
          context, request, refreshReceipt(), isCurrent, onStatusDiagnostic,
          enqueue = enqueueEnrichment, cancelled = { closed || statusQueued.get() },
          onReason = {
            changed = it != lastStatusReason
            lastStatusReason = it
          },
          onLauncherObserved = { observed ->
            if (!closed && !monitorStopped && isCurrent()) {
              val channel = NativeMonetSocketBroker.latestChannelState()
              observeGreeting(synchronizer.lastGreeting)
              if (reconcileChannel(channel)) request(immediate = true)
              if (channel?.profileVersion == 1 &&
                synchronizer.hasExpiredV1Leases(observed, request.userId, SystemClock.elapsedRealtime())
              ) dirtyMaterials.addAll(Material.entries)
              if (observed != lastFullMaterialSyncProcess) dirtyMaterials.addAll(Material.entries)
            }
          },
        )
        val elapsed = SystemClock.elapsedRealtime() - started
        statusDiagnostic("report id=${request.id.take(8)} sent=$reported reason=$lastStatusReason elapsed=$elapsed",
          changed || !reported || elapsed >= 500)
        if (reported) {
          lastStatusRequest = request.id
        }
      } catch (failure: Exception) {
        if (!closed) onFailure(failure)
      } finally {
        if (!closed && dirtyMaterials.isNotEmpty()) scheduleMaterialSync()
      }
    }

    private val syncQueue = MonetSyncQueue()
    private val synchronize = Runnable {
      synchronized(this@Watch) { syncQueue.started() }
      if (closed) return@Runnable
      try {
        connectStatusPreferences()
      } catch (failure: Exception) {
        onFailure(failure)
      }
      val canRun = synchronized(this@Watch) {
        if (closed || monitorStopped) return@Runnable
        synchronizer.start()
      }
      if (!closed) {
        // A refused hot reload can leave cancelled native I/O unwinding.
        // Reopen only once that worker is gone, without blocking system hooks.
        if (!canRun) {
          statusDiagnostic("native worker draining; status listener remains available")
          request()
          return@Runnable
        }
        var nextDelay = HEARTBEAT_MS
        try {
          connectActionPreferences()
          connectStatusPreferences()
          if (connectMaterialPreferences()) dirtyMaterials.addAll(Material.entries)
          // Renew the independent opt-in before any Monet-OFF/manual/no-palette early return.
          // A rejected optional opcode does not change normal Monet retry/publication state.
          handler.removeCallbacks(synchronizeMaterials)
          handler.removeCallbacks(collectChanges)
          changes.drainTo(dirtyMaterials)
          val channel = NativeMonetSocketBroker.latestChannelState()
          reconcileChannel(channel)
          if (channel == null || channel.profileVersion == 1) dirtyMaterials.addAll(Material.entries)
          val prePass = if (dirtyMaterials.isNotEmpty()) syncDirtyMaterials() else MaterialSyncOutcome()
          if (statusQueued.get()) {
            request()
            return@Runnable
          }
          val before = synchronizer.exchangeCount
          val wallpaperChanged = wallpaperDirty.getAndSet(false)
          val result = synchronizer.synchronize(
            context, observer, actionPreferences, wallpaperChanged,
            transportUnavailable = prePass.transportFailed && !prePass.observedGreeting,
          ) { !closed }
          if (wallpaperChanged && result is MonetColorSynchronizer.SynchronizationResult.NativeUnavailable) {
            wallpaperDirty.set(true)
          }
          val monetAdded = before != synchronizer.exchangeCount && observeGreeting(synchronizer.lastGreeting)
          if (!prePass.transportFailed && dirtyMaterials.isNotEmpty()) syncDirtyMaterials()
          onResult(result)
          val openMiuiHomeActive = result is MonetColorSynchronizer.SynchronizationResult.NativeUnavailable &&
            runCatching {
              val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
              val userPm = NativeMonetPlatformMembers.forUser(context, user).packageManager
              SupportedLaunchers.defaultHome(userPm) == os.kei.hyper.home.data.MIUI_HOME_PACKAGE &&
                os.kei.hyper.home.data.OpenMiuiHomeSupport.isInstalledOpenMiuiHome(userPm)
            }.getOrDefault(false)
          monetPendingRetry = if (openMiuiHomeActive) false else monetAdded || needsMonetRetry(result)
          if (monetPendingRetry) {
            nextDelay = retryDelay
            retryDelay = (retryDelay * 2).coerceAtMost(HEARTBEAT_MS)
          } else {
            retryDelay = 1_000L
          }
        } catch (_: OperationCanceledException) {
          wallpaperDirty.set(true)
          monetPendingRetry = true
          nextDelay = retryDelay
          retryDelay = (retryDelay * 2).coerceAtMost(HEARTBEAT_MS)
        } catch (_: IconProbeCancelledException) {
          // Probe cancellation reflects launcher/package invalidation, not a wallpaper change.
          monetPendingRetry = true
          nextDelay = retryDelay
          retryDelay = (retryDelay * 2).coerceAtMost(HEARTBEAT_MS)
        } catch (failure: Throwable) {
          monetPendingRetry = true
          nextDelay = retryDelay
          retryDelay = (retryDelay * 2).coerceAtMost(HEARTBEAT_MS)
          onFailure(failure)
        } finally {
          handler.removeCallbacks(heartbeat)
          if (!closed && shouldScheduleHeartbeat()) handler.postDelayed(heartbeat, nextDelay)
        }
      }
    }
    private fun shouldScheduleHeartbeat() = needsPolicyHeartbeat(
      NativeMonetSocketBroker.latestChannelState()?.profileVersion, monetPendingRetry,
      actionPreferences != null && runtimePreferences != null && materialPreferences != null,
      dirtyMaterials.isNotEmpty(),
    )

    private val heartbeat = Runnable { request() }

    private fun reconcileChannel(channel: ChannelState?): Boolean {
      if (channel == null || channel.resyncEpoch == lastSyncedResyncEpoch) return false
      synchronizer.invalidateForResync(channel.resyncEpoch)
      dirtyMaterials.addAll(Material.entries)
      lastSyncedResyncEpoch = channel.resyncEpoch
      return true
    }

    private val readyQueue = LauncherReadyQueue()
    private val readyBackoff = LauncherReadyBackoff()
    private var deferredResync = false
    private val retryReady = Runnable {
      if (!closed && NativeMonetSocketBroker.hasPendingChannel()) onLauncherChannelReady(false)
    }

    fun onLauncherChannelReady(needsResync: Boolean) {
      if (!closed && readyQueue.enqueue(needsResync)) handler.post(handleLauncherChannelReady)
    }

    private val handleLauncherChannelReady: Runnable = object : Runnable {
      override fun run() {
        val needsResync = readyQueue.begin()
        try {
          if (!closed) processLauncherChannel(needsResync)
        } finally {
          if (readyQueue.finish() && !closed) handler.post(this)
        }
      }
    }

    private fun processLauncherChannel(needsResync: Boolean) {
      val channel = NativeMonetSocketBroker.latestChannelState() ?: return
      deferredResync = deferredResync || needsResync
      if (readyBackoff.remaining(channel.process, SystemClock.elapsedRealtime()) > 0) return
      handler.removeCallbacks(retryReady)
      val resync = reconcileChannel(channel) || deferredResync
      deferredResync = false
      var outcome = if (dirtyMaterials.isNotEmpty()) syncDirtyMaterials() else MaterialSyncOutcome()
      if (!statusQueued.get() && !outcome.transportFailed && channel.profileVersion == 2 &&
        NativeMonetSocketBroker.hasPendingChannel(channel.process)
      ) {
        val canAdopt = synchronized(this@Watch) {
          if (closed || monitorStopped) return
          synchronizer.start()
        }
        val before = synchronizer.exchangeCount
        val adopted = canAdopt && synchronizer.adoptPendingChannel(context) { !closed }
        val greeting = if (before != synchronizer.exchangeCount) synchronizer.lastGreeting else null
        observeGreeting(greeting)
        val second = if (adopted && dirtyMaterials.isNotEmpty()) syncDirtyMaterials() else MaterialSyncOutcome()
        outcome = MaterialSyncOutcome(
          !adopted || second.transportFailed, outcome.observedGreeting || greeting != null || second.observedGreeting,
        )
      }
      if (closed) return
      if (outcome.transportFailed) {
        deferredResync = resync
        if (!outcome.observedGreeting) {
          val now = SystemClock.elapsedRealtime()
          readyBackoff.failed(channel.process, now)
          handler.postDelayed(retryReady, readyBackoff.remaining(channel.process, now))
        }
        if (!handler.hasCallbacks(heartbeat)) handler.postDelayed(heartbeat, HEARTBEAT_MS)
        return
      }
      if (resync) request(immediate = true)
    }

    private val observer by lazy {
      object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) = request()
      }
    }

    override fun start() {
      thread.start()
      handler.post {
        if (closed) return@post
        ensureBrokerStarted(context)
        connectActionPreferences()
        try {
          val unlockReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
              if (closed || intent.action != Intent.ACTION_USER_UNLOCKED) return
              onUserUnlocked()
              requestStatus()
            }
          }
          context.registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_UNLOCKED),
            null, handler, Context.RECEIVER_NOT_EXPORTED)
          registrations.own { context.unregisterReceiver(unlockReceiver) }
        } catch (failure: Exception) { onFailure(failure) }
        try {
          fun homeForUser(user: Int): String? =
            SupportedLaunchers.defaultHome(NativeMonetPlatformMembers.forUser(context, user).packageManager)
          val lastHomeByUser = mutableMapOf<Int, String?>()
          val _ = runCatching {
            val initialUser = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
            lastHomeByUser[initialUser] = homeForUser(initialUser)
          }
          val homeReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
              if (closed || intent.action != ACTION_PREFERRED_ACTIVITY_CHANGED) return
              val currentUser = runCatching { NativeMonetPlatformMembers.currentUser.invoke(null) as Int }
                .getOrElse { return }
              val targetUser = intent.getIntExtra(EXTRA_USER_HANDLE, currentUser)
              val home = runCatching { homeForUser(targetUser) }.getOrElse { return }
              val hadPrevious = targetUser in lastHomeByUser
              val previous = lastHomeByUser.put(targetUser, home)
              if (hadPrevious && home == previous) return
              if (targetUser != currentUser) return
              onDefaultLauncherChanged()
              val channel = NativeMonetSocketBroker.latestChannelState()
              if (channel != null && channel.target.userId == currentUser &&
                channel.target.packageName != home) request()
            }
          }
          val filter = IntentFilter(ACTION_PREFERRED_ACTIVITY_CHANGED)
          val registeredAllUsers = runCatching {
            val allUsers = android.os.UserHandle::class.java.getField("ALL").get(null) as android.os.UserHandle
            Context::class.java.getMethod(
              "registerReceiverAsUser",
              BroadcastReceiver::class.java,
              android.os.UserHandle::class.java,
              IntentFilter::class.java,
              String::class.java,
              Handler::class.java,
            ).invoke(context, homeReceiver, allUsers, filter, null, handler)
            true
          }.getOrDefault(false)
          if (!registeredAllUsers) {
            context.registerReceiver(homeReceiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
          }
          registrations.own { context.unregisterReceiver(homeReceiver) }
        } catch (failure: Exception) { onFailure(failure) }
        try {
          val configurationReceiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
              if (!closed && intent.action == Intent.ACTION_CONFIGURATION_CHANGED) {
                requestMaterials()
              }
            }
          }
          context.registerReceiver(configurationReceiver, IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
            null, handler, Context.RECEIVER_NOT_EXPORTED)
          registrations.own { context.unregisterReceiver(configurationReceiver) }
        } catch (failure: Exception) { onFailure(failure) }
        try {
          val packageObserver = os.kei.hyper.home.data.PackageChangeObserver(
            context, handler, ignoreComponents = { name, user, changed ->
              nonLauncherChanges(name, changed) {
                val owner = NativeMonetPlatformMembers.contextUser.invoke(context) as Int
                val target = if (user == NativeMonetPlatformMembers.userHandle.invoke(null, owner)) context
                  else NativeMonetPlatformMembers.userContext.invoke(context, user, 0) as Context
                target.packageManager
              }
            },
          ) { name ->
            if (!closed) {
              if (name == os.kei.hyper.home.data.MIUI_HOME_PACKAGE) {
                NativeMonetSocketBroker.invalidateChannelForLauncherChange()
              }
              synchronizer.invalidateIconResources(name)
              onPackageResourcesChanged(name)
              request()
            }
          }
          registrations.own { packageObserver.close() }
        } catch (failure: Exception) { onFailure(failure) }
        try {
          val overlayObserver = os.kei.hyper.home.data.IconOverlayObserver(context, handler) { target ->
            if (!closed) {
              synchronizer.invalidateIconResources(target.takeUnless { it == "android" })
              onOverlayResourcesChanged(target)
              request()
            }
          }
          registrations.own { overlayObserver.close() }
        } catch (failure: Exception) { onFailure(failure) }
        try {
          val timeObserver = os.kei.hyper.home.data.IconTimeObserver(context, handler) { calendarOnly ->
            if (!closed) onTimeResourcesChanged(calendarOnly)
          }
          registrations.own { timeObserver.close() }
        } catch (failure: Exception) { onFailure(failure) }
        connectMaterialPreferences()
        try {
          context.getSystemService(DisplayManager::class.java)?.let {
            // The Handler overload creates a HandlerExecutor that throws on late dispatch
            // after quit, even when the delegate's listener generation was cancelled.
            // A failed registration reply must not discard possible framework ownership.
            registrations.own { it.unregisterDisplayListener(displayListener) }
            lastCornerQ8 = DockScreenCorners.readQ8(context)
            it.registerDisplayListener(
              displayExecutor,
              DisplayManager.EVENT_TYPE_DISPLAY_ADDED or DisplayManager.EVENT_TYPE_DISPLAY_CHANGED or
                DisplayManager.EVENT_TYPE_DISPLAY_REMOVED,
              displayListener,
            )
          }
        } catch (failure: Exception) { onFailure(failure) }
        requestMaterials()
        try {
          connectStatusPreferences()
          val resolver = context.contentResolver
          registrations.own { resolver.unregisterContentObserver(observer) }
          resolver.registerContentObserver(
            Settings.System.getUriFor("key_monochrome"), false, observer,
          )
          resolver.registerContentObserver(
            Settings.System.getUriFor("key_monochrome_color"), false, observer,
          )
          resolver.registerContentObserver(
            Uri.parse("content://com.miui.launcher.wallpaper.palette"), false, observer,
          )
          val wallpaper = WallpaperManager.getInstance(context)
          registrations.own { wallpaper.removeOnColorsChangedListener(wallpaperListener) }
          wallpaper.addOnColorsChangedListener(wallpaperListener, handler)
        } catch (failure: Throwable) {
          onFailure(failure)
        } finally {
          // Material renewal must still run if a palette/wallpaper observer is unavailable.
          if (!closed) request()
        }
      }
    }

    @Synchronized fun request(immediate: Boolean = false) {
      if (closed) return
      when (syncQueue.request(immediate)) {
        MonetSyncQueue.Change.KEEP -> return
        MonetSyncQueue.Change.PROMOTE -> handler.removeCallbacks(synchronize)
        MonetSyncQueue.Change.POST -> Unit
      }
      handler.removeCallbacks(heartbeat)
      if (immediate) handler.post(synchronize) else handler.postDelayed(synchronize, DEBOUNCE_MS)
    }

    @Synchronized
    override fun stop() {
      if (cleanupQueued || closed && registrations.complete) {
        synchronizer.stop()
        return
      }
      closed = true
      synchronizer.stop()
      displayExecutor.close()
      handler.removeCallbacksAndMessages(null)
      cleanupQueued = true
      val posted = handler.post {
        var complete = false
        try {
          complete = registrations.release(onFailure)
        } finally {
          synchronized(this@Watch) {
            cleanupQueued = false
            // A failed release retains ownership and an idle looper for the next explicit retry.
            if (complete) thread.quitSafely()
          }
        }
      }
      if (!posted) {
        cleanupQueued = false
        onFailure(IllegalStateException("Monet observer cleanup queue is unavailable"))
      }
      // Release a probe's latch wait before the API 102 generation handover.
      thread.interrupt()
    }
  }

  private companion object {
    const val DEBOUNCE_MS = 750L
    const val HEARTBEAT_MS = 15_000L
  }
}

private const val COMPONENT_FLAGS = PackageManager.MATCH_DISABLED_COMPONENTS or
  PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS or PackageManager.MATCH_DIRECT_BOOT_AWARE or
  PackageManager.MATCH_DIRECT_BOOT_UNAWARE

@Suppress("DEPRECATION")
private fun nonLauncherChanges(name: String, changed: Array<String>, manager: () -> PackageManager): Boolean {
  val pm by lazy(LazyThreadSafetyMode.NONE, manager)
  return provenNonLauncherChanges(name, changed, isActivity = { className ->
    val component = ComponentName(name, className)
    try {
      pm.getActivityInfo(component, COMPONENT_FLAGS)
      true
    } catch (_: PackageManager.NameNotFoundException) {
      try {
        pm.getServiceInfo(component, COMPONENT_FLAGS)
      } catch (_: PackageManager.NameNotFoundException) {
        try {
          pm.getReceiverInfo(component, COMPONENT_FLAGS)
        } catch (_: PackageManager.NameNotFoundException) {
          pm.getProviderInfo(component, COMPONENT_FLAGS)
        }
      }
      false
    }
  }, launchers = {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(name)
    buildSet {
      for (resolved in pm.queryIntentActivities(intent, COMPONENT_FLAGS)) {
        val activity = requireNotNull(resolved.activityInfo)
        require(activity.packageName == name)
        require(activity.name.isNotBlank())
        add(activity.name)
        activity.targetActivity?.let(::add)
      }
    }
  })
}

internal fun provenNonLauncherChanges(
  name: String, changed: Array<String>, isActivity: (String) -> Boolean, launchers: () -> Set<String>,
): Boolean = try {
  fun normalize(value: String) = if (value.startsWith('.')) name + value else value
  val entries by lazy(LazyThreadSafetyMode.NONE) { launchers().mapTo(mutableSetOf(), ::normalize) }
  changed.isNotEmpty() && name !in changed && changed.all {
    val component = normalize(it)
    component.isNotBlank() && (!isActivity(component) || entries.isNotEmpty() && component !in entries)
  }
} catch (_: Exception) {
  false
}

// Intent.ACTION_PREFERRED_ACTIVITY_CHANGED / EXTRA_USER_HANDLE are hidden from the public SDK.
private const val ACTION_PREFERRED_ACTIVITY_CHANGED = "android.intent.action.ACTION_PREFERRED_ACTIVITY_CHANGED"
private const val EXTRA_USER_HANDLE = "android.intent.extra.user_handle"
