package os.kei.hyper.home.iconpack.monet

import android.content.Context
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.ImportedStaticPng
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.NativeLayerConfig
import os.kei.hyper.home.iconpack.NativeMamlPair
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.OriginalIconShape
import os.kei.hyper.home.iconpack.PreservedIconResources
import os.kei.hyper.home.iconpack.PublishedDarkIconDimming
import os.kei.hyper.home.iconpack.RawIconArchive
import os.kei.hyper.home.iconpack.SpoolIconEntries

/**
 * Orchestrates generic Monet palette synthesis for published icon archives.
 *
 * Delegates planning to [MonetCandidatePlanner], bitmap/mask synthesis to [MonetAssetSynthesizer],
 * and provenance serialization to [MonetProvenanceCodec]. Authored dynamic programs and custom
 * user choices always win.
 */
internal object PublishedGenericMonet {
  const val UNCOVERED_MANIFEST_PATH = MonetProvenanceCodec.UNCOVERED_MANIFEST_PATH
  const val PROVENANCE_MANIFEST_PATH = MonetProvenanceCodec.PROVENANCE_MANIFEST_PATH
  const val MAX_UNCOVERED_MANIFEST_BYTES = MonetProvenanceCodec.MAX_MANIFEST_BYTES
  private const val MAX_IMAGE = 4 * 1024 * 1024

  typealias MonetProvenance = MonetProvenanceCodec.MonetProvenance
  typealias ProvenanceRecorder = MonetProvenanceCodec.ProvenanceRecorder

  fun encodeProvenance(provenance: MonetProvenance): ByteArray =
    MonetProvenanceCodec.encodeProvenance(provenance)

  fun decodeProvenance(bytes: ByteArray): MonetProvenance? =
    MonetProvenanceCodec.decodeProvenance(bytes)

  fun encodeUncoveredNames(names: Set<String>): ByteArray =
    MonetProvenanceCodec.encodeUncoveredNames(names)

  fun decodeUncoveredNames(bytes: ByteArray): Set<String> =
    MonetProvenanceCodec.decodeUncoveredNames(bytes)

  internal fun isLiveDynamicAnimatingIcon(
    name: String,
    groupPaths: List<String>,
    read: (String, Int) -> ByteArray?,
  ): Boolean = MonetCandidatePlanner.isLiveDynamicAnimatingIcon(name, groupPaths, read)

  private class TemplateKey(val bytes: ByteArray) {
    private val hash = bytes.contentHashCode()
    override fun hashCode() = hash
    override fun equals(other: Any?) = other is TemplateKey && bytes.contentEquals(other.bytes)
  }

  fun write(
    source: File,
    output: File,
    enabled: Boolean,
    excluded: PreservedIconResources,
    insetFullBleed: Boolean = false,
    generatedPaletteNames: Set<String> = emptySet(),
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    onWriteProgress: (Int, Int) -> Unit = { _, _ -> },
    check: () -> Unit = {},
  ): Boolean {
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
      RawIconArchive.write(
        source,
        output,
        spooled = replacements,
        check = check,
        includes = { it !in replacedFancyPaths },
        onProgress = onWriteProgress,
        maxOutputBytes = IconPackLimits().maxInputBytes,
      )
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
    dimmedAnimatingNames: Set<String> = emptySet(),
    shapedNames: Set<String> = emptySet(),
    flattenedForegrounds: Map<String, ByteArray> = emptyMap(),
    skipDimmingAnimatingFallback: Boolean = false,
    onProgress: (Int, Int) -> Unit = { _, _ -> },
    onReplaced: (Collection<String>, Set<String>) -> Unit = { _, _ -> },
    check: () -> Unit = {},
  ): Boolean {
    check()
    if (!enabled && !insetFullBleed) return false
    val plan = MonetCandidatePlanner.planArchive(
      paths = paths,
      enabled = enabled,
      excluded = excluded,
      generatedPaletteNames = generatedPaletteNames,
      targets = targets,
      read = read,
      check = check,
    )
    val shapeConfig = read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES)
    val hasLegacyStyle = NativeIconShapeConfig.usesLegacyStyle(paths, shapeConfig)
    val shape = if (hasLegacyStyle) null
    else IconMaskPolicy.fromConfig(shapeConfig)
    val synthesizer = MonetAssetSynthesizer(shape, check)

    val writtenPackageRoots = hashSetOf<String>()
    val pairTemplates = linkedMapOf<TemplateKey, NativeMamlPair?>()
    var modified = false
    var processed = 0
    val candidateList = plan.candidates.entries.toList()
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
        val batchItems = ArrayList<MonetAssetSynthesizer.ArchiveWorkItem>(batchEnd - cursor)
        for (idx in cursor until batchEnd) {
          check()
          val (name, variants) = candidateList[idx]
          val root = "fancy_icons/$name/"
          if (name in plan.protectedNames || name in writtenPackageRoots) {
            onProgress(++processed, candidateList.size)
            continue
          }
          val manifest = read(root + "manifest.xml", 64 * 1024)
          if (manifest == null && name in plan.fancyGroups) {
            onProgress(++processed, candidateList.size)
            continue
          }
          if (insetFullBleed && name in generatedPaletteNames && manifest != null &&
            plan.fancyGroups[name].orEmpty().all {
              it in setOf(root + "manifest.xml", root + "day.png", root + "night.png", root + "mask.png", root + "bg.png")
            }) {
            val padded = synthesizer.insetGeneratedPalette(name, manifest, read, MAX_IMAGE)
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
            val key = TemplateKey(manifest)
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
          if (pair != null && plan.fancyGroups[name].orEmpty().any {
              it !in setOf(root + "manifest.xml", root + pair.light, root + pair.dark)
            }) {
            onProgress(++processed, candidateList.size)
            continue
          }
          val item = readArchiveItem(name, pair, variants, plan, paths, read,
            name in shieldedOriginalNames, name in shapedNames, name in dimmedAnimatingNames,
            flattenedForegrounds[name], check, skipDimmingAnimatingFallback)
          if (item == null) onProgress(++processed, candidateList.size)
          else batchItems += item
        }

        val results: List<MonetAssetSynthesizer.SynthesizedIcon?> = if (pool != null && batchItems.size > 1) {
          val futures = batchItems.map { item ->
            pool.submit(Callable { synthesizer.synthesizeArchiveItem(item, insetFullBleed, context) })
          }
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
          batchItems.map { synthesizer.synthesizeArchiveItem(it, insetFullBleed, context) }
        }

        for (res in results) {
          onProgress(++processed, candidateList.size)
          if (res == null) continue
          val name = res.name
          if (name in writtenPackageRoots) continue
          val dayFallback = "res/drawable-xxhdpi/$name.png"
          val nightFallback = "nightmode/$dayFallback"
          val includeFlat = dayFallback in paths || nightFallback in paths ||
            name in plan.staticAnimatingNames || name in plan.nativeGroups || plan.fancyGroups[name] != null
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

          val pkgRoot = MonetCandidatePlanner.resolveMirrorPackageRoot(name, plan, excluded, writtenPackageRoots)
          var mirroredPkgRoot: String? = null
          if (pkgRoot != null) {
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
            plan.fancyGroups[name]?.let(::addAll)
            plan.animatingGroups[name]?.let(::addAll)
            plan.nativeGroups[name]?.let(::addAll)
            plan.nightGroups[name]?.let(::addAll)
            mirroredPkgRoot?.let {
              plan.animatingGroups[it]?.let(::addAll)
              plan.nativeGroups[it]?.let(::addAll)
              plan.nightGroups[it]?.let(::addAll)
            }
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

  internal fun readArchiveItem(
    name: String, pair: NativeMamlPair?, variants: List<String>, plan: MonetCandidatePlanner.ArchivePlan,
    paths: Set<String>, read: (String, Int) -> ByteArray?, isShieldedOriginal: Boolean,
    preserveAuthoredShape: Boolean, dimmed: Boolean, flattenedForegroundPng: ByteArray?, check: () -> Unit,
    skipDimmingAnimatingFallback: Boolean = false,
  ): MonetAssetSynthesizer.ArchiveWorkItem? {
    fun readLayerBytes(layerPaths: List<String>, nativeViewport: Boolean): MonetAssetSynthesizer.LayerInput? {
      if (layerPaths.isEmpty()) return null
      val raw = ArrayList<ByteArray>(layerPaths.size)
      for (layerPath in layerPaths) {
        val bytes = read(layerPath, MAX_IMAGE) ?: return null
        if (ImportedStaticPng.monetSourceDimensions(bytes, maxDelta = 2, check = check) == null) return null
        raw += bytes
      }
      return MonetAssetSynthesizer.LayerInput(raw, nativeViewport)
    }

    fun readNativeLayers(paths: List<String>) = MonetCandidatePlanner.nativeStacks(paths)
      .firstNotNullOfOrNull { readLayerBytes(it, nativeViewport = true) }

    fun readAnimatingQuietInput(name: String, prefix: String): MonetAssetSynthesizer.LayerInput? {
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

    val root = "fancy_icons/$name/"
    val path = variants.sorted().firstOrNull { "xxhdpi" in it } ?: variants.minOrNull()
    val native = plan.nativeGroups[name]?.let(::readNativeLayers)
    if (pair == null && name in plan.nativeGroups && native == null) return null
    val dayLayers = when {
      pair != null -> null
      native != null -> native
      name in plan.staticAnimatingNames -> readAnimatingQuietInput(name, "")
      else -> null
    }
    val day = if (dayLayers != null) null else
      read(pair?.let { root + it.light } ?: path ?: return null, MAX_IMAGE) ?: return null
    val nightLayers = when {
      pair != null -> null
      name in plan.nightGroups -> readNativeLayers(plan.nightGroups.getValue(name)) ?: return null
      name in plan.staticAnimatingNames -> readAnimatingQuietInput(name, "nightmode/")
        ?: if (dimmed && !skipDimmingAnimatingFallback) dayLayers?.copy(
          rawLayers = dayLayers.rawLayers.map { PublishedDarkIconDimming.dimPngBytes(it) },
        ) else null
      else -> null
    }
    // Converted animations only have inline selectors. Flattening them with the day snapshot
    // would discard the semantic night program when no native night mirror exists.
    if (skipDimmingAnimatingFallback && name in plan.staticAnimatingNames && nightLayers == null &&
      (dimmed || plan.animatingGroups[name].orEmpty().any { "/keihome_night/" in it })
    ) return null
    val night = when {
      nightLayers != null -> null
      pair != null -> read(root + pair.dark, MAX_IMAGE) ?: return null
      else -> path?.let { read("nightmode/$it", MAX_IMAGE) }
    }
    return MonetAssetSynthesizer.ArchiveWorkItem(
      name = name, sourceDay = day, sourceNight = night,
      dayLayerInput = dayLayers, nightLayerInput = nightLayers,
      foregroundLayerInput = if (pair != null) native else null,
      flattenedForegroundPng = flattenedForegroundPng,
      isShieldedOriginal = isShieldedOriginal,
      officialTarget = if (isShieldedOriginal) plan.targetByName[name] else null,
      preserveAuthoredShape = preserveAuthoredShape,
    )
  }

  /**
   * Generates native palette fallbacks for installed launcher apps uncovered by the theme archive.
   * Apps with a usable official Android `<monochrome>` layer reuse that vector verbatim (without
   * heuristic extraction or full-bleed insetting) so HyperOS Launcher still colors them when a
   * custom icon pack sets `DeviceConfig.isDefaultIcon = false`.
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
    val planned = MonetCandidatePlanner.planUncoveredTargets(paths, targets, excluded, check)
    if (planned.isEmpty()) return false
    val shapeConfig = read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES)
    val hasLegacyStyle = NativeIconShapeConfig.usesLegacyStyle(paths, shapeConfig)
    val shape = (if (hasLegacyStyle) null
    else IconMaskPolicy.fromConfig(shapeConfig))
      ?: OriginalIconShape.mask
    val synthesizer = MonetAssetSynthesizer(shape, check)
    var modified = false
    for (item in planned) {
      check()
      val synthesized = synthesizer.synthesizeInstalledApp(
        context = context,
        target = item.target,
        size = 192,
        insetFullBleed = insetFullBleed,
      ) ?: continue
      val entries = linkedMapOf<String, ByteArray>()
      for (name in item.namesToWrite) {
        val generated = try {
          NativePaletteIcon.entries(
            name,
            synthesized.dayBytes,
            synthesized.nightBytes,
            synthesized.maskBytes,
            synthesized.plateBytes,
          )
        } catch (_: IllegalArgumentException) { continue }
        entries.putAll(generated)
        writtenNames?.add(name)
        provenance?.uncovered?.add(name)
        if (synthesized.actuallyInset) provenance?.inset?.add(name)
      }
      if (entries.isEmpty()) continue
      writeEntries(entries)
      modified = true
    }
    return modified
  }
}
