package os.kei.hyper.home.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave3PreferencesTest {
  @Test fun mamlHdScaleValidationAndPersistenceWork() = runBlocking {
    assertEquals(MamlHdScaleChoice(MamlHdScaleMode.SYSTEM), MamlHdScalePreferences.readChoice(null))
    for (mode in MamlHdScaleMode.entries) {
      assertTrue(MamlHdScaleOptions.isValid(mode.wireValue))
      assertEquals(mode, MamlHdScaleMode.fromWire(mode.wireValue))
    }
    assertFalse(MamlHdScaleOptions.isValid(-1))
    assertFalse(MamlHdScaleOptions.isValid(4))

    val remote = FakePrefs()
    assertEquals("theme_effects", MamlHdScalePreferences.GROUP)
    MamlHdScalePreferences.save(remote.preferences, MamlHdScaleChoice(MamlHdScaleMode.ULTRA_2X))
    assertEquals(MamlHdScaleChoice(MamlHdScaleMode.ULTRA_2X), MamlHdScalePreferences.readConfirmed(remote.preferences))
    remote.values[MamlHdScalePreferences.KEY] = 99
    assertEquals(MamlHdScaleChoice(MamlHdScaleMode.SYSTEM), MamlHdScalePreferences.readChoice(remote.preferences))
    assertTrue(MamlHdScalePreferences.isPreferenceKey(null))
    assertTrue(MamlHdScalePreferences.isPreferenceKey(MamlHdScalePreferences.KEY))
    assertFalse(MamlHdScalePreferences.isPreferenceKey(SearchCapsulePreferences.MODE_KEY))
  }

  @Test fun searchCapsuleValidationNativeEnablementAndPersistenceWork() = runBlocking {
    assertEquals(SearchCapsuleChoice(), SearchCapsulePreferences.readChoice(null))
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.SYSTEM).nativeEnabled)
    assertTrue(SearchCapsuleChoice(SearchCapsuleMode.GLOBAL_SEARCH).nativeEnabled)
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "").nativeEnabled)
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "nodot").nativeEnabled)
    assertFalse(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "bad pkg!").nativeEnabled)
    assertTrue(SearchCapsuleChoice(SearchCapsuleMode.CUSTOM_APP, "com.android.chrome").nativeEnabled)

    val remote = FakePrefs()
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

  private class FakePrefs {
    val values = mutableMapOf<String, Any>()
    val preferences: SharedPreferences = Proxy.newProxyInstance(
      SharedPreferences::class.java.classLoader,
      arrayOf(SharedPreferences::class.java),
    ) { proxy, method, args ->
      when (method.name) {
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        "toString" -> "Wave3PreferencesTest"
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
          "putString" -> { pending[args!![0] as String] = args[1] as String?; editor }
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
