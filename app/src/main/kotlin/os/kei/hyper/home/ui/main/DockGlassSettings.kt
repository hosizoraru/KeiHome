package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.DockGlassPreferences
import os.kei.hyper.home.data.DockGlassChoice
import os.kei.hyper.home.data.DockGlassCornerStyle
import os.kei.hyper.home.data.DockGlassOptions
import os.kei.hyper.home.status.FrameworkConnection

@Immutable
internal data class DockGlassUiState(
  val saved: DockGlassChoice? = null,
  val pending: DockGlassChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class DockGlassSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  constructor(scope: CoroutineScope, inScope: () -> Boolean) : this(scope, inScope, {})

  val state: StateFlow<DockGlassUiState>
    field = MutableStateFlow(DockGlassUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<DockGlassChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = DockGlassUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = DockGlassPreferences.read(service)
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else DockGlassUiState(saved = choice) }
    } catch (cancelled: CancellationException) { throw cancelled }
    catch (_: UnsupportedOperationException) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(unavailable = true) }
    } catch (_: Exception) {
      if (FrameworkConnection.service.value === service) state.update { if (it.saving) it else it.copy(failed = true) }
    }
  }

  fun setEnabled(enabled: Boolean) {
    (state.value.pending ?: state.value.saved)?.let { save(it.copy(enabled = enabled)) }
  }

  fun setVerticalPadding(value: Int) {
    (state.value.pending ?: state.value.saved)?.let { save(it.copy(verticalPaddingDp = value.coerceIn(0, 32))) }
  }

  fun setHorizontalPadding(value: Int) {
    (state.value.pending ?: state.value.saved)?.let {
      save(it.copy(horizontalPaddingDeltaDp = value.coerceIn(DockGlassOptions.HORIZONTAL_PADDING_RANGE)))
    }
  }

  fun setVerticalOffset(value: Int) {
    (state.value.pending ?: state.value.saved)?.let { save(it.copy(verticalOffsetDp = value.coerceIn(-48, 96))) }
  }

  fun setCustomRadius(value: Int) {
    (state.value.pending ?: state.value.saved)?.let { save(it.copy(customRadiusDp = value.coerceIn(0, 64))) }
  }

  fun resetGeometry(layoutSupported: Boolean? = null) {
    (state.value.pending ?: state.value.saved)?.let {
      save(
        if (layoutSupported == false) DockGlassChoice(
          enabled = it.enabled,
          cornerStyle = DockGlassCornerStyle.RECENTS,
          verticalPaddingDp = DockGlassChoice.LEGACY_WIRE_VERTICAL_PADDING_DP,
        ) else DockGlassChoice(enabled = it.enabled),
      )
    }
  }

  fun save(choice: DockGlassChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      DockGlassPreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}

/** All queue and state changes run on the controller's main scope. */
internal class DesktopSettingSaveQueue<T : Any>(
  private val scope: CoroutineScope,
  private val mutex: Mutex,
  private val inScope: () -> Boolean,
) {
  private var active: Batch? = null

  inner class Batch(val service: XposedService) {
    val choices = LinkedHashMap<Any?, T>()
    val queuedChoice: T? get() = choices[null]

    fun isCurrent(): Boolean =
      active === this && FrameworkConnection.service.value === service && inScope()
  }

  fun reset() { active = null }

  fun enqueue(
    choice: T,
    key: Any? = null,
    onQueued: () -> Unit,
    onFailed: (Exception) -> Unit,
    onFinished: () -> Unit,
    write: suspend (XposedService, T, Batch) -> Unit,
  ) {
    val service = FrameworkConnection.service.value ?: return
    if (!inScope()) return
    active?.takeIf { it.service === service }?.let {
      it.choices[key] = choice
      onQueued()
      return
    }
    val batch = Batch(service)
    active = batch
    onQueued()
    scope.launch {
      try {
        mutex.withLock {
          var target: T = choice
          while (batch.isCurrent()) {
            try {
              write(service, target, batch)
            } catch (cancelled: CancellationException) {
              throw cancelled
            } catch (failure: Exception) {
              if (batch.isCurrent()) onFailed(failure)
            }
            if (batch.choices.isEmpty()) break
            target = batch.choices.remove(batch.choices.keys.first()) ?: break
          }
        }
      } finally {
        if (active === batch) {
          active = null
          if (FrameworkConnection.service.value === service) onFinished()
        }
      }
    }
  }
}
