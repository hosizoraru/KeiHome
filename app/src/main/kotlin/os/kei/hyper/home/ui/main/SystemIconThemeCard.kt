package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.KeiHomePackVersion
import os.kei.hyper.home.iconpack.SystemIconFallbackManifest
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.SystemIconThemeReport
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.SunFill
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Report
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
private data class PackHeroMetric(
  val label: String,
  val value: String,
  val emphasizeValue: Boolean = true,
)

private enum class PackHeroPillStyle {
  SOURCE,
  ACCENT,
  WARNING,
  NEUTRAL,
}

internal fun resolveSystemIconThemeTone(
  runtime: RuntimeStatusUiState,
  theme: SystemIconThemeReport?,
): StatusTone {
  val available = theme != null && theme.source != SystemIconThemeReport.Source.UNAVAILABLE
  val complete = theme?.complete == true && available
  val checking = theme == null && runtime.checking && !runtime.readFailed && !runtime.timedOut
  return when {
    runtime.readFailed -> StatusTone.ERROR
    checking -> StatusTone.CHECKING
    complete -> StatusTone.READY
    else -> StatusTone.WARNING
  }
}

internal fun shouldShowPackHeroMetricTray(
  theme: SystemIconThemeReport?,
  colorOsFallbackCount: Int,
): Boolean {
  val hasThemeInventory = theme?.complete == true &&
    (theme.source == SystemIconThemeReport.Source.THEME || theme.resourceCount > 0)
  return hasThemeInventory || colorOsFallbackCount > 0
}

/**
 * Chooses a balanced column count so 2, 3, and 4 metrics never leave an orphan full-width bar.
 * Returns 1 for large font scales or ultra-narrow layouts (rendered as compact horizontal rows).
 */
internal fun resolvePackHeroMetricColumns(
  metricCount: Int,
  maxWidth: Dp,
  fontScale: Float,
): Int = when {
  metricCount <= 1 -> 1
  fontScale >= 1.35f || maxWidth < 250.dp -> 1
  metricCount == 4 && maxWidth < 460.dp -> 2
  else -> metricCount.coerceAtMost(4)
}

@Composable
internal fun SystemIconThemeCard(
  runtime: RuntimeStatusUiState,
  activePack: ActiveIconPackSummary = ActiveIconPackSummary(),
  statusBadge: String? = null,
  statusDetail: String? = null,
  staticAppearanceBadge: String? = null,
  colorOsFallbackCount: Int = 0,
  appliedFallback: SystemIconFallbackManifest? = null,
  selectedFallback: SystemIconFallback = SystemIconFallback.DEFAULT,
  onRefresh: () -> Unit,
) {
  val theme = runtime.report?.takeIf {
    it.isFresh(SystemClock.elapsedRealtime()) && !runtime.readFailed && !runtime.timedOut
  }?.iconTheme
  val available = theme != null && theme.source != SystemIconThemeReport.Source.UNAVAILABLE
  val complete = theme?.complete == true && available
  val tone = resolveSystemIconThemeTone(runtime, theme)
  val checking = tone == StatusTone.CHECKING

  val name = theme?.title ?: stringResource(
    when {
      checking -> R.string.dashboard_reading_status
      theme?.source == SystemIconThemeReport.Source.DEFAULT -> R.string.icon_pack_system_default
      theme?.source == SystemIconThemeReport.Source.THEME -> R.string.icon_pack_system_theme
      else -> R.string.status_unknown
    },
  )
  val sourceLabel = activePackSourceLabel(activePack.sourceSection, theme?.source)
  val sourceIcon = activePackSourceIcon(activePack.sourceSection, theme?.source)
  val resolvedVersion = activePack.version
    ?: theme?.version?.trim()?.takeUnless(KeiHomePackVersion::isPlaceholder)
  val appliedAt = activePack.appliedAtMillis ?: theme?.appliedAtMillis
  val versionLabel = resolvedVersion?.let { stringResource(R.string.icon_pack_version_label, it) }
  val appliedLabel = appliedAt?.let {
    stringResource(R.string.pack_applied_ago, dashboardRelativeTime(dashboardAgeMinutes(it)))
  }
  val metaLine = listOfNotNull(versionLabel, appliedLabel).joinToString(" · ").takeIf { it.isNotEmpty() }
  val footer = when {
    complete || checking -> null
    available -> stringResource(R.string.icon_pack_inventory_incomplete)
    else -> stringResource(R.string.icon_pack_waiting_system)
  }

  val fallbackMetric = if (appliedFallback != null) {
    val label = if (appliedFallback.style.isPerfect) {
      stringResource(R.string.icon_pack_metric_perfect_completion, requireNotNull(appliedFallback.style.perfectStyle))
    } else {
      stringResource(R.string.icon_pack_metric_fallback, systemFallbackName(appliedFallback.style))
    }
    PackHeroMetric(label = label, value = appliedFallback.names.size.toString(), emphasizeValue = true)
  } else {
    PackHeroMetric(
      label = stringResource(R.string.icon_pack_metric_selected_fallback),
      value = systemFallbackName(selectedFallback),
      emphasizeValue = false,
    )
  }

  val showMetricTray = shouldShowPackHeroMetricTray(theme, colorOsFallbackCount)
  val metrics = if (showMetricTray) {
    buildList {
      if (theme?.complete == true && (theme.source == SystemIconThemeReport.Source.THEME || theme.resourceCount > 0)) {
        add(PackHeroMetric(stringResource(R.string.icon_pack_metric_resources), theme.resourceCount.toString()))
        add(PackHeroMetric(stringResource(R.string.icon_pack_metric_night), theme.nightResourceCount.toString()))
      }
      if (colorOsFallbackCount > 0) {
        add(PackHeroMetric(stringResource(R.string.icon_pack_metric_coloros_fallback), colorOsFallbackCount.toString()))
      }
      add(fallbackMetric)
    }
  } else emptyList()

  val passiveFallbackPillLabel = if (!showMetricTray) {
    "${fallbackMetric.label} · ${fallbackMetric.value}"
  } else null
  val hasSecondaryPills = statusBadge != null || staticAppearanceBadge != null || passiveFallbackPillLabel != null
  val staticPaused = theme?.staticAppearanceMode == SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY

  val dark = LocalKeiHomeDarkTheme.current
  val isTintedHero = tone != StatusTone.CHECKING
  val warningAccent = colorResource(
    if (dark) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
  )

  StatusHeroSurface(
    tone = tone,
    modifier = Modifier.testTag("icon-packs.active-theme.card"),
    onClick = onRefresh,
    actionLabel = stringResource(R.string.status_refresh),
  ) { accentColor, contentColor ->
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            PackHeroStatusIcon(tone = tone, tint = accentColor)
            Text(
              text = stringResource(R.string.icon_pack_active),
              style = MiuixTheme.textStyles.footnote1,
              fontWeight = FontWeight.Medium,
              color = contentColor.copy(alpha = 0.78f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (sourceLabel != null) {
            PackHeroPill(
              label = sourceLabel,
              style = PackHeroPillStyle.SOURCE,
              accentColor = accentColor,
              contentColor = contentColor,
              warningAccent = warningAccent,
              dark = dark,
              onTintedSurface = isTintedHero,
              leadingIcon = sourceIcon,
              modifier = Modifier.widthIn(max = 160.dp).testTag("status.overview.version"),
            )
          }
        }
        Text(
          text = name,
          style = MiuixTheme.textStyles.title3.copy(fontWeight = FontWeight.SemiBold),
          color = contentColor,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (metaLine != null) {
          Text(
            text = metaLine,
            style = MiuixTheme.textStyles.footnote1,
            color = contentColor.copy(alpha = 0.72f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        if (footer != null) {
          Text(
            text = footer,
            modifier = Modifier.padding(top = 2.dp),
            style = MiuixTheme.textStyles.footnote1,
            color = contentColor.copy(alpha = 0.88f),
          )
        }
      }

      if (hasSecondaryPills) {
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (statusBadge != null) {
            PackHeroPill(
              label = statusBadge,
              style = PackHeroPillStyle.WARNING,
              accentColor = accentColor,
              contentColor = contentColor,
              warningAccent = warningAccent,
              dark = dark,
              onTintedSurface = isTintedHero,
              leadingIcon = MiuixIcons.Symbol.Info.toCachedImageVector(),
            )
          }
          if (staticAppearanceBadge != null) {
            PackHeroPill(
              label = staticAppearanceBadge,
              style = if (staticPaused) PackHeroPillStyle.WARNING else PackHeroPillStyle.ACCENT,
              accentColor = accentColor,
              contentColor = contentColor,
              warningAccent = warningAccent,
              dark = dark,
              onTintedSurface = isTintedHero,
              leadingIcon = if (staticPaused) {
                MiuixIcons.Symbol.Info.toCachedImageVector()
              } else {
                MiuixIcons.Symbol.SunFill.toCachedImageVector()
              },
            )
          }
          if (passiveFallbackPillLabel != null) {
            PackHeroPill(
              label = passiveFallbackPillLabel,
              style = PackHeroPillStyle.NEUTRAL,
              accentColor = accentColor,
              contentColor = contentColor,
              warningAccent = warningAccent,
              dark = dark,
              onTintedSurface = isTintedHero,
              leadingIcon = MiuixIcons.Symbol.Layers.toCachedImageVector(),
            )
          }
        }
      }

      if (statusDetail != null) {
        Text(
          text = statusDetail,
          style = MiuixTheme.textStyles.footnote2,
          color = contentColor.copy(alpha = 0.78f),
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }

      if (metrics.isNotEmpty()) {
        PackHeroMetricStrip(
          metrics = metrics,
          contentColor = contentColor,
          accentColor = accentColor,
          dark = dark,
        )
      }
    }
  }
}

@Composable
private fun PackHeroPill(
  label: String,
  style: PackHeroPillStyle,
  accentColor: Color,
  contentColor: Color,
  warningAccent: Color,
  dark: Boolean,
  onTintedSurface: Boolean,
  leadingIcon: ImageVector? = null,
  modifier: Modifier = Modifier,
) {
  val targetBg = when (style) {
    PackHeroPillStyle.SOURCE -> when {
      !onTintedSurface -> contentColor.copy(alpha = if (dark) 0.10f else 0.06f)
      dark -> accentColor.copy(alpha = 0.16f)
      else -> Color.White.copy(alpha = 0.84f)
    }
    PackHeroPillStyle.ACCENT -> when {
      !onTintedSurface -> contentColor.copy(alpha = if (dark) 0.09f else 0.06f)
      dark -> Color.White.copy(alpha = 0.10f)
      else -> Color.White.copy(alpha = 0.72f)
    }
    PackHeroPillStyle.WARNING -> when {
      dark -> warningAccent.copy(alpha = 0.20f)
      else -> Color(0xFFFFF6DE)
    }
    PackHeroPillStyle.NEUTRAL -> when {
      !onTintedSurface -> contentColor.copy(alpha = if (dark) 0.09f else 0.06f)
      dark -> Color.White.copy(alpha = 0.08f)
      else -> Color.White.copy(alpha = 0.66f)
    }
  }
  val targetBorder = when (style) {
    PackHeroPillStyle.SOURCE -> when {
      !onTintedSurface -> Color.Transparent
      dark -> accentColor.copy(alpha = 0.34f)
      else -> accentColor.copy(alpha = 0.28f)
    }
    PackHeroPillStyle.ACCENT -> when {
      !onTintedSurface -> Color.Transparent
      dark -> Color.White.copy(alpha = 0.14f)
      else -> Color.White.copy(alpha = 0.92f)
    }
    PackHeroPillStyle.WARNING -> warningAccent.copy(alpha = if (dark) 0.42f else 0.36f)
    PackHeroPillStyle.NEUTRAL -> when {
      !onTintedSurface -> Color.Transparent
      dark -> Color.White.copy(alpha = 0.11f)
      else -> Color.White.copy(alpha = 0.88f)
    }
  }
  val targetFg = when (style) {
    PackHeroPillStyle.SOURCE -> if (onTintedSurface) accentColor else contentColor
    PackHeroPillStyle.ACCENT -> contentColor.copy(alpha = if (dark) 0.92f else 0.96f)
    PackHeroPillStyle.WARNING -> warningAccent
    PackHeroPillStyle.NEUTRAL -> contentColor.copy(alpha = 0.84f)
  }
  val targetIconTint = when (style) {
    PackHeroPillStyle.ACCENT -> if (onTintedSurface) accentColor else targetFg
    else -> targetFg
  }

  val animatedBg by animateColorAsState(targetBg, Os4Motion.colorSpring(), label = "pack-hero-pill-bg")
  val animatedBorder by animateColorAsState(targetBorder, Os4Motion.colorSpring(), label = "pack-hero-pill-border")
  val animatedFg by animateColorAsState(targetFg, Os4Motion.colorSpring(), label = "pack-hero-pill-fg")
  val animatedIconTint by animateColorAsState(targetIconTint, Os4Motion.colorSpring(), label = "pack-hero-pill-icon")

  Row(
    modifier = modifier
      .clip(CircleShape)
      .background(animatedBg)
      .then(
        if (animatedBorder.alpha > 0.01f) Modifier.border(0.65.dp, animatedBorder, CircleShape)
        else Modifier,
      )
      .padding(horizontal = 8.dp, vertical = 3.5.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    if (leadingIcon != null) {
      Icon(
        imageVector = leadingIcon,
        contentDescription = null,
        modifier = Modifier.size(12.dp),
        tint = animatedIconTint,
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
  }
}

@Composable
private fun PackHeroStatusIcon(tone: StatusTone, tint: Color) {
  val pulseAlpha = if (tone == StatusTone.CHECKING) {
    val transition = rememberInfiniteTransition(label = "pack-hero-checking-pulse")
    transition.animateFloat(
      initialValue = 0.45f,
      targetValue = 0.95f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "pack-hero-checking-alpha",
    )
  } else null
  AnimatedContent(
    targetState = tone,
    modifier = Modifier.graphicsLayer { alpha = pulseAlpha?.value ?: 1f },
    transitionSpec = {
      (fadeIn(tween(200)) + scaleIn(initialScale = 0.86f, animationSpec = Os4Motion.stateSpring())) togetherWith
        (fadeOut(tween(140)) + scaleOut(targetScale = 0.86f, animationSpec = tween(140)))
    },
    label = "pack-hero-status-icon",
  ) { target ->
    when (target) {
      StatusTone.READY -> {
        Box(
          modifier = Modifier
            .size(18.dp)
            .border(1.5.dp, tint.copy(alpha = 0.90f), CircleShape)
            .testTag("status.overview.symbol"),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = MiuixIcons.Symbol.Ok.toCachedImageVector(),
            contentDescription = null,
            modifier = Modifier.size(10.dp),
            tint = tint,
          )
        }
      }
      StatusTone.ERROR -> {
        Icon(
          imageVector = MiuixIcons.Symbol.Report.toCachedImageVector(),
          contentDescription = null,
          modifier = Modifier.size(18.dp).testTag("status.overview.symbol"),
          tint = tint,
        )
      }
      StatusTone.WARNING, StatusTone.CHECKING -> {
        Icon(
          imageVector = MiuixIcons.Symbol.Info.toCachedImageVector(),
          contentDescription = null,
          modifier = Modifier.size(18.dp).testTag("status.overview.symbol"),
          tint = tint,
        )
      }
    }
  }
}

@Composable
private fun PackHeroMetricStrip(
  metrics: List<PackHeroMetric>,
  contentColor: Color,
  accentColor: Color,
  dark: Boolean,
) {
  val fontScale = LocalDensity.current.fontScale
  val trayFill = if (dark) Color.White.copy(alpha = 0.08f) else Color.White.copy(alpha = 0.72f)
  val trayBorder = if (dark) Color.White.copy(alpha = 0.11f) else Color.White.copy(alpha = 0.92f)
  val dividerColor = if (dark) Color.White.copy(alpha = 0.11f) else contentColor.copy(alpha = 0.11f)

  BoxWithConstraints(
    modifier = Modifier
      .fillMaxWidth()
      .squircleBackground(color = trayFill, cornerRadius = 14.dp)
      .squircleBorder(width = 0.6.dp, color = trayBorder, cornerRadius = 14.dp),
  ) {
    val columns = resolvePackHeroMetricColumns(metrics.size, maxWidth, fontScale)
    if (columns == 1) {
      Column(Modifier.fillMaxWidth()) {
        metrics.forEachIndexed { index, metric ->
          if (index > 0) {
            Box(
              Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(0.6.dp)
                .background(dividerColor),
            )
          }
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = metric.label,
              modifier = Modifier.weight(1f),
              style = MiuixTheme.textStyles.footnote2,
              color = contentColor.copy(alpha = 0.76f),
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            Text(
              text = metric.value,
              style = MiuixTheme.textStyles.footnote1.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
              ),
              color = if (metric.emphasizeValue) accentColor else contentColor,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    } else {
      val rows = metrics.chunked(columns)
      Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { rowIndex, rowItems ->
          if (rowIndex > 0) {
            Box(
              Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(0.6.dp)
                .background(dividerColor),
            )
          }
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            rowItems.forEachIndexed { colIndex, metric ->
              if (colIndex > 0) {
                Box(
                  Modifier
                    .fillMaxHeight()
                    .padding(vertical = 10.dp)
                    .width(0.6.dp)
                    .background(dividerColor),
                )
              }
              PackHeroMetricCell(
                metric = metric,
                contentColor = contentColor,
                accentColor = accentColor,
                modifier = Modifier.weight(1f),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun PackHeroMetricCell(
  metric: PackHeroMetric,
  contentColor: Color,
  accentColor: Color,
  modifier: Modifier = Modifier,
) {
  val valueStyle = if (metric.emphasizeValue) {
    MiuixTheme.textStyles.title4.copy(
      fontWeight = FontWeight.Bold,
      fontFeatureSettings = "tnum",
    )
  } else {
    MiuixTheme.textStyles.body2.copy(
      fontWeight = FontWeight.SemiBold,
      lineHeight = MiuixTheme.textStyles.title4.lineHeight,
    )
  }
  Column(
    modifier = modifier.padding(horizontal = 10.dp, vertical = 9.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = metric.value,
      style = valueStyle,
      color = if (metric.emphasizeValue) accentColor else contentColor,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = metric.label,
      style = MiuixTheme.textStyles.footnote2,
      color = contentColor.copy(alpha = 0.74f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
