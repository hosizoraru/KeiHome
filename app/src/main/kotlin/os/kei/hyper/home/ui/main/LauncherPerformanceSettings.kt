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
  private val scope: CoroutineScope,
  private val inScope: () -> Boolean,
) {
  val state: StateFlow<LauncherPerformanceUiState>
    field = MutableStateFlow(LauncherPerformanceUiState())
  private val mutex = Mutex()
  private var queuedChoice: LauncherPerformanceChoice? = null

  fun reset() {
    queuedChoice = null
    state.value = LauncherPerformanceUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = LauncherPerformancePreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.value = LauncherPerformanceUiState(saved = choice)
      }
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) state.update { it.copy(unavailable = true) }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) state.update { it.copy(failed = true) }
    }
  }

  fun save(choice: LauncherPerformanceChoice) {
    val service = FrameworkConnection.service.value ?: return
    if (!inScope() || state.value.unavailable) return
    queuedChoice = choice
    val alreadySaving = state.value.saving
    state.update { it.copy(pending = choice, saving = true, failed = false) }
    if (alreadySaving) return
    scope.launch {
      mutex.withLock {
        try {
          while (true) {
            val target = queuedChoice ?: break
            queuedChoice = null
            if (FrameworkConnection.service.value !== service || !inScope()) break
            LauncherPerformancePreferences.save(service, target)
            if (FrameworkConnection.service.value === service && queuedChoice == null) {
              state.value = LauncherPerformanceUiState(saved = target)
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
