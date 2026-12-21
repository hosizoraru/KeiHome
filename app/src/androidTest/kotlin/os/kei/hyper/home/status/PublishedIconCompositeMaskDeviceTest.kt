package os.kei.hyper.home.status

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeDayNightIcon
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.NativeWeatherLayerProgram
import os.kei.hyper.home.xposed.SurfaceIconSnapshotRenderer

@RunWith(AndroidJUnit4::class)
class PublishedIconCompositeMaskDeviceTest {
  private val flat = "res/drawable-xxhdpi/com.example.wallet.png"
  private fun config(mask: String = NativeAdaptiveIconMask.HYPER_OS4_PATH_DATA) =
    """<IconTransform><Config name="SupportLayerIcon" value="true"/>
      <Config name="ConfigIconMask" value="$mask"/></IconTransform>""".toByteArray()

  private fun png(
    size: Int = 64,
    height: Int = size,
    color: Int = Color.rgb(24, 38, 52),
  ): ByteArray {
    val bitmap = Bitmap.createBitmap(size, height, Bitmap.Config.ARGB_8888)
    return try {
      bitmap.eraseColor(color)
      ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    } finally { bitmap.recycle() }
  }

  private fun entries(vararg extra: Pair<String, ByteArray>) = linkedMapOf(
    NativeIconShapeConfig.PATH to config(), flat to png()).apply { putAll(extra) }

  private fun archive(
    files: Map<String, ByteArray>,
    prepare: (File) -> Unit = {},
    block: (File, File) -> Unit,
  ) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val root = File(context.cacheDir, "published-mask-${java.util.UUID.randomUUID()}").apply { mkdirs() }
    val source = File(root, "source.zip")
    val output = File(root, "published.zip")
    try {
      ZipOutputStream(source.outputStream()).use { zip ->
        for ((path, bytes) in files) {
          zip.putNextEntry(ZipEntry(path))
          zip.write(bytes)
          zip.closeEntry()
        }
      }
      prepare(source)
      val original = source.readBytes()
      try { block(source, output) }
      finally { assertArrayEquals("Source ZIP must remain byte-identical", original, source.readBytes()) }
    } finally { root.deleteRecursively() }
  }

  private fun read(file: File): Map<String, ByteArray> = ZipFile(file).use { zip ->
    zip.entries().asSequence().associate { entry ->
      entry.name to zip.getInputStream(entry).use { it.readBytes() }
    }
  }

  private fun pixels(png: ByteArray, block: (Bitmap) -> Unit) {
    val bitmap = requireNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
    try { block(bitmap) } finally { bitmap.recycle() }
  }

  private fun rounded(bytes: ByteArray) = pixels(bytes) {
    assertEquals(0, Color.alpha(it.getPixel(0, 0)))
    assertEquals(Color.rgb(24, 38, 52), it.getPixel(32, 32))
  }

  @Test fun caseDistinctApplicationResourcesKeepExactPathsAndAreMaskedIndependently() {
    val names = listOf(
      "appcloner" to "appcloneR",
      "com.sina.weibo" to "com.sina.weibO",
      "dsfile" to "DSfile",
      "com.VCB" to "com.vcb",
    ).flatMap { listOf(it.first, it.second) }
    val files = linkedMapOf(NativeIconShapeConfig.PATH to config())
    val colors = linkedMapOf<String, Int>()
    for ((index, name) in names.withIndex()) {
      val day = Color.rgb(32 + index * 24, 70, 110)
      val night = Color.rgb(170, 40 + index * 20, 90)
      files.putAll(NativeDayNightIcon.entries(name, png(color = day), png(color = night)))
      colors["res/drawable-xxhdpi/$name.png"] = day
      colors["fancy_icons/$name/day.png"] = day
      colors["fancy_icons/$name/night.png"] = night
    }
    // Case-sensitive file/directory ancestry is legal too, not just sibling filenames.
    files["metadata/DSfile"] = "retained file".toByteArray()
    files["metadata/dsfile/info.xml"] = "<Metadata/>".toByteArray()
    archive(files) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      val result = read(output)
      ZipFile(output).use { assertEquals(files.size, it.size()) }
      assertEquals("Every original path must retain its exact spelling", files.keys, result.keys)
      for ((name, bytes) in files) {
        val color = colors[name]
        if (color == null) {
          assertArrayEquals("XML and non-composites must retain their bytes: $name",
            bytes, result.getValue(name))
        } else pixels(result.getValue(name)) {
          assertEquals(name, 64, it.width)
          assertEquals(name, 64, it.height)
          for ((x, y) in listOf(0 to 0, 63 to 0, 0 to 63, 63 to 63))
            assertEquals("Each distinct image must be clipped: $name ($x,$y)",
              0, Color.alpha(it.getPixel(x, y)))
          assertEquals("Case-distinct images must not reuse each other's artwork: $name",
            color, it.getPixel(32, 32))
        }
      }
    }
  }

  @Test fun moreThan8192CompositesPublishWithinSharedEntryAndExpandedBudgets() {
    val count = 8193
    val colors = listOf(Color.rgb(32, 96, 160), Color.rgb(192, 80, 40))
    val images = colors.map { png(size = 16, color = it) }
    val files = linkedMapOf(NativeIconShapeConfig.PATH to config())
    repeat(count) { index ->
      files["res/drawable-xxhdpi/com.example.bulk$index.png"] = images[index % images.size]
    }
    archive(files) { source, output ->
      assertTrue("Composite count must use the shared entry budget",
        PublishedIconCompositeMask.write(source, output, true,
          limits = IconPackLimits(maxEntries = files.size)))
      ZipFile(output).use { zip ->
        assertEquals(count + 1, zip.size())
        assertEquals(files.keys, zip.entries().asSequence().map { it.name }.toSet())
        assertArrayEquals(files.getValue(NativeIconShapeConfig.PATH),
          zip.getInputStream(zip.getEntry(NativeIconShapeConfig.PATH)).use { it.readBytes() })
        repeat(count) { index ->
          val name = "res/drawable-xxhdpi/com.example.bulk$index.png"
          val image = zip.getInputStream(requireNotNull(zip.getEntry(name))).use { it.readBytes() }
          pixels(image) {
            assertEquals(name, 16, it.width)
            assertEquals(name, 16, it.height)
            assertEquals("Every candidate, including those above 8192, must be clipped: $name",
              0, Color.alpha(it.getPixel(0, 0)))
            assertEquals(name, colors[index % colors.size], it.getPixel(8, 8))
          }
        }
      }
      val expanded = files.values.sumOf { it.size.toLong() }
      for ((name, limits) in listOf(
        "entry-limit" to IconPackLimits(maxEntries = files.size - 1),
        "expanded-limit" to IconPackLimits(maxExpandedBytes = expanded - 1),
      )) {
        val rejected = File(output.parentFile, "$name.zip")
        val failure = assertThrows(Exception::class.java) {
          PublishedIconCompositeMask.write(source, rejected, true, limits = limits)
        }
        assertTrue("$name must reject because of archive validation, not an unrelated failure",
          failure is IllegalArgumentException || failure is IconPackException)
        assertFalse("$name must not leave partial output", rejected.exists())
      }
    }
  }

  @Test fun exactDuplicateResourceNamesStillRejectWithoutLeavingOutput() {
    val other = flat.replace("wallet", "wallex")
    archive(entries(other to png(color = Color.RED)), prepare = { source ->
      // ZipOutputStream refuses duplicates; rename both ZIP headers before admission.
      val original = other.toByteArray(Charsets.UTF_8)
      val replacement = flat.toByteArray(Charsets.UTF_8)
      assertEquals(original.size, replacement.size)
      val bytes = source.readBytes()
      var renamed = 0
      for (offset in 0..bytes.size - original.size) {
        if (original.indices.all { bytes[offset + it] == original[it] }) {
          replacement.copyInto(bytes, offset)
          renamed++
        }
      }
      assertEquals("The local and central headers must both carry the exact duplicate", 2, renamed)
      source.writeBytes(bytes)
    }) { source, output ->
      val failure = assertThrows(Exception::class.java) {
        PublishedIconCompositeMask.write(source, output, true)
      }
      assertTrue(failure is IllegalArgumentException || failure is IconPackException ||
        failure is java.util.zip.ZipException)
      assertFalse(output.exists())
    }
  }

  @Test fun exactFileDirectoryCollisionsStillRejectInEitherEntryOrder() {
    val file = "metadata/resource" to "file".toByteArray()
    val child = "metadata/resource/child.xml" to "<Child/>".toByteArray()
    val directory = "metadata/resource/" to byteArrayOf()
    for (collision in listOf(listOf(file, child), listOf(child, file),
        listOf(file, directory), listOf(directory, file))) {
      archive(entries(*collision.toTypedArray())) { source, output ->
        val failure = assertThrows(Exception::class.java) {
          PublishedIconCompositeMask.write(source, output, true)
        }
        assertTrue(failure is IllegalArgumentException || failure is IconPackException ||
          failure is java.util.zip.ZipException)
        assertFalse("Exact file/directory collisions must not leave output", output.exists())
      }
    }
  }

  @Test fun flatAliasesAndClosedDayNightCompositesAreMaskedWithoutChangingXmlOrLayers() {
    val files = entries().apply {
      putAll(NativeDayNightIcon.entries("com.example.wallet", png(), png(), legacyExpanded = true))
      put("nightmode/res/drawable-xxhdpi/com.example.wallet#com.example.Wallet.png", png())
      put("res/drawable-xxhdpi/com.example.wallet/0.png", png())
      put("fancy_icons/com.example.unknown/manifest.xml",
        """<Icon width="64"><Image src="day.png"/></Icon>""".toByteArray())
      put("fancy_icons/com.example.unknown/day.png", png())
    }
    val original = png()
    val alreadyMasked = requireNotNull(BitmapFactory.decodeByteArray(original, 0, original.size))
    try {
      val clipped = IconMaskPolicy.clip(alreadyMasked,
        requireNotNull(NativeAdaptiveIconMask.fromPathData("fixture", NativeAdaptiveIconMask.HYPER_OS4_PATH_DATA)))
      try {
        files["res/drawable-xhdpi/com.example.rounded.png"] = ByteArrayOutputStream().also {
          assertTrue(clipped.compress(Bitmap.CompressFormat.PNG, 100, it))
        }.toByteArray()
      } finally { clipped.recycle() }
    } finally { alreadyMasked.recycle() }
    archive(files) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      val result = read(output)
      assertEquals(files.keys, result.keys)
      for ((name, bytes) in files) {
        if (name == flat || name.startsWith("nightmode/res/") ||
          name in setOf("fancy_icons/com.example.wallet/day.png", "fancy_icons/com.example.wallet/night.png"))
          rounded(result.getValue(name))
        else assertArrayEquals(name, bytes, result.getValue(name))
      }
    }
    for (size in listOf(351, 512)) archive(entries(flat to png(size))) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      pixels(read(output).getValue(flat)) {
        assertEquals(size, it.width)
        assertEquals(0, Color.alpha(it.getPixel(0, 0)))
        assertEquals(Color.rgb(24, 38, 52), it.getPixel(size / 2, size / 2))
      }
    }
    for ((format, mime) in listOf(Bitmap.CompressFormat.JPEG to "image/jpeg",
        Bitmap.CompressFormat.WEBP_LOSSLESS to "image/webp")) {
      val decoded = requireNotNull(BitmapFactory.decodeByteArray(original, 0, original.size))
      val retained = try {
        ByteArrayOutputStream().also { assertTrue(decoded.compress(format, 100, it)) }.toByteArray()
      } finally { decoded.recycle() }
      val inputType = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(retained, 0, retained.size, inputType)
      assertEquals(mime, inputType.outMimeType)
      for (needsClip in listOf(true, false)) {
        val policy = if (needsClip) config() else config("M0 0H100V100H0Z")
        archive(entries(flat to retained, NativeIconShapeConfig.PATH to policy)) { source, output ->
          assertTrue(PublishedIconCompositeMask.write(source, output, true))
          val published = read(output).getValue(flat)
          if (needsClip) {
            val outputType = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(published, 0, published.size, outputType)
            assertEquals("Clipped $mime must publish PNG", "image/png", outputType.outMimeType)
            pixels(retained) { before ->
              pixels(published) { after ->
                assertEquals(0, Color.alpha(after.getPixel(0, 0)))
                assertEquals(before.getPixel(32, 32), after.getPixel(32, 32))
              }
            }
          } else assertArrayEquals("Already conforming $mime must retain its bytes", retained, published)
        }
      }
    }
  }

  @Test fun usesActualAuthoredCustomMaskInsteadOfStockCornersAndPreservesItsXml() {
    val custom = "M0 0H100V30H30V100H0Z"
    val files = entries(NativeIconShapeConfig.PATH to config(custom))
    archive(files) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      val result = read(output)
      assertArrayEquals(files.getValue(NativeIconShapeConfig.PATH), result.getValue(NativeIconShapeConfig.PATH))
      pixels(result.getValue(flat)) {
        assertEquals(255, Color.alpha(it.getPixel(8, 48)))
        assertEquals(255, Color.alpha(it.getPixel(48, 8)))
        assertEquals(0, Color.alpha(it.getPixel(32, 32)))
        assertEquals(0, Color.alpha(it.getPixel(48, 48)))
      }
    }
  }

  @Test fun recognizedOriginalAndGeneratedWeatherRootCompositesAreMaskedButDynamicClosureIsExact() {
    val original = weather()
    val paths = weatherImages.mapTo(linkedSetOf()) { "1/fancy/$it" }
    val switched = requireNotNull(NativeWeatherLayerProgram.darkVariant(original, "1/fancy/", paths))
    val files = entries()
    for ((prefix, program) in listOf("" to switched, "nightmode/" to original)) {
      val root = "${prefix}layer_animating_icons/com.miui.weather2/"
      files[root + "config.xml"] = layers()
      files[root + "quiet/quietImage.png"] = png()
      files[root + "0/quiet/quietImage.png"] = png()
      files[root + "1/fancy/manifest.xml"] = program
      for (name in weatherImages) {
        files[root + "1/fancy/$name"] = png()
        if (prefix.isEmpty()) files[root + "1/fancy/keihome_night/$name"] = png()
      }
    }
    archive(files) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      val result = read(output)
      for ((name, bytes) in files) {
        if (name == flat || name in setOf(
            "layer_animating_icons/com.miui.weather2/quiet/quietImage.png",
            "nightmode/layer_animating_icons/com.miui.weather2/quiet/quietImage.png"))
          rounded(result.getValue(name))
        else assertArrayEquals("Dynamic resource changed: $name", bytes, result.getValue(name))
      }
    }
  }

  @Test fun unprovedWeatherAndArbitraryGroupQuietRemainByteIdentical() {
    val root = "layer_animating_icons/com.miui.weather2/"
    val files = entries(
      root + "config.xml" to layers(),
      root + "quiet/quietImage.png" to png(),
      root + "0/quiet/quietImage.png" to png(),
      root + "1/fancy/manifest.xml" to weather().toString(Charsets.UTF_8)
        .replace("content://weather/", "content://unknown/").toByteArray(),
      "layer_animating_icons/com.example.dynamic/quiet/quietImage.png" to png())
    for (name in weatherImages) files[root + "1/fancy/$name"] = png()
    archive(files) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      val result = read(output)
      for ((name, bytes) in files) if (name != flat)
        assertArrayEquals(name, bytes, result.getValue(name))
    }
  }

  @Test fun weatherSnapshotUsesAuthoredLayersAndSignedTemperatureBeforeMasking() {
    val name = "com.miui.weather2"
    val root = "layer_animating_icons/$name/"
    val fancy = root + "1/fancy/"
    val paths = weatherImages.mapTo(linkedSetOf()) { fancy + it }
    val switched = requireNotNull(NativeWeatherLayerProgram.darkVariant(weather(), fancy, paths))
    val files = entries(
      root + "config.xml" to layers(),
      root + "quiet/quietImage.png" to png(color = Color.YELLOW),
      root + "0/quiet/quietImage.png" to png(351, color = Color.BLUE),
      fancy + "manifest.xml" to switched,
    )
    for (path in paths) {
      val image = path.removePrefix(fancy)
      val day = if (image == "bg.png") png(351, color = Color.TRANSPARENT)
        else png(30, 42, Color.WHITE)
      val night = if (image == "bg.png") png(351, color = Color.MAGENTA)
        else png(30, 42, Color.CYAN)
      files[path] = day
      files[fancy + NativeWeatherLayerProgram.NIGHT_DIRECTORY + image] = night
    }
    archive(files) { source, _ ->
      ZipFile(source).use { zip ->
        for (dark in listOf(false, true)) {
          var queries = 0
          var dynamic = false
          fun render(temperature: Int?) = requireNotNull(SurfaceIconSnapshotRenderer.render(
            zip, name, dark, Locale.US, 0L,
            weatherTemperature = { global -> assertFalse(global); queries++; temperature },
            onDynamic = { dynamic = true },
          ))
          val background = if (dark) Color.MAGENTA else Color.BLUE
          val glyph = if (dark) Color.CYAN else Color.WHITE
          val plain = render(null)
          val current = render(-9)
          try {
            assertEquals(2, queries)
            assertTrue(dynamic)
            assertEquals(background, plain.getPixel(96, 96))
            assertEquals(background, current.getPixel(96, 96))
            assertEquals(Color.TRANSPARENT, current.getPixel(0, 0))
            assertEquals(background, plain.getPixel(45, 21))
            assertEquals(glyph, current.getPixel(45, 21))
            assertEquals(glyph, current.getPixel(70, 21))
            assertEquals(glyph, current.getPixel(95, 21))
          } finally {
            plain.recycle()
            current.recycle()
          }
        }
      }
    }
  }

  @Test fun mixedLayerPackKeepsAuthoredLayersAndClipsCompletedArtwork() {
    val base = "res/drawable-xxhdpi/com.example.layers/"
    val files = entries("res/drawable-xxhdpi/icon_mask.png" to png(),
      base + "0.png" to png(), base + "1.png" to png(color = Color.TRANSPARENT))
    archive(files) { source, output ->
      ZipFile(source).use { zip ->
        val shape = NativeIconShapeConfig.source(zip)
        assertFalse(shape.legacy)
        for (policy in listOf(IconMaskPolicy(true), IconMaskPolicy.original())) {
          assertEquals(NativeAdaptiveIconMask.HYPER_OS4_PATH_DATA,
            policy.resolve(shape.bytes, shape.legacy)?.pathData)
        }
      }
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      val result = read(output)
      rounded(result.getValue(flat))
      for ((name, bytes) in files) if (name != flat) assertArrayEquals(bytes, result.getValue(name))
    }
  }

  @Test fun disabledLegacyMissingAndAuthoredNonFullPoliciesDoNotPublishRewrittenOutput() {
    val variants = listOf(
      entries() to false,
      entries("icon_mask.png" to png()) to true,
      entries(NativeIconShapeConfig.PATH to
        config().toString(Charsets.UTF_8).replace("value=\"true\"", "value=\"false\"").toByteArray()) to true,
      linkedMapOf(flat to png()) to true)
    for ((files, enabled) in variants) archive(files) { source, output ->
      assertFalse(PublishedIconCompositeMask.write(source, output, enabled))
      assertFalse(output.exists())
    }
  }

  @Test fun unsupportedImagesPassThroughButUnsafePathsLimitsAndCancellationRejectOwnedOutput() {
    val gif = java.util.Base64.getDecoder()
      .decode("R0lGODlhAQABAIAAAAAAAP///yH5BAEAAAAALAAAAAABAAEAAAIBRAA7")
    for (retained in listOf(png(1025), png(64, 48), gif)) archive(entries(flat to retained)) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      assertArrayEquals("Unsupported image must retain its original bytes", retained, read(output).getValue(flat))
    }
    val oversized = ByteArray(4 * 1024 * 1024 + 1).also { java.util.Random(0).nextBytes(it) }
    archive(entries(flat to oversized)) { source, output ->
      assertTrue(PublishedIconCompositeMask.write(source, output, true))
      assertArrayEquals("An admitted oversized asset must be streamed without decoding",
        read(source).getValue(flat), read(output).getValue(flat))
    }
    archive(entries("../escape.png" to png())) { source, output ->
      val failure = assertThrows(Exception::class.java) {
        PublishedIconCompositeMask.write(source, output, true)
      }
      assertTrue(failure is IllegalArgumentException || failure is java.util.zip.ZipException)
      assertFalse(output.exists())
    }
    archive(entries()) { source, output ->
      assertThrows(IllegalArgumentException::class.java) {
        PublishedIconCompositeMask.write(source, output, true, limits = IconPackLimits(maxEntries = 1))
      }
      assertFalse(output.exists())
      val cancellation = CancellationException("fixture cancellation")
      val failure = assertThrows(CancellationException::class.java) {
        PublishedIconCompositeMask.write(source, output, true, check = {
          if (output.exists()) throw cancellation
        })
      }
      assertSame(cancellation, failure)
      assertFalse(output.exists())
      output.writeText("unrelated output")
      assertThrows(IllegalArgumentException::class.java) {
        PublishedIconCompositeMask.write(source, output, true)
      }
      assertEquals("unrelated output", output.readText())
    }
  }

  private fun layers() = """<Config><Variables>
    <Variable name="layer0" value="0"/><Variable name="layer1" value="1"/>
    <Variable name="layer_only_quiet0" value="true"/><Variable name="layer_only_fancy1" value="true"/>
    </Variables></Config>""".toByteArray()

  private val weatherImages = listOf("bg.png") + (0..9).map { "num_$it.png" } +
    listOf("num_-.png", "num_\u00b0.png")

  private fun weather() = """<Icon version="1" width="351" height="351" frameRate="0" useVariableUpdater="DateTime.Minute" screenWidth="1080">
    <VariableBinders><ContentProviderBinder name="weather_provider" uri="content://weather/actualWeatherData/4" columns="temperature" countName="hasweather">
      <Variable name="temperature" type="int" column="temperature"/>
      <Trigger><VariableCommand name="success_time" type="number" expression="#time_sys"/></Trigger>
    </ContentProviderBinder></VariableBinders>
    <ExternalCommands><Trigger action="init,resume">
      <VariableCommand name="update_weather_time" type="number" expression="#time_sys"/>
      <MultiCommand condition="(#time_sys - #success_time) } 600000">
        <BinderCommand name="weather_provider" command="refresh" delay="550" delayCondition="(#time_sys - #update_weather_time) } 500"/>
      </MultiCommand>
    </Trigger></ExternalCommands>
    <Image x="351 / 2" y="351 / 2" align="center" alignV="center" src="bg.png"/>
    <Group visibility="#hasweather"><ImageChars x="351 / 2 - 84" y="351 / 2 - 102" src="num.png" string="#temperature + '&#176;'"/></Group>
    </Icon>""".toByteArray()
}
