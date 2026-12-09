package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal data class LauncherIconDimmingChoice(
  val enabled: Boolean = false,
  val brightnessPercent: Int = LauncherIconDimmingPreferences.DEFAULT_BRIGHTNESS,
  val dimLabelsAndBadges: Boolean = false,
) {
  val normalizedPercent: Int
    get() = brightnessPercent.coerceIn(
      LauncherIconDimmingPreferences.MIN_BRIGHTNESS,
      LauncherIconDimmingPreferences.MAX_BRIGHTNESS,
    )

  /** Converts 50..95 brightness percentage into linear alpha/scale byte (128..242). */
  val brightnessByte: Int
    get() = (normalizedPercent * LauncherIconDimmingPreferences.MAX_BRIGHTNESS_BYTE / 100f)
      .roundToInt()
      .coerceIn(
        LauncherIconDimmingPreferences.MIN_BRIGHTNESS_BYTE,
        LauncherIconDimmingPreferences.MAX_BRIGHTNESS_BYTE - 1,
      )
}

internal object LauncherIconDimmingPreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY_ENABLED = "launcher_icon_dimming_enabled"
  const val KEY_LABELS_AND_BADGES = "launcher_label_badge_dimming"
  const val KEY_BRIGHTNESS = "launcher_icon_dimming_brightness"
  const val MIN_BRIGHTNESS = 50
  const val MAX_BRIGHTNESS = 95
  const val DEFAULT_BRIGHTNESS = 80
  const val MIN_BRIGHTNESS_BYTE = 128
  const val MAX_BRIGHTNESS_BYTE = 255

  fun affects(key: String?): Boolean = key == null || key == KEY_ENABLED || key == KEY_BRIGHTNESS || key == KEY_LABELS_AND_BADGES

  fun readChoice(preferences: SharedPreferences?): LauncherIconDimmingChoice {
    val enabled = preferences?.getBoolean(KEY_ENABLED, false) ?: false
    val rawBrightness = preferences?.getInt(KEY_BRIGHTNESS, DEFAULT_BRIGHTNESS) ?: DEFAULT_BRIGHTNESS
    return LauncherIconDimmingChoice(
      enabled = enabled,
      dimLabelsAndBadges = preferences?.getBoolean(KEY_LABELS_AND_BADGES, false) ?: false,
      brightnessPercent = rawBrightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS),
    )
  }

  suspend fun read(service: XposedService): LauncherIconDimmingChoice = withContext(Dispatchers.IO) {
    readChoice(remote(service))
  }

  suspend fun save(service: XposedService, choice: LauncherIconDimmingChoice) = withContext(Dispatchers.IO) {
    val normalized = choice.normalizedPercent
    check(
      remote(service).edit()
        .putBoolean(KEY_LABELS_AND_BADGES, choice.dimLabelsAndBadges)
        .putBoolean(KEY_ENABLED, choice.enabled)
        .putInt(KEY_BRIGHTNESS, normalized)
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
