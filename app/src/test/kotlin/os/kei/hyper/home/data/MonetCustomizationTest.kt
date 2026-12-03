package os.kei.hyper.home.data

import android.content.res.Configuration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.ui.main.resolveMonetInspiration
import os.kei.hyper.home.xposed.MonetColorPolicy

class MonetCustomizationTest {
  @Test
  fun forcedIconAppearanceAndSystemSourceSurvivePersistence() {
    for (appearance in IconPackAppearance.entries) {
      val choice = MonetCustomization(source = MonetSeedSource.SYSTEM_COLOR, iconAppearance = appearance,
        style = MonetSchemeStyle.COLOROS_INSPIRATION)
      assertEquals(choice, MonetCustomization.decode(choice.encode()))
    }
  }
  private val wallpaper = WallpaperColorSnapshot(MonetReadState.AVAILABLE,
    listOf(0xff113355.toInt(), 0xff773355.toInt()), listOf(0xff337755.toInt()))

  @Test fun selectionSurvivesWireRoundTrip() {
    for (source in MonetSeedSource.entries) for (style in MonetSchemeStyle.entries) {
      val choice = MonetCustomization(source, style, 1, 0xff168c43.toInt())
      assertEquals(choice, MonetCustomization.decode(choice.encode()))
    }
    assertNull(MonetCustomization.decode(null))
    assertNull(MonetCustomization.decode("not-a-selection"))
  }

  @Test fun wallpaperIndexTracksNewWallpaperAndFallsBackWhenItHasFewerSeeds() {
    val choice = MonetCustomization(colorIndex = 1)
    assertEquals(wallpaper.colors[1], choice.seed(wallpaper))
    val replacement = wallpaper.copy(colors = listOf(0xff778811.toInt()))
    assertEquals(replacement.colors[0], choice.seed(replacement))
    assertNull(choice.seed(wallpaper.copy(colors = emptyList())))
  }

  @Test fun addedStylesKeepTheExistingNamedWireFormat() {
    for ((name, style) in listOf(
      "EXPRESSIVE" to MonetSchemeStyle.EXPRESSIVE,
      "RAINBOW" to MonetSchemeStyle.RAINBOW,
      "FRUIT_SALAD" to MonetSchemeStyle.FRUIT_SALAD,
    )) {
      val choice = MonetCustomization.decode("LOCK_WALLPAPER:$name:0:-15654349")!!
      assertEquals(style, choice.style)
      assertEquals(wallpaper.lockColors[0], choice.seed(wallpaper))
      assertEquals("LOCK_WALLPAPER:$name:0:-15654349", choice.encode())
    }
    assertEquals(MonetSchemeStyle.TONAL_SPOT,
      MonetCustomization.decode("HOME_WALLPAPER:TONAL_SPOT:0:-15654349")!!.style)
    assertNull(MonetCustomization.decode("HOME_WALLPAPER:UNKNOWN_STYLE:0:-15654349"))
  }

  @Test fun lockAndFixedColorsRemainIndependentOfHomeWallpaper() {
    assertEquals(wallpaper.lockColors[0], MonetCustomization(MonetSeedSource.LOCK_WALLPAPER).seed(wallpaper))
    val fixed = MonetCustomization(MonetSeedSource.BASIC_COLOR, color = 0xff771111.toInt())
    assertEquals(fixed.color, fixed.seed(wallpaper))
    assertEquals(fixed.color, fixed.seed(wallpaper.copy(colors = emptyList(), lockColors = emptyList())))
  }

  @Test fun parsesSignedUnsignedAndOrderedTonesWhileRejectingInvalidEntries() {
    val raw = """
      {
        "primary90": -1611228,
        "primary30": 4282532418,
        "primary101": -1,
        "primary-1": -1,
        "primary50": 123.5,
        "secondary20": "-13421773",
        "neutral-variant80": 4291611852,
        "unknown50": -1
      }
    """.trimIndent()
    val families = parseMonetPaletteJson(raw)
    assertEquals(listOf("primary", "secondary", "neutral-variant"), families.map { it.name })
    assertEquals(listOf(30, 90), families[0].colors.map { it.tone })
    assertEquals(0xFF424242.toInt(), families[0].colors[0].value)
    assertEquals(-1611228, families[0].colors[1].value)
    assertEquals(listOf(20), families[1].colors.map { it.tone })
    assertEquals(-13421773, families[1].colors[0].value)
    assertEquals(listOf(80), families[2].colors.map { it.tone })
  }

  @Test fun malformedJsonReturnsEmpty() {
    assertTrue(parseMonetPaletteJson("").isEmpty())
    assertTrue(parseMonetPaletteJson("{not-json").isEmpty())
    assertTrue(parseMonetPaletteJson("[]").isEmpty())
  }

  @Test fun resolveMonetInspirationHonorsExplicitPreferenceThenSnapshotAndComponent() {
    val emptySource = MonetPaletteSource("none", MonetReadState.NOT_PROVIDED, emptyList())
    val inspirationSnapshot = MonetPaletteSnapshot(
      source = null, style = null,
      wallpaper = WallpaperColorSnapshot(MonetReadState.NOT_PROVIDED, emptyList()),
      launcherPalette = emptySource, frameworkPalette = emptySource,
      monochrome = MonochromeIconSettings(true, null),
      customization = MonetCustomization(style = MonetSchemeStyle.COLOROS_INSPIRATION),
    )
    assertFalse(resolveMonetInspiration(false, inspirationSnapshot, true))
    assertTrue(resolveMonetInspiration(true, null, false))
    assertTrue(resolveMonetInspiration(null, inspirationSnapshot, false))
    assertTrue(resolveMonetInspiration(null, null, true))
    assertFalse(resolveMonetInspiration(null, null, false))
  }

  @Test fun ordinaryColorOsStylesNeverOptIntoMonet() {
    ColorOsStyle.entries.filterNot { it == ColorOsStyle.INSPIRATION }.forEach { assertFalse(it.usesMonet) }
    assertTrue(ColorOsStyle.INSPIRATION.usesMonet)
    assertNotEquals(ColorOsStyle.CLASSIC.importSourceId("same-artwork", IconPackAppearance.SYSTEM),
      ColorOsStyle.INSPIRATION.importSourceId("same-artwork", IconPackAppearance.SYSTEM))
    assertNotEquals(ColorOsStyle.CLASSIC.importSourceId("same-artwork", IconPackAppearance.LIGHT),
      ColorOsStyle.CLASSIC.importSourceId("same-artwork", IconPackAppearance.DARK))
  }

  @Test fun forcedAppearanceUsesTheSameRolesInPreviewAndRuntime() {
    val palette = MonetSchemes.generate(0xff44bccc.toInt(), MonetSchemeStyle.COLOROS_INSPIRATION)
    for (appearance in IconPackAppearance.entries) for (dark in listOf(false, true)) {
      val choice = MonetCustomization(style = MonetSchemeStyle.COLOROS_INSPIRATION, iconAppearance = appearance)
      val preview = MonetSchemes.iconRoles(palette, dark, choice)!!
      val runtime = MonetColorPolicy.selectPair(palette,
        if (dark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO, choice)!!
      assertEquals(preview.foreground, runtime.foreground)
      assertEquals(preview.background, runtime.background)
      assertTrue(preview.contrastRatio >= 4.5)
    }
  }
}
