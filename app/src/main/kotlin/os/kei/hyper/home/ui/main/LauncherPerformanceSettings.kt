package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.LauncherPerformanceChoice
import os.kei.hyper.home.data.LauncherPerformancePreferences
import os.kei.hyper.home.status.FrameworkConnection

@Immutable
internal data class LauncherPerformanceUiState(
  val saved: LauncherPerformanceChoice? = null,
  val pending: LauncherPerformanceChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class LauncherPerformanceSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  constructor(scope: CoroutineScope, inScope: () -> Boolean) : this(scope, inScope, {})

  val state: StateFlow<LauncherPerformanceUiState>
    field = MutableStateFlow(LauncherPerformanceUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<LauncherPerformanceChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = LauncherPerformanceUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = LauncherPerformancePreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else LauncherPerformanceUiState(saved = choice) }
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(unavailable = true) }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(failed = true) }
    }
  }

  fun save(choice: LauncherPerformanceChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { failure -> state.update {
        if (failure is UnsupportedOperationException) it.copy(unavailable = true) else it.copy(failed = true)
      } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      LauncherPerformancePreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}
