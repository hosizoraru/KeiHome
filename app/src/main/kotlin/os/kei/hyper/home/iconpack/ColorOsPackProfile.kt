package os.kei.hyper.home.iconpack

import java.io.File
import java.util.zip.ZipFile
import org.json.JSONObject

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
