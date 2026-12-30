package os.kei.hyper.home.ui.main

import androidx.annotation.StringRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.AppData
import top.yukonga.miuix.kmp.icon.symbol.Info
import top.yukonga.miuix.kmp.icon.symbol.Link
import top.yukonga.miuix.kmp.icon.symbol.Log
import top.yukonga.miuix.kmp.icon.symbol.Theme
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class SettingsSection(val route: String, @param:StringRes val title: Int, @param:StringRes val summary: Int) {
  APP("app", R.string.settings_app_section, R.string.settings_app_summary),
  THEME("theme", R.string.settings_app_theme_title, R.string.settings_app_theme_summary),
  PACKS("pack-actions", R.string.pack_action_settings, R.string.pack_action_settings_summary),
  HOOK("hook", R.string.settings_hook_section, R.string.settings_hook_summary),
  CACHE("cache", R.string.settings_cache_section, R.string.settings_cache_summary),
  LOG("log", R.string.settings_log_section, R.string.settings_log_summary),
  RELEASE_NOTES("release-notes", R.string.release_notes_title, R.string.release_notes_summary),
  ABOUT("about", R.string.polish_settings_about, R.string.settings_about_summary),
}

@Composable
internal fun SettingsRootPage(model: HomeViewModel, onNavigate: (String) -> Unit,
  onOpenPerfectIcons: ((String) -> Unit)? = null) {
  var query by rememberSaveable { mutableStateOf("") }
  Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
    Os4SearchField(query = query, onQueryChange = { query = it },
      modifier = Modifier.fillMaxWidth(), inputModifier = Modifier.testTag("settings.search"),
      label = stringResource(R.string.settings_search))
    Crossfade(targetState = query.isBlank(), animationSpec = tween(180), label = "settings-search-mode") { browsing ->
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (browsing) {
          val groups = listOf(
            listOf(SettingsSection.APP, SettingsSection.THEME),
            listOf(SettingsSection.HOOK, SettingsSection.CACHE, SettingsSection.LOG),
            listOf(SettingsSection.RELEASE_NOTES, SettingsSection.ABOUT),
          )
          groups.forEach { sections ->
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              sections.forEachIndexed { index, section ->
                if (index > 0) os.kei.hyper.home.ui.components.Os4InsetDivider()
                val (icon, tint) = when (section) {
                  SettingsSection.APP -> actionIcon(PageActionIcon.SETTINGS) to os.kei.hyper.home.ui.components.Os4BadgePalette.Blue
                  SettingsSection.THEME -> MiuixIcons.Symbol.Theme.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Pink
                  SettingsSection.PACKS -> actionIcon(PageActionIcon.PACKS) to os.kei.hyper.home.ui.components.Os4BadgePalette.Purple
                  SettingsSection.HOOK -> MiuixIcons.Symbol.Link.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Green
                  SettingsSection.CACHE -> MiuixIcons.Symbol.AppData.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Gold
                  SettingsSection.LOG -> MiuixIcons.Symbol.Log.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Teal
                  SettingsSection.RELEASE_NOTES -> actionIcon(PageActionIcon.HISTORY) to os.kei.hyper.home.ui.components.Os4BadgePalette.Indigo
                  SettingsSection.ABOUT -> MiuixIcons.Symbol.Info.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Blue
                }
                os.kei.hyper.home.ui.components.Os4NavigationRow(
                  title = stringResource(section.title),
                  summary = stringResource(section.summary),
                  icon = icon,
                  tint = tint,
                  modifier = Modifier.testTag("settings.entry.${section.route}"),
                  onClick = { onNavigate(section.route) },
                )
              }
            }
          }
        } else {
          val releaseNotes = settingsQueryMatches(query, listOf(
            stringResource(R.string.release_notes_title), stringResource(R.string.release_notes_summary),
            stringResource(R.string.release_notes_search_keywords), stringResource(R.string.setup_title),
            stringResource(R.string.setup_replay_summary), stringResource(R.string.setup_search_keywords),
          ).joinToString(" "))
          val logs = settingsQueryMatches(query, listOf(stringResource(R.string.settings_log_section),
            stringResource(R.string.settings_log_summary)).joinToString(" "))
          val environment = settingsQueryMatches(query, listOf(
            stringResource(R.string.environment_details_title),
            stringResource(R.string.environment_details_search_keywords),
            stringResource(R.string.polish_about_device),
            stringResource(R.string.polish_about_system),
            stringResource(R.string.polish_about_launcher),
            stringResource(R.string.polish_about_rust),
            stringResource(R.string.polish_about_flutter),
            stringResource(R.string.environment_hyperos_rust_sdk),
          ).joinToString(" "))
          if (releaseNotes) {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              BasicComponent(title = stringResource(R.string.release_notes_title),
                summary = stringResource(R.string.release_notes_summary),
                modifier = Modifier.testTag("settings.entry.release-notes"),
                onClick = { onNavigate(SettingsSection.RELEASE_NOTES.route) },
                endActions = { Os4TrailingChevron() })
            }
          }
          if (logs) {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              BasicComponent(title = stringResource(R.string.settings_log_section),
                summary = stringResource(R.string.settings_log_summary), onClick = { onNavigate(SettingsSection.LOG.route) },
                endActions = { Os4TrailingChevron() })
            }
          }
          if (environment) {
            Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
              BasicComponent(
                title = stringResource(R.string.environment_details_title),
                summary = stringResource(R.string.environment_details_entry_fallback),
                modifier = Modifier.testTag("settings.entry.environment"),
                onClick = { onNavigate("about/environment") },
                endActions = { Os4TrailingChevron() },
              )
            }
          }
          SettingsSectionContent(model, section = null, query = query, onNavigate = onNavigate,
            onOpenPerfectIcons = onOpenPerfectIcons, showEmptySearch = !releaseNotes && !logs && !environment)
        }
      }
    }
  }
}

@Composable
internal fun SettingsSectionContent(model: HomeViewModel, section: SettingsSection?, query: String = "",
  onNavigate: (String) -> Unit, cacheRefreshKey: Int = 0, onOpenPerfectIcons: ((String) -> Unit)? = null,
  showEmptySearch: Boolean = true) {
  val preferences by model.preferences.state.collectAsStateWithLifecycle()
  val splash by model.splashAppearance.collectAsStateWithLifecycle()
  val splashDarkStyle by model.splashDarkStyle.collectAsStateWithLifecycle()
  val splashIcons by model.splashIcons.state.collectAsStateWithLifecycle()
  val themeEffects by model.themeEffects.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val padDock by model.padDock.state.collectAsStateWithLifecycle()
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val isTabletDevice = remember { isTabletLauncherDevice() }
  val now = android.os.SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val isTabletLauncher = isTabletDockLauncher(
    tabletDevice = isTabletDevice,
    scopeChecking = framework.desktopScopeChecking(),
    dockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK),
    padDockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK),
    launcherNeedsRestart = launcherNeedsRestart,
  )
  val padDockActive = (padDock.pending ?: padDock.saved)?.enabled == true
  var cacheRefresh by rememberSaveable { mutableIntStateOf(0) }
  var showPackDarkModeSheet by rememberSaveable { mutableStateOf(false) }
  if (section == SettingsSection.CACHE) CacheOverview(model, cacheRefreshKey + cacheRefresh,
    onOpenPerfectIcons ?: {}, onOpenLogs = { onNavigate(SettingsSection.LOG.route) })
  SettingsContent(preferences, model.preferences::setShowIconPreviews, { model.clearPreviewCache(); cacheRefresh++ }, model.preferences::setPageUserScroll,
    model.preferences::setPagerGesture, model.preferences::setAutoApplyIconPack,
    model.preferences::setInstalledIconsOnly, model::setRememberMenuSelections,
    splash, framework.splashAppearanceInScope(), model::setSplashAppearance,
    themeEffects, framework, model::setPreserveSystemMaterials, query, section,
    onOpenNotices = { onNavigate("notices") }, showEmptySearch = showEmptySearch,
    launcherLabelsContent = { LauncherLabelSettingsCard(model) },
    launcherIconShapeContent = { LauncherIconShapeSettingsCard(model) },
    dockGlassContent = { DockSectionContent(model, includeGlassMaterial = false, includePadRecents = false) },
    launcherGlassContent = { LauncherGlassSettingsCard(model) },
    searchGlassContent = { SearchGlassSettingsCard(model) },
    searchCapsuleContent = { SearchCapsuleSettingsCard(model) },
    smallFolderScaleContent = { SmallFolderScaleSettingsCard(model) },
    drawerBackgroundContent = { DrawerBackgroundSettingsCard(model) },
    mamlHdScaleContent = { MamlHdScaleSettingsCard(model) },
    padRecentsContent = { PadRecentsSettingsCard(model) },
    wallpaperDimmingContent = { WallpaperDimmingSettingsCard(model) },
    wallpaperPresetsContent = { WallpaperPresetSettingsCard(model) },
    splashIconsContent = { SplashIconSettingsCard(splashIcons, framework.splashAppearanceInScope(),
      model.splashIcons::save, scopeChecking = framework.desktopScopeChecking(), scopeReadFailed = framework.readFailed) },
    staticScopeContent = {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(title = stringResource(R.string.settings_hook_section),
          summary = stringResource(R.string.scope_page_entry_summary),
          endActions = { Os4TrailingChevron() },
          onClick = { onNavigate(SettingsSection.HOOK.route) })
      }
    },
    onKeepLatestGeneratedPacksChange = model.preferences::setKeepLatestGeneratedPacks,
    onManualThemeFallbackChange = model.preferences::setManualThemeFallback,
    onOpenAppTheme = { onNavigate(SettingsSection.THEME.route) },
    onOpenPackDarkMode = { showPackDarkModeSheet = true },
    onOpenRecommendedMappings = onOpenPerfectIcons?.let { open -> { open("recommended-mappings") } },
    onOpenAiHdIcons = onOpenPerfectIcons?.let { open -> { open("ai-hd-icons") } },
    splashDarkStyle = splashDarkStyle,
    onSplashDarkStyleChange = model::setSplashDarkStyle,
    showDockStyle = !isTabletLauncher,
    showTabletDockRecent = isTabletDevice,
    padDockActive = padDockActive,
    desktopStatusObserver = {
      LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.observeDesktopStatus() }
      }
    }) {
    onOpenPerfectIcons?.let { IconFallbackSettingsEntry(it) }
  }
  IconPackDarkModeSheet(
    show = showPackDarkModeSheet,
    onDismiss = { showPackDarkModeSheet = false },
    surface = IconPackDarkModeSurface.STANDARD,
    appearance = preferences.iconPackAppearance,
    darkDimming = preferences.darkIconDimmingConfig,
    staticAppearance = preferences.staticAppearanceIcons,
    onAppearanceChange = model.preferences::setIconPackAppearance,
    onDarkDimmingChange = model.preferences::setDarkIconDimmingConfig,
    onStaticAppearanceChange = model.preferences::setStaticAppearanceIcons,
  )
}
