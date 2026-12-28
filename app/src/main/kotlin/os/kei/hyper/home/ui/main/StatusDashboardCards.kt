package os.kei.hyper.home.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.MonetReadState
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics

@Composable
internal fun DashboardMonetCard(
  snapshot: MonetPaletteSnapshot?,
  readFailed: Boolean,
  loading: Boolean = false,
  onOpenMonet: () -> Unit,
) {
  val current = snapshot.takeUnless { readFailed }
  val initialLoading = loading && current == null && !readFailed
  val palette = current?.activePalette
  val swatches = remember(current) {
    val fromFamilies = palette?.families.orEmpty().mapNotNull { family ->
      family.colors.getOrNull(family.colors.size / 2)?.value
    }.distinct().take(5)
    if (fromFamilies.isNotEmpty()) fromFamilies
    else current?.wallpaper?.colors.orEmpty().distinct().take(5)
  }
  val paletteLabel = stringResource(when {
    initialLoading -> R.string.browser_loading
    readFailed -> R.string.monet_state_unavailable
    palette == null -> R.string.status_unknown
    palette.state == MonetReadState.UNAVAILABLE -> R.string.monet_state_unavailable
    palette.state == MonetReadState.NOT_PROVIDED || palette.generatedColorCount == 0 ->
      R.string.monet_state_not_provided
    else -> R.string.dashboard_palette_available
  })
  val iconsLabel = stringResource(when {
    initialLoading -> R.string.browser_loading
    current?.monochrome?.enabled == true -> R.string.dashboard_on
    current?.monochrome?.enabled == false -> R.string.dashboard_off
    else -> R.string.status_unknown
  })
  val badgeTint = swatches.firstOrNull()?.let { Color(it) } ?: Os4BadgePalette.Purple
  DashboardSheetCard(
    title = stringResource(R.string.settings_monet_title),
    subtitle = current?.style?.takeIf { it.isNotBlank() }?.let { dashboardMonetStyle(it) },
    icon = actionIcon(PageActionIcon.MONET),
    iconTint = badgeTint,
    headerEnd = if (swatches.isNotEmpty()) {
      { MonetSwatchDots(swatches) }
    } else null,
    tag = "status.monet",
    onOpen = onOpenMonet,
    openLabel = stringResource(R.string.status_sheet_monet_settings),
    overview = {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Os4IconBadge(actionIcon(PageActionIcon.MONET), badgeTint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            stringResource(R.string.settings_monet_title),
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.SemiBold,
          )
          Text(
            "KeiHome " + BuildConfig.VERSION_NAME.substringBefore('+'),
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
      if (swatches.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          swatches.forEach { argb ->
            Box(
              Modifier.weight(1f)
                .height(20.dp)
                .clip(CircleShape)
                .background(Color(argb))
                .border(
                  0.75.dp,
                  os4SubtleBorderColor(alphaLight = 0.16f, alphaDark = 0.16f),
                  CircleShape,
                ),
            )
          }
        }
      }
    },
    footer = { sheet ->
      val suffix = if (sheet) ".sheet" else ""
      DashboardPillRow {
        DashboardStatePill(
          stringResource(R.string.dashboard_pill_icons),
          iconsLabel,
          if (current?.monochrome?.enabled == true) StatusTone.READY else null,
          "status.monet.icons$suffix",
        )
        DashboardStatePill(
          stringResource(R.string.dashboard_pill_palette),
          paletteLabel,
          when {
            readFailed || palette?.state == MonetReadState.UNAVAILABLE -> StatusTone.ERROR
            palette == null || palette.state == MonetReadState.NOT_PROVIDED ||
              palette.generatedColorCount == 0 -> null
            else -> StatusTone.READY
          },
          "status.monet.palette$suffix",
        )
        if (current != null) DashboardPaletteAge(current.lastAppliedRevision)
      }
    },
    footnote = stringResource(R.string.dashboard_monet_report_note),
  ) {
    DashboardDetail(
      title = stringResource(R.string.monet_seed_source),
      modifier = Modifier.testTag("status.monet.source"),
      value = stringResource(when (current?.source) {
        "HOME_WALLPAPER", "home_wallpaper" -> R.string.monet_source_home
        "LOCK_WALLPAPER", "lock_wallpaper" -> R.string.monet_source_lock
        "BASIC_COLOR", "preset" -> R.string.monet_source_basic
        "SYSTEM_COLOR" -> R.string.pack_source_system
        else -> R.string.status_unknown
      }),
      pillColor = if (current?.source != null) MiuixTheme.colorScheme.primary
      else MiuixTheme.colorScheme.onSurfaceSecondary,
    )
    DashboardDetailDivider()
    DashboardDetail(
      title = stringResource(R.string.dashboard_style),
      modifier = Modifier.testTag("status.monet.style"),
      value = dashboardMonetStyle(current?.style),
    )
    DashboardDetailDivider()
    DashboardDetail(
      title = stringResource(R.string.monet_palette),
      modifier = Modifier.testTag("status.monet.colors"),
      value = if (palette?.state == MonetReadState.AVAILABLE && palette.generatedColorCount > 0) {
        stringResource(R.string.monet_palette_value, palette.families.size, palette.generatedColorCount)
      } else paletteLabel,
      pillColor = if (palette?.state == MonetReadState.AVAILABLE && palette.generatedColorCount > 0)
        MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary,
    )
  }
}

@Composable
private fun MonetSwatchDots(swatches: List<Int>) {
  Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
    swatches.take(4).forEach { argb ->
      Box(
        Modifier.size(14.dp)
          .clip(CircleShape)
          .background(Color(argb))
          .border(0.75.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.16f), CircleShape),
      )
    }
  }
}

@Composable
private fun dashboardMonetStyle(style: String?): String = when (style) {
  "TONAL_SPOT" -> stringResource(R.string.monet_style_tonal)
  "VIBRANT" -> stringResource(R.string.monet_style_vibrant)
  "NEUTRAL", "SPRITZ" -> stringResource(R.string.monet_style_neutral)
  "MONOCHROME", "MONOCHROMATIC" -> stringResource(R.string.monet_style_mono)
  "EXPRESSIVE" -> stringResource(R.string.monet_style_expressive)
  "RAINBOW" -> stringResource(R.string.monet_style_rainbow)
  "FRUIT_SALAD" -> stringResource(R.string.monet_style_fruit_salad)
  "COLOROS_INSPIRATION" -> stringResource(R.string.pack_style_inspiration)
  else -> style?.takeIf { it.isNotBlank() } ?: stringResource(R.string.status_unknown)
}

@Composable
private fun DashboardPaletteAge(timestamp: Long?) {
  val relative = dashboardRelativeTime(dashboardAgeMinutes(timestamp))
  MetadataPill(
    if (timestamp == null) stringResource(R.string.dashboard_no_palette_record)
    else stringResource(R.string.dashboard_last_palette, relative),
    MiuixTheme.colorScheme.onSurfaceSecondary,
  )
}

@Composable
internal fun DashboardActivePackCard(
  iconSource: os.kei.hyper.home.status.SystemIconThemeReport?,
  coveredApps: Int?,
  activePack: ActiveIconPackSummary,
  checking: Boolean = false,
  coverageLoading: Boolean = false,
  onOpenPacks: () -> Unit,
) {
  val sourceLabel = activePackSourceLabel(activePack.sourceSection, iconSource?.source)
  val sourceTint = activePackSourceTint(activePack.sourceSection, iconSource?.source)
  val sourceIcon = activePackSourceIcon(activePack.sourceSection, iconSource?.source)
  val resolvedVersion = activePack.version
    ?: iconSource?.version?.trim()?.takeUnless(os.kei.hyper.home.iconpack.KeiHomePackVersion::isPlaceholder)
  val appliedAtMillis = activePack.appliedAtMillis ?: iconSource?.appliedAtMillis
  val warningAccent = colorResource(if (LocalKeiHomeDarkTheme.current)
    R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
  val packTitle = iconSource?.title ?: stringResource(when {
    checking -> R.string.browser_loading
    iconSource?.source == os.kei.hyper.home.status.SystemIconThemeReport.Source.DEFAULT -> R.string.icon_pack_system_default
    iconSource?.source == os.kei.hyper.home.status.SystemIconThemeReport.Source.THEME -> R.string.icon_pack_system_theme
    else -> R.string.status_unknown
  })
  Card(
    modifier = Modifier.fillMaxWidth()
      .testTag("status.icon-pack.card")
      .os4ContentSize()
      .semantics { role = Role.Button },
    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
    pressFeedbackType = PressFeedbackType.Sink,
    showIndication = true,
    onClick = onOpenPacks,
  ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Os4IconBadge(sourceIcon, sourceTint, size = 30.dp, cornerRadius = 9.dp, iconSize = 16.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Text(
              stringResource(R.string.icon_pack_active), Modifier.align(Alignment.CenterVertically),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            if (sourceLabel != null) MetadataPill(sourceLabel, sourceTint,
              Modifier.align(Alignment.CenterVertically), compact = true)
            if (appliedAtMillis != null) {
              val relative = dashboardRelativeTime(dashboardAgeMinutes(appliedAtMillis))
              Text(stringResource(R.string.pack_applied_ago, relative), Modifier.align(Alignment.CenterVertically),
                style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
            }
          }
          Text(
            packTitle,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
        DashboardArrow()
      }
      DashboardPillRow {
        MetadataPill(
          when {
            iconSource?.previewKey != null && coveredApps != null ->
              stringResource(R.string.browser_dashboard_coverage, coveredApps)
            iconSource?.previewKey != null && coverageLoading ->
              stringResource(R.string.browser_loading)
            iconSource?.previewKey != null ->
              stringResource(R.string.browser_resources_ready)
            checking ->
              stringResource(R.string.dashboard_reading_status)
            else ->
              stringResource(R.string.status_needs_verification)
          },
          color = if (iconSource?.previewKey != null) MiuixTheme.colorScheme.primary
          else MiuixTheme.colorScheme.onSurfaceSecondary,
        )
        if (activePack.pendingApply) {
          MetadataPill(stringResource(R.string.pack_pending_apply), warningAccent)
        } else if (activePack.sourceUpdated) {
          MetadataPill(stringResource(R.string.pack_source_updated_short), warningAccent)
        } else if (activePack.updateNeeded) {
          MetadataPill(stringResource(R.string.pack_update_available_short), warningAccent)
        }
        if (resolvedVersion != null) {
          MetadataPill(
            stringResource(R.string.icon_pack_version_label, resolvedVersion),
            MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
      }
    }
  }
}

@Composable
internal fun AppCapabilitiesCard(
  installedApps: Int?,
  nightApps: Int?,
  monetApps: Int?,
  loading: Boolean = false,
  onOpenApps: () -> Unit,
) {
  val loadedAccent = colorResource(if (LocalKeiHomeDarkTheme.current)
    R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
  val openAppsLabel = stringResource(R.string.polish_apps_open)
  Card(
    modifier = Modifier.fillMaxWidth()
      .os4ContentSize()
      .semantics {
        role = Role.Button
        onClick(label = openAppsLabel, action = null)
      },
    insideMargin = PaddingValues(horizontal = 14.dp, vertical = 11.dp),
    pressFeedbackType = PressFeedbackType.Sink,
    showIndication = true,
    onClick = onOpenApps,
  ) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Os4IconBadge(actionIcon(PageActionIcon.APPS), Os4BadgePalette.Blue, size = 30.dp, cornerRadius = 9.dp, iconSize = 16.dp)
        val rawHeader = when {
          installedApps != null -> stringResource(R.string.dashboard_apps)
          loading -> "${stringResource(R.string.dashboard_apps)} · ${stringResource(R.string.browser_loading)}"
          else -> stringResource(R.string.dashboard_apps_unscanned)
        }
        val headerTitle = rawHeader.substringBefore(" · ").trim()
        val headerTag = rawHeader.substringAfter(" · ", "").trim().takeIf { it.isNotEmpty() }
        Text(
          headerTitle,
          modifier = Modifier.weight(1f),
          style = MiuixTheme.textStyles.body1,
          fontWeight = FontWeight.SemiBold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (headerTag != null) {
          MetadataPill(headerTag, MiuixTheme.colorScheme.onSurfaceSecondary, compact = true)
        }
        DashboardArrow()
      }
      Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CapabilityMetricTile(
          count = installedApps,
          label = stringResource(R.string.polish_apps_total),
          color = Os4BadgePalette.Blue,
          modifier = Modifier.weight(1f),
        )
        CapabilityMetricTile(
          count = nightApps,
          label = stringResource(R.string.polish_apps_night),
          color = loadedAccent,
          modifier = Modifier.weight(1f),
        )
        CapabilityMetricTile(
          count = monetApps,
          label = stringResource(R.string.polish_apps_monet),
          color = Os4BadgePalette.Purple,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun CapabilityMetricTile(
  count: Int?,
  label: String,
  color: Color,
  modifier: Modifier = Modifier,
) {
  val ready = count != null && count >= 0
  val value = count?.takeIf { it >= 0 }?.let { stringResource(R.string.polish_apps_count, it) }
    ?: stringResource(R.string.polish_value_pending)
  val darkTheme = LocalKeiHomeDarkTheme.current
  val accent = if (ready) os4ReadableAccent(color, darkTheme)
  else MiuixTheme.colorScheme.onSurfaceSecondary
  val shape = RoundedCornerShape(11.dp)
  Row(
    modifier
      .clip(shape)
      .background(accent.copy(alpha = if (darkTheme) 0.15f else 0.09f))
      .then(
        if (darkTheme) Modifier
        else Modifier.border(0.5.dp, accent.copy(alpha = if (ready) 0.20f else 0.12f), shape),
      )
      .padding(horizontal = 8.dp, vertical = 6.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      label,
      style = MiuixTheme.textStyles.footnote2,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      value,
      style = MiuixTheme.textStyles.footnote1,
      fontWeight = FontWeight.Bold,
      color = accent,
      maxLines = 1,
    )
  }
}
