package os.kei.hyper.home.iconpack

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import java.util.Locale

/** Optional label fallback for system/verified native factory apps, after exact appfilter matching. */
internal class SystemAppNameMatcher(private val context: Context, entries: List<IconPackEntry>, private val enabled: Boolean,
  private val excludedPackages: Set<String> = emptySet()) : java.io.Closeable, IconNameMatcher {
  private val pm = context.packageManager
  private val byArtworkName = HashMap<String, IconPackEntry>()
  private val ambiguousArtwork = HashSet<String>()
  private val byRole = HashMap<String, IconPackEntry>()
  private val ambiguousRole = HashSet<String>()
  private val labels = HashMap<IconPackComponent, String?>()
  private val nativeEligibility = NativeSystemAppEligibility(context)

  override fun close() = Unit

  init {
    if (enabled) entries.forEach { entry ->
      val ownerPackage = entry.component?.packageName
        ?: entry.nativeName?.substringBefore('#')
      val systemOwnedEntry = ownerPackage != null && isSystemArtworkPackage(ownerPackage)
      val names = buildSet {
        listOfNotNull(entry.light, entry.dark).forEach { art -> when (art) {
          is IconPackArtwork.Resource -> add(normalize(art.drawable.name))
          is IconPackArtwork.Archive -> art.variants.forEach { add(normalize(it.path.substringAfterLast('/').substringBeforeLast('.'))) }
        }
        }
      }
      names.filter { key -> key.length >= 3 && (systemOwnedEntry || key in KNOWN_ROLE_ARTWORK_NAMES) }
        .forEach { key -> record(byArtworkName, ambiguousArtwork, key, entry) }
      entry.component?.packageName?.let(::knownRole)?.let { record(byRole, ambiguousRole, it, entry) }
    }
  }

  override fun match(target: IconPackComponent): IconPackEntry? {
    if (!enabled || target.packageName in excludedPackages ||
      ForeignLauncherClasses.isolatedForeignClass(target) != null) return null
    val label = labels.getOrPut(target) {
      val app = nativeEligibility.application(target.packageName) ?: return@getOrPut null
      if (app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
        !nativeEligibility.isSystem(target)) return@getOrPut null
      val activityName = target.className ?: pm.getLaunchIntentForPackage(target.packageName)?.component?.className
      val activityLabel = activityName?.let { name ->
        try { pm.getActivityInfo(ComponentName.createRelative(target.packageName, name), PackageManager.ComponentInfoFlags.of(0))
          .loadLabel(pm).toString() } catch (_: PackageManager.NameNotFoundException) { null }
      }
      (activityLabel ?: app.loadLabel(pm).toString()).trim().takeIf { it.isNotEmpty() }
    } ?: return null
    val keys = keys(label) + if (normalize(label) == "安全服务" &&
      knownRole(target.packageName) == "phonemanager") listOf("phonemanager") else emptyList()
    for (key in keys) {
      if (key !in ambiguousArtwork) byArtworkName[key]?.let { return it }
      if (key !in ambiguousRole) byRole[key]?.let { return it }
    }
    return null
  }

  private fun record(index: MutableMap<String, IconPackEntry>, ambiguous: MutableSet<String>,
    key: String, entry: IconPackEntry) {
    val previous = index[key]
    if (previous == null) index[key] = entry
    else if (previous.light != entry.light || previous.dark != entry.dark) ambiguous += key
  }

  companion object {
    private val SYSTEM_PACKAGE_PREFIXES = listOf(
      "android.", "com.android.", "com.miui.", "com.xiaomi.", "com.coloros.",
      "com.oplus.", "com.heytap.", "com.oppo.", "com.sec.android.",
      "com.huawei.", "com.bbk.", "com.oneplus.",
    )
    private val KNOWN_ROLE_ARTWORK_NAMES = setOf(
      "phonemanager", "phonesecurity", "securitycenter",
      "themestore", "thememanager",
      "appmarket", "softwarestore", "getapps",
    )

    private fun isSystemArtworkPackage(packageName: String): Boolean =
      packageName == "android" || SYSTEM_PACKAGE_PREFIXES.any(packageName::startsWith)

    internal fun normalize(value: String): String = value.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    internal fun keys(label: String): List<String> {
      val normalized = normalize(label)
      val blockedMarket = normalized.contains("google") ||
        normalized.contains("play") ||
        normalized.contains("快应用") ||
        normalized.contains("quickapp")
      val role = when {
        normalized in setOf("手机管家", "手機管家", "phonemanager", "安全中心", "securitycenter", "security") -> "phonemanager"
        normalized in setOf("主题商店", "主題商店", "themestore", "主题壁纸", "主題壁紙", "themes") -> "themestore"
        !blockedMarket && (
          normalized in setOf("应用商店", "應用商店", "软件商店", "軟體商店", "appstore", "softwarestore",
            "应用市场", "應用市場", "appmarket", "getapps") ||
            ((normalized.contains("商店") || normalized.contains("市场") || normalized.contains("市場")) &&
              (normalized.contains("应用") || normalized.contains("應用") ||
                normalized.contains("软件") || normalized.contains("軟體")))
          ) -> "appmarket"
        else -> null
      }
      return listOfNotNull(role, normalized).distinct()
    }

    private fun knownRole(packageName: String): String? = when (packageName) {
      "com.coloros.safecenter", "com.oplus.phonemanager", "com.miui.securitycenter" -> "phonemanager"
      "com.heytap.themestore", "com.oplus.themestore", "com.android.thememanager", "com.miui.themestore" -> "themestore"
      "com.oppo.market", "com.heytap.market", "com.xiaomi.market", "com.sec.android.app.samsungapps" -> "appmarket"
      else -> null
    }
  }
}
