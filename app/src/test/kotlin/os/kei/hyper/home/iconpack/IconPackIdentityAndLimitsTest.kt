package os.kei.hyper.home.iconpack

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.perfect.PerfectIconZipLimits
import os.kei.hyper.home.xposed.ConvertedIconArchive

class IconPackIdentityAndLimitsTest {
  @Test fun generationImportAndNativeAdmissionUseCompatibleBoundedBudgets() {
    val limits = IconPackLimits()
    val source = PerfectIconZipLimits()
    assertEquals(source.compressed, limits.maxInputBytes)
    assertEquals(source.expanded, limits.maxExpandedBytes)
    assertEquals(limits.maxInputBytes, ConvertedIconArchive.MAX_BYTES)
    assertTrue(limits.maxStoredBytes >= 2L * limits.maxInputBytes)
    assertEquals(96L * 1024 * 1024, limits.maxEntryBytes)
    assertEquals(100_000, limits.maxEntries)
  }

  @Test fun moreThanSixteenThousandNamesSurviveTheSnapshotMetadataRoundTrip() {
    val names = (0..20_000).mapTo(linkedSetOf()) { "com.sample.icon$it" }
    assertEquals(names, IconBuildInventory.decodeNames(IconBuildInventory.encodeNames(names)))
  }

  @Test fun producerAndConsumerRejectInvalidOrNoncanonicalNames() {
    assertThrows(IllegalArgumentException::class.java) {
      IconBuildInventory.encodeNames(setOf("../outside"))
    }
    for (raw in listOf("com.sample.b\ncom.sample.a\n", "com.sample.a\ncom.sample.a\n",
      "com.sample.a", "../outside\n")) {
      assertThrows(IllegalArgumentException::class.java) {
        IconBuildInventory.decodeNames(raw.toByteArray())
      }
    }
    assertEquals(emptySet<String>(), IconBuildInventory.decodeNames(IconBuildInventory.encodeNames(emptySet())))
  }

  @Test fun producersCannotPublishAnInventoryBeyondTheSharedEntryBound() {
    val names = (0..IconPackLimits().maxEntries).mapTo(hashSetOf()) { "com.sample.icon$it" }
    assertThrows(IllegalArgumentException::class.java) { IconBuildInventory.encodeNames(names) }
    assertThrows(IllegalArgumentException::class.java) {
      IconBuildInventory.decodeNames(ByteArray(IconBuildInventory.MAX_BYTES + 1))
    }
  }


  @Test fun qualifiedNativeNamesRoundTripButUnsafeSeparatorsNeverEnterInventory() {
    val qualified = "com.example.debug#com.example.Main"
    val names = setOf("com.example", qualified)
    assertEquals(names, IconBuildInventory.decodeNames(IconBuildInventory.encodeNames(names)))
    for (invalid in listOf("com.example#../Main", "com.example#com.other#Main", "#com.example.Main", "com.example#")) {
      assertThrows(IllegalArgumentException::class.java) { IconBuildInventory.encodeNames(setOf(invalid)) }
      assertThrows(IllegalArgumentException::class.java) { IconBuildInventory.decodeNames("$invalid\n".toByteArray()) }
    }
  }

  @Test fun parsesPngWebpAndroidAndProgramsWhileRejectingMetadataAndDirectories() {
    assertEquals("com.example.app", NativeArchivePaths.owner("res/drawable-xxhdpi/com.example.app.png"))
    assertEquals("com.example.app", NativeArchivePaths.owner("nightmode/res/drawable-xxhdpi/com.example.app.webp"))
    assertEquals("com.example.app", NativeArchivePaths.owner("res/drawable-xxhdpi/com.example.app/0.png"))
    assertEquals("com.example.app", NativeArchivePaths.owner("res/drawable-xxhdpi/com.example.app/1.webp"))
    assertEquals("com.example.app", NativeArchivePaths.owner("com.example.app.webp"))
    assertEquals("android", NativeArchivePaths.owner("res/drawable-xxhdpi/android.png"))
    assertEquals(
      "android#com.android.internal.app.ResolverActivity",
      NativeArchivePaths.owner("fancy_icons/android#com.android.internal.app.ResolverActivity/manifest.xml"),
    )
    assertNull(NativeArchivePaths.owner("transform_config.xml"))
    assertNull(NativeArchivePaths.owner("description.xml"))
    assertNull(NativeArchivePaths.owner("keihome-icon-generation.txt"))
    assertNull(NativeArchivePaths.owner("keihome-mapping-provenance.txt"))
    assertNull(NativeArchivePaths.owner("fancy_icons/com.example.app/"))
    assertNull(NativeArchivePaths.owner("icon_mask.png"))
  }

  @Test fun perfectFallbackAndBuildSourceAllowSpacedStylesAndRejectReservedNames() {
    assertThrows(IllegalArgumentException::class.java) { SystemIconFallback.perfect("common") }
    assertThrows(IllegalArgumentException::class.java) { SystemIconFallback.perfect(".hidden") }
    val materialYou = SystemIconFallback.perfect("Material You")
    val sourceLine = "${materialYou.sourceId("builtin:coloros-classic")}\nsource:1"
    assertEquals(sourceLine, IconBuildInventory.decodeSource(sourceLine.toByteArray(Charsets.UTF_8)))
  }

  @Test fun mappingProvenanceRoundTripsExtraAppliedAlongsideRulesAndShields() {
    val snapshot = MappingProvenance.Snapshot(
      shieldedOriginal = setOf("xyz.nextalone.nnngram"),
      shieldedAuthored = setOf("org.telegram.messenger.beta"),
      mappedRules = mapOf("org.telegram.messenger.web" to IconMappingRule.TELEGRAM_CHANNEL),
      extraApplied = setOf("bin.mt.plus", "com.neoruaa.meilox"),
    )
    val decoded = MappingProvenance.decode(MappingProvenance.encode(snapshot))
    assertEquals(snapshot, decoded)
  }

  @Test fun sameClassUnderDifferentApplicationIdsKeepsDistinctNativeOwners() {
    val name = "com.example.Main"
    assertEquals(name, nativeLauncherActivityName(IconPackComponent("com.example", name)))
    assertEquals("com.example.debug#$name",
      nativeLauncherActivityName(IconPackComponent("com.example.debug", name)))
    assertEquals("com.example.capture#$name",
      nativeLauncherActivityName(IconPackComponent("com.example.capture", name)))
  }

  @Test fun relativeAliasAndNativeRawPrefixRuleArePreserved() {
    assertEquals("com.example.Switcher",
      nativeLauncherActivityName(IconPackComponent("com.example", ".Switcher")))
    assertEquals("com.examples.Main",
      nativeLauncherActivityName(IconPackComponent("com.example", "com.examples.Main")))
    assertNull(nativeLauncherActivityName(IconPackComponent("com.example", null)))
  }

  @Test fun canonicalLookupPrecedesCompatibilityClassAndPackage() {
    assertEquals(listOf("com.example.debug#com.example.Main", "com.example.Main", "com.example.debug"),
      nativeLauncherIconNames(IconPackComponent("com.example.debug", "com.example.Main")))
    assertEquals(listOf("com.example.Main", "com.example"),
      nativeLauncherIconNames(IconPackComponent("com.example", "com.example.Main")))
    assertEquals(listOf("bin.mt.plus.canary#bin.mt.plus.MainLightIcon", "bin.mt.plus.canary"),
      nativeLauncherIconNames(IconPackComponent("bin.mt.plus.canary", "bin.mt.plus.MainLightIcon")))
  }

  @Test fun qualifiedFilenamesDoNotRelaxJavaNamesOrZipPathSafety() {
    assertTrue(validNativeIconName("com.example.debug#com.example.Main"))
    assertTrue(validNativeIconName("com.example.Main"))
    assertTrue(validNativeIconName("android"))
    assertTrue(validNativeIconName("android#com.android.internal.app.ResolverActivity"))
    assertTrue(validNativeIconName("a.".padEnd(240, 'a')))
    assertTrue(validNativeIconName("com." + "あ".repeat(78)))
    assertFalse(validDottedName("com.example.debug#com.example.Main"))
    listOf("#com.example.Main", "com.example#", "a.b#c.d#e.f",
      "a.b#../c.d", "a.b#/c.d", "/a.b#c.d", "a.b#c\\d",
      "a.b#c\u0000d", "Wenet", "icon_mask", "icon_background", "status_bar_toggle_wifi",
      "sym_def_app_icon", "Wenet#com.example.Main", "com.example#Main", "android#Resolver",
      "a.".padEnd(241, 'a'), "com." + "あ".repeat(80)).forEach {
      assertFalse(it, validNativeIconName(it))
      assertFalse(it, NativeArchivePaths.isValidOwner(it))
      assertNull(it, NativeArchivePaths.owner("res/drawable-xxhdpi/$it.png"))
    }
    listOf("Wenet", "icon_mask", "icon_background", "status_bar_toggle_wifi",
      "sym_def_app_icon", "Wenet/com.example.Main").forEach {
      assertNull(it, IconPackComponent.parse(it))
    }
    assertNotNull(IconPackComponent.parse("android"))
    assertNotNull(IconPackComponent.parse("android/com.android.internal.app.ResolverActivity"))
  }

  @Test fun formatsAppVersionWithTimestampAndOptionalRevision() {
    val epoch = Instant.parse("2026-11-27T02:45:00Z").toEpochMilli()
    assertEquals("1.17.0-261127.0245", KeiHomePackVersion.format(epoch, appVersion = "1.17.0"))
    assertEquals(
      "1.17.0-fb8b5c9.261127",
      KeiHomePackVersion.format(epoch, revision = "fb8b5c9abcdef", appVersion = "1.17.0"),
    )
  }

  @Test fun resolvesUpstreamOrInstalledVersionAndReplacesPlaceholders() {
    val epoch = Instant.parse("2026-11-27T02:45:00Z").toEpochMilli()
    assertTrue(KeiHomePackVersion.isPlaceholder(null))
    assertTrue(KeiHomePackVersion.isPlaceholder("1"))
    assertTrue(KeiHomePackVersion.isPlaceholder("1.0"))
    assertFalse(KeiHomePackVersion.isPlaceholder("15.0.231111"))

    assertEquals("15.0.231111", KeiHomePackVersion.resolveForExport("15.0.231111", "2.0", epoch))
    assertEquals("2.4.1", KeiHomePackVersion.resolveForExport("1.0", "2.4.1", epoch))
    assertTrue(KeiHomePackVersion.resolveForExport("1", null, epoch).endsWith("-261127.0245"))
  }
}
