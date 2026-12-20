package os.kei.hyper.home.iconpack

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import java.io.File
import os.kei.hyper.home.data.AiHdIconAssetProbe
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.status.AiHdIconClient

/**
 * Manages KeiHome's app-local mirror of HyperOS `/data/system/theme/ai_icon` PNGs (synced via
 * `system_server` over `RuntimeStatusProvider`) and the SHA-256-keyed cache of NPU-upscaled
 * third-party icon pack raster entries.
 */
internal object AiHdIconLocalStore {
  const val SYSTEM_MIRROR_DIR = "ai-hd-system-icons"
  const val PACK_UPSCALE_DIR = "ai-hd-pack-upscale"
  private const val MAX_PACK_CACHE_BYTES = 128L * 1024L * 1024L
  private val sha256Pattern = Regex("[0-9a-f]{64}")

  fun systemMirrorDir(context: Context): File = File(context.cacheDir, SYSTEM_MIRROR_DIR)

  fun packUpscaleDir(context: Context): File = File(context.cacheDir, PACK_UPSCALE_DIR)

  fun systemIconFile(context: Context, packageName: String): File? {
    if (!NavigationBackdropPreferences.validPackage(packageName)) return null
    val file = File(systemMirrorDir(context), "$packageName.png")
    return file.takeIf { it.isFile && it.length() in 33L..(4L * 1024L * 1024L) }
  }

  suspend fun syncSystemMirror(context: Context): Boolean =
    AiHdIconClient.syncSystemIconsToDir(context, systemMirrorDir(context))

  /**
   * When the user opted into AI HD fallback icons, substitutes a sharper synced HyperOS
   * `ai_icon` PNG **only** when [rawDrawable] is a flat [BitmapDrawable] smaller than the synced
   * AI HD icon. Never overrides `AdaptiveIconDrawable`, `VectorDrawable`, or monochrome masks.
   */
  fun substituteIfSharper(
    context: Context,
    packageName: String,
    rawDrawable: Drawable,
  ): Drawable {
    if (rawDrawable !is BitmapDrawable) return rawDrawable
    val enabled = runCatching { AppPreferences.get(context).state.value.aiHdIconUseForFallback }
      .getOrDefault(false)
    if (!enabled) return rawDrawable
    return loadSharperBitmapDrawable(context, packageName, rawDrawable) ?: rawDrawable
  }

  internal fun loadSharperBitmapDrawable(
    context: Context,
    packageName: String,
    rawDrawable: BitmapDrawable,
  ): BitmapDrawable? {
    val file = systemIconFile(context, packageName) ?: return null
    val rawBitmap = rawDrawable.bitmap ?: return null
    val rawMax = maxOf(rawBitmap.width, rawBitmap.height)
    val aiDims = AiHdIconAssetProbe.readPngDimensions(file) ?: return null
    if (aiDims.first != aiDims.second || aiDims.first !in 1..512) return null
    if (aiDims.first <= rawMax) return null
    val opts = BitmapFactory.Options().apply {
      inPreferredConfig = android.graphics.Bitmap.Config.ARGB_8888
      inScaled = false
    }
    val decoded = runCatching { BitmapFactory.decodeFile(file.absolutePath, opts) }.getOrNull() ?: return null
    return BitmapDrawable(context.resources, decoded)
  }

  fun readPackUpscale(context: Context, sha256Hex: String, expectedSizePx: Int): ByteArray? {
    if (!sha256Pattern.matches(sha256Hex)) return null
    val file = File(packUpscaleDir(context), "$sha256Hex-$expectedSizePx.png")
    if (!file.isFile || file.length() !in 33L..(4L * 1024L * 1024L)) return null
    val bytes = runCatching { file.readBytes() }.getOrNull() ?: return null
    val size = runCatching { GeneratedIconPng.squareSize(bytes) }.getOrNull() ?: return null
    if (size != expectedSizePx) {
      file.delete()
      return null
    }
    file.setLastModified(System.currentTimeMillis())
    return bytes
  }

  fun writePackUpscale(
    context: Context,
    sha256Hex: String,
    expectedSizePx: Int,
    pngBytes: ByteArray,
    trim: Boolean = true,
  ) {
    if (!sha256Pattern.matches(sha256Hex)) return
    val size = runCatching { GeneratedIconPng.squareSize(pngBytes) }.getOrNull() ?: return
    if (size != expectedSizePx) return
    val dir = packUpscaleDir(context).apply { mkdirs() }
    val target = File(dir, "$sha256Hex-$expectedSizePx.png")
    val tmp = File(dir, "$sha256Hex-$expectedSizePx.tmp")
    try {
      tmp.writeBytes(pngBytes)
      if (!tmp.renameTo(target)) tmp.delete()
      if (trim) trimPackCacheIfNeeded(dir)
    } catch (_: Throwable) {
      tmp.delete()
    }
  }

  fun trimPackUpscaleCache(context: Context) {
    val dir = packUpscaleDir(context)
    if (dir.isDirectory) trimPackCacheIfNeeded(dir)
  }

  fun measureSystemMirrorBytes(context: Context): Long = measureDirBytes(systemMirrorDir(context))

  fun measurePackUpscaleBytes(context: Context): Long = measureDirBytes(packUpscaleDir(context))

  fun countPackUpscaleEntries(context: Context): Int =
    packUpscaleDir(context).listFiles { f -> f.isFile && f.name.endsWith(".png") }?.size ?: 0

  fun clearPackUpscaleCache(context: Context): Int = clearDir(packUpscaleDir(context))

  fun clearSystemMirrorCache(context: Context): Int = clearDir(systemMirrorDir(context))

  private fun trimPackCacheIfNeeded(dir: File) {
    val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".png") } ?: return
    var total = files.sumOf { it.length() }
    if (total <= MAX_PACK_CACHE_BYTES) return
    val sorted = files.sortedBy { it.lastModified() }
    val goal = (MAX_PACK_CACHE_BYTES * 3L) / 4L
    for (file in sorted) {
      if (total <= goal) break
      val len = file.length()
      if (file.delete()) total -= len
    }
  }

  private fun measureDirBytes(dir: File): Long =
    dir.listFiles { f -> f.isFile }?.sumOf { it.length() } ?: 0L

  private fun clearDir(dir: File): Int {
    val files = dir.listFiles() ?: return 0
    var removed = 0
    for (file in files) {
      if (file.isFile && file.delete()) removed++
    }
    return removed
  }
}
