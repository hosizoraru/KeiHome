package os.kei.hyper.home.iconpack

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.LightingColorFilter
import android.graphics.Paint
import android.graphics.Rect
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.monet.MonetCandidatePlanner
import os.kei.hyper.home.iconpack.perfect.PerfectDynamicNight
import os.kei.hyper.home.iconpack.perfect.PerfectDynamicNightRenderer
import os.kei.hyper.home.iconpack.perfect.PerfectDynamicNightSwitch
import os.kei.hyper.home.iconpack.perfect.PerfectIconBlob
import os.kei.hyper.home.iconpack.perfect.PerfectIconFormat
import os.kei.hyper.home.iconpack.perfect.PerfectNightEngine
import os.kei.hyper.home.iconpack.perfect.PerfectNightScene
import os.kei.hyper.home.iconpack.perfect.PerfectStaticNightRenderer

/** Publishes archive and uncovered launcher night artwork before Monet. */
internal object PublishedDarkIconDimming {
  private const val MAX_IMAGE_BYTES = 4 * 1024 * 1024
  private const val MAX_MANIFEST_BYTES = 64 * 1024
  private const val COMPOSITE_SIZE = 192

  internal data class Result(
    val modified: Boolean,
    val dimmedArchiveNames: Set<String>,
    val dimmedUncoveredNames: Set<String>,
    val dimmedAnimatingNames: Set<String> = emptySet(),
    val flattenedForegrounds: Map<String, ByteArray> = emptyMap(),
  )

  internal enum class ArchiveEntryKind {
    FLAT,
    DAY_NIGHT_SELECTOR,
    PALETTE_SELECTOR,
    NATIVE_STATIC_PAIR,
    STATIC_ANIMATING,
  }

  internal data class ArchiveCandidate(
    val name: String,
    val kind: ArchiveEntryKind,
    val groupPaths: List<String> = emptyList(),
  )

  // ColorOS's default-style night filter multiplies RGB by floor(255 * 0.84) / 255 = 214/255.
  fun nightDimmingPaint(): Paint = Paint().apply {
    colorFilter = LightingColorFilter(IconPackAppearance.DIM_COLOR_MULTIPLY, 0)
  }

  fun dimPngBytes(bytes: ByteArray, paint: Paint = nightDimmingPaint()): ByteArray {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error("Cannot decode exported icon")
    return try {
      val cs = bitmap.colorSpace ?: ColorSpace.get(ColorSpace.Named.SRGB)
      val dimmed = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888, true, cs)
      dimmed.density = bitmap.density
      try {
        Canvas(dimmed).drawBitmap(bitmap, 0f, 0f, paint)
        ByteArrayOutputStream().use { buffer ->
          check(dimmed.compress(Bitmap.CompressFormat.PNG, 100, buffer))
          buffer.toByteArray()
        }
      } finally {
        dimmed.recycle()
      }
    } finally {
      bitmap.recycle()
    }
  }

  /**
   * Pure-JVM candidate planner separating archive indexing and live/authored icon protection from
   * Android bitmap dimming.
   */
  internal fun planArchiveCandidates(
    paths: Set<String>,
    excluded: PreservedIconResources,
    read: (String, Int) -> ByteArray?,
    check: () -> Unit = {},
  ): List<ArchiveCandidate> {
    val fancyGroups = paths.filter { it.startsWith("fancy_icons/") }
      .groupBy { it.split('/', limit = 3)[1] }
    val animatingGroups = paths.filter {
      it.startsWith("layer_animating_icons/") || it.startsWith("nightmode/layer_animating_icons/")
    }.groupBy { it.removePrefix("nightmode/").split('/', limit = 3)[1] }
    val nativeDayPairs = paths.filter {
      it.startsWith("res/drawable-xxhdpi/") && !it.endsWith('/') && it.count { c -> c == '/' } == 3
    }.groupBy { it.split('/')[2] }
    val flatPaths = paths.mapNotNull { path ->
      MonetCandidatePlanner.FLAT_DRAWABLE_PATTERN.matchEntire(path)?.let { it.groupValues[1] to path }
    }.groupBy({ it.first }, { it.second })

    fun variants(name: String) = flatPaths[name].orEmpty()
      .sortedWith(compareBy({ !it.startsWith("res/drawable-xxhdpi/") }, { it }))

    val protectedNames = hashSetOf<String>()
    for (path in paths) {
      when {
        path.startsWith("animating_icons/") ->
          path.split('/', limit = 3).getOrNull(1)?.let(protectedNames::add)
        path.startsWith("nightmode/fancy_icons/") ->
          path.split('/', limit = 4).getOrNull(2)?.let(protectedNames::add)
      }
    }

    val allNames = linkedSetOf<String>()
    allNames.addAll(fancyGroups.keys)
    allNames.addAll(flatPaths.keys)
    allNames.addAll(nativeDayPairs.keys)
    allNames.addAll(animatingGroups.keys)

    val planned = ArrayList<ArchiveCandidate>()
    for (name in allNames) {
      check()
      if (!validNativeIconName(name) || name in protectedNames || excluded.containsName(name)) continue
      if (name.startsWith("icon_") || name.endsWith(".9")) continue

      val fancy = fancyGroups[name]
      if (fancy != null) {
        val root = "fancy_icons/$name/"
        val manifest = read(root + "manifest.xml", MAX_MANIFEST_BYTES) ?: continue
        if (NativeColorOsDynamicIcon.kindOfManifest(manifest) != null ||
          NativeAppleDynamicIcon.kindOfManifest(manifest) != null) {
          continue
        }
        val hasMask = (root + "mask.png") in paths && (root + "bg.png") in paths
        if (hasMask) {
          val allowed = setOf(root + "manifest.xml", root + "day.png", root + "night.png", root + "mask.png", root + "bg.png")
          if (fancy.all { it in allowed } && NativePaletteIcon.isKnownManifest(manifest)) {
            planned += ArchiveCandidate(name, ArchiveEntryKind.PALETTE_SELECTOR, fancy + variants(name))
          }
          continue
        }
        val allowedPair = setOf(root + "manifest.xml", root + "day.png", root + "night.png")
        if (fancy.all { it in allowedPair } &&
          runCatching { NativeMamlPair.parse(manifest, check) }.getOrNull() != null) {
          planned += ArchiveCandidate(name, ArchiveEntryKind.DAY_NIGHT_SELECTOR, fancy + variants(name))
        }
        continue
      }

      val animating = animatingGroups[name]
      if (animating != null) {
        if (!MonetCandidatePlanner.isLiveDynamicAnimatingIcon(name, animating, read)) {
          planned += ArchiveCandidate(name, ArchiveEntryKind.STATIC_ANIMATING, animating)
        }
        continue
      }

      if (name in flatPaths.keys) {
        planned += ArchiveCandidate(name, ArchiveEntryKind.FLAT, variants(name))
        continue
      }

      val pairFiles = nativeDayPairs[name]?.toSet()
      if (pairFiles == setOf("res/drawable-xxhdpi/$name/0.png", "res/drawable-xxhdpi/$name/1.png")) {
        planned += ArchiveCandidate(name, ArchiveEntryKind.NATIVE_STATIC_PAIR)
      }
    }
    return planned
  }

  fun apply(
    context: Context,
    config: DarkIconDimmingConfig,
    paths: Set<String>,
    read: (String, Int) -> ByteArray?,
    writeEntries: (Map<String, ByteArray>) -> Unit,
    targets: List<IconPackComponent>,
    excluded: PreservedIconResources,
    darkAdaptedNames: Set<String> = emptySet(),
    nativelyDimmedNames: Set<String> = emptySet(),
    hasLegacyShapeStyle: Boolean = false,
    allowNightmodeAnimatingMirror: Boolean = true,
    collectFlattenedForegrounds: Boolean = true,
    onReplaced: (Collection<String>, Set<String>) -> Unit = { _, _ -> },
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    check: () -> Unit = {},
  ): Result {
    if (!config.enabled) return Result(false, emptySet(), emptySet())
    check()
    val configBytes = read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES)
    val archiveShape = if (hasLegacyShapeStyle) null else IconMaskPolicy.fromConfig(configBytes)
    val shape = archiveShape ?: OriginalIconShape.mask
    val archiveCandidates = planArchiveCandidates(paths, excluded, read, check)
    val uncoveredTargets = MonetCandidatePlanner.planUncoveredTargets(paths, targets, excluded, check)
    val totalWork = archiveCandidates.size + uncoveredTargets.size
    if (totalWork == 0) return Result(false, emptySet(), emptySet())

    var done = 0
    onProgress(0, totalWork)
    val flattenedForegrounds = mutableMapOf<String, ByteArray>()
    val cache = if (config.isAdaptive) context.cacheDir?.resolve("semantic-dark-icons") else null
    val dimmedArchiveNames = linkedSetOf<String>()
    val dimmedUncoveredNames = linkedSetOf<String>()
    val dimmedAnimatingNames = linkedSetOf<String>()
    val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
    val usePool = totalWork >= workers * 2
    val pool = if (usePool) {
      Executors.newFixedThreadPool(workers) { r ->
        Thread(r, "KeiHomeDimWorker").apply { isDaemon = true }
      }
    } else null

    try {
      // Phase A: Covered archive icons.
      val batchSize = if (usePool) workers * 4 else 1
      var cursor = 0
      while (cursor < archiveCandidates.size) {
        check()
        val end = minOf(cursor + batchSize, archiveCandidates.size)
        val inputs = ArrayList<PreparedArchiveItem>(end - cursor)
        for (i in cursor until end) {
          check()
          prepareArchiveItem(
            archiveCandidates[i], paths, read, darkAdaptedNames, nativelyDimmedNames, config, check,
          )?.let(inputs::add) ?: onProgress(++done, totalWork)
        }
        val results = if (pool != null && inputs.size > 1) {
          val futures = inputs.map { item ->
            pool.submit(Callable {
              check()
              processArchiveItem(item, archiveShape, config.isAdaptive, allowNightmodeAnimatingMirror,
                collectFlattenedForegrounds, cache, check)
            })
          }
          try {
            futures.map { f ->
              check()
              try { f.get() } catch (e: ExecutionException) { throw e.cause ?: e }
            }
          } catch (failure: Throwable) {
            futures.forEach { it.cancel(true) }
            throw failure
          }
        } else {
          inputs.map { item ->
            check()
            processArchiveItem(item, archiveShape, config.isAdaptive, allowNightmodeAnimatingMirror,
              collectFlattenedForegrounds, cache, check)
          }
        }
        for (output in results) {
          onProgress(++done, totalWork)
          if (output != null && output.entries.isNotEmpty()) {
            if (output.replacedPaths.isNotEmpty()) {
              onReplaced(output.replacedPaths, output.entries.keys)
            }
            writeEntries(output.entries)
            output.collectForeground(flattenedForegrounds)
            dimmedArchiveNames += output.name
            if (output.isStaticAnimating) dimmedAnimatingNames += output.name
          }
        }
        cursor = end
      }

      // Phase B: Uncovered installed launcher apps.
      cursor = 0
      while (cursor < uncoveredTargets.size) {
        check()
        val end = minOf(cursor + batchSize, uncoveredTargets.size)
        val slice = uncoveredTargets.subList(cursor, end)
        val results = if (pool != null && slice.size > 1) {
          val futures = slice.map { item ->
            pool.submit(Callable {
              check()
              processUncoveredItem(context, item, shape, config, check)
            })
          }
          try {
            futures.map { f ->
              check()
              try { f.get() } catch (e: ExecutionException) { throw e.cause ?: e }
            }
          } catch (failure: Throwable) {
            futures.forEach { it.cancel(true) }
            throw failure
          }
        } else {
          slice.map { item ->
            check()
            processUncoveredItem(context, item, shape, config, check)
          }
        }
        for (output in results) {
          onProgress(++done, totalWork)
          if (output != null && output.second.isNotEmpty()) {
            writeEntries(output.second)
            dimmedUncoveredNames.addAll(output.first)
          }
        }
        cursor = end
      }
    } finally {
      pool?.shutdownNow()
      try { pool?.awaitTermination(500, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
      }
      cache?.let(::trimCache)
    }
    onProgress(totalWork, totalWork)
    return Result(
      modified = dimmedArchiveNames.isNotEmpty() || dimmedUncoveredNames.isNotEmpty(),
      dimmedArchiveNames = dimmedArchiveNames,
      dimmedUncoveredNames = dimmedUncoveredNames,
      dimmedAnimatingNames = dimmedAnimatingNames,
      flattenedForegrounds = flattenedForegrounds,
    )
  }

  private sealed class PreparedArchiveItem(val name: String, val replacedPaths: List<String> = emptyList()) {
    class FlatOrSelector(
      name: String,
      val dayBytes: ByteArray,
      val nightBytes: ByteArray,
      val maskBytes: ByteArray?,
      val bgBytes: ByteArray?,
      val hadSelector: Boolean,
      val nightQuietPath: String? = null,
      val nightQuietBytes: ByteArray? = null,
      replacedPaths: List<String> = emptyList(),
    ) : PreparedArchiveItem(name, replacedPaths)

    class NativeStaticPair(
      name: String,
      val day0: ByteArray,
      val day1: ByteArray,
      val night0: ByteArray?,
      val night1: ByteArray?,
      replacedPaths: List<String>,
    ) : PreparedArchiveItem(name, replacedPaths)

    class StaticAnimating(
      name: String,
      val group: PerfectDynamicNight.Group,
      val originals: Map<String, ByteArray>,
      replacedPaths: List<String> = emptyList(),
    ) : PreparedArchiveItem(name, replacedPaths)

    class ExistingDarkAnimating(
      name: String,
      val darkPngs: Map<String, ByteArray>,
      replacedPaths: List<String>,
    ) : PreparedArchiveItem(name, replacedPaths)
  }

  internal class ProcessedArchiveItem(
    val name: String,
    val entries: Map<String, ByteArray>,
    val replacedPaths: List<String>,
    val isStaticAnimating: Boolean = false,
    private val foreground: ByteArray? = null,
  ) {
    fun collectForeground(destination: MutableMap<String, ByteArray>) {
      foreground?.let { destination[name] = it }
    }
  }

  internal fun flattenedPair(
    name: String, day: ByteArray, night: ByteArray, foreground: ByteArray?, replacedPaths: List<String>,
  ) = ProcessedArchiveItem(name, NativeDayNightIcon.entries(name, day, night), replacedPaths, foreground = foreground)

  internal fun protectedByAdaptation(name: String, darkAdaptedNames: Set<String>, config: DarkIconDimmingConfig) =
    name in darkAdaptedNames && !config.shouldDim(hasDedicatedDarkArtwork = true)

  private fun prepareArchiveItem(
    candidate: ArchiveCandidate,
    paths: Set<String>,
    read: (String, Int) -> ByteArray?,
    darkAdaptedNames: Set<String>,
    nativelyDimmedNames: Set<String>,
    config: DarkIconDimmingConfig,
    check: () -> Unit,
  ): PreparedArchiveItem? {
    val name = candidate.name
    if (name in nativelyDimmedNames || protectedByAdaptation(name, darkAdaptedNames, config)) return null
    return when (candidate.kind) {
      ArchiveEntryKind.FLAT,
      ArchiveEntryKind.DAY_NIGHT_SELECTOR,
      ArchiveEntryKind.PALETTE_SELECTOR -> {
        val root = "fancy_icons/$name/"
        val hasSelector = candidate.kind != ArchiveEntryKind.FLAT
        val variants = candidate.groupPaths.filter { MonetCandidatePlanner.FLAT_DRAWABLE_PATTERN.matches(it) }
        val dayBytes = read(root + "day.png", MAX_IMAGE_BYTES)
          ?: variants.firstNotNullOfOrNull { read(it, MAX_IMAGE_BYTES) } ?: return null
        val nightPath = (root + "night.png").takeIf { it in paths }
          ?: variants.firstNotNullOfOrNull { path -> "nightmode/$path".takeIf { it in paths } }
        val nightBytes = if (nightPath == null) dayBytes else read(nightPath, MAX_IMAGE_BYTES) ?: return null
        if (!config.shouldDim(pixelsDiffer(dayBytes, nightBytes))) return null
        val maskBytes = if (candidate.kind == ArchiveEntryKind.PALETTE_SELECTOR) {
          read(root + "mask.png", MAX_IMAGE_BYTES) ?: return null
        } else null
        val bgBytes = if (candidate.kind == ArchiveEntryKind.PALETTE_SELECTOR) {
          read(root + "bg.png", MAX_IMAGE_BYTES) ?: return null
        } else null
        val nightQuietPath = "nightmode/layer_animating_icons/$name/0/quiet/quietImage.png"
          .takeIf { candidate.kind == ArchiveEntryKind.DAY_NIGHT_SELECTOR && it in paths }
        val nightQuietBytes = nightQuietPath?.let { read(it, MAX_IMAGE_BYTES) ?: return null }
        if (config.isAdaptive && nightQuietBytes != null && pixelsDiffer(dayBytes, nightQuietBytes)) return null
        PreparedArchiveItem.FlatOrSelector(
          name = name,
          dayBytes = dayBytes,
          nightBytes = nightBytes,
          maskBytes = maskBytes,
          bgBytes = bgBytes,
          hadSelector = hasSelector,
          nightQuietPath = nightQuietPath,
          nightQuietBytes = nightQuietBytes,
          replacedPaths = if (hasSelector) candidate.groupPaths else emptyList(),
        )
      }

      ArchiveEntryKind.NATIVE_STATIC_PAIR -> {
        val day0Path = "res/drawable-xxhdpi/$name/0.png"
        val day1Path = "res/drawable-xxhdpi/$name/1.png"
        val night0Path = "nightmode/res/drawable-xxhdpi/$name/0.png"
        val night1Path = "nightmode/res/drawable-xxhdpi/$name/1.png"
        val day0 = read(day0Path, MAX_IMAGE_BYTES) ?: return null
        val day1 = read(day1Path, MAX_IMAGE_BYTES) ?: return null
        if (config.isAdaptive && ((night0Path in paths) != (night1Path in paths))) return null
        val hasNightPair = night0Path in paths && night1Path in paths
        val night0 = if (hasNightPair) read(night0Path, MAX_IMAGE_BYTES) ?: return null else null
        val night1 = if (hasNightPair) read(night1Path, MAX_IMAGE_BYTES) ?: return null else null
        val hasDedicatedDark = (night0 != null && night1 != null) &&
          (pixelsDiffer(day0, night0) || pixelsDiffer(day1, night1))
        if (!config.shouldDim(hasDedicatedDark)) return null
        val replaced = listOfNotNull(
          day0Path,
          day1Path,
          night0Path.takeIf { it in paths },
          night1Path.takeIf { it in paths },
        )
        PreparedArchiveItem.NativeStaticPair(name, day0, day1, night0, night1, replaced)
      }

      ArchiveEntryKind.STATIC_ANIMATING -> {
        val prefix = "layer_animating_icons/$name/"
        val hasNightFolder = candidate.groupPaths.any { it.startsWith("nightmode/") }
        val dayPaths = candidate.groupPaths.filterNot { it.startsWith("nightmode/") }
        val originals = linkedMapOf<String, ByteArray>()
        var hasInlineDarkMode = dayPaths.any { "/keihome_night/" in it }
        for (path in dayPaths) {
          check()
          val rel = path.removePrefix(prefix)
          val bytes = read(path, MAX_IMAGE_BYTES) ?: return null
          originals[rel] = bytes
          if (rel.endsWith(".xml")) {
            val xml = bytes.toString(Charsets.UTF_8)
            if (xml.contains("__darkmode", ignoreCase = true) || xml.contains("keihome_night", ignoreCase = true)) {
              hasInlineDarkMode = true
            }
          }
        }
        val hasDedicatedDark = hasNightFolder || hasInlineDarkMode
        if (!config.shouldDim(hasDedicatedDark)) return null
        if (hasDedicatedDark) {
          val darkPngPaths = collectExistingDarkAnimatingPngPaths(
            name = name,
            paths = candidate.groupPaths,
            read = { path, limit ->
              if (path.startsWith(prefix)) originals[path.removePrefix(prefix)] else read(path, limit)
            },
            check = check,
          )
          if (darkPngPaths.isEmpty()) return null
          val darkPngs = linkedMapOf<String, ByteArray>()
          for (path in darkPngPaths) {
            check()
            val bytes = if (path.startsWith(prefix)) originals[path.removePrefix(prefix)] else read(path, MAX_IMAGE_BYTES)
            darkPngs[path] = bytes ?: return null
          }
          return PreparedArchiveItem.ExistingDarkAnimating(name, darkPngs, darkPngs.keys.toList())
        }
        val blobs = originals.mapValues { (rel, bytes) ->
          PerfectIconBlob(rel, PerfectIconFormat.sha(bytes), bytes.size.toLong())
        }
        val group = PerfectDynamicNight.group(blobs, { originals.getValue(it.path) }, check) ?: return null
        PreparedArchiveItem.StaticAnimating(name, group, originals, dayPaths)
      }
    }
  }

  private fun processArchiveItem(
    item: PreparedArchiveItem,
    shape: NativeAdaptiveIconMask?,
    adaptive: Boolean,
    allowNightmodeAnimatingMirror: Boolean,
    collectFlattenedForegrounds: Boolean,
    cache: File?,
    check: () -> Unit,
  ): ProcessedArchiveItem? {
    return when (item) {
      is PreparedArchiveItem.FlatOrSelector -> {
        val day = ImportedStaticPng.normalizeNearlySquare(item.dayBytes, check = check) ?: return null
        val dimmedNight = if (adaptive) semanticFlat(day, cache, check) ?: return null else {
          val source = if (item.nightBytes === item.dayBytes) day
          else ImportedStaticPng.normalizeNearlySquare(item.nightBytes, check = check) ?: return null
          dimPngBytes(source)
        }
        if (!item.hadSelector && dimmedNight.contentEquals(day)) return null
        val baseEntries = runCatching {
          if (item.maskBytes != null && item.bgBytes != null) {
            NativePaletteIcon.entries(item.name, day, dimmedNight, item.maskBytes, item.bgBytes)
          } else {
            NativeDayNightIcon.entries(item.name, day, dimmedNight)
          }
        }.getOrNull() ?: return null
        val quietDimmed = if (allowNightmodeAnimatingMirror && item.nightQuietPath != null && item.nightQuietBytes != null) {
          if (adaptive) dimmedNight else runCatching { dimPngBytes(item.nightQuietBytes) }.getOrNull()
        } else null
        val entries = if (item.nightQuietPath != null && quietDimmed != null) {
          baseEntries + (item.nightQuietPath to quietDimmed)
        } else baseEntries
        ProcessedArchiveItem(item.name, entries, item.replacedPaths)
      }

      is PreparedArchiveItem.NativeStaticPair -> {
        val layers = nativeLayers(item.day0, item.day1, check) ?: return null
        try {
          val day = composite(layers, shape)
          val foreground = if (collectFlattenedForegrounds) clippedPng(layers.second, shape) else null
          val night = when {
            adaptive -> semanticPair(layers, shape, check) ?: return null
            item.night0 != null && item.night1 != null -> {
              val dark = nativeLayers(item.night0, item.night1, check) ?: return null
              try { dimPngBytes(composite(dark, shape)) } finally { dark.recycleLayers() }
            }
            else -> dimPngBytes(day)
          }
          flattenedPair(item.name, day, night, foreground, item.replacedPaths)
        } finally { layers.recycleLayers() }
      }

      is PreparedArchiveItem.StaticAnimating -> {
        val group = item.group
        val plan = if (adaptive) {
          PerfectDynamicNightRenderer.analyzeGroupBackground(
            item.originals.getValue(group.background), group.isWeather, check,
          ) ?: return null
        } else null
        if (plan?.background?.kind == PerfectNightScene.BgKind.ALREADY_DARK) return null
        val nightRasters = linkedMapOf<String, ByteArray>()
        for (rel in item.group.nightPaths) {
          check()
          val raw = item.originals[rel] ?: return null
          nightRasters[rel] = when {
            plan == null -> runCatching { dimPngBytes(raw) }.getOrNull() ?: return null
            rel == group.compositeQuiet -> semanticFlat(raw, cache, check) ?: raw
            else -> PerfectDynamicNightRenderer.renderWithPlan(raw, rel in group.bgAssets, plan, group.motionSafe, check)
              ?: return null
          }
        }
        val rewritten = PerfectDynamicNightSwitch.systemFiles(item.group, item.originals, nightRasters) ?: return null
        val entries = animatingEntries(item.name, rewritten, item.originals, nightRasters, allowNightmodeAnimatingMirror)
        ProcessedArchiveItem(item.name, entries, item.replacedPaths, isStaticAnimating = true)
      }

      is PreparedArchiveItem.ExistingDarkAnimating -> {
        val entries = linkedMapOf<String, ByteArray>()
        for ((path, raw) in item.darkPngs) {
          check()
          if (!allowNightmodeAnimatingMirror && path.startsWith("nightmode/")) continue
          entries[path] = runCatching { dimPngBytes(raw) }.getOrNull() ?: return null
        }
        ProcessedArchiveItem(item.name, entries, item.replacedPaths, isStaticAnimating = true)
      }
    }
  }

  private fun processUncoveredItem(
    context: Context,
    item: MonetCandidatePlanner.UncoveredTargetPlan,
    shape: NativeAdaptiveIconMask?,
    config: DarkIconDimmingConfig,
    check: () -> Unit,
  ): Pair<List<String>, Map<String, ByteArray>>? = try {
    val dayBitmap = OriginalAppIcons.render(context, item.target, COMPOSITE_SIZE, dark = false, mask = shape, check = check)
      ?: return null
    val dayBytes = try {
      encodePng(dayBitmap)
    } finally {
      dayBitmap.recycle()
    }
    val nightBitmap = OriginalAppIcons.render(context, item.target, COMPOSITE_SIZE, dark = true, mask = shape, check = check)
    val nightBytes = if (nightBitmap != null) {
      try {
        encodePng(nightBitmap)
      } finally {
        nightBitmap.recycle()
      }
    } else dayBytes

    val hasDedicatedDark = pixelsDiffer(dayBytes, nightBytes)
    if (!config.shouldDim(hasDedicatedDark)) return null
    val dimmedNight = if (config.isAdaptive) {
      val layers = OriginalAppIcons.renderAdaptiveLayers(context, item.target, COMPOSITE_SIZE, check = check)
      if (layers != null) {
        try { semanticPair(layers, shape, check) ?: return null } finally { layers.recycleLayers() }
      } else {
        val flat = OriginalAppIcons.renderUnclipped(context, item.target, COMPOSITE_SIZE, check = check) ?: return null
        try { transformFlat(flat, shape, check) ?: return null } finally { flat.recycle() }
      }
    } else dimPngBytes(nightBytes)
    val entries = linkedMapOf<String, ByteArray>()
    val written = ArrayList<String>(item.namesToWrite.size)
    for (name in item.namesToWrite) {
      val generated = runCatching {
        NativeDayNightIcon.entries(name, dayBytes, dimmedNight)
      }.getOrNull() ?: continue
      entries.putAll(generated)
      written += name
    }
    if (entries.isEmpty()) null else written to entries
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (interrupted: InterruptedException) {
    throw interrupted
  } catch (_: Throwable) {
    // One malformed third-party APK drawable must never abort the entire icon pack build.
    null
  }

  internal fun animatingEntries(
    name: String, switched: Map<String, ByteArray>, originals: Map<String, ByteArray>,
    night: Map<String, ByteArray>, allowNightmodeAnimatingMirror: Boolean,
  ): Map<String, ByteArray> = buildMap {
    val prefix = "layer_animating_icons/$name/"
    for ((rel, bytes) in switched) put(prefix + rel, bytes)
    if (allowNightmodeAnimatingMirror) {
      for ((rel, bytes) in originals) put("nightmode/$prefix$rel", night[rel] ?: bytes)
    }
  }

  private fun Bitmap.argb() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

  private fun pixelsDiffer(a: ByteArray, b: ByteArray): Boolean {
    if (a.contentEquals(b)) return false
    val dimensions = GeneratedIconPng.peekPngDimensions(a) ?: return true
    if (dimensions != GeneratedIconPng.peekPngDimensions(b) ||
      dimensions.first > 2048 || dimensions.second > 2048) return true
    val first = BitmapFactory.decodeByteArray(a, 0, a.size) ?: return true
    try {
      val second = BitmapFactory.decodeByteArray(b, 0, b.size) ?: return true
      try {
        if (first.width != second.width || first.height != second.height) return true
        return argbDiffer(first.argb(), second.argb())
      } finally { second.recycle() }
    } finally { first.recycle() }
  }

  internal fun argbDiffer(left: IntArray, right: IntArray): Boolean =
    left.size != right.size || left.indices.any { i ->
      (0..24 step 8).any { shift ->
        kotlin.math.abs((left[i] ushr shift and 255) - (right[i] ushr shift and 255)) > 2
      }
    }

  private fun nativeLayers(bg: ByteArray, fg: ByteArray, check: () -> Unit): Pair<Bitmap, Bitmap>? {
    val bounds = NativeLayerViewport.bounds(Rect(0, 0, COMPOSITE_SIZE, COMPOSITE_SIZE))
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun layer(bytes: ByteArray): Bitmap? {
      check()
      val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
      return try {
        Bitmap.createBitmap(COMPOSITE_SIZE, COMPOSITE_SIZE, Bitmap.Config.ARGB_8888).also {
          Canvas(it).drawBitmap(source, null, bounds, paint)
        }
      } finally { source.recycle() }
    }
    val background = layer(bg) ?: return null
    return try {
      val foreground = layer(fg)
      if (foreground == null) background.recycle()
      foreground?.let { background to it }
    } catch (failure: Throwable) {
      background.recycle()
      throw failure
    }
  }

  private fun Pair<Bitmap, Bitmap>.recycleLayers() {
    first.recycle()
    second.recycle()
  }

  private fun clippedPng(bitmap: Bitmap, shape: NativeAdaptiveIconMask?): ByteArray {
    val clipped = IconMaskPolicy.clip(bitmap, shape)
    return try { encodePng(clipped) } finally { if (clipped !== bitmap) clipped.recycle() }
  }

  private fun composite(layers: Pair<Bitmap, Bitmap>, shape: NativeAdaptiveIconMask?): ByteArray {
    val output = layers.first.copy(Bitmap.Config.ARGB_8888, true)
    return try {
      Canvas(output).drawBitmap(layers.second, 0f, 0f, null)
      clippedPng(output, shape)
    } finally { output.recycle() }
  }

  private fun semanticPair(
    layers: Pair<Bitmap, Bitmap>, shape: NativeAdaptiveIconMask?, check: () -> Unit,
  ): ByteArray? {
    val bg = layers.first.argb()
    val fg = layers.second.argb()
    if (PerfectNightEngine.transformPair(bg, fg, COMPOSITE_SIZE, COMPOSITE_SIZE, check) ==
      PerfectNightScene.NightMode.PRESERVE) return null
    layers.first.setPixels(bg, 0, COMPOSITE_SIZE, 0, 0, COMPOSITE_SIZE, COMPOSITE_SIZE)
    layers.second.setPixels(fg, 0, COMPOSITE_SIZE, 0, 0, COMPOSITE_SIZE, COMPOSITE_SIZE)
    return composite(layers, shape)
  }

  private fun transformFlat(day: Bitmap, shape: NativeAdaptiveIconMask?, check: () -> Unit): ByteArray? {
    val pixels = day.argb()
    if (PerfectNightEngine.transformFlat(pixels, day.width, day.height, check) ==
      PerfectNightScene.NightMode.PRESERVE) return null
    val night = Bitmap.createBitmap(pixels, day.width, day.height, Bitmap.Config.ARGB_8888)
    return try { clippedPng(night, shape) } finally { night.recycle() }
  }

  private fun semanticFlat(day: ByteArray, cache: File?, check: () -> Unit): ByteArray? {
    val size = ImportedStaticPng.sourceSize(day, check) ?: return null
    val file = cache?.resolve("${PerfectStaticNightRenderer.REVISION}-${PerfectIconFormat.sha(day)}.png")
    if (file != null && file.length() in 1..MAX_IMAGE_BYTES.toLong()) {
      try {
        val bytes = file.readBytes()
        if (ImportedStaticPng.sourceSize(bytes, check) == size) {
          file.setLastModified(System.currentTimeMillis())
          return bytes
        }
      } catch (_: IOException) { /* Recompute a missing cache entry. */ }
    }
    val bitmap = BitmapFactory.decodeByteArray(day, 0, day.size) ?: return null
    val night = try { transformFlat(bitmap, null, check) ?: return null } finally { bitmap.recycle() }
    if (file != null) try {
      cache.mkdirs()
      val temp = File.createTempFile("night-", ".tmp", cache)
      try {
        temp.writeBytes(night)
        temp.renameTo(file)
      } finally { temp.delete() }
    } catch (_: IOException) { /* Publication does not depend on disk caching. */ }
    return night
  }

  private fun trimCache(cache: File) {
    val now = System.currentTimeMillis()
    cache.listFiles { file -> file.extension == "tmp" && now - file.lastModified() > 5 * 60_000L }
      ?.forEach { it.delete() }
    val files = cache.listFiles { file -> file.extension == "png" } ?: return
    var bytes = files.sumOf { it.length() }
    var count = files.size
    fun withinBudget() = bytes <= 48L * 1024 * 1024 && count <= 4096
    if (withinBudget()) return
    for (file in files.sortedBy { it.lastModified() }) {
      val length = file.length()
      if (file.delete()) {
        bytes -= length
        count--
      }
      if (withinBudget()) break
    }
  }

  private fun encodePng(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().use { buffer ->
    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
    buffer.toByteArray()
  }

  /**
   * Collects existing dark-mode PNG entries for an already-adapted `layer_animating_icons/<name>/`
   * entry across `nightmode/layer_animating_icons/`, inline `keihome_night/` subtrees, and inline
   * `NativeMamlPair` selectors so [os.kei.hyper.home.data.DarkIconDimmingScope.ALL] dims every
   * dark surface consistently.
   */
  internal fun collectExistingDarkAnimatingPngPaths(
    name: String,
    paths: Collection<String>,
    read: (String, Int) -> ByteArray?,
    check: () -> Unit = {},
  ): List<String> {
    val pathSet = paths.toSet()
    val dayPrefix = "layer_animating_icons/$name/"
    val nightPrefix = "nightmode/$dayPrefix"
    val darkPaths = linkedSetOf<String>()
    for (path in pathSet) {
      when {
        path.startsWith(nightPrefix) && path.endsWith(".png", ignoreCase = true) -> darkPaths += path
        path.startsWith(dayPrefix) && path.contains("/keihome_night/") && path.endsWith(".png", ignoreCase = true) ->
          darkPaths += path
        path.startsWith(dayPrefix) && path.endsWith("/manifest.xml") -> {
          val manifest = read(path, MAX_MANIFEST_BYTES) ?: continue
          val pair = runCatching { NativeMamlPair.parse(manifest, check) }.getOrNull() ?: continue
          if (pair.dark != pair.light) {
            val target = path.substringBeforeLast('/') + "/" + pair.dark
            if (target in pathSet && target.endsWith(".png", ignoreCase = true)) {
              darkPaths += target
            }
          }
        }
      }
    }
    return darkPaths.toList()
  }
}
