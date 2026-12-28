package os.kei.hyper.home.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.Parcel
import android.os.RemoteException
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import os.kei.hyper.home.status.IconPackImportProtocol

/**
 * Verified client transport for Themes' private import bridge (`IThemePCService` +
 * `GRANT_DESCRIPTOR` extensions). Runs exclusively on a system_server worker thread.
 */
internal object ThemePcBridge {
  const val THEMES_PACKAGE = "com.android.thememanager"
  const val PC_DESCRIPTOR = "com.android.thememanager.service.IThemePCService"

  class UnsupportedContract(
    message: String,
    val retryable: Boolean = true,
  ) : IOException(message)

  private const val DEFAULT_BIND_TIMEOUT_MS = 10_000L
  private val REBIND_DELAYS_MS = longArrayOf(250L, 500L)
  private val EMPTY_DELAYS_MS = longArrayOf()

  fun verifyInstalledContract(context: Context) {
    resolveBridgeService(context)
  }

  private fun resolveBridgeService(context: Context): ComponentName {
    val pkg = context.packageManager.getPackageInfo(THEMES_PACKAGE, 0)
    val app = pkg.applicationInfo
      ?: throw UnsupportedContract("Themes application info unavailable", retryable = false)
    if (app.uid < 0 ||
      app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) {
      throw UnsupportedContract("Themes system application identity unavailable", retryable = false)
    }
    val pm = context.packageManager
    fun component(name: String) = ComponentName(THEMES_PACKAGE, name)
    val flags = PackageManager.MATCH_DISABLED_COMPONENTS
    val name = selectBridgeService(
      cnDetailPresent = {
        try {
          pm.getActivityInfo(component(IconPackImportProtocol.THEME_DETAIL_ACTIVITY), flags)
          true
        } catch (_: PackageManager.NameNotFoundException) { false }
      },
      service = { name ->
        val target = component(name)
        try {
          val info = pm.getServiceInfo(target, flags)
          val enabled = when (pm.getComponentEnabledSetting(target)) {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> info.isEnabled
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> app.enabled
            else -> false
          }
          ServiceCapability(info.exported && enabled && info.applicationInfo.uid == app.uid, info.permission)
        } catch (_: PackageManager.NameNotFoundException) { null }
      },
    )
    return component(name)
  }

  internal data class ServiceCapability(val available: Boolean, val permission: String?)

  internal fun selectBridgeService(cnDetailPresent: () -> Boolean, service: (String) -> ServiceCapability?): String {
    val pc = ThemeIconImportRuntime.SERVICE_CLASS
    service(pc)?.let {
      if (!it.available) throw UnsupportedContract("Unavailable $pc", false)
      return pc
    }
    if (cnDetailPresent()) throw UnsupportedContract("Missing $pc on CN Themes", false)
    val global = IconPackImportProtocol.GLOBAL_THEME_SERVICE
    val host = service(global)
    if (host?.available != true || host.permission != null) throw UnsupportedContract("Unavailable $global", false)
    return global
  }

  fun <T> withNativeImporter(
    context: Context,
    bindTimeoutMs: Long = DEFAULT_BIND_TIMEOUT_MS,
    retry: Boolean = true,
    action: (IBinder) -> T,
  ): T {
    val themesVersion = readThemesVersionSummary(context)
    var enteredAction = false
    return bindWithRetry(
      delaysMs = if (retry) REBIND_DELAYS_MS else EMPTY_DELAYS_MS,
      shouldRetry = { failure -> retry && !enteredAction && failure is UnsupportedContract && failure.retryable },
    ) {
      bindOnce(context, themesVersion, bindTimeoutMs) { binder ->
        enteredAction = true
        action(binder)
      }
    }
  }

  internal fun <T> bindWithRetry(
    delaysMs: LongArray = REBIND_DELAYS_MS,
    pause: (Long) -> Unit = Thread::sleep,
    shouldRetry: (Throwable) -> Boolean,
    attempt: () -> T,
  ): T {
    var index = 0
    while (true) {
      checkInterrupted()
      try {
        return attempt()
      } catch (failure: Throwable) {
        if (failure is InterruptedException) throw failure
        if (index >= delaysMs.size || !shouldRetry(failure)) throw failure
        pause(delaysMs[index++])
      }
    }
  }

  private fun <T> bindOnce(
    context: Context,
    themesVersion: String?,
    bindTimeoutMs: Long = DEFAULT_BIND_TIMEOUT_MS,
    action: (IBinder) -> T,
  ): T {
    val lock = Any()
    val ready = CountDownLatch(1)
    var closed = false
    var remote: IBinder? = null
    var failure = nullBindingMessage(themesVersion)
    val connection = object : ServiceConnection {
      override fun onServiceConnected(name: ComponentName, service: IBinder) = synchronized(lock) {
        if (!closed) { remote = service; ready.countDown() }
      }
      override fun onServiceDisconnected(name: ComponentName) = synchronized(lock) {
        if (!closed) {
          remote = null
          failure = "Themes import bridge disconnected"
          ready.countDown()
        }
      }
      override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
      override fun onNullBinding(name: ComponentName) = synchronized(lock) {
        if (!closed) { remote = null; ready.countDown() }
      }
    }
    // Intent data participates in Android's binding cache key. A new request must not reuse a
    // guarded Binder from a retired Themes module generation.
    val intent = Intent(ThemeIconImportRuntime.PRIVATE_ACTION)
      .setComponent(resolveBridgeService(context))
      .setData(Uri.parse("keihome-icon-import://bridge/${UUID.randomUUID()}"))
    var attempted = false
    try {
      checkInterrupted()
      attempted = true
      // Direct callbacks do only locked state publication. No reply thread or main-looper work
      // is created; closing below makes late framework callbacks inert before worker retirement.
      if (!context.bindService(intent, Context.BIND_AUTO_CREATE, Executor { it.run() }, connection)) {
        throw UnsupportedContract("Could not bind the Themes import bridge", retryable = false)
      }
      if (!ready.await(bindTimeoutMs, TimeUnit.MILLISECONDS)) {
        throw UnsupportedContract("Themes import bridge bind timed out", retryable = false)
      }
      checkInterrupted()
      val binder = synchronized(lock) { remote ?: throw UnsupportedContract(failure, retryable = true) }
      return action(verifyPcBinder(binder, themesVersion))
    } finally {
      synchronized(lock) { closed = true; remote = null }
      if (attempted) {
        try { context.unbindService(connection) } catch (_: IllegalArgumentException) { /* No binding was established. */ }
      }
    }
  }

  fun verifyPcBinder(binder: IBinder, themesVersion: String? = null): IBinder {
    if (!binder.isBinderAlive) throw UnsupportedContract("Themes import bridge died", retryable = true)
    val descriptor = try {
      binder.interfaceDescriptor
    } catch (_: RemoteException) {
      throw UnsupportedContract("Themes import bridge died", retryable = true)
    } catch (failure: SecurityException) {
      if (isRetiredBridgeError(failure)) throw UnsupportedContract("Themes import bridge retired", retryable = true)
      throw failure
    }
    if (descriptor.isNullOrEmpty() && !binder.isBinderAlive) {
      throw UnsupportedContract("Themes import bridge died", retryable = true)
    }
    if (descriptor == ThemeIconImportRuntime.DIAGNOSTIC_DESCRIPTOR) {
      val reason = readDiagnosticReason(binder)
      throw UnsupportedContract(formatBridgeDiagnostic(themesVersion, reason), retryable = false)
    }
    if (descriptor != PC_DESCRIPTOR) {
      throw UnsupportedContract("Native PC importer ABI mismatch", retryable = false)
    }
    return binder
  }

  private fun readDiagnosticReason(binder: IBinder): String {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
      data.writeInterfaceToken(ThemeIconImportRuntime.DIAGNOSTIC_DESCRIPTOR)
      if (!binder.transact(ThemeIconImportRuntime.READ_DIAGNOSTIC, data, reply, 0)) {
        "Themes diagnostic status unreadable"
      } else {
        reply.readException()
        reply.readString()?.trim()?.takeIf { it.isNotEmpty() } ?: "Themes contract unavailable"
      }
    } catch (_: RemoteException) {
      throw UnsupportedContract("Themes import bridge died", retryable = true)
    } catch (failure: SecurityException) {
      if (isRetiredBridgeError(failure)) throw UnsupportedContract("Themes import bridge retired", retryable = true)
      throw failure
    } finally {
      reply.recycle()
      data.recycle()
    }
  }

  private fun readThemesVersionSummary(context: Context): String? = runCatching {
    val info = context.packageManager.getPackageInfo(THEMES_PACKAGE, 0)
    val name = info.versionName?.trim()?.takeIf { it.isNotEmpty() }
    val code = info.longVersionCode
    if (name != null) "$name/$code" else code.toString()
  }.getOrNull()

  internal fun nullBindingMessage(themesVersion: String?): String {
    val suffix = themesVersion?.let { " (Themes $it)" }.orEmpty()
    return "Themes import bridge returned null$suffix; check the Themes module scope or conflicting Themes Xposed modules"
  }

  internal fun formatBridgeDiagnostic(themesVersion: String?, reason: String): String {
    val suffix = themesVersion?.let { " (Themes $it)" }.orEmpty()
    return "Themes import bridge unavailable$suffix: $reason"
  }

  fun pcRequest(binder: IBinder, code: Int, value: String): JSONObject {
    checkInterrupted()
    val json = transact(
      binder = binder,
      descriptor = PC_DESCRIPTOR,
      code = code,
      unsupportedMessage = "Unsupported Binder transaction $code",
      write = { it.writeString(value) },
      read = { it.readString() },
    ) ?: throw IOException("Empty native PC reply")
    return JSONObject(json)
  }

  fun <T> grantTransact(
    binder: IBinder,
    code: Int,
    unsupportedMessage: String = "Unsupported Binder transaction $code",
    write: (Parcel) -> Unit,
    read: (Parcel) -> T,
  ): T = transact(
    binder = binder,
    descriptor = ThemeIconImportRuntime.GRANT_DESCRIPTOR,
    code = code,
    unsupportedMessage = unsupportedMessage,
    write = write,
    read = read,
  )

  fun <T> grantTransactOrNull(
    binder: IBinder,
    code: Int,
    write: (Parcel) -> Unit,
    read: (Parcel) -> T?,
  ): T? {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
      data.writeInterfaceToken(ThemeIconImportRuntime.GRANT_DESCRIPTOR)
      write(data)
      if (!binder.transact(code, data, reply, 0)) return null
      reply.readException()
      return read(reply)
    } catch (failure: SecurityException) {
      if (isRetiredBridgeError(failure)) throw UnsupportedContract("Themes import bridge retired")
      throw failure
    } finally {
      reply.recycle()
      data.recycle()
    }
  }

  private fun <T> transact(
    binder: IBinder,
    descriptor: String,
    code: Int,
    unsupportedMessage: String,
    write: (Parcel) -> Unit,
    read: (Parcel) -> T,
  ): T {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
      data.writeInterfaceToken(descriptor)
      write(data)
      if (!binder.transact(code, data, reply, 0)) throw UnsupportedContract(unsupportedMessage, retryable = false)
      reply.readException()
      return read(reply)
    } catch (failure: SecurityException) {
      if (isRetiredBridgeError(failure)) throw UnsupportedContract("Themes import bridge retired", retryable = true)
      throw failure
    } finally {
      reply.recycle()
      data.recycle()
    }
  }

  private fun isRetiredBridgeError(failure: SecurityException): Boolean =
    failure.message?.contains("Themes import bridge retired") == true

  private fun checkInterrupted() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException("Native icon request interrupted")
  }
}
