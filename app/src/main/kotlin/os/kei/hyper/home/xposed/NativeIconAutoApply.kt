package os.kei.hyper.home.xposed

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** Uses the resolved native apply task, with an import-bound, single-use authorization. */
internal class NativeIconAutoApply(private val apply: Method) {
  private class ActiveObserver(
    val live: WeakReference<Any>,
    val removeObserver: Method?,
    val observer: Any,
    val decor: WeakReference<View>,
    @Volatile var finishTask: Runnable? = null,
  )

  private val activeLock = Any()
  private val active = mutableListOf<ActiveObserver>()

  fun resourceReady(activity: Activity, resource: Any, code: String) {
    val token = activity.intent.getStringExtra(EXTRA) ?: return
    if (code != "icons" || activity.isFinishing || activity.isDestroyed) return
    val id = resource.javaClass.getMethod("getLocalId").invoke(resource) as? String ?: return
    val store = activity.getSharedPreferences(STORE, Context.MODE_PRIVATE)
    if (!validAutoApplyTicket(token, id, store.getString("token", null), store.getString("local", null),
        store.getLong("at", -1), SystemClock.elapsedRealtime(), store.getBoolean("used", true))) return
    check(store.edit().putBoolean("used", true).commit())
    android.util.Log.i("KeiHomeAutoApply", "Starting native icons apply token=$token component=$id")
    activity.intent.removeExtra(EXTRA)
    // ApplyThemeTask mutates the existing ThemeStatus and emits nothing for a null value.
    val statusClass = Class.forName("com.android.thememanager.router.app.entity.ThemeStatus", false,
      resource.javaClass.classLoader)
    val initial = statusClass.getConstructor(String::class.java).newInstance(token)
    val live = apply.parameterTypes[6].getDeclaredConstructor(Any::class.java).newInstance(initial)
    val observe = live.javaClass.methods.single {
      it.parameterCount == 2 && it.parameterTypes[0].isInstance(activity) && it.parameterTypes[1].isInterface
    }
    val observerType = observe.parameterTypes[1]
    val removeObserver = live.javaClass.methods.firstOrNull {
      it.name == "removeObserver" && it.parameterCount == 1 && it.parameterTypes[0] == observerType
    } ?: live.javaClass.methods.firstOrNull {
      it.parameterCount == 1 && it.parameterTypes[0] == observerType && it.returnType == Void.TYPE
    }
    val change = observerType.methods.single { it.parameterCount == 1 && it.returnType == Void.TYPE }.name
    var tracked: ActiveObserver? = null
    val observer = Proxy.newProxyInstance(observerType.classLoader, arrayOf(observerType)) { proxy, method, args ->
      when (method.name) {
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        "toString" -> "KeiHomeNativeApplyObserver"
        else -> {
          if (method.name == change) {
            val status = args?.firstOrNull()
            if (status != null && status.javaClass.getField("status").getInt(status) == 98 &&
              !activity.isFinishing && !activity.isDestroyed) {
              android.util.Log.i("KeiHomeAutoApply", "Native icons apply task completed token=$token component=$id")
              val task = Runnable {
                tracked?.let { entry ->
                  synchronized(activeLock) { active.remove(entry) }
                  try { entry.removeObserver?.invoke(live, proxy) } catch (_: Throwable) {}
                }
                if (!activity.isDestroyed && !activity.isFinishing) {
                  activity.setResult(Activity.RESULT_OK)
                  activity.finish()
                }
              }
              tracked?.finishTask = task
              activity.window.decorView.post(task)
            }
          }
          null
        }
      }
    }
    val entry = ActiveObserver(WeakReference(live), removeObserver, observer, WeakReference(activity.window.decorView))
    tracked = entry
    synchronized(activeLock) {
      active.removeAll { it.live.get() == null }
      active += entry
    }
    // Lifecycle-bound observation is also explicitly detached during API 102 retirement so an
    // active ApplyThemeTask or ThemeDetailActivity never pins a retired module ClassLoader.
    try {
      observe.invoke(live, activity, observer)
      apply.invoke(null, activity, "icons", resource, 1, 63, false, live, false, false, true, true)
    } catch (failure: Throwable) {
      synchronized(activeLock) { active.remove(entry) }
      try { removeObserver?.invoke(live, observer) } catch (_: Throwable) {}
      throw failure
    }
  }

  /** Detach any live LiveData Proxy observers on the main thread before API 102 retirement. */
  fun detachAll(timeoutMillis: Long = 500L): Boolean {
    val snapshot = synchronized(activeLock) {
      active.removeAll { it.live.get() == null }
      active.toList()
    }
    if (snapshot.isEmpty()) return true
    val main = Handler(Looper.getMainLooper())
    val detach = {
      var allDetached = true
      for (entry in snapshot) {
        entry.finishTask?.let { task -> entry.decor.get()?.removeCallbacks(task) }
        val live = entry.live.get()
        if (live != null) {
          val method = entry.removeObserver
          if (method != null) {
            if (runCatching { method.invoke(live, entry.observer) }.isFailure) {
              allDetached = false
            } else {
              synchronized(activeLock) { active.remove(entry) }
            }
          } else {
            allDetached = false
          }
        } else {
          synchronized(activeLock) { active.remove(entry) }
        }
      }
      allDetached
    }
    if (Looper.myLooper() == main.looper) return detach()
    val future = FutureTask(detach)
    if (!main.postAtFrontOfQueue(future)) return false
    return try {
      future.get(timeoutMillis, TimeUnit.MILLISECONDS)
    } catch (_: TimeoutException) {
      future.cancel(false)
      main.removeCallbacks(future)
      false
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      future.cancel(false)
      main.removeCallbacks(future)
      false
    } catch (_: Exception) {
      false
    }
  }

  companion object {
    private const val STORE = "keihome_auto_apply"
    private const val EXTRA = "keihome.AUTO_APPLY_TOKEN"
    fun authorize(context: Context, token: String, id: String): Boolean {
      require(token.matches(Regex("[0-9a-f-]{36}")) && id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
      val store = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
      if (store.getString("token", null) == token)
        return store.getString("local", null) == id && !store.getBoolean("used", true)
      return store.edit().putString("token", token).putString("local", id)
        .putLong("at", SystemClock.elapsedRealtime()).putBoolean("used", false).commit()
    }
  }
}

internal fun validAutoApplyTicket(token: String, id: String, expectedToken: String?, expectedId: String?,
  at: Long, now: Long, used: Boolean): Boolean =
  !used && token == expectedToken && id == expectedId && at >= 0 && now >= at && now - at <= 600_000
