package os.kei.hyper.home.status

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.ApkValidationResult
import os.kei.hyper.home.data.LauncherEngineKind
import os.kei.hyper.home.data.LauncherSwitchHandoffs
import os.kei.hyper.home.data.LauncherSwitchSlot
import os.kei.hyper.home.data.LauncherSwitchStore
import os.kei.hyper.home.data.OpenMiuiHomeSupport
import os.kei.hyper.home.data.PendingSwitchJournal
import kotlin.coroutines.resume

internal enum class LauncherSwitchFailure {
  SIGNATURE_MISMATCH,
  DOWNGRADE_REJECTED,
  USER_ACTION_REQUIRED,
  TEST_ONLY,
  STORAGE_INSUFFICIENT,
  SYSTEM_OVERLAY_BLOCKED,
  SPLIT_APK_UNSUPPORTED,
  MULTI_USER_BLOCKED,
  BUSY,
  HASH_MISMATCH,
  FRAMEWORK_UNAVAILABLE,
  TIMEOUT,
  UNKNOWN,
}

internal enum class LauncherSwitchPhase(val wire: String) {
  PREPARING("preparing"),
  BACKING_UP_STOCK("backing_up_stock"),
  STREAMING("streaming"),
  COMMITTING("committing"),
  VERIFYING("verifying");

  companion object {
    fun fromWire(value: String?): LauncherSwitchPhase? = entries.firstOrNull { it.wire == value }
  }
}

internal data class LauncherSwitchProgress(
  val requestId: String?,
  val phase: LauncherSwitchPhase,
  val percent: Int? = null,
)

internal data class LauncherSwitchServerState(
  val inFlight: Boolean,
  val requestId: String? = null,
  val factoryIsOpenMiuiHome: Boolean? = null,
  val factoryVersionName: String? = null,
  val factoryVersionCode: Long? = null,
  val factoryHasSplits: Boolean = false,
  val activeIsOpenMiuiHome: Boolean = false,
  val hasSecondaryFullUsers: Boolean = false,
  val phase: LauncherSwitchPhase? = null,
  val progressPercent: Int? = null,
)

internal data class LauncherSwitchOutcome(
  val ok: Boolean,
  val failure: LauncherSwitchFailure? = null,
  val installerStatus: Int = 0,
  val legacyStatus: Int = 0,
  val statusMessage: String? = null,
)

internal object LauncherSwitchProtocol {
  const val ACTION = BuildConfig.APPLICATION_ID + ".LAUNCHER_SWITCH"
  const val PERMISSION = SingleIconRefresh.PERMISSION

  const val OP_INSTALL_HANDOFF_APK = 1
  const val OP_INSTALL_FACTORY_STOCK = 2
  const val OP_QUERY_SWITCH_STATE = 3

  const val RESULT_OK = 1
  const val RESULT_ACCEPTED = 2
  const val RESULT_REJECTED = 3

  const val EXTRA_OP = "op"
  const val EXTRA_DEADLINE = "deadline"
  const val EXTRA_REQUEST_ID = "request_id"
  const val EXTRA_TOKEN = "token"
  const val EXTRA_EXPECTED_SHA256 = "expected_sha256"
  const val EXTRA_EXPECTED_SIZE = "expected_size"
  const val EXTRA_ALLOW_DOWNGRADE = "allow_downgrade"

  const val EXTRA_OK = "ok"
  const val EXTRA_FAILURE = "failure"
  const val EXTRA_INSTALLER_STATUS = "installer_status"
  const val EXTRA_LEGACY_STATUS = "legacy_status"
  const val EXTRA_STATUS_MESSAGE = "status_message"

  const val EXTRA_IN_FLIGHT = "in_flight"
  const val EXTRA_FACTORY_IS_OPEN = "factory_is_open"
  const val EXTRA_FACTORY_VERSION_NAME = "factory_version_name"
  const val EXTRA_FACTORY_VERSION_CODE = "factory_version_code"
  const val EXTRA_FACTORY_HAS_SPLITS = "factory_has_splits"
  const val EXTRA_ACTIVE_IS_OPEN = "active_is_open"
  const val EXTRA_HAS_SECONDARY_FULL_USERS = "has_secondary_full_users"
  const val EXTRA_PHASE = "phase"
  const val EXTRA_PROGRESS = "progress"

  const val PROVIDER_DONE_METHOD = "launcher_switch_done"
  const val PROVIDER_PROGRESS_METHOD = "launcher_switch_progress"
  const val PATH_APK = "launcher-switch"

  const val BROADCAST_DEADLINE_MS = 4_000L
  const val INSTALL_TIMEOUT_MS = 90_000L

  // Hidden PackageManager installFlags mirrored from AOSP android.content.pm.PackageManager.
  // Note: PackageInstallerService strips INSTALL_ALL_USERS for SYSTEM_UID (only root/shell retains it),
  // while keeping INSTALL_REPLACE_EXISTING and downgrade flags for updating existing system packages.
  const val INSTALL_REPLACE_EXISTING = 0x00000002
  const val INSTALL_REQUEST_DOWNGRADE = 0x00000080
  const val INSTALL_ALLOW_DOWNGRADE = 0x00100000

  // PackageManager legacy install error codes.
  private const val LEGACY_UPDATE_INCOMPATIBLE = -7
  private const val LEGACY_INCOMPATIBLE_SHARED_USER = -8
  private const val LEGACY_TEST_ONLY = -15
  private const val LEGACY_VERSION_DOWNGRADE = -25
  private const val LEGACY_INSUFFICIENT_STORAGE = -4

  fun validBroadcast(op: Int, deadline: Long, now: Long): Boolean =
    op in OP_INSTALL_HANDOFF_APK..OP_QUERY_SWITCH_STATE &&
      deadline > now &&
      deadline - now <= BROADCAST_DEADLINE_MS

  fun computeSessionInstallFlags(baseFlags: Int, allowDowngrade: Boolean): Int {
    var flags = baseFlags or INSTALL_REPLACE_EXISTING
    if (allowDowngrade) {
      flags = flags or INSTALL_REQUEST_DOWNGRADE or INSTALL_ALLOW_DOWNGRADE
    }
    return flags
  }

  fun classifyInstallerFailure(
    status: Int,
    legacyStatus: Int,
    message: String?,
  ): LauncherSwitchFailure {
    val upper = message?.uppercase().orEmpty()
    if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
      return LauncherSwitchFailure.USER_ACTION_REQUIRED
    }
    if (legacyStatus == LEGACY_VERSION_DOWNGRADE || "VERSION_DOWNGRADE" in upper) {
      return LauncherSwitchFailure.DOWNGRADE_REJECTED
    }
    if (legacyStatus == LEGACY_UPDATE_INCOMPATIBLE ||
      legacyStatus == LEGACY_INCOMPATIBLE_SHARED_USER ||
      "UPDATE_INCOMPATIBLE" in upper ||
      "SIGNATURES" in upper ||
      "SIGNATURE" in upper
    ) {
      return LauncherSwitchFailure.SIGNATURE_MISMATCH
    }
    if (legacyStatus == LEGACY_TEST_ONLY || "TEST_ONLY" in upper) {
      return LauncherSwitchFailure.TEST_ONLY
    }
    if (status == PackageInstaller.STATUS_FAILURE_STORAGE ||
      legacyStatus == LEGACY_INSUFFICIENT_STORAGE ||
      "INSUFFICIENT_STORAGE" in upper
    ) {
      return LauncherSwitchFailure.STORAGE_INSUFFICIENT
    }
    return when (status) {
      PackageInstaller.STATUS_FAILURE_INCOMPATIBLE,
      PackageInstaller.STATUS_FAILURE_CONFLICT -> LauncherSwitchFailure.SIGNATURE_MISMATCH
      PackageInstaller.STATUS_FAILURE_BLOCKED -> LauncherSwitchFailure.USER_ACTION_REQUIRED
      else -> LauncherSwitchFailure.UNKNOWN
    }
  }

  fun parseFailureName(name: String?): LauncherSwitchFailure =
    LauncherSwitchFailure.entries.firstOrNull { it.name == name } ?: LauncherSwitchFailure.UNKNOWN
}

internal object LauncherSwitchInbox {
  private val pending = ConcurrentHashMap<String, CompletableDeferred<LauncherSwitchOutcome>>()
  private val _progress = MutableStateFlow<LauncherSwitchProgress?>(null)
  val progress = _progress.asStateFlow()

  fun register(requestId: String): CompletableDeferred<LauncherSwitchOutcome> {
    val deferred = CompletableDeferred<LauncherSwitchOutcome>()
    pending[requestId] = deferred
    return deferred
  }

  fun publishLocalProgress(phase: LauncherSwitchPhase, requestId: String? = null, percent: Int? = null) {
    _progress.value = LauncherSwitchProgress(
      requestId = requestId,
      phase = phase,
      percent = percent?.coerceIn(0, 100),
    )
  }

  fun clearProgress(requestId: String? = null) {
    val current = _progress.value
    if (requestId == null || current?.requestId == null || current.requestId == requestId) {
      _progress.value = null
    }
  }

  fun acceptProgress(extras: Bundle?): Boolean {
    val requestId = extras?.getString(LauncherSwitchProtocol.EXTRA_REQUEST_ID)?.takeIf(String::isNotEmpty)
      ?: return false
    if (!pending.containsKey(requestId)) return false
    val phase = LauncherSwitchPhase.fromWire(extras.getString(LauncherSwitchProtocol.EXTRA_PHASE))
      ?: return false
    val percent = extras.getInt(LauncherSwitchProtocol.EXTRA_PROGRESS, -1).takeIf { it in 0..100 }
    _progress.value = LauncherSwitchProgress(requestId = requestId, phase = phase, percent = percent)
    return true
  }

  fun cancel(requestId: String) {
    pending.remove(requestId)?.cancel()
    clearProgress(requestId)
  }

  fun acceptDone(context: Context?, extras: Bundle?): Boolean {
    val requestId = extras?.getString(LauncherSwitchProtocol.EXTRA_REQUEST_ID)?.takeIf(String::isNotEmpty)
      ?: return false
    val ok = extras.getBoolean(LauncherSwitchProtocol.EXTRA_OK, false)
    clearProgress(requestId)
    // Persist completion even if the App process was killed mid-switch and woken by the provider.
    if (context != null) {
      LauncherSwitchStore.completePending(context, requestId, succeeded = ok)
    }
    val waiter = pending.remove(requestId) ?: return context != null
    val failure = if (ok) null else LauncherSwitchProtocol.parseFailureName(
      extras.getString(LauncherSwitchProtocol.EXTRA_FAILURE),
    )
    waiter.complete(
      LauncherSwitchOutcome(
        ok = ok,
        failure = failure,
        installerStatus = extras.getInt(LauncherSwitchProtocol.EXTRA_INSTALLER_STATUS, 0),
        legacyStatus = extras.getInt(LauncherSwitchProtocol.EXTRA_LEGACY_STATUS, 0),
        statusMessage = extras.getString(LauncherSwitchProtocol.EXTRA_STATUS_MESSAGE),
      ),
    )
    return true
  }
}

internal object LauncherSwitchClient {
  private data class OrderedReply(val code: Int, val extras: Bundle)

  suspend fun queryServerState(context: Context): LauncherSwitchServerState? = withContext(Dispatchers.IO) {
    val reply = sendOrdered(
      context = context,
      op = LauncherSwitchProtocol.OP_QUERY_SWITCH_STATE,
    ) ?: return@withContext null
    if (reply.code != LauncherSwitchProtocol.RESULT_OK) return@withContext null
    val extras = reply.extras
    LauncherSwitchServerState(
      inFlight = extras.getBoolean(LauncherSwitchProtocol.EXTRA_IN_FLIGHT, false),
      requestId = extras.getString(LauncherSwitchProtocol.EXTRA_REQUEST_ID),
      factoryIsOpenMiuiHome = if (extras.containsKey(LauncherSwitchProtocol.EXTRA_FACTORY_IS_OPEN)) {
        extras.getBoolean(LauncherSwitchProtocol.EXTRA_FACTORY_IS_OPEN)
      } else null,
      factoryVersionName = extras.getString(LauncherSwitchProtocol.EXTRA_FACTORY_VERSION_NAME),
      factoryVersionCode = extras.getLong(LauncherSwitchProtocol.EXTRA_FACTORY_VERSION_CODE, -1L)
        .takeIf { it > 0L },
      factoryHasSplits = extras.getBoolean(LauncherSwitchProtocol.EXTRA_FACTORY_HAS_SPLITS, false),
      activeIsOpenMiuiHome = extras.getBoolean(LauncherSwitchProtocol.EXTRA_ACTIVE_IS_OPEN, false),
      hasSecondaryFullUsers = extras.getBoolean(LauncherSwitchProtocol.EXTRA_HAS_SECONDARY_FULL_USERS, false),
      phase = LauncherSwitchPhase.fromWire(extras.getString(LauncherSwitchProtocol.EXTRA_PHASE)),
      progressPercent = extras.getInt(LauncherSwitchProtocol.EXTRA_PROGRESS, -1).takeIf { it in 0..100 },
    )
  }

  suspend fun switchToOpenMiuiHome(context: Context): LauncherSwitchOutcome = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    LauncherSwitchInbox.publishLocalProgress(LauncherSwitchPhase.PREPARING)
    try {
      val serverState = queryServerState(appContext)
        ?: return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE)
      if (serverState.inFlight) {
        return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.BUSY)
      }
      val env = OpenMiuiHomeSupport.inspectEnvironment(
        context = appContext,
        factoryIsOpenOverride = serverState.factoryIsOpenMiuiHome,
        factoryVersionNameOverride = serverState.factoryVersionName,
        factoryVersionCodeOverride = serverState.factoryVersionCode,
        factoryHasSplitsOverride = serverState.factoryHasSplits,
        hasSecondaryFullUsersOverride = serverState.hasSecondaryFullUsers,
      )
      if (env.currentHasSplits) {
        return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.SPLIT_APK_UNSUPPORTED)
      }
      // Only manage/capture Slot A when leaving Stock; same-engine OpenMiuiHome hot-upgrades never touch Slot A.
      if (!env.isOpenMiuiHomeActive) {
        LauncherSwitchStore.pruneStaleCapturedStock(appContext, env.factoryVersionCode, env.factoryIsOpenMiuiHome)
        if (!env.currentIsUpdatedSystemApp && !env.factoryIsOpenMiuiHome) {
          val cached = LauncherSwitchStore.readSlot(appContext, LauncherSwitchSlot.STOCK)
          if (cached?.source == os.kei.hyper.home.data.SlotSource.CAPTURED) {
            LauncherSwitchStore.clearSlot(appContext, LauncherSwitchSlot.STOCK)
          }
        }
        if (env.currentIsUpdatedSystemApp) {
          LauncherSwitchInbox.publishLocalProgress(LauncherSwitchPhase.BACKING_UP_STOCK)
          when (val captured = LauncherSwitchStore.captureCurrentLauncher(
            appContext,
            LauncherSwitchSlot.STOCK,
            preserveImported = true,
          )) {
            is ApkValidationResult.Valid -> Unit
            is ApkValidationResult.Rejected -> {
              val failure = when (captured.reason) {
                os.kei.hyper.home.data.ApkArchiveRejectReason.HAS_SPLITS -> LauncherSwitchFailure.SPLIT_APK_UNSUPPORTED
                os.kei.hyper.home.data.ApkArchiveRejectReason.INSUFFICIENT_STORAGE -> LauncherSwitchFailure.STORAGE_INSUFFICIENT
                else -> LauncherSwitchFailure.UNKNOWN
              }
              return@withContext LauncherSwitchOutcome(false, failure, statusMessage = captured.reason.name)
            }
          }
        }
      }
      val (token, cached) = LauncherSwitchHandoffs.issueToken(appContext, LauncherSwitchSlot.OPEN_MIUI_HOME)
        ?: return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.UNKNOWN, statusMessage = "missing_slot")
      val requestId = UUID.randomUUID().toString()
      val baselineLastUpdateMs = env.currentLastUpdateTimeMs ?: readInstalledLastUpdateTime(appContext)
      val sameEngineUpgrade = env.isOpenMiuiHomeActive
      val waiter = LauncherSwitchInbox.register(requestId)
      LauncherSwitchInbox.publishLocalProgress(LauncherSwitchPhase.STREAMING, requestId = requestId, percent = 0)
      LauncherSwitchStore.recordPending(
        appContext,
        PendingSwitchJournal(requestId, LauncherSwitchSlot.OPEN_MIUI_HOME, cached.versionCode, System.currentTimeMillis()),
      )
      try {
        val reply = sendOrdered(
          context = appContext,
          op = LauncherSwitchProtocol.OP_INSTALL_HANDOFF_APK,
          extras = Bundle().apply {
            putString(LauncherSwitchProtocol.EXTRA_REQUEST_ID, requestId)
            putString(LauncherSwitchProtocol.EXTRA_TOKEN, token)
            putString(LauncherSwitchProtocol.EXTRA_EXPECTED_SHA256, cached.sha256)
            putLong(LauncherSwitchProtocol.EXTRA_EXPECTED_SIZE, cached.sizeBytes)
            putBoolean(LauncherSwitchProtocol.EXTRA_ALLOW_DOWNGRADE, true)
          },
        )
        if (reply == null) {
          val after = queryServerState(appContext)
          if (after?.inFlight != true || after.requestId != requestId) {
            LauncherSwitchHandoffs.revoke(token)
            LauncherSwitchInbox.cancel(requestId)
            LauncherSwitchStore.clearPending(appContext, requestId)
            return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE)
          }
        } else if (reply.code != LauncherSwitchProtocol.RESULT_ACCEPTED) {
          LauncherSwitchHandoffs.revoke(token)
          LauncherSwitchInbox.cancel(requestId)
          LauncherSwitchStore.clearPending(appContext, requestId)
          val failure = LauncherSwitchProtocol.parseFailureName(
            reply.extras.getString(LauncherSwitchProtocol.EXTRA_FAILURE),
          )
          return@withContext LauncherSwitchOutcome(
            ok = false,
            failure = failure,
            statusMessage = reply.extras.getString(LauncherSwitchProtocol.EXTRA_STATUS_MESSAGE),
          )
        }
        val outcome = awaitOrReconcile(
          context = appContext,
          waiter = waiter,
          requestId = requestId,
          targetSlot = LauncherSwitchSlot.OPEN_MIUI_HOME,
          expectedVersionCode = cached.versionCode,
          baselineLastUpdateTimeMs = baselineLastUpdateMs,
          requireTimestampAdvance = sameEngineUpgrade,
        )
        LauncherSwitchStore.completePending(appContext, requestId, succeeded = outcome.ok)
        outcome
      } finally {
        LauncherSwitchHandoffs.revoke(token)
        LauncherSwitchInbox.cancel(requestId)
      }
    } finally {
      LauncherSwitchInbox.clearProgress()
    }
  }

  suspend fun switchToStock(context: Context): LauncherSwitchOutcome = withContext(Dispatchers.IO) {
    val appContext = context.applicationContext
    LauncherSwitchInbox.publishLocalProgress(LauncherSwitchPhase.PREPARING)
    try {
      val serverState = queryServerState(appContext)
        ?: return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE)
      if (serverState.inFlight) {
        return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.BUSY)
      }
      val env = OpenMiuiHomeSupport.inspectEnvironment(
        context = appContext,
        factoryIsOpenOverride = serverState.factoryIsOpenMiuiHome,
        factoryVersionNameOverride = serverState.factoryVersionName,
        factoryVersionCodeOverride = serverState.factoryVersionCode,
        factoryHasSplitsOverride = serverState.factoryHasSplits,
        hasSecondaryFullUsersOverride = serverState.hasSecondaryFullUsers,
      )
      // Prune stale pre-OTA captured stock cache so we never downgrade past a newer factory image.
      LauncherSwitchStore.pruneStaleCapturedStock(appContext, env.factoryVersionCode, env.factoryIsOpenMiuiHome)
      // Best-effort auto-capture of current OpenMiuiHome before leaving, never overwriting a user-IMPORTED newer APK.
      if (env.activeKind == LauncherEngineKind.OPEN_MIUI_HOME_DATA_UPDATE && !env.currentHasSplits) {
        val _ = runCatching {
          LauncherSwitchStore.captureCurrentLauncher(
            appContext,
            LauncherSwitchSlot.OPEN_MIUI_HOME,
            preserveImported = true,
          )
        }
      }
      val cachedStock = LauncherSwitchStore.readSlot(appContext, LauncherSwitchSlot.STOCK)
      if (cachedStock == null && env.factoryIsOpenMiuiHome) {
        return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.SYSTEM_OVERLAY_BLOCKED)
      }
      if (cachedStock == null && env.factoryHasSplits) {
        return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.SPLIT_APK_UNSUPPORTED)
      }
      val requestId = UUID.randomUUID().toString()
      val baselineLastUpdateMs = env.currentLastUpdateTimeMs ?: readInstalledLastUpdateTime(appContext)
      val waiter = LauncherSwitchInbox.register(requestId)
      LauncherSwitchInbox.publishLocalProgress(LauncherSwitchPhase.STREAMING, requestId = requestId, percent = 0)
      val handoff = if (cachedStock != null) {
        LauncherSwitchHandoffs.issueToken(appContext, LauncherSwitchSlot.STOCK)
      } else null
      val expectedVersionCode = cachedStock?.versionCode ?: env.factoryVersionCode
      LauncherSwitchStore.recordPending(
        appContext,
        PendingSwitchJournal(
          requestId = requestId,
          targetSlot = LauncherSwitchSlot.STOCK,
          expectedVersionCode = expectedVersionCode,
          startedAtMs = System.currentTimeMillis(),
        ),
      )
      try {
        val reply = if (handoff != null) {
          val (token, slot) = handoff
          sendOrdered(
            context = appContext,
            op = LauncherSwitchProtocol.OP_INSTALL_HANDOFF_APK,
            extras = Bundle().apply {
              putString(LauncherSwitchProtocol.EXTRA_REQUEST_ID, requestId)
              putString(LauncherSwitchProtocol.EXTRA_TOKEN, token)
              putString(LauncherSwitchProtocol.EXTRA_EXPECTED_SHA256, slot.sha256)
              putLong(LauncherSwitchProtocol.EXTRA_EXPECTED_SIZE, slot.sizeBytes)
              putBoolean(LauncherSwitchProtocol.EXTRA_ALLOW_DOWNGRADE, true)
            },
          )
        } else {
          sendOrdered(
            context = appContext,
            op = LauncherSwitchProtocol.OP_INSTALL_FACTORY_STOCK,
            extras = Bundle().apply {
              putString(LauncherSwitchProtocol.EXTRA_REQUEST_ID, requestId)
              putBoolean(LauncherSwitchProtocol.EXTRA_ALLOW_DOWNGRADE, true)
            },
          )
        }
        if (reply == null) {
          val after = queryServerState(appContext)
          if (after?.inFlight != true || after.requestId != requestId) {
            handoff?.let { LauncherSwitchHandoffs.revoke(it.first) }
            LauncherSwitchInbox.cancel(requestId)
            LauncherSwitchStore.clearPending(appContext, requestId)
            return@withContext LauncherSwitchOutcome(false, LauncherSwitchFailure.FRAMEWORK_UNAVAILABLE)
          }
        } else if (reply.code != LauncherSwitchProtocol.RESULT_ACCEPTED) {
          handoff?.let { LauncherSwitchHandoffs.revoke(it.first) }
          LauncherSwitchInbox.cancel(requestId)
          LauncherSwitchStore.clearPending(appContext, requestId)
          val failure = LauncherSwitchProtocol.parseFailureName(
            reply.extras.getString(LauncherSwitchProtocol.EXTRA_FAILURE),
          )
          return@withContext LauncherSwitchOutcome(
            ok = false,
            failure = failure,
            statusMessage = reply.extras.getString(LauncherSwitchProtocol.EXTRA_STATUS_MESSAGE),
          )
        }
        val outcome = awaitOrReconcile(
          context = appContext,
          waiter = waiter,
          requestId = requestId,
          targetSlot = LauncherSwitchSlot.STOCK,
          expectedVersionCode = expectedVersionCode,
          baselineLastUpdateTimeMs = baselineLastUpdateMs,
          requireTimestampAdvance = !env.isOpenMiuiHomeActive,
        )
        LauncherSwitchStore.completePending(appContext, requestId, succeeded = outcome.ok)
        outcome
      } finally {
        handoff?.let { LauncherSwitchHandoffs.revoke(it.first) }
        LauncherSwitchInbox.cancel(requestId)
      }
    } finally {
      LauncherSwitchInbox.clearProgress()
    }
  }

  private suspend fun awaitOrReconcile(
    context: Context,
    waiter: CompletableDeferred<LauncherSwitchOutcome>,
    requestId: String,
    targetSlot: LauncherSwitchSlot,
    expectedVersionCode: Long?,
    baselineLastUpdateTimeMs: Long?,
    requireTimestampAdvance: Boolean,
  ): LauncherSwitchOutcome {
    val deadline = SystemClock.elapsedRealtime() + LauncherSwitchProtocol.INSTALL_TIMEOUT_MS
    while (SystemClock.elapsedRealtime() < deadline) {
      val slice = minOf(4_000L, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(1L))
      val direct = withTimeoutOrNull(slice) { waiter.await() }
      if (direct != null) return direct
      // If an API 102 hot reload dropped the callback, reconcile once server is no longer in-flight.
      val server = queryServerState(context)
      if (server != null && server.inFlight && server.requestId == requestId && server.phase != null) {
        LauncherSwitchInbox.publishLocalProgress(server.phase, requestId, server.progressPercent)
      }
      if (server != null && (!server.inFlight || server.requestId != requestId)) {
        if (verifyInstalledMatchesTarget(
            context,
            targetSlot,
            expectedVersionCode,
            baselineLastUpdateTimeMs,
            requireTimestampAdvance,
          )
        ) {
          return LauncherSwitchOutcome(ok = true)
        }
      }
    }
    if (verifyInstalledMatchesTarget(
        context,
        targetSlot,
        expectedVersionCode,
        baselineLastUpdateTimeMs,
        requireTimestampAdvance,
      )
    ) {
      return LauncherSwitchOutcome(ok = true)
    }
    return LauncherSwitchOutcome(ok = false, failure = LauncherSwitchFailure.TIMEOUT)
  }

  private fun readInstalledLastUpdateTime(context: Context): Long? = runCatching {
    context.packageManager.getPackageInfo(os.kei.hyper.home.data.MIUI_HOME_PACKAGE, 0).lastUpdateTime
  }.getOrNull()?.takeIf { it > 0L }

  private fun verifyInstalledMatchesTarget(
    context: Context,
    targetSlot: LauncherSwitchSlot,
    expectedVersionCode: Long?,
    baselineLastUpdateTimeMs: Long?,
    requireTimestampAdvance: Boolean,
  ): Boolean {
    val pm = context.packageManager
    val matchesEngine = when (targetSlot) {
      LauncherSwitchSlot.OPEN_MIUI_HOME -> OpenMiuiHomeSupport.isInstalledOpenMiuiHome(pm)
      LauncherSwitchSlot.STOCK ->
        !OpenMiuiHomeSupport.isInstalledOpenMiuiHome(pm) &&
          os.kei.hyper.home.data.SupportedLaunchers.isInstalledTrustedLauncher(
            pm,
            os.kei.hyper.home.data.MIUI_HOME_PACKAGE,
          ) == true
    }
    if (!matchesEngine) return false
    val pkgInfo = runCatching {
      pm.getPackageInfo(os.kei.hyper.home.data.MIUI_HOME_PACKAGE, 0)
    }.getOrNull() ?: return false
    if (expectedVersionCode != null && pkgInfo.longVersionCode != expectedVersionCode) return false
    if (requireTimestampAdvance &&
      (baselineLastUpdateTimeMs == null || pkgInfo.lastUpdateTime <= baselineLastUpdateTimeMs)
    ) {
      return false
    }
    return true
  }

  private suspend fun sendOrdered(
    context: Context,
    op: Int,
    extras: Bundle? = null,
  ): OrderedReply? = withTimeoutOrNull(LauncherSwitchProtocol.BROADCAST_DEADLINE_MS) {
    suspendCancellableCoroutine { continuation ->
      val intent = Intent(LauncherSwitchProtocol.ACTION)
        .setPackage("android")
        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        .putExtra(LauncherSwitchProtocol.EXTRA_OP, op)
        .putExtra(
          LauncherSwitchProtocol.EXTRA_DEADLINE,
          SystemClock.elapsedRealtime() + LauncherSwitchProtocol.BROADCAST_DEADLINE_MS,
        )
      if (extras != null) intent.putExtras(extras)
      val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
          if (continuation.isActive) {
            continuation.resume(OrderedReply(resultCode, getResultExtras(true) ?: Bundle.EMPTY))
          }
        }
      }
      val options = BroadcastOptions.makeBasic().setShareIdentityEnabled(true).toBundle()
      try {
        context.sendOrderedBroadcast(
          intent,
          LauncherSwitchProtocol.PERMISSION,
          options,
          receiver,
          Handler(Looper.getMainLooper()),
          0,
          null,
          null,
        )
      } catch (_: Throwable) {
        if (continuation.isActive) continuation.resume(null)
      }
    }
  }
}
