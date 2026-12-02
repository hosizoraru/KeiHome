package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.LauncherLabelMode
import os.kei.hyper.home.data.LauncherLabelPreferences
import os.kei.hyper.home.status.FrameworkConnection

@Immutable
internal data class LauncherLabelUiState(
  val saved: LauncherLabelMode? = null,
  val pending: LauncherLabelMode? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class LauncherLabelSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  constructor(scope: CoroutineScope, inScope: () -> Boolean) : this(scope, inScope, {})

  val state: StateFlow<LauncherLabelUiState>
    field = MutableStateFlow(LauncherLabelUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<LauncherLabelMode>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = LauncherLabelUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = LauncherLabelPreferences.read(service)
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else LauncherLabelUiState(saved = choice) }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(unavailable = true) }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(failed = true) }
    }
  }

  fun save(mode: LauncherLabelMode) {
    if (state.value.unavailable) return
    saves.enqueue(
      mode,
      onQueued = { state.update { it.copy(pending = mode, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      LauncherLabelPreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}
