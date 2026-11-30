package os.kei.hyper.home.xposed

import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import os.kei.hyper.home.iconpack.IconBuildInventory
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.nativeFallbackProtectedNames

/**
 * Filters requested installed-app entries from Themes' verified primary archive into a temporary
 * `theme_data_file` ZIP in [ThemeAppearanceVariants.STAGING_DIR] (outside `/data/system/theme/`,
 * which `miui.drm.ThemeReceiver` scans), avoiding SELinux `fuse` FD denials in `system_server`.
 */
internal object AppearancePreviewExporter {
  fun export(
    active: File,
    primaryFile: File,
    selectionNames: Set<String>,
    matchMetadata: (active: File, staged: File) -> Unit,
    stagingDir: File = File(ThemeAppearanceVariants.STAGING_DIR),
  ): String {
    val limits = IconPackLimits()
    require(primaryFile.length() in 1..limits.maxInputBytes)
    val selection = CurrentIconSnapshotSelection(selectionNames)
    val staged = File(stagingDir, "${ThemeAppearanceVariants.STAGED_PREFIX}preview-${UUID.randomUUID()}.tmp")
    val written = hashSetOf<String>()
    val budget = CurrentIconSnapshotBudget(limits) {
      if (Thread.currentThread().isInterrupted) throw InterruptedException()
    }
    var keep = false
    try {
      staged.outputStream().use { stream ->
        ZipOutputStream(budget.boundedOutput(stream)).use { output ->
          fun writeEntry(name: String, size: Long, open: () -> InputStream) {
            IconPackArchive.validatePath(name)
            if (!written.add(name)) return
            output.putNextEntry(ZipEntry(name))
            open().use { budget.copy(it, output, size) }
            output.closeEntry()
          }
          ZipFile(primaryFile).use { zip ->
            require(zip.size() <= limits.maxEntries)
            val originalNames = nativeFallbackProtectedNames(zip.entries().asSequence().map {
              if (Thread.currentThread().isInterrupted) throw InterruptedException()
              IconPackArchive.validatePath(it.name)
              it.name
            })
            zip.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
              if (Thread.currentThread().isInterrupted) throw InterruptedException()
              if (entry.name == IconBuildInventory.NAMES_PATH) return@forEach
              if (!selection.includes(entry.name)) return@forEach
              require(entry.size in 0..limits.maxEntryBytes && entry.compressedSize >= 0 &&
                entry.size <= maxOf(1L, entry.compressedSize) * limits.maxCompressionRatio)
              val crc = CRC32()
              writeEntry(entry.name, entry.size) { CheckedInputStream(zip.getInputStream(entry), crc) }
              require(crc.value == entry.crc) { "Primary preview source CRC mismatch" }
            }
            val encoded = IconBuildInventory.encodeNames(originalNames)
            writeEntry(IconBuildInventory.NAMES_PATH, encoded.size.toLong()) { encoded.inputStream() }
          }
        }
      }
      matchMetadata(active, staged)
      keep = true
      return staged.path
    } finally {
      if (!keep) Files.deleteIfExists(staged.toPath())
    }
  }
}
