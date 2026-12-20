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

class PadDockPreferencesTest {
  @Test fun defaultsAndWireEncodingRoundTripEveryValidCombination() {
    assertEquals(PadDockChoice(), PadDockPreferences.readChoice(null))
    assertEquals(0 or (3 shl 1) or 8, PadDockChoice().options)
    for (opts in 0..4095) {
      assertTrue(PadDockOptions.isValid(opts))
      val decoded = requireNotNull(PadDockOptions.decode(opts))
      assertEquals(opts, decoded.options)
    }
    for (invalid in listOf(-1, 4096, 8192, 0x10000, Int.MIN_VALUE, Int.MAX_VALUE)) {
      assertFalse(PadDockOptions.isValid(invalid))
      assertNull(PadDockOptions.decode(invalid))
    }
  }

  @Test fun saveReadAndFailureGuardWorkConsistently() = runBlocking {
    val remote = Preferences()
    assertEquals("theme_effects", PadDockPreferences.GROUP)
    assertEquals(PadDockChoice(), PadDockPreferences.readConfirmed(remote.preferences))
    val custom = PadDockChoice(
      enabled = true,
      recentCount = 2,
      compactSpacing = false,
      showSearchIcon = true,
      showXiaoaiIcon = true,
      pillPadding = PadDockPillPadding.SPACIOUS,
      floatingDock = true,
      marginBottom = PadDockMarginBottom.RAISE_12,
    )
    PadDockPreferences.save(remote.preferences, custom)
    assertEquals(custom, PadDockPreferences.readConfirmed(remote.preferences))
    assertEquals(1, remote.commits)

    remote.commitSucceeds = false
    assertThrows(IllegalStateException::class.java) {
      runBlocking { PadDockPreferences.save(remote.preferences, PadDockChoice()) }
    }
    assertThrows(IllegalStateException::class.java) {
      runBlocking { PadDockPreferences.readConfirmed(remote.preferences) }
    }
    remote.commitSucceeds = true
    PadDockPreferences.save(remote.preferences, PadDockChoice())
    assertEquals(PadDockChoice(), PadDockPreferences.readConfirmed(remote.preferences))
  }

  @Test fun invalidStoredValuesFallBackSafelyAndKeysTriggerListener() {
    val remote = Preferences()
    remote.values[PadDockPreferences.RECENT_COUNT_KEY] = 99
    remote.values[PadDockPreferences.PILL_PADDING_KEY] = 99
    remote.values[PadDockPreferences.MARGIN_BOTTOM_KEY] = 99
    remote.values[PadDockPreferences.KEY] = "yes"
    assertEquals(PadDockChoice(), PadDockPreferences.readChoice(remote.preferences))
    for (key in listOf(
      null,
      PadDockPreferences.KEY,
      PadDockPreferences.RECENT_COUNT_KEY,
      PadDockPreferences.COMPACT_SPACING_KEY,
      PadDockPreferences.SHOW_SEARCH_KEY,
      PadDockPreferences.SHOW_XIAOAI_KEY,
      PadDockPreferences.PILL_PADDING_KEY,
      PadDockPreferences.FLOATING_DOCK_KEY,
      PadDockPreferences.MARGIN_BOTTOM_KEY,
    )) {
      assertTrue(PadDockPreferences.isPreferenceKey(key))
    }
    assertFalse(PadDockPreferences.isPreferenceKey(DockGlassPreferences.KEY))
  }

  private class Preferences(var commitSucceeds: Boolean = true) {
    val values = mutableMapOf<String, Any>()
    var commits = 0
    val preferences: SharedPreferences = Proxy.newProxyInstance(
      SharedPreferences::class.java.classLoader,
      arrayOf(SharedPreferences::class.java),
    ) { proxy, method, args ->
      when (method.name) {
        "hashCode" -> System.identityHashCode(proxy)
        "equals" -> proxy === args?.firstOrNull()
        "toString" -> "PadDockPreferencesTest"
        "getAll" -> values.toMap()
        "edit" -> editor()
        else -> error("Unexpected preference call: ${method.name}")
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
            commits += 1
            pending.forEach { (k, v) -> if (v == null) values.remove(k) else values[k] = v }
            commitSucceeds
          }
          else -> error("Unexpected editor call: ${method.name}")
        }
      } as SharedPreferences.Editor
    }
  }
}
