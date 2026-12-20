package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@androidx.compose.runtime.Immutable
internal data class DrawerBackgroundChoice(
  val unlockBlur: Boolean = false,
  val blurRadiusDp: Int = 0,
) {
  init {
    require(DrawerBackgroundOptions.isValidRadius(blurRadiusDp))
  }

  val options: Int get() = DrawerBackgroundOptions.encode(this)
}

/**
 * Packed command 22 foreground word:
 * bit 0: unlock real-time blur on Light/Dark background modes and non-high-tier devices.
 * bits 1..7: custom blur radius in dp (0 = system default 60 dp; 10..120 = custom dp).
 */
internal object DrawerBackgroundOptions {
  const val UNLOCK_BLUR_BIT = 1
  const val RADIUS_SHIFT = 1
  const val RADIUS_MASK = 0x7f
  const val MIN_RADIUS_DP = 10
  const val MAX_RADIUS_DP = 120
  private const val MAX_MASK = 0xff
  val RADIUS_PRESETS: List<Int> = listOf(0, 24, 40, 80, 100)

  fun isValidRadius(radiusDp: Int): Boolean =
    radiusDp == 0 || radiusDp in MIN_RADIUS_DP..MAX_RADIUS_DP

  fun encode(choice: DrawerBackgroundChoice): Int =
    (if (choice.unlockBlur) UNLOCK_BLUR_BIT else 0) or
      ((choice.blurRadiusDp and RADIUS_MASK) shl RADIUS_SHIFT)

  fun isValid(options: Int): Boolean {
    if ((options and MAX_MASK.inv()) != 0) return false
    val radius = (options ushr RADIUS_SHIFT) and RADIUS_MASK
    return isValidRadius(radius)
  }

  fun decode(options: Int): DrawerBackgroundChoice? {
    if (!isValid(options)) return null
    return DrawerBackgroundChoice(
      unlockBlur = (options and UNLOCK_BLUR_BIT) != 0,
      blurRadiusDp = (options ushr RADIUS_SHIFT) and RADIUS_MASK,
    )
  }
}

internal object DrawerBackgroundPreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val UNLOCK_BLUR_KEY = "drawer_bg_unlock_blur"
  const val BLUR_RADIUS_KEY = "drawer_bg_blur_radius_dp"

  fun isPreferenceKey(key: String?): Boolean =
    key == null || key == UNLOCK_BLUR_KEY || key == BLUR_RADIUS_KEY

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Boolean>()

  fun readChoice(preferences: SharedPreferences?): DrawerBackgroundChoice {
    val values = preferences?.all.orEmpty()
    val unlock = values[UNLOCK_BLUR_KEY] as? Boolean ?: false
    val radius = (values[BLUR_RADIUS_KEY] as? Int)?.takeIf(DrawerBackgroundOptions::isValidRadius) ?: 0
    return DrawerBackgroundChoice(unlockBlur = unlock, blurRadiusDp = radius)
  }

  suspend fun read(service: XposedService): DrawerBackgroundChoice =
    withContext(Dispatchers.IO) { readConfirmed(remote(service)) }

  internal suspend fun readConfirmed(preferences: SharedPreferences): DrawerBackgroundChoice =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        check(!unconfirmed.containsKey(preferences)) { "Remote save is unconfirmed" }
        readChoice(preferences)
      }
    }

  suspend fun save(service: XposedService, choice: DrawerBackgroundChoice) =
    withContext(Dispatchers.IO) { save(remote(service), choice) }

  internal suspend fun save(preferences: SharedPreferences, choice: DrawerBackgroundChoice) =
    withContext(Dispatchers.IO) {
      mutex.withLock {
        unconfirmed[preferences] = true
        check(
          preferences.edit()
            .putBoolean(UNLOCK_BLUR_KEY, choice.unlockBlur)
            .putInt(BLUR_RADIUS_KEY, choice.blurRadiusDp)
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
