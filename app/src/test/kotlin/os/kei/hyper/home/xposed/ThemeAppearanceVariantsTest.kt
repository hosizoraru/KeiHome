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
}
