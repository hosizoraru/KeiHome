package os.kei.hyper.home.ui.main

import android.widget.Toast
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.distinctUntilChanged
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppUpdateAvailability
import os.kei.hyper.home.data.AppUpdateCheckOutcome
import os.kei.hyper.home.data.ReleaseNote
import os.kei.hyper.home.data.ReleaseNotesCatalog
import os.kei.hyper.home.data.ReleaseVersion
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DisclosureContent
import os.kei.hyper.home.ui.components.Os4DisclosureHeader
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.os4InsetSurfaceColor
import os.kei.hyper.home.ui.components.os4ReadableAccent
import os.kei.hyper.home.ui.components.os4SubtleBorderColor
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.ui.components.toCachedImageVector
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.ChevronForward
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Ok
import top.yukonga.miuix.kmp.icon.symbol.SelectAll
import top.yukonga.miuix.kmp.icon.symbol.UsageHelp
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val StringListSaver = listSaver<List<String>, String>(save = { it }, restore = { it })

@OptIn(ExperimentalScrollBarApi::class)
@Composable
internal fun ReleaseNotesScreen(
  onBack: () -> Unit,
  currentVersion: String = BuildConfig.VERSION_NAME.substringBefore('+'),
  highlightedVersions: Set<String> = emptySet(),
  onContinue: (() -> Unit)? = null,
  unreadVersions: Set<String> = highlightedVersions,
  onReadVersions: (Set<String>) -> Unit = {},
  onViewedVersionsChanged: (Set<String>) -> Unit = {},
  onOpenGuide: (() -> Unit)? = null,
  updateState: AppUpdateUiState = AppUpdateUiState(),
  onCheckUpdates: (() -> Unit)? = null,
) {
  val parsedCurrent = remember(currentVersion) { ReleaseVersion.parse(currentVersion) }
  val releases = remember(parsedCurrent) {
    ReleaseNotesCatalog.releases.mapNotNull { release ->
      val parsed = ReleaseVersion.parse(release.version)
      if (parsedCurrent != null && parsed != null && parsed <= parsedCurrent) release to (parsed == parsedCurrent)
      else null
    }
  }
  val isUpgrade = onContinue != null
  var openedVersions by rememberSaveable(currentVersion, isUpgrade, stateSaver = StringListSaver) {
    mutableStateOf(ReleaseNotesCatalog.initiallyExpandedVersions(currentVersion, upgrade = isUpgrade))
  }
  var viewedVersions by rememberSaveable(currentVersion, isUpgrade, stateSaver = StringListSaver) {
    mutableStateOf(openedVersions)
  }
  var unreadOnly by rememberSaveable { mutableStateOf(false) }
  val leave = { onReadVersions(viewedVersions.toSet()); onBack() }
  LaunchedEffect(viewedVersions) { onViewedVersionsChanged(viewedVersions.toSet()) }
  val unreadCount = remember(releases, unreadVersions) {
    releases.count { (release, _) -> release.version in unreadVersions }
  }
  var actionHeight by remember { mutableIntStateOf(0) }
  val actionClearance = if (isUpgrade) {
    maxOf(100.dp, with(LocalDensity.current) { actionHeight.toDp() } + 24.dp)
  } else 24.dp
  val allScroll = rememberScrollState()
  val unreadScroll = rememberScrollState()
  val allBehavior = MiuixScrollBehavior()
  val unreadBehavior = MiuixScrollBehavior()
  val activeScroll = if (unreadOnly) unreadScroll else allScroll
  val activeBehavior = if (unreadOnly) unreadBehavior else allBehavior
  LaunchedEffect(activeScroll, activeBehavior) {
    snapshotFlow { !activeScroll.canScrollBackward && !activeScroll.canScrollForward }
      .distinctUntilChanged()
      .collect { nonScrollable ->
        if (nonScrollable) {
          activeBehavior.state.heightOffset = 0f
          activeBehavior.state.contentOffset = 0f
          activeBehavior.state.overscrollOffset = 0f
        }
      }
  }
  val activeScrollable by remember(activeScroll) {
    derivedStateOf { activeScroll.canScrollForward || activeScroll.canScrollBackward }
  }
  val context = LocalContext.current
  val uriHandler = LocalUriHandler.current
  val openExternal: (String) -> Unit = remember(context, uriHandler) {
    { url ->
      try {
        uriHandler.openUri(url)
      } catch (_: RuntimeException) {
        Toast.makeText(context, R.string.notices_source_unavailable, Toast.LENGTH_SHORT).show()
      }
    }
  }
  var showUpdateSheet by rememberSaveable { mutableStateOf(false) }
  var lastHandledCheckNonce by rememberSaveable { mutableIntStateOf(updateState.checkNonce) }
  LaunchedEffect(updateState.checkNonce, updateState.checking) {
    if (!updateState.checking && updateState.checkNonce > lastHandledCheckNonce) {
      lastHandledCheckNonce = updateState.checkNonce
      val outcome = updateState.outcome
      if (outcome is AppUpdateCheckOutcome.Success && outcome.availability == AppUpdateAvailability.UPDATE_AVAILABLE) {
        showUpdateSheet = true
      } else if (outcome != null && !showUpdateSheet && activeScroll.value > 0) {
        activeScroll.animateScrollTo(0)
      }
    }
  }
  val backdrop = rememberKeiHomeBlurBackdrop()
  val surface = MiuixTheme.colorScheme.surface
  Scaffold(
    backdrop = backdrop,
    modifier = Modifier.testTag("release-notes.page"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(R.string.release_notes_ui_title),
          modifier = Modifier.testTag("release-notes.topbar"),
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          scrollBehavior = activeBehavior,
          navigationIcon = {
            IconButton(
              onClick = leave,
              modifier = Modifier.testTag("release-notes.back"),
            ) {
              Icon(
                rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp),
                stringResource(R.string.pack_back),
              )
            }
          },
          actions = {
            Os4AnimatedVisibility(
              visible = !isUpgrade && unreadCount > 0,
              enter = scaleIn(Os4Motion.stateSpring(), initialScale = 0.85f) + fadeIn(tween(160)),
              exit = scaleOut(Os4Motion.stateSpring(), targetScale = 0.85f) + fadeOut(tween(120)),
              label = "release-notes-read-all",
            ) {
              IconButton(
                onClick = { onReadVersions(releases.map { (release, _) -> release.version }.toSet()) },
                modifier = Modifier.testTag("release-notes.read-all"),
              ) {
                Icon(
                  rememberSymbolPainter(MiuixIcons.Symbol.SelectAll, defaultSize = 28.dp),
                  stringResource(R.string.release_notes_ui_read_all),
                )
              }
            }
            if (onCheckUpdates != null) {
              AppUpdateCheckIconButton(
                checking = updateState.checking,
                hasUpdateAvailable = updateState.hasUpdateAvailable,
                onClick = onCheckUpdates,
                modifier = Modifier.testTag("release-notes.check-update"),
              )
            }
          },
          bottomContent = {
            Os4ViewTabs(
              items = listOf(
                stringResource(R.string.browser_view_count, stringResource(R.string.release_notes_ui_all), releases.size),
                stringResource(R.string.browser_view_count, stringResource(R.string.release_notes_ui_unread), unreadCount),
              ),
              selectedIndex = if (unreadOnly) 1 else 0,
              onSelect = { unreadOnly = it == 1 },
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).testTag("release-notes.views"),
            )
          },
        )
      }
    },
    floatingActionButton = {
      if (onContinue != null) {
        PageActionFab(
          label = stringResource(R.string.release_notes_ui_continue),
          icon = MiuixIcons.Symbol.ChevronForward.toCachedImageVector(),
          onClick = { onReadVersions(viewedVersions.toSet()); onContinue() },
          trailingIcon = true,
          onHeightChanged = { actionHeight = it },
          modifier = Modifier.widthIn(max = 320.dp).testTag("release-notes.continue"),
        )
      }
    },
  ) { insets ->
    val topPadding = insets.calculateTopPadding() + 12.dp
    val bottomPadding = insets.calculateBottomPadding() + actionClearance + 12.dp
    Box(Modifier.fillMaxSize()) {
      Box(
        Modifier.fillMaxSize()
          .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
        contentAlignment = Alignment.TopCenter,
      ) {
        // Key Crossfade only on tab switch so marking a single item read does not flash the entire screen.
        Crossfade(
          targetState = unreadOnly,
          animationSpec = tween(180),
          label = "release-notes.views",
        ) { onlyUnread ->
          val visible = remember(releases, onlyUnread, unreadVersions) {
            if (onlyUnread) releases.filter { (release, _) -> release.version in unreadVersions }
            else releases
          }
          val viewScroll = if (onlyUnread) unreadScroll else allScroll
          val viewBehavior = if (onlyUnread) unreadBehavior else allBehavior
          Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
              Modifier.widthIn(max = 840.dp).fillMaxSize()
                .testTag("release-notes.content")
                .keiHomeTopBarScroll(viewBehavior)
                .verticalScroll(viewScroll, overscrollEffect = null)
                .padding(
                  start = 16.dp,
                  end = 16.dp,
                  top = topPadding,
                  bottom = bottomPadding,
                ),
              verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              val updateOutcome = updateState.outcome
              Os4AnimatedVisibility(
                visible = onCheckUpdates != null && updateOutcome != null,
                label = "release-notes-update-banner",
              ) {
                if (updateOutcome != null) {
                  AppUpdateStatusCard(
                    outcome = updateOutcome,
                    checking = updateState.checking,
                    sheetOpen = showUpdateSheet,
                    onOpenSheet = { showUpdateSheet = true },
                    onRetry = { onCheckUpdates?.invoke() },
                    onOpenExternal = openExternal,
                  )
                }
              }
              if (onOpenGuide != null && !onlyUnread) {
                ReleaseNotesGuideCard(onOpenGuide = onOpenGuide)
              }
              visible.forEach { (release, isCurrent) ->
                key(release.version) {
                  val expanded = release.version in openedVersions
                  val highlighted = release.version in unreadVersions
                  ReleaseNotesCard(
                    release = release,
                    current = isCurrent,
                    expanded = expanded,
                    highlighted = highlighted,
                    onRead = { onReadVersions(setOf(release.version)) },
                    onToggle = {
                      openedVersions = if (release.version in openedVersions) {
                        openedVersions - release.version
                      } else {
                        viewedVersions = (viewedVersions + release.version).distinct()
                        openedVersions + release.version
                      }
                    },
                  )
                }
              }
              if (visible.isEmpty()) {
                ReleaseNotesEmptyCard(onlyUnread = onlyUnread)
              }
              Spacer(Modifier.fillMaxWidth().height(1.dp).testTag("release-notes.end"))
            }
          }
        }
      }
      if (isUpgrade) {
        val upgradeBottomInset = insets.calculateBottomPadding()
        Box(
          Modifier.fillMaxSize().drawWithCache {
            val fadeHeight = (upgradeBottomInset + actionClearance + 24.dp).toPx().coerceAtMost(size.height)
            val start = size.height - fadeHeight
            val fade = Brush.verticalGradient(
              listOf(surface.copy(alpha = 0f), surface.copy(alpha = 0.6f), surface),
              startY = start,
              endY = size.height,
            )
            onDrawBehind {
              if (fadeHeight > 0f) drawRect(fade, topLeft = Offset(0f, start), size = Size(size.width, fadeHeight))
            }
          },
        )
      }
      if (activeScrollable) {
        VerticalScrollBar(
          adapter = rememberScrollBarAdapter(activeScroll),
          modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().testTag("release-notes.scrollbar"),
          trackPadding = PaddingValues(top = topPadding, bottom = bottomPadding),
          topAppBarScrollBehavior = activeBehavior,
        )
      }
      if (onCheckUpdates != null) {
        AppUpdateSheet(
          show = showUpdateSheet,
          updateState = updateState,
          onDismiss = { showUpdateSheet = false },
          onRecheck = onCheckUpdates,
        )
      }
    }
  }
}

@Composable
private fun ReleaseNotesGuideCard(onOpenGuide: () -> Unit) {
  val guidePress = rememberOs4PressSource()
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = stringResource(R.string.setup_title),
      summary = stringResource(R.string.setup_replay_summary),
      onClick = onOpenGuide,
      interactionSource = guidePress,
      insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
      startAction = {
        Os4IconBadge(
          icon = MiuixIcons.Symbol.UsageHelp.toCachedImageVector(),
          tint = Os4BadgePalette.Blue,
          size = 30.dp,
          cornerRadius = 9.dp,
          iconSize = 16.dp,
        )
      },
      endActions = { Os4TrailingChevron() },
      modifier = Modifier.glassPress(guidePress).testTag("release-notes.guide"),
    )
  }
}

@Composable
private fun ReleaseNotesEmptyCard(onlyUnread: Boolean) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = if (onlyUnread) os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  else MiuixTheme.colorScheme.onSurfaceSecondary
  Card(Modifier.fillMaxWidth().testTag("release-notes.empty"), insideMargin = PaddingValues(0.dp)) {
    Column(
      Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 28.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Box(
        Modifier.size(44.dp).clip(CircleShape).background(accent.copy(alpha = if (dark) 0.18f else 0.12f)),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          if (onlyUnread) MiuixIcons.Symbol.Ok.toCachedImageVector() else MiuixIcons.Symbol.Info.toCachedImageVector(),
          contentDescription = null,
          tint = accent,
          modifier = Modifier.size(22.dp),
        )
      }
      Text(
        stringResource(if (onlyUnread) R.string.release_notes_ui_no_unread else R.string.release_notes_ui_empty),
        style = MiuixTheme.textStyles.body2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
        textAlign = TextAlign.Center,
      )
    }
  }
}

@Composable
private fun ReleaseNotesCard(
  release: ReleaseNote,
  current: Boolean,
  expanded: Boolean,
  highlighted: Boolean,
  onToggle: () -> Unit,
  onRead: () -> Unit,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val readablePrimary = os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val date = remember(release.committedAt) {
    release.committedAt?.let { timestamp ->
      runCatching {
        // Keep the target commit's own calendar date; the tag creation date is unrelated.
        OffsetDateTime.parse(timestamp).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)
      }.getOrNull()
    }
  }
  val intro = if (release.introduction == 0) "" else stringResource(release.introduction)
  val fallbackPreview = if (intro.isBlank() && release.changes != 0) {
    stringArrayResource(release.changes).firstOrNull()?.substringBefore('\n').orEmpty()
  } else ""
  val collapsedPreview = intro.ifBlank { fallbackPreview }
  val emphasizedCard = highlighted || current
  Card(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("release-notes.release.${release.version}")
      .then(
        if (emphasizedCard) {
          Modifier.squircleBorder(
            width = 0.75.dp,
            color = readablePrimary.copy(alpha = if (dark) 0.30f else 0.24f),
            cornerRadius = CardDefaults.CornerRadius,
          )
        } else Modifier,
      ),
    insideMargin = PaddingValues(0.dp),
  ) {
    Os4DisclosureHeader(
      title = release.version,
      summary = null,
      expanded = expanded,
      actionLabel = stringResource(
        if (expanded) R.string.release_notes_ui_collapse else R.string.release_notes_ui_expand,
        release.version,
      ),
      stateLabel = stringResource(
        if (expanded) R.string.release_notes_ui_expanded else R.string.release_notes_ui_collapsed,
      ),
      onToggle = onToggle,
      modifier = Modifier.testTag("release-notes.toggle.${release.version}").semantics { heading() },
      titleContent = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              release.version,
              style = MiuixTheme.textStyles.headline1,
              fontWeight = FontWeight.SemiBold,
              modifier = Modifier.testTag("release-notes.version.${release.version}"),
            )
            if (release.committedAt != null) {
              MetadataPill(
                date ?: stringResource(R.string.release_notes_ui_date_unavailable),
                MiuixTheme.colorScheme.onSurfaceSecondary,
                Modifier.testTag("release-notes.date.${release.version}"),
                compact = true,
              )
            }
            if (current) {
              MetadataPill(
                stringResource(R.string.release_notes_ui_current),
                if (highlighted) Os4BadgePalette.Blue else readablePrimary,
                Modifier.testTag("release-notes.current.${release.version}"),
                compact = true,
              )
            }
            if (highlighted) {
              MetadataPill(
                stringResource(R.string.release_notes_ui_unread),
                readablePrimary,
                compact = true,
              )
            }
          }
          Os4AnimatedVisibility(!expanded && collapsedPreview.isNotBlank()) {
            Text(
              text = collapsedPreview,
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
              modifier = Modifier.testTag("release-notes.summary.${release.version}"),
            )
          }
        }
      },
    )
    Os4DisclosureContent(expanded) {
      HorizontalDivider(
        Modifier.padding(horizontal = 16.dp),
        color = os4SubtleBorderColor(alphaLight = 0.09f, alphaDark = 0.10f),
      )
      ReleaseNotesBody(release = release, intro = intro, hasFooterAction = highlighted)
      Os4AnimatedVisibility(highlighted) {
        Row(
          Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 14.dp),
          horizontalArrangement = Arrangement.End,
        ) {
          TextButton(
            text = stringResource(R.string.release_notes_ui_mark_read),
            onClick = onRead,
            modifier = Modifier.testTag("release-notes.read.${release.version}"),
          )
        }
      }
    }
  }
}

@Composable
private fun ReleaseNotesBody(
  release: ReleaseNote,
  intro: String,
  hasFooterAction: Boolean,
) {
  val changes = if (release.changes == 0) emptyList() else stringArrayResource(release.changes).toList()
  val footnote = if (release.footnote == 0) "" else stringResource(release.footnote)
  val changesMarkdown = remember(changes) {
    buildString {
      changes.forEachIndexed { index, change ->
        val title = change.substringBefore('\n')
        val body = change.substringAfter('\n', "")
        val item = if (body.isBlank()) change else "**$title**\n\n$body"
        append("${index + 1}. ").append(item.replace("\n", "\n    ")).append("\n\n")
      }
    }.trim()
  }
  Column(
    Modifier.fillMaxWidth()
      .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (hasFooterAction) 10.dp else 16.dp)
      .testTag("release-notes.body.${release.version}"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (intro.isNotBlank()) {
      ReleaseNotesMarkdown(intro)
    }
    if (changes.isNotEmpty()) {
      if (intro.isNotBlank()) {
        Row(
          Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          MetadataPill(
            label = stringResource(R.string.release_notes_ui_change_count, changes.size),
            color = MiuixTheme.colorScheme.onSurfaceSecondary,
            compact = true,
          )
          HorizontalDivider(
            Modifier.weight(1f),
            color = os4SubtleBorderColor(alphaLight = 0.08f, alphaDark = 0.09f),
          )
        }
      }
      ReleaseNotesMarkdown(changesMarkdown)
    }
    if (footnote.isNotBlank()) {
      ReleaseNotesFootnoteCallout(
        footnote = footnote,
        recommendSystemRestart = release.recommendSystemRestart,
      )
    }
  }
}

@Composable
private fun ReleaseNotesFootnoteCallout(
  footnote: String,
  recommendSystemRestart: Boolean,
) {
  val dark = LocalKeiHomeDarkTheme.current
  val accent = if (recommendSystemRestart) Os4BadgePalette.Warning
  else os4ReadableAccent(MiuixTheme.colorScheme.primary, dark)
  val fill = if (recommendSystemRestart) {
    accent.copy(alpha = if (dark) 0.13f else 0.09f)
  } else {
    os4InsetSurfaceColor()
  }
  val borderColor = if (recommendSystemRestart) {
    accent.copy(alpha = if (dark) 0.24f else 0.22f)
  } else {
    os4SubtleBorderColor(alphaLight = 0.08f, alphaDark = 0.10f)
  }
  val label = stringResource(
    if (recommendSystemRestart) R.string.release_notes_ui_restart_notice
    else R.string.release_notes_ui_update_notice,
  )
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .squircleBackground(fill, 12.dp)
      .squircleBorder(0.5.dp, borderColor, 12.dp)
      .drawBehind {
        val stripeWidth = 3.dp.toPx()
        val hInset = 10.dp.toPx()
        val vInset = 10.dp.toPx()
        val barHeight = (size.height - vInset * 2f).coerceAtLeast(0f)
        val x = if (layoutDirection == LayoutDirection.Rtl) size.width - hInset - stripeWidth else hInset
        drawRoundRect(
          color = accent.copy(alpha = if (dark) 0.85f else 0.78f),
          topLeft = Offset(x, vInset),
          size = Size(stripeWidth, barHeight),
          cornerRadius = CornerRadius(stripeWidth / 2f, stripeWidth / 2f),
        )
      }
      .padding(start = 22.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Icon(
        imageVector = MiuixIcons.Symbol.Info.toCachedImageVector(),
        contentDescription = null,
        modifier = Modifier.size(14.dp),
        tint = accent,
      )
      Text(
        text = label,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.SemiBold,
        color = accent,
      )
    }
    ReleaseNotesMarkdown(footnote, muted = true)
  }
}
