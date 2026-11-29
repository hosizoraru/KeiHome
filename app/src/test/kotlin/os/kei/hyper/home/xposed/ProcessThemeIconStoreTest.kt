package os.kei.hyper.home.xposed

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.FileTime
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessThemeIconStoreTest {
  private fun writeSampleZip(file: File, entryName: String, content: String) {
    ZipOutputStream(FileOutputStream(file)).use { zip ->
      zip.putNextEntry(ZipEntry(entryName))
      zip.write(content.toByteArray())
      zip.closeEntry()
    }
  }

  @Test
  fun processThemeArchiveSharesSingleZipAcrossLeasesAndDefersCloseOnReplacement() {
    val dir = Files.createTempDirectory("theme-archive-test").toFile()
    try {
      val file = File(dir, "icons")
      writeSampleZip(file, "first.txt", "v1")
      val opens = AtomicInteger(0)
      val archive = ProcessThemeArchive(
        themeFile = file,
        openZip = {
          opens.incrementAndGet()
          ZipFile(it)
        },
      )

      val first = archive.acquire(nowUptimeMs = 100L) as ProcessThemeArchive.AcquireResult.Acquired
      val second = archive.acquire(nowUptimeMs = 200L) as ProcessThemeArchive.AcquireResult.Acquired
      assertSame(first.lease.zip, second.lease.zip)
      assertEquals(1, opens.get())

      // Replace file atomically while first lease is still active.
      val replacement = File(dir, "icons.new")
      writeSampleZip(replacement, "second.txt", "v2-updated")
      Files.move(replacement.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
      Files.setLastModifiedTime(file.toPath(), FileTime.fromMillis(System.currentTimeMillis() + 5_000L))

      val third = archive.acquire(nowUptimeMs = 300L) as ProcessThemeArchive.AcquireResult.Acquired
      assertEquals(2, opens.get())
      assertTrue(third.stampChanged)
      assertNotNull(third.lease.zip.getEntry("second.txt"))

      // Old leases can still read their snapshot until released.
      assertNotNull(first.lease.zip.getEntry("first.txt"))
      assertTrue(first.lease.releaseAndReport())
      assertNotNull(second.lease.zip.getEntry("first.txt"))
      assertTrue(second.lease.releaseAndReport())

      // Fail-closed while third lease is still held.
      assertFalse(archive.close())
      assertTrue(third.lease.releaseAndReport())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun processThemeArchiveEnforcesOpenFailureBackoffAndReleaseIdle() {
    val dir = Files.createTempDirectory("theme-archive-backoff").toFile()
    try {
      val file = File(dir, "icons")
      writeSampleZip(file, "a.txt", "ok")
      val opens = AtomicInteger(0)
      var shouldFail = true
      val archive = ProcessThemeArchive(
        themeFile = file,
        openZip = {
          opens.incrementAndGet()
          if (shouldFail) throw IOException("corrupt")
          ZipFile(it)
        },
      )

      val failed = archive.acquire(nowUptimeMs = 1_000L)
      assertTrue(failed is ProcessThemeArchive.AcquireResult.Unavailable)
      assertEquals(1, opens.get())

      // Within 1s backoff window: no reopen attempt.
      val backedOff = archive.acquire(nowUptimeMs = 1_500L)
      assertTrue(backedOff is ProcessThemeArchive.AcquireResult.Unavailable)
      assertEquals(1, opens.get())

      // After backoff expires: succeeds.
      shouldFail = false
      val acquired = archive.acquire(nowUptimeMs = 2_100L) as ProcessThemeArchive.AcquireResult.Acquired
      assertEquals(2, opens.get())

      // releaseIdle keeps open while lease held; closes once released.
      assertTrue(archive.releaseIdle())
      assertTrue(archive.hasOpenArchiveForTest())
      acquired.lease.close()
      assertTrue(archive.releaseIdle())
      assertFalse(archive.hasOpenArchiveForTest())
      assertTrue(archive.close())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun processThemeIconStoreTracksEpochListenersAndDriverAttachment() {
    val dir = Files.createTempDirectory("theme-store-test").toFile()
    try {
      val store = ProcessThemeIconStore(File(dir, "icons"))
      assertFalse(store.hasObserverDriver)
      store.attachObserverDriver()
      assertTrue(store.hasObserverDriver)

      val epochs = AtomicInteger(0)
      val trims = AtomicInteger(0)
      val epochListener = { epochs.incrementAndGet(); Unit }
      val trimListener = { trims.incrementAndGet(); Unit }
      store.addEpochListener(epochListener)
      store.addLowMemoryListener(trimListener)

      assertEquals(1L, store.bumpEpoch(notifyListeners = true))
      assertEquals(1, epochs.get())
      assertEquals(2L, store.bumpEpoch(notifyListeners = false))
      assertEquals(1, epochs.get())
      store.notifyEpochChanged()
      assertEquals(2, epochs.get())
      store.notifyLowMemory()
      assertEquals(1, trims.get())

      store.detachObserverDriver()
      assertFalse(store.hasObserverDriver)
      assertTrue(store.close())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun statusBarProbeBudgetTracksByIdentityAndEnforcesLimit() {
    val budget = SystemUiStatusBarProbeBudget(limit = 3)
    val a = Any()
    val b = Any()
    val c = Any()
    val d = Any()

    assertTrue(budget.claim(a))
    assertFalse(budget.claim(a))
    assertTrue(budget.contains(a))
    assertTrue(budget.claim(b))
    assertTrue(budget.claim(c))
    assertFalse("Limit reached must decline new owner", budget.claim(d))
    assertFalse(budget.contains(d))

    budget.clear()
    assertFalse(budget.contains(a))
    assertTrue(budget.claim(d))
  }

  private interface SampleFactory {
    fun create(): Any
  }

  private open class BaseNode {
    @Volatile @JvmField var baseCached: Any? = null
  }

  private class LeafNode : BaseNode(), SampleFactory {
    @JvmField var number: Int = 1
    @JvmField var label: String = "skip"
    @JvmField var child: Any? = null
    override fun create(): Any = Unit
  }

  @Test
  fun reflectionClassMetaCacheMemoizesHierarchyAndFactoryFlags() {
    val cache = ReflectionClassMetaCache()
    val first = cache.meta(LeafNode::class.java)
    val second = cache.meta(LeafNode::class.java)
    assertSame(first, second)
    assertTrue(first.isZeroArgObjectFactory)
    assertEquals(listOf("child"), first.referenceFields.map { it.name })
    assertEquals(listOf("baseCached"), cache.allHierarchyVolatileObjectFields(LeafNode::class.java).map { it.name })
  }
}
