package os.kei.hyper.home.iconpack

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PaintFlagsDrawFilter
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableContainer
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable

/**
 * Shared rasterization viewport contract for Android drawables.
 *
 * Non-adaptive [LayerDrawable] (`<layer-list>`) and [InsetDrawable] resources resolve explicit
 * `android:width`, `android:height`, gravity, and dp insets in raw pixels against their own
 * bounds rather than scaling them with the target canvas. Composing them inside their authored
 * intrinsic viewport `(0, 0, intrinsicWidth, intrinsicHeight)` and transforming via [Canvas]
 * keeps geometry identical across densities and output sizes (e.g. MiShare's 108dp/94dp icon).
 */
internal object DrawableViewport {
  private val FILTER_BITMAP = PaintFlagsDrawFilter(0, Paint.FILTER_BITMAP_FLAG)

  internal data class Transform(val scale: Float, val dx: Float, val dy: Float)

  internal fun fitTransform(intrinsicWidth: Int, intrinsicHeight: Int, boundsLeft: Int, boundsTop: Int,
    boundsWidth: Int, boundsHeight: Int): Transform? {
    if (intrinsicWidth <= 0 || intrinsicHeight <= 0 || boundsWidth <= 0 || boundsHeight <= 0) return null
    val scale = minOf(boundsWidth.toFloat() / intrinsicWidth, boundsHeight.toFloat() / intrinsicHeight)
    val dx = boundsLeft + (boundsWidth - intrinsicWidth * scale) / 2f
    val dy = boundsTop + (boundsHeight - intrinsicHeight * scale) / 2f
    return Transform(scale, dx, dy)
  }

  internal fun needsIntrinsicViewport(drawable: Drawable, depth: Int = 0): Boolean {
    if (depth > 16 || drawable is AdaptiveIconDrawable) return false
    return when (drawable) {
      is LayerDrawable, is InsetDrawable -> true
      is DrawableWrapper -> drawable.drawable?.let { needsIntrinsicViewport(it, depth + 1) } == true
      is DrawableContainer -> drawable.current.takeIf { it !== drawable }
        ?.let { needsIntrinsicViewport(it, depth + 1) } == true
      else -> false
    }
  }

  fun draw(canvas: Canvas, drawable: Drawable, bounds: Rect, fitAspectRatio: Boolean = false) {
    val previousBounds = Rect(drawable.bounds)
    try {
      if (drawable !is AdaptiveIconDrawable && (fitAspectRatio || needsIntrinsicViewport(drawable))) {
        val width = drawable.intrinsicWidth
        val height = drawable.intrinsicHeight
        val transform = fitTransform(width, height, bounds.left, bounds.top, bounds.width(), bounds.height())
        if (transform != null &&
          (width != bounds.width() || height != bounds.height() || bounds.left != 0 || bounds.top != 0)) {
          val saved = canvas.save()
          val previousFilter = canvas.drawFilter
          try {
            if (previousFilter == null && transform.scale != 1f) {
              canvas.drawFilter = FILTER_BITMAP
            }
            canvas.clipRect(bounds)
            canvas.translate(transform.dx, transform.dy)
            canvas.scale(transform.scale, transform.scale)
            drawable.setBounds(0, 0, width, height)
            drawable.draw(canvas)
          } finally {
            canvas.drawFilter = previousFilter
            canvas.restoreToCount(saved)
          }
          return
        }
      }
      drawable.bounds = bounds
      drawable.draw(canvas)
    } finally {
      drawable.bounds = previousBounds
    }
  }
}
