package os.kei.hyper.home.xposed

import android.content.pm.ApplicationInfo
import android.graphics.drawable.Icon
import android.graphics.drawable.Drawable
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import os.kei.hyper.home.iconpack.validDottedName

/** Only the framework appInfo of the authenticated header consumer can fill a missing frame. */
internal object SystemUiAppIconIdentity {
  fun name(info: ApplicationInfo?, currentUser: Int, customOwner: String?): String? {
    if (info == null || currentUser < 0 || info.uid < 1000 ||
      info.uid / 100000 != currentUser || info.uid % 100000 < 1000) return null
    val name = info.packageName ?: return null
    if (name.length > 240 || !validDottedName(name)) return null
    if (!customOwner.isNullOrEmpty() && customOwner != name) return null
    return name
  }
}

/** Identity-only provenance; never retain notification views, Icons, or native async work. */
internal class SystemUiAppIconBindings {
  private class Token(val name: String, val order: Long)

  class Binding(
    val view: WeakReference<ImageView>,
    val name: String,
    val original: WeakReference<Drawable>? = null,
    var usedSnapshot: Boolean = false,
  )

  private val tokenQueue = ReferenceQueue<Any>()
  private val viewQueue = ReferenceQueue<Any>()
  private val tokens = LinkedHashMap<Any, Token>()
  private val views = LinkedHashMap<Any, Binding>()
  private val tokenProbe = IdentityProbe()
  private val viewProbe = IdentityProbe()
  private var order = 0L

  private fun expunge(queue: ReferenceQueue<Any>, map: LinkedHashMap<Any, *>) {
    while (true) map.remove(queue.poll() ?: break)
  }

  private fun pruneCleared(map: LinkedHashMap<Any, *>) {
    val keys = map.keys.iterator()
    while (keys.hasNext()) {
      if ((keys.next() as IdentityWeakKey<*>).get() == null) keys.remove()
    }
  }

  private fun token(icon: Any): Token? = try {
    tokens[tokenProbe.set(icon)]
  } finally {
    tokenProbe.clear()
  }

  private fun binding(view: ImageView): Binding? = try {
    views[viewProbe.set(view)]
  } finally {
    viewProbe.clear()
  }

  @Synchronized fun remember(icon: Any, name: String) {
    require(icon is Icon || icon is Drawable || icon is Bitmap)
    expunge(tokenQueue, tokens)
    try {
      tokens.remove(tokenProbe.set(icon))
    } finally {
      tokenProbe.clear()
    }
    if (tokens.size >= 96) {
      pruneCleared(tokens)
      if (tokens.size >= 96) tokens.remove(tokens.keys.first())
    }
    tokens[IdentityWeakKey(icon, tokenQueue)] = Token(name, order++)
  }

  @Synchronized fun rememberLoaded(icon: Icon, drawable: Drawable) {
    expunge(tokenQueue, tokens)
    val name = token(icon)?.name ?: return
    remember(drawable, name)
  }

  @Synchronized fun rememberCreated(bitmap: Bitmap, icon: Icon) {
    expunge(tokenQueue, tokens)
    val name = token(bitmap)?.name ?: return
    remember(icon, name)
  }

  @Synchronized fun bindNative(
    view: ImageView,
    cached: Drawable,
    name: String,
    original: Drawable? = null,
  ): Binding? {
    if (view.drawable !== cached) {
      clear(view)
      return null
    }
    remember(cached, name)
    return bind(view, cached, original)
  }

  @Synchronized fun associated(view: ImageView, name: String): Boolean {
    expunge(viewQueue, views)
    return binding(view)?.name == name
  }

  @Synchronized fun bind(view: ImageView, icon: Any?, original: Drawable? = null): Binding? {
    clear(view)
    if (icon == null) return null
    expunge(tokenQueue, tokens)
    val direct = token(icon)
    val bitmap = (icon as? BitmapDrawable)?.bitmap?.let(::token)
    // Preserve the first matching token in insertion order, including re-remembered tokens.
    val source = if (direct == null || bitmap != null && bitmap.order < direct.order) bitmap else direct
    if (source == null) return null
    if (views.size >= 64) {
      pruneCleared(views)
      if (views.size >= 64) {
        val detached = views.entries.firstOrNull { it.value.view.get()?.isAttachedToWindow == false }
        views.remove(detached?.key ?: views.keys.first())
      }
    }
    val key = IdentityWeakKey(view, viewQueue)
    return Binding(key, source.name, original?.let(::WeakReference)).also { views[key] = it }
  }

  @Synchronized fun clear(view: ImageView) {
    expunge(viewQueue, views)
    try {
      views.remove(viewProbe.set(view))
    } finally {
      viewProbe.clear()
    }
  }

  @Synchronized fun current(binding: Binding): ImageView? {
    expunge(viewQueue, views)
    val view = binding.view.get() ?: return null
    return view.takeIf { this.binding(it) === binding }
  }

  @Synchronized fun snapshot(): List<Binding> {
    expunge(viewQueue, views)
    pruneCleared(views)
    return views.values.toList()
  }

  /** A recycled/rebound slot must not receive a stale native async result either. */
  fun afterNative(binding: Binding, native: Runnable, ready: (Binding) -> Unit): Runnable = Runnable {
    if (current(binding) != null) {
      native.run()
      if (current(binding) != null) ready(binding)
    }
  }

  @Synchronized fun clear() {
    tokens.clear()
    views.clear()
    expunge(tokenQueue, tokens)
    expunge(viewQueue, views)
    order = 0
  }
}
