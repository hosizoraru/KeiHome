package os.kei.hyper.home.ui.perfect

import android.content.Context
import android.os.Build
import android.os.SystemClock
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.kei.hyper.home.data.DiskCacheUsage
import os.kei.hyper.home.data.iconPackTargets
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackImportResult
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.iconpack.perfect.PerfectCustomStatic
import os.kei.hyper.home.iconpack.perfect.PerfectIconCooldownException
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions
import os.kei.hyper.home.iconpack.perfect.PerfectIconRepository
import os.kei.hyper.home.iconpack.perfect.PerfectIconResult
import os.kei.hyper.home.iconpack.perfect.PerfectIconStyles
import os.kei.hyper.home.iconpack.perfect.PerfectLocalHealth
import os.kei.hyper.home.iconpack.perfect.PerfectSyncFailure
import os.kei.hyper.home.iconpack.perfect.perfectInstalledIconNames
import os.kei.hyper.home.ui.main.iconPackCardData

/** Owns page work in the Home ViewModel, so navigation does not restart network requests. */
internal class PerfectPackController(
  context: Context,
  private val scope: CoroutineScope,
  private val repository: PerfectIconRepository,
  private val packs: IconPackRepository,
  storageId: String = PERFECT_PACK_UI_STORAGE_ID,
  private val keepLatestGeneratedPacks: () -> Boolean = { true },
  private val onResourcesRemoved: (Set<String>?) -> Unit = {},
  private val onGenerated: () -> Unit,
) {
  private val app = context.applicationContext
  private val persistence = PerfectPackPersistence(app, storageId)
  private val mutableState = MutableStateFlow(PerfectPackState(options = PerfectIconStyles.initialOptions))
  val state = mutableState.asStateFlow()

  private val previewCoordinator = PerfectPackPreviewCoordinator(
    scope = scope,
    cacheDir = app.cacheDir,
    buildDescriptor = { options, scratch ->
      val file = repository.previewArchive(options, limit = 24)
      val caller = currentCoroutineContext()
      PerfectPackPreviewCoordinator.inspectArchive(file, options, scratch, Build.VERSION.SDK_INT) {
        caller.ensureActive()
      }
    },
    onFailure = { failure ->
      os.kei.hyper.home.status.AppLogStore.record(
        app,
        os.kei.hyper.home.status.AppLogStore.Level.WARN,
        "Perfect preview failed: ${failure.message ?: failure.javaClass.simpleName}",
      )
    },
  )
  val previewState = previewCoordinator.state
  val customStaticPreviews = PerfectCustomStaticPreviewCache(repository::readCustomStatic)

  suspend fun readCustomStatic(id: String) = repository.readCustomStatic(id)

  suspend fun saveCustomStatic(id: String, pair: PerfectCustomStatic, create: Boolean) {
    val ids = repository.saveCustomStatic(id, pair, create)
    customStaticPreviews.invalidate(id)
    mutableState.update {
      it.copy(customStaticIds = ids, customStaticRevision = it.customStaticRevision + 1, error = null)
    }
  }

  suspend fun deleteCustomStatic(id: String) {
    val ids = repository.deleteCustomStatic(id)
    customStaticPreviews.invalidate(id)
    mutableState.update { it.copy(customStaticIds = ids, customStaticRevision = it.customStaticRevision + 1) }
  }

  fun clearCustomStaticPreviews() {
    customStaticPreviews.clear()
  }

  @Volatile private var loaded = false
  private var loadJob: Job? = null
  private var checkJob: Job? = null
  private var localRefreshJob: Job? = null
  private val catalogBootstrap = PerfectCatalogBootstrap()
  private val resumeWork = PerfectResourceResumeWork(scope, refreshLocal = {
    state.first { !it.busy }
    if (loaded) startLocalRefresh()?.join() else startLoad()?.join()
    state.first { !it.busy }
  }, bootstrap = {
    if (catalogBootstrap.shouldCheck(state.value, System.currentTimeMillis())) startCheckUpdates()?.join()
  })

  /** Only the resource browser opts into complete metadata discovery; other pages remain local-only. */
  fun onResourcesResumed(ensureCatalog: Boolean = false): Job = resumeWork.resume(ensureCatalog)

  fun invalidateMaskPreview() {
    // Rebuild lazily on returning to the preview page; do not start downloads or apply a theme.
    previewCoordinator.invalidate { mutableState.update { it.copy(previewLoading = false) } }
  }

  fun loadPreview(refresh: Boolean = false) {
    val current = state.value
    if (current.busy) return
    previewCoordinator.load(
      options = current.options,
      sourceHash = current.catalog?.sourceHash,
      ready = current.ready,
      refresh = refresh,
      onStartLoading = { mutableState.update { it.copy(previewLoading = true) } },
      onFinished = { isCurrent ->
        updateCache()
        if (isCurrent()) mutableState.update { it.copy(previewLoading = false) }
      },
    )
  }

  fun load() {
    startLoad()
  }

  private fun startLoad(): Job? {
    loadJob?.takeIf { it.isActive }?.let { return it }
    if (loaded || state.value.busy) return null
    mutableState.update { it.copy(loading = true, error = null) }
    return scope.launch(start = CoroutineStart.LAZY) {
      var failure = PerfectPackError.LOCAL
      try {
        loaded = withContext(Dispatchers.IO) {
          val options = repository.options()
          val customIds = repository.listCustomStatic()
          mutableState.update { it.copy(customStaticIds = customIds) }
          val remote = repository.remoteStatus()
          mutableState.update {
            it.copy(options = options, remote = retainPerfectCatalogMetadata(it.remote, remote, it.catalog))
          }
          val catalog = repository.catalog(refresh = false)
          mutableState.update { it.copy(options = options, catalog = catalog) }
          val saved = persistence.readLastGenerated()
          if (saved != null) {
            mutableState.update { it.copy(result = saved.result, generatedOptions = saved.options) }
            val pack = packs.listImported().packs.firstOrNull { it.id == saved.recordId }
              ?: if (saved.result.file.isFile) {
                failure = PerfectPackError.IMPORT
                val keepLatest = keepLatestGeneratedPacks()
                importGenerated(saved.result, saved.options, keepLatest).also {
                  persistence.writeLastGenerated(saved.result, saved.options, it.id)
                  if (keepLatest) prunePrevious(it, saved.result.file)
                  withContext(Dispatchers.Main.immediate) { onGenerated() }
                }
              } else null
            val targets = iconPackTargets(app) { coroutineContext.ensureActive() }
            val mappings = os.kei.hyper.home.data.RecommendedIconMappings.snapshot(app)
            val preserved = os.kei.hyper.home.data.PreservedIcons.snapshot(app)
            mutableState.update {
              it.copy(
                pack = pack?.let { descriptor -> iconPackCardData(descriptor, targets, mappings, preserved) },
                error = if (pack == null) PerfectPackError.LOCAL else it.error,
              )
            }
            pack != null
          } else true
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        android.util.Log.w("KeiHomePerfectIcons", "Perfect Icons local state load failed", error)
        mutableState.update { it.copy(error = failure) }
      } finally {
        withContext(NonCancellable) {
          updateCache()
          mutableState.update { it.copy(loading = false) }
        }
      }
    }.also { loadJob = it; it.start() }
  }

  internal suspend fun storageUsage(): DiskCacheUsage = repository.storageUsage()

  fun clearDownloads() {
    if (state.value.busy) return
    mutableState.update { it.copy(clearingCache = true, error = null) }
    scope.launch {
      try {
        repository.clearDownloadCache()
        invalidateMaskPreview()
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        mutableState.update { it.copy(error = PerfectPackError.CACHE) }
      } finally {
        withContext(NonCancellable) {
          updateCache()
          mutableState.update { it.copy(clearingCache = false) }
        }
      }
    }
  }

  fun deleteResources() {
    removeResources(null)
  }

  fun removeStyles(styles: Set<String>) {
    val downloaded = state.value.catalog?.downloadedStyles.orEmpty().map { it.ifEmpty { "default" } }.toSet()
    val requested = styles.map { it.ifEmpty { "default" } }.toSet().intersect(downloaded)
    if (requested.isEmpty()) return
    removeResources(requested)
  }

  private fun removeResources(styles: Set<String>?) {
    if (state.value.busy) return
    mutableState.update { it.copy(deletingResources = true, progress = null, error = null) }
    scope.launch {
      var completed = false
      try {
        withContext(Dispatchers.IO) {
          if (styles == null) repository.deleteResources()
          else repository.removeStyles(styles) { progress ->
            mutableState.update { it.copy(progress = progress) }
          }
          completed = true
        }
        mutableState.update { it.copy(progress = null) }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        mutableState.update { it.copy(error = PerfectPackError.DELETE) }
      } finally {
        withContext(NonCancellable) {
          val shouldReset = completed || (styles == null && withContext(Dispatchers.IO) {
            repository.catalog(refresh = false) == null
          })
          if (shouldReset) {
            withContext(Dispatchers.IO) { onResourcesRemoved(styles) }
          }
          invalidateMaskPreview()
          updateCache()
          mutableState.update { it.copy(deletingResources = false) }
          onGenerated()
        }
      }
    }
  }

  /** Reconcile resumes without flashing a loading card or performing network work. */
  fun refreshLocal() {
    startLocalRefresh()
  }

  private fun startLocalRefresh(): Job? {
    localRefreshJob?.takeIf { it.isActive }?.let { return it }
    if (!loaded || state.value.busy) return null
    val expected = state.value
    return scope.launch(start = CoroutineStart.LAZY) {
      updateCache(expected)
    }.also { localRefreshJob = it; it.start() }
  }

  fun previewStyle(style: String, onReady: () -> Unit) {
    if (state.value.catalog?.downloadedStyles?.contains(style.ifEmpty { "default" }) != true) return
    setOptions(state.value.options.copy(style = style.takeUnless { it == "default" }.orEmpty()), onReady)
  }

  fun setOptions(options: PerfectIconOptions, onSaved: () -> Unit = {}) {
    if (state.value.busy) return
    if (options == state.value.options) { onSaved(); return }
    mutableState.update { it.copy(loading = true, error = null) }
    scope.launch {
      var saved = false
      try {
        withContext(Dispatchers.IO) { repository.setOptions(options) }
        invalidateMaskPreview()
        mutableState.update { it.copy(options = options) }
        saved = true
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        mutableState.update { it.copy(error = PerfectPackError.LOCAL) }
      } finally {
        withContext(NonCancellable) {
          mutableState.update { it.copy(loading = false) }
        }
      }
      if (saved) onSaved()
    }
  }

  fun checkUpdates() {
    startCheckUpdates()
  }

  private fun startCheckUpdates(): Job? {
    checkJob?.takeIf { it.isActive }?.let { return it }
    if (!canStart()) return null
    catalogBootstrap.started()
    mutableState.update { it.copy(checking = true, progress = null, error = null) }
    return scope.launch(start = CoroutineStart.LAZY) {
      try {
        val remote = withContext(Dispatchers.IO) {
          repository.checkUpdates { progress ->
            mutableState.update { it.copy(progress = progress) }
          }
        }
        mutableState.update { it.copy(remote = retainPerfectCatalogMetadata(it.remote, remote, it.catalog)) }
      } catch (cancelled: CancellationException) {
        catalogBootstrap.retryWhenEligible()
        throw cancelled
      } catch (_: PerfectIconCooldownException) {
        catalogBootstrap.retryWhenEligible()
        mutableState.update { it.copy(error = PerfectPackError.COOLDOWN) }
      } catch (_: Exception) {
        catalogBootstrap.failed(System.currentTimeMillis())
        mutableState.update { it.copy(error = PerfectPackError.CHECK) }
      } finally {
        withContext(NonCancellable) {
          updateCache()
          mutableState.update { it.copy(checking = false, progress = null) }
        }
      }
    }.also { checkJob = it; it.start() }
  }

  fun downloadStyles(styles: Set<String>) {
    if (styles.isEmpty()) return
    syncStyles(styles.map { it.ifEmpty { "default" } }.toSet(), forceDownload = false)
  }

  fun repairResources() {
    val downloaded = state.value.catalog?.downloadedStyles.orEmpty().map { it.ifEmpty { "default" } }.toSet()
    if (downloaded.isNotEmpty()) syncStyles(downloaded, forceDownload = true)
  }

  private fun syncStyles(styles: Set<String>, forceDownload: Boolean) {
    if (!canStart()) return
    mutableState.update {
      it.copy(
        refreshing = true,
        progress = null,
        error = null,
        syncingStyles = styles,
        syncStartedAtElapsedMillis = SystemClock.elapsedRealtime(),
      )
    }
    scope.launch {
      try {
        val catalog = withContext(Dispatchers.IO) {
          repository.catalog(refresh = true, forceDownload = forceDownload, styles = styles) { progress ->
            mutableState.update { it.copy(progress = progress) }
          }
        }
        if (catalog != null) invalidateMaskPreview()
        mutableState.update {
          it.copy(
            catalog = catalog ?: it.catalog,
            error = if (catalog == null) PerfectPackError.CATALOG else null,
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: PerfectIconCooldownException) {
        mutableState.update { it.copy(error = PerfectPackError.COOLDOWN) }
      } catch (failure: IOException) {
        android.util.Log.w("KeiHomePerfectIcons", "Repository snapshot download failed", failure)
        mutableState.update { it.copy(error = PerfectPackError.NETWORK) }
      } catch (_: Exception) {
        mutableState.update { it.copy(error = PerfectPackError.CATALOG) }
      } finally {
        withContext(NonCancellable) {
          updateCache()
          mutableState.update {
            it.copy(refreshing = false, progress = null, syncingStyles = emptySet(), syncStartedAtElapsedMillis = 0)
          }
        }
      }
    }
  }

  fun generate() {
    // Use downloaded source data and/or saved custom layers. Generation stays offline.
    if (state.value.busy) return
    if (!state.value.canGenerate) {
      mutableState.update { it.copy(error = PerfectPackError.STYLE_NEEDED) }
      return
    }
    val options = state.value.options
    val keepLatest = keepLatestGeneratedPacks()
    mutableState.update { it.copy(generating = true, progress = null, error = null) }
    scope.launch {
      var failure = PerfectPackError.INSTALLED
      try {
        withContext(Dispatchers.IO) {
          val installed = perfectInstalledIconNames(app)
          if (!state.value.ready && options.installedOnly &&
            state.value.customStaticIds.none { it in installed }) {
            mutableState.update { it.copy(error = PerfectPackError.EMPTY) }
            return@withContext
          }
          failure = PerfectPackError.GENERATE
          val result = repository.generate(options, installed) { progress ->
            mutableState.update { it.copy(progress = progress) }
          }
          if (result.mapped <= 0) {
            mutableState.update { it.copy(error = PerfectPackError.EMPTY) }
            return@withContext
          }
          failure = PerfectPackError.LOCAL
          // Save the file before import so process death can recover the completed ZIP locally.
          persistence.writeLastGenerated(result, options, "")
          // A later entry must recover this publication if import fails or is cancelled.
          loaded = false
          mutableState.update { it.copy(result = result, generatedOptions = options, pack = null) }
          failure = PerfectPackError.IMPORT
          val pack = importGenerated(result, options, keepLatest)
          persistence.writeLastGenerated(result, options, pack.id)
          if (keepLatest) prunePrevious(pack, result.file)
          withContext(Dispatchers.Main.immediate) { onGenerated() }
          val targets = iconPackTargets(app) { coroutineContext.ensureActive() }
          val mappings = os.kei.hyper.home.data.RecommendedIconMappings.snapshot(app)
          val preserved = os.kei.hyper.home.data.PreservedIcons.snapshot(app)
          mutableState.update { it.copy(pack = iconPackCardData(pack, targets, mappings, preserved)) }
          val catalog = repository.catalog(refresh = false)
          loaded = true
          mutableState.update { it.copy(catalog = catalog ?: it.catalog) }
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (error: Exception) {
        android.util.Log.w("KeiHomePerfectIcons", "Local icon pack generation failed", error)
        mutableState.update { it.copy(error = failure) }
      } finally {
        withContext(NonCancellable) {
          updateCache()
          mutableState.update { it.copy(generating = false, progress = null) }
        }
      }
    }
  }

  fun updateCooldown() {
    mutableState.update {
      if (it.retryAtMillis <= System.currentTimeMillis()) {
        it.copy(retryAtMillis = 0, error = it.error.takeUnless { error -> error == PerfectPackError.COOLDOWN })
      } else it
    }
  }

  private fun canStart(): Boolean = !state.value.busy &&
    state.value.retryAtMillis <= System.currentTimeMillis()

  private suspend fun updateCache(expected: PerfectPackState? = null) {
    withContext(Dispatchers.IO) {
      try {
        val bytes = repository.cacheBytes()
        val resourceBytes = repository.resourceBytes()
        val retry = repository.retryAtMillis()
        val local = repository.localStatus()
        val history = repository.syncHistory()
        val remote = repository.remoteStatus()
        val issue = if (local.health == PerfectLocalHealth.CORRUPT) PerfectSyncIssue.CORRUPT
        else when (history.issue) {
          PerfectSyncFailure.FAILED -> PerfectSyncIssue.FAILED
          PerfectSyncFailure.INTERRUPTED -> PerfectSyncIssue.INTERRUPTED
          null -> null
        }
        mutableState.update {
          if (expected != null && it !== expected) it else it.copy(
            cacheBytes = bytes,
            resourceBytes = resourceBytes,
            retryAtMillis = retry,
            remote = retainPerfectCatalogMetadata(it.remote, remote, it.catalog),
            syncIssue = issue,
            syncIssueAtMillis = if (issue == PerfectSyncIssue.CORRUPT) local.corruptAtMillis else history.issueAtMillis,
            lastSuccessfulSyncAtMillis = history.lastSuccessfulSyncAtMillis,
            catalog = local.catalog.takeIf { local.health == PerfectLocalHealth.READY },
          )
        }
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (_: Exception) {
        mutableState.update {
          if (expected != null && it !== expected) it else it.copy(error = it.error ?: PerfectPackError.LOCAL)
        }
      }
    }
  }

  private suspend fun importGenerated(
    result: PerfectIconResult,
    options: PerfectIconOptions,
    keepLatest: Boolean = keepLatestGeneratedPacks(),
  ): IconPackDescriptor = when (
    val imported = packs.importPerfectPublication(
      result.file,
      app.getString(os.kei.hyper.home.R.string.perfect_icons_title) + " · " +
        (if (result.revision == "custom-static") app.getString(os.kei.hyper.home.R.string.perfect_custom_tab)
        else options.style.ifEmpty { app.getString(os.kei.hyper.home.R.string.perfect_icons_style_default) })
          .take(96) + ".zip",
      keepLatest,
    )
  ) {
    is IconPackImportResult.Success -> imported.pack
    is IconPackImportResult.Failure ->
      throw IOException("Generated pack import failed: ${imported.message}", imported.cause)
  }

  private suspend fun prunePrevious(pack: IconPackDescriptor, file: File) {
    try {
      packs.prunePerfectPublications(pack, file)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      android.util.Log.w("KeiHomePerfectIcons", "Previous generated packs could not be cleaned", failure)
    }
  }
}

internal fun normalizePerfectStyleKey(style: String): String = style.ifEmpty { "default" }

internal fun affectedPerfectCompletionStyle(
  activeFallback: os.kei.hyper.home.data.SystemIconFallback,
  removedStyles: Set<String>?,
): String? {
  val activeStyle = activeFallback.perfectStyle?.let(::normalizePerfectStyleKey) ?: return null
  if (removedStyles == null) return activeStyle
  val normalizedRemoved = removedStyles.mapTo(hashSetOf(), ::normalizePerfectStyleKey)
  return activeStyle.takeIf { it in normalizedRemoved }
}
