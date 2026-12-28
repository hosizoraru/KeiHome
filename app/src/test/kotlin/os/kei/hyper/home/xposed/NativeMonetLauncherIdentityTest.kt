package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.POCO_LAUNCHER_PACKAGE
import os.kei.hyper.home.data.SUPPORTED_LAUNCHER_PACKAGES

class NativeMonetLauncherIdentityTest {
  @Test fun verifiedDefaultLocksCallerAndOtherHomesFollowAuthenticatedChannel() {
    val miui = NativeMonetLauncherIdentity(10, MIUI_HOME_PACKAGE, 1010001)
    val poco = NativeMonetLauncherIdentity(10, POCO_LAUNCHER_PACKAGE, 1010002)
    val installed = listOf(miui, poco).associate { it.packageName to it.uid }
    fun select(home: String?, uid: Int?) =
      NativeMonetLauncherIdentity.select(10, home, uid, poco, installed::get)
    assertEquals(miui, select(miui.packageName, null))
    assertNull(select(miui.packageName, poco.uid))
    assertNull(select(poco.packageName, miui.uid))
    assertEquals(poco, select(poco.packageName, poco.uid))
    assertEquals(miui, select("third.party", miui.uid))
    assertEquals(poco, select("android", null))
    assertNull(select(null, 10002))
    assertNull(NativeMonetLauncherIdentity.select(0, null, null, poco, installed::get))
    assertNull(NativeMonetLauncherIdentity.select(10, null, poco.uid, poco) { null })
  }

  @Test fun procArgumentMustMatchTheVerifiedPackageExactly() {
    for (name in SUPPORTED_LAUNCHER_PACKAGES) {
      fun matches(value: String) = NativeMonetProcessIdentity.matchesCmdline(value.byteInputStream(), name)
      assertTrue(matches("$name\u0000"))
      assertFalse(matches(name))
      assertFalse(matches("$name:safe_mode\u0000"))
      assertFalse(matches("${(SUPPORTED_LAUNCHER_PACKAGES - name).single()}\u0000"))
    }
  }

  @Test fun switchingHomeReversesWhichTrustedCallerIsDormantForThatUser() {
    val cn = MIUI_HOME_PACKAGE
    val global = POCO_LAUNCHER_PACKAGE
    val installed = mapOf(cn to 1012345, global to 1012346)
    for ((home, uid) in installed) {
      val siblingUid = installed.values.single { it != uid }
      assertEquals(home, NativeMonetLauncherIdentity.select(10, home, uid, null, installed::get)?.packageName)
      assertNull(NativeMonetLauncherIdentity.select(10, home, siblingUid, null, installed::get))
      assertNull(NativeMonetLauncherIdentity.select(10, home, uid, null) { null })
    }
  }
}
