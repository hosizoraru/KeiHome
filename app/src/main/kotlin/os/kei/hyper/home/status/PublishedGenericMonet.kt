package os.kei.hyper.home.status

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.*

/** Adds native palette layers only to static artwork; authored programs and custom choices win. */
internal object PublishedGenericMonet {
  const val UNCOVERED_MANIFEST_PATH = "keihome-uncovered-monet.txt"
  const val PROVENANCE_MANIFEST_PATH = "keihome-monet-provenance.txt"
  const val MAX_UNCOVERED_MANIFEST_BYTES = 8 * 1024 * 1024
  private const val MAX_IMAGE = 4 * 1024 * 1024
  private val flat = Regex("res/drawable(?:-[A-Za-z0-9]+)*/([^/]+)\\.png")
  private data class NativePair(
    val image: ByteArray,
    val foreground: IntArray?,
    val dayPixels: IntArray? = null,
    val daySize: Int = 0,
  )

  private data class LayerInput(val rawLayers: List<ByteArray>, val nativeViewport: Boolean)

  private data class MonetWorkItem(
    val name: String,
    val sourceDay: ByteArray?,
    val sourceNight: ByteArray?,
    val dayLayerInput: LayerInput?,
    val nightLayerInput: LayerInput?,
    val isShieldedOriginal: Boolean,
    val officialTarget: IconPackComponent?,
  )

  private data class MonetWorkResult(
    val name: String,
    val size: Int,
    val day: ByteArray,
    val night: ByteArray,
    val maskPng: ByteArray,
    val platePng: ByteArray,
    val isShieldedOriginal: Boolean,
    val actuallyInset: Boolean,
  )

  private class Template(val bytes: ByteArray) {
    private val hash = bytes.contentHashCode()
    override fun hashCode() = hash
    override fun equals(other: Any?) = other is Template && bytes.contentEquals(other.bytes)
  }

  internal data class MonetProvenance(
    val uncovered: Set<String> = emptySet(),
    val synthesized: Set<String> = emptySet(),
    val inset: Set<String> = emptySet(),
  )

  internal class ProvenanceRecorder(
    val uncovered: MutableSet<String> = linkedSetOf(),
    val synthesized: MutableSet<String> = linkedSetOf(),
    val inset: MutableSet<String> = linkedSetOf(),
  ) {
    fun snapshot(): MonetProvenance = MonetProvenance(uncovered.toSet(), synthesized.toSet(), inset.toSet())
  }

  fun encodeProvenance(provenance: MonetProvenance): ByteArray = buildList {
    add("KeiHomeMonetProvenance1")
    provenance.uncovered.asSequence().filter(::validNativeIconName).sorted().distinct()
      .forEach { add("uncovered\t$it") }
    provenance.synthesized.asSequence().filter(::validNativeIconName).sorted().distinct()
      .forEach { add("synthesized\t$it") }
    provenance.inset.asSequence().filter(::validNativeIconName).sorted().distinct()
      .forEach { add("inset\t$it") }
  }.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)

  fun decodeProvenance(bytes: ByteArray): MonetProvenance? {
    if (bytes.isEmpty() || bytes.size > MAX_UNCOVERED_MANIFEST_BYTES) return null
    val lines = bytes.toString(Charsets.UTF_8).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.firstOrNull() != "KeiHomeMonetProvenance1") return null
    val uncovered = linkedSetOf<String>()
    val synthesized = linkedSetOf<String>()
    val inset = linkedSetOf<String>()
    for (line in lines.drop(1)) {
      val parts = line.split('\t')
      if (parts.size != 2 || !validNativeIconName(parts[1])) continue
      when (parts[0]) {
        "uncovered" -> uncovered += parts[1]
        "synthesized" -> synthesized += parts[1]
        "inset" -> inset += parts[1]
      }
    }
    return MonetProvenance(uncovered, synthesized, inset)
  }

  fun encodeUncoveredNames(names: Set<String>): ByteArray =
    names.asSequence().filter(::validNativeIconName).sorted().distinct()
      .joinToString("\n", postfix = if (names.isEmpty()) "" else "\n")
      .toByteArray(Charsets.UTF_8)

  fun decodeUncoveredNames(bytes: ByteArray): Set<String> {
    if (bytes.isEmpty() || bytes.size > MAX_UNCOVERED_MANIFEST_BYTES) return emptySet()
    return bytes.toString(Charsets.UTF_8).lineSequence()
      .map { it.trim() }
      .filter { it.isNotEmpty() && validNativeIconName(it) }
      .toSet()
  }

  fun write(source: File, output: File, enabled: Boolean,
    excluded: PreservedIconResources, insetFullBleed: Boolean = false,
    generatedPaletteNames: Set<String> = emptySet(), onProgress: (Int, Int) -> Unit = { _, _ -> },
    onWriteProgress: (Int, Int) -> Unit = { _, _ -> },
    check: () -> Unit = {}): Boolean {
    check()
    if (!enabled && !insetFullBleed) return false
    require(source.canonicalFile != output.canonicalFile && !output.exists())
    val replacedFancyPaths = hashSetOf<String>()
    SpoolIconEntries.open(output.absoluteFile.parentFile!!).use { replacements ->
      val modified = ZipFile(source).use { zip ->
        val paths = zip.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toSet()
        fun read(path: String, limit: Int): ByteArray? {
          check()
          val entry = zip.getEntry(path) ?: return null
          if (entry.size !in 1..limit.toLong()) return null
          return zip.getInputStream(entry).use { it.readNBytes(limit + 1) }.takeIf { it.size <= limit }
        }
        apply(
          paths = paths,
          read = ::read,
          writeEntries = { layers -> replacements.append(layers, check) },
          replacedFancyPaths = replacedFancyPaths,
          enabled = enabled,
          excluded = excluded,
          insetFullBleed = insetFullBleed,
          generatedPaletteNames = generatedPaletteNames,
          onProgress = onProgress,
          check = check,
        )
      }
      if (!modified || replacements.isEmpty) return false
      RawIconArchive.write(source, output, spooled = replacements, check = check,
        includes = { it !in replacedFancyPaths },
        onProgress = onWriteProgress,
        maxOutputBytes = IconPackLimits().maxInputBytes)
      return true
    }
  }

  internal fun apply(
    paths: Set<String>,
    read: (String, Int) -> ByteArray?,
    writeEntries: (Map<String, ByteArray>) -> Unit,
    replacedFancyPaths: MutableSet<String>,
    enabled: Boolean,
    excluded: PreservedIconResources,
    insetFullBleed: Boolean = false,
    generatedPaletteNames: Set<String> = emptySet(),
    targets: List<IconPackComponent> = emptyList(),
    provenance: ProvenanceRecorder? = null,
    shieldedOriginalNames: Set<String> = emptySet(),
    context: Context? = null,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    onReplaced: (Collection<String>, Set<String>) -> Unit = { _, _ -> },
    check: () -> Unit = {},
  ): Boolean {
    check()
    if (!enabled && !insetFullBleed) return false
    val targetByName = buildMap {
      for (target in targets) {
        nativeLauncherActivityName(target)?.let { putIfAbsent(it, target) }
        putIfAbsent(target.packageName, target)
      }
    }
    val fancyGroups = paths.filter { it.startsWith("fancy_icons/") }
      .groupBy { it.split('/', limit = 3)[1] }
    val animatingGroups = paths.filter {
      it.startsWith("layer_animating_icons/") || it.startsWith("nightmode/layer_animating_icons/")
    }.groupBy { it.removePrefix("nightmode/").split('/', limit = 3)[1] }
    val nativeGroups = paths.filter { it.startsWith("res/drawable-xxhdpi/") &&
      !it.endsWith('/') && it.count { c -> c == '/' } == 3 }
      .groupBy { it.split('/')[2] }
    val nightGroups = paths.filter { it.startsWith("nightmode/res/drawable-xxhdpi/") &&
      !it.endsWith('/') && it.count { c -> c == '/' } == 4 }
      .groupBy { it.split('/')[3] }
    val protectedNames = hashSetOf<String>()
    for (path in paths) {
      when {
        path.startsWith("animating_icons/") ->
          path.split('/', limit = 3).getOrNull(1)?.let(protectedNames::add)
        path.startsWith("nightmode/fancy_icons/") ->
          path.split('/', limit = 4).getOrNull(2)?.let(protectedNames::add)
      }
    }
    val staticAnimatingNames = hashSetOf<String>()
    for ((name, groupPaths) in animatingGroups) {
      check()
      if (!enabled || isLiveDynamicAnimatingIcon(name, groupPaths, read)) {
        protectedNames += name
      } else {
        staticAnimatingNames += name
      }
    }
    // Single-activity foreign-class packages (e.g. com.neoruaa.meilox#com.ljyh.mei.MainActivity,
    // com.peetzweg.opendisplay#app.opendisplay.android.ui.MainActivity) need a package-name
    // MAML root (`fancy_icons/<pkg>/`) so HyperOS Launcher, SystemUI, and Share resolve Monet.
    val foreignPackageRoots = buildMap {
      val byPackage = targets.filter { it.className != null }.distinct().groupBy { it.packageName }
      for ((pkg, components) in byPackage) {
        if (components.size != 1) continue
        val activityName = nativeLauncherActivityName(components.single()) ?: continue
        if ('#' in activityName && validNativeIconName(pkg)) put(activityName, pkg)
      }
    }
    val shape = IconMaskPolicy.fromConfig(read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES))
    val paddingCoverageCache = ConcurrentHashMap<Int, IntArray>()
    fun paddingCoverage(size: Int): IntArray? {
      val mask = shape ?: return null
      return paddingCoverageCache.computeIfAbsent(size) { dim ->
        check()
        val bitmap = Bitmap.createBitmap(dim, dim, Bitmap.Config.ARGB_8888)
        val pixels = try {
          Canvas(bitmap).drawPath(mask.pathForBounds(Rect(0, 0, dim, dim)),
            Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
          IntArray(dim * dim).also { bitmap.getPixels(it, 0, dim, 0, 0, dim, dim) }
        } finally { bitmap.recycle() }
        for (index in pixels.indices) pixels[index] = pixels[index] ushr 24
        pixels
      }
    }
    fun compositeLayerBytes(rawLayers: List<ByteArray>, nativeViewport: Boolean, wantForeground: Boolean): NativePair? {
      if (rawLayers.isEmpty()) return null
      val layers = ArrayList<Bitmap>(rawLayers.size)
      try {
        for (raw in rawLayers) {
          val png = ImportedStaticPng.normalizeNearlySquare(raw, check = check) ?: return null
          layers += BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        }
        val size = layers.first().width
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
          val bounds = Rect(0, 0, size, size)
          val canvas = Canvas(output)
          val drawBounds = if (nativeViewport) NativeLayerViewport.bounds(bounds) else bounds
          val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
          layers.forEach { check(); canvas.drawBitmap(it, null, drawBounds, paint) }
          val clipped = IconMaskPolicy.clip(output, shape)
          var dayPixels: IntArray? = null
          val image = try {
            if (wantForeground) {
              dayPixels = IntArray(size * size).also { clipped.getPixels(it, 0, size, 0, 0, size, size) }
            }
            ByteArrayOutputStream().also {
              check()
              check(clipped.compress(Bitmap.CompressFormat.PNG, 100, it))
            }.toByteArray()
          } finally { if (clipped !== output) clipped.recycle() }
          val foreground = if (wantForeground && layers.size >= 2) {
            output.eraseColor(0)
            for (layer in layers.drop(1)) { check(); canvas.drawBitmap(layer, null, drawBounds, paint) }
            val clippedFg = IconMaskPolicy.clip(output, shape)
            try {
              IntArray(size * size).also { clippedFg.getPixels(it, 0, size, 0, 0, size, size) }
            } finally { if (clippedFg !== output) clippedFg.recycle() }
          } else null
          return NativePair(image, foreground, dayPixels, size)
        } finally { output.recycle() }
      } finally { layers.forEach(Bitmap::recycle) }
    }
    fun readLayerBytes(layerPaths: List<String>, nativeViewport: Boolean): LayerInput? {
      if (layerPaths.isEmpty()) return null
      val raw = ArrayList<ByteArray>(layerPaths.size)
      for (layerPath in layerPaths) {
        raw += read(layerPath, MAX_IMAGE) ?: return null
      }
      return LayerInput(raw, nativeViewport)
    }
    fun readNativePairInput(name: String, prefix: String): LayerInput? =
      readLayerBytes((0..1).map { "${prefix}res/drawable-xxhdpi/$name/$it.png" }, nativeViewport = true)
    fun readAnimatingQuietInput(name: String, prefix: String): LayerInput? {
      val base = "${prefix}layer_animating_icons/$name/"
      val config = read(base + "config.xml", 64 * 1024) ?: return null
      val availableLayers = (0 until NativeLayerConfig.MAX_LAYERS)
        .map(Int::toString).filterTo(linkedSetOf()) { layer ->
          "$base$layer/quiet/quietImage.png" in paths || "$base$layer/fancy/manifest.xml" in paths
        }
      val layerConfig = try {
        NativeLayerConfig.parse(config, IconPackLimits(maxXmlBytes = 64 * 1024), check, availableLayers)
      } catch (_: IconPackException) { null } ?: return null
      for (quiet in layerConfig.quietSnapshots(base) { it in paths }) {
        readLayerBytes(quiet.paths, nativeViewport = quiet.nativeLayers)?.let { return it }
      }
      return null
    }
    val candidates = paths.mapNotNull { path ->
      flat.matchEntire(path)?.groupValues?.get(1)?.takeIf {
        validNativeIconName(it) && !excluded.containsName(it) &&
          !it.startsWith("icon_") && !it.endsWith(".9")
      }?.let { it to path }
    }.groupBy({ it.first }, { it.second }).toMutableMap()
    val layeredNames = if (enabled) fancyGroups.keys + nativeGroups.keys + staticAnimatingNames else generatedPaletteNames
    for (name in layeredNames) {
      if (validNativeIconName(name) && !excluded.containsName(name)) candidates.putIfAbsent(name, emptyList())
    }
    val writtenPackageRoots = hashSetOf<String>()
    val pairTemplates = linkedMapOf<Template, NativeMamlPair?>()
    val maskPlateCache = ConcurrentHashMap<Int, Pair<IntArray, ByteArray>>()
    fun encodeMaskPng(colors: IntArray, size: Int): ByteArray {
      check()
      val mask = Bitmap.createBitmap(colors, size, size, Bitmap.Config.ARGB_8888)
      return try {
        ByteArrayOutputStream().also {
          check(mask.compress(Bitmap.CompressFormat.PNG, 100, it))
        }.toByteArray()
      } finally { mask.recycle() }
    }
    fun maskPlateFor(size: Int, maskAlpha: IntArray): Pair<IntArray, ByteArray>? {
      maskPlateCache[size]?.let { return it }
      val platePixels = IntArray(maskAlpha.size) { i ->
        if (i % size == 0) check()
        (maskAlpha[i] shl 24) or 0x00ffffff
      }
      if (!GeneratedIconPng.hasAlphaMaskPixels(platePixels)) return null
      val encoded = encodeMaskPng(platePixels, size)
      val entry = platePixels to encoded
      return maskPlateCache.putIfAbsent(size, entry) ?: entry
    }
    fun pngSizeOrNull(bytes: ByteArray): Int? {
      val dims = GeneratedIconPng.peekPngDimensions(bytes)
      if (dims != null) {
        return dims.first.takeIf { it in 32..512 && dims.second == it }
      }
      val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
      BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
      return bounds.outWidth.takeIf {
        it in 32..512 && bounds.outHeight == it && bounds.outMimeType == "image/png"
      }
    }
    fun processItem(item: MonetWorkItem): MonetWorkResult? {
      check()
      val nativeDay = item.dayLayerInput?.let { compositeLayerBytes(it.rawLayers, it.nativeViewport, wantForeground = true) }
      val sourceDay = nativeDay?.image ?: item.sourceDay ?: return null
      val nativeNight = item.nightLayerInput?.let { compositeLayerBytes(it.rawLayers, it.nativeViewport, wantForeground = false) }
      val sourceNight = nativeNight?.image ?: item.sourceNight ?: sourceDay
      val day = if (nativeDay != null) sourceDay
        else ImportedStaticPng.normalizeNearlySquare(sourceDay, check = check) ?: return null
      val night = if (sourceNight === sourceDay) day
        else if (nativeNight != null) sourceNight
        else ImportedStaticPng.normalizeNearlySquare(sourceNight, check = check) ?: return null
      val size = if (nativeDay != null && nativeDay.daySize in 32..512) nativeDay.daySize
        else pngSizeOrNull(day) ?: return null
      if (night !== day && pngSizeOrNull(night) != size) return null

      val pixels: IntArray
      if (nativeDay?.dayPixels != null && nativeDay.daySize == size) {
        pixels = nativeDay.dayPixels
      } else {
        val bitmap = BitmapFactory.decodeByteArray(day, 0, day.size) ?: return null
        pixels = try {
          if (bitmap.width != size || bitmap.height != size) return null
          IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
        } finally { bitmap.recycle() }
      }

      val maskAlpha = paddingCoverage(size)
      var reuseMaskPlatePng: ByteArray? = null
      val plate by lazy {
        if (maskAlpha != null) {
          var matchesMask = true
          for (i in pixels.indices) {
            if (i % size == 0) check()
            if ((pixels[i] ushr 24) < maskAlpha[i]) {
              matchesMask = false
              break
            }
          }
          if (matchesMask) {
            val cached = maskPlateFor(size, maskAlpha)
            if (cached != null) {
              reuseMaskPlatePng = cached.second
              cached.first
            } else IntArray(pixels.size) { i ->
              if (i % size == 0) check()
              (maskAlpha[i] shl 24) or 0x00ffffff
            }
          } else {
            IntArray(pixels.size) { i ->
              if (i % size == 0) check()
              val alpha = minOf(pixels[i] ushr 24, maskAlpha[i])
              (alpha shl 24) or 0x00ffffff
            }
          }
        } else {
          GenericMonetMask.background(pixels, size, check)
        }
      }
      val officialMask = if (item.isShieldedOriginal && context != null && item.officialTarget != null) {
        OriginalAppIcons.renderMonochromeMask(context, item.officialTarget, size, dark = false, check = check)
      } else null
      val foreground: IntArray
      val actuallyInset: Boolean
      if (officialMask != null) {
        foreground = try {
          IntArray(size * size).also { officialMask.getPixels(it, 0, size, 0, 0, size, size) }
        } finally { officialMask.recycle() }
        actuallyInset = false
      } else {
        val extracted = nativeDay?.foreground?.let {
          GenericMonetMask.layeredForeground(it, pixels, plate, size, check)
        } ?: GenericMonetMask.foreground(pixels, size, plate, check) ?: return null
        foreground = if (insetFullBleed)
          GenericMonetMask.insetFullBleed(extracted, size, maskAlpha, check) else extracted
        actuallyInset = insetFullBleed && foreground !== extracted
      }
      if (!GeneratedIconPng.hasAlphaMaskPixels(foreground)) return null
      val platePixels = plate
      if (reuseMaskPlatePng == null && !GeneratedIconPng.hasAlphaMaskPixels(platePixels)) return null
      val maskPng = encodeMaskPng(foreground, size)
      val platePng = reuseMaskPlatePng ?: encodeMaskPng(platePixels, size)
      return MonetWorkResult(item.name, size, day, night, maskPng, platePng, item.isShieldedOriginal, actuallyInset)
    }

    var modified = false
    var processed = 0
    val candidateList = candidates.entries.toList()
    val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
    val useParallel = enabled && candidateList.size >= workers * 2
    val batchSize = if (useParallel) workers * 4 else 1
    val pool = if (useParallel) {
      Executors.newFixedThreadPool(workers) { r ->
        Thread(r, "KeiHomeMonetWorker").apply { isDaemon = true }
      }
    } else null
    try {
      var cursor = 0
      while (cursor < candidateList.size) {
        check()
        val batchEnd = minOf(cursor + batchSize, candidateList.size)
        val batchItems = ArrayList<MonetWorkItem>(batchEnd - cursor)
        for (idx in cursor until batchEnd) {
          check()
          val (name, variants) = candidateList[idx]
          val root = "fancy_icons/$name/"
          if (name in protectedNames || name in writtenPackageRoots) {
            onProgress(++processed, candidateList.size)
            continue
          }
          val manifest = read(root + "manifest.xml", 64 * 1024)
          if (manifest == null && name in fancyGroups) {
            onProgress(++processed, candidateList.size)
            continue
          }
          if (insetFullBleed && name in generatedPaletteNames && manifest != null &&
            fancyGroups[name].orEmpty().all { it in setOf(
              root + "manifest.xml", root + "day.png", root + "night.png", root + "mask.png", root + "bg.png") }) {
            val padded = insetGeneratedPalette(name, manifest, read, ::paddingCoverage, check)
            if (padded != null) {
              writeEntries(mapOf(root + "mask.png" to padded))
              provenance?.inset?.add(name)
              modified = true
              onProgress(++processed, candidateList.size)
              continue
            }
          }
          if (!enabled) {
            onProgress(++processed, candidateList.size)
            continue
          }
          val pair = if (manifest != null) {
            val key = Template(manifest)
            val parsed = if (pairTemplates.containsKey(key)) pairTemplates[key]
            else try {
              NativeMamlPair.parse(manifest, check)
            } catch (_: IconPackException) {
              null
            }.also { result ->
              if (pairTemplates.size == 32) pairTemplates.remove(pairTemplates.keys.first())
              pairTemplates[key] = result
            }
            if (parsed == null) {
              onProgress(++processed, candidateList.size)
              continue
            }
            parsed
          } else null
          if (pair != null && fancyGroups[name].orEmpty().any {
              it !in setOf(root + "manifest.xml", root + pair.light, root + pair.dark) }) {
            onProgress(++processed, candidateList.size)
            continue
          }
          val path = variants.sorted().firstOrNull { "xxhdpi" in it } ?: variants.sorted().firstOrNull()
          val useNativePair = pair == null && name in nativeGroups &&
            nativeGroups[name]!!.toSet() == (0..1).map { "res/drawable-xxhdpi/$name/$it.png" }.toSet()
          if (pair == null && name in nativeGroups && !useNativePair) {
            onProgress(++processed, candidateList.size)
            continue
          }
          if (pair == null && nightGroups[name]?.any {
              it !in (0..1).map { index -> "nightmode/res/drawable-xxhdpi/$name/$index.png" }
            } == true) {
            onProgress(++processed, candidateList.size)
            continue
          }
          val dayLayerInput = when {
            useNativePair -> readNativePairInput(name, "") ?: run {
              onProgress(++processed, candidateList.size)
              continue
            }
            pair == null && name in staticAnimatingNames -> readAnimatingQuietInput(name, "")
            else -> null
          }
          val sourceDay = if (dayLayerInput != null) null else {
            read(pair?.let { root + it.light } ?: path ?: run {
              onProgress(++processed, candidateList.size)
              continue
            }, MAX_IMAGE) ?: run {
              onProgress(++processed, candidateList.size)
              continue
            }
          }
          val nightPath = pair?.let { root + it.dark } ?: path?.let { "nightmode/$it" }
          val nightLayerInput = when {
            pair == null && name in nightGroups -> readNativePairInput(name, "nightmode/")
            pair == null && name in staticAnimatingNames -> readAnimatingQuietInput(name, "nightmode/")
            else -> null
          }
          val sourceNight = if (nightLayerInput != null) null else nightPath?.let { read(it, MAX_IMAGE) }
          val isShieldedOriginal = name in shieldedOriginalNames
          batchItems += MonetWorkItem(
            name = name,
            sourceDay = sourceDay,
            sourceNight = sourceNight,
            dayLayerInput = dayLayerInput,
            nightLayerInput = nightLayerInput,
            isShieldedOriginal = isShieldedOriginal,
            officialTarget = if (isShieldedOriginal) targetByName[name] else null,
          )
        }

        val results: List<MonetWorkResult?> = if (pool != null && batchItems.size > 1) {
          val futures = batchItems.map { item -> pool.submit(Callable { processItem(item) }) }
          try {
            futures.map { future ->
              check()
              try {
                future.get()
              } catch (e: ExecutionException) {
                throw e.cause ?: e
              }
            }
          } catch (failure: Throwable) {
            futures.forEach { it.cancel(true) }
            throw failure
          }
        } else {
          batchItems.map { processItem(it) }
        }

        for (res in results) {
          onProgress(++processed, candidateList.size)
          if (res == null) continue
          val name = res.name
          if (name in writtenPackageRoots) continue
          val root = "fancy_icons/$name/"
          val dayFallback = "res/drawable-xxhdpi/$name.png"
          val nightFallback = "nightmode/$dayFallback"
          val includeFlat = dayFallback in paths || nightFallback in paths
          val layers = try {
            NativePaletteIcon.entriesPrevalidated(
              nativeName = name,
              size = res.size,
              lightPng = res.day,
              darkPng = res.night,
              monochromePng = res.maskPng,
              backgroundMaskPng = res.platePng,
              includeFlatFallbacks = includeFlat,
            )
          } catch (_: IllegalArgumentException) { continue }
          val pkgRoot = foreignPackageRoots[name]
          var mirroredPkgRoot: String? = null
          if (pkgRoot != null && pkgRoot != name && pkgRoot !in writtenPackageRoots &&
            pkgRoot !in protectedNames && !excluded.containsName(pkgRoot) &&
            pkgRoot !in fancyGroups && (pkgRoot !in candidates || pkgRoot in staticAnimatingNames)) {
            val mirrored = try {
              NativePaletteIcon.entriesPrevalidated(
                nativeName = pkgRoot,
                size = res.size,
                lightPng = res.day,
                darkPng = res.night,
                monochromePng = res.maskPng,
                backgroundMaskPng = res.platePng,
                includeFlatFallbacks = true,
              )
            } catch (_: IllegalArgumentException) { null }
            if (mirrored != null) {
              layers.putAll(mirrored)
              mirroredPkgRoot = pkgRoot
              writtenPackageRoots += pkgRoot
              if (res.isShieldedOriginal || pkgRoot in shieldedOriginalNames) {
                provenance?.uncovered?.add(pkgRoot)
              } else {
                provenance?.synthesized?.add(pkgRoot)
              }
              if (res.actuallyInset) provenance?.inset?.add(pkgRoot)
            }
          }
          val replacedNow = buildList {
            fancyGroups[name]?.let(::addAll)
            animatingGroups[name]?.let(::addAll)
            mirroredPkgRoot?.let { animatingGroups[it]?.let(::addAll) }
          }
          replacedFancyPaths.addAll(replacedNow)
          onReplaced(replacedNow, layers.keys)
          writeEntries(layers)
          writtenPackageRoots += name
          if (res.isShieldedOriginal) {
            provenance?.uncovered?.add(name)
          } else {
            provenance?.synthesized?.add(name)
          }
          if (res.actuallyInset) provenance?.inset?.add(name)
          modified = true
        }
        cursor = batchEnd
      }
    } finally {
      pool?.shutdownNow()
    }
    onProgress(candidateList.size, candidateList.size)
    return modified
  }

  /**
   * Protects live-data dynamic icons (Clock, Calendar, Weather, or any animating manifest
   * referencing live system variables) while allowing static bounce-only `layer_animating_icons`
   * (Telegram, WeChat, QQ, music/map apps, etc.) to participate in Monet completion.
   */
  internal fun isLiveDynamicAnimatingIcon(
    name: String,
    groupPaths: List<String>,
    read: (String, Int) -> ByteArray?,
  ): Boolean {
    val pkg = name.substringBefore('#')
    if (LIVE_DYNAMIC_PREFIXES.any { pkg == it || pkg.startsWith("$it.") }) return true
    for (path in groupPaths) {
      if (!path.endsWith(".xml") || path.endsWith("/config.xml")) continue
      val xml = read(path, 64 * 1024)?.toString(Charsets.UTF_8) ?: continue
      if (LIVE_MAML_MARKERS.any { xml.contains(it, ignoreCase = true) }) return true
    }
    return false
  }

  private val LIVE_DYNAMIC_PREFIXES = listOf(
    "com.android.deskclock",
    "com.android.calendar",
    "com.xiaomi.calendar",
    "com.miui.weather2",
  )

  private val LIVE_MAML_MARKERS = listOf(
    "ContentProviderBinder",
    "VariableBinders",
    "#hour",
    "#minute",
    "#second",
    "#date",
    "#day_of_week",
    "#year",
    "#month",
    "#weather",
    "time_format",
  )

  private fun insetGeneratedPalette(name: String, manifest: ByteArray,
    read: (String, Int) -> ByteArray?, coverage: (Int) -> IntArray?, check: () -> Unit): ByteArray? {
    val root = "fancy_icons/$name/"
    val day = read(root + "day.png", MAX_IMAGE) ?: return null
    val night = read(root + "night.png", MAX_IMAGE) ?: day
    val mask = read(root + "mask.png", MAX_IMAGE) ?: return null
    val background = read(root + "bg.png", MAX_IMAGE) ?: return null
    if (!NativePaletteIcon.recognizes(name, manifest, day, night, mask, background)) return null
    val size = GeneratedIconPng.squareSize(mask)
    check()
    val bitmap = BitmapFactory.decodeByteArray(mask, 0, mask.size) ?: return null
    try {
      val pixels = IntArray(size * size)
      bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
      val padded = GenericMonetMask.insetFullBleed(pixels, size, coverage(size), check)
      if (padded === pixels) return null
      val output = Bitmap.createBitmap(padded, size, size, Bitmap.Config.ARGB_8888)
      return try {
        check()
        ByteArrayOutputStream().also {
          require(output.compress(Bitmap.CompressFormat.PNG, 100, it))
        }.toByteArray().also { check() }
      } finally { output.recycle() }
    } finally { bitmap.recycle() }
  }

  /**
   * Generates native palette fallbacks ONLY for installed launcher apps that are neither covered
   * by the theme archive NOR already providing a usable native Android `<monochrome>` layer.
   * Apps with a verified official `<monochrome>` layer stay native (zero redundant rasterization,
   * zero ZIP bloat, live app-update tracking) and are tinted directly by HyperOS Launcher's native
   * monochrome path (unlocked via KeiHome's monochrome gate + MonetResourcePolicy) and KeiHome's
   * cross-surface renderers.
   */
  internal fun applyUncoveredInstalled(
    context: Context,
    paths: Set<String>,
    read: (String, Int) -> ByteArray?,
    writeEntries: (Map<String, ByteArray>) -> Unit,
    targets: List<IconPackComponent>,
    excluded: PreservedIconResources,
    insetFullBleed: Boolean = false,
    writtenNames: MutableSet<String>? = null,
    provenance: ProvenanceRecorder? = null,
    check: () -> Unit = {},
  ): Boolean {
    check()
    if (targets.isEmpty()) return false
    val coveredOwners = hashSetOf<String>()
    for (path in paths) {
      val owner = CustomIconResources.owner(path)
      if (owner != null) coveredOwners += owner
    }
    val shape = IconMaskPolicy.fromConfig(read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES))
      ?: OriginalIconShape.mask
    val size = 192
    val maskAlpha = run {
      val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
      val pixels = try {
        Canvas(bitmap).drawPath(shape.pathForBounds(Rect(0, 0, size, size)),
          Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.WHITE })
        IntArray(size * size).also { bitmap.getPixels(it, 0, size, 0, 0, size, size) }
      } finally { bitmap.recycle() }
      for (i in pixels.indices) pixels[i] = pixels[i] ushr 24
      pixels
    }
    fun encodePng(bitmap: Bitmap): ByteArray {
      check()
      return ByteArrayOutputStream().also {
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
      }.toByteArray()
    }
    fun encodeMask(colors: IntArray): ByteArray {
      check()
      val mask = Bitmap.createBitmap(colors, size, size, Bitmap.Config.ARGB_8888)
      return try { encodePng(mask) } finally { mask.recycle() }
    }

    val targetsByPackage = targets.filter { it.className != null }.distinct().groupBy { it.packageName }
    val written = hashSetOf<String>()
    var modified = false
    for (target in targets) {
      check()
      if (excluded.containsName(target.packageName)) continue
      if (LIVE_DYNAMIC_PREFIXES.any { target.packageName == it || target.packageName.startsWith("$it.") }) continue
      // Only inspect and emit package-owned names (pkg#foreignClass, pkg.Activity, pkg).
      // Never include bare foreign class names (e.g. org.telegram.messenger.DefaultIcon on
      // org.telegram.messenger.beta), which belong to another package and would collide.
      val ownedAliases = listOfNotNull(
        nativeLauncherActivityName(target),
        target.packageName,
      ).distinct().filter(::validNativeIconName)
      if (ownedAliases.isEmpty()) continue
      if (ownedAliases.any { it in coveredOwners || excluded.containsName(it) }) continue
      val packageTargets = targetsByPackage[target.packageName].orEmpty()
      val namesToWrite = if (packageTargets.size > 1) {
        listOfNotNull(nativeLauncherActivityName(target)?.takeIf(::validNativeIconName))
      } else {
        ownedAliases
      }.filterNot { it in written }
      if (namesToWrite.isEmpty()) continue

      // Skip uncovered apps that already ship a usable official Android <monochrome> layer:
      // they adapt to Monet natively without redundant PNG rasterization, MAML wrapping, or inset.
      val officialMonochrome = OriginalAppIcons.renderMonochromeMask(context, target, 128, dark = false, check = check)
      if (officialMonochrome != null) {
        officialMonochrome.recycle()
        continue
      }

      val dayBitmap = OriginalAppIcons.render(context, target, size, dark = false, check = check, mask = shape)
        ?: continue
      val nightBitmap = OriginalAppIcons.render(context, target, size, dark = true, check = check, mask = shape)
      try {
        val dayPixels = IntArray(size * size).also { dayBitmap.getPixels(it, 0, size, 0, 0, size, size) }
        val plate = IntArray(dayPixels.size) { i ->
          if (i % size == 0) check()
          (minOf(dayPixels[i] ushr 24, maskAlpha[i]) shl 24) or 0x00ffffff
        }
        val fgBitmap = OriginalAppIcons.renderAdaptiveForeground(context, target, size, dark = false, mask = shape, check = check)
        val layered = if (fgBitmap != null) {
          try {
            val fgPixels = IntArray(size * size).also { fgBitmap.getPixels(it, 0, size, 0, 0, size, size) }
            GenericMonetMask.layeredForeground(fgPixels, dayPixels, plate, size, check)
          } finally { fgBitmap.recycle() }
        } else null
        val extracted = layered ?: GenericMonetMask.foreground(dayPixels, size, plate, check) ?: continue
        val foreground = if (insetFullBleed)
          GenericMonetMask.insetFullBleed(extracted, size, maskAlpha, check) else extracted
        val actuallyInset = insetFullBleed && foreground !== extracted
        val dayBytes = encodePng(dayBitmap)
        val nightBytes = if (nightBitmap != null && !nightBitmap.sameAs(dayBitmap)) encodePng(nightBitmap) else dayBytes
        val maskBytes = encodeMask(foreground)
        val plateBytes = encodeMask(plate)
        val entries = linkedMapOf<String, ByteArray>()
        for (name in namesToWrite) {
          val generated = try {
            NativePaletteIcon.entries(name, dayBytes, nightBytes, maskBytes, plateBytes)
          } catch (_: IllegalArgumentException) { continue }
          entries.putAll(generated)
          written += name
          writtenNames?.add(name)
          provenance?.uncovered?.add(name)
          if (actuallyInset) provenance?.inset?.add(name)
          coveredOwners += name
        }
        if (entries.isEmpty()) continue
        writeEntries(entries)
        modified = true
      } finally {
        dayBitmap.recycle()
        nightBitmap?.recycle()
      }
    }
    return modified
  }
}
