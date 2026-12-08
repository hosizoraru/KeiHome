package os.kei.hyper.home.ui.main

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.iconpack.CustomIconSelection
import os.kei.hyper.home.iconpack.CustomIconSnapshot
import os.kei.hyper.home.iconpack.CustomIconStore
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4LazyColumn
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class AppsPreviewConfigKey(val densityDpi: Int, val locales: String)

@Immutable
private data class AppsPrefsSlice(
  val showIconPreviews: Boolean,
  val preservedIconPackages: Set<String>,
)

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
  val monetColorsFlow = remember(model.monet) {
    model.monet.map { previewColors(it.snapshot) }.distinctUntilChanged()
  }
  val colors by monetColorsFlow.collectAsStateWithLifecycle(initialValue = remember(model.monet) { previewColors(model.monet.value.snapshot) })
  val prefsFlow = remember(model.preferences) {
    model.preferences.state.map {
      AppsPrefsSlice(it.showIconPreviews, it.preservedIconPackages)
    }.distinctUntilChanged()
  }
  val initialPrefs = remember(model.preferences) {
    val cur = model.preferences.state.value
    AppsPrefsSlice(cur.showIconPreviews, cur.preservedIconPackages)
  }
  val preferences by prefsFlow.collectAsStateWithLifecycle(initialValue = initialPrefs)
  val staticAppearanceActiveFlow = remember(model.runtime) {
    model.runtime.map {
      val mode = it.report?.iconTheme?.staticAppearanceMode
      mode == os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.LIGHT ||
        mode == os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.DARK
    }.distinctUntilChanged()
  }
  val staticAppearanceActive by staticAppearanceActiveFlow.collectAsStateWithLifecycle(initialValue = false)
  val options by model.browserOptions.collectAsStateWithLifecycle()
  val frameworkCheckingFlow = remember(model.framework) {
    model.framework.map { it.checking }.distinctUntilChanged()
  }
  val initialFrameworkChecking = remember(model.framework) { model.framework.value.checking }
  val frameworkChecking by frameworkCheckingFlow.collectAsStateWithLifecycle(initialValue = initialFrameworkChecking)
  val sourceLoading by model.browserSourceLoading.collectAsStateWithLifecycle()
  val display = browser.display
  val inspection = rememberAppsInspectionState(source?.revision, display)
  val visible = browser.visibleRows
  val rowAlphaState = animateFloatAsState(if (display.rebuilding) 0.72f else 1f, tween(160), label = "apps.filter")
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
      val snapshot = CustomIconSnapshot(storeCustomSelections, emptyMap())
      if (snapshot.identity == customIdentity) storeCustomSelections.associateBy { it.packageName }
      else emptyMap()
    }
  }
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

  Os4LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = padding,
    verticalArrangement = Arrangement.spacedBy(8.dp),
    topAppBarScrollBehavior = scrollBehavior,
  ) {
    item(key = "search", contentType = "search") {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Os4SearchField(
          query = browser.query,
          onQueryChange = browser.onQueryChange,
          modifier = Modifier.fillMaxWidth(),
          label = stringResource(R.string.search_apps),
          searching = browser.search.showProgress,
        )
        LocalSearchError(browser.search)
        RefreshFeedback(model, 1)
        AppsSourceOverviewCard(
          source = source,
          syncing = scan.loading || display.loading || frameworkChecking || sourceLoading,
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
    scan.error?.let { error ->
      item(key = "error", contentType = "message") {
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              stringResource(R.string.scan_failed, error.ifEmpty { stringResource(R.string.unknown_error) }),
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.error,
            )
            TextButton(stringResource(R.string.refresh), onClick = { model.refresh(1) })
          }
        }
      }
    }
    if (!display.loading && visible.isEmpty() && !scan.loading) item(key = "empty", contentType = "message") {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(20.dp)) {
        Text(stringResource(R.string.no_matching_apps), style = MiuixTheme.textStyles.body1)
      }
    }
    items(visible, key = { it.key }, contentType = { "application" }) { row ->
      val provenance = remember(row, source?.revision, customSelections[row.app.packageName], staticAppearanceActive) {
        resolveAppIconProvenance(
          row = row,
          source = source,
          customSelection = customSelections[row.app.packageName],
          staticAppearanceEnabled = staticAppearanceActive,
        )
      }
      AppCapabilityCard(
        app = row.app,
        repository = model.previews,
        generation = scan.previewGeneration,
        configuration = configKey.toString(),
        colors = colors,
        showPreviews = preferences.showIconPreviews,
        browser = row,
        source = source,
        model = model,
        showOriginBadge = showOriginBadge,
        provenance = provenance,
        onInspect = { inspection.open(row) },
        modifier = Modifier
          .animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(120), placementSpec = null)
          .graphicsLayer { alpha = rowAlphaState.value },
      )
    }
  }

  AppsInspectionHost(
    model = model,
    inspection = inspection,
    source = source,
    previewGeneration = scan.previewGeneration,
    configKey = configKey,
    colors = colors,
    staticAppearanceIcons = staticAppearanceActive,
    preservedIconPackages = preferences.preservedIconPackages,
    customSelections = customSelections,
    storeCustomSelections = storeCustomSelections,
  )
}

@Composable
private fun AppsInspectionHost(
  model: HomeViewModel,
  inspection: AppsInspectionUi,
  source: IconBrowserSource?,
  previewGeneration: Int,
  configKey: AppsPreviewConfigKey,
  colors: IconPreviewColors?,
  staticAppearanceIcons: Boolean,
  preservedIconPackages: Set<String>,
  customSelections: Map<String, CustomIconSelection>,
  storeCustomSelections: List<CustomIconSelection>,
) {
  var preserveConflictPkg by rememberSaveable { mutableStateOf<String?>(null) }
  var showPreserveConflict by rememberSaveable { mutableStateOf(false) }

  inspection.row?.let { focused ->
    key(focused.key) {
      val previews by produceState<AppIconPreviews?>(null, focused, previewGeneration, configKey, source?.revision) {
        value = browserPreview(model, focused, source)
      }
      val provenance = remember(focused, source?.revision, customSelections[focused.app.packageName], staticAppearanceIcons) {
        resolveAppIconProvenance(
          row = focused,
          source = source,
          customSelection = customSelections[focused.app.packageName],
          staticAppearanceEnabled = staticAppearanceIcons,
        )
      }
      val preservedPreference = focused.app.packageName in preservedIconPackages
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
  Os4DetailsSheet(
    show = showPreserveConflict && preserveConflictPkg != null,
    onDismissRequest = { showPreserveConflict = false },
    onDismissFinished = { if (!showPreserveConflict) preserveConflictPkg = null },
    title = stringResource(R.string.custom_icons_conflict_title),
    summary = stringResource(R.string.custom_icons_conflict_custom),
  ) {
    Os4DialogButton(
      text = stringResource(R.string.custom_icons_conflict_preserve_action),
      onClick = {
        preserveConflictPkg?.let { model.customIcons.remove(it, preserveOriginal = true) }
        showPreserveConflict = false
      },
      role = GlassDialogButtonRole.Primary,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}
