package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object WallpaperPresetPreferences {
  const val GROUP = "wallpaper_presets"
  private const val LIGHT = "light"
  private const val DARK = "dark"
  private const val LIGHT_MEDIA = "light_media"
  private const val DARK_MEDIA = "dark_media"

  fun read(prefs: SharedPreferences): WallpaperPresetChoices = prefs.all.let { values ->
    WallpaperPresetChoices(
      light = readBinding(values, LIGHT, LIGHT_MEDIA),
      dark = readBinding(values, DARK, DARK_MEDIA),
    )
  }

  suspend fun read(service: XposedService): WallpaperPresetChoices = withContext(Dispatchers.IO) {
    read(service.getRemotePreferences(GROUP))
  }

  suspend fun save(service: XposedService, dark: Boolean, binding: WallpaperPresetBinding?) =
    withContext(Dispatchers.IO) {
      val editor = service.getRemotePreferences(GROUP).edit()
      val key = if (dark) DARK else LIGHT
      val mediaKey = if (dark) DARK_MEDIA else LIGHT_MEDIA
      if (binding == null) {
        editor.remove(key)
        editor.remove(mediaKey)
      } else {
        editor.putString(key, binding.key)
        if (binding.mediaKey == null) editor.remove(mediaKey)
        else editor.putString(mediaKey, binding.mediaKey)
      }
      check(editor.commit()) { "Remote wallpaper preset save is unconfirmed" }
    }

  private fun readBinding(
    values: Map<String, *>,
    keyName: String,
    mediaKeyName: String,
  ): WallpaperPresetBinding? {
    val key = (values[keyName] as? String)?.takeIf { it.isNotBlank() } ?: return null
    val mediaKey = (values[mediaKeyName] as? String)?.takeIf { it.isNotBlank() }
    return WallpaperPresetBinding(key = key, mediaKey = mediaKey)
  }
}
