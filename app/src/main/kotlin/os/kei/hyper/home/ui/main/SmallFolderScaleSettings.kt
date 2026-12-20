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
import os.kei.hyper.home.data.SmallFolderScaleChoice
import os.kei.hyper.home.data.SmallFolderScaleOptions
import os.kei.hyper.home.data.SmallFolderScalePreferences
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.LauncherRuntimeCapabilities
import os.kei.hyper.home.ui.components.Os4AnimatedVisibility
import os.kei.hyper.home.ui.components.OverlaySpinnerPreference
import os.kei.hyper.home.ui.components.os4ContentSize
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.DropdownItem

@Immutable
internal data class SmallFolderScaleUiState(
  val saved: SmallFolderScaleChoice? = null,
  val pending: SmallFolderScaleChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class SmallFolderScaleSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  val state: StateFlow<SmallFolderScaleUiState>
    field = MutableStateFlow(SmallFolderScaleUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<SmallFolderScaleChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = SmallFolderScaleUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = SmallFolderScalePreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else SmallFolderScaleUiState(saved = choice) }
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

  fun setScalePercent(pct: Int) {
    if (!SmallFolderScaleOptions.isValid(pct)) return
    val base = state.value.pending ?: state.value.saved ?: SmallFolderScaleChoice()
    if (base.scalePercent != pct || state.value.saved == null) save(SmallFolderScaleChoice(pct))
  }

  fun save(choice: SmallFolderScaleChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      SmallFolderScalePreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}

@Composable
internal fun SmallFolderScaleSettingsCard(model: HomeViewModel) {
  val state by model.smallFolderScale.state.collectAsStateWithLifecycle()
  val framework by model.framework.collectAsStateWithLifecycle()
  val runtime by model.homeScreenRuntime.collectAsStateWithLifecycle()
  val refreshes by model.refreshResults.collectAsStateWithLifecycle()
  val inScope = framework.launcherLabelsInScope()
  val scopeChecking = framework.desktopScopeChecking()
  val now = SystemClock.elapsedRealtime()
  val version = BuildConfig.VERSION_CODE.toLong()
  val launcherNeedsRestart = rememberLauncherNeedsRestart(runtime)
  val supported = desktopCapability(runtime, now, version, LauncherRuntimeCapabilities.SMALL_FOLDER_SCALE)
  val status = rememberDesktopOperationStatus(
    if (framework.readFailed) DesktopFeatureStatus.READ_FAILED
    else desktopSmallFolderScaleStatus(state, runtime, inScope, now, version, scopeChecking, launcherNeedsRestart),
    state.pending ?: state.saved,
    refreshes[5],
  )
  val presets = SmallFolderScaleOptions.PRESETS
  val currentPct = (state.pending ?: state.saved)?.scalePercent ?: SmallFolderScaleOptions.DEFAULT_PCT
  val selectedIndex = presets.indexOf(currentPct).let { idx ->
    if (idx >= 0) idx else presets.indexOf(SmallFolderScaleOptions.DEFAULT_PCT)
  }
  val summaryRes = when {
    status == DesktopFeatureStatus.RESTART_REQUIRED -> R.string.small_folder_scale_restart_summary
    !scopeChecking && supported == false -> R.string.small_folder_scale_unavailable
    else -> R.string.small_folder_scale_summary
  }
  Card(Modifier.fillMaxWidth().os4ContentSize(), insideMargin = PaddingValues(0.dp)) {
    OverlaySpinnerPreference(
      title = stringResource(R.string.small_folder_scale_title),
      summary = stringResource(summaryRes),
      items = presets.map { pct ->
        val label = if (pct == SmallFolderScaleOptions.DEFAULT_PCT) {
          stringResource(R.string.small_folder_scale_system)
        } else {
          stringResource(R.string.small_folder_scale_percent, pct)
        }
        DropdownItem(text = label)
      },
      selectedIndex = selectedIndex,
      enabled = desktopControlEnabled(inScope, state.saving, state.unavailable, state.saved != null, supported, scopeChecking),
      onSelectedIndexChange = { index -> presets.getOrNull(index)?.let(model.smallFolderScale::setScalePercent) },
      modifier = Modifier.testTag("small-folder.scale"),
    )
    DesktopSettingProgress(status, Modifier.testTag("desktop.feature.small-folder-scale.progress"))
    Os4AnimatedVisibility(visible = state.failed && inScope, label = "small-folder-scale-retry") {
      BasicComponent(
        title = stringResource(R.string.launcher_labels_retry),
        enabled = !scopeChecking && !state.saving,
        onClick = {
          state.pending?.let(model.smallFolderScale::save) ?: model.readSmallFolderScaleSettings()
        },
      )
    }
  }
}
