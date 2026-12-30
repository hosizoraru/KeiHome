package os.kei.hyper.home.iconpack

import android.content.Context
import os.kei.hyper.home.data.RecommendedIconMappings
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipOutputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.IconMaskMode
import os.kei.hyper.home.data.PreservedIcons
import os.kei.hyper.home.status.HandoffArchiveOverlay

internal data class IconPackExportSkip(val component: IconPackComponent, val reason: String)

/** The caller owns [archive] and should delete it after the bridge has consumed it. */
internal data class IconPackExportResult(
  val archive: File,
  val sha256: String,
  val exportedTargets: List<IconPackComponent>,
  val skippedTargets: List<IconPackExportSkip>,
  val aliasCount: Int,
  val darkMode: Boolean,
  val preservesNativeResources: Boolean = false,
  val monochrome: Map<String, ByteArray> = emptyMap(),
  val paletteBackground: ByteArray? = null,
  val monochromeBackgrounds: Map<String, ByteArray> = emptyMap(),
  val fallbackPaletteNames: Set<String> = emptySet(),
  val colorOsPackages: Set<String> = emptySet(),
  val nativeAdaptationTargets: Set<IconPackComponent> = emptySet(),
  val mappedRules: Map<String, IconMappingRule> = emptyMap(),
  val darkAdaptedNames: Set<String> = emptySet(),
  val nativelyDimmedNames: Set<String> = emptySet(),
)

internal class IconPackExporter(private val context: Context, private val limits: IconPackLimits,
  private val perfectSources: (String) -> os.kei.hyper.home.iconpack.perfect.PerfectSystemFallback.Source =
    { os.kei.hyper.home.iconpack.perfect.PerfectSystemFallback.open(context, it) }) {
  /** Reusable completion probe across all uncovered targets; avoids per-app renderer/session allocation. */
  inner class CompletionProbeSession(
    pack: IconPackDescriptor,
    private val systemFallback: SystemIconFallback?,
    systemAppNameMatching: Boolean = false,
    colorOsFallback: IconPackDescriptor? = null,
    preservedPackages: Set<String> = emptySet(),
    recommendedMappings: RecommendedIconMappings = RecommendedIconMappings.snapshot(context),
    packageMappingExclusions: Set<String> = emptySet(),
  ) : java.io.Closeable {
    private val effectivePack = BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores)
    private val matcher = SystemAppNameMatcher(context, effectivePack.entries, systemAppNameMatching,
      BuiltinColorOsMappings.excludedNameMatches(effectivePack, recommendedMappings.colorOsThemeStores))
    private val requiresLive = livePolicy(effectivePack)
    private val system = systemFallback?.let {
      SystemIconFallbackRenderer(context, it, clipOutput = false, perfectOpener = perfectSources)
    }
    private val colorOs = effectivePack.colorOsProfile?.let {
      ColorOsFallbackRenderer(context, style = it.style)
    }
    private val renderer = IconPackRenderer(context).open(
      effectivePack, false, colorOsFallback, clipOutput = false,
      preservedPackages = preservedPackages, recommendedMappings = recommendedMappings,
      packageMappingExclusions = packageMappingExclusions, nameMatcher = matcher,
      fallbackForeignOriginal = false,
    )

    fun canComplete(target: IconPackComponent, check: () -> Unit): Boolean {
      val resolved = renderer.resolve(target)
      val entry = resolved?.entry
      if (effectivePack.colorOsProfile?.source(target)?.requiresLiveIcon == true || requiresLive(target, entry)) return false
      return try {
        val outcome = renderer.renderResolved(resolved, target, 48, check)
        if (outcome != null) {
          outcome.bitmap.recycle()
          return true
        }
        val missingMode = entry == null || (effectivePack.colorOsProfile != null && entry.artwork(false) == null)
        val bitmap = if (!missingMode || system?.requiresLiveSource(target) == true) null
        else if (systemFallback?.isPerfect == true || system?.isSystem(target) == true) {
          system?.render(target, 48, check) ?: colorOs?.render(target, false, 48, check = check)
        } else {
          colorOs?.render(target, false, 48, check = check)
        }
        (bitmap != null).also { bitmap?.recycle() }
      } catch (cancelled: CancellationException) { throw cancelled
      } catch (_: Exception) { false }
    }

    override fun close() {
      try { renderer.close() } finally {
        try { system?.close() } finally { matcher.close() }
      }
    }
  }

  fun openCompletionProbe(
    pack: IconPackDescriptor,
    systemFallback: SystemIconFallback?,
    systemAppNameMatching: Boolean = false,
    colorOsFallback: IconPackDescriptor? = null,
    preservedPackages: Set<String> = emptySet(),
    recommendedMappings: RecommendedIconMappings = RecommendedIconMappings.snapshot(context),
    packageMappingExclusions: Set<String> = emptySet(),
  ): CompletionProbeSession = CompletionProbeSession(
    pack, systemFallback, systemAppNameMatching, colorOsFallback,
    preservedPackages, recommendedMappings, packageMappingExclusions,
  )

  /** Probe only missing candidates; use the same guarded renderers and live-source policy. */
  fun canComplete(pack: IconPackDescriptor, target: IconPackComponent,
    systemFallback: SystemIconFallback?, systemAppNameMatching: Boolean = false,
    colorOsFallback: IconPackDescriptor? = null,
    recommendedMappings: RecommendedIconMappings = RecommendedIconMappings.snapshot(context), check: () -> Unit): Boolean =
    openCompletionProbe(pack, systemFallback, systemAppNameMatching, colorOsFallback,
      recommendedMappings = recommendedMappings).use { it.canComplete(target, check) }

  private fun livePolicy(pack: IconPackDescriptor): (IconPackComponent, IconPackEntry?) -> Boolean {
    val directives = pack.directives.filter { it.tag == "calendar" || it.tag == "dynamic-clock" }
    val components = directives.mapNotNull { it.attributes["component"]?.let(IconPackComponent::parse) }.toSet()
    val drawables = directives.mapNotNull { it.attributes["drawable"]?.let(IconDrawableName::parse) }.toSet()
    val names = drawables.mapTo(HashSet()) { it.name }
    return { target, entry ->
      target in components || IconPackComponent(target.packageName) in components ||
        listOfNotNull(entry?.light, entry?.dark).any { artwork ->
          when (artwork) {
            is IconPackArtwork.Resource -> artwork.drawable in drawables
            is IconPackArtwork.Archive -> artwork.variants.any {
              it.path.substringAfterLast('/').substringBeforeLast('.') in names
            }
          }
        }
    }
  }

  private fun offlineCompletionTargets(
    completion: List<IconPackComponent>, known: List<IconPackComponent>,
    preservedPackages: Set<String>, check: () -> Unit,
  ): List<IconPackComponent> {
    if (completion.isEmpty()) return emptyList()
    val declared = preservedPackages.flatMap { pkg ->
      check()
      try {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
          .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(pkg)
        val flags = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS.toLong()
        context.packageManager.queryIntentActivities(
          intent, android.content.pm.PackageManager.ResolveInfoFlags.of(flags),
        ).mapNotNull { it.activityInfo?.name }.mapNotNull { IconPackComponent.parse("$pkg/$it") }
      } catch (_: android.content.pm.PackageManager.NameNotFoundException) { emptyList()
      } catch (_: SecurityException) { emptyList() }
    }
    val components = (known + declared).distinct()
    val packagesWithActivities = components.filter { it.className != null }.mapTo(hashSetOf()) { it.packageName }
    val packages = components.mapTo(hashSetOf()) { it.packageName } + preservedPackages
    val owners = linkedMapOf<String, MutableSet<IconPackComponent>>()
    for (component in components) {
      check()
      if (component.className == null) continue
      for (name in nativeLauncherIconNames(component).filterNot { it == component.packageName }) {
        owners.getOrPut(name) { linkedSetOf() }.add(component)
      }
    }
    return completion.flatMap { target ->
      check()
      when {
        // Never add a bare package target when an explicit launcher activity already exists for
        // the same package; otherwise APK packs split pkg.Activity (primary) vs pkg (fallback).
        target.className == null && target.packageName in packagesWithActivities -> emptyList()
        target.className != null || target.packageName in packages -> listOf(target)
        else -> {
          val matches = owners[target.packageName]
          // A bare activity stem is not a new package. Drop shared aliases if any owner is preserved.
          if (matches?.any { it.packageName in preservedPackages } == true) emptyList()
          else matches?.toList() ?: listOf(target)
        }
      }
    }.filterNot { it.packageName in preservedPackages }.distinct()
  }

  internal data class NativeOverlayResult(
    val colorOsPackages: Set<String>,
    val nativeAdaptationTargets: Set<IconPackComponent>,
    val fallbackPaletteNames: Set<String>,
    val mappedRules: Map<String, IconMappingRule>,
    val darkAdaptedNames: Set<String> = emptySet(),
    val nativelyDimmedNames: Set<String> = emptySet(),
  )

  internal fun nativeSourceFile(pack: IconPackDescriptor): File {
    val record = (pack.source as? IconPackSource.Imported)?.record
      ?: throw IconPackException("Missing native icon import")
    val source = when (record.format) {
      IconPackFormat.MIUI_MTZ -> record.iconsFile ?: throw IconPackException("Missing native icons module")
      IconPackFormat.MIUI_ICONS -> record.originalFile
      else -> throw IconPackException("Not a native icon pack")
    }
    if (!source.isFile || source.length() !in 1..limits.maxInputBytes) {
      throw IconPackException("Native icon archive is unavailable")
    }
    return source
  }

  internal data class PreparedNativeTargets(
    val targets: List<IconPackComponent>,
    val renderer: SystemIconFallbackRenderer?,
    val validate: () -> Unit,
    val close: () -> Unit,
  )

  internal fun prepareNativeTargets(
    pack: IconPackDescriptor,
    targets: List<IconPackComponent>,
    systemFallback: SystemIconFallback?,
    colorOsFallback: IconPackDescriptor?,
    installedOnly: Boolean,
    preservedPackages: Set<String>,
    recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>,
    check: () -> Unit,
  ): PreparedNativeTargets {
    val pack = BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores)
    val systemRenderer = systemFallback?.let {
      SystemIconFallbackRenderer(context, it, clipOutput = false, perfectOpener = perfectSources)
    }
    return try {
      systemRenderer?.perfectSourceHash
      val normalized = resolveNormalizedTargets(
        pack, targets, systemRenderer, colorOsFallback, installedOnly,
        preservedPackages, recommendedMappings, packageMappingExclusions, check,
      )
      PreparedNativeTargets(
        targets = normalized,
        renderer = systemRenderer,
        validate = { systemRenderer?.validateCompletionSource() },
        close = { systemRenderer?.close() },
      )
    } catch (failure: Throwable) {
      systemRenderer?.close()
      throw failure
    }
  }

  private fun resolveNormalizedTargets(
    pack: IconPackDescriptor,
    targets: List<IconPackComponent>,
    systemRenderer: SystemIconFallbackRenderer?,
    colorOsFallback: IconPackDescriptor?,
    installedOnly: Boolean,
    preservedPackages: Set<String>,
    recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>,
    check: () -> Unit,
  ): List<IconPackComponent> {
    val alternateChannels = targets.filter { TelegramChannelIcons.isFamily(it.packageName) &&
      !TelegramChannelIcons.isDefaultTarget(it) }.mapTo(hashSetOf()) { it.packageName }
    val packageMappings = RecommendedPackageIcons(pack.entries, recommendedMappings)
    fun authoredPackageTargets(source: IconPackDescriptor) = source.entries.mapNotNull { entry ->
      entry.component?.takeIf { it.packageName in RecommendedPackageIcons.TARGETS }
        ?: entry.nativeName?.takeIf { it in RecommendedPackageIcons.TARGETS }?.let(::IconPackComponent)
    }
    val installedPackagesWithActivities = targets.filter { it.className != null }.mapTo(hashSetOf()) { it.packageName }
    val effectiveColorOsFallback = colorOsFallback?.let {
      BuiltinColorOsMappings.selected(it, recommendedMappings.colorOsThemeStores)
    }
    val packagePresence = mutableMapOf<String, Boolean>()
    val packageTargets = (packageMappings.completionTargets() + authoredPackageTargets(pack) + effectiveColorOsFallback?.let {
      (RecommendedPackageIcons(it.entries, recommendedMappings).completionTargets() +
        authoredPackageTargets(it))
        .filterNot { target -> target.packageName in packageMappings.authoredTargets }
    }.orEmpty()).distinct()
      .filterNot { it.packageName in packageMappingExclusions }
      .filterNot { it.className == null && it.packageName in installedPackagesWithActivities }
      .filter { target ->
        !installedOnly || packagePresence.getOrPut(target.packageName) { try {
          context.packageManager.getApplicationInfo(target.packageName,
            android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
          true
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) { false
        } catch (_: SecurityException) { false } }
      }
    val mandatory = (targets + packageTargets).distinct()
    val offline = if (installedOnly) emptyList() else {
      val packOffline = (if (pack.colorOsProfile != null) pack.entries.mapNotNull { it.component }
      else effectiveColorOsFallback?.entries.orEmpty().mapNotNull { it.component }).filterNot {
        it.className == null && it.packageName in installedPackagesWithActivities
      }
      val telegramOffline = (if (recommendedMappings.telegramChannels) TelegramChannelIcons.offlineTargets() else emptyList())
        .filterNot { it.packageName in alternateChannels }
      val systemOffline = offlineCompletionTargets(
        systemRenderer?.completionTargets().orEmpty(),
        targets + pack.entries.mapNotNull { it.component } +
          effectiveColorOsFallback?.entries.orEmpty().mapNotNull { it.component },
        preservedPackages, check,
      )
      (packOffline + telegramOffline + systemOffline).distinct() - mandatory.toSet()
    }
    val maxTargets = minOf(SystemIconFallbackManifest.MAX_NAMES, limits.maxEntries / 2)
    if (mandatory.size > maxTargets) throw IconPackException("Export target limit exceeded")
    val candidates = mandatory + offline.take((maxTargets - mandatory.size).coerceAtLeast(0))
    return candidates.map { target ->
      IconPackComponent.parse(target.flattened) ?: throw IconPackException(
        "Invalid launcher component: ${
          target.flattened.take(160).map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()
        }",
      )
    }.distinct().filterNot { it.packageName in preservedPackages }
  }

  fun export(
    pack: IconPackDescriptor, targets: List<IconPackComponent>, darkMode: Boolean,
    sizePx: Int, systemFallback: SystemIconFallback? = null,
    systemAppNameMatching: Boolean = false, colorOsFallback: IconPackDescriptor? = null,
    installedOnly: Boolean = false, maskPolicy: IconMaskPolicy? = null,
    preservedPackages: Set<String> = PreservedIcons.snapshot(context),
    recommendedMappings: RecommendedIconMappings = RecommendedIconMappings.snapshot(context),
    packageMappingExclusions: Set<String> = emptySet(),
    colorOsSources: ColorOsFallbackRenderer.Sources? = null,
    allowEmpty: Boolean = false,
    includeMonochrome: Boolean = true,
    verifyOutput: Boolean = true,
    allowRuntimeOverride: Boolean = true,
    allowGenericColorOsFallback: Boolean = pack.colorOsProfile != null,
    skipNativeDarkDimming: Boolean = false,
    onProgress: ((Int, Int, String) -> Unit)? = null,
    onNativeProgress: ((ColorOsGenerationProgress) -> Unit)? = null, check: () -> Unit,
  ): IconPackExportResult {
    require(sizePx in 1..512)
    // Supply the light layer explicitly so the renderer can resolve it with native dimming disabled.
    fun IconPackDescriptor.forNightExport(): IconPackDescriptor {
      val profile = colorOsProfile ?: return this
      if (!darkMode || !skipNativeDarkDimming || !profile.dimsUnadaptedPackIconInDark) return this
      return copy(
        colorOsProfile = profile.copy(skipNativeDarkDimming = true),
        entries = entries.map { if (it.dark == null && it.light != null) it.copy(dark = it.light) else it },
      )
    }
    val pack = BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores).forNightExport()
    val colorOsFallback = colorOsFallback?.forNightExport()
    // Explicit local supplemental artwork can also cover future installs.
    systemFallback?.let { SystemIconFallbackRenderer(context, it, clipOutput = false,
      perfectOpener = perfectSources) }.use { systemRenderer ->
      // Pin the source before target collection, including installed-only native imports.
      systemRenderer?.perfectSourceHash
      val normalized = resolveNormalizedTargets(
        pack, targets, systemRenderer, colorOsFallback, installedOnly,
        preservedPackages, recommendedMappings, packageMappingExclusions, check,
      )
      if (pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS) {
        val result = exportNativeModule(pack, normalized, darkMode, sizePx, systemFallback, colorOsFallback, installedOnly,
          maskPolicy, preservedPackages, recommendedMappings, packageMappingExclusions, verifyOutput, check,
          onNativeProgress, skipNativeDarkDimming)
        try {
          systemRenderer?.validateCompletionSource()
          return result
        } catch (failure: Throwable) {
          result.archive.delete()
          throw failure
        }
      }
      SystemAppNameMatcher(context, pack.entries, systemAppNameMatching,
        BuiltinColorOsMappings.excludedNameMatches(pack, recommendedMappings.colorOsThemeStores)).use { nameMatcher ->
      val knownPackages = pack.entries.mapNotNullTo(hashSetOf()) {
        it.component?.packageName ?: it.nativeName?.substringBefore('#')
      }
      val contestedForeignClasses = ForeignLauncherClasses.contestedForeignClasses(normalized, knownPackages)
      val requiresLive = livePolicy(pack)
      val directory = File(context.cacheDir, "icon-pack-exports")
      if (!directory.isDirectory && !directory.mkdirs()) throw IconPackException("Cannot create export staging directory")
      val archive = File.createTempFile("icons-", ".zip", directory)
      val nested = File.createTempFile("verify-", ".zip", directory)
      var success = false
      try {
        val exported = mutableListOf<IconPackComponent>()
        val skipped = mutableListOf<IconPackExportSkip>()
        val names = linkedMapOf<String, ByteArray>()
        val monochrome = linkedMapOf<String, ByteArray>()
        val monochromeBackgrounds = linkedMapOf<String, ByteArray>()
        val fallbackPaletteNames = linkedSetOf<String>()
        val darkAdaptedNames = linkedSetOf<String>()
        val nativelyDimmedNames = linkedSetOf<String>()
        val colorOsPackages = linkedSetOf<String>()
        val nativeAdaptationTargets = linkedSetOf<IconPackComponent>()
        val mappedRules = linkedMapOf<String, IconMappingRule>()
        val colorOs = pack.colorOsProfile ?: colorOsFallback?.colorOsProfile
        val effectiveMaskPolicy = maskPolicy ?: IconMaskPolicy.snapshot(context)
        val maskShape = effectiveMaskPolicy.resolve(null)
        val fallback = if (allowGenericColorOsFallback) {
          colorOs?.let {
            ColorOsFallbackRenderer(
              context,
              style = it.style,
              sources = colorOsSources ?: ColorOsFallbackRenderer.Sources(context),
              useStyleGeometry = (maskShape == null),
            )
          }
        } else null
        val systemNames = linkedSetOf<String>()
        val mask = if (maskShape == null) {
          colorOs?.read(colorOs.maskPath, check)?.let { bytes ->
            GeneratedIconPng.squareSize(bytes)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IconPackException("Invalid ColorOS shape mask")
          }
        } else null
        val colorOsFallbackMask = mask
        fun encodePng(bitmap: Bitmap): ByteArray = try {
          ByteArrayOutputStream().also {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IconPackException("PNG encoding failed")
          }.toByteArray()
        } finally { bitmap.recycle() }
        fun scaledPng(bitmap: Bitmap): ByteArray {
          val scaled = Bitmap.createScaledBitmap(bitmap, sizePx, sizePx, true)
          val owned = if (scaled === bitmap) bitmap.copy(Bitmap.Config.ARGB_8888, false) else scaled
          val finalBitmap = if (maskShape != null) IconMaskPolicy.clipIfExceeds(owned, maskShape, check) else owned
          return encodePng(finalBitmap)
        }
        var paletteBackground = if (colorOs != null) {
          maskShape?.let { encodePng(IconMaskPolicy.rasterizeWhiteMask(it, sizePx)) } ?: mask?.let(::scaledPng)
        } else null
        IconPackRenderer(context, colorOsSources).open(pack, darkMode, colorOsFallback,
          maskPolicy = effectiveMaskPolicy, clipOutput = false, preservedPackages = preservedPackages,
          recommendedMappings = recommendedMappings,
          packageMappingExclusions = packageMappingExclusions,
          nameMatcher = nameMatcher,
          contestedForeignClasses = contestedForeignClasses,
          allowRuntimeOverride = allowRuntimeOverride,
          fallbackForeignOriginal = false,
          reuseBuiltinFd = true).use { renderer ->
          try {
          val sha256Digest = MessageDigest.getInstance("SHA-256")
          ZipOutputStream(java.io.BufferedOutputStream(LimitedOutput(archive.outputStream(), limits.maxInputBytes), 65536)).use { zip ->
            fun write(name: String, png: ByteArray) {
              if (!validNativeIconName(name)) {
                throw IconPackException("Component cannot be represented by a native icon filename")
              }
              sha256Digest.reset()
              val hash = sha256Digest.digest(png)
              val previous = names[name]
              if (previous != null && !previous.contentEquals(hash)) throw IconPackException("Native icon filename collision: $name")
              if (previous != null) return
              names[name] = hash
              ImageArchiveZip.writeBytes(zip, "res/drawable-xxhdpi/$name.png", png, check = check)
            }
            var processed = 0
            onProgress?.invoke(0, normalized.size, "")
            for ((pkg, group) in normalized.groupBy { it.packageName }) {
              check()
              val resolutions = group.associateWith { target -> renderer.resolve(target) }
              val matches = resolutions.mapValues { (_, resolution) -> resolution?.entry }
              // A package fallback is only unambiguous when ALL supplied launcher activities
              // resolve to the same entry. Different activity artwork gets activity aliases only.
              val common = matches.values.takeIf { values -> values.all { it != null } }
                ?.map { it!!.key }?.distinct()?.singleOrNull()
                ?: if ((fallback != null || systemFallback?.isPerfect == true ||
                    systemRenderer?.isSystem(group.first()) == true) && group.size == 1)
                  group.single().flattened else null
              var packageWritten = false
              for ((target, entry) in matches) {
                check()
                onProgress?.invoke(processed++, normalized.size, target.packageName)
                if (colorOs?.source(target)?.requiresLiveIcon == true || requiresLive(target, entry)) {
                  skipped += IconPackExportSkip(target, "Live source handled by native template or original launcher icon")
                  continue
                }
                if (entry == null && fallback == null && systemFallback?.isPerfect != true &&
                  systemRenderer?.isSystem(target) != true && !renderer.hasPackageMapping(target)) {
                  skipped += IconPackExportSkip(target, "No component mapping")
                  continue
                }
                var usedSystemFallback = false
                var usedColorOsFallback = false
                var outcome: IconPackRenderer.RenderOutcome? = null
                val png = try {
                  outcome = renderer.renderResolved(resolutions[target], target, sizePx, check)
                  val missingMode = if (pack.colorOsProfile != null) {
                    entry == null || (entry.artwork(darkMode) == null &&
                      !(darkMode && entry.light != null && pack.colorOsProfile.dimsUnadaptedPackIconInDark))
                  } else {
                    entry == null || (entry.light == null && entry.dark == null)
                  }
                  val bitmap = outcome?.bitmap
                    ?: if (missingMode && systemRenderer?.requiresLiveSource(target) == true) null
                    else if (missingMode && (systemFallback?.isPerfect == true || systemRenderer?.isSystem(target) == true)) {
                      systemRenderer?.render(target, sizePx, darkMode, check)?.also { usedSystemFallback = true }
                        ?: fallback?.also { nativeAdaptationTargets += target; usedColorOsFallback = true }
                          ?.render(target, darkMode, sizePx, mask = colorOsFallbackMask,
                            dimAtNight = !skipNativeDarkDimming, check = check)
                    } else if (missingMode) {
                      fallback?.also { nativeAdaptationTargets += target; usedColorOsFallback = true }
                        ?.render(target, darkMode, sizePx, mask = colorOsFallbackMask,
                          dimAtNight = !skipNativeDarkDimming, check = check)
                    } else null
                  bitmap?.let { encodePng(renderer.maskOutput(it)) }
                } catch (cancelled: CancellationException) { throw cancelled
                } catch (failure: Exception) {
                  skipped += IconPackExportSkip(target, failure.message ?: "Artwork cannot be rendered")
                  continue
                }
                if (png == null) {
                  skipped += IconPackExportSkip(target, "No static artwork for this mode")
                  continue
                }
                val fallbackDimmed = !skipNativeDarkDimming && usedColorOsFallback && darkMode && colorOs != null &&
                  ColorOsNativeDarkPolicy.dimsFallbackInDark(colorOs.style)
                val fallbackNativeDark = skipNativeDarkDimming && usedColorOsFallback && darkMode &&
                  fallback?.hasNativeDayNight(target, check) == true
                val nativelyDimmed = darkMode && !skipNativeDarkDimming &&
                  (outcome?.usedNativeColorOsDimming == true || fallbackDimmed)
                val hasDistinctDarkSource = darkMode && (
                  outcome?.hasDistinctDarkSource == true || usedSystemFallback || fallbackDimmed || fallbackNativeDark
                )
                val resolvedRule = (outcome?.resolvedRule ?: resolutions[target]?.rule)
                  ?.takeIf {
                    !usedSystemFallback && !usedColorOsFallback &&
                      outcome?.usedOriginalAppIcon != true && it.isRecommended
                  }
                val validActivityName = nativeLauncherActivityName(target, contestedForeignClasses)
                  ?.takeIf(::validNativeIconName)
                val validPkg = validNativeIconName(pkg)
                validActivityName?.let { name ->
                  write(name, png)
                  if (resolvedRule != null) mappedRules[name] = resolvedRule
                  if (hasDistinctDarkSource) darkAdaptedNames += name
                  if (nativelyDimmed) nativelyDimmedNames += name
                }
                if (common != null && !packageWritten && validPkg) {
                  write(pkg, png)
                  if (resolvedRule != null) mappedRules[pkg] = resolvedRule
                  if (hasDistinctDarkSource) darkAdaptedNames += pkg
                  if (nativelyDimmed) nativelyDimmedNames += pkg
                  packageWritten = true
                }
                if (target.className == null && !packageWritten && validPkg) {
                  write(pkg, png)
                  if (resolvedRule != null) mappedRules[pkg] = resolvedRule
                  if (hasDistinctDarkSource) darkAdaptedNames += pkg
                  if (nativelyDimmed) nativelyDimmedNames += pkg
                }
                if (usedSystemFallback) {
                  validActivityName?.let(systemNames::add)
                  if (validPkg && (common != null || target.className == null)) systemNames += pkg
                }
                if (includeMonochrome && !usedSystemFallback && (colorOs != null || entry != null)) {
                  val declaredLayers = if (pack.colorOsProfile == null && entry != null) try {
                    renderer.themedLayers(entry, sizePx, check)
                  } catch (cancelled: CancellationException) { throw cancelled
                  } catch (_: Exception) { null } else null
                  val declaredBackground = declaredLayers?.second?.let { background ->
                    try { scaledPng(background).also { if (paletteBackground == null) paletteBackground = it } }
                    finally { background.recycle() }
                  }
                  run {
                    val bitmap = declaredLayers?.first ?: renderer.colorOsMonochrome(target, sizePx, check)
                    if (bitmap != null) {
                      try {
                        require(bitmap.width in 1..512 && bitmap.height == bitmap.width)
                        val maskPng = scaledPng(bitmap)
                        val usable = try { GeneratedIconPng.requireAlphaMask(maskPng, sizePx); true }
                          catch (_: IllegalArgumentException) { false }
                        if (usable) {
                          if (renderer.usedRuntimeMonochrome(target)) colorOsPackages += pkg
                          val fallbackPalette = declaredLayers == null && renderer.colorOsMonochromeIsFallback(target)
                          validActivityName?.let {
                            monochrome[it] = maskPng
                            if (fallbackPalette) fallbackPaletteNames += it
                            declaredBackground?.let { background -> monochromeBackgrounds[it] = background }
                          }
                          if (common != null || target.className == null) {
                            monochrome[pkg] = maskPng
                            if (fallbackPalette) fallbackPaletteNames += pkg
                            declaredBackground?.let { monochromeBackgrounds[pkg] = it }
                          }
                        }
                      } finally { bitmap.recycle() }
                    }
                  }
                }
                exported += target
                if (renderer.usedRuntimeArtwork(target)) colorOsPackages += pkg
              }
            }
            onProgress?.invoke(processed, normalized.size, "")
            systemRenderer?.validateCompletionSource()
            if (systemFallback != null) {
              ImageArchiveZip.writeBytes(zip, SystemIconFallbackManifest.PATH,
                SystemIconFallbackManifest(systemFallback, systemNames, systemAppNameMatching,
                  pack.colorOsProfile == null && colorOsFallback != null,
                  perfectSource = systemRenderer?.perfectSourceHash).encode(), check = check)
            }
          }
          } finally { nativeAdaptationTargets += renderer.nativeAdaptationTargets; mask?.recycle() }
        }
        if (exported.isEmpty()) {
          if (!allowEmpty) throw IconPackException("No selected launcher icons could be exported")
          // A later custom-icon merge supplies the artwork when this base has no coverage.
          check()
          val hash = java.security.MessageDigest.getInstance("SHA-256")
            .digest(archive.readBytes()).joinToString("") { "%02x".format(it) }
          success = true
          return IconPackExportResult(archive, hash, exported, skipped, 0, darkMode)
        }
        val hash = if (verifyOutput) {
          val verified = IconPackArchive(limits).inspect(archive, nested, checkCancelled = check)
          if (verified.format != IconPackFormat.MIUI_ICONS || verified.entries.size != names.size) {
            throw IconPackException("Native icon archive validation failed")
          }
          verified.nativeIconsSha256 ?: throw IconPackException("Missing exported archive checksum")
        } else ""
        check()
        success = true
        return IconPackExportResult(archive, hash, exported, skipped, names.size, darkMode,
          monochrome = monochrome, paletteBackground = paletteBackground, monochromeBackgrounds = monochromeBackgrounds,
          fallbackPaletteNames = fallbackPaletteNames, colorOsPackages = colorOsPackages,
          nativeAdaptationTargets = nativeAdaptationTargets, mappedRules = mappedRules,
          darkAdaptedNames = darkAdaptedNames, nativelyDimmedNames = nativelyDimmedNames)
      } finally {
        nested.delete()
        if (!success) archive.delete()
      }
      }
    }
  }

  /**
   * Compose all native-pack mutations (preserved exclusions, native MAML Monet, recommended
   * completion, ColorOS/system fallback, and raw-aliased default aliases) onto one
   * [HandoffArchiveOverlay] over immutable [sourceFile] without intermediate archive writes.
   */
  internal fun applyNativeOverlay(
    pack: IconPackDescriptor,
    sourceFile: File,
    overlay: HandoffArchiveOverlay,
    targets: List<IconPackComponent>,
    size: Int,
    systemFallback: SystemIconFallback?,
    colorOsFallback: IconPackDescriptor?,
    maskPolicy: IconMaskPolicy?,
    preservedPackages: Set<String>,
    recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>,
    preservedExclusions: PreservedIconResources? = null,
    preopenedSystemRenderer: SystemIconFallbackRenderer? = null,
    manifestFallback: SystemIconFallback? = systemFallback,
    skipNativeDarkDimming: Boolean = false,
    check: () -> Unit,
    onNativeProgress: ((ColorOsGenerationProgress) -> Unit)? = null,
  ): NativeOverlayResult {
    val record = (pack.source as? IconPackSource.Imported)?.record
      ?: throw IconPackException("Missing native icon import")
    onNativeProgress?.invoke(ColorOsGenerationProgress(ColorOsGenerationStage.VALIDATING_NATIVE))
    if (sha256(sourceFile, check) != record.nativeIconsSha256) {
      throw IconPackException("Native icons checksum mismatch")
    }
    onNativeProgress?.invoke(ColorOsGenerationProgress(ColorOsGenerationStage.COMPLETING_NATIVE))
    var liveEntries = pack.entries
    if (preservedPackages.isNotEmpty()) {
      val exclusions = preservedExclusions ?: PreservedIconResources.fromInstalled(context, preservedPackages, targets, check)
      val toExclude = overlay.paths().filter(exclusions::containsPath)
      if (toExclude.isNotEmpty()) overlay.excludeAll(toExclude)
      overlay.read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES, check)?.let { bytes ->
        val previous = SystemIconFallbackManifest.decode(bytes)
        overlay.putInMemory(
          SystemIconFallbackManifest.PATH,
          previous.copy(names = previous.names.filterNot(exclusions::containsName).toSet()).encode(),
        )
      }
      liveEntries = liveEntries.filterNot { it.nativeName?.let(exclusions::containsName) == true }
    }
    val nativeMappingProvenance = MappingProvenance.Recorder()
    val paletteNames = applyNativeMonetToOverlay(overlay, liveEntries, targets, check)
    val family = NativeRecommendedIconCompletion.additions(
      context, pack, targets, size, maskPolicy,
      preservedPackages, recommendedMappings, packageMappingExclusions, sourceFile, limits, check,
      mappingProvenance = nativeMappingProvenance,
    )
    if (family.isNotEmpty()) {
      overlay.putSpooled(family, check)
    }
    val originalNames = liveEntries.mapNotNullTo(linkedSetOf()) { it.nativeName }
    if (family.isNotEmpty()) {
      originalNames += nativeFallbackProtectedNames(family.keys.asSequence())
    }
    val extra = if (colorOsFallback != null) {
      applyColorOsFallbacksToOverlay(
        overlay, targets, originalNames, colorOsFallback,
        systemFallback, manifestFallback ?: SystemIconFallback.DEFAULT, size, maskPolicy,
        preservedPackages, recommendedMappings,
        packageMappingExclusions + RecommendedPackageIcons(pack.entries, RecommendedIconMappings.NONE).authoredTargets,
        check, skipNativeDarkDimming,
      )
    } else {
      if (systemFallback != null) {
        applyNativeFallbacksToOverlay(
          overlay, targets, originalNames, systemFallback, size, maskPolicy,
          preopenedRenderer = preopenedSystemRenderer, check = check,
        )
      }
      null
    }
    val defaultAliases = applyNativeDefaultAliasesToOverlay(overlay, targets, preservedPackages, check)
    val combinedPaletteNames = (paletteNames + extra?.paletteNames.orEmpty()).toMutableSet()
    val combinedRules = (extra?.mappedRules.orEmpty() + nativeMappingProvenance.snapshot().mappedRules).toMutableMap()
    if (defaultAliases.isNotEmpty()) {
      for ((aliasName, sourcePkg) in defaultAliases) {
        combinedRules[sourcePkg]?.let { combinedRules.putIfAbsent(aliasName, it) }
        if (sourcePkg in combinedPaletteNames) combinedPaletteNames += aliasName
      }
      overlay.read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES, check)?.let { bytes ->
        val previous = SystemIconFallbackManifest.decode(bytes)
        val extraSystemNames = defaultAliases.entries.mapNotNullTo(linkedSetOf()) { (aliasName, sourcePkg) ->
          aliasName.takeIf { sourcePkg in previous.names && validNativeIconName(aliasName) }
        }
        if (extraSystemNames.isNotEmpty()) {
          overlay.putInMemory(
            SystemIconFallbackManifest.PATH,
            previous.copy(names = previous.names + extraSystemNames).encode(),
          )
        }
      }
    }
    return NativeOverlayResult(
      colorOsPackages = extra?.colorOsPackages.orEmpty(),
      nativeAdaptationTargets = extra?.nativeAdaptationTargets.orEmpty(),
      fallbackPaletteNames = combinedPaletteNames,
      mappedRules = combinedRules,
      darkAdaptedNames = extra?.darkAdaptedNames.orEmpty(),
      nativelyDimmedNames = extra?.nativelyDimmedNames.orEmpty(),
    )
  }

  /** Native modules already carry their own rendering, masking, animation and mode contracts.
   * Keep every byte and resource qualifier; targets report known exact names, not an allowlist. */
  private fun exportNativeModule(
    pack: IconPackDescriptor, targets: List<IconPackComponent>, darkMode: Boolean, size: Int,
    systemFallback: SystemIconFallback?, colorOsFallback: IconPackDescriptor?, installedOnly: Boolean,
    maskPolicy: IconMaskPolicy?, preservedPackages: Set<String>,
    recommendedMappings: RecommendedIconMappings, packageMappingExclusions: Set<String>,
    verifyOutput: Boolean, check: () -> Unit,
    onNativeProgress: ((ColorOsGenerationProgress) -> Unit)?,
    skipNativeDarkDimming: Boolean,
  ): IconPackExportResult {
    val sourceFile = nativeSourceFile(pack)
    val directory = File(context.cacheDir, "icon-pack-exports")
    if (!directory.isDirectory && !directory.mkdirs()) throw IconPackException("Cannot create export staging directory")
    val archive = File.createTempFile("icons-native-", ".zip", directory)
    val nested = File.createTempFile("verify-", ".zip", directory)
    var success = false
    try {
      val overlayResult: NativeOverlayResult
      val liveNames: Set<String>
      SpoolIconEntries.open(directory, limits).use { spooled ->
        ZipFile(sourceFile).use { baseZip ->
          val overlay = HandoffArchiveOverlay(baseZip, spooled)
          overlayResult = applyNativeOverlay(
            pack = pack,
            sourceFile = sourceFile,
            overlay = overlay,
            targets = targets,
            size = size,
            systemFallback = systemFallback,
            colorOsFallback = colorOsFallback,
            maskPolicy = maskPolicy,
            preservedPackages = preservedPackages,
            recommendedMappings = recommendedMappings,
            packageMappingExclusions = packageMappingExclusions,
            skipNativeDarkDimming = skipNativeDarkDimming,
            check = check,
            onNativeProgress = onNativeProgress,
          )
          liveNames = nativeFallbackProtectedNames(overlay.paths().asSequence())
          if (!overlay.hasChanges) {
            sourceFile.inputStream().use { input ->
              archive.outputStream().use { output -> input.copyTo(output, 65536) }
            }
          } else {
            RawIconArchive.write(
              source = sourceFile,
              output = archive,
              includes = { it !in overlay.excluded },
              replacements = overlay.inMemory,
              spooled = overlay.spooled,
              rawAliases = overlay.rawAliases,
              limits = limits,
              check = check,
              maxOutputBytes = limits.maxInputBytes,
            )
          }
        }
      }
      val (names, hash) = if (verifyOutput) {
        val verified = IconPackArchive(limits).inspect(archive, nested, checkCancelled = check)
        verified.entries.mapNotNullTo(linkedSetOf()) { it.nativeName } to verified.nativeIconsSha256!!
      } else {
        liveNames to sha256(archive, check)
      }
      val covered = targets.filter { target -> nativeLauncherIconNames(target).any { it in names } }
      val skipped = (targets - covered.toSet()).map { IconPackExportSkip(it, "No exact native filename; native aliases are not inferred") }
      check()
      success = true
      return IconPackExportResult(
        archive, hash, covered, skipped, names.size, darkMode,
        preservesNativeResources = true,
        colorOsPackages = overlayResult.colorOsPackages,
        nativeAdaptationTargets = overlayResult.nativeAdaptationTargets,
        fallbackPaletteNames = overlayResult.fallbackPaletteNames,
        mappedRules = overlayResult.mappedRules,
        darkAdaptedNames = overlayResult.darkAdaptedNames,
        nativelyDimmedNames = overlayResult.nativelyDimmedNames,
      )
    } finally {
      nested.delete()
      if (!success) archive.delete()
    }
  }

  private fun applyNativeDefaultAliasesToOverlay(
    overlay: HandoffArchiveOverlay, targets: List<IconPackComponent>, preservedPackages: Set<String>, check: () -> Unit,
  ): Map<String, String> {
    val pm = context.packageManager
    val launchers = hashMapOf<String, Set<String>>()
    val paths = overlay.paths().toList()
    val aliases = NativeDefaultAliasCompletion.plan(paths.toSet(), targets, preservedPackages, { target ->
      check()
      try {
        val activity = requireNotNull(target.className).let {
          if (it.startsWith('.')) target.packageName + it else it
        }
        val info = pm.getActivityInfo(android.content.ComponentName(target.packageName, activity),
          android.content.pm.PackageManager.ComponentInfoFlags.of(0))
        if (info.name != activity) null else {
          val enabled = launchers.getOrPut(target.packageName) {
            check()
            val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
              .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(target.packageName)
            pm.queryIntentActivities(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(0))
              .take(5000).mapNotNull { it.activityInfo?.name }.toSet()
          }
          NativeDefaultAliasCompletion.Identity(info.packageName, info.applicationInfo.packageName,
            info.applicationInfo.icon, info.iconResource, activity in enabled)
        }
      } catch (_: android.content.pm.PackageManager.NameNotFoundException) { null
      } catch (_: SecurityException) { null }
    }, limits, check)
    if (aliases.isEmpty()) return emptyMap()
    val expanded = paths.sumOf { overlay.entrySize(it) ?: 0L }
    val budget = minOf(NativeDefaultAliasCompletion.MAX_COPY_BYTES, limits.maxExpandedBytes - expanded)
    var copied = 0L
    val addedAliases = linkedMapOf<String, String>()
    for (alias in aliases) {
      check()
      val sizes = alias.paths.values.map { overlay.entrySize(it) ?: -1L }
      if (sizes.any { it < 0 || it > limits.maxEntryBytes || it > budget } ||
        sizes.sum() > budget - copied) continue
      val manifests = linkedMapOf<String, ByteArray>()
      var total = sizes.sum()
      for ((destination, source) in alias.paths) {
        if (!alias.movesLottie(destination)) continue
        val original = requireNotNull(overlay.read(source, limits.maxEntryBytes.toInt(), check))
        val rewritten = CustomIconResources.rekey(source, original, alias.target.packageName, alias.name).second
        if (!original.contentEquals(rewritten)) {
          manifests[destination] = rewritten
          total += rewritten.size - original.size
        }
      }
      if (total > budget - copied || manifests.values.any { it.size > limits.maxXmlBytes }) continue
      var aliasCopied = false
      for ((destination, source) in alias.paths) {
        val manifest = manifests[destination]
        if (manifest != null) {
          overlay.putInMemory(destination, manifest)
          aliasCopied = true
        } else if (overlay.putAlias(destination, source, limits.maxEntryBytes.toInt(), check)) {
          aliasCopied = true
        }
      }
      if (aliasCopied) addedAliases[alias.name] = alias.target.packageName
      copied += total
    }
    return addedAliases
  }

  /** Add event-driven Monet only for closed, pixel-proven pairs used by installed targets.
   * All other authored programs (including date/clock programs) are copied unchanged. */
  private fun applyNativeMonetToOverlay(
    overlay: HandoffArchiveOverlay, entries: List<IconPackEntry>, targets: List<IconPackComponent>, check: () -> Unit,
  ): Set<String> {
    val targetNames = targets.flatMapTo(hashSetOf(), ::nativeLauncherIconNames)
    val candidates = entries.filter {
      (it.light as? IconPackArtwork.Archive)?.palettePair == true &&
        it.nativeName in targetNames
    }
    if (candidates.isEmpty()) return emptySet()
    val paletteNames = linkedSetOf<String>()
    fun png(bitmap: Bitmap): ByteArray {
      check()
      return ByteArrayOutputStream().also {
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Cannot encode native mask" }
      }.toByteArray().also { check() }
    }
    val pathsByName = overlay.paths().asSequence()
      .filter { it.startsWith("fancy_icons/") }
      .groupBy { it.substringAfter('/').substringBefore('/') }
    for (entry in candidates) {
      check()
      val name = requireNotNull(entry.nativeName)
      val root = "fancy_icons/$name/"
      val dayPath = (entry.light as? IconPackArtwork.Archive)?.variants?.singleOrNull()?.path ?: continue
      val nightPath = (entry.dark as? IconPackArtwork.Archive)?.variants?.singleOrNull()?.path ?: continue
      val originalPaths = setOf(root + "manifest.xml", dayPath, nightPath)
      if (pathsByName[name].orEmpty().any { it !in originalPaths }) continue
      NativeMamlMonet.read(entry, check) { path ->
        overlay.read(path, 4 * 1024 * 1024, check) ?: byteArrayOf()
      }?.use { artwork ->
        // Provide flat fallbacks only when absent in overlay so NativeAppearanceVariants can flatten without colliding.
        val dayFlat = "res/drawable-xxhdpi/$name.png"
        val nightFlat = "nightmode/$dayFlat"
        val includeFlat = !overlay.contains(dayFlat) && !overlay.contains(nightFlat)
        val rawEntries = NativePaletteIcon.entries(name, artwork.light, artwork.dark,
          png(artwork.foreground), png(artwork.background))
        val generated = if (includeFlat) rawEntries else rawEntries.filterKeys { it.startsWith(root) }
        overlay.excludeReplaced(originalPaths, generated.keys)
        overlay.putSpooled(generated, check)
        paletteNames += name
      }
    }
    return paletteNames
  }

  private data class ColorOsFallbackAdditions(
    val colorOsPackages: Set<String>,
    val nativeAdaptationTargets: Set<IconPackComponent>,
    val paletteNames: Set<String>,
    val mappedRules: Map<String, IconMappingRule> = emptyMap(),
    val darkAdaptedNames: Set<String> = emptySet(),
    val nativelyDimmedNames: Set<String> = emptySet(),
  )

  /** Add only uncovered names; supplied native animations, night trees and artwork stay authoritative. */
  private fun applyColorOsFallbacksToOverlay(
    overlay: HandoffArchiveOverlay, targets: List<IconPackComponent>, covered: Set<String>,
    fallback: IconPackDescriptor, style: SystemIconFallback?,
    manifestStyle: SystemIconFallback = style ?: SystemIconFallback.DEFAULT, size: Int,
    maskPolicy: IconMaskPolicy?, preservedPackages: Set<String>, recommendedMappings: RecommendedIconMappings,
    packageMappingExclusions: Set<String>,
    check: () -> Unit,
    skipNativeDarkDimming: Boolean,
  ): ColorOsFallbackAdditions {
    require(fallback.colorOsProfile != null && fallback.format == IconPackFormat.CLASSIC_ZIP)
    val protected = covered + nativeFallbackProtectedNames(overlay.paths().asSequence())
    val previous = overlay.read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES, check)
      ?.let(SystemIconFallbackManifest::decode)
    val missing = targets.filter { target -> nativeLauncherIconNames(target).none { it in protected } }
    if (missing.isEmpty()) {
      val cleanPrevious = style != null || (previous?.names.isNullOrEmpty() && previous?.perfectSource == null)
      if (previous == null || !previous.colorOsFallback || previous.style != manifestStyle || !cleanPrevious) {
        overlay.putInMemory(
          SystemIconFallbackManifest.PATH,
          SystemIconFallbackManifest(
            manifestStyle,
            if (style == null) emptySet() else previous?.names.orEmpty(),
            previous?.nameMatching == true,
            colorOsFallback = true,
            perfectSource = if (style == null) null else previous?.perfectSource,
          ).encode(),
        )
      }
      return ColorOsFallbackAdditions(emptySet(), emptySet(), emptySet())
    }
    require(previous == null || previous.style == manifestStyle) { "Use the original pack to change a generated fallback" }
    // The outer export already expanded offline targets and resolved their ownership.
    val outerConfig = overlay.read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES, check)
      ?: if (NativeIconShapeConfig.PATH in overlay.paths()) byteArrayOf() else null
    val outerLegacy = NativeIconShapeConfig.usesLegacyStyle(overlay.paths(), outerConfig)
    val effectivePolicy = maskPolicy ?: IconMaskPolicy.snapshot(context)
    val effectiveMaskPath = NativeIconShapeConfig.fullMask(effectivePolicy.complete(outerConfig, outerLegacy))
    val fallbackPolicy = when {
      outerLegacy -> IconMaskPolicy.original()
      effectiveMaskPath != null -> {
        val digest = MessageDigest.getInstance("SHA-256").digest(effectiveMaskPath.toByteArray(Charsets.UTF_8))
          .joinToString("") { "%02x".format(it) }
        IconMaskPolicy(IconMaskMode.CUSTOM, CustomIconMask(effectiveMaskPath, "archive", digest))
      }
      else -> effectivePolicy
    }
    val day = export(fallback, missing, false, size, style, installedOnly = true,
      maskPolicy = fallbackPolicy, preservedPackages = preservedPackages, recommendedMappings = recommendedMappings,
      packageMappingExclusions = packageMappingExclusions, allowEmpty = true,
      includeMonochrome = true, verifyOutput = false, allowGenericColorOsFallback = false, check = check)
    var night: IconPackExportResult? = null
    try {
      night = export(fallback, missing, true, size, style, installedOnly = true,
        maskPolicy = fallbackPolicy, preservedPackages = preservedPackages, recommendedMappings = recommendedMappings,
        packageMappingExclusions = packageMappingExclusions, allowEmpty = true,
        includeMonochrome = false, verifyOutput = false, allowGenericColorOsFallback = false,
        skipNativeDarkDimming = skipNativeDarkDimming, check = check)
      val addedNames = linkedSetOf<String>()
      val addedPaletteNames = linkedSetOf<String>()
      val candidateSystemNames = linkedSetOf<String>()
      var perfectSource: String? = null
      ZipFile(day.archive).use { light ->
        ZipFile(night.archive).use { dark ->
          light.getEntry(SystemIconFallbackManifest.PATH)?.let { entry ->
            val manifest = SystemIconFallbackManifest.decode(light.getInputStream(entry).use { it.readBytes() })
            candidateSystemNames += manifest.names - protected
            perfectSource = manifest.perfectSource
          }
          dark.getEntry(SystemIconFallbackManifest.PATH)?.let { entry ->
            val manifest = SystemIconFallbackManifest.decode(dark.getInputStream(entry).use { it.readBytes() })
            candidateSystemNames += manifest.names - protected
            if (perfectSource == null) perfectSource = manifest.perfectSource
          }
          val systemNames = linkedSetOf<String>()
          light.entries().asSequence().filter { !it.isDirectory &&
            it.name.startsWith("res/drawable-xxhdpi/") && it.name.endsWith(".png") }.forEach { entry ->
            check()
            val name = entry.name.removePrefix("res/drawable-xxhdpi/").removeSuffix(".png")
            if (name in protected) return@forEach
            val other = dark.getEntry(entry.name) ?: return@forEach
            val first = light.getInputStream(entry).use { it.readBytes() }
            val second = dark.getInputStream(other).use { it.readBytes() }
            val mask = day.monochrome[name]
            val background = day.monochromeBackgrounds[name] ?: day.paletteBackground
            val isSystem = name in candidateSystemNames
            val pair = if (mask != null && background != null) {
              addedPaletteNames.add(name)
              NativePaletteIcon.entries(name, first, second, mask, background)
            } else NativeDayNightIcon.artworkEntries(name, first, second, requiresNativeDescriptor = isSystem)
            for (path in pair.keys) {
              require(!overlay.contains(path)) { "Fallback would overwrite supplied artwork: $path" }
            }
            overlay.putSpooled(pair, check)
            addedNames.add(name)
            if (isSystem) systemNames += name
          }
          overlay.putInMemory(
            SystemIconFallbackManifest.PATH,
            SystemIconFallbackManifest(
              manifestStyle,
              if (style == null) emptySet() else systemNames + previous?.names.orEmpty(),
              previous?.nameMatching == true, colorOsFallback = true,
              perfectSource = if (style == null) null else (perfectSource ?: previous?.perfectSource),
            ).encode(),
          )
        }
      }
      val addedPackages = (day.exportedTargets + night.exportedTargets)
        .filter { target -> nativeLauncherIconNames(target).any { it in addedNames } }
        .mapTo(linkedSetOf()) { it.packageName }
      return ColorOsFallbackAdditions(
        colorOsPackages = (day.colorOsPackages + night.colorOsPackages).filterTo(linkedSetOf()) {
          it in addedNames || it in addedPackages
        },
        nativeAdaptationTargets = (day.nativeAdaptationTargets + night.nativeAdaptationTargets).filterTo(linkedSetOf()) {
          nativeLauncherIconNames(it).none { name -> name in protected }
        },
        paletteNames = addedPaletteNames,
        mappedRules = (night.mappedRules + day.mappedRules).filterKeys { it in addedNames },
        darkAdaptedNames = night.darkAdaptedNames.intersect(addedNames),
        nativelyDimmedNames = night.nativelyDimmedNames.filterTo(linkedSetOf()) { it in addedNames },
      )
    } finally { day.archive.delete(); night?.archive?.delete() }
  }

  private fun applyNativeFallbacksToOverlay(
    overlay: HandoffArchiveOverlay, targets: List<IconPackComponent>, covered: Set<String>,
    style: SystemIconFallback, size: Int, maskPolicy: IconMaskPolicy?,
    preopenedRenderer: SystemIconFallbackRenderer? = null,
    check: () -> Unit,
  ) {
    val ownedRenderer = if (preopenedRenderer == null) {
      SystemIconFallbackRenderer(context, style, clipOutput = false, perfectOpener = perfectSources)
    } else null
    val renderer = preopenedRenderer ?: requireNotNull(ownedRenderer)
    try {
      val config = overlay.read(NativeIconShapeConfig.PATH, NativeIconShapeConfig.MAX_BYTES, check)
        ?: if (NativeIconShapeConfig.PATH in overlay.paths()) byteArrayOf() else null
      val shape = (maskPolicy ?: IconMaskPolicy.snapshot(context)).resolve(
        config,
        NativeIconShapeConfig.usesLegacyStyle(overlay.paths(), config),
      )
      val previous = overlay.read(SystemIconFallbackManifest.PATH, SystemIconFallbackManifest.MAX_BYTES, check)
        ?.let(SystemIconFallbackManifest::decode)
      if (previous != null) {
        require(previous.style == style) { "Use the original pack source to change an already-generated fallback" }
      }
      val protected = covered + nativeFallbackProtectedNames(overlay.paths().asSequence())
      var failedRenders = 0
      var firstFailureSample: String? = null
      fun render(target: IconPackComponent, dark: Boolean): ByteArray? {
        val raw = renderer.render(target, size, dark, check) ?: return null
        val bitmap = try { IconMaskPolicy.clip(raw, shape) } finally {
          // clip returns its input only when no shape was selected.
          if (shape != null) raw.recycle()
        }
        return try { ByteArrayOutputStream().also {
          check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
        }.toByteArray() } finally { bitmap.recycle() }
      }
      val addedNames = streamNativeFallbacksToOverlay(
        overlay = overlay,
        targets = targets,
        protected = protected,
        renderPair = { target ->
          val day = try {
            render(target, false)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (interrupted: InterruptedException) {
            throw interrupted
          } catch (failure: Exception) {
            failedRenders++
            if (firstFailureSample == null) {
              firstFailureSample = "${target.flattened} (day): ${failure.message ?: failure.javaClass.simpleName}"
            }
            null
          } ?: return@streamNativeFallbacksToOverlay null
          val night = try {
            render(target, true)
          } catch (cancelled: CancellationException) {
            throw cancelled
          } catch (interrupted: InterruptedException) {
            throw interrupted
          } catch (failure: Exception) {
            failedRenders++
            if (firstFailureSample == null) {
              firstFailureSample = "${target.flattened} (night): ${failure.message ?: failure.javaClass.simpleName}"
            }
            null
          } ?: day
          day to night
        },
        check = check,
      )
      if (failedRenders > 0) {
        val message = "Skipped/fallback $failedRenders native fallback icon render(s); first: $firstFailureSample"
        val _ = runCatching { android.util.Log.w("KeiHomeExporter", message) }
        val _ = runCatching {
          os.kei.hyper.home.status.AppLogStore.record(
            context, os.kei.hyper.home.status.AppLogStore.Level.WARN, message,
          )
        }
      }
      if (ownedRenderer != null) ownedRenderer.validateCompletionSource()
      val mergedNames = previous?.names.orEmpty() + addedNames
      val manifestUnchanged = previous != null &&
        previous.names == mergedNames &&
        previous.perfectSource == renderer.perfectSourceHash &&
        !previous.colorOsFallback
      if (addedNames.isEmpty() && manifestUnchanged) return
      overlay.putInMemory(
        SystemIconFallbackManifest.PATH,
        SystemIconFallbackManifest(
          style,
          mergedNames,
          nameMatching = previous?.nameMatching == true,
          colorOsFallback = false,
          perfectSource = renderer.perfectSourceHash,
        ).encode(),
      )
    } finally {
      ownedRenderer?.close()
    }
  }

  private class LimitedOutput(output: OutputStream, private val limit: Long) : FilterOutputStream(output) {
    private var count = 0L
    private fun reserve(bytes: Int) { count += bytes; if (count > limit) throw IconPackException("Export size limit exceeded") }
    override fun write(value: Int) { reserve(1); out.write(value) }
    override fun write(bytes: ByteArray, offset: Int, length: Int) { reserve(length); out.write(bytes, offset, length) }
  }

  internal companion object {
    /**
     * Streams rendered fallback icon pairs directly to [HandoffArchiveOverlay.putSpooled] per
     * target while retaining only 32-byte SHA-256 digests for collision/override validation.
     */
    internal fun streamNativeFallbacksToOverlay(
      overlay: HandoffArchiveOverlay,
      targets: List<IconPackComponent>,
      protected: Set<String>,
      renderPair: (IconPackComponent) -> Pair<ByteArray, ByteArray>?,
      check: () -> Unit,
    ): Set<String> {
      val addedHashes = linkedMapOf<String, Pair<ByteArray, ByteArray>>()
      val sha256Digest = MessageDigest.getInstance("SHA-256")
      fun digest(bytes: ByteArray): ByteArray {
        sha256Digest.reset()
        return sha256Digest.digest(bytes)
      }
      for ((pkg, group) in targets.groupBy { it.packageName }) {
        for (target in group) {
          check()
          if (nativeLauncherIconNames(target).any { it in protected }) continue
          val (day, night) = renderPair(target) ?: continue
          val sameDayNight = day === night || day.contentEquals(night)
          val dayHash = digest(day)
          val nightHash = if (sameDayNight) dayHash else digest(night)
          val pairHashes = dayHash to nightHash
          val activityName = nativeLauncherActivityName(target)?.takeIf(::validNativeIconName)
          if (activityName != null) {
            val prev = addedHashes[activityName]
            require(prev == null || (prev.first.contentEquals(dayHash) && prev.second.contentEquals(nightHash))) {
              "Native fallback filename collision: $activityName"
            }
          }
          val pkgName = pkg.takeIf { (group.size == 1 || target.className == null) && validNativeIconName(pkg) }
          val candidateNames = buildList(2) {
            if (activityName != null) add(activityName)
            if (pkgName != null && pkgName != activityName) add(pkgName)
          }
          val namesToWrite = candidateNames.filter { name ->
            val prev = addedHashes[name]
            prev == null || !prev.first.contentEquals(dayHash) || !prev.second.contentEquals(nightHash)
          }
          if (namesToWrite.isEmpty()) continue
          val generated = NativeDayNightIcon.entriesForNames(namesToWrite, day, night)
          for (name in namesToWrite) {
            if (name !in addedHashes) {
              val paths = buildList(5) {
                add("res/drawable-xxhdpi/$name.png")
                add("nightmode/res/drawable-xxhdpi/$name.png")
                add("fancy_icons/$name/manifest.xml")
                add("fancy_icons/$name/day.png")
                if (!sameDayNight) add("fancy_icons/$name/night.png")
              }
              for (path in paths) {
                require(!overlay.contains(path)) { "Fallback would overwrite supplied artwork: $path" }
              }
            } else if (sameDayNight) {
              overlay.exclude("fancy_icons/$name/night.png")
            }
          }
          overlay.putSpooled(generated, check)
          for (name in namesToWrite) {
            addedHashes[name] = pairHashes
          }
        }
      }
      return addedHashes.keys
    }
  }
}
