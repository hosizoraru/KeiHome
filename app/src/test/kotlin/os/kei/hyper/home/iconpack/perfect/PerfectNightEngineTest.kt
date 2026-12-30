package os.kei.hyper.home.iconpack.perfect

import java.util.concurrent.CancellationException
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.iconpack.perfect.PerfectNightColor as Color
import os.kei.hyper.home.iconpack.perfect.PerfectNightEngine as Engine
import os.kei.hyper.home.iconpack.perfect.PerfectNightScene.BgKind.*
import os.kei.hyper.home.iconpack.perfect.PerfectNightScene.NightMode.*

class PerfectNightEngineTest {
  private val size = 64
  private fun index(x: Int, y: Int) = y * size + x
  private fun image(body: (Int, Int) -> Int) = IntArray(size * size) { body(it % size, it / size) }
  private fun solid(rgb: Int) = image { _, _ -> opaque(rgb) }
  private fun opaque(rgb: Int) = rgb or -0x1000000
  private fun glyph(rgb: Int) = image { x, y ->
    if (x in 14..20 && y in 10..53 || x in 20..48 && y in 40..48) opaque(rgb) else 0
  }
  private fun pair(bg: IntArray, fg: IntArray) = Engine.transformPair(bg, fg, size, size, {})
  private fun flat(p: IntArray) = Engine.transformFlat(p, size, size, {})

  @Test fun transferFunctionsAreMonotoneAndLabRoundTrips() {
    for (i in 0..255) {
      assertEquals(i, Color.encode(Color.SRGB_TO_LINEAR[i]))
      val rgb = i * 0x010101
      val (l, a, b) = Color.lab(rgb)
      assertEquals(rgb, Color.rgb(l, a, b))
    }
    for (i in 1..4095) assertTrue(Color.LINEAR_TO_SRGB[i] - Color.LINEAR_TO_SRGB[i - 1] in 0..1)
    assertEquals(0x2a2b2f, Color.nightPlateRgb(0, 64))
    assertEquals(0x121316, Color.nightPlateRgb(63, 64))
    assertEquals(21f, Color.contrastRatio(0xffffff, 0), .001f)
    for (rgb in listOf(0xb00015, 0x0028b5, 0x691885, 0x075122)) {
      val lifted = Color.ensureContrast(rgb, 0x202125, 4.5f)
      assertTrue(lifted.toString(16), Color.contrastRatio(lifted, 0x202125) >= 4.5f)
      assertTrue(Color.chroma(lifted) >= .65f * Color.chroma(rgb))
      val (_, a, b) = Color.lab(rgb)
      val (_, c, d) = Color.lab(lifted)
      assertTrue(abs(a * d - b * c) < .002f && a * c + b * d > 0)
    }
  }

  @Test fun bothPolaritiesTransferAndGradientSpansInsetGlyph() {
    for ((plate, ink) in listOf(0x07c160 to 0xffffff, 0xffd100 to 0)) {
      val bg = solid(plate)
      val fg = glyph(ink)
      assertEquals(BRAND_TRANSFER, pair(bg, fg))
      assertTrue(Color.chroma(bg.first()) <= .014f)
      assertTrue(Color.contrastRatio(fg[index(18, 20)], bg[index(18, 20)]) >= 4f)
      assertTrue(Color.delta(fg[index(18, 20)], plate) < .015f)
    }
    for (end in listOf(0x00bcff, 0xff7018)) {
      val bg = image { x, _ -> opaque(Color.mix(0x6326ec, end, x / 63f)) }
      val fg = glyph(0xffffff)
      assertEquals(BRAND_TRANSFER, pair(bg, fg))
      assertTrue(Color.delta(fg[index(14, 45)], fg[index(48, 45)]) > .12f)
      if (end == 0xff7018) assertEquals(opaque(0x2a2b2f), bg[0])
    }
  }

  @Test fun darkScenesPassThroughAndPalePlatesLiftAsymmetricMarks() {
    val dark = solid(0x101116)
    val white = glyph(0xffffff)
    val copy = white.clone()
    assertEquals(PRESERVE, pair(dark, white))
    assertArrayEquals(copy, white)
    assertArrayEquals(solid(0x101116), dark)
    for (plate in listOf(0xffffff, 0xfaf5e8, 0xe3f2fd, 0xfce4ec)) {
      val logo = glyph(0)
      assertEquals(NEUTRAL_PLATE, pair(solid(plate), logo))
      assertTrue(Color.lab(logo[index(17, 18)])[0] > .88f)
    }
    val navy = glyph(0x002375)
    assertEquals(NEUTRAL_PLATE, pair(solid(0xffffff), navy))
    assertTrue(Color.chroma(navy[index(17, 20)]) > .09f)
    assertTrue(Color.contrastRatio(navy[index(17, 20)], 0x222326) >= 4f)
  }

  @Test fun mascotEyesBodyAndBlackBadgeDetailsSurvive() {
    for (layered in listOf(true, false)) {
      val cat = image { x, y -> when {
        y in 19..22 && (x in 22..25 || x in 38..41) -> -1
        x in 21..42 && y in 32..47 -> -1
        x in 10..53 && y in 10..53 -> opaque(0)
        layered -> 0
        else -> -1
      } }
      if (layered) pair(solid(0xffffff), cat) else flat(cat)
      assertEquals(opaque(0), cat[index(16, 16)])
      assertTrue(Color.luminance(cat[index(23, 21)]) > .6f)
      assertTrue(Color.luminance(cat[index(33, 42)]) > .6f)
    }
    val badge = image { x, y -> when {
      x in 26..30 && y in 17..41 -> opaque(0)
      x in 8..55 && y in 8..55 -> opaque(0xffcc00)
      else -> 0
    } }
    assertEquals(BRAND_DARK_PLATE, pair(solid(0x1970fa), badge))
    assertEquals(opaque(0), badge[index(27, 20)])
  }

  @Test fun flatBrandEyesAndRingCountersBecomePlate() {
    val green = opaque(0x07c160)
    val bubble = image { x, y ->
      if (x !in 12..51 || y !in 15..46 || y in 23..26 && (x in 23..26 || x in 37..40)) green else -1
    }
    assertEquals(BRAND_TRANSFER, flat(bubble))
    assertEquals(bubble[index(1, 24)], bubble[index(24, 24)])
    assertTrue(Color.delta(green, bubble[index(29, 24)]) < .01f)
    val ring = image { x, y ->
      if (x in 12..51 && y in 12..51 && !(x in 22..41 && y in 22..41)) opaque(0xff4300) else -1
    }
    assertEquals(NEUTRAL_PLATE, flat(ring))
    assertEquals(ring[index(0, 32)], ring[index(32, 32)])
  }

  @Test fun multicolorMatteDecontaminatesAndShadowCannotGlow() {
    val logo = image { x, y ->
      val ink = if (y < 32) 0x4285f4 else 0xea4335
      when {
        x in 20..43 && y in 12..51 -> opaque(ink)
        x == 19 && y in 12..51 -> opaque(Color.mix(0xffffff, ink, .5f))
        x in 18..45 && y in 53..58 -> opaque(0x010101 * (205 + (y - 53) * 8))
        else -> -1
      }
    }
    assertEquals(NEUTRAL_PLATE, flat(logo))
    for (y in listOf(20, 40)) {
      val expected = Color.mix(logo[index(0, y)], logo[index(21, y)], .5f)
      assertTrue(Color.delta(expected, logo[index(19, y)]) < .015f)
    }
    for (y in 53..58) assertTrue(Color.luminance(logo[index(32, y)]) <= Color.luminance(logo[index(0, y)]))
  }

  @Test fun textureRollsOffAsOneSceneAndCancellationPropagates() {
    val photo = image { x, y -> opaque(((x * 139 + y * 271) * 31991) and 0xffffff) }
    val original = photo.clone()
    assertEquals(ARTWORK_TONEMAP, flat(photo))
    for (i in photo.indices) assertEquals(opaque(Color.toneMapArtwork(original[i])), photo[i])
    assertEquals(0x121516, Color.toneMapArtwork(0x121516))
    var checks = 0
    assertThrows(CancellationException::class.java) {
      Engine.transformFlat(solid(0xffffff), size, size, { if (++checks == 140) throw CancellationException() })
    }
    val alpha = image { x, y -> ((x * size + y) shl 24) or 0x203080 }
    val before = alpha.clone()
    pair(solid(0xffffff), alpha)
    for (i in alpha.indices) assertEquals(before[i] ushr 24, alpha[i] ushr 24)
  }

  @Test fun calendarMotionWeatherAndCacheIdentity() {
    val bg = image { x, _ -> opaque(Color.mix(0x0077fb, 0x00b5ff, x / 63f)) }
    val ink = mutableSetOf<Int>()
    val plan = Engine.analyzeDynamicGroup(bg, size, size, false, {})
    for (date in 1..31) {
      val fg = image { x, y -> if (x in date..date + 9 && y in 15..46) -1 else 0 }
      Engine.transformDynamicLayer(fg, size, size, false, plan, true, {})
      ink.add(fg[index(date, 20)])
    }
    assertEquals(1, ink.size)
    val weather = Engine.analyzeDynamicGroup(bg, size, size, true, {})
    val cloud = glyph(0xffffff)
    Engine.transformDynamicLayer(cloud, size, size, false, weather, true, {})
    assertTrue(Color.chroma(cloud[index(16, 20)]) < .02f)
    assertNotEquals(dynamicNightKey("same", "red", "moving", plan.planDigest),
      dynamicNightKey("same", "blue", "moving", plan.planDigest))
  }

  @Test fun boundedDynamicProxyAndCompleteAlphaRamp() {
    val w = 2048
    val large = IntArray(w * w) { (it shl 24) or 0x2c85ff }
    val plan = Engine.analyzeDynamicGroup(large, w, w, false, {})
    val field = plan.background.field as PerfectNightScene.RawLayerField
    assertTrue(field.pixels.size <= 128 * 128)
    val ramp = IntArray(256) { it shl 24 or 0x003080 }
    Engine.transformDynamicLayer(ramp, 16, 16, false, null, true, {})
    for (i in ramp.indices) assertEquals(i, ramp[i] ushr 24)
    val mixed = image { x, y -> ((x + y * 64) shl 24) or 0xededed }
    flat(mixed)
    for (i in mixed.indices) assertEquals(i and 255, mixed[i] ushr 24)
  }

  @Test fun largeWhiteCardAndBakedPlateUseSeparateTreatment() {
    val card = image { x, y -> if (x in 6..57 && y in 6..57) -1 else 0 }
    assertEquals(BRAND_DARK_PLATE, pair(solid(0xffd000), card))
    assertEquals(.89f, Color.lab(card[index(20, 20)])[0], .01f)
    val baked = glyph(0).map { if (it == 0) -1 else it }.toIntArray()
    pair(solid(0xffffff), baked)
    assertTrue(Color.luminance(baked[0]) < .04f)
    assertTrue(Color.luminance(baked[index(17, 20)]) > .6f)
  }

  @Test fun linearLightAntialiasAndGradientShadow() {
    val ink = 0x1972ff
    val logo = image { x, y -> when {
      x in 20..43 && y in 12..41 -> opaque(if (y < 32) ink else 0xff6010)
      x == 19 && y in 12..31 -> opaque(Color.mix(0xffffff, ink, .35f, true))
      x in 15..50 && y in 45..60 -> opaque(0x010101 * (255 - (61 - y) * 3))
      else -> -1
    } }
    assertEquals(NEUTRAL_PLATE, flat(logo))
    assertTrue(Color.delta(Color.mix(logo[index(0, 21)], logo[index(23, 21)], .35f, true),
      logo[index(19, 21)]) < .02f)
    assertTrue(Color.luminance(logo[index(28, 51)]) < Color.luminance(logo[index(0, 51)]))
  }

  @Test fun isolatedPlateSpecklesPassButConnectedEdgesAndPanelsStayArtwork() {
    fun plate(ink: (Int, Int) -> Boolean): PerfectNightScene.Background {
      val pixels = IntArray(128 * 128) { opaque(if (ink(it % 128, it / 128)) 0xff5500 else 0x1588ef) }
      return PerfectNightScene.background(pixels, 128, 128, false, {})
    }
    val speckled = plate { x, y -> x == y && (x == 12 || x == 43) }
    assertEquals(BRAND_COLORED, speckled.kind)
    assertTrue(speckled.field is PerfectNightScene.RawLayerField)
    // Only 20 jumps, below the count cap. Their endpoints form one diagonal component.
    assertEquals(COMPLEX_SCENE, plate { x, y -> x == y && x in 20..24 }.kind)
    assertEquals(COMPLEX_SCENE, plate { x, _ -> x < 64 }.kind)
    assertEquals(COMPLEX_SCENE, plate { _, y -> y < 5 }.kind)
  }

  @Test fun roundedGradientFitsOnlyConnectedPlateAndExtrapolatesBehindGlyph() {
    val pixels = image { x, y ->
      val dx = x - 32
      val dy = y - 32
      when {
        dx * dx + dy * dy > 31 * 31 -> 0
        x in 19..45 && y in 19..45 -> -1
        else -> opaque(((x + y - 16) shl 16) or ((180 - x) shl 8) or (180 + y))
      }
    }
    val bg = PerfectNightScene.background(pixels, size, size, true, {})
    assertTrue(bg.field is PerfectNightScene.AffinePlane)
    assertEquals(0x3094d4, bg.field.sample(32 / 63f, 32 / 63f))
    assertEquals(0x00b4b4, bg.field.sample(0f, 0f))
  }

  @Test fun roundedCurvedGradientFallsBackToQuadraticPlane() {
    val pixels = image { x, y ->
      val dx = x - 32
      val dy = y - 32
      when {
        dx * dx + dy * dy > 31 * 31 -> 0
        x in 22..42 && y in 22..42 -> -1
        else -> {
          val u = x / 31.5f - 1f
          val v = y / 31.5f - 1f
          val r = (180 - 60 * u * u + 40 * u * v).toInt().coerceIn(0, 255)
          val g = (80 + 50 * u - 35 * v * v).toInt().coerceIn(0, 255)
          val b = (210 - 50 * v - 40 * u * u).toInt().coerceIn(0, 255)
          opaque((r shl 16) or (g shl 8) or b)
        }
      }
    }
    val bg = PerfectNightScene.background(pixels, size, size, true, {})
    assertEquals(BRAND_COLORED, bg.kind)
    assertTrue(bg.field is PerfectNightScene.QuadraticPlane)
  }

  @Test fun mutedPlatesRecoverWithoutReclassifyingGraphiteOrMetallicShading() {
    fun kind(pixels: IntArray) = PerfectNightScene.background(pixels, size, size, false, {}).kind
    assertEquals(PALE_TINTED, kind(solid(Color.rgb(.72f, .065f, 0f))))
    assertEquals(BRAND_COLORED, kind(solid(Color.rgb(.61f, -.02f, -.066f))))
    assertEquals(BRAND_COLORED, kind(solid(Color.rgb(.64f, -.06f, .035f))))
    assertEquals(COMPLEX_SCENE, kind(solid(Color.rgb(.42f, 0f, 0f))))
    val metallic = image { _, y -> opaque(Color.rgb(.52f + .4f * y / 63, 0f, 0f)) }
    assertEquals(COMPLEX_SCENE, kind(metallic))
    assertEquals(ARTWORK_TONEMAP, pair(metallic, glyph(0xffffff)))
    val vividBrandGradient = image { _, y -> opaque(Color.rgb(.52f + .34f * y / 63, -.03f, -.14f)) }
    assertEquals(BRAND_COLORED, kind(vividBrandGradient))
  }

  @Test fun adjacentPanelsAreNotOnePlateAndNeutralShadingIsMonotone() {
    val panels = image { x, _ -> opaque(if (x < 32) 0xff5500 else 0x1588ef) }
    assertEquals(ARTWORK_TONEMAP, flat(panels))
    var previous = 0f
    for (gray in 0..90) {
      val lifted = Color.lab(Color.liftNeutralDark(gray * 0x010101))[0]
      assertTrue(lifted >= previous && lifted in .887f..0.964f)
      previous = lifted
    }
  }

  @Test fun translucentShadowAndTallStrokeHaveDifferentTopology() {
    val fg = image { x, y -> when {
      x in 5..25 -> opaque(0)
      x in 34..47 && y in 25..30 -> 0xc8101010.toInt()
      else -> 0
    } }
    pair(solid(0xffffff), fg)
    assertTrue(Color.contrastRatio(fg[index(10, 20)], 0x202124) >= 4.5f)
    assertEquals(0xc8101010.toInt(), fg[index(40, 27)])
  }

  @Test fun smoothMetallicRingSurvivesShadowRemovalAndFrostedCutoutsKeepContrast() {
    // Smooth silver metallic ring on white has a crisp outer cliff and must not be erased as shadow.
    val ring = image { x, y ->
      val dx = x - 32
      val dy = y - 32
      val dist2 = dx * dx + dy * dy
      if (dist2 in 100..441) {
        val v = (220 - (y - 11) * 70 / 42).coerceIn(145, 225)
        opaque((v shl 16) or (v shl 8) or v)
      } else -1
    }
    assertEquals(NEUTRAL_PLATE, flat(ring))
    assertTrue(Color.luminance(ring[index(32, 16)]) > .35f)
    assertTrue(Color.luminance(ring[index(32, 48)]) > .25f)

    // Frosted white folder on blue gradient with recessed lighter-blue cutout letters keeps cutout contrast.
    val bg = solid(0x0b2ef0)
    val fg = image { x, y -> when {
      x in 24..40 && y in 26..38 -> opaque(0x7c90f6)
      x in 14..50 && y in 16..48 -> -1
      else -> 0
    } }
    assertEquals(BRAND_TRANSFER, pair(bg, fg))
    assertTrue(Color.lab(fg[index(18, 20)])[0] - Color.lab(fg[index(32, 32)])[0] > .18f)
  }

  @Test fun shaded3dDarkLensWithColoredReflectionIsNotInverted() {
    val lens = image { x, y ->
      val dx = x - 32
      val dy = y - 32
      val d2 = dx * dx + dy * dy
      when {
        d2 <= 36 -> opaque(0x4aa8ff)
        d2 <= 441 -> {
          val v = (18 + (d2 * 52) / 441).coerceIn(12, 76)
          opaque((v shl 16) or (v shl 8) or v)
        }
        else -> -1
      }
    }
    assertEquals(NEUTRAL_PLATE, flat(lens))
    assertTrue(Color.lab(lens[index(22, 32)])[0] < .45f)
    assertTrue(Color.chroma(lens[index(32, 32)]) > .08f)
  }

  @Test fun enclosedDarkChromaticPupilStaysDarkWhileMediumGrayAndTwoTonePlatesAdapt() {
    // Camera-style dark indigo pupil enclosed inside opaque blue glass ring + metallic body.
    val fg = image { x, y ->
      val d2 = (x - 32) * (x - 32) + (y - 32) * (y - 32)
      when {
        d2 <= 16 -> opaque(0x030322)
        d2 <= 64 -> opaque(0x3a82f6)
        x in 12..52 && y in 16..48 -> opaque(0x3c3c44)
        else -> 0
      }
    }
    assertEquals(NEUTRAL_PLATE, pair(solid(0xedf2fa), fg))
    assertEquals(opaque(0x030322), fg[index(32, 32)])

    // Medium cool-gray smooth plate (Android/SystemUI) darkens to obsidian while keeping white glyph.
    val grayBg = image { _, y ->
      val r = 147 - y * 23 / 63
      val g = 159 - y * 23 / 63
      val b = 174 - y * 24 / 63
      opaque((r shl 16) or (g shl 8) or b)
    }
    val whiteGlyph = image { x, y -> if (x in 22..42 && y in 18..46) -1 else 0 }
    assertEquals(NEUTRAL_PLATE, pair(grayBg, whiteGlyph))
    assertTrue(Color.luminance(grayBg[index(4, 4)]) < .04f)
    assertTrue(Color.luminance(whiteGlyph[index(32, 32)]) > .7f)

    // Two-tone same-hue blue diagonal background (WPS style) transfers brand blue to white mark.
    val wpsBg = image { x, y -> if (x + y < 64) opaque(0x069ffe) else opaque(0x0078c8) }
    val wpsDoc = image { x, y -> if (x in 20..44 && y in 16..48) -1 else 0 }
    assertEquals(BRAND_TRANSFER, pair(wpsBg, wpsDoc))
    assertTrue(Color.luminance(wpsBg[index(4, 4)]) < .04f)
    assertTrue(Color.chroma(wpsDoc[index(32, 32)]) > .10f)
  }
}
