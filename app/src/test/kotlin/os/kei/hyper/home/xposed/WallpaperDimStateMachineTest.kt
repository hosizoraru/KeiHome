package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.WallpaperDimStrengths

class WallpaperDimStateMachineTest {
  @Test
  fun `runUpdate rolls back strengths and applied flag when connector dispatch throws`() {
    val machine = WallpaperDimStateMachine<String>(overlayMode = true)
    val next = WallpaperDimStrengths(home = 25, lock = 45)

    var threw = false
    try {
      machine.runUpdate(
        currentUserId = 0,
        nextStrengths = next,
        force = false,
        initialKeyguard = false,
      ) { _, _, _, _ ->
        throw IllegalStateException("binder failure")
      }
    } catch (_: IllegalStateException) {
      threw = true
    }

    assertTrue(threw)
    assertEquals(WallpaperDimStrengths.Off, machine.strengths)
    assertFalse(machine.applied)
  }

  @Test
  fun `runUpdate skips non-primary user and idempotent unchanged updates`() {
    val machine = WallpaperDimStateMachine<String>(overlayMode = true)
    val dim = WallpaperDimStrengths(home = 30, lock = 30)

    assertNull(machine.runUpdate(10, dim, force = true, initialKeyguard = false) { _, _, _, _ -> })
    assertFalse(machine.applied)

    var firstSeen = false
    val first = machine.runUpdate(0, dim, force = false, initialKeyguard = false) { _, firstApply, _, record ->
      firstSeen = firstApply
      record("token-a", 0.30f)
    }
    assertNotNull(first)
    assertTrue(firstSeen)
    assertEquals(0.30f, first?.get("token-a"))

    assertNull(machine.runUpdate(0, dim, force = false, initialKeyguard = false) { _, _, _, _ -> })
    assertNotNull(machine.runUpdate(0, dim, force = true, initialKeyguard = false) { _, firstApply, _, _ ->
      assertFalse(firstApply)
    })
  }

  @Test
  fun `keyguard transition emits overlay or legacy updates only for shared connectors`() {
    val tokenShared = Any()
    val tokenHome = Any()
    val dim = WallpaperDimStrengths(home = 10, lock = 50)

    val overlayMachine = WallpaperDimStateMachine<Any>(overlayMode = true)
    overlayMachine.runUpdate(0, dim, force = false, initialKeyguard = false) { _, _, _, _ -> }

    val connectors = listOf(
      WallpaperConnectorDescriptor(tokenHome, WallpaperDimStateMachine.FLAG_SYSTEM, 0f, 0f),
      WallpaperConnectorDescriptor(tokenShared, WallpaperDimStateMachine.FLAG_SHARED, 0f, 0f),
    )
    val action = overlayMachine.onKeyguardTransition(0, locked = true, connectors = connectors)
    assertTrue(action is WallpaperKeyguardAction.OverlayUpdates)
    val updates = (action as WallpaperKeyguardAction.OverlayUpdates).updates
    assertEquals(1, updates.size)
    assertTrue(updates.containsKey(tokenShared))
    assertEquals(WallpaperKeyguardAction.None, overlayMachine.onKeyguardTransition(0, locked = true, connectors = connectors))

    val legacyMachine = WallpaperDimStateMachine<Any>(overlayMode = false)
    legacyMachine.runUpdate(0, dim, force = false, initialKeyguard = false) { _, _, _, _ -> }
    val legacyAction = legacyMachine.onKeyguardTransition(0, locked = true, connectors = connectors)
    assertTrue(legacyAction is WallpaperKeyguardAction.LegacyDimApplies)
    val legacyTargets = (legacyAction as WallpaperKeyguardAction.LegacyDimApplies).targets
    assertEquals(listOf(1 to dim.effectiveAmount(true, 0f)), legacyTargets)
  }

  @Test
  fun `overlay tracker reconciles syncAll pruning and partial updateTokens parent preservation`() {
    class FakeLayer(var valid: Boolean = true)
    val parent1 = Any()
    val parent2 = Any()
    val tokenA = Any()
    val tokenB = Any()
    val tracker = WallpaperOverlayTracker<Any, Any, FakeLayer>(
      parentIdentity = { it },
      isLayerValid = { it.valid },
    )

    val applied = mutableListOf<Pair<FakeLayer, Float>>()
    val released = mutableListOf<FakeLayer>()
    val commit: (List<Pair<FakeLayer, Float>>, List<FakeLayer>) -> Unit = { a, r ->
      applied += a
      released += r
    }

    tracker.reconcile(
      targets = mapOf(tokenA to 0.25f, tokenB to 0.50f),
      pruneMissing = true,
      resolveParents = { mapOf(tokenA to parent1, tokenB to parent1) },
      createLayer = { FakeLayer() },
      commit = commit,
    )
    assertEquals(2, tracker.size)
    assertEquals(2, applied.size)
    val layerA = applied.single { it.second == 0.25f }.first
    val layerB = applied.single { it.second == 0.50f }.first

    // Partial update with missing parent preserves valid existing layer.
    applied.clear()
    released.clear()
    tracker.reconcile(
      targets = mapOf(tokenA to 0.40f),
      pruneMissing = false,
      resolveParents = { emptyMap() },
      createLayer = { FakeLayer() },
      commit = commit,
    )
    assertEquals(2, tracker.size)
    assertTrue(released.isEmpty())

    // Parent swap releases old layer and creates a fresh one.
    tracker.reconcile(
      targets = mapOf(tokenA to 0.40f),
      pruneMissing = false,
      resolveParents = { mapOf(tokenA to parent2) },
      createLayer = { FakeLayer() },
      commit = commit,
    )
    assertEquals(listOf(layerA), released)
    assertEquals(1, applied.size)

    // Full sync with empty active tokens clears all layers.
    applied.clear()
    released.clear()
    tracker.reconcile(
      targets = mapOf(tokenA to 0f),
      pruneMissing = true,
      resolveParents = { error("should not resolve parents when clearing") },
      createLayer = { FakeLayer() },
      commit = commit,
    )
    assertEquals(0, tracker.size)
    assertEquals(2, released.size)
    assertTrue(layerB in released)
  }

  @Test fun passthroughAtNormalBrightnessAndForUnavailableMeasurements() {
    for (nits in listOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, 0f, 20f, 100f)) {
      assertEquals(0f, lowBrightnessMaskAlpha(nits), 0f)
    }
  }

  @Test fun attenuationTapersAsThePanelApproachesTheCutoff() {
    assertEquals(0.225f, lowBrightnessMaskAlpha(5f), 0.00001f)
    assertEquals(0.15f, lowBrightnessMaskAlpha(10f), 0.00001f)
    assertEquals(0.015f, lowBrightnessMaskAlpha(19f), 0.00001f)
  }
}
