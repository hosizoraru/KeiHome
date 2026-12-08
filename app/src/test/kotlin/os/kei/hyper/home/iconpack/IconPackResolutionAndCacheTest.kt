package os.kei.hyper.home.iconpack

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class IconPackResolutionAndCacheTest {
  private val ui = "com.android.providers.downloads.ui"
  private val host = "com.android.providers.downloads"

  @Test fun dataInstalledDownloadUiRequiresBothSystemServiceAndMatchingSigner() {
    assertTrue(SystemIconCompanions.matches(ui, { it == host }, { a, b -> a == ui && b == host }))
    assertFalse(SystemIconCompanions.matches(ui, { true }, { _, _ -> false }))
    assertFalse(SystemIconCompanions.matches(ui, { false }, { _, _ -> error("No trusted host") }))
  }

  @Test fun packagePrefixesAndSimilarUiNamesNeverAdmitUnrelatedApplications() {
    for (name in listOf("com.android.unrelated", "$ui.fake", "com.example.downloads.ui")) {
      assertFalse(SystemIconCompanions.matches(name, { error("No host for $name") },
        { _, _ -> error("No signature query for $name") }))
    }
  }

  private fun pack(key: String) = IconPackDescriptor(key, key, IconPackFormat.INSTALLED_APK,
    IconPackSource.Installed("org.example.builtin", 1, 1), emptyList(), builtinKey = key)

  @Test fun unopenedCatalogLoadsTheRequestedArtworkWithoutSelectingAnotherStyle() = runBlocking {
    val target = pack("coloros-classic-art-on")
    assertSame(target, resolveBuiltinIconPack(target.builtinKey!!, emptyList()) {
      IconPackScanResult(listOf(pack("coloros-classic-art-off"), target))
    })
    assertNull(resolveBuiltinIconPack("missing", emptyList()) { IconPackScanResult(listOf(target)) })
  }

  @Test fun existingSnapshotIsReusedWithoutReadingTheRepositoryAgain() = runBlocking {
    val target = pack("coloros-classic-art-on")
    assertSame(target, resolveBuiltinIconPack(target.builtinKey!!, listOf(target)) {
      error("An already loaded immutable snapshot should be reused")
    })
  }

  @Test fun cancellationIsNotPresentedAsAnUnavailablePack() = runBlocking {
    val cancellation = CancellationException("cancel owned preparation")
    try {
      resolveBuiltinIconPack("coloros-classic-art-on", emptyList()) { throw cancellation }
      fail("Expected cancellation")
    } catch (actual: CancellationException) { assertSame(cancellation, actual) }
  }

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

  private val target = IconPackComponent("com.example.app", "org.shared.Main")
  private fun entry(key: String, component: IconPackComponent? = null, name: String? = null) =
    IconPackEntry(key, component = component, nativeName = name)

  @Test fun exactComponentPrecedesPackageAndNativeAliases() {
    val exact = entry("exact", target)
    val packageEntry = entry("package", IconPackComponent(target.packageName))
    val native = entry("native", name = nativeLauncherActivityName(target))
    assertSame(exact, IconPackEntryIndex(listOf(packageEntry, native, exact)).find(target))
    assertSame(packageEntry, IconPackEntryIndex(listOf(packageEntry, native)).find(target))
  }

  @Test fun qualifiedNativeAliasPrecedesLegacyAndPackageStems() {
    val qualified = entry("qualified", name = nativeLauncherActivityName(target))
    val legacy = entry("legacy", name = target.className)
    val fallback = entry("fallback", name = target.packageName)
    assertSame(qualified, IconPackEntryIndex(listOf(fallback, legacy, qualified)).find(target))
    assertSame(legacy, IconPackEntryIndex(listOf(fallback, legacy)).find(target))
    assertSame(fallback, IconPackEntryIndex(listOf(fallback)).find(target))
  }

  @Test fun neighboringPackagesCannotAcquireAnUnrelatedNativeIcon() {
    assertNull(IconPackEntryIndex(listOf(entry("other", name = "${target.packageName}.beta"))).find(target))
  }

  @Test fun telegramNamesRequireOfficialOrExplicitPackageOwnershipAcrossPacks() {
    for (className in listOf("org.telegram.messenger.DefaultIcon", "org.telegram.ui.LaunchActivity",
      "org.telegram.messenger.PremiumIcon")) {
      val legacy = entry("official", name = className)
      val official = IconPackComponent("org.telegram.messenger", className)
      assertSame(legacy, IconPackEntryIndex(listOf(legacy)).find(official))
      for (packageName in listOf("xyz.nextalone.nnngram", "org.telegram.messenger.fork", "example.client")) {
        val fork = IconPackComponent(packageName, className)
        val owned = entry("own", name = packageName)
        val qualified = entry("qualified", name = "$packageName#$className")
        assertEquals(listOf("$packageName#$className", packageName), nativeLauncherIconNames(fork))
        assertNull(IconPackEntryIndex(listOf(legacy)).find(fork))
        assertSame(owned, IconPackEntryIndex(listOf(legacy, owned)).find(fork))
        assertSame(qualified, IconPackEntryIndex(listOf(legacy, owned, qualified)).find(fork))
      }
    }
  }

  @Test fun dotBoundaryInContestedDetectionIsolatesCollisionsAndPreservesHyperOsPrefixWhenUncontested() {
    val gmail = IconPackComponent("com.google.android.gm", "com.google.android.gms.SharedEntry")
    assertEquals("com.google.android.gms.SharedEntry", nativeLauncherActivityName(gmail))
    assertEquals(listOf("com.google.android.gms.SharedEntry", "com.google.android.gm"),
      nativeLauncherIconNames(gmail))

    val gmailVsGms = ForeignLauncherClasses.contestedForeignClasses(listOf(gmail), setOf("com.google.android.gms"))
    assertTrue("com.google.android.gms.SharedEntry" in gmailVsGms)
    assertEquals("com.google.android.gm#com.google.android.gms.SharedEntry",
      nativeLauncherActivityName(gmail, gmailVsGms))
    assertEquals(listOf("com.google.android.gm#com.google.android.gms.SharedEntry", "com.google.android.gm"),
      nativeLauncherIconNames(gmail, gmailVsGms))

    val chrome = IconPackComponent("com.android.chrome", "com.google.android.apps.chrome.Main")
    val chromeBeta = IconPackComponent("com.chrome.beta", "com.google.android.apps.chrome.Main")
    val uncontested = ForeignLauncherClasses.contestedForeignClasses(listOf(chrome))
    assertTrue(uncontested.isEmpty())
    assertTrue("com.google.android.apps.chrome.Main" in nativeLauncherIconNames(chrome, uncontested))

    val contested = ForeignLauncherClasses.contestedForeignClasses(listOf(chrome, chromeBeta))
    assertTrue("com.google.android.apps.chrome.Main" in contested)
    assertEquals(listOf("com.android.chrome#com.google.android.apps.chrome.Main", "com.android.chrome"),
      nativeLauncherIconNames(chrome, contested))
    assertEquals(listOf("com.chrome.beta#com.google.android.apps.chrome.Main", "com.chrome.beta"),
      nativeLauncherIconNames(chromeBeta, contested))
  }
}
