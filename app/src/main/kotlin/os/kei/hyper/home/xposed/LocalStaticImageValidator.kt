package os.kei.hyper.home.xposed

import java.util.zip.CRC32
import os.kei.hyper.home.iconpack.IconRasterHeader

/**
 * Strict static-image envelope validator for admitted local icon modules (PNG, WebP, and JPEG).
 * Rejects animated PNG/WebP chunks, corrupted CRCs, oversized dimensions, and malformed JPEG scans.
 */
internal object LocalStaticImageValidator {
  const val IMAGE_LIMIT = 8L * 1024 * 1024
  private val PNG_SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

  private fun u(bytes: ByteArray, i: Int) = bytes[i].toInt() and 255
  private fun le(bytes: ByteArray, i: Int, count: Int): Long =
    (0 until count).fold(0L) { v, n -> v or (u(bytes, i + n).toLong() shl (8 * n)) }
  private fun be(bytes: ByteArray, i: Int): Long = (0..3).fold(0L) { v, n -> (v shl 8) or u(bytes, i + n).toLong() }
  private fun dimensions(w: Long, h: Long) = require(w in 1..2048 && h in 1..2048) { "Local icon dimension limit" }

  fun validatePng(bytes: ByteArray, square: Boolean = false): Pair<Int, Int> {
    require(bytes.size.toLong() in 33..IMAGE_LIMIT &&
      bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) { "Unsupported local image encoding" }
    var offset = 8
    var width = 0
    var height = 0
    var header = false
    var pixels = false
    while (offset <= bytes.size - 12) {
      val size = be(bytes, offset)
      require(size <= bytes.size - offset - 12L) { "Invalid local PNG chunk" }
      val end = offset + 8 + size.toInt()
      val type = String(bytes, offset + 4, 4, Charsets.US_ASCII)
      require(CRC32().apply { update(bytes, offset + 4, size.toInt() + 4) }.value == be(bytes, end)) {
        "Local PNG CRC mismatch"
      }
      require(header || type == "IHDR") { "Missing local PNG header" }
      when (type) {
        "IHDR" -> {
          require(!header && size == 13L)
          val w = be(bytes, offset + 8)
          val h = be(bytes, offset + 12)
          dimensions(w, h)
          require(!square || w == h) { "Expected square local PNG" }
          width = w.toInt()
          height = h.toInt()
          header = true
        }
        "IDAT" -> pixels = true
        // Decoders stop at IEND; opaque trailing bytes stay inside the existing entry-size budget.
        "IEND" -> {
          require(size == 0L && pixels)
          return width to height
        }
        "acTL", "fcTL", "fdAT" -> error("Animated PNG is not an admitted local bitmap")
      }
      offset = end + 4
    }
    error("Missing local PNG end")
  }

  fun validate(bytes: ByteArray) {
    require(bytes.size.toLong() in 1..IMAGE_LIMIT) { "Local icon image size limit" }
    if (bytes.size >= 2 && u(bytes, 0) == 0xff && u(bytes, 1) == 0xd8) {
      val size = bytes.inputStream().use {
        IconRasterHeader.read(it, bytes.size.toLong()) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException("Local JPEG inspection interrupted")
        }
      }
      dimensions(size.width.toLong(), size.height.toLong())
      validateJpeg(bytes)
      return
    }
    if (bytes.size >= 33 && bytes.copyOfRange(0, 8).contentEquals(PNG_SIGNATURE)) {
      validatePng(bytes, square = false)
      return
    }
    require(bytes.size >= 26 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
      String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" && le(bytes, 4, 4) == bytes.size - 8L) {
      "Unsupported local image encoding"
    }
    var offset = 12
    var canvas = false
    var pixels = false
    while (offset <= bytes.size - 8) {
      val type = String(bytes, offset, 4, Charsets.US_ASCII)
      val size = le(bytes, offset + 4, 4)
      require(size <= bytes.size - offset - 8L) { "Invalid local WebP chunk" }
      val data = offset + 8
      when (type) {
        "VP8X" -> {
          require(size == 10L && !canvas && u(bytes, data) and 2 == 0)
          dimensions(le(bytes, data + 4, 3) + 1, le(bytes, data + 7, 3) + 1)
          canvas = true
        }
        "VP8 " -> {
          require(size >= 10 && u(bytes, data + 3) == 0x9d && u(bytes, data + 4) == 1 && u(bytes, data + 5) == 0x2a)
          dimensions(le(bytes, data + 6, 2) and 0x3fff, le(bytes, data + 8, 2) and 0x3fff)
          pixels = true
        }
        "VP8L" -> {
          require(size >= 5 && u(bytes, data) == 0x2f)
          val bits = le(bytes, data + 1, 4)
          dimensions((bits and 0x3fff) + 1, ((bits shr 14) and 0x3fff) + 1)
          pixels = true
        }
        "ANIM", "ANMF" -> error("Animated WebP is not an admitted local bitmap")
        "ALPH", "ICCP", "EXIF", "XMP " -> Unit
        else -> error("Unsupported local WebP chunk")
      }
      offset = data + size.toInt() + (size.toInt() and 1)
    }
    require(offset == bytes.size && pixels) { "Incomplete local WebP" }
  }

  /** Validate the complete scan envelope, not JPEG entropy decoding or a header-only dimension probe. */
  private fun validateJpeg(bytes: ByteArray) {
    fun u(index: Int) = bytes[index].toInt() and 255
    fun be16(index: Int) = (u(index) shl 8) or u(index + 1)
    var offset = 2
    var markers = 0
    var frame = 0
    var components = emptySet<Int>()
    val scanned = mutableSetOf<Int>()
    var scans = 0
    var restartInterval = 0
    while (offset < bytes.size) {
      if (Thread.currentThread().isInterrupted) throw InterruptedException("Local JPEG inspection interrupted")
      require(++markers <= 4096 && u(offset++) == 0xff) { "Invalid local JPEG marker" }
      while (offset < bytes.size && u(offset) == 0xff) offset++
      require(offset < bytes.size) { "Truncated local JPEG marker" }
      val marker = u(offset++)
      if (marker == 0xd9) {
        require(offset == bytes.size && scans > 0 && scanned.containsAll(components)) { "Incomplete local JPEG" }
        return
      }
      require(offset <= bytes.size - 2) { "Truncated local JPEG segment" }
      val length = be16(offset)
      require(length >= 2 && length <= bytes.size - offset) { "Invalid local JPEG segment length" }
      val data = offset + 2
      val end = offset + length
      when (marker) {
        0xc0, 0xc1, 0xc2 -> {
          require(frame == 0 && length >= 8) { "Invalid local JPEG frame" }
          require(u(data) == 8 || (marker != 0xc0 && u(data) == 12)) { "Invalid local JPEG sample precision" }
          val count = u(data + 5)
          require(count > 0 && length == 8 + 3 * count) { "Invalid local JPEG frame components" }
          components = (0 until count).map { u(data + 6 + 3 * it) }.toSet()
          require(components.size == count)
          frame = marker
        }
        0xda -> {
          require(frame != 0 && length >= 6 && ++scans <= 4096) { "Invalid local JPEG scan" }
          val count = u(data)
          require(count in 1..components.size && length == 6 + 2 * count) { "Invalid local JPEG scan length" }
          val ids = mutableSetOf<Int>()
          repeat(count) {
            val id = u(data + 1 + 2 * it)
            val tables = u(data + 2 + 2 * it)
            require(id in components && ids.add(id) && tables shr 4 <= 3 && tables and 15 <= 3) {
              "Invalid local JPEG scan component"
            }
          }
          val first = u(end - 3)
          val last = u(end - 2)
          val refinement = u(end - 1)
          val high = refinement shr 4
          val low = refinement and 15
          if (frame == 0xc2) {
            require(first in 0..63 && last in first..63 && (first != 0 || last == 0) &&
              (first == 0 || count == 1) && high <= 13 && low <= 13 && (high == 0 || high == low + 1)) {
              "Invalid local progressive JPEG scan"
            }
          } else {
            require(first == 0 && last == 63 && refinement == 0) { "Invalid local sequential JPEG scan" }
          }
          if (first == 0 && high == 0) scanned += ids
          offset = end
          var entropy = false
          var nextRestart = 0
          while (offset < bytes.size) {
            if (offset and 0x3fff == 0 && Thread.currentThread().isInterrupted)
              throw InterruptedException("Local JPEG inspection interrupted")
            if (u(offset++) != 0xff) {
              entropy = true
              continue
            }
            val start = offset - 1
            while (offset < bytes.size && u(offset) == 0xff) offset++
            require(offset < bytes.size) { "Truncated local JPEG entropy marker" }
            when (val next = u(offset++)) {
              0 -> entropy = true // Stuffed FF data, not a segment delimiter.
              in 0xd0..0xd7 -> {
                require(restartInterval > 0 && next == 0xd0 + nextRestart) { "Invalid local JPEG restart" }
                nextRestart = (nextRestart + 1) and 7
              }
              else -> {
                offset = start
                break
              }
            }
          }
          require(entropy && offset < bytes.size) { "Missing local JPEG scan data or end" }
          continue
        }
        0xdd -> {
          require(length == 4) { "Invalid local JPEG restart interval" }
          restartInterval = be16(data)
        }
        0xc4, 0xdb -> require(length > 2) { "Empty local JPEG table" }
        in 0xe0..0xef, 0xfe -> Unit
        else -> error("Unsupported local JPEG marker")
      }
      offset = end
    }
    error("Missing local JPEG end")
  }
}
