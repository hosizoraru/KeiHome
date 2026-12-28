package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class SystemUiInitializationTest {
  @Test fun optionalFailureDoesNotPreventIndependentIconOrSplashInitialization() {
    val failures = mutableListOf<String>()
    val stages = SystemUiInitialization { feature, _, _, _ -> failures += feature }
    assertFalse(stages.run("material profile") { error("unsupported material") })
    assertTrue(stages.run("notification icons") { true })
    assertTrue(stages.run("splash hooks") { true })
    assertEquals(listOf("material profile"), failures)
  }

  @Test fun laterLifecycleSignalRetriesFailureAndSuccessfulStagesAreNotRepeated() {
    val stages = SystemUiInitialization { _, _, _, _ -> }
    var attempts = 0
    assertFalse(stages.run("preferences") { attempts++; error("not ready") })
    assertEquals(1, attempts)
    assertTrue(stages.run("preferences") { attempts++; true })
    assertTrue(stages.run("preferences") { error("duplicate registration") })
    assertEquals(2, attempts)
  }

  @Test fun persistentFailureHasABoundedBudgetPerGeneration() {
    val records = mutableListOf<Pair<Int, Boolean>>()
    val stages = SystemUiInitialization { _, count, exhausted, _ -> records += count to exhausted }
    var attempts = 0
    repeat(20) { assertFalse(stages.run("profile") { attempts++; error("shape rejected") }) }
    assertEquals(2, attempts)
    assertEquals(listOf(1 to false, 2 to true), records)
    assertTrue(stages.run("independent") { true })
  }

  @Test fun absentPrerequisiteDoesNotBecomeACompletedStageOrAnError() {
    val stages = SystemUiInitialization { _, _, _, _ -> fail("ordinary early discovery") }
    repeat(3) { assertFalse(stages.run("live plugin") { false }) }
    assertTrue(stages.run("live plugin") { true })
    assertTrue(stages.run("live plugin") { fail("already adopted"); false })
  }

  @Test fun completedAndExhaustedStagesDoNotScheduleMoreWorkers() {
    val stages = SystemUiInitialization { _, _, _, _ -> }
    assertTrue(stages.canRun("icons"))
    assertTrue(stages.run("icons") { true })
    assertFalse(stages.canRun("icons"))
    repeat(2) { stages.run("material") { error("unsupported") } }
    assertFalse(stages.canRun("material"))
    assertTrue(stages.canRun("splash"))
  }

  @Test fun lifecycleSignalDuringInFlightFailureIsReplayedWithoutOverlap() {
    val entered = CountDownLatch(1)
    val finishFirst = CountDownLatch(1)
    val calls = AtomicInteger()
    val active = AtomicInteger()
    val stages = SystemUiInitialization { _, _, _, _ -> }
    val executor = Executors.newSingleThreadExecutor()
    try {
      val first = executor.submit<Boolean> {
        stages.run("profile") {
          assertEquals(1, active.incrementAndGet())
          try {
            if (calls.incrementAndGet() == 1) {
              entered.countDown()
              assertTrue(finishFirst.await(3, TimeUnit.SECONDS))
              error("early failure")
            }
            true
          } finally { active.decrementAndGet() }
        }
      }
      assertTrue(entered.await(3, TimeUnit.SECONDS))
      assertFalse(stages.run("profile") { fail("concurrent initialization"); false })
      finishFirst.countDown()
      assertTrue(first.get(3, TimeUnit.SECONDS))
      assertEquals(2, calls.get())
      assertEquals(0, active.get())
    } finally { finishFirst.countDown(); executor.shutdownNow() }
  }

  @Test fun concurrentSignalDoesNotRepeatSuccessfulWork() {
    val stages = SystemUiInitialization { _, _, _, _ -> }
    var calls = 0
    assertTrue(stages.run("icons") {
      calls++
      assertFalse(stages.run("icons") { fail("overlap"); false })
      true
    })
    assertEquals(1, calls)
  }

  @Test fun failureReporterRunsOutsideTheStateLockAndCannotPoisonOtherStages() {
    val executor = Executors.newSingleThreadExecutor()
    val independentCompleted = AtomicBoolean()
    lateinit var stages: SystemUiInitialization
    stages = SystemUiInitialization { _, _, _, _ ->
      independentCompleted.set(
        executor.submit<Boolean> { stages.run("other") { true } }.get(3, TimeUnit.SECONDS),
      )
      error("diagnostic IPC failed")
    }
    try {
      assertFalse(stages.run("profile") { error("profile rejected") })
      assertTrue(independentCompleted.get())
      assertTrue(stages.run("profile") { true })
    } finally { executor.shutdownNow() }
  }

  @Test fun wrappedFatalVmErrorsAreNotConvertedToOptionalInitializationFailures() {
    val stages = SystemUiInitialization { _, _, _, _ -> fail("fatal must escape") }
    val fatal = object : VirtualMachineError("test") {}
    try {
      stages.run("profile") { throw InvocationTargetException(fatal) }
      fail("expected fatal error")
    } catch (actual: VirtualMachineError) { assertSame(fatal, actual) }
  }

  @Test fun interruptionIsRetainedAndTheFailedStageRemainsRetryable() {
    val stages = SystemUiInitialization { _, _, _, _ -> }
    try {
      assertFalse(stages.run("preferences") { throw InterruptedException() })
      assertTrue(Thread.currentThread().isInterrupted)
    } finally { Thread.interrupted() }
    assertTrue(stages.run("preferences") { true })
  }

  @Test fun hostClassLoaderRequiresGenuinePluginOrApplicationAnchorAndPropagatesFatalErrors() {
    fun loader(factory: Class<*>? = null, application: Class<*>? = null) =
      object : ClassLoader(null) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> = when (name) {
          "com.android.systemui.shared.plugins.PluginInstance\$PluginFactory" ->
            factory ?: throw ClassNotFoundException(name)
          "com.android.systemui.SystemUIApplication" ->
            application ?: throw ClassNotFoundException(name)
          else -> throw ClassNotFoundException(name)
        }
      }
    assertTrue(SystemUiThemeCompatibilityRuntime.isHostClassLoader(
      loader(factory = com.android.systemui.shared.plugins.PluginInstance.PluginFactory::class.java),
    ))
    assertTrue(SystemUiThemeCompatibilityRuntime.isHostClassLoader(
      loader(application = com.android.systemui.SystemUIApplication::class.java),
    ))
    assertFalse(SystemUiThemeCompatibilityRuntime.isHostClassLoader(loader(application = Any::class.java)))
    assertFalse(SystemUiThemeCompatibilityRuntime.isHostClassLoader(loader()))
    val fatal = object : VirtualMachineError("test") {}
    val fatalLoader = object : ClassLoader(null) {
      override fun loadClass(name: String, resolve: Boolean): Class<*> = throw fatal
    }
    try {
      SystemUiThemeCompatibilityRuntime.isHostClassLoader(fatalLoader)
      fail("expected fatal")
    } catch (actual: VirtualMachineError) { assertSame(fatal, actual) }
  }

  @Test fun preservesSuccessfulResults() {
    val guard = SystemUiHookGuard { error("Unexpected failure") }
    repeat(3) { assertEquals(it, guard.run(-1) { it }) }
  }

  @Test fun reflectedFailureDisablesOnlyTheFailedEnhancementAndReportsOnce() {
    val failure = NoSuchMethodError("OEM member changed")
    val failures = mutableListOf<Throwable>()
    var calls = 0
    val guard = SystemUiHookGuard { failures += it }
    repeat(5) {
      assertEquals("native", guard.run("native") {
        calls++
        throw InvocationTargetException(InvocationTargetException(failure))
      })
    }
    assertEquals(1, calls)
    assertEquals(listOf(failure), failures)
    assertEquals("enhanced", SystemUiHookGuard {}.run("native") { "enhanced" })
  }

  @Test fun nestedResourceRefreshDoesNotReenterItsOwnEnhancement() {
    val guard = SystemUiHookGuard { error("Unexpected failure") }
    var refreshes = 0
    assertEquals("outer", guard.run("native") {
      refreshes++
      assertEquals("nested-native", guard.run("nested-native") {
        refreshes++
        error("Recursive refresh")
      })
      "outer"
    })
    assertEquals(1, refreshes)
    assertEquals("next", guard.run("native") { "next" })
  }

  @Test fun failureReportingCannotThrowBackIntoSystemUi() {
    val guard = SystemUiHookGuard { throw IllegalStateException("Reporter unavailable") }
    assertEquals(23, guard.run(23) { throw IllegalArgumentException("Optional reflection") })
  }

  @Test fun unrelatedThreadsDoNotShareReentrancyState() {
    val guard = SystemUiHookGuard { error("Unexpected failure") }
    val executor = Executors.newFixedThreadPool(2)
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    try {
      val first = executor.submit<Int> {
        guard.run(-1) {
          entered.countDown()
          check(release.await(5, TimeUnit.SECONDS))
          1
        }
      }
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      assertEquals(2, executor.submit<Int> { guard.run(-1) { 2 } }.get(5, TimeUnit.SECONDS))
      release.countDown()
      assertEquals(1, first.get(5, TimeUnit.SECONDS))
    } finally {
      release.countDown()
      executor.shutdownNow()
    }
  }

  @Test fun vmFailuresAreNotDisguisedAsSuccessfulFallbacks() {
    val failure = OutOfMemoryError("test only")
    val guard = SystemUiHookGuard { error("Must not report a VM failure as optional") }
    val observed = assertThrows(OutOfMemoryError::class.java) {
      guard.run(0) { throw InvocationTargetException(failure) }
    }
    assertSame(failure, observed)
    assertEquals(1, guard.run(0) { 1 })
  }

  @Test fun interruptedOptionalWorkPreservesTheInterruptSignal() {
    try {
      assertEquals(0, SystemUiHookGuard {}.run(0) { throw InterruptedException() })
      assertTrue(Thread.currentThread().isInterrupted)
    } finally {
      Thread.interrupted()
    }
  }

  private class FakeHandle(
    private val method: Method,
    private val hookId: String?,
  ) : XposedInterface.HookHandle {
    var replacedCount = 0
    override fun getExecutable(): Executable = method
    override fun getId(): String? = hookId
    override fun unhook() {}
    override fun replaceHook(hooker: XposedInterface.Hooker): XposedInterface.HookHandle {
      replacedCount++
      return FakeHandle(method, hookId)
    }
  }

  private fun sampleMethod(): Method = Any::class.java.getDeclaredMethod("toString")

  @Test
  fun `hook registry filters owned prefixes, neutralizes retired hooks, and never holds monitor during install`() {
    val method = sampleMethod()
    val installedIds = mutableListOf<String>()
    val replacedIds = mutableListOf<String>()
    val registry = SystemUiHookRegistry(
      installHook = { target, id, _ ->
        installedIds += id
        FakeHandle(target, id)
      },
      replaceHook = { old, _ ->
        replacedIds += requireNotNull(old.id)
        FakeHandle(old.executable as Method, old.id)
      },
    )

    val ownedMaterial = FakeHandle(method, "keihome.systemui.material.gate.v1")
    val ownedAppIcon = FakeHandle(method, SYSTEM_UI_APP_ICON_HOOK_ID)
    val foreign = FakeHandle(method, "keihome.hyperos.share.bind.v1")
    registry.adoptOldHooks(listOf(ownedMaterial, ownedAppIcon, foreign))
    assertEquals(2, registry.pendingNeutralizationCount())

    // Replacing an owned hook clears it from pending neutralization.
    registry.replace(method, "keihome.systemui.material.gate.v1", XposedInterface.Hooker { it.proceed() })
    assertEquals(1, registry.pendingNeutralizationCount())
    assertEquals(listOf("keihome.systemui.material.gate.v1"), replacedIds)

    // Neutralizing drains remaining owned hooks without touching foreign hooks.
    val init = SystemUiInitialization { _, _, _, _ -> }
    registry.neutralizeRetired(init)
    assertEquals(0, registry.pendingNeutralizationCount())
    assertEquals(listOf("keihome.systemui.material.gate.v1", SYSTEM_UI_APP_ICON_HOOK_ID), replacedIds)
    assertTrue(installedIds.isEmpty())
  }

  @Test(timeout = 10_000)
  fun `worker pool runs bounded tasks, tracks idle quiescence, and coalesces diagnostics`() {
    val lifecycle = ThemeCompatibilityLifecycle(isMainThread = { false })
    val delivered = mutableListOf<String>()
    val diagnosticLatch = CountDownLatch(2)
    val pool = SystemUiWorkerPool(
      lifecycle = lifecycle,
      deliverDiagnostic = { message, _ ->
        synchronized(delivered) { delivered += message }
        diagnosticLatch.countDown()
      },
      setBackgroundPriority = {},
      logLocalWarning = { _, _ -> },
    )
    try {
      val started = CountDownLatch(1)
      val release = CountDownLatch(1)
      val completed = AtomicInteger(0)

      assertTrue(pool.isIdle())
      assertTrue(pool.launch {
        started.countDown()
        assertTrue(release.await(5, TimeUnit.SECONDS))
        completed.incrementAndGet()
      })
      assertTrue(started.await(5, TimeUnit.SECONDS))
      assertFalse(pool.isIdle())

      pool.queueDiagnostic("diag-1", IllegalStateException("a"))
      pool.queueDiagnostic("diag-2", IllegalStateException("b"))
      assertTrue(diagnosticLatch.await(5, TimeUnit.SECONDS))

      release.countDown()
      assertTrue(lifecycle.retire(workersStopped = pool::isIdle) {
        assertTrue(pool.shutdownAndAwait(System.nanoTime() + TimeUnit.SECONDS.toNanos(5)))
      })
      assertEquals(1, completed.get())
      assertEquals(2, delivered.size)
      assertFalse(pool.launch { })
    } finally {
      pool.shutdown()
    }
  }
}
