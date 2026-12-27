package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import kotlin.coroutines.resume

internal data class AiHdIconBatchProgress(
  val requestId: String,
  val op: Int,
  val completed: Int,
  val total: Int,
  val currentPackage: String? = null,
)

internal data class AiHdIconActionResult(
  val ok: Boolean,
  val succeeded: Int = 0,
  val skipped: Int = 0,
  val failed: Int = 0,
  val skippedPackages: List<String> = emptyList(),
  val detail: String? = null,
  val snapshot: AiHdIconEnvironmentSnapshot? = null,
)

/**
 * Signature-protected ordered broadcast + `RuntimeStatusProvider` callback protocol between the
 * KeiHome App and `system_server` for AI HD Icon diagnostics, backfill, deletion, cache sync,
 * and batched third-party icon pack NPU super-resolution.
 */
internal object AiHdIconProtocol {
  const val ACTION = BuildConfig.APPLICATION_ID + ".AI_HD_ICON_CONTROL"
  const val PERMISSION = BuildConfig.APPLICATION_ID + ".permission.AI_HD_ICON_CONTROL"

  const val OP_QUERY_STATUS = 1
  const val OP_GENERATE_APPS = 2
  const val OP_DELETE_APPS = 3
  const val OP_SYNC_SYSTEM_ICONS = 4
  const val OP_UPSCALE_PACK_BATCH = 5
  const val OP_RESET_FEATURE_CACHE = 6
  const val OP_QUERY_EXCLUSIONS = 7

  const val RESULT_OK = 1
  const val RESULT_ACCEPTED = 2
  const val RESULT_REJECTED = 3

  const val EXTRA_OP = "op"
  const val EXTRA_DEADLINE = "deadline"
  const val EXTRA_REQUEST_ID = "request_id"
  const val EXTRA_PACKAGES = "packages"
  const val EXTRA_CLEAR_ALL = "clear_all"
  const val EXTRA_REFRESH = "refresh"
  const val EXTRA_TOKEN = "token"
  const val EXTRA_TARGET_SIZE = "target_size"
  const val EXTRA_UNLOCK_REQUESTED = "unlock_requested"

  const val RESULT_SNAPSHOT = "snapshot"
  const val RESULT_DETAIL = "detail"
  const val RESULT_SUCCEEDED = "succeeded"
  const val RESULT_SKIPPED = "skipped"
  const val RESULT_FAILED = "failed"
  const val RESULT_SKIPPED_PACKAGES = "skipped_packages"
  const val RESULT_OK_BOOL = "ok"

  const val DETAIL_PREFIX_CODE = "code:"
  const val DETAIL_PREFIX_CODES = "codes:"
  const val DETAIL_SERVICE_UNINITIALIZED = "code:-1"
  const val DETAIL_MODEL_INFERENCE_FAILED = "code:-2"

  const val PROVIDER_PROGRESS_METHOD = "ai_hd_icon_progress"
  const val PROVIDER_DONE_METHOD = "ai_hd_icon_done"

  const val PATH_SYSTEM_ICONS_SYNC = "ai-icons-sync"
  const val PATH_UPSCALE_IN = "ai-upscale-in"
  const val PATH_UPSCALE_OUT = "ai-upscale-out"

  const val BROADCAST_DEADLINE_MS = 4_000L
  const val MAX_BATCH_PACKAGES = 256
  private val tokenPattern = Regex("[a-fA-F0-9]{16,64}")

  fun validToken(token: String?): Boolean = token != null && tokenPattern.matches(token)

  fun validBroadcast(op: Int, deadline: Long, now: Long): Boolean =
    op in OP_QUERY_STATUS..OP_QUERY_EXCLUSIONS &&
      deadline > now &&
      deadline - now <= BROADCAST_DEADLINE_MS
}

internal object AiHdIconInbox {
  private val pending = ConcurrentHashMap<String, CompletableDeferred<AiHdIconActionResult>>()
  private val mutableProgress = MutableStateFlow<AiHdIconBatchProgress?>(null)
  val progress: StateFlow<AiHdIconBatchProgress?> = mutableProgress.asStateFlow()

  fun register(requestId: String): CompletableDeferred<AiHdIconActionResult> {
    val deferred = CompletableDeferred<AiHdIconActionResult>()
    pending[requestId] = deferred
    return deferred
  }

  fun cancel(requestId: String) {
    pending.remove(requestId)?.cancel()
    if (mutableProgress.value?.requestId == requestId) mutableProgress.value = null
  }

  fun acceptProgress(extras: Bundle?): Boolean {
    val requestId = extras?.getString(AiHdIconProtocol.EXTRA_REQUEST_ID)?.takeIf { it.isNotEmpty() } ?: return false
    if (!pending.containsKey(requestId)) return false
    mutableProgress.value = AiHdIconBatchProgress(
      requestId = requestId,
      op = extras.getInt(AiHdIconProtocol.EXTRA_OP, 0),
      completed = extras.getInt("completed", 0).coerceAtLeast(0),
      total = extras.getInt("total", 0).coerceAtLeast(0),
      currentPackage = extras.getString("current_package")?.takeIf { it.isNotEmpty() },
    )
    return true
  }

  fun acceptDone(extras: Bundle?): Boolean {
    val requestId = extras?.getString(AiHdIconProtocol.EXTRA_REQUEST_ID)?.takeIf { it.isNotEmpty() } ?: return false
    val waiter = pending.remove(requestId) ?: return false
    if (mutableProgress.value?.requestId == requestId) mutableProgress.value = null
    val result = AiHdIconActionResult(
      ok = extras.getBoolean(AiHdIconProtocol.RESULT_OK_BOOL, false),
      succeeded = extras.getInt(AiHdIconProtocol.RESULT_SUCCEEDED, 0),
      skipped = extras.getInt(AiHdIconProtocol.RESULT_SKIPPED, 0),
      failed = extras.getInt(AiHdIconProtocol.RESULT_FAILED, 0),
      skippedPackages = extras.getStringArrayList(AiHdIconProtocol.RESULT_SKIPPED_PACKAGES).orEmpty(),
      detail = extras.getString(AiHdIconProtocol.RESULT_DETAIL)?.takeIf { it.isNotEmpty() },
      snapshot = AiHdIconEnvironmentSnapshot.decode(extras.getString(AiHdIconProtocol.RESULT_SNAPSHOT)),
    )
    waiter.complete(result)
    return true
  }
}

/** Temporary handoff files served through `RuntimeStatusProvider.openFile` for UID 1000 only. */
internal object AiHdIconHandoffStorage {
  private const val DIR_NAME = "ai-hd-handoff"

  private fun dir(context: Context): File = File(context.cacheDir, DIR_NAME).apply { mkdirs() }

  fun syncArchiveFile(context: Context, token: String): File {
    require(AiHdIconProtocol.validToken(token))
    return File(dir(context), "sync-$token.zip")
  }

  fun upscaleInputFile(context: Context, token: String): File {
    require(AiHdIconProtocol.validToken(token))
    return File(dir(context), "in-$token.zip")
  }

  fun upscaleOutputFile(context: Context, token: String): File {
    require(AiHdIconProtocol.validToken(token))
    return File(dir(context), "out-$token.zip")
  }

  fun newToken(): String = UUID.randomUUID().toString().replace("-", "")

  fun cleanupToken(context: Context, token: String) {
    try { syncArchiveFile(context, token).delete() } catch (_: Throwable) {}
    try { upscaleInputFile(context, token).delete() } catch (_: Throwable) {}
    try { upscaleOutputFile(context, token).delete() } catch (_: Throwable) {}
  }

  fun sweepStale(context: Context, maxAgeMs: Long = 30 * 60_000L) {
    val cutoff = System.currentTimeMillis() - maxAgeMs
    dir(context).listFiles()?.forEach { file ->
      if (file.isFile && file.lastModified() < cutoff) {
        try { file.delete() } catch (_: Throwable) {}
      }
    }
  }
}

internal object AiHdIconClient {
  private val callbackHandler = Handler(Looper.getMainLooper())

  suspend fun queryStatus(context: Context, timeoutMs: Long = 3_500L): AiHdIconEnvironmentSnapshot? =
    withContext(Dispatchers.IO) {
      val reply = sendOrdered(
        context = context,
        op = AiHdIconProtocol.OP_QUERY_STATUS,
        timeoutMs = timeoutMs,
      ) ?: return@withContext null
      if (reply.first != AiHdIconProtocol.RESULT_OK) return@withContext null
      AiHdIconEnvironmentSnapshot.decode(reply.second?.getString(AiHdIconProtocol.RESULT_SNAPSHOT))
    }

  suspend fun resetFeatureCache(
    context: Context,
    unlockRequested: Boolean? = null,
    timeoutMs: Long = 2_000L,
  ): Boolean =
    withContext(Dispatchers.IO) {
      val reply = sendOrdered(
        context = context,
        op = AiHdIconProtocol.OP_RESET_FEATURE_CACHE,
        timeoutMs = timeoutMs,
        configure = { intent ->
          if (unlockRequested != null) {
            intent.putExtra(AiHdIconProtocol.EXTRA_UNLOCK_REQUESTED, unlockRequested)
          }
        },
      )
      reply?.first == AiHdIconProtocol.RESULT_OK
    }

  suspend fun queryExclusions(
    context: Context,
    forceRefresh: Boolean = false,
    timeoutMs: Long = 5_000L,
  ): AiHdIconEnvironmentSnapshot? = withContext(Dispatchers.IO) {
    val requestId = AiHdIconHandoffStorage.newToken()
    val deferred = AiHdIconInbox.register(requestId)
    try {
      val reply = sendOrdered(
        context = context,
        op = AiHdIconProtocol.OP_QUERY_EXCLUSIONS,
        timeoutMs = 2_500L,
        configure = { intent ->
          intent.putExtra(AiHdIconProtocol.EXTRA_REQUEST_ID, requestId)
          intent.putExtra(AiHdIconProtocol.EXTRA_REFRESH, forceRefresh)
        },
      )
      if (reply == null || reply.first != AiHdIconProtocol.RESULT_ACCEPTED) {
        AiHdIconInbox.cancel(requestId)
        return@withContext null
      }
      withTimeoutOrNull(timeoutMs) { deferred.await() }?.snapshot
    } finally {
      AiHdIconInbox.cancel(requestId)
    }
  }

  suspend fun deleteIcons(
    context: Context,
    packages: List<String> = emptyList(),
    clearAll: Boolean = false,
    timeoutMs: Long = 4_000L,
  ): AiHdIconActionResult = withContext(Dispatchers.IO) {
    val reply = sendOrdered(
      context = context,
      op = AiHdIconProtocol.OP_DELETE_APPS,
      timeoutMs = timeoutMs,
      configure = { intent ->
        intent.putExtra(AiHdIconProtocol.EXTRA_CLEAR_ALL, clearAll)
        if (packages.isNotEmpty()) {
          intent.putStringArrayListExtra(AiHdIconProtocol.EXTRA_PACKAGES, ArrayList(packages))
        }
      },
    ) ?: return@withContext AiHdIconActionResult(ok = false, detail = "system_server did not respond")
    val extras = reply.second
    AiHdIconActionResult(
      ok = reply.first == AiHdIconProtocol.RESULT_OK && extras?.getBoolean(AiHdIconProtocol.RESULT_OK_BOOL, true) != false,
      succeeded = extras?.getInt(AiHdIconProtocol.RESULT_SUCCEEDED, 0) ?: 0,
      failed = extras?.getInt(AiHdIconProtocol.RESULT_FAILED, 0) ?: 0,
      detail = extras?.getString(AiHdIconProtocol.RESULT_DETAIL),
      snapshot = AiHdIconEnvironmentSnapshot.decode(extras?.getString(AiHdIconProtocol.RESULT_SNAPSHOT)),
    )
  }

  suspend fun generateApps(
    context: Context,
    packages: List<String>,
    refresh: Boolean = true,
    timeoutMs: Long = 180_000L,
  ): AiHdIconActionResult = withContext(Dispatchers.IO) {
    if (packages.isEmpty()) return@withContext AiHdIconActionResult(ok = true)
    val capped = packages.distinct().take(AiHdIconProtocol.MAX_BATCH_PACKAGES)
    val requestId = AiHdIconHandoffStorage.newToken()
    val deferred = AiHdIconInbox.register(requestId)
    try {
      val reply = sendOrdered(
        context = context,
        op = AiHdIconProtocol.OP_GENERATE_APPS,
        timeoutMs = 3_500L,
        configure = { intent ->
          intent.putExtra(AiHdIconProtocol.EXTRA_REQUEST_ID, requestId)
          intent.putExtra(AiHdIconProtocol.EXTRA_REFRESH, refresh)
          intent.putStringArrayListExtra(AiHdIconProtocol.EXTRA_PACKAGES, ArrayList(capped))
        },
      )
      if (reply == null || reply.first != AiHdIconProtocol.RESULT_ACCEPTED) {
        AiHdIconInbox.cancel(requestId)
        return@withContext AiHdIconActionResult(
          ok = false,
          detail = reply?.second?.getString(AiHdIconProtocol.RESULT_DETAIL) ?: "system_server rejected request",
        )
      }
      withTimeoutOrNull(timeoutMs) { deferred.await() }
        ?: AiHdIconActionResult(ok = false, detail = "AI HD icon generation timed out")
    } finally {
      AiHdIconInbox.cancel(requestId)
    }
  }

  /**
   * Copies all PNGs from `/data/system/theme/ai_icon` via `system_server` into [destinationDir],
   * removing stale PNGs that no longer exist on the system partition.
   */
  suspend fun syncSystemIconsToDir(
    context: Context,
    destinationDir: File,
    timeoutMs: Long = 20_000L,
  ): Boolean = withContext(Dispatchers.IO) {
    AiHdIconHandoffStorage.sweepStale(context)
    val token = AiHdIconHandoffStorage.newToken()
    val requestId = AiHdIconHandoffStorage.newToken()
    val archive = AiHdIconHandoffStorage.syncArchiveFile(context, token)
    val deferred = AiHdIconInbox.register(requestId)
    try {
      val reply = sendOrdered(
        context = context,
        op = AiHdIconProtocol.OP_SYNC_SYSTEM_ICONS,
        timeoutMs = 3_500L,
        configure = { intent ->
          intent.putExtra(AiHdIconProtocol.EXTRA_REQUEST_ID, requestId)
          intent.putExtra(AiHdIconProtocol.EXTRA_TOKEN, token)
        },
      )
      if (reply == null || reply.first != AiHdIconProtocol.RESULT_ACCEPTED) return@withContext false
      val done = withTimeoutOrNull(timeoutMs) { deferred.await() } ?: return@withContext false
      if (!done.ok || !archive.isFile) return@withContext false
      unpackSyncedArchive(archive, destinationDir)
      true
    } catch (_: Exception) {
      false
    } finally {
      AiHdIconInbox.cancel(requestId)
      AiHdIconHandoffStorage.cleanupToken(context, token)
    }
  }

  /**
   * Sends a staged ZIP of `<key>.png` low-res raster icons through `system_server` ->
   * `ThemePcBridge` -> Taiyi `IconIsrAbility.processForBuffer` -> output ZIP at [targetSizePx].
   */
  suspend fun upscalePackBatch(
    context: Context,
    token: String,
    targetSizePx: Int = AiHdIconEnvironmentSnapshot.AI_ICON_TARGET_SIZE_PX,
    timeoutMs: Long = 180_000L,
  ): AiHdIconActionResult = withContext(Dispatchers.IO) {
    val requestId = AiHdIconHandoffStorage.newToken()
    val deferred = AiHdIconInbox.register(requestId)
    try {
      val reply = sendOrdered(
        context = context,
        op = AiHdIconProtocol.OP_UPSCALE_PACK_BATCH,
        timeoutMs = 3_500L,
        configure = { intent ->
          intent.putExtra(AiHdIconProtocol.EXTRA_REQUEST_ID, requestId)
          intent.putExtra(AiHdIconProtocol.EXTRA_TOKEN, token)
          intent.putExtra(AiHdIconProtocol.EXTRA_TARGET_SIZE, targetSizePx)
        },
      )
      if (reply == null || reply.first != AiHdIconProtocol.RESULT_ACCEPTED) {
        AiHdIconInbox.cancel(requestId)
        return@withContext AiHdIconActionResult(
          ok = false,
          detail = reply?.second?.getString(AiHdIconProtocol.RESULT_DETAIL) ?: "NPU upscale bridge unavailable",
        )
      }
      withTimeoutOrNull(timeoutMs) { deferred.await() }
        ?: AiHdIconActionResult(ok = false, detail = "NPU upscale batch timed out")
    } finally {
      AiHdIconInbox.cancel(requestId)
    }
  }

  private fun unpackSyncedArchive(archive: File, destinationDir: File) {
    destinationDir.mkdirs()
    val kept = HashSet<String>()
    ZipInputStream(archive.inputStream().buffered()).use { zip ->
      var entry = zip.nextEntry
      while (entry != null) {
        val name = entry.name
        if (!entry.isDirectory && '/' !in name && '\\' !in name && name.endsWith(".png")) {
          val pkg = name.removeSuffix(".png")
          if (os.kei.hyper.home.data.NavigationBackdropPreferences.validPackage(pkg)) {
            val target = File(destinationDir, name)
            val tmp = File(destinationDir, "$name.tmp")
            tmp.outputStream().use { out -> zip.copyTo(out) }
            if (tmp.length() > 0L && tmp.renameTo(target)) {
              kept.add(name)
            } else {
              tmp.delete()
            }
          }
        }
        zip.closeEntry()
        entry = zip.nextEntry
      }
    }
    destinationDir.listFiles()?.forEach { file ->
      if (file.isFile && (file.name.endsWith(".png") || file.name.endsWith(".tmp")) && file.name !in kept) {
        try { file.delete() } catch (_: Throwable) {}
      }
    }
  }

  private suspend fun sendOrdered(
    context: Context,
    op: Int,
    timeoutMs: Long,
    configure: (Intent) -> Unit = {},
  ): Pair<Int, Bundle?>? = withTimeoutOrNull(timeoutMs) {
    suspendCancellableCoroutine { continuation ->
      val intent = Intent(AiHdIconProtocol.ACTION)
        .setPackage("android")
        .putExtra(AiHdIconProtocol.EXTRA_OP, op)
        .putExtra(AiHdIconProtocol.EXTRA_DEADLINE, SystemClock.elapsedRealtime() + AiHdIconProtocol.BROADCAST_DEADLINE_MS)
        .apply(configure)
      val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
      val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, response: Intent) {
          if (continuation.isActive) {
            continuation.resume(resultCode to getResultExtras(false))
          }
        }
      }
      try {
        context.sendOrderedBroadcast(
          intent,
          AiHdIconProtocol.PERMISSION,
          options,
          receiver,
          callbackHandler,
          0,
          null,
          null,
        )
      } catch (_: Exception) {
        if (continuation.isActive) continuation.resume(null)
      }
    }
  }
}
