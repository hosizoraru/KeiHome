package os.kei.hyper.home.xposed

import android.app.KeyguardManager
import android.app.WallpaperManager
import android.content.Context
import android.os.IBinder
import android.util.SparseArray
import android.view.Display
import android.view.SurfaceControl
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.IdentityHashMap
import java.util.function.Consumer
import os.kei.hyper.home.data.WallpaperDimStrengths
import os.kei.hyper.home.data.wallpaperOverlayDimAlpha

/** Reads and updates the platform's per-UID wallpaper dim map under `WallpaperManagerService.mLock`. */
internal class PlatformWallpaperDim(val service: Any) {
  private val type = service.javaClass
  private val lock = requireNotNull(type.getDeclaredField("mLock").apply { isAccessible = true }.get(service))
  private val user = type.getDeclaredField("mCurrentUserId").apply { isAccessible = true }
  private val wallpapers = type.getDeclaredField("mWallpaperMap").apply { isAccessible = true }
  private val requests = Class.forName("com.android.server.wallpaper.WallpaperData", false, type.classLoader)
    .getDeclaredField("mUidToDimAmount").apply { isAccessible = true }
  private val setAmount = type.getMethod(
    "setWallpaperDimAmountForUid",
    Int::class.javaPrimitiveType,
    Float::class.javaPrimitiveType,
    Int::class.javaPrimitiveType,
    Boolean::class.javaPrimitiveType,
  )

  /**
   * Updates this module's UID entry for user 0 only while holding `mLock`, so a concurrent user
   * switch cannot write to another user's wallpaper data.
   */
  fun update(uid: Int, amount: Float, aroundInvoke: (() -> Unit) -> Unit = { it() }) = synchronized(lock) {
    if (user.getInt(service) != 0) return@synchronized
    val wallpaper = checkNotNull((wallpapers.get(service) as SparseArray<*>)[0]) { "Wallpaper data unavailable" }
    val existing = (requests.get(wallpaper) as SparseArray<*>)[uid] as? Float ?: 0f
    if (existing != amount) {
      aroundInvoke { setAmount.invoke(service, uid, amount, -1, false) }
    }
  }

  companion object {
    fun resolve(context: Context): PlatformWallpaperDim {
      val manager = context.getSystemService(WallpaperManager::class.java)
      val service = WallpaperManager::class.java.getMethod("getIWallpaperManager").invoke(manager)
      return PlatformWallpaperDim(checkNotNull(service) { "Wallpaper service unavailable" })
    }
  }
}

/**
 * Coordinates per-display, per-scene (Home / Lock / AOD) wallpaper dimming inside `system_server`.
 * All overlay surface mutations are serialized onto the launcher-control worker thread.
 */
internal class WallpaperSurfaceDimming(loader: ClassLoader) {
  private val serviceClass = Class.forName("com.android.server.wallpaper.WallpaperManagerService", false, loader)
  private val connection = Class.forName("${serviceClass.name}\$WallpaperConnection", false, loader)
  private val connector = Class.forName("${serviceClass.name}\$DisplayConnector", false, loader)
  private val data = Class.forName("com.android.server.wallpaper.WallpaperData", false, loader)
  private val serviceLock = serviceClass.getDeclaredField("mLock").apply { isAccessible = true }
  private val user = serviceClass.getDeclaredField("mCurrentUserId").apply { isAccessible = true }
  private val which = connector.getDeclaredField("mWhich").apply { isAccessible = true }
  private val token = connector.getDeclaredField("mToken").apply { isAccessible = true }
  private val displayIdField = runCatching {
    connector.getDeclaredField("mDisplayId").apply { isAccessible = true }
  }.getOrNull()
  private val temporaryDim = connector.getDeclaredField("mTemporaryDimAmount").apply { isAccessible = true }
  private val owner = connector.getDeclaredField("this\$0").apply { isAccessible = true }
  private val linkedConnection = data.getDeclaredField("connection").apply { isAccessible = true }
  private val amount = data.getDeclaredField("mWallpaperDimAmount").apply { isAccessible = true }
  private val activeWallpapers = serviceClass.getDeclaredMethod("getActiveWallpapers").apply { isAccessible = true }
  private val forEach = connection.getDeclaredMethod("forEachDisplayConnector", Consumer::class.java)
    .apply { isAccessible = true }
  private val applyDimming = connector.getDeclaredMethod("applyDimming", Float::class.javaPrimitiveType)
    .apply { isAccessible = true }
  private val attach = connection.getMethod(
    "attachEngine",
    Class.forName("android.service.wallpaper.IWallpaperEngine", false, loader),
    Int::class.javaPrimitiveType,
  )
  private val keyguardCommand = serviceClass.getDeclaredMethod("dispatchKeyguardCommand", String::class.java)
  private val setDimAmountForUid = serviceClass.getMethod(
    "setWallpaperDimAmountForUid",
    Int::class.javaPrimitiveType,
    Float::class.javaPrimitiveType,
    Int::class.javaPrimitiveType,
    Boolean::class.javaPrimitiveType,
  )
  private val overlays = WallpaperDimOverlayHost.createOrNull(loader)
  private val stateMachine = WallpaperDimStateMachine<IBinder>(overlayMode = overlays != null)
  @Volatile private var applyingThread: Thread? = null
  @Volatile private var clearingUidThread: Thread? = null

  fun install(
    replace: (String, Executable, XposedInterface.Hooker) -> Unit,
    request: () -> Unit,
    guard: SystemUiHookGuard,
    lifecycle: IconRefreshReloadLifecycle? = null,
  ) {
    fun tracked(chain: XposedInterface.Chain, block: () -> Any?): Any? =
      if (lifecycle != null) lifecycle.tryTrackHook({ chain.proceed() }, block) else block()
    fun active(): Boolean = lifecycle == null || (!lifecycle.retiring && !lifecycle.retired)

    replace(WALLPAPER_DIM_CHANGE_HOOK_ID, setDimAmountForUid, XposedInterface.Hooker { chain ->
      tracked(chain) {
        val result = chain.proceed()
        if (active() && clearingUidThread !== Thread.currentThread()) {
          request()
        }
        result
      }
    })
    replace("keihome.wallpaper-surface-dim", applyDimming, XposedInterface.Hooker { chain ->
      tracked(chain) {
        val baseline = chain.getArg(0) as Float
        if (overlays != null) {
          // Keep the wallpaper BLAST layer opaque (alpha = 1) for platform/editor captures;
          // let the platform baseline pass through unchanged and sync our black ColorLayer instead.
          return@tracked chain.proceed().also {
            if (active() && applyingThread !== Thread.currentThread() &&
              stateMachine.strengths != WallpaperDimStrengths.Off
            ) request()
          }
        }
        if (!active()) return@tracked chain.proceed()
        val surface = chain.thisObject
        val adjusted = guard.run(baseline) {
          adjustedAmount(checkNotNull(surface), baseline)
        }
        if (adjusted == baseline) chain.proceed() else chain.proceed(arrayOf(adjusted))
      }
    })
    replace("keihome.wallpaper-engine-dim", attach, XposedInterface.Hooker { chain ->
      tracked(chain) {
        chain.proceed().also { if (active() && stateMachine.strengths != WallpaperDimStrengths.Off) request() }
      }
    })
    overlays?.let { host ->
      replace("keihome.wallpaper-bbq-surface", host.setWallpaperBBQSurface, XposedInterface.Hooker { chain ->
        tracked(chain) {
          chain.proceed().also { if (active() && stateMachine.strengths != WallpaperDimStrengths.Off) request() }
        }
      })
    }
    replace("keihome.wallpaper-shared-engine-dim", keyguardCommand, XposedInterface.Hooker { chain ->
      tracked(chain) {
        if (!active()) return@tracked chain.proceed()
        val locked = when (chain.getArg(0)) {
          "android.wallpaper.keyguardappearing" -> true
          "android.wallpaper.keyguardgoingaway" -> false
          else -> return@tracked chain.proceed()
        }
        val needsWorkerSync = guard.run(false) {
          onKeyguardCommand(checkNotNull(chain.thisObject), locked)
        }
        chain.proceed().also { if (needsWorkerSync && active()) request() }
      }
    })
  }

  /** Runs `block` while suppressing self-triggered `setWallpaperDimAmountForUid` hooks. */
  fun <T> suppressingUidChangeHook(block: () -> T): T {
    val previous = clearingUidThread
    clearingUidThread = Thread.currentThread()
    return try {
      block()
    } finally {
      clearingUidThread = previous
    }
  }

  /**
   * Records a display's doze state on the control worker. Applies directly in legacy mode and
   * returns `true` only when overlay mode needs a subsequent [update] pass.
   */
  fun setDisplayDozing(service: Any, displayId: Int, dozing: Boolean): Boolean =
    synchronized(checkNotNull(serviceLock.get(service))) {
      val surfaces = ArrayList<Any>()
      val descriptors = collectConnectorsLocked(service, surfaces)
      val changed = stateMachine.onDisplayDozeChanged(user.getInt(service), displayId, dozing, descriptors)
      if (overlays == null) {
        for ((index, next) in changed) {
          applyDimming.invoke(surfaces[index], next)
        }
        return false
      }
      changed.isNotEmpty()
    }

  /** Seeds initial doze state for a display before the first [update]. */
  fun seedDisplayDozing(service: Any, displayId: Int, dozing: Boolean) {
    synchronized(checkNotNull(serviceLock.get(service))) {
      stateMachine.setDisplayDozing(displayId, dozing)
    }
  }

  private fun onKeyguardCommand(service: Any, locked: Boolean): Boolean {
    synchronized(checkNotNull(serviceLock.get(service))) {
      val surfaces = ArrayList<Any>()
      val descriptors = collectConnectorsLocked(service, surfaces)
      val changed = stateMachine.onKeyguardTransition(user.getInt(service), locked, descriptors)
      if (changed.isEmpty()) return false
      if (overlays != null) {
        // Serialize ColorLayer updates onto the control worker instead of mutating from Binder threads.
        return true
      }
      for ((index, next) in changed) {
        applyDimming.invoke(surfaces[index], next)
      }
      return false
    }
  }

  private fun collectConnectorsLocked(
    service: Any,
    surfacesOut: MutableList<Any>,
  ): List<WallpaperConnectorDescriptor<IBinder>> {
    val descriptors = ArrayList<WallpaperConnectorDescriptor<IBinder>>()
    forEachConnector(service) { surface, baseline ->
      surfacesOut += surface
      descriptors += WallpaperConnectorDescriptor(
        token = token.get(surface) as? IBinder,
        destination = destination(surface),
        wallpaperDimAmount = baseline,
        temporaryDimAmount = temporaryDim.getFloat(surface),
        displayId = displayId(surface),
      )
    }
    return descriptors
  }

  private fun forEachConnector(service: Any, action: (Any, Float) -> Unit) {
    for (wallpaper in activeWallpapers.invoke(service) as Array<*>) {
      if (wallpaper == null) continue
      val connection = linkedConnection.get(wallpaper) ?: continue
      val baseline = amount.getFloat(wallpaper)
      forEach.invoke(connection, Consumer<Any> { surface -> action(surface, baseline) })
    }
  }

  fun update(
    context: Context,
    service: Any,
    enabled: Boolean,
    strengths: WallpaperDimStrengths,
    force: Boolean,
    seq: Long,
    resampleKeyguard: Boolean = false,
  ): SystemUiWallpaperDimState? {
    val serviceMonitor = checkNotNull(serviceLock.get(service))
    val shouldSample = resampleKeyguard || stateMachine.keyguardLocked == null
    val sampleEpoch = if (shouldSample) synchronized(serviceMonitor) { stateMachine.keyguardEpoch } else -1L
    val initialKeyguard = if (shouldSample) {
      context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked
    } else null
    val host = overlays
    var uiState: SystemUiWallpaperDimState? = null
    val snapshot = synchronized(serviceMonitor) {
      val currentUserId = user.getInt(service)
      val surfaces = ArrayList<Any>()
      val descriptors = collectConnectorsLocked(service, surfaces)
      val result = stateMachine.runUpdate(
        currentUserId = currentUserId,
        nextStrengths = strengths,
        force = force,
        initialKeyguard = initialKeyguard,
        resampleKeyguard = resampleKeyguard,
        keyguardSampleEpoch = if (shouldSample) sampleEpoch else stateMachine.keyguardEpoch,
      ) { previous, firstApply, reapply, recordOverlay ->
        if (host != null) {
          val previousApplying = applyingThread
          try {
            applyingThread = Thread.currentThread()
            for (index in surfaces.indices) {
              val surface = surfaces[index]
              val descriptor = descriptors[index]
              if (firstApply) {
                // Restore engine alpha to platform baseline (clears any dim left by older KeiHome builds).
                applyDimming.invoke(surface, descriptor.wallpaperDimAmount)
              }
              val engineBaseline = descriptor.engineBaseline
              val target = adjustedAmount(surface, engineBaseline, strengths)
              val overlayAlpha = wallpaperOverlayDimAlpha(target, engineBaseline)
              descriptor.token?.let { binder -> recordOverlay(binder, overlayAlpha) }
            }
          } finally {
            applyingThread = previousApplying
          }
        } else {
          for (index in surfaces.indices) {
            val surface = surfaces[index]
            val baseline = descriptors[index].wallpaperDimAmount
            if (reapply || adjustedAmount(surface, baseline, strengths) != adjustedAmount(surface, baseline, previous)) {
              applyDimming.invoke(surface, baseline)
            }
          }
        }
      }
      uiState = stateMachine.systemUiState(
        currentUserId = currentUserId,
        enabled = enabled,
        connectors = descriptors,
        fallbackBaseline = 0f,
        seq = seq,
      )
      result
    }
    if (host != null && snapshot != null) host.syncAll(snapshot)
    return uiState
  }

  fun clear() {
    overlays?.clear()
  }

  private fun adjustedAmount(
    surface: Any,
    baseline: Float,
    current: WallpaperDimStrengths = stateMachine.strengths,
  ): Float = stateMachine.adjustedAmount(
    destination = destination(surface),
    baseline = baseline,
    ownerUserId = user.getInt(owner.get(surface)),
    displayId = displayId(surface),
    current = current,
  )

  private fun destination(surface: Any): Int = which.getInt(surface) and SHARED

  private fun displayId(surface: Any): Int = displayIdField?.getInt(surface) ?: Display.DEFAULT_DISPLAY

  private companion object {
    const val WALLPAPER_DIM_CHANGE_HOOK_ID = "keihome.wallpaper-dim-change"
    const val SHARED = WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK
  }
}

/**
 * Attaches an opaque-preserving black ColorLayer child to each wallpaper's BBQ SurfaceControl so
 * Wallpaper BBQ wrapper keeps alpha = 1.0 when captured in isolation (e.g. Lockscreen Editor).
 */
private class WallpaperDimOverlayHost private constructor(
  val setWallpaperBBQSurface: Executable,
  private val getService: java.lang.reflect.Method,
  private val globalLockField: java.lang.reflect.Field,
  private val rootField: java.lang.reflect.Field,
  private val getWindowToken: java.lang.reflect.Method,
  private val asWallpaperToken: java.lang.reflect.Method,
  private val childrenField: java.lang.reflect.Field,
  private val windowStateStubField: java.lang.reflect.Field,
  private val getWallpaperBBQSurface: java.lang.reflect.Method,
  private val makeChildSurface: java.lang.reflect.Method,
  private val setColorLayer: java.lang.reflect.Method,
  private val setColor: java.lang.reflect.Method,
) {
  private val stateLock = Any()
  private var cachedWm: Any? = null
  private val tracker = WallpaperOverlayTracker<IBinder, ResolvedParent, SurfaceControl>(
    parentIdentity = { it.parent },
    isLayerValid = { it.isValid },
  )

  private fun windowManager(): Any? = cachedWm ?: getService.invoke(null, "window")?.also { cachedWm = it }

  fun syncAll(targets: Map<IBinder, Float>) {
    synchronized(stateLock) {
      var activeWm: Any? = null
      tracker.reconcile(
        targets = targets,
        resolveParents = { tokens -> activeWm?.let { resolveParentsLocked(it, tokens) } ?: emptyMap() },
        createLayer = ::createDimLayerLocked,
        commit = ::commit,
        underParentLock = { block ->
          val wm = windowManager()
          val globalLock = wm?.let { globalLockField.get(it) }
          if (wm != null && globalLock != null) {
            activeWm = wm
            synchronized(globalLock) { block() }
          }
        },
      )
    }
  }

  fun clear() = synchronized(stateLock) {
    tracker.clear(::commit)
  }

  private class ResolvedParent(val tokenContainer: Any, val parent: SurfaceControl)

  private fun resolveParentsLocked(wm: Any, tokens: Collection<IBinder>): Map<IBinder, ResolvedParent> {
    if (tokens.isEmpty()) return emptyMap()
    val root = rootField.get(wm) ?: return emptyMap()
    val result = IdentityHashMap<IBinder, ResolvedParent>()
    for (binder in tokens) {
      val wt = getWindowToken.invoke(root, binder) ?: continue
      val wwt = asWallpaperToken.invoke(wt) ?: continue
      @Suppress("UNCHECKED_CAST")
      val children = childrenField.get(wwt) as? List<Any> ?: continue
      for (i in children.lastIndex downTo 0) {
        val stub = windowStateStubField.get(children[i]) ?: continue
        val bbq = getWallpaperBBQSurface.invoke(stub) as? SurfaceControl ?: continue
        if (bbq.isValid) {
          result[binder] = ResolvedParent(wwt, bbq)
          break
        }
      }
    }
    return result
  }

  private fun createDimLayerLocked(resolved: ResolvedParent): SurfaceControl? {
    if (!resolved.parent.isValid) return null
    val builder = makeChildSurface.invoke(resolved.tokenContainer, null) as SurfaceControl.Builder
    builder.setParent(resolved.parent)
    setColorLayer.invoke(builder)
    return builder.setName(LAYER_NAME).build()
  }

  private fun commit(toApply: List<Pair<SurfaceControl, Float>>, toRelease: List<SurfaceControl>) {
    if (toApply.isEmpty() && toRelease.isEmpty()) return
    SurfaceControl.Transaction().use { tx ->
      var dirty = false
      for ((layer, alpha) in toApply) {
        if (!layer.isValid) continue
        setColor.invoke(tx, layer, BLACK)
        tx.setLayer(layer, DIM_LAYER_Z).setAlpha(layer, alpha).setVisibility(layer, true)
        dirty = true
      }
      for (layer in toRelease) {
        if (!layer.isValid) continue
        tx.setVisibility(layer, false).reparent(layer, null)
        dirty = true
      }
      if (dirty) tx.apply()
    }
    for (layer in toRelease) {
      try {
        layer.release()
      } catch (_: Throwable) {
      }
    }
  }

  companion object {
    private const val LAYER_NAME = "KeiHome wallpaper dim"
    private const val DIM_LAYER_Z = 1
    private val BLACK = floatArrayOf(0f, 0f, 0f)

    private fun findDeclaredMethod(
      type: Class<*>,
      name: String,
      vararg params: Class<*>,
    ): java.lang.reflect.Method {
      var cursor: Class<*>? = type
      while (cursor != null) {
        try {
          return cursor.getDeclaredMethod(name, *params).apply { isAccessible = true }
        } catch (_: NoSuchMethodException) {
          cursor = cursor.superclass
        }
      }
      throw NoSuchMethodException("${type.name}.$name")
    }

    fun createOrNull(loader: ClassLoader): WallpaperDimOverlayHost? = runCatching {
      val sessionClass = Class.forName("com.android.server.wm.Session", false, loader)
      val iWindowClass = Class.forName("android.view.IWindow", false, loader)
      val setBbq = sessionClass.getMethod("setWallpaperBBQSurface", iWindowClass, SurfaceControl::class.java)
      val serviceManager = Class.forName("android.os.ServiceManager", false, loader)
      val getService = serviceManager.getMethod("getService", String::class.java)
      val wmClass = Class.forName("com.android.server.wm.WindowManagerService", false, loader)
      val globalLock = wmClass.getDeclaredField("mGlobalLock").apply { isAccessible = true }
      val rootField = wmClass.getDeclaredField("mRoot").apply { isAccessible = true }
      val rootClass = Class.forName("com.android.server.wm.RootWindowContainer", false, loader)
      val getWindowToken = findDeclaredMethod(rootClass, "getWindowToken", IBinder::class.java)
      val windowTokenClass = Class.forName("com.android.server.wm.WindowToken", false, loader)
      val asWallpaperToken = findDeclaredMethod(windowTokenClass, "asWallpaperToken")
      val windowContainerClass = Class.forName("com.android.server.wm.WindowContainer", false, loader)
      val childrenField = windowContainerClass.getDeclaredField("mChildren").apply { isAccessible = true }
      val makeChildSurface = findDeclaredMethod(windowContainerClass, "makeChildSurface", windowContainerClass)
      val windowStateClass = Class.forName("com.android.server.wm.WindowState", false, loader)
      val stubField = windowStateClass.getDeclaredField("mWindowStateStub").apply { isAccessible = true }
      val stubClass = Class.forName("com.android.server.wm.WindowStateStub", false, loader)
      val getBbq = stubClass.getMethod("getWallpaperBBQSurface")
      val setColorLayer = SurfaceControl.Builder::class.java.getMethod("setColorLayer")
      val setColor = SurfaceControl.Transaction::class.java.getMethod(
        "setColor", SurfaceControl::class.java, FloatArray::class.java,
      )
      WallpaperDimOverlayHost(
        setWallpaperBBQSurface = setBbq,
        getService = getService,
        globalLockField = globalLock,
        rootField = rootField,
        getWindowToken = getWindowToken,
        asWallpaperToken = asWallpaperToken,
        childrenField = childrenField,
        windowStateStubField = stubField,
        getWallpaperBBQSurface = getBbq,
        makeChildSurface = makeChildSurface,
        setColorLayer = setColorLayer,
        setColor = setColor,
      )
    }.getOrNull()
  }
}
