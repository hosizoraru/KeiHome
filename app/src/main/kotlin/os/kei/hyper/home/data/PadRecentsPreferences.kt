package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@androidx.compose.runtime.Immutable
internal data class PadRecentsChoice(
  val enabled: Boolean = false,
) {
  val options: Int get() = PadRecentsOptions.encode(this)
}

/** Packed command 20 word: bit0 = enabled; bits 1..31 must be zero. */
internal object PadRecentsOptions {
  const val ENABLED_BIT = 1
  private const val MAX_MASK = ENABLED_BIT

  fun encode(choice: PadRecentsChoice): Int = if (choice.enabled) ENABLED_BIT else 0

  fun isValid(options: Int): Boolean = (options and MAX_MASK.inv()) == 0
}

internal object PadRecentsPreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY = "pad_recents_enabled"

  fun isPreferenceKey(key: String?): Boolean = key == null || key == KEY

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Boolean>()

  fun readChoice(preferences: SharedPreferences?): PadRecentsChoice {
    val values = preferences?.all.orEmpty()
    return PadRecentsChoice(enabled = values[KEY] as? Boolean ?: false)
  }

  suspend fun read(service: XposedService): PadRecentsChoice =
    withContext(Dispatchers.IO) { readConfirmed(remote(service)) }

  internal suspend fun readConfirmed(preferences: SharedPreferences): PadRecentsChoice =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        check(!unconfirmed.containsKey(preferences)) { "Remote save is unconfirmed" }
        readChoice(preferences)
      }
    }

  suspend fun save(service: XposedService, choice: PadRecentsChoice) =
    withContext(Dispatchers.IO) { save(remote(service), choice) }

  internal suspend fun save(preferences: SharedPreferences, choice: PadRecentsChoice) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        unconfirmed[preferences] = true
        check(
          preferences.edit()
            .putBoolean(KEY, choice.enabled)
            .commit(),
        ) { "Remote save is unconfirmed" }
        unconfirmed.remove(preferences)
        Unit
      }
    }

  private fun remote(service: XposedService): SharedPreferences {
    if (service.apiVersion < 102 || service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L)
      throw UnsupportedOperationException("Framework remote preferences unavailable")
    return service.getRemotePreferences(GROUP)
  }
}
