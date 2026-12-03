package os.kei.hyper.home.iconpack

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.ui.main.IconBrowserSource
import os.kei.hyper.home.ui.main.computeIconPackBuildFingerprint
import os.kei.hyper.home.ui.main.iconPackNeedsUpdate

class ExtraIconStyleTest {
  @Test fun allBundledStyleWebpAssetsExistAndAreValid() {
    assertEquals(25, ExtraIcon.entries.size)
    assertEquals(25, ExtraIcon.entries.map { it.packageName }.distinct().size)
    assertEquals(ExtraIcon.MT.assetName, ExtraIcon.MT_CANARY.assetName)
    val assetNames = ExtraIcon.entries.mapTo(sortedSetOf()) { "${it.assetName}.webp" }
    assertEquals(24, assetNames.size)
    val bundledStyles = ExtraIconStyle.entries.filter { it.assetDir != null }
    assertEquals(5, bundledStyles.size)
    for (style in bundledStyles) {
      val assetDir = requireNotNull(style.assetDir)
      val dir = listOf(
        File("app/src/main/assets/$assetDir"),
        File("src/main/assets/$assetDir"),
      ).firstOrNull { it.isDirectory } ?: error("Missing asset directory for $style: $assetDir")
      val actualNames = requireNotNull(dir.listFiles()).filter { it.isFile && it.extension == "webp" }
        .mapTo(sortedSetOf()) { it.name }
      assertEquals(style.name, assetNames, actualNames)
      for (name in assetNames) {
        val file = File(dir, name)
        val bytes = file.readBytes()
        assertTrue("Asset too small: ${file.name}", bytes.size > 512)
        assertEquals("RIFF", String(bytes, 0, 4, Charsets.US_ASCII))
        assertEquals("WEBP", String(bytes, 8, 4, Charsets.US_ASCII))
      }
    }
  }

  @Test fun styleStorageValuesRoundTripAndDefaultToColorOsClassicArtPlus() {
    for (style in ExtraIconStyle.entries) {
      assertEquals(style, ExtraIconStyle.fromStorage(style.storageValue))
    }
    assertEquals(ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS, ExtraIconStyle.fromStorage(null))
    assertEquals(ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS, ExtraIconStyle.fromStorage("unknown"))
  }

  @Test fun manifestSchema28RoundTripsExtraStyleAndPreservesSchema27Compatibility() {
    for (style in ExtraIconStyle.entries) {
      val manifest = IconGenerationManifest(
        considered = setOf("com.omarea.vtools/com.omarea.vtools.activities.ActivityMain"),
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        completeSystemIconConfig = true,
        extraIconPackages = setOf(ExtraIcon.SCENE.packageName),
        extraIconStyle = style,
      )
      val encoded = manifest.encode()
      assertTrue(encoded.toString(Charsets.UTF_8).contains("extra-style\t${style.storageValue}\n"))
      val decoded = IconGenerationManifest.decode(encoded)
      assertEquals(manifest, decoded)
    }

    val legacy27 = IconGenerationManifest(
      considered = setOf("com.omarea.vtools/com.omarea.vtools.activities.ActivityMain"),
      schemaVersion = IconGenerationManifest.DARK_ICON_DIMMING_SCHEMA,
      completeSystemIconConfig = true,
      extraIconPackages = setOf(ExtraIcon.SCENE.packageName),
    )
    val decoded27 = IconGenerationManifest.decode(legacy27.encode())
    assertEquals(ExtraIconStyle.CLASSIC_ADAPTIVE, decoded27.extraIconStyle)
  }

  @Test fun fingerprintAndUpdateNoticeReactToExtraStyleChangesOnlyWhenEnabled() {
    fun fp(pkgs: Set<String>, style: ExtraIconStyle) = computeIconPackBuildFingerprint(
      baseSourceId = "coloros:classic",
      appearance = IconPackAppearance.SYSTEM,
      fallback = SystemIconFallback.DEFAULT,
      perfectSourceHash = null,
      systemAppNameMatching = true,
      colorOsForOtherPacks = false,
      installedIconsOnly = true,
      completeSystemIconConfig = true,
      iconMaskIdentity = IconMaskPolicy.DEFAULT_IDENTITY,
      preservedPackages = emptySet(),
      recommendedMappings = RecommendedIconMappings(),
      customIconIdentity = null,
      extraIconPackages = pkgs,
      monetUnadaptedIcons = false,
      monetFullBleedIconPadding = false,
      staticAppearanceIcons = false,
      extraIconStyle = style,
    )

    // Empty extra icons -> style does not churn fingerprint.
    assertEquals(
      fp(emptySet(), ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS),
      fp(emptySet(), ExtraIconStyle.CLASSIC_ADAPTIVE),
    )
    // Non-empty extra icons -> every style yields a distinct fingerprint.
    val fingerprints = ExtraIconStyle.entries.map { fp(setOf(ExtraIcon.SCENE.packageName), it) }.toSet()
    assertEquals(ExtraIconStyle.entries.size, fingerprints.size)

    val pack = IconPackDescriptor(
      id = "installed:sample.pack",
      displayName = "Sample",
      format = IconPackFormat.INSTALLED_APK,
      source = IconPackSource.Installed("sample.pack", 1L, 1L, "1.0"),
      entries = emptyList(),
    )
    val target = IconPackComponent("com.omarea.vtools", "com.omarea.vtools.activities.ActivityMain")
    val source = IconBrowserSource(
      revision = "rev1",
      pack = pack,
      entries = emptyMap(),
      paletteNames = emptySet(),
      dynamicNames = emptySet(),
      nativeNames = setOf("com.omarea.vtools"),
      generation = IconGenerationManifest(
        considered = setOf(target.flattened),
        schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
        completeSystemIconConfig = true,
        extraIconPackages = setOf(ExtraIcon.SCENE.packageName),
        extraIconStyle = ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS,
      ),
    )

    assertFalse(
      iconPackNeedsUpdate(
        pack = pack,
        source = source,
        targets = listOf(target),
        fallback = SystemIconFallback.DEFAULT,
        systemPackages = emptySet(),
        completeSystemIconConfig = true,
        extraIconPackages = setOf(ExtraIcon.SCENE.packageName),
        extraIconStyle = ExtraIconStyle.COLOR_OS_CLASSIC_ART_PLUS,
        canComplete = { false },
      ),
    )
    assertTrue(
      iconPackNeedsUpdate(
        pack = pack,
        source = source,
        targets = listOf(target),
        fallback = SystemIconFallback.DEFAULT,
        systemPackages = emptySet(),
        completeSystemIconConfig = true,
        extraIconPackages = setOf(ExtraIcon.SCENE.packageName),
        extraIconStyle = ExtraIconStyle.CLASSIC_ADAPTIVE,
        canComplete = { false },
      ),
    )
  }
}
