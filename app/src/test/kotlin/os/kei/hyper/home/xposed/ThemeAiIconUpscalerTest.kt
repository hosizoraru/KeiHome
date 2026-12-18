package os.kei.hyper.home.xposed

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAiIconUpscalerTest {

  private fun solidFloatRgbBuffer(size: Int, r: Float, g: Float, b: Float): ByteBuffer {
    val buffer = ByteBuffer.allocateDirect(size * size * 12).order(ByteOrder.nativeOrder())
    repeat(size * size) {
      buffer.putFloat(r)
      buffer.putFloat(g)
      buffer.putFloat(b)
    }
    buffer.rewind()
    return buffer
  }

  @Test
  fun downscaleFloatRgbLinear_preservesExactRgbOrderWithoutOemGbSwap() {
    val red = ThemeAiIconUpscaler.downscaleFloatRgbLinear(solidFloatRgbBuffer(8, 1f, 0f, 0f), 8, 4)
    val green = ThemeAiIconUpscaler.downscaleFloatRgbLinear(solidFloatRgbBuffer(8, 0f, 1f, 0f), 8, 4)
    val blue = ThemeAiIconUpscaler.downscaleFloatRgbLinear(solidFloatRgbBuffer(8, 0f, 0f, 1f), 8, 4)

    assertEquals(16, red.size)
    assertEquals(0xFFFF0000.toInt(), red[0])
    assertEquals(0xFF00FF00.toInt(), green[0])
    assertEquals(0xFF0000FF.toInt(), blue[0])
  }

  @Test
  fun downscaleFloatRgbLinear_usesLinearLightAveragingAndArbitraryFractionalScale() {
    // 4x4 checkerboard of pure white (1,1,1) and pure black (0,0,0) downscaled to 1x1:
    // Linear-light average = 0.5 -> sRGB ~= 0.7353 -> byte 188 (not naive sRGB 128).
    val checker = ByteBuffer.allocateDirect(4 * 4 * 12).order(ByteOrder.nativeOrder())
    for (y in 0 until 4) {
      for (x in 0 until 4) {
        val v = if ((x + y) % 2 == 0) 1f else 0f
        checker.putFloat(v)
        checker.putFloat(v)
        checker.putFloat(v)
      }
    }
    checker.rewind()
    val single = ThemeAiIconUpscaler.downscaleFloatRgbLinear(checker, 4, 1)
    assertEquals(1, single.size)
    val r = (single[0] ushr 16) and 0xFF
    val g = (single[0] ushr 8) and 0xFF
    val b = single[0] and 0xFF
    assertEquals(r, g)
    assertEquals(g, b)
    assertTrue("Expected linear-light sRGB mid-gray ~188, got $r", r in 185..191)

    // Fractional scale matching real 768 -> 268 ratio (scaled down to 16 -> 5 for speed).
    val fractional = ThemeAiIconUpscaler.downscaleFloatRgbLinear(
      solidFloatRgbBuffer(16, 0.25f, 0.5f, 0.75f),
      16,
      5,
    )
    assertEquals(25, fractional.size)
    for (argb in fractional) {
      assertEquals(0xFF, (argb ushr 24) and 0xFF)
      assertTrue(((argb ushr 16) and 0xFF) in 62..66)
      assertTrue(((argb ushr 8) and 0xFF) in 126..130)
      assertTrue((argb and 0xFF) in 189..193)
    }
  }
}
