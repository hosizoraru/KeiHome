package os.kei.hyper.home.data

import android.content.Context
import android.os.Process
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Paths
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadFactory
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import os.kei.hyper.home.xposed.IconResourceAssessment
import os.kei.hyper.home.xposed.IconSupportStatus

/** Storage abstraction for [IconAssessmentDiskCache] so codec and cache policy are JVM-testable. */
internal interface IconAssessmentDiskStore {
  fun get(slot: String): String?
  fun put(slot: String, value: String)
  fun remove(slot: String)
  fun allSlots(): Set<String>
  fun clear()
}

internal class MmkvIconAssessmentDiskStore(context: Context) : IconAssessmentDiskStore {
  private val appContext = context.applicationContext
  private val store by lazy {
    runCatching { AppLocalStorage.open(appContext, STORAGE_ID) }.getOrNull()
  }

  override fun get(slot: String): String? =
    runCatching { store?.getString(slot, null) }.getOrNull()

  override fun put(slot: String, value: String) {
    val _ = runCatching { store?.putString(slot, value) }
  }

  override fun remove(slot: String) {
    val _ = runCatching { store?.remove(slot) }
  }

  override fun allSlots(): Set<String> =
    runCatching { store?.allKeys()?.toSet().orEmpty() }.getOrDefault(emptySet())

  override fun clear() {
    val _ = runCatching { store?.clearAll() }
  }

  companion object {
    const val STORAGE_ID = "installed_icon_assessments_v1"
  }
}

/**
 * Lossless disk persistence and canonical cache-key hashing for [IconResourceAssessment].
 *
 * Fail-closed: any schema mismatch, corrupt JSON, key hash drift, or `UNKNOWN` verdict is treated
 * as a cache miss rather than serving stale capability badges across cold starts.
 */
internal object IconAssessmentDiskCache {
  const val SCHEMA_VERSION = 1
  const val MAX_STORED_SLOTS = 2048

  internal data class KeyComponents(
    val appVersionCode: Long,
    val sdkInt: Int,
    val buildFingerprint: String,
    val packageName: String,
    val userSerial: Long,
    val apk: OverlayApkIdentity,
    val overlayResourceDirs: List<OverlayFileIdentity>,
    val versionCode: Long,
    val lastUpdateTime: Long,
    val activities: List<Pair<String, Int>>,
    val densityDpi: Int,
    val layoutDirection: Int,
    val locales: String,
    val uiModeType: Int,
  )

  fun slot(userSerial: Long, packageName: String): String = "$userSerial:$packageName"

  private val resourceDirsField by lazy {
    runCatching { android.content.pm.ApplicationInfo::class.java.getField("resourceDirs") }.getOrNull()
  }
  private val overlayPathsField by lazy {
    runCatching { android.content.pm.ApplicationInfo::class.java.getField("overlayPaths") }.getOrNull()
  }

  fun statOverlayResourceDirs(app: android.content.pm.ApplicationInfo): List<OverlayFileIdentity> {
    val combined = ArrayList<String>()
    (runCatching { resourceDirsField?.get(app) as? Array<*> }.getOrNull())
      ?.mapNotNullTo(combined) { it as? String }
    (runCatching { overlayPathsField?.get(app) as? Array<*> }.getOrNull())
      ?.mapNotNullTo(combined) { it as? String }
    return statOverlayResourceDirs(if (combined.isEmpty()) null else combined.toTypedArray())
  }

  fun statOverlayResourceDirs(paths: Array<String>?): List<OverlayFileIdentity> {
    if (paths == null || paths.isEmpty()) return emptyList()
    return paths.asSequence()
      .filter { it.isNotBlank() }
      .distinct()
      .sorted()
      .map { name ->
        try {
          val attrs = Files.readAttributes(
            Paths.get(name),
            BasicFileAttributes::class.java,
            LinkOption.NOFOLLOW_LINKS,
          )
          OverlayFileIdentity(
            path = name,
            size = attrs.size(),
            modifiedNanos = attrs.lastModifiedTime().to(TimeUnit.NANOSECONDS),
            fileKey = attrs.fileKey()?.toString(),
          )
        } catch (_: Exception) {
          OverlayFileIdentity(path = name, size = -1L, modifiedNanos = -1L, fileKey = null)
        }
      }
      .toList()
  }

  fun computeKeyHash(key: KeyComponents): String {
    val bytes = ByteArrayOutputStream(512)
    DataOutputStream(bytes).use { out ->
      out.writeInt(SCHEMA_VERSION)
      out.writeLong(key.appVersionCode)
      out.writeInt(key.sdkInt)
      out.writeUTF(key.buildFingerprint)
      out.writeUTF(key.packageName)
      out.writeLong(key.userSerial)
      out.writeInt(key.apk.uid)
      out.writeInt(key.apk.files.size)
      for (file in key.apk.files) {
        out.writeUTF(file.path)
        out.writeLong(file.size)
        out.writeLong(file.modifiedNanos)
        out.writeUTF(file.fileKey.orEmpty())
      }
      out.writeInt(key.overlayResourceDirs.size)
      for (dir in key.overlayResourceDirs) {
        out.writeUTF(dir.path)
        out.writeLong(dir.size)
        out.writeLong(dir.modifiedNanos)
        out.writeUTF(dir.fileKey.orEmpty())
      }
      out.writeLong(key.versionCode)
      out.writeLong(key.lastUpdateTime)
      out.writeInt(key.activities.size)
      for ((name, iconRes) in key.activities) {
        out.writeUTF(name)
        out.writeInt(iconRes)
      }
      out.writeInt(key.densityDpi)
      out.writeInt(key.layoutDirection)
      out.writeUTF(key.locales)
      out.writeInt(key.uiModeType)
    }
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
  }

  fun isCacheable(assessment: IconResourceAssessment): Boolean =
    assessment.nightMode != IconSupportStatus.UNKNOWN &&
      assessment.monochrome != IconSupportStatus.UNKNOWN

  fun encode(keyHash: String, assessment: IconResourceAssessment): String =
    JSONObject()
      .put("schema", SCHEMA_VERSION)
      .put("keyHash", keyHash)
      .put("nightMode", assessment.nightMode.name)
      .put("monochrome", assessment.monochrome.name)
      .put("monochromeFallbackRecommended", assessment.monochromeFallbackRecommended)
      .toString()

  fun decode(raw: String?, expectedKeyHash: String): IconResourceAssessment? {
    if (raw.isNullOrEmpty() || raw.length > 2048) return null
    return try {
      val root = JSONObject(raw)
      if (root.optInt("schema", -1) != SCHEMA_VERSION) return null
      if (root.optString("keyHash", "") != expectedKeyHash) return null
      val nightMode = IconSupportStatus.valueOf(root.getString("nightMode"))
      val monochrome = IconSupportStatus.valueOf(root.getString("monochrome"))
      if (!root.has("monochromeFallbackRecommended")) return null
      val fallback = root.get("monochromeFallbackRecommended") as? Boolean ?: return null
      val decoded = IconResourceAssessment(nightMode, monochrome, fallback)
      decoded.takeIf(::isCacheable)
    } catch (_: Exception) {
      null
    }
  }

  fun invalidateTargets(store: IconAssessmentDiskStore, targets: Set<PackageRefreshTarget>) {
    if (targets.isEmpty()) return
    val packageWide = mutableSetOf<String>()
    for (target in targets) {
      val serial = target.userSerial
      if (serial != null) {
        store.remove(slot(serial, target.packageName))
      } else {
        packageWide += target.packageName
      }
    }
    if (packageWide.isNotEmpty()) {
      for (existing in store.allSlots()) {
        val pkg = existing.substringAfter(':', missingDelimiterValue = "")
        if (pkg in packageWide) store.remove(existing)
      }
    }
  }

  fun prune(store: IconAssessmentDiskStore, activeSlots: Set<String>, maxEntries: Int = MAX_STORED_SLOTS) {
    val existing = store.allSlots()
    for (slot in existing) {
      if (slot !in activeSlots) store.remove(slot)
    }
    if (activeSlots.size > maxEntries) {
      val remaining = store.allSlots().sorted()
      val excess = remaining.size - maxEntries
      if (excess > 0) {
        for (i in 0 until excess) store.remove(remaining[i])
      }
    }
  }
}

/**
 * Bounded daemon worker runner for synchronous blocking scans.
 *
 * Preserves input index order deterministically, polls [checkCancelled] while awaiting workers so
 * coroutine cancellation unwinds promptly, and uses an idle-expiring shared pool with zero leak.
 */
internal object BoundedScanExecutor {
  val DEFAULT_WORKERS: Int = minOf(4, Runtime.getRuntime().availableProcessors().coerceAtLeast(2))

  private val threadIndex = AtomicInteger(1)
  private val sharedPool: ExecutorService by lazy {
    val factory = ThreadFactory { runnable ->
      Thread({
        val _ = runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        runnable.run()
      }, "KeiHomeIconScan-${threadIndex.getAndIncrement()}").apply {
        isDaemon = true
      }
    }
    ThreadPoolExecutor(
      DEFAULT_WORKERS,
      DEFAULT_WORKERS,
      30L,
      TimeUnit.SECONDS,
      LinkedBlockingQueue(),
      factory,
    ).apply {
      allowCoreThreadTimeOut(true)
    }
  }

  inline fun <T, R : Any> mapNotNullOrdered(
    items: List<T>,
    maxWorkers: Int = DEFAULT_WORKERS,
    executor: ExecutorService = sharedPool,
    crossinline checkCancelled: () -> Unit,
    crossinline transform: (T, () -> Unit) -> R?,
  ): List<R> {
    checkCancelled()
    if (items.isEmpty()) return emptyList()
    val workerCount = minOf(maxWorkers.coerceAtLeast(1), items.size)
    if (workerCount == 1) {
      return items.mapNotNull { item ->
        checkCancelled()
        transform(item, { checkCancelled() })
      }
    }

    val results = arrayOfNulls<Any?>(items.size)
    val nextIndex = AtomicInteger(0)
    val aborted = AtomicBoolean(false)
    val failure = AtomicReference<Throwable?>(null)
    val done = CountDownLatch(workerCount)

    val workerCheck = {
      if (aborted.get()) throw CancellationException("Scan aborted")
      checkCancelled()
    }

    repeat(workerCount) {
      executor.execute {
        try {
          while (!aborted.get()) {
            val index = nextIndex.getAndIncrement()
            if (index >= items.size) break
            workerCheck()
            results[index] = transform(items[index], workerCheck)
          }
        } catch (_: CancellationException) {
          aborted.set(true)
        } catch (t: Throwable) {
          failure.compareAndSet(null, t)
          aborted.set(true)
        } finally {
          done.countDown()
        }
      }
    }

    while (!done.await(25L, TimeUnit.MILLISECONDS)) {
      try {
        checkCancelled()
      } catch (cancelled: CancellationException) {
        aborted.set(true)
        throw cancelled
      }
    }
    checkCancelled()
    failure.get()?.let { throw it }

    val out = ArrayList<R>(items.size)
    for (entry in results) {
      @Suppress("UNCHECKED_CAST")
      if (entry != null) out.add(entry as R)
    }
    return out
  }
}
