package os.kei.hyper.home.status

import android.content.SharedPreferences
import android.os.Process
import android.os.SystemClock
import io.github.libxposed.service.XposedService
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
  private const val REQUEST_STARTED = "request_started"
  private const val REQUEST_THEME = "request_theme"
  private const val DESKTOP_ACTION = "desktop_action"
  // Serialize writes to the shared RemotePreferences mailbox so concurrent status and
  // desktop-appearance requests never overwrite each other's active REQUEST_ID.
  private val mailboxMutex = Mutex()

  fun readRequest(preferences: SharedPreferences?): RuntimeStatusRequest? {
    val values = preferences?.all ?: return null
    return RuntimeStatusRequest(
      values[REQUEST_ID] as? String ?: return null,
      values[REQUEST_USER] as? Int ?: return null,
      values[REQUEST_STARTED] as? Long ?: return null,
      values[REQUEST_THEME] as? Boolean ?: false,
      (values[DESKTOP_ACTION] as? String)?.let { value ->
        DesktopAppearanceAction.entries.firstOrNull { it.name == value } ?: return null
      },
    )
  }

  private fun submit(service: XposedService, request: RuntimeStatusRequest) {
    check(service.getRemotePreferences(GROUP).edit()
      .putString(REQUEST_ID, request.id)
      .putInt(REQUEST_USER, request.userId)
      .putBoolean(REQUEST_THEME, request.includeIconTheme)
      .putString(DESKTOP_ACTION, request.desktopAction?.name)
      .putLong(REQUEST_STARTED, request.startedAtElapsed).commit()) { "Runtime status request failed" }
  }

  suspend fun query(
    service: XposedService,
    includeIconTheme: Boolean = false,
    timeoutMs: Long = 6_000L,
  ): RuntimeStatusReport? = withContext(Dispatchers.IO) {
    mailboxMutex.withLock {
      val request = RuntimeStatusRequest(UUID.randomUUID().toString(), Process.myUid() / 100_000,
        SystemClock.elapsedRealtime(), includeIconTheme, null)
      val waiter = RuntimeStatusInbox.register(request.id)
      try {
        withTimeoutOrNull(timeoutMs) {
          submit(service, request)
          currentCoroutineContext().ensureActive()
          val report = waiter.await()
          report.takeIf { it.matches(request, SystemClock.elapsedRealtime()) }
        }
      } finally {
        RuntimeStatusInbox.unregister(request.id, waiter)
      }
    }
  }

  suspend fun queryDesktopAppearance(service: XposedService, action: DesktopAppearanceAction):
    DesktopAppearanceReport? = withContext(Dispatchers.IO) {
    mailboxMutex.withLock {
      val request = RuntimeStatusRequest(UUID.randomUUID().toString(), Process.myUid() / 100_000,
        SystemClock.elapsedRealtime(), false, action)
      withTimeoutOrNull(9_000L) {
        submit(service, request)
        DesktopAppearanceInbox.reports.first { it?.matches(request, SystemClock.elapsedRealtime()) == true }
      }
    }
  }
}
