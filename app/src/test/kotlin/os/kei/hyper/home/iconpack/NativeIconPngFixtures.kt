package os.kei.hyper.home.iconpack

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.CRC32
import java.util.zip.DeflaterOutputStream

internal object NativeIconPngFixtures {
  fun rgba(size: Int = 2, alpha: (Int, Int) -> Int = { _, _ -> 255 }): ByteArray {
    val raw = ByteArrayOutputStream()
    repeat(size) { y ->
      raw.write(0)
      repeat(size) { x -> raw.write(byteArrayOf(12, 34, 56, alpha(x, y).toByte())) }
    }
    return png(size, 8, 6, raw.toByteArray())
  }

  fun mask(size: Int = 2): ByteArray = rgba(size) { x, y ->
    if (x == 0 && y == 0) 0 else if (x == 0) 128 else 255
  }

  fun indexedMask(): ByteArray = png(2, 4, 3, byteArrayOf(0, 0x01, 0, 0x10),
    palette = ByteArray(16 * 3), transparency = byteArrayOf(0, -1))

  fun png(size: Int, depth: Int, type: Int, raw: ByteArray,
    palette: ByteArray? = null, transparency: ByteArray? = null) =
    pngBytes(size, size, depth, type, raw, palette, transparency)

  /** Minimal valid 1x1 RGBA PNG for tests that only require a valid PNG payload. */
  fun minimalPng(): ByteArray = pngBytes(1, 1, 255, 255, 255, 255)

  /** Lightweight 33-byte PNG signature + IHDR chunk for fast dimension-only tests (e.g. 144/192/268px). */
  fun pngHeader(width: Int, height: Int): ByteArray {
    val out = ByteArrayOutputStream(33)
    DataOutputStream(out).apply {
      writeLong(0x89504e470d0a1a0aUL.toLong())
      writeInt(13)
      val ihdr = ByteArrayOutputStream(17).also { buf ->
        DataOutputStream(buf).apply {
          write("IHDR".toByteArray(Charsets.US_ASCII))
          writeInt(width)
          writeInt(height)
          write(byteArrayOf(8, 6, 0, 0, 0))
        }
      }.toByteArray()
      write(ihdr)
      writeInt(CRC32().apply { update(ihdr) }.value.toInt())
    }
    return out.toByteArray()
  }
}

internal fun pngBytes(width: Int, height: Int, red: Int, green: Int, blue: Int, alpha: Int = 255): ByteArray {
  val scanline = ByteArrayOutputStream()
  scanline.write(0)
  val pixel = byteArrayOf(red.toByte(), green.toByte(), blue.toByte(), alpha.toByte())
  repeat(width) { scanline.write(pixel) }
  val row = scanline.toByteArray()
  val raw = ByteArrayOutputStream()
  repeat(height) { raw.write(row) }
  return pngBytes(width, height, 8, 6, raw.toByteArray())
}

internal fun pngBytes(
  width: Int,
  height: Int,
  depth: Int,
  type: Int,
  raw: ByteArray,
  palette: ByteArray? = null,
  transparency: ByteArray? = null,
): ByteArray {
  val bytes = ByteArrayOutputStream()
  val output = DataOutputStream(bytes)
  output.writeLong(0x89504e470d0a1a0aUL.toLong())

  fun chunk(name: String, data: ByteArray) {
    val kind = name.toByteArray(Charsets.US_ASCII)
    output.writeInt(data.size)
    output.write(kind)
    output.write(data)
    output.writeInt(CRC32().apply { update(kind); update(data) }.value.toInt())
  }

  val header = ByteArrayOutputStream()
  DataOutputStream(header).apply {
    writeInt(width)
    writeInt(height)
    write(byteArrayOf(depth.toByte(), type.toByte(), 0, 0, 0))
  }
  chunk("IHDR", header.toByteArray())
  palette?.let { chunk("PLTE", it) }
  transparency?.let { chunk("tRNS", it) }
  val compressed = ByteArrayOutputStream()
  DeflaterOutputStream(compressed).use { it.write(raw) }
  chunk("IDAT", compressed.toByteArray())
  chunk("IEND", byteArrayOf())
  return bytes.toByteArray()
}
