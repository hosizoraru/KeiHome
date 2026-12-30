package os.kei.hyper.home.ui.main

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.launch
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.HomeFill
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.icon.symbol.SunFill
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.squircle.squircleClip
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class ReleaseNoteHighlightAction {
  LAUNCHER_SWITCH,
  DARK_ICONS_MONET,
  PAD_DOCK,
  LTPO_MAML_GUARD,
}

private data class ReleaseHighlightSlide(
  val id: String,
  @param:StringRes val tagRes: Int,
  @param:StringRes val titleRes: Int,
  @param:StringRes val subtitleRes: Int,
  val action: ReleaseNoteHighlightAction,
)

private fun release1250Highlights(isTablet: Boolean): List<ReleaseHighlightSlide> = listOf(
  ReleaseHighlightSlide(
    id = "launcher-switch",
    tagRes = R.string.release_notes_hl_1_25_0_switch_tag,
    titleRes = R.string.release_notes_hl_1_25_0_switch_title,
    subtitleRes = R.string.release_notes_hl_1_25_0_switch_subtitle,
    action = ReleaseNoteHighlightAction.LAUNCHER_SWITCH,
  ),
  ReleaseHighlightSlide(
    id = "dark-monet",
    tagRes = R.string.release_notes_hl_1_25_0_dark_tag,
    titleRes = R.string.release_notes_hl_1_25_0_dark_title,
    subtitleRes = R.string.release_notes_hl_1_25_0_dark_subtitle,
    action = ReleaseNoteHighlightAction.DARK_ICONS_MONET,
  ),
  ReleaseHighlightSlide(
    id = "pad-dock",
    tagRes = if (isTablet) R.string.release_notes_hl_1_25_0_dock_tablet_tag
    else R.string.release_notes_hl_1_25_0_dock_phone_tag,
    titleRes = if (isTablet) R.string.release_notes_hl_1_25_0_dock_tablet_title
    else R.string.release_notes_hl_1_25_0_dock_phone_title,
    subtitleRes = if (isTablet) R.string.release_notes_hl_1_25_0_dock_tablet_subtitle
    else R.string.release_notes_hl_1_25_0_dock_phone_subtitle,
    action = ReleaseNoteHighlightAction.PAD_DOCK,
  ),
  ReleaseHighlightSlide(
    id = "ltpo-guard",
    tagRes = R.string.release_notes_hl_1_25_0_ltpo_tag,
    titleRes = R.string.release_notes_hl_1_25_0_ltpo_title,
    subtitleRes = R.string.release_notes_hl_1_25_0_ltpo_subtitle,
    action = ReleaseNoteHighlightAction.LTPO_MAML_GUARD,
  ),
)

internal fun hasReleaseNotesShowcase(version: String): Boolean = version == "1.25.0"

/**
 * Decoupled visual highlight carousel for `1.25.0`:
 * - [HorizontalPager] owns only the fixed-height pure Compose/Canvas visual stage (zero height
 *   jumping during horizontal drag, zero infinite animation overhead, zero clipping at 1.6x font
 *   scale).
 * - Absorbs unconsumed boundary horizontal drags on [PointerEventPass.Main] so swiping past slide
 *   0 or the last slide does not trigger `NavDisplay`'s full-screen `swipeDismiss` back gesture.
 * - Caption, tappable indicator dots, and optional deep-link CTA render below the stage with
 *   smooth `os4ContentSize()`.
 */
@Composable
internal fun ReleaseNotesMediaShowcase(
  version: String,
  onOpenHighlight: ((ReleaseNoteHighlightAction) -> Unit)?,
  modifier: Modifier = Modifier,
) {
  if (!hasReleaseNotesShowcase(version)) return
  val isTablet = remember { isTabletLauncherDevice() }
  val slides = remember(isTablet) { release1250Highlights(isTablet) }
  val pagerState = rememberPagerState(pageCount = { slides.size })
  val scope = rememberCoroutineScope()
  val dark = LocalKeiHomeDarkTheme.current
  val colors = MiuixTheme.colorScheme
  val styles = MiuixTheme.textStyles
  val accent = os4ReadableAccent(colors.primary, dark)
  val cardFill = os4InsetSurfaceColor()
  val cardBorder = os4SubtleBorderColor(alphaLight = 0.08f, alphaDark = 0.11f)
  val activeSlide = slides[pagerState.currentPage.coerceIn(slides.indices)]

  Column(
    modifier = modifier
      .fillMaxWidth()
      .testTag("release-notes.showcase.$version")
      .squircleBackground(cardFill, 18.dp)
      .squircleBorder(0.75.dp, cardBorder, 18.dp)
      .padding(vertical = 12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text(
        text = stringResource(R.string.release_notes_ui_highlights),
        modifier = Modifier.semantics { heading() },
        style = styles.footnote1,
        fontWeight = FontWeight.SemiBold,
        color = colors.onSurfaceSecondary,
      )
      Text(
        text = "${pagerState.currentPage + 1} / ${slides.size}",
        style = styles.footnote2.copy(fontFeatureSettings = "tnum"),
        fontWeight = FontWeight.Medium,
        color = colors.onSurfaceSecondary,
        modifier = Modifier.testTag("release-notes.showcase.counter"),
      )
    }

    // Consume boundary horizontal drags after the child HorizontalPager finishes PointerEventPass.Main
    // so NavDisplay's Final-pass swipeDismiss never hijacks an edge swipe inside the carousel.
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .pointerInput(Unit) {
          val touchSlop = viewConfiguration.touchSlop
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
            var totalDx = 0f
            var totalDy = 0f
            var horizontalLocked = false
            var verticalLocked = false
            var lastPos = down.position
            while (true) {
              val event = awaitPointerEvent(PointerEventPass.Main)
              val change = event.changes.firstOrNull { it.id == down.id } ?: break
              if (!change.pressed) break
              val delta = change.position - lastPos
              lastPos = change.position
              totalDx += delta.x
              totalDy += delta.y
              if (!horizontalLocked && !verticalLocked) {
                if (abs(totalDx) > touchSlop && abs(totalDx) > abs(totalDy) * 1.15f) {
                  horizontalLocked = true
                } else if (abs(totalDy) > touchSlop && abs(totalDy) >= abs(totalDx)) {
                  verticalLocked = true
                }
              }
              if (horizontalLocked && !change.isConsumed) {
                change.consume()
              }
            }
          }
        },
    ) {
      HorizontalPager(
        state = pagerState,
        contentPadding = PaddingValues(start = 14.dp, end = 26.dp),
        pageSpacing = 10.dp,
        beyondViewportPageCount = 0,
        modifier = Modifier
          .fillMaxWidth()
          .height(138.dp)
          .testTag("release-notes.showcase.pager"),
      ) { index ->
        when (slides[index].action) {
          ReleaseNoteHighlightAction.LAUNCHER_SWITCH -> LauncherSwitchVisualStage(dark)
          ReleaseNoteHighlightAction.DARK_ICONS_MONET -> DarkIconsMonetVisualStage(dark)
          ReleaseNoteHighlightAction.PAD_DOCK -> PadDockVisualStage(dark, isTablet)
          ReleaseNoteHighlightAction.LTPO_MAML_GUARD -> LtpoMamlGuardVisualStage(dark)
        }
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp),
      horizontalArrangement = Arrangement.Center,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      slides.forEachIndexed { index, slide ->
        val active = index == pagerState.currentPage
        val slideTitle = stringResource(slide.titleRes)
        val dotLabel = stringResource(R.string.release_notes_ui_slide_select, index + 1, slides.size, slideTitle)
        Box(
          modifier = Modifier
            .defaultMinSize(minWidth = 28.dp, minHeight = 24.dp)
            .squircleClip(8.dp)
            .clickable(role = Role.Button) {
              scope.launch { pagerState.animateScrollToPage(index) }
            }
            .semantics {
              contentDescription = dotLabel
              selected = active
            }
            .testTag("release-notes.showcase.dot.$index"),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier = Modifier
              .size(width = if (active) 18.dp else 6.dp, height = 5.dp)
              .squircleClip(3.dp)
              .background(if (active) accent else colors.onSurface.copy(alpha = if (dark) 0.24f else 0.18f)),
          )
        }
      }
    }

    AnimatedContent(
      targetState = activeSlide,
      transitionSpec = { fadeIn(tween(170)) togetherWith fadeOut(tween(120)) },
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp)
        .os4ContentSize(),
      label = "release-notes-showcase-caption",
    ) { slide ->
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          MetadataPill(
            label = stringResource(slide.tagRes),
            color = accent,
            compact = true,
          )
          Text(
            text = stringResource(slide.titleRes),
            style = styles.body1.copy(
              fontWeight = FontWeight.SemiBold,
              lineHeight = 22.sp,
              lineBreak = LineBreak.Heading,
            ),
            color = colors.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = stringResource(slide.subtitleRes),
            style = styles.footnote1.copy(
              lineHeight = 19.sp,
              lineBreak = LineBreak.Paragraph,
            ),
            color = colors.onSurfaceSecondary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
          )
        }

        if (onOpenHighlight != null) {
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .defaultMinSize(minHeight = 48.dp)
              .squircleClip(12.dp)
              .background(accent.copy(alpha = if (dark) 0.18f else 0.10f))
              .clickable(role = Role.Button) { onOpenHighlight(slide.action) }
              .padding(horizontal = 14.dp, vertical = 10.dp)
              .testTag("release-notes.showcase.cta.${slide.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = stringResource(R.string.release_notes_ui_try_feature),
              style = styles.body2,
              fontWeight = FontWeight.SemiBold,
              color = accent,
            )
            Icon(
              painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward),
              contentDescription = null,
              tint = accent,
              modifier = Modifier.size(14.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun ShowcaseStageShell(
  colors: List<Color>,
  dark: Boolean,
  content: @Composable () -> Unit,
) {
  val border = if (dark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
  Box(
    modifier = Modifier
      .fillMaxSize()
      .squircleClip(14.dp)
      .background(Brush.linearGradient(colors))
      .squircleBorder(0.75.dp, border, 14.dp)
      .padding(horizontal = 12.dp, vertical = 10.dp)
      .clearAndSetSemantics {},
  ) {
    content()
  }
}

@Composable
private fun LauncherSwitchVisualStage(dark: Boolean) {
  val bg = if (dark) listOf(Color(0xFF152038), Color(0xFF13262E))
  else listOf(Color(0xFFE5EFFD), Color(0xFFDDF3F2))
  val slotBg = if (dark) Color.White.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.88f)
  val titleInk = if (dark) Color.White else Color(0xFF182233)
  val subInk = if (dark) Color.White.copy(alpha = 0.68f) else Color(0xFF536075)
  val blue = os4ReadableAccent(Os4BadgePalette.Blue, dark)
  val teal = os4ReadableAccent(Os4BadgePalette.Teal, dark)

  ShowcaseStageShell(bg, dark) {
    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        EngineSlotTile(
          icon = MiuixIcons.Symbol.HomeFill,
          tint = blue,
          title = "HyperOS",
          subtitle = "Dart + Rust",
          container = slotBg,
          titleInk = titleInk,
          subInk = subInk,
          modifier = Modifier.weight(1f),
        )
        Box(
          modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(blue.copy(alpha = if (dark) 0.24f else 0.16f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Refresh),
            contentDescription = null,
            tint = blue,
            modifier = Modifier.size(16.dp),
          )
        }
        EngineSlotTile(
          icon = MiuixIcons.Symbol.Layers,
          tint = teal,
          title = "OpenMiuiHome",
          subtitle = "Dual-Slot",
          container = slotBg,
          titleInk = titleInk,
          subInk = subInk,
          modifier = Modifier.weight(1f),
        )
      }
      Spacer(Modifier.height(8.dp))
      StageBottomChip(
        text = stringResource(R.string.release_notes_hl_1_25_0_switch_chip),
        container = slotBg,
        ink = titleInk,
      )
    }
  }
}

@Composable
private fun EngineSlotTile(
  icon: top.yukonga.miuix.kmp.symbol.VariableSymbol,
  tint: Color,
  title: String,
  subtitle: String,
  container: Color,
  titleInk: Color,
  subInk: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxHeight()
      .squircleBackground(container, 12.dp)
      .padding(horizontal = 8.dp, vertical = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Box(
      modifier = Modifier
        .size(28.dp)
        .squircleBackground(tint.copy(alpha = 0.16f), 9.dp),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        painter = rememberSymbolPainter(icon),
        contentDescription = null,
        tint = tint,
        modifier = Modifier.size(16.dp),
      )
    }
    Spacer(Modifier.height(5.dp))
    Text(
      text = title,
      style = MiuixTheme.textStyles.footnote2,
      fontWeight = FontWeight.SemiBold,
      color = titleInk,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
    Text(
      text = subtitle,
      style = MiuixTheme.textStyles.footnote2.copy(fontSize = 10.sp),
      color = subInk,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun DarkIconsMonetVisualStage(dark: Boolean) {
  val bg = if (dark) listOf(Color(0xFF1A1B2E), Color(0xFF152232))
  else listOf(Color(0xFFECEAFD), Color(0xFFE3F0FC))
  val chipBg = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.88f)
  val titleInk = if (dark) Color.White else Color(0xFF1E2233)
  val primary = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val accentSecondary = if (dark) Color(0xFF8AB4F8) else Color(0xFF3E6CE3)
  val monetSoft = if (dark) Color(0xFF28344B) else Color(0xFFD7E6FF)
  val monetDot1 = if (dark) Color(0xFF7CB7FF) else Color(0xFF3267D6)
  val monetDot2 = if (dark) Color(0xFFA698FF) else Color(0xFF6B5CE7)
  val monetDot3 = if (dark) Color(0xFF5AD4B8) else Color(0xFF1B9E85)
  val monetDot4 = if (dark) Color(0xFFFFB273) else Color(0xFFDC7830)

  ShowcaseStageShell(bg, dark) {
    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceEvenly,
      ) {
        // Daylight vivid squircle icon
        Box(
          modifier = Modifier
            .size(48.dp)
            .squircleClip(13.dp)
            .background(Brush.linearGradient(listOf(Color(0xFF4BA0FF), Color(0xFF2563EB)))),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.SunFill),
            contentDescription = null,
            tint = Color.White,
            modifier = Modifier.size(24.dp),
          )
        }
        Icon(
          painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward),
          contentDescription = null,
          tint = titleInk.copy(alpha = 0.42f),
          modifier = Modifier.size(12.dp),
        )
        // Semantic Dark v2 icon (obsidian plate + balanced chroma glow)
        Box(
          modifier = Modifier
            .size(48.dp)
            .squircleClip(13.dp)
            .background(Brush.verticalGradient(listOf(Color(0xFF262B35), Color(0xFF14171D))))
            .squircleBorder(0.75.dp, Color.White.copy(alpha = 0.14f), 13.dp),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.SunFill),
            contentDescription = null,
            tint = Color(0xFF7CB7FF),
            modifier = Modifier.size(24.dp),
          )
        }
        Icon(
          painter = rememberSymbolPainter(MiuixIcons.Symbol.ChevronForward),
          contentDescription = null,
          tint = titleInk.copy(alpha = 0.42f),
          modifier = Modifier.size(12.dp),
        )
        // Monet 512+ multi-palette adaptive cluster
        Box(
          modifier = Modifier.size(width = 62.dp, height = 52.dp),
          contentAlignment = Alignment.Center,
        ) {
          Box(
            modifier = Modifier
              .size(48.dp)
              .squircleClip(13.dp)
              .background(monetSoft)
              .squircleBorder(0.75.dp, accentSecondary.copy(alpha = 0.25f), 13.dp)
              .padding(8.dp),
            contentAlignment = Alignment.Center,
          ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
              Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(13.dp).squircleBackground(monetDot1, 4.dp))
                Box(Modifier.size(13.dp).squircleBackground(monetDot2, 4.dp))
              }
              Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.size(13.dp).squircleBackground(monetDot3, 4.dp))
                Box(Modifier.size(13.dp).squircleBackground(monetDot4, 4.dp))
              }
            }
          }
          Box(
            modifier = Modifier
              .align(Alignment.TopEnd)
              .squircleBackground(primary, 6.dp)
              .padding(horizontal = 4.dp, vertical = 1.dp),
          ) {
            Text(
              text = "512+",
              style = MiuixTheme.textStyles.footnote2.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
              ),
              color = Color.White,
              maxLines = 1,
            )
          }
        }
      }
      Spacer(Modifier.height(8.dp))
      StageBottomChip(
        text = stringResource(R.string.release_notes_hl_1_25_0_dark_chip),
        container = chipBg,
        ink = titleInk,
      )
    }
  }
}

@Composable
private fun PadDockVisualStage(dark: Boolean, isTablet: Boolean) {
  val bg = if (dark) listOf(Color(0xFF142131), Color(0xFF1C2034))
  else listOf(Color(0xFFE4F1FE), Color(0xFFEDEAFD))
  val chipBg = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.88f)
  val titleInk = if (dark) Color.White else Color(0xFF182233)
  val accent = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val surface = MiuixTheme.colorScheme.surface
  val onSurface = MiuixTheme.colorScheme.onSurface

  ShowcaseStageShell(bg, dark) {
    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Box(
        modifier = Modifier.fillMaxWidth().weight(1f),
        contentAlignment = Alignment.Center,
      ) {
        Canvas(
          modifier = Modifier
            .fillMaxWidth(if (isTablet) 0.90f else 0.86f)
            .fillMaxHeight(),
        ) {
          val frameTop = 2.dp.toPx()
          val frameBottom = size.height - 2.dp.toPx()
          val frameH = (frameBottom - frameTop).coerceAtLeast(1f)
          val frameRadius = CornerRadius(14.dp.toPx())
          val screenTop = lerp(surface, accent, if (dark) 0.14f else 0.08f)
          val screenBottom = lerp(surface, accent, if (dark) 0.07f else 0.03f)
          drawRoundRect(
            brush = Brush.verticalGradient(listOf(screenTop, screenBottom)),
            topLeft = Offset(0f, frameTop),
            size = Size(size.width, frameH),
            cornerRadius = frameRadius,
          )
          drawRoundRect(
            color = onSurface.copy(alpha = if (dark) 0.18f else 0.12f),
            topLeft = Offset(0f, frameTop),
            size = Size(size.width, frameH),
            cornerRadius = frameRadius,
            style = Stroke(width = 1.dp.toPx()),
          )

          // Pad-style glass Dock capsule: 3 pinned icons | divider | 3 recent icons
          val dockW = size.width * 0.84f
          val dockH = 26.dp.toPx().coerceAtMost(frameH * 0.44f)
          val dockLeft = (size.width - dockW) * 0.5f
          val dockTop = frameBottom - dockH - (if (isTablet) 10.dp.toPx() else 14.dp.toPx())
          drawRoundRect(
            color = if (dark) Color.White.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.82f),
            topLeft = Offset(dockLeft, dockTop),
            size = Size(dockW, dockH),
            cornerRadius = CornerRadius(dockH * 0.46f),
          )
          drawRoundRect(
            color = if (dark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.07f),
            topLeft = Offset(dockLeft, dockTop),
            size = Size(dockW, dockH),
            cornerRadius = CornerRadius(dockH * 0.46f),
            style = Stroke(width = 0.75.dp.toPx()),
          )

          val iconSize = (dockH * 0.62f).coerceAtLeast(10.dp.toPx())
          val iconTop = dockTop + (dockH - iconSize) * 0.5f
          val pinnedColors = listOf(Color(0xFF34C759), Color(0xFF3B82F6), Color(0xFFF59E0B))
          val recentColors = listOf(Color(0xFFEC4899), Color(0xFF8B5CF6), Color(0xFF14B8A6))
          val gap = 6.dp.toPx()
          val dividerGap = 8.dp.toPx()
          val totalIconsW = iconSize * 6 + gap * 4 + dividerGap * 2
          var x = dockLeft + (dockW - totalIconsW) * 0.5f
          pinnedColors.forEach { c ->
            drawRoundRect(
              color = c.copy(alpha = if (dark) 0.88f else 0.92f),
              topLeft = Offset(x, iconTop),
              size = Size(iconSize, iconSize),
              cornerRadius = CornerRadius(iconSize * 0.30f),
            )
            x += iconSize + gap
          }
          val dividerX = x - gap + dividerGap
          drawLine(
            color = onSurface.copy(alpha = if (dark) 0.28f else 0.20f),
            start = Offset(dividerX, dockTop + dockH * 0.24f),
            end = Offset(dividerX, dockTop + dockH * 0.76f),
            strokeWidth = 1.dp.toPx(),
            cap = StrokeCap.Round,
          )
          x = dividerX + dividerGap
          recentColors.forEach { c ->
            drawRoundRect(
              color = c.copy(alpha = if (dark) 0.78f else 0.82f),
              topLeft = Offset(x, iconTop),
              size = Size(iconSize, iconSize),
              cornerRadius = CornerRadius(iconSize * 0.30f),
            )
            x += iconSize + gap
          }

          // Bottom gesture bar + corner trigger zones (phone-only)
          val pillW = size.width * 0.30f
          val pillH = 3.dp.toPx()
          val pillY = frameBottom - 5.dp.toPx() - pillH
          drawRoundRect(
            color = onSurface.copy(alpha = if (dark) 0.45f else 0.32f),
            topLeft = Offset((size.width - pillW) * 0.5f, pillY),
            size = Size(pillW, pillH),
            cornerRadius = CornerRadius(pillH * 0.5f),
          )
          if (!isTablet) {
            val zoneW = size.width * 0.22f
            val zoneH = 4.5.dp.toPx()
            val zoneY = frameBottom - 4.5.dp.toPx() - zoneH
            drawRoundRect(
              color = accent.copy(alpha = 0.85f),
              topLeft = Offset(10.dp.toPx(), zoneY),
              size = Size(zoneW, zoneH),
              cornerRadius = CornerRadius(zoneH * 0.5f),
            )
            drawRoundRect(
              color = accent.copy(alpha = 0.85f),
              topLeft = Offset(size.width - 10.dp.toPx() - zoneW, zoneY),
              size = Size(zoneW, zoneH),
              cornerRadius = CornerRadius(zoneH * 0.5f),
            )
          }
        }
        Box(
          modifier = Modifier
            .align(Alignment.TopEnd)
            .padding(end = 18.dp, top = 6.dp)
            .squircleBackground(accent.copy(alpha = if (dark) 0.24f else 0.14f), 8.dp)
            .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
          Text(
            text = "0–10",
            style = MiuixTheme.textStyles.footnote2.copy(
              fontSize = 10.sp,
              fontWeight = FontWeight.Bold,
              fontFeatureSettings = "tnum",
            ),
            color = accent,
          )
        }
      }
      Spacer(Modifier.height(8.dp))
      StageBottomChip(
        text = stringResource(
          if (isTablet) R.string.release_notes_hl_1_25_0_dock_tablet_chip
          else R.string.release_notes_hl_1_25_0_dock_phone_chip,
        ),
        container = chipBg,
        ink = titleInk,
      )
    }
  }
}

@Composable
private fun LtpoMamlGuardVisualStage(dark: Boolean) {
  val bg = if (dark) listOf(Color(0xFF142623), Color(0xFF132030))
  else listOf(Color(0xFFDEF6EE), Color(0xFFE4F0FC))
  val chipBg = if (dark) Color.White.copy(alpha = 0.10f) else Color.White.copy(alpha = 0.88f)
  val titleInk = if (dark) Color.White else Color(0xFF162428)
  val warnAccent = os4ReadableAccent(Os4BadgePalette.Warning, dark)
  val okAccent = os4ReadableAccent(Os4BadgePalette.Green, dark)

  ShowcaseStageShell(bg, dark) {
    Column(
      modifier = Modifier.fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
    ) {
      Row(
        modifier = Modifier.fillMaxWidth().weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        LtpoRateTile(
          rate = "60 Hz",
          detail = stringResource(R.string.release_notes_hl_1_25_0_ltpo_before),
          accent = warnAccent,
          container = chipBg,
          dark = dark,
          modifier = Modifier.weight(1f),
        )
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(okAccent.copy(alpha = if (dark) 0.22f else 0.15f)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            painter = rememberSymbolPainter(MiuixIcons.Symbol.Rocket),
            contentDescription = null,
            tint = okAccent,
            modifier = Modifier.size(15.dp),
          )
        }
        LtpoRateTile(
          rate = "1 Hz",
          detail = stringResource(R.string.release_notes_hl_1_25_0_ltpo_after),
          accent = okAccent,
          container = chipBg,
          dark = dark,
          modifier = Modifier.weight(1f),
        )
      }
      Spacer(Modifier.height(8.dp))
      StageBottomChip(
        text = stringResource(R.string.release_notes_hl_1_25_0_ltpo_chip),
        container = chipBg,
        ink = titleInk,
      )
    }
  }
}

@Composable
private fun LtpoRateTile(
  rate: String,
  detail: String,
  accent: Color,
  container: Color,
  dark: Boolean,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxHeight()
      .squircleBackground(container, 12.dp)
      .squircleBorder(0.75.dp, accent.copy(alpha = if (dark) 0.28f else 0.22f), 12.dp)
      .padding(horizontal = 8.dp, vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Text(
      text = rate,
      style = MiuixTheme.textStyles.title3.copy(
        fontWeight = FontWeight.Bold,
        fontFeatureSettings = "tnum",
        letterSpacing = (-0.02).em,
      ),
      color = accent,
      maxLines = 1,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text = detail,
      style = MiuixTheme.textStyles.footnote2.copy(fontSize = 11.sp),
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun StageBottomChip(
  text: String,
  container: Color,
  ink: Color,
) {
  Box(
    modifier = Modifier
      .fillMaxWidth()
      .squircleBackground(container, 10.dp)
      .padding(horizontal = 10.dp, vertical = 5.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      style = MiuixTheme.textStyles.footnote2,
      fontWeight = FontWeight.Medium,
      color = ink,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}
