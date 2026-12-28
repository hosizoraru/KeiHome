package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class IconPackImportParsersTest {
  @Test fun canonicalizesRelativeComponentsAndKeepsExternalActivityOwnership() {
    val parsed = parse("""
      <item component="ComponentInfo{org.example.app/.Main}" drawable="primary" />
      <item component="ComponentInfo{org.example.other/com.vendor.Launcher}" drawable="@mipmap/other" />
      <item component="org.example.app/org.example.app.Main${'$'}Alias" drawable="@drawable/alias" />
      <item component="ComponentInfo{org.example.fallback/}" drawable="fallback" />
    """)
    assertEquals(4, parsed.mappings.size)
    assertEquals(IconDrawableName("primary"), parsed.mappings[IconPackComponent("org.example.app", "org.example.app.Main")])
    assertEquals(IconDrawableName("other", "mipmap"), parsed.mappings[IconPackComponent("org.example.other", "com.vendor.Launcher")])
    assertTrue(IconPackComponent("org.example.fallback") in parsed.mappings)
  }

  @Test fun ignoresInvalidMappingsButReportsThemAndRetainsLauncherDirectives() {
    val result = parse("""
      <item component="ComponentInfo{org.example/.Main}" drawable="first" />
      <item component="org.example/org.example.Main" drawable="second" />
      <item component="ComponentInfo{org.bad/../Main}" drawable="bad" />
      <item component="org.example" drawable="../../outside" />
      <item component=":BROWSER" drawable="browser" />
      <calendar component="ComponentInfo{org.calendar/.Main}" prefix="calendar_" />
      <iconmask img1="mask" /><scale factor="0.8" />
    """)
    assertEquals(mapOf(IconPackComponent("org.example", "org.example.Main") to IconDrawableName("second")), result.mappings)
    assertTrue(result.notices.containsAll(setOf(IconPackNotice.INVALID_FILTER_ITEMS, IconPackNotice.CONFLICTING_MAPPINGS,
      IconPackNotice.LAUNCHER_SHORTCUTS, IconPackNotice.DYNAMIC_FILTER_DIRECTIVES, IconPackNotice.FALLBACK_MASK_DIRECTIVES)))
    assertEquals(listOf("item", "calendar", "iconmask", "scale"), result.directives.map { it.tag })
  }

  @Test fun componentParserRejectsMalformedWrappersPathsAndInjectedWhitespace() {
    listOf("ComponentInfo{org.app/.Main", "org.app/.Main}", "org.app/a/b", "org..app/.Main",
      "/org.app.Main", "../outside", "org.app/\\outside", "org.app/.Main\nOther", "C:/outside",
      "org.app/org.app..Main", ":CLOCK").forEach { assertNull(it, IconPackComponent.parse(it)) }
    assertNull(IconDrawableName.parse("@other.pack:drawable/icon"))
    assertNull(IconDrawableName.parse("drawable/icon.xml"))
  }

  @Test fun rejectsDoctypesAlsoWhenEncodedAsUtf16() {
    val xml = "<!DOCTYPE resources [<!ENTITY probe SYSTEM 'file:///no-such-keihome-test-file'>]><resources>&probe;</resources>"
    for (bytes in listOf(xml.toByteArray(), ("\uFEFF" + xml).toByteArray(Charsets.UTF_16LE))) {
      assertThrows(IconPackException::class.java) { AppFilterParser().parse(bytes) }
    }
  }

  @Test fun rejectsWrongRootTruncationDeepNestingAndSizeOrItemOverflows() {
    listOf("<theme/>", "<resources><item", "<resources>" + "<a>".repeat(20) + "</a>".repeat(20) + "</resources>")
      .forEach { value -> assertThrows(IconPackException::class.java) { AppFilterParser().parse(value.toByteArray()) } }
    assertThrows(IconPackException::class.java) { AppFilterParser(IconPackLimits(maxXmlBytes = 8)).parse("<resources/>".toByteArray()) }
    assertThrows(IconPackException::class.java) {
      AppFilterParser(IconPackLimits(maxMappings = 1)).parse("<resources><item/><item/></resources>".toByteArray())
    }
  }

  @Test fun nightDensityAndApiQualifiersAreIndependentAndUnknownQualifiersStayVisible() {
    val night = IconResourceQualifiers.parse("drawable-night-xxhdpi-v31")!!
    assertEquals(IconNightMode.DARK, night.night)
    assertEquals(480, night.densityDpi)
    assertEquals(31, night.minSdk)
    val day = variant("drawable-notnight-xxhdpi", "light")
    val shared = variant("drawable-xhdpi", "shared")
    val dark = variant("drawable-night-xxhdpi-v31", "dark")
    val future = variant("drawable-night-xxhdpi-v99", "future")
    val unknown = variant("drawable-land-night-xxhdpi", "landscape")
    assertEquals(listOf("land"), unknown.qualifiers.unsupported)
    val variants = listOf(day, shared, dark, future, unknown)
    assertEquals(day, selectArchiveVariant(variants, dark = false, densityDpi = 480, sdk = 37))
    assertEquals(dark, selectArchiveVariant(variants, dark = true, densityDpi = 480, sdk = 37))
    assertEquals(shared, selectArchiveVariant(variants, dark = true, densityDpi = 480, sdk = 30))
    assertNull(selectArchiveVariant(listOf(dark), dark = false, densityDpi = 480, sdk = 37))
    assertFalse(IconResourceQualifiers.parse("mipmap-night-anydpi-v26")!!.unsupported.isNotEmpty())
  }

  private fun parse(items: String) = AppFilterParser().parse("<resources>$items</resources>".toByteArray())
  private fun variant(directory: String, name: String) = IconArchiveVariant("res/$directory/$name.png", IconResourceQualifiers.parse(directory)!!)

  private fun source() = NativeIconPngFixtures.rgba(64)

  @Test fun ancillaryMetadataIsAcceptedWithoutRelaxingGeneratedValidation() {
    val bytes = withChunk(source(), "eXIf", byteArrayOf(1, 2, 3, 4))
    assertEquals(64, ImportedStaticPng.sourceSize(bytes))
    assertThrows(IllegalArgumentException::class.java) { GeneratedIconPng.squareSize(bytes) }
  }

  @Test fun authoredAnimationAndUnknownCriticalChunksAreNotFlattened() {
    for (name in listOf("acTL", "fcTL", "fdAT", "ABCD")) {
      assertNull(ImportedStaticPng.sourceSize(withChunk(source(), name, ByteArray(8))))
    }
  }

  @Test fun corruptCrcTruncationAndTrailingDataAreRejected() {
    val bytes = withChunk(source(), "tEXt", "Author\u0000Local".toByteArray())
    val corrupt = bytes.clone().apply { this[42] = (this[42].toInt() xor 1).toByte() }
    assertNull(ImportedStaticPng.sourceSize(corrupt))
    assertNull(ImportedStaticPng.sourceSize(bytes.copyOf(bytes.size - 1)))
    assertNull(ImportedStaticPng.sourceSize(bytes + byteArrayOf(0)))
  }

  @Test fun sourceBoundsAndCancellationStayBounded() {
    assertNull(ImportedStaticPng.sourceSize(NativeIconPngFixtures.rgba(16)))
    assertThrows(InterruptedException::class.java) {
      ImportedStaticPng.sourceSize(source()) { throw InterruptedException("cancelled") }
    }
  }

  @Test fun nearlySquareToleranceAcceptsOffByOneExportsWhileStrictSizeRejectsThem() {
    val tall = rectangularRgba(64, 65)
    val wide = rectangularRgba(65, 64)
    val skewed = rectangularRgba(64, 67)
    assertNull(ImportedStaticPng.sourceSize(tall))
    assertNull(ImportedStaticPng.sourceSize(wide))
    assertEquals(64 to 65, ImportedStaticPng.sourceDimensions(tall, maxDelta = 2))
    assertEquals(65 to 64, ImportedStaticPng.sourceDimensions(wide, maxDelta = 2))
    assertNull(ImportedStaticPng.sourceDimensions(skewed, maxDelta = 2))
  }

  private fun rectangularRgba(width: Int, height: Int) = pngBytes(width, height, 12, 34, 56)

  private fun withChunk(png: ByteArray, name: String, data: ByteArray): ByteArray {
    val type = name.toByteArray(Charsets.US_ASCII)
    val chunk = ByteArrayOutputStream().also { bytes ->
      DataOutputStream(bytes).apply {
        writeInt(data.size); write(type); write(data)
        writeInt(CRC32().apply { update(type); update(data) }.value.toInt())
      }
    }.toByteArray()
    return png.copyOfRange(0, 33) + chunk + png.copyOfRange(33, png.size)
  }

  @get:Rule val temporary = TemporaryFolder()
  private val signer = "ab".repeat(32)
  private val other = "cd".repeat(32)
  private fun archive(root: File, name: String = "App") =
    File(root, "$name/$name.apk").apply { requireNotNull(parentFile).mkdirs(); writeText("fixture") }
  private fun origin(file: File) = "os.test.${file.nameWithoutExtension}"

  @Test fun updatedPreloadRequiresExactPackageAndFactoryCertificate() {
    val root = temporary.newFolder("factory")
    archive(root)
    val catalog = PreinstalledIconOrigins(listOf(root))
    assertTrue(catalog.matches("os.test.App", "/data/app/base.apk", ::origin, { setOf(signer) }) { name, certificate ->
      name == "os.test.App" && certificate == signer
    })
    assertFalse(catalog.matches("os.test.Other", null, ::origin, { setOf(signer) }) { _, _ -> true })
    assertFalse(catalog.matches("os.test.App", null, ::origin, { setOf(signer) }) { _, _ -> false })
  }

  @Test fun installedFactoryPathNeedsNoArchiveScanOrCertificateBinderCall() {
    val root = temporary.newFolder("factory")
    val apk = archive(root)
    assertTrue(PreinstalledIconOrigins(listOf(root)).matches("os.test.App", apk.path,
      { error("No archive scan for an installed immutable factory APK") },
      { error("No certificate read for an installed immutable factory APK") },
      { _, _ -> error("No certificate Binder call for an installed immutable factory APK") }))
  }

  @Test fun metadataIsReusedButInstalledCertificatesAreRechecked() {
    val root = temporary.newFolder("factory")
    archive(root)
    val catalog = PreinstalledIconOrigins(listOf(root, root))
    var reads = 0
    var certificateReads = 0
    var trusted = true
    val read = { file: File -> reads++; origin(file) }
    val certificates = { _: File -> certificateReads++; setOf(signer) }
    assertTrue(catalog.matches("os.test.App", null, read, certificates) { _, _ -> trusted })
    trusted = false
    assertFalse(catalog.matches("os.test.App", null, read, certificates) { _, _ -> trusted })
    assertEquals(1, reads)
    assertEquals(1, certificateReads)
  }

  @Test fun allFactorySignersAreRequiredAndMalformedRecordsAreRejected() {
    val root = temporary.newFolder("factory")
    archive(root)
    fun match(signers: Set<String>, known: Set<String>) =
      PreinstalledIconOrigins(listOf(root)).matches("os.test.App", null,
        ::origin, { signers }, { _, digest -> digest in known })
    assertFalse(match(setOf(signer, other), setOf(signer)))
    assertTrue(match(setOf(signer, other), setOf(signer, other)))
    assertFalse(match(emptySet(), emptySet()))
    assertFalse(match(setOf("invalid"), setOf("invalid")))
  }

  @Test fun siblingDirectoriesAndSymlinksCannotImpersonateFactoryOrigins() {
    val root = temporary.newFolder("factory")
    val outside = archive(temporary.newFolder("factory-other"))
    Files.createSymbolicLink(File(root, "escape.apk").toPath(), outside.toPath())
    val directory = File(root, "directory").toPath()
    Files.createSymbolicLink(directory, requireNotNull(outside.parentFile).toPath())
    var reads = 0
    assertFalse(PreinstalledIconOrigins(listOf(root)).matches("os.test.App", outside.path,
      { reads++; origin(it) }, { setOf(signer) }, { _, _ -> true }))
    assertEquals(0, reads)
    assertFalse(PreinstalledIconOrigins(listOf(root)).matches("os.test.App",
      File(root, "escape.apk").path, { reads++; origin(it) }, { setOf(signer) }, { _, _ -> true }))
  }

  @Test fun damagedArchiveDoesNotHideOtherPreloads() {
    val root = temporary.newFolder("factory")
    archive(root, "Broken")
    archive(root)
    assertTrue(PreinstalledIconOrigins(listOf(root)).matches("os.test.App", null,
      { if (it.name.startsWith("Broken")) throw IllegalArgumentException("damaged APK") else origin(it) },
      { setOf(signer) },
      { _, _ -> true }))
  }

  @Test fun cancellationDoesNotPublishAnIncompleteCatalog() {
    val root = temporary.newFolder("factory")
    archive(root)
    val catalog = PreinstalledIconOrigins(listOf(root))
    try {
      catalog.matches("os.test.App", null, { throw CancellationException() }, { setOf(signer) },
        { _, _ -> true })
      fail("Cancellation must propagate")
    } catch (_: CancellationException) { }
    assertTrue(catalog.matches("os.test.App", null, ::origin, { setOf(signer) }) { _, _ -> true })
  }

  @Test fun unrelatedFactoryApksNeverNeedCertificateParsing() {
    val root = temporary.newFolder("factory")
    val app = archive(root)
    archive(root, "LargeUnrelated")
    assertTrue(PreinstalledIconOrigins(listOf(root)).matches("os.test.App", null, ::origin,
      { file ->
        assertEquals(app.canonicalFile, file)
        setOf(signer)
      }, { _, _ -> true }))
  }
}
