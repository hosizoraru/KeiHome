package os.kei.hyper.home.iconpack

import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.IconPackHandoffs

class MaskEdgeStencilTest {
  private fun argb(alpha: Int, rgb: Int = 0x112233): Int = (alpha shl 24) or (rgb and 0x00FF_FFFF)

  private open class ParentState {
    @Suppress("unused")
    private val mTint: String? = "parent-tint"
  }

  private class ChildState : ParentState()

  private class PlainState {
    @Suppress("unused")
    private val unrelated: Int = 1
  }

  @Test fun opaqueMaskBuildsNullStencil() {
    val maskPixels = IntArray(16) { argb(255) }
    assertNull(MaskEdgeStencil.build(maskPixels))
  }

  @Test fun edgeStencilCapturesOnlyNonOpaquePixelsAndChecksEdges() {
    val maskPixels = IntArray(9) { index ->
      when (index) {
        0 -> argb(0)
        1 -> argb(128)
        8 -> argb(254)
        else -> argb(255)
      }
    }
    val stencil = MaskEdgeStencil.build(maskPixels)
    assertNotNull(stencil)
    stencil!!
    assertArrayEquals(intArrayOf(0, 1, 8), stencil.indices)
    assertArrayEquals(intArrayOf(0, 128, 254), stencil.alphas)

    val matching = IntArray(9) { index ->
      when (index) {
        0 -> argb(0)
        1 -> argb(128)
        8 -> argb(254)
        else -> argb(255)
      }
    }
    assertFalse(stencil.exceeds(matching))

    val exceedingEdge = matching.copyOf().apply { this[1] = argb(129) }
    assertTrue(stencil.exceeds(exceedingEdge))

    val zeroPixelExceeding = matching.copyOf().apply { this[0] = argb(1) }
    assertTrue(stencil.exceeds(zeroPixelExceeding))
  }

  @Test fun exceedsPropagatesCancellationChecks() {
    val maskPixels = IntArray(2500) { argb(10) }
    val stencil = requireNotNull(MaskEdgeStencil.build(maskPixels))
    val matching = IntArray(2500) { argb(5) }
    var calls = 0
    val marker = CancellationException("cancelled during stencil scan")
    val thrown = assertThrows(CancellationException::class.java) {
      stencil.exceeds(matching) {
        if (++calls == 2) throw marker
      }
    }
    assertEquals(marker, thrown)
  }

  @Test fun stage4CandidateSelectionSkipsPreMaskedNonNativeUnlessOverridden() {
    val candidates = linkedSetOf(
      "res/drawable-xxhdpi/a.png",
      "nightmode/res/drawable-xxhdpi/a.png",
      "fancy_icons/b/day.png",
      "fancy_icons/c/day.png",
      "res/drawable-xxhdpi/custom_override.png",
    )
    val preMasked = setOf(
      "res/drawable-xxhdpi/a.png",
      "nightmode/res/drawable-xxhdpi/a.png",
      "fancy_icons/b/day.png",
      "res/drawable-xxhdpi/custom_override.png",
    )
    val inMemory = setOf("res/drawable-xxhdpi/custom_override.png")

    assertEquals(
      candidates.toList(),
      IconPackHandoffs.selectStage4MaskCandidates(
        isNative = true,
        candidates = candidates,
        preMaskedPaths = preMasked,
        inMemoryOverlayPaths = inMemory,
      ),
    )

    assertEquals(
      listOf("fancy_icons/c/day.png", "res/drawable-xxhdpi/custom_override.png"),
      IconPackHandoffs.selectStage4MaskCandidates(
        isNative = false,
        candidates = candidates,
        preMaskedPaths = preMasked,
        inMemoryOverlayPaths = inMemory,
      ),
    )
  }

  @Test fun animatedRasterHeaderDetectionHandlesGifWebpAndStaticHeaders() {
    assertTrue(ColorOsFallbackRenderer.isAnimatedRasterHeader("GIF89a".encodeToByteArray()))
    assertTrue(ColorOsFallbackRenderer.isAnimatedRasterHeader("GIF87a".encodeToByteArray()))

    val animatedWebp = ByteArray(21).also {
      "RIFF".encodeToByteArray().copyInto(it, 0)
      "WEBPVP8X".encodeToByteArray().copyInto(it, 8)
      it[20] = 0x02
    }
    assertTrue(ColorOsFallbackRenderer.isAnimatedRasterHeader(animatedWebp))

    val staticWebp = animatedWebp.copyOf().apply { this[20] = 0x10 }
    assertFalse(ColorOsFallbackRenderer.isAnimatedRasterHeader(staticWebp))

    val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    assertFalse(ColorOsFallbackRenderer.isAnimatedRasterHeader(png))
    assertFalse(ColorOsFallbackRenderer.isAnimatedRasterHeader(ByteArray(3), 3))
  }

  @Test fun resolveTintFieldCachesSuperclassAndMissingLookups() {
    val first = ColorOsFallbackRenderer.resolveTintField(ChildState::class.java)
    val second = ColorOsFallbackRenderer.resolveTintField(ChildState::class.java)
    assertNotNull(first)
    assertEquals(first, second)
    assertEquals("parent-tint", first!!.get(ChildState()))

    assertNull(ColorOsFallbackRenderer.resolveTintField(PlainState::class.java))
    assertNull(ColorOsFallbackRenderer.resolveTintField(PlainState::class.java))
  }
}
