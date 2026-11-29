package os.kei.hyper.home.xposed

import android.app.Application
import android.app.Activity
import android.content.Context
import android.content.pm.ResolveInfo
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.AtomicFile
import android.util.Log
import android.widget.ImageView
import android.view.View
import android.view.ViewGroup
import io.github.libxposed.api.XposedInterface
import java.io.File
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.luckypray.dexkit.annotations.DexKitExperimentalApi
import org.luckypray.dexkit.result.FieldUsingType

/** Preserve action-specific artwork, direct-share avatars and other users' profile badges. */
internal fun shareAppIdentity(
  info: ResolveInfo,
  user: Int,
  groupedApp: Boolean = false,
): Pair<String, String>? {
  val activity = info.activityInfo ?: return null
  val app = activity.applicationInfo ?: return null
  if (app.uid < 0 || app.uid / 100_000 != user || !info.resolvePackageName.isNullOrEmpty()) return null
  if (groupedApp) {
    // MultiDisplayResolveInfo collapses an app's share targets under one app-level row (e.g. WeChat ▾).
    return app.packageName?.takeIf { it.isNotBlank() }?.let { it to "" }
  }
  if (info.icon != 0 && info.icon != app.icon) return null
  if (activity.icon != 0 && activity.icon != app.icon) return null
  return app.packageName?.takeIf { it.isNotBlank() }?.let {
    it to (activity.name ?: return null)
  }
}

/** Reuse the wrapper and avoid invalidating ImageView when its image is unchanged. */
internal class ShareIconPresentation(initialOriginal: Drawable?) {
  var original: Drawable? = initialOriginal
    private set
  private var bitmap: Bitmap? = null
  private var replacement: BitmapDrawable? = null

  fun isReplacement(drawable: Drawable?): Boolean = drawable != null && drawable === replacement

  fun updateOriginal(drawable: Drawable?) {
    if (drawable !== replacement) original = drawable
  }

  fun desired(resources: Resources, next: Bitmap?, pending: Boolean = false): Drawable? {
    if (next == null && pending && replacement != null) return replacement
    if (next !== bitmap) {
      bitmap = next
      replacement = next?.let { BitmapDrawable(resources, it) }
    }
    return replacement ?: original
  }

  fun apply(view: ImageView, next: Bitmap?, pending: Boolean = false) {
    val target = desired(view.resources, next, pending)
    if (target == null && !isReplacement(view.drawable)) return
    if (view.drawable !== target) view.setImageDrawable(target)
  }
}

internal data class HyperOsShareProfile(
  val bind: Method,
  val icon: Field,
  val boundInfo: Field,
  val ordinaryTarget: Class<*>,
  val groupedTarget: Class<*>?,
  val resolveInfo: Method,
  val displayHolder: Method,
  val displayIcon: Method,
  val appRowBind: Method? = null,
  val appRowIcon: Field? = null,
  val appRowImpl: Field? = null,
  val appRowCollapsed: Field? = null,
  val appRowListAdapter: Field? = null,
  val appRowDisplayList: Field? = null,
  val resolverBindIcon: Method? = null,
  val resolverIcon: Field? = null,
) {
  fun accepts(type: Class<*>?): Boolean = type != null && (type == ordinaryTarget || type == groupedTarget)
  companion object {
    const val PACKAGE = "com.android.intentresolver"
    const val HOLDER = "com.android.intentresolver.adapter.GroupTargetAdapter\$IconViewHolder"
    private const val TARGET = "Lcom/android/intentresolver/chooser/TargetInfo;"
    private const val HOLDER_D = "Lcom/android/intentresolver/adapter/GroupTargetAdapter\$IconViewHolder;"

    @OptIn(DexKitExperimentalApi::class)
    fun resolve(context: Context, loader: ClassLoader): HyperOsShareProfile {
      check(Looper.myLooper() != Looper.getMainLooper())
      val holder = Class.forName(HOLDER, false, loader)
      val target = Class.forName("com.android.intentresolver.chooser.TargetInfo", false, loader)
      val ordinary = Class.forName("com.android.intentresolver.chooser.DisplayResolveInfo", false, loader)
      val grouped = runCatching {
        Class.forName("com.android.intentresolver.chooser.MultiDisplayResolveInfo", false, loader)
          .takeIf {
            it.superclass == ordinary &&
              it.getMethod("getResolveInfo").declaringClass == ordinary &&
              it.getMethod("getDisplayIconHolder").declaringClass == ordinary
          }
      }.getOrNull()
      val adapter = Class.forName("com.android.intentresolver.adapter.GroupTargetAdapter", false, loader)
      val recyclerHolder = Class.forName("androidx.recyclerview.widget.RecyclerView\$ViewHolder", false, loader)
      val bind = adapter.getDeclaredMethod("onBindGroupTargetItem", recyclerHolder, Int::class.javaPrimitiveType)
      val bound = holder.getDeclaredField("mBoundInfo")
      require(bound.type == target)
      val icon = holder.getDeclaredField("icon")
      val info = ordinary.getDeclaredMethod("getResolveInfo")
      val displayHolder = ordinary.getDeclaredMethod("getDisplayIconHolder")
      val displayIcon = displayHolder.returnType.getMethod("getDisplayIcon")
      require(bind.returnType == Void.TYPE && !Modifier.isStatic(bind.modifiers))
      require(icon.type == ImageView::class.java && !Modifier.isStatic(icon.modifiers))
      require(info.returnType == ResolveInfo::class.java && target.isAssignableFrom(ordinary))
      val sourceDir = context.applicationInfo.sourceDir
      val fingerprint = runCatching { SystemUiStatusBarIconProfile.sourceFingerprint(sourceDir) }.getOrNull()
      val cacheFile = context.codeCacheDir?.let { AtomicFile(File(it, "keihome-share-profile-v1.txt")) }
      val verifiedCached = fingerprint != null && cacheFile != null && runCatching {
        cacheFile.baseFile.length() in 1..256L &&
          String(cacheFile.openRead().use { it.readNBytes(257) }, Charsets.UTF_8) == fingerprint
      }.getOrDefault(false)
      if (!verifiedCached) {
        SystemUiMaterialDexKit.open(sourceDir, context.codeCacheDir).use { dex ->
          dex.setThreadNum(1)
          val binding = checkNotNull(dex.getMethodData("Lcom/android/intentresolver/adapter/GroupTargetAdapter;->onBindGroupTargetItem(Landroidx/recyclerview/widget/RecyclerView\$ViewHolder;I)V"))
          val calls = binding.invokes.map { it.descriptor }.toSet()
          require(calls.containsAll(setOf(
            "$TARGET->getDisplayIconHolder()Lcom/android/intentresolver/chooser/TargetInfo\$IconHolder;",
            "Lcom/android/intentresolver/chooser/TargetInfo\$IconHolder;->getDisplayIcon()Landroid/graphics/drawable/Drawable;",
            "Landroid/widget/ImageView;->setImageDrawable(Landroid/graphics/drawable/Drawable;)V",
          )))
          require(binding.usingFields.any {
            it.usingType == FieldUsingType.Read && it.field.descriptor == "$HOLDER_D->icon:Landroid/widget/ImageView;"
          })
          require(binding.usingFields.any {
            it.usingType == FieldUsingType.Write && it.field.descriptor == "$HOLDER_D->mBoundInfo:$TARGET"
          })
          // This OEM role distinguishes MiIntentResolver from the AOSP chooser.
          val oem = checkNotNull(dex.getMethodData(
            "Lcom/android/intentresolver/TargetPresentationGetterStubImpl;->getBadgedIcon(" +
              "Landroid/content/pm/PackageManager;Landroid/content/pm/PackageItemInfo;" +
              "Landroid/content/pm/ApplicationInfo;)Landroid/graphics/drawable/Drawable;",
          ))
          require(oem.invokes.map { it.descriptor }.containsAll(listOf(
            "Landroid/content/pm/PackageManager;->loadUnbadgedItemIcon(Landroid/content/pm/PackageItemInfo;Landroid/content/pm/ApplicationInfo;)Landroid/graphics/drawable/Drawable;",
            "Landroid/content/pm/PackageManager;->getUserBadgedIcon(Landroid/graphics/drawable/Drawable;Landroid/os/UserHandle;)Landroid/graphics/drawable/Drawable;",
          )))
          val getter = checkNotNull(dex.getMethodData(
            "Lcom/android/intentresolver/chooser/DisplayResolveInfo;->getResolveInfo()Landroid/content/pm/ResolveInfo;",
          ))
          require(getter.usingFields.any {
            it.usingType == FieldUsingType.Read && it.field.typeName == "android.content.pm.ResolveInfo"
          })
          for (descriptor in listOf(
            "Lcom/android/intentresolver/chooser/DisplayResolveInfo;->getDisplayIconHolder()Lcom/android/intentresolver/chooser/TargetInfo\$IconHolder;",
            "Lcom/android/intentresolver/chooser/TargetInfo\$SettableIconHolder;->getDisplayIcon()Landroid/graphics/drawable/Drawable;",
          )) {
            val nativeGetter = checkNotNull(dex.getMethodData(descriptor))
            require(nativeGetter.invokes.isEmpty() && nativeGetter.usingFields.any { it.usingType == FieldUsingType.Read })
          }
        }
        if (fingerprint != null && cacheFile != null) {
          try {
            val out = cacheFile.startWrite()
            try {
              out.write(fingerprint.toByteArray(Charsets.UTF_8))
              cacheFile.finishWrite(out)
            } catch (failure: Throwable) {
              cacheFile.failWrite(out)
            }
          } catch (_: Throwable) {}
        }
      }
      icon.isAccessible = true
      info.isAccessible = true
      bound.isAccessible = true
      displayHolder.isAccessible = true
      displayIcon.isAccessible = true

      // Optional HyperOS 4 horizontal app-row adapter and ResolverListAdapter icon binders.
      var appRowBind: Method? = null
      var appRowIcon: Field? = null
      var appRowImpl: Field? = null
      var appRowCollapsed: Field? = null
      var appRowListAdapter: Field? = null
      var appRowDisplayList: Field? = null
      runCatching {
        val rowAdapter = Class.forName("com.android.intentresolver.adapter.AppResolveRowAdapter", false, loader)
        val rowHolder = Class.forName("com.android.intentresolver.adapter.AppResolveRowAdapter\$IconViewHolder", false, loader)
        val rowImpl = Class.forName("com.android.intentresolver.adapter.MiuiResolverAdapterImpl", false, loader)
        val listAdapter = Class.forName("com.android.intentresolver.ResolverListAdapter", false, loader)
        val mBind = rowAdapter.getDeclaredMethod("onBindViewHolder", recyclerHolder, Int::class.javaPrimitiveType)
        val fIcon = rowHolder.getDeclaredField("icon").apply { require(type == ImageView::class.java); isAccessible = true }
        val fImpl = rowAdapter.getDeclaredField("mMiuiResolverAdapterImpl").apply { isAccessible = true }
        val fCollapsed = rowImpl.getDeclaredField("mCollapsedList").apply { isAccessible = true }
        val fListAdapter = rowImpl.getDeclaredField("mResolverListAdapter").apply { isAccessible = true }
        val fDisplayList = listAdapter.getDeclaredField("mDisplayList").apply { isAccessible = true }
        appRowBind = mBind
        appRowIcon = fIcon
        appRowImpl = fImpl
        appRowCollapsed = fCollapsed
        appRowListAdapter = fListAdapter
        appRowDisplayList = fDisplayList
      }
      var resolverBindIcon: Method? = null
      var resolverIcon: Field? = null
      runCatching {
        val resHolder = Class.forName("com.android.intentresolver.ResolverListAdapter\$ViewHolder", false, loader)
        val mBindIcon = resHolder.getDeclaredMethod("bindIcon", target, Boolean::class.javaPrimitiveType)
        val fIcon = resHolder.getDeclaredField("icon").apply { require(type == ImageView::class.java); isAccessible = true }
        resolverBindIcon = mBindIcon
        resolverIcon = fIcon
      }
      return HyperOsShareProfile(
        bind, icon, bound, ordinary, grouped, info, displayHolder, displayIcon,
        appRowBind, appRowIcon, appRowImpl, appRowCollapsed, appRowListAdapter, appRowDisplayList,
        resolverBindIcon, resolverIcon,
      )
    }
  }
}

/** Only the OEM app-target bind is intercepted. ZIP/palette/bitmap work stays off the UI thread. */
internal class HyperOsShareIcons(
  private val xposed: XposedInterface,
  val classLoader: ClassLoader,
) : ReloadableRuntime {
  override val exportedHostLoader: ClassLoader
    get() = classLoader
  private data class Bound(
    val name: String,
    val activity: String,
    val presentation: ShareIconPresentation,
    val holder: java.lang.ref.WeakReference<Any>? = null,
    val target: java.lang.ref.WeakReference<Any>? = null,
  )
  private val lifecycle = ThemeCompatibilityLifecycle()
  private val main = Handler(Looper.getMainLooper())
  private val views = WeakHashMap<ImageView, Bound>() // main-thread only
  private val writing = ThreadLocal<Boolean>()
  private val handles = mutableListOf<XposedInterface.HookHandle>()
  private val initialized = AtomicBoolean()
  private val replayQueued = AtomicBoolean()
  @Volatile private var stopped = false
  @Volatile private var activeProfile: HyperOsShareProfile? = null
  @Volatile private var cache: CrossSurfaceIconCache? = null
  @Volatile private var worker: Thread? = null
  private val replay = Runnable {
    replayQueued.set(false)
    if (!lifecycle.enter()) return@Runnable
    try {
      views.entries.toList().forEach { (view, bound) ->
        if (!isStillBound(bound)) {
          views.remove(view)
        } else if (view.isAttachedToWindow && view.windowVisibility != View.GONE) {
          apply(view, bound)
        }
      }
    } finally { lifecycle.leave() }
  }

  fun install(oldHooks: List<XposedInterface.HookHandle> = emptyList()) {
    synchronized(handles) { handles.addAll(oldHooks) }
    replace(Application::class.java.getDeclaredMethod("attach", Context::class.java), "attach") { chain ->
      val result = chain.proceed()
      if (lifecycle.enter()) try {
        initialize(chain.thisObject as Application)
      } finally { lifecycle.leave() }
      result
    }
    replace(Activity::class.java.getDeclaredMethod("onPostResume"), "resume") { chain ->
      val result = chain.proceed()
      if (lifecycle.enter()) try { queueReplay() } finally { lifecycle.leave() }
      result
    }
    val application = Class.forName("android.app.ActivityThread")
      .getDeclaredMethod("currentApplication").invoke(null) as? Application
    application?.let(::initialize)
  }

  private fun initialize(application: Application) {
    if (application.packageName != HyperOsShareProfile.PACKAGE || stopped ||
      !initialized.compareAndSet(false, true)) return
    val task = Thread({
      Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
      if (!lifecycle.enter()) return@Thread
      try {
        if (stopped) return@Thread
        val profile = HyperOsShareProfile.resolve(application, classLoader)
        if (stopped) return@Thread
        activeProfile = profile
        val icons = CrossSurfaceIconCache(
          application, maxEntries = 64, maxIdentities = 128, systemPaletteEvents = true,
          eagerReload = false, refreshOnMinute = true, onReady = ::queueReplay,
        )
        cache = icons
        icons.start()
        replace(profile.bind, "bind") { chain ->
          if (!lifecycle.enter()) return@replace chain.proceed()
          try {
            val onMain = Looper.myLooper() == Looper.getMainLooper()
            val holder = if (onMain) chain.getArg(0)?.takeIf { profile.icon.declaringClass.isInstance(it) } else null
            val view = holder?.let { runCatching { profile.icon.get(it) as? ImageView }.getOrNull() }
            // Detach any prior recycled ViewHolder binding BEFORE native bind writes its drawable.
            val previous = view?.let { views.remove(it) }
            val result = withNativeWrite { chain.proceed() }
            if (holder != null) {
              try {
                capture(profile, holder, previous = previous)
              } catch (failure: Exception) {
                Log.w(TAG, "Keeping native share-target icon", failure)
              }
            }
            result
          } finally { lifecycle.leave() }
        }
        profile.appRowBind?.let { rowBind ->
          val rowIcon = profile.appRowIcon
          if (rowIcon != null && profile.appRowImpl != null && profile.appRowCollapsed != null &&
            profile.appRowListAdapter != null && profile.appRowDisplayList != null) {
            replace(rowBind, "appRowBind") { chain ->
              if (!lifecycle.enter()) return@replace chain.proceed()
              try {
                val onMain = Looper.myLooper() == Looper.getMainLooper()
                val holder = if (onMain) chain.getArg(0)?.takeIf { rowIcon.declaringClass.isInstance(it) } else null
                val view = holder?.let { runCatching { rowIcon.get(it) as? ImageView }.getOrNull() }
                val previous = view?.let { views.remove(it) }
                val result = withNativeWrite { chain.proceed() }
                if (holder != null) {
                  try {
                    val adapter = chain.thisObject
                    val position = chain.getArg(1) as? Int ?: -1
                    if (adapter != null && position >= 0) {
                      captureAppRow(profile, adapter, holder, position, previous = previous)
                    }
                  } catch (failure: Exception) {
                    Log.w(TAG, "Keeping native app-row icon", failure)
                  }
                }
                result
              } finally { lifecycle.leave() }
            }
          }
        }
        profile.resolverBindIcon?.let { resBind ->
          val resIcon = profile.resolverIcon
          if (resIcon != null) {
            replace(resBind, "resolverBindIcon") { chain ->
              if (!lifecycle.enter()) return@replace chain.proceed()
              try {
                val onMain = Looper.myLooper() == Looper.getMainLooper()
                val holder = if (onMain) chain.thisObject else null
                val view = holder?.let { runCatching { resIcon.get(it) as? ImageView }.getOrNull() }
                val previous = view?.let { views.remove(it) }
                val result = withNativeWrite { chain.proceed() }
                if (view != null) {
                  try {
                    val target = chain.getArg(0)
                    if (target != null) captureTarget(profile, view, target, previous = previous)
                  } catch (failure: Exception) {
                    Log.w(TAG, "Keeping native resolver icon", failure)
                  }
                }
                result
              } finally { lifecycle.leave() }
            }
          }
        }
        // Intercept async ResolverListAdapter.loadIcon completions that call setImageDrawable
        // on tracked app-target ImageViews after bind/expand, preserving our Monet snapshot.
        replace(ImageView::class.java.getDeclaredMethod("setImageDrawable", Drawable::class.java), "setImageDrawable") { chain ->
          if (writing.get() == true || Looper.myLooper() != Looper.getMainLooper() || !lifecycle.enter()) {
            return@replace chain.proceed()
          }
          try {
            val view = chain.thisObject as? ImageView
            val bound = view?.let { views[it] }
            if (bound != null) {
              if (!isStillBound(bound)) {
                views.remove(view)
                return@replace chain.proceed()
              }
              val incoming = chain.getArg(0) as? Drawable
              if (incoming == null) {
                views.remove(view)
                return@replace chain.proceed()
              }
              if (!bound.presentation.isReplacement(incoming)) {
                bound.presentation.updateOriginal(incoming)
                val icons = cache
                val bitmap = icons?.get(bound.name, bound.activity.ifEmpty { null })
                val pending = bitmap == null && icons != null && !icons.isMissing(bound.name, bound.activity.ifEmpty { null })
                val desired = bound.presentation.desired(view.resources, bitmap, pending)
                if (desired !== incoming) {
                  return@replace withNativeWrite { chain.proceed(arrayOf(desired)) }
                }
              }
            }
            chain.proceed()
          } finally { lifecycle.leave() }
        }
        main.post { adoptVisibleRows(profile, application) }
        xposed.log(Log.INFO, TAG, "HyperOS app-target icons enabled; bounded async cache, native actions retained")
      } catch (failure: Exception) {
        Log.w(TAG, "OEM share contract unavailable; retaining native behavior", failure)
      } finally { lifecycle.leave() }
    }, "KeiHomeShareProfile")
    worker = task
    task.start()
  }

  private fun queueReplay() {
    if (!stopped && replayQueued.compareAndSet(false, true) && !main.post(replay))
      replayQueued.set(false)
  }

  private inline fun <T> withNativeWrite(block: () -> T): T {
    val previous = writing.get()
    writing.set(true)
    return try {
      block()
    } finally {
      if (previous == null) writing.remove() else writing.set(previous)
    }
  }

  private fun isStillBound(bound: Bound): Boolean {
    val holderRef = bound.holder ?: return true
    val targetRef = bound.target ?: return true
    val profile = activeProfile ?: return false
    val holder = holderRef.get() ?: return false
    val expected = targetRef.get() ?: return false
    return runCatching { profile.boundInfo.get(holder) === expected }.getOrDefault(false)
  }

  private fun capture(
    profile: HyperOsShareProfile,
    holder: Any,
    preload: Boolean = true,
    previous: Bound? = null,
  ) {
    val view = profile.icon.get(holder) as ImageView
    val target = profile.boundInfo.get(holder)
    captureTarget(profile, view, target, preload, previous, holder)
  }

  private fun captureAppRow(
    profile: HyperOsShareProfile,
    adapter: Any,
    holder: Any,
    position: Int,
    preload: Boolean = true,
    previous: Bound? = null,
  ) {
    val rowIcon = profile.appRowIcon ?: return
    val rowImpl = profile.appRowImpl ?: return
    val rowCollapsed = profile.appRowCollapsed ?: return
    val rowListAdapter = profile.appRowListAdapter ?: return
    val rowDisplayList = profile.appRowDisplayList ?: return
    if (!rowIcon.declaringClass.isInstance(holder) || position < 0 || !rowImpl.declaringClass.isInstance(adapter)) return
    val impl = rowImpl.get(adapter)
    val list = (impl?.let { rowCollapsed.get(it) }
      ?: impl?.let { rowListAdapter.get(it) }?.let { rowDisplayList.get(it) }) as? List<*>
    val target = list?.getOrNull(position) ?: return
    val view = rowIcon.get(holder) as? ImageView ?: return
    captureTarget(profile, view, target, preload, previous)
  }

  private fun captureTarget(
    profile: HyperOsShareProfile,
    view: ImageView,
    target: Any?,
    preload: Boolean = true,
    previous: Bound? = null,
    holder: Any? = null,
  ) {
    val existing = views.remove(view) ?: previous
    if (!profile.accepts(target?.javaClass)) return
    val info = profile.resolveInfo.invoke(target) as? ResolveInfo ?: return
    val grouped = profile.groupedTarget != null && target?.javaClass == profile.groupedTarget
    val identity = shareAppIdentity(info, Process.myUid() / 100_000, groupedApp = grouped) ?: return
    // The native holder is left unchanged, so a successor can recover the true
    // original even when the visible ImageView still contains the retired bitmap.
    val original = profile.displayIcon.invoke(profile.displayHolder.invoke(target)) as? Drawable
    if (views.size >= 128) views.entries.iterator().let { it.next(); it.remove() }
    val holderRef = holder?.let { java.lang.ref.WeakReference(it) }
    val targetRef = if (holder != null && target != null) java.lang.ref.WeakReference(target) else null
    val presentation = existing?.takeIf {
      it.name == identity.first && it.activity == identity.second
    }?.presentation?.also {
      if (original != null) it.updateOriginal(original)
    } ?: ShareIconPresentation(original)
    val bound = Bound(identity.first, identity.second, presentation, holderRef, targetRef)
    views[view] = bound
    if (preload || (view.isAttachedToWindow && view.windowVisibility != View.GONE)) apply(view, bound)
  }

  /** Adopt attached OEM rows across all process windows (including bottom-sheet Dialogs). */
  private fun adoptVisibleRows(profile: HyperOsShareProfile, application: Application) {
    if (!lifecycle.enter()) return
    try {
      val recycler = Class.forName("androidx.recyclerview.widget.RecyclerView", false, classLoader)
      val holderMethod = recycler.getMethod("getChildViewHolder", View::class.java)
      val adapterMethod = runCatching { recycler.getMethod("getAdapter") }.getOrNull()
      val positionMethod = runCatching {
        Class.forName("androidx.recyclerview.widget.RecyclerView\$ViewHolder", false, classLoader)
          .getMethod("getAdapterPosition")
      }.getOrNull()
      val roots = LinkedHashSet<View>()
      try {
        val wmType = Class.forName("android.view.WindowManagerGlobal")
        val global = wmType.getDeclaredMethod("getInstance").invoke(null)
        val field = wmType.getDeclaredField("mViews").apply { isAccessible = true }
        (field.get(global) as? List<*>)?.filterIsInstance<View>()?.forEach { roots.add(it) }
      } catch (_: Throwable) {}
      try {
        val threadType = Class.forName("android.app.ActivityThread")
        val thread = threadType.getDeclaredMethod("currentActivityThread").invoke(null)
        val activities = threadType.getDeclaredField("mActivities").apply { isAccessible = true }
          .get(thread) as? Map<*, *>
        activities?.values?.take(8)?.forEach { record ->
          val activity = record?.javaClass?.getDeclaredField("activity")?.apply { isAccessible = true }
            ?.get(record) as? Activity
          if (activity != null && activity.packageName == application.packageName && !activity.isFinishing) {
            activity.window?.decorView?.let { roots.add(it) }
          }
        }
      } catch (_: Throwable) {}
      var budget = 2_048
      fun walk(view: View) {
        if (--budget < 0) return
        val parent = view.parent
        if (recycler.isInstance(parent)) {
          val row = holderMethod.invoke(parent, view)
          if (profile.icon.declaringClass.isInstance(row)) {
            capture(profile, row, preload = true)
          } else if (row != null && profile.appRowIcon?.declaringClass?.isInstance(row) == true) {
            val adapter = adapterMethod?.invoke(parent)
            val pos = (positionMethod?.invoke(row) as? Int) ?: -1
            if (adapter != null && pos >= 0) captureAppRow(profile, adapter, row, pos, preload = true)
          }
        }
        if (view is ViewGroup) for (i in 0 until view.childCount) {
          if (budget <= 0) break
          walk(view.getChildAt(i))
        }
      }
      roots.forEach { root -> if (budget > 0) walk(root) }
      xposed.log(Log.INFO, TAG, "Adopted ${views.size} visible OEM app-target rows")
    } catch (failure: Exception) {
      Log.w(TAG, "Visible OEM rows will refresh on their next native bind", failure)
    } finally { lifecycle.leave() }
  }

  private fun apply(view: ImageView, bound: Bound) {
    val icons = cache
    val activity = bound.activity.ifEmpty { null }
    val bitmap = icons?.get(bound.name, activity)
    val pending = bitmap == null && icons != null && !icons.isMissing(bound.name, activity)
    withNativeWrite {
      bound.presentation.apply(view, bitmap, pending)
    }
  }

  private fun replace(method: Method, name: String, hooker: XposedInterface.Hooker) {
    val id = "keihome.hyperos.share.$name.v1"
    val old = synchronized(handles) { handles.singleOrNull { it.id == id && it.executable == method } }
    val installed = old?.replaceHook(hooker) ?: xposed.hook(method).setId(id).intercept(hooker)
    synchronized(handles) { handles.remove(old); handles += installed }
  }

  override fun retire(saveState: () -> Unit): Boolean = lifecycle.retire(workersStopped = {
    stopped = true
    main.removeCallbacksAndMessages(null)
    val task = worker
    if (task?.isAlive == true) task.join(1_000)
    val complete = task?.isAlive != true && (cache?.stop() ?: true)
    main.removeCallbacksAndMessages(null)
    complete
  }) {
    for (handle in synchronized(handles) { handles.toList() }) {
      handle.unhook()
      synchronized(handles) { handles.remove(handle) }
    }
    views.clear()
    activeProfile = null
    saveState()
  }

  override fun retirementStatus(): String = lifecycle.retirementFailure ?: "cleanup pending"

  private companion object { const val TAG = "KeiHomeShareIcons" }
}
