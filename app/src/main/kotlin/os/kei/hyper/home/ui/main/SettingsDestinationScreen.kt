package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.data.CacheReminderBudget
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SettingsDestinationScreen(model: HomeViewModel, route: String, onBack: () -> Unit,
  onNavigate: (String) -> Unit, onOpenPackSection: (String) -> Unit,
  releaseNotesPreferences: os.kei.hyper.home.data.ReleaseNotesPreferences? = null,
  onReleaseNotesViewed: (Set<String>) -> Unit = {}) {
  // Retain restored navigation state from before these preferences moved to Packs.
  if (route == SettingsSection.PACKS.route) {
    PackSettingsScreen(model, onBack)
    return
  }
  if (route == SettingsSection.HOOK.route) {
    ScopeAuthorizationScreen(model, onBack)
    return
  }
  if (route == SettingsSection.ABOUT.route) {
    AboutScreen(
      model = model,
      onBack = onBack,
      onOpenNotices = { onNavigate("notices") },
      onOpenContributors = { onNavigate("about/contributors") },
      onOpenEnvironment = { onNavigate("about/environment") },
    )
    return
  }
  if (route == "about/environment") {
    EnvironmentDetailsScreen(model, onBack = onBack)
    return
  }
  if (route == "about/contributors") {
    ContributorsScreen(onBack)
    return
  }
  if (route == SettingsSection.LOG.route) {
    LogSettingsScreen(onBack)
    return
  }
  if (route == SettingsSection.RELEASE_NOTES.route) {
    val state = releaseNotesPreferences?.state?.collectAsStateWithLifecycle()?.value
    val updateState by model.appUpdate.collectAsStateWithLifecycle()
    val quickNav = os.kei.hyper.home.LocalKeiHomeQuickNav.current
    val isTabletDevice = remember { isTabletLauncherDevice() }
    val currentVersion = state?.observedVersion?.takeIf { it.isNotEmpty() }
      ?: os.kei.hyper.home.BuildConfig.VERSION_NAME.substringBefore('+')
    ReleaseNotesScreen(
      onBack = onBack,
      currentVersion = currentVersion,
      unreadVersions = state?.unreadVersions.orEmpty().toSet(),
      onReadVersions = { releaseNotesPreferences?.markRead(it) },
      onViewedVersionsChanged = onReleaseNotesViewed,
      onOpenGuide = { onNavigate("setup") },
      onOpenHighlight = { action ->
        when (action) {
          ReleaseNoteHighlightAction.LAUNCHER_SWITCH -> quickNav.openLauncherSwitch()
          ReleaseNoteHighlightAction.DARK_ICONS_MONET -> quickNav.openIconPacks()
          ReleaseNoteHighlightAction.PAD_DOCK -> {
            if (isTabletDevice) quickNav.openDockRoot() else quickNav.openFloatingDockTriggerZone()
          }
          ReleaseNoteHighlightAction.LTPO_MAML_GUARD -> quickNav.openDesktopPerformanceVisibility()
        }
      },
      updateState = updateState,
      onCheckUpdates = { model.checkAppUpdates(currentVersion) },
    )
    return
  }
  if (route == "notices" || noticeCategoryForRoute(route) != null ||
    bundledLicenseForRoute(route) != null || thirdPartyComponentForRoute(route) != null) {
    NoticesDestinationScreen(route, onBack, onNavigate)
    return
  }
  val section = SettingsSection.entries.firstOrNull { it.route == route } ?: SettingsSection.APP
  var cacheRefresh by rememberSaveable { mutableIntStateOf(0) }
  var cacheReading by remember { mutableStateOf(false) }
  val context = LocalContext.current
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val locales = LocalConfiguration.current.locales.toLanguageTags()
  LaunchedEffect(model, lifecycle, locales, section) {
    if (section == SettingsSection.THEME) return@LaunchedEffect
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      if (section == SettingsSection.HOOK) model.observeScopeStatus()
      else model.observePage(4, locales)
    }
  }
  val behavior = MiuixScrollBehavior()
  val backdrop = rememberKeiHomeBlurBackdrop()
  Scaffold(backdrop = backdrop, topBar = {
    BlurredBar(backdrop, backdrop != null) {
      TopAppBar(title = stringResource(section.title), scrollBehavior = behavior,
        expandable = section != SettingsSection.HOOK && section != SettingsSection.CACHE,
        color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
        actions = {
          if (route == SettingsSection.CACHE.route) {
            val preferences by model.preferences.state.collectAsStateWithLifecycle()
            CacheBudgetEditor(preferences.cacheReminderBytes,
              CacheReminderBudget.resolve(preferences.cacheReminderBytes),
              model.preferences::setCacheReminderBytes)
            Os4RefreshIconButton(
              busy = cacheReading,
              onClick = { cacheRefresh++ },
              contentDescription = stringResource(R.string.refresh),
              modifier = Modifier.testTag("settings.cache.refresh"),
            )
          }
        },
        navigationIcon = { IconButton(onClick = onBack) {
          Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
        } })
    }
  }) { insets ->
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      Column(Modifier.fillMaxSize().keiHomeTopBarScroll(behavior).verticalScroll(rememberScrollState(), overscrollEffect = null)
        .padding(start = 16.dp, end = 16.dp, top = insets.calculateTopPadding() + 4.dp,
          bottom = insets.calculateBottomPadding() + 24.dp)) {
        when {
          section == SettingsSection.CACHE -> CacheOverview(
            model = model,
            refreshKey = cacheRefresh,
            onOpenPack = onOpenPackSection,
            onOpenLogs = { onNavigate(SettingsSection.LOG.route) },
            onClearMemory = {
              model.clearPreviewCache()
              cacheRefresh++
              android.widget.Toast.makeText(context, R.string.polish_previews_cleared, android.widget.Toast.LENGTH_SHORT).show()
            },
            onReadingChange = { cacheReading = it },
          )
          section == SettingsSection.THEME -> AppThemeSettingsContent(model.preferences)
          else -> SettingsSectionContent(model, section, onNavigate = onNavigate, cacheRefreshKey = cacheRefresh,
            onOpenPerfectIcons = onOpenPackSection)
        }
      }
    }
  }
}
