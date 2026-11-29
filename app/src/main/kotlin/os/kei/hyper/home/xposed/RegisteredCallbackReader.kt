package os.kei.hyper.home.xposed

import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

internal data class RegisteredCallbackEntry(val callback: Any, val cookie: Any?)

internal class RegisteredCallbackReader private constructor(
  private val listClass: Class<*>,
  private val mapClass: Class<*>,
  private val callbackClass: Class<*>,
  private val binderClass: Class<*>,
  private val interfaces: Field,
  private val entryClass: Class<*>,
  private val entryBinder: Field,
  private val entryCallback: Field,
  private val entryCookie: Field,
  private val count: Method,
  private val item: Method,
  private val cookie: Method,
  private val keyAt: Method,
  private val valueAt: Method,
  private val baseMethods: List<Method>,
) {
  fun snapshot(callbacks: Any): List<RegisteredCallbackEntry>? = try {
    require(listClass.isInstance(callbacks))
    var currentClass = callbacks.javaClass
    while (currentClass != listClass) {
      require(currentClass.declaredFields.none { it.name == interfaces.name })
      currentClass = currentClass.superclass ?: error("Unsupported callback list")
    }
    for (method in baseMethods) {
      require(callbacks.javaClass.getMethod(method.name, *method.parameterTypes) == method)
    }
    val registry = requireNotNull(interfaces.get(callbacks))
    require(registry.javaClass == mapClass)
    // The verified platform layout uses this monitor for registration and binder death.
    synchronized(registry) {
      require(interfaces.get(callbacks) === registry)
      val size = count.invoke(callbacks) as Int
      require(size >= 0 && size == (registry as Map<*, *>).size)
      val entries = ArrayList<RegisteredCallbackEntry>(size)
      for (index in 0 until size) {
        val callback = requireNotNull(item.invoke(callbacks, index))
        val callbackCookie = cookie.invoke(callbacks, index)
        val key = keyAt.invoke(registry, index)
        val record = valueAt.invoke(registry, index)
        require(callbackClass.isInstance(callback) && binderClass.isInstance(key))
        require(entryClass.isInstance(record))
        require(entryCallback.get(record) === callback && entryCookie.get(record) === callbackCookie)
        require(entryBinder.get(record) === key)
        entries += RegisteredCallbackEntry(callback, callbackCookie)
      }
      require(interfaces.get(callbacks) === registry)
      entries
    }
  } catch (_: Throwable) {
    null
  }

  fun findRegistered(callbacks: Any, expectedCookie: Any, matches: (Any) -> Boolean): Any? =
    snapshot(callbacks)
      ?.firstOrNull { it.cookie === expectedCookie && matches(it.callback) }
      ?.callback

  companion object {
    fun resolve(
      listClass: Class<*>,
      mapClass: Class<*>,
      callbackClass: Class<*>,
      binderClass: Class<*>,
    ): RegisteredCallbackReader {
      require(callbackClass.isInterface && binderClass.isInterface)
      require(Modifier.isFinal(mapClass.modifiers) && Map::class.java.isAssignableFrom(mapClass))
      fun Class<*>.field(name: String, type: Class<*>, final: Boolean = false): Field =
        getDeclaredField(name).apply {
          require(this.type == type && !Modifier.isStatic(modifiers))
          require(!final || Modifier.isFinal(modifiers))
          isAccessible = true
        }
      fun Class<*>.method(name: String, result: Class<*>, vararg args: Class<*>): Method =
        getDeclaredMethod(name, *args).apply {
          require(returnType == result && Modifier.isPublic(modifiers))
          require(!Modifier.isStatic(modifiers) && !Modifier.isAbstract(modifiers))
          require(!Modifier.isNative(modifiers))
          isAccessible = true
        }

      val interfaces = listClass.field("mInterfaces", mapClass)
      val entryClass = listClass.declaredClasses.single { it.simpleName == "Interface" }
      require(entryClass.enclosingClass == listClass && !Modifier.isStatic(entryClass.modifiers))
      require(Modifier.isFinal(entryClass.modifiers))
      val count = listClass.method("getRegisteredCallbackCount", Int::class.javaPrimitiveType!!)
      val item = listClass.method(
        "getRegisteredCallbackItem", callbackClass, Int::class.javaPrimitiveType!!,
      )
      val cookie = listClass.method(
        "getRegisteredCallbackCookie", Any::class.java, Int::class.javaPrimitiveType!!,
      )
      val baseMethods = listOf(
        count, item, cookie,
        listClass.method("register", Boolean::class.javaPrimitiveType!!, callbackClass),
        listClass.method(
          "register", Boolean::class.javaPrimitiveType!!, callbackClass, Any::class.java,
        ),
        listClass.method("unregister", Boolean::class.javaPrimitiveType!!, callbackClass),
        listClass.method("kill", Void.TYPE),
      )
      return RegisteredCallbackReader(
        listClass = listClass,
        mapClass = mapClass,
        callbackClass = callbackClass,
        binderClass = binderClass,
        interfaces = interfaces,
        entryClass = entryClass,
        entryBinder = entryClass.field("mBinder", binderClass, final = true),
        entryCallback = entryClass.field("mInterface", callbackClass, final = true),
        entryCookie = entryClass.field("mCookie", Any::class.java, final = true),
        count = count,
        item = item,
        cookie = cookie,
        keyAt = mapClass.method("keyAt", Any::class.java, Int::class.javaPrimitiveType!!),
        valueAt = mapClass.method("valueAt", Any::class.java, Int::class.javaPrimitiveType!!),
        baseMethods = baseMethods,
      )
    }
  }
}
