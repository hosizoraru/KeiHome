package os.kei.hyper.home.iconpack

import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject
import os.kei.hyper.home.data.DarkIconDimmingConfig
import os.kei.hyper.home.data.DarkIconDimmingScope
import os.kei.hyper.home.data.IconPackAppearance

/**
 * Authoritative ColorOS native dark-mode & brightness behavior across all OEM styles.
 *
 * Mirrors verified ColorOS 17 framework behavior (`OplusUXIconLoaderImpl`, `DarkModeFilter`,
 * `RectangleStyle`, `MaterialStyle`, `DaylightStyle`, `NightShadowStyle`).
 */
internal object ColorOsNativeDarkPolicy {
  private val NATIVE_DARK_DIM_STYLES = setOf("classic", "material", "pebble", "daylight")

  /** Fallback icons rendered from installed APKs are dimmed to 214/255 in dark mode for all bright styles. */
  fun dimsFallbackInDark(style: String): Boolean = style in NATIVE_DARK_DIM_STYLES

  /** Pack entries lacking dedicated night artwork are dimmed to 214/255 in dark mode for all bright styles. */
  fun dimsUnadaptedPackIconInDark(style: String): Boolean = style in NATIVE_DARK_DIM_STYLES

  /** Night Shadow uses dark backgrounds and white monoline glyphs by design. */
  fun isIntrinsicallyDark(style: String): Boolean = style == "nightshadow"

  fun supportsNativeBrightnessModes(style: String): Boolean = !isIntrinsicallyDark(style)

  /** Only Classic ships dedicated ColorOS dynamic Clock/Calendar assets needing system-dark dimming. */
  fun dimsDynamicIconInSystemDark(style: String): Boolean = style == "classic"

  /** Material & Pebble must always keep their OEM mask; other styles need it when external mask is absent. */
  fun requiresStyleMaskOnFallback(style: String, hasExternalMask: Boolean): Boolean =
    style in setOf("material", "pebble") || !hasExternalMask
}

/**
 * Resolves the effective archive dark-mode dimming configuration.
 *
 * Non-Monet ColorOS packs use [ColorOsNativeDarkPolicy] directly and never stack generic dimming;
 * `DARK` ("始终深色") mode suppresses generic dimming on converted packs to keep day/night unified.
 */
internal fun effectiveDarkIconDimming(
  pack: IconPackDescriptor,
  appearance: IconPackAppearance,
  config: DarkIconDimmingConfig,
  includePalette: Boolean = false,
): DarkIconDimmingConfig {
  if (pack.colorOsProfile != null && !includePalette) {
    return DarkIconDimmingConfig.OFF
  }
  if (appearance == IconPackAppearance.DIM_AT_NIGHT && !config.enabled) {
    return DarkIconDimmingConfig(enabled = true, scope = DarkIconDimmingScope.ALL)
  }
  val isNative = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS
  if (!isNative && appearance.normalized() == IconPackAppearance.DARK) {
    return DarkIconDimmingConfig.OFF
  }
  return config
}

/** Parses baked ColorOS appearance from `coloros:<style>:<appearance>:<id>` when present. */
internal fun resolvedPackAppearance(
  baseSourceId: String,
  preferred: IconPackAppearance,
): IconPackAppearance {
  if (!baseSourceId.startsWith("coloros:")) return preferred
  val token = baseSourceId.split(':', limit = 4).getOrNull(2) ?: return preferred
  return runCatching { IconPackAppearance.valueOf(token) }.getOrNull() ?: preferred
}

/** Whether static day/night copy generation is active for [pack] under the given settings. */
internal fun effectiveStaticAppearanceEnabled(
  pack: IconPackDescriptor,
  appearance: IconPackAppearance,
  staticAppearanceIcons: Boolean,
  effectiveDimming: DarkIconDimmingConfig,
): Boolean {
  if (!staticAppearanceIcons) return false
  val isNative = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS
  if (isNative) return true
  if (pack.colorOsProfile?.isIntrinsicallyDark == true) return effectiveDimming.enabled
  return appearance == IconPackAppearance.SYSTEM ||
    appearance == IconPackAppearance.DIM_AT_NIGHT ||
    effectiveDimming.enabled
}

/** Local, resource-only conversion metadata; it never grants native import privileges. */
internal data class ColorOsPackProfile(
  val file: File?,
  val maskPath: String,
  val icons: Map<IconPackComponent, ColorOsIconSource>,
  val style: String = "classic",
  val builtin: BuiltinIconPack? = null,
  val artPlus: Boolean? = null,
  val unmaskedPaths: Set<String> = emptySet(),
) {
  val dimsFallbackInDark: Boolean get() = ColorOsNativeDarkPolicy.dimsFallbackInDark(style)
  val dimsUnadaptedPackIconInDark: Boolean get() = ColorOsNativeDarkPolicy.dimsUnadaptedPackIconInDark(style)
  val isIntrinsicallyDark: Boolean get() = ColorOsNativeDarkPolicy.isIntrinsicallyDark(style)
  fun source(target: IconPackComponent): ColorOsIconSource? =
    icons[target] ?: icons[IconPackComponent(target.packageName)]

  fun read(path: String, check: () -> Unit = {}): ByteArray = read(path, session = null, check = check)

  fun read(path: String, session: KiconsReadSession?, check: () -> Unit = {}): ByteArray =
    builtin?.read(path, 4 * 1024 * 1024, session, check)
      ?: IconPackArchive.readEntry(requireNotNull(file), path, 4 * 1024 * 1024, check)

  fun paths(): Set<String> = builtin?.paths ?: ZipFile(requireNotNull(file)).use { zip ->
    zip.entries().asSequence().filterNot { it.isDirectory }.mapTo(hashSetOf()) { it.name }
  }

  companion object {
    private val MONO_PATH = Regex("coloros-monochrome/[a-z0-9_]+\\.(?:png|webp)")
    private val STYLES = setOf("classic", "daylight", "nightshadow", "material", "pebble")
    private val FALLBACK_KINDS = setOf("coloros-classic-v1", "coloros-style-v1")

    fun load(record: StoredIconPack, check: () -> Unit): ColorOsPackProfile? {
      if (record.format != IconPackFormat.CLASSIC_ZIP) return null
      if (ZipFile(record.originalFile).use { it.getEntry("coloros-source-manifest.json") == null }) return null
      return parse(record.originalFile, null, IconPackArchive.readEntry(record.originalFile,
        "coloros-source-manifest.json", 8 * 1024 * 1024, check), check)
    }

    fun load(record: BuiltinIconPack, check: () -> Unit): ColorOsPackProfile? {
      if ("coloros-source-manifest.json" !in record.paths) return null
      return parse(null, record, record.read("coloros-source-manifest.json", 8 * 1024 * 1024, check), check)
    }

    private fun parse(file: File?, builtin: BuiltinIconPack?, bytes: ByteArray, check: () -> Unit): ColorOsPackProfile? {
      val root = JSONObject(bytes.toString(Charsets.UTF_8))
      val fallback = root.optJSONObject("fallback") ?: return null
      val style = root.optString("style")
      val schemaVersion = root.optInt("schema_version")
      if (schemaVersion !in 1..2 || style !in STYLES ||
        fallback.optString("kind") !in FALLBACK_KINDS ||
        fallback.optString("mask") != "coloros-mask.png") return null
      val unmasked = linkedSetOf<String>()
      root.optJSONArray("unmasked_paths")?.let { array ->
        require(array.length() <= 10000)
        repeat(array.length()) { index ->
          check()
          val path = array.getString(index)
          IconPackArchive.validatePath(path)
          unmasked += path
        }
      }
      val icons = linkedMapOf<IconPackComponent, ColorOsIconSource>()
      val rows = root.getJSONArray("entries")
      require(rows.length() <= 10000)
      if (schemaVersion == 1) {
        val sourceFiles = root.optJSONObject("source_files")
        fun fromRuntime(key: String?) = key != null &&
          sourceFiles?.optJSONObject(key)?.optString("origin") == "runtime"
        repeat(rows.length()) { index ->
          check()
          val row = rows.getJSONObject(index)
          val component = IconPackComponent.parse(row.getString("component")) ?: return@repeat
          val mono = row.optJSONObject("monochrome")?.optString("path")?.takeIf { MONO_PATH.matches(it) }
          val dynamicNames = row.optJSONObject("dynamic_source")?.optJSONArray("icon_names")
          val dynamic = dynamicNames?.let { names ->
            (0 until names.length()).map { names.getString(it) }.singleOrNull()
          }
          fun runtimeMode(mode: String): Boolean {
            val keys = row.optJSONObject("modes")?.optJSONObject(mode)?.optJSONArray("source_keys") ?: return false
            return (0 until keys.length()).any { fromRuntime(keys.optString(it)) }
          }
          icons[component] = ColorOsIconSource(mono, dynamic, dynamicNames != null && dynamicNames.length() > 0,
            runtimeMode("light"), runtimeMode("dark"), fromRuntime(row.optJSONObject("monochrome")?.optString("source_key")))
        }
      } else {
        repeat(rows.length()) { index ->
          check()
          val row = rows.getJSONObject(index)
          val component = IconPackComponent.parse(row.getString("c")) ?: return@repeat
          val mono = row.optString("m").takeIf { MONO_PATH.matches(it) }
          val dynamicNames = row.optJSONArray("d")
          val dynamic = dynamicNames?.let { names ->
            (0 until names.length()).map { names.getString(it) }.singleOrNull()
          }
          val rBits = row.optInt("r", 0)
          icons[component] = ColorOsIconSource(
            monochromePath = mono,
            dynamicName = dynamic,
            requiresLiveIcon = dynamicNames != null && dynamicNames.length() > 0,
            runtimeLight = (rBits and 1) != 0,
            runtimeDark = (rBits and 2) != 0,
            runtimeMonochrome = (rBits and 4) != 0,
          )
        }
      }
      return ColorOsPackProfile(file, "coloros-mask.png", icons, style, builtin,
        when (root.optString("art")) { "on" -> true; "off" -> false; else -> null },
        unmasked)
    }
  }
}

internal data class ColorOsIconSource(
  /** Original adaptive child texture; convert once before publishing a completed palette mask. */
  val monochromePath: String?,
  val dynamicName: String?,
  val requiresLiveIcon: Boolean,
  val runtimeLight: Boolean = false,
  val runtimeDark: Boolean = false,
  val runtimeMonochrome: Boolean = false,
) {
  fun runtimeArtwork(dark: Boolean): Boolean = if (dark) runtimeDark else runtimeLight
}
