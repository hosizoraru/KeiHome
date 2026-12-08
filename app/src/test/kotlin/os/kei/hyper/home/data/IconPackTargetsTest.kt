package os.kei.hyper.home.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconPackComponent

class IconPackTargetsTest {
  @Test fun normalizesRelativeAndShortValidLauncherClasses() {
    val result = normalizeInstalledTargets(
      launcherActivities = listOf(
        "com.example.one" to ".MainActivity",
        "com.example.two" to "LauncherActivity",
        "android" to "com.android.internal.app.ResolverActivity",
      ),
      systemPackages = listOf("com.example.sys", "com.example.one"),
    )
    assertEquals(0, result.degradedCount)
    assertEquals(0, result.skippedCount)
    assertNull(result.firstSample)
    assertEquals(
      listOf(
        IconPackComponent("com.example.one", "com.example.one.MainActivity"),
        IconPackComponent("com.example.two", "com.example.two.LauncherActivity"),
        IconPackComponent("android", "com.android.internal.app.ResolverActivity"),
        IconPackComponent("com.example.sys"),
      ),
      result.targets,
    )
    result.targets.forEach { target ->
      assertEquals(target, IconPackComponent.parse(target.flattened))
    }
  }

  @Test fun degradesNonStandardClassNamesToPackageLevelWithoutFailingExport() {
    val result = normalizeInstalledTargets(
      launcherActivities = listOf(
        "com.example.app" to "com.example.app.Main-Activity",
        "com.example.num" to "com.example.num.123Main",
        "com.dual.app" to "com.dual.app.Main",
        "com.dual.app" to "com.dual.app.Main-Alias",
      ),
      systemPackages = emptyList(),
    )
    assertEquals(3, result.degradedCount)
    assertEquals(0, result.skippedCount)
    assertEquals("com.example.app/com.example.app.Main-Activity", result.firstSample)
    assertEquals(
      listOf(
        IconPackComponent("com.dual.app", "com.dual.app.Main"),
        IconPackComponent("com.example.app"),
        IconPackComponent("com.example.num"),
      ),
      result.targets,
    )
    assertTrue(result.targets.none { it == IconPackComponent("com.dual.app") })
    result.targets.forEach { target ->
      assertEquals(target, IconPackComponent.parse(target.flattened))
    }
  }

  @Test fun skipsInvalidPackagesWithoutAffectingValidNeighbors() {
    val result = normalizeInstalledTargets(
      launcherActivities = listOf(
        "com.360.invalid" to "com.360.invalid.Main",
        "singleword" to "singleword.Main",
        "com.valid.keep" to "com.valid.keep.Entry",
      ),
      systemPackages = listOf("com.sys-bad.app", "com.sys.good"),
    )
    assertEquals(0, result.degradedCount)
    assertEquals(3, result.skippedCount)
    assertEquals("com.360.invalid/com.360.invalid.Main", result.firstSample)
    assertEquals(
      listOf(
        IconPackComponent("com.valid.keep", "com.valid.keep.Entry"),
        IconPackComponent("com.sys.good"),
      ),
      result.targets,
    )
    result.targets.forEach { target ->
      assertEquals(target, IconPackComponent.parse(target.flattened))
    }
  }
}
