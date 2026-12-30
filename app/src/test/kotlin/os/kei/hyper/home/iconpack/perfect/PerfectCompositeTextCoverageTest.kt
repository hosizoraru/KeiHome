package os.kei.hyper.home.iconpack.perfect

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class PerfectCompositeTextCoverageTest {
  @Test fun removesMatteFromColoredFringeAndNeutralizesOnlyTheProvenGlyphRim() {
    val f = fixture()
    val result = requireNotNull(f.render())
    assertEquals("Opaque gray rim is solid glyph coverage, not an inverted gray outline",
      0xffecf0f5.toInt(), result[16 * W + 10])
    assertEquals(0xffecf0f5.toInt(), result[20 * W + 12])
    assertEquals("Date edge uses the separately supplied alpha exactly once",
      mix(f.night[20 * W + 9], 0xffecf0f5.toInt(), 128), result[20 * W + 9])
    assertEquals(0xff3482ff.toInt(), result[5 * W + 12])
    val fringe = result[5 * W + 10]
    val expected = mix(f.night[5 * W + 10], 0xff3482ff.toInt(), 64)
    assertTrue("Blue antialias must not retain the white matte", channels(fringe).zip(channels(expected))
      .all { (a, b) -> kotlin.math.abs(a - b) <= 1 })
    assertTrue("White fragments have no place on the blue fringe", channels(fringe)[0] <= 44)
    assertEquals("Uncovered plate", f.night[0], result[0])
  }

  @Test fun rejectsColoredForegroundAndInteriorShadingInsteadOfFlatteningArtwork() {
    fixture().also {
      it.foreground[20 * W + 12] = 0xff203080.toInt()
      it.flat[20 * W + 12] = it.foreground[20 * W + 12]
      assertNull(it.render())
    }
    fixture().also {
      it.foreground[20 * W + 12] = gray(64)
      it.flat[20 * W + 12] = gray(64)
      assertNull("Gray shading inside the solid glyph is not antialias", it.render())
    }
  }

  @Test fun rejectsUnexplainedResidualAndDifferentSourcePlate() {
    fixture().also {
      it.flat[5 * W + 10] = 0xffe0c080.toInt()
      assertNull(it.render())
    }
    fixture().also {
      it.background[20 * W + 12] = gray(140)
      assertNull(it.render())
    }
    fixture().also {
      it.flat[20 * W + 12] = gray(50)
      assertNull("The independent date foreground must explain the source flat", it.render())
    }
  }

  @Test fun cancellationNeverChangesSourceArrays() {
    val f = fixture()
    val copies = listOf(f.flat, f.background, f.foreground, f.night).map { it.clone() }
    try {
      PerfectCompositeTextCoverage.night(f.flat, f.background, f.foreground, f.night, W, W) {
        throw CancellationException()
      }
      fail("Cancellation must propagate")
    } catch (_: CancellationException) { }
    listOf(f.flat, f.background, f.foreground, f.night).zip(copies).forEach { (a, b) ->
      assertArrayEquals(b, a)
    }
  }

  private data class Fixture(
    val flat: IntArray, val background: IntArray, val foreground: IntArray, val night: IntArray,
  ) {
    fun render() = PerfectCompositeTextCoverage.night(flat, background, foreground, night, W, W) {}
  }

  private fun fixture(): Fixture {
    val background = IntArray(W * W) { gray(240 - it / W / 2) }
    val foreground = IntArray(W * W)
    for (y in 16..25) for (x in 10..15) foreground[y * W + x] = gray(if (y == 16) 64 else 0)
    for (y in 17..24) foreground[y * W + 9] = 0x80000000.toInt()
    val flat = IntArray(W * W) { mix(background[it], foreground[it], foreground[it] ushr 24) }
    for (y in 4..7) for (x in 10..17) {
      flat[y * W + x] = mix(background[y * W + x], 0xff3482ff.toInt(),
        when (x) { 10 -> 64; 17 -> 128; else -> 255 })
    }
    return Fixture(flat, background, foreground, IntArray(W * W) { gray(40 - it / W / 2) })
  }

  private fun mix(background: Int, ink: Int, alpha: Int): Int {
    val channels = channels(background).zip(channels(ink)).map { (b, f) ->
      (b * (255 - alpha) + f * alpha + 127) / 255
    }
    return (255 shl 24) or (channels[0] shl 16) or (channels[1] shl 8) or channels[2]
  }

  private fun gray(value: Int) = (255 shl 24) or (value shl 16) or (value shl 8) or value
  private fun channels(pixel: Int) = listOf(pixel ushr 16 and 255, pixel ushr 8 and 255, pixel and 255)
  private companion object { const val W = 32 }
}
