package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ReloadableRuntimeTest {
  private class SampleTarget {
    fun first() = Unit
    fun second() = Unit
    fun third() = Unit
  }

  private fun method(name: String): Executable = SampleTarget::class.java.getDeclaredMethod(name)

  private class FakeHandle(
    private val idValue: String,
    private val target: Executable,
    private val failUnhook: Boolean = false,
  ) {
    val unhookCount = AtomicInteger(0)
    val replaceCount = AtomicInteger(0)
    var replacementHandle: XposedInterface.HookHandle? = null

    val handle: XposedInterface.HookHandle = Proxy.newProxyInstance(
      XposedInterface.HookHandle::class.java.classLoader,
      arrayOf(XposedInterface.HookHandle::class.java),
    ) { proxy, method, args ->
      when (method.name) {
        "getId" -> idValue
        "getExecutable" -> target
        "unhook" -> {
          unhookCount.incrementAndGet()
          if (failUnhook) throw IllegalStateException("unhook failed")
          Unit
        }
        "replaceHook" -> {
          replaceCount.incrementAndGet()
          replacementHandle ?: FakeHandle(idValue, target).handle
        }
        "equals" -> proxy === args?.firstOrNull()
        "hashCode" -> System.identityHashCode(proxy)
        "toString" -> "FakeHandle($idValue,${target.name})"
        else -> null
      }
    } as XposedInterface.HookHandle
  }

  private fun fakeXposed(
    installed: MutableList<FakeHandle>,
    overrideId: String? = null,
  ): XposedInterface {
    return Proxy.newProxyInstance(
      XposedInterface::class.java.classLoader,
      arrayOf(XposedInterface::class.java),
    ) { _, method, args ->
      when (method.name) {
        "hook" -> {
          val target = args[0] as Executable
          var hookId = ""
          Proxy.newProxyInstance(
            XposedInterface.HookBuilder::class.java.classLoader,
            arrayOf(XposedInterface.HookBuilder::class.java),
          ) { builderProxy, builderMethod, builderArgs ->
            when (builderMethod.name) {
              "setId" -> {
                hookId = builderArgs[0] as String
                builderProxy
              }
              "intercept" -> {
                val created = FakeHandle(overrideId ?: hookId, target)
                installed += created
                created.handle
              }
              else -> builderProxy
            }
          }
        }
        else -> null
      }
    } as XposedInterface
  }

  @Test
  fun hookGroupPreflightsReplacesAndRemovesUnreplacedOldHooks() {
    val first = method("first")
    val second = method("second")
    val third = method("third")
    val oldFirst = FakeHandle("h1", first)
    val replacementFirst = FakeHandle("h1", first)
    oldFirst.replacementHandle = replacementFirst.handle
    val staleThird = FakeHandle("h3", third)

    val created = mutableListOf<FakeHandle>()
    val group = HookGroup(fakeXposed(created), listOf(oldFirst.handle, staleThird.handle))
    val hooker = XposedInterface.Hooker { it.proceed() }

    val preFirst = group.preflight("h1", first)
    assertSame(oldFirst.handle, preFirst)
    val h1 = group.installOrReplace("h1", first, hooker, preFirst)
    assertSame(replacementFirst.handle, h1)
    assertEquals(1, oldFirst.replaceCount.get())

    val h2 = group.installOrReplace("h2", second, hooker)
    assertEquals("h2", h2.id)
    assertEquals(1, created.size)

    assertTrue(group.removeUnreplacedOldHooks())
    assertEquals(0, oldFirst.unhookCount.get())
    assertEquals(1, staleThird.unhookCount.get())
  }

  @Test
  fun hookGroupRollbackUnhooksInstalledAndStaleOldHooks() {
    val first = method("first")
    val second = method("second")
    val stale = FakeHandle("stale", second)
    val created = mutableListOf<FakeHandle>()
    val group = HookGroup(fakeXposed(created), listOf(stale.handle))
    val hooker = XposedInterface.Hooker { it.proceed() }

    group.installOrReplace("h1", first, hooker)
    assertEquals(1, created.size)

    group.rollback()
    assertEquals(1, created[0].unhookCount.get())
    assertEquals(1, stale.unhookCount.get())
  }

  @Test
  fun hookGroupRejectsMismatchedHandleAndUnhooksIt() {
    val first = method("first")
    val created = mutableListOf<FakeHandle>()
    val group = HookGroup(fakeXposed(created, overrideId = "wrong-id"), emptyList())
    val hooker = XposedInterface.Hooker { it.proceed() }

    assertThrows(IllegalArgumentException::class.java) {
      group.installOrReplace("expected-id", first, hooker)
    }
    assertEquals(1, created.size)
    assertEquals(1, created[0].unhookCount.get())
  }

  @Test
  fun hookGroupReportsUnhookFailureWithoutAbortingCleanup() {
    val first = method("first")
    val second = method("second")
    val failing = FakeHandle("bad", first, failUnhook = true)
    val healthy = FakeHandle("good", second)
    val group = HookGroup(fakeXposed(mutableListOf()), listOf(failing.handle, healthy.handle))
    val failures = mutableListOf<Throwable>()

    assertFalse(group.removeUnreplacedOldHooks { failures += it })
    assertEquals(1, failures.size)
    assertEquals(1, failing.unhookCount.get())
    assertEquals(1, healthy.unhookCount.get())
  }

  @Test
  fun lifecycleRecordsLastRetirementFailureReasonsAndClearsOnCommit() {
    val lifecycle = IconRefreshReloadLifecycle(drainTimeoutMillis = 25L, isMainThread = { false })

    // 1. In-flight hook blocks drain
    val hookEntered = CountDownLatch(1)
    val releaseHook = CountDownLatch(1)
    val hookThread = Thread {
      lifecycle.trackHook {
        hookEntered.countDown()
        releaseHook.await(2, TimeUnit.SECONDS)
      }
    }.apply { start() }
    assertTrue(hookEntered.await(2, TimeUnit.SECONDS))

    assertFalse(
      lifecycle.retire(prepare = { true }, await = { true }, commit = {}, rollback = {}),
    )
    assertTrue(
      "Expected activeHooks failure, got ${lifecycle.lastRetirementFailure}",
      lifecycle.lastRetirementFailure?.contains("activeHooks=1") == true,
    )
    releaseHook.countDown()
    hookThread.join(2_000)

    // 2. Prepare rejection records reason
    assertFalse(
      lifecycle.retire(prepare = { false }, await = { true }, commit = {}, rollback = {}),
    )
    assertEquals("prepare rejected", lifecycle.lastRetirementFailure)

    // 3. Await timeout records reason and runs rollback
    val rolledBack = AtomicBoolean(false)
    assertFalse(
      lifecycle.retire(
        prepare = { true },
        await = { false },
        commit = {},
        rollback = { rolledBack.set(true) },
      ),
    )
    assertTrue(rolledBack.get())
    assertEquals("await timed out", lifecycle.lastRetirementFailure)

    // 4. Clean commit clears lastRetirementFailure
    val committed = AtomicBoolean(false)
    assertTrue(
      lifecycle.retire(
        prepare = { true },
        await = { true },
        commit = { committed.set(true) },
        rollback = {},
      ),
    )
    assertTrue(committed.get())
    assertNull(lifecycle.lastRetirementFailure)
    assertTrue(lifecycle.retired)

    // 5. Second retire fails with "already retired"
    assertFalse(
      lifecycle.retire(prepare = { true }, await = { true }, commit = {}, rollback = {}),
    )
    assertEquals("already retired", lifecycle.lastRetirementFailure)
  }

  @Test
  fun retiringIconRefreshThreadsRefusesSelfJoin() {
    val retiring = RetiringIconRefreshThreads()
    val result = AtomicReference<Boolean>()
    val worker = Thread {
      retiring.track(Thread.currentThread())
      result.set(retiring.awaitStopped(System.nanoTime() + TimeUnit.SECONDS.toNanos(1)))
    }
    worker.start()
    worker.join(2_000)
    assertEquals(false, result.get())
    retiring.pruneStopped()
    assertFalse(retiring.hasLiveThreads())
  }

  @Test
  fun lifecycleRecoverClearsRetiringFlagEvenIfResumeValidationThrows() {
    val lifecycle = IconRefreshReloadLifecycle(drainTimeoutMillis = 25L, isMainThread = { false })
    assertFalse(
      lifecycle.retire(
        prepare = { true },
        await = { true },
        commit = { error("commit failed") },
        rollback = {},
        retireValidation = { true },
        resumeValidation = { error("resume failed") },
      ),
    )
    assertFalse(lifecycle.retiring)
    assertFalse(lifecycle.retired)
    // Subsequent retirement attempt is not wedged by stale retiring=true.
    assertTrue(
      lifecycle.retire(
        prepare = { true },
        await = { true },
        commit = {},
        rollback = {},
      ),
    )
    assertTrue(lifecycle.retired)
  }

  @Test
  fun hostHookRegistryAndSystemUiHookRegistryUnhookStaleInheritedHandles() {
    val first = SampleTarget::class.java.getDeclaredMethod("first")
    val second = SampleTarget::class.java.getDeclaredMethod("second")
    val kept = FakeHandle("keihome.host.first.v1", first)
    val stale = FakeHandle("keihome.host.removed.v1", second)
    val hostRegistry = HostHookRegistry(fakeXposed(mutableListOf()), "keihome.host")
    hostRegistry.adopt(listOf(kept.handle, stale.handle))
    hostRegistry.replace(first, "first") { it.proceed() }
    hostRegistry.unhookUnreplaced()
    assertEquals(1, kept.replaceCount.get())
    assertEquals(0, kept.unhookCount.get())
    assertEquals(1, stale.unhookCount.get())

    val owned = FakeHandle("keihome.systemui.valid", first)
    val foreign = FakeHandle("unrelated.legacy", second)
    val sysUiRegistry = SystemUiHookRegistry(
      installHook = { method, id, _ -> FakeHandle(id, method).handle },
    )
    sysUiRegistry.adoptOldHooks(listOf(owned.handle, foreign.handle))
    assertEquals(1, sysUiRegistry.pendingNeutralizationCount())
    assertEquals(0, owned.unhookCount.get())
    assertEquals(1, foreign.unhookCount.get())
  }
}
