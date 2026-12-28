package os.kei.hyper.home.status

import io.github.libxposed.service.HookedTarget.State
import io.github.libxposed.service.XposedService
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.POCO_LAUNCHER_PACKAGE
import os.kei.hyper.home.data.SUPPORTED_LAUNCHER_PACKAGES
import os.kei.hyper.home.data.SupportedLaunchers

class SupportedLaunchersTest {
  @Test fun onlyConfirmedAlternativesHideAbsentLaunchers() {
    val declared = listOf("system", MIUI_HOME_PACKAGE, POCO_LAUNCHER_PACKAGE, "other")
    fun visible(miui: Boolean?, poco: Boolean?) = SupportedLaunchers.filterVisibleScopeTargets(declared, {
      when (it) {
        MIUI_HOME_PACKAGE -> miui
        POCO_LAUNCHER_PACKAGE -> poco
        else -> error(it)
      }
    })
    assertEquals(declared - MIUI_HOME_PACKAGE, visible(false, true))
    assertEquals(declared - POCO_LAUNCHER_PACKAGE, visible(true, false))
    assertEquals(declared, visible(true, null))
    assertEquals(declared, visible(null, false))
    assertEquals(declared, visible(false, false))
    assertEquals(declared, visible(true, true))
  }

  @Test fun activeScopeAndJavaPendingRespectBothNativeLaunchers() {
    for (name in SUPPORTED_LAUNCHER_PACKAGES) {
      val snapshot = FrameworkSnapshot("test", 102, true, null, null, grantedScope = setOf(name))
      assertTrue(snapshot.launcherInScope)
      assertTrue(snapshot.copy(activeLauncherPackage = name).launcherInScope)
      assertFalse(snapshot.copy(systemInScope = false).launcherInScope)
      assertFalse(snapshot.copy(activeLauncherPackage = (SUPPORTED_LAUNCHER_PACKAGES - name).single()).launcherInScope)
      assertNull(pendingCoreTarget(name, 42, 1012345, 10, State.STALE, 1, 2))
    }
  }

  @Test fun onlyOneCurrentXiaomiOrPlatformDigestIsTrusted() {
    val xiaomi = "c9009d01ebf9f5d0302bc71b2fe9aa9a47a432bba17308a3111b75d7b2149025".hexToByteArray()
    val platform = ByteArray(32) { it.toByte() }
    assertTrue(SupportedLaunchers.isTrustedSingleSigner(listOf(xiaomi), null))
    assertTrue(SupportedLaunchers.isTrustedSingleSigner(listOf(platform.copyOf()), platform))
    assertFalse(SupportedLaunchers.isTrustedSingleSigner(emptyList(), platform))
    assertFalse(SupportedLaunchers.isTrustedSingleSigner(listOf(xiaomi, platform), platform))
    assertFalse(SupportedLaunchers.isTrustedSingleSigner(listOf(platform), null))
    assertFalse(SupportedLaunchers.isTrustedSingleSigner(listOf(xiaomi.reversedArray()), platform))
  }

  @Test fun trustedDefaultWinsOnDualPreinstallAndGlobalWithSignedCnHome() {
    val cn = MIUI_HOME_PACKAGE
    val global = POCO_LAUNCHER_PACKAGE
    val both = setOf(cn, global)
    assertEquals(cn, SupportedLaunchers.selectActive(cn, both::contains, setOf(cn)))
    assertEquals(cn, SupportedLaunchers.selectActive(cn, both::contains, setOf(global)))
    assertEquals(global, SupportedLaunchers.selectActive(global, both::contains, setOf(cn)))
    for (home in listOf(null, "android", "other.home")) {
      assertEquals(global, SupportedLaunchers.selectActive(home, both::contains, setOf(global)))
      assertEquals(cn, SupportedLaunchers.selectActive(home, both::contains, both))
      assertEquals(cn, SupportedLaunchers.selectActive(home, both::contains))
    }
    assertEquals(global, SupportedLaunchers.selectActive(cn, { it == global }, setOf(cn)))
    assertNull(SupportedLaunchers.selectActive(cn, { if (it == cn) null else true }, setOf(global)))
    assertNull(SupportedLaunchers.selectActive(null, { false }))
  }

  @Test fun activeHomeHidesOnlyItsSiblingAndPreservesDualInstallMetadata() {
    val declared = listOf("system", MIUI_HOME_PACKAGE, POCO_LAUNCHER_PACKAGE)
    val visible = SupportedLaunchers.filterVisibleScopeTargets(declared, { true }, MIUI_HOME_PACKAGE)
    assertEquals(declared.take(2), visible)
    assertEquals(declared, SupportedLaunchers.filterVisibleScopeTargets(declared, { true }, "android"))
    assertEquals(declared, SupportedLaunchers.filterVisibleScopeTargets(declared,
      { if (it == MIUI_HOME_PACKAGE) null else true }, MIUI_HOME_PACKAGE))
    val plan = planStaticScope(visible, visible.toSet(), false, multipleLaunchersInstalled = true) { true }
    assertTrue(plan.multipleLaunchersInstalled)
    assertTrue(plan.missing.isEmpty())
  }

  @Test fun frameworkSnapshotResolvesAndReportsTheSameSingleScopeRead() {
    val ctor = XposedService::class.java.declaredConstructors.single { it.parameterCount == 1 }
    ctor.isAccessible = true
    val iface = ctor.parameterTypes.single()
    var reads = 0
    val proxy = Proxy.newProxyInstance(iface.classLoader, arrayOf(iface)) { _, method, _ ->
      when (method.name) {
        "getScope" -> if (++reads == 1) listOf(POCO_LAUNCHER_PACKAGE) else listOf(MIUI_HOME_PACKAGE)
        "getRunningTargets" -> emptyList<Any>()
        else -> when (method.returnType) {
          Int::class.javaPrimitiveType -> 102
          Long::class.javaPrimitiveType -> 0L
          else -> "test"
        }
      }
    }
    val snapshot = (ctor.newInstance(proxy) as XposedService).readFrameworkSnapshot { scope ->
      SupportedLaunchers.selectActive(null, { true }, scope)
    }
    assertEquals(1, reads)
    assertEquals(setOf(POCO_LAUNCHER_PACKAGE), snapshot.grantedScope)
    assertEquals(POCO_LAUNCHER_PACKAGE, snapshot.activeLauncherPackage)
  }
}
