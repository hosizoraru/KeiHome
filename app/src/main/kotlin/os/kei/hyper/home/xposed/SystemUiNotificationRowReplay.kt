package os.kei.hyper.home.xposed

import android.service.notification.StatusBarNotification
import android.os.UserHandle
import android.view.View
import java.lang.ref.WeakReference
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal class SystemUiNotificationRowReplay(
  private val rowType: Class<out View>,
  private val rebind: Method,
  private val currentUser: Int,
  private val ready: () -> Boolean,
  private val onReattached: () -> Unit = {},
  private val limit: Int = 64,
) {
  internal class Row(val view: WeakReference<View>, var iconPackage: String, var pending: Boolean) {
    var rebinding = false
    var awaitingAttach = false

    fun markPending(packageName: String? = null): Boolean {
      if (rebinding || packageName != null && packageName != iconPackage) return false
      pending = true
      return true
    }

    fun remember(name: String, requestReplay: Boolean): Boolean {
      val packageChanged = iconPackage != name
      iconPackage = name
      return packageChanged && requestReplay && markPending()
    }
  }

  // Detached rows are common while the shade is hidden. Requeue once they become
  // visible, even when all cache loads have finished and no notification is reposted.
  private val listener = object : View.OnAttachStateChangeListener {
    override fun onViewAttachedToWindow(v: View) {
      v.removeOnAttachStateChangeListener(this)
      val pending = synchronized(lock) {
        val row = rows.firstOrNull { it.view.get() === v }
        row?.awaitingAttach = false
        !stopped && row?.pending == true
      }
      if (pending) onReattached()
    }

    override fun onViewDetachedFromWindow(v: View) = Unit
  }

  private val lock = Any()
  private val rows = ArrayList<Row>(8)
  @Volatile private var stopped = false

  init {
    require(currentUser >= 0)
    require(limit in 1..256)
    require(rebind.parameterCount == 0 && rebind.returnType == Void.TYPE &&
      !Modifier.isStatic(rebind.modifiers) && rebind.declaringClass.isAssignableFrom(rowType))
  }

  fun remember(
    authenticatedImageView: View, notification: StatusBarNotification,
    iconPackage: String = notification.packageName, pending: Boolean = true,
  ): Boolean = synchronized(lock) {
    if (stopped) return@synchronized false
    val view = rowFor(authenticatedImageView) ?: return@synchronized false
    rememberRowLocked(view, notification, iconPackage, pending)
  }

  fun rememberRow(
    row: View, notification: StatusBarNotification,
    iconPackage: String = notification.packageName, pending: Boolean = true,
  ): Boolean = synchronized(lock) {
    if (stopped || !rowType.isInstance(row)) return@synchronized false
    rememberRowLocked(row, notification, iconPackage, pending)
  }

  private fun rememberRowLocked(
    view: View, notification: StatusBarNotification, iconPackage: String, pending: Boolean,
  ): Boolean {
    rows.removeAll { it.view.get() == null }
    val existing = rows.firstOrNull { it.view.get() === view }
    if (notification.uid < 0 || notification.uid / 100000 != currentUser ||
      notification.user != UserHandle.getUserHandleForUid(notification.uid)) {
      if (existing != null) {
        view.removeOnAttachStateChangeListener(listener)
        rows.remove(existing)
      }
      return false
    }
    if (existing != null) return existing.remember(iconPackage, pending)
    if (rows.size >= limit) {
      val detached = rows.indexOfFirst { !it.rebinding && it.view.get()?.isAttachedToWindow == false }
      if (detached < 0) return false
      rows.removeAt(detached).view.get()?.removeOnAttachStateChangeListener(listener)
    }
    rows.add(Row(WeakReference(view), iconPackage, pending))
    return pending
  }

  fun replay(): Int {
    val snapshot = synchronized(lock) {
      if (stopped) return 0
      rows.toList()
    }
    if (!ready()) return 0
    var count = 0
    for (entry in snapshot) {
      val row = synchronized(lock) {
        if (stopped) return count
        if (!entry.pending || entry.rebinding) return@synchronized null
        val view = entry.view.get() ?: return@synchronized null
        if (!view.isAttachedToWindow) {
          if (!entry.awaitingAttach) {
            view.addOnAttachStateChangeListener(listener)
            entry.awaitingAttach = true
          }
          return@synchronized null
        }
        if (entry.awaitingAttach) {
          view.removeOnAttachStateChangeListener(listener)
          entry.awaitingAttach = false
        }
        entry.pending = false
        entry.rebinding = true
        view
      } ?: continue
      try {
        rebind.invoke(row)
      } catch (error: InvocationTargetException) {
        throw error.targetException
      } finally {
        synchronized(lock) { entry.rebinding = false }
      }
      count++
    }
    return count
  }

  fun markPending(packageName: String? = null) = synchronized(lock) {
    if (stopped) return@synchronized
    rows.removeAll { it.view.get() == null }
    rows.forEach { it.markPending(packageName) }
  }

  fun clear() = synchronized(lock) {
    stopped = true
    rows.forEach { it.view.get()?.removeOnAttachStateChangeListener(listener) }
    rows.clear()
  }

  private fun rowFor(view: View): View? {
    var parent = view.parent
    repeat(12) {
      val candidate = parent as? View ?: return null
      if (rowType.isInstance(candidate)) return candidate
      parent = candidate.parent
    }
    return null
  }
}
