package os.kei.hyper.home.iconpack

/** Completes native activity filenames only after PackageManager proves application-icon identity. */
internal object NativeDefaultAliasCompletion {
  const val REVISION = "native-default-alias-1"
  const val MAX_COPY_BYTES = 64L * 1024 * 1024
  private const val MAX_TARGETS = 5000

  data class Identity(
    val activityPackage: String,
    val applicationPackage: String,
    val applicationIcon: Int,
    val effectiveActivityIcon: Int,
    val launcher: Boolean,
  )

  data class Alias(val target: IconPackComponent, val name: String, val paths: Map<String, String>)

  fun plan(
    paths: Set<String>, targets: List<IconPackComponent>, preservedPackages: Set<String>,
    identity: (IconPackComponent) -> Identity?, limits: IconPackLimits = IconPackLimits(),
    check: () -> Unit = {},
  ): List<Alias> {
    check()
    if (paths.size > limits.maxEntries || targets.size > MAX_TARGETS)
      throw IconPackException("Native default alias limit exceeded")
    val resources = linkedMapOf<String, MutableList<String>>()
    for (path in paths) {
      check()
      val owner = NativeArchivePaths.owner(path) ?: continue
      resources.getOrPut(owner) { arrayListOf() }.add(path)
    }
    val additions = arrayListOf<Alias>()
    val reserved = hashSetOf<String>()
    val reservedNames = hashSetOf<String>()
    for (target in targets.distinct()) {
      check()
      if (target.packageName in preservedPackages || target.className == null) continue
      val name = nativeLauncherActivityName(target) ?: continue
      if (!validNativeIconName(name) || name.toByteArray(Charsets.UTF_8).size > 240 ||
        name == target.packageName || name in preservedPackages) continue
      // Even a partial night tree or a legacy explicit activity entry is authoritative.
      if (nativeLauncherIconNames(target).filterNot { it == target.packageName }.any {
          it in resources || it in reservedNames
        }) continue
      val source = resources[target.packageName] ?: continue
      if (paths.size.toLong() + reserved.size + source.size > limits.maxEntries) continue
      val proof = identity(target) ?: continue
      check()
      if (!proof.launcher || proof.activityPackage != target.packageName ||
        proof.applicationPackage != target.packageName || proof.applicationIcon == 0 ||
        proof.effectiveActivityIcon != proof.applicationIcon) continue
      val copy = linkedMapOf<String, String>()
      for (path in source) {
        check()
        val destination = NativeArchivePaths.rekeyPath(path, target.packageName, name) ?: continue
        if (destination in paths || destination in reserved)
          throw IconPackException("Native default alias collision")
        copy[destination] = path
      }
      additions += Alias(target, name, copy)
      reserved += copy.keys
      reservedNames += name
    }
    return additions
  }
}
