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
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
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
) {
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      IconPackAppearanceControl(appearance, onChange, enabled, compact, compactNote = compact)
      Os4AnimatedVisibility(appearance == IconPackAppearance.SYSTEM && onStaticAppearanceChange != null) {
        onStaticAppearanceChange?.let { onChangeStatic ->
          Os4ExplainedSwitchPreference(
            title = stringResource(R.string.icon_pack_static_appearance),
            summary = stringResource(R.string.icon_pack_static_appearance_summary),
            explanation = stringResource(R.string.icon_pack_static_appearance_help),
            checked = staticAppearance,
            enabled = enabled,
            tag = "icon-packs.static-appearance",
            onCheckedChange = onChangeStatic,
          )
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
internal fun IconPackAppearanceControl(
  appearance: IconPackAppearance,
  onChange: (IconPackAppearance) -> Unit,
  enabled: Boolean,
  compact: Boolean = false,
  compactNote: Boolean = false,
) {
  val system = stringResource(R.string.icon_pack_appearance_system)
  val light = stringResource(R.string.icon_pack_appearance_light)
  val dark = stringResource(R.string.icon_pack_appearance_dark)
  val dim = stringResource(R.string.icon_pack_appearance_dim)
  val items = remember(system, light, dark, dim) {
    listOf(system, light, dark, dim).map { DropdownItem(text = it) }
  }
  OverlaySpinnerPreference(
    title = stringResource(R.string.icon_pack_appearance_title),
    summary = when {
      compactNote -> stringResource(R.string.icon_pack_appearance_short_note)
      compact -> null
      else -> stringResource(R.string.icon_pack_appearance_summary)
    },
    items = items,
    selectedIndex = appearance.ordinal,
    onSelectedIndexChange = { onChange(IconPackAppearance.entries[it]) },
    enabled = enabled,
    modifier = Modifier.testTag("icon-packs.appearance"),
  )
}
