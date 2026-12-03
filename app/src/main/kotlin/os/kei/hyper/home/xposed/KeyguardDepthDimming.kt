package os.kei.hyper.home.xposed

import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LightingColorFilter
import android.graphics.RenderEffect
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.math.abs
import os.kei.hyper.home.data.WallpaperDimScene
import os.kei.hyper.home.data.WallpaperDimmingPreferences

internal fun isDisplayDozingState(state: Int): Boolean =
  state == Display.STATE_DOZE || state == Display.STATE_DOZE_SUSPEND

/**
 * Resolves whether [displayId] is currently presenting AOD.
 * On HyperOS Fullscreen AOD (e.g. LTPO 120Hz -> 1Hz settle), Display 0 enters non-interactive
 * `Dozing` immediately while `Display.state` stays `STATE_ON` for several seconds before
 * switching to `STATE_DOZE`/`STATE_DOZE_SUSPEND`. Secondary displays remain strictly isolated to
 * their own `Display.state`.
 */
internal fun isDisplayDozing(displayId: Int, displayState: Int, primaryInteractive: Boolean): Boolean =
  isDisplayDozingState(displayState) ||
    (displayId == Display.DEFAULT_DISPLAY && displayState == Display.STATE_ON && !primaryInteractive)

internal fun resolveTargetDimAmount(state: SystemUiWallpaperDimState, displayDozing: Boolean): Float =
  if (!state.enabled) 0f
  else (if (displayDozing) state.aodAmount else state.lockAmount).coerceIn(0f, 1f)

/**
 * Diagonal RGB scale matrix with zero translation offset and alpha = 1.
 * Preserves premultiplied alpha transparency with zero halos around depth cutouts and commutes
 * cleanly after OEM shaders such as HyperOS `RE_MiWallpaperAnim_yahei`.
 */
internal fun buildDimColorMatrix(dimAmount: Float): FloatArray {
  val scale = (1f - dimAmount.coerceIn(0f, 1f)).coerceIn(0f, 1f)
  return floatArrayOf(
    scale, 0f, 0f, 0f, 0f,
    0f, scale, 0f, 0f, 0f,
    0f, 0f, scale, 0f, 0f,
    0f, 0f, 0f, 1f, 0f,
  )
}

/** Matches the `LightingColorFilter(Color.rgb(b, b, b), 0)` applied by earlier KeiHome versions. */
internal fun isLegacyKeiHomeLightingColor(colorMultiply: Int, colorAdd: Int): Boolean {
  if (colorAdd != 0) return false
  val r = (colorMultiply ushr 16) and 0xFF
  val g = (colorMultiply ushr 8) and 0xFF
  val b = colorMultiply and 0xFF
  return r == g && g == b && r in 0..254
}

/** Pure-Kotlin tracker for OEM vs post-composed `RenderEffect` state across tracked SystemUI views. */
internal class DepthEffectState<V : Any, E : Any> {
  internal data class Entry<E : Any>(
    var oemEffect: E?,
    var appliedEffect: E?,
    var appliedDim: Float = 0f,
  )

  private val entries = WeakHashMap<V, Entry<E>>()

  val size: Int get() = entries.size

  fun contains(view: V): Boolean = entries.containsKey(view)

  fun keysSnapshot(): List<V> = entries.keys.toList()

  fun register(view: V, currentOemEffect: E?): Boolean {
    if (entries.containsKey(view)) return false
    entries[view] = Entry(oemEffect = currentOemEffect, appliedEffect = currentOemEffect, appliedDim = 0f)
    return true
  }

  fun unregister(view: V, restore: (E?) -> Unit): Boolean {
    val removed = entries.remove(view) ?: return false
    if (removed.appliedEffect !== removed.oemEffect || removed.appliedDim > 0f) {
      restore(removed.oemEffect)
    }
    return true
  }

  fun onOemEffectSet(
    view: V,
    oemEffect: E?,
    dimAmount: Float,
    compose: (E?, Float) -> E?,
  ): E? {
    val entry = entries[view] ?: return oemEffect
    entry.oemEffect = oemEffect
    val target = normalizeDim(dimAmount)
    val composed = if (target == 0f) oemEffect else compose(oemEffect, target)
    entry.appliedEffect = composed
    entry.appliedDim = target
    return composed
  }

  fun syncView(
    view: V,
    dimAmount: Float,
    compose: (E?, Float) -> E?,
    apply: (E?) -> Unit,
  ) {
    val entry = entries[view] ?: return
    val target = normalizeDim(dimAmount)
    if (abs(entry.appliedDim - target) <= DIM_EPSILON &&
      (target > 0f || entry.appliedEffect === entry.oemEffect)
    ) return
    val composed = if (target == 0f) entry.oemEffect else compose(entry.oemEffect, target)
    entry.appliedEffect = composed
    entry.appliedDim = target
    apply(composed)
  }

  fun clearAll(restore: (V, E?) -> Unit) {
    var firstFailure: Throwable? = null
    for ((view, entry) in entries.entries.toList()) {
      try {
        if (entry.appliedEffect !== entry.oemEffect || entry.appliedDim > 0f) {
          restore(view, entry.oemEffect)
        }
        entries.remove(view)
      } catch (failure: Throwable) {
        if (firstFailure == null) firstFailure = failure
      }
    }
    firstFailure?.let { throw it }
  }

  companion object {
    private const val DIM_EPSILON = 1e-4f

    private fun normalizeDim(amount: Float): Float {
      val clamped = amount.coerceIn(0f, 1f)
      return if (clamped <= DIM_EPSILON) 0f else clamped
    }
  }
}

/**
 * Pure-Kotlin state combiner for SystemUI: prefers monotonic broadcasts from `system_server`
 * while allowing immediate local fallback on preference/configuration changes before IPC arrives.
 */
internal class SystemUiDimStateTracker {
  var lastBroadcastSeq: Long = 0L
    private set
  private var authoritative: SystemUiWallpaperDimState? = null

  fun onBroadcast(state: SystemUiWallpaperDimState): Boolean {
    if (state.seq <= lastBroadcastSeq) return false
    lastBroadcastSeq = state.seq
    authoritative = state
    return true
  }

  fun invalidateForLocalChange() {
    authoritative = null
  }

  fun authoritativeOrNull(): SystemUiWallpaperDimState? = authoritative

  fun current(fallback: () -> SystemUiWallpaperDimState): SystemUiWallpaperDimState =
    authoritative ?: fallback()
}

/**
 * Applies post-`RenderEffect` dimming across all HyperOS SystemUI depth & wallpaper layers:
 * - Static depth cutout (`deducted_image_view`)
 * - Video depth layers (`VideoDepthSurfaceHolder.{foregroundTextureView, backgroundTextureView}`)
 * - Rear-screen / subscreen tiny panel (`BaseTinyTemplateView.{mWallpaperLayer, mDepthViewLayer}`)
 *
 * Composing a diagonal RGB scale [RenderEffect] *after* OEM effects (such as `RE_MiWallpaperAnim_yahei`)
 * keeps subjects pixel-locked with `WallpaperDimOverlayHost`'s `ColorLayer` across both Lockscreen
 * and Fullscreen AOD with zero animation freeze under `STATE_DOZE_SUSPEND`.
 */
internal class KeyguardDepthDimming(
  private val context: Context,
  private val preferences: SharedPreferences,
  private val guard: SystemUiHookGuard,
  private val tinyTemplateExtractor: ((View) -> Pair<View?, View?>?)? = null,
) {
  private val main = Handler(Looper.getMainLooper())
  private val subjectId = context.resources.getIdentifier("deducted_image_view", "id", context.packageName)
  private val foregroundLayerId = context.resources.getIdentifier("keyguard_foreground_layer", "id", context.packageName)
  private val backgroundLayerId = context.resources.getIdentifier("keyguard_background_layer", "id", context.packageName)
  private val windowsClass = Class.forName("android.view.WindowManagerGlobal")
  private val windows = windowsClass.getMethod("getInstance").invoke(null)
  private val getWindowViews = windowsClass.getMethod("getWindowViews")
  private val wallpaper = context.getSystemService(WallpaperManager::class.java)
  private val getDimAmount = WallpaperManager::class.java.getMethod("getWallpaperDimAmount")
  private val activityManager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)
  private val getConfiguration = Class.forName("android.app.IActivityManager").getMethod("getConfiguration")
  private val displayManager = context.getSystemService(DisplayManager::class.java)
  private val powerManager = context.getSystemService(PowerManager::class.java)

  private val stateLock = Any()
  private val effectState = DepthEffectState<View, RenderEffect>()
  private val stateTracker = SystemUiDimStateTracker()
  private val dozingDisplays = HashSet<Int>()
  private var currentState = SystemUiWallpaperDimState(enabled = false, lockAmount = 0f, aodAmount = 0f, seq = 0L)
  private var lastNightMode: Boolean? = null
  private var cachedFilterDim = -1f
  private var cachedFilter: ColorMatrixColorFilter? = null

  @Volatile private var trackedSnapshot: Array<WeakReference<View>> = EMPTY_REFS
  @Volatile private var closed = false
  // Bootstrap primitive array avoids ever storing module-classloader types in ThreadLocal.
  private val applyingRenderEffect = ThreadLocal<BooleanArray>()

  private val registrations = MonitorRegistrations()
  private val refresh = Runnable { guard.run(Unit) { refreshAll() } }
  private val initialize = Runnable {
    guard.run(Unit) {
      if (closed) return@run
      seedDisplays()
      @Suppress("UNCHECKED_CAST")
      for (root in getWindowViews.invoke(windows) as List<View>) {
        captureHierarchy(root)
      }
      refreshAll()
      requestSyncFromSystemServer()
    }
  }
  private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
    if (WallpaperDimmingPreferences.affectsLockOrAodDimming(key)) {
      invalidateLocalAndRequestSync()
    }
  }
  private val dimReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (intent.hasExtra(EXTRA_WALLPAPER_DIM_SEQ)) {
        val incoming = SystemUiWallpaperDimState(
          enabled = intent.getBooleanExtra(EXTRA_WALLPAPER_DIM_ENABLED, false),
          lockAmount = intent.getFloatExtra(EXTRA_WALLPAPER_DIM_LOCK, 0f).coerceIn(0f, 1f),
          aodAmount = intent.getFloatExtra(EXTRA_WALLPAPER_DIM_AOD, 0f).coerceIn(0f, 1f),
          seq = intent.getLongExtra(EXTRA_WALLPAPER_DIM_SEQ, 0L),
        )
        val accepted = synchronized(stateLock) { stateTracker.onBroadcast(incoming) }
        if (accepted) requestRefresh()
      } else {
        invalidateLocalAndRequestSync()
      }
    }
  }
  private val configurationChanges = object : ComponentCallbacks {
    override fun onConfigurationChanged(newConfig: Configuration) = onConfigurationMaybeChanged()
    @Deprecated("Deprecated in Java")
    override fun onLowMemory() = Unit
  }

  /** Lock-free, zero-allocation fast path used by `View.setRenderEffect` before `lifecycle.enter()`. */
  fun isTrackedFast(view: View): Boolean {
    val refs = trackedSnapshot
    for (i in refs.indices) {
      if (refs[i].get() === view) return true
    }
    return false
  }

  /** Bootstrap-safe reentrancy check used by `View.setRenderEffect` when KeiHome updates a view itself. */
  fun isApplyingRenderEffect(): Boolean = applyingRenderEffect.get()?.get(0) == true

  /** Synchronously composes KeiHome's post-dimming effect after `oemEffect` on tracked views. */
  fun interceptSetRenderEffect(view: View, oemEffect: RenderEffect?): RenderEffect? {
    if (closed) return oemEffect
    val displayId = resolveViewDisplayId(view)
    return synchronized(stateLock) {
      if (closed || !effectState.contains(view)) return@synchronized oemEffect
      val target = resolveTargetDimAmount(currentState, displayId in dozingDisplays)
      effectState.onOemEffectSet(view, oemEffect, target, ::composeEffectLocked)
    }
  }

  fun start() {
    context.registerReceiver(
      dimReceiver,
      IntentFilter(WALLPAPER_DIM_CHANGED),
      WALLPAPER_DIM_PERMISSION,
      main,
      Context.RECEIVER_NOT_EXPORTED,
    )
    registrations.own { context.unregisterReceiver(dimReceiver) }
    // HyperOS SystemUI's Application forwards onConfigurationChanged without calling super,
    // so ComponentCallbacks never fire on automatic dark-mode switches.
    val configReceiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) = onConfigurationMaybeChanged()
    }
    context.registerReceiver(
      configReceiver,
      IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED),
      null,
      main,
      Context.RECEIVER_NOT_EXPORTED,
    )
    registrations.own { context.unregisterReceiver(configReceiver) }
    context.registerComponentCallbacks(configurationChanges)
    registrations.own { context.unregisterComponentCallbacks(configurationChanges) }
    displayManager?.let { dm ->
      val updateDisplayDoze: (Int) -> Unit = { displayId ->
        if (!closed) {
          val state = dm.getDisplay(displayId)?.state
          if (state != null) {
            val dozing = isDisplayDozing(displayId, state, powerManager?.isInteractive != false)
            val changed = synchronized(stateLock) {
              if (dozing) dozingDisplays.add(displayId) else dozingDisplays.remove(displayId)
            }
            if (changed) applyAllTracked()
          }
        }
      }
      val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = updateDisplayDoze(displayId)
        override fun onDisplayChanged(displayId: Int) = updateDisplayDoze(displayId)

        override fun onDisplayRemoved(displayId: Int) {
          synchronized(stateLock) { dozingDisplays.remove(displayId) }
        }
      }
      dm.registerDisplayListener(displayListener, main)
      registrations.own { dm.unregisterDisplayListener(displayListener) }

      val screenInteractiveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = updateDisplayDoze(Display.DEFAULT_DISPLAY)
      }
      val screenFilter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
        addAction(Intent.ACTION_SCREEN_ON)
      }
      context.registerReceiver(screenInteractiveReceiver, screenFilter, null, main, Context.RECEIVER_NOT_EXPORTED)
      registrations.own { context.unregisterReceiver(screenInteractiveReceiver) }
    }
    preferences.registerOnSharedPreferenceChangeListener(listener)
    registrations.own { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    main.post(initialize)
  }

  fun bindKeyguardRoot(root: View, initialSubjectEffect: RenderEffect? = null) {
    if (Looper.myLooper() != main.looper) {
      main.post { bindKeyguardRoot(root, initialSubjectEffect) }
      return
    }
    if (closed) return
    captureHierarchy(root, initialSubjectEffect)
    requestRefresh()
  }

  fun registerView(view: View, initialOemEffect: RenderEffect? = null) {
    if (Looper.myLooper() != main.looper) {
      main.post { registerView(view, initialOemEffect) }
      return
    }
    if (closed) return
    registerViewOnMain(view, initialOemEffect)
  }

  fun registerViews(vararg views: View?) {
    if (Looper.myLooper() != main.looper) {
      val list = views.filterNotNull()
      if (list.isNotEmpty()) main.post { list.forEach { registerViewOnMain(it) } }
      return
    }
    if (closed) return
    for (view in views) {
      if (view != null) registerViewOnMain(view)
    }
  }

  fun unregisterViews(vararg views: View?) {
    if (Looper.myLooper() != main.looper) {
      val list = views.filterNotNull()
      if (list.isNotEmpty()) main.post { list.forEach(::unregisterViewOnMain) }
      return
    }
    for (view in views) {
      if (view != null) unregisterViewOnMain(view)
    }
  }

  private fun registerViewOnMain(view: View, initialOemEffect: RenderEffect? = null) {
    if (closed) return
    clearLegacyLightingFilter(view)
    val displayId = resolveViewDisplayId(view)
    var effectToApply: RenderEffect? = null
    var shouldApply = false
    synchronized(stateLock) {
      val added = effectState.register(view, initialOemEffect)
      if (added) rebuildTrackedSnapshotLocked()
      val target = resolveTargetDimAmount(currentState, displayId in dozingDisplays)
      effectState.syncView(view, target, ::composeEffectLocked) { effect ->
        effectToApply = effect
        shouldApply = true
      }
    }
    if (shouldApply) applyEffectDirectly(view, effectToApply)
  }

  private fun unregisterViewOnMain(view: View) {
    var restoreEffect: RenderEffect? = null
    var shouldRestore = false
    synchronized(stateLock) {
      val removed = effectState.unregister(view) { oem ->
        restoreEffect = oem
        shouldRestore = true
      }
      if (removed) rebuildTrackedSnapshotLocked()
    }
    if (shouldRestore) applyEffectDirectly(view, restoreEffect)
  }

  private fun captureHierarchy(root: View, initialSubjectEffect: RenderEffect? = null) {
    if (subjectId != 0) {
      (root.findViewById<View>(subjectId) as? ImageView)?.let { registerViewOnMain(it, initialSubjectEffect) }
    }
    if (foregroundLayerId != 0) {
      root.findViewById<View>(foregroundLayerId)?.let(::registerTextureViewsIn)
    }
    if (backgroundLayerId != 0) {
      root.findViewById<View>(backgroundLayerId)?.let(::registerTextureViewsIn)
    }
    if (tinyTemplateExtractor != null) {
      scanTinyTemplates(root)
    }
  }

  private fun registerTextureViewsIn(container: View) {
    if (container is TextureView) {
      registerViewOnMain(container)
      return
    }
    if (container is ViewGroup) {
      for (i in 0 until container.childCount) {
        registerTextureViewsIn(container.getChildAt(i))
      }
    }
  }

  private fun scanTinyTemplates(node: View) {
    val extractor = tinyTemplateExtractor ?: return
    val extracted = extractor(node)
    if (extracted != null) {
      extracted.first?.let(::registerViewOnMain)
      extracted.second?.let(::registerViewOnMain)
      return
    }
    if (node is ViewGroup) {
      for (i in 0 until node.childCount) {
        scanTinyTemplates(node.getChildAt(i))
      }
    }
  }

  private fun seedDisplays() {
    val dm = displayManager ?: return
    val interactive = powerManager?.isInteractive != false
    synchronized(stateLock) {
      dozingDisplays.clear()
      for (display in dm.displays) {
        if (isDisplayDozing(display.displayId, display.state, interactive)) {
          dozingDisplays.add(display.displayId)
        }
      }
    }
  }

  private fun onConfigurationMaybeChanged() {
    if (closed) return
    guard.run(Unit) {
      val night = isNightMode()
      val changed = synchronized(stateLock) {
        val prev = lastNightMode
        lastNightMode = night
        prev != null && prev != night
      }
      if (changed) invalidateLocalAndRequestSync()
    }
  }

  private fun invalidateLocalAndRequestSync() {
    synchronized(stateLock) { stateTracker.invalidateForLocalChange() }
    requestRefresh()
    requestSyncFromSystemServer()
  }

  private fun requestSyncFromSystemServer() {
    try {
      context.sendBroadcast(
        Intent(WALLPAPER_DIM_SYNC_REQUEST).setPackage("android"),
        WALLPAPER_DIM_PERMISSION,
      )
    } catch (_: Throwable) {
    }
  }

  private fun requestRefresh() {
    if (closed) return
    main.removeCallbacks(refresh)
    main.post(refresh)
  }

  private fun refreshAll() {
    if (closed) return
    val existing = synchronized(stateLock) { stateTracker.authoritativeOrNull() }
    val resolved = existing ?: computeLocalFallbackState()
    val next = synchronized(stateLock) {
      (stateTracker.authoritativeOrNull() ?: resolved).also { currentState = it }
    }
    applyAllTracked(next)
  }

  private fun computeLocalFallbackState(): SystemUiWallpaperDimState {
    val night = isNightMode()
    synchronized(stateLock) { lastNightMode = night }
    val active = WallpaperDimmingPreferences.enabled(preferences) && night
    if (!active) return SystemUiWallpaperDimState(false, 0f, 0f, 0L)
    val baseline = (getDimAmount.invoke(wallpaper) as Float).coerceIn(0f, 1f)
    val strengths = WallpaperDimmingPreferences.strengths(preferences)
    return SystemUiWallpaperDimState(
      enabled = true,
      lockAmount = strengths.effectiveAmount(WallpaperDimScene.LOCK, baseline),
      aodAmount = strengths.effectiveAmount(WallpaperDimScene.AOD, baseline),
      seq = 0L,
    )
  }

  private fun isNightMode(): Boolean {
    // The lock-screen host's resources can still carry the previous mode during a transition.
    val global = getConfiguration.invoke(activityManager) as Configuration
    return global.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
  }

  private fun applyAllTracked(state: SystemUiWallpaperDimState? = null) {
    if (closed) return
    val pending = ArrayList<Pair<View, RenderEffect?>>()
    synchronized(stateLock) {
      val activeState = state ?: currentState
      val views = effectState.keysSnapshot()
      var pruned = false
      for (view in views) {
        val displayId = resolveViewDisplayId(view)
        val target = resolveTargetDimAmount(activeState, displayId in dozingDisplays)
        effectState.syncView(view, target, ::composeEffectLocked) { effect ->
          pending += view to effect
        }
      }
      if (trackedSnapshot.size != views.size) pruned = true
      if (pruned) rebuildTrackedSnapshotLocked()
    }
    for ((view, effect) in pending) {
      applyEffectDirectly(view, effect)
    }
  }

  private fun composeEffectLocked(oemEffect: RenderEffect?, dimAmount: Float): RenderEffect {
    val filter = if (abs(cachedFilterDim - dimAmount) <= 1e-4f && cachedFilter != null) {
      cachedFilter!!
    } else {
      ColorMatrixColorFilter(ColorMatrix(buildDimColorMatrix(dimAmount))).also {
        cachedFilterDim = dimAmount
        cachedFilter = it
      }
    }
    return if (oemEffect != null) {
      RenderEffect.createColorFilterEffect(filter, oemEffect)
    } else {
      RenderEffect.createColorFilterEffect(filter)
    }
  }

  private fun applyEffectDirectly(view: View, effect: RenderEffect?) {
    val flag = applyingRenderEffect.get() ?: BooleanArray(1).also(applyingRenderEffect::set)
    val previous = flag[0]
    flag[0] = true
    try {
      view.setRenderEffect(effect)
    } finally {
      flag[0] = previous
    }
  }

  private fun clearLegacyLightingFilter(view: View) {
    val image = view as? ImageView ?: return
    val filter = image.colorFilter as? LightingColorFilter ?: return
    if (isLegacyKeiHomeLightingColor(filter.colorMultiply, filter.colorAdd)) {
      image.colorFilter = null
    }
  }

  private fun resolveViewDisplayId(view: View): Int =
    view.display?.displayId
      ?: runCatching { view.context.display.displayId }.getOrNull()
      ?: Display.DEFAULT_DISPLAY

  private fun rebuildTrackedSnapshotLocked() {
    val keys = effectState.keysSnapshot()
    trackedSnapshot = if (keys.isEmpty()) EMPTY_REFS else Array(keys.size) { WeakReference(keys[it]) }
  }

  fun closeBefore(deadline: Long): Boolean {
    if (Looper.myLooper() == main.looper) return close()
    val release = FutureTask(::close)
    if (!main.postAtFrontOfQueue(release)) return false
    return try {
      release.get((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
    } catch (_: TimeoutException) {
      release.cancel(false)
      main.removeCallbacks(release)
      false
    }
  }

  fun close(): Boolean {
    closed = true
    main.removeCallbacksAndMessages(null)
    val snapshot = synchronized(stateLock) {
      trackedSnapshot = EMPTY_REFS
      dozingDisplays.clear()
      cachedFilter = null
      cachedFilterDim = -1f
      effectState.keysSnapshot()
    }
    var restoreFailure: Throwable? = null
    for (view in snapshot) {
      var restoreEffect: RenderEffect? = null
      var shouldRestore = false
      synchronized(stateLock) {
        effectState.syncView(view, 0f, ::composeEffectLocked) { oem ->
          restoreEffect = oem
          shouldRestore = true
        }
      }
      try {
        if (shouldRestore) applyEffectDirectly(view, restoreEffect)
        synchronized(stateLock) { effectState.unregister(view) {} }
      } catch (failure: Throwable) {
        if (restoreFailure == null) restoreFailure = failure
      }
    }
    applyingRenderEffect.remove()
    val released = registrations.release { failure -> throw failure }
    restoreFailure?.let { throw it }
    return released && synchronized(stateLock) { effectState.size == 0 }
  }

  private companion object {
    val EMPTY_REFS = emptyArray<WeakReference<View>>()
  }
}
