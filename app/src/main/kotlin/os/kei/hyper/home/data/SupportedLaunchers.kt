package os.kei.hyper.home.data

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager

internal const val MIUI_HOME_PACKAGE = "com.miui.home"
internal const val POCO_LAUNCHER_PACKAGE = "com.mi.android.globallauncher"
internal val SUPPORTED_LAUNCHER_PACKAGES: List<String> = listOf(MIUI_HOME_PACKAGE, POCO_LAUNCHER_PACKAGE)

internal object SupportedLaunchers {
  fun isSupported(packageName: String?): Boolean = packageName in SUPPORTED_LAUNCHER_PACKAGES

  fun isSystemApp(info: ApplicationInfo): Boolean =
    info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

  fun installedInfo(pm: PackageManager, name: String): ApplicationInfo? {
    if (!isSupported(name)) return null
    return try {
      pm.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0)).takeIf {
        isSystemApp(it) && it.flags and ApplicationInfo.FLAG_INSTALLED != 0 && it.enabled
      }
    } catch (_: PackageManager.NameNotFoundException) {
      null
    }
  }

  fun isInstalledSystemLauncher(packageManager: PackageManager, packageName: String): Boolean? =
    try {
      installedInfo(packageManager, packageName) != null
    } catch (_: Exception) {
      null
    }

  fun defaultHome(pm: PackageManager): String? =
    pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
      PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

  fun resolveActive(context: Context): String? {
    val pm = context.packageManager
    val home = runCatching { defaultHome(pm) }.getOrNull()
    if (home != null && isInstalledSystemLauncher(pm, home) == true) return home
    return SUPPORTED_LAUNCHER_PACKAGES.firstOrNull { isInstalledSystemLauncher(pm, it) == true }
  }

  fun filterVisibleScopeTargets(declared: List<String>, installed: (String) -> Boolean?): List<String> {
    val states = declared.filter(::isSupported).associateWith(installed)
    return if (true in states.values) declared.filterNot { states[it] == false } else declared
  }
}
