package os.kei.hyper.home.xposed

import android.content.Context
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import os.kei.hyper.home.data.ThemeEffectsPreferences

/**
 * Owns SystemUI material-capability restoration, host default-theme synchronization, volume refresh,
 * and Control Center tile/slider refresh hooks, keeping all 6 revision/tile WeakHashMaps strictly
 * main-thread confined.
 */
internal class SystemUiMaterialControlCenterFeature(
  private val xposed: XposedInterface,
  hostClassLoader: ClassLoader,
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val replace: (Method, String, XposedInterface.Hooker) -> Unit,
  private val optionalGuard: (String) -> SystemUiHookGuard,
) {
  private val enabled = AtomicBoolean()
  private val materialRevision = AtomicLong(1L)
  private val restoredLogged = AtomicBoolean()
  private val preferenceGuard = optionalGuard("material preference")
  private val hostBridge = SystemUiHostMaterialBridge(
    xposed = xposed,
    hostClassLoader = hostClassLoader,
    lifecycle = lifecycle,
    replace = replace,
    optionalGuard = optionalGuard,
    enabled = enabled,
    onBridgeDegraded = { materialRevision.incrementAndGet() },
  )
  private val mainHandler = Handler(Looper.getMainLooper())
  private val refreshGuard = optionalGuard("material refresh")
  @Volatile private var preferences: SharedPreferences? = null

  // Strictly main-thread confined via refreshOnMainThread() and preferenceSyncRunnable.
  private val volumeRevisions = WeakHashMap<Any, Long>()
  private val controlCenterRevisions = WeakHashMap<Any, Long>()
  private val controlCenterOwners = WeakHashMap<Any, SystemUiControlCenterRefreshProfile>()
  private val tileRevisions = WeakHashMap<Any, Long>()
  private val sliderRevisions = WeakHashMap<Any, Long>()
  private val pendingTiles = WeakHashMap<Any, WeakReference<Any>>()
  private val tileOwners = WeakHashMap<Any, WeakReference<Any>>()

  private val preferenceSyncRunnable = Runnable {
    if (!lifecycle.enter()) return@Runnable
    try {
      val owners = controlCenterOwners.entries.map { it.key to it.value }
      if (enabled.get()) {
        val _ = hostBridge.syncNow()
        if (owners.isNotEmpty()) {
          refreshGuard.run(Unit) {
            owners.forEach { (owner, profile) -> refreshControlCenterOwnerIfStarted(profile, owner) }
          }
        }
      } else {
        if (owners.isNotEmpty()) {
          refreshGuard.run(Unit) {
            owners.forEach { (owner, profile) -> refreshControlCenterOwnerIfStarted(profile, owner) }
          }
        }
        // Always restore the host even if an optional Control Center view refresh fails.
        val _ = hostBridge.syncNow()
      }
    } finally {
      lifecycle.leave()
    }
  }

  private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
    if (key == null || key == ThemeEffectsPreferences.KEY) {
      if (lifecycle.enter()) try {
        val selected = preferenceGuard.run(false) { prefs.getBoolean(ThemeEffectsPreferences.KEY, false) }
        val changed = enabled.getAndSet(selected) != selected
        if (changed) materialRevision.incrementAndGet()
        restoredLogged.set(false)
        mainHandler.removeCallbacks(preferenceSyncRunnable)
        mainHandler.post(preferenceSyncRunnable)
      } finally { lifecycle.leave() }
    }
  }

  fun initializePreferences(hostInitialization: SystemUiInitialization) {
    hostInitialization.run("material preferences") {
      // Acquiring the initial remote snapshot may use Binder; hold no module monitor.
      val prefs = preferences ?: xposed.getRemotePreferences(ThemeEffectsPreferences.GROUP)
        .also { preferences = it }
      prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
      val selected = prefs.getBoolean(ThemeEffectsPreferences.KEY, false)
      if (enabled.getAndSet(selected) != selected) materialRevision.incrementAndGet()
      restoredLogged.set(false)
      true
    }
  }

  fun initializeHostBridge(hostInitialization: SystemUiInitialization, applicationProvider: () -> Any?): Boolean =
    hostBridge.initialize(hostInitialization, applicationProvider)

  fun installPluginProfiles(stages: SystemUiInitialization, profiles: SystemUiProfilesCache.Profiles) {
    val profile = profiles.material
    hostBridge.attachRealDefaultThemeReader { profile.readRealDefaultTheme() }
    hostBridge.syncInitialPolicy()
    stages.run("material gate") {
      xposed.log(Log.INFO, TAG, "SystemUI profile descriptors: " + if (profiles.restored) "restored" else "resolved")
      val materialGuard = optionalGuard("material capability")
      replace(profile.themedGate, MATERIAL_ID, XposedInterface.Hooker { chain ->
        if (!lifecycle.enter()) chain.proceed() else try {
          val original = chain.proceed()
          if (original != false || !enabled.get()) original else materialGuard.run(original) {
            val context = chain.getArg(0) as Context
            val capable = profile.capabilityGate.invoke(null, profile.capabilityArgument(context)) as Boolean
            if (!capable) {
              hostBridge.restoreRealDefaultThemeIfNeeded()
              false
            } else if (!enabled.get() || !hostBridge.ensureSyncedForPluginOverride(context)) {
              original
            } else {
              if (restoredLogged.compareAndSet(false, true)) {
                Log.i(TAG, "Restored theme-limited material; native=false capability=true; theme identity unchanged")
              }
              true
            }
          }
        } finally { lifecycle.leave() }
      })
      profile.callers.forEach { xposed.deoptimize(it) }
      xposed.log(
        Log.INFO, TAG,
        "Dynamic material profile ready: ${profile.themedGate.name} -> ${profile.capabilityGate.name}; " +
          "callers=${profile.callers.size} enabled=${enabled.get()}",
      )
      true
    }
    stages.run("volume refresh") {
      profile.volumeRefresh?.let(::installVolumeRefresh)
      profile.volumeRefreshUnavailableReason?.let { xposed.log(Log.INFO, TAG, it) }
      true
    }
    stages.run("control center refresh") {
      profiles.controlCenter.profile?.let(::installControlCenterRefresh)
      profiles.controlCenter.unavailableReason?.let { xposed.log(Log.INFO, TAG, it) }
      true
    }
  }

  fun cancelPendingSync() {
    mainHandler.removeCallbacks(preferenceSyncRunnable)
  }

  fun clearBridgeState() {
    hostBridge.clear()
  }

  fun unregisterPreferences() {
    preferences?.unregisterOnSharedPreferenceChangeListener(preferenceListener)
  }

  fun reregisterPreferences() {
    preferences?.registerOnSharedPreferenceChangeListener(preferenceListener)
  }

  fun clearPreferences() {
    preferences = null
  }

  fun resyncPreferences() {
    preferences?.let { preferenceListener.onSharedPreferenceChanged(it, null) }
  }

  private fun installVolumeRefresh(profile: VolumeMaterialRefreshProfile) {
    replace(profile.show, VOLUME_REFRESH_ID, beforeNative { chain ->
      val owner = chain.thisObject ?: return@beforeNative
      val revision = materialRevision.get()
      // The native showH reInit branch waits until the dialog is not animating.
      if (volumeRevisions[owner] != revision) {
        profile.reinitializeFlag.setBoolean(owner, true)
        volumeRevisions[owner] = revision
      }
    })
    xposed.log(Log.INFO, TAG, "Volume materials refresh at the native next-show boundary")
  }

  private fun installControlCenterRefresh(profile: SystemUiControlCenterRefreshProfile) {
    replace(profile.lifecycleEvent, CC_REFRESH_ID, afterNative { chain ->
      val owner = chain.getArg(0) ?: return@afterNative
      when ((chain.getArg(2) as? Enum<*>)?.name) {
        "ON_DESTROY" -> {
          controlCenterRevisions.remove(owner)
          controlCenterOwners.remove(owner)
        }
        "ON_START" -> {
          controlCenterOwners[owner] = profile
          hostBridge.syncForStartedControlCenter()
          refreshControlCenterOwnerIfStarted(profile, owner)
        }
      }
    })
    val tile = profile.smallTile
    replace(tile.materialChanged, TILE_REFRESH_ID, afterNative { chain ->
      chain.thisObject?.let { owner ->
        tile.icon.invoke(owner)?.let { tileOwners[it] = WeakReference(owner) }
        refreshSmallTile(tile, owner)
      }
    })
    replace(tile.pendingUpdateCompleted, TILE_COMPLETION_ID, afterNative { chain ->
      val icon = chain.getArg(0) ?: return@afterNative
      pendingTiles.remove(icon)?.get()?.let { refreshSmallTile(tile, it) }
    })
    tile.backgroundCache?.let { background ->
      replace(background.updateIconInternal, TILE_BACKGROUND_ID, afterNative { chain ->
        val icon = chain.thisObject ?: return@afterNative
        val owner = tileOwners[icon]?.get() ?: return@afterNative
        if (tile.icon.invoke(owner) !== icon) return@afterNative
        if (prepareTileBackground(tile, icon)) tile.updateResources.invoke(icon)
      })
      background.callers.forEach { xposed.deoptimize(it) }
      xposed.log(Log.INFO, TAG, "Control center real-tile background geometry follows native resources")
    }
    tile.backgroundCacheUnavailableReason?.let { xposed.log(Log.INFO, TAG, it) }
    profile.slider?.let { slider ->
      replace(slider.updateBlendBlur, SLIDER_REFRESH_ID, beforeNative { chain ->
        val owner = chain.thisObject ?: return@beforeNative
        val revision = materialRevision.get()
        if (sliderRevisions[owner] == revision) return@beforeNative
        // Blending removes the fill drawable. Restore native resources first so
        // the original opt-out branch has a fill after it clears the blend.
        slider.updateResources.invoke(owner)
        sliderRevisions[owner] = revision
      })
      slider.callers.forEach { xposed.deoptimize(it) }
      xposed.log(Log.INFO, TAG, "Control center slider resources refresh before native blend changes")
    }
    profile.sliderUnavailableReason?.let { xposed.log(Log.INFO, TAG, it) }
    profile.callers.forEach { xposed.deoptimize(it) }
    xposed.log(Log.INFO, TAG, "Control center materials refresh at the native STARTED boundary")
  }

  private fun refreshControlCenterOwnerIfStarted(profile: SystemUiControlCenterRefreshProfile, owner: Any) {
    val revision = materialRevision.get()
    if (controlCenterRevisions[owner] == revision) return
    val lifecycleOwner = profile.lifecycleField.get(owner) ?: return
    val state = (profile.lifecycleState.invoke(lifecycleOwner) as? Enum<*>)?.name
    if (state != "STARTED" && state != "RESUMED") return
    val repository = profile.materialRepository.get(owner) ?: return
    val flow = profile.materialFlow.invoke(repository) ?: return
    val mode = profile.materialValue.invoke(flow) ?: return
    if (profile.disabledModeClass.isInstance(mode)) return
    val children = profile.childControllers.get(owner) as? List<*> ?: return
    profile.updateThemeResources.invoke(owner)
    children.filterNotNull().forEach { profile.dispatchMaterialModeChanged.invoke(it, mode) }
    controlCenterRevisions[owner] = revision
    Log.i(TAG, "Control center materials refreshed at native start; revision=$revision")
  }

  private fun refreshSmallTile(profile: ControlCenterSmallTileRefreshProfile, owner: Any) {
    if ((owner as? View)?.isAttachedToWindow != true) return
    val revision = materialRevision.get()
    if (tileRevisions[owner] == revision) return
    val icon = profile.icon.invoke(owner) ?: return
    if (profile.updatePending.getBoolean(icon)) {
      pendingTiles[icon] = WeakReference(owner)
      return
    }
    val state = profile.currentState.get(icon) ?: return
    prepareTileBackground(profile, icon)
    profile.updateResources.invoke(icon)
    profile.updateIcon.invoke(icon, state, false, profile.added.getBoolean(owner), true, false)
    profile.updateEnhancement.invoke(icon)
    tileRevisions[owner] = revision
  }

  private fun prepareTileBackground(profile: ControlCenterSmallTileRefreshProfile, icon: Any): Boolean {
    if (!enabled.get()) return false
    val background = profile.backgroundCache ?: return false
    if (background.enabledBackground.get(icon) is GradientDrawable ||
      background.disabledBackground.get(icon) is GradientDrawable) return false
    val state = profile.currentState.get(icon) ?: return false
    val drawable = background.backgroundForState.invoke(icon, state) as? GradientDrawable ?: return false
    background.setEnabledBackground.invoke(icon, drawable.mutate())
    return true
  }

  /** OEM calls finish first. Only our optional refresh can fail without escaping. */
  private fun afterNative(action: (XposedInterface.Chain) -> Unit): XposedInterface.Hooker =
    XposedInterface.Hooker { chain ->
      if (!lifecycle.enter()) chain.proceed() else try {
        val result = chain.proceed()
        refreshOnMainThread(refreshGuard) { action(chain) }
        result
      } finally { lifecycle.leave() }
    }

  private fun beforeNative(action: (XposedInterface.Chain) -> Unit): XposedInterface.Hooker =
    XposedInterface.Hooker { chain ->
      if (!lifecycle.enter()) chain.proceed() else try {
        refreshOnMainThread(refreshGuard) { action(chain) }
        chain.proceed()
      } finally { lifecycle.leave() }
    }

  private fun refreshOnMainThread(guard: SystemUiHookGuard, action: () -> Unit) {
    if (Looper.myLooper() != Looper.getMainLooper()) return
    guard.run(Unit, action)
  }

  private companion object {
    const val TAG = "KeiHomeSystemUiTheme"
    const val MATERIAL_ID = "keihome.systemui.material.gate.v1"
    const val VOLUME_REFRESH_ID = "keihome.systemui.material.volume-show.v1"
    const val CC_REFRESH_ID = "keihome.systemui.material.cc-start.v1"
    const val TILE_REFRESH_ID = "keihome.systemui.material.tile-mode.v1"
    const val TILE_COMPLETION_ID = "keihome.systemui.material.tile-pending.v1"
    const val TILE_BACKGROUND_ID = "keihome.systemui.material.tile-background.v1"
    const val SLIDER_REFRESH_ID = "keihome.systemui.material.slider-blend.v1"
  }
}
