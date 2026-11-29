package os.kei.hyper.home.xposed

import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.lang.reflect.ParameterizedType
import java.util.IdentityHashMap

/**
 * Per-call reflection metadata cache for DI owner discovery.
 *
 * Instances live strictly on the call stack (never in static fields) so hot-reloaded or plugin
 * [ClassLoader]s are never retained across generations.
 */
internal class ReflectionClassMetaCache {
  class ClassMeta(
    val declaredFields: Array<Field>,
    val referenceFields: List<Field>,
    val volatileObjectFields: List<Field>,
    val isZeroArgObjectFactory: Boolean,
  )

  private val perClass = IdentityHashMap<Class<*>, ClassMeta>()
  private val hierarchyDeclared = IdentityHashMap<Class<*>, List<Field>>()
  private val hierarchyVolatile = IdentityHashMap<Class<*>, List<Field>>()

  fun meta(type: Class<*>): ClassMeta = perClass.getOrPut(type) {
    val declared = type.declaredFields
    val refs = ArrayList<Field>()
    val volatiles = ArrayList<Field>()
    for (field in declared) {
      val mods = field.modifiers
      if (Modifier.isStatic(mods)) continue
      val fieldType = field.type
      if (fieldType.isPrimitive || fieldType === String::class.java) continue
      val accessible = try {
        field.isAccessible = true
        true
      } catch (failure: Throwable) {
        recoverableSystemUiFailure(failure)
        false
      }
      if (!accessible) continue
      refs += field
      if (Modifier.isVolatile(mods) && fieldType === Any::class.java) {
        volatiles += field
      }
    }
    val factory = type.interfaces.any { contract ->
      contract.methods.any {
        Modifier.isAbstract(it.modifiers) &&
          it.parameterCount == 0 &&
          it.returnType === Any::class.java
      }
    }
    ClassMeta(declared, refs, volatiles, factory)
  }

  fun allHierarchyDeclaredFields(type: Class<*>): List<Field> = hierarchyDeclared.getOrPut(type) {
    val result = ArrayList<Field>()
    var current: Class<*>? = type
    while (current != null && current !== Any::class.java && current.classLoader != null) {
      result += meta(current).declaredFields
      current = current.superclass
    }
    result
  }

  fun allHierarchyVolatileObjectFields(type: Class<*>): List<Field> = hierarchyVolatile.getOrPut(type) {
    val result = ArrayList<Field>()
    var current: Class<*>? = type
    while (current != null && current !== Any::class.java && current.classLoader != null) {
      result += meta(current).volatileObjectFields
      current = current.superclass
    }
    result
  }
}

/** Reads initialized generic provider slots before following unrelated DI graph edges. */
internal object SystemUiStatusBarOwnerPriority {
  data class Result(val matched: Boolean, val owner: Any?, val fields: Int)

  fun inspect(
    ownerType: Class<*>,
    application: Any?,
    registryValues: List<Any>,
    cancelled: () -> Boolean = { false },
    metaCache: ReflectionClassMetaCache = ReflectionClassMetaCache(),
    deadlineNanos: Long = Long.MAX_VALUE,
    eligible: (Any) -> Boolean = { true },
  ): Result {
    var inspected = 0
    var matched = false
    var owner: Any? = null
    fun timedOutOrCancelled(): Boolean =
      cancelled() || (deadlineNanos != Long.MAX_VALUE && System.nanoTime() > deadlineNanos)
    fun rejected() = Result(true, null, inspected)
    fun fields(type: Class<*>): List<Field>? {
      val all = metaCache.allHierarchyDeclaredFields(type)
      if (all.size > 4_096 || inspected + all.size > 8_192) return null
      inspected += all.size
      return all
    }
    fun adopt(value: Any?): Boolean {
      if (value == null || !ownerType.isInstance(value)) return true
      if (owner != null && owner !== value) return false
      owner = value
      return true
    }
    val roots = ArrayList<Any>()
    val seen = IdentityHashMap<Any, Boolean>()
    fun root(value: Any?) {
      if (value != null && seen.put(value, true) == null) roots += value
    }
    root(application)
    registryValues.forEach(::root)
    if (roots.size > 1_024 || timedOutOrCancelled()) return rejected()
    // Only the application contributes one additional level of component roots.
    // A component's unrelated children are left to the existing bounded fallback.
    if (application != null) {
      val declared = fields(application.javaClass) ?: return rejected()
      for (field in declared) {
        if (timedOutOrCancelled()) return rejected()
        if (Modifier.isStatic(field.modifiers) || field.type.isPrimitive ||
          field.type === String::class.java
        ) continue
        field.isAccessible = true
        val child = field.get(application)
        if (child != null && eligible(child)) root(child)
      }
    }
    if (roots.size > 1_024) return rejected()
    for (value in roots) {
      if (timedOutOrCancelled()) return rejected()
      if (!adopt(value)) return rejected()
      if (value !== application && !eligible(value)) continue
      val declared = fields(value.javaClass) ?: return rejected()
      for (field in declared) {
        if (timedOutOrCancelled()) return rejected()
        if (Modifier.isStatic(field.modifiers)) continue
        if (field.type === ownerType) {
          field.isAccessible = true
          if (!adopt(field.get(value))) return rejected()
          continue
        }
        val signature = field.genericType as? ParameterizedType ?: continue
        val raw = signature.rawType as? Class<*> ?: continue
        if (!raw.isInterface || signature.actualTypeArguments.singleOrNull() !== ownerType) continue
        field.isAccessible = true
        val provider = field.get(value) ?: continue
        val providerFields = fields(provider.javaClass) ?: return rejected()
        val cached = if (providerFields.isEmpty()) emptyList()
        else metaCache.allHierarchyVolatileObjectFields(provider.javaClass)
        if (cached.isEmpty()) continue
        if (cached.size > 4) return rejected()
        matched = true
        for (instance in cached) {
          if (timedOutOrCancelled()) return rejected()
          if (!adopt(instance.get(provider))) return rejected()
        }
      }
    }
    return Result(matched, owner, inspected)
  }
}
