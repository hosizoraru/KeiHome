package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.SunFill
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Iphone
import top.yukonga.miuix.kmp.icon.symbol.Item
import top.yukonga.miuix.kmp.icon.symbol.Layers
import top.yukonga.miuix.kmp.icon.symbol.Phone
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
private data class IconPacksPrefsSlice(
  val iconPackAppearance: IconPackAppearance,
  val darkIconDimming: Boolean,
  val darkIconDimmingScope: os.kei.hyper.home.data.DarkIconDimmingScope,
  val darkIconDimmingStyle: os.kei.hyper.home.data.DarkIconDimmingStyle,
  val staticAppearanceIcons: Boolean,
  val systemIconFallback: SystemIconFallback,
  val manualThemeFallback: Boolean,
  val colorOsComponents: Map<String, Boolean>,
  val colorOsStyle: os.kei.hyper.home.data.ColorOsStyle,
  val colorOsArtPlus: Boolean,
) {
  val darkIconDimmingConfig: os.kei.hyper.home.data.DarkIconDimmingConfig
    get() = os.kei.hyper.home.data.DarkIconDimmingConfig(darkIconDimming, darkIconDimmingScope, darkIconDimmingStyle)
}

@Composable
internal fun IconPacksPage(
  model: HomeViewModel,
  listState: LazyListState,
  padding: PaddingValues,
  modifier: Modifier,
  section: String = "home",
  onNavigate: (String) -> Unit = {},
  filter: IconPackCatalogFilter = IconPackCatalogFilter(),
  onFilterReset: () -> Unit = {},
) {
  val state by model.iconPacks.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val prefsFlow = remember(model.preferences) {
    model.preferences.state.map {
      IconPacksPrefsSlice(
        iconPackAppearance = it.iconPackAppearance,
        darkIconDimming = it.darkIconDimming,
        darkIconDimmingScope = it.darkIconDimmingScope,
        darkIconDimmingStyle = it.darkIconDimmingStyle,
        staticAppearanceIcons = it.staticAppearanceIcons,
        systemIconFallback = it.systemIconFallback,
        manualThemeFallback = it.manualThemeFallback,
        colorOsComponents = it.colorOsComponents,
        colorOsStyle = it.colorOsStyle,
        colorOsArtPlus = it.colorOsArtPlus,
      )
    }.distinctUntilChanged()
  }
  val initialPrefs = remember(model.preferences) {
    val cur = model.preferences.state.value
    IconPacksPrefsSlice(
      cur.iconPackAppearance, cur.darkIconDimming, cur.darkIconDimmingScope, cur.darkIconDimmingStyle,
      cur.staticAppearanceIcons, cur.systemIconFallback,
      cur.manualThemeFallback, cur.colorOsComponents, cur.colorOsStyle, cur.colorOsArtPlus,
    )
  }
  val preferences by prefsFlow.collectAsStateWithLifecycle(initialValue = initialPrefs)
  val sort by model.packSort.collectAsStateWithLifecycle()
  val source by model.browserSource.collectAsStateWithLifecycle()
  val needsUpdate by model.iconPackUpdateNeeded.collectAsStateWithLifecycle()
  val updateAssessment by model.iconPackUpdateAssessment.collectAsStateWithLifecycle()
  val sourceUpdated by model.activeInstalledPackUpdated.collectAsStateWithLifecycle()
  val currentFingerprint by model.currentPackBuildFingerprint.collectAsStateWithLifecycle()
  val activeTheme = runtime.report?.takeIf {
    it.isFresh(android.os.SystemClock.elapsedRealtime()) && !runtime.readFailed && !runtime.timedOut
  }?.iconTheme
  val activeFallbackSource = model.currentFallbackSource(runtime.report?.iconTheme, state, preferences.colorOsComponents)
  val pending = pendingNativeApplication(
    state = state,
    activeId = runtime.report?.iconTheme?.localId,
    fallback = preferences.systemIconFallback,
    expectedBaseSourceId = activeFallbackSource?.id,
    expectedFingerprint = currentFingerprint,
  )
  val activeId = activeTheme?.localId
  val updateReason = if (section == "home" && pending == null && needsUpdate) {
    formatIconPackUpdateReason(updateAssessment)
  } else null
  val readiness = nativeIconImportReadiness(framework, runtime)
  val importReady = readiness.isReady
  val activePackId = remember(activeId, state.nativeSources, state.nativeAssociations) {
    activeCatalogPackId(activeId, state)
  }
  var query by rememberSaveable(section) { mutableStateOf("") }
  val isCatalogSection = section != "home" && section != "library" && section != "builtin" && section != "coloros"
  val projection = if (isCatalogSection) {
    rememberIconPackCatalogProjection(state, section, activePackId, query, sort, filter)
  } else null
  val cards = projection?.cards.orEmpty()
  val total = projection?.total ?: 0
  var removingPack by remember { mutableStateOf<IconPackDescriptor?>(null) }
  var confirmRemoval by remember { mutableStateOf(false) }
  var showDarkModeSheet by rememberSaveable(section) { mutableStateOf(false) }
  val hasNativePackInSection = section == "imported" && state.packs.any {
    it.pack.source is IconPackSource.Imported &&
      (it.pack.format == os.kei.hyper.home.iconpack.IconPackFormat.MIUI_MTZ ||
        it.pack.format == os.kei.hyper.home.iconpack.IconPackFormat.MIUI_ICONS)
  }
  val busy = state.importing || state.nativeImporting != null || state.removing != null
  val sectionLoading = state.isSectionLoading(section)

  Os4LazyColumn(
    state = listState,
    modifier = modifier,
    contentPadding = padding,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    when (section) {
      "home" -> {
        item("native") {
          val statusBadge = when {
            pending != null -> stringResource(R.string.pack_pending_apply)
            sourceUpdated -> stringResource(R.string.pack_source_updated_short)
            needsUpdate -> stringResource(R.string.pack_update_available_short)
            else -> null
          }
          val colorOsFallbackCount = source?.generation?.colorOsPackages?.size?.takeIf { it > 0 } ?: 0
          val activePack = rememberActiveIconPackSummary(
            theme = activeTheme,
            packs = state,
            fallback = preferences.systemIconFallback,
            updateNeeded = needsUpdate,
            sourceUpdated = sourceUpdated,
            expectedBaseSourceId = activeFallbackSource?.id,
            expectedFingerprint = currentFingerprint,
          )
          val staticModeBadge = when (activeTheme?.staticAppearanceMode) {
            os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.LIGHT,
            os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.DARK ->
              stringResource(R.string.icon_pack_static_appearance_active_badge)
            os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY ->
              stringResource(R.string.icon_pack_static_appearance_paused_badge)
            else -> null
          }
          SystemIconThemeCard(
            runtime = runtime,
            activePack = activePack,
            statusBadge = statusBadge,
            statusDetail = updateReason,
            staticAppearanceBadge = staticModeBadge,
            colorOsFallbackCount = colorOsFallbackCount,
            appliedFallback = source?.systemFallback,
            selectedFallback = preferences.systemIconFallback,
            onRefresh = { model.refresh(3) },
          )
        }
        if (!readiness.isReady) {
          item("home-import-readiness") {
            IconPackImportReadinessBanner(model, framework, runtime)
          }
        }
        val homeAlert = activeIconPackImportAlert(state, activeLocalId = activeId)
        if (homeAlert.hasContent) {
          item("home-import-alert") {
            IconPackImportFailureBanner(
              state = state,
              result = homeAlert.result,
              errorText = homeAlert.errorText,
              autoApplyIssue = homeAlert.autoApplyIssue,
              manualThemeFallback = preferences.manualThemeFallback,
              onRecheck = model::recheckNativeIconImport,
              onDismiss = model::dismissIconPackImportFailure,
              rechecking = state.nativeRechecking,
              onAbandon = model::abandonPendingNativeImport.takeIf {
                canAbandonPendingImport(
                  state.nativeImportingStartedAt,
                  homeAlert.result?.status,
                  framework.connected,
                  android.os.SystemClock.elapsedRealtime(),
                )
              },
            )
          }
        }
        if (activeTheme?.source == os.kei.hyper.home.status.SystemIconThemeReport.Source.DEFAULT) {
          item("system-appearance") {
            PackInfoCard(
              stringResource(R.string.pack_system_appearance_note),
              Modifier.testTag("icon-packs.system-appearance-note"),
            )
          }
        }
        item("sections") {
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            PackNavigationRow(
              stringResource(R.string.icon_pack_library),
              stringResource(R.string.pack_library_summary),
              MiuixIcons.Symbol.Item.toCachedImageVector(),
              Os4BadgePalette.Blue,
            ) { onNavigate("library") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.navigation_monet),
              stringResource(R.string.pack_monet_summary),
              actionIcon(PageActionIcon.MONET),
              Os4BadgePalette.Purple,
            ) { onNavigate("monet") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.pack_completion_title),
              when {
                pending != null -> stringResource(R.string.pack_pending_apply_hint)
                updateReason != null -> updateReason
                needsUpdate -> stringResource(R.string.pack_completion_update_hint)
                else -> stringResource(R.string.pack_completion_hint)
              },
              MiuixIcons.Symbol.Layers.toCachedImageVector(),
              Os4BadgePalette.Pink,
            ) { onNavigate("fallback") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.ai_hd_icon_title),
              stringResource(R.string.ai_hd_icon_entry_summary),
              MiuixIcons.Symbol.SunFill.toCachedImageVector(),
              Os4BadgePalette.Indigo,
            ) { onNavigate("ai-hd-icons") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.pack_action_settings),
              stringResource(R.string.pack_action_settings_summary),
              MiuixIcons.Symbol.Settings.toCachedImageVector(),
              Os4BadgePalette.Teal,
            ) { onNavigate("settings") }
          }
        }
      }
      "library" -> {
        item("sources") {
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            PackNavigationRow(
              stringResource(R.string.pack_builtin),
              stringResource(R.string.pack_builtin_summary),
              MiuixIcons.Symbol.Phone.toCachedImageVector(),
              Os4BadgePalette.Teal,
            ) { onNavigate("builtin") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.perfect_icons_title),
              stringResource(R.string.perfect_icons_library_summary),
              MiuixIcons.Symbol.Theme.toCachedImageVector(),
              Os4BadgePalette.Pink,
            ) { onNavigate("perfect") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.apple_pack_title),
              stringResource(R.string.apple_pack_summary),
              MiuixIcons.Symbol.Iphone.toCachedImageVector(),
              Os4BadgePalette.Blue,
            ) { onNavigate("apple") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.pack_installed),
              stringResource(R.string.pack_installed_summary),
              MiuixIcons.Symbol.GridView.toCachedImageVector(),
              Os4BadgePalette.Purple,
            ) { onNavigate("installed") }
            Os4InsetDivider()
            PackNavigationRow(
              stringResource(R.string.pack_imported),
              stringResource(R.string.pack_imported_summary),
              MiuixIcons.Symbol.Folder.toCachedImageVector(),
              Os4BadgePalette.Gold,
            ) { onNavigate("imported") }
          }
        }
      }
      "builtin" -> {
        item("hyperos") { HyperOsPackCard(framework.snapshot?.activeLauncherPackage) }
        item("system-appearance") {
          PackInfoCard(
            stringResource(R.string.pack_system_appearance_note),
            Modifier.testTag("icon-packs.builtin-system-appearance-note"),
          )
        }
      }
      "coloros" -> {
        item("settings") { ColorOsSettings(model, onOpenDarkMode = { showDarkModeSheet = true }) }
      }
      else -> {
        item("search") {
          Column(Modifier.fillMaxWidth().os4ContentSize()) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Os4SearchField(
                query = query,
                onQueryChange = { query = it },
                modifier = Modifier.weight(1f),
                inputModifier = Modifier.testTag("packs.search"),
                label = stringResource(R.string.icon_pack_search),
              )
              val description = stringResource(R.string.pack_list_result_count, cards.size, total)
              MetadataPill(
                if (cards.size == total) "$total" else "${cards.size}/$total",
                MiuixTheme.colorScheme.primary,
                Modifier.testTag("packs.count").clearAndSetSemantics { contentDescription = description },
              )
            }
            Os4AnimatedVisibility(filter.isActive) {
              Row(
                Modifier.fillMaxWidth().padding(top = 8.dp).testTag("icon-packs.filter-summary"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Text(
                    packListFilterSummary(filter),
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                  )
                }
                TextButton(
                  text = stringResource(R.string.pack_list_filter_reset),
                  onClick = onFilterReset,
                  modifier = Modifier.testTag("icon-packs.reset-filter"),
                )
              }
            }
          }
        }
        item("appearance") {
          Column(Modifier.fillMaxWidth().os4ContentSize()) {
            IconPackDarkModeCard(
              surface = IconPackDarkModeSurface.STANDARD,
              appearance = preferences.iconPackAppearance,
              darkDimming = preferences.darkIconDimmingConfig,
              staticAppearance = preferences.staticAppearanceIcons,
              enabled = state.nativeImporting == null,
              hasNativePacks = hasNativePackInSection,
              onOpen = { showDarkModeSheet = true },
            )
            Os4AnimatedVisibility(!state.importing && state.importName != null) {
              PackInfoCard(
                stringResource(R.string.icon_pack_imported_name, state.importName.orEmpty()),
                Modifier.padding(top = 12.dp).testTag("packs.file-import.status"),
              )
            }
            val catalogAlert = if (state.importing) IconPackImportAlertState() else activeIconPackImportAlert(
              state = state,
              activeLocalId = activeId,
              matchesSourceId = { sourceId ->
                val base = os.kei.hyper.home.data.SystemIconFallback.baseSourceId(sourceId)
                when (section) {
                  "installed" -> base.startsWith("installed:")
                  "imported" -> state.packs.any {
                    it.pack.source is os.kei.hyper.home.iconpack.IconPackSource.Imported && it.pack.id == base
                  }
                  else -> true
                }
              },
            )
            if (!readiness.isReady) {
              Box(Modifier.padding(top = 12.dp)) {
                IconPackImportReadinessBanner(model, framework, runtime)
              }
            }
            Os4AnimatedVisibility(catalogAlert.hasContent) {
              if (catalogAlert.hasContent) {
                Box(Modifier.padding(top = 12.dp)) {
                  IconPackImportFailureBanner(
                    state = state,
                    result = catalogAlert.result,
                    errorText = catalogAlert.errorText,
                    autoApplyIssue = catalogAlert.autoApplyIssue,
                    manualThemeFallback = preferences.manualThemeFallback,
                    onRecheck = model::recheckNativeIconImport,
                    onDismiss = model::dismissIconPackImportFailure,
                    rechecking = state.nativeRechecking,
                    onAbandon = model::abandonPendingNativeImport.takeIf {
                      canAbandonPendingImport(
                        state.nativeImportingStartedAt,
                        catalogAlert.result?.status,
                        framework.connected,
                        android.os.SystemClock.elapsedRealtime(),
                      )
                    },
                  )
                }
              }
            }
          }
        }
        items(cards, key = { it.pack.id }, contentType = { "pack" }) { card ->
          val isCurrent = card.pack.id == activePackId
          val sourceId = preferences.systemIconFallback.sourceId(card.pack.id)
          IconPackCard(
            card = card,
            previews = model.packPreviews,
            appearance = preferences.iconPackAppearance,
            nativeId = state.nativeAssociations[sourceId],
            current = isCurrent,
            importing = state.nativeImporting == sourceId,
            enabled = importReady && !busy,
            result = state.nativeResult?.takeIf { it.sourceId == sourceId },
            onImport = { model.importNativeIconPack(card.pack) },
            onRecheck = model::recheckNativeIconImport,
            updateNeeded = isCurrent && needsUpdate && pending == null,
            sourceUpdated = isCurrent && sourceUpdated && pending == null,
            manualThemeFallback = preferences.manualThemeFallback,
            darkIconDimming = preferences.darkIconDimmingConfig,
            onRemove = if (card.pack.source is IconPackSource.Imported) ({
              removingPack = card.pack
              confirmRemoval = true
            }) else null,
            removeEnabled = !busy && !sectionLoading,
            removing = state.removing == card.pack.id,
            modifier = Modifier.animateItem(),
          )
        }
        if (!sectionLoading && (state.scanned || state.loading) && cards.isEmpty()) item("empty") {
          PackInfoCard(
            stringResource(if (filter.isActive) R.string.pack_list_filter_empty
            else if (query.isBlank()) R.string.icon_pack_empty else R.string.icon_pack_search_empty),
            Modifier.animateItem().testTag("icon-packs.empty"),
          )
        }
      }
    }
    item("feedback") {
      IconPackRefreshFeedback(model, section)
    }
  }
  if (isCatalogSection || section == "coloros") {
    val activeColorOsStyle = preferences.colorOsStyle.takeUnless { it.usesMonet }
      ?: os.kei.hyper.home.data.ColorOsStyle.CLASSIC
    val colorOsCard = if (section == "coloros") {
      state.packs.firstOrNull { it.pack.builtinKey == activeColorOsStyle.builtinKey(preferences.colorOsArtPlus) }
    } else null
    val darkModeSurface = when {
      section == "coloros" && activeColorOsStyle == os.kei.hyper.home.data.ColorOsStyle.NIGHT_SHADOW ->
        IconPackDarkModeSurface.COLOR_OS_NIGHT_SHADOW
      section == "coloros" -> IconPackDarkModeSurface.COLOR_OS
      else -> IconPackDarkModeSurface.STANDARD
    }
    IconPackDarkModeSheet(
      show = showDarkModeSheet,
      onDismiss = { showDarkModeSheet = false },
      surface = darkModeSurface,
      appearance = preferences.iconPackAppearance,
      darkDimming = preferences.darkIconDimmingConfig,
      staticAppearance = preferences.staticAppearanceIcons,
      onAppearanceChange = model.preferences::setIconPackAppearance,
      onDarkDimmingChange = model.preferences::setDarkIconDimmingConfig,
      onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons,
      globalEnabled = state.nativeImporting == null,
      hasNativePacks = hasNativePackInSection,
      previewContent = if (section == "coloros" && colorOsCard != null &&
        activeColorOsStyle != os.kei.hyper.home.data.ColorOsStyle.NIGHT_SHADOW
      ) {
        {
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
              "ColorOS · ${stringResource(colorOsStyleLabel(activeColorOsStyle))}",
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
              colorOsCard.previewEntries.take(4).forEach { entry ->
                PackIconPair(
                  colorOsCard.pack,
                  entry,
                  model.packPreviews,
                  preferences.iconPackAppearance,
                  Modifier.weight(1f),
                  compact = true,
                  darkIconDimming = preferences.darkIconDimmingConfig,
                )
              }
            }
          }
        }
      } else null,
    )
  }
  PackRemovalDialogHost(
    show = confirmRemoval,
    pack = removingPack,
    busy = busy,
    onDismiss = { confirmRemoval = false },
    onDismissFinished = { removingPack = null },
    onConfirmRemove = {
      confirmRemoval = false
      removingPack?.let(model::removeImportedIconPack)
    },
  )
}

@Composable
private fun PackRemovalDialogHost(
  show: Boolean,
  pack: IconPackDescriptor?,
  busy: Boolean,
  onDismiss: () -> Unit,
  onDismissFinished: () -> Unit,
  onConfirmRemove: () -> Unit,
) {
  Os4ActionDialog(
    show = show,
    onDismissRequest = onDismiss,
    title = stringResource(R.string.pack_remove_title),
    summary = pack?.displayName.orEmpty(),
    icon = actionIcon(PageActionIcon.CLEAR),
    onDismissFinished = onDismissFinished,
    details = {
      Text(
        stringResource(R.string.pack_remove_message),
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    },
    actions = listOf(
      Os4DialogAction(stringResource(R.string.logs_cancel), onClick = onDismiss),
      Os4DialogAction(
        stringResource(R.string.pack_remove_action),
        onClick = onConfirmRemove,
        role = GlassDialogButtonRole.Destructive,
        enabled = show && !busy,
        tag = "packs.remove.confirm",
      ),
    ),
  )
}

@Composable
private fun PackNavigationRow(
  title: String,
  summary: String,
  icon: ImageVector,
  tint: Color = MiuixTheme.colorScheme.primary,
  onClick: () -> Unit,
) {
  Os4NavigationRow(title = title, summary = summary, icon = icon, tint = tint, onClick = onClick)
}
