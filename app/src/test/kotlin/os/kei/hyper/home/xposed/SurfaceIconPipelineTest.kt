package os.kei.hyper.home.xposed

import org.junit.Assert.*
import org.junit.Test

class SurfaceIconPipelineTest {
  @Test
  fun `observer registry skips registration when inactive and releases only acquired slots`() {
    val failures = mutableListOf<String>()
    val released = mutableListOf<String>()
    val registry = SurfaceObserverRegistry { stage, _ -> failures += stage }

    registry.register("slot-a", isActive = { true }) {
      { released += "slot-a" }
    }
    registry.register("slot-b", isActive = { true }) {
      throw IllegalStateException("register failed")
    }
    registry.register("slot-c", isActive = { false }) {
      { released += "slot-c" }
    }

    assertEquals(1, registry.activeCount)
    assertEquals(listOf("slot-b"), failures)

    val stages = mutableListOf<String>()
    assertTrue(registry.unregisterAll { stages += it })
    assertEquals(listOf("slot-a"), stages)
    assertEquals(listOf("slot-a"), released)
    assertEquals(0, registry.activeCount)
  }

  @Test
  fun `observer registry keeps failed unregister slot armed for retry without double-releasing others`() {
    val released = mutableListOf<String>()
    var failFirst = true
    val registry = SurfaceObserverRegistry { _, _ -> }

    registry.register("first", isActive = { true }) {
      {
        if (failFirst) throw IllegalStateException("transient binder failure")
        released += "first"
      }
    }
    registry.register("second", isActive = { true }) {
      { released += "second" }
    }

    assertFalse(registry.unregisterAll {})
    assertEquals(listOf("second"), released)
    assertEquals(1, registry.activeCount)

    // Retry while still failing leaves state intact.
    assertFalse(registry.unregisterAll {})
    assertEquals(1, registry.activeCount)

    // Retry after recovery succeeds and drains cleanly.
    failFirst = false
    assertTrue(registry.unregisterAll {})
    assertEquals(listOf("second", "first"), released)
    assertEquals(0, registry.activeCount)
  }

  @Test fun equalNamesReuseKeysWithoutMergingActivities() {
    val keys = SurfaceIconKeyIndex()
    val name = "org.telegram.messenger"
    val bare = keys.retain(name, null)
    val default = keys.retain(name, "$name.DefaultIcon")
    val alternate = keys.retain(name, "$name.AlternateIcon")
    repeat(10_000) {
      assertSame(bare, keys.retain(String(name.toCharArray()), null))
      assertSame(default, keys.find(name, "$name.DefaultIcon"))
      assertSame(alternate, keys.find(name, "$name.AlternateIcon"))
    }
    assertEquals(3, keys.size)
  }

  @Test fun lookupMissesDoNotAdmitUnknownTargets() {
    val keys = SurfaceIconKeyIndex()
    repeat(10_000) { assertNull(keys.find("com.example.app$it", null)) }
    assertEquals(0, keys.size)
  }

  @Test fun evictionDropsOnlyTheExactActivityAndCanReadmitIt() {
    val keys = SurfaceIconKeyIndex()
    val bare = keys.retain("com.example.app", null)
    val activity = keys.retain("com.example.app", "com.example.app.Icon")
    keys.remove(bare)
    keys.remove(bare)
    assertEquals(1, keys.size)
    assertNull(keys.find(bare.name, null))
    assertSame(activity, keys.find(activity.name, activity.activity))
    assertNotSame(bare, keys.retain(bare.name, null))
    keys.clear()
    assertEquals(0, keys.size)
    assertNull(keys.find(activity.name, activity.activity))
  }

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
