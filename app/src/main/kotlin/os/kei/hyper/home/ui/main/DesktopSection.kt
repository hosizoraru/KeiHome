package os.kei.hyper.home.ui.main

import androidx.annotation.StringRes
import os.kei.hyper.home.R

internal enum class DesktopSection(
  val route: String,
  @param:StringRes val title: Int,
  @param:StringRes val summary: Int,
) {
  OVERVIEW("overview", R.string.desktop_home_title, R.string.desktop_overview_summary),
  DOCK("dock", R.string.desktop_dock_title, R.string.desktop_dock_summary),
  APPEARANCE("appearance", R.string.desktop_display_title, R.string.desktop_display_summary),
  DARK_MODE("dark-mode", R.string.desktop_dark_mode_title, R.string.desktop_dark_mode_summary),
  ICONS("icons", R.string.desktop_icons_title, R.string.desktop_icons_summary),
  PERFORMANCE("performance", R.string.desktop_performance_title, R.string.desktop_performance_summary),
  TOOLS("tools", R.string.desktop_tools_title, R.string.desktop_tools_summary),
  NAVIGATION("navigation", R.string.nav_backdrop_title, R.string.nav_backdrop_summary),
  LAUNCHER_SWITCH("launcher-switch", R.string.launcher_switch_title, R.string.launcher_switch_entry_summary);

  val features: List<DesktopFeature> get() = when (this) {
    OVERVIEW, TOOLS, NAVIGATION, DARK_MODE, PERFORMANCE, LAUNCHER_SWITCH -> emptyList()
    DOCK -> listOf(DesktopFeature.DOCK_STYLE, DesktopFeature.PAD_RECENTS, DesktopFeature.DOCK_MATERIAL)
    APPEARANCE -> AppearancePage.entries.flatMap(AppearancePage::features)
    ICONS -> listOf(DesktopFeature.ICON_EFFECTS, DesktopFeature.SPLASH_ICONS)
  }
}

internal enum class DockPage(
  val route: String,
  @param:StringRes val title: Int,
  @param:StringRes val summary: Int,
) {
  PAD_CONTENT(
    "pad-content",
    R.string.pad_dock_content_entry_title,
    R.string.pad_dock_content_entry_summary,
  ),
  FLOATING_TRIGGER(
    "floating-trigger",
    R.string.pad_dock_floating_title,
    R.string.pad_dock_floating_trigger_summary,
  ),
}

internal enum class AppearancePage(
  val route: String,
  @param:StringRes val title: Int,
  @param:StringRes val summary: Int,
) {
  SEARCH("search", R.string.appearance_page_search_title, R.string.appearance_page_search_summary),
  LABELS("labels", R.string.appearance_page_labels_title, R.string.appearance_page_labels_summary),
  ICONS_FOLDERS(
    "icons-folders",
    R.string.appearance_page_icons_folders_title,
    R.string.appearance_page_icons_folders_summary,
  ),
  DRAWER("drawer", R.string.appearance_page_drawer_title, R.string.appearance_page_drawer_summary);

  val features: List<DesktopFeature> get() = when (this) {
    SEARCH -> listOf(DesktopFeature.SEARCH_MATERIAL, DesktopFeature.SEARCH_ACTION)
    LABELS -> listOf(DesktopFeature.LABELS)
    ICONS_FOLDERS -> listOf(DesktopFeature.ICON_SHAPE, DesktopFeature.SMALL_FOLDER_SCALE)
    DRAWER -> listOf(DesktopFeature.DRAWER_BACKGROUND)
  }
}

internal enum class DarkModePage(val route: String, @param:StringRes val title: Int, @param:StringRes val summary: Int) {
  WALLPAPER("wallpaper", R.string.dark_mode_wallpaper_page, R.string.dark_mode_wallpaper_page_summary),
  ICONS("icons", R.string.dark_mode_icons_page, R.string.dark_mode_icons_page_summary),
  SPLASH("splash", R.string.splash_section, R.string.dark_mode_splash_page_summary),
  TOOLS(DesktopSection.TOOLS.route, R.string.desktop_dark_mode_statusbar, R.string.desktop_tools_summary),
}

internal fun DesktopSection?.needsLauncherReport(page: DarkModePage?): Boolean = when (this) {
  DesktopSection.ICONS, DesktopSection.LAUNCHER_SWITCH -> false
  DesktopSection.DARK_MODE -> page == DarkModePage.ICONS
  else -> true
}

internal enum class DesktopFeature {
  DOCK_MATERIAL,
  DOCK_STYLE,
  SEARCH_MATERIAL,
  SEARCH_ACTION,
  LABELS,
  ICON_SHAPE,
  SMALL_FOLDER_SCALE,
  DRAWER_BACKGROUND,
  PAD_RECENTS,
  ICON_EFFECTS,
  SPLASH,
  SPLASH_ICONS,
}
