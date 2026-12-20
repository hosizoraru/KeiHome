package os.kei.hyper.home.xposed

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.SystemClock
import android.util.Log
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileTime
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile

internal data class ThemeFileStamp(
  val fileKey: Any?,
  val size: Long,
  val modified: FileTime,
  val regular: Boolean,
) {
  companion object {
    fun read(file: File): ThemeFileStamp? {
      val attrs = try {
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
      } catch (_: NoSuchFileException) {
        return null
      } catch (_: IOException) {
        return null
      }
      return ThemeFileStamp(
        fileKey = attrs.fileKey(),
        size = attrs.size(),
        modified = attrs.lastModifiedTime(),
        regular = attrs.isRegularFile,
      )
    }
  }
}

/**
 * Generation-scoped, reference-counted [ZipFile] holder shared across icon consumers in the same
 * process (e.g. [CrossSurfaceIconCache] and [SplashIconArtwork] inside SystemUI).
 *
 * Never store instances statically; each hot-reload generation owns and closes its own store.
 */
internal class ProcessThemeArchive(
  val themeFile: File = File("/data/system/theme/icons"),
  private val openZip: (File) -> ZipFile = { ZipFile(it) },
  private val readStamp: (File) -> ThemeFileStamp? = { ThemeFileStamp.read(it) },
) {
  internal class Entry(val zip: ZipFile, val stamp: ThemeFileStamp) {
    var refs: Int = 0
    var retired: Boolean = false
  }

  inner class Lease internal constructor(private val entry: Entry) : AutoCloseable {
    val zip: ZipFile get() = entry.zip
    val stamp: ThemeFileStamp get() = entry.stamp
    private val released = AtomicBoolean(false)

    override fun close() {
      releaseAndReport()
    }

    fun releaseAndReport(): Boolean {
      if (!released.compareAndSet(false, true)) return true
      val toClose: ZipFile? = synchronized(lock) {
        entry.refs -= 1
        if (entry.retired && entry.refs == 0) {
          inFlightRetired.remove(entry)
          entry.zip
        } else {
          null
        }
      }
      return closeZipQuietly(toClose)
    }
  }

  sealed class AcquireResult(val stamp: ThemeFileStamp?, val stampChanged: Boolean) {
    class Acquired(val lease: Lease, stampChanged: Boolean) : AcquireResult(lease.stamp, stampChanged)
    class Missing(stampChanged: Boolean) : AcquireResult(null, stampChanged)
    class Unavailable(
      stamp: ThemeFileStamp?,
      stampChanged: Boolean,
      val failure: Exception? = null,
    ) : AcquireResult(stamp, stampChanged)
  }

  private val lock = Any()
  private var current: Entry? = null
  private var lastObservedStamp: ThemeFileStamp? = null
  private var retryAtUptimeMs: Long = 0L
  private var closed: Boolean = false
  private val inFlightRetired = mutableListOf<Entry>()

  fun currentStamp(): ThemeFileStamp? = readStamp(themeFile)

  fun acquire(nowUptimeMs: Long = SystemClock.uptimeMillis()): AcquireResult {
    repeat(2) {
      val stamp = readStamp(themeFile)
      var toClose: ZipFile? = null
      val fastResult: AcquireResult? = synchronized(lock) {
        if (closed) return@synchronized AcquireResult.Unavailable(stamp, false)
        val existing = current
        if (existing != null && existing.stamp == stamp && stamp != null &&
          stamp.regular && stamp.size in 1..MAX_ARCHIVE_BYTES
        ) {
          val changed = stamp != lastObservedStamp
          if (changed) lastObservedStamp = stamp
          existing.refs += 1
          return@synchronized AcquireResult.Acquired(Lease(existing), changed)
        }
        val changed = stamp != lastObservedStamp
        if (changed) {
          lastObservedStamp = stamp
          retryAtUptimeMs = 0L
          toClose = detachCurrentLocked()
        }
        if (stamp == null || !stamp.regular || stamp.size !in 1..MAX_ARCHIVE_BYTES) {
          return@synchronized AcquireResult.Missing(changed)
        }
        if (nowUptimeMs < retryAtUptimeMs) {
          return@synchronized AcquireResult.Unavailable(stamp, changed)
        }
        null
      }
      closeZipQuietly(toClose)
      if (fastResult != null) return fastResult

      val validStamp = stamp ?: return AcquireResult.Missing(stampChanged = false)
      val opened = try {
        openZip(themeFile)
      } catch (failure: Exception) {
        synchronized(lock) {
          if (lastObservedStamp == validStamp) {
            retryAtUptimeMs = nowUptimeMs + OPEN_BACKOFF_MS
          }
        }
        return AcquireResult.Unavailable(validStamp, stampChanged = true, failure = failure)
      }

      // Re-stat after opening to prevent tagging a newly atomically replaced archive with an older stamp.
      val postOpenStamp = readStamp(themeFile)
      if (postOpenStamp != validStamp) {
        closeZipQuietly(opened)
        return@repeat
      }

      var discardZip: ZipFile? = null
      val result: AcquireResult = synchronized(lock) {
        if (closed || lastObservedStamp != validStamp) {
          discardZip = opened
          AcquireResult.Unavailable(lastObservedStamp, stampChanged = true)
        } else {
          val existing = current
          if (existing != null && existing.stamp == validStamp) {
            discardZip = opened
            existing.refs += 1
            AcquireResult.Acquired(Lease(existing), stampChanged = false)
          } else {
            discardZip = detachCurrentLocked()
            val created = Entry(opened, validStamp).also { it.refs = 1 }
            current = created
            AcquireResult.Acquired(Lease(created), stampChanged = true)
          }
        }
      }
      closeZipQuietly(discardZip)
      return result
    }
    return AcquireResult.Unavailable(readStamp(themeFile), stampChanged = true)
  }

  /** Closes the cached archive when idle (zero active leases); active leases keep using it safely. */
  fun releaseIdle(): Boolean {
    val toClose: ZipFile? = synchronized(lock) {
      val entry = current ?: return@synchronized null
      if (entry.refs == 0) {
        current = null
        entry.retired = true
        entry.zip
      } else {
        null
      }
    }
    return closeZipQuietly(toClose)
  }

  /** Fail-closed shutdown: closes idle zip and returns false if any close fails or leases remain active. */
  fun close(): Boolean {
    val toClose: ZipFile?
    val remainingActive: Boolean
    synchronized(lock) {
      closed = true
      toClose = detachCurrentLocked()
      remainingActive = inFlightRetired.isNotEmpty()
    }
    val closedOk = closeZipQuietly(toClose)
    return closedOk && !remainingActive
  }

  internal fun hasOpenArchiveForTest(): Boolean = synchronized(lock) { current != null }

  private fun detachCurrentLocked(): ZipFile? {
    val entry = current ?: return null
    current = null
    entry.retired = true
    return if (entry.refs == 0) {
      entry.zip
    } else {
      inFlightRetired += entry
      null
    }
  }

  private fun closeZipQuietly(zip: ZipFile?): Boolean {
    if (zip == null) return true
    return try {
      zip.close()
      true
    } catch (failure: Exception) {
      Log.w(TAG, "Could not close shared themed icon archive", failure)
      false
    }
  }

  private companion object {
    const val TAG = "KeiHomeThemeStore"
    const val MAX_ARCHIVE_BYTES = 1024L * 1024 * 1024
    const val OPEN_BACKOFF_MS = 1_000L
  }
}

/**
 * Shared dark-mode & locale resolver across [CrossSurfaceIconCache] and [SplashIconArtwork].
 *
 * When [preferHostResources] is true (e.g. SystemUI under HyperOS automatic night mode where
 * Application.onConfigurationChanged does not forward to ComponentCallbacks), live host resources
 * are consulted ahead of the global system configuration fallback.
 */
internal object ThemeAppearanceResolver {
  fun resolveDarkMode(
    context: Context,
    deliveredConfig: Configuration? = null,
    preferHostResources: Boolean = false,
    preferDeliveredConfig: Boolean = false,
    nightModeOverride: Int? = null,
    useNightModeOverride: Boolean = false,
  ): Boolean {
    val mode = if (useNightModeOverride) nightModeOverride else try {
      (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.nightMode
    } catch (_: Exception) {
      null
    }
    return when (mode) {
      UiModeManager.MODE_NIGHT_YES -> true
      UiModeManager.MODE_NIGHT_NO -> false
      else -> {
        val global = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        val hostConfig = context.resources.configuration
        val explicitDelivered = if (preferDeliveredConfig && deliveredConfig != null) {
          (deliveredConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            .takeUnless { it == Configuration.UI_MODE_NIGHT_UNDEFINED }
        } else null
        val delivered = explicitDelivered ?: if (preferHostResources) {
          (hostConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            .takeUnless { it == Configuration.UI_MODE_NIGHT_UNDEFINED }
            ?: ((deliveredConfig ?: hostConfig).uiMode and Configuration.UI_MODE_NIGHT_MASK)
        } else {
          (deliveredConfig ?: hostConfig).uiMode and Configuration.UI_MODE_NIGHT_MASK
        }
        val effective = if (global == Configuration.UI_MODE_NIGHT_UNDEFINED ||
          ((preferHostResources || explicitDelivered != null) && delivered != Configuration.UI_MODE_NIGHT_UNDEFINED)
        ) delivered else global
        effective == Configuration.UI_MODE_NIGHT_YES
      }
    }
  }

  fun resolveLocale(
    context: Context,
    deliveredConfig: Configuration? = null,
    preferHostResources: Boolean = false,
  ): Locale {
    val live = if (preferHostResources) context.resources.configuration else (deliveredConfig ?: context.resources.configuration)
    return live.locales[0] ?: deliveredConfig?.locales?.get(0) ?: Locale.getDefault()
  }
}

/**
 * Generation-scoped store unifying [ProcessThemeArchive], monotonic surface epoch [revision],
 * single-observer ownership, and per-epoch cached [UiModeManager.nightMode] reads across
 * SystemUI notification/status-bar and splash icon consumers.
 */
internal class ProcessThemeIconStore(
  val themeFile: File = File("/data/system/theme/icons"),
  val archive: ProcessThemeArchive = ProcessThemeArchive(themeFile),
) {
  val revision: AtomicLong = AtomicLong()

  @Volatile
  private var observerDriverAttached: Boolean = false
  private val epochListeners = CopyOnWriteArrayList<() -> Unit>()
  private val lowMemoryListeners = CopyOnWriteArrayList<() -> Unit>()
  private val nightModeLock = Any()
  private var cachedNightModeVersion: Long = -1L
  private var cachedNightModeValue: Int? = null

  val hasObserverDriver: Boolean
    get() = observerDriverAttached

  fun attachObserverDriver() {
    observerDriverAttached = true
    notifyEpochChanged()
  }

  fun detachObserverDriver() {
    observerDriverAttached = false
  }

  fun addEpochListener(listener: () -> Unit) {
    epochListeners.addIfAbsent(listener)
  }

  fun removeEpochListener(listener: () -> Unit) {
    epochListeners.remove(listener)
  }

  fun addLowMemoryListener(listener: () -> Unit) {
    lowMemoryListeners.addIfAbsent(listener)
  }

  fun removeLowMemoryListener(listener: () -> Unit) {
    lowMemoryListeners.remove(listener)
  }

  fun bumpEpoch(notifyListeners: Boolean = true): Long {
    val next = revision.incrementAndGet()
    synchronized(nightModeLock) {
      cachedNightModeVersion = -1L
      cachedNightModeValue = null
    }
    if (notifyListeners) notifyEpochChanged()
    return next
  }

  fun notifyEpochChanged() {
    for (listener in epochListeners) {
      try {
        listener()
      } catch (failure: Exception) {
        Log.w(TAG, "Surface epoch listener failed", failure)
      }
    }
  }

  fun notifyLowMemory() {
    archive.releaseIdle()
    for (listener in lowMemoryListeners) {
      try {
        listener()
      } catch (failure: Exception) {
        Log.w(TAG, "Surface low-memory listener failed", failure)
      }
    }
  }

  fun readNightMode(context: Context, version: Long = revision.get()): Int? {
    synchronized(nightModeLock) {
      if (cachedNightModeVersion == version) return cachedNightModeValue
    }
    val mode = try {
      (context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.nightMode
    } catch (_: Exception) {
      null
    }
    synchronized(nightModeLock) {
      if (revision.get() == version) {
        cachedNightModeVersion = version
        cachedNightModeValue = mode
      }
    }
    return mode
  }

  fun close(): Boolean {
    observerDriverAttached = false
    epochListeners.clear()
    lowMemoryListeners.clear()
    synchronized(nightModeLock) {
      cachedNightModeVersion = -1L
      cachedNightModeValue = null
    }
    return archive.close()
  }

  private companion object {
    const val TAG = "KeiHomeThemeStore"
  }
}
