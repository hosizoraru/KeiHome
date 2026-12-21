package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IconPackArchiveTest {
  @get:Rule val temporary = TemporaryFolder()

  /** Opt-in coverage for a local report without committing third-party artwork. */
  @Test fun suppliedNativeArchiveImportsAndCopiesWithoutChangingItsPayload() {
    // Accept either a standalone icons ZIP or an MTZ containing the exact root icons.
    val path = System.getenv("KEIHOME_TEST_ICON_ARCHIVE")?.takeIf { it.isNotBlank() }
    org.junit.Assume.assumeTrue(path != null)
    val source = File(requireNotNull(path))
    assertTrue("KEIHOME_TEST_ICON_ARCHIVE must point to a readable file", source.isFile && source.canRead())
    val nested = temporary.newFile()
    val originalHash = sha256(source)
    val index = IconPackArchive().inspect(source, nested)
    assertTrue(index.format in setOf(IconPackFormat.MIUI_ICONS, IconPackFormat.MIUI_MTZ))
    assertTrue(index.entries.isNotEmpty())
    val nativeHash = sha256(if (index.format == IconPackFormat.MIUI_MTZ) nested else source)
    assertEquals(nativeHash, index.nativeIconsSha256)
    val store = IconPackStore(temporary.newFolder())
    val imported = source.inputStream().use { store.import(it, source.name) }
    val repeated = source.inputStream().use { store.import(it, "renamed.zip") }
    assertFalse(imported.alreadyPresent)
    assertTrue(repeated.alreadyPresent)
    assertEquals(imported.record.id, repeated.record.id)
    assertEquals(index.format, imported.record.format)
    assertEquals(originalHash, sha256(imported.record.originalFile))
    assertEquals(nativeHash, imported.record.nativeIconsSha256)
    if (index.format == IconPackFormat.MIUI_MTZ) {
      assertEquals(nativeHash, sha256(requireNotNull(imported.record.iconsFile)))
    }
    val output = temporary.newFile()
    val copied = IconPackArchive().copyNativeModule(imported.record, output, temporary.newFile())
    assertEquals(IconPackFormat.MIUI_ICONS, copied.format)
    assertEquals(index.entries.map { it.nativeName }, copied.entries.map { it.nativeName })
    assertEquals(nativeHash, sha256(output))
    assertEquals(originalHash, sha256(source))
    println("Native archive format=${index.format} entries=${index.entries.size} notices=${index.notices} " +
      "sourceSha256=$originalHash nativeSha256=$nativeHash")
  }

  @Test fun standaloneModuleKeepsDirectoryEntriesMamlAndOpaqueFancyAssets() {
    val manifest = ("<Icon version='2' useVariableUpdater='DateTime'>" +
      "<VariableBinders><BroadcastBinder action='android.intent.action.DATE_CHANGED'/></VariableBinders>" +
      "<Var name='night'><![CDATA[ifelse(#value,1,0)]]></Var>" +
      "<Image src='common.png'/><Image src='dark.png'/></Icon>").toByteArray()
    // Asset filenames need not reveal their encoding; native MAML owns their decoding.
    val opaqueAsset = "RIFF\u0004\u0000\u0000\u0000WEBP".toByteArray()
    val native = zipEntries(
      "fancy_icons/" to byteArrayOf(), "fancy_icons/org.example.Calendar/" to byteArrayOf(),
      "fancy_icons/org.example.Calendar/manifest.xml" to manifest,
      "fancy_icons/org.example.Calendar/common.png" to png,
      "fancy_icons/org.example.Calendar/dark.png" to opaqueAsset,
      "res/drawable-xxhdpi/org.example.png" to png,
      "transform_config.xml" to "<IconTransform><ScaleX>1.0</ScaleX></IconTransform>".toByteArray())
    val store = IconPackStore(temporary.newFolder())
    val record = store.import(native.inputStream(), "icons.zip").record
    val output = temporary.newFile()
    val index = IconPackArchive().copyNativeModule(record, output, temporary.newFile())
    assertEquals(IconPackFormat.MIUI_ICONS, index.format)
    assertEquals(setOf("org.example", "org.example.Calendar"), index.entries.map { it.nativeName }.toSet())
    assertTrue(IconPackNotice.NATIVE_ANIMATION_PREVIEW_UNSUPPORTED in index.notices)
    assertArrayEquals(native, output.readBytes())
    assertArrayEquals(manifest, IconPackArchive.readEntry(output, "fancy_icons/org.example.Calendar/manifest.xml", 4096))
    assertArrayEquals(opaqueAsset, IconPackArchive.readEntry(output, "fancy_icons/org.example.Calendar/dark.png", 4096))
  }

  @Test fun stagedNativeCopyReportsBytesAndRejectsChangedSourceBeforeZipValidation() {
    val bytes = zipEntries("res/drawable/org.example.png" to png)
    val store = IconPackStore(temporary.newFolder())
    val record = store.import(bytes.inputStream(), "native.zip").record
    val output = temporary.newFile()
    val scratch = temporary.newFile()
    val progress = mutableListOf<Pair<Long, Long>>()
    var validating = false
    fun copy() = IconPackArchive().copyNativeModule(record, output, scratch,
      onBytes = { done, total -> progress += done to total },
      onValidating = { validating = true })

    assertEquals(record.nativeIconsSha256, copy().nativeIconsSha256)
    assertEquals(0L to bytes.size.toLong(), progress.first())
    assertEquals(bytes.size.toLong() to bytes.size.toLong(), progress.last())
    assertTrue(validating)
    assertArrayEquals(bytes, output.readBytes())

    record.originalFile.appendBytes(byteArrayOf(0))
    validating = false
    val error = assertThrows(IconPackException::class.java) { copy() }
    assertEquals("Native icons checksum mismatch", error.message)
    assertFalse(validating)
  }

  @Test fun nativeNightPrefixSelectsItsOwnArtworkAndKeepsOriginalBytes() {
    val index = inspect(file(zipEntries("res/drawable-xxhdpi/org.example.png" to png,
      "nightmode/res/drawable-xxhdpi/org.example.png" to png)))
    val variants = (index.entries.single().dark as IconPackArtwork.Archive).variants
    assertEquals(2, variants.size)
    assertEquals(IconNightMode.DARK, variants.single { it.path.startsWith("nightmode/") }.qualifiers.night)
    assertEquals(IconNightMode.ANY, variants.single { !it.path.startsWith("nightmode/") }.qualifiers.night)
  }

  @Test fun nativeLayersAndQuietSnapshotsAcceptContentSignaturesAndCopyEveryByte() {
    val webp = webp("VP8X" to webpCanvas(1, 1), "VP8 " to vp8(1, 1))
    val jpeg = jpeg()
    val resources = arrayOf(
      "res/drawable-xxhdpi/com.twitter.android/0.png" to png,
      "res/drawable-xxhdpi/com.twitter.android/1.png" to webp,
      "res/drawable-xxhdpi/dev.example.lossless.png" to webp("VP8L" to vp8l(1, 1)),
      "layer_animating_icons/com.netease.cloudmusic/config.xml" to
        "<Config><Variables><Variable name='layer0' value='0'/></Variables></Config>".toByteArray(),
      "layer_animating_icons/com.netease.cloudmusic/0/quiet/quietImage.png" to jpeg,
    )
    val bytes = zipEntries(*resources)
    val store = IconPackStore(temporary.newFolder())
    val record = store.import(bytes.inputStream(), "perfect-local.zip").record
    val copied = temporary.newFile()
    val index = IconPackArchive().copyNativeModule(record, copied, temporary.newFile())
    assertEquals(setOf("com.twitter.android", "com.netease.cloudmusic", "dev.example.lossless"),
      index.entries.map { it.nativeName }.toSet())
    val layers = index.entries.first { it.nativeName == "com.twitter.android" }.light as IconPackArtwork.Archive
    assertEquals(2, layers.layers.size)
    val snapshot = index.entries.first { it.nativeName == "com.netease.cloudmusic" }.light as IconPackArtwork.Archive
    assertTrue(snapshot.snapshot)
    assertFalse(snapshot.nativeLayers)
    assertArrayEquals(bytes, record.originalFile.readBytes())
    assertArrayEquals(bytes, copied.readBytes())
    resources.forEach { (path, payload) ->
      assertArrayEquals(payload, IconPackArchive.readEntry(copied, path, payload.size))
    }
    assertEquals(sha256(record.originalFile), index.nativeIconsSha256)
  }

  @Test fun layeredQuietPreviewUsesChildBoundsEvenWithACompletedSnapshot() {
    val name = "org.example.music"
    val root = "layer_animating_icons/$name/"
    val config = """
      <Config><Variables>
        <Variable name="layer0" value="plate"/>
        <Variable name="layer1" value="art"/>
      </Variables></Config>
    """.trimIndent().toByteArray()
    val layers = listOf("plate/quiet/quietImage.png", "art/quiet/quietImage.png").map { root + it }
    val layerEntries = listOf(root + "config.xml" to config) + layers.map { it to png }
    val completed = root + "quiet/quietImage.png"
    for (hasCompleted in listOf(false, true)) {
      val entries = if (hasCompleted) layerEntries + (completed to png) else layerEntries
      val artwork = inspect(file(zipEntries(*entries.toTypedArray()))).entries.single().light as IconPackArtwork.Archive
      assertTrue(artwork.snapshot)
      assertTrue(artwork.nativeLayers)
      assertEquals(layers, artwork.layers.map { it.single().path })
      assertEquals(layers, artwork.variants.map { it.path })
    }
  }

  @Test fun layeredQuietPreviewFallsBackToRootWhenASlotIsMissingOrInvalid() {
    val root = "layer_animating_icons/org.example.music/"
    val config = """
      <Config><Variables>
        <Variable name="layer0" value="plate"/>
        <Variable name="layer1" value="art"/>
        <Variable name="layer_only_fancy1" value="true"/>
      </Variables></Config>
    """.trimIndent().toByteArray()
    val completed = root + "quiet/quietImage.png"
    val slot = root + "art/quiet/quietImage.png"
    val placeholder = byteArrayOf(0)
    val entries = listOf(root + "config.xml" to config, root + "plate/quiet/quietImage.png" to png)
    for (slots in listOf(emptyList(), listOf(slot to placeholder))) {
      val archive = file(zipEntries(*(entries + slots + (completed to png)).toTypedArray()))
      val artwork = inspect(archive).entries.single().light as IconPackArtwork.Archive
      assertTrue(artwork.snapshot)
      assertFalse(artwork.nativeLayers)
      assertTrue(artwork.layers.isEmpty())
      assertEquals(completed, artwork.variants.single().path)

      val corrupt = file(zipEntries(*(entries + slots + (completed to placeholder)).toTypedArray()))
      val failure = assertThrows(IconPackException::class.java) { inspect(corrupt) }
      val firstInvalid = if (slots.isEmpty()) completed else slot
      assertTrue(failure.message.orEmpty().startsWith("Invalid native raster header: $firstInvalid ("))
    }
  }

  @Test fun rasterHeaderAcceptsJpegFramesAndAllThreeWebpHeadersUnderArbitraryNativeNames() {
    val payloads = listOf(jpeg(), jpeg(progressive = true),
      webp("VP8 " to vp8(7, 11)), webp("VP8L" to vp8l(7, 11)),
      webp("VP8X" to webpCanvas(7, 11), "VP8 " to vp8(7, 11)),
      webp("VP8X" to webpCanvas(7, 11), "VP8L" to vp8l(7, 11)))
    payloads.forEachIndexed { index, payload ->
      val path = "res/drawable-xxhdpi/dev.unlisted.app$index.png"
      val archive = file(zipEntries(path to payload))
      assertEquals("dev.unlisted.app$index", inspect(archive).entries.single().nativeName)
      assertArrayEquals(payload, IconPackArchive.readEntry(archive, path, payload.size))
    }
  }

  @Test fun jpegMetadataUsesBoundedStreamingSkipAndChecksCancellation() {
    val bytes = jpeg(metadataSegments = 8)
    var skips = 0
    var largestRead = 0
    val input = object : ByteArrayInputStream(bytes) {
      override fun skip(count: Long): Long { skips++; return super.skip(count) }
      override fun read(buffer: ByteArray, offset: Int, count: Int): Int {
        largestRead = maxOf(largestRead, count)
        return super.read(buffer, offset, count)
      }
    }
    assertEquals(IconRasterHeader.Size(7, 11), IconRasterHeader.read(input, bytes.size.toLong()))
    assertTrue(skips > 0)
    assertTrue("Header parsing must not allocate/read the whole JPEG", largestRead <= 24)
    val tooMuchMetadata = jpeg(metadataSegments = 17)
    assertThrows(IOException::class.java) {
      IconRasterHeader.read(tooMuchMetadata.inputStream(), tooMuchMetadata.size.toLong())
    }
    var checks = 0
    assertThrows(CancellationException::class.java) {
      IconRasterHeader.read(bytes.inputStream(), bytes.size.toLong()) {
        if (++checks == 20) throw CancellationException()
      }
    }
  }

  @Test fun rasterHeaderRejectsTruncationBadLengthsSignaturesAndOversizeDimensions() {
    val webp = webp("VP8X" to webpCanvas(7, 11), "VP8 " to vp8(7, 11))
    val invalid = listOf(
      png.copyOf(23),
      png.copyOf().apply { this[11] = 12 }, // IHDR must declare 13 bytes.
      pngDimensions(8193, 1), pngDimensions(8192, 8192), pngDimensions(0, 1),
      jpeg().copyOf(12), jpeg(width = 8193), jpeg(width = 8192, height = 8192),
      jpeg().apply { this[5] = 1 }, // Frame segment length below minimum.
      byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 0xd9.toByte()) + ByteArray(20),
      webp.copyOf(webp.size - 1),
      webp.copyOf().apply { this[4] = (this[4].toInt() + 2).toByte() },
      webp("VP8X" to webpCanvas(7, 11)), // Canvas metadata is not an image.
      webp("VP8X" to webpCanvas(8193, 1), "VP8 " to vp8(7, 11)),
      webp("VP8X" to webpCanvas(8, 11), "VP8 " to vp8(7, 11)),
      webp("VP8X" to (webpCanvas(7, 11) + byteArrayOf(0)), "VP8 " to vp8(7, 11)),
      webp("VP8 " to vp8(7, 11).apply { this[3] = 0 }),
      webp("VP8 " to vp8(8193, 1)),
      webp("VP8L" to vp8l(8193, 1)),
      webp("VP8L" to vp8l(8192, 8192)),
      webp("VP8L" to vp8l(7, 11).apply { this[4] = (this[4].toInt() or 0xe0).toByte() }),
      webp("VP8 " to vp8(7, 11).copyOf(9)),
      webp("VP8L" to vp8l(7, 11).copyOf(4)),
    )
    invalid.forEachIndexed { index, bytes ->
      val failure = assertThrows("Invalid header fixture $index", IOException::class.java) {
        inspect(file(zipEntries("res/drawable-xxhdpi/dev.invalid.app.png" to bytes)))
      }
      assertTrue(failure.message.orEmpty().contains("dev.invalid.app.png"))
    }
  }

  @Test fun rasterHeaderKeepsPngFastPathAndHandlesStreamsWithoutSkipOrFullReads() {
    val pngInput = object : ByteArrayInputStream(png) {
      var consumed = 0
      override fun read(buffer: ByteArray, offset: Int, count: Int): Int =
        super.read(buffer, offset, count).also { if (it > 0) consumed += it }
    }
    assertEquals(IconRasterHeader.Size(1, 1), IconRasterHeader.read(pngInput, png.size.toLong()))
    assertEquals("PNG should read only its dimension header", 24, pngInput.consumed)
    val bytes = jpeg(metadataSegments = 1)
    val stream = object : InputStream() {
      val source = ByteArrayInputStream(bytes)
      override fun read() = source.read()
      override fun read(buffer: ByteArray, offset: Int, count: Int) = source.read(buffer, offset, minOf(count, 1))
      override fun skip(count: Long) = 0L
    }
    assertEquals(IconRasterHeader.Size(7, 11), IconRasterHeader.read(stream, bytes.size.toLong()))
    assertEquals(IconRasterHeader.Size(8192, 4096),
      IconRasterHeader.read(pngDimensions(8192, 4096).inputStream(), png.size.toLong()))
  }

  @Test fun requireSquareLosslessAcceptsPngAndVp8lAndRejectsLossyOrRectangular() {
    assertEquals(1, IconRasterHeader.requireSquareLossless(png))
    val losslessWebp = webp("VP8L" to vp8l(192, 192))
    assertEquals(192, IconRasterHeader.requireSquareLossless(losslessWebp))
    assertThrows(IOException::class.java) {
      IconRasterHeader.requireSquareLossless(webp("VP8 " to vp8(192, 192)))
    }
    assertThrows(IOException::class.java) {
      IconRasterHeader.requireSquareLossless(jpeg())
    }
    assertThrows(IOException::class.java) {
      IconRasterHeader.requireSquareLossless(webp("VP8L" to vp8l(192, 128)))
    }
    assertThrows(IOException::class.java) {
      IconRasterHeader.requireSquareLossless(webp("VP8L" to vp8l(513, 513)))
    }
  }

  @Test fun misnamedRastersStillObeyArchiveInputExpansionAndEntryLimits() {
    val bytes = zipEntries("res/drawable-xxhdpi/dev.example.png" to jpeg())
    assertThrows(IOException::class.java) { inspect(file(bytes), IconPackLimits(maxInputBytes = bytes.size - 1L)) }
    assertThrows(IOException::class.java) { inspect(file(bytes), IconPackLimits(maxEntryBytes = 8)) }
    val two = zipEntries("res/drawable-xxhdpi/dev.one.png" to png,
      "res/drawable-xxhdpi/dev.two.png" to webp("VP8L" to vp8l(1, 1)))
    assertThrows(IOException::class.java) { inspect(file(two), IconPackLimits(maxEntries = 1)) }
  }

  @Test fun readsNativeMtzWithoutRewritingOriginalOrExtractingEntryPaths() {
    val inner = zipEntries("res/drawable-xxhdpi/org.example.png" to png,
      "res/drawable-night-xxhdpi/org.example.png" to png)
    val outer = zipEntries("description.xml" to "<MIUI-Theme><title>Example &amp; icons</title><author>Creator</author><version>2</version></MIUI-Theme>".toByteArray(),
      "icons" to inner, "preview/preview_icons_0.jpg" to byteArrayOf(1, 2), "wallpaper/default.jpg" to byteArrayOf(3))
    val source = file(outer)
    val copiedIcons = File(temporary.root, "fixed-icons")
    val index = IconPackArchive().inspect(source, copiedIcons)
    assertEquals(IconPackFormat.MIUI_MTZ, index.format)
    assertEquals("Example & icons", index.description.title)
    assertEquals("Creator", index.description.author)
    assertEquals("preview/preview_icons_0.jpg", index.previews.single().path)
    assertEquals("org.example", index.entries.single().nativeName)
    assertEquals(2, (index.entries.single().dark as IconPackArtwork.Archive).variants.size)
    assertEquals(sha256(copiedIcons), index.nativeIconsSha256)
    assertArrayEquals(inner, copiedIcons.readBytes())
    assertArrayEquals(outer, source.readBytes())
    assertFalse(File(temporary.root, "res").exists())
    assertFalse(File(temporary.root, "wallpaper").exists())
  }

  @Test fun classicZipResolvesModeSpecificFiltersAndKeepsMissingArtworkExplicit() {
    val source = file(zipEntries(
      "res/xml/appfilter.xml" to filter("day"), "res/xml-night/appfilter.xml" to filter("night"),
      "res/drawable/day.png" to png, "res/drawable-night-xxhdpi/night.png" to png,
      "res/drawable/icon.xml" to "<vector/>".toByteArray()))
    val index = inspect(source)
    assertEquals(IconPackFormat.CLASSIC_ZIP, index.format)
    val entry = index.entries.single()
    assertEquals(IconPackComponent("org.example", "org.example.Main"), entry.component)
    assertEquals("res/drawable/day.png", (entry.light as IconPackArtwork.Archive).variants.single().path)
    assertEquals("res/drawable-night-xxhdpi/night.png", (entry.dark as IconPackArtwork.Archive).variants.single().path)
    val missing = inspect(file(zipEntries("assets/appfilter.xml" to filter("missing")))).entries.single()
    assertNull(missing.light)
    assertNull(missing.dark)
  }

  @Test fun nativeHandoffPreservesNightVariantsMasksAndAnimationBytes() {
    val native = zipEntries("res/drawable-xxhdpi/org.example.png" to png,
      "res/drawable-night-xxhdpi/org.example.png" to png, "res/drawable/icon_mask.png" to png,
      "fancy_icons/org.clock/manifest.xml" to "<Icon><Image src='face.png'/></Icon>".toByteArray(),
      "fancy_icons/org.clock/face.png" to png, "transform_config.xml" to "<Config/>".toByteArray())
    val mtz = zipEntries("icons" to native, "description.xml" to "<MIUI-Theme><title>Night</title></MIUI-Theme>".toByteArray())
    for (source in listOf(native, mtz)) {
      val store = IconPackStore(temporary.newFolder())
      val record = store.import(source.inputStream(), "native.zip").record
      val output = temporary.newFile()
      val index = IconPackArchive().copyNativeModule(record, output, temporary.newFile())
      assertEquals(IconPackFormat.MIUI_ICONS, index.format)
      assertArrayEquals(native, output.readBytes())
      assertEquals(record.nativeIconsSha256, index.nativeIconsSha256)
      assertTrue(IconPackNotice.NATIVE_ANIMATION_PREVIEW_UNSUPPORTED in index.notices)
      assertThrows(IOException::class.java) { IconPackArchive().copyNativeModule(record, record.iconsFile ?: record.originalFile, temporary.newFile()) }
    }
  }

  @Test fun packerThemeRootKeepsLayeredNativePayloadAndMetadata() {
    val native = zipEntries("res/drawable-xxhdpi/org.example/0.png" to png,
      "res/drawable-xxhdpi/org.example/1.png" to png,
      "transform_config.xml" to "<Config><SupportLayerIcon>true</SupportLayerIcon></Config>".toByteArray())
    val description = """<?xml version="1.0" encoding="UTF-8"?>
      <theme><version>1.0</version><uiVersion>10</uiVersion>
      <author><![CDATA[Packer author]]></author><title><![CDATA[Layered & local]]></title>
      <authors><author name="Nested contributor"/></authors></theme>"""
    val store = IconPackStore(temporary.newFolder())
    val result = store.import(zipEntries("icons" to native,
      "description.xml" to description.toByteArray()).inputStream(), "reporter.mtz")
    assertEquals(IconPackFormat.MIUI_MTZ, result.record.format)
    val index = IconPackArchive().inspect(result.record.originalFile, temporary.newFile())
    assertEquals("Layered & local", index.description.title)
    assertEquals("Packer author", index.description.author)
    val artwork = index.entries.single().light as IconPackArtwork.Archive
    assertTrue(artwork.nativeLayers)
    assertFalse(artwork.snapshot)
    assertEquals(2, artwork.layers.size)
    val output = temporary.newFile()
    IconPackArchive().copyNativeModule(result.record, output, temporary.newFile())
    assertArrayEquals(native, output.readBytes())
  }

  @Test fun unrelatedDescriptionRootsRemainRejected() {
    val native = zipEntries("res/drawable-xxhdpi/org.example.png" to png)
    assertThrows(IOException::class.java) {
      inspect(file(zipEntries("icons" to native,
        "description.xml" to "<unrelated><title>Not a theme</title></unrelated>".toByteArray())))
    }
  }

  @Test fun compiledApkShapeDefersMappingToAndroidInsteadOfGuessingObfuscatedNames() {
    val index = inspect(file(zipEntries("AndroidManifest.xml" to byteArrayOf(3, 0, 8, 0),
      "resources.arsc" to byteArrayOf(2, 0), "res/hAN.xml" to byteArrayOf(3, 0, 8, 0))))
    assertEquals(IconPackFormat.APK, index.format)
    assertTrue(index.entries.isEmpty())
  }

  @Test fun classicConversionKeepsItsSourceTitleAndAuthor() {
    val index = inspect(file(zipEntries("appfilter.xml" to filter("day"),
      "res/drawable/day.png" to png,
      "description.xml" to ("<MIUI-Theme><title>Local style &amp; artwork</title>" +
        "<author>Source authors</author><description>User-supplied conversion</description></MIUI-Theme>").toByteArray())))
    assertEquals(IconPackFormat.CLASSIC_ZIP, index.format)
    assertEquals("Local style & artwork", index.description.title)
    assertEquals("Source authors", index.description.author)
    assertEquals("User-supplied conversion", index.description.description)
  }

  @Test fun rejectsUnsafePathsInOuterAndNestedArchives() {
    for (path in listOf("../escape.png", "/absolute.png", "res/../outside", "res//bad", "res/./bad", "C:/bad", "res\\bad", "bad\u0000name")) {
      assertThrows(path, IOException::class.java) { inspect(file(zipEntries(path to png))) }
      assertThrows(path, IOException::class.java) { inspect(file(zipEntries("icons" to zipEntries(path to png)))) }
    }
  }

  @Test fun rejectsDuplicatesFileDirectoryCollisionsAndInvalidNestedFormats() {
    val duplicate = zipEntries("aaa" to byteArrayOf(1), "bbb" to byteArrayOf(2))
    // Patch equally sized names in both local and central headers to construct a duplicate ZIP.
    for (i in 0..duplicate.size - 3) if (duplicate[i] == 98.toByte() && duplicate[i + 1] == 98.toByte() && duplicate[i + 2] == 98.toByte()) {
      duplicate[i] = 97; duplicate[i + 1] = 97; duplicate[i + 2] = 97
    }
    assertThrows(IOException::class.java) { inspect(file(duplicate)) }
    assertThrows(IOException::class.java) { inspect(file(zipEntries("res" to png, "res/drawable/org.example.png" to png))) }
    assertThrows(IOException::class.java) { inspect(file(zipEntries("icons" to "not a zip".toByteArray()))) }
    assertThrows(IOException::class.java) { inspect(file(zipEntries("icons.zip" to zipEntries("res/drawable/org.example.png" to png)))) }
    assertThrows(IOException::class.java) { inspect(file(zipEntries("icons" to zipEntries("icons" to zipEntries("res/drawable/org.example.png" to png))))) }
    assertThrows(IOException::class.java) { inspect(file(byteArrayOf(80, 75, 3, 4))) }
    assertThrows(IOException::class.java) { inspect(file(zipEntries("res/drawable/org.fake.png" to "not png".toByteArray()))) }
  }

  @Test fun validatesCrcRatherThanTrustingCentralDirectorySizes() {
    val marker = "integrity-marker".toByteArray()
    val bytes = zipEntries("res/drawable/org.example.png" to marker, stored = true)
    val offset = (0..bytes.size - marker.size).first { bytes.copyOfRange(it, it + marker.size).contentEquals(marker) }
    bytes[offset] = 0
    assertThrows(IOException::class.java) { inspect(file(bytes)) }
  }

  @Test fun enforcesEntryExpansionAndSharedNestedEntryBudget() {
    val archive = file(zipEntries("res/drawable/org.example.png" to png, "extra" to ByteArray(2048)))
    assertThrows(IOException::class.java) { inspect(archive, IconPackLimits(maxEntries = 1)) }
    assertThrows(IOException::class.java) { inspect(archive, IconPackLimits(maxEntryBytes = 1024)) }
    assertThrows(IOException::class.java) { inspect(archive, IconPackLimits(maxCompressionRatio = 2)) }
    val inner = zipEntries("res/drawable/org.example.png" to png)
    val mtz = file(zipEntries("icons" to inner))
    assertThrows(IOException::class.java) { inspect(mtz, IconPackLimits(maxEntries = 1)) }
    assertThrows(IOException::class.java) { inspect(mtz, IconPackLimits(maxExpandedBytes = inner.size.toLong() - 1)) }
  }

  @Test fun nestedContainerDoesNotConsumeFinalResourceBudgetAndHandoffStaysLossless() {
    val padding = ByteArray(4096)
    val extra = ByteArray(64)
    val inner = zipEntries("res/drawable/org.example.png" to png, "opaque" to padding)
    val outer = zipEntries("icons" to inner, "extra" to extra)
    val cap = (png.size + padding.size + extra.size).toLong()
    assertTrue(inner.size + extra.size <= cap)
    assertTrue(inner.size + extra.size + png.size + padding.size > cap)
    val limits = IconPackLimits(maxExpandedBytes = cap, maxEntryBytes = padding.size.toLong())
    val store = IconPackStore(temporary.newFolder(), limits)
    val record = store.import(outer.inputStream(), "bounded.mtz").record
    val output = temporary.newFile()
    val index = IconPackArchive(limits).copyNativeModule(record, output, temporary.newFile())
    assertEquals(IconPackFormat.MIUI_MTZ, record.format)
    assertEquals(IconPackFormat.MIUI_ICONS, index.format)
    assertArrayEquals(outer, record.originalFile.readBytes())
    assertArrayEquals(inner, requireNotNull(record.iconsFile).readBytes())
    assertArrayEquals(inner, output.readBytes())
  }

  @Test fun outerPayloadAndInnerResourcesStillShareOneFinalResourceBudget() {
    val padding = ByteArray(4096)
    val extra = ByteArray(64)
    val cap = (png.size + padding.size + extra.size).toLong()
    val limits = IconPackLimits(maxExpandedBytes = cap, maxEntryBytes = padding.size + 1L)
    fun outer(innerPadding: ByteArray, outerExtra: ByteArray) = file(zipEntries(
      "icons" to zipEntries("res/drawable/org.example.png" to png, "opaque" to innerPadding),
      "extra" to outerExtra))
    assertEquals(IconPackFormat.MIUI_MTZ, inspect(outer(padding, extra), limits).format)
    // Each level fits on its own: the combined final resources must still reject one extra byte.
    assertThrows(IOException::class.java) { inspect(outer(padding, ByteArray(extra.size + 1)), limits) }
    assertThrows(IOException::class.java) { inspect(outer(ByteArray(padding.size + 1), extra), limits) }
    assertThrows(IOException::class.java) { inspect(outer(ByteArray(cap.toInt()), byteArrayOf()),
      limits.copy(maxEntryBytes = cap)) }
  }

  @Test fun intermediateExemptionIsExactAndDoesNotApplyToApkOrInnerPayloads() {
    val inner = zipEntries("res/drawable/org.example.png" to png)
    val cap = inner.size.toLong()
    val limits = IconPackLimits(maxExpandedBytes = cap)
    assertEquals(IconPackFormat.MIUI_MTZ, inspect(file(zipEntries("icons" to inner)), limits).format)
    for (name in listOf("icons.zip", "assets/icons")) {
      assertThrows(IOException::class.java) { inspect(file(zipEntries(
        "res/drawable/org.example.png" to png, name to inner)), limits) }
    }
    assertThrows(IOException::class.java) { inspect(file(zipEntries("icons" to inner,
      "AndroidManifest.xml" to byteArrayOf(3), "resources.arsc" to byteArrayOf(2))), limits) }
    // An inner entry named icons is an ordinary opaque resource, never another exempt container.
    val nested = zipEntries("res/drawable/org.example.png" to png, "icons" to ByteArray(4096))
    assertTrue(nested.size < 4096)
    assertThrows(IOException::class.java) { inspect(file(zipEntries("icons" to nested)),
      limits.copy(maxExpandedBytes = 4096)) }
  }

  @Test fun nestedContainersRetainInputRatioCrcAndCancellationChecks() {
    val inner = zipEntries("res/drawable/org.example.png" to png)
    val source = file(zipEntries("icons" to inner))
    val largerInner = zipEntries(*(0..19).map { "res/drawable/org.example$it.png" to png }.toTypedArray())
    val smallerOuter = zipEntries("icons" to largerInner)
    assertTrue(smallerOuter.size < largerInner.size - 1)
    assertThrows(IOException::class.java) { inspect(file(smallerOuter),
      IconPackLimits(maxInputBytes = largerInner.size - 1L)) }
    val outerRatioFailure = assertThrows(IconPackException::class.java) {
      inspect(file(zipEntries("icons" to ByteArray(8192))), IconPackLimits(maxCompressionRatio = 2))
    }
    assertEquals("Archive expansion limit exceeded", outerRatioFailure.message)
    val ratioBomb = zipEntries("res/drawable/org.example.png" to png, "opaque" to ByteArray(8192))
    val innerRatioFailure = assertThrows(IconPackException::class.java) {
      inspect(file(zipEntries("icons" to ratioBomb, stored = true)), IconPackLimits(maxCompressionRatio = 2))
    }
    assertEquals("Archive expansion limit exceeded", innerRatioFailure.message)
    // Mutate only the outer central-directory CRC: its icons bytes remain a valid inner ZIP.
    val corrupt = zipEntries("icons" to inner)
    val central = (0..corrupt.size - 4).first { i ->
      corrupt[i] == 0x50.toByte() && corrupt[i + 1] == 0x4b.toByte() &&
        corrupt[i + 2] == 0x01.toByte() && corrupt[i + 3] == 0x02.toByte()
    }
    corrupt[central + 16] = (corrupt[central + 16].toInt() xor 1).toByte()
    assertThrows(IOException::class.java) { inspect(file(corrupt)) }
    val staging = temporary.newFile()
    var completedCopyChecks = 0
    assertThrows(CancellationException::class.java) {
      IconPackArchive().inspect(source, staging, checkCancelled = {
        // Allow the copy loop's EOF check, then cancel at the first inner entry.
        if (staging.length() == inner.size.toLong() && ++completedCopyChecks == 2) throw CancellationException()
      })
    }
  }

  @Test fun removalReleasesOwnedCopiesAndAllowsReimportWithoutChangingOriginalOrOtherPacks() {
    val directory = File(temporary.root, "catalog")
    val store = IconPackStore(directory)
    val original = file(zipEntries("res/drawable/org.example.png" to png))
    val kept = store.import(zipEntries("res/drawable/org.other.png" to png).inputStream(), "kept.zip").record
    val imported = original.inputStream().use { store.import(it, "removed.zip") }.record
    val originalBytes = original.readBytes()
    val outside = temporary.newFile().apply { writeText("keep") }
    java.nio.file.Files.createSymbolicLink(File(imported.originalFile.parentFile, "unexpected-link").toPath(),
      outside.toPath())
    store.remove(imported.id)
    assertFalse(requireNotNull(imported.originalFile.parentFile).exists())
    assertEquals(listOf(kept.id), store.list().records.map { it.id })
    assertArrayEquals(originalBytes, original.readBytes())
    assertEquals("keep", outside.readText())
    store.remove(imported.id)
    val reimported = original.inputStream().use { store.import(it, "again.zip") }
    assertFalse(reimported.alreadyPresent)
    assertEquals(imported.id, reimported.record.id)
  }

  @Test fun removalRejectsTraversalAndLinkedPackDirectories() {
    val directory = temporary.newFolder()
    val store = IconPackStore(directory)
    val outside = temporary.newFolder().apply { resolve("keep").writeText("untouched") }
    assertThrows(IOException::class.java) { store.remove("../${outside.name}") }
    val id = "a".repeat(64)
    java.nio.file.Files.createSymbolicLink(File(directory, id).toPath(), outside.toPath())
    assertThrows(IOException::class.java) { store.remove(id) }
    assertEquals("untouched", outside.resolve("keep").readText())
  }

  @Test fun importIsAtomicDeduplicatedAndDoesNotTrustDisplayNames() {
    val directory = File(temporary.root, "catalog")
    val store = IconPackStore(directory)
    val bytes = zipEntries("res/drawable/org.example.png" to png)
    val first = store.import(bytes.inputStream(), "../../outside.mtz")
    val second = store.import(bytes.inputStream(), "renamed.zip")
    assertFalse(first.alreadyPresent)
    assertTrue(second.alreadyPresent)
    assertEquals(first.record.id, second.record.id)
    assertArrayEquals(bytes, first.record.originalFile.readBytes())
    assertEquals(1, store.list().records.size)
    assertTrue(first.record.originalFile.canonicalPath.startsWith(directory.canonicalPath + File.separator))
    assertThrows(IOException::class.java) { store.read("../outside") }
    assertThrows(IOException::class.java) { store.import(zipEntries("../escape" to png).inputStream(), "bad.zip") }
    assertThrows(CancellationException::class.java) { store.import(bytes.inputStream(), "cancel.zip", checkCancelled = { throw CancellationException() }) }
    assertEquals(1, directory.listFiles()!!.size)
    assertEquals(first.record.id, store.read(first.record.id).nativeIconsSha256)
  }

  @Test fun storeRejectsOversizeInputUnsupportedApkAndQuotaOverflowWithoutPublishing() {
    val directory = File(temporary.root, "catalog")
    val limited = IconPackStore(directory, IconPackLimits(maxInputBytes = 8))
    assertThrows(IOException::class.java) { limited.import(ByteArray(9).inputStream(), "oversize.zip") }
    assertTrue(directory.listFiles()!!.isEmpty())
    val store = IconPackStore(directory, IconPackLimits(maxStoredPacks = 1))
    val apk = zipEntries("AndroidManifest.xml" to byteArrayOf(3), "resources.arsc" to byteArrayOf(2))
    assertThrows(IOException::class.java) { store.import(apk.inputStream(), "invalid.apk") }
    store.import(zipEntries("res/drawable/org.first.png" to png).inputStream(), "one.zip")
    assertThrows(IOException::class.java) { store.import(zipEntries("res/drawable/org.second.png" to png).inputStream(), "two.zip") }
    assertEquals(1, directory.listFiles()!!.size)
  }

  private fun inspect(file: File, limits: IconPackLimits = IconPackLimits()) =
    IconPackArchive(limits).inspect(file, File(temporary.root, "nested-${System.nanoTime()}"))
  private fun file(bytes: ByteArray) = temporary.newFile().also { it.writeBytes(bytes) }
  private fun filter(name: String) = "<resources><item component='ComponentInfo{org.example/.Main}' drawable='$name'/></resources>".toByteArray()
  private val png = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aH2kAAAAASUVORK5CYII=")

  private fun pngDimensions(width: Int, height: Int) = png.copyOf().also {
    ByteBuffer.wrap(it).putInt(16, width).putInt(20, height)
  }

  /** Minimal structural headers; entropy decoding remains the native renderer's responsibility. */
  private fun jpeg(width: Int = 7, height: Int = 11, metadataSegments: Int = 0, progressive: Boolean = false): ByteArray =
    ByteArrayOutputStream().also { output ->
      output.write(byteArrayOf(0xff.toByte(), 0xd8.toByte()))
      repeat(metadataSegments) {
        output.write(byteArrayOf(0xff.toByte(), 0xe1.toByte(), 0xff.toByte(), 0xff.toByte()))
        output.write(ByteArray(65533))
      }
      output.write(byteArrayOf(0xff.toByte(), (if (progressive) 0xc2 else 0xc0).toByte(), 0, 11, 8,
        (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(), 1, 1, 0x11, 0))
      output.write(byteArrayOf(0xff.toByte(), 0xda.toByte(), 0, 8, 1, 1, 0, 0, 63, 0))
      output.write(byteArrayOf(0, 0xff.toByte(), 0xd9.toByte()))
    }.toByteArray()

  private fun vp8(width: Int, height: Int) =
    byteArrayOf(0x10, 0, 0, 0x9d.toByte(), 1, 0x2a, width.toByte(), (width shr 8).toByte(),
      height.toByte(), (height shr 8).toByte())

  private fun vp8l(width: Int, height: Int) =
    byteArrayOf(0x2f) + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
      .putInt((width - 1) or ((height - 1) shl 14)).array()

  private fun webpCanvas(width: Int, height: Int) =
    byteArrayOf(0, 0, 0, 0, (width - 1).toByte(), ((width - 1) shr 8).toByte(), ((width - 1) shr 16).toByte(),
      (height - 1).toByte(), ((height - 1) shr 8).toByte(), ((height - 1) shr 16).toByte())

  private fun webp(vararg chunks: Pair<String, ByteArray>): ByteArray {
    val body = ByteArrayOutputStream()
    body.write("WEBP".toByteArray())
    for ((type, payload) in chunks) {
      body.write(type.toByteArray())
      body.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(payload.size).array())
      body.write(payload)
      if (payload.size and 1 != 0) body.write(0)
    }
    return "RIFF".toByteArray() + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size()).array() +
      body.toByteArray()
  }

  @Test fun indexesQualifiedNativeStemsWithoutTreatingInvalidSeparatorsAsIcons() {
    val qualified = "com.example.debug#com.example.Main"
    val index = inspect(file(zipEntries("res/drawable-xxhdpi/$qualified.png" to png,
      "res/drawable-xxhdpi/com.example#com.other#Main.png" to png)))
    assertEquals(listOf(qualified), index.entries.map { it.nativeName })
    assertThrows(IOException::class.java) {
      inspect(file(zipEntries("res/drawable-xxhdpi/com.example#../Main.png" to png)))
    }
  }

  @Test fun nativeWebpRootRastersMipmapFallbackAndRekeyPathWorkCleanly() {
    val vp8Payload = webp("VP8 " to vp8(7, 11))
    val nativeZip = file(zipEntries(
      "com.example.root.webp" to vp8Payload,
      "res/drawable-xxhdpi/com.example.webp.webp" to vp8Payload,
      "res/drawable-xxhdpi/com.example.layers/0.webp" to vp8Payload,
      "res/drawable-xxhdpi/com.example.layers/1.webp" to vp8Payload,
    ))
    val nativeEntries = inspect(nativeZip).entries.associateBy { it.nativeName }
    assertEquals(setOf("com.example.root", "com.example.webp", "com.example.layers"), nativeEntries.keys)
    assertTrue((nativeEntries.getValue("com.example.layers").light as IconPackArtwork.Archive).nativeLayers)

    val classicZip = file(zipEntries(
      "res/xml/appfilter.xml" to filter("my_mipmap_icon"),
      "res/mipmap-xxhdpi/my_mipmap_icon.png" to png,
    ))
    val classicEntry = inspect(classicZip).entries.single()
    assertTrue(classicEntry.light != null)

    assertEquals("nightmode/com.target.app.webp",
      NativeArchivePaths.rekeyPath("nightmode/com.source.app.webp", "com.source.app", "com.target.app"))
    assertEquals("layer_animating_icons/com.target.app/0/fancy/com.target.app.json",
      NativeArchivePaths.rekeyPath("layer_animating_icons/com.source.app/0/fancy/com.source.app.json",
        "com.source.app", "com.target.app"))
    assertEquals("nightmode/res/drawable-xxhdpi/com.target.app/0.webp",
      NativeArchivePaths.rekeyPath("nightmode/res/drawable-xxhdpi/com.source.app/0.webp",
        "com.source.app", "com.target.app"))
  }
}
