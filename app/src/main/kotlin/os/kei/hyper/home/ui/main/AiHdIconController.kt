package os.kei.hyper.home.ui.main

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.VectorDrawable
import android.util.TypedValue
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AiHdIconEnvironmentSnapshot
import os.kei.hyper.home.data.AiHdIconExcludeReason
import os.kei.hyper.home.data.AiHdIconOemRules
import os.kei.hyper.home.data.AiHdIconPreferences
import os.kei.hyper.home.data.AiHdIconRemoteChoice
import os.kei.hyper.home.data.AiHdIconSystemEntry
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.iconpack.AiHdIconLocalStore
import os.kei.hyper.home.status.AiHdIconActionResult
import os.kei.hyper.home.status.AiHdIconBatchProgress
import os.kei.hyper.home.status.AiHdIconClient
import os.kei.hyper.home.status.AiHdIconInbox
import os.kei.hyper.home.status.AiHdIconProtocol
import os.kei.hyper.home.status.FrameworkConnection

internal enum class AiHdIconAppStatus {
  GENERATED,
  ELIGIBLE,
  ALREADY_HD,
  EXCLUDED,
}

@Immutable
internal data class AiHdIconAppItem(
  val packageName: String,
  val label: String,
  val status: AiHdIconAppStatus,
  val isAdaptiveOrVector: Boolean,
  val originalWidthPx: Int,
  val originalHeightPx: Int,
  val generatedEntry: AiHdIconSystemEntry? = null,
  val excludeReason: AiHdIconExcludeReason? = null,
  val canRegenerate: Boolean = false,
)

@Immutable
internal data class AiHdIconUiState(
  val snapshot: AiHdIconEnvironmentSnapshot? = null,
  val remoteChoice: AiHdIconRemoteChoice = AiHdIconRemoteChoice(),
  val remoteAvailable: Boolean = false,
  val apps: List<AiHdIconAppItem> = emptyList(),
  val loading: Boolean = false,
  val appsScanned: Boolean = false,
  val savingUnlock: Boolean = false,
  val operating: Boolean = false,
  val notice: String? = null,
  val error: String? = null,
  val packUpscaleCacheBytes: Long = 0L,
  val packUpscaleCacheCount: Int = 0,
  val systemMirrorBytes: Long = 0L,
  val mirrorRevision: Long = 0L,
) {
  val generatedCount: Int =
    snapshot?.generatedEntries?.size ?: apps.count { it.status == AiHdIconAppStatus.GENERATED }
  val eligibleCount: Int = apps.count { it.status == AiHdIconAppStatus.ELIGIBLE }
  val eligibleApps: List<AiHdIconAppItem>
    get() = apps.filter { it.status == AiHdIconAppStatus.ELIGIBLE }
}

/**
 * Coordinates live AI HD Icon status probing, `support_ai_hd_icon` remote unlock persistence,
 * installed-app eligibility classification, backfill generation, deletion, and cache management.
 */
internal class AiHdIconCoordinator(
  private val application: Application,
  private val scope: CoroutineScope,
  private val preferences: AppPreferences,
) {
  private val _state = MutableStateFlow(AiHdIconUiState())
  val state: StateFlow<AiHdIconUiState> = _state.asStateFlow()
  val progress: StateFlow<AiHdIconBatchProgress?> = AiHdIconInbox.progress

  private val oemSkipPrefs by lazy {
    application.getSharedPreferences(OEM_SKIP_PREFS, Context.MODE_PRIVATE)
  }

  private var refreshJob: Job? = null

  fun refresh(includeApps: Boolean = true, syncMirror: Boolean = true, clearMessages: Boolean = false) {
    refreshJob?.cancel()
    refreshJob = scope.launch {
      _state.update {
        it.copy(
          loading = true,
          notice = if (clearMessages) null else it.notice,
          error = if (clearMessages) null else it.error,
        )
      }
      val service = FrameworkConnection.service.value
      val remoteRead = if (service != null) {
        runCatching { AiHdIconPreferences.read(service) }.getOrNull()
      } else null
      var snapshot = AiHdIconClient.queryStatus(application)
      if (includeApps && snapshot != null && snapshot.serviceAvailable && (!snapshot.exclusionsProbed || clearMessages)) {
        AiHdIconClient.queryExclusions(application, forceRefresh = clearMessages)?.let { snapshot = it }
      }
      var mirrorBumped = false
      if (syncMirror && snapshot != null) {
        mirrorBumped = AiHdIconLocalStore.syncSystemMirror(application)
      }
      val apps = if (includeApps) {
        scanUserApps(snapshot)
      } else {
        _state.value.apps
      }
      val (packBytes, packCount, mirrorBytes) = withContext(Dispatchers.IO) {
        Triple(
          AiHdIconLocalStore.measurePackUpscaleBytes(application),
          AiHdIconLocalStore.countPackUpscaleEntries(application),
          AiHdIconLocalStore.measureSystemMirrorBytes(application),
        )
      }
      _state.update { current ->
        current.copy(
          snapshot = snapshot,
          remoteChoice = remoteRead ?: current.remoteChoice,
          remoteAvailable = remoteRead != null,
          apps = apps,
          appsScanned = includeApps || current.appsScanned,
          loading = false,
          packUpscaleCacheBytes = packBytes,
          packUpscaleCacheCount = packCount,
          systemMirrorBytes = mirrorBytes,
          mirrorRevision = if (mirrorBumped) current.mirrorRevision + 1L else current.mirrorRevision,
        )
      }
    }
  }

  fun setUnlockSystemFeature(enabled: Boolean) {
    val service = FrameworkConnection.service.value ?: run {
      _state.update { it.copy(error = application.getString(R.string.ai_hd_icon_state_no_bridge_summary)) }
      return
    }
    scope.launch {
      _state.update { it.copy(savingUnlock = true, error = null, notice = null) }
      try {
        val next = AiHdIconRemoteChoice(unlockSystemFeature = enabled)
        AiHdIconPreferences.save(service, next)
        AiHdIconClient.resetFeatureCache(application, unlockRequested = enabled)
        val refreshed = AiHdIconClient.queryStatus(application)
        _state.update {
          it.copy(
            remoteChoice = next,
            remoteAvailable = true,
            snapshot = refreshed ?: it.snapshot,
            savingUnlock = false,
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        _state.update {
          it.copy(
            savingUnlock = false,
            error = application.getString(R.string.ai_hd_icon_action_failed, failure.message ?: failure.javaClass.simpleName),
          )
        }
      }
    }
  }

  fun setUseForFallback(enabled: Boolean) {
    preferences.setAiHdIconUseForFallback(enabled)
    if (enabled) {
      scope.launch(Dispatchers.IO) {
        val synced = AiHdIconLocalStore.syncSystemMirror(application)
        if (synced) {
          val mirrorBytes = AiHdIconLocalStore.measureSystemMirrorBytes(application)
          _state.update { it.copy(systemMirrorBytes = mirrorBytes, mirrorRevision = it.mirrorRevision + 1L) }
        }
      }
    }
  }

  fun setEnhanceThirdPartyPack(enabled: Boolean) {
    preferences.setAiHdIconEnhanceThirdPartyPack(enabled)
  }

  fun generateApps(packages: List<String>) {
    if (packages.isEmpty() || _state.value.operating) return
    scope.launch {
      _state.update { it.copy(operating = true, error = null, notice = null) }
      try {
        val result = AiHdIconClient.generateApps(application, packages, refresh = true)
        if (result.skippedPackages.isNotEmpty()) {
          withContext(Dispatchers.IO) { recordOemSkippedPackages(result.skippedPackages) }
        }
        val synced = AiHdIconLocalStore.syncSystemMirror(application)
        val snapshot = result.snapshot ?: AiHdIconClient.queryStatus(application)
        val apps = scanUserApps(snapshot)
        val mirrorBytes = withContext(Dispatchers.IO) { AiHdIconLocalStore.measureSystemMirrorBytes(application) }
        val noticeText = when {
          result.succeeded > 0 && result.skipped == 0 && result.failed == 0 ->
            application.getString(R.string.ai_hd_icon_backfill_done_clean, result.succeeded)
          result.succeeded == 0 && result.skipped > 0 && result.failed == 0 ->
            application.getString(R.string.ai_hd_icon_backfill_done_skipped_only, result.skipped)
          result.ok || result.succeeded > 0 || result.skipped > 0 ->
            application.getString(
              R.string.ai_hd_icon_backfill_done,
              result.succeeded,
              result.skipped,
              result.failed,
            )
          else -> null
        }
        _state.update { current ->
          current.copy(
            snapshot = snapshot ?: current.snapshot,
            apps = apps,
            appsScanned = true,
            operating = false,
            systemMirrorBytes = mirrorBytes,
            mirrorRevision = if (synced) current.mirrorRevision + 1L else current.mirrorRevision,
            notice = noticeText,
            error = if (!result.ok && result.succeeded == 0 && result.skipped == 0) {
              application.getString(R.string.ai_hd_icon_action_failed, formatBackfillFailureDetail(result))
            } else null,
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        _state.update {
          it.copy(
            operating = false,
            error = application.getString(R.string.ai_hd_icon_action_failed, failure.message ?: failure.javaClass.simpleName),
          )
        }
      }
    }
  }

  fun generateAllEligible() {
    val eligible = _state.value.eligibleApps.map { it.packageName }
    if (eligible.isNotEmpty()) generateApps(eligible)
  }

  fun deleteApps(packages: List<String>, clearAll: Boolean = false) {
    if (_state.value.operating) return
    scope.launch {
      _state.update { it.copy(operating = true, error = null, notice = null) }
      try {
        val result = AiHdIconClient.deleteIcons(application, packages = packages, clearAll = clearAll)
        val synced = AiHdIconLocalStore.syncSystemMirror(application)
        val snapshot = result.snapshot ?: AiHdIconClient.queryStatus(application)
        val apps = scanUserApps(snapshot)
        val mirrorBytes = withContext(Dispatchers.IO) { AiHdIconLocalStore.measureSystemMirrorBytes(application) }
        _state.update { current ->
          current.copy(
            snapshot = snapshot ?: current.snapshot,
            apps = apps,
            appsScanned = true,
            operating = false,
            systemMirrorBytes = mirrorBytes,
            mirrorRevision = if (synced) current.mirrorRevision + 1L else current.mirrorRevision,
            notice = if (result.ok) {
              application.getString(R.string.ai_hd_icon_delete_done, result.succeeded)
            } else null,
            error = if (!result.ok) {
              application.getString(R.string.ai_hd_icon_action_failed, result.detail ?: "delete failed")
            } else null,
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        _state.update {
          it.copy(
            operating = false,
            error = application.getString(R.string.ai_hd_icon_action_failed, failure.message ?: failure.javaClass.simpleName),
          )
        }
      }
    }
  }

  fun clearPackUpscaleCache() {
    scope.launch {
      val removed = withContext(Dispatchers.IO) { AiHdIconLocalStore.clearPackUpscaleCache(application) }
      _state.update {
        it.copy(
          packUpscaleCacheBytes = 0L,
          packUpscaleCacheCount = 0,
          notice = application.getString(R.string.ai_hd_icon_pack_cache_cleared, removed),
          error = null,
        )
      }
    }
  }

  fun clearBannerMessages() {
    _state.update { it.copy(notice = null, error = null) }
  }

  private suspend fun scanUserApps(snapshot: AiHdIconEnvironmentSnapshot?): List<AiHdIconAppItem> =
    withContext(Dispatchers.IO) {
      val pm = application.packageManager
      val fallbackThresholdPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        AiHdIconOemRules.HD_THRESHOLD_DP,
        application.resources.displayMetrics,
      ).toInt()
      val generatedEntries = snapshot?.generatedEntries.orEmpty()
      val generatedByPkg = generatedEntries.associateBy { it.packageName }
      val cloudBlacklist = snapshot?.cloudBlacklist.orEmpty().toSet()
      val secretBlacklist = snapshot?.secretBlacklist.orEmpty().toSet()

      val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
      val resolved = pm.queryIntentActivities(
        launcherIntent,
        PackageManager.ResolveInfoFlags.of(
          (PackageManager.MATCH_ALL or PackageManager.MATCH_DISABLED_COMPONENTS).toLong(),
        ),
      )
      val aliasesByPkg = resolved.groupBy { it.activityInfo?.packageName.orEmpty() }
      val candidatePackages = (aliasesByPkg.keys + generatedByPkg.keys)
        .filter { it.isNotEmpty() && it != application.packageName }
        .distinct()

      val items = ArrayList<AiHdIconAppItem>(candidatePackages.size)
      val staleSkipRemovals = ArrayList<String>()
      for (pkg in candidatePackages) {
        val appInfo = runCatching {
          pm.getApplicationInfo(
            pkg,
            PackageManager.ApplicationInfoFlags.of(PackageManager.GET_META_DATA.toLong()),
          )
        }.getOrNull() ?: continue
        val generated = generatedByPkg[pkg]
        val isUserInstalled = AiHdIconOemRules.isUserInstalledApp(appInfo.sourceDir, appInfo.flags)
        if (!isUserInstalled && generated == null) continue

        if (generated != null && oemSkipPrefs.contains(pkg)) {
          staleSkipRemovals.add(pkg)
        }

        val label = runCatching { pm.getApplicationLabel(appInfo).toString().trim() }
          .getOrNull()?.takeIf { it.isNotEmpty() } ?: pkg

        val hasLauncherAlias = aliasesByPkg[pkg]?.any { it.activityInfo?.targetActivity != null } == true
        val devAllowed = appInfo.metaData?.getBoolean(AiHdIconOemRules.META_ALLOW_SYSTEM_HD_ICON, true) ?: true
        val oemSkipped = isOemSkippedForCurrentVersion(pm, pkg)
        val cheapExclusion = generated == null && (
          !isUserInstalled ||
            !devAllowed ||
            hasLauncherAlias ||
            pkg in cloudBlacklist ||
            pkg in secretBlacklist ||
            oemSkipped
          )

        val (drawable, hdThresholdPx) = if (cheapExclusion || appInfo.icon == 0) {
          null to fallbackThresholdPx
        } else {
          runCatching {
            val res = pm.getResourcesForApplication(appInfo)
            val threshold = TypedValue.applyDimension(
              TypedValue.COMPLEX_UNIT_DIP,
              AiHdIconOemRules.HD_THRESHOLD_DP,
              res.displayMetrics,
            ).toInt().takeIf { it > 0 } ?: fallbackThresholdPx
            res.getDrawable(appInfo.icon, null) to threshold
          }.getOrDefault(null to fallbackThresholdPx)
        }

        val isAdaptiveOrVector = drawable is AdaptiveIconDrawable ||
          drawable is VectorDrawable ||
          drawable is ColorDrawable
        val rawBitmap = (drawable as? BitmapDrawable)?.bitmap
        val origW = rawBitmap?.width ?: 0
        val origH = rawBitmap?.height ?: 0
        val origDensity = rawBitmap?.density ?: 0

        val assessment = AiHdIconOemRules.assessEligibility(
          packageName = pkg,
          isUserInstalled = isUserInstalled,
          devAllowed = devAllowed,
          hasLauncherAlias = hasLauncherAlias,
          isAdaptiveOrVectorOrNull = isAdaptiveOrVector || drawable == null,
          bitmapWidthPx = origW,
          bitmapDensity = origDensity,
          hdThresholdPx = hdThresholdPx,
          cloudBlacklist = cloudBlacklist,
          secretBlacklist = secretBlacklist,
          oemSkipped = oemSkipped,
        )

        val status = when {
          generated != null -> AiHdIconAppStatus.GENERATED
          assessment.eligible -> AiHdIconAppStatus.ELIGIBLE
          assessment.alreadyHd -> AiHdIconAppStatus.ALREADY_HD
          else -> AiHdIconAppStatus.EXCLUDED
        }

        items.add(
          AiHdIconAppItem(
            packageName = pkg,
            label = label,
            status = status,
            isAdaptiveOrVector = isAdaptiveOrVector,
            originalWidthPx = origW,
            originalHeightPx = origH,
            generatedEntry = generated,
            excludeReason = if (generated != null) null else assessment.excludeReason,
            canRegenerate = assessment.eligible,
          ),
        )
      }
      if (staleSkipRemovals.isNotEmpty()) {
        val editor = oemSkipPrefs.edit()
        for (pkg in staleSkipRemovals) editor.remove(pkg)
        editor.apply()
      }

      items.sortedWith(
        compareBy<AiHdIconAppItem> {
          when (it.status) {
            AiHdIconAppStatus.ELIGIBLE -> 0
            AiHdIconAppStatus.GENERATED -> 1
            AiHdIconAppStatus.ALREADY_HD -> 2
            AiHdIconAppStatus.EXCLUDED -> 3
          }
        }.thenBy { it.label.lowercase() },
      )
    }

  private fun recordOemSkippedPackages(packages: List<String>) {
    val pm = application.packageManager
    val editor = oemSkipPrefs.edit()
    var changed = false
    for (pkg in packages) {
      val versionCode = runCatching {
        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0L)).longVersionCode
      }.getOrNull() ?: continue
      editor.putLong(pkg, versionCode)
      changed = true
    }
    if (changed) editor.apply()
  }

  private fun isOemSkippedForCurrentVersion(pm: PackageManager, packageName: String): Boolean {
    if (!oemSkipPrefs.contains(packageName)) return false
    val recorded = oemSkipPrefs.getLong(packageName, Long.MIN_VALUE)
    val current = runCatching {
      pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L)).longVersionCode
    }.getOrNull()
    if (current != null && recorded == current) return true
    oemSkipPrefs.edit().remove(packageName).apply()
    return false
  }

  private fun formatBackfillFailureDetail(result: AiHdIconActionResult): String {
    val raw = result.detail?.trim()?.takeIf { it.isNotEmpty() }
    return when {
      raw == AiHdIconProtocol.DETAIL_SERVICE_UNINITIALIZED ->
        application.getString(R.string.ai_hd_icon_error_service_uninitialized)
      raw == AiHdIconProtocol.DETAIL_MODEL_INFERENCE_FAILED ->
        application.getString(R.string.ai_hd_icon_error_model_failed)
      raw != null && raw.startsWith(AiHdIconProtocol.DETAIL_PREFIX_CODE) ->
        application.getString(
          R.string.ai_hd_icon_error_batch_failed,
          result.failed.coerceAtLeast(1),
          raw.removePrefix(AiHdIconProtocol.DETAIL_PREFIX_CODE),
        )
      raw != null && raw.startsWith(AiHdIconProtocol.DETAIL_PREFIX_CODES) ->
        application.getString(
          R.string.ai_hd_icon_error_batch_failed,
          result.failed.coerceAtLeast(1),
          raw.removePrefix(AiHdIconProtocol.DETAIL_PREFIX_CODES),
        )
      raw != null -> raw
      result.failed > 0 ->
        application.getString(R.string.ai_hd_icon_error_batch_failed_generic, result.failed)
      else -> application.getString(R.string.ai_hd_icon_error_unknown)
    }
  }

  private companion object {
    const val OEM_SKIP_PREFS = "ai_hd_icon_oem_skips"
  }
}
