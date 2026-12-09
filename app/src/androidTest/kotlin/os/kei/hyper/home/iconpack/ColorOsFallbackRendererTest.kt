package os.kei.hyper.home.iconpack

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.AnimationDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Synthetic raster fixtures; no theme application, package installation, or device settings. */
@RunWith(AndroidJUnit4::class)
class ColorOsFallbackRendererTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val renderer = ColorOsFallbackRenderer(context)

  // The renderer stores Display P3 pixels at 8 bits; getPixel converts them back to sRGB.
  private fun assertSrgbClose(expected: Int, actual: Int) {
    assertEquals(Color.alpha(expected), Color.alpha(actual))
    for (shift in listOf(0, 8, 16)) {
      val delta = ((expected ushr shift) and 255) - ((actual ushr shift) and 255)
      assertTrue("expected %08x, actual %08x".format(expected, actual), kotlin.math.abs(delta) <= 3)
    }
  }

  @Test fun nightFallbackPreservesTintOnPlatformLeavesAndDimsUntintedSiblings() {
    val test = InstrumentationRegistry.getInstrumentation().context
    val id = test.resources.getIdentifier("fixture_static", "drawable", test.packageName)
    val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
    try {
      val leaves = listOf(ColorDrawable(Color.WHITE), GradientDrawable().apply { setColor(Color.WHITE) },
        BitmapDrawable(context.resources, bitmap), test.getDrawable(id)!!.mutate())
      for (leaf in leaves) {
        val pressed = intArrayOf(android.R.attr.state_pressed)
        val vector = leaf is android.graphics.drawable.VectorDrawable
        if (vector) leaf.setTint(Color.GREEN)
        else leaf.setTintList(android.content.res.ColorStateList(arrayOf(pressed, intArrayOf()),
          intArrayOf(Color.GREEN, Color.BLUE)))
        leaf.state = pressed
        val icon = AdaptiveIconDrawable(ColorDrawable(Color.RED), InsetDrawable(leaf, 27))
        icon.state = pressed
        val initialState = leaf.state.copyOf()
        val day = renderer.rasterize(icon, false, 64)
        val night = renderer.rasterize(icon, true, 64)
        try {
          assertSrgbClose(Color.GREEN, day.getPixel(32, 32))
          for (y in 29..34) for (x in 29..34) {
            assertEquals(leaf.javaClass.name, day.getPixel(x, y), night.getPixel(x, y))
          }
          assertEquals(Color.RED, day.getPixel(1, 1))
          assertSrgbClose(0xffd60000.toInt(), night.getPixel(1, 1))
          assertTrue(leaf.javaClass.name, leaf.state.contentEquals(initialState))
        } finally { day.recycle(); night.recycle() }
      }
    } finally { bitmap.recycle() }
  }

  @Test
  fun transparentFlatArtworkRendersFullTransparentWithoutForcedBackplate() {
    val source = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888)
    Canvas(source).drawRect(8f, 8f, 52f, 52f, Paint().apply { color = Color.RED })
    val drawable = BitmapDrawable(context.resources, source)
    val light = renderer.rasterize(drawable, false, 60, density = 1f)
    val dark = renderer.rasterize(drawable, true, 60, density = 1f)
    try {
      assertEquals(Color.TRANSPARENT, light.getPixel(0, 30))
      assertEquals(Color.TRANSPARENT, light.getPixel(4, 30))
      assertEquals(Color.RED, light.getPixel(30, 30))
      assertEquals(Color.TRANSPARENT, dark.getPixel(0, 30))
      assertEquals(0xffd60000.toInt(), dark.getPixel(30, 30))
      assertEquals(Color.TRANSPARENT, source.getPixel(0, 0))
    } finally {
      light.recycle(); dark.recycle(); source.recycle()
    }
  }

  @Test
  fun interiorAlphaHolesDoNotTurnOpaqueEdgeArtworkIntoASmallForeground() {
    val source = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888)
    source.eraseColor(Color.RED)
    source.setPixel(30, 30, Color.TRANSPARENT)
    val result = renderer.rasterize(BitmapDrawable(context.resources, source), false, 60)
    try {
      assertEquals(Color.RED, result.getPixel(0, 30))
      assertEquals(Color.TRANSPARENT, result.getPixel(30, 30))
    } finally {
      result.recycle(); source.recycle()
    }
  }

  @Test
  fun sparseAlphaBelowTheSixGroupThresholdKeepsTheFullSizeBackground() {
    val source = Bitmap.createBitmap(60, 60, Bitmap.Config.ARGB_8888)
    source.eraseColor(Color.RED)
    for (x in listOf(15, 30, 45)) for (y in 1..3) source.setPixel(x, y, Color.TRANSPARENT)
    val result = renderer.rasterize(BitmapDrawable(context.resources, source), false, 60)
    try {
      assertEquals(Color.RED, result.getPixel(0, 30))
      assertEquals(Color.TRANSPARENT, result.getPixel(15, 2))
    } finally {
      result.recycle(); source.recycle()
    }
  }

  @Test
  fun adaptiveLayersUseTheExpandedViewportAndRetainBlackUnderpaint() {
    val foreground = object : ColorDrawable(0x800000ff.toInt()) {
      var drawnBounds: Rect? = null
      override fun draw(canvas: Canvas) {
        drawnBounds = Rect(bounds)
        super.draw(canvas)
      }
    }
    val drawable = AdaptiveIconDrawable(null, foreground)
    val result = renderer.rasterize(drawable, false, 129)
    try {
      assertEquals(ColorSpace.get(ColorSpace.Named.DISPLAY_P3), result.colorSpace)
      assertEquals(Rect(-32, -32, 160, 160), foreground.drawnBounds)
      assertEquals(Color.rgb(0, 0, 128), result.getPixel(0, 0))
      assertEquals(Color.rgb(0, 0, 128), result.getPixel(64, 64))
    } finally {
      result.recycle()
    }
  }

  @Test
  fun maskContributesOnlyAlphaAndItsOwnershipStaysWithTheCaller() {
    val mask = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
    Canvas(mask).drawRect(0f, 0f, 16f, 32f, Paint().apply { color = 0x80ff0000.toInt() })
    val original = mask.copy(Bitmap.Config.ARGB_8888, false)!!
    val result = renderer.rasterize(ColorDrawable(Color.BLUE), false, 32, mask)
    try {
      assertEquals(128, Color.alpha(result.getPixel(4, 16)))
      assertEquals(255, Color.blue(result.getPixel(4, 16)))
      assertEquals(0, Color.red(result.getPixel(4, 16)))
      assertEquals(Color.TRANSPARENT, result.getPixel(28, 16))
      assertFalse(mask.isRecycled)
      assertTrue(original.sameAs(mask))
    } finally {
      result.recycle(); original.recycle(); mask.recycle()
    }
  }

  @Test
  fun materialStyleInsetsOnlyWhenStyleGeometryIsEnabledAndRendersFullBleedUnderExternalMask() {
    val size = 240
    val mask = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    Canvas(mask).drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), 13f, 13f,
      Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
    val insetRenderer = ColorOsFallbackRenderer(context, style = "material", useStyleGeometry = true)
    val fullBleedRenderer = ColorOsFallbackRenderer(context, style = "material", useStyleGeometry = false)
    val insetResult = insetRenderer.rasterize(ColorDrawable(Color.BLUE), false, size, mask)
    val fullBleedResult = fullBleedRenderer.rasterize(ColorDrawable(Color.BLUE), false, size, mask)
    try {
      assertEquals(0, Color.alpha(insetResult.getPixel(0, 0)))
      assertEquals(0, Color.alpha(insetResult.getPixel(19, 19)))
      assertEquals(0, Color.alpha(insetResult.getPixel(219, 19)))
      assertEquals(0, Color.alpha(insetResult.getPixel(19, 219)))
      assertEquals(0, Color.alpha(insetResult.getPixel(219, 219)))
      assertEquals(255, Color.alpha(insetResult.getPixel(120, 120)))
      assertEquals(255, Color.blue(insetResult.getPixel(120, 120)))

      assertEquals(0, Color.alpha(fullBleedResult.getPixel(0, 0)))
      assertEquals(255, Color.alpha(fullBleedResult.getPixel(19, 19)))
      assertEquals(255, Color.blue(fullBleedResult.getPixel(19, 19)))
      assertEquals(255, Color.alpha(fullBleedResult.getPixel(120, 120)))
    } finally {
      insetResult.recycle(); fullBleedResult.recycle(); mask.recycle()
    }
  }

  @Test
  fun monochromeAcceptsTheRealAlphaGlyphAndRejectsMissingOrFlatLayers() {
    val source = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
    Canvas(source).drawRect(36f, 36f, 72f, 72f, Paint().apply { color = Color.RED })
    val glyph = BitmapDrawable(context.resources, source)
    val adaptive = AdaptiveIconDrawable(ColorDrawable(Color.BLUE), null, glyph)
    val result = renderer.rasterize(adaptive, true, 60, monochrome = true)
    try {
      assertEquals(Color.WHITE, result.getPixel(30, 30))
      assertEquals(Color.TRANSPARENT, result.getPixel(0, 0))
      assertThrows(RuntimeException::class.java) {
        renderer.rasterize(AdaptiveIconDrawable(null, glyph), false, 60, monochrome = true)
      }
      assertThrows(RuntimeException::class.java) {
        renderer.rasterize(AdaptiveIconDrawable(null, glyph, ColorDrawable(Color.WHITE)),
          false, 60, monochrome = true)
      }
    } finally {
      result.recycle(); source.recycle()
    }
  }

  @Test
  fun apkMonochromeGeometryMatchesAndroidAtEvenAndOddOutputSizes() {
    val source = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
    Canvas(source).drawRect(36f, 36f, 72f, 72f, Paint().apply { color = Color.WHITE })
    try {
      for (size in listOf(60, 64, 95, 96, 129, 192)) {
        val expected = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val native = AdaptiveIconDrawable(null, BitmapDrawable(context.resources, source).apply { isFilterBitmap = true })
        native.setBounds(0, 0, size, size)
        native.foreground.draw(Canvas(expected))
        val actual = renderer.rasterize(AdaptiveIconDrawable(null, null,
          BitmapDrawable(context.resources, source)), false, size, monochrome = true)
        try {
          for (y in 0 until size) for (x in 0 until size) {
            assertEquals("APK monochrome alpha at size=$size ($x,$y)",
              Color.alpha(expected.getPixel(x, y)), Color.alpha(actual.getPixel(x, y)))
          }
        } finally { expected.recycle(); actual.recycle() }
      }
    } finally { source.recycle() }
  }

  @Test
  fun nestedAnimationsAreSkippedBeforeDrawOrStop() {
    val animation = object : AnimationDrawable() {
      var draws = 0
      var stops = 0
      override fun draw(canvas: Canvas) { draws++; super.draw(canvas) }
      override fun stop() { stops++; super.stop() }
    }.apply { addFrame(ColorDrawable(Color.RED), 100) }
    val nested = AdaptiveIconDrawable(ColorDrawable(Color.WHITE), LayerDrawable(arrayOf(animation)))
    assertThrows(RuntimeException::class.java) { renderer.rasterize(nested, false, 60) }
    assertEquals(0, animation.draws)
    assertEquals(0, animation.stops)
  }

  @Test
  fun clockAndCalendarMetadataPreserveDynamicsWithoutPackageNameGuessing() {
    assertEquals(ColorOsFallbackRenderer.SkipReason.DYNAMIC_CLOCK,
      ColorOsFallbackRenderer.dynamicReason("com.android.deskclock", null))
    assertEquals(ColorOsFallbackRenderer.SkipReason.DYNAMIC_CALENDAR,
      ColorOsFallbackRenderer.dynamicReason("com.android.calendar", null))
    assertEquals(ColorOsFallbackRenderer.SkipReason.DYNAMIC_CLOCK,
      ColorOsFallbackRenderer.dynamicReason("example.clock", Bundle().apply {
        putInt("com.android.launcher3.LEVEL_PER_TICK_ICON_ROUND", 123)
      }))
    assertEquals(ColorOsFallbackRenderer.SkipReason.DYNAMIC_CALENDAR,
      ColorOsFallbackRenderer.dynamicReason("example.calendar", Bundle().apply {
        putInt("example.calendar.dynamic_icons", 123)
      }))
    assertNull(ColorOsFallbackRenderer.dynamicReason("example.clock", null))
    assertNull(ColorOsFallbackRenderer.dynamicReason("example.calendar", null))
  }

  @Test
  fun publicApiLoadsTheActualLauncherActivityAndReportsMissingTargets() {
    val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)!!
    val activity = intent.component!!
    val target = IconPackComponent(activity.packageName, activity.className)
    val result = renderer.render(target, false, 60)
    assertNotNull(result)
    result?.recycle()
    val skipped = mutableListOf<ColorOsFallbackRenderer.SkipReason>()
    val reporter = ColorOsFallbackRenderer(context) { _, reason -> skipped += reason }
    assertNull(reporter.render(IconPackComponent("invalid.missing.application", "MissingActivity"), false, 60))
    assertEquals(listOf(ColorOsFallbackRenderer.SkipReason.MISSING_ACTIVITY), skipped)
  }

  @Test
  fun fixedSizeLayerListComposesInIntrinsicViewportAcrossStylesAndSizes() {
    // Reproduces MiShare's 108dp/94dp <layer-list> at 520 dpi (351px / 306px) rendered into smaller canvases.
    val layerIcon = LayerDrawable(arrayOf(ColorDrawable(Color.BLUE), ColorDrawable(Color.WHITE))).apply {
      setLayerSize(0, 351, 351)
      setLayerSize(1, 216, 216)
      setLayerGravity(1, Gravity.CENTER)
    }
    val originalBounds = Rect(3, 4, 354, 355)
    layerIcon.bounds = originalBounds
    for (size in listOf(64, 192)) {
      val light = renderer.rasterize(layerIcon, false, size)
      val dark = renderer.rasterize(layerIcon, true, size)
      try {
        assertEquals(originalBounds, layerIcon.bounds)
        // Outer blue frame (~19% margin on each side) must remain intact on all four edges.
        assertEquals("Left edge blue at size=$size", Color.BLUE, light.getPixel(2, size / 2))
        assertEquals("Right edge blue at size=$size", Color.BLUE, light.getPixel(size - 3, size / 2))
        assertEquals("Top edge blue at size=$size", Color.BLUE, light.getPixel(size / 2, 2))
        assertEquals("Bottom edge blue at size=$size", Color.BLUE, light.getPixel(size / 2, size - 3))
        assertEquals("Center white at size=$size", Color.WHITE, light.getPixel(size / 2, size / 2))
        val whiteRun = (0 until size).filter { light.getPixel(it, size / 2) == Color.WHITE }
        val expectedWidth = (size * 216f / 351f).toInt()
        assertTrue("Scaled foreground width=${whiteRun.size} expected~$expectedWidth at size=$size",
          whiteRun.size in (expectedWidth - 3)..(expectedWidth + 3))
        assertEquals(0xff0000d6.toInt(), dark.getPixel(2, size / 2))
        assertEquals(0xffd6d6d6.toInt(), dark.getPixel(size / 2, size / 2))
      } finally {
        light.recycle(); dark.recycle()
      }
    }
    val materialFullBleed = ColorOsFallbackRenderer(context, style = "material").rasterize(layerIcon, false, 192)
    val materialInset = ColorOsFallbackRenderer(context, style = "material", useStyleGeometry = true).rasterize(layerIcon, false, 192)
    try {
      assertEquals(Color.BLUE, materialFullBleed.getPixel(2, 96))
      assertEquals(Color.WHITE, materialFullBleed.getPixel(96, 96))
      assertEquals(Color.TRANSPARENT, materialInset.getPixel(2, 96))
      assertEquals(Color.BLUE, materialInset.getPixel(20, 96))
      assertEquals(Color.WHITE, materialInset.getPixel(96, 96))
    } finally {
      materialFullBleed.recycle(); materialInset.recycle()
    }
    val wrapped = InsetDrawable(layerIcon, 0)
    val wrappedResult = renderer.rasterize(wrapped, false, 192)
    try {
      assertEquals(Color.BLUE, wrappedResult.getPixel(2, 96))
      assertEquals(Color.WHITE, wrappedResult.getPixel(96, 96))
    } finally {
      wrappedResult.recycle()
    }
  }

  @Test
  fun preshapedRoundedSquarePlateCropsOuterMarginWithoutAddingWhiteBorder() {
    // Reproduces legacy padded rounded-square icons (Logcat Reader) & MIUI squircles (securityadd).
    val source = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
    val teal = 0xFF26A69A.toInt()
    Canvas(source).drawRoundRect(
      20f, 20f, 172f, 172f, 12f, 12f,
      Paint(Paint.ANTI_ALIAS_FLAG).apply { color = teal },
    )
    val drawable = BitmapDrawable(context.resources, source)
    val light = renderer.rasterize(drawable, false, 192)
    val dark = renderer.rasterize(drawable, true, 192)
    val materialFullBleed = ColorOsFallbackRenderer(context, style = "material").rasterize(drawable, false, 192)
    val materialInset = ColorOsFallbackRenderer(context, style = "material", useStyleGeometry = true).rasterize(drawable, false, 192)
    try {
      // Mid-edges must be filled edge-to-edge with the icon's teal plate, NOT #FBFBFB / #D3D3D3.
      assertSrgbClose(teal, light.getPixel(4, 96))
      assertSrgbClose(teal, light.getPixel(187, 96))
      assertSrgbClose(teal, light.getPixel(96, 4))
      assertSrgbClose(teal, light.getPixel(96, 187))
      assertSrgbClose(0xFF208B81.toInt(), dark.getPixel(4, 96))
      // Material style fills full-bleed under an external target mask, or keeps 0.8375 inset when useStyleGeometry = true.
      assertSrgbClose(teal, materialFullBleed.getPixel(4, 96))
      assertSrgbClose(teal, materialFullBleed.getPixel(187, 96))
      assertSrgbClose(teal, materialInset.getPixel(22, 96))
      assertEquals(Color.TRANSPARENT, materialInset.getPixel(2, 96))
    } finally {
      light.recycle(); dark.recycle(); materialFullBleed.recycle(); materialInset.recycle(); source.recycle()
    }
  }

  @Test
  fun cancellationPropagatesFromPublicAndRasterPaths() {
    val cancellation = CancellationException("fixture cancelled")
    val publicFailure = assertThrows(CancellationException::class.java) {
      renderer.render(IconPackComponent(context.packageName), false, 60) { throw cancellation }
    }
    assertSame(cancellation, publicFailure)
    var checks = 0
    val rasterFailure = assertThrows(CancellationException::class.java) {
      renderer.rasterize(ColorDrawable(Color.WHITE), false, 60) {
        if (++checks >= 4) throw cancellation
      }
    }
    assertSame(cancellation, rasterFailure)
  }
}
