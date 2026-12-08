package os.kei.hyper.home.ui.main

import java.io.File
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.iconpack.*
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.StoredIconPack

class IconPackCatalogTest {
  private fun installed(id: String, label: String, matches: Int, updated: Long) = IconPackCardData(
    IconPackDescriptor(id, label, IconPackFormat.INSTALLED_APK,
      IconPackSource.Installed("org.example.$id", 1, updated), emptyList()), matches, emptyList())

  private fun imported(id: String, label: String, matches: Int, format: IconPackFormat = IconPackFormat.MIUI_ICONS) =
    IconPackCardData(IconPackDescriptor(id, label, format,
      IconPackSource.Imported(StoredIconPack(id, "$id-theme.zip", 40, format,
        File("unused"), null, 0, null)), emptyList()), matches, emptyList())

  private val alpha = installed("alpha", "Alpha", 3, 10)
  private val current = installed("current", "Current pack", 1, 20)
  private val zero = installed("zero", "Zero", 0, 30)
  private val local = imported("local", "Local matched", 2)
  private val localZero = imported("local-zero", "Local original", 0)
  private val state = IconPacksUiState(packs = listOf(zero, localZero, current, local, alpha))

  private fun rows(section: String = "installed", active: String? = "current", query: String = "",
    order: Int = 0, reverse: Boolean = false, filter: IconPackCatalogFilter = IconPackCatalogFilter()) =
    catalogPackRows(state, section, active, query, order, reverse, filter).map { it.pack.id }

  @Test fun defaultFilterPreservesTheExistingListAndSectionTotals() {
    assertFalse(IconPackCatalogFilter().isActive)
    assertEquals(listOf("current", "alpha", "zero"), rows())
    assertEquals(listOf("local", "local-zero"), rows(section = "imported"))
    assertEquals(3, catalogPackCount(state, "installed"))
    assertEquals(2, catalogPackCount(state, "imported"))
    assertEquals(0, catalogPackCount(state, "home"))
    for (order in 0..3) for (reverse in listOf(false, true)) {
      assertEquals(catalogPackRows(state, "installed", "current", "", order, reverse),
        catalogPackRows(state, "installed", "current", "", order, reverse, IconPackCatalogFilter()))
    }
  }

  @Test fun currentAndOtherUseTheActiveReceiptIdentity() {
    val withReceipt = state.copy(nativeSources = mapOf("loaded" to "current"))
    val active = activeCatalogPackId("loaded", withReceipt)
    assertEquals(listOf("current"), rows(active = active,
      filter = IconPackCatalogFilter(status = IconPackCatalogStatus.CURRENT)))
    assertEquals(listOf("alpha", "zero"), rows(active = active,
      filter = IconPackCatalogFilter(status = IconPackCatalogStatus.OTHER)))
    assertTrue(rows(active = null, filter = IconPackCatalogFilter(status = IconPackCatalogStatus.CURRENT)).isEmpty())
    assertEquals(rows(active = null),
      rows(active = null, filter = IconPackCatalogFilter(status = IconPackCatalogStatus.OTHER)))
    assertTrue(rows(active = "local", filter = IconPackCatalogFilter(status = IconPackCatalogStatus.CURRENT)).isEmpty())
    assertEquals(listOf("local"), rows(section = "imported", active = "local",
      filter = IconPackCatalogFilter(status = IconPackCatalogStatus.CURRENT)))
  }

  @Test fun matchingUsesExistingInstalledAppCoverageInBothSections() {
    assertEquals(listOf("current", "alpha"),
      rows(filter = IconPackCatalogFilter(matches = IconPackCatalogMatches.MATCHED)))
    assertEquals(listOf("zero"),
      rows(filter = IconPackCatalogFilter(matches = IconPackCatalogMatches.UNMATCHED)))
    assertEquals(listOf("local"), rows(section = "imported",
      filter = IconPackCatalogFilter(matches = IconPackCatalogMatches.MATCHED)))
    assertEquals(listOf("local-zero"), rows(section = "imported",
      filter = IconPackCatalogFilter(matches = IconPackCatalogMatches.UNMATCHED)))
  }

  @Test fun bothFiltersIntersectWithSearchInsteadOfForcingTheCurrentPackIntoResults() {
    val otherMatched = IconPackCatalogFilter(IconPackCatalogStatus.OTHER, IconPackCatalogMatches.MATCHED)
    assertEquals(listOf("alpha"), rows(query = "  EXAMPLE.ALPHA ", filter = otherMatched))
    assertTrue(rows(query = "Current", filter = otherMatched).isEmpty())
    assertTrue(rows(filter = otherMatched.copy(status = IconPackCatalogStatus.CURRENT,
      matches = IconPackCatalogMatches.UNMATCHED)).isEmpty())
    assertEquals(listOf("local-zero"), rows(section = "imported", query = "LOCAL-ZERO-THEME",
      filter = IconPackCatalogFilter(matches = IconPackCatalogMatches.UNMATCHED)))
    assertTrue(rows(query = "not-found", filter = IconPackCatalogFilter(status = IconPackCatalogStatus.CURRENT)).isEmpty())
  }

  @Test fun everySortAndReverseKeepsTheCurrentPackFirstAmongSurvivingRows() {
    for (order in 0..3) for (reverse in listOf(false, true)) {
      val actual = rows(order = order, reverse = reverse,
        filter = IconPackCatalogFilter(matches = IconPackCatalogMatches.MATCHED))
      assertEquals("current", actual.first())
      assertEquals(setOf("current", "alpha"), actual.toSet())
    }
    assertEquals(listOf("zero", "alpha"), rows(order = 2,
      filter = IconPackCatalogFilter(status = IconPackCatalogStatus.OTHER)))
    assertEquals(listOf("alpha", "zero"), rows(order = 2, reverse = true,
      filter = IconPackCatalogFilter(status = IconPackCatalogStatus.OTHER)))
  }

  @Test fun resettingOnlyTheFilterRetainsTheCallersQuerySortAndDirection() {
    val filter = IconPackCatalogFilter(IconPackCatalogStatus.CURRENT, IconPackCatalogMatches.UNMATCHED)
    assertTrue(filter.isActive)
    assertTrue(rows(query = "org.example", order = 3, reverse = true, filter = filter).isEmpty())
    assertEquals(listOf("current", "zero", "alpha"),
      rows(query = "org.example", order = 3, reverse = true, filter = IconPackCatalogFilter()))
    assertEquals(3, catalogPackCount(state, "installed"))
  }

  @Test fun filtersKeepApkClassificationAndExcludeBuiltinAndGeneratedSources() {
    val apk = imported("apk", "APK file", 0, IconPackFormat.APK)
    val builtin = local.copy(pack = local.pack.copy(id = "builtin", builtinKey = "builtin"))
    val generated = local.copy(pack = local.pack.copy(id = "generated",
      source = IconPackSource.Generated(File("unused"), "digest", 1)))
    val extras = state.copy(packs = state.packs + listOf(apk, builtin, generated))
    assertEquals(listOf("apk", "zero"), catalogPackRows(extras, "installed", null, "", 0, false,
      IconPackCatalogFilter(matches = IconPackCatalogMatches.UNMATCHED)).map { it.pack.id })
    assertEquals(listOf("local"), catalogPackRows(extras, "imported", null, "", 0, false,
      IconPackCatalogFilter(matches = IconPackCatalogMatches.MATCHED)).map { it.pack.id })
    assertEquals(4, catalogPackCount(extras, "installed"))
    assertEquals(2, catalogPackCount(extras, "imported"))
  }

  @Test fun progressUpdatesNeverTraversePackMappingsAndReplacementSnapshotsRemainVisible() {
    val mappings = object : AbstractList<os.kei.hyper.home.iconpack.IconPackEntry>() {
      override val size: Int get() = 100_000
      override fun get(index: Int): os.kei.hyper.home.iconpack.IconPackEntry =
        error("UI state comparison must not inspect catalog mappings")
    }
    val descriptor = IconPackDescriptor("large", "Large", IconPackFormat.INSTALLED_APK,
      IconPackSource.Installed("org.example.large", 1, 1), mappings)
    val first = IconPackCardData(descriptor, 10, emptyList())
    assertEquals(first, first.copy())
    assertEquals(first.hashCode(), first.copy().hashCode())
    org.junit.Assert.assertNotEquals(first, first.copy(matchedApps = 11))
    org.junit.Assert.assertNotEquals(first, first.copy(pack = descriptor.copy()))
    val old = IconPacksUiState(packs = listOf(first))
    org.junit.Assert.assertNotEquals(old, old.copy(preparing = true))
    org.junit.Assert.assertNotEquals(old,
      old.copy(packs = listOf(first.copy(pack = descriptor.copy()))))
  }

  private val sortAlpha = installed("alpha", "Alpha", matches = 1, updated = 10)
  private val beta = installed("beta", "Beta", matches = 4, updated = 20)
  private val zeta = installed("zeta", "Zeta", matches = 2, updated = 30)
  private val importedApk = IconPackCardData(IconPackDescriptor("file", "Local pack", IconPackFormat.APK,
    IconPackSource.Imported(StoredIconPack("file", "Special-icons.apk", 40, IconPackFormat.APK,
      File("unused"), null, 0, null)), emptyList()), 0, emptyList())
  private val sortState = IconPacksUiState(packs = listOf(beta, zeta, sortAlpha, importedApk),
    nativeAssociations = mapOf("alpha:system-fallback-v1:CLASSIC" to "old"),
    nativeSources = mapOf("old" to "zeta:system-fallback-v1:DEFAULT"))

  @Test fun activeReceiptWinsAndRemainsFirstInReverseOrder() {
    val active = activeCatalogPackId("old", sortState)
    assertEquals("zeta", active)
    assertEquals(listOf("zeta", "alpha", "beta", "file"),
      catalogPackRows(sortState, "installed", active, "", 0, false).map { it.pack.id })
    assertEquals(listOf("zeta", "file", "beta", "alpha"),
      catalogPackRows(sortState, "installed", active, "", 0, true).map { it.pack.id })
  }

  @Test fun queryMatchesPackageAndImportedFilenameWithoutForcingActiveResult() {
    assertEquals(listOf("beta"), catalogPackRows(sortState, "installed", "zeta", "EXAMPLE.BETA", 0, false).map { it.pack.id })
    assertEquals(listOf("file"), catalogPackRows(sortState, "installed", "zeta", "special-icons", 0, false).map { it.pack.id })
  }

  @Test fun recentAndCoverageOrdersUseSourceMetadata() {
    assertEquals(listOf("file", "zeta", "beta", "alpha"),
      catalogPackRows(sortState, "installed", null, "", 2, false).map { it.pack.id })
    assertEquals(listOf("beta", "zeta", "alpha", "file"),
      catalogPackRows(sortState, "installed", null, "", 3, false).map { it.pack.id })
    assertEquals("alpha", activeCatalogPackId("old", sortState.copy(nativeSources = emptyMap())))
  }

  @Test fun importedAndAppliedAreSeparateStagesWithoutOfferingASecondConversion() {
    val receipt = os.kei.hyper.home.status.NativeIconImportReport("token", 0, "source", "IMPORTED", "new")
    val ready = sortState.copy(nativeResult = receipt)
    assertEquals(receipt, pendingNativeApplication(ready, "old"))
    assertEquals(null, pendingNativeApplication(ready, "new"))
    assertEquals(null, pendingNativeApplication(ready, null))
    assertNull(pendingNativeApplication(ready.copy(nativeResult = receipt.copy(convertedReady = false)), "old"))
    assertEquals(receipt.copy(convertedReady = true),
      pendingNativeApplication(ready.copy(nativeResult = receipt.copy(convertedReady = true)), "old"))
    listOf("FAILED", "UNSUPPORTED", "UNCERTAIN", "IMPORTING").forEach {
      assertEquals(null, pendingNativeApplication(ready.copy(nativeResult = receipt.copy(status = it)), "old"))
    }
  }

  @Test fun changingFallbackDoesNotApplyAnOutdatedPendingConversion() {
    val hyper = os.kei.hyper.home.data.SystemIconFallback.perfect("HyperOS4")
    val other = os.kei.hyper.home.data.SystemIconFallback.perfect("HyperOS3")
    val receipt = os.kei.hyper.home.status.NativeIconImportReport("token", 0,
      hyper.sourceId("source"), "IMPORTED", "new")
    val ready = sortState.copy(nativeResult = receipt)
    assertEquals(receipt, pendingNativeApplication(ready, "old", hyper))
    assertNull(pendingNativeApplication(ready, "old", other))
    assertNull(pendingNativeApplication(ready, "old", os.kei.hyper.home.data.SystemIconFallback.DEFAULT))
    val legacy = ready.copy(nativeResult = receipt.copy(sourceId = "source"))
    assertNotNull(pendingNativeApplication(legacy, "old", os.kei.hyper.home.data.SystemIconFallback.DEFAULT))
    assertNull(pendingNativeApplication(legacy, "old", hyper))
  }

  @Test fun pendingNativeApplicationRejectsCrossPackAndStaleBuildFingerprints() {
    val hyper = os.kei.hyper.home.data.SystemIconFallback.perfect("HyperOS4")
    val receipt = os.kei.hyper.home.status.NativeIconImportReport("token-1", 0,
      hyper.sourceId("pack-a"), "IMPORTED", "new")
    val ready = sortState.copy(nativeResult = receipt, preparedBuildFingerprint = "token-1" to "fp-abc")
    assertEquals(receipt, pendingNativeApplication(ready, "old", hyper, "pack-a", "fp-abc"))
    assertNull(pendingNativeApplication(ready, "old", hyper, "pack-b", "fp-abc"))
    assertNull(pendingNativeApplication(ready, "old", hyper, "pack-a", "fp-changed"))
  }

  private val pack = IconPackDescriptor("asset", "ColorOS", IconPackFormat.CLASSIC_ZIP,
    IconPackSource.Imported(StoredIconPack("asset", "ColorOS", 0, IconPackFormat.CLASSIC_ZIP,
      File("unused"), null, 0, null)), emptyList(), builtinKey = "coloros-classic-art-on")
  private fun sourceState(forward: Map<String, String>, reverse: Map<String, String> = emptyMap()) =
    IconPacksUiState(packs = listOf(IconPackCardData(pack, 0, emptyList())),
      nativeAssociations = forward, nativeSources = reverse)
  private val original = "coloros:classic:SYSTEM:asset"
  private val variant = "$original:system-fallback-v1:DEFAULT"

  @Test fun regenerationCanRecoverAnOlderOwnedColorOsComponentWithoutChangingItsAppearance() {
    val source = currentIconPackSource("old", "Classic ART+", sourceState(mapOf(variant to "new")),
      mapOf("old" to false)) { _, _ -> "Classic ART+" }
    assertEquals(original, source?.id)
    assertEquals(pack.builtinKey, source?.builtinKey)
  }

  @Test fun foreignTitlesAndAmbiguousHistoricalModesAreNeverGuessed() {
    assertNull(currentIconPackSource("foreign", "Classic ART+", sourceState(mapOf(variant to "new")),
      emptyMap()) { _, _ -> "Classic ART+" })
    val ambiguous = sourceState(mapOf(variant to "new", "coloros:classic:DARK:asset" to "other"))
    assertNull(currentIconPackSource("old", "Classic ART+", ambiguous,
      mapOf("old" to false)) { _, _ -> "Classic ART+" })
    assertNull(currentIconPackSource("old", "Renamed", sourceState(mapOf(variant to "new")),
      mapOf("old" to false)) { _, _ -> "Classic ART+" })
  }

  @Test fun exactReverseOwnershipSurvivesAChangedTitleAndNewerForwardImport() {
    assertEquals(original, currentIconPackSource("old", "Renamed", sourceState(mapOf(variant to "new"),
      mapOf("old" to variant)), emptyMap()) { _, _ -> "Classic ART+" }?.id)
  }

  @Test fun refreshedBuiltinAssetsRetainTheAppliedStyleAppearanceAndArtChoice() {
    assertEquals(original, currentIconPackSource("old", "Classic ART+",
      sourceState(emptyMap(), mapOf("old" to "coloros:classic:SYSTEM:old-asset-hash:system-fallback-v1:DEFAULT")),
      emptyMap()) { _, art -> if (art) "Classic ART+" else "Classic" }?.id)
    assertNull(currentIconPackSource("old", "Renamed",
      sourceState(emptyMap(), mapOf("old" to "coloros:classic:SYSTEM:old-asset-hash")),
      emptyMap()) { _, _ -> "Classic ART+" })
  }

  @Test fun historicalAssetHashesOfTheSameSchemeDoNotCreateAnAmbiguousSource() {
    val previous = "coloros:classic:SYSTEM:old-asset-hash:system-fallback-v1:DEFAULT"
    val history = sourceState(mapOf(variant to "new", previous to "previous"),
      mapOf("previous" to previous))
    val recovered = currentIconPackSource("old", "Classic ART+", history,
      mapOf("old" to false)) { _, art -> if (art) "Classic ART+" else "Classic" }
    assertEquals(original, recovered?.id)
    assertEquals(pack.builtinKey, recovered?.builtinKey)

    val differentMode = history.copy(nativeAssociations =
      history.nativeAssociations + ("coloros:classic:DARK:old-asset-hash" to "dark"))
    assertNull(currentIconPackSource("old", "Classic ART+", differentMode,
      mapOf("old" to false)) { _, art -> if (art) "Classic ART+" else "Classic" })
  }

  @Test fun legacyBuiltinIdResolvesDirectlyToUpgradedBuiltinPack() {
    val legacyId = "e".repeat(64)
    val currentId = "f".repeat(64)
    val builtin = os.kei.hyper.home.iconpack.BuiltinIconPack(
      "coloros-classic-art-on",
      currentId,
      emptySet(),
      legacyIds = setOf(legacyId),
    ) { _, _, _, _ -> byteArrayOf() }
    val upgraded = pack.copy(id = currentId, source = IconPackSource.Builtin(builtin))
    val state = IconPacksUiState(
      packs = listOf(IconPackCardData(upgraded, 0, emptyList())),
      nativeSources = mapOf("old" to "coloros:classic:SYSTEM:$legacyId:system-fallback-v4:DEFAULT"),
    )
    // Title is deliberately mismatched so resolution proves legacyIds lookup rather than title fallback.
    val resolved = currentIconPackSource("old", "Renamed", state, emptyMap()) { _, _ -> "Classic ART+" }
    assertEquals("coloros:classic:SYSTEM:$currentId", resolved?.id)
    assertEquals("coloros-classic-art-on", resolved?.builtinKey)
  }

  @Test fun iconPackCardDataRespectsPreservedPackagesAndContestedForeignClasses() {
    val chrome = IconPackComponent("com.android.chrome", "com.google.android.apps.chrome.Main")
    val chromeBeta = IconPackComponent("com.chrome.beta", "com.google.android.apps.chrome.Main")
    val kept = IconPackComponent("com.example.kept")
    val descriptor = IconPackDescriptor(
      "native", "Native", IconPackFormat.MIUI_ICONS,
      IconPackSource.Imported(StoredIconPack("native", "native.zip", 10, IconPackFormat.MIUI_ICONS,
        File("unused"), null, 0, null)),
      listOf(
        IconPackEntry("bare-foreign", nativeName = "com.google.android.apps.chrome.Main",
          light = IconPackArtwork.Resource(IconDrawableName("chrome"))),
        IconPackEntry("kept", nativeName = "com.example.kept",
          light = IconPackArtwork.Resource(IconDrawableName("kept"))),
      ),
    )
    val card = iconPackCardData(
      pack = descriptor,
      targets = listOf(chrome, chromeBeta, kept),
      preservedPackages = setOf(kept.packageName),
    )
    assertEquals(0, card.matchedApps)
  }
}
