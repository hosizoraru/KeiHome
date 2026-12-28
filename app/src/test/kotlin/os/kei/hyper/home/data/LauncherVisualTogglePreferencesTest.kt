package os.kei.hyper.home.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.status.NativeRuntimeState
import os.kei.hyper.home.status.RuntimeStatusReport
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.ui.main.DesktopFeatureStatus
import os.kei.hyper.home.ui.main.LauncherIconDimmingUiState
import os.kei.hyper.home.ui.main.desktopIconDimmingStatus

class LauncherVisualTogglePreferencesTest {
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

  @Test fun smallFolderScaleValidationAndPersistenceWork() = runTest {
    assertEquals(SmallFolderScaleChoice(100), SmallFolderScalePreferences.readChoice(null))
    for (pct in 85..115) {
      assertTrue(SmallFolderScaleOptions.isValid(pct))
      assertEquals(pct, SmallFolderScaleChoice(pct).scalePercent)
    }
    for (bad in listOf(-1, 0, 84, 116, 200)) {
      assertFalse(SmallFolderScaleOptions.isValid(bad))
      assertThrows(IllegalArgumentException::class.java) { SmallFolderScaleChoice(bad) }
    }
    val remote = FakeSharedPreferences()
    assertEquals("theme_effects", SmallFolderScalePreferences.GROUP)
    SmallFolderScalePreferences.save(remote.preferences, SmallFolderScaleChoice(110))
    assertEquals(SmallFolderScaleChoice(110), SmallFolderScalePreferences.readConfirmed(remote.preferences))
    remote.values[SmallFolderScalePreferences.KEY] = 50
    assertEquals(SmallFolderScaleChoice(100), SmallFolderScalePreferences.readChoice(remote.preferences))
    assertTrue(SmallFolderScalePreferences.isPreferenceKey(null))
    assertTrue(SmallFolderScalePreferences.isPreferenceKey(SmallFolderScalePreferences.KEY))
    assertFalse(SmallFolderScalePreferences.isPreferenceKey(DrawerBackgroundPreferences.UNLOCK_BLUR_KEY))
  }

  @Test fun drawerBackgroundWireEncodingAndPersistenceWork() = runTest {
    assertEquals(DrawerBackgroundChoice(false, 0), DrawerBackgroundPreferences.readChoice(null))
    assertEquals(0, DrawerBackgroundChoice().options)
    for (unlock in listOf(false, true)) {
      for (radius in listOf(0, 10, 24, 40, 60, 80, 100, 120)) {
        val choice = DrawerBackgroundChoice(unlock, radius)
        val wire = choice.options
        assertTrue(DrawerBackgroundOptions.isValid(wire))
        assertEquals(choice, DrawerBackgroundOptions.decode(wire))
      }
    }
    for (badRadius in listOf(-1, 1, 9, 121, 127)) {
      assertFalse(DrawerBackgroundOptions.isValidRadius(badRadius))
      assertThrows(IllegalArgumentException::class.java) { DrawerBackgroundChoice(true, badRadius) }
    }
    for (badWire in listOf(-1, 2, 18, 242, 255, 256, 0x1000)) {
      assertFalse("wire=$badWire", DrawerBackgroundOptions.isValid(badWire))
      assertNull(DrawerBackgroundOptions.decode(badWire))
    }
    val remote = FakeSharedPreferences()
    val custom = DrawerBackgroundChoice(unlockBlur = true, blurRadiusDp = 80)
    DrawerBackgroundPreferences.save(remote.preferences, custom)
    assertEquals(custom, DrawerBackgroundPreferences.readConfirmed(remote.preferences))
    remote.values[DrawerBackgroundPreferences.BLUR_RADIUS_KEY] = 5
    assertEquals(
      DrawerBackgroundChoice(unlockBlur = true, blurRadiusDp = 0),
      DrawerBackgroundPreferences.readChoice(remote.preferences),
    )
    assertTrue(DrawerBackgroundPreferences.isPreferenceKey(null))
    assertTrue(DrawerBackgroundPreferences.isPreferenceKey(DrawerBackgroundPreferences.UNLOCK_BLUR_KEY))
    assertTrue(DrawerBackgroundPreferences.isPreferenceKey(DrawerBackgroundPreferences.BLUR_RADIUS_KEY))
    assertFalse(DrawerBackgroundPreferences.isPreferenceKey(SmallFolderScalePreferences.KEY))
  }

  @Test fun mamlHdScaleValidationAndPersistenceWork() = runTest {
    assertEquals(MamlHdScaleChoice(MamlHdScaleMode.SYSTEM), MamlHdScalePreferences.readChoice(null))
    for (mode in MamlHdScaleMode.entries) {
      assertTrue(MamlHdScaleOptions.isValid(mode.wireValue))
      assertEquals(mode, MamlHdScaleMode.fromWire(mode.wireValue))
    }
    assertFalse(MamlHdScaleOptions.isValid(-1))
    assertFalse(MamlHdScaleOptions.isValid(4))

    val remote = FakeSharedPreferences()
    assertEquals("theme_effects", MamlHdScalePreferences.GROUP)
    MamlHdScalePreferences.save(remote.preferences, MamlHdScaleChoice(MamlHdScaleMode.ULTRA_2X))
    assertEquals(MamlHdScaleChoice(MamlHdScaleMode.ULTRA_2X), MamlHdScalePreferences.readConfirmed(remote.preferences))
    remote.values[MamlHdScalePreferences.KEY] = 99
    assertEquals(MamlHdScaleChoice(MamlHdScaleMode.SYSTEM), MamlHdScalePreferences.readChoice(remote.preferences))
    assertTrue(MamlHdScalePreferences.isPreferenceKey(null))
    assertTrue(MamlHdScalePreferences.isPreferenceKey(MamlHdScalePreferences.KEY))
    assertFalse(MamlHdScalePreferences.isPreferenceKey(SearchCapsulePreferences.MODE_KEY))
  }

  @Test fun searchCapsuleValidationNativeEnablementAndPersistenceWork() = runTest {
    assertEquals(SearchCapsuleChoice(), SearchCapsulePreferences.readChoice(null))
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.SYSTEM).nativeEnabled)
    assertTrue(SearchCapsuleChoice(SearchCapsuleMode.GLOBAL_SEARCH).nativeEnabled)
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "").nativeEnabled)
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "nodot").nativeEnabled)
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "bad pkg!").nativeEnabled)
    assertTrue(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "com.android.chrome").nativeEnabled)

    val remote = FakeSharedPreferences()
    val custom = SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "org.mozilla.firefox")
    SearchCapsulePreferences.save(remote.preferences, custom)
    assertEquals(custom, SearchCapsulePreferences.readConfirmed(remote.preferences))
    remote.values[SearchCapsulePreferences.PACKAGE_KEY] = "invalid package"
    assertEquals(
      SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, ""),
      SearchCapsulePreferences.readChoice(remote.preferences),
    )
    assertTrue(SearchCapsulePreferences.isPreferenceKey(null))
    assertTrue(SearchCapsulePreferences.isPreferenceKey(SearchCapsulePreferences.MODE_KEY))
    assertTrue(SearchCapsulePreferences.isPreferenceKey(SearchCapsulePreferences.PACKAGE_KEY))
    assertFalse(SearchCapsulePreferences.isPreferenceKey(MamlHdScalePreferences.KEY))
  }
}
