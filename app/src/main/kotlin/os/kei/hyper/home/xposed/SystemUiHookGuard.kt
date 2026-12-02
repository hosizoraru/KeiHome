package os.kei.hyper.home.xposed

import java.lang.reflect.InvocationTargetException
import java.util.concurrent.atomic.AtomicBoolean

/** The caller must keep chain.proceed() outside this optional-work boundary. */
internal class SystemUiHookGuard(private val onFailure: (Throwable) -> Unit) {
  @PublishedApi internal val disabled = AtomicBoolean()
  // Only a bootstrap-loaded array is retained in host threads after this generation retires.
  @PublishedApi internal val running: ThreadLocal<BooleanArray> =
    ThreadLocal.withInitial { BooleanArray(1) }

  inline fun <T> run(fallback: T, crossinline action: () -> T): T {
    if (disabled.get()) return fallback
    val flag = running.get() ?: BooleanArray(1).also(running::set)
    if (flag[0]) return fallback
    flag[0] = true
    try {
      return action()
    } catch (failure: Throwable) {
      disableAfterFailure(failure)
      return fallback
    } finally {
      flag[0] = false
    }
  }

  @PublishedApi internal fun disableAfterFailure(failure: Throwable) {
    val cause = recoverableSystemUiFailure(failure)
    if (disabled.compareAndSet(false, true)) {
      try {
        onFailure(cause)
      } catch (reportFailure: Throwable) {
        recoverableSystemUiFailure(reportFailure)
      }
    }
  }
}

internal fun recoverableSystemUiFailure(failure: Throwable): Throwable {
  var cause = failure
  while (cause is InvocationTargetException && cause.targetException != null) {
    cause = cause.targetException
  }
  if (cause is VirtualMachineError || cause is ThreadDeath) throw cause
  if (cause is InterruptedException) Thread.currentThread().interrupt()
  return cause
}
