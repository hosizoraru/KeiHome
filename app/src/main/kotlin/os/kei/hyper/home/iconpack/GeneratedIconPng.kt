package os.kei.hyper.home.iconpack

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.util.zip.CRC32
import java.util.zip.DataFormatException
import java.util.zip.Inflater
import kotlin.math.abs

/** Bounded PNG structure checks shared with converted-archive admission. */
internal object GeneratedIconPng {
  private const val SIGNATURE = -8552249625308161526L
  private val allowed = setOf("IHDR", "PLTE", "IDAT", "IEND", "tRNS", "sRGB", "gAMA", "cHRM", "iCCP", "sBIT", "pHYs")

  fun validate(bytes: ByteArray, maxDimension: Int) {
    inspect(bytes, maxDimension)
  }

  /** Fast 24-byte IHDR dimension peek without full chunk scan or Skia decode. Returns null if not PNG. */
  fun peekPngDimensions(bytes: ByteArray): Pair<Int, Int>? {
    if (bytes.size < 24) return null
    if (bytes[0] != 0x89.toByte() || bytes[1] != 0x50.toByte() || bytes[2] != 0x4E.toByte() ||
      bytes[3] != 0x47.toByte() || bytes[4] != 0x0D.toByte() || bytes[5] != 0x0A.toByte() ||
      bytes[6] != 0x1A.toByte() || bytes[7] != 0x0A.toByte()) return null
    if (bytes[12] != 'I'.code.toByte() || bytes[13] != 'H'.code.toByte() ||
      bytes[14] != 'D'.code.toByte() || bytes[15] != 'R'.code.toByte()) return null
    val w = ((bytes[16].toInt() and 0xff) shl 24) or ((bytes[17].toInt() and 0xff) shl 16) or
      ((bytes[18].toInt() and 0xff) shl 8) or (bytes[19].toInt() and 0xff)
    val h = ((bytes[20].toInt() and 0xff) shl 24) or ((bytes[21].toInt() and 0xff) shl 16) or
      ((bytes[22].toInt() and 0xff) shl 8) or (bytes[23].toInt() and 0xff)
    return if (w > 0 && h > 0) w to h else null
  }

  /** Direct in-memory equivalent of [requireAlphaMask] for ARGB pixel buffers before PNG encoding. */
  fun hasAlphaMaskPixels(pixels: IntArray): Boolean {
    var transparent = false
    var visible = false
    for (pixel in pixels) {
      val alpha = pixel ushr 24
      if (alpha == 0) transparent = true
      else visible = true
      if (transparent && visible) return true
    }
    return false
  }

  fun squareSize(bytes: ByteArray): Int {
    require(bytes.size in 33..(4 * 1024 * 1024)) { "Invalid rendered PNG size" }
    val png = inspect(bytes, 512)
    require(png.width == png.height) { "Expected a square PNG" }
    return png.width
  }

  fun requireAlphaMask(bytes: ByteArray, size: Int) {
    require(bytes.size in 33..(4 * 1024 * 1024)) { "Invalid alpha mask PNG size" }
    val png = inspect(bytes, 512, capturePixels = true)
    require(png.width == size && png.height == size) { "Alpha mask dimensions must match day/night artwork" }
    require(png.compression == 0 && png.filter == 0 && png.interlace == 0) { "Unsupported alpha mask PNG encoding" }
    val channels = when (png.colorType) {
      0, 3 -> 1
      2 -> 3
      4 -> 2
      6 -> 4
      else -> error("Unsupported alpha mask PNG color type")
    }
    require(if (png.colorType == 3) png.bitDepth in setOf(1, 2, 4, 8) else png.bitDepth == 8) {
      "Alpha masks must use 8-bit samples or an indexed palette"
    }
    val transparency = png.transparency
    val paletteSize = png.palette?.size?.div(3) ?: 0
    when (png.colorType) {
      3 -> require(paletteSize in 1..(1 shl png.bitDepth) &&
        png.palette!!.size % 3 == 0 && transparency != null && transparency.size <= paletteSize)
      0 -> require(transparency?.size == 2)
      2 -> require(transparency?.size == 6)
      else -> require(transparency == null)
    }
    val stride = (size * channels * png.bitDepth + 7) / 8
    val raw = ByteArray((stride + 1) * size)
    val inflater = Inflater()
    try {
      inflater.setInput(png.pixels!!)
      var offset = 0
      while (offset < raw.size) {
        val count = inflater.inflate(raw, offset, raw.size - offset)
        require(count > 0) { "Truncated alpha mask pixel stream" }
        offset += count
      }
      require(inflater.inflate(ByteArray(1)) == 0 && inflater.finished() && inflater.remaining == 0) {
        "Unexpected alpha mask expanded size"
      }
    } catch (failure: DataFormatException) {
      throw IllegalArgumentException("Invalid alpha mask pixel stream", failure)
    } finally {
      inflater.end()
    }
    val bytesPerPixel = maxOf(1, channels * png.bitDepth / 8)
    var previous = ByteArray(stride)
    var row = ByteArray(stride)
    var transparent = false
    var visible = false
    fun transparentSample(index: Int) = ((transparency!![index].toInt() and 255) shl 8) or
      (transparency[index + 1].toInt() and 255)
    val t0 = if (png.colorType == 0) transparentSample(0) else 0
    val tr0 = if (png.colorType == 2) transparentSample(0) else 0
    val tr1 = if (png.colorType == 2) transparentSample(2) else 0
    val tr2 = if (png.colorType == 2) transparentSample(4) else 0
    val needAllRowsForPalette = png.colorType == 3
    repeat(size) { y ->
      val start = y * (stride + 1)
      val filter = raw[start].toInt() and 255
      require(filter in 0..4) { "Invalid alpha mask row filter" }
      // Once both transparent and visible pixels are proven for non-indexed PNGs, remaining rows
      // cannot change the alpha silhouette; only filter-byte validity must still be checked.
      if (!needAllRowsForPalette && transparent && visible) return@repeat
      System.arraycopy(raw, start + 1, row, 0, stride)
      when (filter) {
        0 -> {}
        1 -> {
          for (i in bytesPerPixel until stride) {
            row[i] = ((row[i].toInt() and 255) + (row[i - bytesPerPixel].toInt() and 255)).toByte()
          }
        }
        2 -> {
          for (i in 0 until stride) {
            row[i] = ((row[i].toInt() and 255) + (previous[i].toInt() and 255)).toByte()
          }
        }
        3 -> {
          for (i in 0 until bytesPerPixel) {
            row[i] = ((row[i].toInt() and 255) + ((previous[i].toInt() and 255) ushr 1)).toByte()
          }
          for (i in bytesPerPixel until stride) {
            val left = row[i - bytesPerPixel].toInt() and 255
            val up = previous[i].toInt() and 255
            row[i] = ((row[i].toInt() and 255) + ((left + up) ushr 1)).toByte()
          }
        }
        4 -> {
          for (i in 0 until bytesPerPixel) {
            row[i] = ((row[i].toInt() and 255) + (previous[i].toInt() and 255)).toByte()
          }
          for (i in bytesPerPixel until stride) {
            val left = row[i - bytesPerPixel].toInt() and 255
            val up = previous[i].toInt() and 255
            val upperLeft = previous[i - bytesPerPixel].toInt() and 255
            val p = left + up - upperLeft
            val a = abs(p - left); val b = abs(p - up); val c = abs(p - upperLeft)
            val pred = if (a <= b && a <= c) left else if (b <= c) up else upperLeft
            row[i] = ((row[i].toInt() and 255) + pred).toByte()
          }
        }
      }
      when (png.colorType) {
        6 -> {
          if (!transparent || !visible) {
            var idx = 3
            while (idx < stride) {
              val alpha = row[idx].toInt() and 255
              if (alpha == 0) transparent = true else visible = true
              if (transparent && visible) break
              idx += 4
            }
          }
        }
        4 -> {
          if (!transparent || !visible) {
            var idx = 1
            while (idx < stride) {
              val alpha = row[idx].toInt() and 255
              if (alpha == 0) transparent = true else visible = true
              if (transparent && visible) break
              idx += 2
            }
          }
        }
        3 -> {
          val bitDepth = png.bitDepth
          val mask = (1 shl bitDepth) - 1
          val tr = transparency!!
          repeat(size) { x ->
            val bit = x * bitDepth
            val index = ((row[bit ushr 3].toInt() and 255) ushr (8 - bitDepth - (bit and 7))) and mask
            require(index < paletteSize) { "Invalid alpha mask palette index" }
            val alpha = if (index < tr.size) tr[index].toInt() and 255 else 255
            if (alpha == 0) transparent = true else visible = true
          }
        }
        0 -> {
          if (!transparent || !visible) {
            repeat(size) { x ->
              val alpha = if ((row[x].toInt() and 255) == t0) 0 else 255
              if (alpha == 0) transparent = true else visible = true
            }
          }
        }
        else -> {
          if (!transparent || !visible) {
            var x3 = 0
            while (x3 + 2 < stride) {
              val isTrans = (row[x3].toInt() and 255) == tr0 &&
                (row[x3 + 1].toInt() and 255) == tr1 && (row[x3 + 2].toInt() and 255) == tr2
              if (isTrans) transparent = true else visible = true
              if (transparent && visible) break
              x3 += 3
            }
          }
        }
      }
      val swap = previous; previous = row; row = swap
    }
    require(transparent && visible) { "Expected a nonempty alpha silhouette with transparent pixels" }
  }

  private data class Png(
    val width: Int, val height: Int, val bitDepth: Int, val colorType: Int,
    val compression: Int, val filter: Int, val interlace: Int,
    val palette: ByteArray?, val transparency: ByteArray?, val pixels: ByteArray?,
  )

  private fun inspect(bytes: ByteArray, maxDimension: Int, capturePixels: Boolean = false): Png {
    val input = DataInputStream(ByteArrayInputStream(bytes))
    require(input.readLong() == SIGNATURE) { "Converted artwork is not PNG" }
    var header: IntArray? = null
    var pixels = false
    var palette: ByteArray? = null
    var transparency: ByteArray? = null
    val compressed = if (capturePixels) ByteArrayOutputStream() else null
    while (input.available() > 0) {
      if (Thread.currentThread().isInterrupted) throw InterruptedException("PNG inspection interrupted")
      val length = input.readInt()
      require(length >= 0 && length <= input.available() - 8) { "Invalid PNG chunk size" }
      val type = ByteArray(4).also(input::readFully)
      val name = String(type, Charsets.US_ASCII)
      require(name in allowed && (header != null || name == "IHDR")) { "Unexpected PNG chunk" }
      val data = ByteArray(length).also(input::readFully)
      require(CRC32().apply { update(type); update(data) }.value ==
        (input.readInt().toLong() and 0xffffffffL)) { "PNG CRC mismatch" }
      when (name) {
        "IHDR" -> {
          require(header == null && length == 13)
          val dims = DataInputStream(ByteArrayInputStream(data))
          header = intArrayOf(dims.readInt(), dims.readInt(), dims.readUnsignedByte(),
            dims.readUnsignedByte(), dims.readUnsignedByte(), dims.readUnsignedByte(), dims.readUnsignedByte())
          require(header[0] in 1..maxDimension && header[1] in 1..maxDimension) { "PNG dimension limit" }
        }
        "PLTE" -> {
          if (capturePixels) require(!pixels && palette == null && length in 3..768 && length % 3 == 0)
          palette = data
        }
        "tRNS" -> {
          if (capturePixels) require(!pixels && transparency == null)
          transparency = data
        }
        "IDAT" -> { pixels = true; compressed?.write(data) }
        "IEND" -> {
          require(length == 0 && header != null && pixels && input.available() == 0) { "Invalid PNG end" }
          return Png(header[0], header[1], header[2], header[3], header[4], header[5], header[6],
            palette, transparency, compressed?.toByteArray())
        }
      }
    }
    error("Missing PNG end")
  }
}
