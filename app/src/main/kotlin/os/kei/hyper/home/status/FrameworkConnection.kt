package os.kei.hyper.home.status

import android.os.Process
import androidx.compose.runtime.Immutable
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.data.SUPPORTED_LAUNCHER_PACKAGES
import os.kei.hyper.home.data.SupportedLaunchers
import os.kei.hyper.home.xposed.ownsReloadableJava

internal data class ServiceBindingRecord(
  val service: XposedService,
  val generation: Long,
  val boundAtWallMs: Long,
)

internal object FrameworkConnection : XposedServiceHelper.OnServiceListener {
  private val lock = Any()
  private val live = mutableListOf<XposedService>()
  private val dead = Collections.newSetFromMap(WeakHashMap<XposedService, Boolean>())
  private val records = WeakHashMap<XposedService, ServiceBindingRecord>()
  private var nextGeneration = 0L
  private val mutableService = MutableStateFlow<XposedService?>(null)
  private val mutableBinding = MutableStateFlow<ServiceBindingRecord?>(null)
  val service = mutableService.asStateFlow()
  val binding = mutableBinding.asStateFlow()

  fun bindingOf(service: XposedService): ServiceBindingRecord? = synchronized(lock) { records[service] }

  override fun onServiceBind(service: XposedService) {
    synchronized(lock) {
      if (service in dead) return
      live.removeAll { it === service }
      live.add(service)
      val record = ServiceBindingRecord(service, ++nextGeneration, System.currentTimeMillis())
      records[service] = record
      mutableBinding.value = record
      mutableService.value = service
    }
  }

  override fun onServiceDied(service: XposedService) {
    synchronized(lock) {
      dead.add(service)
      live.removeAll { it === service }
      records.remove(service)
      if (mutableService.value === service) {
        val fallback = live.lastOrNull()
        mutableBinding.value = fallback?.let { records[it] }
        mutableService.value = fallback
      }
    }
  }
}

@Immutable
internal data class PendingFrameworkTarget(
  val processName: String,
  val pid: Int,
  val state: HookedTarget.State,
  val loadedVersionCode: Long,
  val activeJavaOwner: Boolean,
)

@Immutable
internal data class FrameworkSnapshot(
  val name: String,
  val apiVersion: Int,
  val systemInScope: Boolean,
  val target: FrameworkTarget?,
  val launcherTarget: FrameworkTarget?,
  val frameworkVersion: String? = null,
  val frameworkVersionCode: Long? = null,
  val themesInScope: Boolean = false,
  val systemUiInScope: Boolean = false,
  val systemUiTarget: FrameworkTarget? = null,
  val grantedScope: Set<String> = emptySet(),
  val frameworkProperties: Long = 0,
  val pendingTargets: List<PendingFrameworkTarget> = emptyList(),
  val bilibiliPending: Boolean = false,
  val activeLauncherPackage: String? = null,
  val openMiuiHomeActive: Boolean = false,
) {
  val launcherInScope: Boolean get() = systemInScope && when (val active = activeLauncherPackage) {
    null -> SUPPORTED_LAUNCHER_PACKAGES.any { it in grantedScope }
    else -> active in grantedScope
  }
}

internal data class FrameworkTarget(val state: HookedTarget.State, val loadedVersionCode: Long)

internal fun effectiveTargetState(
  state: HookedTarget.State?,
  loadedVersionCode: Long?,
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): HookedTarget.State? = when {
  state != HookedTarget.State.UP_TO_DATE -> state
  loadedVersionCode == null -> null
  loadedVersionCode != installedVersion -> HookedTarget.State.STALE
  else -> state
}

private fun pendingTargetSortOrder(state: HookedTarget.State): Int = when (state) {
  HookedTarget.State.FAILED -> 0
  HookedTarget.State.STALE -> 1
  HookedTarget.State.RELOADING -> 2
  HookedTarget.State.UP_TO_DATE -> 3
}

internal fun pendingCoreTarget(
  processName: String,
  pid: Int,
  uid: Int,
  userId: Int,
  state: HookedTarget.State,
  loadedVersionCode: Long,
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): PendingFrameworkTarget? {
  if (uid != Process.SYSTEM_UID && uid / 100_000 != userId) return null
  if (SupportedLaunchers.isSupported(processName) && uid / 100_000 == userId) return null
  if (processName.substringBefore(':') == BILIBILI_PACKAGE) return null
  if (!ownsReloadableJava(processName, uid)) return null
  val effective = effectiveTargetState(state, loadedVersionCode, installedVersion) ?: state
  if (effective == HookedTarget.State.UP_TO_DATE) return null
  return PendingFrameworkTarget(
    processName = processName,
    pid = pid,
    state = effective,
    loadedVersionCode = loadedVersionCode,
    activeJavaOwner = true,
  )
}

internal fun isBilibiliTargetPending(
  processName: String,
  uid: Int,
  userId: Int,
  state: HookedTarget.State,
  loadedVersionCode: Long,
  installedVersion: Long = BuildConfig.VERSION_CODE.toLong(),
): Boolean {
  if (uid / 100_000 != userId) return false
  if (processName.substringBefore(':') != BILIBILI_PACKAGE) return false
  val effective = effectiveTargetState(state, loadedVersionCode, installedVersion) ?: state
  return effective != HookedTarget.State.UP_TO_DATE
}

internal fun XposedService.readFrameworkSnapshot(
  activeLauncherPackage: String? = null,
  openMiuiHomeActive: Boolean = false,
): FrameworkSnapshot =
  readFrameworkSnapshot(openMiuiHomeActive = openMiuiHomeActive) { activeLauncherPackage }

internal fun XposedService.readFrameworkSnapshot(
  openMiuiHomeActive: Boolean = false,
  resolveActiveLauncher: (Set<String>) -> String?,
): FrameworkSnapshot {
  val currentScope = scope.toSet()
  val activeLauncher = resolveActiveLauncher(currentScope)
  val targets = runningTargets
  val target = targets.firstOrNull {
    it.uid == Process.SYSTEM_UID &&
      (it.processName == "system_server" || it.processName == "system")
  }
  val user by lazy(LazyThreadSafetyMode.NONE) { Process.myUid() / 100_000 }
  val launcherTargets = targets.filter {
    SupportedLaunchers.isSupported(it.processName) && it.uid / 100_000 == user
  }
  val launcherTarget = if (activeLauncher != null) {
    launcherTargets.firstOrNull { it.processName == activeLauncher }
  } else {
    launcherTargets.firstOrNull()
  }
  val systemUiTarget = targets.firstOrNull {
    it.processName == "com.android.systemui" && it.uid / 100_000 == user
  }
  val installedVersion = BuildConfig.VERSION_CODE.toLong()
  val pendingTargets = targets.mapNotNull { entry ->
    pendingCoreTarget(
      processName = entry.processName,
      pid = entry.pid,
      uid = entry.uid,
      userId = user,
      state = entry.state,
      loadedVersionCode = entry.loadedVersionCode,
      installedVersion = installedVersion,
    )
  }.sortedWith(
    compareBy<PendingFrameworkTarget> { pendingTargetSortOrder(it.state) }
      .thenBy { it.processName }
      .thenBy { it.pid },
  )
  val bilibiliPending = targets.any { entry ->
    isBilibiliTargetPending(
      processName = entry.processName,
      uid = entry.uid,
      userId = user,
      state = entry.state,
      loadedVersionCode = entry.loadedVersionCode,
      installedVersion = installedVersion,
    )
  }
  return FrameworkSnapshot(
    name = frameworkName,
    apiVersion = apiVersion,
    systemInScope = "system" in currentScope,
    target = target?.let { FrameworkTarget(it.state, it.loadedVersionCode) },
    activeLauncherPackage = activeLauncher,
    launcherTarget = launcherTarget?.let { FrameworkTarget(it.state, it.loadedVersionCode) },
    // libxposed service 102 exposes these separately from the service API level.
    // Let a service read failure invalidate the snapshot instead of retaining stale identity.
    frameworkVersion = frameworkVersion.trim().takeIf { it.isNotEmpty() },
    frameworkVersionCode = frameworkVersionCode.takeIf { it >= 0 },
    themesInScope = "com.android.thememanager" in currentScope,
    systemUiInScope = "com.android.systemui" in currentScope,
    systemUiTarget = systemUiTarget?.let { FrameworkTarget(it.state, it.loadedVersionCode) },
    grantedScope = currentScope,
    frameworkProperties = frameworkProperties,
    pendingTargets = pendingTargets,
    bilibiliPending = bilibiliPending,
    openMiuiHomeActive = openMiuiHomeActive,
  )
}
