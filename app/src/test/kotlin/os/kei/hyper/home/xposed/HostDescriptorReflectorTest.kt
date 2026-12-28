package os.kei.hyper.home.xposed

import java.lang.reflect.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import org.junit.Assert.*
import org.junit.Test
import org.luckypray.dexkit.util.DexSignUtil
import org.luckypray.dexkit.wrap.DexField
import org.luckypray.dexkit.wrap.DexMethod

class HostDescriptorReflectorTest {
  private val loader: ClassLoader = requireNotNull(javaClass.classLoader)

  @Test
  fun reflectionNeverInitializesTargetClassClinit() {
    val probeClass = "${javaClass.name}\$ClinitProbe"
    val internalName = probeClass.replace('.', '/')
    assertFalse(clinitExecuted.get())

    val method = HostDescriptorReflector.resolveMethod("L$internalName;->ping(I)Z", loader, accessible = true)
    val field = HostDescriptorReflector.resolveField("L$internalName;->secret:Ljava/lang/String;", loader, accessible = true)

    assertEquals("ping", method.name)
    assertEquals("secret", field.name)
    assertFalse("Class.forName(name, false, loader) must not execute <clinit>", clinitExecuted.get())
  }

  @Test
  fun resolvesPrimitivesVoidAndMultiDimensionalArrays() {
    val owner = "L${TypesFixture::class.java.name.replace('.', '/')};"
    val descriptor = "$owner->kitchenSink(ZBCSIJFD[I[[Ljava/lang/String;)[B"
    val resolved = HostDescriptorReflector.resolveMethod(descriptor, loader, accessible = true)
    assertEquals(descriptor, DexSignUtil.getDescriptor(resolved))
    assertEquals(ByteArray::class.java, resolved.returnType)

    val voidDescriptor = "$owner->noop()V"
    val voidMethod = HostDescriptorReflector.resolveMethod(voidDescriptor, loader)
    assertEquals(Void.TYPE, voidMethod.returnType)
    assertFalse(voidMethod.isAccessible)
  }

  @Test
  fun disambiguatesBridgeAndCovariantOverrideByReturnType() {
    val owner = "L${CovariantChild::class.java.name.replace('.', '/')};"
    val specific = HostDescriptorReflector.resolveMethod(
      "$owner->produce(Ljava/lang/Object;)Ljava/lang/String;",
      loader,
      exactOwner = true,
    )
    val bridge = HostDescriptorReflector.resolveMethod(
      "$owner->produce(Ljava/lang/Object;)Ljava/lang/Object;",
      loader,
      exactOwner = true,
    )

    assertEquals(String::class.java, specific.returnType)
    assertEquals(Any::class.java, bridge.returnType)
    assertTrue("Expected JVM bridge method", bridge.isBridge)
    assertFalse("Expected non-bridge covariant override", specific.isBridge)
  }

  @Test
  fun walksSuperclassForInheritedMembersUnlessExactOwnerIsRequested() {
    val childOwner = "L${InheritedChild::class.java.name.replace('.', '/')};"
    val methodDesc = "$childOwner->inheritedMethod(J)Ljava/lang/String;"
    val fieldDesc = "$childOwner->inheritedField:I"

    val method = HostDescriptorReflector.resolveMethod(methodDesc, loader, accessible = true)
    val field = HostDescriptorReflector.resolveField(fieldDesc, loader, accessible = true)

    assertEquals(InheritedParent::class.java, method.declaringClass)
    assertEquals(InheritedParent::class.java, field.declaringClass)

    assertThrows(NoSuchMethodException::class.java) {
      HostDescriptorReflector.resolveMethod(methodDesc, loader, exactOwner = true)
    }
    assertThrows(NoSuchFieldException::class.java) {
      HostDescriptorReflector.resolveField(fieldDesc, loader, exactOwner = true)
    }
  }

  @Test
  fun rejectsConstructorAndMismatchedFieldType() {
    val owner = "L${TypesFixture::class.java.name.replace('.', '/')};"
    assertThrows(IllegalArgumentException::class.java) {
      HostDescriptorReflector.resolveMethod("$owner-><init>()V", loader)
    }
    assertThrows(NoSuchFieldException::class.java) {
      HostDescriptorReflector.resolveField("$owner->count:Ljava/lang/String;", loader)
    }
    val validField = DexField("$owner->count:I").reflectField(loader, accessible = true)
    assertEquals(Int::class.javaPrimitiveType, validField.type)
    val validMethod = DexMethod("$owner->noop()V").reflectMethod(loader, accessible = true)
    assertEquals("noop", validMethod.name)
  }

  private class ClinitProbe {
    @Suppress("unused")
    private val secret: String = "hidden"

    @Suppress("unused")
    private fun ping(value: Int): Boolean = value > 0

    companion object {
      init {
        clinitExecuted.set(true)
      }
    }
  }

  private class TypesFixture {
    @Suppress("unused")
    private val count: Int = 7

    @Suppress("unused")
    private fun noop() = Unit

    @Suppress("unused")
    private fun kitchenSink(
      z: Boolean,
      b: Byte,
      c: Char,
      s: Short,
      i: Int,
      j: Long,
      f: Float,
      d: Double,
      ints: IntArray,
      grid: Array<Array<String>>,
    ): ByteArray = ByteArray(0)
  }

  private open class CovariantParent<T> {
    open fun produce(input: Any): T = throw UnsupportedOperationException()
  }

  private class CovariantChild : CovariantParent<String>() {
    override fun produce(input: Any): String = input.toString()
  }

  private open class InheritedParent {
    @Suppress("unused")
    private val inheritedField: Int = 42

    @Suppress("unused")
    protected fun inheritedMethod(id: Long): String = id.toString()
  }

  private class InheritedChild : InheritedParent()

  companion object {
    private val clinitExecuted = AtomicBoolean(false)
  }

  private open class StoredTrace(@JvmField var stored: Any?) : RuntimeException()
  private class OverriddenTrace(stored: Any?) : StoredTrace(stored) {
    var invoked = false
    override fun getStackTrace(): Array<StackTraceElement> {
      invoked = true
      error("Do not invoke a host override")
    }
  }
  @Test fun inspectionKeepsHostAndOldLoaderBucketsAvailableForInflightDecoders() {
    val old = object : ClassLoader(null) {}
    val host = ClassLoader.getSystemClassLoader()
    val oldBucket = mutableMapOf("type" to Any())
    val paired = linkedMapOf<ClassLoader?, Any?>(old to oldBucket, host to Any(), null to Any())
    val legacy = linkedMapOf<ClassLoader?, Any?>(old to oldBucket, host to Any())
    assertEquals(2, countOwnedParcelBuckets(paired, legacy, old))
    assertSame(oldBucket, paired[old])
    assertSame(oldBucket, legacy[old])
    assertEquals(3, paired.size)
    assertEquals(2, legacy.size)
  }

  @Test fun unknownLoaderDoesNotClaimForeignBuckets() {
    assertEquals(0, countOwnedParcelBuckets(
      mapOf(ClassLoader.getSystemClassLoader() to Any()), emptyMap<Any, Any>(), object : ClassLoader(null) {},
    ))
  }

  @Test fun onlyActualClassFramesWithExactLoaderIdentityMatch() {
    val owner = object : ClassLoader(null) {}
    val other = object : ClassLoader(null) {}
    val type = Proxy.newProxyInstance(owner, arrayOf(Runnable::class.java)) { _, _, _ -> null }.javaClass
    assertTrue(ownsBacktrace(arrayOf(longArrayOf(1), type), owner))
    assertFalse(ownsBacktrace(arrayOf(longArrayOf(1), type), other))
    assertFalse(ownsBacktrace(arrayOf(owner, "not a frame", String::class.java), owner))
    assertFalse(ownsBacktrace(null, owner))
    assertFalse(ownsBacktrace(longArrayOf(1, 2), owner))
  }

  @Test fun retainedBacktraceIsNotReportedAsReleased() {
    val owner = object : ClassLoader(null) {}
    val type = Proxy.newProxyInstance(owner, arrayOf(Runnable::class.java)) { _, _, _ -> null }.javaClass
    val trace = StoredTrace(arrayOf(type))
    val field = StoredTrace::class.java.getDeclaredField("stored").apply { isAccessible = true }
    assertEquals(-1, materializeOwnedTrace(trace, owner, field))
    assertTrue(ownsBacktrace(trace.stored, owner))
  }

  @Test fun hostOverridesAndUnrelatedTracesAreLeftAlone() {
    val owner = object : ClassLoader(null) {}
    val type = Proxy.newProxyInstance(owner, arrayOf(Runnable::class.java)) { _, _, _ -> null }.javaClass
    val field = StoredTrace::class.java.getDeclaredField("stored").apply { isAccessible = true }
    val overridden = OverriddenTrace(arrayOf(type))
    assertEquals(-1, materializeOwnedTrace(overridden, owner, field))
    assertFalse(overridden.invoked)
    val unrelated = StoredTrace(arrayOf(String::class.java))
    val before = unrelated.stored
    assertEquals(0, materializeOwnedTrace(unrelated, owner, field))
    assertSame(before, unrelated.stored)
  }

  @Suppress("unused")
  private open class Base {
    private var baseValue = 7
    @JvmField var publicBase = 11

    open fun overrideMe(): Int = 1
    fun baseOnly(value: String): Int = value.length
    private fun baseSecret(): Int = 42
  }

  @Suppress("unused")
  private class Child : Base() {
    private var childValue = 3
    @JvmField var publicChild = 19

    override fun overrideMe(): Int = 2
    private fun single(value: Int): Int = value * 2
  }

  @Suppress("unused")
  private class Overloaded {
    private fun pick(value: Int): Int = value
    private fun pick(value: String): Int = value.length
  }

  @Test fun fieldResolvesThroughSuperclassAndCachesHitsAndMisses() {
    val cache = XposedReflectionCache()
    val field = cache.field(Child::class.java, "baseValue")
    assertEquals(Base::class.java, field.declaringClass)
    assertEquals(7, field.getInt(Child()))
    assertSame(field, cache.field(Child::class.java, "baseValue"))
    assertSame(cache.field(Child::class.java, "childValue"), cache.field(Child::class.java, "childValue"))
    assertThrows(NoSuchFieldException::class.java) { cache.field(Child::class.java, "absent") }
    assertThrows(NoSuchFieldException::class.java) { cache.field(Child::class.java, "absent") }
  }

  @Test fun declaredFieldMissDoesNotPoisonInheritedFieldOrPublicField() {
    val cache = XposedReflectionCache()
    assertThrows(NoSuchFieldException::class.java) { cache.declaredField(Child::class.java, "baseValue") }
    assertThrows(NoSuchFieldException::class.java) { cache.declaredField(Child::class.java, "baseValue") }
    assertEquals(Base::class.java, cache.field(Child::class.java, "baseValue").declaringClass)
    assertThrows(NoSuchFieldException::class.java) { cache.declaredField(Child::class.java, "baseValue") }

    val publicBase = cache.publicField(Child::class.java, "publicBase")
    assertSame(publicBase, cache.publicField(Child::class.java, "publicBase"))
    assertEquals(11, publicBase.getInt(Child()))
    assertThrows(NoSuchFieldException::class.java) { cache.publicField(Child::class.java, "childValue") }
  }

  @Test fun publicAndDeclaredMethodsKeepExactLookupBoundaries() {
    val cache = XposedReflectionCache()
    val zeroArg = cache.publicMethod(Child::class.java, "overrideMe")
    assertSame(zeroArg, cache.publicMethod(Child::class.java, "overrideMe"))
    assertEquals(2, zeroArg.invoke(Child()))

    val baseOnly = cache.publicMethod(Child::class.java, "baseOnly", String::class.java)
    assertSame(baseOnly, cache.publicMethod(Child::class.java, "baseOnly", String::class.java))
    assertThrows(NoSuchMethodException::class.java) {
      cache.publicMethod(Child::class.java, "baseOnly", Int::class.javaObjectType)
    }
    assertThrows(NoSuchMethodException::class.java) {
      cache.publicMethod(Child::class.java, "single", Int::class.javaPrimitiveType!!)
    }

    val declared = cache.declaredMethod(Child::class.java, "single", Int::class.javaPrimitiveType!!)
    assertSame(declared, cache.declaredMethod(Child::class.java, "single", Int::class.javaPrimitiveType!!))
    assertEquals(10, declared.invoke(Child(), 5))
    assertThrows(NoSuchMethodException::class.java) {
      cache.declaredMethod(Child::class.java, "baseSecret")
    }
    assertEquals(42, cache.declaredMethod(Base::class.java, "baseSecret").invoke(Base()))
  }

  @Test fun anyMethodCachesAritySlotsIndependentlyAndReportsAmbiguityOnce() {
    val events = mutableListOf<String>()
    val cache = XposedReflectionCache { owner, name, argCount, _, candidates ->
      events += "${owner.simpleName}.$name/$argCount:${candidates.size}"
    }
    val single = cache.anyMethod(Child::class.java, "single", 1)
    assertSame(single, cache.anyMethod(Child::class.java, "single", 1))
    assertThrows(NoSuchMethodException::class.java) { cache.anyMethod(Child::class.java, "single", 0) }
    assertThrows(NoSuchMethodException::class.java) { cache.anyMethod(Child::class.java, "single", 3) }
    assertSame(single, cache.anyMethod(Child::class.java, "single", 1))
    assertEquals(Child::class.java, cache.anyMethod(Child::class.java, "overrideMe", 0).declaringClass)
    assertTrue(events.isEmpty())

    val first = cache.anyMethod(Overloaded::class.java, "pick", 1)
    val second = cache.anyMethod(Overloaded::class.java, "pick", 1)
    assertSame(first, second)
    assertEquals(listOf("Overloaded.pick/1:2"), events)
    assertNull(XposedReflectionCache.findAnyMethod(Child::class.java, "missing", 0))
  }
}
