package os.kei.hyper.home.iconpack

import com.android.zipflinger.ZipMap
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Random
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RawIconArchiveTest {
  @Test fun distinctAliasSourcesShareOneDestinationSortedBatch() {
    val aliases = linkedMapOf("c" to "one", "a" to "two", "b" to "three")
    assertEquals(listOf(listOf("a" to "two", "b" to "three", "c" to "one")), RawIconArchive.aliasBatches(aliases))
  }

  @Test fun repeatedAliasSourcesUseFirstAvailableBatch() {
    val aliases = linkedMapOf("f" to "z", "e" to "x", "d" to "y", "c" to "x", "b" to "y", "a" to "x")
    assertEquals(listOf(listOf("a" to "x", "b" to "y", "f" to "z"), listOf("c" to "x", "d" to "y"),
      listOf("e" to "x")), RawIconArchive.aliasBatches(aliases))
  }

  @Test fun largeAliasSetUsesOneBatchPerSourceOccurrence() {
    val aliases = (0 until 100_000).associate { it.toString().padStart(6, '0') to (it % 25_000).toString() }
    val batches = RawIconArchive.aliasBatches(aliases)
    assertEquals(4, batches.size)
    assertEquals(aliases.entries.map { it.toPair() }, batches.flatten())
    assertTrue(batches.all { it.size == 25_000 })
  }

  @Test fun diskStagedEntriesReplaceResourcesWithoutRetainingPayloads() {
    val directory = java.nio.file.Files.createTempDirectory("icon-spool-test").toFile()
    try {
      val source = File(directory, "original.zip")
      ZipOutputStream(source.outputStream()).use {
        it.putNextEntry(ZipEntry("kept.png"))
        it.write(byteArrayOf(7))
        it.closeEntry()
        it.putNextEntry(ZipEntry("old.png"))
        it.write(byteArrayOf(8))
        it.closeEntry()
      }
      val output = File(directory, "rewritten.zip")
      SpoolIconEntries.open(directory, IconPackLimits(maxExpandedBytes = 5)).use { spool ->
        val pixels = byteArrayOf(1, 2)
        spool.append(mapOf("day.png" to pixels, "alias.png" to pixels)) {}
        assertEquals(2L, directory.listFiles()!!.single { it.extension == "spool" }.length())
        pixels.fill(0)
        assertThrows(IconPackException::class.java) {
          spool.append(mapOf("overflow.png" to byteArrayOf(3, 4))) {}
        }
        RawIconArchive.write(source, output, includes = { it != "old.png" },
          spooled = spool, maxOutputBytes = MAX_OUTPUT)
      }
      ZipFile(output).use {
        assertEquals(setOf("kept.png", "day.png", "alias.png"), it.entries().asSequence().map { e -> e.name }.toSet())
        assertArrayEquals(byteArrayOf(1, 2), it.getInputStream(it.getEntry("day.png")).use { input -> input.readBytes() })
      }
      assertTrue(directory.listFiles()!!.none { it.extension == "spool" })
    } finally { directory.deleteRecursively() }
  }

  @get:Rule val temporary = TemporaryFolder()
  private data class Entry(val name: String, val bytes: ByteArray, val method: Int = ZipEntry.DEFLATED)

  @Test fun nullTransformMatchesDefaultWriteAndPreservesRawPayloads() {
    val source = fixture()
    val baseline = temporary.newFile()
    val transformed = temporary.newFile()
    val before = source.readBytes()
    val expected = RawIconArchive.write(source, baseline, maxOutputBytes = MAX_OUTPUT)
    val names = mutableListOf<String>()
    val actual = RawIconArchive.write(source, transformed, maxOutputBytes = MAX_OUTPUT,
      transform = { _, entry -> names += entry.name; null })
    assertEquals(expected.copy(outputBytes = transformed.length()), actual)
    assertArrayEquals(baseline.readBytes(), transformed.readBytes())
    assertEquals(listOf("stored.png", "deflated.png", "skip.txt", "metadata.txt"), names)
    assertArrayEquals(before, source.readBytes())
    for (name in names) assertArrayEquals(raw(source, name), raw(transformed, name))
  }

  @Test fun nullTransformPreservesOpaqueRawSidecarsBesideChangedImages() {
    val stored = randomBytes(3072)
    val deflated = randomBytes(4096)
    val source = archive(listOf(
      Entry("image.png", randomBytes(1024)),
      Entry("image.png.raw", stored, ZipEntry.STORED),
      Entry("independent.raw", deflated),
    ))
    val output = temporary.newFile()
    val visited = mutableListOf<String>()
    val result = RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT,
      transform = { _, entry ->
        visited += entry.name
        if (entry.name == "image.png") randomBytes(2048) else null
      })
    assertEquals(listOf("image.png", "image.png.raw", "independent.raw"), visited)
    assertEquals(1, result.transformedEntries)
    assertEquals(2, result.rawEntries)
    for ((name, expected) in listOf("image.png.raw" to stored, "independent.raw" to deflated)) {
      assertArrayEquals(raw(source, name), raw(output, name))
      ZipFile(output).use { zip ->
        assertArrayEquals(expected, zip.getInputStream(zip.getEntry(name)).use { it.readBytes() })
      }
    }
  }

  @Test fun progressCountsSelectedEntriesAndReplacements() {
    val checkpoints = mutableListOf<Pair<Int, Int>>()
    val result = RawIconArchive.write(fixture(), temporary.newFile(),
      includes = { it != "skip.txt" },
      replacements = mapOf("metadata.txt" to byteArrayOf(1), "new.txt" to byteArrayOf(2)),
      onProgress = { done, total -> checkpoints += done to total },
      maxOutputBytes = MAX_OUTPUT)
    val total = result.rawEntries + result.replacementEntries
    assertEquals((0..total).toList(), checkpoints.map { it.first }.distinct())
    assertTrue(checkpoints.all { it.second == total })
  }

  @Test fun transformationsWriteImmediatelyAndRespectFilterAndReplacementPrecedence() {
    val source = fixture()
    val output = temporary.newFile()
    val visited = mutableListOf<String>()
    val changed = randomBytes(4096)
    val metadata = "explicit replacement".toByteArray()
    var beforeFirstWrite = 0L
    val result = RawIconArchive.write(source, output,
      includes = { it != "skip.txt" && it != "metadata.txt" },
      replacements = linkedMapOf("metadata.txt" to metadata, "added.txt" to byteArrayOf(9)),
      maxOutputBytes = MAX_OUTPUT,
      transform = { zip, entry ->
        visited += entry.name
        if (entry.name == "stored.png") {
          assertArrayEquals(randomBytes(1024), zip.getInputStream(entry).use { it.readBytes() })
          beforeFirstWrite = output.length()
          changed
        } else {
          assertEquals("deflated.png", entry.name)
          assertTrue("Previous transformed payload must be written before the next callback",
            output.length() >= beforeFirstWrite + changed.size)
          null
        }
      })
    assertEquals(listOf("stored.png", "deflated.png"), visited)
    assertEquals(4, result.entries)
    assertEquals(1, result.transformedEntries)
    assertEquals(1, result.rawEntries)
    assertEquals(2, result.replacementEntries)
    ZipFile(output).use { zip ->
      assertEquals(ZipEntry.STORED, zip.getEntry("stored.png").method)
      assertArrayEquals(changed, zip.getInputStream(zip.getEntry("stored.png")).use { it.readBytes() })
      assertArrayEquals(metadata, zip.getInputStream(zip.getEntry("metadata.txt")).use { it.readBytes() })
      assertNull(zip.getEntry("skip.txt"))
      assertEquals(zip.entries().asSequence().sumOf { it.size }, result.expandedBytes)
    }
    assertArrayEquals(raw(source, "deflated.png"), raw(output, "deflated.png"))
  }

  @Test fun transformedEntriesStoreMediaAndDeflateTextDeterministically() {
    val source = fixture()
    val bytes = randomBytes(2048)
    val textBytes = "transformed text payload".repeat(32).encodeToByteArray()
    val outputs = List(2) { temporary.newFile() }
    for (output in outputs) {
      val result = RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT,
        transform = { _, entry ->
          when (entry.name) {
            "deflated.png" -> bytes
            "metadata.txt" -> textBytes
            else -> null
          }
        })
      assertEquals(2, result.transformedEntries)
      ZipFile(output).use { zip ->
        val pngEntry = zip.getEntry("deflated.png")
        assertEquals(ZipEntry.STORED, pngEntry.method)
        assertEquals(CRC32().also { it.update(bytes) }.value, pngEntry.crc)
        assertArrayEquals(bytes, zip.getInputStream(pngEntry).use { it.readBytes() })
        val txtEntry = zip.getEntry("metadata.txt")
        assertEquals(ZipEntry.DEFLATED, txtEntry.method)
        assertArrayEquals(textBytes, zip.getInputStream(txtEntry).use { it.readBytes() })
      }
    }
    assertArrayEquals(outputs[0].readBytes(), outputs[1].readBytes())
  }

  @Test fun newAndReplacedEncodedAssetsAreStoredWhileUntouchedRawEntriesStayBitIdentical() {
    val source = fixture()
    val output = temporary.newFile()
    val png = randomBytes(2048)
    val path = "fancy_icons/com.example/day.png"
    val manifest = "fancy_icons/com.example/manifest.xml"
    SpoolIconEntries.open(output.parentFile!!).use { additions ->
      additions.append(mapOf(path to png)) {}
      RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT, spooled = additions,
        replacements = mapOf("deflated.png" to png, manifest to "<Icon />".encodeToByteArray()))
    }
    ZipFile(output).use { zip ->
      val image = zip.getEntry(path)
      assertEquals(ZipEntry.STORED, image.method)
      assertArrayEquals(png, zip.getInputStream(image).use { it.readBytes() })
      assertEquals(ZipEntry.DEFLATED, zip.getEntry(manifest).method)
      assertEquals(ZipEntry.STORED, zip.getEntry("deflated.png").method)
    }
    assertArrayEquals(raw(source, "stored.png"), raw(output, "stored.png"))
  }

  @Test fun rawAliasesCopyCompressedPayloadsZeroCopyIncludingDualSelect() {
    val source = fixture()
    val output = temporary.newFile()
    val result = RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT,
      rawAliases = mapOf(
        "alias-a.png" to "deflated.png",
        "alias-b.png" to "deflated.png",
        "stored-alias.png" to "stored.png",
      ))
    assertEquals(7, result.entries)
    assertEquals(7, result.rawEntries)
    assertEquals(0, result.replacementEntries)
    assertArrayEquals(raw(source, "deflated.png"), raw(output, "deflated.png"))
    assertArrayEquals(raw(source, "deflated.png"), raw(output, "alias-a.png"))
    assertArrayEquals(raw(source, "deflated.png"), raw(output, "alias-b.png"))
    assertArrayEquals(raw(source, "stored.png"), raw(output, "stored-alias.png"))
  }

  @Test fun transformedOutputBudgetsUseNewSizesAndIncludeExplicitAdditions() {
    val source = archive(listOf(Entry("image.png", randomBytes(4096), ZipEntry.STORED)))
    val output = temporary.newFile()
    val result = RawIconArchive.write(source, output, maxOutputBytes = 400,
      replacements = mapOf("new.txt" to byteArrayOf(1)),
      limits = IconPackLimits(maxExpandedBytes = 4096),
      transform = { _, _ -> byteArrayOf(2) })
    assertEquals(2L, result.expandedBytes)
    assertTrue(output.length() <= 400)

    val small = archive(listOf(Entry("image.png", randomBytes(50), ZipEntry.STORED)))
    val expandedOutput = temporary.newFile()
    assertThrows(IconPackException::class.java) {
      RawIconArchive.write(small, expandedOutput, maxOutputBytes = MAX_OUTPUT,
        replacements = mapOf("new.txt" to ByteArray(60)),
        limits = IconPackLimits(maxExpandedBytes = 100),
        transform = { _, _ -> ByteArray(60) })
    }
    assertFalse(expandedOutput.exists())
  }

  @Test fun transformedEntryExpandedRatioAndPhysicalOutputLimitsFailClosed() {
    val source = archive(listOf(Entry("image.png", randomBytes(50))))
    val textSource = archive(listOf(Entry("manifest.xml", ByteArray(50) { 'a'.code.toByte() })))
    for (case in 0..3) {
      val output = temporary.newFile()
      assertThrows(IconPackException::class.java) {
        RawIconArchive.write(if (case == 2) textSource else source, output,
          maxOutputBytes = if (case == 3) 200 else MAX_OUTPUT,
          limits = when (case) {
            0 -> IconPackLimits(maxEntryBytes = 100)
            1 -> IconPackLimits(maxExpandedBytes = 100)
            2 -> IconPackLimits(maxCompressionRatio = 2)
            else -> IconPackLimits()
          },
          transform = { _, _ -> if (case == 2) ByteArray(8192) else randomBytes(1024) })
      }
      assertFalse("case $case", output.exists())
    }
    val fallback = temporary.newFile()
    assertThrows(IconPackException::class.java) {
      RawIconArchive.write(source, fallback, maxOutputBytes = 150, transform = { _, _ -> null })
    }
    assertFalse(fallback.exists())
  }

  @Test fun allSourceMetadataAndOutputEntryCountsAreAdmittedBeforeTransforming() {
    var calls = 0
    val unsafe = archive(listOf(Entry("../unsafe", byteArrayOf(1))))
    val output = temporary.newFile()
    assertThrows(IconPackException::class.java) {
      RawIconArchive.write(unsafe, output, includes = { false }, maxOutputBytes = MAX_OUTPUT,
        transform = { _, _ -> calls++; null })
    }
    assertFalse(output.exists())
    val valid = archive(listOf(Entry("valid.png", byteArrayOf(1))))
    val countOutput = temporary.newFile()
    assertThrows(IconPackException::class.java) {
      RawIconArchive.write(valid, countOutput, replacements = mapOf("extra" to byteArrayOf(2)),
        limits = IconPackLimits(maxEntries = 1), maxOutputBytes = MAX_OUTPUT,
        transform = { _, _ -> calls++; null })
    }
    assertEquals(0, calls)
    assertFalse(countOutput.exists())
  }

  @Test fun cancellationAndTransformFailuresDeletePartialOutputAndCloseReader() {
    val source = fixture()
    val before = source.readBytes()
    for (cancelViaCheck in listOf(false, true)) {
      val output = temporary.newFile()
      val failure = if (cancelViaCheck) CancellationException("cancel after transform") else IOException("transform")
      var cancel = false
      var reader: ZipFile? = null
      val actual = assertThrows(failure.javaClass) {
        RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT,
          check = { if (cancel) throw failure },
          transform = { zip, entry ->
            reader = zip
            if (entry.name == "deflated.png") {
              if (cancelViaCheck) cancel = true else throw failure
            }
            randomBytes(2048)
          })
      }
      assertSame(failure, actual)
      assertFalse(output.exists())
      assertThrows(IllegalStateException::class.java) { requireNotNull(reader).size() }
      assertArrayEquals(before, source.readBytes())
    }
  }

  @Test fun cancellationDuringRawFallbackStillRemovesPartialOutput() {
    val source = fixture()
    val output = temporary.newFile()
    val cancelled = CancellationException("stop during raw fallback")
    var calls = 0
    assertSame(cancelled, assertThrows(CancellationException::class.java) {
      RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT,
        check = { if (calls == 2) throw cancelled },
        transform = { _, _ -> calls++; null })
    })
    assertEquals(2, calls)
    assertFalse(output.exists())
  }

  @Test fun fortyThousandEntriesUseRawCopiesExceptForTheSingleChangedImage() {
    val count = 40_228
    val source = temporary.newFile()
    val bytes = randomBytes(64)
    ZipOutputStream(source.outputStream().buffered()).use { zip ->
      repeat(count) { index -> put(zip, Entry("res/drawable/icon$index.png", bytes,
        if (index % 2 == 0) ZipEntry.STORED else ZipEntry.DEFLATED)) }
    }
    val output = temporary.newFile()
    var calls = 0
    val result = RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT * 8,
      transform = { _, entry -> calls++; byteArrayOf(7).takeIf { entry.name == "res/drawable/icon0.png" } })
    assertEquals(count, calls)
    assertEquals(count, result.entries)
    assertEquals(count - 1, result.rawEntries)
    assertEquals(1, result.transformedEntries)
    ZipFile(output).use { assertEquals(count, it.size()) }
    for (index in listOf(1, 2, 20_001, 40_226, 40_227)) {
      val name = "res/drawable/icon$index.png"
      assertArrayEquals(raw(source, name), raw(output, name))
    }
  }

  @Test fun manyLargeTransformsAdvanceOutputBeforeAllocatingTheNextImage() {
    val count = 64
    val imageSize = 2 * 1024 * 1024
    val source = temporary.newFile()
    val inputBytes = randomBytes(imageSize)
    ZipOutputStream(source.outputStream().buffered()).use { zip ->
      repeat(count) { put(zip, Entry("image$it.png", inputBytes, ZipEntry.STORED)) }
    }
    val output = temporary.newFile()
    var calls = 0
    val result = RawIconArchive.write(source, output, maxOutputBytes = MAX_OUTPUT * 40,
      transform = { _, _ ->
        assertTrue("All earlier images must already be emitted", output.length() >= calls.toLong() * imageSize)
        calls++
        randomBytes(imageSize)
      })
    assertEquals(count, calls)
    assertEquals(count, result.transformedEntries)
    assertEquals(0, result.rawEntries)
    assertEquals(count.toLong() * imageSize, result.expandedBytes)
  }

  @Test fun storedAndDeflatedPayloadsSurviveFilteringReplacementAndAddition() {
    val directory = temporary.newFolder()
    val source = richFixture(directory)
    val before = sha256(source)
    val original = verifiedInventory(source)
    val replacements = linkedMapOf(
      "keihome-build-source.txt" to "replacement\n".toByteArray(),
      "fancy_icons/com.android.settings/manifest.xml" to
        "<Root frameRate=\"0\"><Image src=\"day.png\"/></Root>".toByteArray(),
      "new-metadata.txt" to "added\n".toByteArray(),
    )
    val output = File(directory, "output.zip").apply { createNewFile() }
    val result = RawIconArchive.write(source, output,
      includes = { it != "skip.txt" && it != "keihome-build-source.txt" },
      replacements = replacements, maxOutputBytes = MAX_OUTPUT)
    assertEquals(3, result.rawEntries)
    assertEquals(3, result.replacementEntries)
    assertEquals(6, result.entries)
    assertEquals(output.length(), result.outputBytes)
    val actual = verifiedInventory(output)
    assertEquals(result.entries, actual.size)
    assertEquals(actual.values.sumOf { it.size }, result.expandedBytes)
    assertEquals(ZipEntry.STORED, actual.getValue("keihome-build-source.txt").method)
    assertEquals(ZipEntry.DEFLATED, actual.getValue("fancy_icons/com.android.settings/manifest.xml").method)
    assertEquals(ZipEntry.DEFLATED, actual.getValue("new-metadata.txt").method)
    for ((name, expected) in original) {
      if (name == "skip.txt" || name in replacements) continue
      assertEquals("$name CRC, decoded content, method and raw bytes", expected, actual.getValue(name))
    }
    ZipFile(source).use { from -> ZipFile(output).use { to ->
      for (name in original.keys.filter { it.endsWith(".png") }) {
        assertArrayEquals(name, from.getInputStream(from.getEntry(name)).use { it.readBytes() },
          to.getInputStream(to.getEntry(name)).use { it.readBytes() })
      }
      for ((name, bytes) in replacements) {
        assertArrayEquals(name, bytes, to.getInputStream(to.getEntry(name)).use { it.readBytes() })
      }
      assertFalse(to.entries().asSequence().any { it.isDirectory })
    } }
    // The pinned library writes fixed DOS timestamps; no current wall clock enters these outputs.
    val second = File(directory, "second.zip")
    RawIconArchive.write(source, second,
      includes = { it != "skip.txt" && it != "keihome-build-source.txt" },
      replacements = replacements, maxOutputBytes = MAX_OUTPUT)
    assertEquals("Identical rewrites must be deterministic", sha256(output), sha256(second))
    assertEquals("Input is never modified", before, sha256(source))
  }

  @Test fun rejectsUnsafeDuplicateCollidingAndMalformedSourcesEvenWhenExcluded() {
    val directory = temporary.newFolder()
    val cases = listOf(
      listOf(Entry("../outside", byteArrayOf(1))),
      listOf(Entry("/absolute", byteArrayOf(1))),
      listOf(Entry("parent\\child", byteArrayOf(1))),
      listOf(Entry("parent", byteArrayOf(1)), Entry("parent/child", byteArrayOf(2))),
      listOf(Entry("same", byteArrayOf(1)), Entry("same/", byteArrayOf())),
      listOf(Entry("directory/", byteArrayOf(1))),
    )
    for ((index, entries) in cases.withIndex()) {
      val source = File(directory, "bad-$index.zip").also { writeTimedZip(it, entries) }
      val output = File(directory, "bad-$index-output.zip")
      rejected { RawIconArchive.write(source, output, includes = { false }, maxOutputBytes = MAX_OUTPUT) }
      assertFalse(output.exists())
    }
    val duplicate = File(directory, "duplicate.zip").also {
      writeTimedZip(it, listOf(Entry("one.bin", byteArrayOf(1)), Entry("two.bin", byteArrayOf(2))))
      val bytes = it.readBytes()
      val old = "two.bin".toByteArray()
      val replacement = "one.bin".toByteArray()
      for (offset in 0..bytes.size - old.size) {
        if (old.indices.all { bytes[offset + it] == old[it] }) replacement.copyInto(bytes, offset)
      }
      it.writeBytes(bytes)
    }
    val duplicateOutput = File(directory, "duplicate-output.zip")
    rejected { RawIconArchive.write(duplicate, duplicateOutput, maxOutputBytes = MAX_OUTPUT) }
    assertFalse(duplicateOutput.exists())
    val corrupt = File(directory, "corrupt.zip").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
    val corruptOutput = File(directory, "corrupt-output.zip")
    rejected { RawIconArchive.write(corrupt, corruptOutput, maxOutputBytes = MAX_OUTPUT) }
    assertFalse(corruptOutput.exists())
  }

  @Test fun budgetsAndReplacementPathsFailClosedWithoutChangingSourceOrExistingOutput() {
    val directory = temporary.newFolder()
    val source = richFixture(directory)
    val before = sha256(source)
    val bounds = listOf(
      IconPackLimits(maxInputBytes = source.length() - 1),
      IconPackLimits(maxEntries = 1),
      IconPackLimits(maxExpandedBytes = 1),
      IconPackLimits(maxEntryBytes = 1),
    )
    for ((index, limits) in bounds.withIndex()) {
      val output = File(directory, "limit-$index.zip")
      rejected { RawIconArchive.write(source, output, includes = { false }, maxOutputBytes = MAX_OUTPUT, limits = limits) }
      assertFalse(output.exists())
    }
    for ((index, replacements) in listOf(
      mapOf("../metadata" to byteArrayOf(1)),
      mapOf("metadata/" to byteArrayOf()),
      mapOf("res" to byteArrayOf(1)),
    ).withIndex()) {
      val output = File(directory, "replacement-$index.zip")
      rejected { RawIconArchive.write(source, output, replacements = replacements, maxOutputBytes = MAX_OUTPUT) }
      assertFalse(output.exists())
    }
    val tooSmall = File(directory, "output-budget.zip")
    rejected { RawIconArchive.write(source, tooSmall, maxOutputBytes = 1) }
    assertFalse(tooSmall.exists())
    val emptySource = File(directory, "empty.zip").also { writeTimedZip(it, emptyList()) }
    val outputEntryLimit = File(directory, "output-entry-budget.zip")
    rejected {
      RawIconArchive.write(emptySource, outputEntryLimit,
        replacements = mapOf("one" to byteArrayOf(1), "two" to byteArrayOf(2)),
        maxOutputBytes = MAX_OUTPUT, limits = IconPackLimits(maxEntries = 1))
    }
    assertFalse(outputEntryLimit.exists())
    val replacementExpansion = File(directory, "replacement-expanded-budget.zip")
    rejected {
      RawIconArchive.write(emptySource, replacementExpansion,
        replacements = mapOf("metadata" to ByteArray(100)), maxOutputBytes = MAX_OUTPUT,
        limits = IconPackLimits(maxExpandedBytes = 1))
    }
    assertFalse(replacementExpansion.exists())
    val bomb = File(directory, "ratio.zip").also { writeTimedZip(it, listOf(Entry("data", ByteArray(500_000)))) }
    val bombOutput = File(directory, "ratio-output.zip")
    rejected { RawIconArchive.write(bomb, bombOutput, includes = { false }, maxOutputBytes = MAX_OUTPUT) }
    assertFalse(bombOutput.exists())
    val replacementRatio = File(directory, "replacement-ratio.zip")
    rejected {
      RawIconArchive.write(emptySource, replacementRatio,
        replacements = mapOf("data" to ByteArray(500_000)), maxOutputBytes = MAX_OUTPUT,
        limits = IconPackLimits(maxCompressionRatio = 50))
    }
    assertFalse(replacementRatio.exists())
    val existing = File(directory, "existing.zip").apply { writeText("must survive") }
    val existingHash = sha256(existing)
    rejected { RawIconArchive.write(source, existing, maxOutputBytes = MAX_OUTPUT) }
    assertEquals(existingHash, sha256(existing))
    rejected { RawIconArchive.write(source, File(directory, "./source.zip"), maxOutputBytes = MAX_OUTPUT) }
    assertEquals(before, sha256(source))
  }

  @Test fun cancellationBeforeAndDuringRawTransferDeletesOnlyStaging() {
    val directory = temporary.newFolder()
    val source = richFixture(directory)
    val before = sha256(source)
    for (during in listOf(false, true)) {
      val output = File(directory, "cancel-$during.zip").apply { createNewFile() }
      val cancellation = CancellationException("raw rewrite cancelled")
      var sawOutput = false
      try {
        RawIconArchive.write(source, output, check = {
          if (!during || output.length() > 22) {
            sawOutput = output.length() > 22
            throw cancellation
          }
        }, maxOutputBytes = MAX_OUTPUT)
        fail("Cancellation swallowed")
      } catch (failure: CancellationException) {
        assertSame(cancellation, failure)
      }
      if (during) assertTrue("Cancellation must reach actual transfer, not only preflight", sawOutput)
      assertFalse(output.exists())
      assertEquals(before, sha256(source))
    }
  }

  private data class Verified(val size: Long, val crc: Long, val method: Int, val content: String, val raw: String)

  private fun richFixture(directory: File): File {
    val png = pngBytes(16, 16, 120, 160, 200)
    return File(directory, "source.zip").also { writeTimedZip(it, listOf(
      Entry("fancy_icons/", byteArrayOf(), ZipEntry.STORED),
      Entry("res/drawable-xxhdpi/com.android.settings.png", png, ZipEntry.STORED),
      Entry("fancy_icons/com.android.settings/day.png", png),
      Entry("fancy_icons/com.android.settings/manifest.xml", "<Root><Image src=\"day.png\"/></Root>".toByteArray()),
      Entry("labels/\u56fe\u6807.txt", "utf8 entry\n".toByteArray()),
      Entry("keihome-build-source.txt", "original\n".toByteArray(), ZipEntry.STORED),
      Entry("skip.txt", ByteArray(1024) { (it * 31).toByte() }),
    )) }
  }

  private fun writeTimedZip(file: File, entries: List<Entry>) {
    ZipOutputStream(file.outputStream().buffered()).use { zip ->
      for (entry in entries) {
        val metadata = ZipEntry(entry.name).apply {
          time = 0
          method = entry.method
          if (method == ZipEntry.STORED) {
            size = entry.bytes.size.toLong()
            compressedSize = size
            crc = CRC32().apply { update(entry.bytes) }.value
          }
        }
        zip.putNextEntry(metadata)
        zip.write(entry.bytes)
        zip.closeEntry()
      }
    }
  }

  private fun verifiedInventory(file: File): Map<String, Verified> {
    val map = ZipMap.from(file.toPath())
    val result = linkedMapOf<String, Verified>()
    RandomAccessFile(file, "r").use { raw -> ZipFile(file).use { zip ->
      val entries = zip.entries()
      while (entries.hasMoreElements()) {
        val entry = entries.nextElement()
        if (entry.isDirectory) continue
        val digest = MessageDigest.getInstance("SHA-256")
        val crc = CRC32()
        var count = 0L
        zip.getInputStream(entry).use { input ->
          val buffer = ByteArray(64 * 1024)
          while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
            crc.update(buffer, 0, read)
            count += read
          }
        }
        assertEquals(entry.name, entry.size, count)
        assertEquals(entry.name, entry.crc, crc.value)
        val payload = map.entries.getValue(entry.name).payloadLocation
        raw.seek(payload.first)
        val compressed = MessageDigest.getInstance("SHA-256")
        var left = entry.compressedSize
        val buffer = ByteArray(64 * 1024)
        while (left > 0) {
          val read = raw.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
          assertTrue(read > 0)
          compressed.update(buffer, 0, read)
          left -= read
        }
        assertNull("Duplicate fixture path", result.put(entry.name,
          Verified(count, crc.value, entry.method, hex(digest.digest()), hex(compressed.digest()))))
      }
    } }
    return result
  }

  private fun sha256(file: File): String = file.inputStream().use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
      val read = input.read(buffer)
      if (read < 0) break
      digest.update(buffer, 0, read)
    }
    hex(digest.digest())
  }

  private fun hex(bytes: ByteArray): String {
    val alphabet = "0123456789abcdef"
    val text = CharArray(bytes.size * 2)
    for (index in bytes.indices) {
      val value = bytes[index].toInt() and 255
      text[index * 2] = alphabet[value ushr 4]
      text[index * 2 + 1] = alphabet[value and 15]
    }
    return String(text)
  }

  private fun rejected(block: () -> Unit) {
    try { block(); fail("Expected bounded raw archive rejection") }
    catch (_: IOException) { }
    catch (_: IllegalArgumentException) { }
  }

  private fun fixture() = archive(listOf(
    Entry("empty/", byteArrayOf()),
    Entry("stored.png", randomBytes(1024), ZipEntry.STORED),
    Entry("deflated.png", randomBytes(1024)),
    Entry("skip.txt", byteArrayOf(1)),
    Entry("metadata.txt", byteArrayOf(2)),
  ))

  private fun archive(entries: List<Entry>) = temporary.newFile().also { file ->
    ZipOutputStream(file.outputStream()).use { zip -> entries.forEach { put(zip, it) } }
  }

  private fun put(zip: ZipOutputStream, entry: Entry) {
    zip.putNextEntry(ZipEntry(entry.name).apply {
      method = entry.method
      if (method == ZipEntry.STORED) {
        size = entry.bytes.size.toLong()
        compressedSize = size
        crc = CRC32().also { it.update(entry.bytes) }.value
      }
    })
    zip.write(entry.bytes)
    zip.closeEntry()
  }

  private fun raw(file: File, name: String): ByteArray {
    val location = ZipMap.from(file.toPath()).entries.getValue(name).payloadLocation
    return RandomAccessFile(file, "r").use {
      it.seek(location.first)
      ByteArray(location.size().toInt()).also(it::readFully)
    }
  }

  private fun randomBytes(size: Int) = ByteArray(size).also { Random(410).nextBytes(it) }

  companion object {
    private const val MAX_OUTPUT = 4L * 1024 * 1024
  }
}
