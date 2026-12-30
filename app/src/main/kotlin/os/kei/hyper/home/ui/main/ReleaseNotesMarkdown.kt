package os.kei.hyper.home.ui.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import os.kei.hyper.home.data.ReleaseNotesBlock
import os.kei.hyper.home.data.ReleaseNotesInline
import os.kei.hyper.home.data.parseReleaseNotesMarkdown
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Call only from the expanded release body; disposal also releases its parsed content. */
@Composable
internal fun ReleaseNotesMarkdown(markdown: String, muted: Boolean = false) {
  val blocks = remember(markdown) { parseReleaseNotesMarkdown(markdown) }
  ReleaseNotesMarkdownBlocks(blocks, muted = muted)
}

@Composable
internal fun ReleaseNotesMarkdownBlocks(
  blocks: List<ReleaseNotesBlock>,
  modifier: Modifier = Modifier,
  muted: Boolean = false,
) {
  MarkdownBlocks(blocks, modifier = modifier, quoted = muted)
}

@Composable
private fun releaseNotesBodyStyle(): TextStyle {
  val base = MiuixTheme.textStyles.body2
  val fontSize = if (base.fontSize.isSpecified) base.fontSize else 14.sp
  return base.copy(
    lineHeight = (fontSize.value * 1.52f).sp,
    lineBreak = LineBreak.Paragraph,
    lineHeightStyle = LineHeightStyle(
      alignment = LineHeightStyle.Alignment.Center,
      trim = LineHeightStyle.Trim.None,
    ),
  )
}

@Composable
private fun releaseNotesLeadTitleStyle(): TextStyle {
  val base = MiuixTheme.textStyles.body1
  val fontSize = if (base.fontSize.isSpecified) base.fontSize else 15.sp
  return base.copy(
    fontWeight = FontWeight.SemiBold,
    lineHeight = (fontSize.value * 1.38f).sp,
    lineBreak = LineBreak.Heading,
    lineHeightStyle = LineHeightStyle(
      alignment = LineHeightStyle.Alignment.Center,
      trim = LineHeightStyle.Trim.None,
    ),
  )
}

@Composable
private fun MarkdownBlocks(
  blocks: List<ReleaseNotesBlock>,
  modifier: Modifier = Modifier,
  quoted: Boolean = false,
  tight: Boolean = false,
  listItem: Boolean = false,
) {
  val colors = MiuixTheme.colorScheme
  val styles = MiuixTheme.textStyles
  val dark = LocalKeiHomeDarkTheme.current
  val accent = os4ReadableAccent(colors.primary, dark)
  val insetSurface = os4InsetSurfaceColor()
  val subtleBorder = os4SubtleBorderColor()
  val bodyStyle = releaseNotesBodyStyle()
  val leadTitleStyle = releaseNotesLeadTitleStyle()
  val textColor = if (quoted) colors.onSurfaceSecondary else colors.onSurface
  val spacing = when {
    tight -> 3.dp
    listItem -> 4.dp
    else -> 12.dp
  }
  val hasLeadHeading = listItem && !quoted && blocks.size > 1 &&
    (blocks.firstOrNull() as? ReleaseNotesBlock.Paragraph)?.isStrongLead() == true
  Column(modifier, verticalArrangement = Arrangement.spacedBy(spacing)) {
    blocks.forEachIndexed { index, block ->
      when (block) {
        is ReleaseNotesBlock.Paragraph -> {
          val isLead = hasLeadHeading && index == 0
          val isLeadBody = hasLeadHeading && index > 0
          val strongInk = if (quoted || isLeadBody) colors.onSurface else Color.Unspecified
          Text(
            text = markdownText(
              block.content,
              accent = accent,
              strongColor = strongInk,
              stripOuterStrong = isLead,
            ),
            style = if (isLead) leadTitleStyle else bodyStyle,
            color = when {
              isLead -> colors.onSurface
              isLeadBody -> colors.onSurfaceSecondary
              else -> textColor
            },
          )
        }
        is ReleaseNotesBlock.Heading -> Text(
          text = markdownText(block.content, accent = accent),
          modifier = Modifier.semantics { heading() },
          style = when (block.level) {
            1 -> styles.title3
            2 -> styles.title4
            else -> styles.body1
          },
          fontWeight = FontWeight.SemiBold,
          color = textColor,
        )
        is ReleaseNotesBlock.CodeBlock -> Text(
          text = AnnotatedString(block.text),
          modifier = Modifier.fillMaxWidth()
            .squircleBackground(insetSurface, 10.dp)
            .squircleBorder(0.5.dp, subtleBorder, 10.dp)
            .padding(horizontal = 12.dp, vertical = 9.dp),
          style = bodyStyle,
          fontFamily = FontFamily.Monospace,
          color = textColor,
        )
        is ReleaseNotesBlock.Quote -> Box(
          Modifier.fillMaxWidth()
            .squircleBackground(insetSurface, 12.dp)
            .squircleBorder(0.5.dp, subtleBorder, 12.dp)
            .drawBehind {
              val stripeWidth = 3.dp.toPx()
              val hInset = 12.dp.toPx()
              val vInset = 10.dp.toPx()
              val barHeight = (size.height - vInset * 2f).coerceAtLeast(0f)
              val x = if (layoutDirection == LayoutDirection.Rtl) size.width - hInset - stripeWidth else hInset
              drawRoundRect(
                color = accent.copy(alpha = if (dark) 0.72f else 0.65f),
                topLeft = Offset(x, vInset),
                size = Size(stripeWidth, barHeight),
                cornerRadius = CornerRadius(stripeWidth / 2f, stripeWidth / 2f),
              )
            }
            .padding(start = 24.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
        ) {
          MarkdownBlocks(block.blocks, Modifier.fillMaxWidth(), quoted = true, tight = true)
        }
        is ReleaseNotesBlock.ListBlock -> {
          val ordered = block.start != null
          val structuredItems = block.items.any { item ->
            item.size > 1 && (item.firstOrNull() as? ReleaseNotesBlock.Paragraph)?.isStrongLead() == true
          }
          val measurer = rememberTextMeasurer()
          val density = LocalDensity.current
          val badgeTextStyle = styles.footnote2.copy(
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = "tnum",
          )
          val maxIndexLabel = if (ordered) {
            "${block.start.toLong() + (block.items.size - 1).coerceAtLeast(0)}"
          } else null
          val orderedBadgeMetrics = remember(maxIndexLabel, badgeTextStyle, density, measurer) {
            if (maxIndexLabel == null) null else {
              val measured = measurer.measure(maxIndexLabel, style = badgeTextStyle, maxLines = 1).size
              val height = with(density) { (measured.height.toDp() + 4.dp).coerceAtLeast(22.dp) }
              val width = with(density) { (measured.width.toDp() + 10.dp).coerceAtLeast(height) }
              width to height
            }
          }
          val bulletWidth = if (ordered) 0.dp else remember(bodyStyle, density, measurer) {
            with(density) {
              measurer.measure("\u2022", style = bodyStyle).size.width.toDp()
            }.coerceAtLeast(14.dp)
          }
          val firstLineHeightDp = with(density) {
            (if (structuredItems) leadTitleStyle.lineHeight else bodyStyle.lineHeight).toDp()
          }
          val badgeTopPadding = orderedBadgeMetrics?.let { (_, badgeHeight) ->
            ((firstLineHeightDp - badgeHeight) / 2f).coerceAtLeast(0.dp)
          } ?: 0.dp
          Column(
            verticalArrangement = Arrangement.spacedBy(when {
              block.tight -> 4.dp
              structuredItems -> 14.dp
              else -> 8.dp
            }),
          ) {
            block.items.forEachIndexed { itemIndex, item ->
              Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.Top,
              ) {
                if (ordered && orderedBadgeMetrics != null) {
                  val (badgeWidth, badgeHeight) = orderedBadgeMetrics
                  val numberLabel = "${block.start.toLong() + itemIndex}"
                  Box(
                    modifier = Modifier
                      .padding(top = badgeTopPadding)
                      .defaultMinSize(minWidth = badgeWidth, minHeight = badgeHeight)
                      .clip(CircleShape)
                      .background(accent.copy(alpha = if (dark) 0.18f else 0.11f))
                      .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                  ) {
                    Text(
                      text = numberLabel,
                      style = badgeTextStyle,
                      color = accent,
                      textAlign = TextAlign.Center,
                      maxLines = 1,
                      softWrap = false,
                    )
                  }
                } else {
                  Text(
                    text = block.marker(itemIndex),
                    modifier = Modifier.width(bulletWidth),
                    style = bodyStyle,
                    color = colors.onSurfaceSecondary,
                    textAlign = TextAlign.Center,
                  )
                }
                MarkdownBlocks(item, Modifier.weight(1f), quoted = quoted, tight = block.tight, listItem = true)
              }
            }
          }
        }
        ReleaseNotesBlock.Rule -> Spacer(
          Modifier.fillMaxWidth().height(1.dp).background(subtleBorder),
        )
      }
    }
  }
}

private fun ReleaseNotesBlock.Paragraph.isStrongLead(): Boolean =
  content.isNotEmpty() && content.any { it.text.isNotBlank() } &&
    content.all { it.strong || it.text.isBlank() }

@Composable
private fun markdownText(
  content: List<ReleaseNotesInline>,
  accent: Color,
  strongColor: Color = Color.Unspecified,
  stripOuterStrong: Boolean = false,
): AnnotatedString {
  val codeBackground = os4InsetSurfaceColor()
  return remember(content, codeBackground, accent, strongColor, stripOuterStrong) {
    buildAnnotatedString {
      content.forEach { inline ->
        val boldActive = inline.strong && !stripOuterStrong
        withStyle(
          SpanStyle(
            color = if (boldActive && strongColor != Color.Unspecified && inline.url == null) {
              strongColor
            } else {
              Color.Unspecified
            },
            fontWeight = if (boldActive) FontWeight.SemiBold else null,
            fontStyle = if (inline.emphasis) FontStyle.Italic else null,
            fontFamily = if (inline.code) FontFamily.Monospace else null,
            fontSize = if (inline.code) 0.90.em else androidx.compose.ui.unit.TextUnit.Unspecified,
            background = if (inline.code) codeBackground else Color.Unspecified,
          ),
        ) {
          val url = inline.url
          if (url == null || inline.text.isEmpty()) append(inline.text)
          else withLink(LinkAnnotation.Url(url, styles = TextLinkStyles(
            style = SpanStyle(color = accent, textDecoration = TextDecoration.Underline),
          ))) { append(inline.text) }
        }
      }
    }
  }
}
