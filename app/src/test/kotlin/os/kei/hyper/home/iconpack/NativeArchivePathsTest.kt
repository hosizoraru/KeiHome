package os.kei.hyper.home.iconpack

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import os.kei.hyper.home.data.SystemIconFallback

class NativeArchivePathsTest {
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
}
