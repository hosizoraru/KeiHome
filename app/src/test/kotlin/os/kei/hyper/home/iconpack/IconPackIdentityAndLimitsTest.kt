package os.kei.hyper.home.iconpack

import java.time.Instant
import java.util.Base64
import java.util.concurrent.CancellationException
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

  @Test fun unicodeDisplayLabelsRoundTripAtTheirLimits() {
    val metadata = IconThemeMetadata("\u4e3b".repeat(120), "\u7248".repeat(80), "\u4f5c".repeat(120))
    assertTrue(metadata.encode().size <= 4 * 1024)
    assertEquals(metadata, IconThemeMetadata.decode(metadata.encode()))
    assertEquals(IconThemeMetadata(null, null), IconThemeMetadata.decode(IconThemeMetadata(null, null).encode()))
    assertEquals(IconThemeMetadata("Title", null), IconThemeMetadata.decode(IconThemeMetadata("Title", null).encode()))
    assertEquals("keihome-theme-metadata.txt", IconThemeMetadata.PATH)
  }

  @Test fun oversizedFieldsAreRejectedOnBothEncodingAndDecoding() {
    for (metadata in listOf(
      IconThemeMetadata("t".repeat(121), "1"),
      IconThemeMetadata("Title", "v".repeat(81)),
      IconThemeMetadata("Title", "1", "a".repeat(121)),
    )) {
      assertThrows(IllegalArgumentException::class.java) { metadata.encode() }
      assertNull(IconThemeMetadata.decode(wire(metadata.title, metadata.version, metadata.author)))
    }
    assertNull(IconThemeMetadata.decode(ByteArray(4096)))
    assertNull(IconThemeMetadata.decode(ByteArray(4097)))
  }

  @Test fun malformedStructureBase64AndUtf8AreNotDisplayMetadata() {
    val invalidUtf8 = Base64.getEncoder().encodeToString(byteArrayOf(0xc3.toByte(), 0x28))
    for (bytes in listOf(
      byteArrayOf(),
      "2\nVGl0bGU=\nMQ==\n".toByteArray(),
      "1\nVGl0bGU=\nMQ==".toByteArray(),
      "1\nVGl0bGU=\nMQ==\n\n".toByteArray(),
      "1\n%%%\nMQ==\n".toByteArray(),
      "1\n$invalidUtf8\nMQ==\n".toByteArray(),
      "1\nVGl0bGU\nMQ==\n".toByteArray(), // Noncanonical, missing Base64 padding.
      byteArrayOf(0xc3.toByte(), 0x28),
    )) assertNull(IconThemeMetadata.decode(bytes))
  }

  @Test fun blankControlAndUnpairedSurrogateLabelsAreRejected() {
    for (value in listOf("", " ", "A\nB", "A\u0000B", "A\u007fB", "\uD800")) {
      assertThrows(IllegalArgumentException::class.java) { IconThemeMetadata(value, null).encode() }
      if (value.isNotEmpty() && value != "\uD800") assertNull(IconThemeMetadata.decode(wire(value, null, null)))
    }
  }

  private fun wire(title: String?, version: String?, author: String?): ByteArray =
    (listOf("1") + listOf(title, version, author).map {
      Base64.getEncoder().encodeToString(it.orEmpty().toByteArray(Charsets.UTF_8))
    }).joinToString("\n").toByteArray(Charsets.UTF_8)

  @Test fun cusconExplicitStringsResolveWithFixedPrecedence() {
    // Cuscon 4.1.2.3 installed on emulator-5580 declares all four as Yazazuyo.
    for (key in listOf("theme_author", "authorName", "developer_name", "developerName")) {
      assertEquals("Yazazuyo", read(mapOf(key to " Yazazuyo ")))
    }
    assertEquals("Theme author", read(mapOf("theme_author" to "Theme author", "authorName" to "Other")))
  }

  @Test fun creatorFallbackReceivesDeclaredTitleAndPreservesResolvedName() {
    assertEquals("Onno van den Dungen", ApkIconPackAuthorMetadata.read(
      mapOf("about_title" to " Arcticons ")::get,
      { title ->
        assertEquals("Arcticons", title)
        "Onno van den Dungen"
      },
    ))
    assertEquals("Declared author", ApkIconPackAuthorMetadata.read(
      mapOf("theme_author" to "Declared author", "about_title" to "Arcticons")::get,
      { throw AssertionError("Explicit author must take precedence over XML") },
    ))
  }

  @Test fun absentOrInvalidTitleDoesNotInvokeCreatorReader() {
    for (value in listOf(null, "", "  ", "a".repeat(121), "bad\nname")) {
      assertNull(ApkIconPackAuthorMetadata.read(
        { key -> value.takeIf { key == "about_title" } },
        { throw AssertionError("Invalid title must not trigger XML parsing") },
      ))
    }
  }

  @Test fun arbitraryLabelsCreditsAndPublisherLikeStringsNeverSupplyAnAuthor() {
    val keys = mutableListOf<String>()
    assertNull(ApkIconPackAuthorMetadata.read(readString = { key ->
      keys += key
      mapOf("app_name" to "Pack", "name" to "Publisher", "about_dashboard_dev" to "Dani",
        "about_desc" to "Created by Someone")[key]
    }))
    assertEquals(listOf("theme_author", "authorName", "developer_name", "developerName", "about_title"), keys)
  }

  @Test fun blanksDefaultsOversizeAndControlsAreUnknownAndCanFallThrough() {
    for (value in listOf("", "  ", "Developer", "developer", "a".repeat(121), "bad\nname", "bad\u0000name")) {
      assertNull(read(mapOf("theme_author" to value)))
      assertEquals("Actual author", read(mapOf("theme_author" to value, "authorName" to "Actual author")))
    }
    assertEquals("\u4f5c\u8005", read(mapOf("theme_author" to "\u4f5c\u8005")))
  }

  @Test fun missingOrBrokenOptionalResourcesDoNotFailThePackButCancellationPropagates() {
    assertNull(ApkIconPackAuthorMetadata.read(readString = { error("Missing resource") }))
    assertEquals("Author", ApkIconPackAuthorMetadata.read(readString = {
      if (it == "theme_author") error("Broken alias") else "Author"
    }))
    assertNull(ApkIconPackAuthorMetadata.read({ key -> "Arcticons".takeIf { key == "about_title" } },
      { error("Broken XML") }))
    assertThrows(CancellationException::class.java) {
      ApkIconPackAuthorMetadata.read(readString = { throw CancellationException() })
    }
    assertThrows(CancellationException::class.java) {
      ApkIconPackAuthorMetadata.read(readString = { null }, check = { throw CancellationException() })
    }
  }

  private fun read(strings: Map<String, String>): String? =
    ApkIconPackAuthorMetadata.read(strings::get)
}
