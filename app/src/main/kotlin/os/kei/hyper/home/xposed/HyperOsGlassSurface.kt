package os.kei.hyper.home.xposed

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Outline
import android.graphics.RectF
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewOverlay
import android.widget.FrameLayout
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Native HyperOS 4 Bionics soft-light glass surface for SystemUI's `NavigationHandle`.
 *
 * Mirrors the exact 2-layer architecture used by HyperOS 4's floating SystemUI glass windows
 * (`VolumePanel` / `BrightnessWindowSliderView` / `DynamicIslandWindowView`):
 * 1. `container` (stock `FrameLayout`, sized to `NavigationHandle`): owns `setPassTextureScale`,
 *    `setPassWindowBlurEnabled`, `setMiBackgroundBlurMode(1)`, `setMiBackgroundBlurRadius`, and
 *    `setMiGlassBlurRadius(small, big)`.
 * 2. `glassView` (stock `View`, sized to the animated pill rect): owns `setMiViewBlurMode(1)`,
 *    `setMiViewMaterialType(1)`, `setMiGlassSdfMaxSize`, `setMiGlass(float[42])`, and a clipped
 *    semicircular capsule `Outline` (`outline.setRoundRect(0, 0, w, h, radius)` with `alpha = 1.0f`).
 *
 * Uses only stock framework `FrameLayout` / `View` classes and clears its `ViewOutlineProvider`
 * before detachment so API 102 hot reload leaves zero references to this module's ClassLoader.
 */
internal class HyperOsGlassSurface private constructor(
  context: Context,
  private val api: Api,
) {
  private val container = FrameLayout(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    clipChildren = false
    clipToPadding = false
  }

  private val glassView = View(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    // Let MiGlassFilter's G2 supercircle SDF own the smooth capsule anti-aliasing (outline radius
    // stays >= 1.25px below min(w,h)/2 so HWUI avoids boxCornerSdf's cap-junction ear bug).
    clipToOutline = false
  }

  private val outlineProvider = object : ViewOutlineProvider() {
    @Volatile var radiusPx = 7f
    override fun getOutline(view: View, outline: Outline) {
      val w = view.width
      val h = view.height
      if (w > 0 && h > 0) {
        val r = HyperOsGlassProfile.resolveCapsuleOutlineRadius(w, h, radiusPx)
        outline.setRoundRect(0, 0, w, h, r)
      }
    }
  }

  private val params = FloatArray(HYPEROS_GLASS_PARAM_COUNT)

  private var attached = false
  private var active = false
  private var lastContainerWidth = -1
  private var lastContainerHeight = -1
  private var lastLeft = Int.MIN_VALUE
  private var lastTop = Int.MIN_VALUE
  private var lastRight = Int.MIN_VALUE
  private var lastBottom = Int.MIN_VALUE
  private var lastOutlineRadius = Float.NaN
  private var lastParamRadius = Float.NaN
  private var lastDarkIntensity = Float.NaN
  private var paramsApplied = false

  init {
    glassView.outlineProvider = outlineProvider
    container.addView(glassView)
  }

  fun attach(host: View): Boolean {
    if (attached) return true
    return runCatching {
      val overlayGroup = api.overlayContainer(host)
      overlayGroup.addView(container)
      attached = true
      true
    }.onFailure { failure ->
      detach(host)
      Log.w(TAG, "Failed to attach HyperOS glass surface: ${failure.javaClass.simpleName}")
    }.getOrDefault(false)
  }

  /**
   * Synchronize container bounds, pill geometry, outline, and 42-float Bionics glass parameters
   * before drawing. Must be invoked outside `onDraw` (from `ViewTreeObserver.OnPreDrawListener`).
   */
  fun sync(host: View, rect: RectF, radiusPx: Float, darkIntensity: Float): Boolean {
    if (!attached) return false
    val hostW = host.width
    val hostH = host.height
    val visible = host.isShown && host.alpha > 0.01f && hostW > 0 && hostH > 0 && !rect.isEmpty
    if (!visible) {
      setActive(false)
      return true
    }

    val l = rect.left.roundToInt().coerceIn(0, hostW)
    val t = rect.top.roundToInt().coerceIn(0, hostH)
    val r = rect.right.roundToInt().coerceIn(l, hostW)
    val b = rect.bottom.roundToInt().coerceIn(t, hostH)
    if (r <= l || b <= t) {
      setActive(false)
      return true
    }

    if (hostW != lastContainerWidth || hostH != lastContainerHeight) {
      container.layout(0, 0, hostW, hostH)
      lastContainerWidth = hostW
      lastContainerHeight = hostH
    }

    val boundsChanged = l != lastLeft || t != lastTop || r != lastRight || b != lastBottom
    val sizeChanged = (r - l) != (lastRight - lastLeft) || (b - t) != (lastBottom - lastTop)
    if (boundsChanged) {
      glassView.layout(l, t, r, b)
      lastLeft = l
      lastTop = t
      lastRight = r
      lastBottom = b
    }

    val clampedRadius = HyperOsGlassProfile.resolveCapsuleOutlineRadius(r - l, b - t, radiusPx)
    if (!lastOutlineRadius.isFinite() || abs(clampedRadius - lastOutlineRadius) > 0.05f || sizeChanged) {
      outlineProvider.radiusPx = clampedRadius
      glassView.invalidateOutline()
      lastOutlineRadius = clampedRadius
    }

    if (!active) {
      setActive(true)
    }
    if (sizeChanged || !paramsApplied) {
      api.setSdfMaxSize(glassView, (r - l).toFloat(), (b - t).toFloat())
    }

    val dark = darkIntensity.coerceIn(0f, 1f)
    if (!paramsApplied || abs(clampedRadius - lastParamRadius) > 0.05f ||
      abs(dark - lastDarkIntensity) > 0.004f) {
      HyperOsGlassProfile.fill(params, clampedRadius, dark)
      api.setGlass(glassView, params)
      lastParamRadius = clampedRadius
      lastDarkIntensity = dark
      paramsApplied = true
    }
    return true
  }

  private fun setActive(enabled: Boolean) {
    if (active == enabled) return
    active = enabled
    if (enabled) {
      container.visibility = View.VISIBLE
      glassView.visibility = View.VISIBLE
      val passWindow = api.enableBionics(container, glassView, HyperOsGlassProfile.radii())
      paramsApplied = false
      if (lastRight > lastLeft && lastBottom > lastTop) {
        api.setSdfMaxSize(glassView, (lastRight - lastLeft).toFloat(), (lastBottom - lastTop).toFloat())
      }
      Log.i(
        TAG,
        "Activated HyperOS soft-light glass ${lastRight - lastLeft}x${lastBottom - lastTop} " +
          "in ${lastContainerWidth}x${lastContainerHeight} (passWindowBlur=$passWindow)",
      )
    } else {
      api.clear(container, glassView)
      paramsApplied = false
      glassView.visibility = View.GONE
      container.visibility = View.GONE
    }
  }

  fun detach(host: View) {
    runCatching { api.clear(container, glassView) }
    glassView.outlineProvider = ViewOutlineProvider.BACKGROUND
    active = false
    paramsApplied = false
    lastContainerWidth = -1
    lastContainerHeight = -1
    lastLeft = Int.MIN_VALUE
    lastTop = Int.MIN_VALUE
    lastRight = Int.MIN_VALUE
    lastBottom = Int.MIN_VALUE
    lastOutlineRadius = Float.NaN
    lastParamRadius = Float.NaN
    lastDarkIntensity = Float.NaN
    (container.parent as? ViewGroup)?.removeView(container)
    attached = false
    host.invalidate()
  }

  class Api private constructor(
    private val overlayMethod: Method,
    private val supportedCheck: () -> Boolean,
    private val setBgBlurMode: Method,
    private val setBgBlurRadius: Method?,
    private val setViewBlurMode: Method,
    private val setMaterialType: Method,
    private val setGlassRadii: Method,
    private val setGlassMethod: Method,
    private val setSdfMaxSizeMethod: Method?,
    private val setPassTextureScale: Method?,
    private val setPassWindowBlur: Method?,
  ) {
    fun isSupported(): Boolean = runCatching { supportedCheck() }.getOrDefault(false)

    fun create(context: Context): HyperOsGlassSurface? =
      if (isSupported()) HyperOsGlassSurface(context, this) else null

    fun overlayContainer(host: View): ViewGroup =
      overlayMethod.invoke(host.overlay) as ViewGroup

    fun enableBionics(container: View, element: View, radii: HyperOsGlassRadii): Boolean {
      // 1. Container owns cross-window pass-blur + dual-radius blur buffers.
      //    Set pass texture scale BEFORE enabling pass-window blur so ViewRootImpl.addTextureView()
      //    picks up the higher scale before allocating SurfaceTexture (avoiding SF aspect mismatch
      //    on thin NavigationBar0 windows).
      setPassTextureScale?.let { method ->
        runCatching { method.invoke(container, HyperOsGlassProfile.PASS_TEXTURE_SCALE) }
      }
      val passEnabled = setPassWindowBlur?.let { method ->
        runCatching { method.invoke(container, true) as? Boolean ?: false }.getOrDefault(false)
      } ?: false
      setBgBlurMode.invoke(container, 1)
      setBgBlurRadius?.invoke(container, radii.bgBlurPx)
      setGlassRadii.invoke(container, radii.smallBlurPx, radii.bigBlurPx)

      // 2. Pill element owns Bionics soft-light glass material with circular capsule outline.
      setViewBlurMode.invoke(element, 1)
      setMaterialType.invoke(element, 1)
      return passEnabled
    }

    fun setSdfMaxSize(view: View, width: Float, height: Float) {
      if (width > 0f && height > 0f) {
        setSdfMaxSizeMethod?.invoke(view, width, height)
      }
    }

    fun setGlass(view: View, params: FloatArray) {
      setGlassMethod.invoke(view, params)
    }

    fun clear(container: View, element: View) {
      runCatching { setMaterialType.invoke(element, 0) }
      runCatching { setViewBlurMode.invoke(element, 0) }
      runCatching { setBgBlurMode.invoke(container, 0) }
      runCatching { setBgBlurRadius?.invoke(container, 0) }
      runCatching { setGlassRadii.invoke(container, 0, 0) }
      runCatching { setPassWindowBlur?.invoke(container, false) }
    }

    companion object {
      @SuppressLint("SoonBlockedPrivateApi")
      private fun resolveOverlayContainer(): Method =
        ViewOverlay::class.java.getDeclaredMethod("getOverlayView").apply {
          check(ViewGroup::class.java.isAssignableFrom(returnType))
          isAccessible = true
        }

      private fun resolveCapabilityCheck(loader: ClassLoader): () -> Boolean {
        val vriSupported = runCatching {
          Class.forName("android.view.ViewRootImpl")
            .getMethod("getSupportedBionicMaterial")
        }.getOrNull()
        if (vriSupported != null) {
          return { vriSupported.invoke(null) == true }
        }
        val miuixSupported = runCatching {
          loader.loadClass("miuix.core.util.HyperMaterialUtils").getMethod("isSupportGlass")
        }.getOrNull()
        if (miuixSupported != null) {
          return { miuixSupported.invoke(null) == true }
        }
        return { true }
      }

      fun resolve(context: Context, loader: ClassLoader): Api? {
        val systemUi = SystemUiThemeCompatibilityRuntime.PACKAGE_NAME
        val systemFlags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        if (Application.getProcessName() != systemUi || context.packageName != systemUi ||
          context.applicationInfo.flags and systemFlags == 0) {
          return null
        }

        return runCatching {
          val intType = Int::class.javaPrimitiveType!!
          val floatType = Float::class.javaPrimitiveType!!
          val boolType = Boolean::class.javaPrimitiveType!!
          Api(
            overlayMethod = resolveOverlayContainer(),
            supportedCheck = resolveCapabilityCheck(loader),
            setBgBlurMode = View::class.java.getMethod("setMiBackgroundBlurMode", intType),
            setBgBlurRadius = runCatching { View::class.java.getMethod("setMiBackgroundBlurRadius", intType) }.getOrNull(),
            setViewBlurMode = View::class.java.getMethod("setMiViewBlurMode", intType),
            setMaterialType = View::class.java.getMethod("setMiViewMaterialType", intType),
            setGlassRadii = View::class.java.getMethod("setMiGlassBlurRadius", intType, intType),
            setGlassMethod = View::class.java.getMethod("setMiGlass", FloatArray::class.java),
            setSdfMaxSizeMethod = runCatching {
              View::class.java.getMethod("setMiGlassSdfMaxSize", floatType, floatType)
            }.getOrNull(),
            setPassTextureScale = runCatching {
              View::class.java.getMethod("setPassTextureScale", floatType)
            }.getOrNull(),
            setPassWindowBlur = runCatching {
              View::class.java.getMethod("setPassWindowBlurEnabled", boolType)
            }.getOrNull(),
          )
        }.onFailure { failure ->
          Log.d(TAG, "HyperOS soft-light glass API unavailable: ${failure.javaClass.simpleName}")
        }.getOrNull()
      }
    }
  }

  private companion object {
    const val TAG = "KeiHomeGestureGlass"
  }
}
