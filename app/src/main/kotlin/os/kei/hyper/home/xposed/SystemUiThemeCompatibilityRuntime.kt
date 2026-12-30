package os.kei.hyper.home.xposed

import android.app.Application
import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import os.kei.hyper.home.data.NavigationBackdropPreferences

/**
 * Thin SystemUI host coordinator: owns plugin-loader discovery, shared [ProcessThemeIconStore],
 * bounded worker pool, hook registry, and parallel/batched API 102 retirement while delegating
 * feature behavior to cohesive modules.
 */
internal class SystemUiThemeCompatibilityRuntime(
  private val xposed: XposedInterface,
  val classLoader: ClassLoader,
) : ReloadableRuntime {
  override val exportedHostLoader: ClassLoader
    get() = classLoader

  private val lifecycle = ThemeCompatibilityLifecycle()
  private val workerPool = SystemUiWorkerPool(
    lifecycle = lifecycle,
    deliverDiagnostic = { message, failure -> xposed.log(Log.WARN, TAG, message, failure) },
    deliverLog = { priority, tag, message -> xposed.log(priority, tag, message) },
  )
  private val hookRegistry = SystemUiHookRegistry(xposed)

  private class PluginInitialization(val apkPath: String, val stages: SystemUiInitialization) {
    val workKey = Any()
    @Volatile var profiles: SystemUiProfilesCache.Profiles? = null

    fun needsWork(): Boolean = if (profiles == null) stages.canRun("material profile resolution")
    else stages.canRun("material gate") || stages.canRun("volume refresh") ||
      stages.canRun("control center refresh")
  }

  private val plugins = IdentityHashMap<ClassLoader, PluginInitialization>()
  private val hostInitialization = SystemUiInitialization(::reportInitializationFailure)
  private val bootstrapKey = Any()
  private val initializationWork = CoalescingInitializationWork(
    launch = { action -> workerPool.launch(action = action) },
    reportFailure = { failure ->
      workerPool.queueDiagnostic("SystemUI background initialization failed; keeping native behavior", failure)
    },
  )

  @Volatile private var hostContext: Context? = null
  @Volatile private var gestureHandle: SystemUiGestureHandleController? = null
  @Volatile private var gestureHandleToDrain: SystemUiGestureHandleController? = null
  private val themeIconStore = ProcessThemeIconStore()
  private var appIconRuntime: SystemUiAppIconRuntime? = null

  private val materialControlCenter = SystemUiMaterialControlCenterFeature(
    xposed = xposed,
    hostClassLoader = classLoader,
    lifecycle = lifecycle,
    replace = hookRegistry::replace,
    optionalGuard = ::optionalGuard,
  )
  private val keyguardDepth = SystemUiKeyguardDepthFeature(
    xposed = xposed,
    classLoader = classLoader,
    lifecycle = lifecycle,
    replace = hookRegistry::replace,
    optionalGuard = ::optionalGuard,
    hostContext = { hostContext },
  )
  private val splashFeature = SystemUiSplashFeature(
    xposed = xposed,
    classLoader = classLoader,
    lifecycle = lifecycle,
    replace = hookRegistry::replace,
    reportOptionalFailure = ::reportOptionalFailure,
    optionalGuard = ::optionalGuard,
    initializationWork = initializationWork,
    themeIconStore = themeIconStore,
    hostContext = { hostContext },
  )

  fun install(oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    hookRegistry.adoptOldHooks(oldHooks)
    retryInitialization()
  }

  fun retryInitialization() {
    initializationWork.submit(bootstrapKey) {
      hookRegistry.neutralizeRetired(hostInitialization)
      initializeGestureTint()
      keyguardDepth.initialize(hostInitialization)
      val existing = synchronized(plugins) { plugins.entries.map { it.key to it.value.apkPath } }
      hostInitialization.run("plugin loader hook") {
        val factory = Class.forName(FACTORY_CLASS, false, classLoader)
        val createLoader = factory.declaredMethods.single {
          it.name == "createClassLoader" && it.parameterCount == 0 &&
            it.returnType == ClassLoader::class.java && !Modifier.isStatic(it.modifiers)
        }
        val appInfo = factory.declaredFields.single {
          it.type == ApplicationInfo::class.java && !Modifier.isStatic(it.modifiers)
        }.apply { isAccessible = true }
        val loaderGuard = optionalGuard("plugin scheduling")
        hookRegistry.replace(createLoader, LOADER_ID, XposedInterface.Hooker { chain ->
          if (!lifecycle.enter()) chain.proceed() else try {
            val result = chain.proceed()
            loaderGuard.run(Unit) {
              val info = appInfo.get(chain.thisObject) as? ApplicationInfo
              if (result is ClassLoader && info?.packageName == PLUGIN_PACKAGE) {
                scheduleProfile(result, info.sourceDir)
              }
            }
            result
          } finally { lifecycle.leave() }
        })
        xposed.log(Log.INFO, TAG, "Watching the native SystemUI plugin loader")
        true
      }
      materialControlCenter.initializePreferences(hostInitialization)
      val _ = materialControlCenter.initializeHostBridge(hostInitialization, ::currentApplication)
      splashFeature.initialize(hostInitialization)
      // On hot reload the plugin already exists. Read the host's live loader,
      // never create a second loader for the same plugin.
      hostInitialization.run("live plugin discovery") {
        val injector = Class.forName(INJECTOR_CLASS, false, classLoader)
        val cache = injector.declaredFields.single {
          Modifier.isStatic(it.modifiers) && Map::class.java.isAssignableFrom(it.type)
        }.apply { isAccessible = true }.get(null) as Map<*, *>
        val loader = cache[PLUGIN_PACKAGE] as? ClassLoader ?: return@run false
        val app = currentApplication() ?: return@run false
        if (existing.none { it.first === loader }) {
          scheduleProfile(loader, app.packageManager.getApplicationInfo(PLUGIN_PACKAGE, 0).sourceDir)
        }
        true
      }
      // A failed profile may have been scheduled before PackageReady.
      existing.forEach { (loader, apkPath) -> scheduleProfile(loader, apkPath) }
    }
  }

  private fun initializeGestureTint() {
    hostInitialization.run("gesture handle tint") {
      val app = currentApplication() ?: return@run false
      val prefs = xposed.getRemotePreferences(NavigationBackdropPreferences.GROUP)
      val runtime = SystemUiGestureHandleController(app, prefs, logMirror = workerPool::queueLog)
      try {
        runtime.install(classLoader, hookRegistry::replace)
      } catch (failure: Throwable) {
        runtime.closeBefore(System.nanoTime() + TimeUnit.SECONDS.toNanos(2))
        throw failure
      }
      gestureHandle = runtime
      true
    }
  }

  private fun scheduleProfile(loader: ClassLoader, apkPath: String) {
    val initialization = synchronized(plugins) {
      plugins.getOrPut(loader) {
        PluginInitialization(apkPath, SystemUiInitialization(::reportInitializationFailure))
      }
    }
    if (!initialization.needsWork() && !hostInitialization.canRun("keyguard depth dimming") &&
      !hostInitialization.canRun("notification icons") &&
      !hostInitialization.canRun("material preferences") &&
      !hostInitialization.canRun(SystemUiHostMaterialBridge.STAGE_NAME) &&
      !hostInitialization.canRun("gesture handle tint")) return
    initializationWork.submit(initialization.workKey) {
      initializeGestureTint()
      keyguardDepth.initialize(hostInitialization)
      materialControlCenter.initializePreferences(hostInitialization)
      val _ = materialControlCenter.initializeHostBridge(hostInitialization, ::currentApplication)
      hostInitialization.run("host context") context@{
        val application = currentApplication()
        val context = application ?: run {
          val threadClass = Class.forName("android.app.ActivityThread")
          val thread = threadClass.getDeclaredMethod("currentActivityThread").invoke(null)
            ?: return@context false
          thread.javaClass.getDeclaredMethod("getSystemContext")
            .apply { isAccessible = true }.invoke(thread) as? Context
        }
        hostContext = context
        context != null
      }
      splashFeature.scheduleArtwork()
      val stages = initialization.stages
      var ranDexKitStage = false
      SystemUiDexKitSession(hostContext?.codeCacheDir).use { dexSession ->
        // Notification icons do not depend on material profiles or their preferences.
        hostInitialization.run("notification icons") {
          val context = hostContext ?: return@run false
          ranDexKitStage = true
          appIconRuntime?.let {
            check(it.stop(System.nanoTime() + TimeUnit.SECONDS.toNanos(6))) {
              "Previous notification icon initialization still owns resources: ${it.retirementStatus()}"
            }
            appIconRuntime = null
          }
          SystemUiAppIconRuntime(
            context, loader, lifecycle, hookRegistry::replace, { xposed.deoptimize(it) },
            ::reportOptionalFailure,
            sharedStore = themeIconStore,
            report = { priority, tag, message -> xposed.log(priority, tag, message) },
          ).also { appIconRuntime = it }.start(dexSession)
          true
        }
        stages.run("material profile resolution") {
          ranDexKitStage = true
          initialization.profiles = SystemUiProfilesCache.resolve(
            loader, apkPath, hostContext?.codeCacheDir, dexSession = dexSession,
          )
          true
        }
        if (ranDexKitStage) {
          xposed.log(
            Log.INFO,
            TAG,
            "SystemUI DexKit session completed: bridges=${dexSession.openedCount}",
          )
        }
      }
      val profiles = initialization.profiles ?: return@submit
      materialControlCenter.installPluginProfiles(stages, profiles)
    }
  }

  private fun currentApplication(): Application? =
    Class.forName("android.app.ActivityThread").getDeclaredMethod("currentApplication").invoke(null) as? Application

  private fun optionalGuard(feature: String) = SystemUiHookGuard { failure ->
    reportOptionalFailure(feature, failure)
  }

  private fun reportOptionalFailure(feature: String, failure: Throwable) {
    workerPool.queueDiagnostic(
      "Optional SystemUI $feature disabled until reload; keeping native behavior",
      failure,
    )
  }

  private fun reportInitializationFailure(feature: String, failures: Int, exhausted: Boolean, failure: Throwable) {
    val retry = if (exhausted) "no further attempts this generation"
    else "retry allowed on the next lifecycle signal"
    workerPool.queueDiagnostic(
      "Initialization $feature failed ($failures/2); $retry; keeping native behavior",
      failure,
    )
  }

  override fun retire(saveState: () -> Unit): Boolean {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
    val hadDepth = keyguardDepth.runtime != null
    val hadGesture = gestureHandle != null
    val retired = lifecycle.retire(workersStopped = workerPool::isIdle) {
      initializationWork.close()
      try {
        materialControlCenter.unregisterPreferences()
        materialControlCenter.cancelPendingSync()
        splashFeature.unregisterPreferences()
        retireMainThreadControllers(deadline)
        check(gestureHandle?.awaitWorkerStopped(deadline) != false) {
          "Gesture handle trust worker has not stopped"
        }
        val drainedGesture = gestureHandleToDrain
        gestureHandleToDrain = null
        check(drainedGesture?.awaitWorkerStopped(deadline) != false) {
          "Gesture handle trust worker has not stopped"
        }
        check(appIconRuntime?.stop(deadline) != false) {
          "Notification icon runtime has not stopped: ${appIconRuntime?.retirementStatus()}"
        }
        appIconRuntime = null
        splashFeature.closeIconRuntime()
        check(themeIconStore.close()) { "Shared theme icon store still owns open resources" }
        check(workerPool.shutdownAndAwait(deadline)) { "SystemUI worker pool threads have not exited" }
        saveState()
      } catch (failure: Throwable) {
        materialControlCenter.reregisterPreferences()
        splashFeature.reregisterPreferences()
        throw failure
      }
      materialControlCenter.clearPreferences()
      materialControlCenter.clearBridgeState()
      splashFeature.clearPreferences()
      hostContext = null
    }
    if (!retired) {
      var needsReinit = false
      if (hadDepth && keyguardDepth.runtime == null) {
        hostInitialization.reset("keyguard depth dimming")
        needsReinit = true
      }
      if (hadGesture && gestureHandle == null) {
        hostInitialization.reset("gesture handle tint")
        needsReinit = true
      }
      workerPool.reopen()
      initializationWork.reopen()
      // A callback rejected during a failed retirement must not leave live settings or controllers stale.
      materialControlCenter.resyncPreferences()
      splashFeature.resyncPreferences()
      if (needsReinit) retryInitialization()
    }
    return retired
  }

  private fun retireMainThreadControllers(deadline: Long) {
    val gesture = gestureHandle
    val depth = keyguardDepth.runtime
    if (gesture == null && depth == null) return
    val main = Handler(Looper.getMainLooper())
    val cleanupMain: () -> Boolean = {
      // Close fallible depth & gesture registrations; clear each owner only once closed.
      val depthClosed = depth == null || depth.close()
      if (depthClosed) keyguardDepth.clearReference()
      val gestureClosed = gesture == null || gesture.close()
      if (gestureClosed) {
        gestureHandleToDrain = gesture
        gestureHandle = null
      }
      depthClosed && gestureClosed
    }
    val completed = if (Looper.myLooper() == main.looper) {
      cleanupMain()
    } else {
      val task = FutureTask(cleanupMain)
      if (!main.postAtFrontOfQueue(task)) {
        false
      } else {
        try {
          task.get((deadline - System.nanoTime()).coerceAtLeast(0L), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
          task.cancel(false)
          main.removeCallbacks(task)
          false
        }
      }
    }
    check(completed) { "Gesture/keyguard depth main-thread cleanup pending" }
  }

  override fun retirementStatus(): String = lifecycle.retirementFailure ?: "cleanup pending"

  companion object {
    const val PACKAGE_NAME = "com.android.systemui"
    private const val PLUGIN_PACKAGE = "miui.systemui.plugin"
    private const val FACTORY_CLASS = "com.android.systemui.shared.plugins.PluginInstance\$PluginFactory"
    private const val APPLICATION_CLASS = "com.android.systemui.SystemUIApplication"
    private const val INJECTOR_CLASS = "com.miui.systemui.plugin.PluginInstanceInjector"
    private const val TAG = "KeiHomeSystemUiTheme"
    private const val LOADER_ID = "keihome.systemui.material.loader.v1"

    fun isHostClassLoader(loader: ClassLoader): Boolean {
      try {
        Class.forName(FACTORY_CLASS, false, loader)
        return true
      } catch (failure: Throwable) {
        recoverableSystemUiFailure(failure)
      }
      return try {
        Application::class.java.isAssignableFrom(Class.forName(APPLICATION_CLASS, false, loader))
      } catch (failure: Throwable) {
        recoverableSystemUiFailure(failure)
        false
      }
    }
  }
}
