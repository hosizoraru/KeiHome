package os.kei.hyper.home.iconpack

import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.status.IconPackHandoffs
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.xposed.ConvertedIconArchive

@RunWith(AndroidJUnit4::class)
class SystemIconFallbackTest {
  /** No system settings writes or theme application; reads the exact target's resources. */
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val camera = IconPackComponent("com.android.camera")

  @Test fun anOlderAppliedComponentKeepsItsSourceAfterRegeneratingTheSamePack() {
    val prefix = "fallback-history-${System.nanoTime()}"
    val local = os.kei.hyper.home.status.IconImportLocalStore(context, prefix, "$prefix.")
    val source = "coloros:classic:SYSTEM:test:system-fallback-v1:DEFAULT"
    val old = java.util.UUID.randomUUID().toString()
    val newer = java.util.UUID.randomUUID().toString()
    try {
      context.getSharedPreferences("$prefix.native_icon_associations", 0).edit().putString(source, old).commit()
      val mutation = local.accept(NativeIconImportReport(
        java.util.UUID.randomUUID().toString(), android.os.Process.myUid() / 100000,
        source, "IMPORTED", newer))
      assertTrue(mutation.publish)
      assertEquals(newer, local.snapshot().associations[source])
      assertEquals(source, local.snapshot().sources[old])
      assertEquals(source, local.snapshot().sources[newer])
    } finally {
      os.kei.hyper.home.data.AppLocalStorage.open(context, prefix).close()
      com.tencent.mmkv.MMKV.removeStorage(prefix)
      for (name in listOf("native_icon_associations", "native_icon_sources", "native_icon_operation", "native_icon_auto_navigation"))
        context.deleteSharedPreferences("$prefix.$name")
    }
  }

  private fun assumePackages(vararg packages: String) {
    assumeTrue(
      "HyperOS system packages required: ${packages.joinToString()}",
      packages.all { runCatching { context.packageManager.getApplicationInfo(it, 0) }.isSuccess },
    )
  }

  @Test fun allThreeStylesDifferAndNeverReplaceUserAppsOrFreezeLiveIcons() {
    assumePackages(camera.packageName)
    val saveQa = InstrumentationRegistry.getArguments().getString("keihomeTestScreenshots") == "true"
    val images = SystemIconFallback.entries.map { style ->
      val renderer = SystemIconFallbackRenderer(context, style)
      assertTrue(renderer.isSystem(camera))
      assertFalse(renderer.isSystem(IconPackComponent(context.packageName)))
      assertNull(renderer.render(IconPackComponent(context.packageName), 192) {})
      assertNull(renderer.render(IconPackComponent("com.android.deskclock"), 192) {})
      assertNull(renderer.render(IconPackComponent("com.android.calendar"), 192) {})
      requireNotNull(renderer.render(camera, 192) {}).also {
        assertEquals("Native icon shape must preserve transparent corners", 0, Color.alpha(it.getPixel(0, 0)))
        if (saveQa) {
          val file = File(context.cacheDir, "fallback-qa/${style.name}.png")
          file.parentFile!!.mkdirs()
          file.outputStream().use { output -> assertTrue(it.compress(Bitmap.CompressFormat.PNG, 100, output)) }
        }
      }
    }
    try {
      assertFalse(images[0].sameAs(images[1]))
      assertFalse(images[0].sameAs(images[2]))
      assertFalse(images[1].sameAs(images[2]))
    } finally { images.forEach(Bitmap::recycle) }
  }

  @Test fun defaultUsesModernSystemArtworkInsteadOfBoundlessThemeAndSecurityIcons() {
    assumePackages("com.android.thememanager", "com.miui.securitycenter")
    val saveQa = InstrumentationRegistry.getArguments().getString("keihomeTestScreenshots") == "true"
    for (pkg in listOf("com.android.thememanager", "com.miui.securitycenter")) {
      val actual = requireNotNull(SystemIconFallbackRenderer(context, SystemIconFallback.DEFAULT)
        .render(IconPackComponent(pkg), 192) {})
      val flat = requireNotNull(SystemIconFallbackRenderer(context, SystemIconFallback.BOUNDLESS)
        .render(IconPackComponent(pkg), 192) {})
      try {
        var changed = 0
        // Compare the interior, so merely adding a mask cannot satisfy this regression.
        for (y in 24 until 168) for (x in 24 until 168) {
          val modern = actual.getPixel(x, y)
          val legacy = flat.getPixel(x * flat.width / 192, y * flat.height / 192)
          val distance = kotlin.math.abs(Color.red(modern) - Color.red(legacy)) +
            kotlin.math.abs(Color.green(modern) - Color.green(legacy)) +
            kotlin.math.abs(Color.blue(modern) - Color.blue(legacy))
          if (distance > 90) changed++
        }
        assertTrue("$pkg must use modern native artwork, not Boundless",
          changed > 144 * 144 / 10)
        if (saveQa) {
          val file = File(context.cacheDir, "fallback-qa/$pkg-default.png")
          file.parentFile!!.mkdirs()
          file.outputStream().use { assertTrue(actual.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
      } finally { actual.recycle(); flat.recycle() }
    }
  }

  @Test fun nativeArtworkAndUnknownDynamicProgramsRemainByteIdenticalWhileMissingSystemAppsAreAdded() = runBlocking {
    val directory = File(context.cacheDir, "fallback-fixture-${System.nanoTime()}").apply { mkdirs() }
    val source = File(directory, "native-icons.zip")
    val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
    val png = try { ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
      finally { bitmap.recycle() }
    val originals = mapOf(
      "res/drawable-xxhdpi/com.android.camera.png" to png,
      "fancy_icons/com.miui.notes/manifest.xml" to
        "<Icon version=\"1\"><Image src=\"art.png\"/></Icon>".toByteArray(),
      "fancy_icons/com.miui.notes/art.png" to png,
    )
    ZipOutputStream(source.outputStream()).use { zip -> originals.forEach { (path, bytes) ->
      zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
    } }
    val store = IconPackStore(File(directory, "store"))
    try {
      val record = source.inputStream().use { store.import(it, source.name).record }
      val index = IconPackArchive().inspect(record.originalFile, File(directory, "inner.zip"))
      val pack = IconPackDescriptor(record.id, "Fallback fixture", index.format, IconPackSource.Imported(record), index.entries)
      for (style in SystemIconFallback.entries) {
        val exported = IconPackExporter(context, IconPackLimits()).export(pack, listOf(camera,
          IconPackComponent("com.miui.notes"), IconPackComponent("com.android.settings"),
          IconPackComponent(context.packageName)), false, 192, style) {}
        try {
          assertTrue(exported.preservesNativeResources)
          ZipFile(exported.archive).use { zip ->
            for ((path, bytes) in originals) assertArrayEquals(bytes, zip.getInputStream(zip.getEntry(path)).use { it.readBytes() })
            assertNull(zip.getEntry("res/drawable-xxhdpi/com.miui.notes.png"))
            assertNull(zip.getEntry("res/drawable-xxhdpi/${context.packageName}.png"))
            assertNotNull(zip.getEntry("res/drawable-xxhdpi/com.android.settings.png"))
            assertNotNull(zip.getEntry("fancy_icons/com.android.settings/manifest.xml"))
            val manifest = SystemIconFallbackManifest.decode(zip.getInputStream(
              zip.getEntry(SystemIconFallbackManifest.PATH)).use { it.readBytes() })
            assertEquals(style, manifest.style)
            assertEquals(setOf("com.android.settings"), manifest.names)
          }
        } finally { exported.archive.delete() }
      }
    } finally { directory.deleteRecursively() }
  }

  @Test fun colorOsConversionReallyIncludesNativeDefaultFallbacksAndRetainsItsRedrawnCamera() = runBlocking {
    assumePackages("com.android.thememanager", "com.android.camera")
    val repository = IconPackRepository(context)
    val pack = repository.listBuiltins().packs.single { it.builtinKey == "coloros-classic-art-on" }
    val targets = os.kei.hyper.home.data.iconPackTargets(context)
    assertTrue("HYOS native system apps have no Android launcher activity",
      IconPackComponent("com.android.thememanager") in targets)
    val baseline = IconPackExporter(context, IconPackLimits()).export(pack, targets, false, 192,
      maskPolicy = IconMaskPolicy.original()) {}
    val handoff = IconPackHandoffs.prepare(context, repository, IconPackPreviewRepository(context),
      pack, targets, IconPackAppearance.SYSTEM, false, SystemIconFallback.DEFAULT,
      iconMaskMode = IconMaskMode.OFF, applyCustomIcons = false)
    val inner = File.createTempFile("fallback-pair-", ".zip", context.cacheDir)
    try {
      ConvertedIconArchive.inspect(handoff.file, "CONVERTED_CLASSIC_ZIP", context.cacheDir)
      ZipFile(handoff.file).use { mtz ->
        mtz.getInputStream(mtz.getEntry("icons")).use { input ->
          inner.outputStream().use { input.copyTo(it) }
        }
      }
      ZipFile(inner).use { zip ->
        val manifest = SystemIconFallbackManifest.decode(zip.getInputStream(
          zip.getEntry(SystemIconFallbackManifest.PATH)).use { it.readBytes() })
        assertEquals(SystemIconFallback.DEFAULT, manifest.style)
        assertTrue("Real launcher inventory must include uncovered built-in apps", manifest.names.isNotEmpty())
        assertNotNull("Native system frontends must receive an explicit themed descriptor",
          zip.getEntry("fancy_icons/com.android.thememanager/manifest.xml"))
        assertFalse("ColorOS camera must retain its own redraw", "com.android.camera" in manifest.names)
        ZipFile(baseline.archive).use { old ->
          val name = "res/drawable-xxhdpi/com.android.camera.png"
          assertArrayEquals(old.getInputStream(old.getEntry(name)).use { it.readBytes() },
            zip.getInputStream(zip.getEntry(name)).use { it.readBytes() })
        }
      }
    } finally { baseline.archive.delete(); handoff.file.delete(); inner.delete() }
  }

  @Test fun signedDataInstalledDownloadUiUsesNativeSystemArtworkAndExportsWithoutWhitePlate() = runBlocking {
    val ui = IconPackComponent("com.android.providers.downloads.ui",
      "com.android.providers.downloads.ui.DownloadList")
    val host = IconPackComponent("com.android.providers.downloads")
    val pm = context.packageManager
    val info = runCatching {
      pm.getApplicationInfo(ui.packageName, android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
    }.getOrNull()
    assumeTrue("HyperOS Downloads UI package not installed", info != null)
    val resolvedInfo = requireNotNull(info)
    if (resolvedInfo.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or
        android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0) {
      assertEquals(android.content.pm.PackageManager.SIGNATURE_MATCH,
        pm.checkSignatures(ui.packageName, host.packageName))
      val renderer = SystemIconFallbackRenderer(context, SystemIconFallback.DEFAULT)
      assertTrue(renderer.isSystem(ui))
      assertFalse(renderer.isSystem(IconPackComponent(context.packageName)))
      val actual = requireNotNull(renderer.render(ui, 192) {})
      val expected = requireNotNull(renderer.render(host, 192) {})
      try {
        assertTrue("The split UI and service have identical native layered artwork on this fixture",
          actual.sameAs(expected))
      } finally { actual.recycle(); expected.recycle() }
    }
    val packs = IconPackRepository(context).listBuiltins().packs.filter { it.colorOsProfile != null }
    assertTrue(packs.isNotEmpty())
    val unclipped = SystemIconFallbackRenderer(context, SystemIconFallback.DEFAULT, clipOutput = false)
    for (pack in packs) for (dark in listOf(false, true)) {
      assertFalse("This target must exercise fallback", pack.entries.any { it.component?.packageName == ui.packageName })
      val expected = requireNotNull(unclipped.render(ui, 192, darkMode = dark) {})
      val result = IconPackExporter(context, IconPackLimits()).export(pack, listOf(ui), dark, 192,
        systemFallback = SystemIconFallback.DEFAULT, installedOnly = true,
        maskPolicy = IconMaskPolicy.original()) {}
      try {
        ZipFile(result.archive).use { zip ->
          val entry = requireNotNull(zip.getEntry("res/drawable-xxhdpi/${ui.packageName}.png"))
          val actual = zip.getInputStream(entry).use { requireNotNull(android.graphics.BitmapFactory.decodeStream(it)) }
          try {
            assertTrue("${pack.builtinKey}, dark=$dark must keep full native artwork",
              actual.sameAs(expected))
          } finally { actual.recycle() }
        }
        assertNotNull(result.exportedTargets.find { it.packageName == ui.packageName })
      } finally { result.archive.delete(); expected.recycle() }
    }
  }

  /** Read-only factory metadata and private exports; no active-theme changes. */
  private val pm = context.packageManager
  private val candidates = listOf(
    "com.miui.themestore", "com.miui.securitymanager", "com.miui.virtualsim",
    "com.mipay.wallet", "com.xiaomi.scanner", "com.miui.voiceassistProxy", "com.xiaomi.smarthome",
    "com.android.soundrecorder", "com.android.providers.downloads.ui", "com.miui.compass",
    "com.miui.notes", "com.miui.calculator", "com.miui.screenrecorder",
  )

  @Test fun factoryAppsRemainEligibleAfterMovingIntoDataWithoutPromotingOtherUserApps() {
    assumeTrue(File("/product/data-app").isDirectory)
    val renderer = SystemIconFallbackRenderer(context, SystemIconFallback.DEFAULT)
    val rows = JSONArray()
    for (name in candidates) {
      val info = try { pm.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0)) }
        catch (_: PackageManager.NameNotFoundException) { continue }
      if (info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) continue
      val start = SystemClock.elapsedRealtimeNanos()
      assertTrue(name, renderer.isSystem(IconPackComponent(name)))
      rows.put(JSONObject().put("package", name).put("source", info.sourceDir)
        .put("firstLookupMicros", (SystemClock.elapsedRealtimeNanos() - start) / 1000))
    }
    assertFalse(renderer.isSystem(IconPackComponent(context.packageName)))
    assumeTrue(rows.length() > 0)
    val start = SystemClock.elapsedRealtimeNanos()
    repeat(100) {
      for (index in 0 until rows.length()) {
        assertTrue(renderer.isSystem(IconPackComponent(rows.getJSONObject(index).getString("package"))))
      }
    }
    assertTrue((SystemClock.elapsedRealtimeNanos() - start) >= 0)
  }

  @Test fun allColorOsPacksKeepTheirMappingsAndUseFullNativeArtForMissingFactoryApps() = runBlocking {
    assumeTrue(File("/product/data-app").isDirectory)
    val packs = IconPackRepository(context).listBuiltins().packs.filter { it.colorOsProfile != null }
    assertTrue(packs.isNotEmpty())
    val targets = candidates.filter {
      try { pm.getApplicationInfo(it, PackageManager.ApplicationInfoFlags.of(0)); true }
        catch (_: PackageManager.NameNotFoundException) { false }
    }.map(::IconPackComponent)
    assumeTrue(targets.isNotEmpty())
    val renderer = SystemIconFallbackRenderer(context, SystemIconFallback.DEFAULT, clipOutput = false)
    for (pack in packs) for (dark in listOf(false, true)) {
      val result = IconPackExporter(context, IconPackLimits()).export(pack, targets, dark, 192,
        systemFallback = SystemIconFallback.DEFAULT, installedOnly = true,
        maskPolicy = IconMaskPolicy.original()) {}
      try {
        ZipFile(result.archive).use { zip ->
          for (target in targets) {
            val path = "res/drawable-xxhdpi/${target.packageName}.png"
            val entry = zip.getEntry(path)
            assertNotNull("${pack.builtinKey}, $target must remain covered", entry)
            if (pack.entries.any { it.component?.packageName == target.packageName }) {
              continue
            }
            val expected = requireNotNull(renderer.render(target, 192, darkMode = dark) {})
            val actual = zip.getInputStream(requireNotNull(entry)).use {
              requireNotNull(BitmapFactory.decodeStream(it))
            }
            try {
              assertTrue("${pack.builtinKey}, ${target.packageName}, dark=$dark", actual.sameAs(expected))
            } finally { expected.recycle(); actual.recycle() }
          }
        }
      } finally { result.archive.delete() }
    }
  }

  @Test fun clockAndCalendarKeepTheirDynamicOriginals() {
    val renderer = SystemIconFallbackRenderer(context, SystemIconFallback.DEFAULT)
    for (name in listOf("com.android.calendar", "com.android.deskclock")) {
      try { pm.getApplicationInfo(name, PackageManager.ApplicationInfoFlags.of(0)) }
        catch (_: PackageManager.NameNotFoundException) { continue }
      assertNull(name, renderer.render(IconPackComponent(name), 192) {})
    }
  }

  @Test fun onlySystemOrNativeFactoryAppsUseCrossOemArtworkAfterExactMappingFails() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val requiredHyperOs = listOf("com.miui.securitycenter", "com.android.thememanager", "com.xiaomi.market")
    org.junit.Assume.assumeTrue(
      "HyperOS system packages required",
      requiredHyperOs.all { runCatching { context.packageManager.getApplicationInfo(it, 0) }.isSuccess },
    )
    val manager = IconPackEntry("manager", component = IconPackComponent("com.oplus.phonemanager"),
      light = IconPackArtwork.Resource(IconDrawableName("phone_manager")))
    val themes = IconPackEntry("themes", component = IconPackComponent("com.heytap.themestore"),
      light = IconPackArtwork.Resource(IconDrawableName("theme_store")))
    val store = IconPackEntry("store", component = IconPackComponent("com.oppo.market"),
      light = IconPackArtwork.Resource(IconDrawableName("app_market")))
    val enabled = SystemAppNameMatcher(context, listOf(manager, themes, store), true)
    assertEquals(manager, enabled.match(IconPackComponent("com.miui.securitycenter")))
    assertEquals(themes, enabled.match(IconPackComponent("com.android.thememanager")))
    assertEquals(store, enabled.match(IconPackComponent("com.xiaomi.market")))
    assertNull(enabled.match(IconPackComponent(context.packageName)))
    assertNull(SystemAppNameMatcher(context, listOf(manager, themes, store), false)
      .match(IconPackComponent("com.miui.securitycenter")))
  }

  @Test fun optInNameMatchingIncludesNativeNonSystemPreloadsAndStillRejectsUserApps() {
    org.junit.Assume.assumeTrue(java.io.File("/product/data-app").isDirectory)
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val themeStore = IconPackEntry("theme", component = IconPackComponent("com.heytap.themestore"),
      light = IconPackArtwork.Resource(IconDrawableName("themestore")))
    val ownName = IconPackEntry("own", light = IconPackArtwork.Resource(IconDrawableName("keihome")))
    val target = IconPackComponent("com.miui.themestore")
    val matcher = SystemAppNameMatcher(context, listOf(themeStore, ownName), true)
    assertEquals(themeStore, matcher.match(target))
    assertNull(matcher.match(IconPackComponent(context.packageName)))
    assertNull(SystemAppNameMatcher(context, listOf(themeStore), false).match(target))
  }

  @Test fun installedArcticonsExposesSystemNameCandidates() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val info = runCatching { context.packageManager.getPackageInfo("com.donnnno.arcticons.daynight", 0) }.getOrNull()
    org.junit.Assume.assumeTrue("Install Arcticons DayNight to run real APK matcher test", info != null)
    val pack = requireNotNull(AndroidIconPackResources(context).index(requireNotNull(info)))
    val matcher = SystemAppNameMatcher(context, pack.entries, true)
    assertNotNull(matcher.match(IconPackComponent("com.miui.securitycenter")))
    assertNotNull(matcher.match(IconPackComponent("com.android.thememanager")))
    assertNotNull(matcher.match(IconPackComponent("com.xiaomi.market")))
    assertNull(matcher.match(IconPackComponent(context.packageName)))
  }

  @Test fun realPackExportPrefersNameMatchBeforeSelectedSystemFallback() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val resolvedInfo = runCatching {
      context.packageManager.getPackageInfo("com.donnnno.arcticons.daynight", 0)
    }.getOrNull()
    org.junit.Assume.assumeTrue("Install Arcticons DayNight to run real APK matcher test", resolvedInfo != null)
    val info = requireNotNull(resolvedInfo)
    val index = requireNotNull(AndroidIconPackResources(context).index(info))
    val target = IconPackComponent("com.android.thememanager")
    val pack = IconPackDescriptor("installed:${info.packageName}", index.displayName,
      IconPackFormat.INSTALLED_APK, IconPackSource.Installed(info.packageName, info.longVersionCode,
        info.lastUpdateTime, info.versionName),
      index.entries.filterNot { it.component?.packageName == target.packageName })
    val exporter = IconPackExporter(context, IconPackLimits())
    val matched = exporter.export(pack, listOf(target), false, 96,
      SystemIconFallback.DEFAULT, true) {}
    val fallback = exporter.export(pack, listOf(target), false, 96,
      SystemIconFallback.DEFAULT, false) {}
    try {
      assertEquals(listOf(target), matched.exportedTargets)
      assertEquals(listOf(target), fallback.exportedTargets)
      fun icon(archive: java.io.File) = ZipFile(archive).use { zip ->
        zip.getInputStream(requireNotNull(zip.getEntry("res/drawable-xxhdpi/${target.packageName}.png"))).readBytes()
      }
      assertFalse("Name matched art must differ from default system fallback",
        icon(matched.archive).contentEquals(icon(fallback.archive)))
    } finally {
      matched.archive.delete()
      fallback.archive.delete()
    }
  }
}
