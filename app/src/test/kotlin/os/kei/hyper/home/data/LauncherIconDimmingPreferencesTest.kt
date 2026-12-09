package os.kei.hyper.home.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.main.DesktopFeatureStatus
import os.kei.hyper.home.ui.main.LauncherIconDimmingUiState
import os.kei.hyper.home.ui.main.desktopIconDimmingStatus

class LauncherIconDimmingPreferencesTest {
  @Test fun choiceClampsPercentAndMapsBrightnessByteAccurately() {
    assertEquals(128, LauncherIconDimmingChoice(enabled = true, brightnessPercent = 20).brightnessByte)
    assertEquals(50, LauncherIconDimmingChoice(enabled = true, brightnessPercent = 20).normalizedPercent)
    assertEquals(204, LauncherIconDimmingChoice(enabled = true, brightnessPercent = 80).brightnessByte)
    assertEquals(242, LauncherIconDimmingChoice(enabled = true, brightnessPercent = 95).brightnessByte)
    assertEquals(95, LauncherIconDimmingChoice(enabled = true, brightnessPercent = 120).normalizedPercent)
    assertEquals(242, LauncherIconDimmingChoice(enabled = true, brightnessPercent = 120).brightnessByte)
  }

  @Test fun preferenceKeysMatchOnlyRelevantSettings() {
    assertTrue(LauncherIconDimmingPreferences.affects(null))
    assertTrue(LauncherIconDimmingPreferences.affects(LauncherIconDimmingPreferences.KEY_ENABLED))
    assertTrue(LauncherIconDimmingPreferences.affects(LauncherIconDimmingPreferences.KEY_BRIGHTNESS))
    assertTrue(LauncherIconDimmingPreferences.affects(LauncherIconDimmingPreferences.KEY_LABELS_AND_BADGES))
    assertFalse(LauncherIconDimmingPreferences.readChoice(null).dimLabelsAndBadges)
    assertFalse(LauncherIconDimmingPreferences.affects("launcher_label_mode"))
  }

  @Test fun desktopStatusTracksDarkModeGatingAndBrightnessAcknowledgement() {
    val now = 10_000L
    val version = 120000L
    val choice = LauncherIconDimmingChoice(enabled = true, brightnessPercent = 80)
    val baseReport = RuntimeStatusReport(
      requestId = "req",
      userId = 0,
      moduleVersion = version,
      checkedAtElapsed = now,
      nativeState = NativeRuntimeState.READY,
      launcherPid = 1001,
      launcherStartTicks = 2002L,
      launcherCapabilities = LauncherRuntimeCapabilities.KNOWN,
      launcherIconDimmingActive = true,
      launcherIconDimmingBrightness = choice.brightnessByte,
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopIconDimmingStatus(
        LauncherIconDimmingUiState(saved = choice),
        RuntimeStatusUiState(report = baseReport),
        inScope = true,
        isDarkMode = true,
        now = now,
        moduleVersion = version,
      ),
    )
    // In light mode, desktop expects active=false even while user toggle stays enabled.
    assertEquals(
      DesktopFeatureStatus.PENDING,
      desktopIconDimmingStatus(
        LauncherIconDimmingUiState(saved = choice),
        RuntimeStatusUiState(report = baseReport),
        inScope = true,
        isDarkMode = false,
        now = now,
        moduleVersion = version,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.ACCEPTED,
      desktopIconDimmingStatus(
        LauncherIconDimmingUiState(saved = choice),
        RuntimeStatusUiState(
          report = baseReport.copy(
            launcherIconDimmingActive = false,
            launcherIconDimmingBrightness = null,
          ),
        ),
        inScope = true,
        isDarkMode = false,
        now = now,
        moduleVersion = version,
      ),
    )
    assertEquals(
      DesktopFeatureStatus.UNAVAILABLE,
      desktopIconDimmingStatus(
        LauncherIconDimmingUiState(saved = choice),
        RuntimeStatusUiState(
          report = baseReport.copy(
            launcherCapabilities = LauncherRuntimeCapabilities.KNOWN and LauncherRuntimeCapabilities.ICON_DIMMING.inv(),
          ),
        ),
        inScope = true,
        isDarkMode = true,
        now = now,
        moduleVersion = version,
      ),
    )
  }
}
