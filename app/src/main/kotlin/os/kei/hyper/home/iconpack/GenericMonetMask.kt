package os.kei.hyper.home.iconpack

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Generation-time contrast extraction. Alpha-only tinting would erase opaque logos. */
internal object GenericMonetMask {
  /** Input is a completed mask. Adaptive child expansion has already happened upstream. */
  fun insetFullBleed(mask: IntArray, size: Int, clipAlpha: IntArray? = null,
    check: () -> Unit = {}): IntArray {
    require(size in 1..512 && mask.size == size * size && (clipAlpha == null || clipAlpha.size == mask.size))
    if (size < 16) return mask
    // Move the visible, completed silhouette inward, including its final outer shape.
    // Minimum coverage keeps already clipped antialiased edges from being multiplied twice.
    fun alpha(index: Int): Int = min(mask[index] ushr 24, clipAlpha?.get(index) ?: 255)
    val band = max(1, size / 10)
    val middle = size / 5 until size - size / 5
    var left = 0; var right = 0; var top = 0; var bottom = 0
    var visible = 0
    for (y in 0 until size) {
      check()
      for (x in 0 until size) {
        if (alpha(y * size + x) < 64) continue
        visible++
        if (y in middle) {
          if (x < band) left++
          if (x >= size - band) right++
        }
        if (x in middle) {
          if (y < band) top++
          if (y >= size - band) bottom++
        }
      }
    }
    val threshold = max(1, band * middle.count() / 6)
    // Opposite occupied edge bands distinguish full artwork from a small protruding detail.
    if (visible < mask.size / 8 ||
      !((left >= threshold && right >= threshold) || (top >= threshold && bottom >= threshold))) return mask
    val inset = (size * .20f).roundToInt()
    val inner = size - 2 * inset
    val result = IntArray(mask.size) { 0x00ffffff }
    for (y in 0 until inner) {
      check()
      val sy = ((y + .5f) * size / inner - .5f).coerceIn(0f, size - 1f)
      val y0 = sy.toInt(); val y1 = (y0 + 1).coerceAtMost(size - 1)
      val fy = sy - y0
      for (x in 0 until inner) {
        val sx = ((x + .5f) * size / inner - .5f).coerceIn(0f, size - 1f)
        val x0 = sx.toInt(); val x1 = (x0 + 1).coerceAtMost(size - 1)
        val fx = sx - x0
        val a = alpha(y0 * size + x0) * (1 - fx) + alpha(y0 * size + x1) * fx
        val b = alpha(y1 * size + x0) * (1 - fx) + alpha(y1 * size + x1) * fx
        result[(y + inset) * size + x + inset] = ((a * (1 - fy) + b * fy).roundToInt() shl 24) or 0x00ffffff
      }
    }
    return result
  }

  fun background(pixels: IntArray, size: Int, check: () -> Unit = {}): IntArray {
    require(size in 1..512 && pixels.size == size * size)
    val radius = size * 0.22f
    return IntArray(pixels.size) { i ->
      if (i % size == 0) check()
      val x = i % size + 0.5f
      val y = i / size + 0.5f
      val dx = max(radius - x, max(0f, x - (size - radius)))
      val dy = max(radius - y, max(0f, y - (size - radius)))
      val coverage = (radius + 0.5f - sqrt(dx * dx + dy * dy)).coerceIn(0f, 1f)
      (((pixels[i] ushr 24) * coverage).roundToInt() shl 24) or 0x00ffffff
    }
  }

  fun foreground(
    pixels: IntArray, size: Int, check: () -> Unit = {},
  ): IntArray? = foreground(pixels, size, plate = null, check = check)

  fun foreground(
    pixels: IntArray, size: Int, plate: IntArray?, check: () -> Unit = {},
  ): IntArray? {
    require(size in 1..512 && pixels.size == size * size && (plate == null || plate.size == pixels.size))
    FlatIconStencil.prove(pixels, size, check)?.let { stencil ->
      val effectivePlate = plate ?: background(pixels, size, check)
      return IntArray(pixels.size) { i ->
        if (i % size == 0) check()
        val alpha = ((effectivePlate[i] ushr 24) * (stencil.ink[i].toInt() and 255) + 127) / 255
        (alpha shl 24) or 0x00ffffff
      }
    }
    val band = size / 8 + 1
    val border = IntArray(4096)
    var borderCount = 0
    fun bucket(c: Int) = ((c ushr 20 and 15) shl 8) or
      ((c ushr 12 and 15) shl 4) or (c ushr 4 and 15)
    var transparent = 0
    for (y in 0 until size) {
      check()
      for (x in 0 until size) {
        val c = pixels[y * size + x]
        if (c ushr 24 < 32) transparent++
        if ((x < band || x >= size - band || y < band || y >= size - band) && c ushr 24 >= 224) {
          border[bucket(c)]++
          borderCount++
        }
      }
    }
    // A cutout with no opaque plate already supplies its own foreground silhouette.
    val cutout = borderCount == 0 && transparent > pixels.size / 4
    val dominant = border.indices.maxBy { border[it] }
    if (!cutout && borderCount == 0) return null
    val effectivePlate = plate ?: background(pixels, size, check)
    if (cutout) {
      if (pixels.none { it ushr 24 >= 32 }) return null
      layeredForeground(pixels, composite = null, plate = IntArray(pixels.size) { -1 }, size = size, check = check)
        ?.let { return clipToPlate(it, effectivePlate) }
      return IntArray(pixels.size) { effectivePlate[it] or 0xffffff }
    }
    // Floating shaped icons (e.g. circles, padlocks, folders, shields on transparent canvas)
    // graze the outer band slightly yet have no rectangular plate.
    if (transparent * 5 > pixels.size && borderCount * 10 < pixels.size) {
      // First check whether the shaped object is a uniform colored plate enclosing a higher-contrast
      // inner mark (e.g. Pixel circular icons or Material circle/folder badges): extract the inner
      // glyph cleanly instead of inverting the entire disk into solid foreground.
      extractFloatingPlateMark(pixels, size, effectivePlate, check)?.let { return it }
      layeredForeground(pixels, composite = null, plate = IntArray(pixels.size) { -1 }, size = size, check = check)
        ?.let { return clipToPlate(it, effectivePlate) }
    }
    val br = (dominant ushr 8 and 15) * 17
    val bg = (dominant ushr 4 and 15) * 17
    val bb = (dominant and 15) * 17
    val contrasts = IntArray(pixels.size)
    val histogram = IntArray(256)
    var uniform = 0
    for (y in 0 until size) {
      check()
      for (x in 0 until size) {
        val i = y * size + x
        val c = pixels[i]
        val contrast = distance(c, br, bg, bb)
        contrasts[i] = contrast
        if (c ushr 24 >= 32) histogram[contrast]++
        if (contrast <= 20 && c ushr 24 >= 224 &&
          (x < band || x >= size - band || y < band || y >= size - band)) uniform++
      }
    }
    val smooth = uniform * 100 < borderCount * 92
    var usedSmooth = false
    var floor = 12
    if (smooth) {
      val plane = smoothPlate(pixels, size, hasTransparent = transparent > 0, check = check)
      if (plane != null) {
        usedSmooth = true
        floor = plane.noise
        histogram.fill(0)
        for (i in pixels.indices) {
          if (i % size == 0) check()
          contrasts[i] = plane.distance(pixels[i], i % size, i / size)
          if (pixels[i] ushr 24 >= 32) histogram[contrasts[i]]++
        }
      } else if (uniform * 100 < borderCount * 65) {
        // Reject split panels, photos, and unmodeled multi-color borders rather than producing blobs.
        return null
      }
    }

    // Trim outliers relative to the mark, not the entire canvas.
    var remaining = (24..255).sumOf { histogram[it] } / 50
    var peak = 255
    while (peak > 0 && remaining >= histogram[peak]) remaining -= histogram[peak--]
    if (peak < 24 || peak <= floor) return null
    val extracted = contrasts
    for (i in pixels.indices) {
      if (i % size == 0) check()
      val alpha = if (pixels[i] ushr 24 == 0) 0 else
        ((contrasts[i] - floor) * 255 / (peak - floor)).coerceIn(0, 255)
      extracted[i] = (alpha shl 24) or (pixels[i] and 0xffffff)
    }
    if (isMultiColorArtwork(extracted)) {
      layeredForeground(extracted, if (usedSmooth) null else pixels, effectivePlate, size, check)?.let { return it }
    }
    var interior = 0
    var solid = 0
    var clear = 0
    for (i in extracted.indices) {
      val a = effectivePlate[i] ushr 24
      val mask = (a * (extracted[i] ushr 24) + 127) / 255
      if (a >= 224) {
        interior++
        if (mask >= 200) solid++
        if (mask <= 32) clear++
      }
      extracted[i] = (mask shl 24) or 0xffffff
    }
    if (solid * 100 > interior * 92 && clear * 100 < interior * 4) return null
    return extracted
  }

  private fun extractFloatingPlateMark(
    pixels: IntArray, size: Int, plate: IntArray, check: () -> Unit,
  ): IntArray? {
    val ringBucket = IntArray(4096)
    var ringCount = 0
    var opaqueCount = 0
    for (y in 0 until size) {
      check()
      for (x in 0 until size) {
        val i = y * size + x
        val c = pixels[i]
        if (c ushr 24 < 224) continue
        opaqueCount++
        val onRim = x == 0 || x == size - 1 || y == 0 || y == size - 1 ||
          pixels[i - 1] ushr 24 < 224 || pixels[i + 1] ushr 24 < 224 ||
          pixels[i - size] ushr 24 < 224 || pixels[i + size] ushr 24 < 224
        if (onRim) {
          val b = ((c ushr 20 and 15) shl 8) or ((c ushr 12 and 15) shl 4) or (c ushr 4 and 15)
          ringBucket[b]++
          ringCount++
        }
      }
    }
    if (ringCount < 16 || opaqueCount < 32) return null
    val dominant = ringBucket.indices.maxBy { ringBucket[it] }
    val br = (dominant ushr 8 and 15) * 17
    val bg = (dominant ushr 4 and 15) * 17
    val bb = (dominant and 15) * 17
    var ringUniform = 0
    val contrasts = IntArray(pixels.size)
    val histogram = IntArray(256)
    var markCount = 0
    for (y in 0 until size) {
      check()
      for (x in 0 until size) {
        val i = y * size + x
        val c = pixels[i]
        if (c ushr 24 < 32) continue
        val d = distance(c, br, bg, bb)
        contrasts[i] = d
        histogram[d]++
        if (d >= 36 && c ushr 24 >= 192) markCount++
        if (c ushr 24 >= 224 && d <= 28) {
          val onRim = x == 0 || x == size - 1 || y == 0 || y == size - 1 ||
            pixels[i - 1] ushr 24 < 224 || pixels[i + 1] ushr 24 < 224 ||
            pixels[i - size] ushr 24 < 224 || pixels[i + size] ushr 24 < 224
          if (onRim) ringUniform++
        }
      }
    }
    // Require a mostly uniform outer ring enclosing a crisp inner mark (1%..55% of opaque body).
    if (ringUniform * 100 < ringCount * 72) return null
    if (markCount * 100 < opaqueCount || markCount * 100 > opaqueCount * 55) return null
    var remaining = (24..255).sumOf { histogram[it] } / 50
    var peak = 255
    while (peak > 0 && remaining >= histogram[peak]) remaining -= histogram[peak--]
    if (peak < 36) return null
    val floor = 20
    if (peak <= floor) return null
    val extracted = IntArray(pixels.size) { i ->
      val a = pixels[i] ushr 24
      val alpha = if (a < 32) 0 else ((contrasts[i] - floor) * 255 / (peak - floor)).coerceIn(0, 255)
      (alpha shl 24) or (pixels[i] and 0xffffff)
    }
    if (isMultiColorArtwork(extracted)) {
      layeredForeground(extracted, null, plate, size, check)?.let { return it }
    }
    return IntArray(pixels.size) { i ->
      val a = minOf(plate[i] ushr 24, extracted[i] ushr 24)
      (a shl 24) or 0x00ffffff
    }
  }

  private fun clipToPlate(mask: IntArray, plate: IntArray): IntArray =
    IntArray(mask.size) { i ->
      val a = minOf(mask[i] ushr 24, plate[i] ushr 24)
      (a shl 24) or 0x00ffffff
    }

  private fun distance(pixel: Int, r: Int, g: Int, b: Int) =
    maxOf(abs((pixel ushr 16 and 255) - r), abs((pixel ushr 8 and 255) - g), abs((pixel and 255) - b))

  private fun percentile(histogram: IntArray, count: Int, percent: Int): Int {
    var left = (count * percent + 99) / 100
    for (i in histogram.indices) {
      left -= histogram[i]
      if (left <= 0) return i
    }
    return histogram.lastIndex
  }

  private class QuadChannel(private val c: DoubleArray) {
    fun at(u: Double, v: Double): Int =
      (c[0] + c[1] * u + c[2] * v + c[3] * u * u + c[4] * u * v + c[5] * v * v)
        .roundToInt().coerceIn(0, 255)
  }

  private class SmoothPlate(
    private val r: QuadChannel,
    private val g: QuadChannel,
    private val b: QuadChannel,
    private val scale: Double,
  ) {
    var noise = 12
    fun distance(pixel: Int, x: Int, y: Int): Int {
      val u = x * scale - 1.0
      val v = y * scale - 1.0
      return distance(pixel, r.at(u, v), g.at(u, v), b.at(u, v))
    }
  }

  private fun solveQuadraticChannels(
    sample: IntArray, queue: IntArray, count: Int, side: Int, coord: IntArray, size: Int, check: () -> Unit,
  ): SmoothPlate? {
    val scale = 2.0 / max(1, size - 1)
    val a = Array(6) { DoubleArray(6) }
    val rhs = Array(6) { DoubleArray(3) }
    val f = DoubleArray(6)
    f[0] = 1.0
    var minR = 255; var maxR = 0; var minG = 255; var maxG = 0; var minB = 255; var maxB = 0
    for (k in 0 until count) {
      if (k % 1024 == 0) check()
      val i = queue[k]
      val u = coord[i % side] * scale - 1.0
      val v = coord[i / side] * scale - 1.0
      f[1] = u; f[2] = v; f[3] = u * u; f[4] = u * v; f[5] = v * v
      val px = sample[i]
      val rInt = px ushr 16 and 255; val gInt = px ushr 8 and 255; val bInt = px and 255
      if (rInt < minR) minR = rInt; if (rInt > maxR) maxR = rInt
      if (gInt < minG) minG = gInt; if (gInt > maxG) maxG = gInt
      if (bInt < minB) minB = bInt; if (bInt > maxB) maxB = bInt
      val rVal = rInt.toDouble()
      val gVal = gInt.toDouble()
      val bVal = bInt.toDouble()
      for (row in 0 until 6) {
        val fr = f[row]
        for (col in row until 6) a[row][col] += fr * f[col]
        rhs[row][0] += fr * rVal
        rhs[row][1] += fr * gVal
        rhs[row][2] += fr * bVal
      }
    }
    for (row in 0 until 6) for (col in 0 until row) a[row][col] = a[col][row]
    // Try full 6-term quadratic fit if center extrapolation stays bounded; otherwise fall back to linear.
    fun withinBounds(coefs: Array<DoubleArray>): Boolean {
      val mins = intArrayOf(minR, minG, minB)
      val maxs = intArrayOf(maxR, maxG, maxB)
      for (gy in -1..1) {
        val v = gy * 0.5
        for (gx in -1..1) {
          val u = gx * 0.5
          for (ch in 0..2) {
            val c = coefs[ch]
            val p = c[0] + c[1] * u + c[2] * v + c[3] * u * u + c[4] * u * v + c[5] * v * v
            if (p < mins[ch] - 48.0 || p > maxs[ch] + 48.0) return false
          }
        }
      }
      return true
    }
    val quad = solveLinearSystem(a, rhs, 6)?.takeIf(::withinBounds)
    val coefs = quad ?: solveLinearSystem(a, rhs, 3)?.let { lin ->
      Array(3) { ch -> DoubleArray(6) { j -> if (j < 3) lin[ch][j] else 0.0 } }
    } ?: return null
    return SmoothPlate(QuadChannel(coefs[0]), QuadChannel(coefs[1]), QuadChannel(coefs[2]), scale)
  }

  private fun solveLinearSystem(matrix: Array<DoubleArray>, rhs: Array<DoubleArray>, n: Int): Array<DoubleArray>? {
    val m = Array(n) { r ->
      DoubleArray(n + 3) { c -> if (c < n) matrix[r][c] else rhs[r][c - n] }
    }
    for (col in 0 until n) {
      var pivot = col
      var best = abs(m[col][col])
      for (r in col + 1 until n) {
        val cand = abs(m[r][col])
        if (cand > best) { best = cand; pivot = r }
      }
      if (best < 1e-10) return null
      if (pivot != col) {
        val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
      }
      val div = m[col][col]
      for (j in col until n + 3) m[col][j] /= div
      for (r in 0 until n) {
        if (r == col) continue
        val factor = m[r][col]
        if (factor == 0.0) continue
        for (j in col until n + 3) m[r][j] -= factor * m[col][j]
      }
    }
    return Array(3) { ch -> DoubleArray(n) { r -> m[r][n + ch] } }
  }

  private fun smoothPlate(pixels: IntArray, size: Int, hasTransparent: Boolean, check: () -> Unit): SmoothPlate? {
    val side = min(size, 128)
    val coord = IntArray(side) { it * (size - 1) / max(1, side - 1) }
    val sample = IntArray(side * side) { pixels[coord[it / side] * size + coord[it % side]] }
    val rimDepth = if (hasTransparent) (side / 48).coerceIn(1, 3) else 0
    val outerDist = IntArray(sample.size) { -1 }
    val rimQueue = IntArray(sample.size)
    var rimTail = 0
    for (i in sample.indices) {
      if (sample[i] ushr 24 < 224) continue
      val x = i % side
      if (x == 0 || x == side - 1 || i < side || i >= sample.size - side ||
        sample[i - 1] ushr 24 < 224 || sample[i + 1] ushr 24 < 224 ||
        sample[i - side] ushr 24 < 224 || sample[i + side] ushr 24 < 224) {
        outerDist[i] = 0
        rimQueue[rimTail++] = i
      }
    }
    var rHead = 0
    while (rHead < rimTail) {
      if (rHead % 512 == 0) check()
      val i = rimQueue[rHead++]
      val d = outerDist[i]
      if (d >= rimDepth) continue
      val x = i % side
      fun step(j: Int) {
        if (sample[j] ushr 24 >= 224 && outerDist[j] < 0) {
          outerDist[j] = d + 1
          rimQueue[rimTail++] = j
        }
      }
      if (x > 0) step(i - 1)
      if (x < side - 1) step(i + 1)
      if (i >= side) step(i - side)
      if (i + side < sample.size) step(i + side)
    }
    val ring = BooleanArray(sample.size)
    var rim = 0
    for (k in 0 until rimTail) {
      val i = rimQueue[k]
      if (outerDist[i] == rimDepth) {
        ring[i] = true
        rim++
      }
    }
    if (rim == 0) {
      for (k in 0 until rimTail) {
        val i = rimQueue[k]
        if (outerDist[i] == 0) {
          ring[i] = true
          rim++
        }
      }
    }
    if (rim == 0) return null
    // A single smooth region must account for the inset rim, even on a rounded plate.
    val seen = BooleanArray(sample.size)
    val queue = IntArray(sample.size)
    for (seed in sample.indices) {
      if (!ring[seed] || seen[seed]) continue
      var head = 0
      var count = 1
      var coverage = 0
      queue[0] = seed
      seen[seed] = true
      while (head < count) {
        if (head % 256 == 0) check()
        val i = queue[head++]
        if (ring[i]) coverage++
        val c = sample[i]
        fun visit(j: Int) {
          if (seen[j] || sample[j] ushr 24 < 224 || (rimDepth > 0 && outerDist[j] in 0 until rimDepth) ||
            distance(sample[j], c ushr 16 and 255, c ushr 8 and 255, c and 255) > 6) return
          seen[j] = true
          queue[count++] = j
        }
        if (i % side > 0) visit(i - 1)
        if (i % side < side - 1) visit(i + 1)
        if (i >= side) visit(i - side)
        if (i + side < sample.size) visit(i + side)
      }
      if (coverage * 10 < rim * 7) continue

      val plate = solveQuadraticChannels(sample, queue, count, side, coord, size, check) ?: return null
      val residuals = IntArray(256)
      for (k in 0 until count) {
        val i = queue[k]
        residuals[plate.distance(sample[i], coord[i % side], coord[i / side])]++
      }
      if (percentile(residuals, count, 88) > 18) return null
      plate.noise = percentile(residuals, count, 92).coerceIn(12, 28)
      return plate
    }
    return null
  }

  /**
   * Extracts a monochrome alpha mask from an authored foreground layer.
   *
   * Single-color / softly shaded components keep their exact authored alpha silhouette.
   * Multi-color components preserve internal brand geometry instead of collapsing into a
   * featureless silhouette blob: components with a dominant body carve high-contrast
   * interior details out of that body, while multi-color collages (e.g. overlapping petals)
   * use border-contrast masked strictly by the foreground alpha (avoiding background haze)
   * or luminance shading.
   */
  fun layeredForeground(
    foreground: IntArray, plate: IntArray, size: Int, check: () -> Unit,
  ): IntArray? = layeredForeground(foreground, composite = null, plate = plate, size = size, check = check)

  fun layeredForeground(
    foreground: IntArray,
    composite: IntArray?,
    plate: IntArray,
    size: Int,
    check: () -> Unit,
  ): IntArray? {
    require(size in 1..512 && foreground.size == size * size && plate.size == foreground.size &&
      (composite == null || composite.size == foreground.size))
    var interior = 0
    val alphas = IntArray(256)
    for (i in foreground.indices) {
      if (i % size == 0) check()
      if (plate[i] ushr 24 >= 224) {
        interior++
        alphas[foreground[i] ushr 24]++
      }
    }
    if (interior == 0 || (64..255).sumOf { alphas[it] } * 100 < interior) return null
    val source = if ((0..8).sumOf { alphas[it] } * 10 < interior) {
      val haze = (0..40).sumOf { alphas[it] }
      val core = (160..255).sumOf { alphas[it] }
      if (haze * 100 < interior * 35 || core * 100 !in interior * 5..interior * 88) return null
      val floor = percentile(alphas, interior, 25).coerceAtMost(40)
      IntArray(foreground.size) { i ->
        val alpha = (((foreground[i] ushr 24) - floor) * 255 / (255 - floor)).coerceIn(0, 255)
        (alpha shl 24) or (foreground[i] and 0xffffff)
      }
    } else foreground

    // Compute composite border contrast lazily only if a multi-color collage component needs it.
    var bgReady = false
    var bgPeak = 0
    var bgContrasts: IntArray? = null
    fun ensureBorderContrast() {
      if (bgReady) return
      bgReady = true
      val src = composite ?: return
      val border = IntArray(4096)
      var borderCount = 0
      val band = size / 8 + 1
      for (y in 0 until size) {
        check()
        for (x in 0 until size) {
          val c = src[y * size + x]
          if ((x < band || x >= size - band || y < band || y >= size - band) && c ushr 24 >= 224) {
            val b = ((c ushr 20 and 15) shl 8) or ((c ushr 12 and 15) shl 4) or (c ushr 4 and 15)
            border[b]++
            borderCount++
          }
        }
      }
      if (borderCount == 0) return
      val dominant = border.indices.maxBy { border[it] }
      val br = (dominant ushr 8 and 15) * 17
      val bg = (dominant ushr 4 and 15) * 17
      val bb = (dominant and 15) * 17
      val contrasts = IntArray(src.size)
      val histogram = IntArray(256)
      var count = 0
      for (i in src.indices) {
        if (i % size == 0) check()
        val fgAlpha = source[i] ushr 24
        if (fgAlpha < 16) continue
        val c = src[i]
        val d = max(abs((c ushr 16 and 255) - br),
          max(abs((c ushr 8 and 255) - bg), abs((c and 255) - bb)))
        contrasts[i] = d
        if (fgAlpha >= 32) {
          histogram[d]++
          count++
        }
      }
      var remaining = count / 50
      var peak = 255
      while (peak > 0 && remaining >= histogram[peak]) remaining -= histogram[peak--]
      bgPeak = peak
      bgContrasts = contrasts
    }

    val n = foreground.size
    val result = IntArray(n) { i ->
      val a = minOf(source[i] ushr 24, plate[i] ushr 24)
      if (a < 24) (a shl 24) or 0x00ffffff else 0x00ffffff
    }
    val visited = BooleanArray(n)
    val queue = IntArray(n)
    val buckets = IntArray(32 * 32 * 32)
    val touchedBuckets = IntArray(min(n, 32 * 32 * 32))
    val histogram = IntArray(256)

    for (start in 0 until n) {
      if (start % size == 0) check()
      if (visited[start] || (source[start] ushr 24) < 24) continue
      // Connected component BFS (8-neighborhood) over visible foreground pixels.
      var head = 0
      var tail = 0
      visited[start] = true
      queue[tail++] = start
      while (head < tail) {
        val cur = queue[head++]
        if (head and 255 == 0) check()
        val cx = cur % size
        val cy = cur / size
        for (y in max(0, cy - 1)..min(size - 1, cy + 1)) {
          for (x in max(0, cx - 1)..min(size - 1, cx + 1)) {
            val ni = y * size + x
            if (!visited[ni] && source[ni] ushr 24 >= 24) {
              visited[ni] = true
              queue[tail++] = ni
            }
          }
        }
      }

      // Collect opaque core (fallback to >= 48 alpha for translucent glass icons like SMS).
      var coreThreshold = 192
      var coreCount = 0
      for (k in 0 until tail) if ((source[queue[k]] ushr 24) >= 192) coreCount++
      if (coreCount < max(4, tail / 4)) {
        coreThreshold = 48
        coreCount = 0
        for (k in 0 until tail) if ((source[queue[k]] ushr 24) >= 48) coreCount++
      }
      if (coreCount == 0) {
        for (k in 0 until tail) {
          val idx = queue[k]
          result[idx] = (minOf(source[idx] ushr 24, plate[idx] ushr 24) shl 24) or 0x00ffffff
        }
        continue
      }

      // Find dominant 5-bit quantized RGB bucket in this component.
      var touchedCount = 0
      var bestBucket = 0
      var bestBucketCount = 0
      for (k in 0 until tail) {
        val c = source[queue[k]]
        if (c ushr 24 < coreThreshold) continue
        val b = ((c ushr 19 and 31) shl 10) or ((c ushr 11 and 31) shl 5) or (c ushr 3 and 31)
        val count = buckets[b] + 1
        if (count == 1) touchedBuckets[touchedCount++] = b
        buckets[b] = count
        if (count > bestBucketCount) {
          bestBucketCount = count
          bestBucket = b
        }
      }
      for (t in 0 until touchedCount) buckets[touchedBuckets[t]] = 0

      val dr0 = (bestBucket ushr 10 and 31) * 8 + 4
      val dg0 = (bestBucket ushr 5 and 31) * 8 + 4
      val db0 = (bestBucket and 31) * 8 + 4
      var sr = 0L; var sg = 0L; var sb = 0L; var sc = 0
      for (k in 0 until tail) {
        val c = source[queue[k]]
        if (c ushr 24 < coreThreshold) continue
        val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
        if (max(abs(r - dr0), max(abs(g - dg0), abs(b - db0))) <= 32) {
          sr += r; sg += g; sb += b; sc++
        }
      }
      val dr = if (sc > 0) (sr / sc).toInt() else dr0
      val dg = if (sc > 0) (sg / sc).toInt() else dg0
      val db = if (sc > 0) (sb / sc).toInt() else db0

      histogram.fill(0)
      var detailCount = 0
      for (k in 0 until tail) {
        val c = source[queue[k]]
        if (c ushr 24 < coreThreshold) continue
        val dist = max(abs((c ushr 16 and 255) - dr),
          max(abs((c ushr 8 and 255) - dg), abs((c and 255) - db)))
        histogram[dist]++
        if (dist >= 42) detailCount++
      }
      var remaining = coreCount / 50
      var peak = 255
      while (peak > 0 && remaining >= histogram[peak]) remaining -= histogram[peak--]

      // 1. Single-color or softly shaded component: keep authored alpha verbatim.
      if (peak < 48 || detailCount * 100 < coreCount * 3) {
        for (k in 0 until tail) {
          val idx = queue[k]
          result[idx] = (minOf(source[idx] ushr 24, plate[idx] ushr 24) shl 24) or 0x00ffffff
        }
        continue
      }

      // 2. Dominant-body component with enclosed interior details (Settings gear, WeType P+, JD face, Calculator =, Cainiao):
      if (sc * 100 >= coreCount * 42) {
        // Detect 3-tone components that have a dominant body, a primary dark/contrasting cutout,
        // AND a distinct third accent color (e.g. Cainiao: white body + black visor + cyan smile/feet).
        var nonBodyCount = 0
        var cutTouched = 0
        var cutBestBucket = 0
        var cutBestCount = 0
        for (k in 0 until tail) {
          val c = source[queue[k]]
          if (c ushr 24 < coreThreshold) continue
          val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
          if (max(abs(r - dr), max(abs(g - dg), abs(b - db))) < 48) continue
          nonBodyCount++
          val bk = ((r ushr 3 and 31) shl 10) or ((g ushr 3 and 31) shl 5) or (b ushr 3 and 31)
          val count = buckets[bk] + 1
          if (count == 1) touchedBuckets[cutTouched++] = bk
          buckets[bk] = count
          if (count > cutBestCount) {
            cutBestCount = count
            cutBestBucket = bk
          }
        }
        for (t in 0 until cutTouched) buckets[touchedBuckets[t]] = 0

        var hasThirdTone = false
        var kr = 0; var kg = 0; var kb = 0
        if (cutBestCount > 0 && nonBodyCount * 100 >= coreCount * 12) {
          val kr0 = (cutBestBucket ushr 10 and 31) * 8 + 4
          val kg0 = (cutBestBucket ushr 5 and 31) * 8 + 4
          val kb0 = (cutBestBucket and 31) * 8 + 4
          var ksr = 0L; var ksg = 0L; var ksb = 0L; var ksc = 0
          for (k in 0 until tail) {
            val c = source[queue[k]]
            if (c ushr 24 < coreThreshold) continue
            val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
            if (max(abs(r - dr), max(abs(g - dg), abs(b - db))) < 48) continue
            if (max(abs(r - kr0), max(abs(g - kg0), abs(b - kb0))) <= 36) {
              ksr += r; ksg += g; ksb += b; ksc++
            }
          }
          kr = if (ksc > 0) (ksr / ksc).toInt() else kr0
          kg = if (ksc > 0) (ksg / ksc).toInt() else kg0
          kb = if (ksc > 0) (ksb / ksc).toInt() else kb0
          var thirdCount = 0
          for (k in 0 until tail) {
            val c = source[queue[k]]
            if (c ushr 24 < coreThreshold) continue
            val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
            val dBody = max(abs(r - dr), max(abs(g - dg), abs(b - db)))
            val dCut = max(abs(r - kr), max(abs(g - kg), abs(b - kb)))
            if (dBody >= 64 && dCut >= 84) thirdCount++
          }
          if (ksc * 100 >= nonBodyCount * 40 && thirdCount * 100 >= coreCount * 3) {
            hasThirdTone = true
          }
        }

        val denom = max(36f, (peak - 20).toFloat())
        for (k in 0 until tail) {
          val idx = queue[k]
          val c = source[idx]
          val a = minOf(c ushr 24, plate[idx] ushr 24)
          val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
          val dist = max(abs(r - dr), max(abs(g - dg), abs(b - db)))
          val knockout = ((dist - 20f) / denom).coerceIn(0f, 1f)
          var factor = 1f - knockout
          if (hasThirdTone && knockout > 0.2f) {
            val dCut = max(abs(r - kr), max(abs(g - kg), abs(b - kb)))
            val accent = ((dCut - 36f) / 84f).coerceIn(0f, 1f)
            factor = max(factor, accent * 0.88f)
          }
          val outAlpha = (a * factor).roundToInt()
          result[idx] = (outAlpha shl 24) or 0x00ffffff
        }
        continue
      }

      // 3. Multi-color collage component (Gallery 7 petals, Outlook, Weibo):
      ensureBorderContrast()
      val contrasts = bgContrasts
      var usedBorder = false
      if (contrasts != null && bgPeak >= 36) {
        histogram.fill(0)
        var bgCore = 0
        for (k in 0 until tail) {
          val idx = queue[k]
          if ((source[idx] ushr 24) >= coreThreshold) {
            histogram[contrasts[idx]]++
            bgCore++
          }
        }
        if (bgCore >= 8) {
          var remLo = bgCore * 8 / 100
          var p08 = 0
          while (p08 < 255 && remLo >= histogram[p08]) remLo -= histogram[p08++]
          var remHi = bgCore * 8 / 100
          var p92 = 255
          while (p92 > 0 && remHi >= histogram[p92]) remHi -= histogram[p92--]
          if (p92 - p08 >= 48) {
            val denom = max(24f, (bgPeak - 12).toFloat())
            for (k in 0 until tail) {
              val idx = queue[k]
              val a = minOf(source[idx] ushr 24, plate[idx] ushr 24)
              val t = ((contrasts[idx] - 12f) / denom).coerceIn(0f, 1f)
              result[idx] = ((a * t).roundToInt() shl 24) or 0x00ffffff
            }
            usedBorder = true
          }
        }
      }
      if (!usedBorder) {
        histogram.fill(0)
        var lumCore = 0
        for (k in 0 until tail) {
          val c = source[queue[k]]
          if (c ushr 24 >= coreThreshold) {
            val lum = ((c ushr 16 and 255) * 77 + (c ushr 8 and 255) * 150 + (c and 255) * 29) ushr 8
            histogram[lum]++
            lumCore++
          }
        }
        var remLo = lumCore / 20
        var lo = 0
        while (lo < 255 && remLo >= histogram[lo]) remLo -= histogram[lo++]
        var remHi = lumCore / 20
        var hi = 255
        while (hi > 0 && remHi >= histogram[hi]) remHi -= histogram[hi--]
        val span = max(32f, (hi - lo).toFloat())
        for (k in 0 until tail) {
          val idx = queue[k]
          val c = source[idx]
          val a = minOf(c ushr 24, plate[idx] ushr 24)
          val lum = ((c ushr 16 and 255) * 77 + (c ushr 8 and 255) * 150 + (c and 255) * 29) ushr 8
          val t = ((lum - lo) / span).coerceIn(0f, 1f)
          result[idx] = ((a * (0.15f + 0.85f * t)).roundToInt() shl 24) or 0x00ffffff
        }
      }
    }
    return result
  }

  /**
   * True when opaque pixels carry multiple high-contrast RGB colors rather than a monochrome
   * stencil (used to detect apps that point `<monochrome>` at full-color foreground artwork).
   */
  internal fun isMultiColorArtwork(pixels: IntArray): Boolean {
    var coreThreshold = 192
    var coreCount = 0
    for (c in pixels) if (c ushr 24 >= 192) coreCount++
    if (coreCount < 16) {
      coreThreshold = 48
      coreCount = 0
      for (c in pixels) if (c ushr 24 >= 48) coreCount++
    }
    if (coreCount < 16) return false
    val buckets = IntArray(32 * 32 * 32)
    var bestBucket = 0
    var bestCount = 0
    for (c in pixels) {
      if (c ushr 24 < coreThreshold) continue
      val bk = ((c ushr 19 and 31) shl 10) or ((c ushr 11 and 31) shl 5) or (c ushr 3 and 31)
      val count = buckets[bk] + 1
      buckets[bk] = count
      if (count > bestCount) {
        bestCount = count
        bestBucket = bk
      }
    }
    val dr0 = (bestBucket ushr 10 and 31) * 8 + 4
    val dg0 = (bestBucket ushr 5 and 31) * 8 + 4
    val db0 = (bestBucket and 31) * 8 + 4
    var sr = 0L; var sg = 0L; var sb = 0L; var sc = 0
    for (c in pixels) {
      if (c ushr 24 < coreThreshold) continue
      val r = c ushr 16 and 255; val g = c ushr 8 and 255; val b = c and 255
      if (max(abs(r - dr0), max(abs(g - dg0), abs(b - db0))) <= 32) {
        sr += r; sg += g; sb += b; sc++
      }
    }
    val dr = if (sc > 0) (sr / sc).toInt() else dr0
    val dg = if (sc > 0) (sg / sc).toInt() else dg0
    val db = if (sc > 0) (sb / sc).toInt() else db0
    val histogram = IntArray(256)
    var detailCount = 0
    for (c in pixels) {
      if (c ushr 24 < coreThreshold) continue
      val dist = max(abs((c ushr 16 and 255) - dr),
        max(abs((c ushr 8 and 255) - dg), abs((c and 255) - db)))
      histogram[dist]++
      if (dist >= 48) detailCount++
    }
    var remaining = coreCount / 50
    var peak = 255
    while (peak > 0 && remaining >= histogram[peak]) remaining -= histogram[peak--]
    return peak >= 56 && detailCount * 100 >= coreCount * 4
  }
}
