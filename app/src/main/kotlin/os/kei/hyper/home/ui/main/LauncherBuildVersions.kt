package os.kei.hyper.home.ui.main

import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

internal data class RustCrateVersion(
  val name: String,
  val version: String,
)

internal data class NativeRustLibraryInfo(
  val library: String,
  val crates: List<RustCrateVersion>,
)

internal data class SystemRuntimeVersions(
  val flutterEngine: String? = null,
  val dartSdk: String? = null,
) {
  companion object {
    private val defaultFlutterLibraryPaths = listOf(
      "/system_ext/lib64/libhyper_os_flutter.so",
      "/system/lib64/libhyper_os_flutter.so",
    )
    private val flutterRegex = Regex("""(?:^|\u0000)([0-9]+\.[0-9]+\.[0-9]+-mi-[0-9A-Za-z._-]{1,40})\u0000""")
    private val dartRegex = Regex(
      """(?:^|\u0000)([0-9]+\.[0-9]+\.[0-9]+(?:-[0-9A-Za-z._-]+)?) \((?:stable|beta|dev)\) \([^)\u0000]{1,64}\) on "android_[a-z0-9_]+"""",
    )

    fun read(paths: List<String> = defaultFlutterLibraryPaths): SystemRuntimeVersions {
      for (path in paths) {
        val file = File(path)
        if (!file.isFile || !file.canRead()) continue
        val parsed = readFlutterLibrary(file)
        if (parsed.flutterEngine != null || parsed.dartSdk != null) return parsed
      }
      return SystemRuntimeVersions()
    }

    internal fun readFlutterLibrary(file: File): SystemRuntimeVersions = runCatching {
      var flutter: String? = null
      var dart: String? = null
      ElfRodataScanner.scanFile(file, maxSectionBytes = 12 * 1024 * 1024) { chunk ->
        if (flutter == null) {
          flutter = flutterRegex.find(chunk)?.groupValues?.getOrNull(1)
        }
        if (dart == null) {
          dart = dartRegex.find(chunk)?.groupValues?.getOrNull(1)
        }
        flutter == null || dart == null
      }
      SystemRuntimeVersions(flutterEngine = flutter, dartSdk = dart)
    }.getOrDefault(SystemRuntimeVersions())
  }
}

internal data class LauncherBuildVersions(
  val flutter: String? = null,
  val hyperTheme: String? = null,
  val hyperOs: String? = null,
  val rustMamlSdk: String? = null,
  val launcherRevision: String? = null,
  val uiRevision: String? = null,
  val vcsRevision: String? = null,
  val flutterRustBridge: String? = null,
  val hyperOsRustSdk: String? = null,
  val hyperOsRustSdkCount: Int = 0,
  val engineRustSdk: String? = null,
  val engineRustSdkCount: Int = 0,
  val widgetRustSdk: String? = null,
  val widgetRustSdkCount: Int = 0,
  val resourcesRustSdk: String? = null,
  val nativeRustLibraries: List<NativeRustLibraryInfo> = emptyList(),
) {
  val hasRustSdkInfo: Boolean
    get() = hyperOsRustSdk != null || engineRustSdk != null || widgetRustSdk != null ||
      resourcesRustSdk != null || flutterRustBridge != null || nativeRustLibraries.isNotEmpty()

  val hasFlutterStackInfo: Boolean
    get() = flutter != null || hyperOs != null || hyperTheme != null || rustMamlSdk != null

  companion object {
    private val version = Regex("[0-9][A-Za-z0-9.+_-]{0,79}")
    private val packages = setOf("hyper_theme", "hyperos", "rust_maml_sdk", "flutter_rust_bridge")
    private val nativeLibraries = listOf(
      "lib/arm64-v8a/libapp_launcher.so" to "libapp_launcher.so",
      "lib/arm64-v8a/libnative_widget_sdk.so" to "libnative_widget_sdk.so",
      "lib/arm64-v8a/libresources_frb.so" to "libresources_frb.so",
    )
    private val cargoCrateRegex = Regex(
      """cargo/registry/src/(?:artifactory|pkgs)\.d\.xiaomi\.net-[0-9a-f]+/(hyper_os_[a-z0-9_]+|engine_[a-z0-9_]+|hyper_theme|mi_wallpaper_manager|wallpaper_manager|binder|binder_tokio|abi_stable|flutter_rust_bridge)-([0-9][A-Za-z0-9._-]{0,40})/""",
    )
    private val publicFrbRegex = Regex(
      """cargo/registry/src/[^/\u0000]+/(flutter_rust_bridge)-([0-9][A-Za-z0-9._-]{0,30})/""",
    )

    fun read(path: String): LauncherBuildVersions = runCatching {
      ZipFile(path).use { zip ->
        val flutter = zip.asset("flutter-version.txt", 128)?.trim()?.takeIf(version::matches)
        val locked = zip.asset("pubspec.lock.txt", 256 * 1024)?.let(::parseLock).orEmpty()
        val info = zip.asset("build_info.txt", 4096)?.lines().orEmpty()
        fun revision(component: String): String? {
          val prefix = "$component current commit hash: "
          return info.singleOrNull { it.startsWith(prefix) }?.removePrefix(prefix)?.trim()
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{40}")) }?.take(8)
        }
        val nativeInfos = mutableListOf<NativeRustLibraryInfo>()
        var detectedFrb: String? = null
        for ((entryPath, displayName) in nativeLibraries) {
          val entry = zip.getEntry(entryPath) ?: continue
          val crates = scanNativeLibraryCrates(zip, entry)
          if (crates.isNotEmpty()) {
            if (detectedFrb == null) {
              detectedFrb = crates.firstOrNull { it.name == "flutter_rust_bridge" }?.version
            }
            nativeInfos += NativeRustLibraryInfo(displayName, crates)
          }
        }
        val appLauncherCrates = nativeInfos.firstOrNull { it.library == "libapp_launcher.so" }?.crates.orEmpty()
        val widgetCrates = nativeInfos.firstOrNull { it.library == "libnative_widget_sdk.so" }?.crates.orEmpty()
        val resourcesCrates = nativeInfos.firstOrNull { it.library == "libresources_frb.so" }?.crates.orEmpty()

        val hyperOsGroup = summarizeGroup(appLauncherCrates) { it.name.startsWith("hyper_os_") }
        val engineGroup = summarizeGroup(appLauncherCrates) { it.name.startsWith("engine_") }
        val widgetGroup = summarizeGroup(widgetCrates) { it.name.startsWith("hyper_os_") }
        val resourcesGroup = summarizeGroup(resourcesCrates) { it.name.startsWith("hyper_os_") }

        LauncherBuildVersions(
          flutter = flutter,
          hyperTheme = locked["hyper_theme"],
          hyperOs = locked["hyperos"],
          rustMamlSdk = locked["rust_maml_sdk"],
          launcherRevision = revision("HyperLauncher"),
          uiRevision = revision("HyperLauncherUI"),
          vcsRevision = os.kei.hyper.home.data.OpenMiuiHomeSupport.readVcsRevisionFromZip(zip),
          flutterRustBridge = locked["flutter_rust_bridge"] ?: detectedFrb,
          hyperOsRustSdk = hyperOsGroup?.first,
          hyperOsRustSdkCount = hyperOsGroup?.second ?: 0,
          engineRustSdk = engineGroup?.first,
          engineRustSdkCount = engineGroup?.second ?: 0,
          widgetRustSdk = widgetGroup?.first,
          widgetRustSdkCount = widgetGroup?.second ?: 0,
          resourcesRustSdk = resourcesGroup?.first,
          nativeRustLibraries = nativeInfos,
        )
      }
    }.getOrDefault(LauncherBuildVersions())

    private fun summarizeGroup(
      crates: List<RustCrateVersion>,
      predicate: (RustCrateVersion) -> Boolean,
    ): Pair<String, Int>? {
      val matched = crates.filter(predicate)
      if (matched.isEmpty()) return null
      val versions = matched.mapTo(linkedSetOf()) { it.version }.sorted()
      val label = if (versions.size == 1) versions.first() else versions.joinToString(" / ")
      return label to matched.size
    }

    private fun scanNativeLibraryCrates(zip: ZipFile, entry: ZipEntry): List<RustCrateVersion> {
      val found = linkedMapOf<String, MutableSet<String>>()
      fun record(name: String, ver: String) {
        if (!version.matches(ver)) return
        found.getOrPut(name) { linkedSetOf() }.add(ver)
      }
      ElfRodataScanner.scanZipEntry(zip, entry, maxSectionBytes = 8 * 1024 * 1024) { chunk ->
        for (match in cargoCrateRegex.findAll(chunk)) {
          record(match.groupValues[1], match.groupValues[2])
        }
        for (match in publicFrbRegex.findAll(chunk)) {
          record(match.groupValues[1], match.groupValues[2])
        }
        true
      }
      return found.entries
        .sortedBy { crateSortKey(it.key) }
        .flatMap { (name, versions) -> versions.sorted().map { RustCrateVersion(name, it) } }
    }

    private fun crateSortKey(name: String): String = when {
      name.startsWith("hyper_os_") -> "0_$name"
      name.startsWith("engine_") -> "1_$name"
      name == "flutter_rust_bridge" -> "2_$name"
      else -> "3_$name"
    }

    private fun ZipFile.asset(name: String, limit: Int): String? = runCatching {
      val entry = getEntry("assets/flutter_assets/assets/debug/$name") ?: return null
      if (entry.size !in 1..limit.toLong()) return null
      val bytes = getInputStream(entry).use { it.readNBytes(limit + 1) }
      if (bytes.size.toLong() == entry.size) bytes.decodeToString(throwOnInvalidSequence = true) else null
    }.getOrNull()

    // Only the package-level version in pub's generated lock format is public metadata.
    private fun parseLock(text: String): Map<String, String> {
      val seen = mutableSetOf<String>()
      val ambiguous = mutableSetOf<String>()
      val result = mutableMapOf<String, String>()
      var inPackages = false
      var current: String? = null
      for (line in text.lineSequence()) {
        if (line.isBlank() || line.trimStart().startsWith('#')) continue
        if (!line.startsWith(' ')) {
          inPackages = line.trimEnd() == "packages:"
          current = null
        } else if (inPackages && !line.startsWith("    ")) {
          current = packages.firstOrNull { line.trimEnd() == "  $it:" }
          current?.let { if (!seen.add(it)) ambiguous.add(it) }
        } else if (line.startsWith("    version: ")) {
          val name = current ?: continue
          val value = line.substringAfter(": ").trim().removeSurrounding("\"").removeSurrounding("'")
          if (!version.matches(value) || result.put(name, value) != null) ambiguous.add(name)
        }
      }
      return result - ambiguous
    }
  }
}

/**
 * Streams only the ELF64 `.rodata` section (when present) using a fixed 64 KB sliding window,
 * keeping memory flat and avoiding reading multi-megabyte `.text` code sections.
 */
internal object ElfRodataScanner {
  private const val CHUNK_SIZE = 64 * 1024
  private const val OVERLAP_BYTES = 256
  private const val MAX_SECTIONS = 256
  private const val MAX_SHSTRTAB_BYTES = 256 * 1024
  private const val MAX_STREAM_FALLBACK_BYTES = 24L * 1024L * 1024L

  private data class SectionSlice(val offset: Long, val size: Long)

  fun scanFile(file: File, maxSectionBytes: Int, onChunk: (String) -> Boolean) {
    RandomAccessFile(file, "r").use { raf ->
      val length = raf.length()
      if (length < 64L) return
      val rodata = locateRodataInFile(raf, length) ?: return
      if (rodata.size <= 0L || rodata.size > maxSectionBytes.toLong()) return
      raf.seek(rodata.offset)
      scanBounded(rodata.size, onChunk) { buf, off, len -> raf.read(buf, off, len) }
    }
  }

  fun scanZipEntry(zip: ZipFile, entry: ZipEntry, maxSectionBytes: Int, onChunk: (String) -> Boolean) {
    val size = entry.size
    if (entry.method == ZipEntry.STORED && size >= 64L) {
      val rodata = locateRodataInStoredEntry(zip, entry, size)
      if (rodata != null) {
        if (rodata.size <= 0L || rodata.size > maxSectionBytes.toLong()) return
        zip.getInputStream(entry).use { stream ->
          if (!skipFully(stream, rodata.offset)) return
          scanBounded(rodata.size, onChunk) { buf, off, len -> stream.read(buf, off, len) }
        }
        return
      }
    }
    // Fallback for deflated entries (e.g. unit test fixtures or compressed libraries).
    val limit = if (size > 0L) minOf(size, MAX_STREAM_FALLBACK_BYTES) else MAX_STREAM_FALLBACK_BYTES
    zip.getInputStream(entry).use { stream ->
      scanBounded(limit, onChunk) { buf, off, len -> stream.read(buf, off, len) }
    }
  }

  private fun locateRodataInFile(raf: RandomAccessFile, totalSize: Long): SectionSlice? {
    val header = ByteArray(64)
    raf.seek(0L)
    if (!readFully(header) { buf, off, len -> raf.read(buf, off, len) }) return null
    val meta = parseElf64Header(header, totalSize) ?: return null
    val shTable = ByteArray(meta.tableBytes)
    raf.seek(meta.shOff)
    if (!readFully(shTable) { buf, off, len -> raf.read(buf, off, len) }) return null
    val shstr = readSectionSlice(shTable, meta.shEntSize, meta.shStrNdx, totalSize) ?: return null
    if (shstr.size <= 0L || shstr.size > MAX_SHSTRTAB_BYTES.toLong()) return null
    val shstrBytes = ByteArray(shstr.size.toInt())
    raf.seek(shstr.offset)
    if (!readFully(shstrBytes) { buf, off, len -> raf.read(buf, off, len) }) return null
    return findNamedSection(shTable, meta.shEntSize, meta.shNum, shstrBytes, ".rodata", totalSize)
  }

  private fun locateRodataInStoredEntry(zip: ZipFile, entry: ZipEntry, totalSize: Long): SectionSlice? {
    val header = ByteArray(64)
    val meta: Elf64Meta
    val shTable: ByteArray
    zip.getInputStream(entry).use { stream ->
      if (!readFully(header) { buf, off, len -> stream.read(buf, off, len) }) return null
      meta = parseElf64Header(header, totalSize) ?: return null
      if (!skipFully(stream, meta.shOff - 64L)) return null
      shTable = ByteArray(meta.tableBytes)
      if (!readFully(shTable) { buf, off, len -> stream.read(buf, off, len) }) return null
    }
    val shstr = readSectionSlice(shTable, meta.shEntSize, meta.shStrNdx, totalSize) ?: return null
    if (shstr.size <= 0L || shstr.size > MAX_SHSTRTAB_BYTES.toLong()) return null
    val shstrBytes = ByteArray(shstr.size.toInt())
    zip.getInputStream(entry).use { stream ->
      if (!skipFully(stream, shstr.offset)) return null
      if (!readFully(shstrBytes) { buf, off, len -> stream.read(buf, off, len) }) return null
    }
    return findNamedSection(shTable, meta.shEntSize, meta.shNum, shstrBytes, ".rodata", totalSize)
  }

  private data class Elf64Meta(val shOff: Long, val shEntSize: Int, val shNum: Int, val shStrNdx: Int) {
    val tableBytes: Int get() = shEntSize * shNum
  }

  private fun parseElf64Header(header: ByteArray, totalSize: Long): Elf64Meta? {
    if (header[0] != 0x7f.toByte() || header[1] != 'E'.code.toByte() ||
      header[2] != 'L'.code.toByte() || header[3] != 'F'.code.toByte()
    ) return null
    // ELF64 little-endian only (ARM64 / x86_64 Android shared objects).
    if (header[4] != 2.toByte() || header[5] != 1.toByte()) return null
    val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
    val shOff = bb.getLong(40)
    val shEntSize = bb.getShort(58).toInt() and 0xFFFF
    val shNum = bb.getShort(60).toInt() and 0xFFFF
    val shStrNdx = bb.getShort(62).toInt() and 0xFFFF
    if (shOff < 64L || shEntSize < 64 || shEntSize > 256 || shNum !in 1..MAX_SECTIONS) return null
    if (shStrNdx !in 0 until shNum) return null
    val tableBytes = shEntSize.toLong() * shNum.toLong()
    if (tableBytes > totalSize - shOff) return null
    return Elf64Meta(shOff, shEntSize, shNum, shStrNdx)
  }

  private fun readSectionSlice(shTable: ByteArray, shEntSize: Int, index: Int, totalSize: Long): SectionSlice? {
    val base = index * shEntSize
    val bb = ByteBuffer.wrap(shTable).order(ByteOrder.LITTLE_ENDIAN)
    val offset = bb.getLong(base + 24)
    val size = bb.getLong(base + 32)
    if (offset < 0L || size < 0L || offset > totalSize || size > totalSize - offset) return null
    return SectionSlice(offset, size)
  }

  private fun findNamedSection(
    shTable: ByteArray,
    shEntSize: Int,
    shNum: Int,
    shstr: ByteArray,
    target: String,
    totalSize: Long,
  ): SectionSlice? {
    val targetBytes = target.toByteArray(Charsets.US_ASCII)
    val bb = ByteBuffer.wrap(shTable).order(ByteOrder.LITTLE_ENDIAN)
    for (i in 0 until shNum) {
      val base = i * shEntSize
      val nameOff = bb.getInt(base)
      if (nameOff < 0 || nameOff >= shstr.size) continue
      if (matchesCString(shstr, nameOff, targetBytes)) {
        return readSectionSlice(shTable, shEntSize, i, totalSize)
      }
    }
    return null
  }

  private fun matchesCString(buf: ByteArray, offset: Int, target: ByteArray): Boolean {
    if (offset + target.size >= buf.size) return false
    for (i in target.indices) {
      if (buf[offset + i] != target[i]) return false
    }
    return buf[offset + target.size] == 0.toByte()
  }

  private inline fun scanBounded(
    totalBytes: Long,
    onChunk: (String) -> Boolean,
    read: (ByteArray, Int, Int) -> Int,
  ) {
    val buffer = ByteArray(CHUNK_SIZE + OVERLAP_BYTES)
    var overlap = 0
    var remaining = totalBytes
    while (remaining > 0L) {
      val toRead = minOf(CHUNK_SIZE.toLong(), remaining).toInt()
      val n = read(buffer, overlap, toRead)
      if (n <= 0) break
      remaining -= n
      val valid = overlap + n
      val text = String(buffer, 0, valid, Charsets.ISO_8859_1)
      if (!onChunk(text)) break
      overlap = minOf(OVERLAP_BYTES, valid)
      System.arraycopy(buffer, valid - overlap, buffer, 0, overlap)
    }
  }

  private fun skipFully(stream: InputStream, bytes: Long): Boolean {
    var left = bytes
    while (left > 0L) {
      val skipped = stream.skip(left)
      if (skipped > 0L) {
        left -= skipped
      } else {
        if (stream.read() < 0) return false
        left -= 1L
      }
    }
    return true
  }

  private inline fun readFully(target: ByteArray, read: (ByteArray, Int, Int) -> Int): Boolean {
    var pos = 0
    while (pos < target.size) {
      val n = read(target, pos, target.size - pos)
      if (n <= 0) return false
      pos += n
    }
    return true
  }
}
