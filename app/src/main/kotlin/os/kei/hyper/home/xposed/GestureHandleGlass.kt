package os.kei.hyper.home.xposed

import android.content.Context
import android.database.ContentObserver
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.IdentityHashMap
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * Owns the soft-light glass rendering lifecycle for SystemUI's primary-display `NavigationHandle`.
 *
 * On supported HyperOS 4 hardware with soft-light material enabled, geometry and 42-float Bionics
 * shader parameters synchronize in `ViewTreeObserver.OnPreDrawListener` (never calling `layout()`
 * inside `onDraw()`). When native Bionics glass is unavailable (e.g., emulator or classic material),
 * falls back cleanly to a rounded `BackgroundBlurDrawable` + soft translucent finish. When cross-
 * window blur is off or high-contrast text is enabled, yields cleanly to SystemUI's stock handle.
 */
internal class GestureHandleGlass(
  private val context: Context,
  handleClass: Class<*>,
  private val onStateChanged: () -> Unit,
  logMirror: ((priority: Int, tag: String, message: String) -> Unit)? = null,
) {
  @Volatile private var logMirror: ((Int, String, String) -> Unit)? = logMirror
  private var capabilitiesReported = false
  private var nativeAttachReported = false
  private var nativeAttachFailureReported = false
  private var lastReportedModeKey: String? = null
  private val main = Handler(Looper.getMainLooper())
  private val windowManager = context.getSystemService(WindowManager::class.java)
  private val isEmulator = Build.HARDWARE == "ranchu"

  private val computePillGeometry: Method? = runCatching {
    handleClass.getDeclaredMethod("computePillGeometry", Boolean::class.javaPrimitiveType)
      .apply { isAccessible = true }
  }.getOrNull()
  private val getPillRect: Method = handleClass.getMethod("getPillRect")
  private val getPillRadius: Method = handleClass.getMethod("getPillRadius")
  private val getDarkIntensity: Method? = runCatching {
    handleClass.getMethod("getDarkIntensity")
  }.getOrNull()
  private val darkIntensityField: Field? = runCatching {
    handleClass.getDeclaredField("mDarkIntensity")
      .takeIf { it.type == Float::class.javaPrimitiveType }
      ?.apply { isAccessible = true }
  }.getOrNull()

  private val vendorApi: HyperOsGlassSurface.Api? =
    if (isEmulator) null else handleClass.classLoader?.let { HyperOsGlassSurface.Api.resolve(context, it) }
  private val fallbackBlurApi: FallbackBlurApi? = runCatching { FallbackBlurApi() }.getOrNull()

  private val bindings = IdentityHashMap<View, HostBinding>()
  private val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
  private val fallbackRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

  @Volatile private var enabled = false
  @Volatile private var hidden = false
  @Volatile private var closed = false
  @Volatile private var crossWindowBlurEnabled = windowManager?.isCrossWindowBlurEnabled == true
  @Volatile private var softMaterialStyleEnabled = false
  @Volatile private var highTextContrastEnabled = false
  private var watching = false
  private var blurListenerRegistered = false
  private var observerRegistered = false

  private val blurListener = Consumer<Boolean> { available ->
    if (closed) return@Consumer
    if (crossWindowBlurEnabled != available) {
      crossWindowBlurEnabled = available
      onStateChanged()
    }
  }

  private val settingsObserver = object : ContentObserver(main) {
    override fun onChange(selfChange: Boolean) {
      if (!closed && refreshSystemSettings()) {
        onStateChanged()
      }
    }
  }

  val isEnabled: Boolean get() = enabled && !closed

  fun setHidden(suppressed: Boolean) {
    if (closed || hidden == suppressed) return
    hidden = suppressed
    if (suppressed) {
      bindings.values.forEach { it.hide() }
    }
    onStateChanged()
  }

  fun setEnabled(active: Boolean) {
    if (closed) return
    val next = active
    if (enabled == next) return
    enabled = next
    if (next) {
      startWatching()
      refreshSystemSettings()
      reportCapabilitiesOnce()
    } else {
      stopWatching()
      releaseAll()
      lastReportedModeKey = null
    }
    onStateChanged()
  }

  /**
   * Ensure [view] has an active pre-draw binding so its native HyperOS glass surface can attach
   * and sync before its next `onDraw` pass.
   */
  fun bind(view: View) {
    if (!isEnabled || !view.isAttachedToWindow) return
    val mode = currentMode(hardwareAccelerated = view.isHardwareAccelerated)
    reportActiveModeIfChanged(mode)
    if (mode == GestureGlassRenderMode.STOCK) {
      release(view)
      return
    }
    val binding = bindings.getOrPut(view) { HostBinding(view).also { it.register() } }
    if (hidden) {
      binding.hide()
    } else if (mode == GestureGlassRenderMode.HYPEROS_GLASS) {
      binding.syncNative()
    }
  }

  /**
   * Called from `NavigationHandle.onDraw`. Never triggers `View.layout()` or outline invalidation;
   * native HyperOS glass layout/parameters are synchronized exclusively in `OnPreDrawListener`.
   */
  fun draw(view: View, canvas: Canvas, nativeColor: Int): Boolean {
    if (!isEnabled || hidden) return false
    if (isTransientSoftwareCapture(
        canvasHardwareAccelerated = canvas.isHardwareAccelerated,
        viewHardwareAccelerated = view.isHardwareAccelerated,
      )
    ) {
      val geometry = bindings[view]?.geometry
      if (geometry != null && readGeometry(view, nativeColor, geometry)) {
        drawFallbackSoftLightFinish(
          canvas,
          geometry.rect,
          geometry.radius,
          geometry.darkIntensity,
          view.resources.displayMetrics.density,
        )
        return true
      }
      return false
    }
    val mode = currentMode(hardwareAccelerated = canvas.isHardwareAccelerated)
    reportActiveModeIfChanged(mode)
    if (mode == GestureGlassRenderMode.STOCK) {
      release(view)
      return false
    }

    if (mode == GestureGlassRenderMode.HYPEROS_GLASS) {
      val binding = bindings.getOrPut(view) { HostBinding(view).also { it.register() } }
      binding.releaseFallback()
      if (binding.nativeActive) {
        return true
      }
      // First frame before OnPreDraw ran: schedule next animation frame so OnPreDraw attaches
      // cleanly outside onDraw().
      if (!binding.attachRequested && view.isAttachedToWindow) {
        binding.attachRequested = true
        view.postInvalidateOnAnimation()
      }
      return false
    }

    // FALLBACK_BLUR (emulator or non-bionics material style with window blur enabled).
    val binding = bindings.getOrPut(view) { HostBinding(view).also { it.register() } }
    binding.releaseNative()
    val geometry = binding.geometry
    if (!readGeometry(view, nativeColor, geometry)) return false
    val drawable = binding.ensureFallbackBlur() ?: return false
    drawable.setVisible(true, false)
    val l = geometry.rect.left.roundToInt()
    val t = geometry.rect.top.roundToInt()
    val r = geometry.rect.right.roundToInt()
    val b = geometry.rect.bottom.roundToInt()
    if (r <= l || b <= t) return false
    drawable.setBounds(l, t, r, b)
    fallbackBlurApi?.setCornerRadius(drawable, geometry.radius)
    drawable.draw(canvas)
    drawFallbackSoftLightFinish(canvas, geometry.rect, geometry.radius, geometry.darkIntensity, view.resources.displayMetrics.density)
    return true
  }

  fun close(): Boolean {
    closed = true
    logMirror = null
    enabled = false
    hidden = false
    lastReportedModeKey = null
    main.removeCallbacksAndMessages(null)
    val unwatched = stopWatching()
    releaseAll()
    return unwatched
  }

  private fun mirrorLog(priority: Int, message: String) {
    if (!closed) {
      logMirror?.invoke(priority, TAG, message)
    }
  }

  private fun reportCapabilitiesOnce() {
    if (capabilitiesReported) return
    capabilitiesReported = true
    val msg = "Gesture glass capabilities: vendorApi=${vendorApi != null}, " +
      "nativeSupported=${vendorApi?.isSupported == true}, " +
      "fallbackBlur=${fallbackBlurApi != null}, emulator=$isEmulator, " +
      "crossWindowBlur=$crossWindowBlurEnabled, softMaterial=$softMaterialStyleEnabled, " +
      "highTextContrast=$highTextContrastEnabled"
    Log.i(TAG, msg)
    mirrorLog(Log.INFO, msg)
  }

  private fun reportActiveModeIfChanged(mode: GestureGlassRenderMode) {
    if (!isEnabled || hidden) return
    val key = "${mode.name}:$crossWindowBlurEnabled:$softMaterialStyleEnabled:$highTextContrastEnabled"
    if (lastReportedModeKey == key) return
    lastReportedModeKey = key
    val msg = "Gesture glass render mode -> ${mode.name} " +
      "(crossWindowBlur=$crossWindowBlurEnabled, softMaterial=$softMaterialStyleEnabled, " +
      "highTextContrast=$highTextContrastEnabled, nativeSupported=${vendorApi?.isSupported == true})"
    Log.i(TAG, msg)
    mirrorLog(Log.INFO, msg)
  }

  private fun currentMode(hardwareAccelerated: Boolean): GestureGlassRenderMode =
    resolveGestureGlassMode(
      glassEnabled = isEnabled,
      hardwareAccelerated = hardwareAccelerated,
      crossWindowBlurEnabled = crossWindowBlurEnabled,
      highTextContrastEnabled = highTextContrastEnabled,
      softMaterialStyleEnabled = softMaterialStyleEnabled,
      nativeGlassSupported = vendorApi?.isSupported == true,
      isEmulator = isEmulator,
    )

  private fun startWatching() {
    if (watching) return
    watching = true
    crossWindowBlurEnabled = windowManager?.isCrossWindowBlurEnabled == true
    if (!blurListenerRegistered && windowManager != null) {
      if (runCatching {
        windowManager.addCrossWindowBlurEnabledListener(context.mainExecutor, blurListener)
      }.isSuccess) {
        blurListenerRegistered = true
      }
    }
    if (!observerRegistered) {
      val materialOk = runCatching {
        context.contentResolver.registerContentObserver(
          Settings.Secure.getUriFor(SETTING_MATERIAL_STYLE),
          false,
          settingsObserver,
        )
      }.isSuccess
      val contrastOk = runCatching {
        context.contentResolver.registerContentObserver(
          Settings.Secure.getUriFor(SETTING_HIGH_TEXT_CONTRAST),
          false,
          settingsObserver,
        )
      }.isSuccess
      if (materialOk || contrastOk) observerRegistered = true
    }
  }

  private fun stopWatching(): Boolean {
    watching = false
    var clean = true
    if (blurListenerRegistered) {
      if (runCatching { windowManager?.removeCrossWindowBlurEnabledListener(blurListener) }.isSuccess) {
        blurListenerRegistered = false
      } else {
        clean = false
      }
    }
    if (observerRegistered) {
      if (runCatching { context.contentResolver.unregisterContentObserver(settingsObserver) }.isSuccess) {
        observerRegistered = false
      } else {
        clean = false
      }
    }
    return clean
  }

  private fun refreshSystemSettings(): Boolean {
    val resolver = context.contentResolver
    val nextSoftMaterial = runCatching {
      Settings.Secure.getInt(resolver, SETTING_MATERIAL_STYLE, -1) == 1
    }.getOrDefault(false)
    val nextHighContrast = runCatching {
      Settings.Secure.getInt(resolver, SETTING_HIGH_TEXT_CONTRAST, 0) != 0
    }.getOrDefault(false)
    val nextCrossWindowBlur = windowManager?.isCrossWindowBlurEnabled == true
    val changed = softMaterialStyleEnabled != nextSoftMaterial ||
      highTextContrastEnabled != nextHighContrast ||
      crossWindowBlurEnabled != nextCrossWindowBlur
    softMaterialStyleEnabled = nextSoftMaterial
    highTextContrastEnabled = nextHighContrast
    crossWindowBlurEnabled = nextCrossWindowBlur
    return changed
  }

  private fun readGeometry(view: View, fallbackColor: Int?, geometry: PillGeometry): Boolean {
    val _ = runCatching { computePillGeometry?.invoke(view, true) }
    val rect = runCatching { getPillRect.invoke(view) as? RectF }.getOrNull() ?: return false
    if (rect.isEmpty) return false
    geometry.rect = rect
    geometry.radius = runCatching { getPillRadius.invoke(view) as? Float }.getOrNull()
      ?.takeIf { it.isFinite() && it > 0f }
      ?: (rect.height() * 0.5f)
    geometry.darkIntensity = readDarkIntensity(view, fallbackColor)
    return true
  }

  private fun readDarkIntensity(view: View, fallbackColor: Int?): Float {
    val fromMethod = runCatching { getDarkIntensity?.invoke(view) as? Float }.getOrNull()
      ?.takeIf { it.isFinite() }
    if (fromMethod != null) return fromMethod.coerceIn(0f, 1f)
    val fromField = runCatching { darkIntensityField?.getFloat(view) }.getOrNull()
      ?.takeIf { it.isFinite() }
    if (fromField != null) return fromField.coerceIn(0f, 1f)
    return if (fallbackColor != null) (1f - Color.red(fallbackColor) / 255f).coerceIn(0f, 1f) else 0f
  }

  private fun drawFallbackSoftLightFinish(
    canvas: Canvas,
    rect: RectF,
    radius: Float,
    darkIntensity: Float,
    density: Float,
  ) {
    val lightBg = darkIntensity.coerceIn(0f, 1f)
    // Light translucent frost + soft luminous white rim (no muddy dark opposing bevels).
    val fillAlpha = (lerp(0.20f, 0.16f, lightBg) * 255f).roundToInt().coerceIn(0, 255)
    val fillLuma = lerp(242f, 224f, lightBg).roundToInt().coerceIn(0, 255)
    fallbackFillPaint.color = Color.argb(fillAlpha, fillLuma, fillLuma, (fillLuma + 4).coerceAtMost(255))
    canvas.drawRoundRect(rect, radius, radius, fallbackFillPaint)

    val strokePx = (1.0f * density).coerceAtLeast(1f)
    val halfStroke = strokePx * 0.5f
    val rimAlpha = (lerp(0.55f, 0.72f, lightBg) * 255f).roundToInt().coerceIn(0, 255)
    fallbackRimPaint.strokeWidth = strokePx
    fallbackRimPaint.color = Color.argb(rimAlpha, 255, 255, 255)
    canvas.drawRoundRect(
      rect.left + halfStroke,
      rect.top + halfStroke,
      rect.right - halfStroke,
      rect.bottom - halfStroke,
      (radius - halfStroke).coerceAtLeast(0.5f),
      (radius - halfStroke).coerceAtLeast(0.5f),
      fallbackRimPaint,
    )
  }

  private fun release(view: View) {
    bindings.remove(view)?.dispose()
  }

  private fun releaseAll() {
    bindings.keys.toList().forEach(::release)
  }

  private class PillGeometry {
    lateinit var rect: RectF
    var radius = 0f
    var darkIntensity = 0f
  }

  private inner class HostBinding(private val host: View) :
    ViewTreeObserver.OnPreDrawListener,
    View.OnAttachStateChangeListener {

    val geometry = PillGeometry()
    private var surface: HyperOsGlassSurface? = null
    private var fallbackBlur: Drawable? = null
    private var triedFallback = false
    private var registered = false
    private var observedTree: ViewTreeObserver? = null
    var attachRequested = false

    val nativeActive: Boolean get() = surface != null

    fun register() {
      if (registered) return
      registered = true
      host.addOnAttachStateChangeListener(this)
      attachPreDrawObserver()
    }

    private fun attachPreDrawObserver() {
      val vto = host.viewTreeObserver
      if (vto.isAlive && observedTree !== vto) {
        observedTree?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        vto.addOnPreDrawListener(this)
        observedTree = vto
      }
    }

    override fun onPreDraw(): Boolean {
      if (closed || !isEnabled) {
        release(host)
        return true
      }
      if (hidden) {
        hide()
        return true
      }
      val mode = currentMode(hardwareAccelerated = host.isHardwareAccelerated)
      reportActiveModeIfChanged(mode)
      when (mode) {
        GestureGlassRenderMode.HYPEROS_GLASS -> {
          releaseFallback()
          syncNative()
        }
        GestureGlassRenderMode.FALLBACK_BLUR -> {
          releaseNative()
        }
        GestureGlassRenderMode.STOCK -> {
          release(host)
        }
      }
      return true
    }

    fun hide() {
      surface?.sync(host, EMPTY_RECT, 0f, 0f)
      releaseFallback()
    }

    fun syncNative() {
      attachRequested = false
      if (!host.isAttachedToWindow) return
      val valid = readGeometry(host, fallbackColor = null, geometry = geometry)
      val current = surface ?: run {
        val created = vendorApi?.create(host.context) ?: return
        if (created.attach(host)) {
          surface = created
          if (!nativeAttachReported) {
            nativeAttachReported = true
            val msg = "Attached HyperOS soft-light glass overlay on NavigationHandle (${host.width}x${host.height})"
            Log.i(TAG, msg)
            mirrorLog(Log.INFO, msg)
          }
          created
        } else {
          if (!nativeAttachFailureReported) {
            nativeAttachFailureReported = true
            mirrorLog(Log.WARN, "Failed to attach HyperOS soft-light glass overlay on NavigationHandle")
          }
          return
        }
      }
      if (!valid) {
        current.sync(host, EMPTY_RECT, 0f, 0f)
      } else {
        current.sync(host, geometry.rect, geometry.radius, geometry.darkIntensity)
      }
    }

    fun ensureFallbackBlur(): Drawable? {
      if (fallbackBlur == null && !triedFallback) {
        triedFallback = true
        fallbackBlur = runCatching { fallbackBlurApi?.create(host) }.getOrNull()
      }
      return fallbackBlur
    }

    fun releaseNative() {
      surface?.detach(host)
      surface = null
      attachRequested = false
    }

    fun releaseFallback() {
      fallbackBlur?.setVisible(false, false)
    }

    override fun onViewAttachedToWindow(v: View) {
      attachPreDrawObserver()
      if (hidden) {
        hide()
      } else if (isEnabled && currentMode(v.isHardwareAccelerated) == GestureGlassRenderMode.HYPEROS_GLASS) {
        syncNative()
      }
    }

    override fun onViewDetachedFromWindow(v: View) {
      release(host)
    }

    fun dispose() {
      if (registered) {
        host.removeOnAttachStateChangeListener(this)
        observedTree?.takeIf { it.isAlive }?.removeOnPreDrawListener(this)
        val currentVto = host.viewTreeObserver
        if (currentVto.isAlive && currentVto !== observedTree) {
          currentVto.removeOnPreDrawListener(this)
        }
        observedTree = null
        registered = false
      }
      releaseNative()
      fallbackBlur?.setVisible(false, false)
      fallbackBlur = null
      triedFallback = false
    }
  }

  private class FallbackBlurApi {
    private val getViewRootImpl = View::class.java.getDeclaredMethod("getViewRootImpl")
    private val createDrawable = getViewRootImpl.returnType.getDeclaredMethod("createBackgroundBlurDrawable")
    private val setBlurRadius = createDrawable.returnType.getMethod("setBlurRadius", Int::class.javaPrimitiveType)
    private val setCornerRadius = createDrawable.returnType.getMethod("setCornerRadius", Float::class.javaPrimitiveType)

    fun create(view: View): Drawable =
      (createDrawable.invoke(getViewRootImpl.invoke(view)) as Drawable).also { drawable ->
        setBlurRadius.invoke(drawable, (8f * view.resources.displayMetrics.density).roundToInt())
      }

    fun setCornerRadius(drawable: Drawable, radius: Float) {
      setCornerRadius.invoke(drawable, radius)
    }
  }

  private companion object {
    const val TAG = "KeiHomeGestureGlass"
    const val SETTING_MATERIAL_STYLE = "material_style"
    const val SETTING_HIGH_TEXT_CONTRAST = "high_text_contrast_enabled"
    val EMPTY_RECT = RectF()

    fun lerp(start: Float, end: Float, fraction: Float): Float =
      start + (end - start) * fraction
  }
}
