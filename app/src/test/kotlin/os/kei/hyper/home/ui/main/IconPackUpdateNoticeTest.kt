package os.kei.hyper.home.ui.main

import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.data.DarkIconDimmingStyle
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.effectiveFor
import os.kei.hyper.home.iconpack.*

class IconPackUpdateNoticeTest {
  @Test fun switchingDimmingStyleRequiresRebuildInEitherDirection() {
    for (before in DarkIconDimmingStyle.entries) {
      val built = source.copy(generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA, considered = setOf(target.flattened),
        darkIconDimming = true, darkIconDimmingStyle = before))
      for (after in DarkIconDimmingStyle.entries) {
        val assessment = assessIconPackUpdate(pack, built, listOf(target), SystemIconFallback.DEFAULT,
          emptySet(), darkIconDimming = true, darkIconDimmingStyle = after)
        assertEquals(before != after, IconPackUpdateSetting.DARK_ICON_DIMMING in assessment.settingsChanged)
      }
    }
  }

  @Test fun nativeRevisionInvalidatesOnlyTheGeneratedComponent() {
    val id = "a".repeat(64)
    val record = StoredIconPack(id, "sample.mtz", 1, IconPackFormat.MIUI_MTZ,
      java.io.File("original.zip"), java.io.File("icons"), 1, "b".repeat(64))
    val previous = pack.copy(id = id, format = record.format, source = IconPackSource.Imported(record))
    val updated = previous.copy(nativeRenderRevision = "mixed-layer-mask-1")
    val fallback = SystemIconFallback.DEFAULT
    fun built(input: IconPackDescriptor) =
      IconBuildInventory.sourceIdentity(input.copy(id = fallback.sourceId(id)))
    assertEquals(previous.source, updated.source)
    assertTrue(IconBuildInventory.matchesSourceIdentity(built(previous), previous, fallback))
    assertFalse(IconBuildInventory.matchesSourceIdentity(built(previous), updated, fallback))
    assertTrue(IconBuildInventory.matchesSourceIdentity(built(updated), updated, fallback))
    assertFalse(iconPackSourceUpdated(updated, source.copy(buildSource = built(previous)), fallback))
    assertTrue(iconPackNeedsUpdate(updated, source.copy(buildSource = built(previous)),
      listOf(target), fallback, emptySet()))
  }

  @Test fun installedApkVersionOrTimestampChangeTriggersSourceUpdatedAndUpdateNeeded() {
    val fallback = SystemIconFallback.DEFAULT
    val built = IconBuildInventory.sourceIdentity(pack.copy(id = fallback.sourceId(pack.id)))
    val matching = source.copy(
      buildSource = built,
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
      ),
    )
    assertFalse(iconPackSourceUpdated(pack, matching, fallback))
    assertFalse(iconPackNeedsUpdate(pack, matching, listOf(target), fallback, emptySet()))

    val upgradedCode = pack.copy(source = IconPackSource.Installed("os.test.icons", 2, 100, "2.0.0"))
    assertTrue(iconPackSourceUpdated(upgradedCode, matching, fallback))
    assertTrue(iconPackNeedsUpdate(upgradedCode, matching, listOf(target), fallback, emptySet()))

    val upgradedTime = pack.copy(source = IconPackSource.Installed("os.test.icons", 1, 200, "1.0.0"))
    assertTrue(iconPackSourceUpdated(upgradedTime, matching, fallback))
    assertTrue(iconPackNeedsUpdate(upgradedTime, matching, listOf(target), fallback, emptySet()))
  }

  @Test fun weiboMappingRequestsAnUpdateOnlyForAnEligibleLiteIcon() {
    val weibo = IconPackComponent(RecommendedPackageIcons.WEIBO)
    val lite = IconPackComponent(RecommendedPackageIcons.WEIBO_LITE)
    val donor = IconPackEntry("weibo", component = weibo,
      light = IconPackArtwork.Resource(IconDrawableName("weibo", "drawable")))
    val withDonor = pack.copy(entries = listOf(donor))
    val previous = source.copy(generation = IconGenerationManifest(schemaVersion = 17,
      considered = setOf(lite.flattened)))
    fun needs(pack: IconPackDescriptor, targets: List<IconPackComponent>,
      previous: IconBrowserSource, mappings: RecommendedIconMappings = RecommendedIconMappings(),
      customized: Set<String> = emptySet()) =
      iconPackNeedsUpdate(pack, previous, targets, SystemIconFallback.DEFAULT, emptySet(),
        recommendedMappings = mappings, customizedPackages = customized)

    assertTrue(needs(withDonor, listOf(lite), previous))
    assertFalse(needs(withDonor, emptyList(), previous))
    assertFalse(needs(withDonor, listOf(lite), previous, customized = setOf(lite.packageName)))
    assertFalse(needs(withDonor.copy(entries = listOf(donor, entry.copy(component = lite))), listOf(lite), previous))
    assertFalse(needs(withDonor, listOf(lite), previous, RecommendedIconMappings.BEFORE_WEIBO))
    val current = previous.copy(generation = IconGenerationManifest(schemaVersion = 18,
      considered = setOf(lite.flattened)))
    assertFalse(needs(withDonor, listOf(lite), current))
    assertTrue(needs(withDonor, listOf(lite), current, RecommendedIconMappings.BEFORE_WEIBO))
  }

  @Test fun mtCanaryToggleRequestsAnUpdateOnlyForAnEligibleInstalledTargetWithADonor() {
    val canary = IconPackComponent("bin.mt.plus.canary", "bin.mt.plus.MainLightIcon")
    val donor = IconPackEntry("mt", nativeName = canary.className,
      light = IconPackArtwork.Resource(IconDrawableName("mt", "drawable")))
    val withDonor = pack.copy(entries = listOf(donor))
    fun needs(previouslyEnabled: Boolean, enabled: Boolean, installed: Boolean = true,
      preserved: Boolean = false, customized: Boolean = false, input: IconPackDescriptor = withDonor): Boolean {
      val preservedPackages = if (preserved) setOf(canary.packageName) else emptySet()
      val previous = source.copy(generation = IconGenerationManifest(
        schemaVersion = if (previouslyEnabled) 30 else 29,
        considered = setOf(canary.flattened),
        recommendedMappings = RecommendedIconMappings(mtManagerCanary = previouslyEnabled),
        preservedIconPackages = preservedPackages,
      ))
      return iconPackNeedsUpdate(input, previous, if (installed) listOf(canary) else emptyList(),
        SystemIconFallback.DEFAULT, emptySet(), recommendedMappings = RecommendedIconMappings(mtManagerCanary = enabled),
        preservedPackages = preservedPackages, customizedPackages = if (customized) setOf(canary.packageName) else emptySet())
    }
    for (enabled in listOf(false, true)) {
      assertTrue(needs(!enabled, enabled))
      assertFalse(needs(enabled, enabled))
      assertFalse(needs(!enabled, enabled, installed = false))
      assertFalse(needs(!enabled, enabled, preserved = true))
      assertFalse(needs(!enabled, enabled, customized = true))
      assertFalse(needs(!enabled, enabled, input = withDonor.copy(entries = emptyList())))
      assertFalse(needs(!enabled, enabled, input = withDonor.copy(entries = listOf(donor,
        donor.copy(key = "canary", nativeName = canary.packageName)))))
    }
    // Disabling Canary mapping when an offline-generated package root already exists in nativeNames
    // must still prompt for an update even while Canary is not currently installed.
    val offlineApplied = source.copy(
      nativeNames = setOf(canary.packageName),
      generation = IconGenerationManifest(
        schemaVersion = 30,
        recommendedMappings = RecommendedIconMappings(mtManagerCanary = true),
      ),
    )
    assertTrue(iconPackNeedsUpdate(withDonor, offlineApplied, emptyList(), SystemIconFallback.DEFAULT, emptySet(),
      recommendedMappings = RecommendedIconMappings(mtManagerCanary = false)))
    assertFalse(iconPackNeedsUpdate(withDonor.copy(entries = listOf(donor,
      donor.copy(key = "canary", nativeName = canary.packageName))),
      offlineApplied, emptyList(), SystemIconFallback.DEFAULT, emptySet(),
      recommendedMappings = RecommendedIconMappings(mtManagerCanary = false)))
  }

  @Test fun mtCanaryShieldNoticeRequiresABareCollisionAndConvergesWithAQualifiedOwner() {
    val alias = "bin.mt.plus.MainLightIcon"
    val canary = IconPackComponent("bin.mt.plus.canary", alias)
    val qualified = "${canary.packageName}#$alias"
    val withBareAlias = pack.copy(entries = listOf(IconPackEntry("mt", nativeName = alias,
      light = IconPackArtwork.Resource(IconDrawableName("mt", "drawable")))))
    fun needs(names: Set<String>, preserved: Set<String>, customized: Set<String> = emptySet()): Boolean {
      val applied = source.copy(nativeNames = names, generation = IconGenerationManifest(
        schemaVersion = 29, preservedIconPackages = preserved))
      return iconPackNeedsUpdate(withBareAlias, applied, listOf(canary), SystemIconFallback.DEFAULT, emptySet(),
        preservedPackages = preserved, customizedPackages = customized)
    }
    for (preserved in listOf(emptySet(), setOf(canary.packageName))) {
      assertTrue(needs(setOf(alias), preserved))
      assertFalse(needs(emptySet(), preserved))
      assertFalse(needs(setOf(alias, qualified), preserved))
    }
    assertFalse(needs(setOf(alias), emptySet(), customized = setOf(canary.packageName)))
  }

  @Test fun extraDarkChoiceRequiresApplyInBothDirectionsWhenInstalledAndIgnoresUninstalledNoOp() {
    val chosen = setOf(ExtraIcon.SCENE.packageName)
    val sceneTarget = IconPackComponent(ExtraIcon.SCENE.packageName, ExtraIcon.SCENE.activity)
    val applied = source.copy(generation = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      considered = setOf(target.flattened, sceneTarget.flattened), extraIconPackages = chosen))
    val base = source.copy(generation = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      considered = setOf(target.flattened, sceneTarget.flattened)))
    // Installed ExtraIcon triggers update in both directions (enable & disable).
    assertTrue(iconPackNeedsUpdate(pack, base, listOf(target, sceneTarget), SystemIconFallback.DEFAULT,
      emptySet(), extraIconPackages = chosen))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target, sceneTarget), SystemIconFallback.DEFAULT,
      emptySet(), extraIconPackages = chosen))
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target, sceneTarget), SystemIconFallback.DEFAULT, emptySet()))

    // Uninstalled ExtraIcon not applied in the archive is a no-op until the app is installed.
    assertFalse(iconPackNeedsUpdate(pack, base, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), extraIconPackages = chosen))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT, emptySet()))
    // Once the user later installs the already-opted-in ExtraIcon app, new coverage is detected.
    val preEnabled = source.copy(generation = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      considered = setOf(target.flattened),
      extraIconPackages = chosen,
    ))
    val afterInstall = assessIconPackUpdate(
      pack = pack,
      source = preEnabled,
      targets = listOf(target, sceneTarget),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      extraIconPackages = chosen,
    )
    assertTrue(afterInstall.updateNeeded)
    assertEquals(1, afterInstall.newCoverageCount)
  }

  @Test fun layeredExtraArtworkRequestsAnUpdateOnlyForSelectedEligibleApps() {
    fun needs(icon: ExtraIcon, schema: Int, installed: Boolean = true,
      preserved: Boolean = false, custom: Boolean = false): Boolean {
      val component = IconPackComponent(icon.packageName)
      val selected = setOf(icon.packageName)
      val originals = if (preserved) selected else emptySet()
      val applied = source.copy(generation = IconGenerationManifest(schemaVersion = schema,
        considered = setOf(component.flattened), extraIconPackages = selected,
        extraIconStyle = os.kei.hyper.home.iconpack.ExtraIconStyle.CLASSIC_ADAPTIVE,
        preservedIconPackages = originals))
      return iconPackNeedsUpdate(pack, applied, if (installed) listOf(component) else emptyList(),
        SystemIconFallback.DEFAULT, emptySet(), extraIconPackages = selected,
        extraIconStyle = os.kei.hyper.home.iconpack.ExtraIconStyle.CLASSIC_ADAPTIVE,
        preservedPackages = originals,
        customizedPackages = if (custom) selected else emptySet())
    }
    for (icon in listOf(ExtraIcon.KEY_ATTESTATION, ExtraIcon.VPN_HOTSPOT, ExtraIcon.FILEYAN)) {
      assertTrue(needs(icon, 19))
      assertFalse(needs(icon, IconGenerationManifest.CURRENT_SCHEMA))
      assertFalse(needs(icon, 19, installed = false))
      assertFalse(needs(icon, 19, preserved = true))
      assertFalse(needs(icon, 19, custom = true))
    }
    assertFalse(needs(ExtraIcon.MT, 19))
  }

  @Test fun fullBleedPaddingRequiresRegenerationIndependentlyOfGenericColoring() {
    fun applied(generic: Boolean, inset: Boolean) = source.copy(generation =
      IconGenerationManifest(schemaVersion = IconGenerationManifest.CURRENT_SCHEMA, considered = setOf(target.flattened),
        monetUnadaptedIcons = generic, monetFullBleedIconPadding = inset))
    assertTrue(iconPackNeedsUpdate(pack, applied(true, false), listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = true, monetFullBleedIconPadding = true))
    assertTrue(iconPackNeedsUpdate(pack, applied(true, true), listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = true, monetFullBleedIconPadding = false))
    assertFalse(iconPackNeedsUpdate(pack, applied(true, true), listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = true, monetFullBleedIconPadding = true))
    assertTrue(iconPackNeedsUpdate(pack, applied(false, false), listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = false, monetFullBleedIconPadding = true))
    assertTrue(iconPackNeedsUpdate(pack, applied(false, true), listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = false, monetFullBleedIconPadding = false))
  }

  @Test fun colorOsMonochromeGeometryUpgradeRequiresReapplyWithoutGenericColoring() {
    for (schema in listOf(12, 13, 14)) {
      val current = source.copy(generation = IconGenerationManifest(schemaVersion = schema,
        colorOsPackages = setOf(target.packageName), considered = setOf(target.flattened)))
      assertEquals(schema < 14, iconPackNeedsUpdate(pack, current, listOf(target),
        SystemIconFallback.DEFAULT, emptySet(), monetUnadaptedIcons = false))
    }
    assertFalse(iconPackNeedsUpdate(pack, source.copy(generation = IconGenerationManifest(
      schemaVersion = 12, considered = setOf(target.flattened))), listOf(target),
      SystemIconFallback.DEFAULT, emptySet(), monetUnadaptedIcons = false))
  }

  @Test fun genericMonetLayerGeometryUpgradeRequiresReapplyOnce() {
    for (format in listOf(pack.format, IconPackFormat.MIUI_ICONS)) {
      val isNative = format == IconPackFormat.MIUI_ICONS
      for (schema in listOf(18, 21, 22, 23, 24, 30, IconGenerationManifest.CURRENT_SCHEMA)) {
        val current = source.copy(generation =
          IconGenerationManifest(schemaVersion = schema, monetUnadaptedIcons = true,
            considered = setOf(target.flattened)))
        val expected = schema < IconGenerationManifest.LAYERED_MONET_SCHEMA ||
          (isNative && schema < IconGenerationManifest.CLASSIC_FALLBACK_VIEWPORT_SCHEMA)
        assertEquals("format=$format schema=$schema",
          expected,
          iconPackNeedsUpdate(pack.copy(format = format), current, listOf(target), SystemIconFallback.DEFAULT,
            emptySet(), monetUnadaptedIcons = true))
      }
    }
  }

  @Test fun classicViewportUpgradeOnlyRefreshesOlderClassicOrNativeGenericMonetOutput() {
    val fallbacks = SystemIconFallback.entries + SystemIconFallback.perfect("HyperOS4")
    val formats = listOf(IconPackFormat.INSTALLED_APK, IconPackFormat.MIUI_ICONS, IconPackFormat.MIUI_MTZ)
    for (format in formats) {
      val candidatePack = pack.copy(format = format)
      val isNative = format == IconPackFormat.MIUI_ICONS || format == IconPackFormat.MIUI_MTZ
      for (fallback in fallbacks) for (monet in listOf(false, true)) for (schema in listOf(30, 31)) {
        val current = source.copy(
          nativeNames = setOf(target.packageName),
          buildSource = IconBuildInventory.sourceIdentity(candidatePack.copy(id = fallback.sourceId(candidatePack.id))),
          systemFallback = SystemIconFallbackManifest(fallback, emptySet()),
          generation = IconGenerationManifest(schemaVersion = schema, monetUnadaptedIcons = monet))
        assertEquals("format=$format ${fallback.name}, Monet=$monet, schema=$schema",
          schema == 30 && (fallback == SystemIconFallback.CLASSIC || (monet && isNative)),
          iconPackNeedsUpdate(candidatePack, current, listOf(target), fallback, emptySet(), monetUnadaptedIcons = monet))
      }
    }
  }

  @Test fun coverageUpgradeRefreshesOldPacksOnlyWhenColoringIsEnabled() {
    for (format in listOf(IconPackFormat.MIUI_MTZ, IconPackFormat.MIUI_ICONS, IconPackFormat.INSTALLED_APK)) {
      for (schema in listOf(15, IconGenerationManifest.CURRENT_SCHEMA)) {
        for (enabled in listOf(false, true)) {
          val current = source.copy(generation = IconGenerationManifest(schemaVersion = schema,
            monetUnadaptedIcons = enabled, considered = setOf(target.flattened)))
          assertEquals(enabled && schema == 15,
            iconPackNeedsUpdate(pack.copy(format = format), current, listOf(target),
              SystemIconFallback.DEFAULT, emptySet(), monetUnadaptedIcons = enabled))
        }
      }
    }
  }

  @Test fun genericMonetSettingChangesRequireRegenerationInBothDirections() {
    val enabled = source.copy(generation =
      IconGenerationManifest(schemaVersion = 11, monetUnadaptedIcons = true))
    assertTrue(iconPackNeedsUpdate(pack, source, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = true))
    assertTrue(iconPackNeedsUpdate(pack, enabled, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), monetUnadaptedIcons = false))
  }
  private val target = IconPackComponent("os.test.app", "os.test.app.Main")
  private val entry = IconPackEntry("mapped", component = target)
  private val pack = IconPackDescriptor("apk:os.test.icons", "Icons", IconPackFormat.INSTALLED_APK,
    IconPackSource.Installed("os.test.icons", 1, 100), listOf(entry))
  private val source = IconBrowserSource("revision", pack,
    mapOf(target.packageName to entry), emptySet(), emptySet(), nativeNames = emptySet())

  private fun needed(current: IconBrowserSource = source, original: IconPackDescriptor = pack,
    mappings: RecommendedIconMappings = RecommendedIconMappings()) =
    iconPackNeedsUpdate(original, current, listOf(target), SystemIconFallback.DEFAULT, emptySet(),
      recommendedMappings = mappings)

  @Test fun customChangesInEitherDirectionRequireReapplyAndOverrideStalePreservation() {
    val identity = "a".repeat(64)
    val generation = IconGenerationManifest(schemaVersion = 10, customIconIdentity = identity)
    val applied = source.copy(generation = generation)
    fun changed(current: IconBrowserSource, saved: String?) =
      iconPackNeedsUpdate(pack, current, listOf(target), SystemIconFallback.DEFAULT, emptySet(),
        preservedPackages = setOf(target.packageName), customizedPackages = setOf(target.packageName),
        customIconIdentity = saved)
    assertFalse(changed(applied, identity))
    assertTrue(changed(source, identity))
    assertTrue(changed(applied, "b".repeat(64)))
    assertTrue(changed(applied, null))
  }

  @Test fun mappingChangesInEitherDirectionNeedRegenerationAndMatchingSettingsStayClean() {
    val preserved = setOf("os.test.preserved")
    val adaptations = mapOf(target.flattened to "a".repeat(64))
    val base = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      considered = setOf(target.flattened), nativeAdaptations = adaptations,
      installedOnly = true, completeSystemIconConfig = true,
      activeLauncherTargets = setOf(target.flattened), preservedIconPackages = preserved)
    fun needsUpdate(applied: IconBrowserSource, selected: RecommendedIconMappings) =
      iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT, emptySet(),
        nameMatching = true, colorOsForOtherPacks = true, nativeAdaptations = adaptations,
        installedOnly = true, completeSystemIconConfig = true, preservedPackages = preserved,
        recommendedMappings = selected) {
        fail("Fully covered targets must not retry completion when comparing mapping metadata")
        false
      }
    for (savedBits in 0..7) {
      val saved = RecommendedIconMappings.fromBits(savedBits)
      val applied = source.copy(nativeNames = setOf(target.packageName),
        systemFallback = SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet(),
          nameMatching = true, colorOsFallback = true),
        generation = IconGenerationManifest.decode(base.copy(recommendedMappings = saved).encode()))
      assertFalse(needsUpdate(applied, saved))
      for (selectedBits in 0..7) {
        val selected = RecommendedIconMappings.fromBits(selectedBits)
        assertEquals("saved=$savedBits selected=$selectedBits",
          saved != selected, needsUpdate(applied, selected))
        val regenerated = applied.copy(generation = IconGenerationManifest.decode(
          base.copy(recommendedMappings = selected).encode()))
        assertFalse("saved=$savedBits selected=$selectedBits", needsUpdate(regenerated, selected))
      }
    }
  }

  @Test fun legacyMetadataRetainsOldChoicesAndRequiresUpdateForNewPhoneRecommendation() {
    val legacy = IconGenerationManifest.decode(
      "KeiHomeIconGeneration7\nscope\tall\nshape\toriginal\nmask\toriginal\n".toByteArray(Charsets.UTF_8))
    assertEquals(7, legacy.schemaVersion)
    for (generation in listOf(null, legacy)) {
      for (names in listOf(setOf(target.packageName), null)) {
        val applied = source.copy(
          nativeNames = names,
          generation = generation,
          systemFallback = SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet(), colorOsFallback = false),
        )
        assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT,
          emptySet(), recommendedMappings =
            if (generation == null) RecommendedIconMappings() else RecommendedIconMappings.LEGACY))
        val previous = generation?.recommendedMappings ?: RecommendedIconMappings()
        // Without ColorOS fallback, bits 1 (telegram) & 2 (phone) trigger updates, while bit 0 (colorOsThemeStores) is a no-op.
        for (bits in listOf(2, 4, 6).filter { (it and 6) != (previous.bits and 6) }) {
          val selected = RecommendedIconMappings.fromBits(bits)
          assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT,
            emptySet(), recommendedMappings = selected))
          val regenerated = applied.copy(generation = IconGenerationManifest.decode(
            IconGenerationManifest(recommendedMappings = selected).encode()))
          assertFalse(iconPackNeedsUpdate(pack, regenerated, listOf(target), SystemIconFallback.DEFAULT,
            emptySet(), recommendedMappings = selected))
        }
      }
    }
    // With ColorOS fallback enabled, toggling colorOsThemeStores triggers an update.
    val withColorOs = source.copy(
      nativeNames = setOf(target.packageName),
      systemFallback = SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet(), colorOsFallback = true),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        recommendedMappings = RecommendedIconMappings(colorOsThemeStores = true),
      ),
    )
    assertTrue(iconPackNeedsUpdate(
      pack = pack,
      source = withColorOs,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
      recommendedMappings = RecommendedIconMappings(colorOsThemeStores = false),
    ))
    // Without ColorOS pack or ColorOS fallback, toggling colorOsThemeStores alone is a no-op.
    val nonColorOs = source.copy(
      nativeNames = setOf(target.packageName),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        recommendedMappings = RecommendedIconMappings(colorOsThemeStores = true),
      ),
    )
    assertFalse(iconPackNeedsUpdate(
      pack = pack,
      source = nonColorOs,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      colorOsForOtherPacks = false,
      recommendedMappings = RecommendedIconMappings(colorOsThemeStores = false),
    ))
  }

  @Test fun matchingDisabledTelegramSettingDoesNotTurnNewChannelIntoAnUpdateTask() {
    val donor = IconPackComponent("org.telegram.messenger")
    val beta = IconPackComponent("org.telegram.messenger.beta", "org.telegram.messenger.DefaultIcon")
    val donorEntry = entry.copy(component = donor,
      light = IconPackArtwork.Resource(IconDrawableName("telegram", "drawable")),
      dark = IconPackArtwork.Resource(IconDrawableName("telegram_night", "drawable")))
    val original = pack.copy(entries = listOf(donorEntry))
    val selected = RecommendedIconMappings(telegramChannels = false)
    val applied = source.copy(pack = original, nativeNames = setOf(donor.packageName),
      generation = IconGenerationManifest(recommendedMappings = selected))
    assertFalse(iconPackNeedsUpdate(original, applied, listOf(beta),
      SystemIconFallback.DEFAULT, emptySet(), recommendedMappings = selected) {
      fail("Disabled channel mapping must not make a missing channel eligible for completion")
      true
    })
    val enabled = applied.copy(generation = IconGenerationManifest())
    assertTrue(iconPackNeedsUpdate(original, enabled, listOf(beta),
      SystemIconFallback.DEFAULT, emptySet(), recommendedMappings = RecommendedIconMappings()) { true })
    val regenerated = enabled.copy(generation = IconGenerationManifest(considered = setOf(beta.flattened)))
    assertFalse(iconPackNeedsUpdate(original, regenerated, listOf(beta),
      SystemIconFallback.DEFAULT, emptySet(), recommendedMappings = RecommendedIconMappings()))
  }

  @Test fun stockPreviewFallbackDoesNotHideMissingMappedArtwork() { assertTrue(needed()) }
  @Test fun unavailableStaticArtworkDoesNotCreateAnUnresolvableNotice() {
    assertFalse(iconPackNeedsUpdate(pack, source, listOf(target), SystemIconFallback.DEFAULT, emptySet()) { false })
  }
  @Test fun coveredComponentClearsNotice() {
    assertFalse(needed(source.copy(nativeNames = setOf(target.className!!))))
  }
  @Test fun deliberatelyUncoveredUserAppIsNotAnUpdateTask() {
    assertFalse(needed(original = pack.copy(entries = emptyList())))
  }
  @Test fun newlyInstalledOfficialChannelUsesTheVerifiedCompletionEligibility() {
    val donor = IconPackComponent("org.telegram.messenger")
    val beta = IconPackComponent("org.telegram.messenger.beta", "org.telegram.messenger.DefaultIcon")
    val artwork = IconPackArtwork.Resource(IconDrawableName("telegram", "drawable"))
    val mapped = entry.copy(component = donor, light = artwork,
      dark = IconPackArtwork.Resource(IconDrawableName("telegram_night", "drawable")))
    val original = pack.copy(entries = listOf(mapped))
    val applied = source.copy(pack = original, nativeNames = setOf(donor.packageName))
    assertTrue(iconPackNeedsUpdate(original, applied, listOf(beta),
      SystemIconFallback.DEFAULT, emptySet()) { true })
    assertFalse(iconPackNeedsUpdate(original.copy(entries = listOf(mapped.copy(dark = null))), applied,
      listOf(beta), SystemIconFallback.DEFAULT, emptySet()) { true })
  }
  @Test fun unknownInventoryDoesNotInventMissingIcons() {
    assertFalse(needed(source.copy(nativeNames = null)))
  }
  @Test fun installedSourceVersionChangeIsComparedWithAppliedModule() {
    val stamp = IconBuildInventory.sourceIdentity(pack.copy(
      id = SystemIconFallback.DEFAULT.sourceId(pack.id)))
    val current = source.copy(nativeNames = setOf(target.packageName), buildSource = stamp)
    assertFalse(needed(current))
    assertTrue(needed(current, pack.copy(source = IconPackSource.Installed("os.test.icons", 2, 200))))
  }
  @Test fun coveredLegacyFallbackNeedsOneRegenerationAfterNativeFallbackFixes() {
    for (version in 1..5) {
      val legacy = IconBuildInventory.sourceIdentity(pack.copy(
        id = "${pack.id}:system-fallback-v$version:DEFAULT"))
      val applied = source.copy(nativeNames = setOf(target.packageName), buildSource = legacy)
      assertTrue(needed(applied))
      val regenerated = applied.copy(buildSource = IconBuildInventory.sourceIdentity(pack.copy(
        id = SystemIconFallback.DEFAULT.sourceId(pack.id))))
      assertFalse(needed(regenerated))
    }
  }
  @Test fun fallbackPreferenceDifferenceNeedsRegeneration() {
    assertTrue(needed(source.copy(nativeNames = setOf(target.packageName),
      systemFallback = SystemIconFallbackManifest(SystemIconFallback.CLASSIC, setOf(target.packageName)))))
  }
  @Test fun nameMatchingToggleNeedsRegenerationOnlyForConvertedPacks() {
    val covered = source.copy(nativeNames = setOf(target.packageName),
      systemFallback = SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet()))
    assertTrue(iconPackNeedsUpdate(pack, covered, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), nameMatching = true))
    val nameMatched = covered.copy(systemFallback = covered.systemFallback!!.copy(nameMatching = true))
    assertTrue(iconPackNeedsUpdate(pack, nameMatched, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), nameMatching = false))
    assertFalse(iconPackNeedsUpdate(pack.copy(format = IconPackFormat.MIUI_ICONS), covered,
      listOf(target), SystemIconFallback.DEFAULT, emptySet(), nameMatching = true))
  }
  @Test fun changingExternalColorOsFallbackRequiresAnUpdatedAppliedCopy() {
    val current = source.copy(nativeNames = setOf(target.packageName), systemFallback =
      SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet()))
    assertTrue(iconPackNeedsUpdate(pack, current, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), colorOsForOtherPacks = true))
    val enabled = current.copy(systemFallback = current.systemFallback!!.copy(colorOsFallback = true))
    assertFalse(iconPackNeedsUpdate(pack, enabled, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), colorOsForOtherPacks = true))
    assertTrue(iconPackNeedsUpdate(pack, enabled, listOf(target), SystemIconFallback.DEFAULT, emptySet()))
  }
  @Test fun legacyBuiltinIdDoesNotTriggerFalseUpdateNoticeAfterStorageUpgrade() {
    val legacyId = "b".repeat(64)
    val currentId = "c".repeat(64)
    val upgradedPack = pack.copy(
      id = currentId,
      format = IconPackFormat.CLASSIC_ZIP,
      source = IconPackSource.Builtin(
        BuiltinIconPack("coloros-classic-art-on", currentId, emptySet(), legacyIds = setOf(legacyId)) { _, _, _, _ -> byteArrayOf() },
      ),
      builtinKey = "coloros-classic-art-on",
    )
    val legacyPack = pack.copy(
      id = legacyId,
      format = IconPackFormat.CLASSIC_ZIP,
      source = IconPackSource.Builtin(
        BuiltinIconPack("coloros-classic-art-on", legacyId, emptySet()) { _, _, _, _ -> byteArrayOf() },
      ),
      builtinKey = "coloros-classic-art-on",
    )
    val legacyStamp = IconBuildInventory.sourceIdentity(legacyPack.copy(
      id = SystemIconFallback.DEFAULT.sourceId(legacyId),
    ))
    val unrelatedStamp = IconBuildInventory.sourceIdentity(legacyPack.copy(
      id = SystemIconFallback.DEFAULT.sourceId("d".repeat(64)),
      source = IconPackSource.Builtin(
        BuiltinIconPack("coloros-classic-art-on", "d".repeat(64), emptySet()) { _, _, _, _ -> byteArrayOf() },
      ),
    ))
    val applied = source.copy(
      pack = upgradedPack,
      nativeNames = setOf(target.packageName),
      buildSource = legacyStamp,
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
      ),
    )
    assertFalse(iconPackNeedsUpdate(upgradedPack, applied, listOf(target), SystemIconFallback.DEFAULT, emptySet()))
    assertTrue(iconPackNeedsUpdate(upgradedPack, applied.copy(buildSource = unrelatedStamp), listOf(target), SystemIconFallback.DEFAULT, emptySet()))
  }

  @Test fun alreadyConsideredUnrenderableTargetsDoNotCauseAnEndlessUpdateNotice() {
    val applied = source.copy(generation = IconGenerationManifest(considered = setOf(target.flattened)))
    assertFalse(needed(applied))
    val newTarget = IconPackComponent("os.test.new", "os.test.new.Main")
    val updatedPack = pack.copy(entries = pack.entries + entry.copy(key = "new", component = newTarget))
    assertTrue(iconPackNeedsUpdate(updatedPack, applied, listOf(newTarget), SystemIconFallback.DEFAULT, emptySet()))
  }

  @Test fun legacyGenerationNeedsOneUpdateThenClearsForEitherSelectedScope() {
    val legacy = IconGenerationManifest.decode(
      "KeiHomeIconGeneration1\ntarget\t${target.flattened}\n".toByteArray(Charsets.UTF_8))
    val applied = source.copy(generation = legacy)
    for (installedOnly in listOf(false, true)) {
      assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), installedOnly = installedOnly))
      val updated = applied.copy(generation = IconGenerationManifest.decode(
        legacy.copy(schemaVersion = 7, installedOnly = installedOnly,
          recommendedMappings = RecommendedIconMappings.LEGACY).encode()))
      assertFalse(iconPackNeedsUpdate(pack, updated, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), installedOnly = installedOnly, recommendedMappings = RecommendedIconMappings.LEGACY))
    }
  }

  @Test fun componentFilenamePolicyRequiresOneRegenerationWithoutRewritingNativeImports() {
    val old = source.copy(nativeNames = setOf(target.packageName),
      generation = IconGenerationManifest(schemaVersion = 4))
    assertTrue(needed(old))
    assertFalse(needed(old.copy(generation = IconGenerationManifest())))
    assertFalse(needed(old, pack.copy(format = IconPackFormat.MIUI_ICONS), RecommendedIconMappings.LEGACY))
  }

  @Test fun schemaFiveNeedsOneSnapshotRegenerationAndNativeImportsKeepTheirPolicy() {
    val old = source.copy(nativeNames = setOf(target.packageName),
      generation = IconGenerationManifest(schemaVersion = 5, considered = setOf(target.flattened)))
    assertTrue(needed(old))
    val updated = old.copy(generation = IconGenerationManifest(
      considered = setOf(target.flattened), activeLauncherTargets = setOf(target.flattened)))
    assertFalse(needed(updated))
    for (format in listOf(IconPackFormat.MIUI_ICONS, IconPackFormat.MIUI_MTZ)) {
      assertFalse(needed(old, pack.copy(format = format), RecommendedIconMappings.LEGACY))
    }
  }

  @Test fun activeAliasSwitchBypassesPackageCoverageAndPreviouslyConsideredAliasesThenClears() {
    val first = IconPackComponent("os.test.app", "os.foreign.LauncherAndroid")
    val second = first.copy(className = "os.foreign.LauncherApple")
    val snapshot = IconGenerationManifest(
      considered = setOf(first.flattened, second.flattened),
      activeLauncherTargets = setOf(first.flattened))
    val applied = source.copy(nativeNames = setOf(first.packageName), generation = snapshot)
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(second), SystemIconFallback.DEFAULT,
      emptySet()) { fail("An alias switch must not be hidden by coverage or retried rendering"); false })
    val regenerated = applied.copy(generation = IconGenerationManifest.decode(
      snapshot.copy(activeLauncherTargets = setOf(second.flattened)).encode()))
    assertFalse(iconPackNeedsUpdate(pack, regenerated, listOf(second),
      SystemIconFallback.DEFAULT, emptySet()))
  }

  @Test fun addingOrRemovingAnEnabledAliasRequiresRegenerationEvenWithComponentCoverage() {
    val first = IconPackComponent("os.test.app", "os.foreign.First")
    val second = first.copy(className = "os.foreign.Second")
    val applied = source.copy(
      nativeNames = setOf(nativeLauncherActivityName(first)!!, nativeLauncherActivityName(second)!!),
      generation = IconGenerationManifest(
        considered = setOf(first.flattened, second.flattened),
        activeLauncherTargets = setOf(first.flattened, second.flattened)))
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(first), SystemIconFallback.DEFAULT, emptySet()))
    val single = applied.copy(generation = applied.generation!!.copy(
      activeLauncherTargets = setOf(first.flattened)))
    assertTrue(iconPackNeedsUpdate(pack, single, listOf(first, second),
      SystemIconFallback.DEFAULT, emptySet()))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(second, first, first),
      SystemIconFallback.DEFAULT, emptySet()))
  }

  @Test fun aliasComparisonUsesPackageIdentityAndIgnoresPackagesWithoutManagedOutput() {
    val first = IconPackComponent("os.test.app", "os.foreign.Shared")
    val second = first.copy(className = "os.foreign.Other")
    val otherPackage = IconPackComponent("os.test.other", first.className)
    val snapshot = IconGenerationManifest(
      considered = setOf(first.flattened, second.flattened, otherPackage.flattened),
      activeLauncherTargets = setOf(first.flattened, otherPackage.flattened))
    val applied = source.copy(generation = snapshot,
      nativeNames = setOf(nativeLauncherActivityName(otherPackage)!!))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(second, otherPackage),
      SystemIconFallback.DEFAULT, emptySet()) { fail("Unmanaged packages must not retry rendering"); false })
    // Preview entries and stock/legacy class names are not canonical generated output ownership.
    for (names in listOf(emptySet(), setOf(first.className!!))) {
      assertFalse(iconPackNeedsUpdate(pack, applied.copy(nativeNames = names), listOf(second, otherPackage),
        SystemIconFallback.DEFAULT, emptySet()))
    }
  }

  @Test fun aliasSnapshotDoesNotInventChangesForNewInstallsUninstallsOrPackageOnlyTargets() {
    val first = IconPackComponent("os.test.app", "os.foreign.First")
    val other = IconPackComponent("os.test.other", "os.foreign.Other")
    val snapshot = IconGenerationManifest(activeLauncherTargets = setOf(first.flattened))
    val applied = source.copy(nativeNames = setOf(first.packageName, other.packageName), generation = snapshot)
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(first, other),
      SystemIconFallback.DEFAULT, emptySet()))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(other),
      SystemIconFallback.DEFAULT, emptySet()))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(first, IconPackComponent(first.packageName)),
      SystemIconFallback.DEFAULT, emptySet()))
    assertFalse(iconPackNeedsUpdate(pack, applied.copy(nativeNames = null), listOf(first.copy(className = "os.foreign.New")),
      SystemIconFallback.DEFAULT, emptySet()))
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(IconPackComponent(first.packageName)),
      SystemIconFallback.DEFAULT, emptySet()))
  }

  @Test fun nativeImportsDoNotApplyConvertedAliasSnapshotPolicy() {
    val next = target.copy(className = "os.foreign.Next")
    val applied = source.copy(nativeNames = setOf(target.packageName), generation = IconGenerationManifest(
      activeLauncherTargets = setOf(target.flattened)))
    for (format in listOf(IconPackFormat.MIUI_ICONS, IconPackFormat.MIUI_MTZ)) {
      assertFalse(iconPackNeedsUpdate(pack.copy(format = format), applied, listOf(next),
        SystemIconFallback.DEFAULT, emptySet()))
    }
  }

  @Test fun shapePolicyChangesAndVersionTwoResourcesNeedOneUpdateWithoutAnEndlessNotice() {
    val old = source.copy(generation = IconGenerationManifest(
      considered = setOf(target.flattened), schemaVersion = 2))
    assertTrue(iconPackNeedsUpdate(pack, old, listOf(target), SystemIconFallback.DEFAULT, emptySet()))
    for (enabled in listOf(false, true)) {
      val current = old.copy(generation = IconGenerationManifest(
        considered = setOf(target.flattened), completeSystemIconConfig = enabled))
      assertFalse(iconPackNeedsUpdate(pack, current, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), completeSystemIconConfig = enabled))
      assertTrue(iconPackNeedsUpdate(pack, current, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), completeSystemIconConfig = !enabled))
    }
  }

  @Test fun changingInstalledOnlyInEitherDirectionNeedsOneUpdateThenClears() {
    for (previous in listOf(false, true)) {
      val manifest = IconGenerationManifest(considered = setOf(target.flattened), installedOnly = previous)
      val applied = source.copy(generation = manifest)
      assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), installedOnly = previous))
      assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), installedOnly = !previous))
      val updated = applied.copy(generation = IconGenerationManifest.decode(
        manifest.copy(installedOnly = !previous).encode()))
      assertFalse(iconPackNeedsUpdate(pack, updated, listOf(target), SystemIconFallback.DEFAULT,
        emptySet(), installedOnly = !previous))
    }
  }

  @Test fun inventoryWithoutGenerationKeepsDefaultScopeButUpdatesWhenInstalledOnlyIsEnabled() {
    val applied = source.copy(nativeNames = setOf(target.packageName))
    assertFalse(needed(applied))
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), installedOnly = true))
    val updated = applied.copy(generation = IconGenerationManifest(installedOnly = true))
    assertFalse(iconPackNeedsUpdate(pack, updated, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), installedOnly = true))
  }

  @Test fun installedOnlyStillDetectsANewlyInstalledMappedTargetAndClearsAfterGeneration() {
    val newTarget = IconPackComponent("os.test.new", "os.test.new.Main")
    val original = pack.copy(entries = pack.entries + entry.copy(key = "new", component = newTarget))
    val manifest = IconGenerationManifest(considered = setOf(target.flattened), installedOnly = true)
    val applied = source.copy(generation = manifest)
    assertFalse(iconPackNeedsUpdate(original, applied, listOf(target), SystemIconFallback.DEFAULT,
      emptySet(), installedOnly = true))
    val installedTargets = listOf(target, newTarget)
    assertTrue(iconPackNeedsUpdate(original, applied, installedTargets, SystemIconFallback.DEFAULT,
      emptySet(), installedOnly = true))
    val updated = applied.copy(generation = IconGenerationManifest.decode(
      manifest.copy(considered = manifest.considered + newTarget.flattened).encode()))
    assertFalse(iconPackNeedsUpdate(original, updated, installedTargets, SystemIconFallback.DEFAULT,
      emptySet(), installedOnly = true))
  }

  @Test fun officialAdaptationChangesReopenTheAppliedGenerationWithoutReactingToUnchangedPixels() {
    val applied = source.copy(nativeNames = setOf(target.packageName), generation = IconGenerationManifest(
      nativeAdaptations = mapOf(target.flattened to "none")))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT, emptySet(),
      nativeAdaptations = mapOf(target.flattened to "none")))
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT, emptySet(),
      nativeAdaptations = mapOf(target.flattened to "a".repeat(64))))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), SystemIconFallback.DEFAULT, emptySet(),
      nativeAdaptations = mapOf("os.other.app" to "a".repeat(64))))
  }

  @Test fun perfectStyleChangesRequireRegeneration() {
    val selected = SystemIconFallback.perfect("HyperOS4")
    val applied = source.copy(nativeNames = setOf(target.packageName),
      systemFallback = SystemIconFallbackManifest(selected, emptySet()))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet()))
    assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target),
      SystemIconFallback.perfect("Material You"), emptySet()))
    assertTrue(needed(applied))
    assertTrue(iconPackNeedsUpdate(pack, source.copy(nativeNames = setOf(target.packageName),
      systemFallback = SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet())),
      listOf(target), selected, emptySet()))
  }

  @Test fun perfectArchiveChangeRequiresUpdateEvenForCoveredOrUnknownInventory() {
    val selected = SystemIconFallback.perfect("HyperOS4")
    val previous = "a".repeat(64)
    val current = "b".repeat(64)
    for (names in listOf(setOf(target.packageName), null)) {
      val applied = source.copy(nativeNames = names, systemFallback =
        SystemIconFallbackManifest(selected, emptySet(), perfectSource = previous))
      assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet(),
        perfectSource = previous))
      assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet(),
        perfectSource = current))
      val updated = applied.copy(systemFallback = applied.systemFallback!!.copy(perfectSource = current))
      assertFalse(iconPackNeedsUpdate(pack, updated, listOf(target), selected, emptySet(),
        perfectSource = current))
      assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet()))
    }
  }

  @Test fun localPerfectSourceAddsProvenanceToLegacyAppliedFallbacks() {
    val selected = SystemIconFallback.perfect("HyperOS4")
    for (manifest in listOf(null, SystemIconFallbackManifest(selected, emptySet()))) {
      val applied = source.copy(nativeNames = setOf(target.packageName), systemFallback = manifest)
      assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet()))
      assertTrue(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet(),
        perfectSource = "a".repeat(64)))
    }
  }

  @Test fun nativeFallbacksIgnorePerfectSourceChanges() {
    for (fallback in SystemIconFallback.entries) {
      val applied = source.copy(nativeNames = setOf(target.packageName),
        systemFallback = SystemIconFallbackManifest(fallback, emptySet()))
      assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), fallback, emptySet(),
        perfectSource = "b".repeat(64)))
    }
  }

  @Test fun perfectTargetsIncludeUserAppsAndRespectCompletedInventoryWithoutRepeatedUpdates() {
    val selected = SystemIconFallback.perfect("HyperOS4")
    val unmapped = pack.copy(entries = emptyList())
    for (considered in listOf(emptySet(), setOf(target.flattened))) {
      val applied = source.copy(entries = emptyMap(),
        systemFallback = SystemIconFallbackManifest(selected, emptySet()),
        generation = IconGenerationManifest(considered = considered))
      var attempts = 0
      assertEquals(considered.isEmpty(), iconPackNeedsUpdate(unmapped, applied, listOf(target), selected,
        setOf(target.packageName)) { attempts++; true })
      assertEquals(if (considered.isEmpty()) 1 else 0, attempts)
      assertFalse(iconPackNeedsUpdate(unmapped, applied, listOf(target), selected,
        setOf(target.packageName)) { false })
      assertEquals(considered.isEmpty(),
        iconPackNeedsUpdate(unmapped, applied, listOf(target), selected, emptySet()))
      val updated = applied.copy(nativeNames = setOf(target.packageName))
      assertFalse(iconPackNeedsUpdate(unmapped, updated, listOf(target), selected,
        setOf(target.packageName)) { fail("Covered Perfect target must not be retried"); true })
    }
  }

  @Test fun perfectConsideredUserTargetsRetainTheirExistingUpdateBehavior() {
    val selected = SystemIconFallback.perfect("HyperOS4")
    val applied = source.copy(generation = IconGenerationManifest(considered = setOf(target.flattened)),
      systemFallback = SystemIconFallbackManifest(selected, emptySet()))
    assertFalse(iconPackNeedsUpdate(pack, applied, listOf(target), selected, emptySet()) {
      fail("Previously considered user target must not be retried"); true
    })
    assertTrue(iconPackNeedsUpdate(pack, applied.copy(generation = null),
      listOf(target), selected, emptySet()))
  }

  @Test fun colorOsFallbackUpgradeRequiresReapplyForNightTintUntilSchema34() {
    val colorOsPack = pack.copy(
      colorOsProfile = ColorOsPackProfile(file = null, maskPath = "coloros-mask.png", icons = emptyMap()),
    )
    for (schema in listOf(24, 25, 26, IconGenerationManifest.COLOR_OS_PLATE_FALLBACK_SCHEMA, 32, 33, IconGenerationManifest.CURRENT_SCHEMA)) {
      val current = source.copy(generation = IconGenerationManifest(
        schemaVersion = schema,
        considered = setOf(target.flattened),
      ))
      assertEquals("schema=$schema", schema < IconGenerationManifest.COLOR_OS_TINTED_FALLBACK_SCHEMA,
        iconPackNeedsUpdate(colorOsPack, current, listOf(target),
          SystemIconFallback.DEFAULT, emptySet(), monetUnadaptedIcons = false))
    }
  }

  @Test fun ordinaryColorOsCanUseItsActualFallbackPaletteWithoutEnablingInspiration() {
    assertTrue(colorOsPaletteLocked(true, null))
    assertTrue(colorOsPaletteLocked(true, emptySet()))
    assertFalse(colorOsPaletteLocked(true, setOf("com.apple.android.music")))
    assertFalse(colorOsPaletteLocked(false, emptySet()))
  }

  @Test fun standalonePerfectPackSuppressesSelfFallbackWithoutTriggeringUpdateLoop() {
    val perfectPack = IconPackDescriptor(
      id = "imported:perfect-pack",
      displayName = "Perfect Icons",
      format = IconPackFormat.MIUI_ICONS,
      source = IconPackSource.Imported(StoredIconPack(
        id = "perfect-pack",
        originalName = "perfect.zip",
        importedAt = 100L,
        format = IconPackFormat.MIUI_ICONS,
        originalFile = java.io.File("/tmp/perfect.zip"),
        iconsFile = java.io.File("/tmp/perfect.icons"),
        storedBytes = 1024L,
        nativeIconsSha256 = "0".repeat(64),
        generatedBy = GeneratedPackProducer.PERFECT,
      )),
      entries = emptyList(),
    )
    val selectedPerfect = SystemIconFallback.perfect("HyperOS4")
    assertNull(selectedPerfect.effectiveFor(perfectPack))
    assertEquals(SystemIconFallback.DEFAULT, SystemIconFallback.DEFAULT.effectiveFor(perfectPack))
    assertEquals(selectedPerfect, selectedPerfect.effectiveFor(pack))

    val applied = source.copy(
      pack = perfectPack,
      entries = emptyMap(),
      nativeNames = emptySet(),
      systemFallback = null,
      generation = IconGenerationManifest(considered = emptySet(), installedOnly = true),
    )
    assertFalse(iconPackNeedsUpdate(
      pack = perfectPack,
      source = applied,
      targets = listOf(target),
      fallback = selectedPerfect,
      systemPackages = emptySet(),
      installedOnly = true,
      perfectSource = "a".repeat(64),
    ))
    assertTrue(iconPackNeedsUpdate(
      pack = pack.copy(entries = emptyList()),
      source = applied.copy(pack = pack.copy(entries = emptyList())),
      targets = listOf(target),
      fallback = selectedPerfect,
      systemPackages = emptySet(),
      installedOnly = true,
      perfectSource = "a".repeat(64),
    ))

    val withColorOs = applied.copy(
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        installedOnly = true,
      ),
      systemFallback = SystemIconFallbackManifest(
        style = selectedPerfect,
        names = emptySet(),
        colorOsFallback = true,
        perfectSource = null,
      ),
    )
    assertFalse(iconPackNeedsUpdate(
      pack = perfectPack,
      source = withColorOs,
      targets = listOf(target),
      fallback = selectedPerfect,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
      installedOnly = true,
      perfectSource = "b".repeat(64),
    ))
    assertTrue(iconPackNeedsUpdate(
      pack = perfectPack,
      source = withColorOs,
      targets = listOf(target),
      fallback = selectedPerfect,
      systemPackages = emptySet(),
      colorOsForOtherPacks = false,
      installedOnly = true,
    ))
    assertTrue(iconPackNeedsUpdate(
      pack = perfectPack,
      source = withColorOs.copy(systemFallback = withColorOs.systemFallback!!.copy(names = setOf("com.example"))),
      targets = listOf(target),
      fallback = selectedPerfect,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
      installedOnly = true,
    ))
    assertTrue(iconPackNeedsUpdate(
      pack = perfectPack,
      source = withColorOs.copy(systemFallback = SystemIconFallbackManifest(
        style = SystemIconFallback.DEFAULT,
        names = emptySet(),
        colorOsFallback = true,
      )),
      targets = listOf(target),
      fallback = selectedPerfect,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
      installedOnly = true,
    ))
  }

  @Test fun weiboLiteToggleWithColorOsFallbackAndPreservedTelegramShieldTriggerUpdates() {
    val lite = IconPackComponent(RecommendedPackageIcons.WEIBO_LITE)
    val weiboDonor = IconPackEntry("weibo", component = IconPackComponent(RecommendedPackageIcons.WEIBO),
      light = IconPackArtwork.Resource(IconDrawableName("weibo")))
    val fallbackPack = IconPackDescriptor("asset:coloros-runtime-fallback", "ColorOS Fallback",
      IconPackFormat.CLASSIC_ZIP, IconPackSource.Installed("fallback", 1, 1), listOf(weiboDonor))
    val base = source.copy(generation = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      considered = setOf(lite.flattened),
      recommendedMappings = RecommendedIconMappings(weiboLite = false),
    ))
    assertTrue(iconPackNeedsUpdate(
      pack = pack,
      source = base,
      targets = listOf(lite),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
      recommendedMappings = RecommendedIconMappings(weiboLite = true),
      colorOsFallback = fallbackPack,
    ))

    val forkAlias = "org.telegram.messenger.DefaultIcon"
    val fork = IconPackComponent("xyz.nextalone.nnngram", forkAlias)
    val forkApplied = source.copy(
      nativeNames = setOf(forkAlias),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        preservedIconPackages = setOf(fork.packageName),
      ),
    )
    assertTrue(iconPackNeedsUpdate(
      pack = pack.copy(entries = listOf(IconPackEntry("bare-tg", nativeName = forkAlias,
        light = IconPackArtwork.Resource(IconDrawableName("tg"))))),
      source = forkApplied,
      targets = listOf(fork),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      preservedPackages = setOf(fork.packageName),
    ))
  }

  @Test fun schema32ColorOsFallbackAndCustomMaskTriggerUpdateWhileNonColorOsUncoveredTargetDoesNotLoop() {
    val fallbackSource = source.copy(
      generation = IconGenerationManifest(
        schemaVersion = 32,
        considered = setOf(target.flattened),
      ),
      systemFallback = SystemIconFallbackManifest(
        style = SystemIconFallback.DEFAULT,
        names = emptySet(),
        colorOsFallback = true,
      ),
    )
    assertTrue(iconPackNeedsUpdate(
      pack = pack,
      source = fallbackSource,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
    ))

    val customMaskSchema32 = source.copy(
      generation = IconGenerationManifest(
        schemaVersion = 32,
        considered = setOf(target.flattened),
        iconMaskIdentity = "custom-deadbeef",
      ),
    )
    assertTrue(iconPackNeedsUpdate(
      pack = pack,
      source = customMaskSchema32,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      iconMaskIdentity = "custom-deadbeef",
    ))
    assertFalse(iconPackNeedsUpdate(
      pack = pack,
      source = customMaskSchema32.copy(
        generation = customMaskSchema32.generation!!.copy(schemaVersion = IconGenerationManifest.CURRENT_SCHEMA),
      ),
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      iconMaskIdentity = "custom-deadbeef",
    ))

    val uncoveredThirdParty = IconPackComponent("com.uncovered.generic", "com.uncovered.generic.Main")
    val colorOsDonor = IconPackEntry(
      "covered",
      component = IconPackComponent("com.covered.only", "com.covered.only.Main"),
      light = IconPackArtwork.Resource(IconDrawableName("covered")),
    )
    val colorOsFallback = IconPackDescriptor(
      "asset:coloros-runtime-fallback",
      "ColorOS Fallback",
      IconPackFormat.CLASSIC_ZIP,
      IconPackSource.Installed("fallback", 1, 1),
      listOf(colorOsDonor),
    )
    val nonColorOsCurrent = source.copy(
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
      ),
      systemFallback = SystemIconFallbackManifest(
        style = SystemIconFallback.DEFAULT,
        names = emptySet(),
        colorOsFallback = true,
      ),
    )
    assertFalse(iconPackNeedsUpdate(
      pack = pack,
      source = nonColorOsCurrent,
      targets = listOf(target, uncoveredThirdParty),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      colorOsForOtherPacks = true,
      colorOsFallback = colorOsFallback,
    ))
  }

  @Test fun darkAppearanceWithDarkDimmingConvergesWithoutLoopAndTracksAppearanceChanges() {
    val builtDark = source.copy(
      nativeNames = setOf(target.packageName),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        darkIconDimming = false, // Export suppresses dark dimming when appearance == DARK
        sourceAppearance = os.kei.hyper.home.data.IconPackAppearance.DARK,
      ),
    )
    val converged = assessIconPackUpdate(
      pack = pack,
      source = builtDark,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      appearance = os.kei.hyper.home.data.IconPackAppearance.DARK,
      darkIconDimming = true,
    )
    assertFalse("DARK + darkIconDimming must not loop: ${converged.diagnosticSummary()}", converged.updateNeeded)

    val switchedToSystem = assessIconPackUpdate(
      pack = pack,
      source = builtDark,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      appearance = os.kei.hyper.home.data.IconPackAppearance.SYSTEM,
      darkIconDimming = false,
    )
    assertTrue(switchedToSystem.updateNeeded)
    assertTrue(IconPackUpdateSetting.APPEARANCE in switchedToSystem.settingsChanged)
  }

  @Test fun preservedForeignForkWithoutBareArchiveAliasDoesNotCauseUpdateLoop() {
    val forkAlias = "org.telegram.messenger.DefaultIcon"
    val fork = IconPackComponent("xyz.nextalone.nnngram", forkAlias)
    val withoutBareAlias = source.copy(
      nativeNames = setOf(target.packageName),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        preservedIconPackages = setOf(fork.packageName),
      ),
    )
    val clean = assessIconPackUpdate(
      pack = pack,
      source = withoutBareAlias,
      targets = listOf(target, fork),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      preservedPackages = setOf(fork.packageName),
    )
    assertFalse("Preserved fork without bare alias in archive must not loop: ${clean.diagnosticSummary()}", clean.updateNeeded)

    val withBareAlias = withoutBareAlias.copy(nativeNames = setOf(target.packageName, forkAlias))
    val needsShield = assessIconPackUpdate(
      pack = pack,
      source = withBareAlias,
      targets = listOf(target, fork),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      preservedPackages = setOf(fork.packageName),
    )
    assertTrue(needsShield.updateNeeded)
    assertTrue(needsShield.reasons.any { it is IconPackUpdateReason.ForeignShieldMissing })
  }

  @Test fun staticAppearanceUsesExactManifestFlattenableFlagAndIgnoresUnknownRuntimeMode() {
    val noSelectors = source.copy(
      nativeNames = setOf(target.packageName),
      resourceFormats = mapOf(target.packageName to IconResourceFormat.DAY_NIGHT_MAML),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        flattenableSelectors = false,
      ),
    )
    assertFalse(assessIconPackUpdate(
      pack = pack,
      source = noSelectors,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      staticAppearanceIcons = true,
      staticAppearanceMode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE,
    ).updateNeeded)

    val withSelectors = noSelectors.copy(
      generation = noSelectors.generation!!.copy(flattenableSelectors = true),
    )
    assertFalse(assessIconPackUpdate(
      pack = pack,
      source = withSelectors,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      staticAppearanceIcons = true,
      staticAppearanceMode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.UNKNOWN,
    ).updateNeeded)

    val missingStatic = assessIconPackUpdate(
      pack = pack,
      source = withSelectors,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      staticAppearanceIcons = true,
      staticAppearanceMode = os.kei.hyper.home.status.SystemIconThemeReport.StaticAppearanceMode.NONE,
    )
    assertTrue(IconPackUpdateSetting.STATIC_APPEARANCE in missingStatic.settingsChanged)
  }

  @Test fun fallbackChangeNeverMarksInstalledSourceUpdatedAndDynamicIdleRateRespectsLayerPrograms() {
    val builtDefault = IconBuildInventory.sourceIdentity(
      pack.copy(id = SystemIconFallback.DEFAULT.sourceId(pack.id)),
    )
    val applied = source.copy(
      nativeNames = setOf(target.packageName),
      buildSource = builtDefault,
      systemFallback = SystemIconFallbackManifest(SystemIconFallback.DEFAULT, emptySet()),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        hasDynamicLayerPrograms = false,
      ),
    )
    assertFalse(iconPackSourceUpdated(pack, applied, SystemIconFallback.CLASSIC))
    val fallbackChanged = assessIconPackUpdate(
      pack = pack,
      source = applied,
      targets = listOf(target),
      fallback = SystemIconFallback.CLASSIC,
      systemPackages = emptySet(),
    )
    assertFalse(fallbackChanged.sourceUpdated)
    assertTrue(IconPackUpdateSetting.SYSTEM_FALLBACK in fallbackChanged.settingsChanged)

    // Toggling dynamicIconIdleRate when archive has no dynamic layer programs is a no-op.
    val idleNoOp = assessIconPackUpdate(
      pack = pack,
      source = applied,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      dynamicIconIdleRate = true,
    )
    assertFalse(idleNoOp.updateNeeded)

    // When archive has dynamic layer programs, toggling dynamicIconIdleRate requests an update.
    val withLayers = applied.copy(generation = applied.generation!!.copy(hasDynamicLayerPrograms = true))
    val idleNeeded = assessIconPackUpdate(
      pack = pack,
      source = withLayers,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      dynamicIconIdleRate = true,
    )
    assertTrue(IconPackUpdateSetting.DYNAMIC_IDLE_RATE in idleNeeded.settingsChanged)
  }

  @Test fun uninstalledNativeAdaptationNoneIgnoredAndMonetUncoveredNewInstallDetected() {
    val uninstalledKey = "com.removed.app/com.removed.app.Main"
    val applied = source.copy(
      nativeNames = setOf(target.packageName),
      generation = IconGenerationManifest(
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        considered = setOf(target.flattened),
        nativeAdaptations = mapOf(uninstalledKey to "a".repeat(64)),
        monetUnadaptedIcons = true,
      ),
    )
    assertFalse(assessIconPackUpdate(
      pack = pack,
      source = applied,
      targets = listOf(target),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      nativeAdaptations = mapOf(uninstalledKey to "none"),
      monetUnadaptedIcons = true,
    ).updateNeeded)

    val brandNewApp = IconPackComponent("com.brandnew.uncovered", "com.brandnew.uncovered.Main")
    val monetNewInstall = assessIconPackUpdate(
      pack = pack,
      source = applied,
      targets = listOf(target, brandNewApp),
      fallback = SystemIconFallback.DEFAULT,
      systemPackages = emptySet(),
      monetUnadaptedIcons = true,
    )
    assertTrue(monetNewInstall.updateNeeded)
    assertEquals(1, monetNewInstall.newCoverageCount)
  }

  @Test fun resolvePackIncludePaletteHandlesColorOsInspirationUniformly() {
    val inspiration = pack.copy(id = "coloros:inspiration:SYSTEM:deadbeef", colorOsProfile = null)
    val classic = pack.copy(id = "coloros:classic:SYSTEM:deadbeef", colorOsProfile = null)
    assertTrue(resolvePackIncludePalette(inspiration, activeLocalId = null, colorOsComponents = emptyMap()))
    assertFalse(resolvePackIncludePalette(classic, activeLocalId = null, colorOsComponents = emptyMap()))
    assertTrue(resolvePackIncludePalette(classic, activeLocalId = "local-1", colorOsComponents = mapOf("local-1" to true)))
    assertTrue(resolvePackIncludePalette(pack, activeLocalId = null, colorOsComponents = emptyMap()))
  }
}
