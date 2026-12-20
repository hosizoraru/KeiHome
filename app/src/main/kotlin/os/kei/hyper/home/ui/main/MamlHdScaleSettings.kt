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
import os.kei.hyper.home.data.MamlHdScaleChoice
import os.kei.hyper.home.data.MamlHdScaleMode
import os.kei.hyper.home.data.MamlHdScalePreferences
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem

@Immutable
internal data class MamlHdScaleUiState(
  val saved: MamlHdScaleChoice? = null,
  val pending: MamlHdScaleChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class MamlHdScaleSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  val state: StateFlow<MamlHdScaleUiState>
    field = MutableStateFlow(MamlHdScaleUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<MamlHdScaleChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = MamlHdScaleUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = MamlHdScalePreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else MamlHdScaleUiState(saved = choice) }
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

  fun setMode(mode: MamlHdScaleMode) {
    val base = state.value.pending ?: state.value.saved ?: MamlHdScaleChoice()
    if (base.mode != mode || state.value.saved == null) save(MamlHdScaleChoice(mode))
  }

  fun save(choice: MamlHdScaleChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      MamlHdScalePreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}

@Composable
internal fun MamlHdScaleSettingsCard(model: HomeViewModel) {
  val state by model.mamlHdScale.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.MAML_HD_SCALE)
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopMamlHdScaleStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    state.pending ?: state.saved,
    refreshes[5],
  )
  val currentMode = (state.pending ?: state.saved)?.mode ?: MamlHdScaleMode.SYSTEM
  val labels = listOf(
    R.string.maml_hd_scale_system,
    R.string.maml_hd_scale_15x,
    R.string.maml_hd_scale_20x,
    R.string.maml_hd_scale_raw,
  )
  val summaryRes = when {
    status == DesktopFeatureStatus.RESTART_REQUIRED -> R.string.maml_hd_scale_restart_summary
    !scopeChecking && supported == false -> R.string.maml_hd_scale_unavailable
    else -> R.string.maml_hd_scale_summary
  }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    OverlaySpinnerPreference(
      title = stringResource(R.string.maml_hd_scale_title),
      summary = stringResource(summaryRes),
      items = labels.map { DropdownItem(text = stringResource(it)) },
      selectedIndex = currentMode.ordinal,
      enabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking),
      onSelectedIndexChange = { idx ->
        MamlHdScaleMode.entries.getOrNull(idx)?.let(model.mamlHdScale::setMode)
      },
      modifier = Modifier.testTag("maml-hd.scale"),
    )
    DesktopSettingProgress(status, Modifier.testTag("desktop.feature.maml-hd-scale.progress"))
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "maml-hd-scale-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = !scopeChecking && !state.saving,
        onClick = {
          state.pending?.let(model.mamlHdScale::save) ?: model.readMamlHdScaleSettings()
        },
      )
    }
  }
}
