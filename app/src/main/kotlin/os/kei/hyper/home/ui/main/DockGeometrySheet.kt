package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import os.kei.hyper.home.R
import os.kei.hyper.home.data.DockGlassChoice
import os.kei.hyper.home.data.DockGlassCornerStyle
import os.kei.hyper.home.data.DockGlassOptions
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Close1
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal val DockGlassCornerStyle.labelResource: Int get() = when (this) {
  DockGlassCornerStyle.ROUNDED -> R.string.dock_glass_corner_rounded
  DockGlassCornerStyle.RECENTS -> R.string.dock_glass_corner_recents
  DockGlassCornerStyle.PAD -> R.string.dock_glass_corner_pad
  DockGlassCornerStyle.CONCENTRIC -> R.string.dock_glass_corner_concentric
  DockGlassCornerStyle.CUSTOM -> R.string.dock_glass_corner_custom
}

internal val DockGlassCornerStyle.shortLabelResource: Int get() = when (this) {
  DockGlassCornerStyle.ROUNDED -> R.string.dock_glass_corner_rounded_short
  DockGlassCornerStyle.RECENTS -> R.string.dock_glass_corner_recents_short
  DockGlassCornerStyle.PAD -> R.string.dock_glass_corner_pad_short
  DockGlassCornerStyle.CONCENTRIC -> R.string.dock_glass_corner_concentric_short
  DockGlassCornerStyle.CUSTOM -> R.string.dock_glass_corner_custom_short
}

private enum class DockEditedField { CORNER, PADDING, HORIZONTAL_PADDING, OFFSET, RADIUS, RESET }

@Composable
internal fun DockGeometrySheet(
  show: Boolean,
  onDismiss: () -> Unit,
  model: HomeViewModel,
  choice: DockGlassChoice?,
  supported: Boolean?,
  layoutSupported: Boolean?,
  horizontalPaddingSupported: Boolean?,
  controlsEnabled: Boolean,
  status: DesktopFeatureStatus,
  scopeChecking: Boolean,
  inScope: Boolean,
  failed: Boolean,
  saving: Boolean,
  onRetry: () -> Unit,
) {
  var lastEdited by rememberSaveable { mutableStateOf<DockEditedField?>(null) }
  LaunchedEffect(show) {
    if (!show) lastEdited = null
  }
  val dockControls = desktopDockControls(choice, controlsEnabled && show, layoutSupported)
  val styles = listOf(
    DockGlassCornerStyle.PAD,
    DockGlassCornerStyle.RECENTS,
    DockGlassCornerStyle.ROUNDED,
    DockGlassCornerStyle.CONCENTRIC,
    DockGlassCornerStyle.CUSTOM,
  )
  val cornerSummary = when (choice?.cornerStyle) {
    DockGlassCornerStyle.RECENTS -> R.string.dock_glass_corner_recents_summary
    DockGlassCornerStyle.ROUNDED -> R.string.dock_glass_corner_rounded_summary
    DockGlassCornerStyle.PAD -> R.string.dock_glass_corner_pad_summary
    DockGlassCornerStyle.CONCENTRIC -> R.string.dock_glass_corner_concentric_summary
    DockGlassCornerStyle.CUSTOM -> R.string.dock_glass_corner_custom_summary
    null -> R.string.dock_glass_corner_summary
  }
  val layoutHint = if (!scopeChecking && supported == true && layoutSupported == false) {
    "\n" + stringResource(R.string.dock_glass_layout_unavailable)
  } else ""

  Os4DetailsSheet(
    show = show,
    onDismissRequest = onDismiss,
    modifier = Modifier.testTag("dock-glass.geometry.sheet"),
    title = stringResource(R.string.dock_geometry_sheet_title),
    insideMargin = GlassBottomSheetDefaults.InsideMargin,
    startAction = {
      IconButton(onClick = onDismiss) {
        Icon(
          rememberSymbolPainter(MiuixIcons.Symbol.Close1, defaultSize = 24.dp),
          contentDescription = stringResource(R.string.dock_geometry_close),
        )
      }
    },
  ) {
    GlassCard(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
      OverlaySpinnerPreference(
        title = stringResource(R.string.dock_glass_corner_title),
        summary = stringResource(cornerSummary) + layoutHint,
        items = styles.map {
          DropdownItem(
            text = stringResource(it.labelResource),
            enabled = desktopDockCornerStyleSupported(it, layoutSupported),
          )
        },
        selectedIndex = styles.indexOf(choice?.cornerStyle ?: DockGlassCornerStyle.PAD).coerceAtLeast(0),
        enabled = dockControls.cornerChooser,
        onSelectedIndexChange = { index ->
          if (dockControls.cornerChooser && choice != null) {
            styles.getOrNull(index)?.let { style ->
              desktopDockCornerSelection(choice, style, layoutSupported)?.let { selection ->
                lastEdited = DockEditedField.CORNER
                model.dockGlass.save(selection)
              }
            }
          }
        },
        modifier = Modifier.testTag("dock-glass.corner-style"),
      )
      DockOptionProgress(DockEditedField.CORNER, lastEdited, status)
      Os4InsetDivider(start = 16.dp)
      DockGeometrySlider(
        value = choice?.verticalPaddingDp ?: DockGlassChoice.DEFAULT_VERTICAL_PADDING_DP,
        range = 0..32,
        title = stringResource(R.string.dock_glass_padding_title),
        summary = stringResource(R.string.dock_glass_padding_summary),
        enabled = dockControls.geometry,
        onCommit = {
          lastEdited = DockEditedField.PADDING
          model.dockGlass.setVerticalPadding(it)
        },
        modifier = Modifier.testTag("dock-glass.vertical-padding"),
      )
      DockOptionProgress(DockEditedField.PADDING, lastEdited, status)
      Os4InsetDivider(start = 16.dp)
      DockGeometrySlider(
        value = choice?.horizontalPaddingDeltaDp ?: 0,
        range = DockGlassOptions.HORIZONTAL_PADDING_RANGE,
        title = stringResource(R.string.dock_glass_horizontal_padding_title),
        summary = stringResource(
          if (supported == true && horizontalPaddingSupported == false) {
            R.string.dock_glass_horizontal_padding_unavailable
          } else {
            R.string.dock_glass_horizontal_padding_summary
          },
        ),
        enabled = dockControls.geometry && horizontalPaddingSupported != false,
        signed = true,
        onCommit = {
          lastEdited = DockEditedField.HORIZONTAL_PADDING
          model.dockGlass.setHorizontalPadding(it)
        },
        modifier = Modifier.testTag("dock-glass.horizontal-padding"),
      )
      DockOptionProgress(DockEditedField.HORIZONTAL_PADDING, lastEdited, status)
      Os4InsetDivider(start = 16.dp)
      DockGeometrySlider(
        value = choice?.verticalOffsetDp ?: 0,
        range = -48..96,
        title = stringResource(R.string.dock_glass_offset_title),
        summary = stringResource(R.string.dock_glass_offset_summary),
        enabled = dockControls.geometry,
        signed = true,
        onCommit = {
          lastEdited = DockEditedField.OFFSET
          model.dockGlass.setVerticalOffset(it)
        },
        modifier = Modifier.testTag("dock-glass.vertical-offset"),
      )
      DockOptionProgress(DockEditedField.OFFSET, lastEdited, status)
      Os4AnimatedVisibility(visible = choice?.cornerStyle == DockGlassCornerStyle.CUSTOM, label = "dock-custom-radius") {
        Column {
          Os4InsetDivider(start = 16.dp)
          DockGeometrySlider(
            value = choice?.customRadiusDp ?: 24,
            range = 0..64,
            title = stringResource(R.string.dock_glass_radius_title),
            summary = stringResource(R.string.dock_glass_radius_summary),
            enabled = dockControls.geometry,
            onCommit = {
              lastEdited = DockEditedField.RADIUS
              model.dockGlass.setCustomRadius(it)
            },
            modifier = Modifier.testTag("dock-glass.custom-radius"),
          )
          DockOptionProgress(DockEditedField.RADIUS, lastEdited, status)
        }
      }
      Os4InsetDivider(start = 16.dp)
      BasicComponent(
        title = stringResource(R.string.dock_glass_reset),
        summary = stringResource(R.string.dock_glass_reset_summary) + layoutHint,
        enabled = dockControls.resetGeometry,
        onClick = {
          lastEdited = DockEditedField.RESET
          model.dockGlass.resetGeometry(layoutSupported)
        },
        modifier = Modifier.testTag("dock-glass.reset-geometry"),
      )
      DockOptionProgress(DockEditedField.RESET, lastEdited, status)
      Os4AnimatedVisibility(visible = failed && inScope, label = "dock-geometry-retry") {
        Column {
          Os4InsetDivider(start = 16.dp)
          BasicComponent(
            title = stringResource(R.string.launcher_labels_retry),
            titleColor = BasicComponentDefaults.titleColor(color = MiuixTheme.colorScheme.error),
            enabled = !scopeChecking && !saving,
            onClick = onRetry,
            modifier = Modifier.testTag("dock-glass.geometry.retry"),
          )
        }
      }
    }
  }
}

@Composable
internal fun formatDockGeometrySummary(choice: DockGlassChoice): String {
  val base = if (choice.cornerStyle == DockGlassCornerStyle.CUSTOM) {
    stringResource(R.string.dock_geometry_summary_custom_radius, choice.customRadiusDp, choice.verticalPaddingDp)
  } else {
    stringResource(R.string.dock_geometry_summary_basic, stringResource(choice.cornerStyle.shortLabelResource), choice.verticalPaddingDp)
  }
  val extras = buildList {
    if (choice.horizontalPaddingDeltaDp != 0) {
      add(stringResource(R.string.dock_geometry_summary_hpad, choice.horizontalPaddingDeltaDp))
    }
    if (choice.verticalOffsetDp != 0) {
      add(stringResource(R.string.dock_geometry_summary_offset, choice.verticalOffsetDp))
    }
  }
  return if (extras.isEmpty()) base else "$base · ${extras.joinToString(" · ")}"
}

@Composable
private fun DockOptionProgress(field: DockEditedField, lastEdited: DockEditedField?, status: DesktopFeatureStatus) {
  if (field == lastEdited) DesktopSettingProgress(status, tag = "desktop.feature.dock.geometry.progress")
}

@Composable
private fun DockGeometrySlider(
  value: Int,
  range: IntRange,
  title: String,
  summary: String,
  enabled: Boolean,
  onCommit: (Int) -> Unit,
  modifier: Modifier = Modifier,
  signed: Boolean = false,
) {
  // Keep drag samples local; one complete preference snapshot is saved on release.
  var draft by remember(value, enabled) { mutableIntStateOf(value) }
  SliderPreference(
    value = draft.toFloat(),
    onValueChange = { draft = it.roundToInt().coerceIn(range) },
    onValueChangeFinished = { if (enabled && draft != value) onCommit(draft) },
    valueRange = range.first.toFloat()..range.last.toFloat(),
    steps = range.last - range.first - 1,
    title = title,
    summary = summary,
    valueText = stringResource(
      if (signed && draft != 0) R.string.dock_glass_dp_signed else R.string.dock_glass_dp,
      draft,
    ),
    enabled = enabled,
    modifier = modifier,
  )
}
