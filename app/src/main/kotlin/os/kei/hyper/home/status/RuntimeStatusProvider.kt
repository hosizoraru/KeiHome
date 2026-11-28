package os.kei.hyper.home.status

import android.content.ContentProvider
import android.content.ContentValues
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
  val reports = latest.asStateFlow()

  fun register(requestId: String): CompletableDeferred<RuntimeStatusReport> {
    val deferred = CompletableDeferred<RuntimeStatusReport>()
    pending[requestId] = deferred
    return deferred
  }

  fun unregister(requestId: String, deferred: CompletableDeferred<RuntimeStatusReport>) {
    pending.remove(requestId, deferred)
  }

  fun accept(raw: String?): Boolean {
    val report = RuntimeStatusReport.decode(raw) ?: return false
    latest.value = report
    pending[report.requestId]?.let { waiter ->
      if (report.userId == Process.myUid() / 100_000 &&
        report.isFresh(SystemClock.elapsedRealtime())) {
        waiter.complete(report)
      }
    }
    return true
  }
}

/** System UID may reach an unexported provider; other apps cannot publish a health receipt. */
class RuntimeStatusProvider : ContentProvider() {
  override fun onCreate(): Boolean = true

  override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
    check(Binder.getCallingUid() == Process.SYSTEM_UID) { "Runtime status requires the system owner" }
    return Bundle().apply {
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
        RuntimeStatusInbox.REPORT_METHOD -> RuntimeStatusInbox.accept(arg)
        IconPackImportProtocol.REPORT_METHOD -> IconPackImportProtocol.accept(requireNotNull(context), extras)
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
