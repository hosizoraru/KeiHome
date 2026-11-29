package os.kei.hyper.home.iconpack

import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import os.kei.hyper.home.status.HandoffArchiveOverlay
import os.kei.hyper.home.xposed.ConvertedIconArchive

class HighPerfPipelineTest {
  @get:Rule val temp = TemporaryFolder()

  private fun sha256Hex(file: File): String =
    MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

  private fun sha1Hex(file: File): String =
    MessageDigest.getInstance("SHA-1").digest(file.readBytes()).joinToString("") { "%02x".format(it) }

  private fun descriptionXml(): ByteArray =
    ("<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
      "<MIUI-Theme><title>PerfTest</title><author>KeiHome</author><designer>KeiHome</designer>" +
      "<version>1.0</version><uiVersion>13</uiVersion>" +
      "<description>Local icon import by KeiHome. Artwork: PerfTest.</description></MIUI-Theme>")
      .toByteArray(Charsets.UTF_8)

  private fun simpleIconsZip(file: File, entries: Map<String, ByteArray>) {
    ZipOutputStream(file.outputStream()).use { zip ->
      for ((name, bytes) in entries) {
        ImageArchiveZip.writeBytes(zip, name, bytes) {}
      }
    }
  }

  @Test fun mtzEnvelopeWriterStreamsOnceWithValidZip32AndMatchesInspectPrepared() {
    val icons = temp.newFile("icons.zip")
    val day = NativeIconPngFixtures.rgba(192) { _, _ -> 255 }
    val night = NativeIconPngFixtures.rgba(192) { x, y -> if (x == 0 && y == 0) 240 else 255 }
    simpleIconsZip(
      icons,
      mapOf(
        "res/drawable-xxhdpi/com.example.app.png" to day,
        "nightmode/res/drawable-xxhdpi/com.example.app.png" to night,
      ),
    )
    val preview = NativeIconPngFixtures.rgba(64) { _, _ -> 255 }
    val mtz = temp.newFile("out.mtz")
    var lastBytes = 0L
    val result = MtzEnvelopeWriter.write(
      target = mtz,
      descriptionXml = descriptionXml(),
      iconsFile = icons,
      previewPng = preview,
      onIconsBytes = { done, _ -> lastBytes = done },
    )
    assertEquals(icons.length(), result.iconsSize)
    assertEquals(icons.length(), lastBytes)
    assertEquals(sha1Hex(icons), result.iconsSha1)
    assertEquals(sha256Hex(icons), result.iconsSha256)
    assertEquals(mtz.length(), result.archiveSize)

    ZipFile(mtz).use { zip ->
      assertEquals(3, zip.size())
      assertEquals(ZipEntry.DEFLATED, zip.getEntry("description.xml").method)
      assertEquals(ZipEntry.STORED, zip.getEntry("icons").method)
      assertEquals(ZipEntry.STORED, zip.getEntry("preview/preview_icons_0.png").method)
      assertArrayEquals(icons.readBytes(), zip.getInputStream(zip.getEntry("icons")).use { it.readBytes() })
      assertArrayEquals(preview, zip.getInputStream(zip.getEntry("preview/preview_icons_0.png")).use { it.readBytes() })
    }

    val expectedDigests = ConvertedIconArchive.Digests(result.iconsSha1, result.iconsSha256)
    val prepared = ConvertedIconArchive.inspectPrepared(mtz, "CONVERTED_APK", icons, expectedDigests)
    val full = ConvertedIconArchive.inspect(mtz, "CONVERTED_APK")
    assertEquals(full, prepared)
  }

  @Test fun spoolIconEntriesDeduplicatesRepeatedSmallTemplatesAcrossBatches() {
    val sharedManifest = "<Icon version=\"1\" width=\"192\" height=\"192\" />".toByteArray(Charsets.UTF_8)
    val sharedBg = NativeIconPngFixtures.mask(192)
    assertTrue(sharedBg.size <= 16 * 1024)
    val dir = temp.newFolder("spool")
    SpoolIconEntries.open(dir).use { spool ->
      for (i in 0 until 50) {
        spool.putAll(
          mapOf(
            "fancy_icons/com.app.$i/manifest.xml" to sharedManifest.copyOf(),
            "fancy_icons/com.app.$i/bg.png" to sharedBg.copyOf(),
          ),
        ) {}
      }
      assertEquals(100, spool.count)
      // Physical spool file must be much smaller than 50 un-deduplicated copies.
      val spoolFiles = dir.listFiles().orEmpty()
      assertEquals(1, spoolFiles.size)
      assertTrue(
        "Expected deduplicated spool <= 4x single template, was ${spoolFiles[0].length()}",
        spoolFiles[0].length() <= (sharedManifest.size + sharedBg.size) * 4L,
      )
      for (i in listOf(0, 17, 49)) {
        assertArrayEquals(sharedManifest, spool.read("fancy_icons/com.app.$i/manifest.xml"))
        assertArrayEquals(sharedBg, spool.read("fancy_icons/com.app.$i/bg.png"))
      }
    }
  }

  @Test fun handoffOverlayRawAliasFlushesZeroCopyAndKeepsDisjointState() {
    val base = temp.newFile("base.zip")
    val day = NativeIconPngFixtures.rgba(192) { _, _ -> 255 }
    simpleIconsZip(base, mapOf("res/drawable-xxhdpi/com.example.png" to day))
    val out = temp.newFile("aliased.zip")
    SpoolIconEntries.open(temp.root).use { spool ->
      ZipFile(base).use { zip ->
        val overlay = HandoffArchiveOverlay(zip, spool)
        assertTrue(overlay.putAlias("res/drawable-xxhdpi/com.example#Main.png", "res/drawable-xxhdpi/com.example.png", 4 * 1024 * 1024))
        assertTrue(overlay.contains("res/drawable-xxhdpi/com.example#Main.png"))
        assertEquals(day.size.toLong(), overlay.entrySize("res/drawable-xxhdpi/com.example#Main.png"))
        assertArrayEquals(day, overlay.read("res/drawable-xxhdpi/com.example#Main.png", 4 * 1024 * 1024))
        RawIconArchive.write(
          source = base,
          output = out,
          includes = { it !in overlay.excluded },
          replacements = overlay.inMemory,
          spooled = overlay.spooled.takeUnless { it.isEmpty },
          rawAliases = overlay.rawAliases,
          maxOutputBytes = IconPackLimits().maxInputBytes,
        )
      }
    }
    ZipFile(out).use { zip ->
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/com.example.png"))
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/com.example#Main.png"))
      assertArrayEquals(day, zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/com.example#Main.png")).use { it.readBytes() })
    }
  }

  @Test fun prevalidatedPaletteEntriesMatchCanonicalAndVerifyDerivedAppearanceCopies() {
    val day = NativeIconPngFixtures.rgba(192) { _, _ -> 255 }
    val night = NativeIconPngFixtures.rgba(192) { x, y -> if (x == 0 && y == 0) 200 else 255 }
    val mask = NativeIconPngFixtures.mask(192)
    val bg = NativeIconPngFixtures.mask(192)
    val canonical = NativePaletteIcon.entries("com.example.app", day, night, mask, bg)
    val fast = NativePaletteIcon.entriesPrevalidated("com.example.app", 192, day, night, mask, bg)
    assertEquals(canonical.keys, fast.keys)
    for ((k, v) in canonical) {
      assertArrayEquals("Mismatch for $k", v, fast[k])
    }

    val maskCache = NativePaletteIcon.ValidatedMaskCache()
    assertTrue(
      NativePaletteIcon.recognizes(
        "com.example.app",
        fast.getValue("fancy_icons/com.example.app/manifest.xml"),
        day, night, mask, bg,
        maskCache = maskCache,
      ),
    )

    val source = temp.newFile("primary.icons")
    simpleIconsZip(source, fast)
    val light = File(temp.root, "light.icons")
    val dark = File(temp.root, "dark.icons")
    val res = NativeAppearanceVariants.write(source, light, dark, verifyDerived = true)
    assertEquals(1, res.flattened)
    assertEquals(1, res.paletteFlattened)
    assertEquals(0, res.retained)
    ZipFile(light).use { z ->
      assertFalse(z.entries().asSequence().any { it.name.startsWith("fancy_icons/") })
      assertArrayEquals(day, z.getInputStream(z.getEntry("res/drawable-xxhdpi/com.example.app.png")).use { it.readBytes() })
    }
    ZipFile(dark).use { z ->
      assertFalse(z.entries().asSequence().any { it.name.startsWith("fancy_icons/") })
      assertArrayEquals(night, z.getInputStream(z.getEntry("res/drawable-xxhdpi/com.example.app.png")).use { it.readBytes() })
      assertArrayEquals(night, z.getInputStream(z.getEntry("nightmode/res/drawable-xxhdpi/com.example.app.png")).use { it.readBytes() })
    }
  }
}
