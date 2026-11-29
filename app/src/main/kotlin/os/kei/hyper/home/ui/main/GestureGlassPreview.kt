package os.kei.hyper.home.ui.main

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.liquid.lens
import os.kei.hyper.home.ui.components.liquid.vibrancy
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Self-contained HyperOS 4 soft-light glass ("柔光玻璃") preview over a clipped Light/Dark-adapted
 * crystal wave stage.
 *
 * Uses a leaf [Backdrop] (matching `Os4ViewTabs`) with minimal blur + meniscus optical lens
 * refraction + soft ambient contact shadow + refined hairline 360-degree Fresnel specular rim so
 * the preview faithfully mirrors the live SystemUI soft-light glass gesture handle in both Dark
 * smoked-crystal and Light crystal themes without creating a RenderNode cycle.
 */
@Composable
internal fun GestureGlassPreview(enabled: Boolean) {
  val isDark = LocalKeiHomeDarkTheme.current
  val surface = MiuixTheme.colorScheme.surface
  val shaderSupported = remember { isRuntimeShaderSupported() }
  val stageBackdrop = remember(surface, isDark) { GesturePreviewStageBackdrop(surface, isDark) }
  val glassMix by animateFloatAsState(
    targetValue = if (enabled) 1f else 0f,
    animationSpec = Os4Motion.stateSpring(),
    label = "gesture-glass-mix",
  )

  val stockInk = if (isDark) Color.White.copy(alpha = 0.56f) else Color(0xFF1F2329).copy(alpha = 0.44f)
  // Match the live soft-light glass handle: sleek smoked crystal in Dark mode, clear luminous
  // crystal in Light mode (never chalky white or muddy gray).
  val crystalTint = if (isDark) Color(0xFF141820).copy(alpha = 0.42f) else Color(0xFFF6F9FF).copy(alpha = 0.14f)

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(58.dp)
      .clipToBounds()
      .drawBehind {
        drawPreviewStage(surface, isDark)
        if (!isDark && glassMix > 0.01f) {
          drawPreviewAmbientShadow(glassMix)
        }
      },
    contentAlignment = Alignment.Center,
  ) {
    if (glassMix < 0.999f) {
      Box(
        modifier = Modifier
          .size(width = 124.dp, height = 6.dp)
          .drawBehind {
            val alpha = (1f - glassMix).coerceIn(0f, 1f)
            val radius = CornerRadius(size.height * 0.5f)
            drawRoundRect(
              color = stockInk.copy(alpha = stockInk.alpha * alpha),
              cornerRadius = radius,
            )
          },
      )
    }

    if (glassMix > 0.001f) {
      Box(
        modifier = Modifier
          .size(width = 124.dp, height = 6.dp)
          .graphicsLayer { alpha = glassMix.coerceIn(0f, 1f) }
          .then(
            if (shaderSupported) {
              Modifier.drawBackdrop(
                backdrop = stageBackdrop,
                shape = { CircleShape },
                effects = {
                  padding = maxOf(padding, 10.dp.toPx())
                  vibrancy()
                  // Keep blur minimal so the fluid HyperOS 4 blue wave visibly bends at the
                  // capsule meniscus ("柔光玻璃") rather than turning into frosted fog ("轻透磨砂").
                  blur(0.75.dp.toPx(), 0.75.dp.toPx())
                  lens(
                    refractionHeight = 2.6.dp.toPx(),
                    refractionAmount = 9.0.dp.toPx(),
                  )
                },
                onDrawSurface = { drawRect(crystalTint) },
                onDrawFront = { drawSoftLightGlassRim(isDark) },
              )
            } else {
              Modifier.drawBehind {
                val radius = CornerRadius(size.height * 0.5f)
                drawRoundRect(
                  color = if (isDark) Color(0xFF1F242D).copy(alpha = 0.72f) else Color.White.copy(alpha = 0.52f),
                  cornerRadius = radius,
                )
                drawSoftLightGlassRim(isDark)
              }
            },
          ),
      )
    }
  }
}

private class GesturePreviewStageBackdrop(
  private val surface: Color,
  private val isDark: Boolean,
) : Backdrop {
  override val isCoordinatesDependent = false

  override fun DrawScope.drawBackdrop(
    density: Density,
    coordinates: LayoutCoordinates?,
    layerBlock: (GraphicsLayerScope.() -> Unit)?,
    downscaleFactor: Float,
  ) {
    drawPreviewStage(surface, isDark)
  }
}

private fun DrawScope.drawPreviewStage(surface: Color, isDark: Boolean) {
  val leftTone = lerp(surface, Color(0xFF7CB8E8), if (isDark) 0.16f else 0.28f)
  val midTone = lerp(surface, Color(0xFFC2E2F8), if (isDark) 0.10f else 0.24f)
  val rightTone = lerp(surface, Color(0xFF5674C8), if (isDark) 0.22f else 0.26f)
  drawRect(
    brush = Brush.linearGradient(
      colorStops = arrayOf(
        0.00f to leftTone,
        0.52f to midTone,
        1.00f to rightTone,
      ),
      start = Offset.Zero,
      end = Offset(size.width, size.height),
    ),
  )

  // Soft fluid HyperOS 4 ocean-blue S-wave passing gracefully behind the glass pill (inspired by
  // HyperOS 4's "柔光玻璃" material preview card, strictly clipped within the 58dp banner).
  val primaryWave = Path().apply {
    moveTo(-size.width * 0.04f, size.height * 0.86f)
    cubicTo(
      size.width * 0.24f,
      size.height * 0.12f,
      size.width * 0.52f,
      size.height * 0.94f,
      size.width * 1.04f,
      size.height * 0.18f,
    )
  }
  drawPath(
    path = primaryWave,
    brush = Brush.linearGradient(
      colors = if (isDark) {
        listOf(
          Color(0xFF1F6FEB).copy(alpha = 0.52f),
          Color(0xFF42B4F5).copy(alpha = 0.36f),
          Color(0xFF2B62D6).copy(alpha = 0.44f),
        )
      } else {
        listOf(
          Color(0xFF1D6CE0).copy(alpha = 0.48f),
          Color(0xFF4CC3FF).copy(alpha = 0.42f),
          Color(0xFF2C6CE6).copy(alpha = 0.40f),
        )
      },
      start = Offset(0f, size.height),
      end = Offset(size.width, 0f),
    ),
    style = Stroke(width = 18.dp.toPx(), cap = StrokeCap.Round),
  )

  // Fine crisp accent contour following the wave so meniscus refraction is immediately visible.
  val crestContour = Path().apply {
    moveTo(size.width * 0.08f, size.height * 0.94f)
    cubicTo(
      size.width * 0.30f,
      size.height * 0.22f,
      size.width * 0.56f,
      size.height * 0.98f,
      size.width * 0.94f,
      size.height * 0.08f,
    )
  }
  drawPath(
    path = crestContour,
    color = if (isDark) Color(0xFF8CCFFF).copy(alpha = 0.20f) else Color(0xFF0A2E6E).copy(alpha = 0.22f),
    style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round),
  )
}

private fun DrawScope.drawPreviewAmbientShadow(glassMix: Float) {
  val pillW = 124.dp.toPx()
  val pillH = 6.dp.toPx()
  val cx = size.width * 0.5f
  val cy = size.height * 0.5f
  val alpha = glassMix.coerceIn(0f, 1f)
  // Soft layered ambient contact halo + floating elevation shadow strictly inside the 58dp stage.
  for (layer in 0..2) {
    val expand = (1.1f + layer * 1.4f).dp.toPx()
    val dropY = (0.45f + layer * 0.55f).dp.toPx()
    val w = pillW + expand * 2f
    val h = pillH + expand * 2f
    drawRoundRect(
      color = Color(0xFF142038).copy(alpha = (0.040f - layer * 0.011f) * alpha),
      topLeft = Offset(cx - w * 0.5f, cy - h * 0.5f + dropY),
      size = Size(w, h),
      cornerRadius = CornerRadius(h * 0.5f),
    )
  }
}

private fun DrawScope.drawSoftLightGlassRim(isDark: Boolean) {
  // Refined inner Fresnel halo (~1.15dp) + single razor-crisp hairline specular rim (~0.60dp),
  // calibrated to match the live v8/v9 Dark smoked-crystal and Light crystal gesture handle.
  val haloWidth = 1.15.dp.toPx().coerceAtLeast(1.5f)
  val haloInset = haloWidth * 0.5f
  drawRoundRect(
    color = Color.White.copy(alpha = if (isDark) 0.06f else 0.15f),
    topLeft = Offset(haloInset, haloInset),
    size = Size((size.width - haloWidth).coerceAtLeast(1f), (size.height - haloWidth).coerceAtLeast(1f)),
    cornerRadius = CornerRadius((size.height * 0.5f - haloInset).coerceAtLeast(0.5f)),
    style = Stroke(width = haloWidth),
  )

  val strokeWidth = 0.60.dp.toPx().coerceAtLeast(1f)
  val inset = strokeWidth * 0.5f
  val radius = CornerRadius((size.height * 0.5f - inset).coerceAtLeast(0.5f))
  val rimSize = Size(
    (size.width - strokeWidth).coerceAtLeast(1f),
    (size.height - strokeWidth).coerceAtLeast(1f),
  )
  drawRoundRect(
    brush = Brush.linearGradient(
      colorStops = arrayOf(
        0.00f to Color(0xFFF3FAFF).copy(alpha = if (isDark) 0.46f else 0.92f),
        0.36f to Color.White.copy(alpha = if (isDark) 0.22f else 0.48f),
        0.64f to Color.White.copy(alpha = if (isDark) 0.24f else 0.52f),
        1.00f to Color(0xFFFFFDF8).copy(alpha = if (isDark) 0.40f else 0.84f),
      ),
      start = Offset(0f, 0f),
      end = Offset(size.width, size.height),
    ),
    topLeft = Offset(inset, inset),
    size = rimSize,
    cornerRadius = radius,
    style = Stroke(width = strokeWidth),
  )
}
