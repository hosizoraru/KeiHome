package os.kei.hyper.home.iconpack.perfect

import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.NativeLayerConfig
import os.kei.hyper.home.iconpack.NativeWeatherLayerProgram
import os.kei.hyper.home.xposed.LocalLayerIconValidator
import os.kei.hyper.home.xposed.LocalStaticImageValidator

/** Validates dynamic icon groups against the native layer admission contract plus provider launch rules. */
internal object PerfectDynamicIconValidator {
  private val literalTextColor = Regex("#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})")
  private val generatedTextColor = Regex(
    """argb\((0|[1-9][0-9]{0,2}),ifelse\(#__darkmode,((?:216|238)),(0|[1-9][0-9]?)\),ifelse\(#__darkmode,\2,\3\),ifelse\(#__darkmode,\2,\3\)\)""")

  /** ColorParser consumes A,R,G,B expressions; Text's separate alpha stays authored. */
  fun nightTextColor(literal: String): String? {
    if (!literalTextColor.matches(literal)) return null
    val argb = literal.drop(1).toLong(16)
    val alpha = if (literal.length == 9) (argb ushr 24).toInt() else 255
    val red = ((argb ushr 16) and 255).toInt()
    val green = ((argb ushr 8) and 255).toInt()
    val blue = (argb and 255).toInt()
    if (red != green || red != blue || red > 32) return null
    val channel = "ifelse(#__darkmode,238,$red)"
    return "argb($alpha,$channel,$channel,$channel)"
  }

  /** Admit exactly our neutral-color template, never a general color expression. */
  fun validLiveTextColor(value: String, observesDarkMode: Boolean): Boolean {
    if (literalTextColor.matches(value)) return true
    if (!observesDarkMode) return false
    val match = generatedTextColor.matchEntire(value) ?: return false
    return match.groupValues[1].toInt() <= 255 && match.groupValues[3].toInt() <= 32
  }

  enum class Rendering { QUIET, FANCY, OTHER_PROVIDER_BACKED_FANCY }

  fun validate(
    resources: Map<String, PerfectIconBlob>,
    preserveNativeWeather: Boolean = false,
    iconName: String = "com.example",
    read: (PerfectIconBlob) -> ByteArray,
  ): Rendering {
    resources.keys.forEach(PerfectIconFormat::safePath)
    val cache = HashMap<String, ByteArray>(resources.size)
    fun readRelative(path: String, limit: Long): ByteArray {
      val bytes = cache[path] ?: run {
        val blob = requireNotNull(resources[path]) { "Missing dynamic resource: $path" }
        read(blob).also { cache[path] = it }
      }
      require(bytes.size.toLong() <= limit) { "Dynamic resource exceeds limit: $path" }
      return bytes
    }
    val configBytes = readRelative("config.xml", 64L * 1024)
    val availableLayers = NativeLayerConfig.availableLayerDirectories("", resources.keys)
    val config = NativeLayerConfig.parse(
      configBytes,
      IconPackLimits(maxXmlBytes = 64 * 1024, maxMappings = 1024),
      availableLayers = availableLayers,
    )
    for (layer in config.layers) {
      if (layer in config.quietOnly) continue
      val manifestPath = "$layer/fancy/manifest.xml"
      if (manifestPath !in resources) continue
      val manifest = readRelative(manifestPath, 64L * 1024)
      val xml = PerfectIconFormat.xml(manifest)
      if (xml.elements.any { it.name == "ContentProviderBinder" } &&
        (!preserveNativeWeather || NativeWeatherLayerProgram.resources(manifest, "$layer/fancy/", resources.keys) == null)) {
        return Rendering.OTHER_PROVIDER_BACKED_FANCY
      }
    }
    val hasActiveFancy = LocalLayerIconValidator.validateDynamicGroup(
      iconName = iconName,
      relativePaths = resources.keys,
      read = ::readRelative,
      image = LocalStaticImageValidator::validate,
    )
    return if (hasActiveFancy) Rendering.FANCY else Rendering.QUIET
  }
}
