package os.kei.hyper.home.iconpack

import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChannelZipArchiveTest {
  @Rule @JvmField val temp = TemporaryFolder()

  private fun createSampleZip(file: File, entries: Map<String, Pair<ByteArray, Boolean>>) {
    ZipOutputStream(FileOutputStream(file)).use { zip ->
      for ((name, spec) in entries) {
        val (bytes, stored) = spec
        val entry = ZipEntry(name).apply {
          time = 0
          if (stored) {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = size
            crc = CRC32().apply { update(bytes) }.value
          }
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
      }
    }
  }

  @Test fun readsStoredAndDeflatedEntriesAndIndexesFancyNightDirs() {
    val zipFile = temp.newFile("sample.zip")
    val storedBytes = ByteArray(16 * 1024) { (it * 31).toByte() }
    val deflatedBytes = "<?xml version=\"1.0\"?><Icon>hello world repeated repeated repeated</Icon>".repeat(50).toByteArray()
    createSampleZip(
      zipFile,
      mapOf(
        "fancy_icons/com.app.a/day.png" to (storedBytes to true),
        "fancy_icons/com.app.a/manifest.xml" to (deflatedBytes to false),
        "fancy_icons/com.app.b/nightmode/bg.png" to (byteArrayOf(1, 2, 3, 4) to true),
      ),
    )

    ChannelZipArchive.open(zipFile).use { archive ->
      assertTrue(archive.contains("fancy_icons/com.app.a/day.png"))
      assertFalse(archive.hasFancyNightDir("com.app.a"))
      assertTrue(archive.hasFancyNightDir("com.app.b"))
      assertArrayEquals(storedBytes, archive.readEntry("fancy_icons/com.app.a/day.png", 1024 * 1024))
      assertArrayEquals(deflatedBytes, archive.readEntry("fancy_icons/com.app.a/manifest.xml", 1024 * 1024))
      assertNull(archive.readEntryOrNull("fancy_icons/missing.png", 1024 * 1024))
      assertThrows(IconPackException::class.java) {
        archive.readEntry("fancy_icons/com.app.a/day.png", 100)
      }
      assertThrows(IconPackException::class.java) {
        archive.readEntry("../evil.png", 1024)
      }
      assertNull(archive.readEntryOrNull("../evil.png", 1024))
    }

    // Even when a crafted ZIP literally contains a traversal path entry, readEntryOrNull must reject it.
    val craftedZip = temp.newFile("crafted.zip")
    createSampleZip(craftedZip, mapOf("../evil.png" to (byteArrayOf(7, 8, 9) to true)))
    ChannelZipArchive.open(craftedZip).use { archive ->
      assertNull(archive.readEntryOrNull("../evil.png", 1024))
      assertThrows(IconPackException::class.java) {
        archive.readEntry("../evil.png", 1024)
      }
    }
  }

  @Test fun poolEvictsClosedArchiveAndReopensFreshChannel() {
    val zipFile = temp.newFile("poisoned.zip")
    val payload = byteArrayOf(10, 20, 30, 40, 50)
    createSampleZip(zipFile, mapOf("icon.png" to (payload to true)))

    val pool = ChannelZipArchivePool(maxOpen = 2)
    try {
      // Simulate channel poisoning (e.g. ClosedByInterruptException) while pooled.
      pool.acquire(zipFile).use { lease ->
        assertTrue(lease.archive.isOpen)
        lease.archive.close()
        assertFalse(lease.archive.isOpen)
      }

      // Next acquire must detect !isOpen, evict the closed handle, and open a fresh channel.
      pool.acquire(zipFile).use { lease ->
        assertTrue(lease.archive.isOpen)
        assertArrayEquals(payload, lease.archive.readEntry("icon.png", 1024))
      }
    } finally {
      pool.clear()
    }
  }

  @Test fun poolSupportsConcurrentReadsAndSafeRefcountedRetirement() {
    val zipFile = temp.newFile("concurrent.zip")
    val entries = (0 until 16).associate { idx ->
      "res/drawable-xxhdpi/icon_$idx.png" to (ByteArray(4096) { (idx + it).toByte() } to (idx % 2 == 0))
    }
    createSampleZip(zipFile, entries)

    val pool = ChannelZipArchivePool(maxOpen = 2)
    val executor = Executors.newFixedThreadPool(4)
    try {
      val started = CountDownLatch(1)
      val proceed = CountDownLatch(1)
      // Hold one active lease across clear() to prove refcounted retirement never breaks mid-read.
      val holder = executor.submit {
        pool.acquire(zipFile).use { lease ->
          started.countDown()
          proceed.await()
          assertArrayEquals(
            entries.getValue("res/drawable-xxhdpi/icon_0.png").first,
            lease.archive.readEntry("res/drawable-xxhdpi/icon_0.png", 1024 * 1024),
          )
        }
      }
      started.await()
      pool.clear()
      proceed.countDown()
      holder.get()

      // Concurrent reads across 4 threads after clear re-opens cleanly.
      val futures = (0 until 32).map { i ->
        executor.submit {
          val key = "res/drawable-xxhdpi/icon_${i % 16}.png"
          pool.acquire(zipFile).use { lease ->
            assertArrayEquals(entries.getValue(key).first, lease.archive.readEntry(key, 1024 * 1024))
          }
        }
      }
      futures.forEach { it.get() }
    } finally {
      pool.clear()
      executor.shutdownNow()
    }
  }
}
