package os.kei.hyper.home.iconpack

import java.io.IOException
import java.text.Normalizer
import java.util.TreeMap
import java.util.TreeSet
import os.kei.hyper.home.status.HandoffArchiveOverlay

/**
 * Adds exact same-directory ZIP aliases for non-ASCII MAML asset lookups that would otherwise
 * fall back to `librust_maml_sdk.so`'s locked O(N) central-directory scan.
 *
 * Strictly repairs within the manifest's existing directory so `LocalLayerIconValidator` and
 * `GeneratedNativeIconValidator` directory/companion contracts are never broken.
 */
internal object MamlNonAsciiPathVerifier {
  private const val MANIFEST = "manifest.xml"
  private const val MAX_UNRESOLVED = 64
  private val manifestPath = Regex(
    """(?:nightmode/)?(?:fancy_icons/[^/]+|layer_animating_icons/[^/]+/[0-9]+/fancy|animating_icons/[^/]+/fancy)/manifest\.xml""",
  )
  private val layerImagePath = Regex("""[A-Za-z0-9_-]+(?:/[A-Za-z0-9_-]+)*\.(?:png|webp)""")
  private val layerLottiePath = Regex("""[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}\.json""")
  private val stringLiteral = Regex("""'[^']*'|"[^"]*"""")

  private enum class RootKind { FANCY, LAYER, ANIMATING }
  private data class AssetRef(val relative: String, val lottie: Boolean = false)

  data class Result(val aliased: Map<String, String>, val unresolved: Set<String>) {
    val aliasedCount: Int get() = aliased.size
  }

  fun verifyAndRepair(
    overlay: HandoffArchiveOverlay,
    maxEntryBytes: Int,
    limits: IconPackLimits = IconPackLimits(),
    check: () -> Unit = {},
  ): Result {
    check()
    val paths = overlay.paths()
    val manifests = paths.filter { it.endsWith("/$MANIFEST") && manifestPath.matches(it) }
    val aliased = linkedMapOf<String, String>()
    val unresolved = linkedSetOf<String>()
    val sortedPaths by lazy {
      TreeSet<String>().apply {
        for (path in paths) {
          check()
          add(path)
        }
      }
    }
    var remainingExpandedBytes: Long? = null

    fun recordUnresolved(path: String) {
      if (unresolved.size < MAX_UNRESOLVED) unresolved += path
    }

    fun addAlias(dest: String, source: String): Boolean {
      if (dest in paths || paths.size >= limits.maxEntries || !dest.isSafeArchiveFile()) return false
      val directory = "$dest/"
      if (sortedPaths.ceiling(directory)?.startsWith(directory) == true) return false
      var slash = dest.indexOf('/')
      while (slash >= 0) {
        if (dest.substring(0, slash) in paths) return false
        slash = dest.indexOf('/', slash + 1)
      }
      val size = overlay.entrySize(source) ?: return false
      if (size !in 0..minOf(maxEntryBytes.toLong(), limits.maxEntryBytes)) return false
      val remaining = remainingExpandedBytes ?: expandedHeadroom(overlay, limits, check)
        .also { remainingExpandedBytes = it }
      if (size > remaining) return false
      try {
        if (!overlay.putAlias(dest, source, maxEntryBytes, check)) return false
      } catch (_: IOException) {
        overlay.exclude(dest)
        return false
      }
      remainingExpandedBytes = remaining - size
      sortedPaths.add(dest)
      aliased[dest] = source
      return true
    }

    val maxXmlBytes = minOf(limits.maxXmlBytes.toLong(), limits.maxEntryBytes).toInt()
    for (manifest in manifests) {
      val baseDir = manifest.removeSuffix(MANIFEST)
      val bytes = try {
        overlay.read(manifest, maxXmlBytes, check)
      } catch (_: IOException) {
        null
      }
      if (baseDir.isAscii() && (bytes == null || bytes.all { it >= 0 })) continue

      val refs = bytes?.let { references(it, limits, check) }.orEmpty()
      if (refs.isEmpty()) continue
      val kind = rootKind(baseDir)

      // Snapshot original same-directory asset siblings before aliasing so repairs never mask ambiguity.
      val siblings = sortedPaths.tailSet(baseDir).asSequence()
        .takeWhile { it.startsWith(baseDir) }
        .filter { it !in aliased && it != manifest && it.isAsset() }
        .toList()
      val exactNfc by lazy {
        siblings.groupBy { path ->
          check()
          path.nfc()
        }
      }
      val insensitiveNfc by lazy {
        TreeMap<String, MutableList<String>>(String.CASE_INSENSITIVE_ORDER).apply {
          for ((canonical, candidates) in exactNfc) {
            check()
            getOrPut(canonical) { mutableListOf() }.addAll(candidates)
          }
        }
      }
      for (ref in refs) {
        check()
        val full = baseDir + ref.relative
        if (full.isAscii() || full in paths) continue
        if (!isValidatorSafeAlias(kind, ref) || !full.isSafeArchiveFile()) {
          recordUnresolved(full)
          continue
        }
        val canonical = full.nfc()
        val exact = exactNfc[canonical]
        val source = when {
          exact != null -> exact.singleOrNull()
          else -> insensitiveNfc[canonical]?.singleOrNull()
        }
        if (source == null || !addAlias(full, source)) {
          recordUnresolved(full)
        }
      }
    }
    return Result(aliased, unresolved)
  }

  private fun rootKind(baseDir: String): RootKind {
    val stripped = baseDir.removePrefix("nightmode/")
    return when {
      stripped.startsWith("layer_animating_icons/") -> RootKind.LAYER
      stripped.startsWith("animating_icons/") -> RootKind.ANIMATING
      else -> RootKind.FANCY
    }
  }

  private fun isValidatorSafeAlias(kind: RootKind, ref: AssetRef): Boolean = when (kind) {
    RootKind.FANCY -> ref.relative.isImageAsset()
    RootKind.LAYER -> if (ref.lottie) layerLottiePath.matches(ref.relative) else layerImagePath.matches(ref.relative)
    RootKind.ANIMATING -> ref.relative.isAsset()
  }

  private fun references(bytes: ByteArray, limits: IconPackLimits, check: () -> Unit): Set<AssetRef> {
    val refs = linkedSetOf<AssetRef>()
    fun addLiterals(expression: String) {
      for (match in stringLiteral.findAll(expression)) {
        val path = match.value.substring(1, match.value.length - 1)
        if (path.isAsset() && !path.startsWith('/') && ".." !in path && '\\' !in path && "://" !in path) {
          refs += AssetRef(path, lottie = false)
        }
      }
    }
    try {
      BoundedPackXml.read(bytes, limits, check, start = { name, attrs, _ ->
        val image = name == "Image" || name == "DateTime"
        val indexed = image && "srcid" in attrs
        if (image && !indexed) {
          attrs["src"]?.takeIf { it.isNotEmpty() }?.let { refs += AssetRef(it, lottie = false) }
        } else if (name == "Lottie") {
          attrs["src"]?.takeIf { it.isNotEmpty() }?.let { refs += AssetRef(it, lottie = true) }
        }
        if (!indexed) attrs["srcExp"]?.let(::addLiterals)
        if (name == "Var" && attrs["type"] == "string") attrs["expression"]?.let(::addLiterals)
      })
    } catch (_: IconPackException) {
      // A partial parse cannot establish which references belong to a recognized program.
      return emptySet()
    }
    return refs
  }

  private fun expandedHeadroom(overlay: HandoffArchiveOverlay, limits: IconPackLimits, check: () -> Unit): Long {
    var remaining = limits.maxExpandedBytes
    for (path in overlay.paths()) {
      check()
      val size = overlay.entrySize(path) ?: return 0
      if (size !in 0..remaining) return 0
      remaining -= size
    }
    return remaining
  }

  private fun String.isSafeArchiveFile(): Boolean = try {
    IconPackArchive.validatePath(this)
    !endsWith('/')
  } catch (_: IconPackException) {
    false
  }

  private fun String.isImageAsset() = endsWith(".png") || endsWith(".webp")
  private fun String.isAsset() = isImageAsset() || endsWith(".json")
  private fun String.isAscii() = all { it <= '\u007f' }
  private fun String.nfc() = Normalizer.normalize(this, Normalizer.Form.NFC)
}
