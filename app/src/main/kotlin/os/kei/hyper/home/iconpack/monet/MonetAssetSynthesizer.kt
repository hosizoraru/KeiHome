package os.kei.hyper.home.iconpack.monet

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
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
    val preserveAuthoredShape: Boolean = false,
    val foregroundLayerInput: LayerInput? = null,
    val flattenedForegroundPng: ByteArray? = null,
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
    val clip = if (item.preserveAuthoredShape) null else shape
    val nativeDay = item.dayLayerInput?.let {
      compositeLayerBytes(it, clip, wantForeground = true) ?: return null
    }
    val day = nativeDay?.image ?: ImportedStaticPng.normalizeForMonet(item.sourceDay ?: return null,
      check = check) ?: return null
    val size = nativeDay?.daySize ?: pngSizeOrNull(day) ?: return null
    val night = when {
      item.nightLayerInput != null ->
        compositeLayerBytes(item.nightLayerInput, clip, wantForeground = false, targetSize = size)?.image ?: return null
      item.sourceNight == null || item.sourceNight === item.sourceDay -> day
      else -> ImportedStaticPng.normalizeMonetNight(item.sourceNight, size, check) ?: return null
    }
    val pixels = nativeDay?.dayPixels ?: BitmapFactory.decodeByteArray(day, 0, day.size)?.takePixels(size)
      ?: return null

    val maskAlpha = if (item.preserveAuthoredShape) null else paddingCoverage(size)
    val plateBundle by lazy { buildPlate(pixels, size, maskAlpha) }
    val target = item.officialTarget.takeIf { item.isShieldedOriginal }
    val strictOfficialMask = if (context != null && target != null) {
      OriginalAppIcons.renderMonochromeMask(context, target, size, dark = false,
        extractMultiColor = false, check = check)
    } else null

    val foreground: IntArray
    val actuallyInset: Boolean
    val platePixels = plateBundle.pixels
    if (strictOfficialMask != null) {
      foreground = clipAlphaToPlate(strictOfficialMask.takePixels(size), platePixels)
      actuallyInset = false
    } else {
      val authored = nativeDay?.foreground ?: when {
        item.foregroundLayerInput != null -> {
          val input = item.foregroundLayerInput
          renderForeground(input.rawLayers.drop(1), input.nativeViewport, size, clip)
        }
        item.flattenedForegroundPng != null ->
          renderForeground(listOf(item.flattenedForegroundPng), false, size, clip)
        else -> null
      }
      val multiColorOfficial = if (authored == null && context != null && target != null) {
        OriginalAppIcons.renderMonochromeMask(context, target, size, dark = false,
          extractMultiColor = true, composite = pixels, check = check)
          ?.let { clipAlphaToPlate(it.takePixels(size), platePixels) }
      } else null
      val extracted = authored?.let {
        GenericMonetMask.layeredForeground(it, pixels, platePixels, size, check)
      } ?: multiColorOfficial
        ?: adaptiveMask(context, target, size, clip, pixels, platePixels)
        ?: GenericMonetMask.foreground(pixels, size, platePixels, check) ?: return null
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
    // Under any custom icon pack (ThemeProvider.isDefaultIcon == false), HyperOS Launcher's
    // ShortcutIconGetxController.shouldUseMonochrome returns false for all uncovered apps,
    // even those shipping an official Android <monochrome> layer. Preserve verified official
    // monochrome vectors verbatim (no heuristic extraction or full-bleed insetting) inside
    // NativePaletteIcon so they still receive Monet coloring alongside pack icons.
    val dayBitmap = OriginalAppIcons.render(context, target, size, dark = false, check = check, mask = shape)
      ?: return null
    val nightBitmap = OriginalAppIcons.render(context, target, size, dark = true, check = check, mask = shape)
    try {
      val dayPixels = IntArray(size * size).also { dayBitmap.getPixels(it, 0, size, 0, 0, size, size) }
      val maskAlpha = paddingCoverage(size)
      val plateBundle = buildPlate(dayPixels, size, maskAlpha)
      val strictOfficial = OriginalAppIcons.renderMonochromeMask(context, target, size, dark = false,
        extractMultiColor = false, check = check)
      val foreground: IntArray
      val actuallyInset: Boolean
      if (strictOfficial != null) {
        foreground = clipAlphaToPlate(strictOfficial.takePixels(size), plateBundle.pixels)
        actuallyInset = false
      } else {
        val extracted = OriginalAppIcons.renderMonochromeMask(context, target, size, dark = false,
          extractMultiColor = true, composite = dayPixels, check = check)
          ?.let { clipAlphaToPlate(it.takePixels(size), plateBundle.pixels) }
          ?: adaptiveMask(context, target, size, shape, dayPixels, plateBundle.pixels)
          ?: GenericMonetMask.foreground(dayPixels, size, plateBundle.pixels, check) ?: return null
        foreground = if (insetFullBleed) {
          GenericMonetMask.insetFullBleed(extracted, size, maskAlpha, check)
        } else extracted
        actuallyInset = insetFullBleed && foreground !== extracted
      }
      if (!GeneratedIconPng.hasAlphaMaskPixels(foreground)) return null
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

  private fun Bitmap.takePixels(size: Int): IntArray = try {
    IntArray(size * size).also { getPixels(it, 0, size, 0, 0, size, size) }
  } finally { recycle() }

  private fun clipAlphaToPlate(mask: IntArray, plate: IntArray): IntArray {
    for (i in mask.indices) {
      val a = minOf(mask[i] ushr 24, plate[i] ushr 24)
      mask[i] = (a shl 24) or (mask[i] and 0x00ffffff)
    }
    return mask
  }

  private fun adaptiveMask(
    context: Context?, target: IconPackComponent?, size: Int, clip: NativeAdaptiveIconMask?,
    pixels: IntArray, plate: IntArray,
  ): IntArray? {
    if (context == null || target == null) return null
    val fg = OriginalAppIcons.renderAdaptiveForeground(context, target, size, dark = false,
      mask = clip, check = check) ?: return null
    return GenericMonetMask.layeredForeground(fg.takePixels(size), pixels, plate, size, check)
  }

  private fun decodeLayer(raw: ByteArray): Bitmap? {
    val png = ImportedStaticPng.normalizeForMonet(raw, check = check) ?: return null
    return BitmapFactory.decodeByteArray(png, 0, png.size)
  }

  private fun drawLayers(
    canvas: Canvas, layers: List<ByteArray>, dest: Rect, paint: Paint,
  ): Boolean {
    for (raw in layers) {
      val bitmap = decodeLayer(raw) ?: return false
      try { canvas.drawBitmap(bitmap, null, dest, paint) } finally { bitmap.recycle() }
    }
    return true
  }

  private fun renderForeground(
    layers: List<ByteArray>, nativeViewport: Boolean, size: Int, clip: NativeAdaptiveIconMask?,
  ): IntArray? {
    val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    try {
      val bounds = Rect(0, 0, size, size)
      val dest = if (nativeViewport) NativeLayerViewport.bounds(bounds) else bounds
      if (!drawLayers(Canvas(output), layers, dest, Paint(Paint.FILTER_BITMAP_FLAG))) return null
      return IconMaskPolicy.clip(output, clip).takePixels(size)
    } finally { if (!output.isRecycled) output.recycle() }
  }

  private fun compositeLayerBytes(
    input: LayerInput, clip: NativeAdaptiveIconMask?, wantForeground: Boolean, targetSize: Int? = null,
  ): CompositedPair? {
    val base = decodeLayer(input.rawLayers.first()) ?: return null
    try {
      val size = targetSize ?: base.width
      val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      try {
        val bounds = Rect(0, 0, size, size)
        val canvas = Canvas(output)
        val dest = if (input.nativeViewport) NativeLayerViewport.bounds(bounds) else bounds
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val upper = input.rawLayers.drop(1)
        if (!drawLayers(canvas, upper, dest, paint)) return null
        val foreground = if (wantForeground && upper.isNotEmpty()) {
          val clipped = IconMaskPolicy.clip(output, clip)
          try {
            IntArray(size * size).also { clipped.getPixels(it, 0, size, 0, 0, size, size) }
          } finally { if (clipped !== output) clipped.recycle() }
        } else null
        // Place the base behind the captured foreground without decoding the upper layers twice.
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OVER)
        canvas.drawBitmap(base, null, dest, paint)
        val clipped = IconMaskPolicy.clip(output, clip)
        try {
          val pixels = if (wantForeground) IntArray(size * size).also {
            clipped.getPixels(it, 0, size, 0, 0, size, size)
          } else null
          return CompositedPair(encodePng(clipped), foreground, pixels, size)
        } finally { if (clipped !== output) clipped.recycle() }
      } finally { output.recycle() }
    } finally { base.recycle() }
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
