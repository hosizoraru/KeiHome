package os.kei.hyper.home.data

import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.xposed.IconResourceAssessment
import os.kei.hyper.home.xposed.IconSupportStatus

class IconAssessmentDiskCacheTest {
  private class MemoryDiskStore : IconAssessmentDiskStore {
    val map = ConcurrentHashMap<String, String>()
    override fun get(slot: String): String? = map[slot]
    override fun put(slot: String, value: String) { map[slot] = value }
    override fun remove(slot: String) { map.remove(slot) }
    override fun allSlots(): Set<String> = map.keys.toSet()
    override fun clear() { map.clear() }
  }

  private fun sampleKey(): IconAssessmentDiskCache.KeyComponents = IconAssessmentDiskCache.KeyComponents(
    appVersionCode = 119000942L,
    sdkInt = 37,
    buildFingerprint = "Xiaomi/pandora/pandora:16/OS4.0.8.0:user/release-keys",
    packageName = "com.example.app",
    userSerial = 0L,
    apk = OverlayApkIdentity(
      packageName = "com.example.app",
      uid = 10250,
      files = listOf(OverlayFileIdentity("/data/app/base.apk", 123456L, 987654321L, "inode-1")),
    ),
    overlayResourceDirs = listOf(OverlayFileIdentity("/vendor/overlay/miui.apk", 4096L, 111111L, "inode-2")),
    versionCode = 42L,
    lastUpdateTime = 1795900000000L,
    activities = listOf("com.example.app.MainActivity" to 0x7f080001),
    densityDpi = 480,
    layoutDirection = 0,
    locales = "zh-Hans-CN",
    uiModeType = 1,
  )

  @Test fun losslessRoundTripForAllCacheableStatesAndRejectsUnknown() {
    val hash = IconAssessmentDiskCache.computeKeyHash(sampleKey())
    for (night in IconSupportStatus.entries) {
      for (mono in IconSupportStatus.entries) {
        for (fallback in listOf(false, true)) {
          val value = IconResourceAssessment(night, mono, fallback)
          val encoded = IconAssessmentDiskCache.encode(hash, value)
          val decoded = IconAssessmentDiskCache.decode(encoded, hash)
          if (night == IconSupportStatus.UNKNOWN || mono == IconSupportStatus.UNKNOWN) {
            assertFalse(IconAssessmentDiskCache.isCacheable(value))
            assertNull("UNKNOWN verdicts must never decode as valid cache hits", decoded)
          } else {
            assertTrue(IconAssessmentDiskCache.isCacheable(value))
            assertEquals(value, decoded)
          }
        }
      }
    }
  }

  @Test fun rejectsCorruptSchemaHashAndTypeMismatches() {
    val hash = IconAssessmentDiskCache.computeKeyHash(sampleKey())
    val valid = IconResourceAssessment(IconSupportStatus.DETECTED, IconSupportStatus.NOT_DETECTED, true)
    val encoded = IconAssessmentDiskCache.encode(hash, valid)
    assertNotNull(IconAssessmentDiskCache.decode(encoded, hash))

    assertNull(IconAssessmentDiskCache.decode(null, hash))
    assertNull(IconAssessmentDiskCache.decode("", hash))
    assertNull(IconAssessmentDiskCache.decode("{broken", hash))
    assertNull(IconAssessmentDiskCache.decode(encoded, "0".repeat(64)))
    assertNull(IconAssessmentDiskCache.decode(encoded.replace("\"schema\":1", "\"schema\":99"), hash))
    assertNull(IconAssessmentDiskCache.decode(encoded.replace("\"DETECTED\"", "\"BOGUS\""), hash))
    assertNull(IconAssessmentDiskCache.decode(encoded.replace("true", "\"true\""), hash))
  }

  @Test fun everyKeyComponentMutationChangesHash() {
    val base = sampleKey()
    val baseHash = IconAssessmentDiskCache.computeKeyHash(base)
    val mutations = listOf(
      base.copy(appVersionCode = base.appVersionCode + 1),
      base.copy(sdkInt = base.sdkInt + 1),
      base.copy(buildFingerprint = base.buildFingerprint + "-ota"),
      base.copy(packageName = "com.example.other"),
      base.copy(userSerial = 10L),
      base.copy(apk = base.apk.copy(uid = base.apk.uid + 1)),
      base.copy(apk = base.apk.copy(files = listOf(base.apk.files.first().copy(size = 999L)))),
      base.copy(apk = base.apk.copy(files = listOf(base.apk.files.first().copy(modifiedNanos = 1L)))),
      base.copy(overlayResourceDirs = emptyList()),
      base.copy(versionCode = base.versionCode + 1),
      base.copy(lastUpdateTime = base.lastUpdateTime + 1),
      base.copy(activities = listOf("com.example.app.OtherActivity" to 0x7f080001)),
      base.copy(activities = listOf("com.example.app.MainActivity" to 0x7f080002)),
      base.copy(densityDpi = 440),
      base.copy(layoutDirection = 1),
      base.copy(locales = "en-US"),
      base.copy(uiModeType = 2),
    )
    for (mutated in mutations) {
      assertNotEquals(baseHash, IconAssessmentDiskCache.computeKeyHash(mutated))
    }
  }

  @Test fun invalidationAndPruningRemoveTargetedAndStaleSlots() {
    val store = MemoryDiskStore()
    store.put("0:com.a", "v1")
    store.put("10:com.a", "v2")
    store.put("0:com.b", "v3")
    store.put("0:com.c", "v4")

    IconAssessmentDiskCache.invalidateTargets(store, setOf(PackageRefreshTarget("com.a", 0L)))
    assertNull(store.get("0:com.a"))
    assertEquals("v2", store.get("10:com.a"))

    IconAssessmentDiskCache.invalidateTargets(store, setOf(PackageRefreshTarget("com.a", null)))
    assertNull(store.get("10:com.a"))

    IconAssessmentDiskCache.prune(store, activeSlots = setOf("0:com.b"))
    assertEquals(setOf("0:com.b"), store.allSlots())
  }

  @Test fun boundedParallelExecutorPreservesOrderCapsConcurrencyAndCancels() {
    val pool = Executors.newFixedThreadPool(4)
    try {
      val items = (0 until 40).toList()
      val inFlight = AtomicInteger(0)
      val maxInFlight = AtomicInteger(0)
      val out = BoundedScanExecutor.mapNotNullOrdered(
        items = items,
        maxWorkers = 3,
        executor = pool,
        checkCancelled = {},
      ) { value, _ ->
        val active = inFlight.incrementAndGet()
        maxInFlight.accumulateAndGet(active, ::maxOf)
        Thread.sleep(5)
        inFlight.decrementAndGet()
        if (value % 2 == 0) value * 10 else null
      }
      assertEquals((0 until 40 step 2).map { it * 10 }, out)
      assertTrue("Concurrency exceeded cap: ${maxInFlight.get()}", maxInFlight.get() <= 3)

      val counter = AtomicInteger(0)
      assertThrows(CancellationException::class.java) {
        BoundedScanExecutor.mapNotNullOrdered(
          items = items,
          maxWorkers = 2,
          executor = pool,
          checkCancelled = { if (counter.get() >= 2) throw CancellationException("stop") },
        ) { value, check ->
          counter.incrementAndGet()
          Thread.sleep(10)
          check()
          value
        }
      }
    } finally {
      pool.shutdownNow()
    }
  }
}
