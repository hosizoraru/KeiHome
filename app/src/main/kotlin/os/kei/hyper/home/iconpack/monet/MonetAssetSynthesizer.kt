package os.kei.hyper.home.iconpack.monet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import os.kei.hyper.home.iconpack.GeneratedIconPng
import os.kei.hyper.home.iconpack.GenericMonetMask
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.ImportedStaticPng
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeLayerViewport
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.OriginalAppIcons

/**
 * Android graphics synthesis engine shared by both archive-icon Monet synthesis and uncovered
 * installed-app Monet synthesis. Unifies shape-alpha coverage caching, background-plate assembly,
 * layer compositing, monochrome mask extraction, full-bleed insetting, and PNG encoding.
 */
internal class MonetAssetSynthesizer(
  private val shape: NativeAdaptiveIconMask?,
  private val check: () -> Unit,
) {
  data class LayerInput(val rawLayers: List<ByteArray>, val nativeViewport: Boolean)

  data class ArchiveWorkItem(
    val name: String,
    val sourceDay: ByteArray?,
    val sourceNight: ByteArray?,
    val dayLayerInput: LayerInput?,
    val nightLayerInput: LayerInput?,
    val isShieldedOriginal: Boolean,
    val officialTarget: IconPackComponent?,
  )

  data class SynthesizedIcon(
    val name: String,
    val size: Int,
    val day: ByteArray,
    val night: ByteArray,
    val maskPng: ByteArray,
    val platePng: ByteArray,
    val isShieldedOriginal: Boolean,
    val actuallyInset: Boolean,
  )

  data class UncoveredSynthesis(
    val dayBytes: ByteArray,
    val nightBytes: ByteArray,
    val maskBytes: ByteArray,
    val plateBytes: ByteArray,
    val actuallyInset: Boolean,
  )

  private data class CompositedPair(
    val image: ByteArray,
    val foreground: IntArray?,
    val dayPixels: IntArray? = null,
    val daySize: Int = 0,
  )

  private data class PlateBundle(
    val pixels: IntArray,
    val reusedPng: ByteArray?,
  )

  private val coverageCache = ConcurrentHashMap<Int, IntArray>()
  private val maskPlateCache = ConcurrentHashMap<Int, Pair<IntArray, ByteArray>>()

  fun paddingCoverage(size: Int): IntArray? {
    val mask = shape ?: return null
    return coverageCache.computeIfAbsent(size) { dim ->
      check()
      val bitmap = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
      val pixels = try {
        Canvas(bitmap).drawPath(
          mask.pathForBounds(Rect(0, 0, dim, dim)),
          Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE },
        )
        IntArray(dim * dim).also { bitmap.getPixels(it, 0, dim, 0, 0, dim, dim) }
      } finally {
        bitmap.recycle()
      }
      for (index in pixels.indices) pixels[index] = pixels[index] ushr 24
      pixels
    }
  }

  fun synthesizeArchiveItem(
    item: ArchiveWorkItem,
    insetFullBleed: Boolean,
    context: Context?,
  ): SynthesizedIcon? {
    check()
    val nativeDay = item.dayLayerInput?.let { compositeLayerBytes(it.rawLayers, it.nativeViewport, wantForeground = true) }
    val sourceDay = nativeDay?.image ?: item.sourceDay ?: return null
    val nativeNight = item.nightLayerInput?.let { compositeLayerBytes(it.rawLayers, it.nativeViewport, wantForeground = false) }
    val sourceNight = nativeNight?.image ?: item.sourceNight ?: sourceDay
    val day = if (nativeDay != null) sourceDay
    else ImportedStaticPng.normalizeNearlySquare(sourceDay, check = check) ?: return null
    val night = if (sourceNight === sourceDay) day
    else if (nativeNight != null) sourceNight
    else ImportedStaticPng.normalizeNearlySquare(sourceNight, check = check) ?: return null
    val size = if (nativeDay != null && nativeDay.daySize in 32..512) nativeDay.daySize
    else pngSizeOrNull(day) ?: return null
    if (night !== day && pngSizeOrNull(night) != size) return null

    val pixels = if (nativeDay?.dayPixels != null && nativeDay.daySize == size) {
      nativeDay.dayPixels
    } else {
      val bitmap = BitmapFactory.decodeByteArray(day, 0, day.size) ?: return null
      try {
        if (bitmap.width != size || bitmap.height != size) return null
        IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
      } finally {
        bitmap.recycle()
      }
    }

    val maskAlpha = paddingCoverage(size)
    val plateBundle by lazy { buildPlate(pixels, size, maskAlpha) }
    val officialMask = if (item.isShieldedOriginal && context != null && item.officialTarget != null) {
      OriginalAppIcons.renderMonochromeMask(context, item.officialTarget, size, dark = false, check = check)
    } else null

    val foreground: IntArray
    val actuallyInset: Boolean
    if (officialMask != null) {
      foreground = try {
        IntArray(size * size).also { officialMask.getPixels(it, 0, size, 0, 0, size, size) }
      } finally {
        officialMask.recycle()
      }
      actuallyInset = false
    } else {
      val platePixels = plateBundle.pixels
      val extracted = nativeDay?.foreground?.let {
        GenericMonetMask.layeredForeground(it, pixels, platePixels, size, check)
      } ?: GenericMonetMask.foreground(pixels, size, platePixels, check) ?: return null
      foreground = if (insetFullBleed) {
        GenericMonetMask.insetFullBleed(extracted, size, maskAlpha, check)
      } else extracted
      actuallyInset = insetFullBleed && foreground !== extracted
    }
    if (!GeneratedIconPng.hasAlphaMaskPixels(foreground)) return null
    val resolvedPlate = plateBundle
    if (resolvedPlate.reusedPng == null && !GeneratedIconPng.hasAlphaMaskPixels(resolvedPlate.pixels)) return null
    val maskPng = encodeMaskPng(foreground, size)
    val platePng = resolvedPlate.reusedPng ?: encodeMaskPng(resolvedPlate.pixels, size)
    return SynthesizedIcon(item.name, size, day, night, maskPng, platePng, item.isShieldedOriginal, actuallyInset)
  }

  fun synthesizeInstalledApp(
    context: Context,
    target: IconPackComponent,
    size: Int,
    insetFullBleed: Boolean,
  ): UncoveredSynthesis? {
    // Skip uncovered apps that already ship a usable official Android <monochrome> layer:
    // they adapt to Monet natively without redundant PNG rasterization, MAML wrapping, or inset.
    val officialMonochrome = OriginalAppIcons.renderMonochromeMask(context, target, 128, dark = false, check = check)
    if (officialMonochrome != null) {
      officialMonochrome.recycle()
      return null
    }
    val dayBitmap = OriginalAppIcons.render(context, target, size, dark = false, check = check, mask = shape)
      ?: return null
    val nightBitmap = OriginalAppIcons.render(context, target, size, dark = true, check = check, mask = shape)
    try {
      val dayPixels = IntArray(size * size).also { dayBitmap.getPixels(it, 0, size, 0, 0, size, size) }
      val maskAlpha = paddingCoverage(size)
      val plateBundle = buildPlate(dayPixels, size, maskAlpha)
      val fgBitmap = OriginalAppIcons.renderAdaptiveForeground(context, target, size, dark = false, mask = shape, check = check)
      val layered = if (fgBitmap != null) {
        try {
          val fgPixels = IntArray(size * size).also { fgBitmap.getPixels(it, 0, size, 0, 0, size, size) }
          GenericMonetMask.layeredForeground(fgPixels, dayPixels, plateBundle.pixels, size, check)
        } finally {
          fgBitmap.recycle()
        }
      } else null
      val extracted = layered ?: GenericMonetMask.foreground(dayPixels, size, plateBundle.pixels, check) ?: return null
      val foreground = if (insetFullBleed) {
        GenericMonetMask.insetFullBleed(extracted, size, maskAlpha, check)
      } else extracted
      val actuallyInset = insetFullBleed && foreground !== extracted
      val dayBytes = encodePng(dayBitmap)
      val nightBytes = if (nightBitmap != null && !nightBitmap.sameAs(dayBitmap)) encodePng(nightBitmap) else dayBytes
      val maskBytes = encodeMaskPng(foreground, size)
      val plateBytes = plateBundle.reusedPng ?: encodeMaskPng(plateBundle.pixels, size)
      return UncoveredSynthesis(dayBytes, nightBytes, maskBytes, plateBytes, actuallyInset)
    } finally {
      dayBitmap.recycle()
      nightBitmap?.recycle()
    }
  }

  fun insetGeneratedPalette(
    name: String,
    manifest: ByteArray,
    read: (String, Int) -> ByteArray?,
    maxImageBytes: Int,
  ): ByteArray? {
    val root = "fancy_icons/$name/"
    val day = read(root + "day.png", maxImageBytes) ?: return null
    val night = read(root + "night.png", maxImageBytes) ?: day
    val mask = read(root + "mask.png", maxImageBytes) ?: return null
    val background = read(root + "bg.png", maxImageBytes) ?: return null
    if (!NativePaletteIcon.recognizes(name, manifest, day, night, mask, background)) return null
    val size = GeneratedIconPng.squareSize(mask)
    check()
    val bitmap = BitmapFactory.decodeByteArray(mask, 0, mask.size) ?: return null
    try {
      val pixels = IntArray(size * size)
      bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
      val padded = GenericMonetMask.insetFullBleed(pixels, size, paddingCoverage(size), check)
      if (padded === pixels) return null
      return encodeMaskPng(padded, size).also { check() }
    } finally {
      bitmap.recycle()
    }
  }

  private fun buildPlate(pixels: IntArray, size: Int, maskAlpha: IntArray?): PlateBundle {
    if (maskAlpha == null) {
      return PlateBundle(GenericMonetMask.background(pixels, size, check), reusedPng = null)
    }
    var matchesMask = true
    for (i in pixels.indices) {
      if (i % size == 0) check()
      if ((pixels[i] ushr 24) < maskAlpha[i]) {
        matchesMask = false
        break
      }
    }
    if (matchesMask) {
      val cached = maskPlateFor(size, maskAlpha)
      if (cached != null) {
        return PlateBundle(cached.first, reusedPng = cached.second)
      }
      val raw = IntArray(pixels.size) { i ->
        if (i % size == 0) check()
        (maskAlpha[i] shl 24) or 0x00ffffff
      }
      return PlateBundle(raw, reusedPng = null)
    }
    val clipped = IntArray(pixels.size) { i ->
      if (i % size == 0) check()
      val alpha = minOf(pixels[i] ushr 24, maskAlpha[i])
      (alpha shl 24) or 0x00ffffff
    }
    return PlateBundle(clipped, reusedPng = null)
  }

  private fun maskPlateFor(size: Int, maskAlpha: IntArray): Pair<IntArray, ByteArray>? {
    maskPlateCache[size]?.let { return it }
    val platePixels = IntArray(maskAlpha.size) { i ->
      if (i % size == 0) check()
      (maskAlpha[i] shl 24) or 0x00ffffff
    }
    if (!GeneratedIconPng.hasAlphaMaskPixels(platePixels)) return null
    val encoded = encodeMaskPng(platePixels, size)
    val entry = platePixels to encoded
    return maskPlateCache.putIfAbsent(size, entry) ?: entry
  }

  private fun compositeLayerBytes(
    rawLayers: List<ByteArray>,
    nativeViewport: Boolean,
    wantForeground: Boolean,
  ): CompositedPair? {
    if (rawLayers.isEmpty()) return null
    val layers = ArrayList<Bitmap>(rawLayers.size)
    try {
      for (raw in rawLayers) {
        val png = ImportedStaticPng.normalizeNearlySquare(raw, check = check) ?: return null
        layers += BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
      }
      val size = layers.first().width
      val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      try {
        val bounds = Rect(0, 0, size, size)
        val canvas = Canvas(output)
        val drawBounds = if (nativeViewport) NativeLayerViewport.bounds(bounds) else bounds
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        layers.forEach { check(); canvas.drawBitmap(it, null, drawBounds, paint) }
        val clipped = IconMaskPolicy.clip(output, shape)
        var dayPixels: IntArray? = null
        val image = try {
          if (wantForeground) {
            dayPixels = IntArray(size * size).also { clipped.getPixels(it, 0, size, 0, 0, size, size) }
          }
          encodePng(clipped)
        } finally {
          if (clipped !== output) clipped.recycle()
        }
        val foreground = if (wantForeground && layers.size >= 2) {
          output.eraseColor(0)
          for (layer in layers.drop(1)) { check(); canvas.drawBitmap(layer, null, drawBounds, paint) }
          val clippedFg = IconMaskPolicy.clip(output, shape)
          try {
            IntArray(size * size).also { clippedFg.getPixels(it, 0, size, 0, 0, size, size) }
          } finally {
            if (clippedFg !== output) clippedFg.recycle()
          }
        } else null
        return CompositedPair(image, foreground, dayPixels, size)
      } finally {
        output.recycle()
      }
    } finally {
      layers.forEach(Bitmap::recycle)
    }
  }

  private fun encodePng(bitmap: Bitmap): ByteArray {
    check()
    return ByteArrayOutputStream().also {
      check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
    }.toByteArray()
  }

  private fun encodeMaskPng(colors: IntArray, size: Int): ByteArray {
    check()
    val mask = Bitmap.createBitmap(colors, size, size, Bitmap.Config.ARGB_8888)
    return try {
      encodePng(mask)
    } finally {
      mask.recycle()
    }
  }

  private fun pngSizeOrNull(bytes: ByteArray): Int? {
    val dims = GeneratedIconPng.peekPngDimensions(bytes)
    if (dims != null) {
      return dims.first.takeIf { it in 32..512 && dims.second == it }
    }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    return bounds.outWidth.takeIf {
      it in 32..512 && bounds.outHeight == it && bounds.outMimeType == "image/png"
    }
  }
}
