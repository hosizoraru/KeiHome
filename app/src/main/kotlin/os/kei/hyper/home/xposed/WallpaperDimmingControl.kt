package os.kei.hyper.home.xposed

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.view.Display
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.WallpaperDimScene
import os.kei.hyper.home.data.WallpaperDimStrengths
import os.kei.hyper.home.data.WallpaperDimmingPreferences

/** Owned by the system-server control worker. Single authority for wallpaper dimming and SystemUI sync. */
internal class WallpaperDimmingControl(
  private val context: Context,
  private val handler: Handler,
  private val registrations: MonitorRegistrations,
  private val openPreferences: () -> SharedPreferences,
  private val surfaces: WallpaperSurfaceDimming?,
  private val active: () -> Boolean,
  private val onFailure: (Throwable) -> Unit,
  private val onPreferencesReady: (SharedPreferences) -> Unit,
) {
  private var preferences: SharedPreferences? = null
  private var platform: PlatformWallpaperDim? = null
  private var displaysSeeded = false
  private var retry = 0
  private var removedUid: Int? = null
  private var publishedState: SystemUiWallpaperDimState? = null
  private var lastSeq = 0L
  private val refreshSurfaces = AtomicBoolean(true)
  private val resampleKeyguard = AtomicBoolean(false)
  private val forceBroadcast = AtomicBoolean(false)
  private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
    if (WallpaperDimmingPreferences.affectsDimming(key)) request()
  }

  private val synchronize = object : Runnable {
    override fun run() {
      if (!active()) return
      try {
        val prefs = if (removedUid == null) connectPreferences() else null
        val uid = removedUid ?: context.packageManager.getApplicationInfo(BuildConfig.APPLICATION_ID, 0).uid
        val service = platform ?: PlatformWallpaperDim.resolve(context).also { platform = it }
        seedDisplaysIfNeeded(service.service)
        val config = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val enabled = prefs != null && config == Configuration.UI_MODE_NIGHT_YES &&
          WallpaperDimmingPreferences.enabled(prefs)
        val strengths = if (enabled) WallpaperDimmingPreferences.strengths(prefs)
          else WallpaperDimStrengths.Off
        if (!active()) return
        val seq = nextSeq()
        val uiState = if (surfaces != null) {
          // Remove this module's old global request once, preserving every other UID.
          service.update(uid, 0f) { invoke -> surfaces.suppressingUidChangeHook(invoke) }
          surfaces.update(
            context = context,
            service = service.service,
            enabled = enabled,
            strengths = strengths,
            force = refreshSurfaces.getAndSet(false),
            seq = seq,
            resampleKeyguard = resampleKeyguard.getAndSet(false),
          )
        } else {
          val uniform = strengths.forScene(WallpaperDimScene.HOME) / 100f
          service.update(uid, uniform)
          SystemUiWallpaperDimState(
            enabled = enabled,
            lockAmount = if (enabled) uniform else 0f,
            aodAmount = if (enabled) uniform else 0f,
            seq = seq,
          )
        }
        val shouldBroadcast = forceBroadcast.getAndSet(false) || uiState?.let { next ->
          publishedState?.let { prev ->
            prev.enabled != next.enabled || prev.lockAmount != next.lockAmount || prev.aodAmount != next.aodAmount
          } ?: true
        } == true
        if (shouldBroadcast && uiState != null) {
          broadcastState(uiState)
          publishedState = uiState
        }
        retry = 0
      } catch (_: PackageManager.NameNotFoundException) {
        // KeiHome is unavailable for this user.
      } catch (failure: ReflectiveOperationException) {
        onFailure(failure)
      } catch (failure: Exception) {
        refreshSurfaces.set(true)
        if (retry++ < 3) handler.postDelayed(this, 1_000)
        else onFailure(failure)
      }
    }
  }

  fun start() {
    registrations.own { surfaces?.clear() }
    val displayManager = context.getSystemService(DisplayManager::class.java)
    if (displayManager != null && surfaces != null) {
      val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = onDisplayStateUpdated(displayManager, displayId)
        override fun onDisplayChanged(displayId: Int) = onDisplayStateUpdated(displayManager, displayId)
        override fun onDisplayRemoved(displayId: Int) {
          val service = platform?.service ?: return
          if (surfaces.setDisplayDozing(service, displayId, dozing = false)) {
            request(force = true)
          }
        }
      }
      displayManager.registerDisplayListener(displayListener, handler)
      registrations.own { displayManager.unregisterDisplayListener(displayListener) }

      val screenInteractive = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) =
          onDisplayStateUpdated(displayManager, Display.DEFAULT_DISPLAY)
      }
      val screenFilter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
        addAction(Intent.ACTION_SCREEN_ON)
      }
      context.registerReceiver(screenInteractive, screenFilter, null, handler, Context.RECEIVER_NOT_EXPORTED)
      registrations.own { context.unregisterReceiver(screenInteractive) }
    }

    val events = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) = request(force = true)
    }
    val filter = IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED).apply {
      addAction(Intent.ACTION_WALLPAPER_CHANGED)
      addAction(Intent.ACTION_USER_UNLOCKED)
      addAction("android.intent.action.USER_SWITCHED")
    }
    context.registerReceiver(events, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
    registrations.own { context.unregisterReceiver(events) }

    val syncRequests = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        forceBroadcast.set(true)
        request()
      }
    }
    context.registerReceiver(
      syncRequests,
      IntentFilter(WALLPAPER_DIM_SYNC_REQUEST),
      WALLPAPER_DIM_PERMISSION,
      handler,
      Context.RECEIVER_EXPORTED,
    )
    registrations.own { context.unregisterReceiver(syncRequests) }

    val packageChanges = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        val uid = intent.getIntExtra(Intent.EXTRA_UID, -1)
        if (uid < 0 || UserHandle.getUserHandleForUid(uid) != Process.myUserHandle() ||
          intent.data?.schemeSpecificPart != BuildConfig.APPLICATION_ID
        ) return
        removedUid = uid.takeIf { intent.action == Intent.ACTION_PACKAGE_FULLY_REMOVED }
        request()
      }
    }
    context.registerReceiver(packageChanges, IntentFilter(Intent.ACTION_PACKAGE_FULLY_REMOVED).apply {
      addAction(Intent.ACTION_PACKAGE_ADDED)
      addDataScheme("package")
    }, null, handler, Context.RECEIVER_NOT_EXPORTED)
    registrations.own { context.unregisterReceiver(packageChanges) }
    request()
  }

  fun request(force: Boolean = false, resampleKeyguard: Boolean = false) {
    if (!active()) return
    if (force) refreshSurfaces.set(true)
    if (resampleKeyguard) this.resampleKeyguard.set(true)
    handler.removeCallbacks(synchronize)
    handler.post(synchronize)
  }

  private fun seedDisplaysIfNeeded(service: Any) {
    if (displaysSeeded || surfaces == null) return
    val displayManager = context.getSystemService(DisplayManager::class.java) ?: return
    val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive != false
    for (display in displayManager.displays) {
      surfaces.seedDisplayDozing(service, display.displayId, isDisplayDozing(display.displayId, display.state, interactive))
    }
    displaysSeeded = true
  }

  private fun onDisplayStateUpdated(displayManager: DisplayManager, displayId: Int) {
    if (!active()) return
    val surfaceHost = surfaces ?: return
    val service = platform?.service ?: return
    val state = displayManager.getDisplay(displayId)?.state ?: return
    val interactive = context.getSystemService(PowerManager::class.java)?.isInteractive != false
    if (surfaceHost.setDisplayDozing(service, displayId, isDisplayDozing(displayId, state, interactive))) {
      request(force = true)
    }
  }

  private fun nextSeq(): Long {
    val next = maxOf(lastSeq + 1L, SystemClock.elapsedRealtimeNanos())
    lastSeq = next
    return next
  }

  private fun broadcastState(state: SystemUiWallpaperDimState) {
    val intent = Intent(WALLPAPER_DIM_CHANGED)
      .setPackage(SystemUiThemeCompatibilityRuntime.PACKAGE_NAME)
      .putExtra(EXTRA_WALLPAPER_DIM_ENABLED, state.enabled)
      .putExtra(EXTRA_WALLPAPER_DIM_LOCK, state.lockAmount)
      .putExtra(EXTRA_WALLPAPER_DIM_AOD, state.aodAmount)
      .putExtra(EXTRA_WALLPAPER_DIM_SEQ, state.seq)
    context.sendBroadcast(intent, WALLPAPER_DIM_PERMISSION)
  }

  private fun connectPreferences(): SharedPreferences = preferences ?: openPreferences().also {
    it.registerOnSharedPreferenceChangeListener(listener)
    registrations.own { it.unregisterOnSharedPreferenceChangeListener(listener) }
    preferences = it
    onPreferencesReady(it)
  }
}
