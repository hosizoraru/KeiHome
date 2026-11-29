package os.kei.hyper.home.iconpack.apple

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import os.kei.hyper.home.iconpack.FlatIconStencil

/**
 * Pure-pixel iOS 26 Icon Composer "Mono" (Liquid Glass & Monochrome) renderer.
 *
 * Apple's public HTTPS CDN (`Placeholder.mill`) only serves `appearance=light` and
 * `appearance=dark`; iOS 26 renders Mono / Clear / Tinted locally via IconServices shaders.
 * When both native Light and Dark renders are available, comparing them against their outer
 * border plates isolates the foreground emblem far more cleanly than single-image filters.
 */
internal object AppleMonoGlassRenderer {
  const val RENDERER_VERSION = "mono-v2"

  /** Extracted foreground heightfield + tonal luminance + plate alpha silhouette. */
  internal class ForegroundModel(
    val size: Int,
    val plateAlpha: FloatArray,
    val fgAlpha: FloatArray,
    val fgTone: FloatArray,
  )

  /**
   * Renders an iOS 26 Mono variant from decoded Light (and optional distinct Dark) PNG files.
   * Returns a PNG byte array of the exact same square dimension as [lightFile].
   */
  fun renderFromFiles(
    lightFile: File,
    darkFile: File?,
    style: AppleIconStyle,
    darkAppearance: Boolean,
    roundedCorners: Boolean,
  ): ByteArray {
    require(style != AppleIconStyle.STANDARD)
    val lightBitmap = BitmapFactory.decodeFile(lightFile.path) ?: throw IOException("Invalid Apple light PNG")
    val darkBitmap = if (darkFile != null && darkFile != lightFile) BitmapFactory.decodeFile(darkFile.path) else null
    try {
      val size = lightBitmap.width
      require(size > 0 && lightBitmap.height == size) { "Expected square Apple PNG" }
      val lightPixels = IntArray(size * size).also { lightBitmap.getPixels(it, 0, size, 0, 0, size, size) }
      val darkPixels = if (darkBitmap != null && darkBitmap.width == size && darkBitmap.height == size) {
        IntArray(size * size).also { darkBitmap.getPixels(it, 0, size, 0, 0, size, size) }
      } else null
      val outPixels = renderPixels(lightPixels, darkPixels, size, style, darkAppearance, roundedCorners)
      val outBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      try {
        outBitmap.setPixels(outPixels, 0, size, 0, 0, size, size)
        val out = ByteArrayOutputStream()
        check(outBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "Failed to encode Mono PNG" }
        return out.toByteArray()
      } finally {
        outBitmap.recycle()
      }
    } finally {
      lightBitmap.recycle()
      darkBitmap?.recycle()
    }
  }

  /** Pure-Kotlin pixel pipeline (directly testable on JVM without Android Bitmap). */
  fun renderPixels(
    lightPixels: IntArray,
    darkPixels: IntArray?,
    size: Int,
    style: AppleIconStyle,
    darkAppearance: Boolean,
    roundedCorners: Boolean = true,
  ): IntArray {
    require(size in 16..1024 && lightPixels.size == size * size)
    require(darkPixels == null || darkPixels.size == lightPixels.size)
    val model = extractForeground(lightPixels, darkPixels, size, roundedCorners)
    return when (style) {
      AppleIconStyle.LIQUID_GLASS -> compositeLiquidGlass(model, darkAppearance)
      AppleIconStyle.MONOCHROME -> compositeMonochrome(model, darkAppearance)
      AppleIconStyle.STANDARD -> lightPixels.copyOf()
    }
  }

  /** Extracts a clean white-alpha monochrome mask suitable for Monet tinting. */
  fun extractMonochromeMask(
    lightPixels: IntArray,
    darkPixels: IntArray?,
    size: Int,
    roundedCorners: Boolean = true,
  ): IntArray {
    val model = extractForeground(lightPixels, darkPixels, size, roundedCorners)
    return IntArray(size * size) { i ->
      val a = (model.fgAlpha[i] * model.plateAlpha[i] * 255f).roundToInt().coerceIn(0, 255)
      (a shl 24) or 0x00ffffff
    }
  }

  /**
   * Dual-appearance foreground extraction:
   * 1. Measures the outer border-ring plate color of Light (`L`) and Dark (`D`).
   * 2. If `D` has a dark neutral plate (standard iOS dark icon), the distance from `D`'s
   *    plate cleanly reveals luminous emblems while `L`'s plate distance catches dark glyphs.
   * 3. Falls back smoothly to [FlatIconStencil] + border-ring color separation when `D == null`.
   */
  internal fun extractForeground(
    lightPixels: IntArray,
    darkPixels: IntArray?,
    size: Int,
    roundedCorners: Boolean,
  ): ForegroundModel {
    val count = size * size
    val plateAlpha = FloatArray(count)
    val squircleMask = if (roundedCorners) buildSquircleAlpha(size) else null
    var transparentCorners = 0
    val cornerCheck = max(2, size / 16)
    for (y in 0 until cornerCheck) for (x in 0 until cornerCheck) {
      if ((lightPixels[y * size + x] ushr 24) < 32) transparentCorners++
    }
    val sourceHasRoundedAlpha = transparentCorners >= (cornerCheck * cornerCheck) / 3
    for (i in 0 until count) {
      val srcA = (lightPixels[i] ushr 24) / 255f
      plateAlpha[i] = if (sourceHasRoundedAlpha || squircleMask == null) srcA else min(srcA, squircleMask[i])
    }

    val lightBg = dominantBorderColor(lightPixels, size)
    val darkBg = darkPixels?.let { dominantBorderColor(it, size) }
    val darkBgLuma = darkBg?.let { luma(it) } ?: 1f
    val hasDarkPlate = darkPixels != null && darkBg != null && darkBgLuma < 0.32f &&
      colorDist(lightBg, darkBg) > 0.08f

    // Single-image FlatIconStencil proof (high precision for clean flat icons when D is absent).
    val stencil = if (!hasDarkPlate) {
      runCatching {
        if (size <= 512) FlatIconStencil.prove(lightPixels, size) {} else null
      }.getOrNull()
    } else null

    val rawScore = FloatArray(count)
    val fgTone = FloatArray(count)
    val histogram = IntArray(256)
    var opaqueCount = 0

    for (i in 0 until count) {
      val pa = plateAlpha[i]
      if (pa < 0.04f) continue
      opaqueCount++
      val lc = lightPixels[i]
      val lLuma = luma(lc)
      val dLight = colorDist(lc, lightBg)
      val score: Float
      val tone: Float
      if (hasDarkPlate && darkPixels != null && darkBg != null) {
        val dc = darkPixels[i]
        val dLuma = luma(dc)
        val dDark = colorDist(dc, darkBg)
        val dSat = saturation(dc)
        // On Apple dark icons, the foreground glows/contrasts strongly over the charcoal plate.
        // Combining dark-plate contrast with light-plate contrast preserves both glowing and dark marks.
        val darkSignal = (dDark * 1.15f + max(0f, dLuma - darkBgLuma) * 0.45f + dSat * 0.20f)
        val lightSignal = dLight * 0.92f
        score = max(darkSignal, lightSignal).coerceIn(0f, 1.5f)
        // Preserve layered depth (like Icon Composer's overlapping frames) via normalized brightness.
        tone = (0.35f * lLuma + 0.65f * max(dLuma, dSat * 0.8f)).coerceIn(0f, 1f)
      } else if (stencil != null) {
        score = (stencil.ink[i].toInt() and 255) / 255f
        tone = (0.55f + 0.45f * lLuma).coerceIn(0f, 1f)
      } else {
        score = dLight
        tone = lLuma
      }
      rawScore[i] = score
      fgTone[i] = tone
      histogram[(score.coerceIn(0f, 1f) * 255f).roundToInt()]++
    }

    val fgAlpha = FloatArray(count)
    if (opaqueCount == 0) return ForegroundModel(size, plateAlpha, fgAlpha, fgTone)

    if (stencil != null && !hasDarkPlate) {
      for (i in 0 until count) {
        fgAlpha[i] = (rawScore[i] * plateAlpha[i]).coerceIn(0f, 1f)
      }
    } else {
      // Adaptive 98th-percentile peak normalization with a clean noise floor.
      var remaining = max(1, opaqueCount / 45)
      var peakBin = 255
      while (peakBin > 24 && remaining >= histogram[peakBin]) {
        remaining -= histogram[peakBin--]
      }
      val peak = max(0.18f, peakBin / 255f)
      val floor = if (hasDarkPlate) (peak * 0.14f).coerceIn(0.05f, 0.14f) else (peak * 0.16f).coerceIn(0.06f, 0.18f)
      val span = max(0.08f, peak - floor)
      for (i in 0 until count) {
        val pa = plateAlpha[i]
        if (pa < 0.04f) continue
        val t = ((rawScore[i] - floor) / span).coerceIn(0f, 1f)
        // Smoothstep S-curve removes background haze while keeping antialiased edges crisp.
        val shaped = t * t * (3f - 2f * t)
        // Slight outer-edge feathering prevents border-plate color noise from lighting up the rim.
        val x = i % size
        val y = i / size
        val edge = min(min(x, size - 1 - x), min(y, size - 1 - y)).toFloat() / max(1f, size * 0.055f)
        val edgeGuard = edge.coerceIn(0f, 1f)
        fgAlpha[i] = (shaped * (0.25f + 0.75f * edgeGuard) * pa).coerceIn(0f, 1f)
      }
    }

    // Normalize tone within foreground pixels so internal layers show crisp silver shading.
    var minTone = 1f
    var maxTone = 0f
    for (i in 0 until count) {
      if (fgAlpha[i] > 0.35f) {
        if (fgTone[i] < minTone) minTone = fgTone[i]
        if (fgTone[i] > maxTone) maxTone = fgTone[i]
      }
    }
    val toneSpan = max(0.12f, maxTone - minTone)
    for (i in 0 until count) {
      fgTone[i] = ((fgTone[i] - minTone) / toneSpan).coerceIn(0f, 1f)
    }

    return ForegroundModel(size, plateAlpha, fgAlpha, fgTone)
  }

  /**
   * Renders iOS 26 Icon Composer Mono / Liquid Glass (v2 optical shader):
   * - Neutral translucent frosted silver-glass plate (`~52-60%` luma in Light, smoked obsidian in Dark)
   *   so bright specular foregrounds and crisp white Fresnel rims pop with Icon Composer fidelity.
   * - Two-tier optical Fresnel rim (sharp hairline + soft inner glass-thickness glow) derived directly
   *   from the continuous superellipse SDF so HyperOS squircle masking never clips corner catchlights.
   * - Grounded floating drop shadow under the foreground layers.
   * - Scale-aware embossed glass bevel (`step ~ 0.8%` on softly smoothed heightfield) so 3D glass
   *   relief remains crisp at real desktop icon sizes.
   */
  private fun compositeLiquidGlass(model: ForegroundModel, dark: Boolean): IntArray {
    val size = model.size
    val count = size * size
    val out = IntArray(count)

    // 1. Floating drop shadow (crisp downward offset + soft blur matching Icon Composer Mono).
    val shiftX = max(1, (size * 0.006f).roundToInt())
    val shiftY = max(1, (size * 0.024f).roundToInt())
    val blurRadius = max(1, (size * 0.022f).roundToInt())
    val shadowSrc = FloatArray(count)
    for (y in 0 until size) {
      val sy = y - shiftY
      if (sy < 0) continue
      val row = y * size
      val sRow = sy * size
      for (x in 0 until size) {
        val sx = x - shiftX
        if (sx >= 0) shadowSrc[row + x] = model.fgAlpha[sRow + sx]
      }
    }
    val shadow = boxBlur(shadowSrc, size, blurRadius)

    // 2. Scale-aware smoothed heightfield for visible 3D glass bevel at desktop icon sizes.
    val bevelBlur = max(1, (size * 0.010f).roundToInt())
    val bevelStep = max(1, (size * 0.008f).roundToInt())
    val fgHeight = boxBlur(model.fgAlpha, size, bevelBlur)

    // 3. Continuous superellipse SDF rim (survives launcher squircle masking cleanly).
    val half = size * 0.5f
    val invHalf = 1f / (half - 0.5f)
    val invSize = 1f / size
    val squircleN = 5.0
    val hairlineWidth = 0.036f
    val glowWidth = 0.110f

    for (y in 0 until size) {
      val ny = y * invSize
      val dyCenter = (y + 0.5f - half) * invHalf
      val absDyPow = abs(dyCenter.toDouble()).pow(squircleN)
      val row = y * size
      for (x in 0 until size) {
        val idx = row + x
        val pa = model.plateAlpha[idx]
        if (pa <= 0.004f) {
          out[idx] = 0
          continue
        }
        val nx = x * invSize
        val dxCenter = (x + 0.5f - half) * invHalf

        // 1. Translucent frosted glass base plate (matches Icon Composer Mono mid-silver / smoked glass).
        val diag = (0.55f * (1f - ny) + 0.45f * (1f - nx)).coerceIn(0f, 1f)
        val radialDist = sqrt(dxCenter * dxCenter + dyCenter * dyCenter)
        val radialLift = (1f - radialDist * 0.45f).coerceIn(0f, 1f)
        var r: Float
        var g: Float
        var b: Float
        var plateOpacity: Float
        if (dark) {
          // Deep smoked obsidian translucent glass
          val base = 30f + diag * 24f + radialLift * 10f
          r = base * 0.96f
          g = base * 0.99f
          b = base * 1.05f
          plateOpacity = 0.84f
        } else {
          // Neutral-cool mid-silver frosted glass (~50-60% luma) matching Icon Composer Mono
          val base = 118f + diag * 30f + radialLift * 12f
          r = base * 0.985f
          g = base * 0.995f
          b = base * 1.015f
          plateOpacity = 0.78f
        }

        // 2. Two-tier optical Fresnel glass rim (sharp hairline + soft inner glass-thickness glow).
        val sdf = (abs(dxCenter.toDouble()).pow(squircleN) + absDyPow).pow(1.0 / squircleN).toFloat()
        val insetDist = (1f - sdf).coerceAtLeast(0f)
        if (insetDist < glowWidth) {
          val len = radialDist.coerceAtLeast(0.001f)
          val ux = dxCenter / len
          val uy = dyCenter / len
          // Specular catchlights peak along top-left (-0.707, -0.707) and bottom-right (+0.707, +0.707).
          val diagAlign = abs(ux * 0.707f + uy * 0.707f)
          val topBoost = (-uy * 0.25f + 0.75f).coerceIn(0.55f, 1.0f)
          val angularGain = (0.48f + 0.52f * diagAlign * diagAlign) * topBoost

          val hairline = (1f - (insetDist / hairlineWidth)).coerceIn(0f, 1f).let { it * it }
          val innerGlow = (1f - (insetDist / glowWidth)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
          val rimWhite = if (dark) 250f else 255f
          val hairlineMix = (hairline * angularGain * if (dark) 0.84f else 0.92f).coerceIn(0f, 0.95f)
          val glowMix = (innerGlow * angularGain * if (dark) 0.24f else 0.30f).coerceIn(0f, 0.36f)
          val totalRim = (hairlineMix + glowMix * (1f - hairlineMix)).coerceIn(0f, 0.95f)
          r = lerp(r, rimWhite, totalRim)
          g = lerp(g, rimWhite, totalRim)
          b = lerp(b, rimWhite, totalRim)
          plateOpacity = (plateOpacity + totalRim * 0.20f).coerceAtMost(0.98f)
        }

        // 3. Grounded floating drop shadow under foreground glass layers.
        val sh = shadow[idx] * (1f - model.fgAlpha[idx] * 0.70f)
        if (sh > 0.005f) {
          val shStrength = (sh * if (dark) 0.68f else 0.52f).coerceIn(0f, 0.75f)
          r *= (1f - shStrength)
          g *= (1f - shStrength)
          b *= (1f - shStrength)
        }

        // 4. Embossed brushed silver-glass foreground with scale-aware 3D bevel.
        val fa = model.fgAlpha[idx]
        if (fa > 0.005f) {
          val tone = model.fgTone[idx]
          val xL = (x - bevelStep).coerceAtLeast(0)
          val xR = (x + bevelStep).coerceAtMost(size - 1)
          val yU = (y - bevelStep).coerceAtLeast(0)
          val yD = (y + bevelStep).coerceAtMost(size - 1)
          val gx = (fgHeight[row + xR] - fgHeight[row + xL])
          val gy = (fgHeight[yD * size + x] - fgHeight[yU * size + x])
          val bevel = ((gx + gy) * 1.45f).coerceIn(-1f, 1f)

          // Subtle diagonal brushed-silver sheen across flat fills (e.g. Files, Messages).
          val sheen = ((1f - ny) * 16f + diag * 12f)
          val fgBase = if (dark) {
            160f + tone * 58f + sheen
          } else {
            204f + tone * 34f + sheen * 0.85f
          }
          val spec = if (bevel > 0f) {
            bevel * (if (dark) 82f else 62f)
          } else {
            bevel * (if (dark) 58f else 68f)
          }
          val fgR = (fgBase * 0.985f + spec).coerceIn(0f, 255f)
          val fgG = (fgBase * 0.995f + spec).coerceIn(0f, 255f)
          val fgB = (fgBase * 1.015f + spec).coerceIn(0f, 255f)

          val fgMix = (fa * if (dark) 0.92f else 0.94f).coerceIn(0f, 0.97f)
          r = lerp(r, fgR, fgMix)
          g = lerp(g, fgG, fgMix)
          b = lerp(b, fgB, fgMix)
          plateOpacity = lerp(plateOpacity, 0.97f, fa * 0.78f)
        }

        val finalA = (pa * plateOpacity * 255f).roundToInt().coerceIn(0, 255)
        out[idx] = (finalA shl 24) or
          (r.roundToInt().coerceIn(0, 255) shl 16) or
          (g.roundToInt().coerceIn(0, 255) shl 8) or
          b.roundToInt().coerceIn(0, 255)
      }
    }
    return out
  }

  /**
   * Renders clean high-contrast Monochrome Mono (designed both as a minimal monochrome pack
   * AND as an ultra-clean input for HyperOS Monet / Tinted coloring!).
   */
  private fun compositeMonochrome(model: ForegroundModel, dark: Boolean): IntArray {
    val size = model.size
    val count = size * size
    val out = IntArray(count)
    val rimEdge = computeEdgeBand(model.plateAlpha, size, max(1.5f, size * 0.016f))
    for (i in 0 until count) {
      val pa = model.plateAlpha[i]
      if (pa <= 0.004f) {
        out[i] = 0
        continue
      }
      val fa = model.fgAlpha[i]
      val tone = model.fgTone[i]
      val bgVal = if (dark) 26f else 242f
      val fgVal = if (dark) (212f + tone * 34f) else (46f - tone * 18f)
      var v = lerp(bgVal, fgVal, fa)
      // Subtle crisp hairline rim so icons remain legible on matching light/dark wallpapers.
      val rim = rimEdge[i]
      if (rim > 0.01f) {
        v = lerp(v, if (dark) 82f else 204f, rim * 0.45f)
      }
      val ch = v.roundToInt().coerceIn(0, 255)
      val finalA = (pa * 255f).roundToInt().coerceIn(0, 255)
      out[i] = (finalA shl 24) or (ch shl 16) or (ch shl 8) or ch
    }
    return out
  }

  private fun dominantBorderColor(pixels: IntArray, size: Int): Int {
    val bins = IntArray(4096)
    val rSum = LongArray(4096)
    val gSum = LongArray(4096)
    val bSum = LongArray(4096)
    val band = max(2, size / 10)
    var bestBin = 0
    var bestCount = 0
    for (y in 0 until size) {
      val onYBorder = y < band || y >= size - band
      val row = y * size
      for (x in 0 until size) {
        if (!onYBorder && x >= band && x < size - band) continue
        val c = pixels[row + x]
        if ((c ushr 24) < 200) continue
        val r = (c ushr 16) and 255
        val g = (c ushr 8) and 255
        val b = c and 255
        val bin = ((r ushr 4) shl 8) or ((g ushr 4) shl 4) or (b ushr 4)
        val n = ++bins[bin]
        rSum[bin] += r
        gSum[bin] += g
        bSum[bin] += b
        if (n > bestCount) {
          bestCount = n
          bestBin = bin
        }
      }
    }
    if (bestCount == 0) return 0xFFFFFFFF.toInt()
    val r = (rSum[bestBin] / bestCount).toInt().coerceIn(0, 255)
    val g = (gSum[bestBin] / bestCount).toInt().coerceIn(0, 255)
    val b = (bSum[bestBin] / bestCount).toInt().coerceIn(0, 255)
    return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
  }

  /** Apple iOS continuous superellipse (`|x|^n + |y|^n <= 1`, n=5) anti-aliased alpha mask. */
  private fun buildSquircleAlpha(size: Int): FloatArray {
    val half = size * 0.5f
    val invHalf = 1f / (half - 0.5f)
    val n = 5.0
    val aaStep = 2.2f / size
    return FloatArray(size * size) { idx ->
      val x = ((idx % size) + 0.5f - half) * invHalf
      val y = ((idx / size) + 0.5f - half) * invHalf
      val d = (abs(x.toDouble()).pow(n) + abs(y.toDouble()).pow(n)).pow(1.0 / n).toFloat()
      ((1f - d) / aaStep + 0.5f).coerceIn(0f, 1f)
    }
  }

  /** Computes a smooth inner perimeter band of width [bandPx] around [plateAlpha]. */
  private fun computeEdgeBand(plateAlpha: FloatArray, size: Int, bandPx: Float): FloatArray {
    val r = max(1, bandPx.roundToInt())
    // Fast separable minimum erosion of plateAlpha to locate the inner perimeter ring.
    val hMin = FloatArray(plateAlpha.size)
    for (y in 0 until size) {
      val row = y * size
      for (x in 0 until size) {
        var m = 1f
        val x0 = max(0, x - r)
        val x1 = min(size - 1, x + r)
        if (x - r < 0 || x + r >= size) m = 0f
        else for (k in x0..x1) {
          val v = plateAlpha[row + k]
          if (v < m) m = v
        }
        hMin[row + x] = m
      }
    }
    val eroded = FloatArray(plateAlpha.size)
    for (y in 0 until size) {
      val y0 = max(0, y - r)
      val y1 = min(size - 1, y + r)
      val row = y * size
      for (x in 0 until size) {
        var m = if (y - r < 0 || y + r >= size) 0f else 1f
        if (m > 0f) {
          for (k in y0..y1) {
            val v = hMin[k * size + x]
            if (v < m) m = v
          }
        }
        eroded[row + x] = m
      }
    }
    val blurred = boxBlur(eroded, size, max(1, r / 2))
    return FloatArray(plateAlpha.size) { i ->
      (plateAlpha[i] * (1f - blurred[i])).coerceIn(0f, 1f)
    }
  }

  private fun boxBlur(src: FloatArray, size: Int, radius: Int): FloatArray {
    if (radius <= 0) return src
    val temp = FloatArray(src.size)
    val out = FloatArray(src.size)
    val inv = 1f / (2 * radius + 1)
    // Horizontal pass
    for (y in 0 until size) {
      val row = y * size
      var sum = 0f
      for (dx in -radius..radius) {
        sum += src[row + dx.coerceIn(0, size - 1)]
      }
      for (x in 0 until size) {
        temp[row + x] = sum * inv
        val addX = (x + radius + 1).coerceAtMost(size - 1)
        val remX = (x - radius).coerceAtLeast(0)
        sum += src[row + addX] - src[row + remX]
      }
    }
    // Vertical pass
    for (x in 0 until size) {
      var sum = 0f
      for (dy in -radius..radius) {
        sum += temp[dy.coerceIn(0, size - 1) * size + x]
      }
      for (y in 0 until size) {
        out[y * size + x] = sum * inv
        val addY = (y + radius + 1).coerceAtMost(size - 1)
        val remY = (y - radius).coerceAtLeast(0)
        sum += temp[addY * size + x] - temp[remY * size + x]
      }
    }
    return out
  }

  private fun luma(c: Int): Float =
    (0.2126f * ((c ushr 16) and 255) + 0.7152f * ((c ushr 8) and 255) + 0.0722f * (c and 255)) / 255f

  private fun saturation(c: Int): Float {
    val r = (c ushr 16) and 255
    val g = (c ushr 8) and 255
    val b = c and 255
    val hi = max(r, max(g, b))
    val lo = min(r, min(g, b))
    return if (hi == 0) 0f else (hi - lo).toFloat() / hi
  }

  private fun colorDist(a: Int, b: Int): Float {
    val dr = (((a ushr 16) and 255) - ((b ushr 16) and 255)) / 255f
    val dg = (((a ushr 8) and 255) - ((b ushr 8) and 255)) / 255f
    val db = ((a and 255) - (b and 255)) / 255f
    return sqrt((dr * dr + dg * dg + db * db) / 3f)
  }

  private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
}
