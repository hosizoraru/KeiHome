package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.MonetActionStatus
import os.kei.hyper.home.data.MonetCustomization
import os.kei.hyper.home.data.MonetSchemeStyle
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DetailsSheet
import os.kei.hyper.home.ui.components.Os4ExplanationSheetBody
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.NavigationItem
import top.yukonga.miuix.kmp.basic.Text
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.HelpFill
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val MonetTabs = listOf(MonetSection.OVERVIEW, MonetSection.COLORS, MonetSection.DETAILS, MonetSection.INSTALL)

@Composable
internal fun MonetDestinationScreen(model: HomeViewModel, onBack: () -> Unit, onOpenPacks: () -> Unit) {
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val locales = LocalConfiguration.current.locales.toLanguageTags()
  LaunchedEffect(model, lifecycle, locales) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.observePage(2, locales) }
  }
  val monet by model.monet.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val browser by model.browserSource.collectAsStateWithLifecycle()
  val colorOsComponents = runtime.report?.iconTheme?.localId?.let { preferences.colorOsComponents[it] }
  val ordinary = colorOsComponents == false
  val paletteNames = browser.takeIf { it?.revision == runtime.report?.iconTheme?.previewKey }?.paletteNames
  val locked = colorOsPaletteLocked(ordinary, paletteNames)
  val inspiration = resolveMonetInspiration(preferences.monetInspiration, monet.snapshot, colorOsComponents)

  val pager = rememberPagerState { MonetTabs.size }
  val scope = rememberCoroutineScope()
  val navigation = remember(pager, scope) { TabPagerNavigation(pager, scope) }
  val items = listOf(
    NavigationItem(label = stringResource(R.string.monet_tab_overview), icon = actionIcon(PageActionIcon.MONET)),
    NavigationItem(label = stringResource(R.string.monet_page_colors), icon = actionIcon(PageActionIcon.CUSTOMIZE)),
    NavigationItem(label = stringResource(R.string.monet_page_details), icon = MiuixIcons.Symbol.Info.toCachedImageVector()),
    NavigationItem(label = stringResource(R.string.monet_page_install), icon = actionIcon(PageActionIcon.UPDATE)),
  )
  var help by rememberSaveable { mutableStateOf(false) }
  var showDarkModeSheet by rememberSaveable { mutableStateOf(false) }
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val activeTheme = runtime.report?.iconTheme
  val fallbackSource = model.currentFallbackSource(activeTheme, packs, preferences.colorOsComponents)
  val monetIsNativeSource = fallbackSource?.format in setOf(
    os.kei.hyper.home.iconpack.IconPackFormat.MIUI_MTZ,
    os.kei.hyper.home.iconpack.IconPackFormat.MIUI_ICONS,
  )
  val monetIsIntrinsicallyDark = fallbackSource?.colorOsProfile?.isIntrinsicallyDark == true
  val monochromeEnabled = monet.snapshot?.monochrome?.enabled == true
  val monetStaticPaused = activeTheme?.staticAppearanceMode ==
    os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY
  var actionHeight by remember { mutableIntStateOf(0) }
  val actionClearance = with(LocalDensity.current) { actionHeight.toDp() }.coerceAtLeast(76.dp) + 24.dp
  MonetPicker(snapshot = monet.snapshot, readFailed = monet.readFailed,
    preferredStyle = if (inspiration) MonetSchemeStyle.COLOROS_INSPIRATION else null,
    preferredAppearance = preferences.effectiveMonetAppearance(),
    familiesExpanded = preferences.monetPalettesExpanded,
    onFamiliesExpandedChange = model.preferences::setMonetPalettesExpanded,
    iconsExpanded = preferences.monetIconColorsExpanded,
    onIconsExpandedChange = model.preferences::setMonetIconColorsExpanded,
    actionAvailable = !locked && framework.connected && !framework.readFailed &&
      framework.snapshot?.openMiuiHomeActive != true &&
      framework.snapshot?.target?.loadedVersionCode == BuildConfig.VERSION_CODE.toLong(),
    actionStatus = monet.action, submittedChoice = monet.submittedChoice,
  ) { applyState, renderSection, panels ->
    PackTabScaffold(model, pager, navigation, items, "icon-packs.monet",
      floatingActionButton = {
        MonetApplyAction(applyState, model::applyMonet, Modifier.onSizeChanged { actionHeight = it.height })
      }, overlays = {
        panels()
        MonetHelp(show = help, onDismiss = { help = false })
        IconPackDarkModeSheet(
          show = showDarkModeSheet,
          onDismiss = { showDarkModeSheet = false },
          surface = IconPackDarkModeSurface.MONET,
          appearance = preferences.iconPackAppearance,
          darkDimming = preferences.darkIconDimmingConfig,
          staticAppearance = preferences.staticAppearanceIcons,
          onAppearanceChange = model.preferences::setIconPackAppearance,
          onDarkDimmingChange = model.preferences::setDarkIconDimmingConfig,
          onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons,
          globalEnabled = packs.nativeImporting == null,
          monetInspiration = inspiration,
          monetIsNativeSource = monetIsNativeSource,
          monetIsIntrinsicallyDark = monetIsIntrinsicallyDark,
          monetEnabled = monochromeEnabled,
          monetStaticPaused = monetStaticPaused,
        )
      },
    ) { index, backdrop, bottomInset ->
      val section = MonetTabs[index]
      MonetTabPage(model, section, backdrop, bottomInset, actionClearance, onBack, onHelp = { help = true }) {
        when (section) {
          MonetSection.OVERVIEW -> {
            MonetOverview(model, monet, framework, ordinary, locked, inspiration)
            renderSection(section)
          }
          MonetSection.INSTALL -> MonetInstall(
            model = model,
            framework = framework,
            runtime = runtime,
            preferences = preferences,
            inspiration = inspiration,
            monetIsNativeSource = monetIsNativeSource,
            monetStaticPaused = monetStaticPaused,
            onOpenDarkMode = { showDarkModeSheet = true },
            onOpenPacks = onOpenPacks,
          )
          else -> renderSection(section)
        }
        RefreshFeedback(model, 2)
      }
    }
  }
}

@Composable
private fun MonetTabPage(model: HomeViewModel, section: MonetSection, backdrop: LayerBackdrop?,
  bottomBar: @Composable () -> Unit, actionClearance: Dp,
  onBack: () -> Unit, onHelp: () -> Unit, content: @Composable () -> Unit) {
  val behavior = MiuixScrollBehavior()
  val scrollState = rememberScrollState()
  Scaffold(backdrop = backdrop, bottomBar = bottomBar,
    modifier = Modifier.testTag("monet.page.${section.name}"),
    topBar = {
      BlurredBar(backdrop, backdrop != null) {
        TopAppBar(
          title = stringResource(section.title),
          scrollBehavior = behavior,
          color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
          navigationIcon = { IconButton(onClick = onBack) {
            Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
          } },
          actions = {
            IconButton(onClick = onHelp, modifier = Modifier.testTag("monet.help.open")) {
              Icon(rememberSymbolPainter(MiuixIcons.Symbol.HelpFill, defaultSize = 28.dp), stringResource(R.string.pack_guidance_title))
            }
            RefreshAction(model, 2, Modifier.testTag("monet.page.refresh"))
          },
        )
      }
    },
  ) { insets ->
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      Column(
        modifier = Modifier.fillMaxSize().keiHomeTopBarScroll(behavior)
          .verticalScroll(scrollState, overscrollEffect = null).padding(
            start = 16.dp, end = 16.dp, top = insets.calculateTopPadding() + 4.dp,
            bottom = insets.calculateBottomPadding() + actionClearance),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) { content() }
    }
  }
}

@Composable
private fun MonetApplyAction(state: MonetApplyUiState, apply: (MonetCustomization) -> Unit,
  modifier: Modifier = Modifier) {
  Column(modifier, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Os4AnimatedVisibility(visible = state.notice != null, label = "monet-apply-notice") {
      state.notice?.let { notice ->
        Card(Modifier.widthIn(max = 300.dp).testTag("monet.apply.status")
          .semantics { liveRegion = LiveRegionMode.Polite }, insideMargin = PaddingValues(12.dp)) {
          Text(stringResource(notice), style = MiuixTheme.textStyles.footnote1,
            color = if (state.warning) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceSecondary)
        }
      }
    }
    PageActionFab(stringResource(R.string.monet_apply_scheme), actionIcon(PageActionIcon.APPLY),
      modifier = Modifier.testTag("monet.apply"), enabled = state.enabled, busy = state.busy,
      onClick = { apply(state.choice) })
  }
}

@Composable
private fun MonetHelp(show: Boolean, onDismiss: () -> Unit) {
  val cardScroll = rememberScrollState()
  Os4DetailsSheet(show = show, onDismissRequest = onDismiss,
    title = stringResource(R.string.monet_help_title),
    scrollContent = false,
    scrollOffset = { cardScroll.value.toFloat() },
    modifier = Modifier.testTag("monet.help"),
  ) {
    Os4ExplanationSheetBody(
      items = listOf(
        stringResource(R.string.monet_page_help),
        stringResource(R.string.monet_help_apply_note),
        stringResource(R.string.monet_help_inspiration_note),
        stringResource(R.string.monet_scope_hint),
        stringResource(R.string.monet_unadapted_help),
        stringResource(R.string.monet_details_contrast_note),
      ),
      onDismiss = onDismiss,
      scrollState = cardScroll,
    )
  }
}

@Composable
private fun MonetOverview(model: HomeViewModel, monet: MonetUiState, framework: FrameworkUiState,
  ordinary: Boolean, locked: Boolean, inspiration: Boolean) {
  val openMiuiHomeActive = framework.snapshot?.openMiuiHomeActive == true
  val monochromeEnabled = monet.snapshot?.monochrome?.enabled == true
  if (openMiuiHomeActive) {
    Card(Modifier.fillMaxWidth().testTag("monet.open_miui_home.notice"), insideMargin = PaddingValues(14.dp)) {
      Text(
        text = stringResource(R.string.launcher_switch_monet_paused_notice),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    top.yukonga.miuix.kmp.preference.SwitchPreference(
      title = stringResource(R.string.pack_monet_toggle),
      summary = stringResource(if (locked) R.string.pack_monet_ordinary_locked
        else if (ordinary) R.string.pack_monet_fallback_summary else R.string.pack_monet_toggle_summary),
      checked = monochromeEnabled,
      enabled = !locked && framework.connected && monet.snapshot != null &&
        (!openMiuiHomeActive || monochromeEnabled) &&
        framework.snapshot?.target?.loadedVersionCode == BuildConfig.VERSION_CODE.toLong() &&
        monet.action != MonetActionStatus.APPLYING,
      onCheckedChange = model::setMonetEnabled)
  }
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    os.kei.hyper.home.ui.components.OverlaySpinnerPreference(
      title = stringResource(R.string.pack_monet_design),
      items = listOf("Pixel / AOSP", stringResource(R.string.pack_style_inspiration)).map { DropdownItem(text = it) },
      selectedIndex = if (inspiration) 1 else 0,
      enabled = monet.action != MonetActionStatus.APPLYING,
      onSelectedIndexChange = { model.selectMonetDesign(it == 1) })
  }
}

@Composable
private fun MonetInstall(
  model: HomeViewModel,
  framework: FrameworkUiState,
  runtime: RuntimeStatusUiState,
  preferences: AppPreferencesState,
  inspiration: Boolean,
  monetIsNativeSource: Boolean,
  monetStaticPaused: Boolean,
  onOpenDarkMode: () -> Unit,
  onOpenPacks: () -> Unit,
) {
  val packs by model.iconPacks.collectAsStateWithLifecycle()
  val readiness = nativeIconImportReadiness(framework, runtime)
  val ready = readiness.isReady
  val activeLocalId = runtime.report?.iconTheme?.localId
  val importAlert = activeIconPackImportAlert(packs, activeLocalId = activeLocalId)
  val editable = packs.nativeImporting == null
  if (!ready) {
    IconPackImportReadinessBanner(model, framework, runtime)
  }
  if (importAlert.hasContent) {
    IconPackImportFailureBanner(
      state = packs,
      result = importAlert.result,
      errorText = importAlert.errorText,
      autoApplyIssue = importAlert.autoApplyIssue,
      manualThemeFallback = preferences.manualThemeFallback,
      onRecheck = model::recheckNativeIconImport,
      onDismiss = model::dismissIconPackImportFailure,
      rechecking = packs.nativeRechecking,
      onAbandon = model::abandonPendingNativeImport.takeIf {
        canAbandonPendingImport(
          packs.nativeImportingStartedAt,
          importAlert.result?.status,
          framework.connected,
          android.os.SystemClock.elapsedRealtime(),
        )
      },
    )
  }
  val theme = runtime.report?.iconTheme
  val source = model.currentFallbackSource(theme, packs, preferences.colorOsComponents)
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    IconPackDarkModeEntryRow(
      surface = IconPackDarkModeSurface.MONET,
      appearance = preferences.iconPackAppearance,
      darkDimming = preferences.darkIconDimmingConfig,
      staticAppearance = preferences.staticAppearanceIcons,
      enabled = editable,
      monetInspiration = inspiration,
      monetIsNativeSource = monetIsNativeSource,
      monetStaticPaused = monetStaticPaused,
      onOpen = onOpenDarkMode,
    )
    os.kei.hyper.home.ui.components.Os4InsetDivider(start = 16.dp)
    MonetArtworkPreferences(
      enabled = preferences.monetUnadaptedIcons,
      padding = preferences.monetFullBleedIconPadding,
      editable = editable,
      onEnabledChange = model.preferences::setMonetUnadaptedIcons,
      onPaddingChange = model.preferences::setMonetFullBleedIconPadding)
  }
  val sourceId = source?.let { preferences.systemIconFallback.sourceId(it.id) }
  val currentFingerprint by model.currentPackBuildFingerprint.collectAsStateWithLifecycle()
  val pending = pendingNativeApplication(
    state = packs,
    activeId = theme?.localId,
    fallback = preferences.systemIconFallback,
    expectedBaseSourceId = source?.id,
    expectedFingerprint = currentFingerprint,
  )
  val updateNeeded by model.iconPackUpdateNeeded.collectAsStateWithLifecycle()
  val busy = packs.importing || packs.preparing || packs.nativeImporting != null || packs.removing != null
  Card(Modifier.fillMaxWidth().os4ContentSize().testTag("monet.artwork.pack"),
    insideMargin = PaddingValues(16.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text(stringResource(R.string.monet_artwork_pack_title), style = MiuixTheme.textStyles.body1)
      Text(if (source != null) stringResource(R.string.monet_artwork_update_steps, source.displayName)
        else stringResource(R.string.monet_artwork_choose_steps),
        style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
      if (source != null && updateNeeded && pending == null) {
        MetadataPill(stringResource(R.string.pack_update_available_short), MiuixTheme.colorScheme.primary)
      }
      if (source != null) {
        PackActionButton(stringResource(R.string.monet_artwork_update_pack),
          onClick = model::updateCurrentSystemFallback,
          modifier = Modifier.fillMaxWidth().testTag("monet.artwork.update"),
          enabled = ready && !busy,
          primary = true, operation = PageActionIcon.UPDATE)
      } else {
        PackActionButton(stringResource(R.string.icon_pack_library), onClick = onOpenPacks,
          modifier = Modifier.fillMaxWidth().testTag("monet.artwork.library"),
          operation = PageActionIcon.OPEN_INTERNAL)
      }
      if (pending != null) {
        Text(stringResource(R.string.pack_pending_apply_hint), style = MiuixTheme.textStyles.footnote1)
        NativeThemeLink(pending, autoApply = false, enabled = !busy)
      }
    }
  }
  Os4AnimatedVisibility(visible = inspiration, label = "monet-inspiration-install") {
    val inspirationPrefix = os.kei.hyper.home.data.ColorOsStyle.INSPIRATION
      .importSourceId("", preferences.iconPackAppearance)
    val inspirationCard = packs.packs.firstOrNull {
      it.pack.builtinKey == os.kei.hyper.home.data.ColorOsStyle.INSPIRATION.builtinKey(true)
    }
    val inspirationResult = packs.nativeResult?.takeIf {
      it.imported && it.convertedReady != false && !packs.preparing && !busy &&
        importAlert.autoApplyIssue == null && it.sourceId != sourceId
    }?.takeIf {
      if (inspirationCard == null) it.sourceId.startsWith(inspirationPrefix)
      else {
        val legacyIds = (inspirationCard.pack.source as? os.kei.hyper.home.iconpack.IconPackSource.Builtin)
          ?.record?.legacyIds.orEmpty()
        it.sourceId == preferences.systemIconFallback.sourceId(
          os.kei.hyper.home.data.ColorOsStyle.INSPIRATION.importSourceId(
            inspirationCard.pack.id, preferences.iconPackAppearance,
          ),
        ) || legacyIds.any { legacyId ->
          it.sourceId == preferences.systemIconFallback.sourceId(
            os.kei.hyper.home.data.ColorOsStyle.INSPIRATION.importSourceId(
              legacyId, preferences.iconPackAppearance,
            ),
          )
        }
      }
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(stringResource(R.string.pack_style_inspiration), style = MiuixTheme.textStyles.body1)
          Text(stringResource(R.string.monet_inspiration_install_summary),
            style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
          top.yukonga.miuix.kmp.basic.TextButton(
            text = stringResource(R.string.pack_action_inspiration),
            modifier = Modifier.fillMaxWidth().testTag("monet.inspiration.install"),
            enabled = ready && !packs.preparing && packs.nativeImporting == null,
            onClick = { model.applyColorOs(inspiration = true) })
          if (inspirationCard == null && packs.scanned && !packs.isSectionLoading("coloros")) {
            Text(stringResource(R.string.pack_local_unavailable), style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary)
          }
          inspirationResult?.let { currentResult ->
            NativeThemeLink(currentResult, preferences.autoApplyIconPack, enabled = !busy,
              manualFallback = preferences.manualThemeFallback)
          }
        }
      }
    }
  }
}
