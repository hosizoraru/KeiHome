package os.kei.hyper.home.status

import io.github.libxposed.service.HookedTarget.State
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameworkBinderRefreshTest {
  private val currentVersion = 123001404L

  private fun snapshot(
    apiVersion: Int = 102,
    systemInScope: Boolean = true,
    state: State? = State.UP_TO_DATE,
    loadedVersionCode: Long = currentVersion,
  ) = FrameworkSnapshot(
    name = "LSPosed",
    apiVersion = apiVersion,
    systemInScope = systemInScope,
    target = state?.let { FrameworkTarget(it, loadedVersionCode) },
    launcherTarget = null,
  )

  @Test fun normalColdStartOutsideUpdateWindowDoesNotRefreshProactively() {
    val policy = StaleServiceBinderPolicy(
      firstInstallTimeMs = 1_000_000L,
      lastUpdateTimeMs = 2_000_000L,
      installedVersionCode = currentVersion,
    )
    assertNull(
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 2_000_000L + 60_000L,
        snapshot = snapshot(),
        nowElapsedMs = 10_000L,
      ),
    )
  }

  @Test fun freshInstallDoesNotRefreshProactively() {
    val policy = StaleServiceBinderPolicy(
      firstInstallTimeMs = 2_000_000L,
      lastUpdateTimeMs = 2_000_000L,
      installedVersionCode = currentVersion,
    )
    assertNull(
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 2_000_450L,
        snapshot = snapshot(),
        nowElapsedMs = 10_000L,
      ),
    )
  }

  @Test fun bindingInPostUpdateWindowRefreshesOnceSystemIsUpToDate() {
    val policy = StaleServiceBinderPolicy(
      firstInstallTimeMs = 1_000_000L,
      lastUpdateTimeMs = 2_000_000L,
      installedVersionCode = currentVersion,
    )
    // While system_server still runs the old generation, do not waste the refresh early.
    assertNull(
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 2_000_450L,
        snapshot = snapshot(state = State.UP_TO_DATE, loadedVersionCode = currentVersion - 1),
        nowElapsedMs = 10_000L,
      ),
    )
    // Once system_server settles on the installed version, refresh immediately.
    assertEquals(
      BinderRefreshReason.POST_UPDATE_SETTLED,
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 2_000_450L,
        snapshot = snapshot(state = State.UP_TO_DATE, loadedVersionCode = currentVersion),
        nowElapsedMs = 12_000L,
      ),
    )
    // Concurrent snapshots while refresh is in flight do not re-trigger.
    assertNull(
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 2_000_450L,
        snapshot = snapshot(),
        nowElapsedMs = 12_100L,
      ),
    )
    policy.onRefreshFinished(newBindingArrived = true, reason = BinderRefreshReason.POST_UPDATE_SETTLED)
    // New binding generation stays quiet even if still within the 25s wall-clock window.
    assertNull(
      policy.onFrameworkSnapshot(
        generation = 2L,
        boundAtWallMs = 2_002_500L,
        snapshot = snapshot(),
        nowElapsedMs = 13_000L,
      ),
    )
  }

  @Test fun clockIndependentPreUpdateObservationTriggersWhenSystemSettles() {
    val policy = StaleServiceBinderPolicy(
      firstInstallTimeMs = 1_000_000L,
      lastUpdateTimeMs = 2_000_000L,
      installedVersionCode = currentVersion,
    )
    // Even if boundAtWallMs is far outside the wall-clock window (e.g. NTP jump),
    // observing system_server in RELOADING/STALE on this binding proves it predates settlement.
    assertNull(
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 9_999_999L,
        snapshot = snapshot(state = State.RELOADING, loadedVersionCode = currentVersion - 1),
        nowElapsedMs = 10_000L,
      ),
    )
    assertEquals(
      BinderRefreshReason.POST_UPDATE_SETTLED,
      policy.onFrameworkSnapshot(
        generation = 1L,
        boundAtWallMs = 9_999_999L,
        snapshot = snapshot(state = State.UP_TO_DATE, loadedVersionCode = currentVersion),
        nowElapsedMs = 12_000L,
      ),
    )
  }

  @Test fun reactiveTimeoutRecoveryIsBoundedPerGenerationCooldownAndResetsOnSuccess() {
    val policy = StaleServiceBinderPolicy(
      firstInstallTimeMs = 1_000_000L,
      lastUpdateTimeMs = 2_000_000L,
      installedVersionCode = currentVersion,
    )
    val normalWallMs = 3_000_000L
    // Timeout when system is not UP_TO_DATE or API < 102 does not trigger.
    assertNull(
      policy.onRuntimeStatusTimeout(
        generation = 1L,
        boundAtWallMs = normalWallMs,
        snapshot = snapshot(apiVersion = 101),
        nowElapsedMs = 10_000L,
      ),
    )
    assertNull(
      policy.onRuntimeStatusTimeout(
        generation = 1L,
        boundAtWallMs = normalWallMs,
        snapshot = snapshot(state = State.STALE, loadedVersionCode = currentVersion - 1),
        nowElapsedMs = 10_000L,
      ),
    )
    // First timeout while system is UP_TO_DATE triggers reactive refresh.
    assertEquals(
      BinderRefreshReason.RUNTIME_STATUS_TIMEOUT,
      policy.onRuntimeStatusTimeout(
        generation = 1L,
        boundAtWallMs = normalWallMs,
        snapshot = snapshot(),
        nowElapsedMs = 10_000L,
      ),
    )
    policy.onRefreshFinished(newBindingArrived = false, reason = BinderRefreshReason.RUNTIME_STATUS_TIMEOUT)
    // Same generation does not spin even after cooldown if framework ignored new PID.
    assertNull(
      policy.onRuntimeStatusTimeout(
        generation = 1L,
        boundAtWallMs = normalWallMs,
        snapshot = snapshot(),
        nowElapsedMs = 50_000L,
      ),
    )
    // If a new binding generation arrives later, cooldown still guards immediate retry.
    assertNull(
      policy.onRuntimeStatusTimeout(
        generation = 2L,
        boundAtWallMs = normalWallMs + 5_000L,
        snapshot = snapshot(),
        nowElapsedMs = 15_000L,
      ),
    )
    // Second reactive attempt allowed after cooldown on new generation.
    assertEquals(
      BinderRefreshReason.RUNTIME_STATUS_TIMEOUT,
      policy.onRuntimeStatusTimeout(
        generation = 2L,
        boundAtWallMs = normalWallMs + 5_000L,
        snapshot = snapshot(),
        nowElapsedMs = 30_000L,
      ),
    )
    policy.onRefreshFinished(newBindingArrived = true, reason = BinderRefreshReason.RUNTIME_STATUS_TIMEOUT)
    // Max attempts (2) reached: third attempt blocked even on generation 3 after cooldown.
    assertNull(
      policy.onRuntimeStatusTimeout(
        generation = 3L,
        boundAtWallMs = normalWallMs + 40_000L,
        snapshot = snapshot(),
        nowElapsedMs = 60_000L,
      ),
    )
    // A successful runtime status query resets the reactive budget.
    policy.onRuntimeStatusSuccess()
    assertEquals(
      BinderRefreshReason.RUNTIME_STATUS_TIMEOUT,
      policy.onRuntimeStatusTimeout(
        generation = 3L,
        boundAtWallMs = normalWallMs + 40_000L,
        snapshot = snapshot(),
        nowElapsedMs = 60_000L,
      ),
    )
  }

  @Test fun frameworkConnectionAssignsMonotonicGenerationsAndRestoresPreviousOnDeath() {
    val ctor = io.github.libxposed.service.XposedService::class.java
      .declaredConstructors.single { it.parameterCount == 1 }
      .apply { isAccessible = true }
    val iface = ctor.parameterTypes[0]
    val proxy = java.lang.reflect.Proxy.newProxyInstance(
      iface.classLoader,
      arrayOf(iface),
    ) { _, _, _ -> null }
    val first = ctor.newInstance(proxy) as io.github.libxposed.service.XposedService
    val second = ctor.newInstance(proxy) as io.github.libxposed.service.XposedService
    FrameworkConnection.onServiceBind(first)
    try {
      val firstRecord = FrameworkConnection.bindingOf(first)
      org.junit.Assert.assertNotNull(firstRecord)
      org.junit.Assert.assertSame(first, FrameworkConnection.binding.value?.service)
      FrameworkConnection.onServiceBind(second)
      try {
        val secondRecord = FrameworkConnection.bindingOf(second)
        org.junit.Assert.assertNotNull(secondRecord)
        org.junit.Assert.assertTrue(secondRecord!!.generation > firstRecord!!.generation)
        org.junit.Assert.assertSame(second, FrameworkConnection.binding.value?.service)
      } finally {
        FrameworkConnection.onServiceDied(second)
      }
      org.junit.Assert.assertSame(first, FrameworkConnection.binding.value?.service)
      assertNull(FrameworkConnection.bindingOf(second))
    } finally {
      FrameworkConnection.onServiceDied(first)
    }
  }

  @OptIn(ExperimentalCoroutinesApi::class)
  @Test fun frameworkBindingPendingGraceTimeoutCancellationAndRecovery() = runTest {
    val services = MutableStateFlow<Any?>(null)
    val seen = mutableListOf<FrameworkBinding<Any>>()
    backgroundScope.launch { frameworkBindings(services).collect { seen += it } }
    runCurrent()
    assertEquals(listOf(FrameworkBinding<Any>(null, true)), seen)
    advanceTimeBy(3_999)
    runCurrent()
    assertTrue(seen.last().waiting)
    advanceTimeBy(1)
    runCurrent()
    assertEquals(FrameworkBinding<Any>(null, false), seen.last())

    val lateService = Any()
    services.value = lateService
    runCurrent()
    assertSame(lateService, seen.last().service)
    assertFalse(seen.last().waiting)

    val quickServices = MutableStateFlow<Any?>(null)
    val quickSeen = mutableListOf<FrameworkBinding<Any>>()
    backgroundScope.launch { frameworkBindings(quickServices).collect { quickSeen += it } }
    runCurrent()
    advanceTimeBy(250)
    val bound = Any()
    quickServices.value = bound
    runCurrent()
    advanceTimeBy(5_000)
    runCurrent()
    assertEquals(listOf(FrameworkBinding(null, true), FrameworkBinding(bound, false)), quickSeen)

    val droppedServices = MutableStateFlow<Any?>(bound)
    val droppedSeen = mutableListOf<FrameworkBinding<Any>>()
    backgroundScope.launch { frameworkBindings(droppedServices).collect { droppedSeen += it } }
    runCurrent()
    droppedServices.value = null
    runCurrent()
    assertEquals(FrameworkBinding<Any>(null, false), droppedSeen.last())
    assertFalse(droppedSeen.any { it.waiting })
  }

  @Test fun frameworkManagerProtocolRecognizesFlavorsDeadlinesAndSecretCodes() {
    assertEquals(FrameworkManagerProtocol.LSPOSED, FrameworkManagerProtocol.flavor("LSPosed"))
    assertEquals(FrameworkManagerProtocol.LSPOSED, FrameworkManagerProtocol.flavor("ReLSPosed"))
    assertEquals(FrameworkManagerProtocol.LSPOSED, FrameworkManagerProtocol.flavor("LSPosed_mod"))
    assertEquals(FrameworkManagerProtocol.VECTOR, FrameworkManagerProtocol.flavor("vector"))
    assertEquals(FrameworkManagerProtocol.VECTOR, FrameworkManagerProtocol.flavor("Vector (JingMatrix)"))
    assertNull(FrameworkManagerProtocol.flavor(null))
    assertNull(FrameworkManagerProtocol.flavor("   "))
    assertNull(FrameworkManagerProtocol.flavor("unknown"))
    assertNull(FrameworkManagerProtocol.flavor("EdXposed"))

    for (target in FrameworkManagerProtocol.MAIN..FrameworkManagerProtocol.LOGS) {
      for (flavor in FrameworkManagerProtocol.LSPOSED..FrameworkManagerProtocol.AUTO) {
        assertTrue(FrameworkManagerProtocol.valid(target, flavor, 2_500, 1_000))
      }
    }
    for (bad in listOf(-1, 2, Int.MIN_VALUE, Int.MAX_VALUE)) {
      assertFalse(FrameworkManagerProtocol.valid(bad, FrameworkManagerProtocol.LSPOSED, 2_500, 1_000))
    }
    for (bad in listOf(-1, 3, Int.MIN_VALUE, Int.MAX_VALUE)) {
      assertFalse(FrameworkManagerProtocol.valid(FrameworkManagerProtocol.MAIN, bad, 2_500, 1_000))
    }
    for (deadline in listOf(0L, 999L, 1_000L, 2_501L, Long.MAX_VALUE)) {
      assertFalse(FrameworkManagerProtocol.valid(0, 0, deadline, 1_000))
    }
    assertTrue(FrameworkManagerProtocol.valid(0, 0, 1_001, 1_000))

    assertEquals("org.lsposed.manager", FrameworkManagerProtocol.managerPackage(FrameworkManagerProtocol.LSPOSED))
    assertEquals("org.matrix.vector.manager", FrameworkManagerProtocol.managerPackage(FrameworkManagerProtocol.VECTOR))
    assertThrows(IllegalStateException::class.java) { FrameworkManagerProtocol.managerPackage(FrameworkManagerProtocol.AUTO) }

    assertEquals("android.telephony.action.SECRET_CODE", FrameworkManagerProtocol.secretCodeAction(29))
    assertEquals("android.telephony.action.SECRET_CODE", FrameworkManagerProtocol.secretCodeAction(37))
    assertEquals("android.provider.Telephony.SECRET_CODE", FrameworkManagerProtocol.secretCodeAction(28))
    assertEquals("android_secret_code://5776733", FrameworkManagerProtocol.secretCodeUri(FrameworkManagerProtocol.LSPOSED))
    assertEquals("android_secret_code://832867", FrameworkManagerProtocol.secretCodeUri(FrameworkManagerProtocol.VECTOR))
    assertEquals("*#*#5776733#*#*", FrameworkManagerProtocol.dialCode(FrameworkManagerProtocol.LSPOSED))
    assertEquals("*#*#832867#*#*", FrameworkManagerProtocol.dialCode(FrameworkManagerProtocol.VECTOR))
    assertEquals("org.lsposed.manager.LAUNCH_MANAGER",
      FrameworkManagerProtocol.launchManagerCategory(FrameworkManagerProtocol.LSPOSED))
    assertEquals("org.matrix.vector.manager.LAUNCH_MANAGER",
      FrameworkManagerProtocol.launchManagerCategory(FrameworkManagerProtocol.VECTOR))
    assertThrows(IllegalStateException::class.java) { FrameworkManagerProtocol.secretCode(FrameworkManagerProtocol.AUTO) }
  }
}
