package os.kei.hyper.home.xposed

import kotlin.math.ceil

/**
 * Pure policy, 42-float Bionics glass profile, analytic 360-degree ambient shadow spec, and
 * continuous 360-degree Fresnel specular rim spec for HyperOS 4 soft-light glass ("柔光玻璃").
 *
 * Parameter layouts match HyperOS 4 (`OS4.0.8.0`) `miuix.theme.token.GlassToken.toShaderParams()`,
 * `miuix.theme.token.GlassComponentToken` (`Glass_Component_Thin_Light` / `Dark`), and
 * `libhwui.so`'s `applyGlassColorProcess` + `MiGlassFilter` SkSL:
 * - Glass `[0..3]`   `blend.luminanceValues`
 * - Glass `[4..7]`   `blend.luminanceAmount`, `saturation`, `brightness`, `darker`
 * - Glass `[8..9]`   `blend.darkerRange`
 * - Glass `[10]`     `inner.bottom`
 * - Glass `[11..14]` `inner.color` (RGBA)
 * - Glass `[15..18]` `inner.colorWhite`, `colorMix`, `colorPow`, `alpha`
 * - Glass `[19..22]` `shape.edge`, `edgePow`, `thickness`, `reflectOffset`
 * - Glass `[23..24]` `reflect.lighten`, `strength`
 * - Glass `[25..27]` `directionalLight.direction` (x, y, z)
 * - Glass `[28..31]` `directionalLight.intensity`, `oppositeIntensity`, `angleRange`, `edgePow`
 * - Glass `[32]`     `refract.ior`
 * - Glass `[33..36]` `blurBg.saturation`, `brightness`, `burn`, `unShade`
 * - Glass `[37..41]` `mask.pressLightCenterFall`, `Strength`, `Peak`, `pressRingStrength[0..1]`
 */
internal const val HYPEROS_GLASS_PARAM_COUNT = 42

internal enum class GestureGlassRenderMode {
  STOCK,
  FALLBACK_BLUR,
  HYPEROS_GLASS,
}

internal data class HyperOsGlassRadii(
  val bgBlurPx: Int,
  val smallBlurPx: Int,
  val bigBlurPx: Int,
)

/**
 * Analytic 360-degree ambient contact halo + soft floating elevation shadow specification
 * rendered strictly outside the capsule via hardware AGSL `RuntimeShader`.
 *
 * Replaces stochastic `View.setMiShadow` on the 17px gesture bar so Light UI (`#F7F7F7`/`#FFFFFF`)
 * gets a silky, zero-speckle 360-degree ambient contact ring matching the floating glass nav bar
 * above it, without bruising mid-tone wallpapers or clipping at the bottom edge of `NavigationBar0`.
 */
internal data class HyperOsShadowSpec(
  val enabled: Boolean,
  val contactAlpha: Float,
  val dropAlpha: Float,
  val maxAlpha: Float,
  val contactSigmaPx: Float,
  val dropSigmaPx: Float,
  val dropOffsetYPx: Float,
  val padXPx: Int,
  val padTopPx: Int,
  val padBottomPx: Int,
)

/**
 * Continuous 360-degree feathered Fresnel glass specular rim & cylindrical volume sheen rendered
 * over the native `MiGlassFilter` optical refraction core via hardware AGSL `RuntimeShader`.
 *
 * Native `MiGlassFilter`'s 2-point directional light drops to 0 on perpendicular cap flanks and
 * clips to a 1px hairline on 17px capsules in Dark OLED mode. This additive optical rim wraps all
 * 360 degrees seamlessly with a 2.8-3.0px inner Fresnel feather and top-lit cylindrical sheen.
 */
internal data class HyperOsRimSpec(
  val lightBg: Float,
  val crestAlpha: Float,
  val bloomAlpha: Float,
  val cylSheenAlpha: Float,
  val angularFloor: Float,
  val crestSigmaPx: Float,
  val bloomSigmaPx: Float,
)

internal fun resolveGestureGlassMode(
  glassEnabled: Boolean,
  hardwareAccelerated: Boolean,
  crossWindowBlurEnabled: Boolean,
  highTextContrastEnabled: Boolean,
  softMaterialStyleEnabled: Boolean,
  nativeGlassSupported: Boolean,
  isEmulator: Boolean,
): GestureGlassRenderMode {
  if (!glassEnabled || !hardwareAccelerated || !crossWindowBlurEnabled || highTextContrastEnabled) {
    return GestureGlassRenderMode.STOCK
  }
  return if (nativeGlassSupported && softMaterialStyleEnabled && !isEmulator) {
    GestureGlassRenderMode.HYPEROS_GLASS
  } else {
    GestureGlassRenderMode.FALLBACK_BLUR
  }
}

internal object HyperOsGlassProfile {
  /**
   * Localized glass blur radii calibrated to the 17px gesture capsule:
   * - `BG_BLUR_RADIUS = 0`: official MIUIX glass omits `setMiBackgroundBlurRadius` so the capture
   *   is never double-blurred before refraction.
   * - `SMALL_BLUR_RADIUS = 0`: `libhwui.so`'s `smallBlur <= 0` fast-path forwards the raw native
   *   `1220x65` `PassBlur` texture directly to `uvToRefractLens` with exact 1:1 UV alignment and
   *   zero frosted Kawase softening, preserving razor-sharp optical bending of fine artwork
   *   ("柔光玻璃") instead of frosted fog ("轻透磨砂").
   * - `BIG_BLUR_RADIUS = 14`: localized ambient color transmission around the 17px pill without
   *   pulling dark window borders from the top/bottom of `NavigationBar0` into the glass core.
   */
  const val BG_BLUR_RADIUS = 0
  const val SMALL_BLUR_RADIUS = 0
  const val BIG_BLUR_RADIUS = 14

  /**
   * Native 1:1 PassBlur capture scale for the thin `NavigationBar0` window (`1220x65`, ~310 KiB).
   *
   * HyperOS `MiOutputManager` drops PassBlur frames whenever
   * `|min(layerW, layerH)/min(texW, texH) - max(layerW, layerH)/max(texW, texH)| >= 0.10`.
   * Full `1.0f` scale yields `0.0000` aspect-ratio error and native-resolution refraction inside
   * the 17px tall gesture capsule.
   */
  const val PASS_TEXTURE_SCALE = 1.0f

  // Official GlassToken.toShaderParams() slot indices.
  const val IDX_BLEND_LUM0 = 0
  const val IDX_BLEND_LUM1 = 1
  const val IDX_BLEND_LUM2 = 2
  const val IDX_BLEND_LUM3 = 3
  const val IDX_BLEND_LUM_AMOUNT = 4
  const val IDX_BLEND_SATURATION = 5
  const val IDX_BLEND_BRIGHTNESS = 6
  const val IDX_BLEND_DARKER = 7
  const val IDX_BLEND_DARKER_RANGE0 = 8
  const val IDX_BLEND_DARKER_RANGE1 = 9

  const val IDX_INNER_BOTTOM = 10
  const val IDX_INNER_R = 11
  const val IDX_INNER_G = 12
  const val IDX_INNER_B = 13
  const val IDX_INNER_A = 14
  const val IDX_INNER_COLOR_WHITE = 15
  const val IDX_INNER_COLOR_MIX = 16
  const val IDX_INNER_COLOR_POW = 17
  const val IDX_INNER_ALPHA = 18

  const val IDX_SHAPE_EDGE = 19
  const val IDX_SHAPE_EDGE_POW = 20
  const val IDX_SHAPE_THICKNESS = 21
  const val IDX_SHAPE_REFLECT_OFFSET = 22

  const val IDX_REFLECT_LIGHTEN = 23
  const val IDX_REFLECT_STRENGTH = 24

  const val IDX_DIR_X = 25
  const val IDX_DIR_Y = 26
  const val IDX_DIR_Z = 27
  const val IDX_DIR_INTENSITY = 28
  const val IDX_DIR_OPPOSITE_INTENSITY = 29
  const val IDX_DIR_ANGLE_RANGE = 30
  const val IDX_DIR_EDGE_POW = 31

  const val IDX_REFRACT_IOR = 32

  const val IDX_BLUR_BG_SATURATION = 33
  const val IDX_BLUR_BG_BRIGHTNESS = 34
  const val IDX_BLUR_BG_BURN = 35
  const val IDX_BLUR_BG_UNSHADE = 36

  const val IDX_MASK_PRESS_FALL = 37
  const val IDX_MASK_PRESS_STRENGTH = 38
  const val IDX_MASK_PRESS_PEAK = 39
  const val IDX_MASK_RING0 = 40
  const val IDX_MASK_RING1 = 41

  fun radii(): HyperOsGlassRadii = HyperOsGlassRadii(BG_BLUR_RADIUS, SMALL_BLUR_RADIUS, BIG_BLUR_RADIUS)

  /**
   * Computes the outline corner radius passed to HyperOS `MiGlassFilter` and matched identically by
   * the analytic AGSL shadow & Fresnel rim SDFs.
   *
   * HWUI's corner SDF generator switches to `boxCornerSdf` whenever `min(w, h) / 2 - r <= 1.0px`,
   * and `boxCornerSdf` omits `max(..., 0)` past `x = r`, causing the straight shaft to recess 1px
   * behind the cap tangent (`dx = 6..9` "ear" bulge). Keeping `min(w, h) / 2 - r >= 1.25px` routes
   * the pill cleanly through `supercircle_sdf`, giving a seamless G2-continuous capsule edge.
   */
  fun resolveCapsuleOutlineRadius(widthPx: Int, heightPx: Int, requestedRadiusPx: Float): Float {
    val halfMin = minOf(widthPx, heightPx) * 0.5f
    if (halfMin <= 0f) return 0f
    val maxSafeRadius = if (halfMin > 2.25f) halfMin - 1.25f else halfMin
    val safeRequested = if (requestedRadiusPx.isFinite()) requestedRadiusPx else halfMin
    return safeRequested.coerceIn(1f.coerceAtMost(maxSafeRadius), maxSafeRadius)
  }

  fun create(radiusPx: Float, darkIntensity: Float): FloatArray =
    FloatArray(HYPEROS_GLASS_PARAM_COUNT).also { fill(it, radiusPx, darkIntensity) }

  /**
   * Populate [out] with HyperOS 4 Bionics soft-light glass parameters adapted to the handle's
   * capsule radius and continuous SystemUI [darkIntensity] (`0f` = dark backdrop / light handle,
   * `1f` = light backdrop / dark handle).
   *
   * Grounded directly in `libhwui.so`'s `applyGlassColorProcess` + `MiGlassFilter` SkSL and
   * official `Glass_Component_Thin_Light` / `Dark` tokens:
   * - `IDX_BLUR_BG_SATURATION = 0.0` (official token): prevents double-multiplying chroma in
   *   `col.rgb *= gcr`, keeping pastel/blue wallpapers airy and jewel-like instead of dark cobalt.
   * - `IDX_BLEND_DARKER = 0.0` & `IDX_INNER_BOTTOM = 0.0`: eliminates muddy purple-gray darkening
   *   and inverted top-to-bottom brightness gradients.
   * - Localized `shape.thickness` (~19px) & `shape.reflectOffset` (~22px): keeps optical lens
   *   sampling inside the 65px `NavigationBar0` PassBlur capture rather than clamping to distant
   *   window edges.
   * - Light backdrop (`lightBg = 1`): delicate cool-crystal body (`RGB ~238..244` on `#F7F7F7`) so
   *   the pure-white 360-degree Fresnel rim and ambient halo read unmistakably as floating crystal.
   * - Dark backdrop (`lightBg = 0`): sleek smoked crystal (`RGB ~22..25` on `#000000`) while
   *   preserving airy luminance over dark/colorful wallpapers.
   */
  fun fill(out: FloatArray, radiusPx: Float, darkIntensity: Float) {
    require(out.size == HYPEROS_GLASS_PARAM_COUNT) {
      "HyperOS glass shader requires $HYPEROS_GLASS_PARAM_COUNT floats, got ${out.size}"
    }
    val lightBg = if (darkIntensity.isFinite()) darkIntensity.coerceIn(0f, 1f) else 0f
    val r = if (radiusPx.isFinite()) radiusPx.coerceIn(2f, 48f) else 7.25f

    // Clean optical luminance & moderate jewel saturation without darkening mud or frosted haze.
    out[IDX_BLEND_LUM0] = 1.00f
    out[IDX_BLEND_LUM1] = 1.00f
    out[IDX_BLEND_LUM2] = 0.00f
    out[IDX_BLEND_LUM3] = 1.00f
    out[IDX_BLEND_LUM_AMOUNT] = lerp(0.055f, 0.050f, lightBg)
    out[IDX_BLEND_SATURATION] = lerp(1.34f, 1.36f, lightBg)
    out[IDX_BLEND_BRIGHTNESS] = lerp(0.018f, 0.000f, lightBg)
    out[IDX_BLEND_DARKER] = 0.00f
    out[IDX_BLEND_DARKER_RANGE0] = lerp(0.40f, -0.001f, lightBg)
    out[IDX_BLEND_DARKER_RANGE1] = lerp(0.80f, 0.00f, lightBg)

    // Crystal core tint: low innerColorMix (0.08-0.09) eliminates milky frosted fog over sharp
    // vector artwork while preserving cool crystal separation on #F7F7F7/#FFFFFF and sleek flat
    // smoked glass on OLED #000000.
    out[IDX_INNER_BOTTOM] = 0.00f
    out[IDX_INNER_R] = lerp(0.74f, 0.85f, lightBg)
    out[IDX_INNER_G] = lerp(0.78f, 0.87f, lightBg)
    out[IDX_INNER_B] = lerp(0.88f, 0.91f, lightBg)
    out[IDX_INNER_A] = lerp(0.14f, 0.24f, lightBg)
    out[IDX_INNER_COLOR_WHITE] = lerp(0.35f, 0.16f, lightBg)
    out[IDX_INNER_COLOR_MIX] = lerp(0.08f, 0.06f, lightBg)
    out[IDX_INNER_COLOR_POW] = lerp(0.96f, 1.02f, lightBg)
    out[IDX_INNER_ALPHA] = 1.00f

    // Perimeter-concentrated meniscus refraction lens (edgePow = 2.65, IOR = 3.45) sized strictly
    // for the 17px capsule inside the 65px NavigationBar0 capture window: sharp optical bending
    // around the curved edges with a crisp, undistorted crystal center window.
    out[IDX_SHAPE_EDGE] = (r * 0.85f).coerceIn(4.8f, 15f)
    out[IDX_SHAPE_EDGE_POW] = 2.65f
    out[IDX_SHAPE_THICKNESS] = (r * 3.10f).coerceIn(18f, 46f)
    out[IDX_SHAPE_REFLECT_OFFSET] = (r * 3.20f).coerceIn(18f, 52f)

    // Gentle native edge reflection + wide-angle directional bevel; the AGSL Fresnel rim layer
    // provides the seamless 360-degree specular crest without broken cap flanks.
    out[IDX_REFLECT_LIGHTEN] = lerp(0.45f, 0.50f, lightBg)
    out[IDX_REFLECT_STRENGTH] = 0.38f
    out[IDX_DIR_X] = -0.35f
    out[IDX_DIR_Y] = 0.75f
    out[IDX_DIR_Z] = -0.56f
    out[IDX_DIR_INTENSITY] = lerp(0.28f, 0.35f, lightBg)
    out[IDX_DIR_OPPOSITE_INTENSITY] = lerp(0.22f, 0.28f, lightBg)
    out[IDX_DIR_ANGLE_RANGE] = 1.95f
    out[IDX_DIR_EDGE_POW] = 1.15f

    // Official achromatic big-blur tint (bgSat = 0.0) + burn = 1.0 so colorful backdrops stay clear.
    out[IDX_REFRACT_IOR] = 3.45f
    out[IDX_BLUR_BG_SATURATION] = 0.00f
    out[IDX_BLUR_BG_BRIGHTNESS] = lerp(0.22f, 0.06f, lightBg)
    out[IDX_BLUR_BG_BURN] = 1.00f
    out[IDX_BLUR_BG_UNSHADE] = 0.00f

    // No static press-ring mask on the resting gesture handle.
    out[IDX_MASK_PRESS_FALL] = 0.00f
    out[IDX_MASK_PRESS_STRENGTH] = 0.00f
    out[IDX_MASK_PRESS_PEAK] = 0.00f
    out[IDX_MASK_RING0] = 0.00f
    out[IDX_MASK_RING1] = 0.00f
  }

  /**
   * Computes analytic 360-degree ambient contact halo + floating elevation shadow parameters.
   *
   * On Light surfaces (`darkIntensity -> 1f`), produces a smooth ~234-235 ambient halo right above
   * and beside the pure-white 255 Fresnel rim (matching HyperOS 4's floating glass nav bar) plus a
   * silky downward shadow finishing well inside `NavigationBar0`'s bottom edge. On Dark OLED
   * surfaces (`darkIntensity -> 0f`), disables the shadow completely.
   */
  fun shadow(density: Float, darkIntensity: Float): HyperOsShadowSpec {
    val d = if (density.isFinite() && density > 0f) density.coerceIn(1f, 6f) else 3f
    val lightBg = if (darkIntensity.isFinite()) darkIntensity.coerceIn(0f, 1f) else 0f
    val contactSigma = (d * 0.95f).coerceAtLeast(2.2f)
    val dropSigma = (d * 1.90f).coerceAtLeast(4.2f)
    val dropOffsetY = d * 1.15f
    val padX = ceil(dropSigma * 2.8f).toInt().coerceIn(8, 36)
    val padTop = ceil(contactSigma * 3.2f).toInt().coerceIn(6, 24)
    val padBottom = ceil(dropOffsetY + dropSigma * 2.8f).toInt().coerceIn(10, 40)
    if (lightBg <= 0.02f) {
      return HyperOsShadowSpec(
        enabled = false,
        contactAlpha = 0f,
        dropAlpha = 0f,
        maxAlpha = 0f,
        contactSigmaPx = contactSigma,
        dropSigmaPx = dropSigma,
        dropOffsetYPx = dropOffsetY,
        padXPx = padX,
        padTopPx = padTop,
        padBottomPx = padBottom,
      )
    }
    return HyperOsShadowSpec(
      enabled = true,
      contactAlpha = 0.056f * lightBg,
      dropAlpha = 0.068f * lightBg,
      maxAlpha = 0.115f * lightBg,
      contactSigmaPx = contactSigma,
      dropSigmaPx = dropSigma,
      dropOffsetYPx = dropOffsetY,
      padXPx = padX,
      padTopPx = padTop,
      padBottomPx = padBottom,
    )
  }

  /**
   * Computes continuous 360-degree feathered Fresnel specular rim & cylindrical volume sheen
   * parameters for the AGSL rim overlay.
   */
  fun rim(density: Float, darkIntensity: Float): HyperOsRimSpec {
    val d = if (density.isFinite() && density > 0f) density.coerceIn(1f, 6f) else 3f
    val lightBg = if (darkIntensity.isFinite()) darkIntensity.coerceIn(0f, 1f) else 0f
    return HyperOsRimSpec(
      lightBg = lightBg,
      crestAlpha = lerp(0.35f, 0.92f, lightBg),
      bloomAlpha = lerp(0.075f, 0.145f, lightBg),
      cylSheenAlpha = lerp(0.020f, 0.050f, lightBg),
      angularFloor = lerp(0.46f, 0.54f, lightBg),
      crestSigmaPx = (d * lerp(0.30f, 0.34f, lightBg)).coerceIn(0.85f, 1.70f),
      bloomSigmaPx = (d * lerp(0.58f, 0.62f, lightBg)).coerceIn(1.50f, 3.20f),
    )
  }

  private fun lerp(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction
}
