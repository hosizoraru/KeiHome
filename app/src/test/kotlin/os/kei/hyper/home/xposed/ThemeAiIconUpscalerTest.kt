package os.kei.hyper.home.xposed

import android.content.Context
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.AiHdIconProtocol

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

  private object ValidAiUtilsFixture {
    @JvmStatic fun f7l8(context: Context): Boolean = true
    @JvmStatic @Synchronized fun s(context: Context) = Unit
    @JvmStatic @Synchronized fun q(buffer: ByteBuffer): ByteBuffer = buffer
    @JvmStatic @Synchronized fun ld6() = Unit
  }

  private object MissingFeatureFixture {
    @JvmStatic @Synchronized fun s(context: Context) = Unit
    @JvmStatic @Synchronized fun q(buffer: ByteBuffer): ByteBuffer = buffer
    @JvmStatic @Synchronized fun ld6() = Unit
  }

  @Test fun absentUtilsAreProbedOncePerLoader() {
    class MissingUtilsLoader : ClassLoader() {
      var probes = 0
      override fun loadClass(name: String): Class<*> {
        probes++
        throw ClassNotFoundException(name)
      }
    }
    val first = MissingUtilsLoader()
    val second = MissingUtilsLoader()
    for (loader in listOf(first, second, first)) assertNull(ThemeAiIconUpscaler.resolveAiUtils(loader))
    assertEquals(1, first.probes)
    assertEquals(1, second.probes)
  }

  @Test fun missingFeatureProbeFailsClosed() {
    assertNull(ThemeAiIconUpscaler.resolveAiUtilsFromClass(MissingFeatureFixture::class.java))
  }

  private object AmbiguousLoadAiUtilsFixture {
    @JvmStatic fun f7l8(context: Context): Boolean = true
    @JvmStatic @Synchronized fun s(context: Context) = Unit
    @JvmStatic fun extra(context: Context) = Unit
    @JvmStatic @Synchronized fun q(buffer: ByteBuffer): ByteBuffer = buffer
    @JvmStatic @Synchronized fun ld6() = Unit
  }

  private object AmbiguousFeatureAiUtilsFixture {
    @JvmStatic fun f7l8(context: Context): Boolean = true
    @JvmStatic fun otherCheck(context: Context): Boolean = false
    @JvmStatic @Synchronized fun s(context: Context) = Unit
    @JvmStatic @Synchronized fun q(buffer: ByteBuffer): ByteBuffer = buffer
    @JvmStatic @Synchronized fun ld6() = Unit
  }

  @Test
  fun resolveAiUtilsFromClass_resolvesUniqueMethodsAndFailsClosedOnAmbiguity() {
    val resolved = ThemeAiIconUpscaler.resolveAiUtilsFromClass(ValidAiUtilsFixture::class.java)
    assertNotNull(resolved)
    assertEquals("f7l8", resolved?.isFeatureSupported?.name)
    assertEquals("s", resolved?.loadModel?.name)
    assertEquals("q", resolved?.processBuffer?.name)
    assertEquals("ld6", resolved?.releaseModel?.name)

    assertNull(ThemeAiIconUpscaler.resolveAiUtilsFromClass(AmbiguousLoadAiUtilsFixture::class.java))
    assertNull(ThemeAiIconUpscaler.resolveAiUtilsFromClass(AmbiguousFeatureAiUtilsFixture::class.java))
  }

  @Test fun unlockRequiresPositiveServiceProbe() {
    assertFalse(AiHdIconSystemRuntime.canUnlock(true, true, null))
    assertFalse(AiHdIconSystemRuntime.canUnlock(true, true, false))
    assertTrue(AiHdIconSystemRuntime.canUnlock(true, true, true))
  }

  @Test fun isolatedWorkerGuardNeverTargetsMainThemeProcess() {
    assertTrue(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager.aiicon"))
    assertTrue(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager:aiicon"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.android.thememanager2"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess("com.miui.home"))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess(""))
    assertFalse(AiHdIconWorkerRecovery.isIsolatedWorkerProcess(null))
  }

  @Test fun summarizeBackfillFailureMapsOemCodesAndExceptions() {
    assertNull(AiHdIconWorkerRecovery.summarizeBackfillFailure(emptyMap(), null, 0))
    assertEquals(
      AiHdIconProtocol.DETAIL_SERVICE_UNINITIALIZED,
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-1 to 81), null, 81),
    )
    assertEquals(
      AiHdIconProtocol.DETAIL_MODEL_INFERENCE_FAILED,
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-2 to 5), null, 5),
    )
    assertEquals(
      "${AiHdIconProtocol.DETAIL_PREFIX_CODE}-9",
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-9 to 2), null, 2),
    )
    assertEquals(
      "${AiHdIconProtocol.DETAIL_PREFIX_CODES}-1x10,-2x3",
      AiHdIconWorkerRecovery.summarizeBackfillFailure(mapOf(-2 to 3, -1 to 10), null, 13),
    )
    assertEquals(
      "DeadObjectException",
      AiHdIconWorkerRecovery.summarizeBackfillFailure(emptyMap(), "DeadObjectException", 1),
    )
    assertNull(
      AiHdIconWorkerRecovery.summarizeBackfillFailure(emptyMap(), null, 4),
    )
  }
}
