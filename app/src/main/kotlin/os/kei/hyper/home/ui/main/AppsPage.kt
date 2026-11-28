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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.ui.components.IconPreviewArtworkFrame
import os.kei.hyper.home.ui.components.IconPreviewComparison
import os.kei.hyper.home.ui.components.IconPreviewInspectionSheet
import os.kei.hyper.home.ui.components.IconPreviewMode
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
import top.yukonga.miuix.kmp.squircle.squircleBackground
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class AppsPreviewConfigKey(val densityDpi: Int, val locales: String)

private enum class PreviewWellTone { LIGHT, DARK }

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
  val scan = browser.scan
  val source = browser.source
  val monet by model.monet.collectAsStateWithLifecycle()
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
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
  val colors = remember(monet.snapshot?.activePalette, monet.snapshot?.customization,
    monet.snapshot?.customizationActive) { previewColors(monet.snapshot) }
  val localConfig = LocalConfiguration.current
  val configKey = remember(localConfig.densityDpi, localConfig.locales) {
    AppsPreviewConfigKey(localConfig.densityDpi, localConfig.locales.toLanguageTags())
  }
  val showOriginBadge = browser.origin == 0
  Os4LazyColumn(state = listState, modifier = modifier, contentPadding = padding,
    verticalArrangement = Arrangement.spacedBy(10.dp), topAppBarScrollBehavior = scrollBehavior) {
    item(key = "search", contentType = "search") {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Os4SearchField(query = browser.query, onQueryChange = browser.onQueryChange,
          modifier = Modifier.fillMaxWidth(), label = stringResource(R.string.search_apps),
          searching = browser.search.showProgress)
        LocalSearchError(browser.search)
        RefreshFeedback(model, 1)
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
      AppCapabilityCard(row.app, model.previews, scan.previewGeneration, configKey.toString(), colors,
        preferences.showIconPreviews, row, source, model,
        showOriginBadge = showOriginBadge,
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
      IconPreviewInspectionSheet(show = inspection.show, onDismissRequest = inspection.dismiss,
        title = focused.app.label, modifier = Modifier.testTag("apps.preview.details"),
        onDismissFinished = inspection.dismissFinished,
        details = {
          Text(focused.app.packageName, style = MiuixTheme.textStyles.footnote1,
            color = MiuixTheme.colorScheme.onSurfaceSecondary)
          if (focused.installed) MetadataPill(
            stringResource(if (focused.app.systemApp) R.string.browser_badge_system else R.string.browser_badge_user),
            MiuixTheme.colorScheme.onSurfaceSecondary)
          IconInfoDetails(focused.app, focused, source, previews)
        }) { mode ->
        AppIconInspectionComparison(previews, colors, mode)
      }
    }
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
  var selectedKey by remember(sourceRevision) { mutableStateOf<String?>(null) }
  var show by remember(sourceRevision) { mutableStateOf(false) }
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
internal fun AppCapabilityCard(app: InstalledIconCapability, repository: IconPreviewRepository,
  generation: Int, configuration: String, colors: IconPreviewColors?, showPreviews: Boolean,
  browser: IconBrowserRow? = null, source: IconBrowserSource? = null, model: HomeViewModel? = null,
  showOriginBadge: Boolean = true,
  onInspect: () -> Unit, modifier: Modifier = Modifier,
) {
  val previews by produceState<AppIconPreviews?>(null, app, generation, configuration, source?.revision) {
    value = if (model != null && browser != null) browserPreview(model, browser, source) else repository.load(app)
  }
  val loading = previews == null
  Card(modifier = modifier.fillMaxWidth().os4Clickable(cornerRadius = CardDefaults.CornerRadius,
    onClickLabel = stringResource(R.string.preview_glass_inspect), onClick = onInspect),
    insideMargin = PaddingValues(14.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val dark = LocalKeiHomeDarkTheme.current
        val icon = previews?.let { if (dark) it.dark ?: it.light else it.light ?: it.dark }
        Crossfade(
          targetState = loading,
          modifier = Modifier.size(44.dp),
          animationSpec = tween(180),
          label = "app-card-header-icon",
        ) { isLoading ->
          if (isLoading) Os4ShimmerPlaceholder(Modifier.size(44.dp), cornerRadius = 11.dp)
          else PreviewIcon(icon, null, null, Modifier.size(44.dp), maskPathData = previews?.maskPathData)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(app.label, style = MiuixTheme.textStyles.body1.copy(fontWeight = FontWeight.SemiBold),
            maxLines = 1, overflow = TextOverflow.Ellipsis)
          Text(app.packageName, style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (showOriginBadge && browser?.installed == true) MetadataPill(
          stringResource(if (app.systemApp) R.string.browser_badge_system else R.string.browser_badge_user),
          if (app.systemApp) MiuixTheme.colorScheme.onSurfaceSecondary else MiuixTheme.colorScheme.primary)
        Os4TrailingChevron()
      }
      IconInfoDetails(app, browser, source, previews, includeFallbackNote = false)
      if (showPreviews) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top) {
        IconVariant(stringResource(R.string.monet_preview_light), previews?.light,
          modifier = Modifier.weight(1f), size = 42.dp, loading = loading, wellTone = PreviewWellTone.LIGHT)
        IconVariant(stringResource(R.string.monet_preview_dark), previews?.dark ?: previews?.light,
          modifier = Modifier.weight(1f), size = 42.dp, loading = loading, wellTone = PreviewWellTone.DARK)
        IconVariant(stringResource(R.string.browser_preview_monet_light),
          if (colors != null) previews?.lightMonochrome ?: previews?.light else null,
          foreground = colors?.lightForeground?.takeIf { previews?.lightMonochrome != null },
          background = colors?.lightBackground?.takeIf { previews?.lightMonochrome != null },
          backgroundMask = previews?.backgroundMask,
          maskPathData = previews?.maskPathData,
          original = previews != null && colors != null && previews?.lightMonochrome == null,
          modifier = Modifier.weight(1f), size = 42.dp, loading = loading, wellTone = PreviewWellTone.LIGHT)
        IconVariant(stringResource(R.string.browser_preview_monet_dark),
          if (colors != null) previews?.darkMonochrome ?: previews?.dark ?: previews?.light else null,
          foreground = colors?.darkForeground?.takeIf { previews?.darkMonochrome != null },
          background = colors?.darkBackground?.takeIf { previews?.darkMonochrome != null },
          backgroundMask = previews?.backgroundMask,
          maskPathData = previews?.maskPathData,
          original = previews != null && colors != null && previews?.darkMonochrome == null,
          modifier = Modifier.weight(1f), size = 42.dp, loading = loading, wellTone = PreviewWellTone.DARK)
      }
      if (app.monochromeFallbackRecommended) Text(stringResource(R.string.apps_fallback_note),
        style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
    }
  }
}

@Composable
private fun IconInfoDetails(app: InstalledIconCapability, browser: IconBrowserRow?, source: IconBrowserSource?,
  previews: AppIconPreviews?, includeFallbackNote: Boolean = true,
) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
    if (browser != null) {
      val label = when {
        source == null -> R.string.browser_badge_pending
        browser.dynamic -> R.string.browser_badge_dynamic
        browser.covered -> R.string.browser_badge_redrawn
        else -> R.string.browser_badge_original
      }
      MetadataPill(if (browser.systemFallback != null) stringResource(
        if (browser.systemFallback.isPerfect) R.string.perfect_completion_badge else R.string.system_fallback_badge,
        browser.systemFallback.perfectStyle ?: systemFallbackName(browser.systemFallback)) else stringResource(label),
        if (source != null && browser.covered) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurfaceSecondary)
      if (browser.installed && !app.hasLauncher) MetadataPill(stringResource(R.string.browser_badge_no_launcher),
        MiuixTheme.colorScheme.onSurfaceSecondary)
    }
    CapabilityPill(stringResource(R.string.apps_night_feature), app.nightMode,
      colorResource(if (LocalKeiHomeDarkTheme.current) R.color.status_hero_loaded_accent_dark else R.color.status_hero_loaded_accent))
    CapabilityPill("Monet", app.monochrome)
    if (previews != null && previews.light == null && previews.dark == null &&
      previews.lightMonochrome == null && previews.darkMonochrome == null) {
      MetadataPill(stringResource(R.string.browser_preview_unavailable), MiuixTheme.colorScheme.onSurfaceSecondary)
    }
    if (!app.personalProfile) MetadataPill(stringResource(R.string.profile_user, app.userId), MiuixTheme.colorScheme.primary)
  }
  if (includeFallbackNote && app.monochromeFallbackRecommended) Text(stringResource(R.string.apps_fallback_note),
    style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
}

@Composable
private fun AppIconInspectionComparison(previews: AppIconPreviews?, colors: IconPreviewColors?,
  mode: IconPreviewMode,
) {
  IconPreviewComparison(mode) { dark, modifier ->
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(20.dp)) {
      val original = if (dark) previews?.dark ?: previews?.light else previews?.light ?: previews?.dark
      IconVariant(stringResource(if (dark) R.string.preview_glass_dark else R.string.preview_glass_light),
        original, modifier = Modifier.fillMaxWidth(), size = 88.dp,
        loading = previews == null, surfaceDark = dark)
      val monochrome = if (dark) previews?.darkMonochrome else previews?.lightMonochrome
      IconVariant(stringResource(if (dark) R.string.browser_preview_monet_dark else R.string.browser_preview_monet_light),
        if (colors != null) monochrome ?: original else null,
        foreground = if (monochrome != null) {
          if (dark) colors?.darkForeground else colors?.lightForeground
        } else null,
        background = if (monochrome != null) {
          if (dark) colors?.darkBackground else colors?.lightBackground
        } else null,
        backgroundMask = previews?.backgroundMask, maskPathData = previews?.maskPathData,
        original = previews != null && colors != null && monochrome == null,
        modifier = Modifier.fillMaxWidth(), size = 88.dp, loading = previews == null, surfaceDark = dark)
    }
  }
}

@Composable
private fun CapabilityPill(label: String, status: IconCapabilityStatus, positiveColor: Color? = null) {
  val value = stringResource(when (status) {
    IconCapabilityStatus.DETECTED -> R.string.apps_supported
    IconCapabilityStatus.NOT_DETECTED -> R.string.apps_not_provided
    IconCapabilityStatus.UNKNOWN -> R.string.status_needs_verification
  })
  val darkTheme = LocalKeiHomeDarkTheme.current
  val color = when (status) {
    IconCapabilityStatus.DETECTED -> positiveColor ?: MiuixTheme.colorScheme.primary
    IconCapabilityStatus.NOT_DETECTED -> MiuixTheme.colorScheme.onSurfaceSecondary
    IconCapabilityStatus.UNKNOWN -> colorResource(
      if (darkTheme) R.color.status_hero_warning_accent_dark else R.color.status_hero_warning_accent)
  }
  val fillAlpha = when {
    status == IconCapabilityStatus.NOT_DETECTED -> if (darkTheme) 0.14f else 0.10f
    else -> if (darkTheme) 0.16f else 0.13f
  }
  Row(Modifier.clip(CircleShape).background(color.copy(alpha = fillAlpha))
    .padding(horizontal = 8.dp, vertical = 4.dp).semantics(mergeDescendants = true) { stateDescription = value },
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
    Text(label, style = MiuixTheme.textStyles.footnote2, color = color)
    when (status) {
      IconCapabilityStatus.DETECTED -> Icon(MiuixIcons.Glass.Ok, null, Modifier.size(12.dp), tint = color)
      IconCapabilityStatus.UNKNOWN -> Icon(MiuixIcons.Glass.Help, null, Modifier.size(12.dp), tint = color)
      IconCapabilityStatus.NOT_DETECTED -> Text("\u2014", style = MiuixTheme.textStyles.footnote2, color = color)
    }
  }
}

@Composable
private fun IconVariant(label: String, bitmap: Bitmap?, modifier: Modifier,
  foreground: Int? = null, background: Int? = null, original: Boolean = false, backgroundMask: Bitmap? = null,
  maskPathData: String? = null, size: Dp = 44.dp, loading: Boolean = false, surfaceDark: Boolean? = null,
  wellTone: PreviewWellTone? = null,
) {
  val darkTheme = LocalKeiHomeDarkTheme.current
  Column(modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
    val artwork: @Composable () -> Unit = {
      Crossfade(
        targetState = loading,
        modifier = Modifier.size(size),
        animationSpec = tween(180),
        label = "app-icon-variant",
      ) { isLoading ->
        if (isLoading) Os4ShimmerPlaceholder(Modifier.size(size), cornerRadius = if (size >= 72.dp) 18.dp else 11.dp)
        else PreviewIcon(bitmap, foreground, background, Modifier.size(size).semantics { contentDescription = label },
          backgroundMask, maskPathData)
      }
    }
    when {
      surfaceDark != null -> IconPreviewArtworkFrame { artwork() }
      wellTone != null -> {
        val wellColor = when (wellTone) {
          PreviewWellTone.LIGHT -> if (darkTheme) Color(0xFF343842) else Color(0xFFF3F4F8)
          PreviewWellTone.DARK -> if (darkTheme) Color(0xFF282B33) else Color(0xFFE6E8EF)
        }
        Box(
          modifier = Modifier.fillMaxWidth().height(size + 14.dp).squircleBackground(wellColor, 14.dp),
          contentAlignment = Alignment.Center,
        ) { artwork() }
      }
      else -> artwork()
    }
    Text(
      label,
      style = MiuixTheme.textStyles.footnote2,
      color = MiuixTheme.colorScheme.onSurfaceSecondary,
      textAlign = TextAlign.Center,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis,
    )
    if (original) {
      Text(
        stringResource(R.string.apps_original_icon),
        modifier = Modifier
          .squircleBackground(MiuixTheme.colorScheme.onSurface.copy(alpha = 0.07f), 6.dp)
          .padding(horizontal = 5.dp, vertical = 1.dp),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = 0.85f),
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
internal fun CurrentAppearanceIcon(previews: AppIconPreviews?, monetEnabled: Boolean,
  colors: IconPreviewColors?, modifier: Modifier, placeholder: (@Composable () -> Unit)? = null) {
  val night = androidx.compose.foundation.isSystemInDarkTheme()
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
