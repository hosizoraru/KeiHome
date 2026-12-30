package os.kei.hyper.home.data

import android.content.Context
import android.content.SharedPreferences
import com.tencent.mmkv.MMKV
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import os.kei.hyper.home.iconpack.ExtraIcon
import os.kei.hyper.home.iconpack.ExtraIcons

internal enum class AppAppearance { SYSTEM, LIGHT, DARK }
internal enum class AppDarkStyle { ENHANCED, MEDIUM, GENTLE }
internal enum class AppColorMode { DEFAULT, MONET, FOLLOW_ICONS }
internal enum class AppPagerGesture { NATIVE, CROSS_AXIS }
internal enum class AppTopBarBlur { OFF, GAUSSIAN, PROGRESSIVE }
internal enum class AppNavigationBarStyle { IOS_LIKE, OS4_GLASS }
internal enum class IconMaskMode { AUTO, HYPER_OS4, CUSTOM, OFF }
internal const val DEFAULT_APP_SCALE_PERCENT = 100
internal val APP_SCALE_RANGE = 80..110
internal enum class ColorOsStyle(val key: String) {
  CLASSIC("classic"), DAYLIGHT("daylight"), NIGHT_SHADOW("nightshadow"),
  MATERIAL("material"), PEBBLE("pebble"), INSPIRATION("inspiration");
  val usesMonet: Boolean get() = this == INSPIRATION
  val artworkKey: String get() = if (usesMonet) "classic" else key
  fun builtinKey(artPlus: Boolean): String = "coloros-$artworkKey-art-${if (usesMonet || artPlus) "on" else "off"}"
  fun importSourceId(assetId: String, appearance: IconPackAppearance): String =
    "coloros:$key:${appearance.name}:$assetId"
}

internal enum class DarkIconDimmingScope {
  /** Dim only icons without dedicated dark artwork (light-only pack icons + uncovered installed apps). */
  UNADAPTED_ONLY,
  /** Dim all eligible icons in dark mode, including icons that already provide dark artwork. */
  ALL,
}

internal enum class DarkIconDimmingStyle { DIMMING, ADAPTIVE }

internal data class DarkIconDimmingConfig(
  val enabled: Boolean = false,
  val scope: DarkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
  val style: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
) {
  val isAdaptive: Boolean get() = enabled && style == DarkIconDimmingStyle.ADAPTIVE
  val effectiveScope: DarkIconDimmingScope
    get() = if (style == DarkIconDimmingStyle.ADAPTIVE) DarkIconDimmingScope.UNADAPTED_ONLY else scope

  fun shouldDim(hasDedicatedDarkArtwork: Boolean): Boolean =
    enabled && (effectiveScope == DarkIconDimmingScope.ALL || !hasDedicatedDarkArtwork)

  companion object {
    val OFF = DarkIconDimmingConfig(enabled = false)
  }
}

internal enum class IconPackAppearance {
  SYSTEM, LIGHT, DARK, DIM_AT_NIGHT;

  fun normalized(): IconPackAppearance = if (this == DIM_AT_NIGHT) LIGHT else this

  fun sourceDarkMode(systemDarkMode: Boolean): Boolean = when (this) {
    SYSTEM -> systemDarkMode
    LIGHT, DIM_AT_NIGHT -> false
    DARK -> true
  }

  fun tintColor(argb: Int, systemDarkMode: Boolean): Int {
    if (this != DIM_AT_NIGHT || !systemDarkMode) return argb
    fun channel(shift: Int) = (((argb ushr shift and 255) * 214 + 127) / 255) shl shift
    return (argb and -0x1000000) or channel(16) or channel(8) or channel(0)
  }

  companion object {
    const val DIM_COLOR_MULTIPLY = 0x00d6d6d6
    val selectableEntries: List<IconPackAppearance> = listOf(SYSTEM, LIGHT, DARK)
  }
}

internal data class AppPreferencesState(
  val appearance: AppAppearance = AppAppearance.SYSTEM,
  val darkStyle: AppDarkStyle = AppDarkStyle.ENHANCED,
  val colorMode: AppColorMode = AppColorMode.FOLLOW_ICONS,
  val pageUserScroll: Boolean = true,
  val pagerGesture: AppPagerGesture = AppPagerGesture.CROSS_AXIS,
  val topBarBlur: AppTopBarBlur = AppTopBarBlur.PROGRESSIVE,
  val squircleShapes: Boolean = true,
  val appScalePercent: Int = DEFAULT_APP_SCALE_PERCENT,
  val scrollEndHaptic: Boolean = true,
  val autoApplyIconPack: Boolean = true,
  val manualThemeFallback: Boolean = false,
  val openCurrentIconPack: Boolean = true,
  val installedIconsOnly: Boolean = false,
  val preservedIconPackages: Set<String> = emptySet(),
  val extraIconPackages: Set<String> = emptySet(),
  val extraIconStyle: os.kei.hyper.home.iconpack.ExtraIconStyle =
    os.kei.hyper.home.iconpack.ExtraIconStyle.DEFAULT,
  val rememberMenuSelections: Boolean = true,
  val showIconPreviews: Boolean = true,
  val iconPackAppearance: IconPackAppearance = IconPackAppearance.SYSTEM,
  val darkIconDimming: Boolean = false,
  val darkIconDimmingScope: DarkIconDimmingScope = DarkIconDimmingScope.UNADAPTED_ONLY,
  val darkIconDimmingStyle: DarkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
  val dynamicIconIdleRate: Boolean = false,
  /** Follow the system with fixed light/dark copies instead of per-icon MAML selectors. */
  val staticAppearanceIcons: Boolean = false,
  val systemIconFallback: SystemIconFallback = SystemIconFallback.DEFAULT,
  val nativeSystemIconFallback: SystemIconFallback = SystemIconFallback.DEFAULT,
  val perfectIconCompletionStyle: String = SystemIconFallback.DEFAULT_PERFECT_STYLE,
  val iconMaskMode: IconMaskMode = IconMaskMode.AUTO,
  val monetUnadaptedIcons: Boolean = false,
  val monetFullBleedIconPadding: Boolean = false,
  val monetPalettesExpanded: Boolean = true,
  val monetIconColorsExpanded: Boolean = true,
  val systemAppNameMatching: Boolean = true,
  val telegramChannelMapping: Boolean = true,
  val phoneCompanionMapping: Boolean = true,
  val weiboLiteMapping: Boolean = true,
  val mtManagerCanaryMapping: Boolean = false,
  val colorOsThemeStoreMapping: Boolean = true,
  val colorOsForOtherPacks: Boolean = false,
  val colorOsStyle: ColorOsStyle = ColorOsStyle.CLASSIC,
  val colorOsArtPlus: Boolean = true,
  val colorOsComponents: Map<String, Boolean> = emptyMap(),
  val monetInspiration: Boolean? = null,
  val keepLatestGeneratedPacks: Boolean = true,
  val navigationBarStyle: AppNavigationBarStyle = AppNavigationBarStyle.OS4_GLASS,
  val cacheReminderBytes: Long = 0L,
  val aiHdIconUseForFallback: Boolean = false,
  val aiHdIconEnhanceThirdPartyPack: Boolean = false,
) {
  val recommendedIconMappings: RecommendedIconMappings
    get() = RecommendedIconMappings(telegramChannelMapping, colorOsThemeStoreMapping,
      phoneCompanions = phoneCompanionMapping, weiboLite = weiboLiteMapping,
      mtManagerCanary = mtManagerCanaryMapping)

  val darkIconDimmingConfig: DarkIconDimmingConfig
    get() = DarkIconDimmingConfig(darkIconDimming, darkIconDimmingScope, darkIconDimmingStyle)

  val completeSystemIconConfig: Boolean
    get() = iconMaskMode != IconMaskMode.OFF

  fun effectiveMonetAppearance(): IconPackAppearance {
    val base = iconPackAppearance.normalized()
    return if (base == IconPackAppearance.LIGHT && darkIconDimming && darkIconDimmingStyle == DarkIconDimmingStyle.DIMMING) {
      IconPackAppearance.DIM_AT_NIGHT
    } else base
  }
}

internal class AppPreferences private constructor(
  private val preferences: SharedPreferences,
  initialFallbackChoices: List<SystemIconFallback>,
  fallbackLoader: (() -> List<SystemIconFallback>)?,
) {
  internal constructor(preferences: SharedPreferences, systemIconFallbackChoices: List<SystemIconFallback>) :
    this(preferences, systemIconFallbackChoices, null)

  internal constructor(preferences: SharedPreferences, fallbackLoader: () -> List<SystemIconFallback>) :
    this(preferences, SystemIconFallback.entries, fallbackLoader)

  private constructor(context: Context) : this(
    AppDisplayStorage.open(context),
    { availableSystemIconFallbacks(context) },
  )
  val state: StateFlow<AppPreferencesState>
    field = MutableStateFlow(read(initialFallbackChoices))

  val systemIconFallbackChoices: List<SystemIconFallback> by lazy {
    if (fallbackLoader == null) initialFallbackChoices else fallbackLoader().also { choices ->
      state.update { current ->
        current.copy(
          systemIconFallback = current.systemIconFallback
            .takeIf { it.isPerfect || it in choices } ?: SystemIconFallback.DEFAULT,
          nativeSystemIconFallback = current.nativeSystemIconFallback
            .takeIf { it in choices } ?: SystemIconFallback.DEFAULT,
        )
      }
    }
  }

  /** Call on IO so the first access to the choices can reuse the discovered resources. */
  fun preloadSystemIconFallbacks() {
    systemIconFallbackChoices
  }

  fun <T> select(selector: (AppPreferencesState) -> T): Flow<T> =
    state.map(selector).distinctUntilChanged()

  // MMKV cannot enumerate typed values through SharedPreferences.getAll().
  private fun storedKeys(): Collection<String> =
    if (preferences is MMKV) preferences.allKeys().orEmpty().asList() else preferences.all.keys

  private inline fun <reified E : Enum<E>> readEnum(key: String, default: E): E =
    enumValues<E>().firstOrNull { it.name == preferences.getString(key, null) } ?: default

  private fun updateBoolean(
    key: String,
    value: Boolean,
    transform: AppPreferencesState.(Boolean) -> AppPreferencesState,
  ) {
    preferences.edit().putBoolean(key, value).apply()
    state.update { it.transform(value) }
  }

  private fun <E : Enum<E>> updateEnum(
    key: String,
    value: E,
    transform: AppPreferencesState.(E) -> AppPreferencesState,
  ) {
    preferences.edit().putString(key, value.name).apply()
    state.update { it.transform(value) }
  }

  private fun read(allowedFallbacks: List<SystemIconFallback>): AppPreferencesState {
    val storedAppearance = readEnum(Keys.ICON_PACK_APPEARANCE, IconPackAppearance.SYSTEM)
    val legacyDimMigration = storedAppearance == IconPackAppearance.DIM_AT_NIGHT &&
      !preferences.contains(Keys.DARK_ICON_DIMMING)
    return AppPreferencesState(
    appearance = readEnum(Keys.APPEARANCE, AppAppearance.SYSTEM),
    darkStyle = readEnum(Keys.DARK_STYLE, AppDarkStyle.ENHANCED),
    colorMode = readEnum(Keys.UI_COLOR_MODE, AppColorMode.FOLLOW_ICONS),
    pageUserScroll = preferences.getBoolean(Keys.PAGE_USER_SCROLL, true),
    autoApplyIconPack = preferences.getBoolean(Keys.AUTO_APPLY_ICONS, true),
    manualThemeFallback = preferences.getBoolean(Keys.MANUAL_THEME_FALLBACK, false),
    openCurrentIconPack = preferences.getBoolean(Keys.OPEN_CURRENT_ICON_PACK, true),
    installedIconsOnly = preferences.getBoolean(Keys.INSTALLED_ICONS_ONLY, false),
    preservedIconPackages = PreservedIcons.read(preferences),
    extraIconPackages = ExtraIcons.read(preferences),
    extraIconStyle = ExtraIcons.readStyle(preferences),
    rememberMenuSelections = preferences.getBoolean(Keys.REMEMBER_MENUS, true),
    // MIUIX retired TapToHalt; migrate its persisted IOS_LIKE value to CrossAxis.
    pagerGesture = readEnum(Keys.PAGER_GESTURE, AppPagerGesture.CROSS_AXIS),
    topBarBlur = readEnum(Keys.TOP_BAR_BLUR, AppTopBarBlur.PROGRESSIVE),
    squircleShapes = preferences.getBoolean(Keys.UI_SQUIRCLE_SHAPES, true),
    appScalePercent = if (preferences.contains(Keys.UI_SCALE_PERCENT))
      preferences.getInt(Keys.UI_SCALE_PERCENT, DEFAULT_APP_SCALE_PERCENT).coerceIn(APP_SCALE_RANGE)
    else DEFAULT_APP_SCALE_PERCENT,
    scrollEndHaptic = preferences.getBoolean(Keys.UI_SCROLL_END_HAPTIC, true),
    showIconPreviews = preferences.getBoolean(Keys.ICON_PREVIEWS, true),
    iconPackAppearance = storedAppearance.normalized(),
    darkIconDimming = if (legacyDimMigration) true else preferences.getBoolean(Keys.DARK_ICON_DIMMING, false),
    darkIconDimmingStyle = readEnum(Keys.DARK_ICON_DIMMING_STYLE, DarkIconDimmingStyle.DIMMING),
    darkIconDimmingScope = if (legacyDimMigration) DarkIconDimmingScope.ALL
      else readEnum(Keys.DARK_ICON_DIMMING_SCOPE, DarkIconDimmingScope.UNADAPTED_ONLY),
    dynamicIconIdleRate = preferences.getBoolean(Keys.DYNAMIC_ICON_IDLE_RATE, false),
    staticAppearanceIcons = preferences.getBoolean(Keys.ICON_PACK_STATIC_APPEARANCE, false),
    systemIconFallback = preferences.getString(Keys.SYSTEM_ICON_FALLBACK, null)?.let { name ->
      runCatching { SystemIconFallback.valueOf(name) }.getOrNull()
        ?.takeIf { it.isPerfect || it in allowedFallbacks }
    } ?: SystemIconFallback.DEFAULT,
    nativeSystemIconFallback = preferences.getString(Keys.NATIVE_SYSTEM_ICON_FALLBACK,
      preferences.getString(Keys.SYSTEM_ICON_FALLBACK, null))?.let { name ->
      runCatching { SystemIconFallback.valueOf(name) }.getOrNull()
        ?.takeIf { it in allowedFallbacks }
    } ?: SystemIconFallback.DEFAULT,
    perfectIconCompletionStyle = (preferences.getString(Keys.PERFECT_COMPLETION_STYLE, null)
      ?: preferences.getString(Keys.SYSTEM_ICON_FALLBACK, null)?.let { name ->
        runCatching { SystemIconFallback.valueOf(name).perfectStyle }.getOrNull()
      })?.takeIf { runCatching { SystemIconFallback.perfect(it) }.isSuccess }
      ?: SystemIconFallback.DEFAULT_PERFECT_STYLE,
    iconMaskMode = preferences.getString(Keys.ICON_MASK_MODE, null)?.let { name ->
      runCatching { IconMaskMode.valueOf(name) }.getOrNull()
    } ?: if (preferences.getBoolean(Keys.COMPLETE_SYSTEM_ICON_CONFIG, true)) IconMaskMode.AUTO
      else IconMaskMode.OFF,
    monetUnadaptedIcons = preferences.getBoolean(Keys.MONET_UNADAPTED_ICONS, false),
    monetFullBleedIconPadding = preferences.getBoolean(Keys.MONET_FULL_BLEED_ICON_PADDING, false),
    monetPalettesExpanded = preferences.getBoolean(Keys.MONET_PALETTES_EXPANDED, true),
    monetIconColorsExpanded = preferences.getBoolean(Keys.MONET_ICON_COLORS_EXPANDED, true),
    systemAppNameMatching = preferences.getBoolean(Keys.SYSTEM_APP_NAME_MATCHING, true),
    telegramChannelMapping = preferences.getBoolean(RecommendedIconMappings.TELEGRAM_KEY, true),
    phoneCompanionMapping = preferences.getBoolean(RecommendedIconMappings.PHONE_COMPANION_KEY, true),
    weiboLiteMapping = preferences.getBoolean(RecommendedIconMappings.WEIBO_LITE_KEY, true),
    mtManagerCanaryMapping = preferences.getBoolean(RecommendedIconMappings.MT_MANAGER_CANARY_KEY, false),
    colorOsThemeStoreMapping = preferences.getBoolean(RecommendedIconMappings.THEME_STORE_KEY, true),
    colorOsForOtherPacks = preferences.getBoolean(Keys.COLOROS_OTHER_PACKS, false),
    colorOsStyle = readEnum(Keys.COLOR_OS_STYLE, ColorOsStyle.CLASSIC),
    colorOsArtPlus = preferences.getBoolean(Keys.COLOR_OS_ART, true),
    colorOsComponents = storedKeys().filter { it.startsWith(Keys.COLOROS_COMPONENT_PREFIX) }
      .associate { it.removePrefix(Keys.COLOROS_COMPONENT_PREFIX) to preferences.getBoolean(it, false) },
    monetInspiration = if (preferences.contains(Keys.MONET_INSPIRATION))
      preferences.getBoolean(Keys.MONET_INSPIRATION, false) else null,
    keepLatestGeneratedPacks = preferences.getBoolean(Keys.KEEP_LATEST_GENERATED_PACKS, true),
    navigationBarStyle = readEnum(Keys.NAVIGATION_BAR_STYLE, AppNavigationBarStyle.OS4_GLASS),
    cacheReminderBytes = preferences.getLong(Keys.CACHE_REMINDER_BYTES, 0L)
      .takeIf(CacheReminderBudget::isValidCustom) ?: 0L,
    aiHdIconUseForFallback = preferences.getBoolean(Keys.AI_HD_ICON_USE_FOR_FALLBACK, false),
    aiHdIconEnhanceThirdPartyPack = preferences.getBoolean(Keys.AI_HD_ICON_ENHANCE_PACK, false),
    )
  }

  fun setAppearance(value: AppAppearance) = updateEnum(Keys.APPEARANCE, value) { copy(appearance = it) }
  fun setDarkStyle(value: AppDarkStyle) = updateEnum(Keys.DARK_STYLE, value) { copy(darkStyle = it) }
  fun setTopBarBlur(value: AppTopBarBlur) = updateEnum(Keys.TOP_BAR_BLUR, value) { copy(topBarBlur = it) }
  fun setSquircleShapes(value: Boolean) = updateBoolean(Keys.UI_SQUIRCLE_SHAPES, value) { copy(squircleShapes = it) }

  fun setAppScalePercent(value: Int) {
    val percent = value.coerceIn(APP_SCALE_RANGE)
    preferences.edit().putInt(Keys.UI_SCALE_PERCENT, percent).apply()
    state.update { it.copy(appScalePercent = percent) }
  }

  fun setScrollEndHaptic(value: Boolean) = updateBoolean(Keys.UI_SCROLL_END_HAPTIC, value) { copy(scrollEndHaptic = it) }
  fun setNavigationBarStyle(value: AppNavigationBarStyle) =
    updateEnum(Keys.NAVIGATION_BAR_STYLE, value) { copy(navigationBarStyle = it) }

  fun setCacheReminderBytes(value: Long) {
    require(value == 0L || CacheReminderBudget.isValidCustom(value)) {
      "Cache reminder must be automatic (0) or between ${CacheReminderBudget.MIN_BYTES} and ${CacheReminderBudget.MAX_BYTES} bytes"
    }
    preferences.edit().putLong(Keys.CACHE_REMINDER_BYTES, value).apply()
    state.update { it.copy(cacheReminderBytes = value) }
  }

  fun setPageUserScroll(value: Boolean) = updateBoolean(Keys.PAGE_USER_SCROLL, value) { copy(pageUserScroll = it) }
  fun setAutoApplyIconPack(value: Boolean) = updateBoolean(Keys.AUTO_APPLY_ICONS, value) { copy(autoApplyIconPack = it) }
  fun setManualThemeFallback(value: Boolean) =
    updateBoolean(Keys.MANUAL_THEME_FALLBACK, value) { copy(manualThemeFallback = it) }
  fun setOpenCurrentIconPack(value: Boolean) =
    updateBoolean(Keys.OPEN_CURRENT_ICON_PACK, value) { copy(openCurrentIconPack = it) }
  fun setInstalledIconsOnly(value: Boolean) =
    updateBoolean(Keys.INSTALLED_ICONS_ONLY, value) { copy(installedIconsOnly = it) }
  fun setAiHdIconUseForFallback(value: Boolean) =
    updateBoolean(Keys.AI_HD_ICON_USE_FOR_FALLBACK, value) { copy(aiHdIconUseForFallback = it) }
  fun setAiHdIconEnhanceThirdPartyPack(value: Boolean) =
    updateBoolean(Keys.AI_HD_ICON_ENHANCE_PACK, value) { copy(aiHdIconEnhanceThirdPartyPack = it) }

  fun setPreservedIconPackages(value: Set<String>) {
    val packages = PreservedIcons.normalize(value)
    preferences.edit().putStringSet(PreservedIcons.KEY, packages.toMutableSet()).apply()
    state.update { it.copy(preservedIconPackages = packages) }
  }

  fun setExtraIconPackages(packages: Set<String>) {
    val normalized = ExtraIcons.normalize(packages)
    preferences.edit().putStringSet(ExtraIcons.KEY, normalized.toMutableSet()).apply()
    state.update { it.copy(extraIconPackages = normalized) }
  }

  fun setExtraIconEnabled(icon: ExtraIcon, enabled: Boolean) {
    val current = state.value.extraIconPackages
    setExtraIconPackages(if (enabled) current + icon.packageName else current - icon.packageName)
  }

  fun setExtraIconStyle(style: os.kei.hyper.home.iconpack.ExtraIconStyle) {
    preferences.edit().putString(ExtraIcons.STYLE_KEY, style.storageValue).apply()
    state.update { it.copy(extraIconStyle = style) }
  }

  fun setRememberMenuSelections(value: Boolean) {
    preferences.edit().apply {
      putBoolean(Keys.REMEMBER_MENUS, value)
      if (!value) storedKeys()
        .filter { it.startsWith(Keys.BROWSER_PREFIX) || it.startsWith(Keys.PACK_SORT_PREFIX) }.forEach(::remove)
    }.apply()
    state.update { it.copy(rememberMenuSelections = value) }
  }

  fun readBrowserOptions(): IconBrowserOptions = if (!state.value.rememberMenuSelections) IconBrowserOptions()
    else IconBrowserOptions.restore(IconBrowserOptions().stored().mapValues { (key, default) ->
      when (default) {
        is Int -> preferences.getInt("${Keys.BROWSER_PREFIX}$key", default)
        is Boolean -> preferences.getBoolean("${Keys.BROWSER_PREFIX}$key", default)
        else -> error("Unsupported menu value")
      }
    })

  fun saveBrowserOptions(value: IconBrowserOptions) {
    if (!state.value.rememberMenuSelections) return
    preferences.edit().apply {
      value.stored().forEach { (key, item) ->
        when (item) {
          is Int -> putInt("${Keys.BROWSER_PREFIX}$key", item)
          is Boolean -> putBoolean("${Keys.BROWSER_PREFIX}$key", item)
        }
      }
    }.apply()
  }

  fun readPackSort(): Pair<Int, Boolean> = if (!state.value.rememberMenuSelections) 0 to false else
    preferences.getInt(Keys.PACK_SORT_ORDER, 0).coerceIn(0, 3) to
      preferences.getBoolean(Keys.PACK_SORT_REVERSE, false)

  fun savePackSort(order: Int, reverse: Boolean) {
    if (!state.value.rememberMenuSelections) return
    preferences.edit()
      .putInt(Keys.PACK_SORT_ORDER, order.coerceIn(0, 3))
      .putBoolean(Keys.PACK_SORT_REVERSE, reverse)
      .apply()
  }

  fun setPagerGesture(value: AppPagerGesture) = updateEnum(Keys.PAGER_GESTURE, value) { copy(pagerGesture = it) }
  fun setColorMode(value: AppColorMode) = updateEnum(Keys.UI_COLOR_MODE, value) { copy(colorMode = it) }
  fun setShowIconPreviews(value: Boolean) = updateBoolean(Keys.ICON_PREVIEWS, value) { copy(showIconPreviews = it) }
  fun setKeepLatestGeneratedPacks(value: Boolean) =
    updateBoolean(Keys.KEEP_LATEST_GENERATED_PACKS, value) { copy(keepLatestGeneratedPacks = it) }
  fun setIconPackAppearance(value: IconPackAppearance) {
    if (value == IconPackAppearance.DIM_AT_NIGHT) {
      preferences.edit()
        .putString(Keys.ICON_PACK_APPEARANCE, IconPackAppearance.LIGHT.name)
        .putBoolean(Keys.DARK_ICON_DIMMING, true)
        .putString(Keys.DARK_ICON_DIMMING_STYLE, DarkIconDimmingStyle.DIMMING.name)
        .putString(Keys.DARK_ICON_DIMMING_SCOPE, DarkIconDimmingScope.ALL.name)
        .apply()
      state.update {
        it.copy(
          iconPackAppearance = IconPackAppearance.LIGHT,
          darkIconDimming = true,
          darkIconDimmingScope = DarkIconDimmingScope.ALL,
          darkIconDimmingStyle = DarkIconDimmingStyle.DIMMING,
        )
      }
      return
    }
    updateEnum(Keys.ICON_PACK_APPEARANCE, value) { copy(iconPackAppearance = it) }
  }
  fun setDarkIconDimming(value: Boolean) =
    updateBoolean(Keys.DARK_ICON_DIMMING, value) { copy(darkIconDimming = it) }
  fun setDarkIconDimmingScope(value: DarkIconDimmingScope) =
    updateEnum(Keys.DARK_ICON_DIMMING_SCOPE, value) { copy(darkIconDimmingScope = it) }
  fun setDarkIconDimmingStyle(value: DarkIconDimmingStyle) =
    updateEnum(Keys.DARK_ICON_DIMMING_STYLE, value) { copy(darkIconDimmingStyle = it) }
  fun setDarkIconDimmingConfig(config: DarkIconDimmingConfig) {
    val effectiveScope = if (config.enabled) config.effectiveScope else config.scope
    preferences.edit()
      .putBoolean(Keys.DARK_ICON_DIMMING, config.enabled)
      .putString(Keys.DARK_ICON_DIMMING_STYLE, config.style.name)
      .putString(Keys.DARK_ICON_DIMMING_SCOPE, effectiveScope.name)
      .apply()
    state.update {
      it.copy(
        darkIconDimming = config.enabled,
        darkIconDimmingStyle = config.style,
        darkIconDimmingScope = effectiveScope,
      )
    }
  }
  fun setDynamicIconIdleRate(value: Boolean) =
    updateBoolean(Keys.DYNAMIC_ICON_IDLE_RATE, value) { copy(dynamicIconIdleRate = it) }
  fun setStaticAppearanceIcons(value: Boolean) =
    updateBoolean(Keys.ICON_PACK_STATIC_APPEARANCE, value) { copy(staticAppearanceIcons = it) }

  fun setSystemIconFallback(value: SystemIconFallback) {
    require(SystemIconFallback.valueOf(value.name) == value &&
      (value in systemIconFallbackChoices || value.isPerfect))
    val native = value.takeUnless { it.isPerfect } ?: state.value.nativeSystemIconFallback
    val perfectStyle = value.perfectStyle ?: state.value.perfectIconCompletionStyle
    preferences.edit().putString(Keys.SYSTEM_ICON_FALLBACK, value.name)
      .putString(Keys.NATIVE_SYSTEM_ICON_FALLBACK, native.name)
      .putString(Keys.PERFECT_COMPLETION_STYLE, perfectStyle).apply()
    state.update { it.copy(systemIconFallback = value, nativeSystemIconFallback = native,
      perfectIconCompletionStyle = perfectStyle) }
  }

  fun setPerfectIconCompletion(style: String?) {
    preloadSystemIconFallbacks()
    setSystemIconFallback(style?.let(SystemIconFallback::perfect) ?: state.value.nativeSystemIconFallback)
  }

  fun hasExplicitIconMaskMode(): Boolean = preferences.contains(Keys.ICON_MASK_MODE)

  fun setIconMaskMode(value: IconMaskMode) {
    preferences.edit()
      .putString(Keys.ICON_MASK_MODE, value.name)
      .putBoolean(Keys.COMPLETE_SYSTEM_ICON_CONFIG, value != IconMaskMode.OFF)
      .apply()
    state.update { it.copy(iconMaskMode = value) }
  }
  fun setCompleteSystemIconConfig(value: Boolean) =
    setIconMaskMode(if (value) IconMaskMode.AUTO else IconMaskMode.OFF)
  fun setMonetUnadaptedIcons(value: Boolean) =
    updateBoolean(Keys.MONET_UNADAPTED_ICONS, value) { copy(monetUnadaptedIcons = it) }
  fun setMonetFullBleedIconPadding(value: Boolean) =
    updateBoolean(Keys.MONET_FULL_BLEED_ICON_PADDING, value) { copy(monetFullBleedIconPadding = it) }
  fun setMonetPalettesExpanded(value: Boolean) =
    updateBoolean(Keys.MONET_PALETTES_EXPANDED, value) { copy(monetPalettesExpanded = it) }
  fun setMonetIconColorsExpanded(value: Boolean) =
    updateBoolean(Keys.MONET_ICON_COLORS_EXPANDED, value) { copy(monetIconColorsExpanded = it) }
  fun setSystemAppNameMatching(value: Boolean) =
    updateBoolean(Keys.SYSTEM_APP_NAME_MATCHING, value) { copy(systemAppNameMatching = it) }
  fun setTelegramChannelMapping(value: Boolean) =
    updateBoolean(RecommendedIconMappings.TELEGRAM_KEY, value) { copy(telegramChannelMapping = it) }
  fun setPhoneCompanionMapping(value: Boolean) =
    updateBoolean(RecommendedIconMappings.PHONE_COMPANION_KEY, value) { copy(phoneCompanionMapping = it) }
  fun setWeiboLiteMapping(value: Boolean) =
    updateBoolean(RecommendedIconMappings.WEIBO_LITE_KEY, value) { copy(weiboLiteMapping = it) }
  fun setMtManagerCanaryMapping(value: Boolean) =
    updateBoolean(RecommendedIconMappings.MT_MANAGER_CANARY_KEY, value) { copy(mtManagerCanaryMapping = it) }
  fun setColorOsThemeStoreMapping(value: Boolean) =
    updateBoolean(RecommendedIconMappings.THEME_STORE_KEY, value) { copy(colorOsThemeStoreMapping = it) }
  fun setColorOsForOtherPacks(value: Boolean) =
    updateBoolean(Keys.COLOROS_OTHER_PACKS, value) { copy(colorOsForOtherPacks = it) }
  fun setColorOsStyle(value: ColorOsStyle) = updateEnum(Keys.COLOR_OS_STYLE, value) { copy(colorOsStyle = it) }
  fun setColorOsArtPlus(value: Boolean) = updateBoolean(Keys.COLOR_OS_ART, value) { copy(colorOsArtPlus = it) }

  fun prepareColorOsComponent(sourceId: String, monet: Boolean) {
    preferences.edit().putBoolean("${Keys.COLOROS_PREPARED_PREFIX}$sourceId", monet).apply()
  }

  fun setMonetInspiration(enabled: Boolean) =
    updateBoolean(Keys.MONET_INSPIRATION, enabled) { copy(monetInspiration = it) }

  fun recordColorOsComponent(sourceId: String, localId: String, confirmedPalette: Boolean? = null,
    onlyIfMissing: Boolean = false) {
    val componentKey = "${Keys.COLOROS_COMPONENT_PREFIX}$localId"
    if (onlyIfMissing && preferences.contains(componentKey)) return
    val preparedKey = "${Keys.COLOROS_PREPARED_PREFIX}$sourceId"
    if (confirmedPalette == null && !preferences.contains(preparedKey)) return
    val monet = confirmedPalette ?: preferences.getBoolean(preparedKey, false)
    preferences.edit().putBoolean(componentKey, monet).remove(preparedKey).apply()
    state.update { it.copy(colorOsComponents = it.colorOsComponents + (localId to monet)) }
  }

  private object Keys {
    const val APPEARANCE = "appearance"
    const val DARK_STYLE = "dark_style"
    const val UI_COLOR_MODE = "ui_color_mode"
    const val PAGE_USER_SCROLL = "page_user_scroll"
    const val AUTO_APPLY_ICONS = "auto_apply_icons"
    const val MANUAL_THEME_FALLBACK = "manual_theme_fallback"
    const val OPEN_CURRENT_ICON_PACK = "open_current_icon_pack"
    const val INSTALLED_ICONS_ONLY = "installed_icons_only"
    const val REMEMBER_MENUS = "remember_menus"
    const val PAGER_GESTURE = "pager_gesture"
    const val TOP_BAR_BLUR = "top_bar_blur"
    const val UI_SQUIRCLE_SHAPES = "ui_squircle_shapes"
    const val UI_SCALE_PERCENT = "ui_scale_percent"
    const val UI_SCROLL_END_HAPTIC = "ui_scroll_end_haptic"
    const val ICON_PREVIEWS = "icon_previews"
    const val ICON_PACK_APPEARANCE = "icon_pack_appearance"
    const val DARK_ICON_DIMMING = "dark_icon_dimming"
    const val DARK_ICON_DIMMING_STYLE = "dark_icon_dimming_style"
    const val DARK_ICON_DIMMING_SCOPE = "dark_icon_dimming_scope"
    const val DYNAMIC_ICON_IDLE_RATE = "dynamic_icon_idle_rate"
    const val ICON_PACK_STATIC_APPEARANCE = "icon_pack_static_appearance"
    const val SYSTEM_ICON_FALLBACK = "system_icon_fallback"
    const val NATIVE_SYSTEM_ICON_FALLBACK = "native_system_icon_fallback"
    const val PERFECT_COMPLETION_STYLE = "perfect_completion_style"
    const val ICON_MASK_MODE = ICON_MASK_MODE_KEY
    const val COMPLETE_SYSTEM_ICON_CONFIG = COMPLETE_SYSTEM_ICON_CONFIG_KEY
    const val MONET_UNADAPTED_ICONS = "monet_unadapted_icons"
    const val MONET_FULL_BLEED_ICON_PADDING = "monet_full_bleed_icon_padding"
    const val MONET_PALETTES_EXPANDED = "monet_palettes_expanded"
    const val MONET_ICON_COLORS_EXPANDED = "monet_icon_colors_expanded"
    const val SYSTEM_APP_NAME_MATCHING = "system_app_name_matching"
    const val COLOROS_OTHER_PACKS = "coloros_other_packs"
    const val COLOR_OS_STYLE = "color_os_style"
    const val COLOR_OS_ART = "color_os_art"
    const val COLOROS_COMPONENT_PREFIX = "coloros_component_"
    const val COLOROS_PREPARED_PREFIX = "coloros_prepared_"
    const val MONET_INSPIRATION = "monet_inspiration"
    const val KEEP_LATEST_GENERATED_PACKS = "keep_latest_generated_packs"
    const val NAVIGATION_BAR_STYLE = "navigation_bar_style"
    const val CACHE_REMINDER_BYTES = "cache_reminder_bytes"
    const val AI_HD_ICON_USE_FOR_FALLBACK = "ai_hd_icon_use_for_fallback"
    const val AI_HD_ICON_ENHANCE_PACK = "ai_hd_icon_enhance_pack"
    const val BROWSER_PREFIX = "browser_"
    const val PACK_SORT_PREFIX = "pack_sort_"
    const val PACK_SORT_ORDER = "pack_sort_order"
    const val PACK_SORT_REVERSE = "pack_sort_reverse"
  }

  companion object {
    const val ICON_MASK_MODE_KEY = "icon_mask_mode"
    const val COMPLETE_SYSTEM_ICON_CONFIG_KEY = "complete_system_icon_config"
    @Volatile private var instance: AppPreferences? = null
    fun get(context: Context): AppPreferences = instance ?: synchronized(this) {
      instance ?: AppPreferences(context.applicationContext).also { instance = it }
    }

    internal fun availableSystemIconFallbacks(
      context: Context,
      precustStore: os.kei.hyper.home.iconpack.HyperOsPrecustFallbackStore =
        os.kei.hyper.home.iconpack.HyperOsPrecustFallbackStore.default,
    ): List<SystemIconFallback> {
      val bundled = context.assets.list("system-icon-fallback").orEmpty().toSet()
      return SystemIconFallback.entries.filter { style ->
        when (style) {
          SystemIconFallback.DEFAULT -> true
          SystemIconFallback.CLASSIC ->
            precustStore.isAvailable(style) ||
              ("classic.zip" in bundled && "classic-mask.txt" in bundled)
          SystemIconFallback.BOUNDLESS ->
            precustStore.isAvailable(style) || "boundless.zip" in bundled
          else -> false
        }
      }
    }
  }
}
