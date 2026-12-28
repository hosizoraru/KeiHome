package os.kei.hyper.home.xposed

import java.io.File
import java.lang.ref.WeakReference
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliFooterTest {
  @Test fun addressSheetFillsOnlyAnExactGestureGap() {
    fun gap(left: Int = 0, top: Int = 0, width: Int = 1220, height: Int = 2591,
      bottom: Int = 65, tappable: Int = 0, mandatory: Int = 65, ime: Boolean = false) =
      addressGestureGap(1220, 2656, left, top, width, height, bottom, tappable, mandatory, ime)
    assertTrue(gap())
    assertTrue(gap(top = 210, height = 2381))
    assertFalse(gap(height = 2656))
    assertFalse(gap(height = 2590))
    assertFalse(gap(left = 1))
    assertFalse(gap(width = 900))
    assertFalse(gap(bottom = 0))
    assertFalse(gap(tappable = 65))
    assertFalse(gap(mandatory = 0))
    assertFalse(gap(ime = true))
  }

  private class PlainScope {
    var count = 0
    fun invalidate() { count++ }
  }

  private class ObfuscatedScope {
    var count = 0
    @Suppress("unused")
    fun a() { count++ }
  }

  private class AmbiguousScope {
    @Suppress("unused") fun a() = Unit
    @Suppress("unused") fun b() = Unit
  }

  @Test fun parsesBilibili9210ThirteenParamAbiAndClearsExactComposeBits() {
    val params = listOf(
      "kntr.base.imageloader.ImmutableImageRequest",
      "androidx.compose.ui.Modifier",
      "java.lang.String",
      "androidx.lifecycle.Lifecycle",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function2",
      "kotlin.jvm.functions.Function4",
      "androidx.compose.runtime.Composer",
      "int",
      "int",
    )
    val abi = requireNotNull(parseBiliImageAbi(params))
    assertEquals(0, abi.requestIndex)
    assertEquals(1, abi.modifierIndex)
    assertEquals(4, abi.onStateIndex)
    assertEquals(10, abi.composerIndex)
    assertEquals(11, abi.changedStartIndex)
    assertEquals(1, abi.changedCount)
    assertEquals(12, abi.defaultIndex)

    val args = arrayOfNulls<Any?>(13)
    args[11] = 0x7fffffff
    args[12] = 0x3fc // Bilibili 9.21.0 actual $default mask (bits 2..9 set)
    assertFalse(abi.hasDefaultFlag(args, abi.modifierIndex))
    assertTrue(abi.hasDefaultFlag(args, abi.onStateIndex))

    abi.clearDirtyBits(args, abi.modifierIndex)
    abi.clearDirtyBits(args, abi.onStateIndex)
    abi.clearDefaultBit(args, abi.onStateIndex)

    assertEquals(0x7fffffff and (0x70 or 0xe000).inv(), args[11])
    assertEquals(0x3fc and (1 shl 4).inv(), args[12])
  }

  @Test fun parsesFutureFifteenParamAbiWithSecondChangedInt() {
    // Adding 1 optional parameter to BiliImage crosses Compose's 10-param $changed boundary.
    val params = listOf(
      "kntr.base.imageloader.ImmutableImageRequest",
      "androidx.compose.ui.Modifier",
      "java.lang.String",
      "androidx.lifecycle.Lifecycle",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function1",
      "kotlin.jvm.functions.Function2",
      "kotlin.jvm.functions.Function4",
      "java.lang.Object", // future 11th value parameter
      "androidx.compose.runtime.Composer",
      "int", // $changed0
      "int", // $changed1
      "int", // $default
    )
    val abi = requireNotNull(parseBiliImageAbi(params))
    assertEquals(4, abi.onStateIndex)
    assertEquals(11, abi.composerIndex)
    assertEquals(12, abi.changedStartIndex)
    assertEquals(2, abi.changedCount)
    assertEquals(14, abi.defaultIndex)

    val args = arrayOfNulls<Any?>(15)
    args[12] = -1
    args[13] = -1
    args[14] = 0x7fc
    abi.clearDirtyBits(args, abi.modifierIndex)
    abi.clearDirtyBits(args, abi.onStateIndex)
    abi.clearDefaultBit(args, abi.onStateIndex)

    assertEquals(-1 and (0x70 or 0xe000).inv(), args[12])
    assertEquals(-1, args[13])
    assertEquals(0x7fc and (1 shl 4).inv(), args[14])
  }

  @Test fun clearsDirtyBitsInSecondChangedSlotWhenParamIndexExceedsNine() {
    val abi = BiliImageAbi(
      requestIndex = 0,
      modifierIndex = 1,
      onStateIndex = 10,
      composerIndex = 11,
      changedStartIndex = 12,
      changedCount = 2,
      defaultIndex = 14,
    )
    val args = arrayOfNulls<Any?>(15)
    args[12] = -1
    args[13] = -1
    args[14] = 1 shl 10
    abi.clearDirtyBits(args, abi.onStateIndex)
    abi.clearDefaultBit(args, abi.onStateIndex)

    assertEquals(-1, args[12])
    assertEquals(-1 and 0xe.inv(), args[13])
    assertEquals(0, args[14])
  }

  @Test fun rejectsUnrecognizedBiliImageSignatures() {
    assertNull(parseBiliImageAbi(listOf("java.lang.String", "androidx.compose.ui.Modifier")))
    assertNull(
      parseBiliImageAbi(
        listOf(
          "kntr.base.imageloader.ImmutableImageRequest",
          "androidx.compose.ui.Modifier",
          "java.lang.String",
          "androidx.lifecycle.Lifecycle",
          "java.lang.String", // missing Function1
          "androidx.compose.runtime.Composer",
          "int",
          "int",
        ),
      ),
    )
  }

  @Test fun resolvesPlainAndSingleMethodObfuscatedRecomposeScopeInvalidate() {
    val plain = PlainScope()
    val plainMethod = requireNotNull(resolveInvalidateMethod(PlainScope::class.java))
    plainMethod.invoke(plain)
    assertEquals(1, plain.count)

    val obfuscated = ObfuscatedScope()
    val obfMethod = requireNotNull(resolveInvalidateMethod(ObfuscatedScope::class.java))
    obfMethod.invoke(obfuscated)
    assertEquals(1, obfuscated.count)

    assertNull(resolveInvalidateMethod(AmbiguousScope::class.java))
  }

  @Test fun footerAlignmentToleratesSubPixelRoundingAndRejectsRealMotion() {
    assertTrue(isNearIntegerPixel(2400f))
    assertTrue(isNearIntegerPixel(2400.02f))
    assertTrue(isNearIntegerPixel(2399.97f))
    assertFalse(isNearIntegerPixel(2400.35f))
    assertFalse(isNearIntegerPixel(Float.NaN))
    assertFalse(isNearIntegerPixel(Float.POSITIVE_INFINITY))

    assertTrue(isFooterAlignedToInset(0, 1220, 2591, decorWidth = 1220, insetTop = 2591))
    assertTrue(isFooterAlignedToInset(1, 1219, 2590, decorWidth = 1220, insetTop = 2591))
    assertTrue(isFooterAlignedToInset(-1, 1221, 2592, decorWidth = 1220, insetTop = 2591))
    assertFalse(isFooterAlignedToInset(0, 1220, 2595, decorWidth = 1220, insetTop = 2591))
    assertFalse(isFooterAlignedToInset(4, 1220, 2591, decorWidth = 1220, insetTop = 2591))
    assertNotNull(BilibiliHomeFooterRuntime.findLifecycleResume(android.app.Activity::class.java))
  }

  @Test fun composeEvictionNeverDisposesSynchronouslyInsideActiveComposition() {
    // Live skin replacement (e.g. BBZQ CustomSkinApplier GARB_CHANGE) and detached skin-to-solid
    // transitions must not dispose and recreate AbstractComposeView inline.
    assertEquals(
      ComposeEvictionAction.NONE,
      composeEvictionAction(inComposition = true, evictComposition = false, hadBinding = true, composeObserved = true),
    )
    assertEquals(
      ComposeEvictionAction.NONE,
      composeEvictionAction(inComposition = false, evictComposition = false, hadBinding = true, composeObserved = true),
    )
    // Error/multi-match abort inside active composition defers eviction until after the frame.
    assertEquals(
      ComposeEvictionAction.DEFERRED,
      composeEvictionAction(inComposition = true, evictComposition = true, hadBinding = true, composeObserved = true),
    )
    // Retirement / disable outside composition evicts immediately even if a prior skin switch
    // already cleared the active binding (`hadBinding = false`, `composeObserved = true`).
    assertEquals(
      ComposeEvictionAction.IMMEDIATE,
      composeEvictionAction(inComposition = false, evictComposition = true, hadBinding = false, composeObserved = true),
    )
    // Unobserved sessions do not trigger composition teardown.
    assertEquals(
      ComposeEvictionAction.NONE,
      composeEvictionAction(inComposition = false, evictComposition = true, hadBinding = false, composeObserved = false),
    )
  }

  @Test fun profileCacheRoundTripsComposeAndLegacyProfilesAndInvalidatesOnApkChange() {
    val compose = CachedBilibiliProfile(
      homeClass = "tv.danmaku.bili.MainActivityV2",
      footerClass = "llp0",
      footerMethod = "invoke",
      imageClass = "kntr.base.imageloader.BiliImageKt",
      imageParamTypes = listOf(
        "kntr.base.imageloader.ImmutableImageRequest",
        "androidx.compose.ui.Modifier",
        "int",
        "int",
      ),
    )
    val serialized = BilibiliFooterProfileCache.serialize("/data/app/bili/base.apk", 253_000_000L, 1795800000L, compose)
    assertEquals(
      compose,
      BilibiliFooterProfileCache.parse(serialized, "/data/app/bili/base.apk", 253_000_000L, 1795800000L),
    )
    assertNull(BilibiliFooterProfileCache.parse(serialized, "/data/app/bili/other.apk", 253_000_000L, 1795800000L))
    assertNull(BilibiliFooterProfileCache.parse(serialized, "/data/app/bili/base.apk", 253_000_001L, 1795800000L))
    assertNull(BilibiliFooterProfileCache.parse(serialized, "/data/app/bili/base.apk", 253_000_000L, 1795800001L))
    assertNull(BilibiliFooterProfileCache.parse("corrupt", "/data/app/bili/base.apk", 253_000_000L, 1795800000L))

    val legacyOnly = CachedBilibiliProfile("tv.danmaku.bili.MainActivityV2", null, null, null, emptyList())
    val legacyText = BilibiliFooterProfileCache.serialize("/data/app/bili/base.apk", 100L, 200L, legacyOnly)
    assertEquals(legacyOnly, BilibiliFooterProfileCache.parse(legacyText, "/data/app/bili/base.apk", 100L, 200L))
    assertFalse(legacyOnly.hasCompose)
    assertTrue(compose.hasCompose)

    assertEquals(Int::class.javaPrimitiveType, BilibiliFooterProfileCache.loadParamClass(javaClass.classLoader!!, "int"))
    assertEquals(String::class.java, BilibiliFooterProfileCache.loadParamClass(javaClass.classLoader!!, "java.lang.String"))
  }

  @Test fun profileCacheWritesAndReadsAtomicallyInCodeCacheDir() {
    val root = Files.createTempDirectory("keihome-bili-cache-test").toFile()
    try {
      val apk = File(root, "base.apk").apply { writeText("fake-apk-bytes") }
      val cacheDir = File(root, "code_cache")
      val profile = CachedBilibiliProfile(
        homeClass = "tv.danmaku.bili.MainActivityV2",
        footerClass = "llp0",
        footerMethod = "invoke",
        imageClass = "kntr.base.imageloader.BiliImageKt",
        imageParamTypes = listOf("java.lang.String", "int"),
      )
      assertTrue(BilibiliFooterProfileCache.write(cacheDir, apk.absolutePath, profile))
      assertEquals(profile, BilibiliFooterProfileCache.read(cacheDir, apk.absolutePath))

      // Mutating APK size invalidates the cached profile immediately.
      apk.appendText("-updated")
      assertNull(BilibiliFooterProfileCache.read(cacheDir, apk.absolutePath))
    } finally {
      root.deleteRecursively()
    }
  }

  private class SubclassedWeakRef<T>(value: T) : WeakReference<T>(value)

  @Test
  fun handoffCodecRoundTripsV1BootstrapArrayAndRejectsForeignOrSubclassedPayloads() {
    val scopeObj = Any()
    val handoff = BilibiliFooterHandoff(
      moduleState = "nested-state",
      activityRef = null,
      composeScopeRef = WeakReference(scopeObj),
    )
    val wire = handoff.encode("override-state")
    assertEquals(4, wire.size)
    assertEquals(BilibiliFooterHandoff.HANDOFF_TAG, wire[0])
    assertEquals("override-state", wire[1])

    val decoded = BilibiliFooterHandoff.decode(wire)
    assertNotNull(decoded)
    assertEquals("override-state", decoded!!.moduleState)
    assertNull(decoded.activityRef)
    assertSame(scopeObj, decoded.composeScope())

    // Reject wrong tag, wrong length, non-Object[], and WeakReference subclasses.
    assertNull(BilibiliFooterHandoff.decode(arrayOf<Any?>("other", null, null, null)))
    assertNull(BilibiliFooterHandoff.decode(arrayOf<Any?>(BilibiliFooterHandoff.HANDOFF_TAG, null, null)))
    assertNull(BilibiliFooterHandoff.decode(arrayOf("a", "b", "c", "d")))
    assertNull(
      BilibiliFooterHandoff.decode(
        arrayOf<Any?>(BilibiliFooterHandoff.HANDOFF_TAG, null, SubclassedWeakRef(scopeObj), null),
      ),
    )
  }

  @Test
  fun retirementTimeoutRevertsToActiveWithoutTornStateAndAllowsSubsequentRetry() {
    var pendingTask: Runnable? = null
    val removed = AtomicBoolean(false)
    val cleanupCount = AtomicInteger(0)
    val retirement = BilibiliFooterRetirement<String>(
      timeoutMs = 30L,
      isMainThread = { false },
      postFront = { runnable -> pendingTask = runnable; true },
      removeCallback = { removed.set(true) },
    )

    // First attempt times out because main never runs the posted task.
    assertNull(retirement.retire { cleanupCount.incrementAndGet(); "handoff-1" })
    assertTrue(removed.get())
    assertFalse(retirement.isRetired)

    // Even if the stale task still fires late, it must be a no-op!
    pendingTask?.run()
    assertEquals(0, cleanupCount.get())
    assertFalse(retirement.isRetired)

    // Subsequent retry on a responsive main dispatcher succeeds cleanly.
    val executor = Executors.newSingleThreadExecutor()
    try {
      val ready = CountDownLatch(1)
      val responsive = BilibiliFooterRetirement<String>(
        timeoutMs = 500L,
        isMainThread = { false },
        postFront = { runnable -> executor.execute { ready.countDown(); runnable.run() }; true },
      )
      assertEquals("handoff-2", responsive.retire { cleanupCount.incrementAndGet(); "handoff-2" })
      assertTrue(responsive.isRetired)
      assertEquals(1, cleanupCount.get())
      // Idempotent second call returns cached handoff without re-running cleanup.
      assertEquals("handoff-2", responsive.retire { cleanupCount.incrementAndGet(); "handoff-3" })
      assertEquals(1, cleanupCount.get())
    } finally {
      executor.shutdownNow()
    }
  }

  @Test
  fun retirementOnMainThreadRunsInlineWithoutPostingAndPreservesInterruptFlag() {
    val posted = AtomicBoolean(false)
    val retirement = BilibiliFooterRetirement<String>(
      timeoutMs = 50L,
      isMainThread = { true },
      postFront = { posted.set(true); true },
    )
    assertEquals("inline", retirement.retire { "inline" })
    assertFalse(posted.get())
    assertTrue(retirement.isRetired)

    // Interrupt flag preserved when awaiting retirement off main thread.
    val stalled = BilibiliFooterRetirement<String>(
      timeoutMs = 500L,
      isMainThread = { false },
      postFront = { true },
    )
    Thread.currentThread().interrupt()
    try {
      assertNull(stalled.retire { "never" })
      assertTrue(Thread.interrupted())
      assertFalse(stalled.isRetired)
    } finally {
      Thread.interrupted()
    }
  }

  @Test
  fun artworkReporterUsesOwnedDaemonWorkerWithSystemClassLoaderAndStopsCleanly() {
    val reporter = BilibiliArtworkReporter("/fake/bili.apk", keepAliveSeconds = 1L)
    val ran = CountDownLatch(1)
    var workerThread: Thread? = null
    var workerLoader: ClassLoader? = null

    reporter.submit {
      workerThread = Thread.currentThread()
      workerLoader = Thread.currentThread().contextClassLoader
      ran.countDown()
    }
    assertTrue(ran.await(2, java.util.concurrent.TimeUnit.SECONDS))
    assertEquals("KeiHomeBiliReport", workerThread?.name)
    assertTrue(workerThread?.isDaemon == true)
    assertSame(ClassLoader.getSystemClassLoader(), workerLoader)

    // Stopping interrupts and terminates the owned worker without leaking threads.
    assertTrue(reporter.stopAndAwait(3_000L))
    assertFalse(workerThread?.isAlive == true)

    // Reopen allows further submissions after a deferred retirement rollback.
    reporter.reopen()
    val blocked = CountDownLatch(1)
    val interrupted = AtomicBoolean(false)
    reporter.submit {
      blocked.countDown()
      try {
        Thread.sleep(5_000L)
      } catch (_: InterruptedException) {
        interrupted.set(true)
      }
    }
    assertTrue(blocked.await(2, java.util.concurrent.TimeUnit.SECONDS))
    assertTrue(reporter.stopAndAwait(3_000L))
    assertTrue(interrupted.get())
  }
}
