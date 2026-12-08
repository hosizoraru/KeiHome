package os.kei.hyper.home.data

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import os.kei.hyper.home.iconpack.IconPackComponent

/** HYOS native frontends can have a system APK but no Android MAIN/LAUNCHER activity. */
internal data class InstalledLauncherTargetsResult(
  val targets: List<IconPackComponent>,
  val degradedCount: Int = 0,
  val skippedCount: Int = 0,
  val firstSample: String? = null,
)

private val targetNormalizationLogLock = Any()
private var lastLoggedTargetNormalization: String? = null

private fun sanitizeTargetSample(raw: String): String =
  raw.take(160).map { if (it.isISOControl()) ' ' else it }.joinToString("").trim()

internal fun normalizeInstalledTargets(
  launcherActivities: Iterable<Pair<String, String?>>,
  systemPackages: Iterable<String>,
): InstalledLauncherTargetsResult {
  val validActivities = mutableListOf<IconPackComponent>()
  val validPackageOnly = mutableListOf<IconPackComponent>()
  val degradedFallbacks = mutableListOf<IconPackComponent>()
  var degraded = 0
  var skipped = 0
  var firstSample: String? = null
  fun rememberSample(raw: String) {
    if (firstSample == null) {
      firstSample = sanitizeTargetSample(raw).takeIf { it.isNotEmpty() }
    }
  }
  for ((pkg, cls) in launcherActivities) {
    val raw = if (cls.isNullOrEmpty()) pkg else "$pkg/$cls"
    val parsed = IconPackComponent.parse(raw)
    if (parsed != null) {
      if (parsed.className != null) validActivities += parsed else validPackageOnly += parsed
    } else {
      rememberSample(raw)
      val fallback = IconPackComponent.parse(pkg)
      if (fallback != null) {
        degradedFallbacks += fallback
        degraded++
      } else {
        skipped++
      }
    }
  }
  val packagesWithValidActivity = validActivities.mapTo(HashSet()) { it.packageName }
  val effectiveDegraded = degradedFallbacks.filterNot { it.packageName in packagesWithValidActivity }
  val launcher = validActivities + validPackageOnly + effectiveDegraded
  val visible = launcher.mapTo(HashSet()) { it.packageName }
  val nativeSystem = mutableListOf<IconPackComponent>()
  for (pkg in systemPackages) {
    if (pkg in visible) continue
    val parsed = IconPackComponent.parse(pkg)
    if (parsed != null) {
      nativeSystem += parsed
    } else {
      rememberSample(pkg)
      skipped++
    }
  }
  return InstalledLauncherTargetsResult(
    targets = (launcher + nativeSystem).distinct(),
    degradedCount = degraded,
    skippedCount = skipped,
    firstSample = firstSample,
  )
}

internal fun iconPackTargets(context: Context, check: () -> Unit = {}): List<IconPackComponent> {
  val launcherActivities = context.getSystemService(LauncherApps::class.java)
    .getActivityList(null, Process.myUserHandle()).map {
      it.componentName.packageName to it.componentName.className
    }
  val rawVisible = launcherActivities.mapTo(HashSet()) { it.first }
  val pm = context.packageManager
  val systemPackages = pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0)).mapNotNull { app ->
    check()
    if (app.packageName in rawVisible || '.' !in app.packageName || app.icon == 0 ||
      app.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 ||
      isResourceOverlay(pm, app)) null else app.packageName
  }
  val result = normalizeInstalledTargets(launcherActivities, systemPackages)
  if (result.degradedCount > 0 || result.skippedCount > 0) {
    val message = "Normalized launcher targets: degraded=${result.degradedCount} skipped=${result.skippedCount}" +
      (result.firstSample?.let { " first=$it" }.orEmpty())
    val shouldLog = synchronized(targetNormalizationLogLock) {
      if (message == lastLoggedTargetNormalization) false
      else {
        lastLoggedTargetNormalization = message
        true
      }
    }
    if (shouldLog) {
      val _ = runCatching { android.util.Log.w("KeiHomeTargets", message) }
      val _ = runCatching {
        os.kei.hyper.home.status.AppLogStore.record(
          context, os.kei.hyper.home.status.AppLogStore.Level.WARN, message,
        )
      }
    }
  }
  return result.targets
}

private val overlayVerdicts = ResourceOverlayCache()

internal fun isResourceOverlay(pm: PackageManager, info: ApplicationInfo): Boolean {
  val identity = info.sourceDir?.let {
    overlayApkIdentity(info.packageName, info.uid, listOf(it) + info.splitSourceDirs.orEmpty())
  }
  return overlayVerdicts.resolve(identity) { readResourceOverlay(pm, info) }
}

private fun readResourceOverlay(pm: PackageManager, info: ApplicationInfo): Boolean? = try {
  pm.getResourcesForApplication(info).assets.openXmlResourceParser("AndroidManifest.xml").use { xml ->
    var matchesPackage = false
    var overlay = false
    while (xml.eventType != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
      if (xml.eventType == org.xmlpull.v1.XmlPullParser.START_TAG) {
        if (xml.depth == 1 && xml.name == "manifest")
          matchesPackage = xml.getAttributeValue(null, "package") == info.packageName
        if (xml.depth == 2 && xml.name == "overlay") overlay = true
      }
      xml.next()
    }
    matchesPackage && overlay
  }
} catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
} catch (_: Exception) { null }
