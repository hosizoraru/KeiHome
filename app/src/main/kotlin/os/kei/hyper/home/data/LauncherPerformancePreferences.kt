package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Native HyperOS 4 launcher performance toggles. Only detached MAML ticker parking defaults on. */
internal data class LauncherPerformanceChoice(
  val mamlZipShare: Boolean = false,
  val mamlZipRelease: Boolean = false,
  val bgThreadPriority: Boolean = false,
  val folderBlur: Boolean = false,
  val drawerBlur: Boolean = false,
  val drawerIdle: Boolean = false,
  val carouselIdle: Boolean = false,
  val mamlTickerIdle: Boolean = true,
)

internal object LauncherPerformancePreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY_MAML_ZIP_SHARE = "launcher_perf_maml_zip_share"
  const val KEY_MAML_ZIP_RELEASE = "launcher_perf_maml_zip_release"
  const val KEY_BG_THREAD_PRIORITY = "launcher_perf_bg_thread_priority"
  const val KEY_FOLDER_BLUR = "launcher_perf_folder_blur"
  const val KEY_DRAWER_BLUR = "launcher_perf_drawer_blur"
  const val KEY_DRAWER_IDLE = "launcher_perf_drawer_idle"
  const val KEY_CAROUSEL_IDLE = "launcher_perf_carousel_idle"
  const val KEY_MAML_TICKER_IDLE = "launcher_perf_maml_ticker_idle"

  fun affects(key: String?): Boolean =
    key == null || key == KEY_MAML_ZIP_SHARE || key == KEY_MAML_ZIP_RELEASE ||
      key == KEY_BG_THREAD_PRIORITY || key == KEY_FOLDER_BLUR || key == KEY_DRAWER_BLUR ||
      key == KEY_DRAWER_IDLE || key == KEY_CAROUSEL_IDLE || key == KEY_MAML_TICKER_IDLE

  fun readChoice(preferences: SharedPreferences?): LauncherPerformanceChoice = LauncherPerformanceChoice(
    mamlZipShare = preferences?.getBoolean(KEY_MAML_ZIP_SHARE, false) ?: false,
    mamlZipRelease = preferences?.getBoolean(KEY_MAML_ZIP_RELEASE, false) ?: false,
    bgThreadPriority = preferences?.getBoolean(KEY_BG_THREAD_PRIORITY, false) ?: false,
    folderBlur = preferences?.getBoolean(KEY_FOLDER_BLUR, false) ?: false,
    drawerBlur = preferences?.getBoolean(KEY_DRAWER_BLUR, false) ?: false,
    drawerIdle = preferences?.getBoolean(KEY_DRAWER_IDLE, false) ?: false,
    carouselIdle = preferences?.getBoolean(KEY_CAROUSEL_IDLE, false) ?: false,
    mamlTickerIdle = preferences?.getBoolean(KEY_MAML_TICKER_IDLE, true) ?: true,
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
        .putBoolean(KEY_FOLDER_BLUR, choice.folderBlur)
        .putBoolean(KEY_DRAWER_BLUR, choice.drawerBlur)
        .putBoolean(KEY_DRAWER_IDLE, choice.drawerIdle)
        .putBoolean(KEY_CAROUSEL_IDLE, choice.carouselIdle)
        .putBoolean(KEY_MAML_TICKER_IDLE, choice.mamlTickerIdle)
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
