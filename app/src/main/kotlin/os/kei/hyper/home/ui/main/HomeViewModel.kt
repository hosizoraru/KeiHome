package os.kei.hyper.home.ui.main

import android.app.Application
import android.net.Uri
import android.os.Process
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.InitialActivationPreferences
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.InstalledIconScanner
import os.kei.hyper.home.data.PackageRefreshTarget
import os.kei.hyper.home.data.PendingPackageRefresh
import os.kei.hyper.home.data.preserveUnchangedReference
import os.kei.hyper.home.data.MonetAction
import os.kei.hyper.home.data.MonetActionStatus
import os.kei.hyper.home.data.MonetCustomization
import os.kei.hyper.home.data.ColorOsStyle
import os.kei.hyper.home.data.MonetPaletteReader
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.data.ThemeEffectsPreferences
import os.kei.hyper.home.data.SplashAppearancePreferences
import os.kei.hyper.home.data.WallpaperDimmingPreferences
import os.kei.hyper.home.data.supportsLowBrightnessContrast
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.readFrameworkSnapshot
import os.kei.hyper.home.status.reloadStaleJavaTargets
import os.kei.hyper.home.status.RuntimeStatusProtocol
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.WallpaperPreviewProtocol
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.IconPackImportResult
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.status.IconPackHandoffs
import os.kei.hyper.home.status.AppLogStore
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.status.NativeImportReceiptRetries
import os.kei.hyper.home.status.pendingReceiptOperation
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.status.NativeThemeApplyWindow
import os.kei.hyper.home.status.LibxposedStaticScopeClient
import os.kei.hyper.home.status.StaticScopeRequests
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
  connected && !readFailed && snapshot?.let {
    it.systemInScope && "com.miui.home" in it.grantedScope
  } == true

internal data class MonetUiState(
  val snapshot: MonetPaletteSnapshot? = null,
  val readFailed: Boolean = false,
  val action: MonetActionStatus = MonetActionStatus.IDLE,
  val submittedChoice: MonetCustomization? = null,
  val loading: Boolean = false,
)

private data class StatusAppSummaryInput(
  val capabilities: List<InstalledIconCapability>?,
  val scanning: Boolean,
  val source: IconBrowserSource?,
  val sourceLoading: Boolean,
  val activePreviewKey: String?,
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
  val statusAppSummary: StateFlow<StatusAppSummary>
    field = MutableStateFlow(StatusAppSummary(scanning = true))
  val iconPackUpdateNeeded: StateFlow<Boolean>
    field = MutableStateFlow(false)
  val activeInstalledPackUpdated: StateFlow<Boolean>
    field = MutableStateFlow(false)
  val currentPackBuildFingerprint: StateFlow<String?>
    field = MutableStateFlow(null)
  private val preparedFingerprintPrefs by lazy {
    application.getSharedPreferences("icon_pack_prepared_fp_v1", android.content.Context.MODE_PRIVATE)
  }
  internal val packageInventoryRevision: StateFlow<Int>
    field = MutableStateFlow(0)
  internal val importedPackRevision: StateFlow<Int>
    field = MutableStateFlow(0)
  val previews = IconPreviewRepository(application)
  private val scanner = InstalledIconScanner(application)
  private var previewCacheRevision = 0L
  val packPreviews = IconPackPreviewRepository(application)
  val customIcons by lazy {
    CustomIconsController(application, viewModelScope, packRepository, packPreviews,
      onCustomSaved = { pkg -> setPreservedIconPackages(preferences.state.value.preservedIconPackages - pkg) },
      onOriginalPreserved = { pkg -> setPreservedIconPackages(preferences.state.value.preservedIconPackages + pkg) })
  }
  val currentPreviews = CurrentIconPreviewRepository(application,
    { pack, entry -> packPreviews.loadApplied(pack, entry) })
  private val packRepository = IconPackRepository(application)
  private val appleRepository = os.kei.hyper.home.iconpack.apple.AppleIconRepository(application)
  val applePacks: ApplePackController = ApplePackController(viewModelScope, appleRepository,
    keepLatestGeneratedPacks = { preferences.state.value.keepLatestGeneratedPacks }) {
    iconPacksDirty = true
    viewModelScope.launch { readIconPacks() }
  }
  internal val perfectPacks = PerfectPackController(application, viewModelScope,
    os.kei.hyper.home.iconpack.perfect.PerfectIconRepository(application), packRepository,
    keepLatestGeneratedPacks = { preferences.state.value.keepLatestGeneratedPacks }) {
    importedPackRevision.value++
    iconPacksDirty = true
    viewModelScope.launch { readIconPacks() }
  }
  internal val iconMasks = IconMaskController(application, viewModelScope) {
    clearPreviewCache()
    perfectPacks.invalidateMaskPreview()
  }
  val iconPacks: StateFlow<IconPacksUiState>
    field = MutableStateFlow(IconPacksUiState())
  val framework: StateFlow<FrameworkUiState>
    field = MutableStateFlow(FrameworkUiState(checking = true))
  val scopeRequests = StaticScopeRequests(viewModelScope, onReconciled = { readFramework() })
  private var scopeClient: LibxposedStaticScopeClient? = null
  val runtime: StateFlow<RuntimeStatusUiState>
    field = MutableStateFlow(RuntimeStatusUiState(checking = true))
  val homeScreenRuntime: StateFlow<RuntimeStatusUiState>
    field = MutableStateFlow(RuntimeStatusUiState(checking = true))
  val desktopAppearance: StateFlow<DesktopAppearanceUiState>
    field = MutableStateFlow(DesktopAppearanceUiState())

  fun readDesktopAppearance(refresh: Boolean = false) {
    if (desktopAppearance.value.checking) return
    desktopAppearance.update { it.copy(checking = true, failed = false) }
    viewModelScope.launch {
      try {
        val report = runtimeMutex.withLock {
          FrameworkConnection.service.value?.let {
            RuntimeStatusProtocol.queryDesktopAppearance(it,
              if (refresh) os.kei.hyper.home.status.DesktopAppearanceAction.REFRESH
              else os.kei.hyper.home.status.DesktopAppearanceAction.INSPECT)
          }
        }
        desktopAppearance.update { DesktopAppearanceUiState(report, failed = report == null) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        desktopAppearance.update { it.copy(failed = true) }
      } finally {
        desktopAppearance.update { it.copy(checking = false) }
      }
    }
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
  val themeEffects: StateFlow<ThemeEffectsUiState>
    field = MutableStateFlow(ThemeEffectsUiState())
  val launcherLabels = LauncherLabelSettings(viewModelScope) { framework.value.launcherLabelsInScope() }
  val navigationBackdrop = NavigationBackdropSettings(application, viewModelScope) {
    framework.value.connected && !framework.value.readFailed && framework.value.snapshot?.systemInScope == true
  }

  val dockGlass = DockGlassSettings(viewModelScope) { framework.value.dockGlassInScope() }
  fun readDockGlassSettings() { viewModelScope.launch { dockGlass.read() } }
  val launcherGlass = LauncherGlassSettings(viewModelScope) { framework.value.launcherGlassInScope() }
  fun readLauncherGlassSettings() { viewModelScope.launch { launcherGlass.read() } }

  fun readLauncherLabelSettings() { viewModelScope.launch { launcherLabels.read() } }
  suspend fun refreshHomeScreenStatus() { readRuntimeStatus(includeIconTheme = false, force = true) }
  val splashIcons = RemoteBooleanSettings(viewModelScope, SplashAppearancePreferences::readIcons,
    SplashAppearancePreferences::saveIcons) { framework.value.splashAppearanceInScope() }
  val wallpaperDimming = RemoteBooleanSettings(viewModelScope, WallpaperDimmingPreferences::read,
    WallpaperDimmingPreferences::save) { framework.value.wallpaperDimmingInScope() }
  val lowBrightnessContrast = RemoteBooleanSettings(viewModelScope, WallpaperDimmingPreferences::readContrast,
    WallpaperDimmingPreferences::saveContrast) { supportsLowBrightnessContrast() && framework.value.wallpaperDimmingInScope() }
  val wallpaperDimmingStrength = WallpaperDimmingStrengthSettings(viewModelScope) {
    framework.value.wallpaperDimmingInScope()
  }
  val wallpaperPreviews = WallpaperPreviewCache { screen, cached, force ->
    WallpaperPreviewProtocol.read(application, screen, cached, force)
  }
  val splashAppearance: StateFlow<ThemeEffectsUiState>
    field = MutableStateFlow(ThemeEffectsUiState())
  val apps: StateFlow<AppsUiState>
    field = MutableStateFlow(AppsUiState())
  val refreshing: StateFlow<Set<Int>>
    field = MutableStateFlow(emptySet())
  val refreshResults: StateFlow<Map<Int, PageRefreshResult>>
    field = MutableStateFlow(emptyMap())

  private val runtimeMutex = Mutex()
  private val iconPacksMutex = Mutex()
  private val themeEffectsMutex = Mutex()
  private val splashAppearanceMutex = Mutex()
  private var iconPacksDirty = true
  private val nativeIconAdaptations = os.kei.hyper.home.iconpack.NativeIconAdaptations(application)
  private class InFlightFrameworkRead(
    val service: io.github.libxposed.service.XposedService,
    val deferred: Deferred<Unit>,
  )
  private class InFlightRuntimeProbe(
    val service: io.github.libxposed.service.XposedService,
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
  private val launcherApps = application.getSystemService(LauncherApps::class.java)
  private var visiblePage: Int? = null
  private var pageObservation = 0L
  private var locale = ""
  private var scannedLocale: String? = null
  private var appsDirty = true
  private val pendingAppRefresh = PendingPackageRefresh().apply { add() }
  private var pendingAppFullPreviewRevision: Long? = null
  private var observedAppTheme: String? = null
  private var scanJob: Job? = null
  private var packageChangeJob: Job? = null
  private val pendingPackageRefresh = PendingPackageRefresh()
  private val packageObserver = os.kei.hyper.home.data.PackageChangeObserver(
    application, Handler(Looper.getMainLooper()),
    onPackageChanged = { name, user -> packageChanged(name, user) },
  ) {}
  private val overlayObserver = os.kei.hyper.home.data.IconOverlayObserver(
    application, Handler(Looper.getMainLooper()),
  ) { target -> packagesChanged(if (target == "android") null else PackageRefreshTarget(target)) }
  private val packageCallback = object : LauncherApps.Callback() {
    override fun onPackageAdded(packageName: String, user: UserHandle) = packageChanged(packageName, user)
    override fun onPackageRemoved(packageName: String, user: UserHandle) = packageChanged(packageName, user)
    // Real resource/component changes are observed through PackageManager broadcasts.
    override fun onPackageChanged(packageName: String, user: UserHandle) = Unit
    override fun onPackagesAvailable(names: Array<out String>, user: UserHandle, replacing: Boolean) {
      // Availability can change a whole profile without changing the profile serial set.
      if (!replacing) packagesChanged(null)
    }
    override fun onPackagesUnavailable(names: Array<out String>, user: UserHandle, replacing: Boolean) {
      if (!replacing) packagesChanged(null)
    }
  }

  private var nativeImportGeneration = 0L
  private var iconPackPreparationJob: Job? = null
  private data class NativeReceiptVisibility(val observers: Int = 0, val generation: Long = 0)
  private val nativeReceiptVisibility = MutableStateFlow(NativeReceiptVisibility())
  private val nativeReceiptRetries = NativeImportReceiptRetries(SystemClock::elapsedRealtime)

  private suspend fun readImportState(): os.kei.hyper.home.status.IconImportLocalState? = try {
    withContext(Dispatchers.IO) { IconPackImportProtocol.state(getApplication()) }
  } catch (cancelled: CancellationException) { throw cancelled
  } catch (failure: Exception) {
    android.util.Log.e("KeiHomePackImport", "Local import receipt unavailable", failure)
    iconPacks.update { it.copy(error = failure.message.orEmpty()) }
    null
  }

  init {
    viewModelScope.launch { initialActivation.preload() }
    viewModelScope.launch {
      deviceEnvironment.value = withContext(Dispatchers.IO) { loadAboutDeviceDetails(application) }
    }
    viewModelScope.launch {
      combine(
        apps.map { it.capabilities to it.loading }.distinctUntilChanged(),
        browserSource,
        browserSourceLoading,
        runtime.map { it.report?.iconTheme?.previewKey }.distinctUntilChanged(),
      ) { (capabilities, scanning), source, sourceLoading, activePreviewKey ->
        StatusAppSummaryInput(capabilities, scanning, source, sourceLoading, activePreviewKey)
      }.collectLatest { input ->
        val capabilities = input.capabilities
        val scanning = input.scanning
        val source = input.source
        val sourceLoading = input.sourceLoading
        val activePreviewKey = input.activePreviewKey
        val matchedSource = source?.takeIf { activePreviewKey != null && it.revision == activePreviewKey }
        val coverageLoading = activePreviewKey != null && (matchedSource == null && sourceLoading)
        if (capabilities == null) {
          statusAppSummary.value = StatusAppSummary(
            scanning = scanning,
            coverageLoading = coverageLoading,
          )
        } else {
          val summary = withContext(Dispatchers.Default) {
            val caller = currentCoroutineContext()
            val rows = browserRows(capabilities, matchedSource, IconBrowserOptions(), "")
            caller.ensureActive()
            var night = 0
            var monetCount = 0
            var covered = 0
            for (row in rows) {
              if (row.app.nightMode == IconCapabilityStatus.DETECTED) night++
              if (row.app.monochrome == IconCapabilityStatus.DETECTED) monetCount++
              if (matchedSource != null && row.covered) covered++
            }
            StatusAppSummary(
              installedApps = rows.size,
              nightApps = night,
              monetApps = monetCount,
              coveredApps = if (matchedSource != null) covered else null,
              scanning = scanning,
              coverageLoading = coverageLoading,
            )
          }
          statusAppSummary.value = summary
        }
      }
    }
    viewModelScope.launch {
      browserSource.filterNotNull().collectLatest {
        val active = runtime.value.report?.iconTheme?.localId ?: return@collectLatest
        val managed = active in (readImportState() ?: return@collectLatest).allSources
        if (managed && !iconPacks.value.scanned && !iconPacks.value.loading) readIconPacks()
      }
    }
    viewModelScope.launch {
      combine(
        browserSource.map {
          it?.revision to (it?.monetProvenancePresent == true || it?.uncoveredMonetNames?.isNotEmpty() == true)
        }.distinctUntilChanged(),
        iconPacks.map { it.packs }.distinctUntilChanged(),
        os.kei.hyper.home.iconpack.CustomIconStore.revision,
      ) { (revision, hasManifest), _, _ -> revision to hasManifest }.collectLatest { (revision, hasManifest) ->
        if (revision == null || hasManifest) return@collectLatest
        val current = browserSource.value?.takeIf { it.revision == revision } ?: return@collectLatest
        if (current.monetProvenancePresent || current.generation?.monetUnadaptedIcons != true) return@collectLatest
        val sourcePack = currentFallbackSource() ?: return@collectLatest
        val inferred = withContext(Dispatchers.Default) {
          val customPackages = if (current.generation.customIconIdentity == null) emptySet()
          else runCatching {
            os.kei.hyper.home.iconpack.CustomIconStore.selections(application).mapTo(hashSetOf()) { it.packageName }
          }.getOrDefault(emptySet())
          inferUncoveredMonetNames(current, sourcePack, customPackages)
        }
        if (inferred.isNotEmpty()) {
          browserSource.update { existing ->
            if (existing?.revision == revision && !existing.monetProvenancePresent &&
              existing.uncoveredMonetNames.isEmpty()) {
              existing.copy(uncoveredMonetNames = inferred)
            } else existing
          }
        }
      }
    }
    viewModelScope.launch {
      preferences.state.map { Triple(it.completeSystemIconConfig, it.recommendedIconMappings, it.systemAppNameMatching) }
        .distinctUntilChanged()
        .drop(1)
        .collect {
          clearPreviewCache()
          perfectPacks.invalidateMaskPreview()
          if (iconPacks.value.scanned) readIconPacks()
        }
    }
    viewModelScope.launch {
      combine(browserSource,
        iconPacks.map { Triple(it.packs, it.nativeSources, it.nativeImporting to it.loading) }.distinctUntilChanged(),
        preferences.state.map { it.systemIconFallback }.distinctUntilChanged(),
        preferences.state.map { Triple(it.systemAppNameMatching, it.colorOsForOtherPacks,
          it.installedIconsOnly to it.completeSystemIconConfig) }.distinctUntilChanged(),
        packageInventoryRevision) { _, _, _, _, _ -> Unit }
        .combine(perfectPacks.state.map { it.catalog }.distinctUntilChanged()) { _, _ -> Unit }
        .combine(preferences.state.map { it.preservedIconPackages to it.recommendedIconMappings }.distinctUntilChanged()) { _, _ -> Unit }
        .combine(iconMasks.state.map { it.custom?.digest }.distinctUntilChanged()) { _, _ -> Unit }
        .combine(preferences.state.map { it.monetUnadaptedIcons to
          it.monetFullBleedIconPadding }.distinctUntilChanged()) { _, _ -> Unit }
        .combine(preferences.state.map { it.extraIconPackages }.distinctUntilChanged()) { _, _ -> Unit }
        .combine(preferences.state.map { it.iconPackAppearance to it.staticAppearanceIcons }.distinctUntilChanged()) { _, _ -> Unit }
        .combine(os.kei.hyper.home.iconpack.CustomIconStore.revision) { _, _ -> Unit }.collectLatest {
        val (needed, sourceUpdated, fingerprint) = try {
          if (iconPacks.value.loading) return@collectLatest
          val source = browserSource.value
          val selected = preferences.state.value
          val activePack = currentFallbackSource()
          if (source == null || iconPacks.value.nativeImporting != null || activePack == null) {
            Triple(false, false, null)
          } else {
            delay(250)
            withContext(Dispatchers.IO) {
              val mappings = selected.recommendedIconMappings
              val pack = os.kei.hyper.home.iconpack.BuiltinColorOsMappings.selected(
                activePack, mappings.colorOsThemeStores,
              )
              val fallback = selected.systemIconFallback
              val apkSourceUpdated = iconPackSourceUpdated(pack, source, fallback)
              val targets = launcherIconTargets()
              val system = application.packageManager.getInstalledApplications(
                android.content.pm.PackageManager.ApplicationInfoFlags.of(0)).filter {
                it.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                  android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
              }.mapTo(hashSetOf()) { it.packageName }
              val perfectSource = if (fallback.isPerfect) {
                val catalog = os.kei.hyper.home.iconpack.perfect.PerfectIconRepository(application).catalog()
                val style = fallback.perfectStyle
                if (catalog != null && style != null && style in catalog.downloadedStyles) catalog.sourceHash else null
              } else null
              val nameMatching = selected.systemAppNameMatching &&
                pack.format != IconPackFormat.MIUI_MTZ && pack.format != IconPackFormat.MIUI_ICONS
              val caller = currentCoroutineContext()
              val colorOsExtra = selected.colorOsForOtherPacks
              val colorOsFallback = if (colorOsExtra && pack.colorOsProfile == null) packRepository.runtimeFallback() else null
              val exporter = os.kei.hyper.home.iconpack.IconPackExporter(application,
                os.kei.hyper.home.iconpack.IconPackLimits())
              val fingerprints = nativeIconAdaptations.read(source.generation?.nativeAdaptations?.keys.orEmpty()) {
                caller.ensureActive()
              }
              val custom = os.kei.hyper.home.iconpack.CustomIconSnapshot(
                os.kei.hyper.home.iconpack.CustomIconStore.selections(application), emptyMap())
              val maskIdentity = os.kei.hyper.home.iconpack.IconMaskPolicy.snapshot(
                application, selected.completeSystemIconConfig,
              ).identity
              val buildFp = computeIconPackBuildFingerprint(
                baseSourceId = pack.id,
                appearance = selected.iconPackAppearance,
                fallback = fallback,
                perfectSourceHash = perfectSource,
                systemAppNameMatching = selected.systemAppNameMatching,
                colorOsForOtherPacks = colorOsExtra,
                installedIconsOnly = selected.installedIconsOnly,
                completeSystemIconConfig = selected.completeSystemIconConfig,
                iconMaskIdentity = maskIdentity,
                preservedPackages = selected.preservedIconPackages - custom.packages,
                recommendedMappings = mappings,
                customIconIdentity = custom.identity,
                extraIconPackages = selected.extraIconPackages,
                monetUnadaptedIcons = selected.monetUnadaptedIcons,
                monetFullBleedIconPadding = selected.monetFullBleedIconPadding,
                staticAppearanceIcons = selected.staticAppearanceIcons,
              )
              val update = apkSourceUpdated || exporter.openCompletionProbe(
                pack = pack,
                systemFallback = fallback,
                systemAppNameMatching = nameMatching,
                colorOsFallback = colorOsFallback,
                preservedPackages = selected.preservedIconPackages - custom.packages,
                recommendedMappings = mappings,
                packageMappingExclusions = custom.packages,
              ).use { probe ->
                iconPackNeedsUpdate(pack, source, targets, fallback, system,
                  nameMatching, colorOsExtra, fingerprints,
                  installedOnly = selected.installedIconsOnly, perfectSource = perfectSource,
                  completeSystemIconConfig = selected.completeSystemIconConfig,
                  iconMaskIdentity = maskIdentity,
                  preservedPackages = selected.preservedIconPackages, recommendedMappings = mappings,
                  customizedPackages = custom.packages, customIconIdentity = custom.identity,
                  monetUnadaptedIcons = selected.monetUnadaptedIcons,
                  monetFullBleedIconPadding = selected.monetFullBleedIconPadding,
                  extraIconPackages = selected.extraIconPackages) {
                  probe.canComplete(it) { caller.ensureActive() }
                }
              }
              Triple(update, apkSourceUpdated, buildFp)
            }
          }
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) {
          android.util.Log.w("KeiHomePackUpdate", "Icon update inventory unavailable", failure)
          Triple(false, false, null)
        }
        iconPackUpdateNeeded.value = needed
        activeInstalledPackUpdated.value = sourceUpdated
        currentPackBuildFingerprint.value = fingerprint
      }
    }
    viewModelScope.launch {
      val savedToken = preparedFingerprintPrefs.getString("token", null)
      val savedFp = preparedFingerprintPrefs.getString("fingerprint", null)
      if (!savedToken.isNullOrEmpty() && !savedFp.isNullOrEmpty()) {
        iconPacks.update { it.copy(preparedBuildFingerprint = savedToken to savedFp) }
      }
      readImportState()
      IconPackImportProtocol.states(application).filterNotNull().collect { stored ->
        stored.result?.takeIf { it.imported }?.let { result ->
          val id = requireNotNull(result.localId)
          val palette = stored.componentPalette[id]
          preferences.recordColorOsComponent(result.sourceId, id, confirmedPalette = palette, onlyIfMissing = palette == null)
        }
        val presented = stored.presentationResult(Process.myUid() / 100_000)
        val filtered = presented?.takeUnless { !it.imported && !it.pending && it.token.isNotEmpty() && it.token == dismissedImportResultToken }
        iconPacks.update { it.copy(nativeAssociations = stored.associations, nativeSources = stored.allSources,
          nativeResult = filtered,
          nativeImporting = stored.pendingSource ?: it.nativeImporting.takeIf { _ -> it.preparing }) }
      }
    }
    launcherApps?.registerCallback(packageCallback, Handler(Looper.getMainLooper()))
    viewModelScope.launch {
      combine(IconPackImportProtocol.states(application).map { it?.pendingReceiptOperation(Process.myUid() / 100_000) },
        FrameworkConnection.service, nativeReceiptVisibility) { operation, service, visibility ->
        if (visibility.observers > 0 && service != null && operation != null) Triple(operation, service, visibility) else null
      }.distinctUntilChanged().collectLatest { observation ->
        val (operation, service, visibility) = observation ?: return@collectLatest
        nativeReceiptRetries.observe(operation) {
          IconPackImportProtocol.recheck(getApplication(), service, operation) {
            nativeReceiptVisibility.value == visibility && FrameworkConnection.service.value === service
          }
        }
      }
    }
    viewModelScope.launch {
      var lastService: io.github.libxposed.service.XposedService? = null
      os.kei.hyper.home.status.frameworkBindings(FrameworkConnection.service).collectLatest { binding ->
        val service = binding.service
        if (service !== lastService) {
          lastService = service
          browserBindingRevision++
          clearBrowserSource()
          frameworkRead = null
          runtimeProbe = null
          homeScreenProbe = null
        }
        scopeClient = service?.let { LibxposedStaticScopeClient(application, it) }
        scopeRequests.connect(scopeClient, checking = binding.waiting || service != null)
        framework.value = FrameworkUiState(connected = service != null, checking = binding.waiting || service != null)
        runtime.value = RuntimeStatusUiState(checking = binding.waiting || service != null)
        homeScreenRuntime.value = RuntimeStatusUiState(checking = binding.waiting || service != null)
        themeEffects.value = ThemeEffectsUiState()
        launcherLabels.reset()
        navigationBackdrop.reset()
        dockGlass.reset()
        launcherGlass.reset()
        splashAppearance.value = ThemeEffectsUiState()
        splashIcons.reset()
        wallpaperDimming.reset()
        lowBrightnessContrast.reset()
        wallpaperDimmingStrength.reset()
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
            withContext(Dispatchers.IO) {
              try { service.reloadStaleJavaTargets() }
              catch (failure: Exception) { android.util.Log.w("KeiHomeReload", "Runtime upgrade unavailable", failure) }
            }
          }
        }
      }
    }
  }

  /** Ensures installed-app capabilities are populated for subpages outside tabs 0..1. */
  fun ensureAppsLoaded(localeTags: String) {
    locale = localeTags
    if (apps.value.capabilities == null && !pendingAppRefresh.isPending) pendingAppRefresh.add()
    if (appsDirty || scannedLocale != locale || apps.value.capabilities == null) scanApps()
  }

  /** Called only while the activity is STARTED; switching pages cancels its old polling jobs. */
  suspend fun observePage(page: Int, localeTags: String): Unit = coroutineScope {
    val observation = ++pageObservation
    visiblePage = page
    launch { observeNativeImportReceipts() }
    locale = localeTags
    if (page in 0..1 && (appsDirty || scannedLocale != locale)) scanApps()
    if (page in 2..3 && iconPacksDirty) launch { readIconPacks() }
    try {
      if (page == 4) launch {
        readFramework()
        readSplashAppearance()
        while (true) { readThemeEffects(); delay(5_000) }
      }
      if (page == 5) launch { observeDesktopStatus(DesktopSection.OVERVIEW) }
      if (page in 0..3) launch {
        while (true) {
          readFramework()
          delay(5_000)
        }
      }
      if (page in 0..3) launch {
        while (true) { readRuntimeStatus(true); delay(10_000) }
      }
      if (page in 0..2) launch {
        while (true) { readPalette(); delay(5_000) }
      }
      awaitCancellation()
    } finally {
      if (pageObservation == observation) visiblePage = null
    }
  }

  /** Keep the fallback controls current only while they are visible. */
  suspend fun observeFallbackResources(pageObserved: Boolean = false): Unit = coroutineScope {
    if (!pageObserved) launch { observeNativeImportReceipts() }
    if (!pageObserved) launch { if (iconPacksDirty) readIconPacks() }
    while (true) {
      if (appsDirty) scanApps()
      if (!pageObserved) readRuntimeStatus(true)
      delay(10_000)
    }
  }

  private suspend fun observeNativeImportReceipts(): Nothing {
    nativeReceiptVisibility.update { it.copy(observers = it.observers + 1, generation = it.generation + 1) }
    try { awaitCancellation() }
    finally { nativeReceiptVisibility.update { it.copy(observers = it.observers - 1, generation = it.generation + 1) } }
  }

  suspend fun observeScopeStatus() {
    while (true) {
      readFramework()
      delay(5_000)
    }
  }

  /** Receipts omit the icon inventory; only the visible category's settings are polled. */
  suspend fun observeDesktopStatus(section: DesktopSection? = null): Unit = coroutineScope {
    launch {
      while (true) {
        readFramework()
        readDesktopSettings(section)
        delay(5_000)
      }
    }
    if (section != DesktopSection.ICONS && section != DesktopSection.DARK_MODE) {
      while (true) {
        refreshHomeScreenStatus()
        delay(5_000)
      }
    } else awaitCancellation()
  }

  private suspend fun readDesktopSettings(section: DesktopSection?) {
    if (section == null || section == DesktopSection.APPEARANCE) {
      launcherLabels.read()
    }
    if (section == null || section == DesktopSection.DARK_MODE) {
      wallpaperDimming.read()
      wallpaperDimmingStrength.read()
      if (supportsLowBrightnessContrast()) lowBrightnessContrast.read()
    }
    if (section == null || section == DesktopSection.APPEARANCE || section == DesktopSection.DOCK) launcherGlass.read()
    if (section == null || section == DesktopSection.DOCK) dockGlass.read()
    if (section == DesktopSection.ICONS) {
      readThemeEffects()
      splashIcons.read()
    }
    if (section == DesktopSection.DARK_MODE) {
      readSplashAppearance()
    }
  }

  suspend fun observeCurrentIconAppearance(): Unit = coroutineScope {
    launch { while (true) { readRuntimeStatus(true); delay(10_000) } }
    launch { while (true) { readPalette(); delay(5_000) } }
  }

  fun refresh(page: Int, desktopSection: DesktopSection = DesktopSection.OVERVIEW) {
    if (page in refreshing.value) return
    refreshing.update { it + page }
    viewModelScope.launch {
      try {
        if (page == 4) {
          readFramework()
          readSplashAppearance()
          readThemeEffects()
          val failed = framework.value.readFailed || themeEffects.value.readFailed ||
            themeEffects.value.saveFailed || splashAppearance.value.readFailed
          refreshResults.update { it + (page to PageRefreshResult(System.currentTimeMillis(), failed)) }
          return@launch
        }
        if (page == 5) {
          readFramework()
          readDesktopSettings(desktopSection)
          if (desktopSection != DesktopSection.ICONS && desktopSection != DesktopSection.DARK_MODE) refreshHomeScreenStatus()
          val failed = framework.value.readFailed || when (desktopSection) {
            DesktopSection.ICONS -> themeEffects.value.readFailed || splashIcons.state.value.readFailed
            DesktopSection.DARK_MODE -> wallpaperDimming.state.value.readFailed ||
              wallpaperDimmingStrength.state.value.failed || lowBrightnessContrast.state.value.readFailed ||
              splashAppearance.value.readFailed
            else -> homeScreenRuntime.value.readFailed || homeScreenRuntime.value.timedOut ||
              when (desktopSection) {
                DesktopSection.DOCK -> dockGlass.state.value.failed || launcherGlass.state.value.failed
                DesktopSection.APPEARANCE -> launcherLabels.state.value.failed || launcherGlass.state.value.failed
                DesktopSection.DARK_MODE -> false
                else -> false
              }
          }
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
          val appsJob = if (page == 0 || page == 1) launch {
            scanJob?.cancel()
            pendingAppRefresh.add()
            scanner.invalidateAll()
            appsDirty = true
            clearPreviewCache()
            pendingAppFullPreviewRevision = previewCacheRevision
            scanApps()
            while ((appsDirty || scanJob?.isActive == true) && apps.value.error == null) {
              if (scanJob?.isActive != true) scanApps()
              scanJob?.join()
            }
          } else null
          val packsJob = if (page == 3) launch {
            frameworkJob.join()
            readThemeEffects()
            packPreviews.clear()
            currentPreviews.clear()
            packRepository.invalidateInstalled()
            readIconPacks()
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
        launch { readThemeEffects() }
      }
    }
  }

  fun clearPreviewCache() {
    previewCacheRevision++
    previews.clear()
    packPreviews.clear()
    currentPreviews.clear()
    perfectPacks.clearCustomStaticPreviews()
    apps.update { it.copy(previewGeneration = it.previewGeneration + 1) }
  }

  internal suspend fun appleDownloadCacheBytes(): Long = appleRepository.cacheBytes()
  internal suspend fun perfectStorageUsage() = perfectPacks.storageUsage()

  internal fun previewCacheBytes(): Long =
    previews.sizeBytes().toLong() + packPreviews.sizeBytes() + currentPreviews.sizeBytes() +
      perfectPacks.customStaticPreviews.sizeBytes()

  private fun packageChanged(packageName: String, user: UserHandle) {
    val serial = getApplication<Application>().getSystemService(android.os.UserManager::class.java)
      ?.getSerialNumberForUser(user)?.takeIf { it >= 0 }
    packagesChanged(PackageRefreshTarget(packageName, serial))
  }

  private fun packagesChanged(target: PackageRefreshTarget?) {
    pendingPackageRefresh.add(target)
    if (packageChangeJob?.isActive == true) return
    packageChangeJob = viewModelScope.launch {
      while (pendingPackageRefresh.isPending) {
        val revision = pendingPackageRefresh.revision
        delay(350)
        if (revision != pendingPackageRefresh.revision) continue
        val batch = pendingPackageRefresh.drain()
        pendingAppRefresh.restore(batch)
        appsDirty = true
        iconPacksDirty = true
        val activeInstalledPkg = currentFallbackSource()?.source
          .let { it as? os.kei.hyper.home.iconpack.IconPackSource.Installed }?.packageName
        val installedPackChanged = batch.global ||
          (activeInstalledPkg != null && batch.targets.any { it.packageName == activeInstalledPkg }) ||
          iconPacks.value.packs.any { card ->
            val installed = card.pack.source as? os.kei.hyper.home.iconpack.IconPackSource.Installed
            installed != null && batch.targets.any { it.packageName == installed.packageName }
          }
        if (batch.global) {
          scanner.invalidateAll()
          clearPreviewCache()
          pendingAppFullPreviewRevision = previewCacheRevision
        } else {
          scanner.invalidate(batch.targets)
          previews.invalidatePackages(batch.targets)
          currentPreviews.invalidatePackages(batch.targets)
          if (installedPackChanged) packPreviews.clear()
          apps.update { it.copy(previewGeneration = it.previewGeneration + 1) }
        }
        if (installedPackChanged) packRepository.invalidateInstalled()
        if (visiblePage in 0..1) scanApps()
        packageInventoryRevision.value++
        // Always refresh installed-pack metadata when an installed APK icon pack updates so
        // Status and navigation update reminders trigger without waiting for a tab switch.
        if (visiblePage in 2..3 || (installedPackChanged && (iconPacks.value.scanned || activeInstalledPkg != null))) {
          readIconPacks()
        }
      }
    }
  }

  fun importIconPack(uri: Uri) {
    if (iconPacks.value.importing || iconPacks.value.removing != null || iconPacks.value.preparing ||
      iconPacks.value.nativeImporting != null || applePacks.state.value.progress != null) return
    iconPacks.update { it.copy(importing = true, error = null, importName = null,
      localImportProgress = IconPackOperationProgress(IconPackOperation.LOCAL_IMPORT, IconPackStep.READING_FILE, 0)) }
    viewModelScope.launch {
      try {
        var lastBytesAt = 0L
        when (val result = packRepository.import(uri, onBytes = bytes@{ done, total ->
          val now = System.nanoTime()
          if (now - lastBytesAt < 100_000_000L && done != total) return@bytes
          lastBytesAt = now
          iconPacks.update { it.copy(localImportProgress = IconPackOperationProgress(
            IconPackOperation.LOCAL_IMPORT, IconPackStep.READING_FILE,
            if (total == null) 0 else (done.toDouble() / total * 44).toInt(),
            (done / 1024).toInt(), ((total ?: 0) / 1024).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(), inKiB = true,
          )) }
        }, onValidating = {
          iconPacks.update { it.copy(localImportProgress =
            IconPackOperationProgress(IconPackOperation.LOCAL_IMPORT, IconPackStep.VALIDATING_FILE, 45)) }
        })) {
          is IconPackImportResult.Success -> {
            iconPacks.update { it.copy(localImportProgress =
              IconPackOperationProgress(IconPackOperation.LOCAL_IMPORT, IconPackStep.FINISHING, 95)) }
            importedPackRevision.value++
            readIconPacks(setOf("imported"))
            iconPacks.update { it.copy(importName = result.pack.displayName,
              localImportProgress = IconPackOperationProgress(IconPackOperation.LOCAL_IMPORT, IconPackStep.COMPLETE, 100)) }
            delay(650)
          }
          is IconPackImportResult.Failure -> iconPacks.update { it.copy(error = result.message) }
        }
      } finally { iconPacks.update { it.copy(importing = false, localImportProgress = null) } }
    }
  }

  fun removeImportedIconPack(pack: IconPackDescriptor) {
    val state = iconPacks.value
    if (pack.source !is os.kei.hyper.home.iconpack.IconPackSource.Imported ||
      state.removing != null || state.importing || state.nativeImporting != null) return
    iconPacks.update { it.copy(removing = pack.id, error = null) }
    viewModelScope.launch {
      try {
        iconPacksMutex.withLock {
          packRepository.removeImported(pack)
          importedPackRevision.value++
          packPreviews.clear()
          // Keep native associations: the system's imported/applied copy still exists.
          iconPacks.update { it.copy(packs = it.packs.filterNot { card -> card.pack.id == pack.id },
            importName = null) }
        }
      } catch (cancelled: CancellationException) {
        iconPacksDirty = true
        throw cancelled
      } catch (failure: Exception) {
        readIconPacks()
        iconPacks.update { it.copy(error = failure.readableMessage()) }
      } finally {
        iconPacks.update { it.copy(removing = null) }
      }
    }
  }

  fun importNativeIconPack(original: IconPackDescriptor, includePalette: Boolean = true,
    appearanceOverride: IconPackAppearance? = null) {
    if (iconPacks.value.removing != null || iconPacks.value.importing || iconPacks.value.preparing) return
    if (original.source is os.kei.hyper.home.iconpack.IconPackSource.Generated) {
      if (iconPacks.value.nativeImporting != null) return
      applePacks.generate(
        onReady = { fresh -> importPreparedIconPack(fresh, includePalette, appearanceOverride, afterAppleGeneration = true) },
        onFailure = { error ->
          val selected = preferences.state.value
          val sourceId = selected.systemIconFallback.sourceId(original.id)
          val reason = when (error) {
            os.kei.hyper.home.ui.apple.ApplePackError.EMPTY -> getApplication<Application>().getString(R.string.apple_error_empty)
            os.kei.hyper.home.ui.apple.ApplePackError.NETWORK -> getApplication<Application>().getString(R.string.apple_error_network)
            os.kei.hyper.home.ui.apple.ApplePackError.LIMITED -> getApplication<Application>().getString(R.string.apple_error_limited)
            os.kei.hyper.home.ui.apple.ApplePackError.SIZE -> getApplication<Application>().getString(R.string.apple_error_size)
            os.kei.hyper.home.ui.apple.ApplePackError.GENERATION -> getApplication<Application>().getString(R.string.apple_error_generation)
            null -> getApplication<Application>().getString(R.string.icon_pack_native_preparation_failed)
          }
          iconPacks.update { it.copy(nativeResult = NativeIconImportReport(
            "", Process.myUid() / 100_000, sourceId, "PREPARATION_FAILED", message = reason,
          )) }
        },
      )
      return
    }
    importPreparedIconPack(original, includePalette, appearanceOverride)
  }

  private fun importPreparedIconPack(original: IconPackDescriptor, includePalette: Boolean,
    appearanceOverride: IconPackAppearance?, afterAppleGeneration: Boolean = false) {
    if (iconPacks.value.nativeImporting != null) return
    val service = FrameworkConnection.service.value ?: run {
      val selected = preferences.state.value
      iconPacks.update { it.copy(nativeResult = NativeIconImportReport(
        "", Process.myUid() / 100_000, selected.systemIconFallback.sourceId(original.id), "UNSUPPORTED",
      )) }
      return
    }
    val generation = ++nativeImportGeneration
    val selected = preferences.state.value
    val appearance = appearanceOverride ?: selected.iconPackAppearance
    val pack = original.copy(id = selected.systemIconFallback.sourceId(original.id))
    dismissedImportResultToken = null
    // Retain the previous receipt only when it is imported/pending; drop stale terminal failures.
    iconPacks.update { it.copy(nativeImporting = pack.id, preparing = true, error = null,
      nativeResult = it.nativeResult?.takeIf { previous -> previous.imported || previous.pending },
      generationProgress = IconPackOperationProgress(IconPackOperation.SYSTEM_IMPORT,
        IconPackStep.APPLICATIONS, if (afterAppleGeneration) 40 else 0, cancellable = true)) }
    val job = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
      var handoff: os.kei.hyper.home.status.IconPackHandoff? = null
      try {
        if (pack.builtinKey != null) preferences.prepareColorOsComponent(pack.id, includePalette)
        val caller = currentCoroutineContext()
        val progressPlan = IconPackGenerationProgressPlan(
          nativeArchive = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS,
          monet = selected.monetUnadaptedIcons || selected.monetFullBleedIconPadding,
        )
        val progress = os.kei.hyper.home.iconpack.ColorOsProgressReporter({ value ->
          caller.ensureActive()
          if (generation == nativeImportGeneration) {
            iconPacks.update { current ->
              val previous = current.generationProgress ?: return@update current
              current.copy(generationProgress = value.operationProgress(previous, afterAppleGeneration, progressPlan))
            }
          }
        })
        handoff = IconPackHandoffs.prepare(getApplication(), packRepository, packPreviews, pack,
          launcherIconTargets(), appearance, includePalette, selected.systemIconFallback,
          selected.systemAppNameMatching, selected.colorOsForOtherPacks, selected.installedIconsOnly,
          selected.completeSystemIconConfig, selected.recommendedIconMappings,
          monetUnadaptedIcons = selected.monetUnadaptedIcons,
          monetFullBleedIconPadding = selected.monetFullBleedIconPadding, onProgress = progress::update)
        caller.ensureActive()
        val preparedFp = withContext(Dispatchers.IO) {
          val customSnap = os.kei.hyper.home.iconpack.CustomIconSnapshot(
            os.kei.hyper.home.iconpack.CustomIconStore.selections(getApplication()), emptyMap())
          val perfectHash = if (selected.systemIconFallback.isPerfect) {
            val cat = os.kei.hyper.home.iconpack.perfect.PerfectIconRepository(getApplication()).catalog()
            val style = selected.systemIconFallback.perfectStyle
            if (cat != null && style != null && style in cat.downloadedStyles) cat.sourceHash else null
          } else null
          computeIconPackBuildFingerprint(
            baseSourceId = original.id,
            appearance = appearance,
            fallback = selected.systemIconFallback,
            perfectSourceHash = perfectHash,
            systemAppNameMatching = selected.systemAppNameMatching,
            colorOsForOtherPacks = selected.colorOsForOtherPacks,
            installedIconsOnly = selected.installedIconsOnly,
            completeSystemIconConfig = selected.completeSystemIconConfig,
            iconMaskIdentity = os.kei.hyper.home.iconpack.IconMaskPolicy.snapshot(
              getApplication(), selected.completeSystemIconConfig).identity,
            preservedPackages = selected.preservedIconPackages - customSnap.packages,
            recommendedMappings = selected.recommendedIconMappings,
            customIconIdentity = customSnap.identity,
            extraIconPackages = selected.extraIconPackages,
            monetUnadaptedIcons = selected.monetUnadaptedIcons,
            monetFullBleedIconPadding = selected.monetFullBleedIconPadding,
            staticAppearanceIcons = selected.staticAppearanceIcons,
          )
        }
        preparedFingerprintPrefs.edit()
          .putString("token", handoff.token)
          .putString("fingerprint", preparedFp)
          .apply()
        if (generation == nativeImportGeneration) iconPacks.update {
          it.copy(preparing = false, generationProgress = IconPackOperationProgress(
            IconPackOperation.SYSTEM_IMPORT, IconPackStep.SYSTEM_IMPORT, 94),
            preparedBuildFingerprint = handoff.token to preparedFp)
        }
        val result = IconPackImportProtocol.submit(getApplication(), service, handoff, selected.autoApplyIconPack,
          preparedPalette = if (pack.builtinKey != null) includePalette else null,
          staticAppearance = selected.staticAppearanceIcons && appearance == IconPackAppearance.SYSTEM)
          ?: NativeIconImportReport(handoff.token, Process.myUid() / 100_000, pack.id, "UNCERTAIN")
        readImportState()?.let { stored ->
          iconPacks.update { it.copy(nativeAssociations = stored.associations, nativeSources = stored.allSources) }
        }
        if (generation == nativeImportGeneration && result.imported && result.convertedReady != false) {
          if (result.autoApplyToken == null) {
            iconPacks.update { it.copy(generationProgress = IconPackOperationProgress(
              IconPackOperation.SYSTEM_IMPORT, IconPackStep.COMPLETE, 100)) }
            delay(650)
          } else if (selected.autoApplyIconPack) {
            // Release nativeImporting while bridging progress into AUTO_APPLY so Navigation
            // launches NativeThemeApplyWindow without a dismiss/reopen flicker.
            iconPacks.update { it.copy(
              nativeImporting = null,
              preparing = false,
              generationProgress = IconPackOperationProgress(IconPackOperation.AUTO_APPLY, IconPackStep.APPLYING, 97),
            ) }
            delay(350)
          }
        }
      } catch (cancelled: CancellationException) {
        if (generation == nativeImportGeneration) iconPacks.update {
          it.copy(error = getApplication<Application>().getString(R.string.coloros_generation_cancelled))
        }
        throw cancelled
      } catch (failure: Exception) {
        val step = iconPacks.value.generationProgress?.step
        val detail = "Icon import failed at $step, format=${pack.format}, token=${handoff?.token ?: "none"}"
        android.util.Log.e("KeiHomePackImport", detail, failure)
        val causes = generateSequence<Throwable>(failure) { it.cause }.take(5).joinToString(" | ") {
          "${it.javaClass.simpleName}: ${it.message.orEmpty().take(512)}"
        }
        withContext(Dispatchers.IO) { AppLogStore.record(getApplication(), AppLogStore.Level.ERROR, "$detail: $causes") }
        val stored = readImportState()
        if (generation != nativeImportGeneration) return@launch
        val readable = failure.readableMessage()
        if (stored?.pendingSource == pack.id) iconPacks.update { it.copy(error = readable) }
        else iconPacks.update { it.copy(nativeResult = NativeIconImportReport(handoff?.token.orEmpty(),
          Process.myUid() / 100_000, pack.id, if (handoff == null) "PREPARATION_FAILED" else "FAILED",
          message = readable)) }
      } finally {
        val pending = withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
          // Unknown storage state must retain the handoff, never turn into a false failure/cleanup.
          val stored = readImportState()
          if (stored == null && handoff != null) pack.id else stored?.pendingSource
        }
        if (pending != pack.id) handoff?.file?.delete()
        if (generation == nativeImportGeneration) {
          // The IO snapshot is for handoff ownership only; use the current ordered state
          // for UI, since a newer receipt may have arrived while returning to Main.
          val current = IconPackImportProtocol.states(getApplication()).value
          iconPacks.update { it.copy(nativeImporting = if (current == null) pending else current.pendingSource,
            preparing = false, generationProgress = null) }
          iconPackPreparationJob = null
        }
      }
    }
    iconPackPreparationJob = job
    job.start()
  }

  fun cancelIconPackPreparation() {
    if (iconPacks.value.preparing) iconPackPreparationJob?.cancel()
  }

  @Volatile private var dismissedImportResultToken: String? = null

  private fun Throwable.readableMessage(): String =
    message?.trim()?.takeIf { it.isNotEmpty() } ?: javaClass.simpleName

  fun dismissIconPackImportFailure() {
    iconPacks.update { current ->
      val existing = current.nativeResult
      if (existing != null && (!existing.imported || existing.convertedReady == false) && !existing.pending) {
        dismissedImportResultToken = existing.token.takeIf { it.isNotEmpty() }
      }
      current.copy(
        error = null,
        nativeResult = existing?.takeIf { it.pending || (it.imported && it.convertedReady != false) },
      )
    }
  }

  fun setSystemIconFallback(value: os.kei.hyper.home.data.SystemIconFallback) {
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
    theme: os.kei.hyper.home.status.SystemIconThemeReport? = runtime.value.report?.iconTheme,
    catalog: IconPacksUiState = iconPacks.value,
    ownedColorOs: Map<String, Boolean> = preferences.state.value.colorOsComponents,
  ): IconPackDescriptor? {
    val active = theme?.localId ?: return null
    return currentIconPackSource(active, theme.title, catalog, ownedColorOs, ::colorOsDisplayName)
  }

  fun updateCurrentSystemFallback() {
    val pack = currentFallbackSource() ?: return
    val active = runtime.value.report?.iconTheme?.localId
    val colorOs = pack.id.startsWith("coloros:")
    val appearance = if (colorOs) runCatching {
      IconPackAppearance.valueOf(pack.id.split(':', limit = 4)[2])
    }.getOrNull() else null
    importNativeIconPack(pack, includePalette = !colorOs || preferences.state.value.colorOsComponents[active] == true,
      appearanceOverride = appearance)
  }

  fun recheckNativeIconImport() {
    val service = FrameworkConnection.service.value ?: return
    val operation = IconPackImportProtocol.states(getApplication()).value
      ?.pendingReceiptOperation(Process.myUid() / 100_000) ?: return
    viewModelScope.launch {
      IconPackImportProtocol.recheck(getApplication(), service, operation) {
        FrameworkConnection.service.value === service
      }
    }
  }

  private suspend fun launcherIconTargets(): List<IconPackComponent> = traceIconInformation("targets") {
    withContext(Dispatchers.IO) {
      val caller = currentCoroutineContext()
      os.kei.hyper.home.data.iconPackTargets(getApplication()) { caller.ensureActive() }
    }
  }

  private suspend fun readIconPacks(families: Set<String> = iconPackCatalogFamilies) = iconPacksMutex.withLock {
    val activeFamilies = families.filterTo(linkedSetOf()) { it in iconPackCatalogFamilies }
    if (activeFamilies.isEmpty()) return@withLock
    if (activeFamilies == iconPackCatalogFamilies) iconPacksDirty = false
    if ("apple" in activeFamilies) applePacks.refreshTargetsIfLoaded()
    iconPacks.update { it.copy(loading = true, loadingSections = activeFamilies,
      failedSources = if (activeFamilies == iconPackCatalogFamilies) 0 else it.failedSources, error = null) }
    try {
      // Receipts are cheap and needed by cards as soon as the first family is published.
      readImportState()?.let { stored ->
        iconPacks.update { it.copy(nativeAssociations = stored.associations, nativeSources = stored.allSources) }
      }
      val catalog = ProgressiveIconPackCatalog(iconPacks.value.packs)
      val failures = mutableMapOf<String, Int>()
      val errors = mutableMapOf<String, String>()
      val allLoaders: Map<String, suspend () -> os.kei.hyper.home.iconpack.IconPackScanResult> = linkedMapOf(
        "builtin" to { packRepository.listBuiltins() },
        "installed" to { packRepository.listInstalled() },
        "imported" to { packRepository.listImported() },
        "apple" to { os.kei.hyper.home.iconpack.IconPackScanResult(
          listOfNotNull(appleRepository.descriptor()), emptyList()) },
      )
      val loaders = allLoaders.filterKeys { it in activeFamilies }
      coroutineScope {
        val targets = async { launcherIconTargets() }
        publishCatalogFamilies(loaders.mapValues { (family, load) -> suspend {
          val scan = traceIconInformation(family, load)
          val resolvedTargets = targets.await()
          val cards = withContext(Dispatchers.Default) {
            val caller = currentCoroutineContext()
            scan.packs.map { caller.ensureActive(); iconPackCardData(it, resolvedTargets) }
          }
          cards to scan.failures.size
        } }) { family, result ->
          val cards = result.getOrNull()?.let { (cards, count) ->
            failures[family] = count
            catalog.replace(family, cards)
          }
          result.exceptionOrNull()?.let { failure ->
            failures[family] = 1
            errors[family] = failure.message.orEmpty()
          }
          iconPacks.update { state -> state.copy(packs = cards ?: state.packs,
            loadingSections = state.loadingSections - family,
            failedSources = failures.values.sum(),
            error = if (errors.isEmpty()) state.error else
              iconPackCatalogFamilies.mapNotNull { errors[it] }.joinToString("\n")) }
        }
      }
      if (activeFamilies == iconPackCatalogFamilies) iconPacks.update { it.copy(scanned = true) }
    } catch (cancelled: CancellationException) { iconPacksDirty = true; throw cancelled
    } catch (failure: Exception) { iconPacks.update { it.copy(error = failure.message.orEmpty()) }
    } finally { iconPacks.update { it.copy(loading = false, loadingSections = emptySet()) } }
  }

  private fun scanApps() {
    if (scanJob?.isActive == true) return
    if (scannedLocale != locale || appsDirty && !pendingAppRefresh.isPending) pendingAppRefresh.add()
    if (!pendingAppRefresh.isPending) return
    val request = pendingAppRefresh.drain()
    val previewsAlreadyInvalidated = request.global && pendingAppFullPreviewRevision != null
    pendingAppFullPreviewRevision = null
    val previewRevisionAtStart = previewCacheRevision
    appsDirty = false
    val requestedLocale = locale
    val previousCapabilities = apps.value.capabilities
    apps.update { it.copy(loading = true, error = null) }
    scanJob = viewModelScope.launch {
      var continueQueuedWork = true
      try {
        val result = withContext(Dispatchers.Default) {
          val caller = kotlinx.coroutines.currentCoroutineContext()
          scanner.refresh(request) { caller.ensureActive() }.let {
            it.copy(capabilities = it.capabilities.preserveUnchangedReference(previousCapabilities))
          }
        }
        if (result.fullRefresh) {
          if (!previewsAlreadyInvalidated && previewCacheRevision == previewRevisionAtStart) clearPreviewCache()
          packRepository.invalidateInstalled()
          iconPacksDirty = true
          if (visiblePage in 2..3) viewModelScope.launch { readIconPacks() }
        }
        scannedLocale = requestedLocale
        apps.update { it.copy(capabilities = result.capabilities, loading = false) }
      } catch (cancellation: CancellationException) {
        pendingAppRefresh.restore(request)
        if (previewsAlreadyInvalidated && pendingAppFullPreviewRevision == null)
          pendingAppFullPreviewRevision = previewCacheRevision
        appsDirty = true
        continueQueuedWork = false
        apps.update { it.copy(loading = false) }
        throw cancellation
      } catch (failure: Exception) {
        continueQueuedWork = pendingAppRefresh.isPending
        pendingAppRefresh.add()
        appsDirty = true
        apps.update { it.copy(loading = false, error = failure.message.orEmpty()) }
      } finally {
        scanJob = null
        appsDirty = appsDirty || pendingAppRefresh.isPending
        if (continueQueuedWork && (appsDirty || requestedLocale != locale) && visiblePage in 0..1) scanApps()
      }
    }
  }

  private suspend fun readFramework() {
    val service = FrameworkConnection.service.value ?: return
    val client = scopeClient?.takeIf { it.identity === service } ?: return
    // Single-flight coalescing: concurrent cold-start/poll callers join the active Binder read
    // instead of racing on StaticScopeRequests.appliedRead and dropping valid snapshots.
    frameworkRead?.takeIf { it.service === service && it.deferred.isActive }?.let {
      it.deferred.await()
      return
    }
    val scopeRead = scopeRequests.beginRead(service) ?: return
    val deferred = viewModelScope.async {
      try {
        val (result, scopePlan) = withContext(Dispatchers.IO) {
          val snapshot = service.readFrameworkSnapshot()
          snapshot to client.plan(snapshot.grantedScope, snapshot.frameworkProperties)
        }
        if (FrameworkConnection.service.value === service && scopeClient === client) {
          val accepted = scopeRequests.observePlan(service, scopeRead, scopePlan)
          if (accepted) {
            framework.value = FrameworkUiState(true, result)
            initialActivation.observe(result)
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
    deferred.await()
  }

  private suspend fun readThemeEffects(): Unit {
    themeEffectsMutex.withLock {
      val service = FrameworkConnection.service.value ?: return
      if (!framework.value.themeEffectsInScope() || themeEffects.value.saving || themeEffects.value.saveFailed) return
      themeEffects.update { it.copy(loading = it.savedChoice == null) }
      try {
        val saved = ThemeEffectsPreferences.read(service)
        // A read that was already running must not clear a queued save's busy state.
        if (FrameworkConnection.service.value === service && !themeEffects.value.saving) {
          themeEffects.value = ThemeEffectsUiState(savedChoice = saved)
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: UnsupportedOperationException) {
        if (FrameworkConnection.service.value === service && !themeEffects.value.saving) {
          themeEffects.value = ThemeEffectsUiState(unavailable = true)
        }
      } catch (_: Exception) {
        if (FrameworkConnection.service.value === service && !themeEffects.value.saving) {
          themeEffects.value = ThemeEffectsUiState(readFailed = true)
        }
      } finally {
        if (FrameworkConnection.service.value === service) themeEffects.update { it.copy(loading = false) }
      }
    }
  }

  fun setPreserveSystemMaterials(enabled: Boolean) {
    val service = FrameworkConnection.service.value ?: return
    val state = themeEffects.value
    if (!framework.value.themeEffectsInScope() || !state.canSaveThemeEffects(enabled)) return
    themeEffects.update { it.copy(saving = true) }
    viewModelScope.launch {
      themeEffectsMutex.withLock {
        try {
          if (FrameworkConnection.service.value !== service || !framework.value.themeEffectsInScope()) return@withLock
          ThemeEffectsPreferences.save(service, enabled)
          if (FrameworkConnection.service.value === service) {
            themeEffects.value = ThemeEffectsUiState(savedChoice = enabled)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: UnsupportedOperationException) {
          if (FrameworkConnection.service.value === service) {
            themeEffects.update { it.copy(unavailable = true) }
          }
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service) {
            themeEffects.update { it.copy(saveFailed = true) }
          }
        } finally {
          if (FrameworkConnection.service.value === service) themeEffects.update { it.copy(saving = false) }
        }
      }
    }
  }

  private suspend fun readSplashAppearance() {
    splashIcons.read()
    readSplashBackgroundAppearance()
  }

  private suspend fun readSplashBackgroundAppearance() = splashAppearanceMutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!framework.value.splashAppearanceInScope() || splashAppearance.value.saving ||
      splashAppearance.value.saveFailed) return@withLock
    splashAppearance.update { it.copy(loading = it.savedChoice == null) }
    try {
      val saved = SplashAppearancePreferences.read(service)
      if (FrameworkConnection.service.value === service && !splashAppearance.value.saving) {
        splashAppearance.value = ThemeEffectsUiState(savedChoice = saved)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service && !splashAppearance.value.saving) {
        splashAppearance.value = ThemeEffectsUiState(unavailable = true)
      }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service && !splashAppearance.value.saving) {
        splashAppearance.value = ThemeEffectsUiState(readFailed = true)
      }
    } finally {
      if (FrameworkConnection.service.value === service) splashAppearance.update { it.copy(loading = false) }
    }
  }

  fun setSplashAppearance(enabled: Boolean) {
    val service = FrameworkConnection.service.value ?: return
    if (!framework.value.splashAppearanceInScope() ||
      !splashAppearance.value.canSaveThemeEffects(enabled)) return
    splashAppearance.update { it.copy(saving = true) }
    viewModelScope.launch {
      splashAppearanceMutex.withLock {
        try {
          if (FrameworkConnection.service.value !== service ||
            !framework.value.splashAppearanceInScope()) return@withLock
          SplashAppearancePreferences.save(service, enabled)
          if (FrameworkConnection.service.value === service) {
            splashAppearance.value = ThemeEffectsUiState(savedChoice = enabled)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: UnsupportedOperationException) {
          if (FrameworkConnection.service.value === service) splashAppearance.update { it.copy(unavailable = true) }
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service) splashAppearance.update { it.copy(saveFailed = true) }
        } finally {
          if (FrameworkConnection.service.value === service) splashAppearance.update { it.copy(saving = false) }
        }
      }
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
    service: io.github.libxposed.service.XposedService,
    bindingRevision: Long,
    theme: os.kei.hyper.home.status.SystemIconThemeReport?,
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
          browserSourceRequest == request && runtime.value.report?.iconTheme?.previewKey == key) {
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
      requestedAt - previous.checkedAtElapsed in 0..3_000 && (!includeIconTheme || previous.iconTheme != null)) {
      // Retry browserSource asynchronously if a prior snapshot parse failed or was cancelled.
      if (includeIconTheme) syncBrowserSource(service, bindingRevision, previous.iconTheme)
      return
    }
    // Single-flight coalescing: join an active probe for the same binding instead of returning early
    // with a stranded checking=true state or queueing duplicate IPCs behind a mutex.
    val existing = if (includeIconTheme) runtimeProbe else homeScreenProbe
    if (existing != null && existing.service === service && existing.bindingRevision == bindingRevision &&
      existing.deferred.isActive) {
      existing.deferred.await()
      return
    }
    status.update {
      RuntimeStatusUiState(report = it.report?.takeIf { report ->
        report.isFresh(SystemClock.elapsedRealtime())
      }, checking = true)
    }
    val probeDeferred = viewModelScope.async {
      try {
        val report = RuntimeStatusProtocol.query(service, includeIconTheme, timeoutMs = 6_000L)
        if (FrameworkConnection.service.value === service && browserBindingRevision == bindingRevision) {
          status.value = RuntimeStatusUiState(report = report, timedOut = report == null)
          if (includeIconTheme) {
            val theme = report?.iconTheme
            if (theme != null && theme.source != os.kei.hyper.home.status.SystemIconThemeReport.Source.UNAVAILABLE &&
              (theme.source == os.kei.hyper.home.status.SystemIconThemeReport.Source.DEFAULT || theme.complete)) {
              // previewKey also includes the installed-package selection, so it is not a theme identity.
              val identity = listOf(theme.source.name, theme.localId, theme.nativeHash, theme.revision).joinToString("|")
              val priorIdentity = observedAppTheme
              observedAppTheme = identity
              if (priorIdentity != null && priorIdentity != identity) {
                pendingAppRefresh.add()
                scanner.invalidateAll()
                appsDirty = true
                clearPreviewCache()
                pendingAppFullPreviewRevision = previewCacheRevision
                if (visiblePage in 0..1) scanApps()
              }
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
    probeDeferred.await()
  }

  private suspend fun readPalette() = monetController.readPalette()

  fun applyMonet(choice: MonetCustomization) = monetController.apply(choice)

  fun selectMonetDesign(inspiration: Boolean) = monetController.selectDesign(inspiration)

  fun setMonetEnabled(enabled: Boolean) = monetController.setEnabled(enabled)

  private fun colorOsPaletteUnavailable(): Boolean {
    val active = runtime.value.report?.iconTheme?.localId ?: return false
    val current = browserSource.value.takeIf { it?.revision == runtime.value.report?.iconTheme?.previewKey }
    return colorOsPaletteLocked(preferences.state.value.colorOsComponents[active] == false, current?.paletteNames)
  }

  fun applyColorOs(inspiration: Boolean = false) {
    if (iconPacks.value.let { it.importing || it.preparing || it.nativeImporting != null || it.removing != null }) return
    val selected = preferences.state.value
    val style = if (inspiration) ColorOsStyle.INSPIRATION else selected.colorOsStyle
      .takeUnless { it.usesMonet } ?: ColorOsStyle.CLASSIC
    preferences.setColorOsStyle(style)
    if (style.usesMonet) preferences.setMonetInspiration(true)
    val key = style.builtinKey(selected.colorOsArtPlus)
    fun publish(pack: IconPackDescriptor) {
      // An ordinary ColorOS component has no palette template.
      if (!style.usesMonet) monetController.disableForNonMonetColorOs()
      importNativeIconPack(pack.copy(id = style.importSourceId(pack.id, selected.iconPackAppearance),
        displayName = colorOsDisplayName(style, selected.colorOsArtPlus)), includePalette = style.usesMonet)
    }
    val loaded = iconPacks.value.packs.map { it.pack }
    loaded.firstOrNull { it.builtinKey == key }?.let { publish(it); return }
    iconPacks.update { it.copy(preparing = true, error = null,
      generationProgress = IconPackOperationProgress(IconPackOperation.SYSTEM_IMPORT,
        IconPackStep.APPLICATIONS, 0, cancellable = true)) }
    val job = viewModelScope.launch(start = CoroutineStart.LAZY) {
      try {
        val pack = os.kei.hyper.home.iconpack.resolveBuiltinIconPack(key, loaded, packRepository::listBuiltins)
          ?: throw os.kei.hyper.home.iconpack.IconPackException(
            getApplication<Application>().getString(R.string.pack_local_unavailable))
        ensureActive()
        iconPacks.update { it.copy(preparing = false, generationProgress = null) }
        publish(pack)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        iconPacks.update { it.copy(error = failure.message.orEmpty()) }
      } finally {
        if (iconPackPreparationJob === currentCoroutineContext()[Job]) {
          iconPacks.update { it.copy(preparing = false, generationProgress = null) }
          iconPackPreparationJob = null
        }
      }
    }
    iconPackPreparationJob = job
    job.start()
  }

  private fun colorOsDisplayName(style: ColorOsStyle, art: Boolean): String =
    if (style.usesMonet) getApplication<Application>().getString(os.kei.hyper.home.R.string.pack_style_inspiration)
    else "ColorOS · ${getApplication<Application>().getString(colorOsStyleLabel(style))} · ART${if (art) "+" else "-"}"

  override fun onCleared() {
    packageObserver.close()
    overlayObserver.close()
    launcherApps?.unregisterCallback(packageCallback)
    previews.clear()
    packPreviews.clear()
    currentPreviews.clear()
    perfectPacks.clearCustomStaticPreviews()
  }
}
