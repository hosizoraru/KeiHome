package os.kei.hyper.home.xposed

import java.io.File
import java.nio.file.Files
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeAppearanceVariantsTest {
  private fun digests(seed: Char) = ConvertedIconArchive.Digests("$seed".repeat(40), "$seed".repeat(64))

  private fun record(seed: Char) = ThemeAppearanceVariants.Record("pack-$seed", digests(seed),
    "/data/themes/$seed", digests(seed + 1), digests(seed + 2), paletteFlattened = false)

  private val first = record('a')
  private val second = record('d')
  private val third = record('g')

  @Test fun keepsTheNewestRecordsWhenNoneIsApplied() {
    assertEquals(
      listOf(second, third),
      ThemeAppearanceVariants.retain(listOf(first, second), null, third, maxRecords = 2),
    )
  }

  @Test fun anAppliedOlderImportOutlivesNewerOnes() {
    // Pack one is applied; packs two and three were only imported.
    val afterSecond = ThemeAppearanceVariants.retain(listOf(first), first, second, maxRecords = 2)
    assertEquals(listOf(first, second), afterSecond)
    assertEquals(
      listOf(first, third),
      ThemeAppearanceVariants.retain(afterSecond, first, third, maxRecords = 2),
    )
  }

  @Test fun defaultCapacityRetainsSixRecordsWithAppliedPinned() {
    val r4 = record('j')
    val r5 = record('m')
    val r6 = record('p')
    val r7 = record('s')
    val retained = ThemeAppearanceVariants.retain(listOf(first, second, third, r4, r5, r6), first, r7)
    assertEquals(listOf(third, r4, r5, r6, first, r7), retained)
  }

  @Test fun reimportReplacesTheEarlierRecordOfTheSamePrimary() {
    val refreshed = first.copy(localId = "pack-a-again")
    assertEquals(listOf(second, refreshed), ThemeAppearanceVariants.retain(listOf(first, second), first, refreshed))
  }

  @Test fun compatibleThemeContextAcceptsMatchingProcessCategoriesWithoutRelabel() {
    val base = "u:object_r:theme_data_file:s0"
    val categorized = "u:object_r:theme_data_file:s0:c512,c768"
    val themeProcess = "u:r:theme:s0:c512,c768"

    assertTrue(ThemeAppearanceVariants.isCompatibleThemeContext(base, base, themeProcess))
    assertTrue(ThemeAppearanceVariants.isCompatibleThemeContext(categorized, categorized, themeProcess))
    assertTrue(ThemeAppearanceVariants.isCompatibleThemeContext(categorized, base, themeProcess))
    assertTrue(ThemeAppearanceVariants.isCompatibleThemeContext(categorized, base, null))

    assertFalse(ThemeAppearanceVariants.isCompatibleThemeContext(null, base, themeProcess))
    assertFalse(ThemeAppearanceVariants.isCompatibleThemeContext("u:object_r:theme_data_file:s0:c100,c200", base, themeProcess))
    assertFalse(ThemeAppearanceVariants.isCompatibleThemeContext(categorized, base, "u:r:theme:s0"))
    assertFalse(ThemeAppearanceVariants.isCompatibleThemeContext("u:object_r:app_data_file:s0:c512,c768", base, themeProcess))
    assertFalse(ThemeAppearanceVariants.isCompatibleThemeContext("u:object_r:fuse:s0", base, themeProcess))
    assertFalse(ThemeAppearanceVariants.isCompatibleThemeContext(base, categorized, themeProcess))
  }

  @Test fun sweepRemovesLegacyThemeDirStagedCopiesWhilePreservingStagingDirCopies() {
    val root = Files.createTempDirectory("keihome-sweep-test-").toFile()
    try {
      val legacyTheme = File(root, "theme").apply { mkdirs() }
      val staging = File(root, "theme_magic").apply { mkdirs() }
      val store = File(root, "store").apply { mkdirs() }
      val shaDir = File(store, "a".repeat(64)).apply { mkdirs() }

      val activeIcons = File(legacyTheme, "icons").apply { writeText("active") }
      val legacyDark = File(legacyTheme, ".keihome-appearance-dark.icons").apply { writeText("old-dark") }
      val legacyPreview = File(legacyTheme, ".keihome-appearance-preview-123.tmp").apply { writeText("old-preview") }
      val legacyNestedTmp = File(legacyTheme, "..keihome-appearance-123.tmp").apply { writeText("old-tmp") }
      val stagedDark = File(staging, ".keihome-appearance-dark.icons").apply { writeText("current-dark") }
      val stagedTmp = File(staging, ".keihome-appearance-123.tmp").apply { writeText("leftover-tmp") }
      val now = System.currentTimeMillis()
      val freshPreview = File(staging, ".keihome-appearance-preview-fresh.tmp").apply {
        writeText("fresh-preview")
        assertTrue(setLastModified(now - 59_000L))
      }
      val stalePreview = File(staging, ".keihome-appearance-preview-stale.tmp").apply {
        writeText("stale-preview")
        assertTrue(setLastModified(now - 61_000L))
      }
      val storeLight = File(shaDir, "light.icons").apply { writeText("light") }
      val storeTmp = File(shaDir, ".light.icons.tmp").apply { writeText("store-tmp") }

      ThemeAppearanceVariants.sweepLegacyAndTemporaries(staging, legacyTheme, store, nowMs = now)

      assertTrue(activeIcons.exists())
      assertFalse(legacyDark.exists())
      assertFalse(legacyPreview.exists())
      assertFalse(legacyNestedTmp.exists())
      assertTrue(stagedDark.exists())
      assertFalse(stagedTmp.exists())
      assertTrue(freshPreview.exists())
      assertFalse(stalePreview.exists())
      assertTrue(storeLight.exists())
      assertFalse(storeTmp.exists())
    } finally {
      root.deleteRecursively()
    }
  }

  @Test fun legacySystemCleanupRemovesStaleThemeDirArtifactsAndRespectsPendingReconcile() {
    val root = Files.createTempDirectory("keihome-legacy-cleanup-").toFile()
    try {
      val themeDir = File(root, "theme").apply { mkdirs() }
      val legacyImport = File(themeDir, ".keihome-import").apply { mkdirs() }
      val staleUuid = File(legacyImport, UUID.randomUUID().toString()).apply { mkdirs() }
      val protectedUuid = File(legacyImport, UUID.randomUUID().toString()).apply { mkdirs() }

      val activeIcons = File(themeDir, "icons").apply { writeText("active") }
      val legacyLight = File(themeDir, ".keihome-appearance-light.icons").apply { writeText("legacy-light") }
      val staleMtz = File(staleUuid, "icons.mtz").apply { writeText("stale-mtz") }
      val staleConverted = File(staleUuid, "keihome-converted-123.icons").apply { writeText("stale-conv") }
      val protectedMtz = File(protectedUuid, "icons.mtz").apply { writeText("pending-mtz") }

      val removedFirst = NativeIconPackManager.cleanupLegacyThemeDirectoryArtifacts(
        themeDir = themeDir,
        legacyImportDir = legacyImport,
        protectedStageDirs = setOf(protectedUuid),
        isRegularFile = { Files.isRegularFile(it.toPath()) && !Files.isSymbolicLink(it.toPath()) },
        isOwnedDirectory = { Files.isDirectory(it.toPath()) && !Files.isSymbolicLink(it.toPath()) },
        isOwnedRegularFile = { Files.isRegularFile(it.toPath()) && !Files.isSymbolicLink(it.toPath()) },
      )
      assertEquals(4, removedFirst) // legacyLight, staleMtz, staleConverted, staleUuid
      assertTrue(activeIcons.exists())
      assertFalse(legacyLight.exists())
      assertFalse(staleUuid.exists())
      assertTrue(protectedMtz.exists())
      assertTrue(legacyImport.exists())

      // Once no longer pending, the remaining legacy UUID dir and .keihome-import itself are removed.
      val removedSecond = NativeIconPackManager.cleanupLegacyThemeDirectoryArtifacts(
        themeDir = themeDir,
        legacyImportDir = legacyImport,
        protectedStageDirs = emptySet(),
        isRegularFile = { Files.isRegularFile(it.toPath()) && !Files.isSymbolicLink(it.toPath()) },
        isOwnedDirectory = { Files.isDirectory(it.toPath()) && !Files.isSymbolicLink(it.toPath()) },
        isOwnedRegularFile = { Files.isRegularFile(it.toPath()) && !Files.isSymbolicLink(it.toPath()) },
      )
      assertEquals(3, removedSecond) // protectedMtz, protectedUuid, legacyImport
      assertFalse(legacyImport.exists())
      assertTrue(activeIcons.exists())
    } finally {
      root.deleteRecursively()
    }
  }

  @Test fun nightCountFallsBackToLightCopyInDarkModeWhenPrimaryUnreadableAndNeverCachesDarkIcons() {
    val root = Files.createTempDirectory("night-count-fallback").toFile()
    try {
      val primary = File(root, "primary.mrc")
      val light = File(root, "light.icons").apply { writeText("light") }
      val activeDark = File(root, "dark.icons").apply { writeText("dark") }

      val fromLight = ThemeAppearanceVariants.resolvePrimaryNightCount(
        primaryFile = null,
        lightCopy = light,
        mode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.DARK,
        active = activeDark,
        countArchive = { file -> if (file == light) 515 else 30 },
      )
      assertEquals(515, fromLight)

      // When both primary and lightCopy are absent in DARK mode, never return active dark.icons count.
      val darkWithoutLight = ThemeAppearanceVariants.resolvePrimaryNightCount(
        primaryFile = primary,
        lightCopy = null,
        mode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.DARK,
        active = activeDark,
        countArchive = { file -> if (file == primary) null else 30 },
      )
      assertEquals(-1, darkWithoutLight)
    } finally {
      root.deleteRecursively()
    }
  }

  @Test fun appearanceSyncFlagsEveryStructuralPrimaryTransitionAndExcludesLightDarkSwaps() {
    for (structuralStatus in listOf(
      "applied dark ${ThemeAppearanceVariants.FROM_PRIMARY}",
      "applied light ${ThemeAppearanceVariants.FROM_PRIMARY}",
      "applied dark ${ThemeAppearanceVariants.STRUCTURAL_CHANGE}",
      "applied light ${ThemeAppearanceVariants.STRUCTURAL_CHANGE}",
      "applied primary ${ThemeAppearanceVariants.STRUCTURAL_CHANGE}",
      "applied primary",
      "applied primary; unregistered",
    )) {
      val sync = NativeIconPackManager.AppearanceSync(structuralStatus, null)
      assertTrue("Expected replaced for '$structuralStatus'", sync.replaced)
      assertTrue("Expected structural for '$structuralStatus'", sync.structural)
    }
    for (ordinaryStatus in listOf("applied dark", "applied light", "applied dark; staging failed: IOException")) {
      val sync = NativeIconPackManager.AppearanceSync(ordinaryStatus, null)
      assertTrue("Expected replaced for '$ordinaryStatus'", sync.replaced)
      assertFalse("Expected non-structural for '$ordinaryStatus'", sync.structural)
    }
    for (nonReplacedStatus in listOf("unchanged dark", "unmanaged", "theme-changed", "missing dark")) {
      val sync = NativeIconPackManager.AppearanceSync(nonReplacedStatus, null)
      assertFalse("Expected not replaced for '$nonReplacedStatus'", sync.replaced)
      assertFalse("Expected non-structural for '$nonReplacedStatus'", sync.structural)
    }
  }

  private val active = AppearanceFileKey(1, 10, 100, 1_000)
  private val staged = AppearanceFileKey(1, 11, 90, 2_000)
  private val stagedPath = "/data/system/theme_magic/.keihome-appearance-dark.icons"
  private val ready = AppearanceFastSwap.State(active, activeNight = false, stagedPath, staged, stagedNight = true)

  private class Disk(val files: MutableMap<String, AppearanceFileKey>) {
    val renames = mutableListOf<Pair<String, String>>()
    fun swap() = AppearanceFastSwap(stat = { files[it] }, rename = { from, to ->
      renames += from to to
      files[to] = requireNotNull(files.remove(from))
    })
  }

  private fun disk() = Disk(mutableMapOf(AppearanceFastSwap.ACTIVE to active, stagedPath to staged))

  @Test fun renamesTheVerifiedStagedCopyOnceForTheMatchingTransition() {
    val disk = disk()
    val swap = disk.swap()
    swap.publish(ready)
    assertTrue(swap.beforeNightChange(night = true))
    assertEquals(listOf(stagedPath to AppearanceFastSwap.ACTIVE), disk.renames)
    assertEquals(staged, disk.files[AppearanceFastSwap.ACTIVE])
    // The staged copy is consumed; a quick second transition waits for the worker.
    assertFalse(swap.beforeNightChange(night = false))
    assertFalse(swap.beforeNightChange(night = true))
    assertEquals(1, disk.renames.size)
  }

  @Test fun ignoresTransitionsTheStagedCopyDoesNotServe() {
    val disk = disk()
    val swap = disk.swap()
    swap.publish(ready)
    assertFalse(swap.beforeNightChange(night = false))
    assertTrue(disk.renames.isEmpty())
    // A mismatched request does not consume the prepared copy.
    assertTrue(swap.beforeNightChange(night = true))
  }

  @Test fun leavesForeignOrChangedFilesAlone() {
    for (change in listOf<(MutableMap<String, AppearanceFileKey>) -> Unit>(
      { it[AppearanceFastSwap.ACTIVE] = active.copy(modifiedNanos = 5_000) }, // Themes applied another archive.
      { it[stagedPath] = staged.copy(size = 91) },                            // Staged bytes changed.
      { it.remove(stagedPath) },                                              // Staged copy removed.
      { it.remove(AppearanceFastSwap.ACTIVE) },
    )) {
      val disk = disk()
      change(disk.files)
      val swap = disk.swap()
      swap.publish(ready)
      assertFalse(swap.beforeNightChange(night = true))
      assertTrue(disk.renames.isEmpty())
    }
  }

  @Test fun rejectsUnexpectedStagingPaths() {
    for (path in listOf(
      "/data/system/theme/icons",
      "/data/system/theme/.keihome-appearance-dark.icons",
      "/data/system/theme_magic/.keihome-appearance-primary.icons",
      "/data/system/theme_magic/../theme_magic/.keihome-appearance-dark.icons",
      "/sdcard/.keihome-appearance-dark.icons",
    )) {
      val disk = Disk(mutableMapOf(AppearanceFastSwap.ACTIVE to active, path to staged))
      val swap = disk.swap()
      swap.publish(ready.copy(stagedPath = path))
      assertFalse(swap.beforeNightChange(night = true))
      assertTrue(disk.renames.isEmpty())
    }
    val disk = disk()
    val swap = disk.swap()
    swap.publish(ready.copy(stagedNight = false))
    assertFalse(swap.beforeNightChange(night = false))
    assertFalse(swap.beforeNightChange(night = true))
  }
}
