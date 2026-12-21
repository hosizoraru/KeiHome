package os.kei.hyper.home.iconpack

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Real APK offsets/Android inflater and renderer; no production source or selected theme changes. */
class BuiltinIconPackStoreDeviceTest {
  private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

  @Test fun everyUniqueObjectMatchesItsOriginalDigestWithoutExtractingAnyPack(): Unit = runBlocking(Dispatchers.IO) {
    val started = SystemClock.elapsedRealtime()
    val store = BuiltinIconPackStore(context.assets)
    val catalog = JSONObject(context.assets.open("builtin-icon-store/catalog.json").bufferedReader().use { it.readText() })
    assertEquals(2, catalog.getInt("schema"))
    val objects = catalog.getJSONArray("objects")
    val rows = catalog.getJSONArray("packs")
    val expected = (0 until rows.length()).associate { index ->
      val row = rows.getJSONObject(index)
      row.getString("key") to row.getJSONObject("paths")
    }
    val seen = hashSetOf<Int>()
    var bytes = 0L
    val descriptorsBefore = File("/proc/self/fd").list()!!.size
    for (pack in store.list()) {
      val paths = expected.getValue(pack.key)
      for (path in pack.paths) {
        val objectId = paths.getInt(path)
        if (!seen.add(objectId)) continue
        val digest = objects.getJSONArray(objectId).getString(4)
        val data = pack.read(path, 96 * 1024 * 1024)
        assertEquals(digest, HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data)))
        bytes += data.size
      }
    }
    assertEquals(objects.length(), seen.size)
    assertTrue("Read descriptors must close", File("/proc/self/fd").list()!!.size <= descriptorsBefore + 4)
    Log.i("KeiHomeBuiltinTest", "All ${seen.size} original objects / $bytes bytes read in ${SystemClock.elapsedRealtime() - started} ms")
  }

  @Test fun catalogAndConcurrentPreviewsNeedNoPackCopies(): Unit = runBlocking(Dispatchers.IO) {
    val repository = IconPackRepository(context)
    val start = SystemClock.elapsedRealtime()
    val simultaneous = coroutineScope { List(4) { async { repository.listBuiltins() } }.awaitAll() }
    val result = simultaneous.first()
    simultaneous.forEach { assertSame("Concurrent scans share the result", result, it) }
    val cold = SystemClock.elapsedRealtime() - start
    assertTrue(result.failures.toString(), result.failures.isEmpty())
    assertTrue(result.packs.isNotEmpty())
    assertTrue(result.packs.all { it.source is IconPackSource.Builtin && it.colorOsProfile != null })
    assertFalse(result.packs.any { it.builtinKey == "coloros-runtime-fallback" })
    assertNotNull(repository.runtimeFallback())
    val warmStart = SystemClock.elapsedRealtime()
    assertSame(result, repository.listBuiltins())
    val warm = SystemClock.elapsedRealtime() - warmStart
    coroutineScope {
      result.packs.map { pack -> async {
        val entry = pack.entries.first { it.light is IconPackArtwork.Archive &&
          pack.colorOsProfile?.source(requireNotNull(it.component))?.requiresLiveIcon != true }
        for (dark in listOf(false, true)) {
          IconPackRenderer(context).open(pack, dark).use { session ->
            val image = requireNotNull(session.render(entry, 64))
            assertEquals(64, image.width)
            image.recycle()
          }
        }
      } }.awaitAll()
    }
    assertFalse("No eager per-version ZIP copies", File(context.cacheDir, "builtin-icon-packs").exists())
    assertTrue(context.assets.list("builtin-icon-packs").orEmpty().isEmpty())
    Log.i("KeiHomeBuiltinTest", "Catalog ${result.packs.size} profiles: cold=${cold}ms warm=${warm}ms; builtin cache=0")
  }

  @Test fun sharedAndLegacyArchiveRenderingArePixelIdentical(): Unit = runBlocking(Dispatchers.IO) {
    val pack = IconPackRepository(context).listBuiltins().packs.single { it.builtinKey == "coloros-classic-art-on" }
    val builtin = (pack.source as IconPackSource.Builtin).record
    val directory = File(context.cacheDir, "builtin-render-comparison").apply { mkdirs() }
    try {
      val original = File(directory, "restored.zip")
      ZipOutputStream(original.outputStream()).use { output ->
        for (path in builtin.paths) {
          output.putNextEntry(ZipEntry(path))
          output.write(builtin.read(path, 96 * 1024 * 1024))
          output.closeEntry()
        }
      }
      val imported = original.inputStream().use { IconPackStore(File(directory, "legacy")).import(it, "legacy.zip").record }
      val index = IconPackArchive().inspect(imported.originalFile, File(directory, "scratch.zip"), Build.VERSION.SDK_INT)
      assertEquals(index.entries, pack.entries.take(index.entries.size))
      val themeStore = index.entries.single { it.component == IconPackComponent("com.heytap.themestore") }
      val aliases = listOf("com.android.thememanager", "com.miui.themestore").map(::IconPackComponent)
        .filterNot { target -> index.entries.any { it.component == target } }
      assertEquals(aliases.map { target -> themeStore.copy(key = target.flattened, component = target) },
        pack.entries.drop(index.entries.size))
      aliases.forEach { target ->
        assertEquals(pack.colorOsProfile!!.source(requireNotNull(themeStore.component)),
          pack.colorOsProfile.source(target))
      }
      val legacyProfile = requireNotNull(ColorOsPackProfile.load(imported) {})
      assertEquals(pack.colorOsProfile!!.icons.filterKeys { it !in aliases }, legacyProfile.icons)
      val legacyWithAliases = legacyProfile.copy(icons = legacyProfile.icons +
        aliases.associateWith { legacyProfile.source(requireNotNull(themeStore.component))!! })
      val legacy = pack.copy(source = IconPackSource.Imported(imported), colorOsProfile = legacyWithAliases)
      val probes = pack.entries.filter { it.light is IconPackArtwork.Archive }.filterIndexed { i, _ -> i % 45 == 0 }
      for (dark in listOf(false, true)) {
        IconPackRenderer(context).open(pack, dark).use { shared ->
          IconPackRenderer(context).open(legacy, dark).use { archive ->
            for (entry in probes) {
              val a = shared.render(entry, 96)
              val b = archive.render(entry, 96)
              try {
                assertEquals(a == null, b == null)
                if (a != null) assertTrue("Pixels: ${entry.key}, dark=$dark", a.sameAs(requireNotNull(b)))
              } finally { a?.recycle(); b?.recycle() }
            }
          }
        }
      }
      Log.i("KeiHomeBuiltinTest", "Legacy/shared ${probes.size * 2} day/night previews pixel-identical")
    } finally { directory.deleteRecursively() }
  }

  @Test fun bothThemeApplicationsRenderTheCanonicalLightAndDarkPixelsInEveryBuiltin() = runBlocking(Dispatchers.IO) {
    val packs = IconPackRepository(context).listBuiltins().packs
    assertTrue(packs.isNotEmpty())
    packs.forEach { pack ->
      val source = pack.entries.single { it.component == IconPackComponent("com.heytap.themestore") }
      val aliases = listOf("com.android.thememanager", "com.miui.themestore").map { name ->
        pack.entries.single { it.component == IconPackComponent(name) }
      }
      for (dark in listOf(false, true)) {
        IconPackRenderer(context).open(pack, dark).use { renderer ->
          val original = requireNotNull(renderer.render(source, 96))
          try {
            aliases.forEach { alias ->
              val result = requireNotNull(renderer.render(alias, 96))
              try {
                assertTrue("${pack.builtinKey}: ${alias.key}, dark=$dark", original.sameAs(result))
                assertEquals(pack.colorOsProfile!!.source(requireNotNull(source.component)),
                  pack.colorOsProfile.source(requireNotNull(alias.component)))
              } finally { result.recycle() }
            }
          } finally { original.recycle() }
        }
      }
    }
  }

  @Test fun cancelledAndOversizedReadsFailBeforeReturningData(): Unit = runBlocking(Dispatchers.IO) {
    val pack = BuiltinIconPackStore(context.assets).list().first()
    val path = pack.paths.first { it.endsWith(".png") || it.endsWith(".webp") }
    assertThrows(IconPackException::class.java) { pack.read(path, 1) }
    assertThrows(CancellationException::class.java) { pack.read(path, 1024 * 1024) { throw CancellationException() } }
    assertThrows(IllegalStateException::class.java) {
      pack.read(path, 1024 * 1024) { error("cancel during an existing request") }
    }
    assertTrue(pack.read(path, 1024 * 1024).isNotEmpty())
    assertThrows(IconPackException::class.java) { pack.read("../outside", 1024) }
    val retry = BuiltinIconPackStore(context.assets)
    assertThrows(CancellationException::class.java) { retry.list { throw CancellationException() } }
    assertTrue(retry.list().isNotEmpty())
  }

  @Test fun colorOsRuntimeMappingsExportBeforeLauncherInventoryAndArtOffKeepsNightRedraw() = runBlocking {
    val repo = IconPackRepository(context)
    val artOn = repo.listBuiltins().packs.single { it.builtinKey == "coloros-classic-art-on" }
    for (dark in listOf(false, true)) {
      val result = IconPackExporter(context, IconPackLimits()).export(artOn, emptyList(), dark, 192) {}
      try {
        java.util.zip.ZipFile(result.archive).use { zip ->
          for (name in listOf("com.coolapk.market", "com.xiaomi.smarthome", "com.taobao.taobao", "tv.danmaku.bili")) {
            org.junit.Assert.assertNotNull("Declared $name must survive an empty installed-app inventory",
              zip.getEntry("res/drawable-xxhdpi/$name.png"))
            org.junit.Assert.assertNotNull("The actual OEM monochrome source must survive", result.monochrome[name])
          }
        }
      } finally { result.archive.delete() }
    }
    val artOff = repo.listBuiltins().packs.single { it.builtinKey == "coloros-classic-art-off" }
    val target = IconPackComponent("com.coolapk.market", "com.coolapk.market.view.main.MainActivity")
    val results = listOf(false, true).map { dark ->
      IconPackExporter(context, IconPackLimits()).export(artOff, listOf(target), dark, 192) {}
    }
    try {
      val bytes = results.map { result -> java.util.zip.ZipFile(result.archive).use { zip ->
        zip.getInputStream(requireNotNull(zip.getEntry("res/drawable-xxhdpi/com.coolapk.market.png"))).use { it.readBytes() }
      } }
      org.junit.Assert.assertFalse("ART-off must retain the independent OEM night resource", bytes[0].contentEquals(bytes[1]))
    } finally { results.forEach { it.archive.delete() } }
  }

  @Test fun inspirationLocalDeliveryIncludesNightFallbacksWithGenericColoringOnAndOff(): Unit = runBlocking {
    val repository = IconPackRepository(context)
    val base = requireNotNull(resolveBuiltinIconPack("coloros-classic-art-on", emptyList(), repository::listBuiltins))
    val pack = base.copy(id = os.kei.hyper.home.data.ColorOsStyle.INSPIRATION.importSourceId(base.id, os.kei.hyper.home.data.IconPackAppearance.SYSTEM))
    val weather = IconPackComponent("com.coloros.weather.service")
    for (generic in listOf(false, true)) {
      val handoff = os.kei.hyper.home.status.IconPackHandoffs.prepare(context, repository, IconPackPreviewRepository(context), pack,
        listOf(IconPackComponent("com.android.bluetooth"), weather), os.kei.hyper.home.data.IconPackAppearance.SYSTEM, includePalette = true,
        systemFallback = os.kei.hyper.home.data.SystemIconFallback.DEFAULT, recommendedMappings = os.kei.hyper.home.data.RecommendedIconMappings.NONE,
        applyCustomIcons = false, monetUnadaptedIcons = generic)
      val nested = java.io.File(context.cacheDir, "inspiration-local-${java.util.UUID.randomUUID()}.zip")
      try {
        assertEquals("CONVERTED_CLASSIC_ZIP", handoff.convertedOrigin)
        os.kei.hyper.home.xposed.ConvertedIconArchive.inspect(handoff.file, requireNotNull(handoff.convertedOrigin), context.cacheDir)
        java.util.zip.ZipFile(handoff.file).use { mtz ->
          mtz.getInputStream(requireNotNull(mtz.getEntry("icons"))).use { input ->
            nested.outputStream().use { input.copyTo(it) }
          }
        }
        java.util.zip.ZipFile(nested).use { icons ->
          val stem = "res/drawable-xxhdpi/${weather.packageName}.png"
          org.junit.Assert.assertNotNull("The reported offline Weather alias must be exported", icons.getEntry(stem))
          if (generic || icons.getEntry("fancy_icons/${weather.packageName}/manifest.xml") != null) {
            org.junit.Assert.assertNotNull("A palette icon also needs its night fallback", icons.getEntry("nightmode/$stem"))
          }
        }
      } finally { handoff.file.delete(); nested.delete() }
    }
  }
}
