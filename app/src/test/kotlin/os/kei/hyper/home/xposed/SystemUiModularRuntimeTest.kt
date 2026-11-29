package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemUiModularRuntimeTest {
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
