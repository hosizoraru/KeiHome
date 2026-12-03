package os.kei.hyper.home.xposed

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Synchronizes host `com.android.systemui`'s `MiuiMaterialUtils.onDefaultThemeChanged(boolean)`
 * with KeiHome's material override so Bionics/Liquid Glass refraction never samples a zero-radius
 * host blur buffer when a third-party status bar or plugin theme is active.
 */
internal class SystemUiHostMaterialBridge(
  private val xposed: XposedInterface,
  private val hostClassLoader: ClassLoader,
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val replace: (Method, String, XposedInterface.Hooker) -> Unit,
  optionalGuard: (String) -> SystemUiHookGuard,
  private val enabled: AtomicBoolean,
  private val onBridgeDegraded: () -> Unit,
  private val capabilityCheck: ((Context?) -> Boolean)? = null,
) {
  private class HostHandles(
    val onDefaultThemeChanged: Method,
    val materialUtilsField: Field,
    val hostBlurOpened: Method?,
  )

  private val rawGuard = optionalGuard("host material default-theme bridge")
  private val syncLock = Any()
  private val requiresHostBridge = AtomicBoolean()
  private val bridgeHealthy = AtomicBoolean()
  private val hostConfirmedTrue = AtomicBoolean()
  private val hostOverriddenTrue = AtomicBoolean()
  private val lastOemDefaultTheme = AtomicReference<Boolean?>(null)
  private val reentrantSync: ThreadLocal<BooleanArray> = ThreadLocal.withInitial { BooleanArray(1) }

  @Volatile private var hostHandles: HostHandles? = null
  @Volatile private var hostContextRef: WeakReference<Context>? = null
  @Volatile private var liveMaterialUtils: WeakReference<Any>? = null
  @Volatile private var realDefaultThemeReader: (() -> Boolean?)? = null

  internal val isBridgeRequired: Boolean
    get() = requiresHostBridge.get()

  internal val isBridgeHealthy: Boolean
    get() = bridgeHealthy.get()

  internal val hasHostBlurReader: Boolean
    get() = hostHandles?.hostBlurOpened != null

  fun attachRealDefaultThemeReader(reader: (() -> Boolean?)?) {
    realDefaultThemeReader = reader
  }

  fun initialize(hostInitialization: SystemUiInitialization, applicationProvider: () -> Any?): Boolean =
    hostInitialization.run(STAGE_NAME) {
      val materialUtilsClass = try {
        Class.forName(MATERIAL_UTILS_CLASS, false, hostClassLoader)
      } catch (_: ClassNotFoundException) {
        requiresHostBridge.set(false)
        bridgeHealthy.set(true)
        xposed.log(Log.INFO, TAG, "Host $MATERIAL_UTILS_CLASS absent; keeping plugin-only material behavior")
        return@run true
      }

      // Once the host defines MiuiMaterialUtils, any contract miss or runtime trip must fail closed
      // so the plugin never enables Bionics while the host keeps glass blur at zero.
      requiresHostBridge.set(true)
      bridgeHealthy.set(false)
      hostConfirmedTrue.set(false)
      hostOverriddenTrue.set(false)

      val application = applicationProvider() ?: return@run false
      if (application is Context) hostContextRef = WeakReference(application)

      val onDefaultThemeChanged = materialUtilsClass.getDeclaredMethod(
        ON_DEFAULT_THEME_CHANGED,
        Boolean::class.javaPrimitiveType,
      ).also {
        check(
          it.declaringClass === materialUtilsClass &&
            it.returnType == Void.TYPE &&
            !Modifier.isStatic(it.modifiers) &&
            !Modifier.isNative(it.modifiers) &&
            !Modifier.isAbstract(it.modifiers),
        ) { "Unexpected host signature: $it" }
        it.isAccessible = true
      }

      val contentControllerClass = Class.forName(CONTENT_CONTROLLER_CLASS, false, hostClassLoader)
      val updateContent = contentControllerClass.declaredMethods.single {
        (it.name == "updateContent" || it.name.startsWith("updateContent$")) &&
          it.parameterCount == 0 &&
          it.returnType == Void.TYPE &&
          !Modifier.isStatic(it.modifiers) &&
          !Modifier.isNative(it.modifiers) &&
          !Modifier.isAbstract(it.modifiers)
      }.also { it.isAccessible = true }

      val materialUtilsField = contentControllerClass.declaredFields.single {
        it.type === materialUtilsClass && !Modifier.isStatic(it.modifiers)
      }.also { it.isAccessible = true }

      val hostBlurOpened = resolveOptionalHostBlurOpened()
      val handles = HostHandles(onDefaultThemeChanged, materialUtilsField, hostBlurOpened)
      hostHandles = handles

      replace(onDefaultThemeChanged, HOST_DEFAULT_THEME_ID, XposedInterface.Hooker { chain ->
        if (reentrantSync.get()?.get(0) == true || !lifecycle.enter()) return@Hooker chain.proceed()
        try {
          val raw = chain.getArg(0) as Boolean
          val effective = guarded(raw) {
            if (enabled.get() && isHostMaterialCapable(handles, contextOverride = null)) true else raw
          }
          val result = try {
            if (effective == raw) chain.proceed() else chain.proceed(arrayOf(effective))
          } catch (failure: Throwable) {
            synchronized(syncLock) {
              hostConfirmedTrue.set(false)
              hostOverriddenTrue.set(false)
            }
            throw failure
          }
          synchronized(syncLock) {
            val receiver = chain.thisObject
            if (receiver != null) liveMaterialUtils = WeakReference(receiver)
            lastOemDefaultTheme.set(raw)
            val confirmed = bridgeHealthy.get() && effective
            hostConfirmedTrue.set(confirmed)
            hostOverriddenTrue.set(confirmed && !raw)
          }
          result
        } finally {
          lifecycle.leave()
        }
      })

      replace(updateContent, HOST_CONTENT_UPDATE_ID, XposedInterface.Hooker { chain ->
        if (!lifecycle.enter()) return@Hooker chain.proceed()
        try {
          val result = chain.proceed()
          val controller = chain.thisObject
          if (controller != null) {
            guarded(Unit) {
              val utils = handles.materialUtilsField.get(controller) ?: return@guarded
              liveMaterialUtils = WeakReference(utils)
              if (enabled.get() || hostOverriddenTrue.get()) {
                val _ = synchronized(syncLock) {
                  syncPolicyLocked(handles, utils, contextOverride = null)
                }
              }
            }
          }
          result
        } finally {
          lifecycle.leave()
        }
      })

      val adopted = adoptLiveMaterialUtils(materialUtilsClass, application)
      bridgeHealthy.set(true)
      val live = liveMaterialUtils?.get()
      if (live != null && enabled.get()) {
        val _ = guarded(false) {
          synchronized(syncLock) { syncPolicyLocked(handles, live, contextOverride = null) }
        }
      }
      xposed.log(
        Log.INFO,
        TAG,
        "Host material default-theme bridge ready; adopted=$adopted confirmedTrue=${hostConfirmedTrue.get()}",
      )
      true
    }

  fun syncInitialPolicy() {
    if (!requiresHostBridge.get() || !bridgeHealthy.get()) return
    val handles = hostHandles ?: return
    val utils = liveMaterialUtils?.get() ?: return
    val _ = guarded(false) {
      synchronized(syncLock) {
        if (enabled.get()) {
          syncPolicyLocked(handles, utils, contextOverride = null)
        } else if (realDefaultThemeReader?.invoke() == false) {
          // Clear stale forced `true` inherited across an API 102 reload after opt-out.
          restoreRealDefaultThemeLocked(handles, utils)
        } else {
          false
        }
      }
    }
  }

  fun syncNow(contextOverride: Context? = null): Boolean {
    if (!requiresHostBridge.get()) return true
    if (!bridgeHealthy.get()) return false
    val handles = hostHandles ?: return false
    val utils = liveMaterialUtils?.get() ?: return false
    return guarded(false) {
      synchronized(syncLock) { syncPolicyLocked(handles, utils, contextOverride) }
    }
  }

  fun syncForStartedControlCenter() {
    if (!requiresHostBridge.get() || !bridgeHealthy.get() || !enabled.get()) return
    val handles = hostHandles ?: return
    val utils = liveMaterialUtils?.get() ?: return
    val _ = guarded(false) {
      synchronized(syncLock) { syncForOverrideLocked(handles, utils, contextOverride = null) }
    }
  }

  fun ensureSyncedForPluginOverride(context: Context? = null): Boolean {
    if (!requiresHostBridge.get()) return true
    if (!bridgeHealthy.get()) return false
    val handles = hostHandles ?: return false
    val utils = liveMaterialUtils?.get() ?: return false
    return guarded(false) {
      synchronized(syncLock) { syncForOverrideLocked(handles, utils, context) }
    }
  }

  fun restoreRealDefaultThemeIfNeeded() {
    if (!requiresHostBridge.get() || !bridgeHealthy.get()) return
    if (!hostOverriddenTrue.get() && !hostConfirmedTrue.get()) return
    val handles = hostHandles ?: return
    val utils = liveMaterialUtils?.get() ?: return
    val _ = guarded(false) {
      synchronized(syncLock) { restoreRealDefaultThemeLocked(handles, utils) }
    }
  }

  fun clear() {
    synchronized(syncLock) {
      hostHandles = null
      hostContextRef = null
      liveMaterialUtils = null
      realDefaultThemeReader = null
      lastOemDefaultTheme.set(null)
      bridgeHealthy.set(false)
      hostConfirmedTrue.set(false)
      hostOverriddenTrue.set(false)
    }
  }

  private fun syncForOverrideLocked(handles: HostHandles, utils: Any, contextOverride: Context?): Boolean {
    if (!isHostMaterialCapable(handles, contextOverride)) {
      if (hostOverriddenTrue.get() || hostConfirmedTrue.get()) {
        val _ = restoreRealDefaultThemeLocked(handles, utils)
      }
      return false
    }
    if (hostConfirmedTrue.get()) return true
    return syncPolicyLocked(handles, utils, contextOverride) && hostConfirmedTrue.get()
  }

  private fun syncPolicyLocked(handles: HostHandles, utils: Any, contextOverride: Context?): Boolean {
    if (enabled.get() && isHostMaterialCapable(handles, contextOverride)) {
      invokeHostDefaultThemeChanged(handles, utils, true)
      val real = readRealDefaultTheme()
      hostConfirmedTrue.set(true)
      hostOverriddenTrue.set(real != true)
      return true
    }
    return restoreRealDefaultThemeLocked(handles, utils)
  }

  private fun restoreRealDefaultThemeLocked(handles: HostHandles, utils: Any): Boolean {
    val real = readRealDefaultTheme() ?: return false
    invokeHostDefaultThemeChanged(handles, utils, real)
    hostOverriddenTrue.set(false)
    hostConfirmedTrue.set(real)
    return true
  }

  private fun invokeHostDefaultThemeChanged(handles: HostHandles, utils: Any, value: Boolean) {
    val flag = reentrantSync.get() ?: BooleanArray(1).also(reentrantSync::set)
    val previous = flag[0]
    flag[0] = true
    try {
      val _ = handles.onDefaultThemeChanged.invoke(utils, value)
    } finally {
      flag[0] = previous
    }
  }

  private fun isHostMaterialCapable(handles: HostHandles, contextOverride: Context?): Boolean {
    capabilityCheck?.let { return it(contextOverride ?: hostContextRef?.get()) }
    val reader = handles.hostBlurOpened ?: return false
    val context = contextOverride ?: hostContextRef?.get() ?: return false
    return reader.invoke(null, context) as Boolean
  }

  private fun readRealDefaultTheme(): Boolean? =
    realDefaultThemeReader?.invoke() ?: lastOemDefaultTheme.get()

  private fun adoptLiveMaterialUtils(materialUtilsClass: Class<*>, application: Any): Boolean {
    val priority = SystemUiStatusBarOwnerPriority.inspect(
      ownerType = materialUtilsClass,
      application = application,
      registryValues = emptyList(),
      deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ADOPT_DEADLINE_MS),
    ) { value ->
      value !is Context && value !is View && value !is Bitmap &&
        value.javaClass.classLoader === hostClassLoader
    }
    val owner = priority.owner ?: return false
    liveMaterialUtils = WeakReference(owner)
    return true
  }

  private fun resolveOptionalHostBlurOpened(): Method? = try {
    Class.forName(HOST_BLUR_COMPAT_CLASS, false, hostClassLoader)
      .getDeclaredMethod(GET_BACKGROUND_BLUR_OPENED, Context::class.java)
      .takeIf {
        it.declaringClass.name == HOST_BLUR_COMPAT_CLASS &&
          it.returnType == Boolean::class.javaPrimitiveType &&
          Modifier.isPublic(it.modifiers) &&
          Modifier.isStatic(it.modifiers) &&
          !Modifier.isNative(it.modifiers)
      }?.apply { isAccessible = true }
  } catch (failure: Throwable) {
    recoverableSystemUiFailure(failure)
    null
  }

  private inline fun <T> guarded(fallback: T, crossinline action: () -> T): T {
    if (!bridgeHealthy.get()) return fallback
    var succeeded = false
    val result = rawGuard.run(fallback) {
      action().also { succeeded = true }
    }
    if (!succeeded && rawGuard.disabled.get()) {
      degrade()
    }
    return result
  }

  private fun degrade() {
    if (bridgeHealthy.compareAndSet(true, false)) {
      hostConfirmedTrue.set(false)
      hostOverriddenTrue.set(false)
      onBridgeDegraded()
    }
  }

  companion object {
    const val STAGE_NAME = "host material default-theme bridge"
    private const val TAG = "KeiHomeSystemUiTheme"
    private const val MATERIAL_UTILS_CLASS = "com.miui.systemui.controlcenter.utils.MiuiMaterialUtils"
    private const val CONTENT_CONTROLLER_CLASS =
      "com.miui.systemui.controlcenter.container.ControlCenterContentController"
    private const val HOST_BLUR_COMPAT_CLASS = "com.miui.systemui.util.MiBlurCompat"
    private const val ON_DEFAULT_THEME_CHANGED = "onDefaultThemeChanged"
    private const val GET_BACKGROUND_BLUR_OPENED = "getBackgroundBlurOpened"
    private const val HOST_DEFAULT_THEME_ID = "keihome.systemui.material.host-default-theme.v1"
    private const val HOST_CONTENT_UPDATE_ID = "keihome.systemui.material.host-content-update.v1"
    private const val ADOPT_DEADLINE_MS = 250L
  }
}
