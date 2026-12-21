package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.DrawerBackgroundChoice
import os.kei.hyper.home.data.LauncherLabelMode
import os.kei.hyper.home.data.SearchCapsuleChoice
import os.kei.hyper.home.data.SearchCapsuleMode
import os.kei.hyper.home.data.SearchGlassStyle
import os.kei.hyper.home.data.SmallFolderScaleChoice
import os.kei.hyper.home.data.SmallFolderScaleOptions
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4BadgePalette
import os.kei.hyper.home.ui.components.Os4InsetDivider
import os.kei.hyper.home.ui.components.Os4NavigationRow
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.Edit
import top.yukonga.miuix.kmp.icon.symbol.Folder
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal enum class AppearanceGroupStatus {
  ERROR,
  RESTART_REQUIRED,
  OUT_OF_SCOPE,
  UNAVAILABLE,
  CHECKING,
  READY,
}

internal fun appearanceGroupStatus(statuses: List<DesktopFeatureStatus>): AppearanceGroupStatus = when {
  statuses.any {
    it == DesktopFeatureStatus.ERROR ||
      it == DesktopFeatureStatus.READ_FAILED ||
      it == DesktopFeatureStatus.TIMED_OUT
  } -> AppearanceGroupStatus.ERROR
  statuses.any { it == DesktopFeatureStatus.RESTART_REQUIRED } -> AppearanceGroupStatus.RESTART_REQUIRED
  statuses.any { it == DesktopFeatureStatus.OUT_OF_SCOPE } -> AppearanceGroupStatus.OUT_OF_SCOPE
  statuses.isNotEmpty() && statuses.all { it == DesktopFeatureStatus.UNAVAILABLE } -> AppearanceGroupStatus.UNAVAILABLE
  statuses.any {
    it == DesktopFeatureStatus.CHECKING ||
      it == DesktopFeatureStatus.LOADING ||
      it == DesktopFeatureStatus.UNKNOWN
  } -> AppearanceGroupStatus.CHECKING
  else -> AppearanceGroupStatus.READY
}

@Composable
internal fun DesktopAppearanceContent(
  model: HomeViewModel,
  page: AppearancePage?,
  onOpen: (AppearancePage) -> Unit,
) {
  DesktopStatusCard(model, DesktopSection.APPEARANCE, page)
  when (page) {
    null -> DesktopAppearanceOverview(model, onOpen)
    AppearancePage.SEARCH -> {
      SearchGlassSettingsCard(model)
      SearchCapsuleSettingsCard(model)
    }
    AppearancePage.LABELS -> {
      LauncherLabelSettingsCard(model, grouped = true)
    }
    AppearancePage.ICONS_FOLDERS -> {
      AppearanceSettingsGroup(R.string.appearance_icon_shape_group) {
        LauncherIconShapeSettingsCard(model)
      }
      AppearanceSettingsGroup(R.string.appearance_folder_scale_group) {
        SmallFolderScaleSettingsCard(model)
      }
    }
    AppearancePage.DRAWER -> {
      DrawerBackgroundSettingsCard(model)
    }
  }
}

@Composable
private fun AppearanceSettingsGroup(
  title: Int,
  content: @Composable () -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    SmallTitle(stringResource(title), modifier = Modifier.semantics { heading() })
    content()
  }
}

@Composable
private fun DesktopAppearanceOverview(
  model: HomeViewModel,
  onOpen: (AppearancePage) -> Unit,
) {
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val glass by model.launcherGlass.state.collectAsStateWithLifecycle()
  val searchCapsule by model.searchCapsule.state.collectAsStateWithLifecycle()
  val labels by model.launcherLabels.state.collectAsStateWithLifecycle()
  val smallFolderScale by model.smallFolderScale.state.collectAsStateWithLifecycle()
  val drawerBackground by model.drawerBackground.state.collectAsStateWithLifecycle()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val scopeChecking = framework.desktopScopeChecking()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val labelsInScope = framework.launcherLabelsInScope()
  val glassInScope = framework.launcherGlassInScope()
  val activeReport = desktopRuntimeReport(runtime, now, version)
  val effectiveOptions = if (activeReport != null) {
    LauncherRuntimeCapabilities.supportedAppearance(labels.options, activeReport.launcherCapabilities ?: 0)
  } else {
    labels.options
  }

  fun rawStatus(feature: DesktopFeature): DesktopFeatureStatus =
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else when (feature) {
      DesktopFeature.SEARCH_MATERIAL ->
        desktopSearchGlassStatus(glass, runtime, glassInScope, now, version, scopeChecking)
      DesktopFeature.SEARCH_ACTION ->
        desktopSearchCapsuleStatus(searchCapsule, runtime, labelsInScope, now, version, scopeChecking, launcherNeedsRestart)
      DesktopFeature.LABELS ->
        desktopLabelStatus(labels, runtime, labelsInScope, now, version, scopeChecking)
      DesktopFeature.ICON_SHAPE ->
        desktopIconShapeStatus(labels, runtime, labelsInScope, now, version, scopeChecking)
      DesktopFeature.SMALL_FOLDER_SCALE ->
        desktopSmallFolderScaleStatus(smallFolderScale, runtime, labelsInScope, now, version, scopeChecking, launcherNeedsRestart)
      DesktopFeature.DRAWER_BACKGROUND ->
        desktopDrawerBackgroundStatus(drawerBackground, runtime, labelsInScope, now, version, scopeChecking, launcherNeedsRestart)
      else -> DesktopFeatureStatus.UNAVAILABLE
    }

  Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
    AppearancePage.entries.forEachIndexed { index, target ->
      if (index > 0) Os4InsetDivider()
      val (icon, tint) = when (target) {
        AppearancePage.SEARCH -> MiuixIcons.Symbol.Search.toCachedImageVector() to Os4BadgePalette.Blue
        AppearancePage.LABELS -> MiuixIcons.Symbol.Edit.toCachedImageVector() to Os4BadgePalette.Purple
        AppearancePage.ICONS_FOLDERS -> MiuixIcons.Symbol.Folder.toCachedImageVector() to Os4BadgePalette.Orange
        AppearancePage.DRAWER -> MiuixIcons.Symbol.GridView.toCachedImageVector() to Os4BadgePalette.Teal
      }
      val groupStatus = appearanceGroupStatus(target.features.map(::rawStatus))
      val (badgeText, badgeTint) = appearanceRowBadge(
        page = target,
        groupStatus = groupStatus,
        defaultTint = tint,
        searchStyle = glass.savedSearch.takeIf { rawStatus(DesktopFeature.SEARCH_MATERIAL) != DesktopFeatureStatus.UNAVAILABLE },
        searchCapsule = searchCapsule.saved.takeIf { rawStatus(DesktopFeature.SEARCH_ACTION) != DesktopFeatureStatus.UNAVAILABLE },
        labelMode = labels.saved.takeIf { rawStatus(DesktopFeature.LABELS) != DesktopFeatureStatus.UNAVAILABLE },
        effectiveAppearanceOptions = effectiveOptions,
        smallFolderScale = smallFolderScale.saved.takeIf { rawStatus(DesktopFeature.SMALL_FOLDER_SCALE) != DesktopFeatureStatus.UNAVAILABLE },
        drawerBackground = drawerBackground.saved.takeIf { rawStatus(DesktopFeature.DRAWER_BACKGROUND) != DesktopFeatureStatus.UNAVAILABLE },
      )
      Os4NavigationRow(
        title = stringResource(target.title),
        summary = stringResource(target.summary),
        icon = icon,
        tint = tint,
        badgeText = badgeText,
        badgeTint = badgeTint,
        modifier = Modifier.testTag("desktop.appearance.open.${target.route}"),
        onClick = { onOpen(target) },
      )
    }
  }
}

@Composable
private fun appearanceRowBadge(
  page: AppearancePage,
  groupStatus: AppearanceGroupStatus,
  defaultTint: Color,
  searchStyle: SearchGlassStyle?,
  searchCapsule: SearchCapsuleChoice?,
  labelMode: LauncherLabelMode?,
  effectiveAppearanceOptions: Int,
  smallFolderScale: SmallFolderScaleChoice?,
  drawerBackground: DrawerBackgroundChoice?,
): Pair<String?, Color> = when (groupStatus) {
  AppearanceGroupStatus.ERROR ->
    stringResource(R.string.desktop_status_error) to MiuixTheme.colorScheme.error
  AppearanceGroupStatus.RESTART_REQUIRED ->
    stringResource(R.string.desktop_perf_status_restart_pill) to Os4BadgePalette.Warning
  AppearanceGroupStatus.OUT_OF_SCOPE ->
    stringResource(R.string.desktop_status_not_ready) to Os4BadgePalette.Warning
  AppearanceGroupStatus.UNAVAILABLE ->
    stringResource(R.string.desktop_status_unavailable) to MiuixTheme.colorScheme.onSurfaceSecondary
  AppearanceGroupStatus.CHECKING ->
    null to defaultTint
  AppearanceGroupStatus.READY -> when (page) {
    AppearancePage.SEARCH -> {
      val materialCustomized = searchStyle != null && searchStyle != SearchGlassStyle.FOLLOW_DOCK
      val actionCustomized = searchCapsule != null && when (searchCapsule.mode) {
        SearchCapsuleMode.SYSTEM -> false
        SearchCapsuleMode.GLOBAL_SEARCH -> true
        SearchCapsuleMode.CUSTOM_APP -> searchCapsule.nativeEnabled
      }
      val text = when {
        materialCustomized && actionCustomized -> stringResource(R.string.appearance_customized_count, 2)
        materialCustomized -> stringResource(
          when (searchStyle) {
            SearchGlassStyle.SYSTEM -> R.string.launcher_glass_system
            SearchGlassStyle.LIGHT -> R.string.launcher_glass_light
            SearchGlassStyle.DARK -> R.string.launcher_glass_dark
            SearchGlassStyle.FOLLOW_DOCK -> R.string.search_glass_follow_dock
          },
        )
        actionCustomized -> stringResource(
          if (searchCapsule.mode == SearchCapsuleMode.GLOBAL_SEARCH) R.string.search_capsule_status_global
          else R.string.search_capsule_status_custom,
        )
        else -> null
      }
      text to defaultTint
    }
    AppearancePage.LABELS -> {
      val modeCustomized = labelMode != null && labelMode != LauncherLabelMode.NATIVE
      val extraChanges = countCustomizedLabelOptions(effectiveAppearanceOptions)
      val total = (if (modeCustomized) 1 else 0) + extraChanges
      val text = when {
        total == 0 -> null
        modeCustomized && extraChanges == 0 -> stringResource(
          if (labelMode == LauncherLabelMode.MARQUEE) R.string.launcher_labels_marquee
          else R.string.launcher_labels_two_lines,
        )
        else -> stringResource(R.string.appearance_customized_count, total)
      }
      text to defaultTint
    }
    AppearancePage.ICONS_FOLDERS -> {
      val shapeChanges = countCustomizedIconShapeOptions(effectiveAppearanceOptions)
      val adaptive = (effectiveAppearanceOptions shr 2 and 1) != 0
      val scalePct = smallFolderScale?.scalePercent
      val scaleCustomized = scalePct != null && scalePct != SmallFolderScaleOptions.DEFAULT_PCT
      val total = shapeChanges + (if (scaleCustomized) 1 else 0)
      val text = when {
        total == 0 -> null
        total > 1 -> stringResource(R.string.appearance_customized_count, total)
        scaleCustomized -> stringResource(R.string.small_folder_scale_percent, scalePct)
        adaptive -> stringResource(R.string.appearance_default_mask)
        else -> stringResource(R.string.appearance_keep_shape)
      }
      text to defaultTint
    }
    AppearancePage.DRAWER -> {
      val text = drawerBackground?.let { saved ->
        when {
          saved.unlockBlur && saved.blurRadiusDp > 0 ->
            stringResource(R.string.drawer_bg_status_unlocked_radius, saved.blurRadiusDp)
          saved.unlockBlur -> stringResource(R.string.drawer_bg_status_unlocked)
          saved.blurRadiusDp > 0 -> stringResource(R.string.drawer_bg_radius_dp, saved.blurRadiusDp)
          else -> null
        }
      }
      text to defaultTint
    }
  }
}
