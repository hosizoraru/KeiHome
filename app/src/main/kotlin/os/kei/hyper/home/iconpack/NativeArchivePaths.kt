package os.kei.hyper.home.iconpack

/**
 * Single canonical parser for MIUI icon archive paths (`.png` / `.webp`, `res/drawable*`,
 * `fancy_icons/`, `animating_icons/`, `layer_animating_icons/`, and legacy root rasters).
 */
internal object NativeArchivePaths {
  val PROGRAMS = setOf("fancy_icons", "animating_icons", "layer_animating_icons")
  private val LAYER_FILES = setOf("0.png", "1.png", "0.webp", "1.webp")

  fun isValidOwner(name: String): Boolean =
    name == "android" ||
      (name.startsWith("android#") && '.' in name.substringAfter('#') && validDottedName(name.substringAfter('#'))) ||
      ('.' in name && validNativeIconName(name))

  fun stripImageExtension(fileName: String): String? = when {
    fileName.endsWith(".png") -> fileName.removeSuffix(".png")
    fileName.endsWith(".webp") -> fileName.removeSuffix(".webp")
    else -> null
  }

  fun imageExtension(fileName: String): String? = when {
    fileName.endsWith(".png") -> ".png"
    fileName.endsWith(".webp") -> ".webp"
    else -> null
  }

  /**
   * Returns the icon owner name for a non-directory archive path, or null for metadata,
   * configuration XML, or non-icon files.
   */
  fun owner(path: String): String? {
    if (path.isEmpty() || path.endsWith('/')) return null
    val stripped = path.removePrefix("nightmode/")
    val parts = stripped.split('/')
    val candidate = when {
      parts.size == 1 -> stripImageExtension(parts[0])
      parts.size == 3 && parts[0] == "res" &&
        (parts[1] == "drawable" || parts[1].startsWith("drawable-")) ->
        stripImageExtension(parts[2])
      parts.size == 4 && parts[0] == "res" &&
        (parts[1] == "drawable" || parts[1].startsWith("drawable-")) &&
        parts[3] in LAYER_FILES -> parts[2]
      parts.size >= 3 && parts[0] in PROGRAMS -> parts[1]
      else -> null
    } ?: return null
    return candidate.takeIf(::isValidOwner)
  }
}
