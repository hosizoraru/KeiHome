package os.kei.hyper.home.status

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.iconpack.SpoolIconEntries

class HandoffArchiveOverlayTest {
  @get:Rule val temp = TemporaryFolder()

  @Test fun excludeReplacedDropsStaleInMemoryLayerAnimatingEntries() {
    val zipFile = File(temp.root, "base.zip")
    ZipOutputStream(zipFile.outputStream()).use { out ->
      out.putNextEntry(ZipEntry("res/drawable-xxhdpi/xyz.nextalone.nnngram.png"))
      out.write(byteArrayOf(1, 2, 3))
      out.closeEntry()
    }
    ZipFile(zipFile).use { base ->
      SpoolIconEntries.open(temp.root).use { spool ->
        val overlay = HandoffArchiveOverlay(base, spool)
        // Simulate ForeignTelegramAliases adding in-memory layer_animating_icons before Monet runs.
        val aliasPaths = listOf(
          "layer_animating_icons/xyz.nextalone.nnngram/config.xml",
          "layer_animating_icons/xyz.nextalone.nnngram/0/quiet/quietImage.png",
          "nightmode/layer_animating_icons/xyz.nextalone.nnngram/config.xml",
        )
        overlay.putAllInMemory(aliasPaths.associateWith { byteArrayOf(9) })

        // Simulate PublishedGenericMonet writing fancy_icons/<pkg>/* and marking aliasPaths replaced.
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
    val zipFile = File(temp.root, "base.zip")
    ZipOutputStream(zipFile.outputStream()).use { out ->
      out.putNextEntry(ZipEntry("res/drawable-xxhdpi/com.example.base.png"))
      out.write(byteArrayOf(1, 2, 3))
      out.closeEntry()
    }
    val limits = os.kei.hyper.home.iconpack.IconPackLimits(maxEntries = 10, maxExpandedBytes = 64)
    ZipFile(zipFile).use { base ->
      SpoolIconEntries.open(temp.root, limits).use { spool ->
        val overlay = HandoffArchiveOverlay(base, spool)
        // Seed 6 masked source entries (2 per icon x 3 icons).
        for (i in 0 until 3) {
          overlay.putSpooled(mapOf(
            "fancy_icons/pkg.$i/iconBg_0.png" to byteArrayOf(1, 2, 3, 4),
            "fancy_icons/pkg.$i/iconBg_1.png" to byteArrayOf(5, 6, 7, 8),
          )) {}
        }
        assertEquals(6, spool.count)
        assertEquals(4L, spool.sizeOf("fancy_icons/pkg.0/iconBg_0.png"))
        assertNull(spool.sizeOf("fancy_icons/pkg.0/missing.png"))

        // Replace each icon with 3 new entries (total 9 new + 6 old = 15 > maxEntries=10)
        // while evicting replaced paths immediately before writing each icon.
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
}
