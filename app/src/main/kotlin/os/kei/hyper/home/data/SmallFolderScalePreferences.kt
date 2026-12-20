package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@androidx.compose.runtime.Immutable
internal data class SmallFolderScaleChoice(
  val scalePercent: Int = SmallFolderScaleOptions.DEFAULT_PCT,
) {
  init {
    require(SmallFolderScaleOptions.isValid(scalePercent))
  }
}

internal object SmallFolderScaleOptions {
  const val MIN_PCT = 85
  const val DEFAULT_PCT = 100
  const val MAX_PCT = 115
  val PRESETS: List<Int> = listOf(85, 90, 95, 100, 105, 110, 115)

  fun isValid(pct: Int): Boolean = pct in MIN_PCT..MAX_PCT
}

internal object SmallFolderScalePreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY = "small_folder_scale_pct"

  fun isPreferenceKey(key: String?): Boolean = key == null || key == KEY

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Boolean>()

  fun readChoice(preferences: SharedPreferences?): SmallFolderScaleChoice {
    val raw = (preferences?.all?.get(KEY) as? Int)?.takeIf(SmallFolderScaleOptions::isValid)
      ?: SmallFolderScaleOptions.DEFAULT_PCT
    return SmallFolderScaleChoice(raw)
  }

  suspend fun read(service: XposedService): SmallFolderScaleChoice =
    withContext(Dispatchers.IO) { readConfirmed(remote(service)) }

  internal suspend fun readConfirmed(preferences: SharedPreferences): SmallFolderScaleChoice =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        check(!unconfirmed.containsKey(preferences)) { "Remote save is unconfirmed" }
        readChoice(preferences)
      }
    }

  suspend fun save(service: XposedService, choice: SmallFolderScaleChoice) =
    withContext(Dispatchers.IO) { save(remote(service), choice) }

  internal suspend fun save(preferences: SharedPreferences, choice: SmallFolderScaleChoice) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        unconfirmed[preferences] = true
        check(preferences.edit().putInt(KEY, choice.scalePercent).commit()) {
          "Remote save is unconfirmed"
        }
        unconfirmed.remove(preferences)
        Unit
      }
    }

  private fun remote(service: XposedService): SharedPreferences {
    if (service.apiVersion < 102 || service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L) {
      throw UnsupportedOperationException("Framework remote preferences unavailable")
    }
    return service.getRemotePreferences(GROUP)
  }
}
