package os.kei.hyper.home.data

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

internal enum class LauncherSwitchSlot(val wire: String) {
  STOCK("stock"),
  OPEN_MIUI_HOME("openmiuihome");

  companion object {
    fun fromWire(value: String?): LauncherSwitchSlot? = entries.firstOrNull { it.wire == value }
  }
}

internal enum class SlotSource(val wire: String) {
  IMPORTED("imported"),
  CAPTURED("captured");

  companion object {
    fun fromWire(value: String?): SlotSource? = entries.firstOrNull { it.wire == value }
  }
}

internal data class CachedLauncherSlot(
  val slot: LauncherSwitchSlot,
  val versionName: String?,
  val versionCode: Long,
  val sha256: String,
  val sizeBytes: Long,
  val certSha256: String?,
  val isOfficialOpenMiuiHomeCert: Boolean,
  val source: SlotSource,
  val updatedAtMs: Long,
  val vcsRevision: String? = null,
)

internal data class PendingSwitchJournal(
  val requestId: String,
  val targetSlot: LauncherSwitchSlot,
  val expectedVersionCode: Long?,
  val startedAtMs: Long,
)

internal data class LauncherSwitchStoreSnapshot(
  val stockSlot: CachedLauncherSlot?,
  val openMiuiHomeSlot: CachedLauncherSlot?,
  val lastSwitchedSlot: LauncherSwitchSlot?,
  val pending: PendingSwitchJournal?,
  val lastSwitchedBootCount: Int? = null,
) {
  val totalCachedBytes: Long
    get() = (stockSlot?.sizeBytes ?: 0L) + (openMiuiHomeSlot?.sizeBytes ?: 0L)
}

/**
 * Dual-slot APK mirror stored strictly in `context.noBackupFilesDir/launcher_switch/`
 * so large launcher APKs never count against Android Auto Backup's 25 MB quota.
 */
internal object LauncherSwitchStore {
  private const val DIR_NAME = "launcher_switch"
  private const val APK_FILE_NAME = "base.apk"
  private const val META_FILE_NAME = "meta.json"
  private const val JOURNAL_FILE_NAME = "journal.json"
  private const val MIN_FREE_BUFFER_BYTES = 256L * 1024L * 1024L
  private const val PENDING_EXPIRY_MS = 120_000L
  private val storeLock = Any()

  fun rootDir(context: Context): File = File(context.noBackupFilesDir, DIR_NAME)

  internal fun slotDir(root: File, slot: LauncherSwitchSlot): File = File(root, "slot_${slot.wire}")

  internal fun slotApkFile(root: File, slot: LauncherSwitchSlot): File = File(slotDir(root, slot), APK_FILE_NAME)

  internal fun slotMetaFile(root: File, slot: LauncherSwitchSlot): File = File(slotDir(root, slot), META_FILE_NAME)

  internal fun journalFile(root: File): File = File(root, JOURNAL_FILE_NAME)

  fun readSnapshot(context: Context): LauncherSwitchStoreSnapshot = readSnapshot(rootDir(context))

  internal fun readSnapshot(root: File, nowWallMs: Long = System.currentTimeMillis()): LauncherSwitchStoreSnapshot {
    val stock = readSlot(root, LauncherSwitchSlot.STOCK)
    val open = readSlot(root, LauncherSwitchSlot.OPEN_MIUI_HOME)
    val journal = readJournal(root, nowWallMs)
    return LauncherSwitchStoreSnapshot(
      stockSlot = stock,
      openMiuiHomeSlot = open,
      lastSwitchedSlot = journal.lastSwitchedSlot,
      pending = journal.pending,
      lastSwitchedBootCount = journal.lastSwitchedBootCount,
    )
  }

  fun currentBootCount(context: Context): Int? = runCatching {
    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
  }.getOrNull()?.takeIf { it >= 0 }

  fun isRevertedAfterReboot(
    snapshot: LauncherSwitchStoreSnapshot,
    environment: LauncherSwitchEnvironment,
    currentBootCount: Int?,
  ): Boolean {
    if (snapshot.lastSwitchedSlot != LauncherSwitchSlot.OPEN_MIUI_HOME) return false
    if (environment.isOpenMiuiHomeActive || !environment.isComMiuiHomeDefault) return false
    if (snapshot.openMiuiHomeSlot == null) return false
    val switchedBoot = snapshot.lastSwitchedBootCount
    return if (switchedBoot != null && currentBootCount != null) {
      currentBootCount != switchedBoot
    } else {
      true
    }
  }

  fun computeCurrentLauncherSha256(context: Context): String? {
    val appInfo = runCatching {
      context.packageManager.getApplicationInfo(MIUI_HOME_PACKAGE, 0)
    }.getOrNull() ?: return null
    val sourceFile = appInfo.sourceDir?.let(::File)?.takeIf { it.isFile && it.canRead() } ?: return null
    return runCatching { computeFileSha256(sourceFile) }.getOrNull()
  }

  fun readSlot(context: Context, slot: LauncherSwitchSlot): CachedLauncherSlot? = readSlot(rootDir(context), slot)

  internal fun readSlot(root: File, slot: LauncherSwitchSlot): CachedLauncherSlot? {
    val apk = slotApkFile(root, slot)
    val meta = slotMetaFile(root, slot)
    if (!apk.isFile || !meta.isFile) return null
    val parsed = runCatching { decodeSlotMeta(meta.readText(), slot) }.getOrNull() ?: return null
    if (apk.length() != parsed.sizeBytes || parsed.sizeBytes <= 0L || parsed.sizeBytes > MAX_LAUNCHER_APK_BYTES) {
      return null
    }
    return parsed
  }

  fun clearSlot(context: Context, slot: LauncherSwitchSlot) = clearSlot(rootDir(context), slot)

  internal fun clearSlot(root: File, slot: LauncherSwitchSlot) = synchronized(storeLock) {
    slotApkFile(root, slot).delete()
    slotMetaFile(root, slot).delete()
  }

  /**
   * Prunes a previously auto-captured stock update if an OTA upgraded the read-only factory image
   * to the same or newer versionCode, preventing accidental downgrades back to pre-OTA builds.
   */
  fun pruneStaleCapturedStock(
    context: Context,
    factoryVersionCode: Long?,
    factoryIsOpenMiuiHome: Boolean,
  ): Boolean = pruneStaleCapturedStock(rootDir(context), factoryVersionCode, factoryIsOpenMiuiHome)

  internal fun pruneStaleCapturedStock(
    root: File,
    factoryVersionCode: Long?,
    factoryIsOpenMiuiHome: Boolean,
  ): Boolean = synchronized(storeLock) {
    if (factoryIsOpenMiuiHome || factoryVersionCode == null || factoryVersionCode <= 0L) return false
    val cached = readSlot(root, LauncherSwitchSlot.STOCK) ?: return false
    if (cached.source == SlotSource.CAPTURED && cached.versionCode <= factoryVersionCode) {
      slotApkFile(root, LauncherSwitchSlot.STOCK).delete()
      slotMetaFile(root, LauncherSwitchSlot.STOCK).delete()
      true
    } else {
      false
    }
  }

  fun recordLastSwitched(context: Context, slot: LauncherSwitchSlot) =
    recordLastSwitched(rootDir(context), slot, currentBootCount(context))

  internal fun recordLastSwitched(
    root: File,
    slot: LauncherSwitchSlot,
    bootCount: Int? = null,
  ) = synchronized(storeLock) {
    val journal = readJournal(root, includeExpiredPending = true)
    writeJournal(root, slot, bootCount, journal.pending)
  }

  fun recordPending(context: Context, journal: PendingSwitchJournal) =
    recordPending(rootDir(context), journal)

  internal fun recordPending(root: File, journal: PendingSwitchJournal) = synchronized(storeLock) {
    val existing = readJournal(root, includeExpiredPending = true)
    writeJournal(root, existing.lastSwitchedSlot, existing.lastSwitchedBootCount, journal)
  }

  fun clearPending(context: Context, requestId: String? = null) =
    clearPending(rootDir(context), requestId)

  internal fun clearPending(root: File, requestId: String? = null) {
    synchronized(storeLock) {
      val existing = readJournal(root, includeExpiredPending = true)
      val pending = existing.pending ?: return
      if (requestId != null && pending.requestId != requestId) return
      writeJournal(root, existing.lastSwitchedSlot, existing.lastSwitchedBootCount, null)
    }
  }

  fun completePending(context: Context, requestId: String, succeeded: Boolean) =
    completePending(rootDir(context), requestId, succeeded, currentBootCount(context))

  internal fun completePending(
    root: File,
    requestId: String,
    succeeded: Boolean,
    bootCount: Int? = null,
  ) = synchronized(storeLock) {
    val existing = readJournal(root, includeExpiredPending = true)
    val matching = existing.pending?.takeIf { it.requestId == requestId }
    val nextLast = if (succeeded && matching != null) matching.targetSlot else existing.lastSwitchedSlot
    val nextBoot = if (succeeded && matching != null) bootCount else existing.lastSwitchedBootCount
    val nextPending = if (matching != null) null else existing.pending
    if (nextLast != existing.lastSwitchedSlot ||
      nextBoot != existing.lastSwitchedBootCount ||
      nextPending != existing.pending
    ) {
      writeJournal(root, nextLast, nextBoot, nextPending)
    }
  }

  /**
   * Imports an APK from a SAF content URI into [slot] with single-pass SHA-256 hashing,
   * bounded size enforcement, offline archive verification, and atomic rename.
   */
  fun importApk(context: Context, slot: LauncherSwitchSlot, uri: Uri): ApkValidationResult {
    val root = rootDir(context)
    if (!ensureDirectory(root)) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    }
    if (!hasSufficientSpace(root, expectedBytes = null)) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.INSUFFICIENT_STORAGE)
    }
    val stream = try {
      context.contentResolver.openInputStream(uri)
    } catch (_: Exception) {
      null
    } ?: return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    return stream.use { input ->
      stageValidateAndCommit(
        pm = context.packageManager,
        root = root,
        slot = slot,
        source = SlotSource.IMPORTED,
        input = input,
        knownSizeBytes = null,
      )
    }
  }

  /**
   * Captures the currently installed `com.miui.home` APK directly from `ApplicationInfo.sourceDir`
   * on-demand (never on app startup). Skips copying when the cached slot already matches, and when
   * [preserveImported] is true never overwrites an explicitly imported APK in [slot].
   */
  fun captureCurrentLauncher(
    context: Context,
    slot: LauncherSwitchSlot,
    preserveImported: Boolean = false,
  ): ApkValidationResult {
    val pm = context.packageManager
    val pkgInfo = try {
      pm.getPackageInfo(
        MIUI_HOME_PACKAGE,
        PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
      )
    } catch (_: Exception) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    }
    val appInfo = pkgInfo.applicationInfo
      ?: return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    if (!appInfo.splitSourceDirs.isNullOrEmpty()) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.HAS_SPLITS)
    }
    val sourceFile = appInfo.sourceDir?.let(::File)?.takeIf { it.isFile && it.canRead() }
      ?: return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    val root = rootDir(context)
    val existing = readSlot(root, slot)
    if (preserveImported && existing?.source == SlotSource.IMPORTED) {
      return ApkValidationResult.Valid(
        ValidatedApkInfo(
          packageName = MIUI_HOME_PACKAGE,
          versionName = existing.versionName,
          versionCode = existing.versionCode,
          minSdk = appInfo.minSdkVersion,
          sha256 = existing.sha256,
          sizeBytes = existing.sizeBytes,
          certSha256 = existing.certSha256,
          isOfficialOpenMiuiHomeCert = existing.isOfficialOpenMiuiHomeCert,
          vcsRevision = existing.vcsRevision,
        ),
      )
    }
    if (existing != null && existing.versionCode == pkgInfo.longVersionCode &&
      existing.sizeBytes == sourceFile.length()
    ) {
      val currentSha = runCatching { computeFileSha256(sourceFile) }.getOrNull()
      if (currentSha != null && currentSha == existing.sha256) {
        return ApkValidationResult.Valid(
          ValidatedApkInfo(
            packageName = MIUI_HOME_PACKAGE,
            versionName = existing.versionName,
            versionCode = existing.versionCode,
            minSdk = appInfo.minSdkVersion,
            sha256 = existing.sha256,
            sizeBytes = existing.sizeBytes,
            certSha256 = existing.certSha256,
            isOfficialOpenMiuiHomeCert = existing.isOfficialOpenMiuiHomeCert,
            vcsRevision = existing.vcsRevision,
          ),
        )
      }
    }
    if (!ensureDirectory(root)) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    }
    if (!hasSufficientSpace(root, expectedBytes = sourceFile.length())) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.INSUFFICIENT_STORAGE)
    }
    return try {
      FileInputStream(sourceFile).use { input ->
        stageValidateAndCommit(
          pm = pm,
          root = root,
          slot = slot,
          source = SlotSource.CAPTURED,
          input = input,
          knownSizeBytes = sourceFile.length(),
          preserveImported = preserveImported,
        )
      }
    } catch (_: Exception) {
      ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    }
  }

  internal fun hasSufficientSpace(dir: File, expectedBytes: Long?): Boolean {
    val usable = dir.usableSpace
    if (usable <= 0L) return false
    val required = if (expectedBytes != null && expectedBytes > 0L) {
      maxOf(expectedBytes * 5L / 2L, expectedBytes + MIN_FREE_BUFFER_BYTES)
    } else {
      MIN_FREE_BUFFER_BYTES
    }
    return usable >= required
  }

  internal fun stageValidateAndCommit(
    pm: PackageManager,
    root: File,
    slot: LauncherSwitchSlot,
    source: SlotSource,
    input: InputStream,
    knownSizeBytes: Long?,
    currentSdk: Int = Build.VERSION.SDK_INT,
    nowWallMs: Long = System.currentTimeMillis(),
    preserveImported: Boolean = false,
    validator: (File, LauncherSwitchSlot, String, Long, Int) -> ApkValidationResult = { file, target, sha, size, sdk ->
      OpenMiuiHomeSupport.validateApkArchive(pm, file, target, sha, size, sdk)
    },
  ): ApkValidationResult {
    val dir = slotDir(root, slot)
    if (!ensureDirectory(dir)) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    }
    val tmpApk = File(dir, "base.apk.tmp.${SystemClock.elapsedRealtimeNanos()}")
    try {
      val (sizeBytes, sha256) = streamWithSha256(input, tmpApk, MAX_LAUNCHER_APK_BYTES)
        ?: return ApkValidationResult.Rejected(ApkArchiveRejectReason.TOO_LARGE)
      if (knownSizeBytes != null && sizeBytes != knownSizeBytes) {
        return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
      }
      if (!hasSufficientSpace(dir, sizeBytes)) {
        return ApkValidationResult.Rejected(ApkArchiveRejectReason.INSUFFICIENT_STORAGE)
      }
      val result = validator(tmpApk, slot, sha256, sizeBytes, currentSdk)
      if (result !is ApkValidationResult.Valid) return result
      val meta = CachedLauncherSlot(
        slot = slot,
        versionName = result.info.versionName,
        versionCode = result.info.versionCode,
        sha256 = sha256,
        sizeBytes = sizeBytes,
        certSha256 = result.info.certSha256,
        isOfficialOpenMiuiHomeCert = result.info.isOfficialOpenMiuiHomeCert,
        source = source,
        updatedAtMs = nowWallMs,
        vcsRevision = result.info.vcsRevision,
      )
      synchronized(storeLock) {
        if (preserveImported && readSlot(root, slot)?.source == SlotSource.IMPORTED) {
          val kept = readSlot(root, slot)!!
          return ApkValidationResult.Valid(
            ValidatedApkInfo(
              packageName = MIUI_HOME_PACKAGE,
              versionName = kept.versionName,
              versionCode = kept.versionCode,
              minSdk = currentSdk,
              sha256 = kept.sha256,
              sizeBytes = kept.sizeBytes,
              certSha256 = kept.certSha256,
              isOfficialOpenMiuiHomeCert = kept.isOfficialOpenMiuiHomeCert,
              vcsRevision = kept.vcsRevision,
            ),
          )
        }
        val targetApk = slotApkFile(root, slot)
        if (!replaceAtomically(tmpApk, targetApk)) {
          return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
        }
        if (!writeAtomicText(slotMetaFile(root, slot), encodeSlotMeta(meta))) {
          targetApk.delete()
          return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
        }
      }
      return result
    } catch (_: IOException) {
      return ApkValidationResult.Rejected(ApkArchiveRejectReason.UNREADABLE_OR_CORRUPT)
    } finally {
      if (tmpApk.exists()) tmpApk.delete()
    }
  }

  internal fun streamWithSha256(input: InputStream, outputFile: File, maxBytes: Long): Pair<Long, String>? {
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    val buffer = ByteArray(64 * 1024)
    FileOutputStream(outputFile).use { out ->
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        total += read
        if (total > maxBytes) return null
        digest.update(buffer, 0, read)
        out.write(buffer, 0, read)
      }
      out.flush()
      out.fd.sync()
    }
    if (total <= 0L) return null
    val hex = digest.digest().joinToString("") { "%02x".format(it) }
    return total to hex
  }

  internal fun computeFileSha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    FileInputStream(file).use { input ->
      while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read > 0) digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }

  internal fun encodeSlotMeta(meta: CachedLauncherSlot): String = JSONObject().apply {
    put("slot", meta.slot.wire)
    put("versionName", meta.versionName ?: JSONObject.NULL)
    put("versionCode", meta.versionCode)
    put("sha256", meta.sha256)
    put("sizeBytes", meta.sizeBytes)
    put("certSha256", meta.certSha256 ?: JSONObject.NULL)
    put("isOfficialOpenMiuiHomeCert", meta.isOfficialOpenMiuiHomeCert)
    put("source", meta.source.wire)
    put("updatedAtMs", meta.updatedAtMs)
    if (meta.vcsRevision != null) put("vcsRevision", meta.vcsRevision)
  }.toString()

  internal fun decodeSlotMeta(raw: String, expectedSlot: LauncherSwitchSlot): CachedLauncherSlot? {
    val obj = JSONObject(raw)
    val slot = LauncherSwitchSlot.fromWire(obj.optString("slot")) ?: return null
    if (slot != expectedSlot) return null
    val sha = obj.optString("sha256").takeIf { it.length == 64 } ?: return null
    val size = obj.optLong("sizeBytes", -1L).takeIf { it > 0L } ?: return null
    val code = obj.optLong("versionCode", -1L).takeIf { it > 0L } ?: return null
    val source = SlotSource.fromWire(obj.optString("source")) ?: SlotSource.IMPORTED
    return CachedLauncherSlot(
      slot = slot,
      versionName = obj.optString("versionName").takeIf { it.isNotEmpty() && it != "null" },
      versionCode = code,
      sha256 = sha,
      sizeBytes = size,
      certSha256 = obj.optString("certSha256").takeIf { it.isNotEmpty() && it != "null" },
      isOfficialOpenMiuiHomeCert = obj.optBoolean("isOfficialOpenMiuiHomeCert", false),
      source = source,
      updatedAtMs = obj.optLong("updatedAtMs", 0L),
      vcsRevision = obj.optString("vcsRevision").takeIf { it.isNotEmpty() && it != "null" },
    )
  }

  private data class ParsedJournal(
    val lastSwitchedSlot: LauncherSwitchSlot?,
    val lastSwitchedBootCount: Int?,
    val pending: PendingSwitchJournal?,
  )

  private fun readJournal(
    root: File,
    nowWallMs: Long = System.currentTimeMillis(),
    includeExpiredPending: Boolean = false,
  ): ParsedJournal {
    val file = journalFile(root)
    if (!file.isFile) return ParsedJournal(null, null, null)
    return runCatching {
      val obj = JSONObject(file.readText())
      val last = LauncherSwitchSlot.fromWire(obj.optString("lastSwitchedSlot"))
      val bootCount = if (obj.has("lastSwitchedBootCount") && !obj.isNull("lastSwitchedBootCount")) {
        obj.optInt("lastSwitchedBootCount", -1).takeIf { it >= 0 }
      } else null
      val pendingObj = obj.optJSONObject("pending")
      val pending = pendingObj?.let { p ->
        val requestId = p.optString("requestId").takeIf(String::isNotEmpty) ?: return@let null
        val target = LauncherSwitchSlot.fromWire(p.optString("targetSlot")) ?: return@let null
        val started = p.optLong("startedAtMs", 0L)
        if (!includeExpiredPending && (started <= 0L || nowWallMs - started > PENDING_EXPIRY_MS)) return@let null
        val expectedCode = if (p.has("expectedVersionCode") && !p.isNull("expectedVersionCode")) {
          p.optLong("expectedVersionCode")
        } else null
        PendingSwitchJournal(requestId, target, expectedCode, started)
      }
      ParsedJournal(last, bootCount, pending)
    }.getOrDefault(ParsedJournal(null, null, null))
  }

  private fun writeJournal(
    root: File,
    last: LauncherSwitchSlot?,
    lastBootCount: Int?,
    pending: PendingSwitchJournal?,
  ) {
    if (!ensureDirectory(root)) return
    val obj = JSONObject()
    if (last != null) obj.put("lastSwitchedSlot", last.wire)
    if (lastBootCount != null && lastBootCount >= 0) obj.put("lastSwitchedBootCount", lastBootCount)
    if (pending != null) {
      obj.put(
        "pending",
        JSONObject().apply {
          put("requestId", pending.requestId)
          put("targetSlot", pending.targetSlot.wire)
          if (pending.expectedVersionCode != null) put("expectedVersionCode", pending.expectedVersionCode)
          put("startedAtMs", pending.startedAtMs)
        },
      )
    }
    val _ = runCatching { writeAtomicText(journalFile(root), obj.toString()) }
  }

  private fun writeAtomicText(target: File, content: String): Boolean {
    val tmp = File(target.parentFile, "${target.name}.tmp.${System.nanoTime()}")
    return try {
      FileOutputStream(tmp).use { out ->
        out.write(content.toByteArray(Charsets.UTF_8))
        out.flush()
        out.fd.sync()
      }
      replaceAtomically(tmp, target)
    } catch (_: IOException) {
      false
    } finally {
      if (tmp.exists()) tmp.delete()
    }
  }

  private fun replaceAtomically(source: File, target: File): Boolean {
    if (source.renameTo(target)) return true
    if (target.exists() && target.delete() && source.renameTo(target)) return true
    return false
  }

  private fun ensureDirectory(dir: File): Boolean = dir.isDirectory || dir.mkdirs()
}

/**
 * Single-use expiring token map allowing `system_server` (UID 1000) to open cached slot APKs
 * read-only via `RuntimeStatusProvider.openFile` without path traversal.
 */
internal object LauncherSwitchHandoffs {
  private const val TOKEN_TTL_MS = 120_000L
  private val tokenPattern = Regex("[a-f0-9]{32}")
  private val random = SecureRandom()

  private data class Entry(val slot: LauncherSwitchSlot, val expiresAtElapsed: Long)

  private val entries = ConcurrentHashMap<String, Entry>()

  fun validToken(token: String?): Boolean = token != null && tokenPattern.matches(token)

  fun issueToken(
    context: Context,
    slot: LauncherSwitchSlot,
    nowElapsedMs: Long = SystemClock.elapsedRealtime(),
  ): Pair<String, CachedLauncherSlot>? {
    prune(nowElapsedMs)
    val cached = LauncherSwitchStore.readSlot(context, slot) ?: return null
    val bytes = ByteArray(16)
    random.nextBytes(bytes)
    val token = bytes.joinToString("") { "%02x".format(it) }
    entries[token] = Entry(slot, nowElapsedMs + TOKEN_TTL_MS)
    return token to cached
  }

  fun revoke(token: String) {
    entries.remove(token)
  }

  fun resolveFile(
    context: Context,
    token: String,
    nowElapsedMs: Long = SystemClock.elapsedRealtime(),
  ): File = resolveFile(LauncherSwitchStore.rootDir(context), token, nowElapsedMs)

  internal fun resolveFile(
    root: File,
    token: String,
    nowElapsedMs: Long = SystemClock.elapsedRealtime(),
  ): File {
    require(validToken(token)) { "Invalid launcher switch handoff token" }
    val entry = entries.remove(token) ?: throw IllegalArgumentException("Unknown or consumed handoff token")
    require(entry.expiresAtElapsed >= nowElapsedMs) { "Expired launcher switch handoff token" }
    val rootCanonical = root.canonicalFile
    val target = LauncherSwitchStore.slotApkFile(rootCanonical, entry.slot).canonicalFile
    val rootPrefix = rootCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
    require(target.path.startsWith(rootPrefix)) { "Handoff path escaped launcher switch directory" }
    require(target.isFile && target.canRead()) { "Cached launcher APK is missing" }
    return target
  }

  internal fun registerForTests(token: String, slot: LauncherSwitchSlot, expiresAtElapsed: Long) {
    entries[token] = Entry(slot, expiresAtElapsed)
  }

  internal fun clearForTests() {
    entries.clear()
  }

  private fun prune(nowElapsedMs: Long) {
    entries.entries.removeIf { it.value.expiresAtElapsed < nowElapsedMs }
  }
}
