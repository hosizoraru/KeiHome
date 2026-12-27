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
import org.luckypray.dexkit.query.matchers.MethodMatcher
import org.luckypray.dexkit.result.MethodData
import org.luckypray.dexkit.util.DexSignUtil

/** Host method roles, resolved from the installed DEX; no OEM version or obfuscated member table. */
internal class ThemeImportProfile private constructor(private val methods: Map<String, Method>) {
  operator fun get(role: String): Method = methods.getValue(role)

  // Use loadClass (equivalent to Class.forName(name, false, loader) on ART PathClassLoader) so R8
  // does not rewrite literal Class.forName("androidx.lifecycle.LiveData") to KeiHome's own class.
  fun verifyContract(loader: ClassLoader) = HostContract(this, loader::loadClass)

  /** Resolve every host dependency before the first hook can run. */
  class HostContract internal constructor(val profile: ThemeImportProfile, resolve: (String) -> Class<*>) {
    private val string = String::class.java
    private val int = Integer.TYPE
    private val bool = java.lang.Boolean.TYPE
    private val rights = profile["rights"].parameterTypes.also { require(it.size == 4) }
    val resourceClass = resolve(RESOURCE)
    val relatedClass = resolve(PREFIX + "basemodule.resource.model.RelatedResource")
    val resourceContextClass = rights[0]
    val newResourceContextMethod = resourceContextClass.getMethod("getNewResourceContext").apply { isAccessible = true }
    val resourceCodeMethod = resourceContextClass.getMethod("getResourceCode").apply { isAccessible = true }
    val localIdMethod = resourceClass.getMethod("getLocalId").apply { isAccessible = true }
    val applyMethod = profile["apply"]
    val removeObserver = profile["removeObserver"]
    val observerType = removeObserver.parameterTypes.single()
    private val live = applyMethod.parameterTypes.also { require(it.size == 11) }[6]
    private val status = resolve(PREFIX + "router.app.entity.ThemeStatus")

    init {
      fun verify(role: String, static: Boolean, owner: Class<*>?, result: Class<*>, vararg params: Class<*>) {
        val method = profile[role]
        require(Modifier.isStatic(method.modifiers) == static && (owner == null || method.declaringClass == owner) &&
          method.returnType == result && method.parameterTypes.contentEquals(params)) { "Themes $role signature" }
      }
      val controller = rights[1]
      val service = rights[2]
      val inner = profile["inner"].declaringClass
      val registry = profile["iconContext"].declaringClass
      val manager = profile["lookup"].declaringClass
      val detail = resolve(DETAIL)
      val liveBase = resolve(LIVE_DATA)
      val resolver = resolve(PREFIX + "model.ResourceResolver")
      val response = profile["downloadRights"].returnType
      val newContext = newResourceContextMethod.returnType
      require(listOf(
        resourceContextClass, controller, service, newContext, response, manager, registry, inner,
        detail, relatedClass, status, live, liveBase, observerType, resolver,
      ).all { it.classLoader === resourceClass.classLoader && !it.isPrimitive })
      require(manager != resourceContextClass && android.app.Activity::class.java.isAssignableFrom(detail))
      require(!Modifier.isStatic(newResourceContextMethod.modifiers))
      require(listOf(resourceCodeMethod, localIdMethod).all { !Modifier.isStatic(it.modifiers) && it.returnType == string })
      require(observerType.isInterface && live != liveBase && liveBase.isAssignableFrom(live))
      verify("rights", true, null, resolve(DRM_RESULT), resourceContextClass, controller, service, resourceClass)
      verify("downloadRights", false, service, response, resourceClass, int, string, bool)
      verify("parent", true, null, resourceClass, resourceClass, newContext)
      verify("controllerManager", false, controller, manager)
      verify("lookup", false, manager, resourceClass, string)
      verify("apply", true, null, Void.TYPE, android.app.Activity::class.java, string, resourceClass,
        int, int, bool, live, bool, bool, bool, bool)
      verify("removeObserver", false, liveBase, Void.TYPE, observerType)
      verify("detailReady", false, detail, Void.TYPE, resourceClass, string, bool)
      verify("validate", false, null, android.util.Pair::class.java, android.content.Context::class.java, string, string)
      verify("inner", true, inner, inner)
      verify("registry", false, inner, registry)
      verify("iconContext", false, registry, resourceContextClass, string)
      verify("appContext", true, null, android.content.Context::class.java)
    }

    private fun Class<*>.constructor(vararg params: Class<*>) =
      getDeclaredConstructor(*params).apply { isAccessible = true }

    val themeControllerConstructor = rights[1].constructor(resourceContextClass)
    val resourceResolverConstructor = resolve(PREFIX + "model.ResourceResolver").constructor(resourceClass, resourceContextClass)
    val downloadResponseConstructor = profile["downloadRights"].returnType.constructor(int)
    val themeStatusConstructor = status.constructor(string)
    val statusField = status.getDeclaredField("status").apply {
      require(type == int && !Modifier.isStatic(modifiers))
      isAccessible = true
    }
    val liveDataConstructor = live.constructor(Any::class.java)
    val liveDataObserveMethod = removeObserver.declaringClass.declaredMethods.single {
      val p = it.parameterTypes
      !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic && it.returnType == Void.TYPE &&
        p.size == 2 && p[0].isAssignableFrom(profile["detailReady"].declaringClass) && p[1] == observerType
    }.apply { isAccessible = true }
    val observerOnChangedMethod = observerType.methods.filter {
      Modifier.isAbstract(it.modifiers) && !Modifier.isStatic(it.modifiers)
    }.single().also {
      require(it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(Any::class.java))) {
        "Themes observer signature"
      }
    }
  }

  companion object {
    private const val PREFIX = "com.android.thememanager."
    private const val RESOURCE = PREFIX + "basemodule.resource.model.Resource"
    private const val DETAIL = PREFIX + "module.detail.view.ThemeDetailActivity"
    private const val LIVE_DATA = "androidx.lifecycle.LiveData"
    private const val DRM_RESULT = "miui.drm.DrmManager\$DrmResult"
    private const val IDENTITY_PREFIX = "theme-import-roles-v4:"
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
      inspectRoles: (String, File) -> Map<String, String> = ::inspect,
      validateContract: (ThemeImportProfile) -> Unit = { it.verifyContract(loader) }): ThemeImportProfile {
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
        restore(directory, key, identity, loader, validateContract)
      }.getOrNull()
      if (fast != null) return fast

      val identity = "$IDENTITY_PREFIX$path:${stamp(apk)}"
      val key = cacheKey(identity)
      val profile = restore(directory, key, identity, loader, validateContract) ?: run {
        val proof = inspectRoles(apk.path, directory)
        val resolved = reflect(loader, proof).also(validateContract)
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

    private fun restore(
      directory: File,
      key: String,
      identity: String,
      loader: ClassLoader,
      validateContract: (ThemeImportProfile) -> Unit,
    ) = runCatching {
      val root = readCache(File(directory, "$key.json"))
      require(root.getString("identity") == identity)
      val data = root.getJSONObject("roles")
      require(data.keys().asSequence().toSet() == roles)
      reflect(loader, roles.associateWith { data.getString(it) }).also(validateContract)
    }.getOrNull()

    internal fun reflect(loader: ClassLoader, descriptors: Map<String, String>): ThemeImportProfile {
      require(descriptors.keys == roles)
      return ThemeImportProfile(descriptors.mapValues { (_, value) ->
        HostDescriptorReflector.resolveMethod(value, loader, accessible = true, exactOwner = true).also {
          require(DexSignUtil.getDescriptor(it) == value && !Modifier.isNative(it.modifiers) &&
            it.declaringClass.classLoader === loader)
        }
      })
    }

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
        val string = "java.lang.String"
        val detailUtil = PREFIX + "module.detail.util"
        val applyInfo = PREFIX + "detail.theme.model.ApplyThemeInfo"
        val result = linkedMapOf<String, MethodData>()
        fun <T> List<T>.bounded(role: String): List<T> = also {
          check(size <= 64) { "Themes $role candidates: $size" }
        }
        fun pick(role: String, candidates: List<MethodData>, verify: (MethodData) -> Boolean = { true }): MethodData {
          val matches = candidates.distinctBy { it.descriptor }.bounded(role).filter(verify)
          check(matches.size == 1) { "Themes $role matches: ${matches.size}" }
          return matches.single().also { result[role] = it }
        }
        fun MethodData.static() = Modifier.isStatic(modifiers)
        fun MethodData.calls(owner: String, method: String, vararg params: String) = invokes.any {
          it.className == owner && it.name == method && it.paramTypeNames == params.toList()
        }
        fun MethodData.lookupShape() = !static() && returnTypeName == RESOURCE && paramTypeNames == listOf(string)
        fun inPackage(pkg: String, static: Boolean, shape: MethodMatcher.() -> Unit) =
          dex.findMethod {
            searchPackages(pkg)
            matcher {
              if (static) modifiers = Modifier.STATIC
              shape()
            }
          }.filter { it.className.substringBeforeLast('.') == pkg && it.static() == static }

        val rights = pick("rights", inPackage(detailUtil, true) {
          returnType = DRM_RESULT
          paramTypes(null, null, null, RESOURCE)
        }) {
          val p = it.paramTypeNames
          p.take(3).all { name -> name.startsWith(PREFIX) } &&
            it.invokes.any { call -> call.className == p[2] && call.returnTypeName == DRM_RESULT } &&
            it.calls(p[0], "getNewResourceContext")
        }
        val (context, controller, service) = rights.paramTypeNames
        val newContext = rights.invokes.filter {
          it.className == context && it.name == "getNewResourceContext" && it.paramTypeNames.isEmpty()
        }.map { it.returnTypeName }.distinct().single()
        pick("downloadRights", dex.findMethod {
          matcher { declaredClass = service; paramTypes(RESOURCE, "int", string, "boolean") }
        }.filter { !it.static() && it.returnTypeName.startsWith(PREFIX) }) {
          it.calls(it.returnTypeName, "<init>", "int")
        }
        pick("parent", rights.invokes.filter {
          it.static() && it.className.startsWith(PREFIX) && it.returnTypeName == RESOURCE &&
            it.paramTypeNames == listOf(RESOURCE, newContext)
        }) { it.calls(RESOURCE, "getParentResources") }
        val manager = pick("controllerManager", rights.invokes.filter {
          !it.static() && it.className == controller && it.paramTypeNames.isEmpty() &&
            it.returnTypeName.startsWith(PREFIX) && it.returnTypeName != context
        }) { dex.getClassData(it.returnTypeName)?.methods?.any { method -> method.lookupShape() } == true }.returnTypeName

        val apply = pick("apply", inPackage(detailUtil, true) {
          returnType = "void"
          paramTypes("android.app.Activity", string, RESOURCE, "int", "int", "boolean", null,
            "boolean", "boolean", "boolean", "boolean")
        }) {
          "spwallpaper" in it.usingStrings && it.calls(applyInfo, "<init>") && it.calls(applyInfo, "getRelatedCodeSet") &&
            generateSequence(dex.getClassData(it.paramTypeNames[6])?.superClass) { cls -> cls.superClass }
              .any { cls -> cls.name == LIVE_DATA }
        }
        pick("removeObserver", dex.findMethod {
          matcher { declaredClass = LIVE_DATA; returnType = "void"; paramCount = 1 }
        }.filterNot { it.static() }) {
          "removeObserver" in it.usingStrings && "observeForever" !in it.usingStrings &&
            Modifier.isInterface(dex.getClassData(it.paramTypeNames.single())?.modifiers ?: 0)
        }
        pick("detailReady", dex.findMethod {
          matcher { declaredClass = DETAIL; returnType = "void"; paramTypes(RESOURCE, string, "boolean") }
        }.filterNot { it.static() }) {
          it.usingStrings.containsAll(listOf("REQUEST_APPLY_EVENT", "REQUEST_BUY_EVENT", "is_local"))
        }
        pick("validate", inPackage(PREFIX + "util", false) {
          returnType = "android.util.Pair"
          paramTypes("android.content.Context", string, string)
        }) {
          "validate theme in " in it.usingStrings &&
            it.invokes.any { call -> call.className == "miui.drm.DrmManager" && call.name == "isLegal" }
        }
        val registry = pick("iconContext", apply.invokes.filter {
          !it.static() && it.returnTypeName == context && it.paramTypeNames == listOf(string)
        }) { it.calls(context, "setNewResourceContext", newContext) }.className
        val inner = pick("registry", apply.invokes.filter {
          !it.static() && it.className.startsWith(PREFIX) && it.returnTypeName == registry && it.paramTypeNames.isEmpty()
        }).className
        pick("inner", apply.invokes.filter {
          it.static() && it.className == inner && it.returnTypeName == inner && it.paramTypeNames.isEmpty()
        })

        val base = dex.getClassData(manager)?.methods.orEmpty().filter { it.lookupShape() }.bounded("lookup")
        val names = base.map { it.name }.toSet()
        val overrides = dex.findClass { matcher { superClass = manager } }.bounded("lookup")
          .flatMap { it.methods }.filter { it.name in names && it.lookupShape() }.bounded("lookup")
          .filter { method ->
            method.invokes.any { it.className == "java.util.Map" && it.name == "get" } &&
              method.usingFields.any { use ->
                val typeName = use.field.typeName
                (typeName.startsWith("java.util.") && typeName.endsWith("Map")) ||
                  typeName == "android.util.ArrayMap"
              }
          }.map { it.name }.toSet()
        val candidates = base.filter { it.name in overrides }
        val viewed = dex.getClassData(DETAIL)?.methods.orEmpty().asSequence()
          .filter { "ViewLocalResource" in it.usingStrings }
          .flatMap { it.invokes }.map { it.descriptor }.toSet()
        val direct = candidates.filter { it.descriptor in viewed }
        pick("lookup", direct.ifEmpty {
          candidates.filter { method -> method.callers.any { it.calls(RESOURCE, "getLocalId") } }
        })
        pick("appContext", inPackage(PREFIX + "basemodule.context", true) {
          returnType = "android.content.Context"
          paramCount = 0
        })
        check(result.keys == roles)
        result.mapValues { it.value.descriptor }
      }
  }
}
