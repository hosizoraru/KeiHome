package os.kei.hyper.home.xposed

import com.materialkolor.utils.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.SplashDarkStyle

class SplashBackgroundPolicyTest {
  @Test fun reflectsLightnessInLabForNeutralNightBackgrounds() {
    assertEquals(0xff000000.toInt(), SplashBackgroundPolicy.adapt(0xffffffff.toInt(), true))
    val gray = 0xfff5f5f5.toInt()
    val dark = SplashBackgroundPolicy.adapt(gray, true)
    assertTrue(kotlin.math.abs(ColorUtils.lstarFromArgb(dark) -
      (100.0 - ColorUtils.lstarFromArgb(gray))) < 0.3)
    assertEquals(dark, SplashBackgroundPolicy.adapt(dark, true))
  }

  @Test fun supportsCustomizableOledDarkStylesWithMonotonicIdempotency() {
    val white = 0xffffffff.toInt()
    val enhanced = SplashBackgroundPolicy.adapt(white, true, style = SplashDarkStyle.ENHANCED)
    val charcoal = SplashBackgroundPolicy.adapt(white, true, style = SplashDarkStyle.OLED_CHARCOAL)
    val medium = SplashBackgroundPolicy.adapt(white, true, style = SplashDarkStyle.MEDIUM)
    val gentle = SplashBackgroundPolicy.adapt(white, true, style = SplashDarkStyle.GENTLE)
    val warm = SplashBackgroundPolicy.adapt(white, true, style = SplashDarkStyle.WARM)

    assertEquals(0xff000000.toInt(), enhanced)
    assertTrue(ColorUtils.lstarFromArgb(enhanced) < ColorUtils.lstarFromArgb(charcoal))
    assertTrue(ColorUtils.lstarFromArgb(charcoal) < ColorUtils.lstarFromArgb(medium))
    assertTrue(ColorUtils.lstarFromArgb(medium) < ColorUtils.lstarFromArgb(gentle))
    assertTrue(kotlin.math.abs(ColorUtils.lstarFromArgb(charcoal) - SplashDarkStyle.OLED_CHARCOAL.baseLightness) < 0.8)
    assertTrue(kotlin.math.abs(ColorUtils.lstarFromArgb(medium) - SplashDarkStyle.MEDIUM.baseLightness) < 0.8)
    assertTrue(kotlin.math.abs(ColorUtils.lstarFromArgb(gentle) - SplashDarkStyle.GENTLE.baseLightness) < 0.8)

    // Warm dark shifts gently warmer (red > blue) while staying low-lightness and near-neutral.
    val warmRed = warm ushr 16 and 255
    val warmBlue = warm and 255
    assertTrue("Expected warm style red ($warmRed) > blue ($warmBlue)", warmRed > warmBlue)
    assertTrue(SplashBackgroundPolicy.isNeutral(warm))

    // Every style preserves lightness ordering across white -> off-white -> light gray and is idempotent.
    for (style in SplashDarkStyle.entries) {
      val fromWhite = SplashBackgroundPolicy.adapt(0xffffffff.toInt(), true, style = style)
      val fromOffWhite = SplashBackgroundPolicy.adapt(0xfff2f2f2.toInt(), true, style = style)
      val fromLightGray = SplashBackgroundPolicy.adapt(0xffcccccc.toInt(), true, style = style)
      assertEquals(style.previewBackgroundArgb(), fromWhite)
      assertTrue(ColorUtils.lstarFromArgb(fromWhite) < ColorUtils.lstarFromArgb(fromOffWhite))
      assertTrue(ColorUtils.lstarFromArgb(fromOffWhite) < ColorUtils.lstarFromArgb(fromLightGray))
      for (adapted in listOf(fromWhite, fromOffWhite, fromLightGray)) {
        assertEquals(adapted, SplashBackgroundPolicy.adapt(adapted, true, style = style))
      }
    }
  }

  @Test fun storageValuesRoundTripAndFallbackToDefault() {
    for (style in SplashDarkStyle.entries) {
      assertEquals(style, SplashDarkStyle.fromStorage(style.storageValue))
    }
    assertEquals(SplashDarkStyle.ENHANCED, SplashDarkStyle.fromStorage(null))
    assertEquals(SplashDarkStyle.ENHANCED, SplashDarkStyle.fromStorage("unknown"))
  }

  @Test fun preservesDayDarkBrandTransparentAndProtectedArtwork() {
    for (style in SplashDarkStyle.entries) {
      for ((color, night, artwork) in listOf(
        Triple(0xfff5f5f5.toInt(), false, false),
        Triple(0xff181818.toInt(), true, false),
        Triple(0xffb42139.toInt(), true, false),
        Triple(0x80ffffff.toInt(), true, false),
        Triple(0xffffffff.toInt(), true, true),
      )) assertEquals(color, SplashBackgroundPolicy.adapt(color, night, artwork, style))
    }
  }
}
