package os.kei.hyper.home.iconpack.perfect

import kotlin.math.*

/** Packed RGB in sRGB. Coverage belongs to the caller throughout. */
internal object PerfectNightColor {
  val SRGB_TO_LINEAR = FloatArray(256) {
    val v = it / 255.0
    (if (v <= .04045) v / 12.92 else ((v + .055) / 1.055).pow(2.4)).toFloat()
  }
  val LINEAR_TO_SRGB = IntArray(4096) {
    val v = it / 4095.0
    (255 * if (v <= .0031308) v * 12.92 else 1.055 * v.pow(1 / 2.4) - .055).roundToInt()
  }

  fun encode(v: Float) = LINEAR_TO_SRGB[(v * 4095).roundToInt().coerceIn(0, 4095)]
  fun linear(rgb: Int, shift: Int) = SRGB_TO_LINEAR[rgb ushr shift and 255]
  fun luminance(rgb: Int) = .2126f * linear(rgb, 16) + .7152f * linear(rgb, 8) + .0722f * linear(rgb, 0)
  fun contrastRatio(fgRgb: Int, bgRgb: Int): Float {
    val a = luminance(fgRgb) + .05f
    val b = luminance(bgRgb) + .05f
    return max(a, b) / min(a, b)
  }

  private val scratch = ThreadLocal.withInitial { FloatArray(3) }

  /** The default result is valid until the next color operation on this thread. */
  fun lab(rgb: Int, out: FloatArray = scratch.get()!!): FloatArray {
    val r = linear(rgb, 16)
    val g = linear(rgb, 8)
    val b = linear(rgb, 0)
    val l = cbrt(.41222147f * r + .53633254f * g + .05144599f * b)
    val m = cbrt(.2119035f * r + .68069955f * g + .10739696f * b)
    val s = cbrt(.08830246f * r + .28171884f * g + .6299787f * b)
    out[0] = .21045426f * l + .7936178f * m - .00407205f * s
    out[1] = 1.9779985f * l - 2.4285922f * m + .4505937f * s
    out[2] = .02590404f * l + .78277177f * m - .80867577f * s
    return out
  }

  fun chroma(rgb: Int): Float {
    val v = lab(rgb)
    return hypot(v[1], v[2])
  }

  fun delta(first: Int, second: Int): Float {
    if ((first xor second) and 0xffffff == 0) return 0f
    val (l, a, b) = lab(first)
    val v = lab(second)
    return sqrt(square(l - v[0]) + square(a - v[1]) + square(b - v[2]))
  }

  private fun square(x: Float) = x * x
  private fun cube(x: Float) = x * x * x
  private fun candidate(light: Float, a: Float, b: Float): Int {
    val l = cube(light + .39633778f * a + .21580376f * b)
    val m = cube(light - .10556135f * a - .06385417f * b)
    val s = cube(light - .08948418f * a - 1.2914855f * b)
    val r = 4.0767417f * l - 3.3077116f * m + .23096994f * s
    val g = -1.268438f * l + 2.6097574f * m - .3413194f * s
    val blue = -.00419609f * l - .7034186f * m + 1.7076147f * s
    if (minOf(r, g, blue) < -.000002f || maxOf(r, g, blue) > 1.000002f) return -1
    return (encode(r) shl 16) or (encode(g) shl 8) or encode(blue)
  }

  fun rgb(l: Float, a: Float, b: Float): Int {
    val cl = l.coerceIn(0f, 1f)
    val full = candidate(cl, a, b)
    if (full >= 0) return full
    var lo = 0f
    var hi = 1f
    var best = candidate(cl, 0f, 0f).coerceAtLeast(0)
    repeat(8) {
      val mid = (lo + hi) * .5f
      val color = candidate(cl, a * mid, b * mid)
      if (color < 0) hi = mid else {
        lo = mid
        best = color
      }
    }
    return best
  }

  /** If the target lies outside the hue/chroma budget, retain the best feasible contrast. */
  fun ensureContrast(fgRgb: Int, bgRgb: Int, minContrast: Float,
    minChromaRatio: Float = .65f, maxDeltaL: Float = .42f): Int {
    val original = fgRgb and 0xffffff
    if (contrastRatio(original, bgRgb) >= minContrast) return original
    val (l, a, b) = lab(original)
    val floor = hypot(a, b) * minChromaRatio
    var lo = l
    var hi = min(1f, l + maxDeltaL)
    var best = original
    repeat(7) {
      val mid = (lo + hi) * .5f
      val result = rgb(mid, a, b)
      if (floor > .001f && chroma(result) < floor) hi = mid
      else {
        best = result
        if (contrastRatio(result, bgRgb) >= minContrast) hi = mid else lo = mid
      }
    }
    val last = rgb(hi, a, b)
    return if (floor <= .001f || chroma(last) >= floor) last else best
  }

  fun mix(first: Int, second: Int, t: Float, linearLight: Boolean = false): Int {
    var value = 0
    for (shift in 0..16 step 8) {
      val x = first ushr shift and 255
      val y = second ushr shift and 255
      val channel = if (linearLight) encode(SRGB_TO_LINEAR[x] * (1 - t) + SRGB_TO_LINEAR[y] * t)
        else (x + (y - x) * t).roundToInt()
      value = value or (channel shl shift)
    }
    return value
  }

  fun nightPlateRgb(y: Int, height: Int, tintA: Float = 0f, tintB: Float = 0f): Int {
    val base = mix(0x2a2b2f, 0x121316, y.toFloat() / max(1, height - 1))
    if (tintA == 0f && tintB == 0f) return base
    val scale = .013f / max(.013f, hypot(tintA, tintB))
    return rgb(lab(base)[0], tintA * scale, tintB * scale)
  }

  fun liftNeutralDark(rgb: Int): Int =
    rgb(.89f + .07f * (lab(rgb)[0] / .46f).coerceIn(0f, 1f), -.003f, -.011f)

  fun toneMapArtwork(rgb: Int, strength: Float = .11f): Int {
    val (l, a, b) = lab(rgb)
    val t = ((l - .32f) / .64f).coerceIn(0f, 1f)
    return if (t == 0f) rgb and 0xffffff else rgb(l - strength * t * t * (3 - 2 * t), a, b)
  }
}
