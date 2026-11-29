package os.kei.hyper.home.xposed

import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliFooterHandoffTest {
  private class SubclassedWeakRef<T>(value: T) : WeakReference<T>(value)

  @Test
  fun handoffCodecRoundTripsV1BootstrapArrayAndRejectsForeignOrSubclassedPayloads() {
    val scopeObj = Any()
    val handoff = BilibiliFooterHandoff(
      moduleState = "nested-state",
      activityRef = null,
      composeScopeRef = WeakReference(scopeObj),
    )
    val wire = handoff.encode("override-state")
    assertEquals(4, wire.size)
    assertEquals(BilibiliFooterHandoff.HANDOFF_TAG, wire[0])
    assertEquals("override-state", wire[1])

    val decoded = BilibiliFooterHandoff.decode(wire)
    assertNotNull(decoded)
    assertEquals("override-state", decoded!!.moduleState)
    assertNull(decoded.activityRef)
    assertSame(scopeObj, decoded.composeScope())

    // Reject wrong tag, wrong length, non-Object[], and WeakReference subclasses.
    assertNull(BilibiliFooterHandoff.decode(arrayOf<Any?>("other", null, null, null)))
    assertNull(BilibiliFooterHandoff.decode(arrayOf<Any?>(BilibiliFooterHandoff.HANDOFF_TAG, null, null)))
    assertNull(BilibiliFooterHandoff.decode(arrayOf("a", "b", "c", "d")))
    assertNull(
      BilibiliFooterHandoff.decode(
        arrayOf<Any?>(BilibiliFooterHandoff.HANDOFF_TAG, null, SubclassedWeakRef(scopeObj), null),
      ),
    )
  }

  @Test
  fun retirementTimeoutRevertsToActiveWithoutTornStateAndAllowsSubsequentRetry() {
    var pendingTask: Runnable? = null
    val removed = AtomicBoolean(false)
    val cleanupCount = AtomicInteger(0)
    val retirement = BilibiliFooterRetirement<String>(
      timeoutMs = 30L,
      isMainThread = { false },
      postFront = { runnable -> pendingTask = runnable; true },
      removeCallback = { removed.set(true) },
    )

    // First attempt times out because main never runs the posted task.
    assertNull(retirement.retire { cleanupCount.incrementAndGet(); "handoff-1" })
    assertTrue(removed.get())
    assertFalse(retirement.isRetired)

    // Even if the stale task still fires late, it must be a no-op!
    pendingTask?.run()
    assertEquals(0, cleanupCount.get())
    assertFalse(retirement.isRetired)

    // Subsequent retry on a responsive main dispatcher succeeds cleanly.
    val executor = Executors.newSingleThreadExecutor()
    try {
      val ready = CountDownLatch(1)
      val responsive = BilibiliFooterRetirement<String>(
        timeoutMs = 500L,
        isMainThread = { false },
        postFront = { runnable -> executor.execute { ready.countDown(); runnable.run() }; true },
      )
      assertEquals("handoff-2", responsive.retire { cleanupCount.incrementAndGet(); "handoff-2" })
      assertTrue(responsive.isRetired)
      assertEquals(1, cleanupCount.get())
      // Idempotent second call returns cached handoff without re-running cleanup.
      assertEquals("handoff-2", responsive.retire { cleanupCount.incrementAndGet(); "handoff-3" })
      assertEquals(1, cleanupCount.get())
    } finally {
      executor.shutdownNow()
    }
  }

  @Test
  fun retirementOnMainThreadRunsInlineWithoutPostingAndPreservesInterruptFlag() {
    val posted = AtomicBoolean(false)
    val retirement = BilibiliFooterRetirement<String>(
      timeoutMs = 50L,
      isMainThread = { true },
      postFront = { posted.set(true); true },
    )
    assertEquals("inline", retirement.retire { "inline" })
    assertFalse(posted.get())
    assertTrue(retirement.isRetired)

    // Interrupt flag preserved when awaiting retirement off main thread.
    val stalled = BilibiliFooterRetirement<String>(
      timeoutMs = 500L,
      isMainThread = { false },
      postFront = { true },
    )
    Thread.currentThread().interrupt()
    try {
      assertNull(stalled.retire { "never" })
      assertTrue(Thread.interrupted())
      assertFalse(stalled.isRetired)
    } finally {
      Thread.interrupted()
    }
  }
}
