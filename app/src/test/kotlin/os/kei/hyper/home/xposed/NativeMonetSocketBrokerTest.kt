package os.kei.hyper.home.xposed

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeMonetSocketBrokerTest {
  @Test fun channelProfilesAreDisjointFromBootstrapAndSearch() {
    for (profile in 0..9) {
      val words = intArrayOf(0x334d484b, 1, 10001, profile)
      val expected = profile.takeIf { it == 1 || it == 7 || it == 8 }
      assertEquals(expected, NativeMonetBrokerRequest.channelProfile(words, 10001, 42, 43))
      assertEquals(expected != null, NativeMonetBrokerRequest.matches(words, 10001, 42, 43))
      assertNull(NativeMonetBrokerRequest.channelProfile(words, 10001, 42, 43, true))
    }
  }

  @Test fun recentBrokerOutcomeExpiresAndPublicationClearsIt() {
    assertFalse(NativeMonetSocketBroker.isAccepting())
    assertEquals("broker inactive", NativeMonetSocketBroker.recentFailure(100L, 10L))
    val busy = NativeMonetSocketBroker.BrokerOutcome("broker busy", 100L)
    assertEquals("broker busy", busy.recentFailure(110L, 10L))
    assertNull(busy.recentFailure(111L, 10L))
    assertNull(busy.recentFailure(99L, 10L))
    val published = NativeMonetSocketBroker.BrokerOutcome(null, 105L)
    assertNull(published.recentFailure(110L, 10L))
  }

  @Test
  fun synchronousFdRequestsAllowBinderTransportFlagsButRejectOnewayOrMissingReply() {
    assertTrue(NativeMonetBrokerRequest.isSynchronous(true, 0))
    assertTrue(NativeMonetBrokerRequest.isSynchronous(true, 0x10)) // TF_ACCEPT_FDS
    assertFalse(NativeMonetBrokerRequest.isSynchronous(true, 1))
    assertFalse(NativeMonetBrokerRequest.isSynchronous(true, 0x11))
    assertFalse(NativeMonetBrokerRequest.isSynchronous(false, 0))
    assertFalse(NativeMonetBrokerRequest.isSynchronous(false, 0x10))
  }

  @Test
  fun requiresExactFourWordV1RequestAndKernelCallingIdentity() {
    val valid = intArrayOf(0x334d484b, 1, 10141, 1)
    fun accepted(frame: IntArray) = NativeMonetBrokerRequest.matches(frame, 10141, 17240, 8818)
    assertTrue(accepted(valid))
    for (size in 0 until valid.size) assertFalse(accepted(valid.copyOf(size)))
    assertFalse(accepted(valid + 0))
    for ((index, invalid) in listOf(0 to 0, 1 to 2, 2 to 110141, 3 to 0)) {
      assertFalse(accepted(valid.copyOf().apply { this[index] = invalid }))
    }
    assertFalse(NativeMonetBrokerRequest.matches(valid, 110141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matches(valid, 10141, 0, 8818))
    assertFalse(NativeMonetBrokerRequest.matches(valid, 10141, -1, 8818))
    assertFalse(NativeMonetBrokerRequest.matches(valid, 10141, 8818, 8818))
    assertFalse(NativeMonetBrokerRequest.matches(valid, 10141, 17240, 8818, hasFileDescriptors = true))
    assertFalse(NativeMonetBrokerRequest.matches(intArrayOf(0x334d484b, 1, -1, 1), -1, 17240, 8818))

    val validBootstrap = intArrayOf(0x334d484b, 1, 10141, 2)
    val validExtendedBootstrap = intArrayOf(0x334d484b, 1, 10141, 4)
    val custom = os.kei.hyper.home.data.PadDockChoice(enabled = true, floatingDock = true,
      floatingTriggerPortraitMask = 0x303, floatingTriggerLandscapeMask = 0x387)
    assertEquals(PadDockWireState(custom.options, custom.triggerZoneWire), PadDockWireState(custom, false))
    assertEquals(0, PadDockWireState(custom, true).triggerZone)
    assertEquals(0, PadDockWireState(custom.copy(floatingDock = false), false).triggerZone)
    val v4 = intArrayOf(0x334d484b, 1, 10141, 6)
    assertEquals(6, NativeMonetBrokerRequest.bootstrapKind(v4, 10141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(v4, 10141, 17240, 8818, hasFileDescriptors = true))
    val validV3Bootstrap = intArrayOf(0x334d484b, 1, 10141, 5)
    assertEquals(NativeMonetBrokerRequest.BOOTSTRAP_LEGACY_KIND,
      NativeMonetBrokerRequest.bootstrapKind(validBootstrap, 10141, 17240, 8818))
    assertEquals(NativeMonetBrokerRequest.BOOTSTRAP_EXTENDED_KIND,
      NativeMonetBrokerRequest.bootstrapKind(validExtendedBootstrap, 10141, 17240, 8818))
    assertEquals(NativeMonetBrokerRequest.BOOTSTRAP_V3_KIND,
      NativeMonetBrokerRequest.bootstrapKind(validV3Bootstrap, 10141, 17240, 8818))
    assertTrue(NativeMonetBrokerRequest.matchesBootstrap(validBootstrap, 10141, 17240, 8818))
    assertTrue(NativeMonetBrokerRequest.matchesBootstrap(validExtendedBootstrap, 10141, 17240, 8818))
    assertTrue(NativeMonetBrokerRequest.matchesBootstrap(validV3Bootstrap, 10141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(valid, 10141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(validBootstrap, 10141, 17240, 8818, hasFileDescriptors = true))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(validV3Bootstrap, 10141, 17240, 8818, hasFileDescriptors = true))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(validExtendedBootstrap, 10141, 8818, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(validV3Bootstrap, 10141, 8818, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesBootstrap(validBootstrap, 10141, 8818, 8818))

    val validSearch = intArrayOf(0x334d484b, 1, 10141, 3)
    assertTrue(NativeMonetBrokerRequest.matchesSearchCapsule(validSearch, 10141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesSearchCapsule(valid, 10141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesSearchCapsule(validBootstrap, 10141, 17240, 8818))
    assertFalse(NativeMonetBrokerRequest.matchesSearchCapsule(validSearch, 10141, 17240, 8818, hasFileDescriptors = true))
    assertFalse(NativeMonetBrokerRequest.matchesSearchCapsule(validSearch, 10141, 8818, 8818))
  }

  @Test
  fun cleanupIsAsynchronousAndRetirementWaitsForItsRealCompletion() {
    val worker = NativeMonetBrokerWorker()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val cleanupThread = AtomicReference<Thread>()
    val finished = AtomicBoolean()
    try {
      worker.execute {
        cleanupThread.set(Thread.currentThread())
        entered.countDown()
        release.await()
        finished.set(true)
      }
      assertTrue(entered.await(3L, TimeUnit.SECONDS))
      // Shutdown must return without joining a stalled FD close on the lifecycle caller.
      worker.shutdown()
      assertFalse(finished.get())
      assertFalse(worker.awaitStopped(deadline(20)))
      assertFalse(worker.isStopped())
      release.countDown()
      assertTrue(worker.awaitStopped(deadline()))
      assertTrue(finished.get())
      assertFalse(cleanupThread.get().isAlive)
    } finally {
      release.countDown()
      worker.shutdown()
      assertTrue(worker.awaitStopped(deadline()))
    }
  }

  @Test
  fun retirementDrainsQueuedClosesWithoutExecutingFutureExpiryCallbacks() {
    val worker = NativeMonetBrokerWorker()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val closes = AtomicInteger()
    val expiryRuns = AtomicInteger()
    val expiry = worker.schedule(TimeUnit.DAYS.toMillis(1)) { expiryRuns.incrementAndGet() }
    try {
      worker.execute { entered.countDown(); release.await(); closes.incrementAndGet() }
      assertTrue(entered.await(3L, TimeUnit.SECONDS))
      worker.execute { closes.incrementAndGet() }
      worker.execute { closes.incrementAndGet() }
      worker.shutdown()
      assertFalse(worker.awaitStopped(deadline(20)))
      release.countDown()
      assertTrue(worker.awaitStopped(deadline()))
      assertEquals(3, closes.get())
      assertEquals(0, expiryRuns.get())
      assertTrue(expiry.isCancelled)
    } finally {
      release.countDown()
      worker.shutdown()
      assertTrue(worker.awaitStopped(deadline()))
    }
  }

  @Test
  fun aWorkerCannotDeclareItsOwnThreadRetired() {
    val worker = NativeMonetBrokerWorker()
    val checked = CountDownLatch(1)
    val selfRetired = AtomicBoolean(true)
    try {
      worker.execute {
        worker.shutdown()
        selfRetired.set(worker.awaitStopped(deadline()))
        checked.countDown()
      }
      assertTrue(checked.await(3L, TimeUnit.SECONDS))
      assertFalse(selfRetired.get())
      assertTrue(worker.awaitStopped(deadline()))
    } finally {
      worker.shutdown()
      assertTrue(worker.awaitStopped(deadline()))
    }
  }

  private fun deadline(timeoutMs: Long = 3_000) =
    System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
}
