package os.kei.hyper.home.xposed

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.DeadObjectException
import android.os.ParcelFileDescriptor
import android.provider.Settings
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import dalvik.system.PathClassLoader
import java.io.ByteArrayOutputStream
import java.io.FileInputStream
import java.io.IOException
import java.lang.reflect.Method
import java.security.MessageDigest
import org.json.JSONException
import org.json.JSONObject
import os.kei.hyper.home.data.WallpaperPresetIdentity
import os.kei.hyper.home.status.WallpaperPresetProtocol

/** The provider used by HyperOS System Personalization. Only built-in OEM providers are accepted. */
internal class HyperOsWallpaperPresets(
  private val context: Context,
  private val onLog: (Int, String) -> Unit = { _, _ -> },
) {
  data class Entry(
    val key: String,
    val mediaKey: String,
    val legacyKey: String?,
    val id: Long,
    val config: String,
    val hideFlag: Int,
    val lastModifiedTime: Long,
    val lockPreviews: List<String>,
    val homePreviews: List<String>,
    val previewToken: String,
    val isCurrent: Boolean,
  )

  data class Catalog(
    val current: Entry?,
    val history: List<Entry>,
    val currentArchivable: Boolean,
    val currentUnsupported: Boolean,
  )

  sealed interface ApplyOutcome {
    val diagnosticName: String

    data object Applied : ApplyOutcome {
      override val diagnosticName: String get() = "applied"
    }

    data object Rejected : ApplyOutcome {
      override val diagnosticName: String get() = "rejected"
    }

    data class Unavailable(val cause: Throwable?) : ApplyOutcome {
      override val diagnosticName: String get() = "unavailable"
    }
  }

  private val resolver = context.contentResolver
  private val digests = android.util.LruCache<String, String>(128)
  private val adapterLock = Any()
  private var dto: Dto? = null

  fun read(): Catalog {
    val type = adapter()
    val result = callHistoryTemplates()
    result.classLoader = type.model.classLoader
    val history = checkNotNull(result.getParcelableArrayList("historyTemplates", android.os.Parcelable::class.java)) {
      "Wallpaper preset catalog missing"
    }
      .mapNotNull { item ->
        if (item.javaClass != type.model) return@mapNotNull null
        if (type.isThirdParty?.invoke(item) as? Boolean == true) return@mapNotNull null
        val path = type.config.invoke(item) as? String ?: return@mapNotNull null
        if (!historyConfig.matches(path) || path.contains("..")) return@mapNotNull null
        val id = type.id.invoke(item) as? Long ?: return@mapNotNull null
        if (id <= 0) return@mapNotNull null
        val config = readConfig(path) ?: return@mapNotNull null
        if (isUnsupportedConfig(config)) return@mapNotNull null
        val lastModifiedTime = (type.lastModifiedTime?.invoke(item) as? Number)?.toLong() ?: 0L
        val lockPreviews = safePreviews(
          type.lockPreview.invoke(item) as? String,
          type.largeLockPortraitPreview?.invoke(item) as? String,
          type.largeLockLandscapePreview?.invoke(item) as? String,
        )
        val homePreviews = safePreviews(
          type.homePreview.invoke(item) as? String,
          type.largeHomePortraitPreview?.invoke(item) as? String,
          type.largeHomeLandscapePreview?.invoke(item) as? String,
        )
        buildEntry(
          config = config,
          folder = path.substringBeforeLast('/'),
          id = id,
          configPath = path,
          hideFlag = (type.hideFlag.invoke(item) as? Number)?.toInt() ?: 0,
          lastModifiedTime = lastModifiedTime,
          lockPreviews = lockPreviews,
          homePreviews = homePreviews,
          isCurrent = false,
        )
      }
    val currentState = readCurrentState(checkArchivable = true)
    return Catalog(
      current = currentState.entry,
      history = history,
      currentArchivable = currentState.archivable,
      currentUnsupported = currentState.unsupported,
    )
  }

  fun readCurrent(): Entry? = readCurrentState(checkArchivable = false).entry

  fun apply(entry: Entry): ApplyOutcome {
    check(entry.id > 0 && historyConfig.matches(entry.config))
    return try {
      val reply = withSystemIdentity {
        resolver.call(uri, "callApplyHistoryTemplate", null, Bundle().apply {
          putString("configUri", entry.config)
          putLong("entityId", entry.id)
          putInt("hideFlag", entry.hideFlag)
          putBoolean("shouldApplyToAll", true)
        })
      }
      when {
        reply == null -> ApplyOutcome.Unavailable(null)
        reply.getBoolean("resultApplyHistoryTemplate") -> ApplyOutcome.Applied
        else -> ApplyOutcome.Rejected
      }
    } catch (interrupted: InterruptedException) {
      throw interrupted
    } catch (failure: Exception) {
      ApplyOutcome.Unavailable(failure)
    }
  }

  fun preview(entry: Entry): Bundle = Bundle().apply {
    firstThumbnail(entry.lockPreviews)?.let { putByteArray("lock", it) }
    firstThumbnail(entry.homePreviews)?.let { putByteArray("home", it) }
  }

  private data class CurrentState(
    val entry: Entry?,
    val archivable: Boolean,
    val unsupported: Boolean,
  )

  private fun readCurrentState(checkArchivable: Boolean): CurrentState {
    val rawConfig = withSystemIdentity {
      Settings.Secure.getString(resolver, WallpaperPresetProtocol.SYSTEM_CONFIG)
    }?.takeIf(String::isNotBlank) ?: return CurrentState(null, archivable = true, unsupported = false)
    val config = parseConfig(rawConfig) ?: return CurrentState(null, archivable = true, unsupported = false)
    if (isUnsupportedConfig(config)) return CurrentState(null, archivable = false, unsupported = true)
    val currentFolder = "$directory/current"
    val lockPreviews = listOf(
      "$currentFolder/small_screenshot",
      "$currentFolder/large_portrait_screenshot",
      "$currentFolder/large_landscape_screenshot",
    )
    val homePreviews = listOf(
      "$currentFolder/small_wallpaper_screenshot",
      "$currentFolder/large_portrait_wallpaper_screenshot",
      "$currentFolder/large_landscape_wallpaper_screenshot",
    )
    val entry = buildEntry(
      config = config,
      folder = currentFolder,
      id = 0L,
      configPath = "",
      hideFlag = 0,
      lastModifiedTime = 0L,
      lockPreviews = lockPreviews,
      homePreviews = homePreviews,
      isCurrent = true,
    )
    val archivable = if (checkArchivable) {
      fileExists("$currentFolder/small_screenshot") ||
        (fileExists("$currentFolder/large_portrait_screenshot") && fileExists("$currentFolder/large_landscape_screenshot"))
    } else {
      true
    }
    return CurrentState(entry = entry, archivable = archivable, unsupported = false)
  }

  private fun callHistoryTemplates(): Bundle {
    val retryDelays = longArrayOf(400L, 1_000L)
    for (attempt in 0..retryDelays.size) {
      try {
        val result = withSystemIdentity {
          resolver.call(uri, "callGetHistoryTemplates", null, null)
        }
        if (result != null) return result
        if (attempt < retryDelays.size) {
          onLog(
            Log.INFO,
            "Provider returned null on callGetHistoryTemplates (attempt ${attempt + 1}); retrying in ${retryDelays[attempt]}ms",
          )
        }
      } catch (failure: Exception) {
        val transient = failure is DeadObjectException || failure is IllegalStateException
        if (!transient || attempt >= retryDelays.size) throw failure
        onLog(
          Log.INFO,
          "Provider transient error on callGetHistoryTemplates (${failure.javaClass.simpleName}, attempt ${attempt + 1}); " +
            "retrying in ${retryDelays[attempt]}ms",
        )
      }
      if (attempt < retryDelays.size) {
        if (Thread.currentThread().isInterrupted) {
          throw InterruptedException("Wallpaper preset catalog interrupted")
        }
        Thread.sleep(retryDelays[attempt])
      }
    }
    throw IllegalStateException("Wallpaper preset provider did not respond")
  }

  private fun buildEntry(
    config: JSONObject,
    folder: String,
    id: Long,
    configPath: String,
    hideFlag: Int,
    lastModifiedTime: Long,
    lockPreviews: List<String>,
    homePreviews: List<String>,
    isCurrent: Boolean,
  ): Entry? {
    val lockMedia = readSectionMedia(config, folder, "lockscreenInfo", "wallpaper", "videoWallpaper") ?: return null
    val homeMedia = readSectionMedia(config, folder, "homeInfo", "wallpaper_home", "videoWallpaperHome") ?: return null
    val legacyLock = lockMedia.legacy
    val legacyHome = homeMedia.legacy
    val fingerprint = WallpaperPresetIdentity.fingerprint(
      config = config,
      lockMedia = lockMedia.media,
      homeMedia = homeMedia.media,
      legacyLock = if (legacyLock != null && legacyHome != null) legacyLock else null,
      legacyHome = if (legacyLock != null && legacyHome != null) legacyHome else null,
    )
    val previewToken = if (isCurrent) {
      "${fingerprint.key}:current:${config.optLong("updateTemplate", 0L)}"
    } else {
      "${fingerprint.key}:$id:$lastModifiedTime"
    }
    return Entry(
      key = fingerprint.key,
      mediaKey = fingerprint.mediaKey,
      legacyKey = fingerprint.legacyKey,
      id = id,
      config = configPath,
      hideFlag = hideFlag,
      lastModifiedTime = lastModifiedTime,
      lockPreviews = lockPreviews,
      homePreviews = homePreviews,
      previewToken = previewToken,
      isCurrent = isCurrent,
    )
  }

  private data class SectionMedia(val media: String, val legacy: String?)

  private fun readSectionMedia(
    config: JSONObject,
    folder: String,
    section: String,
    imageName: String,
    videoName: String,
  ): SectionMedia? {
    val info = config.optJSONObject(section)?.optJSONObject("wallpaperInfo") ?: return null
    val source = info.optString("source")
    val defaultImage = digestTemplateFile("$folder/$imageName")
    val imageDigest = defaultImage ?: digestSafeAsset(source) ?: return null
    val isVideo = info.optBoolean("isDepthVideo") ||
      info.optString("resourceType").equals("video", ignoreCase = true)
    val defaultVideo = if (isVideo) digestTemplateFile("$folder/$videoName") else null
    val media = if (isVideo) {
      val videoDigest = defaultVideo ?: digestSafeAsset(info.optString("depthVideo"))
      if (videoDigest != null) "$imageDigest:$videoDigest" else imageDigest
    } else {
      imageDigest
    }
    val legacy = if (legacyTemplateAsset.matches(source) && defaultImage != null) {
      if (info.optBoolean("isDepthVideo")) {
        defaultVideo?.let { "$defaultImage:$it" }
      } else {
        defaultImage
      }
    } else {
      null
    }
    return SectionMedia(media = media, legacy = legacy)
  }

  private fun isUnsupportedConfig(config: JSONObject): Boolean {
    val lockType = config.optJSONObject("lockscreenInfo")?.optJSONObject("wallpaperInfo")
      ?.optString("resourceType", "")?.lowercase().orEmpty()
    val homeType = config.optJSONObject("homeInfo")?.optJSONObject("wallpaperInfo")
      ?.optString("resourceType", "")?.lowercase().orEmpty()
    return lockType in UNSUPPORTED_RESOURCE_TYPES || homeType in UNSUPPORTED_RESOURCE_TYPES
  }

  private fun safePreviews(vararg candidates: String?): List<String> =
    candidates.mapNotNull { candidate ->
      candidate?.takeIf { it.isNotBlank() && !it.contains("..") && previewFile.matches(it) }
    }.distinct()

  private fun readConfig(path: String): JSONObject? =
    withFile(path) { stream ->
      val bytes = stream.readNBytes(MAX_CONFIG_BYTES + 1)
      if (bytes.size <= MAX_CONFIG_BYTES) parseConfig(bytes.toString(Charsets.UTF_8)) else null
    }

  private fun parseConfig(text: String): JSONObject? = try {
    JSONObject(text)
  } catch (_: JSONException) {
    null
  }

  private fun digestSafeAsset(path: String): String? {
    if (path.isBlank() || path.contains("..")) return null
    return when {
      templateAsset.matches(path) -> digestTemplateFile(path)
      systemWallpaperAsset.matches(path) -> digestSystemWallpaperFile(path)
      else -> null
    }
  }

  private fun digestTemplateFile(path: String): String? = withFile(path) { stream ->
    digestStream(path, stream)
  }

  private fun digestSystemWallpaperFile(path: String): String? = try {
    FileInputStream(path).use { stream -> digestStream(path, stream) }
  } catch (_: IOException) {
    null
  } catch (_: ErrnoException) {
    null
  }

  private fun digestStream(path: String, stream: FileInputStream): String? {
    val stat = Os.fstat(stream.fd)
    if (!OsConstants.S_ISREG(stat.st_mode)) return null
    val revision = "$path:${stat.st_dev}:${stat.st_ino}:${stat.st_size}:${stat.st_mtime}:${stat.st_ctime}"
    digests[revision]?.let { return it }
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
      if (Thread.currentThread().isInterrupted) throw InterruptedException("Wallpaper preset digest interrupted")
      val read = stream.read(buffer)
      if (read < 0) break
      digest.update(buffer, 0, read)
    }
    return digest.digest().toHexString().also { digests.put(revision, it) }
  }

  private fun fileExists(path: String): Boolean = withFile(path) { stream ->
    try {
      Os.fstat(stream.fd).st_size > 0L
    } catch (_: ErrnoException) {
      false
    }
  } == true

  private fun firstThumbnail(candidates: List<String>): ByteArray? {
    for (path in candidates) {
      thumbnail(path)?.let { return it }
    }
    return null
  }

  private fun thumbnail(path: String): ByteArray? {
    if (path.contains("..") || !previewFile.matches(path)) return null
    val bitmap = withFile(path) { stream ->
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeFileDescriptor(stream.fd, null, bounds)
      val longestEdge = maxOf(bounds.outWidth, bounds.outHeight)
      if (longestEdge <= 0) return@withFile null
      val options = BitmapFactory.Options().apply {
        inSampleSize = Integer.highestOneBit((longestEdge / 400).coerceAtLeast(1))
      }
      BitmapFactory.decodeFileDescriptor(stream.fd, null, options)
    } ?: return null
    try {
      val scale = maxOf(bitmap.width, bitmap.height) / 400f
      val rendered = if (scale > 1f) Bitmap.createScaledBitmap(bitmap,
        (bitmap.width / scale).toInt().coerceAtLeast(1), (bitmap.height / scale).toInt().coerceAtLeast(1), true) else bitmap
      try {
        val output = ByteArrayOutputStream()
        for (quality in intArrayOf(82, 60)) {
          output.reset()
          if (rendered.compress(Bitmap.CompressFormat.JPEG, quality, output) &&
            output.size() <= WallpaperPresetProtocol.MAX_IMAGE_BYTES) return output.toByteArray()
        }
        return null
      } finally {
        if (rendered !== bitmap) rendered.recycle()
      }
    } finally {
      bitmap.recycle()
    }
  }

  private fun <T> withFile(path: String, read: (ParcelFileDescriptor.AutoCloseInputStream) -> T): T? {
    var bundle: Bundle? = null
    for (attempt in 0..1) {
      try {
        bundle = withSystemIdentity { resolver.call(uri, "callGetFileDescriptor", path, null) }
        break
      } catch (failure: Exception) {
        val transient = failure is DeadObjectException || failure is IllegalStateException
        if (!transient || attempt == 1) throw failure
      }
      if (Thread.currentThread().isInterrupted) {
        throw InterruptedException("Wallpaper preset file read interrupted")
      }
      Thread.sleep(250L)
    }
    val file = bundle?.getParcelable("parcelFileDescriptor", ParcelFileDescriptor::class.java) ?: return null
    return try {
      ParcelFileDescriptor.AutoCloseInputStream(file).use(read)
    } catch (_: IOException) {
      null
    }
  }

  private inline fun <T> withSystemIdentity(block: () -> T): T {
    val token = Binder.clearCallingIdentity()
    return try {
      block()
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }

  private fun adapter(): Dto {
    val pm = context.packageManager
    val provider = checkNotNull(pm.resolveContentProvider(AUTHORITY, 0)) { "Wallpaper preset provider unavailable" }
    val app = provider.applicationInfo
    check(provider.packageName == AOD && provider.name == PROVIDER &&
      app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0 &&
      pm.checkSignatures("android", AOD) == PackageManager.SIGNATURE_MATCH) { "Unrecognized wallpaper preset provider" }
    val path = (listOf(app.sourceDir) + app.splitSourceDirs.orEmpty()).joinToString(java.io.File.pathSeparator)
    return synchronized(adapterLock) {
      dto?.takeIf { it.path == path } ?: Dto(path, resolveAodClassLoader(path)).also { dto = it }
    }
  }

  private fun resolveAodClassLoader(path: String): ClassLoader = runCatching {
    // Reuse ActivityThread's cached LoadedApk class loader so repeated system_server hot reloads
    // do not pin a fresh PathClassLoader in Parcel.mCreators / sPairedCreators every generation.
    context.createPackageContext(AOD, Context.CONTEXT_INCLUDE_CODE or Context.CONTEXT_IGNORE_SECURITY).classLoader
  }.getOrElse {
    PathClassLoader(path, android.os.Parcelable::class.java.classLoader)
  }

  private class Dto(val path: String, loader: ClassLoader) {
    val model: Class<*> = Class.forName("com.miui.keyguard.editor.data.bean.TemplateHistoryConfig", false, loader)
    val config: Method = model.getMethod("getConfigUri")
    val id: Method = model.getMethod("getId")
    val hideFlag: Method = model.getMethod("getHideFlag")
    val lockPreview: Method = model.getMethod("getSmallScreenshotUri")
    val homePreview: Method = model.getMethod("getSmallWallpaperScreenshotUri")
    val largeLockPortraitPreview: Method? = optionalMethod("getLargePortraitScreenshotUri")
    val largeLockLandscapePreview: Method? = optionalMethod("getLargeLandscapeScreenshotUri")
    val largeHomePortraitPreview: Method? = optionalMethod("getLargePortWallpaperScreenshotUri")
    val largeHomeLandscapePreview: Method? = optionalMethod("getLargeLandWallpaperScreenshotUri")
    val lastModifiedTime: Method? = optionalMethod("getLastModifiedTime")
    val isThirdParty: Method? = optionalMethod("isThirdPartyWallpaper")

    private fun optionalMethod(name: String): Method? = runCatching { model.getMethod(name) }.getOrNull()
  }

  private companion object {
    const val AOD = "com.miui.aod"
    const val AUTHORITY = "miui.keyguard.editor.templatefileprovider"
    const val PROVIDER = "com.miui.keyguard.editor.data.template.TemplateFileProvider"
    const val directory = "/data/user_de/0/$AOD/files/templates"
    const val MAX_CONFIG_BYTES = 512 * 1024
    val UNSUPPORTED_RESOURCE_TYPES = setOf("live_picker", "super_wallpaper", "linkage_video")
    val uri: Uri = Uri.parse("content://$AUTHORITY")
    val historyConfig = Regex("${Regex.escape(directory)}/history/[0-9]+/config")
    val legacyTemplateAsset = Regex("${Regex.escape(directory)}/(?:current|history/[0-9]+)/[a-zA-Z0-9_]+")
    val templateAsset = Regex("${Regex.escape(directory)}/(?:current|history/[0-9]+)/[a-zA-Z0-9._-]+")
    val systemWallpaperAsset = Regex("/(?:system|product|system_ext)/media/wallpaper/[a-zA-Z0-9._/-]+")
    val previewFile = Regex("${Regex.escape(directory)}/(?:current|history/[0-9]+)/(?:small|large_(?:portrait|landscape))_(?:wallpaper_)?screenshot")
  }
}
