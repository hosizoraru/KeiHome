package os.kei.hyper.home.status

import os.kei.hyper.home.iconpack.monet.PublishedGenericMonet
import os.kei.hyper.home.iconpack.AdaptiveEdit
import os.kei.hyper.home.iconpack.CustomIconResources
import os.kei.hyper.home.iconpack.sha256
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LightingColorFilter
import android.graphics.Paint
import java.io.BufferedOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runInterruptible
import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.DarkIconDimmingScope
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.ForeignTelegramAliases
import os.kei.hyper.home.iconpack.NativeDayNightIcon
import os.kei.hyper.home.iconpack.OriginalAppIcons
import os.kei.hyper.home.iconpack.TelegramChannelIcons
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.ImageArchiveZip
import os.kei.hyper.home.iconpack.MamlNonAsciiPathVerifier
import os.kei.hyper.home.iconpack.MtzEnvelopeWriter
import os.kei.hyper.home.iconpack.RawIconArchive
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.NativeColorOsDynamicIcon
import os.kei.hyper.home.iconpack.apple.AppleDynamicIconArchive
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.effectiveFor
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.iconpack.BuiltinColorOsMappings
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.ColorOsGenerationProgress
import os.kei.hyper.home.iconpack.ColorOsGenerationStage
import os.kei.hyper.home.iconpack.ColorOsNativeDarkPolicy
import os.kei.hyper.home.iconpack.ExtraIcons
import os.kei.hyper.home.iconpack.OriginalIconShape
import os.kei.hyper.home.iconpack.effectiveDarkIconDimming
import os.kei.hyper.home.iconpack.PerfectNightManifest
import os.kei.hyper.home.iconpack.SystemIconFallbackManifest
import os.kei.hyper.home.iconpack.IconBuildInventory
import os.kei.hyper.home.iconpack.IconThemeMetadata
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.iconpack.IconPackExportResult
import os.kei.hyper.home.iconpack.NativeIconAdaptations
import os.kei.hyper.home.iconpack.NativeIconShapeConfig
import os.kei.hyper.home.iconpack.PreservedIconResources

/** A user-requested icons-only MTZ, offered to the existing system module through a private URI. */
internal data class IconPackHandoff(
  val token: String, val file: File, val sourceId: String, val title: String,
  val convertedOrigin: String? = null,
  val singleEditReused: Boolean = false,
)

internal object IconPackHandoffs {
  private val tokenPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

  internal fun perfectAdaptedNames(isNative: Boolean, read: (String, Int) -> ByteArray?): Set<String> =
    if (isNative) read(PerfectNightManifest.PATH, PerfectNightManifest.MAX_BYTES)
      ?.let(PerfectNightManifest::decode).orEmpty() else emptySet()

  fun file(context: Context, token: String): File {
    require(tokenPattern.matches(token)) { "Invalid icon handoff" }
    return File(File(context.cacheDir, "native-icon-imports"), "$token.mtz")
  }

  suspend fun prepare(context: Context, repository: IconPackRepository, previews: IconPackPreviewRepository,
    pack: IconPackDescriptor, targets: List<IconPackComponent>, appearance: IconPackAppearance,
    includePalette: Boolean = true, systemFallback: SystemIconFallback? = null,
    systemAppNameMatching: Boolean = false, colorOsForOtherPacks: Boolean = false,
    installedOnly: Boolean = false, completeSystemIconConfig: Boolean = true,
    iconMaskMode: IconMaskMode? = null,
    recommendedMappings: RecommendedIconMappings? = null,
    applyCustomIcons: Boolean = true,
    monetUnadaptedIcons: Boolean = false,
    monetFullBleedIconPadding: Boolean = false,
    darkIconDimming: DarkIconDimmingConfig = DarkIconDimmingConfig.OFF,
    dynamicIconIdleRate: Boolean = false,
    allowRuntimeOverride: Boolean = true,
    preservedPackages: Set<String>? = null,
    aiHdIconUseForFallback: Boolean = false,
    aiHdIconEnhanceThirdPartyPack: Boolean = false,
    onProgress: (ColorOsGenerationProgress) -> Unit = {}): IconPackHandoff {
    if (aiHdIconUseForFallback) {
      try {
        os.kei.hyper.home.iconpack.AiHdIconLocalStore.syncSystemMirror(context)
      } catch (_: Throwable) {}
    }
    val sources = if (pack.colorOsProfile != null) ColorOsFallbackRenderer.Sources(context) else null
    fun progress(stage: ColorOsGenerationStage): (Int, Int, String) -> Unit = { done, total, name ->
      onProgress(ColorOsGenerationProgress(stage, done, total, name.takeIf { it.isNotEmpty() }))
    }
    fun byteProgress(stage: ColorOsGenerationStage): (Long, Long) -> Unit = { done, total ->
      onProgress(ColorOsGenerationProgress(stage, (done / 1024).toInt(), (total / 1024).toInt(), inKiB = true))
    }
    val mappings = recommendedMappings ?: withContext(Dispatchers.IO) { RecommendedIconMappings.snapshot(context) }
    val pack = BuiltinColorOsMappings.selected(pack, mappings.colorOsThemeStores)
    val effectiveFallback = systemFallback.effectiveFor(pack)
    val effectiveMaskMode = iconMaskMode ?: if (completeSystemIconConfig) null else IconMaskMode.OFF
    val iconMask = withContext(Dispatchers.IO) {
      os.kei.hyper.home.iconpack.IconMaskPolicy.snapshot(context, effectiveMaskMode)
    }
    val custom = withContext(Dispatchers.IO) {
      val caller = currentCoroutineContext()
      if (applyCustomIcons) {
        os.kei.hyper.home.iconpack.CustomIconGeometry.refresh(context, repository) { caller.ensureActive() }
        os.kei.hyper.home.iconpack.CustomIconStore.read(context) { caller.ensureActive() }
      } else os.kei.hyper.home.iconpack.CustomIconSnapshot(emptyList(), emptyMap())
    }
    val preserved = withContext(Dispatchers.IO) {
      if (applyCustomIcons) {
        (preservedPackages ?: os.kei.hyper.home.data.PreservedIcons.snapshot(context)) - custom.packages
      } else emptySet()
    }
    val extraIcons = withContext(Dispatchers.IO) {
      if (applyCustomIcons) ExtraIcons.snapshot(context) else emptySet()
    }
    val extraIconStyle = withContext(Dispatchers.IO) {
      ExtraIcons.snapshotStyle(context)
    }
    val policy = os.kei.hyper.home.iconpack.EffectivePackBuildPolicy.resolve(
      pack = pack,
      rawAppearance = appearance,
      includePalette = includePalette,
      fallback = systemFallback,
      darkIconDimming = darkIconDimming,
      staticAppearanceIcons = false,
      systemAppNameMatching = systemAppNameMatching,
      colorOsForOtherPacks = colorOsForOtherPacks,
      preservedPackages = preserved,
      customizedPackages = custom.packages,
      extraIconPackages = extraIcons,
    )
    val effectiveExtraIcons = policy.effectiveExtraIcons
    val exportTargets = targets.filterNot { it.packageName in preserved }
    val isNative = policy.isNative
    val effectiveDimming = policy.effectiveDimming
    val sourceAppearance = policy.sourceAppearance
    val hasColorOsLive = pack.colorOsProfile?.let { profile ->
      exportTargets.any { profile.source(it)?.requiresLiveIcon == true }
    } == true
    val allowEmptyBase = custom.resources.isNotEmpty() || effectiveExtraIcons.isNotEmpty() ||
      hasColorOsLive || effectiveDimming.enabled
    val token = UUID.randomUUID().toString()
    val target = file(context, token)
    var lightResult: IconPackExportResult? = null
    var lightMonochromeKeys: Set<String> = emptySet()
    var darkFile: File? = null
    var darkResult: IconPackExportResult? = null
    var merged: File? = null
    var dynamicPortedOwners: Set<String> = emptySet()
    val preMaskedPaths = hashSetOf<String>()
    val colorOsFallback = if (colorOsForOtherPacks && pack.colorOsProfile == null) {
      repository.runtimeFallback()
    } else null
    try {
      val baseIconsFile: File = if (isNative) {
        repository.createExporter().nativeSourceFile(pack)
      } else {
        val light = repository.exportNativeIcons(
          pack, exportTargets, darkMode = sourceAppearance.sourceDarkMode(false),
          systemFallback = effectiveFallback, systemAppNameMatching = systemAppNameMatching,
          colorOsForOtherPacks = colorOsForOtherPacks, installedOnly = installedOnly, maskPolicy = iconMask,
          preservedPackages = preserved, recommendedMappings = mappings, colorOsSources = sources,
          packageMappingExclusions = custom.packages,
          allowEmpty = allowEmptyBase,
          includeMonochrome = true,
          verifyOutput = false,
          allowRuntimeOverride = allowRuntimeOverride,
          onProgress = progress(ColorOsGenerationStage.LIGHT),
          onNativeProgress = onProgress,
        ).also { lightResult = it }
        onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.DARK))
        val dark = when (sourceAppearance) {
          IconPackAppearance.SYSTEM ->
            withContext(Dispatchers.IO) {
              val caller = currentCoroutineContext()
              repository.createExporter().export(
                pack, exportTargets, darkMode = true, sizePx = 192, systemFallback = effectiveFallback,
                systemAppNameMatching = systemAppNameMatching, colorOsFallback = colorOsFallback,
                installedOnly = installedOnly, maskPolicy = iconMask, preservedPackages = preserved,
                recommendedMappings = mappings, packageMappingExclusions = custom.packages,
                colorOsSources = sources, allowEmpty = allowEmptyBase, includeMonochrome = false,
                verifyOutput = false, allowRuntimeOverride = allowRuntimeOverride,
                skipNativeDarkDimming = effectiveDimming.isAdaptive,
                onProgress = progress(ColorOsGenerationStage.DARK),
                check = { caller.ensureActive() },
              )
            }.also { darkResult = it }
              .archive.also { darkFile = it }
          else -> light.archive
        }
        onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.PAIRING))
        withContext(Dispatchers.IO) {
          val current = currentCoroutineContext()
          // A custom selection owns the complete package namespace. Keep dynamic
          // ColorOS/Apple additions out as well, otherwise Home can resolve the
          // generated dynamic alias before the custom.icon resource below.
          val exclusions = PreservedIconResources.fromInstalled(
            context,
            preserved + custom.packages,
            targets + pack.entries.mapNotNull { it.component },
          ) { current.ensureActive() }
          val dynamic = (colorOsDynamicEntries(
            pack, exportTargets, sourceAppearance, effectiveDimming,
            mask = iconMask.resolve(null),
          ) { current.ensureActive() } +
            AppleDynamicIconArchive.entries(pack, exportTargets, installedOnly, sourceAppearance, effectiveDimming) { current.ensureActive() })
            .filterKeys { !exclusions.containsPath(it) }
          dynamicPortedOwners = dynamic.keys.mapNotNullTo(linkedSetOf(), os.kei.hyper.home.iconpack.NativeArchivePaths::owner)
          File.createTempFile("paired-icons-", ".zip", context.cacheDir).also { paired ->
            merged = paired
            ZipFile(light.archive).use { dayZip ->
              val pairAppearances = effectiveFallback != null || includePalette ||
                sourceAppearance == IconPackAppearance.SYSTEM
              val dayFallbackManifest = dayZip.getEntry(SystemIconFallbackManifest.PATH)?.let { entry ->
                SystemIconFallbackManifest.decode(dayZip.getInputStream(entry).use {
                  it.readNBytes(SystemIconFallbackManifest.MAX_BYTES + 1)
                })
              }
              var systemNames = if (pairAppearances) dayFallbackManifest?.names.orEmpty() else emptySet()
              run {
                ZipFile(dark).use { nightZip ->
                  val nightFallbackManifest = if (dark != light.archive) {
                    nightZip.getEntry(SystemIconFallbackManifest.PATH)?.let { entry ->
                      SystemIconFallbackManifest.decode(nightZip.getInputStream(entry).use {
                        it.readNBytes(SystemIconFallbackManifest.MAX_BYTES + 1)
                      })
                    }
                  } else null
                  val mergedFallbackManifest = when {
                    dayFallbackManifest != null && nightFallbackManifest != null ->
                      dayFallbackManifest.copy(
                        names = dayFallbackManifest.names + nightFallbackManifest.names,
                        perfectSource = dayFallbackManifest.perfectSource ?: nightFallbackManifest.perfectSource,
                      )
                    else -> dayFallbackManifest ?: nightFallbackManifest
                  }
                  if (pairAppearances && mergedFallbackManifest != null) {
                    systemNames = mergedFallbackManifest.names
                  }
                  val dayCandidates = if (pairAppearances) dayZip.entries().asSequence().filter {
                    !it.isDirectory && it.name.startsWith("res/drawable-xxhdpi/") && it.name.endsWith(".png")
                  }.toList() else emptyList()
                  val pairingProgress = progress(ColorOsGenerationStage.PAIRING)
                  val total = dayZip.size() + nightZip.size() + dayCandidates.size + dynamic.size
                  var done = 0
                  ZipOutputStream(BufferedOutputStream(paired.outputStream(), 65536)).use { output ->
                    listOf(dayZip to false, nightZip to true).forEach { (zip, night) ->
                      zip.entries().asSequence().forEach { entry ->
                        current.ensureActive()
                        pairingProgress(done++, total, "")
                        if (entry.isDirectory) return@forEach
                        if (night && (os.kei.hyper.home.iconpack.KeiHomeArchiveMetadata.isMetadataPath(entry.name) ||
                            entry.name == NativeIconShapeConfig.PATH)) return@forEach
                        if (!night && entry.name == SystemIconFallbackManifest.PATH && mergedFallbackManifest != null) {
                          ImageArchiveZip.writeBytes(output, entry.name, mergedFallbackManifest.encode()) { current.ensureActive() }
                          return@forEach
                        }
                        val name = if (night) "nightmode/${entry.name}" else entry.name
                        if (name in dynamic) return@forEach
                        ImageArchiveZip.copyEntry(output, zip, entry, name, time = 0) { current.ensureActive() }
                        if (iconMask.enabled &&
                          entry.name.startsWith("res/drawable-xxhdpi/") &&
                          entry.name.endsWith(".png")
                        ) {
                          preMaskedPaths += name
                        }
                      }
                    }
                    if (dayFallbackManifest == null && mergedFallbackManifest != null) {
                      ImageArchiveZip.writeBytes(output, SystemIconFallbackManifest.PATH, mergedFallbackManifest.encode()) {
                        current.ensureActive()
                      }
                    }
                    // The current Flutter icon chain does not select nightmode PNGs. The native
                    // MAML loader has its own configuration observer and can select this fixed pair.
                    // Keep both ordinary trees for native readers that do not allow fancy icons.
                    if (pairAppearances) {
                      val sameArchive = dark == light.archive
                      dayCandidates.forEach { dayEntry ->
                        current.ensureActive()
                        pairingProgress(done++, total, "")
                        val name = dayEntry.name.removePrefix("res/drawable-xxhdpi/").removeSuffix(".png")
                        if ("fancy_icons/$name/manifest.xml" in dynamic) return@forEach
                        val mask = light.monochrome[name].takeIf { includePalette || name in light.fallbackPaletteNames }
                        val background = light.monochromeBackgrounds[name] ?: light.paletteBackground
                        val nightEntry = nightZip.getEntry(dayEntry.name)
                        if (nightEntry == null && !sameArchive) {
                          // Asymmetric day-only export: mirror day PNG into nightmode so fallback
                          // provenance and ConvertedIconArchive always see a complete pair.
                          val nightPath = "nightmode/${dayEntry.name}"
                          if (nightPath !in dynamic) {
                            ImageArchiveZip.copyEntry(output, dayZip, dayEntry, nightPath, time = 0) { current.ensureActive() }
                            if (iconMask.enabled) preMaskedPaths += nightPath
                          }
                        }
                        if ((sameArchive || nightEntry == null) && (mask == null || background == null) &&
                          name !in systemNames) return@forEach
                        val dayBytes = dayZip.getInputStream(dayEntry).use { it.readBytes() }
                        val nightBytes = if (sameArchive || nightEntry == null) dayBytes
                        else nightZip.getInputStream(nightEntry).use { it.readBytes() }
                        // HYOS system frontends can ignore a flat PNG override. Their fallback
                        // needs an explicit descriptor even when day and night artwork is equal.
                        val isDayNightSelector = mask == null || background == null
                        val generated = when {
                          mask != null && background != null ->
                            NativePaletteIcon.entries(name, dayBytes, nightBytes, mask, background)
                          NativeDayNightIcon.needsSelector(dayBytes, nightBytes, name in systemNames) ->
                            NativeDayNightIcon.entries(name, dayBytes, nightBytes)
                          else -> return@forEach
                        }
                        for ((path, bytes) in generated) {
                          if (!path.startsWith("fancy_icons/")) continue
                          ImageArchiveZip.writeBytes(output, path, bytes) { current.ensureActive() }
                          if (iconMask.enabled && isDayNightSelector && path.endsWith(".png")) {
                            preMaskedPaths += path
                          }
                        }
                      }
                    }
                    for ((path, bytes) in dynamic) {
                      current.ensureActive()
                      pairingProgress(done++, total, "")
                      ImageArchiveZip.writeBytes(output, path, bytes) { current.ensureActive() }
                    }
                  }
                  pairingProgress(done, total, "")
                }
              }
            }
            light.archive.delete()
            lightMonochromeKeys = light.monochrome.keys.toCollection(linkedSetOf())
            lightResult = light.copy(
              monochrome = emptyMap(),
              paletteBackground = null,
              monochromeBackgrounds = emptyMap(),
            )
            if (sourceAppearance == IconPackAppearance.SYSTEM) {
              dark.delete()
            }
          }
        }
      }
      val first = iconPackPreviewEntry(pack, exportTargets)
      val artwork = first?.let { previews.load(pack, it, 144, maskPolicy = iconMask) }
      return withContext(Dispatchers.IO) {
        val caller = currentCoroutineContext()
        val preservedExclusions = if (preserved.isNotEmpty()) {
          PreservedIconResources.fromInstalled(context, preserved, targets) { caller.ensureActive() }
        } else null
        val customExclusions = if (custom.packages.isNotEmpty()) {
          PreservedIconResources.fromInstalled(
            context,
            custom.packages,
            targets + pack.entries.mapNotNull { it.component },
          ) { caller.ensureActive() }
        } else null
        check(target.parentFile!!.isDirectory || target.parentFile!!.mkdirs())
        val publishedIcons = File.createTempFile("published-icons-", ".zip", context.cacheDir)
        fun metadata(value: String?, length: Int) =
          value?.map { if (it.isISOControl()) ' ' else it }?.joinToString("")?.trim()?.take(length)?.takeIf { it.isNotEmpty() }
        val resolvedVersion = os.kei.hyper.home.iconpack.KeiHomePackVersion.resolveForExport(
          pack.description.version,
          (pack.source as? IconPackSource.Installed)?.versionName,
        )
        try {
          val replaceExtraIcons = effectiveExtraIcons
          val runMonet = monetUnadaptedIcons || monetFullBleedIconPadding
          val prepareStartNs = System.nanoTime()
          var maskMs = 0L
          var monetMs = 0L
          var rawWriteMs = 0L
          var hasLegacyShapeStyle = false
          var hasFullMask = false
          val edits = custom.selections.filter { AdaptiveEdit.from(it) != null }.mapTo(hashSetOf()) { it.packageName }
          // Bind the fast path and full writer to the same set of installed activity aliases.
          val launcherByPkg by lazy(LazyThreadSafetyMode.NONE) {
            custom.resources.keys.associateWith { pkg ->
              try {
                context.packageManager.queryIntentActivities(
                  android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(pkg),
                  android.content.pm.PackageManager.ResolveInfoFlags.of(0)
                ).mapNotNull { it.activityInfo?.name }
              } catch (_: SecurityException) { emptyList() }
            }
          }
          val plannedNamesByPkg by lazy(LazyThreadSafetyMode.NONE) {
            launcherByPkg.mapValues { (pkg, classes) -> CustomIconResources.nativeNames(pkg, targets, classes) }
          }
          val incremental = if (
            edits.isNotEmpty() && edits.size == custom.selections.size && isNative && pack.source is IconPackSource.Imported &&
            !runMonet &&
            colorOsFallback == null && pack.colorOsProfile == null && (effectiveFallback == null || effectiveFallback == SystemIconFallback.DEFAULT) &&
            baseIconsFile.length() <= 128L * 1024 * 1024
          ) {
            // A dimmed selector can have different PNGs and a different path set. Only
            // reuse edits exempt from dimming under the same policy as the full writer.
            if (edits.any { pkg ->
                launcherByPkg[pkg].isNullOrEmpty() ||
                  effectiveDimming.shouldDim(customResourcesHaveDistinctDark(custom.resources.getValue(pkg)))
              }) null else {
              val installed = context.packageManager.getInstalledApplications(
                android.content.pm.PackageManager.ApplicationInfoFlags.of(0)
              ).sortedBy { it.packageName }.joinToString("\n") { info ->
                caller.ensureActive()
                val paths = listOfNotNull(info.sourceDir) + info.splitSourceDirs.orEmpty()
                info.packageName + ":" + info.enabled + ":" + paths.joinToString { path ->
                  val apk = File(path)
                  "$path:${apk.length()}:${apk.lastModified()}"
                }
              }
              val key = AdaptivePublication.fingerprint(
                installed, systemAppNameMatching.toString(),
                "adaptive-v5", installedOnly.toString(), effectiveDimming.toString(),
                extraIcons.sorted().joinToString("\n"), effectiveFallback.toString(), pack.displayName, os.kei.hyper.home.BuildConfig.VERSION_CODE.toString(),
                IconBuildInventory.sourceIdentity(pack), sha256(baseIconsFile) { caller.ensureActive() },
                targets.joinToString("\n") { it.flattened },
                iconMask.identity, mappings.bits.toString(), systemFallback.toString(), extraIconStyle.name,
                dynamicIconIdleRate.toString(), includePalette.toString(), pack.description.toString(),
                adaptiveResourceKey(context.resources.configuration),
                "aiHd=$aiHdIconUseForFallback:$aiHdIconEnhanceThirdPartyPack",
              )
              val candidates = custom.selections.map { item ->
                val pkg = item.packageName
                AdaptivePublication.Edit(item,
                  CustomIconResources.retarget(custom.resources.getValue(pkg), plannedNamesByPkg.getValue(pkg)))
              }
              AdaptivePublication(context.cacheDir, key, candidates, repository.archiveLimits, preservedExclusions)
            }
          } else null
          val reused = incremental?.patch(publishedIcons) { caller.ensureActive() } == true
          if (!reused) os.kei.hyper.home.iconpack.SpoolIconEntries.open(context.cacheDir, repository.archiveLimits).use { spool ->
            var writeStage = ColorOsGenerationStage.STAMPING
            val overlay = ZipFile(baseIconsFile).use { sourceZip ->
              val overlay = HandoffArchiveOverlay(sourceZip, spool)
              val mappingProvenance = os.kei.hyper.home.iconpack.MappingProvenance.Recorder(
                dynamicPorted = dynamicPortedOwners.toCollection(linkedSetOf()),
              )
              val colorOsPackages: Set<String>
              val allExportedAndSkipped: Set<IconPackComponent>
              val nativeAdaptationTargets: Set<IconPackComponent>
              val generatedPaletteNames: Set<String>
              var nativeOverlayDarkAdapted: Set<String> = emptySet()
              var nativeOverlayNativelyDimmed: Set<String> = emptySet()

              if (isNative) {
                val exporter = repository.createExporter()
                val preparedNative = exporter.prepareNativeTargets(
                  pack = pack,
                  targets = exportTargets,
                  systemFallback = effectiveFallback,
                  colorOsFallback = colorOsFallback,
                  installedOnly = installedOnly,
                  preservedPackages = preserved,
                  recommendedMappings = mappings,
                  packageMappingExclusions = custom.packages,
                  check = { caller.ensureActive() },
                )
                val nativeOverlay = try {
                  exporter.applyNativeOverlay(
                    pack = pack,
                    sourceFile = baseIconsFile,
                    overlay = overlay,
                    targets = preparedNative.targets,
                    size = 192,
                    systemFallback = effectiveFallback,
                    colorOsFallback = colorOsFallback,
                    maskPolicy = iconMask,
                    preservedPackages = preserved,
                    recommendedMappings = mappings,
                    packageMappingExclusions = custom.packages,
                    preservedExclusions = preservedExclusions,
                    preopenedSystemRenderer = preparedNative.renderer,
                    manifestFallback = systemFallback,
                    skipNativeDarkDimming = effectiveDimming.isAdaptive,
                    check = { caller.ensureActive() },
                    onNativeProgress = onProgress,
                  ).also { preparedNative.validate() }
                } finally {
                  preparedNative.close()
                }
                colorOsPackages = nativeOverlay.colorOsPackages
                allExportedAndSkipped = (targets + preparedNative.targets).toCollection(linkedSetOf())
                nativeAdaptationTargets = nativeOverlay.nativeAdaptationTargets
                nativeOverlayDarkAdapted = nativeOverlay.darkAdaptedNames
                nativeOverlayNativelyDimmed = nativeOverlay.nativelyDimmedNames
                nativeOverlay.mappedRules.forEach(mappingProvenance::recordRule)
                generatedPaletteNames = if (monetFullBleedIconPadding) {
                  nativeOverlay.fallbackPaletteNames + nativeOverlay.colorOsPackages
                } else emptySet()
              } else {
                val exports = listOfNotNull(lightResult, darkResult)
                colorOsPackages = exports.flatMapTo(linkedSetOf()) { it.colorOsPackages }
                allExportedAndSkipped = (targets + exports.flatMap { it.exportedTargets } +
                  exports.flatMap { it.skippedTargets.map { skip -> skip.component } }).toCollection(linkedSetOf())
                nativeAdaptationTargets = exports.flatMapTo(linkedSetOf()) { it.nativeAdaptationTargets }
                for (export in exports) {
                  export.mappedRules.forEach(mappingProvenance::recordRule)
                }
                generatedPaletteNames = if (monetFullBleedIconPadding) buildSet {
                  addAll(lightMonochromeKeys)
                  for (export in exports) {
                    addAll(export.fallbackPaletteNames)
                    addAll(export.colorOsPackages)
                  }
                } else emptySet()
              }

              onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.ADAPTATIONS))
              val filteredNativeTargets = nativeAdaptationTargets
                .filterNot { it.packageName in custom.packages }
                .mapTo(linkedSetOf()) { it.flattened }
              val generation = IconGenerationManifest(
                colorOsPackages,
                allExportedAndSkipped.mapTo(linkedSetOf()) { it.flattened },
                NativeIconAdaptations(context).read(
                  filteredNativeTargets, sources,
                  progress(ColorOsGenerationStage.ADAPTATIONS),
                ) { caller.ensureActive() },
                installedOnly = installedOnly,
                completeSystemIconConfig = iconMask.enabled,
                iconMaskIdentity = iconMask.identity,
                activeLauncherTargets = targets.filter { it.className != null }.mapTo(linkedSetOf()) { it.flattened },
                preservedIconPackages = preserved,
                recommendedMappings = mappings,
                schemaVersion = IconGenerationManifest.CURRENT_SCHEMA,
                extraIconPackages = extraIcons,
                extraIconStyle = extraIconStyle,
                customIconIdentity = custom.identity,
                monetUnadaptedIcons = monetUnadaptedIcons,
                monetFullBleedIconPadding = monetFullBleedIconPadding,
                darkIconDimming = effectiveDimming.enabled,
                darkIconDimmingScope = effectiveDimming.effectiveScope,
                darkIconDimmingStyle = effectiveDimming.style,
                dynamicIconIdleRate = dynamicIconIdleRate,
                sourceAppearance = sourceAppearance,
              )
              caller.ensureActive()
              onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.STAMPING))
              overlay.exclude(IconBuildInventory.NAMES_PATH)
              overlay.putInMemory(IconBuildInventory.SOURCE_PATH, IconBuildInventory.sourceIdentity(pack).toByteArray(Charsets.UTF_8))
              overlay.putInMemory(IconGenerationManifest.PATH, generation.encode())
              overlay.putInMemory(IconThemeMetadata.PATH, IconThemeMetadata(
                metadata(pack.description.title ?: pack.displayName, 120),
                metadata(resolvedVersion, 80),
                metadata(pack.description.author ?: pack.description.designer, 120),
              ).encode())
              // Resolve legacy style & complete transform_config.xml BEFORE Stage 1 so custom icons,
              // Extra Icons, foreign shields, composite mask, dimming, and Monet share one contract.
              val original = overlay.read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES) {
                caller.ensureActive()
              }
              hasLegacyShapeStyle = NativeIconShapeConfig.usesLegacyStyle(overlay.paths(), original)
              if (!hasLegacyShapeStyle) {
                val entry = sourceZip.getEntry(NativeIconShapeConfig.PATH)
                val validSize = entry == null || entry.size in 0..NativeIconShapeConfig.MAX_BYTES.toLong()
                if (validSize) {
                  val completed = if (iconMask.enabled) iconMask.complete(original)
                  else NativeIconShapeConfig.normalizeMisspelledDynamic(original)
                  if (completed != null && (original == null || !completed.contentEquals(original))) {
                    overlay.putInMemory(NativeIconShapeConfig.PATH, completed)
                  }
                }
              }
              val effectiveArchiveConfig = if (hasLegacyShapeStyle) null else overlay.read(
                NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES,
              ) { caller.ensureActive() }
              val shieldMask = if (hasLegacyShapeStyle) null
              else os.kei.hyper.home.iconpack.IconMaskPolicy.fromConfig(effectiveArchiveConfig)
              hasFullMask = shieldMask != null

              // Stage 1: Overlay custom icons FIRST so foreign shielding, composite shape masking,
              // and generic Monet operate on a single consistent archive state.
              val shapedPaths = hashSetOf<String>()
              val customDarkAdaptedNames = linkedSetOf<String>()
              if (custom.selections.isNotEmpty()) {
                onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.CUSTOM_ICONS))
                if (customExclusions != null) {
                  overlay.paths().filter(customExclusions::containsPath).forEach(overlay::exclude)
                  overlay.read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES) {
                    caller.ensureActive()
                  }?.let { bytes ->
                    val provenance = SystemIconFallbackManifest.decode(bytes)
                    overlay.putInMemory(
                      SystemIconFallbackManifest.PATH,
                      provenance.copy(names = provenance.names.filterNotTo(linkedSetOf(), customExclusions::containsName)).encode(),
                    )
                  }
                }
                val combinedOwners = overlay.paths().mapNotNullTo(hashSetOf()) {
                  os.kei.hyper.home.iconpack.CustomIconResources.owner(it)
                }
                plannedNamesByPkg.values.forEach(combinedOwners::addAll)
                val customReplacements = linkedMapOf<String, ByteArray>()
                custom.resources.forEach { (packageName, resources) ->
                  val launcherClasses = launcherByPkg[packageName].orEmpty()
                  val names = plannedNamesByPkg.getValue(packageName)
                  val pkgComponents = targets.filter { it.packageName == packageName } +
                    launcherClasses.mapNotNull { IconPackComponent.parse("$packageName/$it") }
                  val needsForeignDescriptor = pkgComponents.any {
                    os.kei.hyper.home.iconpack.ForeignLauncherClasses.needsArchiveShield(it, combinedOwners)
                  }
                  val hasDistinctDark = customResourcesHaveDistinctDark(resources)
                  val normalizedResources = normalizeCustomResourcesForArchive(
                    context = context,
                    resources = resources,
                    preservesNativeResources = isNative,
                    needsForeignDescriptor = needsForeignDescriptor,
                    sourceAppearance = sourceAppearance,
                    mask = if (packageName in edits) null else shieldMask,
                    check = { caller.ensureActive() },
                  )
                  val retargeted = os.kei.hyper.home.iconpack.CustomIconResources.retarget(normalizedResources, names)
                  if (packageName in edits) shapedPaths += retargeted.keys
                  customReplacements.putAll(retargeted)
                  if (hasDistinctDark) {
                    retargeted.keys.mapNotNullTo(customDarkAdaptedNames, os.kei.hyper.home.iconpack.CustomIconResources::owner)
                  }
                }
                overlay.putAllInMemory(customReplacements)
                customReplacements.keys.mapNotNullTo(mappingProvenance.customApplied,
                  os.kei.hyper.home.iconpack.CustomIconResources::owner)
                writeStage = ColorOsGenerationStage.CUSTOM_ICONS
              }

              // Stage 2: Extra dark icons run BEFORE ForeignTelegramAliases so foreign-class
              // apps (e.g. MEILOX, OPEN_DISPLAY) are replaced cleanly rather than blocked by
              // premature synthetic layers, and record exact applied names without pruning
              // system frontend entries from SystemIconFallbackManifest.
              if (replaceExtraIcons.isNotEmpty()) {
                onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.CUSTOM_ICONS))
                val extraShape = shieldMask
                val extraColorOsProfile = pack.colorOsProfile
                val useColorOsFallbackGeometry = extraShape == null && !hasLegacyShapeStyle
                val extraColorOsMask = extraColorOsProfile?.takeIf {
                  useColorOsFallbackGeometry
                }?.read(extraColorOsProfile.maskPath) { caller.ensureActive() }?.let { maskBytes ->
                  BitmapFactory.decodeByteArray(maskBytes, 0, maskBytes.size)
                }
                val extraReplacements = try {
                  PublishedExtraIcons.replacements(
                    context = context,
                    paths = overlay.paths(),
                    read = { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                    targets = targets,
                    packages = replaceExtraIcons - custom.packages,
                    check = { caller.ensureActive() },
                    shapeOverride = extraShape,
                    useExplicitShape = true,
                    fixedDark = !isNative && sourceAppearance == IconPackAppearance.DARK,
                    extraStyle = extraIconStyle,
                    onApplied = {
                      mappingProvenance.extraApplied += it
                      mappingProvenance.mappedRules.remove(it)
                    },
                    colorOsStyle = extraColorOsProfile?.style ?: "classic",
                    colorOsMask = extraColorOsMask,
                    useStyleGeometry = useColorOsFallbackGeometry,
                    dimLightTonedNight = !effectiveDimming.isAdaptive &&
                      extraColorOsProfile?.dimsUnadaptedPackIconInDark == true && sourceAppearance != IconPackAppearance.LIGHT,
                    onReplaced = { replaced, written -> overlay.excludeReplaced(replaced, written) },
                  )
                } finally {
                  extraColorOsMask?.recycle()
                }
                if (extraReplacements.isNotEmpty()) {
                  overlay.putAllInMemory(extraReplacements)
                  writeStage = ColorOsGenerationStage.CUSTOM_ICONS
                }
              }

              // Stage 3: Foreign-class shielding runs over the post-custom + post-extra overlay
              // so bare foreign classes introduced by custom icons also shield colliding forks.
              val shieldFallbackMask = shieldMask ?: OriginalIconShape.mask
              val renderOriginalShield: (IconPackComponent, Boolean) -> ByteArray? = { component, dark ->
                val effectiveDark = if (isNative) dark else sourceAppearance.sourceDarkMode(dark)
                OriginalAppIcons.render(context, component, 192, effectiveDark, mask = shieldFallbackMask) {
                  caller.ensureActive()
                }?.let { bitmap ->
                  try {
                    java.io.ByteArrayOutputStream().use { buffer ->
                      check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer))
                      buffer.toByteArray()
                    }
                  } finally { bitmap.recycle() }
                }
              }
              val foreignCandidates = exportTargets.filterNot { it.packageName in custom.packages }
              val preservedForeign = targets.filter {
                it.packageName in preserved && it.packageName !in custom.packages &&
                  os.kei.hyper.home.iconpack.ForeignLauncherClasses.foreignClass(it) != null
              }
              if (foreignCandidates.any { os.kei.hyper.home.iconpack.ForeignLauncherClasses.foreignClass(it) != null } ||
                preservedForeign.isNotEmpty()) {
                val overlayPaths = overlay.paths()
                val bareOwners = if (preservedForeign.isNotEmpty()) {
                  overlayPaths.mapNotNullTo(hashSetOf()) { os.kei.hyper.home.iconpack.CustomIconResources.owner(it) }
                } else emptySet()
                val collidingPreserved = preservedForeign.filter { component ->
                  os.kei.hyper.home.iconpack.ForeignLauncherClasses.foreignClass(component) in bareOwners
                }
                val collidingPreservedPackages = collidingPreserved.mapTo(hashSetOf()) { it.packageName }
                val preservedShieldTargets = if (collidingPreservedPackages.isEmpty()) emptyList() else {
                  targets.filter { it.packageName in collidingPreservedPackages && it.packageName !in custom.packages }
                }
                val shieldResult = ForeignTelegramAliases.build(
                  paths = overlayPaths.asSequence(),
                  targets = foreignCandidates + preservedShieldTargets,
                  check = { caller.ensureActive() },
                  read = { path ->
                    overlay.read(path, os.kei.hyper.home.iconpack.CustomIconResources.MAX_BYTES) { caller.ensureActive() }
                      ?: throw os.kei.hyper.home.iconpack.IconPackException("Missing archive resource: $path")
                  },
                  original = renderOriginalShield,
                )
                if (shieldResult.resources.isNotEmpty()) {
                  overlay.putAllInMemory(shieldResult.resources)
                  mappingProvenance.shieldedOriginal += shieldResult.shieldedOriginalNames
                  mappingProvenance.shieldedAuthored += shieldResult.shieldedAuthoredNames
                }
              }

              // Stage 3.5: Optional on-device NPU super-resolution for low-res (<= 192px) flat
              // raster icons in converted or native packs before shape masking / dimming / Monet.
              if (aiHdIconEnhanceThirdPartyPack) {
                val aiExcluded = mappingProvenance.customApplied + dynamicPortedOwners
                val aiReport = PublishedAiHdPackEnhancement.apply(
                  context = context,
                  overlay = overlay,
                  targets = exportTargets,
                  excludedNames = aiExcluded,
                  check = { caller.ensureActive() },
                )
                if (aiReport.enhancedIcons > 0) {
                  os.kei.hyper.home.status.AppLogStore.record(
                    context,
                    os.kei.hyper.home.status.AppLogStore.Level.INFO,
                    "AI HD pack enhancement upgraded ${aiReport.enhancedIcons} icons " +
                      "(cache=${aiReport.cacheHits}, npu=${aiReport.npuUpscaled})",
                  )
                }
              }

              // Stage 4: Batch-parallel composite shape masking over the unified overlay.
              val maskStartNs = System.nanoTime()
              onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.MASKING))
              val maskPlan = if (iconMask.enabled && !hasLegacyShapeStyle) {
                PublishedIconCompositeMask.plan(
                  overlay.paths(),
                  { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                  { caller.ensureActive() },
                )
              } else null
              if (maskPlan != null) {
                val stage4Candidates = selectStage4MaskCandidates(
                  isNative = isNative,
                  candidates = maskPlan.candidates - shapedPaths,
                  preMaskedPaths = preMaskedPaths,
                  inMemoryOverlayPaths = overlay.inMemory.keys,
                )
                if (stage4Candidates.isNotEmpty()) {
                  val maskingProgress = progress(ColorOsGenerationStage.MASKING)
                  var maskedAny = false
                  PublishedIconCompositeMask.maskBatchParallel(
                    candidates = stage4Candidates,
                    mask = maskPlan.mask,
                    read = { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                    onMasked = { candidate, masked ->
                      maskedAny = true
                      if (candidate in overlay.inMemory) overlay.putInMemory(candidate, masked)
                      else overlay.putSpooled(mapOf(candidate to masked)) { caller.ensureActive() }
                    },
                    onProgress = { done, total -> maskingProgress(done, total, "") },
                    check = { caller.ensureActive() },
                  )
                  if (maskedAny && !runMonet) writeStage = ColorOsGenerationStage.MASKING
                }
              }
              maskMs = (System.nanoTime() - maskStartNs) / 1_000_000L

              // Stage 4.5: Unified dark-mode icon dimming (covered archive icons + uncovered installed apps).
              val dimExcluded = preservedExclusions ?: PreservedIconResources(emptySet(), emptyList())
              val overridden = mappingProvenance.customApplied + mappingProvenance.extraApplied +
                mappingProvenance.shieldedOriginal
              val nativelyDimmedNames = (
                lightResult?.nativelyDimmedNames.orEmpty() +
                  darkResult?.nativelyDimmedNames.orEmpty() +
                  nativeOverlayNativelyDimmed
                ) - overridden + if (
                !effectiveDimming.isAdaptive && extraIconStyle.isLightToned &&
                pack.colorOsProfile?.dimsUnadaptedPackIconInDark == true &&
                sourceAppearance != IconPackAppearance.LIGHT
              ) mappingProvenance.extraApplied else emptySet()
              val perfectAdapted = perfectAdaptedNames(isNative) { path, limit ->
                overlay.read(path, limit) { caller.ensureActive() }
              }
              val darkAdaptedNames = ((perfectAdapted + nativeOverlayDarkAdapted +
                lightResult?.darkAdaptedNames.orEmpty() + darkResult?.darkAdaptedNames.orEmpty()) - overridden) +
                (if (extraIconStyle.isDedicatedDark) mappingProvenance.extraApplied else emptySet()) +
                customDarkAdaptedNames
              val dimResult = if (effectiveDimming.enabled) {
                val dimProgress = progress(ColorOsGenerationStage.DARK)
                os.kei.hyper.home.iconpack.PublishedDarkIconDimming.apply(
                  context = context,
                  config = effectiveDimming,
                  allowNightmodeAnimatingMirror = isNative,
                  collectFlattenedForegrounds = runMonet,
                  paths = overlay.paths(),
                  read = { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                  writeEntries = { entries -> overlay.putSpooled(entries) { caller.ensureActive() } },
                  targets = targets,
                  excluded = dimExcluded,
                  darkAdaptedNames = darkAdaptedNames,
                  nativelyDimmedNames = nativelyDimmedNames,
                  hasLegacyShapeStyle = hasLegacyShapeStyle,
                  onReplaced = { replaced, written -> overlay.excludeReplaced(replaced, written) },
                  onProgress = { done, total -> dimProgress(done, total, "") },
                  check = { caller.ensureActive() },
                )
              } else os.kei.hyper.home.iconpack.PublishedDarkIconDimming.Result(false, emptySet(), emptySet())
              if (dimResult.modified && !runMonet) writeStage = ColorOsGenerationStage.DARK

              // Stage 5: Batch-parallel generic Monet & full-bleed inset over the unified overlay.
              val monetStartNs = System.nanoTime()
              overlay.exclude(PublishedGenericMonet.UNCOVERED_MANIFEST_PATH)
              if (runMonet) {
                val monetProgress = progress(ColorOsGenerationStage.MONET)
                val replacedFancyPaths = hashSetOf<String>()
                val writtenMonetPaths = hashSetOf<String>()
                val writeMonetEntries: (Map<String, ByteArray>) -> Unit = { layers ->
                  writtenMonetPaths.addAll(layers.keys)
                  overlay.putSpooled(layers) { caller.ensureActive() }
                }
                val monetExcluded = dimExcluded
                val monetProvenance = PublishedGenericMonet.ProvenanceRecorder()
                val shapedOwners = shapedPaths.mapNotNullTo(hashSetOf(),
                  os.kei.hyper.home.iconpack.CustomIconResources::owner)
                val monetApplied = PublishedGenericMonet.apply(
                  paths = overlay.paths(),
                  read = { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                  writeEntries = writeMonetEntries,
                  replacedFancyPaths = replacedFancyPaths,
                  enabled = monetUnadaptedIcons,
                  excluded = monetExcluded,
                  insetFullBleed = monetFullBleedIconPadding,
                  generatedPaletteNames = generatedPaletteNames,
                  targets = targets,
                  provenance = monetProvenance,
                  shieldedOriginalNames = mappingProvenance.shieldedOriginal + dimResult.dimmedUncoveredNames,
                  context = context,
                  dimmedAnimatingNames = dimResult.dimmedAnimatingNames,
                  flattenedForegrounds = dimResult.flattenedForegrounds,
                  skipDimmingAnimatingFallback = effectiveDimming.isAdaptive,
                  shapedNames = shapedOwners,
                  onProgress = { done, total -> monetProgress(done, total, "") },
                  onReplaced = { replaced, written -> overlay.excludeReplaced(replaced, written) },
                  check = { caller.ensureActive() },
                )
                val uncoveredApplied = if (monetUnadaptedIcons) {
                  PublishedGenericMonet.applyUncoveredInstalled(
                    context = context,
                    paths = overlay.paths(),
                    read = { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                    writeEntries = writeMonetEntries,
                    targets = targets,
                    excluded = monetExcluded,
                    insetFullBleed = monetFullBleedIconPadding,
                    provenance = monetProvenance,
                    check = { caller.ensureActive() },
                  )
                } else false
                overlay.putInMemory(
                  PublishedGenericMonet.PROVENANCE_MANIFEST_PATH,
                  PublishedGenericMonet.encodeProvenance(monetProvenance.snapshot()),
                )
                if (monetApplied || uncoveredApplied) {
                  overlay.excludeReplaced(replacedFancyPaths, writtenMonetPaths)
                  writeStage = ColorOsGenerationStage.MONET_WRITING
                }
              } else {
                overlay.exclude(PublishedGenericMonet.PROVENANCE_MANIFEST_PATH)
              }
              monetMs = (System.nanoTime() - monetStartNs) / 1_000_000L

              val mappingSnapshot = mappingProvenance.snapshot().copy(
                shapedNames = shapedPaths.mapNotNullTo(linkedSetOf(), CustomIconResources::owner),
                customDigests = custom.selections.associate { it.packageName to it.digest },
              ).let { raw ->
                if (customExclusions == null) raw
                else raw.copy(
                  shieldedOriginal = raw.shieldedOriginal.filterNotTo(linkedSetOf(), customExclusions::containsName),
                  shieldedAuthored = raw.shieldedAuthored.filterNotTo(linkedSetOf(), customExclusions::containsName),
                  mappedRules = raw.mappedRules.filterKeys { !customExclusions.containsName(it) },
                  extraApplied = raw.extraApplied.filterNotTo(linkedSetOf(), customExclusions::containsName),
                  dynamicPorted = raw.dynamicPorted.filterNotTo(linkedSetOf(), customExclusions::containsName),
                )
              }
              if (!mappingSnapshot.isEmpty) {
                overlay.putInMemory(
                  os.kei.hyper.home.iconpack.MappingProvenance.PATH,
                  os.kei.hyper.home.iconpack.MappingProvenance.encode(mappingSnapshot),
                )
              } else {
                overlay.exclude(os.kei.hyper.home.iconpack.MappingProvenance.PATH)
              }

              // Stage 6: Opt-in trigger-driven layer program idle frame-rate throttling keeps the
              // source frame rate during back-home animations so an idle desktop stops redrawing.
              if (dynamicIconIdleRate) {
                for (path in overlay.paths().filter(os.kei.hyper.home.iconpack.LayerProgramIdleRate::isProgramPath)) {
                  val program = overlay.read(path, os.kei.hyper.home.iconpack.LayerProgramIdleRate.MAX_BYTES) {
                    caller.ensureActive()
                  } ?: continue
                  os.kei.hyper.home.iconpack.LayerProgramIdleRate.normalize(program) { caller.ensureActive() }
                    ?.let { overlay.putInMemory(path, it) }
                }
              }
              val limits = repository.archiveLimits
              if (isNative) PublishedQuietLayers.prepare(overlay) { caller.ensureActive() }
              val mamlPaths = MamlNonAsciiPathVerifier.verifyAndRepair(
                overlay,
                maxEntryBytes = limits.maxEntryBytes.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                limits = limits,
                check = { caller.ensureActive() },
              )
              if (mamlPaths.aliasedCount > 0 || mamlPaths.unresolved.isNotEmpty()) {
                android.util.Log.i(
                  "KeiHomePackImport",
                  "MAML paths aliased=${mamlPaths.aliasedCount} unresolvedSample=${mamlPaths.unresolved.size}",
                )
              }
              // Stamp exact post-stage archive capabilities (flattenable static selectors and
              // layer_animating_icons presence) using the same planner as NativeAppearanceVariants.
              val finalPaths = overlay.paths()
              val hasLayerPrograms = finalPaths.any(os.kei.hyper.home.iconpack.LayerProgramIdleRate::isProgramPath)
              val finalSystemNames = overlay.read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES) {
                caller.ensureActive()
              }?.let { runCatching { SystemIconFallbackManifest.decode(it).names }.getOrNull() }.orEmpty()
              val hasFlattenable = os.kei.hyper.home.iconpack.NativeAppearanceVariants.hasFlattenableSelectors(
                paths = finalPaths,
                read = { path, limit -> overlay.read(path, limit) { caller.ensureActive() } },
                systemNames = finalSystemNames,
                generation = generation,
                check = { caller.ensureActive() },
              )
              overlay.putInMemory(
                IconGenerationManifest.PATH,
                generation.copy(
                  flattenableSelectors = hasFlattenable,
                  hasDynamicLayerPrograms = hasLayerPrograms,
                ).encode(),
              )
              overlay
            }
            val writeProgress = progress(writeStage)
            val rawWriteStartNs = System.nanoTime()
            RawIconArchive.write(
              baseIconsFile,
              publishedIcons,
              includes = { path -> path !in overlay.excluded },
              replacements = overlay.inMemory,
              spooled = overlay.spooled.takeUnless { it.isEmpty },
              rawAliases = overlay.rawAliases,
              onProgress = { done, total -> writeProgress(done, total, "") },
              check = { caller.ensureActive() },
              maxOutputBytes = repository.archiveLimits.maxInputBytes,
              limits = repository.archiveLimits,
            )
            rawWriteMs = (System.nanoTime() - rawWriteStartNs) / 1_000_000L
          }
          merged?.delete()
          onProgress(ColorOsGenerationProgress(ColorOsGenerationStage.PACKAGING))
          val mtzStartNs = System.nanoTime()
          val title = xml(pack.displayName)
          val author = xml(pack.description.author ?: "Original icon pack authors")
          val designer = xml(pack.description.designer ?: pack.description.author ?: "Original icon pack authors")
          val version = xml(resolvedVersion)
          val descriptionXml = ("<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<MIUI-Theme><title>$title</title><author>$author</author><designer>$designer</designer>" +
            "<version>$version</version><uiVersion>13</uiVersion>" +
            "<description>Local icon import by KeiHome. Artwork: $title.</description></MIUI-Theme>").toByteArray(Charsets.UTF_8)
          // Themes crops previews to a portrait phone frame, including icons-only components.
          val cover = Bitmap.createBitmap(400, 860, Bitmap.Config.ARGB_8888)
          val previewPng = try {
            val canvas = Canvas(cover)
            canvas.drawColor(Color.rgb(242, 243, 246))
            canvas.drawRect(200f, 0f, 400f, 860f, Paint().apply { color = Color.rgb(35, 36, 40) })
            val lightArtwork = if (sourceAppearance.sourceDarkMode(false)) artwork?.dark else artwork?.light
            val darkArtwork = if (sourceAppearance.sourceDarkMode(true)) artwork?.dark else artwork?.light
            lightArtwork?.let { canvas.drawBitmap(it, 28f, 358f, null) }
            val coverHasDark = sourceAppearance != IconPackAppearance.LIGHT && (
              artwork?.hasDedicatedDark == true ||
                first?.hasDedicatedNightArtwork() == true ||
                pack.colorOsProfile?.isIntrinsicallyDark == true
              )
            val coverAlreadyDimmed = sourceAppearance.sourceDarkMode(true) && artwork?.darkNativelyDimmed == true
            val coverSemantic = effectiveDimming.isAdaptive && !coverHasDark && lightArtwork != null
            if (coverSemantic && lightArtwork != null) {
              val w = lightArtwork.width
              val h = lightArtwork.height
              val pixels = IntArray(w * h).also { lightArtwork.getPixels(it, 0, w, 0, 0, w, h) }
              os.kei.hyper.home.iconpack.perfect.PerfectNightEngine.transformFlat(
                pixels, w, h, { caller.ensureActive() },
              )
              val semanticBitmap = Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
              try {
                canvas.drawBitmap(semanticBitmap, 228f, 358f, null)
              } finally {
                semanticBitmap.recycle()
              }
            } else {
              val nightPaint = if (!coverAlreadyDimmed && effectiveDimming.shouldDim(coverHasDark)) {
                nightDimmingPaint()
              } else null
              darkArtwork?.let { canvas.drawBitmap(it, 228f, 358f, nightPaint) }
            }
            java.io.ByteArrayOutputStream().use { buffer ->
              check(cover.compress(Bitmap.CompressFormat.PNG, 100, buffer))
              buffer.toByteArray()
            }
          } finally { cover.recycle() }
          val mtzResult = MtzEnvelopeWriter.write(
            target = target,
            descriptionXml = descriptionXml,
            iconsFile = publishedIcons,
            previewPng = previewPng,
            onIconsBytes = byteProgress(ColorOsGenerationStage.PACKAGING),
            check = { caller.ensureActive() },
          )
          val mtzMs = (System.nanoTime() - mtzStartNs) / 1_000_000L
          val convertedOrigin = when (pack.format) {
            os.kei.hyper.home.iconpack.IconPackFormat.INSTALLED_APK,
            os.kei.hyper.home.iconpack.IconPackFormat.APK -> "CONVERTED_APK"
            os.kei.hyper.home.iconpack.IconPackFormat.CLASSIC_ZIP -> "CONVERTED_CLASSIC_ZIP"
            os.kei.hyper.home.iconpack.IconPackFormat.MIUI_ICONS,
            os.kei.hyper.home.iconpack.IconPackFormat.MIUI_MTZ ->
              os.kei.hyper.home.xposed.ConvertedIconArchive.LOCAL_NATIVE
          }
          // Fail before creating a native-library entry if local application cannot
          // be admitted. Validate the already-staged publishedIcons in place before deletion.
          val validateStartNs = System.nanoTime()
          try {
            runInterruptible {
              os.kei.hyper.home.xposed.ConvertedIconArchive.inspectPrepared(
                target,
                convertedOrigin,
                publishedIcons,
                os.kei.hyper.home.xposed.ConvertedIconArchive.Digests(mtzResult.iconsSha1, mtzResult.iconsSha256),
              )
            }
          } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
          } catch (failure: Exception) {
            android.util.Log.e("KeiHomePackImport", "Local publication validation failed before native import", failure)
            throw os.kei.hyper.home.iconpack.IconPackException(
              context.getString(os.kei.hyper.home.R.string.pack_local_apply_unavailable) + "\n" + failure.message,
              failure)
          }
          // The next edit may be for a different app. Keep the just-validated archive as its base.
          incremental?.remember(publishedIcons, mtzResult.iconsSha256) { caller.ensureActive() }
          val validateMs = (System.nanoTime() - validateStartNs) / 1_000_000L
          val totalMs = (System.nanoTime() - prepareStartNs) / 1_000_000L
          val maskSummary = if (reused) "maskResources=reused" else "legacyStyle=$hasLegacyShapeStyle fullMask=$hasFullMask"
          val summary = "Prepared ${pack.format} singleEditReuse=$reused maskMode=${iconMask.effectiveMode} " +
            "$maskSummary appearance=$sourceAppearance " +
            "size=${mtzResult.archiveSize}B total=${totalMs}ms " +
            "(mask=${maskMs}ms monet=${monetMs}ms rawWrite=${rawWriteMs}ms mtz=${mtzMs}ms validate=${validateMs}ms)"
          val _ = runCatching { android.util.Log.i("KeiHomePackImport", summary) }
          val _ = runCatching { AppLogStore.record(context, AppLogStore.Level.INFO, summary) }
          return@withContext IconPackHandoff(token, target, pack.id, pack.displayName, convertedOrigin, singleEditReused = reused)
        } finally { publishedIcons.delete() }
      }
    } catch (failure: Throwable) {
      target.delete()
      throw failure
    } finally {
      lightResult?.archive?.delete()
      darkFile?.delete()
      merged?.delete()
    }
  }

  private fun colorOsDynamicEntries(
    pack: IconPackDescriptor, targets: List<IconPackComponent>, appearance: IconPackAppearance,
    darkIconDimming: DarkIconDimmingConfig = DarkIconDimmingConfig.OFF,
    mask: os.kei.hyper.home.iconpack.NativeAdaptiveIconMask? = null,
    check: () -> Unit,
  ): Map<String, ByteArray> {
    val profile = pack.colorOsProfile ?: return emptyMap()
    val output = linkedMapOf<String, ByteArray>()
    val paths = profile.paths()
    val clipLeaves = setOf("day.png", "night.png", "clock_day_bg.png", "night_clock_day_bg.png")
    for ((pkg, group) in targets.distinct().groupBy { it.packageName }) {
      for (target in group) {
        check()
        val name = profile.source(target)?.dynamicName ?: continue
        val kind = when (name) {
          "ic_launcher_calender" -> NativeColorOsDynamicIcon.Kind.CALENDAR
          "ic_launcher_clock" -> NativeColorOsDynamicIcon.Kind.CLOCK
          else -> continue
        }
        val leaves = listOf("day.png", "night.png") + if (kind == NativeColorOsDynamicIcon.Kind.CLOCK)
          listOf("clock_day_bg.png", "clock_day_hour_rectangle.png", "clock_day_minute_rectangle.png",
            "night_clock_day_bg.png", "night_clock_day_hour_rectangle.png", "night_clock_day_minute_rectangle.png")
          else emptyList()
        if (leaves.any { "coloros-dynamic/$name/$it" !in paths }) continue
        val assets = leaves.associateWith { leaf ->
          val rawBytes = profile.read("coloros-dynamic/$name/$leaf", check)
          if (mask == null || leaf !in clipLeaves) {
            rawBytes
          } else {
            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return@associateWith rawBytes
            val clipped = try {
              os.kei.hyper.home.iconpack.IconMaskPolicy.clipIfExceeds(decoded, mask, check, recycleSource = false)
            } catch (failure: Throwable) {
              decoded.recycle()
              throw failure
            }
            if (clipped === decoded) {
              decoded.recycle()
              rawBytes
            } else {
              decoded.recycle()
              try {
                java.io.ByteArrayOutputStream().also { out ->
                  check(clipped.compress(Bitmap.CompressFormat.PNG, 100, out))
                }.toByteArray()
              } finally {
                clipped.recycle()
              }
            }
          }
        }
        val aliases = listOfNotNull(nativeLauncherActivityName(target)) +
          if (group.size == 1 || target.className == null) listOf(pkg) else emptyList()
        val normalized = appearance.normalized()
        val dimsSystemDynamic = normalized == IconPackAppearance.SYSTEM &&
          ColorOsNativeDarkPolicy.dimsDynamicIconInSystemDark(profile.style)
        val shouldDim = appearance == IconPackAppearance.DIM_AT_NIGHT ||
          dimsSystemDynamic ||
          darkIconDimming.shouldDim(hasDedicatedDarkArtwork = normalized != IconPackAppearance.LIGHT)
        for (alias in aliases.distinct()) {
          output.putAll(NativeColorOsDynamicIcon.entries(alias, kind, assets,
            fixedDark = when (normalized) {
              IconPackAppearance.LIGHT -> false
              IconPackAppearance.DARK -> true
              IconPackAppearance.SYSTEM -> null
              IconPackAppearance.DIM_AT_NIGHT -> false
            },
            dim = shouldDim))
        }
      }
    }
    return output
  }

  private fun dimPngBytes(bytes: ByteArray, paint: Paint): ByteArray =
    os.kei.hyper.home.iconpack.PublishedDarkIconDimming.dimPngBytes(bytes, paint)

  private fun nightDimmingPaint() =
    os.kei.hyper.home.iconpack.PublishedDarkIconDimming.nightDimmingPaint()

  private fun iconPackPreviewEntry(pack: IconPackDescriptor, targets: List<IconPackComponent>): os.kei.hyper.home.iconpack.IconPackEntry? {
    val components = targets.toHashSet()
    val packages = targets.mapTo(HashSet()) { it.packageName }
    return pack.entries.firstOrNull { it.component in components || it.nativeName in packages }
      ?: pack.entries.firstOrNull { it.light != null }
  }

  private fun normalizeCustomResourcesForArchive(
    context: Context,
    resources: Map<String, ByteArray>,
    preservesNativeResources: Boolean,
    needsForeignDescriptor: Boolean,
    sourceAppearance: IconPackAppearance,
    mask: os.kei.hyper.home.iconpack.NativeAdaptiveIconMask?,
    check: () -> Unit,
  ): Map<String, ByteArray> {
    val hasProgram = resources.keys.any { path ->
      val stripped = path.removePrefix("nightmode/")
      stripped.startsWith("fancy_icons/") || stripped.startsWith("layer_animating_icons/") ||
        stripped.startsWith("animating_icons/")
    }
    val convertedCompatible = preservesNativeResources || isConvertedCompatibleCustomResources(resources)
    if (convertedCompatible && (preservesNativeResources || sourceAppearance == IconPackAppearance.SYSTEM) &&
      (!needsForeignDescriptor || hasProgram)) {
      return resources
    }
    val dayFlat = resources["res/drawable-xxhdpi/custom.icon.png"]
      ?.takeIf { runCatching { NativeDayNightIcon.pngSize(it) }.isSuccess }
    val nightFlat = resources["nightmode/res/drawable-xxhdpi/custom.icon.png"]
      ?.takeIf { dayFlat != null && runCatching { NativeDayNightIcon.pngSize(it) == NativeDayNightIcon.pngSize(dayFlat) }.getOrDefault(false) }
    if (convertedCompatible && dayFlat != null) {
      val (resolvedDay, resolvedNight) = when (if (preservesNativeResources) IconPackAppearance.SYSTEM else sourceAppearance) {
        IconPackAppearance.LIGHT -> dayFlat to dayFlat
        IconPackAppearance.DARK -> (nightFlat ?: dayFlat) to (nightFlat ?: dayFlat)
        IconPackAppearance.DIM_AT_NIGHT -> dayFlat to dimPngBytes(dayFlat, nightDimmingPaint())
        IconPackAppearance.SYSTEM -> dayFlat to (nightFlat ?: dayFlat)
      }
      val maskBytes = resources["fancy_icons/custom.icon/mask.png"]
      val bgBytes = resources["fancy_icons/custom.icon/bg.png"]
      if (maskBytes != null && bgBytes != null &&
        runCatching { NativePaletteIcon.entries("custom.icon", resolvedDay, resolvedNight, maskBytes, bgBytes) }.isSuccess) {
        return NativePaletteIcon.entries("custom.icon", resolvedDay, resolvedNight, maskBytes, bgBytes)
      }
      return NativeDayNightIcon.artworkEntries(
        "custom.icon", resolvedDay, resolvedNight, requiresNativeDescriptor = needsForeignDescriptor,
      )
    }
    val tempZip = File.createTempFile("custom-norm-", ".zip", context.cacheDir)
    return try {
      ZipOutputStream(tempZip.outputStream()).use { output ->
        for ((path, bytes) in resources) {
          check()
          ImageArchiveZip.writeBytes(output, path, bytes) { check() }
        }
      }
      val now = System.currentTimeMillis()
      val locale = java.util.Locale.getDefault()
      fun renderPng(dark: Boolean): ByteArray? = ZipFile(tempZip).use { zip ->
        val raw = os.kei.hyper.home.xposed.SurfaceIconSnapshotRenderer.render(
          zip = zip,
          name = "custom.icon",
          dark = dark,
          locale = locale,
          now = now,
          check = check,
          resolvedMask = mask,
        ) ?: return@use null
        try {
          val scaled = if (raw.width > 192 || raw.height > 192 || raw.width != raw.height) {
            Bitmap.createScaledBitmap(raw, 192, 192, true)
          } else raw
          try {
            java.io.ByteArrayOutputStream().use { buffer ->
              check(scaled.compress(Bitmap.CompressFormat.PNG, 100, buffer))
              buffer.toByteArray()
            }
          } finally { if (scaled !== raw) scaled.recycle() }
        } finally { raw.recycle() }
      }
      val baseDay = renderPng(false) ?: return resources
      val baseNight = renderPng(true) ?: baseDay
      val (resolvedDay, resolvedNight) = when (if (preservesNativeResources) IconPackAppearance.SYSTEM else sourceAppearance) {
        IconPackAppearance.LIGHT -> baseDay to baseDay
        IconPackAppearance.DARK -> baseNight to baseNight
        IconPackAppearance.DIM_AT_NIGHT -> baseDay to dimPngBytes(baseDay, nightDimmingPaint())
        IconPackAppearance.SYSTEM -> baseDay to baseNight
      }
      NativeDayNightIcon.artworkEntries("custom.icon", resolvedDay, resolvedNight, requiresNativeDescriptor = needsForeignDescriptor)
    } finally { tempZip.delete() }
  }

  private fun isConvertedCompatibleCustomResources(resources: Map<String, ByteArray>): Boolean {
    if (resources.isEmpty()) return false
    val allowedFancy = setOf("manifest.xml", "day.png", "night.png", "mask.png", "bg.png")
    val fancyPaths = hashSetOf<String>()
    val staticLayerDirs = hashSetOf<String>()
    var hasDayFlat = false
    var hasNightFlat = false
    for ((path, bytes) in resources) {
      val stripped = path.removePrefix("nightmode/")
      when {
        stripped == "res/drawable-xxhdpi/custom.icon.png" -> {
          if (runCatching { NativeDayNightIcon.pngSize(bytes) }.isFailure) return false
          if (path.startsWith("nightmode/")) hasNightFlat = true else hasDayFlat = true
        }
        stripped == "res/drawable-xxhdpi/custom.icon/0.png" || stripped == "res/drawable-xxhdpi/custom.icon/1.png" -> {
          if (runCatching { os.kei.hyper.home.xposed.LocalNativeIconValidator.validateStaticImage(bytes) }.isFailure) {
            return false
          }
          staticLayerDirs += path.substringBeforeLast('/')
        }
        !path.startsWith("nightmode/") && stripped.startsWith("fancy_icons/custom.icon/") -> {
          val leaf = stripped.removePrefix("fancy_icons/custom.icon/")
          if (leaf !in allowedFancy) return false
          if (leaf.endsWith(".png") && runCatching { NativeDayNightIcon.pngSize(bytes) }.isFailure) return false
          fancyPaths += path
        }
        else -> return false
      }
    }
    // Every static layer pair must contain both 0.png and 1.png.
    for (dir in staticLayerDirs) {
      if ("$dir/0.png" !in resources || "$dir/1.png" !in resources) return false
    }
    // A day flat PNG without its paired nightmode PNG fails ConvertedIconArchive on day-only custom entries.
    if (hasDayFlat != hasNightFlat) return false
    // Any fancy_icons/ group must strictly satisfy GeneratedNativeIconValidator (exact template + flat byte parity).
    if (fancyPaths.isNotEmpty()) {
      val validFancy = runCatching {
        os.kei.hyper.home.xposed.GeneratedNativeIconValidator.validate(
          name = "custom.icon",
          paths = resources.keys,
          actualPaths = fancyPaths,
          read = { p, maxBytes ->
            val b = resources[p] ?: throw IllegalArgumentException("Missing $p")
            require(b.size.toLong() <= maxBytes)
            b
          },
        )
      }.isSuccess
      if (!validFancy) return false
    }
    return true
  }

  private fun customResourcesHaveDistinctDark(resources: Map<String, ByteArray>): Boolean {
    val dayFlat = resources["res/drawable-xxhdpi/custom.icon.png"]
    val nightFlat = resources["nightmode/res/drawable-xxhdpi/custom.icon.png"]
    if (dayFlat != null && nightFlat != null && !dayFlat.contentEquals(nightFlat)) return true
    val fancyDay = resources["fancy_icons/custom.icon/day.png"]
    val fancyNight = resources["fancy_icons/custom.icon/night.png"]
    if (fancyDay != null && fancyNight != null && !fancyDay.contentEquals(fancyNight)) return true
    return resources.keys.any {
      it.startsWith("nightmode/fancy_icons/") || it.startsWith("nightmode/layer_animating_icons/")
    }
  }

  internal fun selectStage4MaskCandidates(
    isNative: Boolean,
    candidates: Set<String>,
    preMaskedPaths: Set<String>,
    inMemoryOverlayPaths: Set<String>,
  ): List<String> =
    if (isNative || preMaskedPaths.isEmpty()) candidates.toList()
    else candidates.filterNot { it in preMaskedPaths && it !in inMemoryOverlayPaths }

  private fun xml(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
