package os.kei.hyper.home.iconpack

import java.io.File
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.status.HandoffArchiveOverlay
import os.kei.hyper.home.xposed.LocalNativeIconValidator

class MamlNonAsciiPathVerifierTest {
  @get:Rule val temp = TemporaryFolder()
  private val root = "fancy_icons/com.示例.app/"
  private val png = NativeIconPngFixtures.rgba(4)

  @Test fun asciiManifestBytesAndRootSkipParsing() {
    val asciiRoot = "fancy_icons/com.example/"
    val entries = pack(asciiRoot, "<Image src='Day.png'/><Image src='Caf&#233;.png'/>",
      "day.png", "café.png", "cafe\u0301.png")
    withOverlay(entries) { _, overlay ->
      // Parsing would decode the numeric entity and cause a case-repair alias.
      val result = verify(overlay)
      assertFalse(overlay.hasChanges)
      assertEquals(entries.keys, overlay.paths())
      assertEquals(0, result.aliasedCount)
      assertTrue(result.unresolved.isEmpty())
    }
  }

  @Test fun nonAsciiRootRepairsCaseUsingRawZipAlias() {
    withOverlay(pack(root, "<Image src='Day.png'/>", "day.png")) { _, overlay ->
      val result = verify(overlay)
      val alias = mapOf("${root}Day.png" to "${root}day.png")
      assertEquals(alias, result.aliased)
      assertEquals(alias, overlay.rawAliases)
      assertArrayEquals(png, overlay.read("${root}Day.png", MAX_ENTRY_BYTES))
      assertTrue(overlay.inMemory.isEmpty())
      assertTrue(overlay.spooled.isEmpty)
      assertTrue(result.unresolved.isEmpty())
      assertEquals(0, verify(overlay).aliasedCount)
    }
  }

  @Test fun nonAsciiManifestRepairsNfcAndCaseUnderAsciiRoot() {
    val asciiRoot = "fancy_icons/com.example/"
    withOverlay(pack(asciiRoot, "<Image src='Café.png'/>", "cafe\u0301.png")) { _, overlay ->
      val result = verify(overlay)
      assertEquals(mapOf("${asciiRoot}Café.png" to "${asciiRoot}cafe\u0301.png"), overlay.rawAliases)
      assertEquals(1, result.aliasedCount)
      assertTrue(result.unresolved.isEmpty())
    }
  }

  @Test fun decomposedDirectoryRepairsOnlyWithinOwnDirectoryWithoutCrossDirInjection() {
    val decomposed = "fancy_icons/com.cafe\u0301/"
    val canonical = "fancy_icons/com.café/"
    val manifest = "<Icon><Image src='Day.png'/><Image src='café.png'/></Icon>".toByteArray()
    withOverlay(mapOf(
      "${decomposed}manifest.xml" to manifest,
      "${decomposed}day.png" to png,
      "${decomposed}cafe\u0301.png" to png,
      "${canonical}manifest.xml" to "<Icon><Image src='day.png'/></Icon>".toByteArray(),
      "${canonical}day.png" to png,
    )) { _, overlay ->
      val result = verify(overlay)
      assertTrue(result.unresolved.isEmpty())
      assertEquals(mapOf(
        "${decomposed}Day.png" to "${decomposed}day.png",
        "${decomposed}café.png" to "${decomposed}cafe\u0301.png",
      ), overlay.rawAliases)
      // Existing canonical directory must never receive cross-directory files.
      assertFalse("${canonical}Day.png" in overlay.paths())
      assertFalse("${canonical}café.png" in overlay.paths())
    }
  }

  @Test fun extractsStaticReferencesAcrossDayAndNightManifestRoots() {
    val roots = listOf(root, "layer_animating_icons/com.示例.app/2/fancy/", "animating_icons/com.示例.app/fancy/")
    for (prefix in listOf("", "nightmode/")) {
      for (base in roots) {
        val dir = prefix + base
        val body = """
          <Image srcExp="ifelse(#__darkmode,'Night.png','Day.png')"/>
          <Var name="asset" type="string" expression='ifelse(1,"Wide.webp","/external.png")'/>
          <Var name="ignored" type="number" expression="'unknown.png'"/>
          <DateTime src="Date.png"/>
          <Lottie src="Animation.json"/>
        """.trimIndent()
        withOverlay(pack(dir, body, "night.png", "day.png", "wide.webp", "date.png", "animation.json")) { _, overlay ->
          val result = verify(overlay)
          val expected = linkedMapOf(
            "${dir}Night.png" to "${dir}night.png",
            "${dir}Day.png" to "${dir}day.png",
            "${dir}Wide.webp" to "${dir}wide.webp",
            "${dir}Date.png" to "${dir}date.png",
          )
          // fancy_icons/ rejects .json files in LocalNativeIconValidator; layer/animating accept Lottie .json.
          if (!base.startsWith("fancy_icons/")) {
            expected["${dir}Animation.json"] = "${dir}animation.json"
            assertTrue(result.unresolved.isEmpty())
          } else {
            assertEquals(setOf("${dir}Animation.json"), result.unresolved)
          }
          assertEquals(expected, result.aliased)
        }
      }
    }
  }

  @Test fun layerRootRejectsNonAsciiAssetAliasAndNonLottieJsonForValidatorSafety() {
    val layerDir = "layer_animating_icons/com.示例.app/0/fancy/"
    val body = """
      <Image src="Day.png"/>
      <Image src="Café.png"/>
      <Var name="x" type="string" expression="'data.json'"/>
    """.trimIndent()
    withOverlay(pack(layerDir, body, "day.png", "café.png", "Data.json")) { _, overlay ->
      val result = verify(overlay)
      assertEquals(mapOf("${layerDir}Day.png" to "${layerDir}day.png"), result.aliased)
      assertEquals(setOf("${layerDir}Café.png", "${layerDir}data.json"), result.unresolved)
    }
  }

  @Test fun skipsIndexedImageAndDateTimePatterns() {
    val body = """
      <Image src="Num.png" srcid="#date"/>
      <DateTime src="hours.png" srcid=""/>
    """.trimIndent()
    withOverlay(pack(root, body, "Num_1.png", "hours_01.png")) { _, overlay ->
      assertFalse(verify(overlay).unresolved.isNotEmpty())
      assertFalse(overlay.hasChanges)
    }
  }

  @Test fun exactNfcWinsAndAmbiguousCaseMatchIsUnresolved() {
    val body = """
      <Image src="DAY.png"/>
      <Image src="Day.png"/>
      <Image src="Café.png"/>
    """.trimIndent()
    withOverlay(pack(root, body, "Day.png", "day.png", "Cafe\u0301.png", "café.png")) { _, overlay ->
      val result = verify(overlay)
      assertEquals(setOf("${root}DAY.png"), result.unresolved)
      assertEquals(mapOf("${root}Café.png" to "${root}Cafe\u0301.png"), result.aliased)
    }
  }

  @Test fun reportsMissingUnsafeAndCollidingReferencesWithoutAddingEntries() {
    val body = """
      <Image src="missing.png"/>
      <Image src="../outside.png"/>
      <Image src="Sprite.png"/>
      <Image src="Config.txt"/>
    """.trimIndent()
    withOverlay(pack(root, body, "sprite.png", "Sprite.png/child.png", "config.txt") +
      ("fancy_icons/com.other/missing.png" to png)) { _, overlay ->
      val result = verify(overlay)
      assertFalse(overlay.hasChanges)
      assertEquals(setOf("${root}missing.png", "${root}../outside.png",
        "${root}Sprite.png", "${root}Config.txt"), result.unresolved)
    }
  }

  @Test fun capsUnresolvedSampleAndKeepsRepairing() {
    val missing = (1..70).joinToString("") { "<Image src='missing$it.png'/>" }
    withOverlay(pack(root, missing + "<Image src='Day.png'/>", "day.png")) { _, overlay ->
      val result = verify(overlay)
      assertEquals((1..64).map { "${root}missing$it.png" }, result.unresolved.toList())
      assertEquals(1, result.aliasedCount)
    }
  }

  @Test fun checksEntryCountExpandedAndIndividualEntryBudgets() {
    val entries = pack(root, "<Image src='Day.png'/>", "day.png")
    for (limits in listOf(IconPackLimits(maxEntries = entries.size),
      IconPackLimits(maxExpandedBytes = entries.values.sumOf { it.size.toLong() }),
      IconPackLimits(maxEntryBytes = png.size.toLong() - 1))) {
      withOverlay(entries) { _, overlay ->
        assertEquals(setOf("${root}Day.png"), verify(overlay, limits).unresolved)
        assertFalse(overlay.hasChanges)
      }
    }
  }

  @Test fun ignoresMalformedManifestAndPropagatesCancellation() {
    withOverlay(mapOf(
      "${root}manifest.xml" to "<Icon><Image src='Day.png'/>".toByteArray(),
      "${root}day.png" to png,
    )) { _, overlay ->
      val result = verify(overlay)
      assertTrue(result.unresolved.isEmpty())
      assertFalse(overlay.hasChanges)
      assertThrows(CancellationException::class.java) {
        MamlNonAsciiPathVerifier.verifyAndRepair(overlay, MAX_ENTRY_BYTES) { throw CancellationException() }
      }
    }
  }

  @Test fun publishedRepairPassesLocalNativeValidatorAndPreservesOriginalBytes() {
    val manifest = ("<Icon version='1' width='48' height='48' screenWidth='1080' resDensity='480' " +
      "frameRate='0' useVariableUpdater='none'><Image x='0' y='0' w='48' h='48' " +
      "src='day.png' visibility='1'/></Icon>").toByteArray()
    val sourceEntry = "${root}Day.png"
    val expectedEntry = "${root}day.png"
    withOverlay(mapOf("${root}manifest.xml" to manifest, sourceEntry to png)) { input, overlay ->
      assertThrows(IllegalArgumentException::class.java) { LocalNativeIconValidator.validate(input) }
      assertEquals(mapOf(expectedEntry to sourceEntry), verify(overlay).aliased)
      val output = File(temp.root, "published.zip")
      RawIconArchive.write(input, output, includes = { it !in overlay.excluded },
        replacements = overlay.inMemory, rawAliases = overlay.rawAliases, maxOutputBytes = MAX_ENTRY_BYTES.toLong())
      LocalNativeIconValidator.validate(output)
      ZipFile(output).use { zip ->
        val original = zip.getEntry(sourceEntry)
        val alias = zip.getEntry(expectedEntry)
        assertEquals(original.compressedSize, alias.compressedSize)
        assertEquals(original.method, alias.method)
        assertArrayEquals(png, zip.getInputStream(alias).use { it.readBytes() })
        assertArrayEquals(manifest, zip.getInputStream(zip.getEntry("${root}manifest.xml")).use { it.readBytes() })
      }
    }
  }

  @Test fun layerRepairPassesLocalNativeValidatorWithoutBreakingConfigContract() {
    val layerBase = "layer_animating_icons/com.示例.app/"
    val config = "<Config><Variables><Variable name='layer0' value='0'/></Variables></Config>".toByteArray()
    val manifest = "<Icon version='1' frameRate='0' width='48' height='48'><Image name='img' x='0' y='0' w='48' h='48' src='bg.png'/></Icon>".toByteArray()
    withOverlay(mapOf(
      "${layerBase}config.xml" to config,
      "${layerBase}0/fancy/manifest.xml" to manifest,
      "${layerBase}0/fancy/Bg.png" to png,
    )) { input, overlay ->
      val result = verify(overlay)
      assertEquals(mapOf("${layerBase}0/fancy/bg.png" to "${layerBase}0/fancy/Bg.png"), result.aliased)
      assertTrue(result.unresolved.isEmpty())
      val output = File(temp.root, "published-layer.zip")
      RawIconArchive.write(input, output, includes = { it !in overlay.excluded },
        replacements = overlay.inMemory, rawAliases = overlay.rawAliases, maxOutputBytes = MAX_ENTRY_BYTES.toLong())
      LocalNativeIconValidator.validate(output)
    }
  }

  private fun pack(base: String, body: String, vararg assets: String): Map<String, ByteArray> =
    mapOf("${base}manifest.xml" to "<Icon>$body</Icon>".toByteArray()) + assets.associate { base + it to png }

  private fun verify(overlay: HandoffArchiveOverlay, limits: IconPackLimits = IconPackLimits()) =
    MamlNonAsciiPathVerifier.verifyAndRepair(overlay, MAX_ENTRY_BYTES, limits)

  private fun withOverlay(entries: Map<String, ByteArray>, run: (File, HandoffArchiveOverlay) -> Unit) {
    val input = File.createTempFile("source", ".zip", temp.root)
    ZipOutputStream(input.outputStream()).use { zip ->
      for ((path, bytes) in entries) {
        zip.putNextEntry(ZipEntry(path))
        zip.write(bytes)
        zip.closeEntry()
      }
    }
    ZipFile(input).use { zip ->
      SpoolIconEntries.open(temp.root).use { spool ->
        run(input, HandoffArchiveOverlay(zip, spool))
      }
    }
  }

  private companion object {
    const val MAX_ENTRY_BYTES = 64 * 1024
  }
}
