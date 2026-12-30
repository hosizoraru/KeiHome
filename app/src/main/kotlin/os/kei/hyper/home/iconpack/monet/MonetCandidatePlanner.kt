package os.kei.hyper.home.iconpack.monet

import os.kei.hyper.home.iconpack.CustomIconResources
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.PreservedIconResources
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.validNativeIconName

/**
 * Pure-JVM planning rules for Monet icon synthesis and full-bleed insetting.
 *
 * Separates all archive indexing, dynamic/authored icon protection, foreign-class root mirroring,
 * and uncovered installed-app alias ownership from Android Bitmap rasterization.
 */
internal object MonetCandidatePlanner {
  internal val FLAT_DRAWABLE_PATTERN = Regex("res/drawable(?:-[A-Za-z0-9]+)*/([^/]+)\\.png")

  private val densities = listOf("xxxhdpi", "xxhdpi", "xhdpi")
  private val STATIC_LAYER = Regex("""(nightmode/)?res/drawable-x{1,3}hdpi/([^/]+)/[^/]+""")

  // Keep all paths in the plan for replacement, but never mix densities in one stack.
  fun nativeStacks(paths: List<String>): List<List<String>> =
    paths.groupBy { it.substringBeforeLast('/') }.entries
      .sortedBy { densities.indexOf(it.key.substringAfter("drawable-").substringBefore('/')) }
      .mapNotNull { (root, files) ->
        if (files.size !in 2..4) return@mapNotNull null
        files.indices.map { "$root/$it.png" }.takeIf { files.containsAll(it) }
      }

  val LIVE_DYNAMIC_PREFIXES = listOf(
    "com.android.deskclock",
    "com.android.calendar",
    "com.xiaomi.calendar",
    "com.miui.weather2",
  )

  val LIVE_MAML_MARKERS = listOf(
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

  data class ArchivePlan(
    val targetByName: Map<String, IconPackComponent>,
    val fancyGroups: Map<String, List<String>>,
    val animatingGroups: Map<String, List<String>>,
    val nativeGroups: Map<String, List<String>>,
    val nightGroups: Map<String, List<String>>,
    val protectedNames: Set<String>,
    val staticAnimatingNames: Set<String>,
    val foreignPackageRoots: Map<String, String>,
    val candidates: Map<String, List<String>>,
  )

  data class UncoveredTargetPlan(
    val target: IconPackComponent,
    val namesToWrite: List<String>,
  )

  fun planArchive(
    paths: Set<String>,
    enabled: Boolean,
    excluded: PreservedIconResources,
    generatedPaletteNames: Set<String>,
    targets: List<IconPackComponent>,
    read: (String, Int) -> ByteArray?,
    check: () -> Unit = {},
  ): ArchivePlan {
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
    val nativeGroups = mutableMapOf<String, MutableList<String>>()
    val nightGroups = mutableMapOf<String, MutableList<String>>()
    for (path in paths) {
      val match = STATIC_LAYER.matchEntire(path) ?: continue
      val groups = if (match.groupValues[1].isEmpty()) nativeGroups else nightGroups
      groups.getOrPut(match.groupValues[2]) { mutableListOf() }.add(path)
    }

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

    // Single-activity foreign-class packages (e.g. com.neoruaa.meilox#com.ljyh.mei.MainActivity)
    // need a package-name MAML root (`fancy_icons/<pkg>/`) so HyperOS Launcher, SystemUI, and Share resolve Monet.
    val foreignPackageRoots = buildMap {
      val byPackage = targets.filter { it.className != null }.distinct().groupBy { it.packageName }
      for ((pkg, components) in byPackage) {
        if (components.size != 1) continue
        val activityName = nativeLauncherActivityName(components.single()) ?: continue
        if ('#' in activityName && validNativeIconName(pkg)) put(activityName, pkg)
      }
    }

    val candidates = paths.mapNotNull { path ->
      FLAT_DRAWABLE_PATTERN.matchEntire(path)?.groupValues?.get(1)?.takeIf {
        validNativeIconName(it) && !excluded.containsName(it) &&
          !it.startsWith("icon_") && !it.endsWith(".9")
      }?.let { it to path }
    }.groupBy({ it.first }, { it.second }).toMutableMap()

    val layeredNames = if (enabled) fancyGroups.keys + nativeGroups.keys + staticAnimatingNames else generatedPaletteNames
    for (name in layeredNames) {
      if (validNativeIconName(name) && !excluded.containsName(name)) candidates.putIfAbsent(name, emptyList())
    }

    return ArchivePlan(
      targetByName = targetByName,
      fancyGroups = fancyGroups,
      animatingGroups = animatingGroups,
      nativeGroups = nativeGroups,
      nightGroups = nightGroups,
      protectedNames = protectedNames,
      staticAnimatingNames = staticAnimatingNames,
      foreignPackageRoots = foreignPackageRoots,
      candidates = candidates,
    )
  }

  /**
   * Determines whether a single-activity foreign-class synthesized icon (`pkg#foreignClass`) should
   * also mirror its MAML root at `fancy_icons/<pkg>/`.
   */
  fun resolveMirrorPackageRoot(
    name: String,
    plan: ArchivePlan,
    excluded: PreservedIconResources,
    writtenPackageRoots: Set<String>,
  ): String? {
    val pkgRoot = plan.foreignPackageRoots[name] ?: return null
    if (pkgRoot == name || pkgRoot in writtenPackageRoots || pkgRoot in plan.protectedNames) return null
    if (excluded.containsName(pkgRoot) || pkgRoot in plan.fancyGroups) return null
    if (pkgRoot in plan.candidates && pkgRoot !in plan.staticAnimatingNames) return null
    return pkgRoot
  }

  /**
   * Plans uncovered installed launcher apps eligible for Monet fallback synthesis.
   *
   * Enforces package-owned alias ownership (never bare foreign class names), excludes covered or
   * preserved/live-dynamic packages, and restricts multi-activity packages to activity-specific names.
   */
  fun planUncoveredTargets(
    paths: Set<String>,
    targets: List<IconPackComponent>,
    excluded: PreservedIconResources,
    check: () -> Unit = {},
  ): List<UncoveredTargetPlan> {
    if (targets.isEmpty()) return emptyList()
    val coveredOwners = hashSetOf<String>()
    for (path in paths) {
      CustomIconResources.owner(path)?.let(coveredOwners::add)
    }
    val targetsByPackage = targets.filter { it.className != null }.distinct().groupBy { it.packageName }
    val claimed = hashSetOf<String>()
    val planned = ArrayList<UncoveredTargetPlan>()
    for (target in targets) {
      check()
      if (excluded.containsName(target.packageName)) continue
      if (isLiveDynamicPackage(target.packageName)) continue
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
      }.filterNot { it in claimed }
      if (namesToWrite.isEmpty()) continue
      claimed.addAll(namesToWrite)
      planned += UncoveredTargetPlan(target, namesToWrite)
    }
    return planned
  }

  fun isLiveDynamicPackage(packageName: String): Boolean =
    LIVE_DYNAMIC_PREFIXES.any { packageName == it || packageName.startsWith("$it.") }

  /**
   * Protects live-data dynamic icons (Clock, Calendar, Weather, or any animating manifest
   * referencing live system variables) while allowing static bounce-only `layer_animating_icons`
   * (Telegram, WeChat, QQ, music/map apps, etc.) to participate in Monet completion.
   */
  fun isLiveDynamicAnimatingIcon(
    name: String,
    groupPaths: List<String>,
    read: (String, Int) -> ByteArray?,
  ): Boolean {
    val pkg = name.substringBefore('#')
    if (isLiveDynamicPackage(pkg)) return true
    for (path in groupPaths) {
      if (!path.endsWith(".xml") || path.endsWith("/config.xml")) continue
      val xml = read(path, 64 * 1024)?.toString(Charsets.UTF_8) ?: continue
      if (LIVE_MAML_MARKERS.any { xml.contains(it, ignoreCase = true) }) return true
    }
    return false
  }
}
