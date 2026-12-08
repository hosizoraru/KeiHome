package os.kei.hyper.home.xposed

import android.app.Activity
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Bootstrap-safe cross-classloader handoff codec for Bilibili's hot-reloadable footer runtime.
 *
 * Preserves the v1 4-slot `Object[]` wire layout (`[HANDOFF, moduleState, activityRef, composeScopeRef]`)
 * so old and new API 102 generations remain wire-compatible without leaking retired module classes.
 */
internal data class BilibiliFooterHandoff(
  val moduleState: Any?,
  val activityRef: WeakReference<*>?,
  val composeScopeRef: WeakReference<*>?,
) {
  fun activity(): Activity? = activityRef?.get() as? Activity

  fun composeScope(): Any? = composeScopeRef?.get()

  fun encode(moduleState: Any? = this.moduleState): Array<Any?> =
    arrayOf(
      HANDOFF_TAG,
      moduleState,
      exactWeakReference(activityRef),
      exactWeakReference(composeScopeRef),
    )

  companion object {
    const val HANDOFF_TAG = "keihome.bilibili.window.v1"

    fun capture(activity: Activity?, composeScope: WeakReference<*>?): BilibiliFooterHandoff =
      BilibiliFooterHandoff(
        moduleState = null,
        activityRef = activity?.let { WeakReference(it) },
        composeScopeRef = exactWeakReference(composeScope),
      )

    fun decode(saved: Any?): BilibiliFooterHandoff? {
      if (saved == null || saved.javaClass !== Array<Any?>::class.java) return null
      val array = saved as Array<*>
      if (array.size != 4 || array[0] != HANDOFF_TAG) return null
      val activityRef = parseExactWeakReference(array[2]) ?: return null
      val composeRef = parseExactWeakReference(array[3]) ?: return null
      return BilibiliFooterHandoff(
        moduleState = array[1],
        activityRef = activityRef.value,
        composeScopeRef = composeRef.value,
      )
    }

    private fun exactWeakReference(ref: WeakReference<*>?): WeakReference<*>? {
      if (ref == null) return null
      return if (ref.javaClass === WeakReference::class.java) ref else ref.get()?.let { WeakReference(it) }
    }

    private class ParsedRef(val value: WeakReference<*>?)

    private fun parseExactWeakReference(raw: Any?): ParsedRef? = when {
      raw == null -> ParsedRef(null)
      raw.javaClass === WeakReference::class.java -> ParsedRef(raw as WeakReference<*>)
      else -> null
    }
  }
}

/**
 * Atomic, bounded, fail-closed retirement coordinator for [BilibiliHomeFooterRuntime].
 *
 * Replaces unbounded/long 6s `FutureTask.get` blocking and prevents torn state on timeout:
 * - Transitions `ACTIVE -> RETIRING -> CLAIMED -> RETIRED`.
 * - If the main thread does not claim cleanup within [timeoutMs], atomically reverts
 *   `RETIRING -> ACTIVE` so any late queued runnable becomes a strict no-op and the live
 *   runtime remains healthy until the next reload attempt.
 * - Once retired, caches the resulting [T] handoff so repeated [retire] calls are idempotent.
 */
internal class BilibiliFooterRetirement<T>(
  private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
  private val isMainThread: () -> Boolean,
  private val postFront: (Runnable) -> Boolean,
  private val removeCallback: (Runnable) -> Unit = {},
) {
  private class Attempt

  private val state = AtomicReference<Any>(STATE_ACTIVE)
  private val cachedHandoff = AtomicReference<T?>(null)

  val isRetired: Boolean
    get() = state.get() === STATE_RETIRED || state.get() === STATE_CLAIMED

  fun retire(cleanupOnMain: () -> T): T? {
    if (state.get() === STATE_RETIRED) return cachedHandoff.get()
    val attempt = Attempt()
    if (!state.compareAndSet(STATE_ACTIVE, attempt)) {
      return if (state.get() === STATE_RETIRED) cachedHandoff.get() else null
    }
    if (isMainThread()) {
      return executeClaimed(attempt, cleanupOnMain)
    }
    val done = CountDownLatch(1)
    val result = AtomicReference<T?>(null)
    val failure = AtomicReference<Throwable?>(null)
    val task = Runnable {
      try {
        if (!state.compareAndSet(attempt, STATE_CLAIMED)) return@Runnable
        try {
          val handoff = cleanupOnMain()
          cachedHandoff.set(handoff)
          result.set(handoff)
          state.set(STATE_RETIRED)
        } catch (t: Throwable) {
          failure.set(t)
          state.set(STATE_ACTIVE)
        }
      } finally {
        done.countDown()
      }
    }
    if (!postFront(task)) {
      state.compareAndSet(attempt, STATE_ACTIVE)
      return null
    }
    val completed = try {
      done.await(timeoutMs, TimeUnit.MILLISECONDS)
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      false
    }
    if (!completed) {
      // Only roll back if main has not yet claimed this specific attempt.
      if (state.compareAndSet(attempt, STATE_ACTIVE)) {
        removeCallback(task)
        return null
      }
      // Main already entered cleanup (non-blocking teardown); give it a brief finish window.
      val finished = try {
        done.await(CLAIM_FINISH_GRACE_MS, TimeUnit.MILLISECONDS)
      } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
      }
      if (!finished || failure.get() != null) return null
      return if (state.get() === STATE_RETIRED) result.get() ?: cachedHandoff.get() else null
    }
    if (failure.get() != null) return null
    return if (state.get() === STATE_RETIRED) result.get() ?: cachedHandoff.get() else null
  }

  private fun executeClaimed(attempt: Attempt, cleanupOnMain: () -> T): T? {
    if (!state.compareAndSet(attempt, STATE_CLAIMED)) return null
    return try {
      val handoff = cleanupOnMain()
      cachedHandoff.set(handoff)
      state.set(STATE_RETIRED)
      handoff
    } catch (_: Throwable) {
      state.set(STATE_ACTIVE)
      null
    }
  }

  companion object {
    const val DEFAULT_TIMEOUT_MS = 750L
    private const val CLAIM_FINISH_GRACE_MS = 1_500L
    private val STATE_ACTIVE = Any()
    private val STATE_CLAIMED = Any()
    private val STATE_RETIRED = Any()
  }
}
