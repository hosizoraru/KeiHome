package os.kei.hyper.home.ui.perfect

import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.iconpack.IconPackArchive
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions
import os.kei.hyper.home.iconpack.sha256

/**
 * Coordinates lazy preview archive generation with per-run scratch files, atomic epoch guarding,
 * and [NonCancellable] cleanup so cancellations or invalidations never leave stale state or races.
 */
internal class PerfectPackPreviewCoordinator(
  private val scope: CoroutineScope,
  private val cacheDir: File,
  private val buildDescriptor: suspend (options: PerfectIconOptions, scratch: File) -> IconPackDescriptor,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val onFailure: (Exception) -> Unit = {},
) {
  private val mutableState = MutableStateFlow(PerfectPackPreviewState())
  val state = mutableState.asStateFlow()

  private val epoch = AtomicInteger(0)
  @Volatile private var job: Job? = null

  fun invalidate(onResetLoading: () -> Unit) {
    epoch.incrementAndGet()
    job?.cancel()
    job = null
    mutableState.value = PerfectPackPreviewState()
    onResetLoading()
  }

  fun load(
    options: PerfectIconOptions,
    sourceHash: String?,
    ready: Boolean,
    refresh: Boolean,
    onStartLoading: () -> Unit,
    onFinished: suspend (isCurrent: () -> Boolean) -> Unit,
  ): Job? {
    if (!ready || sourceHash == null) {
      mutableState.value = PerfectPackPreviewState(options = options, failed = true)
      return null
    }
    val previous = state.value
    if (!refresh && previous.options == options && previous.sourceHash == sourceHash &&
      (previous.pack != null || previous.failed)) {
      return null
    }
    val runEpoch = epoch.incrementAndGet()
    job?.cancel()
    mutableState.value = PerfectPackPreviewState(options, sourceHash, loading = true)
    onStartLoading()
    return scope.launch {
      try {
        val descriptor = withContext(ioDispatcher) {
          cacheDir.mkdirs()
          val scratch = File.createTempFile("perfect-preview-", ".zip", cacheDir)
          try {
            buildDescriptor(options, scratch)
          } finally {
            scratch.delete()
          }
        }
        if (epoch.get() == runEpoch) mutableState.update { it.copy(pack = descriptor) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        val _ = runCatching { android.util.Log.w("KeiHomePerfect", "Perfect preview failed", failure) }
        onFailure(failure)
        if (epoch.get() == runEpoch) mutableState.update { it.copy(failed = true) }
      } finally {
        withContext(NonCancellable) {
          if (epoch.get() == runEpoch) {
            mutableState.update { it.copy(loading = false) }
            onFinished { epoch.get() == runEpoch }
          }
        }
      }
    }.also { job = it }
  }

  companion object {
    suspend fun inspectArchive(
      file: File,
      options: PerfectIconOptions,
      scratch: File,
      sdkInt: Int,
      checkActive: () -> Unit,
    ): IconPackDescriptor {
      val index = IconPackArchive().inspect(file, scratch, sdkInt, checkActive)
      val digest = sha256(file, checkActive)
      return IconPackDescriptor(
        id = "perfect-preview:$digest",
        displayName = options.style.ifBlank { "default" },
        format = index.format,
        source = IconPackSource.Generated(file, digest, file.lastModified()),
        entries = index.entries,
        description = index.description,
        previews = index.previews,
        notices = index.notices,
        directives = index.directives,
      )
    }
  }
}
