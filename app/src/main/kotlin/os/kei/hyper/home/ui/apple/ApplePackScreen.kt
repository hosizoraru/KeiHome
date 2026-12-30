package os.kei.hyper.home.ui.apple

import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.PackGuidancePage
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.apple.AppleAppTarget
import os.kei.hyper.home.iconpack.apple.AppleAutoMatchPolicy
import os.kei.hyper.home.iconpack.apple.AppleCorners
import os.kei.hyper.home.iconpack.apple.AppleIconStyle
import os.kei.hyper.home.iconpack.apple.ApplePlatform
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4PullToRefresh
import os.kei.hyper.home.ui.components.Os4ViewTabs
import os.kei.hyper.home.ui.components.OverlayIconCascadingDropdownMenu
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.main.HomeViewModel
import os.kei.hyper.home.ui.main.PackHelpAction
import os.kei.hyper.home.ui.main.PackInfoCard
import os.kei.hyper.home.ui.main.PageActionFab
import os.kei.hyper.home.ui.main.PageActionIcon
import os.kei.hyper.home.ui.main.RefreshAction
import os.kei.hyper.home.ui.main.SnapshotIdentity
import os.kei.hyper.home.ui.main.actionIcon
import os.kei.hyper.home.ui.main.rememberLocalSearch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.More
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ApplePackScreen(
  model: HomeViewModel,
  section: String,
  onBack: () -> Unit,
  onOpenSearch: () -> Unit,
  localLoadRequested: Boolean,
  backdrop: LayerBackdrop?,
  bottomBar: @Composable () -> Unit = {},
  active: Boolean = true,
) {
  val controller = model.applePacks
  val state by controller.state.collectAsStateWithLifecycle()
  val main = section == "apple"
  val search = section == "apple-search"
  val matchedOnly = section == "apple-matched"
  val batchBrowser = !main && !search && !matchedOnly
  val currentPreviewProvider = if (!main && !search) rememberAppleCurrentThemePreviewProvider(model) else null
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val prefsFlow = remember(model.preferences) {
    model.preferences.state.map {
      ApplePackPrefsSlice(
        iconPackAppearance = it.iconPackAppearance,
        darkIconDimming = it.darkIconDimming,
        darkIconDimmingScope = it.darkIconDimmingScope,
        darkIconDimmingStyle = it.darkIconDimmingStyle,
        staticAppearanceIcons = it.staticAppearanceIcons,
        systemIconFallback = it.systemIconFallback,
        manualThemeFallback = it.manualThemeFallback,
      )
    }.distinctUntilChanged()
  }
  val initialPrefs = remember(model.preferences) {
    val cur = model.preferences.state.value
    ApplePackPrefsSlice(
      cur.iconPackAppearance, cur.darkIconDimming, cur.darkIconDimmingScope, cur.darkIconDimmingStyle,
      cur.staticAppearanceIcons, cur.systemIconFallback, cur.manualThemeFallback,
    )
  }
  val prefs by prefsFlow.collectAsStateWithLifecycle(initialValue = initialPrefs)
  val maskRevision by model.packPreviews.revision.collectAsStateWithLifecycle()
  val maskPolicy by produceState<IconMaskPolicy?>(null, model, maskRevision) {
    value = withContext(Dispatchers.IO) { model.packPreviews.maskSnapshot() }
  }
  val locales = LocalConfiguration.current.locales.toLanguageTags()
  val locale = LocalConfiguration.current.locales[0]
  val guidanceNotes = buildList {
    if (main) {
      add(stringResource(R.string.apple_intro))
      add(stringResource(R.string.apple_source_note))
      add(stringResource(R.string.generated_pack_retention_note))
      if (state.options.platform == ApplePlatform.IPADOS) add(stringResource(R.string.apple_ipad_note))
      add(stringResource(R.string.apple_resolution_summary))
      add(stringResource(R.string.apple_corners_summary))
      if (state.options.corners == AppleCorners.ORIGINAL) add(stringResource(R.string.apple_original_note))
      add(stringResource(R.string.apple_style_summary))
      if (state.options.style != AppleIconStyle.STANDARD) add(stringResource(R.string.apple_mono_note))
      add(stringResource(R.string.icon_pack_appearance_preview_note))
      add(stringResource(R.string.icon_pack_appearance_scope_note))
      if (prefs.iconPackAppearance == IconPackAppearance.SYSTEM) add(stringResource(R.string.icon_pack_appearance_system_note))
      if (prefs.darkIconDimming || prefs.iconPackAppearance == IconPackAppearance.DIM_AT_NIGHT) {
        add(stringResource(R.string.icon_pack_dark_dimming_help))
      }
      add(stringResource(R.string.icon_pack_appearance_snapshot_note))
      add(stringResource(R.string.icon_pack_effects_note))
    } else if (search) {
      add(stringResource(R.string.apple_search_intro, state.editing?.label.orEmpty()))
    } else {
      add(stringResource(if (matchedOnly) R.string.apple_matched_intro else R.string.apple_mapping_intro))
    }
  }

  val behavior = MiuixScrollBehavior()
  var actionHeight by remember { mutableIntStateOf(0) }
  val context = LocalContext.current
  val resources = LocalResources.current
  val uiScope = rememberCoroutineScope()
  var transferring by remember { mutableStateOf(false) }
  var transferMessage by rememberSaveable { mutableStateOf<String?>(null) }
  var showTransferMessage by rememberSaveable { mutableStateOf(false) }
  var exportingSelection by rememberSaveable { mutableStateOf(false) }
  var exportSelectionCount by rememberSaveable { mutableIntStateOf(0) }
  var selectedExportDocument by remember { mutableStateOf<ByteArray?>(null) }
  var showClearDownloads by rememberSaveable { mutableStateOf(false) }
  var showDarkModeSheet by rememberSaveable { mutableStateOf(false) }
  var mappingConfirmation by rememberSaveable(state.editing?.componentKey) { mutableStateOf<String?>(null) }
  var showMappingConfirmation by rememberSaveable(state.editing?.componentKey) { mutableStateOf(false) }

  val exportMappings = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
    if (uri == null) {
      transferring = false; exportingSelection = false; selectedExportDocument = null
    } else uiScope.launch {
      try {
        withContext(Dispatchers.IO) {
          // A lost selection snapshot must fail safely, never silently export all mappings.
          val bytes = if (exportingSelection) requireNotNull(selectedExportDocument) else controller.exportMappings()
          (context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot open document"))
            .use { it.write(bytes) }
        }
        transferMessage = if (exportingSelection) resources.getString(R.string.apple_glass_exported, exportSelectionCount)
        else resources.getString(R.string.apple_mapping_exported)
        showTransferMessage = true
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (_: Exception) { transferMessage = resources.getString(R.string.apple_mapping_export_failed); showTransferMessage = true
      } finally { transferring = false; exportingSelection = false; selectedExportDocument = null }
    }
  }
  val importMappings = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri == null) transferring = false else uiScope.launch {
      try {
        val count = withContext(Dispatchers.IO) {
          (context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open document"))
            .use { controller.importMappings(it) }
        }
        transferMessage = resources.getString(R.string.apple_mapping_imported, count)
        showTransferMessage = true
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (_: Exception) { transferMessage = resources.getString(R.string.apple_mapping_import_failed); showTransferMessage = true
      } finally { transferring = false }
    }
  }

  val nativeBusy = packs.nativeImporting != null
  val localLoading = state.loading || (!localLoadRequested && state.rows.isEmpty() && state.pack == null)
  val enabled = !state.busy && !state.loading && !nativeBusy && !transferring
  var filter by rememberSaveable(section) { mutableStateOf("") }
  var filterName by rememberSaveable(section) { mutableStateOf(AppleMappingFilter.ALL.name) }
  var sortName by rememberSaveable(section) { mutableStateOf(AppleMappingSort.NAME.name) }
  var regionFilter by rememberSaveable(section) { mutableStateOf("") }
  var selecting by rememberSaveable(section, state.options.platform, state.options.country) { mutableStateOf(false) }
  var inspectionRow by remember(section, state.options.platform, state.options.country) { mutableStateOf<AppleMappingRow?>(null) }
  var showInspection by remember(section, state.options.platform, state.options.country) { mutableStateOf(false) }
  var pendingEditAfterInspection by remember(section, state.options.platform, state.options.country) { mutableStateOf<AppleAppTarget?>(null) }
  var selectedPackages by rememberSaveable(section, state.options.platform, state.options.country) { mutableStateOf(emptyList<String>()) }
  var batchClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
  val now = maxOf(batchClock, System.currentTimeMillis())
  val rowsIdentity = SnapshotIdentity(state.rows)
  val eligiblePackages = remember(batchBrowser, rowsIdentity, batchClock) {
    if (batchBrowser) state.rows.asSequence().filter { appleBatchSelectable(it, now) }
      .mapTo(hashSetOf()) { it.target.componentKey } else emptySet()
  }
  val savedFilter = AppleMappingFilter.entries.firstOrNull { it.name == filterName } ?: AppleMappingFilter.ALL
  val browserViews = if (matchedOnly) appleMatchedViews else appleMappingViews
  var browserView by rememberSaveable(section) { mutableIntStateOf(browserViews.indexOf(savedFilter).coerceAtLeast(0)) }
  val selectedBrowserView = browserView.coerceIn(browserViews.indices)
  val mappingFilter = savedFilter.takeUnless { it in browserViews } ?: AppleMappingFilter.ALL
  val mappingSort = AppleMappingSort.entries.firstOrNull { it.name == sortName } ?: AppleMappingSort.NAME
  val browserScope = remember(rowsIdentity) { Any() }
  val browserOptions = remember(mappingFilter, mappingSort, state.options.country, regionFilter, matchedOnly, locales, batchClock) { Any() }
  val browserResult = if (!main && !search) {
    rememberLocalSearch(browserScope, filter, browserOptions) { request ->
      val ctx = currentCoroutineContext()
      appleMappingRows(
        state.rows, request.query, mappingFilter, mappingSort, state.options.country,
        regionFilter, matchedOnly, Locale.forLanguageTag(locales.substringBefore(',')), now,
        check = { ctx.ensureActive() },
      ).let { appleMappingViewRows(it, matchedOnly) }
    }
  } else null
  val browserRows = browserResult?.value?.getOrNull(selectedBrowserView).orEmpty()
  val browserRowsIdentity = SnapshotIdentity(browserRows)
  val browserLoading = browserResult?.status?.let { it.pending || it.error != null } == true
  val regions = remember(main, search, rowsIdentity, state.options.country) {
    if (main || search) emptyList() else state.rows.mapNotNull {
      it.app?.let { app -> app.country ?: state.options.country } ?: it.attempt?.country
    }.distinct().sorted()
  }
  val mappedCount = remember(batchBrowser, rowsIdentity) { if (batchBrowser) state.rows.count { it.app != null } else 0 }
  val visibleMatchEligible = remember(browserRowsIdentity, SnapshotIdentity(eligiblePackages)) {
    browserRows.filter { it.target.componentKey in eligiblePackages }.mapTo(linkedSetOf()) { it.target.componentKey }
  }
  val selection = remember(browserRowsIdentity, SnapshotIdentity(selectedPackages), batchBrowser, batchClock) {
    appleMappingSelection(browserRows, selectedPackages, batchBrowser, now)
  }
  val visibleEligible = selection.selectable
  val selectedVisible = selection.selected
  val selectedBatch = selection.match

  LaunchedEffect(batchBrowser, rowsIdentity, batchClock, mappingFilter) {
    if (!batchBrowser) return@LaunchedEffect
    val time = System.currentTimeMillis()
    val next = state.rows.asSequence().flatMap { row ->
      buildList {
        if (row.app == null && !row.custom) row.attempt?.retryAt?.let(::add)
        if (mappingFilter == AppleMappingFilter.RECENTLY_TRIED) {
          row.attempt?.attemptedAt?.let { add(it + AppleAutoMatchPolicy.HISTORY_TTL_MS + 1) }
        }
      }
    }.filter { it > time }.minOrNull() ?: return@LaunchedEffect
    delay((next - time).coerceAtLeast(0) + 25)
    batchClock = System.currentTimeMillis()
  }
  LaunchedEffect(SnapshotIdentity(visibleEligible), selecting, localLoading, browserLoading, state.batchRunning) {
    if (selecting && !localLoading && !browserLoading && !state.batchRunning) {
      val retained = retainedAppleSelection(selectedPackages, visibleEligible)
      if (retained != selectedPackages) selectedPackages = retained
    }
  }
  var query by rememberSaveable(state.editing?.componentKey, state.options.platform) {
    mutableStateOf(state.editing?.label.orEmpty())
  }
  val focus = LocalFocusManager.current
  val keyboard = LocalSoftwareKeyboardController.current
  fun dismissIme() { focus.clearFocus(); keyboard?.hide() }
  fun searchNow() { dismissIme(); controller.search(query) }
  val listState = rememberLazyListState()
  val loadingListState = rememberLazyListState()
  val awaitingRows = browserResult != null && (localLoading || (browserResult.value == null && browserLoading))
  fun exitSelection() { selecting = false; selectedPackages = emptyList() }
  NavigationBackHandler(rememberNavigationEventState(NavigationEventInfo.None), isBackEnabled = active && selecting, onBackCompleted = ::exitSelection)
  fun browserChanged(resetSelection: Boolean = false) {
    if (resetSelection) exitSelection()
    dismissIme()
    listState.requestScrollToItem(0)
  }
  fun exportSelectedMappings() {
    if (!enabled || browserLoading || selection.export.isEmpty()) return
    val rows = selection.export.toList()
    val options = state.options
    transferring = true
    uiScope.launch {
      try {
        selectedExportDocument = withContext(Dispatchers.Default) { appleSelectedMappingDocument(rows, options) }
        exportSelectionCount = rows.size
        exportingSelection = true
        exportMappings.launch(
          "keihome-apple-selected-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + ".json",
        )
        exitSelection()
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (_: Exception) {
        transferring = false; exportingSelection = false; selectedExportDocument = null
        transferMessage = resources.getString(R.string.apple_mapping_export_failed); showTransferMessage = true
      }
    }
  }
  LaunchedEffect(search, state.previewing, state.preview) {
    if (search && (state.previewing || state.preview != null)) {
      val index = listState.layoutInfo.totalItemsCount - state.candidates.size - (if (state.error != null) 1 else 0) - 1
      if (index >= 0) listState.animateScrollToItem(index)
    }
  }
  LaunchedEffect(search, state.editing) { if (search && state.editing == null) onBack() }
  DisposableEffect(controller, search) { onDispose { if (search) controller.closeSearch() } }

  val modifier = Modifier.fillMaxSize().testTag("icon-packs.$section")
  val selectionMode = !main && !search && selecting
  Scaffold(
    modifier,
    backdrop = backdrop,
    contentWindowInsets = if (search) {
      WindowInsets.systemBars.union(WindowInsets.displayCutout).union(WindowInsets.ime)
    } else {
      WindowInsets.systemBars.union(WindowInsets.displayCutout)
    },
    bottomBar = {
      Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Os4AnimatedVisibility(selectionMode) {
          Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            AppleSelectionToolbar(
              selection,
              allowMatch = batchBrowser,
              enabled = enabled && !browserLoading,
              matchingEnabled = state.searchRetryAtMillis <= now,
              onSelectAll = { selectedPackages = visibleEligible.toList() },
              onClear = { selectedPackages = emptyList() },
              onMatch = { val targets = selectedBatch; exitSelection(); controller.autoMatch(targets) },
              onExport = { exportSelectedMappings() },
              onDone = { exitSelection() },
            )
          }
        }
        bottomBar()
      }
    },
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = if (selecting) stringResource(R.string.apple_glass_selection_count, selectedVisible.size)
          else stringResource(if (main) R.string.apple_pack_title else if (search) R.string.apple_choose_icon else if (matchedOnly) R.string.apple_matched_title else R.string.apple_mappings),
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = {
            IconButton(onClick = { if (selecting) exitSelection() else onBack() }) {
              Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
            }
          },
          actions = {
            PackHelpAction(
              notes = guidanceNotes,
              page = when {
                main -> PackGuidancePage.APPLE
                search -> PackGuidancePage.APPLE_SEARCH
                matchedOnly -> PackGuidancePage.APPLE_MATCHED
                else -> PackGuidancePage.APPLE_MAPPINGS
              },
            )
            if (main) RefreshAction(model, 3)
            if (!main && !search) {
              AppleMappingFilterMenu(
                mappingFilter, regionFilter, regions, matchedOnly,
                onFilter = { filterName = it.name; browserChanged(resetSelection = true) },
                onRegion = { regionFilter = it; browserChanged(resetSelection = true) },
                sort = mappingSort,
                onSort = { sortName = it.name; browserChanged() },
              )
            }
            if (!main && !search && !selecting) AppleSelectionEntry(
              enabled = enabled && !browserLoading && visibleEligible.isNotEmpty(),
              onClick = { dismissIme(); selectedPackages = emptyList(); selecting = true },
            )
            if (!search && !selecting) {
              val transferActions = DropdownEntry(
                items = listOf(
                  DropdownItem(text = stringResource(R.string.apple_mapping_export), enabled = enabled, onClick = {
                    transferring = true; exportingSelection = false; selectedExportDocument = null
                    try {
                      exportMappings.launch("keihome-apple-mappings-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + ".json")
                    } catch (_: Exception) {
                      transferring = false; transferMessage = resources.getString(R.string.apple_mapping_export_failed); showTransferMessage = true
                    }
                  }),
                  DropdownItem(text = stringResource(R.string.apple_mapping_import), enabled = enabled, onClick = {
                    transferring = true
                    try { importMappings.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                    } catch (_: Exception) {
                      transferring = false; transferMessage = resources.getString(R.string.apple_mapping_import_failed); showTransferMessage = true
                    }
                  }),
                ),
              )
              OverlayIconCascadingDropdownMenu(entries = listOf(transferActions)) {
                Icon(rememberSymbolPainter(MiuixIcons.Symbol.More, defaultSize = 28.dp), stringResource(R.string.apple_mapping_transfer))
              }
            }
          },
          bottomContent = {
            if (batchBrowser || matchedOnly) Os4ViewTabs(
              items = browserViews.mapIndexed { index, view ->
                val title = stringResource(if (matchedOnly && view == AppleMappingFilter.USER) R.string.browser_origin_user else view.label)
                val count = browserResult?.value?.get(index)?.size
                if (count != null) stringResource(R.string.browser_view_count, title, count) else title
              },
              selectedIndex = selectedBrowserView,
              onSelect = { browserView = it; browserChanged(resetSelection = true) },
              modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                .testTag(if (matchedOnly) "apple.matched.views" else "apple.mapping.views"),
            )
          },
        )
      }
    },
    floatingActionButton = {
      Os4AnimatedVisibility(
        visible = !matchedOnly && !selecting,
        enter = scaleIn(Os4Motion.stateSpring(), initialScale = 0.86f) + fadeIn(tween(180)),
        exit = scaleOut(Os4Motion.stateSpring(), targetScale = 0.86f) + fadeOut(tween(140)),
        label = "apple-action-fab",
      ) {
        val description = when {
          batchBrowser -> stringResource(R.string.apple_batch_next, AppleAutoMatchPolicy.BATCH_SIZE)
          search -> stringResource(R.string.apple_search)
          state.pack == null -> stringResource(R.string.apple_generate)
          else -> stringResource(R.string.apple_generate_incremental)
        }
        val actionBusy = if (search) state.searching else state.busy || localLoading
        val label = stringResource(when {
          actionBusy && localLoading -> R.string.action_label_preparing
          actionBusy -> R.string.action_label_processing
          search -> R.string.action_label_search
          batchBrowser -> R.string.action_label_match
          else -> R.string.action_label_generate
        })
        PageActionFab(
          label = label,
          description = description,
          icon = actionIcon(when {
            search -> PageActionIcon.SEARCH
            batchBrowser -> PageActionIcon.MATCH
            else -> PageActionIcon.GENERATE
          }),
          onClick = {
            when {
              search -> searchNow()
              main -> controller.generate()
              else -> if (visibleMatchEligible.isNotEmpty()) controller.autoMatch(visibleMatchEligible)
            }
          },
          modifier = Modifier.testTag("apple.action"),
          enabled = enabled && (!search || query.isNotBlank() && !state.searching && !state.previewing) &&
            (!batchBrowser || !browserLoading && state.searchRetryAtMillis <= now && visibleMatchEligible.isNotEmpty()),
          busy = actionBusy,
          onHeightChanged = { actionHeight = it },
        )
      }
    },
  ) { insets ->
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      val actionSpacing = if (selectionMode) 16.dp else maxOf(116.dp, with(LocalDensity.current) { actionHeight.toDp() } + 40.dp)
      val listPadding = PaddingValues(
        start = 16.dp, end = 16.dp,
        top = insets.calculateTopPadding() + 4.dp,
        bottom = insets.calculateBottomPadding() + actionSpacing,
      )
      val list: @Composable () -> Unit = {
        Os4LazyColumn(
          modifier = Modifier.fillMaxSize()
            .keiHomeTopBarScroll(behavior, overScrollEnabled = main || search || enabled && !selecting && !localLoading),
          state = if (awaitingRows) loadingListState else listState,
          contentPadding = listPadding,
          topAppBarScrollBehavior = behavior,
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          if (main && state.pack != null && (state.pendingChanges || state.publishedOptions != state.options)) {
            item("pending-options") {
              PackInfoCard(stringResource(R.string.apple_options_pending), Modifier.testTag("apple.pending-options"))
            }
          }
          if (search && state.searchRetryAtMillis > 0) item("request-cooldown") {
            PackInfoCard(stringResource(R.string.apple_cooldown_summary, DateFormat.getTimeFormat(context).format(Date(state.searchRetryAtMillis))))
          }
          val showLocalLoadingCard = localLoading || (browserLoading && browserResult != null && browserResult.value == null && browserResult.status.error == null)
          if (showLocalLoadingCard) item("local-loading") {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              BasicComponent(title = stringResource(when {
                localLoading && (state.rows.isNotEmpty() || state.pack != null) -> R.string.pack_apple_local_refreshing
                localLoading -> R.string.pack_apple_local_loading
                else -> R.string.pack_apple_list_loading
              }))
              LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
            }
          }
          when {
            main -> appleMainSectionItems(
              context, model, controller, state, packs, prefs, enabled,
              onOpenDarkMode = { showDarkModeSheet = true },
              onRequestClearDownloads = { showClearDownloads = true },
            )
            !search -> appleBrowserSectionItems(
              context = context,
              controller = controller,
              state = state,
              batchBrowser = batchBrowser,
              browserRows = browserRows,
              browserResult = browserResult,
              mappedCount = mappedCount,
              visibleMatchEligible = visibleMatchEligible,
              selecting = selecting,
              selectedVisible = selectedVisible,
              selectedBatch = selectedBatch,
              visibleEligible = visibleEligible,
              localLoading = localLoading,
              browserLoading = browserLoading,
              enabled = enabled,
              filter = filter,
              onFilterChange = { filter = it },
              onQuickFilter = { filterName = it.name; browserChanged(resetSelection = true) },
              maskPolicy = maskPolicy,
              currentPreviewProvider = currentPreviewProvider,
              onToggleSelection = { packageName ->
                if (enabled && !browserLoading && packageName in visibleEligible) {
                  selectedPackages = if (packageName in selectedPackages) selectedPackages - packageName else selectedPackages + packageName
                }
              },
              onRowClick = { row ->
                dismissIme()
                if (row.app != null) { inspectionRow = row; showInspection = true }
                else { controller.edit(row.target); onOpenSearch() }
              },
            )
            else -> appleSearchSectionItems(
              controller = controller,
              state = state,
              locale = locale,
              enabled = enabled,
              query = query,
              onQueryChange = { query = it },
              onSearchNow = ::searchNow,
              onDismissIme = ::dismissIme,
              onRequestMappingConfirmation = { mappingConfirmation = it; showMappingConfirmation = true },
              onBack = onBack,
              maskPolicy = maskPolicy,
            )
          }
          state.error?.let { error ->
            item("error") {
              Card(Modifier.fillMaxWidth().testTag("apple.generation.error"), insideMargin = PaddingValues(16.dp)) {
                top.yukonga.miuix.kmp.basic.Text(
                  stringResource(when (error) {
                    ApplePackError.LIMITED -> R.string.apple_error_limited
                    ApplePackError.EMPTY -> R.string.apple_error_empty
                    ApplePackError.NETWORK -> R.string.apple_error_network
                    ApplePackError.GENERATION -> R.string.apple_error_generation
                    ApplePackError.SIZE -> R.string.apple_error_size
                  }),
                  style = MiuixTheme.textStyles.footnote1,
                  color = MiuixTheme.colorScheme.error,
                )
              }
            }
          }
        }
      }
      if (main || search) list() else {
        Os4PullToRefresh(
          refreshing = localLoading,
          enabled = enabled && !selecting,
          onRefresh = controller::load,
          contentPadding = listPadding,
          refreshLabel = stringResource(R.string.apple_refresh_mappings),
          modifier = Modifier.testTag("apple.$section.pull-to-refresh"),
        ) { list() }
      }
    }
    ApplePackDialogsHost(
      active = active,
      enabled = enabled,
      model = model,
      prefs = prefs,
      showDarkModeSheet = showDarkModeSheet,
      onDismissDarkModeSheet = { showDarkModeSheet = false },
      state = state,
      controller = controller,
      maskPolicy = maskPolicy,
      inspectionRow = inspectionRow,
      showInspection = showInspection,
      pendingEditAfterInspection = pendingEditAfterInspection,
      onSetShowInspection = { showInspection = it },
      onClearInspection = { inspectionRow = null },
      onSetPendingEdit = { pendingEditAfterInspection = it },
      onOpenSearch = onOpenSearch,
      showClearDownloads = showClearDownloads,
      onDismissClearDownloads = { showClearDownloads = false },
      mappingConfirmation = mappingConfirmation,
      showMappingConfirmation = showMappingConfirmation,
      onDismissMappingConfirmation = { showMappingConfirmation = false },
      onClearMappingConfirmation = { mappingConfirmation = null },
      onBack = onBack,
      transferMessage = transferMessage,
      showTransferMessage = showTransferMessage,
      onDismissTransferMessage = { showTransferMessage = false },
      onClearTransferMessage = { transferMessage = null },
    )
  }
}
