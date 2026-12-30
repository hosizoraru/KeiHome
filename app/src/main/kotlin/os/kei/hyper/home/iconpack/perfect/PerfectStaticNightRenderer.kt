package os.kei.hyper.home.iconpack.perfect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeLayerViewport

internal data class PerfectStaticPair(val day: ByteArray, val night: ByteArray)

/** Optional static conversion only; callers own caching and decide when to use this fallback. */
internal object PerfectStaticNightRenderer {
  const val REVISION = "perfect-static-night-17"
  const val EQUIVALENT_LAYER_POLICY = "centered-native-pixel-proof-4"
  private const val SIZE = 512
  private const val MAX_BYTES = 8 * 1024 * 1024

  fun render(
    layers: List<ByteArray>, maskPath: String?, check: () -> Unit,
  ): PerfectStaticPair = render(layers, maskPath, equivalentLayers = null, check = check)
  private const val MAX_DIMENSION = 8192
  private const val MAX_DECODE = 1024
  private val SUPPORTED_RASTER_MIMES = setOf("image/png", "image/jpeg", "image/webp")

  /**
   * [maskPath] is native SVG path data in the existing 100x100 viewport, not a file path.
   * Cancellation is cooperative between rows and around bounded native decode/encode calls.
   */
  fun render(
    layers: List<ByteArray>,
    maskPath: String?,
    equivalentLayers: List<ByteArray>? = null,
    nativeViewport: Boolean = false,
    nativeNightComposition: Boolean = false,
    weather: Boolean = false,
    check: () -> Unit = {},
  ): PerfectStaticPair {
    check()
    require(layers.size in 1..2) { "Expected one flat image or background + foreground" }
    require(layers.all { it.size in 1..MAX_BYTES }) { "Static layer exceeds byte bounds" }
    val bounds = Rect(0, 0, SIZE, SIZE)
    val layerBounds = if (nativeViewport && layers.size == 2)
      NativeLayerViewport.bounds(bounds) else bounds
    val mask = maskPath?.let {
      NativeAdaptiveIconMask.fromPathData("perfect-static-night", it).pathForBounds(bounds)
    }
    check()
    val day = newBitmap()
    try {
      val night = newBitmap()
      try {
        val dayCanvas = Canvas(day)
        val nightCanvas = Canvas(night)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val pixels = IntArray(SIZE * SIZE)
        val bg = if (layers.size == 2) IntArray(pixels.size) else null
        var source: PerfectNightScene.Background? = null
        var preserve = false
        for ((index, bytes) in layers.withIndex()) {
          check()
          val layer = decodeBoundedRaster(bytes, check = check)
          try {
            dayCanvas.drawBitmap(layer, null, layerBounds, paint)
            if (index == 0 && bg != null) {
              day.getPixels(bg, 0, SIZE, 0, 0, SIZE, SIZE)
              if (nativeViewport || layer.width < SIZE || layer.height < SIZE) {
                val full = IntArray(layer.width * layer.height)
                layer.getPixels(full, 0, layer.width, 0, 0, layer.width, layer.height)
                source = PerfectNightScene.background(full, layer.width, layer.height, false, check)
              }
            } else if (bg != null) {
              val foreground = newBitmap()
              try {
                Canvas(foreground).drawBitmap(layer, null, layerBounds, paint)
                foreground.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
                val sourceMark = if (nativeViewport) {
                  val full = IntArray(layer.width * layer.height)
                  layer.getPixels(full, 0, layer.width, 0, 0, layer.width, layer.height)
                  val mark = PerfectNightScene.mark(full, layer.width, layer.height, check)
                  val bounds = PerfectNightScene.mark(pixels, SIZE, SIZE, check).bounds
                  mark.copy(bounds = bounds)
                } else null
                preserve = PerfectNightEngine.transformPair(bg, pixels, SIZE, SIZE, check, source, sourceMark, weather) ==
                  PerfectNightScene.NightMode.PRESERVE
                night.setPixels(bg, 0, SIZE, 0, 0, SIZE, SIZE)
                foreground.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
                nightCanvas.drawBitmap(foreground, 0f, 0f, paint)
              } finally { foreground.recycle() }
            }
          } finally { layer.recycle() }
        }
        if (bg == null) {
          day.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
          val proved = equivalentLayers?.let { equivalentNight(layers.single(), it, nativeNightComposition, check) }
          if (proved != null) {
            for (i in pixels.indices) {
              if (i % SIZE == 0) check()
              pixels[i] = (pixels[i] and -0x1000000) or (proved[i] and 0xffffff)
            }
          } else {
            val mode = PerfectNightEngine.transformFlat(pixels, SIZE, SIZE, check)
            preserve = mode == PerfectNightScene.NightMode.PRESERVE
            if (equivalentLayers?.size == 2 && !preserve &&
              (mode != PerfectNightScene.NightMode.ARTWORK_TONEMAP || nativeNightComposition)) {
              PerfectCompositeForegroundProof.repair(
                layers.single(), equivalentLayers[0], equivalentLayers[1], pixels, check,
                nativeNightComposition = nativeNightComposition)
            }
          }
          night.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        }
        if (nativeViewport && layers.size == 1) {
          check()
          applyNativeViewport(day)
          check()
          applyNativeViewport(night)
        }
        if (mask != null) {
          check()
          val coverage = newBitmap()
          try {
            Canvas(coverage).drawPath(mask, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = -1 })
            val maskPaint = Paint().apply {
              xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            }
            check()
            dayCanvas.drawBitmap(coverage, 0f, 0f, maskPaint)
            check()
            nightCanvas.drawBitmap(coverage, 0f, 0f, maskPaint)
          } finally {
            coverage.recycle()
          }
        }
        val dayPng = encode(day, check)
        if (preserve) return PerfectStaticPair(dayPng, dayPng)
        // Filtered layer resampling and source-over can round alpha differently by one byte.
        val reference = IntArray(SIZE)
        val row = IntArray(SIZE)
        for (y in 0 until SIZE) {
          check()
          day.getPixels(reference, 0, SIZE, 0, y, SIZE, 1)
          night.getPixels(row, 0, SIZE, 0, y, SIZE, 1)
          var changed = false
          for (x in row.indices) if ((reference[x] xor row[x]) ushr 24 != 0) {
            row[x] = (row[x] and 0xffffff) or (reference[x] and -0x1000000)
            changed = true
          }
          if (changed) night.setPixels(row, 0, SIZE, 0, y, SIZE, 1)
        }
        val nightPng = encode(night, check)
        check()
        return PerfectStaticPair(dayPng, nightPng)
      } finally {
        night.recycle()
      }
    } finally {
      day.recycle()
    }
  }

  /**
   * Same-theme inputs are only hints. Prove every native flat pixel against a centered
   * source-over crop before using the separated alpha for night. Never prove sampled images.
   */
  private fun equivalentNight(
    flat: ByteArray, layers: List<ByteArray>, motionSafe: Boolean, check: () -> Unit,
  ): IntArray? {
    if (layers.size != 2 || (listOf(flat) + layers).any { it.size !in 1..MAX_BYTES }) return null
    val decoded = ArrayList<Bitmap>(3)
    try {
      for (bytes in listOf(flat) + layers) {
        check()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth !in 1..MAX_DECODE || bounds.outHeight !in 1..MAX_DECODE) return null
        decoded += decodeBoundedRaster(bytes, check = check)
      }
      val original = decoded[0]
      val background = decoded[1]
      val foreground = decoded[2]
      if (background.width != foreground.width || background.height != foreground.height ||
        original.width > background.width || original.height > background.height) return null
      val dx = background.width - original.width
      val dy = background.height - original.height
      if (dx % 2 != 0 || dy % 2 != 0) return null
      val crop = Rect(dx / 2, dy / 2, dx / 2 + original.width, dy / 2 + original.height)
      val destination = Rect(0, 0, original.width, original.height)
      val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
      val proof = Bitmap.createBitmap(original.width, original.height, Bitmap.Config.ARGB_8888,
        true, ColorSpace.get(ColorSpace.Named.SRGB))
      try {
        val canvas = Canvas(proof)
        canvas.drawBitmap(background, crop, destination, paint)
        canvas.drawBitmap(foreground, crop, destination, paint)
        val ow = original.width
        val oh = original.height
        val expected = IntArray(ow)
        val actual = IntArray(ow)
        var exactAlpha = true
        var allProofOpaque = true
        var opaqueExpected = 0
        val maskedEdge = BooleanArray(ow * oh)
        for (y in 0 until oh) {
          check()
          original.getPixels(expected, 0, ow, 0, y, ow, 1)
          proof.getPixels(actual, 0, ow, 0, y, ow, 1)
          for (x in expected.indices) {
            val eA = expected[x] ushr 24
            val aA = actual[x] ushr 24
            if (aA < 253) allProofOpaque = false
            if (kotlin.math.abs(eA - aA) > 1) exactAlpha = false
            if (eA < 254) maskedEdge[y * ow + x] = true
            if (eA >= 240) opaqueExpected++
            if (eA > 0) {
              val exactRgbOk = (0..2).all { shift ->
                kotlin.math.abs((expected[x] ushr (shift * 8) and 255) -
                  (actual[x] ushr (shift * 8) and 255)) <= 2
              }
              if (!exactRgbOk) {
                exactAlpha = false
                if (eA >= 240) return null
                // Outer squircle AA pixels undergo Skia premult/unpremult rounding.
                val maskTol = 255 / (2 * eA) + 3
                for (shift in 0..2) if (kotlin.math.abs(
                    (expected[x] ushr (shift * 8) and 255) -
                      (actual[x] ushr (shift * 8) and 255)) > maskTol) return null
              }
            }
          }
        }
        if (!exactAlpha) {
          // Accept outer-masked opaque composites (e.g. HyperOS squircle-masked flat icons
          // proven pixel-for-pixel against their unmasked 2-layer 0.png + 1.png source).
          val cornersMasked = maskedEdge[0] && maskedEdge[ow - 1] &&
            maskedEdge[(oh - 1) * ow] && maskedEdge[oh * ow - 1]
          if (!allProofOpaque || !cornersMasked || opaqueExpected * 2 < ow * oh) return null
          val visited = BooleanArray(ow * oh)
          val bfs = IntArray(ow * oh)
          var head = 0
          var tail = 0
          fun enqueue(idx: Int) {
            if (maskedEdge[idx] && !visited[idx]) {
              visited[idx] = true
              bfs[tail++] = idx
            }
          }
          for (x in 0 until ow) { enqueue(x); enqueue((oh - 1) * ow + x) }
          for (y in 1 until oh - 1) { enqueue(y * ow); enqueue(y * ow + ow - 1) }
          while (head < tail) {
            if (head % 1024 == 0) check()
            val cur = bfs[head++]
            val cx = cur % ow
            if (cx > 0) enqueue(cur - 1)
            if (cx + 1 < ow) enqueue(cur + 1)
            if (cur >= ow) enqueue(cur - ow)
            if (cur + ow < visited.size) enqueue(cur + ow)
          }
          for (idx in maskedEdge.indices) {
            if (idx % ow == 0) check()
            if (maskedEdge[idx] && !visited[idx]) return null
          }
        }
      } finally { proof.recycle() }

      val night = newBitmap()
      try {
        val canvas = Canvas(night)
        val target = Rect(0, 0, SIZE, SIZE)
        canvas.drawBitmap(background, crop, target, paint)
        val pixels = IntArray(SIZE * SIZE)
        night.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        val overlay = newBitmap()
        try {
          Canvas(overlay).drawBitmap(foreground, crop, target, paint)
          val foregroundPixels = IntArray(SIZE * SIZE)
          overlay.getPixels(foregroundPixels, 0, SIZE, 0, 0, SIZE, SIZE)
          PerfectNightEngine.transformPair(pixels, foregroundPixels, SIZE, SIZE, check, motionSafe = motionSafe)
          night.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
          overlay.setPixels(foregroundPixels, 0, SIZE, 0, 0, SIZE, SIZE)
          canvas.drawBitmap(overlay, 0f, 0f, paint)
        } finally { overlay.recycle() }
        night.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
        check()
        return pixels
      } finally { night.recycle() }
    } catch (_: IllegalArgumentException) {
      return null
    } finally {
      decoded.forEach { it.recycle() }
    }
  }

  private fun applyNativeViewport(bitmap: Bitmap) {
    val viewport = newBitmap()
    try {
      Canvas(viewport).drawBitmap(bitmap, null,
        NativeLayerViewport.bounds(Rect(0, 0, SIZE, SIZE)),
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
      bitmap.eraseColor(0)
      Canvas(bitmap).drawBitmap(viewport, 0f, 0f, null)
    } finally {
      viewport.recycle()
    }
  }

  private fun newBitmap(): Bitmap = Bitmap.createBitmap(
    SIZE, SIZE, Bitmap.Config.ARGB_8888, true, ColorSpace.get(ColorSpace.Named.SRGB),
  )

  internal fun decodeBoundedRaster(
    bytes: ByteArray, maxDecode: Int = MAX_DECODE, check: () -> Unit = {},
  ): Bitmap {
    check()
    require(bytes.size in 1..MAX_BYTES) { "Static layer exceeds byte bounds" }
    require(maxDecode in 1..MAX_DIMENSION)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    check()
    require(options.outMimeType in SUPPORTED_RASTER_MIMES) {
      "Unsupported static layer raster format"
    }
    require(options.outWidth in 1..MAX_DIMENSION && options.outHeight in 1..MAX_DIMENSION) {
      "Invalid static layer raster bounds"
    }
    val longest = maxOf(options.outWidth, options.outHeight)
    var sample = 1
    while ((longest + sample - 1) / sample > maxDecode) sample *= 2
    options.apply {
      inJustDecodeBounds = false
      inSampleSize = sample
      inScaled = false
      inDensity = 0
      inTargetDensity = 0
      inPreferredConfig = Bitmap.Config.ARGB_8888
      inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
      inPremultiplied = true
    }
    check()
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)) {
      "Cannot decode static layer"
    }
    try {
      check()
      require(bitmap.width in 1..maxDecode && bitmap.height in 1..maxDecode) {
        "Static layer decoder exceeded sampled bounds"
      }
      return bitmap
    } catch (failure: Throwable) {
      bitmap.recycle()
      throw failure
    }
  }

  private fun encode(bitmap: Bitmap, check: () -> Unit): ByteArray {
    check()
    val output = ByteArrayOutputStream()
    require(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) { "Cannot encode static layer" }
    check()
    return output.toByteArray()
  }
}
