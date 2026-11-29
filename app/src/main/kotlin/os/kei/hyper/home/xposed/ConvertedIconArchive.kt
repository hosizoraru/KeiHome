package os.kei.hyper.home.xposed

import os.kei.hyper.home.iconpack.IconPackBudgets
import os.kei.hyper.home.iconpack.IconPackLimits
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Node
import os.kei.hyper.home.iconpack.GeneratedIconPng
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.SystemIconFallbackManifest

/** Scoped proofs for generated icons or validated local visual modules, never opaque MTZs. */
internal object ConvertedIconArchive {
  const val MAX_BYTES = IconPackBudgets.ARCHIVE_BYTES
  const val LOCAL_NATIVE = "LOCAL_NATIVE_ICONS"
  private val origins = setOf("CONVERTED_APK", "CONVERTED_CLASSIC_ZIP", LOCAL_NATIVE)
  fun supportsOrigin(origin: String): Boolean = origin in origins
  private const val DOTTED_NAME = "[\\p{L}\\p{N}_$]+(?:\\.[\\p{L}\\p{N}_$]+)+"
  private const val NATIVE_NAME = "(?:android|$DOTTED_NAME)(?:#$DOTTED_NAME)?"
  private val iconName = Regex("(?:nightmode/)?res/drawable-xxhdpi/($NATIVE_NAME)\\.png")
  private val staticLayerName = Regex("(?:nightmode/)?res/drawable-xxhdpi/($NATIVE_NAME)/[01]\\.png")
  private val fancyIconName = Regex("fancy_icons/($NATIVE_NAME)/(manifest\\.xml|day\\.png|night\\.png|mask\\.png|bg\\.png|" +
    "(?:night_)?(?:hour|minute|second)\\.png|fallback(?:-night)?\\.png|" +
    "clock_day_bg\\.png|clock_day_hour_rectangle\\.png|clock_day_minute_rectangle\\.png|" +
    "night_clock_day_bg\\.png|night_clock_day_hour_rectangle\\.png|night_clock_day_minute_rectangle\\.png)")
  data class Digests(val sha1: String, val sha256: String)
  data class Proof(val origin: String, val archive: Digests, val icons: Digests)

  fun inspect(file: File, origin: String, workDirectory: File = requireNotNull(file.parentFile)): Proof {
    require(origin in origins) { "Unapproved conversion origin" }
    require(file.length() in 1..MAX_BYTES) { "Converted archive size limit" }
    val archive = digest(file)
    var icons: Digests? = null
    ZipFile(file).use { zip ->
      require(zip.size() == 3) { "Expected converted description, icons and preview only" }
      val seen = HashSet<String>()
      zip.entries().asSequence().forEach { entry ->
        checkInterrupted()
        require(!entry.isDirectory && seen.add(entry.name)) { "Duplicate/directory converted entry" }
        val limit = when (entry.name) {
          "icons" -> MAX_BYTES
          "description.xml" -> 64L * 1024
          "preview/preview_icons_0.png" -> 8L * 1024 * 1024
          else -> error("Unexpected converted archive entry: ${entry.name}")
        }
        require(entry.size in 1..limit) { "Converted entry size limit" }
        when (entry.name) {
          "icons" -> {
            // Single streaming extract into a private temp file computing CRC32 + SHA-1 + SHA-256 inline,
            // then validate the same central-directory view used by native ZIP readers.
            val nested = File.createTempFile("keihome-converted-", ".icons", workDirectory)
            try {
              val crc = CRC32()
              val sha1 = MessageDigest.getInstance("SHA-1")
              val sha256 = MessageDigest.getInstance("SHA-256")
              zip.getInputStream(entry).use { input ->
                java.io.BufferedOutputStream(nested.outputStream(), 65536).use { output ->
                  val buffer = ByteArray(64 * 1024)
                  var copied = 0L
                  while (true) {
                    checkInterrupted()
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    copied += count
                    require(copied <= entry.size) { "Converted expanded size limit" }
                    output.write(buffer, 0, count)
                    crc.update(buffer, 0, count)
                    sha1.update(buffer, 0, count)
                    sha256.update(buffer, 0, count)
                  }
                  require(copied == entry.size) { "Converted entry length mismatch" }
                }
              }
              require(crc.value == entry.crc) { "Converted entry CRC mismatch" }
              val hashes = Digests(hex(sha1.digest()), hex(sha256.digest()))
              if (origin == LOCAL_NATIVE) LocalNativeIconValidator.validate(nested) else validateIcons(nested)
              icons = hashes
            } finally { removeValidationCopy(nested) }
          }
          "description.xml" -> {
            val bytes = zip.getInputStream(entry).use { readLimited(it, limit) }
            require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
              "Converted entry CRC mismatch"
            }
            validateDescription(bytes)
          }
          else -> {
            val bytes = zip.getInputStream(entry).use { readLimited(it, limit) }
            require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
              "Converted entry CRC mismatch"
            }
            validatePng(bytes, 1024)
          }
        }
      }
      require(seen == setOf("description.xml", "icons", "preview/preview_icons_0.png"))
    }
    require(digest(file) == archive) { "Converted archive changed during inspection" }
    return Proof(origin, archive, requireNotNull(icons))
  }

  /**
   * Pre-flight validation when the caller still holds the exact [extractedIcons] file just packed
   * into [file] (e.g. `IconPackHandoffs.prepare`). Validates the 3-entry outer envelope, verifies
   * the `icons` entry CRC/size matches [extractedIcons], and validates [extractedIcons] in place
   * without extracting a second 400 MB temporary copy.
   */
  fun inspectPrepared(file: File, origin: String, extractedIcons: File, expectedIcons: Digests): Proof {
    require(origin in origins) { "Unapproved conversion origin" }
    require(file.length() in 1..MAX_BYTES) { "Converted archive size limit" }
    require(extractedIcons.isFile && extractedIcons.length() in 1..MAX_BYTES) { "Converted icons size limit" }
    val archive = digest(file)
    ZipFile(file).use { zip ->
      require(zip.size() == 3) { "Expected converted description, icons and preview only" }
      val seen = HashSet<String>()
      zip.entries().asSequence().forEach { entry ->
        checkInterrupted()
        require(!entry.isDirectory && seen.add(entry.name)) { "Duplicate/directory converted entry" }
        val limit = when (entry.name) {
          "icons" -> MAX_BYTES
          "description.xml" -> 64L * 1024
          "preview/preview_icons_0.png" -> 8L * 1024 * 1024
          else -> error("Unexpected converted archive entry: ${entry.name}")
        }
        require(entry.size in 1..limit) { "Converted entry size limit" }
        when (entry.name) {
          "icons" -> {
            require(entry.size == extractedIcons.length()) { "Converted entry length mismatch" }
            val crc = CRC32()
            val actual = zip.getInputStream(entry).use { digest(it, entry.size, crc) }
            require(crc.value == entry.crc && actual == expectedIcons) { "Converted entry integrity mismatch" }
            if (origin == LOCAL_NATIVE) LocalNativeIconValidator.validate(extractedIcons) else validateIcons(extractedIcons)
          }
          "description.xml" -> {
            val bytes = zip.getInputStream(entry).use { readLimited(it, limit) }
            require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
              "Converted entry CRC mismatch"
            }
            validateDescription(bytes)
          }
          else -> {
            val bytes = zip.getInputStream(entry).use { readLimited(it, limit) }
            require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
              "Converted entry CRC mismatch"
            }
            validatePng(bytes, 1024)
          }
        }
      }
      require(seen == setOf("description.xml", "icons", "preview/preview_icons_0.png"))
    }
    return Proof(origin, archive, expectedIcons)
  }

  /** Applies the origin's icons-module admission to a bare icons archive, such as a fixed-appearance copy. */
  fun validateIconsFile(file: File, origin: String) {
    require(origin in origins) { "Unapproved conversion origin" }
    require(file.isFile && file.length() in 1..MAX_BYTES) { "Converted icons size limit" }
    if (origin == LOCAL_NATIVE) LocalNativeIconValidator.validate(file) else validateIcons(file)
  }

  internal fun removeValidationCopy(file: File) {
    // Another cleanup may already have removed it; genuine I/O failures still reject approval.
    Files.deleteIfExists(file.toPath())
  }

  fun digest(file: File): Digests {
    require(file.isFile && file.length() in 1..MAX_BYTES) {
      "Expected bounded content file (exists=${file.exists()}, isFile=${file.isFile}, size=${file.length()})"
    }
    return file.inputStream().use { digest(it, MAX_BYTES) }
  }

  private fun digest(input: InputStream, limit: Long, crc: CRC32? = null): Digests {
    val sha1 = MessageDigest.getInstance("SHA-1") // Native identity; SHA-256 binds the approval.
    val sha256 = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var count = 0L
    while (true) {
      checkInterrupted()
      val size = input.read(buffer)
      if (size < 0) break
      count += size
      require(count <= limit) { "Converted expanded size limit" }
      sha1.update(buffer, 0, size); sha256.update(buffer, 0, size); crc?.update(buffer, 0, size)
    }
    if (crc != null) require(count == limit) { "Converted entry length mismatch" }
    return Digests(hex(sha1.digest()), hex(sha256.digest()))
  }

  private fun hex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    val digits = "0123456789abcdef"
    for (i in bytes.indices) {
      val v = bytes[i].toInt() and 0xff
      chars[i * 2] = digits[v ushr 4]
      chars[i * 2 + 1] = digits[v and 0x0f]
    }
    return String(chars)
  }

  private fun validateIcons(file: File) {
    val entryLimit = IconPackLimits().maxEntries
    val names = HashSet<String>()
    val fancyPaths = HashMap<String, MutableSet<String>>()
    val staticLayerDirectories = HashSet<String>()
    var hasDayRaster = false
    var hasNightRaster = false
    var total = 0L
    var fallback: SystemIconFallbackManifest? = null
    var genericMonet = false
    ZipFile(file).use { zip ->
      require(zip.size() in 2..entryLimit) { "Converted icon count limit" }
      zip.entries().asSequence().forEach { entry ->
        checkInterrupted()
        val fancy = fancyIconName.matchEntire(entry.name)?.takeIf {
          os.kei.hyper.home.iconpack.validNativeIconName(it.groupValues[1])
        }
        val raster = iconName.matchEntire(entry.name)?.let {
          os.kei.hyper.home.iconpack.validNativeIconName(it.groupValues[1])
        } == true
        val staticLayer = staticLayerName.matchEntire(entry.name)?.let {
          os.kei.hyper.home.iconpack.validNativeIconName(it.groupValues[1])
        } == true
        val metadataEntry = os.kei.hyper.home.iconpack.KeiHomeArchiveMetadata.descriptor(entry.name)
        val shape = entry.name == os.kei.hyper.home.iconpack.NativeIconShapeConfig.PATH
        require(!entry.isDirectory &&
          (raster || staticLayer || fancy != null || metadataEntry != null || shape) &&
          entry.name.length <= 300 && names.add(entry.name)) {
          "Unsupported converted icon resource: ${entry.name}"
        }
        val manifest = fancy?.groupValues?.get(2) == "manifest.xml"
        val limit = minOf(when {
          shape -> os.kei.hyper.home.iconpack.NativeIconShapeConfig.MAX_BYTES.toLong()
          metadataEntry != null -> metadataEntry.maxBytes.toLong()
          manifest -> 64L * 1024
          else -> 8L * 1024 * 1024
        }, MAX_BYTES - total)
        val bytes = readIconEntry(zip, entry, limit)
        total += bytes.size
        if (metadataEntry != null) {
          val decoded = metadataEntry.decode(bytes)
          when (decoded) {
            is os.kei.hyper.home.iconpack.IconGenerationManifest -> genericMonet = decoded.monetUnadaptedIcons
            is SystemIconFallbackManifest -> fallback = decoded
          }
        } else if (shape) os.kei.hyper.home.iconpack.NativeIconShapeConfig.validateGenerated(bytes)
        else if (staticLayer) {
          try {
            LocalNativeIconValidator.validateStaticImage(bytes)
          } catch (failure: Exception) {
            if (failure is InterruptedException) throw failure
            throw IllegalArgumentException("Invalid native static layer: ${entry.name} (${failure.message})", failure)
          }
          staticLayerDirectories += entry.name.substringBeforeLast('/')
        } else if (!manifest) validatePng(bytes, 512)
        if (raster) {
          if (entry.name.startsWith("nightmode/")) hasNightRaster = true else hasDayRaster = true
        }
        fancy?.let { fancyPaths.getOrPut(it.groupValues[1]) { HashSet() }.add(entry.name) }
      }
      for (directory in staticLayerDirectories) {
        checkInterrupted()
        require(directory !in names) { "Native static layer directory conflicts with an icon file: $directory" }
        for (layer in 0..1) {
          val path = "$directory/$layer.png"
          require(path in names) { "Incomplete native static layer pair, missing $path" }
        }
      }
      // Regenerate the fixed selector, palette, calendar and clock templates without interpreting XML.
      val maskCache = NativePaletteIcon.ValidatedMaskCache()
      for ((name, resources) in fancyPaths) {
        checkInterrupted()
        GeneratedNativeIconValidator.validate(name, names, resources, maskCache) { path, limit ->
          readIconEntry(zip, requireNotNull(zip.getEntry(path)) { "Missing generated icon resource: $path" }, limit)
        }
      }
      require(fallback?.names.orEmpty().all { name ->
        "res/drawable-xxhdpi/$name.png" in names && "nightmode/res/drawable-xxhdpi/$name.png" in names &&
          ("fancy_icons/$name/mask.png" !in names || genericMonet)
      }) { "Fallback provenance must reference complete icon pairs; palette layers require explicit generic coloring" }
    }
    val hasDayLayers = staticLayerDirectories.any { !it.startsWith("nightmode/") }
    val hasNightLayers = staticLayerDirectories.any { it.startsWith("nightmode/") }
    // A native daytime pair remains usable in dark mode when it has no night override.
    require((hasDayRaster || hasDayLayers) && (hasNightRaster || hasNightLayers || (hasDayLayers && !hasDayRaster))) {
      "Converted output is missing artwork for the day or night appearance"
    }
  }

  private fun readIconEntry(zip: ZipFile, entry: ZipEntry, limit: Long): ByteArray {
    require(entry.size in 1..limit) { "Converted icon entry size limit" }
    val bytes = zip.getInputStream(entry).use { readLimited(it, limit) }
    require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
      "Converted icon ZIP integrity mismatch"
    }
    return bytes
  }

  private fun readLimited(input: InputStream, limit: Long): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
      checkInterrupted()
      val size = input.read(buffer)
      if (size < 0) break
      require(output.size().toLong() + size <= limit) { "Converted entry size limit" }
      output.write(buffer, 0, size)
    }
    return output.toByteArray()
  }

  private fun validatePng(bytes: ByteArray, maxDimension: Int) =
    GeneratedIconPng.validate(bytes, maxDimension)

  private fun validateDescription(bytes: ByteArray) {
    val xml = String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    require('\u0000' !in xml && '\uFFFD' !in xml) { "Converted metadata must be UTF-8" }
    val body = xml.replaceFirst(Regex("^\\s*<\\?xml[^?]*\\?>"), "")
    require(!body.contains("<!") && !body.contains("<?")) { "Converted metadata cannot contain declarations" }
    val builder = DocumentBuilderFactory.newInstance().apply {
      isNamespaceAware = false
      isExpandEntityReferences = false
    }.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> error("External metadata entity") }
    val root = builder.parse(ByteArrayInputStream(bytes)).documentElement
    require(root.nodeName == "MIUI-Theme" && root.attributes.length == 0)
    val allowed = setOf("title", "author", "designer", "version", "uiVersion", "description")
    val seen = HashSet<String>()
    for (i in 0 until root.childNodes.length) {
      val node = root.childNodes.item(i)
      if (node.nodeType == Node.TEXT_NODE && node.nodeValue.isBlank()) continue
      require(node.nodeType == Node.ELEMENT_NODE && node.nodeName in allowed &&
        seen.add(node.nodeName) && node.attributes.length == 0) { "Unexpected converted metadata" }
      for (j in 0 until node.childNodes.length) require(node.childNodes.item(j).nodeType == Node.TEXT_NODE)
    }
    require(seen == allowed) { "Incomplete converted metadata" }
  }

  private fun checkInterrupted() {
    if (Thread.currentThread().isInterrupted) throw InterruptedException("Converted icon inspection interrupted")
  }
}

/** Stored IDs are associations, never a title-only, online-ID, or hash-only global permission. */
internal data class ConvertedIconGrant(
  val proof: ConvertedIconArchive.Proof,
  val localId: String,
  val parentLocalId: String,
) {
  fun matches(icon: ConvertedIconResource, parent: ConvertedIconResource): Boolean =
    icon.localId == localId && icon.hash == proof.icons.sha1 && icon.hasNoStoreId &&
      parent.localId == parentLocalId && parent.hash == proof.archive.sha1 && parent.hasNoStoreId
}

internal data class ConvertedIconResource(val localId: String, val hash: String,
  val onlineId: String?, val productId: String?, val assemblyId: String?) {
  val hasNoStoreId: Boolean get() = onlineId.isNullOrEmpty() && productId.isNullOrEmpty() && assemblyId.isNullOrEmpty()
}
