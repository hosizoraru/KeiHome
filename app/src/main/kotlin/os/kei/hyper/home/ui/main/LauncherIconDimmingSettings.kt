package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.LauncherIconDimmingChoice
import os.kei.hyper.home.data.LauncherIconDimmingPreferences
import os.kei.hyper.home.status.FrameworkConnection

@Immutable
internal data class LauncherIconDimmingUiState(
  val saved: LauncherIconDimmingChoice? = null,
  val pending: LauncherIconDimmingChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class LauncherIconDimmingSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  constructor(scope: CoroutineScope, inScope: () -> Boolean) : this(scope, inScope, {})

  val state: StateFlow<LauncherIconDimmingUiState>
    field = MutableStateFlow(LauncherIconDimmingUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<LauncherIconDimmingChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = LauncherIconDimmingUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = LauncherIconDimmingPreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else LauncherIconDimmingUiState(saved = choice) }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(unavailable = true) }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(failed = true) }
    }
  }

  fun save(choice: LauncherIconDimmingChoice) {
    val normalized = choice.copy(brightnessPercent = choice.normalizedPercent)
    if (state.value.unavailable) return
    saves.enqueue(
      normalized,
      onQueued = { state.update { it.copy(pending = normalized, saving = true, failed = false) } },
      onFailed = { failure -> state.update {
        if (failure is UnsupportedOperationException) it.copy(unavailable = true) else it.copy(failed = true)
      } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      LauncherIconDimmingPreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}
