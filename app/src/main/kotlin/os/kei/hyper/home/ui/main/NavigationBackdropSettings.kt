package os.kei.hyper.home.ui.main

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Process
import android.os.UserManager
import io.github.libxposed.service.HookedTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.data.NavigationBackdropChoice
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.LibxposedOptionalScopeClient
import os.kei.hyper.home.status.NavigationBackdropInbox
import os.kei.hyper.home.status.OptionalScopeController
import os.kei.hyper.home.status.OptionalScopeUiState
import os.kei.hyper.home.status.effectiveTargetState

internal data class NavigationBackdropApp(
  val packageName: String,
  val label: String,
  val systemApp: Boolean = false,
  val artwork: InstalledIconCapability? = null,
)
internal data class NavigationBackdropUiState(
  val choice: NavigationBackdropChoice? = null,
  val apps: List<NavigationBackdropApp> = emptyList(),
  val loading: Boolean = true,
  val saving: Boolean = false,
  val unavailable: Boolean = false,
  val failed: Boolean = false,
  val bilibiliInScope: Boolean? = null,
  val bilibiliScope: OptionalScopeUiState = OptionalScopeUiState(),
  val bilibiliTargetState: HookedTarget.State? = null,
)

internal class NavigationBackdropSettings(
  private val context: Context,
  private val scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onScopeChanged: suspend () -> Unit = {},
) {
  private val mutable = MutableStateFlow(NavigationBackdropUiState())
  val state = mutable.asStateFlow()
  private val mutex = Mutex()
  private val bilibiliScope = OptionalScopeController(
    packageName = BILIBILI_PACKAGE,
    owner = scope,
    onReconciled = { onScopeChanged() },
  )
  private var loadedApps: List<NavigationBackdropApp>? = null
  private var loadedLocale: String? = null
  private var loadedRevision = -1

  init {
    scope.launch {
      bilibiliScope.state.collect { scopeState ->
        mutable.update { current ->
          current.copy(
            bilibiliInScope = if (scopeState.connected) scopeState.granted else null,
            bilibiliScope = scopeState,
          )
        }
      }
    }
  }

  fun reset() {
    bilibiliScope.connect(null)
    mutable.value = NavigationBackdropUiState()
  }

  fun onResumed() {
    bilibiliScope.onResumed()
  }

  fun requestBilibiliScope() {
    val service = FrameworkConnection.service.value ?: return
    val current = mutable.value
    if (!inScope() || current.loading || current.saving || current.bilibiliScope.busy) return
    bilibiliScope.ensureConnected(service) { LibxposedOptionalScopeClient(context, service) }
    if (bilibiliScope.state.value.granted == null && current.bilibiliInScope == false) {
      bilibiliScope.beginRead(service)?.let { bilibiliScope.observeGranted(service, it, false) }
    }
    bilibiliScope.request()
  }

  fun removeBilibiliScope() {
    val service = FrameworkConnection.service.value ?: return
    val current = mutable.value
    if (!inScope() || current.loading || current.saving || current.choice?.bilibiliArtwork == true) return
    if (current.bilibiliScope.busy || current.bilibiliInScope != true) return
    scope.launch {
      mutex.withLock {
        if (FrameworkConnection.service.value !== service || !inScope()) return@withLock
        if (mutable.value.choice?.bilibiliArtwork == true) return@withLock
        bilibiliScope.ensureConnected(service) { LibxposedOptionalScopeClient(context, service) }
        bilibiliScope.removeAndWait()
      }
    }
  }

  suspend fun read(includeApps: Boolean = false, refreshApps: Boolean = false, revision: Int = 0) = mutex.withLock {
    val service = FrameworkConnection.service.value
    if (service == null || !inScope()) {
      bilibiliScope.connect(null)
      mutable.value = NavigationBackdropUiState(loading = false, unavailable = true)
      return@withLock
    }
    bilibiliScope.ensureConnected(service) { LibxposedOptionalScopeClient(context, service) }
    val scopeRead = bilibiliScope.beginRead(service)
    mutable.update { it.copy(loading = true) }
    try {
      val choice = NavigationBackdropPreferences.read(service)
      val (bilibiliInScope, bilibiliTargetState) = withContext(Dispatchers.IO) {
        val inScopeFlag = runCatching { BILIBILI_PACKAGE in service.scope }.getOrNull()
        val targetState = runCatching {
          val user = Process.myUid() / 100_000
          service.runningTargets.firstOrNull { entry ->
            entry.processName == BILIBILI_PACKAGE && entry.uid / 100_000 == user
          }?.let { entry ->
            effectiveTargetState(entry.state, entry.loadedVersionCode) ?: entry.state
          }
        }.getOrNull()
        inScopeFlag to targetState
      }
      val apps = withContext(Dispatchers.IO) {
        NavigationBackdropInbox.read(context)
        val locale = context.resources.configuration.locales.toLanguageTags()
        if (refreshApps || loadedLocale != locale || loadedRevision != revision) loadedApps = null
        if (includeApps) loadedApps ?: loadApps().also {
          loadedApps = it
          loadedLocale = locale
          loadedRevision = revision
        } else loadedApps.orEmpty()
      }
      if (FrameworkConnection.service.value === service) {
        if (scopeRead != null && bilibiliInScope != null) {
          bilibiliScope.observeGranted(service, scopeRead, bilibiliInScope)
        }
        val scopeState = bilibiliScope.state.value
        mutable.value = NavigationBackdropUiState(
          choice = choice,
          apps = apps,
          loading = false,
          bilibiliInScope = scopeState.granted ?: bilibiliInScope,
          bilibiliScope = scopeState,
          bilibiliTargetState = bilibiliTargetState,
        )
      }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: Exception) {
      if (FrameworkConnection.service.value === service)
        mutable.update { it.copy(loading = false, failed = true) }
    }
  }

  fun enabled(value: Boolean) = save { it.copy(enabled = value) }
  fun glassHandle(value: Boolean) = save { it.copy(glassHandle = value) }
  fun hideHandleOnLauncher(value: Boolean) = save { it.copy(hideHandleOnLauncher = value) }
  fun bilibiliArtwork(value: Boolean) = save { it.copy(bilibiliArtwork = value) }

  fun toggle(packageName: String) = save {
    if (packageName == BILIBILI_PACKAGE && it.bilibiliArtwork) it
    else it.copy(packages = if (packageName in it.packages) it.packages - packageName else it.packages + packageName)
  }

  private fun save(change: (NavigationBackdropChoice) -> NavigationBackdropChoice) {
    val service = FrameworkConnection.service.value ?: return
    val current = mutable.value
    if (!inScope() || current.loading || current.saving || current.choice == null) return
    val choice = change(current.choice).copy(userId = Process.myUid() / 100_000)
    if (choice == current.choice || choice.selectedPackages.size > NavigationBackdropPreferences.MAX_PACKAGES) return
    val enablingArtwork = choice.bilibiliArtwork && !current.choice.bilibiliArtwork
    if (enablingArtwork && current.bilibiliInScope != true) return
    val backend = NavigationBackdropInbox.status.value
    val disablingArtwork = !choice.bilibiliArtwork && current.choice.bilibiliArtwork
    if ((enablingArtwork || disablingArtwork) && current.bilibiliScope.busy) return
    val handleAppearanceOnly =
      (choice.glassHandle != current.choice.glassHandle ||
        choice.hideHandleOnLauncher != current.choice.hideHandleOnLauncher) &&
        choice.enabled == current.choice.enabled &&
        choice.packages == current.choice.packages &&
        choice.bilibiliArtwork == current.choice.bilibiliArtwork
    if (!handleAppearanceOnly && !disablingArtwork && (choice.enabled || enablingArtwork) &&
      (backend?.available != true || backend.version != BuildConfig.VERSION_CODE.toLong())) return
    mutable.update { it.copy(saving = true) }
    scope.launch {
      mutex.withLock {
        if (FrameworkConnection.service.value !== service || !inScope()) {
          if (FrameworkConnection.service.value === service)
            mutable.update { it.copy(saving = false, unavailable = true) }
          return@withLock
        }
        try {
          if (enablingArtwork && !withContext(Dispatchers.IO) { BILIBILI_PACKAGE in service.scope }) {
            if (FrameworkConnection.service.value === service) {
              bilibiliScope.beginRead(service)?.let { bilibiliScope.observeGranted(service, it, false) }
              mutable.update { it.copy(saving = false, bilibiliInScope = false) }
            }
            return@withLock
          }
          NavigationBackdropPreferences.save(service, choice)
          val confirmed = NavigationBackdropPreferences.read(service)
          check(confirmed == choice)
          if (FrameworkConnection.service.value === service)
            mutable.update { it.copy(choice = confirmed, failed = false) }
          if (disablingArtwork && FrameworkConnection.service.value === service) {
            bilibiliScope.ensureConnected(service) { LibxposedOptionalScopeClient(context, service) }
            bilibiliScope.removeAndWait()
          }
          if (FrameworkConnection.service.value === service)
            mutable.update { it.copy(saving = false) }
        } catch (cancelled: CancellationException) {
          if (FrameworkConnection.service.value === service)
            mutable.update { it.copy(saving = false) }
          throw cancelled
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service)
            mutable.update { it.copy(choice = null, saving = false, failed = true) }
        }
      }
    }
  }

  private suspend fun loadApps(): List<NavigationBackdropApp> {
    val caller = currentCoroutineContext()
    val pm = context.packageManager
    val serial = context.getSystemService(UserManager::class.java)
      ?.getSerialNumberForUser(Process.myUserHandle()) ?: -1L
    val home = pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
      ?.activityInfo?.packageName
    val packages = pm.getInstalledPackages(PackageManager.PackageInfoFlags.of(0)).associateBy { it.packageName }
    return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
      .asSequence()
      .filter { resolve ->
        val app = resolve.activityInfo?.applicationInfo ?: return@filter false
        app.uid % 100_000 >= 10_000 && app.packageName != home &&
          app.packageName != BuildConfig.APPLICATION_ID && app.packageName != "com.android.systemui"
      }
      .distinctBy { it.activityInfo.packageName }
      .mapNotNull { resolve ->
        caller.ensureActive()
        val activity = resolve.activityInfo
        val app = activity.applicationInfo
        val info = packages[app.packageName] ?: return@mapNotNull null
        val label = resolve.loadLabel(pm).toString()
        val system = app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        val icon = activity.iconResource
        NavigationBackdropApp(app.packageName, label, system, InstalledIconCapability(
          label, app.packageName, serial, true, IconCapabilityStatus.UNKNOWN, IconCapabilityStatus.UNKNOWN,
          versionCode = info.longVersionCode, iconResourceIds = if (icon != 0) setOf(icon) else emptySet(),
          systemApp = system, updatedAt = info.lastUpdateTime, componentName = activity.name))
      }.toList()
  }
}
