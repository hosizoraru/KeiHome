package os.kei.hyper.home.status

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class IconPackImportRequest(
  val token: String, val userId: Int, val startedAt: Long, val sourceId: String, val recheck: Long = 0,
  val convertedOrigin: String? = null,
  val autoApply: Boolean = false,
  val preparedPalette: Boolean? = null,
  /** Opt-in: also derive fixed light/dark copies and swap them on appearance changes. */
  val staticAppearance: Boolean = false,
) {
  fun pending(now: Long) = now >= startedAt && now - startedAt <= 600_000L &&
    userId >= 0 && IconPackImportProtocol.isValidAutoApplyToken(token) && sourceId.isNotBlank()

  fun sameOperation(other: IconPackImportRequest): Boolean = copy(recheck = other.recheck) == other

  fun expiredBeforeSubmission(now: Long): NativeIconImportReport? =
    if (pending(now)) null else NativeIconImportReport(token, userId, sourceId, "FAILED",
      message = "Request expired before native submission")
}

internal data class NativeIconImportReport(
  val token: String, val userId: Int, val sourceId: String,
  val status: String, val localId: String? = null, val title: String? = null, val message: String? = null,
  val convertedReady: Boolean? = null,
  val autoApplyToken: String? = null,
) {
  val imported get() = status in setOf("IMPORTED", "ALREADY_IMPORTED") && !localId.isNullOrEmpty()
  val pending get() = status == "IMPORTING" || status == "UNCERTAIN"
  fun encode(): String = JSONObject().put("token", token).put("user", userId).put("source", sourceId)
    .put("status", status).put("local", localId).put("title", title).put("message", message)
    .put("convertedReady", convertedReady).put("autoApplyToken", autoApplyToken).toString()
  fun bundle() = Bundle().apply {
    putString("token", token); putInt("user", userId); putString("source", sourceId)
    putString("status", status); putString("local", localId); putString("title", title); putString("message", message)
    convertedReady?.let { putBoolean("convertedReady", it) }
    putString("autoApplyToken", autoApplyToken)
  }
  companion object {
    fun decode(raw: String?): NativeIconImportReport? = runCatching {
      val value = JSONObject(raw ?: return null)
      fun optional(key: String) = value.optString(key).takeIf { it.isNotEmpty() && it != "null" }
      NativeIconImportReport(value.getString("token"), value.getInt("user"), value.getString("source"),
        value.getString("status"), optional("local"), optional("title"), optional("message"),
        if (value.has("convertedReady") && !value.isNull("convertedReady")) value.getBoolean("convertedReady") else null,
        optional("autoApplyToken"))
    }.getOrNull()
    fun read(value: Bundle?): NativeIconImportReport? = value?.let {
      NativeIconImportReport(it.getString("token") ?: return null, it.getInt("user", -1),
        it.getString("source") ?: return null, it.getString("status") ?: return null,
        it.getString("local"), it.getString("title"), it.getString("message"),
        if (it.containsKey("convertedReady")) it.getBoolean("convertedReady") else null, it.getString("autoApplyToken"))
    }
  }
}

internal enum class ThemeActivityAvailability {
  EXPORTED_ENABLED,
  PRIVATE_ENABLED,
  DISABLED,
  MISSING,
}

internal fun resolveNativeDetailActivityClass(
  detail: ThemeActivityAvailability,
  padSplit: ThemeActivityAvailability,
  globalDetail: ThemeActivityAvailability = ThemeActivityAvailability.MISSING,
): String = when {
  detail == ThemeActivityAvailability.PRIVATE_ENABLED && padSplit == ThemeActivityAvailability.EXPORTED_ENABLED ->
    IconPackImportProtocol.PAD_SPLIT_ACTIVITY
  isGlobalLegacyThemes(detail, globalDetail) -> IconPackImportProtocol.GLOBAL_THEME_DETAIL_ACTIVITY
  else -> IconPackImportProtocol.THEME_DETAIL_ACTIVITY
}

internal fun isGlobalLegacyThemes(detail: ThemeActivityAvailability, globalDetail: ThemeActivityAvailability) =
  detail == ThemeActivityAvailability.MISSING && globalDetail == ThemeActivityAvailability.EXPORTED_ENABLED

internal object IconPackImportProtocol {
  const val THEMES_PACKAGE = "com.android.thememanager"
  const val THEME_DETAIL_ACTIVITY = "$THEMES_PACKAGE.module.detail.view.ThemeDetailActivity"
  const val GLOBAL_THEME_DETAIL_ACTIVITY = "$THEMES_PACKAGE.activity.ThemeDetailActivity"
  const val GLOBAL_THEME_SERVICE = "$THEMES_PACKAGE.service.ThemeService"
  const val PAD_SPLIT_ACTIVITY = "$THEMES_PACKAGE.settings.PadTransToSplitActivity"
  const val PAD_ICON_SETTINGS_ACTIVITY = "$THEMES_PACKAGE.settings.icon.activity.IconPadSettingActivity"
  const val THEME_TAB_ACTIVITY = "$THEMES_PACKAGE.activity.ThemeTabActivity"
  const val DETAIL_SCHEME = "ViewLocalResource"
  const val DETAIL_AUTHORITY = "view.local.resource"
  const val PAD_ICONS_URI = "ViewLocalResource://view.local.large.device.resource/icons"
  const val EXTRA_RESOURCE_CODE = "REQUEST_RESOURCE_CODE"
  const val EXTRA_RES_GROUP = "REQUEST_RES_GROUP"
  const val EXTRA_RES_INDEX = "REQUEST_RES_INDEX"
  const val RESOURCE_CODE_ICONS = "icons"
  const val AUTO_APPLY_TOKEN_EXTRA = "keihome.AUTO_APPLY_TOKEN"
  const val GROUP = "icon_packs"
  const val REPORT_METHOD = "icon_import"
  private const val TOKEN = "request_token"
  private const val USER = "request_user"
  private const val START = "request_start"
  private const val SOURCE = "request_source"
  private const val RECHECK = "recheck"
  private const val ORIGIN = "converted_origin"
  private const val STATIC_APPEARANCE = "static_appearance"
  private val autoApplyTokenPattern = Regex("[0-9a-f-]{36}")
  private val autoApplyLocalIdPattern = Regex("[A-Za-z0-9_-]{1,128}")
  private val remoteWrites = Mutex()

  fun isValidAutoApplyToken(token: String): Boolean = autoApplyTokenPattern.matches(token)
  fun isValidAutoApplyLocalId(id: String): Boolean = autoApplyLocalIdPattern.matches(id)

  fun read(preferences: SharedPreferences?): IconPackImportRequest? {
    val values = preferences?.all ?: return null
    return IconPackImportRequest(values[TOKEN] as? String ?: return null, values[USER] as? Int ?: return null,
      values[START] as? Long ?: return null, values[SOURCE] as? String ?: return null,
      values[RECHECK] as? Long ?: 0, values[ORIGIN] as? String, values["auto_apply"] as? Boolean ?: false,
      staticAppearance = values[STATIC_APPEARANCE] as? Boolean ?: false)
  }

  @Volatile private var appStore: IconImportLocalStore? = null
  private fun local(context: Context): IconImportLocalStore = appStore ?: synchronized(this) {
    appStore ?: IconImportLocalStore(context.applicationContext).also { appStore = it }
  }

  fun accept(context: Context, extras: Bundle?): Boolean {
    val report = NativeIconImportReport.read(extras) ?: return false
    if (report.userId != Process.myUid() / 100_000) return false
    val mutation = local(context).accept(report)
    // Persistence precedes both publication and release of the original handoff.
    if (mutation.complete) {
      IconPackHandoffs.file(context, report.token).delete()
      if (!report.imported || report.convertedReady == false) {
        AppLogStore.record(context, AppLogStore.Level.ERROR,
          "System icon import ${report.status}, token=${report.token}: ${report.message.orEmpty().take(512)}")
      } else {
        val _ = runCatching {
          AppLogStore.record(context, AppLogStore.Level.INFO,
            "System icon import ${report.status}, token=${report.token}")
        }
      }
    }
    return mutation.accepted
  }

  fun associations(context: Context): Map<String, String> = local(context).snapshot().associations
  fun state(context: Context): IconImportLocalState = local(context).snapshot()
  fun states(context: Context) = local(context).states

  fun sources(context: Context): Map<String, String> = local(context).snapshot().allSources

  fun pendingSource(context: Context): String? = local(context).snapshot().pendingSource

  suspend fun recheck(context: Context, service: XposedService,
    expected: NativeImportReceiptOperation? = null, canPublish: () -> Boolean = { true }): Boolean = withContext(Dispatchers.IO) {
    recheckNativeImport(local(context), remoteWrites, expected, canPublish) { stored ->
      val remote = service.getRemotePreferences(GROUP)
      val nonce = nextNativeReceiptQueryNonce(SystemClock.elapsedRealtime(),
        remote.getLong(RECHECK, 0L), stored.request?.recheck ?: 0L) ?: return@recheckNativeImport false
      val request = stored.request
      if (request != null) publishRequest(service, request, nonce)
      else {
        val requestOnHost = read(remote)
        check(stored.pendingToken == null || (requestOnHost?.token == stored.pendingToken &&
          requestOnHost.sourceId == stored.pendingSource && requestOnHost.userId == Process.myUid() / 100_000)) {
          "Pending import needs its original framework request"
        }
        remote.edit().putLong(RECHECK, nonce).commit()
      }
    }
  }

  private fun publishRequest(service: XposedService, request: IconPackImportRequest, recheck: Long = 0): Boolean =
    service.getRemotePreferences(GROUP).edit().putString(TOKEN, request.token)
      .putInt(USER, request.userId).putLong(START, request.startedAt)
      .putLong(RECHECK, recheck).putString(SOURCE, request.sourceId).putString(ORIGIN, request.convertedOrigin)
      .putBoolean("auto_apply", request.autoApply).putBoolean(STATIC_APPEARANCE, request.staticAppearance).commit()

  suspend fun submit(context: Context, service: XposedService, handoff: IconPackHandoff,
    autoApply: Boolean = false, preparedPalette: Boolean? = null,
    staticAppearance: Boolean = false): NativeIconImportReport? = withContext(Dispatchers.IO) {
    val request = IconPackImportRequest(handoff.token, Process.myUid() / 100_000,
      SystemClock.elapsedRealtime(), handoff.sourceId, convertedOrigin = handoff.convertedOrigin, autoApply = autoApply,
      preparedPalette = preparedPalette, staticAppearance = staticAppearance && handoff.convertedOrigin != null)
    submitNativeImport(local(context), request, local(context).states.map { it?.result },
      publicationMutex = remoteWrites) { publishRequest(service, request) }.also { report ->
      if (report?.status == "UNCERTAIN") AppLogStore.record(context, AppLogStore.Level.WARN,
        "System icon import UNCERTAIN, token=${request.token}: ${report.message.orEmpty().take(512)}")
    }
  }

  private fun activityAvailability(pm: PackageManager, component: ComponentName): ThemeActivityAvailability = try {
    val flags = PackageManager.ComponentInfoFlags.of(PackageManager.MATCH_DISABLED_COMPONENTS.toLong())
    val info = pm.getActivityInfo(component, flags)
    val enabled = when (pm.getComponentEnabledSetting(component)) {
      PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
      PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
      PackageManager.COMPONENT_ENABLED_STATE_DISABLED_USER,
      PackageManager.COMPONENT_ENABLED_STATE_DISABLED_UNTIL_USED -> false
      else -> info.isEnabled
    }
    when {
      !enabled -> ThemeActivityAvailability.DISABLED
      info.exported -> ThemeActivityAvailability.EXPORTED_ENABLED
      else -> ThemeActivityAvailability.PRIVATE_ENABLED
    }
  } catch (_: PackageManager.NameNotFoundException) {
    ThemeActivityAvailability.MISSING
  } catch (_: RuntimeException) {
    ThemeActivityAvailability.DISABLED
  }

  fun isPadDetailSplitActive(pm: PackageManager): Boolean =
    activityAvailability(pm, ComponentName(THEMES_PACKAGE, THEME_DETAIL_ACTIVITY)) ==
      ThemeActivityAvailability.PRIVATE_ENABLED

  fun buildNativeDetailIntent(targetClass: String, localId: String, autoApplyToken: String? = null): Intent =
    Intent(Intent.ACTION_VIEW, Uri.Builder()
      .scheme(DETAIL_SCHEME).authority(DETAIL_AUTHORITY).fragment(localId).build())
      .setClassName(THEMES_PACKAGE, targetClass)
      .putExtra(EXTRA_RESOURCE_CODE, RESOURCE_CODE_ICONS)
      // Themes falls back to group 0, item 0 when the requested local record no longer exists.
      .putExtra(EXTRA_RES_GROUP, -1)
      .putExtra(EXTRA_RES_INDEX, -1)
      .apply { autoApplyToken?.let { putExtra(AUTO_APPLY_TOKEN_EXTRA, it) } }

  fun isGlobalLegacyThemes(pm: PackageManager): Boolean {
    val detail = activityAvailability(pm, ComponentName(THEMES_PACKAGE, THEME_DETAIL_ACTIVITY))
    return isGlobalLegacyThemes(detail, globalDetail(pm, detail))
  }

  private fun globalDetail(pm: PackageManager, detail: ThemeActivityAvailability) =
    if (detail == ThemeActivityAvailability.MISSING) {
      activityAvailability(pm, ComponentName(THEMES_PACKAGE, GLOBAL_THEME_DETAIL_ACTIVITY))
    } else ThemeActivityAvailability.MISSING

  fun nativeDetail(context: Context, localId: String): Intent {
    val pm = context.packageManager
    val detail = activityAvailability(pm, ComponentName(THEMES_PACKAGE, THEME_DETAIL_ACTIVITY))
    val split = if (detail == ThemeActivityAvailability.PRIVATE_ENABLED) {
      activityAvailability(pm, ComponentName(THEMES_PACKAGE, PAD_SPLIT_ACTIVITY))
    } else ThemeActivityAvailability.MISSING
    return buildNativeDetailIntent(resolveNativeDetailActivityClass(detail, split, globalDetail(pm, detail)), localId)
  }

  sealed interface AutoApplyDecision {
    data object AlreadyHandled : AutoApplyDecision
    data object Expired : AutoApplyDecision
    data class Launch(val intent: Intent) : AutoApplyDecision
  }

  fun takeAutoApplyDecision(
    context: Context,
    report: NativeIconImportReport,
    nowElapsedMillis: Long = SystemClock.elapsedRealtime(),
  ): AutoApplyDecision {
    val token = report.autoApplyToken ?: return AutoApplyDecision.AlreadyHandled
    if (!report.imported || token != report.token) return AutoApplyDecision.AlreadyHandled
    val status = try {
      local(context).takeNavigationDecision(report, nowElapsedMillis)
    } catch (failure: Exception) {
      android.util.Log.w("KeiHomePackImport", "Automatic navigation receipt is unconfirmed", failure)
      AutoApplyNavigationStatus.ALREADY_HANDLED
    }
    return when (status) {
      AutoApplyNavigationStatus.ALREADY_HANDLED -> AutoApplyDecision.AlreadyHandled
      AutoApplyNavigationStatus.EXPIRED -> AutoApplyDecision.Expired
      AutoApplyNavigationStatus.LAUNCH -> AutoApplyDecision.Launch(
        nativeDetail(context, requireNotNull(report.localId)).putExtra(AUTO_APPLY_TOKEN_EXTRA, token),
      )
    }
  }

  fun markAutoApplyHandled(context: Context, report: NativeIconImportReport): Boolean = try {
    local(context).markNavigationHandled(report)
  } catch (failure: Exception) {
    android.util.Log.w("KeiHomePackImport", "Cannot mark automatic apply handled", failure)
    false
  }

  fun abandonPending(context: Context): Boolean {
    val token = try {
      local(context).abandonPending()
    } catch (failure: Exception) {
      android.util.Log.w("KeiHomePackImport", "Cannot clear pending native import", failure)
      return false
    } ?: return false
    try {
      IconPackHandoffs.file(context, token).delete()
    } catch (_: Exception) {}
    return true
  }

  fun takeAutoApply(context: Context, report: NativeIconImportReport): Intent? {
    val token = report.autoApplyToken ?: return null
    if (!report.imported || token != report.token) return null
    val consumed = try { local(context).takeNavigation(report)
    } catch (failure: Exception) {
      android.util.Log.w("KeiHomePackImport", "Automatic navigation receipt is unconfirmed", failure)
      false
    }
    if (!consumed) return null
    return nativeDetail(context, requireNotNull(report.localId)).putExtra(AUTO_APPLY_TOKEN_EXTRA, token)
  }
}

/** The local/remote boundary is not an atomic transaction. An uncertain publication retains
 * the original request and handoff; a recheck republishes its identity for journal recovery. */
internal suspend fun submitNativeImport(store: IconImportLocalStore, request: IconPackImportRequest,
  reports: Flow<NativeIconImportReport?>, timeoutMillis: Long = 120_000L,
  publicationMutex: Mutex = Mutex(), publish: suspend () -> Boolean): NativeIconImportReport? {
  val published = publicationMutex.withLock {
    store.begin(request)
    try { publish()
    } catch (cancelled: CancellationException) { throw cancelled
    } catch (failure: Exception) {
      android.util.Log.w("KeiHomePackImport", "Native submission is unconfirmed", failure)
      false
    }
  }
  val report = if (published) withTimeoutOrNull(timeoutMillis) {
    reports.first { it?.token == request.token && it.userId == request.userId &&
      it.sourceId == request.sourceId && it.status != "IMPORTING" }
  } else null
  return report ?: store.uncertain(request)
}

/** Both snapshot acquisition and the Binder write share the publication owner. Reports may
 * arrive during that call; no store monitor is held across Binder or UI work. */
internal suspend fun recheckNativeImport(store: IconImportLocalStore, publicationMutex: Mutex,
  expected: NativeImportReceiptOperation? = null, canPublish: () -> Boolean = { true },
  publish: suspend (IconImportLocalState) -> Boolean): Boolean = try {
  publicationMutex.withLock {
    val state = store.snapshot()
    currentCoroutineContext().ensureActive()
    if (!canPublish() || (expected != null && state.pendingReceiptOperation(expected.userId) != expected)) false
    else publish(state)
  }
} catch (cancelled: CancellationException) { throw cancelled
} catch (failure: Exception) {
  android.util.Log.w("KeiHomePackImport", "Native operation recheck is unconfirmed", failure)
  false
}
