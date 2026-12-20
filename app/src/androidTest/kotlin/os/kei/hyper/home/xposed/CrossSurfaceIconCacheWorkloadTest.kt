package os.kei.hyper.home.xposed

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.HandlerThread
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

/** Real worker/ZIP/Bitmap work; no privileged hooks, remote services or user theme changes. */
class CrossSurfaceIconCacheWorkloadTest {
  @Test fun atomicReplacementAndRemovalRefreshRetainedArtworkWithoutABroadcast() = fixture { file ->
    val ready = java.util.concurrent.LinkedBlockingQueue<Unit>()
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file, paletteState = { 0L },
      notifyOnMiss = true, watchThemeArchive = true, onReady = { ready.offer(Unit) })
    try {
      cache.start()
      assertNull(cache.get(name(0)))
      awaitSettled(cache)
      val original = requireNotNull(cache.get(name(0)))
      ready.clear()
      fixture { replacement ->
        java.nio.file.Files.move(replacement.toPath(), file.toPath(),
          java.nio.file.StandardCopyOption.ATOMIC_MOVE,
          java.nio.file.StandardCopyOption.REPLACE_EXISTING)
      }
      assertNotNull("The rename must refresh a warm cache", ready.poll(5, TimeUnit.SECONDS))
      assertNotSame(original, cache.get(name(0)))

      assertTrue(file.delete())
      assertNotNull("Removing the archive must publish the miss", ready.poll(5, TimeUnit.SECONDS))
      assertTrue(cache.isMissing(name(0)))
      assertNull(cache.get(name(0)))
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun committedPaletteObserverRefreshesRetainedIconsWithoutABroadcast() = fixture { file ->
    val context = RecordingContext()
    val palette = AtomicLong(0L)
    val ready = java.util.concurrent.LinkedBlockingQueue<Unit>()
    val cache = CrossSurfaceIconCache(context, themeFile = file,
      paletteState = { palette.get() }, onReady = { ready.offer(Unit) })
    try {
      cache.start()
      cache.get(name(0))
      awaitSettled(cache)
      val original = requireNotNull(cache.get(name(0)))
      ready.clear()
      palette.set(os.kei.hyper.home.iconpack.NativePaletteIcon.packedState(Color.WHITE, Color.RED))
      context.contentResolver.notifyChange(
        Settings.System.getUriFor(os.kei.hyper.home.iconpack.NativePaletteIcon.STATE_KEY), null)
      assertNotNull("Committed settings must notify cache owners without a broadcast",
        ready.poll(5, TimeUnit.SECONDS))
      awaitSettled(cache)
      val refreshed = requireNotNull(cache.get(name(0)))
      assertNotSame(original, refreshed)
      ready.clear()
      context.contentResolver.notifyChange(
        Settings.System.getUriFor(os.kei.hyper.home.iconpack.NativePaletteIcon.STATE_KEY), null)
      assertNull("Duplicate commits must not replay unchanged icons", ready.poll(250, TimeUnit.MILLISECONDS))
      assertSame(refreshed, cache.get(name(0)))
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun firstSuccessfulInsertionIsUsableAndNeverBecomesANegativeResult() = fixture { file ->
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file,
      paletteState = { 0L }, eagerReload = false)
    try {
      assertNull(cache.get(name(0)))
      cache.start()
      awaitSettled(cache)
      val first = requireNotNull(cache.get(name(0)))
      assertFalse("LruCache.put returns the old value, not insertion success", cache.isMissing(name(0)))
      assertEquals(0, size(cache, "misses"))
      repeat(40) {
        assertSame(first, cache.get(name(0)))
        assertFalse(cache.isMissing(name(0)))
      }
      cache.invalidate()
      assertNull(cache.get(name(0)))
      awaitSettled(cache)
      assertNotNull(cache.get(name(0)))
      assertFalse(cache.isMissing(name(0)))
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun lazyMissNotifiesOwnerOnceSoItCanStopShowingAnOlderSnapshot() = fixture { file ->
    val notifications = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file,
      paletteState = { 0L }, eagerReload = false, onReady = { notifications.incrementAndGet() })
    try {
      cache.start()
      assertNull(cache.get("os.kei.missing.fixture"))
      awaitSettled(cache)
      assertTrue(cache.isMissing("os.kei.missing.fixture"))
      assertEquals(1, notifications.get())
      repeat(100) { assertNull(cache.get("os.kei.missing.fixture")) }
      awaitSettled(cache)
      assertEquals(1, notifications.get())
      assertEquals(0, size(cache, "pending"))
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun retainedTaskCacheSharesPackageArtworkAfterNonLauncherEntryMisses() = fixture { file ->
    val checks = AtomicInteger()
    val notifications = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file,
      paletteState = { 0L }, notifyOnMiss = true, acceptsComponent = {
        checks.incrementAndGet()
        it.className == null
      }, onReady = { notifications.incrementAndGet() })
    try {
      cache.start()
      assertNull(cache.get(name(0), "fixture.Detail"))
      awaitSettled(cache)
      assertTrue(cache.isMissing(name(0), "fixture.Detail"))
      assertEquals(1, notifications.get())
      repeat(100) { assertNull(cache.get(name(0), "fixture.Detail")) }
      assertEquals(1, checks.get())
      cache.get(name(0))
      awaitSettled(cache)
      val appIcon = checkNotNull(cache.get(name(0)))
      repeat(100) { assertSame(appIcon, cache.get(name(0))) }
      assertEquals(2, checks.get())
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun entryMissesDoNotEvictTheRetainedPackageWorkingSet() = fixture { file ->
    val checks = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), maxEntries = 64, maxIdentities = 128,
      themeFile = file, paletteState = { 0L }, acceptsComponent = {
        checks.incrementAndGet()
        it.className == null
      })
    try {
      cache.start()
      repeat(64) { cache.get(name(it), "fixture.Detail") }
      awaitSettled(cache)
      repeat(64) { cache.get(name(it)) }
      awaitSettled(cache)
      repeat(4) {
        repeat(64) { index ->
          assertNull(cache.get(name(index), "fixture.Detail"))
          assertTrue(cache.isMissing(name(index), "fixture.Detail"))
          assertNotNull(cache.get(name(index)))
        }
      }
      assertEquals(128, checks.get())
      assertEquals(128, size(cache, "wanted"))
      assertEquals(0, size(cache, "pending"))
      assertEquals(64, bitmapCache(cache).snapshot().size)
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun repeatedInvalidationsCoalesceAndReadPaletteOnceForTheRetainedBatch() = fixture { file ->
    val reads = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file,
      paletteState = { reads.incrementAndGet(); 0L })
    try {
      cache.start()
      val remaining = AtomicInteger(-1)
      block(cache) { handler ->
        repeat(32) { cache.get(name(it)) }
        repeat(100) { cache.invalidate() }
        // A single drain runs eight items, then yields to this sentinel.
        val sentinel = CountDownLatch(1)
        handler.post {
          remaining.set(size(cache, "pending"))
          sentinel.countDown()
        }
        sentinel
      }
      assertEquals(24, remaining.get())
      awaitIdle(cache)
      assertEquals(1, reads.get())
      repeat(32) { index -> repeat(10) { assertNotNull(cache.get(name(index))) } }
      assertEquals("Memory hits must not re-read palette state", 1, reads.get())
      assertEquals(32, size(cache, "wanted"))
      assertEquals(32, (field(cache, "keys") as SurfaceIconKeyIndex).size)
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun notificationWorkingSetIsBoundedAndNewAppsReplaceOldEntriesWithoutRecyclingOwners() = fixture { file ->
    val reads = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), maxEntries = 32, themeFile = file,
      paletteState = { reads.incrementAndGet(); 0L })
    try {
      cache.start()
      block(cache) {
        repeat(32) { cache.get(name(it)) }
        null
      }
      awaitIdle(cache)
      val ownedByNative = requireNotNull(cache.get(name(0)))
      block(cache) {
        (32 until 160).forEach { cache.get(name(it)) }
        null
      }
      awaitIdle(cache)
      assertEquals(32, size(cache, "wanted"))
      assertEquals(0, size(cache, "pending"))
      assertEquals(32, (field(cache, "keys") as SurfaceIconKeyIndex).size)
      assertEquals(32, bitmapCache(cache).snapshot().size)
      assertTrue(bitmapCache(cache).size() <= 32 * 192 * 192 * 4)
      assertNotNull(cache.get(name(159)))
      assertFalse("A native owner can still use an evicted snapshot", ownedByNative.isRecycled)
      assertEquals("No empty ready callback should be scheduled", null, field(cache, "notifyReady"))
      assertEquals(2, reads.get())
    } finally {
      assertTrue(cache.stop())
      assertEquals(0, (field(cache, "keys") as SurfaceIconKeyIndex).size)
    }
  }

  @Test fun fontAndOrientationChangesDoNotDiscardFixedPixelIconsButNightModeDoes() = fixture { file ->
    val context = RecordingContext()
    val reads = AtomicInteger()
    val cache = CrossSurfaceIconCache(context, themeFile = file,
      paletteState = { reads.incrementAndGet(); 0L })
    try {
      cache.start()
      block(cache) { cache.get(name(0)); null }
      awaitIdle(cache)
      val original = requireNotNull(cache.get(name(0)))
      val config = Configuration(context.resources.configuration).apply {
        fontScale += 0.25f
        orientation = if (orientation == Configuration.ORIENTATION_LANDSCAPE)
          Configuration.ORIENTATION_PORTRAIT else Configuration.ORIENTATION_LANDSCAPE
      }
      context.callback.onConfigurationChanged(config)
      assertSame(original, cache.get(name(0)))
      assertEquals(1, reads.get())
      config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
        if (config.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
          Configuration.UI_MODE_NIGHT_NO else Configuration.UI_MODE_NIGHT_YES
      context.callback.onConfigurationChanged(config)
      awaitIdle(cache)
      assertNotSame(original, cache.get(name(0)))
      assertEquals(2, reads.get())
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun startDoesNotPrewarmUnrequestedApps() = fixture { file ->
    val reads = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file,
      paletteState = { reads.incrementAndGet(); 0L })
    try {
      cache.start()
      awaitIdle(cache)
      assertEquals(0, reads.get())
      assertEquals(0, size(cache, "wanted"))
      assertEquals(0, bitmapCache(cache).size())
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun lazyInvalidationCoalescesWithoutDecodingHiddenTargetsAndReloadsOnlyRequestedIcons() = fixture { file ->
    val reads = AtomicInteger()
    val notifications = AtomicInteger()
    val cache = CrossSurfaceIconCache(RecordingContext(), themeFile = file,
      paletteState = { reads.incrementAndGet(); 0L }, eagerReload = false,
      onReady = { notifications.incrementAndGet() })
    try {
      cache.start()
      block(cache) { repeat(32) { cache.get(name(it)) }; null }
      awaitSettled(cache)
      assertEquals(1, reads.get())
      assertEquals(32, bitmapCache(cache).snapshot().size)
      notifications.set(0)

      block(cache) { repeat(100) { cache.invalidate() }; null }
      awaitSettled(cache)
      assertEquals("Hidden targets must not cause archive/palette work", 1, reads.get())
      assertEquals(0, size(cache, "pending"))
      assertEquals(0, bitmapCache(cache).size())
      assertEquals("Notify the owner once so it can request its visible targets", 1, notifications.get())

      assertNull(cache.get(name(0)))
      awaitSettled(cache)
      assertNotNull(cache.get(name(0)))
      assertEquals(2, reads.get())
      assertEquals("Previously requested hidden targets stay cold", 1, bitmapCache(cache).snapshot().size)
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun retainedHostContextCannotOverrideAnExplicitSystemAppearance() = fixture { file ->
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val mode = context.getSystemService(android.app.UiModeManager::class.java).nightMode
    org.junit.Assume.assumeTrue(mode in listOf(android.app.UiModeManager.MODE_NIGHT_YES,
      android.app.UiModeManager.MODE_NIGHT_NO))
    val dark = mode == android.app.UiModeManager.MODE_NIGHT_YES
    val config = android.content.res.Configuration(context.resources.configuration).apply {
      uiMode = (uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK.inv()) or
        if (dark) android.content.res.Configuration.UI_MODE_NIGHT_NO
        else android.content.res.Configuration.UI_MODE_NIGHT_YES
    }
    fun png(color: Int): ByteArray {
      val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
      return try {
        bitmap.eraseColor(color)
        ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
          .toByteArray()
      } finally { bitmap.recycle() }
    }
    val entries = os.kei.hyper.home.iconpack.NativeDayNightIcon.entries(
      name(0), png(Color.RED), png(Color.BLUE))
    ZipOutputStream(file.outputStream()).use { zip ->
      for ((path, bytes) in entries) {
        zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
      }
    }
    val pinned = context.createConfigurationContext(config)
    val cache = CrossSurfaceIconCache(pinned, themeFile = file, paletteState = { 0L })
    try {
      cache.start()
      assertNull(cache.get(name(0)))
      awaitSettled(cache)
      assertEquals(if (dark) Color.BLUE else Color.RED,
        requireNotNull(cache.get(name(0))).getPixel(96, 96))
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun automaticNightFollowsHostResourcesWhenItsCallbacksAreNeverDelivered() = fixture { file ->
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val mode = target.getSystemService(android.app.UiModeManager::class.java).nightMode
    org.junit.Assume.assumeFalse(mode in listOf(android.app.UiModeManager.MODE_NIGHT_YES,
      android.app.UiModeManager.MODE_NIGHT_NO))
    fun pinned(night: Int) = target.createConfigurationContext(
      Configuration(target.resources.configuration).apply {
        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
      })
    fun archive(destination: File) {
      fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        return try {
          bitmap.eraseColor(color)
          ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            .toByteArray()
        } finally { bitmap.recycle() }
      }
      ZipOutputStream(destination.outputStream()).use { zip ->
        for ((path, bytes) in os.kei.hyper.home.iconpack.NativeDayNightIcon.entries(
          name(0), png(Color.RED), png(Color.BLUE))) {
          zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
        }
      }
    }
    archive(file)
    // Like HyperOS SystemUI: callbacks are swallowed while the host's resources still change.
    var resources = pinned(Configuration.UI_MODE_NIGHT_NO).resources
    val host = object : ContextWrapper(target) {
      override fun getResources(): android.content.res.Resources = resources
      override fun registerComponentCallbacks(callback: ComponentCallbacks) {}
      override fun unregisterComponentCallbacks(callback: ComponentCallbacks) {}
      override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter,
        broadcastPermission: String?, scheduler: Handler?, flags: Int): Intent? = null
      override fun unregisterReceiver(receiver: BroadcastReceiver) {}
    }
    val ready = java.util.concurrent.LinkedBlockingQueue<Unit>()
    val cache = CrossSurfaceIconCache(host, themeFile = file, paletteState = { 0L },
      notifyOnMiss = true, watchThemeArchive = true, onReady = { ready.offer(Unit) })
    try {
      cache.start()
      assertNull(cache.get(name(0)))
      awaitSettled(cache)
      val original = requireNotNull(cache.get(name(0)))
      assertEquals(Color.RED, original.getPixel(96, 96))
      ready.clear()
      resources = pinned(Configuration.UI_MODE_NIGHT_YES).resources
      val replacement = File(file.parentFile, "${file.name}.next")
      archive(replacement)
      java.nio.file.Files.move(replacement.toPath(), file.toPath(),
        java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
      assertNotNull("The archive event must refresh the cache", ready.poll(5, TimeUnit.SECONDS))
      awaitSettled(cache)
      val refreshed = requireNotNull(cache.get(name(0)))
      assertNotSame(original, refreshed)
      assertEquals(Color.BLUE, refreshed.getPixel(96, 96))
    } finally { assertTrue(cache.stop()) }
  }

  @Test fun checkArchiveChangedRefreshesWhenReplacementHappensWithoutObserver() {
    val context = RecordingContext()
    val file = File.createTempFile("surface-check-", ".zip", context.cacheDir)
    fun writeSolidArchive(target: File, color: Int) {
      val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
      val png = try {
        bitmap.eraseColor(color)
        ByteArrayOutputStream().use {
          assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
          it.toByteArray()
        }
      } finally { bitmap.recycle() }
      ZipOutputStream(target.outputStream()).use { zip ->
        zip.putNextEntry(ZipEntry("res/drawable-xxhdpi/${name(0)}.png"))
        zip.write(png)
        zip.closeEntry()
      }
    }
    try {
      writeSolidArchive(file, Color.RED)
      val ready = java.util.concurrent.LinkedBlockingQueue<Unit>()
      val cache = CrossSurfaceIconCache(context, themeFile = file, paletteState = { 0L },
        watchThemeArchive = false, onReady = { ready.offer(Unit) })
      try {
        cache.start()
        assertNull(cache.get(name(0)))
        awaitSettled(cache)
        val original = requireNotNull(cache.get(name(0)))
        assertEquals(Color.RED, original.getPixel(96, 96))
        ready.clear()

        val replacement = File(file.parentFile, "${file.name}.next")
        writeSolidArchive(replacement, Color.GREEN)
        java.nio.file.Files.move(replacement.toPath(), file.toPath(),
          java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        cache.checkArchiveChanged()
        assertNotNull("checkArchiveChanged must invalidate and reload", ready.poll(5, TimeUnit.SECONDS))
        awaitSettled(cache)
        val refreshed = requireNotNull(cache.get(name(0)))
        assertNotSame(original, refreshed)
        assertEquals(Color.GREEN, refreshed.getPixel(96, 96))
      } finally { assertTrue(cache.stop()) }
    } finally { file.delete() }
  }

  @Test fun hostConfigurationDeliveryRecoversAutomaticNightModeAfterPreDispatchSwapRace() = fixture { file ->
    val target = InstrumentationRegistry.getInstrumentation().targetContext
    val mode = target.getSystemService(android.app.UiModeManager::class.java).nightMode
    org.junit.Assume.assumeFalse(mode in listOf(android.app.UiModeManager.MODE_NIGHT_YES,
      android.app.UiModeManager.MODE_NIGHT_NO))
    fun configFor(night: Int) = Configuration(target.resources.configuration).apply {
      uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
    }
    fun archive(destination: File) {
      fun png(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        return try {
          bitmap.eraseColor(color)
          ByteArrayOutputStream().also { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            .toByteArray()
        } finally { bitmap.recycle() }
      }
      ZipOutputStream(destination.outputStream()).use { zip ->
        for ((path, bytes) in os.kei.hyper.home.iconpack.NativeDayNightIcon.entries(
          name(0), png(Color.RED), png(Color.BLUE))) {
          zip.putNextEntry(ZipEntry(path)); zip.write(bytes); zip.closeEntry()
        }
      }
    }
    archive(file)
    // Simulate HyperOS SystemUI: ComponentCallbacks and BroadcastReceiver drop events,
    // and host resources still show LIGHT when the pre-dispatch archive swap first lands.
    val lightResources = target.createConfigurationContext(configFor(Configuration.UI_MODE_NIGHT_NO)).resources
    val host = object : ContextWrapper(target) {
      override fun getResources(): android.content.res.Resources = lightResources
      override fun registerComponentCallbacks(callback: ComponentCallbacks) {}
      override fun unregisterComponentCallbacks(callback: ComponentCallbacks) {}
      override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter,
        broadcastPermission: String?, scheduler: Handler?, flags: Int): Intent? = null
      override fun unregisterReceiver(receiver: BroadcastReceiver) {}
    }
    val ready = java.util.concurrent.LinkedBlockingQueue<Unit>()
    val cache = CrossSurfaceIconCache(host, themeFile = file, paletteState = { 0L },
      notifyOnMiss = true, watchThemeArchive = true, onReady = { ready.offer(Unit) })
    try {
      cache.start()
      assertNull(cache.get(name(0)))
      awaitSettled(cache)
      assertEquals(Color.RED, requireNotNull(cache.get(name(0))).getPixel(96, 96))
      ready.clear()

      // ConfigurationControllerImpl delivers NIGHT_YES directly without ComponentCallbacks or file change.
      assertNotNull(cache.onHostConfigurationChanged(configFor(Configuration.UI_MODE_NIGHT_YES)))
      assertNotNull("Host configuration delivery must reload dark artwork", ready.poll(5, TimeUnit.SECONDS))
      awaitSettled(cache)
      assertEquals(Color.BLUE, requireNotNull(cache.get(name(0))).getPixel(96, 96))
    } finally { assertTrue(cache.stop()) }
  }

  private fun name(index: Int) = "com.keihome.workload.app$index"

  private fun fixture(body: (File) -> Unit) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val file = File.createTempFile("surface-workload-", ".zip", context.cacheDir)
    try {
      val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
      val png = try {
        bitmap.eraseColor(Color.BLUE)
        ByteArrayOutputStream().use {
          assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
          it.toByteArray()
        }
      } finally { bitmap.recycle() }
      ZipOutputStream(file.outputStream()).use { zip ->
        repeat(160) {
          zip.putNextEntry(ZipEntry("res/drawable-xxhdpi/${name(it)}.png"))
          zip.write(png)
          zip.closeEntry()
        }
      }
      body(file)
    } finally { file.delete() }
  }

  private fun field(cache: CrossSurfaceIconCache, name: String): Any? =
    CrossSurfaceIconCache::class.java.getDeclaredField(name).apply { isAccessible = true }.get(cache)
  private fun size(cache: CrossSurfaceIconCache, name: String): Int =
    when (val value = field(cache, name)) {
      is Map<*, *> -> value.size
      is Collection<*> -> value.size
      else -> error("Not a cache collection: $name")
    }
  @Suppress("UNCHECKED_CAST")
  private fun bitmapCache(cache: CrossSurfaceIconCache) =
    field(cache, "cache") as android.util.LruCache<Any, Bitmap>
  private fun handler(cache: CrossSurfaceIconCache) =
    Handler((field(cache, "thread") as HandlerThread).looper)

  private fun block(cache: CrossSurfaceIconCache, work: (Handler) -> CountDownLatch?) {
    val handler = handler(cache)
    val entered = CountDownLatch(1)
    val release = CountDownLatch(1)
    handler.post { entered.countDown(); check(release.await(5, TimeUnit.SECONDS)) }
    assertTrue(entered.await(5, TimeUnit.SECONDS))
    val sentinel = try { work(handler) } finally { release.countDown() }
    if (sentinel != null) assertTrue(sentinel.await(5, TimeUnit.SECONDS))
  }

  private fun awaitIdle(cache: CrossSurfaceIconCache) {
    val done = CountDownLatch(1)
    val handler = handler(cache)
    val probe = object : Runnable {
      override fun run() {
        if (field(cache, "drainScheduled") == true) handler.post(this) else done.countDown()
      }
    }
    assertTrue(handler.post(probe))
    assertTrue("Cache work did not drain", done.await(5, TimeUnit.SECONDS))
  }

  private fun awaitSettled(cache: CrossSurfaceIconCache) {
    val done = CountDownLatch(1)
    val handler = handler(cache)
    val probe = object : Runnable {
      override fun run() {
        if (field(cache, "drainScheduled") == true || field(cache, "notifyReady") != null)
          handler.postDelayed(this, 5)
        else done.countDown()
      }
    }
    assertTrue(handler.post(probe))
    assertTrue("Cache work and notification did not settle", done.await(5, TimeUnit.SECONDS))
  }

  private class RecordingContext : ContextWrapper(
    InstrumentationRegistry.getInstrumentation().targetContext,
  ) {
    lateinit var callback: ComponentCallbacks
    override fun registerComponentCallbacks(callback: ComponentCallbacks) { this.callback = callback }
    override fun unregisterComponentCallbacks(callback: ComponentCallbacks) {}
    override fun registerReceiver(receiver: BroadcastReceiver?, filter: IntentFilter,
      broadcastPermission: String?, scheduler: Handler?, flags: Int): Intent? = null
    override fun unregisterReceiver(receiver: BroadcastReceiver) {}
  }
}
