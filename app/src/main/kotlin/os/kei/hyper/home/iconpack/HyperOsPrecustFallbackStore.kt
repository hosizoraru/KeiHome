package os.kei.hyper.home.iconpack

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import javax.xml.XMLConstants
import javax.xml.parsers.DocumentBuilderFactory
import org.json.JSONObject
import os.kei.hyper.home.data.SystemIconFallback

/**
 * Reads HyperOS's own preinstalled Classic and Boundless (Limitless) icon archives directly from
 * immutable system partitions (`/product/etc/precust_theme/theme/.data`, etc.) without
 * double-bundling OEM artwork inside the KeiHome APK.
 *
 * Only validated static PNGs and Classic's `ConfigIconMask` SVG path are read; MAML/fancy scripts
 * are never evaluated.
 */
internal class HyperOsPrecustFallbackStore(
  private val roots: List<File> = DEFAULT_ROOTS,
) {
  internal data class PresetData(
    val icons: Map<String, ByteArray>,
    val maskPathData: String?,
  )

  private val discovered: Map<SystemIconFallback, File> by lazy { discoverArchives() }

  fun isAvailable(style: SystemIconFallback): Boolean = findArchive(style) != null

  fun findArchive(style: SystemIconFallback): File? = when (style) {
    SystemIconFallback.CLASSIC, SystemIconFallback.BOUNDLESS -> discovered[style]
    else -> null
  }

  fun load(style: SystemIconFallback, check: () -> Unit = {}): PresetData? {
    val archive = findArchive(style) ?: return null
    check()
    return try {
      readArchive(archive, style, check)
    } catch (_: Exception) {
      null
    }
  }

  private fun discoverArchives(): Map<SystemIconFallback, File> {
    val found = linkedMapOf<SystemIconFallback, File>()
    for (root in roots) {
      if (found.size == 2) break
      val metaDir = File(root, "meta/icons")
      if (!metaDir.isDirectory || !metaDir.canRead()) continue
      val metaFiles = metaDir.listFiles { file ->
        file.isFile && file.canRead() && file.name.endsWith(".mrm") && file.length() in 1L..MAX_META_BYTES
      }?.sortedBy { it.name }?.take(MAX_META_FILES).orEmpty()
      for (metaFile in metaFiles) {
        if (found.size == 2) break
        val meta = runCatching {
          JSONObject(metaFile.readBytes().toString(Charsets.UTF_8))
        }.getOrNull() ?: continue
        val style = classifyMeta(meta) ?: continue
        if (style in found) continue
        val archive = resolveArchiveFile(root, meta) ?: continue
        found[style] = archive
      }
    }
    return found
  }

  private fun classifyMeta(meta: JSONObject): SystemIconFallback? {
    val titles = meta.optJSONObject("titles") ?: return null
    val en = titles.optString("en_US", "").trim()
    val zh = titles.optString("zh_CN", "").trim()
    val ja = titles.optString("ja_JP", "").trim()
    return when {
      en.equals("Classic", ignoreCase = true) || zh == "经典" || ja == "クラシック" ->
        SystemIconFallback.CLASSIC
      en.equals("Limitless", ignoreCase = true) || en.equals("Boundless", ignoreCase = true) ||
        zh == "无界" || ja == "リミットレス" ->
        SystemIconFallback.BOUNDLESS
      else -> null
    }
  }

  private fun resolveArchiveFile(root: File, meta: JSONObject): File? {
    val localId = meta.optString("localId", "").trim()
    if (SAFE_ID.matches(localId)) {
      val candidate = File(root, "content/icons/$localId.mrc")
      if (isValidArchiveFile(candidate)) return candidate
    }
    val rawContentPath = meta.optString("contentPath", "").trim()
    if (rawContentPath.isNotEmpty() && rawContentPath.endsWith(".mrc")) {
      val candidate = File(rawContentPath)
      val rootCanonical = runCatching { root.canonicalFile }.getOrNull()
      val candidateCanonical = runCatching { candidate.canonicalFile }.getOrNull()
      if (rootCanonical != null && candidateCanonical != null &&
        candidateCanonical.path.startsWith(rootCanonical.path + File.separator) &&
        isValidArchiveFile(candidateCanonical)) {
        return candidateCanonical
      }
    }
    return null
  }

  private fun isValidArchiveFile(file: File): Boolean =
    file.isFile && file.canRead() && file.length() in 1L..MAX_ARCHIVE_BYTES

  private fun readArchive(archive: File, style: SystemIconFallback, check: () -> Unit): PresetData? {
    val primary = linkedMapOf<String, ByteArray>()
    val secondary = linkedMapOf<String, ByteArray>()
    var maskPathData: String? = null
    ZipFile(archive).use { zip ->
      if (style == SystemIconFallback.CLASSIC) {
        zip.getEntry("transform_config.xml")?.takeIf { !it.isDirectory && it.size in 1L..MAX_CONFIG_BYTES }?.let { entry ->
          check()
          val xmlBytes = zip.getInputStream(entry).use { it.readNBytes(MAX_CONFIG_BYTES + 1) }
          if (xmlBytes.size <= MAX_CONFIG_BYTES) {
            maskPathData = parseClassicMask(xmlBytes)
          }
        }
      }
      val entries = zip.entries()
      while (entries.hasMoreElements()) {
        check()
        val entry = entries.nextElement()
        if (entry.isDirectory) continue
        val name = entry.name
        val targetMap: MutableMap<String, ByteArray>
        val key: String
        when (style) {
          SystemIconFallback.CLASSIC -> {
            val quiet = CLASSIC_QUIET_PATTERN.matchEntire(name)?.groupValues?.get(1)
            val flat = if (quiet == null) XXHDPI_PATTERN.matchEntire(name)?.groupValues?.get(1) else null
            if (quiet != null) {
              key = quiet
              targetMap = primary
            } else if (flat != null) {
              key = flat
              targetMap = secondary
            } else continue
          }
          SystemIconFallback.BOUNDLESS -> {
            val flat = XXHDPI_PATTERN.matchEntire(name)?.groupValues?.get(1) ?: continue
            key = flat
            targetMap = primary
          }
          else -> continue
        }
        if (!SAFE_ICON_KEY.matches(key) || '.' !in key) continue
        if (key in targetMap) continue
        if (entry.size in 0L..23L || entry.size > MAX_PNG_BYTES) continue
        val bytes = zip.getInputStream(entry).use { it.readNBytes(MAX_PNG_BYTES + 1) }
        if (!isValidSquarePng(bytes)) continue
        targetMap[key] = bytes
        if (primary.size + secondary.size > MAX_ICONS * 2) break
      }
    }
    val merged = linkedMapOf<String, ByteArray>()
    primary.forEach { (k, v) -> if (merged.size < MAX_ICONS) merged[k] = v }
    secondary.forEach { (k, v) -> if (k !in merged && merged.size < MAX_ICONS) merged[k] = v }
    if (merged.isEmpty()) return null
    return PresetData(icons = merged, maskPathData = maskPathData)
  }

  private fun parseClassicMask(xmlBytes: ByteArray): String? = runCatching {
    val factory = DocumentBuilderFactory.newInstance().apply {
      isNamespaceAware = false
      isXIncludeAware = false
      isExpandEntityReferences = false
      val _ = runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
      val _ = runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
    }
    val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xmlBytes))
    val nodes = doc.getElementsByTagName("Config")
    val masks = mutableListOf<String>()
    for (i in 0 until nodes.length) {
      val attrs = nodes.item(i).attributes ?: continue
      val name = attrs.getNamedItem("name")?.nodeValue ?: continue
      if (name == "ConfigIconMask") {
        val value = attrs.getNamedItem("value")?.nodeValue?.trim().orEmpty()
        if (value.length in 1..MAX_MASK_CHARS) masks += value
      }
    }
    masks.singleOrNull()
  }.getOrNull()

  companion object {
    private const val MAX_META_FILES = 64
    private const val MAX_META_BYTES = 256 * 1024L
    private const val MAX_ARCHIVE_BYTES = 64L * 1024 * 1024
    private const val MAX_CONFIG_BYTES = 16 * 1024
    private const val MAX_MASK_CHARS = 4096
    private const val MAX_PNG_BYTES = 4 * 1024 * 1024
    private const val MAX_ICONS = 1000

    private val SAFE_ID = Regex("[A-Za-z0-9._-]+")
    private val SAFE_ICON_KEY = Regex("[A-Za-z][A-Za-z0-9_.]*")
    private val CLASSIC_QUIET_PATTERN = Regex("layer_animating_icons/([^/]+)/quiet/quietImage\\.png")
    private val XXHDPI_PATTERN = Regex("res/drawable-xxhdpi/([^/]+)\\.png")
    private val PNG_SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)

    private val DEFAULT_ROOTS = listOf(
      File("/product/etc/precust_theme/theme/.data"),
      File("/system/etc/precust_theme/theme/.data"),
      File("/mi_ext/product/etc/precust_theme/theme/.data"),
      File("/product/media/theme/.data"),
      File("/system/media/theme/.data"),
    )

    val default: HyperOsPrecustFallbackStore = HyperOsPrecustFallbackStore()

    internal fun isValidSquarePng(bytes: ByteArray): Boolean {
      if (bytes.size !in 24..MAX_PNG_BYTES) return false
      for (i in PNG_SIGNATURE.indices) {
        if (bytes[i] != PNG_SIGNATURE[i]) return false
      }
      // PNG IHDR chunk starts at byte 12 ("IHDR"), width at 16..19, height at 20..23.
      if (bytes[12] != 'I'.code.toByte() || bytes[13] != 'H'.code.toByte() ||
        bytes[14] != 'D'.code.toByte() || bytes[15] != 'R'.code.toByte()) return false
      val header = ByteBuffer.wrap(bytes, 16, 8)
      val width = header.int
      val height = header.int
      return width in 1..512 && width == height
    }
  }
}
