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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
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
 * Self-contained HyperOS 4 soft-light glass preview over a Light/Dark-adapted material stage.
 *
 * Uses a leaf [Backdrop] (matching `Os4ViewTabs`) so it renders real backdrop blur + optical lens
 * refraction + feathered 360-degree luminous soft-light rim without creating a RenderNode cycle
 * with the page's outer `layerBackdrop`.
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
  // Light mode uses HyperOS 4's subtly smoked translucent glass interior so the luminous white rim
  // pops crisply (matching real Volume Pill glass); dark mode uses airy luminous crystal tint.
  val frostTint = if (isDark) Color(0xFFEAF0FF).copy(alpha = 0.14f) else Color(0xFF2B3548).copy(alpha = 0.16f)

  Box(
    modifier = Modifier
      .fillMaxWidth()
      .height(58.dp)
      .drawBehind { drawPreviewStage(surface, isDark) },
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
                  blur(3.5.dp.toPx(), 3.5.dp.toPx())
                  lens(
                    refractionHeight = 3.dp.toPx(),
                    refractionAmount = 6.dp.toPx(),
                  )
                },
                onDrawSurface = { drawRect(frostTint) },
                onDrawFront = { drawSoftLightGlassRim(isDark) },
              )
            } else {
              Modifier.drawBehind {
                val radius = CornerRadius(size.height * 0.5f)
                drawRoundRect(
                  color = if (isDark) Color.White.copy(alpha = 0.22f) else Color(0xFF334055).copy(alpha = 0.22f),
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
  val leftTone = lerp(surface, Color(0xFF6AAED4), if (isDark) 0.42f else 0.50f)
  val midTone = lerp(surface, Color(0xFF8ABEDB), if (isDark) 0.30f else 0.40f)
  val rightTone = lerp(surface, Color(0xFF5D5E9E), if (isDark) 0.46f else 0.44f)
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
  val glow = if (isDark) Color(0xFFBBDFFF).copy(alpha = 0.24f) else Color.White.copy(alpha = 0.44f)
  drawCircle(
    brush = Brush.radialGradient(
      colors = listOf(glow, Color.Transparent),
      center = Offset(size.width * 0.34f, size.height * 0.22f),
      radius = size.height * 1.45f,
    ),
    radius = size.height * 1.45f,
    center = Offset(size.width * 0.34f, size.height * 0.22f),
  )
}

private fun DrawScope.drawSoftLightGlassRim(isDark: Boolean) {
  // Soft inner feather halo (2dp) + crisp outer luminous rim (0.9dp) to replicate HyperOS 4's
  // 5-7px optical rim falloff without a hard vector border.
  val haloWidth = 1.9.dp.toPx().coerceAtLeast(2f)
  val haloInset = haloWidth * 0.5f
  drawRoundRect(
    color = Color.White.copy(alpha = if (isDark) 0.16f else 0.26f),
    topLeft = Offset(haloInset, haloInset),
    size = Size((size.width - haloWidth).coerceAtLeast(1f), (size.height - haloWidth).coerceAtLeast(1f)),
    cornerRadius = CornerRadius((size.height * 0.5f - haloInset).coerceAtLeast(0.5f)),
    style = Stroke(width = haloWidth),
  )

  val strokeWidth = 0.9.dp.toPx().coerceAtLeast(1f)
  val inset = strokeWidth * 0.5f
  val radius = CornerRadius((size.height * 0.5f - inset).coerceAtLeast(0.5f))
  val rimSize = Size(
    (size.width - strokeWidth).coerceAtLeast(1f),
    (size.height - strokeWidth).coerceAtLeast(1f),
  )
  drawRoundRect(
    color = Color.White.copy(alpha = if (isDark) 0.36f else 0.56f),
    topLeft = Offset(inset, inset),
    size = rimSize,
    cornerRadius = radius,
    style = Stroke(width = strokeWidth),
  )
  drawRoundRect(
    brush = Brush.linearGradient(
      colorStops = arrayOf(
        0.00f to Color.White.copy(alpha = if (isDark) 0.88f else 0.96f),
        0.38f to Color.White.copy(alpha = if (isDark) 0.22f else 0.34f),
        0.65f to Color.White.copy(alpha = if (isDark) 0.24f else 0.38f),
        1.00f to Color.White.copy(alpha = if (isDark) 0.72f else 0.86f),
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
