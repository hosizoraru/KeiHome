package os.kei.hyper.home.xposed

import android.content.ComponentCallbacks
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Animatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Trace
import android.provider.Settings
import android.util.Log
import java.io.File
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean
import os.kei.hyper.home.iconpack.IconPackComponent
import os.kei.hyper.home.iconpack.NativePaletteIcon
import os.kei.hyper.home.iconpack.OriginalAppIcons
import os.kei.hyper.home.iconpack.OriginalIconShape
import os.kei.hyper.home.iconpack.nativeLauncherActivityName

/** Prepares starting-window artwork from the active icon archive or the stock HyperOS producer. */
internal class SplashIconArtwork(
  private val maintenance: () -> Unit,
  private val sharedStore: ProcessThemeIconStore? = null,
) {
  data class Snapshot(val bitmap: Bitmap, val source: String)
  data class Result(val snapshot: Snapshot?, val cache: String)
  private data class Key(
    val component: IconPackComponent,
    val uid: Int,
    val apk: String?,
    val icon: Int,
    val theme: Int,
    val dark: Boolean,
    val locale: Locale,
    val palette: Long,
    val timeZone: String,
    val density: Int,
    val configurationRevision: Long,
  )

  private val store: ProcessThemeIconStore = sharedStore ?: ProcessThemeIconStore(File("/data/system/theme/icons"))
  private val lock = Any()
  private val weatherLock = Any()
  private val snapshots = SplashSnapshotCache<Key, Snapshot>()
  private val weatherTemperature = WeatherIconTemperature()
  private var lastKnownStamp: ThemeFileStamp? = null
  @Volatile private var warned = false
  private var closed = false
  private var callbackContext: Context? = null
  private val trimRequested = AtomicBoolean()
  private val epochListener: () -> Unit = { maintenance() }
  private val lowMemoryListener: () -> Unit = {
    trimRequested.set(true)
    maintenance()
  }
  private val callbacks = object : ComponentCallbacks {
    override fun onConfigurationChanged(newConfig: Configuration) {
      store.bumpEpoch(notifyListeners = false)
      maintenance()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
      trimRequested.set(true)
      maintenance()
    }
  }
  private val nightModeHandler = Handler(Looper.getMainLooper())
  private val nightModeObserver = object : ContentObserver(nightModeHandler) {
    override fun onChange(selfChange: Boolean) {
      store.bumpEpoch(notifyListeners = false)
      maintenance()
    }
  }

  init {
    sharedStore?.addEpochListener(epochListener)
    sharedStore?.addLowMemoryListener(lowMemoryListener)
  }

  /** Called by existing owned initialization work, never by the SystemUI main thread. */
  fun prepare(context: Context?) {
    val trimmed: Boolean
    val active = synchronized(lock) {
      if (closed) return
      trimmed = trimRequested.getAndSet(false)
      if (trimmed) {
        snapshots.clear()
        if (sharedStore == null) store.archive.releaseIdle()
      }
      if (sharedStore?.hasObserverDriver == true) {
        unregisterFallbackObserversLocked()
      } else if (!trimmed && callbackContext == null && context != null) {
        safely {
          val application = context.applicationContext
          if (application != null) {
            application.registerComponentCallbacks(callbacks)
            try {
              // HyperOS can keep SystemUI's own configuration pinned across a global toggle.
              application.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor("ui_night_mode"), false, nightModeObserver,
              )
              application.contentResolver.registerContentObserver(
                Settings.System.getUriFor(NativePaletteIcon.STATE_KEY), false, nightModeObserver,
              )
            } catch (failure: Exception) {
              try {
                application.contentResolver.unregisterContentObserver(nightModeObserver)
              } catch (_: Exception) {
              }
              application.unregisterComponentCallbacks(callbacks)
              throw failure
            }
            callbackContext = application
          }
        }
      }
      true
    }
    if (!active || trimmed) return
    // Warm shared archive and cached night-mode outside SplashIconArtwork.lock.
    safely {
      val acquired = traced("KeiHomeSplash/archive") {
        store.archive.acquire(SystemClock.uptimeMillis())
      }
      if (acquired is ProcessThemeArchive.AcquireResult.Acquired) {
        acquired.lease.close()
      } else if (acquired is ProcessThemeArchive.AcquireResult.Unavailable && acquired.failure != null) {
        throw acquired.failure
      }
      synchronized(lock) {
        if (lastKnownStamp != acquired.stamp) {
          snapshots.clear()
          lastKnownStamp = acquired.stamp
        }
      }
      if (context != null) {
        traced("KeiHomeSplash/night-mode") {
          store.readNightMode(context, store.revision.get())
        }
      }
    }
  }

  private fun unregisterFallbackObserversLocked() {
    val ctx = callbackContext ?: return
    callbackContext = null
    var firstFailure: Throwable? = null
    try {
      ctx.contentResolver.unregisterContentObserver(nightModeObserver)
    } catch (failure: Throwable) {
      firstFailure = failure
    }
    try {
      ctx.unregisterComponentCallbacks(callbacks)
    } catch (failure: Throwable) {
      if (firstFailure == null) firstFailure = failure
    }
    nightModeHandler.removeCallbacksAndMessages(null)
    if (firstFailure != null) throw firstFailure
  }

  fun clear() = synchronized(lock) {
    unregisterFallbackObserversLocked()
    weatherTemperature.clear()
    snapshots.clear()
    lastKnownStamp = null
    warned = false
    if (sharedStore == null) store.archive.releaseIdle()
  }

  fun close() {
    sharedStore?.removeEpochListener(epochListener)
    sharedStore?.removeLowMemoryListener(lowMemoryListener)
    synchronized(lock) {
      closed = true
      unregisterFallbackObserversLocked()
      snapshots.clear()
      lastKnownStamp = null
      warned = false
    }
    if (sharedStore == null) store.close()
  }

  /** A supplied palette is the launch's existing sample, including an inactive value of zero. */
  fun load(context: Context, activity: ActivityInfo, paletteOverride: Long? = null): Result =
    traced("KeiHomeSplash/lookup") {
      if (Looper.myLooper() == Looper.getMainLooper()) return@traced Result(null, "main-thread")
      if (synchronized(lock) { closed }) return@traced Result(null, "closed")
      safely {
        val now = SystemClock.elapsedRealtime()
        val acquired = traced("KeiHomeSplash/archive") { store.archive.acquire(SystemClock.uptimeMillis()) }
        val lease = when (acquired) {
          is ProcessThemeArchive.AcquireResult.Acquired -> acquired.lease
          is ProcessThemeArchive.AcquireResult.Missing -> null
          is ProcessThemeArchive.AcquireResult.Unavailable -> {
            acquired.failure?.let { throw it }
            return@safely Result(null, "unavailable")
          }
        }
        try {
          val acquiredStamp = acquired.stamp
          val revision = store.revision.get()
          val config = context.resources.configuration
          val mode = traced("KeiHomeSplash/night-mode") { store.readNightMode(context, revision) }
          val dark = ThemeAppearanceResolver.resolveDarkMode(
            context = context,
            deliveredConfig = config,
            preferHostResources = true,
            nightModeOverride = mode,
            useNightModeOverride = true,
          )
          val component = IconPackComponent(activity.packageName, activity.name)
          val palette = paletteOverride
            ?: Settings.System.getLong(context.contentResolver, NativePaletteIcon.STATE_KEY, 0L)
          val locale = ThemeAppearanceResolver.resolveLocale(
            context = context,
            deliveredConfig = config,
            preferHostResources = true,
          )
          val key = Key(
            component, activity.applicationInfo.uid, activity.applicationInfo.sourceDir,
            activity.iconResource, activity.themeResource, dark, locale, palette, TimeZone.getDefault().id,
            config.densityDpi, revision,
          )
          val wallTime = System.currentTimeMillis()
          val minute = wallTime / 60_000

          synchronized(lock) {
            if (closed) return@safely Result(null, "closed")
            if (acquiredStamp != lastKnownStamp) {
              snapshots.clear()
              lastKnownStamp = acquiredStamp
            }
            snapshots.get(key, now, minute)?.let { return@safely Result(it.value, "hit") }
          }

          // Render outside SplashIconArtwork.lock while keeping the shared archive lease alive.
          var dynamic = DynamicIconKind.NONE
          var weatherTempMissing = false
          val zip = lease?.zip
          val snapshot = traced("KeiHomeSplash/render") {
            if (zip == null) {
              if (palette ushr 48 == 1L) {
                OriginalAppIcons.renderLaunchTintedMonochrome(
                  context, activity, SurfaceIconSnapshotRenderer.SIZE, dark, palette,
                  mask = OriginalIconShape.mask,
                )?.let { return@traced Snapshot(it, "original-monet") }
              }
              return@traced stockSnapshot(context, activity, dark)
            }

            val resolvedMask = SurfaceIconSnapshotRenderer.resolveMask(zip)
            val effectiveMask = resolvedMask ?: OriginalIconShape.mask
            val original by lazy(LazyThreadSafetyMode.NONE) {
              OriginalAppIcons.renderLaunchIcon(
                context, activity, SurfaceIconSnapshotRenderer.SIZE, dark,
                mask = OriginalIconShape.mask,
              )?.let { Snapshot(it, "original-apk") }
            }
            var preserved = false
            val themed = SurfaceIconSnapshotRenderer.render(
              zip,
              nativeLauncherActivityName(component) ?: activity.packageName,
              dark, locale, wallTime, palette, packageName = activity.packageName,
              resolvedMask = resolvedMask,
              weatherTemperature = { global ->
                synchronized(weatherLock) { weatherTemperature.read(context, global) }.also {
                  if (it == null) weatherTempMissing = true
                }
              },
              onDynamicKind = { dynamic = it },
              originalIcon = {
                preserved = true
                original?.bitmap
              },
            )
            when {
              preserved -> original
              themed != null -> Snapshot(themed, "applied-theme")
              else -> renderLaunchFallback(context, activity, dark, palette, effectiveMask)
            }
          }

          // The archive or resource configuration can change during decoding.
          val themeChanged = store.archive.currentStamp() != acquiredStamp
          val configChanged = key.configurationRevision != store.revision.get()
          synchronized(lock) {
            if (closed || themeChanged || configChanged) {
              snapshot?.bitmap?.recycle()
              if (themeChanged && lastKnownStamp == acquiredStamp) {
                snapshots.clear()
                lastKnownStamp = null
              }
              val reason = when {
                closed -> "closed"
                themeChanged -> "theme-changed"
                else -> "configuration-changed"
              }
              Result(null, reason)
            } else {
              snapshots.put(
                key, snapshot, snapshot?.bitmap?.allocationByteCount ?: 0,
                when {
                  snapshot == null -> now + 30_000
                  dynamic == DynamicIconKind.WEATHER ->
                    now + if (weatherTempMissing) WEATHER_RETRY_MS else WEATHER_TTL_MS
                  else -> Long.MAX_VALUE
                },
                dynamic.minuteKey(minute),
                dynamic.dayKey(wallTime),
              )
              Result(snapshot, "render")
            }
          }
        } finally {
          lease?.close()
        }
      } ?: Result(null, "unavailable")
    }

  private fun renderLaunchFallback(
    context: Context,
    activity: ActivityInfo,
    dark: Boolean,
    palette: Long,
    mask: os.kei.hyper.home.iconpack.NativeAdaptiveIconMask,
  ): Snapshot? {
    if (palette ushr 48 == 1L) {
      OriginalAppIcons.renderLaunchTintedMonochrome(
        context, activity, SurfaceIconSnapshotRenderer.SIZE, dark, palette, mask = mask,
      )?.let { return Snapshot(it, "original-monet") }
    }
    return OriginalAppIcons.renderLaunchIcon(
      context, activity, SurfaceIconSnapshotRenderer.SIZE, dark, mask = mask,
    )?.let { Snapshot(it, "original-apk") }
  }

  private fun stockSnapshot(context: Context, activity: ActivityInfo, dark: Boolean): Snapshot? {
    val size = SurfaceIconSnapshotRenderer.SIZE
    val stockContext = synchronized(lock) { callbackContext } ?: context
    val native = SplashStockIcons.load(stockContext, activity)
    if (native is Animatable) return null
    if (native != null) {
      return Snapshot(OriginalAppIcons.rasterizeLaunchIcon(native, size, OriginalIconShape.mask), "stock-hyperos")
    }
    return OriginalAppIcons.renderLaunchIcon(context, activity, size, dark, OriginalIconShape.mask)
      ?.let { Snapshot(it, "stock-apk") }
  }

  private inline fun <T> safely(block: () -> T): T? = try {
    block()
  } catch (failure: Exception) {
    if (!warned) {
      warned = true
      Log.w("KeiHomeSplashIcon", "Icon preparation failed; starting window retained", failure)
    }
    null
  }

  companion object {
    fun completedDrawable(context: Context, bitmap: Bitmap) =
      BitmapDrawable(context.resources, bitmap).apply {
        gravity = android.view.Gravity.FILL
        isFilterBitmap = true
      }

    fun drawable(context: Context, bitmap: Bitmap): Drawable {
      val extra = AdaptiveIconDrawable.getExtraInsetFraction()
      // The archive contains a complete icon, not an adaptive foreground layer.
      // Cancel AdaptiveIconDrawable's expanded layer bounds to preserve its full artwork.
      val inset = extra / (1f + 2f * extra)
      return AdaptiveIconDrawable(
        ColorDrawable(Color.TRANSPARENT),
        InsetDrawable(BitmapDrawable(context.resources, bitmap), inset),
      )
    }

    private inline fun <T> traced(name: String, block: () -> T): T {
      val enabled = Trace.isEnabled()
      if (enabled) Trace.beginSection(name)
      return try {
        block()
      } finally {
        if (enabled) Trace.endSection()
      }
    }
  }
}
