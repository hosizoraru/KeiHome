package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceIconTimingTest {
  @Test fun transientFailureRetriesOnlyAtDeadlineAndStopsAfterThreeRetries() {
    val retries = SurfaceIconRetries<String>()
    repeat(3) { attempt ->
      val now = attempt * 5_000L
      assertTrue(retries.failed("clock", now))
      assertTrue(retries.waiting("clock"))
      assertEquals(now + 5_000, retries.nextDeadline)
      assertTrue(retries.takeDue(now + 4_999).isEmpty())
      assertEquals(listOf("clock"), retries.takeDue(now + 5_000))
      assertFalse(retries.waiting("clock"))
      assertTrue(retries.takeDue(now + 5_000).isEmpty())
    }
    assertFalse(retries.failed("clock", 15_000))
    assertNull(retries.nextDeadline)
  }

  @Test fun evictionAndInvalidationCancelPendingRetries() {
    val retries = SurfaceIconRetries<String>()
    retries.failed("a", 10)
    retries.failed("b", 20)
    retries.remove("a")
    assertEquals(5_020L, retries.nextDeadline)
    retries.clear()
    assertTrue(retries.takeDue(6_000).isEmpty())
    assertNull(retries.nextDeadline)
  }

  @Test fun minuteSubscriptionFollowsFirstAndLastCachedDynamicIcon() {
    val changes = mutableListOf<Boolean>()
    lateinit var minutes: DynamicIconMinutes<String>
    minutes = DynamicIconMinutes { changes += minutes.hasIcons }
    minutes.update("static", null)
    minutes.update("clock", 1)
    minutes.update("clock", 2)
    minutes.update("second", 2)
    minutes.update("clock", null)
    assertEquals(2L, minutes["second"])
    minutes.update("second", null)
    minutes.update("second", null)
    assertEquals(listOf(true, false), changes)
  }
}
