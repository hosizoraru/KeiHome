package os.kei.hyper.home.status

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import os.kei.hyper.home.iconpack.IconPackLimits

/** Provider-side metadata checks only; payload CRC and decoding belong to the worker/readers. */
internal class CurrentIconSnapshotCache(
  private val directory: File,
  private val limits: IconPackLimits = IconPackLimits(),
) {
  fun file(key: String): File {
    require(KEY.matches(key))
    return File(directory, "$key.zip")
  }

  fun exists(key: String): Boolean = synchronized(lock) {
    val archive = file(key)
    val readyMarker = marker(key)
    if (!readyMarker.isFile || !archive.isFile) return@synchronized false
    val stamp = stamp(archive, readyMarker)
    if (stamp != null && stamp == verified) return@synchronized true
    if (!validArchive(archive)) return@synchronized false
    val confirmed = stamp(archive, readyMarker)
    if (stamp != null && stamp == confirmed) verified = confirmed
    true
  }

  /** Fast reader check that confirms the snapshot is currently marked ready before opening it. */
  fun readyFile(key: String): File? = synchronized(lock) {
    val archive = file(key)
    if (marker(key).isFile && archive.isFile) archive else null
  }

  fun <T> openWriter(key: String, open: (File) -> T): T = synchronized(lock) {
    val archive = file(key)
    forget(archive)
    remove(marker(key))
    open(archive)
  }

  fun ready(key: String): Boolean = synchronized(lock) {
    val archive = file(key)
    val readyMarker = marker(key)
    val temporary = File(directory, "$key.ready.tmp")
    try {
      forget(archive)
      remove(readyMarker)
      val before = archiveAttributes(archive)
      if (!validArchive(archive)) return@synchronized false
      cleanup(key)
      temporary.writeText("ready")
      if (!temporary.renameTo(readyMarker)) throw IOException("Could not publish snapshot marker")
      val after = archiveAttributes(archive)
      if (before != null && before == after) {
        verified = stamp(archive, readyMarker)
      }
      true
    } catch (_: Exception) {
      false
    } finally {
      temporary.delete()
    }
  }

  private data class ArchiveAttrs(val fileKey: Any?, val size: Long, val modified: Instant)
  private data class Stamp(
    val archive: File,
    val archiveAttrs: ArchiveAttrs,
    val markerModified: Instant,
    val limits: IconPackLimits,
  )

  private fun archiveAttributes(file: File): ArchiveAttrs? = try {
    val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java)
    if (!attrs.isRegularFile) null
    else ArchiveAttrs(attrs.fileKey(), attrs.size(), attrs.lastModifiedTime().toInstant())
  } catch (_: Exception) {
    null
  }

  private fun stamp(archive: File, readyMarker: File): Stamp? {
    val archiveAttrs = archiveAttributes(archive) ?: return null
    val markerAttrs = archiveAttributes(readyMarker) ?: return null
    return Stamp(archive, archiveAttrs, markerAttrs.modified, limits)
  }

  private fun forget(archive: File) {
    if (verified?.archive == archive) verified = null
  }

  private fun marker(key: String): File {
    file(key) // Validate before constructing any related path.
    return File(directory, "$key.ready")
  }

  private fun validArchive(file: File): Boolean = try {
    val inputBytes = file.length()
    if (!file.isFile || inputBytes !in 1..limits.maxInputBytes) false
    else ZipFile(file).use { zip ->
      require(zip.size() <= limits.maxEntries)
      val names = HashSet<String>()
      val files = HashSet<String>()
      var expanded = 0L
      for (entry in zip.entries()) {
        val path = entry.name
        // Same lexical path policy as IconPackArchive; no entry paths are extracted.
        require(path.isNotEmpty() && path.length <= 1024 && !path.startsWith('/') &&
          '\\' !in path && ':' !in path && path.none { it.isISOControl() })
        val name = path.removeSuffix("/")
        val parts = name.split('/')
        require(parts.size <= 12 && parts.none { it.isEmpty() || it == "." || it == ".." })
        require(names.add(name))
        if (!entry.isDirectory) files += name
        require(entry.method == ZipEntry.STORED || entry.method == ZipEntry.DEFLATED)
        require(entry.size in 0..limits.maxEntryBytes &&
          entry.compressedSize in 0..inputBytes && entry.crc in 0..0xffffffffL &&
          entry.size <= maxOf(1L, entry.compressedSize) * limits.maxCompressionRatio &&
          entry.size <= limits.maxExpandedBytes - expanded &&
          (!entry.isDirectory || entry.size == 0L))
        expanded += entry.size
      }
      for (name in names) {
        var slash = name.indexOf('/')
        while (slash >= 0) {
          require(name.substring(0, slash) !in files)
          slash = name.indexOf('/', slash + 1)
        }
      }
      true
    }
  } catch (_: Exception) {
    false
  }

  private fun cleanup(current: String) {
    val contents = directory.listFiles() ?: throw IOException("Could not list snapshot cache")
    val previous = contents.filter { it.name.endsWith(".ready") &&
      KEY.matches(it.name.removeSuffix(".ready")) && it.name != "$current.ready" }
      .sortedByDescending { it.lastModified() }
      .firstOrNull { it.isFile && validArchive(file(it.name.removeSuffix(".ready"))) }
      ?.name?.removeSuffix(".ready")
    for (file in contents) {
      val key = when {
        file.name.endsWith(".zip") -> file.name.removeSuffix(".zip")
        file.name.endsWith(".ready") -> file.name.removeSuffix(".ready")
        file.name.endsWith(".ready.tmp") -> file.name.removeSuffix(".ready.tmp")
        else -> continue
      }
      if (KEY.matches(key) && key != current && key != previous) remove(file)
    }
  }

  private fun remove(file: File) {
    if (file.exists() && !file.delete()) throw IOException("Could not invalidate snapshot file")
  }

  companion object {
    internal val KEY = Regex("[a-f0-9]{64}")
    // Provider calls may arrive on different binder threads and create separate helper instances.
    private var verified: Stamp? = null
    private val lock = Any()
  }
}
