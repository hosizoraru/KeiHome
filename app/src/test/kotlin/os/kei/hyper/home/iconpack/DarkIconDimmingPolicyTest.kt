package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.DarkIconDimmingScope
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.ui.main.IconBrowserSource
import os.kei.hyper.home.ui.main.computeIconPackBuildFingerprint
import os.kei.hyper.home.ui.main.iconPackNeedsUpdate

class DarkIconDimmingPolicyTest {
  @Test fun scopePredicateMatchesOffUnadaptedAndAllContracts() {
    val off = DarkIconDimmingConfig.OFF
    assertFalse(off.shouldDim(hasDedicatedDarkArtwork = false))
    assertFalse(off.shouldDim(hasDedicatedDarkArtwork = true))

    val unadaptedOnly = DarkIconDimmingConfig(enabled = true, scope = DarkIconDimmingScope.UNADAPTED_ONLY)
    assertTrue(unadaptedOnly.shouldDim(hasDedicatedDarkArtwork = false))
    assertFalse(unadaptedOnly.shouldDim(hasDedicatedDarkArtwork = true))

    val all = DarkIconDimmingConfig(enabled = true, scope = DarkIconDimmingScope.ALL)
    assertTrue(all.shouldDim(hasDedicatedDarkArtwork = false))
    assertTrue(all.shouldDim(hasDedicatedDarkArtwork = true))
  }

  @Test fun selectableAppearanceOmitsLegacyDimAtNightWhileEffectiveMonetPreservesWireBehavior() {
    assertEquals(
      listOf(IconPackAppearance.SYSTEM, IconPackAppearance.LIGHT, IconPackAppearance.DARK),
      IconPackAppearance.selectableEntries,
    )
    assertEquals(IconPackAppearance.LIGHT, IconPackAppearance.DIM_AT_NIGHT.normalized())
    assertEquals(
      IconPackAppearance.DIM_AT_NIGHT,
      AppPreferencesState(iconPackAppearance = IconPackAppearance.LIGHT, darkIconDimming = true)
        .effectiveMonetAppearance(),
    )
    assertEquals(
      IconPackAppearance.SYSTEM,
      AppPreferencesState(iconPackAppearance = IconPackAppearance.SYSTEM, darkIconDimming = true)
        .effectiveMonetAppearance(),
    )
  }

  @Test fun generationManifestSchema27RoundTripsDimmingModesAndReadsLegacySchema26() {
    for ((enabled, scope) in listOf(
      false to DarkIconDimmingScope.UNADAPTED_ONLY,
      true to DarkIconDimmingScope.UNADAPTED_ONLY,
      true to DarkIconDimmingScope.ALL,
    )) {
      val manifest = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        completeSystemIconConfig = true,
        darkIconDimming = enabled,
        darkIconDimmingScope = scope,
      )
      val decoded = IconGenerationManifest.decode(manifest.encode())
      assertEquals(enabled, decoded.darkIconDimming)
      assertEquals(scope, decoded.darkIconDimmingScope)
    }

    val legacy = IconGenerationManifest(
      schemaVersion = 26,
      completeSystemIconConfig = true,
    )
    val decodedLegacy = IconGenerationManifest.decode(legacy.encode())
    assertFalse(decodedLegacy.darkIconDimming)
    assertEquals(DarkIconDimmingScope.UNADAPTED_ONLY, decodedLegacy.darkIconDimmingScope)
  }

  @Test fun archivePlannerClassifiesEligibleIconsAndProtectsLiveAuthoredAndPreserved() {
    val pairManifest = NativeDayNightIcon.manifest(192, compact = false)
    val liveClockManifest = """
      <?xml version="1.0" encoding="utf-8"?>
      <Icon version="1" width="150" height="150" screenWidth="1080" resDensity="480" frameRate="0" useVariableUpdater="DateTime.Minute">
        <Image x="0" y="0" w="150" h="150" src="clock.png" angle="#minute*6" />
      </Icon>
    """.trimIndent().toByteArray(Charsets.UTF_8)
    val bounceManifest = """
      <?xml version="1.0" encoding="utf-8"?>
      <Icon version="1" width="192" height="192" screenWidth="1080" resDensity="480" frameRate="0">
        <Image x="0" y="0" w="192" h="192" src="bg.png" />
      </Icon>
    """.trimIndent().toByteArray(Charsets.UTF_8)

    val blobs = mapOf(
      "res/drawable-xxhdpi/com.flat.app.png" to byteArrayOf(1),
      "fancy_icons/com.selector.app/manifest.xml" to pairManifest,
      "fancy_icons/com.selector.app/day.png" to byteArrayOf(1),
      "fancy_icons/com.selector.app/night.png" to byteArrayOf(2),
      "fancy_icons/com.palette.app/manifest.xml" to pairManifest,
      "fancy_icons/com.palette.app/day.png" to byteArrayOf(1),
      "fancy_icons/com.palette.app/night.png" to byteArrayOf(2),
      "fancy_icons/com.palette.app/mask.png" to byteArrayOf(3),
      "fancy_icons/com.palette.app/bg.png" to byteArrayOf(4),
      "res/drawable-xxhdpi/com.pair.app/0.png" to byteArrayOf(1),
      "res/drawable-xxhdpi/com.pair.app/1.png" to byteArrayOf(2),
      "layer_animating_icons/com.bounce.app/config.xml" to byteArrayOf(1),
      "layer_animating_icons/com.bounce.app/0/fancy/manifest.xml" to bounceManifest,
      "layer_animating_icons/com.live.clock/config.xml" to byteArrayOf(1),
      "layer_animating_icons/com.live.clock/0/fancy/manifest.xml" to liveClockManifest,
      "animating_icons/com.anim.app/manifest.xml" to bounceManifest,
      "res/drawable-xxhdpi/com.preserved.app.png" to byteArrayOf(1),
    )

    val planned = PublishedDarkIconDimming.planArchiveCandidates(
      paths = blobs.keys,
      excluded = PreservedIconResources(setOf("com.preserved.app"), emptyList()),
      read = { path, _ -> blobs[path] },
    ).associateBy { it.name }

    assertEquals(PublishedDarkIconDimming.ArchiveEntryKind.FLAT, planned["com.flat.app"]?.kind)
    assertEquals(PublishedDarkIconDimming.ArchiveEntryKind.DAY_NIGHT_SELECTOR, planned["com.selector.app"]?.kind)
    assertEquals(PublishedDarkIconDimming.ArchiveEntryKind.PALETTE_SELECTOR, planned["com.palette.app"]?.kind)
    assertEquals(PublishedDarkIconDimming.ArchiveEntryKind.NATIVE_STATIC_PAIR, planned["com.pair.app"]?.kind)
    assertEquals(PublishedDarkIconDimming.ArchiveEntryKind.STATIC_ANIMATING, planned["com.bounce.app"]?.kind)
    assertFalse("Live MAML clock must stay protected", "com.live.clock" in planned)
    assertFalse("animating_icons must stay protected", "com.anim.app" in planned)
    assertFalse("Preserved package must stay excluded", "com.preserved.app" in planned)
  }

  @Test fun buildFingerprintAndUpdateNoticeTrackDimmingToggleScopeAndUncoveredApps() {
    fun fp(dim: Boolean, scope: DarkIconDimmingScope) = computeIconPackBuildFingerprint(
      baseSourceId = "installed:sample.pack",
      appearance = IconPackAppearance.SYSTEM,
      fallback = SystemIconFallback.DEFAULT,
      perfectSourceHash = null,
      systemAppNameMatching = true,
      colorOsForOtherPacks = false,
      installedIconsOnly = false,
      completeSystemIconConfig = true,
      iconMaskIdentity = IconMaskPolicy.DEFAULT_IDENTITY,
      preservedPackages = emptySet(),
      recommendedMappings = RecommendedIconMappings(),
      customIconIdentity = null,
      extraIconPackages = emptySet(),
      monetUnadaptedIcons = false,
      monetFullBleedIconPadding = false,
      staticAppearanceIcons = false,
      darkIconDimming = dim,
      darkIconDimmingScope = scope,
    )

    val fpOff = fp(false, DarkIconDimmingScope.UNADAPTED_ONLY)
    val fpUnadapted = fp(true, DarkIconDimmingScope.UNADAPTED_ONLY)
    val fpAll = fp(true, DarkIconDimmingScope.ALL)
    assertNotEquals(fpOff, fpUnadapted)
    assertNotEquals(fpUnadapted, fpAll)
    assertEquals(fpOff, fp(false, DarkIconDimmingScope.ALL))

    val pack = IconPackDescriptor(
      id = "installed:sample.pack",
      displayName = "Sample",
      format = IconPackFormat.INSTALLED_APK,
      source = IconPackSource.Installed("sample.pack", 1L, 1L, "1.0"),
      entries = emptyList(),
    )
    val source = IconBrowserSource(
      revision = "rev1",
      pack = pack,
      entries = emptyMap(),
      paletteNames = emptySet(),
      dynamicNames = emptySet(),
      nativeNames = setOf("com.covered.app"),
      generation = IconGenerationManifest(
        considered = setOf("com.covered.app/com.covered.app.Main"),
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        completeSystemIconConfig = true,
        darkIconDimming = true,
        darkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
      ),
    )

    // Matching settings + no new uncovered apps -> no update needed.
    assertFalse(
      iconPackNeedsUpdate(
        pack = pack,
        source = source,
        targets = listOf(IconPackComponent("com.covered.app", "com.covered.app.Main")),
        fallback = SystemIconFallback.DEFAULT,
        systemPackages = emptySet(),
        completeSystemIconConfig = true,
        darkIconDimming = true,
        darkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
        canComplete = { false },
      ),
    )
    // Changing scope from UNADAPTED_ONLY to ALL triggers update.
    assertTrue(
      iconPackNeedsUpdate(
        pack = pack,
        source = source,
        targets = listOf(IconPackComponent("com.covered.app", "com.covered.app.Main")),
        fallback = SystemIconFallback.DEFAULT,
        systemPackages = emptySet(),
        completeSystemIconConfig = true,
        darkIconDimming = true,
        darkIconDimmingScope = DarkIconDimmingScope.ALL,
        canComplete = { false },
      ),
    )
    // Newly installed uncovered app triggers update when dark dimming is enabled, even if pack cannot complete it.
    assertTrue(
      iconPackNeedsUpdate(
        pack = pack,
        source = source,
        targets = listOf(
          IconPackComponent("com.covered.app", "com.covered.app.Main"),
          IconPackComponent("com.newly.installed", "com.newly.installed.Main"),
        ),
        fallback = SystemIconFallback.DEFAULT,
        systemPackages = emptySet(),
        completeSystemIconConfig = true,
        darkIconDimming = true,
        darkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
        canComplete = { false },
      ),
    )
    // Live dynamic package (Clock) does not spuriously trigger uncovered dimming update.
    assertFalse(
      iconPackNeedsUpdate(
        pack = pack,
        source = source,
        targets = listOf(
          IconPackComponent("com.covered.app", "com.covered.app.Main"),
          IconPackComponent("com.android.deskclock", "com.android.deskclock.DeskClockTabActivity"),
        ),
        fallback = SystemIconFallback.DEFAULT,
        systemPackages = emptySet(),
        completeSystemIconConfig = true,
        darkIconDimming = true,
        darkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
        canComplete = { false },
      ),
    )
  }
}
