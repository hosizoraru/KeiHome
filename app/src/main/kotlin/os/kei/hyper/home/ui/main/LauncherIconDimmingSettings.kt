package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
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
  private val scope: CoroutineScope,
  private val inScope: () -> Boolean,
) {
  val state: StateFlow<LauncherIconDimmingUiState>
    field = MutableStateFlow(LauncherIconDimmingUiState())
  private val mutex = Mutex()
  private var queuedChoice: LauncherIconDimmingChoice? = null

  fun reset() {
    queuedChoice = null
    state.value = LauncherIconDimmingUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = LauncherIconDimmingPreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.value = LauncherIconDimmingUiState(saved = choice)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) state.update { it.copy(unavailable = true) }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) state.update { it.copy(failed = true) }
    }
  }

  fun save(choice: LauncherIconDimmingChoice) {
    val normalized = choice.copy(brightnessPercent = choice.normalizedPercent)
    val service = FrameworkConnection.service.value ?: return
    if (!inScope() || state.value.unavailable) return
    queuedChoice = normalized
    val alreadySaving = state.value.saving
    state.update { it.copy(pending = normalized, saving = true, failed = false) }
    if (alreadySaving) return
    scope.launch {
      mutex.withLock {
        try {
          while (true) {
            val target = queuedChoice ?: break
            queuedChoice = null
            if (FrameworkConnection.service.value !== service || !inScope()) break
            LauncherIconDimmingPreferences.save(service, target)
            if (FrameworkConnection.service.value === service && queuedChoice == null) {
              state.value = LauncherIconDimmingUiState(saved = target)
            }
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (_: UnsupportedOperationException) {
          if (FrameworkConnection.service.value === service) state.update { it.copy(unavailable = true) }
        } catch (_: Exception) {
          if (FrameworkConnection.service.value === service) state.update { it.copy(failed = true) }
        } finally {
          queuedChoice = null
          if (FrameworkConnection.service.value === service) state.update { it.copy(saving = false) }
        }
      }
    }
  }
}
