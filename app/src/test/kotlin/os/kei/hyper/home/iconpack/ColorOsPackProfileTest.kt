package os.kei.hyper.home.iconpack

import java.security.MessageDigest
import java.util.HexFormat
import org.junit.Assert.*
import org.junit.Test

class ColorOsPackProfileTest {
  private val sha256Regex = HexFormat.of()

  private fun builtinPack(manifestJson: String): BuiltinIconPack {
    val bytes = manifestJson.toByteArray(Charsets.UTF_8)
    val files = mapOf("coloros-source-manifest.json" to bytes)
    val id = sha256Regex.formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
    return BuiltinIconPack("coloros-classic-art-on", id, files.keys) { path, maxBytes, _ ->
      val content = files.getValue(path)
      require(content.size <= maxBytes)
      content
    }
  }

  @Test fun loadParsesCompactManifestAndRuntimeOriginFlags() {
    val compactManifest =
      """{"schema_version":1,"style":"classic","art":"on","fallback":{"kind":"coloros-classic-v1","mask":"coloros-mask.png"},"source_files":{"fw_day":{"origin":"firmware"},"rt_night":{"origin":"runtime"},"rt_mono":{"origin":"runtime"}},"entries":[{"component":"com.example.app","monochrome":{"path":"coloros-monochrome/com_example_app.png","source_key":"rt_mono"},"modes":{"light":{"source_keys":["fw_day"]},"dark":{"source_keys":["rt_night"]}}},{"component":"com.example.clock","dynamic_source":{"icon_names":["clock"]},"modes":{"light":{"source_keys":["fw_day"]},"dark":{"source_keys":[]}}}]}"""

    val profile = requireNotNull(ColorOsPackProfile.load(builtinPack(compactManifest)) {})
    assertEquals("classic", profile.style)
    assertEquals(true, profile.artPlus)
    assertEquals("coloros-mask.png", profile.maskPath)

    val app = requireNotNull(profile.source(IconPackComponent("com.example.app", "com.example.app.Main")))
    assertEquals("coloros-monochrome/com_example_app.png", app.monochromePath)
    assertFalse(app.runtimeArtwork(dark = false))
    assertTrue(app.runtimeArtwork(dark = true))
    assertTrue(app.runtimeMonochrome)
    assertFalse(app.requiresLiveIcon)

    val clock = requireNotNull(profile.source(IconPackComponent("com.example.clock")))
    assertEquals("clock", clock.dynamicName)
    assertTrue(clock.requiresLiveIcon)
  }

  @Test fun loadRejectsExcessiveManifestEntriesAndOversizedManifest() {
    val entries = (0..10_000).joinToString(",") {
      """{"component":"com.example.app$it","modes":{"light":{"source_keys":[]},"dark":{"source_keys":[]}}}"""
    }
    val overEntriesJson =
      """{"schema_version":1,"style":"classic","art":"on","fallback":{"kind":"coloros-classic-v1","mask":"coloros-mask.png"},"source_files":{},"entries":[$entries]}"""
    assertThrows(IllegalArgumentException::class.java) {
      ColorOsPackProfile.load(builtinPack(overEntriesJson)) {}
    }

    val oversizedPack = BuiltinIconPack(
      key = "coloros-classic-art-on",
      id = "0".repeat(64),
      paths = setOf("coloros-source-manifest.json"),
    ) { _, maxBytes, _ ->
      throw IconPackException("Manifest limit $maxBytes exceeded")
    }
    assertThrows(IconPackException::class.java) {
      ColorOsPackProfile.load(oversizedPack) {}
    }
  }

  @Test fun loadParsesSchema2SlimManifestWithUnmaskedPathsAndWebpMonochrome() {
    val slimManifest =
      """{"schema_version":2,"style":"daylight","art":"off","fallback":{"kind":"coloros-style-v1","mask":"coloros-mask.png"},"unmasked_paths":["res/drawable-xxhdpi/com_example_app.webp"],"entries":[{"c":"com.example.app","m":"coloros-monochrome/com_example_app.webp","d":["clock"],"r":3}]}"""

    val profile = requireNotNull(ColorOsPackProfile.load(builtinPack(slimManifest)) {})
    assertEquals("daylight", profile.style)
    assertEquals(false, profile.artPlus)
    assertEquals(setOf("res/drawable-xxhdpi/com_example_app.webp"), profile.unmaskedPaths)

    val app = requireNotNull(profile.source(IconPackComponent("com.example.app", "com.example.app.Main")))
    assertEquals("coloros-monochrome/com_example_app.webp", app.monochromePath)
    assertTrue(app.runtimeArtwork(dark = false))
    assertTrue(app.runtimeArtwork(dark = true))
    assertFalse(app.runtimeMonochrome)
    assertEquals("clock", app.dynamicName)
    assertTrue(app.requiresLiveIcon)
  }
}
