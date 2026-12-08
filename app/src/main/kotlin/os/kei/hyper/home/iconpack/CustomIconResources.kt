package os.kei.hyper.home.iconpack

/** Resources for one icon only. Global masks, metadata and unrelated apps never cross packs. */
internal object CustomIconResources {
  const val MAX_BYTES = 32 * 1024 * 1024
  private val programs = setOf("fancy_icons", "animating_icons", "layer_animating_icons")

  /**
   * Returns every native name that can address a user's package-level choice.
   *
   * The launcher can resolve an icon through the package name or through the
   * concrete MAIN/LAUNCHER activity. The target inventory normally contains
   * those activities, but a stale or restricted LauncherApps result can omit
   * them. Keeping the package alias and the observed launcher aliases together
   * makes the generated custom resource authoritative on both surfaces.
   */
  fun nativeNames(
    packageName: String,
    targets: Iterable<IconPackComponent>,
    launcherClassNames: Iterable<String> = emptyList(),
  ): Set<String> = buildSet {
    if (validNativeIconName(packageName)) add(packageName)
    targets.filter { it.packageName == packageName }
      .mapNotNull(::nativeLauncherActivityName)
      .filterTo(this, ::validNativeIconName)
    launcherClassNames.mapNotNull { IconPackComponent.parse("$packageName/$it") }
      .mapNotNull(::nativeLauncherActivityName)
      .filterTo(this, ::validNativeIconName)
  }

  fun owner(path: String): String? = NativeArchivePaths.owner(path)

  fun select(entries: Map<String, ByteArray>, candidates: List<String>): Map<String, ByteArray> {
    val name = candidates.firstOrNull { candidate -> entries.keys.any { owner(it) == candidate } }
      ?: throw IconPackException("The selected icon has no exportable resources")
    val result = entries.filterKeys { owner(it) == name }
    require(result.size <= 4096 && result.values.sumOf { it.size.toLong() } <= MAX_BYTES)
    return result.mapKeys { (path, _) -> rename(path, name, "custom.icon") }
      .mapValues { (path, bytes) -> rewriteReferences(path, bytes, name, "custom.icon") }
  }

  fun retarget(entries: Map<String, ByteArray>, names: Set<String>): Map<String, ByteArray> {
    require(names.isNotEmpty() && names.all(::validNativeIconName))
    return buildMap {
      names.forEach { name -> entries.forEach { (path, bytes) ->
        require(owner(path) == "custom.icon")
        put(rename(path, "custom.icon", name), rewriteReferences(path, bytes, "custom.icon", name))
      } }
    }
  }

  fun rekey(path: String, bytes: ByteArray, source: String, target: String): Pair<String, ByteArray> =
    rename(path, source, target) to rewriteReferences(path, bytes, source, target)

  private fun rename(path: String, source: String, target: String): String =
    requireNotNull(NativeArchivePaths.rekeyPath(path, source, target)) {
      "Unsupported native icon path for rekeying: $path"
    }

  private fun rewriteReferences(path: String, bytes: ByteArray, source: String, target: String): ByteArray {
    if (!path.endsWith(".xml")) return bytes
    var text = bytes.toString(Charsets.UTF_8)
    val escaped = Regex.escape(source)
    programs.forEach { root ->
      text = text.replace(Regex("$root/$escaped(?=/|[\"'\\s<]|$)")) { "$root/$target" }
    }
    text = text.replace(Regex("res/(drawable(?:-[A-Za-z0-9-]+)?)/$escaped(?=\\.(?:png|webp)|/)")) {
      "res/${it.groupValues[1]}/$target"
    }
    if (path.removePrefix("nightmode/").startsWith("layer_animating_icons/")) {
      text = text.replace("$source.json", "$target.json")
    }
    return text.toByteArray(Charsets.UTF_8)
  }
}
