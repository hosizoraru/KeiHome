package os.kei.hyper.home.ui.main

import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.data.effectiveFor
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.iconpack.BuiltinColorOsMappings
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ForeignLauncherClasses
import os.kei.hyper.home.iconpack.IconBuildInventory
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.iconpack.IconMappingResolver
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.RecommendedPackageIcons
import os.kei.hyper.home.iconpack.TelegramChannelIcons
import os.kei.hyper.home.iconpack.effectiveDarkIconDimming
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.nativeLauncherIconNames

/** Returns true when the applied theme was built from an installed APK pack whose version changed. */
internal fun iconPackSourceUpdated(
  pack: IconPackDescriptor,
  source: IconBrowserSource,
  fallback: SystemIconFallback,
): Boolean {
  if (pack.source !is IconPackSource.Installed) return false
  val built = source.buildSource ?: return false
  return built != IconBuildInventory.sourceIdentity(pack.copy(id = fallback.sourceId(pack.id)))
}

/** Unknown/unrenderable resources and deliberately uncovered user apps are not update tasks. */
internal fun iconPackNeedsUpdate(pack: IconPackDescriptor, source: IconBrowserSource,
  targets: List<IconPackComponent>, fallback: SystemIconFallback,
  systemPackages: Set<String>, nameMatching: Boolean = false, colorOsForOtherPacks: Boolean = false,
  nativeAdaptations: Map<String, String> = emptyMap(),
  installedOnly: Boolean = false,
  perfectSource: String? = null,
  completeSystemIconConfig: Boolean = false,
  iconMaskIdentity: String = if (completeSystemIconConfig)
    os.kei.hyper.home.iconpack.IconMaskPolicy.DEFAULT_IDENTITY else "original",
  preservedPackages: Set<String> = emptySet(),
  recommendedMappings: RecommendedIconMappings = RecommendedIconMappings(),
  customizedPackages: Set<String> = emptySet(),
  customIconIdentity: String? = null,
  monetUnadaptedIcons: Boolean = false,
  monetFullBleedIconPadding: Boolean = false,
  extraIconPackages: Set<String> = emptySet(),
  extraIconStyle: os.kei.hyper.home.iconpack.ExtraIconStyle =
    os.kei.hyper.home.iconpack.ExtraIconStyle.DEFAULT,
  darkIconDimming: Boolean = false,
  darkIconDimmingScope: os.kei.hyper.home.data.DarkIconDimmingScope =
    os.kei.hyper.home.data.DarkIconDimmingScope.UNADAPTED_ONLY,
  dynamicIconIdleRate: Boolean = false,
  colorOsFallback: IconPackDescriptor? = null,
  appearance: IconPackAppearance = IconPackAppearance.SYSTEM,
  includePalette: Boolean = false,
  canComplete: (IconPackComponent) -> Boolean = { true }): Boolean {
  val effectiveFallback = fallback.effectiveFor(pack)
  val pack = BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores)
  val effectiveDim = effectiveDarkIconDimming(
    pack = pack,
    appearance = appearance,
    config = DarkIconDimmingConfig(darkIconDimming, darkIconDimmingScope),
    includePalette = includePalette,
  )
  val effectiveDarkDimming = effectiveDim.enabled
  val effectiveDimScope = effectiveDim.scope
  val previousMappings = source.generation?.recommendedMappings ?: RecommendedIconMappings()
  if (previousMappings.copy(weiboLite = recommendedMappings.weiboLite,
      mtManagerCanary = recommendedMappings.mtManagerCanary) != recommendedMappings) return true
  val resolver by lazy { IconMappingResolver(pack, recommendedMappings, customizedPackages) }
  if (source.generation?.customIconIdentity != customIconIdentity) return true
  if (source.generation?.extraIconPackages.orEmpty() != extraIconPackages) return true
  if ((source.generation?.darkIconDimming ?: false) != effectiveDarkDimming) return true
  if (effectiveDarkDimming && source.generation?.darkIconDimmingScope != effectiveDimScope) return true
  if ((source.generation?.dynamicIconIdleRate ?: false) != dynamicIconIdleRate) return true
  if ((source.generation?.monetUnadaptedIcons ?: false) != monetUnadaptedIcons) return true
  if ((source.generation?.monetFullBleedIconPadding ?: false) !=
    monetFullBleedIconPadding) return true
  if (monetUnadaptedIcons && source.generation?.schemaVersion?.let {
      it < IconGenerationManifest.LAYERED_MONET_SCHEMA
    } == true) return true
  val nativePack = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS
  if ((fallback == SystemIconFallback.CLASSIC || (monetUnadaptedIcons && nativePack)) &&
    source.generation?.schemaVersion?.let { it < IconGenerationManifest.CLASSIC_FALLBACK_VIEWPORT_SCHEMA } == true) return true
  if ((pack.colorOsProfile != null || source.generation?.colorOsPackages?.isNotEmpty() == true) &&
    source.generation?.schemaVersion?.let { it < 14 } == true) return true
  if (pack.colorOsProfile != null &&
    source.generation?.schemaVersion?.let { it < IconGenerationManifest.COLOR_OS_PLATE_FALLBACK_SCHEMA } == true) return true
  if (pack.colorOsProfile != null &&
    pack.colorOsProfile.style in setOf("material", "pebble", "daylight") &&
    appearance.normalized() != IconPackAppearance.LIGHT &&
    source.generation?.schemaVersion?.let { it < IconGenerationManifest.COLOR_OS_NATIVE_DARK_SCHEMA } == true) return true
  if (source.generation?.schemaVersion?.let { it < IconGenerationManifest.UNIFIED_MASK_POLICY_SCHEMA } == true &&
    (pack.colorOsProfile != null || source.systemFallback?.colorOsFallback == true ||
      iconMaskIdentity.startsWith("custom-"))) return true
  val effectivePreserved = preservedPackages - customizedPackages
  val effectiveExtra = extraIconPackages - effectivePreserved - customizedPackages
  if (effectiveExtra.isNotEmpty() && source.generation?.extraIconStyle != extraIconStyle &&
    ExtraIcon.entries.any { icon ->
      icon.packageName in effectiveExtra && targets.any(icon::accepts)
    }) return true
  if (source.generation?.schemaVersion?.let { it < IconGenerationManifest.LAYERED_EXTRA_ARTWORK_SCHEMA } == true &&
    ExtraIcon.entries.any { icon ->
      icon.adaptiveArtwork != null && icon.packageName in effectiveExtra &&
        targets.any(icon::accepts)
    }) return true
  val effectiveColorOsFallback = if (pack.colorOsProfile == null && colorOsForOtherPacks && colorOsFallback != null) {
    BuiltinColorOsMappings.selected(colorOsFallback, recommendedMappings.colorOsThemeStores)
  } else null
  val appliedProfile = pack.colorOsProfile ?: effectiveColorOsFallback?.colorOsProfile
  if (appliedProfile?.dimsFallbackInDark == true && appearance.normalized() != IconPackAppearance.LIGHT &&
    source.generation?.schemaVersion?.let { it < IconGenerationManifest.COLOR_OS_TINTED_FALLBACK_SCHEMA } == true) return true
  val effectiveFallbackProfileEntries = effectiveColorOsFallback?.entries.orEmpty()
  val colorOsFallbackResolver by lazy {
    effectiveColorOsFallback?.let { IconMappingResolver(it, recommendedMappings, customizedPackages) }
  }
  val donorEntries = pack.entries + effectiveFallbackProfileEntries
  if (previousMappings.weiboLite != recommendedMappings.weiboLite &&
    targets.any { it.packageName == RecommendedPackageIcons.WEIBO_LITE &&
      it.packageName !in effectivePreserved && it.packageName !in customizedPackages }) {
    val withWeibo = RecommendedPackageIcons(
      donorEntries,
      if (recommendedMappings.weiboLite) recommendedMappings else previousMappings,
    )
    if (withWeibo.donor(IconPackComponent(RecommendedPackageIcons.WEIBO_LITE), null) != null) return true
  }
  if (previousMappings.mtManagerCanary != recommendedMappings.mtManagerCanary) {
    val canaryPkg = RecommendedPackageIcons.MT_MANAGER_CANARY
    if (canaryPkg !in effectivePreserved && canaryPkg !in customizedPackages) {
      val mtTargets = targets.filter { it.packageName == canaryPkg }
      val withMtCanary = RecommendedPackageIcons(
        donorEntries,
        if (recommendedMappings.mtManagerCanary) recommendedMappings else previousMappings,
      )
      val hasGeneratedCanary = !recommendedMappings.mtManagerCanary &&
        source.nativeNames.orEmpty().any { it == canaryPkg || it.startsWith("$canaryPkg#") }
      if (mtTargets.any { withMtCanary.donor(it, null) != null } ||
        (hasGeneratedCanary && withMtCanary.donor(IconPackComponent(canaryPkg), null) != null)) {
        return true
      }
    }
  }
  if (source.generation?.preservedIconPackages.orEmpty() != effectivePreserved) return true
  if (source.generation?.schemaVersion?.let { it < 3 } == true ||
    (source.generation?.completeSystemIconConfig ?: false) != completeSystemIconConfig ||
    (completeSystemIconConfig && (source.generation?.schemaVersion?.let { it < 4 } == true ||
      source.generation?.iconMaskIdentity != iconMaskIdentity)) ||
    (source.generation?.installedOnly ?: false) != installedOnly) return true
  val effectiveNameMatching = nameMatching &&
    pack.format != IconPackFormat.MIUI_MTZ && pack.format != IconPackFormat.MIUI_ICONS
  if (source.buildSource != null &&
    !os.kei.hyper.home.iconpack.IconBuildInventory.matchesSourceIdentity(source.buildSource, pack, fallback)) return true
  val expectedColorOs = colorOsForOtherPacks && pack.colorOsProfile == null
  if (source.systemFallback != null) {
    val validSuppressedColorOs = effectiveFallback == null && expectedColorOs &&
      source.systemFallback.style == fallback && source.systemFallback.colorOsFallback &&
      source.systemFallback.names.isEmpty() && source.systemFallback.perfectSource == null
    if (!validSuppressedColorOs && source.systemFallback.style != effectiveFallback) return true
  }
  if (effectiveFallback?.isPerfect == true && perfectSource != null && source.systemFallback?.perfectSource != perfectSource) return true
  if ((source.systemFallback?.colorOsFallback == true) != expectedColorOs) return true
  if (pack.format != IconPackFormat.MIUI_MTZ && pack.format != IconPackFormat.MIUI_ICONS &&
    source.systemFallback != null && source.systemFallback.nameMatching != effectiveNameMatching) return true
  val names = source.nativeNames ?: return false
  val eligible = targets.filterNot { it.packageName in effectivePreserved }
  if (eligible.any { target ->
      target.packageName !in customizedPackages &&
        TelegramChannelIcons.foreignLauncherClass(target) != null &&
        ((source.generation?.schemaVersion ?: 0) < IconGenerationManifest.FOREIGN_SHIELD_SCHEMA ||
          nativeLauncherActivityName(target) !in names)
    }) return true
  if (targets.any { target ->
      target.packageName !in customizedPackages &&
        ForeignLauncherClasses.isolatedForeignClass(target) != null &&
        ForeignLauncherClasses.needsArchiveShield(target, names) &&
        nativeLauncherActivityName(target) !in names
    }) return true
  val converted = pack.format !in setOf(IconPackFormat.MIUI_MTZ, IconPackFormat.MIUI_ICONS)
  if (converted && source.generation?.schemaVersion?.let { it < 7 } == true) return true
  if (converted && source.generation?.schemaVersion?.let { it >= 6 } == true &&
    activeLauncherSelectionChanged(source, eligible, names)) return true
  if (source.generation?.nativeAdaptations?.any { (target, fingerprint) ->
      nativeAdaptations[target]?.let { it != fingerprint } == true } == true) return true
  return eligible.any { target ->
    if (target.packageName in customizedPackages) return@any false
    val aliases = nativeLauncherIconNames(target)
    val perfect = effectiveFallback?.isPerfect == true
    if (aliases.any { it in names } || target.flattened in source.generation?.considered.orEmpty() ||
      pack.colorOsProfile?.source(target)?.requiresLiveIcon == true) false else {
      if (effectiveDarkDimming && !os.kei.hyper.home.iconpack.monet.MonetCandidatePlanner.isLiveDynamicPackage(target.packageName)) {
        return@any true
      }
      val exact = resolver.exactMatch(target)
      val mapped = exact != null
      val colorOs = (pack.colorOsProfile != null &&
        ColorOsFallbackRenderer.dynamicReason(target.packageName, null) == null &&
        target.packageName != "com.xiaomi.calendar") ||
        (pack.colorOsProfile == null && colorOsForOtherPacks &&
          colorOsFallbackResolver?.resolve(target, false, supportsNight = { it.dark != null }) != null)
      val nativeFallback = target.packageName in systemPackages && aliases.any { it in source.entries }
      val apkPack = pack.format == IconPackFormat.INSTALLED_APK || pack.format == IconPackFormat.APK
      val channel = resolver.telegram.donor(target, true, null) != null ||
        (apkPack && TelegramChannelIcons.isDefaultTarget(target) && exact == null &&
          resolver.telegram.donor(target, false, null) != null)
      val packageMapping = target.packageName in RecommendedPackageIcons.TARGETS &&
        resolver.packageDonor(target, exact) != null
      (mapped || channel || packageMapping || colorOs || nativeFallback || perfect ||
        (effectiveNameMatching && target.packageName in systemPackages)) && canComplete(target)
    }
  }
}

private fun activeLauncherSelectionChanged(source: IconBrowserSource,
  targets: List<IconPackComponent>, names: Set<String>): Boolean {
  val previous = source.generation?.activeLauncherTargets.orEmpty().mapNotNull(IconPackComponent::parse)
    .groupBy { it.packageName }
  val current = targets.groupBy { it.packageName }
  // New installs use the existing coverage policy; uninstalled packages have no launcher to repair.
  return previous.any { (pkg, before) ->
    val after = current[pkg] ?: return@any false
    val active = after.filter { it.className != null }
    if (before.toSet() == active.toSet()) return@any false
    val roots = listOf(pkg) + (before + active).mapNotNull(::nativeLauncherActivityName)
    roots.any { it in names }
  }
}
