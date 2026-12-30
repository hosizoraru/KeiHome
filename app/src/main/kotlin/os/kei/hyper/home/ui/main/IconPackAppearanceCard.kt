package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.R
import os.kei.hyper.home.data.DarkIconDimmingScope
import os.kei.hyper.home.data.DarkIconDimmingStyle
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4ExplanationLink
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun IconPackAppearancePreference(
  appearance: IconPackAppearance,
  onChange: (IconPackAppearance) -> Unit,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  staticAppearance: Boolean = false,
  onStaticAppearanceChange: ((Boolean) -> Unit)? = null,
  darkIconDimming: Boolean = false,
  darkIconDimmingScope: DarkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
  darkIconDimmingStyle: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
  onDarkIconDimmingChange: ((Boolean) -> Unit)? = null,
  onDarkIconDimmingScopeChange: ((DarkIconDimmingScope) -> Unit)? = null,
  onDarkIconDimmingStyleChange: ((DarkIconDimmingStyle) -> Unit)? = null,
  colorOsNativeLabels: Boolean = false,
  forceShowStatic: Boolean = false,
) {
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      IconPackAppearanceControl(
        appearance = appearance,
        onChange = onChange,
        enabled = enabled,
        compact = compact,
        compactNote = compact,
        colorOsNativeLabels = colorOsNativeLabels,
      )
      if (onDarkIconDimmingChange != null && onDarkIconDimmingScopeChange != null) {
        Os4InsetDivider(start = 16.dp)
        DarkIconDimmingControls(
          checked = darkIconDimming,
          scope = darkIconDimmingScope,
          style = darkIconDimmingStyle,
          enabled = enabled,
          onCheckedChange = onDarkIconDimmingChange,
          onScopeChange = onDarkIconDimmingScopeChange,
          onStyleChange = onDarkIconDimmingStyleChange,
        )
      }
      val normalized = appearance.normalized()
      val showStatic = (forceShowStatic || normalized == IconPackAppearance.SYSTEM ||
        (normalized != IconPackAppearance.DARK && darkIconDimming && onDarkIconDimmingChange != null)) &&
        onStaticAppearanceChange != null
      Os4AnimatedVisibility(showStatic) {
        onStaticAppearanceChange?.let { onChangeStatic ->
          Column {
            Os4InsetDivider(start = 16.dp)
            StaticAppearanceSwitchPreference(
              checked = staticAppearance,
              enabled = enabled,
              onCheckedChange = onChangeStatic,
            )
          }
        }
      }
      if (!compact) Text(
        stringResource(R.string.icon_pack_appearance_update_note),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
}

@Composable
internal fun DarkIconDimmingCard(
  checked: Boolean,
  scope: DarkIconDimmingScope,
  enabled: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  onScopeChange: (DarkIconDimmingScope) -> Unit,
  modifier: Modifier = Modifier,
  style: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
  onStyleChange: ((DarkIconDimmingStyle) -> Unit)? = null,
  staticAppearance: Boolean = false,
  onStaticAppearanceChange: ((Boolean) -> Unit)? = null,
  showStaticAppearance: Boolean = false,
) {
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      DarkIconDimmingControls(
        checked = checked,
        scope = scope,
        style = style,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        onScopeChange = onScopeChange,
        onStyleChange = onStyleChange,
      )
      Os4AnimatedVisibility((showStaticAppearance || checked) && onStaticAppearanceChange != null) {
        onStaticAppearanceChange?.let { onChangeStatic ->
          Column {
            Os4InsetDivider(start = 16.dp)
            StaticAppearanceSwitchPreference(
              checked = staticAppearance,
              enabled = enabled,
              onCheckedChange = onChangeStatic,
            )
          }
        }
      }
    }
  }
}

@Composable
internal fun StaticAppearanceSwitchPreference(
  checked: Boolean,
  enabled: Boolean,
  onCheckedChange: (Boolean) -> Unit,
) {
  Os4ExplainedSwitchPreference(
    title = stringResource(R.string.icon_pack_static_appearance),
    summary = stringResource(R.string.icon_pack_static_appearance_summary),
    explanation = stringResource(R.string.icon_pack_static_appearance_help),
    checked = checked,
    enabled = enabled,
    tag = "icon-packs.static-appearance",
    onCheckedChange = onCheckedChange,
  )
}

@Composable
internal fun DarkIconDimmingControls(
  checked: Boolean,
  scope: DarkIconDimmingScope,
  enabled: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  onScopeChange: (DarkIconDimmingScope) -> Unit,
  style: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
  onStyleChange: ((DarkIconDimmingStyle) -> Unit)? = null,
) {
  val dimmingLabel = stringResource(R.string.icon_pack_dark_dimming_style_dimming)
  val adaptiveLabel = stringResource(R.string.icon_pack_dark_dimming_style_adaptive)
  val styleItems = remember(dimmingLabel, adaptiveLabel) {
    listOf(dimmingLabel, adaptiveLabel).map { DropdownItem(text = it) }
  }
  val unadaptedLabel = stringResource(R.string.icon_pack_dark_dimming_scope_unadapted)
  val allLabel = stringResource(R.string.icon_pack_dark_dimming_scope_all)
  val scopeItems = remember(unadaptedLabel, allLabel) {
    listOf(unadaptedLabel, allLabel).map { DropdownItem(text = it) }
  }
  val quickNav = LocalKeiHomeQuickNav.current
  val desktopLinkTitle = stringResource(R.string.icon_pack_dark_dimming_link_desktop_title)
  val desktopLinkSummary = stringResource(R.string.icon_pack_dark_dimming_link_desktop_summary)
  val links = remember(quickNav, desktopLinkTitle, desktopLinkSummary) {
    listOf(
      Os4ExplanationLink(
        title = desktopLinkTitle,
        summary = desktopLinkSummary,
        tag = "icon-packs.dark-dimming.link-desktop",
        onClick = quickNav.openDarkModeIcons,
      ),
    )
  }
  Os4ExplainedSwitchPreference(
    title = stringResource(R.string.icon_pack_dark_dimming_title),
    summary = stringResource(R.string.icon_pack_dark_dimming_summary),
    explanation = stringResource(R.string.icon_pack_dark_dimming_help),
    checked = checked,
    enabled = enabled,
    tag = "icon-packs.dark-dimming",
    onCheckedChange = onCheckedChange,
    links = links,
  )
  Os4AnimatedVisibility(checked && onStyleChange != null, label = "icon-pack-dark-dimming-style") {
    onStyleChange?.let { updateStyle ->
      Column {
        Os4InsetDivider(start = 16.dp)
        OverlaySpinnerPreference(
          title = stringResource(R.string.icon_pack_dark_dimming_style_title),
          summary = stringResource(
            when (style) {
              DarkIconDimmingStyle.DIMMING -> R.string.icon_pack_dark_dimming_style_dimming_summary
              DarkIconDimmingStyle.ADAPTIVE -> R.string.icon_pack_dark_dimming_style_adaptive_summary
            },
          ),
          items = styleItems,
          selectedIndex = style.ordinal,
          onSelectedIndexChange = { updateStyle(DarkIconDimmingStyle.entries[it]) },
          enabled = enabled,
          modifier = Modifier.testTag("icon-packs.dark-dimming-style"),
        )
      }
    }
  }
  Os4AnimatedVisibility(
    checked && style == DarkIconDimmingStyle.DIMMING,
    label = "icon-pack-dark-dimming-scope",
  ) {
    Column {
      Os4InsetDivider(start = 16.dp)
      OverlaySpinnerPreference(
        title = stringResource(R.string.icon_pack_dark_dimming_scope_title),
        summary = stringResource(
          when (scope) {
            DarkIconDimmingScope.UNADAPTED_ONLY -> R.string.icon_pack_dark_dimming_scope_unadapted_summary
            DarkIconDimmingScope.ALL -> R.string.icon_pack_dark_dimming_scope_all_summary
          },
        ),
        items = scopeItems,
        selectedIndex = scope.ordinal,
        onSelectedIndexChange = { onScopeChange(DarkIconDimmingScope.entries[it]) },
        enabled = enabled,
        modifier = Modifier.testTag("icon-packs.dark-dimming-scope"),
      )
    }
  }
}

@Composable
internal fun IconPackAppearanceControl(
  appearance: IconPackAppearance,
  onChange: (IconPackAppearance) -> Unit,
  enabled: Boolean,
  compact: Boolean = false,
  compactNote: Boolean = false,
  colorOsNativeLabels: Boolean = false,
) {
  val system = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_system else R.string.icon_pack_appearance_system)
  val light = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_light else R.string.icon_pack_appearance_light)
  val dark = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_dark else R.string.icon_pack_appearance_dark)
  val items = remember(system, light, dark) {
    listOf(system, light, dark).map { DropdownItem(text = it) }
  }
  val selectable = IconPackAppearance.selectableEntries
  val selectedIndex = selectable.indexOf(appearance.normalized()).coerceAtLeast(0)
  OverlaySpinnerPreference(
    title = stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_title else R.string.icon_pack_appearance_title),
    summary = when {
      colorOsNativeLabels && !compact -> stringResource(R.string.icon_pack_coloros_brightness_summary)
      compactNote -> stringResource(if (colorOsNativeLabels) R.string.icon_pack_coloros_brightness_summary else R.string.icon_pack_appearance_short_note)
      compact -> null
      else -> stringResource(R.string.icon_pack_appearance_summary)
    },
    items = items,
    selectedIndex = selectedIndex,
    onSelectedIndexChange = { onChange(selectable[it]) },
    enabled = enabled,
    modifier = Modifier.testTag("icon-packs.appearance"),
  )
}
