package os.kei.hyper.home.xposed

import android.app.Activity
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates main-thread coalesced replay and reentrancy-safe native ImageView writes across
 * Share, Sidebar/Settings, and SystemUI app-icon runtimes.
 */
internal class MainThreadReplayGate(
  private val onReplay: () -> Unit,
  val handler: Handler = Handler(Looper.getMainLooper()),
) {
  private val main: Handler get() = handler
  private val writing = ThreadLocal<Boolean>()
  private val replayQueued = AtomicBoolean()
  private val replay = Runnable {
    replayQueued.set(false)
    onReplay()
  }

  val isWriting: Boolean
    get() = writing.get() == true

  inline fun <T> withNativeWrite(block: () -> T): T {
    val previous = writing.get()
    writing.set(true)
    return try {
      block()
    } finally {
      if (previous == null) writing.remove() else writing.set(previous)
    }
  }

  fun queue(stopped: Boolean) {
    if (!stopped && replayQueued.compareAndSet(false, true) && !main.post(replay)) {
      replayQueued.set(false)
    }
  }

  fun post(runnable: Runnable): Boolean = main.post(runnable)

  fun post(action: () -> Unit): Boolean = main.post(action)

  fun removeCallbacks(runnable: Runnable) {
    main.removeCallbacks(runnable)
  }

  fun cancelReplay() {
    main.removeCallbacks(replay)
    replayQueued.set(false)
  }

  fun clearAll() {
    main.removeCallbacksAndMessages(null)
    replayQueued.set(false)
  }
}

/** Reuse the BitmapDrawable wrapper and avoid invalidating ImageView when its image is unchanged. */
internal class ImageViewIconPresentation(initialOriginal: Drawable?) {
  var original: Drawable? = initialOriginal
    private set
  private var bitmap: Bitmap? = null
  private var replacement: BitmapDrawable? = null

  fun isReplacement(drawable: Drawable?): Boolean = drawable != null && drawable === replacement

  fun updateOriginal(drawable: Drawable?) {
    if (drawable !== replacement) original = drawable
  }

  fun replaceOriginal(drawable: Drawable?) {
    original = drawable
  }

  fun drawable(resources: Resources, next: Bitmap): BitmapDrawable {
    if (bitmap !== next) {
      bitmap = next
      replacement = BitmapDrawable(resources, next)
    }
    return checkNotNull(replacement)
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
    val wasReplacement = isReplacement(view.drawable)
    val target = desired(view.resources, next, pending)
    if (target == null && !wasReplacement) return
    if (view.drawable !== target) view.setImageDrawable(target)
  }
}

internal typealias ShareIconPresentation = ImageViewIconPresentation

/** Bounded WindowManagerGlobal / ActivityThread root collector and tree walker for host adoption. */
internal object ProcessWindowWalker {
  fun collectRoots(
    maxGlobalRoots: Int = Int.MAX_VALUE,
    includeActivitiesForPackage: String? = null,
  ): List<View> {
    val roots = LinkedHashSet<View>()
    try {
      val wmType = Class.forName("android.view.WindowManagerGlobal")
      val global = wmType.getDeclaredMethod("getInstance").invoke(null)
      val field = wmType.getDeclaredField("mViews").apply { isAccessible = true }
      val views = (field.get(global) as? List<*>)?.filterIsInstance<View>().orEmpty()
      val limited = if (maxGlobalRoots < views.size) views.take(maxGlobalRoots) else views
      roots.addAll(limited)
    } catch (_: Throwable) {
    }
    if (includeActivitiesForPackage != null) {
      try {
        val threadType = Class.forName("android.app.ActivityThread")
        val thread = threadType.getDeclaredMethod("currentActivityThread").invoke(null)
        val activities = threadType.getDeclaredField("mActivities").apply { isAccessible = true }
          .get(thread) as? Map<*, *>
        activities?.values?.take(8)?.forEach { record ->
          val activity = record?.javaClass?.getDeclaredField("activity")?.apply { isAccessible = true }
            ?.get(record) as? Activity
          if (activity != null && activity.packageName == includeActivitiesForPackage && !activity.isFinishing) {
            activity.window?.decorView?.let { roots.add(it) }
          }
        }
      } catch (_: Throwable) {
      }
    }
    return roots.toList()
  }

  fun walk(roots: Iterable<View>, maxNodes: Int, visitor: (View) -> Unit) {
    var budget = maxNodes
    fun visit(view: View) {
      if (--budget < 0) return
      visitor(view)
      if (view is ViewGroup) {
        for (i in 0 until view.childCount) {
          if (budget <= 0) break
          visit(view.getChildAt(i))
        }
      }
    }
    for (root in roots) {
      if (budget <= 0) break
      visit(root)
    }
  }
}

/** Shared hook handle registry for host icon runtimes; never holds lock across framework calls. */
internal class HostHookRegistry(
  private val xposed: XposedInterface,
  private val idPrefix: String,
) {
  private val handles = mutableListOf<XposedInterface.HookHandle>()
  private val unreplacedOld = java.util.Collections.newSetFromMap(
    java.util.IdentityHashMap<XposedInterface.HookHandle, Boolean>(),
  )

  fun adopt(oldHooks: List<XposedInterface.HookHandle>) {
    synchronized(handles) {
      handles.addAll(oldHooks)
      unreplacedOld.addAll(oldHooks)
    }
  }

  fun replace(method: Method, name: String, hooker: XposedInterface.Hooker) {
    val id = "$idPrefix.$name.v1"
    val old = synchronized(handles) { handles.singleOrNull { it.id == id && it.executable == method } }
    val installed = old?.replaceHook(hooker) ?: xposed.hook(method).setId(id).intercept(hooker)
    synchronized(handles) {
      if (old != null) {
        handles.remove(old)
        unreplacedOld.remove(old)
      }
      handles += installed
    }
  }

  /** Remove any inherited old hook handles that this generation did not replace. */
  fun unhookUnreplaced() {
    val stale = synchronized(handles) { unreplacedOld.toList() }
    for (handle in stale) {
      try { handle.unhook() } catch (_: Throwable) {}
      synchronized(handles) {
        unreplacedOld.remove(handle)
        handles.remove(handle)
      }
    }
  }

  fun unhookAll() {
    for (handle in synchronized(handles) { handles.toList() }) {
      handle.unhook()
      synchronized(handles) {
        handles.remove(handle)
        unreplacedOld.remove(handle)
      }
    }
  }
}
