package os.kei.hyper.home.status

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal object RuntimeStatusInbox {
  const val AUTHORITY = "os.kei.hyper.home.runtime"
  const val REPORT_METHOD = "report"
  private val latest = MutableStateFlow<RuntimeStatusReport?>(null)
  private val pending = ConcurrentHashMap<String, CompletableDeferred<RuntimeStatusReport>>()
  private val logLock = Any()
  private var lastLoggedSummary: String? = null
  private var lastLoggedThemeSummary: String? = null
  @Volatile private var cachedModuleLastUpdateMs: Long? = null
  private val ticksPerSecond: Long by lazy {
    runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK) }
      .getOrDefault(100L).takeIf { it > 0L } ?: 100L
  }
  val reports = latest.asStateFlow()

  fun register(requestId: String): CompletableDeferred<RuntimeStatusReport> {
    val deferred = CompletableDeferred<RuntimeStatusReport>()
    pending[requestId] = deferred
    return deferred
  }

  fun unregister(requestId: String, deferred: CompletableDeferred<RuntimeStatusReport>) {
    pending.remove(requestId, deferred)
  }

  fun accept(raw: String?, context: Context? = null, retirement: String? = null): Boolean {
    val decoded = RuntimeStatusReport.decode(raw) ?: return false
    val report = if (retirement == null) decoded else decoded.copy(retirement = RetirementSnapshot.decode(retirement))
    latest.value = report
    pending[report.requestId]?.let { waiter ->
      if (report.userId == Process.myUid() / 100_000 &&
        report.isFresh(SystemClock.elapsedRealtime())) {
        waiter.complete(report)
      }
    }
    if (context != null) {
      val nativeStale = if (report.launcherStartTicks != null) {
        launcherNeedsRestartAfterUpdate(
          launcherStartTicks = report.launcherStartTicks,
          ticksPerSecond = ticksPerSecond,
          moduleLastUpdateTimeMs = moduleLastUpdateTimeMs(context),
          nowWallMs = System.currentTimeMillis(),
          nowElapsedMs = SystemClock.elapsedRealtime(),
        )
      } else false
      val configured = AppLogStore.level(context)
      logStatusChange(report, record = { summary ->
        val level = if (report.nativeState == NativeRuntimeState.READY) AppLogStore.Level.INFO else AppLogStore.Level.WARN
        if (configured == AppLogStore.Level.OFF || level.priority < configured.priority) false
        else {
          AppLogStore.record(context, level, summary)
          true
        }
      }, nativeStale = nativeStale)
      report.iconTheme?.let { theme ->
        logThemeChange(theme) { summary ->
          if (configured == AppLogStore.Level.OFF || AppLogStore.Level.INFO.priority < configured.priority) false
          else {
            AppLogStore.record(context, AppLogStore.Level.INFO, summary)
            true
          }
        }
      }
    }
    return true
  }

  private fun moduleLastUpdateTimeMs(context: Context): Long =
    cachedModuleLastUpdateMs ?: runCatching {
      context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
    }.getOrDefault(0L).also { if (it > 0L) cachedModuleLastUpdateMs = it }

  internal fun logStatusChange(
    report: RuntimeStatusReport,
    record: (String) -> Boolean,
    nativeStale: Boolean? = null,
  ) {
    val summary = formatStatusLogLine(report, nativeStale)
    synchronized(logLock) {
      if (summary == lastLoggedSummary) return
      if (record(summary)) lastLoggedSummary = summary
    }
  }

  internal fun logThemeChange(theme: SystemIconThemeReport, record: (String) -> Boolean) {
    val summary = formatIconThemeLogLine(theme)
    synchronized(logLock) {
      if (summary == lastLoggedThemeSummary) return
      if (record(summary)) lastLoggedThemeSummary = summary
    }
  }

  internal fun resetLogForTests() = synchronized(logLock) {
    lastLoggedSummary = null
    lastLoggedThemeSummary = null
  }
}

internal fun formatStatusLogLine(report: RuntimeStatusReport, nativeStale: Boolean? = null): String = buildString {
  append("Launcher runtime ${report.nativeState} user=${report.userId} module=${report.moduleVersion}")
  report.launcherPid?.let { append(" pid=$it") }
  report.launcherStartTicks?.let { append(" start=$it") }
  report.launcherCapabilities?.let { append(" capabilities=0x${it.toUInt().toString(16)}") }
  if (nativeStale == true) append(" nativeStale=true")
  report.detail?.take(256)
    ?.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }
    ?.joinToString("")?.trim()?.takeIf { it.isNotEmpty() }
    ?.let { append(" detail=$it") }
}

internal fun formatIconThemeLogLine(theme: SystemIconThemeReport): String =
  "Active icon theme source=${theme.source} resources=${theme.resourceCount}" +
    " night=${theme.nightResourceCount} mask=${theme.maskKind}" +
    " static=${theme.staticAppearanceMode} complete=${theme.complete}"

/** System UID may reach an unexported provider; other apps cannot publish a health receipt. */
class RuntimeStatusProvider : ContentProvider() {
  override fun onCreate(): Boolean = true

  override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
    check(Binder.getCallingUid() == Process.SYSTEM_UID) { "Runtime status requires the system owner" }
    return Bundle().apply {
      if (method == NavigationBackdropInbox.METHOD) {
        putLong("providerVersion", os.kei.hyper.home.BuildConfig.VERSION_CODE.toLong())
      }
      putBoolean("accepted", when (method) {
        DesktopAppearanceInbox.CLAIM -> DesktopAppearanceInbox.claim(requireNotNull(context),
          extras?.getString("id"), extras?.getInt("user", -1) ?: -1)
        DesktopAppearanceInbox.REPORT -> DesktopAppearanceReport.decode(extras?.getString("report"))
          ?.let { DesktopAppearanceInbox.accept(requireNotNull(context), it) } ?: false
        ThemeMaterialAutoEnable.METHOD -> ThemeMaterialAutoEnable.request()
        NavigationBackdropInbox.METHOD -> NavigationBackdropInbox.accept(requireNotNull(context), extras ?: Bundle.EMPTY)
        "preview_exists" -> arg != null && runCatching {
          CurrentIconSnapshot.cache(requireNotNull(context)).exists(arg)
        }.getOrDefault(false)
        "preview_ready" -> arg != null && runCatching {
          CurrentIconSnapshot.cache(requireNotNull(context)).ready(arg)
        }.getOrDefault(false)
        RuntimeStatusInbox.REPORT_METHOD -> RuntimeStatusInbox.accept(arg, context, extras?.getString(RetirementSnapshot.EXTRA))
        IconPackImportProtocol.REPORT_METHOD -> IconPackImportProtocol.accept(requireNotNull(context), extras)
        AiHdIconProtocol.PROVIDER_PROGRESS_METHOD -> AiHdIconInbox.acceptProgress(extras)
        AiHdIconProtocol.PROVIDER_DONE_METHOD -> AiHdIconInbox.acceptDone(extras)
        LauncherSwitchProtocol.PROVIDER_PROGRESS_METHOD -> LauncherSwitchInbox.acceptProgress(extras)
        LauncherSwitchProtocol.PROVIDER_DONE_METHOD -> LauncherSwitchInbox.acceptDone(context, extras)
        else -> false
      })
    }
  }

  override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
    check(Binder.getCallingUid() == Process.SYSTEM_UID) { "Icon handoff requires the system owner" }
    val path = uri.pathSegments
    if (mode == "w" && path.size == 2 && path[0] == "current-icons") {
      return CurrentIconSnapshot.cache(requireNotNull(context)).openWriter(path[1]) { file ->
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_WRITE_ONLY or
          ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE)
      }
    }
    if (mode == "w" && path.size == 2 && path[0] == AiHdIconProtocol.PATH_SYSTEM_ICONS_SYNC) {
      val file = AiHdIconHandoffStorage.syncArchiveFile(requireNotNull(context), path[1])
      return ParcelFileDescriptor.open(
        file,
        ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
      )
    }
    if (mode == "r" && path.size == 2 && path[0] == AiHdIconProtocol.PATH_UPSCALE_IN) {
      val file = AiHdIconHandoffStorage.upscaleInputFile(requireNotNull(context), path[1])
      return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    if (mode == "w" && path.size == 2 && path[0] == AiHdIconProtocol.PATH_UPSCALE_OUT) {
      val file = AiHdIconHandoffStorage.upscaleOutputFile(requireNotNull(context), path[1])
      return ParcelFileDescriptor.open(
        file,
        ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE,
      )
    }
    if (mode == "r" && path.size == 2 && path[0] == LauncherSwitchProtocol.PATH_APK) {
      val file = os.kei.hyper.home.data.LauncherSwitchHandoffs.resolveFile(requireNotNull(context), path[1])
      return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    require(mode == "r" && path.size == 2 && path[0] == "icon-import")
    return ParcelFileDescriptor.open(IconPackHandoffs.file(requireNotNull(context), path[1]),
      ParcelFileDescriptor.MODE_READ_ONLY)
  }

  override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
    selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
  override fun getType(uri: Uri): String? = null
  override fun insert(uri: Uri, values: ContentValues?): Uri? = null
  override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
  override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}
