package os.kei.hyper.home.xposed

import android.os.DeadObjectException
import android.os.IBinder
import android.os.IInterface
import io.github.libxposed.api.XposedInterface
import java.io.IOException
import java.lang.reflect.Executable
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe

class ThemeImportBridgeTest {
  private fun fakeBinder(
    descriptor: String? = ThemeIconImportRuntime.PC_DESCRIPTOR,
    alive: Boolean = true,
    readDescriptor: () -> String? = { descriptor },
  ): IBinder = Proxy.newProxyInstance(
    IBinder::class.java.classLoader,
    arrayOf(IBinder::class.java),
  ) { proxy, method, args ->
    when (method.name) {
      "isBinderAlive" -> alive
      "getInterfaceDescriptor" -> readDescriptor()
      "equals" -> proxy === args?.firstOrNull()
      "hashCode" -> System.identityHashCode(proxy)
      "toString" -> "FakeBinder($descriptor,alive=$alive)"
      else -> null
    }
  } as IBinder

  private fun fakeInterface(binder: IBinder): IInterface = IInterface { binder }

  private open class BaseService(
    @Suppress("unused") private val inheritedBinder: IBinder?,
  )

  private class DirectService(
    @Suppress("unused") private val pc: IBinder?,
  )

  private class SubService(
    inherited: IBinder?,
    @Suppress("unused") private val alias: IInterface? = null,
  ) : BaseService(inherited)

  private class InterfaceFieldService(
    @Suppress("unused") private val stub: IInterface,
  )

  private class AmbiguousService(
    @Suppress("unused") private val first: IBinder,
    @Suppress("unused") private val second: IBinder,
  )

  @Test fun resolveNativePcBinderFindsDirectInheritedAndInterfaceTypedBinders() {
    val live = fakeBinder()
    assertSame(live, resolveNativePcBinder(DirectService(live)))
    assertSame(live, resolveNativePcBinder(SubService(live)))
    assertSame(live, resolveNativePcBinder(InterfaceFieldService(fakeInterface(live))))
    // Duplicate alias pointing to the exact same IBinder instance is deduplicated cleanly.
    assertSame(live, resolveNativePcBinder(SubService(live, fakeInterface(live))))
  }

  @Test fun resolveNativePcBinderFailsClosedOnMissingDeadWrongOrAmbiguousBinders() {
    assertThrows(IllegalStateException::class.java) {
      resolveNativePcBinder(DirectService(null))
    }
    assertThrows(IllegalStateException::class.java) {
      resolveNativePcBinder(DirectService(fakeBinder(alive = false)))
    }
    assertThrows(IllegalStateException::class.java) {
      resolveNativePcBinder(DirectService(fakeBinder(descriptor = "other.Descriptor")))
    }
    assertThrows(IllegalStateException::class.java) {
      resolveNativePcBinder(AmbiguousService(fakeBinder(), fakeBinder()))
    }
  }

  @Test fun verifyPcBinderTreatsDeadBinderAsRetryableWithoutReadingDescriptor() {
    val binder = fakeBinder(alive = false) { error("Unexpected descriptor read") }
    val failure = assertThrows(ThemePcBridge.UnsupportedContract::class.java) {
      ThemePcBridge.verifyPcBinder(binder)
    }
    assertTrue(failure.retryable)
    assertEquals("Themes import bridge died", failure.message)
  }

  @Test fun verifyPcBinderTreatsDeathDuringDescriptorReadAsRetryable() {
    // The mockable Android jar throws from the exception constructor.
    val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
    val dead = unsafe.allocateInstance(DeadObjectException::class.java) as DeadObjectException
    val binder = fakeBinder { throw dead }
    val failure = assertThrows(ThemePcBridge.UnsupportedContract::class.java) {
      ThemePcBridge.verifyPcBinder(binder)
    }
    assertTrue(failure.retryable)
    assertEquals("Themes import bridge died", failure.message)
  }

  @Test fun verifyPcBinderTreatsEmptyDescriptorAfterBinderDeathAsRetryable() {
    var alive = true
    val binder = Proxy.newProxyInstance(
      IBinder::class.java.classLoader,
      arrayOf(IBinder::class.java),
    ) { proxy, method, args ->
      when (method.name) {
        "isBinderAlive" -> alive
        "getInterfaceDescriptor" -> { alive = false; "" }
        "equals" -> proxy === args?.firstOrNull()
        "hashCode" -> System.identityHashCode(proxy)
        else -> null
      }
    } as IBinder
    val failure = assertThrows(ThemePcBridge.UnsupportedContract::class.java) {
      ThemePcBridge.verifyPcBinder(binder)
    }
    assertTrue(failure.retryable)
    assertEquals("Themes import bridge died", failure.message)
  }

  @Test fun verifyPcBinderTreatsLiveWrongDescriptorAsNonRetryable() {
    val failure = assertThrows(ThemePcBridge.UnsupportedContract::class.java) {
      ThemePcBridge.verifyPcBinder(fakeBinder(descriptor = "other.Descriptor"))
    }
    assertFalse(failure.retryable)
    assertEquals("Native PC importer ABI mismatch", failure.message)
  }

  @Test fun bindWithRetryRetriesTransientPreActionFailuresAndStopsOnNonRetryable() {
    val pauses = mutableListOf<Long>()
    var attempts = 0
    val recovered = ThemePcBridge.bindWithRetry(
      delaysMs = longArrayOf(250L, 500L),
      pause = { pauses += it },
      shouldRetry = { it is ThemePcBridge.UnsupportedContract && it.retryable },
    ) {
      attempts++
      if (attempts < 3) throw ThemePcBridge.UnsupportedContract("retired", retryable = true)
      "ok"
    }
    assertEquals("ok", recovered)
    assertEquals(3, attempts)
    assertEquals(listOf(250L, 500L), pauses)

    // Non-retryable diagnostic contract failure fails immediately without sleeping.
    pauses.clear()
    attempts = 0
    assertThrows(ThemePcBridge.UnsupportedContract::class.java) {
      ThemePcBridge.bindWithRetry(
        delaysMs = longArrayOf(250L, 500L),
        pause = { pauses += it },
        shouldRetry = { it is ThemePcBridge.UnsupportedContract && it.retryable },
      ) {
        attempts++
        throw ThemePcBridge.UnsupportedContract("Themes profile unavailable", retryable = false)
      }
    }
    assertEquals(1, attempts)
    assertTrue(pauses.isEmpty())
  }

  @Test fun bindWithRetryNeverRetriesAfterActionBeginsOrOnInterrupt() {
    val pauses = mutableListOf<Long>()
    var actionCalls = 0
    var enteredAction = false
    assertThrows(ThemePcBridge.UnsupportedContract::class.java) {
      ThemePcBridge.bindWithRetry(
        delaysMs = longArrayOf(250L, 500L),
        pause = { pauses += it },
        shouldRetry = { !enteredAction && it is ThemePcBridge.UnsupportedContract && it.retryable },
      ) {
        enteredAction = true
        actionCalls++
        throw ThemePcBridge.UnsupportedContract("Themes import bridge retired", retryable = true)
      }
    }
    assertEquals(1, actionCalls)
    assertTrue(pauses.isEmpty())

    assertThrows(InterruptedException::class.java) {
      ThemePcBridge.bindWithRetry(
        delaysMs = longArrayOf(250L),
        pause = { pauses += it },
        shouldRetry = { true },
      ) {
        throw InterruptedException("cancelled")
      }
    }
    assertTrue(pauses.isEmpty())
  }

  @Test fun formatImportFailureMessageAvoidsObfuscatedInternalClassNames() {
    assertEquals(
      "UnsupportedContract: Themes import bridge returned null",
      NativeIconPackManager.formatImportFailureMessage(
        ThemePcBridge.UnsupportedContract("Themes import bridge returned null"),
      ),
    )
    assertEquals(
      "InvalidArchive: Missing icons module",
      NativeIconPackManager.formatImportFailureMessage(
        NativeIconPackManager.InvalidArchive("Missing icons module"),
      ),
    )
    assertEquals(
      "IOException: disk full",
      NativeIconPackManager.formatImportFailureMessage(IOException("disk full")),
    )
    class PrivateInternalFailure : Exception("line1\nline2")
    assertEquals(
      "ImportError: line1 line2",
      NativeIconPackManager.formatImportFailureMessage(PrivateInternalFailure()),
    )
    assertEquals(
      "ProfileError: line1 line2",
      ThemeBridgeDispatcher.formatFailure(PrivateInternalFailure(), "ProfileError"),
    )
  }

  @Test fun diagnosticAndNullBindingMessagesCarryThemesVersion() {
    val nullMsg = ThemePcBridge.nullBindingMessage("11.6.0.0/11600")
    assertTrue(nullMsg.contains("11.6.0.0/11600"))
    assertTrue(nullMsg.contains("conflicting Themes Xposed modules"))
    assertEquals(
      "Themes import bridge unavailable (Themes 11.7.0.0/11700): Themes profile unavailable: detailReady",
      ThemePcBridge.formatBridgeDiagnostic("11.7.0.0/11700", "Themes profile unavailable: detailReady"),
    )
    val nonRetryable = ThemePcBridge.UnsupportedContract("profile failed", retryable = false)
    assertFalse(shouldRetryAppearanceSyncFailure(nonRetryable, retries = 0, maxRetries = 3))
  }

  private class HookSample {
    fun onBind() = Unit
  }

  @Test fun hookGroupForwardsPriorityHighestToHookBuilder() {
    val recordedPriorities = mutableListOf<Int?>()
    val xposed = Proxy.newProxyInstance(
      XposedInterface::class.java.classLoader,
      arrayOf(XposedInterface::class.java),
    ) { _, method, args ->
      if (method.name == "hook") {
        val target = args[0] as Executable
        var id = ""
        var priority: Int? = null
        Proxy.newProxyInstance(
          XposedInterface.HookBuilder::class.java.classLoader,
          arrayOf(XposedInterface.HookBuilder::class.java),
        ) { builderProxy, builderMethod, builderArgs ->
          when (builderMethod.name) {
            "setId" -> { id = builderArgs[0] as String; builderProxy }
            "setPriority" -> { priority = builderArgs[0] as Int; builderProxy }
            "intercept" -> {
              recordedPriorities += priority
              Proxy.newProxyInstance(
                XposedInterface.HookHandle::class.java.classLoader,
                arrayOf(XposedInterface.HookHandle::class.java),
              ) { _, handleMethod, _ ->
                when (handleMethod.name) {
                  "getId" -> id
                  "getExecutable" -> target
                  else -> null
                }
              }
            }
            else -> builderProxy
          }
        }
      } else null
    } as XposedInterface

    val target = HookSample::class.java.getDeclaredMethod("onBind")
    val group = HookGroup(xposed, emptyList())
    group.installOrReplace(
      id = ThemeIconImportRuntime.HOOK_ID,
      executable = target,
      hooker = XposedInterface.Hooker { it.proceed() },
      priority = XposedInterface.PRIORITY_HIGHEST,
    )
    assertEquals(listOf(XposedInterface.PRIORITY_HIGHEST), recordedPriorities)
  }

  @Test fun activeThemeIdentityCacheAvoidsRepeatedThemesQueriesUntilArchiveOrGenerationChanges() {
    val active = java.io.File.createTempFile("keihome-theme-identity-", ".zip").apply {
      deleteOnExit()
      writeBytes(byteArrayOf(0x50, 0x4B, 0x05, 0x06))
    }
    var now = 0L
    val cache = ActiveThemeIdentityCache(ActiveIconTheme(activeIcons = active)) { now }
    var lookups = 0
    val first = NativeIconPackManager.Identity("Apple", "local-1", default = false, hash = "h1")
    val second = NativeIconPackManager.Identity("Apple 2", "local-2", default = false, hash = "h2")

    assertEquals(first, cache.resolve(userId = 0, generation = 1L) { lookups++; first })
    assertEquals(first, cache.resolve(userId = 0, generation = 1L) { lookups++; second })
    assertEquals(1, lookups)

    // Generation bump invalidates cache even if the archive stamp is unchanged.
    assertEquals(second, cache.resolve(userId = 0, generation = 2L) { lookups++; second })
    assertEquals(2, lookups)

    // Changing the active archive bytes/size invalidates cache for the same generation.
    active.writeBytes(byteArrayOf(0x50, 0x4B, 0x05, 0x06, 0x00, 0x00))
    assertEquals(first, cache.resolve(userId = 0, generation = 2L) { lookups++; first })
    assertEquals(3, lookups)

    // Missing is a distinct cache key. Failed lookups cool down before retrying.
    assertTrue(active.delete())
    assertEquals(null, cache.resolve(userId = 0, generation = 2L) { lookups++; null })
    assertEquals(null, cache.resolve(0, 2L) { error("cooldown") })
    assertEquals(4, lookups)
    now += 15_000L
    val default = first.copy(default = true)
    assertEquals(default, cache.resolve(0, 2L) { default })
    assertEquals(default, cache.resolve(0, 2L) { error("missing stamp cache") })
    assertEquals(default, cache.peek(0, 2L))
    assertEquals(null, cache.peek(1, 2L))
    assertEquals(null, cache.peek(0, 3L))
  }

  @Test fun appearancePrimaryResolverCoolsDownUnavailableAndClearResetsSameStampCache() {
    val active = java.io.File.createTempFile("keihome-appearance-resolver-", ".zip").apply {
      deleteOnExit()
      writeBytes(byteArrayOf(0x50, 0x4B, 0x05, 0x06))
    }
    var hasVariants = true
    var now = 0L
    val resolver = AppearancePrimaryResolver(
      iconTheme = ActiveIconTheme(activeIcons = active),
      hasAppearanceVariants = { hasVariants },
      now = { now },
    )
    var lookups = 0
    val known = ThemeAppearanceVariants.ActiveAppearanceStatus(
      mode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.LIGHT,
      primarySha256 = "a".repeat(64),
      primaryNightCount = 5,
      appliedAtMillis = 1_700_000_000_000L,
    )

    // A failure is temporary and never substitutes for a known appearance.
    assertEquals(null, resolver.resolveStatus { lookups++; NativeIconPackManager.AppearancePrimaryQueryResult.Unavailable })
    now += 14_999L
    assertEquals(null, resolver.resolveStatus { error("cooldown") })
    now++
    assertEquals(known, resolver.resolveStatus { lookups++; NativeIconPackManager.AppearancePrimaryQueryResult.Known(known) })
    assertEquals(2, lookups)

    // Known is cached while stamp is unchanged.
    assertEquals(known, resolver.resolveStatus { lookups++; NativeIconPackManager.AppearancePrimaryQueryResult.Unavailable })
    assertEquals(2, lookups)

    // No registered appearance variants bypasses bridge lookups and clears cached state.
    hasVariants = false
    assertEquals(null, resolver.resolveStatus { lookups++; NativeIconPackManager.AppearancePrimaryQueryResult.Known(known) })
    assertEquals(2, lookups)
    hasVariants = true

    // Fresh lookup succeeds after re-enabling or clear() resets cache on same stamp.
    assertEquals(known, resolver.resolveStatus { lookups++; NativeIconPackManager.AppearancePrimaryQueryResult.Known(known) })
    assertEquals(3, lookups)
    resolver.clear()
    val updated = known.copy(mode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.DARK)
    assertEquals(updated, resolver.resolveStatus { lookups++; NativeIconPackManager.AppearancePrimaryQueryResult.Known(updated) })
    assertEquals(4, lookups)
    assertEquals(known, resolver.resolveStatus(1, 2) { NativeIconPackManager.AppearancePrimaryQueryResult.Known(known) })
    assertEquals(known, resolver.peek(1, 2))
    assertEquals(null, resolver.peek(0, 2))
    assertEquals(null, resolver.peek(1, 3))
    assertTrue(active.delete())
    assertEquals(null, resolver.peek(1, 2))
    assertEquals(null, resolver.resolveStatus(1, 2) { error("missing archive must not query Themes") })
  }

  @Test fun aPresentPcServiceAlwaysLocksTheCnFamily() {
    val pc = ThemeIconImportRuntime.SERVICE_CLASS
    val global = ThemeImportProfile.bridgeServiceClassName(ThemeImportFamily.GLOBAL)
    fun resolve(cn: Boolean?, detail: Boolean, enabled: Boolean = true, permission: String? = null) =
      ThemePcBridge.selectBridgeService({ check(cn == null); detail }) { name ->
        if (name == pc) cn?.let { ThemePcBridge.ServiceCapability(it, null) }
        else {
          check(cn == null && !detail && name == global)
          ThemePcBridge.ServiceCapability(enabled, permission)
        }
      }
    assertEquals(pc, resolve(true, true))
    assertThrows(ThemePcBridge.UnsupportedContract::class.java) { resolve(false, true) }
    assertThrows(ThemePcBridge.UnsupportedContract::class.java) { resolve(null, true) }
    assertEquals(global, resolve(null, false))
    assertThrows(ThemePcBridge.UnsupportedContract::class.java) { resolve(null, false, false) }
    assertThrows(ThemePcBridge.UnsupportedContract::class.java) { resolve(null, false, permission = "private") }
  }
}
