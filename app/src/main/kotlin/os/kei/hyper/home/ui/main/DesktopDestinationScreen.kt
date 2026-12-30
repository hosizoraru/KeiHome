package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import os.kei.hyper.home.R
import os.kei.hyper.home.ui.components.BlurredBar
import os.kei.hyper.home.ui.components.KeiHomeIconButton as IconButton
import os.kei.hyper.home.ui.components.KeiHomeScaffold as Scaffold
import os.kei.hyper.home.ui.components.KeiHomeTopAppBar as TopAppBar
import os.kei.hyper.home.ui.components.Os4RefreshIconButton
import os.kei.hyper.home.ui.components.keiHomeTopBarScroll
import os.kei.hyper.home.ui.components.rememberKeiHomeBlurBackdrop
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun DesktopDestinationScreen(model: HomeViewModel, section: DesktopSection, onBack: () -> Unit,
  navigationPage: String? = null, onOpenNavigationPage: (String) -> Unit = {}) {
  val isTabletDevice = remember { isTabletLauncherDevice() }
  val dockPage = if (section == DesktopSection.DOCK && !isTabletDevice) {
    DockPage.entries.find { it.route == navigationPage }
  } else null
  val appearancePage = if (section == DesktopSection.APPEARANCE) {
    AppearancePage.entries.find { it.route == navigationPage }
  } else null
  val darkPage = if (section == DesktopSection.DARK_MODE) DarkModePage.entries.find { it.route == navigationPage } else null
  val performancePage = if (section == DesktopSection.PERFORMANCE) {
    PerformancePage.entries.find { it.route == navigationPage }
  } else null
  if (section == DesktopSection.TOOLS || darkPage == DarkModePage.TOOLS) {
    DesktopToolsScreen(model, onBack)
    return
  }
  if (section == DesktopSection.LAUNCHER_SWITCH) {
    LauncherSwitchScreen(model, onBack)
    return
  }
  if (section == DesktopSection.NAVIGATION) {
    NavigationBackdropScreen(model, onBack,
      page = NavigationBackdropPage.entries.firstOrNull { it.route == navigationPage }
        ?: NavigationBackdropPage.OVERVIEW,
      onOpen = { onOpenNavigationPage(it.route) })
    return
  }
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  LaunchedEffect(model, section, darkPage, appearancePage, lifecycle) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      model.observeDesktopStatus(section, darkPage, appearancePage)
    }
  }
  val refreshing by model.refreshing.collectAsStateWithLifecycle()
  val behavior = MiuixScrollBehavior()
  val backdrop = rememberKeiHomeBlurBackdrop()
  val detail = dockPage?.route ?: appearancePage?.route ?: darkPage?.route ?: performancePage?.route
  val pageTag = if (detail == null) section.route else "${section.route}.$detail"
  Scaffold(modifier = Modifier.testTag("desktop.page.$pageTag"), backdrop = backdrop, topBar = {
    BlurredBar(backdrop, backdrop != null) {
      TopAppBar(
        title = stringResource(dockPage?.title ?: appearancePage?.title ?: darkPage?.title ?: performancePage?.title ?: section.title),
        scrollBehavior = behavior,
        color = if (backdrop != null) Color.Transparent else MiuixTheme.colorScheme.surface,
        navigationIcon = { IconButton(onClick = onBack) {
          Icon(rememberSymbolPainter(MiuixIcons.Symbol.ChevronBackward, defaultSize = 28.dp), stringResource(R.string.pack_back))
        } },
        actions = {
          Os4RefreshIconButton(
            busy = 5 in refreshing,
            onClick = { model.refresh(5, section, darkPage, appearancePage) },
            contentDescription = stringResource(R.string.refresh),
          )
        })
    }
  }) { insets ->
    Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
      Column(Modifier.fillMaxSize().keiHomeTopBarScroll(behavior)
        .verticalScroll(rememberScrollState(), overscrollEffect = null).padding(PaddingValues(
          start = 16.dp, end = 16.dp, top = insets.calculateTopPadding() + 4.dp,
          bottom = insets.calculateBottomPadding() + 24.dp)),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (section != DesktopSection.DARK_MODE &&
          section != DesktopSection.PERFORMANCE &&
          section != DesktopSection.APPEARANCE &&
          dockPage == null
        ) {
          DesktopStatusCard(model, section)
        }
        when (section) {
          DesktopSection.DOCK -> when (dockPage) {
            null -> DockSectionContent(
              model = model,
              onOpenPadContent = { onOpenNavigationPage(DockPage.PAD_CONTENT.route) },
              onOpenFloatingTrigger = { onOpenNavigationPage(DockPage.FLOATING_TRIGGER.route) },
            )
            DockPage.PAD_CONTENT -> PadDockContentScreen(model)
            DockPage.FLOATING_TRIGGER -> FloatingDockTriggerZoneScreen(model)
          }
          DesktopSection.APPEARANCE -> DesktopAppearanceContent(model, appearancePage) { onOpenNavigationPage(it.route) }
          DesktopSection.DARK_MODE -> when (darkPage) {
            null -> DarkModeOverview(model) { onOpenNavigationPage(it.route) }
            DarkModePage.WALLPAPER -> {
              WallpaperDimmingSettingsCard(model)
              WallpaperPresetSettingsCard(model)
            }
            DarkModePage.ICONS -> LauncherIconDimmingSettingsCard(model)
            DarkModePage.SPLASH -> DesktopIconSettings(model, DesktopFeature.SPLASH)
            DarkModePage.TOOLS -> Unit // Uses the dedicated diagnostic screen above.
          }
          DesktopSection.PERFORMANCE -> DesktopPerformanceContent(model, performancePage) { onOpenNavigationPage(it.route) }
          else -> section.features.forEach { feature -> DesktopIconSettings(model, feature) }
        }
      }
    }
  }
}

@Composable
private fun DesktopIconSettings(model: HomeViewModel, feature: DesktopFeature) {
  val framework by model.framework.collectAsStateWithLifecycle()
  val effects by model.themeEffects.collectAsStateWithLifecycle()
  val splash by model.splashAppearance.collectAsStateWithLifecycle()
  val splashDarkStyle by model.splashDarkStyle.collectAsStateWithLifecycle()
  val splashIcons by model.splashIcons.state.collectAsStateWithLifecycle()
  when (feature) {
    DesktopFeature.ICON_EFFECTS -> ThemeEffectsCard(effects, framework, model::setPreserveSystemMaterials, showStatus = false)
    DesktopFeature.SPLASH_ICONS -> SplashIconSettingsCard(splashIcons, framework.splashAppearanceInScope(),
      model.splashIcons::save, showStatus = false,
      scopeChecking = framework.desktopScopeChecking(), scopeReadFailed = framework.readFailed)
    DesktopFeature.SPLASH -> SplashAppearanceSettingsCard(splash, framework.splashAppearanceInScope(),
      model::setSplashAppearance, showStatus = false,
      scopeChecking = framework.desktopScopeChecking(), scopeReadFailed = framework.readFailed,
      help = R.string.splash_adapt_help) {
      SplashDarkStyleControls(
        visible = splash.savedChoice == true,
        state = splashDarkStyle,
        inScope = framework.splashAppearanceInScope(),
        scopeChecking = framework.desktopScopeChecking(),
        scopeReadFailed = framework.readFailed,
        onSelect = model::setSplashDarkStyle,
      )
    }
    else -> Unit
  }
}
