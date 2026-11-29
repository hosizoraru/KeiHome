package os.kei.hyper.home.xposed

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import os.kei.hyper.home.data.WallpaperDimmingPreferences

/**
 * Owns Keyguard depth-subject dimming hooks and lifecycle admission inside SystemUI,
 * ensuring bind callbacks are gated by [ThemeCompatibilityLifecycle] against retirement races.
 */
internal class SystemUiKeyguardDepthFeature(
  private val xposed: XposedInterface,
  private val classLoader: ClassLoader,
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val replace: (Method, String, XposedInterface.Hooker) -> Unit,
  private val optionalGuard: (String) -> SystemUiHookGuard,
  private val hostContext: () -> Context?,
) {
  @Volatile var runtime: KeyguardDepthDimming? = null
    private set

  fun initialize(hostInitialization: SystemUiInitialization) {
    hostInitialization.run("keyguard depth dimming") {
      val context = hostContext() ?: Class.forName("android.app.ActivityThread")
        .getDeclaredMethod("currentApplication").invoke(null) as? Application ?: return@run false
      val controller = Class.forName("com.android.keyguard.panel.KeyguardPanelViewController", false, classLoader)
      val bindView = controller.declaredMethods.single {
        it.name == "onKeyguardViewBind" && it.parameterCount == 1 &&
          View::class.java.isAssignableFrom(it.parameterTypes[0])
      }
      val guard = optionalGuard("keyguard depth dimming")
      replace(bindView, "keihome.systemui.keyguard-depth-dimming", XposedInterface.Hooker { chain ->
        if (!lifecycle.enter()) return@Hooker chain.proceed()
        try {
          val result = chain.proceed()
          guard.run(Unit) { runtime?.bind(chain.getArg(0) as View) }
          result
        } finally { lifecycle.leave() }
      })
      // The template's coroutine can bind its subject after the initial keyguard view bind.
      val imageGuard = optionalGuard("keyguard depth image")
      imageGuard.run(Unit) {
        val template = Class.forName("com.android.keyguard.tinyPanel.templates.BaseTinyTemplateView", false, classLoader)
        val setImage = template.getDeclaredMethod("setImageIfImageView", View::class.java, Bitmap::class.java)
        replace(setImage, "keihome.systemui.keyguard-depth-image", XposedInterface.Hooker { chain ->
          if (!lifecycle.enter()) return@Hooker chain.proceed()
          try {
            val result = chain.proceed()
            imageGuard.run(Unit) { (chain.getArg(0) as? View)?.let { runtime?.bindSubject(it) } }
            result
          } finally { lifecycle.leave() }
        })
      }
      val dimming = KeyguardDepthDimming(context, xposed.getRemotePreferences(WallpaperDimmingPreferences.GROUP), guard)
      try {
        dimming.start()
      } catch (failure: Throwable) {
        try { dimming.close() } catch (_: Throwable) {}
        throw failure
      }
      runtime = dimming
      true
    }
  }

  fun clearReference() {
    runtime = null
  }
}
