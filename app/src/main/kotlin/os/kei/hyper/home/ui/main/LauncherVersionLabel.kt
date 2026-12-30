package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.OpenMiuiHomeSupport
import os.kei.hyper.home.data.SupportedLaunchers

private val launcherBuildPattern = Regex("(?<![0-9])[0-9]{3,5}(?![0-9])")
private val shortLauncherVersionPattern = Regex("[0-9]{1,2}(?:\\.[0-9]{1,2}){1,3}")

/** Uses FrameworkHero's last 3..5 digit build token, with a bounded version-only fallback. */
internal fun compactLauncherVersion(versionName: String?, openMiuiHome: Boolean = false): String? {
  val version = versionName?.trim()?.takeIf(String::isNotEmpty) ?: return null
  val build = launcherBuildPattern.findAll(version).lastOrNull()?.value
    ?: version.takeIf { it.matches(shortLauncherVersionPattern) }
    ?: return null
  val prefix = if (openMiuiHome || version.endsWith("-open", ignoreCase = true)) "OpenMiuiHome" else "Home"
  return "$prefix $build"
}

/** Page entry/resume and completed manual refreshes are the only PackageManager triggers. */
@Composable
internal fun rememberLauncherVersionLabel(
  refreshKey: Long?,
  activeLauncherPackage: String? = null,
  openMiuiHomeActive: Boolean? = null,
): State<String?> {
  val context = LocalContext.current.applicationContext
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  return produceState<String?>(null, context, lifecycle, refreshKey, activeLauncherPackage, openMiuiHomeActive) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      value = withContext(Dispatchers.IO) {
        val launcher = activeLauncherPackage
          ?: SupportedLaunchers.resolveActiveSystemLauncher(context)
          ?: return@withContext null
        val version = try {
          context.packageManager.getPackageInfo(launcher, 0).versionName
        } catch (_: Exception) {
          null
        }
        val isOpen = launcher == os.kei.hyper.home.data.MIUI_HOME_PACKAGE &&
          OpenMiuiHomeSupport.isInstalledOpenMiuiHome(context.packageManager)
        compactLauncherVersion(version, openMiuiHome = isOpen)
      }
      awaitCancellation()
    }
  }
}
