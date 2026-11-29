package os.kei.hyper.home.status

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.GeneratedIconPng
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.NativeAdaptiveIconMask
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.NativeLayerConfig
import os.kei.hyper.home.iconpack.NativeMamlPair
import os.kei.hyper.home.iconpack.NativeWeatherLayerProgram
import os.kei.hyper.home.iconpack.RawIconArchive
import os.kei.hyper.home.iconpack.validNativeIconName

/** Masks complete published canvases, never the imported ZIP or individual animation layers. */
internal object PublishedIconCompositeMask {
  private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
  private const val MAX_DIMENSION = 1024
  private const val MAX_XML_BYTES = NativeIconShapeConfig.MAX_BYTES
  private val staticImageTypes = setOf("image/png", "image/jpeg", "image/webp")
  private val flat = Regex("(?:nightmode/)?res/drawable(?:-[A-Za-z0-9]+)*/([^/]+)\\.png")
  private val fancy = Regex("(?:nightmode/)?fancy_icons/([^/]+)/")
  private val layered = Regex("(?:nightmode/)?layer_animating_icons/([^/]+)/")
  private val groupPatterns = listOf(fancy, layered)

  private class Template(val bytes: ByteArray) {
    private val hash = bytes.contentHashCode()
    override fun hashCode() = hash
    override fun equals(other: Any?) = other is Template && bytes.contentEquals(other.bytes)
  }

  internal data class MaskPlan(
    val mask: NativeAdaptiveIconMask,
    val candidates: Set<String>,
  )

  internal fun plan(
    paths: Set<String>,
    read: (String, Int) -> ByteArray?,
    check: () -> Unit = {},
  ): MaskPlan? {
    if (NativeIconShapeConfig.hasLegacyStyle(paths.asSequence())) return null
    val mask = IconMaskPolicy.fromConfig(read(NativeIconShapeConfig.PATH, MAX_XML_BYTES))
      ?: return null
    val candidates = linkedSetOf<String>()
    fun add(name: String) {
      if (name in paths) candidates += name
    }
    val paletteOwners = paths.mapNotNullTo(hashSetOf()) { path ->
      if (path.startsWith("fancy_icons/") && path.endsWith("/mask.png")) {
        path.removePrefix("fancy_icons/").substringBefore('/').takeIf(::validNativeIconName)
      } else null
    }
    val groups = linkedMapOf<String, MutableSet<String>>()
    for (name in paths) {
      check()
      // Never clip flat fallbacks of a NativePaletteIcon without clipping its fancy day/night PNGs
      // in lockstep; otherwise GeneratedNativeIconValidator rejects the byte mismatch.
      flat.matchEntire(name)?.groupValues?.get(1)?.takeIf {
        validNativeIconName(it) && it !in paletteOwners
      }?.let { add(name) }
      for (pattern in groupPatterns) {
        val match = pattern.find(name)?.takeIf { it.range.first == 0 } ?: continue
        if (validNativeIconName(match.groupValues[1]))
          groups.getOrPut(match.value) { linkedSetOf() } += name.removePrefix(match.value)
      }
    }
    // Large native packs commonly repeat one day/night XML template for thousands of apps.
    val templates = linkedMapOf<Template, NativeMamlPair?>()
    for ((root, groupPaths) in groups) {
      check()
      val base = if ("${root}manifest.xml" in paths) root else "${root}fancy/"
      val pair = try {
        read("${base}manifest.xml", MAX_XML_BYTES)?.let { bytes ->
          val key = Template(bytes)
          if (templates.containsKey(key)) templates[key]
          else NativeMamlPair.parse(bytes, check).also {
            if (templates.size == 32) templates.remove(templates.keys.first())
            templates[key] = it
          }
        }
      } catch (_: IconPackException) { null }
      if (pair != null) {
        add(base + pair.light)
        add(base + pair.dark)
        add("${root}quiet/quietImage.png")
      }
      if ("${root}quiet/quietImage.png" !in paths || "/layer_animating_icons/" !in "/$root") continue
      val configBytes = read("${root}config.xml", MAX_XML_BYTES) ?: continue
      val config = try {
        val availableLayers = NativeLayerConfig.availableLayerDirectories("", groupPaths)
        NativeLayerConfig.parse(
          configBytes,
          IconPackLimits(maxXmlBytes = MAX_XML_BYTES),
          check,
          availableLayers,
        )
      } catch (_: IconPackException) { continue }
      if (config.layers.size != 2) continue
      // Only the exact weather display/provider schema identifies this root quiet as a
      // complete fallback. Unknown group quiets and all per-layer quiets remain untouched.
      val weather = config.layers.last()
      if (weather !in config.fancyOnly) continue
      val program = read("$root$weather/fancy/manifest.xml", MAX_XML_BYTES) ?: continue
      check()
      if (NativeWeatherLayerProgram.resources(program, "$weather/fancy/", groupPaths) != null)
        add("${root}quiet/quietImage.png")
    }
    if (candidates.isEmpty()) return null
    return MaskPlan(mask, candidates)
  }

  internal fun maskIfNeeded(
    image: ByteArray,
    scanner: MaskScanner,
    mask: NativeAdaptiveIconMask,
    check: () -> Unit = {},
  ): ByteArray? {
    if (image.size > MAX_IMAGE_BYTES) return null
    val pngDims = GeneratedIconPng.peekPngDimensions(image)
    if (pngDims != null) {
      if (pngDims.first !in 1..MAX_DIMENSION || pngDims.second != pngDims.first) return null
    } else {
      val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(image, 0, image.size, options)
      if (options.outMimeType !in staticImageTypes || options.outWidth !in 1..MAX_DIMENSION ||
        options.outHeight != options.outWidth) return null
    }
    check()
    val bitmap = BitmapFactory.decodeByteArray(image, 0, image.size) ?: return null
    var clipped: Bitmap? = null
    return try {
      if (!scanner.needsMask(bitmap, check)) return null
      val result = IconMaskPolicy.clip(bitmap, mask)
      clipped = result
      val encoded = ByteArrayOutputStream()
      val pngOutput = object : OutputStream() {
        override fun write(value: Int) {
          require(encoded.size() < MAX_IMAGE_BYTES)
          encoded.write(value)
        }
        override fun write(bytes: ByteArray, offset: Int, count: Int) {
          check()
          require(encoded.size().toLong() + count <= MAX_IMAGE_BYTES)
          encoded.write(bytes, offset, count)
        }
      }
      require(result.compress(Bitmap.CompressFormat.PNG, 100, pngOutput))
      check()
      encoded.toByteArray()
    } finally {
      if (clipped !== bitmap) clipped?.recycle()
      bitmap.recycle()
    }
  }

  /**
   * Batch-parallel composite masking across bounded CPU workers while reading and committing
   * deterministically on the caller thread so overlay/spool state remains single-owner.
   */
  internal fun maskBatchParallel(
    candidates: List<String>,
    mask: NativeAdaptiveIconMask,
    read: (String, Int) -> ByteArray?,
    onMasked: (String, ByteArray) -> Unit,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    check: () -> Unit = {},
  ) {
    if (candidates.isEmpty()) return
    val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
    val sharedCoverages = ConcurrentHashMap<Int, EdgeStencil>()
    if (candidates.size < workers * 2) {
      val scanner = MaskScanner(mask, sharedCoverages)
      var done = 0
      onProgress(0, candidates.size)
      for (candidate in candidates) {
        check()
        val bytes = read(candidate, MAX_IMAGE_BYTES)
        if (bytes != null) {
          val masked = maskIfNeeded(bytes, scanner, mask, check)
          if (masked != null) onMasked(candidate, masked)
        }
        onProgress(++done, candidates.size)
      }
      return
    }
    val batchSize = workers * 4
    val scanners = ThreadLocal.withInitial { MaskScanner(mask, sharedCoverages) }
    val pool = Executors.newFixedThreadPool(workers) { r ->
      Thread(r, "KeiHomeMaskWorker").apply { isDaemon = true }
    }
    try {
      var done = 0
      onProgress(0, candidates.size)
      var index = 0
      while (index < candidates.size) {
        check()
        val end = minOf(index + batchSize, candidates.size)
        val inputs = ArrayList<Pair<String, ByteArray>>(end - index)
        for (i in index until end) {
          check()
          val path = candidates[i]
          val bytes = read(path, MAX_IMAGE_BYTES)
          if (bytes != null) inputs += path to bytes
        }
        if (inputs.isNotEmpty()) {
          val tasks = inputs.map { (path, bytes) ->
            Callable {
              check()
              val masked = maskIfNeeded(bytes, scanners.get()!!, mask, check)
              if (masked != null) path to masked else null
            }
          }
          val futures = tasks.map(pool::submit)
          try {
            for (future in futures) {
              check()
              val result = try {
                future.get()
              } catch (e: java.util.concurrent.ExecutionException) {
                throw e.cause ?: e
              }
              if (result != null) onMasked(result.first, result.second)
            }
          } catch (failure: Throwable) {
            futures.forEach { it.cancel(true) }
            throw failure
          }
        }
        done = end
        onProgress(done, candidates.size)
        index = end
      }
    } finally {
      pool.shutdownNow()
    }
  }

  /** False leaves output absent; callers must explicitly opt into the completed shape policy. */
  fun write(
    source: File,
    output: File,
    enabled: Boolean,
    check: () -> Unit = {},
    limits: IconPackLimits = IconPackLimits(),
    onProgress: (Int, Int) -> Unit = { _, _ -> },
  ): Boolean {
    require(source.canonicalFile != output.canonicalFile)
    require(!Files.isSymbolicLink(output.toPath()) && !output.exists())
    check()
    if (!enabled) return false
    require(source.isFile && source.length() in 1..limits.maxInputBytes)
    var owned = false
    try {
      ZipFile(source).use { zip ->
        require(zip.size() <= limits.maxEntries)
        val entries = linkedMapOf<String, ZipEntry>()
        val normalizedNames = hashSetOf<String>()
        var expanded = 0L
        zip.entries().asSequence().forEach { entry ->
          check()
          val parts = entry.name.removeSuffix("/").split('/')
          require(entry.name.length in 1..512 && parts.size <= 32 && parts.all {
            it.isNotEmpty() && it != "." && it != ".." &&
              it.none { c -> c == '\\' || c == ':' || c.isISOControl() }
          }) { "Unsafe published icon path" }
          require(entries.put(entry.name, entry) == null) { "Duplicate published icon path" }
          require(normalizedNames.add(entry.name.removeSuffix("/"))) {
            "Ambiguous published icon path"
          }
          require(entry.size in 0..limits.maxEntryBytes)
          expanded += entry.size
          require(expanded <= limits.maxExpandedBytes)
        }
        val files = entries.values.asSequence().filterNot { it.isDirectory }
          .map { it.name }.toHashSet()
        for (name in entries.keys) {
          check()
          var slash = name.indexOf('/')
          while (slash >= 0) {
            require(name.substring(0, slash) !in files) {
              "File used as a published icon directory"
            }
            slash = name.indexOf('/', slash + 1)
          }
        }
        fun read(name: String, max: Int): ByteArray? = entries[name]?.let { entry ->
          if (entry.isDirectory || entry.size > max) return@let null
          zip.getInputStream(entry).use { input ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16 * 1024)
            while (true) {
              check()
              val count = input.read(buffer)
              if (count < 0) break
              require(out.size().toLong() + count <= max)
              out.write(buffer, 0, count)
            }
            require(out.size().toLong() == entry.size)
            out.toByteArray()
          }
        }
        val maskPlan = plan(files, ::read, check) ?: return false
        val scanner = MaskScanner(maskPlan.mask)
        val total = entries.values.count { !it.isDirectory }
        var visited = 0
        onProgress(0, total)
        RawIconArchive.write(source, output, check = check, limits = limits,
          maxOutputBytes = limits.maxInputBytes, transform = transform@{ _, entry ->
            onProgress(++visited, total)
            if (entry.name !in maskPlan.candidates || entry.size > MAX_IMAGE_BYTES) return@transform null
            val image = requireNotNull(read(entry.name, MAX_IMAGE_BYTES)) {
              "Published image size limit exceeded"
            }
            maskIfNeeded(image, scanner, maskPlan.mask, check)
          })
        owned = true
        onProgress(total, total)
        check()
      }
      return true
    } catch (failure: Throwable) {
      if (owned) output.delete()
      throw failure
    }
  }

  internal class EdgeStencil(val indices: IntArray, val alphas: IntArray)

  internal class MaskScanner(
    private val mask: NativeAdaptiveIconMask,
    private val sharedCoverages: ConcurrentHashMap<Int, EdgeStencil>? = null,
  ) {
    private var size = 0
    private var stencil = EdgeStencil(IntArray(0), IntArray(0))
    private var pixels = IntArray(0)

    fun needsMask(bitmap: Bitmap, check: () -> Unit): Boolean {
      if (size != bitmap.width) {
        size = bitmap.width
        pixels = IntArray(size * size)
        stencil = sharedCoverages?.computeIfAbsent(size) { rasterizeCoverage(it) }
          ?: rasterizeCoverage(size)
      }
      bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
      val indices = stencil.indices
      val alphas = stencil.alphas
      // Only pixels where mask coverage alpha < 255 can ever be exceeded by a pixel's alpha.
      for (i in indices.indices) {
        if ((i and 2047) == 0) check()
        if ((pixels[indices[i]] ushr 24) > alphas[i]) return true
      }
      return false
    }

    private fun rasterizeCoverage(dimension: Int): EdgeStencil {
      val array = IntArray(dimension * dimension)
      val bitmap = Bitmap.createBitmap(dimension, dimension, Bitmap.Config.ARGB_8888)
      try {
        Canvas(bitmap).drawPath(mask.pathForBounds(Rect(0, 0, dimension, dimension)),
          Paint(Paint.ANTI_ALIAS_FLAG))
        bitmap.getPixels(array, 0, dimension, 0, 0, dimension, dimension)
      } finally { bitmap.recycle() }
      var edgeCount = 0
      for (px in array) {
        if ((px ushr 24) < 255) edgeCount++
      }
      val indices = IntArray(edgeCount)
      val alphas = IntArray(edgeCount)
      var out = 0
      for (i in array.indices) {
        val alpha = array[i] ushr 24
        if (alpha < 255) {
          indices[out] = i
          alphas[out] = alpha
          out++
        }
      }
      return EdgeStencil(indices, alphas)
    }
  }
}
