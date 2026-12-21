package os.kei.hyper.home.data

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherWavePreferencesTest {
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
