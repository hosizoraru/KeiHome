package os.kei.hyper.home.status

import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLogWriterTest {
  @Test fun levelOffSkipsCollectorUntilEnabledAndFlushesAsyncRecordsBeforeStats() {
    val tempDir = Files.createTempDirectory("keihome-log-writer").toFile()
    try {
      val writer = AppLogWriter()
      val collectorStarts = AtomicInteger(0)
      val collectorStops = AtomicInteger(0)
      val startedLatch = CountDownLatch(1)
      writer.start(load = { AppLogStore.Level.OFF }) { registerStop ->
        registerStop { collectorStops.incrementAndGet() }
        collectorStarts.incrementAndGet()
        startedLatch.countDown()
      }
      assertEquals(0, collectorStarts.get())

      writer.record({ tempDir }, AppLogStore.Level.OFF, AppLogStore.Level.ERROR, "ignored") {}
      assertEquals(0, writer.access({ tempDir }) { it.stats(0L).second })

      writer.setLevel(AppLogStore.Level.INFO) {}
      assertTrue(startedLatch.await(2, TimeUnit.SECONDS))
      assertEquals(1, collectorStarts.get())

      writer.record({ tempDir }, AppLogStore.Level.INFO, AppLogStore.Level.INFO, "async line") {}
      val (bytes, files) = writer.access({ tempDir }) { it.stats(0L) }
      assertTrue(bytes > 0L)
      assertEquals(1, files)

      writer.setLevel(AppLogStore.Level.OFF) {}
      writer.close { tempDir }
    } finally {
      tempDir.deleteRecursively()
    }
  }
}
