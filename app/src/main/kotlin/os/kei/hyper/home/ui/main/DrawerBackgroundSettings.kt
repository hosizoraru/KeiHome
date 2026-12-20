package os.kei.hyper.home.ui.main

import android.os.SystemClock
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.R
import os.kei.hyper.home.data.DrawerBackgroundChoice
import os.kei.hyper.home.data.DrawerBackgroundOptions
import os.kei.hyper.home.data.DrawerBackgroundPreferences
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem
import top.yukonga.miuix.kmp.preference.SwitchPreference

@Immutable
internal data class DrawerBackgroundUiState(
  val saved: DrawerBackgroundChoice? = null,
  val pending: DrawerBackgroundChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class DrawerBackgroundSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  val state: StateFlow<DrawerBackgroundUiState>
    field = MutableStateFlow(DrawerBackgroundUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<DrawerBackgroundChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = DrawerBackgroundUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = DrawerBackgroundPreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else DrawerBackgroundUiState(saved = choice) }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else it.copy(unavailable = true) }
      }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else it.copy(failed = true) }
      }
    }
  }

  fun setUnlockBlur(enabled: Boolean) {
    val base = state.value.pending ?: state.value.saved ?: DrawerBackgroundChoice()
    if (base.unlockBlur != enabled || state.value.saved == null) save(base.copy(unlockBlur = enabled))
  }

  fun setBlurRadiusDp(radiusDp: Int) {
    if (!DrawerBackgroundOptions.isValidRadius(radiusDp)) return
    val base = state.value.pending ?: state.value.saved ?: DrawerBackgroundChoice()
    if (base.blurRadiusDp != radiusDp || state.value.saved == null) save(base.copy(blurRadiusDp = radiusDp))
  }

  fun save(choice: DrawerBackgroundChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      DrawerBackgroundPreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}

@Composable
internal fun DrawerBackgroundSettingsCard(model: HomeViewModel) {
  val state by model.drawerBackground.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.DRAWER_BACKGROUND)
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopDrawerBackgroundStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    state.pending ?: state.saved,
    refreshes[5],
  )
  val activeChoice = state.pending ?: state.saved ?: DrawerBackgroundChoice()
  val controlsEnabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking)
  val radiusPresets = DrawerBackgroundOptions.RADIUS_PRESETS
  val selectedRadiusIndex = radiusPresets.indexOf(activeChoice.blurRadiusDp).let { idx ->
    if (idx >= 0) idx else 0
  }
  val unlockSummaryRes = when {
    status == DesktopFeatureStatus.RESTART_REQUIRED -> R.string.drawer_bg_restart_summary
    !scopeChecking && supported == false -> R.string.drawer_bg_unavailable
    else -> R.string.drawer_bg_unlock_summary
  }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    SwitchPreference(
      title = stringResource(R.string.drawer_bg_unlock_title),
      summary = stringResource(unlockSummaryRes),
      checked = activeChoice.unlockBlur,
      enabled = controlsEnabled,
      onCheckedChange = model.drawerBackground::setUnlockBlur,
      modifier = Modifier.testTag("drawer-bg.unlock-blur"),
    )
    OverlaySpinnerPreference(
      title = stringResource(R.string.drawer_bg_radius_title),
      summary = stringResource(R.string.drawer_bg_radius_summary),
      items = radiusPresets.map { dp ->
        val label = if (dp == 0) {
          stringResource(R.string.drawer_bg_radius_system)
        } else {
          stringResource(R.string.drawer_bg_radius_dp, dp)
        }
        DropdownItem(text = label)
      },
      selectedIndex = selectedRadiusIndex,
      enabled = controlsEnabled,
      onSelectedIndexChange = { index ->
        radiusPresets.getOrNull(index)?.let(model.drawerBackground::setBlurRadiusDp)
      },
      modifier = Modifier.testTag("drawer-bg.radius"),
    )
    DesktopSettingProgress(status, Modifier.testTag("desktop.feature.drawer-background.progress"))
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "drawer-bg-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = !scopeChecking && !state.saving,
        onClick = {
          state.pending?.let(model.drawerBackground::save) ?: model.readDrawerBackgroundSettings()
        },
      )
    }
  }
}
