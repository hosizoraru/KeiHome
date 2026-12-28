package os.kei.hyper.home.status

import io.github.libxposed.service.HookedTarget.State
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
    fun visible(miui: Boolean?, poco: Boolean?) = SupportedLaunchers.filterVisibleScopeTargets(declared) {
      when (it) {
        MIUI_HOME_PACKAGE -> miui
        POCO_LAUNCHER_PACKAGE -> poco
        else -> error(it)
      }
    }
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
}
