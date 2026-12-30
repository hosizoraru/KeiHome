package os.kei.hyper.home.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal data class Os4DialogAction(
  val text: String,
  val onClick: () -> Unit,
  val role: GlassDialogButtonRole = GlassDialogButtonRole.Normal,
  val enabled: Boolean = true,
  val tag: String? = null,
)

@Composable
internal fun Os4ActionDialog(
  show: Boolean,
  onDismissRequest: () -> Unit,
  title: String,
  summary: String? = null,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
  actions: List<Os4DialogAction>,
  artwork: (@Composable () -> Unit)? = null,
  onDismissFinished: (() -> Unit)? = null,
  dismissible: Boolean = true,
  verticalActions: Boolean = false,
  footer: (@Composable () -> Unit)? = null,
  details: @Composable () -> Unit = {},
) {
  val maxHeight = LocalWindowInfo.current.containerDpSize.height * 0.7f
  Os4Dialog(show, onDismissRequest, modifier = modifier.semantics { paneTitle = title },
    onDismissFinished = onDismissFinished, dismissible = dismissible) {
    // The MIUIX host already supplies 24dp insets. Keep only spacing between content here.
    Column(Modifier.fillMaxWidth().heightIn(max = maxHeight),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(16.dp)) {
      Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        if (artwork != null) artwork()
        else if (icon != null) Box(Modifier.size(32.dp)
          .squircleBackground(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.1f), 8.dp),
          contentAlignment = Alignment.Center) {
          Icon(icon, contentDescription = null, modifier = Modifier.size(21.dp),
            tint = MiuixTheme.colorScheme.onSurface)
        }
        Text(title, Modifier.fillMaxWidth(), style = MiuixTheme.textStyles.title4,
          fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
        if (summary != null) Text(summary, Modifier.fillMaxWidth(), style = MiuixTheme.textStyles.body1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary)
        details()
      }
      if (footer != null) footer()
      Os4DialogActions(actions, Modifier.padding(top = 8.dp), forceVertical = verticalActions)
    }
  }
}

@Composable
internal fun Os4DialogActions(
  actions: List<Os4DialogAction>,
  modifier: Modifier = Modifier,
  forceVertical: Boolean = false,
  preserveOrder: Boolean = false,
) {
  if (actions.isEmpty()) return
  val buttonStyle = MiuixTheme.textStyles.button
  val textMeasurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val layoutDirection = LocalLayoutDirection.current
  val labels = remember(actions) { actions.map { it.text } }
  val maxLabelWidthPx = remember(labels, buttonStyle, density, layoutDirection, textMeasurer) {
    labels.maxOfOrNull { label ->
      textMeasurer.measure(
        text = label,
        style = buttonStyle,
        maxLines = 1,
        softWrap = false,
      ).size.width
    } ?: 0
  }
  BoxWithConstraints(modifier.fillMaxWidth()) {
    val gap = 12.dp
    val sideBySideFits = actions.size == 2 &&
      !forceVertical &&
      maxWidth >= 280.dp &&
      density.fontScale <= 1.3f &&
      dialogButtonPairFits(
        containerWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth else with(density) { maxWidth.roundToPx() },
        gapPx = with(density) { gap.roundToPx() },
        horizontalInsetPx = with(density) { (Os4DialogButtonHorizontalPadding * 2).roundToPx() },
        safetyPx = with(density) { 4.dp.roundToPx() },
        maxLabelWidthPx = maxLabelWidthPx,
      )
    val vertical = actions.size == 1 || !sideBySideFits
    val button: @Composable (Os4DialogAction, Modifier) -> Unit = { action, buttonModifier ->
      Os4DialogButton(action.text, action.onClick, enabled = action.enabled, role = action.role,
        modifier = buttonModifier.then(action.tag?.let { Modifier.testTag(it) } ?: Modifier))
    }
    if (vertical) {
      val ordered = if (!preserveOrder && actions.size == 2 &&
        actions.count { it.role == GlassDialogButtonRole.Normal } == 1
      ) {
        actions.sortedBy { it.role == GlassDialogButtonRole.Normal }
      } else {
        actions
      }
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ordered.forEach { button(it, Modifier.fillMaxWidth()) }
      }
    } else {
      Row(
        Modifier.fillMaxWidth().height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(gap),
      ) {
        actions.forEach { button(it, Modifier.weight(1f).fillMaxHeight()) }
      }
    }
  }
}

/**
 * Renders paired rows of dialog/sheet actions (e.g. a 2x2 style action matrix) using one shared
 * text-width measurement so all rows stay aligned side-by-side or cleanly stack together in order.
 */
@Composable
internal fun Os4DialogActionGrid(
  rows: List<List<Os4DialogAction>>,
  modifier: Modifier = Modifier,
  horizontalGap: Dp = 10.dp,
  verticalGap: Dp = 10.dp,
) {
  val nonEmptyRows = remember(rows) { rows.filter { it.isNotEmpty() } }
  if (nonEmptyRows.isEmpty()) return
  val buttonStyle = MiuixTheme.textStyles.button
  val textMeasurer = rememberTextMeasurer()
  val density = LocalDensity.current
  val layoutDirection = LocalLayoutDirection.current
  val allActions = remember(nonEmptyRows) { nonEmptyRows.flatten() }
  val labels = remember(allActions) { allActions.map { it.text } }
  val maxLabelWidthPx = remember(labels, buttonStyle, density, layoutDirection, textMeasurer) {
    labels.maxOfOrNull { label ->
      textMeasurer.measure(
        text = label,
        style = buttonStyle,
        maxLines = 1,
        softWrap = false,
      ).size.width
    } ?: 0
  }
  BoxWithConstraints(modifier.fillMaxWidth()) {
    val pairFits = nonEmptyRows.all { it.size <= 2 } &&
      maxWidth >= 280.dp &&
      density.fontScale <= 1.3f &&
      dialogButtonPairFits(
        containerWidthPx = if (constraints.hasBoundedWidth) constraints.maxWidth else with(density) { maxWidth.roundToPx() },
        gapPx = with(density) { horizontalGap.roundToPx() },
        horizontalInsetPx = with(density) { (Os4DialogButtonHorizontalPadding * 2).roundToPx() },
        safetyPx = with(density) { 4.dp.roundToPx() },
        maxLabelWidthPx = maxLabelWidthPx,
      )
    val button: @Composable (Os4DialogAction, Modifier) -> Unit = { action, buttonModifier ->
      Os4DialogButton(
        text = action.text,
        onClick = action.onClick,
        enabled = action.enabled,
        role = action.role,
        modifier = buttonModifier.then(action.tag?.let { Modifier.testTag(it) } ?: Modifier),
      )
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(if (pairFits) verticalGap else 8.dp)) {
      if (pairFits) {
        nonEmptyRows.forEach { row ->
          Row(
            Modifier.fillMaxWidth().height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(horizontalGap),
          ) {
            row.forEach { action ->
              button(action, Modifier.weight(1f).fillMaxHeight())
            }
          }
        }
      } else {
        allActions.forEach { action ->
          button(action, Modifier.fillMaxWidth())
        }
      }
    }
  }
}

internal fun dialogButtonPairFits(
  containerWidthPx: Int,
  gapPx: Int,
  horizontalInsetPx: Int,
  safetyPx: Int,
  maxLabelWidthPx: Int,
): Boolean {
  val slotTextPx = ((containerWidthPx - gapPx) / 2 - horizontalInsetPx - safetyPx).coerceAtLeast(0)
  return maxLabelWidthPx <= slotTextPx
}
