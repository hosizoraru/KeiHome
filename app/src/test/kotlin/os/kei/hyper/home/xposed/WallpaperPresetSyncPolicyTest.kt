package os.kei.hyper.home.xposed

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.data.WallpaperPresetBinding

class WallpaperPresetSyncPolicyTest {
  private val light = WallpaperPresetBinding("v2:light", "m2:light")
  private val dark = WallpaperPresetBinding("v2:dark", "m2:dark")

  @Test fun lightDarkLightCycleAppliesAndSettlesEachDirection() {
    val policy = WallpaperPresetSyncPolicy()

    val toDark = policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = true, target = dark, nowMs = 1_000L)
    assertTrue(toDark is TriggerDecision.Run)
    policy.beginApply(darkMode = true, target = dark)
    assertEquals(PresetModeState.APPLYING, policy.snapshot(activeDarkMode = true).darkState)

    val darkDone = policy.onApplyCompleted(darkMode = true, target = dark, verified = true, nowMs = 1_500L)
    assertEquals(CompletionDecision.Done(runPendingImmediately = false), darkDone)
    assertEquals(PresetModeState.SETTLED, policy.snapshot(activeDarkMode = true).darkState)

    // Duplicate config event in settled mode is ignored.
    assertEquals(
      TriggerDecision.NoOp,
      policy.onTrigger(SyncTrigger.CONFIG_CHANGED, darkMode = true, target = dark, nowMs = 1_600L),
    )

    // Switching back to Light MUST schedule and run Light even after Dark succeeded.
    val toLight = policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = false, target = light, nowMs = 2_000L)
    assertTrue(toLight is TriggerDecision.Run)
    policy.beginApply(darkMode = false, target = light)
    val lightDone = policy.onApplyCompleted(darkMode = false, target = light, verified = true, nowMs = 2_600L)
    assertEquals(CompletionDecision.Done(runPendingImmediately = false), lightDone)
    val snap = policy.snapshot(activeDarkMode = false)
    assertFalse(snap.applying)
    assertEquals(PresetModeState.SETTLED, snap.lightState)
    assertEquals(light.key, snap.lightStateKey)
  }

  @Test fun midApplyModeFlipCoalescesIntoImmediateReevaluation() {
    val policy = WallpaperPresetSyncPolicy()
    assertTrue(policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = true, target = dark, nowMs = 100L) is TriggerDecision.Run)
    policy.beginApply(darkMode = true, target = dark)

    // Mode flips to Light while Dark apply is still blocked in HyperOS IPC.
    assertEquals(
      TriggerDecision.DeferWhileApplying,
      policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = false, target = light, nowMs = 300L),
    )

    val done = policy.onApplyCompleted(darkMode = true, target = dark, verified = true, nowMs = 900L)
    assertEquals(CompletionDecision.Done(runPendingImmediately = true), done)

    val followup = policy.onTrigger(SyncTrigger.RETRY_TIMER, darkMode = false, target = light, nowMs = 901L)
    assertTrue(followup is TriggerDecision.Run)
  }

  @Test fun manualWallpaperChangedIgnoredWhenSettledAndRetriedWhenUnsettled() {
    val policy = WallpaperPresetSyncPolicy()
    policy.beginApply(darkMode = true, target = dark)
    policy.onAlreadyActive(darkMode = true, target = dark)

    // User manually changed wallpaper in settled mode -> KeiHome must NOT overwrite it.
    assertEquals(
      TriggerDecision.NoOp,
      policy.onTrigger(SyncTrigger.WALLPAPER_CHANGED, darkMode = true, target = dark, nowMs = 5_000L),
    )

    // Mode changed to Light (unsettled) and wallpaper changed -> should schedule recovery sync.
    val decision = policy.onTrigger(SyncTrigger.WALLPAPER_CHANGED, darkMode = false, target = light, nowMs = 10_000L)
    assertEquals(TriggerDecision.Run(debounceMs = 250L, darkMode = false, target = light), decision)
  }

  @Test fun transientMissingRetriesWithinRecentWindowAndSettlesMissingOutsideWindow() {
    val policy = WallpaperPresetSyncPolicy()
    policy.onTrigger(SyncTrigger.WALLPAPER_CHANGED, darkMode = false, target = light, nowMs = 10_000L)

    policy.beginApply(darkMode = false, target = light)
    assertEquals(
      CompletionDecision.RetryAfter(WallpaperPresetSyncPolicy.MISSING_RETRY_DELAYS[0]),
      policy.onMissing(darkMode = false, target = light, nowMs = 11_000L),
    )

    policy.beginApply(darkMode = false, target = light)
    assertEquals(
      CompletionDecision.RetryAfter(WallpaperPresetSyncPolicy.MISSING_RETRY_DELAYS[1]),
      policy.onMissing(darkMode = false, target = light, nowMs = 12_000L),
    )

    // Exhausted retries inside window or outside window -> terminal MISSING.
    policy.beginApply(darkMode = false, target = light)
    assertEquals(
      CompletionDecision.Done(runPendingImmediately = false),
      policy.onMissing(darkMode = false, target = light, nowMs = 15_000L),
    )
    assertEquals(PresetModeState.MISSING, policy.snapshot(activeDarkMode = false).lightState)
  }

  @Test fun applyFailureRetriesWithBackoffAndRecoversOnUserPresentOrManualApply() {
    val policy = WallpaperPresetSyncPolicy()
    for (expectedDelay in WallpaperPresetSyncPolicy.APPLY_RETRY_DELAYS) {
      policy.beginApply(darkMode = false, target = light)
      val decision = policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 2_000L)
      assertEquals(CompletionDecision.RetryAfter(expectedDelay), decision)
      assertEquals(PresetModeState.APPLYING, policy.snapshot(activeDarkMode = false).lightState)
    }

    // Next failure exhausts backoff -> APPLY_FAILED.
    policy.beginApply(darkMode = false, target = light)
    val terminal = policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 9_000L)
    assertEquals(CompletionDecision.Done(runPendingImmediately = false), terminal)
    assertEquals(PresetModeState.APPLY_FAILED, policy.snapshot(activeDarkMode = false).lightState)

    // Unlocking triggers fresh recovery run with reset retry budget.
    val unlockRun = policy.onTrigger(SyncTrigger.USER_PRESENT, darkMode = false, target = light, nowMs = 10_000L)
    assertTrue(unlockRun is TriggerDecision.Run)

    // If that still fails once, retry budget starts from index 0 again.
    policy.beginApply(darkMode = false, target = light)
    assertEquals(
      CompletionDecision.RetryAfter(WallpaperPresetSyncPolicy.APPLY_RETRY_DELAYS[0]),
      policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 10_200L),
    )

    // MANUAL_APPLY always runs immediately with zero debounce.
    val manual = policy.onTrigger(SyncTrigger.MANUAL_APPLY, darkMode = false, target = light, nowMs = 10_300L)
    assertEquals(TriggerDecision.Run(debounceMs = 0L, darkMode = false, target = light), manual)
  }

  @Test fun nullTargetClearsModeStateAndSettledCache() {
    val policy = WallpaperPresetSyncPolicy()
    policy.beginApply(darkMode = false, target = light)
    policy.onAlreadyActive(darkMode = false, target = light)
    assertEquals(PresetModeState.SETTLED, policy.snapshot(false).lightState)

    assertEquals(
      TriggerDecision.NoOp,
      policy.onTrigger(SyncTrigger.PREFS_CHANGED, darkMode = false, target = null, nowMs = 3_000L),
    )
    val snap = policy.snapshot(false)
    assertEquals(PresetModeState.IDLE, snap.lightState)
    assertNull(snap.lightStateKey)
  }

  @Test fun configChangedAndSameModeUiModeNoOpInTerminalStates() {
    val policy = WallpaperPresetSyncPolicy()

    // Terminal MISSING suppresses repeated CONFIG_CHANGED / same-mode UI_MODE_CHANGED, but flips on mode switch.
    policy.beginApply(darkMode = false, target = light)
    assertEquals(CompletionDecision.Done(false), policy.onMissing(darkMode = false, target = light, nowMs = 1_000L))
    assertEquals(PresetModeState.MISSING, policy.snapshot(false).lightState)
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.CONFIG_CHANGED, darkMode = false, target = light, nowMs = 2_000L))
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = false, target = light, nowMs = 2_500L))
    assertEquals(
      TriggerDecision.Run(debounceMs = 150L, darkMode = true, target = dark),
      policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = true, target = dark, nowMs = 3_000L),
    )

    // Terminal AMBIGUOUS and APPLY_FAILED suppress CONFIG_CHANGED too; SETTLED stays NoOp.
    policy.beginApply(darkMode = true, target = dark)
    assertEquals(CompletionDecision.Done(false), policy.onAmbiguous(darkMode = true, target = dark))
    assertEquals(PresetModeState.AMBIGUOUS, policy.snapshot(true).darkState)
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.CONFIG_CHANGED, darkMode = true, target = dark, nowMs = 3_200L))

    policy.beginApply(darkMode = true, target = dark)
    repeat(WallpaperPresetSyncPolicy.APPLY_RETRY_DELAYS.size) {
      assertTrue(policy.onApplyCompleted(darkMode = true, target = dark, verified = false, nowMs = 4_000L) is CompletionDecision.RetryAfter)
      policy.beginApply(darkMode = true, target = dark)
    }
    assertEquals(CompletionDecision.Done(false), policy.onApplyCompleted(darkMode = true, target = dark, verified = false, nowMs = 5_000L))
    assertEquals(PresetModeState.APPLY_FAILED, policy.snapshot(true).darkState)
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.CONFIG_CHANGED, darkMode = true, target = dark, nowMs = 6_000L))
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = true, target = dark, nowMs = 6_500L))

    // Switching back to Light works immediately.
    assertTrue(policy.onTrigger(SyncTrigger.UI_MODE_CHANGED, darkMode = false, target = light, nowMs = 7_000L) is TriggerDecision.Run)
    policy.beginApply(darkMode = false, target = light)
    policy.onAlreadyActive(darkMode = false, target = light)
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.CONFIG_CHANGED, darkMode = false, target = light, nowMs = 7_500L))
  }

  @Test fun userPresentRecoversApplyFailedOnceAndIgnoresMissing() {
    val policy = WallpaperPresetSyncPolicy()
    policy.beginApply(darkMode = false, target = light)
    assertEquals(CompletionDecision.Done(false), policy.onMissing(darkMode = false, target = light, nowMs = 1_000L))
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.USER_PRESENT, darkMode = false, target = light, nowMs = 2_000L))

    // Reach APPLY_FAILED on Light.
    assertTrue(policy.onTrigger(SyncTrigger.MANUAL_APPLY, darkMode = false, target = light, nowMs = 3_000L) is TriggerDecision.Run)
    repeat(WallpaperPresetSyncPolicy.APPLY_RETRY_DELAYS.size) {
      policy.beginApply(darkMode = false, target = light)
      assertTrue(policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 4_000L) is CompletionDecision.RetryAfter)
    }
    policy.beginApply(darkMode = false, target = light)
    assertEquals(CompletionDecision.Done(false), policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 5_000L))
    assertEquals(PresetModeState.APPLY_FAILED, policy.snapshot(false).lightState)

    // First unlock attempts recovery once; if it fails again, a second unlock without mode/wallpaper change is NoOp.
    assertEquals(
      TriggerDecision.Run(debounceMs = 150L, darkMode = false, target = light),
      policy.onTrigger(SyncTrigger.USER_PRESENT, darkMode = false, target = light, nowMs = 6_000L),
    )
    repeat(WallpaperPresetSyncPolicy.APPLY_RETRY_DELAYS.size) {
      policy.beginApply(darkMode = false, target = light)
      assertTrue(policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 6_500L) is CompletionDecision.RetryAfter)
    }
    policy.beginApply(darkMode = false, target = light)
    assertEquals(CompletionDecision.Done(false), policy.onApplyCompleted(darkMode = false, target = light, verified = false, nowMs = 7_000L))
    assertEquals(TriggerDecision.NoOp, policy.onTrigger(SyncTrigger.USER_PRESENT, darkMode = false, target = light, nowMs = 8_000L))
  }
}
