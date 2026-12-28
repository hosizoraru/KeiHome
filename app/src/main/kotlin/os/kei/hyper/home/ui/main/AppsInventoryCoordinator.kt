package os.kei.hyper.home.ui.main

import android.app.Application
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.IconOverlayObserver
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.InstalledIconScanner
import os.kei.hyper.home.data.PackageChangeObserver
import os.kei.hyper.home.data.PackageRefreshTarget
import os.kei.hyper.home.data.PendingPackageRefresh
import os.kei.hyper.home.data.preserveUnchangedReference
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.status.RuntimeStatusUiState

/**
 * Owns installed-app capability scanning, package/overlay change batching, and the
 * [statusAppSummary] aggregate previously inline in [HomeViewModel].
 */
internal class AppsInventoryCoordinator(
  private val application: Application,
  private val scope: CoroutineScope,
  browserSource: StateFlow<IconBrowserSource?>,
  browserSourceLoading: StateFlow<Boolean>,
  runtime: StateFlow<RuntimeStatusUiState>,
  private val visiblePage: () -> Int?,
  private val currentFallbackSource: () -> IconPackDescriptor?,
  private val iconPacksState: () -> IconPacksUiState,
  private val onClearAllPreviews: () -> Unit,
  private val previewCacheRevision: () -> Long,
  private val onInvalidatePackagePreviews: (Set<PackageRefreshTarget>, Boolean) -> Unit,
  private val onInstalledPacksInvalidated: (Boolean) -> Unit,
  private val onRefreshIconPacks: () -> Unit,
  onLauncherPackageChanged: () -> Unit,
) {
  private data class StatusAppSummaryInput(
    val capabilities: List<InstalledIconCapability>?,
    val scanning: Boolean,
    val source: IconBrowserSource?,
    val sourceLoading: Boolean,
    val activePreviewKey: String?,
  )

  val previews = IconPreviewRepository(application)
  private val scanner = InstalledIconScanner(application)
  private val launcherApps = application.getSystemService(LauncherApps::class.java)

  private val _apps = MutableStateFlow(AppsUiState())
  val apps: StateFlow<AppsUiState> = _apps

  private val _statusAppSummary = MutableStateFlow(StatusAppSummary(scanning = true))
  val statusAppSummary: StateFlow<StatusAppSummary> = _statusAppSummary

  private val _packageInventoryRevision = MutableStateFlow(0)
  val packageInventoryRevision: StateFlow<Int> = _packageInventoryRevision

  private var locale = ""
  private var scannedLocale: String? = null
  private var appsDirty = true
  private val pendingAppRefresh = PendingPackageRefresh().apply { add() }
  private var pendingAppFullPreviewRevision: Long? = null
  private var observedAppTheme: String? = null
  private var scanJob: Job? = null
  private var packageChangeJob: Job? = null
  private val pendingPackageRefresh = PendingPackageRefresh()

  private val packageObserver = PackageChangeObserver(
    application, Handler(Looper.getMainLooper()),
    onPackageChanged = { name, user ->
      if (os.kei.hyper.home.data.SupportedLaunchers.isSupported(name) && user == android.os.Process.myUserHandle()) onLauncherPackageChanged()
      packageChanged(name, user)
    },
  ) {}

  private val overlayObserver = IconOverlayObserver(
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

  init {
    scope.launch {
      combine(
        _apps.map { it.capabilities to it.loading }.distinctUntilChanged(),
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
          _statusAppSummary.value = StatusAppSummary(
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
          _statusAppSummary.value = summary
        }
      }
    }
    launcherApps?.registerCallback(packageCallback, Handler(Looper.getMainLooper()))
  }

  fun bumpPreviewGeneration() {
    _apps.update { it.copy(previewGeneration = it.previewGeneration + 1) }
  }

  fun bumpPackageInventoryRevision() {
    _packageInventoryRevision.value++
  }

  fun setLocaleAndScanIfVisible(localeTags: String, scanNow: Boolean) {
    locale = localeTags
    if (scanNow && (appsDirty || scannedLocale != locale)) scanApps()
  }

  fun scanIfDirty() {
    if (appsDirty) scanApps()
  }

  fun ensureAppsLoaded(localeTags: String) {
    locale = localeTags
    if (_apps.value.capabilities == null && !pendingAppRefresh.isPending) pendingAppRefresh.add()
    if (appsDirty || scannedLocale != locale || _apps.value.capabilities == null) scanApps()
  }

  suspend fun forceFullRefresh() {
    scanJob?.cancel()
    pendingAppRefresh.add()
    scanner.invalidateAll()
    appsDirty = true
    onClearAllPreviews()
    pendingAppFullPreviewRevision = previewCacheRevision()
    scanApps()
    while ((appsDirty || scanJob?.isActive == true) && _apps.value.error == null) {
      if (scanJob?.isActive != true) scanApps()
      scanJob?.join()
    }
  }

  fun observeThemeIdentity(identity: String) {
    val priorIdentity = observedAppTheme
    observedAppTheme = identity
    if (priorIdentity != null && priorIdentity != identity) {
      pendingAppRefresh.add()
      scanner.invalidateAll()
      appsDirty = true
      onClearAllPreviews()
      pendingAppFullPreviewRevision = previewCacheRevision()
      if (visiblePage() in 0..1) scanApps()
    }
  }

  private fun packageChanged(packageName: String, user: UserHandle) {
    val serial = application.getSystemService(UserManager::class.java)
      ?.getSerialNumberForUser(user)?.takeIf { it >= 0 }
    packagesChanged(PackageRefreshTarget(packageName, serial))
  }

  private fun packagesChanged(target: PackageRefreshTarget?) {
    pendingPackageRefresh.add(target)
    if (packageChangeJob?.isActive == true) return
    packageChangeJob = scope.launch {
      while (pendingPackageRefresh.isPending) {
        val revision = pendingPackageRefresh.revision
        delay(350)
        if (revision != pendingPackageRefresh.revision) continue
        val batch = pendingPackageRefresh.drain()
        pendingAppRefresh.restore(batch)
        appsDirty = true
        val activeInstalledPkg = currentFallbackSource()?.source
          .let { it as? IconPackSource.Installed }?.packageName
        val packsState = iconPacksState()
        val installedPackChanged = batch.global ||
          (activeInstalledPkg != null && batch.targets.any { it.packageName == activeInstalledPkg }) ||
          packsState.packs.any { card ->
            val installed = card.pack.source as? IconPackSource.Installed
            installed != null && batch.targets.any { it.packageName == installed.packageName }
          }
        if (batch.global) {
          scanner.invalidateAll()
          onClearAllPreviews()
          pendingAppFullPreviewRevision = previewCacheRevision()
        } else {
          scanner.invalidate(batch.targets)
          previews.invalidatePackages(batch.targets)
          onInvalidatePackagePreviews(batch.targets, installedPackChanged)
          bumpPreviewGeneration()
        }
        onInstalledPacksInvalidated(installedPackChanged)
        if (visiblePage() in 0..1) scanApps()
        _packageInventoryRevision.value++
        // Always refresh installed-pack metadata when an installed APK icon pack updates so
        // Status and navigation update reminders trigger without waiting for a tab switch.
        if (visiblePage() in 2..3 || (installedPackChanged && (packsState.scanned || activeInstalledPkg != null))) {
          onRefreshIconPacks()
        }
      }
    }
  }

  private fun scanApps() {
    if (scanJob?.isActive == true) return
    if (scannedLocale != locale || appsDirty && !pendingAppRefresh.isPending) pendingAppRefresh.add()
    if (!pendingAppRefresh.isPending) return
    val request = pendingAppRefresh.drain()
    val previewsAlreadyInvalidated = request.global && pendingAppFullPreviewRevision != null
    pendingAppFullPreviewRevision = null
    val previewRevisionAtStart = previewCacheRevision()
    appsDirty = false
    val requestedLocale = locale
    val previousCapabilities = _apps.value.capabilities
    _apps.update { it.copy(loading = true, error = null) }
    scanJob = scope.launch {
      var continueQueuedWork = true
      try {
        val result = withContext(Dispatchers.Default) {
          val caller = currentCoroutineContext()
          scanner.refresh(request) { caller.ensureActive() }.let {
            it.copy(capabilities = it.capabilities.preserveUnchangedReference(previousCapabilities))
          }
        }
        if (result.fullRefresh) {
          if (!previewsAlreadyInvalidated && previewCacheRevision() == previewRevisionAtStart) onClearAllPreviews()
          onInstalledPacksInvalidated(true)
          if (visiblePage() in 2..3) scope.launch { onRefreshIconPacks() }
        }
        scannedLocale = requestedLocale
        _apps.update { it.copy(capabilities = result.capabilities, loading = false) }
      } catch (cancellation: CancellationException) {
        pendingAppRefresh.restore(request)
        if (previewsAlreadyInvalidated && pendingAppFullPreviewRevision == null) {
          pendingAppFullPreviewRevision = previewCacheRevision()
        }
        appsDirty = true
        continueQueuedWork = false
        _apps.update { it.copy(loading = false) }
        throw cancellation
      } catch (failure: Exception) {
        continueQueuedWork = pendingAppRefresh.isPending
        pendingAppRefresh.add()
        appsDirty = true
        _apps.update { it.copy(loading = false, error = failure.message.orEmpty()) }
      } finally {
        scanJob = null
        appsDirty = appsDirty || pendingAppRefresh.isPending
        if (continueQueuedWork && (appsDirty || requestedLocale != locale) && visiblePage() in 0..1) scanApps()
      }
    }
  }

  fun close() {
    packageObserver.close()
    overlayObserver.close()
    launcherApps?.unregisterCallback(packageCallback)
    previews.clear()
  }
}
