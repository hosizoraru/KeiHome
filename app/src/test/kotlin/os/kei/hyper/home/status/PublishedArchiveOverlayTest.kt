package os.kei.hyper.home.status

import java.io.File
import java.util.zip.ZipFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.NativeIconPngFixtures
import os.kei.hyper.home.iconpack.NativeLayerConfig
import os.kei.hyper.home.iconpack.RawIconArchive
import os.kei.hyper.home.iconpack.SpoolIconEntries
import os.kei.hyper.home.iconpack.writeZipEntries
import os.kei.hyper.home.xposed.LocalNativeIconValidator

class PublishedArchiveOverlayTest {
  @get:Rule val temp = TemporaryFolder()

  @Test fun excludeReplacedDropsStaleInMemoryLayerAnimatingEntries() {
    val zipFile = writeZipEntries(
      File(temp.root, "base.zip"),
      "res/drawable-xxhdpi/xyz.nextalone.nnngram.png" to byteArrayOf(1, 2, 3),
    )
    ZipFile(zipFile).use { base ->
      SpoolIconEntries.open(temp.root).use { spool ->
        val overlay = HandoffArchiveOverlay(base, spool)
        val aliasPaths = listOf(
          "layer_animating_icons/xyz.nextalone.nnngram/config.xml",
          "layer_animating_icons/xyz.nextalone.nnngram/0/quiet/quietImage.png",
          "nightmode/layer_animating_icons/xyz.nextalone.nnngram/config.xml",
        )
        overlay.putAllInMemory(aliasPaths.associateWith { byteArrayOf(9) })

        val monetOutputs = mapOf(
          "fancy_icons/xyz.nextalone.nnngram/manifest.xml" to "<Icon/>".toByteArray(),
          "fancy_icons/xyz.nextalone.nnngram/mask.png" to byteArrayOf(4, 5),
        )
        overlay.putSpooled(monetOutputs) {}
        overlay.excludeReplaced(aliasPaths, monetOutputs.keys)

        val finalPaths = overlay.paths()
        for (stale in aliasPaths) {
          assertFalse("Stale in-memory alias must be excluded: $stale", stale in finalPaths)
          assertFalse("Stale in-memory alias must be removed from inMemory: $stale", stale in overlay.inMemory)
          assertNull(overlay.read(stale, 1024))
        }
        for ((path, expected) in monetOutputs) {
          assertTrue("Monet output must remain: $path", path in finalPaths)
          assertEquals(expected.toList(), overlay.read(path, 1024)?.toList())
        }
      }
    }
  }

  @Test fun spooledReadsStayLinearAndImmediateExclusionFreesEntryBudget() {
    val zipFile = writeZipEntries(
      File(temp.root, "base.zip"),
      "res/drawable-xxhdpi/com.example.base.png" to byteArrayOf(1, 2, 3),
    )
    val limits = IconPackLimits(maxEntries = 10, maxExpandedBytes = 64)
    ZipFile(zipFile).use { base ->
      SpoolIconEntries.open(temp.root, limits).use { spool ->
        val overlay = HandoffArchiveOverlay(base, spool)
        for (i in 0 until 3) {
          overlay.putSpooled(mapOf(
            "fancy_icons/pkg.$i/iconBg_0.png" to byteArrayOf(1, 2, 3, 4),
            "fancy_icons/pkg.$i/iconBg_1.png" to byteArrayOf(5, 6, 7, 8),
          )) {}
        }
        assertEquals(6, spool.count)
        assertEquals(4L, spool.sizeOf("fancy_icons/pkg.0/iconBg_0.png"))
        assertNull(spool.sizeOf("fancy_icons/pkg.0/missing.png"))

        for (i in 0 until 3) {
          val day = overlay.read("fancy_icons/pkg.$i/iconBg_0.png", 1024)!!
          val night = overlay.read("fancy_icons/pkg.$i/iconBg_1.png", 1024)!!
          val written = mapOf(
            "fancy_icons/pkg.$i/day.png" to day,
            "fancy_icons/pkg.$i/night.png" to night,
            "fancy_icons/pkg.$i/mask.png" to byteArrayOf(9, 9),
          )
          overlay.excludeReplaced(
            listOf("fancy_icons/pkg.$i/iconBg_0.png", "fancy_icons/pkg.$i/iconBg_1.png"),
            written.keys,
          )
          overlay.putSpooled(written) {}
        }
        assertEquals(9, spool.count)
        val paths = overlay.paths()
        for (i in 0 until 3) {
          assertFalse("fancy_icons/pkg.$i/iconBg_0.png" in paths)
          assertTrue("fancy_icons/pkg.$i/mask.png" in paths)
        }
      }
    }
  }

  @Test fun quietLayerPromotionChangesOnlyAnExplicitQuietBase() {
    val variables = mapOf("layer0" to "0", "layer1" to "1", "layer_only_quiet0" to "true",
      "layer_only_fancy1" to "true", "fancy_work" to "true")
    fun promote(v: Map<String, String>): ByteArray? {
      val tags = v.entries.joinToString("") { """<Variable name="${it.key}" value="${it.value}"/>""" }
      return PublishedQuietLayers.promote("<Config><Variables>$tags</Variables></Config>".toByteArray(),
        setOf("0", "1"))
    }
    val result = NativeLayerConfig.parse(requireNotNull(promote(variables)), IconPackLimits())
    assertEquals(setOf("0", "1"), result.fancyOnly)
    assertTrue(result.quietOnly.isEmpty())
    assertNull(promote(variables - "layer_only_quiet0"))
    assertNull(promote(variables + ("use_quiet_when_anim_layer0" to "true")))
    assertNull(promote(variables + ("layer0" to "background")))
  }

  @Test fun onlyGeneratedPlateOptsOutOfMinuteUpdates() {
    val base = "layer_animating_icons/example/"
    val archive = writeZipEntries(
      temp.newFile("layers.zip"),
      base + "config.xml" to """<Config><Variables><Variable name="layer0" value="0"/>
        <Variable name="layer1" value="1"/><Variable name="layer_only_quiet0" value="true"/>
        </Variables></Config>""".toByteArray(),
      base + "0/quiet/quietImage.png" to NativeIconPngFixtures.minimalPng(),
      base + "1/fancy/manifest.xml" to """<Icon frameRate="0" useVariableUpdater="DateTime.Minute"/>""".toByteArray(),
    )
    ZipFile(archive).use { zip ->
      SpoolIconEntries.open(temp.root).use { spool ->
        val overlay = HandoffArchiveOverlay(zip, spool)
        PublishedQuietLayers.prepare(overlay) {}
        assertEquals(setOf(base + "config.xml", base + "0/fancy/manifest.xml"), overlay.inMemory.keys)
        val plate = overlay.inMemory.getValue(base + "0/fancy/manifest.xml").decodeToString()
        assertTrue(plate.contains("""useVariableUpdater="none""""))
      }
    }
  }

  @Test fun publishedHyperKeepsQuietPngAndAnimatedForeground() {
    val path = System.getenv("KEIHOME_TEST_QUIET_HYPER")
    assumeTrue("Original pandora Hyper dark variant", !path.isNullOrBlank())
    val file = File(requireNotNull(path))
    val output = File(temp.root, "icons")
    ZipFile(file).use { zip ->
      SpoolIconEntries.open(temp.root).use { spool ->
        val overlay = HandoffArchiveOverlay(zip, spool)
        PublishedQuietLayers.prepare(overlay) {}
        RawIconArchive.write(file, output, replacements = overlay.inMemory,
          maxOutputBytes = 256L * 1024 * 1024, rawAliases = overlay.rawAliases, spooled = spool)
      }
      LocalNativeIconValidator.validate(output)
      ZipFile(output).use { out ->
        fun ZipFile.data(p: String) = getInputStream(requireNotNull(getEntry(p))).use { it.readBytes() }
        val paths = out.entries().asSequence().map { it.name }.toSet()
        val promoted = paths.filter { p ->
          p.endsWith("/config.xml") && !zip.data(p).contentEquals(out.data(p))
        }
        assertEquals(49, promoted.size)
        for (owner in listOf("com.miui.gallery.MainActivity", "com.android.mms.ui.MmsTabActivity",
          "com.miui.weather2.ActivityWeatherMain", "com.android.deskclock.DeskClockTabActivity",
          "com.android.camera.Camera", "com.android.vending.AssetBrowserActivity", "org.telegram.messenger.beta")) {
          assertTrue(owner, "layer_animating_icons/$owner/config.xml" in promoted)
        }
        val images = mutableSetOf<String>()
        for (name in promoted) {
          val root = name.removeSuffix("config.xml")
          val config = NativeLayerConfig.parse(out.data(root + "config.xml"), IconPackLimits(),
            availableLayers = NativeLayerConfig.availableLayerDirectories(root, paths))
          assertTrue(name, "0" in config.fancyOnly)
          val xml = out.data(root + "0/fancy/manifest.xml").decodeToString()
          assertTrue(name, xml.contains("""frameRate="0" useVariableUpdater="none""""))
          val image = xml.substringAfter("src=\"").substringBefore('"')
          images += image
          assertArrayEquals(zip.data(root + "0/quiet/quietImage.png"), out.data(root + "0/fancy/" + image))
        }
        assertEquals(setOf("quietImage.png", "bg.png", "keihome_plate.png"), images)
        val rewritten = promoted.toSet() + promoted.map { it.removeSuffix("config.xml") + "0/fancy/manifest.xml" }
        for (entry in zip.entries().asSequence().filter { !it.isDirectory }) {
          val p = entry.name
          if (p !in rewritten) {
            assertArrayEquals(p, zip.data(p), out.data(p))
          }
        }
      }
      System.getenv("KEIHOME_TEST_PLATE_OUTPUT")?.takeIf { it.isNotBlank() }?.let {
        output.copyTo(File(it))
      }
    }
  }
}
