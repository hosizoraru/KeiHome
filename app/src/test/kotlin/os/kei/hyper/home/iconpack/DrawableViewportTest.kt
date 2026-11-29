package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class DrawableViewportTest {
  @Test fun mishareHighDensityLayerViewportFitsTargetBoundsWithoutOverflow() {
    // At 520 dpi (3.25x), MiShare's 108dp/94dp <layer-list> has 351px intrinsic size.
    val exportTransform = requireNotNull(DrawableViewport.fitTransform(351, 351, 0, 0, 192, 192))
    assertEquals(192f / 351f, exportTransform.scale, 1e-6f)
    assertEquals(0f, exportTransform.dx, 1e-4f)
    assertEquals(0f, exportTransform.dy, 1e-4f)

    // Probe / hasNativeDayNight at 64px must also shrink the full 351px authored viewport.
    val probeTransform = requireNotNull(DrawableViewport.fitTransform(351, 351, 0, 0, 64, 64))
    assertEquals(64f / 351f, probeTransform.scale, 1e-6f)
    assertEquals(0f, probeTransform.dx, 1e-4f)
    assertEquals(0f, probeTransform.dy, 1e-4f)
  }

  @Test fun insetAndExpandedAdaptiveBoundsPreserveOffsetAndCentering() {
    // Material style inset rect: extent = ceil(192 * 0.8375) = 161, offset = 15.
    val material = requireNotNull(DrawableViewport.fitTransform(351, 351, 15, 15, 161, 161))
    assertEquals(161f / 351f, material.scale, 1e-6f)
    assertEquals(15f, material.dx, 1e-4f)
    assertEquals(15f, material.dy, 1e-4f)

    // Expanded adaptive child bounds (negative origin): [-48, -48, 240, 240] (288x288).
    val adaptive = requireNotNull(DrawableViewport.fitTransform(351, 351, -48, -48, 288, 288))
    assertEquals(288f / 351f, adaptive.scale, 1e-6f)
    assertEquals(-48f, adaptive.dx, 1e-4f)
    assertEquals(-48f, adaptive.dy, 1e-4f)
  }

  @Test fun nonSquareIntrinsicArtworkCentersAspectPreservingInsideTargetBounds() {
    val wide = requireNotNull(DrawableViewport.fitTransform(200, 100, 10, 20, 100, 100))
    assertEquals(0.5f, wide.scale, 1e-6f)
    assertEquals(10f, wide.dx, 1e-4f)
    assertEquals(45f, wide.dy, 1e-4f)

    val tall = requireNotNull(DrawableViewport.fitTransform(100, 200, 10, 20, 100, 100))
    assertEquals(0.5f, tall.scale, 1e-6f)
    assertEquals(35f, tall.dx, 1e-4f)
    assertEquals(20f, tall.dy, 1e-4f)
  }

  @Test fun invalidIntrinsicOrTargetDimensionsReturnNull() {
    assertNull(DrawableViewport.fitTransform(-1, 108, 0, 0, 192, 192))
    assertNull(DrawableViewport.fitTransform(108, 0, 0, 0, 192, 192))
    assertNull(DrawableViewport.fitTransform(108, 108, 0, 0, 0, 192))
    assertNull(DrawableViewport.fitTransform(108, 108, 0, 0, 192, -1))
    assertNotNull(DrawableViewport.fitTransform(108, 108, 0, 0, 192, 192))
  }
}
