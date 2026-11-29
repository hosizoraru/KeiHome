package os.kei.hyper.home.xposed

import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewOverlay
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import java.lang.reflect.Method
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Native HyperOS 4 Bionics soft-light glass surface for SystemUI's `NavigationHandle`.
 *
 * Composes a 3-layer hardware-accelerated GPU stack inside a single stock `FrameLayout` overlay:
 * 1. `shadowView` (behind `container`): analytic 360-degree AGSL Gaussian ambient contact halo +
 *    floating drop shadow drawn strictly outside the capsule on Light surfaces (zero speckle,
 *    zero bottom clipping, disabled on Dark OLED).
 * 2. `container` -> `glassView` (middle): native HyperOS 4 Bionics optical refraction core
 *    (`setPassTextureScale(1.0f)`, `setPassWindowBlurEnabled(true)`, `setMiBackgroundBlurMode(1)`,
 *    `setMiGlassBlurRadius(0, 14)`, `setMiViewBlurMode(1)`, `setMiViewMaterialType(1)`, `setMiViewMaterialType(1)`,
 *    `setMiGlassSdfMaxSize`, `setMiGlass(float[42])`, and a G2-safe `supercircle_sdf` `Outline`).
 * 3. `rimView` (in front of `container`): continuous 360-degree feathered AGSL Fresnel specular
 *    rim + top-lit cylindrical crystal sheen aligned subpixel-identically to the capsule SDF.
 *
 * Uses only stock framework `FrameLayout` / `View` classes and clears all drawables, its
 * `ViewOutlineProvider`, and MIUI blur flags before detachment so API 102 hot reload leaves zero
 * references to this module's ClassLoader.
 */
internal class HyperOsGlassSurface private constructor(
  context: Context,
  private val api: Api,
) {
  private val rootOverlay = FrameLayout(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    clipChildren = false
    clipToPadding = false
  }

  private val shadowView = View(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    visibility = View.GONE
  }

  private val container = FrameLayout(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    clipChildren = false
    clipToPadding = false
  }

  private val glassView = View(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    // Let MiGlassFilter's G2 supercircle SDF own smooth capsule anti-aliasing (outline radius
    // stays >= 1.25px below min(w,h)/2 so HWUI avoids boxCornerSdf's cap-junction ear bug).
    clipToOutline = false
  }

  private val rimView = View(context).apply {
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
  }

  private val shadowDrawable: AnalyticShadowDrawable? = createShadowDrawable()
  private val rimDrawable: FresnelRimDrawable? = createRimDrawable()

  private val outlineProvider = object : ViewOutlineProvider() {
    @Volatile var radiusPx = 7.25f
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
  private var lastShadowLeft = Int.MIN_VALUE
  private var lastShadowTop = Int.MIN_VALUE
  private var lastShadowRight = Int.MIN_VALUE
  private var lastShadowBottom = Int.MIN_VALUE
  private var lastRimLeft = Int.MIN_VALUE
  private var lastRimTop = Int.MIN_VALUE
  private var lastRimRight = Int.MIN_VALUE
  private var lastRimBottom = Int.MIN_VALUE
  private var lastOutlineRadius = Float.NaN
  private var lastParamRadius = Float.NaN
  private var lastDarkIntensity = Float.NaN
  private var lastDensity = Float.NaN
  private var paramsApplied = false

  init {
    glassView.outlineProvider = outlineProvider
    shadowView.background = shadowDrawable
    rimView.background = rimDrawable
    container.addView(glassView)
    rootOverlay.addView(shadowView)
    rootOverlay.addView(container)
    rootOverlay.addView(rimView)
  }

  fun attach(host: View): Boolean {
    if (attached) return true
    return runCatching {
      val overlayGroup = api.overlayContainer(host)
      overlayGroup.addView(rootOverlay)
      attached = true
      true
    }.onFailure { failure ->
      detach(host)
      Log.w(TAG, "Failed to attach HyperOS glass surface: ${failure.javaClass.simpleName}")
    }.getOrDefault(false)
  }

  /**
   * Synchronize root overlay, analytic shadow, native Bionics glass container/element, and
   * 360-degree Fresnel specular rim before drawing. Must be invoked outside `onDraw` (from
   * `ViewTreeObserver.OnPreDrawListener`).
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

    val containerResized = hostW != lastContainerWidth || hostH != lastContainerHeight
    if (containerResized) {
      rootOverlay.layout(0, 0, hostW, hostH)
      container.layout(0, 0, hostW, hostH)
      lastContainerWidth = hostW
      lastContainerHeight = hostH
    }

    val pillW = r - l
    val pillH = b - t
    val boundsChanged = l != lastLeft || t != lastTop || r != lastRight || b != lastBottom
    val sizeChanged = pillW != (lastRight - lastLeft) || pillH != (lastBottom - lastTop)
    if (boundsChanged) {
      glassView.layout(l, t, r, b)
      lastLeft = l
      lastTop = t
      lastRight = r
      lastBottom = b
    }

    val clampedRadius = HyperOsGlassProfile.resolveCapsuleOutlineRadius(pillW, pillH, radiusPx)
    val radiusChanged = !lastOutlineRadius.isFinite() || abs(clampedRadius - lastOutlineRadius) > 0.05f
    if (radiusChanged || sizeChanged) {
      outlineProvider.radiusPx = clampedRadius
      glassView.invalidateOutline()
      lastOutlineRadius = clampedRadius
    }

    if (!active) {
      setActive(true)
    }
    if (sizeChanged || !paramsApplied) {
      api.setSdfMaxSize(glassView, pillW.toFloat(), pillH.toFloat())
    }

    val dark = darkIntensity.coerceIn(0f, 1f)
    val density = host.resources.displayMetrics.density
    val toneChanged = !paramsApplied || abs(dark - lastDarkIntensity) > 0.004f ||
      !lastDensity.isFinite() || abs(density - lastDensity) > 0.01f
    val needsGlassUpdate = toneChanged || !lastParamRadius.isFinite() ||
      abs(clampedRadius - lastParamRadius) > 0.05f
    val needsShaderUpdate = needsGlassUpdate || boundsChanged || containerResized

    if (needsGlassUpdate) {
      HyperOsGlassProfile.fill(params, clampedRadius, dark)
      api.setGlass(glassView, params)
      lastParamRadius = clampedRadius
      lastDarkIntensity = dark
      lastDensity = density
      paramsApplied = true
    }

    if (needsShaderUpdate) {
      syncShadowLayer(hostW, hostH, l, t, r, b, clampedRadius, density, dark)
      syncRimLayer(hostW, hostH, l, t, r, b, clampedRadius, density, dark)
    }
    return true
  }

  private fun syncShadowLayer(
    hostW: Int,
    hostH: Int,
    l: Int,
    t: Int,
    r: Int,
    b: Int,
    clampedRadius: Float,
    density: Float,
    darkIntensity: Float,
  ) {
    val drawable = shadowDrawable ?: run {
      shadowView.visibility = View.GONE
      return
    }
    val spec = HyperOsGlassProfile.shadow(density, darkIntensity)
    if (!spec.enabled) {
      if (shadowView.visibility != View.GONE) {
        shadowView.visibility = View.GONE
      }
      return
    }
    val sl = (l - spec.padXPx).coerceAtLeast(0)
    val st = (t - spec.padTopPx).coerceAtLeast(0)
    val sr = (r + spec.padXPx).coerceAtMost(hostW)
    val sb = (b + spec.padBottomPx).coerceAtMost(hostH)
    if (sr <= sl || sb <= st) {
      shadowView.visibility = View.GONE
      return
    }
    if (sl != lastShadowLeft || st != lastShadowTop || sr != lastShadowRight || sb != lastShadowBottom) {
      shadowView.layout(sl, st, sr, sb)
      lastShadowLeft = sl
      lastShadowTop = st
      lastShadowRight = sr
      lastShadowBottom = sb
    }
    drawable.update(
      centerX = (l + r) * 0.5f - sl,
      centerY = (t + b) * 0.5f - st,
      halfW = (r - l) * 0.5f,
      halfH = (b - t) * 0.5f,
      radiusPx = clampedRadius,
      spec = spec,
    )
    if (shadowView.visibility != View.VISIBLE) {
      shadowView.visibility = View.VISIBLE
    }
    shadowView.invalidate()
  }

  private fun syncRimLayer(
    hostW: Int,
    hostH: Int,
    l: Int,
    t: Int,
    r: Int,
    b: Int,
    clampedRadius: Float,
    density: Float,
    darkIntensity: Float,
  ) {
    val drawable = rimDrawable ?: run {
      rimView.visibility = View.GONE
      return
    }
    // Pad by 1px on all sides so outer subpixel anti-aliasing never clips at view bounds.
    val rl = (l - 1).coerceAtLeast(0)
    val rt = (t - 1).coerceAtLeast(0)
    val rr = (r + 1).coerceAtMost(hostW)
    val rb = (b + 1).coerceAtMost(hostH)
    if (rr <= rl || rb <= rt) {
      rimView.visibility = View.GONE
      return
    }
    if (rl != lastRimLeft || rt != lastRimTop || rr != lastRimRight || rb != lastRimBottom) {
      rimView.layout(rl, rt, rr, rb)
      lastRimLeft = rl
      lastRimTop = rt
      lastRimRight = rr
      lastRimBottom = rb
    }
    drawable.update(
      centerX = (l + r) * 0.5f - rl,
      centerY = (t + b) * 0.5f - rt,
      halfW = (r - l) * 0.5f,
      halfH = (b - t) * 0.5f,
      radiusPx = clampedRadius,
      spec = HyperOsGlassProfile.rim(density, darkIntensity),
    )
    if (rimView.visibility != View.VISIBLE) {
      rimView.visibility = View.VISIBLE
    }
    rimView.invalidate()
  }

  private fun setActive(enabled: Boolean) {
    if (active == enabled) return
    active = enabled
    if (enabled) {
      rootOverlay.visibility = View.VISIBLE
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
          "in ${lastContainerWidth}x${lastContainerHeight} " +
          "(passWindowBlur=$passWindow, agslShadow=${shadowDrawable != null}, agslRim=${rimDrawable != null})",
      )
    } else {
      api.clear(container, glassView)
      paramsApplied = false
      shadowView.visibility = View.GONE
      rimView.visibility = View.GONE
      glassView.visibility = View.GONE
      container.visibility = View.GONE
      rootOverlay.visibility = View.GONE
    }
  }

  fun detach(host: View) {
    runCatching { api.clear(container, glassView) }
    shadowView.background = null
    rimView.background = null
    glassView.outlineProvider = ViewOutlineProvider.BACKGROUND
    active = false
    paramsApplied = false
    lastContainerWidth = -1
    lastContainerHeight = -1
    lastLeft = Int.MIN_VALUE
    lastTop = Int.MIN_VALUE
    lastRight = Int.MIN_VALUE
    lastBottom = Int.MIN_VALUE
    lastShadowLeft = Int.MIN_VALUE
    lastShadowTop = Int.MIN_VALUE
    lastShadowRight = Int.MIN_VALUE
    lastShadowBottom = Int.MIN_VALUE
    lastRimLeft = Int.MIN_VALUE
    lastRimTop = Int.MIN_VALUE
    lastRimRight = Int.MIN_VALUE
    lastRimBottom = Int.MIN_VALUE
    lastOutlineRadius = Float.NaN
    lastParamRadius = Float.NaN
    lastDarkIntensity = Float.NaN
    lastDensity = Float.NaN
    (rootOverlay.parent as? ViewGroup)?.removeView(rootOverlay)
    attached = false
    host.invalidate()
  }

  private fun createShadowDrawable(): AnalyticShadowDrawable? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return runCatching { AnalyticShadowDrawable() }
      .onFailure { Log.w(TAG, "AGSL shadow shader unavailable: ${it.javaClass.simpleName}") }
      .getOrNull()
  }

  private fun createRimDrawable(): FresnelRimDrawable? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
    return runCatching { FresnelRimDrawable() }
      .onFailure { Log.w(TAG, "AGSL Fresnel rim shader unavailable: ${it.javaClass.simpleName}") }
      .getOrNull()
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private class AnalyticShadowDrawable : Drawable() {
    private val shader = RuntimeShader(SHADOW_AGSL)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = this@AnalyticShadowDrawable.shader }

    fun update(
      centerX: Float,
      centerY: Float,
      halfW: Float,
      halfH: Float,
      radiusPx: Float,
      spec: HyperOsShadowSpec,
    ) {
      shader.setFloatUniform("uPillCenter", centerX, centerY)
      shader.setFloatUniform("uPillHalf", halfW, halfH)
      shader.setFloatUniform("uRadius", radiusPx)
      shader.setFloatUniform("uContactAlpha", spec.contactAlpha)
      shader.setFloatUniform("uDropAlpha", spec.dropAlpha)
      shader.setFloatUniform("uMaxAlpha", spec.maxAlpha)
      shader.setFloatUniform("uContactSigma", spec.contactSigmaPx)
      shader.setFloatUniform("uDropSigma", spec.dropSigmaPx)
      shader.setFloatUniform("uDropOffsetY", spec.dropOffsetYPx)
      paint.shader = shader
      invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
      val b = bounds
      if (b.isEmpty) return
      canvas.drawRect(0f, 0f, b.width().toFloat(), b.height().toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) {
      paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
      paint.colorFilter = colorFilter
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
  }

  @RequiresApi(Build.VERSION_CODES.TIRAMISU)
  private class FresnelRimDrawable : Drawable() {
    private val shader = RuntimeShader(RIM_AGSL)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = this@FresnelRimDrawable.shader }

    fun update(
      centerX: Float,
      centerY: Float,
      halfW: Float,
      halfH: Float,
      radiusPx: Float,
      spec: HyperOsRimSpec,
    ) {
      shader.setFloatUniform("uPillCenter", centerX, centerY)
      shader.setFloatUniform("uPillHalf", halfW, halfH)
      shader.setFloatUniform("uRadius", radiusPx)
      shader.setFloatUniform("uCrestAlpha", spec.crestAlpha)
      shader.setFloatUniform("uBloomAlpha", spec.bloomAlpha)
      shader.setFloatUniform("uCylSheenAlpha", spec.cylSheenAlpha)
      shader.setFloatUniform("uAngularFloor", spec.angularFloor)
      shader.setFloatUniform("uCrestSigma", spec.crestSigmaPx)
      shader.setFloatUniform("uBloomSigma", spec.bloomSigmaPx)
      paint.shader = shader
      invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
      val b = bounds
      if (b.isEmpty) return
      canvas.drawRect(0f, 0f, b.width().toFloat(), b.height().toFloat(), paint)
    }

    override fun setAlpha(alpha: Int) {
      paint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
      paint.colorFilter = colorFilter
    }

    @Suppress("DEPRECATION")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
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
      // 1. Container owns cross-window pass-blur + dual-radius glass blur buffers.
      //    Set pass texture scale BEFORE enabling pass-window blur so ViewRootImpl.addTextureView()
      //    allocates the exact full-res SurfaceTexture (0.0 aspect mismatch on NavigationBar0).
      //    Do NOT override setMiBackgroundBlurScaleRatio independently — HWUI expects its default
      //    scale to match PassBlur UVs on inset child glass views.
      setPassTextureScale?.let { method ->
        runCatching { method.invoke(container, HyperOsGlassProfile.PASS_TEXTURE_SCALE) }
      }
      val passEnabled = setPassWindowBlur?.let { method ->
        runCatching { method.invoke(container, true) as? Boolean ?: false }.getOrDefault(false)
      } ?: false
      setBgBlurMode.invoke(container, 1)
      if (radii.bgBlurPx > 0) {
        setBgBlurRadius?.invoke(container, radii.bgBlurPx)
      }
      setGlassRadii.invoke(container, radii.smallBlurPx, radii.bigBlurPx)

      // 2. Pill element owns Bionics soft-light glass material with G2 supercircle outline.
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

    const val SHADOW_AGSL = """
      uniform float2 uPillCenter;
      uniform float2 uPillHalf;
      uniform float uRadius;
      uniform float uContactAlpha;
      uniform float uDropAlpha;
      uniform float uMaxAlpha;
      uniform float uContactSigma;
      uniform float uDropSigma;
      uniform float uDropOffsetY;

      float sdRoundBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
      }

      half4 main(float2 fragCoord) {
        float2 p = fragCoord - uPillCenter;
        float d = sdRoundBox(p, uPillHalf, uRadius);
        float outside = smoothstep(-0.35, 0.55, d);
        if (outside <= 0.001 || uMaxAlpha <= 0.001) {
          return half4(0.0);
        }

        // Silky 360-degree ambient contact ring framing the pure-white glass rim.
        float dc = max(d, 0.0);
        float contact = exp(-(dc * dc) / (2.0 * uContactSigma * uContactSigma));

        // Soft downward floating drop shadow strictly weighted toward the lower half so
        // the top edge retains only the delicate ambient contact halo.
        float2 pDrop = p - float2(0.0, uDropOffsetY);
        float dDrop = max(sdRoundBox(pDrop, uPillHalf, uRadius), 0.0);
        float dropMask = smoothstep(-2.0, 5.0, p.y);
        float drop = exp(-(dDrop * dDrop) / (2.0 * uDropSigma * uDropSigma)) * dropMask;

        float a = min(contact * uContactAlpha + drop * uDropAlpha, uMaxAlpha) * outside;
        half3 tint = half3(0.07, 0.10, 0.17);
        return half4(tint * half(a), half(a));
      }
    """

    const val RIM_AGSL = """
      uniform float2 uPillCenter;
      uniform float2 uPillHalf;
      uniform float uRadius;
      uniform float uCrestAlpha;
      uniform float uBloomAlpha;
      uniform float uCylSheenAlpha;
      uniform float uAngularFloor;
      uniform float uCrestSigma;
      uniform float uBloomSigma;

      float sdRoundBox(float2 p, float2 b, float r) {
        float2 q = abs(p) - b + float2(r);
        return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
      }

      float2 roundBoxNormal(float2 p, float2 b, float r) {
        float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
        float2 q = abs(p) - b + float2(r);
        if (q.x > 0.0 || q.y > 0.0) {
          float2 mq = max(q, float2(0.0));
          return s * (mq / max(length(mq), 0.0001));
        }
        float w = smoothstep(-2.0, 2.0, q.x - q.y);
        return normalize(s * float2(w, 1.0 - w));
      }

      half4 main(float2 fragCoord) {
        float2 p = fragCoord - uPillCenter;
        float d = sdRoundBox(p, uPillHalf, uRadius);
        float mask = smoothstep(0.55, -0.45, d);
        if (mask <= 0.001) {
          return half4(0.0);
        }

        float depth = max(-d, 0.0);
        float2 n = roundBoxNormal(p, uPillHalf, uRadius);

        // Two opposing diagonal specular catchlights (upper-left & lower-right) over a high
        // isotropic 360-degree ambient floor so semicircular caps stay continuously luminous.
        float2 l1 = float2(-0.5502, -0.8350);
        float dot1 = max(dot(n, l1), 0.0);
        float dot2 = max(dot(n, -l1), 0.0);
        float lobe1 = pow(max(dot1, 0.0001), 1.90) * step(0.001, dot1);
        float lobe2 = pow(max(dot2, 0.0001), 1.90) * step(0.001, dot2);
        float diag = clamp(lobe1 + 0.84 * lobe2, 0.0, 1.0);
        float angular = mix(uAngularFloor, 1.0, diag);

        // Crisp outer specular crest + 2.8-3.0px feathered inner Fresnel decay.
        float cn = depth / max(uCrestSigma, 0.5);
        float crest = exp(-(cn * cn));
        float bn = depth / max(uBloomSigma, 1.0);
        float bloom = exp(-pow(max(bn, 0.0001), 1.55));

        // Top-lit convex cylindrical glass sheen across upper half (fixes flat/inverted body).
        float v = clamp((p.y + uPillHalf.y) / max(2.0 * uPillHalf.y, 1.0), 0.0, 1.0);
        float cv = (v - 0.19) / 0.24;
        float topCyl = exp(-(cv * cv)) * smoothstep(0.0, 2.2, depth);

        float a = clamp(
          (crest * uCrestAlpha + bloom * uBloomAlpha) * angular + topCyl * uCylSheenAlpha,
          0.0,
          0.96
        ) * mask;

        // Subtle diamond-cool / pearl-warm micro-caustic dispersion across opposite catchlights.
        half3 tint = half3(1.0);
        tint = mix(tint, half3(0.95, 0.985, 1.0), half(lobe1 * 0.45));
        tint = mix(tint, half3(1.0, 0.992, 0.978), half(lobe2 * 0.35));
        return half4(tint * half(a), half(a));
      }
    """
  }
}
