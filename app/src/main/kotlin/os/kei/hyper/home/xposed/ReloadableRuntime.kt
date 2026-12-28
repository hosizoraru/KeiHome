package os.kei.hyper.home.xposed

import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/**
 * Uniform API 102 hot-reload contract implemented by per-process runtimes owned by [KeiHomeModule].
 */
internal interface ReloadableRuntime {
  val exportedHostLoader: ClassLoader?
    get() = null

  fun retire(saveState: () -> Unit): Boolean

  fun retirementStatus(): String
}

internal fun findMatchingIconHook(
  oldHooks: List<XposedInterface.HookHandle>,
  id: String,
  executable: Executable,
): XposedInterface.HookHandle? {
  val matches = oldHooks.filter { it.id == id && it.executable == executable }
  require(matches.size <= 1) { "Multiple old hooks match $id and $executable" }
  return matches.singleOrNull()
}

internal fun installOrReplaceIconHook(
  xposed: XposedInterface,
  previous: XposedInterface.HookHandle?,
  id: String,
  executable: Executable,
  hooker: XposedInterface.Hooker,
  priority: Int = XposedInterface.PRIORITY_DEFAULT,
): Pair<XposedInterface.HookHandle, XposedInterface.HookHandle?> {
  return if (previous != null) {
    require(previous.id == id && previous.executable == executable)
    previous.replaceHook(hooker) to previous
  } else {
    val builder = xposed.hook(executable).setId(id)
    if (priority != XposedInterface.PRIORITY_DEFAULT) builder.setPriority(priority)
    builder.intercept(hooker) to null
  }
}

/**
 * Transactional hook install/replace ledger for API 102 hot reload.
 *
 * Tracks newly installed handles and consumed inherited handles by object identity so that
 * unreplaced old handles are cleaned up on success, and all installed + unreplaced handles are
 * rolled back on failure.
 */
internal class HookGroup(
  private val xposed: XposedInterface,
  private val oldHooks: List<XposedInterface.HookHandle>,
) {
  private val handles = mutableListOf<XposedInterface.HookHandle>()
  private val replaced = Collections.newSetFromMap(
    IdentityHashMap<XposedInterface.HookHandle, Boolean>(),
  )

  fun preflight(id: String, executable: Executable): XposedInterface.HookHandle? =
    findMatchingIconHook(oldHooks, id, executable)

  fun installOrReplace(
    id: String,
    executable: Executable,
    hooker: XposedInterface.Hooker,
    previous: XposedInterface.HookHandle? = preflight(id, executable),
    priority: Int = XposedInterface.PRIORITY_DEFAULT,
  ): XposedInterface.HookHandle {
    val installed = installOrReplaceIconHook(xposed, previous, id, executable, hooker, priority)
    val handle = installed.first
    if (handle.id != id || handle.executable != executable) {
      try {
        handle.unhook()
      } catch (_: Throwable) {
      }
      throw IllegalArgumentException(
        "Installed hook handle mismatch: expected ($id, $executable) got (${handle.id}, ${handle.executable})",
      )
    }
    return adopt(installed)
  }

  fun adopt(installed: Pair<XposedInterface.HookHandle, XposedInterface.HookHandle?>): XposedInterface.HookHandle {
    installed.second?.let(replaced::add)
    handles += installed.first
    return installed.first
  }

  fun removeUnreplacedOldHooks(onFailure: (Throwable) -> Unit = {}): Boolean {
    var success = true
    oldHooks.forEach { handle ->
      if (!replaced.contains(handle)) {
        try {
          handle.unhook()
        } catch (failure: Throwable) {
          success = false
          onFailure(failure)
        }
      }
    }
    return success
  }

  fun rollback(onFailure: (Throwable) -> Unit = {}) {
    handles.forEach { handle ->
      try {
        handle.unhook()
      } catch (_: Throwable) {
      }
    }
    handles.clear()
    removeUnreplacedOldHooks(onFailure)
  }
}

// Access is serialized by the lifecycle except while retirement waits.
internal class RetiringIconRefreshThreads {
  private val threads = mutableListOf<Thread>()

  fun track(thread: Thread) {
    threads += thread
  }

  fun pruneStopped() {
    threads.removeAll { !it.isAlive }
  }

  fun hasLiveThreads(): Boolean = threads.any { it.isAlive }

  fun snapshot(): List<Thread> = threads.toList()

  fun awaitStopped(deadlineNanos: Long): Boolean = awaitThreadsStopped(threads.toList(), deadlineNanos)

  companion object {
    fun awaitThreadsStopped(snapshot: List<Thread>, deadlineNanos: Long): Boolean {
      for (thread in snapshot) {
        if (thread === Thread.currentThread()) return false
        val remaining = TimeUnit.NANOSECONDS.toMillis(
          (deadlineNanos - System.nanoTime()).coerceAtLeast(0),
        )
        if (thread.isAlive && remaining > 0) {
          try {
            thread.join(remaining)
          } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return false
          }
        }
        if (thread.isAlive) return false
      }
      return true
    }
  }
}

/**
 * Reusable [HandlerThread] wrapper with interrupt-preserving startup, lock-safe shutdown, and
 * bounded retirement draining via [RetiringIconRefreshThreads].
 */
internal class RetiringHandlerThread(
  private val name: String,
  private val priority: Int = Process.THREAD_PRIORITY_DEFAULT,
  private val lock: Any = Any(),
) {
  private var worker: HandlerThread? = null
  private var handler: Handler? = null
  private var stopGeneration = 0L
  private val closing = RetiringIconRefreshThreads()

  fun currentHandlerLocked(): Handler? = handler

  fun post(action: Runnable): Boolean = synchronized(lock) { handler?.post(action) == true }

  fun prepare() {
    val generation = synchronized(lock) {
      if (handler != null) return
      stopGeneration
    }
    val thread = HandlerThread(name, priority).apply {
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    val interrupted = Thread.interrupted()
    var extra: HandlerThread? = null
    try {
      thread.start()
      val ready = Handler(thread.looper)
      synchronized(lock) {
        if (handler == null && stopGeneration == generation) {
          worker = thread
          handler = ready
        } else {
          closing.track(thread)
          extra = thread
        }
      }
    } finally {
      if (interrupted) Thread.currentThread().interrupt()
    }
    extra?.interrupt()
    extra?.quitSafely()
  }

  fun stop(beforeClearLocked: () -> Unit = {}) {
    val retiring = synchronized(lock) {
      stopGeneration++
      beforeClearLocked()
      handler?.removeCallbacksAndMessages(null)
      handler = null
      worker?.also {
        worker = null
        closing.track(it)
      }
    }
    retiring?.interrupt()
    retiring?.quitSafely()
  }

  fun pruneStopped() {
    synchronized(lock) { closing.pruneStopped() }
  }

  fun hasLiveClosing(): Boolean = synchronized(lock) { closing.hasLiveThreads() }

  fun pruneAndHasLiveClosing(): Boolean = synchronized(lock) {
    closing.pruneStopped()
    closing.hasLiveThreads()
  }

  fun awaitStopped(deadlineNanos: Long): Boolean {
    val snapshot = synchronized(lock) { closing.snapshot() }
    return RetiringIconRefreshThreads.awaitThreadsStopped(snapshot, deadlineNanos)
  }
}

internal class IconRefreshReloadLifecycle(
  private val drainTimeoutMillis: Long = 750L,
  private val isMainThread: () -> Boolean = { Thread.currentThread().name == "main" },
) {
  @Suppress("PLATFORM_CLASS_MAPPED_TO_KOTLIN") // Used for timedWait/notifyAll during retirement.
  val lock = java.lang.Object()
  private val retirement = ReentrantLock()
  var activeHooks = 0
  var activeJobs = 0
  @Volatile var retiring = false
    private set
  @Volatile var retired = false
    private set
  @Volatile var lastRetirementFailure: String? = null
    private set

  private val missedConfigOrSwapDuringRetirement = java.util.concurrent.atomic.AtomicBoolean(false)

  fun reconcileMissedConfiguration(reconcile: () -> Unit) {
    if (!retiring && !retired && missedConfigOrSwapDuringRetirement.getAndSet(false)) reconcile()
  }

  fun <T> tryTrackHook(onRejected: () -> T, block: () -> T): T =
    admit(false, onRejected, block)

  fun <T> tryTrackConfiguration(onRejected: () -> T, block: () -> T): T =
    admit(true, onRejected, block)

  private fun <T> admit(configuration: Boolean, onRejected: () -> T, block: () -> T): T {
    val admitted = synchronized(lock) {
      if (retiring || retired) {
        if (configuration && retiring) missedConfigOrSwapDuringRetirement.set(true)
        false
      } else {
        activeHooks += 1
        true
      }
    }
    if (!admitted) return onRejected()
    try {
      return block()
    } finally {
      synchronized(lock) {
        activeHooks -= 1
        if (retiring && activeHooks == 0) lock.notifyAll()
      }
    }
  }

  /** Registration is owned work too; retirement cannot pass an in-flight durable grant write. */
  fun <T> withActiveRuntime(block: () -> T): T =
    tryTrackHook({ error("Icon runtime is retiring") }, block)

  fun retire(
    prepare: () -> Boolean,
    await: () -> Boolean,
    commit: () -> Unit,
    rollback: () -> Unit,
    retireValidation: () -> Boolean = { true },
    resumeValidation: () -> Unit = {},
  ): Boolean {
    if (!retirement.tryLock()) {
      lastRetirementFailure = "retirement already in progress"
      return false
    }
    try {
      synchronized(lock) {
        if (retired || retiring) {
          lastRetirementFailure = if (retired) "already retired" else "already retiring"
          return false
        }
        retiring = true
        // Quiesce short in-flight callbacks instead of randomly rejecting reload
        // whenever a package/configuration callback overlaps the framework request.
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(drainTimeoutMillis)
        while (activeHooks != 0) {
          val left = deadline - System.nanoTime()
          if (left <= 0 || isMainThread()) {
            lastRetirementFailure = "activeHooks=$activeHooks mainThread=${isMainThread()}"
            retiring = false
            return false
          }
          try {
            TimeUnit.NANOSECONDS.timedWait(lock, left)
          } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            lastRetirementFailure = "hook drain interrupted"
            retiring = false
            return false
          }
        }
      }
      var validationRetired = false
      fun recover() {
        // Reopen the validator before admitting registrations or restarting the import worker.
        val validationReopened = try {
          if (validationRetired) resumeValidation()
          true
        } catch (_: Throwable) {
          false
        }
        synchronized(lock) { retiring = false }
        if (validationReopened) {
          try { rollback() } catch (_: Throwable) { }
        }
      }
      try {
        // Shutdown and Looper recovery must never hold the lock used by platform hooks.
        if (!prepare()) {
          lastRetirementFailure = "prepare rejected"
          synchronized(lock) { retiring = false }
          return false
        }
      } catch (failure: Throwable) {
        lastRetirementFailure = "prepare threw ${failure.javaClass.simpleName}"
        recover()
        return false
      }
      var awaitFailure: String? = null
      val stopped = try {
        await().also { if (!it) awaitFailure = "await timed out" }
      } catch (failure: Throwable) {
        awaitFailure = "await threw ${failure.javaClass.simpleName}"
        false
      }
      val committed = synchronized(lock) {
        if (!stopped || activeHooks != 0 || activeJobs != 0) {
          lastRetirementFailure = awaitFailure ?: "in-flight activeHooks=$activeHooks activeJobs=$activeJobs"
          false
        } else try {
          // A slow/failed worker drain must leave periodic converted-icon validation active.
          if (!retireValidation()) {
            lastRetirementFailure = "validation retirement rejected"
            false
          } else {
            validationRetired = true
            commit()
            retired = true
            retiring = false
            lastRetirementFailure = null
            true
          }
        } catch (failure: Throwable) {
          lastRetirementFailure = "commit threw ${failure.javaClass.simpleName}"
          false
        }
      }
      if (!committed) recover()
      return committed
    } finally {
      retirement.unlock()
    }
  }
}
