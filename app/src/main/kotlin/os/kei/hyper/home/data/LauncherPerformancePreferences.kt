package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Opt-in native HyperOS 4 launcher performance toggles. Every toggle defaults to off. */
internal data class LauncherPerformanceChoice(
  val mamlZipShare: Boolean = false,
  val mamlZipRelease: Boolean = false,
  val bgThreadPriority: Boolean = false,
)

internal object LauncherPerformancePreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY_MAML_ZIP_SHARE = "launcher_perf_maml_zip_share"
  const val KEY_MAML_ZIP_RELEASE = "launcher_perf_maml_zip_release"
  const val KEY_BG_THREAD_PRIORITY = "launcher_perf_bg_thread_priority"

  fun affects(key: String?): Boolean =
    key == null || key == KEY_MAML_ZIP_SHARE || key == KEY_MAML_ZIP_RELEASE ||
      key == KEY_BG_THREAD_PRIORITY

  fun readChoice(preferences: SharedPreferences?): LauncherPerformanceChoice = LauncherPerformanceChoice(
    mamlZipShare = preferences?.getBoolean(KEY_MAML_ZIP_SHARE, false) ?: false,
    mamlZipRelease = preferences?.getBoolean(KEY_MAML_ZIP_RELEASE, false) ?: false,
    bgThreadPriority = preferences?.getBoolean(KEY_BG_THREAD_PRIORITY, false) ?: false,
  )

  suspend fun read(service: XposedService): LauncherPerformanceChoice = withContext(Dispatchers.IO) {
    readChoice(remote(service))
  }

  suspend fun save(service: XposedService, choice: LauncherPerformanceChoice) = withContext(Dispatchers.IO) {
    check(
      remote(service).edit()
        .putBoolean(KEY_MAML_ZIP_SHARE, choice.mamlZipShare)
        .putBoolean(KEY_MAML_ZIP_RELEASE, choice.mamlZipRelease)
        .putBoolean(KEY_BG_THREAD_PRIORITY, choice.bgThreadPriority)
        .commit(),
    ) { "Remote save is unconfirmed" }
  }

  private fun remote(service: XposedService): SharedPreferences {
    if (service.apiVersion < 102 || service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L) {
      throw UnsupportedOperationException("Framework remote preferences unavailable")
    }
    return service.getRemotePreferences(GROUP)
  }
}
