package os.kei.hyper.home.iconpack

import os.kei.hyper.home.data.RecommendedIconMappings

/** One-way artwork sharing for packages with no dedicated entry. */
internal class RecommendedPackageIcons(entries: List<IconPackEntry>, mappings: RecommendedIconMappings) {
  val authoredTargets: Set<String> = TARGETS.filterTo(hashSetOf()) { pkg ->
    entries.any { belongsTo(it, pkg) }
  }
  private val mtDonors = if (mappings.mtManagerCanary) artworkDonors(entries, MT_MANAGER) else emptyList()
  private val sources = buildMap {
    if (mappings.phoneCompanions) selectDonor(entries, PHONE)?.let { donor ->
      PHONE_TARGETS.forEach { put(it, donor) }
    }
    if (mappings.weiboLite) selectDonor(entries, WEIBO)?.let { put(WEIBO_LITE, it) }
  }

  fun donor(target: IconPackComponent, existing: IconPackEntry?): IconPackEntry? {
    if (target.packageName in authoredTargets || existing != null) return null
    if (target.packageName != MT_MANAGER_CANARY) return sources[target.packageName]
    val fullClass = target.className?.let { if (it.startsWith('.')) target.packageName + it else it }
    val selected = fullClass?.takeIf { it in MT_MANAGER_NATIVE_NAMES }?.let(::mtAliasDonor)
      ?: packageDonor(mtDonors, MT_MANAGER)
      ?: MT_MANAGER_NATIVE_NAMES.firstNotNullOfOrNull(::mtAliasDonor)
      ?: unambiguousDonor(mtDonors)
    return selected?.withBothAppearances()
  }

  fun completionTargets(): List<IconPackComponent> = buildList {
    sources.keys.filterNot { it in authoredTargets }.mapTo(this, ::IconPackComponent)
    if (MT_MANAGER_CANARY !in authoredTargets && donor(IconPackComponent(MT_MANAGER_CANARY), null) != null) {
      add(IconPackComponent(MT_MANAGER_CANARY))
    }
  }

  private fun mtAliasDonor(fullClass: String): IconPackEntry? {
    val component = IconPackComponent(MT_MANAGER, fullClass)
    return mtDonors.filter {
      it.component == component || it.nativeName == fullClass || it.nativeName == "$MT_MANAGER#$fullClass"
    }.minByOrNull { it.key }
  }

  companion object {
    const val PHONE = "com.android.incallui"
    val PHONE_TARGETS = listOf("com.android.server.telecom", "com.android.phone")
    const val WEIBO = "com.sina.weibo"
    const val WEIBO_LITE = "com.weico.international"
    const val MT_MANAGER = "bin.mt.plus"
    const val MT_MANAGER_CANARY = "bin.mt.plus.canary"
    // Iteration order defines the fallback when neither the exact alias nor package root is authored.
    val MT_MANAGER_NATIVE_NAMES = setOf("$MT_MANAGER.MainLightIcon", "$MT_MANAGER.Main",
      "$MT_MANAGER.MainDarkIcon", "$MT_MANAGER.MainNoBgIcon")
    val TARGETS = PHONE_TARGETS + listOf(WEIBO_LITE, MT_MANAGER_CANARY)

    fun hasMtManagerEntry(names: Set<String>): Boolean =
      MT_MANAGER in names || MT_MANAGER_NATIVE_NAMES.any(names::contains) ||
        names.any { it.startsWith("$MT_MANAGER#") }

    private fun selectDonor(entries: List<IconPackEntry>, pkg: String): IconPackEntry? {
      val donors = artworkDonors(entries, pkg)
      return (packageDonor(donors, pkg) ?: unambiguousDonor(donors))?.withBothAppearances()
    }

    private fun artworkDonors(entries: List<IconPackEntry>, pkg: String): List<IconPackEntry> =
      entries.filter { belongsTo(it, pkg) && (it.light != null || it.dark != null) }

    private fun packageDonor(donors: List<IconPackEntry>, pkg: String): IconPackEntry? =
      donors.filter { it.component == IconPackComponent(pkg) || it.nativeName == pkg }.minByOrNull { it.key }

    private fun unambiguousDonor(donors: List<IconPackEntry>): IconPackEntry? =
      donors.takeIf { it.map { entry -> entry.light to entry.dark }.distinct().size == 1 }?.minByOrNull { it.key }

    private fun IconPackEntry.withBothAppearances(): IconPackEntry =
      copy(light = light ?: dark, dark = dark ?: light)

    private fun belongsTo(entry: IconPackEntry, pkg: String): Boolean =
      entry.component?.let { it.packageName == pkg } ?: (entry.nativeName?.let {
        it == pkg || it.startsWith("$pkg#") || (pkg in TARGETS && it.startsWith("$pkg.")) ||
          (pkg == WEIBO && it == "$WEIBO.SplashActivity") || (pkg == MT_MANAGER && it in MT_MANAGER_NATIVE_NAMES)
      } == true)
  }
}
