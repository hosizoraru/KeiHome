package os.kei.hyper.home.iconpack

/** Exact component ownership avoids confusing a package with another channel's namespace. */
internal class PreservedIconResources(
  private val packages: Set<String>,
  components: List<IconPackComponent>,
  otherInstalledPackages: Set<String> = emptySet(),
) {
  private val names = packages + components.filter { it.packageName in packages }
    .flatMapTo(linkedSetOf()) { component ->
      val foreign = ForeignLauncherClasses.foreignClass(component)
      nativeLauncherIconNames(component).filterNot { name ->
        // Preserving a fork or alternate channel (e.g. Telegram Beta/Web or third-party forks)
        // must never strip an upstream package's bare class icon.
        foreign != null && name == foreign && (
          foreign.startsWith("org.telegram.") ||
            otherInstalledPackages.any { other ->
              other !in packages && (foreign == other || foreign.startsWith("$other."))
            }
          )
      }
    }

  fun containsName(name: String): Boolean =
    name in names || '#' in name && name.substringBefore('#') in packages

  fun containsPath(path: String): Boolean {
    val owner = NativeArchivePaths.owner(path) ?: return false
    return containsName(owner)
  }

  companion object {
    /**
     * Include disabled launcher aliases so a later icon/style switch cannot revive a preserved
     * app's theme entry, while never sweeping non-launcher third-party SDK activities.
     */
    fun fromInstalled(
      context: android.content.Context,
      packages: Set<String>,
      components: List<IconPackComponent>,
      check: () -> Unit,
    ): PreservedIconResources {
      if (packages.isEmpty()) return PreservedIconResources(emptySet(), emptyList())
      val pm = context.packageManager
      val otherInstalled = try {
        pm.getInstalledApplications(android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
          .mapTo(hashSetOf()) { it.packageName }
      } catch (_: SecurityException) {
        emptySet()
      }
      val declared = packages.flatMap { pkg ->
        check()
        try {
          val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            .setPackage(pkg)
          val flags = android.content.pm.PackageManager.MATCH_DISABLED_COMPONENTS.toLong()
          pm.queryIntentActivities(intent, android.content.pm.PackageManager.ResolveInfoFlags.of(flags))
            .mapNotNull { it.activityInfo?.name }
            .mapNotNull { IconPackComponent.parse("$pkg/$it") }
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
          emptyList()
        } catch (_: SecurityException) {
          emptyList()
        }
      }
      return PreservedIconResources(packages, components + declared, otherInstalled)
    }
  }
}
