package os.kei.hyper.home.ui.main

import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.nativeLauncherIconNames

import android.content.Context
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.AppIconPreviews
import os.kei.hyper.home.data.IconCapabilityStatus
import os.kei.hyper.home.data.InstalledIconCapability
import os.kei.hyper.home.iconpack.*
import os.kei.hyper.home.status.CurrentIconSnapshot
import os.kei.hyper.home.status.SystemIconThemeReport

internal typealias IconBrowserOptions = os.kei.hyper.home.data.IconBrowserOptions
internal fun colorOsPaletteLocked(ordinary: Boolean, paletteNames: Set<String>?) = ordinary && paletteNames.isNullOrEmpty()
internal fun isGeneratedPaletteSelector(xml: String): Boolean =
  (xml.contains("keihome_maml_enabled") && xml.contains("keihome_maml_fg_hex")) ||
    (xml.contains("content://settings/system/keihome_maml_palette_state") &&
      xml.contains("name=\"palette_state\" type=\"double\""))
internal data class IconBrowserSource(val revision: String, val pack: IconPackDescriptor,
  val entries: Map<String, IconPackEntry>, val paletteNames: Set<String>, val dynamicNames: Set<String>,
  val nightNames: Set<String> = emptySet(), val systemFallback: SystemIconFallbackManifest? = null,
  val nativeNames: Set<String>? = null, val buildSource: String? = null,
  val generation: IconGenerationManifest? = null,
  val resourceFormats: Map<String, IconResourceFormat> = emptyMap(),
  val uncoveredMonetNames: Set<String> = emptySet(),
  val synthesizedMonetNames: Set<String> = emptySet(),
  val insetMonetNames: Set<String> = emptySet(),
  val monetProvenancePresent: Boolean = false,
  val shieldedOriginalNames: Set<String> = emptySet(),
  val shieldedAuthoredNames: Set<String> = emptySet(),
  val mappedRules: Map<String, IconMappingRule> = emptyMap(),
  val extraAppliedNames: Set<String> = emptySet(),
  val extraProvenancePresent: Boolean = false,
  val dynamicPortedNames: Set<String> = emptySet(),
  val customAppliedNames: Set<String> = emptySet(),
  val mappingProvenancePresent: Boolean = false,
  val hasShapeMaskConfig: Boolean = true,
  val shapedNames: Set<String> = emptySet(),
  val customDigests: Map<String, String> = emptyMap(),
  val invalidCustomDigests: Boolean = false,
) {
  val verifiedCustomIdentity = generation?.customIconIdentity?.takeIf {
    !invalidCustomDigests && (customDigests.isEmpty() || it == CustomIconSnapshot.identityFor(customDigests))
  }

  fun launcherEntry(pkg: String, component: String?) =
    nativeLauncherIconNames(IconPackComponent(pkg, component)).firstNotNullOfOrNull(entries::get)
}
internal data class IconBrowserRow(val app: InstalledIconCapability, val entry: IconPackEntry?,
  val installed: Boolean = true, val dynamic: Boolean = false,
  val systemFallback: os.kei.hyper.home.data.SystemIconFallback? = null,
  val apkApp: InstalledIconCapability = app,
  val uncoveredMonet: Boolean = false,
  val shieldedOriginal: Boolean = false,
  val stockModFallback: Boolean = false) {
  val covered get() = entry != null && systemFallback == null && !uncoveredMonet && !shieldedOriginal && !stockModFallback
  val key get() = if (installed) "${app.userId}:${app.packageName}" else "resource:${entry?.key}"
}

internal suspend fun readBrowserSource(context: Context, report: SystemIconThemeReport): IconBrowserSource? =
  withContext(Dispatchers.IO) {
    val key = report.previewKey ?: return@withContext null
    val file = CurrentIconSnapshot.cache(context).readyFile(key) ?: return@withContext null
    val scratch = java.io.File.createTempFile("browser-scratch-", ".zip", context.cacheDir)
    val caller = currentCoroutineContext()
    val index = try { IconPackArchive().inspect(file, scratch, android.os.Build.VERSION.SDK_INT) { caller.ensureActive() } }
      finally { scratch.delete() }
    val record = StoredIconPack(key, report.title ?: "System icons", 0, index.format, file,
      file, file.length(), index.nativeIconsSha256)
    val pack = IconPackDescriptor("current:$key", report.title ?: "System icons", index.format,
      IconPackSource.Imported(record), index.entries, index.description, notices = index.notices)
    val palettes = hashSetOf<String>(); val dynamic = hashSetOf<String>(); val nights = hashSetOf<String>()
    var fallback: SystemIconFallbackManifest? = null
    var nativeNames: Set<String>? = null
    var buildSource: String? = null
    var generation: IconGenerationManifest? = null
    var monetProvenance: os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.MonetProvenance? = null
    var mappingProvenance: MappingProvenance.Snapshot? = null
    var uncoveredMonetNames: Set<String> = emptySet()
    var hasShapeMaskConfig = false
    ZipFile(file).use { zip ->
      hasShapeMaskConfig = zip.getEntry(NativeIconShapeConfig.PATH) != null
      zip.getEntry(MappingProvenance.PATH)
        ?.takeIf { it.size in 1..MappingProvenance.MAX_BYTES }?.let {
          mappingProvenance = runCatching {
            MappingProvenance.decode(
              zip.getInputStream(it).use { stream ->
                stream.readNBytes(MappingProvenance.MAX_BYTES + 1)
              },
            )
          }.getOrNull()
        }
      zip.getEntry(os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.PROVENANCE_MANIFEST_PATH)
        ?.takeIf { it.size in 1..os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.MAX_UNCOVERED_MANIFEST_BYTES }?.let {
          monetProvenance = runCatching {
            os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.decodeProvenance(
              zip.getInputStream(it).use { stream ->
                stream.readNBytes(os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.MAX_UNCOVERED_MANIFEST_BYTES + 1)
              },
            )
          }.getOrNull()
        }
      if (monetProvenance == null) {
        zip.getEntry(os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.UNCOVERED_MANIFEST_PATH)
          ?.takeIf { it.size in 1..os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.MAX_UNCOVERED_MANIFEST_BYTES }?.let {
            uncoveredMonetNames = runCatching {
              os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.decodeUncoveredNames(
                zip.getInputStream(it).use { stream ->
                  stream.readNBytes(os.kei.hyper.home.iconpack.monet.PublishedGenericMonet.MAX_UNCOVERED_MANIFEST_BYTES + 1)
                },
              )
            }.getOrDefault(emptySet())
          }
      }
      zip.getEntry(IconGenerationManifest.PATH)?.takeIf { it.size in 1..IconGenerationManifest.MAX_BYTES }?.let {
        generation = runCatching { IconGenerationManifest.decode(zip.getInputStream(it).use { stream ->
          stream.readNBytes(IconGenerationManifest.MAX_BYTES + 1)
        }) }.getOrNull()
      }
      zip.getEntry(IconBuildInventory.NAMES_PATH)?.takeIf { it.size in 0..IconBuildInventory.MAX_BYTES }?.let {
        nativeNames = runCatching { IconBuildInventory.decodeNames(zip.getInputStream(it).use { stream ->
          stream.readNBytes(IconBuildInventory.MAX_BYTES + 1)
        }) }.getOrNull()
      }
      zip.getEntry(IconBuildInventory.SOURCE_PATH)?.takeIf { it.size in 1..4096 }?.let {
        buildSource = runCatching { IconBuildInventory.decodeSource(zip.getInputStream(it).use { stream ->
          stream.readNBytes(4097)
        }) }.getOrNull()
      }
      zip.getEntry(SystemIconFallbackManifest.PATH)?.takeIf { it.size in 1..SystemIconFallbackManifest.MAX_BYTES }?.let {
        fallback = runCatching {
          SystemIconFallbackManifest.decode(zip.getInputStream(it).use { stream ->
            stream.readNBytes(SystemIconFallbackManifest.MAX_BYTES + 1)
          })
        }.getOrNull()
      }
      val layerAnimatingNames = hashSetOf<String>()
      val animatingNames = hashSetOf<String>()
      val nightFancyNames = hashSetOf<String>()
      val formats = hashMapOf<String, IconResourceFormat>()
      fun readBounded(path: String, maxBytes: Int): ByteArray? {
        val entry = zip.getEntry(path) ?: return null
        if (entry.isDirectory || entry.size !in 1..maxBytes.toLong()) return null
        val bytes = zip.getInputStream(entry).use { it.readNBytes(maxBytes + 1) }
        return bytes.takeIf { it.size <= maxBytes }
      }
      val allEntries = zip.entries()
      while (allEntries.hasMoreElements()) {
        caller.ensureActive()
        val zipEntry = allEntries.nextElement()
        if (zipEntry.isDirectory) continue
        val path = zipEntry.name
        val nightPrefixed = path.startsWith("nightmode/")
        val stripped = if (nightPrefixed) path.removePrefix("nightmode/") else path
        val parts = stripped.split('/')
        if (parts.size >= 3) {
          when (parts[0]) {
            "layer_animating_icons" -> {
              if (parts[1] !in nights) {
                if ("keihome_night" in parts) {
                  nights += parts[1]
                } else if (parts.last().endsWith(".xml", ignoreCase = true)) {
                  val xmlText = readBounded(path, 256 * 1024)?.decodeToString()
                  if (xmlText != null && (xmlText.contains("__darkmode", ignoreCase = true) ||
                      xmlText.contains("keihome_night", ignoreCase = true))
                  ) {
                    nights += parts[1]
                  }
                }
              }
              layerAnimatingNames += parts[1]
              animatingNames += parts[1]
              if (nightPrefixed) nightFancyNames += parts[1]
            }
            "animating_icons" -> {
              animatingNames += parts[1]
              if (nightPrefixed) nightFancyNames += parts[1]
            }
            "fancy_icons" -> {
              if (nightPrefixed || parts[2] == "nightmode") nightFancyNames += parts[1]
            }
          }
        }
      }
      fun differs(first: String?, second: String?): Boolean {
        val a = first?.let { zip.getEntry(it) } ?: return false
        val b = second?.let { zip.getEntry(it) } ?: return false
        return a.crc != b.crc || a.size != b.size
      }
      fun staticLayersDiffer(lightPath: String?, darkPath: String?): Boolean {
        if (differs(lightPath, darkPath)) return true
        if (lightPath != null && darkPath != null && lightPath.endsWith("/0.png") && darkPath.endsWith("/0.png")) {
          val lightLayer1 = lightPath.removeSuffix("/0.png") + "/1.png"
          val darkLayer1 = darkPath.removeSuffix("/0.png") + "/1.png"
          if (differs(lightLayer1, darkLayer1)) return true
        }
        return false
      }
      index.entries.forEach { entry ->
        caller.ensureActive()
        val name = entry.nativeName ?: return@forEach
        fun selectedPath(dark: Boolean) = (entry.artwork(dark) as? IconPackArtwork.Archive)?.let {
          selectArchiveVariant(it.variants, dark, context.resources.displayMetrics.densityDpi,
            android.os.Build.VERSION.SDK_INT)?.path
        }
        val lightPath = selectedPath(false)
        val darkPath = selectedPath(true)
        if (staticLayersDiffer(lightPath, darkPath) ||
          differs("fancy_icons/$name/day.png", "fancy_icons/$name/night.png") ||
          name in nightFancyNames) nights += name
        val manifest = zip.getEntry("fancy_icons/$name/manifest.xml")
        if (manifest == null) {
          when {
            name in layerAnimatingNames -> {
              dynamic += name
              formats[name] = IconResourceFormat.LAYER_ANIMATING
            }
            name in animatingNames -> {
              dynamic += name
              formats[name] = IconResourceFormat.ANIMATING
            }
            lightPath?.endsWith("/0.png") == true || darkPath?.endsWith("/0.png") == true ->
              formats[name] = IconResourceFormat.LAYERED_STATIC
            else -> formats[name] = IconResourceFormat.STATIC_PNG
          }
          return@forEach
        }
        val xmlBytes = zip.getInputStream(manifest).use { it.readNBytes(256 * 1024) }
        val xml = String(xmlBytes, Charsets.UTF_8)
        val dayBytes = readBounded("fancy_icons/$name/day.png", MAX_PALETTE_ASSET_BYTES)
        val nightBytes = readBounded("fancy_icons/$name/night.png", MAX_PALETTE_ASSET_BYTES)
        val maskBytes = readBounded("fancy_icons/$name/mask.png", MAX_PALETTE_ASSET_BYTES)
        val bgBytes = readBounded("fancy_icons/$name/bg.png", MAX_PALETTE_ASSET_BYTES)
        val paletteBindings = when {
          dayBytes != null && maskBytes != null && bgBytes != null ->
            NativePaletteIcon.recognizes(name, xmlBytes, dayBytes, nightBytes ?: dayBytes, maskBytes, bgBytes)
          else -> isGeneratedPaletteSelector(xml) && maskBytes != null
        }
        val parsedDayNight = if (paletteBindings) null else {
          runCatching { os.kei.hyper.home.iconpack.NativeMamlPair.parse(xmlBytes) }.getOrNull()
        }
        if (parsedDayNight != null && parsedDayNight.light != parsedDayNight.dark &&
          differs("fancy_icons/$name/${parsedDayNight.light}", "fancy_icons/$name/${parsedDayNight.dark}")
        ) nights += name
        if (paletteBindings) {
          palettes += name
          formats[name] = IconResourceFormat.PALETTE_MAML
        } else if (name in layerAnimatingNames) {
          dynamic += name
          formats[name] = IconResourceFormat.LAYER_ANIMATING
        } else if (name in animatingNames) {
          dynamic += name
          formats[name] = IconResourceFormat.ANIMATING
        } else if (parsedDayNight != null) {
          formats[name] = IconResourceFormat.DAY_NIGHT_MAML
        } else {
          dynamic += name
          formats[name] = IconResourceFormat.FANCY_MAML
        }
      }
      IconBrowserSource(
        key, pack, pack.entries.mapNotNull { e -> e.nativeName?.let { it to e } }.toMap(),
        palettes, dynamic, nights, fallback, nativeNames, buildSource, generation, formats,
        uncoveredMonetNames = monetProvenance?.uncovered ?: uncoveredMonetNames,
        synthesizedMonetNames = monetProvenance?.synthesized.orEmpty(),
        insetMonetNames = monetProvenance?.inset.orEmpty(),
        monetProvenancePresent = monetProvenance != null,
        shieldedOriginalNames = mappingProvenance?.shieldedOriginal.orEmpty(),
        shieldedAuthoredNames = mappingProvenance?.shieldedAuthored.orEmpty(),
        mappedRules = mappingProvenance?.mappedRules.orEmpty(),
        extraAppliedNames = mappingProvenance?.extraApplied.orEmpty(),
        extraProvenancePresent = mappingProvenance != null,
        dynamicPortedNames = mappingProvenance?.dynamicPorted.orEmpty(),
        customAppliedNames = mappingProvenance?.customApplied.orEmpty(),
        shapedNames = mappingProvenance?.shapedNames.orEmpty(),
        customDigests = mappingProvenance?.customDigests.orEmpty(),
        invalidCustomDigests = mappingProvenance?.invalidCustomDigests == true,
        mappingProvenancePresent = mappingProvenance != null,
        hasShapeMaskConfig = hasShapeMaskConfig,
      )
    }
  }

private const val MAX_PALETTE_ASSET_BYTES = 4 * 1024 * 1024

internal fun browserRows(apps: List<InstalledIconCapability>, source: IconBrowserSource?,
  options: IconBrowserOptions, query: String): List<IconBrowserRow> {
  val installed = apps.map { app -> currentIconBrowserRow(app, source) }
  val rows = if (options.scope == 2) {
    val used = installed.mapNotNull { it.entry?.key }.toSet()
    val preservedPkgs = source?.generation?.preservedIconPackages.orEmpty()
    installed.filter { it.entry != null } + source?.pack?.entries.orEmpty().filter { entry ->
      val owner = entry.component?.packageName ?: entry.nativeName?.substringBefore('#')
      entry.key !in used && preservedPkgs.none { p -> owner != null && (owner == p || owner.startsWith("$p.")) }
    }.map { entry ->
      val name = entry.component?.packageName ?: entry.nativeName ?: entry.key
      currentIconBrowserRow(InstalledIconCapability(name, name, -1, true, IconCapabilityStatus.UNKNOWN,
        IconCapabilityStatus.UNKNOWN, hasLauncher = false), source, entry, false)
    }
  } else installed
  val result = rows.filter { r ->
    (options.showOverlays || !r.app.overlayApp) &&
      (options.showDevelopmentPackages || !isDevelopmentPackage(r.app.packageName)) &&
      (options.scope != 1 || r.app.hasLauncher) &&
      (options.origin == 0 || (r.installed && (if (options.origin == 1) !r.app.systemApp else r.app.systemApp))) &&
      (options.coverage == 0 || (if (options.coverage == 1) r.covered else !r.covered)) &&
      (when (options.support) {
        1 -> r.app.nightMode == IconCapabilityStatus.DETECTED
        2 -> r.app.monochrome == IconCapabilityStatus.DETECTED
        3 -> r.app.nightMode == IconCapabilityStatus.DETECTED && r.app.monochrome == IconCapabilityStatus.DETECTED
        4 -> r.dynamic || r.app.nightMode == IconCapabilityStatus.UNKNOWN || r.app.monochrome == IconCapabilityStatus.UNKNOWN
        else -> true
      }) && r.app.matchesQuery(query)
  }
  val sorted = when (options.sort) {
    1 -> result.sortedBy { it.app.packageName }
    2 -> result.sortedByDescending { it.app.updatedAt }
    3 -> result.sortedWith(compareByDescending<IconBrowserRow> { it.covered }.thenBy { it.app.label.lowercase() })
    else -> result.sortedWith(compareBy<IconBrowserRow> { it.app.label.lowercase() }.thenBy { it.app.packageName })
  }
  return if (options.reverse) sorted.reversed() else sorted
}

internal fun currentIconBrowserRow(
  app: InstalledIconCapability,
  source: IconBrowserSource?,
  entry: IconPackEntry? = source?.launcherEntry(app.packageName, app.componentName),
  installed: Boolean = true,
): IconBrowserRow {
  val preserved = installed && app.packageName in source?.generation?.preservedIconPackages.orEmpty()
  val effectiveEntry = if (preserved) null else entry
  val name = effectiveEntry?.nativeName
  val dynamic = name in source?.dynamicNames.orEmpty()
  val resolved = if (effectiveEntry == null) app else app.copy(
    nightMode = when {
      name in source?.nightNames.orEmpty() -> IconCapabilityStatus.DETECTED
      dynamic -> IconCapabilityStatus.UNKNOWN
      else -> IconCapabilityStatus.NOT_DETECTED },
    monochrome = when { name in source?.paletteNames.orEmpty() -> IconCapabilityStatus.DETECTED
      dynamic -> IconCapabilityStatus.UNKNOWN; else -> IconCapabilityStatus.NOT_DETECTED },
    monochromeFallbackRecommended = false)
  val stockModFallback = installed && effectiveEntry != null && name != null &&
    source?.nativeNames != null && name !in source.nativeNames
  val fallbackStyle = source?.systemFallback?.takeIf { !stockModFallback && name in it.names }?.style
  val uncoveredMonet = installed && effectiveEntry != null && name != null && !stockModFallback && fallbackStyle == null &&
    (name in source?.uncoveredMonetNames.orEmpty() || app.packageName in source?.uncoveredMonetNames.orEmpty())
  val shieldedOriginal = installed && effectiveEntry != null && name != null && !stockModFallback && fallbackStyle == null &&
    (name in source?.shieldedOriginalNames.orEmpty() || app.packageName in source?.shieldedOriginalNames.orEmpty())
  return IconBrowserRow(resolved, effectiveEntry, installed, dynamic,
    fallbackStyle, apkApp = app, uncoveredMonet = uncoveredMonet, shieldedOriginal = shieldedOriginal,
    stockModFallback = stockModFallback)
}

internal fun inferUncoveredMonetNames(
  source: IconBrowserSource,
  sourcePack: IconPackDescriptor,
  customPackages: Set<String> = emptySet(),
): Set<String> {
  val generation = source.generation ?: return emptySet()
  if (!generation.monetUnadaptedIcons || source.paletteNames.isEmpty()) return emptySet()
  val effectivePack = BuiltinColorOsMappings.selected(sourcePack, generation.recommendedMappings.colorOsThemeStores)
  val packNames = hashSetOf<String>()
  effectivePack.entries.forEach { entry ->
    entry.nativeName?.let(packNames::add)
    entry.component?.let { component ->
      packNames += component.packageName
      packNames.addAll(nativeLauncherIconNames(component))
    }
  }
  val ownerByNativeName = hashMapOf<String, String>()
  generation.activeLauncherTargets.forEach { flattened ->
    IconPackComponent.parse(flattened)?.let { component ->
      nativeLauncherIconNames(component).forEach { nativeName ->
        ownerByNativeName.putIfAbsent(nativeName, component.packageName)
      }
    }
  }
  val extra = generation.extraIconPackages
  val colorOs = generation.colorOsPackages
  val fallbackNames = source.systemFallback?.names.orEmpty()
  return buildSet {
    for (name in source.paletteNames) {
      if (name in packNames || name in fallbackNames) continue
      val ownerPkg = ownerByNativeName[name] ?: name.substringBefore('#')
      if (ownerPkg in packNames || ownerPkg in extra || ownerPkg in colorOs || ownerPkg in customPackages) continue
      val rules = generation.recommendedMappings
      if (rules.telegramChannels && TelegramChannelIcons.isFamily(ownerPkg) &&
        TelegramChannelIcons.offlineTargets().any { it.packageName in packNames }
      ) continue
      if (rules.weiboLite && ownerPkg == RecommendedPackageIcons.WEIBO_LITE &&
        RecommendedPackageIcons.WEIBO in packNames
      ) continue
      if (rules.phoneCompanions && ownerPkg in RecommendedPackageIcons.PHONE_TARGETS &&
        RecommendedPackageIcons.PHONE in packNames
      ) continue
      if (rules.mtManagerCanary && ownerPkg == RecommendedPackageIcons.MT_MANAGER_CANARY &&
        RecommendedPackageIcons.hasMtManagerEntry(packNames)) continue
      add(name)
    }
  }
}

internal fun isDevelopmentPackage(packageName: String): Boolean =
  packageName.contains(".test", ignoreCase = true) || packageName.contains(".baselineprofile", ignoreCase = true)

internal fun peekBrowserPreview(
  model: HomeViewModel,
  row: IconBrowserRow,
  source: IconBrowserSource?,
): AppIconPreviews? =
  if (source == null || row.entry == null) {
    if (row.installed) model.previews.peek(row.app) else null
  } else {
    model.currentPreviews.peek(
      source,
      row.entry,
      packageName = row.app.packageName.takeIf { row.installed },
      userSerial = row.app.userId,
    )
  }

internal suspend fun browserPreview(model: HomeViewModel, row: IconBrowserRow,
  source: IconBrowserSource?): AppIconPreviews = loadPreviewOrEmpty(
  onFailure = { android.util.Log.w("KeiHomeBrowser", "Icon preview is temporarily unavailable", it) },
) {
    if (source == null || row.entry == null) {
      if (row.installed) model.currentPreviews.loadOriginal(source, row.app, model.previews) else AppIconPreviews()
    } else model.currentPreviews.load(source, row.entry,
      packageName = row.app.packageName.takeIf { row.installed }, userSerial = row.app.userId)
}

internal suspend fun loadPreviewOrEmpty(onFailure: (Exception) -> Unit = {},
  load: suspend () -> AppIconPreviews): AppIconPreviews =
  try {
    load()
  } catch (cancelled: kotlinx.coroutines.CancellationException) {
    throw cancelled
  } catch (failure: Exception) {
    onFailure(failure)
    AppIconPreviews()
  }
