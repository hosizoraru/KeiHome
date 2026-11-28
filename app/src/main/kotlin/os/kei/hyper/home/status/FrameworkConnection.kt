package os.kei.hyper.home.status

import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object FrameworkConnection : XposedServiceHelper.OnServiceListener {
  private val lock = Any()
  private val live = mutableListOf<XposedService>()
  private val dead = Collections.newSetFromMap(WeakHashMap<XposedService, Boolean>())
  private val mutableService = MutableStateFlow<XposedService?>(null)
  val service = mutableService.asStateFlow()

  override fun onServiceBind(service: XposedService) {
    synchronized(lock) {
      if (service in dead) return
      live.removeAll { it === service }
      live.add(service)
      mutableService.value = service
    }
  }

  override fun onServiceDied(service: XposedService) {
    synchronized(lock) {
      dead.add(service)
      live.removeAll { it === service }
      if (mutableService.value === service) mutableService.value = live.lastOrNull()
    }
  }
}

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
)

internal data class FrameworkTarget(val state: HookedTarget.State, val loadedVersionCode: Long)

internal fun XposedService.readFrameworkSnapshot(): FrameworkSnapshot {
  val targets = runningTargets
  val target = targets.firstOrNull {
    it.uid == android.os.Process.SYSTEM_UID &&
      (it.processName == "system_server" || it.processName == "system")
  }
  val user = android.os.Process.myUid() / 100_000
  val launcherTarget = targets.firstOrNull {
    // A launcher subprocess or another user's launcher does not report this user's visible launcher.
    it.processName == "com.miui.home" && it.uid / 100_000 == user
  }
  val systemUiTarget = targets.firstOrNull {
    it.processName == "com.android.systemui" && it.uid / 100_000 == user
  }
  val currentScope = scope
  return FrameworkSnapshot(
    name = frameworkName,
    apiVersion = apiVersion,
    systemInScope = "system" in currentScope,
    target = target?.let { FrameworkTarget(it.state, it.loadedVersionCode) },
    launcherTarget = launcherTarget?.let { FrameworkTarget(it.state, it.loadedVersionCode) },
    // libxposed service 102 exposes these separately from the service API level.
    // Let a service read failure invalidate the snapshot instead of retaining stale identity.
    frameworkVersion = frameworkVersion.trim().takeIf { it.isNotEmpty() },
    frameworkVersionCode = frameworkVersionCode.takeIf { it >= 0 },
    themesInScope = "com.android.thememanager" in currentScope,
    systemUiInScope = "com.android.systemui" in currentScope,
    systemUiTarget = systemUiTarget?.let { FrameworkTarget(it.state, it.loadedVersionCode) },
    grantedScope = currentScope.toSet(),
    frameworkProperties = frameworkProperties,
  )
}
