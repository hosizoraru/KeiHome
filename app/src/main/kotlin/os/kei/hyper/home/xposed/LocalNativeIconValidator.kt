package os.kei.hyper.home.xposed

import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.BoundedPackXml
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.IconRasterHeader
import os.kei.hyper.home.iconpack.NativeMamlPair
import os.kei.hyper.home.iconpack.NativeMamlCalendarPair
import os.kei.hyper.home.iconpack.NativePaletteIcon

/** Admission for local, image-only icon modules. Unknown MAML programs remain ineligible. */
internal object LocalNativeIconValidator {
  private const val IMAGE_LIMIT = 8L * 1024 * 1024
  private const val PAIR_XML_LIMIT = 64 * 1024
  private val limits = IconPackLimits(maxInputBytes = ConvertedIconArchive.MAX_BYTES)
  private val visualTags = setOf(
    "Icon", "Group", "Image", "Var", "DateTime", "VariableBinders", "BroadcastBinder",
    "VariableAnimation", "AniFrame", "ExternalCommands", "Trigger", "VariableCommand",
    "FrameRateCommand", "AnimationCommand", "FolmeCommand", "FolmeState", "FolmeConfig",
  )
  private val transformTags = setOf("IconTransform", "ScaleX", "ScaleY", "PointsMapping", "Point", "Config")
  private val clockActions = setOf(
    "android.intent.action.TIME_SET", "android.intent.action.TIMEZONE_CHANGED",
    "android.intent.action.DATE_CHANGED", "android.intent.action.LOCALE_CHANGED",
  )
  internal fun validClockBinding(attrs: Map<String, String>): Boolean =
    attrs.keys == setOf("action") && attrs["action"] in clockActions
  private val localPath = Regex("[A-Za-z0-9_./-]*")
  private val quoted = Regex("'([^']*)'|\"([^\"]*)\"")
  private val pureFunctions = setOf("ifelse", "eq", "ne", "gt", "ge", "lt", "le",
    "and", "or", "not", "min", "max", "abs", "int", "round", "floor", "ceil")

  fun validate(file: File) {
    // Single-pass central-directory ZIP bounds/collision checks + single content/CRC read pass.
    if (!file.isFile || file.length() !in 1..limits.maxInputBytes) {
      throw IconPackException("Archive size limit exceeded")
    }
    ZipFile(file).use { zip ->
      if (zip.size() !in 1..limits.maxEntries) throw IconPackException("Archive entry limit exceeded")
      val allNames = HashSet<String>(zip.size())
      val paths = LinkedHashSet<String>(zip.size())
      val directories = HashSet<String>()
      var expandedBytes = 0L
      val entries = zip.entries()
      while (entries.hasMoreElements()) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
        val entry = entries.nextElement()
        IconPackArchive.validatePath(entry.name)
        val normalized = entry.name.removeSuffix("/")
        if (!allNames.add(normalized)) throw IconPackException("Duplicate archive path: $normalized")
        if (entry.method != ZipEntry.STORED && entry.method != ZipEntry.DEFLATED) {
          throw IconPackException("Unsupported ZIP compression")
        }
        if (entry.size < 0 || entry.size > limits.maxEntryBytes || entry.compressedSize < 0 ||
          entry.size > maxOf(1L, entry.compressedSize) * limits.maxCompressionRatio ||
          entry.size > limits.maxExpandedBytes - expandedBytes
        ) throw IconPackException("Archive expansion limit exceeded")
        expandedBytes += entry.size
        if (entry.isDirectory) {
          if (entry.size != 0L) throw IconPackException("Corrupt ZIP directory")
          zip.getInputStream(entry).use { input ->
            if (input.read() != -1) throw IconPackException("Corrupt ZIP directory")
          }
          directories += normalized
        } else {
          paths += entry.name
        }
      }
      for (name in allNames) {
        var slash = name.indexOf('/')
        while (slash >= 0) {
          if (name.substring(0, slash) in paths) throw IconPackException("Archive file/directory collision")
          slash = name.indexOf('/', slash + 1)
        }
      }
      if (paths.any { it in directories }) throw IconPackException("Archive file/directory collision")
      require("icons" !in paths && !("AndroidManifest.xml" in paths && "resources.arsc" in paths)) {
        "Expected a standalone local icons module"
      }
      val fancyPaths = paths.asSequence().filter { it.startsWith("fancy_icons/") }
        .groupBy { it.substringAfter('/').substringBefore('/') }
      val verifiedEntries = ConcurrentHashMap.newKeySet<String>(paths.size)
      val totalVerifiedBytes = AtomicLong(0L)
      fun readFrom(sourceZip: ZipFile, path: String, limit: Long): ByteArray {
        val entry = requireNotNull(sourceZip.getEntry(path))
        val effectiveLimit = minOf(limit, limits.maxEntryBytes)
        require(entry.size in 1..effectiveLimit) { "Local icon entry size limit: $path" }
        val bytes = sourceZip.getInputStream(entry).use { it.readNBytes((effectiveLimit + 1).toInt()) }
        require(bytes.size.toLong() == entry.size && CRC32().apply { update(bytes) }.value == entry.crc) {
          "Local icon integrity mismatch: $path"
        }
        if (verifiedEntries.add(path)) {
          val total = totalVerifiedBytes.addAndGet(bytes.size.toLong())
          if (total > limits.maxExpandedBytes) throw IconPackException("Archive expansion limit exceeded")
        }
        return bytes
      }
      fun read(path: String, limit: Long): ByteArray = readFrom(zip, path, limit)
      val layered = LocalLayerIconValidator.validate(paths, ::read, ::validateStaticImage)
      val templates = PairTemplates()
      val xmlCache = ValidatedXmlCache()
      val maskCache = NativePaletteIcon.ValidatedMaskCache()

      // Phase 1: Validate metadata, transform_config.xml, and reject unsupported paths up front.
      val fancyGroupsToValidate = ArrayList<Pair<String, List<String>>>()
      val standaloneBitmaps = ArrayList<String>()
      val claimedFancy = HashSet<String>()
      for (path in paths) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
        if (path in layered) continue
        val metadata = os.kei.hyper.home.iconpack.KeiHomeArchiveMetadata.descriptor(path)
        when {
          metadata != null -> metadata.validate(read(path, metadata.maxBytes.toLong()))
          path == "transform_config.xml" -> xml(read(path, limits.maxXmlBytes.toLong()), transform = true)
          path.startsWith("fancy_icons/") -> {
            val group = path.substringAfter('/').substringBefore('/')
            if (claimedFancy.add(group)) {
              fancyGroupsToValidate += group to fancyPaths.getValue(group)
            }
          }
          (path.startsWith("res/") || path.startsWith("nightmode/res/")) &&
            (path.endsWith(".png") || path.endsWith(".webp")) -> standaloneBitmaps += path
          else -> error("Unsupported local icon resource: $path")
        }
      }

      fun validateFancyGroup(sourceZip: ZipFile, groupName: String, groupList: List<String>) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
        fun localRead(p: String, limit: Long) = readFrom(sourceZip, p, limit)
        val groupSet = groupList.toSet()
        val validatedInGroup = HashSet<String>(groupList.size)
        fun bitmap(p: String) {
          if (validatedInGroup.add(p)) validateStaticImage(localRead(p, IMAGE_LIMIT))
        }
        val manifestPath = "fancy_icons/$groupName/manifest.xml"
        if (manifestPath in groupSet) {
          val bytes = localRead(manifestPath, limits.maxXmlBytes.toLong())
          val pair = templates.parse(bytes)
          val calendar = if (pair == null) templates.calendar(bytes) else null
          val images = pair?.let { setOf(it.light, it.dark) } ?: calendar?.images
          if (images != null) {
            val base = "fancy_icons/$groupName/"
            for (name in images) {
              val artwork = base + name
              require(artwork in paths) { "Missing closed native image: $artwork" }
              bitmap(artwork)
            }
          } else {
            val base = "fancy_icons/$groupName/"
            var handledByGenerated = false
            if ("${base}mask.png" in groupSet) {
              try {
                GeneratedNativeIconValidator.validate(groupName, paths, groupSet, maskCache, ::localRead)
                for (entryPath in groupSet) {
                  if (entryPath.endsWith(".png")) validatedInGroup += entryPath
                }
                handledByGenerated = true
              } catch (verification: Exception) {
                if (verification is InterruptedException) throw verification
                try {
                  xmlCache.validate(bytes) { xml(it, transform = false) }
                  handledByGenerated = true
                } catch (failure: Exception) {
                  if (failure !is IconPackException && failure !is IllegalArgumentException) throw failure
                  failure.addSuppressed(verification)
                  throw IllegalArgumentException("Ineligible local icon manifest: $manifestPath", failure)
                }
              }
            }
            if (!handledByGenerated) {
              try {
                xmlCache.validate(bytes) { xml(it, transform = false) }
              } catch (failure: Exception) {
                if (failure !is IconPackException && failure !is IllegalArgumentException) throw failure
                try {
                  GeneratedNativeIconValidator.validate(groupName, paths, groupSet, maskCache, ::localRead)
                } catch (verification: Exception) {
                  if (verification is InterruptedException) throw verification
                  failure.addSuppressed(verification)
                  throw IllegalArgumentException("Ineligible local icon manifest: $manifestPath", failure)
                }
              }
            }
          }
          validatedInGroup += manifestPath
        }
        for (p in groupList) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
          if (p in layered || p in validatedInGroup) continue
          when {
            p.endsWith("/manifest.xml") -> {
              val parts = p.split('/')
              require(parts.size == 3) { "Unexpected local manifest location" }
              error("Unexpected nested local icon manifest: $p")
            }
            p.endsWith(".png") || p.endsWith(".webp") -> bitmap(p)
            else -> error("Unsupported local icon resource: $p")
          }
        }
      }

      // Phase 2: Validate fancy_icons groups and standalone rasters (parallel on large packs).
      val totalUnits = fancyGroupsToValidate.size + standaloneBitmaps.size
      val workers = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)
      if (totalUnits < 64) {
        for ((groupName, groupList) in fancyGroupsToValidate) {
          validateFancyGroup(zip, groupName, groupList)
        }
        for (p in standaloneBitmaps) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
          validateStaticImage(read(p, IMAGE_LIMIT))
        }
      } else {
        val pool = Executors.newFixedThreadPool(workers) { r ->
          Thread(r, "KeiHomeValidateWorker").apply { isDaemon = true }
        }
        try {
          val futures = (0 until workers).map { workerIdx ->
            pool.submit(Callable {
              ZipFile(file).use { workerZip ->
                var gIdx = workerIdx
                while (gIdx < fancyGroupsToValidate.size) {
                  val (groupName, groupList) = fancyGroupsToValidate[gIdx]
                  validateFancyGroup(workerZip, groupName, groupList)
                  gIdx += workers
                }
                var bIdx = workerIdx
                while (bIdx < standaloneBitmaps.size) {
                  if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
                  validateStaticImage(readFrom(workerZip, standaloneBitmaps[bIdx], IMAGE_LIMIT))
                  bIdx += workers
                }
              }
            })
          }
          try {
            for (future in futures) {
              if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
              try {
                future.get()
              } catch (e: ExecutionException) {
                throw e.cause ?: e
              }
            }
          } catch (failure: Throwable) {
            futures.forEach { it.cancel(true) }
            throw failure
          }
        } finally {
          pool.shutdownNow()
        }
      }
      require(verifiedEntries.size == paths.size) { "Unverified local icon archive entry" }
      require(paths.any { it.endsWith(".png") || it.endsWith(".webp") }) { "No local icon artwork" }
    }
  }

  /** Thread-safe bounded exact-byte cache for validated authored XML manifests. */
  private class ValidatedXmlCache {
    private class Key(val bytes: ByteArray) {
      private val hash = bytes.contentHashCode()
      override fun equals(other: Any?) = other is Key && bytes.contentEquals(other.bytes)
      override fun hashCode() = hash
    }

    private val entries = LinkedHashMap<Key, Unit>(64, 0.75f, true)

    fun validate(bytes: ByteArray, checkXml: (ByteArray) -> Unit) {
      if (bytes.size > PAIR_XML_LIMIT) {
        checkXml(bytes)
        return
      }
      val key = Key(bytes)
      synchronized(entries) {
        if (entries.containsKey(key)) return
      }
      checkXml(bytes)
      synchronized(entries) {
        if (entries.size >= 64 && !entries.containsKey(key)) {
          entries.keys.firstOrNull()?.let(entries::remove)
        }
        entries[Key(bytes.copyOf())] = Unit
      }
    }
  }

  /** Per-validation cache of exact bytes, including non-matches; never caches artwork admission. */
  internal class PairTemplates(
    private val parser: (ByteArray) -> NativeMamlPair? = { bytes ->
      NativeMamlPair.parse(bytes) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
      }
    },
  ) {
    private class Key(val bytes: ByteArray) {
      override fun equals(other: Any?) = other is Key && bytes.contentEquals(other.bytes)
      override fun hashCode() = bytes.contentHashCode()
    }
    private data class Proof(val pair: NativeMamlPair?, val calendar: NativeMamlCalendarPair?)
    private val entries = linkedMapOf<Key, Proof>()

    fun parse(bytes: ByteArray): NativeMamlPair? = proof(bytes)?.pair
    fun calendar(bytes: ByteArray): NativeMamlCalendarPair? = proof(bytes)?.calendar

    private fun proof(bytes: ByteArray): Proof? {
      if (bytes.size > PAIR_XML_LIMIT) return null
      val key = Key(bytes)
      synchronized(entries) {
        entries[key]?.let { return it }
      }
      val pair = parser(bytes)
      val calendar = if (pair == null) NativeMamlCalendarPair.parse(bytes) {
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Local icon inspection interrupted")
      } else null
      val proof = Proof(pair, calendar)
      synchronized(entries) {
        if (entries.size == 32 && !entries.containsKey(key)) entries.remove(entries.keys.first())
        entries[Key(bytes.copyOf())] = proof
      }
      return proof
    }
  }

  private fun xml(bytes: ByteArray, transform: Boolean) {
    var root: String? = null
    val stringVariables = mutableSetOf<String>()
    val imageVariables = mutableSetOf<String>()
    BoundedPackXml.read(bytes, limits, start = { tag, attrs, depth ->
      if (depth == 1) root = tag
      require(tag in if (transform) transformTags else visualTags) { "Unsupported local icon element: $tag" }
      require(attrs.values.none {
        it.contains("://") || it.contains("content:", true) || it.contains("file:", true) ||
          it.contains('\\') || it.contains("..") || it.trimStart().startsWith('/')
      }) { "External local icon reference" }
      if (tag == "Config") {
        require(transform && depth == 2 && attrs.keys == setOf("name", "value")) {
          "Unsupported local transform configuration"
        }
        when (attrs["name"]) {
          "SupportLayerIcon", "UseDynamicIcon" ->
            require(attrs["value"] in setOf("true", "false"))
          "ConfigIconMask" -> maskPath(requireNotNull(attrs["value"]))
          else -> error("Unsupported local transform setting")
        }
      }
      if (tag == "Icon") require(attrs["useVariableUpdater"].let { it == null || it == "DateTime" }) {
        "Unsupported local icon updater"
      }
      if (tag == "BroadcastBinder") require(validClockBinding(attrs)) {
        "Unsupported local icon broadcast binding"
      }
      if (tag == "Var" || tag == "VariableCommand") {
        attrs["expression"]?.let(::expression)
        if (tag == "Var" && attrs["type"] == "string") {
          require(attrs.keys.all { it in setOf("name", "type", "expression") }) {
            "Unsupported local image variable attributes"
          }
          require(!attrs["expression"].isNullOrBlank()) { "Missing local image variable expression" }
          stringVariables += requireNotNull(attrs["name"])
        }
        if (tag == "VariableCommand") {
          require(attrs.keys.all { it in setOf("name", "expression", "delay") } &&
            !attrs["expression"].isNullOrBlank()) { "Unsupported local variable command" }
          attrs["delay"]?.let(::expression)
        }
      }
      if (tag == "Image" || tag == "DateTime") {
        attrs["src"]?.let { require(localPath.matches(it) && !it.startsWith('/')) { "Nonlocal image source" } }
        attrs["srcExp"]?.let {
          if (it.matches(Regex("@[A-Za-z_][A-Za-z0-9_]*"))) imageVariables += it.drop(1)
          else expression(it)
        }
      }
    })
    require(root == if (transform) "IconTransform" else "Icon") { "Unexpected local icon root" }
    require(stringVariables.containsAll(imageVariables)) { "Unverified computed image source" }
  }

  /** Bounded SVG geometry, including elliptical arcs, without arbitrary expressions or URIs. */
  private fun maskPath(value: String) {
    require(value.length in 1..4096)
    val token = Regex("[MLHVCSQTAZmlhvcsqtaz]|[-+]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][-+]?[0-9]+)?")
    val tokens = token.findAll(value).map { it.value }.toList()
    require(tokens.joinToString("") == value.filterNot { it.isWhitespace() || it == ',' })
    require(tokens.firstOrNull() in setOf("M", "m") && tokens.lastOrNull() in setOf("Z", "z"))
    val arity = mapOf('M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6,
      'S' to 4, 'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0)
    var index = 0
    var segments = 0
    while (index < tokens.size) {
      val command = tokens[index++].singleOrNull()?.uppercaseChar()
      val count = arity[command] ?: error("Invalid icon mask command")
      if (count == 0) continue
      var groups = 0
      while (index < tokens.size && tokens[index].first() !in "MLHVCSQTAZmlhvcsqtaz") {
        require(index + count <= tokens.size && ++segments <= 256)
        val params = DoubleArray(count) {
          val coordinate = tokens[index++].toDoubleOrNull()
          require(coordinate != null && coordinate.isFinite() && coordinate in -1000.0..1000.0)
          coordinate
        }
        if (command == 'A') {
          require(params[0] >= 0.0 && params[1] >= 0.0 &&
            (params[3] == 0.0 || params[3] == 1.0) && (params[4] == 0.0 || params[4] == 1.0))
        }
        groups++
      }
      require(groups > 0)
    }
  }

  private fun expression(value: String) {
    val arithmetic = quoted.replace(value) { match ->
      val path = match.groups[1]?.value ?: requireNotNull(match.groups[2]).value
      require(localPath.matches(path) && !path.startsWith('/') && !path.contains("..")) {
        "Nonlocal image expression literal"
      }
      "0"
    }
    require(arithmetic.matches(Regex("[\\sA-Za-z0-9_#.()+*/%<>=!&|?:,\\-]*"))) {
      "Unsupported local image expression"
    }
    require(Regex("\\b([A-Za-z_][A-Za-z0-9_]*)\\s*\\(").findAll(arithmetic)
      .all { it.groupValues[1] in pureFunctions }) { "Unsupported local expression function" }
  }

  internal fun validateStaticImage(bytes: ByteArray) {
    require(bytes.size.toLong() in 1..IMAGE_LIMIT) { "Local icon image size limit" }
    fun u(i: Int) = bytes[i].toInt() and 255
    fun le(i: Int, count: Int): Long = (0 until count).fold(0L) { v, n -> v or (u(i + n).toLong() shl (8 * n)) }
    fun be(i: Int): Long = (0..3).fold(0L) { v, n -> (v shl 8) or u(i + n).toLong() }
    fun dimensions(w: Long, h: Long) = require(w in 1..2048 && h in 1..2048) { "Local icon dimension limit" }
    if (bytes.size >= 2 && u(0) == 0xff && u(1) == 0xd8) {
      val size = bytes.inputStream().use {
        IconRasterHeader.read(it, bytes.size.toLong()) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException("Local JPEG inspection interrupted")
        }
      }
      dimensions(size.width.toLong(), size.height.toLong())
      jpeg(bytes)
      return
    }
    if (bytes.size >= 33 && bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10))) {
      var offset = 8
      var header = false
      var pixels = false
      while (offset <= bytes.size - 12) {
        val size = be(offset)
        require(size <= bytes.size - offset - 12L) { "Invalid local PNG chunk" }
        val end = offset + 8 + size.toInt()
        val type = String(bytes, offset + 4, 4, Charsets.US_ASCII)
        require(CRC32().apply { update(bytes, offset + 4, size.toInt() + 4) }.value == be(end)) { "Local PNG CRC mismatch" }
        require(header || type == "IHDR") { "Missing local PNG header" }
        when (type) {
          "IHDR" -> { require(!header && size == 13L); dimensions(be(offset + 8), be(offset + 12)); header = true }
          "IDAT" -> pixels = true
          // Decoders stop at IEND; opaque trailing bytes stay inside the existing entry-size budget.
          "IEND" -> { require(size == 0L && pixels); return }
          "acTL", "fcTL", "fdAT" -> error("Animated PNG is not an admitted local bitmap")
        }
        offset = end + 4
      }
      error("Missing local PNG end")
    }
    require(bytes.size >= 30 && String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
      String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP" && le(4, 4) == bytes.size - 8L) { "Unsupported local image encoding" }
    var offset = 12
    var canvas = false
    var pixels = false
    while (offset <= bytes.size - 8) {
      val type = String(bytes, offset, 4, Charsets.US_ASCII)
      val size = le(offset + 4, 4)
      require(size <= bytes.size - offset - 8L) { "Invalid local WebP chunk" }
      val data = offset + 8
      when (type) {
        "VP8X" -> { require(size == 10L && !canvas && u(data) and 2 == 0); dimensions(le(data + 4, 3) + 1, le(data + 7, 3) + 1); canvas = true }
        "VP8 " -> {
          require(size >= 10 && u(data + 3) == 0x9d && u(data + 4) == 1 && u(data + 5) == 0x2a)
          dimensions(le(data + 6, 2) and 0x3fff, le(data + 8, 2) and 0x3fff); pixels = true
        }
        "VP8L" -> { require(size >= 5 && u(data) == 0x2f); val bits = le(data + 1, 4); dimensions((bits and 0x3fff) + 1, ((bits shr 14) and 0x3fff) + 1); pixels = true }
        "ANIM", "ANMF" -> error("Animated WebP is not an admitted local bitmap")
        "ALPH", "ICCP", "EXIF", "XMP " -> Unit
        else -> error("Unsupported local WebP chunk")
      }
      offset = data + size.toInt() + (size.toInt() and 1)
    }
    require(offset == bytes.size && pixels) { "Incomplete local WebP" }
  }

  /** Validate the complete scan envelope, not JPEG entropy decoding or a header-only dimension probe. */
  private fun jpeg(bytes: ByteArray) {
    fun u(index: Int) = bytes[index].toInt() and 255
    fun be16(index: Int) = (u(index) shl 8) or u(index + 1)
    var offset = 2
    var markers = 0
    var frame = 0
    var components = emptySet<Int>()
    val scanned = mutableSetOf<Int>()
    var scans = 0
    var restartInterval = 0
    while (offset < bytes.size) {
      if (Thread.currentThread().isInterrupted) throw InterruptedException("Local JPEG inspection interrupted")
      require(++markers <= 4096 && u(offset++) == 0xff) { "Invalid local JPEG marker" }
      while (offset < bytes.size && u(offset) == 0xff) offset++
      require(offset < bytes.size) { "Truncated local JPEG marker" }
      val marker = u(offset++)
      if (marker == 0xd9) {
        require(offset == bytes.size && scans > 0 && scanned.containsAll(components)) { "Incomplete local JPEG" }
        return
      }
      require(offset <= bytes.size - 2) { "Truncated local JPEG segment" }
      val length = be16(offset)
      require(length >= 2 && length <= bytes.size - offset) { "Invalid local JPEG segment length" }
      val data = offset + 2
      val end = offset + length
      when (marker) {
        0xc0, 0xc1, 0xc2 -> {
          require(frame == 0 && length >= 8) { "Invalid local JPEG frame" }
          require(u(data) == 8 || (marker != 0xc0 && u(data) == 12)) { "Invalid local JPEG sample precision" }
          val count = u(data + 5)
          require(count > 0 && length == 8 + 3 * count) { "Invalid local JPEG frame components" }
          components = (0 until count).map { u(data + 6 + 3 * it) }.toSet()
          require(components.size == count)
          frame = marker
        }
        0xda -> {
          require(frame != 0 && length >= 6 && ++scans <= 4096) { "Invalid local JPEG scan" }
          val count = u(data)
          require(count in 1..components.size && length == 6 + 2 * count) { "Invalid local JPEG scan length" }
          val ids = mutableSetOf<Int>()
          repeat(count) {
            val id = u(data + 1 + 2 * it)
            val tables = u(data + 2 + 2 * it)
            require(id in components && ids.add(id) && tables shr 4 <= 3 && tables and 15 <= 3) {
              "Invalid local JPEG scan component"
            }
          }
          val first = u(end - 3)
          val last = u(end - 2)
          val refinement = u(end - 1)
          val high = refinement shr 4
          val low = refinement and 15
          if (frame == 0xc2) {
            require(first in 0..63 && last in first..63 && (first != 0 || last == 0) &&
              (first == 0 || count == 1) && high <= 13 && low <= 13 && (high == 0 || high == low + 1)) {
              "Invalid local progressive JPEG scan"
            }
          } else {
            require(first == 0 && last == 63 && refinement == 0) { "Invalid local sequential JPEG scan" }
          }
          if (first == 0 && high == 0) scanned += ids
          offset = end
          var entropy = false
          var nextRestart = 0
          while (offset < bytes.size) {
            if (offset and 0x3fff == 0 && Thread.currentThread().isInterrupted)
              throw InterruptedException("Local JPEG inspection interrupted")
            if (u(offset++) != 0xff) {
              entropy = true
              continue
            }
            val start = offset - 1
            while (offset < bytes.size && u(offset) == 0xff) offset++
            require(offset < bytes.size) { "Truncated local JPEG entropy marker" }
            when (val next = u(offset++)) {
              0 -> entropy = true // Stuffed FF data, not a segment delimiter.
              in 0xd0..0xd7 -> {
                require(restartInterval > 0 && next == 0xd0 + nextRestart) { "Invalid local JPEG restart" }
                nextRestart = (nextRestart + 1) and 7
              }
              else -> {
                offset = start
                break
              }
            }
          }
          require(entropy && offset < bytes.size) { "Missing local JPEG scan data or end" }
          continue
        }
        0xdd -> {
          require(length == 4) { "Invalid local JPEG restart interval" }
          restartInterval = be16(data)
        }
        0xc4, 0xdb -> require(length > 2) { "Empty local JPEG table" }
        in 0xe0..0xef, 0xfe -> Unit
        else -> error("Unsupported local JPEG marker")
      }
      offset = end
    }
    error("Missing local JPEG end")
  }
}
