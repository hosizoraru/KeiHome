package os.kei.hyper.home.status

import android.content.Context
import android.content.SharedPreferences
import android.os.Process
import android.os.SystemClock
import io.github.libxposed.service.XposedService
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Remote preferences authenticate the request; a private provider accepts the system reply. */
internal object RuntimeStatusProtocol {
  const val GROUP = "runtime_status"
  const val REQUEST_ID = "request_id"
  private const val REQUEST_USER = "request_user"
  const val REQUEST_STARTED = "request_started"
  private const val REQUEST_THEME = "request_theme"
  private const val DESKTOP_ACTION = "desktop_action"
  const val PROGRESSIVE = "progressive_v1"
  const val DESKTOP_REQUEST = "desktop_request_v1"
  private val mailboxMutex = Mutex()
  private val desktopMailboxMutex = Mutex()
  @Volatile private var desktopGeneration: Long? = null

  fun readRequest(preferences: SharedPreferences?) = preferences?.all?.let(::decodeRequest)

  fun decodeRequest(values: Map<String, *>): RuntimeStatusRequest? {
    val id = values[REQUEST_ID] as? String ?: return null
    val flag = values[PROGRESSIVE]
    val progressive = flag == "$id|1" || flag == "$id|0"
    return RuntimeStatusRequest(id,
      values[REQUEST_USER] as? Int ?: return null,
      values[REQUEST_STARTED] as? Long ?: return null,
      if (progressive) flag == "$id|1" else values[REQUEST_THEME] == true,
      (values[DESKTOP_ACTION] as? String)?.let { value ->
        DesktopAppearanceAction.entries.firstOrNull { it.name == value } ?: return null
      }, progressive)
  }

  fun desktopValue(request: RuntimeStatusRequest) =
    "${request.id}|${request.userId}|${request.startedAtElapsed}|${requireNotNull(request.desktopAction).name}"

  fun decodeDesktop(value: String?): RuntimeStatusRequest? {
    val fields = value?.split('|')?.takeIf { it.size == 4 } ?: return null
    return RuntimeStatusRequest(fields[0], fields[1].toIntOrNull() ?: return null,
      fields[2].toLongOrNull() ?: return null,
      desktopAction = DesktopAppearanceAction.entries.find { it.name == fields[3] } ?: return null)
  }

  fun progressiveValue(request: RuntimeStatusRequest): String? =
    if (request.progressive) "${request.id}|${if (request.includeIconTheme) 1 else 0}" else null

  private fun submit(service: XposedService, request: RuntimeStatusRequest, desktopSlot: Boolean = false) {
    val editor = service.getRemotePreferences(GROUP).edit()
    if (desktopSlot) editor.putString(DESKTOP_REQUEST, desktopValue(request))
    else editor.putString(REQUEST_ID, request.id)
      .putInt(REQUEST_USER, request.userId)
      .putBoolean(REQUEST_THEME, request.includeIconTheme && !request.progressive)
      .putString(PROGRESSIVE, progressiveValue(request))
      .putString(DESKTOP_ACTION, request.desktopAction?.name)
      .putLong(REQUEST_STARTED, request.startedAtElapsed)
    check(editor.commit()) { "Runtime status request failed" }
  }

  private fun now() = SystemClock.elapsedRealtime()

  // The core mutex ends at the first receipt. Keep the nonce registered through both
  // enrichment stages so even receipts arriving before the app resumes are retained.
  suspend fun query(context: Context, service: XposedService, includeIconTheme: Boolean,
    onCore: (RuntimeStatusUiState) -> Unit, onTheme: (ThemeReceipt) -> Unit) {
    val binding = FrameworkConnection.bindingOf(service)
    var pending: RuntimeStatusInbox.Pending? = null
    suspend fun exchange(legacy: Boolean): RuntimeStatusUiState = withContext(Dispatchers.IO) {
      val queued = now()
      mailboxMutex.withLock {
        val request = RuntimeStatusRequest(UUID.randomUUID().toString(), Process.myUid() / 100_000,
          now(), includeIconTheme, progressive = !legacy)
        val waiter = RuntimeStatusInbox.register(request)
        pending = waiter
        var committed = -1L
        val response = try {
          withTimeoutOrNull(if (legacy) 9_500L else 6_000L) {
            submit(service, request)
            committed = now()
            waiter.core.await()
          } ?: when {
            committed < 0 -> RuntimeStatusUiState(readFailed = true, clientFailure = ClientQueryFailure.SUBMIT_FAILED)
            service.getRemotePreferences(GROUP).getString(REQUEST_ID, null) != request.id ->
              RuntimeStatusUiState(readFailed = true, clientFailure = ClientQueryFailure.SUPERSEDED)
            else -> RuntimeStatusUiState(timedOut = true, clientFailure = ClientQueryFailure.NO_SERVER_RECEIPT)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: Exception) {
          RuntimeStatusUiState(readFailed = true, clientFailure = ClientQueryFailure.SUBMIT_FAILED)
        }
        val end = now()
        val diagnostics = response.diagnostics ?: RuntimeStatusDiagnostics()
        val times = (diagnostics.timings ?: RuntimeStatusTimings()).copy(
          queueMs = (request.startedAtElapsed - queued).toInt(),
          commitMs = ((if (committed < 0) end else committed) - request.startedAtElapsed).toInt(),
          waitMs = if (committed < 0) -1 else (end - committed).toInt())
        if (response.clientFailure != null || end - queued >= 500) {
          AppLogStore.record(context, AppLogStore.Level.WARN,
            "Runtime id=${request.id.take(8)} failure=${response.clientFailure} reason=${diagnostics.reason} $times")
        }
        if (!legacy && response.report != null) {
          desktopGeneration = binding?.generation?.takeIf { diagnostics.supportsDesktopSlot }
        }
        response.copy(diagnostics = diagnostics.copy(timings = times))
      }
    }
    try {
      val core = exchange(legacy = false)
      onCore(core)
      val report = core.report ?: return
      if (!includeIconTheme) return
      if (report.nativeState == NativeRuntimeState.INACTIVE_USER ||
        core.diagnostics?.reason == NativeUnavailableReason.FOREGROUND_USER_UNKNOWN) {
        onTheme(ThemeReceipt(null, EnrichmentStageState.UNAVAILABLE, EnrichmentStageState.UNAVAILABLE))
        return
      }
      val waiter = requireNotNull(pending)
      val failed = ThemeReceipt(null, EnrichmentStageState.FAILED, EnrichmentStageState.UNAVAILABLE)
      if (core.diagnostics?.supportsProgressive != true) {
        RuntimeStatusInbox.unregister(waiter)
        val theme = exchange(legacy = true).report?.iconTheme
        onTheme(if (theme == null) failed else ThemeReceipt(theme,
          if (theme.source == SystemIconThemeReport.Source.UNAVAILABLE) EnrichmentStageState.UNAVAILABLE else EnrichmentStageState.READY,
          if (theme.previewKey != null) EnrichmentStageState.READY else EnrichmentStageState.UNAVAILABLE))
        return
      }
      val deadline = waiter.request.startedAtElapsed + RuntimeStatusRequest.ENRICHMENT_LIFETIME_MS
      val metadata = withTimeoutOrNull((deadline - now()).coerceAtLeast(1L)) { waiter.theme.await() } ?: failed
      onTheme(metadata)
      if (metadata.previewState == EnrichmentStageState.LOADING) {
        onTheme(withTimeoutOrNull((deadline - now()).coerceAtLeast(1L)) { waiter.preview.await() }
          ?: metadata.copy(previewState = EnrichmentStageState.FAILED))
      }
    } finally {
      pending?.let(RuntimeStatusInbox::unregister)
    }
  }

  suspend fun queryDesktopAppearance(service: XposedService, action: DesktopAppearanceAction):
    DesktopAppearanceReport? = withContext(Dispatchers.IO) {
    val independent = FrameworkConnection.bindingOf(service)?.generation?.let { it == desktopGeneration } == true
    (if (independent) desktopMailboxMutex else mailboxMutex).withLock {
      val request = RuntimeStatusRequest(UUID.randomUUID().toString(), Process.myUid() / 100_000,
        now(), false, action)
      withTimeoutOrNull(9_000L) {
        submit(service, request, independent)
        DesktopAppearanceInbox.reports.first { it?.matches(request, now()) == true }
      }
    }
  }
}
