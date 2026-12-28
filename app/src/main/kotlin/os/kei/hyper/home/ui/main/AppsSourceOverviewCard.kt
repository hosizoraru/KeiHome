package os.kei.hyper.home.ui.main

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun AppsSourceOverviewCard(
  source: IconBrowserSource?,
  syncing: Boolean,
  shownCount: Int,
  totalCount: Int,
  stats: AppsOverviewStats,
  options: IconBrowserOptions,
  onUpdateOptions: (IconBrowserOptions) -> Unit,
  onRetrySync: () -> Unit,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
    if (source == null) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (syncing) {
          CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp)
        } else {
          Icon(rememberSymbolPainter(MiuixIcons.Symbol.Theme, defaultSize = 28.dp), null, Modifier.size(16.dp), tint = MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        Text(
          stringResource(if (syncing) R.string.browser_source_syncing else R.string.browser_source_unavailable),
          modifier = Modifier.weight(1f),
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (!syncing) {
          val retryPress = rememberOs4PressSource()
          Text(
            stringResource(R.string.refresh),
            modifier = Modifier
              .glassPress(retryPress)
              .clip(CircleShape)
              .background(MiuixTheme.colorScheme.primary.copy(alpha = if (darkTheme) 0.18f else 0.12f))
              .clickable(
                interactionSource = retryPress,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onRetrySync,
              )
              .padding(horizontal = 10.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.footnote2.copy(fontWeight = FontWeight.Medium),
            color = MiuixTheme.colorScheme.primary,
          )
        }
      }
    } else {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(rememberSymbolPainter(MiuixIcons.Symbol.Theme, defaultSize = 28.dp), null, Modifier.size(15.dp), tint = MiuixTheme.colorScheme.primary)
          Text(
            source.pack.displayName,
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (totalCount > 0) {
            Text(
              stringResource(R.string.browser_count_compact, shownCount, totalCount),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val greenAccent = colorResource(
            if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent,
          )
          val amberAccent = colorResource(
            if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_covered, stats.coveredCount),
            selected = options.coverage == 1,
            accent = MiuixTheme.colorScheme.primary,
            onClick = { onUpdateOptions(options.copy(coverage = if (options.coverage == 1) 0 else 1)) },
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_night, stats.nightCount),
            selected = options.support == 1,
            accent = greenAccent,
            onClick = { onUpdateOptions(options.copy(support = if (options.support == 1) 0 else 1)) },
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_monet, stats.monetCount),
            selected = options.support == 2,
            accent = MiuixTheme.colorScheme.primary,
            onClick = { onUpdateOptions(options.copy(support = if (options.support == 2) 0 else 2)) },
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_original, stats.originalCount),
            selected = options.coverage == 2,
            accent = amberAccent,
            onClick = { onUpdateOptions(options.copy(coverage = if (options.coverage == 2) 0 else 2)) },
          )
        }
      }
    }
  }
}

@Composable
private fun OverviewFilterChip(
  label: String,
  selected: Boolean,
  accent: Color,
  onClick: () -> Unit,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  val readableAccent = os4ReadableAccent(accent, darkTheme)
  val bg = when {
    selected -> readableAccent.copy(alpha = if (darkTheme) 0.26f else 0.12f)
    darkTheme -> MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    else -> readableAccent.copy(alpha = 0.07f)
  }
  val contentColor = when {
    selected -> readableAccent
    darkTheme -> MiuixTheme.colorScheme.onSurfaceSecondary
    else -> readableAccent.copy(alpha = 0.88f)
  }
  val borderMod = when {
    selected -> Modifier.border(1.dp, readableAccent.copy(alpha = if (darkTheme) 0.48f else 0.36f), CircleShape)
    !darkTheme -> Modifier.border(0.5.dp, readableAccent.copy(alpha = 0.16f), CircleShape)
    else -> Modifier
  }
  val pressSource = rememberOs4PressSource()
  Box(
    modifier = Modifier
      .glassPress(pressSource)
      .clip(CircleShape)
      .background(bg)
      .then(borderMod)
      .clickable(
        interactionSource = pressSource,
        indication = LocalIndication.current,
        role = Role.Button,
        onClick = onClick,
      )
      .semantics { this.selected = selected }
      .padding(horizontal = 9.dp, vertical = 4.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      label,
      style = MiuixTheme.textStyles.footnote2.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      ),
      color = contentColor,
      maxLines = 1,
      softWrap = false,
    )
  }
}
