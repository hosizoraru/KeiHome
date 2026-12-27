package os.kei.hyper.home.data

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PadLauncherPreferencesTest {
  @Test fun padDockDefaultsAndWireEncodingRoundTripEveryValidCombination() {
    assertEquals(PadDockChoice(), PadDockPreferences.readChoice(null))
    assertEquals(0 or (3 shl 1) or 8, PadDockChoice().options)
    for (opts in 0..0x7fff) {
      val count = ((opts ushr 1) and 3) or ((opts ushr 10) and 12)
      if (count > 10) {
        assertFalse(PadDockOptions.isValid(opts))
        assertNull(PadDockOptions.decode(opts))
        continue
      }
      assertTrue(PadDockOptions.isValid(opts))
      val decoded = requireNotNull(PadDockOptions.decode(opts))
      assertEquals(opts, decoded.options)
      assertEquals(count, decoded.recentCount)
      assertEquals((opts and PadDockOptions.EMPTY_FALLBACK_BIT) != 0, decoded.emptyRecentFallback)
      assertEquals(PadDockChoice(recentCount = count).options, PadDockOptions.forTablet(decoded))
      assertEquals(decoded.copy(emptyRecentFallback = false).options, PadDockOptions.stripEmptyFallback(opts))
      assertEquals(decoded.copy(recentCount = count.coerceAtMost(3)).options, PadDockOptions.clampLegacyRecent(opts))
      assertEquals(
        decoded.copy(recentCount = count.coerceAtMost(3), emptyRecentFallback = false).options,
        PadDockOptions.clampLegacy12Bit(opts),
      )
    }
    for (invalid in listOf(-1, 0x8000, 0x10000, Int.MIN_VALUE, Int.MAX_VALUE)) {
      assertFalse(PadDockOptions.isValid(invalid))
      assertNull(PadDockOptions.decode(invalid))
    }
  }

  @Test fun floatingZonesKeepIndependentAllowedMasksAndDefaultToZeroOnWire() {
    for (portrait in 0..0x3ff) {
      val landscape = portrait xor 0x387
      val wire = PadDockOptions.encodeTriggerZone(portrait, landscape)
      assertEquals(portrait, PadDockOptions.decodeTriggerPortraitMask(wire))
      assertEquals(landscape, PadDockOptions.decodeTriggerLandscapeMask(wire))
    }
    assertEquals(0, PadDockChoice().triggerZoneWire)
    val off = PadDockChoice(enabled = true, floatingDock = true, floatingTriggerPortraitMask = 0)
    assertEquals(0x3ff, PadDockOptions.effectiveTriggerZone(off))
    assertEquals(0, PadDockOptions.effectiveTriggerZone(off, true))
    assertEquals(0, PadDockOptions.effectiveTriggerZone(off.copy(enabled = false)))
    assertEquals(0, PadDockOptions.effectiveTriggerZone(off.copy(floatingDock = false)))
    assertThrows(IllegalArgumentException::class.java) { off.copy(floatingTriggerLandscapeMask = -1) }
    assertThrows(IllegalArgumentException::class.java) { off.copy(floatingTriggerPortraitMask = 1024) }
  }

  @Test fun padDockSaveReadAndFailureGuardWorkConsistently() = runTest {
    val remote = FakeSharedPreferences()
    assertEquals("theme_effects", PadDockPreferences.GROUP)
    assertEquals(PadDockChoice(), PadDockPreferences.readConfirmed(remote.preferences))
    val custom = PadDockChoice(
      enabled = true,
      recentCount = 10,
      compactSpacing = false,
      showSearchIcon = true,
      showXiaoaiIcon = true,
      pillPadding = PadDockPillPadding.SPACIOUS,
      floatingDock = true,
      marginBottom = PadDockMarginBottom.RAISE_12,
      emptyRecentFallback = true,
      floatingTriggerPortraitMask = 0x303,
      floatingTriggerLandscapeMask = 0x387,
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

  @Test fun padDockInvalidStoredValuesFallBackSafelyAndKeysTriggerListener() {
    val remote = FakeSharedPreferences()
    remote.values[PadDockPreferences.FLOATING_TRIGGER_PORTRAIT_KEY] = -1
    remote.values[PadDockPreferences.FLOATING_TRIGGER_LANDSCAPE_KEY] = 1024
    assertTrue(PadDockPreferences.isPreferenceKey(PadDockPreferences.FLOATING_TRIGGER_PORTRAIT_KEY))
    assertTrue(PadDockPreferences.isPreferenceKey(PadDockPreferences.FLOATING_TRIGGER_LANDSCAPE_KEY))
    remote.values[PadDockPreferences.RECENT_COUNT_KEY] = 99
    remote.values[PadDockPreferences.PILL_PADDING_KEY] = 99
    remote.values[PadDockPreferences.MARGIN_BOTTOM_KEY] = 99
    remote.values[PadDockPreferences.KEY] = "yes"
    remote.values[PadDockPreferences.EMPTY_FALLBACK_KEY] = "yes"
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
      PadDockPreferences.EMPTY_FALLBACK_KEY,
    )) {
      assertTrue(PadDockPreferences.isPreferenceKey(key))
    }
    assertFalse(PadDockPreferences.isPreferenceKey(DockGlassPreferences.KEY))
  }

  @Test fun padRecentsDefaultsAndWireValidation() {
    val defaultChoice = PadRecentsPreferences.readChoice(null)
    assertFalse(defaultChoice.enabled)
    assertEquals(0, defaultChoice.options)
    assertEquals(1, PadRecentsChoice(enabled = true).options)
    assertTrue(PadRecentsOptions.isValid(0))
    assertTrue(PadRecentsOptions.isValid(1))
    assertFalse(PadRecentsOptions.isValid(2))
    assertFalse(PadRecentsOptions.isValid(-1))
    assertTrue(PadRecentsPreferences.isPreferenceKey(null))
    assertTrue(PadRecentsPreferences.isPreferenceKey(PadRecentsPreferences.KEY))
    assertFalse(PadRecentsPreferences.isPreferenceKey(PadDockPreferences.KEY))
  }

  @Test fun padRecentsSaveAndReadConfirmedRoundTrip() = runTest {
    val remote = FakeSharedPreferences()
    assertEquals(PadRecentsChoice(enabled = false), PadRecentsPreferences.readConfirmed(remote.preferences))
    PadRecentsPreferences.save(remote.preferences, PadRecentsChoice(enabled = true))
    assertEquals(PadRecentsChoice(enabled = true), PadRecentsPreferences.readConfirmed(remote.preferences))
    PadRecentsPreferences.save(remote.preferences, PadRecentsChoice(enabled = false))
    assertEquals(PadRecentsChoice(enabled = false), PadRecentsPreferences.readConfirmed(remote.preferences))
  }
}
