package os.kei.hyper.home.data

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DockGlassPreferencesTest {
  @Test fun newAndLegacyPreferencesDefaultToPadAlignedWithoutEnablingDock() = runBlocking {
    val remote = Preferences()
    assertEquals("theme_effects", DockGlassPreferences.GROUP)
    assertEquals(DockGlassCornerStyle.PAD, DockGlassChoice().cornerStyle)
    assertEquals(15, DockGlassChoice().verticalPaddingDp)
    assertEquals(DockGlassChoice(), DockGlassPreferences.readChoice(null))
    assertEquals(DockGlassChoice(), DockGlassPreferences.readConfirmed(remote.preferences))
    remote.values[DockGlassPreferences.KEY] = true
    assertEquals(DockGlassChoice(true), DockGlassPreferences.readConfirmed(remote.preferences))
    assertEquals(0, remote.commits)
  }

  @Test fun allStylesRoundTripAndOffOnPreservesGeometry() = runBlocking {
    val remote = Preferences()
    for (style in DockGlassCornerStyle.entries) {
      for (enabled in listOf(true, false, true)) {
        val choice = DockGlassChoice(enabled, style, verticalPaddingDp = 32, verticalOffsetDp = -48,
          customRadiusDp = 64, horizontalPaddingDeltaDp = 12)
        DockGlassPreferences.save(remote.preferences, choice)
        assertEquals(enabled, remote.values[DockGlassPreferences.KEY])
        assertEquals(style.nativeValue, remote.values[DockGlassPreferences.CORNER_STYLE_KEY])
        assertEquals(choice, DockGlassPreferences.readConfirmed(remote.preferences))
        val reopened = Preferences().also { it.values.putAll(remote.values) }
        assertEquals(choice, DockGlassPreferences.readConfirmed(reopened.preferences))
      }
    }
    assertEquals(DockGlassCornerStyle.entries.size * 3, remote.commits)
  }

  @Test fun invalidStoredStylesFallBackToPadAndAbiValuesRemainStable() {
    assertEquals(0, DockGlassCornerStyle.ROUNDED.nativeValue)
    assertEquals(1, DockGlassCornerStyle.RECENTS.nativeValue)
    assertEquals(2, DockGlassCornerStyle.PAD.nativeValue)
    val remote = Preferences()
    assertEquals(listOf(0, 1, 2, 3, 4), DockGlassCornerStyle.entries.map { it.nativeValue })
    for (invalid in listOf(-1, 5, Int.MAX_VALUE)) {
      remote.values[DockGlassPreferences.CORNER_STYLE_KEY] = invalid
      assertEquals(DockGlassCornerStyle.PAD, DockGlassPreferences.readChoice(remote.preferences).cornerStyle)
    }
  }

  @Test fun failedCommitRequiresRetryOfTheWholeChoiceEvenIfRemoteCacheAlreadyChanged() {
    val remote = Preferences()
    val initial = DockGlassChoice(true)
    val pending = DockGlassChoice(true, DockGlassCornerStyle.ROUNDED, 0, 96, 64)
    runBlocking { DockGlassPreferences.save(remote.preferences, initial) }
    remote.commitSucceeds = false
    assertThrows(IllegalStateException::class.java) {
      runBlocking { DockGlassPreferences.save(remote.preferences, pending) }
    }
    assertEquals(0, remote.values[DockGlassPreferences.CORNER_STYLE_KEY])
    assertThrows(IllegalStateException::class.java) {
      runBlocking { DockGlassPreferences.readConfirmed(remote.preferences) }
    }
    remote.commitSucceeds = true
    assertThrows(IllegalStateException::class.java) {
      runBlocking { DockGlassPreferences.readConfirmed(remote.preferences) }
    }
    runBlocking {
      DockGlassPreferences.save(remote.preferences, pending)
      assertEquals(pending, DockGlassPreferences.readConfirmed(remote.preferences))
    }
    assertEquals(3, remote.commits)
  }

  @Test fun invalidGeometryFallsBackAndEveryGeometryKeyTriggersTheListener() {
    val remote = Preferences()
    for (value in listOf(-100, 100, "18")) {
      remote.values[DockGlassPreferences.VERTICAL_PADDING_KEY] = value
      remote.values[DockGlassPreferences.VERTICAL_OFFSET_KEY] = value
      remote.values[DockGlassPreferences.CUSTOM_RADIUS_KEY] = value
      remote.values[DockGlassPreferences.HORIZONTAL_PADDING_KEY] = value
      assertEquals(DockGlassChoice(), DockGlassPreferences.readChoice(remote.preferences))
    }
    for (key in listOf(null, DockGlassPreferences.KEY, DockGlassPreferences.CORNER_STYLE_KEY,
      DockGlassPreferences.VERTICAL_PADDING_KEY, DockGlassPreferences.VERTICAL_OFFSET_KEY,
      DockGlassPreferences.CUSTOM_RADIUS_KEY, DockGlassPreferences.HORIZONTAL_PADDING_KEY)) {
      org.junit.Assert.assertTrue(DockGlassPreferences.isPreferenceKey(key))
    }
    org.junit.Assert.assertFalse(DockGlassPreferences.isPreferenceKey("launcher_glass_style"))
  }

  @Test fun readUsesOneSnapshotForAllFields() {
    val remote = Preferences()
    remote.values.putAll(mapOf(DockGlassPreferences.KEY to true,
      DockGlassPreferences.CORNER_STYLE_KEY to 4,
      DockGlassPreferences.VERTICAL_PADDING_KEY to 0,
      DockGlassPreferences.VERTICAL_OFFSET_KEY to -48,
      DockGlassPreferences.CUSTOM_RADIUS_KEY to 64,
      DockGlassPreferences.HORIZONTAL_PADDING_KEY to -16))
    assertEquals(DockGlassChoice(true, DockGlassCornerStyle.CUSTOM, 0, -48, 64, -16),
      DockGlassPreferences.readChoice(remote.preferences))
    assertEquals(1, remote.snapshots)
  }

  private class Preferences(var commitSucceeds: Boolean = true) {
    val values = mutableMapOf<String, Any>()
    var commits = 0
    var snapshots = 0
    val preferences: SharedPreferences

    init {
      preferences = Proxy.newProxyInstance(
        SharedPreferences::class.java.classLoader,
        arrayOf(SharedPreferences::class.java),
      ) { proxy, method, args ->
        when (method.name) {
          "hashCode" -> System.identityHashCode(proxy)
          "equals" -> proxy === args?.firstOrNull()
          "toString" -> "DockGlassPreferencesTest"
          "getAll" -> { snapshots++; values.toMap() }
          "contains" -> values.containsKey(args!![0] as String)
          "getInt" -> values[args!![0] as String] as? Int ?: args[1] as Int
          "getBoolean" -> {
            val callArgs = args ?: error("Missing getBoolean arguments")
            values[callArgs[0] as String] as? Boolean ?: callArgs[1] as Boolean
          }
          "edit" -> editor()
          else -> error("Unexpected preference call: ${method.name}")
        }
      } as SharedPreferences
    }

    private fun editor(): SharedPreferences.Editor {
      val pending = mutableMapOf<String, Any?>()
      return Proxy.newProxyInstance(
        SharedPreferences.Editor::class.java.classLoader,
        arrayOf(SharedPreferences.Editor::class.java),
      ) { editor, method, args ->
        when (method.name) {
          "putInt" -> {
            val callArgs = args ?: error("Missing putInt arguments")
            pending[callArgs[0] as String] = callArgs[1] as Int
            editor
          }
          "putBoolean" -> {
            val callArgs = args ?: error("Missing putBoolean arguments")
            pending[callArgs[0] as String] = callArgs[1] as Boolean
            editor
          }
          "commit" -> {
            commits += 1
            pending.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            commitSucceeds
          }
          else -> error("Unexpected editor call: ${method.name}")
        }
      } as SharedPreferences.Editor
    }
  }

  @Test fun legacyWordsRemainCompatibleAndPadDefaultsEncodeExplicitPadding() {
    val legacyRounded = DockGlassChoice(
      cornerStyle = DockGlassCornerStyle.ROUNDED,
      verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
    val legacyRecents = DockGlassChoice(
      cornerStyle = DockGlassCornerStyle.RECENTS,
      verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
    )
    assertEquals(0, legacyRounded.options)
    assertEquals(1, legacyRecents.options)
    assertEquals(2 or (16 shl 3), DockGlassChoice().options)
    for (style in DockGlassCornerStyle.entries.filter { it != DockGlassCornerStyle.CUSTOM }) {
      assertEquals(DockGlassChoice(cornerStyle = style).options,
        DockGlassChoice(cornerStyle = style, customRadiusDp = 64).options)
    }
    assertEquals(legacyRecents, DockGlassOptions.decode(1))
    assertEquals(legacyRounded, DockGlassOptions.decode(0))
    assertEquals(DockGlassChoice(), DockGlassOptions.decode(DockGlassChoice().options))
  }

  @Test fun everyStyleAndEveryValidPaddingOffsetAndCustomRadiusRoundTrips() {
    // Sweep each entire bounded field, including signed byte boundaries, with distinct companions.
    for (style in DockGlassCornerStyle.entries) {
      val choices = (0..32).map { DockGlassChoice(false, style, it, -48, 64) } +
        (-48..96).map { DockGlassChoice(false, style, 32, it, 0) } +
        (0..64).map { DockGlassChoice(false, style, 0, 96, it) } +
        (-16..24).map { DockGlassChoice(false, style, 32, -48, 64, it) }
      for (choice in choices) {
        val decoded = DockGlassOptions.decode(choice.options)!!
        assertEquals(choice.copy(customRadiusDp = if (style == DockGlassCornerStyle.CUSTOM) choice.customRadiusDp else 24), decoded)
        assertEquals(choice.options, decoded.options)
        assertEquals(style, DockGlassCornerStyle.from(choice.options))
      }
    }
    val custom = DockGlassChoice(false, DockGlassCornerStyle.CUSTOM, 32, -48, 64)
    assertEquals(4 or (33 shl 3) or (64 shl 9) or (208 shl 16), custom.options)
    assertEquals(18, DockGlassOptions.decode(1 or (19 shl 3))!!.verticalPaddingDp)
  }

  @Test fun rejectsEveryReservedFieldValueAndHighBits() {
    val invalid = (5..7).toList() + (34..63).map { 1 or (it shl 3) } +
      (65..127).map { 4 or (it shl 9) } +
      (0..3).flatMap { style -> (1..64).map { style or (it shl 9) } } +
      ((-128..-49) + (97..127)).map { 1 or ((it and 255) shl 16) } +
      ((-32..-17) + (25..31)).map { 1 or ((it and 63) shl 24) } +
      (30..31).map { 1 or (1 shl it) } + listOf(-1)
    for (options in invalid) {
      assertFalse("accepted $options", DockGlassOptions.isValid(options))
      assertNull(DockGlassOptions.decode(options))
    }
  }
}
