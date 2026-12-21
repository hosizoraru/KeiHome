package os.kei.hyper.home.xposed

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IconProbeSessionTest {
  @Test fun oneBindingServesSequentialChunksIncludingSweepsLargerThan512Packages() {
    val transport = FakeTransport()
    val pending = mutableListOf<Int>()
    transport.onSend = { id, callbacks ->
      pending += id
      assertTrue(pending.size <= 128)
      if (id % 128 == 127 || id == 512) {
        pending.reversed().forEach { callbacks.result(it, false, LauncherMaskStatus.USABLE) }
        pending.clear()
      }
    }
    val session = session(transport, 513)
    val result = session.probe(128)
    assertEquals((0..512).toList(), transport.sent)
    assertEquals(513, result.launcherMasks.size)
    assertTrue(result.launcherMasks.values.all { it == LauncherMaskStatus.USABLE })
    assertTrue(result.packagesToRefresh.isEmpty())
    assertEquals(1, transport.binds)
    assertEquals(1, transport.closes)
    assertThrows(IllegalStateException::class.java) { session.probe(128) }
    assertEquals(1, transport.binds)
    assertEquals(1, transport.closes)

    val next = FakeTransport()
    session(next, 1).probe(128)
    assertEquals(1, next.binds)
    assertEquals(1, next.closes)
  }

  @Test fun duplicateLateAndOutOfRangeRepliesCannotRewriteOrCompleteAnotherChunk() {
    val transport = FakeTransport()
    transport.onSend = { id, callbacks ->
      if (id == 0) {
        callbacks.result(0, false, LauncherMaskStatus.UNUSABLE)
        callbacks.result(0, true, LauncherMaskStatus.USABLE)
        callbacks.result(1, false, LauncherMaskStatus.USABLE)
      } else {
        callbacks.result(0, true, LauncherMaskStatus.USABLE)
        callbacks.result(-1, false, LauncherMaskStatus.USABLE)
        callbacks.result(999, false, LauncherMaskStatus.USABLE)
      }
    }
    transport.onClose = {
      transport.callbacks.connected()
      transport.callbacks.result(1, false, LauncherMaskStatus.USABLE)
    }
    val result = session(transport, 3, resultTimeoutMs = 0).probe(1)
    transport.callbacks.result(0, true, LauncherMaskStatus.USABLE)
    assertEquals(listOf(0, 1), transport.sent)
    assertEquals(mapOf(
      "app0" to LauncherMaskStatus.UNUSABLE,
      "app1" to LauncherMaskStatus.UNKNOWN,
      "app2" to LauncherMaskStatus.UNKNOWN,
    ), result.launcherMasks)
    assertEquals(setOf("app1", "app2"), result.packagesToRefresh)
    assertEquals(1, transport.binds)
    assertEquals(1, transport.closes)
  }

  @Test fun timeoutOrDisconnectPreservesPartialResultsWithoutAdmittingAnotherChunk() {
    for (disconnect in listOf(false, true)) {
      val transport = FakeTransport()
      transport.onSend = { id, callbacks ->
        if (id == 0) callbacks.result(id, false, LauncherMaskStatus.UNUSABLE)
        else if (disconnect) {
          callbacks.disconnected()
          callbacks.connected()
          callbacks.result(id, false, LauncherMaskStatus.USABLE)
        }
      }
      val result = session(transport, 4, resultTimeoutMs = 0).probe(2)
      assertEquals(listOf(0, 1), transport.sent)
      assertEquals(LauncherMaskStatus.UNUSABLE, result.launcherMasks["app0"])
      assertTrue((1..3).all { result.launcherMasks["app$it"] == LauncherMaskStatus.UNKNOWN })
      assertEquals(setOf("app1", "app2", "app3"), result.packagesToRefresh)
      assertEquals(1, transport.binds)
      assertEquals(1, transport.closes)
    }
  }

  @Test fun failedNullOrTimedOutBindingClosesWithoutSending() {
    val bindings: List<(IconProbeTransport.Callbacks) -> Boolean> = listOf(
      { false },
      { throw IllegalStateException("bind failed") },
      { true },
      { it.disconnected(); it.connected(); true },
    )
    for (bind in bindings) {
      val transport = FakeTransport().apply { onBind = bind }
      val result = session(transport, 1, connectTimeoutMs = 0).probe(128)
      assertEquals(LauncherMaskStatus.UNKNOWN, result.launcherMasks["app0"])
      assertEquals(setOf("app0"), result.packagesToRefresh)
      assertTrue(transport.sent.isEmpty())
      assertEquals(1, transport.binds)
      assertEquals(1, transport.closes)
    }
  }

  @Test fun staleOrPreInterruptedSessionNeverBinds() {
    for (interrupt in listOf(false, true)) {
      val transport = FakeTransport()
      try {
        if (interrupt) Thread.currentThread().interrupt()
        assertThrows(IconProbeCancelledException::class.java) {
          session(transport, 1, isCurrent = { interrupt }).probe(128)
        }
        assertEquals(interrupt, Thread.currentThread().isInterrupted)
        assertEquals(0, transport.binds)
        assertEquals(0, transport.closes)
      } finally {
        Thread.interrupted()
      }
    }
  }

  @Test fun cancellingEitherWaitClosesOnceAndPreservesInterruptStatus() {
    for (connectWait in listOf(false, true)) {
      for (interrupt in listOf(false, true)) {
        val transport = FakeTransport()
        val waiting = CountDownLatch(1)
        val current = AtomicBoolean(true)
        val failure = AtomicReference<Throwable?>()
        val interrupted = AtomicBoolean()
        if (connectWait) {
          transport.onBind = { waiting.countDown(); true }
        } else {
          transport.onSend = { _, _ -> waiting.countDown() }
        }
        val worker = Thread {
          try {
            session(transport, 2, isCurrent = current::get).probe(1)
          } catch (caught: Throwable) {
            failure.set(caught)
          } finally {
            interrupted.set(Thread.currentThread().isInterrupted)
          }
        }
        worker.start()
        try {
          assertTrue(waiting.await(2, TimeUnit.SECONDS))
          if (interrupt) worker.interrupt() else current.set(false)
          worker.join(2_000)
          assertFalse(worker.isAlive)
          assertTrue(failure.get() is IconProbeCancelledException)
          assertEquals(interrupt, interrupted.get())
          assertEquals(if (connectWait) emptyList<Int>() else listOf(0), transport.sent)
          assertEquals(1, transport.binds)
          assertEquals(1, transport.closes)
        } finally {
          worker.interrupt()
          worker.join(2_000)
        }
      }
    }
  }

  @Test fun staleGenerationAtChunkBoundaryDiscardsResultsAndStopsTheSweep() {
    var current = true
    val transport = FakeTransport()
    transport.onSend = { id, callbacks ->
      callbacks.result(id, false, LauncherMaskStatus.USABLE)
      if (id == 127) current = false
    }
    assertThrows(IconProbeCancelledException::class.java) {
      session(transport, 129, isCurrent = { current }).probe(128)
    }
    assertEquals((0..127).toList(), transport.sent)
    assertEquals(1, transport.binds)
    assertEquals(1, transport.closes)
  }

  @Test fun sendFailureIsUnknownButInterruptedSendAbortsTheSession() {
    for (interrupt in listOf(false, true)) {
      val transport = FakeTransport()
      transport.onSend = { id, callbacks ->
        if (id == 1) {
          if (interrupt) throw InterruptedException("send interrupted")
          throw IllegalStateException("send failed")
        }
        callbacks.result(id, false, LauncherMaskStatus.USABLE)
      }
      try {
        if (interrupt) {
          assertThrows(IconProbeCancelledException::class.java) { session(transport, 3).probe(2) }
          assertTrue(Thread.currentThread().isInterrupted)
          assertEquals(listOf(0, 1), transport.sent)
        } else {
          val result = session(transport, 3).probe(2)
          assertEquals(setOf("app1"), result.packagesToRefresh)
          assertEquals(LauncherMaskStatus.UNKNOWN, result.launcherMasks["app1"])
          assertEquals(LauncherMaskStatus.USABLE, result.launcherMasks["app2"])
          assertEquals(listOf(0, 1, 2), transport.sent)
        }
        assertEquals(1, transport.binds)
        assertEquals(1, transport.closes)
      } finally {
        Thread.interrupted()
      }
    }
  }

  @Test fun cancellationInCleanupDiscardsAnAlreadyCompletedResult() {
    for (interrupt in listOf(false, true)) {
      var current = true
      val transport = FakeTransport()
      transport.onClose = {
        if (interrupt) Thread.currentThread().interrupt() else current = false
      }
      try {
        assertThrows(IconProbeCancelledException::class.java) {
          session(transport, 1, isCurrent = { current }).probe(128)
        }
        assertEquals(interrupt, Thread.currentThread().isInterrupted)
        assertEquals(1, transport.binds)
        assertEquals(1, transport.closes)
      } finally {
        Thread.interrupted()
      }
    }
  }

  private fun session(
    transport: FakeTransport,
    count: Int,
    isCurrent: () -> Boolean = { true },
    connectTimeoutMs: Long = 3_000,
    resultTimeoutMs: Long = 5_000,
  ) = IconProbeSession(List(count) { "app$it" }, transport, isCurrent, connectTimeoutMs, resultTimeoutMs)

  private class FakeTransport : IconProbeTransport {
    lateinit var callbacks: IconProbeTransport.Callbacks
    var binds = 0
    var closes = 0
    val sent = mutableListOf<Int>()
    var onBind: (IconProbeTransport.Callbacks) -> Boolean = { it.connected(); true }
    var onSend: (Int, IconProbeTransport.Callbacks) -> Unit =
      { id, callbacks -> callbacks.result(id, false, LauncherMaskStatus.USABLE) }
    var onClose: () -> Unit = {}

    override fun bind(callbacks: IconProbeTransport.Callbacks): Boolean {
      binds++
      this.callbacks = callbacks
      return onBind(callbacks)
    }

    override fun send(requestId: Int) {
      sent += requestId
      onSend(requestId, callbacks)
    }

    override fun close() {
      closes++
      onClose()
    }
  }

  @Test
  fun anInterruptedAwaitCannotBecomeAnUnknownResult() {
    var interrupted: InterruptedException? = null
    var cleanedUp = false
    try {
      val failure = assertThrows(IconProbeCancelledException::class.java) {
        runCancellableIconProbe({ true }) {
          try {
            Thread.currentThread().interrupt()
            CountDownLatch(1).await()
          } catch (failure: InterruptedException) {
            assertFalse(Thread.currentThread().isInterrupted)
            interrupted = failure
            throw failure
          } finally {
            cleanedUp = true
          }
        }
      }
      assertSame(interrupted, failure.cause)
      assertTrue(cleanedUp)
      assertTrue(Thread.currentThread().isInterrupted)
    } finally {
      Thread.interrupted()
    }
  }

  @Test
  fun preInterruptedOrStaleProbeDoesNotStartWork() {
    var started = false
    try {
      Thread.currentThread().interrupt()
      assertThrows(IconProbeCancelledException::class.java) {
        runCancellableIconProbe({ true }) { started = true }
      }
      assertTrue(Thread.currentThread().isInterrupted)
    } finally {
      Thread.interrupted()
    }
    assertThrows(IconProbeCancelledException::class.java) {
      runCancellableIconProbe({ false }) { started = true }
    }
    assertFalse(started)
    assertFalse(Thread.currentThread().isInterrupted)
  }

  @Test
  fun cancellationDuringWorkDiscardsTheCompletedFallback() {
    var current = true
    assertThrows(IconProbeCancelledException::class.java) {
      runCancellableIconProbe({ current }) {
        current = false
        setOf("all.packages.fallback")
      }.let { }
    }
    assertFalse(Thread.currentThread().isInterrupted)
  }

  @Test
  fun interruptionDuringCleanupDiscardsAnAlreadyComputedResult() {
    try {
      assertThrows(IconProbeCancelledException::class.java) {
        runCancellableIconProbe({ true }) {
          try { setOf("computed.result") } finally { Thread.currentThread().interrupt() }
        }.let { }
      }
      assertTrue(Thread.currentThread().isInterrupted)
    } finally {
      Thread.interrupted()
    }
  }

  @Test
  fun anActiveCompletedProbeKeepsItsResult() {
    val result = setOf("normal.result")
    assertSame(result, runCancellableIconProbe({ true }) { result })
  }

  @Test
  fun ownershipSurvivesBodyCompletionAndTimedOutJoinsUntilTheThreadTerminates() {
    val registry = IconProbeThreadRegistry()
    val bodyFinished = CountDownLatch(1)
    val release = CountDownLatch(1)
    val owned = Thread {
      try { bodyFinished.countDown() } finally { release.await() }
    }
    registry.start(owned)
    try {
      assertTrue(bodyFinished.await(2, TimeUnit.SECONDS))
      registry.reapTerminated()
      assertFalse(registry.awaitStopped(deadline(20)))
      assertFalse(registry.awaitStopped(System.nanoTime() - 1))
      assertTrue(owned.isAlive)
      release.countDown()
      assertTrue(registry.awaitStopped(deadline()))
      assertFalse(owned.isAlive)
    } finally {
      release.countDown()
      owned.join(2_000)
    }
  }

  @Test
  fun aSameNamedThreadOutsideThisRegistryDoesNotBlockRetirement() {
    val release = CountDownLatch(1)
    val unrelated = thread(name = "KeiHomeIconProbeReply") { release.await() }
    try {
      assertTrue(IconProbeThreadRegistry().awaitStopped(System.nanoTime() - 1))
      assertTrue(unrelated.isAlive)
    } finally {
      release.countDown()
      unrelated.join(2_000)
    }
  }

  @Test
  fun registeredButNotYetStartedThreadCannotBeMistakenForTerminated() {
    val registry = IconProbeThreadRegistry()
    val starting = CountDownLatch(1)
    val allowStart = CountDownLatch(1)
    val release = CountDownLatch(1)
    val owned = object : Thread({ release.await() }) {
      override fun start() {
        starting.countDown()
        allowStart.await()
        super.start()
      }
    }
    val starter = thread { registry.start(owned) }
    try {
      assertTrue(starting.await(2, TimeUnit.SECONDS))
      assertFalse(owned.isAlive)
      registry.reapTerminated()
      assertFalse(registry.awaitStopped(deadline(20)))
      allowStart.countDown()
      starter.join(2_000)
      assertFalse(starter.isAlive)
      assertFalse(registry.awaitStopped(deadline(20)))
      release.countDown()
      assertTrue(registry.awaitStopped(deadline()))
    } finally {
      allowStart.countDown()
      release.countDown()
      starter.join(2_000)
      owned.join(2_000)
    }
  }

  @Test
  fun failedStartReleasesOnlyTheThreadThatNeverStarted() {
    val registry = IconProbeThreadRegistry()
    val failed = object : Thread() {
      override fun start() { throw IllegalStateException("start failed") }
    }
    assertThrows(IllegalStateException::class.java) { registry.start(failed) }
    assertTrue(registry.awaitStopped(System.nanoTime() - 1))

    val release = CountDownLatch(1)
    val running = object : Thread({ release.await() }) {
      override fun start() {
        super.start()
        throw IllegalStateException("failure after start")
      }
    }
    try {
      assertThrows(IllegalStateException::class.java) { registry.start(running) }
      assertFalse(registry.awaitStopped(deadline(20)))
      release.countDown()
      assertTrue(registry.awaitStopped(deadline()))
    } finally {
      release.countDown()
      running.join(2_000)
    }
  }

  @Test
  fun interruptedWaitPreservesInterruptAndOwnership() {
    val registry = IconProbeThreadRegistry()
    val release = CountDownLatch(1)
    val owned = Thread { release.await() }
    registry.start(owned)
    val waiting = CountDownLatch(1)
    val stopped = AtomicBoolean(true)
    val interrupted = AtomicBoolean()
    val waiter = thread {
      waiting.countDown()
      stopped.set(registry.awaitStopped(deadline()))
      interrupted.set(Thread.currentThread().isInterrupted)
    }
    try {
      assertTrue(waiting.await(2, TimeUnit.SECONDS))
      waiter.interrupt()
      waiter.join(2_000)
      assertFalse(waiter.isAlive)
      assertFalse(stopped.get())
      assertTrue(interrupted.get())
      assertFalse(registry.awaitStopped(System.nanoTime() - 1))
      release.countDown()
      assertTrue(registry.awaitStopped(deadline()))
    } finally {
      release.countDown()
      waiter.interrupt()
      waiter.join(2_000)
      owned.join(2_000)
    }
  }

  @Test
  fun anOwnedThreadCannotWaitForItsOwnRetirement() {
    val registry = IconProbeThreadRegistry()
    val result = AtomicBoolean(true)
    val checked = CountDownLatch(1)
    val owned = Thread {
      result.set(registry.awaitStopped(deadline()))
      checked.countDown()
    }
    registry.start(owned)
    assertTrue(checked.await(2, TimeUnit.SECONDS))
    assertFalse(result.get())
    assertTrue(registry.awaitStopped(deadline()))
  }

  private fun deadline(milliseconds: Long = 2_000) =
    System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(milliseconds)
}
