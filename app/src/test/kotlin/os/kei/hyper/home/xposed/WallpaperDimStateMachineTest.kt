package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.WallpaperDimScene
import os.kei.hyper.home.data.WallpaperDimStrengths

class WallpaperDimStateMachineTest {
  @Test
  fun `runUpdate rolls back strengths and applied flag when connector dispatch throws`() {
    val machine = WallpaperDimStateMachine<String>(overlayMode = true)
    val next = WallpaperDimStrengths(home = 25, lock = 45, aod = 60)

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
  fun `keyguard and per-display doze transitions stay orthogonal across scenes and displays`() {
    val dim = WallpaperDimStrengths(home = 10, lock = 40, aod = 75)
    val machine = WallpaperDimStateMachine<Any>(overlayMode = true)
    machine.runUpdate(0, dim, force = false, initialKeyguard = false) { _, _, _, _ -> }

    val connectors = listOf(
      WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_SYSTEM, 0f, 0f, displayId = 0),
      WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_LOCK, 0f, 0f, displayId = 0),
      WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_SHARED, 0f, 0f, displayId = 0),
      WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_LOCK, 0f, 0f, displayId = 1),
    )

    // Keyguard lock affects only FLAG_SHARED connectors.
    val lockChanges = machine.onKeyguardTransition(0, locked = true, connectors = connectors)
    assertEquals(listOf(2 to 0.40f), lockChanges)
    assertTrue(machine.onKeyguardTransition(0, locked = true, connectors = connectors).isEmpty())

    // Display 0 entering AOD transitions display 0's LOCK and SHARED connectors without affecting display 1.
    val dozeDisplay0 = machine.onDisplayDozeChanged(0, displayId = 0, dozing = true, connectors = connectors)
    assertEquals(listOf(1 to 0.75f, 2 to 0.75f), dozeDisplay0)
    assertEquals(WallpaperDimScene.AOD, machine.sceneFor(displayId = 0, destination = WallpaperDimStateMachine.FLAG_LOCK))
    assertEquals(WallpaperDimScene.LOCK, machine.sceneFor(displayId = 1, destination = WallpaperDimStateMachine.FLAG_LOCK))

    // Display 1 entering AOD only changes display 1's lock connector.
    val dozeDisplay1 = machine.onDisplayDozeChanged(0, displayId = 1, dozing = true, connectors = connectors)
    assertEquals(listOf(3 to 0.75f), dozeDisplay1)

    // Display 0 waking back to lockscreen keeps keyguardLocked = true (returns to LOCK, not HOME).
    val wakeDisplay0 = machine.onDisplayDozeChanged(0, displayId = 0, dozing = false, connectors = connectors)
    assertEquals(listOf(1 to 0.40f, 2 to 0.40f), wakeDisplay0)
    assertEquals(WallpaperDimScene.LOCK, machine.sceneFor(displayId = 0, destination = WallpaperDimStateMachine.FLAG_SHARED))
    assertEquals(WallpaperDimScene.AOD, machine.sceneFor(displayId = 1, destination = WallpaperDimStateMachine.FLAG_LOCK))

    // Unlocking keyguard transitions SHARED back to HOME while leaving LOCK unchanged.
    val unlockChanges = machine.onKeyguardTransition(0, locked = false, connectors = connectors)
    assertEquals(listOf(2 to 0.10f), unlockChanges)

    // Unknown/detached destination == 0 passes baseline through untouched.
    assertNull(machine.sceneFor(displayId = 0, destination = 0))
    assertEquals(0.22f, machine.adjustedAmount(destination = 0, baseline = 0.22f, ownerUserId = 0), 0f)

    // Default follow-Lock AOD (aod == null) emits no LOCK change when already locked, but updates SHARED when unlocked.
    val followLock = WallpaperDimStateMachine<Any>(overlayMode = true)
    followLock.runUpdate(0, WallpaperDimStrengths(home = 15, lock = 45, aod = null), force = false, initialKeyguard = false) { _, _, _, _ -> }
    assertEquals(listOf(2 to 0.45f), followLock.onDisplayDozeChanged(0, displayId = 0, dozing = true, connectors = connectors))
  }

  @Test
  fun `systemUiState resolves primary lock baseline and disables on non-primary user`() {
    val dim = WallpaperDimStrengths(home = 15, lock = 35, aod = 60)
    val machine = WallpaperDimStateMachine<Any>(overlayMode = true)
    machine.runUpdate(0, dim, force = false, initialKeyguard = true) { _, _, _, _ -> }

    val connectors = listOf(
      WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_LOCK, 0.45f, 0f, displayId = 0),
      WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_LOCK, 0.90f, 0f, displayId = 1),
    )
    val primary = machine.systemUiState(0, enabled = true, connectors = connectors, fallbackBaseline = 0f, seq = 42L)
    assertEquals(SystemUiWallpaperDimState(true, 0.45f, 0.60f, 42L), primary)

    // Fallback chain: FLAG_LOCK absent -> FLAG_SHARED -> fallbackBaseline.
    val sharedOnly = listOf(WallpaperConnectorDescriptor(Any(), WallpaperDimStateMachine.FLAG_SHARED, 0.50f, 0f, displayId = 0))
    assertEquals(0.50f, machine.systemUiState(0, true, sharedOnly, 0.10f, 44L).lockAmount, 0f)
    assertEquals(0.40f, machine.systemUiState(0, true, emptyList(), 0.40f, 45L).lockAmount, 0f)

    val secondary = machine.systemUiState(10, enabled = true, connectors = connectors, fallbackBaseline = 0f, seq = 43L)
    assertEquals(SystemUiWallpaperDimState(false, 0f, 0f, 43L), secondary)
  }

  @Test
  fun `overlay tracker fuses parent lock, swaps parents cleanly and skips lock on clear`() {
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
    var lockAcquisitions = 0
    var commitInsideLock = false
    var inLock = false
    val underLock: (() -> Unit) -> Unit = { block ->
      lockAcquisitions++
      inLock = true
      try { block() } finally { inLock = false }
    }
    val commit: (List<Pair<FakeLayer, Float>>, List<FakeLayer>) -> Unit = { a, r ->
      if (inLock) commitInsideLock = true
      applied += a
      released += r
    }

    tracker.reconcile(
      targets = mapOf(tokenA to 0.25f, tokenB to 0.50f),
      resolveParents = { mapOf(tokenA to parent1, tokenB to parent1) },
      createLayer = { FakeLayer() },
      commit = commit,
      underParentLock = underLock,
    )
    assertEquals(1, lockAcquisitions)
    assertFalse(commitInsideLock)
    assertEquals(2, tracker.size)
    val layerA = applied.single { it.second == 0.25f }.first
    val layerB = applied.single { it.second == 0.50f }.first

    // Parent swap releases old layer and creates a fresh one while keeping untouched tokenB.
    applied.clear()
    released.clear()
    tracker.reconcile(
      targets = mapOf(tokenA to 0.40f, tokenB to 0.50f),
      resolveParents = { mapOf(tokenA to parent2, tokenB to parent1) },
      createLayer = { FakeLayer() },
      commit = commit,
      underParentLock = underLock,
    )
    assertEquals(2, lockAcquisitions)
    assertEquals(listOf(layerA), released)
    assertEquals(1, applied.size)

    // Full sync with zero targets clears all layers without acquiring parent lock.
    applied.clear()
    released.clear()
    tracker.reconcile(
      targets = mapOf(tokenA to 0f),
      resolveParents = { error("should not resolve parents when clearing") },
      createLayer = { FakeLayer() },
      commit = commit,
      underParentLock = underLock,
    )
    assertEquals(2, lockAcquisitions)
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
