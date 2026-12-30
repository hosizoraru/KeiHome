package os.kei.hyper.home.ui.main

import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.DarkIconDimmingScope
import os.kei.hyper.home.data.DarkIconDimmingStyle
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.BuiltinColorOsMappings
import os.kei.hyper.home.iconpack.ColorOsFallbackRenderer
import os.kei.hyper.home.iconpack.EffectivePackBuildPolicy
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ExtraIconStyle
import os.kei.hyper.home.iconpack.ForeignLauncherClasses
import os.kei.hyper.home.iconpack.IconBuildInventory
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.iconpack.IconMappingResolver
import os.kei.hyper.home.iconpack.IconMaskPolicy
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.RecommendedPackageIcons
import os.kei.hyper.home.iconpack.TelegramChannelIcons
import os.kei.hyper.home.iconpack.monet.MonetCandidatePlanner
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.nativeLauncherIconNames
import os.kei.hyper.home.iconpack.validNativeIconName
import os.kei.hyper.home.status.SystemIconThemeReport

internal enum class IconPackUpdateSetting {
  APPEARANCE,
  SYSTEM_FALLBACK,
  COLOR_OS_FALLBACK,
  NAME_MATCHING,
  INSTALLED_ONLY,
  ICON_MASK,
  PRESERVED_ICONS,
  CUSTOM_ICONS,
  EXTRA_ICONS,
  EXTRA_ICON_STYLE,
  RECOMMENDED_MAPPINGS,
  DARK_ICON_DIMMING,
  MONET_FALLBACK,
  MONET_PADDING,
  DYNAMIC_IDLE_RATE,
  STATIC_APPEARANCE,
}

internal sealed interface IconPackUpdateReason {
  data object InstalledSourceUpdated : IconPackUpdateReason
  data object SourceIdentityChanged : IconPackUpdateReason
  data class PerfectFallbackUpdated(val style: String) : IconPackUpdateReason
  data class SettingsChanged(val settings: Set<IconPackUpdateSetting>) : IconPackUpdateReason
  data class FormatUpgrade(val fromSchema: Int, val toSchema: Int) : IconPackUpdateReason
  data class NewCoverageAvailable(val count: Int) : IconPackUpdateReason
  data class ActiveLauncherChanged(val packages: Set<String>) : IconPackUpdateReason
  data class NativeAdaptationChanged(val packages: Set<String>) : IconPackUpdateReason
  data class ForeignShieldMissing(val packages: Set<String>) : IconPackUpdateReason
}

internal data class IconPackUpdateAssessment(
  val reasons: List<IconPackUpdateReason> = emptyList(),
) {
  val updateNeeded: Boolean get() = reasons.isNotEmpty()
  val sourceUpdated: Boolean get() = reasons.any { it is IconPackUpdateReason.InstalledSourceUpdated }
  val settingsChanged: Set<IconPackUpdateSetting>
    get() = reasons.filterIsInstance<IconPackUpdateReason.SettingsChanged>().flatMapTo(linkedSetOf()) { it.settings }
  val newCoverageCount: Int
    get() = reasons.filterIsInstance<IconPackUpdateReason.NewCoverageAvailable>().sumOf { it.count }

  fun diagnosticSummary(): String {
    if (reasons.isEmpty()) return "up-to-date"
    return reasons.joinToString(", ") { reason ->
      when (reason) {
        IconPackUpdateReason.InstalledSourceUpdated -> "installed-source-updated"
        IconPackUpdateReason.SourceIdentityChanged -> "source-identity-changed"
        is IconPackUpdateReason.PerfectFallbackUpdated -> "perfect-fallback-updated(${reason.style})"
        is IconPackUpdateReason.SettingsChanged ->
          "settings(${reason.settings.joinToString("+") { it.name.lowercase() }})"
        is IconPackUpdateReason.FormatUpgrade -> "format-upgrade(${reason.fromSchema}->${reason.toSchema})"
        is IconPackUpdateReason.NewCoverageAvailable -> "new-coverage(${reason.count})"
        is IconPackUpdateReason.ActiveLauncherChanged ->
          "launcher-changed(${reason.packages.sorted().take(3).joinToString("+")}:${reason.packages.size})"
        is IconPackUpdateReason.NativeAdaptationChanged ->
          "native-adaptation(${reason.packages.sorted().take(3).joinToString("+")}:${reason.packages.size})"
        is IconPackUpdateReason.ForeignShieldMissing ->
          "foreign-shield(${reason.packages.sorted().take(3).joinToString("+")}:${reason.packages.size})"
      }
    }
  }

  companion object {
    val UP_TO_DATE = IconPackUpdateAssessment()
  }
}

/**
 * Returns true only when the applied theme was built from an installed APK pack whose APK
 * `versionCode` or `updatedAt` actually changed — never because KeiHome's fallback preference changed.
 */
internal fun iconPackSourceUpdated(
  pack: IconPackDescriptor,
  source: IconBrowserSource,
  fallback: SystemIconFallback,
): Boolean {
  val installed = pack.source as? IconPackSource.Installed ?: return false
  val built = source.buildSource ?: return false
  val builtBaseId = SystemIconFallback.baseSourceId(built.substringBefore('\n'))
  if (builtBaseId != SystemIconFallback.baseSourceId(pack.id)) return false
  val builtLine = built.substringAfter('\n', "")
  val builtParts = builtLine.split(':')
  if (builtParts.size < 3) return false
  val builtApkStamp = "${builtParts[0]}:${builtParts[1]}:${builtParts[2]}"
  val currentApkStamp = "${installed.packageName}:${installed.versionCode}:${installed.updatedAt}"
  return builtApkStamp != currentApkStamp
}

internal fun legacyHasFlattenableSelectors(source: IconBrowserSource): Boolean {
  val protectedSystem = source.systemFallback?.names.orEmpty()
  val shielded = source.shieldedOriginalNames + source.shieldedAuthoredNames
  val foreignProtected = hashSetOf<String>()
  for (owner in source.resourceFormats.keys + source.nativeNames.orEmpty()) {
    val sep = owner.indexOf('#')
    if (sep in 1 until owner.lastIndex) {
      val pkg = owner.substring(0, sep)
      val cls = owner.substring(sep + 1)
      if (cls in source.resourceFormats.keys || cls in source.nativeNames.orEmpty() ||
        cls.startsWith("org.telegram.")
      ) {
        foreignProtected += pkg
        foreignProtected += owner
      }
    }
  }
  return source.resourceFormats.any { (name, fmt) ->
    val qualifies = when (fmt) {
      IconResourceFormat.PALETTE_MAML -> true
      IconResourceFormat.DAY_NIGHT_MAML -> name in source.nightNames || source.nightNames.isEmpty()
      else -> false
    }
    qualifies &&
      name !in protectedSystem &&
      name !in shielded &&
      name !in foreignProtected &&
      RecommendedPackageIcons.PHONE_TARGETS.none { target ->
        name == target || name.startsWith("$target.") || name.startsWith("$target#")
      }
  }
}

/**
 * Evaluates whether the applied icon pack has actionable updates and returns the exact typed reasons.
 * Unknown/unrenderable resources and deliberately uncovered user apps are not update tasks.
 */
internal fun assessIconPackUpdate(
  pack: IconPackDescriptor,
  source: IconBrowserSource,
  targets: List<IconPackComponent>,
  fallback: SystemIconFallback,
  systemPackages: Set<String>,
  nameMatching: Boolean = false,
  colorOsForOtherPacks: Boolean = false,
  nativeAdaptations: Map<String, String> = emptyMap(),
  installedOnly: Boolean = false,
  perfectSource: String? = null,
  completeSystemIconConfig: Boolean = false,
  iconMaskIdentity: String = if (completeSystemIconConfig) IconMaskPolicy.DEFAULT_IDENTITY else "original",
  preservedPackages: Set<String> = emptySet(),
  recommendedMappings: RecommendedIconMappings = RecommendedIconMappings(),
  customizedPackages: Set<String> = emptySet(),
  customIconIdentity: String? = null,
  monetUnadaptedIcons: Boolean = false,
  monetFullBleedIconPadding: Boolean = false,
  extraIconPackages: Set<String> = emptySet(),
  extraIconStyle: ExtraIconStyle = ExtraIconStyle.DEFAULT,
  darkIconDimming: Boolean = false,
  darkIconDimmingScope: DarkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
  darkIconDimmingStyle: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
  dynamicIconIdleRate: Boolean = false,
  colorOsFallback: IconPackDescriptor? = null,
  appearance: IconPackAppearance = IconPackAppearance.SYSTEM,
  includePalette: Boolean = false,
  staticAppearanceIcons: Boolean = false,
  staticAppearanceMode: SystemIconThemeReport.StaticAppearanceMode? = null,
  canComplete: (IconPackComponent) -> Boolean = { true },
): IconPackUpdateAssessment {
  val effectivePack = BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores)
  val policy = EffectivePackBuildPolicy.resolve(
    pack = effectivePack,
    rawAppearance = appearance,
    includePalette = includePalette,
    fallback = fallback,
    darkIconDimming = DarkIconDimmingConfig(darkIconDimming, darkIconDimmingScope, darkIconDimmingStyle),
    staticAppearanceIcons = staticAppearanceIcons,
    systemAppNameMatching = nameMatching,
    colorOsForOtherPacks = colorOsForOtherPacks,
    preservedPackages = preservedPackages,
    customizedPackages = customizedPackages,
    extraIconPackages = extraIconPackages,
  )
  val effectiveColorOsFallback = if (policy.effectiveColorOsForOtherPacks && colorOsFallback != null) {
    BuiltinColorOsMappings.selected(colorOsFallback, recommendedMappings.colorOsThemeStores)
  } else null

  val reasons = mutableListOf<IconPackUpdateReason>()
  val changedSettings = linkedSetOf<IconPackUpdateSetting>()

  // 1. Source identity & upstream archive changes
  val apkUpdated = iconPackSourceUpdated(effectivePack, source, fallback)
  if (apkUpdated) {
    reasons += IconPackUpdateReason.InstalledSourceUpdated
  } else if (source.buildSource != null &&
    !matchesBuildSourceIdentity(source.buildSource, effectivePack, fallback, policy.effectiveFallback)
  ) {
    reasons += IconPackUpdateReason.SourceIdentityChanged
  }
  if (policy.effectiveFallback?.isPerfect == true &&
    perfectSource != null &&
    source.systemFallback?.perfectSource != perfectSource
  ) {
    reasons += IconPackUpdateReason.PerfectFallbackUpdated(policy.effectiveFallback.perfectStyle.orEmpty())
  }

  // 2. Effective generation settings & schema upgrades
  val generation = source.generation
  val installedPackages = targets.mapTo(hashSetOf()) { it.packageName }
  val previousMappings = generation?.recommendedMappings ?: RecommendedIconMappings()
  val donorEntries = effectivePack.entries + effectiveColorOsFallback?.entries.orEmpty()

  if (!policy.isNative && generation?.sourceAppearance != null &&
    generation.sourceAppearance != policy.sourceAppearance
  ) {
    changedSettings += IconPackUpdateSetting.APPEARANCE
  }
  if (recommendedMappingsChanged(
      previous = previousMappings,
      current = recommendedMappings,
      pack = effectivePack,
      policy = policy,
      generation = generation,
      donorEntries = donorEntries,
      targets = targets,
      customizedPackages = customizedPackages,
      nativeNames = source.nativeNames,
    )
  ) {
    changedSettings += IconPackUpdateSetting.RECOMMENDED_MAPPINGS
  }
  if (generation?.customIconIdentity != customIconIdentity) {
    changedSettings += IconPackUpdateSetting.CUSTOM_ICONS
  }
  if (extraIconsSettingChanged(
      source = source,
      generation = generation,
      policy = policy,
      targets = targets,
      customizedPackages = customizedPackages,
    )
  ) {
    changedSettings += IconPackUpdateSetting.EXTRA_ICONS
  }
  if (policy.effectiveExtraIcons.isNotEmpty() &&
    generation?.extraIconStyle != extraIconStyle &&
    ExtraIcon.entries.any { icon ->
      icon.packageName in policy.effectiveExtraIcons && targets.any(icon::accepts)
    }
  ) {
    changedSettings += IconPackUpdateSetting.EXTRA_ICON_STYLE
  }
  val dimming = policy.effectiveDimming
  if ((generation?.darkIconDimming ?: false) != dimming.enabled ||
    (dimming.enabled && (generation?.darkIconDimmingStyle != dimming.style ||
      generation.darkIconDimmingScope != dimming.effectiveScope))
  ) {
    changedSettings += IconPackUpdateSetting.DARK_ICON_DIMMING
  }
  if ((generation?.dynamicIconIdleRate ?: false) != dynamicIconIdleRate &&
    generation?.hasDynamicLayerPrograms != false
  ) {
    changedSettings += IconPackUpdateSetting.DYNAMIC_IDLE_RATE
  }
  if ((generation?.monetUnadaptedIcons ?: false) != monetUnadaptedIcons) {
    changedSettings += IconPackUpdateSetting.MONET_FALLBACK
  }
  if ((generation?.monetFullBleedIconPadding ?: false) != monetFullBleedIconPadding) {
    changedSettings += IconPackUpdateSetting.MONET_PADDING
  }
  if (preservedIconsChanged(generation, policy.effectivePreserved, installedPackages, source.nativeNames)) {
    changedSettings += IconPackUpdateSetting.PRESERVED_ICONS
  }
  if ((generation?.completeSystemIconConfig ?: false) != completeSystemIconConfig ||
    (completeSystemIconConfig && generation?.iconMaskIdentity != iconMaskIdentity)
  ) {
    changedSettings += IconPackUpdateSetting.ICON_MASK
  }
  if ((generation?.installedOnly ?: false) != installedOnly) {
    changedSettings += IconPackUpdateSetting.INSTALLED_ONLY
  }
  if (source.systemFallback != null) {
    val validSuppressedColorOs = policy.effectiveFallback == null && policy.effectiveColorOsForOtherPacks &&
      source.systemFallback.style == fallback && source.systemFallback.colorOsFallback &&
      source.systemFallback.names.isEmpty() && source.systemFallback.perfectSource == null
    if (!validSuppressedColorOs && source.systemFallback.style != policy.effectiveFallback) {
      changedSettings += IconPackUpdateSetting.SYSTEM_FALLBACK
    }
  }
  if ((source.systemFallback?.colorOsFallback == true) != policy.effectiveColorOsForOtherPacks) {
    changedSettings += IconPackUpdateSetting.COLOR_OS_FALLBACK
  }
  if (!policy.isNative && source.systemFallback != null &&
    source.systemFallback.nameMatching != policy.effectiveNameMatching
  ) {
    changedSettings += IconPackUpdateSetting.NAME_MATCHING
  }
  if (staticAppearanceMode != null && staticAppearanceMode != SystemIconThemeReport.StaticAppearanceMode.UNKNOWN) {
    val registered = staticAppearanceMode != SystemIconThemeReport.StaticAppearanceMode.NONE
    val hasFlattenable = generation?.flattenableSelectors ?: legacyHasFlattenableSelectors(source)
    val staticMismatch = if (policy.effectiveStaticAppearance) {
      !registered && hasFlattenable
    } else {
      registered
    }
    if (staticMismatch) {
      changedSettings += IconPackUpdateSetting.STATIC_APPEARANCE
    }
  }
  if (changedSettings.isNotEmpty()) {
    reasons += IconPackUpdateReason.SettingsChanged(changedSettings)
  }

  // 3. Schema / format migrations
  val requiredSchema = requiredSchemaUpgrade(
    pack = effectivePack,
    source = source,
    policy = policy,
    fallback = fallback,
    completeSystemIconConfig = completeSystemIconConfig,
    iconMaskIdentity = iconMaskIdentity,
    monetUnadaptedIcons = monetUnadaptedIcons,
    effectiveColorOsFallback = effectiveColorOsFallback,
    targets = targets,
  )
  if (requiredSchema != null) {
    reasons += IconPackUpdateReason.FormatUpgrade(generation?.schemaVersion ?: 0, requiredSchema)
  }

  // 4. Live inventory, foreign shields, launcher alias changes, native adaptations & new coverage
  val names = source.nativeNames ?: return IconPackUpdateAssessment(reasons)
  val eligible = targets.filterNot { it.packageName in policy.effectivePreserved }
  val knownPackages = buildSet {
    effectivePack.entries.forEach { entry ->
      (entry.component?.packageName ?: entry.nativeName?.substringBefore('#'))?.let(::add)
    }
    effectiveColorOsFallback?.entries?.forEach { entry ->
      (entry.component?.packageName ?: entry.nativeName?.substringBefore('#'))?.let(::add)
    }
  }
  val contestedForeignClasses = ForeignLauncherClasses.contestedForeignClasses(targets, knownPackages)
  val considered = generation?.considered.orEmpty()
  val schemaVersion = generation?.schemaVersion ?: 0

  val missingShieldPackages = linkedSetOf<String>()
  for (target in eligible) {
    if (target.packageName in customizedPackages) continue
    if (TelegramChannelIcons.foreignLauncherClass(target) != null &&
      (schemaVersion < IconGenerationManifest.FOREIGN_SHIELD_SCHEMA ||
        (nativeLauncherActivityName(target) !in names && target.flattened !in considered))
    ) {
      missingShieldPackages += target.packageName
    }
  }
  for (target in targets) {
    if (target.packageName in customizedPackages) continue
    val isolated = ForeignLauncherClasses.isolatedForeignClass(target, contestedForeignClasses) ?: continue
    val activityName = nativeLauncherActivityName(target)
    if (activityName in names) continue
    val needsShield = if (target.packageName in policy.effectivePreserved) {
      // Export only shields preserved foreign apps when their bare foreign class actually exists
      // in the archive (`IconPackHandoff`: `foreignClass(component) in bareOwners`).
      isolated in names
    } else {
      ForeignLauncherClasses.needsArchiveShield(target, names) &&
        (schemaVersion < IconGenerationManifest.FOREIGN_SHIELD_SCHEMA || target.flattened !in considered)
    }
    if (needsShield) {
      missingShieldPackages += target.packageName
    }
  }
  if (missingShieldPackages.isNotEmpty()) {
    reasons += IconPackUpdateReason.ForeignShieldMissing(missingShieldPackages)
  }

  if (!policy.isNative && schemaVersion >= 6) {
    val changedLaunchers = activeLauncherSelectionChangedPackages(source, eligible, names)
    if (changedLaunchers.isNotEmpty()) {
      reasons += IconPackUpdateReason.ActiveLauncherChanged(changedLaunchers)
    }
  }

  val changedAdaptations = linkedSetOf<String>()
  generation?.nativeAdaptations?.forEach { (targetKey, fingerprint) ->
    val current = nativeAdaptations[targetKey] ?: return@forEach
    if (current != fingerprint) {
      val pkg = IconPackComponent.parse(targetKey)?.packageName ?: targetKey
      // Uninstalling an app turns its fingerprint into "none"; never nag users after uninstall.
      if (current == "none" && pkg !in installedPackages) return@forEach
      changedAdaptations += pkg
    }
  }
  if (changedAdaptations.isNotEmpty()) {
    reasons += IconPackUpdateReason.NativeAdaptationChanged(changedAdaptations)
  }

  // Only open the lazy completion probe when earlier checks haven't already decided an update.
  if (reasons.isEmpty()) {
    val resolver by lazy {
      IconMappingResolver(
        effectivePack,
        recommendedMappings,
        customizedPackages,
        contestedForeignClasses = contestedForeignClasses,
      )
    }
    val colorOsFallbackResolver by lazy {
      effectiveColorOsFallback?.let {
        IconMappingResolver(
          it,
          recommendedMappings,
          customizedPackages,
          contestedForeignClasses = contestedForeignClasses,
        )
      }
    }
    val newCoverage = countNewCompletableTargets(
      pack = effectivePack,
      source = source,
      eligible = eligible,
      names = names,
      considered = considered,
      policy = policy,
      systemPackages = systemPackages,
      customizedPackages = customizedPackages,
      monetUnadaptedIcons = monetUnadaptedIcons,
      resolver = { resolver },
      colorOsFallbackResolver = { colorOsFallbackResolver },
      canComplete = canComplete,
    )
    if (newCoverage > 0) {
      reasons += IconPackUpdateReason.NewCoverageAvailable(newCoverage)
    }
  }

  return IconPackUpdateAssessment(reasons)
}

/** Compatibility wrapper returning whether any actionable update reason is present. */
internal fun iconPackNeedsUpdate(
  pack: IconPackDescriptor,
  source: IconBrowserSource,
  targets: List<IconPackComponent>,
  fallback: SystemIconFallback,
  systemPackages: Set<String>,
  nameMatching: Boolean = false,
  colorOsForOtherPacks: Boolean = false,
  nativeAdaptations: Map<String, String> = emptyMap(),
  installedOnly: Boolean = false,
  perfectSource: String? = null,
  completeSystemIconConfig: Boolean = false,
  iconMaskIdentity: String = if (completeSystemIconConfig) IconMaskPolicy.DEFAULT_IDENTITY else "original",
  preservedPackages: Set<String> = emptySet(),
  recommendedMappings: RecommendedIconMappings = RecommendedIconMappings(),
  customizedPackages: Set<String> = emptySet(),
  customIconIdentity: String? = null,
  monetUnadaptedIcons: Boolean = false,
  monetFullBleedIconPadding: Boolean = false,
  extraIconPackages: Set<String> = emptySet(),
  extraIconStyle: ExtraIconStyle = ExtraIconStyle.DEFAULT,
  darkIconDimming: Boolean = false,
  darkIconDimmingScope: DarkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
  darkIconDimmingStyle: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
  dynamicIconIdleRate: Boolean = false,
  colorOsFallback: IconPackDescriptor? = null,
  appearance: IconPackAppearance = IconPackAppearance.SYSTEM,
  includePalette: Boolean = false,
  staticAppearanceIcons: Boolean = false,
  staticAppearanceMode: SystemIconThemeReport.StaticAppearanceMode? = null,
  canComplete: (IconPackComponent) -> Boolean = { true },
): Boolean = assessIconPackUpdate(
  pack = pack,
  source = source,
  targets = targets,
  fallback = fallback,
  systemPackages = systemPackages,
  nameMatching = nameMatching,
  colorOsForOtherPacks = colorOsForOtherPacks,
  nativeAdaptations = nativeAdaptations,
  installedOnly = installedOnly,
  perfectSource = perfectSource,
  completeSystemIconConfig = completeSystemIconConfig,
  iconMaskIdentity = iconMaskIdentity,
  preservedPackages = preservedPackages,
  recommendedMappings = recommendedMappings,
  customizedPackages = customizedPackages,
  customIconIdentity = customIconIdentity,
  monetUnadaptedIcons = monetUnadaptedIcons,
  monetFullBleedIconPadding = monetFullBleedIconPadding,
  extraIconPackages = extraIconPackages,
  extraIconStyle = extraIconStyle,
  darkIconDimming = darkIconDimming,
  darkIconDimmingScope = darkIconDimmingScope,
  darkIconDimmingStyle = darkIconDimmingStyle,
  dynamicIconIdleRate = dynamicIconIdleRate,
  colorOsFallback = colorOsFallback,
  appearance = appearance,
  includePalette = includePalette,
  staticAppearanceIcons = staticAppearanceIcons,
  staticAppearanceMode = staticAppearanceMode,
  canComplete = canComplete,
).updateNeeded

private fun matchesBuildSourceIdentity(
  built: String,
  pack: IconPackDescriptor,
  selectedFallback: SystemIconFallback,
  effectiveFallback: SystemIconFallback?,
): Boolean {
  if (IconBuildInventory.matchesSourceIdentity(built, pack, selectedFallback)) return true
  // On a standalone Perfect pack, switching between two Perfect fallback styles suppresses both
  // (`effectiveFallback == null`) and produces identical icon bytes.
  if (effectiveFallback == null && selectedFallback.isPerfect) {
    val builtLine0 = built.substringBefore('\n')
    val builtLine1 = built.substringAfter('\n', "")
    val current = IconBuildInventory.sourceIdentity(pack.copy(id = selectedFallback.sourceId(pack.id)))
    val currentLine1 = current.substringAfter('\n', "")
    val builtFallback = SystemIconFallback.fromSourceId(builtLine0)
    if (builtFallback?.isPerfect == true &&
      SystemIconFallback.baseSourceId(builtLine0) == SystemIconFallback.baseSourceId(pack.id) &&
      builtLine1 == currentLine1
    ) {
      return true
    }
  }
  return false
}

private fun recommendedMappingsChanged(
  previous: RecommendedIconMappings,
  current: RecommendedIconMappings,
  pack: IconPackDescriptor,
  policy: EffectivePackBuildPolicy,
  generation: IconGenerationManifest?,
  donorEntries: List<os.kei.hyper.home.iconpack.IconPackEntry>,
  targets: List<IconPackComponent>,
  customizedPackages: Set<String>,
  nativeNames: Set<String>?,
): Boolean {
  val colorOsApplicable = pack.colorOsProfile != null ||
    policy.effectiveColorOsForOtherPacks ||
    generation?.colorOsPackages?.isNotEmpty() == true
  if (colorOsApplicable && previous.colorOsThemeStores != current.colorOsThemeStores) return true
  if (previous.telegramChannels != current.telegramChannels) return true
  if (previous.phoneCompanions != current.phoneCompanions) return true

  if (previous.weiboLite != current.weiboLite &&
    targets.any {
      it.packageName == RecommendedPackageIcons.WEIBO_LITE &&
        it.packageName !in policy.effectivePreserved &&
        it.packageName !in customizedPackages
    }
  ) {
    val withWeibo = RecommendedPackageIcons(
      donorEntries,
      if (current.weiboLite) current else previous,
    )
    if (withWeibo.donor(IconPackComponent(RecommendedPackageIcons.WEIBO_LITE), null) != null) return true
  }

  if (previous.mtManagerCanary != current.mtManagerCanary) {
    val canaryPkg = RecommendedPackageIcons.MT_MANAGER_CANARY
    if (canaryPkg !in policy.effectivePreserved && canaryPkg !in customizedPackages) {
      val mtTargets = targets.filter { it.packageName == canaryPkg }
      val withMtCanary = RecommendedPackageIcons(
        donorEntries,
        if (current.mtManagerCanary) current else previous,
      )
      val hasGeneratedCanary = !current.mtManagerCanary &&
        nativeNames.orEmpty().any { it == canaryPkg || it.startsWith("$canaryPkg#") }
      if (mtTargets.any { withMtCanary.donor(it, null) != null } ||
        (hasGeneratedCanary && withMtCanary.donor(IconPackComponent(canaryPkg), null) != null)
      ) {
        return true
      }
    }
  }
  return false
}

private fun extraIconsSettingChanged(
  source: IconBrowserSource,
  generation: IconGenerationManifest?,
  policy: EffectivePackBuildPolicy,
  targets: List<IconPackComponent>,
  customizedPackages: Set<String>,
): Boolean {
  val previousEffective = if (!policy.isNative && generation?.sourceAppearance == IconPackAppearance.LIGHT) {
    emptySet()
  } else {
    generation?.extraIconPackages.orEmpty() - policy.effectivePreserved - customizedPackages
  }
  val currentEffective = policy.effectiveExtraIcons
  val delta = (previousEffective - currentEffective) + (currentEffective - previousEffective)
  if (delta.isEmpty()) return false
  val extraByPkg = ExtraIcon.entries.associateBy { it.packageName }
  return delta.any { pkg ->
    val icon = extraByPkg[pkg] ?: return@any false
    val installedAccepted = targets.any(icon::accepts)
    val appliedInArchive = if (source.extraProvenancePresent) {
      source.extraAppliedNames.any { it == pkg || it.startsWith("$pkg#") || it.startsWith("$pkg.") }
    } else {
      pkg in previousEffective && source.nativeNames.orEmpty().any { it == pkg || it.startsWith("$pkg#") }
    }
    installedAccepted || appliedInArchive
  }
}

private fun preservedIconsChanged(
  generation: IconGenerationManifest?,
  effectivePreserved: Set<String>,
  installedPackages: Set<String>,
  nativeNames: Set<String>?,
): Boolean {
  val previousPreserved = generation?.preservedIconPackages.orEmpty()
  val delta = (previousPreserved - effectivePreserved) + (effectivePreserved - previousPreserved)
  if (delta.isEmpty()) return false
  if (nativeNames == null) return true
  return delta.any { pkg ->
    pkg in installedPackages ||
      nativeNames.any { n -> n == pkg || n.startsWith("$pkg#") || n.startsWith("$pkg.") }
  }
}

private fun requiredSchemaUpgrade(
  pack: IconPackDescriptor,
  source: IconBrowserSource,
  policy: EffectivePackBuildPolicy,
  fallback: SystemIconFallback,
  completeSystemIconConfig: Boolean,
  iconMaskIdentity: String,
  monetUnadaptedIcons: Boolean,
  effectiveColorOsFallback: IconPackDescriptor?,
  targets: List<IconPackComponent>,
): Int? {
  val schema = source.generation?.schemaVersion ?: return null
  var required: Int? = null
  fun requireAtLeast(minSchema: Int) {
    if (schema < minSchema) required = maxOf(required ?: 0, minSchema)
  }
  requireAtLeast(3)
  if (completeSystemIconConfig) requireAtLeast(4)
  if (!policy.isNative) requireAtLeast(7)
  if (pack.colorOsProfile != null || source.generation.colorOsPackages.isNotEmpty()) {
    requireAtLeast(14)
  }
  if (ExtraIcon.entries.any { icon ->
      icon.adaptiveArtwork != null && icon.packageName in policy.effectiveExtraIcons &&
        targets.any(icon::accepts)
    }
  ) {
    requireAtLeast(IconGenerationManifest.LAYERED_EXTRA_ARTWORK_SCHEMA)
  }
  if (monetUnadaptedIcons) {
    requireAtLeast(IconGenerationManifest.LAYERED_MONET_SCHEMA)
  }
  if (pack.colorOsProfile != null) {
    requireAtLeast(IconGenerationManifest.COLOR_OS_PLATE_FALLBACK_SCHEMA)
  }
  if (fallback == SystemIconFallback.CLASSIC || (monetUnadaptedIcons && policy.isNative)) {
    requireAtLeast(IconGenerationManifest.CLASSIC_FALLBACK_VIEWPORT_SCHEMA)
  }
  if (pack.colorOsProfile != null &&
    pack.colorOsProfile.style in setOf("material", "pebble", "daylight") &&
    policy.resolvedAppearance.normalized() != IconPackAppearance.LIGHT
  ) {
    requireAtLeast(IconGenerationManifest.COLOR_OS_NATIVE_DARK_SCHEMA)
  }
  if (pack.colorOsProfile != null || source.systemFallback?.colorOsFallback == true ||
    iconMaskIdentity.startsWith("custom-")
  ) {
    requireAtLeast(IconGenerationManifest.UNIFIED_MASK_POLICY_SCHEMA)
  }
  val appliedProfile = pack.colorOsProfile ?: effectiveColorOsFallback?.colorOsProfile
  if (appliedProfile?.dimsFallbackInDark == true &&
    policy.resolvedAppearance.normalized() != IconPackAppearance.LIGHT
  ) {
    requireAtLeast(IconGenerationManifest.COLOR_OS_TINTED_FALLBACK_SCHEMA)
  }
  return required
}

private fun countNewCompletableTargets(
  pack: IconPackDescriptor,
  source: IconBrowserSource,
  eligible: List<IconPackComponent>,
  names: Set<String>,
  considered: Set<String>,
  policy: EffectivePackBuildPolicy,
  systemPackages: Set<String>,
  customizedPackages: Set<String>,
  monetUnadaptedIcons: Boolean,
  resolver: () -> IconMappingResolver,
  colorOsFallbackResolver: () -> IconMappingResolver?,
  canComplete: (IconPackComponent) -> Boolean,
): Int {
  val extraByPkg = if (policy.effectiveExtraIcons.isEmpty()) emptyMap()
  else ExtraIcon.entries.associateBy { it.packageName }
  val apkPack = pack.format == IconPackFormat.INSTALLED_APK || pack.format == IconPackFormat.APK
  val perfect = policy.effectiveFallback?.isPerfect == true
  val completablePackages = linkedSetOf<String>()

  for (target in eligible) {
    if (target.packageName in customizedPackages) continue
    if (target.packageName in completablePackages) continue
    val aliases = nativeLauncherIconNames(target)

    // Newly installed app already opted into Extra Icons: detect even if a native pack provides a light icon.
    if (target.packageName in policy.effectiveExtraIcons && target.flattened !in considered) {
      val icon = extraByPkg[target.packageName]
      if (icon != null && icon.accepts(target)) {
        val alreadyApplied = if (source.extraProvenancePresent) {
          aliases.any { it in source.extraAppliedNames }
        } else {
          aliases.any { it in names }
        }
        if (!alreadyApplied) {
          completablePackages += target.packageName
          continue
        }
      }
    }

    if (aliases.any { it in names } ||
      target.flattened in considered ||
      pack.colorOsProfile?.source(target)?.requiresLiveIcon == true
    ) continue

    if ((policy.effectiveDimming.enabled || monetUnadaptedIcons) &&
      !MonetCandidatePlanner.isLiveDynamicPackage(target.packageName) &&
      validNativeIconName(target.packageName)
    ) {
      completablePackages += target.packageName
      continue
    }

    val exact = resolver().exactMatch(target)
    val mapped = exact != null
    val colorOs = (pack.colorOsProfile != null &&
      ColorOsFallbackRenderer.dynamicReason(target.packageName, null) == null &&
      target.packageName != "com.xiaomi.calendar") ||
      (policy.effectiveColorOsForOtherPacks &&
        colorOsFallbackResolver()?.resolve(target, false, supportsNight = { it.dark != null }) != null)
    val nativeFallback = target.packageName in systemPackages && (
      aliases.any { it in source.entries } ||
        policy.effectiveFallback == SystemIconFallback.CLASSIC ||
        policy.effectiveFallback == SystemIconFallback.BOUNDLESS
      )
    val channel = resolver().telegram.donor(target, true, null) != null ||
      (apkPack && TelegramChannelIcons.isDefaultTarget(target) && exact == null &&
        resolver().telegram.donor(target, false, null) != null)
    val packageMapping = target.packageName in RecommendedPackageIcons.TARGETS &&
      resolver().packageDonor(target, exact) != null

    val candidate = mapped || channel || packageMapping || colorOs || nativeFallback || perfect ||
      (policy.effectiveNameMatching && target.packageName in systemPackages)
    if (candidate && canComplete(target)) {
      completablePackages += target.packageName
      if (completablePackages.size >= MAX_NEW_COVERAGE_COUNT) break
    }
  }
  return completablePackages.size
}

private fun activeLauncherSelectionChangedPackages(
  source: IconBrowserSource,
  targets: List<IconPackComponent>,
  names: Set<String>,
): Set<String> {
  val previous = source.generation?.activeLauncherTargets.orEmpty().mapNotNull(IconPackComponent::parse)
    .groupBy { it.packageName }
  val current = targets.groupBy { it.packageName }
  val changed = linkedSetOf<String>()
  // New installs use the existing coverage policy; uninstalled packages have no launcher to repair.
  for ((pkg, before) in previous) {
    val after = current[pkg] ?: continue
    val active = after.filter { it.className != null }
    if (before.toSet() == active.toSet()) continue
    val roots = listOf(pkg) + (before + active).mapNotNull(::nativeLauncherActivityName)
    if (roots.any { it in names }) {
      changed += pkg
    }
  }
  return changed
}

private const val MAX_NEW_COVERAGE_COUNT = 20
