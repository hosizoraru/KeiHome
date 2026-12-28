package os.kei.hyper.home.ui.components

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.squircle.squircleClip

@Composable
internal fun rememberOs4PressSource(): MutableInteractionSource = remember { MutableInteractionSource() }

/**
 * Press-feedback click helper for **standalone** custom interactive surfaces without preceding
 * background/border modifiers (where the whole surface scales together and clips its press tint).
 *
 * - Never apply `glassPress` or `os4Clickable` to `BasicComponent` or rows inside a stationary
 *   `Card` / `GlassCard` (shrinking a child exposes a sharp rectangular `MiuixIndication` block).
 * - For standalone clickable `Card` / `GlassCard` containers, prefer native `onClick` with
 *   `pressFeedbackType = PressFeedbackType.Sink` and `showIndication = true`.
 * - For custom chips/pills that draw their own background or border, place `glassPress(source)`
 *   before `clip`/`background`/`border` and `clickable(source, LocalIndication.current)` after.
 */
@Composable
internal fun Modifier.os4Clickable(
  enabled: Boolean = true,
  onClickLabel: String? = null,
  role: Role? = null,
  cornerRadius: Dp? = null,
  shape: Shape? = null,
  indication: Indication? = LocalIndication.current,
  onClick: () -> Unit,
): Modifier {
  val source = rememberOs4PressSource()
  val pressed = glassPress(source, enabled)
  val surface = when {
    shape != null -> pressed.clip(shape)
    cornerRadius != null -> pressed.squircleClip(cornerRadius)
    else -> pressed
  }
  return surface.clickable(
    interactionSource = source,
    indication = indication,
    enabled = enabled,
    onClickLabel = onClickLabel,
    role = role,
    onClick = onClick,
  )
}
