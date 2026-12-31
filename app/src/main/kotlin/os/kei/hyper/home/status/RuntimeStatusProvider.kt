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

internal object RuntimeStatusInbox {
  const val AUTHORITY = "os.kei.hyper.home.runtime"
  const val REPORT_METHOD = "report"
  const val REPORT_THEME_METHOD = "report_theme"
  const val REPORT_PREVIEW_METHOD = "report_preview"

  class Pending(val request: RuntimeStatusRequest) {
    val core = CompletableDeferred<RuntimeStatusUiState>()
    val theme = CompletableDeferred<ThemeReceipt>()
    val preview = CompletableDeferred<ThemeReceipt>()
    @Volatile var expectsEnrichment = false
    @Volatile var metadata: ThemeReceipt? = null
      private set

    @Synchronized fun acceptMetadata(receipt: ThemeReceipt): Boolean {
      if (metadata != null) return false
      metadata = receipt
      return theme.complete(receipt)
    }
  }

  private val pending = ConcurrentHashMap<String, Pending>()
  private val logLock = Any()
  private var lastLoggedSummary: String? = null
  private var lastLoggedThemeSummary: String? = null
  @Volatile private var cachedModuleLastUpdateMs: Long? = null
  private val ticksPerSecond: Long by lazy {
    runCatching { android.system.Os.sysconf(android.system.OsConstants._SC_CLK_TCK) }
      .getOrDefault(100L).takeIf { it > 0L } ?: 100L
  }
  fun register(request: RuntimeStatusRequest) = Pending(request).also { pending[request.id] = it }

  fun unregister(waiter: Pending) {
    pending.remove(waiter.request.id, waiter)
  }

  fun acceptEnrichment(method: String, raw: String?, extras: Bundle, context: Context?): Boolean {
    val waiter = pending[extras.getString("id") ?: return false] ?: return false
    val request = waiter.request
    if (!waiter.expectsEnrichment || !waiter.core.isCompleted ||
      request.userId != extras.getInt("user", -1) || !request.isEnrichmentPending(SystemClock.elapsedRealtime())
    ) return false
    val stages = RuntimeStatusTimings.decode(extras.getIntArray("timings"))
    if (method == REPORT_THEME_METHOD) {
      val theme = SystemIconThemeReport.decode(raw)?.takeIf { it.previewKey == null } ?: return false
      val available = theme.source != SystemIconThemeReport.Source.UNAVAILABLE
      val receipt = ThemeReceipt(theme,
        if (available) EnrichmentStageState.READY else EnrichmentStageState.UNAVAILABLE,
        if (available && theme.archivePath != null) EnrichmentStageState.LOADING else EnrichmentStageState.UNAVAILABLE,
        stages?.themeMs ?: -1)
      if (!waiter.acceptMetadata(receipt)) return false
      if (context != null) logTheme(context, theme)
      return true
    }
    val metadata = waiter.metadata ?: return false
    val theme = metadata.theme ?: return false
    if (theme.revision != extras.getString("revision") || metadata.previewState != EnrichmentStageState.LOADING) return false
    val key = if (extras.getBoolean("ok")) {
      extras.getString("previewKey")?.takeIf { CurrentIconSnapshotCache.KEY.matches(it) } ?: return false
    } else null
    return waiter.preview.complete(metadata.copy(theme = theme.copy(previewKey = key),
      previewState = if (key != null) EnrichmentStageState.READY else EnrichmentStageState.FAILED,
      previewMs = stages?.previewMs ?: -1))
  }

  fun accept(raw: String?, context: Context? = null, retirement: String? = null,
    extras: Bundle? = null, now: Long = SystemClock.elapsedRealtime()): Boolean {
    val id = extras?.getString("id") ?: raw?.substringAfter('|')?.substringBefore('|') ?: return false
    val waiter = pending[id] ?: return false
    val decoded = RuntimeStatusReport.decode(raw)
    if (decoded == null || !decoded.matches(waiter.request, now)) {
      waiter.core.complete(RuntimeStatusUiState(clientFailure = ClientQueryFailure.REPORT_INVALID, readFailed = true))
      return false
    }
    val report = decoded.copy(retirement = RetirementSnapshot.decode(retirement))
    val diagnostics = RuntimeStatusDiagnostics.decode(extras, report.detail)
    waiter.expectsEnrichment = waiter.request.includeIconTheme && waiter.request.progressive && diagnostics.supportsProgressive
    if (!waiter.core.complete(RuntimeStatusUiState(report = report, diagnostics = diagnostics))) return false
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
      report.iconTheme?.let { logTheme(context, it) }
    }
    return true
  }

  private fun logTheme(context: Context, theme: SystemIconThemeReport) {
    logThemeChange(theme) { summary ->
      val configured = AppLogStore.level(context)
      if (AppLogStore.Level.INFO.priority < configured.priority) false
      else {
        AppLogStore.record(context, AppLogStore.Level.INFO, summary)
        true
      }
    }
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
        RuntimeStatusInbox.REPORT_METHOD -> RuntimeStatusInbox.accept(arg, context, extras?.getString(RetirementSnapshot.EXTRA), extras)
        RuntimeStatusInbox.REPORT_THEME_METHOD, RuntimeStatusInbox.REPORT_PREVIEW_METHOD ->
          extras != null && RuntimeStatusInbox.acceptEnrichment(method, arg, extras, context)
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
