package os.kei.hyper.home.iconpack

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.Deflater

/**
 * Single-pass ZIP32 writer for the 3-entry HyperOS `.mtz` icon container
 * (`description.xml` DEFLATED, `icons` STORED, `preview/preview_icons_0.png` STORED).
 *
 * Unlike `ZipOutputStream` + `ImageArchiveZip.writeFile`, which reads the entire `icons` archive
 * twice (once for CRC32, once to copy), this streams `icons` ONCE while computing CRC32, SHA-1,
 * and SHA-256 inline, patches the 30-byte Local File Header (flags=0, no Data Descriptor), and
 * finishes with a deterministic Central Directory + EOCD (DOS timestamp 0).
 */
internal object MtzEnvelopeWriter {
  private const val CHUNK_SIZE = 64 * 1024
  private const val DOS_TIME_ZERO = 0
  private const val DOS_DATE_1980 = 0x0021 // 1980-01-01, matches ZipEntry(time=0)
  private const val MAX_ZIP32_BYTES = 0xFFFF_FFF0L

  data class Result(
    val iconsSize: Long,
    val iconsSha1: String,
    val iconsSha256: String,
    val archiveSize: Long,
  )

  private data class CdRecord(
    val nameBytes: ByteArray,
    val method: Int,
    val crc: Long,
    val compressedSize: Long,
    val uncompressedSize: Long,
    val lfhOffset: Long,
  )

  fun write(
    target: File,
    descriptionXml: ByteArray,
    iconsFile: File,
    previewPng: ByteArray,
    onIconsBytes: ((Long, Long) -> Unit)? = null,
    check: () -> Unit = {},
  ): Result {
    val iconsLength = iconsFile.length()
    require(iconsLength in 1..MAX_ZIP32_BYTES) { "Icons archive out of ZIP32 bounds: $iconsLength" }
    val records = ArrayList<CdRecord>(3)
    val iconsSha1 = MessageDigest.getInstance("SHA-1")
    val iconsSha256 = MessageDigest.getInstance("SHA-256")

    RandomAccessFile(target, "rw").use { raf ->
      raf.setLength(0L)
      var offset = 0L

      // 1. description.xml (DEFLATED)
      check()
      val descNameBytes = "description.xml".toByteArray(Charsets.UTF_8)
      val descCrc = CRC32().apply { update(descriptionXml) }.value
      val descCompressed = deflateRaw(descriptionXml)
      val descLfh = localFileHeader(descNameBytes, method = 8, crc = descCrc,
        compressedSize = descCompressed.size.toLong(), uncompressedSize = descriptionXml.size.toLong())
      raf.write(descLfh)
      raf.write(descCompressed)
      records += CdRecord(descNameBytes, 8, descCrc, descCompressed.size.toLong(), descriptionXml.size.toLong(), offset)
      offset += descLfh.size + descCompressed.size

      // 2. icons (STORED, single streaming read with seek-back LFH CRC patch)
      val iconsNameBytes = "icons".toByteArray(Charsets.UTF_8)
      val iconsLfhOffset = offset
      val placeholderLfh = localFileHeader(iconsNameBytes, method = 0, crc = 0L,
        compressedSize = iconsLength, uncompressedSize = iconsLength)
      raf.write(placeholderLfh)

      val iconsCrc = CRC32()
      val buffer = ByteArray(CHUNK_SIZE)
      var copied = 0L
      BufferedInputStream(iconsFile.inputStream(), CHUNK_SIZE).use { input ->
        while (true) {
          check()
          val read = input.read(buffer)
          if (read < 0) break
          if (read == 0) continue
          raf.write(buffer, 0, read)
          iconsCrc.update(buffer, 0, read)
          iconsSha1.update(buffer, 0, read)
          iconsSha256.update(buffer, 0, read)
          copied += read
          onIconsBytes?.invoke(copied, iconsLength)
        }
      }
      require(copied == iconsLength) { "Icons archive changed during MTZ write ($copied != $iconsLength)" }
      val finalIconsLfh = localFileHeader(iconsNameBytes, method = 0, crc = iconsCrc.value,
        compressedSize = copied, uncompressedSize = copied)
      raf.seek(iconsLfhOffset)
      raf.write(finalIconsLfh)
      offset = iconsLfhOffset + finalIconsLfh.size + copied
      raf.seek(offset)
      records += CdRecord(iconsNameBytes, 0, iconsCrc.value, copied, copied, iconsLfhOffset)

      // 3. preview/preview_icons_0.png (STORED)
      check()
      val previewNameBytes = "preview/preview_icons_0.png".toByteArray(Charsets.UTF_8)
      val previewCrc = CRC32().apply { update(previewPng) }.value
      val previewLfh = localFileHeader(previewNameBytes, method = 0, crc = previewCrc,
        compressedSize = previewPng.size.toLong(), uncompressedSize = previewPng.size.toLong())
      raf.write(previewLfh)
      raf.write(previewPng)
      records += CdRecord(previewNameBytes, 0, previewCrc, previewPng.size.toLong(), previewPng.size.toLong(), offset)
      offset += previewLfh.size + previewPng.size

      // 4. Central Directory + EOCD
      val cdOffset = offset
      val cd = ByteArrayOutputStream(256)
      for (r in records) {
        cd.write(centralDirectoryHeader(r))
      }
      val cdBytes = cd.toByteArray()
      val eocd = endOfCentralDirectory(records.size, cdBytes.size.toLong(), cdOffset)
      raf.write(cdBytes)
      raf.write(eocd)
      val totalSize = offset + cdBytes.size + eocd.size
      require(totalSize <= MAX_ZIP32_BYTES) { "MTZ archive exceeds ZIP32 bounds: $totalSize" }

      return Result(
        iconsSize = copied,
        iconsSha1 = hex(iconsSha1.digest()),
        iconsSha256 = hex(iconsSha256.digest()),
        archiveSize = totalSize,
      )
    }
  }

  private fun deflateRaw(raw: ByteArray): ByteArray {
    val deflater = Deflater(Deflater.BEST_SPEED, true)
    try {
      deflater.setInput(raw)
      deflater.finish()
      val out = ByteArrayOutputStream(raw.size.coerceAtLeast(64))
      val buf = ByteArray(4096)
      while (!deflater.finished()) {
        val count = deflater.deflate(buf)
        if (count > 0) out.write(buf, 0, count)
      }
      return out.toByteArray()
    } finally {
      deflater.end()
    }
  }

  private fun localFileHeader(
    name: ByteArray, method: Int, crc: Long, compressedSize: Long, uncompressedSize: Long,
  ): ByteArray = ByteArray(30 + name.size).also { b ->
    putInt(b, 0, 0x04034b50)
    putShort(b, 4, 20)
    putShort(b, 6, 0x0800) // UTF-8 filename flag, no data descriptor
    putShort(b, 8, method)
    putShort(b, 10, DOS_TIME_ZERO)
    putShort(b, 12, DOS_DATE_1980)
    putInt(b, 14, crc.toInt())
    putInt(b, 18, compressedSize.toInt())
    putInt(b, 22, uncompressedSize.toInt())
    putShort(b, 26, name.size)
    putShort(b, 28, 0)
    name.copyInto(b, 30)
  }

  private fun centralDirectoryHeader(r: CdRecord): ByteArray = ByteArray(46 + r.nameBytes.size).also { b ->
    putInt(b, 0, 0x02014b50)
    putShort(b, 4, 20)
    putShort(b, 6, 20)
    putShort(b, 8, 0x0800)
    putShort(b, 10, r.method)
    putShort(b, 12, DOS_TIME_ZERO)
    putShort(b, 14, DOS_DATE_1980)
    putInt(b, 16, r.crc.toInt())
    putInt(b, 20, r.compressedSize.toInt())
    putInt(b, 24, r.uncompressedSize.toInt())
    putShort(b, 28, r.nameBytes.size)
    putShort(b, 30, 0)
    putShort(b, 32, 0)
    putShort(b, 34, 0)
    putShort(b, 36, 0)
    putInt(b, 38, 0)
    putInt(b, 42, r.lfhOffset.toInt())
    r.nameBytes.copyInto(b, 46)
  }

  private fun endOfCentralDirectory(count: Int, cdSize: Long, cdOffset: Long): ByteArray = ByteArray(22).also { b ->
    putInt(b, 0, 0x06054b50)
    putShort(b, 4, 0)
    putShort(b, 6, 0)
    putShort(b, 8, count)
    putShort(b, 10, count)
    putInt(b, 12, cdSize.toInt())
    putInt(b, 16, cdOffset.toInt())
    putShort(b, 20, 0)
  }

  private fun putShort(b: ByteArray, o: Int, v: Int) {
    b[o] = (v and 0xff).toByte()
    b[o + 1] = ((v ushr 8) and 0xff).toByte()
  }

  private fun putInt(b: ByteArray, o: Int, v: Int) {
    b[o] = (v and 0xff).toByte()
    b[o + 1] = ((v ushr 8) and 0xff).toByte()
    b[o + 2] = ((v ushr 16) and 0xff).toByte()
    b[o + 3] = ((v ushr 24) and 0xff).toByte()
  }

  private val HEX = "0123456789abcdef".toCharArray()
  private fun hex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
      val v = bytes[i].toInt() and 0xff
      chars[i * 2] = HEX[v ushr 4]
      chars[i * 2 + 1] = HEX[v and 0x0f]
    }
    return String(chars)
  }
}
