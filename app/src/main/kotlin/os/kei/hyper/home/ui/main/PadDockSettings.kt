package os.kei.hyper.home.ui.main

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import os.kei.hyper.home.data.PadDockChoice
import os.kei.hyper.home.data.PadDockMarginBottom
import os.kei.hyper.home.data.PadDockOptions
import os.kei.hyper.home.data.PadDockPillPadding
import os.kei.hyper.home.data.PadDockPreferences
import os.kei.hyper.home.status.FrameworkConnection

internal enum class DockMode { NATIVE, GLASS_PLATE, PAD_DOCK }

@Immutable
internal data class PadDockUiState(
  val saved: PadDockChoice? = null,
  val pending: PadDockChoice? = null,
  val saving: Boolean = false,
  val failed: Boolean = false,
  val unavailable: Boolean = false,
)

internal class PadDockSettings(
  scope: CoroutineScope,
  private val inScope: () -> Boolean,
  private val onSaved: () -> Unit = {},
) {
  val state: StateFlow<PadDockUiState>
    field = MutableStateFlow(PadDockUiState())
  private val mutex = Mutex()
  private val saves = DesktopSettingSaveQueue<PadDockChoice>(scope, mutex, inScope)

  fun reset() {
    saves.reset()
    state.value = PadDockUiState()
  }

  suspend fun read() = mutex.withLock {
    val service = FrameworkConnection.service.value ?: return@withLock
    if (!inScope() || state.value.saving || state.value.pending != null) return@withLock
    try {
      val choice = PadDockPreferences.read(service)
      if (FrameworkConnection.service.value === service) {
        state.update { if (it.saving) it else PadDockUiState(saved = choice) }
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
    val base = state.value.pending ?: state.value.saved ?: PadDockChoice()
    if (base.enabled != enabled || state.value.saved == null) save(base.copy(enabled = enabled))
  }

  fun setRecentCount(count: Int) {
    val clamped = count.coerceIn(0, PadDockOptions.MAX_RECENT_COUNT)
    (state.value.pending ?: state.value.saved)?.let {
      if (it.recentCount != clamped) save(it.copy(recentCount = clamped))
    }
  }

  fun setShowSearchIcon(show: Boolean) {
    (state.value.pending ?: state.value.saved)?.let {
      if (it.showSearchIcon != show) save(it.copy(showSearchIcon = show))
    }
  }

  fun setShowXiaoaiIcon(show: Boolean) {
    (state.value.pending ?: state.value.saved)?.let {
      if (it.showXiaoaiIcon != show) save(it.copy(showXiaoaiIcon = show))
    }
  }

  fun setPillPadding(padding: PadDockPillPadding) {
    (state.value.pending ?: state.value.saved)?.let {
      if (it.pillPadding != padding) save(it.copy(pillPadding = padding))
    }
  }

  fun setMarginBottom(margin: PadDockMarginBottom) {
    (state.value.pending ?: state.value.saved)?.let {
      if (it.marginBottom != margin) save(it.copy(marginBottom = margin))
    }
  }

  fun setFloatingDock(enabled: Boolean) {
    (state.value.pending ?: state.value.saved)?.let {
      if (it.floatingDock != enabled) save(it.copy(floatingDock = enabled))
    }
  }

  fun setFloatingTriggerPortraitMask(mask: Int) {
    val base = state.value.pending ?: state.value.saved ?: return
    setFloatingTriggerMasks(mask, base.floatingTriggerLandscapeMask)
  }

  fun setFloatingTriggerLandscapeMask(mask: Int) {
    val base = state.value.pending ?: state.value.saved ?: return
    setFloatingTriggerMasks(base.floatingTriggerPortraitMask, mask)
  }

  fun setFloatingTriggerMasks(portraitMask: Int, landscapeMask: Int) {
    val base = state.value.pending ?: state.value.saved ?: return
    val updated = base.copy(
      floatingTriggerPortraitMask = portraitMask and PadDockOptions.FULL_TRIGGER_MASK,
      floatingTriggerLandscapeMask = landscapeMask and PadDockOptions.FULL_TRIGGER_MASK,
    )
    if (updated != base) save(updated)
  }

  fun resetFloatingTriggerMasks() {
    setFloatingTriggerMasks(PadDockOptions.FULL_TRIGGER_MASK, PadDockOptions.FULL_TRIGGER_MASK)
  }

  fun setEmptyRecentFallback(enabled: Boolean) {
    (state.value.pending ?: state.value.saved)?.let {
      if (it.emptyRecentFallback != enabled) save(it.copy(emptyRecentFallback = enabled))
    }
  }

  fun save(choice: PadDockChoice) {
    if (state.value.unavailable) return
    saves.enqueue(
      choice,
      onQueued = { state.update { it.copy(pending = choice, saving = true, failed = false) } },
      onFailed = { _ -> state.update { it.copy(failed = true) } },
      onFinished = { state.update { it.copy(saving = false) } },
    ) { service, target, batch ->
      PadDockPreferences.save(service, target)
      if (batch.isCurrent()) {
        state.update { it.copy(saved = target, pending = batch.queuedChoice, failed = false) }
        onSaved()
      }
    }
  }
}
