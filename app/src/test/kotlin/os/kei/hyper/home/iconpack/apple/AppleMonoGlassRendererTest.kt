package os.kei.hyper.home.iconpack.apple

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppleMonoGlassRendererTest {
  private fun syntheticIcon(size: Int, plateRgb: Int, glyphRgb: Int): IntArray {
    return IntArray(size * size) { idx ->
      val x = idx % size
      val y = idx / size
      val inGlyph = x in (size / 4) until (size * 3 / 4) && y in (size / 4) until (size * 3 / 4) &&
        !(x in (size * 3 / 8) until (size * 5 / 8) && y in (size * 3 / 8) until (size * 5 / 8))
      (0xFF shl 24) or (if (inGlyph) glyphRgb else plateRgb)
    }
  }

  private fun avgLuma(pixels: IntArray): Double {
    var sum = 0.0
    var count = 0
    for (c in pixels) {
      if ((c ushr 24) > 128) {
        sum += (0.2126 * ((c ushr 16) and 255) + 0.7152 * ((c ushr 8) and 255) + 0.0722 * (c and 255))
        count++
      }
    }
    return if (count == 0) 0.0 else sum / count
  }

  @Test fun dualAppearanceExtractionIsolatesGlyphFromLightAndDarkPlates() {
    val size = 64
    val light = syntheticIcon(size, plateRgb = 0xFFFFFF, glyphRgb = 0xE83E8C)
    val dark = syntheticIcon(size, plateRgb = 0x1C1C1E, glyphRgb = 0xFF5CA8)

    val model = AppleMonoGlassRenderer.extractForeground(light, dark, size, roundedCorners = true)
    // Glyph frame pixel (x=20, y=20) should have high foreground alpha; center hole (x=32, y=32) & plate (x=8, y=32) low.
    val onGlyph = model.fgAlpha[20 * size + 20]
    val inHole = model.fgAlpha[32 * size + 32]
    val onPlate = model.fgAlpha[32 * size + 8]
    assertTrue("Expected strong foreground on glyph, got $onGlyph", onGlyph > 0.75f)
    assertTrue("Expected low foreground in hole, got $inHole", inHole < 0.15f)
    assertTrue("Expected low foreground on plate, got $onPlate", onPlate < 0.15f)
  }

  @Test fun liquidGlassRendersDistinctLightAndDarkFrostedPlatesWithTransparentCorners() {
    val size = 64
    val light = syntheticIcon(size, plateRgb = 0xFFFFFF, glyphRgb = 0x007AFF)
    val dark = syntheticIcon(size, plateRgb = 0x1A1A1D, glyphRgb = 0x3399FF)

    val glassLight = AppleMonoGlassRenderer.renderPixels(light, dark, size, AppleIconStyle.LIQUID_GLASS, darkAppearance = false)
    val glassDark = AppleMonoGlassRenderer.renderPixels(light, dark, size, AppleIconStyle.LIQUID_GLASS, darkAppearance = true)

    assertEquals(size * size, glassLight.size)
    assertEquals(size * size, glassDark.size)
    assertFalse(glassLight.contentEquals(glassDark))
    // Outer corners of rounded squircle must be transparent.
    assertEquals(0, glassLight[0] ushr 24)
    assertEquals(0, glassDark[0] ushr 24)
    // Light Liquid Glass must be significantly brighter than Dark Liquid Glass.
    assertTrue("Light glass (${avgLuma(glassLight)}) should be brighter than dark glass (${avgLuma(glassDark)})",
      avgLuma(glassLight) > avgLuma(glassDark) + 70.0)
    // Translucent glass plate (not fully opaque 255 on bare plate area).
    val plateAlphaLight = glassLight[32 * size + 10] ushr 24
    assertTrue("Expected translucent glass plate alpha in 180..245, got $plateAlphaLight",
      plateAlphaLight in 180..245)
  }

  @Test fun monochromeStyleAndMonetMaskWorkWithSingleImageFallback() {
    val size = 64
    val lightOnly = syntheticIcon(size, plateRgb = 0x07C160, glyphRgb = 0xFFFFFF)

    val monoLight = AppleMonoGlassRenderer.renderPixels(lightOnly, null, size, AppleIconStyle.MONOCHROME, darkAppearance = false)
    val monoDark = AppleMonoGlassRenderer.renderPixels(lightOnly, null, size, AppleIconStyle.MONOCHROME, darkAppearance = true)
    val mask = AppleMonoGlassRenderer.extractMonochromeMask(lightOnly, null, size)

    assertTrue(avgLuma(monoLight) > avgLuma(monoDark) + 100.0)
    val glyphMaskAlpha = mask[20 * size + 20] ushr 24
    val plateMaskAlpha = mask[32 * size + 10] ushr 24
    assertTrue("Expected high Monet mask alpha on glyph ($glyphMaskAlpha) vs plate ($plateMaskAlpha)",
      glyphMaskAlpha > 180 && plateMaskAlpha < 40)
  }
}
