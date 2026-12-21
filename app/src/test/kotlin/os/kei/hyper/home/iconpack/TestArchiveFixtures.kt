package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

internal fun zipEntries(
  vararg entries: Pair<String, ByteArray>,
  stored: Boolean = false,
  timestamp: Long? = null,
): ByteArray = zipEntries(entries.toList(), stored = stored, timestamp = timestamp)

internal fun zipEntries(
  entries: Iterable<Pair<String, ByteArray>>,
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

internal fun writeZipEntries(
  file: File,
  vararg entries: Pair<String, ByteArray>,
  stored: Boolean = false,
  timestamp: Long? = null,
): File = file.apply {
  parentFile?.mkdirs()
  writeBytes(zipEntries(entries.toList(), stored = stored, timestamp = timestamp))
}

internal fun readZipEntries(file: File): Map<String, ByteArray> = ZipFile(file).use { zip ->
  val result = LinkedHashMap<String, ByteArray>()
  val entries = zip.entries()
  while (entries.hasMoreElements()) {
    val entry = entries.nextElement()
    result[entry.name] = zip.getInputStream(entry).use { it.readBytes() }
  }
  result
}
