package os.kei.hyper.home.xposed

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.content.res.Resources
import android.database.ContentObserver
import android.net.Uri
import android.os.FileObserver
import android.os.Handler
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import android.util.Log
import java.io.File
import os.kei.hyper.home.iconpack.NativePaletteIcon

/**
 * Tracks acquired system observers with idempotent, retryable teardown:
 * a partial registration only releases what succeeded, and a transient unregister failure
 * keeps that single slot armed for the next retirement retry.
 */
internal class SurfaceObserverRegistry(
  private val logFailure: (stage: String, failure: Exception) -> Unit,
) {
  private class Slot(val stage: String, val unregister: () -> Unit)

  private val slots = mutableListOf<Slot>()

  val activeCount: Int get() = slots.size

  fun register(stage: String, isActive: () -> Boolean, acquire: () -> (() -> Unit)?) {
    if (!isActive()) return
    try {
      acquire()?.let { release -> slots += Slot(stage, release) }
    } catch (failure: Exception) {
      logFailure(stage, failure)
    }
  }

  fun unregisterAll(onStage: (String) -> Unit): Boolean {
    var complete = true
    val iterator = slots.iterator()
    while (iterator.hasNext()) {
      val slot = iterator.next()
      try {
        onStage(slot.stage)
        slot.unregister()
        iterator.remove()
      } catch (failure: Exception) {
        complete = false
        logFailure(slot.stage, failure)
      }
    }
    return complete
  }
}

/**
 * Owns the appearance, palette and dynamic icon observers for
 * [CrossSurfaceIconCache], keeping registration and retryable cleanup strictly on the worker.
 */
internal class SurfaceAppearanceObserver(
  private val context: Context,
  private val themeFile: File,
  private val watchThemeArchive: Boolean,
  private val refreshOnMinute: Boolean,
  private val systemPaletteEvents: Boolean,
  private val sharedStore: ProcessThemeIconStore?,
  private val isActive: () -> Boolean,
  private val onAppearanceChanged: () -> Unit,
  private val onPaletteChanged: () -> Unit,
  private val onTimeTick: () -> Unit,
  private val onScreenOn: () -> Unit,
  private val onLowMemory: () -> Unit,
) {
  private val configLock = Any()
  private var configurationKey = configurationKey(context.resources.configuration)
  private var appearanceConfiguration = Configuration(context.resources.configuration)
  private var hasAuthoritativeDelivery = false

  private fun registry() = SurfaceObserverRegistry { stage, failure ->
    Log.w(TAG, "Appearance observer step '$stage' failed; fallback retained", failure)
  }

  private val registry = registry()
  private val tickRegistry = registry()
  private val screenOnRegistry = registry()
  private val power by lazy { context.getSystemService(PowerManager::class.java) }
  fun interactive() = allowIconTick(power?.isInteractive)

  private val screenOnReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (isActive() && intent.action == Intent.ACTION_SCREEN_ON) onScreenOn()
    }
  }

  fun setScreenOnEnabled(enabled: Boolean, handler: Handler) {
    if (!enabled) {
      screenOnRegistry.unregisterAll {}
    } else if (refreshOnMinute && screenOnRegistry.activeCount == 0) {
      screenOnRegistry.register("unregister screen-on receiver", isActive) {
        context.registerReceiver(screenOnReceiver, IntentFilter(Intent.ACTION_SCREEN_ON), null, handler,
          Context.RECEIVER_NOT_EXPORTED)
        return@register { context.unregisterReceiver(screenOnReceiver) }
      }
    }
  }

  private val timeTickReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (isActive() && intent.action == Intent.ACTION_TIME_TICK && interactive()) onTimeTick()
    }
  }

  fun setTimeTickEnabled(enabled: Boolean, handler: Handler) {
    if (!enabled) {
      tickRegistry.unregisterAll {}
    } else if (refreshOnMinute && tickRegistry.activeCount == 0) {
      tickRegistry.register("unregister minute tick receiver", isActive) {
        context.registerReceiver(timeTickReceiver, IntentFilter(Intent.ACTION_TIME_TICK), null, handler,
          Context.RECEIVER_NOT_EXPORTED)
        return@register { context.unregisterReceiver(timeTickReceiver) }
      }
    }
  }

  private val receiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (isActive()) {
        if (intent.action == CrossSurfaceIconEvents.PALETTE_CHANGED) onPaletteChanged()
        else {
          if (intent.action == Intent.ACTION_CONFIGURATION_CHANGED) {
            synchronized(configLock) {
              val live = this@SurfaceAppearanceObserver.context.resources.configuration
              val next = configurationKey(if (hasAuthoritativeDelivery) appearanceConfiguration else live)
              if (next == configurationKey) return
              configurationKey = next
              if (!hasAuthoritativeDelivery) appearanceConfiguration = Configuration(live)
            }
          }
          onAppearanceChanged()
        }
      }
    }
  }

  private val paletteReceiver = object : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
      if (isActive() && intent.action == CrossSurfaceIconEvents.PALETTE_CHANGED &&
        sentFromUid == Process.SYSTEM_UID) {
        onPaletteChanged()
      }
    }
  }

  private val configuration = object : ComponentCallbacks {
    override fun onConfigurationChanged(config: Configuration) {
      val changed = synchronized(configLock) {
        appearanceConfiguration = Configuration(config)
        val next = configurationKey(config)
        if (next == configurationKey) false else {
          configurationKey = next
          true
        }
      }
      if (changed) onAppearanceChanged()
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onLowMemory() {
      onLowMemory.invoke()
    }
  }

  /**
   * Records a host configuration delivered directly by SystemUI's `ConfigurationControllerImpl`
   * (which HyperOS does not forward to `ComponentCallbacks` under automatic night mode).
   */
  fun recordHostConfiguration(config: Configuration): Boolean = synchronized(configLock) {
    appearanceConfiguration = Configuration(config)
    hasAuthoritativeDelivery = true
    val next = configurationKey(config)
    if (next == configurationKey) false else {
      configurationKey = next
      true
    }
  }

  fun snapshotConfiguration(): Pair<Configuration, Boolean> = synchronized(configLock) {
    Configuration(appearanceConfiguration) to hasAuthoritativeDelivery
  }

  fun register(handler: Handler) {
    var componentRegistered = false
    var settingsRegistered = false

    registry.register("unregister component callbacks", isActive) {
      context.registerComponentCallbacks(configuration)
      componentRegistered = true
      return@register { context.unregisterComponentCallbacks(configuration) }
    }

    if (watchThemeArchive) {
      registry.register("stop theme archive observer", isActive) {
        // Watch the directory through the generation-shared FileObserver multiplexer so multiple
        // watchers on /data/system/theme in one process cannot clobber each other's inotify wfd.
        SharedDirectoryObserver.process.watch(
          requireNotNull(themeFile.parentFile),
          FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE,
        ) { _, path ->
          if (path == themeFile.name) onAppearanceChanged()
        }
      }
    }

    registry.register("unregister appearance settings observer", isActive) {
      val paletteUri = Settings.System.getUriFor(NativePaletteIcon.STATE_KEY)
      val nightUri = Settings.Secure.getUriFor("ui_night_mode")
      val observer = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
          if (!isActive()) return
          if (uri == nightUri) onAppearanceChanged() else onPaletteChanged()
        }

        override fun onChange(selfChange: Boolean) {
          if (isActive()) onPaletteChanged()
        }
      }
      context.contentResolver.registerContentObserver(paletteUri, false, observer)
      try {
        context.contentResolver.registerContentObserver(nightUri, false, observer)
      } catch (failure: Exception) {
        try { context.contentResolver.unregisterContentObserver(observer) } catch (_: Exception) {}
        throw failure
      }
      settingsRegistered = true
      return@register { context.contentResolver.unregisterContentObserver(observer) }
    }

    if (componentRegistered && settingsRegistered) {
      sharedStore?.attachObserverDriver()
    }

    registry.register("unregister receiver", isActive) {
      context.registerReceiver(receiver, IntentFilter().apply {
        addAction(Intent.ACTION_CONFIGURATION_CHANGED)
        addAction(Intent.ACTION_DATE_CHANGED)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
        addAction("com.miui.home.ACTION_HD_ICON_UPDATE")
        addAction(CrossSurfaceIconEvents.PALETTE_CHANGED)
        addAction("android.intent.action.THEME_CHANGED")
      }, null, handler, Context.RECEIVER_NOT_EXPORTED)
      return@register { context.unregisterReceiver(receiver) }
    }

    if (systemPaletteEvents) {
      registry.register("unregister system palette receiver", isActive) {
        context.registerReceiver(
          paletteReceiver,
          IntentFilter(CrossSurfaceIconEvents.PALETTE_CHANGED),
          "android.permission.INTERACT_ACROSS_USERS_FULL",
          handler,
          Context.RECEIVER_EXPORTED,
        )
        return@register { context.unregisterReceiver(paletteReceiver) }
      }
    }
  }

  fun unregisterAll(onStage: (String) -> Unit): Boolean {
    sharedStore?.detachObserverDriver()
    val tickReleased = tickRegistry.unregisterAll(onStage)
    val screenReleased = screenOnRegistry.unregisterAll(onStage)
    return registry.unregisterAll(onStage) && tickReleased && screenReleased
  }

  private companion object {
    const val TAG = "KeiHomeSurfaceIcons"
    private val assetsSeqField by lazy { reflectedField(Configuration::class.java, "assetsSeq") }
    private val extraConfigField by lazy { reflectedField(Configuration::class.java, "extraConfig") }
    private val themeChangedFields = java.util.concurrent.ConcurrentHashMap<Class<*>, java.util.Optional<java.lang.reflect.Field>>()

    fun configurationKey(config: Configuration) =
      fields(config) to fields(Resources.getSystem().configuration)

    private fun fields(config: Configuration) = IconConfigurationKey(
      config.uiMode and Configuration.UI_MODE_NIGHT_MASK, config.locales.toLanguageTags(),
      readField(config, assetsSeqField) as? Number,
      readThemeChanged(readField(config, extraConfigField)) as? Number,
    )

    private fun reflectedField(type: Class<*>, name: String): java.lang.reflect.Field? = try {
      type.getField(name).apply { isAccessible = true }
    } catch (_: Exception) { null }

    private fun readField(owner: Any?, field: java.lang.reflect.Field?): Any? = try {
      if (owner != null && field != null) field.get(owner) else null
    } catch (_: Exception) { null }

    private fun readThemeChanged(extra: Any?): Any? {
      if (extra == null) return null
      val cached = themeChangedFields.computeIfAbsent(extra.javaClass) {
        java.util.Optional.ofNullable(reflectedField(it, "themeChanged"))
      }
      return readField(extra, cached.orElse(null))
    }
  }
}

internal data class IconConfigurationKey(
  val nightMask: Int, val locales: String, val assetsSeq: Number?, val themeChanged: Number?,
)
