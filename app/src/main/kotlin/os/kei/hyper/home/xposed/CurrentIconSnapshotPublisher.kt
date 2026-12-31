package os.kei.hyper.home.xposed

import android.content.Context
import android.content.pm.LauncherApps
import android.os.UserHandle
import android.util.Log
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import os.kei.hyper.home.status.CurrentIconSnapshot
import os.kei.hyper.home.status.RuntimeStatusInbox
import os.kei.hyper.home.status.SystemIconThemeReport
import os.kei.hyper.home.iconpack.CustomIconResources
import os.kei.hyper.home.iconpack.IconBuildInventory
import os.kei.hyper.home.iconpack.IconGenerationManifest
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.nativeLauncherIconNames
import os.kei.hyper.home.iconpack.nativeFallbackProtectedNames

/** Worker-only copy; neither a launcher hook nor the UI reads protected theme files. */
internal object CurrentIconSnapshotPublisher {
  fun archive(output: java.io.OutputStream) = ZipOutputStream(output).apply {
    setLevel(java.util.zip.Deflater.NO_COMPRESSION)
  }

  fun publish(
    context: Context,
    report: SystemIconThemeReport,
    current: () -> Boolean,
    userId: Int = 0,
    validate: () -> Boolean = current,
    exportPrimary: ((Set<String>) -> File?)? = null,
  ): String? { return try {
    val path = report.archivePath ?: return null
    require(path in setOf("/data/system/theme/icons", "/system/media/theme/default/icons"))
    val limits = IconPackLimits()
    require(File(path).isFile && File(path).length() in 1..limits.maxInputBytes)
    val checkCurrent = { check(current()) }
    checkCurrent()
    val user = UserHandle.getUserHandleForUid(Math.multiplyExact(userId, 100_000))
    val apps = context.getSystemService(LauncherApps::class.java).getActivityList(null, user)
    checkCurrent()
    val names = apps.flatMap {
      nativeLauncherIconNames(IconPackComponent(it.componentName.packageName, it.componentName.className))
    }.toSet()
    if (names.isEmpty()) return null
    val selection = CurrentIconSnapshotSelection(names)
    val key = MessageDigest.getInstance("SHA-256").digest(
      (report.revision + ":browser-v6-installed:$userId:" + selection.cacheIdentity()).toByteArray())
      .joinToString("") { "%02x".format(it) }
    if (context.contentResolver.call(RuntimeStatusInbox.AUTHORITY, "preview_exists", key, null)
        ?.getBoolean("accepted") == true) {
      checkCurrent()
      return key
    }
    val stagedPrimary = if (exportPrimary != null) exportPrimary(names) ?: return null else null
    val sourceFile = stagedPrimary ?: File(path)
    val written = hashSetOf<String>()
    val nativeArt = hashSetOf<String>()
    var preservedResources: os.kei.hyper.home.iconpack.PreservedIconResources? = null
    val budget = CurrentIconSnapshotBudget(limits, checkCurrent)
    try {
      check(validate())
      require(sourceFile.isFile && sourceFile.length() in 1..limits.maxInputBytes)
      context.contentResolver.openOutputStream(CurrentIconSnapshot.uri(key), "w")!!.use { stream ->
        archive(budget.boundedOutput(stream)).use { output ->
          fun recordOwner(entryName: String) {
            CustomIconResources.owner(entryName)?.let { nativeArt += "$it.png" }
          }
          fun write(name: String, size: Long, open: () -> InputStream) {
            checkCurrent()
            IconPackArchive.validatePath(name)
            if (!written.add(name)) return
            output.putNextEntry(ZipEntry(name))
            open().use { budget.copy(it, output, size) }
            output.closeEntry()
          }
          ZipFile(sourceFile).use { zip ->
            require(zip.size() <= limits.maxEntries)
            val hasPrecomputedNames = stagedPrimary != null && zip.getEntry(IconBuildInventory.NAMES_PATH) != null
            val originalNames = if (hasPrecomputedNames) null else nativeFallbackProtectedNames(
              zip.entries().asSequence().filterNot { it.isDirectory }.map {
                checkCurrent()
                IconPackArchive.validatePath(it.name)
                it.name
              })
            zip.entries().asSequence().filterNot { it.isDirectory }.forEach { entry ->
              checkCurrent()
              if (entry.name == IconBuildInventory.NAMES_PATH && !hasPrecomputedNames) return@forEach
              if (!hasPrecomputedNames && !selection.includes(entry.name)) return@forEach
              require(entry.size in 0..limits.maxEntryBytes && entry.compressedSize >= 0 &&
                entry.size <= maxOf(1L, entry.compressedSize) * limits.maxCompressionRatio)
              recordOwner(entry.name)
              val crc = CRC32()
              if (entry.name == IconGenerationManifest.PATH && entry.size in 1..IconGenerationManifest.MAX_BYTES) {
                val bytes = CheckedInputStream(zip.getInputStream(entry), crc).use {
                  it.readNBytes(IconGenerationManifest.MAX_BYTES + 1)
                }
                require(bytes.size.toLong() == entry.size && crc.value == entry.crc) {
                  "Snapshot source CRC mismatch"
                }
                preservedResources = runCatching {
                  val manifest = IconGenerationManifest.decode(bytes)
                  os.kei.hyper.home.iconpack.PreservedIconResources(
                    manifest.preservedIconPackages,
                    manifest.activeLauncherTargets.mapNotNull(os.kei.hyper.home.iconpack.IconPackComponent::parse),
                  )
                }.getOrNull()
                write(entry.name, entry.size) { ByteArrayInputStream(bytes) }
              } else {
                write(entry.name, entry.size) { CheckedInputStream(zip.getInputStream(entry), crc) }
                require(crc.value == entry.crc) { "Snapshot source CRC mismatch" }
              }
            }
            if (originalNames != null) {
              val encodedNames = IconBuildInventory.encodeNames(originalNames)
              write(IconBuildInventory.NAMES_PATH, encodedNames.size.toLong()) { encodedNames.inputStream() }
            }
          }
          val mod = File("/system/media/theme/miui_mod_icons")
          val root = mod.canonicalFile
          // Active artwork wins across densities; stock mod resources are only a fallback
          // and must never override packages explicitly preserved as original icons.
          mod.walkTopDown().onEnter {
            checkCurrent()
            it.canonicalFile == root || it.canonicalPath.startsWith(root.path + File.separator)
          }.filter {
            checkCurrent()
            it.isFile && it.extension == "png" && it.name !in nativeArt &&
              preservedResources?.containsName(it.nameWithoutExtension) != true &&
              selection.includes("res/drawable-xxhdpi/${it.name}")
          }.forEach { file ->
            require(file.canonicalPath.startsWith(root.path + File.separator))
            write("res/drawable-xxhdpi/${file.name}", file.length()) { file.inputStream() }
          }
        }
      }
    } finally {
      if (stagedPrimary != null) {
        try { stagedPrimary.delete() } catch (_: Exception) {}
      }
    }
    checkCurrent()
    check(validate())
    val publishedReady = context.contentResolver.call(RuntimeStatusInbox.AUTHORITY, "preview_ready", key, null)
      ?.getBoolean("accepted") == true
    if (publishedReady) key else null
  } catch (failure: Exception) {
    Log.w("KeiHomeSnapshot", "Snapshot publish unavailable", failure)
    null
  }
  }
}
