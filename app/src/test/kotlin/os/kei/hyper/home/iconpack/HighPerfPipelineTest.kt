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
import org.junit.Assert.assertThrows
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

  @Test fun spoolIconEntriesStreamsLargeBatchAcrossChunkBoundariesAndRollsBackOnFailure() {
    val dir = temp.newFolder("spool-stream")
    fun pattern(size: Int, seed: Int): ByteArray = ByteArray(size) { idx -> ((idx * 31 + seed) and 0xFF).toByte() }
    val batch = linkedMapOf<String, ByteArray>()
    val expected = linkedMapOf<String, ByteArray>()

    // Exceeds the 8 MB ByteArrayOutputStream growth step inside one single batch (>10 MB total)
    // and mixes small blobs, exact 64 KB buffer boundaries, >64 KB blobs, shared references, and
    // duplicate <=16 KB templates with distinct array instances.
    for (i in 0 until 300) {
      val blob = pattern(32 * 1024 + (i % 7) * 137, i + 1)
      val name = "large/blob-$i.bin"
      batch[name] = blob
      expected[name] = blob.copyOf()
    }
    val exactBoundary = pattern(64 * 1024, 901)
    batch["boundary/exact-64k.bin"] = exactBoundary
    expected["boundary/exact-64k.bin"] = exactBoundary.copyOf()

    for (i in 0 until 4) {
      val huge = pattern(80 * 1024 + i * 19, 1000 + i)
      val name = "huge/entry-$i.bin"
      batch[name] = huge
      expected[name] = huge.copyOf()
    }

    val sharedLarge = pattern(24 * 1024, 777)
    batch["shared/first.bin"] = sharedLarge
    batch["shared/second.bin"] = sharedLarge
    expected["shared/first.bin"] = sharedLarge.copyOf()
    expected["shared/second.bin"] = sharedLarge.copyOf()

    val smallTemplate = pattern(4096, 555)
    for (i in 0 until 20) {
      batch["small/tmpl-$i.bin"] = smallTemplate.copyOf()
      expected["small/tmpl-$i.bin"] = smallTemplate.copyOf()
    }

    SpoolIconEntries.open(dir).use { spool ->
      spool.putAll(batch) {}
      batch.values.forEach { it.fill(0) }

      assertEquals(expected.size, spool.count)
      for (key in listOf(
        "large/blob-0.bin",
        "large/blob-79.bin",
        "large/blob-159.bin",
        "boundary/exact-64k.bin",
        "huge/entry-0.bin",
        "huge/entry-3.bin",
        "shared/first.bin",
        "shared/second.bin",
        "small/tmpl-0.bin",
        "small/tmpl-19.bin",
      )) {
        assertArrayEquals("Readback mismatch for $key", expected.getValue(key), spool.read(key))
      }

      val spoolFile = dir.listFiles()!!.single { it.extension == "spool" }
      val committedLength = spoolFile.length()
      val totalLogicalBytes = expected.values.sumOf { it.size.toLong() }
      assertTrue(committedLength > 9 * 1024 * 1024L)
      assertEquals(
        totalLogicalBytes - 24 * 1024L - 19 * 4096L,
        committedLength,
      )

      // Partial write failure AFTER flushing >64 KB chunks must roll back both physical file length
      // and in-memory slice metadata cleanly without corrupting earlier entries.
      val failingBatch = linkedMapOf(
        "rollback/chunk-0.bin" to pattern(70 * 1024, 3000),
        "rollback/chunk-1.bin" to pattern(70 * 1024, 3001),
        "rollback/chunk-2.bin" to pattern(70 * 1024, 3002),
      )
      var checks = 0
      assertThrows(IllegalStateException::class.java) {
        spool.append(failingBatch) {
          checks++
          // First 3 checks occur during validation; check #5 happens mid-stream after flushing chunk-0.
          if (checks >= 5) throw IllegalStateException("Simulated cancellation")
        }
      }
      assertEquals(committedLength, spoolFile.length())
      assertEquals(expected.size, spool.count)
      assertFalse("rollback/chunk-0.bin" in spool)
      assertArrayEquals(expected.getValue("huge/entry-3.bin"), spool.read("huge/entry-3.bin"))
      assertArrayEquals(expected.getValue("small/tmpl-19.bin"), spool.read("small/tmpl-19.bin"))
    }
  }

  @Test fun streamNativeFallbacksToOverlaySpoolsIncrementallyDeduplicatesAndEnforcesCollisions() {
    val suppliedBytes = pngBytes(192, 192, 10, 20, 30)
    val baseZipFile = temp.newFile("base-native.zip")
    simpleIconsZip(baseZipFile, mapOf("res/drawable-xxhdpi/com.supplied.app.png" to suppliedBytes))
    val spoolDir = temp.newFolder("fallback-spool")

    // Generate >16 KB PNG payloads for early targets so IdentityHashMap (not just smallDedupe)
    // is also exercised across res/, fancy_icons/, activityName, and pkgName.
    fun noisyPng(seed: Int): ByteArray {
      val raw = ByteArray(192 * (1 + 192 * 4))
      var state = seed * 747796405 + 289133645
      for (y in 0 until 192) {
        val rowStart = y * (1 + 192 * 4)
        raw[rowStart] = 0
        for (x in 0 until 192) {
          state = state * 1664525 + 1013904223
          val offset = rowStart + 1 + x * 4
          raw[offset] = ((state ushr 16) and 0xFF).toByte()
          raw[offset + 1] = ((state ushr 8) and 0xFF).toByte()
          raw[offset + 2] = (state and 0xFF).toByte()
          raw[offset + 3] = 255.toByte()
        }
      }
      return pngBytes(192, 192, 8, 6, raw)
    }

    val targets = (0 until 200).map { i ->
      IconPackComponent.parse("com.vendor.app$i/.MainActivity")!!
    } + listOf(IconPackComponent.parse("com.protected.app/.MainActivity")!!)

    val renderedPairs = HashMap<IconPackComponent, Pair<ByteArray, ByteArray>>(200)
    for (i in 0 until 200) {
      val target = targets[i]
      val day = if (i < 10) noisyPng(i + 1) else pngBytes(192, 192, i and 0xFF, (i * 3) and 0xFF, 200)
      val night = if (i % 2 == 0) day else {
        if (i < 10) noisyPng(i + 500) else pngBytes(192, 192, (i * 5) and 0xFF, 40, 80)
      }
      renderedPairs[target] = day to night
    }
    // Protected target would throw if renderPair were invoked for it.
    renderedPairs[targets.last()] = suppliedBytes to suppliedBytes

    SpoolIconEntries.open(spoolDir).use { spool ->
      ZipFile(baseZipFile).use { baseZip ->
        val overlay = HandoffArchiveOverlay(baseZip, spool)
        val written = IconPackExporter.streamNativeFallbacksToOverlay(
          overlay = overlay,
          targets = targets,
          protected = setOf("com.protected.app", "com.protected.app#com.protected.app.MainActivity"),
          renderPair = { target ->
            if (target.packageName == "com.protected.app") {
              throw AssertionError("Protected target must not be rendered")
            }
            renderedPairs[target]
          },
          check = {},
        )

        assertEquals(400, written.size)
        assertFalse("com.protected.app" in written)
        for (i in listOf(0, 1, 9, 198, 199)) {
          val pkg = "com.vendor.app$i"
          val act = nativeLauncherActivityName(targets[i])!!
          val (day, night) = renderedPairs.getValue(targets[i])
          assertArrayEquals(day, overlay.read("res/drawable-xxhdpi/$act.png", 4 * 1024 * 1024))
          assertArrayEquals(night, overlay.read("nightmode/res/drawable-xxhdpi/$act.png", 4 * 1024 * 1024))
          assertArrayEquals(day, overlay.read("fancy_icons/$act/day.png", 4 * 1024 * 1024))
          assertArrayEquals(day, overlay.read("res/drawable-xxhdpi/$pkg.png", 4 * 1024 * 1024))
          assertArrayEquals(night, overlay.read("nightmode/res/drawable-xxhdpi/$pkg.png", 4 * 1024 * 1024))
          if (i % 2 == 1) {
            assertArrayEquals(night, overlay.read("fancy_icons/$act/night.png", 4 * 1024 * 1024))
            assertArrayEquals(night, overlay.read("fancy_icons/$pkg/night.png", 4 * 1024 * 1024))
          } else {
            assertFalse("fancy_icons/$act/night.png" in overlay.paths())
          }
        }

        val spoolFile = spoolDir.listFiles()!!.single { it.extension == "spool" }
        val logicalSum = spool.sizes.values.sum()
        assertTrue(
          "Expected deduplicated spool (${spoolFile.length()}) < 60% of logical sum ($logicalSum)",
          spoolFile.length() * 10L < logicalSum * 6L,
        )

        // Duplicate activityName with identical PNGs succeeds cleanly.
        val dupTarget = IconPackComponent.parse("com.dup.pkg/.Shared")!!
        val dupDay = pngBytes(192, 192, 11, 22, 33)
        val dupNight = pngBytes(192, 192, 44, 55, 66)
        IconPackExporter.streamNativeFallbacksToOverlay(
          overlay = overlay,
          targets = listOf(dupTarget, dupTarget),
          protected = emptySet(),
          renderPair = { dupDay.copyOf() to dupNight.copyOf() },
          check = {},
        )

        // Same activityName with different rendered PNGs triggers collision guard.
        var toggle = false
        val collision = assertThrows(IllegalArgumentException::class.java) {
          IconPackExporter.streamNativeFallbacksToOverlay(
            overlay = overlay,
            targets = listOf(
              IconPackComponent.parse("com.collide.pkg/.Entry")!!,
              IconPackComponent.parse("com.collide.pkg/.Entry")!!,
            ),
            protected = emptySet(),
            renderPair = {
              toggle = !toggle
              if (toggle) dupDay to dupDay else dupNight to dupNight
            },
            check = {},
          )
        }
        assertTrue(collision.message.orEmpty().contains("Native fallback filename collision"))

        // Existing base archive entry not in protected triggers overwrite guard.
        val overwrite = assertThrows(IllegalArgumentException::class.java) {
          IconPackExporter.streamNativeFallbacksToOverlay(
            overlay = overlay,
            targets = listOf(IconPackComponent("com.supplied.app")),
            protected = emptySet(),
            renderPair = { dupDay to dupNight },
            check = {},
          )
        }
        assertTrue(overwrite.message.orEmpty().contains("Fallback would overwrite supplied artwork"))
      }
    }
  }
}
