package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.PadRecentsChoice
import os.kei.hyper.home.data.PadRecentsPreferences
import os.kei.hyper.home.status.FrameworkConnection

@Immutable
internal data class PadRecentsUiState(
  val saved: PadRecentsChoice? = null,
  val pending: PadRecentsChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class PadRecentsSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  val state: StateFlow<PadRecentsUiState>
    field = MutableStateFlow(PadRecentsUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<PadRecentsChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = PadRecentsUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = PadRecentsPreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else PadRecentsUiState(saved = choice) }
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

  fun setEnabled(enabled: Boolean) {
    val base = state.value.pending ?: state.value.saved ?: PadRecentsChoice()
    if (base.enabled != enabled || state.value.saved == null) save(base.copy(enabled = enabled))
  }

  fun save(choice: PadRecentsChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      PadRecentsPreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}
