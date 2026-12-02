package os.kei.hyper.home.xposed

import android.os.Looper
import java.util.concurrent.TimeUnit

/** Close admission before draining hooks, preference callbacks and owned installation work. */
internal class ThemeCompatibilityLifecycle(
  private val drainTimeoutMillis: Long = 1_000L,
  private val isMainThread: () -> Boolean = {
    Looper.getMainLooper()?.let { it == Looper.myLooper() } == true
  },
) {
  private val lock = java.lang.Object()
  private var active = 0
  private var retiring = false
  private var retired = false
  @Volatile var retirementFailure: String? = null
    private set

  init {
    require(drainTimeoutMillis >= 0)
  }

  fun enter(): Boolean = synchronized(lock) {
    if (retiring || retired) false else { active++; true }
  }

  fun leave() = synchronized(lock) {
    check(active > 0)
    active--
    if (retiring && active == 0) lock.notifyAll()
  }

  fun retire(
    workersStopped: () -> Boolean = { true },
    onAdmissionClosed: () -> Unit = {},
    saveState: () -> Unit,
  ): Boolean {
    synchronized(lock) {
      if (retired) return true
      if (retiring) return false
      retiring = true
      retirementFailure = null
    }
    var complete = false
    try {
      onAdmissionClosed()
      synchronized(lock) {
        if (active != 0) {
          if (isMainThread()) {
            retirementFailure = "activeCallbacks=$active; refusing main-thread wait"
            return false
          }
          val timeoutNanos = TimeUnit.MILLISECONDS.toNanos(drainTimeoutMillis)
          val started = System.nanoTime()
          while (active != 0) {
            val remaining = timeoutNanos - (System.nanoTime() - started)
            if (remaining <= 0) {
              retirementFailure = "callback drain timed out; activeCallbacks=$active"
              return false
            }
            // Release admission's monitor so existing callbacks and installs can leave.
            lock.wait(remaining / 1_000_000L, (remaining % 1_000_000L).toInt())
          }
        }
      }
      if (!workersStopped()) {
        retirementFailure = "owned worker has not exited"
        return false
      }
      // Framework listener removal can wait for a Binder callback which calls enter().
      // Close admission first, then clean up without holding the admission monitor.
      saveState()
      complete = true
      return true
    } catch (failure: Throwable) {
      recoverableSystemUiFailure(failure)
      retirementFailure = "cleanup ${failure.javaClass.simpleName}: ${failure.message}"
      return false
    } finally {
      synchronized(lock) {
        if (complete) retired = true
        retiring = false
      }
    }
  }
}
