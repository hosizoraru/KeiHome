package os.kei.hyper.home.iconpack.perfect

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import java.io.ByteArrayOutputStream

/** Offline texture conversion. Native coordinates, alpha and animation programs stay unchanged. */
internal object PerfectDynamicNightRenderer {
  private val largeTexture = java.util.concurrent.Semaphore(1)

  fun render(bytes: ByteArray, background: Boolean, check: () -> Unit): ByteArray? =
    renderWithPlan(bytes, background, null, false, check)

  fun analyzeGroupBackground(bgBytes: ByteArray, isWeather: Boolean,
    check: () -> Unit): PerfectNightScene.DynamicGroupPlan? =
    decoded(bgBytes, check) { pixels, width, height ->
      PerfectNightEngine.analyzeDynamicGroup(pixels, width, height, isWeather, check)
    }

  fun renderWithPlan(bytes: ByteArray, background: Boolean, plan: PerfectNightScene.DynamicGroupPlan?,
    motionSafe: Boolean, check: () -> Unit): ByteArray? =
    decoded(bytes, check) { pixels, width, height ->
      PerfectNightEngine.transformDynamicLayer(pixels, width, height, background, plan, motionSafe, check)
      val output = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
      try {
        output.setPixels(pixels, 0, width, 0, 0, width, height)
        check()
        ByteArrayOutputStream().also {
          require(output.compress(Bitmap.CompressFormat.PNG, 100, it))
          check()
        }.toByteArray()
      } finally { output.recycle() }
    }

  private fun <T> decoded(bytes: ByteArray, check: () -> Unit,
    process: (IntArray, Int, Int) -> T): T? {
    check()
    if (bytes.isEmpty() || bytes.size > os.kei.hyper.home.xposed.LocalStaticImageValidator.IMAGE_LIMIT) return null
    if (animatedRaster(bytes, check)) return null
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth !in 1..2048 || options.outHeight !in 1..2048) return null
    options.apply {
      inJustDecodeBounds = false
      inScaled = false
      inDensity = 0
      inTargetDensity = 0
      inPreferredConfig = Bitmap.Config.ARGB_8888
      inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
    }
    val large = maxOf(options.outWidth, options.outHeight) > 1024
    if (large) while (!largeTexture.tryAcquire(50, java.util.concurrent.TimeUnit.MILLISECONDS)) check()
    try {
      check()
      val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
      val width = source.width
      val height = source.height
      val pixels = IntArray(width * height)
      try {
        source.getPixels(pixels, 0, width, 0, 0, width, height)
      } finally { source.recycle() }
      return process(pixels, width, height)
    } finally {
      if (large) largeTexture.release()
    }
  }

  private fun animatedRaster(bytes: ByteArray, check: () -> Unit): Boolean {
    if (bytes.size >= 21 && bytes.copyOfRange(0, 4).contentEquals("RIFF".toByteArray()) &&
      bytes.copyOfRange(8, 12).contentEquals("WEBP".toByteArray()) &&
      bytes.copyOfRange(12, 16).contentEquals("VP8X".toByteArray()) &&
      bytes[20].toInt() and 2 != 0) return true
    if (bytes.size < 8 || bytes[0] != 0x89.toByte() || bytes[1] != 'P'.code.toByte()) return false
    var offset = 8
    var chunks = 0
    while (offset.toLong() + 12 <= bytes.size) {
      if (++chunks > 8192) return true
      if (chunks % 32 == 0) check()
      val length = (0..3).fold(0L) { value, index ->
        (value shl 8) or (bytes[offset + index].toLong() and 255)
      }
      val type = bytes.copyOfRange(offset + 4, offset + 8).toString(Charsets.US_ASCII)
      if (type == "acTL" || type == "fcTL" || type == "fdAT") return true
      val next = offset.toLong() + 12 + length
      if (next > bytes.size) break
      offset = next.toInt()
    }
    return false
  }
}
