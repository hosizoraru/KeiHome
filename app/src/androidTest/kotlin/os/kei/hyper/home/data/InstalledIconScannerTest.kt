package os.kei.hyper.home.data

import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import android.os.UserManager
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InstalledIconScannerTest {
  @Test fun overlayIdentityKeepsEffectivePriorityAndLegacyOnlyPaths() {
    val first = "/system/overlay/a.apk"
    val second = "/system/overlay/b.apk"
    val fabricated = "/data/resource-cache/test.frro"
    fun identity(list: String) = IconAssessmentDiskCache.statOverlayResourceDirs(
      object : android.content.pm.ApplicationInfo() {
        override fun dump(pw: android.util.Printer, prefix: String) {
          pw.println("resourceDirs=[$first, $second]")
          pw.println("overlayPaths=[$list]")
        }
      }).map { it.path }
    assertEquals(listOf(fabricated, second, first), identity("$fabricated, $second"))
    assertEquals(listOf(second, fabricated, first), identity("$second, $fabricated"))
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val android = context.packageManager.getApplicationInfo("android", PackageManager.ApplicationInfoFlags.of(0))
    val overlays = IconAssessmentDiskCache.statOverlayResourceDirs(android)
    Log.i("KeiHomeIconInventory", "Framework overlay identity: ${overlays.size} paths, " +
      "${overlays.count { it.path.endsWith(".frro") }} fabricated")
  }

  @Test
  fun includesVisibleLauncherPackagesForCurrentUser() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val expected = context.getSystemService(LauncherApps::class.java)
      .getActivityList(null, Process.myUserHandle()).map { it.componentName.packageName }.toSet()
    val serial = context.getSystemService(UserManager::class.java)
      .getSerialNumberForUser(Process.myUserHandle())
    val capabilities = InstalledIconScanner(context).scan()
    val actual = capabilities.filter { it.userId == serial && it.hasLauncher }.map { it.packageName }.toSet()
    assertTrue("Launcher query should include KeiHome", context.packageName in expected)
    assertEquals("Scanner and visible launcher package inventory differ", expected, actual)
    capabilities.filter {
      it.nightMode == IconCapabilityStatus.DETECTED ||
        it.monochrome == IconCapabilityStatus.DETECTED
    }.forEach {
      Log.i(
        "KeiHomeIconInventory",
        "${it.label} (${it.packageName}) user=${it.userId} " +
          "night=${it.nightMode} monochrome=${it.monochrome}",
      )
    }
  }
}
