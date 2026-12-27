package os.kei.hyper.home.data

import android.content.SharedPreferences
import io.github.libxposed.service.XposedService
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@androidx.compose.runtime.Immutable
internal enum class PadDockPillPadding(val wireValue: Int) {
  STANDARD(0),
  COMPACT(1),
  SPACIOUS(2),
  SYSTEM(3);

  companion object {
    fun fromWire(value: Int): PadDockPillPadding = entries.firstOrNull { it.wireValue == value } ?: STANDARD
  }
}

@androidx.compose.runtime.Immutable
internal enum class PadDockMarginBottom(val wireValue: Int, val offsetDp: Int) {
  SYSTEM(0, 0),
  LOWER_8(1, -8),
  LOWER_4(2, -4),
  RAISE_4(3, 4),
  RAISE_8(4, 8),
  RAISE_12(5, 12),
  RAISE_16(6, 16),
  RAISE_20(7, 20);

  companion object {
    fun fromWire(value: Int): PadDockMarginBottom = entries.firstOrNull { it.wireValue == value } ?: SYSTEM
  }
}

@androidx.compose.runtime.Immutable
internal data class PadDockChoice(
  val enabled: Boolean = false,
  val recentCount: Int = PadDockOptions.DEFAULT_RECENT_COUNT,
  val compactSpacing: Boolean = true,
  val showSearchIcon: Boolean = false,
  val showXiaoaiIcon: Boolean = false,
  val pillPadding: PadDockPillPadding = PadDockPillPadding.STANDARD,
  val floatingDock: Boolean = false,
  val marginBottom: PadDockMarginBottom = PadDockMarginBottom.SYSTEM,
  val emptyRecentFallback: Boolean = false,
  val floatingTriggerPortraitMask: Int = PadDockOptions.FULL_TRIGGER_MASK,
  val floatingTriggerLandscapeMask: Int = PadDockOptions.FULL_TRIGGER_MASK,
) {
  init {
    require(floatingTriggerPortraitMask in 0..PadDockOptions.FULL_TRIGGER_MASK)
    require(floatingTriggerLandscapeMask in 0..PadDockOptions.FULL_TRIGGER_MASK)
    require(recentCount in 0..PadDockOptions.MAX_RECENT_COUNT)
  }

  val triggerZoneWire: Int get() = PadDockOptions.encodeTriggerZone(this)
  val hasCustomTriggerZone: Boolean get() = triggerZoneWire != 0
  val options: Int get() = PadDockOptions.encode(this)
}

/**
 * Packed command 19 / Binder bootstrap word:
 * bit0=enabled, bits1..2 + bits12..13=recentCount(0..10), bit3=compactSpacing,
 * bit4=search, bit5=xiaoai, bits6..7=pillPadding(0=standard,1=compact,2=spacious,3=system),
 * bit8=floatingDock (boot-latched in-app Floating Dock, active only when bit0 is also set),
 * bits9..11=marginBottom(0=system,1=-8dp,2=-4dp,3=+4dp,4=+8dp,5=+12dp,6=+16dp,7=+20dp),
 * bit14=emptyRecentFallback (live Phone fallback to full-width default Dock column spacing when no recent apps).
 */
internal object PadDockOptions {
  const val TRIGGER_SEGMENT_COUNT = 10
  const val FULL_TRIGGER_MASK = 0x3ff
  const val MAX_TRIGGER_WIRE = 0xfffff
  const val TRIGGER_PRESET_FULL = 0x3ff
  const val TRIGGER_PRESET_SIDES = 0x387
  const val TRIGGER_PRESET_CORNERS = 0x303
  const val TRIGGER_PRESET_LEFT = 0x007
  const val TRIGGER_PRESET_RIGHT = 0x380
  const val TRIGGER_PRESET_OFF = 0x000
  const val FLOATING_BIT = 1 shl 8
  const val MAX_RECENT_COUNT = 10
  const val DEFAULT_RECENT_COUNT = 3
  const val RECENT_HIGH_MASK = 0x3 shl 12
  const val EMPTY_FALLBACK_BIT = 1 shl 14
  private const val MAX_MASK = 0x7fff

  fun isValidTriggerMask(mask: Int): Boolean = (mask and FULL_TRIGGER_MASK.inv()) == 0
  fun isValidTriggerZone(wire: Int): Boolean = (wire and MAX_TRIGGER_WIRE.inv()) == 0

  // Command 19 background and bootstrap v4 carry blocked segments so zero keeps the full edge.
  fun encodeTriggerZone(portraitMask: Int, landscapeMask: Int): Int =
    ((portraitMask xor FULL_TRIGGER_MASK) and FULL_TRIGGER_MASK) or
      (((landscapeMask xor FULL_TRIGGER_MASK) and FULL_TRIGGER_MASK) shl TRIGGER_SEGMENT_COUNT)

  fun encodeTriggerZone(choice: PadDockChoice): Int =
    encodeTriggerZone(choice.floatingTriggerPortraitMask, choice.floatingTriggerLandscapeMask)

  fun decodeTriggerPortraitMask(wire: Int): Int = wire.inv() and FULL_TRIGGER_MASK
  fun decodeTriggerLandscapeMask(wire: Int): Int = (wire.inv() ushr TRIGGER_SEGMENT_COUNT) and FULL_TRIGGER_MASK

  fun effectiveTriggerZone(choice: PadDockChoice, isTabletDevice: Boolean = false): Int =
    if (!choice.enabled || !choice.floatingDock || isTabletDevice) 0 else encodeTriggerZone(choice)

  fun encode(choice: PadDockChoice): Int =
    (if (choice.enabled) 1 else 0) or
      ((choice.recentCount and 3) shl 1) or
      (((choice.recentCount ushr 2) and 3) shl 12) or
      (if (choice.compactSpacing) 8 else 0) or
      (if (choice.showSearchIcon) 16 else 0) or
      (if (choice.showXiaoaiIcon) 32 else 0) or
      (choice.pillPadding.wireValue shl 6) or
      (if (choice.floatingDock) FLOATING_BIT else 0) or
      (choice.marginBottom.wireValue shl 9) or
      (if (choice.emptyRecentFallback) EMPTY_FALLBACK_BIT else 0)

  fun recentCount(options: Int): Int =
    ((options ushr 1) and 3) or (((options ushr 12) and 3) shl 2)

  fun isValid(options: Int): Boolean =
    (options and MAX_MASK.inv()) == 0 && recentCount(options) <= MAX_RECENT_COUNT

  fun forTablet(choice: PadDockChoice): Int = encode(PadDockChoice(recentCount = choice.recentCount))

  fun stripEmptyFallback(options: Int): Int = options and EMPTY_FALLBACK_BIT.inv()

  fun clampLegacyRecent(options: Int): Int =
    if (recentCount(options) > DEFAULT_RECENT_COUNT) {
      (options and RECENT_HIGH_MASK.inv()) or (DEFAULT_RECENT_COUNT shl 1)
    } else options

  fun clampLegacy12Bit(options: Int): Int = clampLegacyRecent(stripEmptyFallback(options))

  fun decode(options: Int): PadDockChoice? {
    if (!isValid(options)) return null
    return PadDockChoice(
      enabled = (options and 1) != 0,
      recentCount = recentCount(options),
      compactSpacing = (options and 8) != 0,
      showSearchIcon = (options and 16) != 0,
      showXiaoaiIcon = (options and 32) != 0,
      pillPadding = PadDockPillPadding.fromWire((options ushr 6) and 3),
      floatingDock = (options and FLOATING_BIT) != 0,
      marginBottom = PadDockMarginBottom.fromWire((options ushr 9) and 7),
      emptyRecentFallback = (options and EMPTY_FALLBACK_BIT) != 0,
    )
  }
}

internal object PadDockPreferences {
  const val GROUP = ThemeEffectsPreferences.GROUP
  const val KEY = "pad_dock_enabled"
  const val RECENT_COUNT_KEY = "pad_dock_recent_count"
  const val COMPACT_SPACING_KEY = "pad_dock_compact_spacing"
  const val SHOW_SEARCH_KEY = "pad_dock_show_search"
  const val SHOW_XIAOAI_KEY = "pad_dock_show_xiaoai"
  const val PILL_PADDING_KEY = "pad_dock_pill_padding"
  const val FLOATING_DOCK_KEY = "pad_dock_floating_dock"
  const val MARGIN_BOTTOM_KEY = "pad_dock_margin_bottom"
  const val FLOATING_TRIGGER_PORTRAIT_KEY = "pad_dock_floating_trigger_portrait"
  const val FLOATING_TRIGGER_LANDSCAPE_KEY = "pad_dock_floating_trigger_landscape"
  const val EMPTY_FALLBACK_KEY = "pad_dock_empty_fallback"

  fun isPreferenceKey(key: String?): Boolean = when (key) {
    null, KEY, RECENT_COUNT_KEY, COMPACT_SPACING_KEY, SHOW_SEARCH_KEY, SHOW_XIAOAI_KEY,
    PILL_PADDING_KEY, FLOATING_DOCK_KEY, MARGIN_BOTTOM_KEY, EMPTY_FALLBACK_KEY,
    FLOATING_TRIGGER_PORTRAIT_KEY, FLOATING_TRIGGER_LANDSCAPE_KEY -> true
    else -> false
  }

  private val mutex = Mutex()
  private val unconfirmed = WeakHashMap<SharedPreferences, Boolean>()

  fun readChoice(preferences: SharedPreferences?): PadDockChoice {
    val values = preferences?.all.orEmpty()
    fun triggerMask(key: String) =
      (values[key] as? Int)?.takeIf(PadDockOptions::isValidTriggerMask) ?: PadDockOptions.FULL_TRIGGER_MASK
    val rawPadding = (values[PILL_PADDING_KEY] as? Int)?.takeIf { it in 0..3 } ?: PadDockPillPadding.STANDARD.wireValue
    val rawMargin = (values[MARGIN_BOTTOM_KEY] as? Int)?.takeIf { it in 0..7 } ?: PadDockMarginBottom.SYSTEM.wireValue
    return PadDockChoice(
      enabled = values[KEY] as? Boolean ?: false,
      recentCount = (values[RECENT_COUNT_KEY] as? Int)
        ?.takeIf { it in 0..PadDockOptions.MAX_RECENT_COUNT } ?: PadDockOptions.DEFAULT_RECENT_COUNT,
      compactSpacing = values[COMPACT_SPACING_KEY] as? Boolean ?: true,
      showSearchIcon = values[SHOW_SEARCH_KEY] as? Boolean ?: false,
      showXiaoaiIcon = values[SHOW_XIAOAI_KEY] as? Boolean ?: false,
      pillPadding = PadDockPillPadding.fromWire(rawPadding),
      floatingDock = values[FLOATING_DOCK_KEY] as? Boolean ?: false,
      marginBottom = PadDockMarginBottom.fromWire(rawMargin),
      floatingTriggerPortraitMask = triggerMask(FLOATING_TRIGGER_PORTRAIT_KEY),
      floatingTriggerLandscapeMask = triggerMask(FLOATING_TRIGGER_LANDSCAPE_KEY),
      emptyRecentFallback = values[EMPTY_FALLBACK_KEY] as? Boolean ?: false,
    )
  }

  suspend fun read(service: XposedService): PadDockChoice = withContext(Dispatchers.IO) { readConfirmed(remote(service)) }

  internal suspend fun readConfirmed(preferences: SharedPreferences): PadDockChoice = withContext(Dispatchers.IO) {
    mutex.withLock {
      check(!unconfirmed.containsKey(preferences)) { "Remote save is unconfirmed" }
      readChoice(preferences)
    }
  }

  suspend fun save(service: XposedService, choice: PadDockChoice) = withContext(Dispatchers.IO) { save(remote(service), choice) }

  internal suspend fun save(preferences: SharedPreferences, choice: PadDockChoice) = withContext(Dispatchers.IO) {
    mutex.withLock {
      unconfirmed[preferences] = true
      check(
        preferences.edit()
          .putBoolean(KEY, choice.enabled)
          .putInt(RECENT_COUNT_KEY, choice.recentCount)
          .putBoolean(COMPACT_SPACING_KEY, choice.compactSpacing)
          .putBoolean(SHOW_SEARCH_KEY, choice.showSearchIcon)
          .putBoolean(SHOW_XIAOAI_KEY, choice.showXiaoaiIcon)
          .putInt(PILL_PADDING_KEY, choice.pillPadding.wireValue)
          .putBoolean(FLOATING_DOCK_KEY, choice.floatingDock)
          .putInt(MARGIN_BOTTOM_KEY, choice.marginBottom.wireValue)
          .putBoolean(EMPTY_FALLBACK_KEY, choice.emptyRecentFallback)
          .putInt(FLOATING_TRIGGER_PORTRAIT_KEY, choice.floatingTriggerPortraitMask)
          .putInt(FLOATING_TRIGGER_LANDSCAPE_KEY, choice.floatingTriggerLandscapeMask)
          .commit(),
      ) { "Remote save is unconfirmed" }
      unconfirmed.remove(preferences)
      Unit
    }
  }

  private fun remote(service: XposedService): SharedPreferences {
    if (service.apiVersion < 102 || service.frameworkProperties and XposedService.PROP_CAP_REMOTE == 0L)
      throw UnsupportedOperationException("Framework remote preferences unavailable")
    return service.getRemotePreferences(GROUP)
  }
}
