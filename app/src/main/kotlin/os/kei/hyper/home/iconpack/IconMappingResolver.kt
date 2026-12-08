package os.kei.hyper.home.iconpack

import os.kei.hyper.home.data.RecommendedIconMappings

/** Identifies which ownership or recommended-mapping rule selected an icon pack entry. */
internal enum class IconMappingRule(val code: String) {
  EXACT_MATCH("exact"),
  COLOROS_THEME_STORE("coloros_theme_store"),
  PHONE_COMPANION("phone_companion"),
  WEIBO_LITE("weibo_lite"),
  MT_MANAGER_CANARY("mt_manager_canary"),
  TELEGRAM_CHANNEL("telegram_channel"),
  SYSTEM_APP_NAME("system_app_name");

  val isRecommended: Boolean get() = this != EXACT_MATCH

  companion object {
    private val byCode = entries.associateBy { it.code }
    fun fromCode(code: String): IconMappingRule? = byCode[code]
  }
}

internal data class IconMappingResolution(
  val entry: IconPackEntry,
  val rule: IconMappingRule,
)

/**
 * Shared foreign-launcher-class classification used by mapping resolution,
 * handoff alias shielding, Monet completion, and static appearance flattening.
 */
internal object ForeignLauncherClasses {
  private const val LEGACY_TELEGRAM_ACTIVITY = "org.telegram.ui.LaunchActivity"
  private const val OFFICIAL_TELEGRAM_STORE = "org.telegram.messenger"

  /**
   * Returns the fully qualified activity class when [target] launches through a class outside
   * its own package namespace (e.g. `xyz.nextalone.nnngram/org.telegram.messenger.DefaultIcon`
   * or `org.telegram.messenger.beta/org.telegram.messenger.DefaultIcon`).
   *
   * Official Store's own historical `org.telegram.ui.LaunchActivity` stays treated as owned by
   * `org.telegram.messenger`.
   */
  fun foreignClass(target: IconPackComponent): String? {
    val raw = target.className ?: return null
    val fullName = if (raw.startsWith('.')) target.packageName + raw else raw
    if (fullName == target.packageName || fullName.startsWith("${target.packageName}.")) return null
    if (target.packageName == OFFICIAL_TELEGRAM_STORE && fullName == LEGACY_TELEGRAM_ACTIVITY) return null
    return fullName
  }

  /** Third-party apps reusing `org.telegram.*` launcher classes outside the three official channels. */
  fun isThirdPartyTelegramFork(target: IconPackComponent): Boolean =
    TelegramChannelIcons.foreignLauncherClass(target) != null

  /**
   * Finds foreign launcher classes claimed by multiple packages or colliding with another known
   * package's namespace so clones/forks never emit or read bare un-namespaced class resources.
   */
  fun contestedForeignClasses(
    targets: Iterable<IconPackComponent>,
    knownPackages: Set<String> = emptySet(),
  ): Set<String> {
    val ownersByForeign = hashMapOf<String, MutableSet<String>>()
    val allPackages = hashSetOf<String>().apply { addAll(knownPackages) }
    targets.forEach { target ->
      allPackages += target.packageName
      foreignClass(target)?.let { foreign ->
        ownersByForeign.getOrPut(foreign) { hashSetOf() } += target.packageName
      }
    }
    return buildSet {
      ownersByForeign.forEach { (foreign, owners) ->
        if (owners.size >= 2 || allPackages.any { other ->
            other !in owners && (foreign == other || foreign.startsWith("$other."))
          }
        ) {
          add(foreign)
        }
      }
    }
  }

  fun isolatedForeignClass(
    target: IconPackComponent,
    contestedForeignClasses: Set<String> = emptySet(),
  ): String? {
    TelegramChannelIcons.foreignLauncherClass(target)?.let { return it }
    val foreign = foreignClass(target) ?: return null
    if (target.packageName == RecommendedPackageIcons.MT_MANAGER_CANARY &&
      foreign.startsWith("${RecommendedPackageIcons.MT_MANAGER}.")
    ) {
      return foreign
    }
    return foreign.takeIf { it in contestedForeignClasses }
  }

  /**
   * Returns true when HyperOS Launcher can resolve [target] to a bare foreign class resource
   * instead of [target]'s own package unless [target] owns an authoritative descriptor.
   */
  fun needsArchiveShield(target: IconPackComponent, bareOwners: Set<String>): Boolean {
    if (isThirdPartyTelegramFork(target)) return true
    val foreign = foreignClass(target) ?: return false
    return foreign in bareOwners
  }
}

/**
 * Resolves an installed/offline target against an icon pack and its active
 * [RecommendedIconMappings] policy.
 *
 * Precedence:
 * 1. Exact source ownership (`IconPackEntryIndex`), preserving ColorOS theme-store opt-out.
 * 2. Optional one-way companion package rules (Phone companions, Weibo Lite, MT Manager Canary).
 * 3. Optional official Telegram channel sharing (Play / Web / Beta default aliases only).
 * 4. Optional system app name matching (never applied to third-party Telegram forks).
 *
 * [resolve] is the sole full-precedence entry point shared across [IconPackRenderer.Session],
 * [IconPackExporter], and completion probes.
 */
/** Label/role fallback consulted only after exact ownership and recommended donors. */
internal fun interface IconNameMatcher {
  fun match(target: IconPackComponent): IconPackEntry?
}

internal class IconMappingResolver(
  pack: IconPackDescriptor,
  private val recommendedMappings: RecommendedIconMappings,
  private val packageMappingExclusions: Set<String> = emptySet(),
  private val nameMatcher: IconNameMatcher? = null,
  private val contestedForeignClasses: Set<String> = emptySet(),
) {
  val effectivePack: IconPackDescriptor =
    BuiltinColorOsMappings.selected(pack, recommendedMappings.colorOsThemeStores)
  val index: IconPackEntryIndex = IconPackEntryIndex(effectivePack.entries, contestedForeignClasses)
  val packageMappings: RecommendedPackageIcons =
    RecommendedPackageIcons(effectivePack.entries, recommendedMappings)
  val telegram: TelegramChannelIcons =
    TelegramChannelIcons(effectivePack.entries, recommendedMappings.telegramChannels)

  val authoredPackageTargets: Set<String> get() = packageMappings.authoredTargets

  fun allowedEntry(entry: IconPackEntry?, target: IconPackComponent? = null): IconPackEntry? = entry?.takeUnless {
    (!recommendedMappings.colorOsThemeStores && it.component in effectivePack.recommendedAliases) ||
      isRejectedIsolatedForeignEntry(it, target)
  }

  internal fun isRejectedIsolatedForeignEntry(entry: IconPackEntry?, target: IconPackComponent?): Boolean {
    if (entry?.nativeName == null || target == null) return false
    return entry.nativeName == ForeignLauncherClasses.isolatedForeignClass(target, contestedForeignClasses)
  }

  fun exactMatch(target: IconPackComponent): IconPackEntry? = allowedEntry(index.find(target), target)

  private fun ownershipRule(entry: IconPackEntry): IconMappingRule =
    if (entry.component in effectivePack.recommendedAliases) {
      IconMappingRule.COLOROS_THEME_STORE
    } else {
      IconMappingRule.EXACT_MATCH
    }

  /** Rule 1 only: the pack owns [target]. Recommended donors and label fallback never reach it. */
  fun ownedMatch(target: IconPackComponent): IconMappingResolution? =
    exactMatch(target)?.let { entry -> IconMappingResolution(entry, ownershipRule(entry)) }

  /** Rule 4 only: label/role fallback, never applied to isolated foreign-class forks/clones. */
  fun nameMatch(target: IconPackComponent): IconMappingResolution? {
    if (ForeignLauncherClasses.isolatedForeignClass(target, contestedForeignClasses) != null) return null
    val matchedByName = nameMatcher?.match(target) ?: return null
    return IconMappingResolution(matchedByName, IconMappingRule.SYSTEM_APP_NAME)
  }

  fun packageDonor(target: IconPackComponent, existing: IconPackEntry? = exactMatch(target)): IconMappingResolution? {
    if (target.packageName in packageMappingExclusions) return null
    val donor = packageMappings.donor(target, existing) ?: return null
    val rule = when (target.packageName) {
      RecommendedPackageIcons.WEIBO_LITE -> IconMappingRule.WEIBO_LITE
      RecommendedPackageIcons.MT_MANAGER_CANARY -> IconMappingRule.MT_MANAGER_CANARY
      else -> IconMappingRule.PHONE_COMPANION
    }
    return IconMappingResolution(donor, rule)
  }

  fun telegramDonor(
    target: IconPackComponent,
    dark: Boolean,
    existing: IconPackEntry?,
    supportsNight: (IconPackEntry) -> Boolean = TelegramChannelIcons::declaredNight,
  ): IconMappingResolution? {
    if ((effectivePack.format == IconPackFormat.MIUI_ICONS ||
        effectivePack.format == IconPackFormat.MIUI_MTZ) && existing != null) {
      return null
    }
    val donor = telegram.donor(target, dark, existing, supportsNight) ?: return null
    return IconMappingResolution(donor, IconMappingRule.TELEGRAM_CHANNEL)
  }

  fun completionDonor(
    target: IconPackComponent,
    dark: Boolean,
    existing: IconPackEntry?,
    supportsNight: (IconPackEntry) -> Boolean = TelegramChannelIcons::declaredNight,
  ): IconMappingResolution? =
    packageDonor(target, existing) ?: telegramDonor(target, dark, existing, supportsNight)

  /**
   * Resolves [target] for rendering/export, honoring an optional caller-supplied [existing]
   * entry (e.g. a specific entry already selected by the preview caller) when [useExplicitExisting]
   * is true.
   */
  fun resolve(
    target: IconPackComponent,
    dark: Boolean,
    existing: IconPackEntry? = null,
    useExplicitExisting: Boolean = false,
    supportsNight: (IconPackEntry) -> Boolean = TelegramChannelIcons::declaredNight,
  ): IconMappingResolution? {
    // Only caller-selected or pack-owned artwork may suppress a recommended donor; a label
    // fallback (rule 4) is the last resort and must never outrank rules 2 and 3.
    val owned = if (useExplicitExisting) {
      val sanitized = if (isRejectedIsolatedForeignEntry(existing, target)) exactMatch(target)
        else allowedEntry(existing, target)
      sanitized?.let { entry -> IconMappingResolution(entry, ownershipRule(entry)) }
    } else {
      ownedMatch(target)
    }
    val donor = completionDonor(target, dark, owned?.entry, supportsNight)
    if (donor != null) {
      val resolvedEntry = if (target.packageName in RecommendedPackageIcons.TARGETS) {
        donor.entry.copy(component = target)
      } else {
        donor.entry
      }
      return donor.copy(entry = resolvedEntry)
    }
    return owned ?: nameMatch(target)
  }
}

/**
 * Records exact per-icon recommended-mapping rules and foreign-class shields into the exported
 * icons archive so UI diagnostics and Monet completion never need fragile heuristics.
 */
internal object MappingProvenance {
  const val PATH = "keihome-mapping-provenance.txt"
  const val MAX_BYTES = 2 * 1024 * 1024
  private const val HEADER = "KeiHomeMappingProvenance1"

  data class Snapshot(
    val shieldedOriginal: Set<String> = emptySet(),
    val shieldedAuthored: Set<String> = emptySet(),
    val mappedRules: Map<String, IconMappingRule> = emptyMap(),
    val extraApplied: Set<String> = emptySet(),
    val dynamicPorted: Set<String> = emptySet(),
    val customApplied: Set<String> = emptySet(),
  ) {
    val isEmpty: Boolean
      get() = shieldedOriginal.isEmpty() && shieldedAuthored.isEmpty() &&
        mappedRules.isEmpty() && extraApplied.isEmpty() &&
        dynamicPorted.isEmpty() && customApplied.isEmpty()
  }

  class Recorder(
    val shieldedOriginal: MutableSet<String> = linkedSetOf(),
    val shieldedAuthored: MutableSet<String> = linkedSetOf(),
    val mappedRules: MutableMap<String, IconMappingRule> = linkedMapOf(),
    val extraApplied: MutableSet<String> = linkedSetOf(),
    val dynamicPorted: MutableSet<String> = linkedSetOf(),
    val customApplied: MutableSet<String> = linkedSetOf(),
  ) {
    fun recordRule(nativeName: String, rule: IconMappingRule) {
      if (rule.isRecommended && NativeArchivePaths.isValidOwner(nativeName)) {
        mappedRules[nativeName] = rule
      }
    }

    fun snapshot(): Snapshot = Snapshot(
      shieldedOriginal = shieldedOriginal.filterTo(linkedSetOf(), NativeArchivePaths::isValidOwner),
      shieldedAuthored = shieldedAuthored.filterTo(linkedSetOf(), NativeArchivePaths::isValidOwner),
      mappedRules = mappedRules.filterKeys(NativeArchivePaths::isValidOwner).toMap(),
      extraApplied = extraApplied.filterTo(linkedSetOf(), NativeArchivePaths::isValidOwner),
      dynamicPorted = dynamicPorted.filterTo(linkedSetOf(), NativeArchivePaths::isValidOwner),
      customApplied = customApplied.filterTo(linkedSetOf(), NativeArchivePaths::isValidOwner),
    )
  }

  fun encode(snapshot: Snapshot): ByteArray = buildList {
    add(HEADER)
    snapshot.shieldedOriginal.asSequence().filter(NativeArchivePaths::isValidOwner).sorted().distinct()
      .forEach { add("shield-original\t$it") }
    snapshot.shieldedAuthored.asSequence().filter(NativeArchivePaths::isValidOwner).sorted().distinct()
      .forEach { add("shield-authored\t$it") }
    snapshot.mappedRules.entries.asSequence()
      .filter { (name, rule) -> NativeArchivePaths.isValidOwner(name) && rule.isRecommended }
      .sortedBy { it.key }
      .forEach { (name, rule) -> add("rule\t$name\t${rule.code}") }
    snapshot.extraApplied.asSequence().filter(NativeArchivePaths::isValidOwner).sorted().distinct()
      .forEach { add("extra-applied\t$it") }
    snapshot.dynamicPorted.asSequence().filter(NativeArchivePaths::isValidOwner).sorted().distinct()
      .forEach { add("dynamic-port\t$it") }
    snapshot.customApplied.asSequence().filter(NativeArchivePaths::isValidOwner).sorted().distinct()
      .forEach { add("custom-applied\t$it") }
  }.joinToString("\n", postfix = "\n").toByteArray(Charsets.UTF_8)

  fun decode(bytes: ByteArray): Snapshot? {
    if (bytes.isEmpty() || bytes.size > MAX_BYTES) return null
    val lines = bytes.toString(Charsets.UTF_8).lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
    if (lines.firstOrNull() != HEADER) return null
    val shieldedOriginal = linkedSetOf<String>()
    val shieldedAuthored = linkedSetOf<String>()
    val mappedRules = linkedMapOf<String, IconMappingRule>()
    val extraApplied = linkedSetOf<String>()
    val dynamicPorted = linkedSetOf<String>()
    val customApplied = linkedSetOf<String>()
    for (line in lines.drop(1)) {
      val parts = line.split('\t')
      when {
        parts.size == 2 && parts[0] == "shield-original" && NativeArchivePaths.isValidOwner(parts[1]) ->
          shieldedOriginal += parts[1]
        parts.size == 2 && parts[0] == "shield-authored" && NativeArchivePaths.isValidOwner(parts[1]) ->
          shieldedAuthored += parts[1]
        parts.size == 3 && parts[0] == "rule" && NativeArchivePaths.isValidOwner(parts[1]) ->
          IconMappingRule.fromCode(parts[2])?.takeIf { it.isRecommended }?.let { mappedRules[parts[1]] = it }
        parts.size == 2 && parts[0] == "extra-applied" && NativeArchivePaths.isValidOwner(parts[1]) ->
          extraApplied += parts[1]
        parts.size == 2 && parts[0] == "dynamic-port" && NativeArchivePaths.isValidOwner(parts[1]) ->
          dynamicPorted += parts[1]
        parts.size == 2 && parts[0] == "custom-applied" && NativeArchivePaths.isValidOwner(parts[1]) ->
          customApplied += parts[1]
      }
    }
    return Snapshot(shieldedOriginal, shieldedAuthored, mappedRules, extraApplied, dynamicPorted, customApplied)
  }
}
