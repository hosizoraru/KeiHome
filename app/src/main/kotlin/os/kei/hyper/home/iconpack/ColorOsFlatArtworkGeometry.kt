package os.kei.hyper.home.iconpack

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Pure-JVM geometric analysis for non-adaptive flat icons under ColorOS fallback rendering.
 *
 * Distinguishes genuinely irregular/floating transparent glyphs (which need ColorOS's `#FBFBFB`
 * plate and 38/60 inset) from pre-shaped square, rounded-square, or squircle app icons (such as
 * legacy padded PNGs or HyperOS/MIUI 168dp squircles with a 6dp transparent rim), which must be
 * cropped to their tight opaque plate and rendered edge-to-edge without double-framing.
 */
internal object ColorOsFlatArtworkGeometry {
  private const val OPAQUE_ALPHA_THRESHOLD = 220
  private const val MIN_PLATE_CANVAS_RATIO = 0.75f
  private const val MIN_PLATE_ASPECT_RATIO = 0.88f
  private const val MAX_CENTER_OFFSET_RATIO = 0.10f
  private const val MIN_PLATE_FILL_RATIO = 0.85f
  private const val MIN_CARDINAL_EDGE_RATIO = 0.90f

  internal data class PlateBounds(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val canvasWidth: Int,
    val canvasHeight: Int,
  ) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
  }

  internal data class IntRect(val left: Int, val top: Int, val right: Int, val bottom: Int)

  internal enum class FlatKind {
    /** Opaque edge-to-edge legacy icon. */
    OPAQUE_FULL,
    /** Pre-shaped square/rounded-square/squircle plate with outer transparent padding or corners. */
    PRESHAPED_PLATE,
    /** Irregular silhouette, circle, polygon, or small floating glyph that needs ColorOS's plate. */
    TRANSPARENT_GLYPH,
  }

  internal data class Classification(
    val kind: FlatKind,
    val plateBounds: PlateBounds? = null,
  )

  fun hasTransparentEdges(argbPixels: IntArray, width: Int, height: Int): Boolean {
    if (width < 5 || height < 5 || argbPixels.size < width * height) return false
    var transparent = 0
    val stepX = ceil(width / 4f).toInt()
    val stepY = ceil(height / 4f).toInt()
    fun alphaAt(x: Int, y: Int): Int = (argbPixels[y * width + x] ushr 24) and 0xFF
    fun group(xs: IntArray, ys: IntArray) {
      if (xs.indices.count { alphaAt(xs[it], ys[it]) < OPAQUE_ALPHA_THRESHOLD } >= 2) transparent++
    }
    for (x in stepX until width step stepX) {
      group(intArrayOf(x, x, x), intArrayOf(1, 2, 3))
      group(intArrayOf(x, x, x), intArrayOf(height - 2, height - 3, height - 4))
    }
    for (y in stepY until height step stepY) {
      group(intArrayOf(1, 2, 3), intArrayOf(y, y, y))
      group(intArrayOf(width - 2, width - 3, width - 4), intArrayOf(y, y, y))
    }
    return transparent >= 6
  }

  fun classify(argbPixels: IntArray, width: Int, height: Int): Classification {
    if (!hasTransparentEdges(argbPixels, width, height)) {
      return Classification(FlatKind.OPAQUE_FULL)
    }
    val plate = detectPreshapedPlate(argbPixels, width, height)
    return if (plate != null) Classification(FlatKind.PRESHAPED_PLATE, plate)
    else Classification(FlatKind.TRANSPARENT_GLYPH)
  }

  fun detectPreshapedPlate(argbPixels: IntArray, width: Int, height: Int): PlateBounds? {
    if (width < 5 || height < 5 || argbPixels.size < width * height) return null
    var minX = width
    var minY = height
    var maxX = -1
    var maxY = -1
    var opaqueCount = 0
    for (y in 0 until height) {
      val rowOffset = y * width
      for (x in 0 until width) {
        if (((argbPixels[rowOffset + x] ushr 24) and 0xFF) >= OPAQUE_ALPHA_THRESHOLD) {
          opaqueCount++
          if (x < minX) minX = x
          if (x > maxX) maxX = x
          if (y < minY) minY = y
          if (y > maxY) maxY = y
        }
      }
    }
    if (maxX < minX || maxY < minY) return null
    val bw = maxX - minX + 1
    val bh = maxY - minY + 1
    if (bw < 5 || bh < 5) return null

    // Must occupy a genuine pre-shaped app icon share of the canvas (excludes small floating glyphs).
    if (minOf(bw.toFloat() / width, bh.toFloat() / height) < MIN_PLATE_CANVAS_RATIO) return null
    if (minOf(bw, bh).toFloat() / maxOf(bw, bh) < MIN_PLATE_ASPECT_RATIO) return null

    val centerX = (minX + maxX) * 0.5f
    val centerY = (minY + maxY) * 0.5f
    if (abs(centerX - width * 0.5f) > width * MAX_CENTER_OFFSET_RATIO ||
      abs(centerY - height * 0.5f) > height * MAX_CENTER_OFFSET_RATIO
    ) return null

    // Squares/rounded-squares/squircles fill >= 86% of their tight bbox; circles (~78.5%),
    // hexagons (~75%), tilted squares, and irregular silhouettes fall well below 85%.
    if (opaqueCount.toFloat() / (bw * bh) < MIN_PLATE_FILL_RATIO) return null

    // Verify all four cardinal mid-edges (central 50%) are straight opaque segments.
    val inset = maxOf(1, minOf(bw, bh) / 32)
    val x0 = minX + bw / 4
    val x1 = maxX - bw / 4
    val y0 = minY + bh / 4
    val y1 = maxY - bh / 4
    val topY = minOf(maxY, minY + inset)
    val bottomY = maxOf(minY, maxY - inset)
    val leftX = minOf(maxX, minX + inset)
    val rightX = maxOf(minX, maxX - inset)

    fun horizontalOpaqueRatio(y: Int): Float {
      val rowOffset = y * width
      var hits = 0
      val count = (x1 - x0 + 1).coerceAtLeast(1)
      for (x in x0..x1) {
        if (((argbPixels[rowOffset + x] ushr 24) and 0xFF) >= OPAQUE_ALPHA_THRESHOLD) hits++
      }
      return hits.toFloat() / count
    }

    fun verticalOpaqueRatio(x: Int): Float {
      var hits = 0
      val count = (y1 - y0 + 1).coerceAtLeast(1)
      for (y in y0..y1) {
        if (((argbPixels[y * width + x] ushr 24) and 0xFF) >= OPAQUE_ALPHA_THRESHOLD) hits++
      }
      return hits.toFloat() / count
    }

    if (horizontalOpaqueRatio(topY) < MIN_CARDINAL_EDGE_RATIO ||
      horizontalOpaqueRatio(bottomY) < MIN_CARDINAL_EDGE_RATIO ||
      verticalOpaqueRatio(leftX) < MIN_CARDINAL_EDGE_RATIO ||
      verticalOpaqueRatio(rightX) < MIN_CARDINAL_EDGE_RATIO
    ) return null

    return PlateBounds(minX, minY, maxX + 1, maxY + 1, width, height)
  }

  /**
   * Computes the expanded drawable destination rect so that [plate] maps edge-to-edge onto
   * `[targetLeft, targetTop, targetRight, targetBottom]`.
   */
  fun expandedBounds(
    plate: PlateBounds,
    targetLeft: Int,
    targetTop: Int,
    targetRight: Int,
    targetBottom: Int,
  ): IntRect {
    val targetWidth = targetRight - targetLeft
    val targetHeight = targetBottom - targetTop
    if (plate.width <= 0 || plate.height <= 0 || targetWidth <= 0 || targetHeight <= 0) {
      return IntRect(targetLeft, targetTop, targetRight, targetBottom)
    }
    val scaleX = targetWidth.toFloat() / plate.width
    val scaleY = targetHeight.toFloat() / plate.height
    val outLeft = (targetLeft - plate.left * scaleX).roundToInt()
    val outTop = (targetTop - plate.top * scaleY).roundToInt()
    val outRight = (targetLeft + (plate.canvasWidth - plate.left) * scaleX).roundToInt()
    val outBottom = (targetTop + (plate.canvasHeight - plate.top) * scaleY).roundToInt()
    return IntRect(outLeft, outTop, outRight, outBottom)
  }
}
