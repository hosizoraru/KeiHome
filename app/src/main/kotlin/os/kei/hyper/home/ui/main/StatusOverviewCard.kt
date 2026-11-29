package os.kei.hyper.home.ui.main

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
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.Report
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType

@Composable
internal fun StatusOverviewCard(
  title: String,
  summary: String,
  details: List<StatusDetail>,
  tone: StatusTone,
  onRefresh: () -> Unit,
  footer: String? = null,
  onOpen: (() -> Unit)? = null,
  environmentDetails: List<String> = emptyList(),
  modifier: Modifier = Modifier,
  badges: List<String> = emptyList(),
  badgeContent: (@Composable (Color) -> Unit)? = null,
  actionLabel: String? = null,
  titleBadge: String? = null,
  summaryBadge: String? = null,
) {
  val refreshLabel = stringResource(R.string.status_refresh)
  val dark = LocalKeiHomeDarkTheme.current
  val colors = MiuixTheme.colorScheme
  // Status colors stay semantic even when the app's accent comes from wallpaper.
  // Use the app appearance, which may differ from the system's light/dark mode.
  val accentColor by animateColorAsState(
    targetValue = when (tone) {
      StatusTone.READY -> colorResource(
        if (dark) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent,
      )
      StatusTone.WARNING -> colorResource(
        if (dark) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
      )
      StatusTone.ERROR -> colors.error
      StatusTone.CHECKING -> colors.onSurfaceSecondary
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "status-hero-accent",
  )
  val backgroundColor by animateColorAsState(
    targetValue = when (tone) {
      StatusTone.READY -> colorResource(if (dark) R.color.status_hero_ready_container_dark else R.color.status_hero_ready_container)
      StatusTone.WARNING -> colorResource(if (dark) R.color.status_hero_warning_container_dark else R.color.status_hero_warning_container)
      StatusTone.ERROR -> colorResource(if (dark) R.color.status_hero_error_container_dark else R.color.status_hero_error_container)
      StatusTone.CHECKING -> colors.surfaceContainer
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "status-hero-bg",
  )
  val contentColor by animateColorAsState(
    targetValue = when (tone) {
      StatusTone.READY -> colorResource(if (dark) R.color.status_hero_ready_content_dark else R.color.status_hero_ready_content)
      StatusTone.WARNING -> colorResource(if (dark) R.color.status_hero_warning_content_dark else R.color.status_hero_warning_content)
      StatusTone.ERROR -> colorResource(if (dark) R.color.status_hero_error_content_dark else R.color.status_hero_error_content)
      StatusTone.CHECKING -> colors.onSurface
    },
    animationSpec = Os4Motion.colorSpring(),
    label = "status-hero-content",
  )
  val hasBadges = badges.isNotEmpty() || badgeContent != null
  val hasLowerContent = environmentDetails.isNotEmpty() || hasBadges || details.isNotEmpty()
  // The 72.dp ornament overhangs the end edge by 12.dp.
  val symbolClearance = 64.dp
  val summaryEndPadding = if (hasLowerContent) symbolClearance - 18.dp else 0.dp

  val isTintedHero = tone != StatusTone.CHECKING
  Card(
    modifier = modifier.fillMaxWidth().os4ContentSize()
      .then(
        if (!dark && isTintedHero) {
          Modifier.border(0.75.dp, accentColor.copy(alpha = 0.22f), RoundedCornerShape(18.dp))
        } else Modifier,
      ),
    insideMargin = PaddingValues(0.dp),
    colors = CardDefaults.defaultColors(color = backgroundColor, contentColor = contentColor),
    onClick = onOpen ?: onRefresh,
    showIndication = true,
    pressFeedbackType = PressFeedbackType.Tilt,
  ) {
    CompositionLocalProvider(LocalOnTintedSurface provides isTintedHero) {
      // MIUIX owns the clickable inner column; its semantics merge this content label.
      Box(Modifier.fillMaxWidth().clipToBounds().semantics {
        this.onClick(label = actionLabel ?: refreshLabel, action = null)
      }) {
        StatusOverviewCornerSymbol(tone, accentColor)
        Column {
          Box(Modifier.fillMaxWidth().clipToBounds()) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(
                  start = 18.dp,
                  end = if (hasLowerContent) 18.dp else symbolClearance,
                  top = 16.dp,
                  bottom = if (hasLowerContent) 10.dp else 16.dp,
                ),
            ) {
              Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = title,
                    modifier = Modifier.align(Alignment.CenterVertically),
                    style = MiuixTheme.textStyles.title2.copy(fontWeight = FontWeight.SemiBold),
                    color = contentColor,
                  )
                  if (titleBadge != null) MetadataPill(
                    titleBadge, contentColor,
                    Modifier.align(Alignment.CenterVertically).testTag("status.overview.version"),
                  )
                }
                FlowRow(
                  modifier = Modifier.padding(end = summaryEndPadding),
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                  verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                  Text(
                    text = summary,
                    modifier = Modifier.align(Alignment.CenterVertically),
                    style = MiuixTheme.textStyles.body2,
                    color = contentColor.copy(alpha = 0.84f),
                  )
                  if (summaryBadge != null) MetadataPill(
                    summaryBadge, contentColor, Modifier.align(Alignment.CenterVertically),
                  )
                }
              }
              if (footer != null) {
                Text(
                  text = footer,
                  modifier = Modifier.padding(top = 6.dp, end = summaryEndPadding),
                  style = MiuixTheme.textStyles.footnote1,
                  color = contentColor,
                )
              }
            }
          }
          if (environmentDetails.isNotEmpty()) {
            FlowRow(
              modifier = Modifier.fillMaxWidth().padding(
                start = 18.dp,
                end = symbolClearance,
                bottom = 16.dp,
              ),
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              environmentDetails.forEach {
                MetadataPill(it, contentColor, compact = true)
              }
            }
          }
          if (hasBadges) {
            DashboardPillRow(
              Modifier.padding(
                start = 18.dp,
                end = symbolClearance,
                bottom = 16.dp,
              ),
            ) {
              if (badgeContent != null) badgeContent(accentColor)
              else badges.forEach { MetadataPill(it, accentColor) }
            }
          }
          if (details.isNotEmpty()) {
            BoxWithConstraints(
              modifier = Modifier.padding(start = 18.dp, end = symbolClearance, bottom = 16.dp),
            ) {
              val stacked = maxWidth < 280.dp
              Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                details.forEach { detail ->
                  if (stacked) {
                    Column(Modifier.fillMaxWidth()) {
                      Text(
                        detail.label,
                        modifier = Modifier.fillMaxWidth(),
                        style = MiuixTheme.textStyles.body2,
                        color = contentColor.copy(alpha = 0.7f),
                      )
                      Text(
                        detail.value,
                        modifier = Modifier.fillMaxWidth(),
                        style = MiuixTheme.textStyles.body2,
                        color = contentColor,
                      )
                    }
                  } else Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                      text = detail.label,
                      modifier = Modifier.weight(1f),
                      style = MiuixTheme.textStyles.body2,
                      color = contentColor.copy(alpha = 0.7f),
                    )
                    Text(
                      text = detail.value,
                      modifier = Modifier.weight(1.2f),
                      style = MiuixTheme.textStyles.body2,
                      color = contentColor,
                    )
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
internal fun BoxScope.StatusOverviewCornerSymbol(tone: StatusTone, color: Color) {
  val pulseAlpha = if (tone == StatusTone.CHECKING) {
    val transition = rememberInfiniteTransition(label = "status-checking-pulse")
    transition.animateFloat(
      initialValue = 0.45f,
      targetValue = 0.92f,
      animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
      label = "status-checking-alpha",
    )
  } else null
  val darkTheme = LocalKeiHomeDarkTheme.current
  val symbolTint = if (darkTheme) color else color.copy(alpha = 0.78f)
  // Only the card clips this square ornament; it never participates in content measurement.
  Box(Modifier.matchParentSize()) {
    AnimatedContent(
      targetState = tone,
      modifier = Modifier.align(Alignment.BottomEnd).offset(x = 12.dp, y = 18.dp)
        .graphicsLayer { alpha = pulseAlpha?.value ?: 1f },
      transitionSpec = {
        (fadeIn(tween(220)) + scaleIn(initialScale = 0.86f, animationSpec = Os4Motion.stateSpring())) togetherWith
          (fadeOut(tween(150)) + scaleOut(targetScale = 0.86f, animationSpec = tween(150)))
      },
      label = "status-overview-symbol",
    ) { target ->
      val icon = when (target) {
        StatusTone.READY -> MiuixIcons.Symbol.Ok.toCachedImageVector()
        StatusTone.WARNING, StatusTone.CHECKING -> MiuixIcons.Symbol.Info.toCachedImageVector()
        StatusTone.ERROR -> MiuixIcons.Symbol.Report.toCachedImageVector()
      }
      Icon(
        imageVector = icon,
        modifier = Modifier.requiredSize(72.dp).testTag("status.overview.symbol")
          .then(
            if (target == StatusTone.READY) Modifier.padding(8.dp)
              .border(3.dp, symbolTint, CircleShape).padding(10.dp)
            else Modifier,
          ),
        tint = symbolTint,
        contentDescription = null,
      )
    }
  }
}
