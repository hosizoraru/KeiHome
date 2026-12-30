package os.kei.hyper.home.ui.main

import android.app.Application
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.SplashAppearancePreferences
import os.kei.hyper.home.data.SplashDarkStyle
import os.kei.hyper.home.data.ThemeEffectsPreferences
import os.kei.hyper.home.data.WallpaperDimmingPreferences
import os.kei.hyper.home.data.supportsLowBrightnessContrast
import os.kei.hyper.home.status.DesktopAppearanceAction
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.LauncherRestartControl
import os.kei.hyper.home.status.RuntimeStatusProtocol
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.WallpaperPreviewProtocol

internal data class SplashDarkStyleUiState(
  val savedStyle: SplashDarkStyle? = null,
  val loading: Boolean = false,
  val saving: Boolean = false,
  val readFailed: Boolean = false,
  val saveFailed: Boolean = false,
  val unavailable: Boolean = false,
) {
  fun canSave(target: SplashDarkStyle): Boolean =
    !loading && !saving && !unavailable && (readFailed || saveFailed || (savedStyle != null && savedStyle != target))
}

/**
 * Owns Desktop/Appearance/Theme-Effects/Splash/Wallpaper remote settings and queries previously
 * inline in [HomeViewModel].
 */
internal class DesktopAppearanceCoordinator(
  private val application: Application,
  private val scope: CoroutineScope,
  private val framework: StateFlow<FrameworkUiState>,
  private val onSaved: () -> Unit = {},
  private val onScopeChanged: suspend () -> Unit = {},
) {
  private val themeEffectsMutex = Mutex()
  private val splashAppearanceMutex = Mutex()
  private val splashDarkStyleMutex = Mutex()

  private val _desktopAppearance = MutableStateFlow(DesktopAppearanceUiState())
  val desktopAppearance: StateFlow<DesktopAppearanceUiState> = _desktopAppearance

  private val _themeEffects = MutableStateFlow(ThemeEffectsUiState())
  val themeEffects: StateFlow<ThemeEffectsUiState> = _themeEffects

  private val _splashAppearance = MutableStateFlow(ThemeEffectsUiState())
  val splashAppearance: StateFlow<ThemeEffectsUiState> = _splashAppearance

  private val _splashDarkStyle = MutableStateFlow(SplashDarkStyleUiState())
  val splashDarkStyle: StateFlow<SplashDarkStyleUiState> = _splashDarkStyle

  val launcherLabels = LauncherLabelSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val launcherIconDimming =
    LauncherIconDimmingSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val launcherPerformance =
    LauncherPerformanceSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val navigationBackdrop = NavigationBackdropSettings(application, scope, {
    framework.value.connected && !framework.value.readFailed && framework.value.snapshot?.systemInScope == true
  }, onScopeChanged)
  val dockGlass = DockGlassSettings(scope, { framework.value.dockGlassInScope() }, onSaved)
  val padDock = PadDockSettings(scope, { framework.value.dockGlassInScope() }, onSaved)
  val padRecents = PadRecentsSettings(scope, { framework.value.dockGlassInScope() }, onSaved)
  val smallFolderScale = SmallFolderScaleSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val drawerBackground = DrawerBackgroundSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val mamlHdScale = MamlHdScaleSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val searchCapsule = SearchCapsuleSettings(scope, { framework.value.launcherLabelsInScope() }, onSaved)
  val launcherGlass = LauncherGlassSettings(scope, { framework.value.launcherGlassInScope() }, onSaved)
  private val _launcherRestarting = MutableStateFlow(false)
  val launcherRestarting: StateFlow<Boolean> = _launcherRestarting
  private val _launcherRestartFailed = MutableStateFlow(false)
  val launcherRestartFailed: StateFlow<Boolean> = _launcherRestartFailed
  val splashIcons = RemoteBooleanSettings(
    scope, SplashAppearancePreferences::readIcons, SplashAppearancePreferences::saveIcons,
  ) { framework.value.splashAppearanceInScope() }
  val wallpaperDimming = RemoteBooleanSettings(
    scope, WallpaperDimmingPreferences::read, WallpaperDimmingPreferences::save,
  ) { framework.value.wallpaperDimmingInScope() }
  val lowBrightnessContrast = RemoteBooleanSettings(
    scope, WallpaperDimmingPreferences::readContrast, WallpaperDimmingPreferences::saveContrast,
  ) { supportsLowBrightnessContrast() && framework.value.wallpaperDimmingInScope() }
  val wallpaperDimmingStrength = WallpaperDimmingStrengthSettings(scope) {
    framework.value.wallpaperDimmingInScope()
  }
  val wallpaperPreviews = WallpaperPreviewCache { screen, cached, force ->
    WallpaperPreviewProtocol.read(application, screen, cached, force)
  }

  fun readDesktopAppearance(refresh: Boolean = false) {
    if (_desktopAppearance.value.checking) return
    _desktopAppearance.update { it.copy(checking = true, failed = false) }
    scope.launch {
      try {
        val report = FrameworkConnection.service.value?.let {
          RuntimeStatusProtocol.queryDesktopAppearance(
            it,
            if (refresh) DesktopAppearanceAction.REFRESH else DesktopAppearanceAction.INSPECT,
          )
        }
        _desktopAppearance.update { DesktopAppearanceUiState(report, failed = report == null) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        _desktopAppearance.update { it.copy(failed = true) }
      } finally {
        _desktopAppearance.update { it.copy(checking = false) }
      }
    }
  }

  fun readDockGlassSettings() {
    scope.launch { dockGlass.read() }
  }

  fun readPadDockSettings() {
    scope.launch { padDock.read() }
  }

  fun readPadRecentsSettings() {
    scope.launch { padRecents.read() }
  }

  fun readSmallFolderScaleSettings() {
    scope.launch { smallFolderScale.read() }
  }

  fun readDrawerBackgroundSettings() {
    scope.launch { drawerBackground.read() }
  }

  fun readMamlHdScaleSettings() {
    scope.launch { mamlHdScale.read() }
  }

  fun readSearchCapsuleSettings() {
    scope.launch { searchCapsule.read() }
  }

  fun selectDockMode(mode: DockMode) {
    if (_launcherRestarting.value) return
    val dockUi = dockGlass.state.value
    val padUi = padDock.state.value
    val currentDock = dockUi.pending ?: dockUi.saved
    val currentPad = padUi.pending ?: padUi.saved
    if ((currentDock == null && !dockUi.unavailable) || (currentPad == null && !padUi.unavailable)) return
    _launcherRestartFailed.value = false
    val wantDock = mode == DockMode.GLASS_PLATE
    val wantPad = mode == DockMode.PAD_DOCK
    if (currentPad != null && currentPad.enabled != wantPad) padDock.setEnabled(wantPad)
    if (currentDock != null && currentDock.enabled != wantDock) dockGlass.setEnabled(wantDock)
  }

  fun setPadDockFloating(enabled: Boolean) {
    if (_launcherRestarting.value) return
    _launcherRestartFailed.value = false
    padDock.setFloatingDock(enabled)
  }

  fun clearLauncherRestartFailure() {
    _launcherRestartFailed.value = false
  }

  fun restartLauncherForDock(
    currentLauncher: () -> Pair<Int, Long>? = { null },
    isSettled: (previousLauncher: Pair<Int, Long>?) -> Boolean = { false },
    refreshStatus: suspend () -> Unit,
    onUnsettled: () -> Unit = {},
  ) {
    if (_launcherRestarting.value) return
    _launcherRestarting.value = true
    _launcherRestartFailed.value = false
    val previousLauncher = currentLauncher()
    scope.launch {
      var settled = false
      try {
        val code = LauncherRestartControl.request(application)
        if (code == LauncherRestartControl.SENT) {
          for (waitMs in longArrayOf(800L, 900L, 1_100L, 1_300L, 1_600L, 2_000L)) {
            kotlinx.coroutines.delay(waitMs)
            refreshStatus()
            if (isSettled(previousLauncher)) {
              settled = true
              break
            }
          }
        } else {
          _launcherRestartFailed.value = true
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        _launcherRestartFailed.value = true
      } finally {
        _launcherRestarting.value = false
        if (!settled && !_launcherRestartFailed.value) onUnsettled()
      }
    }
  }

  fun readLauncherGlassSettings() {
    scope.launch { launcherGlass.read() }
  }

  fun readLauncherLabelSettings() {
    scope.launch { launcherLabels.read() }
  }

  fun readLauncherIconDimmingSettings() {
    scope.launch { launcherIconDimming.read() }
  }

  fun readLauncherPerformanceSettings() {
    scope.launch { launcherPerformance.read() }
  }

  suspend fun readDesktopSettings(
    section: DesktopSection?,
    darkPage: DarkModePage?,
    appearancePage: AppearancePage? = null,
  ) {
    if (section == null || (section == DesktopSection.APPEARANCE &&
        (appearancePage == null || appearancePage == AppearancePage.LABELS || appearancePage == AppearancePage.ICONS_FOLDERS))) {
      launcherLabels.read()
    }
    if (section == null || (section == DesktopSection.APPEARANCE &&
        (appearancePage == null || appearancePage == AppearancePage.ICONS_FOLDERS))) {
      smallFolderScale.read()
    }
    if (section == null || (section == DesktopSection.APPEARANCE &&
        (appearancePage == null || appearancePage == AppearancePage.DRAWER))) {
      drawerBackground.read()
    }
    if (section == null || (section == DesktopSection.APPEARANCE &&
        (appearancePage == null || appearancePage == AppearancePage.SEARCH))) {
      searchCapsule.read()
    }
    if (section == null || darkPage == DarkModePage.ICONS) launcherIconDimming.read()
    if (section == null || darkPage == DarkModePage.WALLPAPER) {
      wallpaperDimming.read()
      wallpaperDimmingStrength.read()
    }
    if ((section == null || section == DesktopSection.DARK_MODE && darkPage == null) && supportsLowBrightnessContrast()) {
      lowBrightnessContrast.read()
    }
    if (section == null || section == DesktopSection.PERFORMANCE) {
      launcherPerformance.read()
      mamlHdScale.read()
    }
    if (section == null || section == DesktopSection.DOCK ||
      (section == DesktopSection.APPEARANCE && (appearancePage == null || appearancePage == AppearancePage.SEARCH))) {
      launcherGlass.read()
    }
    if (section == null || section == DesktopSection.DOCK) {
      dockGlass.read()
      padDock.read()
      if (!isTabletLauncherDevice()) padRecents.read()
    }
    if (section == DesktopSection.ICONS) {
      readThemeEffects()
      splashIcons.read()
    }
    if (darkPage == DarkModePage.SPLASH) readSplashAppearance()
  }

  fun hasSectionRefreshFailure(
    desktopSection: DesktopSection,
    darkPage: DarkModePage?,
    homeScreenRuntime: RuntimeStatusUiState,
    appearancePage: AppearancePage? = null,
  ): Boolean = when (desktopSection) {
    DesktopSection.LAUNCHER_SWITCH -> false
    DesktopSection.ICONS -> _themeEffects.value.readFailed || splashIcons.state.value.readFailed
    DesktopSection.DARK_MODE -> when (darkPage) {
      null -> supportsLowBrightnessContrast() && lowBrightnessContrast.state.value.readFailed
      DarkModePage.WALLPAPER -> wallpaperDimming.state.value.readFailed || wallpaperDimmingStrength.state.value.failed
      DarkModePage.ICONS -> launcherIconDimming.state.value.failed || homeScreenRuntime.readFailed || homeScreenRuntime.timedOut
      DarkModePage.SPLASH -> _splashAppearance.value.readFailed || _splashDarkStyle.value.readFailed
      DarkModePage.TOOLS -> false
    }
    else -> homeScreenRuntime.readFailed || homeScreenRuntime.timedOut ||
      when (desktopSection) {
        DesktopSection.DOCK -> dockGlass.state.value.failed || padDock.state.value.failed ||
          launcherGlass.state.value.failed || (!isTabletLauncherDevice() && padRecents.state.value.failed)
        DesktopSection.APPEARANCE -> when (appearancePage) {
          null -> launcherLabels.state.value.failed || launcherGlass.state.value.failed ||
            smallFolderScale.state.value.failed || drawerBackground.state.value.failed ||
            searchCapsule.state.value.failed
          AppearancePage.SEARCH -> launcherGlass.state.value.failed || searchCapsule.state.value.failed
          AppearancePage.LABELS -> launcherLabels.state.value.failed
          AppearancePage.ICONS_FOLDERS -> launcherLabels.state.value.failed || smallFolderScale.state.value.failed
          AppearancePage.DRAWER -> drawerBackground.state.value.failed
        }
        DesktopSection.PERFORMANCE -> launcherPerformance.state.value.failed || mamlHdScale.state.value.failed
        DesktopSection.DARK_MODE -> false
        else -> false
      }
  }

  suspend fun readThemeEffects() {
    themeEffectsMutex.withLock {
      val service = FrameworkConnection.service.value ?: return
      if (!framework.value.themeEffectsInScope() || _themeEffects.value.saving || _themeEffects.value.saveFailed) return
      _themeEffects.update { it.copy(loading = it.savedChoice == null) }
      try {
        val saved = ThemeEffectsPreferences.read(service)
        // A read that was already running must not clear a queued save's busy state.
        if (FrameworkConnection.service.value === service && !_themeEffects.value.saving) {
          _themeEffects.value = ThemeEffectsUiState(savedChoice = saved)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: UnsupportedOperationException) {
        if (FrameworkConnection.service.value === service && !_themeEffects.value.saving) {
          _themeEffects.value = ThemeEffectsUiState(unavailable = true)
        }
      } catch (_: Exception) {
        if (FrameworkConnection.service.value === service && !_themeEffects.value.saving) {
          _themeEffects.value = ThemeEffectsUiState(readFailed = true)
        }
      } finally {
        if (FrameworkConnection.service.value === service) _themeEffects.update { it.copy(loading = false) }
      }
    }
  }

  fun setPreserveSystemMaterials(enabled: Boolean) {
    val service = FrameworkConnection.service.value ?: return
    val state = _themeEffects.value
    if (!framework.value.themeEffectsInScope() || !state.canSaveThemeEffects(enabled)) return
    _themeEffects.update { it.copy(saving = true) }
    scope.launch {
      themeEffectsMutex.withLock {
        try {
          if (FrameworkConnection.service.value !== service || !framework.value.themeEffectsInScope()) return@withLock
          ThemeEffectsPreferences.save(service, enabled)
          if (FrameworkConnection.service.value === service) {
            _themeEffects.value = ThemeEffectsUiState(savedChoice = enabled)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: UnsupportedOperationException) {
          if (FrameworkConnection.service.value === service) {
            _themeEffects.update { it.copy(unavailable = true) }
          }
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service) {
            _themeEffects.update { it.copy(saveFailed = true) }
          }
        } finally {
          if (FrameworkConnection.service.value === service) _themeEffects.update { it.copy(saving = false) }
        }
      }
    }
  }

  suspend fun readSplashAppearance() {
    splashIcons.read()
    readSplashBackgroundAppearance()
    readSplashDarkStyle()
  }

  private suspend fun readSplashDarkStyle() = splashDarkStyleMutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!framework.value.splashAppearanceInScope() || _splashDarkStyle.value.saving ||
      _splashDarkStyle.value.saveFailed
    ) return@withLock
    _splashDarkStyle.update { it.copy(loading = it.savedStyle == null) }
    try {
      val saved = SplashAppearancePreferences.readStyle(service)
      if (FrameworkConnection.service.value === service && !_splashDarkStyle.value.saving) {
        _splashDarkStyle.value = SplashDarkStyleUiState(savedStyle = saved)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service && !_splashDarkStyle.value.saving) {
        _splashDarkStyle.value = SplashDarkStyleUiState(unavailable = true)
      }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service && !_splashDarkStyle.value.saving) {
        _splashDarkStyle.value = SplashDarkStyleUiState(readFailed = true)
      }
    } finally {
      if (FrameworkConnection.service.value === service) _splashDarkStyle.update { it.copy(loading = false) }
    }
  }

  fun setSplashDarkStyle(style: SplashDarkStyle) {
    val service = FrameworkConnection.service.value ?: return
    if (!framework.value.splashAppearanceInScope() ||
      !_splashDarkStyle.value.canSave(style)
    ) return
    _splashDarkStyle.update { it.copy(saving = true) }
    scope.launch {
      splashDarkStyleMutex.withLock {
        try {
          if (FrameworkConnection.service.value !== service ||
            !framework.value.splashAppearanceInScope()
          ) return@withLock
          SplashAppearancePreferences.saveStyle(service, style)
          if (FrameworkConnection.service.value === service) {
            _splashDarkStyle.value = SplashDarkStyleUiState(savedStyle = style)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: UnsupportedOperationException) {
          if (FrameworkConnection.service.value === service) _splashDarkStyle.update { it.copy(unavailable = true) }
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service) _splashDarkStyle.update { it.copy(saveFailed = true) }
        } finally {
          if (FrameworkConnection.service.value === service) _splashDarkStyle.update { it.copy(saving = false) }
        }
      }
    }
  }

  private suspend fun readSplashBackgroundAppearance() = splashAppearanceMutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!framework.value.splashAppearanceInScope() || _splashAppearance.value.saving ||
      _splashAppearance.value.saveFailed
    ) return@withLock
    _splashAppearance.update { it.copy(loading = it.savedChoice == null) }
    try {
      val saved = SplashAppearancePreferences.read(service)
      if (FrameworkConnection.service.value === service && !_splashAppearance.value.saving) {
        _splashAppearance.value = ThemeEffectsUiState(savedChoice = saved)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service && !_splashAppearance.value.saving) {
        _splashAppearance.value = ThemeEffectsUiState(unavailable = true)
      }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service && !_splashAppearance.value.saving) {
        _splashAppearance.value = ThemeEffectsUiState(readFailed = true)
      }
    } finally {
      if (FrameworkConnection.service.value === service) _splashAppearance.update { it.copy(loading = false) }
    }
  }

  fun setSplashAppearance(enabled: Boolean) {
    val service = FrameworkConnection.service.value ?: return
    if (!framework.value.splashAppearanceInScope() ||
      !_splashAppearance.value.canSaveThemeEffects(enabled)
    ) return
    _splashAppearance.update { it.copy(saving = true) }
    scope.launch {
      splashAppearanceMutex.withLock {
        try {
          if (FrameworkConnection.service.value !== service ||
            !framework.value.splashAppearanceInScope()
          ) return@withLock
          SplashAppearancePreferences.save(service, enabled)
          if (FrameworkConnection.service.value === service) {
            _splashAppearance.value = ThemeEffectsUiState(savedChoice = enabled)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: UnsupportedOperationException) {
          if (FrameworkConnection.service.value === service) _splashAppearance.update { it.copy(unavailable = true) }
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service) _splashAppearance.update { it.copy(saveFailed = true) }
        } finally {
          if (FrameworkConnection.service.value === service) _splashAppearance.update { it.copy(saving = false) }
        }
      }
    }
  }

  fun reset() {
    _themeEffects.value = ThemeEffectsUiState()
    launcherLabels.reset()
    launcherIconDimming.reset()
    launcherPerformance.reset()
    navigationBackdrop.reset()
    dockGlass.reset()
    padDock.reset()
    padRecents.reset()
    smallFolderScale.reset()
    drawerBackground.reset()
    mamlHdScale.reset()
    searchCapsule.reset()
    _launcherRestarting.value = false
    _launcherRestartFailed.value = false
    launcherGlass.reset()
    _splashAppearance.value = ThemeEffectsUiState()
    _splashDarkStyle.value = SplashDarkStyleUiState()
    splashIcons.reset()
    wallpaperDimming.reset()
    lowBrightnessContrast.reset()
    wallpaperDimmingStrength.reset()
  }
}
