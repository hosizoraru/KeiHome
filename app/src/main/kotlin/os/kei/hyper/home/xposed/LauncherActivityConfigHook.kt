package os.kei.hyper.home.xposed

import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.Trace
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Installs all `system_server` hooks into a shared [HookGroup]:
 * - Required: `LauncherAppsImpl.addOnAppsChangedListener` and `ActivityTaskManagerService.updateGlobalConfigurationLocked`
 *   (preflighted together before either is mutated).
 * - Optional: `NativeMonetSocketBroker` Binder transact, `UiModeManagerService.applyConfigurationExternallyLocked`
 *   fast-swap, and `WallpaperManagerService` dimming hooks.
 */
internal class LauncherActivityConfigHook(
  private val xposed: XposedInterface,
  private val lifecycle: IconRefreshReloadLifecycle,
  private val appearanceFastSwap: AppearanceFastSwap,
  private val logFailure: (String, Throwable) -> Unit,
) {
  data class InstallResult(
    val nativeBrokerReady: Boolean,
    val nativeBrokerInstallFailure: String?,
    val wallpaperSurfaces: WallpaperSurfaceDimming?,
  )

  interface Callbacks {
    fun onLauncherListenerRegistered(service: Any?)
    fun onStartMonitors()
    fun onRequestLauncherMaterials()
    fun onThemeOrResourceChanged(themeChanged: Boolean)
    fun onNightModeChanged(previous: Int, current: Int)
    fun onUiModeChanged()
    fun onAppearanceSyncRequested()
    fun onPokeLauncher(reason: String): Boolean
    fun onFastSwappedArchive()
    fun onLauncherRebuildRequested()
  }

  fun install(
    loader: ClassLoader,
    profile: SystemServerProfile,
    hooks: HookGroup,
    callbacks: Callbacks,
  ): InstallResult {
    // Preflight both required hooks before mutating either so duplicate-handle errors abort cleanly.
    val oldListener = hooks.preflight(LISTENER_HOOK_ID, profile.registerListener)
    val oldConfiguration = hooks.preflight(CONFIGURATION_HOOK_ID, profile.updateConfiguration)

    val (nativeBrokerReady, nativeBrokerFailure) = installNativeBroker(loader, hooks, callbacks)

    hooks.installOrReplace(
      LISTENER_HOOK_ID,
      profile.registerListener,
      XposedInterface.Hooker { chain ->
        lifecycle.trackHook {
          val result = chain.proceed()
          try {
            if (chain.getArg(0) == LauncherAppsDispatchCoordinator.LAUNCHER_PACKAGE) {
              callbacks.onLauncherListenerRegistered(chain.thisObject)
              callbacks.onStartMonitors()
            }
          } catch (failure: Throwable) {
            logFailure("could not observe launcher listener", failure)
          }
          result
        }
      },
      previous = oldListener,
    )

    hooks.installOrReplace(
      CONFIGURATION_HOOK_ID,
      profile.updateConfiguration,
      XposedInterface.Hooker { chain ->
        Trace.beginSection("KeiHome:configuration-hook")
        try {
          lifecycle.trackHook {
            val previous = profile.readUiMode(chain.thisObject)
            Trace.beginSection("KeiHome:original-configuration")
            val result = try {
              chain.proceed()
            } finally {
              Trace.endSection()
            }
            try {
              val changes = result as? Int ?: 0
              val themeChanged = changes and CONFIG_THEME != 0 && profile.iconThemeChanged(chain.thisObject)
              val resourcesChanged = iconResourceConfigurationChanged(changes)
              if (themeChanged || resourcesChanged) {
                callbacks.onThemeOrResourceChanged(themeChanged)
              }
              if (!themeChanged && !resourcesChanged && changes and ActivityInfo.CONFIG_UI_MODE != 0) {
                val current = profile.readUiMode(chain.thisObject)
                if (previous != null && current != null) {
                  Trace.beginSection("KeiHome:night-observer")
                  try {
                    callbacks.onNightModeChanged(previous, current)
                  } finally {
                    Trace.endSection()
                  }
                }
              }
              if (changes and ActivityInfo.CONFIG_UI_MODE != 0) callbacks.onUiModeChanged()
              // Fixed-appearance copies follow the night bit and re-applications of their archive.
              if (themeChanged || changes and ActivityInfo.CONFIG_UI_MODE != 0) {
                callbacks.onAppearanceSyncRequested()
              }
            } catch (failure: Throwable) {
              logFailure("could not schedule icon refresh", failure)
            }
            result
          }
        } finally {
          Trace.endSection()
        }
      },
      previous = oldConfiguration,
    )

    installAppearanceFastSwap(loader, hooks, callbacks)
    val wallpaperSurfaces = installWallpaperDimHooks(loader, hooks, callbacks)

    return InstallResult(
      nativeBrokerReady = nativeBrokerReady,
      nativeBrokerInstallFailure = nativeBrokerFailure,
      wallpaperSurfaces = wallpaperSurfaces,
    )
  }

  // The transport is optional. Missing OEM/hidden Binder APIs must not take down the
  // independently working night-mode and LauncherApps callbacks.
  private fun installNativeBroker(
    loader: ClassLoader,
    hooks: HookGroup,
    callbacks: Callbacks,
  ): Pair<Boolean, String?> {
    return try {
      val nativeTransaction = NativeMonetSocketBroker.resolveTransaction(loader)
      hooks.installOrReplace(
        NativeMonetSocketBroker.HOOK_ID,
        nativeTransaction,
        XposedInterface.Hooker { chain ->
          // Normal generated PackageManager calls are never parsed or modified.
          if (chain.getArg(0) as? Int != NativeMonetSocketBroker.TRANSACTION) {
            chain.proceed()
          } else lifecycle.trackHook {
            callbacks.onStartMonitors()
            NativeMonetSocketBroker.onTransact(
              chain.getArg(1) as Parcel,
              chain.getArg(2) as? Parcel,
              chain.getArg(3) as Int,
            ) {
              try {
                callbacks.onRequestLauncherMaterials()
              } catch (failure: Exception) {
                logFailure("could not queue launcher material replay", failure)
              }
            }
          }
        },
      )
      true to null
    } catch (failure: Throwable) {
      NativeMonetSocketBroker.stop()
      val reason = nativeMonetFailure("broker installation", failure)
      logFailure("Monet Binder transport unavailable; keeping night-mode callbacks", failure)
      false to reason
    }
  }

  /**
   * Hooks the UiModeManager commit, which holds only its own lock and runs before the new night
   * bit reaches any process. Two stats and one same-directory rename happen here; everything
   * else stays on the import worker.
   */
  private fun installAppearanceFastSwap(
    loader: ClassLoader,
    hooks: HookGroup,
    callbacks: Callbacks,
  ) {
    try {
      val service = Class.forName("com.android.server.UiModeManagerService", false, loader)
      val commit = service.getDeclaredMethod("applyConfigurationExternallyLocked")
      val applied = service.getDeclaredField("mSetUiMode").apply { isAccessible = true }
      val pending = service.getDeclaredField("mConfiguration").apply { isAccessible = true }
      require(applied.type == Int::class.javaPrimitiveType && pending.type == Configuration::class.java)
      hooks.installOrReplace(
        APPEARANCE_SWAP_HOOK_ID,
        commit,
        XposedInterface.Hooker { chain ->
          lifecycle.trackHook {
            var swapped = false
            try {
              val instance = chain.thisObject
              val before = applied.getInt(instance)
              val after = (pending.get(instance) as? Configuration)?.uiMode
              if (!lifecycle.retired && after != null && isNightModeTransition(before, after)) {
                swapped = appearanceFastSwap.beforeNightChange(
                  after and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES,
                )
                // Home reopens its icon archive only on a theme event; send it to Home's process
                // alone before the night change, so both arrive in order. Lock order UiMode -> WM.
                if (swapped) callbacks.onPokeLauncher("before night change")
              }
            } catch (failure: Throwable) {
              // Never fail the platform commit; the worker's Themes path still converges.
              logFailure("fixed-appearance pre-dispatch swap failed", failure)
            }
            val result = chain.proceed()
            if (swapped) {
              xposed.log(Log.INFO, LauncherAppsDispatchCoordinator.TAG, "Fixed-appearance icons swapped before the night change")
              // Every themed icon changed, so the night refresh needs no resource probe.
              callbacks.onFastSwappedArchive()
              callbacks.onLauncherRebuildRequested()
            }
            result
          }
        },
      )
    } catch (failure: Throwable) {
      logFailure("fixed-appearance pre-dispatch swap unavailable", failure)
    }
  }

  @Volatile private var wallpaperDimSignal: Handler? = null
  private val wallpaperDimPending = AtomicBoolean(false)

  fun cancelPendingSignals() {
    wallpaperDimSignal?.removeCallbacksAndMessages(null)
    wallpaperDimPending.set(false)
  }

  private fun installWallpaperDimHooks(
    loader: ClassLoader,
    hooks: HookGroup,
    callbacks: Callbacks,
  ): WallpaperSurfaceDimming? {
    return try {
      val wallpaper = Class.forName("com.android.server.wallpaper.WallpaperManagerService", false, loader)
      val setDim = wallpaper.getMethod(
        "setWallpaperDimAmountForUid",
        Int::class.javaPrimitiveType,
        Float::class.javaPrimitiveType,
        Int::class.javaPrimitiveType,
        Boolean::class.javaPrimitiveType,
      )
      val wallpaperContext = wallpaper.getDeclaredField("mContext").apply { isAccessible = true }
      wallpaperDimPending.set(false)
      val signal = Handler(Looper.getMainLooper()).also { wallpaperDimSignal = it }
      val guard = SystemUiHookGuard { logFailure("wallpaper dim change notification unavailable", it) }
      hooks.installOrReplace(
        WALLPAPER_DIM_HOOK_ID,
        setDim,
        XposedInterface.Hooker { chain ->
          lifecycle.trackHook {
            val result = chain.proceed()
            if (!lifecycle.retiring && !lifecycle.retired && wallpaperDimPending.compareAndSet(false, true)) {
              val service = chain.thisObject
              val posted = signal.post {
                wallpaperDimPending.set(false)
                if (lifecycle.retiring || lifecycle.retired) return@post
                guard.run(Unit) {
                  val context = wallpaperContext.get(service) as Context
                  context.sendBroadcast(
                    Intent(WALLPAPER_DIM_CHANGED).setPackage("com.android.systemui"),
                    WALLPAPER_DIM_PERMISSION,
                  )
                }
              }
              if (!posted) wallpaperDimPending.set(false)
            }
            result
          }
        },
      )
      val surfaces = WallpaperSurfaceDimming(loader)
      surfaces.install(
        { id, executable, hooker -> hooks.installOrReplace(id, executable, hooker) },
        { callbacks.onUiModeChanged() },
        guard,
        lifecycle,
      )
      surfaces
    } catch (failure: Throwable) {
      logFailure("wallpaper dim integration unavailable", recoverableSystemUiFailure(failure))
      null
    }
  }

  companion object {
    const val WALLPAPER_DIM_HOOK_ID = "keihome.wallpaper-dim-change"
    const val LISTENER_HOOK_ID = "keihome_launcher_listener"
    const val CONFIGURATION_HOOK_ID = "keihome_night_configuration"
    const val APPEARANCE_SWAP_HOOK_ID = "keihome.appearance-fast-swap"
    private const val CONFIG_THEME = 0x00400000
  }
}
