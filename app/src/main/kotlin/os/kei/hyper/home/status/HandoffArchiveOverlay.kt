package os.kei.hyper.home.status

import java.util.Collections
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.SpoolIconEntries

/**
 * In-memory + spooled + raw-aliased virtual overlay over an immutable base icons ZIP so export
 * mutations, stamping, masking, generic Monet, extra icons, and custom overrides compose in one
 * virtual layer and flush in a single RawIconArchive pass.
 * Maintains strict disjointness across [excluded], [rawAliases], [inMemory], and [spooled],
 * plus an incrementally maintained O(1) live path set.
 */
internal class HandoffArchiveOverlay(
  private val base: ZipFile,
  val spooled: SpoolIconEntries,
) {
  val excluded = hashSetOf<String>()
  val rawAliases = linkedMapOf<String, String>()
  val inMemory = linkedMapOf<String, ByteArray>()
  private val basePaths: Set<String> = base.entries().asSequence()
    .filterNot { it.isDirectory }
    .map { it.name }
    .toCollection(linkedSetOf())
  private val livePaths: LinkedHashSet<String> = LinkedHashSet(basePaths)
  private val readOnlyPaths: Set<String> = Collections.unmodifiableSet(livePaths)

  /** Live O(1) view of current archive paths. Snapshot with `.toList()` before mutating while iterating. */
  fun paths(): Set<String> = readOnlyPaths

  fun contains(path: String): Boolean = path in livePaths

  fun hasBaseEntry(path: String): Boolean = path in basePaths

  val hasChanges: Boolean
    get() = excluded.isNotEmpty() || rawAliases.isNotEmpty() || inMemory.isNotEmpty() || !spooled.isEmpty

  fun entrySize(path: String): Long? {
    if (path !in livePaths) return null
    inMemory[path]?.let { return it.size.toLong() }
    spooled.sizeOf(path)?.let { return it }
    val baseName = rawAliases[path] ?: path
    val entry = base.getEntry(baseName) ?: return null
    return if (entry.isDirectory) null else entry.size
  }

  fun read(path: String, maxBytes: Int, check: () -> Unit = {}): ByteArray? {
    check()
    if (path !in livePaths) return null
    inMemory[path]?.let { return it.takeIf { bytes -> bytes.size <= maxBytes } }
    val spooledSize = spooled.sizeOf(path)
    if (spooledSize != null) {
      if (spooledSize > maxBytes) return null
      return spooled.read(path)
    }
    val baseName = rawAliases[path] ?: path
    val entry = base.getEntry(baseName) ?: return null
    if (entry.isDirectory || entry.size !in 0..maxBytes.toLong()) return null
    return base.getInputStream(entry).use { it.readNBytes(maxBytes + 1) }
      .takeIf { it.size <= maxBytes && it.size.toLong() == entry.size }
  }

  fun putInMemory(path: String, bytes: ByteArray) {
    excluded.remove(path)
    rawAliases.remove(path)
    spooled.remove(path)
    inMemory[path] = bytes
    livePaths.add(path)
  }

  fun putAllInMemory(entries: Map<String, ByteArray>) {
    entries.forEach { (path, bytes) -> putInMemory(path, bytes) }
  }

  fun putSpooled(entries: Map<String, ByteArray>, check: () -> Unit) {
    if (entries.isEmpty()) return
    entries.keys.forEach { path ->
      excluded.remove(path)
      rawAliases.remove(path)
      inMemory.remove(path)
    }
    spooled.putAll(entries, check)
    livePaths.addAll(entries.keys)
  }

  /**
   * Alias [destPath] to an existing base entry [sourcePath] without reading or duplicating bytes.
   * If [sourcePath] itself was modified in-memory or spooled, falls back to reading its current bytes.
   */
  fun putAlias(destPath: String, sourcePath: String, maxBytes: Int, check: () -> Unit = {}): Boolean {
    check()
    if (destPath == sourcePath || sourcePath !in livePaths) return false
    inMemory[sourcePath]?.let { bytes ->
      if (bytes.size > maxBytes) return false
      putInMemory(destPath, bytes)
      return true
    }
    val spooledSize = spooled.sizeOf(sourcePath)
    if (spooledSize != null) {
      if (spooledSize > maxBytes) return false
      putSpooled(mapOf(destPath to spooled.read(sourcePath)), check)
      return true
    }
    val resolvedBase = rawAliases[sourcePath] ?: sourcePath
    if (resolvedBase !in basePaths) return false
    excluded.remove(destPath)
    inMemory.remove(destPath)
    spooled.remove(destPath)
    rawAliases[destPath] = resolvedBase
    livePaths.add(destPath)
    return true
  }

  fun exclude(path: String) {
    if (path in basePaths) excluded.add(path) else excluded.remove(path)
    rawAliases.remove(path)
    inMemory.remove(path)
    spooled.remove(path)
    livePaths.remove(path)
  }

  fun excludeAll(paths: Collection<String>) {
    paths.forEach(::exclude)
  }

  /**
   * Exclude replaced paths that were not rewritten by the replacing stage itself
   * (including earlier in-memory additions such as foreign aliases).
   */
  fun excludeReplaced(replaced: Collection<String>, written: Set<String>) {
    for (path in replaced) {
      if (path !in written) exclude(path)
    }
  }
}
