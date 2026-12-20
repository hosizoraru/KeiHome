package os.kei.hyper.home.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave2bPreferencesTest {
  @Test fun smallFolderScaleValidationAndPersistenceWork() = runBlocking {
    assertEquals(SmallFolderScaleChoice(100), SmallFolderScalePreferences.readChoice(null))
    for (pct in 85..115) {
      assertTrue(SmallFolderScaleOptions.isValid(pct))
      assertEquals(pct, SmallFolderScaleChoice(pct).scalePercent)
    }
    for (bad in listOf(-1, 0, 84, 116, 200)) {
      assertFalse(SmallFolderScaleOptions.isValid(bad))
      assertThrows(IllegalArgumentException::class.java) { SmallFolderScaleChoice(bad) }
    }
    val remote = FakePrefs()
    assertEquals("theme_effects", SmallFolderScalePreferences.GROUP)
    SmallFolderScalePreferences.save(remote.preferences, SmallFolderScaleChoice(110))
    assertEquals(SmallFolderScaleChoice(110), SmallFolderScalePreferences.readConfirmed(remote.preferences))
    remote.values[SmallFolderScalePreferences.KEY] = 50
    assertEquals(SmallFolderScaleChoice(100), SmallFolderScalePreferences.readChoice(remote.preferences))
    assertTrue(SmallFolderScalePreferences.isPreferenceKey(null))
    assertTrue(SmallFolderScalePreferences.isPreferenceKey(SmallFolderScalePreferences.KEY))
    assertFalse(SmallFolderScalePreferences.isPreferenceKey(DrawerBackgroundPreferences.UNLOCK_BLUR_KEY))
  }

  @Test fun drawerBackgroundWireEncodingAndPersistenceWork() = runBlocking {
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
    val remote = FakePrefs()
    val custom = DrawerBackgroundChoice(unlockBlur = true, blurRadiusDp = 80)
    DrawerBackgroundPreferences.save(remote.preferences, custom)
    assertEquals(custom, DrawerBackgroundPreferences.readConfirmed(remote.preferences))
    remote.values[DrawerBackgroundPreferences.BLUR_RADIUS_KEY] = 5
    assertEquals(DrawerBackgroundChoice(unlockBlur = true, blurRadiusDp = 0), DrawerBackgroundPreferences.readChoice(remote.preferences))
    assertTrue(DrawerBackgroundPreferences.isPreferenceKey(null))
    assertTrue(DrawerBackgroundPreferences.isPreferenceKey(DrawerBackgroundPreferences.UNLOCK_BLUR_KEY))
    assertTrue(DrawerBackgroundPreferences.isPreferenceKey(DrawerBackgroundPreferences.BLUR_RADIUS_KEY))
    assertFalse(DrawerBackgroundPreferences.isPreferenceKey(SmallFolderScalePreferences.KEY))
  }

  private class FakePrefs {
    val values = mutableMapOf<String, Any>()
    val preferences: SharedPreferences = Proxy.newProxyInstance(
      SharedPreferences::class.java.classLoader,
      arrayOf(SharedPreferences::class.java),
    ) { proxy, method, args ->
      when (method.name) {
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        "toString" -> "Wave2bPreferencesTest"
        "getAll" -> values.toMap()
        "edit" -> editor()
        else -> error("Unexpected call: ${method.name}")
      }
    } as SharedPreferences

    private fun editor(): SharedPreferences.Editor {
      val pending = mutableMapOf<String, Any?>()
      return Proxy.newProxyInstance(
        SharedPreferences.Editor::class.java.classLoader,
        arrayOf(SharedPreferences.Editor::class.java),
      ) { editor, method, args ->
        when (method.name) {
          "putInt" -> { pending[args!![0] as String] = args[1] as Int; editor }
          "putBoolean" -> { pending[args!![0] as String] = args[1] as Boolean; editor }
          "commit" -> {
            pending.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
            true
          }
          else -> error("Unexpected editor call: ${method.name}")
        }
      } as SharedPreferences.Editor
    }
  }
}
