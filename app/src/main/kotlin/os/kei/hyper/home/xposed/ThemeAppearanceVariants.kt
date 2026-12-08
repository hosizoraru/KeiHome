package os.kei.hyper.home.xposed

import android.content.Context
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import os.kei.hyper.home.iconpack.IconBuildInventory
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackLimits
import os.kei.hyper.home.iconpack.NativeAppearanceVariants
import os.kei.hyper.home.iconpack.nativeFallbackProtectedNames
import os.kei.hyper.home.status.SystemIconThemeReport

/**
 * Themes-owned fixed light and dark copies of converted icon archives.
 *
 * HyperOS Home does not read `nightmode/res` for ordinary icons, so a system-following archive
 * needs a MAML selector per icon. When the user opts in, system_server derives two static copies
 * and this store makes the matching one the active icons archive after each appearance change.
 * Only an active archive whose digest equals a registered primary or copy is ever replaced.
 *
 * No global theme configuration change is sent, so foreground apps are not relaunched and Home keeps
 * its engine and page. Home rechecks the archive's modification time on every icon lookup and
 * clears its icon caches when it applies a night-mode change. The opposite copy is therefore
 * pre-staged beside the active archive; system_server renames it into place before the night
 * configuration is dispatched. Runs in Themes, inside the guarded system-UID bridge.
 */
internal class ThemeAppearanceVariants(private val context: Context) {
  data class Record(
    val localId: String,
    val primary: ConvertedIconArchive.Digests,
    val primaryContent: String,
    val light: ConvertedIconArchive.Digests,
    val dark: ConvertedIconArchive.Digests,
    val paletteFlattened: Boolean,
  )

  /** What system_server needs for an atomic, pre-dispatch swap at the next night transition. */
  data class Prepared(
    val activeKey: AppearanceFileKey,
    val activeNight: Boolean,
    val stagedPath: String,
    val stagedKey: AppearanceFileKey,
    val stagedNight: Boolean,
  )

  data class SyncResult(val status: String, val prepared: Prepared?)

  data class ActiveAppearanceStatus(
    val mode: SystemIconThemeReport.StaticAppearanceMode,
    val primarySha256: String?,
    val primaryNightCount: Int,
    val appliedAtMillis: Long,
  )

  private val nightCountCache = object : LinkedHashMap<String, Int>(8, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>) = size > 8
  }

  /**
   * Guards the receipt, the copy directories and the theme directory files this store writes.
   * The receipt is read on every use: it holds at most [MAX_RECORDS] rows, and a cached copy
   * could miss a write made after it was loaded.
   */
  private val lock = Any()

  /** Digests of files this store wrote or verified, by identity. A rename keeps the identity. */
  private val known = object : LinkedHashMap<AppearanceFileKey, ConvertedIconArchive.Digests>() {
    override fun removeEldestEntry(
      eldest: MutableMap.MutableEntry<AppearanceFileKey, ConvertedIconArchive.Digests>,
    ) = size > 8
  }

  /** Fixed copies that inherit a primary grant's approval. Empty when unavailable. */
  fun siblings(primary: ConvertedIconArchive.Digests): Set<ConvertedIconArchive.Digests> = try {
    synchronized(lock) { records() }.filter { it.primary == primary }.flatMapTo(HashSet()) { listOf(it.light, it.dark) }
  } catch (failure: Exception) {
    if (failure is InterruptedException) Thread.currentThread().interrupt()
    emptySet()
  }

  /**
   * When the active icons archive is a flattened fixed-appearance copy (`light.icons` or
   * `dark.icons`), returns the registered primary archive's SHA-256 so status reports keep a
   * stable revision across light/dark swaps.
   */
  fun activePrimarySha256(): String? = synchronized(lock) {
    val active = File(ACTIVE)
    val key = statKey(active) ?: return null
    val current = currentDigest(active, key)
    val record = records().lastOrNull { current == it.light || current == it.dark } ?: return null
    val primaryFile = File(record.primaryContent)
    statKey(primaryFile) ?: return null
    record.primary.sha256
  }

  /**
   * Full active static-appearance status for `/data/system/theme/icons`:
   * matches against [Record.light], [Record.dark], and [Record.primary] (`PAUSED_PRIMARY` when Monet is active),
   * and preserves the primary's accurate night icon count even when `dark.icons` is active.
   */
  fun activeAppearanceStatus(): ActiveAppearanceStatus = synchronized(lock) {
    val active = File(ACTIVE)
    val key = statKey(active)
      ?: return ActiveAppearanceStatus(SystemIconThemeReport.StaticAppearanceMode.NONE, null, -1, 0L)
    val current = currentDigest(active, key)
    val record = records().lastOrNull {
      current == it.primary || current == it.light || current == it.dark
    } ?: return ActiveAppearanceStatus(SystemIconThemeReport.StaticAppearanceMode.NONE, null, -1, 0L)
    val mode = when (current) {
      record.light -> SystemIconThemeReport.StaticAppearanceMode.LIGHT
      record.dark -> SystemIconThemeReport.StaticAppearanceMode.DARK
      record.primary -> SystemIconThemeReport.StaticAppearanceMode.PAUSED_PRIMARY
      else -> SystemIconThemeReport.StaticAppearanceMode.NONE
    }
    val primaryFile = File(record.primaryContent)
    val primaryExists = statKey(primaryFile) != null
    val lightCopy = sourceFor(record, NativeAppearanceVariants.Role.LIGHT)
    val lightExists = statKey(lightCopy) != null
    val darkCopy = sourceFor(record, NativeAppearanceVariants.Role.DARK)
    val darkExists = statKey(darkCopy) != null
    val nightCount = nightCountCache[record.primary.sha256] ?: run {
      val counted = resolvePrimaryNightCount(
        primaryFile = primaryFile.takeIf { primaryExists },
        lightCopy = lightCopy.takeIf { lightExists },
        mode = mode,
        active = active,
        countArchive = { file -> ActiveIconTheme().countArchiveNightResources(file) },
      )
      if (counted >= 0) nightCountCache[record.primary.sha256] = counted
      counted
    }
    val appliedAt = primaryFile.takeIf { primaryExists }?.lastModified()?.takeIf { it > 0L }
      ?: lightCopy.takeIf { lightExists }?.lastModified()?.takeIf { it > 0L }
      ?: active.lastModified().takeIf { it > 0L }
      ?: 0L
    ActiveAppearanceStatus(
      mode = mode,
      primarySha256 = record.primary.sha256.takeIf { primaryExists || (lightExists && darkExists) },
      primaryNightCount = nightCount,
      appliedAtMillis = appliedAt,
    )
  }

  /**
   * Filters only the requested installed-app entries from the verified primary archive into a
   * temporary `theme_data_file` archive in [STAGING_DIR] (outside `/data/system/theme/`, which
   * HyperOS's periodic `ThemeReceiver` DRM scan walks). Themes reads its own FUSE-backed `.mrc`
   * directly with random-access [ZipFile], avoiding SELinux `fuse` FD denials in `system_server`.
   */
  fun exportActivePrimaryPreview(expectedPrimarySha256: String, selectionNames: Set<String>): String? =
    synchronized(lock) {
      sweepTemporaries()
      val active = File(ACTIVE)
      val key = statKey(active) ?: return null
      val current = currentDigest(active, key)
      val record = records().lastOrNull {
        it.primary.sha256 == expectedPrimarySha256 && (current == it.light || current == it.dark)
      } ?: return null
      val primaryFile = File(record.primaryContent)
      val primaryKey = statKey(primaryFile) ?: return null
      if (currentDigest(primaryFile, primaryKey) != record.primary) return null
      AppearancePreviewExporter.export(
        active = active,
        primaryFile = primaryFile,
        selectionNames = selectionNames,
        matchMetadata = ::matchActiveMetadata,
        stagingDir = stagingDirectory(),
      )
    }

  fun register(
    localId: String,
    primary: ConvertedIconArchive.Digests,
    primaryContent: File,
    lightStage: File,
    light: ConvertedIconArchive.Digests,
    darkStage: File,
    dark: ConvertedIconArchive.Digests,
    paletteFlattened: Boolean,
  ): Unit = synchronized(lock) {
    sweepTemporaries()
    require(localId.length in 1..128 && localId.none(Char::isISOControl)) { "Invalid converted local ID" }
    require(primary != light && primary != dark && (paletteFlattened || light != dark)) {
      "Appearance copies must differ from the original"
    }
    require(ConvertedIconArchive.digest(primaryContent) == primary) { "Native Icon bytes do not match conversion" }
    for (stage in listOf(lightStage, darkStage)) requireSystemStage(stage)
    val directory = File(root(), primary.sha256).apply { check(isDirectory || mkdirs()) }
    val record = Record(localId, primary, primaryContent.path, light, dark, paletteFlattened)
    val previous = records()
    val kept = retain(previous, activeRecord(previous), record)
    val id = UUID.randomUUID()
    val lightTemp = File(directory, ".light.$id.tmp")
    val darkTemp = File(directory, ".dark.$id.tmp")
    val lightTarget = copyFile(directory, light)
    val darkTarget = copyFile(directory, dark)
    val sameCopy = light == dark
    try {
      copyVerified(lightStage, lightTemp, light)
      Os.rename(lightTemp.path, lightTarget.path)
      if (!sameCopy) {
        copyVerified(darkStage, darkTemp, dark)
        Os.rename(darkTemp.path, darkTarget.path)
      }
      persist(kept)
    } catch (failure: Throwable) {
      try { removeUnreferencedCopies(previous) } catch (_: Exception) {}
      throw failure
    } finally {
      Files.deleteIfExists(lightTemp.toPath())
      Files.deleteIfExists(darkTemp.toPath())
    }
    removeUnreferencedCopies(kept)
  }

  /**
   * Stops fixed copies for [primary], for an import made without them. An active copy is first
   * replaced by the primary itself, so the active archive never loses its approval. The status
   * starts with "applied" when the active archive changed.
   */
  fun unregister(primary: ConvertedIconArchive.Digests): SyncResult = synchronized(lock) {
    sweepTemporaries()
    val records = records()
    val record = records.lastOrNull { it.primary == primary } ?: return SyncResult("absent", null)
    val active = File(ACTIVE)
    val before = statKey(active)
    val current = before?.let { currentDigest(active, it) }
    val status = if (current == record.light || current == record.dark) {
      val primaryFile = File(record.primaryContent)
      if (!primaryFile.isFile) {
        "missing-primary; unregistered"
      } else {
        if (replaceActive(primaryFile, record.primary, active, checkNotNull(before)) == null) {
          return SyncResult("theme-changed", null)
        }
        "applied primary; unregistered"
      }
    } else "unregistered"
    val kept = records - record
    persist(kept)
    removeUnreferencedCopies(kept)
    // Staged copies belong to the applied record; keep them when that is another import.
    val applied = current == record.primary || current == record.light || current == record.dark
    if (applied) clearStaging(status) else SyncResult(status, null)
  }

  /**
   * Makes the active icons archive the copy for this appearance, then stages the opposite copy.
   * When this call itself replaces the archive, the caller asks Home to reload icons through
   * package callbacks; a pre-dispatch rename needs nothing more than Home's own night handling.
   */
  fun sync(night: Boolean, paletteEnabled: Boolean): SyncResult = synchronized(lock) {
    sweepTemporaries()
    val active = File(ACTIVE)
    val before = statKey(active) ?: return clearStaging("unmanaged")
    val current = currentDigest(active, before)
    val record = records().lastOrNull { current == it.primary || current == it.light || current == it.dark }
      ?: return clearStaging("unmanaged")
    val role = NativeAppearanceVariants.target(night, paletteEnabled, record.paletteFlattened)
    val expected = digestFor(record, role)
    val expectedKey: AppearanceFileKey
    val status = if (current == expected) {
      expectedKey = before
      "unchanged ${role.label}"
    } else {
      val source = sourceFor(record, role)
      if (!source.isFile) return clearStaging("missing ${role.label}")
      expectedKey = replaceActive(source, expected, active, before) ?: return clearStaging("theme-changed")
      // Themes has just applied the primary and Home reloaded it, unless this store itself
      // restored the primary for the live palette (that file keeps its identity until now).
      if (current == record.primary && before != paletteKey()) "applied ${role.label} $FROM_PRIMARY"
      else "applied ${role.label}"
    }
    val activeKey = statKey(active) ?: return clearStaging("unmanaged")
    if (activeKey != expectedKey) return clearStaging("theme-changed")
    known[activeKey] = expected
    // A palette-backed original changes through this slower path only.
    if (role == NativeAppearanceVariants.Role.PRIMARY) {
      savePaletteKey(activeKey)
      return clearStaging(status)
    }
    if (record.light == record.dark) {
      return clearStaging(status)
    }
    val next = if (role == NativeAppearanceVariants.Role.DARK) NativeAppearanceVariants.Role.LIGHT
      else NativeAppearanceVariants.Role.DARK
    val stagedKey = try {
      stage(record, next, active)
    } catch (failure: Exception) {
      if (failure is InterruptedException) throw failure
      return clearStaging("$status; staging failed: ${failure.javaClass.simpleName}")
    }
    SyncResult(status, Prepared(activeKey, role == NativeAppearanceVariants.Role.DARK,
      stagedFile(next).path, stagedKey, next == NativeAppearanceVariants.Role.DARK))
  }

  /** Identity of the primary this store placed for the live palette; survives a Themes restart. */
  private fun paletteKey(): AppearanceFileKey? = try {
    AppearanceFileKey.of(File(root(), PALETTE_KEY).readText().split(',').map(String::toLong).toLongArray())
  } catch (_: Exception) { null }

  private fun savePaletteKey(key: AppearanceFileKey) {
    try { File(root(), PALETTE_KEY).writeText(key.toLongArray().joinToString(",")) }
    catch (_: IOException) { /* Only weakens the after-apply distinction. */ }
  }

  private fun currentDigest(active: File, key: AppearanceFileKey): ConvertedIconArchive.Digests =
    known[key] ?: ConvertedIconArchive.digest(active).also { known[key] = it }

  /** The record whose primary or copy is the applied archive; null when that cannot be read. */
  private fun activeRecord(records: List<Record>): Record? {
    val active = File(ACTIVE)
    val current = try {
      statKey(active)?.let { currentDigest(active, it) } ?: return null
    } catch (failure: Exception) {
      if (failure is InterruptedException) throw failure
      return null
    }
    return records.lastOrNull { current == it.primary || current == it.light || current == it.dark }
  }

  /** Renames a verified copy of [source] over the active archive unless Themes replaced it first. */
  private fun replaceActive(
    source: File,
    expected: ConvertedIconArchive.Digests,
    active: File,
    before: AppearanceFileKey,
  ): AppearanceFileKey? {
    val staged = File(stagingDirectory(), "$STAGED_PREFIX${UUID.randomUUID()}.tmp")
    try {
      copyVerified(source, staged, expected)
      matchActiveMetadata(active, staged)
      // Themes may have applied another archive while this copy was written.
      val stagedKey = statKey(staged) ?: return null
      if (statKey(active) != before) return null
      Os.rename(staged.path, active.path)
      known[stagedKey] = expected
      return stagedKey
    } finally {
      Files.deleteIfExists(staged.toPath())
    }
  }

  private fun removeUnreferencedCopies(kept: List<Record>) {
    val keptByPrimary = kept.associateBy { it.primary.sha256 }
    for (stale in root().listFiles().orEmpty()) {
      if (!stale.isDirectory || !stale.name.matches(HEX_64)) continue
      val record = keptByPrimary[stale.name]
      if (record == null) {
        stale.listFiles().orEmpty().forEach(File::delete)
        stale.delete()
        continue
      }
      val keepNames = hashSetOf(copyFileName(record.light), copyFileName(record.dark))
      if (!copyFile(stale, record.light).isFile) keepNames += LIGHT
      if (!copyFile(stale, record.dark).isFile) keepNames += DARK
      for (file in stale.listFiles().orEmpty()) {
        if (file.isFile && file.name.endsWith(".icons") && file.name !in keepNames) {
          file.delete()
        }
      }
    }
  }

  /**
   * Removes copies a killed process left mid-write, plus any legacy staged copies placed under
   * `/data/system/theme/` by older KeiHome releases (which HyperOS's `ThemeReceiver` DRM scan
   * would otherwise treat as illegal components and trigger `resetDefault`).
   */
  private fun sweepTemporaries() {
    sweepLegacyAndTemporaries(
      stagingDir = File(STAGING_DIR),
      legacyThemeDir = File(ACTIVE).parentFile,
      storeRoot = root(),
    )
  }

  /**
   * Copies [role] into [STAGING_DIR] (same `/data` mount and `theme_data_file` label as [ACTIVE],
   * outside `/data/system/theme/` so `ThemeReceiver` never scans it) with [ACTIVE]'s owner, mode
   * and compatible SELinux label.
   */
  private fun stage(record: Record, role: NativeAppearanceVariants.Role, active: File): AppearanceFileKey {
    val stagingDir = stagingDirectory()
    val target = stagedFile(role)
    for (other in NativeAppearanceVariants.Role.entries) {
      if (other != role) Files.deleteIfExists(stagedFile(other).toPath())
    }
    val expected = digestFor(record, role)
    statKey(target)?.let { existing -> if (known[existing] == expected) return existing }
    Files.deleteIfExists(target.toPath())
    val temporary = File(stagingDir, "$STAGED_PREFIX${UUID.randomUUID()}.tmp")
    try {
      copyVerified(sourceFor(record, role), temporary, expected)
      matchActiveMetadata(active, temporary)
      Os.rename(temporary.path, target.path)
    } finally {
      Files.deleteIfExists(temporary.toPath())
    }
    val key = requireNotNull(statKey(target)) { "Staged appearance copy disappeared" }
    known[key] = expected
    return key
  }

  private fun clearStaging(status: String): SyncResult {
    for (role in NativeAppearanceVariants.Role.entries) {
      try { Files.deleteIfExists(stagedFile(role).toPath()) } catch (_: IOException) { /* Best effort. */ }
      try { Files.deleteIfExists(legacyStagedFile(role).toPath()) } catch (_: IOException) { /* Best effort. */ }
    }
    return SyncResult(status, null)
  }

  private val NativeAppearanceVariants.Role.label get() = name.lowercase()

  private fun stagingDirectory(): File = File(STAGING_DIR).also { dir ->
    if (!dir.isDirectory) throw IOException("Theme staging directory unavailable: $STAGING_DIR")
  }

  private fun stagedFile(role: NativeAppearanceVariants.Role) =
    File(STAGING_DIR, "$STAGED_PREFIX${role.label}.icons")

  private fun legacyStagedFile(role: NativeAppearanceVariants.Role) =
    File(File(ACTIVE).parentFile, "$STAGED_PREFIX${role.label}.icons")

  private fun digestFor(record: Record, role: NativeAppearanceVariants.Role) = when (role) {
    NativeAppearanceVariants.Role.PRIMARY -> record.primary
    NativeAppearanceVariants.Role.LIGHT -> record.light
    NativeAppearanceVariants.Role.DARK -> record.dark
  }

  private fun copyFileName(digests: ConvertedIconArchive.Digests): String = "${digests.sha256}.icons"

  private fun copyFile(directory: File, digests: ConvertedIconArchive.Digests): File =
    File(directory, copyFileName(digests))

  private fun sourceFor(record: Record, role: NativeAppearanceVariants.Role) = when (role) {
    NativeAppearanceVariants.Role.PRIMARY -> File(record.primaryContent)
    NativeAppearanceVariants.Role.LIGHT -> {
      val dir = File(root(), record.primary.sha256)
      copyFile(dir, record.light).takeIf(File::isFile) ?: File(dir, LIGHT)
    }
    NativeAppearanceVariants.Role.DARK -> {
      val dir = File(root(), record.primary.sha256)
      copyFile(dir, record.dark).takeIf(File::isFile) ?: File(dir, DARK)
    }
  }

  private fun statKey(file: File): AppearanceFileKey? = try {
    Os.lstat(file.path).takeIf { OsConstants.S_ISREG(it.st_mode) }?.let(AppearanceFileKey::of)
  } catch (_: ErrnoException) { null }

  private fun requireSystemStage(stage: File) {
    val folder = requireNotNull(stage.parentFile)
    require(stage.isAbsolute && stage.canonicalFile == stage && stage.name in setOf(LIGHT, DARK) &&
      folder.parentFile == File(IMPORT_STAGE_ROOT) && UUID.fromString(folder.name).toString() == folder.name) {
      "Appearance copy is outside the system-owned staging path"
    }
    for (file in listOf(folder.parentFile!!, folder, stage)) {
      val stat = Os.lstat(file.path)
      require(stat.st_uid == 1000 && stat.st_mode and 0x12 == 0 &&
        if (file == stage) OsConstants.S_ISREG(stat.st_mode) else OsConstants.S_ISDIR(stat.st_mode)) {
        "Appearance copy must remain system-owned without shared write access"
      }
    }
  }

  private fun copyVerified(source: File, target: File, expected: ConvertedIconArchive.Digests) {
    source.inputStream().use { input ->
      target.outputStream().use { output ->
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        while (true) {
          if (Thread.currentThread().isInterrupted) throw InterruptedException()
          val count = input.read(buffer)
          if (count < 0) break
          copied += count
          require(copied <= ConvertedIconArchive.MAX_BYTES) { "Appearance copy size limit" }
          output.write(buffer, 0, count)
        }
        output.fd.sync()
      }
    }
    require(ConvertedIconArchive.digest(target) == expected) { "Appearance copy digest mismatch" }
  }

  /** Same owner, mode and compatible `theme_data_file` SELinux label as the archive Themes applied. */
  private fun matchActiveMetadata(active: File, staged: File) {
    val selinux = Class.forName("android.os.SELinux")
    val fileContext = selinux.getMethod("getFileContext", String::class.java)
    val processContext = runCatching { selinux.getMethod("getContext").invoke(null) as? String }.getOrNull()
    val wanted = fileContext.invoke(null, active.path) as? String
      ?: throw IOException("Active icons archive has no SELinux label")
    val currentLabel = fileContext.invoke(null, staged.path) as? String
    if (!isCompatibleThemeContext(currentLabel, wanted, processContext)) {
      Class.forName("miui.content.res.ThemeNativeUtils")
        .getMethod("updateFilePermissionWithThemeContext", String::class.java).invoke(null, staged.path)
    }
    val current = Os.stat(active.path)
    val replacement = Os.stat(staged.path)
    val finalLabel = fileContext.invoke(null, staged.path) as? String
    if (current.st_uid != replacement.st_uid || current.st_gid != replacement.st_gid ||
      !isCompatibleThemeContext(finalLabel, wanted, processContext)) {
      throw IOException("Could not match the active icons archive owner and label")
    }
    Os.chmod(staged.path, current.st_mode and 0x1ff)
  }

  private fun root(): File = context.getDir(DIRECTORY, Context.MODE_PRIVATE)

  private fun storage(): AtomicFile = AtomicFile(File(root(), RECORDS))

  private fun records(): List<Record> {
    val file = storage()
    val result = if (!file.baseFile.exists() && !File(file.baseFile.path + ".bak").exists()) emptyList() else {
      val bytes = file.openRead().use(::readConvertedIconValidationReceipt)
      val root = JSONObject(String(bytes, Charsets.UTF_8))
      require(root.getInt("version") == 1)
      val rows = root.getJSONArray("records")
      require(rows.length() <= MAX_RECORDS)
      List(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        fun digests(prefix: String) = ConvertedIconArchive.Digests(
          row.getString("${prefix}Sha1").also { require(it.matches(HEX_40)) },
          row.getString("${prefix}Sha256").also { require(it.matches(HEX_64)) })
        Record(row.getString("localId"), digests("primary"), row.getString("primaryContent"),
          digests("light"), digests("dark"), row.getBoolean("paletteFlattened"))
      }
    }
    return result
  }

  private fun persist(records: List<Record>) {
    val rows = JSONArray()
    for (record in records) {
      val row = JSONObject().put("localId", record.localId).put("primaryContent", record.primaryContent)
        .put("paletteFlattened", record.paletteFlattened)
      for ((prefix, digests) in listOf("primary" to record.primary, "light" to record.light, "dark" to record.dark)) {
        row.put("${prefix}Sha1", digests.sha1).put("${prefix}Sha256", digests.sha256)
      }
      rows.put(row)
    }
    val bytes = JSONObject().put("version", 1).put("records", rows).toString().toByteArray(Charsets.UTF_8)
    val file = storage()
    val stream = file.startWrite()
    try {
      stream.write(bytes)
      stream.fd.sync()
      file.finishWrite(stream)
    } catch (failure: Throwable) {
      file.failWrite(stream)
      throw failure
    }
  }

  companion object {
    internal fun resolvePrimaryNightCount(
      primaryFile: File?,
      lightCopy: File?,
      mode: SystemIconThemeReport.StaticAppearanceMode,
      active: File,
      countArchive: (File) -> Int?,
    ): Int =
      (primaryFile?.let(countArchive))
        ?: (lightCopy?.let(countArchive))
        ?: (if (mode != SystemIconThemeReport.StaticAppearanceMode.DARK) countArchive(active) else null)
        ?: -1

    /**
     * The newest records within [maxRecords], replacing any earlier record of the same primary.
     * The applied archive may be a copy of an older import; its record outlives newer imports.
     */
    internal fun retain(
      previous: List<Record>,
      applied: Record?,
      added: Record,
      maxRecords: Int = MAX_RECORDS,
    ): List<Record> {
      val others = previous.filter { it.primary != added.primary }
      val pinned = applied?.takeIf { it in others }
      val room = (maxRecords - 1 - (if (pinned == null) 0 else 1)).coerceAtLeast(0)
      return others.filter { it != pinned }.takeLast(room) + listOfNotNull(pinned) + added
    }

    /**
     * Removes temporary copies left in [stagingDir] and [storeRoot], plus any legacy KeiHome
     * staged copies or temporaries under [legacyThemeDir] (`/data/system/theme/`).
     */
    internal fun sweepLegacyAndTemporaries(
      stagingDir: File?,
      legacyThemeDir: File?,
      storeRoot: File?,
      nowMs: Long = System.currentTimeMillis(),
    ) {
      val leftovers = mutableListOf<File>()
      if (stagingDir != null && stagingDir.isDirectory) {
        leftovers += stagingDir.listFiles { file ->
          val name = file.name
          if (!name.endsWith(".tmp") || !(name.startsWith(STAGED_PREFIX) || name.startsWith(".$STAGED_PREFIX"))) {
            return@listFiles false
          }
          if (!name.startsWith("${STAGED_PREFIX}preview-")) return@listFiles true
          val modified = file.lastModified()
          modified <= 0L || nowMs - modified >= PREVIEW_SWEEP_AGE_MS
        }.orEmpty()
      }
      if (legacyThemeDir != null && legacyThemeDir.isDirectory && legacyThemeDir != stagingDir) {
        leftovers += legacyThemeDir.listFiles { _, name ->
          isLegacyThemeAppearanceFile(name)
        }.orEmpty()
      }
      if (storeRoot != null && storeRoot.isDirectory) {
        for (folder in storeRoot.listFiles().orEmpty()) {
          if (folder.isDirectory && folder.name.matches(HEX_64)) {
            leftovers += folder.listFiles { _, name -> name.startsWith(".") && name.endsWith(".tmp") }.orEmpty()
          }
        }
      }
      for (file in leftovers) {
        try {
          if (!Files.isSymbolicLink(file.toPath()) && Files.isRegularFile(file.toPath())) {
            Files.deleteIfExists(file.toPath())
          }
        } catch (_: IOException) { /* Best effort. */ }
      }
    }

    internal fun isLegacyThemeAppearanceFile(name: String): Boolean =
      (name.startsWith(STAGED_PREFIX) && (name.endsWith(".tmp") || name.endsWith(".icons"))) ||
        (name.startsWith(".$STAGED_PREFIX") && name.endsWith(".tmp"))

    /**
     * Checks whether [actual] satisfies the active archive's SELinux label [wanted].
     *
     * HyperOS `com.android.thememanager` runs with user MLS categories (e.g. `u:r:theme:s0:c512,c768`)
     * and SELinux denies `relabelto` when stripping categories back to `u:object_r:theme_data_file:s0`.
     * Accepting the same `theme_data_file:s0` base type with only the calling process's own MLS
     * categories avoids spurious `relabelto` denials when `/data/system/theme/icons` was relabeled
     * to plain `theme_data_file:s0`, while rejecting any non-`theme_data_file` label or foreign categories.
     */
    internal fun isCompatibleThemeContext(
      actual: String?,
      wanted: String,
      processContext: String? = null,
    ): Boolean {
      if (actual == null) return false
      if (actual == wanted) return true
      if (wanted != THEME_CONTEXT) return false
      if (processContext == null) return COMPATIBLE_THEME_CONTEXT.matches(actual)
      val processCategories = processContext.substringAfter(":s0:", missingDelimiterValue = "")
        .takeIf { it.isNotEmpty() && MLS_CATEGORIES.matches(it) } ?: return false
      return actual == "$THEME_CONTEXT:$processCategories"
    }

    const val ACTIVE = "/data/system/theme/icons"
    /**
     * Staging directory for fixed-appearance copies, replacement temps, and preview exports.
     * Shares the `/data` filesystem, `system_theme` owner, `0777` mode, and `theme_data_file:s0`
     * SELinux `file_contexts` rule with `/data/system/theme/`, while sitting outside
     * `miui.drm.ThemeReceiver`'s scan root (`/data/system/theme/`).
     */
    const val STAGING_DIR = "/data/system/theme_magic"
    /** Sync status marker: the copy replaced the original that Themes had just applied. */
    const val FROM_PRIMARY = "after apply"
    const val STAGED_PREFIX = ".keihome-appearance-"
    const val IMPORT_STAGE_ROOT = "$STAGING_DIR/.keihome-import"
    private const val THEME_CONTEXT = "u:object_r:theme_data_file:s0"
    private val MLS_CATEGORIES = Regex("c\\d+(?:,c\\d+)*")
    private val COMPATIBLE_THEME_CONTEXT = Regex("u:object_r:theme_data_file:s0:c\\d+(?:,c\\d+)*")
    private const val DIRECTORY = "keihome_appearance_variants"
    private const val RECORDS = "variants-v1.json"
    private const val PALETTE_KEY = "palette-primary-key"
    private const val LIGHT = "light.icons"
    private const val DARK = "dark.icons"
    private const val MAX_RECORDS = 6
    private const val PREVIEW_SWEEP_AGE_MS = 60_000L
    private val HEX_40 = Regex("[0-9a-f]{40}")
    private val HEX_64 = Regex("[0-9a-f]{64}")
  }
}
