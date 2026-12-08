package os.kei.hyper.home.iconpack.perfect

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PerfectIconRepositoryTest {
  @get:Rule val temporary = TemporaryFolder()

  private class Fixture(val root: File, val limits: PerfectIconZipLimits = PerfectIconZipLimits()) {
    val settings = InMemoryPerfectIconSettings()
    var time = 1_800_000_000_000L
    val backend = FakePerfectGitBackend(
      root,
      linkedMapOf(
        "icons/third.party/0.png" to testPng(0), "icons/third.party/1.png" to testPng(1),
        "icons/third.party.Activity/0.png" to testPng(0), "icons/third.party.Activity/1.png" to testPng(1),
        "themes/default/icons/com.miui.gallery/0.png" to testPng(2),
        "themes/default/icons/com.miui.gallery/1.png" to testPng(3),
        "themes/default/icons/com.android.settings.png" to testPng(4),
        "themes/default/icons/third.party/0.png" to testPng(5),
        "themes/default/icons/third.party/1.png" to testPng(1),
      ),
    )
    val files get() = backend.files
    val repo get() = PerfectIconRepository(root, settings, now = { time }, limits = limits, git = backend)

    fun repository(
      nativeMask: () -> String? = { null },
      staticRenderer: ((List<ByteArray>, String?, () -> Unit) -> PerfectStaticPair)? = null,
      dynamicNightRenderer: ((ByteArray, Boolean, () -> Unit) -> ByteArray?)? = null,
      staticEquivalentRenderer: ((ByteArray, List<ByteArray>, String?, () -> Unit) -> PerfectStaticPair)? = null,
      nativeSnapshotRenderer: ((ByteArray, List<ByteArray>, () -> Unit) -> PerfectStaticPair)? = null,
    ) = PerfectIconRepository(
      root, settings, now = { time }, limits = limits, nativeMask = nativeMask,
      staticRenderer = staticRenderer, dynamicNightRenderer = dynamicNightRenderer, git = backend,
      staticEquivalentRenderer = staticEquivalentRenderer, nativeSnapshotRenderer = nativeSnapshotRenderer,
    )

    suspend fun sync(
      repo: PerfectIconRepository = this.repo,
      styles: Set<String> = backend.availableStyles().toSet(),
      forceDownload: Boolean = false,
      progress: (PerfectIconProgress) -> Unit = {},
    ): PerfectIconCatalog? = repo.catalog(refresh = true, forceDownload = forceDownload, styles = styles, progress = progress)

    fun update(revision: String = "1".repeat(40)) { backend.revision = revision }

    fun fallbackStyle() {
      files["icons/com.miui.gallery/0.png"] = testPng(2)
      files["icons/com.miui.gallery/1.png"] = testPng(3)
      files["themes/HyperOS4/icons/com.miui.gallery/0.png"] = testPng(2)
      files["themes/HyperOS4/icons/com.miui.gallery/1.png"] = testPng(6)
    }

    fun dynamic(id: String, style: String = "default", tint: Int = 1) {
      val prefix = "themes/$style/layer_animating_icons/$id/"
      files[prefix + "config.xml"] = """<Config><Variables><Variable name="layer0" value="0"/></Variables></Config>""".toByteArray()
      files[prefix + "0/quiet/quietImage.png"] = testPng(tint)
      files[prefix + "0/fancy/manifest.xml"] =
        """<Icon version="1" width="2" height="2" frameRate="0" useVariableUpdater="none"><Image src="image.png"/></Icon>""".toByteArray()
      files[prefix + "0/fancy/image.png"] = testPng(tint)
    }

    fun bitmapDynamic(id: String) {
      files["icons/$id/0.png"] = testPng(20)
      files["icons/$id/1.png"] = testPng(21)
      val prefix = "themes/default/layer_animating_icons/$id/"
      files[prefix + "config.xml"] = """<Config><Variables>
        <Variable name="layer0" value="0" type="string"/>
        <Variable name="layer1" value="1" type="string"/>
        <Variable name="layer_only_quiet0" value="true" type="string"/>
        <Variable name="layer_only_quiet1" value="false" type="string"/>
        </Variables></Config>""".toByteArray()
      files[prefix + "0/quiet/quietImage.png"] = testPng(20)
      files[prefix + "1/quiet/quietImage.png"] = testPng(21)
      files[prefix + "1/fancy/frame.png"] = testPng(21)
      files[prefix + "1/fancy/manifest.xml"] =
        """<Icon version="1" width="2" height="2" frameRate="0" useVariableUpdater="none"><Image src="frame.png"/></Icon>""".toByteArray()
    }
  }

  @Test fun customPairPersistsAndGeneratesOfflineWithOriginalBytes() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val id = "third.party#other.Main"
    val layers = PerfectCustomStatic(testPng(6), testPng(7))
    val options = PerfectIconOptions(installedOnly = true, dynamic = false, staticNight = false)
    assertEquals(listOf(id), f.repo.saveCustomStatic(id, layers, create = true))
    assertArrayEquals(layers.foreground, f.repo.readCustomStatic(id).foreground)
    val result = f.repo.generate(options, setOf(id)) {}
    ZipFile(result.file).use { zip ->
      layers.layers().forEachIndexed { index, bytes ->
        val entry = zip.entries().asSequence().single { it.name.endsWith("/$id/$index.png") }
        assertArrayEquals(bytes, zip.getInputStream(entry).use { it.readBytes() })
      }
    }
    assertEquals(0, f.backend.fetches)
    assertTrue(f.repo.deleteCustomStatic(id).isEmpty())
    assertTrue(f.repo.listCustomStatic().isEmpty())
  }

  @Test fun customPairOverridesOnlyStaticAndSkipsGeneratedNightLayers() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val id = "third.party"
    f.dynamic(id)
    f.sync()
    val layers = PerfectCustomStatic(testPng(6), testPng(7))
    f.repo.saveCustomStatic(id, layers, create = true)
    val static = f.repo.generate(PerfectIconOptions(installedOnly = true, dynamic = false, staticNight = true),
      setOf(id)) {}
    ZipFile(static.file).use { zip ->
      layers.layers().forEachIndexed { index, bytes ->
        val entry = zip.entries().asSequence().single { it.name.endsWith("/$id/$index.png") }
        assertArrayEquals(bytes, zip.getInputStream(entry).use { it.readBytes() })
      }
      assertFalse(zip.entries().asSequence().any { it.name.contains("layer_animating_icons/$id/") })
    }
    val dynamic = f.repo.generate(PerfectIconOptions(installedOnly = false, dynamic = true), emptySet()) {}
    ZipFile(dynamic.file).use { zip ->
      assertTrue(zip.entries().asSequence().any { it.name.contains("layer_animating_icons/$id/") })
    }
  }

  @Test fun completedPublicationIsReusedWithoutRewritingAndChangedBytesAreRebuilt() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val options = PerfectIconOptions(installedOnly = false, dynamic = false, staticNight = false)
    val original = f.repo.generate(options, emptySet()) {}
    val bytes = original.file.readBytes()
    assertTrue(original.file.setLastModified(1_234_000L))
    assertEquals(original.file, f.repo.generate(options, emptySet()) {}.file)
    assertEquals(1_234_000L, original.file.lastModified())
    original.file.appendBytes(byteArrayOf(1, 2, 3))
    assertArrayEquals(bytes, f.repo.generate(options, emptySet()) {}.file.readBytes())
    assertEquals(1, f.backend.fetches)
  }

  @Test fun bitmapDynamicNightKeepsAnimationOwnersAndReusesDerivedTexturesAcrossPreview() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.files.clear()
    val id = "test.dynamic"
    f.bitmapDynamic(id)
    var renders = 0
    val repo = f.repository(dynamicNightRenderer = { _, background, check ->
      check(); renders++; if (background) testPng(30) else testPng(40)
    })
    f.sync(repo)
    val off = PerfectIconOptions("default")
    val on = off.copy(staticNight = true)
    val original = repo.generate(off, setOf(id)) {}.file
    assertEquals(0, renders)
    val generated = repo.generate(on, setOf(id)) {}
    assertEquals(1, generated.dynamicCount)
    assertEquals(1, generated.derivedDynamicCount)
    assertFalse(generated.needsContractUpdate(on))
    val prefix = "layer_animating_icons/$id/"
    ZipFile(generated.file).use { zip ->
      for ((path, bytes) in f.files.filterKeys { it.startsWith("themes/default/$prefix") }) {
        val relative = path.removePrefix("themes/default/")
        if (relative !in setOf("${prefix}config.xml", "${prefix}1/fancy/manifest.xml"))
          assertArrayEquals(bytes, zip.getInputStream(zip.getEntry(relative)).readBytes())
        if (relative.endsWith(".xml"))
          assertArrayEquals(bytes, zip.getInputStream(zip.getEntry("nightmode/$relative")).readBytes())
      }
      assertArrayEquals(testPng(30), zip.getInputStream(zip.getEntry("nightmode/${prefix}0/quiet/quietImage.png")).readBytes())
      assertArrayEquals(testPng(40), zip.getInputStream(zip.getEntry("nightmode/${prefix}1/fancy/frame.png")).readBytes())
      val configuration = zip.getInputStream(zip.getEntry("${prefix}config.xml")).readBytes()
      assertTrue(os.kei.hyper.home.iconpack.NativeLayerConfig.parse(configuration,
        os.kei.hyper.home.iconpack.IconPackLimits()).fancyOnly.contains("0"))
      val manifest = zip.getInputStream(zip.getEntry("${prefix}1/fancy/manifest.xml")).readBytes().decodeToString()
      assertTrue(manifest.contains("srcExp="))
      assertTrue(manifest.contains("DarkMode"))
      assertNotNull(zip.getEntry("${prefix}0/fancy/manifest.xml"))
      assertNull(zip.getEntry("fancy_icons/$id/manifest.xml"))
      assertEquals(ZipEntry.STORED, zip.getEntry("nightmode/${prefix}1/fancy/frame.png").method)
    }
    assertEquals(2, renders)
    val first = generated.file.readBytes()
    repo.previewArchive(on, 1)
    assertEquals(2, renders)
    assertArrayEquals(first, repo.generate(on, setOf(id)) {}.file.readBytes())
    ZipFile(original).use { zip -> assertNull(zip.getEntry("nightmode/${prefix}config.xml")) }
    assertEquals(1, f.backend.fetches)
  }

  @Test fun rejectedDynamicPlateIsCachedAndNeverPublishesPartialNightTree() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.files.clear()
    val id = "test.dynamic"
    f.bitmapDynamic(id)
    var renders = 0
    val repo = f.repository(dynamicNightRenderer = { _, background, _ -> renders++; assertTrue(background); null })
    f.sync(repo)
    val options = PerfectIconOptions("default", staticNight = true)
    val result = repo.generate(options, setOf(id)) {}
    assertEquals(0, result.derivedDynamicCount)
    assertEquals(1, renders)
    ZipFile(result.file).use { zip ->
      assertNotNull(zip.getEntry("layer_animating_icons/$id/config.xml"))
      assertFalse(zip.entries().asSequence().any { it.name.startsWith("nightmode/") })
    }
    repo.previewArchive(options, 1)
    assertEquals(1, renders)
    assertEquals(1, f.backend.fetches)
  }

  @Test fun dynamicRootQuietUsesStaticCompositionWithoutMaskAndBackgroundAliasesUseBackgroundRole() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.bitmapDynamic("third.party")
    val source = "themes/default/layer_animating_icons/third.party/"
    f.files[source + "quiet/quietImage.png"] = testPng(99)
    f.files[source + "0/fancy/bg.png"] = testPng(19)
    f.files[source + "0/fancy/manifest.xml"] =
      """<Icon width="2" height="2" frameRate="0"><Image src="bg.png"/></Icon>""".toByteArray()
    var composites = 0
    val roles = mutableListOf<Pair<ByteArray, Boolean>>()
    val repo = f.repository(
      nativeMask = { "unused native mask" },
      staticRenderer = { inputs, mask, _ ->
        composites++
        assertNull(mask)
        assertEquals(1, inputs.size)
        assertArrayEquals(testPng(99), inputs.single())
        PerfectStaticPair(testPng(30), testPng(40))
      },
      dynamicNightRenderer = { bytes, background, _ ->
        roles += bytes to background
        testPng(if (background) 60 else 70)
      },
    )
    f.sync(repo)
    val options = PerfectIconOptions("default", staticNight = true)
    val result = repo.generate(options, setOf("third.party")) {}
    assertEquals(1, result.derivedDynamicCount)
    assertEquals(1, composites)
    assertEquals(3, roles.size)
    assertTrue(roles.any { it.second && it.first.contentEquals(testPng(20)) })
    assertTrue(roles.any { it.second && it.first.contentEquals(testPng(19)) })
    assertTrue(roles.any { !it.second && it.first.contentEquals(testPng(21)) })
    assertFalse(roles.any { it.first.contentEquals(testPng(99)) })
    ZipFile(result.file).use { zip ->
      fun read(path: String) = zip.getInputStream(requireNotNull(zip.getEntry(path))).readBytes()
      val day = "layer_animating_icons/third.party/"
      val night = "nightmode/$day"
      assertArrayEquals(testPng(99), read(day + "quiet/quietImage.png"))
      assertArrayEquals(testPng(40), read(night + "quiet/quietImage.png"))
      assertArrayEquals(testPng(60), read(night + "0/quiet/quietImage.png"))
      assertArrayEquals(testPng(60), read(night + "0/fancy/bg.png"))
      assertArrayEquals(testPng(60), read(day + "0/fancy/keihome_night/bg.png"))
      assertArrayEquals(testPng(70), read(night + "1/quiet/quietImage.png"))
      assertArrayEquals(testPng(70), read(night + "1/fancy/frame.png"))
      assertArrayEquals(testPng(70), read(day + "1/fancy/keihome_night/frame.png"))
      for ((path, bytes) in f.files.filterKeys { it.startsWith(source) }) {
        val relative = path.removePrefix(source)
        if (!relative.endsWith(".png")) assertArrayEquals(bytes, read(night + relative))
        else assertArrayEquals(bytes, read(day + relative))
      }
    }
    assertEquals(options.nightContract(), result.nightRevision)
    assertTrue(result.file.delete())
    val regenerated = repo.generate(options, setOf("third.party")) {}
    assertEquals(1, regenerated.derivedDynamicCount)
    assertEquals(1, composites)
    assertEquals(3, roles.size)
    assertEquals(1, f.backend.fetches)
  }

  @Test fun dynamicRootQuietUsesNativeSnapshotRendererAndReusesItsCache() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.bitmapDynamic("third.party")
    val source = "themes/default/layer_animating_icons/third.party/"
    f.files[source + "quiet/quietImage.png"] = testPng(99)
    f.files[source + "1/quiet/quietImage.png"] = testPng(12)
    var snapshots = 0
    val repo = f.repository(
      staticRenderer = { _, _, _ -> error("A proven dynamic root must use native night composition") },
      staticEquivalentRenderer = { _, _, _, _ -> error("Do not reapply static pair night treatment") },
      nativeSnapshotRenderer = { flat, layers, check ->
        check()
        snapshots++
        assertArrayEquals(testPng(99), flat)
        assertArrayEquals(testPng(20), layers[0])
        assertArrayEquals(testPng(12), layers[1])
        PerfectStaticPair(testPng(99), testPng(55))
      },
      dynamicNightRenderer = { bytes, _, check -> check(); bytes },
    )
    f.sync(repo)
    val options = PerfectIconOptions("default", staticNight = true)
    repeat(2) {
      val result = repo.generate(options, setOf("third.party")) {}
      ZipFile(result.file).use { zip ->
        assertArrayEquals(testPng(55), zip.getInputStream(zip.getEntry(
          "nightmode/layer_animating_icons/third.party/quiet/quietImage.png")).readBytes())
        assertArrayEquals(testPng(99), zip.getInputStream(zip.getEntry(
          "layer_animating_icons/third.party/quiet/quietImage.png")).readBytes())
      }
    }
    assertEquals("The derived root snapshot must have its own reusable cache", 1, snapshots)
  }

  @Test fun generationDoesNotImplicitlyPrunePreviousPublications() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val prior = (1..5).map { index ->
      File(f.root, "generated/perfect-legacy-$index.zip").also {
        requireNotNull(it.parentFile).mkdirs()
        it.writeBytes(byteArrayOf(index.toByte()))
      }
    }
    f.repo.generate(PerfectIconOptions("default"), setOf("third.party")) {}
    prior.forEachIndexed { index, file ->
      assertArrayEquals("Retention belongs to successful import, not generation",
        byteArrayOf((index + 1).toByte()), file.readBytes())
    }
  }

  @Test fun authoredNightProgramsKeepTheirOriginalClosureAndNeverInvokeDerivedRenderers() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.bitmapDynamic("third.party")
    val source = "themes/default/layer_animating_icons/third.party/"
    val manifest = source + "1/fancy/manifest.xml"
    f.files[manifest] = f.files.getValue(manifest).toString(Charsets.UTF_8)
      .replace("useVariableUpdater=\"none\"", "useVariableUpdater=\"DateTime.Minute,DarkMode\"").toByteArray()
    f.files[source + "quiet/quietImage.png"] = testPng(99)
    val repo = f.repository(
      staticRenderer = { _, _, _ -> error("Authored night must remain intact") },
      dynamicNightRenderer = { _, _, _ -> error("Authored night must remain intact") },
    )
    f.sync(repo)
    val result = repo.generate(PerfectIconOptions("default", staticNight = true), setOf("third.party")) {}
    assertEquals(1, result.dynamicCount)
    assertEquals(0, result.derivedDynamicCount)
    ZipFile(result.file).use { zip ->
      assertFalse(zip.entries().asSequence().any { it.name.startsWith("nightmode/") })
      for ((path, bytes) in f.files.filterKeys { it.startsWith(source) }) {
        val entry = requireNotNull(zip.getEntry("layer_animating_icons/third.party/" + path.removePrefix(source)))
        assertArrayEquals(bytes, zip.getInputStream(entry).readBytes())
      }
    }
  }

  @Test fun missingCompositeRendererKeepsTheGroupWholeWithoutPartiallyRecoloringItsBackground() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.bitmapDynamic("third.party")
    f.files["themes/default/layer_animating_icons/third.party/quiet/quietImage.png"] = testPng(99)
    val repo = f.repository(staticRenderer = null,
      dynamicNightRenderer = { _, _, _ -> error("Cannot publish a group without its composite") })
    f.sync(repo)
    val result = repo.generate(PerfectIconOptions("default", staticNight = true), setOf("third.party")) {}
    assertEquals(0, result.derivedDynamicCount)
    ZipFile(result.file).use { zip ->
      assertFalse(zip.entries().asSequence().any { it.name.startsWith("nightmode/") })
      assertArrayEquals(testPng(99),
        zip.getInputStream(zip.getEntry("layer_animating_icons/third.party/quiet/quietImage.png")).readBytes())
    }
  }

  @Test fun oldNightOutputsRequestRegenerationWithoutInvalidatingOriginalMode() {
    val old = PerfectIconResult(File("existing.zip"), 1, 0, 1, 0, 0, "a".repeat(40))
    assertFalse(old.needsContractUpdate(PerfectIconOptions("default")))
    assertTrue(old.needsContractUpdate(PerfectIconOptions("default", dynamic = false, staticNight = true)))
    assertTrue(old.needsContractUpdate(PerfectIconOptions("default", staticNight = true)))
    assertFalse(old.copy(nightRevision = PerfectIconOptions("default", staticNight = true).nightContract())
      .needsContractUpdate(PerfectIconOptions("default", staticNight = true)))
    val staticOnly = PerfectIconOptions("default", dynamic = false, staticNight = true)
    assertFalse(old.copy(nightRevision = staticOnly.nightContract()).needsContractUpdate(staticOnly))
    assertTrue(old.copy(nightRevision = staticOnly.nightContract())
      .needsContractUpdate(staticOnly.copy(dynamic = true)))
  }

  @Test fun optionalStaticNightReusesPairsAndOnlyRendersChangedSourceWithoutNetworkRepeats() = runBlocking {
    val f = Fixture(temporary.newFolder())
    var renders = 0
    val repo = f.repository(staticRenderer = { _, _, check -> check(); renders++; PerfectStaticPair(testPng(30), testPng(40)) })
    f.sync(repo)
    assertFalse(repo.options().staticNight)
    val options = PerfectIconOptions("default", staticNight = true)
    repo.setOptions(options)
    assertTrue(f.repo.options().staticNight)
    val first = repo.generate(options, setOf("third.party")) {}
    assertEquals(1, renders)
    val calls = f.backend.fetches
    val original = first.file.readBytes()
    ZipFile(first.file).use { zip ->
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/third.party/0.png"))
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/third.party/1.png"))
      assertNotNull(zip.getEntry("fancy_icons/third.party/night.png"))
      assertArrayEquals(testPng(40), zip.getInputStream(
        zip.getEntry("nightmode/res/drawable-xxhdpi/third.party.png")).readBytes())
      val xml = zip.getInputStream(zip.getEntry("fancy_icons/third.party/manifest.xml")).reader().readText()
      assertTrue(xml.contains("frameRate=\"0\""))
      assertFalse(xml.contains("ContentProviderBinder"))
    }
    assertArrayEquals(original, repo.generate(options, setOf("third.party")) {}.file.readBytes())
    assertEquals(1, renders)
    assertEquals(calls, f.backend.fetches)
    f.files["themes/default/icons/third.party/0.png"] = testPng(8)
    f.sync(repo)
    repo.generate(options, setOf("third.party")) {}
    assertEquals(2, renders)
    assertEquals(calls + 1, f.backend.fetches)
  }

  @Test fun corruptDerivedCacheAndNativeMaskChangesAreRebuiltLocally() = runBlocking {
    val f = Fixture(temporary.newFolder())
    var renders = 0
    var mask: String? = null
    val repo = f.repository(
      nativeMask = { mask },
      staticRenderer = { _, _, _ -> renders++; PerfectStaticPair(testPng(30), testPng(40)) },
    )
    f.sync(repo)
    val options = PerfectIconOptions("default", staticNight = true)
    val first = repo.generate(options, setOf("third.party")) {}
    File(f.root, "rendered-static-night").listFiles()!!.single().writeBytes(byteArrayOf(1, 2))
    File(f.root, "publication-proofs").deleteRecursively()
    assertArrayEquals(first.file.readBytes(), repo.generate(options, setOf("third.party")) {}.file.readBytes())
    assertEquals(2, renders)
    mask = "M0,0 H100 V100 H0 Z"
    val changed = repo.generate(options, setOf("third.party")) {}
    assertNotEquals(first.file.name, changed.file.name)
    // Shape belongs to the final compositor; unmasked static-night pairs are reused across mask changes.
    assertEquals(2, renders)
    assertEquals(1, f.backend.fetches)
    assertTrue(repo.cacheBytes() > 0)
  }

  @Test fun identicalStaticNightLeavesNativeLayersAndOmitsTheDescriptor() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val artwork = testPng(30)
    val repo = f.repository(staticRenderer = { _, _, check -> check(); PerfectStaticPair(artwork, artwork.copyOf()) })
    f.sync(repo)
    val result = repo.generate(PerfectIconOptions("default", staticNight = true), setOf("third.party")) {}
    ZipFile(result.file).use { zip ->
      val day = "res/drawable-xxhdpi/third.party.png"
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/third.party/0.png"))
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/third.party/1.png"))
      assertNull(zip.getEntry("fancy_icons/third.party/manifest.xml"))
      for (path in listOf(day, "nightmode/$day")) {
        assertArrayEquals(artwork, zip.getInputStream(zip.getEntry(path)).use { it.readBytes() })
      }
    }
  }

  @Test fun fixedDarkPublishesOrdinaryBitmapsAndKeepsDynamicPrograms() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.bitmapDynamic("test.dynamic")
    val night = testPng(40)
    val repo = f.repository(
      staticRenderer = { _, _, _ -> PerfectStaticPair(testPng(30), night) },
      dynamicNightRenderer = { _, _, _ -> night },
    )
    f.sync(repo)
    val automatic = PerfectIconOptions("default", staticNight = true)
    val fixed = automatic.copy(fixedDark = true)
    repo.setOptions(fixed)
    assertEquals(fixed, repo.options())

    val ids = setOf("third.party", "test.dynamic")
    val ordinary = "res/drawable-xxhdpi/third.party"
    val manifest = "fancy_icons/third.party/manifest.xml"
    val live = "layer_animating_icons/test.dynamic/"
    val automaticPack = repo.generate(automatic, ids) {}
    val fixedPack = repo.generate(fixed, ids) {}
    assertNotEquals(automaticPack.file, fixedPack.file)
    assertTrue(automaticPack.needsContractUpdate(fixed))
    assertFalse(fixedPack.needsContractUpdate(fixed))

    ZipFile(automaticPack.file).use { auto ->
      assertNotNull(auto.getEntry(manifest))
      ZipFile(fixedPack.file).use { zip ->
        assertArrayEquals(night, zip.getInputStream(zip.getEntry("$ordinary.png")).use { it.readBytes() })
        for (path in listOf(manifest, "$ordinary/0.png", "$ordinary/1.png", "nightmode/$ordinary.png")) {
          assertNull(path, zip.getEntry(path))
        }
        val dynamicPaths = auto.entries().asSequence()
          .map { it.name }.filter { it.startsWith(live) || it.startsWith("nightmode/$live") }.toList()
        assertTrue(dynamicPaths.any { it.endsWith("manifest.xml") })
        for (path in dynamicPaths) {
          assertArrayEquals(auto.getInputStream(auto.getEntry(path)).use { it.readBytes() },
            zip.getInputStream(zip.getEntry(path)).use { it.readBytes() })
        }
      }
    }
    assertNotEquals(repo.previewArchive(automatic), repo.previewArchive(fixed))
    ZipFile(repo.previewArchive(fixed)).use { zip ->
      assertArrayEquals(night, zip.getInputStream(zip.getEntry("$ordinary.png")).use { it.readBytes() })
      assertNull(zip.getEntry(manifest))
    }
    val original = fixed.copy(staticNight = false)
    assertEquals(repo.generate(original, ids) {}.file,
      repo.generate(original.copy(fixedDark = false), ids) {}.file)
  }

  @Test fun staticNightNeverRewritesConfiguredNativeResources() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.dynamic("third.party", style = "common")
    val repo = f.repository(staticRenderer = { _, _, _ -> error("Configured icons must not be rasterized") })
    f.sync(repo)
    val result = repo.generate(PerfectIconOptions("default", staticNight = true), setOf("third.party")) {}
    ZipFile(result.file).use { zip ->
      assertNull(zip.getEntry("fancy_icons/third.party/manifest.xml"))
      assertArrayEquals(f.files.getValue("themes/common/layer_animating_icons/third.party/config.xml"),
        zip.getInputStream(zip.getEntry("layer_animating_icons/third.party/config.xml")).readBytes())
    }
    assertEquals(1, result.dynamicCount)
  }

  @Test fun failedStaticConversionKeepsPreviousPublicationAndCleansPartialOutput() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val previous = f.repo.generate(PerfectIconOptions("default"), setOf("third.party")) {}
    val bytes = previous.file.readBytes()
    val repo = f.repository(staticRenderer = { _, _, _ -> throw CancellationException("cancel rendering") })
    try {
      repo.generate(PerfectIconOptions("default", staticNight = true), setOf("third.party")) {}
      fail("Expected cancellation")
    } catch (_: CancellationException) { }
    assertArrayEquals(bytes, previous.file.readBytes())
    assertFalse(File(f.root, "generated").listFiles().orEmpty().any { it.extension == "part" })
  }

  @Test fun fallbackUsesLocalStyleLayersAndSharesVerifiedBlobCacheWithoutNetwork() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.fallbackStyle()
    val repo = f.repo
    val catalog = f.sync(repo)!!
    f.backend.failure = IOException("No network permitted for fallback")
    assertEquals(catalog.sourceHash, repo.fallbackSourceHash("HyperOS4"))
    val first = requireNotNull(repo.fallbackIcon("HyperOS4", listOf("missing.component", "com.miui.gallery")))
    assertEquals(2, first.layers.size)
    assertArrayEquals(f.files.getValue("icons/com.miui.gallery/0.png"), first.layers[0])
    assertArrayEquals(f.files.getValue("themes/HyperOS4/icons/com.miui.gallery/1.png"), first.layers[1])
    val cached = File(f.root, "blobs").listFiles()!!.first { it.readBytes().contentEquals(first.layers[1]) }
    cached.writeBytes(byteArrayOf(0))
    val repaired = requireNotNull(repo.fallbackIcon("HyperOS4", listOf("com.miui.gallery")))
    assertArrayEquals(first.layers[1], repaired.layers[1])
    assertNull(repo.fallbackIcon("HyperOS4", listOf("unknown.package")))
    assertEquals(1, f.backend.fetches)
    assertTrue(File(f.root, "generated").listFiles().isNullOrEmpty())
  }

  @Test fun fallbackPlansFollowLocalSnapshotChangesAndRejectMixedSourceGeneration() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.fallbackStyle()
    val repo = f.repo
    val old = f.sync(repo)!!
    requireNotNull(repo.fallbackIcon("HyperOS4", listOf("com.miui.gallery"), old.sourceHash))
    f.files["themes/HyperOS4/icons/com.miui.gallery/1.png"] = testPng(44)
    f.files["themes/Extra/icons/com.miui.gallery/0.png"] = testPng(2)
    f.files["themes/Extra/icons/com.miui.gallery/1.png"] = testPng(45)
    f.update("2".repeat(40))
    f.time += 5000
    val updated = f.sync(repo)!!
    assertNotEquals(old.sourceHash, updated.sourceHash)
    val fresh = requireNotNull(repo.fallbackIcon("HyperOS4", listOf("com.miui.gallery"), updated.sourceHash))
    assertArrayEquals(testPng(44), fresh.layers[1])
    val extra = requireNotNull(repo.fallbackIcon("Extra", listOf("com.miui.gallery")))
    assertArrayEquals(testPng(45), extra.layers[1])
    assertTrue(runCatching { repo.fallbackIcon("HyperOS4", listOf("com.miui.gallery"), old.sourceHash) }.isFailure)
  }

  @Test fun missingFallbackResourcesFailWithoutFetchingOrInventingAStyle() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.fallbackStyle()
    val repo = f.repo
    assertTrue(runCatching { repo.fallbackSourceHash("HyperOS4") }.isFailure)
    assertEquals(0, f.backend.fetches)
    f.sync(repo)
    assertTrue(runCatching { repo.fallbackIcon("Uncached", listOf("com.miui.gallery")) }.isFailure)
    assertEquals(1, f.backend.fetches)
  }

  @Test fun fallbackRetainsLayerPairsAndHonorsFlatStyleOverrides() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.fallbackStyle()
    f.files["themes/Flat/icons/com.miui.gallery.png"] = testPng(11)
    val repo = f.repo
    f.sync(repo)
    val layered = requireNotNull(repo.fallbackIcon("HyperOS4", listOf("com.miui.gallery")))
    assertEquals(2, layered.layers.size)
    assertArrayEquals(testPng(6), layered.layers.last())
    val flat = requireNotNull(repo.fallbackIcon("Flat", listOf("com.miui.gallery")))
    assertEquals(1, flat.layers.size)
    assertArrayEquals(testPng(11), flat.layers.single())
  }

  @Test fun nativeShapeChangesRebuildDerivedOutputsWithoutDownloadingTheSourceAgain() = runBlocking {
    val f = Fixture(temporary.newFolder())
    var mask = "M 0 0 L 100 0 L 100 100 Z"
    val repo = f.repository(nativeMask = { mask })
    f.sync(repo)
    val options = PerfectIconOptions(dynamic = true)
    val first = repo.generate(options, setOf("third.party")) {}
    val firstPreview = repo.previewArchive(options)
    mask = "M 0 0 L 100 100 L 0 100 Z"
    val second = repo.generate(options, setOf("third.party")) {}
    val secondPreview = repo.previewArchive(options)
    assertNotEquals(first.file, second.file)
    assertNotEquals(firstPreview, secondPreview)
    assertEquals(1, f.backend.fetches)
    ZipFile(second.file).use { zip ->
      val xml = zip.getInputStream(zip.getEntry("transform_config.xml")).reader().readText()
      assertTrue(xml.contains(mask))
      assertTrue(xml.contains("name=\"UseDynamicIcon\" value=\"false\""))
    }
  }

  @Test fun dynamicFlagDescribesSelectedResourcesRatherThanTheRequestedOption() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.dynamic("com.miui.gallery")
    val repo = f.repo
    f.sync(repo)
    val partial = repo.generate(PerfectIconOptions(), setOf("third.party")) {}
    val full = repo.generate(PerfectIconOptions(installedOnly = false), emptySet()) {}
    for ((result, expected) in listOf(partial to false, full to true)) {
      ZipFile(result.file).use { zip ->
        val xml = zip.getInputStream(zip.getEntry("transform_config.xml")).reader().readText()
        assertTrue(xml.contains("name=\"UseDynamicIcon\" value=\"$expected\""))
      }
    }
    assertEquals(1, f.backend.fetches)
  }

  @Test fun incompleteDynamicResourceKeepsExistingStaticArtAndCachedSource() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.dynamic("third.party")
    f.files.remove("themes/default/layer_animating_icons/third.party/0/fancy/image.png")
    f.sync()
    val first = f.repo.generate(PerfectIconOptions(), setOf("third.party")) {}
    assertEquals(1, first.rejectedDynamic)
    assertEquals(0, first.dynamicCount)
    assertEquals(PerfectIconRepository.LAYER_CONTRACT, first.contract)
    ZipFile(first.file).use { zip ->
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/third.party/0.png"))
      assertNull(zip.getEntry("layer_animating_icons/third.party/config.xml"))
      val transform = zip.getInputStream(zip.getEntry("transform_config.xml")).reader().readText()
      assertTrue(transform.contains("name=\"UseDynamicIcon\" value=\"false\""))
    }
    val calls = f.backend.fetches
    val again = f.repo.generate(PerfectIconOptions(), setOf("third.party")) {}
    assertEquals(first.file, again.file)
    assertEquals(0, again.downloaded)
    assertEquals(calls, f.backend.fetches)
  }

  @Test fun quietOnlyLayersAreStaticButRetainNativeDirectoryAdmission() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.dynamic("third.party")
    f.files["themes/default/layer_animating_icons/third.party/config.xml"] =
      "<Config><Variables><Variable name='layer0' value='0'/><Variable name='layer_only_quiet0' value='true'/></Variables></Config>".toByteArray()
    f.files.remove("themes/default/layer_animating_icons/third.party/0/fancy/manifest.xml")
    f.files.remove("themes/default/layer_animating_icons/third.party/0/fancy/image.png")
    f.sync()
    val result = f.repo.generate(PerfectIconOptions(), setOf("third.party")) {}
    assertEquals(0, result.rejectedDynamic)
    assertEquals(0, result.dynamicCount)
    assertEquals(1, result.staticCount)
    assertEquals(1, result.mapped)
    ZipFile(result.file).use { zip ->
      assertNotNull(zip.getEntry("layer_animating_icons/third.party/config.xml"))
      val transform = zip.getInputStream(zip.getEntry("transform_config.xml")).reader().readText()
      assertTrue(transform.contains("name=\"UseDynamicIcon\" value=\"true\""))
    }
  }

  @Test fun warmSnapshotReusesValidatedStylesAndObservesRewriteCorruptionAndDeletion() = runBlocking {
    val fixture = Fixture(temporary.newFolder())
    val repo = fixture.repo
    fixture.sync(repo)
    val initial = requireNotNull(repo.catalog())
    assertSame(initial.styles, repo.localStatus().catalog?.styles)
    val file = File(fixture.root, "catalog.json")
    val originalTime = file.lastModified()
    val original = file.readText()
    val updated = original.replace(initial.revision, "2".repeat(40))
    assertEquals(original.length, updated.length)
    file.writeText(updated)
    assertTrue(file.setLastModified(originalTime + 2_000))
    assertEquals("2".repeat(40), repo.catalog()?.revision)
    file.writeText("{")
    assertNull(repo.catalog())
    file.writeText(original)
    assertEquals(initial, repo.catalog())
    assertTrue(file.delete())
    assertNull(repo.catalog())
    assertEquals(1, fixture.backend.fetches)
  }

  @Test fun dynamicNightReservationsShareCapacityAndOversizedGroupsRunAlone() = runBlocking {
    withTimeout(5_000) {
      val budget = DynamicNightByteBudget(10)
      val first = budget.acquire(4)
      val second = budget.acquire(6)
      val oversized = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { budget.acquire(11) }
      assertFalse(oversized.isCompleted)
      budget.release(first)
      kotlinx.coroutines.yield()
      assertFalse(oversized.isCompleted)
      budget.release(second)
      val exclusive = oversized.await()
      val small = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { budget.acquire(1) }
      assertFalse(small.isCompleted)
      budget.release(exclusive)
      budget.release(small.await())
    }
  }

  @Test fun localCatalogAndMissingSnapshotGenerationNeverUseNetwork() = runBlocking {
    val f = Fixture(temporary.newFolder())
    assertNull(f.repo.catalog())
    assertEquals(PerfectIconStyles.initialOptions, f.repo.options())
    rejectedSuspend { f.repo.generate(PerfectIconOptions(), setOf("third.party")) {} }
    assertEquals(0L, f.repo.cacheBytes())
    assertEquals(0, f.backend.fetches)
    val options = PerfectIconOptions("default", false, false)
    f.repo.setOptions(options)
    assertEquals(options, f.repo.options())
  }

  @Test fun optionsAreInitialOnlyForMissingOrInvalidSettingsAndPreserveSavedEmptyStyle() {
    val f = Fixture(temporary.newFolder())
    assertEquals("HyperOS4", f.repo.options().style)
    assertTrue(f.settings.values.isEmpty())
    listOf("", "default", "HyperOS3", "other-style").forEach { style ->
      val saved = PerfectIconOptions(style, installedOnly = false, dynamic = false, staticNight = true)
      f.repo.setOptions(saved)
      assertEquals(saved, f.repo.options())
    }
    listOf("broken JSON", """{"style":"HyperOS4"}""",
      """{"style":"../outside","installedOnly":true,"dynamic":true}""").forEach { invalid ->
      f.settings.values["options"] = invalid
      assertEquals(PerfectIconStyles.initialOptions, f.repo.options())
      assertEquals(invalid, f.settings.values["options"])
    }
    assertEquals("", PerfectIconOptions().style)
  }

  @Test fun blankStyleExactIdsAndNativeZipAreLocalWithNoSourceMetadataOrScripts() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val result = f.repo.generate(PerfectIconOptions(dynamic = false),
      setOf("com.miui.gallery", "com.android.settings", "third.party.Activity", "mark.via")) {}
    assertEquals(3, result.mapped)
    assertEquals(3, result.staticCount)
    assertEquals(0, result.dynamicCount)
    assertEquals(5, result.downloaded)
    assertEquals(1, f.backend.fetches)
    ZipFile(result.file).use { zip ->
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/com.miui.gallery/0.png"))
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/com.android.settings.png"))
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/third.party.Activity/1.png"))
      assertNull(zip.getEntry("res/drawable-xxhdpi/third.party/0.png"))
      for (name in listOf("module.prop", "customize.sh", "description.xml", "system/media/theme/default/icons")) {
        assertNull(zip.getEntry(name))
      }
      zip.entries().asSequence().forEach {
        assertFalse("mark.via" in it.name)
        assertEquals(if (it.name.endsWith(".png")) ZipEntry.STORED else ZipEntry.DEFLATED, it.method)
      }
    }
  }

  @Test fun winningStaticAndDynamicDirectoriesPreserveOriginalBytes() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.dynamic("com.miui.gallery", "common", 1)
    f.dynamic("com.miui.gallery", "default", 3)
    f.dynamic("third.party", "common", 2)
    f.sync()
    val result = f.repo.generate(PerfectIconOptions(), setOf("com.miui.gallery", "third.party")) {}
    assertEquals(2, result.mapped)
    assertEquals(2, result.dynamicCount)
    ZipFile(result.file).use { zip ->
      assertArrayEquals(testPng(5), zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/third.party/0.png")).readBytes())
      assertArrayEquals(testPng(3), zip.getInputStream(zip.getEntry("layer_animating_icons/com.miui.gallery/0/fancy/image.png")).readBytes())
      assertNull(zip.getEntry("layer_animating_icons/com.miui.gallery/original.dat"))
    }
    assertEquals(1, f.backend.fetches)
  }

  @Test fun repeatGenerationIsStableAndIssuesZeroNetworkEvenAfterSourceChangesRemotely() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val options = PerfectIconOptions(dynamic = false)
    val first = f.repo.generate(options, setOf("com.miui.gallery")) {}
    f.backend.failure = IOException("No network permitted")
    val again = f.repo.generate(options, setOf("com.miui.gallery")) {}
    assertEquals(first.file, again.file)
    assertEquals(0, again.downloaded)
    assertEquals(2, again.reused)
    assertEquals(1, f.backend.fetches)
  }

  @Test fun forcedDownloadPassesRepairAndRespectsCooldownWithoutDeletingUsableSource() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val initial = f.sync()!!
    f.time += 5000
    val repaired = f.sync(forceDownload = true)!!
    assertTrue(f.backend.lastRepair)
    assertEquals(initial.sourceHash, repaired.sourceHash)
    assertTrue(repaired.upToDate)

    f.backend.failure = PerfectIconCooldownException(f.time + 120_000)
    rejectedSuspend { f.sync(forceDownload = true) }
    val requests = f.backend.fetches
    repeat(3) { rejectedSuspend { f.sync(forceDownload = true) } }
    assertEquals(requests, f.backend.fetches)
    assertEquals(repaired, f.repo.catalog())
    assertTrue(f.repo.generate(PerfectIconOptions(dynamic = false), setOf("com.miui.gallery")) {}.mapped > 0)
  }

  @Test fun refreshedCommitReusesBlobsAcrossSnapshotsAndRetiresOldStoreOnlyOnSuccess() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val options = PerfectIconOptions(dynamic = false)
    val first = f.repo.generate(options, setOf("com.miui.gallery")) {}
    f.update("a".repeat(40))
    f.time++
    val refreshed = f.sync()!!
    assertEquals("a".repeat(40), refreshed.revision)
    assertTrue(refreshed.upToDate)
    val again = f.repo.generate(options, setOf("com.miui.gallery")) {}
    assertEquals(0, again.downloaded)
    assertEquals(2, again.reused)
    assertEquals(2, f.backend.fetches)
    assertEquals(1, File(f.root, "git").listFiles()!!.count { it.isDirectory })
    assertTrue(first.file.exists())
  }

  @Test fun interruptedDownloadAndCancellationNeverReplaceLastUsableSnapshot() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val initial = f.sync()
    val pointer = File(f.root, "catalog.json").readBytes()
    f.backend.failure = IOException("Interrupted")
    rejectedSuspend { f.sync() }
    assertEquals(initial, f.repo.catalog())
    assertArrayEquals(pointer, File(f.root, "catalog.json").readBytes())
    f.time += 31_000
    f.backend.failure = CancellationException("cancelled download")
    try { f.sync(); fail("Expected cancellation") } catch (_: CancellationException) { }
    assertEquals(initial, f.repo.catalog())
    assertFalse(f.root.walkTopDown().any { it.name.endsWith(".part") })
    assertTrue(f.repo.generate(PerfectIconOptions(dynamic = false), setOf("com.miui.gallery")) {}.file.exists())
  }

  @Test fun malformedPathsAndLimitBoundsRejectBeforePublication() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val initial = f.sync()
    f.backend.filterBySelection = false
    for (badPath in listOf("icons/../escape", "icons/evil\\path", "/absolute", "outside/file.png")) {
      f.files[badPath] = testPng(0)
      rejectedSuspend { f.sync() }
      f.files.remove(badPath)
      assertEquals(initial, f.repo.catalog())
    }
    for (limits in listOf(
      PerfectIconZipLimits(compressed = 1),
      PerfectIconZipLimits(expanded = 1),
      PerfectIconZipLimits(entries = 2),
    )) {
      val bounded = Fixture(temporary.newFolder(), limits)
      rejectedSuspend { bounded.sync() }
      assertNull(bounded.repo.catalog())
    }
  }

  @Test fun gitCooldownPersistsAndLegacyRestCooldownDoesNotBlockIt() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.settings.write("retryAt", (f.time + 1_000_000).toString())
    val initial = f.sync()
    val reset = f.time + 7_200_000
    f.backend.failure = PerfectIconCooldownException(reset)
    rejectedSuspend { f.sync() }
    assertEquals(reset, f.repo.retryAtMillis())
    repeat(3) { rejectedSuspend { f.sync() } }
    assertEquals(initial, f.repo.catalog())
    assertEquals(2, f.backend.fetches)
  }

  @Test fun clearDerivedCachePreservesSourceCatalogPublicationsAndOfflineGeneration() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val catalog = f.sync()!!
    val options = PerfectIconOptions(dynamic = false)
    val first = f.repo.generate(options, setOf("com.miui.gallery")) {}
    val imported = temporary.newFile("imported-independent.zip")
    first.file.copyTo(imported, overwrite = true)
    val before = f.repo.cacheBytes()
    val blobs = File(f.root, "blobs").listFiles()!!.sumOf { it.length() }
    val gitBytes = f.backend.storeDir().listFiles()!!.sumOf { it.length() }
    val protectedBytes = gitBytes + File(f.root, "catalog.json").length() + first.file.length()
    val storageBefore = f.repo.storageUsage()
    assertTrue(storageBefore.complete)
    assertEquals(protectedBytes + before, storageBefore.total)
    assertEquals(blobs + File(f.root, "publication-proofs").listFiles()!!.sumOf { it.length() }, before)
    assertEquals(before, f.repo.clearDownloadCache())
    assertEquals(0L, f.repo.cacheBytes())
    val storageAfter = f.repo.storageUsage()
    assertTrue(storageAfter.complete)
    assertEquals(protectedBytes, storageAfter.total)
    assertTrue(storageAfter.total > gitBytes)
    assertEquals(catalog.archiveBytes, gitBytes)
    assertEquals(catalog, f.repo.catalog())
    assertTrue(first.file.exists())
    assertTrue(imported.exists())
    val again = f.repo.generate(options, setOf("com.miui.gallery")) {}
    assertEquals(2, again.downloaded)
    assertEquals(1, f.backend.fetches)
    assertEquals(first.file, again.file)
  }

  @Test fun storageUsageCountsMetadataWithoutDecodingOrFollowingLinks() = runBlocking {
    val f = Fixture(temporary.newFolder())
    File(f.root, "catalog.json").writeBytes(ByteArray(7))
    File(f.root, "source").mkdirs()
    File(f.root, "source/invalid.zip").writeBytes(ByteArray(13))
    File(f.root, "generated").mkdirs()
    File(f.root, "generated/invalid.zip").writeBytes(ByteArray(17))
    val external = temporary.newFolder()
    val externalFile = File(external, "unrelated.zip").apply { writeBytes(ByteArray(100)) }
    Files.createSymbolicLink(File(f.root, "external-file").toPath(), externalFile.toPath())
    Files.createSymbolicLink(File(f.root, "external-directory").toPath(), external.toPath())

    val usage = f.repo.storageUsage()
    assertTrue(usage.complete)
    assertEquals(37L, usage.total)
    assertEquals(0L, f.repo.cacheBytes())
    assertEquals(0, f.backend.fetches)
    assertTrue(f.settings.values.isEmpty())
  }

  @Test fun storageUsageOfMissingResourcesIsCompleteAndDoesNotCreateOrDownload() = runBlocking {
    val root = File(temporary.newFolder(), "absent")
    val f = Fixture(root)
    val usage = f.repo.storageUsage()
    assertEquals(0L, usage.total)
    assertTrue(usage.complete)
    assertFalse(root.exists())
    assertEquals(0, f.backend.fetches)
  }

  @Test fun storageUsageDoesNotWaitForAnActiveDownloadMutex() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    f.backend.beforeFetch = {
      started.complete(Unit)
      release.await()
      throw IOException("End blocked download fixture")
    }
    val download = async {
      try {
        f.sync()
        fail("Expected fixture download failure")
      } catch (_: IOException) { }
    }
    started.await()
    try {
      val usage = withTimeout(5_000) { f.repo.storageUsage() }
      assertEquals(0L, usage.total)
      assertTrue(usage.complete)
      assertFalse(download.isCompleted)
    } finally {
      release.complete(Unit)
    }
    download.await()
    assertEquals(1, f.backend.fetches)
  }

  @Test fun clearingCacheIsSerializedWithGeneration() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val started = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val generation = async {
      f.repo.generate(PerfectIconOptions(dynamic = false), setOf("com.miui.gallery")) {
        if (it.done == 1) { started.complete(Unit); runBlocking { release.await() } }
      }
    }
    started.await()
    val clearing = async { f.repo.clearDownloadCache() }
    assertFalse(clearing.isCompleted)
    release.complete(Unit)
    val result = generation.await()
    assertTrue(clearing.await() > 0)
    assertTrue(result.file.exists())
    assertTrue(File(f.root, "blobs").listFiles()!!.isEmpty())
  }

  @Test fun cachedCorruptBlobIsRepairedFromSourceLocallyAndCancellationPreservesPublication() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val options = PerfectIconOptions(dynamic = false)
    val first = f.repo.generate(options, setOf("com.miui.gallery")) {}
    val bytes = first.file.readBytes()
    File(f.root, "blobs/${PerfectIconFormat.sha(testPng(2))}").writeBytes(testPng(3))
    val repaired = f.repo.generate(options, setOf("com.miui.gallery")) {}
    assertEquals(1, repaired.downloaded)
    assertEquals(1, repaired.reused)
    try { f.repo.generate(options, setOf("com.miui.gallery")) { throw CancellationException() }; fail() }
    catch (_: CancellationException) { }
    assertArrayEquals(bytes, first.file.readBytes())
    assertEquals(1, f.backend.fetches)
  }

  @Test fun staticNightPreviewTogglesBackToOriginalWithoutChangingPublicationOrRefetchingSource() = runBlocking {
    val f = Fixture(temporary.newFolder())
    val renders = java.util.concurrent.atomic.AtomicInteger(0)
    val repo = f.repository(staticRenderer = { _, _, check -> check(); renders.incrementAndGet(); PerfectStaticPair(testPng(30), testPng(40)) })
    f.sync(repo)
    val original = PerfectIconOptions("default", dynamic = false)
    repo.setOptions(original)
    val published = repo.generate(original, setOf("third.party")) {}.file
    val publishedBytes = published.readBytes()
    val settings = f.settings.values.toMap()
    val off = repo.previewArchive(original)
    val on = repo.previewArchive(original.copy(staticNight = true))
    assertNotEquals(off, on)
    ZipFile(off).use { zip ->
      assertNull(zip.getEntry("fancy_icons/third.party/manifest.xml"))
      assertArrayEquals(testPng(5), zip.getInputStream(
        zip.getEntry("res/drawable-xxhdpi/third.party/0.png")).readBytes())
    }
    ZipFile(on).use { zip ->
      assertArrayEquals(testPng(40), zip.getInputStream(
        zip.getEntry("fancy_icons/third.party/night.png")).readBytes())
    }
    val rendered = renders.get()
    assertTrue(rendered > 0)
    assertEquals(off, repo.previewArchive(original))
    assertEquals(on, repo.previewArchive(original.copy(staticNight = true)))
    assertEquals(rendered, renders.get())
    assertEquals(settings, f.settings.values)
    assertArrayEquals(publishedBytes, published.readBytes())
    assertEquals(1, f.backend.fetches)
  }

  @Test fun previewUsesCurrentStyleWithoutChangingPublishedArchiveSettingsOrBlobCache() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.files["themes/HyperOS4/icons/com.miui.gallery/0.png"] = testPng(8)
    f.files["themes/HyperOS4/icons/com.miui.gallery/1.png"] = testPng(9)
    val catalog = f.sync()
    f.repo.setOptions(PerfectIconOptions(dynamic = false))
    val publication = f.repo.generate(PerfectIconOptions(dynamic = false), setOf("com.miui.gallery")) {}
    val original = publication.file.readBytes()
    val settings = f.settings.values.toMap()
    val blobs = File(f.root, "blobs").listFiles()!!.associate { it.name to it.readBytes().toList() }
    val preview = f.repo.previewArchive(PerfectIconOptions(style = "HyperOS4", dynamic = false), limit = 1)
    assertEquals("previews", requireNotNull(preview.parentFile).name)
    assertEquals(catalog, f.repo.catalog())
    assertEquals(settings, f.settings.values)
    assertArrayEquals(original, publication.file.readBytes())
    assertEquals(listOf(publication.file), File(f.root, "generated").listFiles()!!.toList())
    assertEquals(blobs, File(f.root, "blobs").listFiles()!!.associate { it.name to it.readBytes().toList() })
    ZipFile(preview).use { zip ->
      assertArrayEquals(testPng(8), zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/com.miui.gallery/0.png")).readBytes())
      assertArrayEquals(testPng(9), zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/com.miui.gallery/1.png")).readBytes())
      assertNull(zip.getEntry("description.xml"))
    }
    val otherStyle = f.repo.previewArchive(PerfectIconOptions(dynamic = false), 1)
    assertNotEquals(preview, otherStyle)
    ZipFile(otherStyle).use { zip ->
      assertArrayEquals(testPng(2), zip.getInputStream(zip.getEntry("res/drawable-xxhdpi/com.miui.gallery/0.png")).readBytes())
    }
    assertEquals(1, f.backend.fetches)
  }

  @Test fun previewPreservesDynamicOptionAndCatalogSamplingIgnoresInstalledOnly() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.dynamic("com.miui.gallery", tint = 7)
    f.sync()
    val animated = f.repo.previewArchive(PerfectIconOptions(dynamic = true, installedOnly = true), 1)
    val static = f.repo.previewArchive(PerfectIconOptions(dynamic = false), 1)
    assertNotEquals(animated, static)
    assertEquals(animated, f.repo.previewArchive(PerfectIconOptions(dynamic = true, installedOnly = false), 1))
    ZipFile(animated).use { zip ->
      assertNull(zip.getEntry("layer_animating_icons/com.miui.gallery/original.dat"))
      assertArrayEquals(testPng(7), zip.getInputStream(
        zip.getEntry("layer_animating_icons/com.miui.gallery/0/fancy/image.png")).readBytes())
    }
    ZipFile(static).use { zip ->
      assertFalse(zip.entries().asSequence().any { it.name.startsWith("layer_animating_icons/") })
    }
    assertFalse(File(f.root, "generated").exists())
    assertFalse(File(f.root, "blobs").exists())
    assertEquals(1, f.backend.fetches)
  }

  @Test fun previewCacheReturnsSameFileWithoutReadingRepositoryAndRepairsDamagedCachedZip() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.sync()
    val options = PerfectIconOptions(dynamic = false)
    val first = f.repo.previewArchive(options, 1)
    val original = first.readBytes()
    first.writeBytes(byteArrayOf(1, 2, 3))
    assertEquals(first, f.repo.previewArchive(options, 1))
    assertArrayEquals(original, first.readBytes())
    val opensBefore = f.backend.opens
    // A validated cached preview needs the catalog but never opens the Git store.
    assertEquals(first, f.repo.previewArchive(options, 1))
    assertEquals(opensBefore, f.backend.opens)
    assertArrayEquals(original, first.readBytes())
    assertEquals(1, f.backend.fetches)
  }

  @Test fun previewLimitIsClampedAndClearingCachePreservesFullPublicationAndSource() = runBlocking {
    val f = Fixture(temporary.newFolder())
    repeat(80) { index ->
      f.files["icons/sample.icon$index/0.png"] = testPng(0)
      f.files["icons/sample.icon$index/1.png"] = testPng(1)
    }
    val catalog = f.sync()
    val options = PerfectIconOptions(dynamic = false)
    val publication = f.repo.generate(options, setOf("com.miui.gallery")) {}
    val one = f.repo.previewArchive(options, 0)
    assertEquals(one, f.repo.previewArchive(options, 1))
    val sixty = f.repo.previewArchive(options, 999)
    assertEquals(sixty, f.repo.previewArchive(options, 60))
    ZipFile(sixty).use { zip ->
      val ids = zip.entries().asSequence().map { it.name }.filter { it.startsWith("res/drawable-xxhdpi/") }
        .map { it.removePrefix("res/drawable-xxhdpi/").substringBefore('/').removeSuffix(".png") }.toSet()
      assertEquals(60, ids.size)
      assertTrue("com.miui.gallery" in ids && "com.android.settings" in ids)
    }
    assertTrue(sixty.length() <= 33L * 1024 * 1024)
    val before = f.repo.cacheBytes()
    assertEquals(before, f.repo.clearDownloadCache())
    assertEquals(0L, f.repo.cacheBytes())
    assertFalse(one.exists())
    assertFalse(sixty.exists())
    assertTrue(publication.file.exists())
    assertEquals(catalog, f.repo.catalog())
    assertTrue(f.repo.previewArchive(options).exists())
    assertEquals(1, f.backend.fetches)
  }

  @Test fun missingSnapshotAndOversizedPreviewNeverRequestNetworkOrPublishGeneratedFiles() = runBlocking {
    val absent = Fixture(temporary.newFolder())
    rejectedSuspend { absent.repo.previewArchive(PerfectIconOptions()) }
    assertEquals(0, absent.backend.fetches)
    val f = Fixture(temporary.newFolder())
    f.dynamic("com.miui.gallery")
    repeat(2049) { f.files["themes/default/layer_animating_icons/com.miui.gallery/extra/$it.dat"] = byteArrayOf(1) }
    f.sync()
    rejectedSuspend { f.repo.previewArchive(PerfectIconOptions(), 1) }
    assertFalse(File(f.root, "generated").exists())
    assertFalse(File(f.root, "previews").walkTopDown().any { it.isFile })
    assertEquals(1, f.backend.fetches)
  }

  @Test fun previewArchiveUsesFreshBatchCacheWhenFirstBatchIsQuarantined() = runBlocking {
    val f = Fixture(temporary.newFolder())
    f.files.clear()
    repeat(5) { index ->
      f.files["themes/default/icons/aaa.bad$index.png"] = ByteArray(6_000_000) { (0x10 + index).toByte() }
    }
    // 5 * 6 MB (30 MB) in batch 1 + 6 MB (< 8 MB image limit) in batch 2 = 36 MB > 33 MB shared cache cap.
    f.files["themes/default/icons/zzz.good.png"] = testPng(12) + ByteArray(6_000_000) { 0x22 }
    f.sync()
    val preview = f.repo.previewArchive(PerfectIconOptions(dynamic = false), 5)
    ZipFile(preview).use { zip ->
      assertNotNull(zip.getEntry("res/drawable-xxhdpi/zzz.good.png"))
      assertNull(zip.getEntry("res/drawable-xxhdpi/aaa.bad0.png"))
    }
  }

  companion object {
    private suspend fun rejectedSuspend(block: suspend () -> Unit) {
      try { block(); fail("Expected rejection") } catch (error: Exception) {
        if (error is CancellationException) throw error
      }
    }
  }
}
