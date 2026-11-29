package os.kei.hyper.home.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method

/**
 * Thread-safe API 102 hook registry for SystemUI.
 * Never holds its monitor across framework `hook()`/`replaceHook()` calls, deduplicates
 * concurrent installs per `(Method, id)`, and neutralizes retired hooks from prior generations.
 */
internal class SystemUiHookRegistry(
  private val installHook: (Method, String, XposedInterface.Hooker) -> XposedInterface.HookHandle,
  private val replaceHook: (XposedInterface.HookHandle, XposedInterface.Hooker) -> XposedInterface.HookHandle =
    { previous, hooker -> previous.replaceHook(hooker) },
) {
  constructor(xposed: XposedInterface) : this(
    installHook = { method, id, hooker -> xposed.hook(method).setId(id).intercept(hooker) },
  )

  private val handles = mutableListOf<XposedInterface.HookHandle>()
  private val installing = mutableSetOf<Pair<Method, String>>()
  private val pendingNeutralization = linkedMapOf<Pair<Method, String>, String>()

  fun adoptOldHooks(oldHooks: List<XposedInterface.HookHandle>) {
    synchronized(handles) {
      handles.addAll(oldHooks)
      oldHooks.filter { isOwnedHookId(it.id) }.forEach { old ->
        val method = old.executable as? Method ?: return@forEach
        val id = requireNotNull(old.id)
        pendingNeutralization[method to id] = "retired hook $id@${System.identityHashCode(method)}"
      }
    }
  }

  fun pendingNeutralizationCount(): Int = synchronized(handles) { pendingNeutralization.size }

  fun neutralizeRetired(hostInitialization: SystemUiInitialization) {
    val pending = synchronized(handles) { pendingNeutralization.toMap() }
    pending.forEach { (target, feature) ->
      hostInitialization.run(feature) {
        if (synchronized(handles) { target !in pendingNeutralization }) return@run true
        replace(target.first, target.second, XposedInterface.Hooker { chain -> chain.proceed() })
        synchronized(handles) { target !in pendingNeutralization }
      }
    }
  }

  fun replace(method: Method, id: String, hooker: XposedInterface.Hooker) {
    val key = method to id
    val previous = synchronized(handles) {
      if (!installing.add(key)) return
      handles.singleOrNull { it.id == id && it.executable == method }
    }
    try {
      // Hook publication belongs to the framework; do not hold our handle monitor.
      val installed = if (previous == null) installHook(method, id, hooker)
      else replaceHook(previous, hooker)
      synchronized(handles) {
        handles.remove(previous)
        handles += installed
        pendingNeutralization.remove(key)
      }
    } finally {
      synchronized(handles) { installing.remove(key) }
    }
  }

  companion object {
    fun isOwnedHookId(id: String?): Boolean =
      id?.startsWith("keihome.systemui.") == true || id?.startsWith(SYSTEM_UI_APP_ICON_HOOK_ID) == true
  }
}
