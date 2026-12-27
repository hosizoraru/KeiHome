package os.kei.hyper.home.xposed

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.AtomicFile
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.zip.ZipFile
import org.json.JSONObject
import os.kei.hyper.home.data.SystemIconFallback
import os.kei.hyper.home.iconpack.IconBuildInventory

internal data class NativeLocalIconRef(
  val localId: String,
  val name: String?,
  val hash: String?,
  val parentHash: String?,
)

internal data class LocalIconSnapshot(
  val localId: String,
  val name: String?,
  val hash: String?,
  val hasNoStoreId: Boolean,
  val inGrants: Boolean,
  val keiHomeDescription: Boolean,
  val buildSource: String?,
  val lastModifiedMs: Long,
) {
  /** Strict KeiHome ownership proof: zero store/online/product IDs plus a KeiHome receipt/marker. */
  val isKeiHomeOwned: Boolean
    get() = hasNoStoreId && (inGrants || keiHomeDescription || !buildSource.isNullOrBlank())
}

internal data class SupersededIconPlan(
  val deleteLocalIds: List<String>,
  val existingLocalIds: Set<String>,
)

internal data class SupersededPruneResult(
  val deletedLocalIds: Set<String> = emptySet(),
  val prunedGrants: Int = 0,
  val prunedVariants: Int = 0,
  val remainingExistingLocalIds: Set<String> = emptySet(),
)

internal data class PendingPostApplyPrune(
  val targetLocalId: String,
  val previousActiveLocalId: String?,
  val createdAtMs: Long,
) {
  fun encode(): String = JSONObject()
    .put("version", 1)
    .put("targetLocalId", targetLocalId)
    .put("previousActiveLocalId", previousActiveLocalId ?: JSONObject.NULL)
    .put("createdAtMs", createdAtMs)
    .toString()

  companion object {
    fun decode(raw: String?): PendingPostApplyPrune? {
      if (raw.isNullOrBlank()) return null
      return runCatching {
        val json = JSONObject(raw)
        if (json.optInt("version", -1) != 1) return@runCatching null
        val target = json.optString("targetLocalId").trim()
        if (target.isEmpty() || target.length > 128) return@runCatching null
        val previous = if (json.isNull("previousActiveLocalId")) null
        else json.optString("previousActiveLocalId").trim().takeIf { it.isNotEmpty() && it.length <= 128 }
        val createdAt = json.optLong("createdAtMs", 0L)
        if (createdAt <= 0L) return@runCatching null
        PendingPostApplyPrune(target, previous, createdAt)
      }.getOrNull()
    }

    fun readFile(file: File): PendingPostApplyPrune? {
      val atomic = AtomicFile(file)
      if (!atomic.baseFile.exists() && !File("${atomic.baseFile.path}.bak").exists()) return null
      return runCatching {
        decode(atomic.readFully().toString(Charsets.UTF_8))
      }.getOrNull()
    }

    fun writeFile(file: File, pending: PendingPostApplyPrune) {
      file.parentFile?.let { dir -> check(dir.isDirectory || dir.mkdirs()) }
      val bytes = pending.encode().toByteArray(Charsets.UTF_8)
      val atomic = AtomicFile(file)
      val stream = atomic.startWrite()
      try {
        stream.write(bytes)
        stream.fd.sync()
        atomic.finishWrite(stream)
      } catch (failure: Throwable) {
        atomic.failWrite(stream)
        throw failure
      }
    }

    fun deleteFile(file: File) {
      val atomic = AtomicFile(file)
      val _ = runCatching { atomic.delete() }
    }
  }
}

/**
 * Identifies and removes superseded KeiHome-imported icon packs inside Xiaomi Themes while
 * strictly preserving:
 * - all Mi Store / preinstalled / non-KeiHome third-party packs,
 * - any currently active or freshly imported protected localId / archive hash,
 * - distinct KeiHome pack styles (keeping the newest/protected copy per logical pack family).
 */
internal object ThemeSupersededIconPruner {
  private const val KEIHOME_DESCRIPTION_PREFIX = "Local icon import by KeiHome."
  private const val MAX_MRM_BYTES = 64 * 1024
  private const val MAX_BUILD_SOURCE_BYTES = 4096
  private val HEX_64 = Regex("[0-9a-f]{64}")

  internal fun hasKeiHomeMrmDescription(jsonText: String): Boolean = runCatching {
    val root = JSONObject(jsonText)
    val descriptions = root.optJSONObject("descriptions") ?: return@runCatching false
    val keys = descriptions.keys()
    while (keys.hasNext()) {
      val value = descriptions.optString(keys.next())
      if (value.startsWith(KEIHOME_DESCRIPTION_PREFIX)) return@runCatching true
    }
    false
  }.getOrDefault(false)

  internal fun readMrmTitle(jsonText: String): String? = runCatching {
    val root = JSONObject(jsonText)
    val titles = root.optJSONObject("titles") ?: return@runCatching null
    titles.optString("fallback").trim().takeIf { it.isNotEmpty() } ?: run {
      val keys = titles.keys()
      while (keys.hasNext()) {
        val value = titles.optString(keys.next()).trim()
        if (value.isNotEmpty()) return@runCatching value
      }
      null
    }
  }.getOrNull()

  internal fun readMrmText(metaFile: File?): String? {
    if (metaFile == null || !metaFile.isFile) return null
    val len = metaFile.length()
    if (len !in 1..MAX_MRM_BYTES) return null
    return runCatching {
      metaFile.inputStream().use { input ->
        val out = ByteArrayOutputStream(len.toInt())
        val buffer = ByteArray(4096)
        while (true) {
          val n = input.read(buffer)
          if (n < 0) break
          if (out.size() + n > MAX_MRM_BYTES) return@runCatching null
          out.write(buffer, 0, n)
        }
        out.toString(Charsets.UTF_8.name())
      }
    }.getOrNull()
  }

  internal fun readBuildSourceFromArchive(archive: File?): String? {
    if (archive == null || !archive.isFile) return null
    return runCatching {
      ZipFile(archive).use { zip ->
        val entry = zip.getEntry(IconBuildInventory.SOURCE_PATH) ?: return@use null
        if (entry.size !in 1..MAX_BUILD_SOURCE_BYTES) return@use null
        zip.getInputStream(entry).use { input ->
          val out = ByteArrayOutputStream(entry.size.toInt())
          val buffer = ByteArray(1024)
          while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (out.size() + n > MAX_BUILD_SOURCE_BYTES) return@use null
            out.write(buffer, 0, n)
          }
          out.toString(Charsets.UTF_8.name()).trim().takeIf { it.isNotEmpty() }
        }
      }
    }.getOrNull()
  }

  /**
   * Computes which superseded KeiHome local icon packs may safely be deleted.
   *
   * Pure and deterministic: zero Android framework or file I/O dependencies.
   */
  internal fun plan(
    snapshots: List<LocalIconSnapshot>,
    protectedLocalIds: Set<String>,
    activeHash: String? = null,
  ): SupersededIconPlan {
    val existingLocalIds = snapshots.mapTo(LinkedHashSet()) { it.localId }
    val owned = snapshots.filter { it.isKeiHomeOwned }
    if (owned.size <= 1) return SupersededIconPlan(emptyList(), existingLocalIds)

    val normalizedActiveHash = activeHash?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
    fun isProtected(item: LocalIconSnapshot): Boolean =
      item.localId in protectedLocalIds ||
        (normalizedActiveHash != null && item.hash?.lowercase(Locale.ROOT) == normalizedActiveHash)

    val groups = groupByLogicalPackFamily(owned)
    val toDelete = ArrayList<String>()
    for (group in groups) {
      if (group.size <= 1) continue
      val protectedMembers = group.filter(::isProtected)
      if (protectedMembers.isNotEmpty()) {
        // Keep all protected members (e.g. both old-active and new-imported during Phase 1,
        // or only new-active during Phase 2) and delete every other superseded copy in the family.
        for (item in group) {
          if (!isProtected(item)) toDelete += item.localId
        }
      } else {
        // Inactive pack family with pre-existing historical duplicates: retain only the newest copy.
        val newest = group.maxWith(
          compareBy<LocalIconSnapshot> { it.lastModifiedMs }.thenBy { it.localId },
        )
        for (item in group) {
          if (item.localId != newest.localId) toDelete += item.localId
        }
      }
    }
    return SupersededIconPlan(toDelete, existingLocalIds)
  }

  /**
   * Groups KeiHome-owned packs into logical pack families:
   * - `coloros:<style>:*` -> one family per ColorOS style (deduplicates ART+/appearance/asset rebuilds)
   * - `installed:<pkg>` / `apk:<pkg>` -> one family per installed icon pack APK
   * - other explicit non-hash IDs -> one family per baseSourceId
   * - 64-hex imported/generated ZIPs (e.g. Perfect Icons, Apple, imported ZIP) & legacy KeiHome packs ->
   *   union-find by matching 64-hex `baseSourceId` OR matching non-blank normalized title, so
   *   regenerated Perfect ZIPs (new SHA-256, same title) and renamed re-exports (same SHA-256)
   *   deduplicate while distinct styles (`HyperOS4.zip` vs `Hyper.zip` vs `完美图标补全计划`) remain separate.
   */
  private fun groupByLogicalPackFamily(owned: List<LocalIconSnapshot>): List<List<LocalIconSnapshot>> {
    val parent = IntArray(owned.size) { it }
    fun find(x: Int): Int {
      var cur = x
      while (parent[cur] != cur) {
        parent[cur] = parent[parent[cur]]
        cur = parent[cur]
      }
      return cur
    }
    fun union(a: Int, b: Int) {
      val ra = find(a)
      val rb = find(b)
      if (ra != rb) parent[rb] = ra
    }

    val keyOwners = HashMap<String, Int>()
    fun registerKey(index: Int, key: String) {
      val existing = keyOwners.putIfAbsent(key, index)
      if (existing != null) union(existing, index)
    }

    for ((index, item) in owned.withIndex()) {
      val baseId = item.buildSource
        ?.substringBefore('\n')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let(SystemIconFallback::baseSourceId)
      val normalizedTitle = item.name?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
      when {
        baseId != null && baseId.startsWith("coloros:") -> {
          val style = baseId.split(':', limit = 4).getOrNull(1)?.takeIf { it.isNotEmpty() } ?: baseId
          registerKey(index, "coloros:$style")
        }
        baseId != null && (baseId.startsWith("installed:") || baseId.startsWith("apk:")) -> {
          val pkg = baseId.substringAfter(':').trim()
          if (pkg.isNotEmpty()) registerKey(index, "installed:$pkg")
        }
        baseId != null && !HEX_64.matches(baseId.lowercase(Locale.ROOT)) -> {
          registerKey(index, "id:$baseId")
        }
        else -> {
          // Imported ZIP / Perfect Icons / Apple / legacy KeiHome pack without buildSource.
          if (baseId != null) registerKey(index, "hash:${baseId.lowercase(Locale.ROOT)}")
          if (normalizedTitle != null) registerKey(index, "title:$normalizedTitle")
        }
      }
    }

    val grouped = LinkedHashMap<Int, MutableList<LocalIconSnapshot>>()
    for ((index, item) in owned.withIndex()) {
      grouped.getOrPut(find(index)) { ArrayList() }.add(item)
    }
    return grouped.values.toList()
  }

  /**
   * Executes superseded icon pack cleanup inside `com.android.thememanager`.
   * Never deletes any non-KeiHome pack or protected/active pack.
   */
  internal fun execute(
    native: IBinder,
    context: Context,
    keepLocalIds: Set<String>,
    activeLocalId: String?,
    activeHash: String?,
    inspectSnapshots: (Context, List<NativeLocalIconRef>) -> List<LocalIconSnapshot>,
    activeAppearanceLocalId: (Context) -> String?,
    pruneGrants: (Context, deletedLocalIds: Set<String>, existingLocalIds: Set<String>, protectedLocalIds: Set<String>) -> Int,
    pruneVariants: (Context, deletedLocalIds: Set<String>, existingLocalIds: Set<String>, protectedLocalIds: Set<String>) -> Int,
    log: (priority: Int, message: String, failure: Throwable?) -> Unit,
  ): SupersededPruneResult {
    val token = Binder.clearCallingIdentity()
    try {
      val rawIcons = queryNativeLocalIcons(native)
      val activeAppearanceId = runCatching { activeAppearanceLocalId(context) }.getOrNull()
      val protectedIds = buildSet {
        addAll(keepLocalIds)
        if (!activeLocalId.isNullOrBlank()) add(activeLocalId)
        if (!activeAppearanceId.isNullOrBlank()) add(activeAppearanceId)
      }
      val snapshots = inspectSnapshots(context, rawIcons)
      val plan = plan(snapshots, protectedIds, activeHash)
      val deleted = LinkedHashSet<String>()
      for (localId in plan.deleteLocalIds) {
        if (localId in protectedIds) continue
        if (Thread.currentThread().isInterrupted) throw InterruptedException("Superseded icon cleanup interrupted")
        val ok = try {
          deleteNativeIcon(native, localId)
        } catch (failure: Exception) {
          if (failure is InterruptedException) throw failure
          log(Log.WARN, "Could not delete superseded icon pack $localId", failure)
          false
        }
        if (ok) deleted += localId
      }
      val remainingExisting = plan.existingLocalIds - deleted
      val prunedGrants = try {
        pruneGrants(context, deleted, remainingExisting, protectedIds)
      } catch (failure: Exception) {
        if (failure is InterruptedException) throw failure
        log(Log.WARN, "Could not prune converted icon grants", failure)
        0
      }
      val prunedVariants = try {
        pruneVariants(context, deleted, remainingExisting, protectedIds)
      } catch (failure: Exception) {
        if (failure is InterruptedException) throw failure
        log(Log.WARN, "Could not prune appearance variant records", failure)
        0
      }
      if (deleted.isNotEmpty() || prunedGrants > 0 || prunedVariants > 0) {
        log(
          Log.INFO,
          "Pruned superseded Themes icons: deleted=${deleted.size}, grants=$prunedGrants, " +
            "variants=$prunedVariants, remaining=${remainingExisting.size}",
          null,
        )
      }
      return SupersededPruneResult(
        deletedLocalIds = deleted,
        prunedGrants = prunedGrants,
        prunedVariants = prunedVariants,
        remainingExistingLocalIds = remainingExisting,
      )
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }

  private fun queryNativeLocalIcons(native: IBinder): List<NativeLocalIconRef> {
    val reply = ThemePcBridge.pcRequest(native, 5, "Icon")
    if (reply.opt("code") != "1") throw IOException("Native Icon inventory failed during cleanup")
    val rows = reply.getJSONObject("value").getJSONArray("localResources")
    if (rows.length() > 700) throw IOException("Unexpected native Icon inventory size: ${rows.length()}")
    val seen = HashSet<String>(rows.length())
    return buildList(rows.length()) {
      repeat(rows.length()) { index ->
        val row = rows.getJSONObject(index)
        val localId = (row.opt("localId") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return@repeat
        if (!seen.add(localId)) return@repeat
        add(
          NativeLocalIconRef(
            localId = localId,
            name = (row.opt("name") as? String)?.trim()?.takeIf { it.isNotEmpty() },
            hash = (row.opt("hash") as? String)?.trim()?.takeIf { it.isNotEmpty() },
            parentHash = (row.opt("parentHash") as? String)?.trim()?.takeIf { it.isNotEmpty() },
          ),
        )
      }
    }
  }

  /**
   * Calls native `IThemePCService.deleteResources("Icon", localId)` (Binder opcode 6, verified
   * identical across Themes 11540..11671 and ThemesPad 91300). Deletes the Icon sub-resource, its
   * Compound parent `.mrm`/`.mrc`/`preview/theme/<parentId>/`, and updates `MemoryDataManager`.
   */
  private fun deleteNativeIcon(native: IBinder, localId: String): Boolean {
    val data = Parcel.obtain()
    val reply = Parcel.obtain()
    return try {
      data.writeInterfaceToken(ThemeIconImportRuntime.PC_DESCRIPTOR)
      data.writeString("Icon")
      data.writeString(localId)
      if (!native.transact(DELETE_RESOURCES_OPCODE, data, reply, 0)) return false
      reply.readException()
      val raw = reply.readString() ?: return false
      JSONObject(raw).opt("code") == "1"
    } finally {
      reply.recycle()
      data.recycle()
    }
  }

  internal const val DELETE_RESOURCES_OPCODE = 6
}
