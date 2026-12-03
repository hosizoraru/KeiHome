package os.kei.hyper.home.xposed

import com.materialkolor.utils.ColorUtils
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.data.MonetLaunchSurface
import os.kei.hyper.home.data.SplashDarkStyle
import os.kei.hyper.home.iconpack.NativePaletteIcon

class SplashPolicyTest {
  private val input = SplashIconFallbackPolicy.Input(false, 1, 1, false, true,
    false, false, true, true, ownPalette = true)

  @Test fun onlyOurOwnPackageWithAnEnabledPaletteCanReplaceItsDeclaredIcon() {
    assertTrue(SplashIconFallbackPolicy.ownPalette("os.kei.hyper.home", "os.kei.hyper.home", 1L shl 48))
    assertFalse(SplashIconFallbackPolicy.ownPalette("com.other", "os.kei.hyper.home", 1L shl 48))
    assertFalse(SplashIconFallbackPolicy.ownPalette("os.kei.hyper.home", "os.kei.hyper.home", 0L))
    assertEquals("fill", SplashIconFallbackPolicy.reason(input))
    assertEquals("disabled", SplashIconFallbackPolicy.reason(input.copy(ownPalette = false)))
  }

  @Test fun ourOwnPaletteStillProtectsSnapshotsBrandingAndSpecialWindows() {
    assertEquals("snapshot", SplashIconFallbackPolicy.reason(input.copy(hasSnapshot = true)))
    assertEquals("branding", SplashIconFallbackPolicy.reason(input.copy(hasBranding = true)))
    assertEquals("protected-window", SplashIconFallbackPolicy.reason(input.copy(protectedWindow = true)))
    assertEquals("artwork-or-transparency", SplashIconFallbackPolicy.reason(input.copy(plainBackground = false)))
    assertEquals("existing-icon-or-special-type", SplashIconFallbackPolicy.reason(input.copy(finalType = 2)))
  }

  private val blue = NativePaletteIcon.packedState(0xffafcaff.toInt(), 0xff304b82.toInt())
  @Test fun darkLaunchSurfaceUsesTheSameBluePaletteAsTheIcon() {
    val result = MonetLaunchSurface.surfaceColor(blue, 0xff302126.toInt())
    assertTrue((result and 255) > (result ushr 8 and 255))
    assertTrue((result ushr 8 and 255) > (result ushr 16 and 255))
    assertEquals(255, result ushr 24)
    assertTrue((result and 255) < 80)
  }
  @Test fun lightLaunchSurfaceStaysLightWithTheSameHue() {
    val result = MonetLaunchSurface.surfaceColor(blue, 0xfffff8f9.toInt())
    assertTrue((result and 255) > (result ushr 16 and 255))
    assertTrue((result ushr 16 and 255) > 220)
  }
  @Test fun disabledMonetKeepsTheDeclaredLaunchBackground() {
    val original = 0xff302126.toInt()
    assertEquals(original, MonetLaunchSurface.surfaceColor(0L, original))
  }

  private val eligible = SplashIconFallbackPolicy.Input(true,
    1, 6, false, false, false, false, true, true)

  @Test fun onlyOptedInPlainWindowsCanBeFilled() {
    assertEquals("fill", SplashIconFallbackPolicy.reason(eligible))
    assertEquals("fill", SplashIconFallbackPolicy.reason(eligible.copy(finalType = 3)))
    assertEquals("disabled", SplashIconFallbackPolicy.reason(eligible.copy(enabled = false)))
  }

  @Test fun preservesSnapshotsAuthoredArtAndSpecialWindows() {
    val excluded = listOf(
      eligible.copy(hasSnapshot = true) to "snapshot",
      eligible.copy(hasExplicitIcon = true) to "explicit-icon",
      eligible.copy(hasBranding = true) to "branding",
      eligible.copy(protectedWindow = true) to "protected-window",
      eligible.copy(plainBackground = false) to "artwork-or-transparency",
      eligible.copy(plainOverlay = false) to "artwork-or-transparency",
    ) + listOf(0, 2, 4, 5, 7).map { eligible.copy(initialType = it) to "initial-type" } +
      listOf(0, 1, 2, 4, 5, 7).map {
        eligible.copy(finalType = it) to "existing-icon-or-special-type"
      }
    excluded.forEach { (input, reason) ->
      assertEquals(input.toString(), reason, SplashIconFallbackPolicy.reason(input))
    }
  }

  @Test fun fillsPreviewDisabledOnlyWhenShellAlreadyBuiltAnEligibleColdSplash() {
    val cold = eligible.copy(previewDisabled = true, startingFlags = 0x9, neutralBacking = true)
    assertEquals("fill", SplashIconFallbackPolicy.reason(cold))
    assertEquals("fill", SplashIconFallbackPolicy.reason(cold.copy(startingFlags = 0x8b)))
    listOf(
      cold.copy(startingFlags = null),
      cold.copy(startingFlags = 0x2), // Task switch without a new task.
      cold.copy(startingFlags = 0x5), // Process running.
      cold.copy(startingFlags = 0x11), // Activity created.
      cold.copy(startingFlags = 0x21), // Solid splash requested.
      cold.copy(startingFlags = 0x41), // Activity drawn.
      cold.copy(startingFlags = 0x101), // Windowless.
      cold.copy(startingFlags = Int.MIN_VALUE or 1), // Legacy splash.
      cold.copy(finalType = 3),
      cold.copy(initialType = 6),
      cold.copy(neutralBacking = false),
    ).forEach { input ->
      assertEquals(input.toString(), "disabled-preview", SplashIconFallbackPolicy.reason(input))
    }
    assertEquals("disabled", SplashIconFallbackPolicy.reason(cold.copy(enabled = false)))
    assertEquals("protected-window", SplashIconFallbackPolicy.reason(cold.copy(protectedWindow = true)))
    assertEquals("snapshot", SplashIconFallbackPolicy.reason(cold.copy(hasSnapshot = true)))
    assertEquals("branding", SplashIconFallbackPolicy.reason(cold.copy(hasBranding = true)))
    assertEquals("explicit-icon", SplashIconFallbackPolicy.reason(cold.copy(hasExplicitIcon = true)))
    assertEquals("artwork-or-transparency", SplashIconFallbackPolicy.reason(cold.copy(plainOverlay = false)))
  }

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

  @Test fun frequentAppsSurviveEntryAndBytePressure() {
    val cache = SplashSnapshotCache<String, Any>(maxEntries = 3, maxBytes = 10)
    val first = Any()
    cache.put("settings", first, 4, Long.MAX_VALUE)
    cache.put("contacts", Any(), 4, Long.MAX_VALUE)
    assertSame(first, cache.get("settings", 0, 0)?.value)
    cache.put("calculator", Any(), 4, Long.MAX_VALUE)
    assertNull(cache.get("contacts", 0, 0))
    assertSame(first, cache.get("settings", 0, 0)?.value)
    assertEquals(8, cache.bytes)
  }

  @Test fun missedIconsCannotGrowWithoutLimit() {
    val cache = SplashSnapshotCache<Int, String>(maxEntries = 2)
    repeat(100) { cache.put(it, null, 0, 1_000) }
    assertNull(cache.get(97, 0, 0))
    assertNotNull(cache.get(98, 0, 0))
    assertNull(cache.get(99, 0, 0)!!.value)
    assertEquals(0, cache.bytes)
  }

  @Test fun missingIconRetriesAfterItsCooldown() {
    val cache = SplashSnapshotCache<String, String>()
    cache.put("missing", null, 0, 30_000)
    assertNotNull(cache.get("missing", 29_999, 0))
    assertNull(cache.get("missing", 30_000, 0))
  }

  @Test fun clockAdvancesAndWallClockCorrectionsInvalidateOnlyDynamicArtwork() {
    val cache = SplashSnapshotCache<String, String>()
    cache.put("clock", "12:00", 1, Long.MAX_VALUE, minute = 720)
    cache.put("settings", "gear", 1, Long.MAX_VALUE)
    assertEquals("12:00", cache.get("clock", 0, 720)?.value)
    assertNull(cache.get("clock", 1, 721))
    assertEquals("gear", cache.get("settings", 1, 721)?.value)
    cache.put("clock", "12:01", 1, Long.MAX_VALUE, minute = 721)
    assertNull(cache.get("clock", 2, 719))
    assertEquals(1, cache.bytes)
  }

  @Test fun replacingAnEntryAndClearingReleaseAllRetainedWeight() {
    val cache = SplashSnapshotCache<String, Any>(maxBytes = 10)
    cache.put("settings", Any(), 8, Long.MAX_VALUE)
    cache.put("settings", Any(), 3, Long.MAX_VALUE)
    assertEquals(3, cache.bytes)
    cache.clear()
    assertEquals(0, cache.bytes)
    assertNull(cache.get("settings", 0, 0))
  }

  @Test fun oversizedArtworkCannotEvictOtherAppsOrExceedBudget() {
    val cache = SplashSnapshotCache<String, String>(maxBytes = 10)
    cache.put("settings", "gear", 3, Long.MAX_VALUE)
    cache.put("oversized", "image", 11, Long.MAX_VALUE)
    assertNull(cache.get("oversized", 0, 0))
    assertEquals("gear", cache.get("settings", 0, 0)?.value)
    assertEquals(3, cache.bytes)
  }
}
