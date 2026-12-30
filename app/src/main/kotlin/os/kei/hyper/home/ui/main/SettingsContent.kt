package os.kei.hyper.home.ui.main

import android.app.LocaleManager
import android.os.LocaleList
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.LocalKeiHomeQuickNav
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.Os4DropdownPreference
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun SettingsContent(
  preferences: AppPreferencesState,
  onPreviewsChange: (Boolean) -> Unit,
  onClearIconCache: () -> Unit,
  onPageUserScrollChange: (Boolean) -> Unit,
  onPagerGestureChange: (os.kei.hyper.home.data.AppPagerGesture) -> Unit,
  onAutoApplyChange: (Boolean) -> Unit,
  onInstalledIconsOnlyChange: (Boolean) -> Unit,
  onRememberMenusChange: (Boolean) -> Unit,
  splash: ThemeEffectsUiState,
  splashInScope: Boolean,
  onSplashChange: (Boolean) -> Unit,
  themeEffects: ThemeEffectsUiState,
  framework: FrameworkUiState,
  onThemeEffectsChange: (Boolean) -> Unit,
  query: String,
  section: SettingsSection?,
  onOpenNotices: () -> Unit,
  showEmptySearch: Boolean = true,
  launcherLabelsContent: @Composable () -> Unit,
  launcherIconShapeContent: @Composable () -> Unit = {},
  dockGlassContent: @Composable () -> Unit,
  launcherGlassContent: @Composable () -> Unit = {},
  splashIconsContent: @Composable () -> Unit = {},
  wallpaperDimmingContent: @Composable () -> Unit = {},
  wallpaperPresetsContent: @Composable () -> Unit = {},
  searchGlassContent: @Composable () -> Unit = {},
  searchCapsuleContent: @Composable () -> Unit = {},
  smallFolderScaleContent: @Composable () -> Unit = {},
  drawerBackgroundContent: @Composable () -> Unit = {},
  mamlHdScaleContent: @Composable () -> Unit = {},
  padRecentsContent: @Composable () -> Unit = {},
  desktopStatusObserver: @Composable () -> Unit = {},
  staticScopeContent: @Composable () -> Unit = {},
  onKeepLatestGeneratedPacksChange: (Boolean) -> Unit = {},
  onManualThemeFallbackChange: ((Boolean) -> Unit)? = null,
  onOpenAppTheme: (() -> Unit)? = null,
  onOpenPackDarkMode: (() -> Unit)? = null,
  onOpenRecommendedMappings: (() -> Unit)? = null,
  onOpenAiHdIcons: (() -> Unit)? = null,
  splashDarkStyle: SplashDarkStyleUiState = SplashDarkStyleUiState(),
  onSplashDarkStyleChange: (os.kei.hyper.home.data.SplashDarkStyle) -> Unit = {},
  showDockStyle: Boolean = true,
  showTabletDockRecent: Boolean = !showDockStyle,
  padDockActive: Boolean = false,
  fallbackContent: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val configuration = LocalConfiguration.current
  val resources = remember(context, configuration) { context.resources }
  fun matches(group: SettingsSection, title: Int, vararg labels: Int, extra: String = ""): Boolean {
    if (section != null && section != group) return false
    if (query.isBlank()) return true
    val text = (listOf(title, group.title) + labels.asList()).joinToString(" ") { resources.getString(it) } + " " + extra
    return settingsQueryMatches(query, text)
  }
  val appTheme = section == null && query.isNotBlank() && onOpenAppTheme != null &&
    appThemeSearchMatches(query, resources)
  val language = matches(SettingsSection.APP, R.string.settings_language,
    R.string.language_system, R.string.language_chinese, R.string.language_english, R.string.language_japanese)
  val hideIcon = matches(SettingsSection.APP, R.string.app_entry_settings,
    R.string.hide_launcher_icon, R.string.hide_launcher_icon_summary, extra = "launcher LSPosed")
  val migratedSearch = section == null && query.isNotBlank()
  val darkIcons = migratedSearch && matches(SettingsSection.HOOK, R.string.dark_mode_icons_page,
    R.string.launcher_icon_dimming_title, R.string.launcher_label_badge_dimming_title, R.string.launcher_icon_dimming_brightness_title)
  val wallpaperDimming = migratedSearch && matches(SettingsSection.HOOK, R.string.wallpaper_dimming_title,
    R.string.wallpaper_dimming_summary, R.string.wallpaper_dimming_strength, R.string.wallpaper_dimming_aod,
    R.string.desktop_dark_mode_title, extra = "AOD")
  val wallpaperPresets = migratedSearch && matches(SettingsSection.HOOK, R.string.wallpaper_presets_title,
    R.string.wallpaper_presets_summary, R.string.desktop_display_title)
  val recommendedMappings = migratedSearch && onOpenRecommendedMappings != null &&
    matches(SettingsSection.PACKS, R.string.recommended_mappings_title,
      R.string.recommended_mappings_entry, R.string.recommended_mappings_search_keywords,
      R.string.system_name_matching_title, R.string.system_name_matching_summary, R.string.system_name_matching_help,
      R.string.recommended_mappings_telegram_title, R.string.recommended_mappings_telegram_summary,
      R.string.recommended_mappings_telegram_help,
      R.string.recommended_mappings_phone_companions_title, R.string.recommended_mappings_phone_companions_summary,
      R.string.recommended_mappings_phone_companions_help,
      R.string.recommended_mappings_weibo_lite_title, R.string.recommended_mappings_weibo_lite_summary,
      R.string.recommended_mappings_weibo_lite_help,
      R.string.recommended_mappings_mt_canary_title, R.string.recommended_mappings_mt_canary_summary,
      R.string.recommended_mappings_mt_canary_help,
      R.string.recommended_mappings_coloros_title, R.string.recommended_mappings_coloros_summary,
      R.string.recommended_mappings_coloros_help)
  val aiHdIcons = migratedSearch && onOpenAiHdIcons != null &&
    matches(SettingsSection.PACKS, R.string.ai_hd_icon_title,
      R.string.ai_hd_icon_entry_summary, R.string.ai_hd_icon_search_keywords,
      R.string.ai_hd_icon_unlock_title, R.string.ai_hd_icon_fallback_title,
      R.string.ai_hd_icon_pack_enhance_title, extra = "Taiyi NPU QNN icon_isr")
  val fallback = migratedSearch && matches(SettingsSection.PACKS, R.string.icon_fallback_title,
    R.string.icon_fallback_entry_summary, R.string.perfect_completion_title, R.string.perfect_completion_summary,
    R.string.system_fallback_title, R.string.system_fallback_summary, R.string.system_fallback_default,
    R.string.system_fallback_classic, R.string.system_fallback_boundless,
    R.string.coloros_other_packs_title, R.string.coloros_other_packs_summary, extra = "ColorOS ART+")
  val effects = migratedSearch && matches(SettingsSection.HOOK, R.string.settings_system_appearance,
    R.string.theme_effects_title, R.string.theme_effects_summary, R.string.theme_effects_help)
  val staticScope = matches(SettingsSection.HOOK, R.string.scope_title, R.string.scope_search,
    R.string.scope_surfaces_note,
    extra = "scope libxposed")
  val launcherSwitch = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.launcher_switch_title, R.string.launcher_switch_entry_summary,
    R.string.launcher_switch_search_keywords,
    extra = "OpenMiuiHome com.miui.home CorePatch")
  val launcherGlass = migratedSearch && matches(SettingsSection.HOOK, R.string.navigation_desktop, R.string.settings_system_appearance,
    R.string.launcher_glass_title, R.string.launcher_glass_summary,
    R.string.launcher_glass_system, R.string.launcher_glass_light, R.string.launcher_glass_dark)
  val searchGlass = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_display_title, R.string.appearance_page_search_title,
    R.string.search_glass_title, R.string.search_glass_summary, R.string.search_glass_follow_dock)
  val searchCapsule = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_display_title, R.string.appearance_page_search_title,
    R.string.search_capsule_title, R.string.search_capsule_summary,
    R.string.search_capsule_mode_global, R.string.search_capsule_mode_custom_app,
    R.string.desktop_search_capsule_status_title, extra = "search capsule action global")
  val iconShape = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_display_title, R.string.appearance_page_icons_folders_title,
    R.string.appearance_icon_shape_group, R.string.desktop_icon_shape_status_title,
    R.string.appearance_adaptive, R.string.appearance_adaptive_help, R.string.appearance_default_mask,
    R.string.appearance_big, R.string.appearance_big_help, R.string.appearance_keep_shape,
    extra = "adaptive icon mask large big shape")
  val smallFolderScale = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_display_title, R.string.appearance_page_icons_folders_title,
    R.string.small_folder_scale_title, R.string.small_folder_scale_summary,
    R.string.desktop_small_folder_status_title, extra = "1x1 folder scale")
  val drawerBackground = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_display_title, R.string.appearance_page_drawer_title,
    R.string.drawer_bg_unlock_title, R.string.drawer_bg_unlock_summary,
    R.string.drawer_bg_radius_title, R.string.drawer_bg_radius_summary,
    R.string.desktop_drawer_bg_status_title, extra = "drawer blur radius")
  val mamlHdScale = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_performance_title,
    R.string.maml_hd_scale_title, R.string.maml_hd_scale_summary,
    R.string.maml_hd_scale_15x, R.string.maml_hd_scale_20x, R.string.maml_hd_scale_raw,
    extra = "MAML HD downsample resolution")
  val padRecents = migratedSearch && showDockStyle && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_dock_title, R.string.pad_recents_title,
    R.string.pad_recents_summary, R.string.pad_recents_summary_with_dock,
    R.string.desktop_pad_recents_status_title,
    R.string.pad_recents_status_pad, extra = "Pad Recents recent tasks")
  val labels = migratedSearch && matches(SettingsSection.HOOK,
    R.string.navigation_desktop, R.string.desktop_display_title, R.string.appearance_page_labels_title,
    R.string.launcher_labels_section, R.string.launcher_labels_title,
    R.string.launcher_labels_summary, R.string.launcher_labels_native, R.string.launcher_labels_marquee,
    R.string.launcher_labels_two_lines, R.string.appearance_title_color, R.string.appearance_app_shadow,
    R.string.appearance_folder_color, R.string.appearance_folder_shadow, R.string.appearance_no_shadow)
  val dockGlass = migratedSearch && when {
    showDockStyle -> matches(SettingsSection.HOOK, R.string.navigation_desktop, R.string.desktop_home_title,
      R.string.launcher_labels_section,
      R.string.desktop_dock_title, R.string.desktop_dock_summary,
      R.string.dock_glass_title, R.string.dock_glass_summary, R.string.dock_mode_title,
      R.string.dock_mode_native, R.string.dock_mode_glass_plate, R.string.dock_mode_pad, R.string.dock_mode_pad_summary,
      R.string.dock_geometry_entry_title, R.string.dock_geometry_sheet_title,
      R.string.pad_dock_spacing_entry_title,
      R.string.pad_dock_padding_title, R.string.pad_dock_padding_summary,
      R.string.pad_dock_padding_compact, R.string.pad_dock_padding_standard,
      R.string.pad_dock_padding_spacious, R.string.pad_dock_padding_system,
      R.string.pad_dock_margin_title, R.string.pad_dock_margin_summary, R.string.pad_dock_margin_system,
      R.string.dock_glass_corner_title,
      R.string.dock_glass_corner_summary, R.string.dock_glass_corner_recents, R.string.dock_glass_corner_rounded,
      R.string.dock_glass_corner_pad, R.string.dock_glass_corner_concentric, R.string.dock_glass_corner_custom,
      R.string.dock_glass_padding_title, R.string.dock_glass_padding_summary,
      R.string.dock_glass_horizontal_padding_title, R.string.dock_glass_horizontal_padding_summary,
      R.string.dock_glass_offset_title, R.string.dock_glass_offset_summary,
      R.string.dock_glass_radius_title, R.string.dock_glass_radius_summary,
      R.string.dock_glass_reset, R.string.dock_glass_reset_summary,
      extra = "Pad Dock hotseat padding margin offset 留白 偏移 间距")
    showTabletDockRecent -> matches(SettingsSection.HOOK, R.string.navigation_desktop, R.string.desktop_home_title,
      R.string.launcher_labels_section,
      R.string.desktop_dock_title, R.string.desktop_dock_tablet_summary,
      R.string.pad_dock_recent_title, R.string.pad_dock_recent_summary,
      extra = "Dock recent apps")
    else -> false
  }
  val padDockGenericText = listOf(
    R.string.navigation_desktop, R.string.desktop_home_title, R.string.launcher_labels_section,
    R.string.desktop_dock_title, R.string.dock_mode_title, R.string.dock_mode_pad,
  ).joinToString(" ") { resources.getString(it) } + " Pad Dock"
  val padDockContentSpecificText = listOf(
    R.string.pad_dock_content_entry_title, R.string.pad_dock_content_entry_summary,
    R.string.pad_dock_content_recent_group, R.string.pad_dock_content_shortcuts_group,
    R.string.pad_dock_recent_title, R.string.pad_dock_recent_summary,
    R.string.pad_dock_empty_fallback_title, R.string.pad_dock_empty_fallback_summary,
    R.string.pad_dock_search_title, R.string.pad_dock_search_summary,
    R.string.pad_dock_xiaoai_title, R.string.pad_dock_xiaoai_summary,
  ).joinToString(" ") { resources.getString(it) } +
    " recent fallback empty spacing search xiaoai 回退 默认间距 最近应用 快捷入口"
  val padDockContent = migratedSearch && showDockStyle && settingsSubpageEntryVisible(
    allTermsMatch = matches(
      SettingsSection.HOOK,
      R.string.navigation_desktop, R.string.desktop_home_title, R.string.launcher_labels_section,
      R.string.desktop_dock_title, R.string.dock_mode_pad,
      extra = padDockContentSpecificText,
    ),
    specificTermMatches = settingsQueryHasSpecificTerm(query, padDockContentSpecificText, padDockGenericText),
    parentRendered = dockGlass,
    parentShowsSubpageRow = padDockActive,
  )
  val floatingTriggerSpecificText = listOf(
    R.string.pad_dock_floating_title, R.string.pad_dock_floating_summary,
    R.string.pad_dock_floating_trigger_title, R.string.pad_dock_floating_trigger_summary,
    R.string.pad_dock_floating_trigger_portrait, R.string.pad_dock_floating_trigger_landscape,
    R.string.pad_dock_floating_trigger_preset_sides, R.string.pad_dock_floating_trigger_preset_corners,
    R.string.pad_dock_floating_trigger_edge_pill,
  ).joinToString(" ") { resources.getString(it) } +
    " floating trigger zone swipe bottom edge 悬浮 小白条 两侧 底角 横屏 竖屏 触发区域"
  val floatingTrigger = migratedSearch && showDockStyle && settingsSubpageEntryVisible(
    allTermsMatch = matches(
      SettingsSection.HOOK,
      R.string.navigation_desktop, R.string.desktop_home_title, R.string.launcher_labels_section,
      R.string.desktop_dock_title, R.string.dock_mode_pad,
      extra = floatingTriggerSpecificText,
    ),
    specificTermMatches = settingsQueryHasSpecificTerm(query, floatingTriggerSpecificText, padDockGenericText),
    parentRendered = dockGlass,
    parentShowsSubpageRow = padDockActive,
  )
  val splashIconsVisible = migratedSearch && matches(SettingsSection.HOOK, R.string.splash_section, R.string.splash_icons_title, R.string.splash_icons_summary, R.string.splash_icons_help)
  val splashVisible = migratedSearch && matches(SettingsSection.HOOK, R.string.splash_section,
    R.string.splash_adapt, R.string.splash_adapt_summary, R.string.splash_adapt_help,
    R.string.splash_dark_style_title, R.string.splash_dark_style_enhanced,
    R.string.splash_dark_style_charcoal, R.string.splash_dark_style_medium,
    R.string.splash_dark_style_gentle, R.string.splash_dark_style_warm, extra = "OLED")
  val packDarkMode = onOpenPackDarkMode != null &&
    matches(SettingsSection.PACKS, R.string.icon_pack_dark_settings_title,
      R.string.icon_pack_dark_settings_sheet_summary, R.string.icon_pack_dark_settings_search_keywords,
      R.string.icon_pack_appearance_title, R.string.icon_pack_dark_dimming_title,
      R.string.icon_pack_static_appearance, R.string.perfect_icons_static_night,
      R.string.perfect_icons_fixed_dark, extra = "ColorOS Perfect Apple")
  val autoApply = matches(SettingsSection.PACKS, R.string.pack_action_settings, R.string.pack_auto_apply, R.string.pack_auto_apply_summary)
  val manualThemeFallback = onManualThemeFallbackChange != null &&
    matches(SettingsSection.PACKS, R.string.pack_action_settings,
      R.string.pack_manual_theme_fallback, R.string.pack_manual_theme_fallback_summary, R.string.pack_manual_theme_fallback_help)
  val installedIconsOnly = matches(SettingsSection.PACKS, R.string.pack_action_settings,
    R.string.pack_installed_icons_only, R.string.pack_installed_icons_only_summary, R.string.pack_installed_icons_only_help)
  val rememberMenus = matches(SettingsSection.PACKS, R.string.pack_action_settings, R.string.pack_remember_menus, R.string.pack_remember_menus_summary)
  val keepLatestGeneratedPacks = matches(SettingsSection.PACKS, R.string.pack_action_settings,
    R.string.pack_settings_experience, R.string.generated_pack_retention_title,
    R.string.generated_pack_retention_summary, R.string.generated_pack_retention_help)
  val pageScroll = matches(SettingsSection.APP, R.string.app_interaction_title,
    R.string.browser_pager_title, R.string.browser_page_scroll)
  val pagerMode = matches(SettingsSection.APP, R.string.app_interaction_title,
    R.string.browser_pager_title, R.string.browser_pager_mode, R.string.browser_pager_hint,
    R.string.browser_pager_native, R.string.browser_pager_cross)
  val previews = matches(SettingsSection.PACKS, R.string.pack_action_settings, R.string.pack_settings_experience,
    R.string.polish_previews_title, R.string.polish_previews_summary)
  val clear = matches(SettingsSection.CACHE, R.string.polish_settings_previews, R.string.polish_clear_previews, R.string.polish_clear_previews_summary)
  val about = matches(SettingsSection.ABOUT, R.string.polish_settings_about, R.string.app_name, R.string.polish_about_version,
    extra = "${BuildConfig.VERSION_NAME} ${BuildConfig.VERSION_CODE} commit")
  val aboutPackage = matches(SettingsSection.ABOUT, R.string.polish_settings_about, R.string.polish_about_package, extra = BuildConfig.APPLICATION_ID)
  val aboutApi = matches(SettingsSection.ABOUT, R.string.polish_settings_about, R.string.polish_about_api, extra = "API Android")
  val source = matches(SettingsSection.ABOUT, R.string.polish_settings_about, R.string.settings_source, extra = "GitHub")
  val notices = matches(SettingsSection.ABOUT, R.string.polish_settings_about, R.string.settings_notices, extra = "license")
  val channel = matches(SettingsSection.ABOUT, R.string.polish_settings_about,
    R.string.update_channel, R.string.update_channel_summary, extra = "Telegram TG @${UpdateChannel.USERNAME}")
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    if (showEmptySearch && listOf(appTheme, language, fallback, recommendedMappings, aiHdIcons, effects, staticScope, launcherSwitch, launcherGlass, searchGlass, searchCapsule, iconShape, smallFolderScale, drawerBackground, mamlHdScale, padRecents, labels, dockGlass, padDockContent, floatingTrigger, splashVisible, splashIconsVisible, darkIcons, wallpaperDimming, wallpaperPresets, packDarkMode, autoApply, manualThemeFallback, installedIconsOnly, rememberMenus, keepLatestGeneratedPacks,
        pageScroll, pagerMode, previews, clear, about, aboutPackage, aboutApi, source, notices, hideIcon, channel).none { it }) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(16.dp)) {
        Text(stringResource(R.string.settings_search_empty), style = MiuixTheme.textStyles.body2,
          color = MiuixTheme.colorScheme.onSurfaceSecondary)
      }
    }
    if (staticScope) staticScopeContent()
    if (launcherSwitch) {
      val quickNav = LocalKeiHomeQuickNav.current
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(
          title = stringResource(R.string.launcher_switch_title),
          summary = stringResource(R.string.launcher_switch_entry_summary),
          modifier = Modifier.testTag("settings.entry.launcher-switch"),
          endActions = { Os4TrailingChevron() },
          onClick = quickNav.openLauncherSwitch,
        )
      }
    }
    if (hideIcon) {
      SmallTitle(stringResource(R.string.app_entry_settings), modifier = Modifier.semantics { heading() })
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) { LauncherIconSetting() }
    }
    if (fallback) {
      SmallTitle(stringResource(R.string.settings_icon_fallback_section), modifier = Modifier.semantics { heading() })
      fallbackContent()
    }
    if (recommendedMappings) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(title = stringResource(R.string.recommended_mappings_title),
          summary = stringResource(R.string.recommended_mappings_entry),
          modifier = Modifier.testTag("settings.entry.recommended-mappings"),
          endActions = { Os4TrailingChevron() },
          onClick = onOpenRecommendedMappings)
      }
    }
    if (aiHdIcons) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(title = stringResource(R.string.ai_hd_icon_title),
          summary = stringResource(R.string.ai_hd_icon_entry_summary),
          modifier = Modifier.testTag("settings.entry.ai-hd-icons"),
          endActions = { Os4TrailingChevron() },
          onClick = onOpenAiHdIcons)
      }
    }
    if (appTheme) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        BasicComponent(title = stringResource(SettingsSection.THEME.title),
          summary = stringResource(SettingsSection.THEME.summary), onClick = onOpenAppTheme,
          modifier = Modifier.testTag("settings.entry.theme"),
          endActions = { Os4TrailingChevron() })
      }
    }
    if (language) {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) { LanguagePreference() }
    }
    if (launcherGlass || searchGlass || searchCapsule || iconShape || smallFolderScale || drawerBackground || mamlHdScale || padRecents || labels || dockGlass || padDockContent || floatingTrigger || wallpaperDimming || wallpaperPresets) desktopStatusObserver()
    if (effects || launcherGlass) {
      SmallTitle(stringResource(R.string.settings_system_appearance), modifier = Modifier.semantics { heading() })
      if (effects) ThemeEffectsCard(themeEffects, framework, onThemeEffectsChange)
      if (launcherGlass) launcherGlassContent()
    }
    if (searchGlass) searchGlassContent()
    if (searchCapsule) searchCapsuleContent()
    if (iconShape) launcherIconShapeContent()
    if (smallFolderScale) smallFolderScaleContent()
    if (drawerBackground) drawerBackgroundContent()
    if (mamlHdScale) mamlHdScaleContent()
    if (padRecents) padRecentsContent()
    if (labels || dockGlass || padDockContent || floatingTrigger) {
      SmallTitle(stringResource(R.string.launcher_labels_section), modifier = Modifier.semantics { heading() })
      if (labels) launcherLabelsContent()
      if (dockGlass) dockGlassContent()
      if (padDockContent) {
        val quickNav = LocalKeiHomeQuickNav.current
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          BasicComponent(
            title = stringResource(R.string.pad_dock_content_entry_title),
            summary = stringResource(R.string.pad_dock_content_entry_summary),
            modifier = Modifier.testTag("settings.entry.pad-content"),
            endActions = { Os4TrailingChevron() },
            onClick = quickNav.openPadDockContent,
          )
        }
      }
      if (floatingTrigger) {
        val quickNav = LocalKeiHomeQuickNav.current
        Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
          BasicComponent(
            title = stringResource(R.string.pad_dock_floating_title),
            summary = stringResource(R.string.pad_dock_floating_trigger_summary),
            modifier = Modifier.testTag("settings.entry.floating-trigger"),
            endActions = { Os4TrailingChevron() },
            onClick = quickNav.openFloatingDockTriggerZone,
          )
        }
      }
    }
    if (splashIconsVisible) splashIconsContent()
    if (darkIcons) {
      val quickNav = LocalKeiHomeQuickNav.current
      Card(insideMargin = PaddingValues(0.dp)) { DarkModeNavigationRow(DarkModePage.ICONS, quickNav.openDarkModeIcons) }
    }
    if (wallpaperPresets) wallpaperPresetsContent()
    if (wallpaperDimming) wallpaperDimmingContent()
    if (splashVisible) SplashAppearanceSettingsCard(splash, splashInScope, onSplashChange,
      scopeChecking = framework.desktopScopeChecking(), scopeReadFailed = framework.readFailed,
      help = R.string.splash_adapt_help) {
      SplashDarkStyleControls(
        visible = splash.savedChoice == true,
        state = splashDarkStyle,
        inScope = splashInScope,
        scopeChecking = framework.desktopScopeChecking(),
        scopeReadFailed = framework.readFailed,
        onSelect = onSplashDarkStyleChange,
      )
    }
    if (packDarkMode || autoApply || manualThemeFallback || installedIconsOnly || rememberMenus || keepLatestGeneratedPacks || previews) {
      PackSettingsContent(preferences, onAutoApplyChange, onInstalledIconsOnlyChange,
        onRememberMenusChange, onPreviewsChange,
        showAutoApply = autoApply, showInstalledOnly = installedIconsOnly,
        showRememberMenus = rememberMenus, showPreviews = previews,
        onOpenDarkMode = onOpenPackDarkMode.takeIf { packDarkMode },
        onManualThemeFallback = onManualThemeFallbackChange.takeIf { manualThemeFallback },
        onKeepLatestGeneratedPacks = onKeepLatestGeneratedPacksChange.takeIf { keepLatestGeneratedPacks })
    }
    if (pageScroll || pagerMode) {
      SmallTitle(stringResource(R.string.app_interaction_title), modifier = Modifier.semantics { heading() })
      Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
        if (pageScroll) SwitchPreference(title = stringResource(R.string.browser_page_scroll),
          checked = preferences.pageUserScroll, onCheckedChange = onPageUserScrollChange)
        if (pagerMode) {
          Os4AnimatedVisibility(visible = preferences.pageUserScroll || query.isNotBlank(), label = "settings-pager-mode") {
            Os4DropdownPreference(title = stringResource(R.string.browser_pager_mode),
              summary = stringResource(R.string.browser_pager_hint),
              items = listOf(R.string.browser_pager_native, R.string.browser_pager_cross)
                .map { stringResource(it) }, selectedIndex = preferences.pagerGesture.ordinal,
              enabled = preferences.pageUserScroll,
              onSelectedIndexChange = { onPagerGestureChange(os.kei.hyper.home.data.AppPagerGesture.entries[it]) })
          }
        }
      }
    }
    if (clear && section != SettingsSection.CACHE) {
      SmallTitle(
        stringResource(R.string.polish_settings_previews),
        modifier = Modifier.semantics { heading() },
      )
      PreviewCachePreference(onClearIconCache)
    }
    if (about || aboutPackage || aboutApi) {
      if (section != SettingsSection.ABOUT) SmallTitle(
        stringResource(R.string.polish_settings_about),
        modifier = Modifier.semantics { heading() },
      )
      AboutCard(about && section != SettingsSection.ABOUT, aboutPackage, aboutApi)
    }
    if (source || notices || channel) AboutLinks(source, notices, onOpenNotices, showChannel = channel)
  }
}

private val settingsWhitespace = Regex("\\s+")

internal fun settingsQueryMatches(query: String, text: String): Boolean =
  query.trim().split(settingsWhitespace).filter { it.isNotEmpty() }.all { text.contains(it, ignoreCase = true) }

@Composable
private fun LanguagePreference() {
  val context = LocalContext.current
  val configuration = LocalConfiguration.current
  val localeManager = remember(context) { context.getSystemService(LocaleManager::class.java) }
  var language by remember(localeManager, configuration) {
    mutableStateOf(AppLanguage.fromTag(localeManager.applicationLocales.toLanguageTags()))
  }
  val system = stringResource(R.string.language_system)
  val chinese = stringResource(R.string.language_chinese)
  val english = stringResource(R.string.language_english)
  val japanese = stringResource(R.string.language_japanese)
  val items = remember(system, chinese, english, japanese) {
    listOf(system, chinese, english, japanese)
  }
  Os4DropdownPreference(
    title = stringResource(R.string.settings_language),
    items = items,
    selectedIndex = AppLanguage.entries.indexOf(language),
    onSelectedIndexChange = { index ->
      val selected = AppLanguage.entries[index]
      language = selected
      localeManager.applicationLocales = LocaleList.forLanguageTags(selected.tag)
    },
  )
}

@Composable
private fun PreviewCachePreference(
  onClearIconCache: () -> Unit,
) {
  val context = LocalContext.current
  val clearedMessage = stringResource(R.string.polish_previews_cleared)
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    BasicComponent(
      title = stringResource(R.string.polish_clear_previews),
      summary = stringResource(R.string.polish_clear_previews_summary),
      onClick = {
        onClearIconCache()
        android.widget.Toast.makeText(context, clearedMessage, android.widget.Toast.LENGTH_SHORT).show()
      },
      onClickLabel = stringResource(R.string.polish_clear_previews),
    )
  }
}

@Composable
private fun AboutCard(showVersion: Boolean, showPackage: Boolean, showApi: Boolean) {
  val context = LocalContext.current
  val appName = stringResource(R.string.app_name)
  val version = stringResource(
    R.string.polish_about_version,
    BuildConfig.VERSION_NAME,
    BuildConfig.VERSION_CODE,
  )
  val platform = stringResource(
    R.string.polish_about_api_value,
    context.applicationInfo.minSdkVersion,
    context.applicationInfo.targetSdkVersion,
  )
  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    if (showVersion) BasicComponent(
      modifier = Modifier.testTag("settings.about-version"),
      title = appName,
      summary = version,
    )
    if (showPackage) BasicComponent(
      title = stringResource(R.string.polish_about_package),
      summary = BuildConfig.APPLICATION_ID,
    )
    if (showApi) BasicComponent(
      title = stringResource(R.string.polish_about_api),
      summary = platform,
    )
  }
}

internal fun settingsQueryHasSpecificTerm(
  query: String,
  specificText: String,
  genericText: String,
): Boolean {
  val terms = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
  if (terms.isEmpty()) return false
  val specific = specificText.lowercase()
  val generic = genericText.lowercase()
  return terms.any { term -> specific.contains(term) && !generic.contains(term) }
}

internal fun settingsSubpageEntryVisible(
  allTermsMatch: Boolean,
  specificTermMatches: Boolean,
  parentRendered: Boolean,
  parentShowsSubpageRow: Boolean,
): Boolean {
  if (!allTermsMatch) return false
  if (!parentRendered) return true
  return specificTermMatches && !parentShowsSubpageRow
}
