package os.kei.hyper.home.iconpack

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import os.kei.hyper.home.iconpack.ColorOsFlatArtworkGeometry.FlatKind

class ColorOsFlatArtworkGeometryTest {
  private val opaqueGreen = 0xFF26A69A.toInt()
  private val shadow = 0x55000000

  @Test fun detectsLegacyPaddedRoundedSquareLikeLogcatReader() {
    // 192x192 with 152x152 (79.2%) rounded square + outer semi-transparent drop shadow.
    val size = 192
    val pixels = IntArray(size * size)
    for (y in 16 until 176) {
      for (x in 16 until 176) {
        val inCore = x in 20..171 && y in 20..171
        if (inCore) {
          val dx = maxOf(0, 32 - x, x - 159)
          val dy = maxOf(0, 32 - y, y - 159)
          if (hypot(dx.toDouble(), dy.toDouble()) <= 12.5) {
            pixels[y * size + x] = opaqueGreen
          } else {
            pixels[y * size + x] = shadow
          }
        } else {
          pixels[y * size + x] = shadow
        }
      }
    }
    val result = ColorOsFlatArtworkGeometry.classify(pixels, size, size)
    assertEquals(FlatKind.PRESHAPED_PLATE, result.kind)
    val plate = requireNotNull(result.plateBounds)
    assertEquals(20, plate.left)
    assertEquals(20, plate.top)
    assertEquals(172, plate.right)
    assertEquals(172, plate.bottom)

    val expanded = ColorOsFlatArtworkGeometry.expandedBounds(plate, 0, 0, 192, 192)
    assertEquals(-25, expanded.left)
    assertEquals(-25, expanded.top)
    assertEquals(217, expanded.right)
    assertEquals(217, expanded.bottom)
  }

  @Test fun detectsMiui168DpSquircleWith6DpTransparentRim() {
    // Mirrors com.xiaomi.macro / com.lbe.security.miui / com.miui.securityadd (6..162 in 168x168).
    val size = 168
    val pixels = IntArray(size * size)
    val center = 83.5
    val half = 78.0
    for (y in 0 until size) {
      for (x in 0 until size) {
        val nx = abs(x - center) / half
        val ny = abs(y - center) / half
        // Superellipse n=5 approximates HyperOS/MIUI squircle (fill ~0.95).
        if (nx.pow(5.0) + ny.pow(5.0) <= 1.0) {
          pixels[y * size + x] = opaqueGreen
        }
      }
    }
    val result = ColorOsFlatArtworkGeometry.classify(pixels, size, size)
    assertEquals(FlatKind.PRESHAPED_PLATE, result.kind)
    assertNotNull(result.plateBounds)
  }

  @Test fun keepsCircleHexagonTiltedSquareAndSmallGlyphOnTransparentGlyphPath() {
    val size = 192

    // 1. Circle (fill = pi/4 ~ 0.785)
    val circle = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) {
      if (hypot(x - 95.5, y - 95.5) <= 84.0) circle[y * size + x] = opaqueGreen
    }
    assertEquals(FlatKind.TRANSPARENT_GLYPH, ColorOsFlatArtworkGeometry.classify(circle, size, size).kind)
    assertNull(ColorOsFlatArtworkGeometry.detectPreshapedPlate(circle, size, size))

    // 2. Regular pointy-top hexagon (fill ~ 0.75)
    val hex = IntArray(size * size)
    val r = 84.0
    for (y in 0 until size) for (x in 0 until size) {
      val dx = abs(x - 95.5)
      val dy = abs(y - 95.5)
      if (dx <= r * 0.8660254 && dy + dx / 1.7320508 <= r) hex[y * size + x] = opaqueGreen
    }
    assertEquals(FlatKind.TRANSPARENT_GLYPH, ColorOsFlatArtworkGeometry.classify(hex, size, size).kind)

    // 3. Diamond / 45-degree rotated square (fill = 0.50)
    val diamond = IntArray(size * size)
    for (y in 0 until size) for (x in 0 until size) {
      if (abs(x - 95.5) + abs(y - 95.5) <= 84.0) diamond[y * size + x] = opaqueGreen
    }
    assertEquals(FlatKind.TRANSPARENT_GLYPH, ColorOsFlatArtworkGeometry.classify(diamond, size, size).kind)

    // 4. Small centered square below 75% canvas share (preserves ColorOsFallbackRendererTest 44/60=73.3%)
    val small = IntArray(60 * 60)
    for (y in 8 until 52) for (x in 8 until 52) small[y * 60 + x] = opaqueGreen
    assertEquals(FlatKind.TRANSPARENT_GLYPH, ColorOsFlatArtworkGeometry.classify(small, 60, 60).kind)
  }

  @Test fun opaqueFullSquareRemainsOpaqueFull() {
    val size = 60
    val pixels = IntArray(size * size) { opaqueGreen }
    assertEquals(FlatKind.OPAQUE_FULL, ColorOsFlatArtworkGeometry.classify(pixels, size, size).kind)
  }
}
