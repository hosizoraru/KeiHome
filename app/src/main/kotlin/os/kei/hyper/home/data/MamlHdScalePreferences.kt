package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@androidx.compose.runtime.Immutable
internal enum class MamlHdScaleMode(val wireValue: Int) {
  SYSTEM(0),
  HD_1_5X(1),
  ULTRA_2X(2),
  RAW(3);

  companion object {
    fun fromWire(value: Int): MamlHdScaleMode = entries.firstOrNull { it.wireValue == value } ?: SYSTEM
  }
}

@androidx.compose.runtime.Immutable
internal data class MamlHdScaleChoice(
  val mode: MamlHdScaleMode = MamlHdScaleMode.SYSTEM,
) {
  val wireValue: Int get() = mode.wireValue
}

internal object MamlHdScaleOptions {
  fun isValid(mode: Int): Boolean = mode in 0..3
}

internal object MamlHdScalePreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY = "maml_hd_scale_mode"

  fun isPreferenceKey(key: String?): Boolean = key == null || key == KEY

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Boolean>()

  fun readChoice(preferences: SharedPreferences?): MamlHdScaleChoice {
    val raw = (preferences?.all?.get(KEY) as? Int)?.takeIf(MamlHdScaleOptions::isValid) ?: 0
    return MamlHdScaleChoice(MamlHdScaleMode.fromWire(raw))
  }

  suspend fun read(service: XposedService): MamlHdScaleChoice =
    withContext(Dispatchers.IO) { readConfirmed(remote(service)) }

  internal suspend fun readConfirmed(preferences: SharedPreferences): MamlHdScaleChoice =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        check(!unconfirmed.containsKey(preferences)) { "Remote save is unconfirmed" }
        readChoice(preferences)
      }
    }

  suspend fun save(service: XposedService, choice: MamlHdScaleChoice) =
    withContext(Dispatchers.IO) { save(remote(service), choice) }

  internal suspend fun save(preferences: SharedPreferences, choice: MamlHdScaleChoice) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        unconfirmed[preferences] = true
        check(preferences.edit().putInt(KEY, choice.wireValue).commit()) {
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
