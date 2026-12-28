package os.kei.hyper.home.xposed

import java.lang.ref.Reference
import java.lang.ref.WeakReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.status.RetirementSnapshot.Maintenance

class ModuleReloadStateTest {
  private fun loader() = object : ClassLoader(null) {}
  private fun state(
    loader: ClassLoader = loader(),
    clean: (ClassLoader) -> String = { "clean" },
    report: (String) -> Unit = {},
  ) = ModuleReloadState(loader, "test", clean, report)

  @Test fun themeDescriptorsCannotBeAttachedToProcessLifetimeHostClasses() {
    // ActivityTaskManagerService and WindowProcessController can outlive all module generations.
    val fields = LauncherThemePoke::class.java.declaredFields
    assertTrue(fields.none { ClassValue::class.java.isAssignableFrom(it.type) })
  }

  @Test fun legacyHostStateAndNullRemainCompatible() {
    val state = state()
    val host = loader()
    assertSame(host, state.restore(host))
    assertNull(state.restore(null))
  }

  @Test fun successorAdoptsWeakHistoryAndOriginalHostWithoutExportingModuleObjects() {
    val retiredLoader = loader()
    val host = loader()
    val logs = mutableListOf<String>()
    var wire: Any? = null
    assertTrue(state(retiredLoader, report = logs::add).retire({ wire = it }) { publish ->
      publish(host); true
    })
    assertSame(host, state(report = logs::add).restore(wire))
    assertTrue(logs.last().contains("pending=1"))
    val record = ((((wire as Array<*>)[2] as Array<*>)[4] as Array<*>).single() as Array<*>)
    assertSame(retiredLoader, (record[3] as WeakReference<*>).get())
    assertEquals(Array<Any?>::class.java, wire!!.javaClass)
  }

  @Test fun failedOwnerDrainDoesNotPublishOrTouchPlatformRoots() {
    var cleanups = 0
    assertFalse(state(clean = { cleanups++; "" }).retire({ error("Not drained") }) { false })
    assertEquals(0, cleanups)
  }

  @Test fun failedExternalExportCanRetryAndCleanupOnlyRunsInSuccessor() {
    var returned = false
    var cleanups = 0
    val state = state(clean = { assertTrue(returned); cleanups++; "" })
    assertFalse(state.retire({ error("export failed") }) { publish ->
      try { publish(null); true } catch (_: IllegalStateException) { false }
    })
    assertEquals(0, cleanups)
    var wire: Any? = null
    assertTrue(state.retire({ wire = it }) { publish ->
      publish(null)
      returned = true
      true
    })
    assertEquals(0, cleanups)
    assertTrue(state.retire({}) { error("Already retired") })
    val successor = state(clean = { assertTrue(returned); cleanups++; "" })
    successor.restore(wire)
    successor.startMaintenance()
    successor.startMaintenance()
    assertTrue(successor.awaitMaintenance(5_000))
    assertEquals(1, cleanups)
  }

  @Test fun capRefusesBeforeOwnerShutdownAndDoesNotLoseLiveHistory() {
    val loaders = List(RetiredGenerationLedger.MAX_PENDING + 1) { loader() }
    var wire: Any? = null
    for (loader in loaders.dropLast(1)) {
      val state = state(loader)
      state.restore(wire)
      assertTrue(state.retire({ wire = it }) { publish -> publish(null); true })
    }
    val last = state(loaders.last())
    last.restore(wire)
    assertFalse(last.retire({ error("At cap") }) { error("Do not stop owner") })
  }

  @Test fun exportRejectsOldModuleLoaderItsChildAndModuleRuntimeObjects() {
    val module = loader()
    for (invalid in listOf(module, object : ClassLoader(module) {}, Any())) {
      assertFalse(state(module).retire({ error("Unsafe state") }) { publish ->
        try { publish(invalid); true } catch (_: IllegalArgumentException) { false }
      })
    }
  }

  @Test fun optionalCacheFailureDoesNotUndoSuccessfulOwnerRetirement() {
    // Exercise cleanup failure, rather than skipping an already-collected generation.
    val retiredLoader = loader()
    try {
      val logs = mutableListOf<String>()
      var wire: Any? = null
      assertTrue(state(retiredLoader).retire({ wire = it }) { publish -> publish(null); true })
      val successor = state(clean = { throw SecurityException() }, report = logs::add)
      successor.restore(wire)
      successor.startMaintenance()
      assertTrue(successor.awaitMaintenance(5_000))
      assertTrue(logs.last().contains("cleanup unavailable"))
    } finally {
      java.lang.ref.Reference.reachabilityFence(retiredLoader)
    }
  }

  @Test fun blockedPlatformMaintenanceDefersBeforeStoppingCurrentOwner() {
    var wire: Any? = null
    assertTrue(state().retire({ wire = it }) { publish -> publish(null); true })
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val successor = state(clean = {
      entered.countDown()
      check(release.await(5, TimeUnit.SECONDS))
      "done"
    })
    successor.restore(wire)
    successor.startMaintenance()
    try {
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      assertFalse(successor.retire({ error("Still active") }) { error("Do not stop current owner") })
    } finally {
      release.countDown()
    }
    assertTrue(successor.awaitMaintenance(5_000))
    assertTrue(successor.retire({}) { publish -> publish(null); true })
  }

  @Test fun recognizedHandoffCannotSilentlyDropItsHistory() {
    var wire: Any? = null
    assertTrue(state().retire({ wire = it }) { publish -> publish(null); true })
    @Suppress("UNCHECKED_CAST")
    (wire as Array<Any?>)[2] = null
    assertThrows(IllegalArgumentException::class.java) { state().restore(wire) }
  }

  @Test fun concurrentRetirementRejectsPromptlyWithoutHoldingAPlatformLock() {
    val state = state()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val executor = Executors.newSingleThreadExecutor()
    try {
      val active = executor.submit<Boolean> {
        state.retire({}) { publish ->
          entered.countDown()
          check(release.await(5, TimeUnit.SECONDS))
          publish(null)
          true
        }
      }
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      assertFalse(state.retire({ error("Concurrent export") }) { error("Concurrent owner stop") })
      release.countDown()
      assertTrue(active.get(5, TimeUnit.SECONDS))
    } finally {
      release.countDown()
      executor.shutdownNow()
    }
  }

  @Test fun emptyDexQueueFallsBackToLedgerCollectionPath() {
    val emptyDex = object : RetiredDexQueue.Access {
      override fun ownedBy(loader: ClassLoader) = emptyArray<Any>()
      override fun supports(file: Any) = false
      override fun completedCollections() = 1L
      override fun close(file: Any) = false
    }
    val pinned = List(4) { loader() }
    var wire: Any? = null
    for ((index, retired) in pinned.withIndex()) {
      val prev = ModuleReloadState(
        moduleLoader = retired,
        label = "fallback-${index + 1}",
        cleanup = { "cleaned" },
        report = {},
        dexAccess = emptyDex,
        quietMillis = 0L,
        trackDex = true,
      )
      if (wire != null) prev.restore(wire)
      assertTrue(prev.retire({ wire = it }) { publish -> publish(null); true })
    }
    val collected = CountDownLatch(1)
    val successor = ModuleReloadState(
      moduleLoader = loader(),
      label = "fallback-5",
      cleanup = { "cleaned" },
      report = {},
      collectRetired = { collected.countDown() },
      dexAccess = emptyDex,
      quietMillis = 0L,
      trackDex = true,
    )
    successor.restore(wire)
    successor.startMaintenance()
    assertTrue(collected.await(5, TimeUnit.SECONDS))
    assertTrue(successor.awaitMaintenance(5_000))
    assertEquals(4, pinned.size)
  }

  @Test fun noWorkerNeedsNoShutdown() {
    assertTrue(ModuleRetirementMaintenance().awaitStopped())
  }

  @Test fun blockedWorkHasABoundedWaitAndIsNeverInterruptedToForceSuccess() {
    val work = ModuleRetirementMaintenance()
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val interrupted = AtomicBoolean(false)
    work.start {
      entered.countDown()
      try { release.await(5, TimeUnit.SECONDS) } catch (_: InterruptedException) { interrupted.set(true) }
    }
    try {
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      assertFalse(work.awaitStopped(10))
      assertFalse(interrupted.get())
      assertThrows(IllegalStateException::class.java) { work.start { error("Second worker") } }
    } finally {
      release.countDown()
    }
    assertTrue(work.awaitStopped(5_000))
  }

  @Test fun workerCannotJoinItself() {
    val work = ModuleRetirementMaintenance()
    val result = AtomicBoolean(true)
    work.start { result.set(work.awaitStopped()) }
    assertTrue(work.awaitStopped(5_000))
    assertFalse(result.get())
  }

  @Test fun interruptedCallerDoesNotLoseItsInterruptOrCertifyTheWorkerStopped() {
    val work = ModuleRetirementMaintenance()
    val release = CountDownLatch(1)
    work.start { release.await(5, TimeUnit.SECONDS) }
    try {
      Thread.currentThread().interrupt()
      assertFalse(work.awaitStopped(10))
      assertTrue(Thread.currentThread().isInterrupted)
    } finally {
      Thread.interrupted()
      release.countDown()
    }
    assertTrue(work.awaitStopped(5_000))
  }

  @Test fun settleWaitCancelsImmediatelyWhenAwaitStoppedRuns() {
    val work = ModuleRetirementMaintenance()
    val entered = CountDownLatch(1)
    val settleCompleted = AtomicBoolean(true)
    work.startWithSettle { awaitSettle ->
      entered.countDown()
      settleCompleted.set(awaitSettle(5_000L))
    }
    assertTrue(entered.await(2, TimeUnit.SECONDS))
    val started = System.nanoTime()
    assertTrue(work.awaitStopped(1_000))
    val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)
    assertFalse(settleCompleted.get())
    assertTrue("Expected fast cancel (<500ms), got ${elapsedMs}ms", elapsedMs < 500L)
  }

  private class History(val live: List<ClassLoader>) {
    var wire: Any? = null
    init {
      for (loader in live) {
        val owner = ModuleReloadState(loader, "old", { "ok" }, {})
        owner.restore(wire)
        check(owner.retire({ wire = it }) { publish -> publish(null); true })
      }
    }

    fun refs(): List<WeakReference<*>> =
      RetiredGenerationLedger.restoreRequired((wire as Array<*>)[2]).pendingReferences()
  }

  @Test fun fullLedgerRetriesOffCallbackWithoutStoppingOwnerOrLosingHistory() {
    val history = History(List(16) { loader() })
    val refs = history.refs()
    val ready = CountDownLatch(1)
    val collections = AtomicInteger()
    val caller = Thread.currentThread()
    val reports = java.util.concurrent.CopyOnWriteArrayList<String>()
    val state = ModuleReloadState(loader(), "new", { "ok" }, reports::add, collectRetired = {
      check(Thread.currentThread() !== caller)
      if (collections.incrementAndGet() == 2) {
        refs.first().clear()
        ready.countDown()
      }
    })
    try {
      state.restore(history.wire)
      state.startMaintenance()
      repeat(8) {
        assertFalse(state.retire({ error("full") }) { error("owner must stay active") })
      }
      assertTrue(ready.await(6, TimeUnit.SECONDS))
      assertTrue(state.awaitMaintenance(2_000))
      assertEquals(2, collections.get())
      assertEquals(Maintenance.REQUESTED, state.snapshot().maintenance)
      assertEquals(1L, state.snapshot().cleared)
      assertEquals(15, state.snapshot().pending)
      assertTrue(state.retire({ history.wire = it }) { publish -> publish(null); true })
      assertEquals(16, history.refs().size)
      assertTrue(reports.any { "pending=15 weakCleared=1" in it })
    } finally {
      Reference.reachabilityFence(history)
    }
  }

  @Test fun repeatedFullRequestsAreThrottledAndFailedCollectionCanRecover() {
    val history = History(List(16) { loader() })
    val refs = history.refs()
    val calls = AtomicInteger()
    val failed = CountDownLatch(1)
    val recovered = CountDownLatch(1)
    var now = 0L
    val state = ModuleReloadState(loader(), "new", { "ok" }, {}, collectRetired = {
      if (calls.incrementAndGet() == 1) {
        failed.countDown()
        throw SecurityException()
      }
      refs.take(6).forEach { it.clear() }
      recovered.countDown()
    }, nanoTime = { now })
    fun request() = state.retire({ error("full") }) { error("must not retire") }
    try {
      state.restore(history.wire)
      assertFalse(request())
      assertTrue(failed.await(3, TimeUnit.SECONDS))
      assertTrue(state.awaitMaintenance(2_000))
      assertEquals(Maintenance.UNAVAILABLE, state.snapshot().maintenance)
      now = 59_999_999_999L
      assertFalse(request())
      now++
      assertFalse(request())
      assertTrue(recovered.await(3, TimeUnit.SECONDS))
      assertTrue(state.awaitMaintenance(2_000))
      assertEquals(2, calls.get())
      assertTrue(state.retire({}) { publish -> publish(null); true })
    } finally {
      Reference.reachabilityFence(history)
    }
  }

  @Test fun lateNaturalCollectionSkipsSecondHint() {
    val history = History(List(12) { loader() })
    val refs = history.refs()
    val requested = CountDownLatch(1)
    val calls = AtomicInteger()
    val state = ModuleReloadState(loader(), "new", { "ok" }, {}, collectRetired = {
      calls.incrementAndGet()
      refs.first().clear()
      requested.countDown()
    })
    try {
      state.restore(history.wire)
      state.startMaintenance()
      assertTrue(requested.await(3, TimeUnit.SECONDS))
      assertTrue(state.awaitMaintenance(2_000))
      assertEquals(1, calls.get())
    } finally {
      Reference.reachabilityFence(history)
    }
  }
}
