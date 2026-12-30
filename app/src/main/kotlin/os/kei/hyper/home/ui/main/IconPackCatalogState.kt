package os.kei.hyper.home.ui.main

import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackEntry
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.data.ColorOsStyle
import os.kei.hyper.home.data.SystemIconFallback
import java.util.Locale

internal data class IconPackCardData(
  val pack: IconPackDescriptor,
  val matchedApps: Int,
  val previewEntries: List<IconPackEntry>,
  val originalApps: Int = 0,
  val dynamicApps: Int = 0,
) {
  // A descriptor is an immutable catalog snapshot, potentially with thousands
  // of mappings. Publishing UI progress must not walk that entire snapshot.
  override fun equals(other: Any?): Boolean =
    this === other || other is IconPackCardData && pack === other.pack &&
      matchedApps == other.matchedApps && previewEntries == other.previewEntries &&
      originalApps == other.originalApps && dynamicApps == other.dynamicApps

  override fun hashCode(): Int {
    var result = System.identityHashCode(pack)
    result = 31 * result + matchedApps
    result = 31 * result + previewEntries.hashCode()
    result = 31 * result + originalApps
    return 31 * result + dynamicApps
  }
}

internal enum class NativeAutoApplyFailureReason {
  AUTHORIZATION_UNAVAILABLE,
  LAUNCH_FAILED,
  CANCELLED_OR_INCOMPLETE,
  TIMED_OUT,
}

internal data class NativeAutoApplyIssue(
  val token: String,
  val sourceId: String,
  val localId: String,
  val reason: NativeAutoApplyFailureReason,
  val detail: String? = null,
)

internal data class IconPacksUiState(
  val packs: List<IconPackCardData> = emptyList(),
  val loading: Boolean = false,
  val loadingSections: Set<String> = emptySet(),
  val scanned: Boolean = false,
  val importing: Boolean = false,
  val removing: String? = null,
  val error: String? = null,
  val importName: String? = null,
  val failedSources: Int = 0,
  val nativeImporting: String? = null,
  val nativeImportingToken: String? = null,
  val nativeImportingStartedAt: Long? = null,
  val nativeImportingRestored: Boolean = false,
  val nativeImportBackgrounded: Boolean = false,
  val nativeRechecking: Boolean = false,
  val preparing: Boolean = false,
  val generationProgress: IconPackOperationProgress? = null,
  val localImportProgress: IconPackOperationProgress? = null,
  val nativeAssociations: Map<String, String> = emptyMap(),
  val nativeSources: Map<String, String> = emptyMap(),
  val nativeResult: os.kei.hyper.home.status.NativeIconImportReport? = null,
  val autoApplyIssue: NativeAutoApplyIssue? = null,
  val preparedBuildFingerprint: Pair<String, String>? = null,
)

internal enum class IconPackCatalogStatus { ALL, CURRENT, OTHER }
internal enum class IconPackCatalogMatches { ALL, MATCHED, UNMATCHED }

internal data class IconPackCatalogFilter(
  val status: IconPackCatalogStatus = IconPackCatalogStatus.ALL,
  val matches: IconPackCatalogMatches = IconPackCatalogMatches.ALL,
) {
  val isActive: Boolean get() = status != IconPackCatalogStatus.ALL || matches != IconPackCatalogMatches.ALL

  fun accepts(card: IconPackCardData, activePackId: String?): Boolean =
    when (status) {
      IconPackCatalogStatus.ALL -> true
      IconPackCatalogStatus.CURRENT -> card.pack.id == activePackId
      IconPackCatalogStatus.OTHER -> card.pack.id != activePackId
    } && when (matches) {
      IconPackCatalogMatches.ALL -> true
      IconPackCatalogMatches.MATCHED -> card.matchedApps > 0
      IconPackCatalogMatches.UNMATCHED -> card.matchedApps == 0
    }
}

internal fun computeIconPackBuildFingerprint(
  baseSourceId: String,
  appearance: os.kei.hyper.home.data.IconPackAppearance,
  fallback: SystemIconFallback,
  perfectSourceHash: String?,
  systemAppNameMatching: Boolean,
  colorOsForOtherPacks: Boolean,
  installedIconsOnly: Boolean,
  completeSystemIconConfig: Boolean,
  iconMaskIdentity: String,
  preservedPackages: Set<String>,
  recommendedMappings: os.kei.hyper.home.data.RecommendedIconMappings,
  customIconIdentity: String?,
  extraIconPackages: Set<String>,
  monetUnadaptedIcons: Boolean,
  monetFullBleedIconPadding: Boolean,
  staticAppearanceIcons: Boolean,
  darkIconDimming: Boolean = false,
  darkIconDimmingScope: os.kei.hyper.home.data.DarkIconDimmingScope =
    os.kei.hyper.home.data.DarkIconDimmingScope.UNADAPTED_ONLY,
  darkIconDimmingStyle: os.kei.hyper.home.data.DarkIconDimmingStyle = os.kei.hyper.home.data.DarkIconDimmingStyle.DIMMING,
  extraIconStyle: os.kei.hyper.home.iconpack.ExtraIconStyle =
    os.kei.hyper.home.iconpack.ExtraIconStyle.DEFAULT,
  dynamicIconIdleRate: Boolean = false,
  nativeRenderRevision: String? = null,
  nativeFormat: Boolean = false,
  aiHdIconUseForFallback: Boolean = false,
  aiHdIconEnhanceThirdPartyPack: Boolean = false,
): String {
  val payload = buildString {
    append("base=").append(SystemIconFallback.baseSourceId(baseSourceId)).append('\n')
    if (nativeFormat) {
      append("nativeTelegram=").append(os.kei.hyper.home.iconpack.TelegramChannelIcons.NATIVE_REVISION).append('\n')
    }
    nativeRenderRevision?.let { append("nativeRender=").append(it).append('\n') }
    append("appearance=").append(appearance.name).append('\n')
    append("fallback=").append(fallback.name).append('\n')
    append("perfect=").append(perfectSourceHash.orEmpty()).append('\n')
    append("nameMatch=").append(systemAppNameMatching).append('\n')
    append("colorOs=").append(colorOsForOtherPacks).append('\n')
    append("installedOnly=").append(installedIconsOnly).append('\n')
    append("completeConfig=").append(completeSystemIconConfig).append('\n')
    append("mask=").append(iconMaskIdentity).append('\n')
    append("preserved=").append(preservedPackages.sorted().joinToString(",")).append('\n')
    append("mappings=").append(recommendedMappings).append('\n')
    append("custom=").append(customIconIdentity.orEmpty()).append('\n')
    append("extra=").append(extraIconPackages.sorted().joinToString(",")).append('\n')
    if (extraIconPackages.isNotEmpty()) {
      append("extraStyle=").append(extraIconStyle.storageValue).append('\n')
    }
    append("monet=").append(monetUnadaptedIcons).append('\n')
    append("monetInset=").append(monetFullBleedIconPadding).append('\n')
    append("static=").append(staticAppearanceIcons)
    if (darkIconDimming) {
      val config = os.kei.hyper.home.data.DarkIconDimmingConfig(true, darkIconDimmingScope, darkIconDimmingStyle)
      append('\n').append("darkDim=").append(config.effectiveScope.name)
      if (config.isAdaptive) append(":ADAPTIVE")
    }
    if (dynamicIconIdleRate) {
      append('\n').append("idleRate=").append(os.kei.hyper.home.iconpack.LayerProgramIdleRate.REVISION)
    }
    if (aiHdIconUseForFallback) {
      append('\n').append("aiHdFallback=on")
    }
    if (aiHdIconEnhanceThirdPartyPack) {
      append('\n').append("aiHdPackEnhance=on")
    }
  }
  return java.security.MessageDigest.getInstance("SHA-256")
    .digest(payload.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }
}

/** Reuse an imported component only while its source pack, fallback choice, and build settings still match. */
internal fun pendingNativeApplication(
  state: IconPacksUiState,
  activeId: String?,
  fallback: SystemIconFallback? = null,
  expectedBaseSourceId: String? = null,
  expectedFingerprint: String? = null,
) = state.nativeResult?.takeIf {
  activeId != null && it.imported && it.convertedReady != false && it.localId != activeId &&
    (fallback == null || it.sourceId == fallback.sourceId(it.sourceId) ||
      (fallback == SystemIconFallback.DEFAULT && it.sourceId == SystemIconFallback.baseSourceId(it.sourceId))) &&
    (expectedBaseSourceId == null ||
      SystemIconFallback.baseSourceId(it.sourceId) == SystemIconFallback.baseSourceId(expectedBaseSourceId)) &&
    (expectedFingerprint == null || state.preparedBuildFingerprint?.let { (token, fp) ->
      token != it.token || fp == expectedFingerprint
    } != false)
}

internal fun activeCatalogPackId(activeId: String?, state: IconPacksUiState): String? {
  if (activeId == null) return null
  val source = state.nativeSources[activeId] ?: state.nativeAssociations.entries
    .firstOrNull { it.value == activeId }?.key ?: return null
  return SystemIconFallback.baseSourceId(source)
}

internal fun catalogPackRows(state: IconPacksUiState, section: String, activePackId: String?,
  query: String, order: Int, reverse: Boolean,
  filter: IconPackCatalogFilter = IconPackCatalogFilter()): List<IconPackCardData> {
  val needle = query.trim().lowercase(Locale.ROOT)
  fun identity(card: IconPackCardData): String = when (val source = card.pack.source) {
    is IconPackSource.Installed -> source.packageName
    is IconPackSource.Imported -> source.record.originalName
    is IconPackSource.Builtin -> source.record.key
    is IconPackSource.Generated -> "Apple"
  }
  fun updated(card: IconPackCardData): Long = when (val source = card.pack.source) {
    is IconPackSource.Installed -> source.updatedAt
    is IconPackSource.Imported -> source.record.importedAt
    is IconPackSource.Builtin -> 0L
    is IconPackSource.Generated -> source.createdAt
  }
  val name = compareBy<IconPackCardData> { it.pack.displayName.lowercase(Locale.ROOT) }.thenBy { it.pack.id }
  val comparator = when (order) {
    1 -> compareBy<IconPackCardData> { identity(it).lowercase(Locale.ROOT) }.then(name)
    2 -> compareByDescending<IconPackCardData> { updated(it) }.then(name)
    3 -> compareByDescending<IconPackCardData> { it.matchedApps }.then(name)
    else -> name
  }.let { if (reverse) it.reversed() else it }
  return state.packs.asSequence().filter { card ->
    catalogSectionContains(card, section) && filter.accepts(card, activePackId) &&
      (needle.isEmpty() || card.pack.displayName.lowercase(Locale.ROOT).contains(needle) ||
      identity(card).lowercase(Locale.ROOT).contains(needle))
  }.sortedWith(compareByDescending<IconPackCardData> { it.pack.id == activePackId }.then(comparator)).toList()
}

internal fun catalogPackCount(state: IconPacksUiState, section: String): Int =
  state.packs.count { catalogSectionContains(it, section) }

private fun catalogSectionContains(card: IconPackCardData, section: String): Boolean =
  card.pack.builtinKey == null && card.pack.source !is IconPackSource.Generated && when (section) {
    "installed" -> card.pack.format == IconPackFormat.INSTALLED_APK || card.pack.format == IconPackFormat.APK
    "imported" -> card.pack.format != IconPackFormat.INSTALLED_APK && card.pack.format != IconPackFormat.APK
    else -> false
  }

/** Reverse receipts are authoritative. Older owned ColorOS components can be recovered only
 * when their known source and generated title resolve to a single original configuration. */
internal fun currentIconPackSource(
  active: String, title: String?, state: IconPacksUiState, ownedColorOs: Map<String, Boolean>,
  colorOsTitle: (ColorOsStyle, Boolean) -> String,
): IconPackDescriptor? {
  fun resolve(source: String): IconPackDescriptor? {
    val base = SystemIconFallback.baseSourceId(source)
    val id = if (base.startsWith("coloros:")) base.split(':', limit = 4).getOrNull(3) ?: return null else base
    val direct = state.packs.firstOrNull { it.pack.id == id }?.pack
    if (direct != null) return direct.copy(id = base, displayName = title ?: direct.displayName)
    val byLegacy = state.packs.firstOrNull {
      (it.pack.source as? IconPackSource.Builtin)?.record?.legacyIds?.contains(id) == true
    }?.pack
    if (byLegacy != null) {
      val resolvedId = if (base.startsWith("coloros:")) {
        val fields = base.split(':', limit = 4)
        if (fields.size == 4) "coloros:${fields[1]}:${fields[2]}:${byLegacy.id}" else base
      } else byLegacy.id
      return byLegacy.copy(id = resolvedId, displayName = title ?: byLegacy.displayName)
    }
    // Regenerating a standalone Perfect Icons ZIP replaces its SHA-256 while keeping the same
    // producer and display title. Rebind tracking to the latest copy so updates stay discoverable.
    if (title != null && id.length == 64 && id.all { it in '0'..'9' || it in 'a'..'f' }) {
      val regeneratedPerfect = state.packs.map { it.pack }.singleOrNull { candidate ->
        (candidate.source as? IconPackSource.Imported)?.record?.generatedBy ==
          os.kei.hyper.home.iconpack.GeneratedPackProducer.PERFECT &&
          candidate.displayName == title
      }
      if (regeneratedPerfect != null) return regeneratedPerfect
    }
    // Built-in bytes (and thus their store hash) change when new OEM mappings ship.
    // Recover only the exact known style/appearance/ART title; never substitute an APK.
    val fields = base.split(':', limit = 4)
    if (fields.size != 4 || fields[0] != "coloros" || title == null ||
      os.kei.hyper.home.data.IconPackAppearance.entries.none { it.name == fields[2] }) return null
    val style = ColorOsStyle.entries.firstOrNull { it.key == fields[1] } ?: return null
    val updated = state.packs.map { it.pack }.singleOrNull { pack ->
      listOf(false, true).any { art ->
        pack.builtinKey == "coloros-${style.artworkKey}-art-${if (art) "on" else "off"}" &&
          colorOsTitle(style, art) == title
      }
    } ?: return null
    return updated.copy(id = "coloros:${fields[1]}:${fields[2]}:${updated.id}", displayName = title)
  }
  state.nativeSources[active]?.let { return resolve(it) }
  if (active !in ownedColorOs || title == null) return null
  return (state.nativeSources.values + state.nativeAssociations.keys)
    .map { SystemIconFallback.baseSourceId(it) }.distinct().mapNotNull { source ->
      val fields = source.split(':', limit = 4)
      if (fields.size != 4 || fields[0] != "coloros") return@mapNotNull null
      if (os.kei.hyper.home.data.IconPackAppearance.entries.none { it.name == fields[2] }) return@mapNotNull null
      val style = ColorOsStyle.entries.firstOrNull { it.key == fields[1] } ?: return@mapNotNull null
      if (style.usesMonet != ownedColorOs[active]) return@mapNotNull null
      val pack = resolve(source) ?: return@mapNotNull null
      val art = pack.builtinKey == "coloros-${style.artworkKey}-art-on"
      if (pack.builtinKey !in setOf("coloros-${style.artworkKey}-art-on",
          "coloros-${style.artworkKey}-art-off") || colorOsTitle(style, art) != title) null else pack
    }.distinctBy { it.id }.singleOrNull()
}

internal fun iconPackCardData(
  pack: IconPackDescriptor,
  targets: List<IconPackComponent>,
  recommendedMappings: os.kei.hyper.home.data.RecommendedIconMappings =
    os.kei.hyper.home.data.RecommendedIconMappings(),
  preservedPackages: Set<String> = emptySet(),
): IconPackCardData {
  val knownPackages = pack.entries.mapNotNullTo(hashSetOf()) {
    it.component?.packageName ?: it.nativeName?.substringBefore('#')
  }
  val contested = os.kei.hyper.home.iconpack.ForeignLauncherClasses.contestedForeignClasses(targets, knownPackages)
  val resolver = os.kei.hyper.home.iconpack.IconMappingResolver(
    pack, recommendedMappings, preservedPackages, contestedForeignClasses = contested,
  )
  val activeTargets = targets.filterNot { it.packageName in preservedPackages }
  val matches = activeTargets.mapNotNull { target ->
    resolver.resolve(target, dark = false)?.entry?.let { target.packageName to it }
  }
  val dynamicPackages = if (resolver.effectivePack.colorOsProfile == null) emptySet() else activeTargets.filter {
    resolver.effectivePack.colorOsProfile.source(it)?.requiresLiveIcon == true
  }.mapTo(hashSetOf()) { it.packageName }
  return IconPackCardData(pack, matches.map { it.first }.distinct().size,
    matches.map { it.second }.distinctBy { it.key }.take(6)
      .ifEmpty { pack.entries.filter { it.light != null || it.dark != null }.take(6) },
    originalApps = if (resolver.effectivePack.colorOsProfile == null) 0 else
      (activeTargets.map { it.packageName }.toSet() - matches.map { it.first }.toSet() - dynamicPackages).size,
    dynamicApps = dynamicPackages.size)
}
