package os.kei.hyper.home.xposed

/**
 * Pure policy & 42-float shader profile builder for HyperOS 4 Bionics soft-light glass ("柔光玻璃").
 *
 * Parameter layout matches `miuix.theme.token.GlassToken.toShaderParams()` and
 * `miui.systemui.util.BionicsToken` (OS4.0.8.0):
 * - `[0..3]`   `blend.luminanceValues`
 * - `[4..7]`   `blend.luminanceAmount`, `saturation`, `brightness`, `darker`
 * - `[8..9]`   `blend.darkerRange`
 * - `[10]`     `inner.bottom`
 * - `[11..14]` `inner.color` (RGBA)
 * - `[15..18]` `inner.colorWhite`, `colorMix`, `colorPow`, `alpha`
 * - `[19..22]` `shape.edge`, `edgePow`, `thickness`, `reflectOffset`
 * - `[23..24]` `reflect.lighten`, `strength`
 * - `[25..27]` `directionalLight.direction` (x, y, z)
 * - `[28..31]` `directionalLight.intensity`, `oppositeIntensity`, `angleRange`, `edgePow`
 * - `[32]`     `refract.ior`
 * - `[33..36]` `blurBg.saturation`, `brightness`, `burn`, `unShade`
 * - `[37..41]` `mask.pressLightCenterFall`, `Strength`, `Peak`, `pressRingStrength[0..1]`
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
   * Container blur radii calibrated for the thin 17px gesture capsule (`0.5x` PassBlur):
   * preserves soft-light diffusion while retaining local color boundaries for edge refraction.
   */
  const val BG_BLUR_RADIUS = 48
  const val SMALL_BLUR_RADIUS = 18
  const val BIG_BLUR_RADIUS = 220

  /**
   * PassBlur capture scale for the thin `NavigationBar0` window (e.g. `1220x65`).
   *
   * HyperOS `MiOutputManager` cancels a `PassBlur` frame whenever
   * `|min(layerW, layerH)/min(texW, texH) - max(layerW, layerH)/max(texW, texH)| >= 0.10`.
   * At the default `0.25` scale, `ceil(65 * 0.25) = 17` yields `|65/17 - 1220/305| = 0.1765 >= 0.10`,
   * causing SurfaceFlinger to drop every frame so HWUI never receives `mSnapshot`.
   * Raising `setPassTextureScale` to `0.5f` produces `610x33` (`|65/33 - 1220/610| = 0.0303 < 0.10`)
   * with ~80 KiB footprint and 2x sharper refraction inside the 17px handle.
   */
  const val PASS_TEXTURE_SCALE = 0.5f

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
   * Computes the outline corner radius passed to HyperOS `MiGlassFilter`.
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
   * Light-backdrop values follow `VOLUMPANEL_COLLAPSED_CLOSED_GLASS_TOKEN` (smoked translucent
   * interior preserving vivid chroma so the 360-degree pure-white luminous rim pops cleanly on
   * `#F7F7F7`/`#FFFFFF`), while dark-backdrop values follow `Glass_Common_Medium_Bold_Dark` /
   * `Glass_Common_Small_Thin` (luminous crystal body + bright directional specular edge on `#000000`).
   */
  fun fill(out: FloatArray, radiusPx: Float, darkIntensity: Float) {
    require(out.size == HYPEROS_GLASS_PARAM_COUNT) {
      "HyperOS glass shader requires $HYPEROS_GLASS_PARAM_COUNT floats, got ${out.size}"
    }
    val lightBg = if (darkIntensity.isFinite()) darkIntensity.coerceIn(0f, 1f) else 0f
    val r = if (radiusPx.isFinite()) radiusPx.coerceIn(2f, 48f) else 8f

    // Backdrop blend curve calibrated for airy neutral soft-light glass on light/colorful scenes
    // and restrained dark crystal on OLED dark scenes.
    out[IDX_BLEND_LUM0] = lerp(0.50f, 0.45f, lightBg)
    out[IDX_BLEND_LUM1] = lerp(1.00f, 1.35f, lightBg)
    out[IDX_BLEND_LUM2] = lerp(0.00f, 0.30f, lightBg)
    out[IDX_BLEND_LUM3] = lerp(1.00f, 0.85f, lightBg)
    out[IDX_BLEND_LUM_AMOUNT] = lerp(0.22f, 0.24f, lightBg)
    out[IDX_BLEND_SATURATION] = lerp(2.00f, 1.65f, lightBg)
    out[IDX_BLEND_BRIGHTNESS] = lerp(0.16f, 0.06f, lightBg)
    out[IDX_BLEND_DARKER] = lerp(0.06f, 0.20f, lightBg)
    out[IDX_BLEND_DARKER_RANGE0] = 0.60f
    out[IDX_BLEND_DARKER_RANGE1] = lerp(0.90f, 1.00f, lightBg)

    // Soft-light inner body:
    // - Dark backdrop (`lightBg = 0`): clean neutral crystal `[0.96, 0.96, 0.98, 0.20]` so the
    //   interior stays sleek (~L=52) while letting the specular rim pop at ~2x contrast.
    // - Light backdrop (`lightBg = 1`): airy neutral veil `[0.18, 0.18, 0.19, 0.14]` (zero violet
    //   cast; ~L=165 over #F7F7F7 matching native Volume Pill, preserving vivid Bilibili pastels).
    out[IDX_INNER_BOTTOM] = 0.03f
    out[IDX_INNER_R] = lerp(0.96f, 0.18f, lightBg)
    out[IDX_INNER_G] = lerp(0.96f, 0.18f, lightBg)
    out[IDX_INNER_B] = lerp(0.98f, 0.19f, lightBg)
    out[IDX_INNER_A] = lerp(0.20f, 0.14f, lightBg)
    out[IDX_INNER_COLOR_WHITE] = lerp(0.24f, 0.34f, lightBg)
    out[IDX_INNER_COLOR_MIX] = lerp(0.30f, 0.26f, lightBg)
    out[IDX_INNER_COLOR_POW] = lerp(1.10f, 1.05f, lightBg)
    out[IDX_INNER_ALPHA] = 1.00f

    // Pill-calibrated SDF shoulder and optical lens depth for a ~17px capsule:
    // tighter `shape.edge` + softer `edgePow` keeps a crisp, luminous 3-4px rim around the full
    // perimeter instead of smearing across the center.
    out[IDX_SHAPE_EDGE] = (r * 1.55f).coerceIn(10f, 32f)
    out[IDX_SHAPE_EDGE_POW] = 2.40f
    out[IDX_SHAPE_THICKNESS] = (r * 4.2f).coerceIn(28f, 72f)
    out[IDX_SHAPE_REFLECT_OFFSET] = (r * 48f).coerceIn(220f, 560f)

    // 360-degree luminous soft-light rim tuned for a wide 23:1 horizontal capsule.
    // Tilting the unit upper-left key light to (-0.32, 0.78, -0.54) gives positive dot(N, L)
    // along the entire straight top/bottom shaft as well as the curved end caps, preventing a
    // matte center shaft paired with over-bright corner spikes.
    out[IDX_REFLECT_LIGHTEN] = lerp(1.42f, 1.48f, lightBg)
    out[IDX_REFLECT_STRENGTH] = 1.00f
    out[IDX_DIR_X] = -0.32f
    out[IDX_DIR_Y] = 0.78f
    out[IDX_DIR_Z] = -0.54f
    out[IDX_DIR_INTENSITY] = lerp(2.65f, 2.25f, lightBg)
    out[IDX_DIR_OPPOSITE_INTENSITY] = lerp(1.90f, 1.60f, lightBg)
    out[IDX_DIR_ANGLE_RANGE] = 1.90f
    out[IDX_DIR_EDGE_POW] = 0.90f

    // Authentic HyperOS 4 Bionics glass index of refraction & transmitted color vibrancy.
    out[IDX_REFRACT_IOR] = 3.80f
    out[IDX_BLUR_BG_SATURATION] = lerp(2.00f, 1.90f, lightBg)
    out[IDX_BLUR_BG_BRIGHTNESS] = 0.00f
    out[IDX_BLUR_BG_BURN] = 0.00f
    out[IDX_BLUR_BG_UNSHADE] = 0.00f

    // No static press-ring mask on the resting gesture handle.
    out[IDX_MASK_PRESS_FALL] = 0.00f
    out[IDX_MASK_PRESS_STRENGTH] = 0.00f
    out[IDX_MASK_PRESS_PEAK] = 0.00f
    out[IDX_MASK_RING0] = 0.00f
    out[IDX_MASK_RING1] = 0.00f
  }

  private fun lerp(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction
}
