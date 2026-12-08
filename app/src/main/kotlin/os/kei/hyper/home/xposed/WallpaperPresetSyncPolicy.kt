package os.kei.hyper.home.xposed

import os.kei.hyper.home.data.WallpaperPresetBinding

internal enum class PresetModeState {
  IDLE,
  APPLYING,
  SETTLED,
  MISSING,
  AMBIGUOUS,
  APPLY_FAILED,
}

internal enum class SyncTrigger {
  STARTUP,
  UI_MODE_CHANGED,
  CONFIG_CHANGED,
  PREFS_CHANGED,
  USER_UNLOCKED,
  USER_PRESENT,
  WALLPAPER_CHANGED,
  MANUAL_APPLY,
  RETRY_TIMER,
}

internal data class SyncSnapshot(
  val activeDarkMode: Boolean,
  val applying: Boolean,
  val applyingKey: String?,
  val lightState: PresetModeState,
  val darkState: PresetModeState,
  val lightStateKey: String?,
  val darkStateKey: String?,
)

internal sealed interface TriggerDecision {
  data object NoOp : TriggerDecision
  data object DeferWhileApplying : TriggerDecision
  data class Run(val debounceMs: Long, val darkMode: Boolean, val target: WallpaperPresetBinding) : TriggerDecision
}

internal sealed interface CompletionDecision {
  data class Done(val runPendingImmediately: Boolean) : CompletionDecision
  data class RetryAfter(val delayMs: Long) : CompletionDecision
}

/**
 * Pure coordination state machine for Dark/Light wallpaper preset synchronization.
 * Owned by the `KeiHomeWallpaperPresets` control thread so state transitions never race with
 * blocking HyperOS provider IPC on the apply thread.
 */
internal class WallpaperPresetSyncPolicy {
  var inFlight: Boolean = false
    private set

  private var applyingMode: Boolean? = null
  private var applyingTargetKey: String? = null
  private var settled: Pair<Boolean, String>? = null
  private var lastEvaluatedDarkMode: Boolean? = null
  private var userPresentRecovered: Pair<Boolean, String>? = null
  private var lightState: PresetModeState = PresetModeState.IDLE
  private var darkState: PresetModeState = PresetModeState.IDLE
  private var lightStateKey: String? = null
  private var darkStateKey: String? = null
  private var applyFailureCount: Int = 0
  private var missingRetryCount: Int = 0
  private var pendingReevaluation: Boolean = false
  private var lastApplyCompletedAtMs: Long = -1L
  private var lastWallpaperChangedAtMs: Long = -1L

  fun snapshot(activeDarkMode: Boolean): SyncSnapshot = SyncSnapshot(
    activeDarkMode = activeDarkMode,
    applying = inFlight,
    applyingKey = if (inFlight) applyingTargetKey else null,
    lightState = lightState,
    darkState = darkState,
    lightStateKey = lightStateKey,
    darkStateKey = darkStateKey,
  )

  fun onTrigger(
    trigger: SyncTrigger,
    darkMode: Boolean,
    target: WallpaperPresetBinding?,
    nowMs: Long,
  ): TriggerDecision {
    if (trigger == SyncTrigger.WALLPAPER_CHANGED) {
      lastWallpaperChangedAtMs = nowMs
      userPresentRecovered = null
    }

    if (target == null) {
      lastEvaluatedDarkMode = darkMode
      setModeState(darkMode, PresetModeState.IDLE, null)
      if (settled?.first == darkMode) settled = null
      if (userPresentRecovered?.first == darkMode) userPresentRecovered = null
      applyFailureCount = 0
      missingRetryCount = 0
      if (inFlight && trigger != SyncTrigger.WALLPAPER_CHANGED) {
        pendingReevaluation = true
      }
      return TriggerDecision.NoOp
    }

    if (inFlight) {
      pendingReevaluation = true
      return TriggerDecision.DeferWhileApplying
    }

    val selection = darkMode to target.key
    val isSettledForSelection = settled == selection
    val isTerminalSameMode = lastEvaluatedDarkMode == darkMode && isTerminalForSelection(darkMode, target.key)

    return when (trigger) {
      SyncTrigger.WALLPAPER_CHANGED -> {
        if (isSettledForSelection) TriggerDecision.NoOp
        else TriggerDecision.Run(debounceMs = 250L, darkMode = darkMode, target = target)
      }

      SyncTrigger.USER_PRESENT -> {
        val currentState = stateFor(darkMode)
        if (!isSettledForSelection &&
          currentState == PresetModeState.APPLY_FAILED &&
          stateKeyFor(darkMode) == target.key &&
          userPresentRecovered != selection
        ) {
          userPresentRecovered = selection
          applyFailureCount = 0
          missingRetryCount = 0
          TriggerDecision.Run(debounceMs = 150L, darkMode = darkMode, target = target)
        } else {
          TriggerDecision.NoOp
        }
      }

      SyncTrigger.MANUAL_APPLY -> {
        settled = null
        userPresentRecovered = null
        applyFailureCount = 0
        missingRetryCount = 0
        TriggerDecision.Run(debounceMs = 0L, darkMode = darkMode, target = target)
      }

      SyncTrigger.CONFIG_CHANGED,
      SyncTrigger.USER_UNLOCKED,
      SyncTrigger.STARTUP -> {
        if (isTerminalSameMode) {
          TriggerDecision.NoOp
        } else {
          if (lastEvaluatedDarkMode != darkMode) {
            settled = null
            userPresentRecovered = null
            applyFailureCount = 0
            missingRetryCount = 0
          }
          TriggerDecision.Run(
            debounceMs = if (trigger == SyncTrigger.STARTUP) 0L else 150L,
            darkMode = darkMode,
            target = target,
          )
        }
      }

      SyncTrigger.UI_MODE_CHANGED -> {
        if (isTerminalSameMode) {
          TriggerDecision.NoOp
        } else {
          settled = null
          userPresentRecovered = null
          applyFailureCount = 0
          missingRetryCount = 0
          TriggerDecision.Run(debounceMs = 150L, darkMode = darkMode, target = target)
        }
      }

      SyncTrigger.PREFS_CHANGED -> {
        if (isSettledForSelection) {
          TriggerDecision.NoOp
        } else {
          settled = null
          userPresentRecovered = null
          applyFailureCount = 0
          missingRetryCount = 0
          TriggerDecision.Run(debounceMs = 100L, darkMode = darkMode, target = target)
        }
      }

      SyncTrigger.RETRY_TIMER -> {
        if (isSettledForSelection) TriggerDecision.NoOp
        else TriggerDecision.Run(debounceMs = 0L, darkMode = darkMode, target = target)
      }
    }
  }

  fun beginApply(darkMode: Boolean, target: WallpaperPresetBinding) {
    val previousMode = lastEvaluatedDarkMode
    lastEvaluatedDarkMode = darkMode
    if (previousMode != null && previousMode != darkMode) {
      userPresentRecovered = null
    }
    inFlight = true
    applyingMode = darkMode
    applyingTargetKey = target.key
    setModeState(darkMode, PresetModeState.APPLYING, target.key)
    pendingReevaluation = false
  }

  fun onAlreadyActive(darkMode: Boolean, target: WallpaperPresetBinding): CompletionDecision {
    val rerun = finishApply()
    settled = darkMode to target.key
    setModeState(darkMode, PresetModeState.SETTLED, target.key)
    applyFailureCount = 0
    missingRetryCount = 0
    return CompletionDecision.Done(runPendingImmediately = rerun)
  }

  fun onAmbiguous(darkMode: Boolean, target: WallpaperPresetBinding): CompletionDecision {
    val rerun = finishApply()
    settled = null
    setModeState(darkMode, PresetModeState.AMBIGUOUS, target.key)
    applyFailureCount = 0
    missingRetryCount = 0
    return CompletionDecision.Done(runPendingImmediately = rerun)
  }

  fun onMissing(darkMode: Boolean, target: WallpaperPresetBinding, nowMs: Long): CompletionDecision {
    val rerun = finishApply()
    if (rerun) {
      applyFailureCount = 0
      missingRetryCount = 0
      return CompletionDecision.Done(runPendingImmediately = true)
    }
    val recentMutation = isRecent(lastApplyCompletedAtMs, nowMs) || isRecent(lastWallpaperChangedAtMs, nowMs)
    if (recentMutation && missingRetryCount < MISSING_RETRY_DELAYS.size) {
      val delayMs = MISSING_RETRY_DELAYS[missingRetryCount++]
      setModeState(darkMode, PresetModeState.APPLYING, target.key)
      return CompletionDecision.RetryAfter(delayMs)
    }
    settled = null
    setModeState(darkMode, PresetModeState.MISSING, target.key)
    return CompletionDecision.Done(runPendingImmediately = false)
  }

  fun onApplyCompleted(
    darkMode: Boolean,
    target: WallpaperPresetBinding,
    verified: Boolean,
    nowMs: Long,
  ): CompletionDecision {
    val rerun = finishApply()
    lastApplyCompletedAtMs = nowMs
    if (verified) {
      settled = darkMode to target.key
      setModeState(darkMode, PresetModeState.SETTLED, target.key)
      applyFailureCount = 0
      missingRetryCount = 0
      return CompletionDecision.Done(runPendingImmediately = rerun)
    }
    if (rerun) {
      applyFailureCount = 0
      missingRetryCount = 0
      return CompletionDecision.Done(runPendingImmediately = true)
    }
    if (applyFailureCount < APPLY_RETRY_DELAYS.size) {
      val delayMs = APPLY_RETRY_DELAYS[applyFailureCount++]
      setModeState(darkMode, PresetModeState.APPLYING, target.key)
      return CompletionDecision.RetryAfter(delayMs)
    }
    settled = null
    setModeState(darkMode, PresetModeState.APPLY_FAILED, target.key)
    return CompletionDecision.Done(runPendingImmediately = false)
  }

  fun onStaleAborted(): Boolean {
    val mode = applyingMode
    val key = applyingTargetKey
    val rerun = finishApply()
    if (mode != null && stateFor(mode) == PresetModeState.APPLYING && stateKeyFor(mode) == key) {
      setModeState(mode, PresetModeState.IDLE, null)
    }
    return rerun
  }

  fun onUnavailable(recordFailure: Boolean = false): Boolean {
    val mode = applyingMode
    val key = applyingTargetKey
    val wasInFlight = inFlight
    val rerun = finishApply()
    settled = null
    lastEvaluatedDarkMode = null
    userPresentRecovered = null
    applyFailureCount = 0
    missingRetryCount = 0
    pendingReevaluation = false
    if (wasInFlight && mode != null) {
      if (recordFailure) {
        setModeState(mode, PresetModeState.APPLY_FAILED, key)
      } else {
        setModeState(mode, PresetModeState.IDLE, null)
      }
    }
    return rerun
  }

  private fun isTerminalForSelection(darkMode: Boolean, key: String): Boolean {
    if (settled == (darkMode to key)) return true
    if (stateKeyFor(darkMode) != key) return false
    return stateFor(darkMode) in TERMINAL_STATES
  }

  private fun finishApply(): Boolean {
    val rerun = pendingReevaluation
    inFlight = false
    applyingMode = null
    applyingTargetKey = null
    pendingReevaluation = false
    return rerun
  }

  private fun isRecent(timestampMs: Long, nowMs: Long): Boolean =
    timestampMs >= 0L && nowMs >= timestampMs && nowMs - timestampMs <= RECENT_MUTATION_WINDOW_MS

  private fun stateFor(darkMode: Boolean): PresetModeState = if (darkMode) darkState else lightState

  private fun stateKeyFor(darkMode: Boolean): String? = if (darkMode) darkStateKey else lightStateKey

  private fun setModeState(darkMode: Boolean, state: PresetModeState, key: String?) {
    if (darkMode) {
      darkState = state
      darkStateKey = key
    } else {
      lightState = state
      lightStateKey = key
    }
  }

  companion object {
    val APPLY_RETRY_DELAYS = longArrayOf(800L, 2_000L, 4_000L)
    val MISSING_RETRY_DELAYS = longArrayOf(800L, 1_500L)
    const val RECENT_MUTATION_WINDOW_MS = 4_000L
    private val TERMINAL_STATES = setOf(
      PresetModeState.SETTLED,
      PresetModeState.MISSING,
      PresetModeState.AMBIGUOUS,
      PresetModeState.APPLY_FAILED,
    )
  }
}
