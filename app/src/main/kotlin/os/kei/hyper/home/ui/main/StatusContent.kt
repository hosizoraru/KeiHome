package os.kei.hyper.home.ui.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import os.kei.hyper.home.data.InitialActivationStatus
import os.kei.hyper.home.data.MonetPaletteSnapshot
import os.kei.hyper.home.status.FrameworkSnapshot
import os.kei.hyper.home.status.RuntimeStatusUiState

@Composable
internal fun StatusBody(
  connected: Boolean,
  snapshot: FrameworkSnapshot?,
  readFailed: Boolean,
  monetSnapshot: MonetPaletteSnapshot?,
  monetReadFailed: Boolean,
  onRefresh: () -> Unit,
  onOpenMonet: () -> Unit,
  installedApps: Int? = null,
  nightApps: Int? = null,
  monetApps: Int? = null,
  onOpenApps: () -> Unit = {},
  runtime: RuntimeStatusUiState = RuntimeStatusUiState(),
  iconSource: os.kei.hyper.home.status.SystemIconThemeReport? = null,
  coveredApps: Int? = null,
  activePack: ActiveIconPackSummary = ActiveIconPackSummary(),
  onOpenPacks: () -> Unit = {},
  onOpenEnvironment: (() -> Unit)? = null,
  scopeContent: @Composable () -> Unit = {},
  activation: InitialActivationStatus = InitialActivationStatus.COMPLETE,
  onOpenGuide: () -> Unit = {},
  frameworkChecking: Boolean = false,
  monetLoading: Boolean = false,
  appsLoading: Boolean = false,
  packChecking: Boolean = false,
  coverageLoading: Boolean = false,
  deviceEnvironment: AboutDeviceDetails? = null,
  allowFallbackDeviceLoad: Boolean = true,
  reloadingTargets: Set<String> = emptySet(),
  onReloadTarget: ((String, Int) -> Unit)? = null,
  importAlertContent: @Composable () -> Unit = {},
) {
  val framework = frameworkCardState(connected, readFailed, snapshot, frameworkChecking)
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    RuntimeStatusSection(
      framework, runtime, onRefresh, onOpenEnvironment, activation, onOpenGuide,
      deviceEnvironment, allowFallbackDeviceLoad, reloadingTargets, onReloadTarget,
    )
    scopeContent()
    importAlertContent()
    DashboardMonetCard(
      snapshot = monetSnapshot,
      readFailed = monetReadFailed,
      loading = monetLoading,
      onOpenMonet = onOpenMonet,
    )
    DashboardActivePackCard(iconSource, coveredApps, activePack, packChecking, coverageLoading, onOpenPacks)
    AppCapabilitiesCard(installedApps, nightApps, monetApps, appsLoading, onOpenApps)
  }
}
