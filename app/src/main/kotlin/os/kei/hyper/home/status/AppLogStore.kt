package os.kei.hyper.home.status

import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.util.TimeZone
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.AppLocalStorage
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.SupportedLaunchers
import os.kei.hyper.home.ui.main.loadAboutDeviceDetails

/** App-process logcat archive. Hook-process logs remain in the framework's own log store. */
object AppLogStore {
  enum class Level(val priority: Int) { VERBOSE(2), DEBUG(3), INFO(4), WARN(5), ERROR(6), OFF(7) }

  private const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
  private val exports = AppLogExportCache(retentionMillis = RETENTION_MS)
  private val writer = AppLogWriter()
  private val logLine = Regex("^\\s*(\\d+\\.\\d+)\\s+\\d+\\s+\\d+\\s+([VDIWEF])\\s+.*")

  private fun loadLevel(context: Context): Level = runCatching {
    Level.valueOf(AppLocalStorage.migrate(context, "app_logs", "app_logs_v1").getString("level", "INFO")!!)
  }.getOrDefault(Level.INFO)

  fun level(context: Context): Level = writer.level { loadLevel(context) }

  fun setLevel(context: Context, level: Level) {
    writer.setLevel(level) {
      AppLocalStorage.migrate(context, "app_logs", "app_logs_v1").let { store ->
        check(store.encode("level", level.name)) { "Could not save log level" }
        store.sync()
      }
    }
    record(context, Level.INFO, "Log level set to ${level.name}")
  }

  fun record(context: Context, priority: Level, message: String) {
    writer.record({ archiveDirectory(context) }, level(context), priority, message) {
      android.util.Log.w("KeiHomeLogs", "Could not append App log", it)
    }
  }

  fun start(context: Context) {
    val app = context.applicationContext
    writer.start({ loadLevel(app) }) { registerStop ->
      runCatching {
        val process = ProcessBuilder("logcat", "-v", "epoch", "-T", "1", "--pid=${Process.myPid()}")
          .redirectErrorStream(true).start()
        registerStop { process.destroy() }
        try { process.inputStream.bufferedReader().useLines { lines ->
          lines.forEach { line ->
            val currentLevel = level(app)
            if (currentLevel == Level.OFF) return@forEach
            val match = logLine.matchEntire(line) ?: return@forEach
            val priority = when (match.groupValues[2]) {
              "V" -> 2; "D" -> 3; "I" -> 4; "W" -> 5; else -> 6
            }
            if (priority < currentLevel.priority) return@forEach
            val timestamp = (match.groupValues[1].toDoubleOrNull()?.times(1000))?.toLong() ?: return@forEach
            if (timestamp < System.currentTimeMillis() - RETENTION_MS) return@forEach
            writer.enqueueLine({ archiveDirectory(app) }, timestamp, line.replace('\r', ' ')) {
              android.util.Log.w("KeiHomeLogs", "Could not append logcat line", it)
            }
          }
        } } finally { process.destroy() }
      }.onFailure { android.util.Log.w("KeiHomeLogs", "App log collection unavailable", it) }
    }
  }

  private fun archiveDirectory(context: Context) = File(context.filesDir, "app-logs")

  /** Releases an App-owned test archive; production keeps one writer for its process lifetime. */
  internal fun closeArchive(context: Context) = writer.close { archiveDirectory(context) }

  fun stats(context: Context, since: Long, until: Long = System.currentTimeMillis()): Pair<Long, Int> =
    writer.access({ archiveDirectory(context) }) { it.stats(since, until) }

  fun clear(context: Context, since: Long, until: Long = System.currentTimeMillis()): Int =
    writer.access({ archiveDirectory(context) }) { it.clear(since, until) }

  /** Runs on IO. Each returned ZIP keeps its own name and contents for subsequent sharing. */
  fun export(context: Context, since: Long, until: Long = System.currentTimeMillis()): File {
    val environment = exportEnvironment(context)
    return exports.export(File(context.cacheDir, "share"), BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE) {
      writer.access({ archiveDirectory(context) }) { archive -> archive.export(since, until, it, environment) }
    }
  }

  /** Reuses About's bounded launcher metadata probe, exclusively on the export IO path. */
  private fun exportEnvironment(context: Context): String {
    val collectedAt = System.currentTimeMillis()
    val timeZone = TimeZone.getDefault()
    val grantedScope = runCatching { FrameworkConnection.service.value?.scope?.toSet() }.getOrNull().orEmpty()
    val details = runCatching { loadAboutDeviceDetails(context, grantedScope) }.getOrNull()
    val active = details?.launcherPackage ?: SupportedLaunchers.resolveActiveSystemLauncher(context, grantedScope)
    val launcherPackage = active ?: MIUI_HOME_PACKAGE
    val fallbackLauncher = if (details == null && active != null) {
      runCatching { context.packageManager.getPackageInfo(active, 0) }.getOrNull()
    } else null
    return AppLogExportEnvironment(
      marketName = details?.marketName ?: Build.MODEL,
      model = Build.MODEL,
      codename = Build.DEVICE,
      systemBuild = Build.VERSION.INCREMENTAL,
      systemDisplay = Build.DISPLAY,
      androidRelease = Build.VERSION.RELEASE,
      androidSdk = Build.VERSION.SDK_INT,
      launcherPackage = launcherPackage,
      launcherVersionName = details?.launcherVersion ?: fallbackLauncher?.versionName,
      launcherVersionCode = details?.launcherVersionCode ?: fallbackLauncher?.longVersionCode,
      moduleVersionName = BuildConfig.VERSION_NAME,
      moduleVersionCode = BuildConfig.VERSION_CODE,
      rustVersion = details?.rustVersion,
      flutterVersion = details?.launcherBuild?.flutter,
      launcherRevision = details?.launcherBuild?.launcherRevision ?: details?.launcherBuild?.vcsRevision,
      uiRevision = details?.launcherBuild?.uiRevision,
      hyperTheme = details?.launcherBuild?.hyperTheme,
      hyperOs = details?.launcherBuild?.hyperOs,
      rustMamlSdk = details?.launcherBuild?.rustMamlSdk,
      launcherCompileSdk = details?.launcherCompileSdk,
      systemFlutterVersion = details?.systemRuntime?.flutterEngine,
      systemDartVersion = details?.systemRuntime?.dartSdk,
      hyperOsRustSdk = details?.launcherBuild?.hyperOsRustSdk,
      engineRustSdk = details?.launcherBuild?.engineRustSdk,
      widgetRustSdk = details?.launcherBuild?.widgetRustSdk,
      resourcesRustSdk = details?.launcherBuild?.resourcesRustSdk,
      flutterRustBridge = details?.launcherBuild?.flutterRustBridge,
    ).render(collectedAt, timeZone)
  }
}

/** Serializes archive I/O and keeps the collector lifecycle independent of disk writes. */
internal class AppLogWriter {
  private val executor = Executors.newSingleThreadExecutor { work ->
    Thread(work, "KeiHomeAppLogWriter").apply { isDaemon = true }
  }
  private val archives = mutableMapOf<File, HourlyAppLogArchive>()
  private val levelLock = Any()
  @Volatile private var activeLevel: AppLogStore.Level? = null
  private var collect: ((registerStop: (() -> Unit) -> Unit) -> Unit)? = null
  private var stopCollector: (() -> Unit)? = null
  private var collecting = false

  fun level(load: () -> AppLogStore.Level): AppLogStore.Level = activeLevel ?: synchronized(levelLock) {
    activeLevel ?: load().also { activeLevel = it }
  }

  fun start(
    load: () -> AppLogStore.Level,
    collect: (registerStop: (() -> Unit) -> Unit) -> Unit,
  ): Unit = synchronized(levelLock) {
    if (this.collect != null) return
    this.collect = collect
    level(load)
    startCollectorIfEnabled()
  }

  fun setLevel(level: AppLogStore.Level, persist: () -> Unit) {
    val stop: (() -> Unit)?
    synchronized(levelLock) {
      persist()
      activeLevel = level
      if (level == AppLogStore.Level.OFF) {
        stop = stopCollector
        stopCollector = null
      } else {
        stop = null
        startCollectorIfEnabled()
      }
    }
    stop?.let { val _ = runCatching { it() } }
  }

  private fun startCollectorIfEnabled() {
    val collect = collect ?: return
    if (collecting || activeLevel == AppLogStore.Level.OFF) return
    collecting = true
    Thread({
      try {
        collect { stopper ->
          val stopNow = synchronized(levelLock) {
            if (activeLevel == AppLogStore.Level.OFF) true
            else { stopCollector = stopper; false }
          }
          if (stopNow) { val _ = runCatching { stopper() } }
        }
      } finally {
        synchronized(levelLock) {
          collecting = false
          stopCollector = null
        }
      }
    }, "KeiHomeAppLogs").apply { isDaemon = true; start() }
  }

  fun enqueueLine(directory: () -> File, timestamp: Long, line: String, onFailure: (Throwable) -> Unit) {
    executor.execute {
      runCatching { archive(directory()).append(timestamp, line) }.onFailure(onFailure)
    }
  }

  fun record(directory: () -> File, level: AppLogStore.Level, priority: AppLogStore.Level,
    message: String, onFailure: (Throwable) -> Unit) {
    if (level == AppLogStore.Level.OFF || priority.priority < level.priority) return
    val timestamp = System.currentTimeMillis()
    val line = "${priority.name} KeiHome: ${message.replace('\n', ' ').replace('\r', ' ')}"
    enqueueLine(directory, timestamp, line, onFailure)
  }

  fun <T> access(directory: () -> File, action: (HourlyAppLogArchive) -> T): T =
    afterPendingWrites { action(archive(directory())) }

  fun close(directory: () -> File) = afterPendingWrites {
    archives.remove(directory().canonicalFile)?.close()
  }

  private fun archive(directory: File): HourlyAppLogArchive {
    val canonical = directory.canonicalFile
    return archives.getOrPut(canonical) { HourlyAppLogArchive(canonical) }
  }

  private fun <T> afterPendingWrites(action: () -> T): T = try {
    executor.submit<T> { action() }.get()
  } catch (interrupted: InterruptedException) {
    Thread.currentThread().interrupt()
    throw interrupted
  } catch (failure: ExecutionException) {
    throw failure.cause ?: failure
  }
}
