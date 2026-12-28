package os.kei.hyper.home.xposed

import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import android.util.Log
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inspector.WindowInspector
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.concurrent.ForkJoinPool
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import os.kei.hyper.home.BuildConfig
import os.kei.hyper.home.data.BILIBILI_PACKAGE
import os.kei.hyper.home.data.MIUI_HOME_PACKAGE
import os.kei.hyper.home.data.NavigationBackdropChoice
import os.kei.hyper.home.data.NavigationBackdropPreferences
import os.kei.hyper.home.data.SUPPORTED_LAUNCHER_PACKAGES
import os.kei.hyper.home.data.SupportedLaunchers

internal const val SYSTEM_LAUNCHER_PACKAGE = MIUI_HOME_PACKAGE
internal const val SYSTEM_LAUNCHER_HOME_ACTIVITY = "com.miui.home.launcher.Launcher"

/**
 * Matches primary-display `onSystemBarAttributesChanged` callbacks, including HyperOS 4's
 * multi-statusbar encoding (`BarFollowAnimationImpl.getDisplayIdWithStatusIdBit`) where bit 24
 * (`1 << 24`) identifies the app-owned status bar window on `Display.DEFAULT_DISPLAY`.
 */
internal fun isPrimaryDisplaySystemBarId(rawDisplayId: Int): Boolean =
  (rawDisplayId and 0x00FFFFFF) == Display.DEFAULT_DISPLAY && (rawDisplayId ushr 24) in 0..1

/**
 * Pure visibility predicate deciding whether SystemUI's gesture handle should be hidden on the
 * system launcher Home screen. Keeps the handle visible for all other apps, launcher settings /
 * sub-activities, IME sessions, and whenever the user preference is off.
 */
internal fun shouldHideGestureHandleOnLauncher(
  hideEnabled: Boolean,
  barPackageKnown: Boolean,
  foregroundBarPackage: String?,
  imeManagedBar: Boolean,
  topPackageName: String?,
  topActivityClassName: String?,
  imeVisible: Boolean = false,
  supportedLaunchers: Set<String> = SUPPORTED_LAUNCHER_PACKAGES.toSet(),
): Boolean {
  if (!hideEnabled || imeManagedBar || imeVisible) return false
  if (barPackageKnown) {
    if (foregroundBarPackage !in supportedLaunchers) return false
    if (topPackageName == foregroundBarPackage && topActivityClassName != null) {
      return topActivityClassName == SYSTEM_LAUNCHER_HOME_ACTIVITY
    }
    return true
  }
  return topPackageName in supportedLaunchers && topActivityClassName == SYSTEM_LAUNCHER_HOME_ACTIVITY
}

/**
 * Coordinates SystemUI's primary-display `NavigationHandle` appearance across:
 * 1. Soft-light glass handle (`GestureHandleGlass`),
 * 2. Bilibili artwork footer tint IPC (`BilibiliGestureTint`),
 * 3. Plain-backdrop contrast timing (`plainGesturePaint`),
 * 4. System launcher Home-only handle hiding (`hideHandleOnLauncher`).
 *
 * Preserves the canonical hook IDs (`keihome.systemui.gesture.owner`,
 * `keihome.systemui.gesture.contrast.duration`, `keihome.systemui.gesture.tint`,
 * `keihome.systemui.gesture.task`) for clean API 102 hot reload.
 */
internal class SystemUiGestureHandleController(
  private val context: Context,
  private val prefs: SharedPreferences,
) {
  private val main = Handler(Looper.getMainLooper())
  private val keyguard = context.getSystemService(KeyguardManager::class.java)
  private val tasks = context.getSystemService(ActivityManager::class.java)
  private val handleId = context.resources.getIdentifier("home_handle", "id", context.packageName)

  @Volatile private var color: Int? = null
  @Volatile private var closed = false
  @Volatile private var glassOn = false
  @Volatile private var hideOnLauncher = false
  @Volatile private var hideOnLauncherActive = false

  private var allowedOwner: Boolean? = null
  private var barPackageKnown = false
  private var imeManagedBar = false
  @Volatile private var verifiedSystemLaunchers: Set<String> = emptySet()
  private var foregroundBarPackage: String? = null
  private var plainHandle: WeakReference<View>? = null
  private var choice: NavigationBackdropChoice? = null
  private var owner: IBinder? = null
  private var ownerUid = -1
  private var death: IBinder.DeathRecipient? = null
  private var receiverRegistered = false
  private var prefsRegistered = false
  private var glass: GestureHandleGlass? = null
  private lateinit var handleClass: Class<*>

  private val refreshRunnable = Runnable { refreshPreferences() }
  private val launcherHideRunnable = Runnable { updateLauncherHideState() }

  private val preferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
    main.removeCallbacks(refreshRunnable)
    main.post(refreshRunnable)
  }

  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (closed || sentFromPackage != BILIBILI_PACKAGE) return
      if (intent.getIntExtra("build", 0) != BuildConfig.VERSION_CODE) return
      val session = intent.extras?.getBinder("session") ?: return
      if (!intent.hasExtra("color")) {
        if (owner == session) resetTint()
        return
      }
      val currentChoice = runCatching { NavigationBackdropPreferences.read(prefs) }.getOrNull() ?: return
      if (currentChoice.glassHandle || !currentChoice.includesBilibiliArtwork(sentFromUid) ||
        allowedOwner == false || keyguard?.isKeyguardLocked != false) {
        return
      }
      val tint = intent.getIntExtra("color", 0)
      if (tint ushr 24 == 0) return
      val activity = intent.getStringExtra("activity") ?: return
      val top = currentTopTask()?.topActivity
      if (top?.packageName != BILIBILI_PACKAGE || top.className != activity) return
      if (owner != session) {
        resetTint()
        val listener = IBinder.DeathRecipient { main.post { if (owner == session) resetTint() } }
        try {
          session.linkToDeath(listener, 0)
        } catch (_: RemoteException) {
          return
        }
        owner = session
        ownerUid = sentFromUid
        death = listener
      }
      if (color == tint) return
      color = tint
      invalidateHandles()
    }
  }

  fun install(loader: ClassLoader, replace: (Method, String, XposedInterface.Hooker) -> Unit) {
    require(handleId != 0)
    val handle = loader.loadClass("com.android.systemui.navigationbar.gestural.NavigationHandle")
    handleClass = handle
    val paintField = handle.getDeclaredField("mPaint").apply { isAccessible = true }
    require(paintField.type == Paint::class.java)

    val bar = loader.loadClass("com.android.systemui.navigationbar.views.NavigationBar")
    val attrs = bar.declaredMethods.single {
      it.name == "onSystemBarAttributesChanged" && it.parameterCount == 8 &&
        it.parameterTypes[0] == Int::class.javaPrimitiveType &&
        it.parameterTypes[3] == Boolean::class.javaPrimitiveType &&
        it.parameterTypes[6] == String::class.java
    }
    replace(attrs, "keihome.systemui.gesture.owner", XposedInterface.Hooker { chain ->
      val rawDisplayId = chain.getArg(0) as? Int
      if (!closed && rawDisplayId != null && isPrimaryDisplaySystemBarId(rawDisplayId)) {
        val imeManaged = chain.getArg(3) == true
        val pkg = (chain.getArg(6) as? String)?.takeIf { !imeManaged }
        if (foregroundBarPackage != pkg) trackPlainHandle(null)
        barPackageKnown = true
        imeManagedBar = imeManaged
        foregroundBarPackage = pkg
        allowedOwner = foregroundBarPackage == BILIBILI_PACKAGE
        if (allowedOwner == false && owner != null) resetTint()
        updateLauncherHideState()
      }
      chain.proceed()
    })

    installLauncherTaskObserver(loader, replace)
    installPlainTintTiming(loader, replace)

    replace(handle.getDeclaredMethod("onDraw", Canvas::class.java), "keihome.systemui.gesture.tint", XposedInterface.Hooker { chain ->
      val view = chain.thisObject as View
      if (closed || view.id != handleId || view.display?.displayId != Display.DEFAULT_DISPLAY) {
        chain.proceed()
      } else {
        val activeHide = hideOnLauncherActive
        val tint = color
        val isPlain = plainHandle?.get() === view
        if (!activeHide && !glassOn && tint == null && !isPlain) return@Hooker chain.proceed()
        val imeVisible = view.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
        if (activeHide && !imeVisible) {
          return@Hooker null
        }
        val plain = isPlain && !imeVisible
        if (!glassOn && tint == null && !plain) {
          chain.proceed()
        } else {
          val brush = paintField.get(view) as Paint
          val old = brush.color
          if (glassOn && runCatching { glass?.draw(view, chain.getArg(0) as Canvas, old) }.getOrDefault(false) == true) {
            return@Hooker null
          }
          val adjusted = tint ?: if (plain) plainGesturePaint(old) else old
          if (adjusted == old) return@Hooker chain.proceed()
          brush.color = adjusted
          try {
            chain.proceed()
          } finally {
            brush.color = old
          }
        }
      }
    })

    context.registerReceiver(receiver, IntentFilter(BILIBILI_FOOTER_TINT_ACTION), null, main, Context.RECEIVER_EXPORTED)
    receiverRegistered = true
    prefs.registerOnSharedPreferenceChangeListener(preferenceListener)
    prefsRegistered = true
    main.post(refreshRunnable)
  }

  private fun installLauncherTaskObserver(
    loader: ClassLoader,
    replace: (Method, String, XposedInterface.Hooker) -> Unit,
  ) {
    val taskStackImpl = runCatching {
      loader.loadClass("com.android.systemui.shared.system.TaskStackChangeListeners\$Impl")
    }.getOrNull() ?: return
    val onTaskStackChanged = taskStackImpl.declaredMethods.singleOrNull {
      it.name == "onTaskStackChanged" && it.parameterCount == 0
    } ?: return
    replace(onTaskStackChanged, "keihome.systemui.gesture.task", XposedInterface.Hooker { chain ->
      if (!closed && hideOnLauncher) {
        main.removeCallbacks(launcherHideRunnable)
        main.post(launcherHideRunnable)
      }
      chain.proceed()
    })
  }

  private fun refreshPreferences() {
    if (closed) return
    val nextChoice = runCatching { NavigationBackdropPreferences.read(prefs) }.getOrNull()
    if (choice != nextChoice) trackPlainHandle(null)
    choice = nextChoice
    val wantGlass = nextChoice?.glassHandle == true
    val prevGlass = glassOn
    glassOn = wantGlass
    if (prevGlass != wantGlass) {
      Log.i(TAG, "Gesture glass preference changed: $prevGlass -> $wantGlass")
    }
    val wantHide = nextChoice?.hideHandleOnLauncher == true
    val prevHide = hideOnLauncher
    hideOnLauncher = wantHide
    if (wantHide && !verifiedLoadComplete) scheduleLauncherVerification()
    if (prevHide != wantHide) {
      Log.i(TAG, "Hide gesture handle on launcher preference changed: $prevHide -> $wantHide")
    }
    if (owner != null && (wantGlass || nextChoice?.includesBilibiliArtwork(ownerUid) != true)) {
      resetTint()
    }
    if (wantGlass && glass == null) {
      glass = runCatching {
        GestureHandleGlass(context, handleClass, onStateChanged = { invalidateHandles(bindGlass = glassOn && !hideOnLauncherActive) })
      }.getOrNull()
    }
    glass?.setEnabled(wantGlass)
    updateLauncherHideState(forceInvalidate = true)
  }

  @Volatile private var verifyFuture: java.util.concurrent.Future<*>? = null
  @Volatile private var verifiedLoadComplete = false

  private fun scheduleLauncherVerification() {
    if (closed || verifiedLoadComplete) return
    val active = verifyFuture
    if (active != null && !active.isDone) return
    verifyFuture = ForkJoinPool.commonPool().submit {
      if (closed) return@submit
      val flags = PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong())
      val found = mutableSetOf<String>()
      var complete = true
      for (pkg in SUPPORTED_LAUNCHER_PACKAGES) {
        if (closed) return@submit
        try {
          val info = context.packageManager.getApplicationInfo(pkg, flags)
          if (SupportedLaunchers.isSystemApp(info)) found += pkg
        } catch (_: PackageManager.NameNotFoundException) {
          // Definitive absence.
        } catch (_: Exception) {
          complete = false
        }
      }
      if (closed) return@submit
      if (found.isNotEmpty() || complete) {
        verifiedSystemLaunchers = verifiedSystemLaunchers + found
      }
      if (complete) verifiedLoadComplete = true
      if (!closed) main.post(launcherHideRunnable)
    }
  }

  private fun updateLauncherHideState(forceInvalidate: Boolean = false) {
    if (closed) return
    if (hideOnLauncher && !verifiedLoadComplete) scheduleLauncherVerification()
    val needsTopActivity = hideOnLauncher && !imeManagedBar &&
      (!barPackageKnown || SupportedLaunchers.isSupported(foregroundBarPackage))
    val task = if (needsTopActivity) runCatching { currentTopTask() }.getOrNull() else null
    val top = task?.topActivity
    val candidate = if (barPackageKnown) foregroundBarPackage else top?.packageName
    val app = task?.topInfo()?.applicationInfo
    val verified = if (candidate != null && SupportedLaunchers.isSupported(candidate) &&
      app != null && app.packageName == candidate) {
      if (SupportedLaunchers.isSystemApp(app)) {
        if (candidate !in verifiedSystemLaunchers) verifiedSystemLaunchers = verifiedSystemLaunchers + candidate
        setOf(candidate)
      } else emptySet()
    } else verifiedSystemLaunchers
    val nextHidden = shouldHideGestureHandleOnLauncher(
      supportedLaunchers = verified,
      hideEnabled = hideOnLauncher,
      barPackageKnown = barPackageKnown,
      foregroundBarPackage = foregroundBarPackage,
      imeManagedBar = imeManagedBar,
      topPackageName = top?.packageName,
      topActivityClassName = top?.className,
    )
    val changed = hideOnLauncherActive != nextHidden
    hideOnLauncherActive = nextHidden
    glass?.setHidden(nextHidden)
    if (changed || forceInvalidate) {
      invalidateHandles(bindGlass = glassOn && !nextHidden)
    }
  }

  private fun installPlainTintTiming(
    loader: ClassLoader,
    replace: (Method, String, XposedInterface.Hooker) -> Unit,
  ) {
    val transitions = runCatching {
      loader.loadClass("com.android.systemui.navigationbar.views.NavigationBarTransitions")
    }.getOrNull() ?: return
    val duration = transitions.declaredMethods.singleOrNull {
      it.name == "getTintAnimationDuration" && it.parameterCount == 0 &&
        it.returnType == Int::class.javaPrimitiveType
    } ?: return
    val viewField = runCatching { transitions.getDeclaredField("mView").apply { isAccessible = true } }.getOrNull() ?: return
    val modeField = runCatching { transitions.getDeclaredField("mNavBarMode").apply { isAccessible = true } }.getOrNull() ?: return

    replace(duration, "keihome.systemui.gesture.contrast.duration", XposedInterface.Hooker { chain ->
      val native = chain.proceed() as Int
      val settings = choice ?: return@Hooker native
      val pkg = foregroundBarPackage ?: return@Hooker native
      if (closed || native <= 120 || !settings.enabled || settings.glassHandle || pkg !in settings.packages ||
        (pkg == BILIBILI_PACKAGE && settings.bilibiliArtwork)) {
        return@Hooker native
      }
      val handle = runCatching {
        val view = viewField.get(chain.thisObject) as View
        if (modeField.getInt(chain.thisObject) != 2 || view.display?.displayId != Display.DEFAULT_DISPLAY ||
          view.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) != false || keyguard?.isKeyguardLocked != false) {
          return@runCatching null
        }
        val handle = view.findViewById<View>(handleId) ?: return@runCatching null
        val top = currentTopTask() ?: return@runCatching null
        val info = top.topInfo() ?: return@runCatching null
        if (top.topActivity?.packageName != pkg || info.packageName != pkg ||
          !settings.includes(pkg, info.applicationInfo.uid)) {
          return@runCatching null
        }
        handle
      }.getOrNull()
      trackPlainHandle(handle)
      if (handle != null) 120 else native
    })
  }

  // Bar ownership and task-stack callbacks can lag same-package activity transitions.
  // Query only after local rejection checks; caching across callbacks can apply stale tint or
  // hide the handle over a different launcher activity.
  @Suppress("DEPRECATION")
  private fun currentTopTask(): ActivityManager.RunningTaskInfo? =
    tasks?.getRunningTasks(1)?.firstOrNull()

  private fun trackPlainHandle(view: View?) {
    val previous = plainHandle?.get()
    if (previous === view) return
    plainHandle = view?.let(::WeakReference)
    previous?.invalidate()
    view?.invalidate()
  }

  private fun invalidateHandles(bindGlass: Boolean = false) {
    for (root in WindowInspector.getGlobalWindowViews()) {
      if (root.display?.displayId == Display.DEFAULT_DISPLAY && root.findViewById<View>(handleId) != null) {
        visitHandles(root, bindGlass)
      }
    }
  }

  private fun visitHandles(view: View, bindGlass: Boolean) {
    if (view.id == handleId) {
      if (bindGlass) glass?.bind(view)
      view.invalidate()
    } else if (view is ViewGroup) {
      for (index in 0 until view.childCount) {
        visitHandles(view.getChildAt(index), bindGlass)
      }
    }
  }

  private fun resetTint() {
    death?.let { listener ->
      try { owner?.unlinkToDeath(listener, 0) } catch (_: Throwable) {}
    }
    owner = null
    ownerUid = -1
    death = null
    if (color != null) {
      color = null
      invalidateHandles()
    }
  }

  /** Drain main-thread view ownership before API 102 admits the successor. */
  fun closeBefore(deadline: Long): Boolean {
    if (Looper.myLooper() == main.looper) {
      return dispose()
    }
    val release = FutureTask { dispose() }
    if (!main.postAtFrontOfQueue(release)) return false
    return try {
      release.get((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS)
    } catch (_: TimeoutException) {
      release.cancel(false)
      main.removeCallbacks(release)
      false
    } catch (_: InterruptedException) {
      Thread.currentThread().interrupt()
      release.cancel(false)
      main.removeCallbacks(release)
      false
    }
  }

  fun close(): Boolean = if (Looper.myLooper() == main.looper) {
    dispose()
  } else {
    main.post { dispose() }
    false
  }

  private fun dispose(): Boolean {
    trackPlainHandle(null)
    closed = true
    glassOn = false
    hideOnLauncher = false
    hideOnLauncherActive = false
    val pendingVerify = verifyFuture
    verifyFuture = null
    pendingVerify?.cancel(true)
    main.removeCallbacksAndMessages(null)
    var allClean = pendingVerify == null || pendingVerify.isDone
    if (!allClean) {
      allClean = try {
        pendingVerify?.get(200, TimeUnit.MILLISECONDS)
        true
      } catch (_: java.util.concurrent.CancellationException) {
        true
      } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        false
      } catch (_: Exception) {
        pendingVerify?.isDone == true
      }
    }
    if (receiverRegistered) {
      try {
        context.unregisterReceiver(receiver)
        receiverRegistered = false
      } catch (failure: IllegalArgumentException) {
        if (failure.message?.startsWith("Receiver not registered:") == true) receiverRegistered = false
        else allClean = false
      } catch (_: Throwable) {
        allClean = false
      }
    }
    if (prefsRegistered) {
      try {
        prefs.unregisterOnSharedPreferenceChangeListener(preferenceListener)
        prefsRegistered = false
      } catch (_: Throwable) {
        allClean = false
      }
    }
    val currentGlass = glass
    if (currentGlass != null) {
      if (currentGlass.close()) glass = null else allClean = false
    }
    resetTint()
    invalidateHandles()
    return allClean
  }

  private companion object {
    const val TAG = "KeiHomeGestureGlass"
  }
}
