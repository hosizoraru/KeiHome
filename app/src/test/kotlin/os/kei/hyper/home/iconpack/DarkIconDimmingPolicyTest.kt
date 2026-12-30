package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.DarkIconDimmingStyle
import os.kei.hyper.home.xposed.SurfaceIconSnapshotRenderer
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
  @Test fun visualComparisonToleratesTwoLevelsInEveryChannelIncludingAlpha() {
    val pixel = intArrayOf(0x20304050)
    assertFalse(PublishedDarkIconDimming.argbDiffer(pixel, intArrayOf(0x22323e52)))
    for (shift in 0..24 step 8) {
      assertTrue(PublishedDarkIconDimming.argbDiffer(pixel, intArrayOf(pixel[0] + (3 shl shift))))
    }
  }

  @Test fun adaptiveProtectsDedicatedArtAndPrefersXxhdpiAcrossFlatVariants() {
    val config = DarkIconDimmingConfig(true, DarkIconDimmingScope.ALL, DarkIconDimmingStyle.ADAPTIVE)
    assertTrue(PublishedDarkIconDimming.protectedByAdaptation("os.app", setOf("os.app"), config))
    assertTrue(config.shouldDim(false))
    val paths = setOf("res/drawable-hdpi/os.only.png", "res/drawable-xxxhdpi/os.app.png",
      "res/drawable-xxhdpi/os.app.png")
    val planned = PublishedDarkIconDimming.planArchiveCandidates(paths, PreservedIconResources(emptySet(), emptyList()),
      { _, _ -> null }).associateBy { it.name }
    assertEquals("res/drawable-hdpi/os.only.png", planned.getValue("os.only").groupPaths.single())
    assertEquals("res/drawable-xxhdpi/os.app.png", planned.getValue("os.app").groupPaths.first())
  }

  @Test fun convertedAnimationKeepsInlineNightWithoutNativeMirror() {
    val original = mapOf("0/layer.png" to byteArrayOf(1))
    val night = mapOf("0/layer.png" to byteArrayOf(2))
    val switched = original + ("0/keihome_night/layer.png" to night.values.single())
    fun files(native: Boolean) = PublishedDarkIconDimming.animatingEntries("os.app", switched, original, night, native)
    val path = "layer_animating_icons/os.app/"
    assertEquals(switched.keys.map { path + it }.toSet(), files(false).keys)
    assertEquals(night.values.single(), files(true)["nightmode/${path}0/layer.png"])
  }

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

  @Test fun generationManifestRoundTripsDimmingModesAndReadsLegacySchema26() {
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

    val paletteManifest = NativePaletteIcon.entries(
      "com.palette.app",
      NativeIconPngFixtures.rgba(),
      NativeIconPngFixtures.rgba { _, _ -> 128 },
      NativeIconPngFixtures.mask(),
      NativeIconPngFixtures.rgba { x, _ -> if (x == 0) 0 else 255 },
    ).getValue("fancy_icons/com.palette.app/manifest.xml")

    val blobs = mapOf(
      "res/drawable-xxhdpi/com.flat.app.png" to byteArrayOf(1),
      "fancy_icons/com.selector.app/manifest.xml" to pairManifest,
      "fancy_icons/com.selector.app/day.png" to byteArrayOf(1),
      "fancy_icons/com.selector.app/night.png" to byteArrayOf(2),
      "fancy_icons/com.palette.app/manifest.xml" to paletteManifest,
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
    fun fp(dim: Boolean, scope: DarkIconDimmingScope, style: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING) = computeIconPackBuildFingerprint(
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
      darkIconDimmingStyle = style,
    )

    val fpOff = fp(false, DarkIconDimmingScope.UNADAPTED_ONLY)
    val fpUnadapted = fp(true, DarkIconDimmingScope.UNADAPTED_ONLY)
    val fpAll = fp(true, DarkIconDimmingScope.ALL)
    val adaptive = fp(true, DarkIconDimmingScope.ALL, DarkIconDimmingStyle.ADAPTIVE)
    assertNotEquals(fpUnadapted, adaptive)
    assertEquals(adaptive, fp(true, DarkIconDimmingScope.UNADAPTED_ONLY, DarkIconDimmingStyle.ADAPTIVE))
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

  @Test fun colorOsNativeDarkPolicyAndEffectiveDimmingRespectStyleAndMonetContracts() {
    for (style in listOf("classic", "material", "pebble", "daylight")) {
      assertTrue(ColorOsNativeDarkPolicy.dimsFallbackInDark(style))
      assertTrue(ColorOsNativeDarkPolicy.dimsUnadaptedPackIconInDark(style))
      assertFalse(ColorOsNativeDarkPolicy.isIntrinsicallyDark(style))
      assertTrue(ColorOsNativeDarkPolicy.supportsNativeBrightnessModes(style))
    }
    assertFalse(ColorOsNativeDarkPolicy.dimsFallbackInDark("nightshadow"))
    assertFalse(ColorOsNativeDarkPolicy.dimsUnadaptedPackIconInDark("nightshadow"))
    assertTrue(ColorOsNativeDarkPolicy.isIntrinsicallyDark("nightshadow"))
    assertFalse(ColorOsNativeDarkPolicy.supportsNativeBrightnessModes("nightshadow"))

    assertTrue(ColorOsNativeDarkPolicy.dimsDynamicIconInSystemDark("classic"))
    assertFalse(ColorOsNativeDarkPolicy.dimsDynamicIconInSystemDark("material"))

    fun colorOsPack(style: String) = IconPackDescriptor(
      id = "coloros:$style:SYSTEM:sample",
      displayName = "ColorOS $style",
      format = IconPackFormat.CLASSIC_ZIP,
      source = IconPackSource.Generated(java.io.File("coloros-$style.zip"), "digest", 1L),
      entries = emptyList(),
      colorOsProfile = ColorOsPackProfile(null, "mask.png", emptyMap(), style = style),
    )
    val adaptive = DarkIconDimmingConfig(true, DarkIconDimmingScope.ALL, DarkIconDimmingStyle.ADAPTIVE)
    for (style in listOf("classic", "material", "pebble", "daylight")) {
      val light = colorOsPack(style)
      assertEquals(adaptive.copy(scope = DarkIconDimmingScope.UNADAPTED_ONLY),
        effectiveDarkIconDimming(light, IconPackAppearance.SYSTEM, adaptive))
      assertEquals(DarkIconDimmingConfig.OFF, effectiveDarkIconDimming(light, IconPackAppearance.DARK, adaptive))
    }
    assertEquals(DarkIconDimmingConfig.OFF,
      effectiveDarkIconDimming(colorOsPack("nightshadow"), IconPackAppearance.SYSTEM, adaptive, includePalette = true))
    val materialPack = colorOsPack("material")
    val nightShadowPack = colorOsPack("nightshadow")
    val apkPack = IconPackDescriptor(
      id = "installed:apk.pack",
      displayName = "APK",
      format = IconPackFormat.INSTALLED_APK,
      source = IconPackSource.Installed("apk.pack", 1L, 1L),
      entries = emptyList(),
    )
    val mtzPack = IconPackDescriptor(
      id = "local:mtz.pack",
      displayName = "MTZ",
      format = IconPackFormat.MIUI_MTZ,
      source = IconPackSource.Generated(java.io.File("mtz.zip"), "digest", 1L),
      entries = emptyList(),
    )

    val alwaysOn = DarkIconDimmingConfig(enabled = true, scope = DarkIconDimmingScope.ALL)
    assertEquals(DarkIconDimmingConfig.OFF,
      effectiveDarkIconDimming(materialPack, IconPackAppearance.SYSTEM, alwaysOn, includePalette = false))
    assertEquals(DarkIconDimmingConfig.OFF,
      effectiveDarkIconDimming(materialPack, IconPackAppearance.DIM_AT_NIGHT, DarkIconDimmingConfig.OFF, includePalette = false))
    assertEquals(alwaysOn,
      effectiveDarkIconDimming(materialPack, IconPackAppearance.DIM_AT_NIGHT, DarkIconDimmingConfig.OFF, includePalette = true))
    assertEquals(DarkIconDimmingConfig.OFF,
      effectiveDarkIconDimming(apkPack, IconPackAppearance.DARK, alwaysOn, includePalette = false))
    assertEquals(alwaysOn,
      effectiveDarkIconDimming(mtzPack, IconPackAppearance.DARK, alwaysOn, includePalette = false))

    assertEquals(IconPackAppearance.LIGHT,
      resolvedPackAppearance("coloros:pebble:LIGHT:sample", IconPackAppearance.SYSTEM))
    assertEquals(IconPackAppearance.SYSTEM,
      resolvedPackAppearance("installed:apk.pack", IconPackAppearance.SYSTEM))

    assertTrue(effectiveStaticAppearanceEnabled(mtzPack, IconPackAppearance.LIGHT, true, DarkIconDimmingConfig.OFF))
    assertTrue(effectiveStaticAppearanceEnabled(mtzPack, IconPackAppearance.DARK, true, DarkIconDimmingConfig.OFF))
    assertTrue(effectiveStaticAppearanceEnabled(nightShadowPack, IconPackAppearance.SYSTEM, true, DarkIconDimmingConfig.OFF))
    assertTrue(effectiveStaticAppearanceEnabled(nightShadowPack, IconPackAppearance.LIGHT, true, DarkIconDimmingConfig.OFF))
    assertTrue(effectiveStaticAppearanceEnabled(nightShadowPack, IconPackAppearance.DARK, true, DarkIconDimmingConfig.OFF))
    assertFalse(effectiveStaticAppearanceEnabled(nightShadowPack, IconPackAppearance.SYSTEM, false, alwaysOn))
    assertTrue(effectiveStaticAppearanceEnabled(materialPack, IconPackAppearance.SYSTEM, true, DarkIconDimmingConfig.OFF))
    assertFalse(effectiveStaticAppearanceEnabled(materialPack, IconPackAppearance.LIGHT, true, DarkIconDimmingConfig.OFF))
  }

  @Test fun nonPaletteMamlWithMaskAndBgStaysProtectedAndColorOsNoticeTracksUnifiedMaskSchema() {
    val customMamlManifest = """
      <?xml version="1.0" encoding="utf-8"?>
      <Icon version="1" width="192" height="192" screenWidth="1080" resDensity="480" frameRate="0">
        <Image x="0" y="0" w="192" h="192" src="bg.png" />
      </Icon>
    """.trimIndent().toByteArray(Charsets.UTF_8)
    val blobs = mapOf(
      "fancy_icons/com.custom.maml/manifest.xml" to customMamlManifest,
      "fancy_icons/com.custom.maml/day.png" to byteArrayOf(1),
      "fancy_icons/com.custom.maml/night.png" to byteArrayOf(2),
      "fancy_icons/com.custom.maml/mask.png" to byteArrayOf(3),
      "fancy_icons/com.custom.maml/bg.png" to byteArrayOf(4),
    )
    val planned = PublishedDarkIconDimming.planArchiveCandidates(
      paths = blobs.keys,
      excluded = PreservedIconResources(emptySet(), emptyList()),
      read = { path, _ -> blobs[path] },
    ).associateBy { it.name }
    assertFalse("Authored MAML sharing mask.png+bg.png filenames must not be reclassified as palette",
      "com.custom.maml" in planned)

    fun colorOsPack(style: String) = IconPackDescriptor(
      id = "coloros:$style:SYSTEM:sample",
      displayName = "ColorOS",
      format = IconPackFormat.CLASSIC_ZIP,
      source = IconPackSource.Generated(java.io.File("coloros-$style.zip"), "digest", 1L),
      entries = emptyList(),
      colorOsProfile = ColorOsPackProfile(null, "mask.png", emptyMap(), style = style),
    )
    fun sourceAt(pack: IconPackDescriptor, schema: Int) = IconBrowserSource(
      revision = "rev",
      pack = pack,
      entries = emptyMap(),
      paletteNames = emptySet(),
      dynamicNames = emptySet(),
      nativeNames = setOf("com.covered.app"),
      generation = IconGenerationManifest(
        considered = setOf("com.covered.app/com.covered.app.Main"),
        schemaVersion = schema,
        completeSystemIconConfig = true,
        darkIconDimming = false,
      ),
    )
    val adaptive = DarkIconDimmingConfig(true, DarkIconDimmingScope.ALL, DarkIconDimmingStyle.ADAPTIVE)
    for (style in listOf("classic", "material", "pebble", "daylight")) {
      val light = colorOsPack(style)
      assertEquals(adaptive.copy(scope = DarkIconDimmingScope.UNADAPTED_ONLY),
        effectiveDarkIconDimming(light, IconPackAppearance.SYSTEM, adaptive))
      assertEquals(DarkIconDimmingConfig.OFF, effectiveDarkIconDimming(light, IconPackAppearance.DARK, adaptive))
    }
    assertEquals(DarkIconDimmingConfig.OFF,
      effectiveDarkIconDimming(colorOsPack("nightshadow"), IconPackAppearance.SYSTEM, adaptive, includePalette = true))
    val materialPack = colorOsPack("material")
    val materialCurrent = sourceAt(materialPack, IconGenerationManifest.CURRENT_SCHEMA)
    // Global darkIconDimming = true never triggers an update loop on non-Monet ColorOS packs.
    assertFalse(iconPackNeedsUpdate(
      pack = materialPack,
      source = materialCurrent,
      targets = listOf(IconPackComponent("com.covered.app", "com.covered.app.Main")),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      completeSystemIconConfig = true,
      darkIconDimming = true,
      canComplete = { false },
    ))

    val materialSchema32 = sourceAt(materialPack, IconGenerationManifest.UNIFIED_MASK_POLICY_SCHEMA - 1)
    assertTrue(iconPackNeedsUpdate(
      pack = materialPack,
      source = materialSchema32,
      targets = emptyList(),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      completeSystemIconConfig = true,
      appearance = IconPackAppearance.SYSTEM,
      canComplete = { false },
    ))
    assertTrue(iconPackNeedsUpdate(
      pack = materialPack,
      source = materialSchema32,
      targets = emptyList(),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      completeSystemIconConfig = true,
      appearance = IconPackAppearance.LIGHT,
      canComplete = { false },
    ))

    val classicPack = colorOsPack("classic")
    assertTrue(iconPackNeedsUpdate(
      pack = classicPack,
      source = sourceAt(classicPack, IconGenerationManifest.UNIFIED_MASK_POLICY_SCHEMA - 1),
      targets = emptyList(),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      completeSystemIconConfig = true,
      appearance = IconPackAppearance.SYSTEM,
      canComplete = { false },
    ))
    assertFalse(iconPackNeedsUpdate(
      pack = classicPack,
      source = sourceAt(classicPack, IconGenerationManifest.CURRENT_SCHEMA),
      targets = emptyList(),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      completeSystemIconConfig = true,
      appearance = IconPackAppearance.SYSTEM,
      canComplete = { false },
    ))
  }

  @Test fun nativeMamlPairRecognizesQuietSelectorAcrossLayerSizes() {
    for (size in listOf(192, 540)) {
      val xml = (
        """<?xml version="1.0" encoding="UTF-8"?>""" +
          """<Icon version="1" width="$size" height="$size" frameRate="0" useVariableUpdater="DarkMode">""" +
          """<Image x="0" y="0" w="$size" h="$size" src="day.png" visibility="not(#__darkmode)"/>""" +
          """<Image x="0" y="0" w="$size" h="$size" src="night.png" visibility="#__darkmode"/>""" +
          """</Icon>"""
        ).toByteArray(Charsets.UTF_8)
      assertEquals(NativeMamlPair("day.png", "night.png"), NativeMamlPair.parse(xml))
    }

    val invalidVisibility = (
      """<Icon version="1" width="192" height="192" frameRate="0" useVariableUpdater="DarkMode">""" +
        """<Image x="0" y="0" w="192" h="192" src="day.png" visibility="1"/>""" +
        """<Image x="0" y="0" w="192" h="192" src="night.png" visibility="#__darkmode"/>""" +
        """</Icon>"""
      ).toByteArray(Charsets.UTF_8)
    assertNull(NativeMamlPair.parse(invalidVisibility))
  }

  @Test fun collectExistingDarkAnimatingPngPathsIncludesNightmodeKeihomeNightAndPairs() {
    val name = "com.example.anim"
    val selector = (
      """<Icon version="1" width="192" height="192" frameRate="0" useVariableUpdater="DarkMode">""" +
        """<Image x="0" y="0" w="192" h="192" src="day.png" visibility="not(#__darkmode)"/>""" +
        """<Image x="0" y="0" w="192" h="192" src="night.png" visibility="#__darkmode"/>""" +
        """</Icon>"""
      ).toByteArray(Charsets.UTF_8)
    val files = mapOf(
      "layer_animating_icons/$name/0/fancy/manifest.xml" to selector,
      "layer_animating_icons/$name/0/fancy/day.png" to byteArrayOf(1),
      "layer_animating_icons/$name/0/fancy/night.png" to byteArrayOf(2),
      "layer_animating_icons/$name/0/quiet/quietImage.png" to byteArrayOf(3),
      "layer_animating_icons/$name/1/fancy/keihome_night/fg.png" to byteArrayOf(4),
      "layer_animating_icons/$name/1/quiet/quietImage.png" to byteArrayOf(5),
      "nightmode/layer_animating_icons/$name/0/quiet/quietImage.png" to byteArrayOf(6),
    )
    val darkPaths = PublishedDarkIconDimming.collectExistingDarkAnimatingPngPaths(
      name = name,
      paths = files.keys,
      read = { path, _ -> files[path] },
    ).toSet()
    assertEquals(
      setOf(
        "layer_animating_icons/$name/0/fancy/night.png",
        "layer_animating_icons/$name/1/fancy/keihome_night/fg.png",
        "nightmode/layer_animating_icons/$name/0/quiet/quietImage.png",
      ),
      darkPaths,
    )
  }

  @Test fun resolveInlineLayerDarkSourceHandlesQuietSelectorAndKeihomeNight() {
    val selector = (
      """<Icon version="1" width="192" height="192" frameRate="0" useVariableUpdater="DarkMode">""" +
        """<Image x="0" y="0" w="192" h="192" src="day.png" visibility="not(#__darkmode)"/>""" +
        """<Image x="0" y="0" w="192" h="192" src="night.png" visibility="#__darkmode"/>""" +
        """</Icon>"""
      ).toByteArray(Charsets.UTF_8)
    val keihomeNightManifest = """<Icon><Image srcExp="ifelse(#__darkmode,'keihome_night/fg.png','fg.png')"/></Icon>"""
      .toByteArray(Charsets.UTF_8)
    val plainManifest = """<Icon><Image src="fg.png"/></Icon>""".toByteArray(Charsets.UTF_8)
    val dir = "layer_animating_icons/com.example.anim/0/"

    val selectorFiles = mapOf(
      "${dir}fancy/manifest.xml" to selector,
      "${dir}fancy/night.png" to byteArrayOf(2),
      "${dir}quiet/quietImage.png" to byteArrayOf(1),
    )
    assertEquals(
      SurfaceIconSnapshotRenderer.InlineLayerDarkSource("${dir}fancy/night.png", dimAtRender = false),
      SurfaceIconSnapshotRenderer.resolveInlineLayerDarkSource(
        layerDirectory = dir,
        dark = true,
        hasEntry = selectorFiles::containsKey,
        readManifest = selectorFiles::get,
      ),
    )
    assertNull(
      SurfaceIconSnapshotRenderer.resolveInlineLayerDarkSource(
        layerDirectory = dir,
        dark = false,
        hasEntry = selectorFiles::containsKey,
        readManifest = selectorFiles::get,
      ),
    )

    val nightFiles = mapOf(
      "${dir}fancy/manifest.xml" to keihomeNightManifest,
      "${dir}quiet/quietImage.png" to byteArrayOf(1),
    )
    assertEquals(
      SurfaceIconSnapshotRenderer.InlineLayerDarkSource("${dir}quiet/quietImage.png", dimAtRender = true),
      SurfaceIconSnapshotRenderer.resolveInlineLayerDarkSource(
        layerDirectory = dir,
        dark = true,
        hasEntry = nightFiles::containsKey,
        readManifest = nightFiles::get,
      ),
    )

    val target = "${dir}fancy/keihome_night/fg.png"
    val withImage = nightFiles + (target to byteArrayOf(2))
    assertEquals(SurfaceIconSnapshotRenderer.InlineLayerDarkSource(target, dimAtRender = false),
      SurfaceIconSnapshotRenderer.resolveInlineLayerDarkSource(dir, true, withImage::containsKey, withImage::get))

    val plainFiles = mapOf(
      "${dir}fancy/manifest.xml" to plainManifest,
      "${dir}quiet/quietImage.png" to byteArrayOf(1),
    )
    assertNull(
      SurfaceIconSnapshotRenderer.resolveInlineLayerDarkSource(
        layerDirectory = dir,
        dark = true,
        hasEntry = plainFiles::containsKey,
        readManifest = plainFiles::get,
      ),
    )
  }
}
