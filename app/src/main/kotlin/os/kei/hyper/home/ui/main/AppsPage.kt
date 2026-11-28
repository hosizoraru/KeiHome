package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.iconpack.CustomIconSelection
import os.kei.hyper.home.iconpack.CustomIconStore
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.Help
import top.yukonga.miuix.kmp.icon.glass.Ok
import top.yukonga.miuix.kmp.icon.glass.Theme
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.squircle.squircleBorder
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class AppsPreviewConfigKey(val densityDpi: Int, val locales: String)

private enum class PreviewWellTone { LIGHT, DARK }

private data class AppsOverviewStats(
  val coveredCount: Int,
  val nightCount: Int,
  val monetCount: Int,
  val originalCount: Int,
)

private val defaultAdaptiveIconMaskPath by lazy {
  AdaptiveIconDrawable(ColorDrawable(android.graphics.Color.WHITE), null).apply {
    setBounds(0, 0, 100, 100)
  }.iconMask.asComposePath()
}

@Composable
internal fun AppsPage(
  model: HomeViewModel,
  listState: LazyListState,
  padding: PaddingValues,
  modifier: Modifier,
  browser: AppsBrowserUi,
  scrollBehavior: ScrollBehavior,
) {
  val context = LocalContext.current
  val scan = browser.scan
  val source = browser.source
  val monet by model.monet.collectAsStateWithLifecycle()
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val options by model.browserOptions.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val sourceLoading by model.browserSourceLoading.collectAsStateWithLifecycle()
  val display = browser.display
  val inspection = rememberAppsInspectionState(source?.revision, display)
  val visible = browser.visibleRows
  val rowAlpha by animateFloatAsState(if (display.rebuilding) 0.72f else 1f, tween(160), label = "apps.filter")
  var previousOrigin by remember { mutableIntStateOf(browser.origin) }
  LaunchedEffect(browser.origin) {
    if (previousOrigin != browser.origin) {
      listState.requestScrollToItem(0)
      previousOrigin = browser.origin
    }
  }
  val customIdentity = source?.generation?.customIconIdentity
  val customRevision by CustomIconStore.revision.collectAsStateWithLifecycle()
  val storeCustomSelections by produceState<List<CustomIconSelection>>(emptyList(), customRevision) {
    value = withContext(Dispatchers.IO) {
      runCatching { CustomIconStore.selections(context) }.getOrDefault(emptyList())
    }
  }
  val customSelections = remember(customIdentity, storeCustomSelections) {
    if (customIdentity == null) emptyMap()
    else {
      val snapshot = os.kei.hyper.home.iconpack.CustomIconSnapshot(storeCustomSelections, emptyMap())
      if (snapshot.identity == customIdentity) storeCustomSelections.associateBy { it.packageName }
      else emptyMap()
    }
  }
  var preserveConflictPkg by rememberSaveable { mutableStateOf<String?>(null) }
  var showPreserveConflict by rememberSaveable { mutableStateOf(false) }
  val colors = remember(monet.snapshot?.activePalette, monet.snapshot?.customization,
    monet.snapshot?.customizationActive) { previewColors(monet.snapshot) }
  val localConfig = LocalConfiguration.current
  val configKey = remember(localConfig.densityDpi, localConfig.locales) {
    AppsPreviewConfigKey(localConfig.densityDpi, localConfig.locales.toLanguageTags())
  }
  val showOriginBadge = browser.origin == 0
  val stats = remember(visible) {
    var covered = 0; var night = 0; var monetCount = 0; var original = 0
    for (row in visible) {
      if (row.covered) covered++ else original++
      if (row.app.nightMode == IconCapabilityStatus.DETECTED) night++
      if (row.app.monochrome == IconCapabilityStatus.DETECTED) monetCount++
    }
    AppsOverviewStats(covered, night, monetCount, original)
  }

  Os4LazyColumn(state = listState, modifier = modifier, contentPadding = padding,
    verticalArrangement = Arrangement.spacedBy(8.dp), topAppBarScrollBehavior = scrollBehavior) {
    item(key = "search", contentType = "search") {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Os4SearchField(query = browser.query, onQueryChange = browser.onQueryChange,
          modifier = Modifier.fillMaxWidth(), label = stringResource(R.string.search_apps),
          searching = browser.search.showProgress)
        LocalSearchError(browser.search)
        RefreshFeedback(model, 1)
        AppsSourceOverviewCard(
          source = source,
          syncing = scan.loading || display.loading || framework.checking || sourceLoading,
          shownCount = visible.size,
          totalCount = display.total,
          stats = stats,
          options = options,
          onUpdateOptions = model::updateBrowserOptions,
          onRetrySync = { model.refresh(1) },
        )
      }
    }
    if (((display.loading && !display.hasSnapshot && browser.search.error == null) || scan.loading) &&
      visible.isEmpty()) item(key = "loading", contentType = "message") {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(size = 18.dp, strokeWidth = 2.dp)
          Text(stringResource(R.string.browser_loading), style = MiuixTheme.textStyles.body2)
        }
      }
    }
    scan.error?.let { error -> item(key = "error", contentType = "message") {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
          Text(stringResource(R.string.scan_failed, error.ifEmpty { stringResource(R.string.unknown_error) }),
            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
          TextButton(stringResource(R.string.refresh), onClick = { model.refresh(1) })
        }
      }
    } }
    if (!display.loading && visible.isEmpty() && !scan.loading) item(key = "empty", contentType = "message") {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
        Text(stringResource(R.string.no_matching_apps), style = MiuixTheme.textStyles.body1)
      }
    }
    items(visible, key = { it.key }, contentType = { "application" }) { row ->
      val provenance = remember(row, source?.revision, customSelections[row.app.packageName],
        preferences.staticAppearanceIcons) {
        resolveAppIconProvenance(
          row = row,
          source = source,
          customSelection = customSelections[row.app.packageName],
          staticAppearanceEnabled = preferences.staticAppearanceIcons,
        )
      }
      AppCapabilityCard(row.app, model.previews, scan.previewGeneration, configKey.toString(), colors,
        preferences.showIconPreviews, row, source, model,
        showOriginBadge = showOriginBadge,
        provenance = provenance,
        onInspect = { inspection.open(row) },
        modifier = Modifier.animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(120), placementSpec = null)
          .graphicsLayer { alpha = rowAlpha })
    }
  }
  inspection.row?.let { focused ->
    androidx.compose.runtime.key(focused.key) {
      val previews by produceState<AppIconPreviews?>(null, focused, scan.previewGeneration, configKey, source?.revision) {
        value = browserPreview(model, focused, source)
      }
      val provenance = remember(focused, source?.revision, customSelections[focused.app.packageName],
        preferences.staticAppearanceIcons) {
        resolveAppIconProvenance(
          row = focused,
          source = source,
          customSelection = customSelections[focused.app.packageName],
          staticAppearanceEnabled = preferences.staticAppearanceIcons,
        )
      }
      val preservedPreference = focused.app.packageName in preferences.preservedIconPackages
      AppIconDetailSheet(
        row = focused,
        show = inspection.show,
        onDismissRequest = inspection.dismiss,
        onDismissFinished = inspection.dismissFinished,
        previews = previews,
        colors = colors,
        source = source,
        provenance = provenance,
        activePackTitle = source?.pack?.displayName,
        isPreservedPreference = preservedPreference,
        onTogglePreserveOriginal = {
          val pkg = focused.app.packageName
          val current = model.preferences.state.value.preservedIconPackages
          if (pkg !in current && storeCustomSelections.any { it.packageName == pkg }) {
            preserveConflictPkg = pkg
            showPreserveConflict = true
          } else {
            model.setPreservedIconPackages(if (pkg in current) current - pkg else current + pkg)
          }
        },
      )
    }
  }
  os.kei.hyper.home.ui.components.Os4DetailsSheet(
    show = showPreserveConflict && preserveConflictPkg != null,
    onDismissRequest = { showPreserveConflict = false },
    onDismissFinished = { if (!showPreserveConflict) preserveConflictPkg = null },
    title = stringResource(R.string.custom_icons_conflict_title),
    summary = stringResource(R.string.custom_icons_conflict_custom),
  ) {
    os.kei.hyper.home.ui.components.Os4DialogButton(
      text = stringResource(R.string.custom_icons_conflict_preserve_action),
      onClick = {
        preserveConflictPkg?.let { model.customIcons.remove(it, preserveOriginal = true) }
        showPreserveConflict = false
      },
      role = top.yukonga.miuix.kmp.glass.GlassDialogButtonRole.Primary,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

@Composable
private fun AppsSourceOverviewCard(
  source: IconBrowserSource?,
  syncing: Boolean,
  shownCount: Int,
  totalCount: Int,
  stats: AppsOverviewStats,
  options: IconBrowserOptions,
  onUpdateOptions: (IconBrowserOptions) -> Unit,
  onRetrySync: () -> Unit,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
    if (source == null) {
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (syncing) {
          CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp)
        } else {
          Icon(MiuixIcons.Glass.Theme, null, Modifier.size(16.dp),
            tint = MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        Text(
          stringResource(if (syncing) R.string.browser_source_syncing else R.string.browser_source_unavailable),
          modifier = Modifier.weight(1f),
          style = MiuixTheme.textStyles.footnote1,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (!syncing) {
          Text(
            stringResource(R.string.refresh),
            modifier = Modifier
              .clip(CircleShape)
              .background(MiuixTheme.colorScheme.primary.copy(alpha = if (darkTheme) 0.18f else 0.12f))
              .clickable(onClick = onRetrySync)
              .padding(horizontal = 10.dp, vertical = 4.dp),
            style = MiuixTheme.textStyles.footnote2.copy(fontWeight = FontWeight.Medium),
            color = MiuixTheme.colorScheme.primary,
          )
        }
      }
    } else {
      Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(MiuixIcons.Glass.Theme, null, Modifier.size(15.dp), tint = MiuixTheme.colorScheme.primary)
          Text(
            source.pack.displayName,
            modifier = Modifier.weight(1f),
            style = MiuixTheme.textStyles.footnote1.copy(fontWeight = FontWeight.SemiBold),
            color = MiuixTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (totalCount > 0) {
            Text(
              stringResource(R.string.browser_count_compact, shownCount, totalCount),
              style = MiuixTheme.textStyles.footnote2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
          }
        }
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val greenAccent = colorResource(
            if (darkTheme) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent,
          )
          val amberAccent = colorResource(
            if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent,
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_covered, stats.coveredCount),
            selected = options.coverage == 1,
            accent = MiuixTheme.colorScheme.primary,
            onClick = { onUpdateOptions(options.copy(coverage = if (options.coverage == 1) 0 else 1)) },
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_night, stats.nightCount),
            selected = options.support == 1,
            accent = greenAccent,
            onClick = { onUpdateOptions(options.copy(support = if (options.support == 1) 0 else 1)) },
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_monet, stats.monetCount),
            selected = options.support == 2,
            accent = MiuixTheme.colorScheme.primary,
            onClick = { onUpdateOptions(options.copy(support = if (options.support == 2) 0 else 2)) },
          )
          OverviewFilterChip(
            label = stringResource(R.string.browser_quick_original, stats.originalCount),
            selected = options.coverage == 2,
            accent = amberAccent,
            onClick = { onUpdateOptions(options.copy(coverage = if (options.coverage == 2) 0 else 2)) },
          )
        }
      }
    }
  }
}

@Composable
private fun OverviewFilterChip(
  label: String,
  selected: Boolean,
  accent: Color,
  onClick: () -> Unit,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  val readableAccent = os.kei.hyper.home.ui.components.os4ReadableAccent(accent, darkTheme)
  val bg = when {
    selected -> readableAccent.copy(alpha = if (darkTheme) 0.26f else 0.12f)
    darkTheme -> MiuixTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    else -> readableAccent.copy(alpha = 0.07f)
  }
  val contentColor = when {
    selected -> readableAccent
    darkTheme -> MiuixTheme.colorScheme.onSurfaceSecondary
    else -> readableAccent.copy(alpha = 0.88f)
  }
  val borderMod = when {
    selected -> Modifier.border(1.dp, readableAccent.copy(alpha = if (darkTheme) 0.48f else 0.36f), CircleShape)
    !darkTheme -> Modifier.border(0.5.dp, readableAccent.copy(alpha = 0.16f), CircleShape)
    else -> Modifier
  }
  Box(
    modifier = Modifier
      .clip(CircleShape)
      .background(bg)
      .then(borderMod)
      .clickable(onClick = onClick)
      .padding(horizontal = 9.dp, vertical = 4.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      label,
      style = MiuixTheme.textStyles.footnote2.copy(
        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      ),
      color = contentColor,
      maxLines = 1,
      softWrap = false,
    )
  }
}

internal class AppsInspectionUi(
  val row: IconBrowserRow?,
  val show: Boolean,
  val open: (IconBrowserRow) -> Unit,
  val dismiss: () -> Unit,
  val dismissFinished: () -> Unit,
)

@Composable
internal fun rememberAppsInspectionState(sourceRevision: String?, display: AppsBrowserDisplay): AppsInspectionUi {
  // Reset when the active source changes, before a new source can be paired with the old selection.
  var selectedKey by rememberSaveable(sourceRevision) { mutableStateOf<String?>(null) }
  var show by rememberSaveable(sourceRevision) { mutableStateOf(false) }
  val rows = display.rows
  val focused = remember(selectedKey, SnapshotIdentity(rows)) {
    selectedKey?.let { key -> rows.firstOrNull { it.key == key } }
  }
  LaunchedEffect(selectedKey, focused, display.loading) {
    if (selectedKey != null && focused == null && !display.loading) {
      selectedKey = null
      show = false
    }
  }
  return AppsInspectionUi(focused, show && focused != null,
    open = {
      if (!display.loading) {
        selectedKey = it.key
        show = true
      }
    },
    dismiss = { show = false },
    dismissFinished = { if (!show) selectedKey = null })
}

internal data class AppsBrowserResult(val request: Any, val rows: List<IconBrowserRow>, val total: Int,
  val rowsRequest: Any = request, val dataset: Any = rowsRequest,
  val originRows: List<List<IconBrowserRow>> = listOf(rows,
    rows.filter { it.installed && !it.app.systemApp }, rows.filter { it.installed && it.app.systemApp }))

internal suspend fun computeAppsBrowserMatches(request: Any, rows: List<IconBrowserRow>,
  query: String, rowsRequest: Any = request, dataset: Any = rowsRequest): AppsBrowserResult {
  val context = currentCoroutineContext()
  val matches = rows.filter {
    context.ensureActive()
    it.app.matchesQuery(query)
  }
  context.ensureActive()
  return AppsBrowserResult(request, matches, rows.size, rowsRequest, dataset)
}

/** Retain pending filters only within the same application inventory and icon source. */
internal class AppsBrowserDisplay(request: Any, result: AppsBrowserResult?, rowsRequest: Any = request,
  dataset: Any = rowsRequest) {
  private val current = result?.takeIf { it.request === request && it.rowsRequest === rowsRequest && it.dataset === dataset }
  private val usable = current ?: result?.takeIf { it.dataset === dataset }
  val loading get() = current == null
  val hasSnapshot get() = usable != null
  val rebuilding = current == null && result?.rowsRequest !== rowsRequest
  val rows get() = usable?.rows.orEmpty()
  val total get() = usable?.total ?: 0
  val showEmpty get() = current != null && current.rows.isEmpty()
  val originRows = usable?.originRows ?: listOf(emptyList(), emptyList(), emptyList())
  val counts = usable?.originRows?.map { it.size }
}

internal data class IconPreviewColors(val lightBackground: Int, val lightForeground: Int,
  val darkBackground: Int, val darkForeground: Int)

internal fun previewColors(snapshot: MonetPaletteSnapshot?): IconPreviewColors? {
  val palette = snapshot?.families?.flatMap { family ->
    family.colors.mapNotNull { color -> color.tone?.let { "${family.name}$it" to color.value } }
  }?.toMap()?.takeIf { it.isNotEmpty() } ?: return null
  val choice = snapshot.customization?.takeIf { snapshot.customizationActive }
  val light = os.kei.hyper.home.data.MonetSchemes.iconRoles(palette, dark = false, choice = choice) ?: return null
  val dark = os.kei.hyper.home.data.MonetSchemes.iconRoles(palette, dark = true, choice = choice) ?: return null
  return IconPreviewColors(light.background, light.foreground, dark.background, dark.foreground)
}

@Composable
internal fun AppCapabilityCard(
  app: InstalledIconCapability,
  repository: IconPreviewRepository,
  generation: Int,
  configuration: String,
  colors: IconPreviewColors?,
  showPreviews: Boolean,
  browser: IconBrowserRow? = null,
  source: IconBrowserSource? = null,
  model: HomeViewModel? = null,
  showOriginBadge: Boolean = true,
  provenance: AppIconProvenance? = null,
  onInspect: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val previews by produceState<AppIconPreviews?>(null, app, generation, configuration, source?.revision) {
    value = if (model != null && browser != null) browserPreview(model, browser, source) else repository.load(app)
  }
  val loading = previews == null
  val dark = LocalKeiHomeDarkTheme.current
  val effectiveProvenance = provenance ?: browser?.let { resolveAppIconProvenance(it, source) }

  Card(
    modifier = modifier.fillMaxWidth().os4Clickable(
      cornerRadius = CardDefaults.CornerRadius,
      onClickLabel = stringResource(R.string.preview_glass_inspect),
      onClick = onInspect,
    ),
    insideMargin = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val icon = previews?.let { if (dark) it.dark ?: it.light else it.light ?: it.dark }
        Crossfade(
          targetState = loading,
          modifier = Modifier.size(40.dp),
          animationSpec = tween(180),
          label = "app-card-header-icon",
        ) { isLoading ->
          if (isLoading) Os4ShimmerPlaceholder(Modifier.size(40.dp), cornerRadius = 10.dp)
          else PreviewIcon(
            icon,
            null,
            null,
            Modifier.size(40.dp).let { base ->
              if (!dark) base.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), 10.dp)
              else base
            },
            maskPathData = previews?.maskPathData,
          )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
          Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Text(
              app.label,
              modifier = Modifier.weight(1f, fill = false),
              style = MiuixTheme.textStyles.body2.copy(fontWeight = FontWeight.SemiBold),
              color = MiuixTheme.colorScheme.onSurface,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
            if (showOriginBadge && browser?.installed == true) {
              CompactTagPill(
                text = stringResource(if (app.systemApp) R.string.browser_badge_system else R.string.browser_badge_user),
                accent = if (app.systemApp) MiuixTheme.colorScheme.onSurfaceSecondary else MiuixTheme.colorScheme.primary,
              )
            }
          }
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (source != null && effectiveProvenance != null) {
              CompactTagPill(
                text = originPillLabel(effectiveProvenance),
                accent = originAccentColor(effectiveProvenance.origin, dark),
              )
              if (effectiveProvenance.resourceFormat.isNotableFormat()) {
                CompactTagPill(
                  text = resourceFormatLabel(effectiveProvenance.resourceFormat),
                  accent = MiuixTheme.colorScheme.onSurfaceSecondary,
                )
              }
            }
            CapabilityPill(
              label = stringResource(R.string.apps_night_feature),
              status = app.nightMode,
              positiveColor = colorResource(
                if (dark) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent,
              ),
              compact = true,
            )
            CapabilityPill(label = "Monet", status = app.monochrome, compact = true)
            if (browser != null && browser.installed && !app.hasLauncher) {
              CompactTagPill(
                text = stringResource(R.string.browser_badge_no_launcher),
                accent = MiuixTheme.colorScheme.onSurfaceSecondary,
              )
            }
            if (!app.personalProfile) {
              CompactTagPill(
                text = stringResource(R.string.profile_user, app.userId),
                accent = MiuixTheme.colorScheme.primary,
              )
            }
          }
        }
        Os4TrailingChevron()
      }
      if (showPreviews) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_light_short),
            contentLabel = stringResource(R.string.monet_preview_light),
            bitmap = previews?.light,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.LIGHT,
          )
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_dark_short),
            contentLabel = stringResource(R.string.monet_preview_dark),
            bitmap = previews?.dark ?: previews?.light,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.DARK,
          )
          val lightMono = previews?.lightMonochrome
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_monet_light_short),
            contentLabel = stringResource(R.string.browser_preview_monet_light),
            bitmap = if (colors != null) lightMono ?: previews?.light else null,
            foreground = colors?.lightForeground?.takeIf { lightMono != null },
            background = colors?.lightBackground?.takeIf { lightMono != null },
            backgroundMask = previews?.backgroundMask,
            maskPathData = previews?.maskPathData,
            fallbackToOriginal = previews != null && colors != null && lightMono == null,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.LIGHT,
          )
          val darkMono = previews?.darkMonochrome
          CompactPreviewSlot(
            shortLabel = stringResource(R.string.browser_slot_monet_dark_short),
            contentLabel = stringResource(R.string.browser_preview_monet_dark),
            bitmap = if (colors != null) darkMono ?: previews?.dark ?: previews?.light else null,
            foreground = colors?.darkForeground?.takeIf { darkMono != null },
            background = colors?.darkBackground?.takeIf { darkMono != null },
            backgroundMask = previews?.backgroundMask,
            maskPathData = previews?.maskPathData,
            fallbackToOriginal = previews != null && colors != null && darkMono == null,
            modifier = Modifier.weight(1f),
            loading = loading,
            wellTone = PreviewWellTone.DARK,
          )
        }
      }
    }
  }
}

private fun IconResourceFormat.isNotableFormat(): Boolean = when (this) {
  IconResourceFormat.LAYER_ANIMATING,
  IconResourceFormat.ANIMATING,
  IconResourceFormat.FANCY_MAML,
  IconResourceFormat.LAYERED_STATIC -> true
  IconResourceFormat.PALETTE_MAML,
  IconResourceFormat.DAY_NIGHT_MAML,
  IconResourceFormat.STATIC_PNG,
  IconResourceFormat.APK_NATIVE -> false
}

@Composable
private fun CompactTagPill(text: String, accent: Color) {
  MetadataPill(label = text, color = accent, compact = true)
}

@Composable
internal fun CapabilityPill(
  label: String,
  status: IconCapabilityStatus,
  positiveColor: Color? = null,
  compact: Boolean = false,
) {
  val value = stringResource(when (status) {
    IconCapabilityStatus.DETECTED -> R.string.apps_supported
    IconCapabilityStatus.NOT_DETECTED -> R.string.apps_not_provided
    IconCapabilityStatus.UNKNOWN -> R.string.status_needs_verification
  })
  val darkTheme = LocalKeiHomeDarkTheme.current
  val rawColor = when (status) {
    IconCapabilityStatus.DETECTED -> positiveColor ?: MiuixTheme.colorScheme.primary
    IconCapabilityStatus.NOT_DETECTED -> MiuixTheme.colorScheme.onSurfaceSecondary
    IconCapabilityStatus.UNKNOWN -> os.kei.hyper.home.ui.components.Os4BadgePalette.Warning
  }
  val tint = if (status == IconCapabilityStatus.NOT_DETECTED) {
    if (darkTheme) MiuixTheme.colorScheme.onSurfaceSecondary else Color(0xFF424650)
  } else {
    os.kei.hyper.home.ui.components.os4ReadableAccent(rawColor, darkTheme)
  }
  MetadataPill(
    label = label,
    color = rawColor,
    compact = compact,
    modifier = Modifier.semantics(mergeDescendants = true) { stateDescription = value },
    trailingContent = {
      when (status) {
        IconCapabilityStatus.DETECTED -> Icon(MiuixIcons.Glass.Ok, null, Modifier.size(11.dp), tint = tint)
        IconCapabilityStatus.UNKNOWN -> Icon(MiuixIcons.Glass.Help, null, Modifier.size(11.dp), tint = tint)
        IconCapabilityStatus.NOT_DETECTED -> Text("\u2014", style = MiuixTheme.textStyles.footnote2, color = tint)
      }
    },
  )
}

@Composable
private fun CompactPreviewSlot(
  shortLabel: String,
  contentLabel: String,
  bitmap: Bitmap?,
  modifier: Modifier,
  foreground: Int? = null,
  background: Int? = null,
  backgroundMask: Bitmap? = null,
  maskPathData: String? = null,
  fallbackToOriginal: Boolean = false,
  loading: Boolean = false,
  wellTone: PreviewWellTone,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  // Light slots use cool daylight slate so white squircles pop; Dark slots use an authentic dark stage.
  val wellColor = when (wellTone) {
    PreviewWellTone.LIGHT -> if (darkTheme) Color(0xFF343842) else Color(0xFFECEFF5)
    PreviewWellTone.DARK -> if (darkTheme) Color(0xFF282B33) else Color(0xFF21242D)
  }
  val wellBorder = when (wellTone) {
    PreviewWellTone.LIGHT -> if (darkTheme) Color.White.copy(alpha = 0.08f) else Color(0xFF1F2430).copy(alpha = 0.10f)
    PreviewWellTone.DARK -> if (darkTheme) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.14f)
  }
  val labelColor = when (wellTone) {
    PreviewWellTone.LIGHT -> if (darkTheme) {
      MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = if (fallbackToOriginal) 0.60f else 0.92f)
    } else {
      Color(if (fallbackToOriginal) 0xFF6B707D else 0xFF3E424D)
    }
    PreviewWellTone.DARK -> if (darkTheme) {
      MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = if (fallbackToOriginal) 0.60f else 0.92f)
    } else {
      Color(if (fallbackToOriginal) 0xFF9EA4B3 else 0xFFDCE0EA)
    }
  }
  Row(
    modifier = modifier
      .height(38.dp)
      .squircleBackground(wellColor, 11.dp)
      .squircleBorder(0.5.dp, wellBorder, 11.dp)
      .padding(horizontal = 5.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
  ) {
    Crossfade(
      targetState = loading,
      modifier = Modifier.size(26.dp),
      animationSpec = tween(180),
      label = "compact-preview-icon",
    ) { isLoading ->
      if (isLoading) Os4ShimmerPlaceholder(Modifier.size(26.dp), cornerRadius = 7.dp)
      else PreviewIcon(
        bitmap,
        foreground,
        background,
        Modifier.size(26.dp).semantics { contentDescription = contentLabel },
        backgroundMask,
        maskPathData,
      )
    }
    Text(
      shortLabel,
      style = MiuixTheme.textStyles.footnote2,
      fontWeight = FontWeight.Medium,
      color = labelColor,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Clip,
    )
  }
}

@Composable
internal fun CurrentAppearanceIcon(previews: AppIconPreviews?, monetEnabled: Boolean,
  colors: IconPreviewColors?, modifier: Modifier, placeholder: (@Composable () -> Unit)? = null) {
  val night = LocalKeiHomeDarkTheme.current
  val bitmap = previews?.let { if (night) it.dark ?: it.light else it.light }
  val mono = previews?.let { if (night) it.darkMonochrome ?: it.lightMonochrome else it.lightMonochrome }
  val palette = colors?.takeIf { monetEnabled && mono != null }
  Crossfade(
    targetState = bitmap == null && palette == null && placeholder != null,
    animationSpec = tween(220),
    label = "current-appearance-icon",
  ) { showPlaceholder ->
    if (showPlaceholder && placeholder != null) {
      placeholder()
    } else {
      PreviewIcon(if (palette != null) mono else bitmap,
        if (night) palette?.darkForeground else palette?.lightForeground,
        if (night) palette?.darkBackground else palette?.lightBackground,
        modifier, previews?.backgroundMask, previews?.maskPathData)
    }
  }
}

@Composable
internal fun PreviewIcon(bitmap: Bitmap?, foreground: Int?, background: Int?, modifier: Modifier,
  backgroundMask: Bitmap? = null, maskPathData: String? = null) {
  val maskImage = remember(backgroundMask) { backgroundMask?.asImageBitmap() }
  val image = remember(bitmap) { bitmap?.asImageBitmap() }
  val publishedShape = remember(maskPathData) {
    maskPathData?.let {
      NativeAdaptiveIconMask.fromPathData("published-preview", it)
    }?.let { mask ->
      GenericShape { size, _ ->
        addPath(mask.pathForBounds(android.graphics.Rect(0, 0, size.width.toInt(), size.height.toInt())).asComposePath())
      }
    }
  }
  val placeholder = MiuixTheme.colorScheme.surfaceVariant
  if (image != null && foreground == null) {
    Image(image, contentDescription = null,
      modifier = if (publishedShape != null) modifier.clip(publishedShape) else modifier)
  } else Canvas(if (publishedShape != null) modifier.clip(publishedShape) else modifier) {
    if (maskImage != null && background != null) drawImage(maskImage, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
      colorFilter = ColorFilter.tint(Color(background)))
    else if (publishedShape != null) drawRect(background?.let(::Color) ?: placeholder)
    else scale(size.width / 100f, size.height / 100f, pivot = Offset.Zero) {
      drawPath(defaultAdaptiveIconMaskPath, background?.let(::Color) ?: placeholder)
    }
    if (image != null && foreground != null) drawImage(image, dstSize = IntSize(size.width.toInt(), size.height.toInt()),
      colorFilter = ColorFilter.tint(Color(foreground)))
  }
}

internal fun InstalledIconCapability.matchesQuery(query: String): Boolean = query.trim().let {
  it.isEmpty() || label.contains(it, ignoreCase = true) || packageName.contains(it, ignoreCase = true)
}
