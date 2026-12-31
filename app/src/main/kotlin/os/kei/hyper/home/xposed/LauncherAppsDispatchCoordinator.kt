package os.kei.hyper.home.xposed

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Binder
import android.os.IInterface
import android.os.Process
import android.os.RemoteCallbackList
import android.os.UserHandle
import android.os.UserManager
import android.util.Log
import io.github.libxposed.api.XposedInterface
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.SupportedLaunchers
import os.kei.hyper.home.iconpack.NativeColorOsDynamicIcon
import os.kei.hyper.home.status.IconRefreshReceipt

internal data class IconRefreshRequest(val generation: Long, val attempt: Int)

// All operations are guarded by the runtime's lifecycle lock.
internal class PendingIconRefresh {
  var request: IconRefreshRequest? = null
    private set
  var posted = false
    private set
  private var ticket = 0L

  fun replace(value: IconRefreshRequest) {
    request = value
    invalidatePost()
  }

  fun invalidatePost() {
    ticket += 1
    posted = false
  }

  fun markPosted(): Long {
    check(request != null && !posted)
    ticket += 1
    posted = true
    return ticket
  }

  fun postFailed(value: Long) {
    if (ticket == value) posted = false
  }

  fun claim(value: IconRefreshRequest, postedTicket: Long): Boolean {
    if (!posted || ticket != postedTicket || request != value) return false
    request = null
    posted = false
    return true
  }
}

/**
 * Coordinates LauncherApps callback snapshots, batch/per-package icon refresh dispatching,
 * and the retiring `KeiHomeIconRefresh` worker thread. Shares [lifecycle.lock] with the host
 * runtime so hook callbacks and retirement maintain a single lock order.
 */
internal class LauncherAppsDispatchCoordinator(
  private val xposed: XposedInterface,
  private val lifecycle: IconRefreshReloadLifecycle,
  private val iconTheme: ActiveIconTheme,
  private val onInvalidateIconResources: () -> Unit,
  private val logFailure: (String, Throwable) -> Unit,
) {
  private val lock = lifecycle.lock
  private val generations = IconRefreshGeneration()
  private val pending = PendingIconRefresh()
  private val iconBatch = LauncherIconBatch()
  private val worker = RetiringHandlerThread(
    name = "KeiHomeIconRefresh",
    priority = Process.THREAD_PRIORITY_DEFAULT,
    lock = lock,
  )

  @Volatile
  private var hooksReady = false
  private lateinit var profile: SystemServerProfile

  @Volatile
  var service: Any? = null
    private set

  @Volatile
  var lastRefreshReceipt: IconRefreshReceipt? = null
    private set

  /** Published per user by the worker/channel handshake for lock-free reads from the UiMode hook. */
  private val activeLaunchers = java.util.concurrent.ConcurrentHashMap<Int, ResolvedSystemLauncher>()
  @Volatile
  private var refreshContextHint: Context? = null

  val isHooksReady: Boolean
    get() = hooksReady

  /** Home's theme sequence may be ahead after a poke; repeat so Home sees a real theme change. */
  private val launcherRepoke = Runnable { pokeLauncher("after icon theme change") }
  private val launcherRefresh = Runnable { refreshLauncherNow() }

  fun attachProfile(resolved: SystemServerProfile) {
    profile = resolved
  }

  fun recoverService(loader: ClassLoader, oldService: Any?) {
    val currentService = profile.findExistingService(loader)
    if (currentService != null) {
      service = currentService
      xposed.log(Log.INFO, TAG, "Recovered existing LauncherApps service")
    } else if (oldService != null && profile.launcherClass.isInstance(oldService)) {
      service = oldService
    }
  }

  /**
   * Lazily recovers `LauncherAppsImpl` after cold boot: `onSystemServerStarting` runs before
   * `SystemServer.startOtherServices` publishes `LauncherAppsServiceInternal`, while the launcher
   * loads `libapp.so` and requests Pad Dock bootstrap before registering its `LauncherApps` callback.
   */
  fun recoverServiceIfMissing(loader: ClassLoader): Boolean {
    if (service != null) return true
    if (!hooksReady || lifecycle.retiring || lifecycle.retired) return false
    val currentService = profile.findExistingService(loader) ?: return false
    val recovered = synchronized(lock) {
      if (service == null && hooksReady && !lifecycle.retiring && !lifecycle.retired) {
        service = currentService
        postPendingLocked()
        true
      } else {
        service != null
      }
    }
    if (recovered) {
      xposed.log(Log.INFO, TAG, "Recovered existing LauncherApps service on first launcher handshake")
    }
    return service != null
  }

  fun onLauncherListenerRegistered(instance: Any?) {
    synchronized(lock) {
      service = instance
      postPendingLocked()
    }
  }

  fun setHooksReady(ready: Boolean) {
    synchronized(lock) {
      hooksReady = ready
      if (ready) postPendingLocked()
    }
  }

  fun postPendingIfReady() {
    synchronized(lock) { postPendingLocked() }
  }

  fun resolveActiveContext(): Context? = synchronized(lock) {
    if (!hooksReady || lifecycle.retiring || lifecycle.retired) null
    else profile.resolveContext(service)
  }

  fun resolveSystemContextIfReady(): Context? {
    if (!hooksReady || lifecycle.retiring || lifecycle.retired) return null
    return try {
      val thread = Class.forName("android.app.ActivityThread")
        .getDeclaredMethod("currentActivityThread")
        .invoke(null) ?: return null
      thread.javaClass.getDeclaredMethod("getSystemContext").invoke(thread) as? Context
    } catch (_: Throwable) {
      null
    }
  }

  fun recordActiveLauncher(target: NativeMonetLauncherIdentity?): Boolean {
    if (target == null) return false
    val launcher = ResolvedSystemLauncher(
      packageName = target.packageName,
      appId = target.uid % PER_USER_RANGE,
      isOpenMiuiHome = false,
    )
    return activeLaunchers.put(target.userId, launcher) != launcher
  }

  private fun refreshLauncherNow() {
    val base = refreshContextHint ?: resolveActiveContext() ?: resolveSystemContextIfReady() ?: return
    try {
      val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
      val pm = NativeMonetPlatformMembers.forUser(base, user).packageManager
      val openHome = if (os.kei.hyper.home.data.SupportedLaunchers.defaultHome(pm) ==
        os.kei.hyper.home.data.MIUI_HOME_PACKAGE
      ) {
        os.kei.hyper.home.data.OpenMiuiHomeSupport.lookupInstalledOpenMiuiHome(pm)
      } else null
      if (openHome != null) {
        activeLaunchers[user] = ResolvedSystemLauncher(
          packageName = os.kei.hyper.home.data.MIUI_HOME_PACKAGE,
          appId = openHome.uid % PER_USER_RANGE,
          isOpenMiuiHome = true,
        )
      } else {
        val resolved = NativeMonetLauncherIdentity.forUser(base, user)
        if (resolved != null) {
          activeLaunchers[user] = ResolvedSystemLauncher(
            packageName = resolved.packageName,
            appId = resolved.uid % PER_USER_RANGE,
            isOpenMiuiHome = false,
          )
        } else {
          activeLaunchers.remove(user)
        }
      }
    } catch (failure: Exception) {
      logFailure("could not resolve launcher", failure)
    }
  }

  private fun sendOpenMiuiHomeThemeBroadcast(userId: Int, reason: String): Boolean {
    val base = refreshContextHint ?: resolveActiveContext() ?: resolveSystemContextIfReady() ?: return false
    val token = Binder.clearCallingIdentity()
    return try {
      val userContext = NativeMonetPlatformMembers.forUser(base, userId)
      val intent = Intent(ACTION_MIUI_THEME_CHANGED)
        .setPackage(os.kei.hyper.home.data.MIUI_HOME_PACKAGE)
        .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
      userContext.sendBroadcast(intent)
      xposed.log(Log.INFO, TAG, "Sent targeted OpenMiuiHome THEME_CHANGED ($reason) user=$userId")
      true
    } catch (failure: Throwable) {
      logFailure("OpenMiuiHome theme broadcast failed", failure)
      false
    } finally {
      Binder.restoreCallingIdentity(token)
    }
  }

  fun refreshLauncher(context: Context? = null) {
    if (context != null) refreshContextHint = context
    synchronized(lock) {
      worker.currentHandlerLocked()?.let { queue ->
        queue.removeCallbacks(launcherRefresh)
        queue.postAtFrontOfQueue(launcherRefresh)
        return
      }
    }
    worker.post(launcherRefresh)
  }

  fun pokeLauncher(reason: String): Boolean = try {
    val user = NativeMonetPlatformMembers.currentUser.invoke(null) as Int
    val launcher = activeLaunchers[user]
    val result = if (launcher == null) {
      refreshLauncher()
      "no-launcher-uid"
    } else {
      LauncherThemePoke.poke(launcher.packageName, user * PER_USER_RANGE + launcher.appId)
    }
    xposed.log(Log.INFO, TAG, "Launcher icon theme poke ($reason): $result")
    if (launcher?.isOpenMiuiHome == true) {
      // Dispatch targeted THEME_CHANGED off any WM/UiMode lock so OpenMiuiHome reloads IconCustomizer cache.
      worker.post { sendOpenMiuiHomeThemeBroadcast(user, reason) }
    }
    result.startsWith("sent") || launcher?.isOpenMiuiHome == true
  } catch (failure: Throwable) {
    logFailure("launcher icon theme poke failed", failure)
    false
  }

  fun scheduleReconcileAfterReload() {
    synchronized(lock) {
      // Reconciliation reads the current configuration; it only needs a fresh token.
      val generation = generations.next(
        Configuration.UI_MODE_NIGHT_NO,
        Configuration.UI_MODE_NIGHT_YES,
      )!!
      pending.replace(IconRefreshRequest(generation, 0))
    }
  }

  fun scheduleThemeOrResourceRefresh(themeChanged: Boolean) {
    // Only revision/queue work belongs in the WM transaction; inspect files on workers.
    if (themeChanged) iconTheme.invalidate()
    if (themeChanged && LauncherThemePoke.ahead) worker.post(launcherRepoke)
    onInvalidateIconResources()
    synchronized(lock) {
      if (!lifecycle.retired) {
        generations.nextFullRefresh()?.let { pending.replace(IconRefreshRequest(it, 0)) }
        postPendingLocked()
      }
    }
  }

  /**
   * The active archive changed and Home was poked to reopen it ([LauncherThemePoke]), either by
   * the pre-dispatch swap or by a Themes-side replacement. Reopening does not redraw mounted
   * icons. A full refresh skips the resource probe; Home receives it as one [LauncherIconBatch]
   * and redraws every entry in place. No global theme change is sent, so Home keeps its page
   * and foreground apps keep running.
   */
  fun scheduleArchiveRefresh() {
    iconTheme.invalidate()
    onInvalidateIconResources()
    synchronized(lock) {
      if (lifecycle.retiring || lifecycle.retired || !hooksReady) return
      generations.nextFullRefresh()?.let { pending.replace(IconRefreshRequest(it, 0)) }
      postPendingLocked()
    }
  }

  fun schedulePaletteRefresh() {
    synchronized(lock) {
      if (lifecycle.retiring || lifecycle.retired || !hooksReady) return
      // Palette publication/withdrawal or a changed material opt-in reached its native ACK.
      // Pending resource/night/source work keeps its slower pacing in generations.
      val generation = generations.nextFullRefresh(IconRefreshCause.PALETTE_ACK) ?: return
      pending.replace(IconRefreshRequest(generation, 0))
      postPendingLocked()
    }
  }

  fun scheduleNightMode(previous: Int, current: Int, onQueued: (immediate: Boolean) -> Unit) {
    synchronized(lock) {
      if (lifecycle.retired) return
      val generation = generations.next(previous, current) ?: return
      pending.replace(IconRefreshRequest(generation, 0))
      onQueued(isNightModeTransition(previous, current))
      worker.currentHandlerLocked()?.let { queue ->
        // Drop stale refresh work, but keep a queued poke or launcher identity refresh.
        val repoke = queue.hasCallbacks(launcherRepoke)
        val refresh = queue.hasCallbacks(launcherRefresh)
        queue.removeCallbacksAndMessages(null)
        if (refresh) queue.postAtFrontOfQueue(launcherRefresh)
        if (repoke) queue.post(launcherRepoke)
      }
      postPendingLocked()
    }
  }

  fun schedulePackageRefresh(name: String) {
    if (SupportedLaunchers.isSupported(name)) refreshLauncher()
    synchronized(lock) {
      if (!lifecycle.retiring && !lifecycle.retired && hooksReady) {
        generations.nextPackageRefresh(name)?.let { pending.replace(IconRefreshRequest(it, 0)) }
        postPendingLocked()
      }
    }
  }

  fun scheduleOverlayRefresh(target: String) {
    synchronized(lock) {
      if (!lifecycle.retiring && !lifecycle.retired && hooksReady) {
        val next = if (target == "android") generations.nextFullRefresh()
        else generations.nextPackageRefresh(target)
        next?.let { pending.replace(IconRefreshRequest(it, 0)) }
        postPendingLocked()
      }
    }
  }

  fun scheduleTimeRefresh(calendarOnly: Boolean) {
    synchronized(lock) {
      if (lifecycle.retiring || lifecycle.retired || !hooksReady) return
      worker.currentHandlerLocked()?.post {
        try {
          if (lifecycle.retiring || lifecycle.retired) return@post
          val context = profile.resolveContext(service) ?: return@post
          val launcher = context.getSystemService(LauncherApps::class.java) ?: return@post
          val activities = launcher.profiles.flatMap { launcher.getActivityList(null, it) }
          val packages = context.packageManager.getInstalledApplications(0).mapTo(hashSetOf()) { it.packageName }
          packages += activities.map { it.componentName.packageName }
          val components = activities.groupBy { it.componentName.packageName }
            .mapValues { (_, entries) -> entries.mapTo(hashSetOf()) { it.componentName.className } }
          val targets = iconTheme.timeIconPackages(packages, components).filterValues {
            !calendarOnly || it == NativeColorOsDynamicIcon.Kind.CALENDAR
          }.keys
          synchronized(lock) {
            if (!lifecycle.retiring && !lifecycle.retired) {
              for (name in targets) {
                generations.nextPackageRefresh(name)?.let { pending.replace(IconRefreshRequest(it, 0)) }
              }
              if (targets.isNotEmpty()) postPendingLocked()
            }
          }
        } catch (failure: Exception) {
          logFailure("could not refresh time-dependent icons", failure)
        }
      }
    }
  }

  fun notifyLauncherOfAppearanceChange(context: Context, active: () -> Boolean): Int =
    notifyIcon(context, BuildConfig.APPLICATION_ID, null, active)

  fun notifyIcon(context: Context, packageName: String, serial: Long?, active: () -> Boolean): Int {
    val isCurrent = { active() && !lifecycle.retiring && !lifecycle.retired }
    if (!isCurrent()) return 0
    val launcherService = service ?: return 0
    val listeners = profile.snapshotListeners(launcherService, context) ?: return 0
    val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return 0
    val users = context.getSystemService(UserManager::class.java) ?: return 0
    var sent = 0
    for (listener in listeners) {
      for (user in profile.enabledProfiles(users, listener.owner).orEmpty()) {
        if (!isCurrent()) return sent
        // Never broaden a stale profile serial to all profiles.
        if (serial != null && (users.getSerialNumberForUser(user) != serial ||
            !users.isUserUnlocked(user) || users.isQuietModeEnabled(user))) continue
        val installed = try {
          launcherApps.getApplicationInfo(packageName, 0, user) != null
        } catch (_: PackageManager.NameNotFoundException) {
          false
        } catch (_: SecurityException) {
          false
        }
        try {
          if (installed && dispatchIfRegistered(launcherService, listener, user, packageName, isCurrent)) {
            sent++
          }
        } catch (failure: Exception) {
          if (isCurrent()) logFailure("could not notify launcher of appearance change", failure)
        }
      }
    }
    if (sent > 0) {
      val kind = if (serial == null) "appearance" else "single icon"
      xposed.log(Log.INFO, TAG, "Launcher $kind notification callbacks=$sent")
    }
    return sent
  }

  fun prepareWorker() = worker.prepare()

  fun stopWorker() = worker.stop { pending.invalidatePost() }

  fun pruneAndHasLiveClosing(): Boolean = worker.pruneAndHasLiveClosing()

  fun pruneStopped() = worker.pruneStopped()

  fun hasLiveClosing(): Boolean = worker.hasLiveClosing()

  fun awaitWorkerStopped(deadlineNanos: Long): Boolean = worker.awaitStopped(deadlineNanos)

  fun retireGenerations() = generations.retire()

  private fun postPendingLocked() {
    if (!hooksReady || lifecycle.retiring || lifecycle.retired || service == null ||
      pending.posted
    ) return
    val request = pending.request ?: return
    // Installation/rollback own thread creation. A platform callback only queues work.
    val currentHandler = worker.currentHandlerLocked() ?: return
    val ticket = pending.markPosted()
    val delay = if (request.attempt == 0) {
      generations.cause(request.generation).initialDelayMs
    } else SNAPSHOT_RETRY_MS
    if (!currentHandler.postDelayed({ refresh(request, ticket) }, delay)) {
      pending.postFailed(ticket)
      xposed.log(Log.WARN, TAG, "Could not queue pending icon refresh")
    }
  }

  private fun refreshCurrent(generation: Long): Boolean = !Thread.currentThread().isInterrupted &&
    !lifecycle.retiring && !lifecycle.retired && generations.isCurrent(generation)

  private fun retryRefresh(request: IconRefreshRequest): Boolean = synchronized(lock) {
    if (!refreshCurrent(request.generation) || request.attempt >= MAX_SNAPSHOT_RETRIES) {
      return@synchronized false
    }
    pending.replace(request.copy(attempt = request.attempt + 1))
    postPendingLocked()
    true
  }

  private fun refresh(request: IconRefreshRequest, ticket: Long) {
    val generation = request.generation
    val cause = synchronized(lock) {
      if (lifecycle.retiring || lifecycle.retired || !pending.claim(request, ticket)) return
      if (!refreshCurrent(generation)) return
      lifecycle.activeJobs += 1
      generations.cause(generation)
    }
    val isCurrent = { refreshCurrent(generation) }
    var sent = 0
    var completed = false
    try {
      val launcherService = service ?: return
      val context = profile.resolveContext(launcherService) ?: return
      val listeners = profile.snapshotListeners(launcherService, context)
      if (listeners == null) {
        if (!retryRefresh(request) && refreshCurrent(generation)) {
          xposed.log(Log.WARN, TAG, "Registered launcher listener snapshot unavailable")
        }
        return
      }
      val launcherApps = context.getSystemService(LauncherApps::class.java) ?: return
      val userManager = context.getSystemService(UserManager::class.java) ?: return
      val probe = IconResourceProbeClient(context)
      for (listener in listeners) {
        val profiles = profile.enabledProfiles(userManager, listener.owner) ?: continue
        for (user in profiles) {
          if (!refreshCurrent(generation)) return
          if (profile.isEnabledProfile.invoke(
              launcherService, listener.cookie, user, "KeiHome icon refresh",
            ) != true
          ) continue
          try {
            val requestedPackages = generations.packages(generation)
            val fullRefresh = generations.needsFullRefresh(generation)
            if (!refreshCurrent(generation)) return
            val activities = queryIconOwners(requestedPackages, { it: android.content.pm.LauncherActivityInfo ->
              it.componentName.packageName
            }) { name -> launcherApps.getActivityList(name, user) }
            val activityPackages = activities.mapTo(hashSetOf()) { it.componentName.packageName }
            // Full and targeted refreshes already include every activity owner in scope.
            val activityOwners = if (fullRefresh || requestedPackages != null) {
              activityPackages
            } else {
              val probed = probe.packagesToRefresh(activities, isCurrent)
              if (!isCurrent()) return
              val theme = iconTheme.snapshot(
                activityPackages,
                activities.groupBy { it.componentName.packageName }
                  .mapValues { (_, entries) -> entries.mapTo(hashSetOf()) { it.componentName.className } },
                modEnabled = true,
              )
              if (theme.complete) probed + theme.coveredPackages else activityPackages
            }
            if (!refreshCurrent(generation)) return
            val shortcutsByPackage = shortcutsByPackage(launcherApps, user, requestedPackages)
            val listenerUserId = profile.userId.invoke(user) as Int
            if (requestedPackages == null &&
              listener.packageName == os.kei.hyper.home.data.MIUI_HOME_PACKAGE &&
              activeLaunchers[listenerUserId]?.isOpenMiuiHome == true &&
              sendOpenMiuiHomeThemeBroadcast(listenerUserId, "full refresh ($cause)")
            ) {
              // OpenMiuiHome reloads its entire icon cache on a single targeted THEME_CHANGED broadcast;
              // fall through to standard dispatch only if the broadcast fails.
              sent += 1
              continue
            }
            // Native HyperOS frontends can own icon resources without an Android
            // MAIN/LAUNCHER activity. A targeted update must still reach their owner.
            val packages = (activityOwners + shortcutsByPackage.keys).toSortedSet()
            // A resource change or Monet palette toggle reloads many icons; Home takes them in one model update.
            val batched = if ((cause == IconRefreshCause.RESOURCE_CHANGE ||
                cause == IconRefreshCause.PALETTE_ACK) && requestedPackages == null
            ) {
              val eligible = iconBatch.eligible(activities.map {
                LauncherIconBatch.Entry(
                  it.componentName.packageName,
                  it.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
                )
              }).filterTo(sortedSetOf()) { it in activityOwners }
              dispatchBatchIfRegistered(launcherService, listener, user, eligible, isCurrent)
            } else emptySet()
            if (batched.isNotEmpty()) {
              sent += 1
              xposed.log(
                Log.INFO, TAG,
                "Icon batch generation=$generation user=${profile.userId.invoke(user)} packages=${batched.size}",
              )
              if (cause.packageIntervalMs > 0) {
                try {
                  Thread.sleep(cause.packageIntervalMs)
                } catch (_: InterruptedException) {
                  Thread.currentThread().interrupt()
                  return
                }
              }
            }
            for (name in requestedPackages.orEmpty()) {
              if (!isCurrent()) return
              if (name in packages) continue
              val installed = try {
                launcherApps.getApplicationInfo(name, 0, user) != null
              } catch (_: PackageManager.NameNotFoundException) {
                false
              } catch (_: SecurityException) {
                false
              }
              if (installed) packages.add(name)
            }
            xposed.log(
              Log.INFO, TAG,
              "Icon probe generation=$generation user=${profile.userId.invoke(user)} " +
                "activities=${activities.size} packages=${packages.size} " +
                "shortcuts=${shortcutsByPackage.size} cause=$cause intervalMs=${cause.packageIntervalMs}",
            )
            for (packageName in packages) {
              if (!refreshCurrent(generation)) return
              if (!listener.callback.asBinder().isBinderAlive) break
              // Batched packages are paced only when they still need a shortcut callback.
              var paced = packageName !in batched
              try {
                if (packageName !in batched && dispatchIfRegistered(
                    launcherService, listener, user, packageName, isCurrent,
                  )
                ) {
                  sent += 1
                }
                val shortcuts = shortcutsByPackage[packageName]
                if (shortcuts != null && dispatchShortcutsIfRegistered(
                    launcherService,
                    listener,
                    user,
                    packageName,
                    shortcuts,
                    generation,
                  )
                ) {
                  sent += 1
                  paced = true
                }
              } catch (failure: Throwable) {
                logFailure("launcher callback failed for $packageName", failure)
                paced = true
              }
              if (paced && cause.packageIntervalMs > 0) {
                try {
                  Thread.sleep(cause.packageIntervalMs)
                } catch (_: InterruptedException) {
                  Thread.currentThread().interrupt()
                  return
                }
              }
            }
          } catch (_: IconProbeCancelledException) {
            return
          } catch (failure: Throwable) {
            logFailure("icon refresh skipped user=${profile.userId.invoke(user)}", failure)
          }
        }
      }
      xposed.log(Log.INFO, TAG, "Icon refresh generation=$generation callbacks=$sent")
      lastRefreshReceipt = IconRefreshReceipt(sent, System.currentTimeMillis())
      completed = true
      generations.complete(generation)
    } catch (_: IconProbeCancelledException) {
      // A newer configuration or retirement owns the next refresh.
    } catch (failure: Throwable) {
      logFailure("icon refresh stopped", failure)
    } finally {
      synchronized(lock) {
        lifecycle.activeJobs -= 1
        if (!completed && !lifecycle.retired && generations.isCurrent(generation) &&
          (lifecycle.retiring || Thread.currentThread().isInterrupted) && pending.request == null
        ) pending.replace(request.copy(attempt = 0))
        if (pending.request != null && !pending.posted) postPendingLocked()
      }
    }
  }

  private fun dispatchIfRegistered(
    launcherService: Any,
    listener: LauncherListener,
    user: UserHandle,
    packageName: String,
    isCurrent: () -> Boolean,
  ): Boolean {
    @Suppress("UNCHECKED_CAST")
    val callbacks = profile.listeners.get(launcherService) as? RemoteCallbackList<IInterface>
      ?: return false
    val callback = profile.registeredCallbacks.findRegistered(callbacks, listener.cookie) { entry ->
      entry is IInterface && profile.callbackClass.isInstance(entry) &&
        entry.asBinder() == listener.callback.asBinder()
    } as? IInterface ?: return false
    if (!isCurrent()) return false
    if (profile.isEnabledProfile.invoke(
        launcherService, listener.cookie, user, "KeiHome icon refresh",
      ) != true ||
      profile.isPackageVisible.invoke(
        launcherService, packageName, listener.cookie, user,
      ) != true ||
      !callback.asBinder().isBinderAlive
    ) return false
    if (!isCurrent()) return false
    profile.onPackageChanged.invoke(callback, user, packageName)
    return true
  }

  /**
   * Sends one [LauncherIconBatch] callback; returns the packages it covered. A failure returns
   * none, so the caller refreshes every package through the per-package path instead.
   */
  private fun dispatchBatchIfRegistered(
    launcherService: Any,
    listener: LauncherListener,
    user: UserHandle,
    packages: Set<String>,
    isCurrent: () -> Boolean,
  ): Set<String> = try {
    sendBatch(launcherService, listener, user, packages, isCurrent)
  } catch (failure: Throwable) {
    if (failure is InterruptedException) Thread.currentThread().interrupt()
    logFailure("launcher batch callback failed; using per-package callbacks", failure)
    emptySet()
  }

  private fun sendBatch(
    launcherService: Any,
    listener: LauncherListener,
    user: UserHandle,
    packages: Set<String>,
    isCurrent: () -> Boolean,
  ): Set<String> {
    val method = profile.onPackagesUnsuspended ?: return emptySet()
    if (packages.size < LauncherIconBatch.MIN_SIZE) return emptySet()
    @Suppress("UNCHECKED_CAST")
    val callbacks = profile.listeners.get(launcherService) as? RemoteCallbackList<IInterface>
      ?: return emptySet()
    val callback = profile.registeredCallbacks.findRegistered(callbacks, listener.cookie) { entry ->
      entry is IInterface && profile.callbackClass.isInstance(entry) &&
        entry.asBinder() == listener.callback.asBinder()
    } as? IInterface ?: return emptySet()
    if (!isCurrent() || profile.isEnabledProfile.invoke(
        launcherService, listener.cookie, user, "KeiHome icon refresh",
      ) != true || !callback.asBinder().isBinderAlive
    ) return emptySet()
    val visible = packages.filterTo(linkedSetOf()) {
      profile.isPackageVisible.invoke(launcherService, it, listener.cookie, user) == true
    }
    if (visible.size < LauncherIconBatch.MIN_SIZE || !isCurrent()) return emptySet()
    method.invoke(callback, user, iconBatch.order(profile.userId.invoke(user) as Int, visible))
    return visible
  }

  private fun dispatchShortcutsIfRegistered(
    launcherService: Any,
    listener: LauncherListener,
    user: UserHandle,
    packageName: String,
    shortcuts: List<*>,
    generation: Long,
  ): Boolean {
    @Suppress("UNCHECKED_CAST")
    val callbacks = profile.listeners.get(launcherService) as? RemoteCallbackList<IInterface>
      ?: return false
    val callback = profile.registeredCallbacks.findRegistered(callbacks, listener.cookie) { entry ->
      entry is IInterface && profile.callbackClass.isInstance(entry) &&
        entry.asBinder() == listener.callback.asBinder()
    } as? IInterface ?: return false
    if (!refreshCurrent(generation)) return false
    if (profile.isEnabledProfile.invoke(
        launcherService, listener.cookie, user, "KeiHome shortcut refresh",
      ) != true ||
      profile.isPackageVisible.invoke(
        launcherService, packageName, listener.cookie, user,
      ) != true ||
      !callback.asBinder().isBinderAlive
    ) return false
    val slice = profile.shortcutSliceConstructor.newInstance(shortcuts)
    profile.onShortcutChanged.invoke(callback, user, packageName, slice)
    return true
  }

  private fun shortcutsByPackage(
    launcherApps: LauncherApps,
    user: UserHandle,
    packages: Set<String>?,
  ): Map<String, List<*>> =
    try {
      queryIconOwners(packages, { it: android.content.pm.ShortcutInfo -> it.`package` }) { name ->
        val query = LauncherApps.ShortcutQuery().setQueryFlags(
          LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
            LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED,
        )
        if (name != null) query.setPackage(name)
        launcherApps.getShortcuts(query, user).orEmpty()
      }.groupBy { it.`package` }
    } catch (failure: Throwable) {
      xposed.log(
        Log.DEBUG, TAG,
        "Shortcut enumeration unavailable for user=${profile.userId.invoke(user)}",
        failure,
      )
      emptyMap()
    }

  companion object {
    const val TAG = "KeiHomeIconRefresh"
    private const val ACTION_MIUI_THEME_CHANGED = "miui.intent.action.THEME_CHANGED"
    private const val SNAPSHOT_RETRY_MS = 250L
    private const val MAX_SNAPSHOT_RETRIES = 3
  }
}

private const val PER_USER_RANGE = 100_000
internal data class ResolvedSystemLauncher(
  val packageName: String,
  val appId: Int,
  val isOpenMiuiHome: Boolean = false,
)
