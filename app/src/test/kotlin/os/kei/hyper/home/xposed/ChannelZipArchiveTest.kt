package os.kei.hyper.home.xposed

import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ChannelZipArchiveTest {
  @get:Rule val temporary = TemporaryFolder()

  @Test fun readsStoredAndDeflatedEntriesRandomlyWithoutTouchingSkippedEntries() {
    val file = File(temporary.root, "sample.zip")
    val storedPayload = ByteArray(1024) { (it * 31).toByte() }
    val deflatedPayload = "fancy_icons/os.kei.hyper.home/manifest.xml".repeat(80).toByteArray()
    val skippedPayload = ByteArray(4096) { 0x5a }

    ZipOutputStream(file.outputStream()).use { zip ->
      zip.putNextEntry(ZipEntry("res/drawable-xxhdpi/skipped.png"))
      zip.write(skippedPayload)
      zip.closeEntry()

      val stored = ZipEntry("res/drawable-xxhdpi/stored.png").apply {
        method = ZipEntry.STORED
        size = storedPayload.size.toLong()
        compressedSize = storedPayload.size.toLong()
        crc = CRC32().apply { update(storedPayload) }.value
      }
      zip.putNextEntry(stored)
      zip.write(storedPayload)
      zip.closeEntry()

      zip.putNextEntry(ZipEntry("fancy_icons/os.kei.hyper.home/manifest.xml"))
      zip.write(deflatedPayload)
      zip.closeEntry()
    }

    ChannelZipArchive(FileChannel.open(file.toPath(), StandardOpenOption.READ), 100, 1024 * 1024).use { archive ->
      assertEquals(
        listOf(
          "res/drawable-xxhdpi/skipped.png",
          "res/drawable-xxhdpi/stored.png",
          "fancy_icons/os.kei.hyper.home/manifest.xml",
        ),
        archive.entries.map { it.name },
      )
      val storedEntry = archive.entries[1]
      val storedCrc = CRC32()
      val actualStored = CheckedInputStream(archive.openEntry(storedEntry), storedCrc).use { it.readBytes() }
      assertArrayEquals(storedPayload, actualStored)
      assertEquals(storedEntry.crc, storedCrc.value)

      val deflatedEntry = archive.entries[2]
      val deflatedCrc = CRC32()
      val actualDeflated = CheckedInputStream(archive.openEntry(deflatedEntry), deflatedCrc).use { it.readBytes() }
      assertArrayEquals(deflatedPayload, actualDeflated)
      assertEquals(deflatedEntry.crc, deflatedCrc.value)
    }
  }
}
