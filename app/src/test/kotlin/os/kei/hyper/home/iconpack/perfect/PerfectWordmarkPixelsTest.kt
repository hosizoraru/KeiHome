package os.kei.hyper.home.iconpack.perfect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PerfectWordmarkPixelsTest {
  @Test fun threeAdjacentSmallLettersDoNotEstablishATextRow() {
    val pixels = IntArray(512 * 512)
    for (offset in listOf(140, 208, 276)) {
      for (y in 220..251) for (x in offset..offset + 59) {
        if (x <= offset + 5 || y <= 225 || y >= 246) pixels[y * 512 + x] = BLACK
      }
    }
    val before = pixels.copyOf()
    PerfectWordmarkPixels.lift(pixels, IntArray(pixels.size) { DKGRAY }, 512, 512) {}
    assertTrue(before.contentEquals(pixels))
  }

  @Test fun fourAdjacentSmallLettersEstablishATextRow() {
    val pixels = IntArray(512 * 512)
    for (offset in listOf(110, 178, 246, 314)) {
      for (y in 220..251) for (x in offset..offset + 59) {
        if (x <= offset + 5 || y <= 225 || y >= 246) pixels[y * 512 + x] = BLACK
      }
    }
    val before = pixels.copyOf()
    assertTrue(PerfectWordmarkPixels.lift(
      pixels, IntArray(pixels.size) { DKGRAY }, 512, 512,
    ) {})
    for (i in pixels.indices) {
      assertEquals(if (before[i] == BLACK) 0xffecf0f5.toInt() else before[i], pixels[i])
    }
  }

  @Test fun nearbySmallDecorationDoesNotInvalidateAnExistingLargeLetterRow() {
    val pixels = IntArray(512 * 512)
    for (offset in listOf(100, 200)) {
      for (y in 200..279) for (x in offset..offset + 79) {
        if (x <= offset + 5 || y <= 205 || y >= 274) pixels[y * 512 + x] = BLACK
      }
    }
    for (y in 225..254) for (x in 300..329) {
      if (x <= 305 || y <= 230 || y >= 249) pixels[y * 512 + x] = BLACK
    }
    val before = pixels.copyOf()
    assertTrue(PerfectWordmarkPixels.lift(
      pixels, IntArray(pixels.size) { DKGRAY }, 512, 512,
    ) {})
    for (i in pixels.indices) {
      val expected = if (i % 512 < 280 && before[i] == BLACK) 0xffecf0f5.toInt() else before[i]
      assertEquals("Mixed row at $i", expected, pixels[i])
    }
  }

  @Test fun smallLetterShapesOnAnOpaqueBadgeKeepTheirBlackInk() {
    val pixels = IntArray(512 * 512)
    for (y in 200..280) for (x in 90..380) pixels[y * 512 + x] = WHITE
    for (offset in listOf(110, 160, 210, 260, 310)) {
      for (y in 220..250) for (x in offset..offset + 25) {
        if (x <= offset + 5 || y <= 225 || y >= 245) pixels[y * 512 + x] = BLACK
      }
    }
    val before = pixels.copyOf()
    PerfectWordmarkPixels.lift(pixels, IntArray(pixels.size) { DKGRAY }, 512, 512) {}
    assertTrue(before.contentEquals(pixels))
  }

  private companion object {
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    const val DKGRAY = 0xFF444444.toInt()
  }
}
