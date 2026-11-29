package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
}
