package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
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
    for (radius in listOf(-5f, 0f, Float.NaN, 4f, 8.5f, 20f, 120f)) {
      for (dark in listOf(-1f, 0f, 0.5f, 1f, 2f, Float.NaN)) {
        val params = HyperOsGlassProfile.create(radius, dark)
        assertEquals(HYPEROS_GLASS_PARAM_COUNT, params.size)
        assertTrue("All 42 parameters must be finite", params.all(Float::isFinite))
        assertTrue(params[HyperOsGlassProfile.IDX_REFRACT_IOR] >= 3.0f)
        assertTrue(params[HyperOsGlassProfile.IDX_SHAPE_EDGE] in 10f..32f)
        assertTrue(params[HyperOsGlassProfile.IDX_SHAPE_THICKNESS] in 28f..72f)
        assertTrue(params[HyperOsGlassProfile.IDX_SHAPE_REFLECT_OFFSET] in 220f..560f)
        assertEquals(1.0f, params[HyperOsGlassProfile.IDX_INNER_ALPHA], 0.0001f)
      }
    }
  }

  @Test fun profileAdaptsLuminanceInnerTintAndRimLightAcrossDarkAndLightBackdrops() {
    val onDarkBg = HyperOsGlassProfile.create(radiusPx = 8.5f, darkIntensity = 0f)
    val onMidBg = HyperOsGlassProfile.create(radiusPx = 8.5f, darkIntensity = 0.5f)
    val onLightBg = HyperOsGlassProfile.create(radiusPx = 8.5f, darkIntensity = 1f)

    assertTrue(
      "Dark backgrounds receive brighter specular key light for contrast on OLED black",
      onDarkBg[HyperOsGlassProfile.IDX_DIR_INTENSITY] > onLightBg[HyperOsGlassProfile.IDX_DIR_INTENSITY],
    )
    assertTrue(
      "Light backgrounds use lighter neutral tint so white rim stands out cleanly",
      onLightBg[HyperOsGlassProfile.IDX_INNER_R] < onDarkBg[HyperOsGlassProfile.IDX_INNER_R],
    )
    assertTrue(
      "Light backgrounds apply stronger bright-backdrop grounding",
      onLightBg[HyperOsGlassProfile.IDX_BLEND_DARKER] > onDarkBg[HyperOsGlassProfile.IDX_BLEND_DARKER],
    )
    assertEquals(
      (onDarkBg[HyperOsGlassProfile.IDX_DIR_INTENSITY] + onLightBg[HyperOsGlassProfile.IDX_DIR_INTENSITY]) * 0.5f,
      onMidBg[HyperOsGlassProfile.IDX_DIR_INTENSITY],
      0.001f,
    )
    val radii = HyperOsGlassProfile.radii()
    assertTrue(radii.bgBlurPx in 24..100)
    assertTrue(radii.smallBlurPx in 10..40)
    assertTrue(radii.bigBlurPx >= 150)
    assertTrue(HyperOsGlassProfile.PASS_TEXTURE_SCALE in 0.4f..1.0f)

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
