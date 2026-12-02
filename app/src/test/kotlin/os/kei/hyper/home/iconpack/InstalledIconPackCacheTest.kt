package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class InstalledIconPackCacheTest {
  private val cache = InstalledIconPackCache<String>()
  private val version = InstalledPackageVersion("example.app", 1, 10)

  @Test fun absenceSurvivesConfigurationChangesUntilThePackageChanges() {
    assertNull(cache.getOrLoad(version, "day") { null })
    assertNull(cache.getOrLoad(version, "night") { error("Unexpected rescan") })
    val upgraded = version.copy(version = 2)
    assertEquals("upgrade", cache.getOrLoad(upgraded, "night") { "upgrade" })
    val updated = version.copy(packageName = "reinstalled")
    assertNull(cache.getOrLoad(updated, "day") { null })
    assertEquals("pack", cache.getOrLoad(updated.copy(updated = 11), "night") { "pack" })
    assertEquals("other", cache.getOrLoad(version.copy(packageName = "other"), "day") { "other" })
  }

  @Test fun positiveEntriesFollowConfigurationAndPruningClearsBothKinds() {
    val other = version.copy(packageName = "other")
    assertEquals("day", cache.getOrLoad(version, "day") { "day" })
    assertEquals("day", cache.getOrLoad(version, "day") { error("Unexpected rescan") })
    assertEquals("night", cache.getOrLoad(version, "night") { "night" })
    assertNull(cache.getOrLoad(other, "day") { null })
    cache.retainPackages(setOf(other.packageName))
    assertEquals("fresh", cache.getOrLoad(version, "night") { "fresh" })
    assertNull(cache.getOrLoad(other, "night") { error("Unexpected rescan") })
    cache.retainPackages(emptySet())
    assertEquals("new", cache.getOrLoad(other, "night") { "new" })
  }

  @Test fun scanFailureCanBeRetried() {
    assertThrows(IllegalStateException::class.java) { cache.getOrLoad(version, "day") { error("Read failed") } }
    assertEquals("pack", cache.getOrLoad(version, "day") { "pack" })
  }
}
