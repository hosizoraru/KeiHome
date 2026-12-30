package os.kei.hyper.home.iconpack.perfect

import kotlin.math.*
import os.kei.hyper.home.iconpack.FlatIconStencil
import os.kei.hyper.home.iconpack.perfect.PerfectNightColor as Color
import os.kei.hyper.home.iconpack.perfect.PerfectNightScene as Scene
import os.kei.hyper.home.iconpack.perfect.PerfectNightScene.BgKind
import os.kei.hyper.home.iconpack.perfect.PerfectNightScene.NightMode

/** In-place transforms. A flat matte carries coverage separately from the authored alpha. */
internal object PerfectNightEngine {
  private fun withRgb(pixel: Int, rgb: Int) = (pixel and -0x1000000) or (rgb and 0xffffff)
  private fun unit(x: Int, size: Int) = x.toFloat() / max(1, size - 1)

  fun transformPair(bg: IntArray, fg: IntArray, w: Int, h: Int, check: () -> Unit,
    source: Scene.Background? = null, sourceMark: Scene.Mark? = null,
    weather: Boolean = false, motionSafe: Boolean = false): NightMode {
    val background = source ?: Scene.background(bg, w, h, false, check)
    val mark = sourceMark ?: Scene.mark(fg, w, h, check, background)
    val plan = Scene.plan(background, mark, weather)
    if (plan.mode == NightMode.PRESERVE) return plan.mode
    if (plan.mode == NightMode.ARTWORK_TONEMAP) {
      artwork(bg, w, check)
      artwork(fg, w, check)
      return plan.mode
    }
    if (mark.baked) transformFlat(fg, w, h, check, weather)
    else foreground(fg, w, h, plan, motionSafe, check)
    plate(bg, w, h, background, check)
    return plan.mode
  }

  fun analyzeDynamicGroup(bg: IntArray, w: Int, h: Int, isWeather: Boolean,
    check: () -> Unit): Scene.DynamicGroupPlan {
    var field = Scene.background(bg, w, h, false, check, keepRaw = false)
    if (field.kind == BgKind.COMPLEX_SCENE) field = Scene.background(bg, w, h, true, check, keepRaw = false)
    return Scene.DynamicGroupPlan(field, isWeather)
  }

  fun transformDynamicLayer(pixels: IntArray, w: Int, h: Int, background: Boolean,
    plan: Scene.DynamicGroupPlan?, motionSafe: Boolean, check: () -> Unit) {
    check()
    val bg = plan?.background
    if (bg?.kind == BgKind.ALREADY_DARK) return
    if (background) {
      val effective = bg ?: analyzeDynamicGroup(pixels, w, h, false, check).background
      if (effective.kind == BgKind.ALREADY_DARK) return
      if (effective.field is Scene.RawLayerField && effective.kind != BgKind.COMPLEX_SCENE) plate(pixels, w, h, effective, check)
      else transformFlat(pixels, w, h, check, plan?.isWeather == true)
      return
    }
    val mark = Scene.mark(pixels, w, h, check, bg)
    if (mark.baked) {
      transformFlat(pixels, w, h, check, plan?.isWeather == true)
      return
    }
    if (bg?.kind == BgKind.COMPLEX_SCENE) return artwork(pixels, w, check)
    val under = bg ?: Scene.Background(BgKind.LIGHT_NEUTRAL, Scene.Solid(0xffffff),
      0xffffff, 0f, 0f, false, Scene.Bounds(0, 0, w - 1, h - 1))
    foreground(pixels, w, h, Scene.plan(under, mark, plan?.isWeather == true), motionSafe, check)
  }

  private inline fun rows(pixels: IntArray, w: Int, check: () -> Unit, operation: (Int) -> Unit) {
    for (i in pixels.indices) {
      if (i % w == 0) check()
      operation(i)
    }
  }

  private fun artwork(pixels: IntArray, w: Int, check: () -> Unit) {
    rows(pixels, w, check) { i -> pixels[i] = withRgb(pixels[i], Color.toneMapArtwork(pixels[i])) }
  }

  private fun plateRow(bg: Scene.Background, y: Int, h: Int) =
    Color.nightPlateRgb(y, h, bg.tintA, bg.tintB)

  private fun plate(pixels: IntArray, w: Int, h: Int, bg: Scene.Background, check: () -> Unit) {
    for (y in 0 until h) {
      check()
      val rgb = plateRow(bg, y, h)
      for (i in y * w until (y + 1) * w) pixels[i] = withRgb(pixels[i], rgb)
    }
  }

  private fun foreground(fg: IntArray, w: Int, h: Int, plan: Scene.ScenePlan,
    motionSafe: Boolean, check: () -> Unit) {
    val bg = plan.background
    val mark = plan.mark
    val bounds = mark.bounds
    if (plan.mode == NightMode.BRAND_TRANSFER) {
      fun window(pos: Int, start: Int, length: Int, size: Int): Float {
        val local = unit(pos - start, length).coerceIn(0f, 1f)
        val amount = ((1f - length.toFloat() / size) / .24f).coerceIn(0f, 1f)
        return unit(pos, size) * (1 - amount) + (.12f + .76f * local) * amount
      }
      val target = if (mark.thin || motionSafe) 4.5f else 4f
      val fixedPlate = plateRow(bg, 0, h)
      val fixed = Color.ensureContrast(bg.median, fixedPlate, target)
      val isLightMark = mark.lightness >= .55f
      // Measure peak surface lightness of light glyphs so recessed cutouts/letters (e.g. MT, !, IT)
      // retain clear dark contrast instead of flattening into solid brand color.
      var peakL = mark.lightness
      if (isLightMark) {
        var topL = 0f
        for (i in fg.indices step max(1, w / 32)) {
          if (fg[i] ushr 24 >= 224) {
            val fl = Color.lab(fg[i])[0]
            if (fl > topL) topL = fl
          }
        }
        if (topL > peakL) peakL = topL
      }
      var result = 0
      for (y in 0 until h) {
        check()
        val plate = plateRow(bg, y, h)
        var lastInk = -1
        var lastFg = -1
        val v = window(y, bounds.top, bounds.height, h)
        for (x in 0 until w) {
          val i = y * w + x
          if (fg[i] ushr 24 == 0) continue
          val ink = if (motionSafe) fixed else bg.field.sample(window(x, bounds.left, bounds.width, w), v)
          val fgRgb = fg[i] and 0xffffff
          if (ink != lastInk || fgRgb != lastFg) {
            lastInk = ink
            lastFg = fgRgb
            val baseBrand = Color.ensureContrast(ink, if (motionSafe) fixedPlate else plate, target)
            val fgL = Color.lab(fgRgb)[0]
            result = if (isLightMark) {
              val drop = (peakL - fgL).coerceAtLeast(0f)
              if (drop <= .04f) baseBrand
              else {
                // Blend recessed/frosted darker cutouts smoothly toward the dark obsidian plate.
                val recess = ((drop - .04f) * 1.9f).coerceIn(0f, .86f)
                Color.mix(baseBrand, if (motionSafe) fixedPlate else plate, recess)
              }
            } else {
              val shade = ((fgL - mark.lightness) * .22f).coerceIn(-.035f, .035f)
              if (abs(shade) < .002f) baseBrand else {
                val (bl, ba, bb) = Color.lab(baseBrand)
                Color.rgb((bl + shade).coerceIn(0f, 1f), ba, bb)
              }
            }
          }
          fg[i] = withRgb(fg[i], result)
        }
      }
      return
    }
    repair(fg, w, h, plan, check)
  }

  private inline fun neighbors(i: Int, w: Int, size: Int, visit: (Int) -> Unit) {
    if (i % w > 0) visit(i - 1)
    if (i % w < w - 1) visit(i + 1)
    if (i >= w) visit(i - w)
    if (i + w < size) visit(i + w)
  }

  fun repairOnUnderlay(fg: IntArray, underlay: IntArray, w: Int, h: Int, check: () -> Unit) {
    val bg = Scene.background(underlay, w, h, false, check)
    repair(fg, w, h, Scene.plan(bg, Scene.mark(fg, w, h, check)), check, underlay)
  }

  private fun repair(fg: IntArray, w: Int, h: Int, plan: Scene.ScenePlan, check: () -> Unit, underlay: IntArray? = null) {
    val plates = IntArray(h) { plateRow(plan.background, it, h) }
    fun backdrop(i: Int) = underlay?.get(i) ?: plates[i / w]
    val tags = ByteArray(fg.size)
    var hasInk = false
    var hasDarkColor = false
    var warmInk = false
    var lastColor = -1
    var lastResult = 0
    var lastPlate = -1
    rows(fg, w, check) { i ->
      val pixel = fg[i]
      if (pixel ushr 24 == 0) return@rows
      val (l, a, b) = Color.lab(pixel)
      val neutral = a * a + b * b <= .045f * .045f
      if (plan.mark.card && l > .94f && neutral) {
        fg[i] = withRgb(pixel, Color.rgb(.89f, a, b - .006f))
      }
      val warm = !neutral && l < .46f && b > 0f && abs(a) < .06f && b < .085f
      if (warm) warmInk = true
      if (l < .42f && neutral) {
        tags[i] = 1
        hasInk = true
      } else if (l < .56f && neutral) {
        tags[i] = 3
      } else if (!neutral && !warm) {
        if (l < .50f) {
          tags[i] = 4
          hasDarkColor = true
        } else {
          val plate = backdrop(i)
          if (pixel != lastColor || plate != lastPlate) {
            lastColor = pixel
            lastPlate = plate
            val targetCr = if (plan.mark.thin && l < .58f) 4.3f else 3.2f
            lastResult = Color.ensureContrast(pixel, plate, targetCr)
          }
          fg[i] = withRgb(pixel, lastResult)
        }
      }
    }
    if (warmInk) {
      val under = underlay ?: IntArray(fg.size) {
        if (it % w == 0) check()
        plates[it / w] or -0x1000000
      }
      PerfectWordmarkPixels.lift(fg, under, w, h, check)
    }
    if (warmInk) rows(fg, w, check) { i ->
      if (fg[i] ushr 24 != 0 && Color.lab(fg[i])[0] < .42f) {
        if (tags[i].toInt() == 0) fg[i] = withRgb(fg[i], Color.ensureContrast(fg[i], backdrop(i), 4.3f, .5f, .55f))
      } else if (tags[i].toInt() == 1) tags[i] = 0
    }
    if (!hasInk && !hasDarkColor) return
    val queue = IntArray(fg.size)
    if (hasDarkColor) {
      val targetCr = if (plan.mark.thin) 4.3f else 4.0f
      rows(fg, w, check) { start ->
        if (tags[start].toInt() != 4) return@rows
        var head = 0
        var tail = 1
        queue[0] = start
        tags[start] = 5
        var exposed = 0
        var bnd = 0
        while (head < tail) {
          if (head % 1024 == 0) check()
          val i = queue[head++]
          neighbors(i, w, fg.size) { j ->
            val t = tags[j].toInt()
            if (t == 4) {
              tags[j] = 5
              queue[tail++] = j
            } else if (t != 5) {
              bnd++
              if (fg[j] ushr 24 < 224) exposed++
            }
          }
        }
        // Only lift dark chromatic shapes that sit against transparency/dark plate; never wash out
        // dark-tinted pupils or shadows fully enclosed inside opaque artwork (e.g. camera lenses).
        if (exposed > 0 && exposed * 5 >= bnd) {
          var lColor = -1
          var lPlate = -1
          var lOut = 0
          for (k in 0 until tail) {
            if (k % 1024 == 0) check()
            val i = queue[k]
            val px = fg[i]
            val plate = backdrop(i)
            if (px != lColor || plate != lPlate) {
              lColor = px
              lPlate = plate
              lOut = Color.ensureContrast(px, plate, targetCr)
            }
            fg[i] = withRgb(px, lOut)
          }
        }
      }
    }
    if (!hasInk) return
    rows(fg, w, check) { start ->
      if (tags[start].toInt() != 1) return@rows
      var head = 0
      var tail = 1
      queue[0] = start
      tags[start] = 2
      var left = w
      var right = 0
      var top = h
      var bottom = 0
      var exposed = 0
      var opaqueSibling = 0
      var contrasted = 0
      var brightAdjacent = 0
      var boundary = 0
      var opaque = 0
      var interiorOpaque = 0
      var supported = 0
      var noisy = 0
      var midGray = 0
      val lHist = IntArray(32)
      while (head < tail) {
        if (head % 1024 == 0) check()
        val i = queue[head++]
        val curL = Color.lab(fg[i])[0]
        if (fg[i] ushr 24 >= 224) {
          opaque++
          var touchesZero = false
          neighbors(i, w, fg.size) { j -> if (tags[j].toInt() == 0) touchesZero = true }
          if (!touchesZero) {
            interiorOpaque++
            lHist[(curL * 31f).roundToInt().coerceIn(0, 31)]++
          }
        }
        if (curL >= .42f) midGray++
        if (underlay != null && Color.contrastRatio(fg[i], backdrop(i)) >= 4f) supported++
        if (i % w > 0 && tags[i - 1].toInt() != 0 && Color.delta(fg[i], fg[i - 1]) > .055f) noisy++
        left = min(left, i % w)
        right = max(right, i % w)
        top = min(top, i / w)
        bottom = max(bottom, i / w)
        neighbors(i, w, fg.size) { j ->
          val t = tags[j].toInt()
          when {
            t == 1 -> { tags[j] = 2; queue[tail++] = j }
            // Hysteresis: keep smooth shaded mid-gray extensions in the same component to avoid tearing.
            t == 3 && Color.delta(fg[i], fg[j]) <= .045f -> { tags[j] = 2; queue[tail++] = j }
            t == 0 -> {
              boundary++
              val under = if (fg[j] ushr 24 < 128) backdrop(i) else fg[j]
              if (fg[j] ushr 24 < 224) exposed++ else opaqueSibling++
              if (Color.contrastRatio(fg[i], under) >= 4f) contrasted++
              if (fg[j] ushr 24 >= 192 && Color.luminance(fg[j]) >= .22f) brightAdjacent++
            }
          }
        }
      }
      val width = right - left + 1
      val height = bottom - top + 1
      val dense = tail > width * height * .72f && tail > fg.size * .075f &&
        min(width, height) > min(w, h) * .32f && min(width, height) * 2 >= max(width, height) &&
        tail * 2 > boundary * min(w, h) * .122f
      // Solid shaded tile directly abutting bright sibling tiles (e.g. checkerboard/metallic block).
      val shadedTile = midGray * 5 > tail && tail > width * height * .55f &&
        boundary > 0 && brightAdjacent * 4 > boundary
      // Wide continuous internal tonal spread (3D glass lens, shaded dark sphere) is artwork, not flat ink.
      // Measure interior pixels only so antialias edges of flat jet-black glyphs never trigger this guard.
      var shaded3d = false
      if (interiorOpaque >= 64) {
        var acc = 0
        var p10 = 0
        var p50 = 0
        var p90 = 31
        for (b in 0..31) {
          acc += lHist[b]
          if (p10 == 0 && acc * 10 >= interiorOpaque) p10 = b
          if (p50 == 0 && acc * 2 >= interiorOpaque) { p50 = b; break }
        }
        acc = 0
        for (b in 31 downTo 0) {
          acc += lHist[b]
          if (acc * 10 >= interiorOpaque) { p90 = b; break }
        }
        val p50f = p50 / 31f
        val spread = (p90 - p10) / 31f
        shaded3d = (p50f >= .24f && spread >= .11f || p50f >= .12f && spread >= .18f) && tail > fg.size * .03f
      }
      // Internal dark shading or metallic body embedded inside solid opaque foreground artwork.
      val internalShadow = boundary > 0 && exposed * 5 < boundary * 2 && brightAdjacent * 5 >= boundary
      val enclosedInArt = boundary > 0 && exposed * 4 < boundary && opaqueSibling * 4 >= boundary * 3 &&
        tail > fg.size * .008f
      var detail = false
      val minBrightSpan = (min(w, h) / 64).coerceIn(2, 4)
      if (boundary > exposed && width > 5 && height > 5) {
        for (k in 0 until tail) {
          if (k % 1024 == 0) check()
          val i = queue[k]
          if (i % w in left + 1 until right - minBrightSpan + 1 && i / w in top + 1 until bottom &&
            tags[i + 1].toInt() == 0 && fg[i + 1] ushr 24 >= 224 &&
            (Color.luminance(fg[i + 1]) > .45f || Color.chroma(fg[i + 1]) > .09f)) {
            var j = i + 1
            var brightSpan = 0
            while (j % w < right && tags[j].toInt() == 0 && fg[j] ushr 24 >= 128) {
              if (fg[j] ushr 24 >= 224 && (Color.luminance(fg[j]) > .45f || Color.chroma(fg[j]) > .09f)) brightSpan++
              j++
            }
            if (brightSpan >= minBrightSpan && tags[j].toInt() == 2) {
              detail = true
              break
            }
          }
        }
      }
      val protected = dense || shadedTile || shaded3d || internalShadow || enclosedInArt || detail || opaque == 0 ||
        noisy > tail / 4 || boundary > 0 && contrasted > boundary * .7f || supported > tail * .7f
      if (!protected) for (k in 0 until tail) {
        if (k % 1024 == 0) check()
        val i = queue[k]
        if (fg[i] ushr 24 >= 160 || nearOpaque(fg, i, w, h)) {
          fg[i] = withRgb(fg[i], Color.liftNeutralDark(fg[i]))
        }
      }
    }
  }

  private fun nearOpaque(fg: IntArray, i: Int, w: Int, h: Int): Boolean {
    val x = i % w
    val y = i / w
    for (dy in -3..3) for (dx in -3..3) {
      if (abs(dx) + abs(dy) > 3 || x + dx !in 0 until w || y + dy !in 0 until h) continue
      if (fg[i + dy * w + dx] ushr 24 >= 192) return true
    }
    return false
  }

  fun transformFlat(pixels: IntArray, w: Int, h: Int, check: () -> Unit,
    weather: Boolean = false): NightMode {
    val bg = Scene.background(pixels, w, h, true, check)
    if (bg.kind == BgKind.ALREADY_DARK) return NightMode.PRESERVE
    fun fallback(): NightMode {
      artwork(pixels, w, check)
      return NightMode.ARTWORK_TONEMAP
    }
    if (bg.kind == BgKind.COMPLEX_SCENE) return fallback()
    val matte = IntArray(pixels.size)
    val stencil = if (w == h && w <= 512 && bg.field is Scene.Solid)
      FlatIconStencil.prove(pixels, w, check) else null
    val linear = BooleanArray(pixels.size)
    val shadow = ByteArray(pixels.size)
    if (stencil != null) {
      rows(pixels, w, check) { i ->
        if (stencil.ink[i].toInt() != 0) matte[i] = (stencil.ink[i].toInt() shl 24) or (stencil.colors.foreground and 0xffffff)
      }
    } else if (!separate(pixels, w, h, bg, matte, linear, shadow, check)) return fallback()
    val initialPlan = Scene.plan(bg, Scene.mark(matte, w, h, check, bg), weather)
    if (initialPlan.mode != NightMode.BRAND_TRANSFER) restoreDetails(pixels, matte, w, h, bg, check)
    val plan = if (initialPlan.mode != NightMode.BRAND_TRANSFER) {
      Scene.plan(bg, Scene.mark(matte, w, h, check, bg), weather)
    } else initialPlan
    foreground(matte, w, h, plan, false, check)
    for (y in 0 until h) {
      check()
      val plate = plateRow(bg, y, h)
      for (i in y * w until (y + 1) * w) {
        val alpha = matte[i] ushr 24
        val rgb = when {
          pixels[i] ushr 24 < 192 && Color.luminance(pixels[i]) < .02f -> pixels[i]
          alpha == 255 -> matte[i]
          alpha != 0 -> Color.mix(plate, matte[i], alpha / 255f, linear[i])
          shadow[i].toInt() != 0 -> Color.mix(plate, 0, .35f * (shadow[i].toInt() and 255) / 255)
          else -> plate
        }
        pixels[i] = withRgb(pixels[i], rgb)
      }
    }
    return plan.mode
  }

  /** Flood out from stable cores; absorb thin outer squircle rims and smooth background-connected shadows. */
  private fun separate(src: IntArray, w: Int, h: Int, bg: Scene.Background, matte: IntArray,
    linear: BooleanArray, shadow: ByteArray, check: () -> Unit): Boolean {
    fun base(i: Int) = bg.field.sample(unit(i % w, w), unit(i / w, h))
    val distance = ByteArray(src.size) { -1 }
    val queue = IntArray(src.size)
    val rimDist = ByteArray(src.size) { -1 }
    val rimQueue = IntArray(src.size)
    var rimTail = 0
    val rimLimit = (min(w, h) / 48).coerceIn(2, 6)
    val alphaEdge = src.count { it ushr 24 < 224 } > src.size / 64
    if (alphaEdge) {
      rows(src, w, check) { i ->
        val a = src[i] ushr 24
        if (a < 192) return@rows
        val x = i % w
        val onAlpha = x == 0 || x == w - 1 || i < w || i >= src.size - w ||
          src[i - 1] ushr 24 < 192 || src[i + 1] ushr 24 < 192 ||
          src[i - w] ushr 24 < 192 || src[i + w] ushr 24 < 192
        if (onAlpha) {
          rimDist[i] = 0
          rimQueue[rimTail++] = i
        }
      }
      var rh = 0
      while (rh < rimTail) {
        if (rh % 1024 == 0) check()
        val i = rimQueue[rh++]
        val d = rimDist[i].toInt()
        if (d >= rimLimit) continue
        neighbors(i, w, src.size) { j ->
          if (src[j] ushr 24 >= 192 && rimDist[j] < 0) {
            rimDist[j] = (d + 1).toByte()
            rimQueue[rimTail++] = j
          }
        }
      }
    }

    val isGradient = bg.field !is Scene.Solid
    val tolerance = when {
      bg.kind == BgKind.BRAND_COLORED -> if (isGradient) .062f else .048f
      isGradient -> .042f
      else -> .028f
    }
    var tail = 0
    rows(src, w, check) { i ->
      if (src[i] ushr 24 == 0) return@rows
      if (src[i] ushr 24 < 192 && Color.luminance(src[i]) < .02f) return@rows
      val originalPlate = base(i)
      val delta = Color.delta(src[i], originalPlate)
      val rimTol = if (rimDist[i] >= 0) tolerance + .12f else tolerance
      if (delta <= rimTol) return@rows
      matte[i] = src[i] or -0x1000000
    }

    // Background-connected smooth shadow flood: only absorbs gradual shadows connected to the plate
    // with NO sharp outer cliff, so solid silver/gray objects on white are never erased.
    val shadowDist = IntArray(src.size) { -1 }
    val shadowLimit = (min(w, h) / 3).coerceIn(12, 160)
    var sHead = 0
    var sTail = 0
    rows(src, w, check) { i ->
      if (matte[i] == 0 && src[i] ushr 24 >= 192) {
        shadowDist[i] = 0
        queue[sTail++] = i
      }
    }
    while (sHead < sTail) {
      if (sHead % 1024 == 0) check()
      val i = queue[sHead++]
      val d = shadowDist[i]
      if (d >= shadowLimit) continue
      neighbors(i, w, src.size) { j ->
        if (shadowDist[j] >= 0 || matte[j] == 0 || src[j] ushr 24 < 192) return@neighbors
        val step = Color.delta(src[i], src[j])
        if (step > .036f) return@neighbors
        val b = base(j)
        val lumJ = Color.luminance(src[j])
        val lumB = Color.luminance(b)
        if (lumJ >= lumB) return@neighbors
        val deltaB = Color.delta(src[j], b)
        if (deltaB > .30f) return@neighbors
        val s = (1f - sqrt(lumJ / max(.001f, lumB))).coerceIn(0f, 1f)
        if (Color.delta(src[j], Color.mix(b, 0, s)) <= .048f) {
          shadowDist[j] = d + 1
          shadow[j] = (s * 255).roundToInt().toByte()
          matte[j] = 0
          queue[sTail++] = j
        }
      }
    }

    // Identify stable foreground cores after smooth shadow removal.
    tail = 0
    rows(src, w, check) { i ->
      if (matte[i] == 0) return@rows
      var similar = 0
      var different = 0
      neighbors(i, w, src.size) { j ->
        if (matte[j] != 0 && Color.delta(src[i], src[j]) < .024f) similar++ else different++
      }
      val delta = Color.delta(src[i], base(i))
      if (src[i] ushr 24 >= 192 && (similar >= 3 || different == 0 ||
          delta > .32f && Color.chroma(src[i]) < .05f)) {
        distance[i] = 0
        queue[tail++] = i
      }
    }
    val edgeRadius = (min(w, h) / 48).coerceIn(3, 7)
    var head = 0
    while (head < tail) {
      if (head % 1024 == 0) check()
      val i = queue[head++]
      if (distance[i] >= edgeRadius) continue
      neighbors(i, w, src.size) { j ->
        if (matte[j] != 0 && distance[j] < 0) {
          distance[j] = (distance[i] + 1).toByte()
          queue[tail++] = j
        }
      }
    }
    var unresolved = 0
    var boundary = 0
    val candidates = IntArray(3)
    val matchLimit = if (isGradient) .085f else .060f
    rows(src, w, check) { i ->
      if (matte[i] == 0 || distance[i].toInt() == 0) return@rows
      val b = base(i)
      var outer = false
      neighbors(i, w, src.size) { j -> if (matte[j] == 0) outer = true }
      if (distance[i] < 0 && !outer) return@rows
      var count = 0
      val x = i % w
      val y = i / w
      var darkStroke = false
      val searchR = min(edgeRadius, 5)
      for (r in 1..searchR) {
        for (dy in -r..r) {
          val dx = r - abs(dy)
          if (y + dy !in 0 until h) continue
          for (xx in x - dx..x + dx step max(1, 2 * dx)) {
            if (xx !in 0 until w) continue
            val j = (y + dy) * w + xx
            if (distance[j].toInt() != 0) continue
            if (Color.luminance(src[j]) < .25f && Color.chroma(src[j]) < .05f) darkStroke = true
            if (count < 3 && (0 until count).none { candidates[it] == src[j] }) candidates[count++] = src[j]
          }
        }
        if (count >= 2 && r >= 3) break
      }
      var best = matchLimit
      var found = false
      for (k in 0 until count) for (space in 0..1) {
        val f = candidates[k]
        val light = space == 1
        var dot = 0f
        var length = 0f
        for (s in 0..16 step 8) {
          fun channel(p: Int) = if (light) Color.linear(p, s) else (p ushr s and 255) / 255f
          val d = channel(f) - channel(b)
          dot += (channel(src[i]) - channel(b)) * d
          length += d * d
        }
        if (length < .0001f) continue
        val a = (dot / length).coerceIn(0f, 1f)
        if (a !in .005f..0.995f) continue
        val error = Color.delta(src[i], Color.mix(b, f, a, light))
        if (error < best) {
          best = error
          matte[i] = withRgb((255 * a).roundToInt() shl 24, f)
          linear[i] = light
          found = true
        }
      }
      if (outer) boundary++
      if (!found && !darkStroke && Color.delta(src[i], b) < .26f &&
        Color.luminance(src[i]) < Color.luminance(b)) {
        val s = (1f - sqrt(Color.luminance(src[i]) / max(.001f, Color.luminance(b)))).coerceIn(0f, 1f)
        if (Color.delta(src[i], Color.mix(b, 0, s)) < .065f) {
          shadow[i] = (s * 255).roundToInt().toByte()
          matte[i] = 0
          found = true
        }
      }
      if (outer && !found && count > 0 && Color.delta(src[i], b) < .25f &&
        (0 until count).none { Color.delta(src[i], candidates[it]) < .06f }) unresolved++
    }
    return unresolved <= max(16, boundary * 2 / 5)
  }

  /** Enclosed plate matches need a single consistent stroke. Paired small islands can be eyes. */
  private fun restoreDetails(src: IntArray, matte: IntArray, w: Int, h: Int, bg: Scene.Background,
    check: () -> Unit) {
    val seen = BooleanArray(src.size)
    val queue = IntArray(src.size)
    val holes = ArrayList<IntArray>()
    rows(src, w, check) { start ->
      if (seen[start] || matte[start] != 0) return@rows
      var head = 0
      var tail = 1
      queue[0] = start
      seen[start] = true
      var exterior = false
      var stroke = -1
      var consistent = true
      var hLeft = w
      var hRight = 0
      var hTop = h
      var hBottom = 0
      while (head < tail) {
        if (head % 1024 == 0) check()
        val i = queue[head++]
        val hx = i % w
        val hy = i / w
        hLeft = min(hLeft, hx)
        hRight = max(hRight, hx)
        hTop = min(hTop, hy)
        hBottom = max(hBottom, hy)
        if (hx == 0 || hx == w - 1 || hy == 0 || hy == h - 1 || src[i] ushr 24 < 128) exterior = true
        if (bg.kind == BgKind.BRAND_COLORED &&
          Color.delta(src[i], bg.field.sample(unit(hx, w), unit(hy, h))) > .025f) consistent = false
        neighbors(i, w, src.size) { j ->
          if (matte[j] == 0) {
            if (!seen[j]) { seen[j] = true; queue[tail++] = j }
          } else {
            if (stroke < 0) stroke = matte[j] and 0xffffff
            if (Color.delta(stroke, matte[j]) > .055f) consistent = false
          }
        }
      }
      if (exterior) return@rows
      var solidColoredBadge = false
      if (consistent && stroke >= 0 && Color.chroma(stroke) > .08f && Color.lab(stroke)[0] >= .42f) {
        val cx = (hLeft + hRight) / 2
        val cy = (hTop + hBottom) / 2
        var wl = 0; var x = hLeft - 1; while (x >= 0 && matte[cy * w + x] != 0) { wl++; x-- }
        var wr = 0; x = hRight + 1; while (x < w && matte[cy * w + x] != 0) { wr++; x++ }
        var wt = 0; var y = hTop - 1; while (y >= 0 && matte[y * w + cx] != 0) { wt++; y-- }
        var wb = 0; y = hBottom + 1; while (y < h && matte[y * w + cx] != 0) { wb++; y++ }
        val minWall = minOf(wl, wr, wt, wb)
        val holeMinSpan = min(hRight - hLeft + 1, hBottom - hTop + 1)
        solidColoredBadge = minWall * 4 >= holeMinSpan * 3
      }
      if (consistent && !solidColoredBadge && tail <= src.size * .16f && holes.size < 256) {
        holes.add(queue.copyOf(tail))
      } else for (k in 0 until tail) {
        if (k % 1024 == 0) check()
        matte[queue[k]] = src[queue[k]]
      }
    }
    val eyes = holes.filter { it.size in 2..(src.size / 40) }.sortedBy { it.first() / w }
    val paired = eyes.zipWithNext().any { (a, b) ->
      abs(a.first() / w - b.first() / w) <= max(1, h / 32) && abs(a.size - b.size) <= a.size / 4 &&
        abs(a.first() % w - b.first() % w) >= w / 10
    }
    if (paired) for (hole in holes) {
      check()
      for (k in hole.indices) {
        if (k % 1024 == 0) check()
        matte[hole[k]] = src[hole[k]]
      }
    }
  }
}
