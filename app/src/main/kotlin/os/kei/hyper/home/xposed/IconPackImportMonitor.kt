package os.kei.hyper.home.xposed

import os.kei.hyper.home.iconpack.IconPackBudgets
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.net.Uri
import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import org.json.JSONObject
import os.kei.hyper.home.iconpack.NativeAppearanceVariants
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.status.IconPackImportProtocol
import os.kei.hyper.home.status.IconPackImportRequest
import os.kei.hyper.home.status.NativeIconImportReport
import os.kei.hyper.home.status.RuntimeStatusInbox

/** Native import can block in Themes, so it has an owned worker separate from color/refresh work. */
internal class IconPackImportMonitor(
  private val preferences: () -> SharedPreferences?,
  private val onFailure: (Throwable) -> Unit,
  private val onConvertedImport: (NativeIconImportReport, ConvertedIconArchive.Proof) -> Unit,
  /** Persists fixed-appearance digests for the framework validator before Themes receives the copies. */
  private val onAppearanceVariants: (ConvertedAppearanceVariants) -> AppearanceVariantRegistration? = { null },
  /** Reverts a failed pre-registration before Themes committed the copies. */
  private val onAppearanceVariantsRollback: (ConvertedAppearanceVariants, AppearanceVariantRegistration) -> Unit = { _, _ -> },
  /** Themes removed every copy of this primary SHA-256; the validator may forget them. */
  private val onAppearanceVariantsRemoved: (String) -> Unit = {},
  private val hasAppearanceVariants: () -> Boolean = { false },
  private val onAppearanceStatus: (String) -> Unit = {},
  /** Latest Themes-verified staging for the pre-dispatch swap; null disables it. */
  private val onAppearancePrepared: (AppearanceFastSwap.State?) -> Unit = {},
  /** Themes replaced the archive after the transition; Home must reload icons in place. */
  private val onAppearanceReplaced: () -> Unit = {},
  /** Ends Home's process for a user so a new engine reads every icon; returns a status. */
  private val onLauncherRebuild: (target: NativeMonetLauncherIdentity, stillDue: () -> Boolean) -> String = { _, _ -> "unavailable" },
  /** Prunes stale system_server DRM registrations after Themes deletes superseded icon packs. */
  private val onPruneConvertedRegistrations: (
    deletedLocalIds: Set<String>,
    existingLocalIds: Set<String>,
    protectedLocalIds: Set<String>,
  ) -> Int = { _, _, _ -> 0 },
) {
  private val importLifecycle = RestartableMonitor<Context>(::ImportWatch, onFailure)
  private val appearanceLifecycle = RestartableMonitor<Context>(::AppearanceWatch, onFailure)

  fun start(context: Context) {
    importLifecycle.start(context)
    try {
      appearanceLifecycle.start(context)
    } catch (failure: Throwable) {
      importLifecycle.stop()
      throw failure
    }
  }

  fun enrich(task: StatusEnrichment) = importLifecycle.withWorker { (it as ImportWatch).enrich(task) }

  fun request() = importLifecycle.withWorker { (it as ImportWatch).request() }

  /** Coalesced on the dedicated appearance worker so slow native imports never starve night swaps. */
  fun requestAppearanceSync(delayMs: Long = APPEARANCE_SYNC_DELAY_MS) {
    if (hasAppearanceVariants()) {
      appearanceLifecycle.withWorker { (it as AppearanceWatch).requestAppearanceSync(delayMs) }
    }
  }

  /** The active icons archive changed; rebuild Home at the next screen-off ([LauncherRebuildSchedule]). */
  fun requestLauncherRebuild() = requestLauncherRebuild(structural = false)

  private fun requestLauncherRebuild(structural: Boolean) =
    appearanceLifecycle.withWorker { (it as AppearanceWatch).requestLauncherRebuild(structural) }

  private fun requestAppearanceSyncUnconditional() =
    appearanceLifecycle.withWorker { (it as AppearanceWatch).requestAppearanceSync() }

  private fun requestPostApplyPrune(delayMs: Long = POST_APPLY_PRUNE_DELAY_MS) =
    importLifecycle.withWorker { (it as ImportWatch).requestPostApplyPrune(delayMs) }

  fun stop() {
    importLifecycle.stop()
    appearanceLifecycle.stop()
  }

  fun awaitStopped(deadline: Long): Boolean {
    val importStopped = importLifecycle.awaitStopped(deadline)
    val appearanceStopped = appearanceLifecycle.awaitStopped(deadline)
    return importStopped && appearanceStopped
  }

  /**
   * Dedicated fast scheduler for fixed-appearance swaps, `/data/system/theme/icons` watching,
   * `ACTION_SCREEN_OFF`/`ON` handling, and deferred launcher rebuilds. Never blocked by slow
   * `IThemePCService` imports running on [ImportWatch].
   */
  private inner class AppearanceWatch(private val base: Context) : MonitorWorker {
    override val thread = HandlerThread("KeiHomeAppearanceSync", android.os.Process.THREAD_PRIORITY_DEFAULT).apply {
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    private val handler by lazy { Handler(thread.looper) }
    @Volatile override var closed = false
      private set
    private val registrations = MonitorRegistrations()
    override val cleanupComplete get() = registrations.complete
    private val rebuild = LauncherRebuildSchedule()
    private val restoreToken = Any()

    /** Active and staged identities from the latest sync; the watcher ignores them. */
    private var ownKeys: Set<AppearanceFileKey> = emptySet()

    /** Consecutive syncs that found Themes still writing the archive; reset by every new request. */
    private var appearanceRetries = 0

    private fun interactive(): Boolean = base.getSystemService(PowerManager::class.java)?.isInteractive != false

    fun requestLauncherRebuild(structural: Boolean) {
      if (closed) return
      handler.post {
        if (closed) return@post
        val delay = rebuild.archiveReplaced(interactive(), structural)
        if (delay == null) handler.removeCallbacks(rebuildLauncher) else scheduleRebuild(delay)
      }
    }

    private fun scheduleRebuild(delayMs: Long) {
      handler.removeCallbacks(rebuildLauncher)
      handler.postDelayed(rebuildLauncher, delayMs)
    }

    private val rebuildLauncher = Runnable {
      if (closed || !rebuild.pending) return@Runnable
      try {
        val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
        val target = checkNotNull(NativeMonetLauncherIdentity.forUserIncludingOpenMiuiHome(base, user)) { "No verified launcher" }
        val restore = if (interactive()) null else try {
          LauncherTaskReturn.capture(base, user, target.packageName, target.uid)
        } catch (failure: Exception) {
          onAppearanceStatus("Home task unavailable: ${failure.javaClass.simpleName}")
          null
        }
        val status = onLauncherRebuild(target) {
          !closed && rebuild.due(interactive())
        }
        if (!status.startsWith("restarted")) rebuild.retry()
        else if (restore != null) {
          scheduleHomeRestore(restore, user, RESTORE_DELAYS_MS, 0)
        }
        onAppearanceStatus("Launcher rebuild after the icon archive change: $status")
      } catch (failure: Exception) {
        rebuild.retry()
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        else if (!closed) onAppearanceStatus("Launcher rebuild deferred: $failure".take(512))
      }
    }

    private fun scheduleHomeRestore(
      restore: LauncherTaskReturn,
      user: Int,
      delays: LongArray,
      attempt: Int,
    ) {
      if (attempt >= delays.size) return
      handler.postDelayed({
        if (closed || interactive()) return@postDelayed
        try {
          val outcome = restore.restoreIfUncovered {
            NativeMonetPlatformMembers.currentUser.invoke(null) == user && !closed && !interactive()
          }
          when (outcome) {
            HomeRestoreOutcome.RESTORED -> onAppearanceStatus("Restored rebuilt Home while asleep")
            HomeRestoreOutcome.WAIT -> scheduleHomeRestore(restore, user, delays, attempt + 1)
            HomeRestoreOutcome.ABORT -> Unit
          }
        } catch (failure: Exception) {
          onAppearanceStatus("Home restore skipped: ${failure.javaClass.simpleName}")
        }
      }, restoreToken, delays[attempt])
    }

    private val screenReceiver = object : BroadcastReceiver() {
      override fun onReceive(context: Context, intent: Intent) {
        if (closed) return
        when (intent.action) {
          Intent.ACTION_SCREEN_OFF -> rebuild.screenOff()?.let(::scheduleRebuild)
          // Never reorder tasks or run ordinary drawer rebuilds in front of the user; structural
          // MAML <-> static rebuilds stay due so Home cannot render blank icons.
          Intent.ACTION_SCREEN_ON -> {
            handler.removeCallbacksAndMessages(restoreToken)
            val delay = rebuild.screenOn()
            if (delay == null) handler.removeCallbacks(rebuildLauncher) else scheduleRebuild(delay)
          }
        }
      }
    }

    fun requestAppearanceSync(delayMs: Long = APPEARANCE_SYNC_DELAY_MS, retry: Boolean = false) {
      if (closed) return
      handler.post {
        if (closed) return@post
        if (!retry) appearanceRetries = 0
        handler.removeCallbacks(appearanceSync)
        handler.postDelayed(appearanceSync, delayMs)
      }
    }

    private val appearanceSync = Runnable {
      if (closed) return@Runnable
      if (!hasAppearanceVariants()) {
        ownKeys = emptySet()
        onAppearancePrepared(null)
        return@Runnable
      }
      try {
        val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
        val context = userContext(base, user)
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return@Runnable
        val night = currentNightMode() ?: return@Runnable
        val palette = paletteEnabled(context)
        val result = NativeIconPackManager.syncAppearanceVariant(context, night, palette)
        ownKeys = result.prepared?.let { setOf(it.activeKey, it.stagedKey) } ?: emptySet()
        onAppearancePrepared(result.prepared)
        if (result.replaced) {
          onAppearanceReplaced()
          requestLauncherRebuild(structural = result.structural)
        }
        // Themes replaced the archive while the copy was written, typically during its own apply.
        // Its configuration change may already have been coalesced into this run, so try again.
        if (result.status.startsWith("theme-changed") && appearanceRetries < APPEARANCE_MAX_RETRIES) {
          appearanceRetries++
          requestAppearanceSync(APPEARANCE_RETRY_DELAY_MS, retry = true)
        }
        if (!result.status.startsWith("unmanaged") && !result.status.startsWith("unchanged")) {
          onAppearanceStatus("Fixed-appearance icons: ${result.status} (night=$night, palette=$palette)")
        }
      } catch (failure: Exception) {
        onAppearancePrepared(null)
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        else if (!closed) {
          if (shouldRetryAppearanceSyncFailure(failure, appearanceRetries, APPEARANCE_MAX_RETRIES)) {
            appearanceRetries++
            requestAppearanceSync(APPEARANCE_RETRY_DELAY_MS, retry = true)
          } else {
            onAppearanceStatus("Fixed-appearance icon sync failed: $failure".take(512))
          }
        }
      }
    }

    override fun start() {
      thread.start()
      handler.post {
        if (closed) return@post
        // Remove legacy staging files left under /data/system/theme/ by older releases before
        // HyperOS's periodic ThemeReceiver DRM check can flag them and trigger resetDefault.
        try {
          val removed = NativeIconPackManager.cleanupLegacyThemeDirectoryArtifacts()
          if (removed > 0) {
            onAppearanceStatus("Removed $removed legacy staging artifact(s) from /data/system/theme")
          }
        } catch (failure: Exception) {
          if (failure is InterruptedException) Thread.currentThread().interrupt()
          else if (!closed) onFailure(failure)
        }
        // Startup, hot reload and reboot: reconcile the active archive with registered copies.
        requestAppearanceSync()
        requestPostApplyPrune(POST_APPLY_PRUNE_DELAY_MS)
        try {
          base.registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
          }, null, handler, Context.RECEIVER_NOT_EXPORTED)
          registrations.own { base.unregisterReceiver(screenReceiver) }
        } catch (failure: Exception) { if (!closed) onFailure(failure) }
        try {
          // Themes writes the applied archive before sending its theme change. Share one
          // process-wide FileObserver per directory so SurfaceAppearanceObserver cannot clobber
          // this watch's inotify slot.
          val activeFile = File(ThemeAppearanceVariants.ACTIVE)
          val stopThemeWatch = SharedDirectoryObserver.process.watch(
            activeFile.parentFile!!,
            FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO,
          ) { _, path ->
            if (closed || path != activeFile.name) return@watch
            handler.post {
              if (closed) return@post
              // Our own swaps (pre-dispatch rename, Themes sync) land on a key we already know.
              // A sync now could still read the old night bit and swap back.
              val key = try {
                android.system.Os.lstat(ThemeAppearanceVariants.ACTIVE).let(AppearanceFileKey::of)
              } catch (_: android.system.ErrnoException) { null }
              if (key != null && key in ownKeys) return@post
              requestPostApplyPrune(POST_APPLY_PRUNE_DELAY_MS)
              if (!hasAppearanceVariants()) return@post
              requestAppearanceSync(APPLIED_ARCHIVE_SYNC_DELAY_MS)
            }
          }
          registrations.own(stopThemeWatch)
        } catch (failure: Exception) { if (!closed) onFailure(failure) }
      }
    }

    override fun stop() {
      closed = true
      handler.removeCallbacksAndMessages(null)
      handler.post {
        if (registrations.release(onFailure)) {
          thread.quitSafely()
        }
      }
      thread.interrupt()
    }
  }

  /** Dedicated slow worker for blocking `IThemePCService` imports, reconciliation, and variant flattening. */
  private inner class ImportWatch(private val base: Context) : MonitorWorker {
    override val thread = HandlerThread("KeiHomeIconImport", android.os.Process.THREAD_PRIORITY_DEFAULT).apply {
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    private val handler by lazy { Handler(thread.looper) }
    @Volatile override var closed = false
      private set
    private val registrations = MonitorRegistrations()
    override val cleanupComplete get() = registrations.complete
    private var prefs: SharedPreferences? = null
    private var handled: IconPackImportRequest? = null
    private var authorization: IconAutoApplyAuthorization? = null
    private var deliveryRetryToken: String? = null
    private var deliveryRetries = 0
    private val pendingPruneFile = File("/data/system/keihome-icon-imports/pending-prune-v1.json")
    private var pendingPruneRetries = 0
    private val retryDelivery = Runnable { if (!closed) request() }
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> request() }

    private var enrichment: StatusEnrichment? = null
    private val enrichStatus = Runnable {
      val task = synchronized(this) { enrichment } ?: return@Runnable
      try {
        if (!closed && !task.cancelled) task.run(task)
      } catch (failure: Exception) {
        if (!closed && !task.cancelled) onFailure(failure)
      } finally {
        synchronized(this) { if (enrichment === task) enrichment = null }
      }
    }

    @Synchronized fun enrich(task: StatusEnrichment) {
      if (closed) return
      val existing = enrichment
      if (existing?.key == task.key && existing.rebind(task.request)) return
      existing?.cancel()
      enrichment = task
      handler.removeCallbacks(enrichStatus)
      handler.post(enrichStatus)
    }

    @Synchronized fun request() {
      if (closed) return
      enrichment?.cancel()
      enrichment = null
      handler.removeCallbacks(enrichStatus)
      handler.removeCallbacks(retryDelivery)
      handler.removeCallbacks(import)
      handler.postAtFrontOfQueue(import)
    }

    fun requestPostApplyPrune(delayMs: Long = POST_APPLY_PRUNE_DELAY_MS, retry: Boolean = false) {
      if (closed) return
      handler.post {
        if (closed) return@post
        if (!retry) pendingPruneRetries = 0
        handler.removeCallbacks(postApplyPrune)
        handler.postDelayed(postApplyPrune, delayMs)
      }
    }

    /**
     * Phase 1 (post-import) cleanup: removes superseded non-active KeiHome copies immediately
     * while strictly protecting both [importedLocalId] and the currently active pack. If the
     * active pack is not yet [importedLocalId], records a durable pending marker so Phase 2
     * cleans up the previous active copy right after the user (or auto-apply) applies it.
     */
    private fun pruneAfterImport(context: Context, importedLocalId: String) {
      try {
        val currentIdentity = NativeIconPackManager.identity(context)
        val activeLocalId = currentIdentity?.localId
        val keepLocalIds = linkedSetOf(importedLocalId).apply {
          if (!activeLocalId.isNullOrBlank()) add(activeLocalId)
        }
        if (activeLocalId != importedLocalId) {
          val _ = runCatching {
            PendingPostApplyPrune.writeFile(
              pendingPruneFile,
              PendingPostApplyPrune(
                targetLocalId = importedLocalId,
                previousActiveLocalId = activeLocalId,
                createdAtMs = System.currentTimeMillis(),
              ),
            )
          }
        } else {
          PendingPostApplyPrune.deleteFile(pendingPruneFile)
        }
        val pruned = NativeIconPackManager.pruneSupersededIcons(
          context = context,
          keepLocalIds = keepLocalIds,
          activeLocalId = activeLocalId,
          activeHash = currentIdentity?.hash,
        )
        val systemPruned = onPruneConvertedRegistrations(
          pruned.deletedLocalIds,
          pruned.remainingExistingLocalIds,
          keepLocalIds,
        )
        if (pruned.deletedLocalIds.isNotEmpty() || pruned.prunedGrants > 0 ||
          pruned.prunedVariants > 0 || systemPruned > 0
        ) {
          onAppearanceStatus(
            "Superseded icon cleanup (post-import): deleted=${pruned.deletedLocalIds.size}, " +
              "grants=${pruned.prunedGrants}, variants=${pruned.prunedVariants}, system=$systemPruned",
          )
        }
      } catch (failure: Exception) {
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        else if (!closed) {
          onAppearanceStatus("Superseded icon cleanup skipped after import: ${failure.message ?: failure.javaClass.simpleName}".take(320))
        }
      }
    }

    /**
     * Phase 2 (post-apply) cleanup: runs after `/data/system/theme/icons` changes and removes
     * the now-inactive superseded copy once Themes reports `targetLocalId` as active.
     */
    private val postApplyPrune = Runnable {
      if (closed) return@Runnable
      val pending = PendingPostApplyPrune.readFile(pendingPruneFile) ?: return@Runnable
      try {
        val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
        val context = userContext(base, user)
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return@Runnable
        val identity = NativeIconPackManager.identity(context)
        if (identity == null) {
          if (pendingPruneRetries < POST_APPLY_PRUNE_MAX_RETRIES) {
            pendingPruneRetries++
            requestPostApplyPrune(POST_APPLY_PRUNE_RETRY_DELAY_MS, retry = true)
          }
          return@Runnable
        }
        val now = System.currentTimeMillis()
        when {
          identity.localId == pending.targetLocalId -> {
            val keepLocalIds = setOf(pending.targetLocalId)
            val pruned = NativeIconPackManager.pruneSupersededIcons(
              context = context,
              keepLocalIds = keepLocalIds,
              activeLocalId = pending.targetLocalId,
              activeHash = identity.hash,
            )
            val systemPruned = onPruneConvertedRegistrations(
              pruned.deletedLocalIds,
              pruned.remainingExistingLocalIds,
              keepLocalIds,
            )
            PendingPostApplyPrune.deleteFile(pendingPruneFile)
            onAppearanceStatus(
              "Superseded icon cleanup (post-apply): deleted=${pruned.deletedLocalIds.size}, " +
                "grants=${pruned.prunedGrants}, variants=${pruned.prunedVariants}, system=$systemPruned",
            )
          }
          now - pending.createdAtMs > PENDING_PRUNE_TTL_MS ||
            (!identity.default && identity.localId != null && identity.localId != pending.previousActiveLocalId) -> {
            PendingPostApplyPrune.deleteFile(pendingPruneFile)
          }
          else -> {
            // ThemeRuntimeDataProvider may commit the new localId slightly after /data/system/theme/icons
            // is written; recheck a few times before going idle until the next apply event.
            if (pendingPruneRetries < POST_APPLY_PRUNE_MAX_RETRIES) {
              pendingPruneRetries++
              requestPostApplyPrune(POST_APPLY_PRUNE_RETRY_DELAY_MS, retry = true)
            }
          }
        }
      } catch (failure: Exception) {
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        else if (!closed) {
          if (failure is ThemePcBridge.UnsupportedContract && failure.retryable &&
            pendingPruneRetries < POST_APPLY_PRUNE_MAX_RETRIES
          ) {
            pendingPruneRetries++
            requestPostApplyPrune(POST_APPLY_PRUNE_RETRY_DELAY_MS, retry = true)
          } else {
            onAppearanceStatus("Superseded icon cleanup deferred after apply: ${failure.message ?: failure.javaClass.simpleName}".take(320))
          }
        }
      }
    }

    /**
     * Registration failure keeps the imported, system-following archive. An import made without
     * the option removes copies an earlier import of the same archive registered.
     */
    private fun registerAppearanceVariants(context: Context, input: File, request: IconPackImportRequest,
      result: NativeIconPackManager.ImportResult) {
      if (request.convertedOrigin == null || result.convertedReady != true) return
      val proof = result.convertedProof ?: return
      val localId = result.localId ?: return
      if (!request.staticAppearance) {
        if (hasAppearanceVariants()) unregisterAppearanceVariants(context, proof, localId)
        return
      }
      var registration: Pair<ConvertedAppearanceVariants, AppearanceVariantRegistration>? = null
      try {
        val variants = NativeIconPackManager.registerAppearanceVariants(context, input.path, localId, proof) { digests ->
          onAppearanceVariants(digests)?.let { registration = digests to it }
        }
        onAppearanceStatus("Fixed-appearance icons registered for $localId: " +
          "${variants.flattened} selectors flattened, ${variants.paletteFlattened} with palette")
        requestAppearanceSyncUnconditional()
      } catch (unsupported: NativeAppearanceVariants.NothingToFlatten) {
        onAppearanceStatus("Fixed-appearance icons skipped for $localId: no generated selectors")
      } catch (failure: Exception) {
        registration?.let { (added, result) ->
          if (result.changed) {
            try {
              onAppearanceVariantsRollback(added, result)
            } catch (_: Exception) {}
          }
        }
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        else if (!closed) onAppearanceStatus("Fixed-appearance icons unavailable for $localId: $failure".take(512))
      }
    }

    private fun unregisterAppearanceVariants(context: Context, proof: ConvertedIconArchive.Proof, localId: String) {
      try {
        val result = NativeIconPackManager.unregisterAppearanceVariants(context, proof.icons)
        if (result.status == "absent") return
        if (result.status.endsWith("unregistered")) onAppearanceVariantsRemoved(proof.icons.sha256)
        onAppearanceStatus("Fixed-appearance icons removed for $localId: ${result.status}")
        if (result.replaced) {
          onAppearanceReplaced()
          requestLauncherRebuild(structural = result.structural)
        }
        // Publish the staging state of whatever archive is applied now.
        requestAppearanceSyncUnconditional()
      } catch (failure: Exception) {
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        else if (!closed) onAppearanceStatus("Fixed-appearance icons not removed for $localId: $failure".take(512))
      }
    }

    private val import = Runnable {
      if (closed) return@Runnable
      val request = IconPackImportProtocol.read(prefs) ?: return@Runnable
      if (request == handled) return@Runnable
      if (!IconPackImportProtocol.isValidAutoApplyToken(request.token)) return@Runnable
      var input: File? = null
      var journal: AtomicFile? = null
      var submitted = false
      var retainedStage: String? = null
      var outcome: NativeIconImportReport? = null
      var convertedProof: ConvertedIconArchive.Proof? = null
      var sendReport: ((NativeIconImportReport) -> ReceiptDeliveryResult)? = null
      var requestContext: Context = base
      val receipt = IconImportReceipt()
      fun persist(report: NativeIconImportReport, mayHaveImported: Boolean, stage: String?) {
        receipt.persist(report, stage, convertedProof) {
          save(checkNotNull(journal), report, mayHaveImported, stage, convertedProof)
        }
      }
      fun isCurrent(): Boolean = !closed && !Thread.currentThread().isInterrupted &&
        IconPackImportProtocol.read(prefs)?.let(request::sameOperation) == true &&
        NativeMonetPlatformMembers.currentUser.invoke(null) == request.userId
      fun forDelivery(report: NativeIconImportReport): NativeIconImportReport? {
        if (!isCurrent()) return null
        val approved = receipt.forDelivery(report, onConvertedImport) { failure -> if (!closed) onFailure(failure) }
        if (!request.autoApply || !approved.imported || approved.convertedReady == false) return approved
        val state = authorization?.takeIf { it.matches(request, approved) }
          ?: IconAutoApplyAuthorization(request, requireNotNull(approved.localId), SystemClock.elapsedRealtime())
            .also { authorization = it }
        return state.forDelivery(approved, SystemClock::elapsedRealtime, ::isCurrent,
          authorize = {
            NativeIconPackManager.authorizeAutoApply(requestContext, request.token, requireNotNull(approved.localId))
          },
          pause = { Thread.sleep(it) },
          onFailure = { failure -> if (!closed) onFailure(failure) })
      }
      fun scheduleDeliveryRetryIfNeeded(report: NativeIconImportReport, result: ReceiptDeliveryResult): Boolean {
        val delayMs = nextDeliveryRetryDelay(
          terminal = !report.pending,
          transientFailure = result == ReceiptDeliveryResult.TRANSIENT_FAILURE,
          retries = deliveryRetries,
        ) ?: return false
        if (!isCurrent()) return false
        handler.removeCallbacks(retryDelivery)
        if (!handler.postDelayed(retryDelivery, delayMs)) return false
        deliveryRetries++
        return true
      }
      fun deliver(report: NativeIconImportReport, allowRetry: Boolean = false): Boolean {
        val send = sendReport ?: return false
        val notification = forDelivery(report) ?: return false
        if (!isCurrent()) return false
        val result = send(notification)
        if (result == ReceiptDeliveryResult.DELIVERED) {
          if (deliveryRetryToken == request.token) deliveryRetries = 0
          return true
        }
        return failedReceiptDelivery(result, deliveryRetries, allowRetry) {
          scheduleDeliveryRetryIfNeeded(report, result)
        }
      }
      fun finishExpiredRequest(): Boolean {
        val expired = request.expiredBeforeSubmission(SystemClock.elapsedRealtime()) ?: return false
        outcome = expired
        persist(expired, false, null)
        if (deliver(expired, allowRetry = true)) handled = request
        return true
      }
      try {
        if (deliveryRetryToken != request.token) {
          deliveryRetryToken = request.token
          deliveryRetries = 0
        }
        val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
        if (user != request.userId) return@Runnable
        val context = userContext(base, user)
        requestContext = context
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return@Runnable
        sendReport = { notification ->
          try {
            val reply = context.contentResolver.call(RuntimeStatusInbox.AUTHORITY, IconPackImportProtocol.REPORT_METHOD,
              null, notification.bundle())
            when {
              reply == null -> ReceiptDeliveryResult.TRANSIENT_FAILURE
              reply.getBoolean("accepted") -> ReceiptDeliveryResult.DELIVERED
              else -> ReceiptDeliveryResult.REJECTED
            }
          } catch (cancelled: InterruptedException) {
            throw cancelled
          } catch (_: Exception) {
            ReceiptDeliveryResult.TRANSIENT_FAILURE
          }
        }
        val directory = File("/data/system/keihome-icon-imports")
        check(directory.isDirectory || directory.mkdir())
        val existingJournal = AtomicFile(File(directory, "${request.token}.json"))
        val recorded = existingJournal.baseFile.exists() || File(existingJournal.baseFile.path + ".bak").exists()
        val previous = if (recorded) runCatching {
          JSONObject(existingJournal.readFully().toString(Charsets.UTF_8))
        }.getOrNull() else null
        val stored = NativeIconImportReport.decode(previous?.optString("report")) ?: if (recorded) {
          NativeIconImportReport(request.token, user, request.sourceId, "UNCERTAIN",
            message = "Import receipt needs reconciliation")
        } else null
        // Do not acquire write/delete ownership until the persisted request identity matches.
        if (stored != null) {
          retainedStage = previous?.optString("stage")?.takeIf { it.isNotBlank() && it != "null" }
          convertedProof = ConvertedImportProofReceipt.decode(previous?.optString("convertedProof"))
          receipt.restore(request, stored, retainedStage, convertedProof)
        }
        input = File(directory, "${request.token}.mtz")
        journal = existingJournal
        if (stored != null) {
          outcome = stored
          if (stored.pending) {
            val result = NativeIconPackManager.reconcile(context, input.path, retainedStage, request.convertedOrigin)
            retainedStage = result.retainedStagePath
            convertedProof = result.convertedProof
            val report = stored.copy(status = result.status.name, localId = result.localId,
              title = result.title, message = result.message, convertedReady = result.convertedReady)
            outcome = report
            persist(report, result.mayHaveImported, retainedStage)
            val approved = if (isCurrent()) {
              receipt.forDelivery(report, onConvertedImport) { failure -> if (!closed) onFailure(failure) }
            } else null
            if (approved != null && approved.imported && approved.convertedReady != false && isCurrent()) {
              registerAppearanceVariants(context, input, request, result)
              approved.localId?.let { pruneAfterImport(context, it) }
            }
          } else if (stored.imported && retainedStage != null) {
            NativeIconPackManager.cleanupConfirmedImport(input.path, retainedStage)
            retainedStage = null
            persist(stored, previous?.optBoolean("mayHaveImported") ?: true, null)
          }
          if (deliver(checkNotNull(outcome), allowRetry = true)) handled = request
          return@Runnable
        }
        if (finishExpiredRequest()) return@Runnable
        if (!deliver(NativeIconImportReport(request.token, user, request.sourceId, "IMPORTING"))) return@Runnable
        val uri = Uri.Builder().scheme("content").authority(RuntimeStatusInbox.AUTHORITY)
          .appendPath("icon-import").appendPath(request.token).build()
        context.contentResolver.openInputStream(uri)!!.use { source ->
          input.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            while (true) {
              if (closed || Thread.currentThread().isInterrupted) throw InterruptedException()
              val count = source.read(buffer)
              if (count < 0) break
              bytes += count
              check(bytes <= IconPackBudgets.ARCHIVE_BYTES) { "Icon handoff exceeds size limit" }
              output.write(buffer, 0, count)
            }
          }
        }
        if (!isCurrent() || finishExpiredRequest()) return@Runnable
        // Journal before the native transaction: a replacement queries its outcome and never
        // blindly resubmits a call that Themes may still be processing.
        persist(NativeIconImportReport(request.token, user, request.sourceId, "IMPORTING"), true, null)
        submitted = true
        val result = try {
          NativeIconPackManager.importIcons(context, input.absolutePath, request.convertedOrigin)
        } catch (cancelled: InterruptedException) {
          // The manager throws cancellation only before native submission. Its stage is gone,
          // so this pre-submit marker can be removed and the replacement can copy the handoff.
          receipt.abandonUnsubmitted {
            journal.delete()
            check(!journal.baseFile.exists() && !File(journal.baseFile.path + ".bak").exists()) {
              "Could not discard the unsubmitted import receipt"
            }
          }
          submitted = false
          throw cancelled
        }
        retainedStage = result.retainedStagePath
        convertedProof = result.convertedProof
        val report = NativeIconImportReport(request.token, user, request.sourceId, result.status.name,
          result.localId, result.title, result.message, result.convertedReady)
        outcome = report
        persist(report, result.mayHaveImported, retainedStage)
        // Commit primary DRM approval BEFORE registering appearance copies, while still
        // registering copies BEFORE auto-apply authorization in deliver(report).
        val approved = if (isCurrent()) {
          receipt.forDelivery(report, onConvertedImport) { failure -> if (!closed) onFailure(failure) }
        } else null
        if (approved != null && approved.imported && approved.convertedReady != false && isCurrent()) {
          registerAppearanceVariants(context, input, request, result)
          approved.localId?.let { pruneAfterImport(context, it) }
        }
        if (deliver(report, allowRetry = true)) handled = request
      } catch (failure: Exception) {
        if (failure is InterruptedException) Thread.currentThread().interrupt()
        if (!submitted && outcome == null && (closed || failure is InterruptedException)) return@Runnable
        if (!closed) onFailure(failure)
        // Delivery failure cannot turn a successful native import into FAILED.
        if (outcome == null) {
          val report = NativeIconImportReport(request.token, request.userId, request.sourceId,
            if (submitted) "UNCERTAIN" else "FAILED", message = failure.message?.take(400))
          outcome = report
          if (journal != null) {
            runCatching { persist(report, submitted, retainedStage) }
              .onFailure { if (!closed) onFailure(it) }
          }
          if (!closed && !Thread.currentThread().isInterrupted) {
            runCatching { deliver(report, allowRetry = true) }
              .onSuccess { if (it) handled = request }
              .onFailure {
                if (it is InterruptedException) Thread.currentThread().interrupt()
                else onFailure(it)
              }
          }
        }
      } finally {
        receipt.releaseInput(input)
      }
    }

    override fun start() {
      thread.start()
      handler.post {
        if (closed) return@post
        try {
          prefs = preferences()
          prefs?.let { current ->
            registrations.own { current.unregisterOnSharedPreferenceChangeListener(listener) }
            current.registerOnSharedPreferenceChangeListener(listener)
          }
          // The initial mailbox scan runs ahead of any status work queued during startup.
          handler.postAtFrontOfQueue(import)
        } catch (failure: Exception) { if (!closed) onFailure(failure) }
      }
    }

    @Synchronized override fun stop() {
      closed = true
      enrichment?.cancel()
      enrichment = null
      handler.removeCallbacksAndMessages(null)
      handler.post {
        if (registrations.release(onFailure)) {
          prefs = null
          authorization = null
          thread.quitSafely()
        }
      }
      thread.interrupt()
    }
  }

  private fun userContext(base: Context, user: Int): Context =
    Context::class.java.getMethod("createContextAsUser", UserHandle::class.java, Int::class.javaPrimitiveType)
      .invoke(base, UserHandle.getUserHandleForUid(user * 100_000), 0) as Context

  private fun save(file: AtomicFile, report: NativeIconImportReport, submitted: Boolean, stage: String?,
    convertedProof: ConvertedIconArchive.Proof?) {
    val bytes = JSONObject().put("report", report.encode()).put("mayHaveImported", submitted)
      .put("stage", stage)
      .put("convertedProof", ConvertedImportProofReceipt.forReport(report, convertedProof)
        ?.let(ConvertedImportProofReceipt::encode))
      .toString().toByteArray(Charsets.UTF_8)
    val stream = file.startWrite()
    try {
      stream.write(bytes)
      stream.fd.sync()
      file.finishWrite(stream)
    } catch (failure: Throwable) { file.failWrite(stream); throw failure }
    // AtomicFile logs sync/rename failures instead of throwing. Verify the committed receipt
    // before permitting native submission or releasing its only reconciliation source.
    if (!file.readFully().contentEquals(bytes)) throw IOException("Import receipt was not committed")
  }
}

/** One logical request's authorization budget; rechecks and delivery failures cannot reset it. */
internal class IconAutoApplyAuthorization(
  private val request: IconPackImportRequest,
  private val localId: String,
  private val startedAt: Long,
) {
  private var attempts = 0
  private var finished = false
  private var authorized = false
  private var failureMessage: String? = null

  fun matches(other: IconPackImportRequest, report: NativeIconImportReport): Boolean =
    request.sameOperation(other) &&
      report.token == request.token && report.userId == request.userId &&
      report.sourceId == request.sourceId && report.localId == localId

  fun forDelivery(
    report: NativeIconImportReport,
    now: () -> Long,
    isCurrent: () -> Boolean,
    authorize: () -> Boolean,
    pause: (Long) -> Unit,
    onFailure: (Exception) -> Unit,
  ): NativeIconImportReport? {
    require(matches(request, report) && request.autoApply && report.imported && report.convertedReady != false)
    while (true) {
      if (!isCurrent()) return null
      if (!request.pending(now())) return report.copy(autoApplyToken = null,
        message = "Imported; automatic application request expired")
      if (finished) return report.copy(autoApplyToken = if (authorized) request.token else null,
        message = failureMessage?.let { "Imported; automatic application unavailable: $it".take(512) }
          ?: report.message)
      if (attempts > 0) {
        val delay = RETRY_DELAYS.getOrNull(attempts - 1)
        val elapsed = now() - startedAt
        if (delay == null || elapsed < 0 || elapsed + delay >= RETRY_WINDOW_MS) {
          finished = true
          continue
        }
        // This runs only on the owned import thread. Stop interrupts the wait; no timer outlives it.
        pause(delay)
        if (!isCurrent()) return null
        if (!request.pending(now())) continue
        if (now() - startedAt !in 0L until RETRY_WINDOW_MS) {
          finished = true
          continue
        }
      }
      attempts++
      try {
        authorized = authorize()
        finished = true // False can mean an already-consumed ticket: never retry or re-arm it.
        failureMessage = null
      } catch (cancelled: InterruptedException) {
        throw cancelled
      } catch (failure: Exception) {
        failureMessage = failure.message ?: failure.javaClass.simpleName
        if (failure !is IOException && failure !is android.os.RemoteException) finished = true
        onFailure(failure)
      }
    }
  }

  private companion object {
    val RETRY_DELAYS = longArrayOf(250, 750)
    const val RETRY_WINDOW_MS = 15_000L
  }
}

/** Keep the handoff until its terminal receipt and staging cleanup have both been committed. */
internal class IconImportReceipt {
  private var owned = false
  private var persisted: NativeIconImportReport? = null
  private var retainedStage: String? = null
  private var convertedProof: ConvertedIconArchive.Proof? = null
  private var notification: NativeIconImportReport? = null

  fun restore(request: IconPackImportRequest, report: NativeIconImportReport, stage: String?,
    proof: ConvertedIconArchive.Proof? = null) {
    check(report.token == request.token && report.sourceId == request.sourceId && report.userId == request.userId)
    owned = true
    persisted = report
    retainedStage = stage
    convertedProof = ConvertedImportProofReceipt.forReport(report, proof)
    notification = null
  }

  fun persist(report: NativeIconImportReport, stage: String?, proof: ConvertedIconArchive.Proof? = null,
    write: () -> Unit) {
    owned = true
    persisted = null
    convertedProof = null
    notification = null
    write()
    persisted = report
    retainedStage = stage
    convertedProof = ConvertedImportProofReceipt.forReport(report, proof)
  }

  fun forDelivery(report: NativeIconImportReport,
    register: (NativeIconImportReport, ConvertedIconArchive.Proof) -> Unit,
    onFailure: (Throwable) -> Unit): NativeIconImportReport {
    if (!report.imported) return report
    if (persisted != report) {
      return report.copy(status = "UNCERTAIN", convertedReady = report.convertedReady?.let { false },
        message = "Import completed; durable receipt needs reconciliation")
    }
    if (report.convertedReady != true) return report
    notification?.let { return it }
    // Keep the native approval in the private receipt for replay; public readiness also needs
    // the system runtime grant. Never register proof that has not survived a receipt commit.
    val delivered = try {
      register(report, checkNotNull(convertedProof) { "Converted import receipt has no validated proof" })
      report
    } catch (failure: Throwable) {
      if (failure is InterruptedException) Thread.currentThread().interrupt()
      onFailure(failure)
      report.copy(convertedReady = false,
        message = "Imported; converted system validation unavailable: ${failure.message}".take(512))
    }
    notification = delivered
    return delivered
  }

  fun abandonUnsubmitted(removeReceipt: () -> Unit) {
    removeReceipt()
    owned = false
    persisted = null
    retainedStage = null
    convertedProof = null
    notification = null
  }

  fun releaseInput(input: File?) {
    if (!owned || (persisted?.pending == false && retainedStage == null)) input?.delete()
  }
}

/** Private receipt evidence from successful PNG conversion approval, replayable after MTZ cleanup. */
internal object ConvertedImportProofReceipt {
  fun forReport(report: NativeIconImportReport, proof: ConvertedIconArchive.Proof?): ConvertedIconArchive.Proof? =
    proof?.takeIf { report.imported && report.convertedReady == true && valid(it) }

  fun encode(proof: ConvertedIconArchive.Proof): String {
    require(valid(proof))
    return listOf("1", proof.origin, proof.archive.sha1, proof.archive.sha256,
      proof.icons.sha1, proof.icons.sha256).joinToString("|")
  }

  fun decode(raw: String?): ConvertedIconArchive.Proof? {
    val parts = raw?.split('|') ?: return null
    if (parts.size != 6 || parts[0] != "1") return null
    return ConvertedIconArchive.Proof(parts[1], ConvertedIconArchive.Digests(parts[2], parts[3]),
      ConvertedIconArchive.Digests(parts[4], parts[5])).takeIf(::valid)
  }

  private fun valid(proof: ConvertedIconArchive.Proof): Boolean =
    ConvertedIconArchive.supportsOrigin(proof.origin) &&
      listOf(proof.archive, proof.icons).all {
        it.sha1.matches(Regex("[0-9a-f]{40}")) && it.sha256.matches(Regex("[0-9a-f]{64}"))
      }
}

private val DELIVERY_RETRY_DELAYS_MS = longArrayOf(1_500L, 4_000L)

internal enum class ReceiptDeliveryResult { DELIVERED, TRANSIENT_FAILURE, REJECTED }

internal inline fun failedReceiptDelivery(
  result: ReceiptDeliveryResult, retries: Int, allowRetry: Boolean, schedule: () -> Boolean,
): Boolean {
  if (result == ReceiptDeliveryResult.REJECTED || allowRetry && schedule()) return false
  throw IOException("Native icon import receipt delivery failed after $retries retries")
}

internal fun nextDeliveryRetryDelay(terminal: Boolean, transientFailure: Boolean, retries: Int): Long? =
  if (!terminal || !transientFailure) null else DELIVERY_RETRY_DELAYS_MS.getOrNull(retries)

private const val APPEARANCE_SYNC_DELAY_MS = 300L
/** Coalesces Themes' write with our own rename events; a sync that changes nothing is cheap. */
private const val APPLIED_ARCHIVE_SYNC_DELAY_MS = 50L
private const val APPEARANCE_RETRY_DELAY_MS = 1_500L
private const val APPEARANCE_MAX_RETRIES = 3
private const val POST_APPLY_PRUNE_DELAY_MS = 1_500L
private const val POST_APPLY_PRUNE_RETRY_DELAY_MS = 2_500L
private const val POST_APPLY_PRUNE_MAX_RETRIES = 3
private const val PENDING_PRUNE_TTL_MS = 7L * 24L * 60L * 60L * 1_000L
private val RESTORE_DELAYS_MS = longArrayOf(600L, 600L, 800L)

/** Retries transient Themes bridge unavailability while Themes restarts or reloads alongside system_server. */
internal fun shouldRetryAppearanceSyncFailure(failure: Throwable, retries: Int, maxRetries: Int): Boolean =
  failure is ThemePcBridge.UnsupportedContract && failure.retryable && retries < maxRetries

/** The global configuration as committed by system_server, not this worker's possibly stale resources. */
private fun currentNightMode(): Boolean? {
  val manager = NativeMonetPlatformMembers.activityManagerService.invoke(null)
  val configuration = NativeMonetPlatformMembers.configuration
    .invoke(manager) as? Configuration ?: return null
  return when (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) {
    Configuration.UI_MODE_NIGHT_YES -> true
    Configuration.UI_MODE_NIGHT_NO -> false
    else -> null
  }
}

/** Generated palette selectors read the packed state; older archives read the scalar enable key. */
private fun paletteEnabled(context: Context): Boolean {
  val resolver = context.contentResolver
  val packed = Settings.System.getString(resolver, NativePaletteIcon.STATE_KEY)?.toDoubleOrNull()?.toLong() ?: 0L
  return (packed ushr 48) and 1L == 1L || Settings.System.getString(resolver, NativePaletteIcon.ENABLED_KEY) == "1"
}
