package os.kei.hyper.home.ui.components

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassPopupDefaults
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Compatibility for [DropdownItem] preference selectors backed directly by upstream MIUIX entries. */
@Composable
internal fun OverlaySpinnerPreference(
  items: List<DropdownItem>,
  selectedIndex: Int,
  title: String,
  modifier: Modifier = Modifier,
  summary: String? = null,
  enabled: Boolean = true,
  insideMargin: PaddingValues = BasicComponentDefaults.InsideMargin,
  onSelectedIndexChange: ((Int) -> Unit)? = null,
) {
  val actualEnabled = enabled && items.any { it.enabled }
  val latestOnSelectedIndexChange by rememberUpdatedState(onSelectedIndexChange)
  val entry = remember(items, selectedIndex, actualEnabled) {
    DropdownEntry(
      items = items.mapIndexed { index, item ->
        DropdownItem(
          text = item.text,
          icon = item.icon,
          summary = item.summary,
          enabled = item.enabled,
          selected = index == selectedIndex,
          onClick = {
            if (actualEnabled && item.enabled) {
              latestOnSelectedIndexChange?.invoke(index)
              item.onClick?.invoke()
            }
          },
        )
      },
    )
  }
  // Never sample the outer dimmed page behind an already-open glass sheet.
  val onGlassSurface = LocalOs4GlassSurface.current
  val effectiveBackdrop = LocalKeiHomeBackdrop.current.takeUnless { onGlassSurface }
  val style = GlassDefaults.style(LocalKeiHomeDarkTheme.current)
  val visuals = if (effectiveBackdrop == null) {
    GlassPopupDefaults.visuals(
      style = style,
      containerColor = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 1f),
    )
  } else {
    GlassPopupDefaults.visuals(style = style)
  }
  GlassDropdownPreference(
    entry = entry,
    title = title,
    backdrop = effectiveBackdrop,
    modifier = modifier.semantics(mergeDescendants = true) {
      role = Role.DropdownList
      if (!actualEnabled) disabled()
    },
    enabled = actualEnabled,
    summary = summary,
    insideMargin = insideMargin,
    visuals = visuals,
  )
}
