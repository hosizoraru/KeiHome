package os.kei.hyper.home.iconpack.perfect

import kotlin.math.*
import os.kei.hyper.home.iconpack.perfect.PerfectNightColor as Color

internal object PerfectNightScene {
  enum class BgKind { ALREADY_DARK, LIGHT_NEUTRAL, PALE_TINTED, BRAND_COLORED, COMPLEX_SCENE }
  enum class NightMode { PRESERVE, BRAND_TRANSFER, NEUTRAL_PLATE, BRAND_DARK_PLATE, ARTWORK_TONEMAP }

  sealed interface BackgroundField {
    fun sample(u: Float, v: Float): Int
  }

  class RawLayerField(val pixels: IntArray, val width: Int, val height: Int) : BackgroundField {
    override fun sample(u: Float, v: Float) =
      pixels[(v * (height - 1)).roundToInt() * width + (u * (width - 1)).roundToInt()] and 0xffffff
  }

  class Solid(val color: Int) : BackgroundField {
    override fun sample(u: Float, v: Float) = color
  }

  class AffinePlane(private val red: FloatArray, private val green: FloatArray,
    private val blue: FloatArray) : BackgroundField {
    override fun sample(u: Float, v: Float): Int {
      fun channel(c: FloatArray) = (c[0] + c[1] * u + c[2] * v).roundToInt().coerceIn(0, 255)
      return (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
    }
  }

  class QuadraticPlane(private val red: FloatArray, private val green: FloatArray,
    private val blue: FloatArray) : BackgroundField {
    override fun sample(u: Float, v: Float): Int {
      val su = u * 2f - 1f
      val sv = v * 2f - 1f
      fun channel(c: FloatArray) =
        (c[0] + c[1] * su + c[2] * sv + c[3] * su * su + c[4] * su * sv + c[5] * sv * sv)
          .roundToInt().coerceIn(0, 255)
      return (channel(red) shl 16) or (channel(green) shl 8) or channel(blue)
    }
  }

  open class Bilinear(private val nodes: IntArray, private val size: Int = 2) : BackgroundField {
    override fun sample(u: Float, v: Float): Int {
      val x = u * (size - 1)
      val y = v * (size - 1)
      val left = min(x.toInt(), size - 2)
      val top = min(y.toInt(), size - 2)
      val i = top * size + left
      return Color.mix(Color.mix(nodes[i], nodes[i + 1], x - left),
        Color.mix(nodes[i + size], nodes[i + size + 1], x - left), y - top)
    }
  }

  class Grid16(nodes: IntArray) : Bilinear(nodes, 16)

  data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left + 1
    val height get() = bottom - top + 1
  }

  data class Background(val kind: BgKind, val field: BackgroundField, val median: Int,
    val tintA: Float, val tintB: Float, val multiHue: Boolean, val bounds: Bounds)

  data class Mark(val bounds: Bounds, val mono: Boolean, val lightness: Float,
    val thin: Boolean, val card: Boolean, val baked: Boolean)

  data class ScenePlan(val background: Background, val mark: Mark, val mode: NightMode)
  data class DynamicGroupPlan(val background: Background, val isWeather: Boolean) {
    val planDigest = "${background.kind}:${background.median}:$isWeather"
  }

  fun plan(bg: Background, mark: Mark, weather: Boolean = false): ScenePlan {
    val mode = when (bg.kind) {
      BgKind.ALREADY_DARK -> NightMode.PRESERVE
      BgKind.BRAND_COLORED -> if (mark.mono && !weather) NightMode.BRAND_TRANSFER else NightMode.BRAND_DARK_PLATE
      BgKind.LIGHT_NEUTRAL, BgKind.PALE_TINTED -> NightMode.NEUTRAL_PLATE
      BgKind.COMPLEX_SCENE -> NightMode.ARTWORK_TONEMAP
    }
    return ScenePlan(bg, mark, mode)
  }

  private fun proxy(pixels: IntArray, w: Int, h: Int, check: () -> Unit): RawLayerField {
    val width = min(128, w)
    val height = min(128, h)
    val data = IntArray(width * height)
    for (y in 0 until height) {
      check()
      for (x in 0 until width) {
        data[y * width + x] = pixels[y * (h - 1) / max(1, height - 1) * w + x * (w - 1) / max(1, width - 1)]
      }
    }
    return RawLayerField(data, width, height)
  }

  fun mark(pixels: IntArray, w: Int, h: Int, check: () -> Unit, bg: Background? = null): Mark {
    val p = proxy(pixels, w, h, check)
    var left = p.width
    var right = 0
    var top = p.height
    var bottom = 0
    var count = 0
    var white = 0
    var light = 0
    var frosted = 0
    var dark = 0
    var total = 0f
    var edge = 0
    var edgeColor = -1
    var varies = false
    val bgBrand = bg != null && bg.kind == BgKind.BRAND_COLORED
    val bgLab = if (bgBrand) {
      val v = Color.lab(bg.median)
      floatArrayOf(v[0], v[1], v[2])
    } else null
    val bgChroma = if (bgLab != null) hypot(bgLab[1], bgLab[2]) else 0f
    for (i in p.pixels.indices) {
      val x = i % p.width
      val y = i / p.width
      if (x == 0) check()
      val pixel = p.pixels[i]
      if (pixel ushr 24 < 128) continue
      if (x == 0 || y == 0 || x == p.width - 1 || y == p.height - 1) edge++
      if (edgeColor < 0) edgeColor = pixel and 0xffffff
      if (!varies && Color.delta(pixel, edgeColor) > .08f) varies = true
      left = min(left, x)
      right = max(right, x)
      top = min(top, y)
      bottom = max(bottom, y)
      val (l, a, b) = Color.lab(pixel)
      val c = hypot(a, b)
      total += l
      count++
      if (c <= .065f) {
        if (l >= .72f) light++
        if (l <= .38f) dark++
        if (l > .94f) white++
      } else if (bgLab != null && bgChroma > .04f && l >= max(.55f, bgLab[0] - .06f)) {
        // Translucent frosted white and brand-tinted monochrome overlays inherit the plate's hue.
        val cosHue = (a * bgLab[1] + b * bgLab[2]) / max(.0001f, c * bgChroma)
        if (cosHue >= .72f && c <= bgChroma * 1.05f) frosted++
      }
    }
    val effectiveLight = if (light * 2 >= count) light + frosted else light
    val area = count.toFloat() / p.pixels.size
    val bounds = Bounds(left * (w - 1) / max(1, p.width - 1), top * (h - 1) / max(1, p.height - 1),
      right * (w - 1) / max(1, p.width - 1), bottom * (h - 1) / max(1, p.height - 1))
    val monoRatio = if (bgBrand) .90f else .95f
    val bboxArea = (right - left + 1) * (bottom - top + 1)
    return Mark(bounds, area in .01f..0.62f && max(effectiveLight, dark) >= monoRatio * count,
      total / max(1, count), area < .03f || count < .35f * bboxArea,
      white > count * .35f && white > p.pixels.size * .08f,
      varies && area > .7f && edge > (p.width + p.height) * .55f)
  }

  fun background(pixels: IntArray, width: Int, height: Int, flat: Boolean,
    check: () -> Unit, keepRaw: Boolean = true): Background {
    val proxy = proxy(pixels, width, height, check)
    val data = proxy.pixels
    val w = proxy.width
    val h = proxy.height
    val queue = IntArray(data.size)
    val seen = BooleanArray(data.size)
    var n = 0
    var visible = 0
    var hard = 0
    var left = w
    var top = h
    var right = 0
    var bottom = 0
    val threshold = if (flat && data.count { it ushr 24 >= 224 } > data.size * .55f) 224 else 128
    fun admit(i: Int) {
      if (!seen[i] && data[i] ushr 24 >= threshold) {
        seen[i] = true
        queue[n++] = i
      }
    }
    val outerDist = IntArray(if (flat) data.size else 0) { -1 }
    val hardPixels = BooleanArray(if (flat) 0 else data.size)
    val hardStep = if (flat) .09f else .135f
    fun edge(i: Int, j: Int) {
      if (data[j] ushr 24 < 128 || Color.delta(data[i], data[j]) <= hardStep) return
      hard++
      if (!flat) {
        hardPixels[i] = true
        hardPixels[j] = true
      }
    }
    val rimQueue = IntArray(data.size)
    var rimTail = 0
    for (i in data.indices) {
      val x = i % w
      val y = i / w
      if (x == 0) check()
      if (data[i] ushr 24 < threshold) continue
      visible++
      left = min(left, x)
      top = min(top, y)
      right = max(right, x)
      bottom = max(bottom, y)
      val onBoundary = x == 0 || y == 0 || x == w - 1 || y == h - 1 ||
        data[i - 1] ushr 24 < threshold || data[i + 1] ushr 24 < threshold ||
        data[i - w] ushr 24 < threshold || data[i + w] ushr 24 < threshold
      if (!flat) {
        admit(i)
      } else if (onBoundary) {
        outerDist[i] = 0
        rimQueue[rimTail++] = i
      }
      if (x > 0) edge(i, i - 1)
      if (y > 0) edge(i, i - w)
    }
    if (flat) {
      // Inset slightly past any 1-3px squircle glass/bevel rim without stepping into wide glyphs.
      val rimDepth = (min(w, h) / 48).coerceIn(1, 3)
      var rHead = 0
      while (rHead < rimTail) {
        if (rHead % 1024 == 0) check()
        val i = rimQueue[rHead++]
        val d = outerDist[i]
        if (d >= rimDepth) continue
        val x = i % w
        fun step(j: Int) {
          if (data[j] ushr 24 >= threshold && outerDist[j] < 0) {
            outerDist[j] = d + 1
            rimQueue[rimTail++] = j
          }
        }
        if (x > 0) step(i - 1)
        if (x < w - 1) step(i + 1)
        if (i >= w) step(i - w)
        if (i + w < data.size) step(i + w)
      }
      // Partition the inset ring into smooth connected arcs so 1D/2D smooth gradients stay one
      // component while multi-panel headers, 50/50 splits, and edge-touching marks break apart.
      val ring = IntArray(rimTail)
      val ringIdx = IntArray(data.size) { -1 }
      var ringCount = 0
      for (k in 0 until rimTail) {
        val i = rimQueue[k]
        if (outerDist[i] == rimDepth) {
          ringIdx[i] = ringCount
          ring[ringCount++] = i
        }
      }
      if (ringCount == 0) for (k in 0 until rimTail) {
        val i = rimQueue[k]
        if (outerDist[i] == 0) {
          ringIdx[i] = ringCount
          ring[ringCount++] = i
        }
      }
      if (ringCount > 0) {
        val ringComp = IntArray(ringCount) { -1 }
        val rQueue = IntArray(ringCount)
        var bestComp = -1
        var bestSize = 0
        var compId = 0
        for (start in 0 until ringCount) {
          if (ringComp[start] >= 0) continue
          var rH = 0
          var rT = 1
          rQueue[0] = start
          ringComp[start] = compId
          while (rH < rT) {
            if (rH % 256 == 0) check()
            val cur = ring[rQueue[rH++]]
            val cx = cur % w
            val cy = cur / w
            for (dy in -2..2) {
              val ny = cy + dy
              if (ny !in 0 until h) continue
              for (dx in -2..2) {
                val nx = cx + dx
                if (nx !in 0 until w || (dx == 0 && dy == 0)) continue
                val nIdx = ringIdx[ny * w + nx]
                if (nIdx >= 0 && ringComp[nIdx] < 0 && Color.delta(data[cur], data[ny * w + nx]) <= .055f) {
                  ringComp[nIdx] = compId
                  rQueue[rT++] = nIdx
                }
              }
            }
          }
          if (rT > bestSize) {
            bestSize = rT
            bestComp = compId
          }
          compId++
        }
        // Reject split multi-panel icons (50/50 split or full-width colored header bars).
        if (bestSize * 100 < ringCount * 72) {
          return Background(BgKind.COMPLEX_SCENE, if (keepRaw) RawLayerField(pixels, width, height) else proxy,
            0, 0f, 0f, false, Bounds(0, 0, width - 1, height - 1))
        }
        for (k in 0 until ringCount) {
          if (ringComp[k] == bestComp) admit(ring[k])
        }
      }
      var head = 0
      while (head < n) {
        if (head % 1024 == 0) check()
        val i = queue[head++]
        fun visit(j: Int) {
          if (!seen[j] && Color.delta(data[j], data[i]) <= .024f) admit(j)
        }
        if (i % w > 0) visit(i - 1)
        if (i % w < w - 1) visit(i + 1)
        if (i >= w) visit(i - w)
        if (i + w < data.size) visit(i + w)
      }
    }
    val bounds = Bounds(left * (width - 1) / max(1, w - 1), top * (height - 1) / max(1, h - 1),
      right * (width - 1) / max(1, w - 1), bottom * (height - 1) / max(1, h - 1))
    val raw = if (keepRaw) RawLayerField(pixels, width, height) else proxy
    fun complex() = Background(BgKind.COMPLEX_SCENE, raw, 0, 0f, 0f, false, bounds)
    if (n == 0 || n < visible * .18f || visible < data.size * .45f ||
      hard > (if (flat) max(12, visible / 6) else max(4, visible / 200))) return complex()
    val speckled = !flat && hard > 0
    if (speckled && hasLongEdge(hardPixels, w, h, rimQueue)) return complex()
    if (flat && n > visible * .85f && hard > min(w, h) / 3) {
      // A full-length hard seam indicates adjacent panels, even when each panel is smooth.
      var seam = 0
      for (y in 1 until h) {
        check()
        for (x in 1 until w) {
          val i = y * w + x
          if (seen[i] && (seen[i - 1] && Color.delta(data[i], data[i - 1]) > .09f ||
            seen[i - w] && Color.delta(data[i], data[i - w]) > .09f)) seam++
        }
      }
      if (seam > min(w, h) / 3) return complex()
    }
    val lights = FloatArray(n)
    val chromas = FloatArray(n)
    var sumA = 0f
    var sumB = 0f
    var sumC = 0f
    for (k in 0 until n) {
      if (k % 1024 == 0) check()
      val (l, a, b) = Color.lab(data[queue[k]])
      lights[k] = l
      chromas[k] = hypot(a, b)
      sumA += a
      sumB += b
      sumC += chromas[k]
    }
    lights.sort()
    chromas.sort()
    val spread = lights[n * 9 / 10] - lights[n / 10]
    if ((flat || speckled) && spread > .42f) return complex()
    val l = lights[n / 2]
    val c = chromas[n * 3 / 4]
    val kind = when {
      l <= .36f && lights[n * 9 / 10] <= .48f -> BgKind.ALREADY_DARK
      l >= .8f && chromas[n * 9 / 10] <= .045f -> BgKind.LIGHT_NEUTRAL
      c >= .085f && (l <= .88f || c >= .12f) -> BgKind.BRAND_COLORED
      l >= .48f && chromas[n * 9 / 10] <= .045f && spread <= .25f -> BgKind.PALE_TINTED
      l >= .76f && c < .12f -> BgKind.PALE_TINTED
      l >= .68f && c < .085f && spread <= .25f -> BgKind.PALE_TINTED
      l in 0.52f..0.88f && c >= .060f && spread <= .25f -> BgKind.BRAND_COLORED
      else -> return complex()
    }
    val multi = sumC > n * .025f && hypot(sumA, sumB) < sumC * .86f
    val tint = if (kind == BgKind.BRAND_COLORED && !multi) .012f / max(.001f, hypot(sumA, sumB)) else 0f
    // Use an authored color near median lightness. Averaging opposing hues creates gray ink.
    var median = data[queue[0]] and 0xffffff
    var closest = Float.MAX_VALUE
    for (k in 0 until n) {
      if (k % 1024 == 0) check()
      val candidate = data[queue[k]]
      val (light, a, b) = Color.lab(candidate)
      val score = abs(light - l) + .3f * abs(hypot(a, b) - chromas[n / 2])
      if (score < closest) {
        closest = score
        median = candidate and 0xffffff
      }
    }
    val field = if (flat || speckled) {
      val fitted = fit(proxy, queue, n, median, check, allowShadow = flat) ?: return complex()
      if (flat) fitted else raw
    } else raw
    return Background(kind, field, median, sumA * tint, sumB * tint, multi, bounds)
  }

  private fun hasLongEdge(edges: BooleanArray, w: Int, h: Int, queue: IntArray): Boolean {
    val limit = min(w, h) / 10
    for (start in edges.indices) {
      if (!edges[start]) continue
      var head = 0
      var tail = 1
      edges[start] = false
      queue[0] = start
      while (head < tail) {
        if (tail > limit) return true
        val i = queue[head++]
        val x = i % w
        val y = i / w
        for (ny in max(0, y - 1)..min(h - 1, y + 1)) {
          for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
            val j = ny * w + nx
            if (edges[j]) {
              edges[j] = false
              queue[tail++] = j
            }
          }
        }
      }
    }
    return false
  }

  private fun fit(p: RawLayerField, queue: IntArray, count: Int, median: Int,
    check: () -> Unit, allowShadow: Boolean): BackgroundField? {
    val w = p.width
    val h = p.height
    fun valid(field: BackgroundField, tolerance: Float = .04f): Boolean {
      var errors = 0
      for (k in 0 until count) {
        if (k % 1024 == 0) check()
        val i = queue[k]
        val predicted = field.sample((i % w).toFloat() / max(1, w - 1), (i / w).toFloat() / max(1, h - 1))
        if (Color.delta(predicted, p.pixels[i]) > tolerance && ++errors * 10 > count) return false
      }
      return true
    }
    val solid = Solid(median)
    // An extended soft shadow may occupy more than a tenth of the connected plate.
    // Fit the unshadowed perimeter only if the interior differs by neutral attenuation.
    if (allowShadow && Color.chroma(median) < .04f && Color.luminance(median) > .55f) {
      var fails = 0
      var rim = 0
      for (k in 0 until count) {
        if (k % 1024 == 0) check()
        val i = queue[k]
        if (i % w == 0 || i % w == w - 1 || i < w || i >= p.pixels.size - w) {
          rim++
          if (Color.delta(median, p.pixels[i]) > .016f) fails++
        }
      }
      if (rim > 0 && fails * 20 <= rim) {
        var validShadow = true
        for (k in 0 until count) {
          if (k % 1024 == 0) check()
          val pixel = p.pixels[queue[k]]
          if (Color.chroma(pixel) > .045f || Color.delta(pixel, median) > .3f ||
            Color.luminance(pixel) > Color.luminance(median) + .045f) {
            validShadow = false
            break
          }
        }
        if (validShadow) return solid
      }
    }
    if (valid(solid, .016f)) return solid
    val plane = affinePlane(p, queue, count, check)
    if (plane != null && valid(plane, .04f)) return plane
    val quad = quadraticPlane(p, queue, count, check)
    if (quad != null && valid(quad, .04f)) return quad
    val corners = intArrayOf(0, w - 1, w * (h - 1), w * h - 1)
    if (corners.all { p.pixels[it] ushr 24 >= 128 }) {
      val bilinear = Bilinear(IntArray(4) { p.pixels[corners[it]] })
      if (valid(bilinear)) return bilinear
    }
    val nodes = IntArray(256) { median }
    val distance = FloatArray(256) { Float.MAX_VALUE }
    for (k in 0 until count) {
      if (k % 1024 == 0) check()
      val i = queue[k]
      val x = i % w * 15f / max(1, w - 1)
      val y = i / w * 15f / max(1, h - 1)
      val j = y.roundToInt() * 16 + x.roundToInt()
      val d = abs(x - x.roundToInt()) + abs(y - y.roundToInt())
      if (d < distance[j]) {
        nodes[j] = p.pixels[i] and 0xffffff
        distance[j] = d
      }
    }
    repeat(48) {
      check()
      for (j in nodes.indices) if (distance[j] == Float.MAX_VALUE) {
        val horizontal = Color.mix(nodes[max(j - j % 16, j - 1)], nodes[min(j - j % 16 + 15, j + 1)], .5f)
        val vertical = Color.mix(nodes[max(j % 16, j - 16)], nodes[min(240 + j % 16, j + 16)], .5f)
        nodes[j] = Color.mix(horizontal, vertical, .5f)
      }
    }
    for (j in nodes.indices) {
      if (j % 16 != 0 && Color.delta(nodes[j], nodes[j - 1]) > .16f ||
        j >= 16 && Color.delta(nodes[j], nodes[j - 16]) > .16f) return null
    }
    return Grid16(nodes).takeIf { valid(it) }
  }

  private fun affinePlane(p: RawLayerField, queue: IntArray, count: Int, check: () -> Unit): AffinePlane? {
    // Normal matrix for [1, u, v] is shared by the three channel right-hand sides.
    val n = count.toDouble()
    var u = 0.0
    var v = 0.0
    var uu = 0.0
    var uv = 0.0
    var vv = 0.0
    val rhs = Array(3) { DoubleArray(3) }
    for (k in 0 until count) {
      if (k % 1024 == 0) check()
      val i = queue[k]
      val x = (i % p.width).toDouble() / max(1, p.width - 1)
      val y = (i / p.width).toDouble() / max(1, p.height - 1)
      u += x
      v += y
      uu += x * x
      uv += x * y
      vv += y * y
      for (channel in 0..2) {
        val value = (p.pixels[i] ushr (16 - 8 * channel) and 255).toDouble()
        rhs[channel][0] += value
        rhs[channel][1] += value * x
        rhs[channel][2] += value * y
      }
    }
    val a = uu * vv - uv * uv
    val b = v * uv - u * vv
    val c = u * uv - v * uu
    val det = n * a + u * b + v * c
    if (abs(det) < 1e-9) return null
    val d = n * vv - v * v
    val e = u * v - n * uv
    val f = n * uu - u * u
    fun solve(values: DoubleArray): FloatArray {
      val (sum, x, y) = values
      return floatArrayOf(
        ((a * sum + b * x + c * y) / det).toFloat(),
        ((b * sum + d * x + e * y) / det).toFloat(),
        ((c * sum + e * x + f * y) / det).toFloat(),
      )
    }
    return AffinePlane(solve(rhs[0]), solve(rhs[1]), solve(rhs[2]))
  }

  private fun quadraticPlane(p: RawLayerField, queue: IntArray, count: Int, check: () -> Unit): QuadraticPlane? {
    val a = Array(6) { DoubleArray(6) }
    val rhs = Array(6) { DoubleArray(3) }
    val f = DoubleArray(6)
    f[0] = 1.0
    val invW = 2.0 / max(1, p.width - 1)
    val invH = 2.0 / max(1, p.height - 1)
    var minR = 255; var maxR = 0; var minG = 255; var maxG = 0; var minB = 255; var maxB = 0
    for (k in 0 until count) {
      if (k % 1024 == 0) check()
      val i = queue[k]
      val u = (i % p.width) * invW - 1.0
      val v = (i / p.width) * invH - 1.0
      f[1] = u; f[2] = v; f[3] = u * u; f[4] = u * v; f[5] = v * v
      val px = p.pixels[i]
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
    val m = Array(6) { r -> DoubleArray(9) { c -> if (c < 6) a[r][c] else rhs[r][c - 6] } }
    for (col in 0 until 6) {
      var pivot = col
      var best = abs(m[col][col])
      for (r in col + 1 until 6) {
        val cand = abs(m[r][col])
        if (cand > best) { best = cand; pivot = r }
      }
      if (best < 1e-10) return null
      if (pivot != col) {
        val tmp = m[col]; m[col] = m[pivot]; m[pivot] = tmp
      }
      val div = m[col][col]
      for (j in col until 9) m[col][j] /= div
      for (r in 0 until 6) {
        if (r == col) continue
        val factor = m[r][col]
        if (factor == 0.0) continue
        for (j in col until 9) m[r][j] -= factor * m[col][j]
      }
    }
    val mins = intArrayOf(minR, minG, minB)
    val maxs = intArrayOf(maxR, maxG, maxB)
    for (gy in -1..1) {
      val v = gy * 0.5
      for (gx in -1..1) {
        val u = gx * 0.5
        for (ch in 0..2) {
          val pVal = m[0][6 + ch] + m[1][6 + ch] * u + m[2][6 + ch] * v +
            m[3][6 + ch] * u * u + m[4][6 + ch] * u * v + m[5][6 + ch] * v * v
          if (pVal < mins[ch] - 48.0 || pVal > maxs[ch] + 48.0) return null
        }
      }
    }
    return QuadraticPlane(
      FloatArray(6) { m[it][6].toFloat() },
      FloatArray(6) { m[it][7].toFloat() },
      FloatArray(6) { m[it][8].toFloat() },
    )
  }
}
