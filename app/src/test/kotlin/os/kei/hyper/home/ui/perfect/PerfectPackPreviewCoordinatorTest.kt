package os.kei.hyper.home.ui.perfect

import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import os.kei.hyper.home.iconpack.IconPackDescriptor
import os.kei.hyper.home.iconpack.IconPackFormat
import os.kei.hyper.home.iconpack.IconPackSource
import os.kei.hyper.home.iconpack.perfect.PerfectIconOptions

class PerfectPackPreviewCoordinatorTest {
  private fun dummyDescriptor(id: String, file: File) = IconPackDescriptor(
    id = id,
    displayName = "default",
    format = IconPackFormat.MIUI_ICONS,
    source = IconPackSource.Generated(file, "digest", 0L),
    entries = emptyList(),
  )

  @Test
  fun `invalidate cancels in-flight preview, cleans temp scratch file, and blocks stale commit`() = runBlocking {
    val dir = Files.createTempDirectory("perfect-preview-test").toFile()
    try {
      val started = CompletableDeferred<File>()
      val release = CompletableDeferred<Unit>()
      var loading = false
      var finishedCalled = false

      val coordinator = PerfectPackPreviewCoordinator(
        scope = this,
        cacheDir = dir,
        buildDescriptor = { _, scratch ->
          started.complete(scratch)
          release.await()
          dummyDescriptor("stale", scratch)
        },
        ioDispatcher = Dispatchers.Default,
      )

      val job = coordinator.load(
        options = PerfectIconOptions(style = "HyperOS4"),
        sourceHash = "hash-1",
        ready = true,
        refresh = true,
        onStartLoading = { loading = true },
        onFinished = { isCurrent -> if (isCurrent()) finishedCalled = true },
      )
      val scratch = started.await()
      assertTrue(loading)
      assertTrue(scratch.exists())

      coordinator.invalidate { loading = false }
      release.complete(Unit)
      job?.join()

      assertFalse(loading)
      assertFalse(finishedCalled)
      assertFalse(coordinator.state.value.loading)
      assertNull(coordinator.state.value.pack)
      assertFalse(scratch.exists())
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `cancellation still clears loading flag via NonCancellable`() = runBlocking {
    val dir = Files.createTempDirectory("perfect-preview-cancel").toFile()
    try {
      val started = CompletableDeferred<Unit>()
      var loading = false
      var finishedCount = 0

      val coordinator = PerfectPackPreviewCoordinator(
        scope = this,
        cacheDir = dir,
        buildDescriptor = { _, scratch ->
          started.complete(Unit)
          CompletableDeferred<Unit>().await()
          dummyDescriptor("never", scratch)
        },
        ioDispatcher = Dispatchers.Default,
      )

      val job = coordinator.load(
        options = PerfectIconOptions(),
        sourceHash = "hash-cancel",
        ready = true,
        refresh = true,
        onStartLoading = { loading = true },
        onFinished = { isCurrent ->
          if (isCurrent()) {
            finishedCount++
            loading = false
          }
        },
      )
      started.await()
      job?.cancel()
      job?.join()

      assertFalse(loading)
      assertEquals(1, finishedCount)
      assertFalse(coordinator.state.value.loading)
    } finally {
      dir.deleteRecursively()
    }
  }

  @Test
  fun `rapid overlapping loads allocate distinct scratch files`() = runBlocking {
    val dir = Files.createTempDirectory("perfect-preview-distinct").toFile()
    try {
      val seen = CopyOnWriteArrayList<File>()
      val firstStarted = CompletableDeferred<Unit>()
      val releaseFirst = CompletableDeferred<Unit>()
      var count = 0

      val coordinator = PerfectPackPreviewCoordinator(
        scope = this,
        cacheDir = dir,
        buildDescriptor = { _, scratch ->
          seen += scratch
          if (++count == 1) {
            firstStarted.complete(Unit)
            releaseFirst.await()
          }
          dummyDescriptor("pack-$count", scratch)
        },
        ioDispatcher = Dispatchers.Default,
      )

      val job1 = coordinator.load(
        options = PerfectIconOptions(style = "A"),
        sourceHash = "h1",
        ready = true,
        refresh = true,
        onStartLoading = {},
        onFinished = { _ -> },
      )
      firstStarted.await()
      val job2 = coordinator.load(
        options = PerfectIconOptions(style = "B"),
        sourceHash = "h2",
        ready = true,
        refresh = true,
        onStartLoading = {},
        onFinished = { _ -> },
      )
      releaseFirst.complete(Unit)
      job1?.join()
      job2?.join()

      assertEquals(2, seen.size)
      assertNotEquals(seen[0].name, seen[1].name)
      assertEquals("pack-2", coordinator.state.value.pack?.id)
      assertTrue(dir.listFiles().orEmpty().isEmpty())
    } finally {
      dir.deleteRecursively()
    }
  }
}
