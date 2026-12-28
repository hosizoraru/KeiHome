package os.kei.hyper.home.xposed

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import java.lang.reflect.InvocationTargetException
import org.json.JSONArray
import org.json.JSONObject

/** Local transport only. The UID-gated dispatcher owns this Binder and never forwards delete. */
internal class GlobalThemePcAdapter(private val contract: ThemeImportProfile.HostContract) : Binder() {
  private val profile = contract.profile
  private val importLock = Any()

  override fun getInterfaceDescriptor(): String = ThemePcBridge.PC_DESCRIPTOR

  override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
    val identity = clearCallingIdentity()
    try {
      requireNotNull(reply)
      if (code == IBinder.INTERFACE_TRANSACTION) {
        reply.writeString(ThemePcBridge.PC_DESCRIPTOR)
        return true
      }
      if (code != 2 && code != 5 && code != 6) return false
      data.enforceInterface(ThemePcBridge.PC_DESCRIPTOR)
      val value = data.readString()
      val id = if (code == 6) data.readString() else null
      val result = request(code, value, id)
      reply.writeNoException()
      reply.writeString(result.toString())
      return true
    } finally {
      restoreCallingIdentity(identity)
    }
  }

  internal fun request(code: Int, value: String?, id: String? = null): JSONObject = try {
    val result = JSONObject().put("code", "1")
    when (code) {
      2 -> synchronized(importLock) {
        check(!Thread.currentThread().isInterrupted)
        val stage = checkedImportStage(requireNotNull(value))
        importStage(stage.path)
      }
      5 -> {
        require(value == "Icon")
        val ctx = requireNotNull(contract.contextFor("icons"))
        val manager = contract.manager(contract.controller(ctx))
        // The host returns its own mutable list. Never iterate it outside the manager monitor.
        val snapshot = synchronized(manager) {
          ArrayList(profile["listLocal"].invoke(manager, false, false, false) as List<*>)
        }
        val items = snapshot.filterNotNull()
        check(items.size <= 700) { "Unexpected native Icon inventory size: ${items.size}" }
        val rows = JSONArray()
        for (resource in items) {
          val localId = contract.localIdMethod.invoke(resource) as? String ?: continue
          val parent = contract.parentOf(resource, ctx)
          rows.put(JSONObject().put("localId", localId)
            .put("name", contract.title!!.invoke(resource) ?: "")
            .put("hash", contract.hash!!.invoke(resource) ?: "")
            .put("parentHash", parent?.let { contract.hash.invoke(it) } ?: ""))
        }
        result.put("value", JSONObject().put("localResources", rows))
      }
      6 -> synchronized(importLock) {
        require(value == "Icon" && !id.isNullOrBlank() && id.length <= 128)
        val ctx = requireNotNull(contract.contextFor("icons"))
        val resource = requireNotNull(contract.lookup(ctx, id))
        require(contract.localIdMethod.invoke(resource) == id)
        val icons = contract.manager(contract.controller(ctx))
        val theme = contract.manager(contract.controller(requireNotNull(contract.contextFor("theme"))))
        try {
          check(profile["deleteLocal"].invoke(icons, listOf(resource), false) == true)
        } finally {
          // Native delete leaves the ID index stale. Async refresh races the next lookup.
          refresh(icons, theme)
        }
      }
      else -> error("Unsupported local operation")
    }
    result
  } catch (failure: Exception) {
    val root = (failure as? InvocationTargetException)?.targetException ?: failure
    if (root is Error) throw root
    if (root is InterruptedException) Thread.currentThread().interrupt()
    val detail = root.message?.takeIf { it.isNotBlank() } ?: root.javaClass.simpleName
    JSONObject().put("code", "0").put("msg", detail)
  }

  internal fun importStage(path: String) {
    val ctx = requireNotNull(contract.contextFor("theme"))
    val controller = contract.controller(ctx)
    val theme = contract.manager(controller)
    val icons = contract.manager(contract.controller(requireNotNull(contract.contextFor("icons"))))
    val importer = contract.importerConstructor!!.newInstance(ctx)
    profile["importerSetController"].invoke(importer, controller)
    val resource = contract.importResource(path)
    check(!Thread.currentThread().isInterrupted)
    try {
      // Native g.E(Resource) returns an optional user notice (null on normal imports) and
      // populates the generated parent localId directly on the supplied Resource instance.
      profile["importerRun"].invoke(importer, resource)
      val importedId = contract.localIdMethod.invoke(resource) as? String
      check(!importedId.isNullOrEmpty()) { "Themes importer left no local ID on resource" }
    } finally {
      refresh(theme, icons)
    }
  }

  private fun refresh(first: Any, second: Any) {
    val list = profile["listLocal"]
    try {
      list.invoke(first, true, false, false)
    } finally {
      list.invoke(second, true, false, false)
    }
  }
}
