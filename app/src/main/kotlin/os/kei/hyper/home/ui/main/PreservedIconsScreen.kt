package os.kei.hyper.home.ui.main

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import os.kei.hyper.home.ui.components.Os4LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import os.kei.hyper.home.R
import os.kei.hyper.home.data.PackageChangeObserver
import os.kei.hyper.home.data.PackageRefreshTarget
import os.kei.hyper.home.data.PendingPackageRefresh
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4PullToRefresh
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.OverlayIconCascadingDropdownMenu
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import os.kei.hyper.home.ui.components.os4Toggleable
import os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Filter
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.icon.symbol.UsageHelp
import top.yukonga.miuix.kmp.theme.MiuixTheme
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar

private data class PreservedAppsState(
  val loading: Boolean = true,
  val failed: Boolean = false,
  val apps: List<PreservedIconApp> = emptyList(),
)

@Composable
internal fun PreservedIconsScreen(model: HomeViewModel, onBack: () -> Unit) {
  val prefs by model.preferences.state.collectAsStateWithLifecycle()
  val customController = model.customIcons
  val customState by customController.state.collectAsStateWithLifecycle()
  val customized = remember(SnapshotIdentity(customState.selections)) {
    customState.selections.mapTo(hashSetOf()) { it.packageName }
  }
  var conflict by rememberSaveable { mutableStateOf<String?>(null) }
  var showConflict by rememberSaveable { mutableStateOf(false) }
  val context = LocalContext.current
  // Share HomeViewModel's single PreservedIconInventory instead of launching a second full package scan.
  val inventory = customController.inventory
  val configuration = LocalConfiguration.current
  val configurationKey = configuration.toString()
  val localeTag = androidx.compose.ui.platform.LocalLocale.current.toLanguageTag()
  val locale = remember(localeTag) { Locale.forLanguageTag(localeTag) }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  var retry by remember { mutableIntStateOf(0) }
  var manualRefreshing by remember { mutableStateOf(false) }
  var showHidden by rememberSaveable { mutableStateOf(false) }
  val retained by rememberUpdatedState(prefs.preservedIconPackages + customized)
  val state by produceState(PreservedAppsState(), inventory, lifecycle, configurationKey, localeTag, retry, showHidden) {
    val request = retry
    try { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      val pending = PendingPackageRefresh()
      callbackFlow<Unit> {
        launch {
          var previous = emptySet<String>()
          snapshotFlow { retained }.collect { current ->
            ((previous - current) + (current - previous)).forEach { pending.add(PackageRefreshTarget(it)) }
            previous = current
            trySend(Unit)
          }
        }
        // This producer, receiver and collector stay on Main. Only the wake-up is conflated.
        val observer = PackageChangeObserver(context, Handler(Looper.getMainLooper())) { name ->
          pending.add(PackageRefreshTarget(name))
          trySend(Unit)
        }
        pending.add()
        trySend(Unit)
        awaitClose { observer.close() }
      }.conflate().collect {
        val batch = pending.drain()
        if (!batch.global && batch.targets.isEmpty()) return@collect
        // Avoid flashing the loading banner on incremental single-package checkbox updates so scroll stays stable.
        if (batch.global || value.apps.isEmpty()) {
          value = value.copy(loading = true, failed = false)
        }
        value = try {
          PreservedAppsState(apps = inventory.read(locale,
            if (batch.global) null else batch.targets.mapTo(linkedSetOf()) { it.packageName },
            IconInventoryVisibility(showHidden, retained)), loading = false)
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          value.copy(loading = false, failed = true)
        }
        if (retry == request) manualRefreshing = false
      }
    } } finally { if (retry == request) manualRefreshing = false }
  }
  PreservedIconsPage(state.apps, prefs.preservedIconPackages, state.loading, state.failed || (!customState.ready && customState.failed),
    onToggle = { pkg ->
      val current = model.preferences.state.value.preservedIconPackages
      if (pkg !in current && customState.selections.any { it.packageName == pkg }) {
        conflict = pkg
        showConflict = true
      } else model.setPreservedIconPackages(if (pkg in current) current - pkg else current + pkg)
    }, onRetry = {
      if (!customState.ready && customState.failed) customController.load()
      manualRefreshing = true; retry++
    }, onBack = onBack,
    refreshing = manualRefreshing,
    showHidden = showHidden, onShowHiddenChange = { showHidden = it },
    configuredPackages = customized,
    editingEnabled = customState.ready && !customState.busy,
    dialogs = {
      os.kei.hyper.home.ui.components.Os4DetailsSheet(showConflict && conflict != null,
        onDismissRequest = { showConflict = false },
        onDismissFinished = { if (!showConflict) conflict = null },
        title = stringResource(R.string.custom_icons_conflict_title),
        summary = stringResource(R.string.custom_icons_conflict_custom)) {
        conflict?.let { name ->
          val conflictApp = state.apps.firstOrNull { it.packageName == name }
          top.yukonga.miuix.kmp.glass.GlassCard(Modifier.fillMaxWidth(), insideMargin = PaddingValues(14.dp)) {
            Row(
              horizontalArrangement = Arrangement.spacedBy(12.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OriginalPreservedIcon(conflictApp, inventory, configurationKey, 48.dp)
              Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(conflictApp?.label ?: name, style = MiuixTheme.textStyles.body1)
                Text(name, style = MiuixTheme.textStyles.footnote2,
                  color = MiuixTheme.colorScheme.onSurfaceSecondary)
              }
            }
          }
        }
        Os4DialogButton(
          text = stringResource(R.string.custom_icons_conflict_preserve_action),
          onClick = {
            conflict?.let { customController.remove(it, preserveOriginal = true) }
            showConflict = false
          },
          enabled = customState.ready && !customState.busy && !customState.loading,
          role = GlassDialogButtonRole.Primary,
          modifier = Modifier.fillMaxWidth(),
        )
      }
    },
    appIcon = { app -> OriginalPreservedIcon(app, inventory, configurationKey) })
}

@Composable
internal fun PreservedIconsPage(
  apps: List<PreservedIconApp>,
  preserved: Set<String>,
  loading: Boolean,
  failed: Boolean,
  onToggle: (String) -> Unit,
  onRetry: () -> Unit,
  onBack: () -> Unit,
  refreshing: Boolean = false,
  showHidden: Boolean = false,
  onShowHiddenChange: (Boolean) -> Unit = {},
  configuredPackages: Set<String> = emptySet(),
  editingEnabled: Boolean = true,
  dialogs: @Composable () -> Unit = {},
  appIcon: @Composable (PreservedIconApp?) -> Unit = { PreservedIconPlaceholder() },
) {
  var query by rememberSaveable { mutableStateOf("") }
  var allApps by rememberSaveable { mutableStateOf(false) }
  var origin by rememberSaveable { mutableIntStateOf(0) }
  var sort by rememberSaveable { mutableIntStateOf(0) }
  var reverse by rememberSaveable { mutableStateOf(false) }
  val localeTag = androidx.compose.ui.platform.LocalLocale.current.toLanguageTag()
  val appsIdentity = SnapshotIdentity(apps)
  val appsByPackage = remember(appsIdentity) { apps.associateBy { it.packageName } }
  val packages = remember(appsIdentity, SnapshotIdentity(preserved), SnapshotIdentity(configuredPackages), allApps, showHidden) {
    if (allApps) apps.filter { showHidden || !it.hiddenByDefault || it.packageName in preserved ||
      it.packageName in configuredPackages }
      .map { it.packageName } + (preserved - appsByPackage.keys).sorted()
    else apps.filter { it.packageName in preserved }.map { it.packageName } +
      (preserved - appsByPackage.keys).sorted()
  }
  val filterScope = remember(SnapshotIdentity(packages), SnapshotIdentity(appsByPackage), localeTag) { Any() }
  val filterOptions = remember(origin, sort, reverse) { Triple(origin, sort, reverse) }
  val filteredSearch = rememberLocalSearch(filterScope, query, filterOptions) { request ->
    val ctx = currentCoroutineContext()
    val localCollator = Collator.getInstance(Locale.forLanguageTag(localeTag))
    val search = request.query.trim()
    val (selectedOrigin, selectedSort, selectedReverse) = filterOptions
    packages.filter { pkg ->
      ctx.ensureActive()
      val app = appsByPackage[pkg]
      val matchesOrigin = app == null || when (selectedOrigin) {
        1 -> !app.systemApp
        2 -> app.systemApp
        else -> true
      }
      matchesOrigin && (search.isEmpty() || pkg.contains(search, ignoreCase = true) ||
        app?.label?.contains(search, ignoreCase = true) == true)
    }.sortedWith { left, right ->
      ctx.ensureActive()
      val a = appsByPackage[left]
      val b = appsByPackage[right]
      // Missing saved packages stay reachable at the end in either direction.
      when {
        a == null && b != null -> 1
        a != null && b == null -> -1
        else -> {
          val order = when (selectedSort) {
            1 -> left.compareTo(right)
            2 -> (b?.updatedAt ?: 0L).compareTo(a?.updatedAt ?: 0L)
            3 -> (b?.installedAt ?: 0L).compareTo(a?.installedAt ?: 0L)
            else -> localCollator.compare(a?.label ?: left, b?.label ?: right)
          }
          val tied = order.takeIf { it != 0 }
            ?: localCollator.compare(a?.label ?: left, b?.label ?: right).takeIf { it != 0 }
            ?: left.compareTo(right)
          if (selectedReverse) -tied.compareTo(0) else tied.compareTo(0)
        }
      }
    }
  }
  val filtered = filteredSearch.value.orEmpty()
  val list = rememberLazyListState()
  LaunchedEffect(list) {
    // Typing keeps the current viewport; explicit scope/order changes reset it.
    snapshotFlow { (allApps to origin) to (sort to reverse) }.drop(1)
      .collect { list.scrollToItem(0) }
  }
  val behavior = MiuixScrollBehavior()
  val backdrop = rememberKeiHomeBlurBackdrop()
  Scaffold(backdrop = backdrop, modifier = Modifier.testTag("preserved-icons.page"), topBar = {
    BlurredBar(backdrop, backdrop != null) {
      TopAppBar(title = stringResource(R.string.preserved_icons_title), scrollBehavior = behavior,
        color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
        navigationIcon = { IconButton(onClick = onBack) {
          Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
        } }, actions = {
          os.kei.hyper.home.ui.components.Os4InfoPopup(
            title = stringResource(R.string.preserved_icons_title),
            summary = stringResource(R.string.preserved_icons_explanation),
            icon = top.yukonga.miuix.kmp.icon.MiuixIcons.Symbol.UsageHelp.toCachedImageVector(),
          )
          PreservedIconsFilter(origin, showHidden, onOriginChange = { origin = it },
            onShowHiddenChange = onShowHiddenChange,
            onReset = { origin = 0; onShowHiddenChange(false) })
          PreservedIconsSort(sort, reverse, onSortChange = { sort = it },
            onReverseChange = { reverse = !reverse })
        }, bottomContent = {
          Os4ViewTabs(
            items = listOf(stringResource(R.string.preserved_icons_saved, preserved.size),
              stringResource(R.string.preserved_icons_all)),
            selectedIndex = if (allApps) 1 else 0,
            onSelect = { allApps = it == 1 },
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
              .testTag("preserved-icons.views"),
          )
        })
    }
  }) { padding ->
    val listPadding = PaddingValues(start = 16.dp, end = 16.dp,
      top = padding.calculateTopPadding() + 12.dp, bottom = padding.calculateBottomPadding() + 24.dp)
    Os4PullToRefresh(refreshing = refreshing, enabled = !loading, onRefresh = onRetry, contentPadding = listPadding,
      modifier = Modifier.testTag("preserved-icons.pull-to-refresh")) {
    Os4LazyColumn(state = list, modifier = Modifier.fillMaxSize()
      .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
      .keiHomeTopBarScroll(behavior, overScrollEnabled = !loading && !refreshing),
      listModifier = Modifier.testTag("preserved-icons.list"),
      contentPadding = listPadding,
      topAppBarScrollBehavior = behavior,
      verticalArrangement = Arrangement.spacedBy(8.dp)) {
      item("search", contentType = "search") {
        Os4SearchField(query = query, onQueryChange = { query = it },
          label = stringResource(R.string.preserved_icons_search),
          modifier = Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("preserved-icons.search"))
      }
      if (loading || failed) item("guidance", contentType = "guidance") {
        Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(14.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
              if (loading) CircularProgressIndicator(size = 16.dp, strokeWidth = 2.dp)
              Text(stringResource(if (loading) R.string.preserved_icons_loading else R.string.preserved_icons_error),
                modifier = Modifier.testTag("preserved-icons.status"), style = MiuixTheme.textStyles.footnote1,
                color = if (failed) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceSecondary)
            }
            if (failed) TextButton(stringResource(R.string.preserved_icons_retry), onClick = onRetry,
              modifier = Modifier.testTag("preserved-icons.retry"))
          }
        }
      }
      if (filteredSearch.value != null && filtered.isEmpty() && !loading && !failed) item("empty", contentType = "empty") {
        Card(Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(120), placementSpec = null),
          insideMargin = PaddingValues(24.dp)) {
          Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            os.kei.hyper.home.ui.components.Os4IconBadge(
              icon = actionIcon(PageActionIcon.APPS),
              tint = os.kei.hyper.home.ui.components.Os4BadgePalette.Blue,
              size = 52.dp,
              cornerRadius = 16.dp,
              iconSize = 26.dp,
            )
            Text(
              stringResource(when {
                query.isNotBlank() -> R.string.preserved_icons_no_matches
                allApps -> R.string.preserved_icons_no_apps
                else -> R.string.preserved_icons_empty
              }),
              modifier = Modifier.testTag("preserved-icons.empty"),
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            if (!allApps && query.isBlank()) TextButton(
              text = stringResource(R.string.preserved_icons_add),
              onClick = { allApps = true },
              colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary(),
              cornerRadius = 20.dp,
              insideMargin = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
              modifier = Modifier.testTag("preserved-icons.add"),
            )
          }
        }
      }
      items(filtered, key = { "app:$it" }, contentType = { "app" }) { pkg ->
        val app = appsByPackage[pkg]
        val checked = pkg in preserved
        val hasCustom = pkg in configuredPackages
        Card(Modifier.fillMaxWidth().animateItem(fadeInSpec = tween(180), fadeOutSpec = tween(120), placementSpec = null),
          insideMargin = PaddingValues(0.dp)) {
          BasicComponent(title = app?.label ?: pkg,
            summary = if (app != null) pkg else stringResource(when {
              loading -> R.string.preserved_icons_checking
              failed -> R.string.preserved_icons_unavailable
              else -> R.string.preserved_icons_uninstalled
            }), modifier = Modifier.testTag("preserved-icons.app:$pkg")
              .os4Toggleable(checked, enabled = editingEnabled, role = Role.Checkbox, onValueChange = { onToggle(pkg) }),
            startAction = { appIcon(app) },
            endActions = {
              Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (hasCustom && !checked) {
                  MetadataPill(
                    stringResource(R.string.pack_completion_badge_customized),
                    os.kei.hyper.home.ui.components.Os4BadgePalette.Purple,
                  )
                }
                Checkbox(if (checked) ToggleableState.On else ToggleableState.Off, onClick = null,
                  enabled = editingEnabled, modifier = Modifier.clearAndSetSemantics {})
              }
            })
        }
      }
    }
  }
    dialogs()
  }
}

@Composable
private fun PreservedIconsFilter(origin: Int, showHidden: Boolean,
  onOriginChange: (Int) -> Unit, onShowHiddenChange: (Boolean) -> Unit, onReset: () -> Unit) {
  val origins = listOf(R.string.browser_origin_all, R.string.browser_origin_user, R.string.browser_origin_system)
  val sources = DropdownEntry(items = listOf(
    DropdownItem(text = stringResource(R.string.browser_origin),
      children = origins.mapIndexed { index, label ->
        DropdownItem(text = stringResource(label), selected = origin == index, onClick = { onOriginChange(index) })
      }),
  ))
  val hidden = DropdownEntry(items = listOf(DropdownItem(
    text = stringResource(R.string.icon_inventory_show_hidden), selected = showHidden,
    onClick = { onShowHiddenChange(!showHidden) })))
  val reset = DropdownEntry(items = listOf(
    DropdownItem(text = stringResource(R.string.browser_reset), onClick = onReset),
  ))
  OverlayIconCascadingDropdownMenu(
    entries = listOf(sources, hidden, reset),
    modifier = Modifier.testTag("preserved-icons.filter"),
  ) {
    Icon(rememberSymbolPainter(MiuixIcons.Symbol.Filter, defaultSize = 28.dp),
      contentDescription = stringResource(R.string.preserved_icons_filter,
        stringResource(origins[origin.coerceIn(origins.indices)])),
      tint = if (origin == 0 && !showHidden) MiuixTheme.colorScheme.onBackground else MiuixTheme.colorScheme.primary)
  }
}

@Composable
private fun PreservedIconsSort(sort: Int, reverse: Boolean, onSortChange: (Int) -> Unit, onReverseChange: () -> Unit) {
  val labels = listOf(R.string.browser_sort_name, R.string.browser_sort_package,
    R.string.browser_sort_updated, R.string.preserved_icons_sort_installed)
  val choices = DropdownEntry(items = labels.mapIndexed { index, label ->
    DropdownItem(text = stringResource(label), selected = sort == index, onClick = { onSortChange(index) })
  })
  val direction = DropdownEntry(items = listOf(
    DropdownItem(text = stringResource(R.string.browser_sort_reverse), selected = reverse, onClick = onReverseChange),
  ))
  OverlayIconCascadingDropdownMenu(entries = listOf(choices, direction),
    modifier = Modifier.testTag("preserved-icons.sort")) {
    Icon(rememberSymbolPainter(MiuixIcons.Symbol.Sort1, defaultSize = 28.dp),
      contentDescription = stringResource(R.string.preserved_icons_sort, stringResource(labels[sort.coerceIn(labels.indices)])),
      tint = if (sort != 0 || reverse) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onBackground)
  }
}

@Composable
internal fun OriginalPreservedIcon(app: PreservedIconApp?, inventory: PreservedIconInventory,
  configuration: String, iconSize: androidx.compose.ui.unit.Dp = 44.dp) {
  val size = with(LocalDensity.current) { iconSize.roundToPx().coerceIn(48, 192) }
  val dark = LocalKeiHomeDarkTheme.current
  val loaded by produceState<Pair<Boolean, Bitmap?>>(false to null, app, configuration, size, dark) {
    value = false to null
    value = true to if (app != null) inventory.icon(app, configuration, size, dark) else null
  }
  val image = remember(loaded.second) { loaded.second?.asImageBitmap() }
  Crossfade(
    targetState = image to !loaded.first,
    modifier = Modifier.size(iconSize),
    animationSpec = tween(180),
    label = "preserved-icon",
  ) { (img, isLoading) ->
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      when {
        img != null -> Image(img, contentDescription = null, modifier = Modifier.fillMaxSize())
        isLoading && app != null -> Os4ShimmerPlaceholder(Modifier.fillMaxSize(), cornerRadius = 11.dp)
        else -> PreservedIconPlaceholder()
      }
    }
  }
}

@Composable
private fun PreservedIconPlaceholder() {
  Icon(rememberSymbolPainter(MiuixIcons.Symbol.GridView, defaultSize = 28.dp), contentDescription = null, modifier = Modifier.size(44.dp),
    tint = MiuixTheme.colorScheme.onSurfaceSecondary)
}
