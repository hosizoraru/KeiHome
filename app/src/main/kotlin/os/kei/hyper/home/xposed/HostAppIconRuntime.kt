package os.kei.hyper.home.xposed

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.ComponentInfo
import android.content.pm.PackageItemInfo
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.View
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Only the owner's URI scheme is unambiguous; cloned/work-profile requests stay native. */
internal fun sidebarIconPackage(uri: String?): String? {
  val name = uri?.takeIf { it.startsWith("pkg_icon://") }?.removePrefix("pkg_icon://")
    ?: return null
  return sidebarIconPackageName(name)
}

internal fun sidebarIconPackageName(name: String?): String? {
  if (name == null || name.length > 240) return null
  var start = true
  var dotted = false
  for (c in name) {
    if (c == '.') {
      if (start) return null
      start = true
      dotted = true
    } else {
      if (if (start) !c.isLetter() && c != '_' else !c.isLetterOrDigit() && c != '_') return null
      start = false
    }
  }
  return name.takeIf { dotted && !start }
}

internal class HostPublicIconArguments private constructor(
  val itemPosition: Int, val applicationPosition: Int?,
) {
  inline fun <T> withIdentity(
    read: (Int) -> Any?, use: (PackageItemInfo?, ApplicationInfo?) -> T,
  ): T {
    val first = read(itemPosition)
    val explicit = applicationPosition?.let(read)
    val item = first as? PackageItemInfo ?: explicit as? PackageItemInfo
    // ApplicationInfo is itself a PackageItemInfo: preserve the former first-match precedence.
    val info = first as? ApplicationInfo ?: explicit as? ApplicationInfo
      ?: (item as? ComponentInfo)?.applicationInfo
    return use(item, info)
  }

  companion object {
    fun resolve(method: Method): HostPublicIconArguments? = when {
      method.parameterTypes.contentEquals(arrayOf(PackageItemInfo::class.java, ApplicationInfo::class.java)) ->
        HostPublicIconArguments(0, 1)
      method.parameterTypes.contentEquals(arrayOf(android.content.Context::class.java,
        PackageItemInfo::class.java, android.content.pm.PackageManager::class.java)) ->
        HostPublicIconArguments(1, null)
      else -> null
    }
  }
}

/** Native views/animations remain owned by Sidebar; only their completed image is replaced. */
internal class HostAppIconRuntime(
  private val xposed: XposedInterface,
  val classLoader: ClassLoader,
  private val packageName: String,
) : ReloadableRuntime {
  override val exportedHostLoader: ClassLoader
    get() = classLoader
  private val lifecycle = ThemeCompatibilityLifecycle()
  private val hooks = HostHookRegistry(xposed, "keihome.host.appicons")
  private val requesting = ThreadLocal<ImageView>()
  private val started = AtomicBoolean()
  private val views = WeakHashMap<ImageView, SidebarIconPresentation>()
  private val currentUser = Process.myUid() / 100000
  private val identities = AppIconIdentityRegistry()
  @Volatile private var cache: CrossSurfaceIconCache? = null
  @Volatile private var stopped = false
  @Volatile private var worker: Thread? = null
  private val replayGate = MainThreadReplayGate(onReplay = {
    if (!lifecycle.enter()) return@MainThreadReplayGate
    try {
      if (!stopped) views.entries.toList().forEach { (view, bound) ->
        if (view.isShown && view.windowVisibility == View.VISIBLE) apply(view, bound)
      }
    } finally { lifecycle.leave() }
  })

  fun install(oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    hooks.adopt(oldHooks)
    replace(Application::class.java.getDeclaredMethod("onCreate"), "application") { chain ->
      if (!lifecycle.enter()) return@replace chain.proceed()
      try {
        val result = chain.proceed()
        start(chain.thisObject as Application)
        result
      } finally { lifecycle.leave() }
    }
    val application = Class.forName("android.app.ActivityThread")
      .getDeclaredMethod("currentApplication").invoke(null) as? Application
    if (application != null) start(application)
  }

  private fun start(application: Application) {
    if (!started.compareAndSet(false, true)) return
    val task = Thread({
      if (!lifecycle.enter()) return@Thread
      try {
        if (stopped) return@Thread
        val profile = if (packageName.substringBefore(':') == SIDEBAR_PACKAGE) runCatching {
          HyperOsSidebarProfile.resolve(application, classLoader)
        }.onFailure {
          xposed.log(Log.WARN, TAG, "Sidebar-specific path unavailable; public icon path retained", it)
        }.getOrNull() else null
        if (stopped) return@Thread
        val icons = CrossSurfaceIconCache(
          application, maxEntries = 48, systemPaletteEvents = true, eagerReload = false, refreshOnMinute = true,
          watchThemeArchive = true,
          beforeAppearanceReload = {
            replayGate.post {
              val _ = runCatching { SystemUiNativeIconCaches.refreshSystemThemeResources() }
              queueReplay()
            }
          },
          onReady = ::queueReplay,
        )
        cache = icons
        icons.start()
        installPublicIconMethods(application)
        profile?.grid?.let { grid ->
          replace(grid.bind, "grid.bind") { chain ->
            if (Looper.myLooper() != Looper.getMainLooper() ||
              !lifecycle.enter()) return@replace chain.proceed()
            try {
              val view = chain.thisObject?.let(grid::imageView)
              val identity = chain.getArg(0)?.let(grid::identity)
              if (view != null) {
                capture(view, identity?.takeIf { it.second / 100000 == currentUser }
                  ?.let { "pkg_icon://${it.first}" })
                cache?.checkArchiveChanged()
              }
              val result = chain.proceed()
              if (view != null) views[view]?.let { apply(view, it) }
              result
            } finally { lifecycle.leave() }
          }
        }
        for ((index, method) in profile?.bindMethods.orEmpty()
          .filter { it == profile?.rail?.bind }.withIndex()) {
          replace(method, "bind.$index") { chain ->
            if (!lifecycle.enter()) return@replace chain.proceed()
            try {
              if (method == profile?.rail?.bind && Looper.myLooper() == Looper.getMainLooper()) {
                val holder = chain.getArg(0)
                val view = holder?.let(profile.rail::imageView)
                if (view != null) {
                  val identity = chain.thisObject?.let(profile.rail::identity)
                  capture(view, identity?.takeIf { it.second / 100000 == currentUser }
                    ?.let { "pkg_icon://${it.first}" })
                  cache?.checkArchiveChanged()
                }
              }
              chain.proceed()
            } finally {
              lifecycle.leave()
            }
          }
        }
        for ((index, method) in profile?.requestMethods.orEmpty().withIndex()) {
          replace(method, "request.$index") { chain ->
            if (Looper.myLooper() != Looper.getMainLooper() ||
              !lifecycle.enter()) return@replace chain.proceed()
            try {
              val view = chain.getArg(1) as? ImageView
              if (view != null) {
                capture(view, chain.getArg(0) as? String)
                cache?.checkArchiveChanged()
              }
              val prior = requesting.get()
              if (view != null) requesting.set(view)
              try {
                val result = chain.proceed()
                if (view != null) views[view]?.let { apply(view, it) }
                result
              } finally {
                if (prior == null) requesting.remove() else requesting.set(prior)
              }
            } finally { lifecycle.leave() }
          }
        }
        replace(ImageView::class.java.getDeclaredMethod("setImageDrawable", Drawable::class.java),
          "drawable") { chain ->
          val view = chain.thisObject as ImageView
          if (replayGate.isWriting || Looper.myLooper() != Looper.getMainLooper() ||
            !lifecycle.enter()) return@replace chain.proceed()
          try {
            val original = chain.getArg(0) as? Drawable
            val incomingBitmap = (original as? BitmapDrawable)?.bitmap
            associate(view, original, incomingBitmap)
            val bound = views[view] ?: return@replace chain.proceed()
            val syntheticNative = identities.nativeOriginal(original, incomingBitmap)
            if (syntheticNative != null) {
              if (bound.original == null || identities.nativeOriginal(bound.original, null) != null) {
                bound.original = syntheticNative
              }
            } else if (!bound.isReplacement(original)) {
              bound.original = original
            }
            save(view, bound)
            val bitmap = cache?.get(bound.name)
            if (bitmap != null) {
              val args = chain.args.toTypedArray()
              args[0] = bound.drawable(view, bitmap)
              return@replace withWriting { chain.proceed(args) }
            }
            if (syntheticNative != null && bound.original != null && bound.original !== original) {
              val args = chain.args.toTypedArray()
              args[0] = bound.original
              return@replace withWriting { chain.proceed(args) }
            }
            chain.proceed()
          } finally { lifecycle.leave() }
        }
        replace(ImageView::class.java.getDeclaredMethod("setImageBitmap", Bitmap::class.java),
          "bitmap") { chain ->
          val view = chain.thisObject as ImageView
          if (replayGate.isWriting || Looper.myLooper() != Looper.getMainLooper() ||
            !lifecycle.enter()) return@replace chain.proceed()
          try {
            val original = chain.getArg(0) as? Bitmap
            associate(view, null, original)
            val bound = views[view] ?: return@replace withWriting { chain.proceed() }
            val syntheticNative = identities.nativeOriginal(null, original)
            if (syntheticNative != null) {
              if (bound.original == null || identities.nativeOriginal(bound.original, null) != null) {
                bound.original = syntheticNative
              }
            } else {
              bound.original = original?.let { BitmapDrawable(view.resources, it) }
            }
            save(view, bound)
            val bitmap = cache?.get(bound.name)
            if (bitmap != null) {
              bound.drawable(view, bitmap)
              val args = chain.args.toTypedArray()
              args[0] = bitmap
              return@replace withWriting { chain.proceed(args) }
            }
            if (syntheticNative != null && bound.original != null) {
              withWriting { view.setImageDrawable(bound.original) }
              return@replace null
            }
            withWriting { chain.proceed() }
          } finally { lifecycle.leave() }
        }
        for ((name, type) in listOf("setImageResource" to Int::class.javaPrimitiveType,
          "setImageIcon" to Icon::class.java, "setImageURI" to Uri::class.java)) {
          replace(ImageView::class.java.getDeclaredMethod(name, type), name) { chain ->
            val view = chain.thisObject as ImageView
            val onMain = Looper.myLooper() == Looper.getMainLooper()
            if (!onMain || !lifecycle.enter()) return@replace chain.proceed()
            try {
              val nativeLoadingPlaceholder = name == "setImageResource" && chain.getArg(0) == 0 &&
                views[view]?.sticky == true
              if (!nativeLoadingPlaceholder && requesting.get() !== view) {
                views.remove(view)
                clearTag(view)
              }
              chain.proceed()
            } finally { lifecycle.leave() }
          }
        }
        for (name in listOf("onAttachedToWindow", "onWindowVisibilityChanged", "onVisibilityChanged")) {
          val method = when (name) {
            "onAttachedToWindow" -> View::class.java.getDeclaredMethod(name)
            "onWindowVisibilityChanged" -> View::class.java.getDeclaredMethod(name, Int::class.javaPrimitiveType)
            else -> View::class.java.getDeclaredMethod(name, View::class.java, Int::class.javaPrimitiveType)
          }
          replace(method, name) { chain ->
            if (!lifecycle.enter()) return@replace chain.proceed()
            try {
              val result = chain.proceed()
              val view = chain.thisObject as? ImageView
              if (view != null && Looper.myLooper() == Looper.getMainLooper() &&
                view.getTag(TAG_KEY) != null) {
                if (view.isShown && view.windowVisibility == View.VISIBLE) cache?.checkArchiveChanged()
                queueReplay()
              }
              result
            } finally { lifecycle.leave() }
          }
        }
        replayGate.post {
          if (!lifecycle.enter()) return@post
          try { if (!stopped) adoptWindows() } finally { lifecycle.leave() }
        }
        xposed.log(Log.INFO, TAG,
          "Shared app-icon pipeline installed in $packageName; ${profile?.bindMethods?.size ?: 0} sidebar binds")
      } catch (failure: Exception) {
        xposed.log(Log.WARN, TAG, "Sidebar icon profile unavailable; retaining native images", failure)
      } finally {
        if (!stopped) hooks.unhookUnreplaced()
        lifecycle.leave()
      }
    }, "KeiHomeHostIconProfiles").apply {
      isDaemon = true
      contextClassLoader = ClassLoader.getSystemClassLoader()
    }
    worker = task
    task.start()
  }

  private fun installPublicIconMethods(application: Application) {
    val pmType = Class.forName("android.app.ApplicationPackageManager", false, classLoader)
    val methods = pmType.declaredMethods.filter {
      it.name == "loadUnbadgedItemIcon" && it.returnType == Drawable::class.java &&
        it.parameterTypes.contentEquals(arrayOf(PackageItemInfo::class.java, ApplicationInfo::class.java))
    }.toMutableList()
    runCatching { Class.forName("com.miui.maml.util.AppIconsHelper", false, classLoader) }
      .getOrNull()?.declaredMethods?.filterTo(methods) {
        it.name == "getIconDrawable" && it.returnType == Drawable::class.java &&
          it.parameterTypes.contentEquals(arrayOf(android.content.Context::class.java,
            PackageItemInfo::class.java, android.content.pm.PackageManager::class.java))
      }
    check(methods.isNotEmpty()) { "No authenticated application-icon API available" }
    for ((index, method) in methods.distinct().withIndex()) {
      val arguments = checkNotNull(HostPublicIconArguments.resolve(method))
      replace(method, "public.$index") { chain ->
        if (!lifecycle.enter()) return@replace chain.proceed()
        try {
          arguments.withIdentity({ chain.getArg(it) }) { item, info ->
            val original = chain.proceed()
            if (item == null || info == null || info.uid / 100000 != currentUser ||
              sidebarIconPackageName(item.packageName) == null ||
              original !is Drawable) return@replace original
            val name = item.packageName
            val bitmap = cache?.get(name)
            val replacement = if (bitmap != null) {
              BitmapDrawable(application.resources, bitmap).also {
                identities.rememberReplacement(it, bitmap, name, original)
              }
            } else {
              val copy = try {
                original.constantState?.newDrawable(application.resources)?.mutate() ?: original
              } catch (_: Exception) { original }
              identities.remember(copy, name)
              copy
            }
            replacement
          }
        } finally { lifecycle.leave() }
      }
    }
  }

  private fun associate(view: ImageView, drawable: Drawable?, bitmap: Bitmap?) {
    if (views[view]?.sticky == true) return
    val name = identities.find(drawable, bitmap)
    if (name != null) {
      val prior = views[view]
      if (prior?.name != name) {
        if (views.size >= 96) {
          val oldest = views.entries.iterator().let { it.next().also { _ -> it.remove() } }
          clearTag(oldest.key)
        }
        views[view] = SidebarIconPresentation(name, drawable)
      }
    } else if (views[view]?.sticky == false) {
      views.remove(view)
      clearTag(view)
    }
  }

  private fun capture(view: ImageView, uri: String?) {
    val name = sidebarIconPackage(uri)
    val prior = views.remove(view)
    if (name == null) {
      clearTag(view)
      return
    }
    if (views.size >= 96) {
      val oldest = views.entries.iterator().let { it.next().also { _ -> it.remove() } }
      clearTag(oldest.key)
    }
    val bound = if (prior?.name == name && prior.sticky) prior
      else SidebarIconPresentation(name, null, true)
    views[view] = bound
    save(view, bound)
  }

  private inline fun <T> withWriting(block: () -> T): T = replayGate.withNativeWrite(block)

  private fun save(view: ImageView, bound: SidebarIconPresentation) {
    // Bootstrap containers and the native fallback only; no module callback or runtime.
    val prior = view.getTag(TAG_KEY)
    if (prior == null || (prior as? Array<*>)?.firstOrNull() == TAG_MAGIC)
      view.setTag(TAG_KEY, arrayOf(TAG_MAGIC, bound.name, bound.original, bound.sticky))
  }

  private fun clearTag(view: ImageView) {
    if ((view.getTag(TAG_KEY) as? Array<*>)?.firstOrNull() == TAG_MAGIC)
      view.setTag(TAG_KEY, null)
  }

  private fun apply(view: ImageView, bound: SidebarIconPresentation) {
    val bitmap = cache?.get(bound.name)
    val wasReplacement = bound.isReplacement(view.drawable)
    val desired = bound.image(view, bitmap, cache?.isMissing(bound.name) == false)
    if (desired == null && !wasReplacement) return
    if (view.drawable !== desired) {
      withWriting { view.setImageDrawable(desired) }
    }
  }

  private fun queueReplay() = replayGate.queue(stopped)

  private fun adoptWindows() {
    try {
      val roots = ProcessWindowWalker.collectRoots(maxGlobalRoots = 16)
      ProcessWindowWalker.walk(roots, maxNodes = 768) { view ->
        if (view is ImageView && views.size < 96) {
          val state = view.getTag(TAG_KEY) as? Array<*>
          if (state?.size == 4 && state[0] == TAG_MAGIC) {
            val name = state[1] as? String
            if (sidebarIconPackage("pkg_icon://$name") == name && name != null) {
              val bound = SidebarIconPresentation(name, state[2] as? Drawable, state[3] == true)
              views[view] = bound
              if (view.isShown) apply(view, bound)
            }
          }
        }
      }
    } catch (failure: Exception) {
      xposed.log(Log.INFO, TAG, "Visible rows will refresh on native rebind", failure)
    }
  }

  private fun replace(method: Method, name: String, hooker: XposedInterface.Hooker) =
    hooks.replace(method, name, hooker)

  override fun retire(saveState: () -> Unit): Boolean {
    val retired = lifecycle.retire(workersStopped = {
      stopped = true
      replayGate.clearAll()
      val task = worker
      if (task?.isAlive == true) task.join(1_000)
      val complete = task?.isAlive != true && (cache?.stop() ?: true)
      replayGate.clearAll()
      complete
    }) {
      hooks.unhookAll()
      views.clear()
      identities.clear()
      saveState()
    }
    if (!retired) stopped = false
    return retired
  }

  override fun retirementStatus(): String = lifecycle.retirementFailure ?: "cleanup pending"

  companion object {
    const val SIDEBAR_PACKAGE = "com.miui.securitycenter"
    const val SETTINGS_PACKAGE = "com.android.settings"
    fun supports(packageName: String) = packageName == SIDEBAR_PACKAGE ||
      packageName == "$SIDEBAR_PACKAGE:ui" || packageName == SETTINGS_PACKAGE

    private const val TAG = "KeiHomeHostIcons"
    // Outside the host's 0x7f resource namespace. Preserve an unexpected existing value.
    private const val TAG_KEY = 0x4b480001
    private const val TAG_MAGIC = "keihome.sidebar.icon.v1"
  }
}

internal class SidebarIconPresentation(
  val name: String, initialOriginal: Drawable?, val sticky: Boolean = false,
) {
  private val presentation = ImageViewIconPresentation(initialOriginal)

  var original: Drawable?
    get() = presentation.original
    set(value) { presentation.replaceOriginal(value) }

  fun isReplacement(drawable: Drawable?): Boolean = presentation.isReplacement(drawable)

  fun drawable(view: ImageView, next: Bitmap): BitmapDrawable = presentation.drawable(view.resources, next)

  fun image(view: ImageView, next: Bitmap?, pending: Boolean): Drawable? =
    presentation.desired(view.resources, next, pending)
}
