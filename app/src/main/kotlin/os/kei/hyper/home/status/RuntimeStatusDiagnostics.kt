package os.kei.hyper.home.status

import android.os.Bundle

internal enum class ClientQueryFailure {
  FRAMEWORK_UNBOUND, SUBMIT_FAILED, NO_SERVER_RECEIPT, REPORT_INVALID, SUPERSEDED,
}

internal enum class NativeUnavailableReason {
  FOREGROUND_USER_UNKNOWN, INACTIVE_USER, BROKER_INACTIVE, WORKER_DRAINING,
  UNSUPPORTED_DEFAULT_HOME, NO_CHANNEL_YET, BROKER_CALLER_REJECTED,
  PEER_CLOSED_BEFORE_GREETING, GREETING_FAILED, MONET_UNSUPPORTED, UNKNOWN,
}

internal enum class EnrichmentStageState { IDLE, LOADING, READY, FAILED, UNAVAILABLE }

internal data class RuntimeStatusTimings(
  val queueMs: Int = -1, val commitMs: Int = -1, val waitMs: Int = -1,
  val dispatchAgeMs: Int = -1, val nativeMs: Int = -1, val coreMs: Int = -1,
  val themeMs: Int = -1, val previewMs: Int = -1,
) {
  fun serverStages() = intArrayOf(dispatchAgeMs, nativeMs, coreMs, themeMs, previewMs)

  companion object {
    fun decode(stages: IntArray?) = stages?.takeIf { it.size == 5 }?.let {
      RuntimeStatusTimings(dispatchAgeMs = it[0], nativeMs = it[1], coreMs = it[2],
        themeMs = it[3], previewMs = it[4])
    }
  }
}

internal data class RuntimeStatusDiagnostics(
  val reason: NativeUnavailableReason? = null,
  val detail: String? = null,
  val timings: RuntimeStatusTimings? = null,
  val supportsProgressive: Boolean = false,
  val supportsDesktopSlot: Boolean = false,
) {
  fun writeTo(bundle: Bundle) {
    bundle.putString("reason", reason?.name)
    bundle.putString("detail", detail)
    bundle.putIntArray("timings", timings?.serverStages())
    bundle.putBoolean(RuntimeStatusProtocol.PROGRESSIVE, supportsProgressive)
    bundle.putBoolean("desktop_slot_v1", supportsDesktopSlot)
  }

  companion object {
    fun decode(bundle: Bundle?, detail: String?) = fromExtras(
      bundle?.getString("reason"), bundle?.getString("detail") ?: detail, bundle?.getIntArray("timings"),
      bundle?.getBoolean(RuntimeStatusProtocol.PROGRESSIVE) == true,
      bundle?.getBoolean("desktop_slot_v1") == true,
    )

    fun fromExtras(reason: String?, detail: String?, stages: IntArray?, progressive: Boolean, desktop: Boolean) =
      RuntimeStatusDiagnostics(NativeUnavailableReason.entries.find { it.name == reason }, detail,
        RuntimeStatusTimings.decode(stages), progressive, desktop)
  }
}

internal data class ThemeReceipt(
  val theme: SystemIconThemeReport?,
  val state: EnrichmentStageState,
  val previewState: EnrichmentStageState,
  val themeMs: Int = -1,
  val previewMs: Int = -1,
)
