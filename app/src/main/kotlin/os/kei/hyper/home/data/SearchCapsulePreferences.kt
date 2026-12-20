package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@androidx.compose.runtime.Immutable
internal enum class SearchCapsuleMode(val wireValue: Int) {
  SYSTEM(0),
  GLOBAL_SEARCH(1),
  CUSTOM_APP(2);

  companion object {
    fun fromWire(value: Int): SearchCapsuleMode = entries.firstOrNull { it.wireValue == value } ?: SYSTEM
  }
}

@androidx.compose.runtime.Immutable
internal data class SearchCapsuleChoice(
  val mode: SearchCapsuleMode = SearchCapsuleMode.SYSTEM,
  val targetPackage: String = "",
) {
  /** Only intercept native startGlobalSearchByWindow when an actionable target is configured. */
  val nativeEnabled: Boolean
    get() = when (mode) {
      SearchCapsuleMode.SYSTEM -> false
      SearchCapsuleMode.GLOBAL_SEARCH -> true
      SearchCapsuleMode.CUSTOM_APP -> SearchCapsulePreferences.isValidPackage(targetPackage)
    }
}

internal object SearchCapsulePreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val MODE_KEY = "search_capsule_mode"
  const val PACKAGE_KEY = "search_capsule_package"
  private const val MAX_PACKAGE_LEN = 255

  fun isPreferenceKey(key: String?): Boolean =
    key == null || key == MODE_KEY || key == PACKAGE_KEY

  fun isValidPackage(name: String): Boolean {
    if (name.length !in 1..MAX_PACKAGE_LEN) return false
    var segmentStart = true
    var dots = 0
    for (ch in name) {
      when {
        ch in 'a'..'z' || ch in 'A'..'Z' -> segmentStart = false
        !segmentStart && (ch == '_' || ch in '0'..'9') -> Unit
        !segmentStart && ch == '.' -> {
          segmentStart = true
          dots++
        }
        else -> return false
      }
    }
    return !segmentStart && dots >= 1
  }

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Boolean>()

  fun readChoice(preferences: SharedPreferences?): SearchCapsuleChoice {
    val values = preferences?.all.orEmpty()
    val rawMode = (values[MODE_KEY] as? Int)?.takeIf { it in 0..2 } ?: 0
    val rawPkg = (values[PACKAGE_KEY] as? String)?.trim().orEmpty()
    val validPkg = if (isValidPackage(rawPkg)) rawPkg else ""
    return SearchCapsuleChoice(mode = SearchCapsuleMode.fromWire(rawMode), targetPackage = validPkg)
  }

  suspend fun read(service: XposedService): SearchCapsuleChoice =
    withContext(Dispatchers.IO) { readConfirmed(remote(service)) }

  internal suspend fun readConfirmed(preferences: SharedPreferences): SearchCapsuleChoice =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        check(!unconfirmed.containsKey(preferences)) { "Remote save is unconfirmed" }
        readChoice(preferences)
      }
    }

  suspend fun save(service: XposedService, choice: SearchCapsuleChoice) =
    withContext(Dispatchers.IO) { save(remote(service), choice) }

  internal suspend fun save(preferences: SharedPreferences, choice: SearchCapsuleChoice) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        val cleanPkg = choice.targetPackage.trim().takeIf(::isValidPackage).orEmpty()
        unconfirmed[preferences] = true
        check(
          preferences.edit()
            .putInt(MODE_KEY, choice.mode.wireValue)
            .putString(PACKAGE_KEY, cleanPkg)
            .commit(),
        ) { "Remote save is unconfirmed" }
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
