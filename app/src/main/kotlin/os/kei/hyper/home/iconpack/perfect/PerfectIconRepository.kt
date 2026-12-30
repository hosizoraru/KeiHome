package os.kei.hyper.home.iconpack.perfect

import android.content.Context
import com.tencent.mmkv.MMKV
import com.tencent.mmkv.MMKVLogLevel
import os.kei.hyper.home.BuildConfig
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterOutputStream
import java.io.OutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.nonCancellable
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import os.kei.hyper.home.iconpack.PerfectNightManifest
import os.kei.hyper.home.data.DiskCacheUsage
import os.kei.hyper.home.data.measureDiskCache
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.GeneratedIconPng
import os.kei.hyper.home.iconpack.NativeDayNightIcon

/** An oversized reservation occupies the whole budget until its ZIP entries have been consumed. */
internal class DynamicNightByteBudget(private val limit: Long) {
  init { require(limit > 0) }
  private val available = MutableStateFlow(limit)

  suspend fun acquire(estimate: Long): Long {
    val bytes = estimate.coerceIn(1, limit)
    while (true) {
      val free = available.first { it >= bytes }
      if (available.compareAndSet(free, free - bytes)) return bytes
    }
  }

  fun release(bytes: Long) { available.update { it + bytes } }
}

/** Bounds compressed bytes too, including ZIP headers and the final central directory. */
internal class PerfectIconOutputLimit(
  output: OutputStream,
  private val limit: Long,
  private val check: () -> Unit = {},
) : FilterOutputStream(output) {
  private var count = 0L
  init { require(limit >= 0) }
  private fun reserve(size: Int) {
    check()
    if (size.toLong() > limit - count) throw IOException("Perfect Icons generated ZIP exceeds its size limit")
  }
  override fun write(value: Int) {
    reserve(1)
    out.write(value)
    count++
  }
  override fun write(bytes: ByteArray, offset: Int, length: Int) {
    if (offset < 0 || length < 0 || offset > bytes.size - length) throw IndexOutOfBoundsException()
    reserve(length)
    out.write(bytes, offset, length)
    count += length
  }
}

/** Explicit anonymous Git synchronization; generation and already acquired styles stay offline. */
class PerfectIconRepository internal constructor(
  private val root: File,
  private val settings: PerfectIconSettings,
  private val now: () -> Long = System::currentTimeMillis,
  private val limits: PerfectIconZipLimits = PerfectIconZipLimits(),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val nativeMask: () -> String? = { null },
  private val staticRenderer: ((List<ByteArray>, String?, () -> Unit) -> PerfectStaticPair)? = null,
  private val dynamicNightRenderer: ((ByteArray, Boolean, () -> Unit) -> ByteArray?)? = null,
  private val git: PerfectIconGitBackend,
  private val staticEquivalentRenderer:
    ((ByteArray, List<ByteArray>, String?, () -> Unit) -> PerfectStaticPair)? = null,
  private val nativeCompositeRenderer:
    ((List<ByteArray>, () -> Unit) -> PerfectStaticPair)? = null,
  private val nativeSnapshotRenderer:
    ((ByteArray, List<ByteArray>, () -> Unit) -> PerfectStaticPair)? = null,
  private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default,
  private val log: (String) -> Unit = {},
  private val analyzeDynamicBackground:
    ((ByteArray, Boolean, () -> Unit) -> PerfectNightScene.DynamicGroupPlan?)? = null,
) {
  constructor(context: Context) : this(
    File(context.applicationContext.filesDir, "perfect-icons"),
    MmkvSettings(context.applicationContext),
    nativeMask = { os.kei.hyper.home.iconpack.IconMaskPolicy.snapshot(context).let {
      if (it.enabled) (it.overrideMaskPath ?: it.defaultPath) else null
    } },
    staticRenderer = { layers, mask, check ->
      PerfectStaticNightRenderer.render(layers, mask, check = check, nativeViewport = layers.size == 2)
    },
    staticEquivalentRenderer = { flat, layers, mask, check ->
      PerfectStaticNightRenderer.render(listOf(flat), mask, equivalentLayers = layers, check = check)
    },
    nativeCompositeRenderer = { layers, check ->
      PerfectStaticNightRenderer.render(layers, null, check = check, nativeViewport = true, weather = true)
    },
    nativeSnapshotRenderer = { flat, layers, check ->
      PerfectStaticNightRenderer.render(listOf(flat), null, equivalentLayers = layers,
        nativeNightComposition = true, check = check)
    },
    dynamicNightRenderer = PerfectDynamicNightRenderer::render,
    analyzeDynamicBackground = PerfectDynamicNightRenderer::analyzeGroupBackground,
    git = PerfectIconGit(File(context.applicationContext.filesDir, "perfect-icons/git"),
      networkOptions = PerfectGitNetworkPreferences(context)::read),
    log = { message ->
      os.kei.hyper.home.status.AppLogStore.record(
        context.applicationContext,
        os.kei.hyper.home.status.AppLogStore.Level.WARN,
        message,
      )
    },
  )

  private val mutex = locks.getOrPut(root.absolutePath) { Mutex() }
  private val snapshotFile get() = File(root, "catalog.json")
  private val sourceDir get() = File(root, "source")
  private val blobsDir get() = File(root, "blobs")
  private val outputDir get() = File(root, "generated")
  private val previewDir get() = File(root, "previews")
  private val publicationProofDir get() = File(root, "publication-proofs")
  private val renderedDir get() = File(root, "rendered-static-night")
  private val customStaticDir get() = File(root, "custom-static")
  // Cache metadata from the atomic source pointer, not decoded bitmaps or open ZIP handles.
  private var snapshotCache: Pair<LocalFileStamp, Snapshot>? = null
  private var fallbackIndex: FallbackIndex? = null
  private var styleSizeCache: Pair<String, Map<String, PerfectIconStyleDetails>>? = null
  private val syncHistory = PerfectSyncHistory(settings::read, settings::write, now)
  private val localHealthProbe = PerfectLocalHealthProbe()

  private data class FallbackIndex(
    val stamp: LocalFileStamp,
    val snapshot: Snapshot,
    val entries: Map<String, PerfectIconSourceEntry>,
    val plans: LinkedHashMap<String, Map<String, FallbackArtwork>> = linkedMapOf(),
  )

  private data class FallbackArtwork(val day: List<PerfectIconBlob>, val night: List<PerfectIconBlob>)

  internal data class FallbackIcon(val layers: List<ByteArray>)

  internal interface FallbackLookupSession {
    val sourceHash: String
    val nativeNames: Set<String>
    suspend fun icon(names: List<String>, darkMode: Boolean = false): FallbackIcon?
    /** Recheck the published hash before accepting the completed preview/export. */
    suspend fun validate()
    suspend fun close()
  }

  private data class LocalFileStamp(
    val key: Any?,
    val modified: java.nio.file.attribute.FileTime,
    val created: java.nio.file.attribute.FileTime,
    val size: Long,
  )

  private fun localFileStamp(file: File, directory: Boolean = false): LocalFileStamp {
    val attributes = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
    require(if (directory) attributes.isDirectory else attributes.isRegularFile) {
      "Perfect Icons local resources are unavailable"
    }
    return LocalFileStamp(attributes.fileKey(), attributes.lastModifiedTime(), attributes.creationTime(), attributes.size())
  }

  private data class FallbackSourceStamp(val file: LocalFileStamp, val tip: LocalFileStamp? = null)

  private fun fallbackSourceStamp(snapshot: Snapshot, style: String): FallbackSourceStamp {
    if (settings.read("corruptSourceHash") == snapshot.sourceHash) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.CORRUPT_SOURCE,
        "Perfect Icons local source is unavailable ($style)",
      )
    }
    // Packs live directly in this directory. No directory listing or Git/ref access on the lookup path.
    val directory = File(root, "git/${snapshot.gitStore}")
    return try {
      FallbackSourceStamp(localFileStamp(directory, directory = true), localFileStamp(File(directory, "tip")))
    } catch (missing: NoSuchFileException) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.MISSING_RESOURCES,
        "Perfect Icons local source is unavailable ($style)",
        missing,
      )
    } catch (invalid: IllegalArgumentException) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.MISSING_RESOURCES,
        "Perfect Icons local source is unavailable ($style)",
        invalid,
      )
    }
  }

  /** One immutable static ID index and one lazy reader; no network, generation, or decoded image cache. */
  internal suspend fun openFallbackSession(style: String): FallbackLookupSession = withContext(ioDispatcher) {
    mutex.withLock {
      val index = fallbackIndex(style)
      val sourceStamp = fallbackSourceStamp(index.snapshot, style)
      val gitStamp = git.stamp(index.snapshot.gitStore)
      val coroutine = currentCoroutineContext()
      val icons = index.plans.getOrPut(style) {
        fun branch(prefix: String) = branchEntries(index.snapshot.entries, prefix) { coroutine.ensureActive() }
        val plan = PerfectIconFormat.plan(branch("icons"), branch("themes/$style/icons"), emptyList(), emptyList(),
          PerfectIconOptions(style, installedOnly = false, dynamic = false), emptySet())
        Collections.unmodifiableMap(plan.staticIcons.mapValues { (_, entry) ->
          coroutine.ensureActive()
          FallbackArtwork(
            Collections.unmodifiableList(entry.dayBlobs()),
            Collections.unmodifiableList(requireNotNull(entry.nightInputs())),
          )
        })
      }
      while (index.plans.size > 2) index.plans.remove(index.plans.keys.first())
      LocalFallbackSession(style, index, icons, sourceStamp, gitStamp).also { it.checkAvailable() }
    }
  }

  private inner class LocalFallbackSession(
    private val style: String,
    private val index: FallbackIndex,
    private val icons: Map<String, FallbackArtwork>,
    private val sourceStamp: FallbackSourceStamp,
    private val gitStamp: String?,
  ) : FallbackLookupSession {
    override val sourceHash = index.snapshot.sourceHash
    override val nativeNames: Set<String> = Collections.unmodifiableSet(icons.keys)
    private var invalidated = false
    private var extracted = false
    private var renderedNight = false
    private var closed = false
    private var reader: PerfectGitReader? = null

    fun checkAvailable() {
      check(!closed) { "Perfect Icons lookup session is closed" }
      check(!invalidated) { "Perfect Icons lookup session is no longer valid; open a new session" }
      try {
        val currentStamp = try {
          localFileStamp(snapshotFile)
        } catch (missing: NoSuchFileException) {
          throw PerfectFallbackUnavailableException(
            style,
            PerfectFallbackUnavailableReason.MISSING_RESOURCES,
            "Perfect Icons local resources are unavailable ($style)",
            missing,
          )
        } catch (invalid: IllegalArgumentException) {
          throw PerfectFallbackUnavailableException(
            style,
            PerfectFallbackUnavailableReason.MISSING_RESOURCES,
            "Perfect Icons local resources are unavailable ($style)",
            invalid,
          )
        }
        val currentSourceStamp = fallbackSourceStamp(index.snapshot, style)
        if (currentStamp != index.stamp || currentSourceStamp != sourceStamp) {
          throw PerfectFallbackUnavailableException(
            style,
            PerfectFallbackUnavailableReason.SOURCE_CHANGED,
            "Perfect Icons source changed during generation; retry with the current local resources",
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        invalidated = true
        throw failure
      }
    }

    override suspend fun icon(names: List<String>, darkMode: Boolean): FallbackIcon? = withContext(ioDispatcher) {
      mutex.withLock {
        try {
          val coroutine = currentCoroutineContext()
          coroutine.ensureActive()
          // Check even misses and cache hits: removed resources must never be revived by a pinned index.
          checkAvailable()
          val artwork = names.asSequence().mapNotNull { name ->
            coroutine.ensureActive()
            icons[name]
          }.firstOrNull() ?: return@withLock null
          suspend fun read(blob: PerfectIconBlob): ByteArray {
            coroutine.ensureActive()
            val bytes = fallbackCachedBlob(blob)?.also(PerfectIconFormat::raster) ?: run {
              val source = reader ?: openSource(index.snapshot).also { reader = it }
              sourceBytes(source, blob, index.entries.getValue(blob.source)).also {
                PerfectIconFormat.raster(it)
                atomic(blobFile(blob.sha), it, sync = false) { coroutine.ensureActive() }
                extracted = true
              }
            }
            coroutine.ensureActive()
            return bytes
          }
          // Use the same proven night conversion and bounded derived cache as generated/custom icons.
          val layers = if (darkMode) {
            val inputs = artwork.night.associate { it.sha to read(it) }
            val pair = staticPair(artwork.night, { coroutine.ensureActive() },
              read = { inputs.getValue(it.sha) })
            renderedNight = true
            listOf(pair.night)
          } else artwork.day.map { read(it) }
          FallbackIcon(layers).also {
            checkAvailable()
          }
        } catch (failure: Throwable) {
          try { closeReader() } catch (closing: Exception) { failure.addSuppressed(closing) }
          throw failure
        }
      }
    }

    override suspend fun validate() = withContext(ioDispatcher) {
      mutex.withLock {
        try {
          currentCoroutineContext().ensureActive()
          checkAvailable()
          val current = localSnapshot() ?: throw PerfectFallbackUnavailableException(
            style,
            PerfectFallbackUnavailableReason.MISSING_RESOURCES,
            "Perfect Icons local resources are unavailable ($style)",
          )
          if (!(current.sourceHash == sourceHash && style in current.downloadedStyles &&
            current.revision == index.snapshot.revision && current.entries == index.snapshot.entries &&
            current.gitStore == index.snapshot.gitStore &&
            git.stamp(current.gitStore) == gitStamp)) {
            invalidated = true
            throw PerfectFallbackUnavailableException(
              style,
              PerfectFallbackUnavailableReason.SOURCE_CHANGED,
              "Perfect Icons source changed during generation; retry with the current local resources",
            )
          }
          currentCoroutineContext().ensureActive()
          checkAvailable()
          // Do directory maintenance once at batch completion, rather than scanning an expanding cache per icon.
          if (extracted) {
            trimBlobs(icons.values.flatMap { it.night }.mapTo(hashSetOf()) { it.sha })
            extracted = false
          }
          if (renderedNight) {
            trimRendered()
            renderedNight = false
          }
        } catch (cancelled: CancellationException) {
          try { closeReader() } catch (closing: Exception) { cancelled.addSuppressed(closing) }
          throw cancelled
        } catch (failure: Exception) {
          invalidated = true
          try { closeReader() } catch (closing: Exception) { failure.addSuppressed(closing) }
          throw failure
        } finally { closeReader() }
      }
    }

    private fun closeReader() {
      val old = reader
      reader = null
      old?.close()
    }

    override suspend fun close() = nonCancellable {
      withContext(ioDispatcher) {
        mutex.withLock {
          closed = true
          closeReader()
        }
      }
    }
  }

  private fun readVerifiedCachedBlob(blob: PerfectIconBlob, check: () -> Unit): ByteArray? {
    require(blob.size in 0..PerfectIconFormat.MAX_BLOB.toLong()) { "Selected source resource exceeds size limit" }
    val file = blobFile(blob.sha)
    if (!file.isFile || file.length() != blob.size) return null
    val bytes = try {
      file.inputStream().use { input ->
        val data = ByteArray(blob.size.toInt())
        var offset = 0
        while (offset < data.size) {
          check()
          val count = input.read(data, offset, minOf(32 * 1024, data.size - offset))
          if (count < 0) return null
          offset += count
        }
        if (input.read() != -1) return null
        data
      }
    } catch (_: IOException) {
      return null
    }
    check()
    return bytes.takeIf { PerfectIconFormat.sha(it) == blob.sha }
  }

  private suspend fun fallbackCachedBlob(blob: PerfectIconBlob): ByteArray? {
    val coroutine = currentCoroutineContext()
    return readVerifiedCachedBlob(blob) { coroutine.ensureActive() }
  }

  private class VerifiedBlobCache(private val maxBytes: Long) {
    private val map = ConcurrentHashMap<String, ByteArray>()
    private val usedBytes = AtomicLong(0L)

    fun get(sha: String): ByteArray? = map[sha]

    fun putIfFits(sha: String, bytes: ByteArray) {
      if (map.containsKey(sha)) return
      val size = bytes.size.toLong()
      val updated = usedBytes.addAndGet(size)
      if (updated <= maxBytes) {
        if (map.putIfAbsent(sha, bytes) != null) usedBytes.addAndGet(-size)
      } else {
        usedBytes.addAndGet(-size)
      }
    }
  }

  private fun fallbackIndex(style: String): FallbackIndex {
    PerfectIconFormat.style(style)
    val stamp = try {
      localFileStamp(snapshotFile)
    } catch (missing: NoSuchFileException) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.MISSING_RESOURCES,
        "Perfect Icons local resources are unavailable ($style)",
        missing,
      )
    } catch (invalid: IllegalArgumentException) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.MISSING_RESOURCES,
        "Perfect Icons local resources are unavailable ($style)",
        invalid,
      )
    }
    val index = fallbackIndex?.takeIf { it.stamp == stamp } ?: run {
      val snapshot = localSnapshot() ?: throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.MISSING_RESOURCES,
        "Perfect Icons local resources are unavailable ($style)",
      )
      FallbackIndex(stamp, snapshot, snapshot.entries.associateBy { it.path }).also { fallbackIndex = it }
    }
    if (style !in index.snapshot.downloadedStyles) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.STYLE_NOT_DOWNLOADED,
        "Download the Perfect Icons style first: $style",
      )
    }
    if (!sourceExists(index.snapshot)) {
      throw PerfectFallbackUnavailableException(
        style,
        PerfectFallbackUnavailableReason.MISSING_RESOURCES,
        "Perfect Icons local source is unavailable ($style)",
      )
    }
    return index
  }

  fun options(): PerfectIconOptions = runCatching {
    val json = JSONObject(settings.read("options") ?: return PerfectIconStyles.initialOptions)
    PerfectIconOptions(json.getString("style"), json.getBoolean("installedOnly"), json.getBoolean("dynamic"),
      json.optBoolean("staticNight", false), json.optBoolean("fixedDark", false))
      .also { PerfectIconFormat.style(it.style) }
  }.getOrDefault(PerfectIconStyles.initialOptions)

  fun setOptions(options: PerfectIconOptions) {
    PerfectIconFormat.style(options.style)
    settings.write("options", JSONObject().put("style", options.style)
      .put("installedOnly", options.installedOnly).put("dynamic", options.dynamic)
      .put("staticNight", options.staticNight).put("fixedDark", options.fixedDark).toString())
  }

  // Old REST API cooldowns do not block the independent Git source.
  fun retryAtMillis(): Long = if (settings.read("cooldownSource") == COOLDOWN_SOURCE)
    settings.read("retryAt")?.toLongOrNull()?.coerceAtLeast(0) ?: 0 else 0

  internal suspend fun syncHistory(): PerfectSyncHistoryState = withContext(ioDispatcher) {
    mutex.withLock { syncHistory.current() }
  }

  /** A remote check never publishes source data or changes the last successful resource sync. */
  internal suspend fun checkUpdates(
    progress: (PerfectIconProgress) -> Unit = {},
  ): PerfectIconRemote = withContext(ioDispatcher) {
    mutex.withLock {
      if (retryAtMillis() > now()) throw PerfectIconCooldownException(retryAtMillis())
      val remote = try {
        git.check(progress)
      } catch (failure: Exception) {
        if (failure !is CancellationException) cooldownCause(failure)?.let {
          cooldown(it.retryAt)
          throw it
        }
        throw failure
      }
      currentCoroutineContext().ensureActive()
      saveRemote(remote)
      remote
    }
  }

  internal suspend fun remoteStatus(): PerfectIconRemote? = withContext(ioDispatcher) {
    mutex.withLock { readRemote() }
  }

  private fun readRemote(): PerfectIconRemote? = runCatching {
    val value = settings.read("gitRemote") ?: return null
    require(value.length <= 16_384)
    val json = JSONObject(value)
    val styles = json.optJSONArray("styles")
    require(styles == null || styles.length() <= 256)
    PerfectIconRemote(json.getString("revision").also { require(it.matches(Regex("[0-9a-f]{40}"))) },
      json.getLong("committedAt").also { require(it >= 0) },
      json.getString("subject").take(1024),
      json.getLong("checkedAt").also { require(it >= 0) },
      styles?.let { values -> (0 until values.length()).map {
        values.getString(it).also(PerfectIconFormat::style)
      } }.orEmpty())
  }.getOrNull()

  private fun saveRemote(remote: PerfectIconRemote) {
    require(remote.revision.matches(Regex("[0-9a-f]{40}")) &&
      remote.committedAt >= 0 && remote.checkedAt >= 0)
    settings.write("gitRemote", JSONObject().put("revision", remote.revision)
      .put("committedAt", remote.committedAt).put("subject", remote.subject.take(1024))
      .put("checkedAt", remote.checkedAt).put("styles", JSONArray(remote.availableStyles)).toString())
  }

  private fun isLegacyV2Catalog(): Boolean = runCatching {
    snapshotFile.isFile && snapshotFile.length() <= MAX_META &&
      JSONObject(snapshotFile.readText(Charsets.UTF_8)).optInt("version", -1) == 2
  }.getOrDefault(false)

  /** Metadata/object headers only. Full payload hashes are checked on acquisition and reads. */
  internal suspend fun localStatus(): PerfectLocalStatus = withContext(ioDispatcher) {
    mutex.withLock {
      val snapshot = localSnapshot(reuseCached = true)
      if (snapshot == null && isLegacyV2Catalog()) return@withLock PerfectLocalStatus(PerfectLocalHealth.MISSING)
      val knownHash = settings.read("knownSourceHash")
      val corruptHash = settings.read("corruptSourceHash")
      val sourceHash = snapshot?.sourceHash ?: knownHash.orEmpty()
      val source = snapshot?.let { File(root, "git/${it.gitStore}") }
      val gitStamp = snapshot?.let { runCatching { git.stamp(it.gitStore) }.getOrNull() }.orEmpty()
      val stamp = PerfectLocalProbeStamp(snapshotFile.exists(), snapshotFile.length(), snapshotFile.lastModified(),
        sourceHash, snapshot?.let(::sourceExists) ?: false, source?.length() ?: 0L, source?.lastModified() ?: 0L,
        corruptHash, snapshot?.sourceHash ?: knownHash, 0L, gitStamp)
      val referenced = snapshotFile.exists() || !knownHash.isNullOrEmpty()
      val coroutine = currentCoroutineContext()
      val healthy = localHealthProbe.healthy(stamp) {
        snapshot != null && corruptHash != snapshot.sourceHash && try {
          openSource(snapshot).use { it.healthy(snapshot.entries) { coroutine.ensureActive() } }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          false
        }
      }
      when {
        healthy -> {
          val checked = requireNotNull(snapshot)
          if (settings.read("knownSourceHash") != checked.sourceHash)
            settings.write("knownSourceHash", checked.sourceHash)
          if (settings.read("localCorruptAt") != "0") settings.write("localCorruptAt", "0")
          syncHistory.seedLastSuccess(checked.updatedAt)
          PerfectLocalStatus(PerfectLocalHealth.READY, checked.catalog)
        }
        referenced -> {
          snapshotCache = null
          val timestamp = settings.read("localCorruptAt")?.toLongOrNull()?.takeIf { it > 0 }
            ?: now().coerceAtLeast(1).also { settings.write("localCorruptAt", it.toString()) }
          PerfectLocalStatus(PerfectLocalHealth.CORRUPT, corruptAtMillis = timestamp)
        }
        else -> PerfectLocalStatus(PerfectLocalHealth.MISSING)
      }
    }
  }

  suspend fun catalog(
    refresh: Boolean = false,
    forceDownload: Boolean = false,
    styles: Set<String> = emptySet(),
    progress: (PerfectIconProgress) -> Unit = {},
  ): PerfectIconCatalog? = withContext(ioDispatcher) {
    mutex.withLock {
      val old = localSnapshot(reuseCached = !refresh)
      if (!refresh) return@withLock old?.catalog
      // A rejected local cooldown is not a new network attempt.
      if (retryAtMillis() > now()) throw PerfectIconCooldownException(retryAtMillis())
      syncHistory.started()
      try {
        val catalog = refreshGit(old, styles, progress, forceDownload).catalog
        settings.write("knownSourceHash", catalog.sourceHash)
        settings.write("corruptSourceHash", "")
        settings.write("localCorruptAt", "0")
        syncHistory.succeeded()
        catalog
      } catch (cancelled: CancellationException) {
        syncHistory.interrupted()
        throw cancelled
      } catch (interrupted: InterruptedException) {
        syncHistory.interrupted()
        throw interrupted
      } catch (failure: Exception) {
        syncHistory.failed()
        cooldownCause(failure)?.let {
          cooldown(it.retryAt)
          throw it
        }
        throw failure
      } finally {
        localHealthProbe.invalidate()
      }
    }
  }

  private fun cooldownCause(failure: Throwable): PerfectIconCooldownException? =
    generateSequence(failure) { it.cause?.takeUnless { cause -> cause === it } }.take(16)
      .filterIsInstance<PerfectIconCooldownException>().firstOrNull()

  private fun customStaticFile(id: String): File {
    require(PerfectCustomStatic.validId(id))
    return File(customStaticDir, "$id.zip")
  }

  private fun customStaticIds() = customStaticDir.listFiles().orEmpty().asSequence()
    .filter { it.isFile && it.extension == "zip" && PerfectCustomStatic.validId(it.nameWithoutExtension) }
    .map { it.nameWithoutExtension }.sorted().toList()

  internal suspend fun listCustomStatic() = withContext(ioDispatcher) { mutex.withLock { customStaticIds() } }

  internal suspend fun readCustomStatic(id: String) = withContext(ioDispatcher) {
    mutex.withLock { PerfectCustomStatic.read(customStaticFile(id)) }
  }

  internal suspend fun saveCustomStatic(id: String, pair: PerfectCustomStatic, create: Boolean) =
    withContext(ioDispatcher) {
      val coroutine = currentCoroutineContext()
      mutex.withLock {
        val file = customStaticFile(id)
        require(file.exists() != create)
        atomic(file, pair.archive()) { coroutine.ensureActive() }
        customStaticIds()
      }
    }

  internal suspend fun deleteCustomStatic(id: String) = withContext(ioDispatcher) {
    mutex.withLock {
      Files.deleteIfExists(customStaticFile(id).toPath())
      customStaticIds()
    }
  }

  suspend fun generate(
    options: PerfectIconOptions,
    installedNames: Set<String>,
    progress: (PerfectIconProgress) -> Unit,
  ): PerfectIconResult = withContext(ioDispatcher) {
    PerfectIconFormat.style(options.style)
    require(installedNames.size <= PerfectIconFormat.MAX_FILES)
    val installed = installedNames.toSet()
    mutex.withLock {
      progress(PerfectIconProgress(0, 0, "Reading local repository snapshot"))
      val style = options.style.ifEmpty { "default" }
      val snapshot = localSnapshot()?.takeIf { style in it.downloadedStyles }
      val coroutine = currentCoroutineContext()
      val verifiedBlobs = VerifiedBlobCache(MAX_IN_MEMORY_BLOB_BYTES)
      val customRejected = mutableListOf<String>()
      val custom = buildList {
        var size = 0L
        for (id in customStaticIds()) {
          if (options.installedOnly && id !in installed) continue
          coroutine.ensureActive()
          val pair = try {
            PerfectCustomStatic.read(customStaticFile(id))
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (interrupted: InterruptedException) {
            throw interrupted
          } catch (failure: Exception) {
            customRejected += "$id(${failure.message ?: failure.javaClass.simpleName})"
            continue
          }
          pair.layers().forEachIndexed { index, bytes ->
            size += bytes.size
            require(size <= PerfectIconFormat.MAX_PACK && this.size < PerfectIconFormat.MAX_FILES)
            val path = "$id/$index.png"
            val blob = PerfectIconBlob(path, PerfectIconFormat.sha(bytes), bytes.size.toLong(),
              PerfectCustomStatic.SOURCE_PREFIX + path)
            verifiedBlobs.putIfFits(blob.sha, bytes)
            val disk = blobFile(blob.sha)
            if (readVerifiedCachedBlob(blob) { coroutine.ensureActive() } == null) {
              atomic(disk, bytes, sync = false) { coroutine.ensureActive() }
            }
            add(blob)
          }
        }
      }
      require(snapshot != null || custom.isNotEmpty()) { "Download the Perfect Icons style first: $style" }
      fun branch(prefix: String) = branchEntries(snapshot?.entries.orEmpty(), prefix)
      val plan = PerfectIconFormat.plan(branch("icons"), branch("themes/$style/icons"),
        if (options.dynamic) branch("themes/common/layer_animating_icons") else emptyList(),
        if (options.dynamic) branch("themes/$style/layer_animating_icons") else emptyList(), options, installed,
        custom)
      require(!plan.isEmpty) { "No Perfect Icons match the supplied installed IDs" }
      val allBlobs = plan.allBlobs().toList()
      require(allBlobs.groupBy { it.sha }.values.all { it.map { blob -> blob.size }.distinct().size == 1 })
      val unique = allBlobs.distinctBy { it.sha }
      var extracted = 0
      var reused = 0
      val indexed = snapshot?.entries.orEmpty().associateBy { it.path }
      val source = snapshot?.let { openSource(it) }
      source.use { zip ->
        unique.forEachIndexed { index, blob ->
          coroutine.ensureActive()
          if (verifiedBlobs.get(blob.sha) != null) {
            reused++
          } else {
            val cached = readVerifiedCachedBlob(blob) { coroutine.ensureActive() }
            if (cached != null) {
              verifiedBlobs.putIfFits(blob.sha, cached)
              reused++
            } else {
              val bytes = sourceBytes(requireNotNull(zip), blob, requireNotNull(indexed[blob.source]))
              atomic(blobFile(blob.sha), bytes, sync = false) { coroutine.ensureActive() }
              verifiedBlobs.putIfFits(blob.sha, bytes)
              extracted++
            }
          }
          progress(PerfectIconProgress(index + 1, unique.size, blob.source))
        }
      }
      coroutine.ensureActive()
      fun readVerified(blob: PerfectIconBlob): ByteArray {
        return verifiedBlobs.get(blob.sha) ?: (readVerifiedCachedBlob(blob) { coroutine.ensureActive() }
          ?: throw IllegalArgumentException("Cached source icon integrity mismatch"))
      }
      val validated = PerfectIconFormat.validate(plan) { blob ->
        coroutine.ensureActive()
        readVerified(blob)
      }
      if (validated.ignoredUpstreamCount > 0 || validated.rejectedStatic.isNotEmpty() ||
        validated.rejectedDynamic.isNotEmpty() || customRejected.isNotEmpty()) {
        val samples = (validated.rejectedStatic.keys + validated.rejectedDynamic.keys).distinct()
          .take(5).joinToString(",")
        log("PerfectIcons quarantined ignored=${validated.ignoredUpstreamCount} " +
          "static=${validated.rejectedStatic.size} dynamic=${validated.rejectedDynamic.size} " +
          "custom=${customRejected.size}" + if (samples.isNotEmpty()) " samples=[$samples]" else "")
      }
      require(!validated.isEmpty) { "No complete Perfect Icons match the supplied installed IDs" }
      val mask = nativeMask()
      val transform = HyperOs4IconModule.transform(validated.hasLayerDirectory ||
        (options.staticNight && staticNightInputs(validated).isNotEmpty()), mask)
      val published = publish(snapshot?.sourceHash ?: "custom-static", options, validated, transform,
        revision = snapshot?.revision,
        renderProgress = { done, total ->
          progress(PerfectIconProgress(done, total, "source.static-night"))
        },
        read = ::readVerified)
      val file = published.file
      trimBlobs(unique.map { it.sha }.toSet())
      val derivedDynamicCount = published.derivedDynamicCount ?: if (options.staticNight && options.dynamic) {
        ZipFile(file).use { zip ->
          zip.entries().asSequence().count {
            it.name.startsWith("nightmode/layer_animating_icons/") && it.name.endsWith("/config.xml")
          }
        }
      } else 0
      PerfectIconResult(file, (validated.staticIds + validated.dynamicIds).size, validated.staticIds.size,
        validated.dynamicIds.size, extracted, reused, snapshot?.revision ?: "custom-static",
        rejectedDynamic = validated.rejectedDynamic.size,
        nightRevision = options.nightContract(),
        derivedDynamicCount = derivedDynamicCount)
    }
  }

  /** Catalog sample of the current style, independent of installed-app filtering or selection. */
  suspend fun previewArchive(options: PerfectIconOptions, limit: Int = 24): File = withContext(ioDispatcher) {
    PerfectIconFormat.style(options.style)
    val sampleLimit = limit.coerceIn(1, 60)
    mutex.withLock {
      val snapshot = localSnapshot() ?: throw IOException("Refresh the Perfect Icons repository before previewing")
      val style = options.style.ifEmpty { "default" }
      require(style in snapshot.downloadedStyles) { "Download the Perfect Icons style first: $style" }
      val mask = nativeMask()
      val identity = "$LAYER_CONTRACT\n${HyperOs4IconModule.cacheIdentity(mask)}\npreview\n${snapshot.sourceHash}\n$style\n${options.dynamic}\n$sampleLimit" +
        if (options.staticNight) "\n${options.nightContract()}" else ""
      val key = PerfectIconFormat.sha(identity.toByteArray(Charsets.UTF_8)).take(24)
      val destination = File(previewDir, "preview-${snapshot.sourceHash.take(12)}-$key.zip")
      val proof = File(previewDir, "${destination.name}.sha256")
      val coroutine = currentCoroutineContext()
      if (destination.isFile && destination.length() in 1..MAX_PREVIEW_FILE &&
        proof.isFile && proof.length() == 64L && previewHash(destination) == proof.readText(Charsets.US_ASCII)) {
        coroutine.ensureActive()
        return@withLock destination
      }
      fun branch(prefix: String) = branchEntries(snapshot.entries, prefix)
      val base = branch("icons")
      val themed = branch("themes/$style/icons")
      val common = if (options.dynamic) branch("themes/common/layer_animating_icons") else emptyList()
      val dynamic = if (options.dynamic) branch("themes/$style/layer_animating_icons") else emptyList()
      val catalogPlan = PerfectIconFormat.plan(base, themed, common, dynamic,
        options.copy(installedOnly = false), emptySet())
      val ids = (catalogPlan.staticIcons.keys + catalogPlan.dynamicGroups.keys).toSortedSet()
      val preferred = listOf("com.miui.gallery", "com.android.settings", "com.android.contacts",
        "com.android.phone", "com.android.mms", "com.android.calendar", "com.android.deskclock", "com.xiaomi.calendar")
      val ordered = preferred.filter { it in ids } + (ids - preferred.toSet())
      require(ordered.isNotEmpty()) { "No Perfect Icons are available for this preview" }
      previewDir.mkdirs()
      // Preview is strictly bounded to 32 MiB; keep verified blobs in memory per candidate batch.
      val indexed = snapshot.entries.associateBy { it.path }
      var cursor = 0
      var selectedPlan: PerfectIconPlan? = null
      var selectedCache: VerifiedBlobCache? = null
      openSource(snapshot).use { zip ->
        while (cursor < ordered.size) {
          val batch = ordered.subList(cursor, minOf(ordered.size, cursor + sampleLimit)).toSet()
          val firstBatch = cursor == 0
          cursor += batch.size
          val candidatePlan = PerfectIconFormat.plan(base, themed, common, dynamic,
            options.copy(installedOnly = true), batch)
          val previewBlobs = candidatePlan.allBlobs().toList()
          if (previewBlobs.isEmpty()) continue
          if (previewBlobs.size > 2048 || previewBlobs.sumOf { it.size } > MAX_PREVIEW_BYTES) {
            if (firstBatch) throw IllegalArgumentException("Perfect Icons preview exceeds the 32 MiB / 2048-resource limit")
            continue
          }
          val batchCache = VerifiedBlobCache(MAX_PREVIEW_BYTES + 1024 * 1024)
          previewBlobs.distinctBy { it.sha }.forEach { blob ->
            coroutine.ensureActive()
            if (batchCache.get(blob.sha) == null) {
              val bytes = readVerifiedCachedBlob(blob) { coroutine.ensureActive() }
                ?: sourceBytes(zip, blob, requireNotNull(indexed[blob.source]))
              batchCache.putIfFits(blob.sha, bytes)
            }
          }
          fun batchRead(blob: PerfectIconBlob): ByteArray =
            requireNotNull(batchCache.get(blob.sha)) { "Missing verified preview blob" }
          val candidateValidated = PerfectIconFormat.validate(candidatePlan) { blob ->
            coroutine.ensureActive()
            batchRead(blob)
          }
          if (!candidateValidated.isEmpty) {
            selectedPlan = candidateValidated
            selectedCache = batchCache
            break
          }
        }
      }
      val validated = selectedPlan ?: throw IllegalArgumentException("No complete Perfect Icons are available for this preview")
      val activeCache = requireNotNull(selectedCache)
      fun read(blob: PerfectIconBlob): ByteArray =
        requireNotNull(activeCache.get(blob.sha)) { "Missing verified preview blob" }
      val written = writeArchive(destination, validated, HyperOs4IconModule.transform(validated.hasLayerDirectory ||
        (options.staticNight && staticNightInputs(validated).isNotEmpty()), mask),
        maxFile = MAX_PREVIEW_FILE, options = options, read = ::read)
      atomic(proof, written.digest.toByteArray(Charsets.US_ASCII)) { coroutine.ensureActive() }
      // Preview retention never touches generated publications or shared blob-cache entries.
      previewDir.listFiles().orEmpty().filter { it != destination && it.extension == "zip" }
        .sortedByDescending { it.lastModified() }.drop(3).forEach {
          it.delete()
          File(previewDir, "${it.name}.sha256").delete()
        }
      destination
    }
  }

  /**
   * Full local footprint, including protected source/catalog/publications; no download lock or decoding.
   * Concurrent writes may change this snapshot; traversal failures are reported through complete.
   */
  internal suspend fun storageUsage(): DiskCacheUsage = withContext(ioDispatcher) {
    val coroutine = currentCoroutineContext()
    coroutine.ensureActive()
    measureDiskCache(root) { coroutine.ensureActive() }
  }

  /** Exactly the bytes clearDownloadCache can remove; usable repository/publications are excluded. */
  suspend fun cacheBytes(): Long = withContext(ioDispatcher) {
    mutex.withLock {
      val coroutine = currentCoroutineContext()
      root.walkTopDown().filter(::clearable).sumOf {
        coroutine.ensureActive()
        it.length()
      }
    }
  }

  /** Keep the usable source/catalog and completed outputs, so generation remains offline. */
  suspend fun clearDownloadCache(): Long = withContext(ioDispatcher) {
    mutex.withLock {
      val coroutine = currentCoroutineContext()
      var freed = 0L
      root.walkTopDown().filter(::clearable).forEach {
        coroutine.ensureActive()
        val size = it.length()
        if (it.delete()) freed += size
      }
      freed
    }
  }

  private fun resourceDirectories() = listOf(File(root, "git"), sourceDir, blobsDir, previewDir,
    renderedDir, publicationProofDir, File(root, "trees"))

  internal suspend fun resourceBytes(): Long = withContext(ioDispatcher) {
    mutex.withLock {
      val coroutine = currentCoroutineContext()
      resourceDirectories().sumOf { measureDiskCache(it) { coroutine.ensureActive() }.total } +
        snapshotFile.length()
    }
  }

  /** Confirmed source removal is serialized with all readers and never deletes generated exports. */
  internal suspend fun deleteResources(): Long = withContext(ioDispatcher) {
    mutex.withLock {
      currentCoroutineContext().ensureActive()
      deleteResourcesLocked()
    }
  }

  private suspend fun deleteResourcesLocked(): Long = nonCancellable {
    val before = resourceDirectories().sumOf { measureDiskCache(it).total } + snapshotFile.length()
    require(!snapshotFile.exists() || snapshotFile.delete()) { "Cannot remove Perfect Icons source index" }
    snapshotCache = null
    fallbackIndex = null
    localHealthProbe.invalidate()
    git.clearCache()
    settings.write("knownSourceHash", "")
    settings.write("corruptSourceHash", "")
    settings.write("localCorruptAt", "0")
    settings.write("retryAt", "0")
    settings.write("gitRemote", "")
    settings.write("syncHistoryV1", "{}")
    var complete = true
    resourceDirectories().forEach { if (it.exists() && !it.deleteRecursively()) complete = false }
    require(complete) { "Some Perfect Icons resources could not be removed; try again" }
    before
  }

  /** Rebuild only the remaining local graph; removal never needs the upstream repository. */
  internal suspend fun removeStyles(
    styles: Set<String>,
    progress: (PerfectIconProgress) -> Unit = {},
  ): Long = withContext(ioDispatcher) {
    mutex.withLock {
      require(styles.isNotEmpty())
      styles.forEach(PerfectIconFormat::style)
      val old = localSnapshot() ?: return@withLock 0L
      val removed = styles.intersect(old.downloadedStyles.toSet())
      if (removed.isEmpty()) return@withLock 0L
      val remaining = old.downloadedStyles.toSet() - removed
      if (remaining.isEmpty()) return@withLock deleteResourcesLocked()
      val coroutine = currentCoroutineContext()
      val paths = PerfectIconSelection.paths(old.entries.map { it.path }, remaining)
      val entries = old.entries.filter { it.path in paths }
      require(entries.isNotEmpty())
      val before = resourceDirectories().sumOf { measureDiskCache(it) { coroutine.ensureActive() }.total } +
        snapshotFile.length()
      val retained = git.retain(old.gitStore, entries, progress)
      var published = false
      try {
        coroutine.ensureActive()
        require(retained.store.matches(Regex("[a-zA-Z0-9-]{1,80}")) &&
          retained.store != old.gitStore && git.exists(retained.store) &&
          retained.storedBytes in 0..limits.compressed)
        val snapshot = old.copy(entries = entries, downloadedStyles = remaining.sorted(),
          sourceHash = graphHash(entries, remaining), gitStore = retained.store,
          archiveBytes = retained.storedBytes, count = iconCount(entries, remaining))
        val encoded = snapshot.json().toString().toByteArray(Charsets.UTF_8)
        require(encoded.size <= MAX_META)
        atomic(snapshotFile, encoded) { coroutine.ensureActive() }
        snapshotCache = null
        published = true
        fallbackIndex = null
        localHealthProbe.invalidate()
        settings.write("knownSourceHash", snapshot.sourceHash)
        settings.write("corruptSourceHash", "")
        nonCancellable {
          val _ = runCatching { git.published(snapshot.gitStore, snapshot.revision) }
          // These are rebuildable copies; remaining source objects are already durable.
          listOf(blobsDir, previewDir, renderedDir, File(root, "trees")).forEach { it.deleteRecursively() }
        }
        val after = resourceDirectories().sumOf { measureDiskCache(it).total } + snapshotFile.length()
        (before - after).coerceAtLeast(0)
      } finally {
        if (!published && retained.store != old.gitStore && retained.store.matches(Regex("[a-zA-Z0-9-]{1,80}")))
          File(root, "git/${retained.store}").deleteRecursively()
      }
    }
  }

  private fun clearable(file: File): Boolean = file.isFile &&
    (file.parentFile == blobsDir || file.parentFile == renderedDir || file.parentFile == publicationProofDir ||
      file.toPath().startsWith(previewDir.toPath()) ||
      file.toPath().startsWith(File(root, "trees").toPath()) || file.name.endsWith(".part") ||
      isGitStagingFile(file))

  private fun isGitStagingFile(file: File): Boolean {
    val gitRoot = File(root, "git")
    val parent = file.parentFile ?: return false
    if (parent.parentFile != gitRoot) return false
    return !File(parent, "tip").exists() && !File(parent, "active").exists()
  }

  private data class Snapshot(
    val revision: String,
    val sourceHash: String,
    val archiveBytes: Long,
    val entries: List<PerfectIconSourceEntry>,
    val styles: List<String>,
    val updatedAt: Long,
    val downloadedAt: Long,
    val count: Int,
    val upToDate: Boolean,
    val gitStore: String,
    val downloadedStyles: List<String> = styles,
    val remoteCommittedAt: Long = 0,
    val remoteSubject: String = "",
    val transferredBytes: Long = 0,
  ) {
    fun json(): JSONObject = JSONObject().put("version", 3)
      .put("revision", revision).put("sourceHash", sourceHash)
      .put("archiveBytes", archiveBytes).put("styles", JSONArray(styles)).put("updatedAt", updatedAt)
      .put("downloadedAt", downloadedAt).put("count", count).put("upToDate", upToDate)
      .put("gitStore", gitStore).put("downloadedStyles", JSONArray(downloadedStyles))
      .put("remoteCommittedAt", remoteCommittedAt).put("remoteSubject", remoteSubject)
      .put("transferredBytes", transferredBytes)
      .put("entries", JSONArray(entries.map { JSONArray(listOf(it.path, it.sha, it.size, it.crc)) }))
  }

  private val Snapshot.catalog: PerfectIconCatalog
    get() {
      // Old snapshots already contain this index; no resource-tree walk or redownload is needed.
      val sizeKey = "$sourceHash\n${downloadedStyles.joinToString("\n")}"
      val sizes = styleSizeCache?.takeIf { it.first == sizeKey }?.second ?: run {
        val byPath = entries.associateBy { it.path }
        val paths = byPath.keys.toList()
        downloadedStyles.associateWith { style ->
          val objects = HashMap<String, Long>()
          val sharedObjects = HashSet<String>()
          val selectedStyle = style.ifEmpty { "default" }
          PerfectIconSelection.paths(paths, setOf(selectedStyle)).forEach { path ->
            val entry = byPath.getValue(path)
            val previous = objects.putIfAbsent(entry.sha, entry.size)
            require(previous == null || previous == entry.size) { "Inconsistent resource object size" }
            if (!path.startsWith("themes/$selectedStyle/")) sharedObjects += entry.sha
          }
          val bytes = objects.values.fold(0L, Math::addExact)
          val sharedBytes = sharedObjects.fold(0L) { sum, sha -> Math.addExact(sum, objects.getValue(sha)) }
          PerfectIconStyleDetails(bytes = bytes, ownBytes = bytes - sharedBytes, sharedBytes = sharedBytes)
        }.also { styleSizeCache = sizeKey to it }
      }
      return PerfectIconCatalog(revision, styles, updatedAt, count, downloadedAt, sourceHash,
        upToDate, archiveBytes, downloadedStyles, remoteCommittedAt, remoteSubject, transferredBytes,
        true, sizes)
    }

  private fun localSnapshot(reuseCached: Boolean = false): Snapshot? = runCatching {
    val stamp = localFileStamp(snapshotFile)
    require(stamp.size <= MAX_META)
    val snapshot = snapshotCache?.takeIf { reuseCached && it.first == stamp }?.second ?: parseSnapshot()
    require(sourceExists(snapshot))
    if (snapshotCache?.second !== snapshot) snapshotCache = stamp to snapshot
    snapshot
  }.onFailure { snapshotCache = null }.getOrNull()

  private fun parseSnapshot(): Snapshot {
    val json = JSONObject(snapshotFile.readText(Charsets.UTF_8))
    require(json.getInt("version") == 3)
    val revision = json.getString("revision")
    require(revision.isEmpty() || revision.matches(Regex("[0-9a-f]{40}")))
    val sourceHash = json.getString("sourceHash")
    require(sourceHash.matches(Regex("[0-9a-f]{64}")))
    val styles = json.getJSONArray("styles")
    require(styles.length() in 1..256)
    val entries = json.getJSONArray("entries")
    require(entries.length() in 1..limits.entries)
    val paths = hashSetOf<String>()
    val available = (0 until styles.length()).map { styles.getString(it).also(PerfectIconFormat::style) }.sorted()
    require(available.distinct().size == available.size)
    val store = json.getString("gitStore").also { require(it.matches(Regex("[a-zA-Z0-9-]{1,80}"))) }
    val downloaded = json.getJSONArray("downloadedStyles").let { array ->
      require(array.length() in 1..256)
      (0 until array.length()).map { array.getString(it).also(PerfectIconFormat::style) }.sorted()
        .also { require(it.distinct().size == it.size && available.containsAll(it)) }
    }
    val snapshot = Snapshot(revision, sourceHash, json.getLong("archiveBytes"),
      (0 until entries.length()).map { index ->
        val entry = entries.getJSONArray(index)
        val path = entry.getString(0)
        PerfectIconFormat.safePath(path)
        require(paths.add(path))
        val sha = entry.getString(1)
        require(sha.matches(Regex("[0-9a-f]{40}")))
        val size = entry.getLong(2).also { require(it in 0..limits.expanded) }
        val crc = entry.getLong(3).also { require(it in 0..0xffffffffL) }
        PerfectIconSourceEntry(path, sha, size, crc)
      },
      Collections.unmodifiableList(available),
      json.getLong("updatedAt").also { require(it >= 0) },
      json.getLong("downloadedAt").also { require(it >= 0) },
      json.getInt("count").also { require(it in 0..limits.entries) },
      json.optBoolean("upToDate", false), store, Collections.unmodifiableList(downloaded),
      json.optLong("remoteCommittedAt", 0).also { require(it >= 0) },
      json.optString("remoteSubject", "").take(1024),
      json.optLong("transferredBytes", 0).also { require(it >= 0) })
    require(snapshot.entries.sumOf { it.size } <= limits.expanded)
    require(snapshot.archiveBytes in 0..limits.compressed)
    return snapshot
  }

  private fun sourceExists(snapshot: Snapshot): Boolean = git.exists(snapshot.gitStore)

  private fun openSource(snapshot: Snapshot): PerfectGitReader {
    val delegate = git.open(snapshot.gitStore)
    return object : PerfectGitReader {
      override fun read(entry: PerfectIconSourceEntry, check: () -> Unit): ByteArray = try {
        delegate.read(entry, check)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (interrupted: InterruptedException) {
        throw interrupted
      } catch (failure: Exception) {
        localHealthProbe.invalidate()
        settings.write("corruptSourceHash", snapshot.sourceHash)
        throw failure
      }
      override fun healthy(entries: List<PerfectIconSourceEntry>, check: () -> Unit): Boolean =
        delegate.healthy(entries, check)
      override fun close() = delegate.close()
    }
  }

  private suspend fun refreshGit(
    old: Snapshot?, requestedStyles: Set<String>, progress: (PerfectIconProgress) -> Unit, repair: Boolean,
  ): Snapshot {
    val coroutine = currentCoroutineContext()
    val selected = requestedStyles.ifEmpty { setOf(options().style.ifEmpty { "default" }) }
    selected.forEach(PerfectIconFormat::style)
    require(selected.size <= 256)
    val retained = old?.downloadedStyles?.toSet().orEmpty()
    var fetched = git.fetch(old?.gitStore, repair, retained + selected, progress)
    val pendingStores = mutableSetOf(fetched.store)
    var published = false
    try {
      coroutine.ensureActive()
      require(fetched.remote.revision.matches(Regex("[0-9a-f]{40}")))
      require(fetched.store.matches(Regex("[a-zA-Z0-9-]{1,80}")) && git.exists(fetched.store))
      require(fetched.availableStyles.size in 1..256 && fetched.downloadedStyles.isNotEmpty() &&
        fetched.downloadedStyles.size <= 256 && fetched.availableStyles.containsAll(fetched.downloadedStyles) &&
        fetched.downloadedStyles.containsAll(selected))
      fetched.availableStyles.forEach(PerfectIconFormat::style)
      require(fetched.entries.size in 1..limits.entries && fetched.storedBytes in 0..limits.compressed &&
        fetched.transferredBytes >= 0 && fetched.remote.committedAt >= 0)
      val paths = hashSetOf<String>()
      var expanded = 0L
      fetched.entries.sortedBy { it.path }.forEach { entry ->
        coroutine.ensureActive()
        PerfectIconFormat.safePath(entry.path)
        require(paths.add(entry.path) && entry.sha.matches(Regex("[0-9a-f]{40}")))
        require(entry.path.startsWith("icons/") ||
          entry.path.startsWith("themes/common/layer_animating_icons/") ||
          fetched.downloadedStyles.any { entry.path.startsWith("themes/$it/") })
        require(entry.size in 0..PerfectIconFormat.MAX_BLOB.toLong() && entry.size <= limits.expanded - expanded)
        expanded += entry.size
      }
      if (old != null && old.revision != fetched.remote.revision &&
        git.maintenanceNeeded(fetched.store, expanded)) {
        val compacted = git.retain(fetched.store, fetched.entries, progress)
        pendingStores.add(compacted.store)
        fetched = fetched.copy(store = compacted.store, storedBytes = compacted.storedBytes)
      }
      val count = iconCount(fetched.entries, fetched.downloadedStyles.toSet())
      require(count > 0) { "Perfect Icons source lacks usable icon resources" }
      val hash = graphHash(fetched.entries, fetched.downloadedStyles.toSet())
      val checkedAt = now()
      val snapshot = Snapshot(fetched.remote.revision, hash, fetched.storedBytes, fetched.entries,
        fetched.availableStyles.sorted(), checkedAt,
        if (hash == old?.sourceHash) old.downloadedAt else checkedAt, count, hash == old?.sourceHash,
        fetched.store, fetched.downloadedStyles.sorted(), fetched.remote.committedAt,
        fetched.remote.subject.take(1024), fetched.transferredBytes)
      val encoded = snapshot.json().toString().toByteArray(Charsets.UTF_8)
      require(encoded.size <= MAX_META) { "Perfect Icons source index exceeds its size limit" }
      atomic(snapshotFile, encoded) { coroutine.ensureActive() }
      snapshotCache = null
      published = true
      fallbackIndex = null
      // The pointer is durable. Housekeeping must not turn this successful publication into a failed sync.
      val _ = runCatching { git.published(snapshot.gitStore, snapshot.revision) }
      val _ = runCatching { saveRemote(fetched.remote) }
      sourceDir.listFiles().orEmpty().filter { it.isFile && it.extension == "zip" }.forEach { it.delete() }
      return snapshot
    } finally {
      if (!published) pendingStores.filter {
        it != old?.gitStore && it.matches(Regex("[a-zA-Z0-9-]{1,80}"))
      }.forEach { File(root, "git/$it").deleteRecursively() }
    }
  }

  private fun graphHash(entries: List<PerfectIconSourceEntry>, styles: Set<String>): String {
    val identity = MessageDigest.getInstance("SHA-256")
    entries.sortedBy { it.path }.forEach {
      identity.update("${it.path}\u0000${it.sha}\u0000${it.size}\n".toByteArray(Charsets.UTF_8))
    }
    styles.sorted().forEach { identity.update("style:$it\n".toByteArray(Charsets.UTF_8)) }
    return identity.digest().joinToString("") { "%02x".format(it) }
  }

  private fun branchEntries(
    entries: List<PerfectIconSourceEntry>,
    prefix: String,
    check: () -> Unit = {},
  ): List<PerfectIconBlob> = entries.mapNotNull {
    check()
    if (it.path.startsWith("$prefix/"))
      PerfectIconBlob(it.path.removePrefix("$prefix/"), it.sha, it.size, it.path) else null
  }

  private fun iconCount(entries: List<PerfectIconSourceEntry>, styles: Set<String>): Int {
    val base = branchEntries(entries, "icons")
    val common = branchEntries(entries, "themes/common/layer_animating_icons")
    return styles.maxOf { style ->
      val static = branchEntries(entries, "themes/$style/icons")
      val dynamic = branchEntries(entries, "themes/$style/layer_animating_icons")
      val plan = PerfectIconFormat.plan(base, static, common, dynamic,
        PerfectIconOptions(style = style, installedOnly = false, dynamic = true), emptySet())
      (plan.staticIds + plan.dynamicIds).size
    }
  }

  private fun cooldown(until: Long) {
    settings.write("cooldownSource", COOLDOWN_SOURCE)
    settings.write("retryAt", until.toString())
  }

  private fun blobFile(sha: String): File {
    require(sha.matches(Regex("[0-9a-f]{40}")))
    return File(blobsDir, sha)
  }

  private fun trimBlobs(active: Set<String>) {
    val files = blobsDir.listFiles().orEmpty().filter { it.isFile }
    var bytes = files.sumOf { it.length() }
    files.filter { it.name !in active }.sortedBy { it.lastModified() }.forEach {
      if (bytes > PerfectIconFormat.MAX_PACK) {
        val size = it.length()
        if (it.delete()) bytes -= size
      }
    }
  }

  private fun staticNightInputs(plan: PerfectIconPlan): Map<String, List<PerfectIconBlob>> =
    plan.staticIcons.entries.mapNotNull { (name, entry) ->
      // Even quiet-only configured groups retain their original native mode selectors.
      if (name in plan.dynamicGroups) null else entry.nightInputs()?.let { name to it }
    }.toMap()

  private data class ArchiveWriteResult(val digest: String, val derivedDynamicCount: Int)
  private data class PublishResult(val file: File, val derivedDynamicCount: Int?)
  private data class ExpectedZipEntry(val size: Long, val crc: Long, val method: Int)
  private sealed interface DynamicGroupOutput {
    data object Original : DynamicGroupOutput
    data class Derived(
      val live: Map<String, ByteArray>,
      val night: Map<String, ByteArray>,
    ) : DynamicGroupOutput
  }

  private fun staticPair(
    inputs: List<PerfectIconBlob>, check: () -> Unit,
    read: (PerfectIconBlob) -> ByteArray,
    nativeViewport: Boolean = false,
    nativeNightComposition: Boolean = false,
    renderLocks: ConcurrentHashMap<String, Any>? = null,
  ): PerfectStaticPair {
    val identity = "${PerfectStaticNightRenderer.REVISION}\n" +
      "${PerfectNightPixels.REVISION}\n" +
      "${PerfectStaticNightRenderer.EQUIVALENT_LAYER_POLICY}\n${inputs.size}\n" +
      inputs.joinToString("\n") { it.sha } +
      (if (nativeViewport) "\nnative-adaptive-viewport-1" else "") +
      (if (nativeNightComposition) "\nnative-night-composition-1:${PerfectDynamicNight.REVISION}" else "")
    val key = PerfectIconFormat.sha(identity.toByteArray())
    val lock = renderLocks?.computeIfAbsent("static:$key") { Any() } ?: Any()
    return synchronized(lock) {
      val file = File(renderedDir, "$key.zip")
      if (file.isFile && file.length() in 1..(9L * 1024 * 1024)) {
        try {
          ZipFile(file).use { zip ->
            require(zip.size() == 3)
            fun bytes(path: String, max: Int): ByteArray {
              val entry = requireNotNull(zip.getEntry(path))
              require(entry.size in 1..max.toLong())
              return zip.getInputStream(entry).use { it.readNBytes(max + 1) }.also {
                require(it.size.toLong() == entry.size)
              }
            }
            val proof = JSONObject(bytes("proof.json", 1024).toString(Charsets.UTF_8))
            val pair = PerfectStaticPair(bytes("day.png", 4 * 1024 * 1024), bytes("night.png", 4 * 1024 * 1024))
            require(proof.getString("key") == key &&
              proof.getString("day") == PerfectIconFormat.sha(pair.day) &&
              proof.getString("night") == PerfectIconFormat.sha(pair.night))
            GeneratedIconPng.validate(pair.day, 512)
            GeneratedIconPng.validate(pair.night, 512)
            check()
            file.setLastModified(now())
            return@synchronized pair
          }
        } catch (failure: Exception) {
          if (failure is CancellationException || failure is InterruptedException) throw failure
        }
      }
      check()
      val source = inputs.map { blob ->
        check()
        read(blob)
      }
      // Shape belongs to the final compositor. Baking it here prevents reversible mask comparisons.
      val pair = if (nativeViewport) {
        requireNotNull(nativeCompositeRenderer) { "Native composite renderer unavailable" }(source, check)
      } else if (source.size == 3 && nativeNightComposition && nativeSnapshotRenderer != null) {
        nativeSnapshotRenderer.invoke(source[0], source.drop(1), check)
      } else if (source.size == 3 && staticEquivalentRenderer != null) {
        staticEquivalentRenderer.invoke(source[0], source.drop(1), null, check)
      } else {
        val primary = if (source.size == 3) source.take(1) else source
        requireNotNull(staticRenderer) { "Static night renderer unavailable" }(primary, null, check)
      }
      GeneratedIconPng.validate(pair.day, 512)
      GeneratedIconPng.validate(pair.night, 512)
      renderedDir.mkdirs()
      val temporary = File(renderedDir, ".$key.${UUID.randomUUID()}.part")
      try {
        ZipOutputStream(BufferedOutputStream(temporary.outputStream(), 32 * 1024)).use { zip ->
          val proof = JSONObject().put("key", key).put("day", PerfectIconFormat.sha(pair.day))
            .put("night", PerfectIconFormat.sha(pair.night)).toString().toByteArray()
          for ((path, bytes) in mapOf("day.png" to pair.day, "night.png" to pair.night, "proof.json" to proof)) {
            check()
            zip.putNextEntry(ZipEntry(path).apply {
              time = 0
              method = ZipEntry.STORED
              size = bytes.size.toLong()
              compressedSize = size
              crc = CRC32().apply { update(bytes) }.value
            })
            zip.write(bytes)
            zip.closeEntry()
          }
        }
        check()
        move(temporary, file)
      } finally {
        temporary.delete()
      }
      pair
    }
  }

  private fun trimRendered() {
    val files = renderedDir.listFiles().orEmpty().filter { it.extension == "zip" }
    var bytes = files.sumOf { it.length() }
    for (file in files.sortedBy { it.lastModified() }) {
      if (bytes <= 256L * 1024 * 1024) break
      val size = file.length()
      if (file.delete()) bytes -= size
    }
  }

  private suspend fun publish(
    sourceHash: String,
    options: PerfectIconOptions,
    plan: PerfectIconPlan,
    transform: ByteArray,
    revision: String? = null,
    renderProgress: (Int, Int) -> Unit,
    read: (PerfectIconBlob) -> ByteArray = { blob ->
      readVerifiedCachedBlob(blob) { } ?: throw IllegalArgumentException("Cached source icon integrity mismatch")
    },
  ): PublishResult {
    outputDir.mkdirs()
    val packVersion = os.kei.hyper.home.iconpack.KeiHomePackVersion.format(now(), revision = revision)
    val identity = buildString {
      append(LAYER_CONTRACT).append('\n').append(HyperOs4IconModule.REVISION).append('\n').append(PerfectIconFormat.sha(transform)).append('\n')
      append(os.kei.hyper.home.iconpack.KeiHomePackVersion.appVersion).append('\n')
      append(sourceHash).append('\n').append(options.style.ifEmpty { "default" })
      append('\n').append(options.dynamic).append('\n')
      if (options.staticNight) append(options.nightContract()).append('\n')
      append(listOf(staticRenderer != null, staticEquivalentRenderer != null,
        nativeSnapshotRenderer != null, dynamicNightRenderer != null).joinToString(":")).append('\n')
      plan.files.forEach { (path, blob) ->
        append(path).append('\u0000').append(blob.sha)
        if (blob.source.startsWith(PerfectCustomStatic.SOURCE_PREFIX)) append('\u0000').append("custom")
        append('\n')
      }
    }
    val key = PerfectIconFormat.sha(identity.toByteArray(Charsets.UTF_8)).take(24)
    val destination = File(outputDir, "perfect-${sourceHash.take(12)}-$key.zip")
    val proofs = publicationProofDir.apply { mkdirs() }
    val proof = File(proofs, "${destination.name}.sha256")
    val coroutine = currentCoroutineContext()
    if (Files.isRegularFile(destination.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) &&
      destination.length() in 1..os.kei.hyper.home.iconpack.IconPackBudgets.ARCHIVE_BYTES &&
      Files.isRegularFile(proof.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS) && proof.length() == 64L &&
      previewHash(destination, os.kei.hyper.home.iconpack.IconPackBudgets.ARCHIVE_BYTES) ==
      proof.readText(Charsets.US_ASCII)) {
      coroutine.ensureActive()
      return PublishResult(destination, derivedDynamicCount = null)
    }
    val metadata = os.kei.hyper.home.iconpack.IconThemeMetadata(
      title = null,
      version = packVersion,
      author = "Perfect Icons",
    )
    val written = writeArchive(destination, plan, transform, options = options,
      metadata = metadata, renderProgress = renderProgress, read = read)
    atomic(proof, written.digest.toByteArray(Charsets.US_ASCII)) { coroutine.ensureActive() }
    proofs.listFiles().orEmpty().filter { it.extension == "sha256" }
      .sortedByDescending { it.lastModified() }.drop(64).forEach { it.delete() }
    return PublishResult(destination, written.derivedDynamicCount)
  }

  private suspend fun writeArchive(
    destination: File,
    plan: PerfectIconPlan,
    transform: ByteArray,
    maxFile: Long = os.kei.hyper.home.iconpack.IconPackBudgets.ARCHIVE_BYTES,
    options: PerfectIconOptions = PerfectIconOptions(),
    metadata: os.kei.hyper.home.iconpack.IconThemeMetadata? = null,
    renderProgress: (Int, Int) -> Unit = { _, _ -> },
    read: (PerfectIconBlob) -> ByteArray,
  ): ArchiveWriteResult {
    val temporary = File(destination.parentFile, ".${UUID.randomUUID()}.part")
    val coroutine = currentCoroutineContext()
    val generated = buildMap {
      put("transform_config.xml", transform)
      metadata?.let { put(os.kei.hyper.home.iconpack.IconThemeMetadata.PATH, it.encode()) }
    }
    generated.forEach { (path, bytes) ->
      if (path.endsWith(".xml", true)) PerfectIconFormat.xml(bytes)
    }
    val adapted = linkedSetOf<String>()
    val nightInputs = if (options.staticNight) staticNightInputs(plan) else emptyMap()
    val dynamicNight = options.staticNight && dynamicNightRenderer != null
    val expected = linkedMapOf<String, ExpectedZipEntry>()
    val archiveDigest = MessageDigest.getInstance("SHA-256")
    val workers = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
    val renderPermits = Semaphore(workers)
    val renderLocks = ConcurrentHashMap<String, Any>()
    var derivedDynamicCount = 0
    try {
      FileOutputStream(temporary).use { output ->
        val buffered = BufferedOutputStream(output, 64 * 1024)
        DigestOutputStream(buffered, archiveDigest).use { hashing ->
          ZipOutputStream(PerfectIconOutputLimit(hashing, maxFile) { coroutine.ensureActive() },
            Charsets.UTF_8).use { zip ->
            fun entry(path: String, bytes: ByteArray) {
              coroutine.ensureActive()
              check(path !in expected) { "Duplicate generated icon entry" }
              val crcValue = CRC32().apply { update(bytes) }.value
              val isPng = path.endsWith(".png", true)
              val method = if (isPng) ZipEntry.STORED else ZipEntry.DEFLATED
              expected[path] = ExpectedZipEntry(bytes.size.toLong(), crcValue, method)
              zip.putNextEntry(ZipEntry(path).apply {
                time = 0
                if (isPng) {
                  this.method = ZipEntry.STORED
                  size = bytes.size.toLong()
                  compressedSize = size
                  crc = crcValue
                }
              })
              zip.write(bytes)
              zip.closeEntry()
            }
            generated.forEach { (path, bytes) -> entry(path, bytes) }
            plan.staticIcons.forEach { (name, icon) ->
              val replacedByNight = name in nightInputs
              val root = "res/drawable-xxhdpi/$name"
              if (!replacedByNight) {
                icon.flat?.let { entry("$root.png", read(it)) }
              }
              if (!replacedByNight || !options.useFixedDark) {
                icon.layers?.let {
                  entry("$root/0.png", read(it.background))
                  entry("$root/1.png", read(it.foreground))
                }
              }
            }
            if (!dynamicNight) {
              plan.dynamicGroups.forEach { (name, group) ->
                val prefix = "layer_animating_icons/$name/"
                group.resources.forEach { (relative, blob) ->
                  entry("$prefix$relative", read(blob))
                }
              }
            }
            // Bounded chunked parallel static-night rendering -> deterministic sorted ZIP writes.
            var renderedStatic = 0
            for (batch in nightInputs.entries.toList().chunked(workers * 4)) {
              coroutine.ensureActive()
              val pairs = coroutineScope {
                batch.map { (name, inputs) ->
                  async(computeDispatcher) {
                    renderPermits.withPermit {
                      val workerCtx = currentCoroutineContext()
                      workerCtx.ensureActive()
                      try {
                        name to staticPair(inputs, { workerCtx.ensureActive() }, read, renderLocks = renderLocks)
                      } catch (cancelled: CancellationException) {
                        throw cancelled
                      } catch (interrupted: InterruptedException) {
                        throw interrupted
                      } catch (failure: Exception) {
                        log("PerfectIcons static-night skipped for $name: ${failure.message}")
                        name to null
                      }
                    }
                  }
                }.awaitAll()
              }
              for ((name, pair) in pairs) {
                if (pair != null) adapted.add(name)
                if (pair == null) {
                  val icon = plan.staticIcons.getValue(name)
                  val root = "res/drawable-xxhdpi/$name"
                  icon.flat?.let { entry("$root.png", read(it)) }
                  if (options.useFixedDark) {
                    icon.layers?.let {
                      entry("$root/0.png", read(it.background))
                      entry("$root/1.png", read(it.foreground))
                    }
                  }
                } else if (options.useFixedDark) {
                  entry("res/drawable-xxhdpi/$name.png", pair.night)
                } else {
                  NativeDayNightIcon.artworkEntries(name, pair.day, pair.night).forEach { (path, bytes) ->
                    entry(path, bytes)
                  }
                }
                renderedStatic++
                renderProgress(renderedStatic, nightInputs.size)
              }
            }
            // Bounded chunked parallel dynamic-night rendering -> deterministic sorted ZIP writes.
            if (dynamicNight) {
              val budget = DynamicNightByteBudget(DYNAMIC_NIGHT_SHARED_BUDGET_BYTES)
              for (batch in plan.dynamicGroups.entries.asSequence().chunked(workers)) coroutineScope {
                var previous: Deferred<Unit>? = null
                for ((name, group) in batch) {
                  coroutineContext.ensureActive()
                  val sourceBytes = group.resources.values.sumOf { it.size }
                  // Allow for both originals and converted textures, including larger re-encoded assets.
                  val convertedEstimate = minOf(sourceBytes * 2, DYNAMIC_NIGHT_GROUP_BYTES)
                  val reserved = budget.acquire(sourceBytes + convertedEstimate)
                  val predecessor = previous
                  @OptIn(kotlinx.coroutines.DelicateCoroutinesApi::class)
                  previous = async(start = kotlinx.coroutines.CoroutineStart.ATOMIC) {
                    try {
                      var preserved = false
                      val outputGroup = withContext(computeDispatcher) {
                        val worker = currentCoroutineContext()
                        try {
                          renderDynamicGroup(group.resources, { worker.ensureActive() }, read, renderLocks) { preserved = true }
                        } catch (cancelled: CancellationException) {
                          throw cancelled
                        } catch (interrupted: InterruptedException) {
                          throw interrupted
                        } catch (failure: Exception) {
                          log("PerfectIcons dynamic-night fallback for $name: ${failure.message}")
                          DynamicGroupOutput.Original
                        }
                      }
                      // Admission and publication follow plan order. Keep the reservation while waiting.
                      predecessor?.await()
                      val prefix = "layer_animating_icons/$name/"
                      if (preserved) adapted.add(name)
                      when (outputGroup) {
                        DynamicGroupOutput.Original -> group.resources.forEach { (path, blob) ->
                          entry("$prefix$path", read(blob))
                        }
                        is DynamicGroupOutput.Derived -> {
                          adapted.add(name)
                          outputGroup.live.forEach { (path, bytes) -> entry("$prefix$path", bytes) }
                          outputGroup.night.forEach { (path, bytes) -> entry("nightmode/$prefix$path", bytes) }
                          derivedDynamicCount++
                        }
                      }
                    } finally {
                      budget.release(reserved)
                    }
                  }
                }
                previous?.await()
              }
            }
            if (options.staticNight) entry(PerfectNightManifest.PATH, PerfectNightManifest.encode(adapted))
            zip.finish()
            zip.flush()
            hashing.flush()
            buffered.flush()
            output.fd.sync()
          }
        }
      }
      require(temporary.length() <= maxFile) { "Perfect Icons generated ZIP exceeds its size limit" }
      // Verify the finished archive's Central Directory (size, CRC32, method) without full re-decompression.
      ZipFile(temporary, Charsets.UTF_8).use { zip ->
        require(zip.size() == expected.size)
        expected.forEach { (path, meta) ->
          coroutine.ensureActive()
          val entry = requireNotNull(zip.getEntry(path))
          require(entry.size == meta.size && entry.crc == meta.crc && entry.method == meta.method)
        }
        generated.forEach { (path, bytes) ->
          val entry = requireNotNull(zip.getEntry(path))
          require(entry.method == ZipEntry.DEFLATED)
          require(zip.getInputStream(entry).use { it.readBytes() }.contentEquals(bytes))
        }
      }
      coroutine.ensureActive()
      move(temporary, destination)
      return ArchiveWriteResult(
        digest = archiveDigest.digest().joinToString("") { "%02x".format(it) },
        derivedDynamicCount = derivedDynamicCount,
      )
    } finally {
      temporary.delete()
      trimRendered()
    }
  }

  private fun renderDynamicGroup(
    files: Map<String, PerfectIconBlob>,
    check: () -> Unit,
    read: (PerfectIconBlob) -> ByteArray,
    renderLocks: ConcurrentHashMap<String, Any>,
    preserved: () -> Unit,
  ): DynamicGroupOutput {
    val group = PerfectDynamicNight.group(files, read, check) ?: return DynamicGroupOutput.Original
    val analyze = analyzeDynamicBackground
    val plans = if (analyze != null) group.bgAssets.associateWith { path ->
      analyze(read(files.getValue(path)), group.isWeather, check)
        ?: return DynamicGroupOutput.Original
    } else emptyMap()
    val shared = plans[group.background]
    if (shared != null && plans.values.all { it.background.kind == PerfectNightScene.BgKind.ALREADY_DARK }) {
      preserved()
      return DynamicGroupOutput.Original
    }
    if (group.compositeQuiet != null && staticRenderer == null) return DynamicGroupOutput.Original
    val converted = linkedMapOf<String, ByteArray>()
    var renderedBytes = 0L
    // Render background assets first so rejected plates short-circuit before foreground work.
    for (path in group.bgAssets + group.foreground) {
      check()
      val bytes = dynamicNightTexture(group.files.getValue(path), path in group.bgAssets,
        files.getValue(if (path in group.bgAssets) path else group.background).sha,
        plans[path] ?: shared, group.motionSafe, check, read, renderLocks) ?: break
      renderedBytes += bytes.size
      if (renderedBytes > DYNAMIC_NIGHT_GROUP_BYTES) break
      converted[path] = bytes
    }
    if (converted.size != group.bgAssets.size + group.foreground.size) return DynamicGroupOutput.Original
    group.compositeQuiet?.let { path ->
      val inputs = group.compositeQuietLayers.ifEmpty {
        listOf(path) + group.compositeQuietProofLayers
      }.map(group.files::getValue)
      val bytes = staticPair(
        inputs = inputs,
        check = check,
        read = read,
        nativeViewport = group.compositeQuietLayers.isNotEmpty(),
        nativeNightComposition = group.compositeQuietProofLayers.isNotEmpty(),
        renderLocks = renderLocks,
      ).night
      renderedBytes += bytes.size
      converted[path] = bytes
    }
    // Publish the whole closure or none, never a mixture of night and missing day assets.
    if (converted.keys != group.nightPaths || renderedBytes > DYNAMIC_NIGHT_GROUP_BYTES) {
      return DynamicGroupOutput.Original
    }
    val originals = group.files.mapValues { (_, blob) -> read(blob) }
    val night = (originals + converted).toSortedMap()
    val live = PerfectDynamicNightSwitch.systemFiles(group, originals, converted) ?: return DynamicGroupOutput.Original
    return DynamicGroupOutput.Derived(live.toSortedMap(), night)
  }

  private fun dynamicNightTexture(
    blob: PerfectIconBlob,
    background: Boolean,
    matchedBgSha: String,
    plan: PerfectNightScene.DynamicGroupPlan?,
    motionSafe: Boolean,
    check: () -> Unit,
    read: (PerfectIconBlob) -> ByteArray,
    renderLocks: ConcurrentHashMap<String, Any>? = null,
  ): ByteArray? {
    val render = dynamicNightRenderer ?: return null
    val role = if (background) "background" else if (motionSafe) "moving" else "foreground"
    val key = dynamicNightKey(blob.sha, matchedBgSha, role, plan?.planDigest.orEmpty())
    val lock = renderLocks?.computeIfAbsent("dyn:$key") { Any() } ?: Any()
    return synchronized(lock) {
      val output = File(renderedDir, "$key.zip")
      if (output.isFile && output.length() in 1..(PerfectIconFormat.MAX_BLOB.toLong() + 4096)) {
        try {
          ZipFile(output).use { zip ->
            val proofEntry = requireNotNull(zip.getEntry("proof.json"))
            require(proofEntry.size in 1..4096)
            val proofBytes = zip.getInputStream(proofEntry).use { it.readNBytes(4097) }
            require(proofBytes.size <= 4096)
            val proof = JSONObject(proofBytes.toString(Charsets.UTF_8))
            require(proof.getString("key") == key)
            if (proof.optBoolean("retained")) {
              require(zip.size() == 1)
              return@synchronized null
            }
            val entry = requireNotNull(zip.getEntry("night.png"))
            require(zip.size() == 2 && entry.size in 1..PerfectIconFormat.MAX_BLOB.toLong())
            check()
            val bytes = zip.getInputStream(entry).use { it.readNBytes(PerfectIconFormat.MAX_BLOB + 1) }
            require(bytes.size <= PerfectIconFormat.MAX_BLOB)
            require(PerfectIconFormat.sha(bytes) == proof.getString("sha"))
            PerfectIconFormat.raster(bytes)
            output.setLastModified(now())
            return@synchronized bytes
          }
        } catch (failure: Exception) {
          if (failure is CancellationException || failure is InterruptedException) throw failure
          output.delete()
        }
      }
      check()
      val bytes = if (plan == null) render(read(blob), background, check)
      else PerfectDynamicNightRenderer.renderWithPlan(read(blob), background, plan, motionSafe, check)
      if (bytes != null) PerfectIconFormat.raster(bytes)
      val proof = JSONObject().put("key", key).apply {
        if (bytes == null) put("retained", true) else put("sha", PerfectIconFormat.sha(bytes))
      }.toString().toByteArray()
      val encoded = ByteArrayOutputStream().also { buffer ->
        ZipOutputStream(buffer).use { zip ->
          fun entry(name: String, content: ByteArray) {
            zip.putNextEntry(ZipEntry(name).apply {
              time = 0
              if (name.endsWith(".png")) {
                method = ZipEntry.STORED
                size = content.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(content) }.value
              }
            })
            zip.write(content)
            zip.closeEntry()
          }
          entry("proof.json", proof)
          if (bytes != null) entry("night.png", bytes)
        }
      }.toByteArray()
      atomic(output, encoded, sync = false, checkpoint = check)
      bytes
    }
  }


  private suspend fun sourceBytes(
    sourceReader: PerfectGitReader, blob: PerfectIconBlob, source: PerfectIconSourceEntry,
  ): ByteArray {
    require(blob.size in 0..PerfectIconFormat.MAX_BLOB.toLong()) { "Selected source resource exceeds size limit" }
    val coroutine = currentCoroutineContext()
    return sourceReader.read(source) { coroutine.ensureActive() }
  }

  private suspend fun previewHash(file: File, maxFile: Long = MAX_PREVIEW_FILE): String {
    val coroutine = currentCoroutineContext()
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().buffered().use { input ->
      val buffer = ByteArray(32 * 1024)
      var count = 0L
      while (true) {
        coroutine.ensureActive()
        val read = input.read(buffer)
        if (read < 0) break
        count += read
        require(count <= maxFile)
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  private fun atomic(
    file: File,
    bytes: ByteArray,
    sync: Boolean = true,
    checkpoint: () -> Unit = {},
  ) {
    file.parentFile?.mkdirs()
    val temporary = File(file.parentFile, ".${UUID.randomUUID()}.part")
    try {
      FileOutputStream(temporary).use {
        it.write(bytes)
        if (sync) it.fd.sync()
      }
      checkpoint()
      move(temporary, file)
    } finally {
      temporary.delete()
    }
  }

  private fun move(from: File, to: File) {
    Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
  }

  private class MmkvSettings(context: Context) : PerfectIconSettings {
    private val store = run {
      MMKV.initialize(context, if (BuildConfig.DEBUG) MMKVLogLevel.LevelInfo else MMKVLogLevel.LevelWarning)
      requireNotNull(MMKV.mmkvWithID("perfect_icon_source", MMKV.MULTI_PROCESS_MODE))
    }
    override fun read(key: String): String? = store.decodeString(key)
    override fun write(key: String, value: String) {
      check(store.encode(key, value))
      store.sync()
    }
  }

  companion object {
    private const val DYNAMIC_NIGHT_GROUP_BYTES = 32L * 1024 * 1024
    private const val DYNAMIC_NIGHT_SHARED_BUDGET_BYTES = 48L * 1024 * 1024
    const val LAYER_CONTRACT = "keihome-perfect-layers-7"
    private const val COOLDOWN_SOURCE = PerfectGitNetworkOptions.UPSTREAM
    private const val MAX_PREVIEW_BYTES = 32L * 1024 * 1024
    private const val MAX_PREVIEW_FILE = MAX_PREVIEW_BYTES + 1024 * 1024
    private const val MAX_IN_MEMORY_BLOB_BYTES = 48L * 1024 * 1024
    private const val MAX_META = 32 * 1024 * 1024
    private val locks = ConcurrentHashMap<String, Mutex>()
    private val sharedInstances = HashMap<String, PerfectIconRepository>()

    @Synchronized
    fun shared(context: Context): PerfectIconRepository {
      val app = context.applicationContext
      val key = File(app.filesDir, "perfect-icons").canonicalPath
      return sharedInstances.getOrPut(key) { PerfectIconRepository(app) }
    }
  }
}

internal fun dynamicNightKey(sha: String, matchedBgSha: String, role: String, planDigest: String) =
  PerfectIconFormat.sha(("${PerfectDynamicNight.REVISION}:${PerfectNightPixels.REVISION}:" +
    "$sha:$matchedBgSha:$role:$planDigest").toByteArray())
