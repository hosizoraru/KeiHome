package os.kei.hyper.home.xposed

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipException

/**
 * Random-access ZIP reader over a seekable [FileChannel] (such as a Binder-received
 * [android.os.ParcelFileDescriptor]). Reads only the Central Directory and selected local
 * entries, avoiding full-archive sequential decompression on 300MB+ icon archives.
 */
internal class ChannelZipArchive(
  private val channel: FileChannel,
  maxEntries: Int,
  maxArchiveBytes: Long,
  private val onClose: () -> Unit = { channel.close() },
) : Closeable {

  data class Entry(
    val name: String,
    val method: Int,
    val crc: Long,
    val compressedSize: Long,
    val size: Long,
    val localHeaderOffset: Long,
  ) {
    val isDirectory: Boolean get() = name.endsWith("/")
  }

  private val fileSize: Long = channel.size()
  val entries: List<Entry>

  init {
    require(fileSize in EOCD_MIN_SIZE..maxArchiveBytes) { "Archive size out of bounds: $fileSize" }
    entries = readCentralDirectory(maxEntries)
  }

  fun openEntry(entry: Entry): InputStream {
    val header = readExact(entry.localHeaderOffset, LFH_SIZE)
    if (header.getInt(0) != LFH_SIGNATURE) throw ZipException("Invalid local file header for ${entry.name}")
    val nameLen = header.getShort(26).toInt() and 0xffff
    val extraLen = header.getShort(28).toInt() and 0xffff
    val dataOffset = entry.localHeaderOffset + LFH_SIZE + nameLen + extraLen
    if (dataOffset < 0 || entry.compressedSize < 0 || dataOffset + entry.compressedSize > fileSize) {
      throw ZipException("Entry bounds exceed archive: ${entry.name}")
    }
    val raw = BoundedChannelInputStream(channel, dataOffset, entry.compressedSize)
    return when (entry.method) {
      ZipEntry.STORED -> raw
      ZipEntry.DEFLATED -> {
        val inflater = Inflater(true)
        object : InflaterInputStream(raw, inflater, 8192) {
          private var closed = false
          override fun close() {
            if (closed) return
            closed = true
            try { super.close() } finally { inflater.end() }
          }
        }
      }
      else -> throw ZipException("Unsupported ZIP compression method ${entry.method} for ${entry.name}")
    }
  }

  override fun close() {
    onClose()
  }

  private fun readCentralDirectory(maxEntries: Int): List<Entry> {
    val tailLen = minOf(fileSize, (EOCD_MIN_SIZE + MAX_COMMENT_SIZE).toLong()).toInt()
    val tailOffset = fileSize - tailLen
    val tail = readExact(tailOffset, tailLen)
    var eocdPos = -1
    for (i in (tailLen - EOCD_MIN_SIZE) downTo 0) {
      if (tail.getInt(i) == EOCD_SIGNATURE) {
        val commentLen = tail.getShort(i + 20).toInt() and 0xffff
        if (i + EOCD_MIN_SIZE + commentLen == tailLen) {
          eocdPos = i
          break
        }
      }
    }
    if (eocdPos < 0) throw ZipException("End of central directory not found")

    var entryCount = (tail.getShort(eocdPos + 10).toInt() and 0xffff).toLong()
    var cdSize = tail.getInt(eocdPos + 12).toLong() and 0xffffffffL
    var cdOffset = tail.getInt(eocdPos + 16).toLong() and 0xffffffffL

    if (entryCount == 0xffffL || cdSize == 0xffffffffL || cdOffset == 0xffffffffL) {
      val eocdAbsolute = tailOffset + eocdPos
      val locatorOffset = eocdAbsolute - ZIP64_LOCATOR_SIZE
      if (locatorOffset < 0) throw ZipException("Missing ZIP64 EOCD locator")
      val locator = readExact(locatorOffset, ZIP64_LOCATOR_SIZE)
      if (locator.getInt(0) != ZIP64_LOCATOR_SIGNATURE) throw ZipException("Invalid ZIP64 EOCD locator")
      val zip64EocdOffset = locator.getLong(8)
      if (zip64EocdOffset < 0 || zip64EocdOffset + ZIP64_EOCD_MIN_SIZE > fileSize) {
        throw ZipException("Invalid ZIP64 EOCD offset")
      }
      val zip64 = readExact(zip64EocdOffset, ZIP64_EOCD_MIN_SIZE)
      if (zip64.getInt(0) != ZIP64_EOCD_SIGNATURE) throw ZipException("Invalid ZIP64 EOCD record")
      entryCount = zip64.getLong(32)
      cdSize = zip64.getLong(40)
      cdOffset = zip64.getLong(48)
    }

    require(entryCount in 0..maxEntries.toLong()) { "ZIP entry count exceeds limit: $entryCount" }
    require(cdSize in 0..MAX_CENTRAL_DIR_BYTES && cdOffset >= 0 && cdOffset + cdSize <= fileSize) {
      "ZIP central directory bounds invalid"
    }
    val cd = readExact(cdOffset, cdSize.toInt())
    val result = ArrayList<Entry>(entryCount.toInt())
    var pos = 0
    while (pos < cd.limit()) {
      if (pos + CDH_SIZE > cd.limit() || cd.getInt(pos) != CDH_SIGNATURE) {
        throw ZipException("Invalid central directory header at $pos")
      }
      val method = cd.getShort(pos + 10).toInt() and 0xffff
      val crc = cd.getInt(pos + 16).toLong() and 0xffffffffL
      var compressedSize = cd.getInt(pos + 20).toLong() and 0xffffffffL
      var uncompressedSize = cd.getInt(pos + 24).toLong() and 0xffffffffL
      val nameLen = cd.getShort(pos + 28).toInt() and 0xffff
      val extraLen = cd.getShort(pos + 30).toInt() and 0xffff
      val commentLen = cd.getShort(pos + 32).toInt() and 0xffff
      var localOffset = cd.getInt(pos + 42).toLong() and 0xffffffffL

      val headerEnd = pos + CDH_SIZE + nameLen + extraLen + commentLen
      if (headerEnd > cd.limit()) throw ZipException("Truncated central directory entry")

      val nameBytes = ByteArray(nameLen)
      cd.position(pos + CDH_SIZE)
      cd.get(nameBytes)
      val name = String(nameBytes, Charsets.UTF_8)

      if (uncompressedSize == 0xffffffffL || compressedSize == 0xffffffffL || localOffset == 0xffffffffL) {
        var extraPos = pos + CDH_SIZE + nameLen
        val extraEnd = extraPos + extraLen
        while (extraPos + 4 <= extraEnd) {
          val id = cd.getShort(extraPos).toInt() and 0xffff
          val len = cd.getShort(extraPos + 2).toInt() and 0xffff
          var fieldPos = extraPos + 4
          if (fieldPos + len > extraEnd) break
          if (id == 0x0001) {
            if (uncompressedSize == 0xffffffffL && fieldPos + 8 <= extraPos + 4 + len) {
              uncompressedSize = cd.getLong(fieldPos); fieldPos += 8
            }
            if (compressedSize == 0xffffffffL && fieldPos + 8 <= extraPos + 4 + len) {
              compressedSize = cd.getLong(fieldPos); fieldPos += 8
            }
            if (localOffset == 0xffffffffL && fieldPos + 8 <= extraPos + 4 + len) {
              localOffset = cd.getLong(fieldPos)
            }
            break
          }
          extraPos += 4 + len
        }
      }

      result += Entry(name, method, crc, compressedSize, uncompressedSize, localOffset)
      require(result.size <= maxEntries) { "ZIP entry count exceeds limit" }
      pos = headerEnd
    }
    return result
  }

  private fun readExact(offset: Long, length: Int): ByteBuffer {
    val buffer = ByteBuffer.allocate(length).order(ByteOrder.LITTLE_ENDIAN)
    var position = offset
    while (buffer.hasRemaining()) {
      val read = channel.read(buffer, position)
      if (read < 0) throw EOFException("Unexpected EOF at $position")
      position += read
    }
    buffer.flip()
    return buffer
  }

  private class BoundedChannelInputStream(
    private val channel: FileChannel,
    startOffset: Long,
    length: Long,
  ) : InputStream() {
    private var position = startOffset
    private var remaining = length
    private val single = ByteArray(1)

    override fun read(): Int = if (read(single, 0, 1) == 1) single[0].toInt() and 0xff else -1

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
      if (length == 0) return 0
      if (remaining <= 0L) return -1
      val toRead = minOf(length.toLong(), remaining).toInt()
      val buffer = ByteBuffer.wrap(bytes, offset, toRead)
      val count = channel.read(buffer, position)
      if (count < 0) throw EOFException("Truncated ZIP entry payload")
      position += count
      remaining -= count
      return count
    }
  }

  private companion object {
    const val EOCD_SIGNATURE = 0x06054b50
    const val CDH_SIGNATURE = 0x02014b50
    const val LFH_SIGNATURE = 0x04034b50
    const val ZIP64_LOCATOR_SIGNATURE = 0x07064b50
    const val ZIP64_EOCD_SIGNATURE = 0x06064b50
    const val EOCD_MIN_SIZE = 22
    const val CDH_SIZE = 46
    const val LFH_SIZE = 30
    const val ZIP64_LOCATOR_SIZE = 20
    const val ZIP64_EOCD_MIN_SIZE = 56
    const val MAX_COMMENT_SIZE = 65_535
    const val MAX_CENTRAL_DIR_BYTES = 64L * 1024 * 1024
  }
}
