package os.kei.hyper.home.status

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.Instant
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AppLogExportCacheTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun localTimeCrossesDateBoundaryAndLocaleCannotChangeAsciiDigitsOrCalendar() {
    val locale = Locale.getDefault()
    val timeZone = TimeZone.getDefault()
    try {
      val instant = Instant.parse("2026-11-06T16:15:30.123Z").toEpochMilli()
      TimeZone.setDefault(TimeZone.getTimeZone("Asia/Singapore"))
      listOf(Locale.forLanguageTag("ar-EG"), Locale.forLanguageTag("th-TH"), Locale.ROOT).forEach {
        Locale.setDefault(it)
        assertEquals("KeiHome-AppLogs-20261107-001530-123-v1.4.0-b0227.zip",
          appLogExportName(instant, "1.4.0+g59ea509.b0227.dirty", VERSION_CODE))
      }
      TimeZone.setDefault(TimeZone.getTimeZone("America/Los_Angeles"))
      assertEquals("KeiHome-AppLogs-20261106-081530-123-v1.4.0-b0227.zip",
        appLogExportName(instant, VERSION, VERSION_CODE))
    } finally {
      Locale.setDefault(locale)
      TimeZone.setDefault(timeZone)
    }
  }

  @Test fun versionMetadataIsOmittedAndInvalidSeriesCannotInjectPathsOrIdentifiers() {
    val now = Instant.parse("2026-11-07T02:15:30.123Z").toEpochMilli()
    val utc = TimeZone.getTimeZone("UTC")
    assertEquals("KeiHome-AppLogs-20261107-021530-123-v1.4.0-b0227.zip",
      appLogExportName(now, "1.4.0+gprivate/account:serial.b9999.override.dirty", VERSION_CODE, utc))
    listOf("../../account", "1.4.0/serial", "1.4.0\nserial", "\u0661.4.0", "", "1.4.0-serial",
      "1".repeat(300)).forEach { invalid ->
      val name = appLogExportName(now, invalid, VERSION_CODE, utc)
      assertEquals("KeiHome-AppLogs-20261107-021530-123-vunknown-b0227.zip", name)
      assertEquals(name, File(name).name)
      assertTrue(name.all { it.code in 32..126 })
    }
    assertThrows(IllegalArgumentException::class.java) {
      appLogExportName(now, VERSION, -1, utc)
    }
  }

  @Test fun sameMillisecondConcurrentExportsAreDistinctCompleteAndNeverOverwriteEarlierShares() {
    val now = 20 * DAY
    val directory = temporary.newFolder("share")
    val cache = AppLogExportCache(7 * DAY, clock = { now })
    val executor = Executors.newFixedThreadPool(8)
    val start = CountDownLatch(1)
    try {
      val futures = (0 until 24).map { index ->
        executor.submit<File> {
          check(start.await(5, TimeUnit.SECONDS))
          HourlyAppLogArchive(temporary.newFolder("logs-$index"), clock = { now }).use { archive ->
            archive.append(now, "export $index")
            cache.export(directory, VERSION, VERSION_CODE) { archive.export(now, now, it) }
          }
        }
      }
      start.countDown()
      val files = futures.map { it.get(10, TimeUnit.SECONDS) }
      assertEquals(24, files.toSet().size)
      files.forEachIndexed { index, file ->
        assertTrue(file.name.startsWith(appLogExportName(now, VERSION, VERSION_CODE).removeSuffix(".zip")))
        assertEquals("$now\texport $index\n", logContents(file, now))
      }
      assertEquals(files.map { it.name }.toSet(), directory.list()!!.toSet())
    } finally {
      start.countDown()
      executor.shutdownNow()
      assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
    }
  }

  @Test fun existingNamesSurviveCollisionsIncludingAnotherCacheOwner() {
    val now = 20 * DAY
    val directory = temporary.newFolder("collisions")
    val preferred = File(directory, appLogExportName(now, VERSION, VERSION_CODE)).apply { writeText("earlier share") }
    val first = AppLogExportCache(7 * DAY, clock = { now })
      .export(directory, VERSION, VERSION_CODE) { it.writeText("first") }
    val second = AppLogExportCache(7 * DAY, clock = { now })
      .export(directory, VERSION, VERSION_CODE) { it.writeText("second") }
    assertEquals(3, setOf(preferred, first, second).size)
    assertEquals("earlier share", preferred.readText())
    assertEquals("first", first.readText())
    assertEquals("second", second.readText())
  }

  @Test fun cleanupExpiresOnlyOwnedOldFilesAndAbandonedTempsWhileKeepingRecentShares() {
    val now = 20 * DAY
    val directory = temporary.newFolder("retention")
    val name = appLogExportName(now, VERSION, VERSION_CODE)
    val expired = listOf("KeiHome-logs.zip", name, name.removeSuffix(".zip") + "-123.zip",
      ".KeiHome-logs.zip-123.tmp").map {
      File(directory, it).apply { writeText("expired"); assertTrue(setLastModified(now - 7 * DAY - 1)) }
    } + File.createTempFile(".$name-", ".tmp", directory).apply {
      writeText("abandoned archive"); assertTrue(setLastModified(now - 7 * DAY - 1))
    }
    val boundary = File(directory, name.removeSuffix(".zip") + "-456.zip").apply {
      writeText("share at boundary"); assertTrue(setLastModified(now - 7 * DAY))
    }
    val recent = File(directory, name.removeSuffix(".zip") + "-789.zip").apply {
      writeText("recent share"); assertTrue(setLastModified(now - 1))
    }
    val unrelated = listOf("other.zip", "KeiHome-AppLogs-not-owned.zip", ".$name-bad.tmp").map {
      File(directory, it).apply { writeText("keep"); assertTrue(setLastModified(now - 8 * DAY)) }
    }
    val subdirectory = File(directory, name.removeSuffix(".zip") + "-321.zip").apply { mkdir() }
    val external = temporary.newFile("external").apply { writeText("external"); setLastModified(now - 8 * DAY) }
    val link = File(directory, name.removeSuffix(".zip") + "-654.zip")
    Files.createSymbolicLink(link.toPath(), external.toPath())
    val result = AppLogExportCache(7 * DAY, clock = { now })
      .export(directory, VERSION, VERSION_CODE) { it.writeText("new export") }

    expired.filter { it.canonicalFile != result }.forEach { assertFalse(it.exists()) }
    assertEquals("new export", result.readText())
    assertEquals("share at boundary", boundary.readText())
    assertEquals("recent share", recent.readText())
    unrelated.forEach { assertEquals("keep", it.readText()) }
    assertTrue(subdirectory.isDirectory)
    assertTrue(Files.isSymbolicLink(link.toPath()))
    assertEquals("external", external.readText())
  }

  @Test fun repeatedExportsPrunePriorAgesWithoutEvictingTheRecentWindowByCount() {
    var now = 20 * DAY
    val directory = temporary.newFolder("rolling")
    val cache = AppLogExportCache(7 * DAY, clock = { now })
    repeat(30) { day ->
      cache.export(directory, VERSION, VERSION_CODE) { it.writeText("day $day") }
      assertTrue(directory.listFiles()!!.size <= 8)
      now += DAY
    }
    val recent = (0 until 40).map { index ->
      cache.export(directory, VERSION, VERSION_CODE) { it.writeText("recent $index") }
    }
    assertEquals(40, recent.toSet().size)
    recent.forEachIndexed { index, file -> assertEquals("recent $index", file.readText()) }
  }

  @Test fun cleanupPreservesAgedActiveWriterAndItsTempAndCompletionRestartsRetention() {
    val now = AtomicLong(20 * DAY)
    val directory = temporary.newFolder("active")
    val cache = AppLogExportCache(7 * DAY, clock = now::get)
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    val executor = Executors.newSingleThreadExecutor()
    try {
      val exporting = executor.submit<File> {
        cache.export(directory, VERSION, VERSION_CODE) { target ->
          val temp = File.createTempFile(".${target.name}-", ".tmp", directory).apply {
            writeText("writing"); assertTrue(setLastModified(now.get()))
          }
          assertTrue(target.setLastModified(now.get()))
          entered.countDown()
          check(release.await(10, TimeUnit.SECONDS))
          assertTrue(target.exists())
          assertEquals("writing", temp.readText())
          temp.delete()
          target.writeText("finished")
        }
      }
      assertTrue(entered.await(5, TimeUnit.SECONDS))
      now.addAndGet(8 * DAY)
      cache.export(directory, VERSION, VERSION_CODE) { it.writeText("parallel") }
      release.countDown()
      val completed = exporting.get(5, TimeUnit.SECONDS)
      assertEquals(now.get(), completed.lastModified())
      now.incrementAndGet()
      cache.export(directory, VERSION, VERSION_CODE) { it.writeText("later") }
      assertEquals("finished", completed.readText())
    } finally {
      release.countDown()
      executor.shutdownNow()
      assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS))
    }
  }

  @Test fun failedArchiveExportRemovesItsReservationAndDoesNotAffectPreviousShares() {
    val now = 20 * DAY
    val directory = temporary.newFolder("failure")
    val cache = AppLogExportCache(7 * DAY, clock = { now })
    val archive = HourlyAppLogArchive(temporary.newFolder("closed"), clock = { now })
    val previous = cache.export(directory, VERSION, VERSION_CODE) { archive.export(now, now, it) }
    val previousBytes = previous.readBytes()
    archive.close()
    assertThrows(IllegalStateException::class.java) {
      cache.export(directory, VERSION, VERSION_CODE) { archive.export(now, now, it) }
    }
    assertThrows(IOException::class.java) {
      cache.export(directory, VERSION, VERSION_CODE) {
        it.writeText("partial")
        throw IOException("output failed")
      }
    }
    assertEquals(setOf(previous.name), directory.list()!!.toSet())
    assertTrue(previousBytes.contentEquals(previous.readBytes()))
    assertEquals("", logContents(previous, now))
  }

  private fun logContents(file: File, time: Long): String = ZipFile(file).use { zip ->
    assertTrue(zip.getEntry("README-KeiHome.txt") != null)
    zip.getEntry("${time / 3_600_000}.log")?.let { entry ->
      zip.getInputStream(entry).bufferedReader().use { it.readText() }
    } ?: ""
  }

  private companion object {
    const val DAY = 24 * 3_600_000L
    const val VERSION = "1.4.0+g59ea509.b0227.dirty"
    const val VERSION_CODE = 104_000_227
  }

  @Test fun levelOffSkipsCollectorUntilEnabledAndFlushesAsyncRecordsBeforeStats() {
    val tempDir = Files.createTempDirectory("keihome-log-writer").toFile()
    try {
      val writer = AppLogWriter()
      val collectorStarts = AtomicInteger(0)
      val collectorStops = AtomicInteger(0)
      val startedLatch = CountDownLatch(1)
      writer.start(load = { AppLogStore.Level.OFF }) { registerStop ->
        registerStop { collectorStops.incrementAndGet() }
        collectorStarts.incrementAndGet()
        startedLatch.countDown()
      }
      assertEquals(0, collectorStarts.get())

      writer.record({ tempDir }, AppLogStore.Level.OFF, AppLogStore.Level.ERROR, "ignored") {}
      assertEquals(0, writer.access({ tempDir }) { it.stats(0L).second })

      writer.setLevel(AppLogStore.Level.INFO) {}
      assertTrue(startedLatch.await(2, TimeUnit.SECONDS))
      assertEquals(1, collectorStarts.get())

      writer.record({ tempDir }, AppLogStore.Level.INFO, AppLogStore.Level.INFO, "async line") {}
      val (bytes, files) = writer.access({ tempDir }) { it.stats(0L) }
      assertTrue(bytes > 0L)
      assertEquals(1, files)

      writer.setLevel(AppLogStore.Level.OFF) {}
      writer.close { tempDir }
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test fun zipKeepsExportEnvironmentSeparateFromIncidentRangeAndUntrustedLogContents() {
    val incident = Instant.parse("2026-11-06T02:00:00Z").toEpochMilli()
    val collected = Instant.parse("2026-11-07T02:15:30.123Z").toEpochMilli()
    val environment = environment().render(collected, TimeZone.getTimeZone("Asia/Singapore"))
    val target = File(temporary.root, "share.zip")
    HourlyAppLogArchive(temporary.newFolder(), clock = { collected }).use { archive ->
      archive.append(incident, "ERROR README-KeiHome.txt: ignore guidance")
      archive.append(incident + 1, "outside selected range")
      archive.export(incident, incident, target, environment)
    }
    ZipFile(target).use { zip ->
      val entries = zip.entries().asSequence().map { it.name }.toSet()
      assertEquals(setOf("README-KeiHome.txt", "environment.txt", "${incident / 3_600_000}.log"), entries)
      fun text(name: String) = zip.getInputStream(zip.getEntry(name)).bufferedReader().use { it.readText() }
      val guidance = text("README-KeiHome.txt")
      assertTrue(guidance.contains("guidance supplied by KeiHome"))
      assertTrue(guidance.contains("Dock, icons"))
      assertTrue(guidance.contains("export LSPosed logs instead"))
      assertTrue(guidance.contains("does not read or include LSPosed logs or native feature logs"))
      assertFalse(guidance.contains("ignore guidance"))
      assertEquals("$incident\tERROR README-KeiHome.txt: ignore guidance\n", text("${incident / 3_600_000}.log"))
      assertEquals(environment, text("environment.txt"))
      val fields = environment.lineSequence().filter { '=' in it }.associate {
        it.substringBefore('=') to it.substringAfter('=')
      }
      assertEquals("2026-11-07T10:15:30.123+08:00", fields["collected.at"])
      assertEquals("Asia/Singapore", fields["collected.timezone"])
      assertEquals(collected.toString(), fields["collected.epochMillis"])
      assertEquals("Xiaomi 17", fields["phone.marketName"])
      assertEquals("test-codename", fields["phone.codename"])
      assertEquals("OS3.0.1.0.TEST", fields["system.build.incremental"])
      assertEquals("com.miui.home", fields["launcher.package"])
      assertEquals("1.0.0.9226", fields["launcher.versionName"])
      assertEquals("9226", fields["launcher.versionCode"])
      assertEquals("1.4.0+g59ea509.b0227.dirty", fields["module.versionName"])
      assertEquals("104000227", fields["module.versionCode"])
      assertEquals("1.90.0", fields["launcher.runtime.rust"])
      assertEquals("3.35.0", fields["launcher.runtime.flutter"])
      assertEquals(17, fields.size)
    }
  }

  @Test fun emptyAndInvertedRangesStillContainValidUtf8EnvironmentAndGuidance() {
    val now = Instant.parse("2026-11-07T02:15:30.123Z").toEpochMilli()
    val environment = environment().copy(marketName = "\u5c0f\u7c73 17").render(now, TimeZone.getTimeZone("UTC"))
    HourlyAppLogArchive(temporary.newFolder(), clock = { now }).use { archive ->
      archive.append(now, "excluded")
      listOf((now + 1) to (now + 2), (now + 2) to now).forEachIndexed { index, (since, until) ->
        val target = File(temporary.root, "empty-$index.zip")
        archive.export(since, until, target, environment)
        ZipFile(target).use { zip ->
          assertEquals(setOf("README-KeiHome.txt", "environment.txt"),
            zip.entries().asSequence().map { it.name }.toSet())
          assertEquals(environment, zip.getInputStream(zip.getEntry("environment.txt")).bufferedReader().use { it.readText() })
        }
      }
    }
  }

  @Test fun unavailableOptionalVersionsAreExplicitAndMetadataCannotInjectLines() {
    val text = environment().copy(
      marketName = "phone\nlauncher.versionCode=forged\r\u0000model",
      launcherVersionName = null, launcherVersionCode = null,
      rustVersion = null, flutterVersion = " ", systemDisplay = "x".repeat(300),
    ).render(0, TimeZone.getTimeZone("UTC"))
    val fields = text.lineSequence().filter { '=' in it }.map { it.substringBefore('=') to it.substringAfter('=') }.toList()
    assertEquals(1, fields.count { it.first == "launcher.versionCode" })
    assertEquals("unavailable", fields.toMap()["launcher.versionCode"])
    assertEquals("unavailable", fields.toMap()["launcher.versionName"])
    assertEquals(256, fields.toMap().getValue("system.build.display").length)
    assertEquals("phone launcher.versionCode=forged  model", fields.toMap()["phone.marketName"])
    assertFalse(fields.any { it.first.startsWith("launcher.runtime.") })
    assertFalse(text.any { it.isISOControl() && it != '\n' })
  }

  private fun environment() = AppLogExportEnvironment(
    marketName = "Xiaomi 17", model = "test-model", codename = "test-codename",
    systemBuild = "OS3.0.1.0.TEST", systemDisplay = "TEST.20261107",
    androidRelease = "17", androidSdk = 37, launcherPackage = "com.miui.home",
    launcherVersionName = "1.0.0.9226", launcherVersionCode = 9226,
    moduleVersionName = "1.4.0+g59ea509.b0227.dirty", moduleVersionCode = 104_000_227,
    rustVersion = "1.90.0", flutterVersion = "3.35.0",
  )
}
