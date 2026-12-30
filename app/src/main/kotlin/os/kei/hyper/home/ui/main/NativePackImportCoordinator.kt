package os.kei.hyper.home.ui.main

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.nonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import os.kei.hyper.home.R
import os.kei.hyper.home.data.AppPreferences
import os.kei.hyper.home.data.AppPreferencesState
import os.kei.hyper.home.data.ColorOsStyle
import os.kei.hyper.home.data.IconPackAppearance
import os.kei.hyper.home.iconpack.ColorOsProgressReporter
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackException
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackPreviewRepository
import os.kei.hyper.home.iconpack.IconPackRepository
import os.kei.hyper.home.iconpack.IconPackScanResult
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.effectiveDarkIconDimming
import os.kei.hyper.home.iconpack.effectiveStaticAppearanceEnabled
import os.kei.hyper.home.iconpack.resolvePackIncludePalette
import os.kei.hyper.home.iconpack.resolvedPackAppearance
import os.kei.hyper.home.iconpack.apple.AppleIconRepository
import os.kei.hyper.home.iconpack.resolveBuiltinIconPack
import os.kei.hyper.home.status.AppLogStore
import os.kei.hyper.home.status.FrameworkConnection
import os.kei.hyper.home.status.IconImportLocalState
import os.kei.hyper.home.status.IconPackHandoff
import os.kei.hyper.home.status.IconPackHandoffs
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.status.NativeImportReceiptRetries
import os.kei.hyper.home.status.RuntimeStatusUiState
import os.kei.hyper.home.status.SystemIconThemeReport
import os.kei.hyper.home.status.pendingReceiptOperation
import os.kei.hyper.home.ui.apple.ApplePackController
import os.kei.hyper.home.ui.apple.ApplePackError

/**
 * Owns icon-pack catalog loading, local ZIP/MTZ import/removal, native Themes handoff & receipt
 * tracking, and ColorOS pack application previously inline in [HomeViewModel].
 */
internal class NativePackImportCoordinator(
  private val application: Application,
  private val scope: CoroutineScope,
  private val preferences: AppPreferences,
  private val packRepository: IconPackRepository,
  private val packPreviews: IconPackPreviewRepository,
  private val appleRepository: () -> AppleIconRepository,
  private val applePacks: () -> ApplePackController,
  private val runtime: StateFlow<RuntimeStatusUiState>,
  private val launcherIconTargets: suspend () -> List<IconPackComponent>,
  private val computePreparedFingerprint: suspend (
    String, IconPackAppearance, AppPreferencesState, IconPackDescriptor, Boolean,
  ) -> String,
  private val disableMonetForNonMonetColorOs: () -> Unit,
  private val onRefreshAppliedIconTheme: () -> Unit = {},
  private val onEditPrepared: (AppliedEditRefresh?, String) -> Unit = { _, _ -> },
) {
  private data class NativeReceiptVisibility(val observers: Int = 0, val generation: Long = 0)
  private data class ForegroundResumeState(val active: Boolean = false, val epoch: Long = 0L)

  private val iconPacksMutex = Mutex()
  private val preparedFingerprintPrefs by lazy {
    application.getSharedPreferences("icon_pack_prepared_fp_v1", Context.MODE_PRIVATE)
  }

  private val _iconPacks = MutableStateFlow(IconPacksUiState())
  val iconPacks: StateFlow<IconPacksUiState> = _iconPacks

  private val _importedPackRevision = MutableStateFlow(0)
  val importedPackRevision: StateFlow<Int> = _importedPackRevision

  var iconPacksDirty: Boolean = true
    private set

  private var nativeImportGeneration = 0L
  private var iconPackPreparationJob: Job? = null
  private val nativeReceiptVisibility = MutableStateFlow(NativeReceiptVisibility())
  private val foregroundResume = MutableStateFlow(ForegroundResumeState())
  private val nativeReceiptRetries = NativeImportReceiptRetries(SystemClock::elapsedRealtime)
  private val inSessionPendingTokens = mutableSetOf<String>()
  private val submittedForegroundEpoch = mutableMapOf<String, Long>()
  private val backgroundedTokens = mutableSetOf<String>()
  @Volatile private var lastRecheckAtElapsed: Long = Long.MIN_VALUE
  @Volatile private var dismissedImportResultToken: String? = null

  init {
    scope.launch {
      val saved = withContext(Dispatchers.IO) {
        val token = preparedFingerprintPrefs.getString("token", null)
        val fp = preparedFingerprintPrefs.getString("fingerprint", null)
        if (!token.isNullOrEmpty() && !fp.isNullOrEmpty()) token to fp else null
      }
      if (saved != null) {
        _iconPacks.update { it.copy(preparedBuildFingerprint = saved) }
      }
      readImportState()
      combine(
        IconPackImportProtocol.states(application).filterNotNull(),
        runtime.map { it.report?.iconTheme?.localId }.distinctUntilChanged(),
      ) { stored, activeLocalId -> stored to activeLocalId }.collect { (stored, activeLocalId) ->
        stored.result?.takeIf { it.imported }?.let { result ->
          val id = requireNotNull(result.localId)
          val palette = stored.componentPalette[id]
          preferences.recordColorOsComponent(
            result.sourceId, id, confirmedPalette = palette, onlyIfMissing = palette == null,
          )
        }
        val presented = stored.presentationResult(Process.myUid() / 100_000)
        val filtered = presented?.takeUnless {
          !it.imported && !it.pending && it.token.isNotEmpty() && it.token == dismissedImportResultToken
        }
        val derivedAutoApplyIssue = deriveAutoApplyIssue(
          stored = stored,
          autoApplyEnabled = preferences.state.value.autoApplyIconPack,
          activeLocalId = activeLocalId,
          dismissedToken = dismissedImportResultToken,
        )
        _iconPacks.update {
          val token = stored.pendingToken
          val restored = token != null && token !in inSessionPendingTokens
          if (restored) backgroundedTokens += token
          val retainedIssue = it.autoApplyIssue?.takeIf { existing ->
            existing.token == stored.result?.token &&
              (existing.token.isEmpty() || existing.token != dismissedImportResultToken) &&
              (activeLocalId == null || existing.localId != activeLocalId)
          }
          val activePending = stored.pendingSource ?: it.nativeImporting.takeIf { _ -> it.preparing }
          it.copy(
            nativeAssociations = stored.associations,
            nativeSources = stored.allSources,
            nativeResult = filtered,
            autoApplyIssue = retainedIssue ?: derivedAutoApplyIssue,
            nativeImporting = activePending,
            nativeImportingToken = token ?: it.nativeImportingToken.takeIf { _ -> it.preparing },
            nativeImportingStartedAt = if (token != null) stored.request?.startedAt
              else it.nativeImportingStartedAt.takeIf { _ -> it.preparing },
            nativeImportingRestored = restored,
            nativeImportBackgrounded = token != null && token in backgroundedTokens,
          )
        }
      }
    }
    scope.launch {
      combine(
        IconPackImportProtocol.states(application).map { it?.pendingReceiptOperation(Process.myUid() / 100_000) },
        FrameworkConnection.service,
        nativeReceiptVisibility,
      ) { operation, service, visibility ->
        if (visibility.observers > 0 && service != null && operation != null) {
          Triple(operation, service, visibility)
        } else null
      }.distinctUntilChanged().collectLatest { observation ->
        val (operation, service, visibility) = observation ?: return@collectLatest
        nativeReceiptRetries.observe(operation) {
          val now = SystemClock.elapsedRealtime()
          if (lastRecheckAtElapsed != Long.MIN_VALUE && now - lastRecheckAtElapsed in 0L until FOREGROUND_RECHECK_COOLDOWN_MS) {
            return@observe
          }
          lastRecheckAtElapsed = now
          IconPackImportProtocol.recheck(application, service, operation) {
            nativeReceiptVisibility.value == visibility && FrameworkConnection.service.value === service
          }
        }
      }
    }
    scope.launch {
      combine(
        IconPackImportProtocol.states(application).map { it?.pendingReceiptOperation(Process.myUid() / 100_000) },
        FrameworkConnection.service,
        foregroundResume,
        _iconPacks.map { it.preparing }.distinctUntilChanged(),
      ) { operation, service, fg, preparing ->
        if (fg.active && service != null && operation != null && !preparing) {
          Triple(operation, service, fg.epoch)
        } else null
      }.distinctUntilChanged().collectLatest { resume ->
        val (operation, service, fgEpoch) = resume ?: return@collectLatest
        if (submittedForegroundEpoch[operation.token] == fgEpoch) return@collectLatest
        val now = SystemClock.elapsedRealtime()
        if (lastRecheckAtElapsed != Long.MIN_VALUE && now - lastRecheckAtElapsed in 0L until FOREGROUND_RECHECK_COOLDOWN_MS) {
          return@collectLatest
        }
        lastRecheckAtElapsed = now
        _iconPacks.update { it.copy(nativeRechecking = true) }
        try {
          IconPackImportProtocol.recheck(application, service, operation) {
            foregroundResume.value.active && FrameworkConnection.service.value === service
          }
          onRefreshAppliedIconTheme()
        } finally {
          _iconPacks.update { it.copy(nativeRechecking = false) }
        }
      }
    }
  }

  fun onForegroundResumed() {
    foregroundResume.update { ForegroundResumeState(active = true, epoch = it.epoch + 1L) }
  }

  fun onForegroundPaused() {
    foregroundResume.update { it.copy(active = false) }
  }

  fun backgroundNativeImport() {
    val token = _iconPacks.value.nativeImportingToken
    if (token != null) backgroundedTokens += token
    _iconPacks.update { it.copy(nativeImportBackgrounded = true) }
  }

  fun markDirty() {
    iconPacksDirty = true
  }

  fun bumpImportedRevisionAndRefresh() {
    _importedPackRevision.value++
    iconPacksDirty = true
    scope.launch { readIconPacks() }
  }

  fun markDirtyAndRefresh() {
    iconPacksDirty = true
    scope.launch { readIconPacks() }
  }

  suspend fun observeNativeImportReceipts(): Nothing {
    nativeReceiptVisibility.update { it.copy(observers = it.observers + 1, generation = it.generation + 1) }
    try {
      awaitCancellation()
    } finally {
      nativeReceiptVisibility.update { it.copy(observers = it.observers - 1, generation = it.generation + 1) }
    }
  }

  suspend fun readImportState(): IconImportLocalState? = try {
    withContext(Dispatchers.IO) { IconPackImportProtocol.state(application) }
  } catch (cancelled: CancellationException) {
    throw cancelled
  } catch (failure: Exception) {
    android.util.Log.e("KeiHomePackImport", "Local import receipt unavailable", failure)
    _iconPacks.update { it.copy(error = failure.message.orEmpty()) }
    null
  }

  fun importIconPack(uri: Uri) {
    if (_iconPacks.value.importing || _iconPacks.value.removing != null || _iconPacks.value.preparing ||
      _iconPacks.value.nativeImporting != null || applePacks().state.value.progress != null
    ) return
    _iconPacks.update {
      it.copy(
        importing = true, error = null, importName = null,
        localImportProgress = IconPackOperationProgress(IconPackOperation.LOCAL_IMPORT, IconPackStep.READING_FILE, 0),
      )
    }
    scope.launch {
      try {
        var lastBytesAt = 0L
        when (val result = packRepository.import(
          uri,
          onBytes = bytes@{ done, total ->
            val now = System.nanoTime()
            if (now - lastBytesAt < 100_000_000L && done != total) return@bytes
            lastBytesAt = now
            _iconPacks.update {
              it.copy(
                localImportProgress = IconPackOperationProgress(
                  IconPackOperation.LOCAL_IMPORT, IconPackStep.READING_FILE,
                  if (total == null) 0 else (done.toDouble() / total * 44).toInt(),
                  (done / 1024).toInt(), ((total ?: 0) / 1024).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                  inKiB = true,
                ),
              )
            }
          },
          onValidating = {
            _iconPacks.update {
              it.copy(
                localImportProgress = IconPackOperationProgress(
                  IconPackOperation.LOCAL_IMPORT, IconPackStep.VALIDATING_FILE, 45,
                ),
              )
            }
          },
        )) {
          is os.kei.hyper.home.iconpack.IconPackImportResult.Success -> {
            _iconPacks.update {
              it.copy(
                localImportProgress = IconPackOperationProgress(
                  IconPackOperation.LOCAL_IMPORT, IconPackStep.FINISHING, 95,
                ),
              )
            }
            _importedPackRevision.value++
            readIconPacks(setOf("imported"))
            _iconPacks.update {
              it.copy(
                importName = result.pack.displayName,
                localImportProgress = IconPackOperationProgress(
                  IconPackOperation.LOCAL_IMPORT, IconPackStep.COMPLETE, 100,
                ),
              )
            }
            delay(650)
          }
          is os.kei.hyper.home.iconpack.IconPackImportResult.Failure ->
            _iconPacks.update { it.copy(error = result.message) }
        }
      } finally {
        _iconPacks.update { it.copy(importing = false, localImportProgress = null) }
      }
    }
  }

  fun removeImportedIconPack(pack: IconPackDescriptor) {
    val state = _iconPacks.value
    if (pack.source !is IconPackSource.Imported ||
      state.removing != null || state.importing || state.nativeImporting != null
    ) return
    _iconPacks.update { it.copy(removing = pack.id, error = null) }
    scope.launch {
      try {
        iconPacksMutex.withLock {
          packRepository.removeImported(pack)
          _importedPackRevision.value++
          packPreviews.clear()
          // Keep native associations: the system's imported/applied copy still exists.
          _iconPacks.update {
            it.copy(packs = it.packs.filterNot { card -> card.pack.id == pack.id }, importName = null)
          }
        }
      } catch (cancelled: CancellationException) {
        iconPacksDirty = true
        throw cancelled
      } catch (failure: Exception) {
        readIconPacks()
        _iconPacks.update { it.copy(error = failure.readableMessage()) }
      } finally {
        _iconPacks.update { it.copy(removing = null) }
      }
    }
  }

  fun importNativeIconPack(
    original: IconPackDescriptor,
    includePalette: Boolean = true,
    appearanceOverride: IconPackAppearance? = null,
    editRefresh: AppliedEditRefresh? = null,
  ) {
    if (_iconPacks.value.removing != null || _iconPacks.value.importing || _iconPacks.value.preparing) return
    if (original.source is IconPackSource.Generated) {
      if (_iconPacks.value.nativeImporting != null) return
      applePacks().generate(
        onReady = { fresh ->
          importPreparedIconPack(fresh, includePalette, appearanceOverride, afterAppleGeneration = true, editRefresh = editRefresh)
        },
        onFailure = { error ->
          val selected = preferences.state.value
          val sourceId = selected.systemIconFallback.sourceId(original.id)
          val reason = when (error) {
            ApplePackError.EMPTY -> application.getString(R.string.apple_error_empty)
            ApplePackError.NETWORK -> application.getString(R.string.apple_error_network)
            ApplePackError.LIMITED -> application.getString(R.string.apple_error_limited)
            ApplePackError.SIZE -> application.getString(R.string.apple_error_size)
            ApplePackError.GENERATION -> application.getString(R.string.apple_error_generation)
            null -> application.getString(R.string.icon_pack_native_preparation_failed)
          }
          _iconPacks.update {
            it.copy(
              nativeResult = NativeIconImportReport(
                "", Process.myUid() / 100_000, sourceId, "PREPARATION_FAILED", message = reason,
              ),
            )
          }
        },
      )
      return
    }
    importPreparedIconPack(original, includePalette, appearanceOverride, editRefresh = editRefresh)
  }

  private fun importPreparedIconPack(
    original: IconPackDescriptor,
    includePalette: Boolean,
    appearanceOverride: IconPackAppearance?,
    afterAppleGeneration: Boolean = false,
    editRefresh: AppliedEditRefresh? = null,
  ) {
    if (_iconPacks.value.nativeImporting != null) return
    val service = FrameworkConnection.service.value ?: run {
      val selected = preferences.state.value
      _iconPacks.update {
        it.copy(
          nativeResult = NativeIconImportReport(
            "", Process.myUid() / 100_000, selected.systemIconFallback.sourceId(original.id), "UNSUPPORTED",
          ),
        )
      }
      return
    }
    val generation = ++nativeImportGeneration
    onEditPrepared(null, "")
    val selected = preferences.state.value
    val appearance = appearanceOverride ?: selected.iconPackAppearance
    val pack = original.copy(id = selected.systemIconFallback.sourceId(original.id))
    dismissedImportResultToken = null
    // Retain the previous receipt only when it is imported/pending; drop stale terminal failures.
    _iconPacks.update {
      it.copy(
        nativeImporting = pack.id, preparing = true, error = null,
        autoApplyIssue = null,
        nativeResult = it.nativeResult?.takeIf { previous -> previous.imported || previous.pending },
        generationProgress = IconPackOperationProgress(
          IconPackOperation.SYSTEM_IMPORT,
          IconPackStep.APPLICATIONS, if (afterAppleGeneration) 40 else 0, cancellable = true,
        ),
      )
    }
    val job = scope.launch(start = CoroutineStart.LAZY) {
      var handoff: IconPackHandoff? = null
      try {
        if (pack.builtinKey != null) preferences.prepareColorOsComponent(pack.id, includePalette)
        val caller = currentCoroutineContext()
        val dimming = selected.darkIconDimmingConfig
        val effectiveDim = effectiveDarkIconDimming(pack, appearance, dimming, includePalette)
        val progressPlan = IconPackGenerationProgressPlan(
          nativeArchive = pack.format == IconPackFormat.MIUI_MTZ || pack.format == IconPackFormat.MIUI_ICONS,
          monet = selected.monetUnadaptedIcons || selected.monetFullBleedIconPadding,
        )
        val progress = ColorOsProgressReporter({ value ->
          caller.ensureActive()
          if (generation == nativeImportGeneration) {
            _iconPacks.update { current ->
              val previous = current.generationProgress ?: return@update current
              current.copy(generationProgress = value.operationProgress(previous, afterAppleGeneration, progressPlan))
            }
          }
        })
        handoff = IconPackHandoffs.prepare(
          application, packRepository, packPreviews, pack,
          launcherIconTargets(), appearance, includePalette, selected.systemIconFallback,
          selected.systemAppNameMatching, selected.colorOsForOtherPacks, selected.installedIconsOnly,
          selected.completeSystemIconConfig, selected.iconMaskMode, selected.recommendedIconMappings,
          monetUnadaptedIcons = selected.monetUnadaptedIcons,
          monetFullBleedIconPadding = selected.monetFullBleedIconPadding,
          darkIconDimming = dimming,
          dynamicIconIdleRate = selected.dynamicIconIdleRate,
          aiHdIconUseForFallback = selected.aiHdIconUseForFallback,
          aiHdIconEnhanceThirdPartyPack = selected.aiHdIconEnhanceThirdPartyPack,
          onProgress = progress::update,
        )
        caller.ensureActive()
        val preparedFp = computePreparedFingerprint(original.id, appearance, selected, pack, includePalette)
        preparedFingerprintPrefs.edit()
          .putString("token", handoff.token)
          .putString("fingerprint", preparedFp)
          .apply()
        if (generation == nativeImportGeneration) {
          onEditPrepared(editRefresh, handoff.token)
          inSessionPendingTokens += handoff.token
          submittedForegroundEpoch[handoff.token] = foregroundResume.value.epoch
          _iconPacks.update {
            it.copy(
              preparing = false,
              nativeImportingToken = handoff.token,
              nativeImportingStartedAt = SystemClock.elapsedRealtime(),
              nativeImportingRestored = false,
              generationProgress = IconPackOperationProgress(
                IconPackOperation.SYSTEM_IMPORT, IconPackStep.SYSTEM_IMPORT, 94,
              ),
              preparedBuildFingerprint = handoff.token to preparedFp,
            )
          }
        }
        val result = IconPackImportProtocol.submit(
          application, service, handoff, selected.autoApplyIconPack,
          preparedPalette = if (pack.builtinKey != null) includePalette else null,
          staticAppearance = effectiveStaticAppearanceEnabled(
            pack, appearance, selected.staticAppearanceIcons, effectiveDim,
          ),
        ) ?: NativeIconImportReport(handoff.token, Process.myUid() / 100_000, pack.id, "UNCERTAIN")
        readImportState()?.let { stored ->
          _iconPacks.update { it.copy(nativeAssociations = stored.associations, nativeSources = stored.allSources) }
        }
        if (generation == nativeImportGeneration && (!result.imported || result.convertedReady == false) && !result.pending) {
          onEditPrepared(null, "")
        }
        if (generation == nativeImportGeneration && result.imported && result.convertedReady != false) {
          if (result.autoApplyToken == null) {
            _iconPacks.update {
              it.copy(
                generationProgress = IconPackOperationProgress(
                  IconPackOperation.SYSTEM_IMPORT, IconPackStep.COMPLETE, 100,
                ),
              )
            }
            delay(650)
          } else if (selected.autoApplyIconPack) {
            // Release nativeImporting while bridging progress into AUTO_APPLY so Navigation
            // launches NativeThemeApplyWindow without a dismiss/reopen flicker.
            _iconPacks.update {
              it.copy(
                nativeImporting = null,
                preparing = false,
                generationProgress = IconPackOperationProgress(IconPackOperation.AUTO_APPLY, IconPackStep.APPLYING, 97),
              )
            }
            delay(350)
          }
        }
      } catch (cancelled: CancellationException) {
        if (generation == nativeImportGeneration) {
          onEditPrepared(null, "")
          _iconPacks.update {
            it.copy(error = application.getString(R.string.coloros_generation_cancelled))
          }
        }
        throw cancelled
      } catch (failure: Exception) {
        if (generation == nativeImportGeneration) onEditPrepared(null, "")
        val step = _iconPacks.value.generationProgress?.step
        val detail = "Icon import failed at $step, format=${pack.format}, token=${handoff?.token ?: "none"}"
        android.util.Log.e("KeiHomePackImport", detail, failure)
        val causes = generateSequence<Throwable>(failure) { it.cause }.take(5).joinToString(" | ") {
          "${it.javaClass.simpleName}: ${it.message.orEmpty().take(512)}"
        }
        withContext(Dispatchers.IO) { AppLogStore.record(application, AppLogStore.Level.ERROR, "$detail: $causes") }
        val stored = readImportState()
        if (generation != nativeImportGeneration) return@launch
        val readable = formatImportFailureMessage(
          failure = failure,
          formatUnavailable = { style ->
            val label = if (style == "default" || style.isEmpty()) {
              application.getString(R.string.perfect_icons_style_default)
            } else style
            application.getString(R.string.icon_pack_perfect_fallback_unavailable, label)
          },
          formatChanged = { application.getString(R.string.icon_pack_perfect_fallback_changed) },
          fallback = { it.readableMessage() },
        )
        if (stored?.pendingSource == pack.id) _iconPacks.update { it.copy(error = readable) }
        else _iconPacks.update {
          it.copy(
            nativeResult = NativeIconImportReport(
              handoff?.token.orEmpty(),
              Process.myUid() / 100_000, pack.id, if (handoff == null) "PREPARATION_FAILED" else "FAILED",
              message = readable,
            ),
          )
        }
      } finally {
        val pending = nonCancellable {
          withContext(Dispatchers.IO) {
            // Unknown storage state must retain the handoff, never turn into a false failure/cleanup.
            val stored = readImportState()
            if (stored == null && handoff != null) pack.id else stored?.pendingSource
          }
        }
        if (pending != pack.id) handoff?.file?.delete()
        if (generation == nativeImportGeneration) {
          // The IO snapshot is for handoff ownership only; use the current ordered state
          // for UI, since a newer receipt may have arrived while returning to Main.
          val current = IconPackImportProtocol.states(application).value
          _iconPacks.update {
            it.copy(
              nativeImporting = if (current == null) pending else current.pendingSource,
              preparing = false, generationProgress = null,
            )
          }
          iconPackPreparationJob = null
        }
      }
    }
    iconPackPreparationJob = job
    job.start()
  }

  fun cancelIconPackPreparation() {
    if (_iconPacks.value.preparing) iconPackPreparationJob?.cancel()
  }

  fun reportAutoApplySucceeded() {
    _iconPacks.update { it.copy(autoApplyIssue = null) }
  }

  fun reportAutoApplyIssue(
    report: NativeIconImportReport,
    reason: NativeAutoApplyFailureReason,
    detail: String? = null,
  ) {
    val localId = report.localId?.takeIf { it.isNotBlank() } ?: return
    if (runtime.value.report?.iconTheme?.localId == localId) {
      _iconPacks.update { it.copy(autoApplyIssue = null) }
      return
    }
    val cleanedDetail = detail?.trim()?.takeIf { it.isNotEmpty() }
      ?: report.message?.trim()?.takeIf { it.isNotEmpty() }
    scope.launch(Dispatchers.IO) {
      AppLogStore.record(
        application,
        AppLogStore.Level.WARN,
        "Automatic icon apply ${reason.name}, source=${report.sourceId}, localId=$localId" +
          (cleanedDetail?.let { ": ${it.take(300)}" }.orEmpty()),
      )
    }
    _iconPacks.update {
      it.copy(
        autoApplyIssue = NativeAutoApplyIssue(
          token = report.token,
          sourceId = report.sourceId,
          localId = localId,
          reason = reason,
          detail = cleanedDetail,
        ),
      )
    }
  }

  fun dismissIconPackImportFailure() {
    _iconPacks.update { current ->
      val existing = current.nativeResult
      val dismissedToken = existing?.takeIf { (!it.imported || it.convertedReady == false) && !it.pending }
        ?.token?.takeIf { it.isNotEmpty() }
        ?: current.autoApplyIssue?.token?.takeIf { it.isNotEmpty() }
      if (dismissedToken != null) {
        dismissedImportResultToken = dismissedToken
      }
      current.copy(
        error = null,
        autoApplyIssue = null,
        nativeResult = existing?.takeIf { it.pending || (it.imported && it.convertedReady != false) },
      )
    }
  }

  fun currentFallbackSource(
    theme: SystemIconThemeReport? = runtime.value.report?.iconTheme,
    catalog: IconPacksUiState = _iconPacks.value,
    ownedColorOs: Map<String, Boolean> = preferences.state.value.colorOsComponents,
  ): IconPackDescriptor? {
    val active = theme?.localId ?: return null
    return currentIconPackSource(active, theme.title, catalog, ownedColorOs, ::colorOsDisplayName)
  }

  fun updateCurrentSystemFallback(editRefresh: AppliedEditRefresh? = null) {
    val pack = currentFallbackSource() ?: return
    val active = runtime.value.report?.iconTheme?.localId
    val colorOs = pack.id.startsWith("coloros:")
    val appearance = if (colorOs) {
      resolvedPackAppearance(pack.id, preferences.state.value.iconPackAppearance)
    } else null
    importNativeIconPack(
      pack,
      includePalette = resolvePackIncludePalette(pack, active, preferences.state.value.colorOsComponents),
      appearanceOverride = appearance,
      editRefresh = editRefresh,
    )
  }

  fun recheckNativeIconImport() {
    val service = FrameworkConnection.service.value ?: return
    val operation = IconPackImportProtocol.states(application).value
      ?.pendingReceiptOperation(Process.myUid() / 100_000) ?: return
    if (_iconPacks.value.nativeRechecking) return
    lastRecheckAtElapsed = SystemClock.elapsedRealtime()
    _iconPacks.update { it.copy(nativeRechecking = true) }
    scope.launch {
      try {
        IconPackImportProtocol.recheck(application, service, operation) {
          FrameworkConnection.service.value === service
        }
        onRefreshAppliedIconTheme()
      } finally {
        _iconPacks.update { it.copy(nativeRechecking = false) }
      }
    }
  }

  fun abandonPendingNativeImport() {
    nativeImportGeneration++
    onEditPrepared(null, "")
    iconPackPreparationJob?.cancel()
    iconPackPreparationJob = null
    _iconPacks.update { current ->
      current.copy(
        nativeImporting = null,
        nativeImportingToken = null,
        nativeImportingStartedAt = null,
        nativeImportingRestored = false,
        nativeImportBackgrounded = false,
        nativeRechecking = false,
        preparing = false,
        generationProgress = null,
        nativeResult = current.nativeResult?.takeUnless { it.pending || it.token == current.nativeImportingToken },
      )
    }
    scope.launch(Dispatchers.IO) {
      IconPackImportProtocol.abandonPending(application)
    }
  }

  private companion object {
    const val FOREGROUND_RECHECK_COOLDOWN_MS = 3_000L
  }

  suspend fun readIconPacks(families: Set<String> = iconPackCatalogFamilies) = iconPacksMutex.withLock {
    val activeFamilies = families.filterTo(linkedSetOf()) { it in iconPackCatalogFamilies }
    if (activeFamilies.isEmpty()) return@withLock
    if (activeFamilies == iconPackCatalogFamilies) iconPacksDirty = false
    if ("apple" in activeFamilies) applePacks().refreshTargetsIfLoaded()
    _iconPacks.update {
      it.copy(
        loading = true, loadingSections = activeFamilies,
        failedSources = if (activeFamilies == iconPackCatalogFamilies) 0 else it.failedSources, error = null,
      )
    }
    try {
      // Receipts are cheap and needed by cards as soon as the first family is published.
      readImportState()?.let { stored ->
        _iconPacks.update { it.copy(nativeAssociations = stored.associations, nativeSources = stored.allSources) }
      }
      val catalog = ProgressiveIconPackCatalog(_iconPacks.value.packs)
      val failures = mutableMapOf<String, Int>()
      val errors = mutableMapOf<String, String>()
      val allLoaders: Map<String, suspend () -> IconPackScanResult> = linkedMapOf(
        "builtin" to { packRepository.listBuiltins() },
        "installed" to { packRepository.listInstalled() },
        "imported" to { packRepository.listImported() },
        "apple" to { IconPackScanResult(listOfNotNull(appleRepository().descriptor()), emptyList()) },
      )
      val loaders = allLoaders.filterKeys { it in activeFamilies }
      coroutineScope {
        val targets = async { launcherIconTargets() }
        publishCatalogFamilies(loaders.mapValues { (family, load) ->
          suspend {
            val scan = traceIconInformation(family, load)
            val resolvedTargets = targets.await()
            val mappings = os.kei.hyper.home.data.RecommendedIconMappings.snapshot(application)
            val preserved = os.kei.hyper.home.data.PreservedIcons.snapshot(application)
            val cards = withContext(Dispatchers.Default) {
              val caller = currentCoroutineContext()
              scan.packs.map { caller.ensureActive(); iconPackCardData(it, resolvedTargets, mappings, preserved) }
            }
            cards to scan.failures.size
          }
        }) { family, result ->
          val cards = result.getOrNull()?.let { (cards, count) ->
            failures[family] = count
            catalog.replace(family, cards)
          }
          result.exceptionOrNull()?.let { failure ->
            failures[family] = 1
            errors[family] = failure.message.orEmpty()
          }
          _iconPacks.update { state ->
            state.copy(
              packs = cards ?: state.packs,
              loadingSections = state.loadingSections - family,
              failedSources = failures.values.sum(),
              error = if (errors.isEmpty()) state.error else
                iconPackCatalogFamilies.mapNotNull { errors[it] }.joinToString("\n"),
            )
          }
        }
      }
      if (activeFamilies == iconPackCatalogFamilies) _iconPacks.update { it.copy(scanned = true) }
    } catch (cancelled: CancellationException) {
      iconPacksDirty = true
      throw cancelled
    } catch (failure: Exception) {
      _iconPacks.update { it.copy(error = failure.message.orEmpty()) }
    } finally {
      _iconPacks.update { it.copy(loading = false, loadingSections = emptySet()) }
    }
  }

  fun applyColorOs(inspiration: Boolean = false) {
    if (_iconPacks.value.let { it.importing || it.preparing || it.nativeImporting != null || it.removing != null }) return
    val selected = preferences.state.value
    val style = if (inspiration) ColorOsStyle.INSPIRATION else selected.colorOsStyle
      .takeUnless { it.usesMonet } ?: ColorOsStyle.CLASSIC
    preferences.setColorOsStyle(style)
    if (style.usesMonet) preferences.setMonetInspiration(true)
    val key = style.builtinKey(selected.colorOsArtPlus)
    fun publish(pack: IconPackDescriptor) {
      // An ordinary ColorOS component has no palette template.
      if (!style.usesMonet) disableMonetForNonMonetColorOs()
      importNativeIconPack(
        pack.copy(
          id = style.importSourceId(pack.id, selected.iconPackAppearance),
          displayName = colorOsDisplayName(style, selected.colorOsArtPlus),
        ),
        includePalette = style.usesMonet,
      )
    }
    val loaded = _iconPacks.value.packs.map { it.pack }
    loaded.firstOrNull { it.builtinKey == key }?.let { publish(it); return }
    _iconPacks.update {
      it.copy(
        preparing = true, error = null,
        generationProgress = IconPackOperationProgress(
          IconPackOperation.SYSTEM_IMPORT, IconPackStep.APPLICATIONS, 0, cancellable = true,
        ),
      )
    }
    val job = scope.launch(start = CoroutineStart.LAZY) {
      try {
        val pack = resolveBuiltinIconPack(key, loaded, packRepository::listBuiltins)
          ?: throw IconPackException(application.getString(R.string.pack_local_unavailable))
        ensureActive()
        _iconPacks.update { it.copy(preparing = false, generationProgress = null) }
        publish(pack)
      } catch (cancelled: CancellationException) {
        throw cancelled
      } catch (failure: Exception) {
        _iconPacks.update { it.copy(error = failure.message.orEmpty()) }
      } finally {
        if (iconPackPreparationJob === currentCoroutineContext()[Job]) {
          _iconPacks.update { it.copy(preparing = false, generationProgress = null) }
          iconPackPreparationJob = null
        }
      }
    }
    iconPackPreparationJob = job
    job.start()
  }

  private fun colorOsDisplayName(style: ColorOsStyle, art: Boolean): String =
    if (style.usesMonet) application.getString(R.string.pack_style_inspiration)
    else "ColorOS · ${application.getString(colorOsStyleLabel(style))} · ART${if (art) "+" else "-"}"

  private fun Throwable.readableMessage(): String =
    message?.trim()?.takeIf { it.isNotEmpty() } ?: javaClass.simpleName
}

internal fun deriveAutoApplyIssue(
  stored: IconImportLocalState,
  autoApplyEnabled: Boolean,
  activeLocalId: String?,
  dismissedToken: String?,
): NativeAutoApplyIssue? {
  if (!autoApplyEnabled) return null
  val report = stored.result ?: return null
  if (!report.imported || report.convertedReady == false) return null
  val localId = report.localId?.takeIf { it.isNotBlank() } ?: return null
  if (report.autoApplyToken != null) return null
  if (report.message.isNullOrBlank()) return null
  if (report.token.isNotEmpty() && (report.token == dismissedToken || report.token in stored.navigated)) return null
  if (activeLocalId != null && localId == activeLocalId) return null
  return NativeAutoApplyIssue(
    token = report.token,
    sourceId = report.sourceId,
    localId = localId,
    reason = NativeAutoApplyFailureReason.AUTHORIZATION_UNAVAILABLE,
    detail = report.message.trim().takeIf { it.isNotEmpty() },
  )
}

internal fun findPerfectFallbackUnavailable(
  failure: Throwable,
): os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableException? =
  generateSequence<Throwable>(failure) { it.cause }
    .take(8)
    .filterIsInstance<os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableException>()
    .firstOrNull()

internal fun formatImportFailureMessage(
  failure: Throwable,
  formatUnavailable: (style: String) -> String,
  formatChanged: () -> String,
  fallback: (Throwable) -> String = {
    it.message?.trim()?.takeIf { msg -> msg.isNotEmpty() } ?: it.javaClass.simpleName
  },
): String {
  val unavailable = findPerfectFallbackUnavailable(failure) ?: return fallback(failure)
  return when (unavailable.reason) {
    os.kei.hyper.home.iconpack.perfect.PerfectFallbackUnavailableReason.SOURCE_CHANGED -> formatChanged()
    else -> formatUnavailable(unavailable.style)
  }
}
