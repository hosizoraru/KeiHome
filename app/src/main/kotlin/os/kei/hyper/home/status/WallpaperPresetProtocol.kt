package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import os.kei.hyper.home.BuildConfig

internal object WallpaperPresetProtocol {
  const val ACTION = BuildConfig.APPLICATION_ID + ".WALLPAPER_PRESETS"
  const val PERMISSION = WallpaperPreviewProtocol.PERMISSION
  const val SYSTEM_CONFIG = "constant_template_editor_info"
  const val FORCE = "force"
  const val APPLY_NOW = "applyNow"
  const val MAX_IMAGE_BYTES = 72 * 1024
  const val KEY = "key"
  const val KEYS = "keys"
  const val MEDIA_KEYS = "mediaKeys"
  const val LEGACY_KEYS = "legacyKeys"
  const val PREVIEW_TOKENS = "previewTokens"
  const val CURRENT = "current"
  const val CURRENT_ARCHIVABLE = "currentArchivable"
  const val CURRENT_UNSUPPORTED = "currentUnsupported"
  const val ACTIVE_DARK_MODE = "activeDarkMode"
  const val APPLYING = "applying"
  const val APPLYING_KEY = "applyingKey"
  const val LIGHT_STATE = "lightState"
  const val DARK_STATE = "darkState"
  const val LIGHT_STATE_KEY = "lightStateKey"
  const val DARK_STATE_KEY = "darkStateKey"
  const val REVISION = "revision"
  const val IMAGES = "images"

  enum class PresetSyncState {
    IDLE,
    APPLYING,
    SETTLED,
    MISSING,
    AMBIGUOUS,
    APPLY_FAILED,
    ;

    companion object {
      fun fromWire(value: String?): PresetSyncState =
        entries.firstOrNull { it.name == value } ?: IDLE
    }
  }

  data class PresetItem(
    val key: String,
    val mediaKey: String,
    val legacyKey: String?,
    val isCurrent: Boolean,
    val previewToken: String,
  )

  data class Catalog(
    val items: List<PresetItem>,
    val currentKey: String?,
    val currentArchivable: Boolean,
    val currentUnsupported: Boolean,
    val activeDarkMode: Boolean,
    val applying: Boolean,
    val applyingKey: String?,
    val lightState: PresetSyncState,
    val darkState: PresetSyncState,
    val lightStateKey: String?,
    val darkStateKey: String?,
    val revision: Long,
  ) {
    fun stateFor(darkMode: Boolean): PresetSyncState = if (darkMode) darkState else lightState
    fun stateKeyFor(darkMode: Boolean): String? = if (darkMode) darkStateKey else lightStateKey
  }

  data class Preview(val lock: Bitmap?, val home: Bitmap?)

  suspend fun catalog(context: Context, force: Boolean): Catalog? = request(context, force = force)?.let { reply ->
    val keys = reply.getStringArrayList(KEYS) ?: return null
    val mediaKeys = reply.getStringArrayList(MEDIA_KEYS)
    val legacyKeys = reply.getStringArrayList(LEGACY_KEYS)
    val previewTokens = reply.getStringArrayList(PREVIEW_TOKENS)
    val currentKey = reply.getString(CURRENT)
    val revision = reply.getLong(REVISION)
    val count = listOfNotNull(
      keys.size,
      mediaKeys?.size,
      legacyKeys?.size,
      previewTokens?.size,
    ).min()
    val items = (0 until count).map { index ->
      val key = keys[index]
      val mediaKey = mediaKeys?.get(index).orEmpty()
      val legacyKey = legacyKeys?.get(index)?.takeIf { it.isNotBlank() }
      val token = previewTokens?.get(index)?.takeIf { it.isNotBlank() } ?: "$key:$revision"
      PresetItem(
        key = key,
        mediaKey = mediaKey,
        legacyKey = legacyKey,
        isCurrent = key == currentKey,
        previewToken = token,
      )
    }
    Catalog(
      items = items,
      currentKey = currentKey,
      currentArchivable = reply.getBoolean(CURRENT_ARCHIVABLE, true),
      currentUnsupported = reply.getBoolean(CURRENT_UNSUPPORTED, false),
      activeDarkMode = reply.getBoolean(ACTIVE_DARK_MODE, false),
      applying = reply.getBoolean(APPLYING, false),
      applyingKey = reply.getString(APPLYING_KEY),
      lightState = PresetSyncState.fromWire(reply.getString(LIGHT_STATE)),
      darkState = PresetSyncState.fromWire(reply.getString(DARK_STATE)),
      lightStateKey = reply.getString(LIGHT_STATE_KEY),
      darkStateKey = reply.getString(DARK_STATE_KEY),
      revision = revision,
    )
  }

  suspend fun preview(context: Context, key: String): Preview? {
    val images = request(context, key = key)?.getBundle(IMAGES) ?: return null
    return withContext(Dispatchers.Default) {
      fun image(name: String): Bitmap? = images.getByteArray(name)?.takeIf { it.size <= MAX_IMAGE_BYTES }
        ?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
      Preview(image("lock"), image("home"))
    }
  }

  suspend fun applyNow(context: Context): Boolean = request(context, applyNow = true) != null

  private suspend fun request(
    context: Context,
    key: String? = null,
    force: Boolean = false,
    applyNow: Boolean = false,
  ): Bundle? = withTimeoutOrNull(5_000L) {
    suspendCancellableCoroutine { continuation ->
      val result = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
          if (continuation.isActive) continuation.resume(if (resultCode == 1) getResultExtras(false) else null)
        }
      }
      try {
        val intent = Intent(ACTION).setPackage("android")
          .putExtra(KEY, key)
          .putExtra(FORCE, force)
          .putExtra(APPLY_NOW, applyNow)
        context.sendOrderedBroadcast(
          intent,
          null,
          BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle(),
          result,
          Handler(Looper.getMainLooper()),
          0,
          null,
          null,
        )
      } catch (_: Exception) {
        if (continuation.isActive) continuation.resume(null)
      }
    }
  }
}
