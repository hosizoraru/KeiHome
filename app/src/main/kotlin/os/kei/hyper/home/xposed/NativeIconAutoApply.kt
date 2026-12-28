package os.kei.hyper.home.xposed

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.lang.ref.WeakReference
import java.lang.reflect.Proxy
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.status.IconPackImportProtocol

/** Uses the resolved native apply task, with an import-bound, single-use authorization. */
internal class NativeIconAutoApply(
  private val contract: ThemeImportProfile.HostContract,
  private val isMainThread: () -> Boolean = { Looper.myLooper() == Looper.getMainLooper() },
  private val miuiOptimizationEnabled: () -> Boolean = ::readMiuiOptimizationEnabled,
) {
  private class ActiveObserver(
    val live: WeakReference<Any>,
    val observer: Any,
  ) {
    val finishScheduled = AtomicBoolean()
    @Volatile var finishTask: Runnable? = null
  }

  private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
  private val activeLock = Any()
  private val active = mutableListOf<ActiveObserver>()

  // Main-thread-only start probe so unrelated manual applies never touch a ThreadLocalMap.
  private var awaitingTaskStart = false
  private var taskStarted = false

  fun onTaskStarted() {
    if (isMainThread() && awaitingTaskStart) taskStarted = true
  }

  private fun launchGlobal(activity: Activity, resource: Any, live: Any): Boolean {
    val ctx = requireNotNull(contract.contextFor("icons"))
    val info = contract.automaticInfo()
    val previousAwaiting = awaitingTaskStart
    val previousStarted = taskStarted
    awaitingTaskStart = true
    taskStarted = false
    return try {
      contract.applyMethod.invoke(null, activity, ctx, resource, info, null, live)
      taskStarted
    } finally {
      awaitingTaskStart = previousAwaiting
      taskStarted = previousStarted
    }
  }

  fun resourceReady(activity: Activity, resource: Any, code: String) {
    val token = activity.intent.getStringExtra(EXTRA) ?: return
    if (code != "icons" || activity.isFinishing || activity.isDestroyed) return
    val id = contract.localIdMethod.invoke(resource) as? String ?: return
    val store = activity.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    val ticketValid = synchronized(ticketLock) {
      validAutoApplyTicket(token, id, store.getString("token", null), store.getString("local", null),
        store.getLong("at", -1), SystemClock.elapsedRealtime(), store.getBoolean("used", true))
    }
    if (!ticketValid) {
      activity.intent.removeExtra(EXTRA)
      if (!activity.isFinishing && !activity.isDestroyed) {
        activity.setResult(Activity.RESULT_CANCELED)
        activity.finish()
      }
      return
    }
    val live = newLiveData(contract, token)
    val launched = observeAndApply(activity, resource, live, token, id) {
      val consumed = synchronized(ticketLock) {
        if (!validAutoApplyTicket(token, id, store.getString("token", null), store.getString("local", null),
            store.getLong("at", -1), SystemClock.elapsedRealtime(), store.getBoolean("used", true))) {
          false
        } else {
          check(store.edit().putBoolean("used", true).commit())
          true
        }
      }
      activity.intent.removeExtra(EXTRA)
      if (consumed) android.util.Log.i("KeiHomeAutoApply", "Starting native icons apply token=$token component=$id")
      consumed
    }
    if (!launched && !activity.isFinishing && !activity.isDestroyed) {
      activity.setResult(Activity.RESULT_CANCELED)
      activity.finish()
    }
  }

  internal fun observeAndApply(activity: Activity, resource: Any, live: Any, token: String, id: String,
    consume: () -> Boolean): Boolean {
    val observerType = contract.observerType
    val activityRef = WeakReference(activity)
    val liveRef = WeakReference(live)
    lateinit var entry: ActiveObserver
    val observer = Proxy.newProxyInstance(observerType.classLoader, arrayOf(observerType)) { proxy, method, args ->
      when (method.name) {
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        "toString" -> "KeiHomeNativeApplyObserver"
        else -> {
          if (method == contract.observerOnChangedMethod) {
            val status = args?.firstOrNull()
            if (completed(contract, status) &&
              entry.finishScheduled.compareAndSet(false, true)) {
              val owner = activityRef.get()
              if (owner == null || owner.isFinishing || owner.isDestroyed) {
                detach(entry)
              } else {
                android.util.Log.i("KeiHomeAutoApply", "Native icons apply task completed token=$token component=$id")
                val task = Runnable {
                  entry.finishTask = null
                  detach(entry)
                  activityRef.get()?.let { current ->
                    if (!current.isDestroyed && !current.isFinishing) {
                      current.setResult(Activity.RESULT_OK)
                      current.finish()
                    }
                  }
                }
                entry.finishTask = task
                if (!mainHandler.post(task)) {
                  entry.finishTask = null
                  detach(entry)
                }
              }
            }
          }
          null
        }
      }
    }
    entry = ActiveObserver(liveRef, observer)
    synchronized(activeLock) {
      active.removeAll { it.live.get() == null && it.finishTask == null }
      active += entry
    }
    // Lifecycle-bound observation is also explicitly detached during API 102 retirement so an
    // active ApplyThemeTask or ThemeDetailActivity never pins a retired module ClassLoader.
    try {
      contract.liveDataObserveMethod.invoke(live, activity, observer)
      // When MIUI optimization is disabled, Global o0.k() opens a modal warning dialog on this
      // Activity instead of starting ApplyThemeTask; skip before invoking o0.j() or consuming the
      // ticket so finishing the Activity cannot leak that dialog or stall for 120s.
      if (contract.family == ThemeImportFamily.GLOBAL && !miuiOptimizationEnabled()) {
        detach(entry)
        return false
      }
      // Busy checks or cancelled onPreExecute can still return without starting a task.
      if (!consume() || (contract.family == ThemeImportFamily.GLOBAL && !launchGlobal(activity, resource, live))) {
        detach(entry)
        return false
      }
      if (contract.family == ThemeImportFamily.CN_PC) {
        contract.applyMethod.invoke(null, activity, "icons", resource, 1, 63, false, live, false, false, true, true)
      }
      return true
    } catch (failure: Throwable) {
      entry.finishTask?.let { task ->
        entry.finishTask = null
        mainHandler.removeCallbacks(task)
      }
      detach(entry)
      throw failure
    }
  }

  private fun detach(entry: ActiveObserver): Boolean {
    val live = entry.live.get()
    if (live != null && runCatching { contract.removeObserver.invoke(live, entry.observer) }.isFailure) return false
    synchronized(activeLock) { active.remove(entry) }
    return true
  }

  /** Detach any live LiveData Proxy observers on the main thread before API 102 retirement. */
  fun detachAll(timeoutMillis: Long = 500L): Boolean {
    val snapshot = synchronized(activeLock) { active.toList() }
    if (snapshot.isEmpty()) return true
    val detach = {
      var allDetached = true
      for (entry in snapshot) {
        entry.finishTask?.let { task ->
          entry.finishTask = null
          mainHandler.removeCallbacks(task)
        }
        if (!detach(entry)) allDetached = false
      }
      allDetached
    }
    if (isMainThread()) return detach()
    val future = FutureTask(detach)
    if (!mainHandler.postAtFrontOfQueue(future)) return false
    return try {
      future.get(timeoutMillis, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
      future.cancel(false)
      mainHandler.removeCallbacks(future)
      false
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      future.cancel(false)
      mainHandler.removeCallbacks(future)
      false
    } catch (_: Exception) {
      false
    }
  }

  companion object {
    internal fun newLiveData(contract: ThemeImportProfile.HostContract, token: String): Any =
      if (contract.family == ThemeImportFamily.GLOBAL) contract.liveDataConstructor.newInstance()
      else contract.liveDataConstructor.newInstance(contract.themeStatusConstructor!!.newInstance(token))

    internal fun completed(contract: ThemeImportProfile.HostContract, status: Any?): Boolean =
      if (contract.family == ThemeImportFamily.GLOBAL) status == true
      else status != null && contract.statusField.getInt(status) == 98

    private fun readMiuiOptimizationEnabled(): Boolean = runCatching {
      Class.forName("android.os.SystemProperties")
        .getMethod("getBoolean", String::class.java, Boolean::class.javaPrimitiveType)
        .invoke(null, "persist.sys.miui_optimization", true) as Boolean
    }.getOrDefault(true)

    private const val STORE = "keihome_auto_apply"
    internal const val EXTRA = IconPackImportProtocol.AUTO_APPLY_TOKEN_EXTRA
    private val ticketLock = Any()

    internal fun isValidToken(token: String): Boolean = IconPackImportProtocol.isValidAutoApplyToken(token)
    internal fun isValidLocalId(id: String): Boolean = IconPackImportProtocol.isValidAutoApplyLocalId(id)

    fun authorize(context: Context, token: String, id: String): Boolean {
      require(isValidToken(token) && isValidLocalId(id))
      synchronized(ticketLock) {
        val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
        if (store.getString("token", null) == token)
          return store.getString("local", null) == id && !store.getBoolean("used", true)
        return store.edit().putString("token", token).putString("local", id)
          .putLong("at", SystemClock.elapsedRealtime()).putBoolean("used", false).commit()
      }
    }
  }
}

internal fun validAutoApplyTicket(token: String, id: String, expectedToken: String?, expectedId: String?,
  at: Long, now: Long, used: Boolean): Boolean =
  !used && token == expectedToken && id == expectedId && at >= 0 && now >= at && now - at <= 600_000
