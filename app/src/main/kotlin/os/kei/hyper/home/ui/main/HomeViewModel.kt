package os.kei.hyper.home.ui.main

import android.app.Application
import android.content.res.Configuration
import android.net.Uri
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import os.kei.hyper.home.BuildConfig
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.AppUpdateChecker
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InitialActivationPreferences
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.MonetActionStatus
import os.kei.hyper.home.data.MonetCustomization
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.iconPackTargets
import os.kei.hyper.home.iconpack.CustomIconStore
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.iconpack.NativeIconAdaptations
import os.kei.hyper.home.iconpack.apple.AppleIconRepository
import os.kei.hyper.home.iconpack.perfect.PerfectIconRepository
import os.kei.hyper.home.status.FrameworkBinderRefresher
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.LibxposedStaticScopeClient
import os.kei.hyper.home.status.NativeThemeApplyWindow
import os.kei.hyper.home.status.RuntimeStatusProtocol
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.StaticScopeRequests
import os.kei.hyper.home.status.SystemIconThemeReport
import os.kei.hyper.home.status.frameworkBindings
import os.kei.hyper.home.status.readFrameworkSnapshot
import os.kei.hyper.home.status.reloadSingleJavaTarget
import os.kei.hyper.home.status.reloadStaleJavaTargets
import os.kei.hyper.home.ui.apple.ApplePackController
import os.kei.hyper.home.ui.perfect.PerfectPackController

internal data class FrameworkUiState(
  val connected: Boolean = false,
  val snapshot: FrameworkSnapshot? = null,
  val readFailed: Boolean = false,
  val checking: Boolean = false,
)

internal fun FrameworkUiState.themeEffectsInScope(): Boolean =
  connected && !readFailed && snapshot?.let { it.systemInScope || it.systemUiInScope } == true

internal fun FrameworkUiState.splashAppearanceInScope(): Boolean =
  connected && !readFailed && snapshot?.systemUiInScope == true

internal fun FrameworkUiState.wallpaperDimmingInScope(): Boolean =
  connected && !readFailed && snapshot?.systemInScope == true

internal fun FrameworkUiState.dockGlassInScope(): Boolean =
  launcherScopeGranted()

internal fun FrameworkUiState.launcherGlassInScope(): Boolean =
  launcherScopeGranted()

internal fun FrameworkUiState.launcherLabelsInScope(): Boolean =
  launcherScopeGranted()

private fun FrameworkUiState.launcherScopeGranted(): Boolean =
  connected && !readFailed && snapshot?.launcherInScope == true

internal data class MonetUiState(
  val snapshot: MonetPaletteSnapshot? = null,
  val readFailed: Boolean = false,
  val action: MonetActionStatus = MonetActionStatus.IDLE,
  val submittedChoice: MonetCustomization? = null,
  val loading: Boolean = false,
)

internal data class StatusAppSummary(
  val installedApps: Int? = null,
  val nightApps: Int? = null,
  val monetApps: Int? = null,
  val coveredApps: Int? = null,
  val scanning: Boolean = false,
  val coverageLoading: Boolean = false,
)

internal data class ThemeEffectsUiState(
  val savedChoice: Boolean? = null,
  val loading: Boolean = false,
  val saving: Boolean = false,
  val readFailed: Boolean = false,
  val saveFailed: Boolean = false,
  val unavailable: Boolean = false,
)

// An unknown choice may only be recovered by an explicit write of off.
internal fun ThemeEffectsUiState.canSaveThemeEffects(enabled: Boolean): Boolean =
  !saving && !loading && !unavailable &&
    ((savedChoice != null && !readFailed) || (!enabled && (readFailed || saveFailed)))

internal data class AppsUiState(
  val capabilities: List<InstalledIconCapability>? = null,
  val loading: Boolean = false,
  val error: String? = null,
  val previewGeneration: Int = 0,
)

internal data class PageRefreshResult(val completedAt: Long, val failed: Boolean)

internal class HomeViewModel(application: Application) : AndroidViewModel(application) {
  val nativeThemeApplyWindow = NativeThemeApplyWindow(viewModelScope)
  val preferences = AppPreferences.get(application)
  val initialActivation = InitialActivationPreferences(application)

  val browserOptions: StateFlow<IconBrowserOptions>
    field = MutableStateFlow(preferences.readBrowserOptions())
  val packSort: StateFlow<Pair<Int, Boolean>>
    field = MutableStateFlow(preferences.readPackSort())

  fun updatePackSort(order: Int, reverse: Boolean) {
    packSort.value = order.coerceIn(0, 3) to reverse
    preferences.savePackSort(order, reverse)
  }

  fun updateBrowserOptions(value: IconBrowserOptions) {
    browserOptions.value = value
    preferences.saveBrowserOptions(value)
  }

  fun setRememberMenuSelections(value: Boolean) {
    preferences.setRememberMenuSelections(value)
    if (value) {
      preferences.saveBrowserOptions(browserOptions.value)
      preferences.savePackSort(packSort.value.first, packSort.value.second)
    }
  }

  val browserSource = MutableStateFlow<IconBrowserSource?>(null)
  val browserSourceLoading: StateFlow<Boolean>
    field = MutableStateFlow(false)
  val deviceEnvironment: StateFlow<AboutDeviceDetails?>
    field = MutableStateFlow(null)
  val deviceEnvironmentRefreshing: StateFlow<Boolean>
    field = MutableStateFlow(false)
  private var deviceEnvironmentRead: Job? = null

  private val appUpdateChecker = AppUpdateChecker()
  private var appUpdateCheckJob: Job? = null
  val appUpdate: StateFlow<AppUpdateUiState>
    field = MutableStateFlow(AppUpdateUiState())

  internal fun checkAppUpdates(currentVersion: String = BuildConfig.VERSION_NAME) {
    if (appUpdateCheckJob?.isActive == true) return
    appUpdate.update { it.copy(checking = true) }
    appUpdateCheckJob = viewModelScope.launch {
      try {
        val outcome = appUpdateChecker.check(currentVersion)
        appUpdate.update {
          it.copy(
            checking = false,
            outcome = outcome,
            checkNonce = it.checkNonce + 1,
          )
        }
      } catch (cancelled: CancellationException) {
        appUpdate.update { it.copy(checking = false) }
        throw cancelled
      } finally {
        appUpdateCheckJob = null
      }
    }
  }

  internal fun refreshDeviceEnvironment() {
    deviceEnvironmentRead?.cancel()
    deviceEnvironmentRead = viewModelScope.launch {
      deviceEnvironmentRefreshing.value = true
      try {
        val granted = framework.value.snapshot?.grantedScope.orEmpty()
        deviceEnvironment.value = withContext(Dispatchers.IO) { loadAboutDeviceDetails(getApplication(), granted) }
      } finally {
        if (deviceEnvironmentRead === currentCoroutineContext()[Job]) {
          deviceEnvironmentRefreshing.value = false
        }
      }
    }
  }

  val framework: StateFlow<FrameworkUiState>
    field = MutableStateFlow(FrameworkUiState(checking = true))
  val scopeRequests = StaticScopeRequests(viewModelScope, onReconciled = { readFramework() })
  private var scopeClient: LibxposedStaticScopeClient? = null
  val runtime: StateFlow<RuntimeStatusUiState>
    field = MutableStateFlow(RuntimeStatusUiState(checking = true))
  val homeScreenRuntime: StateFlow<RuntimeStatusUiState>
    field = MutableStateFlow(RuntimeStatusUiState(checking = true))
  val refreshing: StateFlow<Set<Int>>
    field = MutableStateFlow(emptySet())
  val reloadingTargets: StateFlow<Set<String>>
    field = MutableStateFlow(emptySet())
  val refreshResults: StateFlow<Map<Int, PageRefreshResult>>
    field = MutableStateFlow(emptyMap())

  private var homeScreenConfirmation: Job? = null
  private var previewCacheRevision = 0L
  private val packRepository = IconPackRepository(application)
  private val perfectRepository = PerfectIconRepository.shared(application)
  private val appleRepository by lazy { AppleIconRepository(application) }
  private val nativeIconAdaptations = NativeIconAdaptations(application)

  val packPreviews = IconPackPreviewRepository(application)
  val currentPreviews = CurrentIconPreviewRepository(application,
    { pack, entry -> packPreviews.loadApplied(pack, entry) })

  val customIcons by lazy {
    CustomIconsController(
      application, viewModelScope, packRepository, packPreviews,
      onCustomSaved = { pkg -> setPreservedIconPackages(preferences.state.value.preservedIconPackages - pkg) },
      onOriginalPreserved = { pkg -> setPreservedIconPackages(preferences.state.value.preservedIconPackages + pkg) },
    )
  }

  private val monetController = MonetController(
    application = application,
    scope = viewModelScope,
    preferences = preferences,
    activeThemeLocalId = { runtime.value.report?.iconTheme?.localId },
    colorOsPaletteUnavailable = ::colorOsPaletteUnavailable,
  )
  val monet: StateFlow<MonetUiState>
    get() = monetController.state

  internal val aiHdIcon = AiHdIconCoordinator(application, viewModelScope, preferences)

  private val desktopCoordinator = DesktopAppearanceCoordinator(
    application = application,
    scope = viewModelScope,
    framework = framework,
    onSaved = ::scheduleHomeScreenConfirmation,
    onScopeChanged = { readFramework() },
  )
  val desktopAppearance: StateFlow<DesktopAppearanceUiState> get() = desktopCoordinator.desktopAppearance
  val themeEffects: StateFlow<ThemeEffectsUiState> get() = desktopCoordinator.themeEffects
  val splashAppearance: StateFlow<ThemeEffectsUiState> get() = desktopCoordinator.splashAppearance
  val splashDarkStyle: StateFlow<SplashDarkStyleUiState> get() = desktopCoordinator.splashDarkStyle
  val launcherLabels: LauncherLabelSettings get() = desktopCoordinator.launcherLabels
  val launcherIconDimming: LauncherIconDimmingSettings get() = desktopCoordinator.launcherIconDimming
  val launcherPerformance: LauncherPerformanceSettings get() = desktopCoordinator.launcherPerformance
  val navigationBackdrop: NavigationBackdropSettings get() = desktopCoordinator.navigationBackdrop
  val dockGlass: DockGlassSettings get() = desktopCoordinator.dockGlass
  val padDock: PadDockSettings get() = desktopCoordinator.padDock
  val padRecents: PadRecentsSettings get() = desktopCoordinator.padRecents
  val smallFolderScale: SmallFolderScaleSettings get() = desktopCoordinator.smallFolderScale
  val drawerBackground: DrawerBackgroundSettings get() = desktopCoordinator.drawerBackground
  val mamlHdScale: MamlHdScaleSettings get() = desktopCoordinator.mamlHdScale
  val searchCapsule: SearchCapsuleSettings get() = desktopCoordinator.searchCapsule
  val launcherGlass: LauncherGlassSettings get() = desktopCoordinator.launcherGlass
  val launcherRestarting: StateFlow<Boolean> get() = desktopCoordinator.launcherRestarting
  val launcherRestartFailed: StateFlow<Boolean> get() = desktopCoordinator.launcherRestartFailed
  val splashIcons: RemoteBooleanSettings get() = desktopCoordinator.splashIcons
  val wallpaperDimming: RemoteBooleanSettings get() = desktopCoordinator.wallpaperDimming
  val lowBrightnessContrast: RemoteBooleanSettings get() = desktopCoordinator.lowBrightnessContrast
  val wallpaperDimmingStrength: WallpaperDimmingStrengthSettings get() = desktopCoordinator.wallpaperDimmingStrength
  val wallpaperPreviews: WallpaperPreviewCache get() = desktopCoordinator.wallpaperPreviews

  fun readDesktopAppearance(refresh: Boolean = false) = desktopCoordinator.readDesktopAppearance(refresh)
  fun readDockGlassSettings() = desktopCoordinator.readDockGlassSettings()
  fun readPadDockSettings() = desktopCoordinator.readPadDockSettings()
  fun readPadRecentsSettings() = desktopCoordinator.readPadRecentsSettings()
  fun readSmallFolderScaleSettings() = desktopCoordinator.readSmallFolderScaleSettings()
  fun readDrawerBackgroundSettings() = desktopCoordinator.readDrawerBackgroundSettings()
  fun readMamlHdScaleSettings() = desktopCoordinator.readMamlHdScaleSettings()
  fun readSearchCapsuleSettings() = desktopCoordinator.readSearchCapsuleSettings()
  fun selectDockMode(mode: DockMode) = desktopCoordinator.selectDockMode(mode)
  fun setPadDockFloating(enabled: Boolean) = desktopCoordinator.setPadDockFloating(enabled)
  fun clearLauncherRestartFailure() = desktopCoordinator.clearLauncherRestartFailure()
  fun restartLauncherForDock() = desktopCoordinator.restartLauncherForDock(
    currentLauncher = {
      homeScreenRuntime.value.report?.let { report ->
        val pid = report.launcherPid
        val ticks = report.launcherStartTicks
        if (pid != null && ticks != null) pid to ticks else null
      }
    },
    isSettled = { previousLauncher ->
      val runtime = homeScreenRuntime.value
      val scope = framework.value
      val now = SystemClock.elapsedRealtime()
      isDockRestartSettled(
        padState = desktopCoordinator.padDock.state.value,
        dockState = desktopCoordinator.dockGlass.state.value,
        glassState = desktopCoordinator.launcherGlass.state.value,
        padRecentsState = desktopCoordinator.padRecents.state.value,
        runtime = runtime,
        previousLauncher = previousLauncher,
        inScope = scope.dockGlassInScope(),
        glassInScope = scope.launcherGlassInScope(),
        isTabletDevice = isTabletLauncherDevice(),
        now = now,
        moduleVersion = BuildConfig.VERSION_CODE.toLong(),
        launcherNeedsRestart = launcherNeedsRestart(runtime.report?.launcherStartTicks, now),
      )
    },
    refreshStatus = { refreshHomeScreenStatus() },
    onUnsettled = { desktopStatusPollWake.tryEmit(Unit) },
  )
  fun readLauncherGlassSettings() = desktopCoordinator.readLauncherGlassSettings()
  fun readLauncherLabelSettings() = desktopCoordinator.readLauncherLabelSettings()
  fun readLauncherIconDimmingSettings() = desktopCoordinator.readLauncherIconDimmingSettings()
  fun readLauncherPerformanceSettings() = desktopCoordinator.readLauncherPerformanceSettings()
  fun setPreserveSystemMaterials(enabled: Boolean) = desktopCoordinator.setPreserveSystemMaterials(enabled)
  fun setSplashAppearance(enabled: Boolean) = desktopCoordinator.setSplashAppearance(enabled)
  fun setSplashDarkStyle(style: os.kei.hyper.home.data.SplashDarkStyle) = desktopCoordinator.setSplashDarkStyle(style)
  suspend fun refreshHomeScreenStatus() { readRuntimeStatus(includeIconTheme = false, force = true) }

  private fun scheduleHomeScreenConfirmation() {
    homeScreenConfirmation?.cancel()
    homeScreenConfirmation = viewModelScope.launch {
      delay(150L)
      refreshHomeScreenStatus()
      for (retryDelay in longArrayOf(400L, 1_000L)) {
        if (!desktopConfirmationPending()) break
        delay(retryDelay)
        refreshHomeScreenStatus()
      }
    }
  }

  private val desktopStatusPollWake = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

  private fun launcherNeedsRestart(startTicks: Long?, now: Long): Boolean {
    val app = getApplication<Application>()
    val updatedAt = runCatching {
      app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)
    val ticksPerSecond = runCatching {
      android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK)
    }.getOrDefault(100L)
    return launcherNeedsRestartAfterUpdate(
      launcherStartTicks = startTicks,
      ticksPerSecond = ticksPerSecond,
      moduleLastUpdateTimeMs = updatedAt,
      nowWallMs = System.currentTimeMillis(),
      nowElapsedMs = now,
    )
  }

  private fun desktopConfirmationPending(): Boolean {
    if (FrameworkConnection.service.value == null) return false
    val scope = framework.value
    val runtime = homeScreenRuntime.value
    val now = SystemClock.elapsedRealtime()
    val version = BuildConfig.VERSION_CODE.toLong()
    val dark = getApplication<Application>().resources.configuration.uiMode and
      Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val glass = desktopCoordinator.launcherGlass.state.value
    val performance = desktopCoordinator.launcherPerformance.state.value
    val launcherInScope = scope.launcherLabelsInScope()
    val glassInScope = scope.launcherGlassInScope()
    val tablet = isTabletLauncherDevice()
    return buildList {
      add(desktopDockStatus(desktopCoordinator.dockGlass.state.value, runtime, scope.dockGlassInScope(), now, version))
      add(desktopPadDockStatus(desktopCoordinator.padDock.state.value, runtime, scope.dockGlassInScope(), now, version,
        launcherNeedsRestart = launcherNeedsRestart(runtime.report?.launcherStartTicks, now), isTabletDevice = tablet))
      if (!tablet) {
        add(desktopPadRecentsStatus(desktopCoordinator.padRecents.state.value, runtime, scope.dockGlassInScope(), now, version))
      }
      add(desktopGlassStatus(glass, runtime, glassInScope, now, version))
      add(desktopSearchGlassStatus(glass, runtime, glassInScope, now, version))
      add(desktopLabelStatus(desktopCoordinator.launcherLabels.state.value, runtime, launcherInScope, now, version))
      add(desktopSmallFolderScaleStatus(desktopCoordinator.smallFolderScale.state.value, runtime, launcherInScope, now, version))
      add(desktopDrawerBackgroundStatus(desktopCoordinator.drawerBackground.state.value, runtime, launcherInScope, now, version))
      add(desktopMamlHdScaleStatus(desktopCoordinator.mamlHdScale.state.value, runtime, launcherInScope, now, version))
      add(desktopSearchCapsuleStatus(desktopCoordinator.searchCapsule.state.value, runtime, launcherInScope, now, version))
      add(desktopIconDimmingStatus(
        desktopCoordinator.launcherIconDimming.state.value, runtime, launcherInScope, dark, now, version,
      ))
      add(desktopMamlZipShareStatus(performance, runtime, launcherInScope, now, version))
      add(desktopMamlZipReleaseStatus(performance, runtime, launcherInScope, now, version))
      add(desktopBgThreadPriorityStatus(performance, runtime, launcherInScope, now, version))
    }.any {
      it == DesktopFeatureStatus.PENDING || it == DesktopFeatureStatus.UNKNOWN ||
        it == DesktopFeatureStatus.TIMED_OUT || it == DesktopFeatureStatus.READ_FAILED
    }
  }

  private val pageObservations = LinkedHashMap<Long, Int>()
  private val visiblePage: Int? get() = pageObservations.values.lastOrNull()
  private var pageObservation = 0L

  private val packImportCoordinator: NativePackImportCoordinator = NativePackImportCoordinator(
    application = application,
    scope = viewModelScope,
    preferences = preferences,
    packRepository = packRepository,
    packPreviews = packPreviews,
    appleRepository = { appleRepository },
    applePacks = { applePacks },
    runtime = runtime,
    launcherIconTargets = ::launcherIconTargets,
    computePreparedFingerprint = { baseSourceId, appearance, selected, pack, includePalette ->
      completionProbeCoordinator.computePreparedFingerprint(baseSourceId, appearance, selected, pack, includePalette)
    },
    disableMonetForNonMonetColorOs = monetController::disableForNonMonetColorOs,
    onRefreshAppliedIconTheme = ::refreshAppliedIconTheme,
    onEditPrepared = ::observeEditedIcon,
  )

  val iconPacks: StateFlow<IconPacksUiState> get() = packImportCoordinator.iconPacks
  internal val importedPackRevision: StateFlow<Int> get() = packImportCoordinator.importedPackRevision

  val applePacks: ApplePackController by lazy {
    ApplePackController(
      viewModelScope, appleRepository,
      keepLatestGeneratedPacks = { preferences.state.value.keepLatestGeneratedPacks },
    ) { packImportCoordinator.markDirtyAndRefresh() }
  }

  internal val perfectPacks = PerfectPackController(
    application, viewModelScope, perfectRepository, packRepository,
    keepLatestGeneratedPacks = { preferences.state.value.keepLatestGeneratedPacks },
    onResourcesRemoved = { removedStyles ->
      if (os.kei.hyper.home.ui.perfect.affectedPerfectCompletionStyle(
          preferences.state.value.systemIconFallback, removedStyles,
        ) != null
      ) {
        preferences.setPerfectIconCompletion(null)
      }
    },
  ) { packImportCoordinator.bumpImportedRevisionAndRefresh() }

  internal val iconMasks = IconMaskController(
    context = application,
    scope = viewModelScope,
    onLoaded = { custom ->
      if (custom != null && !preferences.hasExplicitIconMaskMode() &&
        preferences.state.value.iconMaskMode == os.kei.hyper.home.data.IconMaskMode.AUTO) {
        preferences.setIconMaskMode(os.kei.hyper.home.data.IconMaskMode.CUSTOM)
      }
    },
    onImported = {
      preferences.setIconMaskMode(os.kei.hyper.home.data.IconMaskMode.CUSTOM)
    },
    onReset = {
      if (preferences.state.value.iconMaskMode == os.kei.hyper.home.data.IconMaskMode.CUSTOM) {
        preferences.setIconMaskMode(os.kei.hyper.home.data.IconMaskMode.AUTO)
      }
    },
  ) {
    clearPreviewCache()
    perfectPacks.invalidateMaskPreview()
  }

  private val appsCoordinator: AppsInventoryCoordinator = AppsInventoryCoordinator(
    application = application,
    scope = viewModelScope,
    browserSource = browserSource,
    browserSourceLoading = browserSourceLoading,
    runtime = runtime,
    visiblePage = { visiblePage },
    currentFallbackSource = { packImportCoordinator.currentFallbackSource() },
    iconPacksState = { packImportCoordinator.iconPacks.value },
    onClearAllPreviews = ::clearPreviewCache,
    previewCacheRevision = { previewCacheRevision },
    onInvalidatePackagePreviews = { targets, installedPackChanged ->
      currentPreviews.invalidatePackages(targets)
      if (installedPackChanged) packPreviews.clear()
    },
    onInstalledPacksInvalidated = { installedPackChanged ->
      packImportCoordinator.markDirty()
      if (installedPackChanged) packRepository.invalidateInstalled()
    },
    onRefreshIconPacks = { viewModelScope.launch { packImportCoordinator.readIconPacks() } },
    onLauncherPackageChanged = ::refreshDeviceEnvironment,
  )

  val apps: StateFlow<AppsUiState> get() = appsCoordinator.apps
  val statusAppSummary: StateFlow<StatusAppSummary> get() = appsCoordinator.statusAppSummary
  internal val packageInventoryRevision: StateFlow<Int> get() = appsCoordinator.packageInventoryRevision
  val previews: IconPreviewRepository get() = appsCoordinator.previews

  private val completionProbeCoordinator: CompletionProbeCoordinator = CompletionProbeCoordinator(
    scope = viewModelScope,
    browserSource = browserSource,
    iconPacks = iconPacks,
    preferences = preferences.state,
    packageInventoryRevision = packageInventoryRevision,
    perfectCatalogKey = perfectPacks.state.map { state ->
      state.catalog?.let { "${it.sourceHash}:${it.downloadedStyles.sorted().joinToString(",")}" }
    },
    customMaskDigest = iconMasks.state.map { it.custom?.digest },
    customIconRevision = CustomIconStore.revision,
    runtimeThemeKey = runtime.map { it.report?.iconTheme?.let { t -> t.localId to t.title } },
    staticAppearanceMode = runtime.map {
      it.report?.iconTheme?.staticAppearanceMode
        ?: os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.UNKNOWN
    },
    resolveActivePack = { packImportCoordinator.currentFallbackSource() },
    backend = AndroidCompletionProbeBackend(
      application = application,
      packRepository = packRepository,
      perfectRepository = perfectRepository,
      nativeIconAdaptations = nativeIconAdaptations,
      launcherIconTargets = ::launcherIconTargets,
    ),
    onAssessmentChanged = { assessment ->
      val summary = assessment.diagnosticSummary()
      android.util.Log.i("KeiHomePackUpdate", "Active icon pack assessment: $summary")
      if (assessment.updateNeeded) {
        viewModelScope.launch(Dispatchers.IO) {
          os.kei.hyper.home.status.AppLogStore.record(
            application,
            os.kei.hyper.home.status.AppLogStore.Level.INFO,
            "Icon pack update needed: $summary",
          )
        }
      }
    },
  )

  val iconPackUpdateAssessment: StateFlow<IconPackUpdateAssessment>
    get() = completionProbeCoordinator.iconPackUpdateAssessment
  val iconPackUpdateNeeded: StateFlow<Boolean> get() = completionProbeCoordinator.iconPackUpdateNeeded
  val activeInstalledPackUpdated: StateFlow<Boolean> get() = completionProbeCoordinator.activeInstalledPackUpdated
  val currentPackBuildFingerprint: StateFlow<String?> get() = completionProbeCoordinator.currentPackBuildFingerprint

  private class InFlightFrameworkRead(
    val service: XposedService,
    val deferred: Deferred<Unit>,
  )
  private class InFlightRuntimeProbe(
    val service: XposedService,
    val bindingRevision: Long,
    val deferred: Deferred<Unit>,
  )
  private var frameworkRead: InFlightFrameworkRead? = null
  private var runtimeProbe: InFlightRuntimeProbe? = null
  private var homeScreenProbe: InFlightRuntimeProbe? = null
  private var browserSourceRead: Job? = null
  private var browserSourceTargetKey: String? = null
  private var browserBindingRevision = 0L
  private var browserSourceRequest = 0L

  init {
    viewModelScope.launch(Dispatchers.IO) { preferences.preloadSystemIconFallbacks() }
    viewModelScope.launch { initialActivation.preload() }
    refreshDeviceEnvironment()
    viewModelScope.launch {
      browserSource.filterNotNull().collectLatest {
        val active = runtime.value.report?.iconTheme?.localId ?: return@collectLatest
        val managed = active in (packImportCoordinator.readImportState() ?: return@collectLatest).allSources
        if (managed && !iconPacks.value.scanned && !iconPacks.value.loading) {
          packImportCoordinator.readIconPacks()
        }
      }
    }
    viewModelScope.launch {
      combine(
        browserSource.map {
          it?.revision to (it?.monetProvenancePresent == true || it?.uncoveredMonetNames?.isNotEmpty() == true)
        }.distinctUntilChanged(),
        iconPacks.map { it.packs }.distinctUntilChanged(),
        CustomIconStore.revision,
      ) { (revision, hasManifest), _, _ -> revision to hasManifest }.collectLatest { (revision, hasManifest) ->
        if (revision == null || hasManifest) return@collectLatest
        val current = browserSource.value?.takeIf { it.revision == revision } ?: return@collectLatest
        if (current.monetProvenancePresent || current.generation?.monetUnadaptedIcons != true) return@collectLatest
        val sourcePack = currentFallbackSource() ?: return@collectLatest
        val inferred = withContext(Dispatchers.Default) {
          val customPackages = if (current.generation.customIconIdentity == null) emptySet()
          else runCatching {
            CustomIconStore.selections(application).mapTo(hashSetOf()) { it.packageName }
          }.getOrDefault(emptySet())
          inferUncoveredMonetNames(current, sourcePack, customPackages)
        }
        if (inferred.isNotEmpty()) {
          browserSource.update { existing ->
            if (existing?.revision == revision && !existing.monetProvenancePresent &&
              existing.uncoveredMonetNames.isEmpty()
            ) {
              existing.copy(uncoveredMonetNames = inferred)
            } else existing
          }
        }
      }
    }
    viewModelScope.launch {
      preferences.state.map { Triple(it.iconMaskMode, it.recommendedIconMappings, it.systemAppNameMatching) }
        .distinctUntilChanged()
        .drop(1)
        .collect {
          clearPreviewCache()
          perfectPacks.invalidateMaskPreview()
          if (iconPacks.value.scanned) packImportCoordinator.readIconPacks()
        }
    }
    viewModelScope.launch {
      var lastService: XposedService? = null
      frameworkBindings(FrameworkConnection.service).collectLatest { binding ->
        val service = binding.service
        if (service !== lastService) {
          lastService = service
          browserBindingRevision++
          clearBrowserSource()
          frameworkRead?.deferred?.cancel()
          frameworkRead = null
          runtimeProbe?.deferred?.cancel()
          runtimeProbe = null
          homeScreenProbe?.deferred?.cancel()
          homeScreenProbe = null
        }
        scopeClient = service?.let { LibxposedStaticScopeClient(application, it) }
        scopeRequests.connect(scopeClient, checking = binding.waiting || service != null)
        framework.value = FrameworkUiState(connected = service != null, checking = binding.waiting || service != null)
        runtime.value = RuntimeStatusUiState(checking = binding.waiting || service != null)
        homeScreenRuntime.value = RuntimeStatusUiState(checking = binding.waiting || service != null)
        desktopCoordinator.reset()
        if (service == null && !binding.waiting) initialActivation.observe(null)
        if (service == null) monetController.cancelPendingApply()
        if (service != null) coroutineScope {
          val frameworkJob = launch { readFramework() }
          if (visiblePage != 4) {
            launch { readRuntimeStatus(includeIconTheme = visiblePage != 5) }
          }
          frameworkJob.join()
          // Run stale Java hot-reload check detached after initial status settles.
          launch {
            delay(1_500)
            try {
              withContext(Dispatchers.IO) { service.reloadStaleJavaTargets() }
              if (FrameworkConnection.service.value === service) readFramework()
            } catch (cancel: CancellationException) {
              throw cancel
            } catch (failure: Exception) {
              android.util.Log.w("KeiHomeReload", "Runtime upgrade unavailable", failure)
            }
          }
        }
      }
    }
  }

  /** Ensures installed-app capabilities are populated for subpages outside tabs 0..1. */
  fun ensureAppsLoaded(localeTags: String) = appsCoordinator.ensureAppsLoaded(localeTags)

  /** Called only while the activity is STARTED; switching pages cancels its old polling jobs. */
  suspend fun observePage(page: Int, localeTags: String): Unit = coroutineScope {
    val observation = ++pageObservation
    pageObservations[observation] = page
    try {
      launch { packImportCoordinator.observeNativeImportReceipts() }
      appsCoordinator.setLocaleAndScanIfVisible(localeTags, scanNow = page in 0..1)
      if (page in 2..3 && packImportCoordinator.iconPacksDirty) launch { packImportCoordinator.readIconPacks() }
      if (page == 4) launch {
        FrameworkConnection.service.collectLatest { svc ->
          if (svc == null) return@collectLatest
          readFramework()
          desktopCoordinator.readSplashAppearance()
          while (true) { desktopCoordinator.readThemeEffects(); delay(30_000L) }
        }
      }
      if (page == 5) launch { observeDesktopStatus(DesktopSection.OVERVIEW) }
      if (page in 0..3) launch {
        while (true) { readFramework(); delay(5_000) }
      }
      if (page in 0..3) launch {
        while (true) {
          readRuntimeStatus(true)
          delay(if (runtime.value.timedOut || runtime.value.readFailed) 3_000 else 10_000)
        }
      }
      if (page in 0..2) launch {
        while (true) { readPalette(); delay(5_000) }
      }
      awaitCancellation()
    } finally {
      pageObservations.remove(observation)
    }
  }

  /** Keep the fallback controls current only while they are visible. */
  suspend fun observeFallbackResources(pageObserved: Boolean = false): Unit = coroutineScope {
    if (!pageObserved) launch { packImportCoordinator.observeNativeImportReceipts() }
    if (!pageObserved) launch { if (packImportCoordinator.iconPacksDirty) packImportCoordinator.readIconPacks() }
    while (true) {
      appsCoordinator.scanIfDirty()
      if (!pageObserved) readRuntimeStatus(true)
      delay(10_000)
    }
  }

  suspend fun observeScopeStatus() {
    while (true) {
      readFramework()
      delay(5_000)
    }
  }

  /** Receipts omit the icon inventory; only the visible category's settings are polled. */
  suspend fun observeDesktopStatus(
    section: DesktopSection? = null,
    darkPage: DarkModePage? = null,
    appearancePage: AppearancePage? = null,
  ): Unit = coroutineScope {
    launch {
      FrameworkConnection.service.collectLatest { svc ->
        if (svc == null) return@collectLatest
        while (true) {
          readFramework()
          if (section != DesktopSection.OVERVIEW) desktopCoordinator.readDesktopSettings(section, darkPage, appearancePage)
          delay(30_000L)
        }
      }
    }
    if (section.needsLauncherReport(darkPage)) {
      FrameworkConnection.service.collectLatest { svc ->
        if (svc == null) return@collectLatest
        var fastPolls = 0
        while (true) {
          refreshHomeScreenStatus()
          val current = homeScreenRuntime.value
          val openMiuiHomeActive = framework.value.snapshot?.openMiuiHomeActive == true
          val needsFastRetry = !openMiuiHomeActive && (current.timedOut || current.readFailed ||
            current.report?.nativeState != os.kei.hyper.home.status.NativeRuntimeState.READY ||
            desktopConfirmationPending())
          val delayMs = desktopPollDelayMs(needsFastRetry, fastPolls)
          fastPolls = if (needsFastRetry) fastPolls + 1 else 0
          val woken = withTimeoutOrNull(delayMs) { desktopStatusPollWake.first(); true } == true
          if (woken) fastPolls = 0
        }
      }
    } else awaitCancellation()
  }

  suspend fun observeCurrentIconAppearance(): Unit = coroutineScope {
    launch { while (true) { readRuntimeStatus(true); delay(10_000) } }
    launch { while (true) { readPalette(); delay(5_000) } }
  }

  fun refresh(
    page: Int,
    desktopSection: DesktopSection = DesktopSection.OVERVIEW,
    darkPage: DarkModePage? = null,
    appearancePage: AppearancePage? = null,
  ) {
    if (page in refreshing.value) return
    refreshing.update { it + page }
    viewModelScope.launch {
      try {
        if (page == 4) {
          readFramework()
          desktopCoordinator.readSplashAppearance()
          desktopCoordinator.readThemeEffects()
          val failed = framework.value.readFailed || themeEffects.value.readFailed ||
            themeEffects.value.saveFailed || splashAppearance.value.readFailed ||
            splashDarkStyle.value.readFailed
          refreshResults.update { it + (page to PageRefreshResult(System.currentTimeMillis(), failed)) }
          return@launch
        }
        if (page == 5) {
          readFramework()
          desktopCoordinator.readDesktopSettings(desktopSection, darkPage, appearancePage)
          if (desktopSection.needsLauncherReport(darkPage)) {
            refreshHomeScreenStatus()
          }
          val failed = framework.value.readFailed ||
            desktopCoordinator.hasSectionRefreshFailure(desktopSection, darkPage, homeScreenRuntime.value, appearancePage)
          refreshResults.update { it + (page to PageRefreshResult(System.currentTimeMillis(), failed)) }
          return@launch
        }
        val wallpaperRefreshed = coroutineScope {
          val frameworkJob = launch { readFramework() }
          val statusJob = if (page in 0..3) launch { readRuntimeStatus(true, force = true) } else null
          val wallpaperDeferred = if (page == 2) async { monetController.refreshWallpaper() } else null
          val paletteJob = launch {
            wallpaperDeferred?.await()
            readPalette()
          }
          val appsJob = if (page == 0 || page == 1) launch { appsCoordinator.forceFullRefresh() } else null
          val packsJob = if (page == 3) launch {
            frameworkJob.join()
            desktopCoordinator.readThemeEffects()
            packPreviews.clear()
            currentPreviews.clear()
            packRepository.invalidateInstalled()
            appsCoordinator.bumpPackageInventoryRevision()
            packImportCoordinator.readIconPacks()
          } else null
          frameworkJob.join()
          statusJob?.join()
          paletteJob.join()
          appsJob?.join()
          packsJob?.join()
          wallpaperDeferred?.await() ?: true
        }
        val failed = !wallpaperRefreshed || monet.value.readFailed ||
          ((page == 0 || page == 1 || page == 3) && (runtime.value.readFailed || runtime.value.timedOut)) ||
          ((page == 0 || page == 2 || page == 3) && framework.value.readFailed) ||
          (page == 3 && (iconPacks.value.error != null || iconPacks.value.failedSources > 0)) ||
          (page == 3 && (themeEffects.value.readFailed || themeEffects.value.saveFailed)) ||
          ((page == 0 || page == 1) && apps.value.error != null)
        refreshResults.update { it + (page to PageRefreshResult(System.currentTimeMillis(), failed)) }
      } finally { refreshing.update { it - page } }
    }
  }

  /** Lightweight post-apply refresh: updates active runtime theme & current previews without wiping the pack catalog. */
  fun refreshAppliedIconTheme() {
    viewModelScope.launch {
      currentPreviews.clear()
      coroutineScope {
        launch { readRuntimeStatus(includeIconTheme = true, force = true) }
        launch { desktopCoordinator.readThemeEffects() }
      }
    }
  }

  suspend fun awaitFreshAppliedIconTheme(timeoutMillis: Long = 2_000L): String? {
    withTimeoutOrNull(timeoutMillis) {
      readRuntimeStatus(includeIconTheme = true, force = true)
    }
    return runtime.value.report?.iconTheme?.localId
  }

  fun clearPreviewCache() {
    previewCacheRevision++
    previews.clear()
    packPreviews.clear()
    currentPreviews.clear()
    os.kei.hyper.home.ui.apple.ApplePreviewImages.clear()
    perfectPacks.clearCustomStaticPreviews()
    appsCoordinator.bumpPreviewGeneration()
  }

  internal suspend fun appleDownloadCacheBytes(): Long = appleRepository.cacheBytes()
  internal suspend fun perfectStorageUsage() = perfectPacks.storageUsage()

  internal fun previewCacheBytes(): Long =
    previews.sizeBytes().toLong() + packPreviews.sizeBytes() + currentPreviews.sizeBytes() +
      os.kei.hyper.home.ui.apple.ApplePreviewImages.sizeBytes() +
      perfectPacks.customStaticPreviews.sizeBytes()

  fun importIconPack(uri: Uri) = packImportCoordinator.importIconPack(uri)

  fun removeImportedIconPack(pack: IconPackDescriptor) = packImportCoordinator.removeImportedIconPack(pack)

  fun importNativeIconPack(
    original: IconPackDescriptor,
    includePalette: Boolean = true,
    appearanceOverride: IconPackAppearance? = null,
  ) = packImportCoordinator.importNativeIconPack(original, includePalette, appearanceOverride)

  fun cancelIconPackPreparation() = packImportCoordinator.cancelIconPackPreparation()

  fun dismissIconPackImportFailure() = packImportCoordinator.dismissIconPackImportFailure()

  fun reportAutoApplySucceeded() = packImportCoordinator.reportAutoApplySucceeded()

  fun reportAutoApplyIssue(
    report: os.kei.hyper.home.status.NativeIconImportReport,
    reason: NativeAutoApplyFailureReason,
    detail: String? = null,
  ) = packImportCoordinator.reportAutoApplyIssue(report, reason, detail)

  fun setSystemIconFallback(value: SystemIconFallback) {
    preferences.setSystemIconFallback(value)
  }

  fun setPerfectIconCompletion(style: String?) {
    preferences.setPerfectIconCompletion(style)
  }

  fun setPreservedIconPackages(packages: Set<String>) {
    preferences.setPreservedIconPackages(packages)
    packPreviews.clear()
  }

  fun currentFallbackSource(
    theme: SystemIconThemeReport? = runtime.value.report?.iconTheme,
    catalog: IconPacksUiState = iconPacks.value,
    ownedColorOs: Map<String, Boolean> = preferences.state.value.colorOsComponents,
  ): IconPackDescriptor? = packImportCoordinator.currentFallbackSource(theme, catalog, ownedColorOs)

  fun updateCurrentSystemFallback() = packImportCoordinator.updateCurrentSystemFallback()

  private var editRefreshJob: Job? = null
  data class EditReceipt(val serial: Long, val selectionToken: String, val revision: String, val result: Int) {
    fun resultFor(userSerial: Long, token: String?, currentRevision: String?): Int? =
      result.takeIf { serial == userSerial && selectionToken == token && revision == currentRevision }
  }
  private val _editReceipt = MutableStateFlow<EditReceipt?>(null)
  val editReceipt = _editReceipt.asStateFlow()

  fun publishEditedIcon(edit: AppliedEditRefresh) {
    packImportCoordinator.updateCurrentSystemFallback(edit)
  }

  private fun observeEditedIcon(edit: AppliedEditRefresh?, token: String) {
    editRefreshJob?.cancel()
    _editReceipt.value = null
    if (edit == null) return
    editRefreshJob = viewModelScope.launch {
      val result = try {
        edit.dispatchOnce(getApplication(), token, runtime, browserSource)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        null
      } ?: return@launch
      _editReceipt.value = EditReceipt(edit.serial, edit.selection.token, result.first, result.second)
    }
  }

  fun recheckNativeIconImport() = packImportCoordinator.recheckNativeIconImport()

  fun backgroundNativeImport() = packImportCoordinator.backgroundNativeImport()

  fun abandonPendingNativeImport() = packImportCoordinator.abandonPendingNativeImport()

  private var launcherSwitchCheck: Job? = null

  fun onForegroundResumed() {
    packImportCoordinator.onForegroundResumed()
    launcherSwitchCheck?.cancel()
    launcherSwitchCheck = viewModelScope.launch {
      if (FrameworkConnection.service.value != null) {
        readFramework(force = true)
      } else {
        val current = withContext(Dispatchers.IO) {
          os.kei.hyper.home.data.SupportedLaunchers.resolveActiveSystemLauncher(getApplication())
        }
        if (deviceEnvironment.value != null && deviceEnvironment.value?.launcherPackage != current) {
          refreshDeviceEnvironment()
        }
      }
    }
  }

  internal data class LauncherSwitchOpState(
    val switching: Boolean = false,
    val targetSlot: os.kei.hyper.home.data.LauncherSwitchSlot? = null,
    val sameEngineUpgrade: Boolean = false,
    val lastOutcome: Pair<os.kei.hyper.home.data.LauncherSwitchSlot, os.kei.hyper.home.status.LauncherSwitchOutcome>? = null,
    val lastWasSameEngineUpgrade: Boolean = false,
  )

  val launcherSwitchOp = MutableStateFlow(LauncherSwitchOpState())
  val launcherSwitchProgress = os.kei.hyper.home.status.LauncherSwitchInbox.progress
  private var launcherSwitchJob: Job? = null

  fun executeLauncherSwitch(targetSlot: os.kei.hyper.home.data.LauncherSwitchSlot) {
    if (launcherSwitchOp.value.switching || launcherSwitchJob?.isActive == true) return
    val isSameEngineUpgrade = targetSlot == os.kei.hyper.home.data.LauncherSwitchSlot.OPEN_MIUI_HOME &&
      framework.value.snapshot?.openMiuiHomeActive == true
    launcherSwitchOp.value = LauncherSwitchOpState(
      switching = true,
      targetSlot = targetSlot,
      sameEngineUpgrade = isSameEngineUpgrade,
      lastOutcome = null,
      lastWasSameEngineUpgrade = false,
    )
    launcherSwitchJob = viewModelScope.launch {
      try {
        val outcome = when (targetSlot) {
          os.kei.hyper.home.data.LauncherSwitchSlot.OPEN_MIUI_HOME ->
            os.kei.hyper.home.status.LauncherSwitchClient.switchToOpenMiuiHome(getApplication())
          os.kei.hyper.home.data.LauncherSwitchSlot.STOCK ->
            os.kei.hyper.home.status.LauncherSwitchClient.switchToStock(getApplication())
        }
        launcherSwitchOp.value = LauncherSwitchOpState(
          switching = false,
          targetSlot = null,
          sameEngineUpgrade = false,
          lastOutcome = targetSlot to outcome,
          lastWasSameEngineUpgrade = isSameEngineUpgrade,
        )
        if (outcome.ok || outcome.failure == os.kei.hyper.home.status.LauncherSwitchFailure.TIMEOUT) {
          onLauncherEngineChanged(
            expectStockNative = outcome.ok && targetSlot == os.kei.hyper.home.data.LauncherSwitchSlot.STOCK,
          )
        }
      } catch (cancelled: CancellationException) {
        launcherSwitchOp.value = LauncherSwitchOpState()
        throw cancelled
      }
    }
  }

  fun clearLauncherSwitchOutcome() {
    launcherSwitchOp.update { it.copy(lastOutcome = null, lastWasSameEngineUpgrade = false) }
  }

  fun onLauncherEngineChanged(expectStockNative: Boolean = false) {
    launcherSwitchCheck?.cancel()
    launcherSwitchCheck = viewModelScope.launch {
      refreshDeviceEnvironment()
      if (FrameworkConnection.service.value != null) {
        readFramework(force = true)
        readRuntimeStatus(includeIconTheme = true, force = true)
        readRuntimeStatus(includeIconTheme = false, force = true)
        if (expectStockNative) {
          // Give the restored stock launcher a brief settle window to reconnect its native channel.
          repeat(4) {
            if (framework.value.snapshot?.openMiuiHomeActive == true ||
              homeScreenRuntime.value.report?.nativeState == os.kei.hyper.home.status.NativeRuntimeState.READY
            ) {
              return@launch
            }
            delay(1_200L)
            readFramework(force = true)
            readRuntimeStatus(includeIconTheme = false, force = true)
          }
        }
      }
    }
  }

  fun onForegroundPaused() = packImportCoordinator.onForegroundPaused()

  fun applyColorOs(inspiration: Boolean = false) = packImportCoordinator.applyColorOs(inspiration)

  fun applyMonet(choice: MonetCustomization) = monetController.apply(choice)

  fun selectMonetDesign(inspiration: Boolean) = monetController.selectDesign(inspiration)

  fun setMonetEnabled(enabled: Boolean) = monetController.setEnabled(enabled)

  private suspend fun readPalette() = monetController.readPalette()

  private fun colorOsPaletteUnavailable(): Boolean {
    val active = runtime.value.report?.iconTheme?.localId ?: return false
    val current = browserSource.value.takeIf { it?.revision == runtime.value.report?.iconTheme?.previewKey }
    return colorOsPaletteLocked(preferences.state.value.colorOsComponents[active] == false, current?.paletteNames)
  }

  private suspend fun launcherIconTargets(): List<IconPackComponent> = traceIconInformation("targets") {
    withContext(Dispatchers.IO) {
      val caller = currentCoroutineContext()
      iconPackTargets(getApplication()) { caller.ensureActive() }
    }
  }

  fun reloadPendingTarget(processName: String, pid: Int) {
    val service = FrameworkConnection.service.value ?: return
    val key = "$processName#$pid"
    var claimed = false
    reloadingTargets.update { current ->
      if (key in current) current
      else {
        claimed = true
        current + key
      }
    }
    if (!claimed) return
    viewModelScope.launch {
      try {
        withContext(Dispatchers.IO) {
          runCatching { service.reloadSingleJavaTarget(processName, pid) }
            .onFailure { if (it is CancellationException) throw it }
        }
        if (FrameworkConnection.service.value === service) readFramework()
      } finally {
        reloadingTargets.update { it - key }
      }
    }
  }

  private suspend fun readFramework(force: Boolean = false) {
    val service = FrameworkConnection.service.value ?: return
    val client = scopeClient?.takeIf { it.identity === service } ?: return
    // Single-flight coalescing: concurrent cold-start/poll callers join the active Binder read
    // instead of racing on StaticScopeRequests.appliedRead and dropping valid snapshots.
    // Forced foreground-resume reads start a fresh snapshot after any superseded read settles.
    frameworkRead?.takeIf { it.service === service && it.deferred.isActive }?.let { active ->
      if (!force) {
        awaitSupersededAware(active.deferred)
        return
      }
      awaitSupersededAware(active.deferred)
      if (FrameworkConnection.service.value !== service || scopeClient !== client) return
    }
    val scopeRead = scopeRequests.beginRead(service) ?: return
    val deferred = viewModelScope.async {
      try {
        val (result, scopePlan) = withContext(Dispatchers.IO) {
          val app = getApplication<Application>()
          val isOpenInstalled = os.kei.hyper.home.data.OpenMiuiHomeSupport.isInstalledOpenMiuiHome(app.packageManager)
          val rawSnapshot = service.readFrameworkSnapshot { granted ->
            os.kei.hyper.home.data.SupportedLaunchers.resolveActiveSystemLauncher(app, granted)
          }
          val snapshot = rawSnapshot.copy(
            openMiuiHomeActive = rawSnapshot.activeLauncherPackage == os.kei.hyper.home.data.MIUI_HOME_PACKAGE &&
              isOpenInstalled,
          )
          snapshot to client.plan(snapshot.grantedScope, snapshot.frameworkProperties, snapshot.activeLauncherPackage)
        }
        if (FrameworkConnection.service.value === service && scopeClient === client) {
          val accepted = scopeRequests.observePlan(service, scopeRead, scopePlan)
          if (accepted) {
            val previousLauncher = framework.value.snapshot?.activeLauncherPackage
            val previousOpenHome = framework.value.snapshot?.openMiuiHomeActive == true
            framework.value = FrameworkUiState(true, result)
            initialActivation.observe(result)
            FrameworkBinderRefresher.onFrameworkSnapshot(getApplication(), service, result)
            if (previousLauncher != result.activeLauncherPackage ||
              previousOpenHome != result.openMiuiHomeActive ||
              (result.activeLauncherPackage != null &&
                deviceEnvironment.value?.launcherPackage != result.activeLauncherPackage)
            ) {
              refreshDeviceEnvironment()
            }
          }
        }
      } catch (cancellation: CancellationException) {
        throw cancellation
      } catch (_: Exception) {
        if (FrameworkConnection.service.value === service && scopeClient === client) {
          if (scopeRequests.readFailed(service, scopeRead)) {
            framework.update { it.copy(readFailed = true, checking = false) }
            initialActivation.observe(null)
          }
        }
      } finally {
        if (frameworkRead?.deferred === currentCoroutineContext()[Job]) frameworkRead = null
      }
    }
    frameworkRead = InFlightFrameworkRead(service, deferred)
    awaitSupersededAware(deferred)
  }

  private suspend fun awaitSupersededAware(deferred: Deferred<Unit>) {
    try {
      deferred.await()
    } catch (cancelled: CancellationException) {
      // Only propagate when the caller itself was cancelled; a binding switch cancels the
      // superseded shared probe without terminating active page polling loops.
      currentCoroutineContext().ensureActive()
    }
  }

  private fun cancelBrowserSourceRead() {
    browserSourceRequest++
    browserSourceRead?.cancel()
    browserSourceRead = null
    browserSourceTargetKey = null
    browserSourceLoading.value = false
  }

  private fun clearBrowserSource() {
    cancelBrowserSourceRead()
    browserSource.value = null
  }

  private fun syncBrowserSource(
    service: XposedService,
    bindingRevision: Long,
    theme: SystemIconThemeReport?,
  ) {
    val key = theme?.previewKey
    if (key == null) {
      clearBrowserSource()
      return
    }
    if (browserSource.value?.revision == key) {
      browserSourceLoading.value = false
      return
    }
    if (browserSourceTargetKey == key && browserSourceRead?.isActive == true) return
    cancelBrowserSourceRead()
    val request = browserSourceRequest
    browserSourceTargetKey = key
    browserSourceLoading.value = true
    browserSourceRead = viewModelScope.launch {
      try {
        val loaded = readBrowserSource(getApplication(), theme)
        if (FrameworkConnection.service.value === service && browserBindingRevision == bindingRevision &&
          browserSourceRequest == request && runtime.value.report?.iconTheme?.previewKey == key
        ) {
          browserSource.value = loaded
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        android.util.Log.w("KeiHomeBrowser", "Active icon resources unavailable", failure)
      } finally {
        if (browserSourceRequest == request) {
          browserSourceRead = null
          browserSourceTargetKey = null
          browserSourceLoading.value = false
        }
      }
    }
  }

  private suspend fun readRuntimeStatus(includeIconTheme: Boolean = true, force: Boolean = false) {
    val requestedAt = SystemClock.elapsedRealtime()
    val service = FrameworkConnection.service.value ?: return
    val bindingRevision = browserBindingRevision
    val status: MutableStateFlow<RuntimeStatusUiState> = if (includeIconTheme) runtime else homeScreenRuntime
    val previous = status.value.report
    if (!force && !status.value.readFailed && !status.value.timedOut && previous != null &&
      requestedAt - previous.checkedAtElapsed in 0..3_000 && (!includeIconTheme || previous.iconTheme != null)
    ) {
      // Retry browserSource asynchronously if a prior snapshot parse failed or was cancelled.
      if (includeIconTheme) syncBrowserSource(service, bindingRevision, previous.iconTheme)
      return
    }
    // Single-flight coalescing: join an active probe for the same binding instead of returning early
    // with a stranded checking=true state or queueing duplicate IPCs behind a mutex.
    val existing = if (includeIconTheme) runtimeProbe else homeScreenProbe
    if (existing != null && existing.service === service && existing.bindingRevision == bindingRevision &&
      existing.deferred.isActive
    ) {
      awaitSupersededAware(existing.deferred)
      return
    }
    status.update {
      RuntimeStatusUiState(report = it.report?.takeIf { report ->
        report.isFresh(SystemClock.elapsedRealtime())
      }, checking = true)
    }
    val probeDeferred = viewModelScope.async {
      try {
        val report = RuntimeStatusProtocol.query(
          service,
          includeIconTheme,
          timeoutMs = if (includeIconTheme) 9_500L else 6_000L,
        )
        if (FrameworkConnection.service.value === service && browserBindingRevision == bindingRevision) {
          status.value = RuntimeStatusUiState(report = report, timedOut = report == null)
          if (report != null) {
            FrameworkBinderRefresher.onRuntimeStatusSuccess(getApplication())
          } else {
            FrameworkBinderRefresher.onRuntimeStatusTimeout(getApplication(), service, framework.value.snapshot)
          }
          if (includeIconTheme) {
            val theme = report?.iconTheme
            if (theme != null && theme.source != SystemIconThemeReport.Source.UNAVAILABLE &&
              (theme.source == SystemIconThemeReport.Source.DEFAULT || theme.complete)
            ) {
              // previewKey also includes the installed-package selection, so it is not a theme identity.
              val identity = listOf(theme.source.name, theme.localId, theme.nativeHash, theme.revision).joinToString("|")
              appsCoordinator.observeThemeIdentity(identity)
            }
            if (report != null) syncBrowserSource(service, bindingRevision, theme)
          }
        }
      } catch (cancellation: CancellationException) {
        if (FrameworkConnection.service.value === service && browserBindingRevision == bindingRevision) {
          status.update { it.copy(checking = false) }
        }
        throw cancellation
      } catch (_: Exception) {
        if (FrameworkConnection.service.value === service && browserBindingRevision == bindingRevision) {
          status.value = RuntimeStatusUiState(readFailed = true)
          if (includeIconTheme) clearBrowserSource()
        }
      } finally {
        val currentJob = currentCoroutineContext()[Job]
        if (includeIconTheme && runtimeProbe?.deferred === currentJob) runtimeProbe = null
        if (!includeIconTheme && homeScreenProbe?.deferred === currentJob) homeScreenProbe = null
      }
    }
    val holder = InFlightRuntimeProbe(service, bindingRevision, probeDeferred)
    if (includeIconTheme) runtimeProbe = holder else homeScreenProbe = holder
    awaitSupersededAware(probeDeferred)
  }

  override fun onCleared() {
    appsCoordinator.close()
    packPreviews.clear()
    currentPreviews.clear()
    os.kei.hyper.home.ui.apple.ApplePreviewImages.clear()
    perfectPacks.clearCustomStaticPreviews()
  }
}
