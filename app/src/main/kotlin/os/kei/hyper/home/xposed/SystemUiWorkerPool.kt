package os.kei.hyper.home.xposed

import android.os.Process
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Bounded 2-thread daemon pool + coalesced diagnostic flusher for SystemUI host work.
 * Replaces unbounded per-task raw Thread creation while keeping retirement quiescence exact.
 */
internal class SystemUiWorkerPool(
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val deliverDiagnostic: (message: String, failure: Throwable) -> Unit,
  private val deliverLog: (priority: Int, tag: String, message: String) -> Unit = { _, _, _ -> },
  private val setBackgroundPriority: () -> Unit = {
    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
  },
  private val logLocalWarning: (String, Throwable?) -> Unit = { message, failure ->
    if (failure != null) Log.w(TAG, message, failure) else Log.w(TAG, message)
  },
) {
  private sealed interface QueuedEntry {
    data class Diagnostic(val message: String, val failure: Throwable) : QueuedEntry
    data class Event(val priority: Int, val tag: String, val message: String) : QueuedEntry
  }

  private val threadIds = AtomicInteger(1)
  private val activeWorkers = AtomicInteger(0)
  private val diagnosticQueue = ArrayBlockingQueue<QueuedEntry>(16)
  private val diagnosticsScheduled = AtomicBoolean()
  private val poolLock = Any()
  private val ownedThreads = ConcurrentHashMap.newKeySet<Thread>()

  @Volatile private var executor = newExecutor()

  private fun newExecutor(): ThreadPoolExecutor = ThreadPoolExecutor(
    2,
    2,
    10L,
    TimeUnit.SECONDS,
    LinkedBlockingQueue(),
  ) { runnable ->
    Thread(runnable, "KeiHomeSystemUi-${threadIds.getAndIncrement()}").apply {
      isDaemon = true
      contextClassLoader = ClassLoader.getSystemClassLoader()
      ownedThreads.add(this)
    }
  }.apply {
    allowCoreThreadTimeOut(true)
  }

  fun isIdle(): Boolean = activeWorkers.get() == 0

  fun shutdown() {
    executor.shutdown()
  }

  /** Shut down pool threads and wait up to [deadlineNanos] so retired ClassLoader roots drop. */
  fun shutdownAndAwait(deadlineNanos: Long): Boolean {
    val current = synchronized(poolLock) { executor.also { it.shutdown() } }
    val remainingPool = (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)
    val terminated = if (current.isTerminated) {
      true
    } else {
      try {
        current.awaitTermination(remainingPool, TimeUnit.NANOSECONDS)
      } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        current.isTerminated
      }
    }
    if (!terminated) return false
    for (thread in ownedThreads) {
      if (thread === Thread.currentThread()) return false
      if (thread.isAlive) {
        val remaining = (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)
        if (remaining <= 0L) return false
        try {
          TimeUnit.NANOSECONDS.timedJoin(thread, remaining)
        } catch (_: InterruptedException) {
          Thread.currentThread().interrupt()
          return false
        }
        if (thread.isAlive) return false
      }
    }
    ownedThreads.removeAll { !it.isAlive }
    return current.isTerminated && ownedThreads.none { it.isAlive }
  }

  /** Reopen a fresh executor if a retirement attempt rolled back after shutting down. */
  fun reopen() {
    synchronized(poolLock) {
      if (executor.isShutdown) {
        executor = newExecutor()
      }
    }
  }

  fun launch(diagnostic: Boolean = false, action: () -> Unit): Boolean {
    if (!lifecycle.enter()) return false
    activeWorkers.incrementAndGet()
    return try {
      executor.execute {
        try {
          runWithInitializationPriority(
            setPriority = setBackgroundPriority,
            reportFailure = { logLocalWarning("Background priority unavailable; continuing initialization", it) },
            action = action,
          )
        } catch (failure: Throwable) {
          recoverableSystemUiFailure(failure)
          if (diagnostic) {
            diagnosticsScheduled.set(false)
            logLocalWarning("Framework diagnostic worker unavailable", failure)
          } else {
            queueDiagnostic("SystemUI background initialization failed; keeping native behavior", failure)
          }
        } finally {
          activeWorkers.decrementAndGet()
          lifecycle.leave()
        }
      }
      true
    } catch (_: RejectedExecutionException) {
      activeWorkers.decrementAndGet()
      lifecycle.leave()
      false
    } catch (failure: Throwable) {
      activeWorkers.decrementAndGet()
      lifecycle.leave()
      throw failure
    }
  }

  fun queueDiagnostic(message: String, failure: Throwable) {
    // This can run under a framework listener lock. Only local logging/enqueueing here.
    logLocalWarning(message, failure)
    if (diagnosticQueue.offer(QueuedEntry.Diagnostic(message, failure))) flushDiagnostics()
  }

  /**
   * Non-blocking, bounded framework log mirror for low-frequency SystemUI state transitions.
   * Safe to invoke from the SystemUI main thread without risking Binder IPC stalls or API 102
   * hot-reload lock inversions; silently drops when the pool is retiring or saturated.
   */
  fun queueLog(priority: Int, tag: String, message: String) {
    if (diagnosticQueue.offer(QueuedEntry.Event(priority, tag, message))) flushDiagnostics()
  }

  private fun flushDiagnostics() {
    if (!diagnosticsScheduled.compareAndSet(false, true)) return
    try {
      val accepted = launch(diagnostic = true) {
        try {
          while (true) {
            val entry = diagnosticQueue.poll() ?: break
            try {
              when (entry) {
                is QueuedEntry.Diagnostic -> deliverDiagnostic(entry.message, entry.failure)
                is QueuedEntry.Event -> deliverLog(entry.priority, entry.tag, entry.message)
              }
            } catch (reportFailure: Throwable) {
              recoverableSystemUiFailure(reportFailure)
              logLocalWarning("Framework diagnostic delivery unavailable", reportFailure)
            }
          }
        } finally {
          diagnosticsScheduled.set(false)
          if (diagnosticQueue.isNotEmpty()) flushDiagnostics()
        }
      }
      if (!accepted) diagnosticsScheduled.set(false)
    } catch (reportFailure: Throwable) {
      diagnosticsScheduled.set(false)
      recoverableSystemUiFailure(reportFailure)
    }
  }

  private companion object {
    const val TAG = "KeiHomeSystemUiTheme"
  }
}
