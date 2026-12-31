package os.kei.hyper.home.xposed

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.UserManager
import os.kei.hyper.home.data.supportsLowBrightnessContrast
import os.kei.hyper.home.data.supportsSystemDarkStyle
import os.kei.hyper.home.status.NavigationBackdropInbox
import os.kei.hyper.home.status.NavigationReceipt
import os.kei.hyper.home.status.RuntimeStatusProtocol
import os.kei.hyper.home.status.RuntimeStatusRequest

/** Short control operations that do not depend on completing an icon sweep. */
internal class LauncherControlMonitor(
  private val statusPreferences: () -> SharedPreferences,
  private val desktop: (Context, RuntimeStatusRequest, () -> Boolean) -> Unit,
  private val navigationStatus: () -> Pair<Boolean, String>,
  private val notifyIcon: (Context, String, Long, () -> Boolean) -> Int,
  private val notifyLauncher: (Context, () -> Boolean) -> Int,
  private val restartLauncher: (Int, () -> Boolean) -> String = { _, _ -> "unavailable" },
  private val wallpaperPreferences: () -> SharedPreferences,
  private val wallpaperSurfaces: () -> WallpaperSurfaceDimming?,
  private val onReady: (Context, Handler) -> Unit,
  private val onFailure: (Throwable) -> Unit,
) {
  private val lifecycle = RestartableMonitor<Context>(::Watch, onFailure)

  fun start(context: Context) = lifecycle.start(context)
  fun requestNavigationStatus() = lifecycle.withWorker { (it as Watch).requestNavigationStatus() }
  fun requestLauncherUpdate() = lifecycle.withWorker { (it as Watch).requestLauncherUpdate() }
  fun requestWallpaperRefresh(resampleKeyguard: Boolean = false) =
    lifecycle.withWorker { (it as Watch).requestWallpaperRefresh(resampleKeyguard) }
  fun stop() = lifecycle.stop()
  fun awaitStopped(deadline: Long) = lifecycle.awaitStopped(deadline)

  private inner class Watch(private val context: Context) : MonitorWorker {
    override val thread = HandlerThread("KeiHomeLauncherControl", Process.THREAD_PRIORITY_DEFAULT).apply {
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    private val handler by lazy { Handler(thread.looper) }
    @Volatile override var closed = false
      private set
    private val registrations = MonitorRegistrations()
    override val cleanupComplete: Boolean get() = closed && registrations.complete
    private var cleanupQueued = false
    private var published: Pair<Boolean, String>? = null
    private var publishAttempts = 0
    private var updateAttempts = 0
    @Volatile private var dimming: WallpaperDimmingControl? = null

    fun requestWallpaperRefresh(resampleKeyguard: Boolean = false) {
      dimming?.request(force = true, resampleKeyguard = resampleKeyguard)
    }

    private val publish: Runnable = object : Runnable {
      override fun run() {
        if (closed) return
        try {
          // The unlock receiver requests another receipt even if the choice is unchanged.
          if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return
          val status = navigationStatus()
          if (closed || status == published) return
          val receipt = try {
            NavigationBackdropInbox.publish(context, status.first, status.second)
          } catch (failure: IllegalArgumentException) {
            if (!isTransientRuntimeAuthorityFailure(failure)) throw failure
            NavigationReceipt.TRANSIENT
          }
          when (receipt) {
            NavigationReceipt.ACCEPTED, NavigationReceipt.STALE_BUILD -> {
              published = status
              synchronized(this@Watch) { publishAttempts = 0 }
            }
            NavigationReceipt.REJECTED -> error("Navigation backdrop receipt rejected")
            NavigationReceipt.TRANSIENT -> synchronized(this@Watch) {
              if (closed || handler.hasCallbacks(this)) return
              val delay = PUBLISH_RETRY_DELAYS_MS.getOrNull(publishAttempts++)
              check(delay != null && handler.postDelayed(this, delay)) {
                "Navigation backdrop receipt unavailable after retries"
              }
            }
          }
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
      }
    }

    @Synchronized fun requestNavigationStatus() {
      if (closed) return
      publishAttempts = 0
      handler.removeCallbacks(publish)
      handler.post(publish)
    }

    private val launcherUpdate = object : Runnable {
      override fun run() {
        if (closed) return
        val delivered = try {
          notifyLauncher(context) { !closed }
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
          0
        }
        // Policy ACK can arrive before LauncherApps has registered a receiver.
        synchronized(this@Watch) {
          if (delivered == 0 && updateAttempts < 3 && !closed &&
            !handler.hasCallbacks(this)
          ) {
            updateAttempts++
            handler.postDelayed(this, 250L)
          }
        }
      }
    }

    @Synchronized fun requestLauncherUpdate() {
      if (closed) return
      updateAttempts = 0
      handler.removeCallbacks(launcherUpdate)
      handler.postDelayed(launcherUpdate, 100L)
    }

    private var status: SharedPreferences? = null
    private var lastDesktopId: String? = null
    private val readDesktop = Runnable {
      if (closed) return@Runnable
      try {
        fun read() = RuntimeStatusProtocol.decodeDesktop(status?.getString(RuntimeStatusProtocol.DESKTOP_REQUEST, null))
        val request = read() ?: return@Runnable
        if (request.id == lastDesktopId || !request.isPending(android.os.SystemClock.elapsedRealtime())) return@Runnable
        lastDesktopId = request.id
        desktop(context, request) {
          !closed && request.isPending(android.os.SystemClock.elapsedRealtime()) && read() == request
        }
      } catch (failure: Exception) {
        if (!closed) onFailure(failure)
      }
    }
    private val desktopListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
      if (!closed && (key == null || key == RuntimeStatusProtocol.DESKTOP_REQUEST)) handler.post(readDesktop)
    }

    override fun start() {
      thread.start()
      handler.post {
        if (closed) return@post
        try {
          val preferences = statusPreferences()
          status = preferences
          registrations.own { preferences.unregisterOnSharedPreferenceChangeListener(desktopListener) }
          preferences.registerOnSharedPreferenceChangeListener(desktopListener)
          handler.post(readDesktop)
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
        try {
          onReady(context, handler)
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
        try {
          registerSingleIconRefresh(context, handler, registrations, { !closed }, notifyIcon, onFailure)
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
        try {
          registerLauncherRestart(context, handler, registrations, { !closed }, restartLauncher, onFailure)
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
        try {
          if (supportsSystemDarkStyle()) {
            registerSystemDarkStyle(context, handler, registrations, { !closed }, onFailure)
          }
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
        try {
          val surfaces = wallpaperSurfaces()
          WallpaperDimmingControl(context, handler, registrations, wallpaperPreferences,
            surfaces, { !closed }, onFailure, onPreferencesReady = { preferences ->
              if (supportsLowBrightnessContrast()) {
                LowBrightnessContrast(context, handler, registrations, { !closed }, onFailure).start(preferences)
              }
            }).also {
            dimming = it
            it.start()
          }
          registerWallpaperPreview(context, handler, registrations, surfaces != null) { !closed }
        } catch (failure: Exception) {
          if (!closed) onFailure(failure)
        }
      }
      requestNavigationStatus()
    }

    @Synchronized override fun stop() {
      if (cleanupQueued || closed && registrations.complete) return
      closed = true
      handler.removeCallbacksAndMessages(null)
      cleanupQueued = true
      val posted = handler.post {
        try {
          registrations.release(onFailure)
        } finally {
          synchronized(this@Watch) {
            cleanupQueued = false
            if (registrations.complete) thread.quitSafely()
          }
        }
      }
      if (!posted) {
        cleanupQueued = false
        onFailure(IllegalStateException("Launcher control cleanup queue is unavailable"))
      }
      thread.interrupt()
    }
  }

  private companion object {
    val PUBLISH_RETRY_DELAYS_MS = longArrayOf(500L, 1_000L, 2_000L, 4_000L)
  }
}

internal fun isTransientRuntimeAuthorityFailure(failure: Throwable): Boolean =
  failure is IllegalArgumentException && failure.message?.contains("Unknown authority") == true
