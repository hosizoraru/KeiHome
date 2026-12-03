package os.kei.hyper.home.xposed

import android.content.pm.ApplicationInfo
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipFile
import org.json.JSONObject
import org.luckypray.dexkit.annotations.DexKitExperimentalApi
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.util.DexSignUtil
import org.luckypray.dexkit.wrap.DexMethod

/** Host method roles, resolved from the installed DEX; no OEM version or obfuscated member table. */
internal class ThemeImportProfile private constructor(private val methods: Map<String, Method>) {
  operator fun get(role: String): Method = methods.getValue(role)

  companion object {
    private const val PREFIX = "com.android.thememanager."
    private const val IDENTITY_PREFIX = "theme-import-roles-v3:"
    private val DEX_ENTRY = Regex("classes(?:[0-9]+)?\\.dex")
    private val roles = setOf("rights", "downloadRights", "apply", "detailReady", "validate", "parent", "inner", "registry",
      "iconContext", "controllerManager", "lookup", "appContext", "removeObserver")

    fun resolve(loader: ClassLoader, info: ApplicationInfo): ThemeImportProfile {
      require(info.packageName == ThemeIconImportRuntime.PACKAGE_NAME && info.uid == android.os.Process.myUid())
      val directory = File(info.dataDir, "code_cache/keihome-theme-profile")
      directory.mkdirs()
      check(directory.isDirectory) { "Cannot create Themes profile cache directory" }
      val started = System.nanoTime()
      return resolveInstalled(loader, File(info.sourceDir), directory).also {
        android.util.Log.i("KeiHomeThemeProfile", "Loaded ${roles.size} method roles in ${(System.nanoTime() - started) / 1_000_000}ms")
      }
    }

    internal fun resolveInstalled(loader: ClassLoader, apk: File, directory: File,
      stamp: (File) -> String = ::dexStamp,
      inspectRoles: (String, File) -> Map<String, String> = ::inspect): ThemeImportProfile {
      val path = apk.canonicalPath
      val length = apk.length()
      val modified = apk.lastModified()
      val index = File(directory, "fast-identity-v1.json")
      val fast = runCatching {
        val record = readCache(index)
        require(length > 0 && modified > 0 && record.getString("canonicalPath") == path &&
          record.getLong("apkLength") == length && record.getLong("apkLastModified") == modified)
        val identity = record.getString("identity")
        require(identity.startsWith("$IDENTITY_PREFIX$path:"))
        val key = cacheKey(identity)
        require(record.getString("cacheKey") == key)
        restore(directory, key, identity, loader)
      }.getOrNull()
      if (fast != null) return fast

      val identity = "$IDENTITY_PREFIX$path:${stamp(apk)}"
      val key = cacheKey(identity)
      val profile = restore(directory, key, identity, loader) ?: run {
        val proof = inspectRoles(apk.path, directory)
        val resolved = reflect(loader, proof)
        val data = JSONObject().put("identity", identity).put("roles", JSONObject(proof))
        writeCacheAtomically(File(directory, "$key.json"), data)
        resolved
      }
      val record = JSONObject().put("canonicalPath", path).put("apkLength", length)
        .put("apkLastModified", modified).put("cacheKey", key).put("identity", identity)
      writeCacheAtomically(index, record)
      return profile
    }

    private fun dexStamp(apk: File): String = ZipFile(apk).use { zip ->
      zip.entries().asSequence().filter { DEX_ENTRY.matches(it.name) || it.name == "AndroidManifest.xml" }
        .sortedBy { it.name }.joinToString { "${it.name}:${it.size}:${it.crc}" }.also { require(it.isNotEmpty()) }
    }

    private fun cacheKey(identity: String) = MessageDigest.getInstance("SHA-256")
      .digest(identity.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun readCache(file: File): JSONObject {
      require(file.isFile && file.length() in 1..32768)
      val bytes = file.inputStream().use { it.readNBytes(32769) }
      require(bytes.size <= 32768)
      return JSONObject(bytes.toString(Charsets.UTF_8))
    }

    private fun restore(directory: File, key: String, identity: String, loader: ClassLoader) = runCatching {
      val root = readCache(File(directory, "$key.json"))
      require(root.getString("identity") == identity)
      val data = root.getJSONObject("roles")
      require(data.keys().asSequence().toSet() == roles)
      reflect(loader, roles.associateWith { data.getString(it) })
    }.getOrNull()

    private fun reflect(loader: ClassLoader, descriptors: Map<String, String>): ThemeImportProfile = ThemeImportProfile(descriptors.mapValues { (_, value) ->
        val signature = DexMethod(value)
        val owner = Class.forName(signature.className, false, loader)
        fun type(name: String): Class<*> = when (name) {
          "boolean" -> Boolean::class.javaPrimitiveType!!
          "int" -> Int::class.javaPrimitiveType!!
          "long" -> Long::class.javaPrimitiveType!!
          else -> Class.forName(name, false, loader)
        }
        owner.getDeclaredMethod(signature.name, *signature.paramTypeNames.map(::type).toTypedArray()).also {
          require(DexSignUtil.getDescriptor(it) == value && !Modifier.isNative(it.modifiers))
          it.isAccessible = true
        }
      })

    /** Multi-process safe cache write; cache I/O failure never discards a verified in-memory profile. */
    private fun writeCacheAtomically(target: File, data: JSONObject) {
      val tmp = File(target.parentFile, "${target.name}.${UUID.randomUUID()}.tmp")
      try {
        FileOutputStream(tmp).use { stream ->
          stream.write(data.toString().toByteArray())
          stream.fd.sync()
        }
        if (!tmp.renameTo(target)) {
          tmp.delete()
        }
      } catch (failure: Exception) {
        tmp.delete()
        android.util.Log.w("KeiHomeThemeProfile", "Could not persist Themes profile cache", failure)
      }
    }

    /** DEX-only diagnostics; does not initialize host classes or install hooks. */
    @OptIn(DexKitExperimentalApi::class)
    fun inspect(apkPath: String, cacheDirectory: File): Map<String, String> =
      SystemUiMaterialDexKit.open(apkPath, cacheDirectory).use { dex ->
        dex.setThreadNum(1)
        val resource = PREFIX + "basemodule.resource.model.Resource"
        val context = PREFIX + "ResourceContext"
        val newContext = PREFIX + "basemodule.resource.NewResourceContext"
        val controller = PREFIX + "controller.ThemeController"
        val manager = PREFIX + "controller.ResourceDataManager"
        val inner = PREFIX + "AppInnerContext"
        val registry = PREFIX + "ResourceContextManager"
        val result = linkedMapOf<String, MethodData>()
        fun pick(role: String, owner: String, returns: String, params: List<String>,
          static: Boolean, body: (MethodData) -> Boolean = { true }): MethodData {
          val candidates = dex.findMethod { matcher { declaredClass = owner; returnType = returns; paramTypes(params) } }
          check(candidates.size <= 64) { "Themes $role candidate budget exceeded" }
          val matches = candidates.filter { Modifier.isStatic(it.modifiers) == static && body(it) }
          check(matches.size == 1) { "Themes $role: expected one verified role; found ${matches.size}" }
          return matches.single().also { result[role] = it }
        }
        val rights = pick("rights", PREFIX + "module.detail.util.ResourceRightsHelper", "miui.drm.DrmManager\$DrmResult",
          listOf(context, controller, PREFIX + "controller.online.DrmService", resource), true) {
          it.invokes.any { call -> call.className == PREFIX + "controller.online.DrmService" && call.returnTypeName == "miui.drm.DrmManager\$DrmResult" }
        }
        pick("downloadRights", PREFIX + "controller.online.DrmService",
          PREFIX + "controller.online.DrmService\$GettingRightsResponse",
          listOf(resource, "int", "java.lang.String", "boolean"), false) {
          it.invokes.any { call ->
            call.className == PREFIX + "controller.online.DrmService\$GettingRightsResponse" && call.name == "<init>"
          }
        }
        pick("apply", PREFIX + "module.detail.util.ResourceApplyHelper", "void",
          listOf("android.app.Activity", "java.lang.String", resource, "int", "int", "boolean",
            "androidx.lifecycle.MutableLiveData", "boolean", "boolean", "boolean", "boolean"), true) {
          "spwallpaper" in it.usingStrings && it.invokes.any { call -> call.className == PREFIX + "util.ThemeApplyUtils" }
        }
        pick("removeObserver", "androidx.lifecycle.LiveData", "void", listOf("androidx.lifecycle.Observer"), false) {
          "removeObserver" in it.usingStrings && "observeForever" !in it.usingStrings
        }
        pick("detailReady", PREFIX + "module.detail.view.ThemeDetailActivity", "void", listOf(resource, "java.lang.String", "boolean"), false) {
          it.usingStrings.containsAll(listOf("REQUEST_APPLY_EVENT", "REQUEST_BUY_EVENT", "is_local"))
        }
        pick("validate", PREFIX + "util.ApplyValidateThemeTask", "android.util.Pair",
          listOf("android.content.Context", "java.lang.String", "java.lang.String"), false) {
          "validate theme in " in it.usingStrings && it.invokes.any { call -> call.className == "miui.drm.DrmManager" && call.name == "isLegal" }
        }
        val parent = pick("parent", PREFIX + "basemodule.resource.ResourceHelper", resource, listOf(resource, newContext), true) {
          it.invokes.any { call -> call.className == resource && call.name == "getParentResources" }
        }
        check(rights.invokes.any { it.descriptor == parent.descriptor }) { "Themes rights/parent graph mismatch" }
        pick("inner", inner, inner, emptyList(), true)
        pick("registry", inner, registry, emptyList(), false)
        pick("iconContext", registry, context, listOf("java.lang.String"), false) {
          it.invokes.any { call -> call.className == context && call.name == "setNewResourceContext" }
        }
        val controllerManager = pick("controllerManager", controller, manager, emptyList(), false)
        check(rights.invokes.any { it.descriptor == controllerManager.descriptor }) { "Themes controller graph mismatch" }
        val lookupCandidates = dex.findMethod {
          matcher { declaredClass = PREFIX + "controller.MemoryDataManager"; returnType = resource; paramTypes("java.lang.String") }
        }.filter { candidate ->
          !Modifier.isStatic(candidate.modifiers) &&
            candidate.invokes.any { call -> call.className == "java.util.Map" && call.name == "get" } &&
            candidate.usingFields.any { use -> use.field.typeName == "java.util.Map" }
        }.mapNotNull { candidate ->
          dex.findMethod { matcher { declaredClass = manager; name = candidate.name; returnType = resource; paramTypes("java.lang.String") } }
            .singleOrNull()
        }
        check(lookupCandidates.size <= 64) { "Themes lookup candidate budget exceeded" }
        val viewLocalMatches = lookupCandidates.filter { baseMethod ->
          baseMethod.callers.any { caller ->
            caller.className == PREFIX + "module.detail.view.ThemeDetailActivity" &&
              "ViewLocalResource" in caller.usingStrings
          }
        }
        check(viewLocalMatches.size <= 1) { "Themes lookup: ambiguous ViewLocalResource callers (${viewLocalMatches.size})" }
        val lookupMatches = if (viewLocalMatches.isNotEmpty()) viewLocalMatches else lookupCandidates.filter { baseMethod ->
          baseMethod.callers.any { caller ->
            caller.invokes.any { call -> call.className == resource && call.name == "getLocalId" }
          }
        }
        check(lookupMatches.size == 1) { "Themes lookup: expected one verified role; found ${lookupMatches.size}" }
        result["lookup"] = lookupMatches.single()
        pick("appContext", PREFIX + "basemodule.context.AppContextManager", "android.content.Context", emptyList(), true)
        check(result.keys == roles)
        result.mapValues { it.value.descriptor }
      }
  }
}
