package os.kei.hyper.home.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.perfect.PerfectIconRepository
import os.kei.hyper.home.iconpack.perfect.PerfectSystemFallback
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.Os4TitleInfoButton
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.perfect.ObservePerfectResources
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun systemFallbackName(style: SystemIconFallback, completion: Boolean = false): String = when (style) {
  SystemIconFallback.DEFAULT -> stringResource(R.string.system_fallback_default)
  SystemIconFallback.CLASSIC -> stringResource(R.string.system_fallback_classic)
  SystemIconFallback.BOUNDLESS -> stringResource(R.string.system_fallback_boundless)
  else -> stringResource(if (completion) R.string.perfect_completion_style
    else R.string.system_fallback_perfect, requireNotNull(style.perfectStyle))
}

internal fun nativeSystemFallbackChoices(
  bundled: List<SystemIconFallback>,
  selected: SystemIconFallback,
): List<SystemIconFallback> = (bundled + selected).filterNot { it.isPerfect }.distinct()
  .ifEmpty { listOf(SystemIconFallback.DEFAULT) }

internal fun perfectCompletionStyles(
  downloadedStyles: List<String>,
  selected: SystemIconFallback? = null,
): List<SystemIconFallback> = buildList {
  val downloaded = downloadedStyles.mapNotNull {
    runCatching { SystemIconFallback.perfect(it) }.getOrNull()
  }.distinct()
  val hyperOs4 = SystemIconFallback.perfect(SystemIconFallback.DEFAULT_PERFECT_STYLE)
  if (hyperOs4 in downloaded) add(hyperOs4)
  addAll(downloaded)
  // A deleted resource must not hide the saved intent.
  selected?.takeIf { it.isPerfect }?.let(::add)
}.distinct()

internal fun perfectCompletionChoice(
  selected: SystemIconFallback,
  savedStyle: String,
  downloadedStyles: List<String>,
  requested: SystemIconFallback? = null,
): SystemIconFallback? {
  val downloaded = perfectCompletionStyles(downloadedStyles)
  // An explicit style change must never substitute another style when its resource is missing.
  if (requested != null) return requested.takeIf { it.isPerfect && it in downloaded }
  val saved = runCatching { SystemIconFallback.perfect(savedStyle) }.getOrNull()
  val recommended = SystemIconFallback.perfect(SystemIconFallback.DEFAULT_PERFECT_STYLE)
  return listOfNotNull(selected.takeIf { it.isPerfect }, saved, recommended)
    .firstOrNull { it in downloaded } ?: downloaded.firstOrNull()
}

@Composable
internal fun PerfectCompletionPreferences(
  bundled: List<SystemIconFallback>,
  selected: SystemIconFallback,
  nativeSelected: SystemIconFallback,
  savedStyle: String,
  downloadedStyles: List<String>,
  enabled: Boolean,
  onSelectNative: (SystemIconFallback) -> Unit,
  onSelectPerfect: (String?) -> Unit,
  readDownloadedStyles: suspend () -> List<String>,
  verifyStyle: suspend (String) -> Unit,
  onOpenPerfectIcons: (() -> Unit)?,
) {
  val scope = rememberCoroutineScope()
  val currentSelected by rememberUpdatedState(selected)
  val currentSavedStyle by rememberUpdatedState(savedStyle)
  val currentOnSelectPerfect by rememberUpdatedState(onSelectPerfect)
  var checking by remember { mutableStateOf(false) }
  var showResourcesRequired by remember { mutableStateOf(false) }
  // A fresh event read takes precedence until the controller publishes its next local catalog.
  var checkedStyles by remember(downloadedStyles) { mutableStateOf<List<String>?>(null) }
  LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checkedStyles = null }
  val localStyles = checkedStyles ?: downloadedStyles
  val nativeChoices = nativeSystemFallbackChoices(bundled, nativeSelected)
  val perfectChoices = perfectCompletionStyles(localStyles, selected)
  val displayedPerfect = selected.takeIf { it.isPerfect }
    ?: perfectCompletionChoice(selected, savedStyle, localStyles)
  val resourcesAvailable = displayedPerfect?.perfectStyle?.let { it in localStyles } == true
  val selectPerfect: (SystemIconFallback?) -> Unit = { requested ->
    if (enabled && !checking) {
      checking = true
      scope.launch {
        try {
          val freshStyles = withContext(Dispatchers.IO) { readDownloadedStyles() }
          checkedStyles = freshStyles
          val choice = perfectCompletionChoice(currentSelected, currentSavedStyle, freshStyles, requested)
          if (choice != null) {
            val style = requireNotNull(choice.perfectStyle)
            try {
              withContext(Dispatchers.IO) { verifyStyle(style) }
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (failure: Exception) {
              checkedStyles = freshStyles.filterNot { it == style }
              throw failure
            }
            currentOnSelectPerfect(style)
          } else showResourcesRequired = true
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          showResourcesRequired = true
        } finally {
          checking = false
        }
      }
    }
  }

  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column(Modifier.fillMaxWidth()) {
      Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          stringResource(R.string.icon_fallback_mode_title),
          style = MiuixTheme.textStyles.body1,
          fontWeight = FontWeight.Medium,
        )
        Os4TitleInfoButton(
          title = stringResource(R.string.icon_fallback_mode_title),
          explanation = stringResource(R.string.perfect_completion_summary) + "\n\n" +
            stringResource(R.string.system_fallback_summary),
        )
      }
      Os4ViewTabs(
        items = listOf(
          stringResource(R.string.icon_fallback_mode_native),
          stringResource(R.string.icon_fallback_mode_perfect),
        ),
        selectedIndex = if (selected.isPerfect) 1 else 0,
        onSelect = { index ->
          if (!enabled || checking) return@Os4ViewTabs
          if (index == 1) {
            if (!selected.isPerfect) selectPerfect(null)
          } else {
            if (selected.isPerfect) onSelectPerfect(null)
          }
        },
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp)
          .testTag("icon-packs.perfect-completion"),
      )
      AnimatedContent(
        targetState = selected.isPerfect,
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        label = "fallback-primary-mode",
      ) { isPerfectMode ->
        Column(Modifier.fillMaxWidth()) {
          if (!isPerfectMode) {
            OverlaySpinnerPreference(
              title = stringResource(R.string.system_fallback_title),
              summary = stringResource(R.string.icon_fallback_system_compact_summary),
              items = nativeChoices.map { DropdownItem(text = systemFallbackName(it)) },
              selectedIndex = nativeChoices.indexOf(nativeSelected).coerceAtLeast(0),
              onSelectedIndexChange = { index ->
                nativeChoices.getOrNull(index)?.let(onSelectNative)
              },
              enabled = enabled && !checking,
              modifier = Modifier.testTag("icon-packs.system-fallback"),
            )
            if (perfectChoices.isNotEmpty() || onOpenPerfectIcons != null) {
              Os4InsetDivider()
              Os4NavigationRow(
                title = stringResource(
                  if (localStyles.isNotEmpty()) R.string.system_fallback_perfect_source_title
                  else R.string.system_fallback_perfect_download_title,
                ),
                summary = stringResource(R.string.icon_fallback_perfect_compact_summary),
                icon = MiuixIcons.Symbol.Theme.toCachedImageVector(),
                tint = Os4BadgePalette.Pink,
                badgeText = if (localStyles.isNotEmpty()) {
                  stringResource(R.string.icon_fallback_perfect_count, localStyles.size)
                } else stringResource(R.string.icon_fallback_perfect_get),
                enabled = onOpenPerfectIcons != null && !checking,
                modifier = Modifier.testTag("icon-packs.perfect-fallback-resources"),
                onClick = { onOpenPerfectIcons?.invoke() },
              )
            }
          } else {
            OverlaySpinnerPreference(
              title = stringResource(R.string.perfect_completion_choices_title),
              summary = stringResource(R.string.icon_fallback_perfect_compact_summary),
              items = perfectChoices.map { DropdownItem(text = requireNotNull(it.perfectStyle)) }
                .ifEmpty { listOf(DropdownItem(text = stringResource(R.string.perfect_completion_no_styles))) },
              selectedIndex = perfectChoices.indexOf(displayedPerfect).coerceAtLeast(0),
              onSelectedIndexChange = { index -> perfectChoices.getOrNull(index)?.let(selectPerfect) },
              enabled = enabled && !checking && perfectChoices.isNotEmpty(),
              modifier = Modifier.testTag("icon-packs.perfect-completion-style"),
            )
            Os4AnimatedVisibility(selected.perfectStyle !in localStyles) {
              Text(
                stringResource(
                  R.string.system_fallback_perfect_unavailable,
                  systemFallbackName(selected, completion = true),
                ),
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 10.dp)
                  .testTag("icon-packs.system-fallback-unavailable"),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.error,
              )
            }
            Os4InsetDivider()
            Os4NavigationRow(
              title = stringResource(
                if (resourcesAvailable) R.string.system_fallback_perfect_source_title
                else R.string.system_fallback_perfect_download_title,
              ),
              summary = stringResource(R.string.perfect_completion_choices_summary),
              icon = MiuixIcons.Symbol.Theme.toCachedImageVector(),
              tint = Os4BadgePalette.Pink,
              badgeText = if (localStyles.isNotEmpty()) {
                stringResource(R.string.icon_fallback_perfect_count, localStyles.size)
              } else stringResource(R.string.icon_fallback_perfect_get),
              enabled = onOpenPerfectIcons != null && !checking,
              modifier = Modifier.testTag("icon-packs.perfect-fallback-resources"),
              onClick = { onOpenPerfectIcons?.invoke() },
            )
          }
        }
      }
    }
  }

  Os4ActionDialog(
    show = showResourcesRequired,
    onDismissRequest = { showResourcesRequired = false },
    title = stringResource(R.string.perfect_completion_resources_required_title),
    summary = stringResource(R.string.perfect_completion_resources_required_summary),
    actions = listOf(
      Os4DialogAction(
        stringResource(R.string.perfect_completion_resources_later),
        { showResourcesRequired = false },
        tag = "perfect.completion.cancel",
      ),
      Os4DialogAction(
        stringResource(R.string.perfect_completion_manage_resources),
        {
          showResourcesRequired = false
          onOpenPerfectIcons?.invoke()
        },
        role = GlassDialogButtonRole.Primary,
        enabled = onOpenPerfectIcons != null,
        tag = "perfect.completion.manage-resources",
      ),
    ),
  )
}

@Composable
internal fun IconFallbackSettingsContent(
  model: HomeViewModel,
  onOpenPerfectIcons: ((String) -> Unit)? = null,
) {
  BoxWithConstraints(Modifier.fillMaxWidth()) {
    val wide = maxWidth >= 680.dp
    if (wide) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Column(Modifier.weight(0.42f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          IconFallbackOrderCard(model, expandedInline = true)
        }
        Column(Modifier.weight(0.58f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
          SystemIconFallbackCard(model, onOpenPerfectIcons = onOpenPerfectIcons)
        }
      }
    } else {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        IconFallbackOrderCard(model, expandedInline = false)
        SystemIconFallbackCard(model, onOpenPerfectIcons = onOpenPerfectIcons)
      }
    }
  }
}

@Composable
internal fun SystemIconFallbackCard(model: HomeViewModel, onOpenPerfectIcons: ((String) -> Unit)? = null) {
  val context = LocalContext.current.applicationContext
  val repository = remember(context) { PerfectIconRepository.shared(context) }
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val state by model.iconPacks.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val perfect by model.perfectPacks.state.collectAsStateWithLifecycle()
  ObservePerfectResources(model.perfectPacks)
  LaunchedEffect(model, perfect.clearingCache) {
    if (!perfect.clearingCache) model.perfectPacks.load()
  }
  val downloadedStyles = perfect.catalog?.downloadedStyles.orEmpty()
  val missingResources = !preferences.systemIconFallback.isPerfect &&
    preferences.systemIconFallback !in model.preferences.systemIconFallbackChoices
  val pack = model.currentFallbackSource(runtime.report?.iconTheme, state, preferences.colorOsComponents)
  val isCurrentColorOs = pack?.colorOsProfile != null
  val busy = state.nativeImporting != null
  val importedResult = state.nativeResult?.takeIf {
    it.imported && it.convertedReady != false && pack != null &&
      it.sourceId == preferences.systemIconFallback.sourceId(pack.id)
  }

  Column(Modifier.fillMaxWidth().os4ContentSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
    PerfectCompletionPreferences(
      bundled = model.preferences.systemIconFallbackChoices,
      selected = preferences.systemIconFallback,
      nativeSelected = preferences.nativeSystemIconFallback,
      savedStyle = preferences.perfectIconCompletionStyle,
      downloadedStyles = downloadedStyles,
      enabled = !busy && !perfect.clearingCache && !perfect.deletingResources,
      onSelectNative = model::setSystemIconFallback,
      onSelectPerfect = model::setPerfectIconCompletion,
      readDownloadedStyles = {
        repository.catalog(refresh = false)?.downloadedStyles.orEmpty().also {
          model.perfectPacks.refreshLocal()
        }
      },
      verifyStyle = { style -> PerfectSystemFallback.open(context, style).use { it.validate() } },
      onOpenPerfectIcons = onOpenPerfectIcons?.let { open -> { open("perfect-sources") } },
    )

    Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.coloros_other_packs_title),
        summary = stringResource(
          if (isCurrentColorOs) R.string.icon_fallback_coloros_builtin_summary
          else R.string.icon_fallback_coloros_compact_summary,
        ),
        explanation = stringResource(R.string.coloros_other_packs_summary),
        checked = preferences.colorOsForOtherPacks,
        enabled = !busy,
        onCheckedChange = model.preferences::setColorOsForOtherPacks,
        tag = "icon-packs.coloros-fallback",
      )
      Os4AnimatedVisibility(isCurrentColorOs) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp)) {
          MetadataPill(
            stringResource(R.string.icon_fallback_coloros_builtin_badge),
            Os4BadgePalette.Orange,
          )
        }
      }
    }

    val needsSourceNotice = pack == null && !state.loading && state.scanned &&
      runtime.report?.iconTheme?.source == os.kei.hyper.home.status.SystemIconThemeReport.Source.THEME
    val hasFeedbackCard = (missingResources && !perfect.loading) || needsSourceNotice || importedResult != null
    Os4AnimatedVisibility(hasFeedbackCard) {
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Os4AnimatedVisibility(missingResources && !perfect.loading) {
            Text(
              stringResource(
                R.string.system_fallback_resources_unavailable,
                systemFallbackName(preferences.systemIconFallback),
              ),
              modifier = Modifier.testTag("icon-packs.system-fallback-unavailable"),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.error,
            )
          }
          Os4AnimatedVisibility(needsSourceNotice) {
            Text(
              stringResource(R.string.system_fallback_source_needed),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
          Os4AnimatedVisibility(importedResult != null) {
            importedResult?.let { imported ->
              NativeThemeLink(
                imported, preferences.autoApplyIconPack, enabled = !busy,
                manualFallback = preferences.manualThemeFallback,
              )
            }
          }
        }
      }
    }
  }
}
