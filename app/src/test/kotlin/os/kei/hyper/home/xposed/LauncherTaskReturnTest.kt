package os.kei.hyper.home.xposed

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.POCO_LAUNCHER_PACKAGE

class LauncherTaskReturnTest {
  @Test fun onlyTheTargetSystemHomeQualifiesForRestoration() {
    val target = POCO_LAUNCHER_PACKAGE
    assertTrue(isLauncherHome(target, target, SYSTEM_LAUNCHER_HOME_ACTIVITY, true))
    assertFalse(isLauncherHome(target, target, SYSTEM_LAUNCHER_HOME_ACTIVITY, false))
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
}
