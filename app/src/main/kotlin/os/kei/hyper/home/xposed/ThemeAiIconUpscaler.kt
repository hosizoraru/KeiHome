package os.kei.hyper.home.xposed

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.ByteArrayOutputStream
import java.lang.ref.SoftReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.WeakHashMap
import java.util.concurrent.locks.ReentrantLock
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.pow

/**
 * Runs inside `com.android.thememanager` (guarded by [ThemeIconImportGate] + UID 1000 auth on
 * [ThemeBridgeDispatcher]) to batch-upscale low-res third-party icon pack PNGs via HyperOS's own
 * `MiuiAiHdIconUtils` Taiyi `IconIsrAbility.processForBuffer` / `libAIHDIcon.so` NPU pipeline.
 *
 * Uses `processForBuffer` directly instead of `IconIsrPlugin.convertToBitmap` (which swaps G/B
 * channels in OEM 11.6.x) and performs linear-light area downscaling + original alpha merging
 * cleanly on CPU without touching EGL/OpenGL contexts.
 */
internal object ThemeAiIconUpscaler {
  private const val MODEL_INPUT_SIZE = 192
  private const val MODEL_OUTPUT_SIZE = 768
  private const val MAX_BATCH_ENTRIES = 256
  private const val MAX_ENTRY_BYTES = 4 * 1024 * 1024
  private const val UTILS_CLASS = "com.android.thememanager.aiicon.MiuiAiHdIconUtils"

  private val srgbToLinear = FloatArray(256) { i ->
    val v = i / 255f
    if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
  }

  private const val LINEAR_LUT_MAX = 4095
  private val linearToSrgbLut = ByteArray(LINEAR_LUT_MAX + 1) { i ->
    val c = i / LINEAR_LUT_MAX.toFloat()
    val srgb = if (c <= 0.0031308f) c * 12.92f else 1.055f * c.pow(1f / 2.4f) - 0.055f
    (srgb * 255f + 0.5f).toInt().coerceIn(0, 255).toByte()
  }

  private val upscaleLock = ReentrantLock()
  // A null reference records a miss. SoftReference keeps hits warm across minor GCs while still
  // allowing the ClassLoader entry to be reclaimed under memory pressure.
  private class Resolution(val methods: SoftReference<ReflectedAiUtils>?)
  private val cachedUtils = WeakHashMap<ClassLoader, Resolution>()

  private class BatchScratch(targetSizePx: Int) {
    val inputPixels = IntArray(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE)
    val inputBuffer: ByteBuffer =
      ByteBuffer.allocateDirect(MODEL_INPUT_SIZE * MODEL_INPUT_SIZE * 12).order(ByteOrder.nativeOrder())
    val srcRgb = FloatArray(MODEL_OUTPUT_SIZE * MODEL_OUTPUT_SIZE * 3)
    val rgbPixels = IntArray(targetSizePx * targetSizePx)
    val alphaPixels = IntArray(targetSizePx * targetSizePx)
    val outStream = ByteArrayOutputStream(32 * 1024)
    val crc = CRC32()
  }

  internal data class BatchResult(
    val ok: Boolean,
    val succeeded: Int,
    val failed: Int,
    val error: String? = null,
  )

  internal data class OemExclusions(
    val cloudBlacklist: List<String> = emptyList(),
    val secretBlacklist: List<String> = emptyList(),
  )

  /**
   * Reads `ThemeManager`'s live cloud and secret-code AI HD icon blacklists matching
   * `MiuiAiHdIconManager.l()` (`ai_hd_icon_cloud` / `cloudBlacklist`) and `r()`
   * (`ai_hd_icon` / `secretCodeBlacklist`).
   */
  fun readOemExclusions(context: Context): OemExclusions {
    val appContext = context.applicationContext ?: context
    fun readSet(prefsName: String, key: String): List<String> = runCatching {
      @Suppress("DEPRECATION")
      appContext.getSharedPreferences(prefsName, Context.MODE_MULTI_PROCESS)
        .getStringSet(key, null)
        .orEmpty()
        .asSequence()
        .filter { os.kei.hyper.home.data.NavigationBackdropPreferences.validPackage(it) }
        .distinct()
        .sorted()
        .take(os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot.MAX_EXCLUSION_PACKAGES)
        .toList()
    }.getOrDefault(emptyList())
    return OemExclusions(
      cloudBlacklist = readSet("ai_hd_icon_cloud", "cloudBlacklist"),
      secretBlacklist = readSet("ai_hd_icon", "secretCodeBlacklist"),
    )
  }

  internal data class ReflectedAiUtils(
    val isFeatureSupported: Method,
    val loadModel: Method,
    val processBuffer: Method,
    val releaseModel: Method,
  )

  fun upscaleZipBatch(
    context: Context,
    inputFd: ParcelFileDescriptor,
    outputFd: ParcelFileDescriptor,
    targetSizePx: Int,
    log: (Int, String, Throwable?) -> Unit,
  ): BatchResult {
    val clampedTarget = targetSizePx.coerceIn(128, 512)
    val utils = resolveAiUtils(context.classLoader)
      ?: return BatchResult(false, 0, 0, "MiuiAiHdIconUtils methods unavailable in ThemeManager")

    val appContext = context.applicationContext ?: context
    // OEM MiuiAiHdIconUtils.g() skips CountDownLatch.countDown() when support_ai_hd_icon is false,
    // which would stall every processBuffer() call for 1000ms and throw UnsatisfiedLinkError.
    val featureEnabled = runCatching {
      utils.isFeatureSupported.invoke(null, appContext) == true
    }.getOrDefault(false)
    if (!featureEnabled) {
      return BatchResult(
        ok = false,
        succeeded = 0,
        failed = 0,
        error = "support_ai_hd_icon is disabled; enable system AI HD icon unlock first",
      )
    }

    if (!upscaleLock.tryLock()) {
      return BatchResult(false, 0, 0, "AI icon upscaler is busy with another batch")
    }
    var succeeded = 0
    var failed = 0
    var loaded = false
    try {
      utils.loadModel.invoke(null, appContext)
      loaded = true
      val scratch = BatchScratch(clampedTarget)

      ZipInputStream(ParcelFileDescriptor.AutoCloseInputStream(inputFd).buffered()).use { zipIn ->
        ZipOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(outputFd).buffered()).use { zipOut ->
          var entry = zipIn.nextEntry
          var count = 0
          while (entry != null && count < MAX_BATCH_ENTRIES) {
            if (Thread.currentThread().isInterrupted) {
              throw InterruptedException("AI icon batch upscale interrupted")
            }
            val name = entry.name
            if (!entry.isDirectory && '/' !in name && '\\' !in name && name.endsWith(".png")) {
              count++
              val rawBytes = readBoundedBytes(zipIn, MAX_ENTRY_BYTES)
              val upscaledPng = if (rawBytes != null) {
                runCatching {
                  upscaleSinglePng(rawBytes, clampedTarget, utils.processBuffer, scratch)
                }.onFailure { err ->
                  log(Log.WARN, "AI upscale failed for $name: ${err.message}", null)
                }.getOrNull()
              } else {
                null
              }
              if (upscaledPng != null) {
                scratch.crc.reset()
                scratch.crc.update(upscaledPng)
                val outEntry = ZipEntry(name).apply {
                  method = ZipEntry.STORED
                  size = upscaledPng.size.toLong()
                  compressedSize = upscaledPng.size.toLong()
                  crc = scratch.crc.value
                }
                zipOut.putNextEntry(outEntry)
                zipOut.write(upscaledPng)
                zipOut.closeEntry()
                succeeded++
              } else {
                failed++
                if (succeeded == 0 && failed >= 3) {
                  log(Log.WARN, "Aborting AI icon upscale batch after $failed consecutive initial failures", null)
                  break
                }
              }
            }
            zipIn.closeEntry()
            entry = zipIn.nextEntry
          }
        }
      }
      log(Log.INFO, "AI icon batch upscale done: succeeded=$succeeded failed=$failed target=${clampedTarget}px", null)
      return BatchResult(ok = true, succeeded = succeeded, failed = failed)
    } catch (failure: Throwable) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      log(Log.WARN, "AI icon batch upscale aborted", failure)
      return BatchResult(
        ok = false,
        succeeded = succeeded,
        failed = failed,
        error = failure.message ?: failure.javaClass.simpleName,
      )
    } finally {
      if (loaded) {
        try { utils.releaseModel.invoke(null) } catch (_: Throwable) {}
      }
      upscaleLock.unlock()
    }
  }

  private fun upscaleSinglePng(
    pngBytes: ByteArray,
    targetSizePx: Int,
    processBuffer: Method,
    scratch: BatchScratch,
  ): ByteArray? {
    val opts = BitmapFactory.Options().apply {
      inPreferredConfig = Bitmap.Config.ARGB_8888
      inScaled = false
    }
    val decoded = BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size, opts) ?: return null
    val source = if (decoded.config != Bitmap.Config.ARGB_8888) {
      decoded.copy(Bitmap.Config.ARGB_8888, false).also { decoded.recycle() }
    } else {
      decoded
    }
    try {
      if (source.width <= 0 || source.height <= 0) return null
      val prepared = if (source.width == MODEL_INPUT_SIZE && source.height == MODEL_INPUT_SIZE) {
        source
      } else {
        Bitmap.createScaledBitmap(source, MODEL_INPUT_SIZE, MODEL_INPUT_SIZE, true)
      }
      val inputBuffer = try {
        bitmapToRgbFloatBuffer(prepared, scratch.inputPixels, scratch.inputBuffer)
      } finally {
        if (prepared !== source) prepared.recycle()
      }

      val outputBuffer = processBuffer.invoke(null, inputBuffer) as? ByteBuffer ?: return null
      val expectedBytes = MODEL_OUTPUT_SIZE * MODEL_OUTPUT_SIZE * 3 * 4
      if (outputBuffer.capacity() < expectedBytes) return null

      val rgbPixels = downscaleFloatRgbLinear(
        outputBuffer, MODEL_OUTPUT_SIZE, targetSizePx, scratch.srcRgb, scratch.rgbPixels,
      )
      val finalBitmap = mergeAlphaChannel(source, rgbPixels, targetSizePx, scratch.alphaPixels)
      try {
        scratch.outStream.reset()
        if (!finalBitmap.compress(Bitmap.CompressFormat.PNG, 100, scratch.outStream)) return null
        return scratch.outStream.toByteArray()
      } finally {
        finalBitmap.recycle()
      }
    } finally {
      source.recycle()
    }
  }

  /** Converts a `192x192` ARGB_8888 bitmap into native-order RGB float32 `[0..1]` buffer. */
  internal fun bitmapToRgbFloatBuffer(
    bitmap: Bitmap,
    reusablePixels: IntArray? = null,
    reusableBuffer: ByteBuffer? = null,
  ): ByteBuffer {
    val w = bitmap.width
    val h = bitmap.height
    val count = w * h
    val pixels = if (reusablePixels != null && reusablePixels.size == count) reusablePixels else IntArray(count)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val buffer = if (reusableBuffer != null && reusableBuffer.capacity() >= count * 12) {
      reusableBuffer.clear()
      reusableBuffer.order(ByteOrder.nativeOrder())
    } else {
      ByteBuffer.allocateDirect(count * 12).order(ByteOrder.nativeOrder())
    }
    for (i in 0 until count) {
      val argb = pixels[i]
      val a = (argb ushr 24) and 0xFF
      // Avoid dark halo bleeding into fully transparent pixels before neural SR by leaving RGB clean.
      val r = if (a == 0) 0f else ((argb ushr 16) and 0xFF) / 255f
      val g = if (a == 0) 0f else ((argb ushr 8) and 0xFF) / 255f
      val b = if (a == 0) 0f else (argb and 0xFF) / 255f
      buffer.putFloat(r)
      buffer.putFloat(g)
      buffer.putFloat(b)
    }
    buffer.rewind()
    return buffer
  }

  /**
   * Downscales a `srcSize x srcSize` RGB float32 sRGB buffer (`R, G, B` order) directly into
   * `dstSize x dstSize` opaque ARGB pixels using linear-light area averaging.
   */
  internal fun downscaleFloatRgbLinear(
    buffer: ByteBuffer,
    srcSize: Int,
    dstSize: Int,
    reusableSrcRgb: FloatArray? = null,
    reusableOut: IntArray? = null,
  ): IntArray {
    val dup = buffer.duplicate().order(ByteOrder.nativeOrder())
    dup.rewind()
    val floats = dup.asFloatBuffer()
    val totalFloats = srcSize * srcSize * 3
    val srcRgb = if (reusableSrcRgb != null && reusableSrcRgb.size == totalFloats) {
      reusableSrcRgb
    } else {
      FloatArray(totalFloats)
    }
    floats.get(srcRgb)

    val out = if (reusableOut != null && reusableOut.size == dstSize * dstSize) {
      reusableOut
    } else {
      IntArray(dstSize * dstSize)
    }
    val scale = srcSize.toDouble() / dstSize.toDouble()
    for (dy in 0 until dstSize) {
      val sy0 = dy * scale
      val sy1 = (dy + 1) * scale
      val iy0 = sy0.toInt().coerceIn(0, srcSize - 1)
      val iy1 = kotlin.math.ceil(sy1).toInt().coerceIn(iy0 + 1, srcSize)
      for (dx in 0 until dstSize) {
        val sx0 = dx * scale
        val sx1 = (dx + 1) * scale
        val ix0 = sx0.toInt().coerceIn(0, srcSize - 1)
        val ix1 = kotlin.math.ceil(sx1).toInt().coerceIn(ix0 + 1, srcSize)

        var rAcc = 0.0
        var gAcc = 0.0
        var bAcc = 0.0
        var wAcc = 0.0
        for (sy in iy0 until iy1) {
          val wy = (minOf(sy1, sy + 1.0) - maxOf(sy0, sy.toDouble())).coerceAtLeast(0.0)
          if (wy == 0.0) continue
          val rowBase = sy * srcSize * 3
          for (sx in ix0 until ix1) {
            val wx = (minOf(sx1, sx + 1.0) - maxOf(sx0, sx.toDouble())).coerceAtLeast(0.0)
            val w = wx * wy
            if (w == 0.0) continue
            val idx = rowBase + sx * 3
            val r = srgbFloatToLinear(srcRgb[idx])
            val g = srgbFloatToLinear(srcRgb[idx + 1])
            val b = srgbFloatToLinear(srcRgb[idx + 2])
            rAcc += r * w
            gAcc += g * w
            bAcc += b * w
            wAcc += w
          }
        }
        val inv = if (wAcc > 0.0) 1.0 / wAcc else 0.0
        val rOut = linearToSrgbByte((rAcc * inv).toFloat())
        val gOut = linearToSrgbByte((gAcc * inv).toFloat())
        val bOut = linearToSrgbByte((bAcc * inv).toFloat())
        out[dy * dstSize + dx] = (0xFF shl 24) or (rOut shl 16) or (gOut shl 8) or bOut
      }
    }
    return out
  }

  private fun srgbFloatToLinear(value: Float): Float {
    val clamped = value.coerceIn(0f, 1f)
    val idx = (clamped * 255f + 0.5f).toInt().coerceIn(0, 255)
    return srgbToLinear[idx]
  }

  private fun linearToSrgbByte(linear: Float): Int {
    val c = linear.coerceIn(0f, 1f)
    val idx = (c * LINEAR_LUT_MAX + 0.5f).toInt().coerceIn(0, LINEAR_LUT_MAX)
    return linearToSrgbLut[idx].toInt() and 0xFF
  }

  private fun mergeAlphaChannel(
    source: Bitmap,
    rgbPixels: IntArray,
    targetSizePx: Int,
    reusableAlphaPixels: IntArray? = null,
  ): Bitmap {
    val scaledSource = if (source.width == targetSizePx && source.height == targetSizePx) {
      source
    } else {
      Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888).also { dst ->
        val canvas = Canvas(dst)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmap(
          source,
          null,
          android.graphics.Rect(0, 0, targetSizePx, targetSizePx),
          paint,
        )
      }
    }
    try {
      val count = targetSizePx * targetSizePx
      val alphaPixels = if (reusableAlphaPixels != null && reusableAlphaPixels.size == count) {
        reusableAlphaPixels
      } else {
        IntArray(count)
      }
      scaledSource.getPixels(alphaPixels, 0, targetSizePx, 0, 0, targetSizePx, targetSizePx)
      for (i in 0 until count) {
        val alpha = alphaPixels[i] and (0xFF shl 24)
        rgbPixels[i] = alpha or (rgbPixels[i] and 0x00FFFFFF)
      }
      return Bitmap.createBitmap(targetSizePx, targetSizePx, Bitmap.Config.ARGB_8888).apply {
        setPixels(rgbPixels, 0, targetSizePx, 0, 0, targetSizePx, targetSizePx)
      }
    } finally {
      if (scaledSource !== source) scaledSource.recycle()
    }
  }

  internal fun resolveAiUtilsFromClass(cls: Class<*>): ReflectedAiUtils? {
    val methods = cls.declaredMethods
    val isFeatureSupported = methods.singleOrNull { method ->
      Modifier.isPublic(method.modifiers) &&
        Modifier.isStatic(method.modifiers) &&
        method.returnType == Boolean::class.javaPrimitiveType &&
        method.parameterTypes.size == 1 &&
        method.parameterTypes[0] == Context::class.java
    } ?: return null
    val loadModel = methods.singleOrNull { method ->
      Modifier.isPublic(method.modifiers) &&
        Modifier.isStatic(method.modifiers) &&
        method.returnType == Void.TYPE &&
        method.parameterTypes.size == 1 &&
        method.parameterTypes[0] == Context::class.java
    } ?: return null
    val processBuffer = methods.singleOrNull { method ->
      Modifier.isPublic(method.modifiers) &&
        Modifier.isStatic(method.modifiers) &&
        method.returnType == ByteBuffer::class.java &&
        method.parameterTypes.size == 1 &&
        method.parameterTypes[0] == ByteBuffer::class.java
    } ?: return null
    val releaseModel = methods.singleOrNull { method ->
      Modifier.isPublic(method.modifiers) &&
        Modifier.isStatic(method.modifiers) &&
        Modifier.isSynchronized(method.modifiers) &&
        method.returnType == Void.TYPE &&
        method.parameterTypes.isEmpty()
    } ?: return null
    isFeatureSupported.isAccessible = true
    loadModel.isAccessible = true
    processBuffer.isAccessible = true
    releaseModel.isAccessible = true
    return ReflectedAiUtils(isFeatureSupported, loadModel, processBuffer, releaseModel)
  }

  @Synchronized internal fun resolveAiUtils(loader: ClassLoader): ReflectedAiUtils? {
    cachedUtils[loader]?.let { cached ->
      val methods = cached.methods ?: return null
      methods.get()?.let { return it }
    }
    val resolved = try {
      resolveAiUtilsFromClass(Class.forName(UTILS_CLASS, false, loader))
    } catch (_: ClassNotFoundException) {
      null
    } catch (_: LinkageError) {
      null
    } catch (_: SecurityException) {
      null
    }
    cachedUtils[loader] = Resolution(resolved?.let { SoftReference(it) })
    return resolved
  }

  private fun readBoundedBytes(input: ZipInputStream, maxBytes: Int): ByteArray? {
    val out = ByteArrayOutputStream()
    val buf = ByteArray(8192)
    var total = 0
    while (true) {
      val read = input.read(buf)
      if (read < 0) break
      total += read
      if (total > maxBytes) return null
      out.write(buf, 0, read)
    }
    return out.toByteArray()
  }
}
