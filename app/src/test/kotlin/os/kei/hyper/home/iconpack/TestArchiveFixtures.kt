package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal fun zipEntries(
  vararg entries: Pair<String, ByteArray>,
  stored: Boolean = false,
  timestamp: Long? = null,
): ByteArray {
  val output = ByteArrayOutputStream()
  ZipOutputStream(output).use { zip ->
    for ((name, bytes) in entries) {
      val entry = ZipEntry(name)
      timestamp?.let { entry.time = it }
      if (stored) {
        entry.method = ZipEntry.STORED
        entry.size = bytes.size.toLong()
        entry.crc = CRC32().apply { update(bytes) }.value
      }
      zip.putNextEntry(entry)
      zip.write(bytes)
      zip.closeEntry()
    }
  }
  return output.toByteArray()
}
