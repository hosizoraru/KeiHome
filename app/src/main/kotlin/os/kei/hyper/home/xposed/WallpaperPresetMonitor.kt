package os.kei.hyper.home.xposed

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.os.UserManager
import android.util.Log
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.WallpaperPresetBinding
import os.kei.hyper.home.data.WallpaperPresetPreferences
import os.kei.hyper.home.data.WallpaperPresetResolution
import os.kei.hyper.home.data.resolveWallpaperPreset
import os.kei.hyper.home.status.WallpaperPresetProtocol as Protocol

internal class WallpaperPresetMonitor(
  private val openPreferences: () -> SharedPreferences,
  private val onLog: (Int, String) -> Unit,
  private val onFailure: (Throwable) -> Unit,
) {
  private val lifecycle = RestartableMonitor<Context>(::Watch, onFailure)

  fun start(context: Context) = lifecycle.start(context)
  fun stop() = lifecycle.stop()
  fun awaitStopped(deadline: Long) = lifecycle.awaitStopped(deadline)
  fun onUiModeChanged() = lifecycle.withWorker { (it as? Watch)?.notifyUiModeChanged() }

  private inner class Watch(private val context: Context) : MonitorWorker {
    override val thread = HandlerThread("KeiHomeWallpaperPresets", Process.THREAD_PRIORITY_BACKGROUND).apply {
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    private val applyThreadLock = Any()
    private var applyThread: HandlerThread? = null
    private var applyHandler: Handler? = null
    override val auxiliaryThreads: List<Thread> get() = synchronized(applyThreadLock) { listOfNotNull(applyThread) }

    private val handler by lazy { Handler(thread.looper) }
    private val registrations = MonitorRegistrations()
    private val presets = HyperOsWallpaperPresets(context, onLog)
    private val policy = WallpaperPresetSyncPolicy()
    private val catalogLock = Any()

    @Volatile override var closed = false
      private set
    override val cleanupComplete: Boolean get() = closed && registrations.complete
    private var cleanupQueued = false
    @Volatile private var preferences: SharedPreferences? = null
    private var prefRetries = 0
    private var catalog: HyperOsWallpaperPresets.Catalog? = null
    private var readAt = 0L
    private var revision = 0L

    private val currentUser = ActivityManager::class.java.getMethod("getCurrentUser")
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
      if (!closed) handler.post { if (!closed) evaluate(SyncTrigger.PREFS_CHANGED) }
    }
    private val scheduledRun = Runnable { runPendingApply() }
    private val retryRun = Runnable { evaluate(SyncTrigger.RETRY_TIMER) }

    fun notifyUiModeChanged() {
      if (!closed) handler.post { if (!closed) evaluate(SyncTrigger.UI_MODE_CHANGED) }
    }

    private fun evaluate(trigger: SyncTrigger) {
      if (closed) return
      if (!available()) {
        handler.removeCallbacks(scheduledRun)
        handler.removeCallbacks(retryRun)
        policy.onUnavailable(recordFailure = false)
        return
      }
      val prefs = try {
        connectPreferences()
      } catch (failure: Exception) {
        if (++prefRetries <= 3 && !closed) {
          handler.removeCallbacks(retryRun)
          handler.postDelayed(retryRun, 1_000L)
        } else {
          onFailure(failure)
        }
        return
      }
      prefRetries = 0
      val dark = isDark()
      val target = WallpaperPresetPreferences.read(prefs).forMode(dark)
      val nowMs = SystemClock.elapsedRealtime()
      when (val decision = policy.onTrigger(trigger, dark, target, nowMs)) {
        is TriggerDecision.NoOp -> {
          if (target == null) {
            handler.removeCallbacks(scheduledRun)
            handler.removeCallbacks(retryRun)
            bumpRevision()
          }
        }

        is TriggerDecision.DeferWhileApplying -> {
          if (trigger == SyncTrigger.UI_MODE_CHANGED || trigger == SyncTrigger.MANUAL_APPLY) {
            onLog(Log.INFO, "Deferring trigger=$trigger dark=$dark until active apply completes")
          }
        }

        is TriggerDecision.Run -> {
          handler.removeCallbacks(scheduledRun)
          handler.removeCallbacks(retryRun)
          if (decision.debounceMs <= 0L) {
            dispatchApply(decision.darkMode, decision.target)
          } else {
            handler.postDelayed(scheduledRun, decision.debounceMs)
          }
        }
      }
    }

    private fun runPendingApply() {
      if (closed || !available() || policy.inFlight) return
      val prefs = preferences ?: return
      val dark = isDark()
      val target = WallpaperPresetPreferences.read(prefs).forMode(dark)
      if (target == null) {
        policy.onTrigger(SyncTrigger.PREFS_CHANGED, dark, null, SystemClock.elapsedRealtime())
        bumpRevision()
        return
      }
      dispatchApply(dark, target)
    }

    private fun ensureApplyHandler(): Handler? = synchronized(applyThreadLock) {
      if (closed) return@synchronized null
      applyHandler?.let { return@synchronized it }
      val nextThread = HandlerThread("KeiHomeWallpaperPresetApply", Process.THREAD_PRIORITY_BACKGROUND).apply {
        contextClassLoader = ClassLoader.getSystemClassLoader()
        start()
      }
      val nextHandler = Handler(nextThread.looper)
      applyThread = nextThread
      applyHandler = nextHandler
      nextHandler
    }

    private fun dispatchApply(darkMode: Boolean, target: WallpaperPresetBinding) {
      if (closed || !available() || policy.inFlight) return
      val workerHandler = ensureApplyHandler() ?: return
      policy.beginApply(darkMode, target)
      workerHandler.post { executeApply(darkMode, target) }
    }

    private fun executeApply(darkMode: Boolean, target: WallpaperPresetBinding) {
      if (closed || !available()) {
        postToControl {
          policy.onUnavailable(recordFailure = false)
          bumpRevision()
        }
        return
      }
      try {
        val freshCatalog = readAndCacheInventory()
        if (closed || !available()) {
          postToControl { policy.onUnavailable(recordFailure = false) }
          return
        }
        val latestDark = isDark()
        val latestTarget = preferences?.let(WallpaperPresetPreferences::read)?.forMode(latestDark)
        if (latestDark != darkMode || latestTarget != target) {
          onLog(
            Log.INFO,
            "Aborted stale sync before apply (requested dark=$darkMode key=${shortKey(target.key)}, " +
              "latest dark=$latestDark key=${shortKey(latestTarget?.key)})",
          )
          postToControl {
            policy.onStaleAborted()
            evaluate(SyncTrigger.RETRY_TIMER)
          }
          return
        }

        when (
          val resolution = resolveWallpaperPreset(
            target = target,
            current = freshCatalog.current,
            history = freshCatalog.history,
            key = { it.key },
            mediaKey = { it.mediaKey },
            legacyKey = { it.legacyKey },
          )
        ) {
          is WallpaperPresetResolution.AlreadyActive -> {
            onLog(
              Log.INFO,
              "Preset already active dark=$darkMode tier=${resolution.tier} " +
                "target=${shortKey(target.key)} current=${shortKey(resolution.entry.key)}",
            )
            postToControl {
              handleCompletion(policy.onAlreadyActive(darkMode, target))
            }
          }

          is WallpaperPresetResolution.Ambiguous -> {
            onLog(
              Log.WARN,
              "Preset match ambiguous dark=$darkMode target=${shortKey(target.key)} " +
                "media=${shortKey(target.mediaKey)}",
            )
            postToControl {
              handleCompletion(policy.onAmbiguous(darkMode, target))
            }
          }

          is WallpaperPresetResolution.Missing -> {
            onLog(
              Log.WARN,
              "Preset missing from catalog dark=$darkMode target=${shortKey(target.key)} " +
                "media=${shortKey(target.mediaKey)} history=${freshCatalog.history.size}",
            )
            postToControl {
              handleCompletion(policy.onMissing(darkMode, target, SystemClock.elapsedRealtime()))
            }
          }

          is WallpaperPresetResolution.Apply -> {
            val entry = resolution.entry
            onLog(
              Log.INFO,
              "Applying preset dark=$darkMode tier=${resolution.tier} id=${entry.id} " +
                "key=${shortKey(entry.key)} archivable=${freshCatalog.currentArchivable} " +
                "unsupported=${freshCatalog.currentUnsupported}",
            )
            val startedMs = SystemClock.elapsedRealtime()
            val outcome = presets.apply(entry)
            val verified = if (outcome == HyperOsWallpaperPresets.ApplyOutcome.Applied) {
              verifyApplied(entry, target)
            } else {
              false
            }
            val elapsedMs = SystemClock.elapsedRealtime() - startedMs
            invalidateInventoryCache()
            onLog(
              if (verified) Log.INFO else Log.WARN,
              "Apply finished dark=$darkMode id=${entry.id} outcome=${outcome.diagnosticName} " +
                "verified=$verified elapsed=${elapsedMs}ms",
            )
            if (outcome is HyperOsWallpaperPresets.ApplyOutcome.Unavailable && outcome.cause != null && !closed) {
              onFailure(outcome.cause)
            }
            postToControl {
              handleCompletion(
                policy.onApplyCompleted(darkMode, target, verified, SystemClock.elapsedRealtime()),
              )
            }
          }
        }
      } catch (_: InterruptedException) {
        if (!closed) {
          postToControl { policy.onStaleAborted() }
        }
      } catch (failure: Exception) {
        if (!closed) {
          onFailure(failure)
          postToControl {
            handleCompletion(
              policy.onApplyCompleted(darkMode, target, verified = false, SystemClock.elapsedRealtime()),
            )
          }
        }
      } catch (failure: LinkageError) {
        if (!closed) {
          onFailure(failure)
          postToControl {
            policy.onUnavailable(recordFailure = true)
            bumpRevision()
          }
        }
      }
    }

    private fun verifyApplied(entry: HyperOsWallpaperPresets.Entry, target: WallpaperPresetBinding): Boolean {
      val verifyDelays = longArrayOf(0L, 300L, 700L)
      for (delayMs in verifyDelays) {
        if (closed || Thread.currentThread().isInterrupted) return false
        if (delayMs > 0L) Thread.sleep(delayMs)
        val current = try {
          presets.readCurrent()
        } catch (_: InterruptedException) {
          return false
        } catch (_: Exception) {
          null
        } ?: continue
        val matches = current.key == entry.key ||
          current.key == target.key ||
          (current.legacyKey != null && current.legacyKey == target.key) ||
          (target.mediaKey != null && current.mediaKey == target.mediaKey) ||
          current.mediaKey == entry.mediaKey
        if (matches) return true
      }
      return false
    }

    private fun handleCompletion(decision: CompletionDecision) {
      if (closed) return
      bumpRevision()
      when (decision) {
        is CompletionDecision.Done -> {
          if (decision.runPendingImmediately) {
            handler.removeCallbacks(scheduledRun)
            handler.removeCallbacks(retryRun)
            evaluate(SyncTrigger.RETRY_TIMER)
          }
        }

        is CompletionDecision.RetryAfter -> {
          onLog(Log.INFO, "Scheduling preset sync retry in ${decision.delayMs}ms")
          handler.removeCallbacks(retryRun)
          handler.postDelayed(retryRun, decision.delayMs)
        }
      }
    }

    private fun postToControl(action: () -> Unit) {
      if (!closed) handler.post { if (!closed) action() }
    }

    private fun isDark(): Boolean {
      val uiMode = Resources.getSystem()?.configuration?.uiMode ?: context.resources.configuration.uiMode
      return uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    }

    private fun available(): Boolean = currentUser.invoke(null) == 0 &&
      context.getSystemService(UserManager::class.java)?.isUserUnlocked == true

    private fun connectPreferences(): SharedPreferences = preferences ?: openPreferences().also {
      it.registerOnSharedPreferenceChangeListener(listener)
      registrations.own { it.unregisterOnSharedPreferenceChangeListener(listener) }
      preferences = it
    }

    private fun currentCachedCatalog(): HyperOsWallpaperPresets.Catalog? =
      synchronized(catalogLock) { catalog }

    private fun invalidateInventoryCache() {
      synchronized(catalogLock) {
        catalog = null
        readAt = 0L
        revision = SystemClock.elapsedRealtimeNanos()
      }
    }

    private fun bumpRevision() {
      synchronized(catalogLock) {
        revision = SystemClock.elapsedRealtimeNanos()
      }
    }

    private fun readAndCacheInventory(): HyperOsWallpaperPresets.Catalog {
      val read = presets.read()
      synchronized(catalogLock) {
        catalog = read
        readAt = SystemClock.elapsedRealtime()
        revision = SystemClock.elapsedRealtimeNanos()
      }
      return read
    }

    private fun inventory(force: Boolean = false): HyperOsWallpaperPresets.Catalog {
      val now = SystemClock.elapsedRealtime()
      if (!force) {
        synchronized(catalogLock) {
          val existing = catalog
          if (existing != null && now - readAt < 3_000L) return existing
        }
      }
      val read = presets.read()
      synchronized(catalogLock) {
        if (force || catalog != read) revision = SystemClock.elapsedRealtimeNanos()
        catalog = read
        readAt = SystemClock.elapsedRealtime()
      }
      return read
    }

    override fun start() {
      thread.start()
      handler.post {
        if (closed) return@post
        try {
          registerEvents()
          registerCatalog()
          evaluate(SyncTrigger.STARTUP)
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
      }
    }

    private fun registerEvents() {
      val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
          if (closed) return
          when (intent.action) {
            Intent.ACTION_WALLPAPER_CHANGED -> {
              invalidateInventoryCache()
              evaluate(SyncTrigger.WALLPAPER_CHANGED)
            }

            Intent.ACTION_CONFIGURATION_CHANGED -> evaluate(SyncTrigger.CONFIG_CHANGED)
            Intent.ACTION_USER_UNLOCKED -> evaluate(SyncTrigger.USER_UNLOCKED)
            Intent.ACTION_USER_PRESENT -> evaluate(SyncTrigger.USER_PRESENT)
            "android.intent.action.USER_SWITCHED" -> {
              invalidateInventoryCache()
              evaluate(SyncTrigger.STARTUP)
            }
          }
        }
      }
      val filter = IntentFilter(Intent.ACTION_CONFIGURATION_CHANGED).apply {
        addAction(Intent.ACTION_USER_UNLOCKED)
        addAction(Intent.ACTION_USER_PRESENT)
        addAction(Intent.ACTION_WALLPAPER_CHANGED)
        addAction("android.intent.action.USER_SWITCHED")
      }
      context.registerReceiver(receiver, filter, null, handler, Context.RECEIVER_NOT_EXPORTED)
      registrations.own { context.unregisterReceiver(receiver) }
    }

    private fun registerCatalog() {
      val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
          if (closed || !isOrderedBroadcast || sentFromPackage != BuildConfig.APPLICATION_ID ||
            sentFromUid != context.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0) || !available()
          ) {
            return
          }
          if (intent.getBooleanExtra(Protocol.APPLY_NOW, false)) {
            evaluate(SyncTrigger.MANUAL_APPLY)
            if (!closed) setResult(1, null, Bundle())
            return
          }
          val key = intent.getStringExtra(Protocol.KEY)
          val force = intent.getBooleanExtra(Protocol.FORCE, false)
          val reply = try {
            if (key == null) {
              val snap = policy.snapshot(isDark())
              val cached = currentCachedCatalog()
              val list = if (snap.applying && cached != null) cached else inventory(force)
              val entries = (listOfNotNull(list.current) + list.history).distinctBy { it.key }
              val currentRevision = synchronized(catalogLock) { revision }
              Bundle().apply {
                putStringArrayList(Protocol.KEYS, ArrayList(entries.map { it.key }))
                putStringArrayList(Protocol.MEDIA_KEYS, ArrayList(entries.map { it.mediaKey }))
                putStringArrayList(Protocol.LEGACY_KEYS, ArrayList(entries.map { it.legacyKey ?: "" }))
                putStringArrayList(Protocol.PREVIEW_TOKENS, ArrayList(entries.map { it.previewToken }))
                putString(Protocol.CURRENT, list.current?.key)
                putBoolean(Protocol.CURRENT_ARCHIVABLE, list.currentArchivable)
                putBoolean(Protocol.CURRENT_UNSUPPORTED, list.currentUnsupported)
                putBoolean(Protocol.ACTIVE_DARK_MODE, snap.activeDarkMode)
                putBoolean(Protocol.APPLYING, snap.applying)
                putString(Protocol.APPLYING_KEY, snap.applyingKey)
                putString(Protocol.LIGHT_STATE, snap.lightState.name)
                putString(Protocol.DARK_STATE, snap.darkState.name)
                putString(Protocol.LIGHT_STATE_KEY, snap.lightStateKey)
                putString(Protocol.DARK_STATE_KEY, snap.darkStateKey)
                putLong(Protocol.REVISION, currentRevision)
              }
            } else {
              val list = inventory(force = false)
              val entry = (listOfNotNull(list.current) + list.history)
                .firstOrNull { it.key == key || it.legacyKey == key }
              Bundle().apply {
                if (entry != null) putBundle(Protocol.IMAGES, presets.preview(entry))
              }
            }
          } catch (failure: Exception) {
            if (!closed) onFailure(failure)
            return
          } catch (failure: LinkageError) {
            if (!closed) onFailure(failure)
            return
          }
          if (!closed) setResult(1, null, reply)
        }
      }
      context.registerReceiver(receiver, IntentFilter(Protocol.ACTION), Protocol.PERMISSION, handler, Context.RECEIVER_EXPORTED)
      registrations.own { context.unregisterReceiver(receiver) }
    }

    @Synchronized override fun stop() {
      if (cleanupQueued || closed && registrations.complete) return
      closed = true
      handler.removeCallbacksAndMessages(null)
      val activeApply = synchronized(applyThreadLock) {
        applyHandler?.removeCallbacksAndMessages(null)
        applyThread
      }
      cleanupQueued = true
      val posted = handler.post {
        try {
          registrations.release(onFailure)
        } finally {
          synchronized(this@Watch) {
            cleanupQueued = false
            if (registrations.complete) {
              thread.quitSafely()
              synchronized(applyThreadLock) { applyThread }?.quitSafely()
            }
          }
        }
      }
      if (!posted) {
        cleanupQueued = false
        onFailure(IllegalStateException("Wallpaper preset cleanup queue unavailable"))
      }
      thread.interrupt()
      activeApply?.interrupt()
    }

    private fun shortKey(key: String?): String = when {
      key == null -> "null"
      key.length <= 16 -> key
      else -> key.take(16)
    }
  }
}
