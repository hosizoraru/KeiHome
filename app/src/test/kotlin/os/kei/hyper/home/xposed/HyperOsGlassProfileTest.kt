package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HyperOsGlassProfileTest {
  @Test fun renderModeHonorsAccessibilityBlurAndDeviceCapabilities() {
    assertEquals(
      GestureGlassRenderMode.STOCK,
      resolveGestureGlassMode(
        glassEnabled = false,
        hardwareAccelerated = true,
        crossWindowBlurEnabled = true,
        highTextContrastEnabled = false,
        softMaterialStyleEnabled = true,
        nativeGlassSupported = true,
        isEmulator = false,
      ),
    )
    assertEquals(
      GestureGlassRenderMode.STOCK,
      resolveGestureGlassMode(
        glassEnabled = true,
        hardwareAccelerated = true,
        crossWindowBlurEnabled = false,
        highTextContrastEnabled = false,
        softMaterialStyleEnabled = true,
        nativeGlassSupported = true,
        isEmulator = false,
      ),
    )
    assertEquals(
      GestureGlassRenderMode.STOCK,
      resolveGestureGlassMode(
        glassEnabled = true,
        hardwareAccelerated = true,
        crossWindowBlurEnabled = true,
        highTextContrastEnabled = true,
        softMaterialStyleEnabled = true,
        nativeGlassSupported = true,
        isEmulator = false,
      ),
    )
    assertEquals(
      GestureGlassRenderMode.FALLBACK_BLUR,
      resolveGestureGlassMode(
        glassEnabled = true,
        hardwareAccelerated = true,
        crossWindowBlurEnabled = true,
        highTextContrastEnabled = false,
        softMaterialStyleEnabled = false,
        nativeGlassSupported = true,
        isEmulator = false,
      ),
    )
    assertEquals(
      GestureGlassRenderMode.FALLBACK_BLUR,
      resolveGestureGlassMode(
        glassEnabled = true,
        hardwareAccelerated = true,
        crossWindowBlurEnabled = true,
        highTextContrastEnabled = false,
        softMaterialStyleEnabled = true,
        nativeGlassSupported = true,
        isEmulator = true,
      ),
    )
    assertEquals(
      GestureGlassRenderMode.HYPEROS_GLASS,
      resolveGestureGlassMode(
        glassEnabled = true,
        hardwareAccelerated = true,
        crossWindowBlurEnabled = true,
        highTextContrastEnabled = false,
        softMaterialStyleEnabled = true,
        nativeGlassSupported = true,
        isEmulator = false,
      ),
    )
  }

  @Test fun profileProduces42FiniteHyperOsGlassParameters() {
    for (radius in listOf(-5f, 0f, Float.NaN, 4f, 7.25f, 8.5f, 20f, 120f)) {
      for (dark in listOf(-1f, 0f, 0.5f, 1f, 2f, Float.NaN)) {
        val params = HyperOsGlassProfile.create(radius, dark)
        assertEquals(HYPEROS_GLASS_PARAM_COUNT, params.size)
        assertTrue("All 42 parameters must be finite", params.all(Float::isFinite))
        assertTrue(params[HyperOsGlassProfile.IDX_REFRACT_IOR] >= 3.0f)
        assertTrue(params[HyperOsGlassProfile.IDX_SHAPE_EDGE] in 4.8f..15f)
        assertTrue(params[HyperOsGlassProfile.IDX_SHAPE_THICKNESS] in 18f..46f)
        assertTrue(params[HyperOsGlassProfile.IDX_SHAPE_REFLECT_OFFSET] in 18f..52f)
        assertEquals(0.0f, params[HyperOsGlassProfile.IDX_BLEND_DARKER], 0.0001f)
        assertEquals(0.0f, params[HyperOsGlassProfile.IDX_INNER_BOTTOM], 0.0001f)
        assertEquals(0.0f, params[HyperOsGlassProfile.IDX_BLUR_BG_SATURATION], 0.0001f)
        assertEquals(1.0f, params[HyperOsGlassProfile.IDX_INNER_ALPHA], 0.0001f)
        assertEquals(1.0f, params[HyperOsGlassProfile.IDX_BLUR_BG_BURN], 0.0001f)
      }
    }
  }

  @Test fun profileMatchesCrystalSoftLightShadowAndFresnelRimContract() {
    val onDarkBg = HyperOsGlassProfile.create(radiusPx = 7.25f, darkIntensity = 0f)
    val onMidBg = HyperOsGlassProfile.create(radiusPx = 7.25f, darkIntensity = 0.5f)
    val onLightBg = HyperOsGlassProfile.create(radiusPx = 7.25f, darkIntensity = 1f)

    assertTrue(
      "Light backgrounds use luminous crystal inner tint (>= 0.85), never muddy dark gray",
      onLightBg[HyperOsGlassProfile.IDX_INNER_R] >= 0.85f &&
        onLightBg[HyperOsGlassProfile.IDX_INNER_R] > onDarkBg[HyperOsGlassProfile.IDX_INNER_R],
    )
    assertTrue(
      "Moderate saturation avoids dark-cobalt chroma crush over colorful wallpapers",
      onDarkBg[HyperOsGlassProfile.IDX_BLEND_SATURATION] in 1.15f..1.65f &&
        onLightBg[HyperOsGlassProfile.IDX_BLEND_SATURATION] in 1.15f..1.65f,
    )
    assertEquals(
      (onDarkBg[HyperOsGlassProfile.IDX_DIR_INTENSITY] + onLightBg[HyperOsGlassProfile.IDX_DIR_INTENSITY]) * 0.5f,
      onMidBg[HyperOsGlassProfile.IDX_DIR_INTENSITY],
      0.001f,
    )

    val radii = HyperOsGlassProfile.radii()
    assertEquals(0, radii.bgBlurPx)
    assertEquals("Zero smallBlur feeds native-res PassBlur directly into uvToRefractLens", 0, radii.smallBlurPx)
    assertTrue("Localized bigBlur avoids distant border pulls", radii.bigBlurPx in 10..24)
    assertEquals(1.0f, HyperOsGlassProfile.PASS_TEXTURE_SCALE, 0.0001f)

    // Analytic AGSL 360-degree ambient contact shadow contract.
    val shadowLight = HyperOsGlassProfile.shadow(density = 3.25f, darkIntensity = 1f)
    val shadowDark = HyperOsGlassProfile.shadow(density = 3.25f, darkIntensity = 0f)
    assertTrue("Light glass enables silky ambient contact shadow", shadowLight.enabled)
    assertTrue(shadowLight.contactAlpha in 0.03f..0.09f)
    assertTrue(shadowLight.dropAlpha in 0.04f..0.11f)
    assertTrue("Max shadow alpha stays airy without bruising wallpapers", shadowLight.maxAlpha <= 0.15f)
    assertTrue(shadowLight.padTopPx > 0 && shadowLight.padBottomPx > shadowLight.padTopPx)
    assertFalse("Dark OLED disables outer drop shadow", shadowDark.enabled)
    assertEquals(0f, shadowDark.maxAlpha, 0.0001f)

    // Continuous 360-degree feathered Fresnel specular rim contract.
    val rimLight = HyperOsGlassProfile.rim(density = 3.25f, darkIntensity = 1f)
    val rimDark = HyperOsGlassProfile.rim(density = 3.25f, darkIntensity = 0f)
    assertTrue("360-degree angular floor keeps semicircular caps lit", rimDark.angularFloor >= 0.40f)
    assertTrue(rimLight.angularFloor >= 0.45f)
    assertTrue(rimLight.crestAlpha > rimDark.crestAlpha)
    assertTrue("Inner Fresnel feather stays tight on both Dark & Light to avoid frosted haze",
      rimDark.bloomSigmaPx in 1.5f..2.5f && rimLight.bloomSigmaPx in 1.5f..2.6f)
    assertTrue("Inner Fresnel feather exceeds crest width", rimDark.bloomSigmaPx > rimDark.crestSigmaPx * 1.5f)
    assertTrue("Dark OLED straight rim stays harmonized with dark floating glass bar", rimDark.crestAlpha in 0.25f..0.45f)
    assertTrue("Light mode bloom stays crisp without veiling colorful art", rimLight.bloomAlpha <= 0.18f)
    assertTrue(rimDark.cylSheenAlpha > 0f && rimLight.cylSheenAlpha > 0f)

    // Outline radius stays >= 1.25px below half-height so HWUI routes onto supercircle_sdf.
    val safe17 = HyperOsGlassProfile.resolveCapsuleOutlineRadius(390, 17, 8.5f)
    assertEquals(7.25f, safe17, 0.001f)
    assertTrue(8.5f - safe17 > 1.0f)
    assertEquals(4.0f, HyperOsGlassProfile.resolveCapsuleOutlineRadius(390, 17, 4.0f), 0.001f)
    assertEquals(0f, HyperOsGlassProfile.resolveCapsuleOutlineRadius(0, 17, 8.5f), 0.001f)
  }

  @Test fun plainGesturePaintPreservesEndpointsAndImprovesMidAlphaContrast() {
    assertEquals(0x00000000, plainGesturePaint(0x00000000))
    assertEquals(0xFFFFFFFF.toInt(), plainGesturePaint(0xFFFFFFFF.toInt()))
    assertEquals(0x80FF0000.toInt(), plainGesturePaint(0x80FF0000.toInt()))
    val adjusted = plainGesturePaint(0x80FFFFFF.toInt())
    assertTrue((adjusted ushr 24) > 0x80)
  }
}
