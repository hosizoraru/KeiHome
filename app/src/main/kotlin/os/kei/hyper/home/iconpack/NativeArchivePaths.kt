package os.kei.hyper.home.iconpack

/**
 * Single canonical parser for MIUI icon archive paths (`.png` / `.webp`, `res/drawable*`,
 * `fancy_icons/`, `animating_icons/`, `layer_animating_icons/`, and legacy root rasters).
 */
internal object NativeArchivePaths {
  val PROGRAMS = setOf("fancy_icons", "animating_icons", "layer_animating_icons")
  private val LAYER_FILES = setOf("0.png", "1.png", "0.webp", "1.webp")

  fun isValidOwner(name: String): Boolean = validNativeIconName(name)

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

  fun rekeyPath(path: String, source: String, target: String): String? {
    if (path.isEmpty() || path.startsWith('/') ||
      path.split('/').any { it.isEmpty() || it == "." || it == ".." || '\\' in it }
    ) return null
    val night = if (path.startsWith("nightmode/")) "nightmode/" else ""
    val parts = path.removePrefix(night).split('/').toMutableList()
    return when {
      parts.size == 1 -> {
        val ext = imageExtension(parts[0])
        val stem = ext?.let { parts[0].removeSuffix(it) } ?: parts[0]
        if (stem != source) null else "$night$target${ext.orEmpty()}"
      }
      parts.size >= 3 && parts[0] == "res" && (parts[1] == "drawable" || parts[1].startsWith("drawable-")) -> {
        if (parts.size == 3) {
          val ext = imageExtension(parts[2])
          val stem = ext?.let { parts[2].removeSuffix(it) } ?: parts[2]
          if (stem != source) null else "$night${parts[0]}/${parts[1]}/$target${ext.orEmpty()}"
        } else {
          if (parts[2] != source) null
          else "$night${parts[0]}/${parts[1]}/$target/${parts.drop(3).joinToString("/")}"
        }
      }
      parts.size >= 3 && parts[0] in PROGRAMS -> {
        if (parts[1] != source) null else {
          parts[1] = target
          // LocalLayerIconValidator only admits an unreferenced Lottie sidecar when its filename matches the group name.
          if (parts[0] == "layer_animating_icons" && parts.size >= 4 &&
            parts[parts.lastIndex - 1] == "fancy" && parts.last() == "$source.json"
          ) {
            parts[parts.lastIndex] = "$target.json"
          }
          night + parts.joinToString("/")
        }
      }
      else -> null
    }
  }
}
