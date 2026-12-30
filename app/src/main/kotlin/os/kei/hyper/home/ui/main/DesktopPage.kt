package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.CachedLauncherSlot
import os.kei.hyper.home.data.LauncherGlassStyle
import os.kei.hyper.home.data.LauncherLabelMode
import os.kei.hyper.home.data.LauncherSwitchStore
import os.kei.hyper.home.data.OpenMiuiHomeSettingsTarget
import os.kei.hyper.home.data.OpenMiuiHomeSupport
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4DialogButton
import os.kei.hyper.home.ui.components.Os4DisclosureContent
import os.kei.hyper.home.ui.components.Os4DisclosureHeader
import os.kei.hyper.home.ui.components.Os4TrailingChevron
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassDialogButtonRole
import top.yukonga.miuix.kmp.icon.MiuixIcons
import os.kei.hyper.home.ui.components.toCachedImageVector
import top.yukonga.miuix.kmp.icon.symbol.SunFill
import top.yukonga.miuix.kmp.icon.symbol.FullScreen
import top.yukonga.miuix.kmp.icon.symbol.GridView
import top.yukonga.miuix.kmp.icon.symbol.HomeFill
import top.yukonga.miuix.kmp.icon.symbol.Item
import top.yukonga.miuix.kmp.icon.symbol.Refresh
import top.yukonga.miuix.kmp.icon.symbol.Rocket
import top.yukonga.miuix.kmp.icon.symbol.Search
import top.yukonga.miuix.kmp.icon.symbol.Wallpaper
import top.yukonga.miuix.kmp.theme.MiuixTheme

private data class DesktopEngineSummary(
  val standaloneInstalled: Boolean = false,
  val openSlot: CachedLauncherSlot? = null,
  val revertedAfterReboot: Boolean = false,
  val openHomeSettings: List<OpenMiuiHomeSettingsTarget> = emptyList(),
)

private val OpenMiuiHomeCompatibleSections = setOf(
  DesktopSection.DARK_MODE,
  DesktopSection.ICONS,
  DesktopSection.NAVIGATION,
)

@Composable
internal fun DesktopPage(
  model: HomeViewModel,
  onOpenSection: (String) -> Unit,
  showLauncherSwitch: Boolean = true,
) {
  val isTabletDevice = remember { isTabletLauncherDevice() }
  val framework by model.framework.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val switchOp by model.launcherSwitchOp.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val appContext = context.applicationContext
  val lifecycle = LocalLifecycleOwner.current.lifecycle
  val openMiuiHomeActive = framework.snapshot?.openMiuiHomeActive == true
  val launcherVersion by rememberLauncherVersionLabel(
    refreshes[5]?.completedAt,
    framework.snapshot?.activeLauncherPackage,
    framework.snapshot?.openMiuiHomeActive,
  )
  val engineSummary by produceState(
    initialValue = DesktopEngineSummary(),
    appContext,
    lifecycle,
    openMiuiHomeActive,
    switchOp.lastOutcome,
    showLauncherSwitch,
  ) {
    if (!showLauncherSwitch) {
      value = DesktopEngineSummary()
      return@produceState
    }
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
      value = withContext(Dispatchers.IO) {
        val store = LauncherSwitchStore.readSnapshot(appContext)
        val env = OpenMiuiHomeSupport.inspectEnvironment(appContext)
        val bootCount = LauncherSwitchStore.currentBootCount(appContext)
        val reverted = LauncherSwitchStore.isRevertedAfterReboot(store, env, bootCount)
        val settings = if (openMiuiHomeActive || env.isOpenMiuiHomeActive) {
          OpenMiuiHomeSupport.resolveOpenMiuiHomeSettings(appContext.packageManager)
        } else emptyList()
        DesktopEngineSummary(
          standaloneInstalled = env.standalone != null,
          openSlot = store.openMiuiHomeSlot,
          revertedAfterReboot = reverted,
          openHomeSettings = settings,
        )
      }
      awaitCancellation()
    }
  }
  var pausedExpanded by rememberSaveable { mutableStateOf(false) }

  @Composable
  fun desktopSectionRow(section: DesktopSection) {
    val (icon, tint) = when (section) {
      DesktopSection.DOCK -> MiuixIcons.Symbol.HomeFill.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Blue
      DesktopSection.APPEARANCE -> MiuixIcons.Symbol.Wallpaper.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Purple
      DesktopSection.DARK_MODE -> MiuixIcons.Symbol.SunFill.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Indigo
      DesktopSection.ICONS -> MiuixIcons.Symbol.Item.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Pink
      DesktopSection.PERFORMANCE -> MiuixIcons.Symbol.Rocket.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Orange
      DesktopSection.NAVIGATION -> MiuixIcons.Symbol.FullScreen.toCachedImageVector() to os.kei.hyper.home.ui.components.Os4BadgePalette.Teal
      else -> actionIcon(PageActionIcon.PACKS) to MiuixTheme.colorScheme.primary
    }
    val summaryRes = if (section == DesktopSection.DOCK && isTabletDevice) {
      R.string.desktop_dock_tablet_summary
    } else {
      section.summary
    }
    os.kei.hyper.home.ui.components.Os4NavigationRow(
      title = stringResource(section.title),
      summary = stringResource(summaryRes),
      icon = icon,
      tint = tint,
      modifier = Modifier.testTag("desktop.open.${section.route}"),
      onClick = { onOpenSection(section.route) },
    )
  }

  @Composable
  fun launcherSwitchCard() {
    val openVersion = engineSummary.openSlot?.let {
      OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel(it.versionName, it.versionCode, it.vcsRevision)
    }
    val switchSummary = when {
      openMiuiHomeActive && !launcherVersion.isNullOrBlank() ->
        stringResource(R.string.launcher_switch_entry_active_version_summary, launcherVersion!!)
      openMiuiHomeActive -> stringResource(R.string.launcher_switch_entry_active_summary)
      openVersion != null -> stringResource(R.string.launcher_switch_entry_ready_summary, openVersion)
      engineSummary.standaloneInstalled -> stringResource(R.string.launcher_switch_entry_standalone_summary)
      else -> stringResource(R.string.launcher_switch_entry_summary)
    }
    Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
      os.kei.hyper.home.ui.components.Os4NavigationRow(
        title = stringResource(R.string.launcher_switch_title),
        summary = switchSummary,
        icon = MiuixIcons.Symbol.Refresh.toCachedImageVector(),
        tint = os.kei.hyper.home.ui.components.Os4BadgePalette.Green,
        modifier = Modifier.testTag("desktop.open.${DesktopSection.LAUNCHER_SWITCH.route}"),
        onClick = { onOpenSection(DesktopSection.LAUNCHER_SWITCH.route) },
      )
    }
  }

  Column(Modifier.fillMaxWidth().testTag("desktop.settings"),
    verticalArrangement = Arrangement.spacedBy(12.dp)) {
    DesktopConnectionCard(model)

    if (showLauncherSwitch && !openMiuiHomeActive && engineSummary.revertedAfterReboot) {
      val openVersion = engineSummary.openSlot?.let {
        OpenMiuiHomeSupport.formatOpenMiuiHomeBuildLabel(it.versionName, it.versionCode, it.vcsRevision)
      }
      if (openVersion != null) {
        Card(Modifier.fillMaxWidth().testTag("desktop.reboot_revert"), insideMargin = PaddingValues(16.dp)) {
          Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
              text = stringResource(R.string.launcher_switch_reboot_inline_summary, openVersion),
              style = MiuixTheme.textStyles.body2,
              color = MiuixTheme.colorScheme.onSurfaceSecondary,
            )
            Os4DialogButton(
              text = stringResource(R.string.launcher_switch_action_restore_open),
              modifier = Modifier.fillMaxWidth().testTag("desktop.reboot_revert.restore"),
              role = GlassDialogButtonRole.Primary,
              onClick = { onOpenSection(DesktopSection.LAUNCHER_SWITCH.route) },
            )
          }
        }
      }
    }

    val allSections = DesktopSection.entries.filter {
      it != DesktopSection.OVERVIEW && it != DesktopSection.TOOLS && it != DesktopSection.LAUNCHER_SWITCH
    }
    if (openMiuiHomeActive && showLauncherSwitch) {
      // Elevate engine console right below the connection hero while OpenMiuiHome is running.
      launcherSwitchCard()

      val activeSections = allSections.filter { it in OpenMiuiHomeCompatibleSections }
      SmallTitle(
        stringResource(R.string.launcher_switch_desktop_active_section),
        modifier = Modifier.semantics { heading() },
      )
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        activeSections.forEachIndexed { index, section ->
          if (index > 0) os.kei.hyper.home.ui.components.Os4InsetDivider()
          desktopSectionRow(section)
        }
      }

      if (engineSummary.openHomeSettings.isNotEmpty()) {
        SmallTitle(
          stringResource(R.string.launcher_switch_desktop_open_settings_section),
          modifier = Modifier.semantics { heading() },
        )
        Card(Modifier.fillMaxWidth().testTag("desktop.open_miui_home.settings"), insideMargin = PaddingValues(0.dp)) {
          engineSummary.openHomeSettings.forEachIndexed { index, target ->
            if (index > 0) os.kei.hyper.home.ui.components.Os4InsetDivider()
            val (titleRes, summaryRes, icon, tint) = when (target.id) {
              "home" -> Quadruple(
                R.string.launcher_switch_desktop_open_setting_home,
                R.string.launcher_switch_desktop_open_setting_home_summary,
                MiuixIcons.Symbol.HomeFill.toCachedImageVector(),
                os.kei.hyper.home.ui.components.Os4BadgePalette.Green,
              )
              "icons" -> Quadruple(
                R.string.launcher_switch_desktop_open_setting_icons,
                R.string.launcher_switch_desktop_open_setting_icons_summary,
                MiuixIcons.Symbol.Item.toCachedImageVector(),
                os.kei.hyper.home.ui.components.Os4BadgePalette.Blue,
              )
              "drawer" -> Quadruple(
                R.string.launcher_switch_desktop_open_setting_drawer,
                R.string.launcher_switch_desktop_open_setting_drawer_summary,
                MiuixIcons.Symbol.GridView.toCachedImageVector(),
                os.kei.hyper.home.ui.components.Os4BadgePalette.Purple,
              )
              else -> Quadruple(
                R.string.launcher_switch_desktop_open_setting_search,
                R.string.launcher_switch_desktop_open_setting_search_summary,
                MiuixIcons.Symbol.Search.toCachedImageVector(),
                os.kei.hyper.home.ui.components.Os4BadgePalette.Teal,
              )
            }
            os.kei.hyper.home.ui.components.Os4NavigationRow(
              title = stringResource(titleRes),
              summary = stringResource(summaryRes),
              icon = icon,
              tint = tint,
              modifier = Modifier.testTag("desktop.open_miui_home.setting.${target.id}"),
              onClick = {
                val _ = runCatching {
                  context.startActivity(OpenMiuiHomeSupport.createOpenMiuiHomeSettingsIntent(target.action))
                }
              },
            )
          }
        }
      }

      val pausedSections = allSections.filterNot { it in OpenMiuiHomeCompatibleSections }
      Card(Modifier.fillMaxWidth().os4ContentSize().testTag("desktop.paused_stock_sections"), insideMargin = PaddingValues(0.dp)) {
        Os4DisclosureHeader(
          title = stringResource(R.string.launcher_switch_desktop_paused_title),
          summary = stringResource(R.string.launcher_switch_desktop_paused_summary),
          expanded = pausedExpanded,
          actionLabel = stringResource(R.string.launcher_switch_desktop_paused_title),
          stateLabel = stringResource(R.string.launcher_switch_desktop_paused_title),
          onToggle = { pausedExpanded = !pausedExpanded },
          modifier = Modifier.testTag("desktop.paused_stock_sections.toggle"),
        )
        Os4DisclosureContent(expanded = pausedExpanded) {
          pausedSections.forEach { section ->
            os.kei.hyper.home.ui.components.Os4InsetDivider()
            desktopSectionRow(section)
          }
        }
      }
    } else {
      Card(Modifier.fillMaxWidth(), insideMargin = PaddingValues(0.dp)) {
        allSections.forEachIndexed { index, section ->
          if (index > 0) os.kei.hyper.home.ui.components.Os4InsetDivider()
          desktopSectionRow(section)
        }
      }
      if (showLauncherSwitch) {
        launcherSwitchCard()
      }
    }
  }
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

private data class DesktopStatusEntry(
  val feature: DesktopFeature, val title: Int, val value: String,
  val status: DesktopFeatureStatus, val capability: Boolean?,
)

@Composable
internal fun DesktopStatusCard(
  model: HomeViewModel,
  section: DesktopSection,
  appearancePage: AppearancePage? = null,
) {
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val dock by model.dockGlass.state.collectAsStateWithLifecycle()
  val padDock by model.padDock.state.collectAsStateWithLifecycle()
  val padRecents by model.padRecents.state.collectAsStateWithLifecycle()
  val smallFolderScale by model.smallFolderScale.state.collectAsStateWithLifecycle()
  val drawerBackground by model.drawerBackground.state.collectAsStateWithLifecycle()
  val searchCapsule by model.searchCapsule.state.collectAsStateWithLifecycle()
  val labels by model.launcherLabels.state.collectAsStateWithLifecycle()
  val glass by model.launcherGlass.state.collectAsStateWithLifecycle()
  val effects by model.themeEffects.collectAsStateWithLifecycle()
  val splash by model.splashAppearance.collectAsStateWithLifecycle()
  val splashIcons by model.splashIcons.state.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val scopeChecking = framework.desktopScopeChecking()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val isTabletDevice = remember { isTabletLauncherDevice() }
  val dockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DOCK)
  val padDockSupported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_DOCK)
  val isTabletLauncher = isTabletDockLauncher(
    tabletDevice = isTabletDevice,
    scopeChecking = scopeChecking,
    dockSupported = dockSupported,
    padDockSupported = padDockSupported,
    launcherNeedsRestart = launcherNeedsRestart,
  )
  val runningPadActive = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() == true
  val dockModeLoaded = (dock.saved != null || dock.unavailable) && (padDock.saved != null || padDock.unavailable)
  val selectedDockMode = when {
    (padDock.pending ?: padDock.saved)?.enabled == true -> DockMode.PAD_DOCK
    (dock.pending ?: dock.saved)?.enabled == true -> DockMode.GLASS_PLATE
    else -> DockMode.NATIVE
  }
  val showDockMaterial = isTabletLauncher || !dockModeLoaded || selectedDockMode != DockMode.NATIVE || runningPadActive
  val visibleFeatures = when (section) {
    DesktopSection.DOCK -> section.features.filter { feature ->
      when (feature) {
        DesktopFeature.DOCK_STYLE -> !isTabletLauncher || isTabletDevice
        DesktopFeature.PAD_RECENTS -> !isTabletDevice
        DesktopFeature.DOCK_MATERIAL -> showDockMaterial
        else -> true
      }
    }
    DesktopSection.APPEARANCE -> appearancePage?.features ?: section.features
    else -> section.features
  }
  val activeReport = desktopRuntimeReport(runtime, now, version)
  val effectiveAppearanceOptions = if (activeReport != null) {
    LauncherRuntimeCapabilities.supportedAppearance(labels.options, activeReport.launcherCapabilities ?: 0)
  } else {
    labels.options
  }
  val glassLabels = listOf(R.string.launcher_glass_system, R.string.launcher_glass_light, R.string.launcher_glass_dark)
  val searchChoice = glass.saved?.let { saved -> glass.savedSearch?.let { search ->
    os.kei.hyper.home.data.LauncherGlassChoice(saved, search)
  } }
  val entries = visibleFeatures.map { feature ->
    val raw = when (feature) {
      DesktopFeature.DOCK_MATERIAL -> DesktopStatusEntry(feature, R.string.desktop_glass_status_title,
        stringResource(glass.saved?.let { glassLabels[it.ordinal] } ?: R.string.theme_effects_loading),
        desktopGlassStatus(glass, runtime, framework.launcherGlassInScope(), now, version, scopeChecking),
        desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.GLASS))
      DesktopFeature.DOCK_STYLE -> if (isTabletDevice) {
        val value = padDock.saved?.recentCount?.let { padDockRecentCountLabel(it) }
          ?: stringResource(R.string.theme_effects_loading)
        val status = desktopPadDockStatus(
          padDock, runtime, framework.dockGlassInScope(), now, version,
          scopeChecking = scopeChecking, launcherNeedsRestart = launcherNeedsRestart, isTabletDevice = true,
        )
        DesktopStatusEntry(feature, R.string.pad_dock_recent_title, value, status, padDockSupported)
      } else {
        val padActive = padDock.saved?.enabled == true
        val padRestart = padDockRequiresRestart(padDock.saved, runtime, now, version, launcherNeedsRestart)
        val usePadTrack = padActive || padRestart || padDock.failed || padDock.saving
        val value = when {
          padActive && padDock.saved?.floatingDock == true -> stringResource(R.string.desktop_dock_pad_floating)
          padActive -> stringResource(R.string.desktop_dock_pad_short)
          !dockModeLoaded -> stringResource(R.string.theme_effects_loading)
          dock.saved?.enabled == true -> stringResource(
            R.string.desktop_dock_glass_plate_value,
            stringResource(dock.saved!!.cornerStyle.shortLabelResource),
          )
          else -> stringResource(R.string.dock_mode_native)
        }
        val status = when {
          usePadTrack -> desktopPadDockStatus(padDock, runtime, framework.dockGlassInScope(), now, version, scopeChecking, launcherNeedsRestart)
          !dockModeLoaded && !scopeChecking && !dock.failed && !dock.saving -> DesktopFeatureStatus.LOADING
          else -> desktopDockStatus(dock, runtime, framework.dockGlassInScope(), now, version, scopeChecking)
        }
        val capability = if (usePadTrack) padDockSupported else dockSupported
        DesktopStatusEntry(feature, R.string.desktop_dock_status_title, value, status, capability)
      }
      DesktopFeature.SEARCH_MATERIAL -> DesktopStatusEntry(feature, R.string.search_glass_title,
        stringResource(when (glass.savedSearch) {
          os.kei.hyper.home.data.SearchGlassStyle.FOLLOW_DOCK -> R.string.search_glass_follow_dock
          os.kei.hyper.home.data.SearchGlassStyle.SYSTEM -> R.string.launcher_glass_system
          os.kei.hyper.home.data.SearchGlassStyle.LIGHT -> R.string.launcher_glass_light
          os.kei.hyper.home.data.SearchGlassStyle.DARK -> R.string.launcher_glass_dark
          null -> R.string.theme_effects_loading
        }), desktopSearchGlassStatus(glass, runtime, framework.launcherGlassInScope(), now, version, scopeChecking),
        desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.GLASS_PAIR))
      DesktopFeature.SEARCH_ACTION -> DesktopStatusEntry(feature, R.string.desktop_search_capsule_status_title,
        stringResource(when (searchCapsule.saved?.mode) {
          os.kei.hyper.home.data.SearchCapsuleMode.GLOBAL_SEARCH -> R.string.search_capsule_status_global
          os.kei.hyper.home.data.SearchCapsuleMode.CUSTOM_APP ->
            if (searchCapsule.saved?.nativeEnabled == true) R.string.search_capsule_status_custom
            else R.string.search_capsule_status_default
          os.kei.hyper.home.data.SearchCapsuleMode.SYSTEM -> R.string.search_capsule_status_default
          null -> R.string.theme_effects_loading
        }), desktopSearchCapsuleStatus(
          searchCapsule, runtime, framework.launcherLabelsInScope(), now, version, scopeChecking, launcherNeedsRestart,
        ),
        desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.SEARCH_CAPSULE))
      DesktopFeature.LABELS -> {
        val extraLabelChanges = countCustomizedLabelOptions(effectiveAppearanceOptions)
        val labelValue = when (val mode = labels.saved) {
          null -> stringResource(R.string.theme_effects_loading)
          LauncherLabelMode.NATIVE ->
            if (extraLabelChanges > 0) stringResource(R.string.appearance_customized_count, extraLabelChanges)
            else stringResource(R.string.launcher_labels_native)
          LauncherLabelMode.MARQUEE ->
            if (extraLabelChanges > 0) stringResource(R.string.appearance_customized_count, extraLabelChanges + 1)
            else stringResource(R.string.launcher_labels_marquee)
          LauncherLabelMode.TWO_LINES ->
            if (extraLabelChanges > 0) stringResource(R.string.appearance_customized_count, extraLabelChanges + 1)
            else stringResource(R.string.launcher_labels_two_lines)
        }
        DesktopStatusEntry(
          feature,
          R.string.desktop_labels_status_title,
          labelValue,
          desktopLabelStatus(labels, runtime, framework.launcherLabelsInScope(), now, version, scopeChecking),
          desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.LABELS),
        )
      }
      DesktopFeature.ICON_SHAPE -> {
        val adaptive = (effectiveAppearanceOptions shr 2 and 1) != 0
        val big = (effectiveAppearanceOptions shr 3 and 1) != 0
        val shapeValue = when {
          labels.saved == null -> stringResource(R.string.theme_effects_loading)
          adaptive && big -> stringResource(R.string.appearance_customized_count, 2)
          adaptive -> stringResource(R.string.appearance_default_mask)
          big -> stringResource(R.string.appearance_keep_shape)
          else -> stringResource(R.string.launcher_labels_native)
        }
        DesktopStatusEntry(
          feature,
          R.string.desktop_icon_shape_status_title,
          shapeValue,
          desktopIconShapeStatus(labels, runtime, framework.launcherLabelsInScope(), now, version, scopeChecking),
          desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.APPEARANCE),
        )
      }
      DesktopFeature.SMALL_FOLDER_SCALE -> DesktopStatusEntry(feature, R.string.desktop_small_folder_status_title,
        smallFolderScale.saved?.let { saved ->
          if (saved.scalePercent == os.kei.hyper.home.data.SmallFolderScaleOptions.DEFAULT_PCT) {
            stringResource(R.string.pad_recents_status_default)
          } else {
            stringResource(R.string.small_folder_scale_percent, saved.scalePercent)
          }
        } ?: stringResource(R.string.theme_effects_loading),
        desktopSmallFolderScaleStatus(
          smallFolderScale, runtime, framework.launcherLabelsInScope(), now, version, scopeChecking, launcherNeedsRestart,
        ),
        desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE))
      DesktopFeature.DRAWER_BACKGROUND -> DesktopStatusEntry(feature, R.string.desktop_drawer_bg_status_title,
        drawerBackground.saved?.let { saved ->
          when {
            saved.unlockBlur && saved.blurRadiusDp > 0 ->
              stringResource(R.string.drawer_bg_status_unlocked_radius, saved.blurRadiusDp)
            saved.unlockBlur -> stringResource(R.string.drawer_bg_status_unlocked)
            saved.blurRadiusDp > 0 -> stringResource(R.string.drawer_bg_radius_dp, saved.blurRadiusDp)
            else -> stringResource(R.string.drawer_bg_status_default)
          }
        } ?: stringResource(R.string.theme_effects_loading),
        desktopDrawerBackgroundStatus(
          drawerBackground, runtime, framework.launcherLabelsInScope(), now, version, scopeChecking, launcherNeedsRestart,
        ),
        desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DRAWER_BACKGROUND))
      DesktopFeature.PAD_RECENTS -> DesktopStatusEntry(feature, R.string.desktop_pad_recents_status_title,
        stringResource(when (padRecents.saved?.enabled) {
          true -> R.string.pad_recents_status_pad
          false -> R.string.pad_recents_status_default
          null -> R.string.theme_effects_loading
        }), desktopPadRecentsStatus(padRecents, runtime, framework.dockGlassInScope(), now, version, scopeChecking, launcherNeedsRestart),
        desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_RECENTS))
      DesktopFeature.ICON_EFFECTS -> DesktopStatusEntry(feature, R.string.theme_effects_title,
        stringResource(if (effects.savedChoice == true) R.string.dashboard_on else R.string.dashboard_off),
        desktopStoredStatus(effects, framework.themeEffectsInScope(), scopeChecking), true)
      DesktopFeature.SPLASH_ICONS -> DesktopStatusEntry(feature, R.string.splash_icons_title,
        stringResource(if (splashIcons.savedChoice == true) R.string.dashboard_on else R.string.dashboard_off),
        desktopStoredStatus(splashIcons, framework.splashAppearanceInScope(), scopeChecking), true)
      DesktopFeature.SPLASH -> DesktopStatusEntry(feature, R.string.splash_adapt,
        stringResource(if (splash.savedChoice == true) R.string.dashboard_on else R.string.dashboard_off),
        desktopStoredStatus(splash, framework.splashAppearanceInScope(), scopeChecking), true)
    }
    val choiceKey: Any? = when (feature) {
      DesktopFeature.DOCK_MATERIAL -> glass.pending ?: glass.saved
      DesktopFeature.DOCK_STYLE -> if (isTabletDevice) {
        padDock.pending ?: padDock.saved
      } else {
        (dock.pending ?: dock.saved) to (padDock.pending ?: padDock.saved)
      }
      DesktopFeature.SEARCH_MATERIAL -> searchChoice
      DesktopFeature.SEARCH_ACTION -> searchCapsule.pending ?: searchCapsule.saved
      DesktopFeature.LABELS -> (labels.pending ?: labels.saved) to (labels.pendingOptions ?: labels.options)
      DesktopFeature.ICON_SHAPE -> (labels.pendingOptions ?: labels.options) and ICON_SHAPE_OPTIONS_MASK
      DesktopFeature.SMALL_FOLDER_SCALE -> smallFolderScale.pending ?: smallFolderScale.saved
      DesktopFeature.DRAWER_BACKGROUND -> drawerBackground.pending ?: drawerBackground.saved
      DesktopFeature.PAD_RECENTS -> padRecents.pending ?: padRecents.saved
      else -> null
    }
    raw.copy(status = rememberDesktopOperationStatus(
      if (framework.readFailed) DesktopFeatureStatus.READ_FAILED else raw.status, choiceKey, refreshes[5]))
  }
  val statuses = entries.map { it.status }
  val sync = desktopSyncSummary(statuses, entries.map { it.capability })
  val allUnsupported = entries.all { it.capability == false && it.status == DesktopFeatureStatus.UNAVAILABLE }
  val compatibilityUnknown = statuses.any { it == DesktopFeatureStatus.UNKNOWN }
  val restartRequired = DesktopFeatureStatus.RESTART_REQUIRED in statuses
  val tone = desktopAggregateTone(statuses, sync.ready, allUnsupported)
  val storedOnly = section == DesktopSection.ICONS
  val statusTag = if (section == DesktopSection.APPEARANCE && appearancePage != null) {
    "desktop.status.${section.route}.${appearancePage.route}"
  } else {
    "desktop.status.${section.route}"
  }
  if (framework.snapshot?.openMiuiHomeActive == true && !storedOnly) {
    StatusOverviewCard(
      title = stringResource(R.string.launcher_switch_desktop_section_paused_title),
      summary = stringResource(R.string.launcher_switch_desktop_section_paused_summary),
      details = emptyList(),
      tone = StatusTone.READY,
      onRefresh = { model.refresh(5, section, appearancePage = appearancePage) },
      modifier = Modifier.testTag(statusTag),
    )
    return
  }
  StatusOverviewCard(title = stringResource(when {
    tone == StatusTone.ERROR -> R.string.desktop_error_title
    tone == StatusTone.CHECKING -> if (DesktopFeatureStatus.CHECKING in statuses)
      R.string.desktop_status_checking else R.string.theme_effects_loading
    restartRequired -> R.string.desktop_restart_required_title
    storedOnly && sync.ready -> R.string.desktop_saved_title
    sync.ready -> R.string.desktop_ready_title
    allUnsupported -> R.string.desktop_compatibility_title
    else -> R.string.desktop_pending_title
  }), summary = stringResource(when {
    tone == StatusTone.CHECKING -> R.string.theme_effects_loading
    restartRequired -> R.string.desktop_restart_required_summary
    allUnsupported -> R.string.desktop_no_supported_settings
    compatibilityUnknown -> R.string.desktop_compatibility_pending
    storedOnly -> R.string.desktop_stored_count
    else -> R.string.desktop_synced_count
  }, sync.accepted, sync.supported), details = emptyList(), tone = tone,
    onRefresh = { model.refresh(5, section, appearancePage = appearancePage) }, modifier = Modifier.testTag(statusTag),
    badgeContent = {
      entries.forEach { entry ->
        val value = if (storedOnly && entry.status == DesktopFeatureStatus.ACCEPTED)
          stringResource(R.string.desktop_stored_value, entry.value) else entry.value
        MetadataPill(desktopStatusBadge(stringResource(entry.title), value, entry.status), desktopPillColor(entry.status),
          Modifier.testTag("desktop.feature.${entry.feature.name.lowercase()}.status"))
      }
    })
}

@Composable
internal fun desktopPillColor(status: DesktopFeatureStatus) = when (status) {
  DesktopFeatureStatus.ACCEPTED -> desktopStatusColor(StatusTone.READY)
  DesktopFeatureStatus.ERROR, DesktopFeatureStatus.READ_FAILED, DesktopFeatureStatus.TIMED_OUT -> MiuixTheme.colorScheme.error
  DesktopFeatureStatus.UNAVAILABLE -> MiuixTheme.colorScheme.onSurfaceSecondary
  DesktopFeatureStatus.CHECKING, DesktopFeatureStatus.LOADING -> desktopStatusColor(StatusTone.CHECKING)
  else -> desktopStatusColor(StatusTone.WARNING)
}

@Composable
internal fun desktopStatusBadge(title: String, value: String, status: DesktopFeatureStatus,
  unavailableMessage: Int = R.string.desktop_status_unavailable): String {
  val label = if (status == DesktopFeatureStatus.ACCEPTED) value else stringResource(when (status) {
    DesktopFeatureStatus.OUT_OF_SCOPE -> R.string.desktop_status_not_ready
    DesktopFeatureStatus.LOADING -> R.string.theme_effects_loading
    DesktopFeatureStatus.SAVING -> R.string.theme_effects_saving
    DesktopFeatureStatus.ERROR -> R.string.desktop_status_error
    DesktopFeatureStatus.UNAVAILABLE -> unavailableMessage
    DesktopFeatureStatus.RESTART_REQUIRED -> R.string.desktop_perf_status_restart_pill
    DesktopFeatureStatus.UNKNOWN -> R.string.desktop_status_unknown
    DesktopFeatureStatus.CHECKING -> R.string.desktop_status_checking
    DesktopFeatureStatus.READ_FAILED -> R.string.desktop_status_read_failed
    DesktopFeatureStatus.TIMED_OUT -> R.string.desktop_status_timeout
    DesktopFeatureStatus.LAYOUT_UNAVAILABLE, DesktopFeatureStatus.HORIZONTAL_PADDING_UNAVAILABLE ->
      R.string.desktop_status_layout_unavailable
    DesktopFeatureStatus.PENDING -> R.string.launcher_glass_pending
    DesktopFeatureStatus.ACCEPTED -> R.string.launcher_glass_accepted
  })
  return stringResource(R.string.desktop_status_badge, title, label)
}
