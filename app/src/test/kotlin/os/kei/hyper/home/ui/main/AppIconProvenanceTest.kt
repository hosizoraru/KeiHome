package os.kei.hyper.home.ui.main

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.CustomIconSelection
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.StoredIconPack
import os.kei.hyper.home.iconpack.SystemIconFallbackManifest

class AppIconProvenanceTest {
  private fun capability(pkg: String, fallbackRecommended: Boolean = false) = InstalledIconCapability(
    label = pkg,
    packageName = pkg,
    userId = 0,
    personalProfile = true,
    nightMode = IconCapabilityStatus.DETECTED,
    monochrome = IconCapabilityStatus.DETECTED,
    monochromeFallbackRecommended = fallbackRecommended,
  )

  private fun browserSource(
    names: List<String>,
    paletteNames: Set<String> = emptySet(),
    dynamicNames: Set<String> = emptySet(),
    formats: Map<String, IconResourceFormat> = emptyMap(),
    fallback: SystemIconFallbackManifest? = null,
    generation: IconGenerationManifest? = null,
  ): IconBrowserSource {
    val entries = names.map { IconPackEntry(it, nativeName = it) }
    val record = StoredIconPack("test", "Test Pack", 0, IconPackFormat.MIUI_ICONS, File("unused"), null, 0, null)
    val pack = IconPackDescriptor("test", "Test Pack", IconPackFormat.MIUI_ICONS, IconPackSource.Imported(record), entries)
    return IconBrowserSource(
      revision = "rev",
      pack = pack,
      entries = entries.associateBy { it.nativeName!! },
      paletteNames = paletteNames,
      dynamicNames = dynamicNames,
      systemFallback = fallback,
      generation = generation,
      resourceFormats = formats,
    )
  }

  @Test fun distinguishesPreservedCustomExtraFallbackAndRedrawnOrigins() {
    val generation = IconGenerationManifest(
      schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
      preservedIconPackages = setOf("os.demo.preserved"),
      extraIconPackages = setOf(ExtraIcon.MT.packageName),
      colorOsPackages = setOf("os.demo.clock"),
      customIconIdentity = "a".repeat(64),
      monetUnadaptedIcons = true,
      monetFullBleedIconPadding = true,
      completeSystemIconConfig = true,
      iconMaskIdentity = IconMaskPolicy.DEFAULT_IDENTITY,
    )
    val fallback = SystemIconFallbackManifest(
      SystemIconFallback.perfect("HyperOS4"),
      setOf("os.demo.perfect"),
    )
    val allNames = listOf(
      "os.demo.preserved",
      "os.demo.custom",
      ExtraIcon.MT.packageName,
      "os.demo.clock",
      "os.demo.perfect",
      "os.demo.pack",
    )
    val source = browserSource(
      names = allNames,
      paletteNames = setOf("os.demo.pack"),
      dynamicNames = setOf("os.demo.clock"),
      formats = mapOf(
        "os.demo.pack" to IconResourceFormat.PALETTE_MAML,
        "os.demo.clock" to IconResourceFormat.FANCY_MAML,
        "os.demo.perfect" to IconResourceFormat.LAYER_ANIMATING,
      ),
      fallback = fallback,
      generation = generation,
    )

    val preservedProv = resolveAppIconProvenance(
      currentIconBrowserRow(capability("os.demo.preserved"), source), source,
    )
    assertEquals(IconOriginKind.PRESERVED_ORIGINAL, preservedProv.origin)
    assertEquals(IconResourceFormat.APK_NATIVE, preservedProv.resourceFormat)
    assertTrue(KeiHomeTriggeredRule.PRESERVED_ORIGINAL in preservedProv.rules)

    val customSelection = CustomIconSelection(
      packageName = "os.demo.custom",
      appLabel = "Custom",
      sourceId = "lawnicons",
      sourceTitle = "Lawnicons",
      sourceEntry = "custom_icon",
      token = "11111111-1111-1111-1111-111111111111",
      digest = "b".repeat(64),
      bytes = 1234L,
    )
    val customProv = resolveAppIconProvenance(
      currentIconBrowserRow(capability("os.demo.custom"), source), source, customSelection,
    )
    assertEquals(IconOriginKind.CUSTOM_ICON, customProv.origin)
    assertEquals("Lawnicons", customProv.customSelection?.sourceTitle)
    assertTrue(KeiHomeTriggeredRule.CUSTOM_ICON_REPLACEMENT in customProv.rules)

    val extraProv = resolveAppIconProvenance(
      currentIconBrowserRow(capability(ExtraIcon.MT.packageName), source), source,
    )
    assertEquals(IconOriginKind.EXTRA_ICON, extraProv.origin)
    assertEquals(ExtraIcon.MT, extraProv.extraIcon)

    val clockProv = resolveAppIconProvenance(
      currentIconBrowserRow(capability("os.demo.clock"), source), source,
    )
    assertEquals(IconOriginKind.COLOR_OS_DYNAMIC, clockProv.origin)
    assertTrue(KeiHomeTriggeredRule.COLOR_OS_DYNAMIC_PORT in clockProv.rules)

    val perfectProv = resolveAppIconProvenance(
      currentIconBrowserRow(capability("os.demo.perfect"), source), source,
    )
    assertEquals(IconOriginKind.PERFECT_COMPLETION, perfectProv.origin)
    assertEquals(IconResourceFormat.LAYER_ANIMATING, perfectProv.resourceFormat)

    val packProv = resolveAppIconProvenance(
      currentIconBrowserRow(capability("os.demo.pack", fallbackRecommended = true), source),
      source,
      staticAppearanceEnabled = true,
    )
    assertEquals(IconOriginKind.PACK_REDRAWN, packProv.origin)
    assertEquals(IconResourceFormat.PALETTE_MAML, packProv.resourceFormat)
    assertTrue(KeiHomeTriggeredRule.GENERIC_MONET_SYNTHESIS in packProv.rules)
    assertTrue(KeiHomeTriggeredRule.MONET_FULL_BLEED_INSET in packProv.rules)
    assertTrue(KeiHomeTriggeredRule.ICON_SHAPE_MASK in packProv.rules)
    assertTrue(KeiHomeTriggeredRule.STATIC_APPEARANCE_DUAL_COPY in packProv.rules)
    assertTrue(KeiHomeTriggeredRule.MONOCHROME_QUALITY_GUARD in packProv.rules)
  }
}
