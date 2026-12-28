package os.kei.hyper.home.status

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import io.github.libxposed.service.XposedService
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.data.SupportedLaunchers

internal class LibxposedStaticScopeClient(
  private val context: Context,
  private val service: XposedService,
) : StaticScopeClient {
  override val identity: Any get() = service
  private val declared by lazy { readStaticScopeDeclaration(context) }

  fun plan(granted: Set<String>, properties: Long, activeLauncher: String? = null): StaticScopePlan {
    val launchers = declared.filter(SupportedLaunchers::isSupported).associateWith {
      SupportedLaunchers.isInstalledTrustedLauncher(context.packageManager, it)
    }
    val resolvedActive = activeLauncher?.takeIf { launchers[it] == true } ?: SupportedLaunchers.selectActive(
      runCatching { SupportedLaunchers.defaultHome(context.packageManager) }.getOrNull(), launchers::get, granted,
    )
    val visibleDeclared = SupportedLaunchers.filterVisibleScopeTargets(declared, launchers::get, resolvedActive)
    return planStaticScope(visibleDeclared, granted, properties and XposedService.PROP_CAP_SYSTEM != 0L,
      optional = setOf(BILIBILI_PACKAGE), multipleLaunchersInstalled = launchers.values.count { it == true } > 1) { name ->
      if (name in launchers) return@planStaticScope launchers[name]
      try {
        context.packageManager.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0))
          .flags and ApplicationInfo.FLAG_INSTALLED != 0
      } catch (_: PackageManager.NameNotFoundException) {
        false
      } catch (_: Exception) {
        null
      }
    }
  }

  override fun readPlan(): StaticScopePlan = plan(service.scope.toSet(), service.frameworkProperties)

  override fun request(packages: List<String>, callback: ScopeDecision) {
    require(packages.isNotEmpty())
    require(packages.all { it in declared })
    service.requestScope(packages, object : XposedService.OnScopeEventListener {
      override fun onScopeRequestApproved(approved: List<String>) { callback.complete(true, null) }
      override fun onScopeRequestFailed(message: String) { callback.complete(false, message) }
    })
  }
}

internal class LibxposedOptionalScopeClient(
  private val context: Context,
  private val service: XposedService,
) : OptionalScopeClient {
  override val identity: Any get() = service
  private val declared by lazy { readStaticScopeDeclaration(context) }

  override fun isGranted(packageName: String): Boolean = packageName in service.scope

  override fun request(packageName: String, callback: ScopeDecision) {
    require(packageName in declared) { "Optional scope target $packageName is not declared in scope.list" }
    service.requestScope(listOf(packageName), object : XposedService.OnScopeEventListener {
      override fun onScopeRequestApproved(approved: List<String>) { callback.complete(true, null) }
      override fun onScopeRequestFailed(message: String) { callback.complete(false, message) }
    })
  }

  override fun remove(packageName: String) {
    require(packageName in declared) { "Optional scope target $packageName is not declared in scope.list" }
    service.removeScope(listOf(packageName))
  }
}

internal fun readStaticScopeDeclaration(context: Context): List<String> =
  checkNotNull(context.classLoader.getResourceAsStream("META-INF/xposed/scope.list")) {
    "Missing static scope declaration"
  }.bufferedReader().use { reader ->
    reader.lineSequence().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("#") }
      .distinct().toList().also { require(it.isNotEmpty()) }
  }
