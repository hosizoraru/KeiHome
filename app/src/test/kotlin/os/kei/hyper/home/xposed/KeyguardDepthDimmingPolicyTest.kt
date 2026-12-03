package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyguardDepthDimmingPolicyTest {
  @Test
  fun `doze state detection handles HyperOS early primary doze without contaminating secondary displays`() {
    assertFalse(isDisplayDozingState(0)) // STATE_UNKNOWN
    assertFalse(isDisplayDozingState(1)) // STATE_OFF
    assertFalse(isDisplayDozingState(2)) // STATE_ON
    assertTrue(isDisplayDozingState(3)) // STATE_DOZE
    assertTrue(isDisplayDozingState(4)) // STATE_DOZE_SUSPEND

    // Primary display entering Fullscreen AOD stays STATE_ON briefly while non-interactive.
    assertFalse(isDisplayDozing(displayId = 0, displayState = 2, primaryInteractive = true))
    assertTrue(isDisplayDozing(displayId = 0, displayState = 2, primaryInteractive = false))
    assertFalse(isDisplayDozing(displayId = 0, displayState = 1, primaryInteractive = false))
    assertTrue(isDisplayDozing(displayId = 0, displayState = 4, primaryInteractive = false))

    // Secondary display (e.g. rear subscreen) ignores primary interactive state.
    assertFalse(isDisplayDozing(displayId = 1, displayState = 2, primaryInteractive = false))
    assertTrue(isDisplayDozing(displayId = 1, displayState = 3, primaryInteractive = true))
  }

  @Test
  fun `resolveTargetDimAmount picks lock or aod and zeros when disabled`() {
    val active = SystemUiWallpaperDimState(enabled = true, lockAmount = 0.25f, aodAmount = 0.60f, seq = 1L)
    assertEquals(0.25f, resolveTargetDimAmount(active, displayDozing = false), 0f)
    assertEquals(0.60f, resolveTargetDimAmount(active, displayDozing = true), 0f)

    val disabled = active.copy(enabled = false)
    assertEquals(0f, resolveTargetDimAmount(disabled, displayDozing = false), 0f)
    assertEquals(0f, resolveTargetDimAmount(disabled, displayDozing = true), 0f)
  }

  @Test
  fun `dim color matrix scales RGB uniformly with alpha 1 and zero offsets`() {
    val matrix = buildDimColorMatrix(0.35f)
    assertEquals(20, matrix.size)
    assertEquals(0.65f, matrix[0], 1e-6f)
    assertEquals(0.65f, matrix[6], 1e-6f)
    assertEquals(0.65f, matrix[12], 1e-6f)
    assertEquals(1f, matrix[18], 1e-6f)
    // All translation offsets and off-diagonal terms stay 0 so premultiplied alpha stays halo-free.
    for (index in listOf(4, 9, 14, 19, 1, 2, 3, 5, 7, 8, 10, 11, 13, 15, 16, 17)) {
      assertEquals(0f, matrix[index], 0f)
    }
  }

  @Test
  fun `legacy lighting filter detection matches only monochrome dim filters`() {
    assertTrue(isLegacyKeiHomeLightingColor(0xFFBFBFBF.toInt(), 0))
    assertTrue(isLegacyKeiHomeLightingColor(0xFF000000.toInt(), 0))
    assertFalse(isLegacyKeiHomeLightingColor(0xFFFFFFFF.toInt(), 0))
    assertFalse(isLegacyKeiHomeLightingColor(0xFFBFBFBF.toInt(), 1))
    assertFalse(isLegacyKeiHomeLightingColor(0xFFBF80BF.toInt(), 0))
  }

  @Test
  fun `depth effect state chains post-dimming after OEM effects and restores cleanly on recycle or close`() {
    val state = DepthEffectState<Any, String>()
    val view = Any()
    val compose: (String?, Float) -> String = { oem, dim -> "dim($dim)->${oem ?: "none"}" }

    assertTrue(state.register(view, currentOemEffect = "yahei-0"))
    assertFalse(state.register(view, currentOemEffect = "should-not-overwrite"))

    // Syncing dims after existing OEM effect.
    val applied = mutableListOf<String?>()
    state.syncView(view, dimAmount = 0.25f, compose = compose, apply = { applied += it })
    assertEquals(listOf("dim(0.25)->yahei-0"), applied)

    // Re-syncing at the same dim level is a no-op.
    state.syncView(view, dimAmount = 0.25f, compose = compose, apply = { applied += it })
    assertEquals(1, applied.size)

    // OEM updates RenderEffect each AOD animation frame -> re-chains synchronously without nesting.
    val frame1 = state.onOemEffectSet(view, oemEffect = "yahei-1", dimAmount = 0.60f, compose = compose)
    assertEquals("dim(0.6)->yahei-1", frame1)
    val frame2 = state.onOemEffectSet(view, oemEffect = null, dimAmount = 0.60f, compose = compose)
    assertEquals("dim(0.6)->none", frame2)

    // Disabling dimming restores the latest OEM effect directly.
    val restoredAtZero = mutableListOf<String?>()
    state.syncView(view, dimAmount = 0f, compose = compose, apply = { restoredAtZero += it })
    assertEquals(listOf<String?>(null), restoredAtZero)

    // Re-applying dimming then unregistering (e.g. BaseTinyTemplateView.onRecycled) restores OEM effect.
    state.onOemEffectSet(view, oemEffect = "yahei-2", dimAmount = 0.40f, compose = compose)
    var recycledOem: String? = "unset"
    assertTrue(state.unregister(view) { recycledOem = it })
    assertEquals("yahei-2", recycledOem)
    assertFalse(state.contains(view))

    // Untracked view passes through untouched.
    val untracked = Any()
    val pass = "other-blur"
    assertSame(pass, state.onOemEffectSet(untracked, oemEffect = pass, dimAmount = 0.50f, compose = compose))

    // Hot-reload close restores OEM effect and keeps failed entries for retry.
    val viewB = Any()
    val viewC = Any()
    state.register(viewB, currentOemEffect = "yahei-b")
    state.register(viewC, currentOemEffect = "yahei-c")
    state.syncView(viewB, dimAmount = 0.30f, compose = compose, apply = {})
    state.syncView(viewC, dimAmount = 0.30f, compose = compose, apply = {})
    val closed = mutableListOf<Pair<Any, String?>>()
    var failedOnce = false
    try {
      state.clearAll { v, oem ->
        if (v === viewB && !failedOnce) {
          failedOnce = true
          throw IllegalStateException("transient restore failure")
        }
        closed += v to oem
      }
    } catch (_: IllegalStateException) {
    }
    assertEquals(listOf(viewC to "yahei-c"), closed)
    assertEquals(1, state.size)
    state.clearAll { v, oem -> closed += v to oem }
    assertEquals(2, closed.size)
    assertEquals(0, state.size)
  }

  @Test
  fun `system ui dim state tracker enforces monotonic sequence and supports local invalidation`() {
    val tracker = SystemUiDimStateTracker()
    val fallback = SystemUiWallpaperDimState(enabled = true, lockAmount = 0.25f, aodAmount = 0.25f, seq = 0L)
    assertEquals(fallback, tracker.current { fallback })

    val seq10 = SystemUiWallpaperDimState(enabled = true, lockAmount = 0.30f, aodAmount = 0.55f, seq = 10L)
    assertTrue(tracker.onBroadcast(seq10))
    assertEquals(seq10, tracker.current { fallback })

    // Duplicate or out-of-order broadcast is ignored.
    assertFalse(tracker.onBroadcast(seq10.copy(lockAmount = 0.90f, seq = 10L)))
    assertFalse(tracker.onBroadcast(seq10.copy(lockAmount = 0.90f, seq = 9L)))
    assertEquals(seq10, tracker.current { fallback })

    // Local preference change falls back immediately without resetting monotonic seq watermark.
    tracker.invalidateForLocalChange()
    assertEquals(fallback, tracker.current { fallback })
    assertFalse(tracker.onBroadcast(seq10.copy(seq = 10L)))
    assertTrue(tracker.onBroadcast(seq10.copy(seq = 11L)))
    assertEquals(11L, tracker.lastBroadcastSeq)
  }
}
