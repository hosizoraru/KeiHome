package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Composable
internal fun PadRecentsSettingsCard(model: HomeViewModel) {
  val isTabletDevice = remember { isTabletLauncherDevice() }
  if (isTabletDevice) return
  val state by model.padRecents.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.dockGlassInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.PAD_RECENTS)
  val runningPadDockActive = desktopRuntimeReport(runtime, now, version)?.isPadDockBootActive() == true
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopPadRecentsStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    state.pending ?: state.saved,
    refreshes[5],
  )
  val summaryRes = when {
    status == DesktopFeatureStatus.RESTART_REQUIRED -> R.string.pad_recents_restart_summary
    !scopeChecking && supported == false -> R.string.pad_recents_unavailable
    runningPadDockActive -> R.string.pad_recents_summary_with_dock
    else -> R.string.pad_recents_summary
  }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    SwitchPreference(
      title = stringResource(R.string.pad_recents_title),
      summary = stringResource(summaryRes),
      checked = (state.pending ?: state.saved)?.enabled == true,
      enabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking),
      onCheckedChange = model.padRecents::setEnabled,
      modifier = Modifier.testTag("pad-recents.enabled"),
    )
    DesktopSettingProgress(status, Modifier.testTag("desktop.feature.pad-recents.progress"))
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "pad-recents-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = !scopeChecking && !state.saving,
        onClick = {
          state.pending?.let(model.padRecents::save) ?: model.readPadRecentsSettings()
        },
      )
    }
  }
}
