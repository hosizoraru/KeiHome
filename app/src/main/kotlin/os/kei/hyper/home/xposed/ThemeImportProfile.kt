package os.kei.hyper.home.xposed

import android.app.Activity
import android.content.Context
import android.content.Intent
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
import os.kei.hyper.home.status.IconPackImportProtocol

internal enum class ThemeImportFamily { CN_PC, GLOBAL }

/** Host method roles, resolved from the installed DEX; no OEM version or obfuscated member table. */
internal class ThemeImportProfile private constructor(val family: ThemeImportFamily, private val methods: Map<String, Method>) {
  operator fun get(role: String): Method = methods.getValue(role)

  // Use loadClass (equivalent to Class.forName(name, false, loader) on ART PathClassLoader) so R8
  // does not rewrite literal Class.forName("androidx.lifecycle.LiveData") to KeiHome's own class.
  fun verifyContract(loader: ClassLoader) = HostContract(this, loader::loadClass)

  /** Resolve every host dependency before the first hook can run. */
  class HostContract internal constructor(val profile: ThemeImportProfile, resolve: (String) -> Class<*>) {
    private val string = String::class.java
    private val int = Integer.TYPE
    private val bool = java.lang.Boolean.TYPE
    val family = profile.family
    private val global = family == ThemeImportFamily.GLOBAL
    private val rights = profile["rights"].parameterTypes.also { require(it.size == if (global) 3 else 4) }
    val resourceClass = resolve(RESOURCE)
    val relatedClass = resolve(PREFIX + "basemodule.resource.model.RelatedResource")
    val resourceContextClass = rights[0]
    private val newResourceContextMethod = if (global) null else
      resourceContextClass.getMethod("getNewResourceContext").apply { isAccessible = true }
    val resourceCodeMethod = resourceContextClass.getMethod("getResourceCode").apply { isAccessible = true }
    val localIdMethod = resourceClass.getMethod("getLocalId").apply { isAccessible = true }
    val applyMethod = profile[if (global) "applyDirect" else "apply"]
    val removeObserver = profile["removeObserver"]
    val observerType = removeObserver.parameterTypes.single()
    private val live = applyMethod.parameterTypes.also {
      require(it.size == if (global) 6 else 11)
    }[if (global) 5 else 6]
    private val status = if (global) null else resolve(PREFIX + "router.app.entity.ThemeStatus")
    private val detail = resolve(if (global) GLOBAL_DETAIL else DETAIL)
    private val resolver = resolve(PREFIX + if (global) "basemodule.model.ResourceResolver" else "model.ResourceResolver")
    private val info = if (global) resolve(GLOBAL_INFO) else null

    init {
      fun verify(role: String, static: Boolean, owner: Class<*>?, result: Class<*>, vararg params: Class<*>) {
        val method = profile[role]
        require(Modifier.isStatic(method.modifiers) == static && (owner == null || method.declaringClass == owner) &&
          method.returnType == result && method.parameterTypes.contentEquals(params)) { "Themes $role signature" }
      }
      val controller = if (global) profile["controllerFactory"].returnType else rights[1]
      val service = rights[if (global) 1 else 2]
      val inner = profile["inner"].declaringClass
      val registry = profile["iconContext"].declaringClass
      val manager = profile["lookup"].declaringClass
      val liveBase = if (global) requireNotNull(live.superclass) else resolve(LIVE_DATA)
      val response = profile["downloadRights"].returnType
      val newContext = newResourceContextMethod?.returnType ?: resourceContextClass
      require(listOfNotNull(
        resourceContextClass, controller, service, newContext, response, manager, registry, inner,
        detail, relatedClass, status, live, liveBase, observerType, resolver, info,
      ).all { it.classLoader === resourceClass.classLoader && !it.isPrimitive })
      require(manager != resourceContextClass && Activity::class.java.isAssignableFrom(detail))
      require(listOf(resourceCodeMethod, localIdMethod).all { !Modifier.isStatic(it.modifiers) && it.returnType == string })
      require(observerType.isInterface && live != liveBase && liveBase.isAssignableFrom(live))
      if (global) {
        require(resourceContextClass == resolve(GLOBAL_CONTEXT))
        verify("rights", true, null, resolve(DRM_RESULT), resourceContextClass, service, resourceClass)
        verify("downloadRights", false, service, response, resourceClass, Map::class.java)
        verify("controllerFactory", false, registry, controller, resourceContextClass)
        verify("listLocal", false, manager, List::class.java, bool, bool, bool)
        verify("deleteLocal", false, manager, bool, List::class.java, bool)
        val importer = profile["importerRun"].declaringClass
        verify("importerRun", false, importer, string, resourceClass)
        verify("importerSetController", false, importer, Void.TYPE, controller)
        verify("detailKeepCode", false, detail, Void.TYPE, string)
        val fragment = profile["detailReady"].declaringClass
        verify("detailLocalLookup", false, fragment, resourceClass, Intent::class.java)
        verify("detailReady", false, fragment, Void.TYPE)
        verify("applyDirect", true, null, Void.TYPE, Context::class.java, resourceContextClass, resourceClass,
          requireNotNull(info), Runnable::class.java, live)
        verify("applyTaskOnPreExecute", false, null, Void.TYPE)
        val task = profile["applyTaskOnPreExecute"]
        require(task.name == "onPreExecute")
        task.declaringClass.constructor(Context::class.java, resourceContextClass, resourceClass, info, live)
        val fields = profile["validate"].declaringClass.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
        require(fields.count { Set::class.java.isAssignableFrom(it.type) } == 1)
        require(fields.count { it.type == resourceClass } == 1)
      } else {
        require(!Modifier.isStatic(requireNotNull(newResourceContextMethod).modifiers))
        verify("rights", true, null, resolve(DRM_RESULT), resourceContextClass, controller, service, resourceClass)
        verify("downloadRights", false, service, response, resourceClass, int, string, bool)
        verify("apply", true, null, Void.TYPE, Activity::class.java, string, resourceClass,
          int, int, bool, live, bool, bool, bool, bool)
        verify("detailReady", false, detail, Void.TYPE, resourceClass, string, bool)
      }
      verify("parent", true, null, resourceClass, resourceClass, newContext)
      verify("controllerManager", false, controller, manager)
      verify("lookup", false, manager, resourceClass, string)
      verify("removeObserver", false, liveBase, Void.TYPE, observerType)
      verify("validate", false, null, android.util.Pair::class.java, android.content.Context::class.java, string, string)
      verify("inner", true, inner, inner)
      verify("registry", false, inner, registry)
      verify("iconContext", false, registry, resourceContextClass, string)
      verify("appContext", true, null, android.content.Context::class.java)
    }

    private fun Class<*>.constructor(vararg params: Class<*>) =
      getDeclaredConstructor(*params).apply { isAccessible = true }

    private val controllerConstructor = if (global) null else rights[1].constructor(resourceContextClass)
    val themeControllerConstructor get() = requireNotNull(controllerConstructor)
    val resourceResolverConstructor = resolver.constructor(resourceClass, resourceContextClass)
    val downloadResponseConstructor = profile["downloadRights"].returnType.constructor(int)
    val themeStatusConstructor = status?.constructor(string)
    private val cnStatusField = status?.getDeclaredField("status")?.apply {
      require(type == int && !Modifier.isStatic(modifiers))
      isAccessible = true
    }
    val statusField get() = requireNotNull(cnStatusField)
    val liveDataConstructor = if (global) live.constructor() else live.constructor(Any::class.java)
    val liveDataObserveMethod = removeObserver.declaringClass.declaredMethods.single {
      val p = it.parameterTypes
      !Modifier.isStatic(it.modifiers) && !it.isBridge && !it.isSynthetic && it.returnType == Void.TYPE &&
        p.size == 2 && p[0].isAssignableFrom(detail) && p[1] == observerType
    }.apply { isAccessible = true }
    val observerOnChangedMethod = observerType.methods.filter {
      Modifier.isAbstract(it.modifiers) && !Modifier.isStatic(it.modifiers)
    }.single().also {
      require(it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(Any::class.java))) {
        "Themes observer signature"
      }
    }

    // The generic UI fragment also holds an Activity. Only the detail base owns both
    // the host and the resource consumed by its local-detail subclass.
    private val fragmentFields = if (!global) null else requireNotNull(profile["detailReady"].declaringClass.superclass)
      .declaredFields.filterNot { Modifier.isStatic(it.modifiers) }
    val fragmentHostField = fragmentFields?.single {
      Activity::class.java.isAssignableFrom(it.type) && liveDataObserveMethod.parameterTypes[0].isAssignableFrom(it.type)
    }?.apply { isAccessible = true }
    val fragmentResourceField = fragmentFields?.single { it.type == resourceClass }?.apply { isAccessible = true }
    val detailResContextField = if (!global) null else generateSequence(detail) { it.superclass }
      .takeWhile { it != Activity::class.java }
      .flatMap { it.declaredFields.asSequence() }
      .single { !Modifier.isStatic(it.modifiers) && it.type == resourceContextClass }.apply { isAccessible = true }
    val importerConstructor = if (!global) null else profile["importerRun"].declaringClass.constructor(resourceContextClass)
    private val resourceConstructor = if (!global) null else resourceClass.constructor()
    private val setPath = if (!global) null else resourceClass.instance("setDownloadPath", Void.TYPE, string)
    val title = if (!global) null else resourceClass.instance("getTitle", string)
    val hash = if (!global) null else resourceClass.instance("getHash", string)
    private val infoConstructor = info?.constructor()
    private val related = info?.instance("getRelatedCodeSet", Set::class.java)
    private val options = info?.let { type ->
      mapOf("IgnoreCodeSet" to Set::class.java, "ThemeUsingType" to string, "ApplyThemeMessage" to string,
        "TrackInfo" to resolve(PREFIX + "basemodule.model.v9.TrackInfo"), "ShowProgress" to bool).mapValues { (key, value) ->
        val getter = if (key == "ShowProgress") "is$key" else "get$key"
        val setterResult = if (key == "TrackInfo" || key == "ShowProgress") Void.TYPE else type
        type.instance(getter, value) to type.instance("set$key", setterResult, value)
      }
    }

    private fun Class<*>.instance(name: String, result: Class<*>, vararg params: Class<*>) =
      getMethod(name, *params).apply {
        require(!Modifier.isStatic(modifiers) && returnType == result)
        isAccessible = true
      }

    fun importResource(path: String): Any = resourceConstructor!!.newInstance().also { setPath!!.invoke(it, path) }

    fun automaticInfo(): Any = infoConstructor!!.newInstance().also {
      options!!.getValue("ShowProgress").second.invoke(it, false)
    }

    fun iconsOnlyInfo(original: Any?): Any {
      if (original == null) return infoConstructor!!.newInstance()
      val codes = related!!.invoke(original) as Collection<*>?
      if (codes.isNullOrEmpty()) return original
      try {
        (codes as MutableCollection<*>).clear()
        return original
      } catch (_: UnsupportedOperationException) {
        return infoConstructor!!.newInstance().also { copy ->
          options!!.values.forEach { (get, set) -> set.invoke(copy, get.invoke(original)) }
          check((related.invoke(copy) as Collection<*>?).isNullOrEmpty())
        }
      }
    }

    private fun registry(): Any = requireNotNull(profile["registry"].invoke(profile["inner"].invoke(null)))
    fun contextFor(code: String): Any? = profile["iconContext"].invoke(registry(), code)
    fun controller(ctx: Any): Any = if (global) requireNotNull(profile["controllerFactory"].invoke(registry(), ctx))
      else themeControllerConstructor.newInstance(ctx)
    fun manager(controller: Any): Any = requireNotNull(profile["controllerManager"].invoke(controller))
    fun lookup(nativeContext: Any, localId: String): Any? {
      val manager = manager(controller(nativeContext))
      // Global ResourceDataManager.s.f reads a non-thread-safe HashMap (s.g) that s.W rebuilds
      // under synchronized(manager); hold the same monitor across lookups.
      return if (global) synchronized(manager) { profile["lookup"].invoke(manager, localId) }
      else profile["lookup"].invoke(manager, localId)
    }
    fun parentOf(resource: Any, nativeContext: Any): Any? =
      profile["parent"].invoke(null, resource, if (global) nativeContext else newResourceContextMethod!!.invoke(nativeContext))
    fun newResourceResolver(resource: Any, nativeContext: Any): Any =
      resourceResolverConstructor.newInstance(resource, nativeContext)
    fun appContext() = profile["appContext"].invoke(null) as Context
  }

  companion object {
    private const val PREFIX = "com.android.thememanager."
    private const val RESOURCE = PREFIX + "basemodule.resource.model.Resource"
    private const val GLOBAL_DETAIL = IconPackImportProtocol.GLOBAL_THEME_DETAIL_ACTIVITY
    private const val GLOBAL_INFO = PREFIX + "basemodule.resource.model.ApplyThemeInfo"
    private const val GLOBAL_CONTEXT = PREFIX + "basemodule.model.ResourceContext"
    private const val DETAIL = ThemeIconImportRuntime.DETAIL_CLASS
    private const val LIVE_DATA = "androidx.lifecycle.LiveData"
    private const val DRM_RESULT = "miui.drm.DrmManager\$DrmResult"
    private const val IDENTITY_PREFIX = "theme-import-roles-v4:"
    private val DEX_ENTRY = Regex("classes(?:[0-9]+)?\\.dex")
    private val cnRoles = setOf("rights", "downloadRights", "apply", "detailReady", "validate", "parent", "inner", "registry",
      "iconContext", "controllerManager", "lookup", "appContext", "removeObserver")

    internal val globalRoles = cnRoles - "apply" + setOf("applyDirect", "applyTaskOnPreExecute", "detailKeepCode",
      "detailLocalLookup", "controllerFactory", "listLocal", "deleteLocal", "importerRun", "importerSetController")

    fun bridgeServiceClassName(family: ThemeImportFamily) = when (family) {
      ThemeImportFamily.CN_PC -> ThemeIconImportRuntime.SERVICE_CLASS
      ThemeImportFamily.GLOBAL -> IconPackImportProtocol.GLOBAL_THEME_SERVICE
    }

    fun detectFamily(loader: ClassLoader): ThemeImportFamily? = ThemeImportFamily.entries.firstOrNull {
      try {
        Class.forName(bridgeServiceClassName(it), false, loader)
        true
      } catch (_: ClassNotFoundException) { false }
      catch (_: LinkageError) { false }
    }

    fun resolve(loader: ClassLoader, info: ApplicationInfo): ThemeImportProfile {
      require(info.packageName == ThemeIconImportRuntime.PACKAGE_NAME && info.uid == android.os.Process.myUid())
      val directory = File(info.dataDir, "code_cache/keihome-theme-profile")
      directory.mkdirs()
      check(directory.isDirectory) { "Cannot create Themes profile cache directory" }
      val started = System.nanoTime()
      return resolveInstalled(loader, File(info.sourceDir), directory, requireNotNull(detectFamily(loader))).also {
        android.util.Log.i("KeiHomeThemeProfile", "Loaded ${it.methods.size} method roles in ${(System.nanoTime() - started) / 1_000_000}ms")
      }
    }

    internal fun resolveInstalled(loader: ClassLoader, apk: File, directory: File,
      family: ThemeImportFamily = ThemeImportFamily.CN_PC,
      stamp: (File) -> String = ::dexStamp,
      inspectRoles: (String, File) -> Map<String, String> = ::inspect,
      validateContract: (ThemeImportProfile) -> Unit = { it.verifyContract(loader) }): ThemeImportProfile {
      val prefix = if (family == ThemeImportFamily.CN_PC) IDENTITY_PREFIX else "theme-import-roles-global-v1:"
      val roles = if (family == ThemeImportFamily.CN_PC) cnRoles else globalRoles
      val path = apk.canonicalPath
      val length = apk.length()
      val modified = apk.lastModified()
      val index = File(directory, if (family == ThemeImportFamily.CN_PC) "fast-identity-v1.json" else "fast-identity-global-v1.json")
      val fast = runCatching {
        val record = readCache(index)
        require(length > 0 && modified > 0 && record.getString("canonicalPath") == path &&
          record.getLong("apkLength") == length && record.getLong("apkLastModified") == modified)
        val identity = record.getString("identity")
        require(identity.startsWith("$prefix$path:"))
        val key = cacheKey(identity)
        require(record.getString("cacheKey") == key)
        restore(directory, key, identity, loader, roles, validateContract)
      }.getOrNull()
      if (fast != null) return fast

      val identity = "$prefix$path:${stamp(apk)}"
      val key = cacheKey(identity)
      val profile = restore(directory, key, identity, loader, roles, validateContract) ?: run {
        val proof = inspectRoles(apk.path, directory)
        require(proof.keys == roles)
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
      roles: Set<String>,
      validateContract: (ThemeImportProfile) -> Unit,
    ) = runCatching {
      val root = readCache(File(directory, "$key.json"))
      require(root.getString("identity") == identity)
      val data = root.getJSONObject("roles")
      require(data.keys().asSequence().toSet() == roles)
      reflect(loader, roles.associateWith { data.getString(it) }).also(validateContract)
    }.getOrNull()

    internal fun reflect(loader: ClassLoader, descriptors: Map<String, String>): ThemeImportProfile {
      val family = when (descriptors.keys) {
        cnRoles -> ThemeImportFamily.CN_PC
        globalRoles -> ThemeImportFamily.GLOBAL
        else -> error("Unknown Themes roles")
      }
      return ThemeImportProfile(family, descriptors.mapValues { (_, value) ->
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

        if (dex.getClassData(ThemeIconImportRuntime.SERVICE_CLASS) == null) {
          requireNotNull(dex.getClassData(IconPackImportProtocol.GLOBAL_THEME_SERVICE))
          val ctx = "android.content.Context"
          val intent = "android.content.Intent"
          fun methods(owner: String) = requireNotNull(dex.getClassData(owner)).methods
          val rights = pick("rights", inPackage(PREFIX + "detail", true) {
            returnType = DRM_RESULT
            paramTypes(GLOBAL_CONTEXT, null, RESOURCE)
          })
          pick("downloadRights", methods(rights.paramTypeNames[1]).filter {
            !it.static() && it.paramTypeNames == listOf(RESOURCE, "java.util.Map")
          }) { it.calls(it.returnTypeName, "<init>", "int") }
          pick("parent", rights.invokes.filter {
            it.static() && it.returnTypeName == RESOURCE && it.paramTypeNames == listOf(RESOURCE, GLOBAL_CONTEXT)
          }) { parent ->
            parent.invokes.any { it.static() && it.returnTypeName == RESOURCE &&
              it.paramTypeNames == listOf(RESOURCE, PREFIX + "basemodule.model.ThemeFilePath") &&
              it.calls(RESOURCE, "getParentResources") }
          }
          pick("validate", inPackage(PREFIX + "util", false) {
            returnType = "android.util.Pair"
            paramTypes(ctx, string, string)
          }) { "validate theme in " in it.usingStrings &&
            it.invokes.any { call -> call.className == "miui.drm.DrmManager" && call.name == "isLegal" } }

          val apply = pick("applyDirect", inPackage(PREFIX + "util", true) {
            returnType = "void"
            paramTypes(ctx, GLOBAL_CONTEXT, RESOURCE, GLOBAL_INFO, "java.lang.Runnable", null)
          })
          val live = apply.paramTypeNames.last()
          val base = requireNotNull(dex.getClassData(live)?.superClass)
          pick("removeObserver", base.methods.filter {
            !it.static() && it.returnTypeName == "void" && it.paramTypeNames.size == 1
          }) { "removeObserver" in it.usingStrings && "observeForever" !in it.usingStrings }
          val task = apply.invokes.filter { it.name == "<init>" &&
            it.paramTypeNames == listOf(ctx, GLOBAL_CONTEXT, RESOURCE, GLOBAL_INFO, live)
          }.map { it.className }.distinct().single()
          pick("applyTaskOnPreExecute", methods(task).filter {
            it.name == "onPreExecute" && it.paramTypeNames.isEmpty() && !it.static() && it.returnTypeName == "void"
          })

          // The local-detail code switch builds the entire controller chain, including the
          // correct one of two String -> ResourceContext overloads.
          val switch = methods(GLOBAL_DETAIL).single { it.usingStrings.containsAll(listOf("miwallpaper", "theme")) }
          val keep = pick("detailKeepCode", switch.invokes.filter {
            it.className == GLOBAL_DETAIL && !it.static() && it.paramTypeNames == listOf(string) && it.returnTypeName == "void"
          })
          val registry = pick("iconContext", keep.invokes.filter {
            !it.static() && it.paramTypeNames == listOf(string) && it.returnTypeName == GLOBAL_CONTEXT
          }).className
          val inner = pick("registry", keep.invokes.filter {
            !it.static() && it.paramTypeNames.isEmpty() && it.returnTypeName == registry
          }).className
          pick("inner", keep.invokes.filter {
            it.static() && it.className == inner && it.returnTypeName == inner && it.paramTypeNames.isEmpty()
          })
          pick("appContext", methods(inner).filter { it.static() && it.paramTypeNames.isEmpty() && it.returnTypeName == ctx })
          val controller = pick("controllerFactory", keep.invokes.filter {
            !it.static() && it.className == registry && it.paramTypeNames == listOf(GLOBAL_CONTEXT)
          }).returnTypeName
          val manager = pick("listLocal", inPackage(PREFIX + "basemodule.controller", false) {
            paramTypes("boolean", "boolean", "boolean")
            returnType = "java.util.List"
          }) { "refreshing local resources" in it.usingStrings }.className
          pick("deleteLocal", methods(manager).filter {
            !it.static() && it.paramTypeNames == listOf("java.util.List", "boolean") && it.returnTypeName == "boolean"
          }) { "deleting local resources" in it.usingStrings }
          val getManager = pick("controllerManager", methods(controller).filter {
            !it.static() && it.paramTypeNames.isEmpty() && it.returnTypeName == manager
          })
          val local = pick("detailLocalLookup", inPackage(PREFIX + "activity", false) {
            paramTypes(intent)
            returnType = RESOURCE
          }) { "ViewLocalResource" in it.usingStrings && it.calls(controller, getManager.name) }
          pick("lookup", local.invokes.filter { it.className == manager && it.lookupShape() })
          val fragment = requireNotNull(dex.getClassData(local.className))
          val parent = requireNotNull(fragment.superClass).name
          pick("detailReady", fragment.methods.filter {
            !it.static() && it.paramTypeNames.isEmpty() && it.returnTypeName == "void"
          }) { it.calls(parent, it.name) && it.invokes.any { call -> call.className == PREFIX + "view.ResourceOperationView" } }

          val importer = pick("importerRun", inPackage(PREFIX + "basemodule.unzip", false) {
            paramTypes(RESOURCE)
            returnType = string
          }) { it.calls(RESOURCE, "getDownloadPath") && it.calls("java.io.File", "delete") }.className
          pick("importerSetController", methods(importer).filter {
            !it.static() && it.paramTypeNames == listOf(controller) && it.returnTypeName == "void"
          })
          check(result.keys == globalRoles)
          return@use result.mapValues { it.value.descriptor }
        }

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
        check(result.keys == cnRoles)
        result.mapValues { it.value.descriptor }
      }
  }
}
