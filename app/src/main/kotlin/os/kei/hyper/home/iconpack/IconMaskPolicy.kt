package os.kei.hyper.home.iconpack

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import java.util.WeakHashMap
import os.kei.hyper.home.data.AppDisplayStorage
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.IconMaskMode

/** One immutable worker-thread snapshot shared by preview and publication. */
internal data class IconMaskPolicy(
  val mode: IconMaskMode = IconMaskMode.AUTO,
  val custom: CustomIconMask? = null,
) {
  constructor(enabled: Boolean, custom: CustomIconMask? = null) : this(
    mode = when {
      !enabled -> IconMaskMode.OFF
      custom != null -> IconMaskMode.CUSTOM
      else -> IconMaskMode.AUTO
    },
    custom = custom,
  )

  val effectiveMode: IconMaskMode
    get() = if (mode == IconMaskMode.CUSTOM && custom == null) IconMaskMode.AUTO else mode

  val enabled: Boolean
    get() = effectiveMode != IconMaskMode.OFF

  val overrideMaskPath: String?
    get() = when (effectiveMode) {
      IconMaskMode.HYPER_OS4 -> defaultPath
      IconMaskMode.CUSTOM -> custom?.pathData
      IconMaskMode.AUTO, IconMaskMode.OFF -> null
    }

  val identity: String
    get() = when (effectiveMode) {
      IconMaskMode.OFF -> "original"
      IconMaskMode.AUTO -> DEFAULT_IDENTITY
      IconMaskMode.HYPER_OS4 -> FORCE_HYPER_OS4_IDENTITY
      IconMaskMode.CUSTOM -> "custom-${requireNotNull(custom).digest}"
    }

  val defaultPath: String get() = NativeAdaptiveIconMask.HYPER_OS4_PATH_DATA

  fun complete(original: ByteArray?, legacyStyle: Boolean = false): ByteArray? =
    if (!enabled || legacyStyle) original
    else NativeIconShapeConfig.complete(original, defaultPath, overrideMaskPath)

  fun resolve(original: ByteArray?, legacyStyle: Boolean = false): NativeAdaptiveIconMask? =
    if (legacyStyle) null else fromConfig(complete(original, legacyStyle))

  companion object {
    const val DEFAULT_IDENTITY = "hyperos4-v1"
    const val FORCE_HYPER_OS4_IDENTITY = "force-hyperos4-v1"

    fun forceHyperOs4(): IconMaskPolicy = IconMaskPolicy(IconMaskMode.HYPER_OS4)

    fun original(): IconMaskPolicy = IconMaskPolicy(IconMaskMode.OFF)

    internal fun resolveStoredMode(preferences: SharedPreferences, hasCustom: Boolean): IconMaskMode {
      preferences.getString(AppPreferences.ICON_MASK_MODE_KEY, null)?.let { name ->
        runCatching { IconMaskMode.valueOf(name) }.getOrNull()?.let { return it }
      }
      val legacyEnabled = preferences.getBoolean(AppPreferences.COMPLETE_SYSTEM_ICON_CONFIG_KEY, true)
      return when {
        !legacyEnabled -> IconMaskMode.OFF
        hasCustom -> IconMaskMode.CUSTOM
        else -> IconMaskMode.AUTO
      }
    }

    /** Called once on a worker, never once per bitmap or from composition. */
    fun snapshot(context: Context, modeOverride: IconMaskMode? = null): IconMaskPolicy {
      val custom = CustomIconMaskStore(context).readNow()
      val prefs = AppDisplayStorage.open(context)
      val mode = when {
        modeOverride == IconMaskMode.AUTO && custom != null && !prefs.contains(AppPreferences.ICON_MASK_MODE_KEY) ->
          IconMaskMode.CUSTOM
        modeOverride != null -> modeOverride
        else -> resolveStoredMode(prefs, hasCustom = custom != null)
      }
      val effectiveCustom = if (mode == IconMaskMode.CUSTOM) custom else null
      return IconMaskPolicy(mode, effectiveCustom)
    }

    /** Applied themes read their own published XML, without pending private settings. */
    fun fromConfig(bytes: ByteArray?): NativeAdaptiveIconMask? =
      NativeIconShapeConfig.fullMask(bytes)?.let { path ->
        runCatching { NativeAdaptiveIconMask.fromPathData("icon-mask", path) }.getOrNull()
      }

    fun rasterizeWhiteMask(mask: NativeAdaptiveIconMask, sizePx: Int): Bitmap {
      require(sizePx in 1..512)
      val output = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
      val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
      Canvas(output).drawPath(mask.pathForBounds(Rect(0, 0, sizePx, sizePx)), paint)
      return output
    }

    private class CachedStencil(val stencil: MaskEdgeStencil?)
    private val stencils = WeakHashMap<NativeAdaptiveIconMask, LinkedHashMap<Long, CachedStencil>>()
    private const val MAX_SCRATCH_PIXELS = 512 * 512
    private const val MAX_SCRATCH_SLOTS = 2
    private val scratchLock = Any()
    private val scratchPool = ArrayDeque<IntArray>(MAX_SCRATCH_SLOTS)

    private inline fun <T> withScratchPixels(pixelCount: Int, block: (IntArray) -> T): T {
      val buffer = if (pixelCount <= MAX_SCRATCH_PIXELS) {
        synchronized(scratchLock) {
          val index = scratchPool.indexOfFirst { it.size == pixelCount }
          if (index >= 0) scratchPool.removeAt(index) else null
        } ?: IntArray(pixelCount)
      } else {
        IntArray(pixelCount)
      }
      return try {
        block(buffer)
      } finally {
        if (pixelCount <= MAX_SCRATCH_PIXELS) {
          synchronized(scratchLock) {
            if (scratchPool.size >= MAX_SCRATCH_SLOTS) scratchPool.removeFirst()
            scratchPool.addLast(buffer)
          }
        }
      }
    }

    /** Alpha-only intersection; never adds a background or brightens edge pixels. */
    fun clip(bitmap: Bitmap, mask: NativeAdaptiveIconMask?): Bitmap {
      if (mask == null) return bitmap
      val colorSpace = bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
      val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888, true, colorSpace)
      output.density = bitmap.density
      val canvas = Canvas(output)
      val paint = Paint(Paint.ANTI_ALIAS_FLAG)
      canvas.drawPath(mask.pathForBounds(Rect(0, 0, bitmap.width, bitmap.height)), paint)
      paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
      canvas.drawBitmap(bitmap, 0f, 0f, paint)
      paint.xfermode = null
      return output
    }

    /**
     * Clips [bitmap] to [mask] only when at least one pixel exceeds [mask]'s alpha coverage.
     * Already-shaped artwork (circles, authored transparent bounds, pre-masked PNGs, matching
     * adaptive icons) passes through unchanged without re-multiplying antialiased edges.
     * When clipping is required and [recycleSource] is true, [bitmap] is recycled.
     */
    fun clipIfExceeds(
      bitmap: Bitmap,
      mask: NativeAdaptiveIconMask?,
      check: () -> Unit = {},
      recycleSource: Boolean = true,
    ): Bitmap {
      if (mask == null) return bitmap
      check()
      val stencil = edgeStencil(mask, bitmap.width, bitmap.height, check) ?: return bitmap
      val exceeds = withScratchPixels(bitmap.width * bitmap.height) { pixels ->
        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        stencil.exceeds(pixels, check)
      }
      if (!exceeds) return bitmap
      check()
      return clip(bitmap, mask).also { if (recycleSource && it !== bitmap) bitmap.recycle() }
    }

    internal fun edgeStencil(
      mask: NativeAdaptiveIconMask,
      width: Int,
      height: Int,
      check: () -> Unit = {},
    ): MaskEdgeStencil? {
      val sizeKey = (width.toLong() shl 32) or (height.toLong() and 0xFFFF_FFFFL)
      synchronized(stencils) {
        stencils[mask]?.get(sizeKey)?.let { return it.stencil }
      }
      check()
      val rendered = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      val stencil = try {
        Canvas(rendered).drawPath(
          mask.pathForBounds(Rect(0, 0, width, height)),
          Paint(Paint.ANTI_ALIAS_FLAG),
        )
        withScratchPixels(width * height) { values ->
          rendered.getPixels(values, 0, width, 0, 0, width, height)
          MaskEdgeStencil.build(values)
        }
      } finally {
        rendered.recycle()
      }
      check()
      synchronized(stencils) {
        if (stencils.size >= 8 && !stencils.containsKey(mask)) {
          stencils.keys.firstOrNull()?.let(stencils::remove)
        }
        val bySize = stencils.getOrPut(mask) { LinkedHashMap(4, 0.75f, true) }
        if (bySize.size >= 4 && !bySize.containsKey(sizeKey)) {
          bySize.keys.firstOrNull()?.let(bySize::remove)
        }
        bySize[sizeKey] = CachedStencil(stencil)
      }
      return stencil
    }
  }
}
