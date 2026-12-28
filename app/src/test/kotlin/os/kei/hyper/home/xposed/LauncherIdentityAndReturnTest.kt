package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.POCO_LAUNCHER_PACKAGE
import os.kei.hyper.home.data.SUPPORTED_LAUNCHER_PACKAGES

class LauncherIdentityAndReturnTest {
  @Test fun onlyTheTargetTrustedHomeQualifiesForRestoration() {
    val target = POCO_LAUNCHER_PACKAGE
    assertTrue(isLauncherHome(target, target, SYSTEM_LAUNCHER_HOME_ACTIVITY, true))
    assertTrue(isLauncherHome(target, target, SYSTEM_LAUNCHER_HOME_ACTIVITY, trusted = null))
    assertFalse(isLauncherHome(target, target, SYSTEM_LAUNCHER_HOME_ACTIVITY, trusted = false))
    assertFalse(isLauncherHome(target, MIUI_HOME_PACKAGE, SYSTEM_LAUNCHER_HOME_ACTIVITY, true))
    assertFalse(isLauncherHome(target, target, "Settings", true))
  }

  @Test fun gestureHandleUsesVerifiedBarOwnerDuringLauncherTransition() {
    fun hide(top: String, activity: String, verified: Set<String> = setOf(POCO_LAUNCHER_PACKAGE)) =
      shouldHideGestureHandleOnLauncher(true, true, POCO_LAUNCHER_PACKAGE, false, top, activity,
        supportedLaunchers = verified)
    assertTrue(hide(POCO_LAUNCHER_PACKAGE, SYSTEM_LAUNCHER_HOME_ACTIVITY))
    assertFalse(hide(POCO_LAUNCHER_PACKAGE, "Settings"))
    assertTrue(hide(MIUI_HOME_PACKAGE, "Settings"))
    assertFalse(hide(POCO_LAUNCHER_PACKAGE, SYSTEM_LAUNCHER_HOME_ACTIVITY, emptySet()))
  }

  @Test fun gestureTrustDoesNotCarryOverToAnotherUserOrReplacementApk() {
    val key = LauncherTrustKey(MIUI_HOME_PACKAGE, 12345, "/data/app/first/base.apk")
    val cache = mapOf(key to true, key.copy(uid = 1012345) to false)
    assertTrue(cache[key.copy()] == true)
    assertTrue(cache[key.copy(uid = 1012345)] == false)
    assertFalse(cache.containsKey(key.copy(sourceDir = "/data/app/next/base.apk")))
    assertFalse(cache.containsKey(key.copy(packageName = POCO_LAUNCHER_PACKAGE)))
  }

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
