package os.kei.hyper.home.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Light/Dark calibrated semantic accent palette. Light hues target >= 5.0:1 contrast on white and
 * 10%-tinted pill fills; Dark hues preserve luminous HyperOS jewel tones on dark cards.
 */
internal object Os4BadgePalette {
  val Blue: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFF56A8FF) else Color(0xFF0D5BD9)
  val Pink: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFFF3749E) else Color(0xFFB81D52)
  val Gold: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFFDFBE66) else Color(0xFFA86200)
  val Teal: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFF42D4CA) else Color(0xFF0B6B65)
  val Purple: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFFA68BFF) else Color(0xFF5B38C8)
  val Green: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFF5AD882) else Color(0xFF16743B)
  val Orange: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFFFFAC4D) else Color(0xFFA64D00)
  val Indigo: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFF88A2FF) else Color(0xFF374EC2)
  val Success: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFF74D99A) else Color(0xFF16743B)
  val Warning: Color
    @Composable get() = if (LocalKeiHomeDarkTheme.current) Color(0xFFE9C46B) else Color(0xFF8A5600)
}

/**
 * Clamps dynamic accent/Monet/wallpaper colors so small pill text and badge icons stay legible
 * on both Light (#FFFFFF + 10% tint) and Dark (#242424 + 18% tint) surfaces.
 */
internal fun os4ReadableAccent(color: Color, dark: Boolean): Color {
  if (color.alpha <= 0.01f) return color
  val opaque = color.copy(alpha = 1f)
  val lum = opaque.luminance()
  if (!dark && lum <= 0.145f) return color
  if (dark && lum >= 0.30f) return color
  val r = opaque.red
  val g = opaque.green
  val b = opaque.blue
  val max = maxOf(r, g, b)
  val min = minOf(r, g, b)
  val delta = max - min
  val lightness = (max + min) * 0.5f
  val hue = when {
    delta == 0f -> 0f
    max == r -> 60f * (((g - b) / delta) % 6f)
    max == g -> 60f * (((b - r) / delta) + 2f)
    else -> 60f * (((r - g) / delta) + 4f)
  }.let { if (it < 0f) it + 360f else it }
  val sat = if (delta == 0f) 0f else delta / (1f - abs(2f * lightness - 1f)).coerceAtLeast(1e-5f)
  val targetSat = if (!dark) sat.coerceAtMost(0.88f) else sat.coerceAtMost(0.95f)
  fun fromHsl(l: Float): Color {
    val c = (1f - abs(2f * l - 1f)) * targetSat
    val x = c * (1f - abs((hue / 60f) % 2f - 1f))
    val m = l - c * 0.5f
    val (r1, g1, b1) = when {
      hue < 60f -> Triple(c, x, 0f)
      hue < 120f -> Triple(x, c, 0f)
      hue < 180f -> Triple(0f, c, x)
      hue < 240f -> Triple(0f, x, c)
      hue < 300f -> Triple(x, 0f, c)
      else -> Triple(c, 0f, x)
    }
    return Color(
      red = (r1 + m).coerceIn(0f, 1f),
      green = (g1 + m).coerceIn(0f, 1f),
      blue = (b1 + m).coerceIn(0f, 1f),
      alpha = color.alpha,
    )
  }
  val finalLightness = if (!dark) {
    var low = 0.08f
    var high = lightness.coerceAtLeast(0.08f)
    repeat(10) {
      val mid = (low + high) * 0.5f
      if (fromHsl(mid).luminance() > 0.145f) high = mid else low = mid
    }
    low
  } else {
    var low = lightness.coerceAtMost(0.92f)
    var high = 0.92f
    repeat(10) {
      val mid = (low + high) * 0.5f
      if (fromHsl(mid).luminance() < 0.30f) low = mid else high = mid
    }
    high
  }
  return fromHsl(finalLightness)
}

/** Inset container fill that reliably separates from both opaque Cards and frosted GlassCards. */
@Composable
internal fun os4InsetSurfaceColor(): Color {
  val dark = LocalKeiHomeDarkTheme.current
  return if (LocalOs4GlassSurface.current) {
    MiuixTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.08f else 0.055f)
  } else {
    if (dark) MiuixTheme.colorScheme.surfaceContainerHighest else Color(0xFFF1F3F7)
  }
}

/** Subtle hairline border that frames light wells, swatches, and chips without visual clutter. */
@Composable
internal fun os4SubtleBorderColor(alphaLight: Float = 0.10f, alphaDark: Float = 0.12f): Color =
  if (LocalKeiHomeDarkTheme.current) Color.White.copy(alpha = alphaDark)
  else Color(0xFF1F2430).copy(alpha = alphaLight)

/** Hairline edge around bare app icons so white/pale Light icons never vanish on white cards. */
@Composable
internal fun Modifier.os4IconHairline(cornerRadius: Dp = 10.dp): Modifier {
  val dark = LocalKeiHomeDarkTheme.current
  return if (dark) this
  else squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), cornerRadius)
}

@Composable
internal fun Os4FilterChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  accent: Color = MiuixTheme.colorScheme.primary,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val readableAccent = os4ReadableAccent(accent, dark)
  val alphaScale = if (enabled) 1f else 0.45f
  val bg by animateColorAsState(
    targetValue = if (selected) {
      readableAccent.copy(alpha = (if (dark) 0.22f else 0.12f) * alphaScale)
    } else {
      if (dark) MiuixTheme.colorScheme.onSurface.copy(alpha = 0.09f * alphaScale)
      else Color(0xFF1F2430).copy(alpha = 0.06f * alphaScale)
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "os4-filter-chip-bg",
  )
  val fg by animateColorAsState(
    targetValue = (if (selected) readableAccent else MiuixTheme.colorScheme.onSurfaceSecondary)
      .let { if (enabled) it else it.copy(alpha = 0.45f) },
    animationSpec = Os4Motion.colorSpring(),
    label = "os4-filter-chip-fg",
  )
  val borderColor = if (selected) {
    readableAccent.copy(alpha = (if (dark) 0.45f else 0.34f) * alphaScale)
  } else {
    os4SubtleBorderColor(alphaLight = 0.10f * alphaScale, alphaDark = 0.08f * alphaScale)
  }
  val pressSource = rememberOs4PressSource()
  Box(
    modifier
      .glassPress(pressSource, enabled)
      .clip(CircleShape)
      .background(bg)
      .border(if (selected) 1.dp else 0.5.dp, borderColor, CircleShape)
      .clickable(
        interactionSource = pressSource,
        indication = LocalIndication.current,
        enabled = enabled,
        role = Role.Button,
        onClick = onClick,
      )
      .padding(horizontal = 11.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MiuixTheme.textStyles.footnote1,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      color = fg,
      maxLines = 1,
    )
  }
}

@Composable
internal fun Os4IconBadge(
  icon: ImageVector,
  tint: Color,
  modifier: Modifier = Modifier,
  size: Dp = 36.dp,
  cornerRadius: Dp = 11.dp,
  iconSize: Dp = 19.dp,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val readable = os4ReadableAccent(tint, dark)
  Box(
    modifier
      .size(size)
      .squircleBackground(readable.copy(alpha = if (dark) 0.18f else 0.11f), cornerRadius)
      .squircleBorder(0.5.dp, readable.copy(alpha = if (dark) 0.14f else 0.20f), cornerRadius),
    contentAlignment = Alignment.Center,
  ) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(iconSize), tint = readable)
  }
}

@Composable
internal fun Os4InsetDivider(
  modifier: Modifier = Modifier,
  start: Dp = 66.dp,
  end: Dp = 16.dp,
) {
  HorizontalDivider(
    modifier = modifier.padding(start = start, end = end),
    color = MiuixTheme.colorScheme.dividerLine,
  )
}

@Composable
internal fun Os4NavigationRow(
  title: String,
  summary: String? = null,
  icon: ImageVector,
  tint: Color,
  modifier: Modifier = Modifier,
  badgeText: String? = null,
  badgeTint: Color = tint,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  val dark = LocalKeiHomeDarkTheme.current
  BasicComponent(
    title = title,
    summary = summary,
    enabled = enabled,
    role = Role.Button,
    modifier = modifier,
    startAction = { Os4IconBadge(icon = icon, tint = tint) },
    endActions = {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (!badgeText.isNullOrBlank()) {
          val readableBadge = os4ReadableAccent(badgeTint, dark)
          val shape = RoundedCornerShape(9.dp)
          Text(
            text = badgeText,
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = readableBadge,
            modifier = Modifier
              .clip(shape)
              .background(readableBadge.copy(alpha = if (dark) 0.18f else 0.10f))
              .then(
                if (dark) Modifier
                else Modifier.border(0.5.dp, readableBadge.copy(alpha = 0.22f), shape),
              )
              .padding(horizontal = 8.dp, vertical = 3.dp),
          )
        }
        Os4TrailingChevron()
      }
    },
    onClick = onClick,
  )
}
