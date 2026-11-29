package os.kei.hyper.home.xposed

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One finite task per adoption. Platform cache locks must never block the reload callback. */
internal class ModuleRetirementMaintenance {
  @Volatile private var worker: Thread? = null
  private val cancelSignal = CountDownLatch(1)

  @Synchronized fun start(work: () -> Unit) {
    startWithSettle { work() }
  }

  @Synchronized fun startWithSettle(work: (awaitSettle: (Long) -> Boolean) -> Unit) {
    check(worker == null) { "Retirement maintenance already started" }
    val thread = Thread({
      work { delayMillis ->
        if (delayMillis <= 0L) return@work cancelSignal.count > 0L
        try {
          !cancelSignal.await(delayMillis, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
          Thread.currentThread().interrupt()
          false
        }
      }
    }, "KeiHomeRetirement").apply {
      isDaemon = true
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    worker = thread
    thread.start()
  }

  fun awaitStopped(timeoutMillis: Long = 300): Boolean {
    cancelSignal.countDown()
    val thread = synchronized(this) { worker } ?: return true
    if (thread === Thread.currentThread()) return false
    if (!thread.isAlive) return true
    require(timeoutMillis > 0)
    return try {
      thread.join(timeoutMillis)
      !thread.isAlive
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }
  }
}
