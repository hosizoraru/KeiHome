package os.kei.hyper.home.iconpack.monet

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.ImportedStaticPng
import os.kei.hyper.home.iconpack.NativeIconPngFixtures
import os.kei.hyper.home.iconpack.NativeMamlPair
import os.kei.hyper.home.iconpack.pngBytes
import os.kei.hyper.home.iconpack.PreservedIconResources
import os.kei.hyper.home.iconpack.PublishedDarkIconDimming

class MonetPackPipelineTest {
  @Test fun semanticAnimationWithoutMirrorRetainsItsInlineProgram() {
    val name = "com.animation.app"
    val base = "layer_animating_icons/$name/"
    val config = "<Config><Variables><Variable name='layer0' value='0'/></Variables></Config>".toByteArray()
    val day = pngBytes(64, 64, 245, 245, 245)
    val dark = pngBytes(64, 64, 20, 20, 20)
    val files = mutableMapOf(base + "config.xml" to config, base + "0/quiet/quietImage.png" to day,
      base + "0/fancy/keihome_night/layer.png" to dark)
    fun readItem(): MonetAssetSynthesizer.ArchiveWorkItem? {
      val read = { path: String, _: Int -> files[path] }
      val plan = MonetCandidatePlanner.planArchive(files.keys, true, PreservedIconResources(emptySet(), emptyList()),
        emptySet(), emptyList(), read)
      return PublishedGenericMonet.readArchiveItem(name, null, emptyList(), plan, files.keys, read,
        false, false, true, null, {}, skipDimmingAnimatingFallback = true)
    }
    assertNull(readItem())
    files["nightmode/${base}config.xml"] = config
    files["nightmode/${base}0/quiet/quietImage.png"] = dark
    assertTrue(dark.contentEquals(readItem()?.nightLayerInput?.rawLayers?.single()))
  }

  @Test fun flattenedPairSuppliesAuthoredForegroundAlongsideDayAndNightToMonet() {
    val name = "com.layers.app"
    val day = pngBytes(192, 192, 250, 250, 250)
    val night = pngBytes(192, 192, 20, 20, 20)
    val foreground = pngBytes(192, 192, 100, 0, 0, alpha = 120)
    val output = PublishedDarkIconDimming.flattenedPair(name, day, night, foreground, emptyList())
    val foregrounds = mutableMapOf<String, ByteArray>()
    output.collectForeground(foregrounds)
    val paths = output.entries.keys
    val read = { path: String, _: Int -> output.entries[path] }
    val plan = MonetCandidatePlanner.planArchive(paths, true, PreservedIconResources(emptySet(), emptyList()),
      emptySet(), emptyList(), read)
    val pair = NativeMamlPair.parse(output.entries.getValue("fancy_icons/$name/manifest.xml"))
    val item = requireNotNull(PublishedGenericMonet.readArchiveItem(name, pair, emptyList(), plan, paths,
      read, false, false, false, foregrounds[name], {}))
    assertTrue(day.contentEquals(item.sourceDay))
    assertTrue(night.contentEquals(item.sourceNight))
    assertTrue(foreground.contentEquals(item.flattenedForegroundPng))
    assertFalse(output.entries.keys.any { "foreground" in it })
  }

  @Test
  fun provenanceRoundTripsSortedDistinctValidNamesAndRejectsInvalidHeaders() {
    val input = MonetProvenanceCodec.MonetProvenance(
      uncovered = setOf("com.z.app", "com.a.app", "../bad"),
      synthesized = setOf("com.b.app", "com.b.app"),
      inset = setOf("com.c.app"),
    )
    val encoded = MonetProvenanceCodec.encodeProvenance(input)
    val decoded = MonetProvenanceCodec.decodeProvenance(encoded)
    assertEquals(
      MonetProvenanceCodec.MonetProvenance(
        uncovered = setOf("com.a.app", "com.z.app"),
        synthesized = setOf("com.b.app"),
        inset = setOf("com.c.app"),
      ),
      decoded,
    )
    assertNull(MonetProvenanceCodec.decodeProvenance(ByteArray(0)))
    assertNull(MonetProvenanceCodec.decodeProvenance("WrongHeader\nuncovered\tcom.a.app\n".toByteArray()))
  }

  @Test
  fun legacyUncoveredNamesRoundTripAndFilterInvalidEntries() {
    val encoded = MonetProvenanceCodec.encodeUncoveredNames(setOf("com.b.app", "com.a.app", "bad/name"))
    assertEquals("com.a.app\ncom.b.app\n", encoded.toString(Charsets.UTF_8))
    assertEquals(setOf("com.a.app", "com.b.app"), MonetProvenanceCodec.decodeUncoveredNames(encoded))
    assertEquals(emptySet<String>(), MonetProvenanceCodec.decodeUncoveredNames(ByteArray(0)))
  }

  @Test
  fun planArchiveProtectsLiveDynamicAndAdmitsStaticAnimatingAndForeignRoots() {
    val paths = setOf(
      "animating_icons/com.app.authored/0.png",
      "nightmode/fancy_icons/com.app.nightfancy/manifest.xml",
      "layer_animating_icons/com.android.deskclock/0/quiet/quietImage.png",
      "layer_animating_icons/com.app.liveweather/0/fancy/manifest.xml",
      "layer_animating_icons/com.app.bounce/0/quiet/quietImage.png",
      "res/drawable-xxhdpi/com.neoruaa.meilox#com.ljyh.mei.MainActivity.png",
      "res/drawable-xxhdpi/com.app.excluded.png",
    )
    val files = mapOf(
      "layer_animating_icons/com.app.liveweather/0/fancy/manifest.xml" to "<Icon><Var expression=\"#weather\"/></Icon>".toByteArray(),
    )
    val targets = listOf(
      IconPackComponent("com.neoruaa.meilox", "com.ljyh.mei.MainActivity"),
      IconPackComponent("com.app.multi", "com.app.multi.A"),
      IconPackComponent("com.app.multi", "com.app.multi.B"),
    )
    val excluded = PreservedIconResources(setOf("com.app.excluded"), emptyList())

    val plan = MonetCandidatePlanner.planArchive(
      paths = paths,
      enabled = true,
      excluded = excluded,
      generatedPaletteNames = emptySet(),
      targets = targets,
      read = { path, _ -> files[path] },
    )

    assertTrue("com.app.authored" in plan.protectedNames)
    assertTrue("com.app.nightfancy" in plan.protectedNames)
    assertTrue("com.android.deskclock" in plan.protectedNames)
    assertTrue("com.app.liveweather" in plan.protectedNames)
    assertFalse("com.app.bounce" in plan.protectedNames)
    assertTrue("com.app.bounce" in plan.staticAnimatingNames)
    assertTrue("com.app.bounce" in plan.candidates)
    assertFalse("com.app.excluded" in plan.candidates)
    assertEquals(
      "com.neoruaa.meilox",
      plan.foreignPackageRoots["com.neoruaa.meilox#com.ljyh.mei.MainActivity"],
    )
    assertEquals(
      "com.neoruaa.meilox",
      MonetCandidatePlanner.resolveMirrorPackageRoot(
        "com.neoruaa.meilox#com.ljyh.mei.MainActivity",
        plan,
        excluded,
        emptySet(),
      ),
    )
    assertNull(
      MonetCandidatePlanner.resolveMirrorPackageRoot(
        "com.neoruaa.meilox#com.ljyh.mei.MainActivity",
        plan,
        excluded,
        setOf("com.neoruaa.meilox"),
      ),
    )
  }

  @Test
  fun planUncoveredTargetsEnforcesOwnershipMultiActivityAndLiveExclusions() {
    val paths = setOf(
      "res/drawable-xxhdpi/com.covered.app.png",
    )
    val targets = listOf(
      IconPackComponent("com.covered.app", "com.covered.app.Main"),
      IconPackComponent("com.preserved.app", "com.preserved.app.Main"),
      IconPackComponent("com.android.calendar", "com.android.calendar.Launch"),
      IconPackComponent("com.single.foreign", "org.other.MainActivity"),
      IconPackComponent("com.multi.app", "com.multi.app.First"),
      IconPackComponent("com.multi.app", "com.multi.app.Second"),
    )
    val excluded = PreservedIconResources(setOf("com.preserved.app"), emptyList())

    val planned = MonetCandidatePlanner.planUncoveredTargets(paths, targets, excluded)

    assertEquals(3, planned.size)
    // Single-activity foreign class writes package-owned pkg#class and pkg, never bare org.other.MainActivity.
    assertEquals("com.single.foreign", planned[0].target.packageName)
    assertEquals(
      listOf("com.single.foreign#org.other.MainActivity", "com.single.foreign"),
      planned[0].namesToWrite,
    )
    // Multi-activity package writes activity-specific names only (no shared bare package name).
    assertEquals(listOf("com.multi.app.First"), planned[1].namesToWrite)
    assertEquals(listOf("com.multi.app.Second"), planned[2].namesToWrite)
  }

  @Test fun staticPairKeepsItsImagesAndSelectsHighestCompleteForegroundStack() {
    val name = "com.example.icon"
    val files = linkedMapOf<String, ByteArray>()
    val day = NativeIconPngFixtures.rgba(64)
    val night = NativeIconPngFixtures.rgba(72)
    files["fancy_icons/$name/day.png"] = day
    files["fancy_icons/$name/night.png"] = night
    val read = { path: String, _: Int -> files[path] }
    for (count in 2..4) {
      val layers = List(count) { NativeIconPngFixtures.rgba(32 + it) }
      for ((index, layer) in layers.withIndex()) files["res/drawable-xxhdpi/$name/$index.png"] = layer
      for (i in 0..1) {
        files["res/drawable-xhdpi/$name/$i.png"] = day
        files["nightmode/res/drawable-xhdpi/$name/$i.png"] = night
        files["res/drawable-xxxhdpi/$name/$i.png"] = if (i == 0) day else byteArrayOf()
      }
      val plan = MonetCandidatePlanner.planArchive(files.keys, true,
        PreservedIconResources(emptySet(), emptyList()), emptySet(), emptyList(), read)
      assertEquals(count + 4, plan.nativeGroups.getValue(name).size)
      fun item(pair: NativeMamlPair?) = requireNotNull(PublishedGenericMonet.readArchiveItem(
        name, pair, emptyList(), plan, files.keys, read, false, true, false, night, {}))
      val paired = item(NativeMamlPair("day.png", "night.png"))
      assertTrue(paired.sourceDay === day && paired.sourceNight === night)
      assertNull(paired.dayLayerInput)
      val foreground = requireNotNull(paired.foregroundLayerInput)
      assertEquals(layers, foreground.rawLayers)
      assertTrue(foreground.nativeViewport)
      assertTrue(paired.flattenedForegroundPng === night)
      val native = item(null)
      assertEquals(layers, native.dayLayerInput!!.rawLayers)
      assertEquals(listOf(night, night), native.nightLayerInput!!.rawLayers)
    }
    assertTrue(MonetCandidatePlanner.nativeStacks(listOf("a/0.png", "a/2.png")).isEmpty())
    assertTrue(MonetCandidatePlanner.nativeStacks((0..4).map { "a/$it.png" }).isEmpty())
  }

  @Test fun monetAloneAdmitsOversizedArtworkAndCapsItsOutput() {
    val large = pngBytes(768, 768, 12, 34, 56)
    val near = pngBytes(2048, 2046, 12, 34, 56)
    assertEquals(2048 to 2046, ImportedStaticPng.monetSourceDimensions(near))
    assertNull(ImportedStaticPng.monetSourceDimensions(pngBytes(2049, 2049, 12, 34, 56)))
    assertNull(ImportedStaticPng.monetSourceDimensions(pngBytes(640, 643, 12, 34, 56)))
    assertNull(ImportedStaticPng.sourceDimensions(large))
    val dimensions = requireNotNull(ImportedStaticPng.monetSourceDimensions(large))
    assertEquals(768 to 768, dimensions)
    assertEquals(512, ImportedStaticPng.monetSize(dimensions))
    val small = NativeIconPngFixtures.rgba(96)
    assertTrue(small === ImportedStaticPng.normalizeForMonet(small) {})
    assertNull(ImportedStaticPng.monetSourceDimensions(large, maxSourceSize = 767))
  }
}
