package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.KeiHomePackVersion
import os.kei.hyper.home.iconpack.SystemIconFallbackManifest
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.SystemIconThemeReport
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Immutable
private data class PackHeroMetric(
  val label: String,
  val value: String,
  val emphasizeValue: Boolean = true,
)

@Composable
internal fun SystemIconThemeCard(
  runtime: RuntimeStatusUiState,
  activePack: ActiveIconPackSummary = ActiveIconPackSummary(),
  statusBadge: String? = null,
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
  val tone = if (complete) StatusTone.READY else StatusTone.WARNING

  val name = theme?.title ?: stringResource(
    when (theme?.source) {
      SystemIconThemeReport.Source.DEFAULT -> R.string.icon_pack_system_default
      SystemIconThemeReport.Source.THEME -> R.string.icon_pack_system_theme
      else -> R.string.status_unknown
    },
  )
  val sourceLabel = activePackSourceLabel(activePack.sourceSection, theme?.source)
  val resolvedVersion = activePack.version
    ?: theme?.version?.trim()?.takeUnless(KeiHomePackVersion::isPlaceholder)
  val appliedAt = activePack.appliedAtMillis ?: theme?.appliedAtMillis
  val versionLabel = resolvedVersion?.let { stringResource(R.string.icon_pack_version_label, it) }
  val appliedLabel = appliedAt?.let {
    stringResource(R.string.pack_applied_ago, dashboardRelativeTime(dashboardAgeMinutes(it)))
  }
  val metaLine = listOfNotNull(versionLabel, appliedLabel).joinToString(" · ").takeIf { it.isNotEmpty() }
  val footer = if (complete) null else stringResource(
    if (available) R.string.icon_pack_inventory_incomplete else R.string.icon_pack_waiting_system,
  )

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

  val metrics = buildList {
    if (theme?.complete == true) {
      add(PackHeroMetric(stringResource(R.string.icon_pack_metric_resources), theme.resourceCount.toString()))
      add(PackHeroMetric(stringResource(R.string.icon_pack_metric_night), theme.nightResourceCount.toString()))
    }
    if (colorOsFallbackCount > 0) {
      add(PackHeroMetric(stringResource(R.string.icon_pack_metric_coloros_fallback), colorOsFallbackCount.toString()))
    }
    add(fallbackMetric)
  }

  val dark = LocalKeiHomeDarkTheme.current
  val accentColor by animateColorAsState(
    targetValue = when (tone) {
      StatusTone.READY -> colorResource(if (dark) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent)
      else -> colorResource(if (dark) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "pack-hero-accent",
  )
  val warningAccent = colorResource(if (dark) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
  val backgroundColor by animateColorAsState(
    targetValue = when (tone) {
      StatusTone.READY -> colorResource(if (dark) R.color.status_hero_ready_container_dark else R.color.status_hero_ready_container)
      else -> colorResource(if (dark) R.color.status_hero_warning_container_dark else R.color.status_hero_warning_container)
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "pack-hero-bg",
  )
  val contentColor by animateColorAsState(
    targetValue = when (tone) {
      StatusTone.READY -> colorResource(if (dark) R.color.status_hero_ready_content_dark else R.color.status_hero_ready_content)
      else -> colorResource(if (dark) R.color.status_hero_warning_content_dark else R.color.status_hero_warning_content)
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "pack-hero-content",
  )
  val refreshLabel = stringResource(R.string.status_refresh)

  Card(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("icon-packs.active-theme.card")
      .os4ContentSize()
      .then(
        if (!dark) Modifier.border(0.75.dp, accentColor.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
        else Modifier,
      ),
    insideMargin = PaddingValues(0.dp),
    colors = CardDefaults.defaultColors(color = backgroundColor, contentColor = contentColor),
    onClick = onRefresh,
    showIndication = true,
    pressFeedbackType = PressFeedbackType.Tilt,
  ) {
    CompositionLocalProvider(LocalOnTintedSurface provides true) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .semantics { onClick(label = refreshLabel, action = null) }
          .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FlowRow(
              modifier = Modifier.weight(1f),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = stringResource(R.string.icon_pack_active),
                modifier = Modifier.align(Alignment.CenterVertically),
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium,
                color = contentColor.copy(alpha = 0.78f),
              )
              if (sourceLabel != null) {
                MetadataPill(
                  label = sourceLabel,
                  color = contentColor,
                  compact = true,
                  modifier = Modifier.align(Alignment.CenterVertically).testTag("status.overview.version"),
                )
              }
              if (staticAppearanceBadge != null) {
                MetadataPill(
                  label = staticAppearanceBadge,
                  color = contentColor,
                  compact = true,
                  modifier = Modifier.align(Alignment.CenterVertically),
                )
              }
              if (statusBadge != null) {
                MetadataPill(
                  label = statusBadge,
                  color = warningAccent,
                  compact = true,
                  modifier = Modifier.align(Alignment.CenterVertically),
                )
              }
            }
            PackHeroStatusIcon(tone = tone, tint = accentColor)
          }
          Text(
            text = name,
            style = MiuixTheme.textStyles.title2.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          if (metaLine != null) {
            Text(
              text = metaLine,
              style = MiuixTheme.textStyles.footnote1,
              color = contentColor.copy(alpha = 0.74f),
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
          if (footer != null) {
            Text(
              text = footer,
              modifier = Modifier.padding(top = 2.dp),
              style = MiuixTheme.textStyles.footnote1,
              color = contentColor,
            )
          }
        }

        if (metrics.isNotEmpty()) {
          PackHeroMetricGrid(
            metrics = metrics,
            contentColor = contentColor,
            accentColor = accentColor,
            dark = dark,
          )
        }
      }
    }
  }
}

@Composable
private fun PackHeroStatusIcon(tone: StatusTone, tint: Color) {
  AnimatedContent(
    targetState = tone,
    transitionSpec = {
      (fadeIn(tween(200)) + scaleIn(initialScale = 0.86f, animationSpec = Os4Motion.stateSpring())) togetherWith
        (fadeOut(tween(140)) + scaleOut(targetScale = 0.86f, animationSpec = tween(140)))
    },
    label = "pack-hero-status-icon",
  ) { target ->
    if (target == StatusTone.READY) {
      Box(
        modifier = Modifier
          .size(24.dp)
          .border(1.75.dp, tint.copy(alpha = 0.88f), CircleShape)
          .testTag("status.overview.symbol"),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = MiuixIcons.Symbol.Ok.toCachedImageVector(),
          contentDescription = null,
          modifier = Modifier.size(13.dp),
          tint = tint,
        )
      }
    } else {
      Icon(
        imageVector = MiuixIcons.Symbol.Info.toCachedImageVector(),
        contentDescription = null,
        modifier = Modifier.size(22.dp).testTag("status.overview.symbol"),
        tint = tint,
      )
    }
  }
}

@Composable
private fun PackHeroMetricGrid(
  metrics: List<PackHeroMetric>,
  contentColor: Color,
  accentColor: Color,
  dark: Boolean,
) {
  val fontScale = LocalDensity.current.fontScale
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val columns = when {
      maxWidth < 280.dp || fontScale >= 1.35f -> 1
      maxWidth >= 560.dp -> metrics.size.coerceAtMost(4)
      else -> 2
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      metrics.chunked(columns).forEach { rowItems ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          rowItems.forEach { metric ->
            PackHeroMetricTile(
              metric = metric,
              contentColor = contentColor,
              accentColor = accentColor,
              dark = dark,
              modifier = Modifier.weight(1f),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun PackHeroMetricTile(
  metric: PackHeroMetric,
  contentColor: Color,
  accentColor: Color,
  dark: Boolean,
  modifier: Modifier = Modifier,
) {
  val tileFill = if (dark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.68f)
  Row(
    modifier = modifier
      .squircleBackground(color = tileFill, cornerRadius = 11.dp)
      .then(
        if (dark) Modifier
        else Modifier.squircleBorder(width = 0.5.dp, color = Color.White.copy(alpha = 0.88f), cornerRadius = 11.dp),
      )
      .padding(horizontal = 11.dp, vertical = 7.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = metric.label,
      modifier = Modifier.weight(1f),
      style = MiuixTheme.textStyles.footnote2,
      color = contentColor.copy(alpha = 0.78f),
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = metric.value,
      style = MiuixTheme.textStyles.footnote1,
      fontWeight = FontWeight.SemiBold,
      color = if (metric.emphasizeValue) accentColor else contentColor,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
