package os.kei.hyper.home.xposed

import android.content.Context
import android.content.SharedPreferences
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import os.kei.hyper.home.data.SplashAppearancePreferences
import os.kei.hyper.home.data.SplashDarkStyle

/** Owns SystemUI starting-window background and icon fallback preferences, hooks, and artwork prep. */
internal class SystemUiSplashFeature(
  private val xposed: XposedInterface,
  private val classLoader: ClassLoader,
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val replace: (Method, String, XposedInterface.Hooker) -> Unit,
  private val reportOptionalFailure: (String, Throwable) -> Unit,
  private val optionalGuard: (String) -> SystemUiHookGuard,
  private val initializationWork: CoalescingInitializationWork,
  private val themeIconStore: ProcessThemeIconStore,
  private val hostContext: () -> Context?,
) {
  private val splashArtworkKey = Any()
  private val splashEnabled = AtomicBoolean(SplashAppearancePreferences.DEFAULT)
  private val splashDarkStyle = AtomicReference(SplashAppearancePreferences.STYLE_DEFAULT)
  private val splashIconsEnabled = AtomicBoolean(SplashAppearancePreferences.ICON_DEFAULT)
  private val splashPreferenceGuard = optionalGuard("splash preference")
  @Volatile private var splashPreferences: SharedPreferences? = null
  @Volatile private var splashIconRuntime: SplashIconFallbackRuntime? = null

  private val splashPreferenceListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, key ->
    if (key == null || key == SplashAppearancePreferences.ICON_KEY) {
      if (lifecycle.enter()) try {
        splashIconsEnabled.set(splashPreferenceGuard.run(false) {
          prefs.getBoolean(SplashAppearancePreferences.ICON_KEY, SplashAppearancePreferences.ICON_DEFAULT)
        })
        scheduleArtwork()
      } finally { lifecycle.leave() }
    }
    if (key == null || key == SplashAppearancePreferences.KEY) {
      if (lifecycle.enter()) try {
        splashEnabled.set(splashPreferenceGuard.run(false) {
          prefs.getBoolean(SplashAppearancePreferences.KEY, SplashAppearancePreferences.DEFAULT)
        })
      } finally { lifecycle.leave() }
    }
    if (key == null || key == SplashAppearancePreferences.STYLE_KEY) {
      if (lifecycle.enter()) try {
        splashDarkStyle.set(splashPreferenceGuard.run(SplashAppearancePreferences.STYLE_DEFAULT) {
          SplashDarkStyle.fromStorage(
            prefs.getString(SplashAppearancePreferences.STYLE_KEY, SplashAppearancePreferences.STYLE_DEFAULT.storageValue),
          )
        })
      } finally { lifecycle.leave() }
    }
  }

  fun initialize(hostInitialization: SystemUiInitialization) {
    val splashReady = hostInitialization.run("splash preferences") {
      val prefs = splashPreferences ?: xposed.getRemotePreferences(SplashAppearancePreferences.GROUP)
        .also { splashPreferences = it }
      prefs.registerOnSharedPreferenceChangeListener(splashPreferenceListener)
      splashEnabled.set(prefs.getBoolean(SplashAppearancePreferences.KEY, SplashAppearancePreferences.DEFAULT))
      splashDarkStyle.set(
        SplashDarkStyle.fromStorage(
          prefs.getString(SplashAppearancePreferences.STYLE_KEY, SplashAppearancePreferences.STYLE_DEFAULT.storageValue),
        ),
      )
      splashIconsEnabled.set(
        prefs.getBoolean(SplashAppearancePreferences.ICON_KEY, SplashAppearancePreferences.ICON_DEFAULT),
      )
      true
    }
    if (splashReady) hostInitialization.run("splash hooks") {
      SplashBackgroundRuntime(
        xposed, classLoader, lifecycle, splashEnabled, replace, reportOptionalFailure, splashDarkStyle,
      ).install()
      true
    }
    if (splashReady) hostInitialization.run("splash icon hooks") {
      splashIconRuntime?.close()
      SplashIconFallbackRuntime(
        xposed, classLoader, lifecycle, splashIconsEnabled, replace,
        reportOptionalFailure, ::scheduleArtwork, hostContext = hostContext,
        sharedStore = themeIconStore,
      ).also {
        splashIconRuntime = it
        it.install()
      }
      true
    }
    if (splashReady) scheduleArtwork()
  }

  fun scheduleArtwork() {
    val runtime = splashIconRuntime ?: return
    initializationWork.submit(splashArtworkKey) {
      if (splashIconsEnabled.get()) runtime.prepareArtwork(hostContext()) else runtime.clearArtwork()
    }
  }

  fun unregisterPreferences() {
    splashPreferences?.unregisterOnSharedPreferenceChangeListener(splashPreferenceListener)
  }

  fun reregisterPreferences() {
    splashPreferences?.registerOnSharedPreferenceChangeListener(splashPreferenceListener)
  }

  fun closeIconRuntime() {
    splashIconRuntime?.close()
    splashIconRuntime = null
  }

  fun clearPreferences() {
    splashPreferences = null
  }

  fun resyncPreferences() {
    splashPreferences?.let { splashPreferenceListener.onSharedPreferenceChanged(it, null) }
  }
}
