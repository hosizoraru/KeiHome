package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassCard
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics

@Composable
internal fun DashboardSheetCard(
  title: String,
  icon: ImageVector,
  iconTint: Color,
  tag: String,
  subtitle: String? = null,
  headerEnd: (@Composable () -> Unit)? = null,
  sheetStartAction: (@Composable () -> Unit)? = null,
  sheetEndAction: (@Composable () -> Unit)? = null,
  onOpen: (() -> Unit)? = null,
  openLabel: String? = null,
  footnote: String? = null,
  overview: @Composable ColumnScope.() -> Unit = {},
  footer: @Composable ColumnScope.(Boolean) -> Unit,
  content: @Composable ColumnScope.() -> Unit,
) {
  var mounted by remember { mutableStateOf(false) }
  var showing by remember { mutableStateOf(false) }
  var openAfterExit by remember { mutableStateOf(false) }
  val openDestination by rememberUpdatedState(onOpen)
  val actionLabel = stringResource(R.string.status_sheet_open, title)
  Card(
    modifier = Modifier.fillMaxWidth()
      .testTag("$tag.card")
      .os4ContentSize()
      .semantics {
        role = Role.Button
        onClick(label = actionLabel, action = null)
      },
    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
    pressFeedbackType = PressFeedbackType.Sink,
    showIndication = true,
    onClick = {
      if (!mounted) {
        openAfterExit = false
        mounted = true
        showing = true
      }
    },
  ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Os4IconBadge(icon, iconTint, size = 30.dp, cornerRadius = 9.dp, iconSize = 16.dp)
        Text(
          title,
          modifier = Modifier.weight(1f),
          style = MiuixTheme.textStyles.body1,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (!subtitle.isNullOrBlank()) {
          MetadataPill(subtitle, MiuixTheme.colorScheme.onSurfaceSecondary, compact = true)
        }
        headerEnd?.invoke()
        DashboardArrow()
      }
      footer(false)
    }
  }
  if (mounted) Os4DetailsSheet(
    show = showing,
    title = title,
    modifier = Modifier.testTag("$tag.sheet"),
    startAction = sheetStartAction,
    endAction = sheetEndAction,
    onDismissRequest = { showing = false },
    onDismissFinished = {
      if (mounted) {
        mounted = false
        val open = openAfterExit
        openAfterExit = false
        if (open) openDestination?.invoke()
      }
    },
    footer = if (onOpen != null && openLabel != null) {
      {
        Os4DialogButton(
          text = openLabel,
          modifier = Modifier.fillMaxWidth().testTag("$tag.settings"),
          role = GlassDialogButtonRole.Primary,
          enabled = showing,
          onClick = {
            if (showing && !openAfterExit) {
              openAfterExit = true
              showing = false
            }
          },
        )
      }
    } else null,
  ) {
    GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
      Column(
        Modifier.fillMaxWidth().testTag("$tag.overview"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        overview()
        footer(true)
      }
    }
    GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
      Column(Modifier.fillMaxWidth()) {
        content()
      }
    }
    if (!footnote.isNullOrBlank()) {
      DashboardFootnote(footnote, Modifier.padding(horizontal = 4.dp))
    }
  }
}

@Composable
internal fun DashboardDetailDivider() {
  HorizontalDivider(color = MiuixTheme.colorScheme.dividerLine)
}

@Composable
internal fun DashboardDetail(
  title: String,
  value: String,
  stacked: Boolean = false,
  pillColor: Color? = null,
  modifier: Modifier = Modifier,
) {
  BoxWithConstraints(modifier.fillMaxWidth().padding(vertical = 6.dp)) {
    val vertical = stacked || maxWidth < 260.dp || LocalDensity.current.fontScale > 1.3f
    val valueContent: @Composable () -> Unit = {
      if (pillColor != null) MetadataPill(value, pillColor)
      else Text(
        value,
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        textAlign = if (vertical) TextAlign.Start else TextAlign.End,
      )
    }
    if (vertical) {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
        valueContent()
      }
    } else Row(
      Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(title, Modifier.weight(0.4f), style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
      Box(Modifier.weight(0.6f), contentAlignment = Alignment.CenterEnd) { valueContent() }
    }
  }
}

@Composable
internal fun DashboardPillRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
  FlowRow(
    modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) { content() }
}

@Composable
internal fun DashboardStatePill(label: String, value: String, tone: StatusTone?, tag: String) {
  val color = when (tone) {
    StatusTone.READY -> colorResource(if (LocalKeiHomeDarkTheme.current)
      R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
    StatusTone.WARNING -> colorResource(if (LocalKeiHomeDarkTheme.current)
      R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
    StatusTone.ERROR -> MiuixTheme.colorScheme.error
    null, StatusTone.CHECKING -> MiuixTheme.colorScheme.onSurfaceSecondary
  }
  MetadataPill(stringResource(R.string.dashboard_state_pill, label, value), color, Modifier.testTag(tag))
}

@Composable
internal fun DashboardFootnote(text: String, modifier: Modifier = Modifier) {
  Text(
    text,
    modifier = modifier,
    style = MiuixTheme.textStyles.footnote1,
    color = MiuixTheme.colorScheme.onSurfaceSecondary,
  )
}

@Composable
internal fun DashboardArrow() {
  Os4TrailingChevron()
}
