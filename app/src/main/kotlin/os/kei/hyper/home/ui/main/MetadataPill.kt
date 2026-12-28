package os.kei.hyper.home.ui.main

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import androidx.compose.runtime.staticCompositionLocalOf
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val LocalOnTintedSurface = staticCompositionLocalOf { false }

@Composable
internal fun MetadataPill(
  label: String,
  color: Color,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  onTintedSurface: Boolean = LocalOnTintedSurface.current,
  leadingIcon: ImageVector? = null,
  trailingContent: (@Composable RowScope.() -> Unit)? = null,
  onClickLabel: String? = null,
  onClick: (() -> Unit)? = null,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val scheme = MiuixTheme.colorScheme
  val isNeutral = color == scheme.onSurfaceSecondary ||
    color == scheme.onSurfaceVariantSummary ||
    color == scheme.onSurface
  val targetForeground = when {
    isNeutral -> if (dark) scheme.onSurfaceSecondary else Color(0xFF424650)
    else -> os4ReadableAccent(color, dark)
  }
  val targetBackground = when {
    onTintedSurface && !dark -> Color.White.copy(alpha = 0.72f)
    onTintedSurface && dark -> Color.White.copy(alpha = 0.13f)
    isNeutral -> if (dark) Color.White.copy(alpha = 0.10f) else Color(0xFF1F2430).copy(alpha = 0.065f)
    else -> targetForeground.copy(alpha = if (dark) 0.17f else 0.10f)
  }
  val targetBorder = when {
    dark -> Color.Transparent
    onTintedSurface -> Color.White.copy(alpha = 0.88f)
    isNeutral -> Color(0xFF1F2430).copy(alpha = 0.10f)
    else -> targetForeground.copy(alpha = 0.22f)
  }
  val animatedFg by animateColorAsState(
    targetValue = targetForeground,
    animationSpec = Os4Motion.colorSpring(),
    label = "metadata-pill-fg",
  )
  val animatedBg by animateColorAsState(
    targetValue = targetBackground,
    animationSpec = Os4Motion.colorSpring(),
    label = "metadata-pill-bg",
  )
  val animatedBorder by animateColorAsState(
    targetValue = targetBorder,
    animationSpec = Os4Motion.colorSpring(),
    label = "metadata-pill-border",
  )
  val horizontalPadding = if (compact) 6.dp else 8.dp
  val verticalPadding = if (compact) 2.dp else 4.dp
  val pressSource = if (onClick != null) rememberOs4PressSource() else null
  val interactiveModifier = if (pressSource != null && onClick != null) {
    Modifier.clickable(
      interactionSource = pressSource,
      indication = LocalIndication.current,
      role = Role.Button,
      onClickLabel = onClickLabel,
      onClick = onClick,
    )
  } else Modifier
  Row(
    modifier = modifier
      .then(if (pressSource != null) Modifier.glassPress(pressSource) else Modifier)
      .clip(CircleShape)
      .background(animatedBg)
      .then(if (animatedBorder.alpha > 0.01f) Modifier.border(0.5.dp, animatedBorder, CircleShape) else Modifier)
      .then(interactiveModifier)
      .animateContentSize(Os4Motion.revealSpring())
      .padding(horizontal = horizontalPadding, vertical = verticalPadding),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        modifier = Modifier.size(if (compact) 11.dp else 12.dp),
        tint = animatedFg,
      )
    }
    Text(
      text = label,
      style = MiuixTheme.textStyles.footnote2,
      fontWeight = FontWeight.Medium,
      color = animatedFg,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    if (trailingContent != null) {
      trailingContent()
    }
  }
}
