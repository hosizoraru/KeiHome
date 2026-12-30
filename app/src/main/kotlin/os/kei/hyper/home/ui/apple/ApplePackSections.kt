package os.kei.hyper.home.ui.apple

import android.content.Context
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import os.kei.hyper.home.R
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.apple.AppleArtworkPreview
import os.kei.hyper.home.iconpack.apple.AppleCorners
import os.kei.hyper.home.iconpack.apple.AppleIconStyle
import os.kei.hyper.home.iconpack.apple.AppleMatchAttemptStatus
import os.kei.hyper.home.iconpack.apple.ApplePlatform
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4IconBadge
import os.kei.hyper.home.ui.components.Os4InfoPopup
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.main.HomeViewModel
import os.kei.hyper.home.ui.main.IconPackAppearancePreference
import os.kei.hyper.home.ui.main.IconPackCard
import os.kei.hyper.home.ui.main.IconPackImportFailureBanner
import os.kei.hyper.home.ui.main.canAbandonPendingImport
import os.kei.hyper.home.ui.main.IconPackImportReadinessBanner
import os.kei.hyper.home.ui.main.IconPacksUiState
import os.kei.hyper.home.ui.main.LocalSearchError
import os.kei.hyper.home.ui.main.LocalSearchProjection
import os.kei.hyper.home.ui.main.MetadataPill
import os.kei.hyper.home.ui.main.Os4SearchField
import os.kei.hyper.home.ui.main.PackInfoCard
import os.kei.hyper.home.ui.main.PageActionIcon
import os.kei.hyper.home.ui.main.actionIcon
import os.kei.hyper.home.ui.main.activeCatalogPackId
import os.kei.hyper.home.ui.main.activeIconPackImportAlert
import os.kei.hyper.home.ui.main.nativeIconImportReadiness
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Iphone
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Immutable
internal data class ApplePackPrefsSlice(
  val iconPackAppearance: IconPackAppearance,
  val darkIconDimming: Boolean,
  val darkIconDimmingScope: os.kei.hyper.home.data.DarkIconDimmingScope,
  val darkIconDimmingStyle: os.kei.hyper.home.data.DarkIconDimmingStyle,
  val staticAppearanceIcons: Boolean,
  val systemIconFallback: SystemIconFallback,
  val manualThemeFallback: Boolean,
) {
  val darkIconDimmingConfig: os.kei.hyper.home.data.DarkIconDimmingConfig
    get() = os.kei.hyper.home.data.DarkIconDimmingConfig(darkIconDimming, darkIconDimmingScope, darkIconDimmingStyle)
}

internal fun LazyListScope.appleMainSectionItems(
  context: Context,
  model: HomeViewModel,
  controller: ApplePackController,
  state: ApplePackUiState,
  packs: IconPacksUiState,
  prefs: ApplePackPrefsSlice,
  enabled: Boolean,
  onRequestClearDownloads: () -> Unit,
) {
  val generatedCard = packs.packs.firstOrNull { it.pack.id == "apple" }
  if (generatedCard == null) {
    item("import-status-top") {
      val runtime by model.runtime.collectAsStateWithLifecycle()
      val framework by model.framework.collectAsStateWithLifecycle()
      val readiness = nativeIconImportReadiness(framework, runtime)
      val importAlert = activeIconPackImportAlert(
        state = packs,
        activeLocalId = runtime.report?.iconTheme?.localId,
        matchesSourceId = { os.kei.hyper.home.data.SystemIconFallback.baseSourceId(it) == "apple" },
      )
      if (!readiness.isReady || importAlert.hasContent) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
          if (!readiness.isReady) {
            IconPackImportReadinessBanner(model, framework, runtime)
          }
          if (importAlert.hasContent) {
            IconPackImportFailureBanner(
              state = packs,
              result = importAlert.result,
              errorText = importAlert.errorText,
              autoApplyIssue = importAlert.autoApplyIssue,
              manualThemeFallback = prefs.manualThemeFallback,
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
        }
      }
    }
  }
  if (state.retryAtMillis > 0) item("cooldown") {
    PackInfoCard(stringResource(R.string.apple_cooldown_summary, DateFormat.getTimeFormat(context).format(Date(state.retryAtMillis))))
  }
  if (state.batchRunning) item("batch-progress") {
    AppleBatchProgressCard(state, controller::cancelBatch)
  }
  item("options") {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(stringResource(R.string.apple_section_artwork))
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        OverlaySpinnerPreference(
          title = stringResource(R.string.apple_platform),
          enabled = enabled,
          items = listOf("iOS", "iPadOS", "macOS").map { DropdownItem(text = it) },
          selectedIndex = state.options.platform.ordinal,
          onSelectedIndexChange = { controller.options(state.options.copy(platform = ApplePlatform.entries[it])) },
        )
        Os4InsetDivider(start = 16.dp)
        OverlaySpinnerPreference(
          title = stringResource(R.string.apple_resolution),
          enabled = enabled,
          items = listOf("256 px", "512 px", "1024 px").map { DropdownItem(text = it) },
          selectedIndex = listOf(256, 512, 1024).indexOf(state.options.resolution),
          onSelectedIndexChange = { controller.options(state.options.copy(resolution = listOf(256, 512, 1024)[it])) },
        )
        Os4InsetDivider(start = 16.dp)
        OverlaySpinnerPreference(
          title = stringResource(R.string.apple_corners),
          enabled = enabled,
          items = listOf("Rounded", "Original").map { DropdownItem(text = it) },
          selectedIndex = state.options.corners.ordinal,
          onSelectedIndexChange = { controller.options(state.options.copy(corners = AppleCorners.entries[it])) },
        )
        Os4InsetDivider(start = 16.dp)
        OverlaySpinnerPreference(
          title = stringResource(R.string.apple_style),
          enabled = enabled,
          items = listOf(
            stringResource(R.string.apple_style_standard),
            stringResource(R.string.apple_style_liquid_glass),
            stringResource(R.string.apple_style_monochrome),
          ).map { DropdownItem(text = it) },
          selectedIndex = state.options.style.ordinal,
          onSelectedIndexChange = { controller.options(state.options.copy(style = AppleIconStyle.entries[it])) },
        )
        Os4InsetDivider(start = 16.dp)
        AppleStorefrontPreference(state.options.country, enabled) {
          controller.options(state.options.copy(country = it))
        }
      }
    }
  }
  item("appearance") {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(stringResource(R.string.apple_section_appearance))
      IconPackAppearancePreference(
        prefs.iconPackAppearance,
        model.preferences::setIconPackAppearance,
        enabled,
        compact = true,
        staticAppearance = prefs.staticAppearanceIcons,
        onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons,
        darkIconDimming = prefs.darkIconDimming,
        darkIconDimmingScope = prefs.darkIconDimmingScope,
        darkIconDimmingStyle = prefs.darkIconDimmingStyle,
        onDarkIconDimmingChange = model.preferences::setDarkIconDimming,
        onDarkIconDimmingScopeChange = model.preferences::setDarkIconDimmingScope,
        onDarkIconDimmingStyleChange = model.preferences::setDarkIconDimmingStyle,
      )
    }
  }
  item("cache") {
    val scheme = MiuixTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      SmallTitle(stringResource(R.string.apple_section_storage))
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(
          title = stringResource(R.string.apple_download_cache),
          summary = stringResource(R.string.apple_cache_summary),
          startAction = { Os4IconBadge(MiuixIcons.Symbol.Iphone.toCachedImageVector(), Os4BadgePalette.Blue) },
          endActions = {
            MetadataPill(Formatter.formatShortFileSize(context, state.cacheBytes), Os4BadgePalette.Blue)
          },
        )
        Os4InsetDivider()
        BasicComponent(
          title = stringResource(R.string.apple_check_updates),
          enabled = enabled && state.retryAtMillis == 0L,
          summary = stringResource(R.string.apple_check_updates_summary),
          startAction = { Os4IconBadge(MiuixIcons.Symbol.Refresh.toCachedImageVector(), Os4BadgePalette.Teal) },
          endActions = { Os4TrailingChevron() },
          onClick = { controller.generate(refresh = true) },
        )
        Os4InsetDivider()
        BasicComponent(
          title = stringResource(R.string.apple_clear_downloads),
          titleColor = BasicComponentDefaults.titleColor(color = scheme.error),
          enabled = enabled && !state.searching,
          startAction = { Os4IconBadge(actionIcon(PageActionIcon.CLEAR), scheme.error) },
          endActions = { Os4TrailingChevron(tint = scheme.error) },
          onClick = onRequestClearDownloads,
        )
      }
    }
  }
  state.result?.let { result ->
    item("result") {
      PackInfoCard(
        stringResource(
          if (result.unchanged) R.string.apple_unchanged else R.string.apple_generated,
          result.mapped,
          result.dark,
          result.reused,
          result.failed,
        ),
      )
    }
  }
  if ((state.result?.stale ?: 0) > 0) item("stale") {
    PackInfoCard(stringResource(R.string.apple_stale_metadata))
  }
  generatedCard?.let { card ->
    item("generated-pack") {
      val runtime by model.runtime.collectAsStateWithLifecycle()
      val framework by model.framework.collectAsStateWithLifecycle()
      val readiness = nativeIconImportReadiness(framework, runtime)
      val ready = readiness.isReady
      val importAlert = activeIconPackImportAlert(
        state = packs,
        activeLocalId = runtime.report?.iconTheme?.localId,
        matchesSourceId = { os.kei.hyper.home.data.SystemIconFallback.baseSourceId(it) == "apple" },
      )
      val sourceId = prefs.systemIconFallback.sourceId(card.pack.id)
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (!ready) {
          IconPackImportReadinessBanner(model, framework, runtime)
        }
        if (importAlert.hasContent) {
          IconPackImportFailureBanner(
            state = packs,
            result = importAlert.result,
            errorText = importAlert.errorText,
            autoApplyIssue = importAlert.autoApplyIssue,
            manualThemeFallback = prefs.manualThemeFallback,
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
        IconPackCard(
          card = card,
          previews = model.packPreviews,
          appearance = prefs.iconPackAppearance,
          nativeId = packs.nativeAssociations[sourceId],
          current = card.pack.id == activeCatalogPackId(runtime.report?.iconTheme?.localId, packs),
          importing = packs.nativeImporting == sourceId,
          enabled = ready && enabled,
          result = packs.nativeResult?.takeIf { it.sourceId == sourceId },
          onImport = { model.importNativeIconPack(card.pack) },
          onRecheck = model::recheckNativeIconImport,
          manualThemeFallback = prefs.manualThemeFallback,
          darkIconDimming = prefs.darkIconDimmingConfig,
        )
      }
    }
  }
}

internal fun LazyListScope.appleBrowserSectionItems(
  context: Context,
  controller: ApplePackController,
  state: ApplePackUiState,
  batchBrowser: Boolean,
  browserRows: List<AppleMappingRow>,
  browserResult: LocalSearchProjection<List<List<AppleMappingRow>>>?,
  mappedCount: Int,
  visibleMatchEligible: Set<String>,
  selecting: Boolean,
  selectedVisible: Set<String>,
  selectedBatch: Set<String>,
  visibleEligible: Set<String>,
  localLoading: Boolean,
  browserLoading: Boolean,
  enabled: Boolean,
  filter: String,
  onFilterChange: (String) -> Unit,
  onQuickFilter: (AppleMappingFilter) -> Unit,
  maskPolicy: IconMaskPolicy?,
  currentPreviewProvider: AppleCurrentThemePreviewProvider?,
  onToggleSelection: (String) -> Unit,
  onRowClick: (AppleMappingRow) -> Unit,
) {
  if (state.retryAtMillis > 0) item("cooldown") {
    PackInfoCard(stringResource(R.string.apple_cooldown_summary, DateFormat.getTimeFormat(context).format(Date(state.retryAtMillis))))
  }
  if (batchBrowser) item("batch-guidance") {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
        Row(
          Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              stringResource(R.string.apple_browser_count, browserRows.size, mappedCount, state.rows.size),
              style = MiuixTheme.textStyles.footnote1,
              color = MiuixTheme.colorScheme.onSurface,
            )
            if (selecting) {
              Text(
                stringResource(R.string.apple_batch_selection_count, selectedVisible.size, selectedBatch.size),
                style = MiuixTheme.textStyles.footnote2,
                color = MiuixTheme.colorScheme.primary,
              )
            }
          }
          Os4InfoPopup(
            title = stringResource(R.string.apple_mappings),
            summary = stringResource(R.string.apple_batch_intro, visibleMatchEligible.size),
            icon = MiuixIcons.Symbol.Info.toCachedImageVector(),
          )
        }
      }
      if (state.batchRunning) AppleBatchProgressCard(state, controller::cancelBatch)
    }
  }
  if (batchBrowser) state.batchResult?.takeIf { !state.batchRunning }?.let { result ->
    item("batch-result") {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(
          title = stringResource(if (state.batchRunning) R.string.apple_batch_results_running else R.string.apple_batch_results),
          summary = stringResource(
            R.string.apple_batch_result_summary,
            result.attempted, result.matched, result.review, result.unmatched, result.failed, result.skipped,
          ),
        )
        BasicComponent(
          title = stringResource(R.string.apple_batch_show_recent),
          onClick = { onQuickFilter(AppleMappingFilter.RECENTLY_TRIED) },
        )
        if (result.review > 0) BasicComponent(
          title = stringResource(R.string.apple_batch_show_review),
          onClick = { onQuickFilter(AppleMappingFilter.NEEDS_REVIEW) },
        )
      }
    }
  }
  item("filter") {
    Column {
      Os4SearchField(
        query = filter,
        onQueryChange = onFilterChange,
        modifier = Modifier.fillMaxWidth(),
        inputModifier = Modifier.testTag("apple.browser.query"),
        label = stringResource(R.string.apple_browser_search),
        searching = browserResult?.status?.showProgress == true,
      )
      browserResult?.status?.let { LocalSearchError(it) }
    }
  }
  if (browserRows.isNotEmpty() || (!localLoading && !browserLoading)) {
    appleMappingCards(
      rows = browserRows,
      state = state,
      controller = controller,
      enabled = enabled && (!selecting || !browserLoading),
      maskPolicy = maskPolicy,
      currentPreviewProvider = currentPreviewProvider,
      selectionMode = selecting,
      selectedPackages = selectedVisible,
      selectablePackages = visibleEligible,
      onToggleSelection = onToggleSelection,
      onSelect = onRowClick,
    )
  }
}

internal fun LazyListScope.appleSearchSectionItems(
  controller: ApplePackController,
  state: ApplePackUiState,
  locale: Locale,
  enabled: Boolean,
  query: String,
  onQueryChange: (String) -> Unit,
  onSearchNow: () -> Unit,
  onDismissIme: () -> Unit,
  onRequestMappingConfirmation: (String) -> Unit,
  onBack: () -> Unit,
  maskPolicy: IconMaskPolicy?,
) {
  state.editing?.componentKey?.let { componentKey ->
    item("editing-package") {
      Text(
        componentKey,
        Modifier.padding(horizontal = 12.dp),
        style = MiuixTheme.textStyles.footnote2,
        color = MiuixTheme.colorScheme.onSurfaceSecondary,
      )
    }
  }
  val current = state.rows.firstOrNull { it.target.componentKey == state.editing?.componentKey }
  if (current?.attempt?.status == AppleMatchAttemptStatus.REVIEW && state.candidates.isNotEmpty()) {
    item("batch-review-guidance") { PackInfoCard(stringResource(R.string.apple_batch_review_intro)) }
  }
  if (current?.app != null) item("current-mapping") {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      BasicComponent(
        title = stringResource(R.string.apple_current_mapping),
        summary = "${current.app.name} · ${appleRegionName(current.app.country ?: state.options.country, locale)}",
      )
      state.currentPreview?.let { AppleArtworkPair(it, compact = true, maskPolicy = maskPolicy) }
      if (state.currentPreview == null) BasicComponent(
        title = stringResource(R.string.apple_get_current_preview),
        summary = stringResource(R.string.apple_no_cached_preview),
        enabled = enabled && !state.previewing,
        onClick = {
          onDismissIme()
          controller.preview(current.app.copy(country = current.app.country ?: state.options.country))
        },
      )
      if (!current.app.id.startsWith("system_")) BasicComponent(
        title = stringResource(R.string.apple_refresh_one),
        summary = stringResource(R.string.apple_refresh_one_summary),
        enabled = enabled && !state.previewing && state.retryAtMillis == 0L,
        onClick = {
          onDismissIme()
          controller.preview(current.app.copy(country = current.app.country ?: state.options.country), refresh = true)
        },
      )
    }
  }
  item("search-region") {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      AppleStorefrontPreference(state.searchCountry, enabled, search = true, onCountryChange = {
        onDismissIme(); controller.searchCountry(it)
      })
    }
  }
  item("query") {
    Os4SearchField(
      query = query,
      onQueryChange = { onQueryChange(it.take(100)) },
      onSearch = { onSearchNow() },
      modifier = Modifier.fillMaxWidth(),
      inputModifier = Modifier.testTag("apple.search.query"),
      label = stringResource(R.string.apple_search_label),
    )
  }
  if (state.searching) item("search-progress") {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      BasicComponent(title = stringResource(R.string.apple_searching))
      LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
      BasicComponent(title = stringResource(R.string.apple_cancel), onClick = controller::closeSearch)
    }
  }
  item("reset") {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      BasicComponent(
        title = stringResource(R.string.apple_restore_mapping),
        enabled = enabled,
        onClick = { onRequestMappingConfirmation("reset") },
      )
      BasicComponent(
        title = stringResource(R.string.apple_disable_mapping),
        enabled = enabled,
        onClick = { onRequestMappingConfirmation("exclude") },
      )
    }
  }
  if (state.previewing) item("preview-loading") {
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      BasicComponent(title = stringResource(R.string.apple_preview_loading))
      LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
      BasicComponent(title = stringResource(R.string.apple_cancel), onClick = controller::closeSearch)
    }
  }
  state.preview?.let { preview ->
    item("preview") {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(
          title = preview.app.name,
          summary = "${preview.app.publisher} · ${appleRegionName(preview.app.country ?: state.searchCountry, locale)}",
        )
        AppleArtworkPair(preview, maskPolicy = maskPolicy)
        BasicComponent(
          title = stringResource(R.string.apple_use_mapping),
          onClick = { controller.mapping(preview.app); onBack() },
        )
      }
    }
  }
  items(state.candidates, key = { it.id }, contentType = { "candidate" }) { app ->
    val cached by produceState<AppleArtworkPreview?>(null, app, state.options, state.previewRevision) {
      value = try { controller.cachedPreview(app) }
      catch (cancelled: CancellationException) { throw cancelled }
      catch (_: Exception) { null }
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      BasicComponent(
        title = app.name,
        summary = "${app.publisher}\n${app.bundleId} · ${app.id}\n" +
          appleRegionName(app.country ?: state.searchCountry, locale),
        enabled = enabled && !state.previewing,
        onClick = { onDismissIme(); controller.preview(app) },
      )
      cached?.let { AppleArtworkPair(it, compact = true, maskPolicy = maskPolicy) }
    }
  }
  if (state.searched && state.candidates.isEmpty()) item("empty") {
    PackInfoCard(stringResource(R.string.apple_search_empty))
  }
}
