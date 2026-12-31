package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.xposed.MonetSyncQueue.Change

class MonetMonitorSchedulingTest {
  @Test fun queuedImmediateKeepsItsPositionUntilDispatch() {
    val queue = MonetSyncQueue()
    assertEquals(Change.POST, queue.request(false))
    assertEquals(Change.PROMOTE, queue.request(true))
    repeat(10) {
      assertEquals(Change.KEEP, queue.request(true))
      assertEquals(Change.KEEP, queue.request(false))
    }
    queue.started()
    assertEquals(Change.POST, queue.request(true))
  }

  @Test fun readyBurstLatchesResyncSeparatelyForOneFollowUp() {
    val queue = LauncherReadyQueue()
    assertTrue(queue.enqueue(false))
    assertFalse(queue.enqueue(true))
    assertFalse(queue.enqueue(false))
    assertTrue(queue.begin())
    repeat(20) { assertFalse(queue.enqueue(it == 1)) }
    assertTrue(queue.finish())
    assertFalse(queue.enqueue(false))
    assertTrue(queue.begin())
    assertFalse(queue.finish())
    assertTrue(queue.enqueue(false))
    assertFalse(queue.begin())
    assertFalse(queue.finish())
  }

  @Test fun reconnectsCannotSlideDeadlineAndPidReuseOrGreetingResetsDelay() {
    val backoff = LauncherReadyBackoff()
    val process = NativeMonetProcessIdentity(100, 1)
    var now = 100L
    for (delay in listOf(250L, 500L, 1_000L, 2_000L, 2_000L)) {
      backoff.failed(process, now)
      assertEquals(delay, backoff.remaining(process, now))
      backoff.failed(process, now + delay / 2)
      assertEquals(delay / 2, backoff.remaining(process, now + delay / 2))
      now += delay
      assertEquals(0L, backoff.remaining(process, now))
    }
    backoff.failed(process, now)
    val next = process.copy(startTicks = 2)
    assertEquals(0L, backoff.remaining(next, now))
    backoff.failed(next, now)
    assertEquals(250L, backoff.remaining(next, now))
    backoff.reset()
    assertEquals(0L, backoff.remaining(next, now))
    backoff.failed(next, now)
    assertEquals(250L, backoff.remaining(next, now))
  }

  @Test fun coldStatusLookupsReserveDeliveryTime() {
    assertTrue(hasStatusLookupBudget(100L, 5_600L))
    assertFalse(hasStatusLookupBudget(100L, 5_601L))
    assertFalse(hasStatusLookupBudget(100L, 10_100L))
  }
}
