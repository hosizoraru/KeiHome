package os.kei.hyper.home.xposed

import android.app.Application
import android.content.Context
import android.graphics.RenderEffect
import android.view.View
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit
import os.kei.hyper.home.data.WallpaperDimmingPreferences

/**
 * Owns Keyguard depth-subject and AOD dimming hooks and lifecycle admission inside SystemUI:
 * - Required: `View.setRenderEffect` (lock-free fast path for non-tracked views) and
 *   `KeyguardPanelViewController.onKeyguardViewBind`.
 * - Optional: `KeyguardDepthInteractor.updateDeductedImageView`, `VideoDepthSurfaceHolder.updateRenderEffect`,
 *   and `BaseTinyTemplateView.{bindWallpaperAndDepth, onRecycled}` for video depth & rear subscreens.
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
      val interactorField = findFieldOrNull(controller, "keyguardDepthInteractor")
      val controllerRenderEffectField = findFieldOrNull(controller, "renderEffect")
      val depthInteractorClass = findClassOrNull("com.android.keyguard.depth.KeyguardDepthInteractor")
      val interactorDeductedField = depthInteractorClass?.let { findFieldOrNull(it, "deductedImageView") }
      val interactorVideoField = depthInteractorClass?.let { findFieldOrNull(it, "videoDepthSurfaceHolder") }

      val videoHolderClass = findClassOrNull("com.miui.keyguard.VideoDepthSurfaceHolder")
      val videoFgField = videoHolderClass?.let { findFieldOrNull(it, "foregroundTextureView") }
      val videoBgField = videoHolderClass?.let { findFieldOrNull(it, "backgroundTextureView") }
      val videoBlackEffectField = videoHolderClass?.let { findFieldOrNull(it, "blackStatusEffect") }
      val videoBlurEffectField = videoHolderClass?.let { findFieldOrNull(it, "dimBlurEffect") }

      val tinyTemplateClass = findClassOrNull("com.android.keyguard.tinyPanel.templates.BaseTinyTemplateView")
      val tinyWallpaperField = tinyTemplateClass?.let { findFieldOrNull(it, "mWallpaperLayer") }
      val tinyDepthField = tinyTemplateClass?.let { findFieldOrNull(it, "mDepthViewLayer") }

      val guard = optionalGuard("keyguard depth dimming")
      val setRenderEffect = View::class.java.getMethod("setRenderEffect", RenderEffect::class.java)
      replace(setRenderEffect, RENDER_EFFECT_HOOK_ID, XposedInterface.Hooker { chain ->
        val dimming = runtime ?: return@Hooker chain.proceed()
        val view = chain.thisObject as? View ?: return@Hooker chain.proceed()
        if (!dimming.isTrackedFast(view) || dimming.isApplyingRenderEffect()) {
          return@Hooker chain.proceed()
        }
        if (!lifecycle.enter()) return@Hooker chain.proceed()
        try {
          val oemEffect = chain.getArg(0) as? RenderEffect
          val composed = guard.run(oemEffect) {
            dimming.interceptSetRenderEffect(view, oemEffect)
          }
          if (composed === oemEffect) chain.proceed() else chain.proceed(arrayOf(composed))
        } finally {
          lifecycle.leave()
        }
      })

      replace(bindView, BIND_HOOK_ID, XposedInterface.Hooker { chain ->
        if (!lifecycle.enter()) return@Hooker chain.proceed()
        try {
          val result = chain.proceed()
          guard.run(Unit) {
            val dimming = runtime ?: return@run
            val controllerEffect = controllerRenderEffectField?.get(chain.thisObject) as? RenderEffect
            (chain.getArg(0) as? View)?.let { dimming.bindKeyguardRoot(it, controllerEffect) }
            val interactor = interactorField?.get(chain.thisObject)
            if (interactor != null) {
              registerFromInteractor(
                dimming, interactor, interactorDeductedField, interactorVideoField,
                videoFgField, videoBgField, videoBlackEffectField, videoBlurEffectField, controllerEffect,
              )
            }
          }
          result
        } finally {
          lifecycle.leave()
        }
      })

      val interactorGuard = optionalGuard("keyguard depth interactor")
      if (depthInteractorClass != null) {
        interactorGuard.run(Unit) {
          val updateDeducted = findMethodOrNull(depthInteractorClass, "updateDeductedImageView") ?: return@run
          replace(updateDeducted, INTERACTOR_HOOK_ID, XposedInterface.Hooker { chain ->
            if (!lifecycle.enter()) return@Hooker chain.proceed()
            try {
              val result = chain.proceed()
              interactorGuard.run(Unit) {
                val dimming = runtime ?: return@run
                val interactor = chain.thisObject ?: return@run
                registerFromInteractor(
                  dimming, interactor, interactorDeductedField, interactorVideoField,
                  videoFgField, videoBgField, videoBlackEffectField, videoBlurEffectField,
                )
              }
              result
            } finally {
              lifecycle.leave()
            }
          })
        }
      }

      val videoGuard = optionalGuard("keyguard video depth")
      if (videoHolderClass != null && (videoFgField != null || videoBgField != null)) {
        videoGuard.run(Unit) {
          val updateEffect = findMethodOrNull(videoHolderClass, "updateRenderEffect") ?: return@run
          replace(updateEffect, VIDEO_DEPTH_HOOK_ID, XposedInterface.Hooker { chain ->
            if (!lifecycle.enter()) return@Hooker chain.proceed()
            try {
              videoGuard.run(Unit) {
                val dimming = runtime ?: return@run
                val holder = chain.thisObject ?: return@run
                dimming.registerViews(
                  videoFgField?.get(holder) as? View,
                  videoBgField?.get(holder) as? View,
                )
              }
              chain.proceed()
            } finally {
              lifecycle.leave()
            }
          })
        }
      }

      val tinyGuard = optionalGuard("keyguard tiny panel depth")
      val tinyExtractor: ((View) -> Pair<View?, View?>?)? =
        if (tinyTemplateClass != null && (tinyWallpaperField != null || tinyDepthField != null)) {
          { view ->
            if (tinyTemplateClass.isInstance(view)) {
              (tinyWallpaperField?.get(view) as? View) to (tinyDepthField?.get(view) as? View)
            } else null
          }
        } else null
      if (tinyTemplateClass != null && (tinyWallpaperField != null || tinyDepthField != null)) {
        tinyGuard.run(Unit) {
          findMethodOrNull(tinyTemplateClass, "bindWallpaperAndDepth")?.let { bindTiny ->
            replace(bindTiny, TINY_BIND_HOOK_ID, XposedInterface.Hooker { chain ->
              if (!lifecycle.enter()) return@Hooker chain.proceed()
              try {
                val result = chain.proceed()
                tinyGuard.run(Unit) {
                  val dimming = runtime ?: return@run
                  val template = chain.thisObject ?: return@run
                  dimming.registerViews(
                    tinyWallpaperField?.get(template) as? View,
                    tinyDepthField?.get(template) as? View,
                  )
                }
                result
              } finally {
                lifecycle.leave()
              }
            })
          }
          findMethodOrNull(tinyTemplateClass, "onRecycled")?.let { recycleTiny ->
            replace(recycleTiny, TINY_RECYCLE_HOOK_ID, XposedInterface.Hooker { chain ->
              if (!lifecycle.enter()) return@Hooker chain.proceed()
              try {
                tinyGuard.run(Unit) {
                  val dimming = runtime ?: return@run
                  val template = chain.thisObject ?: return@run
                  dimming.unregisterViews(
                    tinyWallpaperField?.get(template) as? View,
                    tinyDepthField?.get(template) as? View,
                  )
                }
                chain.proceed()
              } finally {
                lifecycle.leave()
              }
            })
          }
        }
      }

      val dimming = KeyguardDepthDimming(
        context = context,
        preferences = xposed.getRemotePreferences(WallpaperDimmingPreferences.GROUP),
        guard = guard,
        tinyTemplateExtractor = tinyExtractor,
      )
      try {
        dimming.start()
      } catch (failure: Throwable) {
        try { dimming.closeBefore(System.nanoTime() + TimeUnit.SECONDS.toNanos(2)) } catch (_: Throwable) {}
        throw failure
      }
      runtime = dimming
      true
    }
  }

  fun clearReference() {
    runtime = null
  }

  private fun registerFromInteractor(
    dimming: KeyguardDepthDimming,
    interactor: Any,
    deductedField: Field?,
    videoHolderField: Field?,
    videoFgField: Field?,
    videoBgField: Field?,
    videoBlackEffectField: Field?,
    videoBlurEffectField: Field?,
    initialSubjectEffect: RenderEffect? = null,
  ) {
    (deductedField?.get(interactor) as? View)?.let { dimming.registerView(it, initialSubjectEffect) }
    val videoHolder = videoHolderField?.get(interactor) ?: return
    val videoEffect = composeVideoOemEffect(videoHolder, videoBlackEffectField, videoBlurEffectField)
    (videoFgField?.get(videoHolder) as? View)?.let { dimming.registerView(it, videoEffect) }
    (videoBgField?.get(videoHolder) as? View)?.let { dimming.registerView(it, videoEffect) }
  }

  private fun composeVideoOemEffect(
    holder: Any,
    blackField: Field?,
    blurField: Field?,
  ): RenderEffect? {
    val black = blackField?.get(holder) as? RenderEffect
    val blur = blurField?.get(holder) as? RenderEffect
    return when {
      black != null && blur != null -> RenderEffect.createChainEffect(black, blur)
      else -> black ?: blur
    }
  }

  private fun findClassOrNull(name: String): Class<*>? =
    runCatching { Class.forName(name, false, classLoader) }.getOrNull()

  private fun findFieldOrNull(type: Class<*>, name: String): Field? {
    var cursor: Class<*>? = type
    while (cursor != null) {
      try {
        return cursor.getDeclaredField(name).apply { isAccessible = true }
      } catch (_: NoSuchFieldException) {
        cursor = cursor.superclass
      }
    }
    return null
  }

  private fun findMethodOrNull(type: Class<*>, name: String, vararg params: Class<*>): Method? {
    var cursor: Class<*>? = type
    while (cursor != null) {
      try {
        return cursor.getDeclaredMethod(name, *params).apply { isAccessible = true }
      } catch (_: NoSuchMethodException) {
        cursor = cursor.superclass
      }
    }
    return null
  }

  private companion object {
    const val RENDER_EFFECT_HOOK_ID = "keihome.systemui.keyguard-depth-render-effect"
    const val BIND_HOOK_ID = "keihome.systemui.keyguard-depth-dimming"
    const val INTERACTOR_HOOK_ID = "keihome.systemui.keyguard-depth-interactor"
    const val VIDEO_DEPTH_HOOK_ID = "keihome.systemui.keyguard-video-depth"
    const val TINY_BIND_HOOK_ID = "keihome.systemui.keyguard-tiny-bind"
    const val TINY_RECYCLE_HOOK_ID = "keihome.systemui.keyguard-tiny-recycle"
  }
}
