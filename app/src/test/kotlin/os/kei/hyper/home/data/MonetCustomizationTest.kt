package os.kei.hyper.home.data

import android.content.res.Configuration
import com.materialkolor.utils.ColorUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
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

  private val customSeed = 0xff6750a4.toInt()

  @Test fun extendedChoiceRoundTripsWithoutLosingRequestedChroma() {
    val choice = MonetCustomization(color = 0xff112233.toInt(),
      paletteOverrides = MonetPaletteFamily.entries.associateWith {
        MonetTonalSpec(it.ordinal * 55.5, 200.0 - it.ordinal * 40)
      }, backgroundFamily = MonetPaletteFamily.NEUTRAL,
      iconOverrides = mapOf(MonetIconRole.DARK_FOREGROUND to 0xffaaffcc.toInt()))
    assertEquals(choice, MonetCustomization.decode(choice.encode()))
    assertEquals(choice.encode(), MonetCustomization.decode(choice.encode())!!.encode())
    assertEquals(200.0, MonetCustomization.decode(choice.encode())!!
      .paletteOverrides.getValue(MonetPaletteFamily.PRIMARY).chroma, 0.0)
  }

  @Test fun oldChoicesAndClearedOverridesKeepTheOriginalFormat() {
    val raw = "HOME_WALLPAPER:TONAL_SPOT:0:-1611228"
    val original = MonetCustomization.decode(raw)!!
    assertEquals(raw, original.encode())
    assertFalse(original.hasCustomColors)
    val edited = original.copy(paletteOverrides = mapOf(MonetPaletteFamily.NEUTRAL to MonetTonalSpec(0.0, 0.0)))
    assertEquals(raw, edited.copy(paletteOverrides = emptyMap()).encode())
  }

  @Test fun rejectsNonFinitePaletteOrTranslucentIconColors() {
    val base = "HOME_WALLPAPER:TONAL_SPOT:0:-1611228:v2:"
    for (parameters in listOf("NaN,40", "120,Infinity", "-1,40", "120,-1", "120,201")) {
      assertNull(MonetCustomization.decode("${base}PRIMARY=$parameters:false:"))
    }
    assertNull(MonetCustomization.decode("${base}:false:LIGHT_FOREGROUND=16777215"))
    assertNull(MonetCustomization.decode("${base}UNKNOWN=120,40:false:"))
  }

  @Test fun eachCustomFamilyOnlyReplacesItsOwnToneRamp() {
    val stock = MonetSchemes.generate(customSeed, MonetSchemeStyle.TONAL_SPOT)
    for (family in MonetPaletteFamily.entries) {
      val palette = MonetSchemes.generate(customSeed, MonetSchemeStyle.TONAL_SPOT,
        mapOf(family to MonetTonalSpec(135.0, 50.0)))
      assertNotEquals(stock["${family.key}50"], palette["${family.key}50"])
      for (other in MonetPaletteFamily.entries) for (tone in 0..100) {
        val key = "${other.key}$tone"
        if (other != family) assertEquals(stock[key], palette[key])
        assertEquals(tone.toDouble(), ColorUtils.lstarFromArgb(palette.getValue(key)), 0.5)
      }
    }
  }

  @Test fun neutralBackgroundAndExplicitRolesReachBothPreviewAndRuntime() {
    val choice = MonetCustomization(backgroundFamily = MonetPaletteFamily.NEUTRAL,
      paletteOverrides = mapOf(MonetPaletteFamily.NEUTRAL to MonetTonalSpec(0.0, 0.0)),
      iconOverrides = mapOf(MonetIconRole.DARK_FOREGROUND to 0xffffffff.toInt()))
    val palette = MonetSchemes.generate(customSeed, choice.style, choice.paletteOverrides)
    for (dark in listOf(false, true)) {
      val preview = MonetSchemes.iconRoles(palette, dark, choice)!!
      val runtime = MonetColorPolicy.selectPair(palette, if (dark) 0x20 else 0x10, choice)!!
      assertEquals(preview.foreground, runtime.foreground)
      assertEquals(preview.background, runtime.background)
      assertEquals(palette[if (dark) "neutral20" else "neutral90"], runtime.background)
      if (dark) assertEquals(0xffffffff.toInt(), runtime.foreground)
    }
    val override = choice.copy(iconOverrides = choice.iconOverrides +
      (MonetIconRole.DARK_BACKGROUND to 0xff000000.toInt()))
    assertEquals(0xff000000.toInt(), MonetColorPolicy.selectPair(palette, 0x20, override)!!.background)
  }

  @Test fun roleOverridesDoNotCorruptPaletteTonesAndUnsafePairsAreRejected() {
    val palette = MonetSchemes.generate(customSeed, MonetSchemeStyle.TONAL_SPOT)
    val choice = MonetCustomization(iconOverrides = mapOf(
      MonetIconRole.LIGHT_FOREGROUND to 0xffeeeeee.toInt(),
      MonetIconRole.LIGHT_BACKGROUND to 0xffffffff.toInt(),
    ))
    assertTrue(MonetSchemes.iconRoles(palette, false, choice)!!.contrastRatio < 4.5)
    assertNull(MonetColorPolicy.selectPair(palette, 0x10, choice))
    assertNotNull(MonetColorPolicy.selectPair(palette, 0x20, choice))
    assertEquals(MonetSchemes.generate(customSeed, choice.style), palette)
  }

  @Test fun allFiveFamiliesCanSupplyRealIconBackgroundsInBothModes() {
    val palette = MonetSchemes.generate(customSeed, MonetSchemeStyle.VIBRANT)
    for (family in MonetPaletteFamily.entries) {
      val choice = MonetCustomization(backgroundFamily = family)
      assertEquals(choice, MonetCustomization.decode(choice.encode()))
      for (dark in listOf(false, true)) {
        val pair = MonetColorPolicy.selectPair(palette, if (dark) 0x20 else 0x10, choice)!!
        assertEquals(palette["${family.key}${if (dark) 20 else 90}"], pair.background)
        assertEquals(pair.background, MonetSchemes.iconRoles(palette, dark, choice)!!.background)
      }
    }
  }

  @Test fun recipeParametersIncludeHighChromaVibrantAndZeroChromaNeutrals() {
    for (style in MonetSchemeStyle.entries) {
      assertEquals(MonetPaletteFamily.entries.toSet(), MonetSchemes.familySpecs(customSeed, style).keys)
    }
    val gray = MonetSchemes.generate(customSeed, MonetSchemeStyle.VIBRANT,
      mapOf(MonetPaletteFamily.NEUTRAL to MonetTonalSpec(0.0, 0.0)))
    for (tone in 0..100) {
      val value = gray.getValue("neutral$tone")
      assertEquals(value shr 16 and 255, value shr 8 and 255)
      assertEquals(value shr 8 and 255, value and 255)
    }
  }

  @Test fun effectiveRoleFamilyAndToneReflectColorOsInspirationAndDimRounding() {
    val inspiration = MonetCustomization(style = MonetSchemeStyle.COLOROS_INSPIRATION)
    assertEquals(MonetPaletteFamily.PRIMARY, MonetIconRole.LIGHT_FOREGROUND.effectiveFamily(inspiration))
    assertEquals(40, MonetIconRole.LIGHT_FOREGROUND.effectiveTone(inspiration))
    assertEquals(95, MonetIconRole.LIGHT_BACKGROUND.effectiveTone(inspiration))
    assertEquals(MonetPaletteFamily.PRIMARY, MonetIconRole.DARK_BACKGROUND.effectiveFamily(inspiration))
    assertEquals(20, MonetIconRole.DARK_BACKGROUND.effectiveTone(inspiration))
    val standard = MonetCustomization(style = MonetSchemeStyle.TONAL_SPOT)
    assertEquals(MonetPaletteFamily.SECONDARY, MonetIconRole.DARK_BACKGROUND.effectiveFamily(standard))
    assertEquals(30, MonetIconRole.LIGHT_FOREGROUND.effectiveTone(standard))
    // Matches NativeColorOsDynamicIcon.calendarColor rounding: (0x0a * 214 + 127) / 255 = 8, etc.
    assertEquals(0xFF086BD3.toInt(), IconPackAppearance.DIM_AT_NIGHT.tintColor(0xFF0A7FFB.toInt(), true))
    assertEquals(0xFF0A7FFB.toInt(), IconPackAppearance.DIM_AT_NIGHT.tintColor(0xFF0A7FFB.toInt(), false))
  }
}
