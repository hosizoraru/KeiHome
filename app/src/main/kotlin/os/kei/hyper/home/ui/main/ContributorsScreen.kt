package os.kei.hyper.home.ui.main

import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private enum class ContributionKind(@param:StringRes val labelRes: Int) {
  PERF(R.string.about_contributors_kind_perf),
  FIX(R.string.about_contributors_kind_fix),
  FEATURE(R.string.about_contributors_kind_feature),
}

@Composable
private fun ContributionKind.tint(): Color = when (this) {
  ContributionKind.PERF -> Os4BadgePalette.Orange
  ContributionKind.FIX -> Os4BadgePalette.Green
  ContributionKind.FEATURE -> Os4BadgePalette.Purple
}

@Immutable
private data class Contribution(
  val prNumber: Int,
  val version: String,
  val kind: ContributionKind,
  @param:StringRes val titleRes: Int,
  @param:StringRes val detailRes: Int,
) {
  val url: String get() = "${ProjectLinks.SOURCE_URL}/pull/$prNumber"
  fun tag(handle: String): String = "contributors.$handle.pr$prNumber"
}

@Immutable
private data class Contributor(
  val handle: String,
  val displayName: String? = null,
  @param:DrawableRes val avatarRes: Int? = null,
  @param:StringRes val summaryRes: Int,
  val contributions: List<Contribution>,
) {
  val profileUrl: String get() = "https://github.com/$handle"
  val tag: String get() = "contributors.$handle"
}

private val CONTRIBUTORS = listOf(
  Contributor(
    handle = "jizizr",
    displayName = "Allen Joe",
    avatarRes = R.drawable.contributor_jizizr,
    summaryRes = R.string.about_contributors_jizizr_thanks,
    contributions = listOf(
      Contribution(
        prNumber = 4,
        version = "v1.21.0",
        kind = ContributionKind.PERF,
        titleRes = R.string.about_contributors_jizizr_pr4_title,
        detailRes = R.string.about_contributors_jizizr_pr4_detail,
      ),
      Contribution(
        prNumber = 3,
        version = "v1.18.0",
        kind = ContributionKind.FIX,
        titleRes = R.string.about_contributors_jizizr_pr3_title,
        detailRes = R.string.about_contributors_jizizr_pr3_detail,
      ),
      Contribution(
        prNumber = 2,
        version = "v1.17.0",
        kind = ContributionKind.FIX,
        titleRes = R.string.about_contributors_jizizr_pr2_title,
        detailRes = R.string.about_contributors_jizizr_pr2_detail,
      ),
      Contribution(
        prNumber = 1,
        version = "v1.16.0",
        kind = ContributionKind.FEATURE,
        titleRes = R.string.about_contributors_jizizr_pr1_title,
        detailRes = R.string.about_contributors_jizizr_pr1_detail,
      ),
    ),
  ),
)

@OptIn(ExperimentalLayoutApi::class, ExperimentalScrollBarApi::class)
@Composable
internal fun ContributorsScreen(onBack: () -> Unit) {
  val context = LocalContext.current
  val uriHandler = LocalUriHandler.current
  val openExternal: (String) -> Unit = remember(context, uriHandler) {
    { uri ->
      try {
        uriHandler.openUri(uri)
      } catch (_: RuntimeException) {
        Toast.makeText(context, R.string.notices_source_unavailable, Toast.LENGTH_SHORT).show()
      }
    }
  }
  val backdrop = rememberKeiHomeBlurBackdrop()
  val scrollState = rememberScrollState()
  val behavior = MiuixScrollBehavior()
  val scrollable by remember(scrollState) {
    derivedStateOf { scrollState.canScrollForward || scrollState.canScrollBackward }
  }

  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("contributors.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.about_contributors_title),
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = onBack, modifier = Modifier.testTag("contributors.back")) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 8.dp
    val bottomPadding = insets.calculateBottomPadding() + 24.dp
    Box(Modifier.fillMaxSize()) {
      Box(
        Modifier.fillMaxSize()
          .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
        contentAlignment = Alignment.TopCenter,
      ) {
        Column(
          Modifier.widthIn(max = 840.dp).fillMaxSize()
            .keiHomeTopBarScroll(behavior)
            .verticalScroll(scrollState, overscrollEffect = null)
            .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          ContributorsHeader()
          CONTRIBUTORS.forEach { contributor ->
            ContributorCard(contributor = contributor, onOpenUrl = openExternal)
          }
          JoinContributorsCard(onOpenPulls = { openExternal("${ProjectLinks.SOURCE_URL}/pulls") })
        }
      }
      if (scrollable) {
        VerticalScrollBar(
          adapter = rememberScrollBarAdapter(scrollState),
          modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
          trackPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
          topAppBarScrollBehavior = behavior,
        )
      }
    }
  }
}

@Composable
private fun ContributorsHeader() {
  Column(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = stringResource(R.string.about_contributors_hero_title),
      modifier = Modifier.semantics { heading() },
      style = scaledLineHeight(MiuixTheme.textStyles.body1, 1.38f, LineBreak.Heading),
      fontWeight = FontWeight.SemiBold,
      color = MiuixTheme.colorScheme.onSurface,
    )
    Text(
      text = stringResource(R.string.about_contributors_hero_summary),
      style = scaledLineHeight(MiuixTheme.textStyles.footnote1, 1.50f, LineBreak.Paragraph),
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContributorCard(
  contributor: Contributor,
  onOpenUrl: (String) -> Unit,
) {
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .testTag(contributor.tag)
          .os4Clickable(
            role = Role.Button,
            onClickLabel = stringResource(R.string.about_contributors_open_profile),
          ) { onOpenUrl(contributor.profileUrl) }
          .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
      ) {
        ContributorAvatar(
          handle = contributor.handle,
          avatarRes = contributor.avatarRes,
          modifier = Modifier.padding(top = 2.dp),
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "@${contributor.handle}",
              modifier = Modifier.semantics { heading() },
              style = MiuixTheme.textStyles.body1,
              fontWeight = FontWeight.SemiBold,
              color = MiuixTheme.colorScheme.onSurface,
            )
            contributor.displayName?.let { name ->
              MetadataPill(name, MiuixTheme.colorScheme.onSurfaceSecondary, compact = true)
            }
            MetadataPill(
              stringResource(R.string.about_contributors_count_badge, contributor.contributions.size),
              Os4BadgePalette.Blue,
              compact = true,
            )
          }
          Text(
            text = stringResource(contributor.summaryRes),
            style = scaledLineHeight(MiuixTheme.textStyles.body2, 1.48f, LineBreak.Paragraph),
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        }
        ExternalLinkIcon(Modifier.padding(top = 4.dp))
      }

      contributor.contributions.forEach { item ->
        Os4InsetDivider(start = 16.dp)
        ContributionRow(
          handle = contributor.handle,
          item = item,
          onOpenUrl = onOpenUrl,
        )
      }
    }
  }
}

@Composable
private fun ContributorAvatar(
  handle: String,
  @DrawableRes avatarRes: Int?,
  modifier: Modifier = Modifier,
) {
  val borderColor = os4SubtleBorderColor(alphaLight = 0.12f, alphaDark = 0.16f)
  if (avatarRes != null) {
    Image(
      painter = painterResource(avatarRes),
      contentDescription = null,
      contentScale = ContentScale.Crop,
      modifier = modifier
        .size(48.dp)
        .clip(CircleShape)
        .border(0.5.dp, borderColor, CircleShape),
    )
  } else {
    val dark = LocalKeiHomeDarkTheme.current
    val accent = os4ReadableAccent(Os4BadgePalette.Blue, dark)
    Box(
      modifier = modifier
        .size(48.dp)
        .clip(CircleShape)
        .background(accent.copy(alpha = if (dark) 0.18f else 0.12f))
        .border(0.5.dp, borderColor, CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = handle.firstOrNull()?.uppercase() ?: "?",
        style = MiuixTheme.textStyles.headline2,
        fontWeight = FontWeight.SemiBold,
        color = accent,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ContributionRow(
  handle: String,
  item: Contribution,
  onOpenUrl: (String) -> Unit,
) {
  val badgeLabel = stringResource(
    R.string.about_contributors_pr_badge,
    item.prNumber,
    stringResource(item.kind.labelRes),
  )
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .testTag(item.tag(handle))
      .os4Clickable(
        role = Role.Button,
        onClickLabel = stringResource(R.string.about_contributors_open_contribution),
      ) { onOpenUrl(item.url) }
      .padding(horizontal = 16.dp, vertical = 14.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      FlowRow(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        MetadataPill(item.version, Os4BadgePalette.Blue, compact = true)
        MetadataPill(badgeLabel, item.kind.tint(), compact = true)
      }
      ExternalLinkIcon()
    }
    Text(
      text = stringResource(item.titleRes),
      style = scaledLineHeight(MiuixTheme.textStyles.body1, 1.36f, LineBreak.Heading),
      fontWeight = FontWeight.SemiBold,
      color = MiuixTheme.colorScheme.onSurface,
    )
    Text(
      text = stringResource(item.detailRes),
      style = scaledLineHeight(MiuixTheme.textStyles.body2, 1.50f, LineBreak.Paragraph),
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
    )
  }
}

@Composable
private fun JoinContributorsCard(onOpenPulls: () -> Unit) {
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .testTag("contributors.join")
        .os4Clickable(
          role = Role.Button,
          onClickLabel = stringResource(R.string.about_contributors_join_action),
        ) { onOpenPulls() }
        .padding(horizontal = 16.dp, vertical = 14.dp),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Os4IconBadge(
        icon = MiuixIcons.Symbol.Edit.toCachedImageVector(),
        tint = Os4BadgePalette.Blue,
      )
      Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = stringResource(R.string.about_contributors_join_title),
          style = MiuixTheme.textStyles.body1,
          fontWeight = FontWeight.SemiBold,
          color = MiuixTheme.colorScheme.onSurface,
        )
        Text(
          text = stringResource(R.string.about_contributors_join_summary),
          style = scaledLineHeight(MiuixTheme.textStyles.footnote1, 1.48f, LineBreak.Paragraph),
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
        )
      }
      ExternalLinkIcon()
    }
  }
}

@Composable
private fun ExternalLinkIcon(modifier: Modifier = Modifier) {
  Icon(
    imageVector = actionIcon(PageActionIcon.OPEN_EXTERNAL),
    contentDescription = null,
    modifier = modifier.size(16.dp),
    tint = MiuixTheme.colorScheme.onSurfaceVariantActions,
  )
}

private fun scaledLineHeight(
  base: TextStyle,
  multiplier: Float,
  lineBreak: LineBreak,
): TextStyle {
  val fontSize = if (base.fontSize.isSpecified) base.fontSize else 14.sp
  return base.copy(
    lineHeight = fontSize * multiplier,
    lineBreak = lineBreak,
    lineHeightStyle = LineHeightStyle(
      alignment = LineHeightStyle.Alignment.Center,
      trim = LineHeightStyle.Trim.None,
    ),
  )
}
