package os.kei.hyper.home.ui.main

import android.text.format.Formatter
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import os.kei.hyper.home.ui.components.Os4BadgePalette
import top.yukonga.miuix.kmp.squircle.squircleBorder
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.libxposed.service.HookedTarget
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.Os4ExplainedSwitchPreference
import os.kei.hyper.home.ui.components.os4Clickable
import os.kei.hyper.home.ui.components.KeiHomeIconButton
import os.kei.hyper.home.ui.components.Os4ActionDialog
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DialogAction
import os.kei.hyper.home.ui.components.Os4LazyColumn
import os.kei.hyper.home.ui.components.Os4Motion
import os.kei.hyper.home.ui.components.Os4ShimmerPlaceholder
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.os4ContentSize
import os.kei.hyper.home.ui.components.rememberOs4PressSource
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.IconPackPreviews
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.status.FrameworkTarget
import os.kei.hyper.home.status.openNativeThemeDetail
import os.kei.hyper.home.status.NativeIconImportReport
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.glass.glassPress
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.FolderOutline
import top.yukonga.miuix.kmp.icon.glass.GridView
import top.yukonga.miuix.kmp.icon.glass.Iphone
import top.yukonga.miuix.kmp.icon.glass.Item
import top.yukonga.miuix.kmp.icon.glass.Layers
import top.yukonga.miuix.kmp.icon.glass.Phone
import top.yukonga.miuix.kmp.icon.glass.SettingsOutline
import top.yukonga.miuix.kmp.icon.glass.Theme

@Composable
internal fun IconPacksPage(model: HomeViewModel, listState: LazyListState, padding: PaddingValues,
  modifier: Modifier, section: String = "home", onNavigate: (String) -> Unit = {},
  filter: IconPackCatalogFilter = IconPackCatalogFilter(), onFilterReset: () -> Unit = {}) {
  val state by model.iconPacks.collectAsStateWithLifecycle()
  val runtime by model.runtime.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val sort by model.packSort.collectAsStateWithLifecycle()
  val source by model.browserSource.collectAsStateWithLifecycle()
  val needsUpdate by model.iconPackUpdateNeeded.collectAsStateWithLifecycle()
  val sourceUpdated by model.activeInstalledPackUpdated.collectAsStateWithLifecycle()
  val currentFingerprint by model.currentPackBuildFingerprint.collectAsStateWithLifecycle()
  val activeTheme = runtime.report?.takeIf { it.isFresh(android.os.SystemClock.elapsedRealtime()) &&
    !runtime.readFailed && !runtime.timedOut }?.iconTheme
  val activeFallbackSource = model.currentFallbackSource(runtime.report?.iconTheme, state, preferences.colorOsComponents)
  val pending = pendingNativeApplication(
    state = state,
    activeId = runtime.report?.iconTheme?.localId,
    fallback = preferences.systemIconFallback,
    expectedBaseSourceId = activeFallbackSource?.id,
    expectedFingerprint = currentFingerprint,
  )
  var query by rememberSaveable(section) { mutableStateOf("") }
  val activeId = activeTheme?.localId
  val importReady = framework.connected && framework.snapshot?.themesInScope == true &&
    runtime.report?.moduleVersion == BuildConfig.VERSION_CODE.toLong() && !runtime.readFailed && !runtime.timedOut
  val activePackId = remember(activeId, state.nativeSources, state.nativeAssociations) {
    activeCatalogPackId(activeId, state)
  }
  val projection = rememberIconPackCatalogProjection(state, section, activePackId, query, sort, filter)
  val cards = projection.cards
  val total = projection.total
  var removingPack by remember { mutableStateOf<IconPackDescriptor?>(null) }
  var confirmRemoval by remember { mutableStateOf(false) }
  val busy = state.importing || state.nativeImporting != null || state.removing != null
  val sectionLoading = state.isSectionLoading(section)
  Os4LazyColumn(state = listState, modifier = modifier, contentPadding = padding,
    verticalArrangement = Arrangement.spacedBy(12.dp)) {
    when (section) {
      "home" -> {
        item("native") {
          val badges = buildList {
            if (pending != null) add(stringResource(R.string.pack_pending_apply))
            else if (sourceUpdated) add(stringResource(R.string.pack_source_updated_short))
            else if (needsUpdate) add(stringResource(R.string.pack_update_available_short))
            source?.generation?.colorOsPackages?.size?.let { count ->
              if (count > 0) add(stringResource(R.string.coloros_fallback_applied, count))
            }
            val applied = source?.systemFallback
            add(if (applied != null) stringResource(
              if (applied.style.isPerfect) R.string.perfect_completion_applied else R.string.system_fallback_applied,
              if (applied.style.isPerfect) requireNotNull(applied.style.perfectStyle) else systemFallbackName(applied.style),
              applied.names.size)
            else stringResource(R.string.pack_completion_selected,
              systemFallbackName(preferences.systemIconFallback)))
          }
          val activePack = rememberActiveIconPackSummary(
            theme = activeTheme,
            packs = state,
            fallback = preferences.systemIconFallback,
            updateNeeded = needsUpdate,
            sourceUpdated = sourceUpdated,
            expectedBaseSourceId = activeFallbackSource?.id,
            expectedFingerprint = currentFingerprint,
          )
          SystemIconThemeCard(runtime, badges, activePack) { model.refresh(3) }
        }
        val homeFailure = state.nativeResult?.takeIf {
          (!it.imported || it.convertedReady == false) && !state.preparing &&
            (it.pending || state.nativeImporting == null)
        }
        val homeError = state.error?.takeIf { it.isNotBlank() && !state.preparing }
        if (homeFailure != null || homeError != null) {
          item("home-import-alert") {
            IconPackImportFailureBanner(
              state = state,
              result = homeFailure,
              errorText = homeError,
              manualThemeFallback = preferences.manualThemeFallback,
              onRecheck = model::recheckNativeIconImport,
              onDismiss = model::dismissIconPackImportFailure,
            )
          }
        }
        if (activeTheme?.source == os.kei.hyper.home.status.SystemIconThemeReport.Source.DEFAULT) {
          item("system-appearance") {
            PackInfoCard(stringResource(R.string.pack_system_appearance_note),
              Modifier.testTag("icon-packs.system-appearance-note"))
          }
        }
        item("sections") {
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            PackNavigationRow(stringResource(R.string.icon_pack_library),
              stringResource(R.string.pack_library_summary), MiuixIcons.Glass.Item,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Blue) { onNavigate("library") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.navigation_monet),
              stringResource(R.string.pack_monet_summary), actionIcon(PageActionIcon.MONET),
              os.kei.hyper.home.ui.components.Os4BadgePalette.Purple) { onNavigate("monet") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.pack_completion_title),
              stringResource(if (pending != null) R.string.pack_pending_apply_hint
                else if (needsUpdate) R.string.pack_completion_update_hint else R.string.pack_completion_hint),
              MiuixIcons.Glass.Layers,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Pink) { onNavigate("fallback") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.pack_action_settings),
              stringResource(R.string.pack_action_settings_summary), MiuixIcons.Glass.SettingsOutline,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Teal) { onNavigate("settings") }
          }
        }
      }
      "library" -> {
        item("sources") {
          Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
            PackNavigationRow(stringResource(R.string.pack_builtin),
              stringResource(R.string.pack_builtin_summary), MiuixIcons.Glass.Phone,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Teal) { onNavigate("builtin") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.perfect_icons_title),
              stringResource(R.string.perfect_icons_library_summary), MiuixIcons.Glass.Theme,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Pink) { onNavigate("perfect") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.apple_pack_title),
              stringResource(R.string.apple_pack_summary), MiuixIcons.Glass.Iphone,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Blue) { onNavigate("apple") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.pack_installed),
              stringResource(R.string.pack_installed_summary), MiuixIcons.Glass.GridView,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Purple) { onNavigate("installed") }
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            PackNavigationRow(stringResource(R.string.pack_imported),
              stringResource(R.string.pack_imported_summary), MiuixIcons.Glass.FolderOutline,
              os.kei.hyper.home.ui.components.Os4BadgePalette.Gold) { onNavigate("imported") }
          }
        }
      }
      "builtin" -> {
        item("hyperos") { HyperOsPackCard() }
        item("system-appearance") {
          PackInfoCard(stringResource(R.string.pack_system_appearance_note),
            Modifier.testTag("icon-packs.builtin-system-appearance-note"))
        }
      }
      "coloros" -> {
        item("settings") { ColorOsSettings(model) }
      }
      else -> {
        item("search") {
          Column(Modifier.fillMaxWidth().os4ContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp)) {
              Os4SearchField(query = query, onQueryChange = { query = it },
                modifier = Modifier.weight(1f), inputModifier = Modifier.testTag("packs.search"),
                label = stringResource(R.string.icon_pack_search))
              val description = stringResource(R.string.pack_list_result_count, cards.size, total)
              MetadataPill(if (cards.size == total) "$total" else "${cards.size}/$total",
                MiuixTheme.colorScheme.primary, Modifier.testTag("packs.count").clearAndSetSemantics {
                  contentDescription = description
                })
            }
            Os4AnimatedVisibility(filter.isActive) {
              Row(Modifier.fillMaxWidth().padding(top = 8.dp).testTag("icon-packs.filter-summary"),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                  Text(packListFilterSummary(filter),
                    style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.primary)
                }
                TextButton(text = stringResource(R.string.pack_list_filter_reset),
                  onClick = onFilterReset, modifier = Modifier.testTag("icon-packs.reset-filter"))
              }
            }
          }
        }
        item("appearance") {
          Column(Modifier.fillMaxWidth().os4ContentSize()) {
            IconPackAppearancePreference(preferences.iconPackAppearance,
              model.preferences::setIconPackAppearance, state.nativeImporting == null, compact = true,
              staticAppearance = preferences.staticAppearanceIcons,
              onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons)
            Os4AnimatedVisibility(!state.importing && state.importName != null) {
              PackInfoCard(stringResource(R.string.icon_pack_imported_name, state.importName.orEmpty()),
                Modifier.padding(top = 12.dp).testTag("packs.file-import.status"))
            }
            val listError = state.error?.takeIf { it.isNotBlank() && !state.preparing && !state.importing }
            Os4AnimatedVisibility(listError != null) {
              if (listError != null) {
                Box(Modifier.padding(top = 12.dp)) {
                  IconPackImportFailureBanner(
                    state = state,
                    result = null,
                    errorText = listError,
                    manualThemeFallback = preferences.manualThemeFallback,
                    onRecheck = model::recheckNativeIconImport,
                    onDismiss = model::dismissIconPackImportFailure,
                  )
                }
              }
            }
          }
        }
        items(cards, key = { it.pack.id }, contentType = { "pack" }) { card ->
          val isCurrent = card.pack.id == activePackId
          IconPackCard(card, model.packPreviews, preferences.iconPackAppearance,
            state.nativeAssociations[preferences.systemIconFallback.sourceId(card.pack.id)],
            isCurrent, state.nativeImporting == preferences.systemIconFallback.sourceId(card.pack.id),
            importReady && !busy,
            state.nativeResult?.takeIf { it.sourceId == preferences.systemIconFallback.sourceId(card.pack.id) },
            onImport = { model.importNativeIconPack(card.pack) }, onRecheck = model::recheckNativeIconImport,
            updateNeeded = isCurrent && needsUpdate && pending == null,
            sourceUpdated = isCurrent && sourceUpdated && pending == null,
            manualThemeFallback = preferences.manualThemeFallback,
            onRemove = if (card.pack.source is IconPackSource.Imported) ({
              removingPack = card.pack
              confirmRemoval = true
            }) else null, removeEnabled = !busy && !sectionLoading,
            removing = state.removing == card.pack.id,
            modifier = Modifier.animateItem())
        }
        if (!sectionLoading && (state.scanned || state.loading) && cards.isEmpty()) item("empty") {
          PackInfoCard(stringResource(if (filter.isActive) R.string.pack_list_filter_empty
            else if (query.isBlank()) R.string.icon_pack_empty else R.string.icon_pack_search_empty),
            Modifier.animateItem().testTag("icon-packs.empty"))
        }
      }
    }
    item("feedback") {
      IconPackRefreshFeedback(model, section)
    }
  }
  Os4ActionDialog(confirmRemoval, { confirmRemoval = false },
    title = stringResource(R.string.pack_remove_title),
    summary = removingPack?.displayName.orEmpty(),
    icon = actionIcon(PageActionIcon.CLEAR),
    onDismissFinished = { removingPack = null },
    details = { Text(stringResource(R.string.pack_remove_message),
      style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary) },
    actions = listOf(
      Os4DialogAction(stringResource(R.string.logs_cancel), onClick = { confirmRemoval = false }),
      Os4DialogAction(stringResource(R.string.pack_remove_action), onClick = {
        confirmRemoval = false
        removingPack?.let(model::removeImportedIconPack)
      }, role = GlassDialogButtonRole.Destructive, enabled = confirmRemoval && !busy,
        tag = "packs.remove.confirm"),
    ))
}

@Composable
private fun PackNavigationRow(
  title: String,
  summary: String,
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  tint: Color = MiuixTheme.colorScheme.primary,
  onClick: () -> Unit,
) {
  os.kei.hyper.home.ui.components.Os4NavigationRow(
    title = title,
    summary = summary,
    icon = icon,
    tint = tint,
    onClick = onClick,
  )
}

@Composable
internal fun IconPackAppearancePreference(
  appearance: IconPackAppearance,
  onChange: (IconPackAppearance) -> Unit,
  enabled: Boolean,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  staticAppearance: Boolean = false,
  onStaticAppearanceChange: ((Boolean) -> Unit)? = null,
) {
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      IconPackAppearanceControl(appearance, onChange, enabled, compact, compactNote = compact)
      Os4AnimatedVisibility(appearance == IconPackAppearance.SYSTEM && onStaticAppearanceChange != null) {
        onStaticAppearanceChange?.let { onChangeStatic ->
          Os4ExplainedSwitchPreference(title = stringResource(R.string.icon_pack_static_appearance),
            summary = stringResource(R.string.icon_pack_static_appearance_summary),
            explanation = stringResource(R.string.icon_pack_static_appearance_help),
            checked = staticAppearance, enabled = enabled,
            tag = "icon-packs.static-appearance",
            onCheckedChange = onChangeStatic)
        }
      }
      if (!compact) Text(stringResource(R.string.icon_pack_appearance_update_note),
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
    }
  }
}

@Composable
internal fun IconPackAppearanceControl(
  appearance: IconPackAppearance,
  onChange: (IconPackAppearance) -> Unit,
  enabled: Boolean,
  compact: Boolean = false,
  compactNote: Boolean = false,
) {
  val system = stringResource(R.string.icon_pack_appearance_system)
  val light = stringResource(R.string.icon_pack_appearance_light)
  val dark = stringResource(R.string.icon_pack_appearance_dark)
  val dim = stringResource(R.string.icon_pack_appearance_dim)
  val items = remember(system, light, dark, dim) {
    listOf(system, light, dark, dim).map { DropdownItem(text = it) }
  }
  OverlaySpinnerPreference(
    title = stringResource(R.string.icon_pack_appearance_title),
    summary = when {
      compactNote -> stringResource(R.string.icon_pack_appearance_short_note)
      compact -> null
      else -> stringResource(R.string.icon_pack_appearance_summary)
    },
    items = items,
    selectedIndex = appearance.ordinal,
    onSelectedIndexChange = { onChange(IconPackAppearance.entries[it]) },
    enabled = enabled,
    modifier = Modifier.testTag("icon-packs.appearance"),
  )
}

@Composable
internal fun ThemeEffectsCard(
  state: ThemeEffectsUiState,
  framework: FrameworkUiState,
  onCheckedChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
  showStatus: Boolean = true,
) {
  val scopeChecking = framework.desktopScopeChecking()
  val snapshot = framework.snapshot.takeIf { framework.connected && !framework.readFailed && !scopeChecking }
  val inScope = framework.themeEffectsInScope()
  val available = inScope && !scopeChecking && !state.unavailable
  val enabled = available && state.savedChoice != null && !state.loading && !state.saving && !state.readFailed
  val targetStatuses = listOfNotNull(
    snapshot?.takeIf { it.systemInScope }?.let {
      stringResource(R.string.theme_effects_system_target_status, stringResource(themeEffectsTargetStatus(it.target)))
    },
    snapshot?.takeIf { it.systemUiInScope }?.let {
      stringResource(R.string.theme_effects_system_ui_target_status, stringResource(themeEffectsTargetStatus(it.systemUiTarget)))
    },
  )
  val scopeGuidance = when {
    snapshot == null || !inScope -> null
    !snapshot.systemUiInScope -> R.string.theme_effects_system_ui_scope_needed
    !snapshot.systemInScope -> R.string.theme_effects_system_scope_needed
    else -> null
  }
  val status = when {
    framework.readFailed -> stringResource(R.string.theme_effects_framework_failed)
    state.saving -> stringResource(R.string.theme_effects_saving)
    state.saveFailed -> stringResource(R.string.theme_effects_save_failed)
    state.readFailed -> stringResource(R.string.theme_effects_read_failed)
    scopeChecking -> stringResource(R.string.theme_effects_loading)
    !framework.connected -> stringResource(R.string.theme_effects_disconnected)
    snapshot == null -> stringResource(R.string.theme_effects_loading)
    !inScope -> stringResource(R.string.theme_effects_scope_needed)
    state.unavailable -> stringResource(R.string.theme_effects_unavailable)
    state.loading || state.savedChoice == null -> stringResource(R.string.theme_effects_loading)
    else -> stringResource(R.string.theme_effects_status,
      stringResource(if (state.savedChoice) R.string.theme_effects_saved_on else R.string.theme_effects_saved_off),
      targetStatuses.joinToString(" · "))
  }
  val statusColor by animateColorAsState(
    if (framework.readFailed || state.saveFailed || state.readFailed) MiuixTheme.colorScheme.error
    else MiuixTheme.colorScheme.onSurfaceSecondary,
    Os4Motion.colorSpring(),
    label = "theme-effects-status-color",
  )
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    Column {
      Os4ExplainedSwitchPreference(
        title = stringResource(R.string.theme_effects_title),
        summary = stringResource(R.string.theme_effects_summary),
        explanation = stringResource(R.string.theme_effects_help),
        checked = state.savedChoice == true,
        enabled = enabled,
        onCheckedChange = onCheckedChange,
        tag = "theme-effects.switch",
      )
      Os4AnimatedVisibility(showStatus || state.readFailed || state.saveFailed || scopeGuidance != null) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp)) {
          if (showStatus) Text(status, style = MiuixTheme.textStyles.footnote2, color = statusColor)
          Os4AnimatedVisibility(state.readFailed || state.saveFailed) {
            TextButton(stringResource(R.string.theme_effects_resave_off),
              onClick = { onCheckedChange(false) },
              enabled = available && state.canSaveThemeEffects(false),
              modifier = Modifier.testTag("theme-effects.resave-off"))
          }
          Os4AnimatedVisibility(scopeGuidance != null) {
            scopeGuidance?.let { guidance ->
              Text(stringResource(guidance),
                style = MiuixTheme.textStyles.footnote2, color = MiuixTheme.colorScheme.onSurfaceSecondary)
            }
          }
        }
      }
      DesktopSettingProgress(if (state.saving) DesktopFeatureStatus.SAVING else DesktopFeatureStatus.ACCEPTED,
        Modifier.testTag("desktop.feature.icon-effects.progress"))
    }
  }
}

// Framework target state confirms module loading, not a native hook or preference ACK.
private fun themeEffectsTargetStatus(target: FrameworkTarget?): Int = when {
  target?.state == HookedTarget.State.FAILED -> R.string.theme_effects_target_failed
  target?.state == HookedTarget.State.UP_TO_DATE &&
    target.loadedVersionCode == BuildConfig.VERSION_CODE.toLong() -> R.string.theme_effects_target_loaded
  else -> R.string.theme_effects_target_pending
}

@Composable
internal fun IconPackCard(card: IconPackCardData, previews: IconPackPreviewRepository,
  appearance: IconPackAppearance, nativeId: String?, current: Boolean, importing: Boolean, enabled: Boolean,
  result: NativeIconImportReport?, onImport: () -> Unit, onRecheck: () -> Unit,
  metadataContent: @Composable (() -> Unit)? = null,
  updateNeeded: Boolean = false, sourceUpdated: Boolean = false,
  onRemove: (() -> Unit)? = null, removeEnabled: Boolean = true, removing: Boolean = false,
  manualThemeFallback: Boolean = false, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val pack = card.pack
  val generated = pack.source is IconPackSource.Generated || result?.convertedReady == false
  val native = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS
  val previewAppearance = if (native) IconPackAppearance.SYSTEM else appearance
  Card(modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(14.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        val removingLabel = stringResource(R.string.pack_removing)
        Text(pack.displayName, style = MiuixTheme.textStyles.body1, maxLines = 2,
          overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (onRemove != null) KeiHomeIconButton(onClick = onRemove, enabled = removeEnabled,
          modifier = Modifier.testTag("pack.remove.${pack.id}").semantics {
            if (removing) contentDescription = removingLabel
          }) {
          Crossfade(targetState = removing, animationSpec = tween(160), label = "pack-remove-icon") { isRemoving ->
            Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
              if (isRemoving) CircularProgressIndicator(size = 20.dp, strokeWidth = 2.dp)
              else Icon(actionIcon(PageActionIcon.CLEAR), stringResource(R.string.pack_remove_named, pack.displayName),
                Modifier.size(22.dp), tint = MiuixTheme.colorScheme.error)
            }
          }
        }
      }
      FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val installed = pack.source as? IconPackSource.Installed
        val imported = pack.source as? IconPackSource.Imported
        val generatedSource = pack.source as? IconPackSource.Generated
        val isGenerated = generatedSource != null || imported?.record?.generatedBy != null
        val source = stringResource(when {
          installed != null -> R.string.icon_pack_installed
          isGenerated -> R.string.icon_pack_generated
          pack.source is IconPackSource.Builtin -> R.string.pack_source_kind_builtin
          else -> R.string.icon_pack_imported
        })
        val version = (installed?.versionName ?: pack.description.version)?.trim()
          ?.takeUnless(os.kei.hyper.home.iconpack.KeiHomePackVersion::isPlaceholder)?.take(40)
        MetadataPill(if (version == null) source else "$source · $version", MiuixTheme.colorScheme.onSurfaceSecondary)
        val packTimestamp = (generatedSource?.createdAt ?: imported?.record?.importedAt ?: 0L).takeIf { it > 0L }
        if (packTimestamp != null) {
          val relative = dashboardRelativeTime(dashboardAgeMinutes(packTimestamp))
          MetadataPill(
            stringResource(if (isGenerated) R.string.pack_built_ago else R.string.pack_added_ago, relative),
            MiuixTheme.colorScheme.onSurfaceSecondary,
          )
        } else if (version == null && imported != null && pack.format != IconPackFormat.APK) {
          MetadataPill(stringResource(R.string.icon_pack_version_unspecified), MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        (pack.source as? IconPackSource.Imported)?.record?.takeIf { pack.format != IconPackFormat.APK }?.let {
          MetadataPill(stringResource(R.string.icon_pack_local_storage_size,
            Formatter.formatFileSize(LocalContext.current, it.storedBytes)),
            MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        pack.description.author?.trim()?.takeIf { it.isNotEmpty() }?.let {
          MetadataPill(stringResource(R.string.pack_guidance_author, it), MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        pack.description.designer?.trim()?.takeIf { it.isNotEmpty() && it != pack.description.author?.trim() }?.let {
          MetadataPill(stringResource(R.string.pack_guidance_designer, it), MiuixTheme.colorScheme.onSurfaceSecondary)
        }
        if (current) MetadataPill(stringResource(R.string.icon_pack_current),
          MiuixTheme.colorScheme.primary)
        val warningTint = Os4BadgePalette.Warning
        if (current && sourceUpdated) MetadataPill(
          stringResource(R.string.pack_source_updated_short),
          warningTint,
        ) else if (current && updateNeeded) MetadataPill(
          stringResource(R.string.pack_update_available_short),
          warningTint,
        )
        metadataContent?.invoke()
      }
      Text(stringResource(R.string.icon_pack_coverage, pack.entries.size, card.matchedApps),
        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
      if (current && sourceUpdated) Text(
        stringResource(R.string.pack_source_updated_reapply_hint),
        style = MiuixTheme.textStyles.footnote1,
        color = Os4BadgePalette.Warning,
        modifier = Modifier.testTag("pack.source-updated.${pack.id}"),
      )
      if (pack.colorOsProfile != null) Text(stringResource(R.string.icon_pack_coloros_originals, card.originalApps, card.dynamicApps),
        style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceSecondary)
      val prioritizeUpdate = !generated && nativeId != null && current && updateNeeded
      val actionDescription = stringResource(when {
        nativeId != null && (generated || prioritizeUpdate) -> R.string.icon_pack_native_update
        nativeId != null -> R.string.icon_pack_native_open
        else -> R.string.icon_pack_native_import
      })
      val updateDescription = stringResource(R.string.icon_pack_native_update)
      val openDescription = stringResource(R.string.icon_pack_native_open)
      Row(Modifier.fillMaxWidth().testTag("pack.preview.actions"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BoxWithConstraints(Modifier.weight(1f).testTag("pack.preview.strip")) {
          val count = ((maxWidth.value + 6f) / 38f).toInt().coerceIn(0, 6)
          Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            card.previewEntries.take(count).forEach { entry ->
              PackIconPair(pack, entry, previews, previewAppearance, Modifier.width(32.dp), compact = true)
            }
          }
        }
        Column(Modifier.widthIn(max = 192.dp).testTag("pack.actions"),
          horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
          PackActionButton(stringResource(when {
            importing -> R.string.pack_action_importing_short
            nativeId != null && (generated || prioritizeUpdate) -> R.string.pack_action_update_short
            nativeId != null -> R.string.pack_action_apply_short
            else -> R.string.pack_action_import_short
          }), onClick = {
            // Generated packs retain their source ID while their content and native theme record change.
            if (nativeId == null || generated || prioritizeUpdate) onImport() else {
              openNativeThemeDetail(context, nativeId)
            }
          }, modifier = Modifier.semantics { contentDescription = "${pack.displayName}: $actionDescription" },
            enabled = !importing && if (generated || prioritizeUpdate) enabled && (card.matchedApps > 0 ||
              pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS)
            else nativeId != null || (enabled && (card.matchedApps > 0 ||
              pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS)),
            primary = true, operation = when {
              nativeId == null -> PageActionIcon.IMPORT
              generated || prioritizeUpdate -> PageActionIcon.UPDATE
              else -> PageActionIcon.APPLY
            })
          if (!generated && nativeId != null) {
            if (prioritizeUpdate) PackActionButton(stringResource(R.string.pack_action_apply_short),
              modifier = Modifier.semantics { contentDescription = "${pack.displayName}: $openDescription" },
              onClick = { openNativeThemeDetail(context, nativeId) }, enabled = !importing,
              operation = PageActionIcon.APPLY)
            else PackActionButton(stringResource(R.string.pack_action_update_short),
              modifier = Modifier.semantics { contentDescription = "${pack.displayName}: $updateDescription" },
              onClick = onImport, enabled = enabled && !importing)
          }
        }
      }
      Os4AnimatedVisibility(result != null && !result.imported) {
        result?.takeIf { !it.imported }?.let { failed ->
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(failed.failureLabel()), style = MiuixTheme.textStyles.footnote2,
              color = if (failed.pending) MiuixTheme.colorScheme.onSurfaceSecondary else MiuixTheme.colorScheme.error)
            val detail = failed.message?.trim()?.takeIf { it.isNotEmpty() }
            if (detail != null && !failed.pending) {
              Text(detail, style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.onSurfaceSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            if (failed.pending) TextButton(stringResource(R.string.icon_pack_recheck), onClick = onRecheck)
          }
        }
      }
      val nativeLinkReport = result?.takeIf { it.imported && it.convertedReady == false }
      val detailLinkId = if (nativeLinkReport == null && manualThemeFallback && generated &&
        (result == null || result.imported)) nativeId else null
      Os4AnimatedVisibility(nativeLinkReport != null || detailLinkId != null) {
        if (nativeLinkReport != null) {
          NativeThemeLink(nativeLinkReport, autoApply = false, enabled = !importing, manualFallback = manualThemeFallback)
        } else if (detailLinkId != null) {
          NativeThemeDetailLink(detailLinkId, enabled = !importing)
        }
      }
    }
  }
}

internal fun NativeIconImportReport.failureLabel(): Int = when (status) {
  "IMPORTING", "UNCERTAIN" -> R.string.icon_pack_native_uncertain
  "UNSUPPORTED" -> R.string.icon_pack_native_unsupported
  "PREPARATION_FAILED" -> R.string.icon_pack_native_preparation_failed
  else -> R.string.icon_pack_native_failed
}

@Composable
internal fun IconPackImportFailureBanner(
  state: IconPacksUiState,
  result: NativeIconImportReport?,
  errorText: String?,
  manualThemeFallback: Boolean,
  onRecheck: () -> Unit,
  onDismiss: () -> Unit,
) {
  if (result == null && errorText.isNullOrBlank()) return
  val isPending = result?.pending == true
  val isEligibilityFailure = result?.imported == true && result.convertedReady == false
  val accent = if (isPending) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.error
  val packName = result?.sourceId?.let { sourceId ->
    val base = os.kei.hyper.home.data.SystemIconFallback.baseSourceId(sourceId)
    state.packs.firstOrNull {
      it.pack.id == sourceId || it.pack.id == base ||
        os.kei.hyper.home.data.SystemIconFallback.baseSourceId(it.pack.id) == base
    }?.pack?.displayName
  }
  val headline = when {
    isEligibilityFailure -> stringResource(R.string.icon_pack_native_eligibility_failed)
    result != null -> stringResource(result.failureLabel())
    else -> errorText.orEmpty()
  }
  val detail = when {
    result != null -> result.message?.trim()?.takeIf { it.isNotEmpty() && it != headline }
    else -> null
  }
  val secondaryError = if (result != null) errorText?.trim()?.takeIf {
    it.isNotEmpty() && it != headline && it != detail
  } else null
  Card(
    Modifier.fillMaxWidth().os4ContentSize().testTag("icon-packs.home-import-alert"),
    insideMargin = PaddingValues(16.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          Modifier.weight(1f),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          MetadataPill(
            stringResource(if (isPending) R.string.icon_pack_native_pending_badge else R.string.icon_pack_native_failed_badge),
            accent,
          )
          if (!packName.isNullOrBlank()) {
            Text(
              packName,
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        if (!isPending) {
          TextButton(
            text = stringResource(R.string.icon_pack_dismiss_notice),
            onClick = onDismiss,
            modifier = Modifier.testTag("icon-packs.home-import-alert.dismiss"),
          )
        }
      }
      Text(
        headline,
        style = MiuixTheme.textStyles.body2,
        color = if (isPending) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.error,
      )
      if (detail != null) {
        Text(
          detail,
          style = MiuixTheme.textStyles.footnote2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary,
          maxLines = 3,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (secondaryError != null) {
        Text(
          secondaryError,
          style = MiuixTheme.textStyles.footnote2,
          color = MiuixTheme.colorScheme.error,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      if (isPending) {
        TextButton(
          text = stringResource(R.string.icon_pack_recheck),
          onClick = onRecheck,
          modifier = Modifier.testTag("icon-packs.home-import-alert.recheck"),
        )
      } else if (isEligibilityFailure && manualThemeFallback) {
        NativeThemeLink(result, autoApply = false, enabled = true, manualFallback = true)
      }
    }
  }
}

@Composable
internal fun PackActionButton(label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
  enabled: Boolean = true, primary: Boolean = false, compact: Boolean = true,
  operation: PageActionIcon = PageActionIcon.UPDATE) {
  val colors = if (primary) ButtonDefaults.textButtonColorsPrimary() else ButtonDefaults.textButtonColors()
  Button(onClick = onClick, modifier = modifier.os4ContentSize(), enabled = enabled,
    minWidth = if (compact) 0.dp else ButtonDefaults.MinWidth,
    minHeight = if (compact) 48.dp else ButtonDefaults.MinHeight,
    insideMargin = if (compact) PaddingValues(12.dp) else ButtonDefaults.InsideMargin,
    colors = ButtonColors(color = colors.color, disabledColor = colors.disabledColor,
      contentColor = colors.textColor, disabledContentColor = colors.disabledTextColor)) {
    Icon(actionIcon(operation),
      null, Modifier.size(20.dp))
    Text(label, Modifier.padding(start = 8.dp),
      style = if (compact) MiuixTheme.textStyles.footnote1 else MiuixTheme.textStyles.button)
  }
}

@Composable
internal fun PackIconPair(pack: IconPackDescriptor, entry: IconPackEntry, repository: IconPackPreviewRepository,
  appearance: IconPackAppearance, modifier: Modifier, compact: Boolean = false, distinctOnly: Boolean = false) {
  val configuration = LocalConfiguration.current.toString()
  val maskRevision by repository.revision.collectAsStateWithLifecycle()
  val preview by androidx.compose.runtime.key(pack.id, pack.source, entry, configuration, compact, maskRevision) {
    produceState<IconPackPreviews?>(null) { value = repository.load(pack, entry, if (compact) 96 else 144) }
  }
  val lightArtwork = if (appearance.sourceDarkMode(false)) preview?.dark else preview?.light
  val darkArtwork = if (appearance.sourceDarkMode(true)) preview?.dark else preview?.light
  val light = remember(lightArtwork) { lightArtwork?.asImageBitmap() }
  val dark = remember(darkArtwork) { darkArtwork?.asImageBitmap() }
  val nightFilter = remember(appearance) {
    if (appearance == IconPackAppearance.DIM_AT_NIGHT) {
      ColorFilter.lighting(Color(IconPackAppearance.DIM_COLOR_MULTIPLY).copy(alpha = 1f), Color.Black)
    } else null
  }
  Column(modifier.testTag("pack.preview.pair"), horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp)) {
    val appearances = if (distinctOnly && entry.light == entry.dark) listOf(light to false)
      else listOf(light to false, dark to true)
    val appDark = os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme.current
    appearances.forEach { (bitmap, isDark) ->
      val iconSize = if (compact) 32.dp else 50.dp
      val wellRadius = if (compact) 8.dp else 12.dp
      Crossfade(
        targetState = bitmap to (preview == null),
        modifier = Modifier.size(iconSize),
        animationSpec = tween(180),
        label = "pack-icon-pair",
      ) { (image, loading) ->
        Box(
          Modifier
            .fillMaxSize()
            .then(
              if (!appDark && image != null) {
                Modifier.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), wellRadius)
              } else Modifier,
            ),
          contentAlignment = Alignment.Center,
        ) {
          when {
            image != null -> Image(image, stringResource(if (isDark) R.string.icon_pack_dark_preview else R.string.icon_pack_light_preview),
              Modifier.fillMaxSize(), colorFilter = if (isDark) nightFilter else null)
            loading -> Os4ShimmerPlaceholder(Modifier.fillMaxSize(), cornerRadius = wellRadius)
            else -> Text("—", color = MiuixTheme.colorScheme.onSurfaceSecondary)
          }
        }
      }
    }
  }
}

@Composable
internal fun PackStyleThumbnail(pack: IconPackDescriptor, entry: IconPackEntry,
  repository: IconPackPreviewRepository, appearance: IconPackAppearance) {
  val configuration = LocalConfiguration.current
  val appDark = os.kei.hyper.home.ui.theme.LocalKeiHomeDarkTheme.current
  val dark = appearance.sourceDarkMode(appDark)
  val maskRevision by repository.revision.collectAsStateWithLifecycle()
  val preview by androidx.compose.runtime.key(pack.id, pack.source, entry, configuration.toString(), maskRevision) {
    produceState<IconPackPreviews?>(null) { value = repository.load(pack, entry, 144) }
  }
  val artwork = if (dark) preview?.dark else preview?.light
  val bitmap = remember(artwork) { artwork?.asImageBitmap() }
  Crossfade(
    targetState = bitmap to (preview == null),
    modifier = Modifier.size(54.dp),
    animationSpec = tween(180),
    label = "pack-style-thumbnail",
  ) { (image, loading) ->
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (image != null) Image(
        image,
        null,
        Modifier.size(50.dp).then(
          if (!appDark) Modifier.squircleBorder(0.5.dp, Color(0xFF1F2430).copy(alpha = 0.10f), 12.dp)
          else Modifier,
        ),
      )
      else if (loading) Os4ShimmerPlaceholder(Modifier.size(46.dp), cornerRadius = 12.dp)
    }
  }
}
