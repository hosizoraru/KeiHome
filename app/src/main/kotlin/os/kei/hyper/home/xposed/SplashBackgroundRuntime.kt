package os.kei.hyper.home.xposed

import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.util.Log
import android.util.Pair
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import os.kei.hyper.home.data.SplashDarkStyle

/** Runs inside the existing Shell splash worker; never changes app windows or task snapshots. */
internal class SplashBackgroundRuntime(
  private val xposed: XposedInterface,
  private val loader: ClassLoader,
  private val lifecycle: ThemeCompatibilityLifecycle,
  private val enabled: AtomicBoolean,
  private val replace: (Method, String, XposedInterface.Hooker) -> Unit,
  private val reportFailure: (String, Throwable) -> Unit,
  private val style: AtomicReference<SplashDarkStyle> = AtomicReference(SplashDarkStyle.DEFAULT),
) {
  private data class Request(
    val context: Context,
    val protectedSurface: Boolean,
    var attributes: Any? = null,
    var backgroundProtected: Boolean? = null,
    var darkMode: Boolean? = null,
  )
  private val request = ThreadLocal<Request>()
  private val cacheLookupDepth = ThreadLocal<Int>()
  private val lastLoggedStyle = AtomicReference<SplashDarkStyle?>(null)

  fun install() {
    val drawer = Class.forName(DRAWER, false, loader)
    val info = Class.forName("android.window.StartingWindowInfo", false, loader)
    val attrs = Class.forName("$DRAWER\$SplashScreenWindowAttrs", false, loader)
    val activity = android.content.pm.ActivityInfo::class.java
    val make = drawer.getDeclaredMethod("makeSplashScreenContentView", Context::class.java,
      info, Int::class.javaPrimitiveType, java.util.function.Consumer::class.java)
    val background = drawer.getDeclaredMethod("getBGColorFromCache", activity,
      java.util.function.IntSupplier::class.java)
    val estimate = drawer.getDeclaredMethod("estimateTaskBackgroundColor", Context::class.java)
    val readAttrs = drawer.getDeclaredMethod("getWindowAttrs", Context::class.java, attrs)
    val windowResource = attrs.getDeclaredField("mWindowBgResId").apply { isAccessible = true }
    val splashColor = attrs.getDeclaredField("mWindowBgColor").apply { isAccessible = true }
    val snapshot = info.getDeclaredField("mQSFileDescriptor").apply { isAccessible = true }
    val helper = Class.forName("android.app.TaskSnapshotHelperImpl", false, loader)
    val modify = helper.getDeclaredMethod("modifySplashIfNeeded", Int::class.javaPrimitiveType,
      Context::class.java, info, Int::class.javaPrimitiveType,
      android.graphics.drawable.Drawable::class.java, activity)
    check(make.returnType.name == "android.window.SplashScreenView" &&
      background.returnType == Int::class.javaPrimitiveType &&
      estimate.returnType == Int::class.javaPrimitiveType &&
      readAttrs.returnType == Void.TYPE && modify.returnType == Pair::class.java)
    fun protected(current: Request): Boolean {
      if (current.protectedSurface) return true
      val values = current.attributes ?: return true
      current.backgroundProtected?.let { return it }
      val declaredColor = splashColor.getInt(values)
      val resource = windowResource.getInt(values)
      val protected = (declaredColor != 0 && !SplashBackgroundPolicy.isNeutral(declaredColor)) ||
        (resource != 0 &&
          SplashBackgroundDrawable.backgroundColor(current.context.getDrawable(resource)) == null)
      current.backgroundProtected = protected
      return protected
    }
    val requestGuard = guard("request")
    replace(make, "$PREFIX.request", XposedInterface.Hooker { chain ->
      if (!enabled.get() || !lifecycle.enter()) chain.proceed() else {
        val previous = request.get()
        try {
          val current = requestGuard.run<Request?>(null) {
            Request(chain.getArg(0) as Context,
              (chain.getArg(2) as Int) == 4 || snapshot.get(chain.getArg(1)) != null)
          }
          if (current == null) request.remove() else request.set(current)
          chain.proceed()
        } finally {
          if (previous == null) request.remove() else request.set(previous)
          lifecycle.leave()
        }
      }
    })
    val attrsGuard = guard("attributes")
    replace(readAttrs, "$PREFIX.attributes", XposedInterface.Hooker { chain ->
      val current = request.get()
      if (current == null || !enabled.get() || !lifecycle.enter()) chain.proceed() else try {
        val original = chain.proceed()
        attrsGuard.run(Unit) {
          current.attributes = chain.getArg(1)
          current.backgroundProtected = null
        }
        original
      } finally { lifecycle.leave() }
    })
    val estimateGuard = guard("estimate")
    replace(estimate, "$PREFIX.estimate", XposedInterface.Hooker { chain ->
      if (!enabled.get() || !lifecycle.enter()) chain.proceed() else {
        val previous = request.get()
        try {
          val current = Request(chain.getArg(0) as Context, false)
          request.set(current)
          val original = chain.proceed()
          // When invoked inside getBGColorFromCache, keep SystemUI's color cache unadapted so
          // style changes, dark-mode toggles, or disabling this option apply on the next launch.
          if ((cacheLookupDepth.get() ?: 0) > 0) original else estimateGuard.run(original) {
            if (original is Int && !protected(current)) adapt(current, original)
            else original
          }
        } finally {
          if (previous == null) request.remove() else request.set(previous)
          lifecycle.leave()
        }
      }
    })
    val colorGuard = guard("color")
    replace(background, "$PREFIX.color", XposedInterface.Hooker { chain ->
      if (!lifecycle.enter()) chain.proceed() else {
        val depth = (cacheLookupDepth.get() ?: 0) + 1
        cacheLookupDepth.set(depth)
        try {
          val original = chain.proceed()
          if (!enabled.get()) original else colorGuard.run(original) {
            val current = request.get() ?: return@run original
            if (original !is Int || protected(current)) original
            else adapt(current, original)
          }
        } finally {
          if (depth <= 1) cacheLookupDepth.remove() else cacheLookupDepth.set(depth - 1)
          lifecycle.leave()
        }
      }
    })
    replace(modify, "$PREFIX.overlay", nativeResult { result ->
      val current = request.get() ?: return@nativeResult result
      if (result !is Pair<*, *> || protected(current)) return@nativeResult result
      // HyperOS type 6 overlays windowBackground on the modern splash color.
      // Clone only a plain backing layer; preserve the artwork above it.
      val drawable = result.second as? android.graphics.drawable.Drawable ?: return@nativeResult result
      val night = isDarkMode(current)
      val adapted = SplashBackgroundDrawable.adapt(drawable, night, style.get())
      if (adapted === drawable) result else Pair(result.first, adapted)
    })
    xposed.deoptimize(make)
    xposed.deoptimize(estimate)
    xposed.log(
      Log.INFO,
      TAG,
      "Native Shell splash background profile ready; enabled=${enabled.get()} style=${style.get().storageValue}",
    )
  }

  private fun nativeResult(action: (Any?) -> Any?): XposedInterface.Hooker {
    val guard = guard("color")
    return XposedInterface.Hooker { chain ->
      if (!lifecycle.enter()) chain.proceed() else try {
        val original = chain.proceed()
        if (!enabled.get()) original else guard.run(original) { action(original) }
      } finally { lifecycle.leave() }
    }
  }

  private fun guard(feature: String) = SystemUiHookGuard { failure ->
    reportFailure("splash $feature", failure)
  }

  private fun adapt(current: Request, color: Int): Int {
    val night = isDarkMode(current)
    val activeStyle = style.get()
    val adapted = SplashBackgroundPolicy.adapt(color, night, style = activeStyle)
    if (adapted != color && lastLoggedStyle.getAndSet(activeStyle) != activeStyle) {
      Log.i(TAG,
        "Adapted neutral splash ${current.context.packageName} (${activeStyle.storageValue}): ${color.toUInt().toString(16)} -> ${adapted.toUInt().toString(16)}")
    }
    return adapted
  }

  private fun isDarkMode(current: Request): Boolean {
    current.darkMode?.let { return it }
    val context = current.context
    val dark = when ((context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.nightMode) {
      UiModeManager.MODE_NIGHT_YES -> true
      UiModeManager.MODE_NIGHT_NO -> false
      else -> {
        val global = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        (if (global == Configuration.UI_MODE_NIGHT_UNDEFINED)
          context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        else global) == Configuration.UI_MODE_NIGHT_YES
      }
    }
    current.darkMode = dark
    return dark
  }

  companion object {
    private const val DRAWER = "com.android.wm.shell.startingsurface.SplashscreenContentDrawer"
    private const val PREFIX = "keihome.systemui.splash"
    private const val TAG = "KeiHomeSplash"
  }
}
