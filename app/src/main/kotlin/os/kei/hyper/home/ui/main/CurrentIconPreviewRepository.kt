package os.kei.hyper.home.ui.main

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconPreviewRepository
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.PackageRefreshTarget
import os.kei.hyper.home.iconpack.ChannelZipArchive
import os.kei.hyper.home.iconpack.ChannelZipArchivePool
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackPreviews
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeIconShapeConfig

/** Caches the complete preview, including native day/night overrides and Monet masks. */
internal class CurrentIconPreviewRepository(
  context: Context,
  private val loadArtwork: suspend (IconPackDescriptor, IconPackEntry) -> IconPackPreviews,
  dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val application = context.applicationContext
  private val archivePool = ChannelZipArchivePool(maxOpen = 4)
  private val worker = dispatcher.limitedParallelism(2)
  private val lock = Any()
  private var generation = 0L
  private val requests = Array(32) { Mutex() }
  private val running = Semaphore(2)
  private val maskLock = Any()
  private val masks = LruCache<MaskKey, PublishedMask>(8)
  private val cache = object : LruCache<Key, AppIconPreviews>(4 * 1024 * 1024) {
    override fun sizeOf(key: Key, value: AppIconPreviews): Int = maxOf(1024,
      listOfNotNull(value.light, value.dark, value.lightMonochrome, value.darkMonochrome,
        value.backgroundMask).distinct().sumOf { it.allocationByteCount })
  }
  private val peekIndex = LruCache<PeekKey, java.lang.ref.WeakReference<AppIconPreviews>>(128)

  fun peek(
    source: IconBrowserSource,
    entry: IconPackEntry,
    packageName: String? = null,
    userSerial: Long = -1L,
  ): AppIconPreviews? = synchronized(lock) {
    val config = application.resources.configuration
    val configKey = ConfigKey(config.densityDpi, config.layoutDirection, config.locales.toLanguageTags())
    peekIndex.get(PeekKey(source.revision, source.pack.id, entry.key, configKey, packageName, userSerial))?.get()
  }

  suspend fun loadOriginal(source: IconBrowserSource?, app: InstalledIconCapability,
    originals: IconPreviewRepository): AppIconPreviews {
    val epoch = synchronized(lock) { generation }
    return withContext(worker) {
      if (source == null || app.packageName in source.generation?.preservedIconPackages.orEmpty()) return@withContext originals.load(app)
      val file = (source.pack.source as? IconPackSource.Imported)?.record?.originalFile ?: return@withContext originals.load(app)
      if (!file.isFile) return@withContext originals.load(app)
      val maskKey = MaskKey(source.revision, file.absolutePath, file.length(), file.lastModified(), epoch)
      val cached = synchronized(maskLock) { masks.get(maskKey) }
      val mask = if (cached != null) cached.mask else try {
        archivePool.acquire(file).use { lease -> publishedMask(lease.archive, file, source.revision, epoch) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        null
      }
      val original = originals.load(app, colorMask = mask)
      return@withContext if (mask == null) original else original.copy(maskPathData = mask.pathData)
    }
  }

  suspend fun load(
    source: IconBrowserSource,
    entry: IconPackEntry,
    packageName: String? = null,
    userSerial: Long = -1L,
  ): AppIconPreviews {
    val epoch = synchronized(lock) { generation }
    return withContext(worker) {
      val caller = currentCoroutineContext()
      caller.ensureActive()
      val file = (source.pack.source as IconPackSource.Imported).record.originalFile
      val config = application.resources.configuration
      val configKey = ConfigKey(config.densityDpi, config.layoutDirection, config.locales.toLanguageTags())
      val key = Key(source.revision, source.pack.id, entry.key, file.absolutePath,
        file.length(), file.lastModified(), configKey, packageName, userSerial)
      requests[(key.hashCode() and Int.MAX_VALUE) % requests.size].withLock {
        synchronized(lock) {
          if (epoch == generation) cache.get(key)?.let { return@withContext it }
        }
        running.withPermit {
          var day: Bitmap? = null
          var night: Bitmap? = null
          var mono: Bitmap? = null
          var background: Bitmap? = null
          val name = entry.nativeName
          var compactFancyPair = false
          val mask = archivePool.acquire(file).use { lease ->
            val archive = lease.archive
            val applied = publishedMask(archive, file, source.revision, epoch)
            fun png(path: String, colored: Boolean = false): Bitmap? {
              caller.ensureActive()
              val itemSize = archive.entrySize(path)
              if (itemSize !in 1..MAX_BYTES.toLong()) return null
              val bytes = archive.readEntryOrNull(path, MAX_BYTES) { caller.ensureActive() } ?: return null
              val dimensions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
              BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dimensions)
              if (dimensions.outWidth !in 1..1024 || dimensions.outHeight !in 1..1024) return null
              var sample = 1
              while (maxOf(dimensions.outWidth, dimensions.outHeight) / sample > 256) sample *= 2
              caller.ensureActive()
              val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample; inScaled = false }) ?: return null
              return if (!colored) bitmap
              else IconMaskPolicy.clipIfExceeds(bitmap, applied, check = { caller.ensureActive() })
            }
            if (name in source.paletteNames) {
              mono = png("fancy_icons/$name/mask.png")
              background = png("fancy_icons/$name/bg.png")
            }
            if (name !in source.dynamicNames) {
              day = png("fancy_icons/$name/day.png", colored = true) ?: day
              night = png("fancy_icons/$name/night.png", colored = true) ?: night
              val hasNightDir = name != null && archive.hasFancyNightDir(name)
              if (day != null && night == null && !hasNightDir &&
                !archive.contains("fancy_icons/$name/night.png") &&
                archive.contains("fancy_icons/$name/manifest.xml")) {
                compactFancyPair = true
                night = day
              }
            }
            applied
          }
          if (!compactFancyPair && (day == null || night == null)) {
            val pair = loadArtwork(source.pack, entry)
            day = day ?: pair.light?.let {
              IconMaskPolicy.clipIfExceeds(it, mask, check = { caller.ensureActive() }, recycleSource = false)
            }
            night = night ?: pair.dark?.let {
              IconMaskPolicy.clipIfExceeds(it, mask, check = { caller.ensureActive() }, recycleSource = false)
            }
          }
          if (night == null && day != null) night = day
          if (day == null && night != null) day = night
          caller.ensureActive()
          val result = AppIconPreviews(day, night, mono, mono, backgroundMask = background,
            maskPathData = mask?.pathData)
          synchronized(lock) {
            if (epoch == generation) {
              cache.put(key, result)
              peekIndex.put(
                PeekKey(source.revision, source.pack.id, entry.key, configKey, packageName, userSerial),
                java.lang.ref.WeakReference(result),
              )
            }
          }
          result
        }
      }
    }
  }

  private fun publishedMask(archive: ChannelZipArchive, file: File, revision: String, epoch: Long): NativeAdaptiveIconMask? {
    val key = MaskKey(revision, file.absolutePath, file.length(), file.lastModified(), epoch)
    return synchronized(maskLock) {
      masks.get(key)?.let { return@synchronized it.mask }
      val mask = try {
        val legacy = NativeIconShapeConfig.hasLegacyStyle(archive.entryNames().asSequence())
        if (legacy) null else {
          val bytes = archive.readEntryOrNull(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES)
          bytes?.let { IconMaskPolicy.fromConfig(it) }
        }
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (_: Exception) { null }
      mask.also { masks.put(key, PublishedMask(it)) }
    }
  }

  fun sizeBytes(): Int = synchronized(lock) { cache.size() }
  fun clear() {
    synchronized(lock) { generation++; cache.evictAll(); peekIndex.evictAll() }
    synchronized(maskLock) { masks.evictAll() }
    archivePool.clear()
  }

  internal fun invalidatePackages(targets: Set<PackageRefreshTarget>) = synchronized(lock) {
    generation++
    cache.snapshot().keys.filter { key ->
      key.packageName != null && targets.any { it.matches(key.packageName, key.userSerial) }
    }.forEach(cache::remove)
    peekIndex.snapshot().keys.filter { key ->
      key.packageName != null && targets.any { it.matches(key.packageName, key.userSerial) }
    }.forEach(peekIndex::remove)
  }

  private data class ConfigKey(val densityDpi: Int, val layoutDirection: Int, val locales: String)
  private data class PeekKey(
    val revision: String,
    val pack: String,
    val entry: String,
    val configuration: ConfigKey,
    val packageName: String?,
    val userSerial: Long,
  )
  private data class Key(val revision: String, val pack: String, val entry: String,
    val path: String, val bytes: Long, val modified: Long, val configuration: ConfigKey,
    val packageName: String? = null, val userSerial: Long = -1L)
  private data class MaskKey(val revision: String, val path: String, val bytes: Long, val modified: Long, val epoch: Long)
  private data class PublishedMask(val mask: NativeAdaptiveIconMask?)

  companion object { private const val MAX_BYTES = 4 * 1024 * 1024 }
}
