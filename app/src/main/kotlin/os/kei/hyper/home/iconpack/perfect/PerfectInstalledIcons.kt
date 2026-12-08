package os.kei.hyper.home.iconpack.perfect

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.os.Process
import os.kei.hyper.home.data.RecommendedIconMappings
import os.kei.hyper.home.iconpack.ForeignLauncherClasses
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.RecommendedPackageIcons
import os.kei.hyper.home.iconpack.TelegramChannelIcons
import os.kei.hyper.home.iconpack.nativeLauncherActivityName
import os.kei.hyper.home.iconpack.nativeLauncherIconNames

/** Upstream keys include package names, non-foreign activity filenames, and active mapping donors. */
internal fun perfectInstalledIconNames(
  context: Context,
  recommendedMappings: RecommendedIconMappings = RecommendedIconMappings.snapshot(context),
): Set<String> {
  val launcher = requireNotNull(context.getSystemService(LauncherApps::class.java))
  val targets = launcher.getActivityList(null, Process.myUserHandle()).map { activity ->
    val component = activity.componentName
    IconPackComponent(component.packageName, component.className)
  }
  val installedApps = context.packageManager.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
    .mapTo(hashSetOf()) { it.packageName }
  return perfectInstalledIconNames(targets, installedApps, recommendedMappings)
}

internal fun perfectInstalledIconNames(
  targets: List<IconPackComponent>,
  installedApps: Set<String>,
  recommendedMappings: RecommendedIconMappings,
): Set<String> = buildSet {
  val contested = ForeignLauncherClasses.contestedForeignClasses(targets, installedApps)
  targets.forEach { target ->
    if (ForeignLauncherClasses.foreignClass(target) != null) {
      addAll(listOfNotNull(nativeLauncherActivityName(target, contested), target.packageName))
    } else {
      addAll(nativeLauncherIconNames(target, contested))
    }
  }
  addAll(installedApps)
  val present = installedApps + targets.map { it.packageName }
  if (recommendedMappings.telegramChannels &&
    present.any { TelegramChannelIcons.isFamily(it) }
  ) {
    add("org.telegram.messenger")
    add("org.telegram.messenger.DefaultIcon")
    add("org.telegram.messenger.beta")
    add("org.telegram.messenger.web")
  }
  if (recommendedMappings.weiboLite && RecommendedPackageIcons.WEIBO_LITE in present) {
    add(RecommendedPackageIcons.WEIBO)
  }
  if (recommendedMappings.mtManagerCanary && RecommendedPackageIcons.MT_MANAGER_CANARY in present) {
    add(RecommendedPackageIcons.MT_MANAGER)
    addAll(RecommendedPackageIcons.MT_MANAGER_NATIVE_NAMES)
  }
  if (recommendedMappings.phoneCompanions &&
    RecommendedPackageIcons.PHONE_TARGETS.any { it in present }
  ) {
    add(RecommendedPackageIcons.PHONE)
  }
}
